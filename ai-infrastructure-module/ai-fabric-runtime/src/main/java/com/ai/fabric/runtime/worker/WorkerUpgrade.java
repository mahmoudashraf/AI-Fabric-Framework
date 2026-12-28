package com.ai.fabric.runtime.worker;

import ai.fabric.execution.state.DurableExecutionSecurity;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.CONFLICT;

/** A stop is conditional on the same release, plan, operator and exact work observed at preview. */
final class WorkerUpgrade {
    enum Action { REQUEST_CANCEL, RETIRE_EXPIRED_DELIVERY, SETTLING, UNRESOLVED }
    record Work(String reference, String route, Action action) {}
    record Preview(String operationId, String scope, String releaseId, long expiresAt, boolean draining,
                   List<Work> work) {}
    record Receipt(String operationId, String scope, String releaseId, int cancellations, int expiredDeliveries) {}
    private record Entry(String ref, Work work, String fingerprint, boolean retired) {}
    private record Approval(String scope, String snapshot, long expires, String reason, int cancelled, int expired) {}

    private final WorkerJournal journal;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final DurableExecutionSecurity security;
    private final String release;

    WorkerUpgrade(WorkerJournal journal, JdbcTemplate db, TransactionTemplate tx,
                  DurableExecutionSecurity security, String release) {
        this.journal = journal;
        this.db = db;
        this.tx = tx;
        this.security = security;
        this.release = release;
        db.execute("""
            create table if not exists loomai_worker_upgrade (
              operation_id varchar(64) primary key, release_id varchar(160) not null,
              scope_digest varchar(64) not null, work_digest varchar(160) not null,
              expires bigint not null, reason varchar(40), confirmed_at bigint,
              cancellations integer, expired_deliveries integer)
            """);
        db.execute("""
            create table if not exists loomai_worker_disposition (
              operation_id varchar(64) not null, work_ref varchar(160) not null,
              disposition varchar(40) not null, evidence varchar(160) not null,
              primary key(operation_id, work_ref))
            """);
    }

    static boolean expiredDelivery(ObjectNode row, long now) {
        // A missing acknowledgement says nothing about whether the receiver committed.
        return ReviewDelivery.pending(row) && row.hasNonNull("reviewDigest") && row.hasNonNull("reviewBody")
            && row.has("purge") && (row.has("outcome") || row.has("parentGoalId"))
            && row.path("deliveryCutoff").isIntegralNumber() && row.path("deliveryCutoff").asLong() <= now
            && row.path("reviewUncertain").isBoolean() && !row.path("reviewUncertain").booleanValue()
            && !row.has("pending") && !row.has("gapUntil") && !WorkerEvents.remotePending(row)
            && row.path("delivered").asInt() == row.path("timeline").size();
    }

    private Action action(ObjectNode row, long now) {
        if (!release.equals(row.path("release").textValue())) return Action.UNRESOLVED;
        if (row.has("retiredUnconfirmed")) {
            return row.path("expiredDelivery").booleanValue() && row.hasNonNull("reviewDigest")
                ? Action.RETIRE_EXPIRED_DELIVERY : Action.UNRESOLVED;
        }
        if (expiredDelivery(row, now)) return Action.RETIRE_EXPIRED_DELIVERY;
        // Never discard a dispatch intent, missing command receipt or broken event chain.
        if (row.has("pending") || row.has("gapUntil") || !row.hasNonNull("runId")
                || WorkerEvents.remotePending(row) && (!row.has("jobId") || row.has("outcome") || row.has("purge")
                    || now >= row.path("deadline").asLong()))
            return Action.UNRESOLVED;
        if (row.has("stop") || row.has("outcome") || row.has("purge") || row.has("handback"))
            return Action.SETTLING;
        return Action.REQUEST_CANCEL;
    }

    private List<Entry> inventory(long now) {
        // Admission holds this same release lock. Lock rows in a stable order, without doing remote I/O.
        var refs = db.queryForList("""
            select ref from loomai_worker_run where purge_after=? or due<>? order by ref limit 129 for update
            """, String.class, Long.MAX_VALUE, Long.MAX_VALUE);
        if (refs.size() > 128) throw conflict("WORKER_STOP_PREVIEW_TOO_LARGE");
        var entries = new ArrayList<Entry>();
        for (String ref : refs) {
            var row = journal.protectedRow(ref, false);
            String route = row.has("parentGoalId") || row.path("chat").booleanValue() ? "CHAT" : "DIRECT";
            var work = new Work(security.canonicalHash(ref), route, action(row, now));
            // A scheduler lease refresh alone does not change which work is being interrupted.
            row.remove("due");
            entries.add(new Entry(ref, work, security.canonicalHash(row), row.has("retiredUnconfirmed")));
        }
        return entries;
    }

    private String fingerprint(List<Entry> entries) {
        return security.canonicalHash(entries.stream().map(e ->
            List.of(e.work.reference(), e.work.action().name(), e.fingerprint)).toList());
    }

    Preview preview(String scope) {
        return tx.execute(status -> {
            boolean draining = journal.draining();
            long now = System.currentTimeMillis();
            var entries = inventory(now);
            var work = entries.stream().map(Entry::work).toList();
            db.update("delete from loomai_worker_upgrade where reason is null and expires<=?", now);
            if (!draining || !eligible(entries)) return new Preview(null, scope, release, 0, draining, work);
            String id = UUID.randomUUID().toString();
            long expires = now + 120_000;
            db.update("""
                insert into loomai_worker_upgrade(operation_id,release_id,scope_digest,work_digest,expires)
                values(?,?,?,?,?)
                """, id, release, scope, fingerprint(entries), expires);
            return new Preview(id, scope, release, expires, true, work);
        });
    }

    private boolean eligible(List<Entry> entries) {
        return entries.stream().noneMatch(e -> e.work.action() == Action.UNRESOLVED)
            && entries.stream().anyMatch(e -> e.work.action() != Action.SETTLING);
    }

    Receipt confirm(String scope, String id, String reason) {
        return tx.execute(status -> {
            if (!journal.draining()) throw conflict("WORKER_DRAIN_REQUIRED");
            var approval = db.query("""
                select scope_digest,work_digest,expires,reason,cancellations,expired_deliveries
                from loomai_worker_upgrade where operation_id=? and release_id=? for update
                """, (rs,n) -> new Approval(rs.getString(1), rs.getString(2), rs.getLong(3),
                    rs.getString(4), rs.getInt(5), rs.getInt(6)), id, release).stream().findFirst()
                .orElseThrow(() -> conflict("WORKER_STOP_PREVIEW_REQUIRED"));
            if (!approval.scope.equals(scope) || reason == null || !Set.of("MAINTENANCE","RECOVERY","SECURITY").contains(reason))
                throw conflict("WORKER_STOP_APPROVAL_MISMATCH");
            if (approval.reason != null) {
                if (!approval.reason.equals(reason)) throw conflict("WORKER_STOP_APPROVAL_MISMATCH");
                return new Receipt(id, scope, release, approval.cancelled, approval.expired);
            }
            long now = System.currentTimeMillis();
            var entries = inventory(now);
            if (approval.expires <= System.currentTimeMillis() || !eligible(entries)
                    || !approval.snapshot.equals(fingerprint(entries))) throw conflict("WORKER_STOP_PREVIEW_STALE");
            int cancelled = 0, expired = 0;
            for (var entry : entries) {
                var action = entry.work.action();
                if (action == Action.SETTLING) continue;
                if (action == Action.REQUEST_CANCEL) {
                    // The normal recovery worker cancels the parent/direct goal and verifies remote shutdown.
                    journal.edit(entry.ref, row -> row.put("stop","CANCEL_REQUESTED").put("due",0)
                        .put("revision",row.path("revision").asInt()+1));
                    cancelled++;
                } else if (action == Action.RETIRE_EXPIRED_DELIVERY) {
                    if (entry.retired) {
                        // Only the erased marker is removed. Its disposition and evidence commit atomically.
                        if (db.update("delete from loomai_worker_run where ref=? and due=? and purge_after=?",
                                entry.ref, Long.MAX_VALUE, Long.MAX_VALUE) != 1) throw conflict("WORKER_STOP_DRIFT");
                    } else journal.edit(entry.ref, row -> row.put("deliveryRetiredBy",id).put("due",Long.MAX_VALUE));
                    expired++;
                } else throw conflict("WORKER_STOP_UNRESOLVED");
                db.update("insert into loomai_worker_disposition(operation_id,work_ref,disposition,evidence) values(?,?,?,?)",
                    id, entry.work.reference(), action.name(), entry.fingerprint);
            }
            db.update("""
                update loomai_worker_upgrade set reason=?, confirmed_at=?, cancellations=?, expired_deliveries=?
                where operation_id=?
                """, reason, Instant.now().toEpochMilli(), cancelled, expired, id);
            return new Receipt(id, scope, release, cancelled, expired);
        });
    }

    private static ResponseStatusException conflict(String code) {
        return new ResponseStatusException(CONFLICT, code);
    }
}
