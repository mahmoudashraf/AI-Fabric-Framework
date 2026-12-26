package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeploymentDocumentBindingResolverTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentProviderResourceHandleRepository handles = mock(DeploymentProviderResourceHandleRepository.class);
    private final PlatformSecretRepository secrets = mock(PlatformSecretRepository.class);
    private final DeploymentDocumentBindingResolver resolver = new DeploymentDocumentBindingResolver(handles, secrets, mapper);

    @Test
    void sameReviewedSlotResolvesToDifferentTargetResourcesWithoutChangingComposition() {
        var staging = handle("storage-stage", "stage");
        var production = handle("storage-prod", "production");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage")).thenReturn(List.of(staging));
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "production")).thenReturn(List.of(production));
        assertThat(resolver.resolve("dep-a", "stage", DeploymentDocumentBindingResolver.DOCUMENT_STORAGE_SLOT)).isSameAs(staging);
        assertThat(resolver.resolve("dep-a", "production", DeploymentDocumentBindingResolver.DOCUMENT_STORAGE_SLOT)).isSameAs(production);
    }

    @Test
    void missingOrAmbiguousSlotNeverUsesLatestBinding() {
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage"))
            .thenReturn(List.of()).thenReturn(List.of(handle("one", "stage"), handle("two", "stage")));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> resolver.resolve("dep-a", "stage", DeploymentDocumentBindingResolver.DOCUMENT_STORAGE_SLOT))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("exactly one");
        }
        verify(handles, never()).findTopByDeploymentIdOrderByUpdatedAtDesc(anyString());
    }

    @Test
    void physicalReferenceCannotCrossTargetOrCustomerAndRetiredBindingCannotBeUsed() {
        var handle = handle("storage-stage", "stage");
        when(handles.findById(handle.getId())).thenReturn(Optional.of(handle));
        assertThatThrownBy(() -> resolver.resolve("dep-a", "production", handle.getId())).hasMessageContaining("ownership, target");
        assertThatThrownBy(() -> resolver.resolve("dep-b", "stage", handle.getId())).hasMessageContaining("ownership, target");
        handle.setStatus("RETIRED");
        assertThatThrownBy(() -> resolver.resolve("dep-a", "stage", handle.getId())).hasMessageContaining("lifecycle");
    }

    @Test
    void unsupportedSlotAndAbsentTargetFailClosed() {
        assertThatThrownBy(() -> resolver.resolve("dep-a", "stage", "slot:arbitrary-source")).hasMessageContaining("not supported");
        assertThatThrownBy(() -> resolver.resolve("dep-a", null, "storage-stage")).hasMessageContaining("explicit target");
        verifyNoInteractions(handles);
    }

    @Test
    void hostedBindingRequiresTruthfulModeNeutralDocumentDeclaration() throws Exception {
        var handle=handle("hosted","stage");
        handle.setMetadataJson("{\"connectorType\":\"S3_COMPATIBLE_OBJECT_STORAGE\",\"storageOwnership\":\"LOOMAI_MANAGED\",\"storageConnectionId\":\"connection\"}");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a","stage")).thenReturn(List.of(handle));
        assertThatThrownBy(()->resolver.snapshot(deployment(),version(),"stage")).hasMessageContaining("mode-neutral document DATA revision");
        credentials("stage");
        var version=version();var datasets=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(version.getMarketplaceDatasetConfigJson());
        var dataset=(com.fasterxml.jackson.databind.node.ObjectNode)datasets.path("datasets").get(0);
        dataset.put("storageScope","CUSTOMER_SCOPED");((com.fasterxml.jackson.databind.node.ObjectNode)dataset.path("sourceConnector")).put("storageOwnership","BOUND_CONNECTION");
        version.setMarketplaceDatasetConfigJson(datasets.toString());
        assertThat(resolver.snapshot(deployment(),version,"stage").path("safeMetadata").path("storageOwnership").asText()).isEqualTo("LOOMAI_MANAGED");
    }

    @Test
    void releaseFreezesSafeEvidenceAndRejectsStorageOrSecretRevisionDrift() throws Exception {
        var deployment = deployment();
        var version = version();
        var release = release();
        var handle = handle("storage-stage", "stage");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage")).thenReturn(List.of(handle));
        var secret = credentials("stage");
        resolver.freeze(deployment, version, release);
        assertThat(release.getDocumentBindingFingerprint()).hasSize(64);
        assertThat(release.getDocumentBindingSnapshotJson()).contains("secretRevisions", "storage-stage")
            .doesNotContain("very-private-secret", "approved/policies");
        resolver.requireUnchanged(deployment, version, release);
        secret.setUpdatedAt(Instant.parse("2026-10-14T01:01:00Z"));
        assertThatThrownBy(() -> resolver.requireUnchanged(deployment, version, release)).hasMessageContaining("changed");
        secret.setUpdatedAt(Instant.parse("2026-10-14T01:00:00Z"));
        handle.setMetadataJson("{\"connectorType\":\"S3_COMPATIBLE_OBJECT_STORAGE\",\"bindingRevision\":2}");
        assertThatThrownBy(() -> resolver.requireUnchanged(deployment, version, release)).hasMessageContaining("changed");
    }

    @Test
    void storageContinuityIgnoresOnlyTheVerifiedVersionId() {
        var handle = handle("storage-stage", "stage");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage")).thenReturn(List.of(handle));
        var secret = credentials("stage");
        var previous = release();
        previous.setDeploymentId("dep-a");
        previous.setDeploymentVersionId("ver-a");
        resolver.freeze(deployment(), version(), previous);
        var version = version();
        version.setId("ver-b");
        var current = release();
        current.setDeploymentId("dep-a");
        current.setDeploymentVersionId(version.getId());
        resolver.freeze(deployment(), version, current);
        assertThat(resolver.retainsBinding(previous, current)).isTrue();
        current.setTargetProfileId("production");
        assertThat(resolver.retainsBinding(previous, current)).isFalse();
        current.setTargetProfileId("stage");
        previous.setDeploymentVersionId("ver-other");
        assertThat(resolver.retainsBinding(previous, current)).isFalse();
        previous.setDeploymentVersionId("ver-a");
        secret.setUpdatedAt(Instant.parse("2026-10-14T01:01:00Z"));
        resolver.freeze(deployment(), version, current);
        assertThat(resolver.retainsBinding(previous, current)).isFalse();
        previous.setDocumentBindingSnapshotJson("invalid");
        assertThat(resolver.retainsBinding(previous, current)).isFalse();
    }

    @Test
    void awsRoleReleaseFreezesBrokerRevisionsWithoutStaticKeysOrSecretValues() throws Exception {
        awsRoleBinding();
        var credentials = brokerCredentials();
        var release = release();

        resolver.freeze(deployment(), version(), release);

        var snapshot = mapper.readTree(release.getDocumentBindingSnapshotJson());
        var expectedRevisions = mapper.createObjectNode();
        credentials.forEach((suffix, secret) -> expectedRevisions.put(suffix, secret.getUpdatedAt().toString()));
        assertThat(snapshot.path("secretRevisions")).isEqualTo(expectedRevisions);
        assertThat(snapshot.path("safeMetadata").path("credentialsMode").asText()).isEqualTo("AWS_ROLE_BROKER");
        assertThat(release.getDocumentBindingFingerprint()).hasSize(64).isEqualTo(resolver.fingerprint(snapshot));
        assertThat(release.getDocumentBindingSnapshotJson()).doesNotContain(
            "ACCESS_KEY", "SECRET_KEY", "SESSION_TOKEN", "private-reader-token",
            "https://console.example.test/readers/dep-a/stage", "approved/policies/");
        resolver.requireUnchanged(deployment(), version(), release);
    }

    @ParameterizedTest
    @ValueSource(strings = {"READER_URL", "READER_TOKEN"})
    void awsRoleReleaseRejectsBrokerSecretRevisionDrift(String suffix) {
        awsRoleBinding();
        var credentials = brokerCredentials();
        var release = release();
        resolver.freeze(deployment(), version(), release);
        String frozenSnapshot = release.getDocumentBindingSnapshotJson();
        String frozenFingerprint = release.getDocumentBindingFingerprint();
        var secret = credentials.get(suffix);
        Instant originalRevision = secret.getUpdatedAt();
        secret.setUpdatedAt(originalRevision.plusSeconds(60));

        assertThatThrownBy(() -> resolver.requireUnchanged(deployment(), version(), release))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("binding changed");
        assertThat(release.getDocumentBindingSnapshotJson()).isEqualTo(frozenSnapshot);
        assertThat(release.getDocumentBindingFingerprint()).isEqualTo(frozenFingerprint);
        secret.setUpdatedAt(originalRevision);
        resolver.requireUnchanged(deployment(), version(), release);
    }

    @ParameterizedTest
    @ValueSource(strings = {"READER_URL", "READER_TOKEN"})
    void missingBrokerSecretCannotBeReplacedByStaticCredentials(String suffix) {
        awsRoleBinding();
        credentials("stage");
        brokerCredentials();
        String key = DeploymentDocumentStorageBindingService.secretKey("dep-a", "stage");
        when(secrets.findById(key + "_" + suffix)).thenReturn(Optional.empty());
        var release = release();

        assertThatThrownBy(() -> resolver.freeze(deployment(), version(), release))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("credentials are incomplete");
        assertThat(release.getDocumentBindingSnapshotJson()).isNull();
        assertThat(release.getDocumentBindingFingerprint()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"READER_URL", "READER_TOKEN"})
    void blankBrokerSecretBlocksFreeze(String suffix) {
        awsRoleBinding();
        brokerCredentials().get(suffix).setSecretValue(" ");
        var release = release();

        assertThatThrownBy(() -> resolver.freeze(deployment(), version(), release))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("credentials are incomplete");
        assertThat(release.getDocumentBindingSnapshotJson()).isNull();
        assertThat(release.getDocumentBindingFingerprint()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"READER_URL", "READER_TOKEN"})
    void missingBrokerRevisionEvidenceBlocksFreeze(String suffix) {
        awsRoleBinding();
        brokerCredentials().get(suffix).setUpdatedAt(null);
        var release = release();

        assertThatThrownBy(() -> resolver.freeze(deployment(), version(), release))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("revision evidence is unavailable");
        assertThat(release.getDocumentBindingSnapshotJson()).isNull();
        assertThat(release.getDocumentBindingFingerprint()).isNull();
    }

    @Test
    void fingerprintsDoNotDependOnJsonObjectFieldOrder() throws Exception {
        assertThat(resolver.fingerprint(mapper.readTree("{\"a\":1,\"nested\":{\"b\":2,\"c\":3}}")))
            .isEqualTo(resolver.fingerprint(mapper.readTree("{\"nested\":{\"c\":3,\"b\":2},\"a\":1}")));
    }

    @Test
    void differentTargetSnapshotsHaveDistinctFingerprints() {
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage"))
            .thenReturn(List.of(handle("storage-stage", "stage")));
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "production"))
            .thenReturn(List.of(handle("storage-prod", "production")));
        credentials("stage");
        credentials("production");
        assertThat(resolver.fingerprint(resolver.snapshot(deployment(), version(), "stage")))
            .isNotEqualTo(resolver.fingerprint(resolver.snapshot(deployment(), version(), "production")));
    }

    @Test
    void oneImmutableVersionFreezesBothTargetsAndStagingDriftDoesNotChangeProduction() {
        var staging = handle("storage-stage", "stage");
        var production = handle("storage-prod", "production");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage")).thenReturn(List.of(staging));
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "production")).thenReturn(List.of(production));
        credentials("stage"); credentials("production");
        var version = version();
        var stageRelease = release();
        var prodRelease = release(); prodRelease.setTargetProfileId("production");
        resolver.freeze(deployment(), version, stageRelease);
        resolver.freeze(deployment(), version, prodRelease);
        assertThat(stageRelease.getDocumentBindingSnapshotJson()).contains("storage-stage");
        assertThat(prodRelease.getDocumentBindingSnapshotJson()).contains("storage-prod");
        assertThat(version.getMarketplaceDatasetConfigJson()).contains("slot:document-storage").doesNotContain("storage-stage", "storage-prod");
        staging.setMetadataJson("{\"connectorType\":\"S3_COMPATIBLE_OBJECT_STORAGE\",\"bindingRevision\":2}");
        assertThatThrownBy(() -> resolver.requireUnchanged(deployment(), version, stageRelease)).hasMessageContaining("changed");
        resolver.requireUnchanged(deployment(), version, prodRelease);
    }

    @Test
    void missingCredentialsOrConnectorChangeBlocksFreeze() {
        var handle = handle("storage-stage", "stage");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage")).thenReturn(List.of(handle));
        assertThatThrownBy(() -> resolver.freeze(deployment(), version(), release())).hasMessageContaining("credentials are incomplete");
        handle.setMetadataJson("{\"connectorType\":\"MOUNTED_FOLDER\"}");
        assertThatThrownBy(() -> resolver.freeze(deployment(), version(), release())).hasMessageContaining("reviewed composition");
    }

    @Test
    void missingFrozenEvidenceCannotAuthorizeDocumentOperations() {
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage"))
            .thenReturn(List.of(handle("storage-stage", "stage")));
        credentials("stage");
        assertThatThrownBy(() -> resolver.requireUnchanged(deployment(), version(), release())).hasMessageContaining("lacks frozen evidence");
    }

    private void awsRoleBinding() {
        var handle = handle("aws-storage-stage", "stage");
        handle.setMetadataJson("""
            {"connectorType":"S3_COMPATIBLE_OBJECT_STORAGE","storageOwnership":"CUSTOMER_MANAGED",
             "credentialsMode":"AWS_ROLE_BROKER","storageConnectionId":"aws-connection","bindingRevision":3}
            """);
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("dep-a", "stage"))
            .thenReturn(List.of(handle));
    }

    private Map<String, PlatformSecretEntity> brokerCredentials() {
        Map<String, PlatformSecretEntity> credentials = new LinkedHashMap<>();
        String key = DeploymentDocumentStorageBindingService.secretKey("dep-a", "stage");
        for (String suffix : List.of("ENDPOINT", "REGION", "BUCKET", "PREFIX", "READER_URL", "READER_TOKEN")) {
            var secret = new PlatformSecretEntity();
            secret.setSecretValue(switch (suffix) {
                case "ENDPOINT" -> "https://s3.eu-west-2.amazonaws.com";
                case "REGION" -> "eu-west-2";
                case "BUCKET" -> "customer-private-bucket";
                case "PREFIX" -> "approved/policies/";
                case "READER_URL" -> "https://console.example.test/readers/dep-a/stage";
                default -> "private-reader-token";
            });
            secret.setUpdatedAt(Instant.parse("2026-11-04T10:00:00Z").plusSeconds(credentials.size()));
            credentials.put(suffix, secret);
            when(secrets.findById(key + "_" + suffix)).thenReturn(Optional.of(secret));
        }
        return credentials;
    }

    private PlatformSecretEntity credentials(String target) {
        var secret = new PlatformSecretEntity();
        secret.setSecretValue("very-private-secret");
        secret.setUpdatedAt(Instant.parse("2026-10-14T01:00:00Z"));
        String key = DeploymentDocumentStorageBindingService.secretKey("dep-a", target);
        for (String suffix : List.of("ENDPOINT", "REGION", "BUCKET", "ACCESS_KEY", "SECRET_KEY")) {
            when(secrets.findById(key + "_" + suffix)).thenReturn(Optional.of(secret));
        }
        return secret;
    }

    private DeploymentProviderResourceHandleEntity handle(String id, String target) {
        var handle = new DeploymentProviderResourceHandleEntity();
        handle.setId(id); handle.setDeploymentId("dep-a"); handle.setTargetProfileId(target);
        handle.setResourceKind(DeploymentDocumentStorageBindingService.RESOURCE_KIND); handle.setStatus("CONFIGURED");
        handle.setMetadataJson("{\"connectorType\":\"S3_COMPATIBLE_OBJECT_STORAGE\",\"bindingRevision\":1}");
        return handle;
    }
    private DeploymentEntity deployment() {
        var value = new DeploymentEntity(); value.setId("dep-a"); return value;
    }
    private DeploymentVersionEntity version() {
        var value = new DeploymentVersionEntity(); value.setId("ver-a"); value.setDeploymentId("dep-a");
        value.setMarketplaceDatasetConfigJson("""
            {"datasets":[{"ingestionMode":"EXTERNAL_DOCUMENT_STORAGE","sourceConnector":{
              "bindingRef":"slot:document-storage","connectorType":"S3_COMPATIBLE_OBJECT_STORAGE"}}]}
            """);
        return value;
    }
    private DeploymentReleaseEntity release() {
        var value = new DeploymentReleaseEntity(); value.setTargetProfileId("stage"); return value;
    }
}
