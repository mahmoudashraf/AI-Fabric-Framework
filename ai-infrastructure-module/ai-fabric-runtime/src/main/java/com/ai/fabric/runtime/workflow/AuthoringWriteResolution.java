package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.orchestration.workflow.BoundedWorkflowRunner;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;

/** Interpret only private Platform outcomes for this reserved operation, never LLM observations. */
final class AuthoringWriteResolution {
    private AuthoringWriteResolution() {}

    record Lookup(String action, String operationId) {}

    private static final String NOT_COMMITTED = "AUTHORING_WRITE_NOT_COMMITTED";

    // Also covers a resumed checkpoint written before the planner understood a closed attempt.
    static void guideRecovery(Map<String, Object> directive, WorkflowCheckpoint.Step last) {
        var receipt = last.observation().get("result") instanceof Map<?, ?> nested ? nested : last.observation();
        if (last.write() && last.effect() == WorkflowCheckpoint.Effect.EXECUTED
            && AuthoringPlatformClient.WRITES.contains(last.action())
            && last.operationId().equals(receipt.get("operationId"))
            && "EXECUTED".equals(receipt.get("status"))) {
            directive.put("draftCompletion", "The last operation has a confirmed receipt. Compare its changes with the current request. "
                + "If all requested work is satisfied, choose COMPLETE now. Do not repeat the save or read again solely to confirm it. "
                + "Continue only for outstanding requested changes, required source coverage or unresolved validation findings.");
            return;
        }
        if (!last.write() || last.effect() != WorkflowCheckpoint.Effect.REJECTED || !NOT_COMMITTED.equals(last.code())
            || !AuthoringPlatformClient.WRITES.contains(last.action())
            || !last.operationId().equals(last.observation().get("operationId"))
            || !Boolean.FALSE.equals(last.observation().get("committed"))) return;
        directive.put("draftRecovery", "The Platform verified that the last draft operation made no change and closed it permanently. "
            + "Continue the user's current request now. Check the current draft if needed and use a new action for the remaining edit. "
            + "Do not reuse the old operation ID or ask the user to check receipts. Only ask for genuinely missing user decisions. "
            + "Report a save only with an executed receipt.");
    }

    static BoundedWorkflowRunner.Outcome outcome(ObjectMapper mapper, WorkflowCheckpoint.Step step, String goal,
                                                  com.fasterxml.jackson.databind.JsonNode body) {
        if (body == null || !step.write()
            || !step.operationId().equals(body.path("operationId").textValue())
            || !step.action().equals(body.path("action").textValue())) return unknown();
        if ("EXECUTED".equals(body.path("status").textValue()))
            return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.EXECUTED,
                mapper.convertValue(body, new TypeReference<Map<String, Object>>() {}), null, false);
        if ("NOT_COMMITTED".equals(body.path("status").textValue()) && body.path("closed").booleanValue()
            && goal != null && goal.equals(body.path("goalId").textValue())) {
            return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.REJECTED,
                Map.of("committed", false, "operationId", step.operationId(), "code", NOT_COMMITTED),
                NOT_COMMITTED, true);
        }
        return unknown();
    }

    static BoundedWorkflowRunner.Outcome unknown() {
        return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.OUTCOME_UNKNOWN, Map.of(),
            "AUTHORING_RECEIPT_UNRESOLVED", false);
    }
}
