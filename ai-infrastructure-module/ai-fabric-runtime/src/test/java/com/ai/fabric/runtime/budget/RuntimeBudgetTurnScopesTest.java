package com.ai.fabric.runtime.budget;

import static com.ai.fabric.runtime.budget.RuntimeBudgetFixture.*;
import static com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.fabric.intent.orchestration.OrchestrationContext;
import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.OrchestrationResultType;
import ai.fabric.intent.orchestration.RAGOrchestrator;
import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.control.OrchestrationTurnGuard;
import ai.fabric.intent.orchestration.pipeline.DefaultOrchestrationPipeline;
import ai.fabric.intent.orchestration.pipeline.PipelineContext;
import ai.fabric.intent.orchestration.pipeline.PipelineStep;
import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.ProviderBudgetLedger.Approval;
import com.ai.fabric.budget.ProviderBudgetLedger.Limits;
import com.ai.fabric.budget.openai.OpenAiBudgetInvocation;
import com.ai.fabric.budget.openai.OpenAiBudgetException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RuntimeBudgetTurnScopesTest extends RuntimeBudgetFixture.TestScope {
    @Test void isolatedTaskNeedsItsOwnApprovedReceiptAndCarriesItOnlyIntoItsChildren() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        var auth = identity("customer", "deployment", List.of("task:decide:execute"));
        assertThatThrownBy(() -> turns.openIsolatedTask(auth, "decide")).isInstanceOf(OrchestrationControlException.class);
        assertThat(budgets.readCurrent().chatAttempts()).isZero();
        var binding = budgets.readStore().binding();
        budgets.topUp(new com.ai.fabric.budget.ProviderBudgetLedger.TopUpCommand(2, "isolated", APPROVAL.id(),
            binding.storeUuid(), binding.runtimeFingerprint(), APPROVAL.limits(), new Limits(1, 100_000, 1_000_000_000),
            "staff", "new-approval", "owner", "isolated task"));
        assertThatThrownBy(() -> turns.openIsolatedTask(chatIdentity(), "decide"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        try (var task = turns.openIsolatedTask(auth, "decide"); var executor = Executors.newSingleThreadExecutor()) {
            var receipt = task.chatReceipt().orElseThrow().serverAttemptId();
            assertThat(turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION).taskIngressId()).isEqualTo(receipt);
            executor.submit(turns.propagateTask(() -> assertThat(turns.capture(OpenAiBudgetInvocation.Operation.EMBEDDING)
                .taskIngressId()).isEqualTo(receipt))).get(5, TimeUnit.SECONDS);
        }
        assertThatThrownBy(() -> turns.openIsolatedTask(auth, "decide")).isInstanceOf(OrchestrationControlException.class);
        try (var chat = turns.openChat(chatIdentity(), null)) {
            assertThat(turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION).taskIngressId()).isNull();
        }
        assertThat(budgets.taskPool().orElseThrow().accounted().chatAttempts()).isEqualTo(1);
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(2);
    }

    @Test
    void durableSegmentsReuseTheAdmittedRootButRecheckCurrentFundingAndIdentity() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        var auth = identity("customer", "deployment", List.of("configuration:author")).getAuthContext().toBuilder()
            .callerType(com.ai.fabric.runtime.auth.RuntimeAuthCallerType.TRUSTED_BACKEND)
            .expiresAt(java.time.Instant.now().plusSeconds(600)).build();
        var verified = com.ai.fabric.runtime.auth.RuntimeResolvedIdentity.builder().authContext(auth).warnings(List.of()).build();
        com.ai.fabric.budget.ProviderBudgetLedger.ChatReceipt receipt;
        try (var root = turns.openAuthoring(verified)) { receipt = root.chatReceipt().orElseThrow(); }
        var guard = mock(OrchestrationTurnGuard.class);
        for (int segment = 0; segment < 20; segment++) try (var restored = turns.openGoalSegment(verified, receipt, guard)) {
            restored.verifyBeforeOrchestration(); assertThat(restored.chatReceipt()).contains(receipt);
        }
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(1);
        assertThatThrownBy(() -> turns.openGoalSegment(verified, null, guard)).isInstanceOf(IllegalArgumentException.class);
        var foreign = verified.toBuilder().authContext(auth.toBuilder().deploymentId("foreign").build()).build();
        assertThatThrownBy(() -> turns.openGoalSegment(foreign, receipt, guard)).isInstanceOf(IllegalArgumentException.class);
        assertThat(turns.currentProviderDiagnostics()).isEmpty();
    }
    @Test
    void completionCaptureRetainsOriginAcrossAsyncCallbacksWithoutChangingResultsOrAccounting() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        assertThat(turns.currentProviderDiagnostics()).isEmpty();
        try (var first = turns.openChat(chatIdentity(), null)) {
            var invocation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
            var completion = completion(invocation);
            try (var executor = Executors.newSingleThreadExecutor()) {
                executor.submit(() -> {
                    assertThat(turns.currentProviderDiagnostics()).isEmpty();
                    try (var other = turns.openChat(chatIdentity(), null)) {
                        invocation.completionObserver().onCompleted(completion);
                        assertThat(other.providerDiagnostics().observations()).isEmpty();
                        assertThat(other.interruption()).isEmpty();
                    }
                }).get(5, TimeUnit.SECONDS);
            }
            assertThat(first.providerDiagnostics().observations()).containsExactly(completion);
            assertThat(turns.currentProviderDiagnostics()).contains(first.providerDiagnostics());
            assertThat(first.interruption()).isEmpty();
            var result = success();
            result.setMetadata(Map.of("existing", "retained"));
            result.setSanitizedPayload(Map.of("answer", "retained"));
            first.verifyBeforeResultCommit(result);
            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getMetadata()).containsExactlyEntriesOf(Map.of("existing", "retained"));
            assertThat(result.getSanitizedPayload()).containsExactlyEntriesOf(Map.of("answer", "retained"));
        }
        assertThat(turns.currentProviderDiagnostics()).isEmpty();
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(2);
        assertThat(budgets.readCurrent().providerAttempts()).isZero();
    }

    @Test
    void propagatedChildrenShareBoundedSnapshotsWithoutAnotherIngressOrLosingDenials() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        try (var parent = turns.openChat(chatIdentity(), null);
             var executor = Executors.newSingleThreadExecutor()) {
            var original = parent.providerDiagnostics();
            var total = MAX_PROVIDER_OBSERVATIONS + 7;
            var operationIds = new java.util.ArrayList<UUID>();
            for (int index = 0; index < total; index++) {
                executor.submit(turns.propagateTask(() -> {
                    var invocation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
                    operationIds.add(invocation.operationId());
                    invocation.completionObserver().onCompleted(completion(invocation));
                })).get(5, TimeUnit.SECONDS);
            }
            deny(turns);
            var snapshot = parent.providerDiagnostics();
            assertThat(snapshot.observations()).hasSize(MAX_PROVIDER_OBSERVATIONS);
            assertThat(snapshot.observations()).extracting(OpenAiBudgetInvocation.Completion::operationId)
                .containsExactlyElementsOf(operationIds.subList(7, total));
            assertThat(snapshot.droppedObservations()).isEqualTo(7);
            assertThat(parent.interruption()).isPresent();
            assertThat(original.observations()).isEmpty();
            assertThat(original.droppedObservations()).isZero();
            assertThatThrownBy(() -> snapshot.observations().clear()).isInstanceOf(UnsupportedOperationException.class);
            assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(1);
        }
    }

    @Test
    void concurrentCompletionCallbacksCannotOverflowOrLoseTheDropCount() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        try (var turn = turns.openChat(chatIdentity(), null);
             var executor = Executors.newFixedThreadPool(4)) {
            var invocation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
            int total = MAX_PROVIDER_OBSERVATIONS * 3;
            var callbacks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int index = 0; index < total; index++) {
                callbacks.add(executor.submit(() -> invocation.completionObserver().onCompleted(completion(invocation))));
            }
            for (var callback : callbacks) callback.get(5, TimeUnit.SECONDS);
            var snapshot = turn.providerDiagnostics();
            assertThat(snapshot.observations()).hasSize(MAX_PROVIDER_OBSERVATIONS);
            assertThat(snapshot.observations()).extracting(OpenAiBudgetInvocation.Completion::attemptId).doesNotHaveDuplicates();
            assertThat(snapshot.droppedObservations()).isEqualTo(total - MAX_PROVIDER_OBSERVATIONS);
            assertThat(turn.interruption()).isEmpty();
        }
    }

    @Test
    void lateCompletionStaysWithClosedOriginAndCannotContaminateTheNextTurn() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        RuntimeBudgetTurnScopes.Turn closed;
        OpenAiBudgetInvocation invocation;
        try (var first = turns.openChat(chatIdentity(), null)) {
            closed = first;
            invocation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
        }
        try (var next = turns.openChat(chatIdentity(), null)) {
            var completion = completion(invocation);
            invocation.completionObserver().onCompleted(completion);
            assertThat(closed.providerDiagnostics().observations()).containsExactly(completion);
            assertThat(next.providerDiagnostics().observations()).isEmpty();
        }
    }

    @Test
    void documentEvaluationHasItsOwnScopeAndSharesTheFundedInteractiveAllowance() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        var identity = identity("customer", "deployment", List.of("documents:evaluate"));
        try (var turn = turns.openDocumentEvaluation(identity)) {
            turn.verifyBeforeOrchestration();
            assertThat(turn.chatReceipt()).isPresent();
            assertThat(turns.capture(OpenAiBudgetInvocation.Operation.EMBEDDING)).isNotNull();
            assertThat(turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION)).isNotNull();
        }
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(1);
        assertThatThrownBy(() -> turns.openDocumentEvaluation(chatIdentity())).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> turns.openDocumentEvaluation(identity("customer","deployment",List.of("documents:read"))))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertUnscopedDenied(turns);
    }
    @Test
    void explicitChildPropagationSharesTheParentReceiptAndDenialWithoutAnotherChatAdmission() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        try (var parent = turns.openChat(chatIdentity(), null);
             var executor = Executors.newSingleThreadExecutor()) {
            var task = turns.propagateTask(() -> {
                var captured = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
                captured.observer().onDenied(failure(captured));
            });
            executor.submit(task).get(5, TimeUnit.SECONDS);
            executor.submit(() -> assertUnscopedDenied(turns)).get(5, TimeUnit.SECONDS);
            assertThat(parent.interruption()).isPresent();
            assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(1);
        }
        assertUnscopedDenied(turns);
    }

    @Test
    void newChatAdmissionDenialIsTypedBeforeAnyEffects() throws Exception {
        var fixture = new RuntimeBudgetFixture();
        var approval = new Approval(APPROVAL.id(), SCOPE, new Limits(0, 100_000, 2_000_000_000L), APPROVAL.expiresAt());
        var budgets = fixture.service();
        activate(budgets, budgets.initialize(allocation(approval)));
        var turns = new RuntimeBudgetTurnScopes(budgets);
        var effects = new AtomicInteger();
        assertThatThrownBy(() -> {
            try (var turn = turns.openChat(chatIdentity(), null)) { effects.incrementAndGet(); }
        }).isInstanceOfSatisfying(OrchestrationControlException.class,
            error -> assertThat(error.code()).isEqualTo("PROVIDER_BUDGET_LIMIT_EXCEEDED"));
        assertThat(effects).hasValue(0);
        assertUnscopedDenied(turns);
        assertThat(budgets.readCurrent().stopped()).isFalse();
    }

    @Test
    void capturedOperationObserverRetainsOriginAcrossAsyncCallbackAndConcurrentTurn() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        try (var first = turns.openChat(chatIdentity(), null)) {
            var captured = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
            var failure = failure(captured);
            try (var executor = Executors.newSingleThreadExecutor()) {
                executor.submit(() -> {
                    assertUnscopedDenied(turns);
                    try (var other = turns.openChat(chatIdentity(), null)) {
                        captured.observer().onDenied(failure);
                        assertThat(other.interruption()).isEmpty();
                        var result = success();
                        other.verifyBeforeResultCommit(result);
                        assertThat(result.isSuccess()).isTrue();
                    }
                }).get(5, TimeUnit.SECONDS);
            }
            assertThat(first.interruption()).get().extracting(BudgetInterruption::providerAttemptId).isEqualTo(failure.attemptId());
        }
        assertUnscopedDenied(turns);
    }

    @Test
    void laterSwallowedProviderDenialPreservesReadAndWriteReceiptsAndExplicitlyInterruptsResult() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        var effects = new AtomicInteger();
        var read = receipt("read-1");
        var write = receipt("write-1");
        var actions = List.of(read.getData(), write.getData());
        var children = List.of(read, write);
        var data = Map.<String, Object>of("actions", actions);
        var compound = OrchestrationResult.builder().type(OrchestrationResultType.COMPOUND_HANDLED).success(true)
            .data(data).children(children).metadata(Map.of("existing", "retained"))
            .sanitizedPayload(Map.of("actions", actions, "safeSummary", "Everything succeeded"))
            .build();
        try (var turn = turns.openChat(chatIdentity(), null)) {
            var invocation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
            var pipeline = new DefaultOrchestrationPipeline(List.of(
                step(1, context -> { turn.verifyBeforeAction(null, null); effects.incrementAndGet(); return context; }),
                step(2, context -> {
                    turn.verifyBeforeAction(null, null);
                    effects.incrementAndGet();
                    return context.toBuilder().intentResult(compound).build();
                }),
                step(3, context -> {
                    try {
                        invocation.observer().onDenied(failure(invocation));
                        throw new BudgetException(BudgetException.Code.LIMIT_EXCEEDED);
                    } catch (BudgetException swallowedByGeneration) {
                        // Model the framework's post-action generation fallback retaining its action result.
                    }
                    return context;
                })
            ));

            var result = new RAGOrchestrator(pipeline).orchestrate("complete approved actions",
                OrchestrationContext.builder().userId("owner").orchestrationTurnGuard(turn).build());

            assertThat(effects).hasValue(2);
            assertThat(result).isSameAs(compound);
            assertThat(result.isSuccess()).isFalse();
            assertThat(result.getErrorCode()).isEqualTo(INTERRUPTION_CODE);
            assertThat(result.getData()).isSameAs(data);
            assertThat(result.getChildren()).isSameAs(children);
            assertThat(result.getSanitizedPayload().get("actions")).isSameAs(actions);
            assertThat(read.isSuccess()).isTrue();
            assertThat(write.isSuccess()).isTrue();
            assertThat(result.getMetadata()).containsEntry("existing", "retained");
            assertThat(result.getMetadata().get(INTERRUPTION_KEY)).isInstanceOf(BudgetInterruption.class);
            assertThat(result.getMetadata().get(REPORTED_OUTCOME_KEY))
                .isEqualTo(new ReportedOutcome(OrchestrationResultType.COMPOUND_HANDLED, true, null));
            assertThat(result.getSanitizedPayload()).containsEntry("success", false);
            assertThat(result.getSanitizedPayload().get("safeSummary")).isNotEqualTo("Everything succeeded");
        }
    }

    @Test
    void checkpointKeepsBudgetAndSegmentFenceButNeverAuthorizesDispatchOrResult() throws Exception {
        var fixture = new RuntimeBudgetFixture();
        var turns = new RuntimeBudgetTurnScopes(fixture.register());
        var guard = mock(RuntimeBudgetTurnScopes.SegmentGuard.class);
        try (var turn = turns.openChat(chatIdentity(), guard)) {
            turn.verifyCheckpoint();
            verify(guard).verifyCheckpoint();
            verify(guard, never()).verifyBeforeOrchestration();
            turn.verifyBeforeOrchestration();
            verify(guard).verifyBeforeOrchestration();
            turn.verifyBeforeAction(null, null);
            verify(guard).verifyBeforeAction(null, null);
            turn.verifyBeforeResultCommit();
            verify(guard).verifyBeforeResultCommit();
            doThrow(new OrchestrationControlException("STALE", "Cancelled")).when(guard).verifyCheckpoint();
            assertThatThrownBy(turn::verifyCheckpoint).hasMessage("Cancelled");
            fixture.ledger.stop(APPROVAL.id(), SCOPE, "OWNER_STOP");
            assertThatThrownBy(turn::verifyCheckpoint).isInstanceOf(OrchestrationControlException.class);
            verify(guard, times(2)).verifyCheckpoint();
        }
    }

    @Test
    void ordinaryCheckpointStillUsesTheFullGuard() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        var guard = mock(OrchestrationTurnGuard.class);
        try (var turn = turns.openChat(chatIdentity(), guard)) {
            turn.verifyCheckpoint();
            verify(guard).verifyBeforeOrchestration();
        }
    }

    @Test
    void durableStopAndObservedDenialDoNotRevokePreviouslyAuthorizedNonpaidActions() throws Exception {
        var fixture = new RuntimeBudgetFixture();
        var turns = new RuntimeBudgetTurnScopes(fixture.register());
        var authorization = mock(OrchestrationTurnGuard.class);
        try (var turn = turns.openChat(chatIdentity(), authorization)) {
            turn.verifyBeforeOrchestration();
            fixture.ledger.stop(APPROVAL.id(), SCOPE, "OWNER_STOP");
            deny(turns);
            assertThatCode(() -> turn.verifyBeforeAction(null, null)).doesNotThrowAnyException();
            verify(authorization).verifyBeforeAction(null, null);
        }
    }

    @Test
    void existingAuthorizationGuardStillDeniesAnActionWithoutNewAuthorityGrants() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        var authorization = mock(OrchestrationTurnGuard.class);
        doThrow(new OrchestrationControlException("ACTION_DENIED", "Action denied."))
            .when(authorization).verifyBeforeAction(null, null);
        try (var turn = turns.openChat(chatIdentity(), authorization)) {
            assertThatThrownBy(() -> turn.verifyBeforeAction(null, null)).isInstanceOfSatisfying(OrchestrationControlException.class,
                error -> assertThat(error.code()).isEqualTo("ACTION_DENIED"));
        }
    }

    @Test
    void resultAwareCompositionRetainsDelegateAndNullValuedMetadata() throws Exception {
        var turns = new RuntimeBudgetTurnScopes(new RuntimeBudgetFixture().register());
        var delegate = mock(OrchestrationTurnGuard.class);
        try (var turn = turns.openChat(chatIdentity(), delegate)) {
            var metadata = new LinkedHashMap<String, Object>();
            metadata.put("optional", null);
            var result = success();
            result.setMetadata(metadata);
            deny(turns);
            assertThatCode(() -> turn.verifyBeforeResultCommit(result)).doesNotThrowAnyException();
            verify(delegate).verifyBeforeResultCommit(result);
            verify(delegate, never()).verifyBeforeResultCommit();
            assertThat(result.getMetadata()).containsEntry("optional", null);
        }
    }

    @Test
    void suggestionsScopeExposesTypedDenialAndConsumesTheSharedInteractiveAttempt() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        try (var turn = turns.openSuggestions(identity("customer", "deployment", List.of("chat:suggestions")))) {
            assertThat(turn.chatReceipt()).isPresent();
            deny(turns);
            assertThat(turn.interruption()).isPresent();
        }
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(1);
        assertThatThrownBy(() -> turns.openSuggestions(chatIdentity())).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void fiftyQueriesAndSuggestionsCombinedExhaustOneDurableNonrefundableIngressCeiling() throws Exception {
        var fixture = new RuntimeBudgetFixture();
        var budgets = fixture.register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        var suggestionIdentity = identity("customer", "deployment", List.of("chat:suggestions"));
        for (int index = 0; index < 25; index++) {
            try (var query = turns.openChat(chatIdentity(), null)) {
                assertThat(query.chatReceipt()).isPresent();
            }
            try (var suggestions = turns.openSuggestions(suggestionIdentity)) {
                assertThat(suggestions.chatReceipt()).isPresent();
            }
        }
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(50);
        var restarted = new RuntimeBudgetTurnScopes(fixture.service());
        assertThatThrownBy(() -> restarted.openChat(chatIdentity(), null)).isInstanceOf(OrchestrationControlException.class);
        assertThatThrownBy(() -> restarted.openSuggestions(suggestionIdentity)).isInstanceOf(OrchestrationControlException.class);
        assertThatThrownBy(() -> restarted.openSuggestions(chatIdentity()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(50);
        assertThat(budgets.readCurrent().stopped()).isFalse();
    }

    @Test
    void nestedScopeCannotDoubleCountAndAClosedScopeCannotContaminateTheNextRequest() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        OpenAiBudgetInvocation previousOperation;
        try (var first = turns.openChat(chatIdentity(), null)) {
            previousOperation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
            assertThatThrownBy(() -> turns.openChat(chatIdentity(), null)).isInstanceOf(IllegalStateException.class);
        }
        try (var next = turns.openChat(chatIdentity(), null)) {
            previousOperation.observer().onDenied(failure(previousOperation));
            assertThat(next.interruption()).isEmpty();
        }
        assertThat(budgets.readCurrent().chatAttempts()).isEqualTo(2);
    }

    @Test
    void noProviderInterruptionLeavesAnAlreadyAcceptedResultUnchangedEvenIfCampaignStops() throws Exception {
        var fixture = new RuntimeBudgetFixture();
        var turns = new RuntimeBudgetTurnScopes(fixture.register());
        try (var turn = turns.openChat(chatIdentity(), null)) {
            fixture.ledger.stop(APPROVAL.id(), SCOPE, "OWNER_STOP");
            var result = success();
            turn.verifyBeforeResultCommit(result);
            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getMetadata()).doesNotContainKey(INTERRUPTION_KEY);
        }
    }

    @Test
    void embeddingReadIsEmbeddingOnlyAndDoesNotConsumeAChatAttempt() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        try (var work = turns.openEmbeddingRead()) {
            assertThat(turns.capture(OpenAiBudgetInvocation.Operation.EMBEDDING)).isNotNull();
            assertThatThrownBy(() -> turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION))
                .isInstanceOf(OpenAiBudgetException.class);
            assertThatThrownBy(turns::openEmbeddingRead).isInstanceOf(IllegalStateException.class);
            work.verifyComplete();
        }
        assertThat(budgets.readCurrent().chatAttempts()).isZero();
        assertUnscopedDenied(turns);
    }

    @Test
    void explicitIndexingWorkerCaptureIsEmbeddingOnlyAndCannotReportSuccessAfterDenial() throws Exception {
        var budgets = new RuntimeBudgetFixture().register();
        var turns = new RuntimeBudgetTurnScopes(budgets);
        try (var work = turns.openIndexingWork()) {
            var invocation = turns.capture(OpenAiBudgetInvocation.Operation.EMBEDDING);
            assertThatThrownBy(() -> turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION))
                .isInstanceOf(OpenAiBudgetException.class);
            try (var executor = Executors.newSingleThreadExecutor()) {
                executor.submit(() -> invocation.observer().onDenied(failure(invocation))).get(5, TimeUnit.SECONDS);
            }
            assertThat(work.interruption()).isPresent();
            assertThatThrownBy(work::verifyComplete).isInstanceOf(OrchestrationControlException.class);
        }
        assertThat(budgets.readCurrent().chatAttempts()).isZero();
        assertUnscopedDenied(turns);
    }

    private static OpenAiBudgetInvocation.Denial failure(OpenAiBudgetInvocation invocation) {
        return new OpenAiBudgetInvocation.Denial(invocation.operationId(), UUID.randomUUID(), BudgetException.Code.LIMIT_EXCEEDED, null);
    }

    private static OpenAiBudgetInvocation.Completion completion(OpenAiBudgetInvocation invocation) {
        return new OpenAiBudgetInvocation.Completion(invocation.operationId(), UUID.randomUUID(), "req_fixture_1",
            OpenAiBudgetInvocation.Operation.CHAT_COMPLETION, "gpt-5.4-mini", "gpt-5.4-mini-2026-03-17",
            8192L, "length", 12, 13L, 10L, 0, true);
    }

    private static void deny(RuntimeBudgetTurnScopes turns) {
        var invocation = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
        invocation.observer().onDenied(failure(invocation));
    }

    private static void assertUnscopedDenied(RuntimeBudgetTurnScopes turns) {
        assertThatThrownBy(() -> turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION))
            .isInstanceOfSatisfying(OpenAiBudgetException.class,
                error -> assertThat(error.code()).isEqualTo(OpenAiBudgetException.Code.INVOCATION_CONTEXT_REQUIRED));
    }

    private static OrchestrationResult success() {
        return OrchestrationResult.builder().type(OrchestrationResultType.INFORMATION_PROVIDED).success(true).build();
    }

    private static OrchestrationResult receipt(String id) {
        return OrchestrationResult.builder().type(OrchestrationResultType.ACTION_EXECUTED).success(true)
            .data(Map.of("receiptId", id, "success", true)).build();
    }

    private static PipelineStep step(int order, java.util.function.UnaryOperator<PipelineContext> process) {
        return new PipelineStep() {
            @Override public PipelineContext process(PipelineContext context) { return process.apply(context); }
            @Override public String getStepName() { return "budget-turn-test-" + order; }
            @Override public int getOrder() { return order; }
        };
    }
}
