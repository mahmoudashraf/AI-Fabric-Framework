package com.ai.fabric.runtime.budget;

import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.ProviderBudgetLedger.ChatReceipt;
import com.ai.fabric.budget.ProviderBudgetLedger.Exercise;
import com.ai.fabric.runtime.auth.RuntimeAuthCallerType;
import com.ai.fabric.runtime.auth.RuntimeAuthContext;
import com.ai.fabric.runtime.auth.RuntimeAuthMode;
import com.ai.fabric.runtime.auth.RuntimeAuthSubjectType;
import com.ai.fabric.runtime.budget.RuntimeBudgetBindingService.StoreReceipt;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Only an operator may provision the window. The chat API cannot choose this mode. */
final class RuntimeBudgetExercise {
    private static final String MATCH = """
        FROM provider_budget_exercise WHERE approval_id=? AND store_uuid=? AND runtime_fingerprint=?
          AND tenant_id=? AND release_id=? AND mode='TRACK_ONLY' AND revoked_second IS NULL
          AND starts_second<=? AND expires_second>?
        """;
    private final JdbcTemplate db;
    private final Clock clock;
    private final String release;
    private final String tenant;

    RuntimeBudgetExercise(DataSource dataSource, Clock clock, String release, String tenant) {
        this.db = new JdbcTemplate(dataSource);
        this.clock = clock;
        this.release = release;
        this.tenant = tenant;
    }

    private record Window(String owner, String specialist, long expires, String ingress,
                          String assignment, String session, long authorityUntil) {}

    private Window window(StoreReceipt store) {
        long now = clock.instant().getEpochSecond();
        return db.query("SELECT owner_sha256,specialist_id,expires_second,ingress_id,assignment_sha256,session_sha256,authority_until "
                + MATCH, (row, i) -> new Window(row.getString(1), row.getString(2), row.getLong(3), row.getString(4),
                    row.getString(5), row.getString(6), row.getLong(7)), store.approvalId(), store.storeUuid().toString(),
                store.runtimeFingerprint(), tenant, release, now, now).stream().findFirst().orElse(null);
    }

    boolean available(StoreReceipt store) {
        var window = window(store);
        return window != null && (window.ingress == null || window.authorityUntil > clock.instant().getEpochSecond());
    }

    // A successful claim binds the single grant to the exact backend-signed message, not just its owner.
    ChatReceipt claim(StoreReceipt store, RuntimeAuthContext auth, String specialist, String assignment) {
        var window = window(store);
        if (window == null || !window.owner.equals(digest(auth.ownerId())) || !window.specialist.equals(specialist)) return null;
        requireCaller(auth);
        if (!digest(auth.getSessionId()).equals(window.session) ||
            assignment == null || !assignment.matches("assignment:[a-f0-9]{64}") ||
            !auth.getGrantedScopes().contains(assignment)) throw denied();
        var ingress = UUID.randomUUID();
        long until = Math.min(auth.getExpiresAt().getEpochSecond(), window.expires);
        long now = clock.instant().getEpochSecond();
        if (until <= now || db.update("""
            UPDATE provider_budget_exercise SET ingress_id=?,assignment_sha256=?,authority_until=?
            WHERE approval_id=? AND store_uuid=? AND runtime_fingerprint=? AND tenant_id=? AND release_id=?
              AND mode='TRACK_ONLY' AND revoked_second IS NULL AND starts_second<=? AND expires_second=?
              AND owner_sha256=? AND specialist_id=? AND session_sha256=? AND ingress_id IS NULL
            """, ingress.toString(), assignment.substring("assignment:".length()), until,
            store.approvalId(), store.storeUuid().toString(), store.runtimeFingerprint(), tenant, release,
            now, window.expires, window.owner, specialist, window.session) != 1) throw denied();
        return new ChatReceipt(ingress, 1L, true, new Exercise(ingress, release));
    }

    void require(StoreReceipt store, Exercise exercise, RuntimeAuthContext auth) {
        var window = window(store);
        if (window == null || !release.equals(exercise.releaseId()) || !exercise.ingressId().toString().equals(window.ingress)
            || window.authorityUntil <= clock.instant().getEpochSecond()) throw denied();
        // At segment restore the verified principal is available. Async exchanges carry only the immutable receipt.
        if (auth != null) {
            requireCaller(auth);
            if (!window.owner.equals(digest(auth.ownerId())) || !window.session.equals(digest(auth.getSessionId()))
                || !auth.getGrantedScopes().contains("assignment:" + window.assignment)) throw denied();
        }
    }

    private void requireCaller(RuntimeAuthContext auth) {
        if (auth.getSubjectType() != RuntimeAuthSubjectType.END_USER || auth.getCallerType() != RuntimeAuthCallerType.TRUSTED_BACKEND
            || auth.getAuthMode() != RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED || !tenant.equals(auth.getTenantId())
            || auth.getExpiresAt() == null || !clock.instant().isBefore(auth.getExpiresAt())
            || auth.getSessionId() == null || auth.getSessionId().isBlank() || auth.getGrantedScopes() == null
            || !auth.getGrantedScopes().containsAll(java.util.List.of("chat:query", "chat:messages", "workflow:execute"))
            || auth.getGrantedScopes().contains("configuration:author")
            || auth.getGrantedScopes().stream().filter(s -> s.startsWith("assignment:")).count() != 1) throw denied();
    }

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static BudgetException denied() { return new BudgetException(BudgetException.Code.SCOPE_MISMATCH); }
}
