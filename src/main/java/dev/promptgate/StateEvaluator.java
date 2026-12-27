package dev.promptgate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Check the final booking records, including every field of each booking. */
public class StateEvaluator implements Evaluator {
    @Override
    public List<String> evaluate(Scenario test, List<AgentOutcome> actualOutcomes,
                                 List<Booking> actualBookings) {
        List<String> findings = new ArrayList<>();
        List<Booking> expected = test.expectedBookings().stream()
                .sorted(Comparator.comparing(Booking::id)).toList();
        List<Booking> actual = actualBookings.stream()
                .sorted(Comparator.comparing(Booking::id)).toList();
        if (!expected.equals(actual)) {
            findings.add("State mismatch: expected " + expected.size()
                    + " reservation record(s), observed " + actual.size());
            for (Booking booking : expected) {
                if (!actual.contains(booking)) {
                    findings.add("Expected record missing or changed: " + booking);
                }
            }
            for (Booking booking : actual) {
                if (!expected.contains(booking)) {
                    findings.add("Unexpected record: " + booking);
                }
            }
        }
        return List.copyOf(findings);
    }
}
