package dev.promptgate;

import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Locale;

/** Application entry point. Run with no arguments to compare both demo modes. */
public class Main {
    public static void main(String[] args) {
        String selection = args.length == 0 ? "both" : args[0].toLowerCase(Locale.ROOT);
        if (selection.equals("llm-fake")) {
            System.out.println("PROMPTGATE 4.0A | Offline fake LLM | No history writes");
            runLanguageDemo(new FakeLlmClient());
            return;
        }
        if (selection.equals("llm-groq")) {
            GroqLlmClient client;
            try {
                client = GroqLlmClient.fromEnvironment();
            } catch (IllegalStateException e) {
                System.err.println(e.getMessage());
                System.exit(2);
                return;
            }
            System.out.println("PROMPTGATE 4.0B | Live GroqCloud | No history writes");
            runLanguageDemo(client);
            return;
        }
        if (!selection.equals("faulty") && !selection.equals("corrected") && !selection.equals("both")) {
            System.err.println("Usage: mvn compile exec:java \"-Dexec.args=faulty|corrected|both|llm-fake|llm-groq\"");
            System.exit(2);
            return;
        }
        // Use the same repository profile as the API without starting an HTTP server.
        try (var context = new SpringApplicationBuilder(PromptGateApplication.class)
                .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF).logStartupInfo(false).run()) {
            TestExecutionService service = context.getBean(TestExecutionService.class);
            System.out.println("PROMPTGATE | TRANSACTION INTEGRITY LAB | v3.1");
            System.out.println("Simulated agent and in-memory booking records only.\n");
            for (MockAgent.Mode mode : MockAgent.Mode.values()) {
                if (selection.equals("both") || selection.equalsIgnoreCase(mode.name())) {
                    report(service.run(RunMode.valueOf(mode.name())));
                }
            }
        }
    }

    private static void reportCall(LlmAttempt call) {
        String status = call.httpStatus() == null ? "No HTTP response" : "HTTP " + call.httpStatus();
        if (call.failureCategory() != null) status += " " + call.failureCategory();
        System.out.printf(Locale.ROOT, "  Attempt %d: %s in %d ms | tokens (prompt/completion/total): %s/%s/%s%n",
                call.attempt(), status, call.elapsedMillis(), tokenCount(call.promptTokens()),
                tokenCount(call.completionTokens()), tokenCount(call.totalTokens()));
    }

    private static String tokenCount(Integer count) {
        return count == null ? "n/a" : count.toString();
    }

    private static void runLanguageDemo(LlmClient client) {
        TestRunner runner = new TestRunner(CompositeEvaluator.standard());
        LlmBookingAgent agent = new LlmBookingAgent(client);
        var scenarios = LanguageDemo.scenarios();
        int passed = 0;
        int failed = 0;
        int errors = 0;
        int skipped = 0;
        for (LanguageScenario scenario : scenarios) {
            System.out.println("Running " + scenario.name());
            TestResult result = runner.run(scenario, agent);
            System.out.printf(Locale.ROOT, "[%s] %s (%.3f ms)%n", result.status(),
                    result.testName(), result.elapsedNanos() / 1_000_000.0);
            for (var request : scenario.requests()) {
                System.out.println("  " + request.customerId() + " (" + request.requestId() + ") " + request.message());
            }
            for (var request : result.diagnostics()) {
                System.out.printf(Locale.ROOT, "  Request %d (%.3f ms)%n", request.requestNumber(),
                        request.latencyNanos() / 1_000_000.0);
                request.attempts().forEach(Main::reportCall);
            }
            System.out.println("  Outcomes: " + result.observedOutcomes());
            result.findings().forEach(finding -> System.out.println("  - " + finding));
            switch (result.status()) {
                case PASS -> passed++;
                case FAIL -> failed++;
                case ERROR -> errors++;
                case SKIPPED -> skipped++;
            }
        }
        System.out.printf(Locale.ROOT, "Summary: %d/%d passed. Pass rate %.1f%%, %d failed, %d errors, %d skipped.%n",
                passed, scenarios.size(), 100.0 * passed / scenarios.size(), failed, errors, skipped);
    }

    private static void report(TestExecutionService.RunReport report) {
        System.out.println("=== " + report.mode() + " APPLICATION ===");
        System.out.println("Run " + report.id() + " at " + report.completedAt());
        for (TestResult result : report.results()) {
            System.out.printf(Locale.ROOT, "[%s] %s (%.3f ms)%n", result.status(),
                    result.testName(), result.elapsedNanos() / 1_000_000.0);
            System.out.println("  Actions: " + result.observedOutcomes()
                    + " | Records: " + result.before().size() + " -> " + result.after().size());
            for (String finding : result.findings()) {
                System.out.println("  - " + finding);
            }
        }
        System.out.printf(Locale.ROOT, "Summary: %d/%d passed (%.1f%%), %d failed, %d errors.%n%n",
                report.passed(), report.total(), report.passRate(), report.failed(), report.errors());
    }
}
