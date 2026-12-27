package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FleetEmbeddedContinuationTest {
    private static final String CAMPAIGN = "fleet-11111111-2222-3333-4444-555555555555";
    private static final String DIGEST = "a".repeat(64);
    private final ObjectMapper mapper = new ObjectMapper();
    private final FleetLedger ledger = mock(FleetLedger.class);
    private final DeploymentReleaseRepository releases = mock(DeploymentReleaseRepository.class);
    private final DeploymentProviderResourceHandleRepository handles = mock(DeploymentProviderResourceHandleRepository.class);
    private final FleetEmbeddedContinuation service = new FleetEmbeddedContinuation(ledger, releases, handles, mapper);
    private final DeploymentProviderResourceHandleEntity handle = new DeploymentProviderResourceHandleEntity();
    private final DeploymentReleaseEntity release = new DeploymentReleaseEntity();

    @BeforeEach
    void converted() {
        handle.setId("handle");
        handle.setReleaseId("rel");
        handle.setDeploymentId("brain");
        handle.setTargetProfileId("worker");
        handle.setProviderType(DeploymentProviderType.COOLIFY);
        handle.setResourceKind("APPLICATION");
        handle.setProviderResourceUuid("app");
        var metadata = mapper.createObjectNode().put("fleetPlacement", CAMPAIGN)
            .put("connectorPlacement", "EMBEDDED").put("connectorContract", ConnectorPlacement.CAPABILITY);
        handle.setMetadataJson(metadata.toString());
        when(handles.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            "brain", "worker", "APPLICATION")).thenReturn(Optional.of(handle));
        release.setId("rel");
        release.setDeploymentId("brain");
        release.setTargetProfileId("worker");
        release.setDeploymentVersionId("version");
        release.setSourceArtifactId("image");
        release.setProviderType(DeploymentProviderType.COOLIFY);
        release.setProviderResourceHandleId("handle");
        release.setStatus("APPLIED_VERIFIED");
        release.setVerificationStatus("PASSED");
        release.setProvisioningStatus("ACTIVE");
        metadata.put("runtimeApplicationUuid", "app").putObject("fleetPlacement").put("campaign", CAMPAIGN)
            .put("releaseId", "rel").put("versionId", "version").put("artifactId", "image")
            .put("targetId", "worker").put("evidence", "sha256:" + DIGEST);
        release.setProvisioningDetailsJson(metadata.toString());
        when(releases.findById("rel")).thenReturn(Optional.of(release));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain", "worker"))
            .thenReturn(List.of(release));
        when(ledger.read(CAMPAIGN, false)).thenReturn(report("VERIFIED", DIGEST));
    }

    private FleetLedger.Report report(String status, String digest) {
        return new FleetLedger.Report(
            new FleetLedger.Campaign(CAMPAIGN, null, null, "staging", status, 3, "operator", "operator", null), null,
            List.of(new FleetLedger.Item("item", "brain", "worker", "rel", "version", "image", null, null,
                null, null, null, null, null, FleetPlacement.MODE, null, "VERIFIED", null)),
            List.of(new FleetLedger.Evidence(3, "item", "operator", "EMBED_VERIFY", "VERIFIED", digest,
                null, 1, null, null, null)));
    }

    private FleetEmbeddedContinuation.Pin check() {
        return FleetEmbeddedContinuation.checkTarget(service, "brain", "worker", mapper.createObjectNode(), "next");
    }

    @Test
    void keepsConvertedCapacityOnlyOnSameApplication() {
        var pin = check();
        pin.check(handle);
        var settings = pin.settings(new CoolifyApplicationRuntimeSettings(5, 10, 4, 60, "1g","1g","512m","1", ""));
        assertThat(settings).isEqualTo(new CoolifyApplicationRuntimeSettings(5, 10, 4, 60,
            "1280m", "1280m", "640m", "1", ""));
        handle.setProviderResourceUuid("another");
        assertThatThrownBy(() -> pin.check(handle)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> pin.check(null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(this::check).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void cannotOverrideDenialAbsenceOrMissingImage() {
        var defaults = mapper.createObjectNode();
        assertThatThrownBy(() -> FleetEmbeddedContinuation.checkTarget(service, "brain", "other", defaults, "next"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> FleetEmbeddedContinuation.checkTarget(service, "brain", "worker", defaults, null))
            .isInstanceOf(ResponseStatusException.class);
        defaults.put("allowEmbeddedConnector", false);
        assertThatThrownBy(() -> FleetEmbeddedContinuation.checkTarget(service, "brain", "worker", defaults, "next"))
            .isInstanceOf(ResponseStatusException.class);
        defaults.put("allowEmbeddedConnector", true);
        assertThat(FleetEmbeddedContinuation.checkTarget(service,"brain","worker",defaults,"next")).isNull();
        verifyNoInteractions(ledger);
    }

    @Test
    void rejectsStaleEvidenceOrUnverifiedConversion() {
        when(ledger.read(CAMPAIGN, false)).thenReturn(report("VERIFIED", "b".repeat(64)), report("ROLLED_BACK", DIGEST));
        assertThatThrownBy(this::check).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(this::check).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void doesNotTreatFailedOrSupersededReleaseAsAuthority() {
        handle.setReleaseId("other");
        assertThatThrownBy(this::check).isInstanceOf(ResponseStatusException.class);
        handle.setReleaseId("rel");
        release.setVerificationStatus("FAILED");
        assertThatThrownBy(this::check).isInstanceOf(ResponseStatusException.class);
    }
}
