package dev.promptgate;

import java.util.ArrayList;
import java.util.List;

/** Run a group of evaluators as one check and keep all their findings. */
public class CompositeEvaluator implements Evaluator {
    private final List<Evaluator> evaluators;

    public CompositeEvaluator(List<Evaluator> evaluators) {
        this.evaluators = List.copyOf(evaluators);
    }

    public static CompositeEvaluator standard() {
        return new CompositeEvaluator(List.of(new OutcomeEvaluator(), new StateEvaluator()));
    }

    @Override
    public List<String> evaluate(Scenario test, List<AgentOutcome> actualOutcomes,
                                 List<Booking> actualBookings) {
        List<String> findings = new ArrayList<>();
        for (Evaluator evaluator : evaluators) {
            findings.addAll(evaluator.evaluate(test, actualOutcomes, actualBookings));
        }
        return List.copyOf(findings);
    }
}
