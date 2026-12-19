package com.ai.fabric.platform.backend.secret.entity;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
    "platform.installation.mode=SELF_HOSTED",
    "platform.installation.secret-encryption-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
})
@ActiveProfiles("test")
@EnableConfigurationProperties(InstallationProperties.class)
@Import(PlatformSecretValueConverter.class)
class SelfHostedSecretPersistenceTest {
    @Autowired PlatformSecretRepository secrets;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;

    @Test void databaseContainsCiphertextWhileScopedEntityReadsRemainUsable() {
        var secret = new PlatformSecretEntity();
        secret.setName("MANAGED_SELF_HOSTED_TEST");
        secret.setSecretValue("self-hosted-at-rest-canary");
        secret.setUpdatedAt(Instant.now());
        secret.setScopeType(PlatformSecretScopeType.GLOBAL_PLATFORM);
        secret.setOwnerType(PlatformSecretOwnerType.PLATFORM_MANAGED);
        secret.setManagedByPlatform(true);
        secret.setCleanupPolicy(PlatformSecretCleanupPolicy.KEEP);
        secrets.saveAndFlush(secret);
        assertThat(jdbc.queryForObject("select secret_value from platform_secrets where name = ?", String.class,
            secret.getName())).startsWith("loomai-secret:v1:").doesNotContain("self-hosted-at-rest-canary");
        entities.clear();
        assertThat(secrets.findById(secret.getName()).orElseThrow().getSecretValue()).isEqualTo("self-hosted-at-rest-canary");
    }
}
