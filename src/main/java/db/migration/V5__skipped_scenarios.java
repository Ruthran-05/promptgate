package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.SQLException;
import java.sql.Statement;

/** V1 used generated check names. Match only the two checks that need to admit skipped cases. */
public class V5__skipped_scenarios extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws SQLException {
        try (var sql = context.getConnection().createStatement()) {
            String totals = checkName(sql, "test_runs", "PASSED", "FAILED", "ERRORS");
            String statuses = checkName(sql, "test_results", "'PASS'", "'FAIL'", "'ERROR'");
            sql.execute("ALTER TABLE test_runs ADD COLUMN skipped INTEGER DEFAULT 0 NOT NULL CHECK (skipped >= 0)");
            sql.execute("ALTER TABLE test_runs DROP CONSTRAINT " + totals);
            sql.execute("ALTER TABLE test_runs ADD CONSTRAINT run_counts CHECK (total = passed + failed + errors + skipped)");
            sql.execute("ALTER TABLE test_results DROP CONSTRAINT " + statuses);
            sql.execute("ALTER TABLE test_results ADD CONSTRAINT scenario_status CHECK (status IN ('PASS','FAIL','ERROR','SKIPPED'))");
        }
    }

    private String checkName(Statement sql, String table, String first, String second, String third) throws SQLException {
        String name = null;
        try (var checks = sql.executeQuery("""
                SELECT t.constraint_name, UPPER(c.check_clause)
                FROM information_schema.table_constraints t
                JOIN information_schema.check_constraints c
                  ON t.constraint_schema = c.constraint_schema AND t.constraint_name = c.constraint_name
                WHERE t.table_schema = CURRENT_SCHEMA AND t.constraint_type = 'CHECK'
                  AND LOWER(t.table_name) = '%s'
                """.formatted(table))) {
            while (checks.next()) {
                String clause = checks.getString(2);
                if (clause.contains(first) && clause.contains(second) && clause.contains(third)) {
                    if (name != null) throw new SQLException("Ambiguous V1 check on " + table);
                    name = checks.getString(1);
                }
            }
        }
        if (name == null) throw new SQLException("Missing V1 check on " + table);
        return sql.enquoteIdentifier(name, true);
    }
}
