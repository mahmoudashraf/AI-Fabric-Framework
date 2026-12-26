package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static com.ai.fabric.platform.backend.desk.DeskTargetConfigurationResolver.*;
import static org.assertj.core.api.Assertions.*;

class StagingSupportChatOnlyTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private ObjectNode publication() {
        var config = mapper.createObjectNode().put("environment", "staging");
        var actions = config.putObject("actionsConfig").putArray("actions");
        actions.addObject().put("name", "diagnostic");
        var routes = config.putObject("routingConfig").putObject("actions");
        routes.put("diagnostic", "local");
        for (String name : new String[]{"support_create_request", "support_get_own_request", "support_list_own_requests"}) {
            actions.addObject().put("name", name).put("marketplaceManaged", true)
                .put("marketplacePluginId", "mkp-action-support-tickets");
            routes.put(name, "desk");
        }
        var behavior = config.putObject("behaviorConfig");
        behavior.putArray("executionExtensions").add("CONVERSATION_HANDOVER").add("SPECIALIST_ASSISTANCE");
        behavior.putObject("conversationHandover").put("enabled", true).put("marketplaceManaged", true)
            .put("marketplacePluginId", "mkp-integration-loomai-desk").put("channelBindingId", BINDING)
            .putObject("channel").put("bindingId", BINDING).put("providerBaseUrl", PROVIDER)
            .put("operatorConsoleUrl", CONSOLE).put("providerApiKeySecretRef", PROVIDER_KEY)
            .put("runtimeCallbackSigningSecretRef", RUNTIME_CALLBACK_KEY).put("providerWebhookSigningSecretRef", PROVIDER_CALLBACK_KEY);
        var receipt = config.putObject("compositionProvenance");
        receipt.putArray("verificationPackIds").add("conversation-handover-v1").add("specialists");
        receipt.putObject("sectionHashes").put("model", "unchanged");
        return config;
    }

    @Test void retainsPublishedDraftAndAllUnrelatedContractFields() throws Exception {
        var manifest = publication();
        var original = manifest.deepCopy();
        var frozen = new DeploymentDraftEntity();
        frozen.setActionsConfigJson(manifest.get("actionsConfig").toString());
        frozen.setRoutingConfigJson(manifest.get("routingConfig").toString());
        frozen.setBehaviorConfigJson(manifest.get("behaviorConfig").toString());
        var chat = StagingSupportChatOnly.draft(frozen, mapper);
        StagingSupportChatOnly.expected(manifest, mapper);
        assertThat(mapper.readTree(frozen.getBehaviorConfigJson())).isEqualTo(original.get("behaviorConfig"));
        assertThat(mapper.readTree(frozen.getActionsConfigJson())).isEqualTo(original.get("actionsConfig"));
        assertThat(mapper.readTree(chat.getBehaviorConfigJson())).isEqualTo(manifest.get("behaviorConfig"));
        assertThat(mapper.readTree(chat.getActionsConfigJson())).isEqualTo(manifest.get("actionsConfig"));
        assertThat(mapper.readTree(chat.getRoutingConfigJson())).isEqualTo(manifest.get("routingConfig"));
        assertThat(manifest.at("/actionsConfig/actions").size()).isOne();
        assertThat(manifest.at("/behaviorConfig/executionExtensions/0").asText()).isEqualTo("SPECIALIST_ASSISTANCE");
        assertThat(manifest.at("/compositionProvenance/sectionHashes/model").asText()).isEqualTo("unchanged");
        assertThat(manifest.at("/compositionProvenance/sectionHashes/actions").asText())
            .isEqualTo(DeploymentEvidenceFingerprint.hash(mapper, manifest.get("actionsConfig")));
        var edited = manifest.deepCopy();
        ((ObjectNode) edited.at("/actionsConfig/actions/0")).put("name", "other");
        assertThat(FleetInspection.diff(manifest, edited)).containsExactly("actionsConfig");
    }

    @Test void rejectsWrongEnvironmentUnmanagedActionAndResidualTicketRoutes() {
        assertThatThrownBy(() -> StagingSupportChatOnly.expected(publication().put("environment", "production"), mapper))
            .hasMessageContaining("FLEET_STAGING_SUPPORT_CHANGED");
        var altered = publication();
        ((ObjectNode) altered.at("/actionsConfig/actions/1")).put("marketplaceManaged", false);
        assertThatThrownBy(() -> StagingSupportChatOnly.expected(altered, mapper)).hasMessageContaining("FLEET_STAGING_SUPPORT_CHANGED");
        var reduced = publication();
        StagingSupportChatOnly.expected(reduced, mapper);
        ((ObjectNode) reduced.at("/routingConfig/actions")).put("support_create_request", "desk");
        assertThatThrownBy(() -> StagingSupportChatOnly.expected(reduced, mapper)).hasMessageContaining("FLEET_STAGING_SUPPORT_CHANGED");
    }
}
