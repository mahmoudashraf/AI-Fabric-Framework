package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.action.AIActionMetaData;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.action.invocation.GovernedActionInvocationOutcome;
import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.control.OrchestrationTurnGuard;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import ai.fabric.intent.orchestration.workflow.WorkflowBoundary;
import com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.web.server.ResponseStatusException;

/** One fenced segment. No identity or positive decision survives the segment. */
final class WorkflowSegmentGuard implements RuntimeBudgetTurnScopes.SegmentGuard, AutoCloseable {
    enum Strategy { DELEGATED, CONTINUOUS, RENEWABLE }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(WorkflowSegmentGuard.class);
    private final Clock clock;
    private final Instant deadline;
    private final OrchestrationTurnGuard turn;
    private final Runnable fence;
    private final Runnable renew;
    private final Strategy strategy;
    private final AtomicReference<String> failure = new AtomicReference<>();
    private final String attempt = java.util.UUID.randomUUID().toString();
    private volatile boolean open = true;

    WorkflowSegmentGuard(Clock clock, Instant deadline, OrchestrationTurnGuard turn, Runnable fence,
                         Strategy strategy, Runnable renew) {
        this.clock = Objects.requireNonNull(clock);
        this.deadline = Objects.requireNonNull(deadline);
        this.turn = Objects.requireNonNull(turn);
        this.fence = Objects.requireNonNull(fence);
        this.strategy = Objects.requireNonNull(strategy);
        if ((strategy == Strategy.DELEGATED) != (renew == null))
            throw new IllegalArgumentException("WORKFLOW_ISSUER_MISMATCH");
        this.renew = renew;
    }

    @Override public void verifyActive() {
        if (!open) throw new OrchestrationControlException("AUTHORING_SEGMENT_RELEASED", "The segment lease was released.");
        if (!clock.instant().isBefore(deadline)) throw new WorkflowAllowance.Stop("WORKFLOW_AUTHORITY_EXPIRED");
        if (failure.get() != null) throw denied(failure.get());
    }

    private void checkFence() {
        verifyActive();
        turn.verifyBeforeOrchestration();
        fence.run();
        verifyActive();
    }

    @Override public void verifyCheckpoint() { verifyBoundary(WorkflowBoundary.LOOP); }
    @Override public void verifyBeforeOrchestration() { verifyBoundary(WorkflowBoundary.ORCHESTRATION); }

    @Override public void verifyBoundary(WorkflowBoundary boundary) {
        // A DELEGATE decision still has its own live guard. Rechecking an already
        // bound profile, not granting a new assignment, only inspects pinned metadata.
        boolean local = strategy == Strategy.DELEGATED || boundary.checkpoint()
            || strategy == Strategy.RENEWABLE && switch (boundary) {
                case ASSIGNMENT_PENDING, ASSIGNMENT_PROFILE, ASSIGNMENT_RESULT -> true;
                default -> false;
            };
        long started = System.nanoTime();
        boolean allowed = false;
        try {
            checkFence();
            if (!local) {
                try { renew.run(); }
                catch (ResponseStatusException rejected) {
                    throw denied(rejected.getStatusCode().value() == 401 ? "AUTHORING_REAUTHENTICATION_REQUIRED" : "AUTHORING_AUTHORITY_UNAVAILABLE");
                }
                catch (IllegalStateException unavailable) { throw denied("AUTHORING_AUTHORITY_UNAVAILABLE"); }
                // Controls and the original, non-extendible lease may have changed during I/O.
                checkFence();
            }
            allowed = true;
        } finally {
            LOG.info("workflow_authority attempt={} strategy={} reason={} local={} allowed={} elapsedMs={}",
                attempt, strategy, boundary, local, allowed, (System.nanoTime() - started) / 1_000_000);
        }
    }

    private OrchestrationControlException denied(String code) {
        failure.compareAndSet(null, code);
        return new OrchestrationControlException(code, "Current authority must be restored before work continues.");
    }

    String failure() { return failure.get(); }

    @Override public void verifyBeforeAction(AIActionMetaData metadata, ActionContext context) {
        verifyBoundary(WorkflowBoundary.DISPATCH);
        turn.verifyBeforeAction(metadata, context);
    }
    @Override public void afterAction(AIActionMetaData metadata, ActionContext context, GovernedActionInvocationOutcome outcome) {
        turn.afterAction(metadata, context, outcome);
    }
    @Override public void verifyBeforeResultCommit() {
        verifyBoundary(WorkflowBoundary.RESULT_COMMIT);
        turn.verifyBeforeResultCommit();
    }
    @Override public void verifyBeforeResultCommit(OrchestrationResult result) {
        verifyBoundary(WorkflowBoundary.RESULT_COMMIT);
        turn.verifyBeforeResultCommit(result);
    }
    @Override public void close() { open = false; }
}
