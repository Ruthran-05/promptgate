package dev.promptgate;

/** A booking agent handles one command using the supplied store. */
public interface BookingAgent {
    AgentOutcome execute(AgentCommand command, BookingStore store);
}
