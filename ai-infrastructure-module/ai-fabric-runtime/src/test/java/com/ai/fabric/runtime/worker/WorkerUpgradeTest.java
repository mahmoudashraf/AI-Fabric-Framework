package com.ai.fabric.runtime.worker;

import ai.fabric.execution.state.DurableExecutionSecurity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static com.ai.fabric.runtime.worker.WorkerUpgrade.Action.*;

class WorkerUpgradeTest {
    private final ObjectMapper json = new ObjectMapper();
    private final DurableExecutionSecurity security = new DurableExecutionSecurity(json,
        "worker-restart-encryption-secret-0001","worker-restart-fingerprint-secret-0001");
    private final JdbcDataSource source = new JdbcDataSource();
    private final String scope = "a".repeat(64);
    private WorkerJournal journal;
    private JdbcTemplate db;

    @BeforeEach void setup() {
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        db = new JdbcTemplate(source);
        journal = new WorkerJournal(source, json, security, "rel");
    }

    private ObjectNode work(String ref) {
        return json.createObjectNode().put("release","rel").put("revision",1).put("runId",ref)
            .put("deadline",System.currentTimeMillis()+60000).put("objective","private");
    }

    private void add(String ref, ObjectNode row) {
        journal.admit(ref,row);
        journal.edit(ref, s -> s);
    }

    private ObjectNode delivery(String ref) {
        var row = work(ref).put("outcome","completed").put("decisionProfile","profile")
            .put("reviewDigest","digest").put("reviewBody","sensitive").put("reviewUncertain",false)
            .put("startIntent","cmd").put("jobId","job").put("terminalReceipt","completed")
            .put("deliveryCutoff",1L).put("purge",System.currentTimeMillis()/1000+3600);
        return row.put("due",row.get("purge").longValue());
    }

    @Test void cancelUsesExistingRecoveryAndNeverConfirmsShutdownOrReopensOnRestart() {
        add("first",work("first").put("startIntent","start").put("jobId","remote"));
        add("second",work("second").put("parentGoalId","parent"));
        assertThat(journal.upgrade.preview(scope).operationId()).isNull();
        journal.drainSubject("backend",Set.of("backend"));
        var preview = journal.upgrade.preview(scope);
        assertThat(preview.work()).extracting(WorkerUpgrade.Work::route).containsExactly("DIRECT","CHAT");
        assertThat(preview.toString()).doesNotContain("private","parent","remote");
        String id = preview.operationId();
        var receipt = journal.upgrade.confirm(scope,id,"MAINTENANCE");
        assertThat(receipt.cancellations()).isEqualTo(2);
        var restarted = new WorkerJournal(source,json,security,"rel");
        assertThat(restarted.upgrade.confirm(scope,id,"MAINTENANCE")).isEqualTo(receipt);
        assertThatThrownBy(() -> restarted.upgrade.confirm(scope,id,"RECOVERY")).isInstanceOf(ResponseStatusException.class);
        assertThat(restarted.due()).containsExactlyInAnyOrder("first","second");
        assertThat(restarted.read("first").path("stop").asText()).isEqualTo("CANCEL_REQUESTED");
        assertThat(restarted.read("second").path("revision").asInt()).isEqualTo(2);
        assertThat(restarted.drainStatus(false)).containsEntry("pending",2L);
        assertThatThrownBy(() -> restarted.checkAdmission("new","backend")).isInstanceOf(ResponseStatusException.class);
    }

    @Test void retiredAndRetainedExpiredReceiptsAreAuditedWithoutInventingAcknowledgments() {
        add("gone",delivery("gone").put("purge",1L));
        add("saved",delivery("saved"));
        journal.drainStatus(true);
        journal.due();
        var review = journal.upgrade.preview(scope);
        assertThat(review.work()).extracting(WorkerUpgrade.Work::action).containsOnly(RETIRE_EXPIRED_DELIVERY);
        assertThat(journal.upgrade.confirm(scope,review.operationId(),"RECOVERY").expiredDeliveries()).isEqualTo(2);
        assertThat(journal.read("saved").has("reviewAck")).isFalse();
        assertThat(ReviewDelivery.pending(journal.read("saved"))).isFalse();
        assertThat(db.queryForObject("select count(*) from loomai_worker_disposition",Integer.class)).isEqualTo(2);
        assertThat(new WorkerJournal(source,json,security,"rel").drainStatus(false)).containsEntry("pending",0L);
    }

    @Test void unresolvedDispatchAndUnknownScopeHoldEntireBatchEvenAfterRetention() {
        add("one",work("one"));
        add("unknown",delivery("unknown").put("purge",1L).put("pending","command"));
        add("foreign",delivery("foreign").put("release","different"));
        add("uncertain",delivery("uncertain").without("terminalReceipt"));
        journal.drainStatus(true);
        journal.due();
        var preview = journal.upgrade.preview(scope);
        assertThat(preview.work()).extracting(WorkerUpgrade.Work::action)
            .containsExactlyInAnyOrder(REQUEST_CANCEL,UNRESOLVED,UNRESOLVED,UNRESOLVED);
        assertThat(preview.operationId()).isNull();
        assertThat(journal.read("one").has("stop")).isFalse();
        assertThat(journal.drainStatus(false)).containsEntry("pending",4L);
    }

    @Test void driftExpiredOrCrossPlanPreviewCannotStopWork() {
        add("item",work("item"));
        journal.drainStatus(true);
        var first = journal.upgrade.preview(scope);
        assertThatThrownBy(() -> journal.upgrade.confirm("other",first.operationId(),"RECOVERY"))
            .isInstanceOf(ResponseStatusException.class);
        journal.edit("item", row -> row.put("revision",2));
        assertThatThrownBy(() -> journal.upgrade.confirm(scope,first.operationId(),"RECOVERY"))
            .isInstanceOf(ResponseStatusException.class);
        var second = journal.upgrade.preview(scope);
        db.update("update loomai_worker_upgrade set expires=1");
        assertThatThrownBy(() -> journal.upgrade.confirm(scope,second.operationId(),"RECOVERY"))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(journal.read("item").has("stop")).isFalse();
    }
}
