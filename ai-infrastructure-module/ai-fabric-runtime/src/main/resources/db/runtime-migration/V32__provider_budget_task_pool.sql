-- Existing approvals, top-ups, requests and holds remain entirely in the original pool.
ALTER TABLE provider_budget_top_up ADD COLUMN task_only BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE provider_budget_chat_ingress ADD COLUMN task_only BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE provider_budget_attempt ADD COLUMN task_ingress_id VARCHAR(36);
ALTER TABLE provider_budget_attempt ADD CONSTRAINT fk_attempt_task_ingress
    FOREIGN KEY (approval_id, task_ingress_id) REFERENCES provider_budget_chat_ingress (approval_id, server_attempt_id);
CREATE TABLE provider_budget_task_pool (
    approval_id VARCHAR(128) PRIMARY KEY REFERENCES provider_budget_approval(approval_id),
    max_starts BIGINT NOT NULL CHECK (max_starts >= 0),
    max_tokens BIGINT NOT NULL CHECK (max_tokens >= 0),
    max_cost BIGINT NOT NULL CHECK (max_cost >= 0),
    starts BIGINT NOT NULL DEFAULT 0 CHECK (starts BETWEEN 0 AND max_starts),
    accounted_tokens BIGINT NOT NULL DEFAULT 0 CHECK (accounted_tokens BETWEEN 0 AND max_tokens),
    accounted_cost BIGINT NOT NULL DEFAULT 0 CHECK (accounted_cost BETWEEN 0 AND max_cost)
);
