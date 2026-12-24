package com.ai.fabric.platform.backend.deployment.authority;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.*;

@Testcontainers
class FrozenReleaseRowsPostgresTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private JdbcTemplate jdbc;
    private final DeploymentReleaseEntity release = new DeploymentReleaseEntity();

    @BeforeEach void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        release.setDeploymentId("brain");
        release.setId("release");
        release.setDeploymentVersionId("version");
        release.setTargetProfileId("target");
        release.setRuntimeAuthoritySnapshotId("snapshot");
        jdbc.execute("""
            drop table if exists platform_deployments, deployment_target_profiles, platform_deployment_releases,
                platform_deployment_versions, platform_runtime_target_authorities, platform_runtime_authority_snapshots;
            create table platform_deployments(id text, customer_id text);
            create table deployment_target_profiles(id text, active boolean);
            create table platform_deployment_releases(id text, status text);
            create table platform_deployment_versions(id text, config_hash text);
            create table platform_runtime_target_authorities(deployment_id text, target_profile_id text, generation bigint);
            create table platform_runtime_authority_snapshots(id text, fingerprint text);
            insert into platform_deployments values ('brain','owner');
            insert into deployment_target_profiles values ('target',true);
            insert into platform_deployment_releases values ('release','APPLIED_VERIFIED');
            insert into platform_deployment_versions values ('version','hash');
            insert into platform_runtime_target_authorities values ('brain','target',1),('brain','other',2),('other','target',3);
            insert into platform_runtime_authority_snapshots values ('snapshot','fingerprint');
            """);
    }

    @Test void readsEveryRowOnTheCurrentTransactionEvenAfterASuccessfulCheck() {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        tx.executeWithoutResult(status -> {
            var rows = FrozenReleaseRows.readIfSupported(jdbc, release);
            assertThat(rows.deployment().getCustomerId()).isEqualTo("owner");
            assertThat(rows.target().isActive()).isTrue();
            assertThat(rows.release().getStatus()).isEqualTo("APPLIED_VERIFIED");
            assertThat(rows.version().getConfigHash()).isEqualTo("hash");
            assertThat(rows.authority().getGeneration()).isEqualTo(1);
            assertThat(rows.snapshot().getFingerprint()).isEqualTo("fingerprint");
            jdbc.update("update deployment_target_profiles set active=false");
            assertThat(FrozenReleaseRows.readIfSupported(jdbc, release).target().isActive()).isFalse();
            status.setRollbackOnly();
        });
        assertThat(FrozenReleaseRows.readIfSupported(jdbc, release).target().isActive()).isTrue();
    }

    @Test void missingAndAmbiguousRowsCannotFallBackToAnEarlierRead() {
        assertThat(FrozenReleaseRows.readIfSupported(jdbc, release)).isNotNull();
        release.setRuntimeAuthoritySnapshotId("missing");
        assertThatThrownBy(() -> FrozenReleaseRows.readIfSupported(jdbc, release)).isInstanceOf(ResponseStatusException.class);
        release.setRuntimeAuthoritySnapshotId("snapshot");
        jdbc.update("insert into platform_runtime_target_authorities values ('brain','target',4)");
        assertThatThrownBy(() -> FrozenReleaseRows.readIfSupported(jdbc, release)).isInstanceOf(ResponseStatusException.class);
    }
}
