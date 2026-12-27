package com.ai.fabric.runtime.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeCapabilityManifestServiceTest {

    @Test
    void packagedManifestAdvertisesEveryImplementedBehaviorAndDurableExtension() {
        RuntimeCapabilityManifestService service = new RuntimeCapabilityManifestService(new ObjectMapper());
        service.load();
        JsonNode manifest = service.manifest();

        assertThat(strings(manifest.path("supportedBehaviorTypes")))
            .containsExactly("AGENTIC_SPECIALIST_TEAM", "CONVERSATIONAL", "SMART_BRAIN");
        assertThat(strings(manifest.path("supportedExecutionExtensions")))
            .containsExactly("CONVERSATION_HANDOVER", "HUMAN_REVIEW", "SPECIALIST_ASSISTANCE");
        assertThat(strings(manifest.path("capabilities"))).contains(
            "conversational-autonomy-v1",
            "conversational-autonomy-600s-v1",
            "external-worker-adaptive-v1",
            "external-worker-adaptive-v2",
            "external-specialist-manager-guidance-v1",
            "external-specialist-shared-execution-v1",
            "specialist-chains",
            "jdbc-specialist-chain-state",
            "smart-brain-durable-operations",
            "action-proposal-human-review",
            "jdbc-review-state",
            "durable-conversation-handover",
            "conversation-control",
            "standalone-conversation-control",
            "canonical-conversation-orchestration-state",
            "conversation-channel-outbox",
            "conversation-event-stream"
            ,"deployment-local-provider-budget-v1"
            ,"deployment-local-provider-budget-validity-extension-v1"
            ,"runtime-release-scoped-drain-v1"
            ,"published-specialist-assistance-v1"
            ,"conversational-specialist-assistance"
            ,"completed-turn-presentations-v1"
        );
        assertThat(strings(manifest.path("migrationIds"))).contains(
            "ai-specialist-chain-execution-v1",
            "loomai-smart-brain-operation-v1",
            "ai-action-proposal-receipt-v1",
            "ai-review-task-v1",
            "ai-review-dispatch-v1",
            "loomai-conversation-handover-v1",
            "loomai-conversation-orchestration-state-v1"
            ,"provider-budget-accounting-v1"
            ,"provider-budget-validity-extensions-v1"
            ,"runtime-release-scoped-retirement-v24"
        );
        assertThat(strings(manifest.path("verificationPackIds"))).contains(
            "agentic-specialist-team-v1",
            "smart-brain-behavior-v1",
            "human-review-action-proposal-v1",
            "conversation-handover-v1"
            ,"provider-budget-hard-limit-v1"
            ,"provider-budget-validity-extension-v1"
            ,"conversational-specialist-assistance-v1"
        );
        assertThat(strings(manifest.path("endpointClasses"))).contains("provider-budget-administration", "runtime-release-scoped-drain");
        assertThat(strings(manifest.path("endpointClasses"))).doesNotContain("runtime-cold-maintenance-generation-adoption");
        assertThat(strings(manifest.path("capabilities"))).doesNotContain("runtime-cold-maintenance-generation-adoption-v1");
        Map<String, Object> projection = service.manifestProjection();
        assertThat(projection).containsEntry("schemaVersion", "loomai-runtime-capabilities-v1");
        assertThat(projection).containsEntry("aiFabricVersion", "0.8.85");
        assertThat(strings(manifest.path("capabilities"))).contains("background-application-task-v1", "conversation-delegation-v1", "managed-workflow-team-v1",
            "external-worker-runs-v1", "external-specialists-v2", "mcp-live-progress-v1");
        assertThat(strings(manifest.path("migrationIds"))).contains("external-worker-runs-v31");
        assertThat(strings(manifest.path("capabilities"))).contains("configured-workflow-assistance", "workflow-bundle-capacity-v2", "goal-driven-workflow-assistance", "workflow-goal-profile-delegation-v1");
        assertThat(strings(manifest.path("endpointClasses"))).contains("canonical-goal-work-control");
        assertThat(strings(manifest.path("migrationIds"))).contains("workflow-execution-checkpoint-v27", "protected-conversation-message-capacity-v28", "workflow-goal-continuation-v29");
        assertThat(strings(manifest.path("migrationIds"))).contains("provider-pricing-amendment-v30");
        assertThat(strings(manifest.path("capabilities"))).contains("deployment-local-provider-budget-pricing-amendment-v1");
        assertThat(strings(manifest.path("capabilities"))).contains("managed-mcp-connections");
        assertThat(strings(manifest.path("capabilities"))).contains("internal-decision-recovery-v1");
        assertThat(projection.get("supportedBehaviorTypes")).isEqualTo(List.of(
            "AGENTIC_SPECIALIST_TEAM",
            "CONVERSATIONAL",
            "SMART_BRAIN"
        ));
        assertThat(projection).doesNotContainKeys("array", "object", "textual");
        assertThat(service.manifestHash()).matches("[a-f0-9]{64}");
    }

    private List<String> strings(JsonNode values) {
        return java.util.stream.StreamSupport.stream(values.spliterator(), false)
            .map(JsonNode::asText)
            .toList();
    }
}
