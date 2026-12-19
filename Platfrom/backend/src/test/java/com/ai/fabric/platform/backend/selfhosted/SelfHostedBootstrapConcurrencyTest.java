package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.config.PlatformAuthProperties;
import com.ai.fabric.platform.backend.security.repository.PlatformUserRepository;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SelfHostedBootstrapConcurrencyTest {
    @Test void durableDatabaseLockAllowsOnlyOneFirstAdministratorAndReceiptSurvivesNewService() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:setup-" + UUID.randomUUID()
            + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V252__local_installation_bootstrap.sql"))
            .execute(dataSource);
        var jdbc = new JdbcTemplate(dataSource);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var installation = new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED);
        String token = "test-generated-setup-token-at-least-32-characters";
        installation.setBootstrapToken(token);
        var auth = mock(PlatformAuthProperties.class);
        when(auth.enabled()).thenReturn(true); when(auth.sessionEnabled()).thenReturn(true);
        var users = mock(PlatformUserRepository.class);
        var customers = mock(PlatformCustomerRepository.class);
        when(users.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        when(customers.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        var encoder = mock(PasswordEncoder.class);
        when(encoder.encode(any())).thenReturn("hashed-not-plaintext");
        var audit = mock(PlatformAuditService.class);
        var firstProcess = new SelfHostedIdentityService(installation, auth, jdbc, users, customers, encoder, audit);
        var secondProcess = new SelfHostedIdentityService(installation, auth, jdbc, users, customers, encoder, audit);
        var request = new SelfHostedIdentityService.BootstrapRequest("admin@local.test", "Admin", "AdminPassword123!",
            "owner@local.test", "Owner", "OwnerPassword123!", "Local company");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attempts = java.util.List.of(firstProcess, secondProcess).stream().map(service -> executor.submit(() -> {
                start.await();
                try { transaction.execute(status -> service.bootstrap(token, request)); return 200; }
                catch (ResponseStatusException error) { return error.getStatusCode().value(); }
            })).toList();
            start.countDown();
            assertThat(java.util.List.of(attempts.get(0).get(20, TimeUnit.SECONDS), attempts.get(1).get(20, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(200, 409);
        }
        verify(users, times(2)).saveAndFlush(any());
        verify(customers).saveAndFlush(any());
        verify(audit).record(eq("LOCAL_INSTALLATION_BOOTSTRAPPED"), anyString(), anyString(), anyMap());
        assertThat(new SelfHostedIdentityService(installation, auth, jdbc, users, customers, encoder, audit).summary().setupRequired()).isFalse();
    }

    @Test void saasSummaryDoesNotReadLocalStateOrEnableBootstrap() {
        var jdbc = mock(JdbcTemplate.class);
        var users = mock(PlatformUserRepository.class);
        var service = new SelfHostedIdentityService(new InstallationProperties(), mock(PlatformAuthProperties.class), jdbc,
            users, mock(PlatformCustomerRepository.class), mock(PasswordEncoder.class), mock(PlatformAuditService.class));
        assertThat(service.summary()).isEqualTo(new SelfHostedIdentityService.InstallationSummary("SAAS", "SUPABASE", false));
        assertThatThrownBy(() -> service.bootstrap("token", null)).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        verifyNoInteractions(jdbc, users);
    }
}
