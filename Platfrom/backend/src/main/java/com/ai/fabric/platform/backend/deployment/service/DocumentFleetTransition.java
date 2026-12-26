package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview.DocumentImage;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview.FleetWindow;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview.Pin;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

/**
 * One reviewed transition from a recovered document runtime. The forward
 * selection belongs to the Brain. Only the legacy reader on rollback needs
 * a new release-specific seal. Release IDs identify operations, not file grants.
 */
record DocumentFleetTransition(DocumentImage previous, int count, String selections, String brainManifest,
                               String forwardRelease, String rollbackRelease, String rollbackManifest) {
    void validate(Pin pin, FleetWindow window) {
        require("documents".equals(pin.kind()) && previous != null && previous.retry() != null
            && pin.release().equals(previous.release()) && window.recovered().equals(previous.replacement())
            && previous.artifact().matches("dsa-[a-z0-9-]{1,64}") && previous.binding()!=null && !previous.binding().isBlank()
            && previous.digest().matches("sha256:[a-f0-9]{64}") && previous.inventory().matches("[a-f0-9]{64}")
            && !previous.artifact().equals(pin.artifact()) && !previous.artifact().equals(window.artifact())
            && !previous.digest().equals(pin.image()) && !previous.digest().equals(window.image()) && count>0
            && selections!=null && selections.matches("[0-9a-f]{64}"));
        previous.retry().validate(previous);
        var seals = List.of(previous.retry().manifest(),previous.manifest(),brainManifest,rollbackManifest);
        var releases = List.of(pin.release(),previous.retry().failed(),window.recovered(),forwardRelease,rollbackRelease);
        require(seals.stream().distinct().count()==seals.size() && seals.stream().allMatch(s -> s.matches("[0-9a-f]{64}"))
            && releases.stream().distinct().count()==releases.size() && releases.stream().allMatch(s -> s.matches("rel-[0-9a-f]{8}")));
    }

    boolean retained(DeploymentReleaseEntity release, DeploymentSourceArtifactEntity artifact,
                     FleetReleaseTrust.Manifest candidate) {
        return "ai-fabric-runtime".equals(candidate.service()) && "production".equals(candidate.environment())
            && ProductionRecoveryReview.DOCUMENT_RUNTIME.equals(artifact.getServiceName())
            && (previous.replacement().equals(release.getId()) || rollbackRelease.equals(release.getId()))
            && previous.artifact().equals(release.getSourceArtifactId()) && previous.artifact().equals(artifact.getId())
            && previous.digest().equals(artifact.getImageDigest())
            && previous.retry().storage().equals(release.getDocumentBindingFingerprint());
    }

    List<String> resourceOwners(String releaseId) {
        // A failed forward apply may have updated only some provider handles.
        if (rollbackRelease.equals(releaseId)) return List.of(previous.replacement(),forwardRelease);
        require(forwardRelease.equals(releaseId));
        return List.of(previous.replacement());
    }

    String configHash(ObjectMapper mapper, ObjectNode normalized) {
        return DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(List.of(normalized,this)));
    }

    void requireSelections(ObjectMapper mapper, BrainRecoveryDocuments.Library library) {
        var documents = library.documents();
        require(documents.size()==count && documents.stream().map(BrainRecoveryDocuments.Document::id).distinct().count()==count);
        var rows = documents.stream().sorted(java.util.Comparator.comparing(BrainRecoveryDocuments.Document::id))
            .map(d -> List.of(d.id(),d.dataset(),d.publicApproved(),d.fingerprint())).toList();
        require(selections.equals(DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(rows))));
    }

    void requireHandover(ObjectMapper mapper, FleetLedger.Handover approval, DeploymentVersionEntity version) {
        var item = approval.item();
        require(previous.replacement().equals(item.sourceRelease()) && previous.artifact().equals(item.sourceArtifact())
            && item.deploymentId().equals(version.getDeploymentId())
            && version.getId().equals(approval.rollback() ? item.sourceVersion() : item.desiredVersion())
            && previous.digest().equals(item.sourceImage()) && "SEPARATE".equals(item.mode())
            && (!approval.rollback() || forwardRelease.equals(item.newRelease()))
            && item.desiredConfig().equals(configHash(mapper,FleetInspection.configuration(mapper,version))));
    }

    void requirePredecessor(ObjectMapper mapper, DeploymentReleaseEntity prior, JsonNode receipt) {
        require(previous.replacement().equals(prior.getId()) && previous.artifact().equals(prior.getSourceArtifactId())
            && previous.retry().storage().equals(prior.getDocumentBindingFingerprint())
            && previous.retry().failed().equals(receipt.path("retryOf").textValue())
            && receipt.path("approvedCount").isInt() && receipt.path("approvedCount").intValue()==count
            && previous.manifest().equals(receipt.path("manifest").textValue())
            && previous.binding().equals(receipt.path("binding").textValue())
            && previous.inventory().equals(receipt.path("inventory").textValue())
            && previous.artifact().equals(receipt.path("artifact").textValue())
            && previous.digest().equals(receipt.path("image").textValue()));
        binding(mapper,prior);
    }

    DocumentImage publication(ObjectMapper mapper, DeploymentReleaseEntity prior, DeploymentReleaseEntity release,
                              FleetWindow window) {
        boolean rollback = rollbackRelease.equals(release.getId());
        String artifact = rollback ? previous.artifact() : window.artifact();
        require(previous.replacement().equals(prior.getId()) && (rollback || forwardRelease.equals(release.getId()))
            && previous.retry().storage().equals(prior.getDocumentBindingFingerprint())
            && prior.getDeploymentId().equals(release.getDeploymentId())
            && prior.getTargetProfileId().equals(release.getTargetProfileId())
            && (prior.getDeploymentVersionId().equals(release.getDeploymentVersionId())==rollback)
            && artifact.equals(release.getSourceArtifactId()) && binding(mapper,prior).equals(binding(mapper,release)));
        return new DocumentImage(prior.getId(),artifact,rollback ? previous.digest() : window.image(),
            previous.inventory(),previous.binding(),release.getId(),rollback ? rollbackManifest : brainManifest,
            previous.retry());
    }

    // Authenticate both complete snapshots before comparing across compiled versions.
    private ObjectNode binding(ObjectMapper mapper, DeploymentReleaseEntity release) {
        try {
            var snapshot = mapper.readTree(release.getDocumentBindingSnapshotJson());
            require(release.getProviderType()==DeploymentProviderType.COOLIFY && snapshot instanceof ObjectNode
                && DeploymentEvidenceFingerprint.hash(mapper,snapshot).equals(release.getDocumentBindingFingerprint())
                && "DOCUMENT_STORAGE_BINDING_V1".equals(snapshot.path("schema").textValue())
                && release.getDeploymentId().equals(snapshot.path("deploymentId").textValue())
                && release.getDeploymentVersionId().equals(snapshot.path("versionId").textValue())
                && release.getTargetProfileId().equals(snapshot.path("targetProfileId").textValue())
                && previous.binding().equals(snapshot.path("resourceHandleId").textValue())
                && snapshot.path("safeMetadata").isObject() && !snapshot.path("safeMetadata").isEmpty()
                && snapshot.path("secretRevisions").isObject() && !snapshot.path("secretRevisions").isEmpty());
            return ((ObjectNode)snapshot).without("versionId");
        } catch (IOException | IllegalArgumentException invalid) {
            throw blocked();
        }
    }

    private static void require(boolean ok) { if (!ok) throw blocked(); }
    private static ResponseStatusException blocked() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
            "Recheck the recovered document receipt, reader, approved selection and rollback image.");
    }
}
