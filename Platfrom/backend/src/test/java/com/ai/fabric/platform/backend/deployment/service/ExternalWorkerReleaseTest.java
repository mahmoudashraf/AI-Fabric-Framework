package com.ai.fabric.platform.backend.deployment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ExternalWorkerReleaseTest {
    @Test void activeWorkerCannotBeReplacedWithoutItsOwnConfirmedEmptyDrain() {
        var mapper = new ObjectMapper();
        var behavior = mapper.createObjectNode();
        var workflow = behavior.putObject("workflowAssistance").put("enabled",true)
            .put("entryPoint","EXTERNAL_WORKER").put("contentHash","sha256:" + "b".repeat(64));
        var overview = behavior.deepCopy();
        var state = overview.withObject("/workflowAssistance/workerDrain").put("releaseId","rel")
            .put("draining",false).put("pending",0);
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior,"rel",overview)).isFalse();
        state.put("draining",true).put("pending",1);
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior,"rel",overview)).isFalse();
        state.put("pending","0");
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior,"rel",overview)).isFalse();
        state.put("pending",0);
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior,"rel",overview)).isTrue();
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior,"other",overview)).isFalse();
        workflow.put("contentHash","sha256:" + "a".repeat(64));
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior,"rel",overview)).isFalse();
    }

    @Test void requiresTheReadyBoundEntryPointAndExactCanonicalHash() {
        var mapper = new ObjectMapper();
        var behavior = mapper.createObjectNode();
        String hash = "sha256:" + "a".repeat(64);
        behavior.putObject("workflowAssistance").put("enabled", true).put("entryPoint", "EXTERNAL_WORKER").put("contentHash", hash);
        var overview = mapper.createObjectNode();
        var actual = overview.putObject("workflowAssistance").put("enabled", true).put("ready", true)
            .put("entryPoint", "EXTERNAL_WORKER").put("workerBound", true).put("contentHash", hash);
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isTrue();
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, null)).isFalse();
        actual.put("ready", "true");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("ready", true).put("entryPoint", "BUSINESS_CHAT");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("entryPoint", "EXTERNAL_WORKER").put("workerBound", false);
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("workerBound", true).put("contentHash", "sha256:" + "b".repeat(64));
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.remove("contentHash");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
    }
}
