package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.require;

/** A verified in-place conversion belongs to one existing application, never the whole target. */
@Component
@RequiredArgsConstructor
final class FleetEmbeddedContinuation {
    private final FleetLedger ledger;
    private final DeploymentReleaseRepository releases;
    private final DeploymentProviderResourceHandleRepository handles;
    private final ObjectMapper mapper;
    private static final String DRIFT = "FLEET_PLACEMENT_DRIFT";

    // An expired recovery window can never seed a new placement. The existing
    // handle must still trace back to an independently verified conversion.
    boolean installed(String brain, String target, String release) {
        var handle = handles.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            brain, target, "APPLICATION").orElse(null);
        if (handle == null || release == null || !release.equals(handle.getReleaseId())) return false;
        try {
            verify(brain, target, handle, read(handle.getMetadataJson()));
            return true;
        } catch (org.springframework.web.server.ResponseStatusException drift) {
            return false;
        }
    }

    record Pin(String handle, String application, String campaign, boolean stopped) {
        void recordContinuation(com.fasterxml.jackson.databind.node.ObjectNode details, DeploymentReleaseEntity release) {
            require(application.equals(details.path("runtimeApplicationUuid").asText())
                && handle.equals(details.path("runtimeProviderResourceHandleId").asText())
                && ConnectorPlacement.CAPABILITY.equals(details.path("connectorContract").asText())
                && release.getSourceArtifactId().equals(details.path("sourceArtifactId").asText())
                && ConnectorPlacement.from(details) == ConnectorPlacement.EMBEDDED, DRIFT);
            details.putObject("fleetContinuation").put("campaign", campaign)
                .put("releaseId", release.getId()).put("versionId", release.getDeploymentVersionId())
                .put("artifactId", release.getSourceArtifactId()).put("targetId", release.getTargetProfileId())
                .put("handle", handle).put("application", application);
        }

        void requireWriter(String status, boolean providerStopped) {
            require(stopped ? providerStopped : "running:healthy".equals(status), DRIFT);
        }
        void check(DeploymentProviderResourceHandleEntity current) {
            require(current != null && handle.equals(current.getId())
                && application.equals(current.getProviderResourceUuid()), DRIFT);
        }

        CoolifyApplicationRuntimeSettings settings(CoolifyApplicationRuntimeSettings runtime) {
            var approved = FleetPlacement.limits(true);
            return new CoolifyApplicationRuntimeSettings(runtime.healthCheckIntervalSeconds(),
                runtime.healthCheckTimeoutSeconds(), runtime.healthCheckRetries(), runtime.healthCheckStartPeriodSeconds(),
                approved.limitsMemory(), approved.limitsMemorySwap(), approved.limitsMemoryReservation(),
                approved.limitsCpus(), runtime.limitsCpuSet());
        }
    }

    Pin carryForward(DeploymentReleaseEntity release, DeploymentProviderResourceHandleEntity current, JsonNode defaults) {
        if (current == null || current.getMetadataJson() == null) return null;
        var metadata = read(current.getMetadataJson());
        if (!metadata.has("fleetPlacement")) return null;
        String brain = release.getDeploymentId(), target = release.getTargetProfileId();
        if (!ledger.embeddedDispatch(brain, target, current.getReleaseId(), release.getId(),
                release.getDeploymentVersionId(), release.getSourceArtifactId())) return null;
        require(defaults != null && defaults.isObject() && (!defaults.has("allowEmbeddedConnector")
            || defaults.path("allowEmbeddedConnector").isBoolean() && defaults.path("allowEmbeddedConnector").booleanValue()), DRIFT);
        return verify(brain, target, current, metadata);
    }

    static Pin checkTarget(FleetEmbeddedContinuation continuity, String brain, String target,
                           JsonNode defaults, String artifact) {
        if (continuity != null && defaults != null && defaults.isObject()
                && !defaults.has("allowEmbeddedConnector") && artifact != null && !artifact.isBlank()) {
            var handle = continuity.handles.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
                brain, target, "APPLICATION").orElse(null);
            if (handle != null) {
                var metadata = continuity.read(handle.getMetadataJson());
                if (metadata.has("fleetPlacement")) return continuity.verify(brain, target, handle, metadata);
            }
        }
        ConnectorPlacement.EMBEDDED.requireTarget(defaults, artifact);
        return null;
    }

    Pin forDispatch(Pin pin, DeploymentReleaseEntity release, DeploymentProviderResourceHandleEntity handle) {
        pin.check(handle);
        boolean forced = ledger.forcedDispatch(release.getDeploymentId(), release.getTargetProfileId(),
            handle.getReleaseId(), release.getId(), release.getDeploymentVersionId(), release.getSourceArtifactId());
        return new Pin(pin.handle(), pin.application(), pin.campaign(), forced);
    }

    static void requireStoppedWriterFailure(DeploymentReleaseEntity release, JsonNode details) {
        require("409 CONFLICT \"FLEET_PLACEMENT_DRIFT\"".equals(release.getErrorMessage()),"FLEET_RECHECK_NOT_REQUESTED");
        requirePreDispatchFailure(release,details,List.of("queue_release","preflight_verification","prepare_apply","coolify_preflight",
            "ensure_deployment_execution_secrets","verify_mcp_connections","resolve_coolify_source",
            "resolve_coolify_customer_scope","reconcile_coolify_runtime_application","apply_failed"));
    }

    // Desk registration upserts the same workspace and callback with PUT. No runtime
    // deployment may have been attempted, and the old application must still be installed.
    static void requireDeskRegistrationFailure(DeploymentReleaseEntity release, JsonNode details) {
        require("502 BAD_GATEWAY \"LoomAI Desk is unavailable; no successful activation was recorded.\""
            .equals(release.getErrorMessage()),"FLEET_RECHECK_NOT_REQUESTED");
        requirePreDispatchFailure(release,details,DESK_STEPS);
    }

    private static final List<String> DESK_STEPS = List.of("queue_release","preflight_verification","prepare_apply",
            "coolify_preflight","prepare_desk_target_binding","ensure_deployment_execution_secrets",
            "resolve_coolify_source","resolve_coolify_customer_scope","reconcile_coolify_runtime_application",
            "record_coolify_runtime_handle_provisional","reconcile_coolify_document_source_storage",
            "register_desk_target_callback","apply_failed");

    // Partial settings are reconciled from inventory only for the same stopped app,
    // after the failed Desk registration and before any deployment dispatch.
    void requireEnvironmentFailure(DeploymentReleaseEntity release, JsonNode details, String source) {
        var handle = handles.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            release.getDeploymentId(), release.getTargetProfileId(), "APPLICATION").orElseThrow(() -> FleetReleaseTrust.denied(DRIFT));
        require(source.equals(handle.getReleaseId()), DRIFT);
        var pin = verify(release.getDeploymentId(), release.getTargetProfileId(), handle, read(handle.getMetadataJson()));
        require(("Coolify API request failed with HTTP 429 for /applications/" + pin.application() + "/envs.")
                .equals(release.getErrorMessage())
            && !details.path("forceRecheck").asText("").isBlank() && !details.has("environmentRecheck")
            && !details.path("forceRecheck").asText().equals(release.getVerificationRunId()),
            "FLEET_RECHECK_NOT_REQUESTED");
        requireSteps(details.at("/previousForceProgress/steps"), DESK_STEPS);
        requireFailedRelease(release);
        requireSteps(details.at("/progress/steps"),List.of("preflight_verification","prepare_apply",
            "coolify_preflight","prepare_desk_target_binding","ensure_deployment_execution_secrets",
            "resolve_coolify_source","resolve_coolify_customer_scope","reconcile_coolify_runtime_application",
            "record_coolify_runtime_handle_provisional","reconcile_coolify_document_source_storage",
            "register_desk_target_callback","reconcile_coolify_runtime_database",
            "record_coolify_runtime_database_handle_provisional","remove_inactive_coolify_retrieval_environment",
            "configure_coolify_runtime_environment","apply_failed"));
    }

    // A private bridge may go away when the temporary setup instance stops. Only
    // the completed credential removal before the restricted start is recoverable.
    static void requireInterruptedBootstrap(DeploymentReleaseEntity release, JsonNode details) {
        requireFailedRelease(release);
        require(DeploymentReleaseExecutionService.INTERRUPTED.equals(release.getErrorMessage())
            && !details.has("bootstrapReapply") && !details.has("previousBootstrapProgress"), "FLEET_RECHECK_NOT_REQUESTED");
        var steps = details.at("/progress/steps");
        var tail = List.of("configure_coolify_runtime_environment", "cold_stop_previous_runtime",
            "trigger_coolify_runtime_deploy", "wait_for_coolify_runtime",
            "remove_embedded_connector_database_bootstrap_credentials", "apply_failed");
        int start = steps.size() - tail.size();
        require(steps.isArray() && start > 0,"FLEET_RECHECK_NOT_REQUESTED");
        for (int i=0;i<steps.size();i++) {
            String key=steps.get(i).path("key").asText();
            if (i<start) {
                require(!tail.contains(key) && !"start_restricted_embedded_connector".equals(key)
                    && !"FAILED".equals(steps.get(i).path("status").asText()),"FLEET_RECHECK_NOT_REQUESTED");
            } else {
                String expected=i==steps.size()-1 ? "FAILED" : "COMPLETED";
                require(tail.get(i-start).equals(key) && expected.equals(steps.get(i).path("status").asText()),
                    "FLEET_RECHECK_NOT_REQUESTED");
            }
        }
    }

    private static void requirePreDispatchFailure(DeploymentReleaseEntity release, JsonNode details, List<String> order) {
        require(!details.has("forceRecheck"),"FLEET_RECHECK_NOT_REQUESTED");
        requireFailedRelease(release);
        requireSteps(details.at("/progress/steps"),order);
    }

    private static void requireFailedRelease(DeploymentReleaseEntity release) {
        require("FAILED".equals(release.getStatus()) && "FAILED".equals(release.getProvisioningStatus())
            && "SKIPPED".equals(release.getVerificationStatus()) && "apply_failed".equals(release.getCurrentStepKey())
            && release.getProviderResourceHandleId()==null,"FLEET_RECHECK_NOT_REQUESTED");
    }

    private static void requireSteps(JsonNode steps,List<String> order) {
        require(steps.isArray() && steps.size()==order.size(),"FLEET_RECHECK_NOT_REQUESTED");
        for (int n=0;n<order.size();n++) {
            String status=switch(order.get(n)) {
                case "queue_release" -> "QUEUED";
                case "prepare_apply" -> "RUNNING";
                default -> n>=order.size()-2 ? "FAILED" : "COMPLETED";
            };
            require(order.get(n).equals(steps.get(n).path("key").asText())
                && status.equals(steps.get(n).path("status").asText()),"FLEET_RECHECK_NOT_REQUESTED");
        }
    }

    private Pin verify(String brain, String target, DeploymentProviderResourceHandleEntity handle, JsonNode metadata) {
        String campaign = metadata.path("fleetPlacement").asText("");
        require(campaign.matches("fleet-[a-f0-9-]{36}") && brain.equals(handle.getDeploymentId())
            && target.equals(handle.getTargetProfileId()) && "APPLICATION".equals(handle.getResourceKind())
            && handle.getProviderType() == DeploymentProviderType.COOLIFY
            && handle.getProviderResourceUuid() != null && !handle.getProviderResourceUuid().isBlank()
            && handle.getReleaseId() != null && "EMBEDDED".equals(metadata.path("connectorPlacement").asText())
            && ConnectorPlacement.CAPABILITY.equals(metadata.path("connectorContract").asText()), DRIFT);
        var report = ledger.read(campaign, false);
        require(campaign.equals(report.run().id()) && report.run().approvedBy() != null
            && "VERIFIED".equals(report.run().state()) && report.items().size() == 1, DRIFT);
        var item = report.items().getFirst();
        require(FleetPlacement.MODE.equals(item.mode()) && "VERIFIED".equals(item.state())
            && brain.equals(item.deploymentId()) && target.equals(item.targetId()), DRIFT);
        var pin = new Pin(handle.getId(), handle.getProviderResourceUuid(), campaign, false);
        var source = releases.findById(item.sourceRelease()).orElseThrow(() -> FleetReleaseTrust.denied(DRIFT));
        checkRelease(source, brain, target, pin);
        require(item.sourceVersion().equals(source.getDeploymentVersionId())
            && item.sourceArtifact().equals(source.getSourceArtifactId())
            && FleetPlacement.effective(source, null, mapper) == ConnectorPlacement.EMBEDDED, DRIFT);
        var receipt = read(source.getProvisioningDetailsJson()).path("fleetPlacement");
        require(campaign.equals(receipt.path("campaign").asText()) && report.evidence().stream().anyMatch(e ->
            item.id().equals(e.itemId()) && "EMBED_VERIFY".equals(e.phase()) && "VERIFIED".equals(e.outcome())
            && ("sha256:" + e.digest()).equals(receipt.path("evidence").asText())), DRIFT);
        var active = releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(brain, target).stream()
            .filter(r -> "ACTIVE".equals(r.getProvisioningStatus())).findFirst()
            .orElseThrow(() -> FleetReleaseTrust.denied(DRIFT));
        require(active.getId().equals(handle.getReleaseId()), DRIFT);
        checkRelease(active, brain, target, pin);
        var activeDetails = read(active.getProvisioningDetailsJson());
        if (activeDetails.has("fleetContinuation")) {
            require(campaign.equals(activeDetails.at("/fleetContinuation/campaign").asText())
                && FleetPlacement.effective(active, null, mapper) == ConnectorPlacement.EMBEDDED, DRIFT);
        }
        return pin;
    }

    private void checkRelease(DeploymentReleaseEntity release, String brain, String target, Pin pin) {
        var details = read(release.getProvisioningDetailsJson());
        require(brain.equals(release.getDeploymentId()) && target.equals(release.getTargetProfileId())
            && release.getProviderType() == DeploymentProviderType.COOLIFY
            && "APPLIED_VERIFIED".equals(release.getStatus()) && "PASSED".equals(release.getVerificationStatus())
            && pin.handle().equals(release.getProviderResourceHandleId())
            && pin.application().equals(details.path("runtimeApplicationUuid").asText())
            && "EMBEDDED".equals(details.path("connectorPlacement").asText())
            && ConnectorPlacement.CAPABILITY.equals(details.path("connectorContract").asText()), DRIFT);
    }

    private JsonNode read(String json) {
        try {
            var value = mapper.readTree(json == null ? "{}" : json);
            require(value != null && value.isObject(), DRIFT);
            return value;
        } catch (java.io.IOException invalid) {
            throw FleetReleaseTrust.denied(DRIFT);
        }
    }
}
