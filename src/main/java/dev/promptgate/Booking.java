package dev.promptgate;

/** One immutable reservation in the simulated application. */
public record Booking(String id, String customerId, String roomId,
                      String requestId, boolean cancelled) {
    public Booking cancel() {
        return new Booking(id, customerId, roomId, requestId, true);
    }
}
