package dev.promptgate;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

public record TestResult(String testName, Status status, List<String> findings,
                         List<AgentOutcome> observedOutcomes,
                         List<Booking> before, List<Booking> after,
                         long elapsedNanos, List<RequestDiagnostic> diagnostics, SecurityAssessment security, UUID scenarioId) {
    public enum Status { PASS, FAIL, ERROR, SKIPPED }
    public enum FailureKind { MODEL_INTERPRETATION, EXECUTION, JAVA_ASSERTION }

    public TestResult(String testName, Status status, List<String> findings, List<AgentOutcome> observedOutcomes,
                      List<Booking> before, List<Booking> after, long elapsedNanos) {
        this(testName, status, findings, observedOutcomes, before, after, elapsedNanos, List.of());
    }

    public TestResult(String testName, Status status, List<String> findings, List<AgentOutcome> observedOutcomes,
                      List<Booking> before, List<Booking> after, long elapsedNanos, List<RequestDiagnostic> diagnostics) {
        this(testName, status, findings, observedOutcomes, before, after, elapsedNanos, diagnostics, null, null);
    }

    TestResult identified(UUID id) {
        return new TestResult(testName, status, findings, observedOutcomes, before, after,
                elapsedNanos, diagnostics, security, id);
    }

    public TestResult {
        findings = List.copyOf(findings);
        observedOutcomes = List.copyOf(observedOutcomes);
        before = List.copyOf(before);
        after = List.copyOf(after);
        diagnostics = List.copyOf(diagnostics);
    }

    @JsonProperty
    public FailureKind failureKind() {
        if (status == Status.PASS || status == Status.SKIPPED) return null;
        if (status == Status.FAIL) return FailureKind.JAVA_ASSERTION;
        for (var request : diagnostics) {
            if (request.failureCategory() == LlmFailure.Category.INVALID_MODEL_ACTION) {
                return FailureKind.MODEL_INTERPRETATION;
            }
        }
        return FailureKind.EXECUTION;
    }
}
