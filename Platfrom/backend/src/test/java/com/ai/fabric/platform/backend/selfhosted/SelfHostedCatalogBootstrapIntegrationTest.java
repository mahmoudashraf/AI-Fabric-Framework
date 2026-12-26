package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderCredentialEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderCredentialRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentBindingResolver;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.tenant.entity.PlatformCustomerEntity;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.flyway.target=120.36.2",
    "platform.installation.mode=SELF_HOSTED",
    "platform.installation.bootstrap-token=local-catalogue-test-setup-token-at-least-32-characters",
    "platform.installation.secret-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "platform.auth.enabled=true", "platform.auth.api-key-enabled=false", "platform.auth.session-enabled=true",
    "platform.auth.customer-supabase.enabled=false", "platform.auth.supabase.enabled=false",
    "platform.auth.bootstrap-admin-enabled=false", "platform.bootstrap.sample-enabled=false",
    "platform.customer-self-service.trusted-servers.CUSTOMER_STAGING.uuid=local-server",
    "platform.customer-self-service.trusted-servers.CUSTOMER_STAGING.address=127.0.0.1",
    "platform.customer-self-service.trusted-servers.CUSTOMER_STAGING.reported-address=127.0.0.1",
    "platform.customer-self-service.trusted-servers.CUSTOMER_PRODUCTION.uuid=local-server",
    "platform.customer-self-service.trusted-servers.CUSTOMER_PRODUCTION.address=127.0.0.1",
    "platform.customer-self-service.trusted-servers.CUSTOMER_PRODUCTION.reported-address=127.0.0.1",
    "platform.customer-self-service.evidence-max-age-seconds=600"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SelfHostedCatalogBootstrapIntegrationTest {
    private static final String DATABASE = "jdbc:h2:mem:self-hosted-catalogue-" + UUID.randomUUID()
        + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";

    @DynamicPropertySource static void isolatedDatabase(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> DATABASE);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SelfHostedIdentityService identities;
    @Autowired SelfHostedCatalogBootstrapService catalogue;
    @Autowired DeploymentRepository deployments;
    @Autowired DeploymentTargetProfileRepository targets;
    @Autowired DeploymentProviderCredentialRepository credentials;
    @Autowired PlatformCustomerRepository customers;
    @Autowired DeploymentDocumentBindingResolver documentBindings;
    @Autowired com.ai.fabric.platform.backend.secret.service.PlatformSecretService secrets;
    private SelfHostedIdentityService.BootstrapResult owner;
    private Cookie cookie;

    @BeforeTransaction void prepareFixture() {
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> seedCatalogue());
    }

    private void seedCatalogue() {
        seedOnce("mkv-template-document-knowledge-assistant-v1", "db/migration/V148__document_knowledge_marketplace_products.sql");
        seedOnce("mkv-template-document-knowledge-assistant-v1-1", "db/migration/V149__document_knowledge_durable_vector_template.sql");
    }

    private void seedOnce(String versionId, String resource) {
        if (jdbc.queryForObject("select count(*) from platform_marketplace_plugin_versions where id = ?",
            Long.class, versionId) != 0) return;
        new ResourceDatabasePopulator(new ClassPathResource(resource)).execute(Objects.requireNonNull(jdbc.getDataSource()));
    }

    @BeforeEach void initialize() throws Exception {
        jdbc.update("delete from platform_local_installation");
        jdbc.update("insert into platform_local_installation (id, initialized) values ('local', false)");
        owner = identities.bootstrap("local-catalogue-test-setup-token-at-least-32-characters",
            new SelfHostedIdentityService.BootstrapRequest("admin@catalogue.test", "Instance admin", "AdminPassword123!",
                "owner@catalogue.test", "Workspace owner", "OwnerPassword123!", "Local company"));
        var login = mvc.perform(post("/api/platform/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"owner@catalogue.test\",\"password\":\"OwnerPassword123!\"}"))
            .andExpect(status().isOk()).andReturn().getResponse();
        cookie = login.getCookie("platform_session");
        catalogue.reconcile();
    }

    @Test void fixtureSeedingIsRepeatableWithoutReplacingPublishedDefinitions() {
        var definitions = jdbc.queryForList("select id, manifest_json from platform_marketplace_plugin_versions order by id");
        seedCatalogue();
        seedCatalogue();
        assertThat(jdbc.queryForList("select id, manifest_json from platform_marketplace_plugin_versions order by id"))
            .isEqualTo(definitions);
    }

    @Test void normalCustomerCreatesTenStandaloneBrainsAndBothTemplatesWithoutHostedGrantsOrReleases() throws Exception {
        for (int i = 0; i < 10; i++) create("standard", "Standalone " + i);
        create("ai-customer-experience", "Customer Experience");
        create("ai-support-experience", "Support knowledge");
        mvc.perform(get("/api/customer-self-service/deployments").cookie(cookie)).andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(12))).andExpect(jsonPath("$[*].status", everyItem(is("DRAFT"))));
        assertThat(deployments.findByCustomerIdAndArchivedAtIsNullOrderByUpdatedAtDesc(owner.customerId())).hasSize(12);
        for (String table : new String[] { "platform_customer_offer_entitlements", "platform_customer_offer_deployments",
            "platform_customer_offers", "platform_deployment_versions", "platform_deployment_releases", "deployment_source_artifacts" }) {
            assertThat(jdbc.queryForObject("select count(*) from " + table, Long.class)).as(table).isZero();
        }
    }

    @Test void registeredLocalTargetsGetSeparateMountedBindingsBeforeAnyPublish() throws Exception {
        registerTargetFixtures();
        String id = create("ai-customer-experience", "Local documents").path("id").asText();
        mvc.perform(get("/api/deployments/{id}/document-storage-bindings", id).cookie(cookie))
            .andExpect(status().isOk());
        var draft = mvc.perform(get("/api/deployments/{id}/draft", id).cookie(cookie))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode config = mapper.readTree(draft);
        assertThat(config.at("/providerConfig/vectorStrategy").asText()).isEqualTo("lucene");
        assertThat(config.at("/providerConfig/connectorPlacement").asText()).isEqualTo("EMBEDDED");
        JsonNode dataset = config.at("/marketplaceDatasetConfig/datasets/0");
        assertThat(dataset.path("storageScope").asText()).isEqualTo("CUSTOMER_SCOPED");
        assertThat(dataset.at("/sourceConnector/storageOwnership").asText()).isEqualTo("BOUND_CONNECTION");
        assertThat(dataset.at("/sourceConnector/connectorType").asText()).isEqualTo("MOUNTED_FOLDER");
        assertThat(dataset.at("/sourceConnector/bindingRef").asText()).isEqualTo("slot:document-storage");
        var stage = documentBindings.resolve(id, SelfHostedCatalogBootstrapService.STAGING_TARGET, "slot:document-storage");
        var prod = documentBindings.resolve(id, SelfHostedCatalogBootstrapService.PRODUCTION_TARGET, "slot:document-storage");
        assertThat(stage.getId()).isNotEqualTo(prod.getId());
        var version = new DeploymentVersionEntity();
        version.setId("unsaved-snapshot-fixture"); version.setDeploymentId(id);
        version.setMarketplaceDatasetConfigJson(config.path("marketplaceDatasetConfig").toString());
        var deployment = deployments.findById(id).orElseThrow();
        var stageSnapshot = documentBindings.snapshot(deployment, version, SelfHostedCatalogBootstrapService.STAGING_TARGET);
        var prodSnapshot = documentBindings.snapshot(deployment, version, SelfHostedCatalogBootstrapService.PRODUCTION_TARGET);
        assertThat(stageSnapshot.path("resourceHandleId")).isNotEqualTo(prodSnapshot.path("resourceHandleId"));
        for (String target : new String[] { SelfHostedCatalogBootstrapService.STAGING_TARGET, SelfHostedCatalogBootstrapService.PRODUCTION_TARGET }) {
            assertThat(secrets.resolveSecretForDeployment(DeploymentDocumentStorageBindingService.secretKey(id, target)
                + "_MOUNTED_ROOT", id, target)).isEqualTo("/app/document-sources");
        }
        assertThat(jdbc.queryForObject("select count(*) from platform_deployment_releases", Long.class)).isZero();
    }

    @Test void noLocalSessionOrWrongRoleCannotCreateAndUnknownTemplatesAreRejected() throws Exception {
        mvc.perform(post("/api/self-hosted/brains").contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Denied\",\"templateCode\":\"standard\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/self-hosted/brains").with(authentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
            new PlatformPrincipal("admin@catalogue.test", PlatformRole.PLATFORM_ADMIN, "Instance admin", "SESSION", owner.adminUserId()), null,
            java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN")))))
            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Denied\",\"templateCode\":\"standard\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/self-hosted/brains").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Denied\",\"templateCode\":\"hosted-offer-id\"}")).andExpect(status().isBadRequest());
    }

    @Test void directExistingApiCannotUseAnotherCustomerAndReconcileDoesNotEditExistingBrains() throws Exception {
        String id = create("standard", "Owned local Brain").path("id").asText();
        var other = new PlatformCustomerEntity(); other.setId("other-known-customer"); other.setName("Other company");
        other.setSlug("other-company"); other.setStatus("ACTIVE"); other.setCreatedAt(Instant.now()); other.setUpdatedAt(Instant.now());
        customers.saveAndFlush(other);
        mvc.perform(post("/api/deployments").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Foreign\",\"environment\":\"staging\",\"templateId\":\"custom-start-from-scratch\",\"customerId\":\"other-known-customer\",\"behaviorType\":\"CONVERSATIONAL\"}"))
            .andExpect(status().isForbidden());
        long versionCount = jdbc.queryForObject("select count(*) from platform_marketplace_plugin_versions", Long.class);
        catalogue.reconcile(); catalogue.reconcile();
        assertThat(jdbc.queryForObject("select count(*) from platform_marketplace_plugin_versions", Long.class)).isEqualTo(versionCount);
        assertThat(deployments.findById(id).orElseThrow().getCustomerId()).isEqualTo(owner.customerId());
    }

    private JsonNode create(String code, String name) throws Exception {
        var response = mvc.perform(post("/api/self-hosted/brains").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsString(new SelfHostedCatalogBootstrapCreationService.Request(name, code))))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.binding.customerId", is(owner.customerId())))
            .andExpect(jsonPath("$.status", is("DRAFT"))).andExpect(jsonPath("$.runtimeBaseUrl").isEmpty()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsString());
    }

    private void registerTargetFixtures() {
        var credential = new DeploymentProviderCredentialEntity(); credential.setId(SelfHostedCoolifyRegistration.CREDENTIAL);
        credential.setName("Local controller fixture"); credential.setProviderType(DeploymentProviderType.COOLIFY);
        credential.setSecretRef("LOCAL_TEST_TOKEN"); credential.setStatus("ACTIVE");
        credential.setCreatedAt(Instant.now()); credential.setUpdatedAt(Instant.now()); credentials.saveAndFlush(credential);
        for (String environment : new String[] { "staging", "production" }) {
            var target = new DeploymentTargetProfileEntity(); target.setId("dtp-self-hosted-" + environment);
            target.setName("Local " + environment); target.setEnvironmentName(environment);
            target.setProviderType(DeploymentProviderType.COOLIFY); target.setActive(true); target.setSourceStrategy("IMAGE_SOURCE");
            target.setCredentialRefId(credential.getId());
            target.setProviderConfigJson("{\"serverUuid\":\"local-server\",\"destinationUuid\":\"local-destination\"}");
            target.setResourceDefaultsJson("{}"); target.setNetworkPolicyJson("{}");
            target.setCreatedAt(Instant.now()); target.setUpdatedAt(Instant.now()); targets.saveAndFlush(target);
        }
    }
}
