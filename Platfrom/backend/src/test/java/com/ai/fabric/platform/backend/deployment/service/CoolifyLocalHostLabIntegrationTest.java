package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderCredentialEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderCredentialRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real loopback Coolify, not an external environment or a mocked HTTP server. */
@EnabledIfEnvironmentVariable(named = "LOOMAI_COOLIFY_LOCAL_HOST_LAB", matches = "true")
class CoolifyLocalHostLabIntegrationTest {

    @Test
    void actualPlatformPreflightAcceptsTheNewIsolatedWorkerAndRejectsUnrelatedPlacement() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Path directory = Path.of(System.getProperty("user.home"), ".codex/private/loomai-deployment-host-lab");
        var manifest = mapper.readTree(Files.readString(directory.resolve("target-profile.private.json")));
        var config = manifest.path("providerConfig");
        assertThat(config.path("baseUrl").asText()).isEqualTo("http://127.0.0.1:18800");
        assertThat(manifest.path("id").asText()).isEqualTo("dtp-coolify-local-host-lab");
        assertThat(manifest.path("active").asBoolean()).isFalse();
        String token = mapper.readTree(Files.readString(directory.resolve("api-token.private.json"))).path("token").asText();
        assertThat(token).isNotBlank();

        var repository = mock(DeploymentProviderCredentialRepository.class);
        var secrets = mock(PlatformSecretService.class);
        var credential = new DeploymentProviderCredentialEntity();
        credential.setId("LOCAL_LAB_ONLY");
        credential.setProviderType(DeploymentProviderType.COOLIFY);
        credential.setSecretRef("LOCAL_LAB_ONLY");
        when(repository.findById("LOCAL_LAB_ONLY")).thenReturn(Optional.of(credential));
        when(secrets.resolveSecret("LOCAL_LAB_ONLY")).thenReturn(token);

        var profile = new DeploymentTargetProfileEntity();
        profile.setId(manifest.path("id").asText());
        profile.setProviderType(DeploymentProviderType.COOLIFY);
        profile.setCredentialRefId("LOCAL_LAB_ONLY");
        profile.setProviderConfigJson(config.toString());
        profile.setResourceDefaultsJson(manifest.path("resourceDefaults").toString());
        var resolver = new CoolifyTargetProfileResolver(repository, secrets, new CoolifyApiClient(mapper), mapper);
        var result = resolver.preflight(profile);
        assertThat(result.status()).isEqualTo("PASSED");
        assertThat(result.version()).isEqualTo("4.7.9");
        assertThat(result.checks()).contains("credential_resolved", "server_ready", "destination_server_matches");
        assertThat(result.toString()).doesNotContain(token);

        var unrelated = ((com.fasterxml.jackson.databind.node.ObjectNode) config).deepCopy();
        unrelated.put("destinationUuid", "unrelated-local-lab-destination");
        profile.setProviderConfigJson(unrelated.toString());
        var rejected = resolver.preflight(profile);
        assertThat(rejected.status()).isEqualTo("FAILED");
        assertThat(rejected.toString()).doesNotContain(token);
    }
}
