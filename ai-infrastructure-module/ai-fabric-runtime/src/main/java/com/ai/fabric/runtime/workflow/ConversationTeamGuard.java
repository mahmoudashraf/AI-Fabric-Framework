package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.pipeline.PipelineContext;
import ai.fabric.intent.orchestration.pipeline.PipelineStep;
import ai.fabric.intent.orchestration.request.OrchestrationRequestPurpose;
import ai.fabric.intent.orchestration.workflow.ConversationTeam;

/** Ordinary chat may not opt out of a published delegation-only role by selecting a different mode. */
record ConversationTeamGuard(ConversationTeam team, int order, ConversationTeamCapabilities capabilities) implements PipelineStep {
    @Override public String getStepName() { return "ConversationTeamGuard"; }
    @Override public int getOrder() { return order; }

    @Override public PipelineContext process(PipelineContext context) {
        if (context.getOrchestrationRequest() != null
            && context.getOrchestrationRequest().purpose() != OrchestrationRequestPurpose.GENERAL) return context;
        // A pending confirmation belongs to the existing governed confirmation lifecycle.
        if (context.getObservedPendingAction() != null) return context;
        var execution = context.getOrchestrationContext().getWorkflowExecution();
        if (execution == null || execution.authority().conversationTeam().orElse(null) != team || !capabilities.ready())
            return context.terminate(OrchestrationResult.error("CONVERSATION_TEAM_BINDING_REQUIRED"));
        return context;
    }
}
