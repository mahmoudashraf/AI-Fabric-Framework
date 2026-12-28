package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.audit.repository.PlatformAuditEventRepository;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;
import java.util.List;
import java.util.Objects;

import static org.springframework.http.HttpStatus.*;

/** Operator-supplied pins are independent of the current database and never accepted from an API caller. */
@Service
@ConditionalOnProperty(name="platform.recovery.production-enabled", havingValue="true")
public class ProductionRecoveryReview {
    static final String DOCUMENT_RUNTIME = "document-recovery-runtime";
    record Pin(String brain, String customer, String tenant, String source, String release, String version,
               String config, String authority, String artifact, String image, String framework, String kind) {}
    record DocumentImage(String release, String artifact, String digest, String inventory, String binding,
                         String replacement, String manifest,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         DocumentRetry retry) {
        DocumentImage(String release, String artifact, String digest, String inventory, String binding,
                      String replacement, String manifest) {
            this(release,artifact,digest,inventory,binding,replacement,manifest,null);
        }
    }
    record FleetWindow(String source, String recovered, String authority, String artifact, String image, String framework,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       DocumentFleetTransition documents) {
        FleetWindow(String source, String recovered, String authority, String artifact, String image, String framework) {
            this(source,recovered,authority,artifact,image,framework,null);
        }
    }
    record Review(String destination, String placementHash, long until, String armed, List<Pin> pins,
                  DocumentImage documentImage, FleetWindow fleet) {
        Review(String destination, String placementHash, long until, String armed, List<Pin> pins, DocumentImage image) {
            this(destination, placementHash, until, armed, pins, image, null);
        }
        Review(String destination, String placementHash, long until, String armed, List<Pin> pins) {
            this(destination, placementHash, until, armed, pins, null);
        }
    }
    public record Result(String release, String framework, String worker, String route, boolean armed) {}

    private final Review review;
    private final ObjectMapper mapper;
    private final DeploymentRepository brains;
    private final DeploymentReleaseRepository releases;
    private final DeploymentVersionRepository versions;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentAccessService access;
    private final DeploymentSourceArtifactService artifacts;
    private final DeploymentRuntimeAuthorityService authorities;
    private final CoolifyTargetProfileResolver coolify;
    private final PlatformAuditEventRepository events;
    @org.springframework.beans.factory.annotation.Autowired
    private FleetEmbeddedContinuation embedded;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public ProductionRecoveryReview(@Value("${platform.recovery.production-review}") String encoded,
            ObjectMapper mapper, DeploymentRepository brains, DeploymentReleaseRepository releases,
            DeploymentVersionRepository versions, DeploymentTargetProfileRepository targets,
            DeploymentAccessService access, DeploymentSourceArtifactService artifacts,
            DeploymentRuntimeAuthorityService authorities, CoolifyTargetProfileResolver coolify,
            PlatformAuditEventRepository events) {
        try {
            review = mapper.readValue(Base64.getDecoder().decode(encoded), Review.class);
            validate(review);
        } catch (Exception invalid) {
            throw new IllegalArgumentException("Invalid production recovery review.");
        }
        this.mapper = mapper;
        this.brains = brains;
        this.releases = releases;
        this.versions = versions;
        this.targets = targets;
        this.access = access;
        this.artifacts = artifacts;
        this.authorities = authorities;
        this.coolify = coolify;
        this.events = events;
    }

    static void validate(Review r) {
        check(r != null && r.destination().matches("[a-zA-Z0-9_-]+") && r.placementHash().matches("[a-f0-9]{64}")
            && r.until() > 0 && !r.pins().isEmpty() && r.pins().size() <= 4
            && r.pins().stream().map(Pin::brain).distinct().count() == r.pins().size()
            && r.pins().stream().map(Pin::release).distinct().count() == r.pins().size());
        for (var pin : r.pins()) {
            check(List.of(pin.brain(), pin.customer(), pin.tenant(), pin.source(), pin.version(), pin.release(),
                    pin.artifact(), pin.framework()).stream().allMatch(StringUtils::hasText)
                && !pin.source().equals(r.destination()) && pin.config().matches("[a-f0-9]{64}")
                && pin.image().matches("sha256:[a-f0-9]{64}") && pin.authority().matches("[a-f0-9]{64}")
                && List.of("runtime","documents","authoring").contains(pin.kind()));
        }
        check(r.armed() == null || r.pins().stream().anyMatch(p -> p.release().equals(r.armed())
            && !"authoring".equals(p.kind())));
        var replacement = r.documentImage();
        var fleet = r.fleet();
        if (fleet != null) {
            check(r.armed()==null && replacement==null && fleet.recovered().matches("rel-[0-9a-f]{8}")
                && fleet.authority().matches("[a-f0-9]{64}") && fleet.artifact().matches("dsa-[a-z0-9-]{1,64}")
                && fleet.image().matches("sha256:[a-f0-9]{64}") && StringUtils.hasText(fleet.framework())
                && r.pins().stream().noneMatch(p -> p.release().equals(fleet.recovered())));
            var source = r.pins().stream().filter(p -> p.release().equals(fleet.source())).findFirst()
                .orElseThrow(ProductionRecoveryReview::blocked);
            check(!source.artifact().equals(fleet.artifact()) && !source.image().equals(fleet.image())
                && !source.framework().equals(fleet.framework()));
            if (fleet.documents()==null) check("runtime".equals(source.kind()));
            else {
                check(r.pins().size()==1);
                fleet.documents().validate(source,fleet);
            }
        }
        if (replacement != null) {
            if (replacement.retry()!=null) {
                check(replacement.release().equals(r.armed()) && r.pins().size()==1);
                replacement.retry().validate(replacement);
            }
            check(StringUtils.hasText(replacement.artifact()) && StringUtils.hasText(replacement.binding())
                && replacement.replacement()!=null && replacement.replacement().matches("rel-[0-9a-f]{8}")
                && replacement.manifest()!=null && replacement.manifest().matches("[0-9a-f]{64}")
                && r.pins().stream().noneMatch(p -> p.release().equals(replacement.replacement()))
                && replacement.inventory().matches("[a-f0-9]{64}") && replacement.digest().matches("sha256:[a-f0-9]{64}")
                && r.pins().stream().anyMatch(p -> "documents".equals(p.kind())
                    && p.release().equals(replacement.release()) && !p.artifact().equals(replacement.artifact())
                    && !p.image().equals(replacement.digest())));
        }
    }

    private Pin match(String id, String release) {
        if (java.time.Instant.now().getEpochSecond() >= review.until()) return null;
        return review.pins().stream().filter(p -> p.brain().equals(id) && p.release().equals(release))
            .findFirst().orElse(null);
    }

    boolean armed(String id, String release) {
        return release != null && release.equals(review.armed()) && match(id,release) != null;
    }

    String destination() { return review.destination(); }

    boolean fleetCandidate(String brain, String recovered) {
        var w = review.fleet();
        if (w != null) return w.recovered().equals(recovered) && match(brain,w.source()) != null;
        return completedRecovery(brain) != null && embedded != null
            && embedded.installed(brain, destination(), recovered);
    }

    private Pin completedRecovery(String brain) {
        if (review.armed() != null || review.documentImage() != null || review.fleet() != null
            || java.time.Instant.now().getEpochSecond() < review.until()) return null;
        return review.pins().stream().filter(p -> p.brain().equals(brain) && !"authoring".equals(p.kind()))
            .findFirst().orElse(null);
    }

    boolean fleetCandidateForDispatch(String brain) {
        // Dispatch must take the Fleet claim path, including the immutable APPLY receipt.
        return completedRecovery(brain) != null || review.fleet()!=null && fleetCandidate(brain,review.fleet().recovered());
    }

    // Inspection must still recognize a drained predecessor after the window expires.
    // Neither applying nor dispatching a publication is authorized by this lookup.
    DocumentFleetTransition fleetDocuments(String brain, String target) {
        var w = review.fleet();
        if (w==null || w.documents()==null || !destination().equals(target)
                || !review.pins().getFirst().brain().equals(brain)) return null;
        return w.documents();
    }

    DocumentImage fleetPublication(DeploymentReleaseEntity release) {
        var docs = fleetDocuments(release.getDeploymentId(),release.getTargetProfileId());
        if (docs==null) return null;
        check(fleetCandidateForDispatch(release.getDeploymentId()));
        var prior = releases.findById(review.fleet().recovered()).orElseThrow(ProductionRecoveryReview::blocked);
        return docs.publication(mapper,prior,release,review.fleet());
    }

    void insertFleetDocumentRelease(DeploymentReleaseEntity release) {
        check(fleetPublication(release)!=null);
        entityManager.persist(release);
        entityManager.flush();
    }

    void requireFleetHandover(FleetLedger.Handover approval, DeploymentVersionEntity version, DeploymentReleaseEntity release) {
        var docs = fleetDocuments(release.getDeploymentId(),release.getTargetProfileId());
        if (docs==null) return;
        docs.requireHandover(mapper,approval,version);
        check(fleetPublication(release)!=null);
    }

    void requireFleet(DeploymentEntity brain, DeploymentTargetProfileEntity target, FleetLedger.Handover approval) {
        var item = approval.item();
        var manifest = approval.manifest();
        String installed = item.sourceRelease();
        // A verified replacement may already own the handle when its application journey fails.
        if (approval.rollback() && item.newRelease()!=null && completedRecovery(brain.getId())!=null
            && fleetCandidate(brain.getId(),item.newRelease())) installed = item.newRelease();
        requireFleet(brain,target,installed,manifest.runtimeArtifact(),manifest.runtime().index(),manifest.framework());
    }

    // The recovery receipt and the independently pinned replacement limit Fleet to
    // an existing installation. Neither a target reservation nor an offer suffices.
    void requireFleet(DeploymentEntity brain, DeploymentTargetProfileEntity target, String recovered,
                      String artifact, String image, String framework) {
        check(fleetCandidate(brain.getId(), recovered));
        requireDestination(mapper,review,target);
        var installed = completedRecovery(brain.getId());
        if (installed != null) {
            check(target.isActive() && installed.customer().equals(brain.getCustomerId())
                && installed.tenant().equals(brain.getTenantId()) && brain.getArchivedAt() == null
                && !StringUtils.hasText(brain.getDeletionStatus()));
            requireFleetArtifact(artifact,image);
            return;
        }
        var w = review.fleet();
        var p = match(brain.getId(), w.source());
        check(p!=null && target.isActive() && p.customer().equals(brain.getCustomerId())
            && p.tenant().equals(brain.getTenantId()) && brain.getArchivedAt()==null
            && !StringUtils.hasText(brain.getDeletionStatus())
            && w.artifact().equals(artifact) && w.image().equals(image) && w.framework().equals(framework));
        var source = releases.findById(p.release()).orElseThrow(ProductionRecoveryReview::blocked);
        var prior = releases.findById(recovered).orElseThrow(ProductionRecoveryReview::blocked);
        for (var r : List.of(source,prior)) {
            check(BrainRebuildService.verified(r) && r.getAppliedAt()!=null
                && p.brain().equals(r.getDeploymentId()) && p.version().equals(r.getDeploymentVersionId()));
        }
        check(p.artifact().equals(source.getSourceArtifactId()));
        if (w.documents()==null) {
            check(p.artifact().equals(prior.getSourceArtifactId()) && !StringUtils.hasText(source.getDocumentBindingFingerprint())
                && !StringUtils.hasText(prior.getDocumentBindingFingerprint()));
        } else {
            var recovery = w.documents().previous();
            requireDocumentArtifact(p,recovery);
            requireFailedAttempt(p,recovery);
        }
        check(p.source().equals(source.getTargetProfileId()) && p.authority().equals(source.getRuntimeAuthorityFingerprint())
            && review.destination().equals(prior.getTargetProfileId()) && w.authority().equals(prior.getRuntimeAuthorityFingerprint()));
        var version = versions.findById(p.version()).orElseThrow(ProductionRecoveryReview::blocked);
        check(p.brain().equals(version.getDeploymentId()) && "PUBLISHED".equals(version.getStatus())
            && p.config().equals(version.getConfigHash()) && p.framework().equals(version.getAiFabricFrameworkVersion()));
        var event = events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc("DEPLOYMENT_RELEASE",
            recovered, "SMART_BRAIN_REBUILD_REQUESTED").orElseThrow(ProductionRecoveryReview::blocked);
        try {
            var receipt = mapper.readTree(event.getDetailsJson());
            check(p.brain().equals(receipt.path("deploymentId").asText())
                && p.release().equals(receipt.path("sourceRelease").asText())
                && review.destination().equals(receipt.path("target").asText()));
            if (w.documents()!=null) w.documents().requirePredecessor(mapper,prior,receipt);
        } catch (java.io.IOException | IllegalArgumentException invalid) { throw blocked(); }
        retained(p);
        requireFleetArtifact(artifact,image);
    }

    private void requireFleetArtifact(String artifact, String image) {
        var next = artifacts.require(artifact);
        check("ai-fabric-runtime".equals(next.getServiceName()) && "RUNTIME".equals(next.getArtifactRole())
            && image.equals(next.getImageDigest()) && "production".equals(next.getPromotionChannel())
            && next.getPromotedAt()!=null);
    }

    DocumentImage documentImage(String id, String source) {
        var image = review.documentImage();
        return image != null && image.release().equals(source) && match(id,source) != null ? image : null;
    }

    DocumentImage documentRetryForDispatch(DeploymentReleaseEntity release) {
        var image = review.documentImage();
        if (image==null || image.retry()==null || !image.replacement().equals(release.getId())) return null;
        check(armed(release.getDeploymentId(),image.release()) && destination().equals(release.getTargetProfileId())
            && image.artifact().equals(release.getSourceArtifactId()));
        return image;
    }

    // The selection is sealed before Apply. A collision must fail the insert, never merge into another release.
    void insertReserved(DeploymentReleaseEntity release, DocumentImage image) {
        check(image != null && image.equals(documentImage(release.getDeploymentId(),review.armed()))
            && image.replacement().equals(release.getId()) && image.artifact().equals(release.getSourceArtifactId())
            && review.destination().equals(release.getTargetProfileId()));
        entityManager.persist(release);
        entityManager.flush();
    }

    DocumentImage requirePublication(DeploymentReleaseEntity release, DeploymentSourceArtifactEntity artifact) {
        var fleet = fleetPublication(release);
        if (fleet!=null) {
            var service = review.fleet().documents().rollbackRelease().equals(release.getId())
                ? DOCUMENT_RUNTIME : "ai-fabric-runtime";
            check(fleet.artifact().equals(artifact.getId()) && fleet.digest().equals(artifact.getImageDigest())
                && service.equals(artifact.getServiceName()));
            return fleet;
        }
        var image = documentImage(release.getDeploymentId(),review.armed());
        check(image!=null && image.replacement().equals(release.getId())
            && review.destination().equals(release.getTargetProfileId())
            && image.artifact().equals(release.getSourceArtifactId()) && image.artifact().equals(artifact.getId())
            && image.digest().equals(artifact.getImageDigest()) && DOCUMENT_RUNTIME.equals(artifact.getServiceName()));
        return image;
    }

    // Do not replace the original image approval. Both artifacts must remain verifiable.
    String recoveryArtifact(String id, DeploymentReleaseEntity source) {
        var p = match(id, source.getId());
        check(p != null && p.artifact().equals(source.getSourceArtifactId()));
        var patch = documentImage(id, source.getId());
        if (patch == null) return p.artifact();
        requireDocumentArtifact(p,patch);
        return patch.artifact();
    }

    private void requireDocumentArtifact(Pin p, DocumentImage patch) {
        var original = artifacts.require(p.artifact());
        var updated = artifacts.require(patch.artifact());
        check("documents".equals(p.kind()) && DOCUMENT_RUNTIME.equals(updated.getServiceName())
            && "production".equals(updated.getPromotionChannel()) && updated.getPromotedAt() != null
            && "RUNTIME".equals(updated.getArtifactRole()) && patch.digest().equals(updated.getImageDigest())
            && StringUtils.hasText(original.getImageRepository()) && original.getImageRepository().equals(updated.getImageRepository())
            && StringUtils.hasText(original.getCapabilityManifestHash())
            && original.getCapabilityManifestHash().equals(updated.getCapabilityManifestHash())
            && StringUtils.hasText(original.getCapabilityManifestJson())
            && original.getCapabilityManifestJson().equals(updated.getCapabilityManifestJson()));
    }

    static String placementHash(ObjectMapper mapper, DeploymentTargetProfileEntity target) {
        return DeploymentEvidenceFingerprint.hash(mapper, mapper.valueToTree(List.of(target.getId(),
            target.getCredentialRefId(), target.getProviderConfigJson(), target.getResourceDefaultsJson(),
            target.getNetworkPolicyJson())));
    }

    static void requireDestination(ObjectMapper mapper, Review r, DeploymentTargetProfileEntity target) {
        check(target != null && r.destination().equals(target.getId())
            && target.getProviderType() == DeploymentProviderType.COOLIFY
            && "production".equals(target.getEnvironmentName()) && "IMAGE_SOURCE".equals(target.getSourceStrategy())
            && !target.isPlatformServicesAllowed() && !target.isDefaultForRuntime()
            && !target.isDefaultForRestartableServices() && !CustomerHostedTargetOwnership.isCustomerHosted(target)
            && r.placementHash().equals(placementHash(mapper,target)));
    }

    void verify(DeploymentEntity brain, DeploymentReleaseEntity source, DeploymentVersionEntity version,
                DeploymentTargetProfileEntity from, DeploymentTargetProfileEntity to) {
        var actor = PlatformSecurityContext.currentPrincipal();
        if (actor == null || actor.role() != PlatformRole.PLATFORM_ADMIN) throw new ResponseStatusException(FORBIDDEN);
        var p = match(brain.getId(), source.getId());
        var image = documentImage(brain.getId(),source.getId());
        boolean retry = image!=null && image.retry()!=null;
        check(p != null && ("ACTIVE".equals(brain.getStatus()) || (retry && ("APPLY_FAILED".equals(brain.getStatus())
                || ("VERIFICATION_FAILED".equals(brain.getStatus()) && releases.findTopByDeploymentIdOrderByCreatedAtDesc(brain.getId())
                    .filter(r -> image.replacement().equals(r.getId()) && to.getId().equals(r.getTargetProfileId())
                        && "APPLIED_VERIFICATION_FAILED".equals(r.getStatus()) && "ACTIVE".equals(r.getProvisioningStatus())).isPresent()))))
            && brain.getArchivedAt() == null && p.customer().equals(brain.getCustomerId())
            && p.tenant().equals(brain.getTenantId()) && p.version().equals(brain.getActiveVersionId())
            && p.source().equals(source.getTargetProfileId()) && p.source().equals(from.getId())
            && from.getProviderType() == DeploymentProviderType.COOLIFY && (from.isActive() || retry)
            && "production".equals(from.getEnvironmentName()) && !CustomerHostedTargetOwnership.isCustomerHosted(from)
            && p.brain().equals(source.getDeploymentId()) && p.brain().equals(version.getDeploymentId())
            && p.authority().equals(source.getRuntimeAuthorityFingerprint()) && p.artifact().equals(source.getSourceArtifactId())
            && p.version().equals(source.getDeploymentVersionId()) && p.version().equals(version.getId())
            && "PUBLISHED".equals(version.getStatus()) && p.config().equals(version.getConfigHash())
            && p.framework().equals(version.getAiFabricFrameworkVersion())
            && BrainRebuildService.verified(source) && source.getAppliedAt() != null
            && ("documents".equals(p.kind()) == StringUtils.hasText(source.getDocumentBindingFingerprint()))
            && ("authoring".equals(p.kind()) == "loomai-configuration-assistant".equals(p.brain())));
        requireDestination(mapper,review,to);
        DeploymentEnvironmentPolicyGuard.requireAllowed(brain,to);
        var history = releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(p.brain(),p.source());
        check(!history.isEmpty() && p.release().equals(history.getFirst().getId()));
        retained(p);
        recoveryArtifact(brain.getId(),source);
        if (retry) requireFailedAttempt(p,image);
        if (retry && !from.isActive()) authorities.verifyRetiredRecoverySource(brain,version,source,p.authority());
        else authorities.requireReleaseUnchangedForRead(brain,version,source);
    }

    // A retired source can supply a verified snapshot, never a dispatch destination.
    private void requireFailedAttempt(Pin p, DocumentImage image) {
        var attempt = image.retry();
        var failed = releases.findById(attempt.failed()).orElseThrow(ProductionRecoveryReview::blocked);
        var event = events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc("DEPLOYMENT_RELEASE",
            failed.getId(), "SMART_BRAIN_REBUILD_REQUESTED").orElseThrow(ProductionRecoveryReview::blocked);
        try {
            attempt.requireReceipt(p,review.destination(),image,failed,mapper.readTree(event.getDetailsJson()),
                mapper.readTree(failed.getProvisioningDetailsJson()));
        } catch (java.io.IOException | IllegalArgumentException badReceipt) {
            throw blocked();
        }
    }

    // Never infer the executable version from the draft or from a caller-supplied version.
    static final class RetainedImage {
        private final String framework;
        private RetainedImage(String framework) { this.framework = framework; }
        String framework() { return framework; }
    }

    private RetainedImage retained(Pin p) {
        var artifact = artifacts.require(p.artifact());
        check(p.image().equals(artifact.getImageDigest()) && "production".equals(artifact.getPromotionChannel())
            && artifact.getPromotedAt() != null && "RUNTIME".equals(Objects.toString(artifact.getArtifactRole())));
        try {
            var manifest = mapper.readTree(artifact.getCapabilityManifestJson());
            check(p.framework().equals(manifest.path("aiFabricVersion").asText()));
            return new RetainedImage(p.framework());
        } catch (java.io.IOException | IllegalArgumentException badManifest) {
            throw blocked();
        }
    }

    RetainedImage requireApply(DeploymentEntity brain, DeploymentReleaseEntity source, DeploymentVersionEntity version,
                      DeploymentTargetProfileEntity to) {
        check(armed(brain.getId(),source.getId()) && to.isActive());
        var from = targets.findById(source.getTargetProfileId()).orElseThrow(ProductionRecoveryReview::blocked);
        verify(brain,source,version,from,to);
        requirePreflight(to);
        return retained(match(brain.getId(),source.getId()));
    }

    // Provisioning runs later, without the operator's session. Recheck the committed review receipt.
    RetainedImage requireDispatch(DeploymentEntity brain, DeploymentVersionEntity version,
                                  DeploymentReleaseEntity release, DeploymentTargetProfileEntity target) {
        requireDestination(mapper, review, target);
        var p = match(brain.getId(), review.armed());
        check(p != null && target.isActive() && target.getId().equals(release.getTargetProfileId())
            && p.customer().equals(brain.getCustomerId()) && p.tenant().equals(brain.getTenantId())
            && p.brain().equals(release.getDeploymentId()) && p.brain().equals(version.getDeploymentId())
            && p.version().equals(brain.getActiveVersionId()) && p.version().equals(version.getId())
            && p.version().equals(release.getDeploymentVersionId())
            && "PUBLISHED".equals(version.getStatus()) && p.config().equals(version.getConfigHash())
            && p.framework().equals(version.getAiFabricFrameworkVersion()) && brain.getArchivedAt() == null);
        var event = events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc("DEPLOYMENT_RELEASE",
            release.getId(), "SMART_BRAIN_REBUILD_REQUESTED").orElseThrow(ProductionRecoveryReview::blocked);
        try {
            var receipt = mapper.readTree(event.getDetailsJson());
            check(p.brain().equals(receipt.path("deploymentId").asText())
                && p.release().equals(receipt.path("sourceRelease").asText())
                && target.getId().equals(receipt.path("target").asText()));
            var patch = documentImage(p.brain(), p.release());
            if (patch != null) {
                if (patch.retry()!=null) {
                    requireFailedAttempt(p,patch);
                    check(patch.retry().failed().equals(receipt.path("retryOf").asText()));
                }
                check(patch.replacement().equals(release.getId())
                    && patch.manifest().equals(receipt.path("manifest").asText())
                    && patch.artifact().equals(receipt.path("artifact").asText())
                    && patch.digest().equals(receipt.path("image").asText())
                    && patch.inventory().equals(receipt.path("inventory").asText())
                    && patch.binding().equals(receipt.path("binding").asText())
                    && patch.binding().equals(mapper.readTree(release.getDocumentBindingSnapshotJson())
                        .path("resourceHandleId").asText()));
            }
        } catch (java.io.IOException | IllegalArgumentException badReceipt) {
            throw blocked();
        }
        var history = releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(p.brain(),p.source());
        check(!history.isEmpty() && p.release().equals(history.getFirst().getId())
            && BrainRebuildService.verified(history.getFirst())
            && p.authority().equals(history.getFirst().getRuntimeAuthorityFingerprint())
            && p.artifact().equals(history.getFirst().getSourceArtifactId())
            && p.version().equals(history.getFirst().getDeploymentVersionId()));
        check(recoveryArtifact(brain.getId(), history.getFirst()).equals(release.getSourceArtifactId()));
        return retained(p);
    }

    private void requirePreflight(DeploymentTargetProfileEntity to) {
        var preflight = coolify.preflight(to);
        check("PASSED".equals(preflight.status()) && to.getId().equals(preflight.targetProfileId()));
    }

    // Unlike Apply, inspection works on an inactive target. It creates no resources or bindings.
    @Transactional(readOnly = true)
    public Result inspect(String id, String sourceId) {
        var pin = match(id,sourceId);
        check(pin != null);
        var brain = brains.findById(id).orElseThrow(ProductionRecoveryReview::blocked);
        access.requireDeploymentOperatorAccess(brain);
        var source = releases.findById(sourceId).orElseThrow(ProductionRecoveryReview::blocked);
        var version = versions.findById(pin.version()).orElseThrow(ProductionRecoveryReview::blocked);
        var from = targets.findById(pin.source()).orElseThrow(ProductionRecoveryReview::blocked);
        var to = targets.findById(destination()).orElseThrow(ProductionRecoveryReview::blocked);
        verify(brain,source,version,from,to);
        requirePreflight(to);
        return new Result(sourceId,pin.framework(),to.getId(),pin.kind(),to.isActive() && armed(id,sourceId));
    }

    private static ResponseStatusException blocked() {
        return new ResponseStatusException(CONFLICT, "Review the approved production release, ownership and worker placement.");
    }
    private static void check(boolean ok) { if (!ok) throw blocked(); }
}
