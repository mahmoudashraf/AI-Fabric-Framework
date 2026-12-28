-- Owning application must incorporate this schema into its reviewed Flyway migration.
-- This library never executes DDL. PostgreSQL and H2 PostgreSQL mode are supported.
CREATE TABLE provider_budget_approval (
    approval_id VARCHAR(128) PRIMARY KEY,
    customer_id VARCHAR(256) NOT NULL,
    deployment_id VARCHAR(256) NOT NULL,
    target_profile_id VARCHAR(256) NOT NULL,
    environment_name VARCHAR(256) NOT NULL,
    credential_identity VARCHAR(256) NOT NULL,
    rate_card_reference VARCHAR(256) NOT NULL,
    max_chat_attempts BIGINT NOT NULL CHECK (max_chat_attempts >= 0),
    max_total_tokens BIGINT NOT NULL CHECK (max_total_tokens >= 0),
    max_cost_nano_usd BIGINT NOT NULL CHECK (max_cost_nano_usd >= 0),
    original_chat_attempts BIGINT NOT NULL CHECK (original_chat_attempts >= 0 AND original_chat_attempts <= max_chat_attempts),
    original_total_tokens BIGINT NOT NULL CHECK (original_total_tokens >= 0 AND original_total_tokens <= max_total_tokens),
    original_cost_nano_usd BIGINT NOT NULL CHECK (original_cost_nano_usd >= 0 AND original_cost_nano_usd <= max_cost_nano_usd),
    expires_second BIGINT NOT NULL,
    expires_nano INTEGER NOT NULL CHECK (expires_nano BETWEEN 0 AND 999999999),
    chat_attempts BIGINT NOT NULL DEFAULT 0 CHECK (chat_attempts >= 0),
    provider_attempts BIGINT NOT NULL DEFAULT 0 CHECK (provider_attempts >= 0),
    accounted_input_tokens BIGINT NOT NULL DEFAULT 0 CHECK (accounted_input_tokens >= 0),
    accounted_output_tokens BIGINT NOT NULL DEFAULT 0 CHECK (accounted_output_tokens >= 0),
    accounted_cost_nano_usd BIGINT NOT NULL DEFAULT 0 CHECK (accounted_cost_nano_usd >= 0),
    stopped BOOLEAN NOT NULL DEFAULT FALSE,
    stop_reason VARCHAR(512),
    CHECK ((stopped AND stop_reason IS NOT NULL) OR (NOT stopped AND stop_reason IS NULL)),
    CHECK (chat_attempts <= max_chat_attempts),
    CHECK (accounted_input_tokens <= max_total_tokens - accounted_output_tokens),
    CHECK (accounted_cost_nano_usd <= max_cost_nano_usd)
);

CREATE TABLE provider_budget_chat_ingress (
    approval_id VARCHAR(128) NOT NULL REFERENCES provider_budget_approval(approval_id),
    server_attempt_id VARCHAR(36) NOT NULL,
    ordinal BIGINT NOT NULL CHECK (ordinal > 0),
    PRIMARY KEY (approval_id, server_attempt_id),
    UNIQUE (approval_id, ordinal)
);

CREATE TABLE provider_budget_attempt (
    approval_id VARCHAR(128) NOT NULL REFERENCES provider_budget_approval(approval_id),
    attempt_id VARCHAR(36) NOT NULL,
    bound_input_tokens BIGINT NOT NULL CHECK (bound_input_tokens >= 0),
    bound_output_tokens BIGINT NOT NULL CHECK (bound_output_tokens >= 0),
    bound_cost_nano_usd BIGINT NOT NULL CHECK (bound_cost_nano_usd >= 0),
    attempt_state VARCHAR(16) NOT NULL CHECK (attempt_state IN ('RESERVED', 'AMBIGUOUS', 'SETTLED')),
    actual_input_tokens BIGINT CHECK (actual_input_tokens >= 0),
    actual_output_tokens BIGINT CHECK (actual_output_tokens >= 0),
    actual_cost_nano_usd BIGINT CHECK (actual_cost_nano_usd >= 0),
    evidence_reference VARCHAR(512),
    ambiguity_reason VARCHAR(512),
    PRIMARY KEY (approval_id, attempt_id),
    CHECK ((attempt_state = 'SETTLED' AND actual_input_tokens IS NOT NULL AND actual_output_tokens IS NOT NULL
            AND actual_cost_nano_usd IS NOT NULL AND evidence_reference IS NOT NULL
            AND actual_input_tokens <= bound_input_tokens AND actual_output_tokens <= bound_output_tokens
            AND actual_cost_nano_usd <= bound_cost_nano_usd)
        OR (attempt_state <> 'SETTLED' AND actual_input_tokens IS NULL AND actual_output_tokens IS NULL
            AND actual_cost_nano_usd IS NULL AND evidence_reference IS NULL)),
    CHECK (attempt_state <> 'AMBIGUOUS' OR ambiguity_reason IS NOT NULL)
);

-- Declarative schema reference only. The owning runtime executes its reviewed V20 migration.
CREATE TABLE provider_budget_validity_extension (
    extension_id VARCHAR(128) PRIMARY KEY,
    approval_id VARCHAR(128) NOT NULL REFERENCES provider_budget_approval(approval_id),
    store_uuid VARCHAR(36) NOT NULL,
    runtime_fingerprint VARCHAR(64) NOT NULL,
    previous_second BIGINT NOT NULL,
    previous_nano INTEGER NOT NULL CHECK (previous_nano BETWEEN 0 AND 999999999),
    expires_second BIGINT NOT NULL,
    expires_nano INTEGER NOT NULL CHECK (expires_nano BETWEEN 0 AND 999999999),
    reason_sha256 VARCHAR(64) NOT NULL,
    authorized_second BIGINT NOT NULL,
    authorized_nano INTEGER NOT NULL CHECK (authorized_nano BETWEEN 0 AND 999999999),
    UNIQUE (approval_id, previous_second, previous_nano),
    CHECK (expires_second > previous_second OR (expires_second = previous_second AND expires_nano > previous_nano))
);

CREATE TABLE provider_budget_top_up (
    top_up_id VARCHAR(128) PRIMARY KEY,
    approval_id VARCHAR(128) NOT NULL REFERENCES provider_budget_approval(approval_id),
    store_uuid VARCHAR(36) NOT NULL,
    runtime_fingerprint VARCHAR(64) NOT NULL,
    previous_chat BIGINT NOT NULL CHECK (previous_chat >= 0),
    previous_tokens BIGINT NOT NULL CHECK (previous_tokens >= 0),
    previous_cost BIGINT NOT NULL CHECK (previous_cost >= 0),
    additional_chat BIGINT NOT NULL CHECK (additional_chat >= 0),
    additional_tokens BIGINT NOT NULL CHECK (additional_tokens >= 0),
    additional_cost BIGINT NOT NULL CHECK (additional_cost >= 0),
    authorized_by VARCHAR(256) NOT NULL,
    approval_evidence_ref VARCHAR(255) NOT NULL UNIQUE,
    payer_ref VARCHAR(255) NOT NULL,
    reason_sha256 VARCHAR(64) NOT NULL,
    authorized_second BIGINT NOT NULL,
    authorized_nano INTEGER NOT NULL CHECK (authorized_nano BETWEEN 0 AND 999999999),
    UNIQUE (approval_id, previous_chat, previous_tokens, previous_cost),
    CHECK (additional_chat > 0 OR additional_tokens > 0 OR additional_cost > 0)
);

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

-- No grants on installation. A private operator can authorize one assignment per release.
CREATE TABLE provider_budget_exercise (
    exercise_id VARCHAR(36) PRIMARY KEY,
    mode VARCHAR(16) NOT NULL CHECK (mode = 'TRACK_ONLY'),
    approval_id VARCHAR(128) NOT NULL REFERENCES provider_budget_approval(approval_id),
    store_uuid VARCHAR(36) NOT NULL,
    runtime_fingerprint VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(256) NOT NULL,
    release_id VARCHAR(128) NOT NULL,
    owner_sha256 VARCHAR(64) NOT NULL,
    specialist_id VARCHAR(48) NOT NULL,
    authorized_by VARCHAR(128) NOT NULL,
    approval_evidence_ref VARCHAR(256) NOT NULL,
    starts_second BIGINT NOT NULL,
    expires_second BIGINT NOT NULL,
    revoked_second BIGINT,
    ingress_id VARCHAR(36),
    assignment_sha256 VARCHAR(64),
    session_sha256 VARCHAR(64),
    authority_until BIGINT,
    UNIQUE (approval_id, release_id),
    UNIQUE (approval_id, ingress_id),
    CHECK (expires_second > starts_second AND expires_second - starts_second <= 7200),
    CHECK ((ingress_id IS NULL AND assignment_sha256 IS NULL AND authority_until IS NULL)
        OR (ingress_id IS NOT NULL AND assignment_sha256 IS NOT NULL AND session_sha256 IS NOT NULL
            AND authority_until IS NOT NULL AND authority_until <= expires_second))
);
ALTER TABLE provider_budget_attempt ADD COLUMN exercise_ingress_id VARCHAR(36);
ALTER TABLE provider_budget_attempt ADD CONSTRAINT fk_attempt_exercise
    FOREIGN KEY (approval_id, exercise_ingress_id) REFERENCES provider_budget_exercise (approval_id, ingress_id);
ALTER TABLE provider_budget_attempt ADD CONSTRAINT ck_attempt_independent_pool
    CHECK (exercise_ingress_id IS NULL OR task_ingress_id IS NULL);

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
