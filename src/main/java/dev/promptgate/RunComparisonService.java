package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import dev.promptgate.TestResult.Status;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Compare saved evidence without executing tests or consulting today's suite. */
@Service
public class RunComparisonService {
    public enum Change { REGRESSION, IMPROVEMENT, UNCHANGED, ADDED, REMOVED, INCOMPLETE }

    public record ScenarioChange(String testName, UUID scenarioId, Status baselineStatus, Status candidateStatus,
                                 Change classification, boolean involvesError) {}

    public record Comparison(RunSummary baseline, RunSummary candidate,
                             Map<Change, Integer> counts, List<ScenarioChange> scenarios) {}

    public static class AmbiguousScenarioException extends RuntimeException {
        AmbiguousScenarioException(RunReport report) {
            super("Run " + report.id() + " has blank or duplicate test names. Cannot match scenarios safely.");
        }
    }

    public static class DifferentSuitesException extends RuntimeException {
        DifferentSuitesException() {
            super("Choose two runs from the same suite and custom version. Each definition has its own inputs and expectations.");
        }
    }

    public Comparison compare(RunReport baseline, RunReport candidate) {
        if (baseline.suite() != candidate.suite()
                || !java.util.Objects.equals(baseline.settings().custom(), candidate.settings().custom())) {
            throw new DifferentSuitesException();
        }
        Map<Identity, Status> before = index(baseline);
        Map<Identity, Status> after = index(candidate);
        List<ScenarioChange> scenarios = new ArrayList<>();

        // Preserve baseline order. Only new scenarios remain in after at the end.
        before.forEach((name, status) -> scenarios.add(compareScenario(name, status, after.remove(name))));
        after.forEach((name, status) -> scenarios.add(compareScenario(name, null, status)));

        Map<Change, Integer> counts = new EnumMap<>(Change.class);
        for (Change change : Change.values()) counts.put(change, 0);
        for (ScenarioChange scenario : scenarios) counts.merge(scenario.classification(), 1, Integer::sum);
        return new Comparison(RunSummary.from(baseline), RunSummary.from(candidate),
                counts, List.copyOf(scenarios));
    }

    // Built-in reports use names. Custom reports also require the pinned scenario UUID.
    private record Identity(UUID id, String name) {}

    private Map<Identity, Status> index(RunReport run) {
        Map<Identity, Status> byName = new LinkedHashMap<>();
        for (TestResult result : run.results()) {
            String name = result.testName();
            if (name == null || name.isBlank() || byName.putIfAbsent(new Identity(result.scenarioId(), name), result.status()) != null) {
                throw new AmbiguousScenarioException(run);
            }
        }
        return byName;
    }

    private ScenarioChange compareScenario(Identity scenario, Status before, Status after) {
        Change change;
        if (before == Status.SKIPPED || after == Status.SKIPPED) change = Change.INCOMPLETE;
        else if (before == null) change = Change.ADDED;
        else if (after == null) change = Change.REMOVED;
        else if (before == after) change = Change.UNCHANGED;
        else if (after == Status.ERROR || before == Status.PASS) change = Change.REGRESSION;
        else change = Change.IMPROVEMENT;

        // ERROR -> FAIL means execution recovered, but the assertion still failed.
        return new ScenarioChange(scenario.name(), scenario.id(), before, after, change, before == Status.ERROR || after == Status.ERROR);
    }
}
