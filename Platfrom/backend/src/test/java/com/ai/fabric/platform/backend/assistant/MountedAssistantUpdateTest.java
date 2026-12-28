package com.ai.fabric.platform.backend.assistant;

import static org.assertj.core.api.Assertions.*;
import com.ai.fabric.platform.backend.deployment.service.CoolifyApplicationSummary;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class MountedAssistantUpdateTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final Instant now = Instant.parse("2026-12-24T10:00:00Z");
    private final String fingerprint = "a".repeat(64);
    private final MountedAssistantUpdate review = new MountedAssistantUpdate(
        "staging", "https://staging-api.loomai.pro", "configuration-authoring-staging", "handle", "app",
        "prior", "repo:old", fingerprint, "file:/published/provider.properties,file:/published/workflow.properties",
        "new", "artifact", "repo", "sha256:" + fingerprint, "sha256:" + fingerprint,
        2L, "store", fingerprint, now.plusSeconds(7200), now.plusSeconds(1800), null);

    @Test void expiresAndCannotCrossEnvironmentsOrChangeMounts() throws Exception {
        String json = mapper.writeValueAsString(review);
        assertThat(MountedAssistantUpdate.decode(json, mapper, now)).isEqualTo(review);
        for (var changed : new String[]{json.replace("staging-api", "api"),
                json.replace("authoring-staging", "authoring-production"),
                json.replace("workflow.properties", "extra.properties")})
            assertThatThrownBy(() -> MountedAssistantUpdate.decode(changed, mapper, now))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> MountedAssistantUpdate.decode(json, mapper, review.reviewUntil()))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void signedReviewWindowIsIndependentOfHistoricalFinancialExpiry() {
        var input = (com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(review);
        var past = now.minusSeconds(3600);
        input.put("effectiveExpiry",past.toString());
        assertThat(MountedAssistantUpdate.decode(input.toString(),mapper,now).effectiveExpiry()).isEqualTo(past);
        assertThatThrownBy(() -> MountedAssistantUpdate.decode(input.toString(),mapper,review.reviewUntil()))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void onlyTheExactReviewedExpiryCanChangeOnTheOriginalLedger() {
        var original = mapper.createObjectNode().put("storeUuid", "store").put("runtimeFingerprint", fingerprint)
            .put("effectiveExpiresAt", now.toString()).put("chatAttempts", 25);
        var observed = original.deepCopy().put("effectiveExpiresAt", review.effectiveExpiry().toString())
            .put("state", "ACTIVE").put("stopped", false).put("chatAttempts", 27);
        var expected = review.expectedBudget(original, observed);
        assertThat(expected.path("chatAttempts").asInt()).isEqualTo(25);
        assertThat(original.path("effectiveExpiresAt").textValue()).isEqualTo(now.toString());
        for (var changed : new com.fasterxml.jackson.databind.JsonNode[]{observed.deepCopy().put("stopped",true),
                observed.deepCopy().put("effectiveExpiresAt", now.plusSeconds(1).toString())})
            assertThatThrownBy(() -> review.expectedBudget(original, changed)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> review.expectedBudget(original.deepCopy().put("storeUuid","other"), observed))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void independentMountProofOnlyAppliesToTheReviewedProductionLayout() {
        var input = (com.fasterxml.jackson.databind.node.ObjectNode)mapper.valueToTree(review);
        input.put("reviewedMountRevision", fingerprint);
        assertThatThrownBy(() -> MountedAssistantUpdate.decode(input.toString(), mapper, now)).isInstanceOf(ResponseStatusException.class);
        input.put("environment", "production").put("target", "configuration-authoring-production")
            .put("platform", "https://api.loomai.pro");
        assertThat(MountedAssistantUpdate.decode(input.toString(), mapper, now).reviewedMountRevision()).isEqualTo(fingerprint);
        input.put("mount", "file:/other/provider.properties,file:/published/workflow.properties");
        assertThatThrownBy(() -> MountedAssistantUpdate.decode(input.toString(), mapper, now)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void sameAppOnADifferentWorkerIsRejected() {
        var worker = new com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileConfig(
            "private", "project", "staging", "environment", "worker-a", "destination",
            "", "v1", 1, 30, false, true, "8097", "", "8097");
        var raw = mapper.createObjectNode().put("ports_exposes", "8097").put("additional_servers_count", 0)
            .put("additional_networks_count", 0);
        var dest = raw.putObject("destination").put("uuid", "destination");
        var server = dest.putObject("server").put("uuid", "worker-a");
        var app = new CoolifyApplicationSummary("app", "assistant", null, "running:healthy", "repo", "old", raw);
        var handle = new com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity();
        handle.setProviderServerUuid("worker-a");
        handle.setProviderProjectUuid("project");
        handle.setProviderEnvironmentUuid("environment");
        review.checkWorker(worker, app, handle);
        server.put("uuid", "worker-b");
        assertThatThrownBy(() -> review.checkWorker(worker, app, handle)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void imageMustMatchAndRemainPrivate() {
        var raw = mapper.createObjectNode().put("ports_exposes", "8097");
        var service = new CoolifyApplicationSummary("app", "assistant", null, "running:healthy", "repo",
            "sha256-" + fingerprint, raw);
        review.checkReplacement(service);
        assertThatThrownBy(() -> review.checkReplacement(new CoolifyApplicationSummary("app", "assistant",
            null, "running:healthy", "repo", "latest", raw))).isInstanceOf(ResponseStatusException.class);
        raw.put("ports_mappings", "8097:8097");
        assertThatThrownBy(() -> review.checkReplacement(service)).isInstanceOf(ResponseStatusException.class);
    }
}
