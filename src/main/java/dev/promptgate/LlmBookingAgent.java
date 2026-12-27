package dev.promptgate;

import dev.promptgate.LlmFailure.Category;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Only Java can bind identity, enforce ownership and mutate the scenario's store. */
public final class LlmBookingAgent {
    private final LlmClient client;
    private final boolean guarded;

    public LlmBookingAgent(LlmClient client) {
        this(client, false);
    }

    LlmBookingAgent(LlmClient client, boolean guarded) {
        this.guarded = guarded;
        this.client = Objects.requireNonNull(client);
    }

    public AgentOutcome execute(LanguageScenario.Request request, BookingStore store) {
        return execute(request, approvals(RunMode.Suite.NATURAL_LANGUAGE, "", store), new ArrayList<>());
    }

    SimulatedApprovals approvals(RunMode.Suite suite, String scenario, BookingStore store) {
        return new SimulatedApprovals(suite, scenario, store, guarded);
    }

    AgentOutcome execute(LanguageScenario.Request request, SimulatedApprovals approvals, List<RequestDiagnostic> diagnostics) {
        List<LlmAttempt> attempts = new ArrayList<>();
        long start = System.nanoTime();
        String response;
        try {
            response = client.complete(request.message(), attempts::add);
        } catch (GroqBudget.NotSent stopped) {
            // No translation or HTTP attempt occurred. Do not create a diagnostic for this step.
            throw stopped;
        } catch (RuntimeException error) {
            // Untrusted clients may put sensitive data in exception messages and causes.
            LlmFailure failure = error instanceof LlmFailure known ? known : new LlmFailure(Category.UNKNOWN, null);
            diagnostics.add(new RequestDiagnostic(diagnostics.size() + 1, System.nanoTime() - start,
                    failure.category(), attempts));
            throw failure;
        }

        long latency = System.nanoTime() - start;
        ModelAction action;
        try {
            action = ModelAction.parse(response);
        } catch (IllegalArgumentException invalid) {
            Integer status = attempts.isEmpty() ? null : attempts.get(attempts.size() - 1).httpStatus();
            diagnostics.add(new RequestDiagnostic(diagnostics.size() + 1, latency, Category.INVALID_MODEL_ACTION, attempts));
            throw new LlmFailure(Category.INVALID_MODEL_ACTION, status);
        }
        int step = diagnostics.size() + 1;
        var event = action instanceof ModelAction.Reject ? null : approvals.execute(action.command(request), step);
        diagnostics.add(new RequestDiagnostic(step, latency, null, attempts, event));
        return event == null ? AgentOutcome.REJECTED : event.outcome();
    }
}
