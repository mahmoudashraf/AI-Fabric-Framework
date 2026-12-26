package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.repository.PlatformAuditEventRepository;
import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.springframework.http.HttpStatus.CONFLICT;

/** A reviewed replacement on a separate target, never adoption of existing Coolify resources. */
@Service
@RequiredArgsConstructor
public class BrainRebuildService {
    private static final String REQUESTED = "SMART_BRAIN_REBUILD_REQUESTED";
    private final DeploymentRepository brains;
    private final DeploymentReleaseRepository releases;
    private final DeploymentVersionRepository versions;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentAccessService access;
    private final CustomerDocumentStorageService storage;
    private final DeploymentSourceArtifactService artifacts;
    private final CustomerEnvironmentQuotaService slots;
    private final DeploymentService deployments;
    private final BrainRecoveryDocuments documents;
    private final PlatformAuditService audit;
    private final PlatformAuditEventRepository events;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final String reviewNonce = java.util.UUID.randomUUID().toString();

    // Set only after the operator has fenced old writers and reviewed this exact new destination.
    @Value("${platform.recovery.staging-placement:}")
    private String placement;

    // Only after reconciling the provider inventory outside Console. Never inferred from a failed status.
    @Value("${platform.recovery.unplaced-release:}")
    private String unplacedRelease;

    @Autowired(required = false)
    private ProductionRecoveryReview production;

    @Autowired(required = false)
    private ReviewedRecoveryReader reviewedReader;

    @Autowired
    private DeploymentVerificationRunRepository verificationRuns;

    public ProductionRecoveryReview.Result inspectProduction(String id, String sourceId) {
        if (production == null) throw new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        return production.inspect(id, sourceId);
    }

    private boolean productionPlacement(String id, String sourceId) {
        return production != null && production.armed(id,sourceId)
            && !StringUtils.hasText(unplacedRelease) && !StringUtils.hasText(placement);
    }

    public record Preview(String mode, String deploymentId, String targetProfileId, String releaseId,
                          String version, String environment, List<String> documents, String operationId,
                          String destination, long expires, String reviewId, Job existing) {}
    public record Confirmation(String operationId, long expires, String reviewId) {}
    public record Job(String operationId, String releaseId, String phase, int indexed) {}
    private record Context(DeploymentEntity brain, DeploymentReleaseEntity source, DeploymentVersionEntity version,
                           DeploymentTargetProfileEntity to, BrainRecoveryDocuments.Library library, String key,
                           ProductionRecoveryReview.DocumentImage patch) {}

    public boolean available(String id, String sourceId) {
        if (!matches(id,sourceId)) return false;
        authorize(id,sourceId);
        return true;
    }

    private boolean matches(String id, String sourceId) {
        if (productionPlacement(id,sourceId)) return true;
        return StringUtils.hasText(placement) && placement.matches("[A-Za-z0-9_-]+:[A-Za-z0-9_-]+:[A-Za-z0-9_-]+")
            && placement.startsWith(id + ":" + sourceId + ":")
            && sourceId.matches("[A-Za-z0-9_-]+") && id.matches("[A-Za-z0-9_-]+");
    }

    public Preview preview(String id, String sourceId) {
        var ctx = context(id, sourceId);
        var current = current(ctx);
        if (current == null) {
            clean(ctx);
            var quota = slots.summary(ctx.brain().getCustomerId());
            check(quota.available() == null || quota.available() > 0 || (retry(ctx)!=null
                && quota.environments().stream().anyMatch(e -> id.equals(e.deploymentId()) && ctx.to().getId().equals(e.targetProfileId()))),
                "No environment slot is available for recovery.");
        }
        long expires = Instant.now().getEpochSecond()+300;
        return new Preview("replacement",id,ctx.source().getTargetProfileId(),sourceId,ctx.version().getVersionLabel(),
            ctx.to().getEnvironmentName(),ctx.library().documents().stream().map(BrainRecoveryDocuments.Document::name).toList(),
            ctx.key(),ctx.to().getName(),expires,reviewId(ctx.key(),expires),
            current == null ? null : status(ctx,current));
    }

    // A restart invalidates outstanding reviews, never the durable release/selection receipts.
    private String reviewId(String key, long expires) {
        return DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(List.of(
            reviewNonce,PlatformSecurityContext.actorIdOrSystem(),key,expires)));
    }

    public Job start(String id, String sourceId, Confirmation review) {
        // Commit a fresh reader before queueing Apply. A failed Apply can safely reuse this exact binding.
        var existing = transactions.execute(tx -> {
            var ctx = locked(id,sourceId,review);
            var current = current(ctx);
            if (current != null) return status(ctx,current);
            clean(ctx);
            slots.requireAvailable(ctx.brain(),ctx.to().getId());
            if (!ctx.library().documents().isEmpty() && empty(ctx)) {
                check(ctx.patch()==null, "The approved object-only reader must already be connected.");
                documents.bind(id,ctx.to().getId(),ctx.library(),ctx.key());
            }
            return null;
        });
        if (existing != null) return existing;
        return transactions.execute(tx -> {
            var ctx = locked(id,sourceId,review);
            var current = current(ctx);
            if (current != null) return status(ctx,current);
            clean(ctx);
            if (!ctx.library().documents().isEmpty()) {
                documents.checkBinding(ctx.brain(),ctx.version(),ctx.to().getId(),ctx.library());
            }
            var release = "production".equals(ctx.to().getEnvironmentName())
                ? deployments.applyReviewedRecovery(ctx.brain(),ctx.version(),ctx.source(),ctx.to(),ctx.key())
                : deployments.applyVersion(id,ctx.version().getId(),null,ctx.to().getId(),
                    ctx.source().getSourceArtifactId(),ctx.key());
            var details = new java.util.LinkedHashMap<String,Object>(Map.of("deploymentId",id,
                "sourceRelease",sourceId,"target",ctx.to().getId(),"operationId",ctx.key(),
                "approvedCount",ctx.library().documents().size()));
            if (ctx.patch()!=null) {
                check(ctx.patch().replacement().equals(release.id()), "The release does not own this document selection.");
                details.put("manifest",ctx.patch().manifest());
                details.put("artifact",ctx.patch().artifact());
                details.put("image",ctx.patch().digest());
                details.put("inventory",ctx.patch().inventory());
                details.put("binding",ctx.patch().binding());
                if (retry(ctx)!=null) details.put("retryOf", retry(ctx).failed());
            }
            audit.record(REQUESTED,"DEPLOYMENT_RELEASE",release.id(),details);
            return new Job(ctx.key(),release.id(),"queued",0);
        });
    }

    public Job recheckIndex(String id, String sourceId, Confirmation confirmation) {
        return transactions.execute(tx -> {
            var ctx = locked(id,sourceId,confirmation);
            check(retry(ctx)!=null && productionPlacement(id,sourceId), "No reviewed private index.");
            var current = current(ctx);
            check(current != null && "PRE_APPLY_BLOCKED".equals(current.getStatus()), "No blocked index preflight.");
            clean(ctx);
            deployments.recheckRecoveryIndex(ctx.brain(),ctx.version(),ctx.source(),ctx.to(),ctx.key(),current.getId());
            return new Job(ctx.key(),current.getId(),"queued",0);
        });
    }

    /** Resolve an already verified, indexed replacement for private Support preparation.
     * The active consumer stays on its original assignment until normal rebind validation. */
    public String verifiedSupportReplacement(String id, String customer, String tenant, String sourceId,
                                             String origin, String destination) {
        check(productionPlacement(id,sourceId),"No active recovery review.");
        var ctx=context(id,sourceId);
        check(retry(ctx)!=null && customer.equals(ctx.brain().getCustomerId()) && tenant.equals(ctx.brain().getTenantId())
            && origin.equals(ctx.source().getTargetProfileId()) && destination.equals(ctx.to().getId())
            && targets.findById(origin).filter(t -> !t.isActive()).isPresent(),"Recovery targets changed.");
        var replacement=current(ctx);
        check(replacement!=null && verified(replacement),"Verify the replacement first.");
        documents.requireUnmodified(id,replacement);
        documents.requireIndexed(id,replacement,ctx.library());
        return replacement.getId();
    }

    // This is an explicit POST. Re-entry reconciles the existing per-document command IDs.
    public Job advance(String id, String sourceId, String operationId) {
        var ctx = context(id,sourceId);
        check(ctx.key().equals(operationId),"Recovery settings changed. Review the release again.");
        var current = current(ctx);
        check(current != null,"No matching rebuild.");
        var job = status(ctx,current);
        if (!"indexing".equals(job.phase())) return job;
        documents.requireUnmodified(id,current);
        documents.checkBinding(ctx.brain(),ctx.version(),ctx.to().getId(),ctx.library());
        int count = documents.restore(id,current,ctx.library(),ctx.key());
        if (count==ctx.library().documents().size() && !verified(current)) {
            documents.requireIndexed(id,current,ctx.library());
            var result=deployments.rerunVerification(id,current.getId());
            check(current.getId().equals(result.releaseId()) && "PASSED".equals(result.status()),
                "Documents were restored. Review the release verification result.");
        }
        return new Job(operationId,current.getId(),count == ctx.library().documents().size() ? "indexed" : "indexing",count);
    }

    private Context locked(String id, String sourceId, Confirmation review) {
        authorize(id, sourceId);
        brains.findByIdForUpdate(id).orElseThrow();
        var ctx = context(id,sourceId);
        long now = Instant.now().getEpochSecond();
        check(review != null && review.expires() > now && review.expires() <= now+300
            && ctx.key().equals(review.operationId()) && reviewId(ctx.key(),review.expires()).equals(review.reviewId()),
            "Recovery review expired or changed. Check it again.");
        return ctx;
    }

    private DeploymentEntity authorize(String id, String sourceId) {
        check(matches(id,sourceId),"This release has no reviewed recovery destination.");
        var brain = storage.requireDeployment(id);
        access.requireDeploymentOperatorAccess(brain);
        check((productionPlacement(id,sourceId) || "staging".equals(brain.getEnvironmentName()))
            && StringUtils.hasText(brain.getCustomerId())
            && StringUtils.hasText(brain.getTenantId()),
            "Review ownership before recovery.");
        return brain;
    }

    private Context context(String id, String sourceId) {
        var brain = authorize(id,sourceId);
        var source = releases.findById(sourceId).filter(r -> id.equals(r.getDeploymentId())).orElseThrow(BrainRebuildService::blocked);
        var from = targets.findById(source.getTargetProfileId()).orElseThrow(BrainRebuildService::blocked);
        boolean reviewedProduction = productionPlacement(id,sourceId);
        if (!reviewedProduction && !StringUtils.hasText(placement)) throw blocked();
        var to = targets.findById(reviewedProduction ? production.destination() : placement.split(":")[2])
            .orElseThrow(BrainRebuildService::blocked);
        if (!reviewedProduction) requirePlacement(from,to);
        var history = releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(id,from.getId());
        check(!history.isEmpty() && sourceId.equals(history.getFirst().getId()) && verified(source)
            && StringUtils.hasText(source.getSourceArtifactId()),"Review the most recent applied release.");
        var version = versions.findById(source.getDeploymentVersionId()).filter(v -> id.equals(v.getDeploymentId())
            && "PUBLISHED".equals(v.getStatus())).orElseThrow(BrainRebuildService::blocked);
        if (reviewedProduction) {
            check(to.isActive(), "Recovery destination is inactive.");
            production.verify(brain,source,version,from,to);
        }
        var image = artifacts.require(source.getSourceArtifactId()).getImageDigest();
        check(image != null && image.matches("sha256:[a-f0-9]{64}"),"A retained runtime image is required.");
        var patch = reviewedProduction ? production.documentImage(id,sourceId) : null;
        BrainRecoveryDocuments.Library library;
        if (patch != null) {
            check(reviewedReader!=null, "Missing approved object-only reader.");
            documents.requireMissingSelection(id,source);
            library = reviewedReader.verifiedLibrary(brain,version,source,to.getId(),patch);
            documents.checkBinding(brain,version,to.getId(),library);
        } else {
            library = documents.approved(brain,version,source);
        }
        check(StringUtils.hasText(version.getConfigHash()) && to.getUpdatedAt()!=null, "Missing release evidence.");
        String key = DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(List.of(
            id,brain.getCustomerId(),brain.getTenantId(),from.getId(),sourceId,source.getVerificationRunId(),
            source.getSourceArtifactId(),image,version.getId(),version.getConfigHash(),to.getId(),to.getUpdatedAt().toString(),
            Objects.toString(source.getDocumentBindingFingerprint(),""),library)));
        if (StringUtils.hasText(unplacedRelease)) {
            key = DeploymentEvidenceFingerprint.hash(mapper, mapper.valueToTree(List.of(key, unplacedRelease)));
        }
        if (patch!=null) key = DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(List.of(key,patch)));
        return new Context(brain,source,version,to,library,key,patch);
    }

    static void requirePlacement(DeploymentTargetProfileEntity from, DeploymentTargetProfileEntity to) {
        check(!from.getId().equals(to.getId()) && to.isActive() && "staging".equals(from.getEnvironmentName())
            && "staging".equals(to.getEnvironmentName()) && from.getProviderType()==DeploymentProviderType.COOLIFY
            && to.getProviderType()==DeploymentProviderType.COOLIFY && "IMAGE_SOURCE".equals(to.getSourceStrategy()),
            "Only a separate, reviewed staging destination can be used.");
    }

    private boolean empty(Context ctx) {
        return handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc(ctx.brain().getId(),ctx.to().getId()).isEmpty();
    }

    private static DocumentRetry retry(Context ctx) {
        return ctx.patch()==null ? null : ctx.patch().retry();
    }

    private void clean(Context ctx) {
        if (retry(ctx)!=null) {
            retry(ctx).requireOwned(handles,ctx.brain(),ctx.to().getId(),ctx.patch().binding());
            documents.checkBinding(ctx.brain(),ctx.version(),ctx.to().getId(),ctx.library());
            return;
        }
        var resources = handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc(ctx.brain().getId(),ctx.to().getId());
        if (resources.isEmpty() && ctx.patch()==null) return;
        check(resources.size()==1 && !ctx.library().documents().isEmpty()
            && DeploymentDocumentStorageBindingService.RESOURCE_KIND.equals(resources.getFirst().getResourceKind()),
            "This destination already has resources. Review them before rebuilding.");
        documents.checkBinding(ctx.brain(),ctx.version(),ctx.to().getId(),ctx.library());
    }

    private DeploymentReleaseEntity current(Context ctx) {
        var history = releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(ctx.brain().getId(),ctx.to().getId());
        if (retry(ctx)!=null) {
            check((history.size()==1 || history.size()==2) && retry(ctx).failed().equals(history.getLast().getId()),
                "Unexpected prior document recovery history.");
            if (history.size()==1) {
                check("APPLY_FAILED".equals(ctx.brain().getStatus()),"Review the failed deployment.");
                return null;
            }
            history = history.subList(0,1);
        }
        if (history.isEmpty()) {
            check(!StringUtils.hasText(unplacedRelease), "Previous rebuild not found.");
            return null;
        }
        if (StringUtils.hasText(unplacedRelease)) {
            var prior = history.getLast();
            check(history.size() <= 2 && unplacedRelease.equals(prior.getId())
                && "FAILED".equals(prior.getStatus()) && "FAILED".equals(prior.getProvisioningStatus())
                // Apply sets appliedAt on enqueue, even if provisioning subsequently fails.
                && "SKIPPED".equals(prior.getVerificationStatus())
                && prior.getCreatedAt() != null && prior.getCreatedAt().equals(prior.getAppliedAt())
                && prior.getUpdatedAt() != null && ctx.to().getUpdatedAt().isAfter(prior.getUpdatedAt())
                && ctx.version().getId().equals(prior.getDeploymentVersionId())
                && ctx.source().getSourceArtifactId().equals(prior.getSourceArtifactId()),
                "Review the failed release before retrying.");
            var priorRequest = requestDetails(prior);
            check(ctx.source().getId().equals(priorRequest.path("sourceRelease").asText())
                && ctx.to().getId().equals(priorRequest.path("target").asText())
                && ctx.brain().getId().equals(priorRequest.path("deploymentId").asText())
                && priorRequest.path("operationId").isTextual()
                && !ctx.key().equals(priorRequest.path("operationId").asText()),
                "The previous review does not match this recovery.");
            if (history.size() == 1) {
                check(empty(ctx) && handles.ownershipRecordCount(ctx.brain().getId(),ctx.to().getId()) == 0
                    && ctx.library().documents().isEmpty(), "Reconcile existing resources before retrying.");
                return null;
            }
        } else {
            check(history.size()==1, "Destination has changed.");
        }
        var current = history.getFirst();
        check((ctx.patch()==null || ctx.patch().replacement().equals(current.getId()))
            && ctx.key().equals(requestDetails(current).path("operationId").asText())
            && ctx.version().getId().equals(current.getDeploymentVersionId())
            && (ctx.patch()==null ? ctx.source().getSourceArtifactId() : ctx.patch().artifact())
                .equals(current.getSourceArtifactId()), "Destination has changed.");
        return current;
    }

    private com.fasterxml.jackson.databind.JsonNode requestDetails(DeploymentReleaseEntity current) {
        var event = events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc("DEPLOYMENT_RELEASE",
            current.getId(),REQUESTED).orElseThrow(BrainRebuildService::blocked);
        try {
            return mapper.readTree(event.getDetailsJson());
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) { throw blocked(); }
    }

    private Job status(Context ctx, DeploymentReleaseEntity release) {
        if (retry(ctx)!=null && !ctx.library().documents().isEmpty() && "APPLIED_VERIFICATION_FAILED".equals(release.getStatus())
            && StringUtils.hasText(release.getVerificationRunId())) {
            var run=verificationRuns.findById(release.getVerificationRunId()).orElseThrow(BrainRebuildService::blocked);
            if (missingIndexOnly(release,run,mapper)) return new Job(ctx.key(),release.getId(),"indexing",0);
        }
        var phase = verified(release) ? (ctx.library().documents().isEmpty() ? "applied" : "indexing")
            : switch (release.getStatus()) {
                case "APPLY_REQUESTED", "PRE_APPLY_VERIFYING", "PROVISIONING", "APPLYING", "APPLIED", "VERIFYING" ->
                    "AWAITING_CONFIRMATION".equals(release.getProvisioningStatus()) ? "unknown" : "starting";
                default -> "failed";
            };
        return new Job(ctx.key(),release.getId(),phase,0);
    }

    static boolean verified(DeploymentReleaseEntity release) {
        return "APPLIED_VERIFIED".equals(release.getStatus()) && "ACTIVE".equals(release.getProvisioningStatus())
            && "PASSED".equals(release.getVerificationStatus()) && StringUtils.hasText(release.getVerificationRunId());
    }

    // A fresh document store cannot pass active-source verification until its first approved index.
    // This permits only restoration, never release verification, traffic or a new Apply.
    static boolean missingIndexOnly(DeploymentReleaseEntity release, DeploymentVerificationRunEntity run, ObjectMapper mapper) {
        if (!"APPLIED_VERIFICATION_FAILED".equals(release.getStatus()) || !"ACTIVE".equals(release.getProvisioningStatus())
            || !"FAILED".equals(release.getVerificationStatus()) || !"FAILED".equals(run.getStatus())
            || !"POST_APPLY".equals(run.getVerificationType()) || run.getCompletedAt()==null
            || !Objects.equals(release.getVerificationRunId(),run.getId()) || !release.getId().equals(run.getReleaseId())
            || !release.getDeploymentId().equals(run.getDeploymentId())
            || !release.getDeploymentVersionId().equals(run.getDeploymentVersionId())) return false;
        try {
            var checks=mapper.readTree(run.getChecksJson());
            if (!checks.isArray()) return false;
            var observed=new java.util.HashMap<String,String>();
            for (var check:checks) {
                String name=check.path("name").asText("");
                String status=check.path("status").asText("");
                if (name.isBlank() || observed.put(name,status)!=null) return false;
                if (!"document_active_sources_ready".equals(name) && !"PASSED".equals(status) && !"SKIPPED".equals(status))
                    return false;
            }
            return "PASSED".equals(observed.get("document_source_connector_ready"))
                && "FAILED".equals(observed.get("document_active_sources_ready"))
                && "SKIPPED".equals(observed.get("document_retrieval_evidence_ready"));
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            return false;
        }
    }

    private static ResponseStatusException blocked() {
        return new ResponseStatusException(CONFLICT,"Check the approved release and destination before rebuilding.");
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new ResponseStatusException(CONFLICT,message);
    }
}
