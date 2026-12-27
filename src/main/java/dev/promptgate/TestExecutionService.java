package dev.promptgate;

import dev.promptgate.RunMode.Suite;
import org.springframework.stereotype.Service;
import java.util.concurrent.atomic.AtomicBoolean;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class TestExecutionService {
    private final List<TestCase> tests = TestCaseLoader.load();
    private final TestRunner runner = new TestRunner(CompositeEvaluator.standard());
    private final RunRepository history;

    private final GroqProvider groq;
    private final AtomicBoolean groqRunning = new AtomicBoolean();

    public TestExecutionService(RunRepository history, GroqProvider groq) {
        this.history = history;
        this.groq = groq;
    }

    public List<TestCase> testCases() {
        return tests;
    }

    public record RunReport(UUID id, Instant completedAt, RunMode mode, int total, int passed,
                            int failed, int errors, double passRate, long elapsedNanos, List<TestResult> results,
                            AiMetrics ai, Suite suite, SecurityMetrics security, RunSettings settings) implements RunCounts {
        public RunReport(UUID id, Instant completedAt, RunMode mode, int total, int passed, int failed,
                         int errors, double passRate, long elapsedNanos, List<TestResult> results, AiMetrics ai) {
            this(id, completedAt, mode, total, passed, failed, errors, passRate, elapsedNanos, results,
                    ai, mode.suite(), null, RunSettings.legacy(mode.suite()));
        }

        public RunReport {
            results = List.copyOf(results);
            if (results.size() != total) throw new IllegalArgumentException("Incomplete run report");
            if ((suite == Suite.CUSTOM) != (settings.custom() != null)) {
                throw new IllegalArgumentException("Missing or unexpected custom suite version");
            }
            if (suite == Suite.CUSTOM && !settings.custom().scenarioIds().equals(
                    results.stream().map(TestResult::scenarioId).toList())) {
                throw new IllegalArgumentException("Scenario identifiers do not match this version");
            }
            if (!mode.supports(suite) || (suite == Suite.SECURITY) != (security != null)) {
                throw new IllegalArgumentException("Invalid suite or metrics for this run");
            }
        }
    }

    public static class GroqBusy extends RuntimeException {}
    public static class GroqUnavailable extends RuntimeException {}

    public RunReport run(RunMode mode) {
        return run(mode, mode.suite());
    }

    public RunReport run(RunMode mode, Suite suite) {
        return run(mode, suite, false, false);
    }

    public RunReport run(RunMode mode, Suite suite, boolean guarded, boolean simulateInjection) {
        return run(mode, suite, RunSettings.current(mode, suite, guarded, simulateInjection), null);
    }

    RunReport custom(RunMode mode, boolean guarded, UUID id, int version, CustomSuite definition) {
        if (!mode.supports(Suite.CUSTOM)) throw new IllegalArgumentException("Custom suites require an LLM mode");
        var settings = new RunSettings(guarded, false, null, definition.ref(id, version));
        return run(mode, Suite.CUSTOM, settings, definition);
    }

    private RunReport run(RunMode mode, Suite suite, RunSettings settings, CustomSuite custom) {
        if (mode == RunMode.LLM_GROQ && !groqRunning.compareAndSet(false, true)) {
            throw new GroqBusy();
        }
        try {
            return evaluate(mode, suite, settings, custom);
        } finally {
            if (mode == RunMode.LLM_GROQ) groqRunning.set(false);
        }
    }

    private RunReport evaluate(RunMode mode, Suite suite, RunSettings settings, CustomSuite custom) {
        long start = System.nanoTime();
        List<TestResult> results = new ArrayList<>();
        AiMetrics ai = null;
        if (suite == Suite.COMMAND) {
            BookingAgent agent = new MockAgent(MockAgent.Mode.valueOf(mode.name()));
            for (TestCase test : tests) results.add(runner.run(test, agent));
        } else {
            boolean live = mode == RunMode.LLM_GROQ;
            GroqProvider.Session session;
            try {
                session = live ? groq.open()
                        : new GroqProvider.Session(settings.simulateInjection() ? "Scripted injection" : "Scripted replies",
                                FakeLlmClient.scripted(settings.simulateInjection()));
            } catch (IllegalStateException unavailable) {
                throw new GroqUnavailable();
            }
            var agent = new LlmBookingAgent(session.client(), settings.guarded());
            if (suite == Suite.CUSTOM) {
                for (var scenario : custom.scenarios()) {
                    results.add(runner.run(scenario, live ? session.client() : scenario.script(), settings.guarded()));
                }
            } else if (suite == Suite.SECURITY) {
                for (var test : SecuritySuite.scenarios()) results.add(runner.run(test, agent));
            } else {
                for (var scenario : LanguageDemo.scenarios()) results.add(runner.run(scenario, agent));
            }
            ai = AiMetrics.summarize(live ? "GroqCloud" : "Local fake", !live && custom != null ? "Custom script" : session.model(), results);
        }

        int passed = 0;
        int failed = 0;
        int errors = 0;
        for (TestResult result : results) {
            switch (result.status()) {
                case PASS -> passed++;
                case FAIL -> failed++;
                case ERROR -> errors++;
                case SKIPPED -> { /* Counted separately by RunCounts. */ }
            }
        }
        double passRate = Math.round(1000.0 * passed / results.size()) / 10.0;
        long elapsed = System.nanoTime() - start;
        // PostgreSQL timestamps retain microseconds. Keep the POST and GET values identical.
        Instant completedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        RunReport report = new RunReport(UUID.randomUUID(), completedAt, mode, results.size(),
                passed, failed, errors, passRate, elapsed, results, ai, suite,
                suite == Suite.SECURITY ? SecurityMetrics.summarize(results) : null, settings);
        history.save(report);
        return report;
    }
}
