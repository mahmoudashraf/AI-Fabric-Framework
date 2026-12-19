package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.secret.model.DeploymentSecretResolutionSummary;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProviderRoleSecretPlanTest {
    private final RailwayProvisioningPlanService plans = mock(RailwayProvisioningPlanService.class, CALLS_REAL_METHODS);
    private final DeploymentProviderSecretResolutionService resolution = mock(DeploymentProviderSecretResolutionService.class);
    private final DeploymentEntity deployment = new DeploymentEntity();

    ProviderRoleSecretPlanTest() {
        deployment.setId("dep-local");
        ReflectionTestUtils.setField(plans, "deploymentProviderSecretResolutionService", resolution);
    }

    private DeploymentProviderSecretResolutionService.ResolvedSecretValue resolved(boolean present, String mode) {
        return new DeploymentProviderSecretResolutionService.ResolvedSecretValue(new DeploymentSecretResolutionSummary(
            "dep-local", "OPENAI_API_KEY", "OpenAI", false, present, mode, "DEPLOYMENT_OVERRIDE", "DEPLOYMENT",
            present ? "LOCAL_COMPANY_KEY" : null, null, false, present ? "DEPLOYMENT_OVERRIDE_PRESENT" : "DEPLOYMENT_OVERRIDE_REQUIRED_MISSING",
            "Qualification fixture"), present ? "private-canary" : null, null);
    }

    private List<RailwayEnvVarSummary> role(String name, String explicit, boolean exported) {
        var env = new ArrayList<RailwayEnvVarSummary>();
        ReflectionTestUtils.invokeMethod(plans, "addPurposeScopedSecretEnv", env, deployment,
            "AI_PROVIDERS_" + name + "_API_KEY", explicit, "OPENAI_API_KEY", exported);
        return env;
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORCHESTRATION", "GENERATION", "EMBEDDING"})
    void implicitRoleUsesTheOwnedDeploymentBinding(String name) {
        when(resolution.resolve("dep-local", "OPENAI_API_KEY", null)).thenReturn(resolved(true, "REQUIRE_OVERRIDE"));
        assertThat(role(name, null, false)).containsExactly(
            new RailwayEnvVarSummary("AI_PROVIDERS_" + name + "_API_KEY", "${secret:LOCAL_COMPANY_KEY}"));
        verify(resolution).resolve("dep-local", "OPENAI_API_KEY", null);
    }

    @Test
    void allRoleCallSitesReceiveTheDeploymentContext() {
        when(resolution.resolve("dep-local", "OPENAI_API_KEY", null)).thenReturn(resolved(true, "REQUIRE_OVERRIDE"));
        var config = new ObjectMapper().createObjectNode().put("orchestrationLlmProvider", "openai")
            .put("generationLlmProvider", "openai").put("embeddingProvider", "openai");
        var env = new ArrayList<RailwayEnvVarSummary>();
        ReflectionTestUtils.invokeMethod(plans, "addPurposeSpecificLlmEnv", env, deployment, config, false);
        for (String name : List.of("ORCHESTRATION", "GENERATION", "EMBEDDING")) {
            assertThat(env).contains(new RailwayEnvVarSummary("AI_PROVIDERS_" + name + "_API_KEY", "${secret:LOCAL_COMPANY_KEY}"));
        }
        assertThat(env).noneMatch(value -> value.value().contains("private-canary"));
    }

    @Test
    void explicitReferenceRemainsAnExactReferenceForScopedMaterialization() {
        assertThat(role("GENERATION", "EXPLICIT_TARGET_KEY", false)).containsExactly(
            new RailwayEnvVarSummary("AI_PROVIDERS_GENERATION_API_KEY", "${secret:EXPLICIT_TARGET_KEY}"));
        verifyNoInteractions(resolution);
    }

    @Test
    void exportedRoleKeepsTheExistingCompanySuppliedPlaceholder() {
        assertThat(role("GENERATION", null, true)).containsExactly(
            new RailwayEnvVarSummary("AI_PROVIDERS_GENERATION_API_KEY", "${secret:OPENAI_API_KEY}"));
        verifyNoInteractions(resolution);
    }

    @Test
    void requiredMissingOverrideCannotFallBackToAGlobalKey() {
        when(resolution.resolve("dep-local", "OPENAI_API_KEY", null)).thenReturn(resolved(false, "REQUIRE_OVERRIDE"));
        assertThatThrownBy(() -> role("GENERATION", null, false)).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("412").hasMessageContaining("Required deployment provider credential");
    }

    @Test
    void unconfiguredLegacyPrecedenceRetainsItsExistingPlaceholder() {
        when(resolution.resolve(anyString(), anyString(), isNull())).thenReturn(resolved(false, "ALLOW_STANDARD_PRECEDENCE"));
        assertThat(role("GENERATION", null, false)).containsExactly(
            new RailwayEnvVarSummary("AI_PROVIDERS_GENERATION_API_KEY", "${secret:OPENAI_API_KEY}"));
    }
}
