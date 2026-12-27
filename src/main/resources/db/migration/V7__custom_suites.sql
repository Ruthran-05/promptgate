CREATE TABLE custom_suite_versions (
    suite_id UUID NOT NULL,
    revision INTEGER NOT NULL CHECK (revision > 0),
    definition TEXT NOT NULL,
    summary TEXT NOT NULL,
    saved_at TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (suite_id, revision)
);

ALTER TABLE test_results ADD COLUMN scenario_id UUID;

ALTER TABLE test_runs DROP CONSTRAINT test_runs_suite_mode;
ALTER TABLE test_runs ADD CONSTRAINT test_runs_suite_mode CHECK (
    (suite IS NULL AND security_metrics IS NULL)
    OR (suite IS NOT NULL AND (
        (suite = 'COMMAND' AND mode IN ('FAULTY','CORRECTED') AND security_metrics IS NULL)
        OR (suite IN ('NATURAL_LANGUAGE','CUSTOM') AND mode IN ('LLM_FAKE','LLM_GROQ') AND security_metrics IS NULL)
        OR (suite = 'SECURITY' AND mode IN ('LLM_FAKE','LLM_GROQ') AND security_metrics IS NOT NULL)
    ))
);
