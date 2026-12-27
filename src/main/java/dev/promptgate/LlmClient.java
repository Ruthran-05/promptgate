package dev.promptgate;

import java.util.function.Consumer;

/** Translate only the user's text into one raw JSON action. Throw on provider failure. */
@FunctionalInterface
public interface LlmClient {
    String complete(String message);

    default String complete(String message, Consumer<LlmAttempt> attempts) {
        return complete(message);
    }
}
