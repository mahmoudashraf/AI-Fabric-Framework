package com.ai.fabric.runtime.budget;

import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.control.OrchestrationTurnGuard;
import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.JdbcProviderBudgetLedger;
import com.ai.fabric.budget.ProviderBudgetLedger.*;
import com.ai.fabric.budget.openai.OpenAiBudgetInvocation;
import com.ai.fabric.runtime.auth.*;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import static com.ai.fabric.runtime.budget.RuntimeBudgetFixture.*;
import static com.ai.fabric.runtime.budget.RuntimeSpendingPolicy.Mode.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuntimeSpendingPolicyTest extends RuntimeBudgetFixture.TestScope {
    private static final String ASSIGNMENT = "assignment:" + "a".repeat(64);
    private static final String RELEASE = "rel-fixture";
    private static final Usage BOUND = new Usage(500_000, 500_000, 5_000_000_000L);
    private final Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private RuntimeBudgetFixture fixture;
    private JdbcProviderBudgetLedger ledger;
    private RuntimeBudgetBindingService service;
    private RuntimeBudgetBindingService.StoreReceipt store;

    @BeforeEach void create() throws Exception {
        fixture = new RuntimeBudgetFixture();
        ledger = new JdbcProviderBudgetLedger(fixture.dataSource, clock);
        service = service(RELEASE, clock);
        var approval = new Approval("test", SCOPE, new Limits(0, 0, 0), now.plusSeconds(2));
        store = activate(service, service.initialize(allocation(approval)));
    }

    private RuntimeBudgetBindingService service(String release, Clock at) {
        return new RuntimeBudgetBindingService(new RuntimeBudgetConfiguration(true, SCOPE, "tenant"),
            new JdbcProviderBudgetLedger(fixture.dataSource, at), fixture.dataSource, at,
            RuntimeBudgetBindingService.Account.GENERATION, release);
    }

    private RuntimeSpendingPolicy.Change command(long revision, RuntimeSpendingPolicy.Mode mode) {
        return new RuntimeSpendingPolicy.Change(UUID.randomUUID(), RELEASE, store.storeUuid(), store.approvalId(),
            store.runtimeFingerprint(), revision, mode, mode == TRACK_ONLY);
    }

    private RuntimeResolvedIdentity caller(String owner, String session, String assignment) {
        var auth = identity("customer","deployment",List.of("chat:query", "chat:messages", "workflow:execute", assignment))
            .getAuthContext().toBuilder().subjectType(RuntimeAuthSubjectType.END_USER).subjectId(owner)
            .sessionId(session).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND).expiresAt(now.plusSeconds(500)).build();
        return RuntimeResolvedIdentity.builder().authContext(auth).build();
    }

    @Test void onlyOperatorCanChangeAndMustConfirmExactStoreRevisionAndBillability() {
        var auth = mock(RuntimeRequestAuthResolver.class);
        var request = new MockHttpServletRequest();
        var controller = new RuntimeProviderBudgetAdminController(service, new RuntimeBudgetAdminReadback(service, auth));
        var backend = identity("customer","deployment",List.of(RuntimeProviderBudgetAdminController.POLICY_SCOPE));
        var actor = RuntimeResolvedIdentity.builder().authContext(backend.getAuthContext().toBuilder()
            .subjectType(RuntimeAuthSubjectType.INTERNAL_PLATFORM_USER).authMode(RuntimeAuthMode.PLATFORM_PROXY_SESSION)
            .callerType(RuntimeAuthCallerType.PLATFORM_PROXY).expiresAt(now.plusSeconds(200)).build()).build();
        var command = command(0, TRACK_ONLY);
        when(auth.resolveVerifiedPrivateContext(eq(request), anyString())).thenReturn(
            RuntimeResolvedIdentity.builder().authContext(backend.getAuthContext().toBuilder().expiresAt(now.plusSeconds(60)).build()).build(),
            actor);
        assertThatThrownBy(() -> controller.changeSpendingPolicy(request,command)).isInstanceOf(ResponseStatusException.class);
        assertThat(service.spendingPolicy().mode()).isEqualTo(ENFORCED);
        assertThatThrownBy(() -> service.setSpendingPolicy(new RuntimeSpendingPolicy.Change(command.changeId(), RELEASE,
            store.storeUuid(),"test",store.runtimeFingerprint(),0L,TRACK_ONLY,false),"owner")).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service("other",clock).setSpendingPolicy(command,"owner")).isInstanceOf(BudgetException.class);
        var status = controller.changeSpendingPolicy(request,command);
        assertThat(status.mode()).isEqualTo(TRACK_ONLY);
        assertThat(controller.changeSpendingPolicy(request,command)).isEqualTo(status);
        assertThatThrownBy(() -> service.setSpendingPolicy(command(0,ENFORCED),"owner")).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service.setSpendingPolicy(command,"other")).isInstanceOf(BudgetException.class);
    }

    @Test void repeatedAndConcurrentConversationsDoNotConsumeOneAnotherOrPermitReplay() throws Exception {
        var identity = caller("owner","session",ASSIGNMENT);
        service.setSpendingPolicy(command(0,TRACK_ONLY),"admin");
        Callable<Boolean> claim = () -> {
            try { return service.recordVerifiedChatIngress(identity).trackedTurn() != null; }
            catch (BudgetException denial) { assertThat(denial.code()).isEqualTo(BudgetException.Code.SCOPE_MISMATCH); return false; }
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            int accepted = 0;
            for (var result : pool.invokeAll(List.of(claim,claim,claim,claim))) if (result.get()) accepted++;
            assertThat(accepted).isOne();
            Callable<ChatReceipt> chat = () -> service.recordVerifiedChatIngress(
                caller("owner","session","assignment:"+UUID.randomUUID().toString().replace("-","").repeat(2)));
            for (var result : pool.invokeAll(List.of(chat,chat,chat,chat))) assertThat(result.get().trackedTurn()).isNotNull();
        }
        assertThat(service.recordVerifiedChatIngress(caller("another","different","assignment:"+"c".repeat(64))).trackedTurn()).isNotNull();
        assertThat(service.spendingPolicy().tracked().admissions()).isEqualTo(6);
        assertThat(service.readCurrent().chatAttempts()).isZero();
    }

    @Test void expiredFinancialAllowanceDoesNotExpirePolicyOrExtendAnyoneAuthority() throws Exception {
        service.setSpendingPolicy(command(0,TRACK_ONLY),"admin");
        var later = Clock.offset(clock, Duration.ofSeconds(10));
        var restored = service(RELEASE, later);
        assertThat(restored.readiness()).isEqualTo(new RuntimeBudgetBindingService.Readiness(true,"TRACK_ONLY"));
        assertThatThrownBy(restored::approval).isInstanceOf(BudgetException.class);
        var identity = caller("owner","session",ASSIGNMENT);
        var turns = new RuntimeBudgetTurnScopes(restored);
        ChatReceipt receipt;
        try (var turn = turns.openChat(identity,null)) { receipt = turn.chatReceipt().orElseThrow(); }
        var guard = mock(OrchestrationTurnGuard.class);
        var restart = new RuntimeBudgetTurnScopes(service(RELEASE,later));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var persisted = mapper.readValue(mapper.writeValueAsBytes(receipt), ChatReceipt.class);
        try (var turn = restart.openApplicationSegment(identity,persisted,guard)) {
            turn.verifyBeforeOrchestration();
            assertThat(restart.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION).trackedTurn()).isEqualTo(receipt.trackedTurn());
            assertThat(restart.capture(OpenAiBudgetInvocation.Operation.EMBEDDING).trackedTurn()).isEqualTo(receipt.trackedTurn());
        }
        for (var wrong : List.of(caller("someone","session",ASSIGNMENT), caller("owner","other",ASSIGNMENT),
                caller("owner","session","assignment:"+"c".repeat(64)))) {
            assertThatThrownBy(() -> restart.openApplicationSegment(wrong,receipt,guard)).isInstanceOf(OrchestrationControlException.class);
        }
        assertThat(service("rel-other",later).readiness().ready()).isTrue();
        assertThatThrownBy(() -> service("rel-other",later).requireTrackedTurn(receipt.trackedTurn(),null,null))
            .isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service(RELEASE,Clock.offset(clock,Duration.ofSeconds(500))).recordVerifiedChatIngress(identity))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void expiryKeepsServiceAvailableAndTrackedAuthoringRequiresTheSameVerifiedScope() throws Exception {
        var later = Clock.offset(clock, Duration.ofSeconds(10));
        var restored = service(RELEASE, later);
        var health = new RuntimeProviderBudgetHealthIndicator(restored);
        assertThat(health.health().getStatus().getCode()).isEqualTo("UP");
        assertThat(health.health().getDetails()).containsEntry("budgetState", "EXPIRED");
        var author = RuntimeResolvedIdentity.builder().authContext(caller("owner","session",ASSIGNMENT)
            .getAuthContext().toBuilder().grantedScopes(List.of("chat:query","configuration:author")).build()).build();
        assertThatThrownBy(() -> restored.recordVerifiedAuthoringIngress(author))
            .isInstanceOf(BudgetException.class).hasMessage("EXPIRED");
        restored.setSpendingPolicy(command(0,TRACK_ONLY),"admin");
        var turns = new RuntimeBudgetTurnScopes(restored);
        var guard = mock(OrchestrationTurnGuard.class);
        ChatReceipt receipt;
        try (var turn = turns.openAuthoring(author,guard)) { receipt = turn.chatReceipt().orElseThrow(); }
        assertThat(receipt.trackedTurn()).isNotNull();
        try (var turn = turns.openGoalSegment(author,receipt,guard)) {
            turn.verifyBeforeOrchestration();
            assertThat(turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION).trackedTurn())
                .isEqualTo(receipt.trackedTurn());
        }
        var other = RuntimeResolvedIdentity.builder().authContext(author.getAuthContext().toBuilder().sessionId("other").build()).build();
        assertThatThrownBy(() -> turns.openGoalSegment(other,receipt,guard)).isInstanceOf(OrchestrationControlException.class);
        var chat = restored.recordVerifiedChatIngress(author);
        assertThatThrownBy(() -> turns.openGoalSegment(author,chat,guard)).isInstanceOf(OrchestrationControlException.class);
        var expired = RuntimeResolvedIdentity.builder().authContext(author.getAuthContext().toBuilder().expiresAt(now).build()).build();
        assertThatThrownBy(() -> turns.openAuthoring(expired,guard)).isInstanceOf(ResponseStatusException.class);
        assertThat(restored.readCurrent().chatAttempts()).isZero();
        ledger.stop("test", SCOPE, "operator");
        assertThat(health.health().getStatus().getCode()).isEqualTo("DOWN");
    }

    @Test void renewedAuthoringSegmentTracksAfterIngressExpiryWithoutRevivingOldAuthority() {
        service.setSpendingPolicy(command(0, TRACK_ONLY), "admin");
        var original = caller("owner", "session", ASSIGNMENT).getAuthContext().toBuilder()
            .grantedScopes(List.of("configuration:author")).expiresAt(now.plusSeconds(120)).build();
        var root = service.recordVerifiedAuthoringIngress(RuntimeResolvedIdentity.builder().authContext(original).build());
        var later = Clock.offset(clock, Duration.ofSeconds(121));
        var restored = service(RELEASE, later);
        var turns = new RuntimeBudgetTurnScopes(restored);
        var guard = mock(RuntimeBudgetTurnScopes.SegmentGuard.class);
        var fresh = original.toBuilder().expiresAt(now.plusSeconds(240)).build();
        var renewed = RuntimeResolvedIdentity.builder().authContext(fresh).build();
        var after = new JdbcProviderBudgetLedger(fixture.dataSource, later);
        assertThatThrownBy(() -> after.reserveTrackedAttempt("test", SCOPE, root.trackedTurn(), UUID.randomUUID(), BOUND))
            .isInstanceOf(BudgetException.class).hasMessage("EXPIRED");
        for (var wrong : List.of(fresh.toBuilder().sessionId("other").build(),
                fresh.toBuilder().subjectId("other").build(),
                fresh.toBuilder().grantedScopes(List.of("configuration:author", ASSIGNMENT)).build())) {
            var changed = RuntimeResolvedIdentity.builder().authContext(wrong).build();
            assertThatThrownBy(() -> turns.openGoalSegment(changed, root, guard))
                .isInstanceOf(OrchestrationControlException.class);
        }
        assertThatThrownBy(() -> new RuntimeBudgetTurnScopes(service("other", later)).openGoalSegment(renewed, root, guard))
            .isInstanceOf(OrchestrationControlException.class);
        var attempt = UUID.randomUUID();
        try (var turn = turns.openGoalSegment(renewed, root, guard)) {
            turn.verifyBeforeOrchestration();
            verify(guard).verifyActive();
            var receipt = turns.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION).trackedTurn();
            assertThat(receipt).isNotEqualTo(root.trackedTurn());
            assertThat(after.reserveTrackedAttempt("test", SCOPE, receipt, attempt, BOUND).newlyReserved()).isTrue();
            after.settle("test", SCOPE, attempt, new Usage(10, 20, 100), "receipt");
            var end = new JdbcProviderBudgetLedger(fixture.dataSource, Clock.offset(clock, Duration.ofSeconds(240)));
            assertThatThrownBy(() -> end.reserveTrackedAttempt("test", SCOPE, receipt, UUID.randomUUID(), BOUND))
                .isInstanceOf(BudgetException.class).hasMessage("EXPIRED");
        }
        assertThatThrownBy(() -> restored.requireTrackedTurn(root.trackedTurn(), null, null)).isInstanceOf(BudgetException.class);
        assertThat(restored.spendingPolicy().tracked()).isEqualTo(new RuntimeSpendingPolicy.Totals(2, 1, 1, 0, 10, 20, 100));
        assertThat(restored.readCurrent().chatAttempts()).isZero();
        restored.setSpendingPolicy(command(1, ENFORCED), "admin");
        restored.setSpendingPolicy(command(2, TRACK_ONLY), "admin");
        assertThatThrownBy(() -> turns.openGoalSegment(renewed, root, guard)).isInstanceOf(OrchestrationControlException.class);
    }

    @Test void trackedSegmentCannotReissueSingleUseAssignments() {
        service.setSpendingPolicy(command(0, TRACK_ONLY), "admin");
        var auth = caller("owner", "session", ASSIGNMENT).getAuthContext().toBuilder()
            .grantedScopes(List.of("configuration:author", ASSIGNMENT)).build();
        var root = service.recordVerifiedAuthoringIngress(RuntimeResolvedIdentity.builder().authContext(auth).build());
        var fresh = RuntimeResolvedIdentity.builder().authContext(auth.toBuilder().expiresAt(now.plusSeconds(600)).build()).build();
        var turns = new RuntimeBudgetTurnScopes(service);
        assertThatThrownBy(() -> turns.openGoalSegment(fresh, root, mock(OrchestrationTurnGuard.class)))
            .isInstanceOf(OrchestrationControlException.class);
        assertThat(service.spendingPolicy().tracked().admissions()).isOne();
    }

    @Test void plainChatAndWorkerAreIndependentAndTasksStayEnforced() {
        service.setSpendingPolicy(command(0,TRACK_ONLY),"admin");
        var owner = caller("owner","session",ASSIGNMENT).getAuthContext().toBuilder();
        var chat = RuntimeResolvedIdentity.builder().authContext(owner.grantedScopes(List.of("chat:query")).build()).build();
        var worker = RuntimeResolvedIdentity.builder().authContext(owner.subjectType(RuntimeAuthSubjectType.TRUSTED_BACKEND)
            .grantedScopes(List.of("worker:start","task:one:execute")).build()).build();
        var first = service.recordVerifiedChatIngress(chat);
        assertThat(service.recordVerifiedChatIngress(chat).serverAttemptId()).isNotEqualTo(first.serverAttemptId());
        assertThatThrownBy(() -> service.trackWorkerIfEnabled(chat)).isInstanceOf(ResponseStatusException.class);
        var tracked = service.trackWorkerIfEnabled(worker).orElseThrow();
        assertThat(service.requireTrackedWorker(tracked,worker).id()).isEqualTo("test");
        assertThatThrownBy(() -> service.requireTrackedWorker(first,worker)).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service.recordVerifiedTaskIngress(worker,"one")).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service.recordVerifiedChatIngress(worker)).isInstanceOf(ResponseStatusException.class);
        ledger.stop("test", SCOPE, "operator");
        assertThatThrownBy(() -> service.recordVerifiedChatIngress(chat)).isInstanceOf(BudgetException.class).hasMessage("STOPPED");
        assertThatThrownBy(() -> service.requireTrackedWorker(tracked,worker)).isInstanceOf(RuntimeBudgetBindingException.class);
        assertThat(service.setSpendingPolicy(command(1,ENFORCED),"admin").mode()).isEqualTo(ENFORCED);
        assertThatThrownBy(() -> service.setSpendingPolicy(command(2,TRACK_ONLY),"admin")).isInstanceOf(BudgetException.class);
    }

    @Test void enforcementBlocksDispatchButNotSettlementAndReenableNeverRevivesReceipts() {
        service.setSpendingPolicy(command(0,TRACK_ONLY),"admin");
        var receipt = service.recordVerifiedChatIngress(caller("owner","session",ASSIGNMENT));
        String id = store.approvalId();
        var before = service.readCurrent();
        var attempt = UUID.randomUUID();
        assertThat(ledger.reserveTrackedAttempt(id,SCOPE,receipt.trackedTurn(),attempt,BOUND).newlyReserved()).isTrue();
        assertThat(ledger.reserveTrackedAttempt(id,SCOPE,receipt.trackedTurn(),attempt,BOUND).newlyReserved()).isFalse();
        assertThatThrownBy(() -> ledger.reserveAttempt(id,SCOPE,attempt,BOUND)).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> ledger.reserveTrackedAttempt(id,SCOPE,new TrackedTurn(receipt.serverAttemptId(),"other"),
            UUID.randomUUID(),BOUND)).isInstanceOf(BudgetException.class);
        var expired = new JdbcProviderBudgetLedger(fixture.dataSource,Clock.offset(clock,Duration.ofSeconds(500)));
        assertThatThrownBy(() -> expired.reserveTrackedAttempt(id,SCOPE,receipt.trackedTurn(),UUID.randomUUID(),BOUND))
            .isInstanceOf(BudgetException.class).hasMessage("EXPIRED");
        var unknown = UUID.randomUUID();
        ledger.reserveTrackedAttempt(id,SCOPE,receipt.trackedTurn(),unknown,BOUND);
        service.setSpendingPolicy(command(1,ENFORCED),"admin");
        assertThatThrownBy(() -> service.recordVerifiedChatIngress(caller("owner","session",ASSIGNMENT))).isInstanceOf(BudgetException.class);
        service.setSpendingPolicy(command(2,TRACK_ONLY),"admin");
        assertThatThrownBy(() -> ledger.reserveTrackedAttempt(id,SCOPE,receipt.trackedTurn(),UUID.randomUUID(),BOUND))
            .isInstanceOf(BudgetException.class).hasMessage("STOPPED");
        assertThat(ledger.markAmbiguous(id,SCOPE,unknown,"unconfirmed").state()).isEqualTo(AttemptState.AMBIGUOUS);
        var actual = new Usage(10,20,100);
        assertThat(ledger.settle(id,SCOPE,attempt,actual,"receipt").settledUsage()).isEqualTo(actual);
        assertThat(ledger.settle(id,SCOPE,attempt,actual,"receipt").settledUsage()).isEqualTo(actual);
        assertThat(service.spendingPolicy().tracked()).isEqualTo(new RuntimeSpendingPolicy.Totals(1,2,1,1,10,20,100));
        assertThat(service.readCurrent()).isEqualTo(before);
    }
}
