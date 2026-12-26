package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

@Service
@RequiredArgsConstructor
class FleetInspection {
    private final DeploymentRepository deployments;
    private final DeploymentVersionRepository versions;
    private final DeploymentReleaseRepository releases;
    private final DeploymentTargetProfileService targets;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentRuntimeAuthorityService authority;
    private final DeploymentAccessService access;
    private final DeploymentSourceArtifactService artifacts;
    private final DeploymentConfigCompiler compiler;
    private final DeploymentService publisher;
    private final DeploymentReleaseVerificationService verification;
    private final CoolifyApiClient coolify;
    private final CoolifyTargetProfileResolver connections;
    private final FleetReleaseTrust trust;
    private final ObjectMapper mapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ai.fabric.platform.backend.externalintegration.ReviewedStagingTransfer stagingTransfer;

    record Snapshot(DeploymentEntity brain, DeploymentReleaseEntity current, DeploymentVersionEntity version,
                    DeploymentVersionEntity desired, String observed, String config, String image,
                    String mode, List<String> changes) {}

    boolean recoveryReserved(String id, String targetId, String release) {
        return publisher.isRecoveryDestination(targetId) && !publisher.isRecoveredCandidate(id,release);
    }

    void requireWindow(Snapshot snapshot, Manifest manifest) {
        String target = snapshot.current().getTargetProfileId();
        if (publisher.isRecoveryDestination(target))
            publisher.requireRecoveredCandidate(snapshot.brain(),targets.requireActiveProfile(target),
                snapshot.current().getId(),manifest);
    }

    void checkRelease(Manifest m) {
        trust.artifact(m, artifacts.require(m.runtimeArtifact()), compiler.frameworkVersion());
    }

    String hash(Object value) {
        return DeploymentEvidenceFingerprint.hash(mapper, mapper.valueToTree(value));
    }

    private JsonNode read(String value) {
        try { return mapper.readTree(value); }
        catch (Exception invalid) { throw denied("FLEET_INVALID_PUBLICATION"); }
    }

    private ObjectNode configuration(DeploymentVersionEntity version) {
        var manifest = read(version.getManifestJson());
        require(manifest instanceof ObjectNode && version.getDeploymentId().equals(manifest.path("deploymentId").textValue())
            && version.getId().equals(manifest.path("versionId").textValue())
            && version.getAiFabricFrameworkVersion().equals(manifest.path("aiFabricFrameworkVersion").textValue()),
            "FLEET_PUBLICATION_DRIFT");
        var config = (ObjectNode) manifest;
        normalizeComposition(mapper, config);
        config.remove(List.of("versionId", "versionLabel", "publishedAt", "aiFabricFrameworkVersion","reindexRequired"));
        return config;
    }

    // The framework version is an input to both copies of the composition digest.
    // Validate the original receipt first; compare every other field, including section hashes.
    static void normalizeComposition(ObjectMapper mapper, ObjectNode config) {
        require(config.get("compositionProvenance") instanceof ObjectNode, "FLEET_COMPOSITION_MISSING");
        var receipt = (ObjectNode) config.get("compositionProvenance");
        var version = config.path("aiFabricFrameworkVersion").textValue();
        require(version != null && version.equals(receipt.path("aiFabricFrameworkVersion").textValue()),
            "FLEET_COMPOSITION_FRAMEWORK_DRIFT");
        var evidence = receipt.deepCopy();
        evidence.remove("compositionHash");
        String digest = DeploymentEvidenceFingerprint.hash(mapper, evidence);
        require(digest.equals(receipt.path("compositionHash").textValue())
            && digest.equals(config.path("compositionHash").textValue()), "FLEET_COMPOSITION_DRIFT");
        receipt.remove(List.of("compositionHash","aiFabricFrameworkVersion"));
        config.remove("compositionHash");
    }

    static List<String> diff(ObjectNode old, ObjectNode next) {
        var names = new TreeSet<String>();
        old.fieldNames().forEachRemaining(names::add);
        next.fieldNames().forEachRemaining(names::add);
        return names.stream().filter(key -> !old.path(key).equals(next.path(key))).toList();
    }

    DeploymentEntity locked(String id) {
        var brain = deployments.findByIdForUpdate(id).orElseThrow(() -> denied("FLEET_UNKNOWN_DEPLOYMENT"));
        access.requireDeploymentAdminAccess(brain);
        require(brain.getArchivedAt() == null && (brain.getDeletionStatus() == null || brain.getDeletionStatus().isBlank())
                && Set.of("ACTIVE","DRAFT","VERSION_PUBLISHED").contains(brain.getStatus()), "FLEET_NOT_ACTIVE");
        return brain;
    }

    DeploymentReleaseEntity latest(String id, String target) {
        return releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(id,target).stream()
            .findFirst().orElseThrow(() -> denied("FLEET_RELEASE_MISSING"));
    }

    Snapshot inspect(String id, String target, String release, Manifest m, boolean compile, String reservedVersion) {
        var brain = locked(id);
        var r = latest(id,target);
        require(release.equals(r.getId()) && "APPLIED_VERIFIED".equals(r.getStatus())
            && "PASSED".equals(r.getVerificationStatus()) && r.getDeploymentVersionId().equals(brain.getActiveVersionId())
            && r.getSourceArtifactId() != null, "FLEET_RELEASE_DRIFT");
        var before = versions.findById(r.getDeploymentVersionId()).orElseThrow(() -> denied("FLEET_VERSION_MISSING"));
        var profile = targets.requireActiveProfile(target);
        require(m.environment().equals(profile.getEnvironmentName()) && profile.getProviderType()==DeploymentProviderType.COOLIFY
            && r.getProviderType()==profile.getProviderType(), "FLEET_TARGET_DRIFT");
        DeploymentEnvironmentPolicyGuard.requireAllowed(brain, profile);
        authority.requireReleaseUnchangedForRead(brain, before, r);
        var old = artifacts.require(r.getSourceArtifactId());
        require(m.service().equals(old.getServiceName()) && old.getPromotedAt()!=null
            && m.environment().equals(old.getPromotionChannel()) && "RUNTIME".equals(old.getArtifactRole())
            && old.getImageDigest()!=null && old.getImageDigest().matches("sha256:[a-f0-9]{64}")
            && before.getAiFabricFrameworkVersion().equals(read(old.getCapabilityManifestJson()).path("aiFabricVersion").asText()),
            "FLEET_ROLLBACK_ARTIFACT_MISSING");
        var mode = "loomai-configuration-assistant".equals(old.getServiceName()) ? "MANAGED_ASSISTANT"
            : ConnectorPlacement.from(read(before.getProviderConfigJson())).name();
        require(m.modes().contains(mode) && (m.framework().equals(before.getAiFabricFrameworkVersion())
            || m.predecessors().contains(before.getAiFabricFrameworkVersion())), "FLEET_INCOMPATIBLE");
        var observed = observe(profile, r, old, mode);
        boolean chatOnly = stagingTransfer != null && stagingTransfer.chatOnly(brain, profile);
        if (chatOnly) observed.put("stagingSupportChatOnly", true);
        var next = before;
        if (compile && !m.framework().equals(before.getAiFabricFrameworkVersion())) {
            next = chatOnly ? publisher.compileChatOnlyFleetVersion(brain, before, reservedVersion)
                : publisher.compileFleetVersion(brain,before,reservedVersion);
        }
        if (compile) {
            compiler.requireRuntimeArtifactCompatible(next);
            require(next == before || !next.isReindexRequired(), "FLEET_REINDEX_REVIEW_REQUIRED");
        }
        var config = configuration(next);
        var expected = configuration(before);
        if (chatOnly) {
            StagingSupportChatOnly.expected(expected, mapper);
            StagingSupportChatOnly.requireDisabled(config.path("actionsConfig"), config.path("routingConfig"),
                config.path("behaviorConfig"));
        }
        var fingerprint = hash(Arrays.asList(id,brain.getCustomerId(),brain.getTenantId(),target,r.getId(),before.getId(),
            before.getConfigHash(),old.getId(),old.getImageDigest(),old.getCapabilityManifestHash(),
            r.getRuntimeAuthorityFingerprint(), r.getAiStateStorageFingerprint(), r.getDocumentBindingFingerprint(),
            profile.getResourceDefaultsJson(),observed));
        return new Snapshot(brain,r,before,next,fingerprint,hash(config),old.getImageDigest(),mode,diff(expected,config));
    }

    private Map<String,Object> observe(DeploymentTargetProfileEntity profile, DeploymentReleaseEntity r,
                                        DeploymentSourceArtifactEntity artifact, String mode) {
        var connection = connections.requireConnection(profile);
        var config = connection.config();
        var result = new TreeMap<String,Object>();
        boolean assistant = "MANAGED_ASSISTANT".equals(mode);
        String primary = assistant ? "EXISTING_ASSISTANT_SERVICE_BINDING" : "APPLICATION";
        for (var h : handles.findByReleaseIdOrderByUpdatedAtDesc(r.getId())) {
            String kind = h.getResourceKind();
            if (!Set.of("APPLICATION","EXISTING_ASSISTANT_SERVICE_BINDING","CONNECTOR_APPLICATION",
                    "VECTORIZATION_RUNNER_APPLICATION").contains(kind)) continue;
            require(r.getDeploymentId().equals(h.getDeploymentId()) && profile.getId().equals(h.getTargetProfileId())
                && r.getProviderType()==h.getProviderType() && !result.containsKey(kind)
                && Set.of("ACTIVE","RUNNING_HEALTHY").contains(h.getStatus()), "FLEET_HANDLE_DRIFT");
            var app = coolify.getApplication(connection,h.getProviderResourceUuid())
                .orElseThrow(() -> denied("FLEET_APPLICATION_MISSING"));
            require(h.getProviderResourceUuid().equals(app.uuid()) && "running:healthy".equals(app.status())
                && config.serverUuid().equals(app.raw().at("/destination/server/uuid").asText())
                && config.destinationUuid().equals(app.raw().at("/destination/uuid").asText()), "FLEET_PLACEMENT_DRIFT");
            if (primary.equals(kind)) {
                // Older installations used a tag. The independent host proof must still attest to the digest.
                require(artifact.getImageRepository().equals(app.imageRepository())
                    && (artifact.getImageDigest().replace(':','-').equals(app.imageTag())
                    || (app.imageTag()!=null && !app.imageTag().isBlank() && app.imageTag().equals(artifact.getImageTag()))),
                    "FLEET_IMAGE_DRIFT");
            }
            result.put(kind,Arrays.asList(h.getId(),app.uuid(),app.imageRepository(),app.imageTag(),app.fqdn(),
                config.serverUuid(),config.destinationUuid()));
        }
        require(result.containsKey(primary) && result.containsKey("CONNECTOR_APPLICATION")=="SEPARATE".equals(mode)
            && result.containsKey("APPLICATION")!=assistant && result.containsKey("EXISTING_ASSISTANT_SERVICE_BINDING")==assistant,
            "FLEET_TOPOLOGY_DRIFT");
        return result;
    }

    boolean verified(Snapshot s) {
        return "PASSED".equals(verification.verify(s.brain(),s.version(),s.current(),"POST_APPLY").getStatus());
    }
}
