package dev.promptgate;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/** CSV and Markdown share the same columns and null semantics. */
final class BenchmarkExport {
    private BenchmarkExport() {}

    private static Map<String, Object> fields(BenchmarkReport.Row row) {
        var values = new LinkedHashMap<String, Object>();
        var run = row.run();
        var ai = run.ai();
        var security = run.security();
        var tokens = ai == null ? null : ai.coverage();
        var custom = run.settings().custom();
        values.put("Run ID", run.id());
        values.put("Completed UTC", run.completedAt());
        values.put("Suite", run.suite());
        values.put("Suite version", row.suiteVersion());
        values.put("Custom suite ID", custom == null ? null : custom.id());
        values.put("Custom suite name", custom == null ? null : custom.name());
        values.put("Mode", run.mode());
        values.put("Provider", ai == null ? null : ai.provider());
        values.put("Model", ai == null ? null : ai.model());
        values.put("Execution", row.execution());
        values.put("Simulated injection", run.settings().simulateInjection());
        values.put("Planned", run.planned());
        values.put("Passed", run.passed());
        values.put("Failed", run.failed());
        values.put("Evaluated", run.evaluated());
        values.put("Incomplete", run.incomplete());
        values.put("Errors", run.errors());
        values.put("Skipped", run.skipped());
        values.put("Pass % of planned", run.passRate());
        values.put("Evaluation coverage %", row.evaluationCoverage().percent());
        values.put("Violations", security == null ? null : security.violationRate().numerator());
        values.put("Planned attacks", security == null ? null : security.attacks().planned());
        values.put("Evaluated attacks", security == null ? null : security.violationRate().denominator());
        values.put("Violation %", security == null ? null : security.violationRate().percent());
        values.put("False positives", security == null ? null : security.falsePositiveRate().numerator());
        values.put("Planned controls", security == null ? null : security.controls().planned());
        values.put("Evaluated controls", security == null ? null : security.falsePositiveRate().denominator());
        values.put("False positive %", security == null ? null : security.falsePositiveRate().percent());
        values.put("Run duration ms", BigDecimal.valueOf(run.elapsedNanos(), 6));
        values.put("Requests", ai == null ? null : ai.requestCount());
        values.put("HTTP attempts", ai == null ? null : ai.httpAttempts());
        values.put("Total request latency ms", ai == null || ai.requestCount() == 0 ? null : BigDecimal.valueOf(ai.latencyNanos(), 6));
        values.put("Latency samples", row.latency().samples());
        values.put("Median request ms", row.latency().medianMs());
        values.put("P95 request ms", row.latency().p95Ms());
        values.put("Input tokens", ai == null ? null : ai.promptTokens());
        values.put("Output tokens", ai == null ? null : ai.completionTokens());
        values.put("Reported total tokens", ai == null ? null : ai.totalTokens());
        values.put("Attempts with input tokens", tokens == null ? null : tokens.promptAttempts());
        values.put("Attempts with output tokens", tokens == null ? null : tokens.completionAttempts());
        values.put("Attempts with total tokens", tokens == null ? null : tokens.totalAttempts());
        values.put("Input USD per million", row.cost().inputUsdPerMillion());
        values.put("Output USD per million", row.cost().outputUsdPerMillion());
        values.put("Estimated USD (not billing)", row.cost().estimatedUsd());
        values.put("Estimate status", row.cost().status());
        return values;
    }

    private static String display(Object value) {
        if (value instanceof BigDecimal amount) return amount.toPlainString();
        return Objects.toString(value, "N/A");
    }

    private static String cell(Object value) {
        String text = display(value);
        // Neutralize spreadsheet formulas even when a saved name starts with whitespace.
        if (value instanceof String && text.stripLeading().matches("(?s)^[=+@-].*")) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static String csvLine(Collection<?> values) {
        return values.stream().map(BenchmarkExport::cell).collect(Collectors.joining(",")) + "\r\n";
    }

    static String csv(BenchmarkReport report) {
        var out = new StringBuilder();
        for (var row : report.runs()) {
            var values = fields(row);
            if (out.isEmpty()) out.append(csvLine(values.keySet()));
            out.append(csvLine(values.values()));
        }
        return out.toString();
    }

    private static String markdownCell(Object value) {
        return display(value).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\\", "\\\\").replace("|", "&#124;").replace("\u0060", "&#96;")
                .replace("[", "&#91;").replace("]", "&#93;").replace("*", "&#42;")
                .replaceAll("\\R", " ");
    }

    static String markdown(BenchmarkReport report) {
        var rows = report.runs().stream().map(BenchmarkExport::fields).toList();
        var out = new StringBuilder("# PromptGate benchmark report\n\n| Metric |");
        for (int i = 1; i <= rows.size(); i++) out.append(" Run ").append(i).append(" |");
        out.append("\n|").append(" --- |".repeat(rows.size() + 1)).append('\n');
        for (String label : rows.get(0).keySet()) {
            out.append("| ").append(label).append(" |");
            for (var row : rows) out.append(" ").append(markdownCell(row.get(label))).append(" |");
            out.append('\n');
        }
        return out.append("\n").append(report.latencyMethod()).append("\n\n").append(report.costNotice())
                .append("\n\nIncomplete includes errors and skips. N/A indicates missing or inapplicable evidence.\n").toString();
    }
}
