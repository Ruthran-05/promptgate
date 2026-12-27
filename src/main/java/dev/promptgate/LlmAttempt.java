package dev.promptgate;

/** One transport attempt. Only numeric measurements and an allowlisted category cross the boundary. */
public record LlmAttempt(int attempt, long elapsedMillis, Integer httpStatus,
                         LlmFailure.Category failureCategory,
                         Integer promptTokens, Integer completionTokens, Integer totalTokens) {
}
