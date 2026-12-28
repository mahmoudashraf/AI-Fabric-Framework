package com.ai.fabric.platform.backend.deployment.budget;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.assistant.ManagedAssistantRuntime;
import org.springframework.beans.factory.ObjectProvider;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVerificationRunEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVerificationRunRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetContextService;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static com.ai.fabric.platform.backend.deployment.budget.ProviderSpendingPolicyController.*;
import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProviderSpendingPolicyControllerTest {
    private final DeploymentTargetContextService targets = mock(DeploymentTargetContextService.class);
    private final DeploymentRuntimeAuthorityService authority = mock(DeploymentRuntimeAuthorityService.class);
    private final ProviderUsageAllowanceService allowances = mock(ProviderUsageAllowanceService.class);
    private final ProviderUsageRuntimeClient runtime = mock(ProviderUsageRuntimeClient.class);
    private final ProviderUsageRuntimeArtifactGate artifacts = mock(ProviderUsageRuntimeArtifactGate.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final ObjectProvider<ManagedAssistantRuntime> assistants = mock(ObjectProvider.class);
    private final DeploymentVerificationRunRepository verifications = mock(DeploymentVerificationRunRepository.class);
    private final ProviderSpendingPolicyController controller = new ProviderSpendingPolicyController(
        targets, allowances, authority, artifacts, runtime, mapper, assistants, verifications);
    private final UUID store = UUID.randomUUID();
    private final Change command = new Change(UUID.randomUUID(),"release",store,"approval","fp",0L,Mode.TRACK_ONLY,true);
    private final Totals totals = new Totals(0,0,0,0,0,0,0);
    private static final String BASE = "https://runtime.example";

    ProviderSpendingPolicyControllerTest() {
        login(PlatformRole.PLATFORM_ADMIN);
        var brain = new DeploymentEntity(); brain.setCustomerId("customer");
        var target = new DeploymentTargetProfileEntity(); target.setEnvironmentName("demo");
        var release = new DeploymentReleaseEntity(); release.setId("release"); release.setStatus("APPLIED_VERIFIED");
        release.setRuntimeAuthorityFingerprint("authority");
        when(targets.resolveCurrent(eq("brain"),eq("target"),anyBoolean())).thenReturn(
            new DeploymentTargetContextService.Context(brain,target,release,null,BASE,null));
        var allocation = mock(SafeAllowanceProjection.class);
        when(allocation.scope()).thenReturn(new AllocationScope("approval","customer","brain","target","demo"));
        when(allocation.approvalId()).thenReturn("approval");
        when(allocation.storeUuid()).thenReturn(store);
        when(allocation.runtimeAllocationFingerprint()).thenReturn("fp");
        when(allocation.state()).thenReturn(InitializationState.ACTIVE);
        when(allowances.findForDeployment("brain","target")).thenReturn(Optional.of(allocation));
    }

    private void login(PlatformRole role) {
        var principal = new PlatformPrincipal("actor",role,"Actor","SESSION");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal,null,List.of()));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void onlyAdminCanReadOrChangeWithoutPublishingABrain() throws Exception {
        var body = mapper.writeValueAsString(command);
        for (var role : List.of(PlatformRole.CUSTOMER_ADMIN,PlatformRole.PLATFORM_OPERATOR)) {
            login(role);
            assertThatThrownBy(() -> controller.read("brain","target")).isInstanceOf(ProviderUsageAllowanceFailure.class);
            assertThatThrownBy(() -> controller.update("brain","target",body)).isInstanceOf(ProviderUsageAllowanceFailure.class);
        }
        verifyNoInteractions(runtime,targets,authority);
    }

    @Test void rejectsAmbiguousUnconfirmedOrStaleInputBeforeIssuingCredentials() throws Exception {
        var body = mapper.writeValueAsString(command);
        for (var invalid : List.of("null", body.replace("true","false"), body.replace("true","\"true\""),
                body.replace("release\"","old\""), body.replace(store.toString(),UUID.randomUUID().toString()),
                body.replace("{","{\"mode\":\"TRACK_ONLY\","), body.replace("{","{\"actor\":\"admin\","))) {
            assertThatThrownBy(() -> controller.update("brain","target",invalid)).isInstanceOf(ProviderUsageAllowanceFailure.class);
        }
        verifyNoInteractions(runtime,authority);
    }

    @Test void mountedAuthoringUsesOnlyItsOwnVerifiedStoreAndRelease() throws Exception {
        var assistant = mock(ManagedAssistantRuntime.class);
        when(assistants.getIfAvailable()).thenReturn(assistant);
        var release = new DeploymentReleaseEntity();
        release.setId("release"); release.setStatus("APPLIED_VERIFIED"); release.setRuntimeAuthorityFingerprint("authority");
        when(assistant.spendingTarget("author","target")).thenReturn(Optional.of(
            new ManagedAssistantRuntime.SpendingTarget(release,BASE,store,"approval","fp")));
        var headers = Map.of("test","verified");
        when(authority.issuePlatformProxyHeaders(eq("author"),eq("target"),eq("release"),eq("authority"),
            eq(List.of("runtime:admin:provider-budget:spending-policy")),any())).thenReturn(headers);
        var changed = new Status("release",store,"approval","fp",1,Mode.TRACK_ONLY,command.changeId(),totals);
        when(runtime.spendingPolicy(BASE,headers,command)).thenReturn(changed);
        var body = mapper.writeValueAsString(command);
        assertThatThrownBy(() -> controller.update("author","target",body.replace("approval","foreign")))
            .isInstanceOf(ProviderUsageAllowanceFailure.class);
        verifyNoInteractions(runtime,authority);
        assertThat(controller.update("author","target",body)).isEqualTo(changed);
        verifyNoInteractions(targets,allowances);
    }

    @Test void expiredWorkerCanRepairOnlyTheActiveVersionAfterIdentityAndConfigChecks() throws Exception {
        var context = targets.resolveCurrent("brain","target",true);
        context.deployment().setActiveVersionId("version");
        var release = context.release();
        release.setDeploymentId("brain");
        release.setDeploymentVersionId("version");
        release.setProvisioningStatus("ACTIVE");
        release.setStatus("APPLIED_VERIFICATION_FAILED");
        release.setVerificationStatus("FAILED");
        release.setVerificationRunId("check");
        var run = new DeploymentVerificationRunEntity();
        run.setStatus("FAILED");
        run.setReleaseId("release");
        run.setDeploymentId("brain");
        run.setDeploymentVersionId("version");
        run.setCompletedAt(Instant.now());
        var checks = mapper.createArrayNode();
        for (String key : List.of("release_candidate_matches_version", "runtime_admin_overview_http_probe",
            "runtime_auth_configuration_matches_expected", "runtime_config_matches_expected",
            "runtime_actions_match_expected", "connector_authz_configuration_matches_expected"))
            checks.addObject().put("name",key).put("status","PASSED");
        checks.addObject().put("name","runtime_health_http_probe").put("status","FAILED");
        checks.addObject().put("name","runtime_workflow_assistance_matches_expected").put("status","FAILED");
        run.setChecksJson(checks.toString());
        when(verifications.findById("check")).thenReturn(Optional.of(run));
        var allocation = allowances.findForDeployment("brain","target").orElseThrow();
        when(allocation.effectiveExpiresAt()).thenReturn(Instant.now().plusSeconds(120));
        var body = mapper.writeValueAsString(command);
        org.assertj.core.api.ThrowableAssert.ThrowingCallable update = () -> controller.update("brain","target",body);
        assertThatThrownBy(update).isInstanceOf(ProviderUsageAllowanceFailure.class);
        when(allocation.effectiveExpiresAt()).thenReturn(Instant.EPOCH);
        run.setReleaseId("different");
        assertThatThrownBy(update).isInstanceOf(ProviderUsageAllowanceFailure.class);
        run.setReleaseId("release");
        for (String invalid : List.of("{}", checks.toString().replace("runtime_auth_configuration_matches_expected","other"),
            checks.toString().replace("PASSED","FAILED"), checks.toString().replace("runtime_health_http_probe","different"),
            checks.toString().replace("runtime_admin_overview_http_probe","runtime_config_matches_expected"))) {
            run.setChecksJson(invalid);
            assertThatThrownBy(update).isInstanceOf(ProviderUsageAllowanceFailure.class);
        }
        verifyNoInteractions(authority,runtime);
        run.setChecksJson(checks.toString());
        var result = new Status("release",store,"approval","fp",1,Mode.TRACK_ONLY,command.changeId(),totals);
        when(runtime.spendingPolicy(eq(BASE),any(),eq(command))).thenReturn(result);
        assertThat(controller.update("brain","target",body)).isEqualTo(result);
        assertThat(release.getStatus()).isEqualTo("APPLIED_VERIFICATION_FAILED");
    }

    @Test void unsupportedRuntimeCannotReceivePolicyCredentials() throws Exception {
        doThrow(ProviderUsageAllowanceFailure.conflict("SPENDING_POLICY_RUNTIME_REQUIRED")).when(artifacts).requireSpendingPolicy(any());
        var body = mapper.writeValueAsString(command);
        assertThatThrownBy(() -> controller.update("brain","target",body)).hasMessageContaining("SPENDING_POLICY_RUNTIME_REQUIRED");
        verifyNoInteractions(runtime,authority);
    }

    @Test void requiresMatchedReadbackAndNeverRetriesUnconfirmedChanges() throws Exception {
        var headers = Map.of("header","test");
        when(authority.issuePlatformProxyHeaders(eq("brain"),eq("target"),eq("release"),eq("authority"),
            eq(List.of("runtime:admin:provider-budget:spending-policy")),any())).thenReturn(headers);
        var changed = new Status("release",store,"approval","fp",1,Mode.TRACK_ONLY,command.changeId(),totals);
        var stale = new Status("release",store,"approval","fp",0,Mode.ENFORCED,null,totals);
        when(runtime.spendingPolicy(BASE,headers,command)).thenReturn(changed,stale).thenThrow(IllegalStateException.class);
        var body = mapper.writeValueAsString(command);
        assertThat(controller.update("brain","target",body)).isEqualTo(changed);
        for (int i = 0; i < 2; i++)
            assertThatThrownBy(() -> controller.update("brain","target",body)).hasMessageContaining("SPENDING_POLICY_READBACK_REQUIRED");
        verify(runtime,times(3)).spendingPolicy(BASE,headers,command);
        when(authority.issuePlatformProxyHeaders(eq("brain"),eq("target"),eq("release"),eq("authority"),
            eq(List.of("runtime:admin:overview")),any())).thenReturn(headers);
        when(runtime.spendingPolicy(BASE,headers,null)).thenReturn(changed);
        assertThat(controller.read("brain","target")).isEqualTo(changed);
    }
}
