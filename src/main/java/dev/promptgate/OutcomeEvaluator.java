package dev.promptgate;

import java.util.List;

/** Check the agent's responses in command order. */
public class OutcomeEvaluator implements Evaluator {
    @Override
    public List<String> evaluate(Scenario test, List<AgentOutcome> actualOutcomes,
                                 List<Booking> actualBookings) {
        if (test.expectedOutcomes().equals(actualOutcomes)) {
            return List.of();
        }
        return List.of("Outcomes: expected " + test.expectedOutcomes()
                + ", observed " + actualOutcomes);
    }
}
