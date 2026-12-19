package com.ai.fabric.platform.backend.deployment.budget;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.operations.CoreReleaseAuthorizationStore;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceFailure.*;

/** Company-key authority only; finite company-admin approvals still use the existing budget ledger. */
@Component
public class SelfHostedProviderUsageAdmission {
    private final InstallationProperties installation;
    private final DeploymentTargetProfileRepository targets;
    private final PlatformCustomerRepository customers;
    private final DeploymentProviderSecretResolutionService secrets;
    private final JdbcTemplate jdbc;
    private final CoreReleaseAuthorizationStore authorizations;

    public SelfHostedProviderUsageAdmission(InstallationProperties installation,
        DeploymentTargetProfileRepository targets, PlatformCustomerRepository customers,
        DeploymentProviderSecretResolutionService secrets, JdbcTemplate jdbc, CoreReleaseAuthorizationStore authorizations) {
        this.installation = installation;
        this.targets = targets;
        this.customers = customers;
        this.secrets = secrets;
        this.jdbc = jdbc;
        this.authorizations = authorizations;
    }

    boolean enabled() { return installation.selfHosted(); }

    void require(DeploymentEntity deployment, String targetProfileId) {
        if (!enabled()) throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_NOT_SUPPORTED");
        if (deployment == null || deployment.getCustomerId() == null || deployment.getTenantId() == null
            || deployment.getArchivedAt() != null || deployment.getDeletionRequestedAt() != null
            || "DELETED".equals(deployment.getStatus()))
            throw denied("PROVIDER_USAGE_DEPLOYMENT_SCOPE_DENIED");
        if (previousModes(deployment, targetProfileId).stream().anyMatch(mode -> mode != ProviderUsageModeResolver.Mode.CUSTOMER_KEY))
            throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_EXISTING_CONTRACT_CONFLICT");
        var customer = customers.findById(deployment.getCustomerId())
            .orElseThrow(() -> missing("PROVIDER_USAGE_CUSTOMER_NOT_FOUND"));
        if (!"ACTIVE".equals(customer.getStatus())) throw denied("PROVIDER_USAGE_CUSTOMER_INACTIVE");
        var target = targets.findById(targetProfileId).orElseThrow(() -> missing("PROVIDER_USAGE_TARGET_NOT_FOUND"));
        // This initial connected-inference contract is not an external export or an arbitrary gateway.
        if (!target.isActive() || target.getProviderType() != DeploymentProviderType.COOLIFY)
            throw denied("PROVIDER_USAGE_CUSTOMER_KEY_MANAGED_TARGET_REQUIRED");
        requireOwnedCredential(deployment.getId());
    }

    Set<ProviderUsageModeResolver.Mode> previousModes(DeploymentEntity deployment, String targetProfileId) {
        var result = EnumSet.noneOf(ProviderUsageModeResolver.Mode.class);
        var releases = jdbc.query("SELECT release_id FROM platform_release_authorizations WHERE deployment_id=? AND target_profile_id=?",
            (rs, row) -> rs.getString(1), deployment.getId(), targetProfileId);
        for (String releaseId : releases) {
            var recorded = ProviderUsageAuthorizedReleaseReader.coreAuthorization(authorizations, releaseId)
                .orElseThrow(() -> conflict("PROVIDER_USAGE_CORE_AUTHORIZATION_CHANGED"));
            if (!Objects.equals(deployment.getCustomerId(), recorded.customerId())
                || !Objects.equals(deployment.getTenantId(), recorded.tenantId()))
                throw conflict("PROVIDER_USAGE_CORE_AUTHORIZATION_SCOPE_CHANGED");
            result.add(ProviderUsageModeResolver.mode(recorded.providerUsageMode()));
        }
        return result;
    }

    private void requireOwnedCredential(String deploymentId) {
        var secret = secrets.resolve(deploymentId, "OPENAI_API_KEY", null);
        if (secret == null || !secret.resolved() || secret.value() == null || secret.value().isBlank())
            throw conflict("PROVIDER_USAGE_CREDENTIAL_UNRESOLVED");
        var summary = secret.summary();
        // Do not let an inherited platform key become company-owned merely by selecting CUSTOMER_KEY.
        if (!deploymentId.equals(summary.deploymentId()) || !"OPENAI_API_KEY".equals(summary.secretPurpose())
            || !"REQUIRE_OVERRIDE".equals(summary.bindingMode()) || !"DEPLOYMENT_OVERRIDE".equals(summary.scopeType())
            || !"DEPLOYMENT".equals(summary.ownerType()) || summary.fallbackUsed())
            throw conflict("PROVIDER_USAGE_CUSTOMER_OWNED_CREDENTIAL_REQUIRED");
    }
}
