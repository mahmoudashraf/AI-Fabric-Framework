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
    void forceStopRecognizesOnlyTheMatchingManagedDatabaseMode() {
        var config = mapper.createObjectNode();
        var details = mapper.createObjectNode().put("runtimeDatabaseMode","COOLIFY_POSTGRES");
        assertThat(FleetInspection.managedWriter(config,details)).isTrue();
        details.put("runtimeDatabaseMode","MANAGED_POSTGRES");
        assertThat(FleetInspection.managedWriter(config,details)).isFalse();
        config.put("aiStateStorageMode","MANAGED_POSTGRES");
        assertThat(FleetInspection.managedWriter(config,details)).isTrue();
        config.put("aiStateStorageMode","CUSTOMER_POSTGRES");
        for (var mode : java.util.List.of("MANAGED_POSTGRES","CUSTOMER_POSTGRES","COOLIFY_POSTGRES","")) {
            details.put("runtimeDatabaseMode",mode);
            assertThat(FleetInspection.managedWriter(config,details)).isFalse();
        }
    }

    @Test
    void keepsTheConvertedPlacementOnlyForTheClaimedReplacement() {
        var next = new DeploymentReleaseEntity();
        next.setId("new");
        next.setDeploymentId("brain");
        next.setTargetProfileId("worker");
        next.setDeploymentVersionId("v2");
        next.setSourceArtifactId("artifact");
        var defaults = mapper.createObjectNode();
        assertThat(service.carryForward(next,handle,defaults)).isNull();
        when(ledger.embeddedDispatch("brain","worker","rel","new","v2","artifact")).thenReturn(true);
        var pin = service.carryForward(next,handle,defaults);
        assertThat(pin).isEqualTo(check());
        var details = mapper.createObjectNode().put("runtimeApplicationUuid","app")
            .put("runtimeProviderResourceHandleId","handle").put("connectorPlacement","EMBEDDED")
            .put("sourceArtifactId","artifact")
            .put("connectorContract",ConnectorPlacement.CAPABILITY);
        pin.recordContinuation(details,next);
        assertThat(details.has("fleetPlacement")).isFalse();
        next.setProvisioningDetailsJson(details.toString());
        var published = mapper.createObjectNode().put("connectorPlacement","SEPARATE");
        assertThat(FleetPlacement.effective(next,published,mapper)).isEqualTo(ConnectorPlacement.EMBEDDED);
        assertThat(ConnectorPlacement.from(published)).isEqualTo(ConnectorPlacement.SEPARATE);
        next.setId("wrong");
        assertThatThrownBy(()->FleetPlacement.effective(next,published,mapper)).hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        next.setId("new");
        assertThatThrownBy(()->pin.recordContinuation(details.put("runtimeApplicationUuid","other"),next))
            .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        assertThatThrownBy(()->service.carryForward(next,handle,defaults.put("allowEmbeddedConnector",false)))
            .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        when(ledger.read(CAMPAIGN,false)).thenReturn(report("ROLLED_BACK",DIGEST));
        assertThatThrownBy(()->service.carryForward(next,handle,mapper.createObjectNode()))
            .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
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
    void onlyForcedDispatchUsesTheStoppedPlacement() {
        var pin=check();
        pin.requireWriter("running:healthy",false);
        assertThatThrownBy(()->pin.requireWriter("exited:unhealthy",true)).hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        var next=new DeploymentReleaseEntity();
        next.setId("next");
        next.setDeploymentId("brain");
        next.setTargetProfileId("worker");
        next.setDeploymentVersionId("version");
        next.setSourceArtifactId("candidate");
        when(ledger.forcedDispatch("brain","worker","rel","next","version","candidate")).thenReturn(true);
        var authorized=service.forDispatch(pin,next,handle);
        authorized.requireWriter("exited:unhealthy",true);
        assertThatThrownBy(()->authorized.requireWriter("running:healthy",false)).hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        next.setId("other");
        assertThatThrownBy(()->service.forDispatch(pin,next,handle).requireWriter("stopped",true))
            .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
    }

    @Test
    void onlyPlacementFailureBeforeUpdateCanBeRechecked() {
        release.setStatus("FAILED");
        release.setProvisioningStatus("FAILED");
        release.setVerificationStatus("SKIPPED");
        release.setCurrentStepKey("apply_failed");
        release.setProviderResourceHandleId(null);
        release.setErrorMessage("409 CONFLICT \"FLEET_PLACEMENT_DRIFT\"");
        var details=mapper.createObjectNode();
        var steps=details.putObject("progress").putArray("steps");
        for (var key:List.of("queue_release","preflight_verification","prepare_apply","coolify_preflight",
                "ensure_deployment_execution_secrets","verify_mcp_connections","resolve_coolify_source",
                "resolve_coolify_customer_scope","reconcile_coolify_runtime_application","apply_failed")) {
            steps.addObject().put("key",key).put("status",switch(key) {
                case "queue_release" -> "QUEUED";
                case "prepare_apply" -> "RUNNING";
                case "reconcile_coolify_runtime_application","apply_failed" -> "FAILED";
                default -> "COMPLETED";
            });
        }
        FleetEmbeddedContinuation.requireStoppedWriterFailure(release,details);
        details.put("forceRecheck","already");
        assertThatThrownBy(()->FleetEmbeddedContinuation.requireStoppedWriterFailure(release,details))
            .hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        details.remove("forceRecheck");
        steps.addObject().put("key","record_coolify_runtime_handle_provisional");
        assertThatThrownBy(()->FleetEmbeddedContinuation.requireStoppedWriterFailure(release,details))
            .hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
    }

    @Test
    void deskRecoveryRequiresExactlyTheUnavailableRegistrationBeforeDispatch() {
        release.setStatus("FAILED");
        release.setProvisioningStatus("FAILED");
        release.setVerificationStatus("SKIPPED");
        release.setCurrentStepKey("apply_failed");
        release.setProviderResourceHandleId(null);
        var details=mapper.createObjectNode();
        var steps=details.putObject("progress").putArray("steps");
        for (var key:List.of("queue_release","preflight_verification","prepare_apply","coolify_preflight",
                "prepare_desk_target_binding","ensure_deployment_execution_secrets","resolve_coolify_source",
                "resolve_coolify_customer_scope","reconcile_coolify_runtime_application",
                "record_coolify_runtime_handle_provisional","reconcile_coolify_document_source_storage",
                "register_desk_target_callback","apply_failed")) {
            steps.addObject().put("key",key).put("status",switch(key) {
                case "queue_release" -> "QUEUED";
                case "prepare_apply" -> "RUNNING";
                case "register_desk_target_callback","apply_failed" -> "FAILED";
                default -> "COMPLETED";
            });
        }
        Runnable check=()->FleetEmbeddedContinuation.requireDeskRegistrationFailure(release,details);
        release.setErrorMessage("Desk rejected the integration operation");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        release.setErrorMessage("502 BAD_GATEWAY \"LoomAI Desk is unavailable; no successful activation was recorded.\"");
        check.run();
        details.put("forceRecheck","already");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        details.remove("forceRecheck");
        steps.addObject().put("key","deploy_application");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
    }

    @Test
    void interruptedBootstrapRequiresRemovedCredentialsAndNoRestrictedDispatch() {
        release.setStatus("FAILED");
        release.setProvisioningStatus("FAILED");
        release.setVerificationStatus("SKIPPED");
        release.setCurrentStepKey("apply_failed");
        release.setProviderResourceHandleId(null);
        var details=mapper.createObjectNode();
        var steps=details.putObject("progress").putArray("steps");
        for (String key : List.of("prepare_apply","configure_coolify_runtime_environment","cold_stop_previous_runtime",
                "trigger_coolify_runtime_deploy","wait_for_coolify_runtime")) {
            steps.addObject().put("key",key).put("status","prepare_apply".equals(key) ? "RUNNING" : "COMPLETED");
        }
        var removal=steps.addObject().put("key","remove_embedded_connector_database_bootstrap_credentials").put("status","RUNNING");
        steps.addObject().put("key","apply_failed").put("status","FAILED");
        Runnable check=()->FleetEmbeddedContinuation.requireInterruptedBootstrap(release,details);
        release.setErrorMessage(DeploymentReleaseExecutionService.INTERRUPTED);
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        removal.put("status","COMPLETED");
        check.run();
        details.put("bootstrapReapply","previous");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        details.remove("bootstrapReapply");
        steps.insertObject(steps.size()-1).put("key","start_restricted_embedded_connector").put("status","RUNNING");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
    }

    @Test
    void settingsRecoveryRequiresTheSameAppAndBothExactPreDispatchTraces() {
        var failed=new DeploymentReleaseEntity();
        failed.setDeploymentId("brain");
        failed.setTargetProfileId("worker");
        failed.setVerificationRunId("next");
        failed.setStatus("FAILED");
        failed.setProvisioningStatus("FAILED");
        failed.setVerificationStatus("SKIPPED");
        failed.setCurrentStepKey("apply_failed");
        var details=mapper.createObjectNode().put("forceRecheck","first");
        var previous=details.putObject("previousForceProgress").putArray("steps");
        var current=details.putObject("progress").putArray("steps");
        previous.addObject().put("key","queue_release").put("status","QUEUED");
        for (String key:List.of("preflight_verification","prepare_apply","coolify_preflight","prepare_desk_target_binding",
                "ensure_deployment_execution_secrets","resolve_coolify_source","resolve_coolify_customer_scope",
                "reconcile_coolify_runtime_application","record_coolify_runtime_handle_provisional",
                "reconcile_coolify_document_source_storage","register_desk_target_callback")) {
            String status="prepare_apply".equals(key)?"RUNNING":"COMPLETED";
            previous.addObject().put("key",key).put("status","register_desk_target_callback".equals(key)?"FAILED":status);
            current.addObject().put("key",key).put("status",status);
        }
        previous.addObject().put("key","apply_failed").put("status","FAILED");
        for (String key:List.of("reconcile_coolify_runtime_database","record_coolify_runtime_database_handle_provisional",
                "remove_inactive_coolify_retrieval_environment")) current.addObject().put("key",key).put("status","COMPLETED");
        current.addObject().put("key","configure_coolify_runtime_environment").put("status","FAILED");
        current.addObject().put("key","apply_failed").put("status","FAILED");
        Runnable check=()->service.requireEnvironmentFailure(failed,details,"rel");
        failed.setErrorMessage("Coolify API request failed with HTTP 429 for /applications/other/envs.");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        failed.setErrorMessage("Coolify API request failed with HTTP 429 for /applications/app/envs.");
        check.run();
        details.put("environmentRecheck","next");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        details.remove("environmentRecheck");
        current.addObject().put("key","deploy_application");
        assertThatThrownBy(check::run).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
    }

    @Test
    void installedOnlyRecognizesTheVerifiedApplicationOnItsCurrentRelease() {
        assertThat(service.installed("brain","worker","rel")).isTrue();
        assertThat(service.installed("brain","worker","another")).isFalse();
        assertThat(service.installed("brain","elsewhere","rel")).isFalse();
        handle.setProviderResourceUuid("substituted");
        assertThat(service.installed("brain","worker","rel")).isFalse();
        handle.setProviderResourceUuid("app");
        when(ledger.read(CAMPAIGN, false)).thenReturn(report("ROLLED_BACK", DIGEST));
        assertThat(service.installed("brain","worker","rel")).isFalse();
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
