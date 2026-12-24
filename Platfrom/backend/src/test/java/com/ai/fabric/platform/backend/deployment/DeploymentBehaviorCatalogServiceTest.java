package com.ai.fabric.platform.backend.deployment;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DeploymentBehaviorCatalogServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentBehaviorCatalogService service = new DeploymentBehaviorCatalogService(mapper);

    @Test
    void publishedGoalsRequireNativeContinuationAndDelegationCapabilities() {
        var behavior = new com.ai.fabric.platform.backend.assistant.ConfigurationAssistantTemplate(mapper).behavior();
        var requirements = service.releaseRequirements(behavior);
        assertThat(requirements.capabilities()).contains("managed-workflow-team-v1", "configured-workflow-assistance",
            "goal-driven-workflow-assistance", "workflow-goal-profile-delegation-v1");
        assertThat(requirements.endpointClasses()).contains("canonical-goal-work-control");
        assertThat(requirements.migrationIds()).contains("workflow-goal-continuation-v29");

        ((ObjectNode) behavior.at("/workflowAssistance")).remove("managedTeam");
        assertThat(service.releaseRequirements(behavior).capabilities()).doesNotContain("managed-workflow-team-v1");
        ((ObjectNode) behavior.at("/workflowAssistance/goal")).put("enabled", false);
        var bounded = service.releaseRequirements(behavior);
        assertThat(bounded.capabilities()).contains("configured-workflow-assistance")
            .doesNotContain("goal-driven-workflow-assistance", "workflow-goal-profile-delegation-v1");
        assertThat(bounded.endpointClasses()).doesNotContain("canonical-goal-work-control");
        assertThat(bounded.migrationIds()).doesNotContain("workflow-goal-continuation-v29");
    }

    @Test
    void conversationHandoverRequiresCanonicalOrchestrationState() {
        var requirements = service.releaseRequirements(handoverConfig());

        assertThat(requirements.capabilities()).contains(
            "conversation-control",
            "canonical-conversation-orchestration-state"
        );
        assertThat(requirements.migrationIds()).contains(
            "loomai-conversation-handover-v1",
            "loomai-conversation-orchestration-state-v1"
        );
    }

    @Test
    void acceptsReviewedManagedBindingReferenceBeforeTargetProvisioningResolvesIt() {
        ObjectNode behavior = handoverConfig();
        ObjectNode handover = behavior.putObject("conversationHandover");
        handover.put("contractVersion", "LOOMAI_CONVERSATION_HANDOVER_CONFIG_V1");
        handover.put("enabled", true);
        handover.put("actionId", "request_conversation_handover");
        handover.put("channelBindingId", "${MANAGED_INBOX_BINDING_ID}");
        ObjectNode action = handover.putObject("actionBinding");
        action.put("actionId", "request_conversation_handover");
        action.put("operation", "REQUEST_HANDOVER");
        action.put("implementation", "SERVER_OWNED_RUNTIME_ACTION");
        action.put("marketplaceManaged", true);
        action.put("marketplacePluginId", "mkp-action-conversation-handover");
        action.put("marketplaceInstallId", "install-action");
        action.put("marketplacePluginVersion", "1.0.0");
        handover.put("modelInitiatedPolicy", "REQUIRE_USER_CONFIRMATION");
        handover.put("userCanCancelPending", true);
        handover.put("userCanResumeAi", true);
        handover.put("activeIdleAutoResume", false);
        handover.put("queueTimeoutOutcome", "EXPIRED_REQUIRES_EXPLICIT_RECOVERY");
        handover.put("transcriptProjection", "SAFE_TEXT_AND_ATTACHMENT_REFS");
        handover.put("queueTimeoutSeconds", 300);
        handover.putObject("intake").putArray("fields");
        ObjectNode channel = handover.putObject("channel");
        channel.put("adapterImplementationId", "basic-loomai-inbox");
        channel.put("adapterVersion", "1.1.0");
        channel.put("bindingId", "${MANAGED_INBOX_BINDING_ID}");
        channel.put("providerBaseUrl", "${MANAGED_INBOX_BASE_URL}");
        channel.put("providerApiKeySecretRef", "MANAGED_INBOX_API_KEY");
        channel.put("runtimeCallbackSigningSecretRef", "MANAGED_INBOX_CALLBACK_SIGNING_SECRET");
        channel.put("providerWebhookSigningSecretRef", "MANAGED_INBOX_PROVIDER_WEBHOOK_SIGNING_SECRET");

        assertThat(service.validate(behavior, "CONVERSATIONAL").valid()).isTrue();
    }

    private ObjectNode handoverConfig() {
        ObjectNode behavior = (ObjectNode) service.defaultConfig("CONVERSATIONAL");
        behavior.withArray("executionExtensions").add("CONVERSATION_HANDOVER");
        return behavior;
    }

    @Test
    void actionProposalConfigurationIsExplicitAndRequiresHumanReview() {
        ObjectNode behavior = (ObjectNode) service.defaultConfig("CONVERSATIONAL");
        behavior.putObject("humanReview").putObject("actionProposals")
            .put("enabled", true).putArray("allowedActions").add("registered_write");
        assertThat(service.validate(behavior, "CONVERSATIONAL").code())
            .isEqualTo("HUMAN_REVIEW_EXTENSION_REQUIRED");
        behavior.withArray("executionExtensions").add("HUMAN_REVIEW");
        assertThat(service.validate(behavior, "CONVERSATIONAL").valid()).isTrue();
        ((ObjectNode) behavior.path("humanReview").path("actionProposals")).putArray("allowedActions");
        assertThat(service.validate(behavior, "CONVERSATIONAL").code())
            .isEqualTo("REVIEW_PROPOSAL_ACTIONS_INVALID");
    }

    @Test
    void actionProposalAllowlistCannotContainWildcardsOrUnboundedEntries() {
        ObjectNode behavior = (ObjectNode) service.defaultConfig("CONVERSATIONAL");
        behavior.withArray("executionExtensions").add("HUMAN_REVIEW");
        var proposals = behavior.putObject("humanReview").putObject("actionProposals").put("enabled", true);
        proposals.putArray("allowedActions").add("*");
        assertThat(service.validate(behavior, "CONVERSATIONAL").valid()).isFalse();
        proposals.putArray("allowedActions").add("registered_write");
        assertThat(service.validate(behavior, "CONVERSATIONAL").valid()).isTrue();
    }

    @Test
    void reviewTargetLookupSupportsNonIndexedReadsWithoutBroadeningActionNames() {
        ObjectNode behavior = (ObjectNode) service.defaultConfig("CONVERSATIONAL");
        behavior.withArray("executionExtensions").add("HUMAN_REVIEW");
        var proposals = behavior.putObject("humanReview").putObject("actionProposals").put("enabled", true);
        proposals.putArray("allowedActions").add("registered_write");
        var lookup = proposals.putObject("targetLookup").put("action", "get_record").put("parameter", "reference");
        assertThat(service.validate(behavior, "CONVERSATIONAL").valid()).isTrue();
        lookup.put("vectorSpace", "records");
        assertThat(service.validate(behavior, "CONVERSATIONAL").valid()).isTrue();
        lookup.put("action", "*");
        assertThat(service.validate(behavior, "CONVERSATIONAL").code()).isEqualTo("REVIEW_TARGET_LOOKUP_INVALID");
    }

    @Test
    void rejectsUnreviewedBindingPlaceholders() {
        ObjectNode behavior = (ObjectNode) service.defaultConfig("CONVERSATIONAL");
        behavior.withArray("executionExtensions").add("CONVERSATION_HANDOVER");
        behavior.putObject("conversationHandover")
            .put("contractVersion", "LOOMAI_CONVERSATION_HANDOVER_CONFIG_V1")
            .put("enabled", true)
            .put("actionId", "request_conversation_handover")
            .put("channelBindingId", "${customer_binding}");

        var validation = service.validate(behavior, "CONVERSATIONAL");
        assertThat(validation.valid()).isFalse();
        assertThat(validation.code()).isEqualTo("CONVERSATION_HANDOVER_CONFIG_INVALID");
    }
}
