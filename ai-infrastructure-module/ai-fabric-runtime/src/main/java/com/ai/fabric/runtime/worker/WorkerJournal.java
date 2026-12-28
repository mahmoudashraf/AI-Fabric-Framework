package com.ai.fabric.runtime.worker;

import ai.fabric.execution.state.DurableExecutionSecurity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/**
 * One bounded encrypted journal per review. Inbox, command intents, wake and
 * delivery cursors share one commit. Never hold the lock during remote work.
 */
final class WorkerJournal {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    private final DurableExecutionSecurity security;
    private final String releaseId;
    final WorkerUpgrade upgrade;

    WorkerJournal(DataSource source, ObjectMapper mapper, DurableExecutionSecurity security) {
        this(source, mapper, security, "local");
    }

    WorkerJournal(DataSource source, ObjectMapper mapper, DurableExecutionSecurity security, String releaseId) {
        this.releaseId = releaseId;
        this.mapper = mapper;
        this.security = security;
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        // Join the framework's fenced commit when settling a segment.
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        db.execute("""
            create table if not exists loomai_worker_run (
                ref varchar(128) primary key, invocation varchar(160) unique,
                payload text not null, due bigint not null, purge_after bigint not null)
            """);
        db.execute("alter table loomai_worker_run add column if not exists parent_id varchar(160)");
        db.execute("create index if not exists loomai_worker_parent on loomai_worker_run(parent_id)");
        db.execute("create table if not exists loomai_worker_grant (digest varchar(128) primary key, expires bigint not null)");
        db.execute("create table if not exists loomai_worker_drain (release_id varchar(160) not null, subject_digest varchar(128) not null, primary key(release_id, subject_digest))");
        db.execute("create index if not exists loomai_worker_due on loomai_worker_run(due)");
        db.execute("create table if not exists loomai_worker_nonce (digest varchar(128) primary key, expires bigint not null)");
        db.execute("create table if not exists loomai_worker_release (release_id varchar(160) primary key, draining boolean not null)");
        upgrade = new WorkerUpgrade(this, db, tx, security, releaseId);
        try {
            db.update("insert into loomai_worker_release(release_id,draining) values (?,false)", releaseId);
        } catch (org.springframework.dao.DuplicateKeyException restart) {
            // Restarting the same release must not reopen admissions.
        }
        recoverDelivered();
    }

    // Older hosts parked delivered runs even with an outstanding remote job.
    private void recoverDelivered() {
        String after = "";
        while (true) {
            String cursor = after;
            var refs = tx.execute(txStatus -> {
                var batch = db.query("select ref from loomai_worker_run where ref>? and due=? and purge_after<>? order by ref limit 64 for update",
                    (rs, n) -> rs.getString(1), cursor, Long.MAX_VALUE, Long.MAX_VALUE);
                for (String ref : batch) {
                    var row = load(ref, false);
                    if (WorkerEvents.remotePending(row) || ReviewDelivery.pending(row) || WorkerEvents.unresolvedCommand(row))
                        db.update("update loomai_worker_run set payload=?,due=0 where ref=?", encode(ref,row.put("due",0)),ref);
                }
                return batch;
            });
            if (refs.isEmpty()) break;
            after = refs.getLast();
        }
    }

    boolean draining() {
        return Boolean.TRUE.equals(db.queryForObject(
            "select draining from loomai_worker_release where release_id=? for update", Boolean.class, releaseId));
    }

    // A service may close only its own admissions. Hold the release lock through
    // both its vote and the all-subject check, just as for new job admission.
    Map<String,Object> drainSubject(String subject, java.util.Set<String> subjects) {
        if (!subjects.contains(subject)) throw missing();
        return tx.execute(status -> {
            if (draining()) return drainStatus(false);
            var closed = db.queryForList("select subject_digest from loomai_worker_drain where release_id=?", String.class, releaseId);
            var fingerprint = security.canonicalHash(subject);
            if (!closed.contains(fingerprint)) {
                db.update("insert into loomai_worker_drain(release_id, subject_digest) values (?,?)", releaseId, fingerprint);
                closed.add(fingerprint);
            }
            return drainStatus(subjects.stream().map(security::canonicalHash).allMatch(closed::contains));
        });
    }

    Map<String,Object> drainStatus(boolean begin) {
        return tx.execute(txStatus -> {
            if (begin) db.update("update loomai_worker_release set draining=true where release_id=?", releaseId);
            boolean closed = draining();
            long pending = db.queryForObject("select count(*) from loomai_worker_run where purge_after=? or due<>?",
                Long.class, Long.MAX_VALUE, Long.MAX_VALUE);
            return Map.of("releaseId", releaseId, "draining", closed, "pending", pending);
        });
    }

    void nonce(String digest) {
        try {
            db.update("insert into loomai_worker_nonce values (?,?)", digest, Instant.now().plusSeconds(610).getEpochSecond());
        } catch (org.springframework.dao.DuplicateKeyException replay) {
            throw new ResponseStatusException(CONFLICT, "WORKER_SIGNATURE_REPLAY");
        }
    }

    String lookup(String run) {
        if (run == null || run.length() > 160) throw missing();
        return db.query("select ref from loomai_worker_run where invocation=?", (rs, n) -> rs.getString(1), run)
            .stream().findFirst().orElseThrow(WorkerJournal::missing);
    }

    List<String> assignments(String parent) {
        return db.query("select ref from loomai_worker_run where parent_id=? order by ref",
            (rs, n) -> rs.getString(1), parent);
    }

    // Avoid claiming a new application grant on a closed release. admit() repeats the
    // check under the admission lock after the remote authorization round trip.
    void checkAdmission(String ref, String subject) {
        tx.executeWithoutResult(status -> {
            boolean closed = draining();
            if (db.queryForObject("select count(*) from loomai_worker_run where ref=?", Integer.class, ref) == 0)
                requireOpen(closed, subject);
        });
    }

    private void requireOpen(boolean closed, String subject) {
        if (closed || subject != null && db.queryForObject(
            "select count(*) from loomai_worker_drain where release_id=? and subject_digest=?", Integer.class,
            releaseId, security.canonicalHash(subject)) != 0)
            throw new ResponseStatusException(CONFLICT, "WORKER_RELEASE_DRAINING");
    }

    void admit(String ref, ObjectNode state) {
        tx.executeWithoutResult(txStatus -> {
            // Serialize admission with the irreversible release drain, including across replicas.
            boolean closed = draining();
            if (db.queryForObject("select count(*) from loomai_worker_run where ref=?", Integer.class, ref) != 0) {
                if (!read(ref).path("fingerprint").equals(state.path("fingerprint")))
                    throw new ResponseStatusException(CONFLICT, "WORKER_REQUEST_CONFLICT");
                return;
            }
            requireOpen(closed, state.path("applicationSubject").textValue());
            if (state.has("grantExpiry")) {
                // One approval cannot start a second job through either entry point.
                var grant = security.canonicalHash(List.of(state.required("deployment"), state.required("tenant"),
                    state.required("applicationSubject"), state.required("reviewGrantRef")));
                db.update("delete from loomai_worker_grant where expires<=?", System.currentTimeMillis());
                try {
                    db.update("insert into loomai_worker_grant(digest,expires) values (?,?)", grant, state.required("grantExpiry").asLong());
                } catch (org.springframework.dao.DuplicateKeyException replay) {
                    throw new ResponseStatusException(CONFLICT, "WORKER_GRANT_ALREADY_USED");
                }
            }
            db.update("insert into loomai_worker_run(ref,payload,due,purge_after,parent_id) values (?,?,?,?,?)",
                ref, encode(ref, state), Instant.now().plusSeconds(15).getEpochSecond(), Long.MAX_VALUE, state.path("parentGoalId").textValue());
        });
    }

    ObjectNode read(String ref) { return load(ref, false); }

    private ObjectNode load(String ref, boolean lock) {
        var state = protectedRow(ref, lock);
        if (state.has("retiredUnconfirmed")) throw new ResponseStatusException(GONE, "WORKER_HISTORY_EXPIRED");
        return state;
    }

    ObjectNode protectedRow(String ref, boolean lock) {
        var encoded = db.query("select payload from loomai_worker_run where ref=?" + (lock ? " for update" : ""),
            (rs, n) -> rs.getString(1), ref).stream().findFirst().orElseThrow(WorkerJournal::missing);
        ObjectNode state;
        try {
            state = (ObjectNode) mapper.readTree((String) security.unprotect(encoded, ref).get("state"));
        } catch (Exception invalid) {
            throw new IllegalStateException("WORKER_PROTECTED_STATE_UNAVAILABLE");
        }
        return state;
    }

    private String encode(String ref, ObjectNode state) {
        String body = state.toString();
        if (body.length() > 4_000_000) throw new ResponseStatusException(PAYLOAD_TOO_LARGE, "WORKER_JOURNAL_LIMIT");
        return security.protect(Map.of("state", body), ref);
    }

    <T> T edit(String ref, Function<ObjectNode, T> operation) {
        return tx.execute(transaction -> {
            var state = load(ref, true);
            var result = operation.apply(state);
            // Only a resolved remote job may be parked outside the drain count.
            if (state.has("purge") && (WorkerEvents.remotePending(state) || WorkerEvents.unresolvedCommand(state) || ReviewDelivery.pending(state))
                    && state.path("due").asLong() > state.path("purge").asLong()) {
                state.set("due", state.get("purge"));
            }
            db.update("update loomai_worker_run set payload=?, invocation=?, due=?, purge_after=? where ref=?",
                encode(ref, state), state.path("runId").asText(null), state.path("due").asLong(0),
                state.path("purge").asLong(Long.MAX_VALUE), ref);
            return result;
        });
    }

    List<String> due() {
        long now = Instant.now().getEpochSecond();
        db.update("delete from loomai_worker_nonce where expires < ?", now);
        tx.executeWithoutResult(txStatus -> {
            var expired = db.query("select ref from loomai_worker_run where purge_after<=? order by ref limit 32 for update",
                (rs, n) -> rs.getString(1), now);
            for (String ref : expired) {
                var row = load(ref, false);
                if (WorkerEvents.remotePending(row) || ReviewDelivery.pending(row) || WorkerEvents.unresolvedCommand(row)) {
                    // Retention erases the review, not the release fence. MAX/MAX is pending but never dispatched.
                    var fence = mapper.createObjectNode().put("retiredUnconfirmed", true);
                    fence.set("release", row.get("release"));
                    // Keep the distinction after erasure. Unknown dispatch is never just a missing ACK.
                    if (WorkerUpgrade.expiredDelivery(row, System.currentTimeMillis())) {
                        fence.put("expiredDelivery", true).set("reviewDigest", row.required("reviewDigest"));
                        fence.put("chat", row.has("parentGoalId"));
                    }
                    db.update("update loomai_worker_run set payload=?,due=?,purge_after=? where ref=?",
                        encode(ref, fence), Long.MAX_VALUE, Long.MAX_VALUE, ref);
                } else db.update("delete from loomai_worker_run where ref=?", ref);
            }
        });
        return db.query("select ref from loomai_worker_run where due<=? and purge_after>? order by due limit 16",
            (rs, n) -> rs.getString(1), now, now);
    }

    static ResponseStatusException missing() { return new ResponseStatusException(NOT_FOUND, "WORKER_RUN_NOT_FOUND"); }
}
