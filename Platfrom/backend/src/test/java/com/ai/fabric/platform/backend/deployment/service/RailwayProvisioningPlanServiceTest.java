package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.config.PlatformDeliveryProperties;
import com.ai.fabric.platform.backend.config.PlatformProvisioningProperties;
import com.ai.fabric.platform.backend.config.PlatformVectorizationProperties;
import com.ai.fabric.platform.backend.config.PlatformVectorizationRunnerProvisioningProperties;
import com.ai.fabric.platform.backend.deployment.dependency.ManagedDependencyLifecycleService;
import com.ai.fabric.platform.backend.deployment.dependency.ManagedDependencyRuntimeEnvironmentResolver;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.model.DeploymentArtifactBundleSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningPlanSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningStepSummary;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceFixtures;
import com.ai.fabric.platform.backend.productservice.entity.PlatformManagedProductServiceEntity;
import com.ai.fabric.platform.backend.productservice.repository.PlatformManagedProductServiceRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.shopify.entity.ShopifyStoreConnectionEntity;
import com.ai.fabric.platform.backend.shopify.repository.ShopifyStoreConnectionRepository;
import com.ai.fabric.platform.backend.vectorization.entity.VectorizationPlanEntity;
import com.ai.fabric.platform.backend.vectorization.repository.VectorizationPlanRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RailwayProvisioningPlanServiceTest {

    @Test
    void workerCommandsReachTheRuntimeCeilingButNotTheManagerOrOrdinaryChat() throws Exception {
        var version = version();
        com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBindingTest.configurePublishedWorker(version);
        var mapper = new ObjectMapper();
        var behavior = mapper.readTree(version.getBehaviorConfigJson());
        var compiled = behavior.at("/workflowAssistance/compiled");
        assertThat(compiled.at("/profiles/0/allowedActions")).isEmpty();
        assertThat(compiled.at("/profiles/1/allowedActions")).hasSize(5);
        var pins = compiled.path("workerActionPins").properties().stream()
            .map(Map.Entry::getKey).collect(Collectors.toSet());
        assertThat(pins).hasSize(4);
        var actions = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(version.getActionsConfigJson());
        actions.withArray("actions").addObject().put("name", "unrelated_business_action")
            .put("accessMode", "WRITE_ONLY").put("enabled", true);
        version.setActionsConfigJson(actions.toString());

        var service = executorOverridePlanService();
        var env = envMap(service.buildPlan(deployment(), version, null, "stage", "a".repeat(64)).services().runtime().env());
        var expected = new java.util.HashSet<>(pins);
        expected.add("worker_record_proposal");
        assertThat(env.get("AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS").split(","))
            .containsExactlyInAnyOrderElementsOf(expected);
        for (String command : pins) {
            assertThat(env.getOrDefault("LOOMAI_RUNTIME_READ_ACTION_RESOLUTION_ALLOWED_ACTIONS", ""))
                .doesNotContain(command);
        }
        ((com.fasterxml.jackson.databind.node.ObjectNode) behavior.path("workflowAssistance")).put("enabled", false);
        version.setBehaviorConfigJson(behavior.toString());
        assertThat(envMap(service.buildPlan(deployment(), version, null, "stage", "a".repeat(64)).services().runtime().env()))
            .doesNotContainKey("AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS");
    }

    @Test
    void tasksInjectPublishedResourcesWithoutChangingChatOrAddingStateInfrastructure() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), mapper);
        var compiler = new com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler(mapper);
        var behavior = compiler.compileBehavior(com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskFixtures.behavior(mapper), null);
        var version = version(); version.setBehaviorConfigJson(behavior.toString());
        var plan = service.buildPlan(deployment(), version);
        var env = envMap(plan.services().runtime().env());
        assertThat(java.util.Base64.getDecoder().decode(env.get("LOOMAI_MANAGED_TASKS_BUNDLE_BASE64")))
            .isEqualTo(mapper.writeValueAsBytes(behavior.at("/managedTasks/compiled")));
        assertThat(env).containsEntry("LOOMAI_MANAGED_TASKS_BUNDLE_HASH", behavior.at("/managedTasks/contentHash").asText())
            .containsEntry("AI_EXECUTION_MANIFESTS_ENABLED", "true")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_ENABLED", "false")
            .containsEntry("LOOMAI_SMART_BRAIN_ENABLED", "false")
            .containsEntry("AI_EXECUTION_OUTPUT_FINALIZATION_MAX_ATTEMPTS", "1");
        assertThat(env).doesNotContainKeys("AI_EXECUTION_ASYNC_REPOSITORY", "AI_EXECUTION_ASYNC_ENCRYPTION_SECRET");
        var disabledBehavior = behavior.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) disabledBehavior.path("managedTasks")).put("enabled", false);
        version.setBehaviorConfigJson(disabledBehavior.toString());
        var disabled = envMap(service.buildPlan(deployment(), version).services().runtime().env());
        assertThat(disabled).containsEntry("LOOMAI_MANAGED_TASKS_BUNDLE_BASE64", "").containsEntry("LOOMAI_MANAGED_TASKS_BUNDLE_HASH", "");
        ((com.fasterxml.jackson.databind.node.ObjectNode) behavior.at("/managedTasks/compiled/tasks/0")).put("specialistRef", "foreign@1");
        version.setBehaviorConfigJson(behavior.toString());
        assertThatThrownBy(() -> service.buildPlan(deployment(), version)).hasMessageContaining("hash");
    }

    @Test
    void backgroundTasksUseTheChatDatabaseAndNeverGrantBrowserExecution() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), mapper);
        var version = version();
        when(artifacts.workflowAssistanceArtifactUrl(version)).thenReturn("https://platform.example/workflow");
        var settings = mapper.readTree("""
            {"type":"CONVERSATIONAL","schemaVersion":"loomai-deployment-behavior-v1","contractVersion":1,
             "workflowAssistance":{"enabled":true,"entryPoint":"APPLICATION_TASK",
            "profiles":[{"id":"review","name":"Review","purpose":"Review items","instructions":"Check the catalogue.",
            "readActions":["read_catalogue"],"writeActions":[]}],"taskBindings":[{"task":"REVIEW","profileId":"review"}],
            "defaultProfileId":"review","policy":{"maxActionSteps":6,"maxWriteSteps":0,"maxModelCalls":8,"maxCorrections":2,"deadlineSeconds":45},
            "goal":{"enabled":true,"maxElapsedSeconds":600,"continuationDelaySeconds":1,"maxConsecutiveNoProgress":8,"maxConsecutivePlannerFailures":4}}}
            """);
        var behavior = new com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler(mapper)
            .compileBehavior(settings, new com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler.Authority(
                Map.of("read_catalogue", Set.of("items:read")), Set.of(), Map.of()));
        version.setBehaviorConfigJson(behavior.toString());
        var env = envMap(service.buildPlan(deployment(), version).services().runtime().env());
        assertThat(env).containsEntry("LOOMAI_CONVERSATION_CONTROL_ENABLED", "true")
            .containsEntry("AI_EXECUTION_ASYNC_REPOSITORY", "JDBC")
            .containsEntry("AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA", "false")
            .containsEntry("AI_EXECUTION_ASYNC_ENCRYPTION_SECRET", "${secret:" + DeploymentExecutionSecretService.smartBrainJobEncryptionSecretName("dep-123") + "}")
            .containsEntry("AI_EXECUTION_ASYNC_FINGERPRINT_SECRET", "${secret:" + DeploymentExecutionSecretService.smartBrainJobFingerprintSecretName("dep-123") + "}")
            .containsEntry("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH", behavior.at("/workflowAssistance/contentHash").asText())
            .doesNotContainKeys("AI_EXECUTION_ASYNC_DATASOURCE_URL", "LOOMAI_CONFIGURATION_ASSISTANT_ENABLED");
        assertThat(env.getOrDefault("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES", ""))
            .doesNotContain("workflow:execute", "chat:messages");
    }

    @Test
    void canonicalConversationFoundationDoesNotEnableOrRequireAHumanChannel() {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), new ObjectMapper());
        var version = version();
        version.setProviderConfigJson("{\"canonicalConversationsEnabled\":true}");
        var env = envMap(service.buildPlan(deployment(), version).services().runtime().env());
        assertThat(env).containsEntry("LOOMAI_CONVERSATION_CONTROL_ENABLED", "true")
            .containsEntry("LOOMAI_CONVERSATION_HANDOVER_ENABLED", "false")
            .containsEntry("LOOMAI_CONVERSATION_CONTROL_ENCRYPTION_SECRET", "${secret:" + DeploymentExecutionSecretService.conversationHandoverEncryptionSecretName("dep-123") + "}")
            .containsEntry("LOOMAI_CONVERSATION_CONTROL_FINGERPRINT_SECRET", "${secret:" + DeploymentExecutionSecretService.conversationControlFingerprintSecretName("dep-123") + "}");
        assertThat(env).doesNotContainKey("LOOMAI_CONVERSATION_HANDOVER_CHANNEL_BINDING_ID");
        assertThat(env.get("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES"))
            .contains("chat:messages", "chat:handover:read").doesNotContain("chat:handover:request", "chat:handover:control");
    }

    @Test
    void autonomousConversationUsesTheSameRuntimeAndNormalConversationAuthority() {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), new ObjectMapper());
        var version = version();
        version.setProviderConfigJson("{\"conversationalAutonomy\":{\"enabled\":true,\"maxWritesPerSegment\":0}}");
        var env = envMap(service.buildPlan(deployment(), version).services().runtime().env());
        assertThat(env).containsEntry("AI_ORCHESTRATION_AUTONOMY_ENABLED", "true")
            .containsEntry("AI_ORCHESTRATION_AUTONOMY_MAX_WRITES_PER_SEGMENT", "0")
            .containsEntry("LOOMAI_CONVERSATION_CONTROL_ENABLED", "true")
            .containsEntry("LOOMAI_CONVERSATION_HANDOVER_ENABLED", "false");
        assertThat(env.get("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ANONYMOUS_GRANTED_SCOPES"))
            .contains("chat:messages").doesNotContain("configuration:author");
        assertThat(env).doesNotContainKey("LOOMAI_AUTHORING_PLATFORM_URL")
            .containsEntry("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64", "");
    }

    @Test
    void specialistAssistanceUsesExactPublicationBytesAndExistingRuntimeWithoutRebuild() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), mapper);
        var version = version();
        var behavior = new SpecialistAssistanceCompiler(mapper).compileBehavior(
            SpecialistAssistanceFixtures.behavior(mapper), SpecialistAssistanceFixtures.authority());
        version.setBehaviorConfigJson(behavior.toString());
        version.setActionsConfigJson("""
            {"actions":[
              {"name":"get_account_status","accessMode":"READ","groundingEligible":true,"readActionResolutionEligible":true},
              {"name":"other_installed_read","accessMode":"READ","groundingEligible":true,"readActionResolutionEligible":true}
            ]}
            """);
        var plan = service.buildPlan(deployment(), version);
        var env = envMap(plan.services().runtime().env());
        byte[] bundle = java.util.Base64.getDecoder().decode(env.get("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_BASE64"));
        assertThat(bundle).isEqualTo(mapper.writeValueAsBytes(behavior.at("/specialistAssistance/compiled")));
        assertThat(env).containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_HASH", behavior.at("/specialistAssistance/contentHash").asText())
            .containsEntry("AI_EXECUTION_MANIFESTS_ENABLED", "true")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_ENABLED", "true")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_DURABLE_ENABLED", "true")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_MAX_MANAGER_DECISIONS", "4")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_MAX_DURATION", "PT75S")
            .containsEntry("AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS", "get_account_status")
            .containsEntry("LOOMAI_RUNTIME_READ_ACTION_RESOLUTION_ALLOWED_ACTIONS", "consult_specialist,get_account_status,other_installed_read")
            .containsEntry("AI_EXECUTION_CAPABILITIES_REGISTERED_VECTOR_SPACES", "document,product-guide")
            .containsEntry("AI_EXECUTION_MANIFEST_LOCATIONS", "classpath:ai-specialists/deployment-knowledge-specialist.yml");
        assertThat(plan.services().runtime().dockerfilePath()).isEqualTo("ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile");
        assertThat(env.keySet()).noneMatch(key -> key.contains("AUTH") && key.contains("SCOPES"));
        ((com.fasterxml.jackson.databind.node.ObjectNode) behavior.at("/specialistAssistance/compiled/invocations/0")).put("targetRef", "outside@1");
        version.setBehaviorConfigJson(behavior.toString());
        assertThatThrownBy(() -> service.buildPlan(deployment(), version)).hasMessageContaining("hash mismatch");
    }

    @Test
    void largeSpecialistBundleUsesSignedVersionArtifactAndDisabledConfigurationClearsBothTransports() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        when(artifacts.specialistAssistanceArtifactUrl(org.mockito.ArgumentMatchers.any()))
            .thenReturn("https://platform.example/specialist-assistance.json?sig=synthetic");
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), mapper);
        var behavior = SpecialistAssistanceFixtures.behavior(mapper);
        for (var area : behavior.at("/specialistAssistance/areas")) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) area).put("instructions", "Approved instruction. ".repeat(180));
        }
        behavior = new SpecialistAssistanceCompiler(mapper).compileBehavior(behavior, SpecialistAssistanceFixtures.authority());
        assertThat(com.ai.fabric.platform.backend.deployment.specialist.SpecialistBundleDelivery.requiresArtifact(behavior, mapper)).isTrue();
        var version = version(); version.setBehaviorConfigJson(behavior.toString());
        var env = envMap(service.buildPlan(deployment(), version).services().runtime().env());
        assertThat(env).containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_BASE64", "")
            .containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_URL", "https://platform.example/specialist-assistance.json?sig=synthetic")
            .containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_HASH", behavior.at("/specialistAssistance/contentHash").asText());
        version.setBehaviorConfigJson(new com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService(mapper)
            .defaultConfig("CONVERSATIONAL").toString());
        assertThat(envMap(service.buildPlan(deployment(), version).services().runtime().env()))
            .containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_BASE64", "")
            .containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_URL", "")
            .containsEntry("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_HASH", "");
    }

    @Test
    void ticketOnlyActionsReceiveTargetScopedManagedConnectorEnvironmentWithoutHumanChannel() {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), mapper);
        var tickets = mock(com.ai.fabric.platform.backend.desk.DeskSupportTicketConfiguration.class);
        ReflectionTestUtils.setField(service, "deskSupportTicketConfiguration", tickets);
        var deployment = deployment(); var version = version();
        version.setActionsConfigJson("""
            {"actions":[{"route":{"url":"${MANAGED_DESK_TICKET_COMMANDS_URL}",
             "headers":{"X-LoomAI-Ticket-Connector-Key":"${MANAGED_DESK_TICKET_CONNECTOR_KEY}"}}}]}
            """);
        when(tickets.connectorEnvironment(deployment, version, "production")).thenReturn(Map.of(
            "MANAGED_DESK_TICKET_COMMANDS_URL", "https://desk.example/api/desk/integrations/v1/spaces/desk-owned/server-ticket-commands",
            "MANAGED_DESK_TICKET_CONNECTOR_KEY", "${secret:MANAGED_TICKET_KEY_OWNED}"));
        String published = version.getActionsConfigJson();
        var plan = service.buildPlan(deployment, version, null, "production");
        assertThat(envMap(plan.services().restConnector().env()))
            .containsEntry("MANAGED_DESK_TICKET_COMMANDS_URL", "https://desk.example/api/desk/integrations/v1/spaces/desk-owned/server-ticket-commands")
            .containsEntry("MANAGED_DESK_TICKET_CONNECTOR_KEY", "${secret:MANAGED_TICKET_KEY_OWNED}")
            .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED", "false");
        assertThat(envMap(plan.services().runtime().env())).doesNotContainKeys(
            "MANAGED_DESK_TICKET_COMMANDS_URL", "MANAGED_DESK_TICKET_CONNECTOR_KEY");
        assertThat(plan.services().restConnector().env().stream()
            .filter(env -> env.key().equals("MANAGED_DESK_TICKET_CONNECTOR_KEY")).count()).isEqualTo(1);
        assertThat(version.getActionsConfigJson()).isEqualTo(published);
        org.mockito.Mockito.verify(tickets).connectorEnvironment(deployment, version, "production");
    }

    @Test
    void deskUsesTargetRegisteredSecretsBeforeCoolifyResolutionAndNeverPromotesStageCredentials() {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var mapper = new ObjectMapper();
        var secretService = mock(PlatformSecretService.class);
        when(secretService.isSecretPresent("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY")).thenReturn(true);
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), secretService, mapper);
        var bindings = mock(com.ai.fabric.platform.backend.desk.DeskBindingRepository.class);
        var targets = mock(com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository.class);
        var desk = mock(com.ai.fabric.platform.backend.desk.DeskServiceClient.class);
        var resolver = new com.ai.fabric.platform.backend.desk.DeskTargetConfigurationResolver(bindings, targets, desk);
        ReflectionTestUtils.setField(service, "deskTargetConfigurationResolver", resolver);
        var deployment = deployment();
        var version = version(); version.setDeploymentId(deployment.getId());
        var security = mapper.createObjectNode().put("externalIdentityBrokerEnabled", true)
            .put("externalIdentityProvider", "SUPABASE").put("externalIdentityIssuer", "https://identity.example/auth/v1")
            .put("externalIdentityJwkSetUri", "https://identity.example/auth/v1/.well-known/jwks.json")
            .put("externalIdentityAudience", "authenticated").put("corsAllowedOrigins", "https://workspace.example");
        String identityScopes = "chat:query,chat:conversations,chat:handover:request,vector:document,acme:support:read,specialist:assist-area-example@1";
        security.put("externalIdentityGrantedScopes", identityScopes);
        security.put("externalIdentityRequireVerifiedEmail", true).put("externalIdentitySupabasePublicKey", "sb_publishable_fixture");
        version.setSecurityConfigJson(security.toString());
        var behavior = mapper.createObjectNode().put("type", "CONVERSATIONAL").put("schemaVersion", "loomai-deployment-behavior-v1").put("contractVersion", 1);
        behavior.putArray("executionExtensions").add("CONVERSATION_HANDOVER");
        var handover = behavior.putObject("conversationHandover").put("enabled", true)
            .put("marketplacePluginId", "mkp-integration-loomai-desk").put("channelBindingId", "${MANAGED_DESK_BINDING_ID}");
        handover.putObject("intake").put("anonymousAllowed", true).putArray("fields");
        handover.putObject("channel").put("bindingId", "${MANAGED_DESK_BINDING_ID}")
            .put("providerBaseUrl", "${MANAGED_DESK_PROVIDER_BASE_URL}").put("operatorConsoleUrl", "${MANAGED_DESK_OPERATOR_CONSOLE_URL}")
            .put("providerApiKeySecretRef", "MANAGED_DESK_PROVIDER_API_KEY")
            .put("runtimeCallbackSigningSecretRef", "MANAGED_DESK_RUNTIME_CALLBACK_SIGNING_SECRET")
            .put("providerWebhookSigningSecretRef", "MANAGED_DESK_PROVIDER_WEBHOOK_SIGNING_SECRET");
        version.setBehaviorConfigJson(behavior.toString());
        String published = version.getBehaviorConfigJson();
        for (String targetId : java.util.List.of("staging", "production")) {
            var binding = new com.ai.fabric.platform.backend.desk.DeskBindingEntity();
            binding.setId("desk-" + targetId); binding.setDeploymentId(deployment.getId()); binding.setCustomerId(deployment.getCustomerId());
            binding.setTenantId(deployment.getTenantId()); binding.setTargetProfileId(targetId); binding.setStatus("ENABLED");
            binding.setProviderKeyRef("MANAGED_DESK_PROVIDER_" + targetId.toUpperCase());
            binding.setCallbackKeyRef("MANAGED_DESK_CALLBACK_" + targetId.toUpperCase());
            binding.setRuntimeCallbackKeyRef("MANAGED_DESK_RUNTIME_" + targetId.toUpperCase());
            when(bindings.findByDeploymentIdAndTargetProfileId(deployment.getId(), targetId)).thenReturn(java.util.Optional.of(binding));
            var target = new com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity();
            target.setId(targetId); target.setActive(true); target.setEnvironmentName(targetId);
            when(targets.findById(targetId)).thenReturn(java.util.Optional.of(target));
            when(desk.connection(targetId)).thenReturn(new com.ai.fabric.platform.backend.desk.DeskServiceClient.Connection("https://desk-" + targetId + ".example", "service-key"));
            var plan = service.buildPlan(deployment, version, null, targetId);
            assertThat(envMap(plan.services().runtime().env()))
                .containsEntry("AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_SUPABASE_PUBLIC_KEY", "sb_publishable_fixture")
                .containsEntry("AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_GRANTED_SCOPES", identityScopes)
                .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_DEFAULT_SCOPES", identityScopes)
                .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES", identityScopes)
                .containsEntry("LOOMAI_CONVERSATION_HANDOVER_CHANNEL_BINDING_ID", "desk-" + targetId)
                .containsEntry("LOOMAI_CONVERSATION_HANDOVER_DISPATCH_MAX_ATTEMPTS", "8")
                .containsEntry("LOOMAI_CONVERSATION_HANDOVER_CALLBACK_SIGNING_SECRET", "${secret:" + binding.getRuntimeCallbackKeyRef() + "}");
            assertThat(envMap(plan.services().runtime().env()).get("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ANONYMOUS_GRANTED_SCOPES"))
                .doesNotContain("vector:", "specialist:", "acme:", "support:diagnostics:");
            assertThat(plan.services().runtime().env().stream()
                .filter(value -> "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES".equals(value.key())).count()).isEqualTo(1);
            var connector = envMap(plan.services().restConnector().env());
            assertThat(connector).containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_BINDING_ID", "desk-" + targetId)
                .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_BASE_URL", "https://desk-" + targetId + ".example")
                .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_API_KEY", "${secret:" + binding.getProviderKeyRef() + "}")
                .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_ADDITIONAL_RETRYABLE_PROVIDER_HTTP_STATUSES", "404")
                .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_WEBHOOK_SIGNING_SECRET", "${secret:" + binding.getCallbackKeyRef() + "}");
            String other = "staging".equals(targetId) ? "production" : "staging";
            assertThat(connector.values()).noneMatch(value -> value.contains("desk-" + other) || value.contains("_" + other.toUpperCase()));
        }
        assertThat(version.getBehaviorConfigJson()).isEqualTo(published);
        org.mockito.Mockito.verify(secretService, org.mockito.Mockito.never()).resolveSecret("MANAGED_DESK_PROVIDER_API_KEY");
        assertThatThrownBy(() -> service.buildPlan(deployment, version, null, "new-target"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class).hasMessageContaining("Desk target is unavailable");
    }

    @Test
    void conversationalExecutorHasExplicitConfigurableProviderScorePolicy() {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), mock(PlatformSecretService.class), new ObjectMapper());
        var plan = service.buildPlan(deployment(), version(), null, "target-staging");
        assertThat(envMap(plan.services().runtime().env())).containsEntry(
            "AI_ORCHESTRATION_MODES_EXECUTOR_RAG_SIMILARITY_THRESHOLD", "0.5");
        ReflectionTestUtils.setField(service, "executorRagSimilarityThreshold", 0.7);
        assertThat(envMap(service.buildPlan(deployment(), version(), null, "target-staging").services().runtime().env()))
            .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_RAG_SIMILARITY_THRESHOLD", "0.7");
        for (double invalid : new double[] { -0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY }) {
            ReflectionTestUtils.setField(service, "executorRagSimilarityThreshold", invalid);
            assertThatThrownBy(() -> service.buildPlan(deployment(), version(), null, "target-staging"))
                .hasMessage("EXECUTOR_RAG_SIMILARITY_THRESHOLD_INVALID");
        }
    }

    @Test
    void requiredTokenBindingProjectsOnlyTargetTokenReferenceAndRejectsInvalidResolution() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var secrets = mock(PlatformSecretService.class);
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), secrets, mapper);
        var version = version();
        version.setProviderConfigJson("""
            {"vectorStrategy":"milvus","vectorProvisioningMode":"EXTERNAL_EXISTING","vectorStoragePosture":"SHARED",
             "milvusAuthenticationType":"TOKEN","milvusExternalBindingRequired":true}
            """);
        var binding = mock(DeploymentExistingVectorBindingService.class);
        ReflectionTestUtils.setField(service, "existingVectorBindings", binding);
        var dep = deployment();
        var effective = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(version.getProviderConfigJson());
        effective.put("milvusHost", "fake.cluster.zillizcloud.com").put("milvusPort", 443).put("milvusSecure", true)
            .put("milvusRuntimeTokenSecretName", "MANAGED_EXTERNAL_VECTOR_TOKEN_FAKE_TARGET");
        when(binding.resolve(org.mockito.ArgumentMatchers.eq(dep), org.mockito.ArgumentMatchers.eq(version),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("target-staging"))).thenReturn(effective);
        var plan = service.buildPlan(dep, version, null, "target-staging");
        var env = envMap(plan.services().runtime().env());
        assertThat(env).containsEntry("AI_PROVIDERS_MILVUS_TOKEN", "${secret:MANAGED_EXTERNAL_VECTOR_TOKEN_FAKE_TARGET}")
            .doesNotContainKeys("AI_PROVIDERS_MILVUS_USERNAME", "AI_PROVIDERS_MILVUS_PASSWORD");
        org.mockito.Mockito.verify(secrets, org.mockito.Mockito.never()).resolveSecret("MILVUS_TOKEN");
        org.mockito.Mockito.verify(secrets, org.mockito.Mockito.never()).resolveSecret("MANAGED_EXTERNAL_VECTOR_TOKEN_FAKE_TARGET");
        org.mockito.Mockito.clearInvocations(artifacts);
        effective.remove("milvusRuntimeTokenSecretName");
        assertThatThrownBy(() -> service.buildPlan(dep, version, null, "target-staging"))
            .hasMessage("MILVUS_TOKEN_SECRET_REFERENCE_REQUIRED");
        effective.put("milvusRuntimeTokenSecretName", "MILVUS_TOKEN");
        assertThatThrownBy(() -> service.buildPlan(dep, version, null, "target-staging"))
            .hasMessage("EXTERNAL_VECTOR_SECRET_SCOPE_CHANGED");
        effective.put("milvusRuntimeTokenSecretName", "MANAGED_EXTERNAL_VECTOR_TOKEN_FAKE_TARGET")
            .put("milvusRuntimePasswordSecretName", "FAKE_PASSWORD_REF");
        assertThatThrownBy(() -> service.buildPlan(dep, version, null, "target-staging"))
            .hasMessage("MILVUS_AUTHENTICATION_MIXED_MODE");
        effective.remove("milvusRuntimePasswordSecretName");
        effective.put("milvusAuthenticationType", "USERNAME_PASSWORD");
        assertThatThrownBy(() -> service.buildPlan(dep, version, null, "target-staging"))
            .hasMessage("EXTERNAL_VECTOR_AUTHENTICATION_TYPE_CHANGED");
        org.mockito.Mockito.verifyNoInteractions(artifacts);
    }

    @Test
    void invalidMilvusAuthenticationFailsBeforeBindingOrArtifactGeneration() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        var secrets = mock(PlatformSecretService.class);
        var binding = mock(DeploymentExistingVectorBindingService.class);
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), secrets, new ObjectMapper());
        ReflectionTestUtils.setField(service, "existingVectorBindings", binding);
        var version = version();
        for (String fields : java.util.List.of(
            "\"milvusAuthenticationType\":\"INVALID_FAKE\"",
            "\"milvusAuthenticationType\":\"TOKEN\",\"milvusRuntimeUsernameSecretName\":\"FAKE_REF\"",
            "\"milvusAuthenticationType\":\"TOKEN\",\"milvusToken\":\"fake-raw-credential\"")) {
            version.setProviderConfigJson("{\"vectorStrategy\":\"milvus\",\"milvusExternalBindingRequired\":true,"
                + "\"vectorProvisioningMode\":\"EXTERNAL_EXISTING\",\"vectorStoragePosture\":\"SHARED\"," + fields + "}");
            assertThatThrownBy(() -> service.buildPlan(deployment(), version, null, "target-staging"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("fake-raw-credential");
        }
        org.mockito.Mockito.verifyNoInteractions(artifacts, binding, secrets);
    }

    @Test
    void unboundTokenCannotSelectManagementOrCrossCustomerSecretReferences() {
        var artifacts = mock(DeploymentArtifactService.class);
        var secrets = mock(PlatformSecretService.class);
        var binding = mock(DeploymentExistingVectorBindingService.class);
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", false, Duration.ofDays(1)),
            artifacts, new DeploymentSourceResolver(properties()), secrets, new ObjectMapper());
        ReflectionTestUtils.setField(service, "existingVectorBindings", binding);
        var version = version();
        for (String ref : java.util.List.of("ZILLIZ_CLOUD_API_KEY", "MANAGED_EXTERNAL_VECTOR_TOKEN_OTHER_CUSTOMER")) {
            version.setProviderConfigJson("""
                {"vectorStrategy":"milvus","milvusAuthenticationType":"TOKEN",
                 "vectorProvisioningMode":"EXTERNAL_EXISTING","vectorStoragePosture":"SHARED",
                 "milvusRuntimeTokenSecretName":"%s"}
                """.formatted(ref));
            assertThatThrownBy(() -> service.buildPlan(deployment(), version, null, "target-staging"))
                .hasMessage("MILVUS_TOKEN_EXTERNAL_BINDING_REQUIRED");
        }
        org.mockito.Mockito.verifyNoInteractions(artifacts, secrets, binding);
    }

    @Test
    void explicitExternalBindingIsRequiredBeforePlanGenerationAndCannotUseGlobalMilvusSecrets() throws Exception {
        var artifacts = mock(DeploymentArtifactService.class);
        when(artifacts.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(new DeploymentArtifactBundleSummary(
            "dep-123", "ver-123", "v1", "hash-123", "https://platform.example/actions", "https://platform.example/entities",
            "https://platform.example/routing", "https://platform.example/prompts", "https://platform.example/manifest"));
        var secrets = mock(PlatformSecretService.class);
        when(secrets.isSecretPresent("MILVUS_USERNAME")).thenReturn(true);
        when(secrets.isSecretPresent("MILVUS_PASSWORD")).thenReturn(true);
        var mapper = new ObjectMapper();
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifacts, new DeploymentSourceResolver(properties()), secrets, mapper);
        var version = version();
        version.setProviderConfigJson("""
            {"llmProvider":"openai","embeddingProvider":"openai","vectorStrategy":"milvus",
             "vectorProvisioningMode":"EXTERNAL_EXISTING","vectorStoragePosture":"SHARED",
             "milvusExternalBindingRequired":true}
            """);
        assertThatThrownBy(() -> service.buildPlan(deployment(), version, null, "target-staging"))
            .hasMessageContaining("EXTERNAL_VECTOR_BINDING_SERVICE_REQUIRED");
        var immutable = mapper.readTree(version.getProviderConfigJson());
        var stripped = (com.fasterxml.jackson.databind.node.ObjectNode) immutable.deepCopy();
        stripped.remove("milvusExternalBindingRequired");
        assertThatThrownBy(() -> service.buildPlan(deployment(), version, stripped, "target-staging"))
            .hasMessageContaining("EXTERNAL_VECTOR_IMMUTABLE_CONFIG_OVERRIDE");
        var disabled = (com.fasterxml.jackson.databind.node.ObjectNode) immutable.deepCopy();
        disabled.put("milvusExternalBindingRequired", false);
        assertThatThrownBy(() -> service.buildPlan(deployment(), version, disabled, "target-staging"))
            .hasMessageContaining("EXTERNAL_VECTOR_IMMUTABLE_CONFIG_OVERRIDE");
        var binding = mock(DeploymentExistingVectorBindingService.class);
        ReflectionTestUtils.setField(service, "existingVectorBindings", binding);
        var dep = deployment();
        JsonNode effective = mapper.readTree(version.getProviderConfigJson());
        ((com.fasterxml.jackson.databind.node.ObjectNode) effective).put("milvusHost", "cluster.zillizcloud.com")
            .put("milvusPort", 443).put("milvusSecure", true).put("milvusDatabaseName", "default")
            .put("milvusRuntimeUsernameSecretName", "MANAGED_EXTERNAL_VECTOR_USERNAME_TARGET")
            .put("milvusRuntimePasswordSecretName", "MANAGED_EXTERNAL_VECTOR_PASSWORD_TARGET");
        when(binding.resolve(org.mockito.ArgumentMatchers.eq(dep), org.mockito.ArgumentMatchers.eq(version),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("target-staging"))).thenReturn(effective);
        var env = envMap(service.buildPlan(dep, version, null, "target-staging").services().runtime().env());
        assertThat(env).containsEntry("AI_PROVIDERS_MILVUS_HOST", "cluster.zillizcloud.com")
            .doesNotContainKey("AI_PROVIDERS_MILVUS_TOKEN")
            .containsEntry("AI_PROVIDERS_MILVUS_DATABASE_NAME", "default")
            .containsEntry("AI_PROVIDERS_MILVUS_USERNAME", "${secret:MANAGED_EXTERNAL_VECTOR_USERNAME_TARGET}")
            .containsEntry("AI_PROVIDERS_MILVUS_PASSWORD", "${secret:MANAGED_EXTERNAL_VECTOR_PASSWORD_TARGET}");
        assertThat(env.get("AI_PROVIDERS_MILVUS_COLLECTION_PREFIX")).contains("customer_default__tenant_default__").endsWith("__");
        org.mockito.Mockito.verify(secrets, org.mockito.Mockito.never()).resolveSecret("MILVUS_USERNAME");
        org.mockito.Mockito.verify(secrets, org.mockito.Mockito.never()).resolveSecret("MILVUS_PASSWORD");
    }

    @Test
    void buildPlanAddsPrivateVectorizationRunnerServiceWhenManagedRunnerModeIsActive() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        VectorizationPlanRepository vectorizationPlanRepository = mock(VectorizationPlanRepository.class);
        VectorizationPlanEntity planEntity = new VectorizationPlanEntity();
        planEntity.setId("vpl-123");
        planEntity.setDeploymentId("dep-123");
        planEntity.setRunnerMode("PLATFORM_MANAGED_AUTO");
        when(vectorizationPlanRepository.findByDeploymentId("dep-123")).thenReturn(java.util.Optional.of(planEntity));

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            new PlatformVectorizationProperties(
                Duration.ofDays(7),
                Duration.ofDays(365),
                Duration.ofDays(30),
                Duration.ofHours(6),
                Duration.ofMinutes(15),
                100,
                "2026.04.05",
                "2026.04"
            ),
            new PlatformVectorizationRunnerProvisioningProperties(
                "ai-fabric-product/ai-fabric-vectorization-runner",
                "ai-fabric-product/ai-fabric-vectorization-runner/deploy/railway/Dockerfile",
                "vectorization-runner",
                Duration.ofSeconds(10),
                Duration.ofMinutes(5)
            ),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            vectorizationPlanRepository,
            new ObjectMapper()
        );

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version());

        assertThat(plan.services().vectorizationRunner()).isNotNull();
        assertThat(plan.services().vectorizationRunner().serviceName()).isEqualTo("vectorization-runner-dep-123");
        assertThat(plan.services().vectorizationRunner().dockerfilePath())
            .isEqualTo("ai-fabric-product/ai-fabric-vectorization-runner/deploy/railway/Dockerfile");
        Map<String, String> runnerEnv = envMap(plan.services().vectorizationRunner().env());
        assertThat(runnerEnv)
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_PLATFORM_BASE_URL", "https://platform.example")
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_RUNNER_INSTANCE_ID", "vectorization-runner-dep-123")
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_DEPLOYMENT_ID", "dep-123")
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_PRODUCT_VERSION", "2026.04.05")
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_COMPATIBILITY_VERSION", "2026.04")
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_REQUEST_TIMEOUT", "PT5M")
            .containsEntry("AI_FABRIC_VECTORIZATION_RUNNER_REGISTRATION_TOKEN", "${secret:MANAGED_VECTORIZATION_RUNNER_TOKEN_DEP_DEP_123}");
    }

    @Test
    void buildPlanAddsDedicatedEmbeddingWorkerWhenDeploymentRequestsDedicatedEmbeddingService() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            new PlatformVectorizationProperties(
                Duration.ofDays(7),
                Duration.ofDays(365),
                Duration.ofDays(30),
                Duration.ofHours(6),
                Duration.ofMinutes(15),
                100,
                "2026.04.05",
                "2026.04"
            ),
            new PlatformVectorizationRunnerProvisioningProperties(
                "ai-fabric-product/ai-fabric-vectorization-runner",
                "ai-fabric-product/ai-fabric-vectorization-runner/deploy/railway/Dockerfile",
                "vectorization-runner",
                Duration.ofSeconds(10),
                Duration.ofMinutes(5)
            ),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            mock(VectorizationPlanRepository.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "embeddingServiceMode": "DEPLOYMENT_DEDICATED_SERVICE",
              "embeddingManagedServiceRef": "dedicated-embedding-dep-123-install-1",
              "embeddingEndpointProfile": "dep-dep-123-embedding-worker",
              "openaiEmbeddingModel": "text-embedding-3-small"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);

        assertThat(plan.services().embeddingWorker()).isNotNull();
        assertThat(plan.services().embeddingWorker().serviceName()).isEqualTo("embedding-worker-dep-123");
        assertThat(plan.services().embeddingWorker().dockerfilePath())
            .isEqualTo("ai-fabric-product/ai-fabric-embedding-worker/deploy/railway/Dockerfile");
        Map<String, String> workerEnv = envMap(plan.services().embeddingWorker().env());
        assertThat(workerEnv)
            .containsEntry("AI_SERVICE_FEATURES_ENABLE_GENERATION", "false")
            .containsEntry("AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS", "true")
            .containsEntry("AI_PROVIDERS_EMBEDDING_PROVIDER", "onnx")
            .containsEntry("AI_PROVIDERS_ENABLE_FALLBACK", "false");
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_EMBEDDING_SERVICE_MODE", "DEPLOYMENT_DEDICATED_SERVICE")
            .containsEntry("AI_PROVIDERS_EMBEDDING_MANAGED_SERVICE_REF", "dedicated-embedding-dep-123-install-1")
            .containsEntry("AI_PROVIDERS_EMBEDDING_ENDPOINT_PROFILE", "dep-dep-123-embedding-worker");
    }

    @Test
    void buildPlanUsesRuntimeAndConnectorEnvKeysExpectedByServices() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        PlatformProvisioningProperties properties = new PlatformProvisioningProperties(
            "RAILWAY_API",
            "https://backboard.railway.com/graphql/v2",
            "token",
            "mahmoudashraf/AI-Fabric-Framework",
            "main",
            "dev",
            "workspace-123",
            "ai-infrastructure-module/ai-fabric-runtime",
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector",
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile",
            "runtime",
            "rest-connector",
            32,
            "https://ai-fabric.dev,http://localhost:8080",
            "https://*lovable*",
            true,
            false,
            60_000,
            Duration.ofSeconds(5),
            Duration.ofMinutes(10)
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties,
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setReindexRequired(true);
        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);

        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(plan.services().runtime().rootDir()).isNull();
        assertThat(plan.services().runtime().dockerfilePath())
            .isEqualTo("ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile");
        assertThat(plan.services().restConnector().rootDir()).isNull();
        assertThat(plan.services().restConnector().dockerfilePath())
            .isEqualTo("ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile");
        assertThat(plan.projectName()).isEqualTo("sample-commerce-dev-dev-123");
        assertThat(plan.artifactStrategy()).isEqualTo("SIGNED_REMOTE_CONFIG_BUNDLES");

        assertThat(runtimeEnv)
            .containsEntry("OPENAI_ENABLED", "true")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE", "VERIFIED_CONTEXT_REQUIRED")
            .containsEntry("AI_FABRIC_FRAMEWORK_VERSION", "0.8.41")
            .containsEntry("AI_EXECUTION_OUTPUT_FINALIZATION_MAX_ATTEMPTS", "1")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_ENABLED", "false")
            .containsEntry("AI_FABRIC_RUNTIME_REBUILD_INCOMPATIBLE_GENERATED_STATE", "true")
            .containsEntry("AI_ENTITY_CONFIG_CONTRACT_VERSION", "AI_ENTITY_CONFIG_V0_4")
            .containsEntry("AI_ENTITY_CONFIG_HASH", "entity-hash-123")
            .containsEntry("PLATFORM_DEPLOYMENT_VERSION_ID", "ver-123")
            .containsEntry("AI_PROMPTS_DEPLOYMENT_CONFIG_FILE", "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts")
            .containsEntry("CORS_ALLOWED_ORIGINS", "https://ai-fabric.dev,http://localhost:8080")
            .containsEntry("CORS_ALLOWED_ORIGIN_PATTERNS", "https://*lovable*")
            .containsEntry("CORS_ALLOW_CREDENTIALS", "true")
            .doesNotContainKey("AI_ENTITY_CONFIG_PATH");
        assertThat(runtimeEnv.get("AI_ACTIONS_CATALOG_PATH"))
            .startsWith("https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?")
            .contains("expires=")
            .contains("sig=");
        assertThat(runtimeEnv.get("AI_CONFIG_DEFAULT_FILE"))
            .startsWith("https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?")
            .contains("expires=")
            .contains("sig=");
        assertThat(runtimeEnv.get("AI_ENTITY_ARTIFACT_URL"))
            .isEqualTo(runtimeEnv.get("AI_CONFIG_DEFAULT_FILE"));

        assertThat(connectorEnv)
            .containsEntry("REST_CONNECTOR_RUNTIME_PROXY_ENABLED", "true")
            .containsEntry("REST_CONNECTOR_RUNTIME_PROXY_TIMEOUT_MS", "60000")
            .containsEntry("CORS_ALLOW_CREDENTIALS", "true")
            .doesNotContainKey("REST_CONNECTOR_ROUTING_CONFIG_PATH");
        assertThat(connectorEnv.get("REST_CONNECTOR_ROUTING_CONFIG_LOCATION"))
            .startsWith("https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?")
            .contains("expires=")
            .contains("sig=");
    }

    @Test
    void buildPlanAddsShopifyBridgeSharedSecretWhenDeploymentMapsToBridgeService() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        ShopifyStoreConnectionRepository storeRepository = mock(ShopifyStoreConnectionRepository.class);
        PlatformManagedProductServiceRepository productServiceRepository = mock(PlatformManagedProductServiceRepository.class);

        ShopifyStoreConnectionEntity store = new ShopifyStoreConnectionEntity();
        store.setDeploymentId("dep-123");
        store.setProductServiceId("ps-1");
        when(storeRepository.findByDeploymentId("dep-123")).thenReturn(Optional.of(store));
        when(productServiceRepository.findById("ps-1")).thenReturn(Optional.of(productService("ps-1")));

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        ReflectionTestUtils.setField(service, "shopifyStoreConnectionRepository", storeRepository);
        ReflectionTestUtils.setField(service, "platformManagedProductServiceRepository", productServiceRepository);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(connectorEnv)
            .containsEntry("SHOPIFY_BRIDGE_SHARED_SECRET", "${secret:SHOPIFY_BRIDGE_SHARED_SECRET_PROD}");
    }

    @Test
    void buildPlanUsesSecurityCorsOverridesWhenPresent() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setSecurityConfigJson("""
            {
              "authzMode": "REMOTE_HTTP",
              "adminApiKeyEnabled": true,
              "connectorApiKeyEnabled": true,
              "corsAllowedOrigins": "https://ai-fabric.dev,http://localhost:8080",
              "corsAllowedOriginPatterns": "https://*lovable*",
              "corsAllowCredentials": false
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(runtimeEnv)
            .containsEntry("CORS_ALLOWED_ORIGINS", "https://ai-fabric.dev,http://localhost:8080")
            .containsEntry("CORS_ALLOWED_ORIGIN_PATTERNS", "https://*lovable*")
            .containsEntry("CORS_ALLOW_CREDENTIALS", "false");
        assertThat(connectorEnv)
            .containsEntry("CORS_ALLOWED_ORIGINS", "https://ai-fabric.dev,http://localhost:8080")
            .containsEntry("CORS_ALLOWED_ORIGIN_PATTERNS", "https://*lovable*")
            .containsEntry("CORS_ALLOW_CREDENTIALS", "false");
    }

    @Test
    void buildPlanExportsPurposeSpecificInferenceEndpointProfiles() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider":"openai",
              "embeddingProvider":"openai",
              "orchestrationLlmProvider":"openai",
              "orchestrationEndpointProfile":"openai-cloud-orchestration",
              "orchestrationModel":"gpt-4.1-mini",
              "generationLlmProvider":"openai",
              "generationEndpointProfile":"openai-cloud-default",
              "generationModel":"gpt-4.1-mini",
              "embeddingEndpointProfile":"openai-cloud-default",
              "openaiEmbeddingModel":"text-embedding-3-small",
              "openaiEmbeddingDimensions":1536,
              "vectorStrategy":"lucene"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_ENDPOINT_PROFILE", "openai-cloud-orchestration")
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_MODEL", "gpt-4.1-mini")
            .containsEntry("AI_PROVIDERS_GENERATION_ENDPOINT_PROFILE", "openai-cloud-default")
            .containsEntry("AI_PROVIDERS_GENERATION_MODEL", "gpt-4.1-mini")
            .containsEntry("AI_PROVIDERS_EMBEDDING_ENDPOINT_PROFILE", "openai-cloud-default");
    }

    @Test
    void buildPlanTruncatesProjectNameToRailwaySafeLength() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-1234567890",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        PlatformProvisioningProperties properties = new PlatformProvisioningProperties(
            "RAILWAY_API",
            "https://backboard.railway.com/graphql/v2",
            "token",
            "mahmoudashraf/AI-Fabric-Framework",
            "main",
            "development",
            "workspace-123",
            "ai-infrastructure-module/ai-fabric-runtime",
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector",
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile",
            "runtime",
            "rest-connector",
            32,
            "https://ai-fabric.dev,http://localhost:8080",
            "https://*lovable*",
            true,
            false,
            60_000,
            Duration.ofSeconds(5),
            Duration.ofMinutes(10)
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties,
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentEntity deployment = deployment();
        deployment.setId("dep-1234567890");
        deployment.setName("Local Tunnel Provisioning Smoke");
        deployment.setEnvironmentName("development");

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment, version());

        assertThat(plan.projectName()).isEqualTo("local-tunne-development-12345678");
        assertThat(plan.projectName()).hasSizeLessThanOrEqualTo(32);
    }

    @Test
    void buildPlanAddsPrivateRuntimeMachineAuthEnvWhenEnabledAndSecretsExist() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY")).thenReturn(true);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setSecurityConfigJson("{\"adminApiKeyEnabled\":true}");
        version.setRoutingConfigJson("""
            {
              "connector": {
                "inbound-auth": {
                  "api-key": {
                    "value": "${CONNECTOR_API_KEY}"
                  }
                }
              },
              "actions": {}
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", "dep-123")
            .containsEntry("AI_FABRIC_RUNTIME_CUSTOMER_ID", "customer-default")
            .containsEntry("AI_FABRIC_RUNTIME_TENANT_ID", "tenant-default")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE", "VERIFIED_CONTEXT_REQUIRED")
            .containsEntry("AI_FABRIC_RUNTIME_REJECT_CONFLICTING_REQUEST_IDENTITY", "true")
            .containsEntry(
                "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS",
                "platform-runtime:SESSION,platform-runtime:API_KEY,platform-poc:SESSION,platform-poc:API_KEY,platform-poc:SYSTEM,platform-release-verification,platform-document-operations,platform-marketplace-dataset-sync,platform-vectorization-runner,platform-vectorization-verification,platform-runtime-coverage"
            )
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES", "dep-123")
            .containsEntry(
                "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY",
                "${secret:AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY}"
            )
            .containsEntry(
                "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY",
                "${secret:AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY}"
            )
            .containsEntry(
                "ACTIONS_CONNECTOR_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.connectorInvocationApiKeyName("dep-123") + "}"
            )
            .containsEntry(
                "AI_ACTIONS_CONNECTOR_ADMIN_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.connectorAdminApiKeyName("dep-123") + "}"
            )
            .containsEntry("AI_ACTIONS_CONNECTOR_ADMIN_API_KEY_HEADER", "X-ADMIN-API-KEY");
        assertThat(connectorEnv)
            .containsEntry(
                "CONNECTOR_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.connectorInvocationApiKeyName("dep-123") + "}"
            )
            .containsEntry(
                "APP_ADMIN_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.connectorAdminApiKeyName("dep-123") + "}"
            )
            .containsEntry("APP_ADMIN_API_KEY_HEADER", "X-ADMIN-API-KEY")
            .containsEntry("REST_CONNECTOR_RUNTIME_PROXY_API_KEY", "${secret:AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY}")
            .containsEntry("REST_CONNECTOR_RUNTIME_PROXY_API_KEY_HEADER", "X-AIFABRIC-RUNTIME-API-KEY");
        assertThat(plan.services().restConnector().env())
            .filteredOn(env -> "CONNECTOR_API_KEY".equals(env.key()))
            .singleElement()
            .extracting(RailwayEnvVarSummary::value)
            .isEqualTo("${secret:" + DeploymentExecutionSecretService.connectorInvocationApiKeyName("dep-123") + "}");
    }

    @Test
    void buildPlanKeepsDeploymentIdInExplicitPrivateRuntimeAudiences() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY")).thenReturn(true);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setSecurityConfigJson("""
            {
              "privateRuntimeAcceptedAudiences": "produs-staging"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES", "produs-staging,dep-123");
    }

    @Test
    void buildPlanAddsRuntimePublicTokenValidationEnvWhenSecretExists() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setSecurityConfigJson("""
            {
              "authzMode": "REMOTE_HTTP",
              "adminApiKeyEnabled": true,
              "connectorApiKeyEnabled": true,
              "publicRuntimeBootstrapEnabled": true,
              "publicRuntimeTokenIssuer": "shopify-app",
              "publicRuntimeAcceptedIssuers": "shopify-app,runtime-public-bootstrap",
              "publicRuntimeAcceptedAudiences": "storefront-chat",
              "publicRuntimeDefaultAudience": "storefront-chat"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE", "VERIFIED_CONTEXT_REQUIRED")
            .containsEntry("AI_FABRIC_RUNTIME_REJECT_CONFLICTING_REQUEST_IDENTITY", "true")
            .containsEntry(
                "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY",
                "${secret:AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY}"
            )
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ENABLED", "true")
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ALLOWED_ORIGINS", "https://ai-fabric.dev,http://localhost:8080")
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ISSUER", "shopify-app")
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_ISSUERS", "shopify-app,runtime-public-bootstrap")
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_AUDIENCES", "storefront-chat")
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_DEFAULT_AUDIENCE", "storefront-chat")
            .doesNotContainKey("AI_FABRIC_RUNTIME_AUTHZ_ALLOW_ANONYMOUS_SESSIONS");
    }

    @Test
    void buildPlanExplicitlyAllowsVerifiedAnonymousSessionsForPublicAllowVerifiedDeployment() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions",
                "https://platform.example/entities",
                "https://platform.example/routing",
                "https://platform.example/prompts",
                "https://platform.example/manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );
        DeploymentVersionEntity version = version();
        version.setSecurityConfigJson("""
            {
              "authzMode": "ALLOW_VERIFIED",
              "publicRuntimeBootstrapEnabled": true,
              "publicRuntimeTokenIssuer": "runtime-public-bootstrap",
              "publicRuntimeDefaultAudience": "dep-123"
            }
            """);

        Map<String, String> runtimeEnv = envMap(service.buildPlan(deployment(), version).services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_FABRIC_RUNTIME_AUTHZ_MODE", "ALLOW_VERIFIED")
            .containsEntry("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ENABLED", "true")
            .containsEntry("AI_FABRIC_RUNTIME_AUTHZ_ALLOW_ANONYMOUS_SESSIONS", "true");
    }

    @Test
    void buildPlanKeepsPublicTokenValidationDisabledWithoutExplicitDeploymentOptIn() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setSecurityConfigJson("""
            {
              "authzMode": "REMOTE_HTTP",
              "adminApiKeyEnabled": true,
              "connectorApiKeyEnabled": true
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE", "VERIFIED_CONTEXT_REQUIRED")
            .containsEntry("AI_FABRIC_RUNTIME_REJECT_CONFLICTING_REQUEST_IDENTITY", "true")
            .doesNotContainKey("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY")
            .doesNotContainKey("AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ENABLED")
            .doesNotContainKey("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ISSUER")
            .doesNotContainKey("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_ISSUERS")
            .doesNotContainKey("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_AUDIENCES")
            .doesNotContainKey("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_DEFAULT_AUDIENCE")
            .doesNotContainKey("AI_FABRIC_RUNTIME_AUTHZ_ALLOW_ANONYMOUS_SESSIONS");
    }

    @Test
    void buildPlanUsesDeploymentSourceOverridesWhenPresent() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        PlatformProvisioningProperties properties = properties();
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties,
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentEntity deployment = deployment();
        deployment.setSourceRepositoryOverride("example/custom-runtime");
        deployment.setSourceBranchOverride("release-candidate");

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment, version());

        assertThat(plan.repository()).isEqualTo("example/custom-runtime");
        assertThat(plan.branch()).isEqualTo("release-candidate");
    }

    @Test
    void buildPlanAddsCuratedPackEnvFromCuratedModuleFallback() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "curatedModuleId": "commerce"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv).containsEntry("AI_CURATED_PACK", "commerce");
    }

    @Test
    void buildPlanCompilesDeploymentEligibleReadActionsIntoRuntimeAllowlist() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        DeploymentVersionEntity version = version();
        version.setActionsConfigJson("""
            {
              "actions": [
                {
                  "name": "shopify_search_catalog",
                  "accessMode": "READ",
                  "groundingEligible": true,
                  "readActionResolutionEligible": true
                },
                {
                  "name": "shopify_get_cart",
                  "accessMode": "READ_ONLY",
                  "groundingEligible": true,
                  "readActionResolutionEligible": true
                },
                {
                  "name": "shopify_create_cart",
                  "accessMode": "WRITE_ONLY",
                  "groundingEligible": false,
                  "readActionResolutionEligible": false
                },
                {
                  "name": "unapproved_read",
                  "accessMode": "READ",
                  "groundingEligible": true,
                  "readActionResolutionEligible": false
                }
              ]
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv).containsEntry(
            "LOOMAI_RUNTIME_READ_ACTION_RESOLUTION_ALLOWED_ACTIONS",
            "shopify_get_cart,shopify_search_catalog"
        );
    }

    @Test
    void buildPlanCompilesBoundedExecutorReadActionResolutionOverrides() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "decisionRecovery": {
                "maxRepairRounds": 5,
                "repairAdmissionTimeoutMs": 45000
              },
              "orchestrationModeOverrides": {
                "executor": {
                  "vectorSpaceSelectionRequired": true,
                  "readActionResolution": {
                    "planningMode": "ITERATIVE",
                    "maxIterations": 2,
                    "maxPlannerContextChars": 12000,
                    "maxActionEvidenceCharsPerAction": 8000,
                    "maxActionEvidenceItems": 10,
                    "ragCooperationMode": "RAG_IF_ACTIONS_INSUFFICIENT"
                  },
                  "semanticRecovery": {
                    "extractionFailure": "LLM_REPAIR_THEN_FAIL",
                    "missingTarget": "LLM_REPAIR_THEN_CLARIFY",
                    "missingVectorSpace": "LLM_REPAIR_THEN_CLARIFY",
                    "invalidVectorSpace": "LLM_REPAIR_THEN_FAIL",
                    "unknownAction": "LLM_REPAIR_THEN_FAIL",
                    "actionDomainMismatch": "DENY_AND_LLM_REPLAN",
                    "advancedNoEvidence": "RETURN_NO_EVIDENCE"
                  }
                }
              }
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_ORCHESTRATION_DECISION_RECOVERY_ENABLED", "true")
            .containsEntry("AI_ORCHESTRATION_DECISION_RECOVERY_FINAL_CONTEXT_ANSWER_ENABLED", "true")
            .containsEntry("AI_ORCHESTRATION_DECISION_RECOVERY_MAX_REPAIR_ROUNDS", "5")
            .containsEntry("AI_ORCHESTRATION_DECISION_RECOVERY_REPAIR_ADMISSION_TIMEOUT_MS", "45000")
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_VECTOR_SPACE_SELECTION_REQUIRED",
                "true"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_PLANNING_MODE",
                "ITERATIVE"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ITERATIONS",
                "2"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_PLANNER_CONTEXT_CHARS",
                "12000"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_CHARS_PER_ACTION",
                "8000"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_ITEMS",
                "10"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_RAG_COOPERATION_MODE",
                "RAG_IF_ACTIONS_INSUFFICIENT"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_EXTRACTION_FAILURE",
                "LLM_REPAIR_THEN_FAIL"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_MISSING_TARGET",
                "LLM_REPAIR_THEN_CLARIFY"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_MISSING_VECTOR_SPACE",
                "LLM_REPAIR_THEN_CLARIFY"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_INVALID_VECTOR_SPACE",
                "LLM_REPAIR_THEN_FAIL"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_UNKNOWN_ACTION",
                "LLM_REPAIR_THEN_FAIL"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_ACTION_DOMAIN_MISMATCH",
                "DENY_AND_LLM_REPLAN"
            )
            .containsEntry(
                "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_ADVANCED_NO_EVIDENCE",
                "RETURN_NO_EVIDENCE"
            );
    }

    @Test
    void buildPlanCompilesOnlyExplicitExecutorReadEvidenceBudgets() {
        var service = executorOverridePlanService();
        var mapper = new ObjectMapper();
        var baselinePlan = service.buildPlan(deployment(), version());
        var baselineRuntime = envMap(baselinePlan.services().runtime().env());
        var baselineConnector = envMap(baselinePlan.services().restConnector().env());
        for (int[] budgets : java.util.List.of(new int[] {12000, 8000, 10},
            new int[] {1, 1, 1}, new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE, 100})) {
            var providers = mapper.createObjectNode().put("llmProvider", "openai").put("embeddingProvider", "openai");
            providers.putObject("orchestrationModeOverrides").putObject("executor").putObject("readActionResolution")
                .put("maxPlannerContextChars", budgets[0])
                .put("maxActionEvidenceCharsPerAction", budgets[1])
                .put("maxActionEvidenceItems", budgets[2]);
            var version = version();
            version.setProviderConfigJson(providers.toString());

            var plan = service.buildPlan(deployment(), version);
            var expectedRuntime = new java.util.LinkedHashMap<>(baselineRuntime);
            expectedRuntime.put("AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_PLANNER_CONTEXT_CHARS",
                Integer.toString(budgets[0]));
            expectedRuntime.put("AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_CHARS_PER_ACTION",
                Integer.toString(budgets[1]));
            expectedRuntime.put("AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_ITEMS",
                Integer.toString(budgets[2]));

            assertThat(envMap(plan.services().runtime().env())).isEqualTo(expectedRuntime);
            assertThat(envMap(plan.services().restConnector().env())).isEqualTo(baselineConnector);
        }
    }

    @Test
    void buildPlanLeavesAbsentExecutorReadEvidenceBudgetsUnchanged() throws Exception {
        var service = executorOverridePlanService();
        var mapper = new ObjectMapper();
        var baseline = envMap(service.buildPlan(deployment(), version()).services().runtime().env());
        assertThat(baseline).doesNotContainKeys(
            "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_PLANNER_CONTEXT_CHARS",
            "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_CHARS_PER_ACTION",
            "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_ITEMS"
        );
        for (String executorJson : java.util.List.of(
            "{}", "{\"readActionResolution\":null}", "{\"readActionResolution\":{}}",
            "{\"readActionResolution\":{\"maxPlannerContextChars\":null,\"maxActionEvidenceCharsPerAction\":null,\"maxActionEvidenceItems\":null}}"
        )) {
            var providers = mapper.createObjectNode().put("llmProvider", "openai").put("embeddingProvider", "openai");
            providers.putObject("orchestrationModeOverrides").set("executor", mapper.readTree(executorJson));
            var version = version();
            version.setProviderConfigJson(providers.toString());

            assertThat(envMap(service.buildPlan(deployment(), version).services().runtime().env()))
                .as("executor=%s", executorJson).isEqualTo(baseline);
        }
    }

    @Test
    void buildPlanDoesNotCoerceInvalidExecutorReadEvidenceBudgets() throws Exception {
        var service = executorOverridePlanService();
        var mapper = new ObjectMapper();
        var baseline = envMap(service.buildPlan(deployment(), version()).services().runtime().env());
        for (String field : java.util.List.of("maxPlannerContextChars", "maxActionEvidenceCharsPerAction", "maxActionEvidenceItems")) {
            var invalidValues = new java.util.ArrayList<>(java.util.List.of(
                "0", "-1", "1.0", "1.5", "\"10\"", "true", "[]", "{}",
                "2147483648", "4294967297", "9223372036854775808"
            ));
            if (field.equals("maxActionEvidenceItems")) {
                invalidValues.add("101");
            }
            for (String valueJson : invalidValues) {
                var providers = mapper.createObjectNode().put("llmProvider", "openai").put("embeddingProvider", "openai");
                providers.putObject("orchestrationModeOverrides").putObject("executor")
                    .putObject("readActionResolution").set(field, mapper.readTree(valueJson));
                var version = version();
                version.setProviderConfigJson(providers.toString());

                assertThat(envMap(service.buildPlan(deployment(), version).services().runtime().env()))
                    .as("%s=%s", field, valueJson).isEqualTo(baseline);
            }
        }
    }

    @Test
    void buildPlanIsolatesReadEvidenceBudgetsFromUnrelatedModesAndAuthority() {
        var service = executorOverridePlanService();
        var baseline = envMap(service.buildPlan(deployment(), version()).services().runtime().env());
        var version = version();
        version.setProviderConfigJson("""
            {"llmProvider":"openai","embeddingProvider":"openai","orchestrationModeOverrides":{
              "navigator_deep":{"readActionResolution":{
                "maxPlannerContextChars":24000,"maxActionEvidenceCharsPerAction":16000,"maxActionEvidenceItems":20
              }},
              "executor":{"readActionResolution":{
                "maxPlannerContextChars":12000,"allowedReadActions":["unapproved"],"requireAllowlist":false,
                "requireGroundingEligible":false,"rawEnvironment":{"AI_ORCHESTRATION_MODES_THINKER_READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_ITEMS":"20"}
              }}
            }}
            """);
        var expected = new java.util.LinkedHashMap<>(baseline);
        expected.put("AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_PLANNER_CONTEXT_CHARS", "12000");

        assertThat(envMap(service.buildPlan(deployment(), version).services().runtime().env())).isEqualTo(expected);
    }

    @Test
    void buildPlanCompilesExplicitExecutorRagAndOverviewOverrides() {
        var service = executorOverridePlanService();
        var mapper = new ObjectMapper();
        for (boolean enabled : new boolean[] {true, false}) {
            for (int maxSpaces : java.util.List.of(1, 12)) {
                var providers = mapper.createObjectNode().put("llmProvider", "openai").put("embeddingProvider", "openai");
                var executor = providers.putObject("orchestrationModeOverrides").putObject("executor");
                executor.put("knowledgeBaseOverviewEnabled", enabled);
                executor.putObject("rag").put("fanoutEnabled", enabled).put("maxSpaces", maxSpaces);
                executor.putObject("semanticRecovery").put("missingVectorSpace",
                    enabled ? "BOUNDED_ALLOWED_FAN_OUT" : "LLM_REPAIR_THEN_CLARIFY");
                var version = version();
                version.setProviderConfigJson(providers.toString());
                version.setKnowledgeSourceConfigJson("""
                    {"sources":[{"id":"approved-documents","entityType":"document","enabled":true}]}
                    """);

                var runtimeEnv = envMap(service.buildPlan(deployment(), version).services().runtime().env());

                assertThat(runtimeEnv)
                    .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_KNOWLEDGE_BASE_OVERVIEW_ENABLED", Boolean.toString(enabled))
                    .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_RAG_FANOUT_ENABLED", Boolean.toString(enabled))
                    .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_RAG_MAX_SPACES", Integer.toString(maxSpaces))
                    .containsEntry("LOOMAI_RUNTIME_RETRIEVAL_VECTOR_SPACES_ALLOWLIST", "document")
                    .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_MISSING_VECTOR_SPACE",
                        enabled ? "BOUNDED_ALLOWED_FAN_OUT" : "LLM_REPAIR_THEN_CLARIFY");
                assertThat(runtimeEnv.keySet()).noneMatch(key -> key.startsWith("AI_ORCHESTRATION_MODES_")
                    && !key.startsWith("AI_ORCHESTRATION_MODES_EXECUTOR_"));
            }
        }
    }

    @Test
    void buildPlanRejectsBoundedRecoveryWithoutConfiguredRetrievalSources() {
        var version = version();
        version.setProviderConfigJson("""
            {"llmProvider":"openai","embeddingProvider":"openai","orchestrationModeOverrides":{"executor":{
              "rag":{"fanoutEnabled":true,"maxSpaces":2},
              "semanticRecovery":{"missingVectorSpace":"BOUNDED_ALLOWED_FAN_OUT"}
            }}}
            """);
        version.setKnowledgeSourceConfigJson("""
            {"sources":[{"id":"disabled-documents","entityType":"document","enabled":false}]}
            """);

        assertThatThrownBy(() -> executorOverridePlanService().buildPlan(deployment(), version))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("BOUNDED_FAN_OUT_REQUIRES_CONFIGURED_RETRIEVAL_SOURCES");
    }

    @Test
    void buildPlanLeavesAbsentExecutorRagAndOverviewOverridesUnchanged() throws Exception {
        var service = executorOverridePlanService();
        var mapper = new ObjectMapper();
        var baseline = envMap(service.buildPlan(deployment(), version()).services().runtime().env());
        assertThat(baseline).doesNotContainKeys(
            "AI_ORCHESTRATION_MODES_EXECUTOR_KNOWLEDGE_BASE_OVERVIEW_ENABLED",
            "AI_ORCHESTRATION_MODES_EXECUTOR_RAG_FANOUT_ENABLED",
            "AI_ORCHESTRATION_MODES_EXECUTOR_RAG_MAX_SPACES"
        );
        for (String executorJson : java.util.List.of(
            "{}", "{\"rag\":{}}", "{\"knowledgeBaseOverviewEnabled\":null,\"rag\":null}",
            "{\"rag\":{\"fanoutEnabled\":null,\"maxSpaces\":null}}"
        )) {
            var providers = mapper.createObjectNode().put("llmProvider", "openai").put("embeddingProvider", "openai");
            providers.putObject("orchestrationModeOverrides").set("executor", mapper.readTree(executorJson));
            var version = version();
            version.setProviderConfigJson(providers.toString());

            assertThat(envMap(service.buildPlan(deployment(), version).services().runtime().env()))
                .as("executor=%s", executorJson).isEqualTo(baseline);
        }
    }

    @Test
    void buildPlanDoesNotCoerceInvalidExecutorRagOrOverviewOverrides() throws Exception {
        var service = executorOverridePlanService();
        var mapper = new ObjectMapper();
        var baseline = envMap(service.buildPlan(deployment(), version()).services().runtime().env());
        for (String executorJson : java.util.List.of(
            "{\"knowledgeBaseOverviewEnabled\":\"true\",\"rag\":{\"fanoutEnabled\":\"true\",\"maxSpaces\":\"2\"}}",
            "{\"knowledgeBaseOverviewEnabled\":1,\"rag\":true}",
            "{\"knowledgeBaseOverviewEnabled\":{},\"rag\":[]}",
            "{\"rag\":{\"maxSpaces\":0}}", "{\"rag\":{\"maxSpaces\":13}}",
            "{\"rag\":{\"maxSpaces\":1.5}}", "{\"rag\":{\"maxSpaces\":4294967297}}"
        )) {
            var providers = mapper.createObjectNode().put("llmProvider", "openai").put("embeddingProvider", "openai");
            providers.putObject("orchestrationModeOverrides").set("executor", mapper.readTree(executorJson));
            var version = version();
            version.setProviderConfigJson(providers.toString());

            assertThat(envMap(service.buildPlan(deployment(), version).services().runtime().env()))
                .as("executor=%s", executorJson).isEqualTo(baseline);
        }
    }

    @Test
    void buildPlanKeepsExecutorRagAllowlistGeneratedFromAuthorizedSources() {
        var service = executorOverridePlanService();
        var version = version();
        version.setEntityConfigJson("{\"ai-config\":{\"vector-dimensions\":512},\"ai-entities\":{\"document\":{}}}");
        version.setKnowledgeSourceConfigJson("""
            {"sources":[
              {"id":"approved","entityType":"policy","enabled":true},
              {"id":"disabled","entityType":"disabled-space","enabled":false}
            ]}
            """);
        version.setProviderConfigJson("""
            {
              "llmProvider":"openai",
              "embeddingProvider":"openai",
              "orchestrationModeOverrides":{
                "executor":{
                  "knowledgeBaseOverviewEnabled":true,
                  "retrievalVectorSpacesAllowlist":["unapproved"],
                  "rag":{
                    "fanoutEnabled":true,
                    "maxSpaces":2,
                    "retrievalVectorSpacesAllowlist":["unapproved"],
                    "rawEnvironment":{"AI_ORCHESTRATION_MODES_EXECUTOR_RAG_MAX_SPACES":"100"}
                  }
                }
              }
            }
            """);

        var runtimeEnv = envMap(service.buildPlan(deployment(), version).services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("LOOMAI_RUNTIME_RETRIEVAL_VECTOR_SPACES_ALLOWLIST", "document,policy")
            .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_RAG_FANOUT_ENABLED", "true")
            .containsEntry("AI_ORCHESTRATION_MODES_EXECUTOR_RAG_MAX_SPACES", "2")
            .doesNotContainKey("AI_ORCHESTRATION_MODES_EXECUTOR_RAG_RETRIEVAL_VECTOR_SPACES_ALLOWLIST");
    }

    @Test
    void buildPlanCompilesRegisteredDeploymentVectorSpacesIntoRuntimeAllowlist() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        DeploymentVersionEntity version = version();
        version.setEntityConfigJson("""
            {
              "ai-entities": {
                "dealer-vehicle": {},
                "dealer-policy": {}
              }
            }
            """);
        version.setKnowledgeSourceConfigJson("""
            {
              "sources": [
                {"id": "inventory", "entityType": "dealer-vehicle"},
                {"id": "retired", "entityType": "retired-space", "enabled": false}
              ]
            }
            """);
        version.setMarketplaceDatasetConfigJson("""
            {
              "datasets": [
                {
                  "datasetId": "inventory",
                  "entityType": "dealer-vehicle",
                  "syncConnector": {
                    "httpSource": {
                      "vectorSpace": "dealer-vehicle",
                      "entityType": "dealer-vehicle"
                    }
                  }
                }
              ]
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv).containsEntry(
            "LOOMAI_RUNTIME_RETRIEVAL_VECTOR_SPACES_ALLOWLIST",
            "dealer-policy,dealer-vehicle"
        );
    }

    @Test
    void buildPlanCompilesManagedAnthropicAndQdrantSettingsIntoLiveEnv() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("QDRANT_API_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "anthropic",
              "embeddingProvider": "onnx",
              "vectorStrategy": "qdrant",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-passive",
              "anthropicBaseUrl": "https://anthropic-gateway.example",
              "anthropicModel": "claude-3-5-haiku-latest",
              "onnxModelAlias": "all-mpnet-base-v2",
              "onnxMaxSequenceLength": "384",
              "onnxUseGpu": true,
              "qdrantHost": "qdrant.internal",
              "qdrantPort": "6333",
              "qdrantGrpcPort": "6334",
              "qdrantPreferGrpc": true
            }
            """);
        version.setSecurityConfigJson("""
            {
              "authzMode": "DENY_ALL",
              "adminApiKeyEnabled": false,
              "connectorApiKeyEnabled": false
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_LLM_PROVIDER", "anthropic")
            .containsEntry("AI_PROVIDERS_EMBEDDING_PROVIDER", "onnx")
            .containsEntry("AI_VECTOR_DB_TYPE", "qdrant")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_API_KEY", "${secret:ANTHROPIC_API_KEY}")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_BASE_URL", "https://anthropic-gateway.example")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_MODEL", "claude-3-5-haiku-latest")
            .containsEntry("AI_PROVIDERS_ONNX_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_ONNX_MODEL_ALIAS", "all-mpnet-base-v2")
            .containsEntry("AI_PROVIDERS_ONNX_MAX_SEQUENCE_LENGTH", "384")
            .containsEntry("AI_PROVIDERS_ONNX_USE_GPU", "true")
            .containsEntry("AI_PROVIDERS_QDRANT_HOST", "qdrant.internal")
            .containsEntry("AI_PROVIDERS_QDRANT_API_KEY", "${secret:QDRANT_API_KEY}")
            .containsEntry("AI_FABRIC_RUNTIME_AUTHZ_MODE", "DENY_ALL")
            .containsEntry("OPENAI_ENABLED", "false")
            .doesNotContainKey("ACTIONS_CONNECTOR_API_KEY")
            .doesNotContainKey("OPENAI_API_KEY")
            .doesNotContainKey("AUTHZ_BASE_URL");
        assertThat(connectorEnv)
            .containsEntry("REST_CONNECTOR_RUNTIME_PROXY_ENABLED", "false")
            .doesNotContainKey("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL")
            .doesNotContainKey("CONNECTOR_API_KEY");
    }

    @Test
    void buildPlanUsesManagedQdrantRuntimeSecretWhenProvisioningInjectsIt() throws Exception {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("MANAGED_QDRANT_DB_API_KEY_DEP_DEP_123")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        JsonNode override = new ObjectMapper().readTree("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "qdrant",
              "vectorProvisioningMode": "PLATFORM_MANAGED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "qdrantHost": "https://cluster.example",
              "qdrantPort": "6333",
              "qdrantGrpcPort": "6334",
              "qdrantRuntimeApiKeySecretName": "MANAGED_QDRANT_DB_API_KEY_DEP_DEP_123"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version, override);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_QDRANT_HOST", "https://cluster.example")
            .containsEntry("AI_PROVIDERS_QDRANT_API_KEY", "${secret:MANAGED_QDRANT_DB_API_KEY_DEP_DEP_123}");
    }

    @Test
    void buildPlanCompilesOpenAiOverridesIntoLiveEnv() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setEntityConfigJson("""
            {
              "ai-config": { "vector-dimensions": 1536 },
              "ai-entities": {}
            }
            """);
        version.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "lucene",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "openaiBaseUrl": "https://gateway.example/openai",
              "openaiModel": "gpt-4.1-mini",
              "openaiEmbeddingModel": "text-embedding-3-large",
              "openaiEmbeddingDimensions": "1024"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_LLM_PROVIDER", "openai")
            .containsEntry("AI_PROVIDERS_EMBEDDING_PROVIDER", "openai")
            .containsEntry("AI_VECTOR_DB_TYPE", "lucene")
            .containsEntry("AI_PROVIDERS_OPENAI_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_OPENAI_API_KEY", "${secret:OPENAI_API_KEY}")
            .containsEntry("AI_PROVIDERS_OPENAI_BASE_URL", "https://gateway.example/openai")
            .containsEntry("AI_PROVIDERS_OPENAI_MODEL", "gpt-4.1-mini")
            .containsEntry("AI_PROVIDERS_OPENAI_EMBEDDING_MODEL", "text-embedding-3-large")
            .containsEntry("AI_PROVIDERS_OPENAI_EMBEDDING_DIMENSIONS", "1024")
            .containsEntry("OPENAI_MODEL", "gpt-4.1-mini")
            .containsEntry("OPENAI_EMBEDDING_MODEL", "text-embedding-3-large")
            .containsEntry("OPENAI_EMBEDDING_DIMENSIONS", "1024")
            .containsEntry("OPENAI_ENABLED", "true");
    }

    @Test
    void buildPlanFallsBackToEntityVectorDimensionsForOpenAiLuceneWhenProviderDimensionsAreUnset() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setEntityConfigJson("""
            {
              "ai-config": { "vector-dimensions": 512 },
              "ai-entities": {}
            }
            """);
        version.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "lucene",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "openaiEmbeddingModel": "text-embedding-3-small"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_OPENAI_EMBEDDING_DIMENSIONS", "512")
            .containsEntry("OPENAI_EMBEDDING_DIMENSIONS", "512");
    }

    @Test
    void buildPlanCompilesPurposeSpecificRoutingAndAdvancedProviderTuning() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "onnx",
              "vectorStrategy": "lucene",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "enableFallback": false,
              "orchestrationLlmProvider": "azure",
              "orchestrationModel": "gpt-4o-orchestrator",
              "orchestrationTemperature": "0.1",
              "orchestrationMaxTokens": "900",
              "orchestrationTimeout": "22",
              "generationLlmProvider": "anthropic",
              "generationModel": "claude-3-7-sonnet-latest",
              "generationTemperature": "0.4",
              "generationMaxTokens": "1400",
              "generationTimeout": "33",
              "openaiValidateOnStartup": true,
              "openaiMaxTokens": "1200",
              "openaiTemperature": "0.2",
              "openaiTimeout": "45",
              "openaiPriority": "120",
              "azureEndpoint": "https://azure.example",
              "azureDeploymentName": "azure-router",
              "azureApiVersion": "2024-08-01-preview",
              "azureValidateOnStartup": true,
              "azureTimeout": "55",
              "azurePriority": "90",
              "anthropicModel": "claude-3-7-sonnet-latest",
              "anthropicMaxTokens": "2100",
              "anthropicTemperature": "0.5",
              "anthropicTimeout": "44",
              "anthropicPriority": "88"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_ENABLE_FALLBACK", "false")
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_LLM_PROVIDER", "azure")
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_MODEL", "gpt-4o-orchestrator")
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_TEMPERATURE", "0.1")
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_MAX_TOKENS", "900")
            .containsEntry("AI_PROVIDERS_ORCHESTRATION_TIMEOUT", "22")
            .containsEntry("AI_PROVIDERS_GENERATION_LLM_PROVIDER", "anthropic")
            .containsEntry("AI_PROVIDERS_GENERATION_MODEL", "claude-3-7-sonnet-latest")
            .containsEntry("AI_PROVIDERS_GENERATION_TEMPERATURE", "0.4")
            .containsEntry("AI_PROVIDERS_GENERATION_MAX_TOKENS", "1400")
            .containsEntry("AI_PROVIDERS_GENERATION_TIMEOUT", "33")
            .containsEntry("AI_PROVIDERS_OPENAI_VALIDATE_ON_STARTUP", "true")
            .containsEntry("AI_PROVIDERS_OPENAI_MAX_TOKENS", "1200")
            .containsEntry("AI_PROVIDERS_OPENAI_TEMPERATURE", "0.2")
            .containsEntry("AI_PROVIDERS_OPENAI_TIMEOUT", "45")
            .containsEntry("AI_PROVIDERS_OPENAI_PRIORITY", "120")
            .containsEntry("AI_PROVIDERS_AZURE_DEPLOYMENT_NAME", "azure-router")
            .containsEntry("AI_PROVIDERS_AZURE_VALIDATE_ON_STARTUP", "true")
            .containsEntry("AI_PROVIDERS_AZURE_TIMEOUT", "55")
            .containsEntry("AI_PROVIDERS_AZURE_PRIORITY", "90")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_MAX_TOKENS", "2100")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_TEMPERATURE", "0.5")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_TIMEOUT", "44")
            .containsEntry("AI_PROVIDERS_ANTHROPIC_PRIORITY", "88");
    }

    @Test
    void buildPlanCompilesAzureAndPineconeSettingsIntoLiveEnv() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setEntityConfigJson("""
            {
              "ai-config": { "vector-dimensions": 1024 },
              "ai-entities": {}
            }
            """);
        version.setProviderConfigJson("""
            {
              "llmProvider": "azure",
              "embeddingProvider": "azure",
              "vectorStrategy": "pinecone",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "azureEndpoint": "https://example-resource.openai.azure.com",
              "azureDeploymentName": "gpt-4o-deployment",
              "azureEmbeddingDeploymentName": "embedding-deployment",
              "azureApiVersion": "2024-02-15-preview",
              "pineconeEnvironment": "us-east-1-aws",
              "pineconeIndexName": "ai-fabric",
              "pineconeProjectId": "proj-123",
              "pineconeDimensions": "1024"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_LLM_PROVIDER", "azure")
            .containsEntry("AI_PROVIDERS_EMBEDDING_PROVIDER", "azure")
            .containsEntry("AI_VECTOR_DB_TYPE", "pinecone")
            .containsEntry("AI_PROVIDERS_AZURE_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_AZURE_API_KEY", "${secret:AZURE_OPENAI_API_KEY}")
            .containsEntry("AI_PROVIDERS_AZURE_ENDPOINT", "https://example-resource.openai.azure.com")
            .containsEntry("AI_PROVIDERS_AZURE_DEPLOYMENT_NAME", "gpt-4o-deployment")
            .containsEntry("AI_PROVIDERS_AZURE_EMBEDDING_DEPLOYMENT_NAME", "embedding-deployment")
            .containsEntry("AI_PROVIDERS_PINECONE_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_PINECONE_API_KEY", "${secret:PINECONE_API_KEY}")
            .containsEntry("AI_PROVIDERS_PINECONE_ENVIRONMENT", "us-east-1-aws")
            .containsEntry("AI_PROVIDERS_PINECONE_INDEX_NAME", "ai-fabric")
            .containsEntry("AI_PROVIDERS_PINECONE_PROJECT_ID", "proj-123")
            .containsEntry("AI_PROVIDERS_PINECONE_DIMENSIONS", "1024")
            .containsEntry("OPENAI_ENABLED", "false");
    }

    @Test
    void buildPlanUsesManagedVectorProviderOverrideForResolvedPineconeHost() throws Exception {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService secretService = mock(PlatformSecretService.class);
        when(secretService.isSecretPresent("MANAGED_PINECONE_API_KEY_DEP_DEP_123")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            secretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setEntityConfigJson("""
            {
              "ai-config": { "vector-dimensions": 1024 },
              "ai-entities": {}
            }
            """);
        version.setProviderConfigJson("""
            {
              "llmProvider": "azure",
              "embeddingProvider": "azure",
              "vectorStrategy": "pinecone",
              "vectorProvisioningMode": "PLATFORM_MANAGED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "azureEndpoint": "https://example-resource.openai.azure.com",
              "azureDeploymentName": "gpt-4o-deployment",
              "azureEmbeddingDeploymentName": "embedding-deployment",
              "azureApiVersion": "2024-02-15-preview",
              "pineconeManagedIndexEnabled": true,
              "pineconeIndexName": "ai-fabric",
              "pineconeCloud": "aws",
              "pineconeRegion": "eu-west-1",
              "pineconeMetric": "cosine",
              "pineconeDimensions": "1024"
            }
            """);

        JsonNode override = new ObjectMapper().readTree("""
            {
              "llmProvider": "azure",
              "embeddingProvider": "azure",
              "vectorStrategy": "pinecone",
              "vectorProvisioningMode": "PLATFORM_MANAGED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "azureEndpoint": "https://example-resource.openai.azure.com",
              "azureDeploymentName": "gpt-4o-deployment",
              "azureEmbeddingDeploymentName": "embedding-deployment",
              "azureApiVersion": "2024-02-15-preview",
              "pineconeManagedIndexEnabled": true,
              "pineconeIndexName": "ai-fabric",
              "pineconeApiHost": "ai-fabric-abc123.svc.eu-west-1-aws.pinecone.io",
              "pineconeRuntimeApiKeySecretName": "MANAGED_PINECONE_API_KEY_DEP_DEP_123",
              "pineconeCloud": "aws",
              "pineconeRegion": "eu-west-1",
              "pineconeMetric": "cosine",
              "pineconeDimensions": "1024"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version, override);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_PINECONE_API_KEY", "${secret:MANAGED_PINECONE_API_KEY_DEP_DEP_123}")
            .containsEntry("AI_PROVIDERS_PINECONE_API_HOST", "ai-fabric-abc123.svc.eu-west-1-aws.pinecone.io")
            .containsEntry("AI_PROVIDERS_PINECONE_INDEX_NAME", "ai-fabric");
        assertThat(plan.steps()).extracting(RailwayProvisioningStepSummary::key).contains("ensure_vector_backend");
    }

    @Test
    void buildPlanCompilesCohereAndWeaviateSettingsIntoLiveEnv() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        when(platformSecretService.isSecretPresent("WEAVIATE_API_KEY")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            platformSecretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "cohere",
              "embeddingProvider": "cohere",
              "vectorStrategy": "weaviate",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "cohereModel": "command-r7b-12-2024",
              "cohereEmbeddingModel": "embed-english-v3.0",
              "weaviateScheme": "https",
              "weaviateHost": "weaviate.internal",
              "weaviatePort": "443",
              "weaviateConsistencyLevelStrong": true
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_PROVIDERS_LLM_PROVIDER", "cohere")
            .containsEntry("AI_PROVIDERS_EMBEDDING_PROVIDER", "cohere")
            .containsEntry("AI_VECTOR_DB_TYPE", "weaviate")
            .containsEntry("AI_PROVIDERS_COHERE_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_COHERE_API_KEY", "${secret:COHERE_API_KEY}")
            .containsEntry("AI_PROVIDERS_COHERE_MODEL", "command-r7b-12-2024")
            .containsEntry("AI_PROVIDERS_COHERE_EMBEDDING_MODEL", "embed-english-v3.0")
            .containsEntry("AI_PROVIDERS_WEAVIATE_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_WEAVIATE_HOST", "weaviate.internal")
            .containsEntry("AI_PROVIDERS_WEAVIATE_PORT", "443")
            .containsEntry("AI_PROVIDERS_WEAVIATE_API_KEY", "${secret:WEAVIATE_API_KEY}")
            .containsEntry("OPENAI_ENABLED", "false");
    }

    @Test
    void buildPlanUsesManagedMilvusRuntimeSecretsWhenZillizCloudProvisioningHasBoundThem() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService secretService = mock(PlatformSecretService.class);
        when(secretService.isSecretPresent("MANAGED_MILVUS_USERNAME_DEP_DEP_123")).thenReturn(true);
        when(secretService.isSecretPresent("MANAGED_MILVUS_PASSWORD_DEP_DEP_123")).thenReturn(true);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            secretService,
            new ObjectMapper()
        );

        DeploymentVersionEntity version = version();
        version.setProviderConfigJson("""
            {
              "llmProvider": "gemini",
              "embeddingProvider": "gemini",
              "vectorStrategy": "milvus",
              "vectorProvisioningMode": "PLATFORM_MANAGED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "geminiModel": "gemini-1.5-flash",
              "milvusHost": "cluster-1.gcp-us-west1.zillizcloud.com",
              "milvusPort": "443",
              "milvusDatabaseName": "default",
              "milvusSecure": true,
              "milvusRuntimeUsernameSecretName": "MANAGED_MILVUS_USERNAME_DEP_DEP_123",
              "milvusRuntimePasswordSecretName": "MANAGED_MILVUS_PASSWORD_DEP_DEP_123"
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), version);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_VECTOR_DB_TYPE", "milvus")
            .containsEntry("AI_PROVIDERS_GEMINI_EMBEDDING_MODEL", "gemini-embedding-2")
            .containsEntry("AI_PROVIDERS_GEMINI_EMBEDDING_DIMENSIONS", "512")
            .containsEntry("AI_PROVIDERS_MILVUS_HOST", "cluster-1.gcp-us-west1.zillizcloud.com")
            .containsEntry("AI_PROVIDERS_MILVUS_PORT", "443")
            .containsEntry("AI_PROVIDERS_MILVUS_USERNAME", "${secret:MANAGED_MILVUS_USERNAME_DEP_DEP_123}")
            .containsEntry("AI_PROVIDERS_MILVUS_PASSWORD", "${secret:MANAGED_MILVUS_PASSWORD_DEP_DEP_123}");
    }

    @Test
    void buildPlanDerivesSharedStorageProviderHandlesFromCustomerAndTenantBinding() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-actions.yml?expires=2016230400&sig=test-actions",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-entity-config.yml?expires=2016230400&sig=test-entities",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/actions-routing.yml?expires=2016230400&sig=test-routing",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/ai-prompt-config.json?expires=2016230400&sig=test-prompts",
                "https://platform.example/api/deployments/dep-123/versions/ver-123/artifacts/deployment-manifest.json?expires=2016230400&sig=test-manifest"
            )
        );
        PlatformSecretService secretService = mock(PlatformSecretService.class);

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            secretService,
            new ObjectMapper()
        );

        DeploymentEntity deployment = deployment();
        deployment.setCustomerId("customer-acme");
        deployment.setTenantId("tenant-retail");

        DeploymentVersionEntity qdrantVersion = version();
        qdrantVersion.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "qdrant",
              "vectorProvisioningMode": "EXTERNAL_EXISTING",
              "vectorStoragePosture": "SHARED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "qdrantHost": "qdrant.internal"
            }
            """);
        Map<String, String> qdrantEnv = envMap(service.buildPlan(deployment, qdrantVersion).services().runtime().env());
        assertThat(qdrantEnv).containsEntry("AI_PROVIDERS_QDRANT_COLLECTION_PREFIX", "customer_acme__tenant_retail__");

        DeploymentVersionEntity pineconeVersion = version();
        pineconeVersion.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "pinecone",
              "vectorProvisioningMode": "EXTERNAL_EXISTING",
              "vectorStoragePosture": "SHARED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "pineconeIndexName": "shared-index",
              "pineconeApiHost": "https://shared-index.test.pinecone.io"
            }
            """);
        Map<String, String> pineconeEnv = envMap(service.buildPlan(deployment, pineconeVersion).services().runtime().env());
        assertThat(pineconeEnv).containsEntry("AI_PROVIDERS_PINECONE_NAMESPACE_PREFIX", "customer-acme--tenant-retail");

        DeploymentVersionEntity weaviateVersion = version();
        weaviateVersion.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "weaviate",
              "vectorProvisioningMode": "EXTERNAL_EXISTING",
              "vectorStoragePosture": "SHARED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "weaviateHost": "weaviate.internal"
            }
            """);
        Map<String, String> weaviateEnv = envMap(service.buildPlan(deployment, weaviateVersion).services().runtime().env());
        assertThat(weaviateEnv)
            .containsEntry("AI_PROVIDERS_WEAVIATE_NATIVE_MULTI_TENANCY_ENABLED", "true")
            .containsEntry("AI_PROVIDERS_WEAVIATE_TENANT_NAME", "tenant-retail");
        assertThat(weaviateEnv.get("AI_PROVIDERS_WEAVIATE_CLASS_PREFIX")).startsWith("CustomerAcme_");

        DeploymentVersionEntity milvusVersion = version();
        milvusVersion.setProviderConfigJson("""
            {
              "llmProvider": "openai",
              "embeddingProvider": "openai",
              "vectorStrategy": "milvus",
              "vectorProvisioningMode": "EXTERNAL_EXISTING",
              "vectorStoragePosture": "SHARED",
              "runtimeProfile": "runtime-managed",
              "connectorProfile": "connector-hosted",
              "milvusHost": "milvus.internal"
            }
            """);
        Map<String, String> milvusEnv = envMap(service.buildPlan(deployment, milvusVersion).services().runtime().env());
        assertThat(milvusEnv).containsEntry("AI_PROVIDERS_MILVUS_COLLECTION_PREFIX", "customer_acme__tenant_retail__");
    }

    @Test
    void buildPlanAddsMcpGatewayRuntimeEnvWhenActionsUseMcpToolAdapter() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        PlatformManagedProductServiceRepository productServiceRepository = mock(PlatformManagedProductServiceRepository.class);
        PlatformManagedProductServiceEntity gateway = new PlatformManagedProductServiceEntity();
        gateway.setServiceRef("mcp-execution-gateway");
        gateway.setServiceKind("MCP_EXECUTION_GATEWAY_SERVICE");
        gateway.setBaseUrl("https://mcp-gateway.example");
        gateway.setSecretName("MANAGED_PRODUCT_MCP_EXECUTION_GATEWAY_API_KEY");
        when(productServiceRepository.findByServiceRefIgnoreCase("mcp-execution-gateway")).thenReturn(Optional.of(gateway));
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        ReflectionTestUtils.setField(service, "platformManagedProductServiceRepository", productServiceRepository);
        DeploymentVersionEntity mcpVersion = version();
        mcpVersion.setActionsConfigJson("""
            {
              "actions": [
                {
                  "name": "shopify_search_catalog",
                  "adapterType": "mcp-tool",
                  "execution": {
                    "adapterType": "mcp-tool",
                    "mcp": {
                      "serverRef": "shopify-storefront",
                      "toolName": "search_catalog",
                      "auth": {
                        "mode": "API_KEY_HEADER_SECRET",
                        "secretRef": "MCP_SECRET_PRODUS_STAGING_MCP_API_KEY"
                      }
                    }
                  }
                }
              ]
            }
            """);

        Map<String, String> runtimeEnv = envMap(service.buildPlan(deployment(), mcpVersion).services().runtime().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_BASE_URL", "https://mcp-gateway.example")
            .containsEntry("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_API_KEY", "${secret:MANAGED_PRODUCT_MCP_EXECUTION_GATEWAY_API_KEY}")
            .containsEntry("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_API_KEY_HEADER", "X-MCP-GATEWAY-API-KEY")
            .containsEntry("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_EXECUTE_PATH", "/api/internal/mcp/actions/execute")
            .containsEntry("MCP_SECRET_PRODUS_STAGING_MCP_API_KEY", "${secret:MCP_SECRET_PRODUS_STAGING_MCP_API_KEY}");

        ShopifyStoreConnectionRepository storeRepository = mock(ShopifyStoreConnectionRepository.class);
        ShopifyStoreConnectionEntity store = new ShopifyStoreConnectionEntity();
        store.setDeploymentId("dep-123");
        store.setProductServiceId("psv-shopify-bridge");
        PlatformManagedProductServiceEntity bridge = new PlatformManagedProductServiceEntity();
        bridge.setId("psv-shopify-bridge");
        bridge.setServiceKind("SHOPIFY_BRIDGE_SERVICE");
        bridge.setSecretName("MANAGED_PRODUCT_SHOPIFY_BRIDGE_STAGING_API_KEY");
        when(storeRepository.findByDeploymentId("dep-123")).thenReturn(Optional.of(store));
        when(productServiceRepository.findById("psv-shopify-bridge")).thenReturn(Optional.of(bridge));
        ReflectionTestUtils.setField(service, "shopifyStoreConnectionRepository", storeRepository);

        mcpVersion.setActionsConfigJson("""
            {
              "actions": [
                {
                  "name": "shopify_get_orders",
                  "adapterType": "mcp-tool",
                  "execution": {
                    "mcp": {
                      "auth": {
                        "mode": "CUSTOMER_OAUTH_PKCE",
                        "tokenBroker": {
                          "apiKeySecretRef": "MCP_SECRET_SHOPIFY_BRIDGE_TOKEN_BROKER_API_KEY"
                        }
                      }
                    }
                  }
                }
              ]
            }
            """);

        var shopifyServices = service.buildPlan(deployment(), mcpVersion).services();
        assertThat(envMap(shopifyServices.runtime().env()))
            .containsEntry(
                "MCP_SECRET_SHOPIFY_BRIDGE_TOKEN_BROKER_API_KEY",
                "${secret:MANAGED_PRODUCT_SHOPIFY_BRIDGE_STAGING_API_KEY}"
            );
        assertThat(envMap(shopifyServices.restConnector().env()))
            .containsEntry(
                "SHOPIFY_BRIDGE_SHARED_SECRET",
                "${secret:MANAGED_PRODUCT_SHOPIFY_BRIDGE_STAGING_API_KEY}"
            );
    }

    @Test
    void mixedMcpConfigurationCannotInjectManagedConnectionKeysIntoRuntime() throws Exception {
        var service = new RailwayProvisioningPlanService(properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            mock(DeploymentArtifactService.class), new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class), new ObjectMapper());
        var config = new ObjectMapper().readTree("""
            {"mcpServers":[
              {"serverRef":"legacy","auth":{"secretRef":"MCP_SECRET_LEGACY"}},
              {"serverRef":"managed","connectionId":"owned","auth":{"secretRef":"MCP_SECRET_OWNED"}}
            ]}
            """);
        Set<String> refs = ReflectionTestUtils.invokeMethod(service, "collectMcpSecretRefs", config);
        assertThat(refs).containsExactly("MCP_SECRET_LEGACY");
    }

    @Test
    void buildPlanMaterializesBehaviorSpecificExecutionAndReviewContracts() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );

        DeploymentVersionEntity agentic = version();
        agentic.setBehaviorConfigJson("""
            {
              "schemaVersion": "loomai-deployment-behavior-v1",
              "type": "AGENTIC_SPECIALIST_TEAM",
              "contractVersion": 1,
              "executionExtensions": ["HUMAN_REVIEW"],
              "humanReview": {"actionProposals": {"enabled": true, "allowedActions": ["request_reviewed_action"],
                "targetLookup": {"action": "get_record", "parameter": "reference", "vectorSpace": "records"}}}
            }
            """);
        Map<String, String> agenticEnv = envMap(service.buildPlan(deployment(), agentic).services().runtime().env());
        assertThat(agenticEnv)
            .containsEntry("AI_EXECUTION_OUTPUT_FINALIZATION_MAX_ATTEMPTS", "2")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_ENABLED", "true")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_DURABLE_ENABLED", "true")
            .containsEntry(
                "AI_EXECUTION_MANIFEST_LOCATIONS",
                "classpath:ai-specialists/deployment-intelligence-team.yml,"
                    + "classpath:ai-specialists/deployment-knowledge-specialist.yml,"
                    + "classpath:ai-chains/deployment-intelligence-team.yml"
            )
            .containsEntry("LOOMAI_DEPLOYMENT_KNOWLEDGE_SPECIALIST_ENABLED", "true")
            .containsEntry("AI_EXECUTION_RECEIPTS_ENABLED", "true")
            .containsEntry("AI_EXECUTION_REVIEWS_ENABLED", "true")
            .containsEntry("APP_HUMAN_REVIEW_PROPOSALS_ENABLED", "true")
            .containsEntry("APP_HUMAN_REVIEW_PROPOSALS_ALLOWED_ACTIONS", "request_reviewed_action")
            .containsEntry("APP_HUMAN_REVIEW_PROPOSALS_TARGET_LOOKUP_ACTION", "get_record")
            .containsEntry("APP_HUMAN_REVIEW_PROPOSALS_TARGET_LOOKUP_PARAMETER", "reference")
            .containsEntry("APP_HUMAN_REVIEW_PROPOSALS_TARGET_LOOKUP_VECTOR_SPACE", "records")
            .containsEntry("LOOMAI_DEPLOYMENT_BEHAVIOR_TYPE", "AGENTIC_SPECIALIST_TEAM")
            .containsEntry("LOOMAI_DEPLOYMENT_COMPOSITION_HASH", "composition-hash-123")
            .containsEntry(
                "AI_SPECIALIST_CHAIN_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.chainEncryptionSecretName("dep-123") + "}"
            )
            .containsEntry(
                "AI_REVIEW_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.reviewEncryptionSecretName("dep-123") + "}"
            );

        DeploymentVersionEntity smartBrain = version();
        smartBrain.setBehaviorConfigJson("""
            {
              "schemaVersion": "loomai-deployment-behavior-v1",
              "type": "SMART_BRAIN",
              "contractVersion": 1,
              "executionExtensions": []
            }
            """);
        Map<String, String> smartBrainEnv = envMap(
            service.buildPlan(deployment(), smartBrain).services().runtime().env()
        );
        assertThat(smartBrainEnv)
            .containsEntry("AI_EXECUTION_OUTPUT_FINALIZATION_MAX_ATTEMPTS", "2")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_ENABLED", "false")
            .containsEntry("AI_EXECUTION_SPECIALIST_CHAINS_DURABLE_ENABLED", "false")
            .containsEntry(
                "AI_EXECUTION_MANIFEST_LOCATIONS",
                "classpath:ai-specialists/smart-brain-event-analyst.yml"
            )
            .containsEntry("LOOMAI_DEPLOYMENT_KNOWLEDGE_SPECIALIST_ENABLED", "false")
            .containsEntry("LOOMAI_SMART_BRAIN_ENABLED", "true")
            .containsEntry("AI_EXECUTION_ASYNC_REPOSITORY", "JDBC")
            .containsEntry("AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA", "false")
            .containsEntry("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", "dep-123")
            .containsEntry("AI_FABRIC_RUNTIME_TENANT_ID", "tenant-default")
            .containsEntry("LOOMAI_DEPLOYMENT_MANIFEST_URL", "https://platform.example/manifest.json")
            .containsEntry("LOOMAI_DEPLOYMENT_BEHAVIOR_TYPE", "SMART_BRAIN");
        assertThat(smartBrainEnv).doesNotContainKey("AI_SPECIALIST_CHAIN_ENCRYPTION_SECRET");
    }

    @Test
    void buildPlanCompilesTargetScopedDocumentBindingWithoutExposingSecretValues() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        PlatformSecretService secretService = mock(PlatformSecretService.class);
        when(secretService.isSecretPresent(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        DeploymentProviderResourceHandleRepository handleRepository =
            mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentProviderResourceHandleEntity binding = new DeploymentProviderResourceHandleEntity();
        binding.setId("dsh-docs");
        binding.setDeploymentId("dep-123");
        binding.setTargetProfileId("profile-docs");
        binding.setResourceKind(DeploymentDocumentStorageBindingService.RESOURCE_KIND);
        binding.setStatus("CONFIGURED");
        binding.setMetadataJson("""
            {
              "connectorType": "S3_COMPATIBLE_OBJECT_STORAGE",
              "endpointHost": "objects.customer.example",
              "pathStyleAccess": true,
              "objectVersioningAvailable": true,
              "allowInsecureEndpoint": false,
              "privateEndpointApproved": false
            }
            """);
        when(handleRepository.findById("dsh-docs")).thenReturn(Optional.of(binding));

        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            secretService,
            new ObjectMapper()
        );
        ReflectionTestUtils.setField(service, "deploymentProviderResourceHandleRepository", handleRepository);

        DeploymentVersionEntity documentVersion = version();
        documentVersion.setMarketplaceDatasetConfigJson("""
            {
              "datasets": [
                {
                  "datasetId": "document-knowledge",
                  "entityType": "document",
                  "ingestionMode": "EXTERNAL_DOCUMENT_STORAGE",
                  "handleRef": "documents/dep-123/document-knowledge",
                  "sourceConnector": {
                    "connectorType": "S3_COMPATIBLE_OBJECT_STORAGE",
                    "bindingRef": "dsh-docs"
                  },
                  "documentPolicy": {
                    "allowedExtensions": [".txt", ".json"],
                    "allowedMediaTypes": ["text/plain", "application/json"],
                    "jsonContentKeys": ["content", "text", "body"],
                    "allowedMetadataKeys": ["originalFilename", "locale", "sourceCategory"],
                    "maxSourceBytes": 1048576,
                    "maxSources": 100,
                    "maxTotalIndexedBytes": 104857600,
                    "maxChunksPerSource": 100,
                    "maxChunkCharacters": 8000,
                    "maxTotalCharacters": 250000,
                    "previewMaxChunks": 10,
                    "previewMaxCharactersPerChunk": 500,
                    "evidenceRetentionDays": 30,
                    "commandRetentionDays": 30,
                    "retentionBatchSize": 100,
                    "trustedAutoIndexingAllowed": false
                  }
                }
              ]
            }
            """);

        Map<String, String> runtimeEnv = envMap(
            service.buildPlan(deployment(), documentVersion, null, "profile-docs").services().runtime().env()
        );
        String managedPrefix = DeploymentDocumentStorageBindingService.secretKey("dep-123", "profile-docs");
        assertThat(runtimeEnv)
            .containsEntry("LOOMAI_DOCUMENTS_ENABLED", "true")
            .containsEntry("LOOMAI_DOCUMENTS_ENTITY_TYPE", "document")
            .containsEntry("LOOMAI_DOCUMENTS_ALLOWED_DATASET_IDS", "document-knowledge")
            .containsEntry("LOOMAI_DOCUMENTS_DATASET_HANDLE_REFS_JSON", "{\"document-knowledge\":\"documents/dep-123/document-knowledge\"}")
            .containsEntry("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "S3_COMPATIBLE_OBJECT_STORAGE")
            .containsEntry("LOOMAI_DOCUMENTS_BINDING_REF", "dsh-docs")
            .containsEntry("LOOMAI_DOCUMENTS_S3_ENDPOINT", "${secret:" + managedPrefix + "_ENDPOINT}")
            .containsEntry("LOOMAI_DOCUMENTS_S3_ACCESS_KEY", "${secret:" + managedPrefix + "_ACCESS_KEY}")
            .containsEntry("LOOMAI_DOCUMENTS_S3_SECRET_KEY", "${secret:" + managedPrefix + "_SECRET_KEY}")
            .containsEntry("LOOMAI_DOCUMENTS_S3_ALLOWED_ENDPOINT_HOST", "objects.customer.example")
            .containsEntry("LOOMAI_DOCUMENTS_S3_ALLOW_PRIVATE_ENDPOINT", "false")
            .containsEntry("LOOMAI_DOCUMENTS_MAX_SOURCE_BYTES", "1048576")
            .containsEntry("LOOMAI_DOCUMENTS_EVIDENCE_RETENTION", "P30D")
            .containsEntry("LOOMAI_DOCUMENTS_COMMAND_RETENTION", "P30D")
            .containsEntry("LOOMAI_DOCUMENTS_RETENTION_BATCH_SIZE", "100")
            .containsEntry("LOOMAI_DOCUMENTS_TRUSTED_AUTO_INDEXING_ALLOWED", "false");
        assertThat(runtimeEnv.values()).noneMatch(value -> value.contains("actual-secret-value"));

        binding.setMetadataJson(binding.getMetadataJson().replace("\"connectorType\":", "\"credentialsMode\":\"AWS_ROLE_BROKER\",\"storageConnectionId\":\"customer-aws\",\"connectorType\":"));
        var roleEnv=envMap(service.buildPlan(deployment(),documentVersion,null,"profile-docs").services().runtime().env());
        assertThat(roleEnv)
            .containsEntry("LOOMAI_DOCUMENTS_S3_READER_URL","${secret:"+managedPrefix+"_READER_URL}")
            .containsEntry("LOOMAI_DOCUMENTS_S3_READER_TOKEN","${secret:"+managedPrefix+"_READER_TOKEN}")
            .doesNotContainKeys("LOOMAI_DOCUMENTS_S3_ACCESS_KEY","LOOMAI_DOCUMENTS_S3_SECRET_KEY","LOOMAI_DOCUMENTS_S3_SESSION_TOKEN");
        assertThat(roleEnv.keySet()).noneMatch(key->key.contains("UPLOADER")||key.contains("UPLOAD_ROLE"));

        assertThatThrownBy(() -> service.buildPlan(deployment(), documentVersion, null, "profile-other"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .hasMessageContaining("ownership, target or lifecycle");
    }

    @Test
    void buildPlanCreatesDeploymentScopedIntegrationServiceAndPersistenceBindings() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        DeploymentVersionEntity integrationVersion = version();
        integrationVersion.setMarketplaceDatasetConfigJson(
            """
                {
                  "datasets": [{
                    "datasetId": "neutral-records",
                    "entityType": "neutral-record",
                    "ingestionMode": "EXTERNAL_SYNC_HTTP",
                    "customerBackendIngestion": {
                      "enabled": true,
                      "operations": ["UPSERT", "DELETE", "WORK_STATUS", "READINESS"]
                    }
                  }]
                }
                """
        );

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), integrationVersion);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(runtimeEnv)
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_ENABLED", "true")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_API_KEY_HEADER", "X-AIFABRIC-INTEGRATION-KEY")
            .containsEntry(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_API_KEY_VALUE",
                "${secret:" + DeploymentExecutionSecretService.integrationServiceApiKeyName("dep-123") + "}"
            )
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_DEPLOYMENT_ID", "dep-123")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_TENANT_ID", "tenant-default")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ENABLED", "true")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_DEPLOYMENT_ID", "dep-123")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_TENANT_ID", "tenant-default")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ALLOWED_UPSERT_ENTITY_TYPES", "neutral-record")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ALLOWED_DELETE_ENTITY_TYPES", "neutral-record")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ALLOWED_WORK_STATUS_ENTITY_TYPES", "neutral-record")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_WORK_STATUS_ENABLED", "true")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_READINESS_ENABLED", "true")
            .containsEntry("AI_DATA_SYNC_ALLOW_TRUSTED_PLATFORM_INTERNAL_SYNC_BYPASS", "true");
        assertThat(connectorEnv)
            .containsEntry("AI_FABRIC_RUNTIME_INTERNAL_BASE_URL", "https://runtime-dep-123.placeholder.local")
            .containsEntry(
                "AI_FABRIC_RUNTIME_INTEGRATION_SERVICE_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.integrationServiceApiKeyName("dep-123") + "}"
            )
            .containsEntry("REST_CONNECTOR_PERSISTENCE_ENABLED", "true")
            .containsEntry("REST_CONNECTOR_PERSISTENCE_SCHEMA", "integration_connector")
            .containsEntry("REST_CONNECTOR_DATABASE_ROLE", "integration_dep_123")
            .containsEntry("REST_CONNECTOR_JDBC_USERNAME", "integration_dep_123")
            .containsEntry(
                "REST_CONNECTOR_JDBC_PASSWORD",
                "${secret:" + DeploymentExecutionSecretService.integrationConnectorDatabasePasswordName("dep-123") + "}"
            );
    }

    @Test
    void buildPlanWiresConversationHandoverWithoutWideningDataSyncBypass() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        DeploymentVersionEntity handoverVersion = version();
        handoverVersion.setBehaviorConfigJson("""
            {
              "schemaVersion": "loomai-deployment-behavior-v1",
              "type": "CONVERSATIONAL",
              "contractVersion": 1,
              "executionExtensions": ["CONVERSATION_HANDOVER"],
              "conversationHandover": {
                "enabled": true,
                "channelBindingId": "basic-loomai-inbox",
                "intake": {
                  "anonymousAllowed": true,
                  "fields": [{"id": "email", "required": false}]
                },
                "channel": {
                  "providerBaseUrl": "https://inbox.example",
                  "providerApiKeySecretRef": "INBOX_PROVIDER_API_KEY",
                  "runtimeCallbackSigningSecretRef": "INBOX_RUNTIME_CALLBACK_SIGNING_SECRET",
                  "providerWebhookSigningSecretRef": "INBOX_PROVIDER_WEBHOOK_SIGNING_SECRET"
                }
              }
            }
            """);

        RailwayProvisioningPlanSummary plan = service.buildPlan(deployment(), handoverVersion);
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(runtimeEnv)
            .containsEntry("LOOMAI_CONVERSATION_HANDOVER_ENABLED", "true")
            .containsEntry("LOOMAI_CONVERSATION_HANDOVER_CHANNEL_BINDING_ID", "basic-loomai-inbox")
            .doesNotContainKey("LOOMAI_CONVERSATION_HANDOVER_DISPATCH_MAX_ATTEMPTS")
            .containsEntry("AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_ENABLED", "true")
            .containsEntry(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_API_KEY_VALUE",
                "${secret:" + DeploymentExecutionSecretService.integrationServiceApiKeyName("dep-123") + "}"
            )
            .containsEntry(
                "LOOMAI_CONVERSATION_HANDOVER_CALLBACK_SIGNING_SECRET",
                "${secret:INBOX_RUNTIME_CALLBACK_SIGNING_SECRET}"
            )
            .doesNotContainKey("AI_DATA_SYNC_ALLOW_TRUSTED_PLATFORM_INTERNAL_SYNC_BYPASS");
        assertThat(connectorEnv)
            .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED", "true")
            .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_BINDING_ID", "basic-loomai-inbox")
            .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_BASE_URL", "https://inbox.example")
            .doesNotContainKey("REST_CONNECTOR_CONVERSATION_CHANNEL_ADDITIONAL_RETRYABLE_PROVIDER_HTTP_STATUSES")
            .containsEntry(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_API_KEY",
                "${secret:INBOX_PROVIDER_API_KEY}"
            )
            .containsEntry(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_WEBHOOK_SIGNING_SECRET",
                "${secret:INBOX_PROVIDER_WEBHOOK_SIGNING_SECRET}"
            );
    }

    @Test
    void buildPlanRequiresManagedConversationBindingsInEachConsumingService() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123", "ver-123", "v1", "hash-123",
                "https://platform.example/actions.yml", "https://platform.example/entities.yml",
                "https://platform.example/routing.yml", "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        ManagedDependencyRuntimeEnvironmentResolver resolver = mock(ManagedDependencyRuntimeEnvironmentResolver.class);
        when(resolver.resolve("dep-123", "dtp-staging", "ver-123", "a".repeat(64))).thenReturn(
            new ManagedDependencyLifecycleService.RuntimeEnvironmentProjection(
                Map.of("MANAGED_INBOX_CALLBACK_SIGNING_SECRET", "${secret:owned-inbox-callback}"),
                Map.of(
                    "MANAGED_INBOX_BASE_URL", "https://owned-inbox.example",
                    "MANAGED_INBOX_BINDING_ID", "owned-inbox-binding",
                    "MANAGED_INBOX_CALLBACK_SIGNING_SECRET", "${secret:owned-inbox-callback}",
                    "MANAGED_INBOX_API_KEY", "${secret:owned-inbox-api}",
                    "MANAGED_INBOX_WEBHOOK_SIGNING_SECRET", "${secret:owned-inbox-webhook}"
                )
            )
        );
        ReflectionTestUtils.setField(service, "managedDependencyRuntimeEnvironmentResolver", resolver);
        DeploymentVersionEntity handoverVersion = version();
        handoverVersion.setBehaviorConfigJson("""
            {
              "schemaVersion": "loomai-deployment-behavior-v1",
              "type": "CONVERSATIONAL",
              "contractVersion": 1,
              "executionExtensions": ["CONVERSATION_HANDOVER"],
              "conversationHandover": {
                "enabled": true,
                "channelBindingId": "${MANAGED_INBOX_BINDING_ID}",
                "intake": {"anonymousAllowed": true, "fields": []},
                "channel": {
                  "providerBaseUrl": "${MANAGED_INBOX_BASE_URL}",
                  "providerApiKeySecretRef": "MANAGED_INBOX_API_KEY",
                  "runtimeCallbackSigningSecretRef": "MANAGED_INBOX_CALLBACK_SIGNING_SECRET",
                  "providerWebhookSigningSecretRef": "MANAGED_INBOX_WEBHOOK_SIGNING_SECRET"
                }
              }
            }
            """);

        assertThatThrownBy(() -> service.buildPlan(
            deployment(), handoverVersion, null, "dtp-staging", "a".repeat(64)
        )).isInstanceOf(IllegalStateException.class)
            .hasMessage("DEPENDENCY_RUNTIME_BINDING_MISSING:MANAGED_INBOX_BINDING_ID");
        when(resolver.resolve("dep-123", "dtp-staging", "ver-123", "a".repeat(64))).thenReturn(
            new ManagedDependencyLifecycleService.RuntimeEnvironmentProjection(
                Map.of("MANAGED_INBOX_CALLBACK_SIGNING_SECRET", "${secret:owned-inbox-callback}",
                    "MANAGED_INBOX_BINDING_ID", "owned-inbox-binding"),
                Map.of("MANAGED_INBOX_BASE_URL", "https://owned-inbox.example",
                    "MANAGED_INBOX_BINDING_ID", "owned-inbox-binding",
                    "MANAGED_INBOX_CALLBACK_SIGNING_SECRET", "${secret:owned-inbox-callback}",
                    "MANAGED_INBOX_API_KEY", "${secret:owned-inbox-api}",
                    "MANAGED_INBOX_WEBHOOK_SIGNING_SECRET", "${secret:owned-inbox-webhook}")
            )
        );
        RailwayProvisioningPlanSummary plan = service.buildPlan(
            deployment(), handoverVersion, null, "dtp-staging", "a".repeat(64)
        );
        Map<String, String> runtimeEnv = envMap(plan.services().runtime().env());
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(runtimeEnv)
            .containsEntry("MANAGED_INBOX_BINDING_ID", "owned-inbox-binding")
            .containsEntry("MANAGED_INBOX_CALLBACK_SIGNING_SECRET", "${secret:owned-inbox-callback}")
            .containsEntry(
                "LOOMAI_CONVERSATION_HANDOVER_CALLBACK_SIGNING_SECRET",
                "${MANAGED_INBOX_CALLBACK_SIGNING_SECRET}"
            );
        assertThat(connectorEnv)
            .containsEntry("MANAGED_INBOX_BASE_URL", "https://owned-inbox.example")
            .containsEntry("MANAGED_INBOX_API_KEY", "${secret:owned-inbox-api}")
            .containsEntry("MANAGED_INBOX_WEBHOOK_SIGNING_SECRET", "${secret:owned-inbox-webhook}")
            .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_BASE_URL", "${MANAGED_INBOX_BASE_URL}")
            .containsEntry("REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_API_KEY", "${MANAGED_INBOX_API_KEY}")
            .containsEntry(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_WEBHOOK_SIGNING_SECRET",
                "${MANAGED_INBOX_WEBHOOK_SIGNING_SECRET}"
            );
    }

    @Test
    void buildPlanUsesOwnedManagedBindingInsteadOfResolvingManagedPlaceholderAsPlatformSecret() {
        DeploymentArtifactService artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123",
                "ver-123",
                "v1",
                "hash-123",
                "https://platform.example/actions.yml",
                "https://platform.example/entities.yml",
                "https://platform.example/routing.yml",
                "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        RailwayProvisioningPlanService service = new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
        ManagedDependencyRuntimeEnvironmentResolver resolver = mock(ManagedDependencyRuntimeEnvironmentResolver.class);
        when(resolver.resolve("dep-123", "dtp-staging", "ver-123", "a".repeat(64))).thenReturn(
            new ManagedDependencyLifecycleService.RuntimeEnvironmentProjection(
                Map.of(),
                Map.of("MANAGED_CUSTOMER_BACKEND_API_KEY", "${secret:owned-customer-backend-key}")
            )
        );
        ReflectionTestUtils.setField(service, "managedDependencyRuntimeEnvironmentResolver", resolver);
        DeploymentVersionEntity version = version();
        version.setRoutingConfigJson(
            """
                {
                  "connector": {
                    "upstream": {
                      "base-url": "https://customer.example",
                      "auth": {
                        "type": "API_KEY",
                        "header": "X-CUSTOMER-KEY",
                        "value": "${MANAGED_CUSTOMER_BACKEND_API_KEY}"
                      }
                    }
                  },
                  "actions": {}
                }
                """
        );

        RailwayProvisioningPlanSummary plan = service.buildPlan(
            deployment(), version, null, "dtp-staging", "a".repeat(64)
        );
        Map<String, String> connectorEnv = envMap(plan.services().restConnector().env());

        assertThat(connectorEnv)
            .containsEntry(
                "MANAGED_CUSTOMER_BACKEND_API_KEY",
                "${secret:owned-customer-backend-key}"
            );
    }

    private RailwayProvisioningPlanService executorOverridePlanService() {
        var artifactService = mock(DeploymentArtifactService.class);
        when(artifactService.workflowAssistanceArtifactUrl(org.mockito.ArgumentMatchers.any()))
            .thenReturn("https://platform.example/workflow.json");
        when(artifactService.toBundleSummary(org.mockito.ArgumentMatchers.any())).thenReturn(
            new DeploymentArtifactBundleSummary(
                "dep-123", "ver-123", "v1", "hash-123",
                "https://platform.example/actions.yml", "https://platform.example/entities.yml",
                "https://platform.example/routing.yml", "https://platform.example/prompts.json",
                "https://platform.example/manifest.json"
            )
        );
        return new RailwayProvisioningPlanService(
            properties(),
            new PlatformDeliveryProperties("https://platform.example", true, Duration.ofDays(3650)),
            artifactService,
            new DeploymentSourceResolver(properties()),
            mock(PlatformSecretService.class),
            new ObjectMapper()
        );
    }

    private Map<String, String> envMap(java.util.List<RailwayEnvVarSummary> env) {
        return env.stream().collect(Collectors.toMap(RailwayEnvVarSummary::key, RailwayEnvVarSummary::value));
    }

    private PlatformProvisioningProperties properties() {
        return new PlatformProvisioningProperties(
            "RAILWAY_API",
            "https://backboard.railway.com/graphql/v2",
            "token",
            "mahmoudashraf/AI-Fabric-Framework",
            "main",
            "dev",
            "workspace-123",
            "ai-infrastructure-module/ai-fabric-runtime",
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector",
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile",
            "runtime",
            "rest-connector",
            32,
            "https://ai-fabric.dev,http://localhost:8080",
            "https://*lovable*",
            true,
            false,
            60_000,
            Duration.ofSeconds(5),
            Duration.ofMinutes(10)
        );
    }

    private DeploymentEntity deployment() {
        DeploymentEntity deployment = new DeploymentEntity();
        deployment.setId("dep-123");
        deployment.setName("Sample Commerce Dev");
        deployment.setEnvironmentName("dev");
        deployment.setCustomerId("customer-default");
        deployment.setTenantId("tenant-default");
        deployment.setTemplateId("dev-openai-lucene");
        deployment.setStatus("DRAFT");
        deployment.setCreatedAt(Instant.parse("2026-03-29T00:00:00Z"));
        deployment.setUpdatedAt(Instant.parse("2026-03-29T00:00:00Z"));
        return deployment;
    }

    private DeploymentVersionEntity version() {
        DeploymentVersionEntity version = new DeploymentVersionEntity();
        version.setId("ver-123");
        version.setDeploymentId("dep-123");
        version.setSourceDraftId("drf-123");
        version.setVersionLabel("v1");
        version.setStatus("PUBLISHED");
        version.setConfigHash("hash-123");
        version.setAiFabricFrameworkVersion("0.8.41");
        version.setEntityConfigContractVersion("AI_ENTITY_CONFIG_V0_4");
        version.setReindexRequired(false);
        version.setActionsConfigJson("{\"actions\":[]}");
        version.setEntityConfigJson("{\"ai-config\":{\"vector-dimensions\":512},\"ai-entities\":{}}");
        version.setRoutingConfigJson("{\"connector\":{},\"actions\":{}}");
        version.setProviderConfigJson("{\"llmProvider\":\"openai\",\"embeddingProvider\":\"openai\"}");
        version.setSecurityConfigJson("{\"authzMode\":\"REMOTE_HTTP\",\"authzBaseUrl\":\"https://customer.example\"}");
        version.setBehaviorConfigJson("""
            {
              "schemaVersion": "loomai-deployment-behavior-v1",
              "type": "CONVERSATIONAL",
              "contractVersion": 1,
              "executionExtensions": []
            }
            """);
        version.setCompositionProvenanceJson("""
            {
              "schemaVersion": "loomai-composition-provenance-v1",
              "compositionHash": "composition-hash-123"
            }
            """);
        version.setActionsArtifactYaml("actions: []");
        version.setEntityArtifactYaml("ai-entities: {}");
        version.setRoutingArtifactYaml("actions: {}");
        version.setManifestJson("""
            {
              "aiFabricFrameworkVersion": "0.8.41",
              "entityConfigContractVersion": "AI_ENTITY_CONFIG_V0_4",
              "entityConfigHash": "entity-hash-123"
            }
            """);
        version.setPublishedAt(Instant.parse("2026-03-29T00:00:00Z"));
        return version;
    }

    private PlatformManagedProductServiceEntity productService(String id) {
        PlatformManagedProductServiceEntity entity = new PlatformManagedProductServiceEntity();
        entity.setId(id);
        entity.setServiceKind("SHOPIFY_BRIDGE_SERVICE");
        entity.setSecretName("SHOPIFY_BRIDGE_SHARED_SECRET_PROD");
        entity.setCreatedAt(Instant.parse("2026-03-29T00:00:00Z"));
        entity.setUpdatedAt(Instant.parse("2026-03-29T00:00:00Z"));
        return entity;
    }
}
