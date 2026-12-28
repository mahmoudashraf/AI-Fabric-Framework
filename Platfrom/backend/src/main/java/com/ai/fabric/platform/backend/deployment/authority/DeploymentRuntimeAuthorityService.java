package com.ai.fabric.platform.backend.deployment.authority;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentAccessService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentExecutionSecretService;
import com.ai.fabric.platform.backend.deployment.service.ManagedDeploymentProfileCatalog;
import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretOwnerType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretScopeType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretValueConverter;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport;
import com.ai.fabric.platform.backend.security.RuntimePrivateAssertionSigningService;
import com.ai.fabric.platform.backend.security.RuntimePrivateAssertionSigningService.RuntimePrivateAssertionClaims;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import static com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding.*;
import static com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityPurpose.*;
import static org.springframework.http.HttpStatus.*;

/** Server-side authority only. Parent callers still validate target entitlement, placement and endpoints. */
@Service
public class DeploymentRuntimeAuthorityService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> ADMINISTRABLE_RELEASES = Set.of("VERIFYING", "APPLIED_VERIFIED", "APPLIED_VERIFICATION_FAILED");
    private final DeploymentRepository deployments;
    private final DeploymentVersionRepository versions;
    private final DeploymentReleaseRepository releases;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentAccessService access;
    private final RuntimeAuthorityRepository authorities;
    private final RuntimeAuthoritySnapshotRepository snapshots;
    private final PlatformSecretRepository secrets;
    private final PlatformSecretService secretService;
    private final DeploymentExecutionSecretService executionSecrets;
    private final RuntimePrivateAssertionSigningService signer;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;
    @Autowired
    private JdbcTemplate workerReadback;
    @Autowired
    private PlatformSecretValueConverter secretValueConverter;
    @Autowired
    private com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleClaimGuard lifecycleClaims;
    @Autowired(required = false)
    private com.ai.fabric.platform.backend.partner.service.PartnerRuntimeAuthorization partnerRuntimeAuthorization;

    public DeploymentRuntimeAuthorityService(DeploymentRepository deployments, DeploymentVersionRepository versions,
        DeploymentReleaseRepository releases, DeploymentTargetProfileRepository targets, DeploymentAccessService access,
        RuntimeAuthorityRepository authorities, RuntimeAuthoritySnapshotRepository snapshots, PlatformSecretRepository secrets,
        PlatformSecretService secretService, DeploymentExecutionSecretService executionSecrets,
        RuntimePrivateAssertionSigningService signer, PlatformAuditService audit, ObjectMapper mapper) {
        this.deployments = deployments;
        this.versions = versions;
        this.releases = releases;
        this.targets = targets;
        this.access = access;
        this.authorities = authorities;
        this.snapshots = snapshots;
        this.secrets = secrets;
        this.secretService = secretService;
        this.executionSecrets = executionSecrets;
        this.signer = signer;
        this.audit = audit;
        this.mapper = mapper;
    }

    /** Origins are a reviewed target slot. No arbitrary environment map or issuer/key overrides are accepted. */
    @Transactional
    public Snapshot freezeCandidate(String deploymentId, String targetProfileId, String versionId, List<String> reviewedOrigins) {
        return freezeCandidate(deploymentId, targetProfileId, versionId, reviewedOrigins, true);
    }

    /**
     * Release-orchestration boundary used only after DeploymentService or its trusted caller has
     * authorized the apply. This accepts the same server-owned identities and reviewed origins as
     * the operator path, but deliberately does not depend on an ambient browser principal.
     */
    @Transactional
    public Snapshot freezeCandidateForAuthorizedApply(String deploymentId, String targetProfileId,
                                                       String versionId, List<String> reviewedOrigins) {
        return freezeCandidate(deploymentId, targetProfileId, versionId, reviewedOrigins, false);
    }

    private Snapshot freezeCandidate(String deploymentId, String targetProfileId, String versionId,
                                     List<String> reviewedOrigins, boolean requireOperatorAccess) {
        DeploymentEntity deployment = lock(deploymentId, targetProfileId, true, requireOperatorAccess);
        DeploymentVersionEntity version = version(deployment, versionId);
        List<String> origins = origins(reviewedOrigins);
        RuntimeAuthorityEntity authority = authorities.findByDeploymentIdAndTargetProfileId(deploymentId, targetProfileId)
            .orElseGet(() -> newAuthority(deployment, targetProfileId));
        requireOwner(deployment, authority);
        requireActive(authority);
        var revisions = revisions(authority);
        var integrity = integrity(authority);
        for (var entry : revisions.entrySet()) checkedSecret(authority, entry.getKey(), entry.getValue(), integrity);
        boolean changed = false;
        for (RuntimeAuthorityPurpose purpose : requiredPurposes(deployment, version)) {
            if (revisions.containsKey(purpose)) continue;
            String reference = reference(authority, purpose);
            if (secrets.existsById(reference)) throw conflict("Target secret reference already exists without authority ownership evidence.");
            generate(authority, purpose, revisions, integrity);
            changed = true;
        }
        if (changed) saveSecrets(authority, revisions, integrity);
        RuntimeAuthorityBinding binding = binding(deployment, version, authority, origins);
        String fingerprint = hash(write(binding));
        String snapshotId = hash(write(List.of("CANDIDATE", fingerprint)));
        var existing = snapshots.findById(snapshotId);
        if (existing.isPresent()) return checkedSnapshot(deployment, authority, existing.get(), fingerprint);
        RuntimeAuthoritySnapshotEntity snapshot = snapshot(snapshotId, binding, null, fingerprint);
        snapshots.save(snapshot);
        audit.record("RUNTIME_AUTHORITY_CANDIDATE_FROZEN", "DEPLOYMENT_RUNTIME_AUTHORITY", authority.getId(),
            details(authority, Map.of("versionId", version.getId(), "snapshotId", snapshotId, "bindingFingerprint", fingerprint)));
        return projection(snapshot, binding);
    }

    @Transactional
    public Snapshot freezeRelease(String deploymentId, String targetProfileId, String releaseId,
                                  String candidateSnapshotId, String expectedFingerprint) {
        return freezeRelease(deploymentId, targetProfileId, releaseId, candidateSnapshotId, expectedFingerprint, true);
    }

    /** Completes an already-authorized apply without consulting browser identity. */
    @Transactional
    public Snapshot freezeReleaseForAuthorizedApply(String deploymentId, String targetProfileId, String releaseId,
                                                     String candidateSnapshotId, String expectedFingerprint) {
        return freezeRelease(deploymentId, targetProfileId, releaseId, candidateSnapshotId, expectedFingerprint, false);
    }

    private Snapshot freezeRelease(String deploymentId, String targetProfileId, String releaseId,
                                   String candidateSnapshotId, String expectedFingerprint,
                                   boolean requireOperatorAccess) {
        DeploymentEntity deployment = lock(deploymentId, targetProfileId, true, requireOperatorAccess);
        var release = release(deployment, targetProfileId, releaseId);
        var authority = authority(deployment, targetProfileId);
        var candidate = requireSnapshot(candidateSnapshotId);
        if (candidate.getReleaseId() != null || !release.getDeploymentVersionId().equals(candidate.getVersionId())) {
            throw conflict("Release does not match the frozen authority candidate.");
        }
        var checked = checkedSnapshot(deployment, authority, candidate, expectedFingerprint);
        var existing = snapshots.findByReleaseId(releaseId);
        if (existing.isPresent()) return checkedSnapshot(deployment, authority, existing.get(), expectedFingerprint);
        var frozen = snapshot(hash(write(List.of("RELEASE", releaseId))), checked.binding(), releaseId, expectedFingerprint);
        snapshots.save(frozen);
        audit.record("RUNTIME_AUTHORITY_RELEASE_FROZEN", "DEPLOYMENT_RUNTIME_AUTHORITY", authority.getId(),
            details(authority, Map.of("releaseId", releaseId, "snapshotId", frozen.getId(), "bindingFingerprint", expectedFingerprint)));
        return projection(frozen, checked.binding());
    }

    @Transactional
    public Snapshot requireCandidateUnchanged(String deploymentId, String targetProfileId, String versionId,
                                               String snapshotId, String expectedFingerprint) {
        DeploymentEntity deployment = lock(deploymentId, targetProfileId, true);
        var candidate = requireSnapshot(snapshotId);
        if (candidate.getReleaseId() != null || !required(versionId).equals(candidate.getVersionId())) {
            throw conflict("Authority snapshot does not belong to the requested candidate.");
        }
        return checkedSnapshot(deployment, authority(deployment, targetProfileId), candidate, expectedFingerprint);
    }

    @Transactional
    public Snapshot requireReleaseUnchanged(String deploymentId, String targetProfileId, String releaseId, String expectedFingerprint) {
        DeploymentEntity deployment = lock(deploymentId, targetProfileId, true);
        var release = release(deployment, targetProfileId, releaseId);
        var snapshot = snapshots.findByReleaseId(releaseId).orElseThrow(() -> conflict("Release lacks frozen target authority evidence."));
        if (!release.getDeploymentVersionId().equals(snapshot.getVersionId())) throw conflict("Release authority version drifted.");
        return checkedSnapshot(deployment, authority(deployment, targetProfileId), snapshot, expectedFingerprint);
    }

    /** Staff validity renewal is not permission to rotate keys, change config or mutate an active native operation. */
    @Transactional
    public Snapshot requireReleaseUnchangedForValidityMaintenance(String deploymentId, String targetProfileId,
                                                                 String releaseId, String expectedFingerprint) {
        var principal = PlatformSecurityContext.currentPrincipal();
        if (principal == null || principal.role() != com.ai.fabric.platform.backend.security.PlatformRole.PLATFORM_ADMIN)
            throw new ResponseStatusException(FORBIDDEN, "PROVIDER_USAGE_ADMIN_REVIEW_REQUIRED");
        DeploymentEntity deployment = lock(deploymentId, targetProfileId, true, false);
        access.requireDeploymentAdminAccess(deployment);
        if (lifecycleClaims == null) throw conflict("LIFECYCLE_SCOPE_REQUIRED");
        lifecycleClaims.requireValidityMaintenanceAvailable(deploymentId, targetProfileId, releaseId);
        var release = release(deployment, targetProfileId, releaseId);
        if (!Objects.equals(expectedFingerprint, release.getRuntimeAuthorityFingerprint()))
            throw conflict("Frozen release authority fingerprint changed.");
        return requireReleaseUnchangedForProvisioning(deployment, version(deployment, release.getDeploymentVersionId()), release);
    }

    @Transactional
    public EnvironmentPlan candidateEnvironmentPlan(String deploymentId, String targetProfileId, String versionId,
                                                     String snapshotId, String expectedFingerprint) {
        return environment(requireCandidateUnchanged(deploymentId, targetProfileId, versionId, snapshotId, expectedFingerprint).binding());
    }

    @Transactional
    public EnvironmentPlan releaseEnvironmentPlan(String deploymentId, String targetProfileId, String releaseId, String expectedFingerprint) {
        return environment(requireReleaseUnchanged(deploymentId, targetProfileId, releaseId, expectedFingerprint).binding());
    }

    /**
     * Provisioning-worker readback for an authority snapshot that was synchronously frozen on the release.
     * This deliberately accepts no browser identity, arbitrary snapshot id, origin, or secret override.
     */
    @Transactional
    public EnvironmentPlan releaseEnvironmentPlanForProvisioning(DeploymentEntity deployment,
                                                                  DeploymentVersionEntity version,
                                                                  DeploymentReleaseEntity release) {
        return environment(requireReleaseUnchangedForProvisioning(deployment, version, release).binding());
    }

    /** Internal worker boundary: only persisted, synchronously frozen release authority is accepted. */
    @Transactional
    public Snapshot requireReleaseUnchangedForProvisioning(DeploymentEntity deployment,
                                                            DeploymentVersionEntity version,
                                                            DeploymentReleaseEntity release) {
        return requirePersistedReleaseUnchanged(deployment, version, release, ReleaseCheck.PROVISION);
    }

    /** Read-only inspection after caller-owned assignment authorization; domain denials must not poison the caller's read transaction. */
    @Transactional(readOnly = true, noRollbackFor = ResponseStatusException.class)
    public Snapshot requireReleaseUnchangedForRead(DeploymentEntity deployment,
                                                  DeploymentVersionEntity version,
                                                  DeploymentReleaseEntity release) {
        return requirePersistedReleaseUnchanged(deployment, version, release, ReleaseCheck.READ);
    }

    /** Integrity check only. Never return a binding or issue credentials for an inactive source. */
    @Transactional(readOnly = true)
    public void verifyRetiredRecoverySource(DeploymentEntity deployment, DeploymentVersionEntity version,
                                             DeploymentReleaseEntity release, String approvedFingerprint) {
        var actor = PlatformSecurityContext.currentPrincipal();
        if (actor == null || actor.role() != com.ai.fabric.platform.backend.security.PlatformRole.PLATFORM_ADMIN
            || release == null || !StringUtils.hasText(approvedFingerprint)
            || !approvedFingerprint.equals(release.getRuntimeAuthorityFingerprint())) {
            throw conflict("An independently reviewed recovery source is required.");
        }
        access.requireDeploymentOperatorAccess(deployment);
        requirePersistedReleaseUnchanged(deployment, version, release, ReleaseCheck.RETIRED_SOURCE);
    }

    private enum ReleaseCheck { READ, PROVISION, DRAIN, RETIRED_SOURCE }

    private Snapshot requirePersistedReleaseUnchanged(DeploymentEntity deployment,
                                                       DeploymentVersionEntity version,
                                                       DeploymentReleaseEntity release,
                                                       ReleaseCheck check) {
        boolean forUpdate = check == ReleaseCheck.PROVISION || check == ReleaseCheck.DRAIN;
        if (deployment == null || version == null || release == null
            || deployment.getId() == null || version.getId() == null || release.getId() == null
            || !deployment.getId().equals(release.getDeploymentId())
            || !version.getId().equals(release.getDeploymentVersionId())
            || !deployment.getId().equals(version.getDeploymentId())
            || release.getTargetProfileId() == null
            || release.getRuntimeAuthoritySnapshotId() == null
            || release.getRuntimeAuthorityFingerprint() == null) {
            throw conflict("Release lacks complete frozen target authority evidence.");
        }
        required(deployment.getId());
        required(release.getTargetProfileId());
        DeploymentEntity locked = forUpdate ? lock(deployment.getId(), release.getTargetProfileId(), true, false) : null;
        // JDBC joins this transaction but bypasses JPA's pre-fence identity map. Never clear or
        // refresh outer managed entities: provisioning may have pending mutable provider state.
        var rows = FrozenReleaseRows.readIfSupported(workerReadback, release);
        DeploymentEntity current = rows != null ? rows.deployment() : workerRow(DeploymentEntity.class, "select * from platform_deployments where id=?",
            () -> forUpdate ? locked : deployments.findById(deployment.getId())
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found.")), deployment.getId());
        required(current.getCustomerId());
        required(current.getTenantId());
        var target = rows != null ? rows.target() : workerRow(com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity.class,
            "select * from deployment_target_profiles where id=?", () -> targets.findById(release.getTargetProfileId()).orElseThrow(), release.getTargetProfileId());
        boolean retired = check == ReleaseCheck.RETIRED_SOURCE;
        if (target.isActive() == retired || current.getArchivedAt() != null || "ARCHIVED".equals(current.getStatus()))
            throw conflict("Target authority is unavailable for an inactive target or archived deployment.");
        var persistedRelease = rows != null ? rows.release() : workerRow(DeploymentReleaseEntity.class, "select * from platform_deployment_releases where id=?",
            () -> release(current, release.getTargetProfileId(), release.getId()), release.getId());
        if (retired && (!"APPLIED_VERIFIED".equals(persistedRelease.getStatus())
            || !"PASSED".equals(persistedRelease.getVerificationStatus())
            || !StringUtils.hasText(persistedRelease.getDocumentBindingFingerprint()))) {
            throw conflict("The retired source must be a verified document release.");
        }
        var persistedVersion = rows != null ? rows.version() : workerRow(DeploymentVersionEntity.class, "select * from platform_deployment_versions where id=?",
            () -> version(current, version.getId()), version.getId());
        if (!Objects.equals(current.getCustomerId(), deployment.getCustomerId())
            || !Objects.equals(current.getTenantId(), deployment.getTenantId())
            || !current.getId().equals(persistedRelease.getDeploymentId())
            || !release.getTargetProfileId().equals(persistedRelease.getTargetProfileId())
            || !current.getId().equals(persistedVersion.getDeploymentId())
            || !"PUBLISHED".equals(persistedVersion.getStatus())
            || !version.getId().equals(persistedRelease.getDeploymentVersionId())
            || !Objects.equals(version.getConfigHash(), persistedVersion.getConfigHash())
            || !Objects.equals(release.getRuntimeAuthoritySnapshotId(), persistedRelease.getRuntimeAuthoritySnapshotId())
            || !Objects.equals(release.getRuntimeAuthorityFingerprint(), persistedRelease.getRuntimeAuthorityFingerprint())) {
            throw conflict("Frozen release authority evidence does not match the persisted deployment, version and release.");
        }
        RuntimeAuthorityEntity authority = rows != null ? rows.authority() : workerAuthority(current.getId(), release.getTargetProfileId());
        requireOwner(current, authority);
        RuntimeAuthoritySnapshotEntity snapshot = rows != null ? rows.snapshot() : workerRow(RuntimeAuthoritySnapshotEntity.class,
            "select * from platform_runtime_authority_snapshots where id=?", () -> snapshots.findById(release.getRuntimeAuthoritySnapshotId())
                .orElseThrow(() -> conflict("Frozen release authority snapshot is unavailable.")), release.getRuntimeAuthoritySnapshotId());
        if (!release.getId().equals(snapshot.getReleaseId())
            || !version.getId().equals(snapshot.getVersionId())
            || !release.getRuntimeAuthorityFingerprint().equals(snapshot.getFingerprint())) {
            throw conflict("Frozen release authority evidence does not match the exact release and version.");
        }
        return checkedSnapshot(
            current,
            authority,
            snapshot,
            release.getRuntimeAuthorityFingerprint(), persistedVersion, workerSecrets(authority), check
        );
    }

    @Transactional
    public Map<String, String> issueSystemHeaders(String deploymentId, String targetProfileId, String releaseId,
        String expectedFingerprint, String subjectId, String sessionId, List<String> grantedScopes, Duration ttl) {
        var snapshot = requireReleaseUnchanged(deploymentId, targetProfileId, releaseId, expectedFingerprint);
        requireProvisioned(releases.findById(releaseId).orElseThrow());
        return headers(snapshot.binding(), requiredIdentity(subjectId), "SYSTEM_PROCESS", requiredIdentity(sessionId),
            false, grantedScopes, ttl);
    }

    /** Fixed-scope worker boundary, only after actual provisioning of the exact frozen release. */
    @Transactional
    public Map<String, String> issueProviderBudgetProvisioningHeaders(DeploymentEntity deployment,
        DeploymentVersionEntity version, DeploymentReleaseEntity release) {
        var checked = requireReleaseUnchangedForProvisioning(deployment, version, release);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), "platform-provider-budget", "SYSTEM_PROCESS", release.getId(), false,
            List.of("runtime:admin:overview", "runtime:admin:provider-budget:write"), Duration.ofMinutes(2));
    }

    /** Replacement can inspect the outgoing queue, not issue new work under retired credentials. */
    @Transactional
    public Map<String, String> issueWorkerDrainOverviewHeaders(DeploymentEntity deployment, DeploymentReleaseEntity release) {
        if (release == null) throw conflict("Explicit drain release is required.");
        var version = versions.findById(required(release.getDeploymentVersionId()))
            .orElseThrow(() -> conflict("Drain version is unavailable."));
        var checked = requirePersistedReleaseUnchanged(deployment, version, release, ReleaseCheck.DRAIN);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), "platform-release-verification", "SYSTEM_PROCESS",
            "release-verification-" + release.getId(), false,
            List.of(RuntimePrivateAccessSupport.SCOPE_RUNTIME_ADMIN_OVERVIEW), Duration.ofMinutes(2));
    }

    /** The assertion authorizes exactly one maintenance phase and the exact bytes of its request. */
    @Transactional
    public Map<String, String> issueWorkerUpgradeHeaders(DeploymentEntity deployment, DeploymentReleaseEntity release,
                                                        byte[] body, boolean confirm) {
        if (release == null || body == null || body.length > 4096) throw conflict("Worker upgrade scope required.");
        var version = versions.findById(required(release.getDeploymentVersionId()))
            .orElseThrow(() -> conflict("Worker version is unavailable."));
        var checked = requirePersistedReleaseUnchanged(deployment, version, release, ReleaseCheck.DRAIN);
        requireProvisioned(workerRelease(release.getId()));
        String digest;
        try { digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        return headers(checked.binding(), "platform-fleet-upgrade", "SYSTEM_PROCESS", "sha256:" + digest, false,
            List.of("runtime:admin:worker-upgrade:" + (confirm ? "confirm" : "preview")), Duration.ofSeconds(45));
    }

    /** Fixed read-only scopes for the post-provisioning worker; never an operator impersonation. */
    @Transactional
    public Map<String, String> issueReleaseVerificationHeaders(DeploymentEntity deployment,
        DeploymentReleaseEntity release, boolean documentRead) {
        if (release == null) throw conflict("Explicit verification release is required.");
        var checked = requireReleaseUnchangedForProvisioning(deployment,
            versions.findById(required(release.getDeploymentVersionId())).orElseThrow(() -> conflict("Verification version is unavailable.")), release);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), "platform-release-verification", "SYSTEM_PROCESS",
            (documentRead ? "document-release-verification-" : "release-verification-") + release.getId(), false,
            documentRead ? RuntimePrivateAccessSupport.documentReadScopes() : RuntimePrivateAccessSupport.adminReadScopes(), Duration.ofMinutes(5));
    }

    /** Exact native-operation authority, never arbitrary scopes or an impersonated browser operator. */
    @Transactional
    public Map<String, String> issueLifecycleHeaders(DeploymentEntity deployment, DeploymentReleaseEntity release,
        String operationId, boolean write) {
        if (deployment == null || release == null || workerReadback == null)
            throw conflict("LIFECYCLE_SCOPE_REQUIRED");
        Integer claims = workerReadback.queryForObject("SELECT COUNT(*) FROM deployment_lifecycle_grants "
            + "WHERE operation_id=? AND deployment_id=? AND target_profile_id=? AND release_id=? AND claimed=TRUE AND state='OPEN'",
            Integer.class, requiredIdentity(operationId), deployment.getId(), release.getTargetProfileId(), release.getId());
        if (claims == null || claims != 1) throw conflict("LIFECYCLE_CLAIM_REQUIRED");
        var checked = requireReleaseUnchangedForProvisioning(deployment,
            versions.findById(required(release.getDeploymentVersionId())).orElseThrow(() -> conflict("LIFECYCLE_VERSION_MISSING")), release);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), "platform-deployment-lifecycle", "SYSTEM_PROCESS", operationId, false,
            write ? List.of("runtime:target-retirement:read", "runtime:target-retirement:write")
                : List.of("runtime:target-retirement:read"), Duration.ofMinutes(2));
    }


    @Transactional
    public Map<String, String> issuePlatformProxyHeaders(String deploymentId, String targetProfileId, String releaseId,
        String expectedFingerprint, List<String> grantedScopes, Duration ttl) {
        var principal = PlatformSecurityContext.currentPrincipal();
        if (principal == null) throw new ResponseStatusException(FORBIDDEN, "An authenticated Platform operator is required.");
        var snapshot = requireReleaseUnchanged(deploymentId, targetProfileId, releaseId, expectedFingerprint);
        requireProvisioned(releases.findById(releaseId).orElseThrow());
        return headers(snapshot.binding(), requiredIdentity(principal.actorId()), "INTERNAL_PLATFORM_USER",
            "target-proxy-" + snapshot.snapshotId(), true, grantedScopes, ttl);
    }

    /** Server-derived session continuity only; the subject always comes from the actual Platform principal. */
    @Transactional
    public Map<String, String> issuePlatformProxyHeaders(String deploymentId, String targetProfileId, String releaseId,
        String expectedFingerprint, String sessionId, List<String> grantedScopes, Duration ttl) {
        var principal = PlatformSecurityContext.currentPrincipal();
        if (principal == null) throw new ResponseStatusException(FORBIDDEN, "An authenticated Platform operator is required.");
        var snapshot = requireReleaseUnchanged(deploymentId, targetProfileId, releaseId, expectedFingerprint);
        requireProvisioned(releases.findById(releaseId).orElseThrow());
        return headers(snapshot.binding(), requiredIdentity(principal.actorId()), "INTERNAL_PLATFORM_USER",
            requiredIdentity(sessionId), true, grantedScopes, ttl);
    }

    /** Existing partner store delegation authorizes only the bounded widget-preview surface. */
    @Transactional
    public Map<String, String> issuePartnerPreviewHeaders(DeploymentEntity deployment, DeploymentVersionEntity version,
        DeploymentReleaseEntity release, List<String> grantedScopes) {
        var allowed = Set.of("chat:query", "chat:messages", "chat:suggestions", "chat:conversations", "chat:auth-context");
        if (partnerRuntimeAuthorization == null || grantedScopes == null || grantedScopes.isEmpty()
            || !allowed.containsAll(grantedScopes)) throw new ResponseStatusException(FORBIDDEN, "Partner preview scope is not allowed.");
        var access = partnerRuntimeAuthorization.authorize(deployment);
        var checked = requireReleaseUnchangedForProvisioning(deployment, version, release);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), access.subjectId(), "END_USER", access.sessionId(), true, grantedScopes, Duration.ofMinutes(2));
    }

    /** Identity and scopes must come from the caller's verified session, never browser claims. */
    @Transactional
    public Map<String, String> issueBackendSessionHeaders(String deploymentId, String targetProfileId, String releaseId,
        String expectedFingerprint, String subjectId, String sessionId, boolean anonymous, List<String> grantedScopes, Duration ttl) {
        var snapshot = requireReleaseUnchanged(deploymentId, targetProfileId, releaseId, expectedFingerprint);
        requireProvisioned(releases.findById(releaseId).orElseThrow());
        if (anonymous && !Objects.equals(subjectId, sessionId)) throw new ResponseStatusException(BAD_REQUEST, "Anonymous session identity is inconsistent.");
        return headers(snapshot.binding(), requiredIdentity(subjectId), anonymous ? "ANONYMOUS_SESSION" : "END_USER",
            requiredIdentity(sessionId), false, grantedScopes, ttl);
    }

    /** Server integration only, after its own verified owner/session authorization. */
    @Transactional
    public Map<String, String> issueReviewedIntegrationSessionHeaders(DeploymentEntity deployment,
        DeploymentVersionEntity version, DeploymentReleaseEntity release, String subjectId,
        List<String> grantedScopes) {
        var checked = requireReleaseUnchangedForProvisioning(deployment, version, release);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), requiredIdentity(subjectId), "END_USER", requiredIdentity(subjectId),
            false, grantedScopes, Duration.ofMinutes(2));
    }

    /** Called only after the Desk bridge authenticates the person and rechecks the target assignment. */
    @Transactional
    public Map<String, String> issueDeskReviewerHeaders(DeploymentEntity deployment, DeploymentVersionEntity version,
        DeploymentReleaseEntity release, String reviewerSubject, boolean decide) {
        var checked = requireReleaseUnchangedForProvisioning(deployment, version, release);
        requireProvisioned(workerRelease(release.getId()));
        return headers(checked.binding(), requiredIdentity(reviewerSubject), "END_USER",
            "desk-review-" + release.getId() + "-" + requiredIdentity(reviewerSubject), false,
            decide ? List.of("review:tasks:view", "review:tasks:decide") : List.of("review:tasks:view"),
            Duration.ofMinutes(2));
    }

    @Transactional
    public long rotate(String deploymentId, String targetProfileId, long expectedGeneration) {
        var deployment = lock(deploymentId, targetProfileId, true);
        var authority = authority(deployment, targetProfileId);
        requireActive(authority);
        requireGeneration(authority, expectedGeneration);
        var revisions = revisions(authority);
        var integrity = integrity(authority);
        for (var entry : revisions.entrySet()) ownedSecret(authority, entry.getKey(), entry.getValue());
        authority.setGeneration(Math.addExact(authority.getGeneration(), 1));
        for (var purpose : List.copyOf(revisions.keySet())) generate(authority, purpose, revisions, integrity);
        saveSecrets(authority, revisions, integrity);
        audit.record("RUNTIME_TARGET_AUTHORITY_ROTATED", "DEPLOYMENT_RUNTIME_AUTHORITY", authority.getId(), details(authority, Map.of()));
        return authority.getGeneration();
    }

    /** Caller completes drain/provider revocation first; this never claims a live runtime was disabled. */
    @Transactional
    public void revoke(String deploymentId, String targetProfileId, long expectedGeneration) {
        var deployment = lock(deploymentId, targetProfileId, false);
        var authority = authority(deployment, targetProfileId);
        requireGeneration(authority, expectedGeneration);
        if ("REVOKED".equals(authority.getState())) return;
        var revisions = revisions(authority);
        var integrity = integrity(authority);
        for (var entry : revisions.entrySet()) {
            if (secrets.existsById(entry.getValue().reference())) checkedSecret(authority, entry.getKey(), entry.getValue(), integrity);
        }
        for (var entry : revisions.entrySet()) secretService.clearManagedSecret(entry.getValue().reference(),
            details(authority, Map.of("purpose", entry.getKey().name())));
        authority.setState("REVOKED");
        authority.setUpdatedAt(Instant.now());
        authorities.save(authority);
        audit.record("RUNTIME_TARGET_AUTHORITY_REVOKED", "DEPLOYMENT_RUNTIME_AUTHORITY", authority.getId(), details(authority, Map.of()));
    }

    private DeploymentEntity lock(String deploymentId, String targetProfileId, boolean requireActiveTarget) {
        return lock(deploymentId, targetProfileId, requireActiveTarget, true);
    }

    private DeploymentEntity lock(String deploymentId, String targetProfileId, boolean requireActiveTarget,
                                  boolean requireOperatorAccess) {
        required(deploymentId);
        required(targetProfileId);
        var deployment = deployments.findByIdForUpdate(deploymentId).orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found."));
        if (requireOperatorAccess) {
            access.requireDeploymentOperatorAccess(deployment);
            if (lifecycleClaims != null) lifecycleClaims.requireAvailable(deploymentId, targetProfileId);
        }
        required(deployment.getCustomerId());
        required(deployment.getTenantId());
        var target = targets.findById(targetProfileId).orElseThrow(() -> conflict("Explicit target profile is unavailable."));
        if (requireActiveTarget && (!target.isActive() || deployment.getArchivedAt() != null || "ARCHIVED".equals(deployment.getStatus()))) {
            throw conflict("Target authority is unavailable for an inactive target or archived deployment.");
        }
        return deployment;
    }

    private DeploymentVersionEntity version(DeploymentEntity deployment, String versionId) {
        var version = versions.findById(required(versionId)).filter(v -> deployment.getId().equals(v.getDeploymentId()))
            .orElseThrow(() -> conflict("Explicit candidate version does not belong to the deployment."));
        if (!"PUBLISHED".equals(version.getStatus()) || version.getConfigHash() == null || version.getConfigHash().isBlank()) {
            throw conflict("Target authority requires an immutable published candidate.");
        }
        return version;
    }

    private DeploymentReleaseEntity release(DeploymentEntity deployment, String targetProfileId, String releaseId) {
        return releases.findById(required(releaseId))
            .filter(r -> deployment.getId().equals(r.getDeploymentId()) && targetProfileId.equals(r.getTargetProfileId()))
            .orElseThrow(() -> conflict("Release does not belong to the explicit deployment and target."));
    }

    private RuntimeAuthorityEntity newAuthority(DeploymentEntity deployment, String target) {
        var authority = new RuntimeAuthorityEntity();
        authority.setId(hash(write(List.of(deployment.getCustomerId(), deployment.getTenantId(), deployment.getId(), target))));
        authority.setCustomerId(deployment.getCustomerId());
        authority.setTenantId(deployment.getTenantId());
        authority.setDeploymentId(deployment.getId());
        authority.setTargetProfileId(target);
        authority.setGeneration(1);
        authority.setState("ACTIVE");
        authority.setSecretRevisionsJson("{}");
        authority.setSecretIntegrityJson("{}");
        authority.setCreatedAt(Instant.now());
        return authority;
    }

    private RuntimeAuthorityEntity authority(DeploymentEntity deployment, String target) {
        var authority = authorities.findByDeploymentIdAndTargetProfileId(deployment.getId(), target)
            .orElseThrow(() -> conflict("Explicit target authority has not been generated."));
        requireOwner(deployment, authority);
        return authority;
    }

    private Set<RuntimeAuthorityPurpose> requiredPurposes(DeploymentEntity deployment, DeploymentVersionEntity version) {
        var result = EnumSet.of(TRUSTED_BACKEND_API_KEY, PRIVATE_ASSERTION_SIGNING_KEY, PUBLIC_TOKEN_SIGNING_KEY);
        if (version.getActionsConfigJson() != null) {
            try {
                for (JsonNode action : mapper.readTree(version.getActionsConfigJson()).path("actions")) {
                    if (action.path("execution").path("mcp").path("connectionId").isTextual()
                        && !action.path("execution").path("mcp").path("connectionId").asText().isBlank()) {
                        result.add(MCP_EXECUTION_API_KEY);
                    }
                }
            } catch (Exception invalid) { throw conflict("Published MCP action configuration is invalid."); }
        }
        var legacyNames = executionSecrets.requiredSecretNames(deployment, version);
        for (var purpose : RuntimeAuthorityPurpose.values()) {
            String legacyName = purpose.legacyName(deployment.getId());
            if (legacyName != null && legacyNames.contains(legacyName)) result.add(purpose);
        }
        if (version.getProviderConfigJson() != null && !version.getProviderConfigJson().isBlank()) {
            try {
                var drain = mapper.readTree(version.getProviderConfigJson()).path("operationalDrainEnabled");
                if (!drain.isMissingNode() && !drain.isBoolean()) throw conflict("Operational drain must be an explicit boolean.");
                if (drain.asBoolean(false)) {
                    // The existing async-execution slots are also needed for observed specialist attempts in ordinary chat.
                    result.add(SMART_BRAIN_JOB_ENCRYPTION);
                    result.add(SMART_BRAIN_JOB_FINGERPRINT);
                }
            } catch (ResponseStatusException invalid) { throw invalid; }
            catch (Exception invalid) { throw conflict("Published runtime provider configuration is invalid."); }
        }
        if (result.contains(CONVERSATION_HANDOVER_ENCRYPTION)) result.add(CONVERSATION_HANDOVER_CALLBACK_SIGNING);
        return result;
    }

    /** The key proves one registered runtime target, never a browser-selected tenant. */
    @Transactional(readOnly = true, noRollbackFor = ResponseStatusException.class)
    public Snapshot authenticateMcpRuntime(DeploymentEntity deployment, DeploymentVersionEntity version,
                                           DeploymentReleaseEntity release, String suppliedKey) {
        if (suppliedKey == null || suppliedKey.isBlank() || suppliedKey.length() > 512) {
            throw new ResponseStatusException(UNAUTHORIZED, "An authenticated MCP runtime is required.");
        }
        var frozen = requirePersistedReleaseUnchanged(deployment, version, release, ReleaseCheck.READ);
        var revision = frozen.binding().secrets().get(MCP_EXECUTION_API_KEY);
        if (revision == null) throw new ResponseStatusException(FORBIDDEN, "This release has no MCP execution binding.");
        var authority = workerAuthority(deployment.getId(), release.getTargetProfileId());
        var secret = checkedSecret(authority, MCP_EXECUTION_API_KEY, revision, integrity(authority), workerSecrets(authority));
        if (!MessageDigest.isEqual(secret.getSecretValue().getBytes(StandardCharsets.UTF_8),
            suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(UNAUTHORIZED, "An authenticated MCP runtime is required.");
        }
        return frozen;
    }

    private RuntimeAuthorityBinding binding(DeploymentEntity deployment, DeploymentVersionEntity version,
                                             RuntimeAuthorityEntity authority, List<String> origins) {
        return binding(deployment, version, authority, origins, null, ReleaseCheck.PROVISION);
    }

    private RuntimeAuthorityBinding binding(DeploymentEntity deployment, DeploymentVersionEntity version,
        RuntimeAuthorityEntity authority, List<String> origins, Map<String, PlatformSecretEntity> currentSecrets,
        ReleaseCheck check) {
        var refs = new EnumMap<RuntimeAuthorityPurpose, SecretRevision>(RuntimeAuthorityPurpose.class);
        var all = revisions(authority);
        for (var purpose : requiredPurposes(deployment, version)) {
            var revision = all.get(purpose);
            if (revision == null) throw conflict("Required target authority secret slot is missing.");
            checkedSecret(authority, purpose, revision, integrity(authority), currentSecrets);
            refs.put(purpose, revision);
        }
        // Shared with the authorized application, not random platform-only credentials.
        var signingPairs = workerSigningPair(version, authority.getTargetProfileId(), currentSecrets != null);
        signingPairs.forEach((purpose, secret) -> refs.put(purpose, workerRevision(secret)));
        // Only a drain may reconstruct the original single-worker revision format. Both pins
        // come from the current owned keys and must still reproduce the frozen fingerprint.
        if (check == ReleaseCheck.DRAIN && signingPairs.isEmpty()) {
            var behavior = read(version.getBehaviorConfigJson(), JsonNode.class);
            var worker = behavior.at("/workflowAssistance/worker");
            if (!"EXTERNAL_WORKER".equals(behavior.at("/workflowAssistance/entryPoint").textValue())
                    || !ExternalWorkerBinding.profiles(behavior).isEmpty() || !worker.isObject())
                throw conflict("The retiring release has no verified worker binding.");
            for (var field : List.of("bindingId", "applicationSubject", "deliveryUrl", "workerKeyId", "deliveryKeyId"))
                if (!worker.path(field).isTextual() || worker.path(field).asText().isBlank())
                    throw conflict("Incomplete retiring worker binding.");
            ExternalWorkerSecrets.requirePair(version.getDeploymentId(), authority.getTargetProfileId(), worker,
                name -> workerSigningSecret(name, true)).forEach((purpose, secret) ->
                    refs.put(purpose, new SecretRevision(secret.getName(), secret.getUpdatedAt().toString())));
        }
        try {
            var security = mapper.readTree(version.getSecurityConfigJson());
            boolean bootstrap = ManagedDeploymentProfileCatalog.publicRuntimeBootstrapEnabled(security);
            boolean allowAnonymous = bootstrap && ManagedDeploymentProfileCatalog.AUTHZ_MODE_ALLOW_VERIFIED.equals(
                ManagedDeploymentProfileCatalog.resolveAuthzMode(security));
            if (bootstrap && origins.isEmpty()) throw conflict("Anonymous bootstrap requires reviewed exact target origins.");
            String scope = authority.getId() + ":" + authority.getGeneration();
            return new RuntimeAuthorityBinding(deployment.getCustomerId(), deployment.getTenantId(), deployment.getId(),
                authority.getTargetProfileId(), version.getId(), version.getConfigHash(), authority.getGeneration(),
                "platform-target:" + scope, "runtime-private:" + scope,
                "runtime-public:" + scope, "runtime-public:" + scope, bootstrap, allowAnonymous, origins, refs);
        } catch (ResponseStatusException ex) { throw ex;
        } catch (Exception ex) { throw conflict("Published runtime security configuration is invalid."); }
    }

    private Snapshot checkedSnapshot(DeploymentEntity deployment, RuntimeAuthorityEntity authority,
                                      RuntimeAuthoritySnapshotEntity snapshot, String expectedFingerprint) {
        return checkedSnapshot(deployment, authority, snapshot, expectedFingerprint, null, null, ReleaseCheck.PROVISION);
    }

    private Snapshot checkedSnapshot(DeploymentEntity deployment, RuntimeAuthorityEntity authority,
        RuntimeAuthoritySnapshotEntity snapshot, String expectedFingerprint, DeploymentVersionEntity currentVersion,
        Map<String, PlatformSecretEntity> currentSecrets, ReleaseCheck check) {
        requireActive(authority);
        if (expectedFingerprint == null || !expectedFingerprint.equals(snapshot.getFingerprint())
            || !deployment.getId().equals(snapshot.getDeploymentId()) || !authority.getTargetProfileId().equals(snapshot.getTargetProfileId())) {
            throw conflict("Frozen target authority fingerprint or ownership does not match.");
        }
        var frozen = read(snapshot.getBindingJson(), RuntimeAuthorityBinding.class);
        if (!expectedFingerprint.equals(hash(write(frozen))) || !snapshot.getVersionId().equals(frozen.versionId())) {
            throw conflict("Frozen target authority metadata is inconsistent.");
        }
        var current = binding(deployment, currentVersion == null ? version(deployment, snapshot.getVersionId()) : currentVersion,
            authority, frozen.allowedOrigins(), currentSecrets, check);
        if (!expectedFingerprint.equals(hash(write(current)))) throw conflict("Target authority drifted; a new apply and verification is required.");
        return projection(snapshot, frozen);
    }

    private PlatformSecretEntity workerSigningSecret(String name, boolean fresh) {
        if (!fresh || workerReadback == null) return secrets.findById(name).orElse(null);
        var secret = workerRow(PlatformSecretEntity.class, "select * from platform_secrets where name=?",
            () -> secrets.findById(name).orElseThrow(), name);
        secret.setSecretValue(secretValueConverter.convertToEntityAttribute(secret.getSecretValue()));
        return secret;
    }

    private Map<RuntimeAuthorityPurpose, Map<String, PlatformSecretEntity>> workerSigningPair(DeploymentVersionEntity version,
            String targetId, boolean fresh) {
        if (version.getBehaviorConfigJson() == null || version.getBehaviorConfigJson().isBlank()) return Map.of();
        var behavior = read(version.getBehaviorConfigJson(), JsonNode.class);
        if (!ExternalWorkerBinding.enabled(behavior)) return Map.of();
        var groups = new java.util.EnumMap<RuntimeAuthorityPurpose, Map<String, PlatformSecretEntity>>(RuntimeAuthorityPurpose.class);
        var used = new java.util.HashSet<String>();
        for (var profile : ExternalWorkerBinding.profiles(behavior)) {
            var pair = ExternalWorkerSecrets.requirePair(version.getDeploymentId(), targetId, profile.path("external"),
                name -> workerSigningSecret(name, fresh));
            pair.forEach((purpose, secret) -> {
                if (!used.add(hash(secret.getSecretValue()))) throw conflict("Use independent signing keys per external specialist.");
                groups.computeIfAbsent(purpose, ignored -> new java.util.TreeMap<>()).put(profile.path("id").asText(), secret);
            });
        }
        return groups;
    }

    // Freeze all specialist revisions under the two existing authority purposes, never the secret material.
    private SecretRevision workerRevision(Map<String, PlatformSecretEntity> secrets) {
        var pins = new java.util.TreeMap<String, SecretRevision>();
        secrets.forEach((id, value) -> pins.put(id, new SecretRevision(value.getName(), value.getUpdatedAt().toString())));
        return new SecretRevision("external-specialists-v2", hash(write(pins)));
    }

    /** Only the provisioning path can materialize both signing keys, against the same frozen release. */
    @Transactional
    public void publishWorkerSecrets(DeploymentEntity deployment, DeploymentVersionEntity version, DeploymentReleaseEntity release,
                                     java.util.function.BiConsumer<String, String> runtime) {
        var frozen = requireReleaseUnchangedForProvisioning(deployment, version, release).binding();
        var pair = workerSigningPair(version, frozen.targetProfileId(), true);
        if (pair.size() != 2) throw conflict("Worker credentials are not bound to this release.");
        pair.forEach((purpose, secret) -> {
            var revision = workerRevision(secret);
            if (!revision.equals(frozen.secrets().get(purpose))) throw conflict("Worker credentials changed. Reapply and verify.");
        });
        pair.forEach((purpose, group) -> {
            var values = new java.util.TreeMap<String, String>();
            group.forEach((id, secret) -> values.put(id, secret.getSecretValue()));
            runtime.accept(purpose.runtimeEnvironmentNames().getFirst(), write(values));
        });
    }

    private PlatformSecretEntity checkedSecret(RuntimeAuthorityEntity authority, RuntimeAuthorityPurpose purpose,
                                                SecretRevision revision, Map<RuntimeAuthorityPurpose, String> integrity) {
        return checkedSecret(authority, purpose, revision, integrity, null);
    }

    private PlatformSecretEntity checkedSecret(RuntimeAuthorityEntity authority, RuntimeAuthorityPurpose purpose,
        SecretRevision revision, Map<RuntimeAuthorityPurpose, String> integrity, Map<String, PlatformSecretEntity> currentSecrets) {
        var secret = ownedSecret(authority, purpose, revision, currentSecrets);
        if (secret.getUpdatedAt() == null || !secret.getUpdatedAt().toString().equals(revision.revision())
            || secret.getSecretValue() == null || secret.getSecretValue().isBlank()
            || !Objects.equals(integrity.get(purpose), hash(secret.getSecretValue()))) {
            throw conflict("Target authority secret changed; rotate and reverify.");
        }
        return secret;
    }

    private PlatformSecretEntity ownedSecret(RuntimeAuthorityEntity authority, RuntimeAuthorityPurpose purpose, SecretRevision revision) {
        return ownedSecret(authority, purpose, revision, null);
    }

    private PlatformSecretEntity ownedSecret(RuntimeAuthorityEntity authority, RuntimeAuthorityPurpose purpose, SecretRevision revision,
        Map<String, PlatformSecretEntity> currentSecrets) {
        if (!reference(authority, purpose).equals(revision.reference())) throw conflict("Target secret reference ownership is inconsistent.");
        var secret = currentSecrets == null ? secrets.findById(revision.reference()).orElse(null) : currentSecrets.get(revision.reference());
        if (secret == null) throw conflict("Target authority secret is missing or revoked.");
        if (!authority.getDeploymentId().equals(secret.getDeploymentId()) || !secret.isManagedByPlatform()
            || secret.getScopeType() != PlatformSecretScopeType.DEPLOYMENT_MANAGED
            || secret.getOwnerType() != PlatformSecretOwnerType.PLATFORM_MANAGED) {
            throw conflict("Target authority secret has inconsistent managed ownership.");
        }
        return secret;
    }

    private void generate(RuntimeAuthorityEntity authority, RuntimeAuthorityPurpose purpose,
                            Map<RuntimeAuthorityPurpose, SecretRevision> revisions, Map<RuntimeAuthorityPurpose, String> integrity) {
        byte[] random = new byte[48];
        RANDOM.nextBytes(random);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        String ref = reference(authority, purpose);
        secretService.upsertManagedSecret(ref, value, details(authority, Map.of("purpose", purpose.name(), "owner", "TARGET_RUNTIME")));
        var stored = secrets.findById(ref).orElseThrow(() -> conflict("Target secret persistence did not provide revision evidence."));
        if (stored.getUpdatedAt() == null || !value.equals(stored.getSecretValue())) throw conflict("Target secret persistence is inconsistent.");
        stored.setUpdatedAt(stored.getUpdatedAt().truncatedTo(ChronoUnit.MICROS));
        secrets.saveAndFlush(stored);
        revisions.put(purpose, new SecretRevision(ref, stored.getUpdatedAt().toString()));
        integrity.put(purpose, hash(value));
    }

    private void saveSecrets(RuntimeAuthorityEntity authority, Map<RuntimeAuthorityPurpose, SecretRevision> refs,
                               Map<RuntimeAuthorityPurpose, String> integrity) {
        authority.setSecretRevisionsJson(write(refs));
        authority.setSecretIntegrityJson(write(integrity));
        authority.setUpdatedAt(Instant.now());
        authorities.save(authority);
    }

    private Map<String, String> headers(RuntimeAuthorityBinding binding, String subject, String subjectType, String session,
                                         boolean proxy, List<String> scopes, Duration ttl) {
        Duration lifetime = ttl == null ? Duration.ofMinutes(5) : ttl;
        if (lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new ResponseStatusException(BAD_REQUEST, "Target assertion lifetime must be positive and at most ten minutes.");
        }
        if (scopes == null || scopes.isEmpty() || scopes.stream().anyMatch(s -> s == null || !s.matches("[A-Za-z0-9][A-Za-z0-9:._@/-]{0,159}"))) {
            throw new ResponseStatusException(BAD_REQUEST, "Explicit verified identity scopes are required.");
        }
        var authority = workerAuthority(binding.deploymentId(), binding.targetProfileId());
        var integrity = integrity(authority);
        var currentSecrets = workerSecrets(authority);
        String trustedKey = checkedSecret(authority, TRUSTED_BACKEND_API_KEY, binding.secrets().get(TRUSTED_BACKEND_API_KEY), integrity, currentSecrets).getSecretValue();
        String signingKey = checkedSecret(authority, PRIVATE_ASSERTION_SIGNING_KEY, binding.secrets().get(PRIVATE_ASSERTION_SIGNING_KEY), integrity, currentSecrets).getSecretValue();
        var claims = new RuntimePrivateAssertionClaims(subject, subjectType,
            proxy ? "PLATFORM_PROXY_SESSION" : "PRIVATE_RUNTIME_BACKEND_MEDIATED", proxy ? "PLATFORM_PROXY" : "TRUSTED_BACKEND",
            session, binding.deploymentId(), binding.customerId(), binding.tenantId(), binding.privateIssuer(), Instant.now().plus(lifetime),
            List.of(binding.privateAudience()), scopes.stream().distinct().sorted().toList());
        return Map.of(RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER, trustedKey,
            RuntimePrivateAccessSupport.PRIVATE_AUTHORIZATION_HEADER,
            RuntimePrivateAssertionSigningService.TOKEN_SCHEME + " " + signer.issueAssertionWithSigningKey(claims, signingKey));
    }

    private EnvironmentPlan environment(RuntimeAuthorityBinding binding) {
        var runtime = new LinkedHashMap<String, String>();
        var connector = new LinkedHashMap<String, String>();
        binding.secrets().forEach((purpose, revision) -> {
            String placeholder = "${secret:" + revision.reference() + "}";
            purpose.runtimeEnvironmentNames().forEach(name -> runtime.put(name, placeholder));
            purpose.connectorEnvironmentNames().forEach(name -> connector.put(name, placeholder));
        });
        runtime.put("AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE", "VERIFIED_CONTEXT_REQUIRED");
        runtime.put("AI_FABRIC_RUNTIME_REJECT_CONFLICTING_REQUEST_IDENTITY", "true");
        runtime.put("AI_FABRIC_RUNTIME_REJECT_REQUEST_IDENTITY_WHEN_VERIFIED_CONTEXT_PRESENT", "true");
        runtime.put("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS", binding.privateIssuer());
        runtime.put("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES", binding.privateAudience());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ISSUER", binding.publicIssuer());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_ISSUERS", binding.publicIssuer());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_DEFAULT_AUDIENCE", binding.publicAudience());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_AUDIENCES", binding.publicAudience());
        runtime.put("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", binding.deploymentId());
        runtime.put("AI_FABRIC_RUNTIME_CUSTOMER_ID", binding.customerId());
        runtime.put("AI_FABRIC_RUNTIME_TENANT_ID", binding.tenantId());
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ENABLED", Boolean.toString(binding.anonymousBootstrapEnabled()));
        runtime.put("AI_FABRIC_RUNTIME_AUTHZ_ALLOW_ANONYMOUS_SESSIONS", Boolean.toString(binding.allowAnonymousSessions()));
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ALLOW_MISSING_ORIGIN", "false");
        runtime.put("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ALLOWED_ORIGINS", String.join(",", binding.allowedOrigins()));
        runtime.put("CORS_ALLOWED_ORIGINS", String.join(",", binding.allowedOrigins()));
        if (binding.secrets().containsKey(INTEGRATION_SERVICE_API_KEY)) {
            runtime.put("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_ENABLED", "true");
            runtime.put("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_DEPLOYMENT_ID", binding.deploymentId());
            runtime.put("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_TENANT_ID", binding.tenantId());
        } else runtime.put("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_ENABLED", "false");
        return new EnvironmentPlan(runtime, connector);
    }

    private RuntimeAuthoritySnapshotEntity snapshot(String id, RuntimeAuthorityBinding binding, String releaseId, String fingerprint) {
        var snapshot = new RuntimeAuthoritySnapshotEntity();
        snapshot.setId(id);
        snapshot.setDeploymentId(binding.deploymentId());
        snapshot.setTargetProfileId(binding.targetProfileId());
        snapshot.setVersionId(binding.versionId());
        snapshot.setReleaseId(releaseId);
        snapshot.setBindingJson(write(binding));
        snapshot.setFingerprint(fingerprint);
        snapshot.setCreatedAt(Instant.now());
        return snapshot;
    }

    private Snapshot projection(RuntimeAuthoritySnapshotEntity entity, RuntimeAuthorityBinding binding) {
        return new Snapshot(entity.getId(), entity.getReleaseId(), entity.getFingerprint(), binding);
    }

    private RuntimeAuthoritySnapshotEntity requireSnapshot(String id) {
        return snapshots.findById(required(id)).orElseThrow(() -> conflict("Frozen authority candidate is unavailable."));
    }

    private String reference(RuntimeAuthorityEntity authority, RuntimeAuthorityPurpose purpose) {
        return "MANAGED_RTA_" + purpose.name() + "_" + authority.getId().toUpperCase(java.util.Locale.ROOT);
    }

    private DeploymentReleaseEntity workerRelease(String id) {
        return workerRow(DeploymentReleaseEntity.class, "select * from platform_deployment_releases where id=?",
            () -> releases.findById(id).orElseThrow(() -> conflict("Frozen release is unavailable.")), id);
    }

    private RuntimeAuthorityEntity workerAuthority(String deploymentId, String targetProfileId) {
        return workerRow(RuntimeAuthorityEntity.class,
            "select * from platform_runtime_target_authorities where deployment_id=? and target_profile_id=?",
            () -> authorities.findByDeploymentIdAndTargetProfileId(deploymentId, targetProfileId)
                .orElseThrow(() -> conflict("Explicit target authority has not been generated.")), deploymentId, targetProfileId);
    }

    private Map<String, PlatformSecretEntity> workerSecrets(RuntimeAuthorityEntity authority) {
        if (workerReadback == null) return null;
        // One fresh read per check, never a cached or cross-release collection of credentials.
        var names = new java.util.LinkedHashSet<String>();
        revisions(authority).forEach((purpose, revision) -> {
            if (revision == null || !reference(authority, purpose).equals(revision.reference())
                || !names.add(revision.reference())) throw conflict("Target secret reference ownership is inconsistent.");
        });
        if (names.isEmpty()) throw conflict("Exact frozen worker authority row is unavailable.");
        var placeholders = String.join(",", java.util.Collections.nCopies(names.size(), "?"));
        var rows = workerReadback.query("select * from platform_secrets where name in (" + placeholders + ")",
            BeanPropertyRowMapper.newInstance(PlatformSecretEntity.class), names.toArray());
        var current = new LinkedHashMap<String, PlatformSecretEntity>();
        for (var secret : rows) {
            if (!names.contains(secret.getName()) || current.putIfAbsent(secret.getName(),secret) != null)
                throw conflict("Exact frozen worker authority row is unavailable.");
            // This fresh detached JDBC row bypasses JPA's attribute converter.
            secret.setSecretValue(secretValueConverter.convertToEntityAttribute(secret.getSecretValue()));
        }
        if (current.size() != names.size()) throw conflict("Exact frozen worker authority row is unavailable.");
        return current;
    }

    private <T> T workerRow(Class<T> type, String select, Supplier<T> directFixture, Object... parameters) {
        if (workerReadback == null) {
            // Direct-constructor mock fixtures have no persistence context. A transactional
            // production invocation must never fall back to potentially cached entity reads.
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
                throw conflict("Authoritative worker readback is unavailable.");
            return directFixture.get();
        }
        var rows = workerReadback.query(select, BeanPropertyRowMapper.newInstance(type), parameters);
        if (rows.size() != 1) throw conflict("Exact frozen worker authority row is unavailable.");
        return rows.getFirst();
    }

    private Map<RuntimeAuthorityPurpose, SecretRevision> revisions(RuntimeAuthorityEntity authority) {
        return read(authority.getSecretRevisionsJson(), new TypeReference<EnumMap<RuntimeAuthorityPurpose, SecretRevision>>() { });
    }

    private Map<RuntimeAuthorityPurpose, String> integrity(RuntimeAuthorityEntity authority) {
        return read(authority.getSecretIntegrityJson(), new TypeReference<EnumMap<RuntimeAuthorityPurpose, String>>() { });
    }

    private Map<String, Object> details(RuntimeAuthorityEntity authority, Map<String, ?> extra) {
        var details = new LinkedHashMap<String, Object>();
        details.put("deploymentId", authority.getDeploymentId());
        details.put("targetProfileId", authority.getTargetProfileId());
        details.put("customerId", authority.getCustomerId());
        details.put("tenantId", authority.getTenantId());
        details.put("generation", authority.getGeneration());
        details.putAll(extra);
        return details;
    }

    private void requireOwner(DeploymentEntity deployment, RuntimeAuthorityEntity authority) {
        if (!deployment.getId().equals(authority.getDeploymentId()) || !deployment.getCustomerId().equals(authority.getCustomerId())
            || !deployment.getTenantId().equals(authority.getTenantId())
            || !authority.getId().equals(hash(write(List.of(deployment.getCustomerId(), deployment.getTenantId(),
                deployment.getId(), authority.getTargetProfileId()))))) throw conflict("Target authority owner changed.");
    }

    private void requireActive(RuntimeAuthorityEntity authority) {
        if (!"ACTIVE".equals(authority.getState())) throw conflict("Target authority is revoked; it cannot be silently recreated.");
    }

    private void requireGeneration(RuntimeAuthorityEntity authority, long generation) {
        if (generation != authority.getGeneration()) throw conflict("Target authority generation changed.");
    }

    private void requireProvisioned(DeploymentReleaseEntity release) {
        if (!"ACTIVE".equals(release.getProvisioningStatus()) || !ADMINISTRABLE_RELEASES.contains(release.getStatus())) {
            throw conflict("Explicit release is not provisioned for runtime access.");
        }
    }

    private List<String> origins(List<String> values) {
        if (values == null) throw new ResponseStatusException(BAD_REQUEST, "Reviewed target origins must be explicit, even when empty.");
        return values.stream().map(value -> {
            try {
                URI uri = URI.create(value);
                if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null || !uri.getRawPath().isEmpty()) throw new IllegalArgumentException();
                return uri.toString();
            } catch (Exception ex) { throw new ResponseStatusException(BAD_REQUEST, "Target origins must be exact HTTPS origins without paths or wildcards."); }
        }).distinct().sorted().toList();
    }

    private String required(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > 64) {
            throw new ResponseStatusException(BAD_REQUEST, "Explicit authority identity is required and must not exceed 64 characters.");
        }
        return value;
    }

    private String requiredIdentity(String value) {
        if (value == null || value.isBlank() || value.length() > 256 || value.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(BAD_REQUEST, "Explicit verified subject and session identity are required.");
        }
        return value;
    }

    private String write(Object value) {
        try { return mapper.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(value);
        } catch (Exception ex) { throw conflict("Target authority metadata cannot be encoded."); }
    }

    private <T> T read(String json, Class<T> type) {
        try { return mapper.readValue(json, type);
        } catch (Exception ex) { throw conflict("Stored target authority metadata is invalid."); }
    }

    private <T> T read(String json, TypeReference<T> type) {
        try { return mapper.readValue(json, type);
        } catch (Exception ex) { throw conflict("Stored target authority revision metadata is invalid."); }
    }

    private String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) { throw new IllegalStateException("SHA-256 is unavailable."); }
    }

    private ResponseStatusException conflict(String message) { return new ResponseStatusException(CONFLICT, message); }
}
