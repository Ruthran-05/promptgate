package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.SQLException;

/** V1 left its mode check unnamed. PostgreSQL and H2 generate different names. */
public class V2__support_language_runs extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws SQLException {
        try (var sql = context.getConnection().createStatement()) {
            String name;
            try (var checks = sql.executeQuery("""
                    SELECT t.constraint_name
                    FROM information_schema.table_constraints t
                    JOIN information_schema.check_constraints c
                      ON t.constraint_schema = c.constraint_schema AND t.constraint_name = c.constraint_name
                    WHERE t.table_schema = CURRENT_SCHEMA AND LOWER(t.table_name) = 'test_runs'
                      AND t.constraint_type = 'CHECK'
                      AND c.check_clause LIKE '%FAULTY%' AND c.check_clause LIKE '%CORRECTED%'
                    """)) {
                if (!checks.next()) throw new SQLException("Missing V1 mode constraint");
                name = checks.getString(1);
                if (checks.next()) throw new SQLException("Ambiguous V1 mode constraint");
            }
            sql.execute("ALTER TABLE test_runs DROP CONSTRAINT " + sql.enquoteIdentifier(name, true));
            sql.execute("""
                    ALTER TABLE test_runs ADD CONSTRAINT test_runs_allowed_mode
                    CHECK (mode IN ('FAULTY', 'CORRECTED', 'LLM_FAKE', 'LLM_GROQ'))
                    """);
            sql.execute("ALTER TABLE test_runs ADD COLUMN provider VARCHAR(32)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN model VARCHAR(128)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN request_count INTEGER CHECK (request_count >= 0)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN http_attempts INTEGER CHECK (http_attempts >= 0)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN latency_nanos BIGINT CHECK (latency_nanos >= 0)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN prompt_tokens BIGINT CHECK (prompt_tokens >= 0)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN completion_tokens BIGINT CHECK (completion_tokens >= 0)");
            sql.execute("ALTER TABLE test_runs ADD COLUMN total_tokens BIGINT CHECK (total_tokens >= 0)");
        }
    }
}
