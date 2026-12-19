-- Installation-owned policy: preserve the SaaS allowance when setting a local override.
ALTER TABLE platform_customers
    ADD COLUMN self_hosted_environment_limit integer
    CHECK (self_hosted_environment_limit >= 0);
