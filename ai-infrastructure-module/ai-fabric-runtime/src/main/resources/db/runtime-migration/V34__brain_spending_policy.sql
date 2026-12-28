-- V33 exercise receipts remain historical evidence, never standing authority.
CREATE TABLE provider_budget_policy (
    approval_id VARCHAR(128) NOT NULL REFERENCES provider_budget_approval(approval_id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    mode VARCHAR(16) NOT NULL CHECK (mode IN ('ENFORCED','TRACK_ONLY')),
    store_uuid VARCHAR(36) NOT NULL,
    runtime_fingerprint VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(256) NOT NULL,
    changed_on_release VARCHAR(128) NOT NULL,
    changed_by VARCHAR(256) NOT NULL,
    changed_second BIGINT NOT NULL,
    change_id VARCHAR(36) NOT NULL UNIQUE,
    PRIMARY KEY (approval_id, revision)
);

CREATE TABLE provider_budget_policy_ingress (
    approval_id VARCHAR(128) NOT NULL,
    revision BIGINT NOT NULL,
    ingress_id VARCHAR(36) NOT NULL,
    release_id VARCHAR(128) NOT NULL,
    required_scope VARCHAR(64) NOT NULL,
    principal_sha256 VARCHAR(64) NOT NULL,
    assignment_sha256 VARCHAR(64),
    starts_second BIGINT NOT NULL,
    authority_until BIGINT NOT NULL,
    PRIMARY KEY (approval_id, ingress_id),
    FOREIGN KEY (approval_id, revision) REFERENCES provider_budget_policy (approval_id, revision),
    UNIQUE (approval_id, release_id, assignment_sha256),
    CHECK (authority_until > starts_second)
);

ALTER TABLE provider_budget_attempt ADD COLUMN policy_ingress_id VARCHAR(36);
ALTER TABLE provider_budget_attempt ADD CONSTRAINT fk_attempt_policy_ingress
    FOREIGN KEY (approval_id, policy_ingress_id) REFERENCES provider_budget_policy_ingress (approval_id, ingress_id);
ALTER TABLE provider_budget_attempt ADD CONSTRAINT ck_attempt_policy_pool
    CHECK (policy_ingress_id IS NULL OR (task_ingress_id IS NULL AND exercise_ingress_id IS NULL));
CREATE INDEX ix_provider_budget_policy_attempts ON provider_budget_attempt (approval_id, policy_ingress_id);
