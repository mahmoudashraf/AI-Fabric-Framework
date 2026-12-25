package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.intent.action.AIActionRegistry;
import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.invocation.GovernedActionInvocationSupport;
import ai.fabric.intent.orchestration.OrchestrationAuthContextResolver;
import ai.fabric.intent.orchestration.capability.EffectiveCapabilityProfile;
import ai.fabric.intent.orchestration.pipeline.PipelineContext;
import ai.fabric.intent.orchestration.pipeline.PipelineStep;
import ai.fabric.intent.orchestration.request.OrchestrationRequestPurpose;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Narrow the turn before the framework fingerprints its authority and intersects each delegated profile. */
record ConversationTeamCapabilities(List<Grant> grants, AIActionRegistry actions, int order) implements PipelineStep {
    record Grant(Set<String> scopes, Set<String> reads, Set<String> writes) {}

    static ConversationTeamCapabilities published(WorkflowAssistanceBundle bundle, SpecialistRegistry specialists,
        AIActionRegistry actions, int order) {
        var grants = bundle.profiles().values().stream().filter(profile -> profile.delegatedProfiles().isEmpty()
            && !bundle.externalIds().contains(profile.id())).map(profile -> {
            var capability = bundle.registered(profile, specialists).definition().executionProfile().requestedCapabilities();
            // These exact references grant the internal profile access, not additional applicant permissions.
            var scopes = new LinkedHashSet<>(profile.requiredScopes());
            scopes.remove("specialist:" + profile.specialist());
            profile.allowedActions().forEach(name -> scopes.remove("action:" + name));
            return new Grant(Set.copyOf(scopes), capability.requestableReadActions(), capability.proposableWriteActions());
        }).toList();
        return new ConversationTeamCapabilities(grants, actions, order);
    }

    boolean ready() {
        return grants.stream().allMatch(grant -> grant.reads().stream().allMatch(name -> registered(name, true))
            && grant.writes().stream().allMatch(name -> registered(name, false)));
    }

    private boolean registered(String name, boolean read) {
        return actions.findMetadata(name).map(meta -> meta.getAccessMode() != null
            && (meta.getAccessMode() == ActionAccessMode.READ) == read).orElse(false);
    }

    @Override public String getStepName() { return "ConversationTeamCapabilities"; }
    @Override public int getOrder() { return order; }

    @Override public PipelineContext process(PipelineContext context) {
        if (context.getOrchestrationRequest() != null
            && context.getOrchestrationRequest().purpose() != OrchestrationRequestPurpose.GENERAL) return context;
        var original = context.getOrchestrationContext();
        if (original.getWorkflowExecution() != null || context.getObservedPendingAction() != null) return context;
        var scopes = OrchestrationAuthContextResolver.from(original).getGrantedScopes();
        var effective = GovernedActionInvocationSupport.effectiveProfile(actions, context, original);
        var reads = new LinkedHashSet<String>();
        var writes = new LinkedHashSet<String>();
        for (var grant : grants) {
            if (!grant.scopes().isEmpty() && (scopes == null || !scopes.containsAll(grant.scopes()))) continue;
            reads.addAll(grant.reads());
            writes.addAll(grant.writes());
        }
        reads.retainAll(effective.executableReadActions());
        writes.retainAll(effective.proposableWriteActions());
        var visible = new LinkedHashSet<>(reads);
        visible.addAll(writes);
        var narrowed = new EffectiveCapabilityProfile(effective.profile(), effective.mode(), effective.retrievalEnabled(),
            effective.effectiveVectorSpaces(), visible, reads, writes,
            effective.ragBudgets(), effective.readActionResolutionPolicy(), effective.profileHash());
        return context.toBuilder().effectiveCapabilityProfile(narrowed).build();
    }
}
