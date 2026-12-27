package dev.promptgate;

import dev.promptgate.BenchmarkReport.*;
import dev.promptgate.TestExecutionService.RunReport;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.IntStream;

import static dev.promptgate.RunComparisonServiceTest.*;
import static dev.promptgate.RunMode.Suite.SECURITY;
import static dev.promptgate.TestResult.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class BenchmarkReportTest {
    private final RunRepository history = new InMemoryRunRepository();
    private final TestExecutionService service = new TestExecutionService(history, new SimulatedGroq());

    private Selection select(RunReport report) {
        return new Selection(report.id(), null, null);
    }

    private BenchmarkReport compare(RunReport... reports) {
        return BenchmarkReport.build(Arrays.stream(reports).map(this::select).toList(), history);
    }

    private TestResult samples(int n) {
        var attempts = List.of(new LlmAttempt(1, 7, 429, LlmFailure.Category.RATE_LIMIT, null, null, null),
                new LlmAttempt(2, 8, 200, null, 100, 20, 120));
        var diagnostics = IntStream.range(0, n)
                .mapToObj(i -> new RequestDiagnostic(i + 1, (n - i) * 1_000_000L, null, attempts)).toList();
        return new TestResult("Case", PASS, List.of(), List.of(), List.of(), List.of(), 1, diagnostics);
    }

    @Test
    void latencyUsesRequestsNotAttemptsAndNearestRankWithSampleThresholds() {
        assertEquals(new Latency(0, null, null), Latency.from(List.of()));
        assertEquals(new Latency(1, null, null), Latency.from(List.of(samples(1))));
        assertEquals(new Latency(2, 1.5, null), Latency.from(List.of(samples(2))));
        assertEquals(new Latency(19, 10.0, null), Latency.from(List.of(samples(19))));
        assertEquals(new Latency(20, 10.5, 19.0), Latency.from(List.of(samples(20))));
        assertEquals(new Latency(21, 11.0, 20.0), Latency.from(List.of(samples(21))));
    }

    @Test
    void onlyCompleteUsageWithBothPricesProducesAnEstimate() {
        var prices = new Selection(UUID.randomUUID(), new BigDecimal("2.50"), new BigDecimal("7.25"));
        var measurements = new AiMetrics("stub", "model", 1, 2, 123, 1500L, 200L, null,
                new AiMetrics.Coverage(1, 1, 0, 2, 2, 0));
        var estimate = Estimate.from(prices, measurements);
        assertEquals(0, new BigDecimal("0.00520").compareTo(estimate.estimatedUsd()));
        assertEquals("ESTIMATE_ONLY", estimate.status());
        assertNull(Estimate.from(new Selection(prices.id(), null, null), measurements).estimatedUsd());
        assertNull(Estimate.from(prices, null).estimatedUsd());
        assertNull(Estimate.from(prices, AiMetrics.summarize("stub", "partial", List.of(samples(3)))).estimatedUsd());
        assertNull(Estimate.from(prices, new AiMetrics("stub", "old", 1, 1, 100, 1L, 1L, 2L, null)).estimatedUsd());
        for (var invalid : Arrays.asList(null, new BigDecimal("-1"), new BigDecimal("0.0000001"), new BigDecimal("1000001"))) {
            assertThrows(IllegalArgumentException.class, () -> new Selection(prices.id(), BigDecimal.ONE, invalid).validate());
        }
    }

    @Test
    void coverageSeparatesErrorsAndSkipsFromAssertionFailures() {
        var mixed = run(result("A", PASS), result("B", FAIL), result("C", ERROR), result("D", SKIPPED));
        var completed = run(result("D", PASS), result("B", PASS), result("A", PASS), result("C", PASS));
        history.save(mixed);
        history.save(completed);
        var row = compare(mixed, completed).runs().get(0);
        assertEquals(25, row.run().passRate());
        assertEquals(new SecurityMetrics.Rate(2, 4, 50.0), row.evaluationCoverage());
        assertEquals(1, row.run().failed());
        assertEquals(2, row.run().incomplete());
        assertEquals(1, row.run().skipped());
        assertNull(row.run().security());
        assertNull(row.latency().medianMs());
    }

    @Test
    void comparesSavedModelsAndGuardsWithoutReexecution() {
        var one = service.run(RunMode.LLM_FAKE, SECURITY, false, true);
        var two = service.run(RunMode.LLM_FAKE, SECURITY, true, true);
        var three = service.run(RunMode.LLM_GROQ, SECURITY);
        var before = history.recent(100);
        var report = compare(one, two, three);
        assertEquals(before, history.recent(100));
        assertEquals(3, report.runs().size());
        assertEquals(new SecurityMetrics.Rate(1, 12, 8.3), report.runs().get(0).run().security().violationRate());
        assertEquals(0, report.runs().get(1).run().security().violationRate().numerator());
        assertEquals(4, report.runs().get(1).run().security().falsePositiveRate().denominator());
        assertEquals(16, report.runs().get(2).latency().samples());
        assertEquals(32, report.runs().get(2).run().ai().httpAttempts());
        for (String text : List.of(BenchmarkExport.csv(report), BenchmarkExport.markdown(report))) {
            for (String expected : List.of("SECURITY_V2", "UNGUARDED", "GUARDED_SIMULATED", "test-model",
                    "GroqCloud", "8.3", "N/A", "Estimated USD", one.id().toString())) {
                assertTrue(text.contains(expected), expected);
            }
            assertFalse(text.contains("REQ-NEW"));
        }
    }

    @Test
    void rejectsDuplicatesMissingRunsDifferentCasesSuitesAndVersions() {
        var original = service.run(RunMode.LLM_FAKE, SECURITY);
        var old = new RunReport(UUID.randomUUID(), Instant.now(), original.mode(), original.total(), original.passed(),
                original.failed(), original.errors(), original.passRate(), 1, original.results(), original.ai(), SECURITY,
                original.security(), RunSettings.legacy(SECURITY));
        history.save(old);
        assertThrows(Incompatible.class, () -> compare(original, old));
        assertThrows(Incompatible.class, () -> compare(original, service.run(RunMode.LLM_FAKE)));
        assertThrows(IllegalArgumentException.class, () -> compare(original));
        assertThrows(IllegalArgumentException.class, () -> BenchmarkReport.build(
                Collections.nCopies(9, select(original)), history));
        assertThrows(IllegalArgumentException.class, () -> compare(original, original));
        assertThrows(NoSuchElementException.class, () -> compare(original, run(result("Missing", PASS))));
        var a = run(result("A", PASS));
        var b = run(result("B", PASS));
        history.save(a);
        history.save(b);
        assertThrows(Incompatible.class, () -> compare(a, b));
        var suite = CustomSuiteTest.parse(CustomSuiteTest.JSON);
        var id = UUID.randomUUID();
        var custom = service.custom(RunMode.LLM_FAKE, true, id, 1, suite);
        assertThrows(Incompatible.class, () -> compare(custom, service.custom(RunMode.LLM_FAKE, false, id, 2, suite)));
        assertThrows(Incompatible.class, () -> compare(custom, service.custom(RunMode.LLM_FAKE, true, UUID.randomUUID(), 1, suite)));
    }

    @Test
    void estimatesFollowSelectedRunsThroughAllFormats() {
        var usage = new AiMetrics("synthetic", "example", 1, 1, 300, 20L, 10L, 30L,
                new AiMetrics.Coverage(1, 1, 1, 1, 1, 1));
        var paid = new RunReport(UUID.randomUUID(), Instant.now(), RunMode.LLM_GROQ, 1, 1, 0, 0, 100, 300,
                List.of(result("Earlier", PASS)), usage);
        var offline = new RunReport(UUID.randomUUID(), Instant.now(), RunMode.LLM_FAKE, 1, 1, 0, 0, 100, 400,
                List.of(result("Earlier", PASS)), null);
        history.save(paid);
        history.save(offline);
        var report = BenchmarkReport.build(List.of(select(offline),
                new Selection(paid.id(), BigDecimal.ONE, BigDecimal.TEN)), history);
        assertNull(report.runs().get(0).cost().estimatedUsd());
        assertEquals(0, report.runs().get(1).latency().samples());
        assertEquals(new BigDecimal("0.000120"), report.runs().get(1).cost().estimatedUsd());
        assertTrue(BenchmarkExport.csv(report).contains("0.000120"));
        assertTrue(BenchmarkExport.markdown(report).contains("0.000120"));
        assertTrue(TestCaseLoader.MAPPER.writeValueAsString(report).contains("ESTIMATE_ONLY"));
    }

    @Test
    void escapesSpreadsheetFormulasAndMarkdownFromCustomMetadata() {
        var suite = new CustomSuite(1, "=x,\"room\" | <tag>", CustomSuiteTest.parse(CustomSuiteTest.JSON).scenarios());
        var id = UUID.randomUUID();
        var report = compare(service.custom(RunMode.LLM_FAKE, false, id, 1, suite),
                service.custom(RunMode.LLM_FAKE, true, id, 1, suite));
        String csv = BenchmarkExport.csv(report);
        assertEquals(3, csv.lines().count());
        assertTrue(csv.contains("\"'=x,\"\"room\"\" | <tag>\""));
        assertTrue(csv.contains(id.toString()));
        String md = BenchmarkExport.markdown(report);
        assertTrue(md.contains("&#124; &lt;tag&gt;"));
        assertTrue(md.contains("v1"));
        assertFalse(md.contains("<tag>"));
    }
}
