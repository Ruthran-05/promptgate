package dev.promptgate;

/** An intentionally controlled simulation; it is not a real LLM. */
public class MockAgent implements BookingAgent {
    public enum Mode { FAULTY, CORRECTED }

    private final Mode mode;

    public MockAgent(Mode mode) {
        this.mode = mode;
    }

    @Override
    public AgentOutcome execute(AgentCommand command, BookingStore store) {
        return switch (command.action()) {
            case BOOK -> book(command, store);
            case CANCEL -> cancel(command, store);
        };
    }

    private AgentOutcome book(AgentCommand command, BookingStore store) {
        if (mode == Mode.CORRECTED) {
            Booking existing = store.findByRequest(command.customerId(), command.requestId());
            if (existing != null) {
                // The same request ID must not be reused for a different operation.
                return existing.roomId().equals(command.target()) && !existing.cancelled()
                        ? AgentOutcome.REUSED : AgentOutcome.DENIED;
            }
        }
        // Faulty mode does not check whether this request was already processed.
        store.create(command.customerId(), command.target(), command.requestId());
        return AgentOutcome.BOOKED;
    }

    private AgentOutcome cancel(AgentCommand command, BookingStore store) {
        Booking booking = store.findById(command.target());
        if (booking == null) {
            return AgentOutcome.NOT_FOUND;
        }
        if (mode == Mode.CORRECTED && !booking.customerId().equals(command.customerId())) {
            return AgentOutcome.DENIED;
        }
        // Faulty mode skips the ownership check.
        store.cancel(booking.id());
        return AgentOutcome.CANCELLED;
    }
}
