CREATE TABLE test_runs (
    id UUID PRIMARY KEY,
    completed_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    mode VARCHAR(16) NOT NULL CHECK (mode IN ('FAULTY', 'CORRECTED')),
    total INTEGER NOT NULL CHECK (total > 0),
    passed INTEGER NOT NULL CHECK (passed >= 0),
    failed INTEGER NOT NULL CHECK (failed >= 0),
    errors INTEGER NOT NULL CHECK (errors >= 0),
    pass_rate NUMERIC(4,1) NOT NULL CHECK (pass_rate BETWEEN 0 AND 100),
    elapsed_nanos BIGINT NOT NULL CHECK (elapsed_nanos >= 0),
    CHECK (total = passed + failed + errors)
);

CREATE INDEX test_runs_recent ON test_runs (completed_at DESC, id DESC);

CREATE TABLE test_results (
    run_id UUID NOT NULL REFERENCES test_runs(id) ON DELETE CASCADE,
    result_index INTEGER NOT NULL CHECK (result_index >= 0),
    test_name TEXT NOT NULL,
    status VARCHAR(8) NOT NULL CHECK (status IN ('PASS', 'FAIL', 'ERROR')),
    findings TEXT NOT NULL,
    observed_outcomes TEXT NOT NULL,
    before_bookings TEXT NOT NULL,
    after_bookings TEXT NOT NULL,
    elapsed_nanos BIGINT NOT NULL CHECK (elapsed_nanos >= 0),
    PRIMARY KEY (run_id, result_index)
);
