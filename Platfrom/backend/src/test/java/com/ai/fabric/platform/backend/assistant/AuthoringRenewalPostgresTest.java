package com.ai.fabric.platform.backend.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class AuthoringRenewalPostgresTest extends AuthoringAuthoritySecurityIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        properties.add("spring.flyway.locations", () -> "classpath:db/migration");
        properties.add("spring.flyway.target", () -> "latest");
    }

    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;

    @ParameterizedTest
    @ValueSource(strings = {"revoke", "cancel"})
    void waitingRenewalMustRecheckAfterCommit(String change) throws Exception {
        var request = renewal(proof(), request());
        CompletableFuture<Integer> result = transactions.execute(tx -> {
            sessions.lock(sessionId).orElseThrow();
            var goal = goalRecords.lock(goalId).orElseThrow();
            var pending = CompletableFuture.supplyAsync(() -> {
                try {
                    return mvc.perform(request).andReturn().getResponse().getStatus();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            // Confirm a real PostgreSQL lock waiter, not just that a thread was scheduled.
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "select exists (select from pg_stat_activity where pg_backend_pid() = any(pg_blocking_pids(pid)))",
                    Boolean.class))) {
                assertThat(pending).isNotDone();
                assertThat(System.nanoTime()).isLessThan(deadline);
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                jdbc.execute("select pg_stat_clear_snapshot()");
            }
            if (change.equals("cancel")) {
                goal.pendingControl = "CANCEL";
                goalRecords.saveAndFlush(goal);
            } else {
                var user = users.findById(userId).orElseThrow();
                user.setStatus("DISABLED");
                users.saveAndFlush(user);
            }
            return pending;
        });
        assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(change.equals("cancel") ? 409 : 403);
        verify(bindings, never()).renewHeaders(any(), anyString(), anyString());
        assertThat(goalRecords.findById(goalId).orElseThrow().segment).isEqualTo(1);
    }
}
