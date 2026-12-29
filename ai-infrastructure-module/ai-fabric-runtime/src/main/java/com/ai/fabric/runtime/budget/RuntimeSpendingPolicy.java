package com.ai.fabric.runtime.budget;

import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.ProviderBudgetLedger.ChatReceipt;
import com.ai.fabric.budget.ProviderBudgetLedger.TrackedTurn;
import com.ai.fabric.runtime.auth.RuntimeAuthContext;
import com.ai.fabric.runtime.budget.RuntimeBudgetBindingService.StoreReceipt;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** The generation store owns the setting. Each request still needs its own verified authority. */
public final class RuntimeSpendingPolicy {
    public enum Mode { ENFORCED, TRACK_ONLY }
    public record Change(UUID changeId, String releaseId, UUID storeUuid, String approvalId,
                         String runtimeFingerprint, Long expectedRevision, Mode mode, boolean confirmBillableUsage) {}
    public record Status(String releaseId, UUID storeUuid, String approvalId, String runtimeFingerprint,
                         long revision, Mode mode, UUID changeId, Totals tracked) {}
    public record Totals(long admissions, long attempts, long settled, long unresolved,
                         long inputTokens, long outputTokens, long costNanoUsd) {}
    private record Policy(long revision, Mode mode, UUID changeId, String actor) {}
    private final JdbcTemplate db;
    private final TransactionTemplate changes;
    private final Clock clock;
    private final String release;
    private final String tenant;

    RuntimeSpendingPolicy(DataSource dataSource, Clock clock, String release, String tenant) {
        this.db = new JdbcTemplate(dataSource);
        this.changes = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        changes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
        this.release = release;
        this.tenant = tenant;
    }

    private Policy current(StoreReceipt store) {
        return db.query("""
            SELECT * FROM provider_budget_policy WHERE approval_id=? ORDER BY revision DESC LIMIT 1
            """, (row, i) -> {
                if (!store.storeUuid().toString().equals(row.getString("store_uuid"))
                    || !store.runtimeFingerprint().equals(row.getString("runtime_fingerprint"))
                    || !tenant.equals(row.getString("tenant_id"))) throw denied();
                return new Policy(row.getLong("revision"), Mode.valueOf(row.getString("mode")),
                    UUID.fromString(row.getString("change_id")), row.getString("changed_by"));
            }, store.approvalId()).stream().findFirst().orElse(new Policy(0, Mode.ENFORCED, null, null));
    }

    boolean tracking(StoreReceipt store) { return current(store).mode == Mode.TRACK_ONLY; }

    Status status(StoreReceipt store) {
        var policy = current(store);
        var totals = db.queryForObject("""
            SELECT (SELECT COUNT(*) FROM provider_budget_policy_ingress WHERE approval_id=?),
                COUNT(*), COUNT(CASE WHEN attempt_state='SETTLED' THEN 1 END),
                SUM(actual_input_tokens), SUM(actual_output_tokens), SUM(actual_cost_nano_usd)
            FROM provider_budget_attempt WHERE approval_id=? AND policy_ingress_id IS NOT NULL
            """, (rs, i) -> new Totals(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(2)-rs.getLong(3),
                rs.getLong(4), rs.getLong(5), rs.getLong(6)), store.approvalId(), store.approvalId());
        return new Status(release, store.storeUuid(), store.approvalId(), store.runtimeFingerprint(),
            policy.revision, policy.mode, policy.changeId, totals);
    }

    Status change(StoreReceipt store, Change command, String actor) {
        if (command == null || command.changeId == null || command.mode == null
            || command.expectedRevision == null || command.expectedRevision < 0
            || command.mode == Mode.TRACK_ONLY && !command.confirmBillableUsage)
            throw new BudgetException(BudgetException.Code.INVALID_REQUEST);
        if (!release.equals(command.releaseId) || !store.storeUuid().equals(command.storeUuid)
            || !store.approvalId().equals(command.approvalId) || !store.runtimeFingerprint().equals(command.runtimeFingerprint)
            || actor == null || actor.isBlank() || actor.length() > 256) throw denied();
        try {
            return changes.execute(tx -> {
                // The ledger holds this same lock through the final pre-dispatch policy check.
                boolean stopped = Boolean.TRUE.equals(db.queryForObject(
                    "SELECT stopped FROM provider_budget_approval WHERE approval_id=? FOR UPDATE", Boolean.class, store.approvalId()));
                if (stopped && command.mode == Mode.TRACK_ONLY) throw new BudgetException(BudgetException.Code.STOPPED);
                var last = current(store);
                if (command.changeId.equals(last.changeId) && command.expectedRevision == last.revision - 1
                    && last.mode == command.mode && actor.equals(last.actor)) return status(store);
                if (command.expectedRevision != last.revision || command.mode == last.mode) throw denied();
                db.update("""
                    INSERT INTO provider_budget_policy (approval_id,revision,mode,store_uuid,runtime_fingerprint,
                        tenant_id,changed_on_release,changed_by,changed_second,change_id) VALUES (?,?,?,?,?,?,?,?,?,?)
                    """, store.approvalId(), last.revision + 1, command.mode.name(), store.storeUuid().toString(),
                    store.runtimeFingerprint(), tenant, release, actor, clock.instant().getEpochSecond(), command.changeId.toString());
                return status(store);
            });
        } catch (DuplicateKeyException conflict) { throw denied(); }
    }

    ChatReceipt admit(StoreReceipt store, RuntimeAuthContext auth, String scope) {
        var policy = current(store);
        if (policy.mode == Mode.ENFORCED) return null;
        return admit(store, auth, scope, policy);
    }

    private ChatReceipt admit(StoreReceipt store, RuntimeAuthContext auth, String scope, Policy policy) {
        var ingress = UUID.randomUUID();
        long now = clock.instant().getEpochSecond();
        long until = auth.getExpiresAt().getEpochSecond();
        if (until <= now) throw denied();
        try {
            db.update("""
                INSERT INTO provider_budget_policy_ingress (approval_id,revision,ingress_id,release_id,required_scope,
                    principal_sha256,assignment_sha256,starts_second,authority_until) VALUES (?,?,?,?,?,?,?,?,?)
                """, store.approvalId(), policy.revision, ingress.toString(), release, scope,
                principal(auth, scope), assignment(auth), now, until);
        } catch (DuplicateKeyException replay) { throw denied(); }
        return new ChatReceipt(ingress, 1L, true, new TrackedTurn(ingress, release));
    }

    void require(StoreReceipt store, TrackedTurn receipt, RuntimeAuthContext auth, String requiredScope) {
        var policy = current(store);
        if (matchedUntil(store, receipt, auth, requiredScope, policy) <= clock.instant().getEpochSecond()) throw denied();
    }

    ChatReceipt authoringSegment(StoreReceipt store, ChatReceipt root, RuntimeAuthContext auth) {
        var policy = current(store);
        long until = matchedUntil(store, root.trackedTurn(), auth, "configuration:author", policy);
        // The host has revalidated the durable goal and obtained a fresh signed assertion.
        // Never extend an old transport receipt or move the goal to a different policy revision.
        long freshUntil = auth.getExpiresAt().getEpochSecond();
        if (freshUntil <= clock.instant().getEpochSecond()) throw denied();
        if (freshUntil == until) return root;
        if (assignment(auth) != null) throw denied(); // Assigned actions are single use, not renewable goals.
        return admit(store, auth, "configuration:author", policy);
    }

    private long matchedUntil(StoreReceipt store, TrackedTurn receipt, RuntimeAuthContext auth, String requiredScope, Policy policy) {
        if (policy.mode != Mode.TRACK_ONLY || !release.equals(receipt.releaseId())) throw denied();
        var matched = db.query("""
            SELECT required_scope,principal_sha256,assignment_sha256,authority_until FROM provider_budget_policy_ingress
            WHERE approval_id=? AND revision=? AND ingress_id=? AND release_id=?
            """, (row, i) -> {
                if (auth != null && (!tenant.equals(auth.getTenantId()) || !row.getString(1).equals(requiredScope)
                    || !row.getString(2).equals(principal(auth, requiredScope))
                    || !Objects.equals(row.getString(3), assignment(auth)))) throw denied();
                return row.getLong(4);
            }, store.approvalId(), policy.revision, receipt.ingressId().toString(), release);
        if (matched.size() != 1) throw denied();
        return matched.get(0);
    }

    private static String principal(RuntimeAuthContext auth, String scope) {
        // Direct workers restore the application identity, not the submitting browser session.
        var session = "worker:start".equals(scope) ? "" : Objects.toString(auth.getSessionId(), "");
        return digest(auth.getSubjectType() + ":" + auth.getSubjectId().length() + ":" + auth.getSubjectId() + session);
    }

    private static String assignment(RuntimeAuthContext auth) {
        String[] scopes = auth.getGrantedScopes().stream().filter(s -> s.startsWith("assignment:")).sorted().toArray(String[]::new);
        for (var scope : scopes) if (!scope.matches("assignment:[a-f0-9]{64}")) throw denied();
        return scopes.length == 0 ? null : digest(String.join(",", scopes));
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static BudgetException denied() { return new BudgetException(BudgetException.Code.SCOPE_MISMATCH); }
}
