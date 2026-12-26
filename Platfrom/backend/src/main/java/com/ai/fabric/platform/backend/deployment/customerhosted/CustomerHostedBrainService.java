package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.authority.*;
import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport;
import com.ai.fabric.platform.backend.security.RuntimePrivateAssertionSigningService;
import com.ai.fabric.platform.backend.security.RuntimePrivateAssertionSigningService.RuntimePrivateAssertionClaims;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedContracts.*;
import static com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedPolicy.*;

@Service
public class CustomerHostedBrainService {
    private final DeploymentRepository deployments;
    private final DeploymentVersionRepository versions;
    private final DeploymentSourceArtifactRepository sources;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentReleaseRepository releases;
    private final DeploymentVerificationRunRepository runs;
    private final DeploymentAccessService access;
    private final DeploymentConfigCompiler compiler;
    private final DeploymentSourceCapabilityManifestService capabilities;
    private final DeploymentBehaviorCatalogService behaviors;
    private final DeploymentRuntimeAuthorityService authority;
    private final PlatformSecretService secrets;
    private final RuntimePrivateAssertionSigningService signer;
    private final CustomerHostedEndpointPolicy endpoints;
    private final CustomerHostedProbeTransport probes;
    private final CustomerHostedBundlePackager packager;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;

    public CustomerHostedBrainService(DeploymentRepository deployments, DeploymentVersionRepository versions,
            DeploymentSourceArtifactRepository sources, DeploymentTargetProfileRepository targets,
            DeploymentReleaseRepository releases, DeploymentVerificationRunRepository runs,
            DeploymentAccessService access, DeploymentConfigCompiler compiler,
            DeploymentSourceCapabilityManifestService capabilities, DeploymentBehaviorCatalogService behaviors,
            DeploymentRuntimeAuthorityService authority, PlatformSecretService secrets,
            RuntimePrivateAssertionSigningService signer, CustomerHostedEndpointPolicy endpoints,
            CustomerHostedProbeTransport probes, CustomerHostedBundlePackager packager,
            PlatformAuditService audit, ObjectMapper mapper) {
        this.deployments=deployments; this.versions=versions; this.sources=sources; this.targets=targets;
        this.releases=releases; this.runs=runs; this.access=access; this.compiler=compiler;
        this.capabilities=capabilities; this.behaviors=behaviors; this.authority=authority; this.secrets=secrets;
        this.signer=signer; this.endpoints=endpoints; this.probes=probes; this.packager=packager; this.audit=audit; this.mapper=mapper;
    }

    @Transactional
    public Preview preview(String brainId, Selection selection) {
        var deployment = deployment(brainId, false);
        var version = version(deployment, selection.versionId());
        var source = source(selection.sourceArtifactId());
        List<Blocker> blockers = new ArrayList<>(blockers(version, mapper));
        try { compatible(version, source); }
        catch (ResponseStatusException invalid) { blockers.add(new Blocker("PUBLISHED_RUNTIME_INCOMPATIBLE", invalid.getReason())); }
        var local = new TreeSet<String>();
        if (blockers.isEmpty()) {
            // Preview is a pure materialization with dummy authority, not key generation or secret resolution.
            try { local.addAll(previewPackage(deployment, version, source).requiredLocalSecrets()); }
            catch (ResponseStatusException invalid) { blockers.add(new Blocker(invalid.getReason(), "A dependency needs an explicit customer-hosted materialization contract.")); }
        }
        return new Preview(blockers.isEmpty(), version.getId(), source.getId(), "CUSTOMER_KEY", List.copyOf(blockers), List.copyOf(local), EXCLUDED_DATA);
    }

    @Transactional
    public TargetSummary register(String brainId, Registration request) {
        var deployment = deployment(brainId, true);
        DeploymentEnvironmentPolicyGuard.requireEnvironmentAllowed(deployment, request.environment());
        if (!request.confirmCustomerManagedCredentials()) throw conflict("CUSTOMER_HOSTED_BYOK_CONFIRMATION_REQUIRED");
        String endpoint = endpoints.normalize(request.runtimeBaseUrl()).toString();
        var origins = normalizeOrigins(request.allowedOrigins());
        var version = version(deployment, request.versionId());
        var source = source(request.sourceArtifactId());
        requireEligible(version, mapper); compatible(version, source);
        // The same operation key may be retried, never repurposed to another endpoint/version/owner.
        String targetId = "ch-" + CustomerHostedBundlePackager.hash(brainId + ":" + request.operationKey()).substring(0,48);
        String requestHash = CustomerHostedBundlePackager.hash(write(List.of(request.name().trim(), request.environment(), endpoint,
            origins, version.getId(), source.getId(), deployment.getCustomerId(), deployment.getTenantId())));
        var existing = targets.findById(targetId);
        if (existing.isPresent()) {
            var context = context(deployment, targetId);
            if (!requestHash.equals(context.metadata().path("requestFingerprint").asText())) throw conflict("CUSTOMER_HOSTED_OPERATION_KEY_REUSED");
            return summary(context);
        }
        Instant now = Instant.now();
        var metadata = mapper.createObjectNode().put("contract", CONTRACT).put("deploymentId", brainId)
            .put("customerId", deployment.getCustomerId()).put("tenantId", deployment.getTenantId())
            .put("targetId", targetId).put("versionId", version.getId()).put("sourceArtifactId", source.getId())
            .put("environment", request.environment()).put("runtimeBaseUrl", endpoint).put("fundingMode", "CUSTOMER_KEY")
            .put("confirmCustomerManagedCredentials", true).put("requestFingerprint", requestHash)
            .put("versionConfigHash", version.getConfigHash()).put("imageRepository", source.getImageRepository())
            .put("imageDigest", source.getImageDigest()).put("capabilityManifestHash", source.getCapabilityManifestHash());
        metadata.set("allowedOrigins", mapper.valueToTree(origins));
        var target = new DeploymentTargetProfileEntity();
        target.setId(targetId); target.setName(request.name().trim()); target.setEnvironmentName(request.environment());
        target.setProviderType(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE); target.setActive(true);
        target.setDefaultForRuntime(false); target.setDefaultForRestartableServices(false); target.setPlatformServicesAllowed(false);
        target.setSourceStrategy("IMAGE_SOURCE"); target.setProviderConfigJson(write(Map.of("customerHosted", metadata)));
        target.setNetworkPolicyJson("{}"); target.setResourceDefaultsJson("{}"); target.setCreatedAt(now); target.setUpdatedAt(now);
        targets.saveAndFlush(target);
        var release = new DeploymentReleaseEntity();
        release.setId("rel-ch-" + UUID.randomUUID()); release.setDeploymentId(brainId); release.setDeploymentVersionId(version.getId());
        release.setTargetProfileId(targetId); release.setProviderType(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE);
        release.setProvisioningTarget(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE.name()); release.setSourceArtifactId(source.getId());
        release.setStatus("CUSTOMER_INSTALLATION_PENDING"); release.setProvisioningStatus("AWAITING_CUSTOMER"); release.setVerificationStatus("NOT_RUN");
        release.setProvisioningDetailsJson(write(Map.of("runtimeBaseUrl", endpoint, "customerHosted", metadata)));
        release.setCreatedAt(now); release.setUpdatedAt(now); release.setAppliedAt(null); releases.saveAndFlush(release);
        var candidate = authority.freezeCandidateForAuthorizedApply(brainId, targetId, version.getId(), origins);
        var snapshot = authority.freezeReleaseForAuthorizedApply(brainId, targetId, release.getId(), candidate.snapshotId(), candidate.fingerprint());
        release.setRuntimeAuthoritySnapshotId(snapshot.snapshotId()); release.setRuntimeAuthorityFingerprint(snapshot.fingerprint());
        releases.saveAndFlush(release);
        var context = new Context(deployment, version, source, target, release, metadata);
        // Any unsupported symbol fails the transaction, leaving no half-registered target.
        materialize(context, snapshot.binding());
        audit.record("CUSTOMER_HOSTED_TARGET_REGISTERED", "DEPLOYMENT_RELEASE", release.getId(),
            Map.of("deploymentId", brainId, "targetId", targetId, "versionId", version.getId(), "fundingMode", "CUSTOMER_KEY"));
        return summary(context);
    }

    @Transactional
    public List<TargetSummary> list(String brainId) {
        var deployment = deployment(brainId, false);
        return releases.findByDeploymentIdOrderByCreatedAtDesc(brainId).stream()
            .filter(r -> r.getProviderType() == DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE)
            .map(r -> summary(context(deployment, r.getTargetProfileId()))).toList();
    }
    @Transactional
    public TargetSummary get(String brainId, String targetId) { return summary(context(deployment(brainId, false), targetId)); }

    @Transactional
    public byte[] bundle(String brainId, String targetId) {
        var context = context(deployment(brainId, false), targetId);
        var frozen = authority.requireReleaseUnchangedForRead(context.deployment(), context.version(), context.release());
        return materialize(context, frozen.binding()).zip();
    }

    @Transactional
    public String credentials(String brainId, String targetId, Confirmation confirmation) {
        if (!confirmation.confirm()) throw conflict("CUSTOMER_HOSTED_CREDENTIAL_CONFIRMATION_REQUIRED");
        var context = context(deployment(brainId, true), targetId);
        var frozen = authority.requireReleaseUnchangedForRead(context.deployment(), context.version(), context.release());
        var values = new TreeMap<String, String>();
        frozen.binding().secrets().forEach((purpose, revision) -> {
            String value = secrets.resolveSecretForDeployment(revision.reference(), brainId, targetId);
            if (value == null || !value.matches("[A-Za-z0-9_+=/.-]{24,8192}")) throw conflict("CUSTOMER_HOSTED_AUTHORITY_CREDENTIAL_INVALID");
            purpose.runtimeEnvironmentNames().forEach(name -> values.put(name, value));
            purpose.connectorEnvironmentNames().forEach(name -> values.put(name, value));
        });
        var result = new StringBuilder("# Target-scoped authority only. Keep private; not provider funding.\n")
            .append("# Binding: ").append(context.release().getRuntimeAuthorityFingerprint()).append('\n');
        values.forEach((name, value) -> result.append(name).append("='").append(value).append("'\n"));
        audit.record("CUSTOMER_HOSTED_AUTHORITY_CREDENTIALS_RETRIEVED", "DEPLOYMENT_RELEASE", context.release().getId(),
            Map.of("deploymentId", brainId, "targetId", targetId));
        return result.toString();
    }

    @Transactional
    public TargetSummary verify(String brainId, String targetId) {
        var context = context(deployment(brainId, true), targetId);
        var frozen = authority.requireReleaseUnchangedForRead(context.deployment(), context.version(), context.release());
        var checks = new ArrayList<Check>();
        try {
            var health = probes.get(context.metadata().path("runtimeBaseUrl").asText(), "/actuator/health/readiness", Map.of());
            require("UP".equals(health.path("status").asText()), "RUNTIME_NOT_READY");
            checks.add(Check.passed("RUNTIME_READY", "Runtime readiness is UP."));
            String nonce = "install-" + UUID.randomUUID();
            var binding = frozen.binding();
            String signKey = secrets.resolveSecretForDeployment(binding.secrets().get(RuntimeAuthorityPurpose.PRIVATE_ASSERTION_SIGNING_KEY).reference(), brainId, targetId);
            String apiKey = secrets.resolveSecretForDeployment(binding.secrets().get(RuntimeAuthorityPurpose.TRUSTED_BACKEND_API_KEY).reference(), brainId, targetId);
            var claims = new RuntimePrivateAssertionClaims(nonce, "TRUSTED_BACKEND", "PRIVATE_RUNTIME_BACKEND_MEDIATED", "TRUSTED_BACKEND", nonce,
                brainId, binding.customerId(), binding.tenantId(), binding.privateIssuer(), Instant.now().plusSeconds(60),
                List.of(binding.privateAudience()), List.of("runtime:admin:overview", "chat:query"));
            var headers = Map.of(RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER, apiKey,
                RuntimePrivateAssertionSigningService.AUTHORIZATION_HEADER, "Bearer " + signer.issueAssertionWithSigningKey(claims, signKey));
            String base = context.metadata().path("runtimeBaseUrl").asText();
            var overview = probes.get(base, "/api/admin/overview", headers);
            requireOverview(context, binding, overview);
            checks.add(Check.passed("PUBLISHED_RUNTIME_MATCH", "Published version, runtime capability and target authority readbacks match."));
            var identity = probes.get(base, "/api/chat/me/auth-context", headers);
            require(nonce.equals(identity.path("subjectId").asText()) && nonce.equals(identity.path("sessionId").asText())
                && brainId.equals(identity.path("deploymentId").asText()) && binding.customerId().equals(identity.path("customerId").asText())
                && binding.tenantId().equals(identity.path("tenantId").asText()) && binding.privateIssuer().equals(identity.path("issuer").asText())
                && identity.path("audiences").equals(mapper.valueToTree(List.of(binding.privateAudience()))), "SIGNED_TARGET_IDENTITY_MISMATCH");
            checks.add(Check.passed("SIGNED_TARGET_IDENTITY_MATCH", "Fresh signed identity resolves to this customer, tenant and target authority."));
            for (boolean foreignCustomer : List.of(true, false)) {
                String foreignId = "foreign-" + UUID.randomUUID();
                var foreignClaims = new RuntimePrivateAssertionClaims(nonce, "TRUSTED_BACKEND", "PRIVATE_RUNTIME_BACKEND_MEDIATED", "TRUSTED_BACKEND", nonce,
                    foreignCustomer ? brainId : foreignId, foreignCustomer ? foreignId : binding.customerId(), binding.tenantId(),
                    binding.privateIssuer(), Instant.now().plusSeconds(60), List.of(binding.privateAudience()), List.of("runtime:admin:overview", "chat:query"));
                var foreignHeaders = Map.of(RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER, apiKey,
                    RuntimePrivateAssertionSigningService.AUTHORIZATION_HEADER, "Bearer " + signer.issueAssertionWithSigningKey(foreignClaims, signKey));
                String code = foreignCustomer ? "FOREIGN_CUSTOMER_IDENTITY_NOT_REJECTED" : "FOREIGN_BRAIN_IDENTITY_NOT_REJECTED";
                if (!probes.rejectsForeignIdentity(base, foreignHeaders)) {
                    checks.add(Check.blocked(code, "Runtime must return 401 or 403 for a validly signed foreign identity; install a target-binding-qualified image."));
                    throw conflict(code);
                }
                checks.add(Check.passed(foreignCustomer ? "FOREIGN_CUSTOMER_IDENTITY_REJECTED" : "FOREIGN_BRAIN_IDENTITY_REJECTED",
                    "Runtime rejected the validly signed foreign identity with 401 or 403."));
            }
        } catch (ResponseStatusException invalid) {
            checks.add(Check.blocked("INSTALLATION_CHECK_FAILED", "Runtime check failed; confirm endpoint, local configuration and the separately downloaded target credentials."));
        }
        boolean passed = checks.stream().allMatch(c -> "PASSED".equals(c.status()));
        Instant now = Instant.now();
        var run = new DeploymentVerificationRunEntity();
        run.setId("ver-ch-" + UUID.randomUUID()); run.setDeploymentId(brainId); run.setReleaseId(context.release().getId());
        run.setDeploymentVersionId(context.version().getId()); run.setVerificationType("CUSTOMER_HOSTED_READ_ONLY");
        run.setStatus(passed ? "PASSED" : "FAILED"); run.setSummaryMessage(passed ? "Customer-hosted installation verified; inference was not invoked." : "Customer-hosted installation check failed.");
        run.setChecksJson(write(checks.stream().map(check -> Map.of("name", check.code().toLowerCase(Locale.ROOT),
            "message", check.message(), "status", "PASSED".equals(check.status()) ? "PASSED" : "FAILED")).toList()));
        run.setCreatedAt(now); run.setCompletedAt(now); runs.save(run);
        var release = context.release();
        var details = (ObjectNode) tree(release.getProvisioningDetailsJson(), mapper);
        details.set("customerHostedChecks", mapper.valueToTree(checks));
        if (passed) details.put("customerHostedVerifiedAt", now.toString()); else details.remove("customerHostedVerifiedAt");
        release.setProvisioningDetailsJson(write(details)); release.setVerificationRunId(run.getId());
        release.setVerificationStatus(passed ? "PASSED" : "FAILED");
        release.setProvisioningStatus(passed ? "ACTIVE" : "AWAITING_CUSTOMER");
        release.setStatus(passed ? "APPLIED_VERIFIED" : "CUSTOMER_INSTALLATION_CHECK_FAILED"); release.setUpdatedAt(now);
        if (passed && release.getAppliedAt() == null) release.setAppliedAt(now);
        releases.save(release);
        audit.record("CUSTOMER_HOSTED_INSTALLATION_CHECKED", "DEPLOYMENT_RELEASE", release.getId(),
            Map.of("deploymentId", brainId, "targetId", targetId, "status", run.getStatus()));
        return summary(context);
    }

    private void requireOverview(Context context, RuntimeAuthorityBinding binding, JsonNode overview) {
        JsonNode manifest = tree(context.version().getManifestJson(), mapper);
        JsonNode auth = overview.path("auth");
        require(overview.path("success").asBoolean()
            && context.version().getId().equals(overview.path("deploymentVersionId").asText())
            && context.version().getAiFabricFrameworkVersion().equals(overview.path("aiFabricFrameworkVersion").asText())
            && context.version().getEntityConfigContractVersion().equals(overview.path("entityConfigContractVersion").asText())
            && manifest.path("entityConfigHash").asText().equals(overview.path("entityConfigHash").asText())
            && manifest.path("compositionHash").asText().equals(overview.path("deploymentBehavior").path("compositionHash").asText())
            && context.source().getCapabilityManifestHash().equals(overview.path("runtimeCapabilityManifestHash").asText())
            && auth.path("verifiedContextRequired").asBoolean()
            && auth.path("rejectConflictingRequestIdentity").asBoolean()
            && auth.path("rejectRequestIdentityWhenVerifiedContextPresent").asBoolean()
            && binding.publicIssuer().equals(auth.path("publicTokenIssuer").asText())
            && binding.publicAudience().equals(auth.path("publicDefaultAudience").asText())
            && auth.path("privateAssertionAcceptedIssuers").equals(mapper.valueToTree(List.of(binding.privateIssuer())))
            && auth.path("privateAssertionAcceptedAudiences").equals(mapper.valueToTree(List.of(binding.privateAudience()))), "PUBLISHED_RUNTIME_OR_AUTHORITY_MISMATCH");
    }
    private CustomerHostedBundlePackager.PackageContents materialize(Context context, RuntimeAuthorityBinding binding) {
        var env = authority.releaseEnvironmentPlanForProvisioning(context.deployment(), context.version(), context.release());
        return packager.materialize(context.deployment(), context.version(), context.release(), context.source(), binding, env);
    }
    private CustomerHostedBundlePackager.PackageContents previewPackage(DeploymentEntity deployment, DeploymentVersionEntity version, DeploymentSourceArtifactEntity source) {
        var release = new DeploymentReleaseEntity(); release.setId("preview"); release.setTargetProfileId("preview");
        release.setRuntimeAuthorityFingerprint("preview"); release.setProvisioningDetailsJson("{}");
        var binding = new RuntimeAuthorityBinding(deployment.getCustomerId(), deployment.getTenantId(), deployment.getId(), "preview", version.getId(),
            version.getConfigHash(), 1, "preview-private", "preview-private", "preview-public", "preview-public", false, false, List.of(), Map.of());
        var env = new LinkedHashMap<String,String>();
        for (var purpose : RuntimeAuthorityPurpose.values()) for (String name : purpose.runtimeEnvironmentNames()) env.put(name, "${secret:PREVIEW_TARGET_AUTHORITY}");
        var connector = new LinkedHashMap<String,String>();
        for (var purpose : RuntimeAuthorityPurpose.values()) for (String name : purpose.connectorEnvironmentNames()) connector.put(name, "${secret:PREVIEW_TARGET_AUTHORITY}");
        return packager.materialize(deployment, version, release, source, binding, new RuntimeAuthorityBinding.EnvironmentPlan(env, connector));
    }
    private Context context(DeploymentEntity deployment, String targetId) {
        var target = targets.findById(targetId).filter(t -> t.getProviderType() == DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE)
            .orElseThrow(this::notFound);
        var release = releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(deployment.getId(), targetId).stream().findFirst().orElseThrow(this::notFound);
        customerKeyRelease(deployment, release, mapper);
        JsonNode metadata = tree(release.getProvisioningDetailsJson(), mapper).path("customerHosted");
        require(metadata.equals(tree(target.getProviderConfigJson(), mapper).path("customerHosted")), "CUSTOMER_HOSTED_TARGET_BINDING_CHANGED");
        require(target.isActive(), "CUSTOMER_HOSTED_TARGET_INACTIVE");
        DeploymentEnvironmentPolicyGuard.requireEnvironmentAllowed(deployment, target.getEnvironmentName());
        var version = version(deployment, release.getDeploymentVersionId()); var source = source(release.getSourceArtifactId());
        require(version.getConfigHash().equals(metadata.path("versionConfigHash").asText())
            && source.getImageRepository().equals(metadata.path("imageRepository").asText())
            && source.getImageDigest().equals(metadata.path("imageDigest").asText())
            && source.getCapabilityManifestHash().equals(metadata.path("capabilityManifestHash").asText()), "CUSTOMER_HOSTED_RELEASE_SELECTION_CHANGED");
        return new Context(deployment, version, source, target, release, metadata);
    }
    private TargetSummary summary(Context context) {
        var release = context.release(); var details = tree(release.getProvisioningDetailsJson(), mapper);
        List<Check> checks = new ArrayList<>();
        for (var check : details.path("customerHostedChecks")) checks.add(new Check(check.path("code").asText(), check.path("message").asText(), check.path("status").asText()));
        boolean verified = "APPLIED_VERIFIED".equals(release.getStatus()) && "PASSED".equals(release.getVerificationStatus());
        if (checks.isEmpty()) checks.add(Check.blocked("HOST_NOT_DEPLOYED", "Install the bundle on the registered customer host, then verify."));
        var local = materialize(context, authority.requireReleaseUnchangedForRead(context.deployment(), context.version(), release).binding()).requiredLocalSecrets();
        return new TargetSummary(context.target().getId(), release.getId(), context.deployment().getId(), context.version().getId(),
            context.source().getId(), context.target().getEnvironmentName(), context.target().getName(), context.metadata().path("runtimeBaseUrl").asText(),
            "CUSTOMER_KEY", verified ? "VERIFIED" : "FAILED".equals(release.getVerificationStatus()) ? "VERIFICATION_FAILED" : "HOST_NOT_DEPLOYED",
            verified, List.copyOf(checks), local, release.getCreatedAt(), details.hasNonNull("customerHostedVerifiedAt") ? Instant.parse(details.path("customerHostedVerifiedAt").asText()) : null);
    }
    private DeploymentEntity deployment(String id, boolean lock) {
        var found = (lock ? deployments.findByIdForUpdate(id) : deployments.findById(id)).orElseThrow(this::notFound);
        access.requireDeploymentAdminAccess(found);
        if (found.getCustomerId() == null || found.getTenantId() == null || "ARCHIVED".equals(found.getStatus())) throw conflict("CUSTOMER_HOSTED_ACTIVE_OWNER_REQUIRED");
        return found;
    }
    private DeploymentVersionEntity version(DeploymentEntity deployment, String id) {
        return versions.findById(id).filter(v -> deployment.getId().equals(v.getDeploymentId()) && "PUBLISHED".equals(v.getStatus())).orElseThrow(this::notFound);
    }
    private DeploymentSourceArtifactEntity source(String id) { return sources.findById(id).orElseThrow(this::notFound); }
    private void compatible(DeploymentVersionEntity version, DeploymentSourceArtifactEntity source) {
        compiler.requireRuntimeArtifactCompatible(version);
        require("RUNTIME".equals(source.getArtifactRole()) && source.getPromotedAt() != null
            && source.getImageRepository() != null && source.getImageRepository().matches("[a-z0-9][a-z0-9./_-]+")
            && source.getImageDigest() != null && source.getImageDigest().matches("sha256:[a-f0-9]{64}"), "CUSTOMER_HOSTED_PROMOTED_IMMUTABLE_RUNTIME_REQUIRED");
        var normalized = capabilities.normalize(capabilities.read(source.getCapabilityManifestJson()));
        require(normalized.hash().equals(source.getCapabilityManifestHash())
            && version.getAiFabricFrameworkVersion().equals(normalized.manifest().path("aiFabricVersion").asText()), "CUSTOMER_HOSTED_SOURCE_MANIFEST_CHANGED");
        capabilities.requireSupports(normalized.manifest(), behaviors.releaseRequirements(tree(version.getBehaviorConfigJson(), mapper)));
    }
    private List<String> normalizeOrigins(List<String> values) {
        if (values == null || values.size() > 32) throw conflict("CUSTOMER_HOSTED_ORIGINS_INVALID");
        return values.stream().map(value -> {
            try {
                var uri = java.net.URI.create(value);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getQuery() != null || uri.getFragment() != null || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))
                    || uri.getPort() == 0 || uri.getPort() > 65535) throw new IllegalArgumentException();
                int port = uri.getPort();
                return "https://" + uri.getHost().toLowerCase(Locale.ROOT) + (port == -1 || port == 443 ? "" : ":" + port);
            } catch (Exception invalid) { throw conflict("CUSTOMER_HOSTED_ORIGINS_INVALID"); }
        }).distinct().sorted().toList();
    }
    private void require(boolean condition, String code) { if (!condition) throw conflict(code); }
    private String write(Object value) {
        try { return mapper.writeValueAsString(value); } catch (Exception invalid) { throw new IllegalStateException(invalid); }
    }
    private ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer-hosted Brain selection not found."); }
    private record Context(DeploymentEntity deployment, DeploymentVersionEntity version, DeploymentSourceArtifactEntity source,
                           DeploymentTargetProfileEntity target, DeploymentReleaseEntity release, JsonNode metadata) { }
}
