package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.*;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerHostedRuntimeSecurityProjectionTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentRuntimeAuthorityService authority = mock(DeploymentRuntimeAuthorityService.class);
    private final CustomerHostedRuntimeSecurityProjection service = new CustomerHostedRuntimeSecurityProjection(authority, mapper);
    private RuntimeAuthorityBinding binding() {
        return new RuntimeAuthorityBinding("customer", "tenant", "brain", "target", "version", "hash", 1,
            "destination-private", "destination-private-audience", "destination-public", "destination-public-audience",
            true, true, List.of("https://customer.example"), Map.of());
    }

    @Test void publicMetadataUsesFrozenDestinationOriginsAndNeverRewritesThePublishedVersion() throws Exception {
        var version = new DeploymentVersionEntity();
        version.setSecurityConfigJson("""
            {"authzMode":"REMOTE_HTTP","publicRuntimeBootstrapEnabled":true,
              "publicRuntimeTokenIssuer":"source-issuer","corsAllowedOrigins":"https://source.example","preserved":42}
            """);
        var original = version.getSecurityConfigJson();
        var projected = service.project(version, binding());
        assertThat(projected.path("publicRuntimeTokenIssuer").asText()).isEqualTo("destination-public");
        assertThat(projected.path("privateRuntimeAcceptedAudiences").asText()).isEqualTo("destination-private-audience");
        assertThat(projected.path("corsAllowedOrigins").asText()).isEqualTo("https://customer.example");
        assertThat(projected.path("authzMode").asText()).isEqualTo("REMOTE_HTTP");
        assertThat(projected.path("preserved").asInt()).isEqualTo(42);
        assertThat(version.getSecurityConfigJson()).isEqualTo(original);
        assertThat(projected.toString()).doesNotContain("signingKey", "apiKey", "secretValue");
    }

    @Test void privateOnlyBrainIsNotAdvertisedAsPublicJustBecauseAuthorityExists() {
        var version = new DeploymentVersionEntity();
        version.setSecurityConfigJson("{\"publicRuntimeBootstrapEnabled\":false,\"authzMode\":\"ALLOW_VERIFIED\"}");
        var projected = service.project(version, binding());
        assertThat(ManagedDeploymentProfileCatalog.publicRuntimeRequested(projected)).isFalse();
        assertThat(projected.path("publicRuntimeBootstrapEnabled").asBoolean()).isFalse();
        assertThat(projected.path("privateRuntimeAcceptedIssuers").asText()).isEqualTo("destination-private");
    }

    @Test void bindingRequiresCanonicalReadbackAndRejectsUseForManagedReleases() {
        var deployment = new DeploymentEntity(); var version = new DeploymentVersionEntity(); var release = new DeploymentReleaseEntity();
        release.setProviderType(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE);
        when(authority.requireReleaseUnchangedForRead(deployment, version, release))
            .thenReturn(new RuntimeAuthorityBinding.Snapshot("snapshot", "release", "fingerprint", binding()));
        assertThat(service.binding(deployment, version, release)).isEqualTo(binding());
        verify(authority).requireReleaseUnchangedForRead(deployment, version, release);
        release.setProviderType(DeploymentProviderType.COOLIFY);
        assertThatThrownBy(() -> service.binding(deployment, version, release)).isInstanceOf(IllegalArgumentException.class);
        verifyNoMoreInteractions(authority);
    }
}
