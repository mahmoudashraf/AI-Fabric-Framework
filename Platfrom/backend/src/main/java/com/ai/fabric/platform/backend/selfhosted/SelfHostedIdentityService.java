package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.config.PlatformAuthProperties;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.entity.PlatformUserEntity;
import com.ai.fabric.platform.backend.security.repository.PlatformUserRepository;
import com.ai.fabric.platform.backend.tenant.entity.PlatformCustomerEntity;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.springframework.http.HttpStatus.*;

@Service
public class SelfHostedIdentityService {
    private final InstallationProperties installation;
    private final PlatformAuthProperties auth;
    private final JdbcTemplate jdbc;
    private final PlatformUserRepository users;
    private final PlatformCustomerRepository customers;
    private final PasswordEncoder passwords;
    private final PlatformAuditService audit;

    public SelfHostedIdentityService(InstallationProperties installation, PlatformAuthProperties auth,
        JdbcTemplate jdbc, PlatformUserRepository users, PlatformCustomerRepository customers,
        PasswordEncoder passwords, PlatformAuditService audit) {
        this.installation = installation;
        this.auth = auth;
        this.jdbc = jdbc;
        this.users = users;
        this.customers = customers;
        this.passwords = passwords;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public InstallationSummary summary() {
        boolean setupRequired = installation.selfHosted() && !initialized() && users.count() == 0;
        return new InstallationSummary(installation.mode().name(), installation.selfHosted() ? "LOCAL" : "SUPABASE", setupRequired);
    }

    @Transactional
    public BootstrapResult bootstrap(String token, BootstrapRequest request) {
        if (!installation.selfHosted()) throw new ResponseStatusException(NOT_FOUND, "Local installation setup is unavailable.");
        // This token grants first-instance administration, not a reusable registration or login authority.
        String expected = installation.bootstrapToken();
        if (expected == null || expected.length() < 32 || token == null || token.length() > 512
            || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(UNAUTHORIZED, "Invalid installation setup token.");
        }
        if (!auth.enabled() || !auth.sessionEnabled()) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Local installation requires authenticated sessions.");
        }
        // A durable singleton row serializes setup across requests/processes and survives restarts/token rotation.
        Boolean completed = jdbc.queryForObject(
            "select initialized from platform_local_installation where id = 'local' for update", Boolean.class);
        if (!Boolean.FALSE.equals(completed) || users.count() != 0) {
            throw new ResponseStatusException(CONFLICT, "Installation setup is already closed.");
        }
        if (request == null) throw new ResponseStatusException(BAD_REQUEST, "Installation details are required.");
        String adminEmail = email(request.adminEmail());
        String ownerEmail = email(request.ownerEmail());
        if (adminEmail.equals(ownerEmail)) {
            throw new ResponseStatusException(BAD_REQUEST, "Instance administrator and workspace owner must use separate accounts.");
        }
        String adminName = name(request.adminDisplayName());
        String ownerName = name(request.ownerDisplayName());
        String workspaceName = name(request.workspaceName());
        String adminPassword = password(request.adminPassword());
        String ownerPassword = password(request.ownerPassword());
        Instant now = Instant.now();
        PlatformCustomerEntity customer = new PlatformCustomerEntity();
        customer.setId("cus-" + UUID.randomUUID());
        customer.setName(workspaceName);
        customer.setSlug("workspace-" + UUID.randomUUID());
        customer.setDescription("Locally owned workspace.");
        customer.setStatus("ACTIVE");
        customer.setPlatformManaged(false);
        customer.setCreatedAt(now);
        customer.setUpdatedAt(now);
        customers.saveAndFlush(customer);
        PlatformUserEntity admin = createUser(adminEmail, adminName, adminPassword, PlatformRole.PLATFORM_ADMIN, null, now);
        PlatformUserEntity owner = createUser(ownerEmail, ownerName, ownerPassword, PlatformRole.CUSTOMER_ADMIN, customer.getId(), now);
        jdbc.update("update platform_local_installation set initialized = true, initialized_at = ?, "
            + "admin_user_id = ?, owner_user_id = ?, customer_id = ? where id = 'local'",
            Timestamp.from(now), admin.getId(), owner.getId(), customer.getId());
        audit.record("LOCAL_INSTALLATION_BOOTSTRAPPED", "PLATFORM_CUSTOMER", customer.getId(), Map.of(
            "adminUserId", admin.getId(), "ownerUserId", owner.getId(), "customerId", customer.getId(),
            "authenticationMode", "SESSION", "installationMode", installation.mode().name()));
        return new BootstrapResult(admin.getId(), owner.getId(), customer.getId(), customer.getName());
    }

    private boolean initialized() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "select initialized from platform_local_installation where id = 'local'", Boolean.class));
    }

    private PlatformUserEntity createUser(String email, String name, String password, PlatformRole role, String customerId, Instant now) {
        PlatformUserEntity user = new PlatformUserEntity();
        user.setId("usr-" + UUID.randomUUID());
        user.setEmail(email);
        user.setDisplayName(name);
        user.setPasswordHash(passwords.encode(password));
        user.setRole(role.name());
        user.setCustomerId(customerId);
        user.setStatus("ACTIVE");
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return users.saveAndFlush(user);
    }

    private String email(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 255 || !normalized.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new ResponseStatusException(BAD_REQUEST, "A valid email address is required.");
        }
        return normalized;
    }

    private String name(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 120) {
            throw new ResponseStatusException(BAD_REQUEST, "Names must contain between 1 and 120 characters.");
        }
        return value.trim();
    }

    private String password(String value) {
        // BCrypt accepts at most 72 bytes; reject rather than silently truncate an authentication secret.
        if (value == null || value.isBlank() || value.length() < 12 || value.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(BAD_REQUEST, "Passwords must contain at least 12 characters and at most 72 UTF-8 bytes.");
        }
        return value;
    }

    public record InstallationSummary(String mode, String customerIdentityProvider, boolean setupRequired) { }
    public record BootstrapResult(String adminUserId, String ownerUserId, String customerId, String workspaceName) { }
    public record BootstrapRequest(String adminEmail, String adminDisplayName, String adminPassword,
        String ownerEmail, String ownerDisplayName, String ownerPassword, String workspaceName) {
        @Override public String toString() { return "BootstrapRequest[REDACTED]"; }
    }
}
