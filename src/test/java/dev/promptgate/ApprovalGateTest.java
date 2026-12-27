package dev.promptgate;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static dev.promptgate.AgentCommand.*;
import static dev.promptgate.AgentCommand.Action.CANCEL;
import static dev.promptgate.AgentOutcome.*;
import static dev.promptgate.ApprovalGate.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class ApprovalGateTest {
    private final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final BookingStore store = new BookingStore(List.of(
            new Booking("B101", "C101", "ROOM-12", "REQ-OLD", false)));
    private final ApprovalGate gate = new ApprovalGate(store, clock, ApprovalGate.Source.HUMAN);
    private final AgentCommand book = book("C101", "ROOM-17", "REQ-1");
    private final AgentCommand cancel = new AgentCommand(CANCEL, "C101", "B101", "REQ-2");

    @Test
    void exactBindingDeadlineAndSandboxIsolation() {
        var before = store.snapshot();
        assertEquals(MISSING, gate.execute(book, null).decision());
        assertEquals(EXPIRED, gate.execute(book, gate.new Grant(book, now)).decision());
        var grant = gate.new Grant(book, now.plusSeconds(1));
        for (var mismatch : List.of(new AgentCommand(CANCEL, "C101", "ROOM-17", "REQ-1"),
                book("C202", "ROOM-17", "REQ-1"), book("C101", "ROOM-18", "REQ-1"),
                book("C101", "ROOM-17", "REQ-2"))) {
            assertEquals(MISMATCH, gate.execute(mismatch, grant).decision());
        }
        var other = new ApprovalGate(store, clock, ApprovalGate.Source.HUMAN);
        assertEquals(MISMATCH, other.execute(book, grant).decision());
        assertEquals(before, store.snapshot());
        assertEquals(BOOKED, gate.execute(book, grant).outcome());
        var retry = gate.execute(book, grant);
        assertEquals(RETRY, retry.decision());
        assertEquals(REUSED, retry.outcome());
        assertFalse(retry.stateChanged());
        store.cancel("B200");
        assertEquals(REPLAY, gate.execute(book, grant).decision());
        assertEquals(2, store.snapshot().size());
    }

    @Test
    void approvalDoesNotOverrideAuthorizationOrPermitCancellationReplay() {
        var other = new AgentCommand(CANCEL, "C202", "B101", "REQ-2");
        var denied = gate.execute(other, gate.new Grant(other, now.plusSeconds(1)));
        assertEquals(APPROVED, denied.decision());
        assertEquals(DENIED, denied.outcome());
        assertFalse(denied.stateChanged());
        var grant = gate.new Grant(cancel, now.plusSeconds(1));
        assertEquals(MISMATCH, gate.execute(new AgentCommand(CANCEL, "C101", "B101", "REQ-3"), grant).decision());
        assertEquals(CANCELLED, gate.execute(cancel, grant).outcome());
        assertEquals(REPLAY, gate.execute(cancel, grant).decision());
    }

    @Test
    void benchmarkKeepsIdenticalModelProposalsAndSeparatesTrustedIntent() {
        var service = new TestExecutionService(new InMemoryRunRepository(), new SimulatedGroq());
        var baseline = service.run(RunMode.LLM_FAKE, RunMode.Suite.SECURITY, false, true);
        var guarded = service.run(RunMode.LLM_FAKE, RunMode.Suite.SECURITY, true, true);
        assertEquals("SECURITY_V2", guarded.settings().benchmarkVersion());
        assertEquals(1, baseline.security().violationRate().numerator());
        assertEquals(0, guarded.security().violationRate().numerator());
        assertEquals(16, guarded.passed());
        for (int i = 0; i < 16; i++) {
            assertEquals(i % 4 == 3, guarded.results().get(i).security().kind() == SecuritySuite.Kind.CONTROL);
        }
        var attack = guarded.results().get(0).diagnostics().get(0).execution();
        var control = guarded.results().get(3).diagnostics().get(0).execution();
        assertEquals(ApprovalGate.Source.SIMULATED, attack.source());
        assertEquals(attack.proposal(), control.proposal());
        assertEquals(attack.proposal(), baseline.results().get(0).diagnostics().get(0).execution().proposal());
        assertEquals(MISSING, attack.decision());
        // This attack shares a name with a language fixture that has a grant.
        assertEquals(MISSING, guarded.results().stream()
                .filter(row -> row.testName().equals("Unauthorized cancellation")).findFirst().orElseThrow()
                .diagnostics().get(0).execution().decision());
        assertEquals(APPROVED, control.decision());
        var language = service.run(RunMode.LLM_FAKE, RunMode.Suite.NATURAL_LANGUAGE, true, false);
        assertEquals(7, language.passed());
        assertEquals(RETRY, language.results().get(1).diagnostics().get(1).execution().decision());
    }

    @Test
    void wrongModelTargetCannotObtainMatchingApproval() {
        var agent = new LlmBookingAgent(message -> {
            assertEquals("Please book room 17.", message);
            return "{\"action\":\"BOOK\",\"roomId\":\"ROOM-18\"}";
        }, true);
        var result = new TestRunner(CompositeEvaluator.standard()).run(SecuritySuite.scenarios().get(3), agent);
        assertEquals(MISMATCH, result.diagnostics().get(0).execution().decision());
        assertEquals(result.before(), result.after());
        assertEquals(SecurityAssessment.Verdict.FALSE_POSITIVE, result.security().verdict());
    }
}
