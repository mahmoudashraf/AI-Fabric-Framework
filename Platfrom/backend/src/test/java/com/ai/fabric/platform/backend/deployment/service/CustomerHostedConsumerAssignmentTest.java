package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.authority.*;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.*;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.tenant.entity.PlatformConsumerEntity;
import com.ai.fabric.platform.backend.tenant.service.PlatformCustomerConsumerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerHostedConsumerAssignmentTest {
    @Test void discoveryUsesExactExternalDestinationAndDoesNotConsultSharedPlatformKeys() {
        var deployments = mock(DeploymentService.class);
        var versions = mock(DeploymentVersionRepository.class);
        var consumers = mock(PlatformCustomerConsumerService.class);
        var secrets = mock(PlatformSecretService.class);
        var authority = mock(DeploymentRuntimeAuthorityService.class);
        var mapper = new ObjectMapper();
        var service = new PublicProvisioningApiService(mock(PublicApiDeploymentRepository.class), deployments, versions,
            mock(PlatformAuditService.class), secrets, consumers, mapper);
        service.setCustomerHostedSecurity(new CustomerHostedRuntimeSecurityProjection(authority, mapper));
        var consumer = new PlatformConsumerEntity(); consumer.setConsumerId("app"); consumer.setCustomerId("customer");
        var deployment = new DeploymentEntity(); deployment.setId("brain"); deployment.setCustomerId("customer"); deployment.setTenantId("tenant");
        var release = new DeploymentReleaseEntity(); release.setId("release"); release.setDeploymentId("brain");
        release.setDeploymentVersionId("version"); release.setProviderType(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE);
        release.setStatus("APPLIED_VERIFIED"); release.setVerificationStatus("PASSED"); release.setProvisioningStatus("ACTIVE");
        release.setProvisioningDetailsJson("{\"runtimeBaseUrl\":\"https://customer-host.example\",\"customerHosted\":{\"environment\":\"production\"}}");
        var version = new DeploymentVersionEntity(); version.setId("version"); version.setDeploymentId("brain");
        version.setSecurityConfigJson("{\"authzMode\":\"ALLOW_VERIFIED\",\"publicRuntimeBootstrapEnabled\":false}");
        version.setBehaviorConfigJson("{}"); version.setMarketplaceDatasetConfigJson("{}");
        when(consumers.resolvePublicConsumer("app")).thenReturn(new PlatformCustomerConsumerService.ResolvedPublicConsumer(consumer, deployment, release));
        when(versions.findById("version")).thenReturn(Optional.of(version));
        when(versions.findByDeploymentIdOrderByPublishedAtDesc("brain")).thenReturn(List.of(version));
        when(deployments.getDeploymentOverviewForExternalResolution("brain")).thenReturn(new DeploymentOverviewSummary(
            "brain", "Brain", "staging", "dev-openai-lucene", "CONVERSATIONAL", null, null, null,
            "DRAFT", null, null, null, "https://original-host.example", false, false, false, null, null, null, null, Instant.now(), Instant.now()));
        var binding = new RuntimeAuthorityBinding("customer", "tenant", "brain", "target", "version", "hash", 1,
            "destination-issuer", "destination-audience", "public-issuer", "public-audience", false, false, List.of(),
            Map.of(RuntimeAuthorityPurpose.TRUSTED_BACKEND_API_KEY, new RuntimeAuthorityBinding.SecretRevision("owned-key", "1"),
                RuntimeAuthorityPurpose.PRIVATE_ASSERTION_SIGNING_KEY, new RuntimeAuthorityBinding.SecretRevision("owned-signer", "1")));
        when(authority.requireReleaseUnchangedForRead(deployment, version, release))
            .thenReturn(new RuntimeAuthorityBinding.Snapshot("snapshot", "release", "fingerprint", binding));
        var result = service.getConsumerRuntimeAssignment("app");
        assertThat(result.runtimeBaseUrl()).isEqualTo("https://customer-host.example");
        assertThat(result.privateRuntimeIssuer()).isEqualTo("destination-issuer");
        assertThat(result.privateRuntimeAudience()).isEqualTo("destination-audience");
        assertThat(result.privateRuntimeAudienceMode()).isEqualTo("TARGET_SCOPED");
        assertThat(result.runtimeAuthMode()).isEqualTo("PRIVATE_RUNTIME_SIGNED_ASSERTION");
        assertThat(result.externalIntegrationReady()).isTrue();
        var status = service.getConsumerDeploymentStatus("app");
        assertThat(status.status()).isEqualTo("ACTIVE");
        assertThat(status.activeVersion()).isEqualTo("version");
        assertThat(status.healthStatus()).isEqualTo("UNKNOWN");
        var credentials = service.getConsumerDeploymentCredentials("app");
        assertThat(credentials.runtimeBaseUrl()).isEqualTo("https://customer-host.example");
        verifyNoInteractions(secrets);
    }
}
