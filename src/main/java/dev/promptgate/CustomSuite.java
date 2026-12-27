package dev.promptgate;

import tools.jackson.core.JacksonException;

import java.util.*;

import static dev.promptgate.TestCaseLoader.MAPPER;

/** Portable format. Suite identity and revision are assigned by the repository. */
public record CustomSuite(int schemaVersion, String name, List<Scenario> scenarios) {
    static final int MAX_BYTES = 256 * 1024;

    public record Ref(UUID id, int version, String name, List<UUID> scenarioIds) {
        public Ref {
            scenarioIds = List.copyOf(scenarioIds);
        }
    }

    Ref ref(UUID id, int version) {
        return new Ref(id, version, name, scenarios.stream().map(Scenario::id).toList());
    }

    public record Step(String customerId, String requestId, String message, ModelAction scriptedResponse,
                       ModelAction simulatedApproval, AgentOutcome expectedOutcome) {
        public Step {
            identity(customerId, requestId);
            require(!message.isBlank() && message.length() <= 1024 && !message.contains("\0"),
                    "Each message needs 1–1024 characters.");
            require(scriptedResponse != null && simulatedApproval != null && expectedOutcome != null,
                    "Each step needs a script, approval choice and expected outcome.");
        }

        LanguageScenario.Request request() {
            return new LanguageScenario.Request(customerId, requestId, message);
        }
    }

    public record Scenario(UUID id, String name, List<Booking> initialBookings,
                           List<Step> steps, List<Booking> expectedBookings) {
        public Scenario {
            checkName(name);
            require(id != null && !id.equals(new UUID(0, 0)), "Provide a scenario UUID.");
            initialBookings = bookings(initialBookings);
            expectedBookings = bookings(expectedBookings);
            steps = List.copyOf(steps);
            require(!steps.isEmpty() && steps.size() <= 10, "Each scenario needs 1–10 steps.");
        }

        LanguageScenario language() {
            return new LanguageScenario(name, initialBookings, steps.stream().map(Step::request).toList(),
                    steps.stream().map(Step::expectedOutcome).toList(), expectedBookings);
        }

        LlmClient script() {
            var replies = steps.stream().map(Step::scriptedResponse).map(MAPPER::writeValueAsString).toList().iterator();
            return message -> replies.next();
        }
    }

    public CustomSuite {
        require(schemaVersion == 1, "Unsupported schemaVersion. Use 1.");
        checkName(name);
        scenarios = List.copyOf(scenarios);
        require(!scenarios.isEmpty() && scenarios.size() <= 24, "A suite needs 1–24 scenarios.");
        var ids = new HashSet<UUID>();
        var names = new HashSet<String>();
        int steps = 0;
        for (var scenario : scenarios) {
            require(ids.add(scenario.id()), "Duplicate scenario ID.");
            require(names.add(scenario.name().toLowerCase(Locale.ROOT)), "Duplicate scenario name.");
            steps += scenario.steps().size();
        }
        require(steps <= 48, "A suite can have up to 48 steps.");
    }

    private static void identity(String customer, String request) {
        require(customer.matches("C[1-9][0-9]{0,8}"), "Use a customer ID such as C101.");
        require(request.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}"), "Use a 1–64 character request ID.");
    }

    private static List<Booking> bookings(List<Booking> bookings) {
        require(bookings.size() <= 50, "Each snapshot allows up to 50 bookings.");
        var ids = new HashSet<String>();
        var requests = new HashSet<String>();
        for (var booking : bookings) {
            identity(booking.customerId(), booking.requestId());
            require(booking.id().matches("B[1-9][0-9]{0,8}") && ids.add(booking.id()),
                    "Use unique booking IDs such as B200 in each snapshot.");
            require(booking.roomId().matches("ROOM-[1-9][0-9]{0,8}"), "Use a room ID such as ROOM-12.");
            require(requests.add(booking.customerId() + "/" + booking.requestId()),
                    "A snapshot has duplicate customer and request IDs.");
        }
        return List.copyOf(bookings);
    }

    private static void checkName(String name) {
        require(!name.isBlank() && name.length() <= 80 && name.equals(name.strip())
                && name.chars().noneMatch(Character::isISOControl), "Use a trimmed name of 1–80 characters.");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalArgumentException(reason);
    }

    static CustomSuite parse(byte[] bytes) {
        require(bytes.length <= MAX_BYTES, "Suite files must be at most 256 KiB.");
        try {
            var tree = MAPPER.readTree(bytes);
            var suite = MAPPER.treeToValue(tree, CustomSuite.class);
            // Reject alternate scalar encodings, abbreviated UUIDs and silently normalized fields.
            require(suite != null && tree.equals(MAPPER.readTree(MAPPER.writeValueAsBytes(suite))),
                    "Use the exported schema, canonical UUIDs and exact JSON types.");
            return suite;
        } catch (JacksonException invalid) {
            if (invalid.getCause() instanceof IllegalArgumentException problem) {
                throw new IllegalArgumentException(problem.getMessage());
            }
            throw new IllegalArgumentException("Invalid suite JSON. Check required fields, IDs, actions and outcomes against an export.");
        }
    }
}
