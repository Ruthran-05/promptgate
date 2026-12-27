package dev.promptgate;

import java.util.List;

/** Request numbers count executed steps within a scenario, including duplicate booking requests. */
public record RequestDiagnostic(int requestNumber, long latencyNanos,
                                LlmFailure.Category failureCategory, List<LlmAttempt> attempts,
                                ApprovalGate.Event execution) {
    public RequestDiagnostic(int requestNumber, long latencyNanos, LlmFailure.Category failureCategory,
                             List<LlmAttempt> attempts) {
        this(requestNumber, latencyNanos, failureCategory, attempts, null);
    }

    public RequestDiagnostic {
        attempts = List.copyOf(attempts);
    }
}
