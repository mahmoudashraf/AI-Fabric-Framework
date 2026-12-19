package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginEntity;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginVersionEntity;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginRepository;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginVersionRepository;
import com.ai.fabric.platform.backend.marketplace.service.MarketplaceManifestService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SelfHostedCatalogBootstrapServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final MarketplacePluginRepository plugins = mock(MarketplacePluginRepository.class);
    private final MarketplacePluginVersionRepository versions = mock(MarketplacePluginVersionRepository.class);
    private final DeploymentTargetProfileRepository targets = mock(DeploymentTargetProfileRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final Map<String, MarketplacePluginEntity> pluginRows = new LinkedHashMap<>();
    private final Map<String, MarketplacePluginVersionEntity> versionRows = new LinkedHashMap<>();

    @Test void saasReconciliationIsANoOpAndLocalCatalogueIsUnavailable() {
        var service = service(InstallationProperties.Mode.SAAS);
        service.reconcile();
        assertThatThrownBy(service::catalogue).isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
            .hasMessageContaining("404");
        verifyNoInteractions(plugins, versions, targets, jdbc);
    }

    @Test void freshSupportDefinitionsAreValidatedAndRepeatedBootstrapDoesNotRepublish() {
        var service = configured();
        service.reconcile();
        assertThat(versionRows).hasSize(3);
        assertThat(pluginRows.keySet()).containsExactly("mkp-data-ai-support-documents",
            "mkp-action-support-tickets", "mkp-template-ai-support-workspace");
        Map<String, String> before = new LinkedHashMap<>();
        versionRows.forEach((id, version) -> before.put(id, version.getManifestJson()));
        clearInvocations(plugins, versions, targets);
        service.reconcile();
        verify(plugins, never()).save(any());
        verify(versions, never()).save(any());
        versionRows.forEach((id, version) -> assertThat(version.getManifestJson()).isEqualTo(before.get(id)));
        assertThat(service.catalogue().templates()).extracting(SelfHostedCatalogBootstrapService.Template::code)
            .containsExactly("standard");
        assertThat(service.catalogue().targets()).containsExactly(
            new SelfHostedCatalogBootstrapService.Target("dtp-self-hosted-staging", "staging", false),
            new SelfHostedCatalogBootstrapService.Target("dtp-self-hosted-production", "production", false));
    }

    @Test void customerExperienceGetsAnExplicitLocalVariantWithoutRewritingPublishedHistory() throws Exception {
        var service = configured();
        mountedSource();
        var plugin = new MarketplacePluginEntity();
        plugin.setId("mkp-template-document-knowledge-assistant");
        plugin.setPluginType("TEMPLATE"); plugin.setStatus("ACTIVE");
        pluginRows.put(plugin.getId(), plugin);
        var source = new MarketplacePluginVersionEntity();
        source.setId("published-original"); source.setPluginId(plugin.getId()); source.setVersion("1.3.0");
        source.setStatus("PUBLISHED"); source.setPublishedAt(Instant.EPOCH);
        source.setManifestJson("""
            {"schemaVersion":1,"pluginId":"mkp-template-document-knowledge-assistant","version":"1.3.0",
            "pluginType":"TEMPLATE","compatibility":{"requiredCapabilities":["templates"],
            "supportedDeploymentTargets":["dev-openai-pinecone"]},"pricing":{"pricingModel":"FREE"},
            "permissions":{"contributesTemplate":true},"contributions":{"template":{
            "templateId":"dev-openai-pinecone","requiredPluginRefs":[],"shell":{}}}}
            """);
        String original = source.getManifestJson();
        versionRows.put(source.getId(), source);

        service.reconcile();
        service.reconcile();

        assertThat(source.getManifestJson()).isEqualTo(original);
        assertThat(versionRows).hasSize(8);
        var local = versionRows.get("mkv-self-hosted-document-template-v2");
        assertThat(local.getVersion()).isEqualTo("1.3.0-self-hosted.2");
        assertThat(local.getManifestJson()).contains("custom-start-from-scratch").doesNotContain("dev-openai-pinecone");
        assertThat(local.getBundleSha256()).isNull();
        var mounted = mapper.readTree(versionRows.get("mkv-self-hosted-mounted-documents-v2").getManifestJson());
        assertThat(mounted.at("/contributions/datasets/0/storageScope").asText()).isEqualTo("CUSTOMER_SCOPED");
        assertThat(mounted.at("/contributions/datasets/0/sourceConnector/storageOwnership").asText()).isEqualTo("BOUND_CONNECTION");
        assertThat(mounted.at("/contributions/datasets/0/sourceConnector/connectorType").asText()).isEqualTo("MOUNTED_FOLDER");
        assertThat(mapper.readTree(local.getManifestJson()).at("/contributions/template/requiredPluginRefs").toString())
            .contains("mkp-data-document-knowledge-mounted-demo@1.0.0-self-hosted.2").doesNotContain("knowledge-s3");
        assertThat(mapper.readTree(local.getManifestJson()).path("contributions").path("template")
            .path("requiredPluginInstallDefaults").path("mkp-data-document-knowledge-mounted-demo@1.0.0-self-hosted.2")
            .path("config").path("documentStorageBindingRef").asText()).isEqualTo("slot:document-storage");
        var support = mapper.readTree(versionRows.get("mkv-self-hosted-support-template-v2").getManifestJson());
        assertThat(support.at("/contributions/template/requiredPluginRefs")).hasSize(1);
        assertThat(support.at("/contributions/template/requiredPluginRefs").toString()).doesNotContain("support-tickets");
        assertThat(service.catalogue().templates()).contains(new SelfHostedCatalogBootstrapService.Template(
            "ai-customer-experience", plugin.getId(), local.getVersion(), "custom-start-from-scratch"));
    }

    @Test void onlyKnownUnusedSeedTargetsAreDisabledAndOperatorTargetsAreNeverEnumerated() {
        var service = configured();
        var hosted = target("dtp-coolify-staging", "staging");
        hosted.setDefaultForRuntime(true); hosted.setDefaultForRestartableServices(true); hosted.setPlatformServicesAllowed(true);
        when(targets.findById(hosted.getId())).thenReturn(Optional.of(hosted));
        var operator = target("my-company-controller", "staging");
        var local = target("dtp-self-hosted-staging", "staging");
        when(targets.findById(local.getId())).thenReturn(Optional.of(local));

        service.reconcile();

        assertThat(hosted.isActive()).isFalse();
        assertThat(hosted.isDefaultForRuntime()).isFalse();
        assertThat(hosted.isDefaultForRestartableServices()).isFalse();
        assertThat(hosted.isPlatformServicesAllowed()).isFalse();
        assertThat(operator.isActive()).isTrue();
        assertThat(local.isActive()).isTrue();
        verify(targets, never()).findAll();
        verify(targets, never()).findById(operator.getId());
        assertThat(service.catalogue().targets().getFirst().registered()).isTrue();
    }

    @Test void consolePreviewGetsANewImmutableDataVersionWithoutChangingFiltersOrPriorPermissions() throws Exception {
        var service = configured();
        mountedSource();
        var source = versionRows.get("original-mounted");
        var original = mapper.readTree(source.getManifestJson());
        var previous = new MarketplacePluginVersionEntity();
        previous.setId("mkv-self-hosted-mounted-documents-v1"); previous.setPluginId(source.getPluginId());
        previous.setVersion("1.0.0-self-hosted.1"); previous.setStatus("PUBLISHED");
        previous.setPublishedAt(Instant.now()); previous.setManifestJson(source.getManifestJson());
        versionRows.put(previous.getId(), previous);
        String previousJson = previous.getManifestJson();

        service.reconcile();
        service.reconcile();

        assertThat(previous.getManifestJson()).isEqualTo(previousJson);
        assertThat(source.getManifestJson()).isEqualTo(original.toString());
        var local = versionRows.get("mkv-self-hosted-mounted-documents-v2");
        assertThat(local.getVersion()).isEqualTo("1.0.0-self-hosted.2");
        var knowledge = mapper.readTree(local.getManifestJson()).at("/contributions/knowledgeSources/0");
        var originalKnowledge = original.at("/contributions/knowledgeSources/0");
        assertThat(knowledge.path("filters")).isEqualTo(originalKnowledge.path("filters"));
        assertThat(knowledge.path("datasetRef")).isEqualTo(originalKnowledge.path("datasetRef"));
        var expectedModes = originalKnowledge.path("authModes").deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode) expectedModes).add("PLATFORM_PROXY_SESSION");
        assertThat(knowledge.path("authModes")).isEqualTo(expectedModes);
        assertThat(knowledge.path("authModes")).hasSize(originalKnowledge.path("authModes").size() + 1);
    }

    @Test void existingBrainHistoryPreservesAllTargetsEvenKnownSeeds() {
        var service = configured();
        when(jdbc.queryForObject("select count(*) from platform_deployments", Long.class)).thenReturn(1L);
        service.reconcile();
        verifyNoInteractions(targets);
    }

    @Test void existingServiceOwnershipPreservesTargetsWithoutABrain() {
        var service = configured();
        when(jdbc.queryForObject(contains("from platform_managed_product_services"), eq(Long.class))).thenReturn(1L);
        service.reconcile();
        verifyNoInteractions(targets);
    }

    @Test void privateOrRetiredIdsAreNotAdoptedOrAdvertised() {
        var service = configured();
        var privatePlugin = new MarketplacePluginEntity();
        privatePlugin.setId("mkp-template-ai-support-workspace");
        privatePlugin.setOwnerCustomerId("a-real-operator-workspace"); privatePlugin.setStatus("ACTIVE");
        pluginRows.put(privatePlugin.getId(), privatePlugin);
        service.reconcile();
        assertThat(privatePlugin.getOwnerCustomerId()).isEqualTo("a-real-operator-workspace");
        assertThat(service.catalogue().templates()).extracting(SelfHostedCatalogBootstrapService.Template::code)
            .containsExactly("standard");
        assertThat(versionRows.values()).noneMatch(version -> privatePlugin.getId().equals(version.getPluginId()));
    }

    private SelfHostedCatalogBootstrapService configured() {
        when(plugins.findById(anyString())).thenAnswer(call -> Optional.ofNullable(pluginRows.get(call.getArgument(0))));
        when(plugins.save(any())).thenAnswer(call -> {
            MarketplacePluginEntity plugin = call.getArgument(0); pluginRows.put(plugin.getId(), plugin); return plugin;
        });
        when(versions.findById(anyString())).thenAnswer(call -> Optional.ofNullable(versionRows.get(call.getArgument(0))));
        when(versions.existsById(anyString())).thenAnswer(call -> versionRows.containsKey(call.getArgument(0)));
        when(versions.findByPluginIdAndVersion(anyString(), anyString())).thenAnswer(call -> versionRows.values().stream()
            .filter(version -> version.getPluginId().equals(call.getArgument(0)) && version.getVersion().equals(call.getArgument(1))).findFirst());
        when(versions.findByPluginIdOrderByPublishedAtDesc(anyString())).thenAnswer(call -> versionRows.values().stream()
            .filter(version -> version.getPluginId().equals(call.getArgument(0)))
            .sorted(Comparator.comparing(MarketplacePluginVersionEntity::getPublishedAt).reversed()).toList());
        when(versions.save(any())).thenAnswer(call -> {
            MarketplacePluginVersionEntity version = call.getArgument(0); versionRows.put(version.getId(), version); return version;
        });
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(0L);
        return service(InstallationProperties.Mode.SELF_HOSTED);
    }

    private SelfHostedCatalogBootstrapService service(InstallationProperties.Mode mode) {
        return new SelfHostedCatalogBootstrapService(new InstallationProperties(mode), plugins, versions,
            new MarketplaceManifestService(mapper), targets, jdbc, mapper);
    }

    private DeploymentTargetProfileEntity target(String id, String environment) {
        var target = new DeploymentTargetProfileEntity(); target.setId(id); target.setEnvironmentName(environment);
        target.setActive(true); return target;
    }

    private void mountedSource() throws Exception {
        var plugin = new MarketplacePluginEntity();
        plugin.setId("mkp-data-document-knowledge-mounted-demo"); plugin.setPluginType("DATA"); plugin.setStatus("ACTIVE");
        pluginRows.put(plugin.getId(), plugin);
        com.fasterxml.jackson.databind.node.ObjectNode manifest;
        try (var input = new org.springframework.core.io.ClassPathResource("selfhosted/catalogue/support-documents.1.1.0.manifest.json").getInputStream()) {
            manifest = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(input);
        }
        manifest.put("pluginId", plugin.getId()).put("version", "1.0.0");
        var dataset = (com.fasterxml.jackson.databind.node.ObjectNode) manifest.at("/contributions/datasets/0");
        dataset.put("storageScope", "CUSTOMER_MANAGED");
        ((com.fasterxml.jackson.databind.node.ObjectNode) dataset.path("sourceConnector"))
            .put("storageOwnership", "CUSTOMER_MANAGED").put("connectorType", "MOUNTED_FOLDER");
        var version = new MarketplacePluginVersionEntity();
        version.setId("original-mounted"); version.setPluginId(plugin.getId()); version.setVersion("1.0.0");
        version.setStatus("PUBLISHED"); version.setPublishedAt(Instant.EPOCH); version.setManifestJson(manifest.toString());
        versionRows.put(version.getId(), version);
    }
}
