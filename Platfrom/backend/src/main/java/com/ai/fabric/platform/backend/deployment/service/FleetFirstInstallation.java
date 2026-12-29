package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.model.DeploymentReleaseSummary;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** A new Brain has no predecessor to drain. Use Fleet's release and host evidence, then the
 * ordinary apply queue. All replacements (including retries after a failed release) stay in Fleet. */
@Service
@RequiredArgsConstructor
public class FleetFirstInstallation {
    public record Prepare(String deploymentId, String targetId, Signed release) {}
    public record Apply(Prepare preparation, String versionId, String approvalId, String operationKey, Signed proof) {}

    private final DeploymentTargetProfileService targets;
    private final FleetReleaseTrust trust;
    private final FleetInspection inspection;
    private final DeploymentRepository brains;
    private final DeploymentVersionRepository versions;
    private final DeploymentReleaseRepository releases;
    private final DeploymentService deployments;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;

    private Manifest reviewed(Prepare request) {
        FleetInventory.actor();
        require(request != null && request.deploymentId() != null && request.targetId() != null,
            "FLEET_INSTALLATION_TARGET_CHANGED");
        var manifest = trust.release(request.release());
        require("ai-fabric-runtime".equals(manifest.service()) && manifest.modes().contains("EMBEDDED"),
            "FLEET_INSTALLATION_RUNTIME_REQUIRED");
        inspection.checkRelease(manifest);
        var target = targets.requireActiveProfile(request.targetId());
        require(request.targetId().equals(target.getId()) && manifest.environment().equals(target.getEnvironmentName()),
            "FLEET_INSTALLATION_TARGET_CHANGED");
        return manifest;
    }

    @Transactional
    public DeploymentReleaseSummary apply(Apply command) {
        require(command != null && command.versionId() != null && command.operationKey() != null
            && command.operationKey().matches("[a-zA-Z0-9_-]{8,64}"), "FLEET_INSTALLATION_REVIEW_REQUIRED");
        var request = command.preparation();
        var manifest = reviewed(request);
        var brain = brains.findByIdForUpdate(request.deploymentId()).orElseThrow(() -> denied("FLEET_BRAIN_REQUIRED"));
        require(manifest.environment().equals(brain.getEnvironmentName())
            && brain.getActiveVersionId() == null
            && releases.findTopByDeploymentIdOrderByCreatedAtDesc(brain.getId()).isEmpty(),
            "FLEET_FIRST_INSTALLATION_ONLY");
        var version = versions.findById(command.versionId()).orElseThrow(() -> denied("FLEET_PUBLICATION_REQUIRED"));
        require(brain.getId().equals(version.getDeploymentId()) && "PUBLISHED".equals(version.getStatus())
            && manifest.framework().equals(version.getAiFabricFrameworkVersion()), "FLEET_PUBLICATION_DRIFT");
        try {
            var provider = mapper.readTree(version.getProviderConfigJson());
            var security = mapper.readTree(version.getSecurityConfigJson());
            require(ConnectorPlacement.from(provider) == ConnectorPlacement.EMBEDDED
                && "MANAGED_POSTGRES".equals(provider.path("aiStateStorageMode").asText())
                && ManagedDeploymentProfileCatalog.connectorApiKeyEnabled(security)
                && "ALLOW_VERIFIED".equals(security.path("authzMode").asText())
                && !security.path("publicRuntimeBootstrapEnabled").asBoolean(true), "FLEET_INSTALLATION_CONFIG_INVALID");
        } catch (java.io.IOException | IllegalArgumentException malformed) {
            throw denied("FLEET_INSTALLATION_CONFIG_INVALID");
        }
        var proof = trust.proof(command.proof(), inspection.hash(manifest), "INSTALL", manifest.environment(),
            brain.getId(), request.targetId(), version.getId(), manifest.runtime().imageId(),
            Set.of("private-network", "database", "capacity", "rollback"));
        var release = deployments.applyVersion(brain.getId(), version.getId(), command.approvalId(),
            request.targetId(), manifest.runtimeArtifact(), command.operationKey());
        audit.record("FLEET_FIRST_INSTALLATION", "DEPLOYMENT", brain.getId(), Map.of(
            "targetProfileId", request.targetId(), "versionId", version.getId(), "releaseId", release.id(),
            "manifest", proof.scopeHash(), "hostEvidence", proof.checkDigest()));
        return release;
    }
}
