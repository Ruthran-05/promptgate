package dev.promptgate;

import dev.promptgate.TestExecutionService.RunReport;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Store complete reports and list lightweight summaries, newest first. */
public interface RunRepository {
    int MAX_LIMIT = 100;

    void save(RunReport report);
    List<RunSummary> recent(int limit);
    Optional<RunReport> findById(UUID id);
}
