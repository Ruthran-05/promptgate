package dev.promptgate;

import java.util.List;

/** Our independent specification: input, expected actions, and expected state. */
public record TestCase(String name, List<Booking> initialBookings,
                       List<AgentCommand> commands,
                       List<AgentOutcome> expectedOutcomes,
                       List<Booking> expectedBookings) implements Scenario {
    public TestCase {
        initialBookings = List.copyOf(initialBookings);
        commands = List.copyOf(commands);
        expectedOutcomes = List.copyOf(expectedOutcomes);
        expectedBookings = List.copyOf(expectedBookings);
    }
}
