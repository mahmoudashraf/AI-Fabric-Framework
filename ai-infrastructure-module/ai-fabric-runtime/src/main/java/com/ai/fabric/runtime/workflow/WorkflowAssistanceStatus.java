package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.specialist.SpecialistRegistry;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Readback is based on registered native definitions, not just environment variables. */
@Component
public class WorkflowAssistanceStatus implements HealthIndicator {
    /** Live local host, verification and delivery prerequisites for this exact published worker. */
    @FunctionalInterface
    public interface WorkerReadiness {
        boolean ready(WorkflowAssistanceBundle bundle);
        default Map<String,Object> drainStatus() { return Map.of(); }
    }
    @org.springframework.beans.factory.annotation.Autowired
    private BrainWorkflowStore store;
    @org.springframework.beans.factory.annotation.Autowired
    private ObjectProvider<RuntimeConfiguredWorkflowDispatcher> dispatchers;
    private final WorkflowAssistanceBundle bundle;
    private final ObjectProvider<ConversationTeamGuard> teams;
    private final ObjectProvider<WorkflowRuntimeConfiguration.WorkerSupport> workers;
    private final ObjectProvider<SpecialistRegistry> registries;
    private final AuthoringPlatformClient platform;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    private ObjectProvider<ai.fabric.execution.gateway.AIExecutionGateway> gateways;
    private ObjectProvider<ai.fabric.execution.gateway.DurableGoalExecutionHost> hosts;
    private ObjectProvider<com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes> budgets;
    @org.springframework.beans.factory.annotation.Autowired
    public void setDurableSupport(ObjectProvider<ai.fabric.execution.gateway.AIExecutionGateway> gateways,
        ObjectProvider<ai.fabric.execution.gateway.DurableGoalExecutionHost> hosts,
        ObjectProvider<com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes> budgets) {
        this.gateways = gateways; this.hosts = hosts; this.budgets = budgets;
    }
    public WorkflowAssistanceStatus(WorkflowAssistanceBundle bundle, ObjectProvider<SpecialistRegistry> registries,
        AuthoringPlatformClient platform, com.fasterxml.jackson.databind.ObjectMapper mapper,
        ObjectProvider<ConversationTeamGuard> teams, ObjectProvider<WorkflowRuntimeConfiguration.WorkerSupport> workers) {
        this.bundle = bundle; this.registries = registries; this.platform = platform; this.mapper = mapper;
        this.teams = teams; this.workers = workers;
    }
    public Map<String, Object> status() {
        if (!bundle.enabled()) return Map.of("enabled", false, "ready", !platform.enabled());
        var registry = registries.getIfAvailable();
        var content = bundle.content();
        // Management readback proves the published hash without publishing private receiver routes.
        com.fasterxml.jackson.databind.JsonNode profiles = content.path("profiles").deepCopy();
        for (var profile : profiles) {
            if (profile instanceof com.fasterxml.jackson.databind.node.ObjectNode item) item.remove("external");
        }
        var result = new java.util.LinkedHashMap<String, Object>(Map.of("enabled", true, "contractVersion", WorkflowAssistanceBundle.CONTRACT,
            "contentHash", bundle.contentHash(), "profiles", mapper.convertValue(profiles, Object.class),
            "policy", mapper.convertValue(content.path("policy"), Object.class),
            "taskBindings", mapper.convertValue(content.path("taskBindings"), Object.class)));
        if (bundle.applicationTask()) {
            boolean shared = store != null && store.ready();
            boolean ready = shared && registry != null && !platform.enabled() && !platform.releaseId().isBlank()
                && durable() && budgets.getIfUnique() != null;
            if (ready) {
                try {
                    for (var profile : bundle.profiles().values()) {
                        bundle.registered(profile, registry);
                        if (bundle.writesAllowed(profile) && !dispatchers.getObject().writeChannelReady(profile)) ready = false;
                    }
                }
                catch (RuntimeException mismatch) { ready = false; }
            }
            result.put("entryPoint", WorkflowAssistanceBundle.APPLICATION_TASK);
            result.put("workflowAuthority", "DELEGATED");
            result.put("checkpointStore", shared ? "BRAIN_CHAT_DATABASE" : "UNAVAILABLE");
            result.put("protectedWrites", ready && content.has("writeReceivers"));
            result.put("ready", ready);
            result.put("autonomousEnabled", ready);
            result.put("autonomousUnavailableReason", ready ? "" : shared ? "BACKGROUND_HOST_UNAVAILABLE" : "BRAIN_CHAT_DATABASE_REQUIRED");
            result.put("executionModes", ready ? List.of("AUTONOMOUS") : List.of());
            result.put("goal", mapper.convertValue(content.path("goal"), Object.class));
            return java.util.Collections.unmodifiableMap(result);
        }
        if (!bundle.authoring()) {
            boolean business = bundle.businessChat();
            boolean bound = registry != null && !platform.enabled() && bound(registry);
            result.put("entryPoint", content.get("entryPoint").textValue());
            result.put(business ? "teamBound" : "workerBound", bound);
            if (bundle.externalWorker()) {
                result.put("workerBound", bound);
                boolean chatStore = store != null && store.ready();
                result.put("assignmentBound", bound && chatStore && dispatchers != null && dispatchers.getIfUnique() != null
                    && budgets != null && budgets.getIfUnique() != null && !platform.releaseId().isBlank());
                result.put("checkpointStore", chatStore ? "BRAIN_CHAT_DATABASE" : "UNAVAILABLE");
            }
            if (bundle.externalWorker() && workers.getIfUnique() != null) {
                var host = workers.getIfUnique().hosts().getIfUnique();
                if (host != null) {
                    result.put("workerDrain", host.drainStatus());
                    result.put("workerBound", bound);
                    result.put("externalSpecialists", bundle.externalIds().stream().sorted().toList());
                }
            }
            result.put("ready", bound);
            result.put("autonomousEnabled", bound);
            result.put("autonomousUnavailableReason", bound ? "" : business ? "CONVERSATION_TEAM_UNAVAILABLE" : "EXTERNAL_WORKER_UNAVAILABLE");
            result.put("executionModes", bound ? List.of("AUTONOMOUS") : List.of());
            return java.util.Collections.unmodifiableMap(result);
        }
        boolean ready = registry != null && platform.enabled();
        if (bundle.managed()) {
            result.put("managedTeam", content.path("managedTeam"));
            try {
                if (ready) for (var binding : content.path("taskBindings"))
                    bundle.authoringTeam(binding.path("task").asText(), registry);
            } catch (RuntimeException incompatible) { ready = false; }
        }
        boolean publishedGoal = false;
        for (var profile : bundle.profiles().values()) {
            var definition = registry == null ? null : registry.find(profile.specialist()).orElse(null);
            ready &= definition != null && definition.executionProfile().workflowPolicy().enabled();
            publishedGoal |= definition != null && definition.executionProfile().workflowPolicy().goalMode();
        }
        result.put("ready", ready);
        result.put("workflowAuthorityCapabilities", bundle.managed() && platform.enabled()
            ? List.of("CONTINUOUS", "RENEWABLE_V1") : List.of("CONTINUOUS"));
        boolean autonomous = ready && publishedGoal && durable() && budgets.getIfAvailable() != null;
        result.put("autonomousEnabled", autonomous);
        result.put("autonomousUnavailableReason", autonomous ? "" : !publishedGoal ? "PUBLISHED_GOAL_POLICY_DISABLED" : "DURABLE_GOAL_HOST_UNAVAILABLE");
        result.put("executionModes", autonomous ? java.util.List.of("BOUNDED", "AUTONOMOUS") : java.util.List.of("BOUNDED"));
        result.put("goal", mapper.convertValue(content.path("goal"), Object.class));
        return java.util.Collections.unmodifiableMap(result);
    }

    private boolean durable() {
        return gateways != null && gateways.getIfAvailable() instanceof ai.fabric.execution.gateway.DurableAIExecutionGateway
            && hosts.getIfUnique() != null;
    }

    private boolean bound(SpecialistRegistry registry) {
        try {
            if (bundle.businessChat()) {
                var guard = teams.getIfUnique();
                return guard != null && guard.capabilities().ready() && guard.team().equals(bundle.team(registry))
                    && (!bundle.externalWorker() || workers.getIfUnique() != null && durable() && workers.getIfUnique().ready(bundle, registry));
            }
            var worker = workers.getIfUnique();
            return worker != null && durable() && worker.ready(bundle, registry);
        } catch (RuntimeException unavailable) {
            // A failed dependency check must not expose private configuration in the health response.
            return false;
        }
    }
    @Override public Health health() {
        var state = status();
        return (Boolean.TRUE.equals(state.get("ready")) ? Health.up() : Health.down())
            .withDetails(state).build();
    }
}
