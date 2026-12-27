package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import java.time.Instant;
import java.util.UUID;

/** History entries omit the per-scenario evidence. */
public record RunSummary(UUID id, Instant completedAt, RunMode mode, int total,
                         int passed, int failed, int errors, double passRate, long elapsedNanos, AiMetrics ai,
                         RunMode.Suite suite, SecurityMetrics security, RunSettings settings) implements RunCounts {

    public static RunSummary from(RunReport report) {
        return new RunSummary(report.id(), report.completedAt(), report.mode(), report.total(),
                report.passed(), report.failed(), report.errors(), report.passRate(), report.elapsedNanos(), report.ai(),
                report.suite(), report.security(), report.settings());
    }
}
