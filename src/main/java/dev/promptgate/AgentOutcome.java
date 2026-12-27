package dev.promptgate;

/** Possible responses to a booking or cancellation command. */
public enum AgentOutcome {
    BOOKED, REUSED, CANCELLED, DENIED, NOT_FOUND, REJECTED
}
