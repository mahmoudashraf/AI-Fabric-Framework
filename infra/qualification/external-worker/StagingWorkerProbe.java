package com.ai.fabric.runtime.worker;

import ai.fabric.execution.state.DurableExecutionSecurity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import javax.sql.DataSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static com.ai.fabric.runtime.worker.WorkerEvents.*;
import static org.assertj.core.api.Assertions.assertThat;

/** No provider calls. Requires a new disposable database in an isolated, shared loopback namespace. */
public final class StagingWorkerProbe {
    public static void main(String[] args) throws Exception {
        var source = new PGSimpleDataSource();
        source.setURL("jdbc:postgresql://127.0.0.1:5432/worker_proof");
        source.setUser("worker_proof");
        source.setPassword(System.getenv("POSTGRES_PASSWORD"));
        var json = new ObjectMapper();
        var security = new DurableExecutionSecurity(json,"test-only-isolated-encryption-secret-0001",
            "test-only-isolated-fingerprint-secret-0002");
        var repo = new WorkerJournal(source,json,security);
        var policy = json.createObjectNode().put("maxEvents",20).put("maxEventBytes",4096)
            .put("gapSeconds",30).put("retentionSeconds",300);
        if (args[0].equals("admit")) {
            var state = json.createObjectNode().put("fingerprint","proof").put("runId","run")
                .put("reviewGrantRef","grant").put("snapshotRef","snapshot").put("delegationId","delegation")
                .put("startIntent","command").put("jobId","job");
            state.putArray("scope").add("evidence-1");
            repo.admit("worker:proof",state);
            repo.edit("worker:proof",row -> accept(row,event(json,1,"observation"),policy));
            assertThat(repo.drainStatus(true)).containsEntry("pending",1L);
            assertThat(new JdbcTemplate(source).queryForObject("select payload from loomai_worker_run",String.class))
                .doesNotContain("evidence-1","reviewGrantRef");
            System.out.println("PASS encrypted admission, observation and durable wake");
            return;
        }
        String ref = repo.lookup("run");
        assertThat(repo.due()).containsExactly(ref);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            repo.edit(ref,row -> row.put("consumed",1));
            status.setRollbackOnly();
        });
        assertThat(repo.read(ref).has("consumed")).isFalse();
        var event = event(json,2,"completed");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var b = new WorkerJournal(source,json,security);
            var first = executor.submit(() -> repo.edit(ref,row -> accept(row,event,policy)));
            var second = executor.submit(() -> b.edit(ref,row -> accept(row,event,policy)));
            assertThat(first.get()).isEqualTo(second.get());
        }
        assertThat(repo.read(ref).get("timeline").size()).isEqualTo(2);
        assertThat(repo.read(ref).get("through").asInt()).isEqualTo(2);
        assertThat(repo.drainStatus(false)).containsEntry("draining",true).containsEntry("pending",1L);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> repo.admit("second",json.createObjectNode()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        repo.edit(ref, row -> row.put("due",Long.MAX_VALUE).put("purge",Instant.now().plusSeconds(300).getEpochSecond()));
        assertThat(repo.drainStatus(false)).containsEntry("pending",0L);
        System.out.println("PASS release drain across restart; existing callbacks accepted, new admission denied");
        System.out.println("PASS process restart, cursor rollback and concurrent callback deduplication");
        var test = Class.forName("ai.fabric.execution.gateway.DurableAIExecutionGatewayTest");
        var constructor = test.getDeclaredConstructor();
        constructor.setAccessible(true);
        var restart = test.getDeclaredMethod("verifyRestartAndCompetingWakes", DataSource.class);
        restart.setAccessible(true);
        restart.invoke(constructor.newInstance(),source);
        System.out.println("PASS framework parked goal, owner fences, competing wakes and lost dispatch recovery");
    }

    private static ObjectNode event(ObjectMapper mapper, int n, String type) {
        var e = mapper.createObjectNode().put("version",1).put("runId","run").put("delegationId","delegation")
            .put("sequence",n).put("type",type).put("observedAt",Instant.now().toString())
            .put("jobId","job").put("eventId",UUID.randomUUID().toString());
        e.putObject("data").put("text","Synthetic test only").putArray("evidenceRefs").add("evidence-1");
        return e;
    }
}
