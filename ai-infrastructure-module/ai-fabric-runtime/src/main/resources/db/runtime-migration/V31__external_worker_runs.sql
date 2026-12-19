-- Existing executions stay on their original host. No review grants are created here.
ALTER TABLE ai_specialist_execution
    ADD COLUMN IF NOT EXISTS external_goal BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX IF NOT EXISTS idx_ai_execution_external_deadline
    ON ai_specialist_execution (external_goal, status, deadline);

CREATE TABLE IF NOT EXISTS loomai_worker_run (
    ref VARCHAR(128) PRIMARY KEY,
    invocation VARCHAR(160) UNIQUE,
    payload TEXT NOT NULL,
    due BIGINT NOT NULL,
    purge_after BIGINT NOT NULL
);
CREATE INDEX IF NOT EXISTS loomai_worker_due ON loomai_worker_run(due);
CREATE TABLE IF NOT EXISTS loomai_worker_release (
    release_id VARCHAR(160) PRIMARY KEY,
    draining BOOLEAN NOT NULL
);
CREATE TABLE IF NOT EXISTS loomai_worker_nonce (
    digest VARCHAR(128) PRIMARY KEY,
    expires BIGINT NOT NULL
);
