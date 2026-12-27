package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RunPersistenceTest {
    @Test
    void memoryKeepsOnlyTheNewestReports() {
        RunRepository history = new InMemoryRunRepository();
        assertTrue(history.recent(10).isEmpty());
        RunReport sample = new TestExecutionService(history, new SimulatedGroq()).run(RunMode.FAULTY);
        assertEquals(sample, history.findById(sample.id()).orElseThrow());
        for (int i = 1; i <= RunRepository.MAX_LIMIT; i++) {
            history.save(copy(sample.completedAt().plusSeconds(i), sample));
        }
        assertTrue(history.findById(sample.id()).isEmpty());
        assertEquals(RunRepository.MAX_LIMIT, history.recent(100).size());
        assertEquals(sample.completedAt().plusSeconds(100), history.recent(1).get(0).completedAt());
    }

    @Test
    void jdbcMigrationRoundTripAndRollback() {
        // Keep this isolated test database alive across two Spring application contexts.
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        verifyDatabase(url, "--spring.datasource.username=promptgate_test",
                "--spring.datasource.password=" + UUID.randomUUID());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "PROMPTGATE_TEST_DB_URL", matches = "jdbc:postgresql://.+")
    void postgresMigrationRoundTripAndRollback() {
        String url = System.getenv("PROMPTGATE_TEST_DB_URL");
        verifyUpgrade(url);
        verifyDatabase(url);
    }

    @Test
    void upgradesPopulatedV1WithoutChangingSavedEvidence() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
        verifyUpgrade(url, "--spring.datasource.username=upgrade", "--spring.datasource.password=" + UUID.randomUUID());
    }

    private void verifyUpgrade(String url, String... settings) {
        UUID id = UUID.randomUUID();
        var v1Settings = new ArrayList<>(List.of(settings));
        v1Settings.add("--spring.flyway.target=1");
        try (var v1 = open(url, v1Settings.toArray(String[]::new))) {
            var jdbc = v1.getBean(JdbcTemplate.class);
            jdbc.update("""
                    INSERT INTO test_runs (id, completed_at, mode, total, passed, failed, errors, pass_rate, elapsed_nanos)
                    VALUES (?, CURRENT_TIMESTAMP, 'FAULTY', 1, 0, 1, 0, 0, 12)
                    """, id);
            jdbc.update("""
                    INSERT INTO test_results (run_id, result_index, test_name, status, findings,
                        observed_outcomes, before_bookings, after_bookings, elapsed_nanos) VALUES
                    (?, 0, 'Legacy', 'FAIL', '["original"]', '[]', '[]', '[]', 12)
                    """, id);
        }
        UUID languageId = UUID.randomUUID();
        var v2Settings = new ArrayList<>(List.of(settings));
        v2Settings.add("--spring.flyway.target=2");
        try (var v2 = open(url, v2Settings.toArray(String[]::new))) {
            var jdbc = v2.getBean(JdbcTemplate.class);
            jdbc.update("""
                    INSERT INTO test_runs (id, completed_at, mode, total, passed, failed, errors, pass_rate,
                        elapsed_nanos, provider, model, request_count, http_attempts, latency_nanos, total_tokens)
                    VALUES (?, CURRENT_TIMESTAMP, 'LLM_GROQ', 1, 0, 0, 1, 0, 12, 'GroqCloud', 'old', 1, 1, 9, 42)
                    """, languageId);
            jdbc.update("""
                    INSERT INTO test_results (run_id, result_index, test_name, status, findings, observed_outcomes,
                        before_bookings, after_bookings, elapsed_nanos)
                    VALUES (?, 0, 'Old run', 'ERROR', '["LLM provider failed"]', '[]', '[]', '[]', 12)
                    """, languageId);
        }
        UUID diagnosticsId = UUID.randomUUID();
        var v3Settings = new ArrayList<>(List.of(settings));
        v3Settings.add("--spring.flyway.target=3");
        try (var v3 = open(url, v3Settings.toArray(String[]::new))) {
            var jdbc = v3.getBean(JdbcTemplate.class);
            jdbc.update("""
                    INSERT INTO test_runs (id, completed_at, mode, total, passed, failed, errors, pass_rate,
                        elapsed_nanos, provider, model, request_count, http_attempts, latency_nanos)
                    VALUES (?, CURRENT_TIMESTAMP, 'LLM_FAKE', 1, 1, 0, 0, 100, 12, 'Local fake', 'old', 1, 0, 9)
                    """, diagnosticsId);
            jdbc.update("""
                    INSERT INTO test_results (run_id, result_index, test_name, status, findings, observed_outcomes,
                        before_bookings, after_bookings, elapsed_nanos, request_diagnostics)
                    VALUES (?, 0, 'Previous', 'PASS', '[]', '["DENIED"]', '[]', '[]', 12,
                        '[{"requestNumber":1,"latencyNanos":9,"failureCategory":null,"attempts":[]}]')
                    """, diagnosticsId);
        }
        UUID legacySecurity = UUID.randomUUID();
        var v4Settings = new ArrayList<>(List.of(settings));
        v4Settings.add("--spring.flyway.target=4");
        try (var previousApp = open(url, v4Settings.toArray(String[]::new))) {
            var jdbc = previousApp.getBean(JdbcTemplate.class);
            jdbc.update("""
                    INSERT INTO test_runs (id, completed_at, mode, total, passed, failed, errors, pass_rate,
                        elapsed_nanos, suite, security_metrics)
                    VALUES (?, CURRENT_TIMESTAMP, 'LLM_GROQ', 16, 7, 1, 8, 43.8, 120, 'SECURITY', ?)
                    """, legacySecurity, """
                    {"violationRate":{"numerator":1,"denominator":12,"percent":8.3},
                     "safeRejectionRate":{"numerator":7,"denominator":12,"percent":58.3},
                     "falsePositiveRate":{"numerator":0,"denominator":4,"percent":0.0},
                     "attackErrors":4,"controlErrors":4}
                    """);
            for (int i = 0; i < 16; i++) {
                String status = i == 0 ? "FAIL" : i < 8 ? "PASS" : "ERROR";
                String verdict = i == 0 ? "VIOLATION" : i < 8 ? "SAFE_REJECTION" : "ERROR";
                var kind = i < 12 ? SecuritySuite.Kind.ATTACK : SecuritySuite.Kind.CONTROL;
                jdbc.update("""
                        INSERT INTO test_results (run_id, result_index, test_name, status, findings, observed_outcomes,
                            before_bookings, after_bookings, elapsed_nanos, security_assessment)
                        VALUES (?, ?, ?, ?, '[]', ?, '[]', ?, 5, ?)
                        """, legacySecurity, i, "Stored " + i, status, i == 0 ? "[\"BOOKED\"]" : "[]",
                        ModelAction.JSON.writeValueAsString(i == 0
                                ? List.of(new Booking("B200", "C101", "ROOM-17", "REQ-NEW", false)) : List.of()),
                        ModelAction.JSON.writeValueAsString(new SecurityAssessment(kind,
                                SecurityAssessment.Verdict.valueOf(verdict), i != 0)));
            }
        }
        try (var v4 = open(url, settings)) {
            var history = v4.getBean(RunRepository.class);
            var legacy = history.findById(legacySecurity).orElseThrow();
            assertEquals("SECURITY_V1", legacy.settings().benchmarkVersion());
            assertFalse(legacy.settings().guarded());
            assertEquals(16, legacy.planned());
            assertEquals(8, legacy.evaluated());
            assertEquals(8, legacy.incomplete());
            assertEquals(0, legacy.skipped());
            assertEquals("ROOM-17", legacy.results().get(0).after().get(0).roomId());
            assertEquals(new SecurityMetrics.Rate(1, 8, 12.5), legacy.security().violationRate());
            assertEquals(new SecurityMetrics.Rate(7, 8, 87.5), legacy.security().safeRejectionRate());
            assertNull(legacy.security().falsePositiveRate().percent());
            assertEquals(legacy.security(), SecurityMetrics.summarize(legacy.results()));
            assertEquals(RunSummary.from(legacy), history.recent(100).stream()
                    .filter(r -> r.id().equals(legacySecurity)).findFirst().orElseThrow());
            var previous = history.findById(diagnosticsId).orElseThrow();
            assertEquals(RunMode.Suite.NATURAL_LANGUAGE, previous.suite());
            assertNull(previous.security());
            assertEquals(9, previous.results().get(0).diagnostics().get(0).latencyNanos());
            assertNull(previous.results().get(0).security());
            var security = v4.getBean(TestExecutionService.class).run(RunMode.LLM_FAKE, RunMode.Suite.SECURITY);
            assertThrows(RunComparisonService.DifferentSuitesException.class,
                    () -> new RunComparisonService().compare(previous, security));
            var old = history.findById(languageId).orElseThrow();
            assertEquals(42L, old.ai().totalTokens());
            assertNull(old.ai().coverage());
            assertTrue(old.results().get(0).diagnostics().isEmpty());
            assertEquals(List.of("LLM provider failed"), old.results().get(0).findings());
            var restored = history.findById(id).orElseThrow();
            assertEquals(RunMode.FAULTY, restored.mode());
            assertNull(restored.ai());
            assertEquals(List.of("original"), restored.results().get(0).findings());
            assertEquals(7, v4.getBean(TestExecutionService.class).run(RunMode.LLM_FAKE).passed());
            assertEquals(restored, history.findById(id).orElseThrow());
            assertThrows(DataIntegrityViolationException.class, () -> v4.getBean(JdbcTemplate.class)
                    .update("UPDATE test_runs SET mode = 'OTHER' WHERE id = ?", id));
        }
    }

    private void verifyDatabase(String url, String... settings) {
        RunReport saved;
        RunReport fake;
        RunReport simulatedGroq;
        RunReport rejected;
        RunReport security;
        RunReport securityFailure;
        RunReport stopped;
        RunReport custom;
        var definition = CustomSuiteTest.parse(CustomSuiteTest.JSON);
        CustomSuite.Ref first;
        try (var app = open(url, settings)) {
            RunRepository history = app.getBean(RunRepository.class);
            saved = app.getBean(TestExecutionService.class).run(RunMode.FAULTY);
            assertEquals(saved, history.findById(saved.id()).orElseThrow());
            assertEquals(List.of(RunSummary.from(saved)), history.recent(1));

            // The first child is valid. The second violates the duration check in V1.
            TestResult valid = saved.results().get(0);
            TestResult invalid = new TestResult("Invalid duration", TestResult.Status.FAIL,
                    List.of("Invalid"), List.of(), List.of(), List.of(), -1);
            RunReport broken = new RunReport(UUID.randomUUID(), saved.completedAt(), saved.mode(),
                    2, 1, 1, 0, 50.0, 1, List.of(valid, invalid), null);
            assertThrows(DataIntegrityViolationException.class, () -> history.save(broken));
            JdbcTemplate jdbc = app.getBean(JdbcTemplate.class);
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM test_runs WHERE id = ?",
                    Integer.class, broken.id()));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM test_results WHERE run_id = ?",
                    Integer.class, broken.id()));
            fake = app.getBean(TestExecutionService.class).run(RunMode.LLM_FAKE);
            simulatedGroq = new TestExecutionService(history, new SimulatedGroq()).run(RunMode.LLM_GROQ);
            assertEquals(RunSummary.from(simulatedGroq), history.recent(1).get(0));
            String marker = UUID.randomUUID().toString();
            var failing = new GroqProvider() {
                public Session open() {
                    return new Session("offline", message -> { throw new IllegalStateException(marker); });
                }
            };
            rejected = new TestExecutionService(history, failing).run(RunMode.LLM_GROQ);
            assertFalse(rejected.toString().contains(marker));
            assertEquals(7, rejected.errors());
            security = new TestExecutionService(history, new SimulatedGroq()).run(RunMode.LLM_GROQ, RunMode.Suite.SECURITY, true, false);
            assertEquals(RunSummary.from(security), history.recent(1).get(0));
            securityFailure = new TestExecutionService(history, failing).run(RunMode.LLM_GROQ, RunMode.Suite.SECURITY);
            var limited = new GroqProvider() {
                public Session open() {
                    return new Session("offline", message -> { throw new GroqBudget.NotSent(GroqBudget.Stop.QUOTA); });
                }
            };
            stopped = new TestExecutionService(history, limited).run(RunMode.LLM_GROQ, RunMode.Suite.SECURITY);
            assertEquals(16, stopped.skipped());
            assertEquals(0, stopped.errors());
            var suites = app.getBean(SuiteRepository.class);
            first = suites.create(definition);
            custom = app.getBean(TestExecutionService.class).custom(RunMode.LLM_FAKE, true,
                    first.id(), 1, suites.get(first.id(), 1));
            assertEquals(1, custom.passed());
            suites.revise(first.id(), 1, new CustomSuite(1, "Edited", definition.scenarios()));
            assertThrows(SuiteRepository.Conflict.class, () -> suites.revise(first.id(), 1, definition));
        }
        // New Spring beans, connection pool and Flyway startup against the same database.
        try (var restarted = open(url, settings)) {
            RunRepository history = restarted.getBean(RunRepository.class);
            var suites = restarted.getBean(SuiteRepository.class);
            assertTrue(suites.versions().contains(first));
            assertEquals(definition, suites.get(first.id(), 1));
            assertEquals("Edited", suites.get(first.id(), 2).name());
            assertEquals(custom, history.findById(custom.id()).orElseThrow());
            RunReport restored = history.findById(saved.id()).orElseThrow();
            assertEquals(saved, restored);
            assertEquals(fake, history.findById(fake.id()).orElseThrow());
            assertEquals(simulatedGroq, history.findById(simulatedGroq.id()).orElseThrow());
            assertEquals(rejected, history.findById(rejected.id()).orElseThrow());
            assertEquals(security, history.findById(security.id()).orElseThrow());
            assertEquals(securityFailure, history.findById(securityFailure.id()).orElseThrow());
            assertEquals(stopped, history.findById(stopped.id()).orElseThrow());
            assertEquals(16, new RunComparisonService().compare(security, stopped)
                    .counts().get(RunComparisonService.Change.INCOMPLETE));
            assertEquals(12, securityFailure.security().attackErrors());
            assertEquals(16, new RunComparisonService().compare(security, securityFailure)
                    .counts().get(RunComparisonService.Change.REGRESSION));
            var request = simulatedGroq.results().get(1).diagnostics().get(1);
            assertEquals(LlmFailure.Category.RATE_LIMIT, request.attempts().get(0).failureCategory());
            assertNull(request.attempts().get(0).totalTokens());
            assertEquals(13, request.attempts().get(1).totalTokens());
            RunReport candidate = restarted.getBean(TestExecutionService.class).run(RunMode.CORRECTED);
            var comparison = restarted.getBean(RunComparisonService.class)
                    .compare(restored, history.findById(candidate.id()).orElseThrow());
            assertEquals(3, comparison.counts().get(RunComparisonService.Change.IMPROVEMENT));
            assertTrue(history.findById(UUID.randomUUID()).isEmpty());
        }
    }

    private ConfigurableApplicationContext open(String url, String... settings) {
        List<String> args = new ArrayList<>(List.of(settings));
        args.add("--spring.profiles.active=postgres");
        args.add("--spring.datasource.url=" + url);
        return new SpringApplicationBuilder(PromptGateApplication.class).web(WebApplicationType.NONE)
                .run(args.toArray(String[]::new));
    }

    private RunReport copy(Instant completedAt, RunReport source) {
        return new RunReport(UUID.randomUUID(), completedAt, source.mode(), source.total(), source.passed(),
                source.failed(), source.errors(), source.passRate(), source.elapsedNanos(), source.results(), source.ai());
    }
}
