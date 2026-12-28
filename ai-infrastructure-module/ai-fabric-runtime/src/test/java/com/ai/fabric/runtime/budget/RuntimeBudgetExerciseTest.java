package com.ai.fabric.runtime.budget;

import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.control.OrchestrationTurnGuard;
import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.JdbcProviderBudgetLedger;
import com.ai.fabric.budget.ProviderBudgetLedger.*;
import com.ai.fabric.budget.openai.OpenAiBudgetInvocation;
import com.ai.fabric.runtime.auth.RuntimeAuthCallerType;
import com.ai.fabric.runtime.auth.RuntimeAuthSubjectType;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.ai.fabric.runtime.budget.RuntimeBudgetFixture.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class RuntimeBudgetExerciseTest extends RuntimeBudgetFixture.TestScope {
    private static final String ASSIGNMENT = "assignment:" + "a".repeat(64);
    private static final String RELEASE = "rel-fixture";
    private static final Usage BOUND = new Usage(500_000, 500_000, 5_000_000_000L);
    private final Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private JdbcTemplate db;
    private RuntimeBudgetFixture fixture;
    private JdbcProviderBudgetLedger ledger;
    private RuntimeBudgetBindingService service;

    @BeforeEach void create() throws Exception {
        fixture = new RuntimeBudgetFixture();
        db = new JdbcTemplate(fixture.dataSource);
        ledger = new JdbcProviderBudgetLedger(fixture.dataSource, clock);
        service = service(RELEASE, clock);
        var approval = new Approval("exercise-test", SCOPE, new Limits(0, 0, 0), now.plusSeconds(2));
        var store = activate(service, service.initialize(allocation(approval)));
        db.update("""
            INSERT INTO provider_budget_exercise
            (exercise_id,mode,approval_id,store_uuid,runtime_fingerprint,tenant_id,release_id,owner_sha256,specialist_id,
             authorized_by,approval_evidence_ref,starts_second,expires_second,session_sha256)
            VALUES (?,'TRACK_ONLY',?,?,?,'tenant',?,?,'review','operator','test',?,?,?)
            """, UUID.randomUUID().toString(), store.approvalId(), store.storeUuid().toString(), store.runtimeFingerprint(),
            RELEASE, RuntimeBudgetExercise.digest("owner"), now.getEpochSecond(), now.getEpochSecond()+600,
            RuntimeBudgetExercise.digest("session"));
    }

    private RuntimeBudgetBindingService service(String release, Clock at) {
        return new RuntimeBudgetBindingService(new RuntimeBudgetConfiguration(true, SCOPE, "tenant"),
            new JdbcProviderBudgetLedger(fixture.dataSource, at), fixture.dataSource, at,
            RuntimeBudgetBindingService.Account.GENERATION, release);
    }

    private RuntimeResolvedIdentity caller(String owner, String session, String assignment) {
        var auth = identity("customer","deployment",List.of("chat:query", "chat:messages", "workflow:execute", assignment))
            .getAuthContext().toBuilder().subjectType(RuntimeAuthSubjectType.END_USER).subjectId(owner)
            .sessionId(session).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND).expiresAt(now.plusSeconds(500)).build();
        return RuntimeResolvedIdentity.builder().authContext(auth).build();
    }

    @Test void onlyOneConcurrentAssignmentCanConsumeTheGrant() throws Exception {
        var identity = caller("owner","session",ASSIGNMENT);
        Callable<Boolean> claim = () -> {
            try { return service.recordAssignment(identity,"review",ASSIGNMENT).exercise() != null; }
            catch (BudgetException denial) { assertThat(denial.code()).isEqualTo(BudgetException.Code.SCOPE_MISMATCH); return false; }
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            int accepted = 0;
            for (var result : pool.invokeAll(List.of(claim,claim,claim,claim))) if (result.get()) accepted++;
            assertThat(accepted).isOne();
        }
        assertThat(service.readCurrent().chatAttempts()).isZero();
    }

    @Test void expiredOrdinaryApprovalRemainsClosedAndRestoredAssignmentIsBoundToTheOriginalSession() throws Exception {
        var later = Clock.offset(clock, java.time.Duration.ofSeconds(10));
        var restored = service(RELEASE, later);
        assertThat(restored.readiness()).isEqualTo(new RuntimeBudgetBindingService.Readiness(true,"TRACK_ONLY"));
        assertThatThrownBy(restored::approval).isInstanceOf(BudgetException.class);
        var identity = caller("owner","session",ASSIGNMENT);
        var turns = new RuntimeBudgetTurnScopes(restored);
        assertThatThrownBy(() -> turns.openChat(identity,null)).isInstanceOf(OrchestrationControlException.class);
        ChatReceipt receipt;
        try (var turn = turns.openAssignment(identity, null,"review",ASSIGNMENT)) {
            receipt = turn.chatReceipt().orElseThrow();
        }
        var guard = mock(OrchestrationTurnGuard.class);
        var afterRestart = new RuntimeBudgetTurnScopes(service(RELEASE, later));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var persisted = mapper.readValue(mapper.writeValueAsBytes(receipt), ChatReceipt.class);
        assertThat(persisted).isEqualTo(receipt);
        try (var turn = afterRestart.openApplicationSegment(identity, persisted, guard)) {
            turn.verifyBeforeOrchestration();
            var captured = afterRestart.capture(OpenAiBudgetInvocation.Operation.CHAT_COMPLETION);
            assertThat(captured.exercise()).isEqualTo(receipt.exercise()).isNotNull();
            assertThatThrownBy(() -> afterRestart.capture(OpenAiBudgetInvocation.Operation.EMBEDDING)).isInstanceOf(RuntimeException.class);
        }
        for (var wrong : List.of(caller("someone", "session", ASSIGNMENT), caller("owner","other",ASSIGNMENT),
                caller("owner","session","assignment:"+"c".repeat(64)))) {
            assertThatThrownBy(() -> afterRestart.openApplicationSegment(wrong, receipt, guard))
                .isInstanceOf(OrchestrationControlException.class);
        }
        assertThat(service("rel-other", later).readiness().ready()).isFalse();
        assertThatThrownBy(() -> service("rel-other", later).requireExercise(receipt.exercise(), null))
            .isInstanceOf(BudgetException.class);
        assertThat(service(RELEASE,Clock.offset(clock,java.time.Duration.ofSeconds(500))).readiness().ready()).isFalse();
    }

    @Test void unrelatedOrUnsignedCallCannotClaimAndStoppedBindingCannotStart() {
        var owner = caller("owner","session",ASSIGNMENT);
        assertThatThrownBy(() -> service.recordAssignment(owner,"other",ASSIGNMENT)).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service.recordAssignment(caller("other","session",ASSIGNMENT),"review",ASSIGNMENT))
            .isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service.recordAssignment(owner,"review","assignment:"+"b".repeat(64)))
            .isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> service.recordAssignment(caller("owner","other",ASSIGNMENT),"review",ASSIGNMENT))
            .isInstanceOf(BudgetException.class);
        db.update("update provider_budget_exercise set session_sha256=null");
        assertThatThrownBy(() -> service.recordAssignment(owner,"review",ASSIGNMENT)).isInstanceOf(BudgetException.class);
        ledger.stop("exercise-test", SCOPE, "operator");
        assertThatThrownBy(() -> service.recordAssignment(owner,"review",ASSIGNMENT)).isInstanceOf(RuntimeBudgetBindingException.class);
        assertThat(db.queryForObject("select count(*) from provider_budget_exercise where ingress_id is not null",Integer.class)).isZero();
    }

    @Test void expiryAndRevocationBlockDispatchButNotSettlementOrAmbiguityEvidence() {
        var receipt = service.recordAssignment(caller("owner","session",ASSIGNMENT),"review",ASSIGNMENT);
        String id = "exercise-test";
        var before = service.readCurrent();
        var attempt = UUID.randomUUID();
        assertThat(ledger.reserveExerciseAttempt(id,SCOPE,receipt.exercise(),attempt,BOUND).newlyReserved()).isTrue();
        assertThat(ledger.reserveExerciseAttempt(id,SCOPE,receipt.exercise(),attempt,BOUND).newlyReserved()).isFalse();
        assertThatThrownBy(() -> ledger.reserveAttempt(id,SCOPE,attempt,BOUND)).isInstanceOf(BudgetException.class);
        assertThatThrownBy(() -> ledger.reserveExerciseAttempt(id,SCOPE,new Exercise(receipt.serverAttemptId(),"other"),
            UUID.randomUUID(),BOUND)).isInstanceOf(BudgetException.class);
        var expired = new JdbcProviderBudgetLedger(fixture.dataSource,Clock.offset(clock,java.time.Duration.ofSeconds(500)));
        assertThatThrownBy(() -> expired.reserveExerciseAttempt(id,SCOPE,receipt.exercise(),UUID.randomUUID(),BOUND))
            .isInstanceOf(BudgetException.class).hasMessage("EXPIRED");
        var unknown = UUID.randomUUID();
        ledger.reserveExerciseAttempt(id,SCOPE,receipt.exercise(),unknown,BOUND);
        db.update("update provider_budget_exercise set revoked_second=?",now.getEpochSecond());
        assertThatThrownBy(() -> ledger.reserveExerciseAttempt(id,SCOPE,receipt.exercise(),UUID.randomUUID(),BOUND))
            .isInstanceOf(BudgetException.class).hasMessage("STOPPED");
        assertThat(ledger.markAmbiguous(id,SCOPE,unknown,"unconfirmed").state()).isEqualTo(AttemptState.AMBIGUOUS);
        var actual = new Usage(10,20,100);
        assertThat(ledger.settle(id,SCOPE,attempt,actual,"receipt").settledUsage()).isEqualTo(actual);
        assertThat(ledger.settle(id,SCOPE,attempt,actual,"receipt").settledUsage()).isEqualTo(actual);
        assertThat(service.readCurrent()).isEqualTo(before);
    }
}
