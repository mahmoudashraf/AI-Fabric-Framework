package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileResolver;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.assistant.AuthoringRecovery.*;
import static com.ai.fabric.platform.backend.deployment.model.PreservedExternalBindingKinds.MANAGED_ASSISTANT;

/** Finalize management only after the normal private listener proves the new store identity.
 * The registered resource is external: no provider deletes, key rotation or ledger writes. */
@Service
@ConditionalOnProperty(name="platform.recovery.authoring-enabled", havingValue="true")
class AuthoringStandbyAdoption {
    private final com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService authority;
    private final com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthoritySnapshotRepository snapshots;
    private final DeploymentVerificationRunRepository verifications;
    private final String expectedHandle;
    private final JdbcTemplate jdbc;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentRepository brains;
    private final DeploymentReleaseRepository releases;
    private final CoolifyTargetProfileResolver connections;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;

    AuthoringStandbyAdoption(@Value("${platform.recovery.authoring-retire-handle:}") String expectedHandle,
            JdbcTemplate jdbc, DeploymentProviderResourceHandleRepository handles, DeploymentTargetProfileRepository targets,
            DeploymentRepository brains, DeploymentReleaseRepository releases, CoolifyTargetProfileResolver connections,
            PlatformAuditService audit, ObjectMapper mapper,
            com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService authority,
            com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthoritySnapshotRepository snapshots,
            DeploymentVerificationRunRepository verifications) {
        this.authority = authority;
        this.snapshots = snapshots;
        this.verifications = verifications;
        this.expectedHandle = expectedHandle;
        this.jdbc = jdbc;
        this.handles = handles;
        this.targets = targets;
        this.brains = brains;
        this.releases = releases;
        this.connections = connections;
        this.audit = audit;
        this.mapper = mapper;
    }

    static void checkPrior(String expected, DeploymentTargetProfileEntity target, DeploymentReleaseEntity release,
            List<DeploymentProviderResourceHandleEntity> previous, String app, String url) {
        require(expected != null && expected.matches("asst-[a-f0-9-]{36}") && previous.size() == 1
            && TARGET.equals(target.getId()) && target.isActive() && "production".equals(target.getEnvironmentName())
            && !target.isDefaultForRuntime() && !target.isDefaultForRestartableServices()
            && !target.isPlatformServicesAllowed() && target.getProviderType() == DeploymentProviderType.COOLIFY
            && expected.equals(release.getProviderResourceHandleId()) && TARGET.equals(release.getTargetProfileId())
            && BRAIN.equals(release.getDeploymentId()) && "APPLIED_VERIFIED".equals(release.getStatus())
            && "PASSED".equals(release.getVerificationStatus()));
        var old = previous.getFirst();
        require(expected.equals(old.getId()) && MANAGED_ASSISTANT.equals(old.getResourceKind())
            && TARGET.equals(old.getTargetProfileId()) && BRAIN.equals(old.getDeploymentId())
            && old.getProviderType() == DeploymentProviderType.COOLIFY && "ACTIVE".equals(old.getStatus())
            && url.equals(old.getFqdn()) && release.getId().equals(old.getReleaseId())
            && old.getProviderResourceUuid() != null && !app.equals(old.getProviderResourceUuid()));
    }

    @Transactional
    public Map<String,String> commit(Pin pin, String workerId, String url, JsonNode budget,
                                    ManagedAssistantRuntime runtime, ProductionRecoveryReview reviews,
                                    ReleaseApproval patch) {
        require(!expectedHandle.isBlank());
        var brain = brains.findByIdForUpdate(BRAIN).orElseThrow();
        var release = releases.findByIdForUpdate(pin.release()).orElseThrow();
        jdbc.queryForList("select id from deployment_target_profiles where id in (?,?) order by id for update nowait",
            TARGET,workerId);
        jdbc.queryForList("select id from deployment_provider_resource_handles where target_profile_id=? for update nowait",
            TARGET);
        var target = targets.findById(TARGET).orElseThrow();
        var worker = targets.findById(workerId).orElseThrow();
        var reviewed = reviews.inspect(BRAIN,pin.release());
        require(workerId.equals(reviewed.worker()) && "authoring".equals(reviewed.route()) && !reviewed.armed());
        var previous = handles.findByTargetProfileIdOrderByUpdatedAtDesc(TARGET);
        checkPrior(expectedHandle, target, release, previous, pin.app(), url);
        var old = previous.getFirst();
        var version = release.getDeploymentVersionId();
        require(worker.isActive() && !worker.isPlatformServicesAllowed() && !TARGET.equals(workerId)
            && "production".equals(worker.getEnvironmentName()) && version.equals(brain.getActiveVersionId())
            && handles.findByProviderResourceUuidOrderByIdAsc(pin.app()).isEmpty());
        var details = object(release.getProvisioningDetailsJson());
        var prior = object(old.getMetadataJson());
        require(expectedHandle.equals(details.path("providerResourceHandleId").asText())
            && old.getProviderResourceUuid().equals(details.path("applicationId").asText())
            && !prior.path("infrastructureOwned").asBoolean(true) && details.path("softwareOnly").asBoolean()
            && !pin.store().equals(prior.at("/budget/storeUuid").asText())
            && !prior.at("/budget/storeUuid").asText().isBlank());
        var config = connections.requireConnection(worker).config();
        var defaults = ManagedAssistantRuntime.adoptionDefaults(object(worker.getResourceDefaultsJson()),
            "jdbc:postgresql://loomai-authoring-recovery-db:5432/authoring?currentSchema=loomai_authoring_v1","8097");
        // Maintenance must be idle, including asynchronous work. Refuse a concurrent writer instead of waiting.
        jdbc.execute("lock table platform_authoring_sessions, platform_authoring_goals in share row exclusive mode nowait");
        require(Boolean.TRUE.equals(jdbc.queryForObject("""
            select current_database()='platform' and current_user='platform_service'
              and not exists (select from platform_authoring_sessions where active_turn_id is not null)
              and not exists (select from platform_authoring_goals where state not in ('COMPLETE','FAILED','CANCELLED'))
              and not exists (select from platform_deployment_releases where target_profile_id=? and deployment_id<>?)
              and (select id from platform_deployment_releases where deployment_id=? order by created_at desc limit 1)=?
            """, Boolean.class,TARGET,BRAIN,BRAIN,pin.release())));
        Instant now = Instant.now();
        var installed = patch==null ? release : prepareSoftwareRelease(release,patch,now);
        var replacement = new DeploymentProviderResourceHandleEntity();
        replacement.setId("asst-" + UUID.randomUUID());
        replacement.setDeploymentId(BRAIN);
        replacement.setTargetProfileId(TARGET);
        replacement.setProviderType(DeploymentProviderType.COOLIFY);
        replacement.setResourceKind(MANAGED_ASSISTANT);
        replacement.setProviderResourceUuid(pin.app());
        replacement.setProviderServerUuid(config.serverUuid());
        replacement.setProviderProjectUuid(config.projectUuid());
        replacement.setProviderEnvironmentUuid(config.environmentUuid());
        replacement.setFqdn(url);
        replacement.setReleaseId(installed.getId());
        replacement.setStatus("ACTIVE");
        replacement.setCreatedAt(now);
        replacement.setUpdatedAt(now);
        var metadata = mapper.createObjectNode().put("applicationName", APP_NAME).put("runtimeBaseUrl",url)
            .put("adoptedBy", PlatformSecurityContext.actorIdOrSystem()).put("adoptedAt",now.toString())
            .put("infrastructureOwned",false).put("replacesHandle",expectedHandle)
            .put("mountedPublication",pin.workflow()).put("replacementModel",MODEL);
        metadata.set("budget",budget);
        replacement.setMetadataJson(metadata.toString());
        old.setStatus("SUPERSEDED");
        handles.saveAndFlush(old);
        handles.saveAndFlush(replacement);
        target.setCredentialRefId(worker.getCredentialRefId());
        target.setProviderConfigJson(worker.getProviderConfigJson());
        target.setRegion(worker.getRegion());
        target.setNetworkPolicyJson(worker.getNetworkPolicyJson());
        target.setResourceDefaultsJson(defaults.toString());
        target.setSourceStrategy("IMAGE_SOURCE");
        target.setUpdatedAt(now);
        targets.saveAndFlush(target);
        details.put("applicationId",pin.app()).put("budgetStoreUuid",pin.store())
            .put("providerResourceHandleId",replacement.getId());
        installed.setProviderResourceHandleId(replacement.getId());
        if (patch!=null) {
            require(Instant.now().getEpochSecond()<patch.until());
            details.put("previousRelease",release.getId()).put("reviewedDigest",patch.image().digest())
                .put("sourceArtifactId",patch.image().artifact());
            installed.setProvisioningDetailsJson(details.toString());
            releases.saveAndFlush(installed);
            // Verify with the new release's authority in this transaction; worker readback cannot see it until commit.
            var headers=authority.issueSystemHeaders(BRAIN,TARGET,installed.getId(),installed.getRuntimeAuthorityFingerprint(),
                "platform-release-verification","release-verification-"+installed.getId(),
                com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport.adminReadScopes(),java.time.Duration.ofMinutes(2));
            var observed=runtime.read("/api/admin/provider-budget",headers);
            requireReadback(pin,version,reviewed.framework(),runtime.read("/api/admin/overview",headers),observed);
            patch.check(patch.image(),installed.getId(),observed,Instant.now());
            require(budget.equals(observed));
            recordVerification(installed,patch,now);
        }
        installed.setProvisioningDetailsJson(details.toString());
        installed.setUpdatedAt(now);
        releases.saveAndFlush(installed);
        runtime.requireInstalled(brain,installed);
        audit.record("AUTHORING_REPLACEMENT_BOUND","DEPLOYMENT_RELEASE",installed.getId(),
            Map.of("priorHandle",expectedHandle,"newHandle",replacement.getId(),"worker",workerId,
                "workflow",pin.workflow(),"replacementModel",MODEL,"sourceRelease",pin.release()));
        return Map.of("state","AUTHORING_REPLACEMENT_BOUND","release",installed.getId());
    }

    // Freeze the existing candidate, never synthesize permissions or reuse a release snapshot.
    DeploymentReleaseEntity prepareSoftwareRelease(DeploymentReleaseEntity original, ReleaseApproval approval, Instant now) {
        require(original.getId().equals(approval.image().release())
            && !original.getId().equals(approval.release()) && !releases.existsById(approval.release())
            && original.getRuntimeAuthorityFingerprint()!=null && original.getRuntimeAuthoritySnapshotId()!=null
            && original.getDocumentBindingSnapshotJson()==null && original.getDocumentBindingFingerprint()==null
            && original.getAiStateStorageSnapshotJson()==null && original.getAiStateStorageFingerprint()==null
            && original.getPromotionCandidateJson()==null && original.getPromotionCandidateFingerprint()==null
            && original.getRuntimeGenerationTransitionState()==null && original.getRuntimeGenerationTransitionJson()==null
            && original.getRuntimeGenerationTransitionFingerprint()==null);
        String fingerprint=original.getRuntimeAuthorityFingerprint();
        String version=original.getDeploymentVersionId();
        var candidates=snapshots.findByDeploymentIdAndTargetProfileIdAndVersionIdAndFingerprintAndReleaseIdIsNull(
            BRAIN,TARGET,version,fingerprint);
        require(candidates.size()==1);
        var next=new DeploymentReleaseEntity();
        next.setId(approval.release());
        next.setDeploymentId(BRAIN);
        next.setTargetProfileId(TARGET);
        next.setDeploymentVersionId(version);
        next.setSourceArtifactId(approval.image().artifact());
        next.setProviderType(DeploymentProviderType.COOLIFY);
        next.setProvisioningTarget(original.getProvisioningTarget());
        next.setProvisioningStatus("ACTIVE");
        next.setStatus("VERIFYING");
        next.setVerificationStatus("PENDING");
        next.setProvisioningDetailsJson("{}");
        next.setAppliedAt(now);
        next.setCreatedAt(now);
        next.setUpdatedAt(now);
        releases.saveAndFlush(next);
        var frozen=authority.freezeRelease(BRAIN,TARGET,next.getId(),candidates.getFirst().getId(),fingerprint);
        require(next.getId().equals(frozen.releaseId()) && fingerprint.equals(frozen.fingerprint())
            && !original.getRuntimeAuthoritySnapshotId().equals(frozen.snapshotId()));
        next.setRuntimeAuthoritySnapshotId(frozen.snapshotId());
        next.setRuntimeAuthorityFingerprint(frozen.fingerprint());
        return next;
    }

    private void recordVerification(DeploymentReleaseEntity release, ReleaseApproval patch, Instant now) {
        var run=new DeploymentVerificationRunEntity();
        run.setId("vrf-"+UUID.randomUUID());
        run.setDeploymentId(BRAIN);
        run.setDeploymentVersionId(release.getDeploymentVersionId());
        run.setReleaseId(release.getId());
        run.setVerificationType("POST_APPLY");
        run.setCreatedAt(now);
        run.setStatus("PASSED");
        run.setSummaryMessage("Reviewed authoring image, authority, published workflow and active budget verified.");
        var checks=mapper.createArrayNode();
        checks.addObject().put("key","reviewed_authoring_recovery").put("status","PASSED")
            .put("imageDigest",patch.image().digest()).put("previousRelease",patch.image().release());
        run.setChecksJson(checks.toString());
        run.setCompletedAt(Instant.now());
        verifications.saveAndFlush(run);
        release.setVerificationRunId(run.getId());
        release.setCurrentStepKey("run_verification");
        release.setCurrentStepDescription(run.getSummaryMessage());
        release.setVerificationStatus(run.getStatus());
        release.setStatus("APPLIED_VERIFIED");
    }

    private ObjectNode object(String value) {
        try { return (ObjectNode) mapper.readTree(value); }
        catch (Exception e) { throw new IllegalStateException("Invalid authoring management record."); }
    }
}
