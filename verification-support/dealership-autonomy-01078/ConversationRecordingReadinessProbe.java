import ai.fabric.chat.pipeline.ConversationRecordingStep;
import ai.fabric.intent.orchestration.OrchestrationContext;
import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.OrchestrationResultType;
import ai.fabric.intent.orchestration.pipeline.PipelineContext;
import ai.fabric.intent.orchestration.workflow.*;
import ai.fabric.intent.action.AIActionMetaData;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.action.invocation.GovernedActionInvocationOutcome;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** Offline characterization of the published recorder gate, not a recording or security acceptance test. */
public class ConversationRecordingReadinessProbe {
    public static void main(String[] args) {
        var recorder = new ConversationRecordingStep(null, null, null);
        var context = PipelineContext.from("Compare the returned vehicles", OrchestrationContext.builder()
            .userId("synthetic-readiness-owner").sessionId("synthetic-readiness-session")
            .conversationId("synthetic-readiness-conversation").build());
        var answer = OrchestrationResult.builder().type(OrchestrationResultType.INFORMATION_PROVIDED)
            .success(true).message("Synthetic approved answer").build();
        var clarification = OrchestrationResult.builder().type(OrchestrationResultType.CLARIFICATION_REQUIRED)
            .success(false).message("Synthetic business input needed").build();
        var recovery = OrchestrationResult.builder().type(OrchestrationResultType.INFORMATION_PROVIDED)
            .success(true).message("Synthetic available-context answer")
            .metadata(Map.of("answerSource", "AVAILABLE_CONTEXT_RECOVERY")).build();

        boolean standardSkipped = recorder.shouldSkip(context.toBuilder().intentResult(answer).build());
        boolean clarificationSkipped = recorder.shouldSkip(context.terminate(clarification));
        boolean recoverySkipped = recorder.shouldSkip(context.terminate(recovery));
        var boundActor = context.getOrchestrationContext().toBuilder().workflowExecution(binding()).build();
        boolean autonomySkipped = recorder.shouldSkip(context.toBuilder().orchestrationContext(boundActor).intentResult(answer).build()
            .withMetadata("conversationalAutonomy", Map.of("enabled", true, "execution", "ACTIVE_REQUEST"))
            .terminate(answer));
        boolean metadataOnlySkipped = recorder.shouldSkip(context
            .withMetadata("conversationalAutonomy", Map.of("enabled", true)).terminate(answer));
        if (standardSkipped || clarificationSkipped || recoverySkipped) {
            throw new AssertionError("Published recorder controls changed; inspect before interpreting autonomy.");
        }
        System.out.println("{\"probe\":\"published-recorder-gate-only\",\"standardSkipped\":" + standardSkipped
            + ",\"clarificationSkipped\":" + clarificationSkipped + ",\"availableContextRecoverySkipped\":" + recoverySkipped
            + ",\"successfulAutonomySkipped\":" + autonomySkipped + ",\"autonomyRecordingReady\":" + !autonomySkipped
            + ",\"unboundMetadataSkipped\":" + metadataOnlySkipped
            + ",\"liveChatTest\":false,\"ownershipAndEpochQualified\":false}");
    }

    private static WorkflowExecution binding() {
        var request = new BoundedWorkflowRunner.Request("offline-readiness", "request", "authority", "definition",
            Instant.now().plusSeconds(60), false);
        var policy = new WorkflowPolicy(true, 2, 1, 4, 1, Duration.ofSeconds(30),
            new WorkflowGoalPolicy(true, Duration.ofSeconds(60), Duration.ZERO, 4, 2, java.util.List.of()));
        var authority = new WorkflowExecution.Authority() {
            public boolean continueWithinRequest() { return true; }
            public boolean conversationalConfirmation() { return true; }
            public void verify(BoundedWorkflowRunner.Request actual) {
                if (!request.equals(actual)) throw new SecurityException("OFFLINE_PROBE_REQUEST_MISMATCH");
            }
            public String fingerprint(Map<String, Object> ignored) { return "offline-no-dispatch"; }
            public BoundedWorkflowRunner.Outcome reconcile(WorkflowCheckpoint.Step ignored) {
                throw new UnsupportedOperationException("This probe cannot dispatch or reconcile actions.");
            }
            public Map<String, Object> observation(AIActionMetaData metadata, ActionContext action,
                GovernedActionInvocationOutcome outcome) {
                throw new UnsupportedOperationException("This probe cannot observe real actions.");
            }
        };
        return new WorkflowExecution(request, policy,
            new ActiveTurnWorkflowCheckpointStore(request.workId(), () -> {}), authority);
    }
}
