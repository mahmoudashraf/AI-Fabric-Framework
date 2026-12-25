package com.ai.fabric.platform.backend.deployment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ExternalWorkerReleaseTest {
    @Test void readyWorkerMustMatchSpecialistsAndRejectLegacyProof() {
        var mapper = new ObjectMapper();
        var behavior = mapper.createObjectNode();
        behavior.putObject("workflowAssistance").put("enabled", true).put("entryPoint", "BUSINESS_CHAT").put("contentHash", "unchanged");
        var overview = behavior.deepCopy();
        var actual = overview.withObject("/workflowAssistance").put("workerBound", true).put("ready", true);
        behavior.withObject("/workflowAssistance").putArray("profiles").addObject().put("id","review").put("execution","EXTERNAL");
        var ids = mapper.createArrayNode().add("review");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.putArray("externalSpecialists").add("OTHER");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.set("externalSpecialists", ids);
        actual.put("teamBound", true).put("checkpointStore", "BRAIN_CHAT_DATABASE");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("assignmentBound", true);
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isTrue();
        actual.put("workerMethodMapDigest", "a".repeat(64));
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
    }

    @Test void oldDirectWorkerNeedsItsOwnDrainButCannotQualifyAsASpecialistRelease() {
        var behavior = new ObjectMapper().createObjectNode();
        var workflow = behavior.putObject("workflowAssistance").put("enabled", true)
            .put("entryPoint", "EXTERNAL_WORKER").put("contentHash", "old-hash");
        var overview = behavior.deepCopy();
        var status = overview.withObject("/workflowAssistance");
        var drain = status.putObject("workerDrain").put("releaseId", "old").put("draining", true).put("pending", 1);
        assertThat(DeploymentReleaseVerificationService.requiresWorkerDrain(behavior)).isTrue();
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior, "old", overview)).isFalse();
        drain.put("pending", 0);
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior, "old", overview)).isTrue();
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior, "other", overview)).isFalse();
        status.put("entryPoint", "BUSINESS_CHAT");
        assertThat(DeploymentReleaseVerificationService.drainMatches(behavior, "old", overview)).isFalse();
        workflow.put("entryPoint", "BUSINESS_CHAT");
        assertThat(DeploymentReleaseVerificationService.requiresWorkerDrain(behavior)).isFalse();
    }

    @Test void activeWorkerCannotBeReplacedWithoutItsOwnConfirmedEmptyDrain() {
        var mapper = new ObjectMapper();
        var behavior = mapper.createObjectNode();
        var workflow = behavior.putObject("workflowAssistance").put("enabled",true)
            .put("entryPoint","BUSINESS_CHAT").put("contentHash","sha256:" + "b".repeat(64));
        var overview = behavior.deepCopy();
        workflow.putArray("profiles").addObject().put("id","review").put("execution","EXTERNAL");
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
        behavior.putObject("workflowAssistance").put("enabled", true).put("entryPoint", "BUSINESS_CHAT").put("contentHash", hash);
        var overview = mapper.createObjectNode();
        var actual = overview.putObject("workflowAssistance").put("enabled", true).put("ready", true)
            .put("entryPoint", "BUSINESS_CHAT").put("workerBound", true).put("contentHash", hash);
        behavior.withObject("/workflowAssistance").putArray("profiles").addObject().put("id","review").put("execution","EXTERNAL");
        actual.put("teamBound", true).put("assignmentBound", true).put("checkpointStore", "BRAIN_CHAT_DATABASE");
        actual.putArray("externalSpecialists").add("review");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isTrue();
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, null)).isFalse();
        actual.put("ready", "true");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("ready", true).put("entryPoint", "EXTERNAL_WORKER");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("entryPoint", "BUSINESS_CHAT").put("workerBound", false);
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.put("workerBound", true).put("contentHash", "sha256:" + "b".repeat(64));
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        actual.remove("contentHash");
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
    }
}
