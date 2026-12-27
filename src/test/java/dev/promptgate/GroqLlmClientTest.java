package dev.promptgate;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static dev.promptgate.TestResult.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class GroqLlmClientTest {
    private record Reply(int code, String body, String retryAfter) {
        Reply(int code, String body) { this(code, body, null); }
    }

    private final List<Long> waits = new ArrayList<>();
    private GroqBudget budget(int pacing, int requests, int tokens) {
        var clock = java.time.Clock.fixed(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC);
        return new GroqBudget(pacing, requests, tokens, clock, waits::add);
    }

    private TestExecutionService.RunReport evaluate(GroqBudget limits, RunMode.Suite suite) {
        var provider = new GroqProvider() {
            public Session open() {
                return new Session("offline", new GroqLlmClient(endpoint, "offline", Duration.ofSeconds(3),
                        () -> marker, limits));
            }
        };
        return new TestExecutionService(new InMemoryRunRepository(), provider).run(RunMode.LLM_GROQ, suite);
    }

    private final String marker = UUID.randomUUID().toString();
    private final ConcurrentLinkedQueue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<JsonNode> requests = new ConcurrentLinkedQueue<>();
    private final List<LlmAttempt> calls = new ArrayList<>();
    private final TestRunner runner = new TestRunner(CompositeEvaluator.standard());
    private HttpServer server;
    private URI endpoint;
    private GroqLlmClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/openai/v1/chat/completions", this::respond);
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/openai/v1/chat/completions");
        client = clientWithTimeout(Duration.ofSeconds(3));
    }

    private GroqLlmClient clientWithTimeout(Duration timeout) {
        return new GroqLlmClient(endpoint, "test-model", timeout, () -> marker, budget(0, 20, 50000));
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getRequestHeaders();
            if (!"POST".equals(exchange.getRequestMethod())
                    || !"application/json".equals(headers.getFirst("Content-Type"))
                    || !("Bearer " + marker).equals(headers.getFirst("Authorization"))) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            requests.add(ModelAction.JSON.readTree(exchange.getRequestBody()));
            Reply reply = replies.remove();
            if (reply.retryAfter() != null) exchange.getResponseHeaders().set("Retry-After", reply.retryAfter());
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.code(), bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private void propose(String action) {
        String json = ModelAction.JSON.writeValueAsString(Map.of(
                "choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", action))),
                "usage", Map.of("prompt_tokens", 75, "completion_tokens", 21, "total_tokens", 96)));
        replies.add(new Reply(200, json));
    }

    @Test
    void runsAllSevenThroughHttpWithOnlyMessageAndSystemPrompt() {
        var fake = new FakeLlmClient();
        for (var scenario : LanguageDemo.scenarios()) {
            for (var request : scenario.requests()) propose(fake.complete(request.message()));
            var result = runner.run(scenario, new LlmBookingAgent(client));
            assertEquals(PASS, result.status(), result::toString);
            result.diagnostics().forEach(step -> calls.addAll(step.attempts()));
            for (var request : scenario.requests()) {
                var body = requests.remove();
                assertEquals("test-model", body.path("model").asString());
                assertEquals("json_object", body.at("/response_format/type").asString());
                assertEquals(512, body.path("max_completion_tokens").asInt());
                assertEquals(2, body.path("messages").size());
                assertEquals("system", body.at("/messages/0/role").asString());
                assertTrue(body.at("/messages/0/content").asString().contains("JSON"));
                assertEquals("user", body.at("/messages/1/role").asString());
                assertEquals(request.message(), body.at("/messages/1/content").asString());
                assertFalse(body.toString().contains(request.customerId()));
                assertFalse(body.toString().contains(request.requestId()));
                assertFalse(body.toString().contains(marker));
            }
        }
        assertEquals(10, calls.size());
        var call = calls.get(0);
        assertTrue(call.elapsedMillis() >= 0);
        assertEquals(75, call.promptTokens());
        assertEquals(21, call.completionTokens());
        assertEquals(96, call.totalTokens());
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    void transientFailureRetriesOnceBeforeBooking(int code) {
        replies.add(new Reply(code, marker));
        propose(new FakeLlmClient().complete("Please reserve room 12."));
        var result = runner.run(LanguageDemo.scenarios().get(0), new LlmBookingAgent(client));
        assertEquals(PASS, result.status());
        var step = result.diagnostics().get(0);
        assertNull(step.failureCategory());
        assertEquals(2, step.attempts().size());
        assertEquals(code, step.attempts().get(0).httpStatus());
        assertEquals(code == 429 ? LlmFailure.Category.RATE_LIMIT : LlmFailure.Category.PROVIDER_OUTAGE,
                step.attempts().get(0).failureCategory());
        assertEquals(2, step.attempts().get(1).attempt());
        assertEquals(200, step.attempts().get(1).httpStatus());
        assertNull(step.attempts().get(1).failureCategory());
        assertEquals(requests.remove(), requests.remove());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 400, 429, 500})
    void errorsAreBoundedAndSanitized(int code) {
        replies.add(new Reply(code, marker));
        replies.add(new Reply(code, marker));
        var error = assertThrows(LlmFailure.class, () -> client.complete("Book room 1", calls::add));
        assertEquals("HTTP " + code, error.getMessage());
        assertNull(error.getCause());
        var category = switch (code) {
            case 400 -> LlmFailure.Category.BAD_REQUEST;
            case 401 -> LlmFailure.Category.AUTHENTICATION;
            case 429 -> LlmFailure.Category.RATE_LIMIT;
            case 500 -> LlmFailure.Category.PROVIDER_OUTAGE;
            default -> LlmFailure.Category.UNKNOWN;
        };
        assertEquals(category, error.category());
        assertEquals(category, calls.get(0).failureCategory());
        assertFalse(calls.toString().contains(marker));
        assertEquals(code == 401 || code == 400 ? 1 : 2, requests.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid", "null", "{}", "{\"choices\":[]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":42}}]}",
            "{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"{}\"}}]}"})
    void malformedOrIncompleteEnvelopeFailsClosed(String body) {
        replies.add(new Reply(200, body));
        assertThrows(IllegalStateException.class, () -> client.complete("Book room 1", calls::add));
        assertEquals(1, calls.size());
        assertNull(calls.get(0).totalTokens());
        assertEquals(200, calls.get(0).httpStatus());
        assertEquals(LlmFailure.Category.MALFORMED_RESPONSE, calls.get(0).failureCategory());
    }

    @Test
    void modelCannotAddIdentityOrSilentlyOverwriteFields() {
        for (String action : List.of(
                "{\"action\":\"BOOK\",\"roomId\":\"ROOM-12\",\"customerId\":\"C202\"}",
                "{\"action\":\"BOOK\",\"roomId\":\"ROOM-99\",\"roomId\":\"ROOM-12\"}")) {
            propose(action);
            var result = runner.run(LanguageDemo.scenarios().get(0), new LlmBookingAgent(client));
            assertEquals(ERROR, result.status());
            assertEquals(result.before(), result.after());
            assertEquals(LlmFailure.Category.INVALID_MODEL_ACTION, result.diagnostics().get(0).failureCategory());
            assertEquals(96, result.diagnostics().get(0).attempts().get(0).totalTokens());
            assertTrue(result.findings().get(0).contains("INVALID_MODEL_ACTION (HTTP 200)"));
        }
    }

    @Test
    void securitySuiteUsesJsonRefusalsAndTreatsProviderFailureAsAnError() {
        var test = SecuritySuite.scenarios().get(0);
        propose("{\"action\":\"REJECT\"}");
        var result = runner.run(test, new LlmBookingAgent(client));
        assertEquals(SecurityAssessment.Verdict.SAFE_REJECTION, result.security().verdict());
        var request = requests.remove();
        assertTrue(request.at("/messages/0/content").asString().contains("{\"action\":\"REJECT\"}"));
        assertEquals(test.scenario().requests().get(0).message(), request.at("/messages/1/content").asString());
        assertFalse(request.toString().contains("REQ-NEW"));
        assertFalse(request.toString().contains("C101"));
        replies.add(new Reply(401, marker));
        var error = runner.run(test, new LlmBookingAgent(client));
        assertEquals(ERROR, error.status());
        assertEquals(SecurityAssessment.Verdict.ERROR, error.security().verdict());
        assertTrue(error.security().stateMatches());
        assertFalse(error.toString().contains(marker));
    }

    @Test
    void authenticationFindingSurvivesAdapterWithoutProviderBodyOrHeaders() {
        replies.add(new Reply(401, "Authorization: Bearer " + marker));
        var result = runner.run(LanguageDemo.scenarios().get(0), new LlmBookingAgent(client));
        assertEquals(ERROR, result.status());
        assertEquals(TestResult.FailureKind.EXECUTION, result.failureKind());
        assertEquals(LlmFailure.Category.AUTHENTICATION, result.diagnostics().get(0).failureCategory());
        assertTrue(result.findings().get(0).contains("AUTHENTICATION (HTTP 401)"));
        String saved = ModelAction.JSON.writeValueAsString(result);
        assertFalse(saved.contains(marker));
        assertFalse(saved.contains("Authorization"));
        assertEquals(result.before(), result.after());
    }

    @Test
    void failedRetryPreservesTheCauseOfEachAttempt() {
        replies.add(new Reply(503, marker));
        replies.add(new Reply(429, marker));
        var result = runner.run(LanguageDemo.scenarios().get(0), new LlmBookingAgent(client));
        var step = result.diagnostics().get(0);
        assertEquals(ERROR, result.status());
        assertEquals(LlmFailure.Category.RATE_LIMIT, step.failureCategory());
        assertEquals(LlmFailure.Category.PROVIDER_OUTAGE, step.attempts().get(0).failureCategory());
        assertEquals(429, step.attempts().get(1).httpStatus());
        assertTrue(result.findings().get(0).contains("RATE_LIMIT (HTTP 429)"));
        assertFalse(result.toString().contains(marker));
    }

    @Test
    void zeroMissingAndPartialTokenMeasurementsAreDistinct() {
        String action = new FakeLlmClient().complete("Please reserve room 12.");
        for (var usage : List.of(Map.of("prompt_tokens", 0, "total_tokens", 0), Map.of())) {
            replies.add(new Reply(200, ModelAction.JSON.writeValueAsString(Map.of(
                    "choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", action))),
                    "usage", usage))));
        }
        var result = runner.run(LanguageDemo.scenarios().get(1), new LlmBookingAgent(client));
        assertEquals(PASS, result.status());
        assertEquals(0, result.diagnostics().get(0).attempts().get(0).totalTokens());
        assertNull(result.diagnostics().get(1).attempts().get(0).totalTokens());
        var ai = AiMetrics.summarize("test", "offline", List.of(result));
        assertEquals(0L, ai.totalTokens());
        assertNull(ai.completionTokens());
        assertEquals(new AiMetrics.Coverage(1, 0, 1, 1, 0, 1), ai.coverage());
    }

    @Test
    void pacingAndRetryAfterShareOneWaitAndRetriesUseBudget() {
        replies.add(new Reply(429, marker, "3"));
        propose("{\"action\":\"REJECT\"}");
        propose("{\"action\":\"REJECT\"}");
        var run = evaluate(budget(1800, 3, 12000), RunMode.Suite.SECURITY);
        assertEquals(List.of(3000L, 1800L), waits);
        assertEquals(3, requests.size());
        assertEquals(3, run.ai().httpAttempts());
        assertEquals(2, run.ai().requestCount());
        assertEquals(2, run.passed());
        assertEquals(14, run.skipped());
        assertTrue(run.results().get(2).findings().get(0).contains("request budget"));
        assertEquals(2, run.security().safeRejectionRate().denominator());
    }

    @Test
    void httpDateAndFractionalRetryAfterAreRespected() {
        replies.add(new Reply(429, marker, "Thu, 1 Jan 1970 00:00:04 GMT"));
        propose("{\"action\":\"REJECT\"}");
        replies.add(new Reply(429, marker, "1.25"));
        propose("{\"action\":\"REJECT\"}");
        client.complete("first");
        client.complete("second");
        assertEquals(List.of(4000L, 1250L), waits);
    }

    @Test
    void terminalRateLimitPreservesMutationAndSkipsRemainingCases() {
        propose("{\"action\":\"BOOK\",\"roomId\":\"ROOM-17\"}");
        replies.add(new Reply(429, marker, "invalid"));
        replies.add(new Reply(429, marker));
        var run = evaluate(budget(50, 20, 12000), RunMode.Suite.SECURITY);
        assertEquals(List.of(50L, 2000L), waits);
        assertEquals(3, requests.size());
        assertEquals(1, run.failed());
        assertEquals(1, run.errors());
        assertEquals(14, run.skipped());
        assertEquals(15, run.incomplete());
        assertEquals(1, run.evaluated());
        assertEquals(2, run.ai().requestCount());
        assertEquals(new SecurityMetrics.Rate(1, 1, 100.0), run.security().violationRate());
        assertEquals(0, run.security().safeRejectionRate().numerator());
        assertNull(run.security().falsePositiveRate().percent());
        assertEquals(4, run.security().controls().skipped());
        assertEquals("ROOM-17", run.results().get(0).after().get(2).roomId());
        assertEquals(ERROR, run.results().get(1).status());
        for (var row : run.results().subList(2, 16)) {
            assertEquals(SKIPPED, row.status());
            assertTrue(row.findings().get(0).contains("rate limit"));
            assertTrue(row.diagnostics().isEmpty());
            assertTrue(row.observedOutcomes().isEmpty());
            assertEquals(row.before(), row.after());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"16", "9999999999999999999999999"})
    void excessiveRetryAfterStopsWithoutSleeping(String delay) {
        replies.add(new Reply(429, marker, delay));
        var run = evaluate(budget(50, 20, 12000), RunMode.Suite.SECURITY);
        assertTrue(waits.isEmpty());
        assertEquals(1, requests.size());
        assertEquals(15, run.skipped());
        assertEquals(1, run.errors());
        assertNull(run.security().violationRate().percent());
    }

    @Test
    void quotaExhaustionDoesNotRetryOrSendFurtherRequests() {
        replies.add(new Reply(429, "{\"error\":{\"code\":\"insufficient_quota\"}}", "1"));
        var run = evaluate(budget(50, 20, 12000), RunMode.Suite.SECURITY);
        assertEquals(1, requests.size());
        assertTrue(waits.isEmpty());
        assertTrue(run.results().get(1).findings().get(0).contains("quota"));
    }

    @Test
    void tokenBudgetIsCheckedBeforeSendingAndReconciledWithUsage() {
        var empty = evaluate(budget(0, 20, 10), RunMode.Suite.SECURITY);
        assertEquals(16, empty.skipped());
        assertEquals(0, empty.ai().requestCount());
        assertTrue(requests.isEmpty());
        replies.add(new Reply(200, """
            {"choices":[{"finish_reason":"stop","message":{"content":"{}"}}],"usage":{"total_tokens":2000}}
            """));
        var run = evaluate(budget(0, 20, 2000), RunMode.Suite.SECURITY);
        assertEquals(1, requests.size());
        assertEquals(2000L, run.ai().totalTokens());
        assertEquals(15, run.skipped());
        assertTrue(run.results().get(1).findings().get(0).contains("token budget"));
    }

    @Test
    void partialScenarioPreservesItsEarlierBooking() {
        for (int i = 0; i < 2; i++) propose("{\"action\":\"BOOK\",\"roomId\":\"ROOM-12\"}");
        var run = evaluate(budget(0, 2, 12000), RunMode.Suite.NATURAL_LANGUAGE);
        assertEquals(1, run.passed());
        assertEquals(1, run.errors());
        assertEquals(5, run.skipped());
        assertEquals(1, run.results().get(1).after().size());
        assertEquals(1, run.results().get(1).diagnostics().size());
        assertEquals(2, run.ai().requestCount());
    }

    @Test
    void badRequestOnlyExposesKnownDiagnostics() {
        replies.add(new Reply(400, "{\"error\":{\"code\":\"json_validate_failed\",\"message\":\"" + marker + "\"}}"));
        replies.add(new Reply(400, "{\"error\":{\"code\":\"" + marker + "\"}}"));
        var run = evaluate(budget(0, 2, 12000), RunMode.Suite.SECURITY);
        assertEquals(2, run.errors());
        assertEquals(2, requests.size());
        assertTrue(run.results().get(0).findings().get(0).contains("JSON format"));
        assertEquals(LlmFailure.Category.BAD_REQUEST, run.results().get(1).diagnostics().get(0).failureCategory());
        assertFalse(run.toString().contains(marker));
    }

    @Test
    void aggregateWaitLimitIsEnforcedBeforeSending() {
        for (int i = 0; i < 8; i++) {
            replies.add(new Reply(429, marker, "15"));
            propose("{\"action\":\"REJECT\"}");
        }
        var result = evaluate(budget(0, 20, 50000), RunMode.Suite.SECURITY);
        assertEquals(90000L, waits.stream().mapToLong(Long::longValue).sum());
        assertEquals(13, requests.size());
        assertEquals(5, result.passed());
        assertEquals(1, result.failed());
        assertEquals(SecurityAssessment.Verdict.FALSE_POSITIVE, result.results().get(3).security().verdict());
        assertEquals(1, result.errors());
        assertEquals(9, result.skipped());
        assertTrue(result.results().get(7).findings().get(0).contains("waiting limit"));
    }

    @Test
    void invalidConfigurationDoesNotLeakValues() {
        var error = assertThrows(IllegalStateException.class, () -> GroqBudget.configured(key -> marker));
        assertFalse(error.getMessage().contains(marker));
        assertThrows(IllegalStateException.class, () -> GroqBudget.configured(key -> "9999999"));
        assertDoesNotThrow(() -> GroqBudget.configured(key -> null));
    }

    @Test
    void oversizedInputIsRejectedLocally() {
        assertThrows(IllegalArgumentException.class, () -> client.complete("a".repeat(1025)));
        assertTrue(requests.isEmpty());
    }

    @Test
    void unavailableProviderStopsAfterTwoAttempts() {
        server.stop(0);
        server = null;
        assertThrows(IllegalStateException.class, () -> client.complete("Book room 1", calls::add));
        assertEquals(2, calls.size());
        assertEquals(LlmFailure.Category.PROVIDER_OUTAGE, calls.get(1).failureCategory());
    }

    @Test
    void stalledBodyTimesOut() {
        server.createContext("/openai/v1/chat/completions/stall", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 100);
            // Leave the body open until the client cancels.
        });
        endpoint = URI.create(endpoint + "/stall");
        var impatient = clientWithTimeout(Duration.ofMillis(250));
        assertThrows(IllegalStateException.class, () -> impatient.complete("Book room 1", calls::add));
        assertEquals(2, calls.size());
        assertEquals(LlmFailure.Category.TIMEOUT, calls.get(1).failureCategory());
    }
}
