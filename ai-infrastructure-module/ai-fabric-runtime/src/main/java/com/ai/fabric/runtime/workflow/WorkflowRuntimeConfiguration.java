package com.ai.fabric.runtime.workflow;

import ai.fabric.config.OrchestrationProperties;
import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.execution.specialist.manifest.SpecialistDirectOutputProjector;
import ai.fabric.intent.action.AIActionRegistry;
import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.connector.ConnectorActionCatalogService;
import ai.fabric.intent.action.connector.ConnectorAIActionHandler;
import ai.fabric.intent.orchestration.pipeline.steps.BoundedWorkflowStep;
import ai.fabric.intent.orchestration.pipeline.steps.ConversationalAutonomyStep;
import ai.fabric.intent.orchestration.workflow.ConversationTeam;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class WorkflowRuntimeConfiguration {
    @Bean
    ConversationTeam conversationTeam(WorkflowAssistanceBundle bundle, ObjectProvider<SpecialistRegistry> registries,
        ObjectProvider<OrchestrationProperties> settings) {
        if (!bundle.businessChat()) return null;
        var limits = settings.getObject().getAutonomy();
        var published = bundle.content();
        var policy = published.path("policy");
        var goal = published.path("goal");
        // A different live allowance must not silently widen a hash-pinned team release.
        if (limits == null || !limits.isEnabled() || !limits.isDefaultEnabled()
            || limits.getMaxActionsPerSegment() != policy.path("maxActionSteps").asInt(-1)
            || limits.getMaxWritesPerSegment() != policy.path("maxWriteSteps").asInt(-1)
            || limits.getMaxModelCallsPerSegment() != policy.path("maxModelCalls").asInt(-1)
            || limits.getMaxCorrectionsPerSegment() != policy.path("maxCorrections").asInt(-1)
            || limits.getSegmentSeconds() != policy.path("deadlineSeconds").asInt(-1)
            || limits.getMaxElapsedSeconds() != goal.path("maxElapsedSeconds").asInt(-1)
            || limits.getMaxConsecutiveNoProgress() != goal.path("maxConsecutiveNoProgress").asInt(-1)
            || limits.getMaxConsecutivePlannerFailures() != goal.path("maxConsecutivePlannerFailures").asInt(-1)
            || goal.path("continuationDelaySeconds").asInt(-1) != 0)
            throw new IllegalStateException("Conversation team requires its published active chat policy");
        return bundle.team(registries.getObject());
    }

    @Bean
    ConversationTeamCapabilities conversationTeamCapabilities(WorkflowAssistanceBundle bundle,
        ObjectProvider<SpecialistRegistry> registries, ObjectProvider<AIActionRegistry> actions,
        ObjectProvider<ConversationalAutonomyStep> admissions) {
        if (!bundle.businessChat()) return null;
        return ConversationTeamCapabilities.published(bundle, registries.getObject(), actions.getObject(), admissions.getObject().getOrder() - 1);
    }

    @Bean
    ConversationTeamGuard conversationTeamGuard(WorkflowAssistanceBundle bundle, ObjectProvider<ConversationTeam> teams,
        ObjectProvider<ConversationalAutonomyStep> admissions, ObjectProvider<BoundedWorkflowStep> workflows,
        ObjectProvider<ConversationTeamCapabilities> capabilities) {
        if (!bundle.businessChat()) return null;
        var team = teams.getObject();
        int order = admissions.getObject().getOrder() + 1;
        if (!team.definitionHash().equals(bundle.contentHash()) || order >= workflows.getObject().getOrder())
            throw new IllegalStateException("Conversation team requires the published bounded chat pipeline");
        return new ConversationTeamGuard(team, order, capabilities.getObject());
    }

    @Bean
    WorkerSupport workflowWorkerSupport(WorkflowAssistanceBundle bundle, ObjectMapper mapper,
        ObjectProvider<WorkflowAssistanceStatus.WorkerReadiness> hosts,
        ObjectProvider<AIActionRegistry> actions,
        ObjectProvider<ConnectorActionCatalogService> catalogs, @Value("${loomai.mcp.target-profile-id:}") String target) {
        if (!bundle.externalWorker()) return null;
        return new WorkerSupport(mapper, hosts, actions.getObject(), catalogs.getObject(), target);
    }

    // Resolve the host only at readback. Its own readiness owns durable storage, transport and budget checks.
    record WorkerSupport(ObjectMapper mapper, ObjectProvider<WorkflowAssistanceStatus.WorkerReadiness> hosts,
        AIActionRegistry active, ConnectorActionCatalogService catalog, String target) {
        boolean ready(WorkflowAssistanceBundle bundle, SpecialistRegistry registry) {
            var host = hosts.getIfUnique();
            if (host == null || target.isBlank()) return false;
            for (var id : bundle.externalIds()) if (!readyProfile(bundle, registry, id)) return false;
            return host.ready(bundle);
        }

        private boolean readyProfile(WorkflowAssistanceBundle bundle, SpecialistRegistry registry, String id) {
            var root = bundle.byId(id);
            bundle.registered(root, registry);
            var pins = bundle.workerActionPins();
            String status = bundle.worker(id).get("statusAction").textValue();
            for (var name : root.allowedActions()) {
                var metadata = active.findMetadata(name).orElse(null);
                var handler = active.findHandler(name).orElse(null);
                if (metadata == null || handler == null || metadata.isAnonymousAllowed() || metadata.isConfirmationRequired()
                    || metadata.getAccessMode() == null || status.equals(name) != (metadata.getAccessMode() == ActionAccessMode.READ)) return false;
                if (WorkflowAssistanceBundle.WORKER_PROPOSAL.equals(name)) {
                    if (handler instanceof ConnectorAIActionHandler) return false;
                    continue;
                }
                var definition = catalog.getCatalog().actions().stream().filter(a -> name.equals(a.name())).findFirst().orElse(null);
                if (!(handler instanceof ConnectorAIActionHandler) || definition == null || !"mcp-tool".equals(definition.adapterType())
                    || definition.accessMode() != metadata.getAccessMode() || definition.requiresConfirmation() || definition.anonymousAllowed()
                    || !matches(pins.get(name), mapper.valueToTree(definition.execution()))) return false;
            }
            return true;
        }

        private boolean matches(JsonNode pin, JsonNode execution) {
            var config = execution.path("mcp");
            if (!"mcp-tool".equals(execution.path("adapterType").textValue()) || !target.equals(config.path("targetProfileId").textValue())
                || !"BLOCK_RELEASE".equals(config.path("schemaDriftPolicy").textValue())
                || !execution.at("/retry/maxAttempts").isIntegralNumber() || execution.at("/retry/maxAttempts").longValue() != 1) return false;
            return pin.properties().stream().allMatch(field -> field.getValue().equals(config.get(field.getKey())));
        }
    }
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "loomai.configuration-assistant.protect-history", havingValue = "true")
    ai.fabric.chat.control.ConversationMessageProtection authoringMessageProtection(
        org.springframework.beans.factory.ObjectProvider<ai.fabric.execution.state.DurableExecutionSecurity> security) {
        return new ai.fabric.chat.control.ConversationMessageProtection() {
            private String binding(ai.fabric.chat.control.ConversationScope scope, String id) {
                return "canonical-authoring-message:" + security.getObject().canonicalHash(java.util.List.of(
                    scope.tenantId(), scope.deploymentId(), scope.conversationId(), scope.ownerId(), id));
            }
            public Body protect(ai.fabric.chat.control.ConversationScope scope, String id, Body body) {
                return new Body(security.getObject().protect(java.util.Map.of("content", body.content(), "metadata", body.metadata()), binding(scope, id)), java.util.Map.of());
            }
            @SuppressWarnings("unchecked")
            public Body unprotect(ai.fabric.chat.control.ConversationScope scope, String id, Body stored) {
                if (stored.content().isEmpty() && stored.metadata().isEmpty()) return stored;
                var decoded = security.getObject().unprotect(stored.content(), binding(scope, id));
                if (!(decoded.get("content") instanceof String text) || !(decoded.get("metadata") instanceof java.util.Map<?, ?> metadata))
                    throw new IllegalStateException("Authoring message protection is invalid.");
                return new Body(text, (java.util.Map<String, Object>) metadata);
            }
        };
    }
    @Bean
    SpecialistDirectOutputProjector workflowAnswerProjector(ObjectMapper mapper) {
        return SpecialistDirectOutputProjector.named("workflow-answer@1", (result, evidence) -> {
            var output = mapper.createObjectNode().put("answer", result.getMessage() == null ? "" : result.getMessage());
            output.set("work", mapper.valueToTree(result.getData().get("workflow")));
            return output;
        });
    }
}
