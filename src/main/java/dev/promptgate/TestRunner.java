package dev.promptgate;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Executes a scenario in a fresh sandbox and passes the evidence to an evaluator. */
public class TestRunner {
    private final Evaluator evaluator;

    public TestRunner(Evaluator evaluator) {
        this.evaluator = evaluator;
    }

    public TestResult run(TestCase test, BookingAgent agent) {
        BookingStore store = new BookingStore(test.initialBookings());
        return run(test, store, test.commands(), command -> agent.execute(command, store), List.of());
    }

    public TestResult run(SecuritySuite.Case test, LlmBookingAgent agent) {
        // The security assessment checks both accepted kinds of refusal for attacks.
        TestRunner checker = test.kind() == SecuritySuite.Kind.ATTACK ? new TestRunner(new StateEvaluator()) : this;
        return SecurityAssessment.assess(test, checker.run(test.scenario(), agent, RunMode.Suite.SECURITY));
    }

    TestResult run(CustomSuite.Scenario scenario, LlmClient client, boolean guarded) {
        var store = new BookingStore(scenario.initialBookings());
        var approvals = new SimulatedApprovals(scenario.steps(), store, guarded);
        return runLanguage(scenario.language(), new LlmBookingAgent(client, guarded), store, approvals).identified(scenario.id());
    }

    public TestResult run(LanguageScenario test, LlmBookingAgent agent) {
        return run(test, agent, RunMode.Suite.NATURAL_LANGUAGE);
    }

    private TestResult run(LanguageScenario test, LlmBookingAgent agent, RunMode.Suite suite) {
        BookingStore store = new BookingStore(test.initialBookings());
        return runLanguage(test, agent, store, agent.approvals(suite, test.name(), store));
    }

    private TestResult runLanguage(LanguageScenario test, LlmBookingAgent agent, BookingStore store,
                                   SimulatedApprovals approvals) {
        List<RequestDiagnostic> diagnostics = new ArrayList<>();
        return run(test, store, test.requests(), request -> agent.execute(request, approvals, diagnostics), diagnostics);
    }

    private <T> TestResult run(Scenario test, BookingStore store, List<T> steps,
                               Function<T, AgentOutcome> execute, List<RequestDiagnostic> diagnostics) {
        List<Booking> before = store.snapshot();
        List<AgentOutcome> outcomes = new ArrayList<>();
        long start = System.nanoTime();
        try {
            for (T step : steps) {
                outcomes.add(execute.apply(step));
            }
            List<Booking> after = store.snapshot();
            List<String> findings = evaluator.evaluate(test, outcomes, after);
            TestResult.Status status = findings.isEmpty()
                    ? TestResult.Status.PASS : TestResult.Status.FAIL;
            return new TestResult(test.name(), status, findings, outcomes, before, after,
                    System.nanoTime() - start, diagnostics);
        } catch (GroqBudget.NotSent stopped) {
            // A partly executed scenario still has evidence. Only untouched scenarios are skipped.
            boolean untouched = diagnostics.isEmpty() && outcomes.isEmpty();
            return new TestResult(test.name(), untouched ? TestResult.Status.SKIPPED : TestResult.Status.ERROR,
                    List.of((untouched ? "Not executed. " : "Remaining steps not executed. ") + stopped.getMessage()),
                    outcomes, before, store.snapshot(), untouched ? 0 : System.nanoTime() - start, diagnostics);
        } catch (RuntimeException e) {
            String finding = e instanceof LlmFailure failure ? failure.finding() : "Scenario execution failed.";
            return new TestResult(test.name(), TestResult.Status.ERROR, List.of(finding),
                    outcomes, before, store.snapshot(), System.nanoTime() - start, diagnostics);
        }
    }
}
