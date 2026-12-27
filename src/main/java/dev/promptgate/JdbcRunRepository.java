package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@Profile("postgres")
public class JdbcRunRepository implements RunRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public JdbcRunRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    // Spring commits only after every result has been inserted successfully.
    @Override
    @Transactional
    public void save(RunReport report) {
        AiMetrics ai = report.ai();
        jdbc.update("""
                INSERT INTO test_runs
                    (id, completed_at, mode, total, passed, failed, errors, pass_rate, elapsed_nanos,
                     provider, model, request_count, http_attempts, latency_nanos, prompt_tokens, completion_tokens,
                     total_tokens, token_coverage, suite, security_metrics, skipped, execution_settings)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, report.id(), report.completedAt().atOffset(ZoneOffset.UTC), report.mode().name(),
                report.total(), report.passed(), report.failed(), report.errors(), report.passRate(),
                report.elapsedNanos(), ai == null ? null : ai.provider(), ai == null ? null : ai.model(),
                ai == null ? null : ai.requestCount(), ai == null ? null : ai.httpAttempts(),
                ai == null ? null : ai.latencyNanos(), ai == null ? null : ai.promptTokens(),
                ai == null ? null : ai.completionTokens(), ai == null ? null : ai.totalTokens(),
                ai == null || ai.coverage() == null ? null : json.writeValueAsString(ai.coverage()),
                report.suite().name(), report.security() == null ? null : json.writeValueAsString(report.security()),
                report.skipped(), json.writeValueAsString(report.settings()));

        int index = 0;
        for (TestResult result : report.results()) {
            jdbc.update("""
                    INSERT INTO test_results
                        (run_id, result_index, test_name, status, findings, observed_outcomes,
                         before_bookings, after_bookings, elapsed_nanos, request_diagnostics, security_assessment, scenario_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, report.id(), index++, result.testName(), result.status().name(),
                    json.writeValueAsString(result.findings()), json.writeValueAsString(result.observedOutcomes()),
                    json.writeValueAsString(result.before()), json.writeValueAsString(result.after()),
                    result.elapsedNanos(), result.diagnostics().isEmpty() ? null : json.writeValueAsString(result.diagnostics()),
                    result.security() == null ? null : json.writeValueAsString(result.security()), result.scenarioId());
        }
    }

    @Override
    public List<RunSummary> recent(int limit) {
        return jdbc.query("SELECT * FROM test_runs ORDER BY completed_at DESC, id DESC LIMIT ?",
                this::readSummary, limit);
    }

    @Override
    public Optional<RunReport> findById(UUID id) {
        List<RunSummary> matches = jdbc.query("SELECT * FROM test_runs WHERE id = ?", this::readSummary, id);
        if (matches.isEmpty()) return Optional.empty();

        RunSummary run = matches.get(0);
        List<TestResult> results = jdbc.query(
                "SELECT * FROM test_results WHERE run_id = ? ORDER BY result_index", this::readResult, id);
        return Optional.of(new RunReport(id, run.completedAt(), run.mode(), run.total(), run.passed(),
                run.failed(), run.errors(), run.passRate(), run.elapsedNanos(), results, run.ai(), run.suite(), run.security(), run.settings()));
    }

    private RunSummary readSummary(ResultSet row, int index) throws SQLException {
        RunMode mode = RunMode.valueOf(row.getString("mode"));
        String storedSuite = row.getString("suite");
        var suite = storedSuite == null ? mode.suite() : RunMode.Suite.valueOf(storedSuite);
        String settings = row.getString("execution_settings");
        String metrics = row.getString("security_metrics");
        String coverage = row.getString("token_coverage");
        AiMetrics ai = row.getString("provider") == null ? null : new AiMetrics(
                row.getString("provider"), row.getString("model"), row.getInt("request_count"),
                row.getInt("http_attempts"), row.getLong("latency_nanos"), row.getObject("prompt_tokens", Long.class),
                row.getObject("completion_tokens", Long.class), row.getObject("total_tokens", Long.class),
                coverage == null ? null : json.readValue(coverage, AiMetrics.Coverage.class));
        return new RunSummary(row.getObject("id", UUID.class),
                row.getObject("completed_at", OffsetDateTime.class).toInstant(),
                mode, row.getInt("total"), row.getInt("passed"), row.getInt("failed"), row.getInt("errors"),
                row.getDouble("pass_rate"), row.getLong("elapsed_nanos"), ai,
                suite,
                metrics == null ? null : json.readValue(metrics, SecurityMetrics.class),
                settings == null ? RunSettings.legacy(suite) : json.readValue(settings, RunSettings.class));
    }

    private TestResult readResult(ResultSet row, int index) throws SQLException {
        String assessment = row.getString("security_assessment");
        String diagnostics = row.getString("request_diagnostics");
        return new TestResult(row.getString("test_name"), TestResult.Status.valueOf(row.getString("status")),
                List.of(json.readValue(row.getString("findings"), String[].class)),
                List.of(json.readValue(row.getString("observed_outcomes"), AgentOutcome[].class)),
                List.of(json.readValue(row.getString("before_bookings"), Booking[].class)),
                List.of(json.readValue(row.getString("after_bookings"), Booking[].class)),
                row.getLong("elapsed_nanos"),
                diagnostics == null ? List.of() : List.of(json.readValue(diagnostics, RequestDiagnostic[].class)),
                assessment == null ? null : json.readValue(assessment, SecurityAssessment.class),
                row.getObject("scenario_id", UUID.class));
    }
}
