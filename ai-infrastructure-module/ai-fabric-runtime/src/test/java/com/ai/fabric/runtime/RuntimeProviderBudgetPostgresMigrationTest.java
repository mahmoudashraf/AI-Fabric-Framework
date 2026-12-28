package com.ai.fabric.runtime;

import com.ai.fabric.budget.JdbcProviderBudgetLedger;
import com.ai.fabric.budget.ProviderBudgetLedger.*;
import com.ai.fabric.budget.openai.ReviewedOpenAiRateCard;
import com.ai.fabric.runtime.budget.*;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.*;

/** Real migration and durable restart contract; no model transport is constructed. */
@Testcontainers
class RuntimeProviderBudgetPostgresMigrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void actualMigrationCreatesNoApprovalAndPreservesUnknownReservationsAcrossRestart() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(source).locations("classpath:db/runtime-migration").load();
        flyway.migrate();
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_budget_approval", Long.class)).isZero();
        var clock = Clock.fixed(Instant.parse("2026-10-18T12:00:00Z"), ZoneOffset.UTC);
        var scope = new Scope("customer", "deployment", "target", "staging", "sha256:" + "a".repeat(64),
            ReviewedOpenAiRateCard.REFERENCE);
        var config = new RuntimeBudgetConfiguration(true, scope, "tenant");
        var ledger = new JdbcProviderBudgetLedger(source, clock);
        var service = new RuntimeBudgetBindingService(config, ledger, source, clock);
        assertThat(service.readStore().binding().state()).isEqualTo(RuntimeBudgetBindingService.State.UNINITIALIZED);
        assertThat(service.readiness().ready()).isFalse();
        var approval = new Approval("fixture-approval", scope, new Limits(50, 100_000, 2_000_000_000L),
            clock.instant().plusSeconds(3600));
        var allocation = new RuntimeBudgetAllocation(approval, RuntimeBudgetAllocation.fingerprint(approval));
        var initialized = service.initialize(allocation);
        assertThat(service.readiness().ready()).isFalse();
        service.activate(new RuntimeBudgetBindingService.Activation(initialized.approvalId(), initialized.storeUuid(),
            initialized.runtimeFingerprint()));
        var attempt = UUID.randomUUID();
        ledger.reserveAttempt(approval.id(), scope, attempt, ReviewedOpenAiRateCard.embedding(8192));
        ledger.markAmbiguous(approval.id(), scope, attempt, "fixture-unknown-provider-outcome");

        var before = ledger.read(approval.id(), scope);
        var bindingBefore = service.readStore().binding();
        flyway.migrate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("34");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_budget_exercise", Long.class)).isZero();
        assertThat(ledger.read(approval.id(), scope)).isEqualTo(before);
        assertThat(service.readStore().binding()).isEqualTo(bindingBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_budget_validity_extension", Long.class)).isZero();
        var command = new ValidityExtensionCommand(1, "extension", approval.id(), initialized.storeUuid(),
            initialized.runtimeFingerprint(), approval.expiresAt(), approval.expiresAt().plusSeconds(3600), "approved continuation");
        var extended = service.extendValidity(command);
        assertThat(ledger.read(approval.id(), scope)).isEqualTo(before);
        assertThat(service.readStore().binding()).isEqualTo(bindingBefore);

        var restartedLedger = new JdbcProviderBudgetLedger(source, clock);
        var restarted = new RuntimeBudgetBindingService(config, restartedLedger, source, clock);
        assertThat(restarted.readiness().ready()).isTrue();
        assertThat(restarted.readStore().binding().storeUuid()).isEqualTo(initialized.storeUuid());
        assertThat(restarted.readCurrent().accountedUsage()).isEqualTo(ReviewedOpenAiRateCard.embedding(8192));
        assertThat(restartedLedger.reserveAttempt(approval.id(), scope, attempt, ReviewedOpenAiRateCard.embedding(8192)).newlyReserved())
            .isFalse();
        var changed = new Approval(approval.id(), scope, new Limits(50, 200_000, 2_000_000_000L), approval.expiresAt());
        assertThatThrownBy(() -> restarted.initialize(new RuntimeBudgetAllocation(changed, RuntimeBudgetAllocation.fingerprint(changed))))
            .isInstanceOf(RuntimeBudgetBindingException.class);
        assertThat(restarted.readCurrent().approval().limits().totalTokens()).isEqualTo(100_000);
        assertThat(restarted.effectiveExpiresAt()).isEqualTo(command.expiresAt());
        assertThat(restarted.readValidityExtension(command.extensionId())).contains(extended);
        assertThat(restarted.extendValidity(command)).isEqualTo(extended);
        flyway.validate();
    }

    @Test
    void upgradeFromV19PreservesExistingApprovalUsageAndActiveStore() {
        String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema;
        var source = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        var old = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
            .locations("classpath:db/runtime-migration").target("19").load();
        old.migrate();
        var jdbc = new JdbcTemplate(source);
        var now = Instant.parse("2026-10-18T12:00:00Z"); var clock = Clock.fixed(now, ZoneOffset.UTC);
        var scope = new Scope("customer", "deployment", "target", "staging", "sha256:" + "a".repeat(64), ReviewedOpenAiRateCard.REFERENCE);
        var approval = new Approval("historical", scope, new Limits(50, 100_000, 2_000_000_000L), now.plusSeconds(3600));
        // Actual historical V19 columns, not the new ledger writing into an old schema.
        var storeUuid = UUID.randomUUID(); var fingerprint = RuntimeBudgetAllocation.fingerprint(approval);
        jdbc.update("""
            INSERT INTO provider_budget_approval (approval_id,customer_id,deployment_id,target_profile_id,environment_name,
                credential_identity,rate_card_reference,max_chat_attempts,max_total_tokens,max_cost_nano_usd,expires_second,expires_nano)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
            """, approval.id(), scope.customerId(), scope.deploymentId(), scope.targetProfileId(), scope.environment(),
            scope.credentialIdentity(), scope.rateCardReference(), 50, 100_000, 2_000_000_000L, approval.expiresAt().getEpochSecond(), 0);
        jdbc.update("UPDATE runtime_provider_budget_binding SET binding_state='ACTIVE',store_uuid=?,approval_id=?,allocation_fingerprint=? WHERE singleton_id=1",
            storeUuid.toString(), approval.id(), fingerprint);
        jdbc.update("UPDATE provider_budget_approval SET provider_attempts=1,accounted_input_tokens=4,accounted_output_tokens=3,accounted_cost_nano_usd=10 WHERE approval_id='historical'");
        jdbc.update("INSERT INTO provider_budget_attempt (approval_id,attempt_id,bound_input_tokens,bound_output_tokens,bound_cost_nano_usd,attempt_state,ambiguity_reason) VALUES ('historical',?,4,3,10,'AMBIGUOUS','unknown transport')", UUID.randomUUID().toString());
        var tables = java.util.List.of("provider_budget_approval", "provider_budget_chat_ingress", "provider_budget_attempt", "runtime_provider_budget_binding");
        var before = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList();
        var upgraded = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).locations("classpath:db/runtime-migration").load();
        upgraded.migrate(); upgraded.validate();
        assertThat(upgraded.info().current().getVersion().getVersion()).isEqualTo("34");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_budget_exercise", Long.class)).isZero();
        // Historical attempts must not be attributed to a new exercise.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_budget_attempt WHERE exercise_ingress_id IS NOT NULL", Long.class)).isZero();
        for (int i = 0; i < tables.size(); i++) {
            var after = jdbc.queryForList("SELECT * FROM " + tables.get(i));
            for (int j = 0; j < after.size(); j++) assertThat(after.get(j)).containsAllEntriesOf(before.get(i).get(j));
        }
        var service = new RuntimeBudgetBindingService(new RuntimeBudgetConfiguration(true, scope, "tenant"),
            new JdbcProviderBudgetLedger(source, clock), source, clock);
        var command = new ValidityExtensionCommand(1, "historical-extension", approval.id(), storeUuid, fingerprint, approval.expiresAt(), approval.expiresAt().plusSeconds(60), "reviewed extension");
        service.extendValidity(command);
        assertThat(service.requireActive().approval()).isEqualTo(approval);
        assertThat(service.requireActive().accountedUsage()).isEqualTo(new Usage(4, 3, 10));
        var receipt = service.topUp(new TopUpCommand(1, "historical-top-up", approval.id(), storeUuid, fingerprint, approval.limits(),
            new Limits(25, 100_000, 2_000_000_000L), "admin", "owner-approval", "prepaid-owner", "bounded continuation"));
        assertThat(service.requireActive().approval()).isEqualTo(approval);
        assertThat(service.requireActive().accountedUsage()).isEqualTo(new Usage(4, 3, 10));
        assertThat(service.requireActive().providerAttempts()).isEqualTo(1);
        assertThat(service.requireActive().effectiveLimits()).isEqualTo(receipt.effectiveLimits());
        upgraded.migrate(); upgraded.validate();
        assertThat(service.readTopUp("historical-top-up")).contains(receipt);
    }

    @Test void upgradeFromV29AddsOnlyTheEmptyPricingReceiptThenPreservesAllFinancialRows() {
        String schema = "pricing_" + UUID.randomUUID().toString().replace("-", "");
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema;
        var source = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        var old = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
            .locations("classpath:db/runtime-migration").target("29").load();
        old.migrate();
        var jdbc = new JdbcTemplate(source); var clock = Clock.fixed(Instant.parse("2026-11-25T00:00:00Z"), ZoneOffset.UTC);
        var scope = new Scope("customer", "deployment", "target", "staging", "sha256:" + "a".repeat(64), ReviewedOpenAiRateCard.GPT_54_MINI_REFERENCE);
        var approval = new Approval("pricing-history", scope, new Limits(50, 2_000_000, 5_000_000_000L), clock.instant().plusSeconds(3600));
        var ledger = new JdbcProviderBudgetLedger(source, clock);
        var service = new RuntimeBudgetBindingService(new RuntimeBudgetConfiguration(true, scope, "tenant"), ledger, source, clock);
        var binding = service.initialize(new RuntimeBudgetAllocation(approval, RuntimeBudgetAllocation.fingerprint(approval)));
        service.activate(new RuntimeBudgetBindingService.Activation(binding.approvalId(), binding.storeUuid(), binding.runtimeFingerprint()));
        // Seed the historical layout, before task-specific columns existed.
        jdbc.update("""
            INSERT INTO provider_budget_attempt (approval_id,attempt_id,bound_input_tokens,bound_output_tokens,
                bound_cost_nano_usd,attempt_state,ambiguity_reason) VALUES (?,?,100,10,1000,'AMBIGUOUS','historical unknown')
            """, approval.id(), UUID.randomUUID().toString());
        jdbc.update("INSERT INTO provider_budget_chat_ingress (approval_id,server_attempt_id,ordinal) VALUES (?,?,1)",
            approval.id(), UUID.randomUUID().toString());
        jdbc.update("""
            INSERT INTO provider_budget_top_up (top_up_id,approval_id,store_uuid,runtime_fingerprint,previous_chat,
                previous_tokens,previous_cost,additional_chat,additional_tokens,additional_cost,authorized_by,
                approval_evidence_ref,payer_ref,reason_sha256,authorized_second,authorized_nano)
            VALUES ('existing-topup',?,?,?,50,2000000,5000000000,0,100000,20000000000,'operator',
                'existing-approval','payer',?,?,0)
            """, approval.id(), binding.storeUuid().toString(), binding.runtimeFingerprint(), "a".repeat(64), clock.instant().getEpochSecond());
        jdbc.update("""
            UPDATE provider_budget_approval SET provider_attempts=1,chat_attempts=1,accounted_input_tokens=100,
                accounted_output_tokens=10,accounted_cost_nano_usd=1000,max_total_tokens=2100000,max_cost_nano_usd=25000000000
            WHERE approval_id=?
            """, approval.id());
        service.extendValidity(new ValidityExtensionCommand(1, "existing-validity", approval.id(), binding.storeUuid(), binding.runtimeFingerprint(),
            approval.expiresAt(), approval.expiresAt().plusSeconds(3600), "existing validity"));
        var tables = java.util.List.of("provider_budget_approval", "provider_budget_attempt", "provider_budget_chat_ingress",
            "provider_budget_top_up", "provider_budget_validity_extension", "runtime_provider_budget_binding");
        var before = tables.stream().map(table -> jdbc.queryForList("SELECT * FROM " + table)).toList();
        var upgraded = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
            .locations("classpath:db/runtime-migration").target("30").load();
        assertThat(upgraded.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM runtime_provider_budget_pricing_amendment", Integer.class)).isZero();
        var command = new RuntimeBudgetPricingAmendment.Command(1, "astra-owner-review", approval.id(), binding.storeUuid(), binding.runtimeFingerprint(),
            scope.rateCardReference(), ReviewedOpenAiRateCard.ASTRA_REFERENCE, "operator", "new-model-approval", "quality qualification");
        var receipt = service.amendPricing(command);
        for (int i = 0; i < tables.size(); i++) assertThat(jdbc.queryForList("SELECT * FROM " + tables.get(i))).isEqualTo(before.get(i));
        var reloaded = new RuntimeBudgetBindingService(new RuntimeBudgetConfiguration(true, scope, "tenant"), ledger, source, clock);
        assertThat(reloaded.amendPricing(command)).isEqualTo(receipt);
        assertThat(reloaded.pricingAmendment()).contains(receipt); upgraded.validate();

        var current = Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema)
            .locations("classpath:db/runtime-migration").load();
        assertThat(current.migrate().migrationsExecuted).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_budget_policy", Integer.class)).isZero();
        current.validate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM loomai_worker_run", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_budget_exercise", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_budget_attempt WHERE exercise_ingress_id IS NOT NULL",
            Integer.class)).isZero();
        assertThat(reloaded.pricingAmendment()).contains(receipt);
        for (int i = 0; i < tables.size(); i++) {
            var after = jdbc.queryForList("SELECT * FROM " + tables.get(i));
            assertThat(after).hasSameSizeAs(before.get(i));
            for (int j = 0; j < after.size(); j++) assertThat(after.get(j)).containsAllEntriesOf(before.get(i).get(j));
        }
        assertThat(reloaded.taskPool()).isEmpty();
        assertThat(reloaded.readTopUp("existing-topup").orElseThrow().schemaVersion()).isEqualTo(1);
        var original = reloaded.requireActive();
        var additional = new Limits(2, 1_000, 10_000);
        reloaded.topUp(new TopUpCommand(2, "tasks", approval.id(), binding.storeUuid(), binding.runtimeFingerprint(),
            original.effectiveLimits(), additional, "operator", "task-only-approval", "payer", "new tests"));
        assertThat(reloaded.workerLimits(approval)).isEqualTo(original.effectiveLimits());
        assertThat(reloaded.taskPool().orElseThrow().limits()).isEqualTo(additional);
        assertThat(reloaded.requireActive().accountedUsage()).isEqualTo(new Usage(100, 10, 1000));
    }
}
