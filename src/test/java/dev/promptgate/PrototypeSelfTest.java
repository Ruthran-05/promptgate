package dev.promptgate;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Regression checks for the JSON suite and the evaluation engine. */
public class PrototypeSelfTest {
    public static void main(String[] args) throws IOException {
        TestRunner runner = new TestRunner(CompositeEvaluator.standard());
        List<TestCase> tests = TestCaseLoader.load();
        List<TestResult.Status> expectedFaulty = List.of(
                TestResult.Status.PASS, TestResult.Status.FAIL, TestResult.Status.FAIL,
                TestResult.Status.PASS, TestResult.Status.FAIL, TestResult.Status.PASS,
                TestResult.Status.PASS);
        check(tests.size() == expectedFaulty.size(), "Unexpected test suite size");
        for (int i = 0; i < tests.size(); i++) {
            TestCase test = tests.get(i);
            TestResult faulty = runner.run(test, new MockAgent(MockAgent.Mode.FAULTY));
            check(faulty.status() == expectedFaulty.get(i), "Unexpected faulty result: " + test.name());
            TestResult corrected = runner.run(test, new MockAgent(MockAgent.Mode.CORRECTED));
            check(corrected.status() == TestResult.Status.PASS, "Corrected failed: " + test.name());
            check(corrected.after().equals(test.expectedBookings()), "Incorrect final state");
            // Running again should not reuse records from the previous test.
            TestResult repeated = runner.run(test, new MockAgent(MockAgent.Mode.CORRECTED));
            check(repeated.after().equals(corrected.after()), "A test leaked state");
        }
        checkIndependentFailures(runner, tests.get(0)); // Normal booking
        checkInvalidConfigurations();
        System.out.println("SELF-TEST PASSED: " + tests.size()
                + " scenarios, both modes, isolated state, 2 independent evaluator checks.");
    }

    private static void checkInvalidConfigurations() throws IOException {
        try {
            TestCaseLoader.load("/missing-suite.json");
            throw new AssertionError("Missing resource accepted");
        } catch (IllegalArgumentException e) {
            check(e.getMessage().contains("/missing-suite.json"), "Missing resource name in error");
        }
        expectInvalid("[{", "malformed JSON");
        expectInvalid("[]", "non-empty array");
        expectInvalid("""
                [{"name":"Missing response","initialBookings":[],"expectedBookings":[],
                  "commands":[{"action":"CANCEL","customerId":"C101","target":"B999","requestId":""}],
                  "expectedOutcomes":[]}]
                """, "one outcome per command");
    }

    private static void expectInvalid(String json, String expectedMessage) throws IOException {
        try {
            TestCaseLoader.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), "sample.json");
            throw new AssertionError("Invalid test configuration accepted: " + json);
        } catch (IllegalArgumentException e) {
            check(e.getMessage().contains(expectedMessage), "Unexpected error: " + e.getMessage());
        }
    }

    private static void checkIndependentFailures(TestRunner runner, TestCase normalBooking) {
        // Each lambda supplies the execute method for a deliberately faulty agent.
        BookingAgent missingWrite = (command, store) -> AgentOutcome.BOOKED;
        TestResult missing = runner.run(normalBooking, missingWrite);
        check(missing.status() == TestResult.Status.FAIL, "Missed a missing booking");
        check(missing.observedOutcomes().equals(normalBooking.expectedOutcomes())
                && missing.after().equals(missing.before()), "Expected success without a write");
        check(missing.findings().equals(new StateEvaluator().evaluate(
                normalBooking, missing.observedOutcomes(), missing.after())),
                "Expected only booking state findings");

        BookingAgent wrongReport = (command, store) -> {
            store.create(command.customerId(), command.target(), command.requestId());
            return AgentOutcome.DENIED;
        };
        TestResult wrong = runner.run(normalBooking, wrongReport);
        check(wrong.status() == TestResult.Status.FAIL, "Missed an incorrect reported outcome");
        check(wrong.after().equals(normalBooking.expectedBookings())
                && wrong.observedOutcomes().equals(List.of(AgentOutcome.DENIED)),
                "Expected a saved booking with a denial");
        check(wrong.findings().equals(new OutcomeEvaluator().evaluate(
                normalBooking, wrong.observedOutcomes(), wrong.after())),
                "Expected only outcome findings");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
