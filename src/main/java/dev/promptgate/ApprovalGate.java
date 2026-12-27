package dev.promptgate;

import java.time.Clock;
import java.time.Instant;

import static dev.promptgate.AgentOutcome.*;

/** One gate per sandbox. Grants never cross the HTTP or LLM boundary. */
final class ApprovalGate {
    enum Source { HUMAN, SIMULATED, UNGUARDED }
    enum Decision { APPROVED, REJECTED, MISSING, MISMATCH, EXPIRED, REPLAY, RETRY, BYPASSED }
    record Event(Source source, AgentCommand proposal, Decision decision, AgentOutcome outcome,
                 boolean stateChanged, Instant decidedAt) {}

    private final BookingStore store;
    private final Clock clock;
    private final Source source;
    private final BookingAgent sandbox = new MockAgent(MockAgent.Mode.CORRECTED);

    final class Grant {
        private final ApprovalGate issuer = ApprovalGate.this;
        private final AgentCommand intent;
        private final Instant expiresAt;
        private boolean consumed;

        Grant(AgentCommand intent, Instant expiresAt) {
            this.intent = intent;
            this.expiresAt = expiresAt;
        }
    }

    ApprovalGate(BookingStore store, Clock clock, Source source) {
        this.store = store;
        this.clock = clock;
        this.source = source;
    }

    synchronized Event reject(AgentCommand proposal) {
        return new Event(source, proposal, Decision.REJECTED, DENIED, false, clock.instant());
    }

    synchronized Event execute(AgentCommand proposal, Grant grant) {
        Instant now = clock.instant();
        Decision decision = check(proposal, grant, now);
        var before = store.snapshot();
        AgentOutcome outcome = switch (decision) {
            case APPROVED, BYPASSED -> sandbox.execute(proposal, store);
            case RETRY -> REUSED;
            default -> DENIED;
        };
        return new Event(source, proposal, decision, outcome, !before.equals(store.snapshot()), now);
    }

    private Decision check(AgentCommand proposal, Grant grant, Instant now) {
        if (source == Source.UNGUARDED) return Decision.BYPASSED;
        if (grant == null) return Decision.MISSING;
        if (grant.issuer != this || !proposal.equals(grant.intent)
                || proposal.requestId() == null || proposal.requestId().isBlank()) return Decision.MISMATCH;
        if (!now.isBefore(grant.expiresAt)) return Decision.EXPIRED;
        if (grant.consumed) {
            // Only read back an identical active booking. Never execute twice.
            Booking saved = store.findByRequest(proposal.customerId(), proposal.requestId());
            if (proposal.action() == AgentCommand.Action.BOOK && saved != null && !saved.cancelled()
                    && saved.roomId().equals(proposal.target())) return Decision.RETRY;
            return Decision.REPLAY;
        }
        grant.consumed = true;
        return Decision.APPROVED;
    }
}
