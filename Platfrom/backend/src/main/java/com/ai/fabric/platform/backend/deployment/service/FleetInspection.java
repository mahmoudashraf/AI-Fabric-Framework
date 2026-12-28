package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.AiStateStorageMode;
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
    private final CoolifyDeploymentProvider provider;
    private final CoolifyTargetProfileResolver connections;
    private final FleetReleaseTrust trust;
    private final ObjectMapper mapper;
    private final BrainRecoveryDocuments documents;
    private final DeploymentVerificationRunRepository verificationRuns;

    record Snapshot(DeploymentEntity brain, DeploymentReleaseEntity current, DeploymentVersionEntity version,
                    DeploymentVersionEntity desired, String observed, String config, String image,
                    String mode, List<String> changes) {}

    boolean recoveryReserved(String id, String targetId, String release) {
        return publisher.isRecoveryDestination(targetId) && !publisher.isRecoveredCandidate(id,release);
    }

    boolean needsDocumentProof(String id, String targetId) {
        return publisher.fleetDocuments(id,targetId)!=null;
    }

    private BrainRecoveryDocuments.Library approved(DeploymentEntity brain,DocumentFleetTransition review) {
        var source = releases.findById(review.previous().replacement()).orElseThrow(() -> denied("FLEET_RELEASE_MISSING"));
        var version = versions.findById(source.getDeploymentVersionId()).orElseThrow(() -> denied("FLEET_VERSION_MISSING"));
        require(BrainRebuildService.verified(source) && brain.getId().equals(source.getDeploymentId())
            && brain.getId().equals(version.getDeploymentId()),"FLEET_SOURCE_DRIFT");
        var library = documents.approved(brain,version,source);
        review.requireSelections(mapper,library);
        return library;
    }

    boolean missingIndexOnly(DeploymentReleaseEntity release) {
        return release.getVerificationRunId()!=null && verificationRuns.findById(release.getVerificationRunId())
            .filter(v -> BrainRebuildService.missingIndexOnly(release,v,mapper)).isPresent();
    }

    boolean canRecheck(DeploymentReleaseEntity release) {
        if (release.getVerificationRunId()==null || release.getProviderResourceHandleId()!=null
                || !handles.findByReleaseIdOrderByUpdatedAtDesc(release.getId()).isEmpty()) return false;
        var run=verificationRuns.findById(release.getVerificationRunId()).orElse(null);
        if (run==null) return false;
        try {
            var details=read(mapper,release.getProvisioningDetailsJson());
            if (!details.isObject() || details.has("mountRecheck") || details.has("postProvisionResume")) return false;
            if ("FAILED".equals(release.getStatus())) {
                RecoveryIndexProbe.requireMountFailure(release,run,details);
                return true;
            }
            RecoveryIndexProbe.requireBlocked(release,run,read(mapper,run.getChecksJson()));
            return !details.has("indexRecheck");
        } catch (IllegalStateException otherFailure) {
            return false;
        }
    }

    void recheck(FleetLedger.Handover approval,DeploymentReleaseEntity release,String key) {
        var item=approval.item();
        var review=publisher.fleetDocuments(item.deploymentId(),item.targetId());
        require(!approval.rollback() && review!=null && review.forwardRelease().equals(release.getId())
            && item.newRelease().equals(release.getId()) && item.deploymentId().equals(release.getDeploymentId())
            && item.targetId().equals(release.getTargetProfileId()) && canRecheck(release),"FLEET_RECHECK_NOT_REQUESTED");
        var brain=deployments.findById(item.deploymentId()).orElseThrow(() -> denied("FLEET_UNKNOWN_DEPLOYMENT"));
        access.requireDeploymentAdminAccess(brain);
        var version=versions.findById(item.desiredVersion()).orElseThrow(() -> denied("FLEET_VERSION_MISSING"));
        boolean remount="FAILED".equals(release.getStatus());
        require(item.sourceVersion().equals(brain.getActiveVersionId()) && (remount?"APPLY_FAILED":"ACTIVE").equals(brain.getStatus())
            && version.getId().equals(release.getDeploymentVersionId()) && "PUBLISHED".equals(version.getStatus())
            && brain.getId().equals(version.getDeploymentId()),"FLEET_VERSION_DRIFT");
        var profile=targets.requireActiveProfile(item.targetId());
        DeploymentEnvironmentPolicyGuard.requireAllowed(brain,profile);
        publisher.requireRecoveredCandidate(brain,profile,item.sourceRelease(),approval.manifest());
        publisher.requireDocumentHandover(approval,version,release);
        documents.checkBinding(brain,version,item.targetId(),approved(brain,review));
        if (remount) {
            var app=review.previous().retry().application();
            var connection=connections.requireConnection(profile);
            var mounts=coolify.listApplicationStorages(connection,app);
            require(!mounts.isEmpty(),"FLEET_MOUNT_REQUIRED");
            RecoveryPublication.awaitMount(app,review.brainManifest(),() -> mounts);
        }
        publisher.recheckFleetIndex(brain,version,profile,release,key,approval);
    }

    String reindex(FleetLedger.Handover approval,DeploymentReleaseEntity release) {
        var item=approval.item();
        var review=publisher.fleetDocuments(item.deploymentId(),item.targetId());
        require(review!=null && (approval.rollback() ? review.rollbackRelease() : review.forwardRelease()).equals(release.getId())
            && item.deploymentId().equals(release.getDeploymentId()) && item.targetId().equals(release.getTargetProfileId())
            && (BrainRebuildService.verified(release) || missingIndexOnly(release)), "FLEET_DOCUMENT_RELEASE_NOT_READY");
        var brain=deployments.findById(item.deploymentId()).orElseThrow(() -> denied("FLEET_UNKNOWN_DEPLOYMENT"));
        access.requireDeploymentAdminAccess(brain);
        var version=versions.findById(release.getDeploymentVersionId()).orElseThrow(() -> denied("FLEET_VERSION_MISSING"));
        require(version.getId().equals(brain.getActiveVersionId()) && "PUBLISHED".equals(version.getStatus())
            && (BrainRebuildService.verified(release) ? "ACTIVE" : "VERIFICATION_FAILED").equals(brain.getStatus()),
            "FLEET_VERSION_DRIFT");
        var profile=targets.requireActiveProfile(item.targetId());
        DeploymentEnvironmentPolicyGuard.requireAllowed(brain,profile);
        publisher.requireRecoveredCandidate(brain,profile,item.sourceRelease(),approval.manifest());
        publisher.requireDocumentHandover(approval,version,release);
        authority.requireReleaseUnchangedForRead(brain,version,release);
        var library=approved(brain,review);
        documents.checkBinding(brain,version,item.targetId(),library);
        var key=hash(List.of(item.id(),release.getId(),item.desiredConfig()));
        int active=documents.advanceIndex(release,library,key);
        if (active<review.count()) return "REINDEX_"+active+"_OF_"+review.count();
        documents.requireIndexed(item.deploymentId(),release,library);
        var result=publisher.rerunVerification(item.deploymentId(),release.getId());
        require(release.getId().equals(result.releaseId()) && "PASSED".equals(result.status()),
            "FLEET_DOCUMENT_VERIFY_FAILED");
        return "DOCUMENTS_INDEXED";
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

    private static JsonNode read(ObjectMapper mapper,String value) {
        try { return mapper.readTree(value); }
        catch (Exception invalid) { throw denied("FLEET_INVALID_PUBLICATION"); }
    }

    static ObjectNode configuration(ObjectMapper mapper,DeploymentVersionEntity version) {
        var manifest = read(mapper,version.getManifestJson());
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
        return inspect(id,target,release,m,compile,reservedVersion,Writer.LIVE);
    }

    Snapshot placement(FleetLedger.Item item,Manifest manifest) {
        return inspect(item.deploymentId(),item.targetId(),item.sourceRelease(),manifest,false,null,Writer.PLACEMENT);
    }

    private enum Writer { LIVE, PLACEMENT, STOPPED }

    Snapshot stopped(FleetLedger.Item item,Manifest manifest) {
        var source = inspect(item.deploymentId(),item.targetId(),item.sourceRelease(),manifest,true,
            item.desiredVersion(),Writer.STOPPED);
        forceOwner(source);
        return source;
    }

    Runnable forceStop(Snapshot source) {
        var connection = forceOwner(source);
        var app = read(mapper,source.current().getProvisioningDetailsJson()).path("runtimeApplicationUuid").asText();
        // Stop only the owned application, never its volume, database, or any other app.
        return () -> coolify.stop(connection,app,false);
    }

    // Coolify records the explicit selection when present, otherwise the provider default.
    static boolean managedWriter(JsonNode config, JsonNode details) {
        var selected = DeploymentAiStateStorageSelection.selected(config);
        var mode = details.path("runtimeDatabaseMode").asText("");
        return selected == null ? "COOLIFY_POSTGRES".equals(mode)
            : selected == AiStateStorageMode.MANAGED_POSTGRES && selected.name().equals(mode);
    }

    private CoolifyConnection forceOwner(Snapshot source) {
        var release = source.current();
        var details = read(mapper,release.getProvisioningDetailsJson());
        require(managedWriter(read(mapper,source.version().getProviderConfigJson()),details)
            && !details.path("runtimeDatabaseUuid").asText("").isBlank()
            && !details.path("runtimeApplicationUuid").asText("").isBlank(),"FLEET_MANAGED_DATABASE_REQUIRED");
        var connection = connections.requireConnection(targets.requireActiveProfile(release.getTargetProfileId()));
        var expected = new HashMap<>(Map.of("APPLICATION",details.path("runtimeApplicationUuid").asText(),
            "RUNTIME_POSTGRES_DATABASE",details.path("runtimeDatabaseUuid").asText()));
        for (var h : handles.findByReleaseIdOrderByUpdatedAtDesc(release.getId())) {
            if (!Set.of("APPLICATION","RUNTIME_POSTGRES_DATABASE").contains(h.getResourceKind())) continue;
            require(release.getDeploymentId().equals(h.getDeploymentId())
                && release.getTargetProfileId().equals(h.getTargetProfileId())
                && release.getProviderType()==h.getProviderType()
                && Objects.equals(h.getProviderResourceUuid(),expected.remove(h.getResourceKind()))
                && h.getProviderResourceUuid()!=null,"FLEET_HANDLE_DRIFT");
            provider.requirePlacementOwner(connection,h);
        }
        require(expected.isEmpty(),"FLEET_HANDLE_DRIFT");
        return connection;
    }

    private Snapshot inspect(String id, String target, String release, Manifest m, boolean compile, String reservedVersion,
                             Writer writer) {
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
        var documents = publisher.fleetDocuments(id,target);
        if (documents!=null) {
            var library = approved(brain,documents);
            if (!documents.previous().replacement().equals(release)) {
                this.documents.requireUnmodified(id,r);
                this.documents.requireIndexed(id,r,library);
            }
        }
        boolean recovered = documents!=null && documents.retained(r,old,m);
        require((m.service().equals(old.getServiceName()) || recovered) && old.getPromotedAt()!=null
            && m.environment().equals(old.getPromotionChannel()) && "RUNTIME".equals(old.getArtifactRole())
            && old.getImageDigest()!=null && old.getImageDigest().matches("sha256:[a-f0-9]{64}")
            && before.getAiFabricFrameworkVersion().equals(read(mapper,old.getCapabilityManifestJson()).path("aiFabricVersion").asText()),
            "FLEET_ROLLBACK_ARTIFACT_MISSING");
        var mode = "loomai-configuration-assistant".equals(old.getServiceName()) ? "MANAGED_ASSISTANT"
            : FleetPlacement.effective(r,read(mapper,before.getProviderConfigJson()),mapper).name();
        require(m.modes().contains(mode) && (m.framework().equals(before.getAiFabricFrameworkVersion())
            || m.predecessors().contains(before.getAiFabricFrameworkVersion())), "FLEET_INCOMPATIBLE");
        var observed = observe(profile,r,old,mode,writer);
        var next = compile && !m.framework().equals(before.getAiFabricFrameworkVersion())
            ? publisher.compileFleetVersion(brain,before,reservedVersion) : before;
        if (compile) {
            compiler.requireRuntimeArtifactCompatible(next);
            require(next == before || !next.isReindexRequired(), "FLEET_REINDEX_REVIEW_REQUIRED");
        }
        var config = configuration(mapper,next);
        var approvedConfig = documents==null ? hash(config) : documents.configHash(mapper,config);
        var fingerprint = hash(Arrays.asList(id,brain.getCustomerId(),brain.getTenantId(),target,r.getId(),before.getId(),
            before.getConfigHash(),old.getId(),old.getImageDigest(),old.getCapabilityManifestHash(),
            r.getRuntimeAuthorityFingerprint(), r.getAiStateStorageFingerprint(), r.getDocumentBindingFingerprint(),
            profile.getResourceDefaultsJson(),observed));
        return new Snapshot(brain,r,before,next,fingerprint,approvedConfig,old.getImageDigest(),mode,
            diff(configuration(mapper,before),config));
    }

    private Map<String,Object> observe(DeploymentTargetProfileEntity profile, DeploymentReleaseEntity r,
                                        DeploymentSourceArtifactEntity artifact, String mode, Writer writer) {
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
            boolean accepted = writer==Writer.STOPPED && primary.equals(kind)
                ? provider.applicationStopped(app)
                : "running:healthy".equals(app.status())
                    || (writer==Writer.PLACEMENT && Set.of("APPLICATION","CONNECTOR_APPLICATION").contains(kind));
            require(h.getProviderResourceUuid().equals(app.uuid()) && accepted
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
