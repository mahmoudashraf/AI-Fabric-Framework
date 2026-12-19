package com.ai.fabric.platform.backend.deployment.budget;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsProperties;
import com.ai.fabric.platform.backend.deployment.operations.CoreReleaseAuthorizationStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceContracts.text;
import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceFailure.*;

/** Server configuration selects new contracts; a release always retains its recorded contract. */
@Service
public class ProviderUsageModeResolver {
    public enum Mode { TEAM_AUTHORIZED, CUSTOMER_KEY, FUNDED }

    private final DeploymentOperationsProperties properties;
    private final JdbcTemplate jdbc;
    private final CoreReleaseAuthorizationStore authorizations;
    private final SelfHostedProviderUsageAdmission selfHosted;

    public ProviderUsageModeResolver(DeploymentOperationsProperties properties, JdbcTemplate jdbc,
                                    CoreReleaseAuthorizationStore authorizations, SelfHostedProviderUsageAdmission selfHosted) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.authorizations = authorizations;
        this.selfHosted = selfHosted;
    }

    public String resolve(DeploymentEntity deployment, String targetProfileId) {
        if (deployment == null) throw invalid();
        text(deployment.getId(), 64); text(targetProfileId, 64);
        var selected = mode(properties.getProviderUsageMode());
        requirePreservedCustomerKeyMode(selected, deployment.getId(), targetProfileId);
        if (selected == Mode.CUSTOMER_KEY && selfHosted.enabled()) {
            var previous = selfHosted.previousModes(deployment, targetProfileId);
            var allocation = allocationMode(deployment, targetProfileId);
            // Installation configuration cannot convert an existing funded wallet or reset its usage.
            if (previous.contains(Mode.FUNDED) || allocation.filter(Mode.FUNDED::equals).isPresent()) {
                if (!previous.contains(Mode.CUSTOMER_KEY)) return Mode.FUNDED.name();
                throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_EXISTING_CONTRACT_CONFLICT");
            }
            if (previous.stream().anyMatch(value -> value != Mode.CUSTOMER_KEY))
                throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_EXISTING_CONTRACT_CONFLICT");
        }
        if (selected == Mode.TEAM_AUTHORIZED && !properties.getTeamAuthorizedTargets().contains(targetProfileId))
            throw denied("PROVIDER_USAGE_TEAM_TARGET_NOT_AUTHORIZED");
        requireSupported(selected, deployment, targetProfileId);
        // Only an operator can require a reviewed grant for this exact pair. The target
        // must already be allowed, and this does not grant credits or alter old releases.
        if (selected == Mode.TEAM_AUTHORIZED && !deployment.getId().contains(":") && !targetProfileId.contains(":")
            && properties.getFundedDeploymentTargets().contains(deployment.getId() + ":" + targetProfileId))
            return Mode.FUNDED.name();
        return selected.name();
    }

    Optional<String> forRelease(DeploymentEntity deployment, DeploymentReleaseEntity release) {
        boolean customerHosted = com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedPolicy.customerKeyRelease(
            deployment, release, new com.fasterxml.jackson.databind.ObjectMapper());
        var authorization = ProviderUsageAuthorizedReleaseReader.coreAuthorization(authorizations, release.getId());
        if (customerHosted) {
            if (authorization.isPresent() || hasAllocation(deployment.getId(), release.getTargetProfileId()))
                throw conflict("CUSTOMER_HOSTED_MANAGED_FUNDING_CONTRACT_CONFLICT");
            return Optional.of(Mode.CUSTOMER_KEY.name());
        }
        if (authorization.isEmpty()) {
            if (hasCustomerKeyContract(deployment.getId(), release.getTargetProfileId()))
                throw conflict("PROVIDER_USAGE_CORE_AUTHORIZATION_REQUIRED");
            var allocation = allocationMode(deployment, release.getTargetProfileId());
            // Local usage history is not authorization for a new release, nor a SaaS funding contract.
            if (allocation.filter(Mode.CUSTOMER_KEY::equals).isPresent())
                throw conflict("PROVIDER_USAGE_CORE_AUTHORIZATION_REQUIRED");
            return allocation.map(Mode::name);
        }
        var record = authorization.get();
        record.requireScope(deployment, release);
        var pinned = mode(record.providerUsageMode());
        requirePreservedCustomerKeyMode(pinned, deployment.getId(), release.getTargetProfileId());
        if (pinned == Mode.CUSTOMER_KEY || pinned == Mode.FUNDED) {
            var allocation = allocationMode(deployment, release.getTargetProfileId());
            if (allocation.isPresent() && allocation.get() != pinned)
                throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_EXISTING_CONTRACT_CONFLICT");
        }
        requireSupported(pinned, deployment, release.getTargetProfileId());
        if (pinned == Mode.CUSTOMER_KEY
            && release.getProviderType() != com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType.COOLIFY)
            throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_MANAGED_TARGET_REQUIRED");
        return Optional.of(pinned.name());
    }

    private void requirePreservedCustomerKeyMode(Mode selected, String deploymentId, String targetProfileId) {
        if (selected == Mode.CUSTOMER_KEY) return;
        // Protect the recorded local spending contract before core authorization, even after profile drift.
        // SaaS TEAM/FUNDED history without a local CUSTOMER_KEY contract retains its established policy.
        if (hasCustomerKeyContract(deploymentId, targetProfileId))
            throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_EXISTING_CONTRACT_CONFLICT");
    }

    private boolean hasCustomerKeyContract(String deploymentId, String targetProfileId) {
        return !jdbc.query("""
            SELECT release_id FROM platform_release_authorizations
            WHERE deployment_id=? AND target_profile_id=? AND provider_usage_mode='CUSTOMER_KEY'
            """, (rs, row) -> rs.getString(1), deploymentId, targetProfileId).isEmpty();
    }

    private boolean hasAllocation(String deploymentId, String targetProfileId) {
        return !generationAllocations(deploymentId, targetProfileId).isEmpty();
    }

    private Optional<Mode> allocationMode(DeploymentEntity deployment, String targetProfileId) {
        var modes = EnumSet.noneOf(Mode.class);
        for (var payload : generationAllocations(deployment.getId(), targetProfileId)) {
            var initial = payload.get("initialCoreRelease");
            if (initial == null || initial.isNull()) { modes.add(Mode.FUNDED); continue; }
            // Only immutable core authority can distinguish a company budget from historical SaaS funding.
            var recorded = ProviderUsageAuthorizedReleaseReader.coreAuthorization(authorizations, initial.path("releaseId").asText())
                .orElseThrow(() -> conflict("PROVIDER_USAGE_ALLOCATION_RECORD_CHANGED"));
            if (!Objects.equals(deployment.getCustomerId(), recorded.customerId())
                || !Objects.equals(deployment.getTenantId(), recorded.tenantId())
                || !Objects.equals(deployment.getId(), recorded.deploymentId())
                || !Objects.equals(targetProfileId, recorded.targetProfileId())
                || !Objects.equals(recorded.versionId(), initial.path("versionId").asText())
                || !Objects.equals(recorded.versionConfigHash(), initial.path("versionConfigHash").asText())
                || !Objects.equals(recorded.requestFingerprint(), initial.path("requestFingerprint").asText()))
                throw conflict("PROVIDER_USAGE_ALLOCATION_RECORD_CHANGED");
            var mode = mode(recorded.providerUsageMode());
            if (mode != Mode.CUSTOMER_KEY && mode != Mode.FUNDED)
                throw conflict("PROVIDER_USAGE_ALLOCATION_RECORD_CHANGED");
            modes.add(mode);
        }
        if (modes.size() > 1) throw conflict("PROVIDER_USAGE_CUSTOMER_KEY_EXISTING_CONTRACT_CONFLICT");
        return modes.stream().findFirst();
    }

    private List<JsonNode> generationAllocations(String deploymentId, String targetProfileId) {
        return jdbc.query("SELECT payload_json FROM provider_usage_allocations WHERE deployment_id=? AND target_profile_id=?",
            (rs, row) -> {
                try {
                    var payload = new ObjectMapper().readTree(rs.getString(1));
                    if (payload == null || !payload.isObject()) throw conflict("PROVIDER_USAGE_ALLOCATION_RECORD_CHANGED");
                    return payload;
                } catch (Exception invalid) {
                    throw conflict("PROVIDER_USAGE_ALLOCATION_RECORD_CHANGED");
                }
            }, deploymentId, targetProfileId).stream()
            .filter(payload -> !"RERANKING_API_KEY".equals(payload.path("binding").path("secretPurpose").asText())).toList();
    }

    static Mode mode(String value) {
        try { return Mode.valueOf(value); }
        catch (IllegalArgumentException | NullPointerException error) { throw conflict("PROVIDER_USAGE_MODE_INVALID"); }
    }

    private void requireSupported(Mode mode, DeploymentEntity deployment, String targetProfileId) {
        if (mode == Mode.CUSTOMER_KEY) selfHosted.require(deployment, targetProfileId);
    }
}
