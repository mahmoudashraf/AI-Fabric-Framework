package com.ai.fabric.platform.backend.deployment.budget;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.assistant.ManagedAssistantRuntime;
import org.springframework.beans.factory.ObjectProvider;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetContextService;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceContracts.InitializationState.ACTIVE;
import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceFailure.*;
import static com.fasterxml.jackson.databind.DeserializationFeature.*;

/** Operational policy belongs to one installed Brain, not the editable version or a chat payload. */
@RestController
@RequestMapping("/api/deployments/{deploymentId}/targets/{targetProfileId}/spending-policy")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class ProviderSpendingPolicyController {
    public enum Mode { ENFORCED, TRACK_ONLY }
    public record Change(UUID changeId, String releaseId, UUID storeUuid, String approvalId, String runtimeFingerprint,
                         Long expectedRevision, Mode mode, boolean confirmBillableUsage) {}
    public record Status(String releaseId, UUID storeUuid, String approvalId, String runtimeFingerprint,
                         long revision, Mode mode, UUID changeId, Totals tracked) {}
    public record Totals(long admissions, long attempts, long settled, long unresolved,
                         long inputTokens, long outputTokens, long costNanoUsd) {}

    private final DeploymentTargetContextService targets;
    private final ProviderUsageAllowanceService allowances;
    private final ProviderUsageRuntimeArtifactGate artifacts;
    private final DeploymentRuntimeAuthorityService authority;
    private final ProviderUsageRuntimeClient runtime;
    private final ObjectMapper strict;
    private final ObjectProvider<ManagedAssistantRuntime> assistants;

    public ProviderSpendingPolicyController(DeploymentTargetContextService targets, ProviderUsageAllowanceService allowances,
        DeploymentRuntimeAuthorityService authority, ProviderUsageRuntimeArtifactGate artifacts,
        ProviderUsageRuntimeClient runtime, ObjectMapper mapper, ObjectProvider<ManagedAssistantRuntime> assistants) {
        this.assistants = assistants;
        this.targets = targets;
        this.allowances = allowances;
        this.authority = authority;
        this.artifacts = artifacts;
        this.runtime = runtime;
        strict = mapper.copy().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(FAIL_ON_UNKNOWN_PROPERTIES, FAIL_ON_TRAILING_TOKENS, FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(ACCEPT_FLOAT_AS_INT).disable(com.fasterxml.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS);
    }

    @GetMapping
    public Status read(@PathVariable String deploymentId, @PathVariable String targetProfileId) {
        return exchange(deploymentId, targetProfileId, null);
    }

    @PostMapping
    public Status update(@PathVariable String deploymentId, @PathVariable String targetProfileId, @RequestBody String body) {
        Change command;
        try { command = strict.readValue(body, Change.class); }
        catch (com.fasterxml.jackson.core.JsonProcessingException malformed) { throw invalid(); }
        if (command == null || command.mode == null || command.changeId == null || command.expectedRevision == null
            || command.expectedRevision < 0 || command.mode == Mode.TRACK_ONLY && !command.confirmBillableUsage) throw invalid();
        return exchange(deploymentId, targetProfileId, command);
    }

    private Status exchange(String brain, String target, Change command) {
        var principal = PlatformSecurityContext.currentPrincipal();
        if (principal == null || principal.role() != PlatformRole.PLATFORM_ADMIN)
            throw denied("PROVIDER_USAGE_ADMIN_REVIEW_REQUIRED");
        var assistant = assistants.getIfAvailable();
        if (assistant != null) {
            var managed = assistant.spendingTarget(brain, target);
            if (managed.isPresent()) {
                var installed = managed.get();
                return send(brain, target, command, installed.release(), installed.endpoint(), installed.store(),
                    installed.approval(), installed.fingerprint());
            }
        }
        var context = targets.resolveCurrent(brain, target, command != null);
        var allocation = allowances.findForDeployment(brain, target)
            .orElseThrow(() -> missing("PROVIDER_USAGE_ALLOCATION_REQUIRED"));
        var release = context.release();
        var scope = allocation.scope();
        if (allocation.state() != ACTIVE || allocation.storeUuid() == null || !"APPLIED_VERIFIED".equals(release.getStatus())
            || !brain.equals(scope.deploymentId()) || !target.equals(scope.targetProfileId())
            || !context.deployment().getCustomerId().equals(scope.customerId())
            || !context.target().getEnvironmentName().equals(scope.environment()))
            throw conflict("PROVIDER_USAGE_TARGET_CHANGED");
        return send(brain, target, command, release, context.runtimeBaseUrl(), allocation.storeUuid(),
            allocation.approvalId(), allocation.runtimeAllocationFingerprint());
    }

    private Status send(String brain, String target, Change command,
        com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity release, String endpoint,
        UUID store, String approval, String fingerprint) {
        if (!"APPLIED_VERIFIED".equals(release.getStatus()) || command != null && (!store.equals(command.storeUuid)
            || !fingerprint.equals(command.runtimeFingerprint)
            || !approval.equals(command.approvalId) || !release.getId().equals(command.releaseId)))
            throw conflict("PROVIDER_USAGE_TARGET_CHANGED");
        artifacts.requireSpendingPolicy(release);
        var headers = authority.issuePlatformProxyHeaders(brain, target, release.getId(), release.getRuntimeAuthorityFingerprint(),
            List.of(command == null ? "runtime:admin:overview" : "runtime:admin:provider-budget:spending-policy"), Duration.ofMinutes(2));
        Status result;
        try { result = runtime.spendingPolicy(endpoint, headers, command); }
        catch (IllegalStateException unavailable) { throw conflict("SPENDING_POLICY_READBACK_REQUIRED"); }
        if (result == null || !store.equals(result.storeUuid) || !release.getId().equals(result.releaseId)
            || !approval.equals(result.approvalId) || result.mode == null || result.tracked == null
            || !fingerprint.equals(result.runtimeFingerprint)
            || command != null && (!command.changeId.equals(result.changeId) || result.mode != command.mode
                || result.revision != command.expectedRevision + 1)) throw conflict("SPENDING_POLICY_READBACK_REQUIRED");
        return result;
    }
}
