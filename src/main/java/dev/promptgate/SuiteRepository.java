package dev.promptgate;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.*;

import static dev.promptgate.TestCaseLoader.MAPPER;

interface SuiteRepository {
    class Conflict extends RuntimeException {}
    class Missing extends RuntimeException {}

    List<CustomSuite.Ref> versions();
    CustomSuite get(UUID id, int version);
    void insert(CustomSuite.Ref ref, CustomSuite suite);

    default CustomSuite.Ref create(CustomSuite suite) {
        var ref = suite.ref(UUID.randomUUID(), 1);
        insert(ref, suite);
        return ref;
    }

    default CustomSuite.Ref revise(UUID id, int base, CustomSuite suite) {
        get(id, base);
        // The unique next revision prevents lost updates, including across JVMs.
        var ref = suite.ref(id, base + 1);
        insert(ref, suite);
        return ref;
    }
}

@Repository
@Profile("!postgres")
class MemorySuiteRepository implements SuiteRepository {
    private record Key(UUID id, int version) {}
    private final Map<Key, CustomSuite> history = new LinkedHashMap<>();

    public synchronized void insert(CustomSuite.Ref ref, CustomSuite suite) {
        if (history.putIfAbsent(new Key(ref.id(), ref.version()), suite) != null) throw new Conflict();
    }

    public synchronized CustomSuite get(UUID id, int version) {
        var result = history.get(new Key(id, version));
        if (result == null) throw new Missing();
        return result;
    }

    public synchronized List<CustomSuite.Ref> versions() {
        var all = new ArrayList<CustomSuite.Ref>();
        history.forEach((key, suite) -> all.add(suite.ref(key.id(), key.version())));
        Collections.reverse(all);
        return all;
    }
}

@Repository
@Profile("postgres")
class JdbcSuiteRepository implements SuiteRepository {
    private final JdbcTemplate jdbc;

    JdbcSuiteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(CustomSuite.Ref ref, CustomSuite suite) {
        try {
            jdbc.update("INSERT INTO custom_suite_versions (suite_id, revision, definition, summary) VALUES (?, ?, ?, ?)",
                    ref.id(), ref.version(), MAPPER.writeValueAsString(suite), MAPPER.writeValueAsString(ref));
        } catch (DuplicateKeyException stale) {
            throw new Conflict();
        }
    }

    public CustomSuite get(UUID id, int version) {
        var rows = jdbc.query("SELECT definition FROM custom_suite_versions WHERE suite_id = ? AND revision = ?",
                (row, i) -> MAPPER.readValue(row.getString(1), CustomSuite.class), id, version);
        if (rows.isEmpty()) throw new Missing();
        return rows.get(0);
    }

    public List<CustomSuite.Ref> versions() {
        return jdbc.query("SELECT summary FROM custom_suite_versions ORDER BY saved_at DESC, revision DESC",
                (row, i) -> MAPPER.readValue(row.getString(1), CustomSuite.Ref.class));
    }
}
