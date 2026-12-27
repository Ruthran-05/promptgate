package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;

import java.math.BigDecimal;
import java.util.*;

/** A read-only projection of saved evidence. No providers or current suite definitions are involved. */
public record BenchmarkReport(int schemaVersion, String latencyMethod, String costNotice, List<Row> runs) {
    static final String LATENCY = "Elapsed milliseconds per recorded request, including failures and retries. "
            + "Median requires 2 samples. Nearest-rank p95 requires 20.";
    static final String COST = "Estimates only. Actual billing may differ. Prices are USD per million input and output tokens.";

    public record Selection(UUID id, BigDecimal inputUsdPerMillion, BigDecimal outputUsdPerMillion) {
        void validate() {
            if (id == null) throw new IllegalArgumentException("A saved run ID is required.");
            if (inputUsdPerMillion == null && outputUsdPerMillion == null) return;
            for (var price : new BigDecimal[] { inputUsdPerMillion, outputUsdPerMillion }) {
                if (price == null || price.scale() < -6 || price.scale() > 6 || price.signum() < 0
                        || price.compareTo(BigDecimal.valueOf(1_000_000)) > 0) {
                    throw new IllegalArgumentException("Enter both prices between 0 and 1000000 with up to six decimals, or omit both.");
                }
            }
        }
    }

    public record Row(RunSummary run, String suiteVersion, String execution, SecurityMetrics.Rate evaluationCoverage,
                      Latency latency, Estimate cost) {}

    public record Latency(int samples, Double medianMs, Double p95Ms) {
        static Latency from(List<TestResult> results) {
            long[] times = results.stream().flatMap(result -> result.diagnostics().stream())
                    .mapToLong(RequestDiagnostic::latencyNanos).filter(value -> value >= 0).sorted().toArray();
            int n = times.length;
            // Convert before addition so the midpoint cannot overflow a long.
            Double median = n < 2 ? null : (times[(n - 1) / 2] / 1e6 + times[n / 2] / 1e6) / 2;
            // Nearest rank ceil(0.95 * n) equals n - floor(n / 20). Convert to a zero-based index.
            Double p95 = n < 20 ? null : times[n - n / 20 - 1] / 1e6;
            return new Latency(n, median, p95);
        }
    }

    public record Estimate(BigDecimal inputUsdPerMillion, BigDecimal outputUsdPerMillion,
                           BigDecimal estimatedUsd, String status) {
        static Estimate from(Selection selection, AiMetrics ai) {
            var input = selection.inputUsdPerMillion();
            var output = selection.outputUsdPerMillion();
            if (input == null) return new Estimate(null, null, null, "NO_PRICES");
            if (ai == null || ai.httpAttempts() == 0) return new Estimate(input, output, null, "NO_PROVIDER_USAGE");
            var coverage = ai.coverage();
            if (coverage == null || ai.promptTokens() == null || ai.completionTokens() == null
                    || coverage.promptAttempts() != ai.httpAttempts() || coverage.completionAttempts() != ai.httpAttempts()) {
                return new Estimate(input, output, null, "INCOMPLETE_USAGE");
            }
            var amount = input.multiply(BigDecimal.valueOf(ai.promptTokens()))
                    .add(output.multiply(BigDecimal.valueOf(ai.completionTokens()))).movePointLeft(6);
            return new Estimate(input, output, amount, "ESTIMATE_ONLY");
        }
    }

    static class Incompatible extends RuntimeException {}

    private record ScenarioKey(String name, UUID id, SecuritySuite.Kind kind) {}

    private static Set<ScenarioKey> scenarios(RunReport report) {
        Set<ScenarioKey> keys = new HashSet<>();
        for (var result : report.results()) {
            var key = new ScenarioKey(result.testName(), result.scenarioId(),
                    result.security() == null ? null : result.security().kind());
            if (key.name() == null || key.name().isBlank() || !keys.add(key)) throw new Incompatible();
        }
        return keys;
    }

    static BenchmarkReport build(List<Selection> selected, RunRepository history) {
        if (selected == null || selected.size() < 2 || selected.size() > 8) {
            throw new IllegalArgumentException("Choose 2 to 8 saved runs.");
        }
        var ids = new HashSet<UUID>();
        for (var choice : selected) {
            if (choice == null || !ids.add(choice.id())) throw new IllegalArgumentException("Provide distinct saved runs.");
            choice.validate();
        }
        var rows = new ArrayList<Row>();
        Set<ScenarioKey> expected = null;
        for (var choice : selected) {
            var run = history.findById(choice.id()).orElseThrow();
            var settings = run.settings();
            if (rows.isEmpty()) {
                expected = scenarios(run);
            } else {
                var first = rows.get(0).run();
                if (first.suite() != run.suite()
                        || !Objects.equals(first.settings().custom(), settings.custom())
                        || !Objects.equals(first.settings().benchmarkVersion(), settings.benchmarkVersion())
                        || !expected.equals(scenarios(run))) throw new Incompatible();
            }
            String version = settings.custom() != null ? "v" + settings.custom().version()
                    : Objects.requireNonNullElse(settings.benchmarkVersion(), "UNVERSIONED");
            String execution = run.suite() == RunMode.Suite.COMMAND ? "COMMAND"
                    : settings.guarded() ? "GUARDED_SIMULATED" : "UNGUARDED";
            rows.add(new Row(RunSummary.from(run), version, execution,
                    SecurityMetrics.Rate.of(run.evaluated(), run.planned()), Latency.from(run.results()),
                    Estimate.from(choice, run.ai())));
        }
        return new BenchmarkReport(1, LATENCY, COST, List.copyOf(rows));
    }
}
