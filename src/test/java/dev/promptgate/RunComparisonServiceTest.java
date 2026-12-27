package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import dev.promptgate.TestResult.Status;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static dev.promptgate.RunComparisonService.Change.*;
import static dev.promptgate.TestResult.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class RunComparisonServiceTest {
    private final RunComparisonService service = new RunComparisonService();

    static TestResult result(String name, Status status) {
        return new TestResult(name, status, List.of(), List.of(), List.of(), List.of(), 1);
    }

    static RunReport run(TestResult... results) {
        int passed = 0, failed = 0, errors = 0;
        for (TestResult result : results) {
            switch (result.status()) {
                case PASS -> passed++;
                case FAIL -> failed++;
                case ERROR -> errors++;
            }
        }
        return new RunReport(UUID.randomUUID(), Instant.now(), RunMode.FAULTY,
                results.length, passed, failed, errors, passed * 100.0 / results.length, 10, List.of(results), null);
    }

    @Test
    void identicalAndReorderedResultsAreUnchanged() {
        var a = result("First", PASS);
        var b = result("Second", FAIL);
        var baseline = run(a, b);
        assertEquals(2, service.compare(baseline, baseline).counts().get(UNCHANGED));
        var comparison = service.compare(baseline, run(b, a));
        assertEquals(2, comparison.counts().get(UNCHANGED));
        assertEquals("First", comparison.scenarios().get(0).testName());
        assertEquals(0, comparison.counts().get(REGRESSION));
    }

    @Test
    void classifiesEveryTransitionAndIdentifiesExecutionErrors() {
        Status[] ordered = { PASS, FAIL, ERROR };
        for (int i = 0; i < ordered.length; i++) {
            for (int j = 0; j < ordered.length; j++) {
                var change = service.compare(run(result("A", ordered[i])), run(result("A", ordered[j])))
                        .scenarios().get(0);
                assertEquals(i == j ? UNCHANGED : i < j ? REGRESSION : IMPROVEMENT, change.classification());
                assertEquals(ordered[i] == ERROR || ordered[j] == ERROR, change.involvesError());
                assertEquals(ordered[i], change.baselineStatus());
                assertEquals(ordered[j], change.candidateStatus());
            }
        }
    }

    @Test
    void differentNamesDoNotMatchByPosition() {
        var changes = service.compare(run(result("Old", PASS)), run(result("New", ERROR))).scenarios();
        assertEquals(REMOVED, changes.get(0).classification());
        assertNull(changes.get(0).candidateStatus());
        assertEquals(ADDED, changes.get(1).classification());
        assertNull(changes.get(1).baselineStatus());
        assertTrue(changes.get(1).involvesError());
    }

    @Test
    void rejectsAmbiguousNamesOnEitherSide() {
        var valid = run(result("A", PASS));
        var duplicate = run(result("A", PASS), result("A", FAIL));
        assertThrows(RunComparisonService.AmbiguousScenarioException.class, () -> service.compare(valid, duplicate));
        assertThrows(RunComparisonService.AmbiguousScenarioException.class, () -> service.compare(duplicate, valid));
        assertThrows(RunComparisonService.AmbiguousScenarioException.class,
                () -> service.compare(valid, run(result(" ", PASS))));
    }
}
