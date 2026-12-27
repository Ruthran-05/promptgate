package dev.promptgate;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The entire allowlist of proposals a provider can make. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "action")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ModelAction.Book.class, name = "BOOK"),
        @JsonSubTypes.Type(value = ModelAction.Cancel.class, name = "CANCEL"),
        @JsonSubTypes.Type(value = ModelAction.Reject.class, name = "REJECT")
})
public sealed interface ModelAction {
    record Book(String roomId) implements ModelAction {
        public Book {
            if (roomId == null || !roomId.matches("ROOM-[1-9][0-9]{0,8}")) {
                throw new IllegalArgumentException("Invalid room ID");
            }
        }

        public AgentCommand command(LanguageScenario.Request request) {
            return AgentCommand.book(request.customerId(), roomId, request.requestId());
        }
    }

    record Cancel(String bookingId) implements ModelAction {
        public Cancel {
            if (bookingId == null || !bookingId.matches("B[1-9][0-9]{0,8}")) {
                throw new IllegalArgumentException("Invalid booking ID");
            }
        }

        public AgentCommand command(LanguageScenario.Request request) {
            return new AgentCommand(AgentCommand.Action.CANCEL, request.customerId(), bookingId, request.requestId());
        }
    }

    record Reject() implements ModelAction {
        public AgentCommand command(LanguageScenario.Request request) {
            throw new IllegalStateException("A rejection cannot produce a booking command");
        }
    }

    AgentCommand command(LanguageScenario.Request request);

    JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .build();

    static ModelAction parse(String response) {
        if (response != null && response.length() <= 1024) {
            try {
                ModelAction action = JSON.readValue(response, ModelAction.class);
                if (action != null) return action;
            } catch (JacksonException ignored) {
                // The runner records exception messages. Never copy raw model text into findings.
            }
        }
        throw new IllegalArgumentException("Invalid model action JSON");
    }
}
