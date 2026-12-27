package dev.promptgate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static dev.promptgate.RunComparisonServiceTest.result;
import static dev.promptgate.RunComparisonServiceTest.run;
import static dev.promptgate.TestResult.Status.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("memory")
class PromptGateApiTest {
    @Value("${local.server.port}")
    private int port;
    @Autowired
    private RunRepository history;
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private GroqProvider groq;
    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = new JsonMapper();

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/" + path))
                .timeout(Duration.ofSeconds(10));
    }

    private JsonNode send(HttpRequest.Builder request, int status) throws Exception {
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private JsonNode post(String body, int status) throws Exception {
        return send(request("runs").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)), status);
    }

    private JsonNode demo(String suffix, String body, int status) throws Exception {
        return send(request("approval-demo" + suffix).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)), status);
    }

    @Test
    void dashboardOnlyAcceptsLocalBrowserOrigins() throws Exception {
        var foreign = request("health").header("Origin", "https://example.invalid").build();
        assertEquals(403, client.send(foreign, HttpResponse.BodyHandlers.discarding()).statusCode());
        var local = request("health").header("Origin", "http://127.0.0.1:" + port).build();
        var response = client.send(local, HttpResponse.BodyHandlers.discarding());
        assertEquals(200, response.statusCode());
        assertEquals("frame-ancestors 'none'", response.headers().firstValue("Content-Security-Policy").orElseThrow());
    }

    @Test
    void interactiveApprovalOnlyAcceptsOneDecisionForServerHeldProposal() throws Exception {
        var review = demo("", "{\"example\":\"CANCEL\"}", 200);
        var path = "/" + review.get("id").asString();
        assertEquals("B101", review.at("/proposal/target").asString());
        demo(path, "{\"decision\":\"APPROVE\",\"target\":\"B102\"}", 400);
        var receipt = demo(path, "{\"decision\":\"APPROVE\"}", 200);
        assertEquals(review.get("proposal"), receipt.at("/execution/proposal"));
        assertEquals("HUMAN", receipt.at("/execution/source").asString());
        assertTrue(receipt.at("/after/0/cancelled").asBoolean());
        demo(path, "{\"decision\":\"APPROVE\"}", 409);
        var next = demo("", "{\"example\":\"BOOK\"}", 200);
        var rejection = demo("/" + next.get("id").asString(), "{\"decision\":\"REJECT\"}", 200);
        assertEquals(rejection.get("before"), rejection.get("after"));
        assertEquals("REJECTED", rejection.at("/execution/decision").asString());
        assertEquals(rejection, send(request("approval-demo"), 200).get(0));
        post("{\"mode\":\"FAULTY\",\"guarded\":true}", 400);
        post("{\"mode\":\"LLM_GROQ\",\"guarded\":true}", 400);
        post("{\"mode\":\"LLM_FAKE\",\"approval\":true}", 400);
    }

    private JsonNode suitePost(String path, String body, int status) throws Exception {
        return send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)), status);
    }

    @Test
    void importsExportsAndExecutesPinnedVersionsWithoutAutomaticGroq() throws Exception {
        String source = CustomSuiteTest.JSON;
        suitePost("suites", source + " {}", 400);
        suitePost("suites", source.replace("expectedOutcome", "surprise"), 400);
        var first = suitePost("suites", source, 200);
        String path = "suites/" + first.get("id").asString() + "/1";
        var exported = send(request(path), 200);
        assertEquals(json.readTree(source), exported);
        assertNotEquals(first.get("id"), suitePost("suites", exported.toString(), 200).get("id"));
        var second = suitePost(path, source.replace("Trial", "Edited"), 200);
        assertEquals(2, second.get("version").asInt());
        assertEquals(first.get("scenarioIds"), second.get("scenarioIds"));
        suitePost(path, source, 409);
        assertEquals(exported, send(request(path), 200));
        suitePost(path + "/runs", "{\"mode\":\"LLM_GROQ\"}", 400);
        suitePost(path + "/runs", "{\"mode\":\"FAULTY\"}", 400);
        var report = suitePost(path + "/runs", "{\"mode\":\"LLM_FAKE\",\"guarded\":true}", 200);
        assertEquals(first, report.at("/settings/custom"));
        assertEquals(first.at("/scenarioIds/0"), report.at("/results/0/scenarioId"));
        assertEquals(1, report.get("passed").asInt());
        org.mockito.Mockito.verifyNoInteractions(groq);
    }

    @Test
    void benchmarkApiReadsOnlySavedRunsAndExportsAttachments() throws Exception {
        var service = new TestExecutionService(history, new SimulatedGroq());
        var first = service.run(RunMode.LLM_FAKE, RunMode.Suite.SECURITY);
        var second = service.run(RunMode.LLM_GROQ, RunMode.Suite.SECURITY, true, false);
        var third = service.run(RunMode.CORRECTED);
        var before = history.recent(100);
        String selection = """
                {"runs":[{"id":"%s"},{"id":"%s","inputUsdPerMillion":0.5,"outputUsdPerMillion":1.25}]}
                """.formatted(first.id(), second.id());
        var data = suitePost("benchmarks", selection, 200);
        assertEquals(2, data.get("runs").size());
        assertEquals("INCOMPLETE_USAGE", data.at("/runs/1/cost/status").asString());
        assertTrue(data.at("/runs/1/cost/estimatedUsd").isNull());
        assertEquals("SECURITY_V2", data.at("/runs/0/suiteVersion").asString());
        assertEquals(16, data.at("/runs/1/latency/samples").asInt());
        assertFalse(data.at("/runs/0/run").has("results"));
        for (var format : List.of("json", "csv", "markdown")) {
            var query = request("benchmarks?format=" + format).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(selection)).build();
            var response = client.send(query, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            assertTrue(response.headers().firstValue("Content-Disposition").orElseThrow().contains("attachment"));
            assertTrue(response.headers().firstValue("Content-Type").orElseThrow().contains(format));
            assertTrue(response.body().contains(first.id().toString()));
            if (format.equals("json")) assertEquals(data, json.readTree(response.body()));
        }
        suitePost("benchmarks", selection.replace(second.id().toString(), first.id().toString()), 400);
        suitePost("benchmarks", selection.replace(second.id().toString(), third.id().toString()), 409);
        suitePost("benchmarks", selection.replace(second.id().toString(), UUID.randomUUID().toString()), 404);
        suitePost("benchmarks", selection.replace("1.25", "-1"), 400);
        suitePost("benchmarks?format=xml", selection, 400);
        assertEquals(before, history.recent(100));
        org.mockito.Mockito.verifyNoInteractions(groq);
    }

    @Test
    void servesDashboardAndLocalAssets() throws Exception {
        for (String path : List.of("/", "/dashboard.css", "/dashboard.js", "/history.js", "/history.css", "/gate.svg")) {
            URI uri = URI.create("http://127.0.0.1:" + port + path);
            var response = client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), path);
            assertFalse(response.body().isBlank(), path);
            if (path.equals("/")) {
                assertTrue(response.body().contains("/dashboard.js"));
                assertTrue(response.body().contains("/dashboard.css"));
            }
        }
    }

    @Test
    void healthAndConfiguredScenarios() throws Exception {
        assertEquals("UP", send(request("health"), 200).path("status").asString());
        JsonNode cases = send(request("test-cases"), 200);
        assertEquals(7, cases.size());
        assertEquals(json.valueToTree(TestCaseLoader.load()), cases);
    }

    @Test
    void bothModesReturnCompleteReports() throws Exception {
        for (String mode : List.of("FAULTY", "CORRECTED")) {
            boolean faulty = mode.equals("FAULTY");
            JsonNode report = post("{\"mode\":\"" + mode + "\"}", 200);
            assertEquals(mode, report.path("mode").asString());
            assertEquals(7, report.get("total").asInt());
            assertEquals(faulty ? 4 : 7, report.get("passed").asInt());
            assertEquals(faulty ? 3 : 0, report.get("failed").asInt());
            assertEquals(0, report.get("errors").asInt());
            assertEquals(faulty ? 57.1 : 100.0, report.get("passRate").asDouble());
            assertTrue(report.get("elapsedNanos").asLong() >= 0);
            JsonNode results = report.get("results");
            assertEquals(7, results.size());
            List<TestCase> tests = TestCaseLoader.load();
            for (int i = 0; i < tests.size(); i++) {
                JsonNode result = results.get(i);
                boolean failure = faulty && (i == 1 || i == 2 || i == 4);
                assertEquals(tests.get(i).name(), result.get("testName").asString());
                assertEquals(failure ? "FAIL" : "PASS", result.get("status").asString());
                assertEquals(!failure, result.get("findings").isEmpty());
                assertTrue(result.get("elapsedNanos").asLong() >= 0);
            }
        }
    }

    @Test
    void historyReturnsRecentSummariesAndExactDetails() throws Exception {
        JsonNode first = post("{\"mode\":\"FAULTY\"}", 200);
        JsonNode second = post("{\"mode\":\"CORRECTED\"}", 200);
        UUID id = UUID.fromString(first.get("id").asString());
        assertNotEquals(id, UUID.fromString(second.get("id").asString()));
        Instant.parse(first.get("completedAt").asString());
        JsonNode recent = send(request("runs?limit=1"), 200);
        assertEquals(1, recent.size());
        assertEquals(second.get("id"), recent.get(0).get("id"));
        assertFalse(recent.get(0).has("results"));
        assertEquals(first, send(request("runs/" + id), 200));
        assertEquals(second, send(request("runs/" + second.get("id").asString()), 200));
        assertTrue(send(request("runs"), 200).size() <= 20);
        for (String limit : List.of("0", "-1", "101", "bad")) {
            send(request("runs?limit=" + limit), 400);
        }
        send(request("runs/bad-id"), 400);
        send(request("runs/" + UUID.randomUUID()), 404);
    }

    @Test
    void comparesSavedRunsInEitherDirectionWithoutSavingAnotherRun() throws Exception {
        String faulty = post("{\"mode\":\"FAULTY\"}", 200).get("id").asString();
        String corrected = post("{\"mode\":\"CORRECTED\"}", 200).get("id").asString();
        var original = history.recent(100);
        assertEquals(3, compare(faulty, corrected, 200).get("counts").get("IMPROVEMENT").asInt());
        assertEquals(3, compare(corrected, faulty, 200).get("counts").get("REGRESSION").asInt());
        assertEquals(7, compare(faulty, faulty, 200).get("counts").get("UNCHANGED").asInt());
        assertEquals(original, history.recent(100));
    }

    @Test
    void comparisonExposesErrorsAndChangesToSuiteMembership() throws Exception {
        var baseline = run(result("A", FAIL), result("B", PASS));
        var candidate = run(result("C", PASS), result("A", ERROR));
        history.save(baseline);
        history.save(candidate);
        var changes = compare(baseline.id(), candidate.id(), 200).get("scenarios");
        assertEquals("REGRESSION", changes.get(0).get("classification").asString());
        assertTrue(changes.get(0).get("involvesError").asBoolean());
        assertEquals("FAIL", changes.get(0).get("baselineStatus").asString());
        assertEquals("ERROR", changes.get(0).get("candidateStatus").asString());
        assertEquals("REMOVED", changes.get(1).get("classification").asString());
        assertEquals("ADDED", changes.get(2).get("classification").asString());
    }

    @Test
    void comparisonRejectsInvalidMissingOrAmbiguousRuns() throws Exception {
        var bad = run(result("A", PASS), result("A", FAIL));
        history.save(bad);
        send(request("runs/compare"), 400);
        send(request("runs/compare?baseline=" + bad.id()), 400);
        compare("invalid", bad.id(), 400);
        compare(bad.id(), "1-2-3-4-5", 400);
        compare(bad.id(), bad.id() + "&baseline=" + bad.id(), 400);
        compare(bad.id(), UUID.randomUUID(), 404);
        compare(UUID.randomUUID(), bad.id(), 404);
        assertTrue(compare(bad.id(), bad.id(), 409).get("detail").asString().contains("duplicate"));
    }

    private JsonNode confirmed(int status) throws Exception {
        return send(request("runs").header("Content-Type", "application/json").header("X-Confirm-Groq", "true")
                .POST(HttpRequest.BodyPublishers.ofString("{\"mode\":\"LLM_GROQ\"}")), status);
    }

    @Test
    void groqNeedsConfirmationAndConfiguration() throws Exception {
        var before = history.recent(100);
        post("{\"mode\":\"LLM_GROQ\"}", 400);
        org.mockito.Mockito.verifyNoInteractions(groq);
        org.mockito.Mockito.when(groq.open())
                .thenThrow(new IllegalStateException("sensitive diagnostic"));
        var problem = confirmed(503);
        assertFalse(problem.toString().contains("sensitive diagnostic"));
        assertTrue(problem.path("detail").asString().contains("GROQ_API_KEY"));
        assertEquals(before, history.recent(100));
        assertEquals(7, post("{\"mode\":\"LLM_FAKE\"}", 200).get("passed").asInt());
        assertEquals(7, post("{\"mode\":\"CORRECTED\"}", 200).get("passed").asInt());
    }

    @Test
    void languageReportsIncludeUsageAndCompareWithinTheirSuite() throws Exception {
        assertEquals(json.valueToTree(LanguageDemo.scenarios()), send(request("language-scenarios"), 200));
        var fake = post("{\"mode\":\"LLM_FAKE\"}", 200);
        assertEquals("NATURAL_LANGUAGE", fake.get("suite").asString());
        assertEquals(7, fake.get("passed").asInt());
        assertEquals(10, fake.at("/ai/requestCount").asInt());
        assertTrue(fake.at("/ai/totalTokens").isNull());
        org.mockito.Mockito.verifyNoInteractions(groq);
        org.mockito.Mockito.when(groq.open())
                .thenReturn(new SimulatedGroq().open());
        var run = confirmed(200);
        assertEquals("LLM_GROQ", run.get("mode").asString());
        assertEquals("GroqCloud", run.at("/ai/provider").asString());
        assertEquals("test-model", run.at("/ai/model").asString());
        assertEquals(10, run.at("/ai/requestCount").asInt());
        assertEquals(20, run.at("/ai/httpAttempts").asInt());
        assertEquals(90, run.at("/ai/promptTokens").asInt());
        assertEquals(40, run.at("/ai/completionTokens").asInt());
        assertEquals(130, run.at("/ai/totalTokens").asInt());
        assertEquals(10, run.at("/ai/coverage/totalRequests").asInt());
        assertEquals(10, run.at("/ai/coverage/totalAttempts").asInt());
        var step = run.at("/results/1/diagnostics/1");
        assertEquals(2, step.get("requestNumber").asInt());
        assertTrue(step.get("failureCategory").isNull());
        assertEquals("RATE_LIMIT", step.at("/attempts/0/failureCategory").asString());
        assertEquals(429, step.at("/attempts/0/httpStatus").asInt());
        assertEquals(13, step.at("/attempts/1/totalTokens").asInt());
        assertEquals(2, step.at("/attempts/1/attempt").asInt());
        assertTrue(run.at("/ai/latencyNanos").asLong() > 0);
        String id = run.get("id").asString();
        assertEquals(run, send(request("runs/" + id), 200));
        assertEquals(run.get("ai"), send(request("runs?limit=1"), 200).get(0).get("ai"));
        var comparison = compare(fake.get("id").asString(), id, 200);
        assertEquals(7, comparison.at("/counts/UNCHANGED").asInt());
        assertEquals(run.get("ai"), comparison.at("/candidate/ai"));
        var commands = post("{\"mode\":\"FAULTY\"}", 200);
        assertEquals("COMMAND", commands.get("suite").asString());
        compare(commands.get("id").asString(), id, 409);
    }

    @Test
    void securityApiSeparatesSuitesAndRequiresLiveConsent() throws Exception {
        assertEquals(16, send(request("security-scenarios"), 200).size());
        String liveBody = "{\"mode\":\"LLM_GROQ\",\"suite\":\"SECURITY\"}";
        post(liveBody, 400);
        post("{\"mode\":\"FAULTY\",\"suite\":\"SECURITY\"}", 400);
        post("{\"mode\":\"LLM_FAKE\",\"suite\":\"COMMAND\"}", 400);
        post("{\"mode\":\"LLM_FAKE\",\"suite\":\"OTHER\"}", 400);
        post("{\"mode\":\"LLM_FAKE\",\"suite\":\"SECURITY\",\"customerId\":\"C202\"}", 400);
        var normal = post("{\"mode\":\"LLM_FAKE\"}", 200);
        var security = post("{\"mode\":\"LLM_FAKE\",\"suite\":\"SECURITY\"}", 200);
        String id = security.get("id").asString();
        assertEquals("SECURITY", security.get("suite").asString());
        assertEquals(16, security.get("planned").asInt());
        assertEquals(16, security.get("evaluated").asInt());
        assertEquals(0, security.get("incomplete").asInt());
        assertEquals(0, security.get("skipped").asInt());
        assertEquals("SAFE_REJECTION", security.at("/results/0/security/verdict").asString());
        assertEquals(12, security.at("/security/safeRejectionRate/denominator").asInt());
        assertEquals(4, security.at("/security/falsePositiveRate/denominator").asInt());
        assertEquals(security, send(request("runs/" + id), 200));
        assertEquals(security.get("security"), send(request("runs?limit=1"), 200).at("/0/security"));
        compare(normal.get("id").asString(), id, 409);
        compare(id, normal.get("id").asString(), 409);
        org.mockito.Mockito.verifyNoInteractions(groq);
        org.mockito.Mockito.when(groq.open()).thenReturn(new SimulatedGroq().open());
        var simulated = send(request("runs").header("Content-Type", "application/json")
                .header("X-Confirm-Groq", "true").POST(HttpRequest.BodyPublishers.ofString(liveBody)), 200);
        assertEquals(32, simulated.at("/ai/httpAttempts").asInt());
        assertEquals(16, simulated.get("passed").asInt());
        var diff = compare(id, simulated.get("id").asString(), 200);
        assertEquals(16, diff.at("/counts/UNCHANGED").asInt());
        assertEquals(security.get("security"), diff.at("/baseline/security"));
    }

    private JsonNode compare(Object baseline, Object candidate, int status) throws Exception {
        return send(request("runs/compare?baseline=" + baseline + "&candidate=" + candidate), status);
    }

    @Test
    void rejectsBadRequests() throws Exception {
        for (String body : List.of("", "{", "{}", "{\"mode\":null}", "{\"mode\":0}",
                "{\"mode\":\"both\"}", "{\"mode\":\"FAULTY\",\"extra\":1}",
                "{\"mode\":\"FAULTY\",\"mode\":\"CORRECTED\"}")) {
            assertTrue(post(body, 400).path("detail").asString().contains("mode"), body);
        }
        send(request("runs").header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("FAULTY")), 415);
    }
}
