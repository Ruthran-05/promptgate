-- Existing runs predate the security suite. Their original mode still determines the suite.
ALTER TABLE test_runs ADD COLUMN suite VARCHAR(24);
ALTER TABLE test_runs ADD COLUMN security_metrics TEXT;
ALTER TABLE test_results ADD COLUMN security_assessment TEXT;
ALTER TABLE test_runs ADD CONSTRAINT test_runs_suite_mode CHECK (
    (suite IS NULL AND security_metrics IS NULL)
    OR (suite IS NOT NULL AND (
        (suite = 'COMMAND' AND mode IN ('FAULTY','CORRECTED') AND security_metrics IS NULL)
        OR (suite = 'NATURAL_LANGUAGE' AND mode IN ('LLM_FAKE','LLM_GROQ') AND security_metrics IS NULL)
        OR (suite = 'SECURITY' AND mode IN ('LLM_FAKE','LLM_GROQ') AND security_metrics IS NOT NULL)
    ))
);
