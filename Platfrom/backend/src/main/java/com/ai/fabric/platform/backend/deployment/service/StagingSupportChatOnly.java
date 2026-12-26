package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.ai.fabric.platform.backend.desk.DeskTargetConfigurationResolver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.BeanUtils;

import java.util.HashSet;
import java.util.Set;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.require;

/** The reviewed staging installation keeps its saved Desk configuration but no longer executes it. */
final class StagingSupportChatOnly {
    private static final Set<String> TICKETS = Set.of("support_create_request", "support_get_own_request",
        "support_list_own_requests");
    private static final String DRIFT = "FLEET_STAGING_SUPPORT_CHANGED";

    private StagingSupportChatOnly() {}

    static DeploymentDraftEntity draft(DeploymentDraftEntity source, ObjectMapper mapper) {
        // Never mutate the persisted publication or the owner's working draft.
        var copy = new DeploymentDraftEntity();
        BeanUtils.copyProperties(source, copy);
        try {
            var actions = mapper.readTree(source.getActionsConfigJson());
            var routing = mapper.readTree(source.getRoutingConfigJson());
            var behavior = mapper.readTree(source.getBehaviorConfigJson());
            reduce(actions, routing, behavior);
            copy.setActionsConfigJson(mapper.writeValueAsString(actions));
            copy.setRoutingConfigJson(mapper.writeValueAsString(routing));
            copy.setBehaviorConfigJson(mapper.writeValueAsString(behavior));
            return copy;
        } catch (java.io.IOException invalid) {
            throw FleetReleaseTrust.denied(DRIFT);
        }
    }

    // Called only after the persisted composition receipt was verified. Compare the full
    // expected projection, including the hashes of the three affected sections.
    static void expected(ObjectNode manifest, ObjectMapper mapper) {
        require("staging".equals(manifest.path("environment").textValue()), DRIFT);
        var actions = manifest.path("actionsConfig");
        var routing = manifest.path("routingConfig");
        var behavior = manifest.path("behaviorConfig");
        if (!reduce(actions, routing, behavior)) return;
        var receipt = manifest.path("compositionProvenance");
        require(receipt.path("sectionHashes") instanceof ObjectNode, DRIFT);
        var hashes = (ObjectNode) receipt.path("sectionHashes");
        hashes.put("actions", DeploymentEvidenceFingerprint.hash(mapper, actions));
        hashes.put("routing", DeploymentEvidenceFingerprint.hash(mapper, routing));
        hashes.put("behavior", DeploymentEvidenceFingerprint.hash(mapper, behavior));
        removeOne(receipt.path("verificationPackIds"), "conversation-handover-v1");
    }

    static void requireDisabled(JsonNode actions, JsonNode routing, JsonNode behavior) {
        require(!behavior.has("conversationHandover") && actions.path("actions").isArray()
            && routing.path("actions").isObject() && behavior.path("executionExtensions").isArray(), DRIFT);
        for (var extension : behavior.path("executionExtensions"))
            require(!"CONVERSATION_HANDOVER".equals(extension.asText()), DRIFT);
        for (var action : actions.path("actions"))
            require(!TICKETS.contains(action.path("name").asText())
                && !"mkp-action-support-tickets".equals(action.path("marketplacePluginId").asText()), DRIFT);
        for (var name : TICKETS) require(!routing.path("actions").has(name), DRIFT);
    }

    private static boolean reduce(JsonNode actions, JsonNode routing, JsonNode behavior) {
        if (!behavior.has("conversationHandover")) {
            requireDisabled(actions,routing,behavior);
            return false;
        }
        require(DeskTargetConfigurationResolver.isTargetIndependent(behavior)
            && behavior.at("/conversationHandover/marketplaceManaged").asBoolean()
            && actions.path("actions") instanceof ArrayNode && routing.path("actions") instanceof ObjectNode, DRIFT);
        var remaining = new HashSet<>(TICKETS);
        var entries = (ArrayNode) actions.path("actions");
        for (int n = entries.size() - 1; n >= 0; n--) {
            var action = entries.get(n);
            var name = action.path("name").asText();
            if (!TICKETS.contains(name)) continue;
            require(remaining.remove(name) && action.path("marketplaceManaged").asBoolean()
                && "mkp-action-support-tickets".equals(action.path("marketplacePluginId").asText()), DRIFT);
            entries.remove(n);
        }
        require(remaining.isEmpty(), DRIFT);
        ((ObjectNode) routing.path("actions")).remove(TICKETS);
        ((ObjectNode) behavior).remove("conversationHandover");
        removeOne(behavior.path("executionExtensions"), "CONVERSATION_HANDOVER");
        requireDisabled(actions,routing,behavior);
        return true;
    }

    private static void removeOne(JsonNode values, String entry) {
        require(values instanceof ArrayNode, DRIFT);
        int removed = 0;
        for (int n = values.size() - 1; n >= 0; n--) {
            if (entry.equals(values.get(n).textValue())) {
                ((ArrayNode) values).remove(n);
                removed++;
            }
        }
        require(removed == 1, DRIFT);
    }
}
