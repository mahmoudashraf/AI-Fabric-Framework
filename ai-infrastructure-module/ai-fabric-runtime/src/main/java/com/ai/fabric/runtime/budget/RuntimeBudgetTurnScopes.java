package com.ai.fabric.runtime.budget;

import ai.fabric.intent.action.AIActionMetaData;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.OrchestrationResultType;
import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.control.OrchestrationTurnGuard;
import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.ProviderBudgetLedger.ChatReceipt;
import com.ai.fabric.budget.openai.OpenAiBudgetException;
import com.ai.fabric.budget.openai.OpenAiBudgetInvocation;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Synchronous host boundary only. The resolver must capture the observer before SDK dispatch, attach it
 * to that immutable operation and invoke it on failure/completion. Pass this instance as the native Capture.
 * Ledger authorization never consults this context. Unpropagated async query paths are unsupported.
 */
public final class RuntimeBudgetTurnScopes implements OpenAiBudgetInvocation.Capture {
    public static final String INTERRUPTION_KEY = "budgetInterruption";
    public static final String REPORTED_OUTCOME_KEY = "budgetInterruptedOutcome";
    public static final String INTERRUPTION_CODE = "PROVIDER_BUDGET_INTERRUPTED";
    public static final int MAX_PROVIDER_OBSERVATIONS = 64;
    private static final String INTERRUPTION_MESSAGE = "Provider spending was interrupted; actions may already have completed.";
    private final RuntimeBudgetBindingService budgets;
    private final ThreadLocal<Turn> current = new ThreadLocal<>();
    private final ThreadLocal<EmbeddingWork> indexing = new ThreadLocal<>();

    public RuntimeBudgetTurnScopes(RuntimeBudgetBindingService budgets) {
        this.budgets = Objects.requireNonNull(budgets);
    }

    public Turn openChat(RuntimeResolvedIdentity verifiedIdentity, OrchestrationTurnGuard delegate) {
        requireNoScope();
        try {
            return open(budgets.recordVerifiedChatIngress(verifiedIdentity), delegate);
        } catch (BudgetException denied) {
            throw control(denied);
        } catch (RuntimeBudgetBindingException denied) {
            throw control(denied);
        }
    }

    /** Synchronous specialist tasks share the existing accounting turn, not chat authorization. */
    public Turn openTask(RuntimeResolvedIdentity verifiedIdentity, String taskCode) {
        requireNoScope();
        try {
            return open(budgets.recordVerifiedTaskIngress(verifiedIdentity, taskCode), null);
        } catch (BudgetException denied) {
            throw control(denied);
        } catch (RuntimeBudgetBindingException denied) {
            throw control(denied);
        }
    }

    /** Only for a task co-hosted with a worker. The receipt is minted here, never accepted from the client. */
    public Turn openIsolatedTask(RuntimeResolvedIdentity verifiedIdentity, String taskCode) {
        requireNoScope();
        try {
            var receipt = budgets.recordVerifiedTaskIngress(verifiedIdentity, taskCode, true);
            var turn = new Turn(receipt, null, new AtomicReference<>(), new CompletionObservations(), true,
                Objects.requireNonNull(receipt.serverAttemptId()));
            current.set(turn);
            return turn;
        } catch (BudgetException denied) {
            throw control(denied);
        } catch (RuntimeBudgetBindingException denied) {
            throw control(denied);
        }
    }

    public Turn openSuggestions(RuntimeResolvedIdentity verifiedIdentity) {
        requireNoScope();
        try {
            return open(budgets.recordVerifiedSuggestionsIngress(verifiedIdentity), null);
        } catch (BudgetException denied) {
            throw control(denied);
        } catch (RuntimeBudgetBindingException denied) {
            throw control(denied);
        }
    }

    /** Open on the inference worker itself; never borrow a customer-serving chat scope. */
    public Turn openAuthoring(RuntimeResolvedIdentity verifiedIdentity) {
        return openAuthoring(verifiedIdentity, null);
    }

    public Turn openAuthoring(RuntimeResolvedIdentity verifiedIdentity, OrchestrationTurnGuard guard) {
        requireNoScope();
        try {
            return open(budgets.recordVerifiedAuthoringIngress(verifiedIdentity), guard);
        } catch (BudgetException denied) {
            throw control(denied);
        } catch (RuntimeBudgetBindingException denied) {
            throw control(denied);
        }
    }

    /** Restore an already-admitted durable root; every native exchange still reserves its own usage. */
    public Turn openGoalSegment(RuntimeResolvedIdentity identity, ChatReceipt rootReceipt, OrchestrationTurnGuard guard) {
        return openSegment(identity, rootReceipt, guard, "configuration:author");
    }

    public Turn openApplicationSegment(RuntimeResolvedIdentity identity, ChatReceipt rootReceipt, OrchestrationTurnGuard guard) {
        return openSegment(identity, rootReceipt, guard, com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle.APPLICATION_SCOPE);
    }

    public Turn openWorkerSegment(RuntimeResolvedIdentity identity, ChatReceipt rootReceipt, OrchestrationTurnGuard guard) {
        return openSegment(identity, rootReceipt, guard, "worker:start");
    }

    private Turn openSegment(RuntimeResolvedIdentity identity, ChatReceipt rootReceipt, OrchestrationTurnGuard guard, String requiredScope) {
        requireNoScope();
        var auth = Objects.requireNonNull(identity).getAuthContext();
        var scope = budgets.scope();
        if (rootReceipt == null || guard == null || auth == null
            || !scope.customerId().equals(auth.getCustomerId()) || !scope.deploymentId().equals(auth.getDeploymentId())
            || !auth.getGrantedScopes().contains(requiredScope)
            || !"TRUSTED_BACKEND".equals(String.valueOf(auth.getCallerType()))
            || !"PRIVATE_RUNTIME_BACKEND_MEDIATED".equals(String.valueOf(auth.getAuthMode()))
            || auth.getExpiresAt() == null || !java.time.Instant.now().isBefore(auth.getExpiresAt()))
            throw new IllegalArgumentException("RUNTIME_BUDGET_GOAL_AUTHORITY_REQUIRED");
        try {
            if (rootReceipt.trackedTurn() == null) budgets.requireActive();
            else if ("configuration:author".equals(requiredScope)) {
                rootReceipt = budgets.trackedAuthoringSegment(rootReceipt, identity);
            }
            else {
                boolean application = com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle.APPLICATION_SCOPE.equals(requiredScope);
                if (!application && !"worker:start".equals(requiredScope))
                    throw new BudgetException(BudgetException.Code.SCOPE_MISMATCH);
                budgets.requireTrackedTurn(rootReceipt.trackedTurn(), auth, application ? "chat:query" : requiredScope);
            }
            Turn turn = new Turn(rootReceipt, guard, new AtomicReference<>(), new CompletionObservations(), true, null);
            current.set(turn);
            return turn;
        }
        catch (BudgetException denied) { throw control(denied); }
        catch (RuntimeBudgetBindingException denied) { throw control(denied); }
    }

    public Turn openDocumentEvaluation(RuntimeResolvedIdentity verifiedIdentity) {
        requireNoScope();
        try { return open(budgets.recordVerifiedDocumentEvaluationIngress(verifiedIdentity), null); }
        catch (BudgetException denied) { throw control(denied); }
        catch (RuntimeBudgetBindingException denied) { throw control(denied); }
    }

    /** Capture at model resolution, not inside an interceptor/SDK async callback on another thread. */
    @Override
    public OpenAiBudgetInvocation capture(OpenAiBudgetInvocation.Operation operation) {
        if (operation == null || operation == OpenAiBudgetInvocation.Operation.UNSUPPORTED) {
            throw new OpenAiBudgetException(OpenAiBudgetException.Code.UNSUPPORTED_REQUEST);
        }
        Turn turn = current.get();
        if (turn != null) {
            var trackedTurn = turn.receipt == null ? null : turn.receipt.trackedTurn();
            long started = System.nanoTime();
            return new OpenAiBudgetInvocation(UUID.randomUUID(), turn::observeFailure, completion -> {
                turn.observations.add(completion);
                org.slf4j.LoggerFactory.getLogger(RuntimeBudgetTurnScopes.class).info(
                    "provider_attempt operation={} elapsedMs={}", operation, (System.nanoTime() - started) / 1_000_000);
            }, turn.taskIngressId, trackedTurn);
        }
        EmbeddingWork work = indexing.get();
        if (work != null && operation == OpenAiBudgetInvocation.Operation.EMBEDDING) {
            return new OpenAiBudgetInvocation(UUID.randomUUID(), work::observeFailure);
        }
        throw new OpenAiBudgetException(OpenAiBudgetException.Code.INVOCATION_CONTEXT_REQUIRED);
    }

    /** Internal readback on the current worker; never automatically added to conversational results. */
    public Optional<ProviderDiagnostics> currentProviderDiagnostics() {
        Turn turn = current.get();
        return turn == null ? Optional.empty() : Optional.of(turn.providerDiagnostics());
    }

    /** A durable submission must not capture this request's process-local turn in an executor decorator. */
    public AutoCloseable detachForDurableScheduling() {
        Turn parent = current.get();
        if (parent != null) parent.requireOwnerScope();
        current.remove();
        return () -> {
            if (current.get() != null) throw new IllegalStateException("RUNTIME_BUDGET_DURABLE_SCHEDULING_SCOPE_LEAK");
            if (parent != null) current.set(parent);
        };
    }

    /** Parent must open this inside the actual indexing worker, not on its enqueueing thread. */
    public EmbeddingWork openIndexingWork() {
        return openEmbeddingWork();
    }

    /** A verified synchronous retrieval surface may spend on embeddings, never generation. */
    public EmbeddingWork openEmbeddingRead() {
        return openEmbeddingWork();
    }

    private EmbeddingWork openEmbeddingWork() {
        requireNoScope();
        budgets.requireActive();
        var work = new EmbeddingWork();
        indexing.set(work);
        return work;
    }

    void verifyIndexingBeforeVectorWrite() {
        EmbeddingWork work = indexing.get();
        if (work == null) throw new IllegalStateException("RUNTIME_BUDGET_INDEX_WORK_SCOPE_REQUIRED");
        work.verifyComplete();
    }

    private Turn open(ChatReceipt receipt, OrchestrationTurnGuard delegate) {
        Turn turn = new Turn(receipt, delegate);
        current.set(turn);
        return turn;
    }

    private void requireNoScope() {
        if (current.get() != null || indexing.get() != null) throw new IllegalStateException("RUNTIME_BUDGET_NESTED_TURN_UNSUPPORTED");
    }

    /** Explicit child-task propagation; shares the paid turn, never admits another chat. */
    public Runnable propagateTask(Runnable task) {
        Turn parent = current.get();
        if (parent == null) return task;
        return () -> {
            requireNoScope();
            Turn child = new Turn(parent.receipt, parent.delegate, parent.interruption, parent.observations, parent.stopAfterDenial, parent.taskIngressId);
            current.set(child);
            try (child) {
                try {
                    child.verifyBeforeOrchestration();
                    task.run();
                } catch (RuntimeException failure) {
                    if (task instanceof java.util.concurrent.Future<?> future) future.cancel(false);
                    throw failure;
                }
            }
        };
    }

    private static OrchestrationControlException control(BudgetException denied) {
        return new OrchestrationControlException("PROVIDER_BUDGET_" + denied.code().name(), "Provider budget admission was denied.");
    }

    private static OrchestrationControlException control(RuntimeBudgetBindingException denied) {
        return new OrchestrationControlException("PROVIDER_BUDGET_" + denied.code().name(), "Provider budget admission was denied.");
    }

    public record BudgetInterruption(String code, UUID operationId, UUID providerAttemptId, BudgetException.Code budgetCode,
                                     OpenAiBudgetException.Code guardCode) { }
    public record ReportedOutcome(OrchestrationResultType type, boolean success, String errorCode) { }

    /** Bounded metadata snapshot. Null observation fields mean unavailable, not zero/false. */
    public record ProviderDiagnostics(List<OpenAiBudgetInvocation.Completion> observations, long droppedObservations) {
        public ProviderDiagnostics { observations = List.copyOf(observations); }
    }

    private static final class CompletionObservations {
        private final ArrayDeque<OpenAiBudgetInvocation.Completion> values = new ArrayDeque<>();
        private long dropped;

        synchronized void add(OpenAiBudgetInvocation.Completion completion) {
            Objects.requireNonNull(completion);
            if (values.size() == MAX_PROVIDER_OBSERVATIONS) {
                values.removeFirst();
                if (dropped < Long.MAX_VALUE) dropped++;
            }
            values.addLast(completion);
        }

        synchronized ProviderDiagnostics snapshot() { return new ProviderDiagnostics(List.copyOf(values), dropped); }
    }

    private static BudgetInterruption interruption(OpenAiBudgetInvocation.Denial failure) {
        Objects.requireNonNull(failure);
        return new BudgetInterruption(INTERRUPTION_CODE, failure.operationId(), failure.attemptId(), failure.budgetCode(), failure.guardCode());
    }

    public final class EmbeddingWork implements AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final AtomicReference<BudgetInterruption> failure = new AtomicReference<>();
        private EmbeddingWork() { }
        private void observeFailure(OpenAiBudgetInvocation.Denial denied) { failure.compareAndSet(null, RuntimeBudgetTurnScopes.interruption(denied)); }
        public Optional<BudgetInterruption> interruption() { return Optional.ofNullable(failure.get()); }
        /** Call before marking the indexing work successful, even if an embedding layer swallowed a failure. */
        public void verifyComplete() {
            requireOwner();
            if (failure.get() != null) throw new OrchestrationControlException(INTERRUPTION_CODE, "Provider-funded indexing was interrupted.");
        }
        private void requireOwner() {
            if (Thread.currentThread() != owner || indexing.get() != this) {
                throw new IllegalStateException("RUNTIME_BUDGET_INDEX_WORK_SCOPE_REQUIRED");
            }
        }
        @Override public void close() { requireOwner(); indexing.remove(); }
    }

    /** A durable segment with a local, revocable fence in addition to full live authorization. */
    public interface SegmentGuard extends OrchestrationTurnGuard {
        default void verifyActive() {}
        void verifyCheckpoint();
        default void verifyBoundary(ai.fabric.intent.orchestration.workflow.WorkflowBoundary boundary) {
            if (boundary.checkpoint()) verifyCheckpoint();
            else verifyBeforeOrchestration();
        }
    }

    public final class Turn implements OrchestrationTurnGuard, AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final ChatReceipt receipt;
        private final UUID taskIngressId;
        private final OrchestrationTurnGuard delegate;
        private final AtomicReference<BudgetInterruption> interruption;
        private final boolean stopAfterDenial;
        private final CompletionObservations observations;

        private Turn(ChatReceipt receipt, OrchestrationTurnGuard delegate) {
            this(receipt, delegate, new AtomicReference<>(), new CompletionObservations(), false, null);
        }

        private Turn(ChatReceipt receipt, OrchestrationTurnGuard delegate, AtomicReference<BudgetInterruption> interruption,
                     CompletionObservations observations, boolean stopAfterDenial, UUID taskIngressId) {
            this.receipt = receipt;
            this.taskIngressId = taskIngressId;
            this.delegate = delegate;
            this.interruption = interruption;
            this.observations = observations;
            this.stopAfterDenial = stopAfterDenial;
        }

        public Optional<ChatReceipt> chatReceipt() { return Optional.ofNullable(receipt); }
        public Optional<BudgetInterruption> interruption() { return Optional.ofNullable(interruption.get()); }
        public ProviderDiagnostics providerDiagnostics() { return observations.snapshot(); }

        private void observeFailure(OpenAiBudgetInvocation.Denial failure) {
            interruption.compareAndSet(null, RuntimeBudgetTurnScopes.interruption(failure));
        }

        @Override
        public void verifyBeforeOrchestration() {
            verifyBudget();
            if (delegate != null) delegate.verifyBeforeOrchestration();
        }

        public void verifyCheckpoint() {
            if (!(delegate instanceof SegmentGuard segment)) {
                verifyBeforeOrchestration();
                return;
            }
            verifyBudget();
            segment.verifyCheckpoint();
        }

        public void verifyBoundary(ai.fabric.intent.orchestration.workflow.WorkflowBoundary boundary) {
            verifyBudget();
            if (delegate instanceof SegmentGuard segment) segment.verifyBoundary(boundary);
            else if (delegate != null) delegate.verifyBeforeOrchestration();
        }

        private void verifyBudget() {
            requireOwnerScope();
            // Yield an expired segment for normal lease renewal before checking its matching receipt.
            if (receipt != null && receipt.trackedTurn() != null && delegate instanceof SegmentGuard segment)
                segment.verifyActive();
            try {
                if (receipt != null && receipt.trackedTurn() != null) budgets.requireTrackedTurn(receipt.trackedTurn(), null, null);
                else budgets.requireActive();
            }
            catch (BudgetException denied) { throw control(denied); }
            catch (RuntimeBudgetBindingException denied) { throw control(denied); }
            var denied = interruption.get();
            if (stopAfterDenial && denied != null)
                throw new OrchestrationControlException(denied.budgetCode() == null ? INTERRUPTION_CODE
                    : "PROVIDER_BUDGET_" + denied.budgetCode().name(), "Provider spending must be restored before work continues.");
        }

        @Override
        public void verifyBeforeAction(AIActionMetaData metadata, ActionContext context) {
            // Budget admission is not authority to revoke an already-authorized nonpaid action.
            if (delegate != null) delegate.verifyBeforeAction(metadata, context);
        }

        @Override
        public void afterAction(AIActionMetaData metadata, ActionContext context,
                ai.fabric.intent.action.invocation.GovernedActionInvocationOutcome outcome) {
            if (delegate != null) delegate.afterAction(metadata, context, outcome);
        }

        @Override
        public void verifyBeforeResultCommit() {
            if (delegate != null) delegate.verifyBeforeResultCommit();
        }

        @Override
        public void verifyBeforeResultCommit(OrchestrationResult result) {
            requireOwnerScope();
            if (delegate != null) delegate.verifyBeforeResultCommit(result);
            BudgetInterruption denied = interruption.get();
            if (denied == null) return;
            Objects.requireNonNull(result, "Result-aware budget completion requires the original result.");
            var metadata = copy(result.getMetadata());
            Object original = metadata.get(REPORTED_OUTCOME_KEY);
            if (!(denied.equals(metadata.get(INTERRUPTION_KEY)) && original instanceof ReportedOutcome)) {
                original = new ReportedOutcome(result.getType(), result.isSuccess(), result.getErrorCode());
            }
            metadata.put(REPORTED_OUTCOME_KEY, original);
            metadata.put(INTERRUPTION_KEY, denied);
            result.setMetadata(Collections.unmodifiableMap(metadata));
            var sanitized = copy(result.getSanitizedPayload());
            var sanitizedMetadata = copyMap(sanitized.get("metadata"));
            sanitizedMetadata.put(REPORTED_OUTCOME_KEY, original);
            sanitizedMetadata.put(INTERRUPTION_KEY, denied);
            sanitized.put("metadata", sanitizedMetadata);
            sanitized.put("success", false);
            sanitized.put("type", OrchestrationResultType.ERROR.name());
            sanitized.put("errorCode", INTERRUPTION_CODE);
            sanitized.put("answer", INTERRUPTION_MESSAGE);
            sanitized.put("safeSummary", INTERRUPTION_MESSAGE);
            sanitized.put("message", INTERRUPTION_MESSAGE);
            result.setSanitizedPayload(sanitized);
            result.setSuccess(false);
            result.setType(OrchestrationResultType.ERROR);
            result.setErrorCode(INTERRUPTION_CODE);
            result.setMessage(INTERRUPTION_MESSAGE);
        }

        private void requireOwnerScope() {
            if (Thread.currentThread() != owner || current.get() != this) {
                throw new IllegalStateException("RUNTIME_BUDGET_SYNCHRONOUS_TURN_SCOPE_REQUIRED");
            }
        }

        @Override
        public void close() {
            requireOwnerScope();
            current.remove();
        }
    }

    private static LinkedHashMap<String, Object> copy(Map<String, Object> source) {
        return source == null ? new LinkedHashMap<>() : new LinkedHashMap<>(source);
    }

    private static LinkedHashMap<String, Object> copyMap(Object source) {
        var result = new LinkedHashMap<String, Object>();
        if (source instanceof Map<?, ?> map) {
            map.forEach((key, value) -> { if (key instanceof String text) result.put(text, value); });
        }
        return result;
    }
}
