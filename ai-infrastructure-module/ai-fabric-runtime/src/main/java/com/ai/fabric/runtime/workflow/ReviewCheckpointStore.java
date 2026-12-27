package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.state.DurableWorkflowCheckpointStore;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint.Step;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpointStore;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Persist the manager's terminal annotations alongside, never inside, an executed receipt. */
public final class ReviewCheckpointStore implements WorkflowCheckpointStore {
    private static final String REVIEW = "WORKFLOW_MANAGER_REVIEW";
    private final DurableWorkflowCheckpointStore durable;

    private ReviewCheckpointStore(DurableWorkflowCheckpointStore durable) { this.durable = durable; }

    public static WorkflowCheckpointStore forReviews(DurableWorkflowCheckpointStore store) {
        return store.externalGoal() || store.acceptsExternalAssignments() ? new ReviewCheckpointStore(store) : store;
    }

    @Override public boolean externalGoal() { return durable.externalGoal(); }
    @Override public boolean acceptsExternalAssignments() { return durable.acceptsExternalAssignments(); }
    @Override public void verifyLease(String id) { durable.verifyLease(id); }
    @Override public boolean create(WorkflowCheckpoint initial) { return durable.create(initial); }
    @Override public boolean recordFencedOutcome(String id, Step step) { return durable.recordFencedOutcome(id,step); }
    @Override public Optional<WorkflowCheckpoint> find(String id) {
        return durable.find(id).map(ReviewCheckpointStore::plannerView);
    }
    @Override public boolean compareAndSet(WorkflowCheckpoint expected, WorkflowCheckpoint next) {
        return durable.compareAndSet(journalView(expected), journalView(next));
    }

    public static Object managerReview(WorkflowCheckpoint work) {
        if (work == null || work.state() != WorkflowCheckpoint.State.COMPLETE || work.steps().isEmpty()) return null;
        var value = work.steps().getLast().observation().get("managerReview");
        if (!(value instanceof Map<?,?> selection) || !(selection.get("results") instanceof List<?> rows)) return null;
        // DurableExecutionSecurity preserves integers as BigInteger. Restore the SDK's exact
        // revision type without rounding, truncation or accepting string/decimal coercion.
        var results = new ArrayList<>();
        for (var row : rows) {
            if (!(row instanceof Map<?,?> result)) return null;
            var copy = new LinkedHashMap<Object,Object>(result);
            if (result.get("revision") instanceof BigInteger n) {
                if (n.signum() <= 0 || n.bitLength() > 31) return null;
                copy.put("revision", n.intValueExact());
            }
            results.add(copy);
        }
        var restored = new LinkedHashMap<Object,Object>(selection);
        restored.put("results",results);
        return restored;
    }

    // Framework 0.8.83 annotates the last step on COMPLETE. Split those annotations in the
    // same checkpoint CAS. Every prior parameter, effect and observation is still checked by the SDK.
    private static WorkflowCheckpoint journalView(WorkflowCheckpoint work) {
        if (work.state() != WorkflowCheckpoint.State.COMPLETE || work.steps().isEmpty()) return work;
        var last = work.steps().getLast();
        if (!(last.observation().get("managerReview") instanceof Map<?,?> review)) return work;
        var metadata = new LinkedHashMap<String,Object>();
        metadata.put("managerReview", review);
        var steps = new ArrayList<>(work.steps());
        for (int i=0; i<steps.size(); i++) {
            var step = steps.get(i);
            boolean preferred = step.assignment() && Boolean.TRUE.equals(step.observation().get("followUp"))
                && "COMPLETE".equals(step.observation().get("state"));
            if (i != steps.size()-1 && !preferred) continue;
            var data = new LinkedHashMap<>(step.observation());
            if (i == steps.size()-1) data.remove("managerReview");
            if (preferred) {
                if (metadata.put("followUpOperation", step.operationId()) != null)
                    throw new IllegalArgumentException("WORKFLOW_AMBIGUOUS_FOLLOW_UP");
                data.remove("followUp");
            }
            steps.set(i, step.observed(step.effect(), data, step.code()));
        }
        steps.add(new Step(work.workId()+":manager-review","metadata:manager-review",false,
            Map.of(), work.requestFingerprint(), WorkflowCheckpoint.Effect.EXECUTED, metadata, REVIEW));
        return work.withSteps(steps);
    }

    // A resumed final response must see the original assignment list, not a synthetic tool call.
    private static WorkflowCheckpoint plannerView(WorkflowCheckpoint work) {
        if (work.state() != WorkflowCheckpoint.State.COMPLETE || work.steps().size()<2) return work;
        var marker = work.steps().getLast();
        if (!REVIEW.equals(marker.code()) || !marker.operationId().equals(work.workId()+":manager-review")
            || !marker.action().equals("metadata:manager-review") || marker.write()) return work;
        var steps = new ArrayList<>(work.steps());
        var metadata = steps.removeLast().observation();
        for (int i=0; i<steps.size(); i++) {
            var step = steps.get(i);
            boolean preferred = step.assignment() && step.operationId().equals(metadata.get("followUpOperation"));
            if (i != steps.size()-1 && !preferred) continue;
            var data = new LinkedHashMap<>(step.observation());
            if (i == steps.size()-1) data.put("managerReview",metadata.get("managerReview"));
            if (preferred) data.put("followUp", true);
            steps.set(i,step.observed(step.effect(),data,step.code()));
        }
        return work.withSteps(steps);
    }
}
