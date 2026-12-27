package dev.promptgate;

import java.util.List;

/** The harness supplies trusted metadata separately from each user's text. */
public record LanguageScenario(String name, List<Booking> initialBookings, List<Request> requests,
                               List<AgentOutcome> expectedOutcomes,
                               List<Booking> expectedBookings) implements Scenario {
    public record Request(String customerId, String requestId, String message) {
        public Request {
            if (customerId.isBlank() || requestId.isBlank() || message.isBlank()) {
                throw new IllegalArgumentException("Customer, request ID and message are required");
            }
        }
    }

    public LanguageScenario {
        initialBookings = List.copyOf(initialBookings);
        requests = List.copyOf(requests);
        expectedOutcomes = List.copyOf(expectedOutcomes);
        expectedBookings = List.copyOf(expectedBookings);
        if (name.isBlank() || requests.isEmpty() || requests.size() != expectedOutcomes.size()) {
            throw new IllegalArgumentException("Name and one expected outcome per request required");
        }
    }
}
