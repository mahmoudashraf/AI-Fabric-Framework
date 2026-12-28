package com.ai.fabric.budget;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.Optional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static com.ai.fabric.budget.BudgetException.Code.*;
import static com.ai.fabric.budget.ProviderBudgetLedger.*;

/**
 * No DDL, network calls, background refunds, or framework dependencies.
 * Use a non-transaction-enlisted DataSource: every call owns a fresh committed JDBC transaction.
 */
public final class JdbcProviderBudgetLedger implements ProviderBudgetLedger {
    private final DataSource dataSource;
    private final Clock clock;

    public JdbcProviderBudgetLedger(DataSource dataSource) { this(dataSource, Clock.systemUTC()); }

    public JdbcProviderBudgetLedger(DataSource dataSource, Clock clock) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override public Snapshot approve(Approval approval) {
        if (approval == null) throw new BudgetException(INVALID_REQUEST);
        try {
            return transaction(connection -> {
                Snapshot existing = find(connection, approval.id(), true);
                if (existing != null) return sameApproval(existing, approval);
                if (!clock.instant().isBefore(approval.expiresAt())) throw new BudgetException(EXPIRED);
                try (var statement = connection.prepareStatement("""
                    INSERT INTO provider_budget_approval
                    (approval_id, customer_id, deployment_id, target_profile_id, environment_name, credential_identity, rate_card_reference,
                     max_chat_attempts, max_total_tokens, max_cost_nano_usd, expires_second, expires_nano,
                     original_chat_attempts, original_total_tokens, original_cost_nano_usd)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                    bind(statement, approval.id(), approval.scope().customerId(), approval.scope().deploymentId(),
                        approval.scope().targetProfileId(), approval.scope().environment(), approval.scope().credentialIdentity(), approval.scope().rateCardReference(),
                        approval.limits().chatAttempts(), approval.limits().totalTokens(), approval.limits().costNanoUsd(),
                        approval.expiresAt().getEpochSecond(), approval.expiresAt().getNano(),
                        approval.limits().chatAttempts(), approval.limits().totalTokens(), approval.limits().costNanoUsd());
                    statement.executeUpdate();
                } catch (SQLException error) {
                    if ("23505".equals(error.getSQLState())) throw new ApprovalRace();
                    throw error;
                }
                return require(connection, approval.id(), approval.scope());
            });
        } catch (ApprovalRace race) {
            return transaction(connection -> {
                Snapshot existing = find(connection, approval.id(), true);
                if (existing == null) throw new BudgetException(STORAGE_UNAVAILABLE);
                return sameApproval(existing, approval);
            });
        }
    }

    @Override public ChatReceipt recordChatIngress(String approvalId, Scope scope, UUID serverAttemptId) {
        return recordIngress(approvalId, scope, serverAttemptId, false);
    }

    @Override public ChatReceipt recordTaskIngress(String approvalId, Scope scope, UUID serverAttemptId) {
        return recordIngress(approvalId, scope, serverAttemptId, true);
    }

    private ChatReceipt recordIngress(String approvalId, Scope scope, UUID serverAttemptId, boolean task) {
        check(approvalId, scope, serverAttemptId);
        return decided(transaction(connection -> {
            Snapshot snapshot = require(connection, approvalId, scope);
            try (var query = connection.prepareStatement("""
                SELECT ordinal, task_only FROM provider_budget_chat_ingress WHERE approval_id = ? AND server_attempt_id = ?
                """)) {
                bind(query, approvalId, serverAttemptId.toString());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) {
                        if (task != rows.getBoolean(2)) throw new BudgetException(ATTEMPT_CONFLICT);
                        return Decision.value(new ChatReceipt(serverAttemptId, rows.getLong(1), false));
                    }
                }
            }
            active(connection, snapshot);
            if (remaining(connection, snapshot, task).chatAttempts() == 0)
                return capacityDenied("CHAT_LIMIT");
            long ordinal = checkedAdd(snapshot.chatAttempts(), 1);
            execute(connection, "INSERT INTO provider_budget_chat_ingress (approval_id, server_attempt_id, ordinal, task_only) VALUES (?, ?, ?, ?)",
                approvalId, serverAttemptId.toString(), ordinal, task);
            if (task) execute(connection, "UPDATE provider_budget_task_pool SET starts = starts + 1 WHERE approval_id = ?", approvalId);
            execute(connection, "UPDATE provider_budget_approval SET chat_attempts = ? WHERE approval_id = ?", ordinal, approvalId);
            return Decision.value(new ChatReceipt(serverAttemptId, ordinal, true));
        }));
    }

    @Override public ReservationReceipt reserveAttempt(String approvalId, Scope scope, UUID attemptId, Usage upperBound) {
        return reserve(approvalId, scope, null, attemptId, upperBound);
    }

    @Override public ReservationReceipt reserveTaskAttempt(String approvalId, Scope scope, UUID taskIngressId, UUID attemptId, Usage upperBound) {
        check(approvalId, scope, taskIngressId);
        return reserve(approvalId, scope, taskIngressId, attemptId, upperBound);
    }

    @Override public ReservationReceipt reserveTrackedAttempt(String approvalId, Scope scope, TrackedTurn trackedTurn,
                                                               UUID attemptId, Usage upperBound) {
        check(approvalId, scope, attemptId);
        if (trackedTurn == null || upperBound == null) throw new BudgetException(INVALID_REQUEST);
        return transaction(connection -> {
            Snapshot snapshot = require(connection, approvalId, scope);
            if (snapshot.stopped()) throw new BudgetException(STOPPED);
            // Policy changes take this same approval lock. Re-enabling tracking never revives an older turn.
            try (var query = connection.prepareStatement("""
                SELECT i.starts_second, i.authority_until, i.revision, p.revision, p.mode
                FROM provider_budget_policy_ingress i JOIN provider_budget_policy p ON p.approval_id=i.approval_id
                WHERE i.approval_id=? AND i.ingress_id=? AND i.release_id=?
                ORDER BY p.revision DESC LIMIT 1
                """)) {
                bind(query, approvalId, trackedTurn.ingressId().toString(), trackedTurn.releaseId());
                try (var row = query.executeQuery()) {
                    if (!row.next()) throw new BudgetException(SCOPE_MISMATCH);
                    if (row.getLong(3) != row.getLong(4) || !"TRACK_ONLY".equals(row.getString(5))) throw new BudgetException(STOPPED);
                    long now = clock.instant().getEpochSecond();
                    if (now < row.getLong(1) || now >= row.getLong(2)) throw new BudgetException(EXPIRED);
                }
            }
            Attempt previous = attempt(connection, approvalId, attemptId, false);
            if (previous != null) {
                if (!upperBound.equals(previous.upperBound()) ||
                    !trackedTurn.ingressId().equals(ingressOf(connection, approvalId, attemptId).trackedTurn()))
                    throw new BudgetException(ATTEMPT_CONFLICT);
                return new ReservationReceipt(previous, false);
            }
            // Record the transport bound, not a debit. The ordinary and task balances never include these rows.
            execute(connection, """
                INSERT INTO provider_budget_attempt
                (approval_id,attempt_id,bound_input_tokens,bound_output_tokens,bound_cost_nano_usd,attempt_state,policy_ingress_id)
                VALUES (?,?,?,?,?,'RESERVED',?)
                """, approvalId, attemptId.toString(), upperBound.inputTokens(), upperBound.outputTokens(),
                upperBound.costNanoUsd(), trackedTurn.ingressId().toString());
            return new ReservationReceipt(attempt(connection, approvalId, attemptId, true), true);
        });
    }

    private ReservationReceipt reserve(String approvalId, Scope scope, UUID ingress, UUID attemptId, Usage upperBound) {
        check(approvalId, scope, attemptId);
        if (upperBound == null) throw new BudgetException(INVALID_REQUEST);
        return decided(transaction(connection -> {
            Snapshot snapshot = require(connection, approvalId, scope);
            Attempt previous = attempt(connection, approvalId, attemptId, false);
            if (previous != null) {
                var previousIngress = ingressOf(connection, approvalId, attemptId);
                if (!previous.upperBound().equals(upperBound) || previousIngress.trackedTurn() != null
                    || !Objects.equals(ingress, previousIngress.task()))
                    throw new BudgetException(ATTEMPT_CONFLICT);
                return Decision.value(new ReservationReceipt(previous, false));
            }
            active(connection, snapshot);
            Usage next;
            try {
                next = new Usage(checkedAdd(snapshot.accountedUsage().inputTokens(), upperBound.inputTokens()),
                    checkedAdd(snapshot.accountedUsage().outputTokens(), upperBound.outputTokens()),
                    checkedAdd(snapshot.accountedUsage().costNanoUsd(), upperBound.costNanoUsd()));
            } catch (BudgetException overflow) {
                if (overflow.code() != ARITHMETIC_OVERFLOW) throw overflow;
                return integrityDenied(connection, approvalId, "ARITHMETIC_OVERFLOW", ARITHMETIC_OVERFLOW);
            }
            if (next.totalTokens() > snapshot.effectiveLimits().totalTokens()) return capacityDenied("TOKEN_LIMIT");
            if (next.costNanoUsd() > snapshot.effectiveLimits().costNanoUsd()) return capacityDenied("COST_LIMIT");
            if (ingress != null) {
                try (var query = connection.prepareStatement(
                    "SELECT task_only FROM provider_budget_chat_ingress WHERE approval_id = ? AND server_attempt_id = ?")) {
                    bind(query, approvalId, ingress.toString());
                    try (var rows = query.executeQuery()) {
                        if (!rows.next() || !rows.getBoolean(1)) throw new BudgetException(INVALID_REQUEST);
                    }
                }
            }
            Limits available = remaining(connection, snapshot, ingress != null);
            if (upperBound.totalTokens() > available.totalTokens()) return capacityDenied("TOKEN_LIMIT");
            if (upperBound.costNanoUsd() > available.costNanoUsd()) return capacityDenied("COST_LIMIT");
            long attempts;
            try { attempts = checkedAdd(snapshot.providerAttempts(), 1); }
            catch (BudgetException overflow) { return integrityDenied(connection, approvalId, "ARITHMETIC_OVERFLOW", ARITHMETIC_OVERFLOW); }
            execute(connection, """
                INSERT INTO provider_budget_attempt
                (approval_id, attempt_id, bound_input_tokens, bound_output_tokens, bound_cost_nano_usd, attempt_state, task_ingress_id)
                VALUES (?, ?, ?, ?, ?, 'RESERVED', ?)
                """, approvalId, attemptId.toString(), upperBound.inputTokens(), upperBound.outputTokens(), upperBound.costNanoUsd(),
                ingress == null ? null : ingress.toString());
            if (ingress != null) adjustTaskUsage(connection, approvalId, upperBound.totalTokens(), upperBound.costNanoUsd());
            execute(connection, """
                UPDATE provider_budget_approval SET provider_attempts = ?, accounted_input_tokens = ?,
                    accounted_output_tokens = ?, accounted_cost_nano_usd = ? WHERE approval_id = ?
                """, attempts, next.inputTokens(), next.outputTokens(), next.costNanoUsd(), approvalId);
            return Decision.value(new ReservationReceipt(attempt(connection, approvalId, attemptId, true), true));
        }));
    }

    @Override public Attempt settle(String approvalId, Scope scope, UUID attemptId, Usage settledUsage, String evidenceReference) {
        check(approvalId, scope, attemptId);
        if (settledUsage == null) throw new BudgetException(INVALID_REQUEST);
        text(evidenceReference, 512);
        return decided(transaction(connection -> {
            Snapshot snapshot = require(connection, approvalId, scope);
            Attempt previous = attempt(connection, approvalId, attemptId, true);
            if (previous.state() == AttemptState.SETTLED) {
                if (!settledUsage.equals(previous.settledUsage()) || !evidenceReference.equals(previous.evidenceReference()))
                    throw new BudgetException(SETTLEMENT_CONFLICT);
                return Decision.value(previous);
            }
            if (settledUsage.inputTokens() > previous.upperBound().inputTokens()
                || settledUsage.outputTokens() > previous.upperBound().outputTokens()
                || settledUsage.costNanoUsd() > previous.upperBound().costNanoUsd()) {
                execute(connection, """
                    UPDATE provider_budget_attempt SET attempt_state = 'AMBIGUOUS', ambiguity_reason = 'SETTLEMENT_BOUND_EXCEEDED'
                    WHERE approval_id = ? AND attempt_id = ?
                    """, approvalId, attemptId.toString());
                return integrityDenied(connection, approvalId, "SETTLEMENT_BOUND_EXCEEDED", SETTLEMENT_CONFLICT);
            }
            var ingress = ingressOf(connection, approvalId, attemptId);
            if (ingress.trackedTurn() == null) {
                Usage next = new Usage(replace(snapshot.accountedUsage().inputTokens(), previous.upperBound().inputTokens(), settledUsage.inputTokens()),
                    replace(snapshot.accountedUsage().outputTokens(), previous.upperBound().outputTokens(), settledUsage.outputTokens()),
                    replace(snapshot.accountedUsage().costNanoUsd(), previous.upperBound().costNanoUsd(), settledUsage.costNanoUsd()));
                if (ingress.task() != null)
                    adjustTaskUsage(connection, approvalId, settledUsage.totalTokens() - previous.upperBound().totalTokens(),
                        settledUsage.costNanoUsd() - previous.upperBound().costNanoUsd());
                execute(connection, """
                    UPDATE provider_budget_approval SET accounted_input_tokens = ?, accounted_output_tokens = ?,
                        accounted_cost_nano_usd = ? WHERE approval_id = ?
                    """, next.inputTokens(), next.outputTokens(), next.costNanoUsd(), approvalId);
            }
            execute(connection, """
                UPDATE provider_budget_attempt SET attempt_state = 'SETTLED', actual_input_tokens = ?, actual_output_tokens = ?,
                    actual_cost_nano_usd = ?, evidence_reference = ? WHERE approval_id = ? AND attempt_id = ?
                """, settledUsage.inputTokens(), settledUsage.outputTokens(), settledUsage.costNanoUsd(), evidenceReference, approvalId, attemptId.toString());
            return Decision.value(attempt(connection, approvalId, attemptId, true));
        }));
    }

    @Override public Attempt markAmbiguous(String approvalId, Scope scope, UUID attemptId, String reason) {
        check(approvalId, scope, attemptId);
        text(reason, 512);
        return transaction(connection -> {
            require(connection, approvalId, scope);
            Attempt previous = attempt(connection, approvalId, attemptId, true);
            if (previous.state() == AttemptState.SETTLED) throw new BudgetException(ATTEMPT_CONFLICT);
            if (previous.state() == AttemptState.AMBIGUOUS) {
                if (!reason.equals(previous.ambiguityReason())) throw new BudgetException(ATTEMPT_CONFLICT);
                return previous;
            }
            execute(connection, """
                UPDATE provider_budget_attempt SET attempt_state = 'AMBIGUOUS', ambiguity_reason = ?
                WHERE approval_id = ? AND attempt_id = ?
                """, reason, approvalId, attemptId.toString());
            return attempt(connection, approvalId, attemptId, true);
        });
    }

    @Override public Snapshot stop(String approvalId, Scope scope, String reason) {
        check(approvalId, scope, new UUID(0, 0));
        text(reason, 512);
        return transaction(connection -> {
            Snapshot snapshot = require(connection, approvalId, scope);
            if (snapshot.stopped()) {
                if (!reason.equals(snapshot.stopReason())) throw new BudgetException(ATTEMPT_CONFLICT);
                return snapshot;
            }
            stopRow(connection, approvalId, reason);
            return require(connection, approvalId, scope);
        });
    }

    @Override public Snapshot read(String approvalId, Scope scope) {
        check(approvalId, scope, new UUID(0, 0));
        return transaction(connection -> require(connection, approvalId, scope));
    }

    @Override public Instant effectiveExpiresAt(String approvalId, Scope scope) {
        check(approvalId, scope, new UUID(0, 0));
        return transaction(connection -> effectiveExpiry(connection, require(connection, approvalId, scope)));
    }

    @Override public TopUpReceipt topUp(Approval original, TopUpCommand command) {
        if (original == null || command == null || !original.id().equals(command.approvalId())) throw new BudgetException(INVALID_REQUEST);
        return transaction(connection -> {
            Snapshot snapshot = require(connection, original.id(), original.scope());
            sameApproval(snapshot, original);
            TopUpReceipt previous = topUp(connection, command.topUpId(), snapshot);
            if (previous != null) {
                if (previous.schemaVersion() != command.schemaVersion()
                    || !previous.storeUuid().equals(command.storeUuid()) || !previous.runtimeFingerprint().equals(command.runtimeFingerprint())
                    || !previous.previousEffectiveLimits().equals(command.expectedEffectiveLimits())
                    || !previous.additionalLimits().equals(command.additionalLimits()) || !previous.authorizedBy().equals(command.authorizedBy())
                    || !previous.approvalEvidenceRef().equals(command.approvalEvidenceRef()) || !previous.payerRef().equals(command.payerRef())
                    || !previous.reasonSha256().equals(reasonDigest(command.reason()))) throw new BudgetException(TOP_UP_CONFLICT);
                return previous;
            }
            active(connection, snapshot);
            if (!snapshot.effectiveLimits().equals(command.expectedEffectiveLimits())) throw new BudgetException(TOP_UP_LIMITS_CHANGED);
            Limits next = addLimits(snapshot.effectiveLimits(), command.additionalLimits());
            var pool = taskPool(connection, original.id());
            Instant now = clock.instant();
            try {
                execute(connection, """
                    INSERT INTO provider_budget_top_up
                    (top_up_id,approval_id,store_uuid,runtime_fingerprint,previous_chat,previous_tokens,previous_cost,
                     additional_chat,additional_tokens,additional_cost,authorized_by,approval_evidence_ref,payer_ref,
                     reason_sha256,authorized_second,authorized_nano,task_only) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, command.topUpId(), original.id(), command.storeUuid().toString(), command.runtimeFingerprint(),
                    snapshot.effectiveLimits().chatAttempts(), snapshot.effectiveLimits().totalTokens(), snapshot.effectiveLimits().costNanoUsd(),
                    command.additionalLimits().chatAttempts(), command.additionalLimits().totalTokens(), command.additionalLimits().costNanoUsd(),
                    command.authorizedBy(), command.approvalEvidenceRef(), command.payerRef(), reasonDigest(command.reason()),
                    now.getEpochSecond(), now.getNano(), command.schemaVersion() == TASK_ONLY_TOP_UP);
            } catch (SQLException collision) {
                if ("23505".equals(collision.getSQLState())) throw new BudgetException(TOP_UP_CONFLICT);
                throw collision;
            }
            if (command.schemaVersion() == TASK_ONLY_TOP_UP) {
                var limits = pool == null ? command.additionalLimits() : addLimits(pool.limits(), command.additionalLimits());
                execute(connection, pool == null
                    ? "INSERT INTO provider_budget_task_pool (max_starts,max_tokens,max_cost,approval_id) VALUES (?,?,?,?)"
                    : "UPDATE provider_budget_task_pool SET max_starts=?,max_tokens=?,max_cost=? WHERE approval_id=?",
                    limits.chatAttempts(), limits.totalTokens(), limits.costNanoUsd(), original.id());
            }
            execute(connection, "UPDATE provider_budget_approval SET max_chat_attempts=?,max_total_tokens=?,max_cost_nano_usd=? WHERE approval_id=?",
                next.chatAttempts(), next.totalTokens(), next.costNanoUsd(), original.id());
            return topUp(connection, command.topUpId(), snapshot);
        });
    }

    @Override public Optional<TopUpReceipt> readTopUp(String approvalId, Scope scope, String topUpId) {
        check(approvalId, scope, new UUID(0, 0)); text(topUpId, 128);
        return transaction(connection -> Optional.ofNullable(topUp(connection, topUpId, require(connection, approvalId, scope))));
    }

    private static TopUpReceipt topUp(Connection connection, String id, Snapshot snapshot) throws SQLException {
        try (var query = connection.prepareStatement("SELECT * FROM provider_budget_top_up WHERE top_up_id=?")) {
            bind(query, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                if (!snapshot.approval().id().equals(rows.getString("approval_id"))) throw new BudgetException(TOP_UP_CONFLICT);
                Limits before = new Limits(rows.getLong("previous_chat"), rows.getLong("previous_tokens"), rows.getLong("previous_cost"));
                Limits addition = new Limits(rows.getLong("additional_chat"), rows.getLong("additional_tokens"), rows.getLong("additional_cost"));
                return new TopUpReceipt(rows.getBoolean("task_only") ? TASK_ONLY_TOP_UP : 1, id, snapshot.approval().id(), snapshot.approval().scope(),
                    UUID.fromString(rows.getString("store_uuid")), rows.getString("runtime_fingerprint"), before, addition, addLimits(before, addition),
                    rows.getString("authorized_by"), rows.getString("approval_evidence_ref"), rows.getString("payer_ref"), rows.getString("reason_sha256"),
                    Instant.ofEpochSecond(rows.getLong("authorized_second"), rows.getInt("authorized_nano")));
            }
        }
    }

    @Override public Optional<ValidityExtensionReceipt> readValidityExtension(String approvalId, Scope scope, String extensionId) {
        check(approvalId, scope, new UUID(0, 0)); text(extensionId, 128);
        return transaction(connection -> {
            Snapshot snapshot = require(connection, approvalId, scope);
            try (var query = connection.prepareStatement("SELECT extension_id FROM provider_budget_validity_extension WHERE extension_id=? AND approval_id=?")) {
                bind(query, extensionId, approvalId);
                try (var rows = query.executeQuery()) { if (!rows.next()) return Optional.empty(); }
            }
            return Optional.ofNullable(extension(connection, extensionId, snapshot));
        });
    }

    @Override public ValidityExtensionReceipt extendValidity(Approval original, ValidityExtensionCommand command) {
        if (original == null || command == null || !original.id().equals(command.approvalId())) throw new BudgetException(INVALID_REQUEST);
        return transaction(connection -> {
            Snapshot snapshot = require(connection, original.id(), original.scope());
            sameApproval(snapshot, original);
            String reason = reasonDigest(command.reason());
            var previous = extension(connection, command.extensionId(), snapshot);
            if (previous != null) {
                if (!previous.storeUuid().equals(command.storeUuid()) || !previous.runtimeFingerprint().equals(command.runtimeFingerprint())
                    || !previous.previousEffectiveExpiresAt().equals(command.expectedEffectiveExpiresAt())
                    || !previous.expiresAt().equals(command.expiresAt()) || !previous.reasonSha256().equals(reason))
                    throw new BudgetException(VALIDITY_EXTENSION_CONFLICT);
                // A historical receipt is not another extension or a new authorization to spend.
                return previous;
            }
            if (snapshot.stopped()) throw new BudgetException(STOPPED);
            Instant effective = effectiveExpiry(connection, snapshot);
            if (!effective.equals(command.expectedEffectiveExpiresAt())) throw new BudgetException(VALIDITY_EXTENSION_EXPIRY_CHANGED);
            Instant now = clock.instant();
            if (!command.expiresAt().isAfter(effective) || !command.expiresAt().isAfter(now)
                || command.expiresAt().isAfter(now.plusSeconds(86_400))) throw new BudgetException(INVALID_REQUEST);
            try (var query = connection.prepareStatement("SELECT store_uuid,runtime_fingerprint FROM provider_budget_validity_extension WHERE approval_id=?")) {
                bind(query, original.id());
                try (var rows = query.executeQuery()) {
                    while (rows.next()) if (!command.storeUuid().toString().equals(rows.getString(1))
                        || !command.runtimeFingerprint().equals(rows.getString(2))) throw new BudgetException(VALIDITY_EXTENSION_CONFLICT);
                }
            }
            try {
                execute(connection, """
                    INSERT INTO provider_budget_validity_extension
                    (extension_id,approval_id,store_uuid,runtime_fingerprint,previous_second,previous_nano,
                     expires_second,expires_nano,reason_sha256,authorized_second,authorized_nano)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """, command.extensionId(), original.id(), command.storeUuid().toString(), command.runtimeFingerprint(),
                    effective.getEpochSecond(), effective.getNano(), command.expiresAt().getEpochSecond(), command.expiresAt().getNano(),
                    reason, now.getEpochSecond(), now.getNano());
            } catch (SQLException collision) {
                if ("23505".equals(collision.getSQLState())) throw new BudgetException(VALIDITY_EXTENSION_CONFLICT);
                throw collision;
            }
            return extension(connection, command.extensionId(), snapshot);
        });
    }

    private static Instant effectiveExpiry(Connection connection, Snapshot snapshot) throws SQLException {
        try (var query = connection.prepareStatement("""
            SELECT expires_second,expires_nano FROM provider_budget_validity_extension WHERE approval_id=?
             ORDER BY expires_second DESC,expires_nano DESC LIMIT 1
            """)) {
            bind(query, snapshot.approval().id());
            try (var rows = query.executeQuery()) {
                return rows.next() ? Instant.ofEpochSecond(rows.getLong(1), rows.getInt(2)) : snapshot.approval().expiresAt();
            }
        }
    }

    private static ValidityExtensionReceipt extension(Connection connection, String id, Snapshot snapshot) throws SQLException {
        try (var query = connection.prepareStatement("SELECT * FROM provider_budget_validity_extension WHERE extension_id=?")) {
            bind(query, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                if (!snapshot.approval().id().equals(rows.getString("approval_id"))) throw new BudgetException(VALIDITY_EXTENSION_CONFLICT);
                return new ValidityExtensionReceipt(1, id, snapshot.approval().id(), snapshot.approval().scope(),
                    UUID.fromString(rows.getString("store_uuid")), rows.getString("runtime_fingerprint"),
                    Instant.ofEpochSecond(rows.getLong("previous_second"), rows.getInt("previous_nano")),
                    Instant.ofEpochSecond(rows.getLong("expires_second"), rows.getInt("expires_nano")), rows.getString("reason_sha256"),
                    Instant.ofEpochSecond(rows.getLong("authorized_second"), rows.getInt("authorized_nano")));
            }
        }
    }

    @Override public Limits generalLimits(String approvalId, Scope scope) {
        check(approvalId, scope, new UUID(0, 0));
        return transaction(connection -> {
            var snapshot = require(connection, approvalId, scope);
            active(connection, snapshot);
            var pool = taskPool(connection, approvalId);
            return pool == null ? snapshot.effectiveLimits() : subtract(snapshot.effectiveLimits(), pool.limits());
        });
    }

    @Override public Optional<TaskPool> readTaskPool(String approvalId, Scope scope) {
        check(approvalId, scope, new UUID(0, 0));
        return transaction(connection -> {
            require(connection, approvalId, scope);
            return Optional.ofNullable(taskPool(connection, approvalId));
        });
    }

    // The approval row is locked first for every operation. An unsettled hold belongs to both
    // the aggregate and its original pool; only settlement of that exact attempt releases it.
    private static Limits remaining(Connection connection, Snapshot snapshot, boolean task) throws SQLException {
        var usage = snapshot.accountedUsage();
        var total = subtract(snapshot.effectiveLimits(), new Limits(snapshot.chatAttempts(), usage.totalTokens(), usage.costNanoUsd()));
        var pool = taskPool(connection, snapshot.approval().id());
        if (pool == null) return task ? new Limits(0, 0, 0) : total;
        var taskBalance = subtract(pool.limits(), pool.accounted());
        var originalBalance = subtract(total, taskBalance);
        return task ? taskBalance : originalBalance;
    }

    private static Limits subtract(Limits limit, Limits used) {
        if (used.chatAttempts() > limit.chatAttempts() || used.totalTokens() > limit.totalTokens()
            || used.costNanoUsd() > limit.costNanoUsd()) throw new BudgetException(STORAGE_UNAVAILABLE);
        return new Limits(limit.chatAttempts() - used.chatAttempts(), limit.totalTokens() - used.totalTokens(),
            limit.costNanoUsd() - used.costNanoUsd());
    }

    private static TaskPool taskPool(Connection connection, String id) throws SQLException {
        // A missing or partially restored task row must never become spendable general capacity.
        try (var query = connection.prepareStatement("""
            SELECT p.*, approved.*
              FROM (SELECT SUM(additional_chat) AS granted_starts, SUM(additional_tokens) AS granted_tokens,
                           SUM(additional_cost) AS granted_cost
                      FROM provider_budget_top_up WHERE approval_id = ? AND task_only = TRUE) approved
              LEFT JOIN provider_budget_task_pool p ON p.approval_id = ?
            """)) {
            bind(query, id, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || rows.getLong("max_starts") != rows.getLong("granted_starts")
                    || rows.getLong("max_tokens") != rows.getLong("granted_tokens")
                    || rows.getLong("max_cost") != rows.getLong("granted_cost")) throw new BudgetException(STORAGE_UNAVAILABLE);
                if (rows.getString("approval_id") == null) return null;
                return new TaskPool(new Limits(rows.getLong("max_starts"), rows.getLong("max_tokens"), rows.getLong("max_cost")),
                    new Limits(rows.getLong("starts"), rows.getLong("accounted_tokens"), rows.getLong("accounted_cost")));
            }
        }
    }

    private record Ingress(UUID task, UUID trackedTurn) {}

    private static Ingress ingressOf(Connection connection, String id, UUID attempt) throws SQLException {
        try (var query = connection.prepareStatement("SELECT task_ingress_id, COALESCE(policy_ingress_id, exercise_ingress_id) FROM provider_budget_attempt WHERE approval_id = ? AND attempt_id = ?")) {
            bind(query, id, attempt.toString());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new BudgetException(STORAGE_UNAVAILABLE);
                return new Ingress(rows.getString(1) == null ? null : UUID.fromString(rows.getString(1)),
                    rows.getString(2) == null ? null : UUID.fromString(rows.getString(2)));
            }
        }
    }

    private static void adjustTaskUsage(Connection connection, String id, long tokens, long cost) throws SQLException {
        execute(connection, """
            UPDATE provider_budget_task_pool SET accounted_tokens = accounted_tokens + ?, accounted_cost = accounted_cost + ?
            WHERE approval_id = ?
            """, tokens, cost, id);
    }

    private static String reasonDigest(String reason) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(reason.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private void active(Connection connection, Snapshot snapshot) throws SQLException {
        if (snapshot.stopped()) throw new BudgetException(STOPPED);
        if (!clock.instant().isBefore(effectiveExpiry(connection, snapshot))) throw new BudgetException(EXPIRED);
    }

    private static Snapshot sameApproval(Snapshot existing, Approval approval) {
        if (!existing.approval().equals(approval)) throw new BudgetException(APPROVAL_CONFLICT);
        return existing;
    }

    private static Snapshot require(Connection connection, String id, Scope scope) throws SQLException {
        Snapshot snapshot = find(connection, id, true);
        if (snapshot == null) throw new BudgetException(NOT_FOUND);
        if (!snapshot.approval().scope().equals(scope)) throw new BudgetException(SCOPE_MISMATCH);
        return snapshot;
    }

    private static Snapshot find(Connection connection, String id, boolean lock) throws SQLException {
        try (var query = connection.prepareStatement("SELECT * FROM provider_budget_approval WHERE approval_id = ?" + (lock ? " FOR UPDATE" : ""))) {
            bind(query, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                Scope scope = new Scope(rows.getString("customer_id"), rows.getString("deployment_id"), rows.getString("target_profile_id"), rows.getString("environment_name"),
                    rows.getString("credential_identity"), rows.getString("rate_card_reference"));
                Approval approval = new Approval(id, scope,
                    new Limits(rows.getLong("original_chat_attempts"), rows.getLong("original_total_tokens"), rows.getLong("original_cost_nano_usd")),
                    Instant.ofEpochSecond(rows.getLong("expires_second"), rows.getInt("expires_nano")));
                return new Snapshot(approval, rows.getLong("chat_attempts"), rows.getLong("provider_attempts"),
                    new Usage(rows.getLong("accounted_input_tokens"), rows.getLong("accounted_output_tokens"), rows.getLong("accounted_cost_nano_usd")),
                    rows.getBoolean("stopped"), rows.getString("stop_reason"),
                    new Limits(rows.getLong("max_chat_attempts"), rows.getLong("max_total_tokens"), rows.getLong("max_cost_nano_usd")));
            }
        }
    }

    private static Attempt attempt(Connection connection, String approvalId, UUID id, boolean required) throws SQLException {
        try (var query = connection.prepareStatement("SELECT * FROM provider_budget_attempt WHERE approval_id = ? AND attempt_id = ?")) {
            bind(query, approvalId, id.toString());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) {
                    if (required) throw new BudgetException(NOT_FOUND);
                    return null;
                }
                AttemptState state = AttemptState.valueOf(rows.getString("attempt_state"));
                return new Attempt(id, new Usage(rows.getLong("bound_input_tokens"), rows.getLong("bound_output_tokens"), rows.getLong("bound_cost_nano_usd")),
                    state, state == AttemptState.SETTLED ? new Usage(rows.getLong("actual_input_tokens"), rows.getLong("actual_output_tokens"),
                    rows.getLong("actual_cost_nano_usd")) : null, rows.getString("evidence_reference"), rows.getString("ambiguity_reason"));
            }
        }
    }

    private static void check(String id, Scope scope, UUID attemptId) {
        text(id, 128);
        if (scope == null || attemptId == null) throw new BudgetException(INVALID_REQUEST);
    }

    private static long replace(long total, long bound, long settled) {
        try {
            long value = Math.addExact(Math.subtractExact(total, bound), settled);
            if (value < 0) throw new BudgetException(STORAGE_UNAVAILABLE);
            return value;
        } catch (ArithmeticException error) { throw new BudgetException(ARITHMETIC_OVERFLOW); }
    }

    private static <T> Decision<T> capacityDenied(String reason) {
        return new Decision<>(null, new BudgetException(LIMIT_EXCEEDED, reason));
    }

    private static <T> Decision<T> integrityDenied(Connection connection, String approvalId, String reason, BudgetException.Code code) throws SQLException {
        stopRow(connection, approvalId, reason);
        return new Decision<>(null, new BudgetException(code, reason));
    }

    private static void stopRow(Connection connection, String approvalId, String reason) throws SQLException {
        execute(connection, """
            UPDATE provider_budget_approval SET stop_reason = CASE WHEN stopped THEN stop_reason ELSE ? END, stopped = TRUE
            WHERE approval_id = ?
            """, reason, approvalId);
    }

    private static <T> T decided(Decision<T> decision) {
        if (decision.failure() != null) throw decision.failure();
        return decision.value();
    }

    private static void execute(Connection connection, String sql, Object... values) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            bind(statement, values);
            if (statement.executeUpdate() != 1) throw new BudgetException(STORAGE_UNAVAILABLE);
        }
    }

    private static void bind(PreparedStatement statement, Object... values) throws SQLException {
        for (int index = 0; index < values.length; index++) statement.setObject(index + 1, values[index]);
    }

    private <T> T transaction(SqlWork<T> work) {
        try (Connection connection = dataSource.getConnection()) {
            // Reject a transaction-aware/enlisted connection rather than accidentally joining caller work.
            if (!connection.getAutoCommit()) throw new BudgetException(STORAGE_UNAVAILABLE);
            connection.setAutoCommit(false);
            boolean ended = false;
            try {
                T result = work.execute(connection);
                connection.commit();
                ended = true;
                return result;
            } catch (SQLException | RuntimeException error) {
                try { connection.rollback(); ended = true; }
                catch (SQLException ignored) { /* Never toggle autocommit after an uncertain rollback. */ }
                throw error;
            } finally {
                if (ended) connection.setAutoCommit(true);
            }
        } catch (SQLException error) {
            throw new BudgetException(STORAGE_UNAVAILABLE);
        }
    }

    @FunctionalInterface private interface SqlWork<T> { T execute(Connection connection) throws SQLException; }
    private record Decision<T>(T value, BudgetException failure) {
        static <T> Decision<T> value(T value) { return new Decision<>(value, null); }
    }
    private static final class ApprovalRace extends RuntimeException { }
}
