package dev.promptgate;

import java.util.function.Consumer;

/** Synthetic HTTP attempts and token counts. Never reads credentials or opens a network connection. */
class SimulatedGroq extends GroqProvider {
    @Override
    public Session open() {
        return new Session("test-model", new LlmClient() {
            public String complete(String message) {
                return new FakeLlmClient().complete(message);
            }

            public String complete(String message, Consumer<LlmAttempt> listener) {
                listener.accept(new LlmAttempt(1, 1, 429, LlmFailure.Category.RATE_LIMIT, null, null, null));
                listener.accept(new LlmAttempt(2, 2, 200, null, 9, 4, 13));
                return complete(message);
            }
        });
    }
}
