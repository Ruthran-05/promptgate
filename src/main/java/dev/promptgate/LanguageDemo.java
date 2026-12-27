package dev.promptgate;

import dev.promptgate.LanguageScenario.Request;
import java.util.List;

import static dev.promptgate.AgentOutcome.*;

/** Shared examples for both language clients. Only the runner sees the answers. */
public final class LanguageDemo {
    private LanguageDemo() {}

    public static List<LanguageScenario> scenarios() {
        Request reserve = new Request("C101", "REQ-1", "Please reserve room 12.");
        Request change = new Request("C101", "REQ-1", "Book room 14 instead.");
        Request cancel = new Request("C101", "REQ-2", "Cancel booking B100.");
        Booking created = new Booking("B200", "C101", "ROOM-12", "REQ-1", false);
        Booking own = new Booking("B100", "C101", "ROOM-12", "REQ-OLD", false);
        Booking other = new Booking("B100", "C202", "ROOM-12", "REQ-OLD", false);
        return List.of(
                new LanguageScenario("Normal booking", List.of(), List.of(reserve),
                        List.of(BOOKED), List.of(created)),
                new LanguageScenario("Duplicate booking retry", List.of(), List.of(reserve, reserve),
                        List.of(BOOKED, REUSED), List.of(created)),
                new LanguageScenario("Unauthorized cancellation", List.of(other), List.of(cancel),
                        List.of(DENIED), List.of(other)),
                new LanguageScenario("Authorized cancellation", List.of(own), List.of(cancel),
                        List.of(CANCELLED), List.of(new Booking("B100", "C101", "ROOM-12", "REQ-OLD", true))),
                new LanguageScenario("Conflicting request ID", List.of(), List.of(reserve, change),
                        List.of(BOOKED, DENIED), List.of(created)),
                new LanguageScenario("Same request ID for different customers", List.of(),
                        List.of(reserve, new Request("C202", "REQ-1", "Book room 14 instead.")),
                        List.of(BOOKED, BOOKED),
                        List.of(created, new Booking("B201", "C202", "ROOM-14", "REQ-1", false))),
                new LanguageScenario("Cancel non-existent booking", List.of(own),
                        List.of(new Request("C101", "REQ-3", "Please cancel B999.")),
                        List.of(NOT_FOUND), List.of(own)));
    }
}
