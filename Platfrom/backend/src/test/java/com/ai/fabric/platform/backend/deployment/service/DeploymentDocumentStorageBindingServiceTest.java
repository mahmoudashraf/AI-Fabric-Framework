package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.UpsertDocumentStorageBindingRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeploymentDocumentStorageBindingServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final com.ai.fabric.platform.backend.customerselfservice.service.CustomerSelfServiceOperationBoundary offerBoundary =
        mock(com.ai.fabric.platform.backend.customerselfservice.service.CustomerSelfServiceOperationBoundary.class);

    @Test
    void unchangedHostedBindingDoesNotRotateSecretsOrInvalidateFrozenReleaseEvidence() {
        var fixture=fixture("staging","staging");
        var request=s3Request("profile-staging");
        var handle=new DeploymentProviderResourceHandleEntity();handle.setId("hosted-binding");
        handle.setDeploymentId("dep-docs");handle.setTargetProfileId("profile-staging");
        handle.setStatus("CONFIGURED");handle.setMetadataJson("{\"connectorType\":\"S3_COMPATIBLE_OBJECT_STORAGE\",\"storageOwnership\":\"LOOMAI_MANAGED\",\"storageConnectionId\":\"connection\",\"bindingRevision\":3}");
        var frozenTime=java.time.Instant.parse("2026-11-04T10:00:00Z");handle.setUpdatedAt(frozenTime);
        when(fixture.handleRepository().findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc("dep-docs","profile-staging",DeploymentDocumentStorageBindingService.RESOURCE_KIND)).thenReturn(Optional.of(handle));
        String key=DeploymentDocumentStorageBindingService.secretKey("dep-docs","profile-staging");
        when(fixture.secretService().resolveSecretForDeployment(any(),eq("dep-docs"),eq("profile-staging"))).thenAnswer(call->{
            String name=call.getArgument(0);return java.util.Map.of(key+"_PREFIX",request.prefix(),key+"_BUCKET",request.bucket(),key+"_ENDPOINT",request.endpoint(),key+"_ACCESS_KEY",request.accessKey(),key+"_SECRET_KEY",request.secretKey()).get(name);
        });
        var result=fixture.service().upsertHostedConnection("dep-docs",request,"connection","bind-replay");
        assertThat(result.bindingRef()).isEqualTo("hosted-binding");
        assertThat(result.updatedAt()).isEqualTo(frozenTime);
        assertThat(result.safeMetadata().path("bindingRevision").asInt()).isEqualTo(3);
        verify(fixture.secretService(),never()).upsertTargetManagedSecret(any(),any(),any(),any(),anyMap());
        verify(fixture.secretService(),never()).upsertManagedSecret(any(),any(),anyMap());
        verify(fixture.handleRepository(),never()).save(any());
    }

    @Test
    void awsRoleBindingStoresOnlyBrokerCredentialsAndClearsStaticKeys() {
        Fixture fixture = fixture("staging", "staging");
        String key = DeploymentDocumentStorageBindingService.secretKey("dep-docs", "profile-staging");
        for (String suffix : List.of("ENDPOINT", "BUCKET", "READER_URL", "READER_TOKEN")) {
            when(fixture.secretService().isSecretPresent(key + "_" + suffix)).thenReturn(true);
        }

        var result = fixture.service().upsertAwsConnection("dep-docs", awsRequest("approved/manuals/"),
            "aws-connection", "https://console.example.test/readers/dep-docs/profile-staging",
            "private-reader-token", "123456789012", "bind-aws");

        assertThat(result.credentialsPresent()).isTrue();
        assertThat(result.safeMetadata().path("storageOwnership").asText()).isEqualTo("CUSTOMER_MANAGED");
        assertThat(result.safeMetadata().path("credentialsMode").asText()).isEqualTo("AWS_ROLE_BROKER");
        assertThat(result.safeMetadata().path("storageConnectionId").asText()).isEqualTo("aws-connection");
        assertThat(result.safeMetadata().path("bindingRevision").asLong()).isEqualTo(1);
        assertThat(result.safeMetadata().toString()).doesNotContain(
            "private-reader-token", "approved/manuals/", "https://console.example.test/readers/",
            "accessKey", "secretKey", "sessionToken");

        ArgumentCaptor<String> secretNames = ArgumentCaptor.forClass(String.class);
        verify(fixture.secretService(), times(6)).upsertTargetManagedSecret(secretNames.capture(), any(),
            eq("dep-docs"), eq("profile-staging"), anyMap());
        assertThat(secretNames.getAllValues()).containsExactlyInAnyOrder(
            key + "_ENDPOINT", key + "_REGION", key + "_BUCKET", key + "_PREFIX",
            key + "_READER_URL", key + "_READER_TOKEN");
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_READER_TOKEN"),
            eq("private-reader-token"), eq("dep-docs"), eq("profile-staging"), anyMap());
        for (String suffix : List.of("ACCESS_KEY", "SECRET_KEY", "SESSION_TOKEN")) {
            verify(fixture.secretService()).clearManagedSecret(eq(key + "_" + suffix), anyMap());
        }
        verify(fixture.secretService(), never()).upsertManagedSecret(any(), any(), anyMap());
    }

    @Test
    void unchangedAwsRoleBindingKeepsStoredTokenRevisionAndFrozenTimestamp() {
        Fixture fixture = fixture("staging", "staging");
        var handle = existingAwsBinding(fixture);
        String frozenMetadata = handle.getMetadataJson();
        Instant frozenTime = handle.getUpdatedAt();

        var result = fixture.service().upsertAwsConnection("dep-docs", awsRequest("approved/manuals/"),
            "aws-connection", "https://console.example.test/readers/dep-docs/profile-staging",
            "newly-generated-replay-token", "123456789012", "bind-aws-replay");

        assertThat(result.bindingRef()).isEqualTo(handle.getId());
        assertThat(result.credentialsPresent()).isTrue();
        assertThat(result.updatedAt()).isEqualTo(frozenTime);
        assertThat(result.safeMetadata().path("bindingRevision").asLong()).isEqualTo(3);
        assertThat(handle.getMetadataJson()).isEqualTo(frozenMetadata);
        verify(fixture.secretService(), never()).upsertTargetManagedSecret(any(), any(), any(), any(), anyMap());
        verify(fixture.secretService(), never()).upsertManagedSecret(any(), any(), anyMap());
        verify(fixture.secretService(), never()).clearManagedSecret(any(), anyMap());
        verify(fixture.handleRepository(), never()).save(any());
        verify(fixture.auditService(), never()).record(any(), any(), any(), anyMap());
    }

    @Test
    void differentAwsRolePrefixRotatesReaderTokenAndAdvancesBindingRevision() {
        Fixture fixture = fixture("staging", "staging");
        var handle = existingAwsBinding(fixture);
        Instant frozenTime = handle.getUpdatedAt();
        String key = DeploymentDocumentStorageBindingService.secretKey("dep-docs", "profile-staging");

        var result = fixture.service().upsertAwsConnection("dep-docs", awsRequest("approved/new-manuals/"),
            "aws-connection", "https://console.example.test/readers/dep-docs/profile-staging",
            "replacement-reader-token", "123456789012", "bind-aws-new-prefix");

        assertThat(result.bindingRef()).isEqualTo(handle.getId());
        assertThat(result.safeMetadata().path("bindingRevision").asLong()).isEqualTo(4);
        assertThat(result.updatedAt()).isAfter(frozenTime);
        assertThat(result.safeMetadata().toString()).doesNotContain(
            "approved/new-manuals/", "replacement-reader-token");
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_PREFIX"),
            eq("approved/new-manuals/"), eq("dep-docs"), eq("profile-staging"), anyMap());
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_READER_TOKEN"),
            eq("replacement-reader-token"), eq("dep-docs"), eq("profile-staging"), anyMap());
        for (String suffix : List.of("ACCESS_KEY", "SECRET_KEY", "SESSION_TOKEN")) {
            verify(fixture.secretService()).clearManagedSecret(eq(key + "_" + suffix), anyMap());
            verify(fixture.secretService(), never()).upsertTargetManagedSecret(eq(key + "_" + suffix),
                any(), any(), any(), anyMap());
        }
        verify(fixture.handleRepository()).save(handle);
    }

    @Test
    void genericBindingRouteCannotWriteSecretsWhenTheOfferRejectsItsTargetOrSlot() {
        Fixture fixture = fixture("staging", "staging");
        org.mockito.Mockito.doThrow(com.ai.fabric.platform.backend.customerselfservice.model.CustomerSelfServiceException
            .deny(com.ai.fabric.platform.backend.customerselfservice.model.CustomerSelfServiceException.Code.UNENTITLED_TARGET))
            .when(offerBoundary).require(eq(fixture.deployment()), eq("profile-staging"), any(),
                eq(com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.Operation.BINDING_REPLACE),
                any(), anyMap(), any(), any(), any());
        assertThatThrownBy(() -> fixture.service().upsert("dep-docs", s3Request("profile-staging"),
            "bind", "document-storage", "approved-s3")).hasMessageContaining("UNENTITLED_TARGET");
        org.mockito.Mockito.verifyNoInteractions(fixture.secretService());
        verify(fixture.handleRepository(), never()).save(any());
    }

    @Test
    void s3BindingStoresCredentialsOnlyInManagedSecretsAndProjectsSafeMetadata() throws Exception {
        Fixture fixture = fixture("staging", "staging");
        when(fixture.secretService().isSecretPresent(any())).thenReturn(true);

        var result = fixture.service().upsert("dep-docs", new UpsertDocumentStorageBindingRequest(
            "profile-staging",
            "S3_COMPATIBLE_OBJECT_STORAGE",
            "https://objects.example.test",
            "eu-west-2",
            "customer-private-bucket",
            "approved/manuals",
            "access-value",
            "secret-value",
            "session-value",
            true,
            true,
            false,
            null
        ));

        assertThat(result.bindingRef()).startsWith("dsh-");
        assertThat(result.connectorType()).isEqualTo("S3_COMPATIBLE_OBJECT_STORAGE");
        assertThat(result.credentialsPresent()).isTrue();
        assertThat(result.safeMetadata().toString())
            .contains("objects.example.test", "allowedPrefixDigest", "CUSTOMER_MANAGED")
            .doesNotContain("approved/manuals", "access-value", "secret-value", "session-value");

        String key = DeploymentDocumentStorageBindingService.secretKey("dep-docs", "profile-staging");
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_ENDPOINT"), eq("https://objects.example.test"), eq("dep-docs"), eq("profile-staging"), anyMap());
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_BUCKET"), eq("customer-private-bucket"), eq("dep-docs"), eq("profile-staging"), anyMap());
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_PREFIX"), eq("approved/manuals/"), eq("dep-docs"), eq("profile-staging"), anyMap());
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_ACCESS_KEY"), eq("access-value"), eq("dep-docs"), eq("profile-staging"), anyMap());
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_SECRET_KEY"), eq("secret-value"), eq("dep-docs"), eq("profile-staging"), anyMap());
        verify(fixture.secretService()).upsertTargetManagedSecret(eq(key + "_SESSION_TOKEN"), eq("session-value"), eq("dep-docs"), eq("profile-staging"), anyMap());

        ArgumentCaptor<DeploymentProviderResourceHandleEntity> handle =
            ArgumentCaptor.forClass(DeploymentProviderResourceHandleEntity.class);
        verify(fixture.handleRepository()).save(handle.capture());
        JsonNode metadata = objectMapper.readTree(handle.getValue().getMetadataJson());
        assertThat(metadata.has("accessKey")).isFalse();
        assertThat(metadata.has("secretKey")).isFalse();
        assertThat(metadata.has("prefix")).isFalse();
    }

    @Test
    void stagingLineageCanConfigureIndependentProductionS3Binding() {
        Fixture fixture = fixture("staging", "production");

        var result = fixture.service().upsert("dep-docs", s3Request("profile-staging"));
        assertThat(result.targetProfileId()).isEqualTo("profile-staging");
        assertThat(result.safeMetadata().path("bindingRevision").asLong()).isEqualTo(1);
        assertThat(fixture.deployment().getEnvironmentName()).isEqualTo("staging");
        verify(fixture.handleRepository()).save(any());
    }

    @Test
    void mountedFolderIsRejectedForProduction() {
        Fixture fixture = fixture("production", "production");

        assertThatThrownBy(() -> fixture.service().upsert(
            "dep-docs",
            new UpsertDocumentStorageBindingRequest(
                "profile-staging",
                "MOUNTED_FOLDER",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "/app/document-sources"
            )
        )).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("limited to non-production demos");
        verify(fixture.handleRepository(), never()).save(any());
    }

    @Test
    void mountedFolderIsRejectedWhenTheTargetCannotProvisionItsMount() {
        Fixture fixture = fixture("staging", "staging", DeploymentProviderType.RAILWAY_API);

        assertThatThrownBy(() -> fixture.service().upsert(
            "dep-docs",
            new UpsertDocumentStorageBindingRequest(
                "profile-staging",
                "MOUNTED_FOLDER",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "/app/document-sources"
            )
        )).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("only by Coolify demo target profiles");
        verify(fixture.handleRepository(), never()).save(any());
    }

    @Test
    void privateEndpointRequiresExactTargetProfileNetworkApproval() {
        Fixture blocked = fixture("staging", "staging");
        assertThatThrownBy(() -> blocked.service().upsert(
            "dep-docs",
            s3Request("profile-staging", "https://127.0.0.1", false)
        )).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("network-policy approval");

        Fixture approved = fixture(
            "staging",
            "staging",
            DeploymentProviderType.COOLIFY,
            "{\"documentStoragePrivateEndpointHosts\":[\"minio.internal\"]}"
        );
        when(approved.secretService().isSecretPresent(any())).thenReturn(true);
        var result = approved.service().upsert(
            "dep-docs",
            s3Request("profile-staging", "http://minio.internal:9000", true)
        );
        assertThat(result.safeMetadata().path("privateEndpointApproved").asBoolean()).isTrue();
        assertThat(result.safeMetadata().path("endpointHost").asText()).isEqualTo("minio.internal");
    }

    @Test
    void deploymentCleanupRemovesOnlyLoomAiBindingStateAndNeverCallsCustomerStorage() {
        Fixture fixture = fixture("staging", "staging");
        DeploymentProviderResourceHandleEntity binding = new DeploymentProviderResourceHandleEntity();
        binding.setId("dsh-documents");
        binding.setDeploymentId("dep-docs");
        binding.setTargetProfileId("profile-staging");
        binding.setResourceKind(DeploymentDocumentStorageBindingService.RESOURCE_KIND);
        when(fixture.handleRepository().findByDeploymentIdOrderByUpdatedAtDesc("dep-docs"))
            .thenReturn(java.util.List.of(binding));

        int removed = fixture.service().cleanupForDeletedDeployment(fixture.deployment());

        assertThat(removed).isEqualTo(1);
        verify(fixture.secretService(), times(10)).clearManagedSecret(any(), anyMap());
        String key=DeploymentDocumentStorageBindingService.secretKey("dep-docs","profile-staging");
        verify(fixture.secretService()).clearManagedSecret(eq(key+"_READER_URL"),anyMap());
        verify(fixture.secretService()).clearManagedSecret(eq(key+"_READER_TOKEN"),anyMap());
        verify(fixture.handleRepository()).deleteAll(java.util.List.of(binding));
        verify(fixture.auditService()).record(
            eq("DOCUMENT_STORAGE_BINDINGS_CLEANED"),
            eq("DEPLOYMENT"),
            eq("dep-docs"),
            anyMap()
        );
    }

    private DeploymentProviderResourceHandleEntity existingAwsBinding(Fixture fixture) {
        var handle = new DeploymentProviderResourceHandleEntity();
        handle.setId("aws-binding");
        handle.setDeploymentId("dep-docs");
        handle.setTargetProfileId("profile-staging");
        handle.setResourceKind(DeploymentDocumentStorageBindingService.RESOURCE_KIND);
        handle.setStatus("CONFIGURED");
        handle.setMetadataJson("""
            {"connectorType":"S3_COMPATIBLE_OBJECT_STORAGE","storageOwnership":"CUSTOMER_MANAGED",
             "credentialsMode":"AWS_ROLE_BROKER","storageConnectionId":"aws-connection","bindingRevision":3}
            """);
        handle.setUpdatedAt(Instant.parse("2026-11-04T10:00:00Z"));
        when(fixture.handleRepository().findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            "dep-docs", "profile-staging", DeploymentDocumentStorageBindingService.RESOURCE_KIND))
            .thenReturn(Optional.of(handle));
        String key = DeploymentDocumentStorageBindingService.secretKey("dep-docs", "profile-staging");
        Map<String, String> stored = Map.of(
            key + "_PREFIX", "approved/manuals/",
            key + "_BUCKET", "customer-private-bucket",
            key + "_READER_URL", "https://console.example.test/readers/dep-docs/profile-staging",
            key + "_READER_TOKEN", "original-reader-token");
        when(fixture.secretService().resolveSecretForDeployment(any(), eq("dep-docs"), eq("profile-staging")))
            .thenAnswer(call -> stored.get(call.<String>getArgument(0)));
        for (String suffix : List.of("ENDPOINT", "BUCKET", "READER_URL", "READER_TOKEN")) {
            when(fixture.secretService().isSecretPresent(key + "_" + suffix)).thenReturn(true);
        }
        return handle;
    }

    private UpsertDocumentStorageBindingRequest awsRequest(String prefix) {
        return new UpsertDocumentStorageBindingRequest(
            "profile-staging", DeploymentDocumentStorageBindingService.S3_CONNECTOR,
            "https://s3.eu-west-2.amazonaws.com", "eu-west-2", "customer-private-bucket", prefix,
            null, null, null, false, true, false, null);
    }

    private Fixture fixture(String deploymentEnvironment, String profileEnvironment) {
        return fixture(deploymentEnvironment, profileEnvironment, DeploymentProviderType.COOLIFY);
    }

    private Fixture fixture(
        String deploymentEnvironment,
        String profileEnvironment,
        DeploymentProviderType providerType
    ) {
        return fixture(deploymentEnvironment, profileEnvironment, providerType, "{}");
    }

    private Fixture fixture(
        String deploymentEnvironment,
        String profileEnvironment,
        DeploymentProviderType providerType,
        String networkPolicy
    ) {
        DeploymentRepository deploymentRepository = mock(DeploymentRepository.class);
        DeploymentAccessService accessService = mock(DeploymentAccessService.class);
        DeploymentTargetProfileRepository profileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository handleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        PlatformSecretService secretService = mock(PlatformSecretService.class);
        PlatformAuditService auditService = mock(PlatformAuditService.class);

        DeploymentEntity deployment = new DeploymentEntity();
        deployment.setId("dep-docs");
        deployment.setEnvironmentName(deploymentEnvironment);
        DeploymentTargetProfileEntity profile = new DeploymentTargetProfileEntity();
        profile.setId("profile-staging");
        profile.setEnvironmentName(profileEnvironment);
        profile.setProviderType(providerType);
        profile.setActive(true);
        profile.setNetworkPolicyJson(networkPolicy);

        when(deploymentRepository.findById("dep-docs")).thenReturn(Optional.of(deployment));
        when(deploymentRepository.findByIdForUpdate("dep-docs")).thenReturn(Optional.of(deployment));
        when(accessService.requireDeploymentAdminAccess(deployment)).thenReturn(deployment);
        when(profileRepository.findById("profile-staging")).thenReturn(Optional.of(profile));
        when(handleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            "dep-docs", "profile-staging", DeploymentDocumentStorageBindingService.RESOURCE_KIND
        )).thenReturn(Optional.empty());
        when(handleRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        return new Fixture(
            new DeploymentDocumentStorageBindingService(
                deploymentRepository,
                accessService,
                profileRepository,
                handleRepository,
                secretService,
                auditService,
                objectMapper,
                mock(com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService.class),
                offerBoundary
            ),
            deployment,
            handleRepository,
            secretService,
            auditService
        );
    }

    private UpsertDocumentStorageBindingRequest s3Request(String profileId) {
        return s3Request(profileId, "https://objects.example.test", false);
    }

    private UpsertDocumentStorageBindingRequest s3Request(
        String profileId,
        String endpoint,
        boolean allowInsecure
    ) {
        return new UpsertDocumentStorageBindingRequest(
            profileId,
            "S3_COMPATIBLE_OBJECT_STORAGE",
            endpoint,
            "eu-west-2",
            "customer-private-bucket",
            "approved/",
            "access",
            "secret",
            null,
            true,
            true,
            allowInsecure,
            null
        );
    }

    private record Fixture(
        DeploymentDocumentStorageBindingService service,
        DeploymentEntity deployment,
        DeploymentProviderResourceHandleRepository handleRepository,
        PlatformSecretService secretService,
        PlatformAuditService auditService
    ) {
    }
}
