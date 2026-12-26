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
        try {
            // The API is unprivileged. A writable path would make the worker proof forgeable.
            for (var path : new Path[]{RECEIPT.getParent(), RECEIPT}) {
                var attributes = Files.readAttributes(path, "unix:uid,mode", LinkOption.NOFOLLOW_LINKS);
                require(Integer.valueOf(0).equals(attributes.get("uid")) && ((int)attributes.get("mode") & 0022)==0);
            }
            require(Files.isRegularFile(RECEIPT,LinkOption.NOFOLLOW_LINKS) && Files.size(RECEIPT)<=2048);
            return verify(mapper,brain,release,image,mapper.readTree(Files.readAllBytes(RECEIPT)),Instant.now());
        } catch (IOException | RuntimeException error) {
            throw unavailable();
        }
    }

    static DeploymentProviderConnectivityProbeSummary verify(ObjectMapper mapper, DeploymentEntity brain,
            DeploymentReleaseEntity release, ProductionRecoveryReview.DocumentImage image, JsonNode receipt, Instant now) {
        var scope = mapper.createObjectNode().put("customer",brain.getCustomerId()).put("tenant",brain.getTenantId())
            .put("deployment",brain.getId()).put("target",release.getTargetProfileId());
        var checked = receipt.path("checkedAt");
        require(checked.isIntegralNumber() && checked.canConvertToLong() && checked.asLong() <= now.getEpochSecond()
            && now.getEpochSecond()-300 < checked.asLong() && release.getUpdatedAt()!=null
            && release.getCreatedAt()!=null && checked.asLong()>=release.getCreatedAt().getEpochSecond()
            && brain.getId().equals(release.getDeploymentId()) && image.artifact().equals(release.getSourceArtifactId())
            && image.replacement().equals(release.getId()) && release.getVerificationRunId()!=null
            && release.getVerificationRunId().equals(receipt.path("blockedRun").textValue())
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
