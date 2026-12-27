package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.gateway.GoalExecutionRequest;
import ai.fabric.execution.specialist.SpecialistId;
import ai.fabric.execution.state.*;
import ai.fabric.intent.orchestration.workflow.*;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.assertj.core.api.Assertions.*;

class ReviewCheckpointStoreTest {
    @ParameterizedTest @ValueSource(booleans = {true,false})
    void managerCompletionIsAtomicAndNeverRewritesTheWorkerReceipt(boolean direct) {
        var source = new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
        var mapper = new ObjectMapper().findAndRegisterModules();
        var security = new DurableExecutionSecurity(mapper, "workflow-test-encryption-secret-0001", "workflow-test-fingerprint-secret-0002");
        var jobs = new JdbcDurableExecutionRepository(source,true);
        var now = Instant.parse("2026-10-01T10:00:00Z");
        var clock = Clock.fixed(now,ZoneOffset.UTC);
        var deadline = now.plusSeconds(600);
        var record = DurableExecutionRecord.queued("work", SpecialistId.of("workflow-review","1"),
            "a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),"protected-request",deadline,now,Duration.ofDays(1))
            .withGoalAuthority(direct ? "worker:review" : GoalExecutionRequest.TEAM_PREFIX+"assignment",direct)
            .claimed("owner",now,deadline);
        jobs.create(record);
        var raw = new DurableWorkflowCheckpointStore(jobs,security,mapper,clock,record);
        var store = ReviewCheckpointStore.forReviews(raw);
        assertThat(store.externalGoal()).isEqualTo(direct);
        assertThat(store.acceptsExternalAssignments()).isNotEqualTo(direct);
        var receipt = new Step("work:step:1",direct ? "worker_record_proposal" : "profile:repository-review",
            direct,Map.of("revision","0"),"e".repeat(64),Effect.EXECUTED,
            direct ? Map.of("status","provisional") : Map.of("state","COMPLETE"),direct ? null : "WORKFLOW_ASSIGNMENT");
        var base = checkpoint(receipt,0,State.RUNNING,deadline);
        assertThat(store.create(base)).isTrue();
        var selection = Map.of("outcome","completed","results",List.of(
            Map.of("ref","r1","revision",1,"decision","retain","reason","Confirmed by the approved evidence.")));
        var data = new LinkedHashMap<>(receipt.observation());
        data.put("managerReview",selection);
        if (!direct) data.put("followUp",true);
        var complete = checkpoint(receipt.observed(receipt.effect(),data,receipt.code()),1,State.COMPLETE,deadline);
        assertThatThrownBy(() -> raw.compareAndSet(base,complete)).hasMessage("WORKFLOW_RECEIPT_REPLAY_DENIED");
        data.put("untrusted","modified");
        var altered = checkpoint(receipt.observed(receipt.effect(),data,receipt.code()),1,State.COMPLETE,deadline);
        assertThatThrownBy(() -> store.compareAndSet(base,altered)).hasMessage("WORKFLOW_RECEIPT_REPLAY_DENIED");
        assertThat(store.compareAndSet(base,complete)).isTrue();
        assertThat(store.compareAndSet(base,complete)).isFalse();
        var reopened = new JdbcDurableExecutionRepository(source,false);
        var durable = new DurableWorkflowCheckpointStore(reopened,security,mapper,clock,reopened.findById("work").orElseThrow());
        var saved = durable.find("work").orElseThrow();
        assertThat(saved.steps()).hasSize(2).startsWith(receipt);
        assertThat(saved.steps().getLast().write()).isFalse();
        var restored = ReviewCheckpointStore.managerReview(saved);
        assertThat(restored).isEqualTo(selection);
        assertThat(new ExternalReview(List.of(new ExternalReview.Candidate("r1",1,"Confirmed",List.of())))
            .accepts(restored)).isTrue();
        assertThat(security.canonicalHash(restored)).isEqualTo(security.canonicalHash(selection));
        var resumed = ReviewCheckpointStore.forReviews(durable);
        assertThat(security.canonicalHash(resumed.find("work").orElseThrow())).isEqualTo(security.canonicalHash(complete));
        assertThat(resumed.compareAndSet(complete,checkpoint(complete.steps().getFirst(),2,State.COMPLETE,deadline))).isTrue();
        assertThat(durable.find("work").orElseThrow().steps()).isEqualTo(saved.steps());
    }

    @org.junit.jupiter.api.Test void revisionsAreNeitherCoercedNorTruncated() {
        var review = new ExternalReview(List.of(new ExternalReview.Candidate("r1",1,"Verified",List.of())));
        for (Object revision : List.of("1",1.0,java.math.BigInteger.valueOf(2),new java.math.BigInteger("4294967297"))) {
            var row = Map.of("ref","r1","revision",revision,"decision","retain","reason","Confirmed");
            var step = new Step("work:step:1","profile:review",false,Map.of(),"fingerprint",Effect.EXECUTED,
                Map.of("managerReview",Map.of("outcome","completed","results",List.of(row))),"WORKFLOW_ASSIGNMENT");
            var saved = checkpoint(step,1,State.COMPLETE,Instant.EPOCH);
            assertThat(review.accepts(ReviewCheckpointStore.managerReview(saved))).isFalse();
        }
    }

    private static WorkflowCheckpoint checkpoint(Step step,long version,State state,Instant deadline) {
        return new WorkflowCheckpoint("work","d".repeat(64),"b".repeat(64),"a".repeat(64),deadline,version,
            WorkflowAllowance.Usage.empty(),List.of(step),state,null,List.of(),null);
    }
}
