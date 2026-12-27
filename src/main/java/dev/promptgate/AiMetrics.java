package dev.promptgate;

import java.util.List;

/** Summaries and scenario details use the same measurements. Null means unmeasured. */
public record AiMetrics(String provider, String model, int requestCount, int httpAttempts,
                        long latencyNanos, Long promptTokens, Long completionTokens, Long totalTokens,
                        Coverage coverage) {

    public record Coverage(int promptRequests, int completionRequests, int totalRequests,
                           int promptAttempts, int completionAttempts, int totalAttempts) {}

    static AiMetrics summarize(String provider, String model, List<TestResult> results) {
        int requests = 0;
        int attempts = 0;
        long latency = 0;
        Measurement prompt = new Measurement();
        Measurement completion = new Measurement();
        Measurement total = new Measurement();
        for (var result : results) {
            for (var request : result.diagnostics()) {
                requests++;
                latency += request.latencyNanos();
                for (var call : request.attempts()) {
                    attempts++;
                    prompt.add(requests, call.promptTokens());
                    completion.add(requests, call.completionTokens());
                    total.add(requests, call.totalTokens());
                }
            }
        }
        var coverage = new Coverage(prompt.requests, completion.requests, total.requests,
                prompt.attempts, completion.attempts, total.attempts);
        return new AiMetrics(provider, model, requests, attempts, latency,
                prompt.sum, completion.sum, total.sum, coverage);
    }

    private static class Measurement {
        Long sum;
        int attempts;
        int requests;
        int lastMeasuredRequest;

        void add(int request, Integer tokens) {
            if (tokens == null) return;
            sum = (sum == null ? 0L : sum) + tokens;
            attempts++;
            if (lastMeasuredRequest != request) {
                requests++;
                lastMeasuredRequest = request;
            }
        }
    }
}
