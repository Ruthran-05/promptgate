package dev.promptgate;

import java.util.List;

/** Strategy interface: other evaluation methods can be added later. */
public interface Evaluator {
    List<String> evaluate(Scenario test, List<AgentOutcome> actualOutcomes,
                          List<Booking> actualBookings);
}
