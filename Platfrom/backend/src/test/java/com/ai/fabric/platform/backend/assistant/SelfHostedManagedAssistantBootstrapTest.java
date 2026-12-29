package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.DeploymentDraftResponse;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSummary;
import com.ai.fabric.platform.backend.deployment.model.PreservedExternalBindingKinds;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.secret.model.DeploymentSecretResolutionSummary;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.PlatformTestSecurity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SelfHostedManagedAssistantBootstrapTest {
    final ObjectMapper mapper = new ObjectMapper();
    final AuthoringProperties settings = new AuthoringProperties();
    final DeploymentProviderResourceHandleRepository handles = mock(DeploymentProviderResourceHandleRepository.class);
    final DeploymentRepository deployments = mock(DeploymentRepository.class);
    final DeploymentTargetProfileService targets = mock(DeploymentTargetProfileService.class);
    final DeploymentService deploymentService = mock(DeploymentService.class);
    final ManagedAssistantRuntime managedRuntime = mock(ManagedAssistantRuntime.class);
    final PlatformSecretService secrets = mock(PlatformSecretService.class);
    final DeploymentProviderSecretResolutionService providerSecrets = mock(DeploymentProviderSecretResolutionService.class);
    final ConfigurationAssistantTemplate template = new ConfigurationAssistantTemplate(mapper);
    final PlatformAuditService audit = mock(PlatformAuditService.class);
    DeploymentEntity brain; DeploymentReleaseEntity release; DeploymentVersionEntity version;
    SelfHostedManagedAssistantBootstrap service;

    @BeforeEach void setup() {
        settings.setDeploymentId("local-configuration-assistant"); settings.setCustomerId("local-system"); settings.setTenantId("local-system-tenant");
        brain = new DeploymentEntity(); brain.setId(settings.getDeploymentId()); brain.setCustomerId(settings.getCustomerId());
        brain.setTenantId(settings.getTenantId()); brain.setTemplateId("managed-configuration-assistant");
        brain.setEnvironmentName("staging"); brain.setStatus("DRAFT"); brain.setActiveDraftId("draft-local");
        release = new DeploymentReleaseEntity(); release.setId("release-local"); release.setDeploymentId(brain.getId());
        release.setTargetProfileId("dtp-self-hosted-staging"); release.setDeploymentVersionId("version-local"); release.setProviderType(DeploymentProviderType.COOLIFY);
        version = new DeploymentVersionEntity(); version.setId("version-local"); version.setDeploymentId(brain.getId());
        version.setBehaviorConfigJson("{\"workflowAssistance\":{\"enabled\":true}}");
        var target = new DeploymentTargetProfileEntity(); target.setId(release.getTargetProfileId()); target.setProviderType(DeploymentProviderType.COOLIFY);
        target.setCredentialRefId("self-hosted-coolify");
        target.setEnvironmentName("staging"); target.setActive(true);
        when(targets.requireActiveProfile(target.getId())).thenReturn(target);
        service = create(InstallationProperties.Mode.SELF_HOSTED, "http://platform-api:8080");
    }
    @AfterEach void clear() { PlatformTestSecurity.clearAuthentication(); }

    private SelfHostedManagedAssistantBootstrap hosted() {
        settings.setDeploymentId("dep-00ab1234");
        settings.setFleetTargetId("dtp-fleet-staging");
        settings.setCustomerId("loomai-internal");
        settings.setTenantId("loomai-platform");
        brain.setId(settings.getDeploymentId());
        brain.setCustomerId(settings.getCustomerId());
        brain.setTenantId(settings.getTenantId());
        release.setDeploymentId(brain.getId());
        release.setTargetProfileId(settings.getFleetTargetId());
        version.setDeploymentId(brain.getId());
        var target = new DeploymentTargetProfileEntity();
        target.setId(settings.getFleetTargetId());
        target.setSourceStrategy("IMAGE_SOURCE");
        target.setEnvironmentName("staging");
        target.setProviderType(DeploymentProviderType.COOLIFY);
        target.setResourceDefaultsJson("{\"allowEmbeddedConnector\":true,\"runtimeDatabaseMode\":\"COOLIFY_POSTGRES\"}");
        when(targets.requireActiveProfile(target.getId())).thenReturn(target);
        return create(InstallationProperties.Mode.SAAS, "https://platform.example.test");
    }

    @Test void fleetBrainUsesNormalRuntimeAndIsolatedCallbackWithNoAdoptionOrLegacyWallet() {
        var hosted = hosted();
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        var summary = mock(DeploymentSummary.class);
        when(summary.id()).thenReturn(brain.getId());
        when(deploymentService.createManagedConfigurationAssistant("staging", settings, template)).thenReturn(summary);
        when(deployments.findById(brain.getId())).thenReturn(Optional.of(brain));
        hosted.installFleetDraft(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId()), "staging");
        verify(secrets).upsertManagedSecret(eq("MANAGED_AUTHORING_TOOLS_DEP_00AB1234"), anyString(), anyMap());
        when(secrets.resolveSecret(settings.getApiKeySecretRef())).thenReturn("test-tool-key");
        ownedKey("DEPLOYMENT_OVERRIDE", "DEPLOYMENT", "REQUIRE_OVERRIDE", false);
        assertThat(hosted.environment(brain, version, release))
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_TOOL_KEY", "test-tool-key")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_PROTECT_HISTORY", "true")
            .containsEntry("AI_EXECUTION_ASYNC_REPOSITORY", "JDBC")
            .containsEntry("AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA", "false")
            .doesNotContainKeys("SPRING_PROFILES_ACTIVE", "LOOMAI_CONFIGURATION_ASSISTANT_ALLOW_PRIVATE_HTTP");
        var runtime = mock(ManagedAssistantRuntime.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(runtime, "properties", settings);
        ReflectionTestUtils.setField(runtime, "localBootstrap", provider(hosted));
        assertThat(runtime.matches(brain)).isFalse();
        assertThat(runtime.spendingTarget(brain.getId(), release.getTargetProfileId())).isEmpty();
        assertThatThrownBy(() -> runtime.install(null)).hasMessageContaining("409");
    }

    @Test void hostedInstallationRejectsWrongTargetOrEnvironmentInsecureCallbackAndAdoptedService() {
        var hosted = hosted();
        var request = new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId());
        assertThatThrownBy(() -> hosted.installFleetDraft(request, "staging")).hasMessageContaining("403");
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        assertThatThrownBy(() -> hosted.installFleetDraft(request, "production")).hasMessageContaining("409");
        assertThatThrownBy(() -> hosted.installFleetDraft(new SelfHostedManagedAssistantBootstrap.Install("other"), "staging"))
            .hasMessageContaining("409");
        assertThatThrownBy(() -> create(InstallationProperties.Mode.SAAS, "http://platform-api:8080")
            .installFleetDraft(request, "staging")).hasMessageContaining("409");
        var adopted = new DeploymentProviderResourceHandleEntity();
        adopted.setResourceKind(PreservedExternalBindingKinds.MANAGED_ASSISTANT);
        when(handles.findByDeploymentIdOrderByUpdatedAtDesc(brain.getId())).thenReturn(List.of(adopted));
        assertThatThrownBy(() -> hosted.usesLocalLifecycle(brain)).hasMessageContaining("409");
        settings.setManagedReleaseId("rel-old");
        assertThatThrownBy(() -> hosted.installFleetDraft(request, "staging")).hasMessageContaining("409");
        verifyNoInteractions(deploymentService, managedRuntime, secrets, providerSecrets);
    }

    @Test void freshInstallCreatesTheTemplateDraftAndLocalCallbackKeyButNeverInventsDeploymentOrFundingEvidence() {
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        var summary = mock(DeploymentSummary.class); when(summary.id()).thenReturn(brain.getId());
        when(deploymentService.createManagedConfigurationAssistant("staging", settings, template)).thenReturn(summary);
        when(deployments.findById(brain.getId())).thenReturn(Optional.of(brain));
        var draft = mock(DeploymentDraftResponse.class); when(draft.id()).thenReturn(brain.getActiveDraftId());
        when(draft.providerConfig()).thenReturn(mapper.createObjectNode().put("generationModel", "retained-template-model"));
        when(deploymentService.getActiveDraftForDeployment(brain.getId())).thenReturn(draft);
        var installed = service.install(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId()));
        assertThat(installed).isEqualTo(new SelfHostedManagedAssistantBootstrap.Installation(brain.getId(), "draft-local", release.getTargetProfileId(), "DRAFT"));
        verify(managedRuntime).ensureInternalOwner();
        verify(deploymentService).createManagedConfigurationAssistant("staging", settings, template);
        verify(deploymentService).getActiveDraftForDeployment(brain.getId());
        verify(deploymentService).updateDraft(eq(brain.getActiveDraftId()), argThat(request ->
            "MANAGED_POSTGRES".equals(request.providerConfig().path("aiStateStorageMode").asText())
                && "retained-template-model".equals(request.providerConfig().path("generationModel").asText())));
        verify(secrets).upsertManagedSecret(eq(settings.getApiKeySecretRef()), matches("[A-Za-z0-9_-]{43}"), anyMap());
        verifyNoMoreInteractions(deploymentService); verifyNoInteractions(providerSecrets);
        verify(handles, never()).save(any()); verify(handles, never()).saveAndFlush(any());
        assertThat(settings.isEnabled()).isFalse(); assertThat(settings.isConfiguredBrainEnabled()).isFalse();
    }
    @Test void reinstallKeepsTheExistingDraftAndToolKeyWithoutResettingAnyReleaseOrAllowance() {
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        var summary = mock(DeploymentSummary.class); when(summary.id()).thenReturn(brain.getId());
        when(deploymentService.createManagedConfigurationAssistant("staging", settings, template)).thenReturn(summary);
        when(deployments.findById(brain.getId())).thenReturn(Optional.of(brain));
        when(deployments.existsById(brain.getId())).thenReturn(true);
        when(secrets.resolveSecret(settings.getApiKeySecretRef())).thenReturn("retained-local-key");
        service.install(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId()));
        verify(deploymentService).createManagedConfigurationAssistant("staging", settings, template);
        verify(secrets, never()).upsertManagedSecret(anyString(), anyString(), anyMap());
        verifyNoMoreInteractions(deploymentService); verifyNoInteractions(providerSecrets);
    }
    @Test void anonymousAndHostedCallsCannotCreateLocalResources() {
        assertThatThrownBy(() -> service.install(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId())))
            .hasMessageContaining("403");
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        assertThatThrownBy(() -> create(InstallationProperties.Mode.SAAS, "https://platform.example.test")
            .install(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId()))).hasMessageContaining("404");
        verifyNoInteractions(targets, deployments, deploymentService, secrets, managedRuntime);
    }
    @Test void adoptedServicesNeverBecomeFreshLocalServicesEvenIfTheirHandleWasDeleted() {
        var adopted = new DeploymentProviderResourceHandleEntity(); adopted.setResourceKind(PreservedExternalBindingKinds.MANAGED_ASSISTANT);
        adopted.setStatus("DELETED"); when(handles.findByDeploymentIdOrderByUpdatedAtDesc(brain.getId())).thenReturn(List.of(adopted));
        assertThat(service.usesLocalLifecycle(brain)).isFalse();
        assertThat(service.environment(brain, version, release)).isEmpty();
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        assertThatThrownBy(() -> service.install(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId())))
            .hasMessageContaining("CONTRACT_CHANGED");
        verifyNoInteractions(deploymentService, managedRuntime, secrets, providerSecrets);
    }
    @Test void onlyTheExactLocalSystemOwnerAndTemplateMayUseRegularProvisioning() {
        assertThat(service.usesLocalLifecycle(brain)).isTrue();
        assertThat(create(InstallationProperties.Mode.SAAS, "https://platform.example.test").usesLocalLifecycle(brain)).isFalse();
        brain.setCustomerId("another-customer");
        assertThatThrownBy(() -> service.usesLocalLifecycle(brain)).hasMessageContaining("CONTRACT_CHANGED");
        brain.setCustomerId(settings.getCustomerId()); brain.setTemplateId("dev-openai-lucene");
        assertThatThrownBy(() -> service.usesLocalLifecycle(brain)).hasMessageContaining("CONTRACT_CHANGED");
        brain.setId("ordinary-customer-brain"); assertThat(service.usesLocalLifecycle(brain)).isFalse();
    }
    @Test void freshLocalAssistantCannotReachHostedOrAnotherEnvironmentTargets() {
        release.setTargetProfileId("dtp-coolify-production");
        assertThatThrownBy(() -> service.requireProvisioningTarget(brain, release)).hasMessageContaining("CONTRACT_CHANGED");
        release.setTargetProfileId("dtp-self-hosted-production");
        var production = new DeploymentTargetProfileEntity(); production.setId(release.getTargetProfileId());
        production.setCredentialRefId("self-hosted-coolify");
        production.setEnvironmentName("production"); production.setProviderType(DeploymentProviderType.COOLIFY);
        when(targets.requireActiveProfile(production.getId())).thenReturn(production);
        assertThatThrownBy(() -> service.requireProvisioningTarget(brain, release)).hasMessageContaining("CONTRACT_CHANGED");
        verifyNoInteractions(secrets, providerSecrets);
    }
    @Test void localEnvironmentUsesCompanyProviderKeyAndLocalToolsWithoutOverridingRealBudgetOrDatabase() {
        ownedKey("DEPLOYMENT_OVERRIDE", "DEPLOYMENT", "REQUIRE_OVERRIDE", false);
        when(secrets.resolveSecret(settings.getApiKeySecretRef())).thenReturn("local-tools-fixture");
        var env = service.environment(brain, version, release);
        assertThat(env).containsEntry("SPRING_PROFILES_ACTIVE", "configured-authoring")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_PLATFORM_BASE_URL", "http://platform-api:8080")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_ALLOW_PRIVATE_HTTP", "true")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_INSTALLATION_MODE", "SELF_HOSTED")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_PRIVATE_HTTP_ORIGIN", "http://platform-api:8080")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_TOOL_KEY", "local-tools-fixture")
            .containsEntry("LOOMAI_CONFIGURATION_ASSISTANT_ENABLED", "true")
            .containsEntry("OPENAI_API_KEY", "company-key-fixture").containsEntry("AI_PROVIDERS_GENERATION_API_KEY", "company-key-fixture")
            .containsEntry("LOOMAI_AUTHORING_ENABLED", "false");
        assertThat(env.keySet()).noneMatch(key -> key.startsWith("LOOMAI_PROVIDER_BUDGET_") || key.startsWith("SPRING_DATASOURCE_")
            || key.startsWith("AI_FABRIC_RUNTIME_"));
    }
    @Test void httpsAndOrdinaryDeploymentsNeverReceiveThePrivateHttpException() {
        ownedKey("DEPLOYMENT_OVERRIDE", "DEPLOYMENT", "REQUIRE_OVERRIDE", false);
        when(secrets.resolveSecret(settings.getApiKeySecretRef())).thenReturn("local-tools-fixture");
        assertThat(create(InstallationProperties.Mode.SELF_HOSTED, "https://platform.example.test").environment(brain, version, release))
            .doesNotContainKeys("LOOMAI_CONFIGURATION_ASSISTANT_ALLOW_PRIVATE_HTTP", "LOOMAI_CONFIGURATION_ASSISTANT_PRIVATE_HTTP_ORIGIN",
                "LOOMAI_CONFIGURATION_ASSISTANT_INSTALLATION_MODE");
        assertThat(create(InstallationProperties.Mode.SAAS, "http://platform-api:8080").environment(brain, version, release)).isEmpty();
        brain.setId("ordinary-brain");
        assertThat(service.environment(brain, version, release)).isEmpty();
    }
    @Test void exactLocalTargetIdsCannotOptInWithoutTheInstallerRegistrationCredential() {
        var unregistered = new DeploymentTargetProfileEntity(); unregistered.setId(release.getTargetProfileId());
        unregistered.setEnvironmentName("staging"); unregistered.setProviderType(DeploymentProviderType.COOLIFY);
        unregistered.setCredentialRefId("another-coolify-credential"); unregistered.setActive(true);
        when(targets.requireActiveProfile(unregistered.getId())).thenReturn(unregistered);
        assertThatThrownBy(() -> service.environment(brain, version, release)).hasMessageContaining("CONTRACT_CHANGED");
        verifyNoInteractions(providerSecrets, secrets);
    }
    @Test void localEnvironmentCannotMistakePlatformFallbackKeysForCompanyOwnedCredentials() {
        for (String[] invalid : List.of(new String[]{"GLOBAL_PLATFORM", "PLATFORM", "REQUIRE_OVERRIDE", "false"},
            new String[]{"DEPLOYMENT_OVERRIDE", "DEPLOYMENT", "ALLOW_STANDARD_PRECEDENCE", "false"},
            new String[]{"DEPLOYMENT_OVERRIDE", "DEPLOYMENT", "REQUIRE_OVERRIDE", "true"})) {
            ownedKey(invalid[0], invalid[1], invalid[2], Boolean.parseBoolean(invalid[3]));
            assertThatThrownBy(() -> service.environment(brain, version, release)).hasMessageContaining("CONTRACT_CHANGED");
        }
    }
    @Test void readinessRequiresTheActualReadyPublishedWorkflowHash() throws Exception {
        var expected = mapper.readTree("{\"enabled\":true,\"contentHash\":\"published\"}");
        assertThat(SelfHostedManagedAssistantBootstrap.workflowMatches(expected, mapper.readTree("{\"enabled\":true,\"ready\":true,\"contentHash\":\"published\"}"))).isTrue();
        for (String actual : List.of("{}", "{\"enabled\":true,\"ready\":false,\"contentHash\":\"published\"}",
            "{\"enabled\":true,\"ready\":true,\"contentHash\":\"another\"}"))
            assertThat(SelfHostedManagedAssistantBootstrap.workflowMatches(expected, mapper.readTree(actual))).isFalse();
    }
    @Test void normalAdoptionDispatchIsSkippedOnlyWhenLocalBootstrapClassifiesTheExactFreshAssistant() {
        var runtime = mock(ManagedAssistantRuntime.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(runtime, "properties", settings);
        ReflectionTestUtils.setField(runtime, "localBootstrap", provider(service));
        assertThat(runtime.matches(brain)).isFalse();
        var adopted = new DeploymentProviderResourceHandleEntity(); adopted.setResourceKind(PreservedExternalBindingKinds.MANAGED_ASSISTANT);
        when(handles.findByDeploymentIdOrderByUpdatedAtDesc(brain.getId())).thenReturn(List.of(adopted));
        assertThat(runtime.matches(brain)).isTrue();
    }
    @Test void invalidCallbackUrlsAreRejectedBeforeCreatingAnyOwnerOrDraft() {
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        for (String url : List.of("", "http://localhost:8080", "http://user@platform-api:8080", "http://platform-api:8080/other",
            "http://platform-api:8080?override=1"))
            assertThatThrownBy(() -> create(InstallationProperties.Mode.SELF_HOSTED, url)
                .install(new SelfHostedManagedAssistantBootstrap.Install(release.getTargetProfileId()))).hasMessageContaining("CONTRACT_CHANGED");
        verifyNoInteractions(deploymentService, managedRuntime, secrets);
    }
    void ownedKey(String scope, String owner, String binding, boolean fallback) {
        var summary = new DeploymentSecretResolutionSummary(brain.getId(), "OPENAI_API_KEY", "OpenAI", false, true,
            binding, scope, owner, "LOCAL_COMPANY_KEY", null, fallback, "PRESENT", "Present");
        when(providerSecrets.resolve(brain.getId(), "OPENAI_API_KEY", null))
            .thenReturn(new DeploymentProviderSecretResolutionService.ResolvedSecretValue(summary, "company-key-fixture", null));
    }
    SelfHostedManagedAssistantBootstrap create(InstallationProperties.Mode mode, String url) {
        return new SelfHostedManagedAssistantBootstrap(new InstallationProperties(mode), settings, handles, deployments, targets,
            provider(deploymentService), provider(managedRuntime), template, secrets, providerSecrets, audit, mapper, url);
    }
    @SuppressWarnings("unchecked") static <T> ObjectProvider<T> provider(T instance) {
        var provider = (ObjectProvider<T>) mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(instance); when(provider.getIfAvailable()).thenReturn(instance); return provider;
    }
}
