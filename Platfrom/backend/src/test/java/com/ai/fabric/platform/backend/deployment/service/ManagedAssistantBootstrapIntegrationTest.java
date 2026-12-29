package com.ai.fabric.platform.backend.deployment.service;

import static org.assertj.core.api.Assertions.*;

import com.ai.fabric.platform.backend.assistant.AuthoringProperties;
import com.ai.fabric.platform.backend.assistant.SelfHostedManagedAssistantBootstrap;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.assistant.ConfigurationAssistantTemplate;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.CreateDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentDraftRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformTestSecurity;
import com.ai.fabric.platform.backend.tenant.entity.PlatformCustomerEntity;
import com.ai.fabric.platform.backend.tenant.entity.PlatformTenantEntity;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import com.ai.fabric.platform.backend.tenant.repository.PlatformTenantRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(properties = {"platform.bootstrap.sample-enabled=false", "platform.auth.bootstrap-admin-enabled=false",
    "platform.assistant.deployment-id=dep-00000a11", "platform.assistant.fleet-target-id=dtp-fleet-test",
    "platform.assistant.platform-base-url=https://platform.example.test",
    "spring.datasource.url=jdbc:h2:mem:managed-assistant-bootstrap;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE"})
@ActiveProfiles("test")
@Transactional
class ManagedAssistantBootstrapIntegrationTest {
    @Autowired DeploymentService service;
    @Autowired DeploymentRepository deployments;
    @Autowired DeploymentDraftRepository drafts;
    @Autowired DeploymentVersionRepository versions;
    @Autowired PlatformCustomerRepository customers;
    @Autowired PlatformTenantRepository tenants;
    @Autowired ConfigurationAssistantTemplate template;
    @Autowired AuthoringProperties fleet;
    @Autowired SelfHostedManagedAssistantBootstrap bootstrap;
    @Autowired PlatformSecretService secrets;
    @Autowired ObjectMapper mapper;
    @Autowired EntityManager entities;
    AuthoringProperties settings;

    @BeforeEach void prepare() {
        PlatformTestSecurity.authenticateAsPlatformAdmin();
        var owner = owner(true);
        settings = new AuthoringProperties();
        settings.setDeploymentId("dep-bootstrap-" + UUID.randomUUID());
        settings.setCustomerId(owner.customerId()); settings.setTenantId(owner.tenantId());
    }
    @AfterEach void clearAuthentication() { PlatformTestSecurity.clearAuthentication(); }

    @Test void fleetTemplatePublishesAnEmbeddedAutonomousTeamWithNormalPrivateAuthority() throws Exception {
        var legacy = new AuthoringProperties();
        owner(true, legacy.getCustomerId(), legacy.getTenantId());
        service.createManagedConfigurationAssistant("staging", legacy, template);
        assertThat(fleet.getCustomerId()).isEqualTo(legacy.getCustomerId());
        assertThat(fleet.getTenantId()).isNotEqualTo(legacy.getTenantId());
        var target = new DeploymentTargetProfileEntity();
        target.setId(fleet.getFleetTargetId());
        target.setName("Private embedded");
        target.setSourceStrategy("IMAGE_SOURCE");
        target.setEnvironmentName("staging");
        target.setProviderType(DeploymentProviderType.COOLIFY);
        target.setResourceDefaultsJson("{\"allowEmbeddedConnector\":true,\"runtimeDatabaseMode\":\"COOLIFY_POSTGRES\"}");
        target.setProviderConfigJson("{}");
        target.setNetworkPolicyJson("{}");
        target.setCreatedAt(Instant.now());
        target.setUpdatedAt(Instant.now());
        target.setActive(true);
        entities.persist(target);
        var request = new SelfHostedManagedAssistantBootstrap.Install(target.getId());
        var installed = bootstrap.installFleetDraft(request, "staging");
        entities.flush();
        entities.clear();
        assertThat(deployments.findById(legacy.getDeploymentId()).orElseThrow().getTenantId()).isEqualTo(legacy.getTenantId());
        assertThat(deployments.findById(installed.deploymentId()).orElseThrow().getTenantId()).isEqualTo(fleet.getTenantId());
        var callback = secrets.resolveSecretForDeployment(fleet.getApiKeySecretRef(), installed.deploymentId(), target.getId());
        assertThat(callback).isNotBlank();
        assertThat(bootstrap.installFleetDraft(request, "staging")).isEqualTo(installed);
        assertThat(secrets.resolveSecret(fleet.getApiKeySecretRef())).isEqualTo(callback);
        var published = service.publishDraft(installed.draftId());
        var version = versions.findById(published.id()).orElseThrow();
        var workflow = mapper.readTree(version.getBehaviorConfigJson()).path("workflowAssistance");
        var provider = mapper.readTree(version.getProviderConfigJson());
        var security = mapper.readTree(version.getSecurityConfigJson());
        assertThat(ConnectorPlacement.from(provider)).isEqualTo(ConnectorPlacement.EMBEDDED);
        assertThat(provider.path("aiStateStorageMode").asText()).isEqualTo("MANAGED_POSTGRES");
        assertThat(security.path("publicRuntimeBootstrapEnabled").asBoolean(true)).isFalse();
        assertThat(ManagedDeploymentProfileCatalog.connectorApiKeyEnabled(security)).isTrue();
        assertThat(workflow.at("/compiled/goal/enabled").asBoolean()).isTrue();
        assertThat(workflow.at("/compiled/managedTeam/version").asInt()).isEqualTo(1);
        assertThat(workflow.at("/compiled/profiles").size()).isGreaterThan(1);
    }

    @Test void newInternalAssistantSeedsOnlyTheGenerationBudgetWithItsExistingModelAndAuthority() throws Exception {
        service.createManagedConfigurationAssistant("staging", settings, template);
        var deployment = deployments.findById(settings.getDeploymentId()).orElseThrow();
        var draft = drafts.findById(deployment.getActiveDraftId()).orElseThrow();
        var provider = mapper.readTree(draft.getProviderConfigJson());
        assertThat(provider.path("generationMaxTokens").asInt()).isEqualTo(8192);
        assertThat(provider.path("generationLlmProvider").asText()).isEqualTo("openai");
        assertThat(provider.path("generationModel").asText()).isEqualTo("gpt-5.4-mini");
        assertThat(provider.path("openaiModel").asText()).isEqualTo("gpt-5.4-mini");
        assertThat(provider.path("openaiMaxTokens").asInt()).isEqualTo(ManagedBrainQualityDefaults.openAiMaxTokens());
        assertThat(provider.path("generationTimeout").asInt()).isEqualTo(40);
        assertThat(provider.path("canonicalConversationsEnabled").asBoolean()).isTrue();
        assertThat(mapper.readTree(draft.getBehaviorConfigJson()).path("workflowAssistance"))
            .isEqualTo(template.behavior().path("workflowAssistance"));
        var security = mapper.readTree(draft.getSecurityConfigJson());
        assertThat(security.path("authzMode").asText()).isEqualTo("ALLOW_VERIFIED");
        assertThat(security.path("publicRuntimeBootstrapEnabled").asBoolean(true)).isFalse();
        assertThat(deployment.getCustomerId()).isEqualTo(settings.getCustomerId());
        assertThat(deployment.getTenantId()).isEqualTo(settings.getTenantId());
        assertThat(deployment.getTemplateId()).isEqualTo("managed-configuration-assistant");
        assertThat(deployment.getStatus()).isEqualTo("DRAFT");
        assertThat(deployment.getActiveVersionId()).isNull();
        assertThat(deployment.getRuntimeBaseUrl()).isNull();
        assertThat(versions.countByDeploymentId(deployment.getId())).isZero();
    }

    @ParameterizedTest @ValueSource(ints = {1536, 4096, 8192})
    void retainedInternalDraftPublishedVersionAndServiceIdentityAreNeverReset(int retainedBudget) throws Exception {
        service.createManagedConfigurationAssistant("staging", settings, template);
        var deployment = deployments.findById(settings.getDeploymentId()).orElseThrow();
        var draft = drafts.findById(deployment.getActiveDraftId()).orElseThrow();
        var published = new DeploymentVersionEntity(); BeanUtils.copyProperties(draft, published);
        published.setId("ver-retained"); published.setSourceDraftId(draft.getId()); published.setVersionLabel("v1");
        published.setStatus("PUBLISHED"); published.setConfigHash("retained-published-hash");
        published.setPublishedAt(Instant.parse("2026-11-20T12:00:00Z")); published.setAiFabricFrameworkVersion("0.8.69");
        published.setActionsArtifactYaml("actions: []"); published.setEntityArtifactYaml("entities: []");
        published.setRoutingArtifactYaml("actions: {}"); published.setManifestJson("{}");
        var legacy = (ObjectNode) mapper.readTree(published.getProviderConfigJson()); legacy.put("generationMaxTokens", 4096);
        published.setProviderConfigJson(legacy.toString()); versions.saveAndFlush(published);
        var custom = (ObjectNode) mapper.readTree(draft.getProviderConfigJson());
        custom.put("generationMaxTokens", retainedBudget).put("generationModel", "retained-model")
            .put("generationApiKeySecretRef", "RETAINED_OWN_KEY").putObject("futureSetting").put("keep", true);
        draft.setProviderConfigJson(custom.toString()); draft.setPromptConfigJson("{\"systemPrompt\":\"Retained manual prompt\"}");
        draft.setCreatedAt(Instant.parse("2026-11-20T12:00:00.123456789Z"));
        draft.setUpdatedAt(Instant.parse("2026-11-20T12:01:00.987654321Z"));
        drafts.saveAndFlush(draft);
        deployment.setActiveVersionId(published.getId()); deployment.setStatus("ACTIVE");
        deployment.setRuntimeBaseUrl("https://retained-runtime.example.test"); deployments.saveAndFlush(deployment);
        // Compare persisted rows on both sides, including the database's timestamp precision.
        entities.flush(); entities.clear();
        JsonNode beforeDraft = mapper.valueToTree(drafts.findById(draft.getId()).orElseThrow());
        JsonNode beforeVersion = mapper.valueToTree(versions.findById(published.getId()).orElseThrow());
        JsonNode beforeDeployment = mapper.valueToTree(deployments.findById(deployment.getId()).orElseThrow());
        long draftCount = drafts.count(); entities.clear();
        service.createManagedConfigurationAssistant("staging", settings, template);
        entities.flush(); entities.clear();
        assertThat(mapper.<JsonNode>valueToTree(drafts.findById(draft.getId()).orElseThrow())).isEqualTo(beforeDraft);
        assertThat(mapper.<JsonNode>valueToTree(versions.findById(published.getId()).orElseThrow())).isEqualTo(beforeVersion);
        assertThat(mapper.<JsonNode>valueToTree(deployments.findById(deployment.getId()).orElseThrow())).isEqualTo(beforeDeployment);
        assertThat(drafts.count()).isEqualTo(draftCount);
        assertThat(versions.countByDeploymentId(deployment.getId())).isOne();
    }

    @Test void ordinaryCustomerBootstrapKeepsItsExistingProviderDefaults() throws Exception {
        var before = ordinary("Before managed bootstrap");
        service.createManagedConfigurationAssistant("staging", settings, template);
        var after = ordinary("After managed bootstrap");
        assertThat(after).isEqualTo(before);
        assertThat(after.has("generationMaxTokens")).isFalse();
        assertThat(after.path("openaiMaxTokens").asInt()).isEqualTo(ManagedBrainQualityDefaults.openAiMaxTokens());
        assertThat(after.path("openaiModel").asText()).isEqualTo(ManagedBrainQualityDefaults.openAiModel());
    }

    @Test void newBareBrainHasPrivateTargetAuthorityAndDoesNotRequireAnUnconfiguredExternalPolicy() throws Exception {
        var owner = owner(false);
        var created = service.createDeploymentConfiguration(new CreateDeploymentRequest("Private bare Brain", "staging",
            "dev-openai-lucene", "default", null, owner.customerId(), owner.tenantId(), "CONVERSATIONAL"));
        var deployment = deployments.findById(created.id()).orElseThrow();
        var draft = drafts.findById(deployment.getActiveDraftId()).orElseThrow();
        var security = mapper.readTree(draft.getSecurityConfigJson());
        assertThat(security.path("targetScopedAuthorityEnabled").asBoolean()).isTrue();
        assertThat(security.path("authzMode").asText()).isEqualTo("ALLOW_VERIFIED");
        assertThat(security.path("publicRuntimeBootstrapEnabled").asBoolean(true)).isFalse();
        assertThat(security.has("publicRuntimeTokenIssuer")).isFalse();
        assertThat(security.has("authzBaseUrl")).isFalse();
        assertThat(deployment.getRuntimeBaseUrl()).isNull();
        assertThat(versions.countByDeploymentId(created.id())).isZero();
        assertThat(mapper.readTree(deployment.getTemplateDefaultsJson()).path("securityConfig")).isEqualTo(security);
    }

    @Test void bootstrapStillRequiresAnAdministratorBeforeCreatingAnInternalDeployment() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new PlatformPrincipal("customer@example.test", PlatformRole.CUSTOMER_ADMIN, "Customer", "TEST"), null, List.of()));
        assertThatThrownBy(() -> service.createManagedConfigurationAssistant("staging", settings, template))
            .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(deployments.existsById(settings.getDeploymentId())).isFalse();
    }

    @ParameterizedTest @ValueSource(strings = {"customer", "tenant", "environment"})
    void retainedInternalOwnershipAndEnvironmentCannotBeRebound(String boundary) {
        service.createManagedConfigurationAssistant("staging", settings, template);
        if (boundary.equals("customer")) settings.setCustomerId("foreign-customer");
        if (boundary.equals("tenant")) settings.setTenantId("foreign-tenant");
        assertThatThrownBy(() -> service.createManagedConfigurationAssistant(boundary.equals("environment") ? "production" : "staging", settings, template))
            .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    private JsonNode ordinary(String name) throws Exception {
        var owner = owner(false);
        var created = service.createDeploymentConfiguration(new CreateDeploymentRequest(name, "staging", "dev-openai-lucene", "default",
            null, owner.customerId(), owner.tenantId(), "CONVERSATIONAL"));
        var deployment = deployments.findById(created.id()).orElseThrow();
        return mapper.readTree(drafts.findById(deployment.getActiveDraftId()).orElseThrow().getProviderConfigJson());
    }
    private Owner owner(boolean managed) {
        String suffix = UUID.randomUUID().toString();
        return owner(managed, "cus-" + suffix, "ten-" + suffix);
    }
    private Owner owner(boolean managed, String customerId, String tenantId) {
        String suffix = UUID.randomUUID().toString(); Instant now = Instant.now();
        var customer = new PlatformCustomerEntity(); customer.setId(customerId); customer.setSlug("customer-" + suffix);
        customer.setName("Bootstrap fixture"); customer.setStatus("ACTIVE"); customer.setPlatformManaged(managed);
        customer.setCreatedAt(now); customer.setUpdatedAt(now); customers.saveAndFlush(customer);
        var tenant = new PlatformTenantEntity(); tenant.setId(tenantId); tenant.setSlug("tenant-" + suffix);
        tenant.setCustomerId(customer.getId()); tenant.setName("Bootstrap fixture"); tenant.setStatus("ACTIVE"); tenant.setPlatformManaged(managed);
        tenant.setCreatedAt(now); tenant.setUpdatedAt(now); tenants.saveAndFlush(tenant);
        return new Owner(customer.getId(), tenant.getId());
    }
    private record Owner(String customerId, String tenantId) { }
}
