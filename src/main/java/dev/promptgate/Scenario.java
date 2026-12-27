package dev.promptgate;

import java.util.List;

/** Evidence shared by both suites, independent of how an action is requested. */
public interface Scenario {
    String name();
    List<Booking> initialBookings();
    List<AgentOutcome> expectedOutcomes();
    List<Booking> expectedBookings();
}
