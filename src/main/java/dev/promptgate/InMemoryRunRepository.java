package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
@Profile("!postgres")
public class InMemoryRunRepository implements RunRepository {
    private static final Comparator<RunReport> NEWEST_FIRST = Comparator
            .comparing(RunReport::completedAt).thenComparing(run -> run.id().toString()).reversed();
    private final Map<UUID, RunReport> runs = new HashMap<>();

    @Override
    public synchronized void save(RunReport report) {
        if (runs.putIfAbsent(report.id(), report) != null) {
            throw new IllegalStateException("Duplicate run ID");
        }
        if (runs.size() > MAX_LIMIT) {
            RunReport oldest = runs.values().stream().max(NEWEST_FIRST).orElseThrow();
            runs.remove(oldest.id());
        }
    }

    @Override
    public synchronized List<RunSummary> recent(int limit) {
        return runs.values().stream().sorted(NEWEST_FIRST).limit(limit).map(RunSummary::from).toList();
    }

    @Override
    public synchronized Optional<RunReport> findById(UUID id) {
        return Optional.ofNullable(runs.get(id));
    }
}
