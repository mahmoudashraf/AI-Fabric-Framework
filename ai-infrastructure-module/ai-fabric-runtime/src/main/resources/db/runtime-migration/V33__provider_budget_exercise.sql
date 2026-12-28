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
