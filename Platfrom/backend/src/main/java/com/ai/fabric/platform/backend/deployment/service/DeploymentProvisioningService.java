package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import org.springframework.stereotype.Service;

@Service
public class DeploymentProvisioningService {

    private final DeploymentTargetProfileService targetProfileService;
    private final DeploymentProviderRegistry providerRegistry;
    private final DeploymentConfigCompiler deploymentConfigCompiler;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ProductionRecoveryReview productionRecovery;
    @org.springframework.beans.factory.annotation.Autowired
    private FleetRollback fleetRollback;
    @org.springframework.beans.factory.annotation.Autowired
    private FleetLedger fleetLedger;

    public DeploymentProvisioningService(DeploymentTargetProfileService targetProfileService,
                                         DeploymentProviderRegistry providerRegistry,
                                         DeploymentConfigCompiler deploymentConfigCompiler) {
        this.targetProfileService = targetProfileService;
        this.providerRegistry = providerRegistry;
        this.deploymentConfigCompiler = deploymentConfigCompiler;
    }

    public ProvisioningResult provision(DeploymentEntity deployment,
                                        DeploymentVersionEntity version,
                                        DeploymentReleaseEntity release,
                                        ProvisioningProgressTracker progressTracker) {
        boolean reviewed = productionRecovery != null && productionRecovery.destination().equals(release.getTargetProfileId());
        boolean handover = reviewed && productionRecovery.fleetCandidateForDispatch(deployment.getId());
        DeploymentTargetProfileEntity targetProfile = handover ? targetProfileService.resolveForRelease(release) : null;
        if (handover) {
            boolean rollback = !java.util.Objects.equals(deploymentConfigCompiler.frameworkVersion(),version.getAiFabricFrameworkVersion());
            var approval = fleetLedger.handover(deployment.getId(),release.getTargetProfileId(),version.getId(),
                release.getSourceArtifactId(),null,release.getId(),rollback);
            var manifest = approval.manifest();
            FleetReleaseTrust.require(deployment.getId().equals(release.getDeploymentId())
                && deployment.getId().equals(version.getDeploymentId()) && version.getId().equals(release.getDeploymentVersionId())
                && manifest.framework().equals(deploymentConfigCompiler.frameworkVersion()),"FLEET_RECOVERY_SCOPE_DRIFT");
            productionRecovery.requireFleet(deployment,targetProfile,approval.item().sourceRelease(),
                manifest.runtimeArtifact(),manifest.runtime().index(),manifest.framework());
            productionRecovery.requireFleetHandover(approval,version,release);
        }
        if ((!reviewed || handover) && fleetRollback != null
            && !java.util.Objects.equals(deploymentConfigCompiler.frameworkVersion(),version.getAiFabricFrameworkVersion()))
            deploymentConfigCompiler.requireFleetRollbackDispatch(deployment,version,release,fleetRollback);
        else if (!reviewed || handover) deploymentConfigCompiler.requireRuntimeArtifactCompatible(version);
        if (!handover) targetProfile = targetProfileService.resolveForRelease(release);
        if (reviewed && !handover) deploymentConfigCompiler.requireRetainedArtifactCompatible(version,
            productionRecovery.requireDispatch(deployment, version, release, targetProfile));
        DeploymentEnvironmentPolicyGuard.requireAllowed(deployment, targetProfile);
        targetProfileService.applyProfileToRelease(release, targetProfile);
        return providerRegistry.require(targetProfile.getProviderType())
            .provision(
                deployment,
                version,
                release,
                progressTracker == null ? ProvisioningProgressTracker.noop() : progressTracker
            );
    }

    public String selectedTarget() {
        return selectedTargetProfile().getProviderType().legacyTarget();
    }

    public DeploymentTargetProfileEntity selectedTargetProfile() {
        return targetProfileService.resolveDefaultRuntimeProfile();
    }

    public DeploymentTargetProfileEntity selectedTargetProfile(String targetProfileId) {
        return targetProfileService.resolveForRequest(targetProfileId);
    }
}
