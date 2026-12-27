-- Null means the run predates request-level instrumentation.
ALTER TABLE test_results ADD COLUMN request_diagnostics TEXT;
ALTER TABLE test_runs ADD COLUMN token_coverage TEXT;
