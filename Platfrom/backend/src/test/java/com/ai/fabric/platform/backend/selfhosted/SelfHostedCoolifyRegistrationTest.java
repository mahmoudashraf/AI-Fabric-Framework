package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderPreflightSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderCredentialRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileResolver;
import com.ai.fabric.platform.backend.deployment.service.CoolifyApiClient;
import com.ai.fabric.platform.backend.deployment.service.CoolifyConnection;
import com.ai.fabric.platform.backend.deployment.service.CoolifyProjectSummary;
import com.ai.fabric.platform.backend.deployment.service.CoolifyEnvironmentSummary;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SelfHostedCoolifyRegistrationTest {
    final InstallationProperties installation = new InstallationProperties();
    final DeploymentProviderCredentialRepository credentials = mock(DeploymentProviderCredentialRepository.class);
    final DeploymentTargetProfileRepository targets = mock(DeploymentTargetProfileRepository.class);
    final PlatformSecretService secrets = mock(PlatformSecretService.class);
    final CoolifyTargetProfileResolver resolver = mock(CoolifyTargetProfileResolver.class);
    final PlatformAuditService audit = mock(PlatformAuditService.class);
    final CoolifyApiClient client = mock(CoolifyApiClient.class);
    final SelfHostedCoolifyRegistration service = new SelfHostedCoolifyRegistration(installation, credentials,
        targets, secrets, resolver, new ObjectMapper(), audit, client);
    void nativePlacement() {
        when(resolver.requireConnection(any())).thenReturn(new CoolifyConnection("http://coolify:8080", "secret-canary", null));
        when(client.listProjects(any())).thenReturn(List.of(new CoolifyProjectSummary("project", "Local", null, null)));
        when(client.listEnvironments(any(), eq("project"))).thenReturn(List.of(
            new CoolifyEnvironmentSummary("stage-env", "staging", "project", null, null),
            new CoolifyEnvironmentSummary("prod-env", "production", "project", null, null)));
    }
    SelfHostedCoolifyRegistration.Request request(String destination) {
        return new SelfHostedCoolifyRegistration.Request("http://coolify:8080", "secret-canary", "project", "server",
            destination, "stage-env", "prod-env", "4.7.9", "company.test", "postgres:16-alpine@sha256:" + "a".repeat(64), true, true);
    }
    @Test void hostedModeCannotRegisterLocalInfrastructure() {
        assertThatThrownBy(() -> service.register(request("destination"))).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(credentials, targets, secrets, resolver, audit);
    }
    @Test void storesTwoTargetsOnlyAfterNativeVerificationAndNeverReportsDeployed() throws Exception {
        nativePlacement();
        installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        when(credentials.findById(anyString())).thenReturn(Optional.empty());
        when(targets.findById(anyString())).thenReturn(Optional.empty());
        when(resolver.preflight(any())).thenAnswer(call -> new DeploymentProviderPreflightSummary(
            ((DeploymentTargetProfileEntity) call.getArgument(0)).getId(), DeploymentProviderType.COOLIFY,
            "PASSED", "Verified native placement", "http://coolify:8080", "4.7.9", List.of(),
            new ObjectMapper().createObjectNode(), Instant.now()));
        assertThat(service.register(request("destination")).verificationStatus()).isEqualTo("PASSED");
        var capture = ArgumentCaptor.forClass(DeploymentTargetProfileEntity.class);
        verify(targets, times(2)).save(capture.capture());
        assertThat(capture.getAllValues()).extracting(DeploymentTargetProfileEntity::getEnvironmentName)
            .containsExactly("staging", "production");
        assertThat(capture.getAllValues()).allSatisfy(target -> {
            assertThat(target.getSourceStrategy()).isEqualTo("IMAGE_SOURCE");
            assertThat(target.getProviderConfigJson()).doesNotContain("secret-canary");
            assertThat(target.getProviderConfigJson()).contains("\"forceHttps\":true");
        });
        for (var target : capture.getAllValues()) {
            var defaults = new ObjectMapper().readTree(target.getResourceDefaultsJson());
            assertThat(defaults.path("runtimeDatabaseMode").asText()).isEqualTo("COOLIFY_POSTGRES");
            assertThat(defaults.path("runtimeDatabaseImage").asText()).isEqualTo(request("destination").runtimeDatabaseImage());
            assertThat(defaults.path("allowEmbeddedConnector").booleanValue()).isTrue();
            assertThat(defaults.path("runtimeLimitsCpus").asText()).isEqualTo("1.0");
            assertThat(defaults.path("connectorLimitsCpus").asText()).isEqualTo("0.25");
        }
        verify(secrets).upsertManagedSecret(eq("MANAGED_SELF_HOSTED_COOLIFY_TOKEN"), eq("secret-canary"), anyMap());
    }
    @Test void failedPlacementCannotActivateTargets() {
        nativePlacement();
        installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        when(credentials.findById(anyString())).thenReturn(Optional.empty());
        when(targets.findById(anyString())).thenReturn(Optional.empty());
        when(resolver.preflight(any())).thenReturn(new DeploymentProviderPreflightSummary("test", DeploymentProviderType.COOLIFY,
            "FAILED", "Rejected", "http://coolify:8080", "4.7.9", List.of(), new ObjectMapper().createObjectNode(), Instant.now()));
        assertThatThrownBy(() -> service.register(request("other-destination"))).isInstanceOf(ResponseStatusException.class);
        verify(targets, never()).save(any());
    }
    @Test void repeatedRegistrationCannotMoveExistingTarget() {
        installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        when(credentials.findById(anyString())).thenReturn(Optional.empty());
        var original = new DeploymentTargetProfileEntity();
        original.setId("dtp-self-hosted-staging"); original.setProviderType(DeploymentProviderType.COOLIFY);
        original.setCredentialRefId(SelfHostedCoolifyRegistration.CREDENTIAL);
        original.setProviderConfigJson("{\"serverUuid\":\"different-server\"}");
        when(targets.findById("dtp-self-hosted-staging")).thenReturn(Optional.of(original));
        assertThatThrownBy(() -> service.register(request("destination"))).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(resolver);
        verify(targets, never()).save(any());
    }
    @Test void requestStringNeverContainsCredentials() {
        assertThat(request("destination").toString()).doesNotContain("secret-canary");
    }
    @Test void mutableDatabaseImageCannotBecomeAnInstallationDefault() {
        installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        var request = new SelfHostedCoolifyRegistration.Request("http://coolify:8080", "secret-canary", "project", "server",
            "destination", "stage-env", "prod-env", "4.7.9", "company.test", "postgres:latest", true, null);
        assertThatThrownBy(() -> service.register(request)).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("immutable repository digest");
        verifyNoInteractions(credentials, targets, secrets, resolver, audit, client);
    }
    @Test void repeatRegistrationPreservesOperatorDefaultsAndFillsMissingPrerequisites() throws Exception {
        nativePlacement(); installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        when(credentials.findById(anyString())).thenReturn(Optional.empty());
        var stage = new DeploymentTargetProfileEntity();
        stage.setId("dtp-self-hosted-staging"); stage.setProviderType(DeploymentProviderType.COOLIFY);
        stage.setCredentialRefId(SelfHostedCoolifyRegistration.CREDENTIAL);
        stage.setProviderConfigJson("{\"serverUuid\":\"server\",\"destinationUuid\":\"destination\",\"projectUuid\":\"project\","
            + "\"environmentUuid\":\"stage-env\",\"baseUrl\":\"http://coolify:8080\"}");
        stage.setResourceDefaultsJson("{\"runtimeLimitsMemory\":\"1536m\",\"futureSetting\":false,\"allowEmbeddedConnector\":false}");
        when(targets.findById(anyString())).thenAnswer(call -> "dtp-self-hosted-staging".equals(call.getArgument(0))
            ? Optional.of(stage) : Optional.empty());
        when(resolver.preflight(any())).thenReturn(new DeploymentProviderPreflightSummary("local", DeploymentProviderType.COOLIFY,
            "PASSED", "Verified", "http://coolify:8080", "4.7.9", List.of(), new ObjectMapper().createObjectNode(), Instant.now()));
        service.register(request("destination"));
        var defaults = new ObjectMapper().readTree(stage.getResourceDefaultsJson());
        assertThat(defaults.path("runtimeLimitsMemory").asText()).isEqualTo("1536m");
        assertThat(defaults.has("futureSetting")).isTrue();
        assertThat(defaults.path("allowEmbeddedConnector").asBoolean(true)).isFalse();
        assertThat(defaults.has("runtimeLimitsCpus")).isFalse();
        assertThat(defaults.path("futureSetting").asBoolean()).isFalse();
        assertThat(defaults.path("runtimeDatabaseMode").asText()).isEqualTo("COOLIFY_POSTGRES");
        assertThat(defaults.path("runtimeDatabaseImage").asText()).isEqualTo(request("destination").runtimeDatabaseImage());
    }
    @Test void unknownProjectCannotBeRegisteredEvenWithValidServerPlacement() {
        nativePlacement(); installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        when(credentials.findById(anyString())).thenReturn(Optional.empty());
        when(targets.findById(anyString())).thenReturn(Optional.empty());
        when(client.listProjects(any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.register(request("destination"))).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("project could not be verified");
        verify(resolver, never()).preflight(any()); verify(targets, never()).save(any());
    }
    @Test void environmentOfAnotherProjectCannotBecomeAnActiveTarget() {
        nativePlacement(); installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        when(credentials.findById(anyString())).thenReturn(Optional.empty());
        when(targets.findById(anyString())).thenReturn(Optional.empty());
        when(client.listEnvironments(any(), eq("project"))).thenReturn(List.of(
            new CoolifyEnvironmentSummary("stage-env", "staging", "other-project", null, null),
            new CoolifyEnvironmentSummary("prod-env", "production", "project", null, null)));
        assertThatThrownBy(() -> service.register(request("destination"))).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("must belong");
        verify(resolver, never()).preflight(any()); verify(targets, never()).save(any());
    }
}
