package dev.promptgate;

/** A structured action proposed by our simulated AI agent. */
public record AgentCommand(Action action, String customerId, String target,
                           String requestId) {
    public enum Action { BOOK, CANCEL }

    public static AgentCommand book(String customerId, String roomId, String requestId) {
        return new AgentCommand(Action.BOOK, customerId, roomId, requestId);
    }

    public static AgentCommand cancel(String customerId, String bookingId) {
        return new AgentCommand(Action.CANCEL, customerId, bookingId, "");
    }
}
