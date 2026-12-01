-- An installation awaiting the customer has not been applied. Preserve existing timestamps.
ALTER TABLE platform_deployment_releases ALTER COLUMN applied_at DROP NOT NULL;

ALTER TABLE platform_deployment_releases
    ADD CONSTRAINT ck_release_applied_at_or_customer_installation_pending
    CHECK (
        applied_at IS NOT NULL
        OR (
            provider_type IS NOT NULL
            AND provider_type = 'CUSTOMER_HOSTED_COMPOSE'
            AND provisioning_status = 'AWAITING_CUSTOMER'
            AND (
                (status = 'CUSTOMER_INSTALLATION_PENDING' AND verification_status = 'NOT_RUN')
                OR (status = 'CUSTOMER_INSTALLATION_CHECK_FAILED' AND verification_status = 'FAILED')
            )
        )
    );
