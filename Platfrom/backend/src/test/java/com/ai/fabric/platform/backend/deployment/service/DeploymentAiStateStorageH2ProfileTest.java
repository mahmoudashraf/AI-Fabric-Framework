package com.ai.fabric.platform.backend.deployment.service;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.*;

/** Actual application test-profile boot and Hibernate validation, not a hand-created H2 schema. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:ai-state-generations-profile;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE")
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DeploymentAiStateStorageH2ProfileTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Flyway flyway;
    @Autowired private Environment environment;
    @Autowired private DeploymentAiStateStorageBindingService binding;
    @Autowired private FleetInventory fleet;

    @Test void operatorCanInventoryReleasesWithoutTheSigningKeyOrAProviderWrite() {
        var actor = new com.ai.fabric.platform.backend.security.PlatformPrincipal("operator",
            com.ai.fabric.platform.backend.security.PlatformRole.PLATFORM_ADMIN, "operator","session");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(actor,null,java.util.List.of()));
        try {
            assertThat(fleet.list()).isNotNull();
            assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim", Integer.class)).isZero();
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
    }

    @Test void configuredProfileAppliesTheGenerationMirrorAndValidatesTheFullEntitySchema() {
        var target = MigrationVersion.fromVersion(environment.getRequiredProperty("spring.flyway.target"));
        assertThat(target).isGreaterThanOrEqualTo(MigrationVersion.fromVersion("120.36.2"));
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(flyway.info().current().getVersion()).isEqualTo(target);
        assertThat(jdbc.queryForObject("select count(*) from deployment_ai_state_storage_credential_generations", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
            select count(*) from information_schema.columns where table_name='platform_deployment_releases'
             and column_name in ('ai_state_storage_snapshot_json','ai_state_storage_fingerprint')
            """, Integer.class)).isEqualTo(2);
        assertThat(AopUtils.isAopProxy(binding)).isTrue();
    }

    @Test void profileGenerationCannotExistWithoutItsImmutableVersionApproval() {
        assertThatThrownBy(() -> jdbc.update("""
            insert into deployment_ai_state_storage_credential_generations
            (binding_id,version_id,generation_id,generation_json,fingerprint,created_at) values (?,?,?,?,?,current_timestamp)
            """, "missing-binding", "missing-version", "unapproved-generation", "{}", "f".repeat(64)))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("select count(*) from deployment_ai_state_storage_credential_generations", Integer.class)).isZero();
    }
}
