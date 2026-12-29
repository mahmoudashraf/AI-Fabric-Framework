package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentReleaseSummary;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.security.PlatformTestSecurity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FleetFirstInstallationTest {
    private final DeploymentTargetProfileService targets = mock(DeploymentTargetProfileService.class);
    private final FleetReleaseTrust trust = mock(FleetReleaseTrust.class);
    private final FleetInspection inspection = mock(FleetInspection.class);
    private final DeploymentRepository brains = mock(DeploymentRepository.class);
    private final DeploymentVersionRepository versions = mock(DeploymentVersionRepository.class);
    private final DeploymentReleaseRepository releases = mock(DeploymentReleaseRepository.class);
    private final DeploymentService deployments = mock(DeploymentService.class);
    private final PlatformAuditService audit = mock(PlatformAuditService.class);
    private final FleetFirstInstallation installer = new FleetFirstInstallation(targets, trust, inspection,
        brains, versions, releases, deployments, audit, new ObjectMapper());
    private final FleetReleaseTrust.Manifest manifest = mock(FleetReleaseTrust.Manifest.class);
    private final FleetReleaseTrust.Signed signed = new FleetReleaseTrust.Signed("manifest", "signature");
    private final FleetReleaseTrust.Signed evidence = new FleetReleaseTrust.Signed("proof", "signature");
    private final FleetFirstInstallation.Prepare preparation = new FleetFirstInstallation.Prepare("dep-12345678", "target", signed);
    private final FleetFirstInstallation.Apply command = new FleetFirstInstallation.Apply(preparation, "version", null, "install-1", evidence);
    private final DeploymentVersionEntity version = new DeploymentVersionEntity();
    private final DeploymentEntity brain = new DeploymentEntity();

    @BeforeEach void setup() {
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        var target = new DeploymentTargetProfileEntity();
        target.setId(preparation.targetId());
        target.setEnvironmentName("staging");
        when(targets.requireActiveProfile(preparation.targetId())).thenReturn(target);
        brain.setId(preparation.deploymentId());
        brain.setEnvironmentName("staging");
        when(brains.findByIdForUpdate(brain.getId())).thenReturn(Optional.of(brain));
        when(trust.release(signed)).thenReturn(manifest);
        when(manifest.service()).thenReturn("ai-fabric-runtime");
        when(manifest.environment()).thenReturn("staging");
        when(manifest.modes()).thenReturn(List.of("EMBEDDED"));
        when(manifest.runtimeArtifact()).thenReturn("artifact");
        when(manifest.framework()).thenReturn("0.8.85");
        when(manifest.runtime()).thenReturn(new FleetReleaseTrust.Image("index", "platform", "runtime"));
        when(inspection.hash(manifest)).thenReturn("scope");
        version.setId("version");
        version.setDeploymentId(brain.getId());
        version.setStatus("PUBLISHED");
        version.setAiFabricFrameworkVersion("0.8.85");
        version.setProviderConfigJson("{\"connectorPlacement\":\"EMBEDDED\",\"aiStateStorageMode\":\"MANAGED_POSTGRES\"}");
        version.setSecurityConfigJson("{\"authzMode\":\"ALLOW_VERIFIED\",\"publicRuntimeBootstrapEnabled\":false}");
        when(versions.findById("version")).thenReturn(Optional.of(version));
    }
    @AfterEach void cleanup() { PlatformTestSecurity.clearAuthentication(); }

    @Test void onlyThePromotedRuntimeAndFreshHostProofCanStartOrdinaryProvisioning() {
        var proof = mock(FleetReleaseTrust.Proof.class);
        when(proof.scopeHash()).thenReturn("scope");
        when(proof.checkDigest()).thenReturn("digest");
        when(trust.proof(evidence, "scope", "INSTALL", "staging", brain.getId(), "target", "version", "runtime",
            Set.of("private-network", "database", "capacity", "rollback"))).thenReturn(proof);
        var result = mock(DeploymentReleaseSummary.class);
        when(result.id()).thenReturn("release");
        when(deployments.applyVersion(brain.getId(), "version", null, "target", "artifact", "install-1")).thenReturn(result);
        assertThat(installer.apply(command)).isSameAs(result);
        verify(inspection).checkRelease(manifest);
        verify(audit).record(eq("FLEET_FIRST_INSTALLATION"), eq("DEPLOYMENT"), eq(brain.getId()), anyMap());
    }

    @Test void noExistingReleaseEvenAFailedOneIsEligibleForFirstInstall() {
        when(releases.findTopByDeploymentIdOrderByCreatedAtDesc(brain.getId())).thenReturn(Optional.of(new DeploymentReleaseEntity()));
        assertThatThrownBy(() -> installer.apply(command)).hasMessageContaining("FIRST_INSTALLATION_ONLY");
        verifyNoInteractions(deployments);
    }

    @Test void refusesWrongTargetPublicOrSeparateVersionAndOldServiceImage() {
        when(manifest.environment()).thenReturn("production");
        assertThatThrownBy(() -> installer.apply(command)).hasMessageContaining("TARGET_CHANGED");
        when(manifest.environment()).thenReturn("staging");
        version.setSecurityConfigJson("{\"authzMode\":\"ALLOW_VERIFIED\",\"publicRuntimeBootstrapEnabled\":true}");
        assertThatThrownBy(() -> installer.apply(command)).hasMessageContaining("CONFIG_INVALID");
        version.setSecurityConfigJson("{\"authzMode\":\"ALLOW_VERIFIED\",\"publicRuntimeBootstrapEnabled\":false}");
        version.setProviderConfigJson("{}");
        assertThatThrownBy(() -> installer.apply(command)).hasMessageContaining("CONFIG_INVALID");
        when(manifest.service()).thenReturn("loomai-configuration-assistant");
        assertThatThrownBy(() -> installer.apply(command)).hasMessageContaining("RUNTIME_REQUIRED");
        verifyNoInteractions(deployments);
    }
}
