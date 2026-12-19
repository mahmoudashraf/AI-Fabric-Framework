ALTER TABLE platform_customers
    ADD COLUMN self_hosted_environment_limit integer
    CHECK (self_hosted_environment_limit >= 0);

-- Installation schema must exist before transactional identity/catalogue fixtures run.
CREATE TABLE IF NOT EXISTS platform_local_installation (
    id varchar(64) PRIMARY KEY,
    initialized boolean NOT NULL DEFAULT false,
    initialized_at timestamp with time zone,
    admin_user_id varchar(64),
    owner_user_id varchar(64),
    customer_id varchar(64)
);

INSERT INTO platform_local_installation (id, initialized)
SELECT 'local', false
WHERE NOT EXISTS (SELECT 1 FROM platform_local_installation WHERE id = 'local');
