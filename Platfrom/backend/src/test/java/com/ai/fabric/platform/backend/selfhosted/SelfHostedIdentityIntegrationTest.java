package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.security.entity.PlatformCustomerIdentityLinkEntity;
import com.ai.fabric.platform.backend.security.repository.PlatformCustomerIdentityLinkRepository;
import com.ai.fabric.platform.backend.security.repository.PlatformUserRepository;
import com.ai.fabric.platform.backend.security.service.CustomerSupabaseLoginRequiredException;
import com.ai.fabric.platform.backend.security.service.PlatformIdentityService;
import com.ai.fabric.platform.backend.tenant.entity.PlatformCustomerEntity;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:self-hosted-identity;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
    "spring.flyway.target=120.36.3",
    "platform.installation.mode=SELF_HOSTED",
    "platform.installation.bootstrap-token=installer-generated-test-token-at-least-32-characters",
    "platform.installation.secret-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "platform.auth.enabled=true", "platform.auth.api-key-enabled=false", "platform.auth.session-enabled=true",
    "platform.auth.customer-supabase.enabled=false", "platform.auth.supabase.enabled=false",
    "platform.auth.bootstrap-admin-enabled=true", "platform.bootstrap.sample-enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SelfHostedIdentityIntegrationTest {
    private static final String TOKEN = "installer-generated-test-token-at-least-32-characters";
    @Autowired SelfHostedIdentityService bootstrap;
    @Autowired PlatformIdentityService identities;
    @Autowired InstallationProperties installation;
    @Autowired PlatformUserRepository users;
    @Autowired PlatformCustomerRepository customers;
    @Autowired PlatformCustomerIdentityLinkRepository links;
    @Autowired PasswordEncoder passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;

    @BeforeEach void installationState() {
        // Production Flyway V252 is above the H2 compatibility migration target.
        jdbc.execute("create table if not exists platform_local_installation (id varchar(64) primary key, "
            + "initialized boolean not null, initialized_at timestamp with time zone, admin_user_id varchar(64), "
            + "owner_user_id varchar(64), customer_id varchar(64))");
        jdbc.update("delete from platform_local_installation");
        jdbc.update("insert into platform_local_installation (id, initialized) values ('local', false)");
        installation.setBootstrapToken(TOKEN);
    }

    @Test void legacyEnvironmentBootstrapCannotClaimTheFirstLocalAdministrator() throws Exception {
        assertThat(users.count()).isZero();
        identities.ensureBootstrapAdmin();
        assertThat(users.count()).isZero();
        mvc.perform(get("/api/platform/installation")).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("no-store")))
            .andExpect(jsonPath("$.mode", is("SELF_HOSTED")))
            .andExpect(jsonPath("$.customerIdentityProvider", is("LOCAL")))
            .andExpect(jsonPath("$.setupRequired", is(true)))
            .andExpect(jsonPath("$.bootstrapToken").doesNotExist());
    }

    @Test void installerCreatesRealSeparateAccountsAndCustomerSessionWithoutSupabase() throws Exception {
        var response = mvc.perform(post("/api/platform/installation/bootstrap")
            .header("X-LoomAI-Setup-Token", TOKEN).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(request())))
            .andExpect(status().isOk()).andExpect(jsonPath("$.customerId", startsWith("cus-")))
            .andExpect(jsonPath("$.workspaceName", is("Local company"))).andReturn();
        String customerId = json.readTree(response.getResponse().getContentAsString()).get("customerId").asText();
        var owner = users.findByEmailIgnoreCase("owner@local.test").orElseThrow();
        var admin = users.findByEmailIgnoreCase("admin@local.test").orElseThrow();
        assertThat(owner.getRole()).isEqualTo("CUSTOMER_ADMIN");
        assertThat(owner.getCustomerId()).isEqualTo(customerId);
        assertThat(admin.getRole()).isEqualTo("PLATFORM_ADMIN");
        assertThat(admin.getCustomerId()).isNull();
        assertThat(passwords.matches(request().ownerPassword(), owner.getPasswordHash())).isTrue();
        assertThat(passwords.matches(request().adminPassword(), admin.getPasswordHash())).isTrue();
        assertThat(customers.findById(customerId).orElseThrow().isPlatformManaged()).isFalse();
        assertThat(links.count()).isZero();
        Cookie cookie = login();
        mvc.perform(get("/api/platform/auth/session").cookie(cookie)).andExpect(status().isOk())
            .andExpect(jsonPath("$.role", is("CUSTOMER_ADMIN")))
            .andExpect(jsonPath("$.authenticationMode", is("SESSION")))
            .andExpect(jsonPath("$.customerId", is(customerId)))
            .andExpect(jsonPath("$.canManageUsers", is(false)))
            .andExpect(jsonPath("$.canManageSecrets", is(false)));
        mvc.perform(get("/api/platform/customers").cookie(cookie)).andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].id", is(customerId)));
        assertThat(bootstrap.summary().setupRequired()).isFalse();
    }

    @Test void missingWrongOrShortConfiguredTokenCannotCreateAccounts() throws Exception {
        for (String token : new String[] { "wrong", "" }) {
            mvc.perform(post("/api/platform/installation/bootstrap").header("X-LoomAI-Setup-Token", token)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request())))
                .andExpect(status().isUnauthorized());
        }
        installation.setBootstrapToken("short");
        rejected(() -> bootstrap.bootstrap("short", request()), 401);
        assertThat(users.count()).isZero();
        assertThat(bootstrap.summary().setupRequired()).isTrue();
    }

    @Test void completedSetupCannotBeReplayedOrReopenedByTokenRotation() {
        var original = bootstrap.bootstrap(TOKEN, request());
        rejected(() -> bootstrap.bootstrap(TOKEN, request()), 409);
        String rotated = "a-new-installer-generated-token-at-least-32-characters";
        installation.setBootstrapToken(rotated);
        rejected(() -> bootstrap.bootstrap(rotated, request()), 409);
        assertThat(users.count()).isEqualTo(2);
        assertThat(customers.findById(original.customerId())).isPresent();
        assertThat(passwords.matches(request().ownerPassword(), users.findById(original.ownerUserId()).orElseThrow().getPasswordHash())).isTrue();
    }

    @Test void invalidDetailsDoNotPartiallyCreateTheInstance() {
        long before = customers.count();
        var invalid = new SelfHostedIdentityService.BootstrapRequest("same@local.test", "Admin", "AdminPassword123!",
            "SAME@LOCAL.TEST", "Owner", "OwnerPassword123!", "Company");
        rejected(() -> bootstrap.bootstrap(TOKEN, invalid), 400);
        assertThat(users.count()).isZero();
        assertThat(customers.count()).isEqualTo(before);
        assertThat(bootstrap.summary().setupRequired()).isTrue();
    }

    @Test void existingUsersCloseFirstAdminSetupEvenWithoutABootstrapReceipt() {
        bootstrap.bootstrap(TOKEN, request());
        jdbc.update("update platform_local_installation set initialized = false");
        rejected(() -> bootstrap.bootstrap(TOKEN, request()), 409);
        assertThat(bootstrap.summary().setupRequired()).isFalse();
    }

    @Test void disabledWorkspaceInvalidatesExistingLocalSessionsAndNewLogin() {
        var created = bootstrap.bootstrap(TOKEN, request());
        var session = identities.login("owner@local.test", request().ownerPassword());
        var customer = customers.findById(created.customerId()).orElseThrow();
        customer.setStatus("DISABLED");
        customers.saveAndFlush(customer);
        assertThat(identities.authenticateSessionToken(session.rawToken())).isNull();
        rejected(() -> identities.login("owner@local.test", request().ownerPassword()), 401);
    }

    @Test void localModeDoesNotReviveLinkedOrRevokedSupabasePasswords() {
        var created = bootstrap.bootstrap(TOKEN, request());
        var session = identities.login("owner@local.test", request().ownerPassword());
        var link = new PlatformCustomerIdentityLinkEntity();
        link.setId("cil-" + UUID.randomUUID());
        link.setPlatformUserId(created.ownerUserId());
        link.setIssuer("https://previous-identity.example.test/auth/v1");
        link.setSubject("previous-owner");
        link.setCreatedAt(Instant.now());
        link.setRevokedAt(Instant.now());
        links.saveAndFlush(link);
        assertThatThrownBy(() -> identities.login("owner@local.test", request().ownerPassword()))
            .isInstanceOf(CustomerSupabaseLoginRequiredException.class);
        assertThat(identities.authenticateSessionToken(session.rawToken())).isNull();
    }

    @Test void localOwnerCannotManageAnotherKnownWorkspaceOrEscalateRole() throws Exception {
        bootstrap.bootstrap(TOKEN, request());
        Cookie cookie = login();
        var other = new PlatformCustomerEntity();
        other.setId("cus-" + UUID.randomUUID());
        other.setName("Other company"); other.setSlug("other-" + UUID.randomUUID());
        other.setStatus("ACTIVE"); other.setCreatedAt(Instant.now()); other.setUpdatedAt(Instant.now());
        customers.saveAndFlush(other);
        mvc.perform(put("/api/platform/customers/" + other.getId()).cookie(cookie)
            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Stolen\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/platform/users").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"escalate@local.test\",\"displayName\":\"Escalate\",\"password\":\"Password123456!\",\"role\":\"PLATFORM_ADMIN\"}"))
            .andExpect(status().isBadRequest());
        assertThat(customers.findById(other.getId()).orElseThrow().getName()).isEqualTo("Other company");
        assertThat(users.findByEmailIgnoreCase("escalate@local.test")).isEmpty();
    }

    private Cookie login() throws Exception {
        var response = mvc.perform(post("/api/platform/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"owner@local.test\",\"password\":\"OwnerPassword123!\"}"))
            .andExpect(status().isOk()).andReturn().getResponse();
        return new Cookie("platform_session", response.getCookie("platform_session").getValue());
    }

    private SelfHostedIdentityService.BootstrapRequest request() {
        return new SelfHostedIdentityService.BootstrapRequest("admin@local.test", "Local admin", "AdminPassword123!",
            "owner@local.test", "Local owner", "OwnerPassword123!", "Local company");
    }

    private void rejected(Runnable action, int status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> assertThat(error.getStatusCode().value()).isEqualTo(status));
    }
}
