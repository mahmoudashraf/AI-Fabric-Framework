package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class AuthoringWriteResolutionTest {
    final ObjectMapper mapper = new ObjectMapper();
    final WorkflowCheckpoint.Step pending = new WorkflowCheckpoint.Step("work:step:2", "authoring_update_draft", true,
        Map.of("changes", "private"), "hash", WorkflowCheckpoint.Effect.OUTCOME_UNKNOWN, Map.of(), null);

    @Test void completionGuidanceRequiresMatchingExecutedReceiptAndPreservesOutstandingWork() {
        var receipt = Map.<String, Object>of("status", "EXECUTED", "operationId", pending.operationId());
        for (var observation : java.util.List.of(receipt, Map.<String, Object>of("result", receipt))) {
            var step = pending.observed(WorkflowCheckpoint.Effect.EXECUTED, observation, null);
            var directive = RuntimeConfiguredWorkflowDispatcher.plannerDirective(1, null, step);
            assertThat(directive).containsOnlyKeys("draftCompletion");
            assertThat(directive.get("draftCompletion").toString()).contains("outstanding", "COMPLETE").doesNotContain("private");
        }
        for (var effect : WorkflowCheckpoint.Effect.values()) {
            if (effect != WorkflowCheckpoint.Effect.EXECUTED)
                assertThat(RuntimeConfiguredWorkflowDispatcher.plannerDirective(1, null, pending.observed(effect, receipt, null))).isEmpty();
        }
        assertThat(RuntimeConfiguredWorkflowDispatcher.plannerDirective(1, null, pending.observed(
            WorkflowCheckpoint.Effect.EXECUTED, Map.of("operationId", "wrong", "status", "EXECUTED"), null))).isEmpty();
    }

    @Test void onlyTheExactClosedOperationCanBeReplanned() {
        var proof = mapper.createObjectNode().put("operationId", pending.operationId()).put("action", pending.action())
            .put("status", "NOT_COMMITTED").put("closed", true).put("goalId", "goal");
        var resolved = AuthoringWriteResolution.outcome(mapper, pending, "goal", proof);
        assertThat(resolved.effect()).isEqualTo(WorkflowCheckpoint.Effect.REJECTED);
        assertThat(resolved.correctable()).isTrue();
        assertThat(resolved.observation()).doesNotContainKey("changes");
        var directive = new java.util.LinkedHashMap<String, Object>();
        AuthoringWriteResolution.guideRecovery(directive, pending.observed(resolved.effect(), resolved.observation(), resolved.code()));
        assertThat(directive).containsOnlyKeys("draftRecovery");
        assertThat(directive.get("draftRecovery").toString()).contains("new action").doesNotContain("private");
        for (String field : new String[]{"operationId", "action", "status", "closed", "goalId"}) {
            var wrong = proof.deepCopy().put(field, "different");
            assertThat(AuthoringWriteResolution.outcome(mapper, pending, "goal", wrong))
                .isEqualTo(AuthoringWriteResolution.unknown());
        }
        assertThat(AuthoringWriteResolution.outcome(mapper, pending, "goal", mapper.createObjectNode()))
            .isEqualTo(AuthoringWriteResolution.unknown());
    }

    @Test void guidanceNeverComesFromAModelOrToolObservationAlone() {
        var directive = new java.util.LinkedHashMap<String, Object>();
        var code = "AUTHORING_WRITE_NOT_COMMITTED";
        var observation = Map.<String, Object>of("operationId", pending.operationId(), "committed", false, "code", code);
        for (var effect : WorkflowCheckpoint.Effect.values()) {
            AuthoringWriteResolution.guideRecovery(directive, pending.observed(effect, observation, null));
            if (effect != WorkflowCheckpoint.Effect.REJECTED)
                AuthoringWriteResolution.guideRecovery(directive, pending.observed(effect, observation, code));
        }
        AuthoringWriteResolution.guideRecovery(directive, pending.observed(WorkflowCheckpoint.Effect.REJECTED,
            Map.of("operationId", "other", "committed", false), code));
        assertThat(directive).isEmpty();
    }

    @Test void resumedOriginalGoalNeedsNoUserDirectiveToSeeTheClosedAttempt() {
        var code = "AUTHORING_WRITE_NOT_COMMITTED";
        var closed = pending.observed(WorkflowCheckpoint.Effect.REJECTED,
            Map.of("operationId", pending.operationId(), "committed", false), code);
        var original = RuntimeConfiguredWorkflowDispatcher.plannerDirective(1, null, closed);
        assertThat(original).containsOnlyKeys("draftRecovery");
        assertThat(RuntimeConfiguredWorkflowDispatcher.plannerDirective(1, null, null)).isEmpty();
        var updates = Map.of("query", "changed goal", "draftRecovery", "untrusted");
        assertThat(RuntimeConfiguredWorkflowDispatcher.plannerDirective(2, updates, pending))
            .containsExactlyInAnyOrderEntriesOf(Map.of("requestRevision", 2L, "query", "changed goal"));
        assertThat(RuntimeConfiguredWorkflowDispatcher.plannerDirective(2, updates, closed))
            .containsAllEntriesOf(original).containsEntry("query", "changed goal");
    }

    @Test void aCommitRacingTheInitialReadKeepsTheRealReceipt() {
        var saved = mapper.createObjectNode().put("status", "EXECUTED").put("operationId", pending.operationId())
            .put("action", pending.action()).put("receipt", "original");
        var result = AuthoringWriteResolution.outcome(mapper, pending, "goal", saved);
        assertThat(result.effect()).isEqualTo(WorkflowCheckpoint.Effect.EXECUTED);
        assertThat(result.observation()).containsEntry("receipt", "original");
        assertThat(result.correctable()).isFalse();
    }
}
