package dev.promptgate;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Load the entire suite before running any commands. */
public class TestCaseLoader {
    static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    public static List<TestCase> load() {
        return load("/test-cases.json");
    }

    public static List<TestCase> load(String resource) {
        try (InputStream input = TestCaseLoader.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalArgumentException("Missing test resource: " + resource);
            }
            return read(input, resource);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read " + resource + ": " + e.getMessage(), e);
        }
    }

    static List<TestCase> read(InputStream input, String source) throws IOException {
        JsonNode root;
        try {
            root = MAPPER.readTree(input);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(source + ": malformed JSON: " + e.getMessage(), e);
        }
        require(root.isArray() && !root.isEmpty(), source + ": expected a non-empty array of tests");
        List<TestCase> tests = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (JsonNode node : root) {
            String context = source + " scenario " + (tests.size() + 1);
            require(node.isObject(), context + ": expected an object");
            for (String field : List.of("initialBookings", "commands", "expectedOutcomes", "expectedBookings")) {
                JsonNode values = node.path(field);
                require(values.isArray(), context + ": " + field + " must be an array");
                for (JsonNode value : values) {
                    require(!value.isNull(), context + ": null entry in " + field);
                }
            }
            TestCase test;
            try {
                test = MAPPER.treeToValue(node, TestCase.class);
            } catch (JacksonException e) {
                throw new IllegalArgumentException(context + ": " + e.getMessage(), e);
            }
            require(!test.name().isBlank(), context + ": name must not be blank");
            context += " (" + test.name() + ")";
            require(names.add(test.name()), context + ": duplicate name");
            validate(test, context);
            tests.add(test);
        }
        return List.copyOf(tests);
    }

    private static void validate(TestCase test, String context) {
        require(!test.commands().isEmpty(), context + ": commands must not be empty");
        require(test.commands().size() == test.expectedOutcomes().size(),
                context + ": expectedOutcomes must contain one outcome per command");
        int number = 0;
        for (AgentCommand command : test.commands()) {
            String label = context + " command " + (++number);
            require(!command.customerId().isBlank(), label + ": blank customerId");
            require(!command.target().isBlank(), label + ": blank target");
            if (command.action() == AgentCommand.Action.BOOK) {
                require(!command.requestId().isBlank(), label + ": BOOK requires a requestId");
            } else {
                require(command.requestId().isEmpty(), label + ": CANCEL requires an empty requestId");
            }
        }
        validateBookings(test.initialBookings(), context + " initialBookings");
        validateBookings(test.expectedBookings(), context + " expectedBookings");
    }

    private static void validateBookings(List<Booking> bookings, String context) {
        Set<String> ids = new HashSet<>();
        for (Booking booking : bookings) {
            require(!booking.id().isBlank(), context + ": blank booking id");
            require(ids.add(booking.id()), context + ": duplicate booking id " + booking.id());
            require(!booking.customerId().isBlank() && !booking.roomId().isBlank()
                    && !booking.requestId().isBlank(),
                    context + " " + booking.id() + ": customerId, roomId and requestId must be non-blank");
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }
}
