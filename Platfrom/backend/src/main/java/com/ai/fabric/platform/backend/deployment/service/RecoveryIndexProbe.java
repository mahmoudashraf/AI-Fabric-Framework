package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVerificationRunEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderConnectivityProbeSummary;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/** The index is reachable only from the recovery worker. Only the host operator
 * can deposit its short-lived probe result, never a draft, API request or model. */
final class RecoveryIndexProbe {
    private static final Path RECEIPT = Path.of("/run/loomai-index-preflight.json");
    private static final String PROBE = "weaviate_ready_api";
    private RecoveryIndexProbe() {}

    // The only provider failure safe to retry here is the mount gate, before
    // secrets are installed or a start is issued. Unknown or later effects stop.
    static void requireMountFailure(DeploymentReleaseEntity release, DeploymentVerificationRunEntity run, JsonNode details) {
        require("FAILED".equals(release.getStatus()) && "FAILED".equals(release.getProvisioningStatus())
            && "SKIPPED".equals(release.getVerificationStatus()) && "apply_failed".equals(release.getCurrentStepKey())
            && release.getCreatedAt()!=null && release.getCreatedAt().equals(release.getAppliedAt())
            && release.getProviderResourceHandleId()==null
            && run!=null && "PRE_APPLY".equals(run.getVerificationType()) && "PASSED".equals(run.getStatus())
            && run.getCompletedAt()!=null && run.getId().equals(release.getVerificationRunId())
            && release.getId().equals(run.getReleaseId()) && release.getDeploymentId().equals(run.getDeploymentId())
            && release.getDeploymentVersionId().equals(run.getDeploymentVersionId())
            && !details.has("mountRecheck") && !details.has("postProvisionResume"));
        var steps=details.at("/progress/steps");
        var expected=java.util.List.of("queue_release","preflight_verification","prepare_apply","coolify_preflight",
            "prepare_desk_target_binding","ensure_deployment_execution_secrets","resolve_coolify_source",
            "resolve_coolify_customer_scope","reconcile_coolify_runtime_application",
            "record_coolify_runtime_handle_provisional","reconcile_coolify_document_source_storage",
            "verify_document_publication","apply_failed");
        require(steps.isArray() && steps.size()==expected.size());
        for (int i=0;i<expected.size();i++) {
            var key=expected.get(i);
            String status=switch (key) {
                case "queue_release" -> "QUEUED";
                case "prepare_apply" -> "RUNNING";
                case "verify_document_publication","apply_failed" -> "FAILED";
                default -> "COMPLETED";
            };
            require(key.equals(steps.get(i).path("key").textValue()) && status.equals(steps.get(i).path("status").textValue()));
        }
    }

    static void requireBlocked(DeploymentReleaseEntity release, DeploymentVerificationRunEntity run, JsonNode checks) {
        require("PRE_APPLY_BLOCKED".equals(release.getStatus()) && "BLOCKED".equals(release.getProvisioningStatus())
            && "preflight_verification".equals(release.getCurrentStepKey()) && "FAILED".equals(release.getVerificationStatus())
            && run != null && "PRE_APPLY".equals(run.getVerificationType()) && "FAILED".equals(run.getStatus())
            && run.getCompletedAt() != null && run.getId().equals(release.getVerificationRunId())
            && release.getId().equals(run.getReleaseId()) && release.getDeploymentId().equals(run.getDeploymentId())
            && release.getDeploymentVersionId().equals(run.getDeploymentVersionId()) && checks.isArray());
        var failures = new HashSet<String>();
        for (var check : checks) {
            switch (check.path("status").asText()) {
                case "FAILED" -> require(failures.add(check.path("name").asText()));
                case "PASSED", "SKIPPED" -> { }
                default -> throw unavailable();
            }
        }
        require(failures.equals(Set.of("provider_connectivity_summary","provider_connectivity_" + PROBE)));
    }

    static DeploymentProviderConnectivityProbeSummary read(ObjectMapper mapper, DeploymentEntity brain,
            DeploymentReleaseEntity release, ProductionRecoveryReview.DocumentImage image) {
        return read(mapper,brain,release,image,false);
    }

    static DeploymentProviderConnectivityProbeSummary read(ObjectMapper mapper, DeploymentEntity brain,
            DeploymentReleaseEntity release, ProductionRecoveryReview.DocumentImage image, boolean fleet) {
        try {
            // The API is unprivileged. A writable path would make the worker proof forgeable.
            for (var path : new Path[]{RECEIPT.getParent(), RECEIPT}) {
                var attributes = Files.readAttributes(path, "unix:uid,mode", LinkOption.NOFOLLOW_LINKS);
                require(Integer.valueOf(0).equals(attributes.get("uid")) && ((int)attributes.get("mode") & 0022)==0);
            }
            require(Files.isRegularFile(RECEIPT,LinkOption.NOFOLLOW_LINKS) && Files.size(RECEIPT)<=2048);
            var receipt = mapper.readTree(Files.readAllBytes(RECEIPT));
            return fleet ? verifyFleet(mapper,brain,release,image,receipt,Instant.now())
                : verify(mapper,brain,release,image,receipt,Instant.now());
        } catch (IOException | RuntimeException error) {
            throw unavailable();
        }
    }

    static DeploymentProviderConnectivityProbeSummary verify(ObjectMapper mapper, DeploymentEntity brain,
            DeploymentReleaseEntity release, ProductionRecoveryReview.DocumentImage image, JsonNode receipt, Instant now) {
        require(!receipt.has("phase") && release.getVerificationRunId()!=null
            && release.getVerificationRunId().equals(receipt.path("blockedRun").textValue())
            && release.getCreatedAt()!=null && receipt.path("checkedAt").asLong()>=release.getCreatedAt().getEpochSecond());
        return verifyScope(mapper,brain,release,image,receipt,now);
    }

    static DeploymentProviderConnectivityProbeSummary verifyFleet(ObjectMapper mapper, DeploymentEntity brain,
            DeploymentReleaseEntity release, ProductionRecoveryReview.DocumentImage image, JsonNode receipt, Instant now) {
        require(release.getCreatedAt()!=null);
        var time=receipt.path("checkedAt").asLong();
        if (release.getVerificationRunId()==null) {
            // The initial receipt precedes Apply; the release ID is already reserved.
            require("FLEET_PRE_APPLY".equals(receipt.path("phase").textValue()) && !receipt.has("blockedRun")
                && time<=release.getCreatedAt().getEpochSecond());
        } else {
            boolean mount="FAILED".equals(release.getStatus());
            require("FLEET_RECHECK".equals(receipt.path("phase").textValue())
                && release.getVerificationRunId().equals(receipt.path("blockedRun").textValue())
                && time>=release.getCreatedAt().getEpochSecond()
                && (mount || "PRE_APPLY_BLOCKED".equals(release.getStatus()) || "PRE_APPLY_VERIFYING".equals(release.getStatus())));
            if (mount || "PRE_APPLY_BLOCKED".equals(release.getStatus()))
                require(release.getUpdatedAt()!=null && time>=release.getUpdatedAt().getEpochSecond());
        }
        require(image.release().equals(receipt.path("predecessor").textValue())
            && image.digest().equals(receipt.path("runtimeImage").textValue())
            && image.inventory().equals(receipt.path("inventory").textValue())
            && receipt.path("empty").isBoolean() && receipt.path("empty").booleanValue());
        return verifyScope(mapper,brain,release,image,receipt,now);
    }

    private static DeploymentProviderConnectivityProbeSummary verifyScope(ObjectMapper mapper, DeploymentEntity brain,
            DeploymentReleaseEntity release, ProductionRecoveryReview.DocumentImage image, JsonNode receipt, Instant now) {
        var scope = mapper.createObjectNode().put("customer",brain.getCustomerId()).put("tenant",brain.getTenantId())
            .put("deployment",brain.getId()).put("target",release.getTargetProfileId());
        var checked = receipt.path("checkedAt");
        require(checked.isIntegralNumber() && checked.canConvertToLong() && checked.asLong() <= now.getEpochSecond()
            && now.getEpochSecond()-300 < checked.asLong() && release.getUpdatedAt()!=null
            && brain.getId().equals(release.getDeploymentId()) && image.artifact().equals(release.getSourceArtifactId())
            && image.replacement().equals(release.getId())
            && release.getId().equals(receipt.path("release").textValue())
            && image.manifest().equals(receipt.path("manifest").textValue())
            && DeploymentEvidenceFingerprint.hash(mapper,scope).equals(receipt.path("scope").textValue())
            && receipt.path("ready").isInt() && receipt.path("ready").intValue()==200
            && receipt.path("anonymous").isInt() && receipt.path("anonymous").intValue()==401
            && receipt.path("singleTenant").isBoolean() && receipt.path("singleTenant").booleanValue()
            && receipt.path("restrictedFilteredRead").isBoolean() && receipt.path("restrictedFilteredRead").booleanValue()
            && receipt.path("unassignedDenied").isBoolean() && receipt.path("unassignedDenied").booleanValue());
        return new DeploymentProviderConnectivityProbeSummary(PROBE,"Weaviate readiness API","READY","",
            "Worker verified the sealed private index, filtered tenant read and isolation at "
                + Instant.ofEpochSecond(checked.asLong()) + ".");
    }

    private static void require(boolean ok) { if (!ok) throw unavailable(); }
    private static IllegalStateException unavailable() {
        return new IllegalStateException("A fresh private index probe for this blocked recovery is required.");
    }
}
