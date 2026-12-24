package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.stream.StreamSupport;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.CONFLICT;

/** One reviewed, same-app software update. Never carries a key, a replacement authority or a new allowance. */
record MountedAssistantUpdate(String environment, String platform, String target, String handle, String app,
        String previousRelease, String previousImage, String previousWorkflow, String mount,
        String version, String artifact, String repository, String digest, String workflow,
        long generation, String store, String fingerprint, Instant effectiveExpiry, Instant reviewUntil, String reviewedMountRevision) {

    static MountedAssistantUpdate decode(String json, ObjectMapper mapper, Instant now) {
        try {
            var review = mapper.readValue(json, MountedAssistantUpdate.class);
            require(review.reviewUntil.isAfter(now) && !review.reviewUntil.isAfter(now.plusSeconds(14400))
                && review.effectiveExpiry.isAfter(now) && review.generation > 0
                && review.digest.matches("sha256:[a-f0-9]{64}") && review.workflow.matches("sha256:[a-f0-9]{64}")
                && review.fingerprint.matches("[a-f0-9]{64}") && !review.store.isBlank()
                && List.of("staging", "production").contains(review.environment)
                && review.target.equals("configuration-authoring-" + review.environment)
                && review.platform.equals("https://" + ("staging".equals(review.environment) ? "staging-" : "") + "api.loomai.pro")
                && review.mount.matches("file:/[a-zA-Z0-9_/-]+/provider[.]properties,file:/[a-zA-Z0-9_/-]+/workflow[.]properties"));
            if (review.reviewedMountRevision != null) {
                require("production".equals(review.environment) && review.reviewedMountRevision.matches("[a-f0-9]{64}")
                    && "file:/published/provider.properties,file:/published/workflow.properties".equals(review.mount));
            }
            return review;
        } catch (Exception invalid) {
            throw refused();
        }
    }

    void verify(String platformUrl, DeploymentEntity brain, DeploymentVersionEntity publication,
                DeploymentReleaseEntity release, DeploymentProviderResourceHandleEntity binding,
                DeploymentSourceArtifactEntity source, CoolifyApplicationSummary service,
                CoolifyTargetProfileConfig worker, long currentGeneration, ObjectNode metadata, ObjectMapper mapper) {
        checkWorker(worker, service, binding);
        require(platform.equals(platformUrl) && environment.equals(brain.getEnvironmentName())
            && "loomai-configuration-assistant".equals(brain.getId()) && "loomai-internal".equals(brain.getCustomerId())
            && "loomai-platform".equals(brain.getTenantId()) && brain.getId().equals(binding.getDeploymentId())
            && brain.getId().equals(publication.getDeploymentId()) && brain.getId().equals(release.getDeploymentId())
            && target.equals(binding.getTargetProfileId()) && target.equals(release.getTargetProfileId())
            && version.equals(publication.getId()) && version.equals(release.getDeploymentVersionId())
            && "PUBLISHED".equals(publication.getStatus()) && "ACTIVE".equals(binding.getStatus())
            && handle.equals(binding.getId()) && previousRelease.equals(binding.getReleaseId())
            && generation == currentGeneration && app.equals(service.uuid()) && app.equals(binding.getProviderResourceUuid())

            && previousImage.equals(service.imageRepository() + ":" + service.imageTag())
            && "running:healthy".equals(service.status()) && (service.fqdn() == null || service.fqdn().isBlank())
            && "8097".equals(service.raw().path("ports_exposes").asText())
            && service.raw().path("ports_mappings").asText("").isBlank()
            && artifact.equals(source.getId()) && artifact.equals(release.getSourceArtifactId())
            && repository.equals(source.getImageRepository()) && digest.equals(source.getImageDigest())
            && previousWorkflow.equals(metadata.path(marker()).asText()));
        try {
            var config = mapper.readTree(publication.getBehaviorConfigJson()).path("workflowAssistance");
            var bundle = config.path("compiled");
            new WorkflowAssistanceCompiler(mapper).verifyCompiled(bundle, workflow);
            require(workflow.equals(config.path("contentHash").asText())
                && bundle.at("/managedTeam/version").asInt() == 1
                && "DELEGATE_ONLY".equals(bundle.path("managerMode").asText())
                && StreamSupport.stream(mapper.readTree(source.getCapabilityManifestJson())
                    .path("capabilities").spliterator(), false)
                    .anyMatch(cap -> "managed-workflow-team-v1".equals(cap.textValue())));
        } catch (java.io.IOException malformed) { throw refused(); }
    }

    void checkWorker(CoolifyTargetProfileConfig worker, CoolifyApplicationSummary service,
                     DeploymentProviderResourceHandleEntity binding) {
        require(worker.serverUuid().equals(service.raw().at("/destination/server/uuid").asText())
            && worker.destinationUuid().equals(service.raw().at("/destination/uuid").asText())
            && service.raw().path("additional_servers_count").asInt(-1) == 0
            && service.raw().path("additional_networks_count").asInt(-1) == 0
            && worker.serverUuid().equals(binding.getProviderServerUuid())
            && worker.projectUuid().equals(binding.getProviderProjectUuid())
            && worker.environmentUuid().equals(binding.getProviderEnvironmentUuid()));
    }

    String marker() {
        return "staging".equals(environment) ? "stagingMountedWorkflow" : "mountedPublication";
    }

    ObjectNode expectedBudget(JsonNode previous, JsonNode observed) {
        require(store.equals(previous.path("storeUuid").asText())
            && fingerprint.equals(previous.path("runtimeFingerprint").asText())
            && "ACTIVE".equals(observed.path("state").asText()) && !observed.path("stopped").asBoolean(true)
            && effectiveExpiry.toString().equals(observed.path("effectiveExpiresAt").asText())
            && !effectiveExpiry.isBefore(Instant.parse(previous.path("effectiveExpiresAt").asText())));
        return ((ObjectNode) previous.deepCopy()).put("effectiveExpiresAt", effectiveExpiry.toString());
    }

    void checkReplacement(CoolifyApplicationSummary service) {
        require(app.equals(service.uuid()) && repository.equals(service.imageRepository())
            && digest.replace(':','-').equals(service.imageTag()) && "running:healthy".equals(service.status())
            && (service.fqdn() == null || service.fqdn().isBlank())
            && service.raw().path("ports_mappings").asText("").isBlank()
            && "8097".equals(service.raw().path("ports_exposes").asText()));
    }

    private static void require(boolean ok) { if (!ok) throw refused(); }
    private static ResponseStatusException refused() {
        return new ResponseStatusException(CONFLICT, "AUTHORING_MOUNTED_UPDATE_REVIEW_CHANGED");
    }
}
