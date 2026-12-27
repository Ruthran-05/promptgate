package dev.promptgate;

import org.springframework.stereotype.Component;

/** Create a client only for a confirmed run. Tests replace this factory with a fake. */
@Component
public class GroqProvider {
    public record Session(String model, LlmClient client) {}

    public Session open() {
        GroqLlmClient client = GroqLlmClient.fromEnvironment();
        return new Session(client.model(), client);
    }
}
