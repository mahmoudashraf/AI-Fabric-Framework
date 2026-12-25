package com.ai.fabric.runtime.worker;

import ai.fabric.execution.state.DurableExecutionSecurity;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.InetAddress;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static com.ai.fabric.runtime.worker.WorkerEvents.*;
import static org.assertj.core.api.Assertions.*;

class WorkerEventsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ObjectNode binding = mapper.createObjectNode().put("maxEvents",100).put("maxEventBytes",4096)
        .put("gapSeconds",5).put("retentionSeconds",60).put("workerKeyId","in").put("deliveryKeyId","out")
        .put("deliveryUrl","https://example.com/review/events");
    private final ObjectNode state = mapper.createObjectNode().put("runId","run").put("delegationId","d")
        .put("reviewGrantRef","grant").put("snapshotRef","snapshot").put("startIntent","op");
    @BeforeEach void init() { state.putArray("scope").add("evidence-1"); }
    private ObjectNode event(int n, String type) {
        var e = mapper.createObjectNode().put("version",1).put("runId","run").put("delegationId","d")
            .put("sequence",n).put("type",type).put("observedAt","2026-12-18T12:00:00Z").put("jobId","job").put("eventId","e"+n);
        e.putObject("data").put("text","Not instructions").putArray("evidenceRefs").add("evidence-1");
        return e;
    }

    @Test void callbacksBeforeReceiptAndTerminalOverGapCannotCompleteOrSteer() {
        var receipt = accept(state,event(1,"progress"),binding);
        assertThat(state.has("through")).isFalse();
        assertThat(accept(state,event(1,"progress"),binding)).isEqualTo(receipt);
        state.put("jobId","job");
        advance(state,binding);
        assertThat(state.path("through").asInt()).isOne();
        assertThat(state.has("wake")).isFalse();
        accept(state,event(3,"completed"),binding);
        assertThat(state.has("terminalSequence")).isTrue();
        assertThat(state.has("gapUntil")).isTrue();
        assertThat(complete(state)).isFalse();
        assertThatThrownBy(() -> accept(state,event(4,"observation"),binding)).isInstanceOf(ResponseStatusException.class);
        accept(state,event(2,"observation"),binding);
        assertThat(state.has("gapUntil")).isFalse();
        assertThat(state.path("wake").asInt()).isEqualTo(3);
        assertThat(complete(state)).isFalse();
        state.put("coveredThrough",3).put("segmentWake",3).putArray("coverage").add("evidence-1");
        assertThat(complete(state)).isTrue();
    }

    @Test void badReferencesJobScopeAndConflictsAreRejected() {
        state.put("jobId","job");
        for (String field : List.of("jobId","runId","delegationId","reviewGrantRef","snapshotRef"))
            assertThatThrownBy(() -> accept(state,event(1,"observation").put(field,"foreign"),binding))
                .isInstanceOf(ResponseStatusException.class);
        var foreign = event(1,"observation");
        foreign.withObject("/data").putArray("evidenceRefs").add("foreign");
        assertThatThrownBy(() -> accept(state,foreign,binding)).isInstanceOf(ResponseStatusException.class);
        accept(state,event(1,"observation"),binding);
        assertThatThrownBy(() -> accept(state,event(1,"progress"),binding)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> accept(state,event(1,"observation").put("eventId","another"),binding))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(state.path("through").asInt()).isOne();
    }

    @Test void revisionsNeedTheCurrentProposalAndObservedEvidence() {
        state.put("jobId","job");
        var input = mapper.createObjectNode().put("status","provisional").put("summary","Check policy");
        input.putArray("evidenceRefs").add("evidence-1");
        assertThatThrownBy(() -> propose(state,input)).isInstanceOf(ResponseStatusException.class);
        accept(state,event(1,"observation"),binding);
        var row = propose(state,input);
        String proposal = row.get("proposalId").textValue();
        input.put("proposalId",proposal).put("expectedRevision",1).put("status","withdrawn");
        assertThat(propose(state,input).get("revision").asInt()).isEqualTo(2);
        var before = state.deepCopy();
        assertThatThrownBy(() -> propose(state,input)).isInstanceOfSatisfying(ProposalRevisionConflict.class,
            conflict -> assertThat(conflict.currentRevision).isEqualTo(2));
        assertThat(state).isEqualTo(before);
        finish(state,"completed",null,binding);
        assertThat(state.path("outcome").asText()).isEqualTo("partial");
        assertThat(state.at("/timeline/3/proposals/0/revision").asInt()).isEqualTo(2);
        accept(state,event(2,"completed"),binding);
        assertThat(state.path("wake").asInt()).isOne();
    }

    @Test void conflictingStatusCannotTurnFailedOrCancelledWorkIntoSuccess() {
        for (String type : List.of("failed", "cancelled")) {
            var row = state.deepCopy().put("jobId", "job");
            accept(row, event(1, type), binding);
            row.put("remoteState", "completed").put("coveredThrough", 1).put("segmentWake", 1)
                .putArray("coverage").add("evidence-1");
            assertThat(complete(row)).isFalse();
            finish(row, "completed", "Conflicting report", binding);
            assertThat(row.at("/timeline/1/status").asText()).isEqualTo("partial");
        }
    }

    @Test void onlyAcceptsAnAcknowledgementForTheDeliveredCursor() {
        var entry = mapper.createObjectNode().put("cursor", "c1");
        var receipt = mapper.createObjectNode().put("cursor","c2").put("disposition","stored");
        assertThatThrownBy(() -> WorkerChannel.requireReceipt(entry, receipt)).isInstanceOf(ResponseStatusException.class);
        receipt.put("cursor","c1");
        WorkerChannel.requireReceipt(entry, receipt);
        WorkerChannel.requireReceipt(entry, receipt.put("disposition","duplicate"));
        receipt.put("disposition","pending");
        assertThatThrownBy(() -> WorkerChannel.requireReceipt(entry, receipt)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void authenticatesExactPathBodyAndDirection() throws Exception {
        var channel = new WorkerChannel(mapper,binding,"a".repeat(32),"b".repeat(32));
        String t = Long.toString(Instant.now().getEpochSecond()), nonce = UUID.randomUUID().toString();
        var bytes = mapper.writeValueAsBytes(event(1,"progress"));
        String signature = WorkerChannel.signature("a".repeat(32),"/events",t,nonce,bytes);
        channel.verify("/events","in",t,nonce,signature,bytes);
        assertThatThrownBy(() -> channel.verify("/other","in",t,nonce,signature,bytes)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> channel.verify("/events","out",t,nonce,signature,bytes)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> channel.verify("/events","in",t,nonce,signature,new byte[0])).isInstanceOf(ResponseStatusException.class);
        assertThat(WorkerChannel.publicAddress(InetAddress.getByName("169.254.169.254"))).isFalse();
        assertThat(WorkerChannel.publicAddress(InetAddress.getByName("::1"))).isFalse();
    }

    @Test void legacyDeliveredRunIsRecoveredAndRetentionErasesOnlyThePayloadNotTheDrainFence() {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var security = new DurableExecutionSecurity(mapper,"worker-restart-encryption-secret-0001","worker-restart-fingerprint-secret-0001");
        var journal = new WorkerJournal(db,mapper,security);
        state.put("release","local").put("jobId","job").put("stop","CANCEL_REQUESTED").put("objective","Private review");
        finish(state,"cancelled",null,binding);
        state.put("delivered",1).put("due",Long.MAX_VALUE);
        journal.admit("ref",state);
        var sql = new JdbcTemplate(db);
        sql.update("update loomai_worker_run set due=?,purge_after=? where ref='ref'",Long.MAX_VALUE,state.path("purge").asLong());
        var restarted = new WorkerJournal(db,mapper,security);
        assertThat(restarted.drainStatus(true)).containsEntry("pending",1L);
        assertThat(restarted.due()).containsExactly("ref");
        restarted.edit("ref",row -> row.put("purge",1L).put("due",Long.MAX_VALUE));
        assertThat(restarted.due()).isEmpty();
        var fence = sql.queryForObject("select payload from loomai_worker_run where ref='ref'",String.class);
        assertThat(security.unprotect(fence,"ref").get("state").toString()).contains("retiredUnconfirmed")
            .doesNotContain("Private review","reviewGrantRef","snapshotRef","evidence-1","timeline");
        var retained = new WorkerJournal(db,mapper,security);
        assertThat(retained.drainStatus(false)).containsEntry("pending",1L).containsEntry("draining",true);
        assertThatThrownBy(() -> retained.read("ref")).isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode().value()).isEqualTo(410));
    }

    @Test void unboundEarlyTerminalIsNotProofOfRemoteShutdown() {
        state.put("stop","CANCEL_REQUESTED");
        accept(state,event(1,"cancelled"),binding);
        assertThat(remotePending(state)).isTrue();
        assertThat(remotePending(state.deepCopy().put("jobId","other"))).isTrue();
        assertThat(remotePending(state.put("jobId","job"))).isFalse();
    }

    @Test void eachApplicationClosesOnlyItsOwnAdmissionsAcrossRestarts() {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var security = new DurableExecutionSecurity(mapper,"worker-restart-encryption-secret-0001","worker-restart-fingerprint-secret-0001");
        var journal = new WorkerJournal(db, mapper, security);
        var owners = Set.of("app:review", "app:search");
        assertThatThrownBy(() -> journal.drainSubject("other", owners)).isInstanceOf(ResponseStatusException.class);
        assertThat(journal.drainSubject("app:review", owners)).containsEntry("draining", false);
        var restart = new WorkerJournal(db, mapper, security);
        assertThat(restart.drainSubject("app:review", owners)).containsEntry("draining", false);
        assertThatThrownBy(() -> restart.admit("first", state.put("applicationSubject", "app:review")))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("WORKER_RELEASE_DRAINING");
        restart.admit("second", state.put("applicationSubject", "app:search"));
        assertThat(journal.drainSubject("app:search", owners)).containsEntry("draining", true).containsEntry("pending", 1L);
        assertThatThrownBy(() -> restart.admit("third", state)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void encryptedJournalSurvivesRestartAndCompetingConsumers() throws Exception {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var security = new DurableExecutionSecurity(mapper,"worker-restart-encryption-secret-0001","worker-restart-fingerprint-secret-0001");
        var a = new WorkerJournal(db,mapper,security);
        state.put("jobId","job").put("fingerprint","original");
        a.admit("ref",state);
        var b = new WorkerJournal(db,mapper,security);
        a.nonce("digest");
        assertThatThrownBy(() -> b.nonce("digest")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> b.admit("ref",state.deepCopy().put("fingerprint","conflict"))).isInstanceOf(ResponseStatusException.class);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var f1 = pool.submit(() -> a.edit("ref",s -> accept(s,event(1,"observation"),binding)));
            var f2 = pool.submit(() -> b.edit("ref",s -> accept(s,event(1,"observation"),binding)));
            assertThat(f1.get()).isEqualTo(f2.get());
        }
        assertThat(b.read(b.lookup("run")).get("timeline").size()).isOne();
        assertThat(b.due()).containsExactly("ref");
        assertThat(a.drainStatus(true)).containsEntry("draining",true).containsEntry("pending",1L);
        assertThatThrownBy(() -> b.admit("other",state)).isInstanceOf(ResponseStatusException.class);
        b.admit("ref",state);
        b.edit("ref", row -> {
            accept(row,event(2,"cancelled"),binding);
            return row.put("purge", 2000000000L).put("due",Long.MAX_VALUE);
        });
        var restarted = new WorkerJournal(db,mapper,security);
        assertThat(restarted.drainStatus(false)).containsEntry("draining",true).containsEntry("pending",0L);
        assertThatThrownBy(() -> restarted.admit("other",state)).isInstanceOf(ResponseStatusException.class);
        var replacement = new WorkerJournal(db,mapper,security,"next-release");
        replacement.admit("other",state);
        assertThat(replacement.drainStatus(false)).containsEntry("draining",false).containsEntry("pending",1L);
        assertThat(new JdbcTemplate(db).queryForList("select payload from loomai_worker_run",String.class))
            .hasSize(2).allSatisfy(payload -> assertThat(payload).doesNotContain("evidence-1","Not instructions","reviewGrantRef"));
    }
}
