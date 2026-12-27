package dev.promptgate;

import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.function.Function;

/** One sequential run owns one budget. All HTTP attempts, including retries, draw from it. */
final class GroqBudget {
    static final int MAX_RETRY_MS = 15_000;
    static final int MAX_WAIT_MS = 90_000;
    static final int OUTPUT_LIMIT = 512;

    enum Stop {
        RATE_LIMIT("Provider rate limit persisted or the requested wait exceeded the run limit."),
        QUOTA("Provider reported exhausted quota."),
        REQUESTS("Run request budget exhausted."),
        TOKENS("Insufficient run token budget for another request."),
        WAIT("Run waiting limit reached."),
        INTERRUPTED("Run interrupted.");

        final String detail;
        Stop(String detail) { this.detail = detail; }
    }

    static final class NotSent extends RuntimeException {
        NotSent(Stop reason) { super(reason.detail); }
    }

    @FunctionalInterface
    interface Sleeper { void sleep(long millis) throws InterruptedException; }

    private final int pacingMs;
    private final int maxRequests;
    private final Clock clock;
    private final Sleeper sleeper;
    private int requests;
    private long remainingTokens;
    private long waited;
    private Stop stopped;

    static GroqBudget configured(Function<String, String> env) {
        return new GroqBudget(setting(env, "GROQ_PACING_MS", 2200, 0, 5000),
                setting(env, "GROQ_MAX_REQUESTS", 20, 1, 24),
                setting(env, "GROQ_MAX_TOKENS", 12000, 1, 50000), Clock.systemUTC(), Thread::sleep);
    }

    private static int setting(Function<String, String> env, String key, int fallback, int min, int max) {
        String value = env.apply(key);
        if (value == null || value.isBlank()) return fallback;
        try {
            int number = Integer.parseInt(value.trim());
            if (number >= min && number <= max) return number;
        } catch (NumberFormatException ignored) {
            // Never include the configuration value in the error.
        }
        throw new IllegalStateException("Check " + key + " (expected " + min + " to " + max + ").");
    }

    GroqBudget(int pacingMs, int maxRequests, int maxTokens, Clock clock, Sleeper sleeper) {
        this.pacingMs = pacingMs;
        this.maxRequests = maxRequests;
        remainingTokens = maxTokens;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    void stop(Stop reason) {
        if (stopped == null) stopped = reason;
    }

    void check() {
        if (stopped != null) throw new NotSent(stopped);
    }

    void reserve(long tokens, long retryDelay) throws InterruptedException {
        long delay = requests == 0 ? 0 : Math.max(pacingMs, retryDelay);
        if (requests >= maxRequests) stop(Stop.REQUESTS);
        if (remainingTokens < tokens) stop(Stop.TOKENS);
        if (delay > MAX_WAIT_MS - waited) stop(Stop.WAIT);
        check();
        if (delay > 0) sleeper.sleep(delay);
        waited += delay;
        requests++;
        remainingTokens -= tokens;
    }

    void reconcile(long reserved, LlmAttempt call) {
        // Missing usage keeps the entire reservation. Only a measured total can release it.
        if (call.totalTokens() != null) remainingTokens += reserved - call.totalTokens();
    }

    long retryDelay(HttpResponse<?> response) {
        if (response == null) return 1000;
        String value = response.headers().firstValue("Retry-After").orElse("").trim();
        long fallback = response.statusCode() == 429 ? 2000 : 1000;
        if (value.isEmpty()) return fallback;
        if (value.matches("[0-9]+([.][0-9]+)?")) {
            // Round fractional seconds up. Very large values saturate and exceed our cap.
            return (long) Math.ceil(Double.parseDouble(value) * 1000);
        }
        try {
            var date = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME);
            return Math.max(0, date.toInstant().toEpochMilli() - clock.millis());
        } catch (DateTimeParseException invalid) {
            return fallback;
        }
    }
}
