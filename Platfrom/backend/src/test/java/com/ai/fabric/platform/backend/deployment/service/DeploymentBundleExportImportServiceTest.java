package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.PlatformProductProvisioningProperties;
import com.ai.fabric.platform.backend.customerselfservice.repository.CustomerOfferDeploymentRepository;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentManagedVectorResourceEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVerificationRunEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.skills.ReviewedSkillCatalog;
import com.ai.fabric.platform.backend.deployment.skills.SkillFixtures;
import com.ai.fabric.platform.backend.deployment.skills.SkillPackageProperties;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractService;
import com.ai.fabric.platform.backend.deployment.model.CreateDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.DeploymentExportRequest;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.DeploymentImportPreviewRequest;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.ExportMode;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.ExportRecipient;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.ImportMode;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.SecretClassification;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.DeploymentImportRequest;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentTemplateSummary;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentDraftRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentManagedVectorResourceRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVerificationRunRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.ai.fabric.platform.backend.deployment.repository.PublicApiDeploymentRepository;
import com.ai.fabric.platform.backend.marketplace.entity.DeploymentMarketplacePluginInstallEntity;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginDatasetEntity;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginEntity;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginVersionEntity;
import com.ai.fabric.platform.backend.marketplace.repository.DeploymentMarketplacePluginInstallRepository;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginDatasetRepository;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginRepository;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginVersionRepository;
import com.ai.fabric.platform.backend.marketplace.service.MarketplaceManifestService;
import com.ai.fabric.platform.backend.productservice.entity.PlatformManagedProductServiceEntity;
import com.ai.fabric.platform.backend.productservice.repository.PlatformManagedProductServiceRepository;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretCleanupPolicy;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretOwnerType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretScopeType;
import com.ai.fabric.platform.backend.secret.repository.DeploymentProviderSecretBindingRepository;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import com.ai.fabric.platform.backend.vectorization.entity.VectorizationPlanEntity;
import com.ai.fabric.platform.backend.vectorization.entity.VectorizationPlanRevisionEntity;
import com.ai.fabric.platform.backend.vectorization.entity.VectorizationSourceConnectionEntity;
import com.ai.fabric.platform.backend.vectorization.repository.VectorizationPlanRepository;
import com.ai.fabric.platform.backend.vectorization.repository.VectorizationPlanRevisionRepository;
import com.ai.fabric.platform.backend.vectorization.repository.VectorizationSourceConnectionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static com.ai.fabric.platform.backend.deployment.model.DeploymentBundleModels.RecipientType.OPERATOR_PUBLIC_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeploymentBundleExportImportServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DeploymentRepository deploymentRepository = mock(DeploymentRepository.class);
    private final DeploymentDraftRepository draftRepository = mock(DeploymentDraftRepository.class);
    private final DeploymentVersionRepository versionRepository = mock(DeploymentVersionRepository.class);
    private final DeploymentReleaseRepository releaseRepository = mock(DeploymentReleaseRepository.class);
    private final DeploymentVerificationRunRepository verificationRunRepository = mock(DeploymentVerificationRunRepository.class);
    private final DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
    private final DeploymentManagedVectorResourceRepository managedVectorResourceRepository = mock(DeploymentManagedVectorResourceRepository.class);
    private final DeploymentMarketplacePluginInstallRepository marketplacePluginInstallRepository = mock(DeploymentMarketplacePluginInstallRepository.class);
    private final MarketplacePluginRepository marketplacePluginRepository = mock(MarketplacePluginRepository.class);
    private final MarketplacePluginVersionRepository marketplacePluginVersionRepository = mock(MarketplacePluginVersionRepository.class);
    private final MarketplacePluginDatasetRepository marketplacePluginDatasetRepository = mock(MarketplacePluginDatasetRepository.class);
    private final MarketplaceManifestService marketplaceManifestService = new MarketplaceManifestService(objectMapper);
    private final DeploymentProviderSecretBindingRepository secretBindingRepository = mock(DeploymentProviderSecretBindingRepository.class);
    private final PlatformSecretRepository platformSecretRepository = mock(PlatformSecretRepository.class);
    private final PublicApiDeploymentRepository publicApiDeploymentRepository = mock(PublicApiDeploymentRepository.class);
    private final VectorizationPlanRepository vectorizationPlanRepository = mock(VectorizationPlanRepository.class);
    private final VectorizationSourceConnectionRepository vectorizationSourceConnectionRepository = mock(VectorizationSourceConnectionRepository.class);
    private final VectorizationPlanRevisionRepository vectorizationPlanRevisionRepository = mock(VectorizationPlanRevisionRepository.class);
    private final PlatformManagedProductServiceRepository managedProductServiceRepository = mock(PlatformManagedProductServiceRepository.class);
    private final PlatformProductProvisioningProperties productProvisioningProperties = new PlatformProductProvisioningProperties(
        null, null, null, null, null, null, null, null, null, null, null
    );
    private final DeploymentAccessService deploymentAccessService = mock(DeploymentAccessService.class);
    private final CustomerOfferDeploymentRepository customerOfferDeploymentRepository = mock(CustomerOfferDeploymentRepository.class);
    private final DeploymentService deploymentService = mock(DeploymentService.class);
    private final PlatformAuditService platformAuditService = mock(PlatformAuditService.class);
    private final DeploymentBundleSealingService sealingService = new DeploymentBundleSealingService(objectMapper);

    @Test void exportsOnlyAuthoredInputsAndRechecksDestinationSkillVisibility(
        @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        var source = deployment();
        var draft = draft(source.getId());
        stubExportState(source, draft);
        var review = SkillFixtures.review(temp, source.getCustomerId(), source.getTenantId(), "0.1.0");
        var skills = new ReviewedSkillCatalog(deploymentRepository, deploymentAccessService, new SkillPackageProperties(List.of(review)));
        var behavior = SkillFixtures.behavior(review, false);
        draft.setBehaviorConfigJson(behavior.toString());
        var compiled = skills.resolve(source, behavior).compileTasks(new ManagedTaskCompiler(objectMapper), behavior, null);
        var version = new DeploymentVersionEntity();
        version.setId("reviewed");
        source.setActiveVersionId(version.getId());
        version.setBehaviorConfigJson(compiled.toString());
        version.setManifestJson(objectMapper.createObjectNode().set("behaviorConfig", compiled).toString());
        when(versionRepository.findById(version.getId())).thenReturn(Optional.of(version));
        var service = service();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "skills", skills);
        var bundle = service.exportDeployment(source.getId(), null).bundle();
        assertThat(bundle.toString()).doesNotContain("TEST-METHOD");
        assertThat(bundle.at("/manifest/activeDraft/skillAttribution/0/publisher").asText()).isEqualTo("ProdUS");
        assertThat(bundle.at("/manifest/activeVersion/configs/behavior")).isEqualTo(behavior);
        var preview = service.previewImport(new DeploymentImportPreviewRequest(bundle, ImportMode.CONFIG_ONLY_CLONE,
            null, "clone", "dev", null, source.getCustomerId(), "other", null, null));
        assertThat(preview.blockingIssues()).anyMatch(issue -> issue.startsWith("SKILL_IMPORT_BLOCKED"));
        assertThatThrownBy(() -> service.importDeployment(new DeploymentImportRequest(bundle, ImportMode.CONFIG_ONLY_CLONE,
            null, "clone", "dev", null, source.getCustomerId(), "other", null, null))).hasMessageContaining("SKILL_IMPORT_BLOCKED");
        verifyNoInteractions(deploymentService);
    }

    @Test
    void foreignPrivatePinCannotBeExportedEvenFromAnAuthorizedDeployment() {
        var deployment = deployment();
        deployment.setCustomerId("customer-a");
        stubExportState(deployment, draft(deployment.getId()));
        var plugin = marketplacePlugin("private-b", "private-b", "DATA");
        plugin.setOwnerCustomerId("customer-b"); plugin.setVisibility("CUSTOMER_PRIVATE");
        var version = marketplaceVersion("private-b-version", plugin.getId(), "1.0.0", "{}");
        var install = marketplaceInstall("foreign-pin", deployment.getId(), plugin.getId(), version.getId(), "ENABLED");
        when(marketplacePluginInstallRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId())).thenReturn(List.of(install));
        when(marketplacePluginRepository.findById(plugin.getId())).thenReturn(Optional.of(plugin));
        when(marketplacePluginVersionRepository.findById(version.getId())).thenReturn(Optional.of(version));
        assertThatThrownBy(() -> service().exportDeployment(deployment.getId(), null))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
    }

    @Test
    void privateBundleCannotCloneAcrossCustomersOrHideOwnershipInPublicMetadata() throws Exception {
        var bundle = objectMapper.readTree("""
            {"manifest":{"deployment":{"id":"source","customerId":"customer-a"},
              "marketplaceCatalog":{"plugins":[{"id":"private-a","slug":"private-a","visibility":"CUSTOMER_PRIVATE","ownerCustomerId":"customer-a"}]}}}
            """);
        var request = new DeploymentImportPreviewRequest(bundle, ImportMode.CONFIG_ONLY_CLONE, null, "clone", "dev", null, "customer-b", null, null, null);
        assertThatThrownBy(() -> service().previewImport(request)).hasMessageContaining("cannot cross customer");
        var execution = new DeploymentImportRequest(bundle, ImportMode.CONFIG_ONLY_CLONE, null, "clone", "dev", null, "customer-b", null, null, null);
        assertThatThrownBy(() -> service().importDeployment(execution)).hasMessageContaining("cannot cross customer");
        var plugin = marketplacePlugin("private-a", "private-a", "DATA");
        plugin.setVisibility("CUSTOMER_PRIVATE"); plugin.setOwnerCustomerId("customer-a");
        when(marketplacePluginRepository.findById(plugin.getId())).thenReturn(Optional.of(plugin));
        ((com.fasterxml.jackson.databind.node.ObjectNode) bundle.at("/manifest/marketplaceCatalog/plugins/0"))
            .put("visibility", "PUBLIC").remove("ownerCustomerId");
        assertThatThrownBy(() -> service().previewImport(request)).hasMessageContaining("404");
        verifyNoInteractions(deploymentService);
    }

    @Test
    void cloneScopeCannotBeBorrowedFromAnUnrelatedTargetDeployment() throws Exception {
        var existing = deployment();
        existing.setCustomerId("customer-a");
        when(deploymentRepository.findById(existing.getId())).thenReturn(Optional.of(existing));
        var bundle = objectMapper.readTree("""
            {"manifest":{"deployment":{"id":"source","customerId":"customer-a"},
              "marketplaceCatalog":{"plugins":[{"id":"private-a","slug":"private-a","visibility":"CUSTOMER_PRIVATE","ownerCustomerId":"customer-a"}]}}}
            """);
        var preview = new DeploymentImportPreviewRequest(bundle, ImportMode.CONFIG_ONLY_CLONE, existing.getId(), "clone", "dev", null, "customer-b", null, null, null);
        var execution = new DeploymentImportRequest(bundle, ImportMode.CONFIG_ONLY_CLONE, existing.getId(), "clone", "dev", null, "customer-b", null, null, null);
        assertThatThrownBy(() -> service().previewImport(preview)).hasMessageContaining("cannot cross customer");
        assertThatThrownBy(() -> service().importDeployment(execution)).hasMessageContaining("cannot cross customer");
        verifyNoInteractions(deploymentService);
        verify(marketplacePluginRepository, never()).save(any());
    }

    @Test
    void newPrivateImportSeedsDraftFromLatestVersionAndPreservesExistingDraft() throws Exception {
        var definition = (com.fasterxml.jackson.databind.node.ObjectNode) objectMapper.readTree(validDataMarketplaceManifest());
        var dataset = (com.fasterxml.jackson.databind.node.ObjectNode) definition.at("/contributions/datasets/0");
        var entities = (com.fasterxml.jackson.databind.node.ObjectNode) definition.at("/contributions/entityConfig/ai-entities");
        entities.set("document", entities.remove("service-category"));
        ((com.fasterxml.jackson.databind.node.ObjectNode) definition.at("/contributions/knowledgeSources/0")).put("entityType", "document");
        dataset.put("entityType", "document");
        dataset.put("ingestionMode", "EXTERNAL_DOCUMENT_STORAGE").put("storageScope", "CUSTOMER_SCOPED")
            .put("sharingScope", "DEPLOYMENT_ONLY").put("updateStrategy", "VERSIONED_REPLACE");
        dataset.remove("seedDatasetRef");
        dataset.putObject("sourceConnector").put("connectorType", "S3_COMPATIBLE_OBJECT_STORAGE")
            .put("storageOwnership", "BOUND_CONNECTION").put("bindingRefField", "documentStorageBindingRef")
            .put("deleteSourceOnRemoval", false)
            .putArray("allowedOperations").add("LIST").add("READ").add("HEAD");
        dataset.set("documentPolicy", objectMapper.readTree("""
            {"allowedMediaTypes":["text/plain","application/json"],"allowedExtensions":[".txt",".json"],"jsonContentKeys":["content"],
             "maxSourceBytes":1048576,"maxSources":100,"maxTotalIndexedBytes":104857600,"maxChunksPerSource":100,"maxChunkCharacters":8000,
             "maxTotalCharacters":250000,"previewMaxChunks":10,"previewMaxCharactersPerChunk":500,"evidenceRetentionDays":30,"commandRetentionDays":30,
             "retentionBatchSize":100,"allowedMetadataKeys":[],"initialIndexRequiresConfirmation":true,"trustedAutoIndexingAllowed":false}
            """));
        var bundle = objectMapper.createObjectNode();
        var catalog = bundle.putObject("manifest").putObject("marketplaceCatalog");
        catalog.putArray("plugins").addObject().put("id", "private-import").put("slug", "private-import")
            .put("pluginType", "DATA").put("visibility", "CUSTOMER_PRIVATE").put("ownerCustomerId", "customer-a");
        var versions = catalog.putArray("versions");
        versions.addObject().put("id", "private-version-new").put("pluginId", "private-import").put("version", "2.0.0")
            .put("publishedAt", "2026-11-08T10:00:00Z").set("manifest", definition.deepCopy().put("version", "2.0.0"));
        versions.addObject().put("id", "private-version-old").put("pluginId", "private-import").put("version", "1.0.0")
            .put("publishedAt", "2026-11-07T10:00:00Z").set("manifest", definition.deepCopy().put("version", "1.0.0"));
        var stored = new java.util.HashMap<String, MarketplacePluginEntity>();
        when(marketplacePluginRepository.findById(any(String.class))).thenAnswer(call -> Optional.ofNullable(stored.get(call.getArgument(0))));
        when(marketplacePluginRepository.save(any(MarketplacePluginEntity.class))).thenAnswer(call -> {
            MarketplacePluginEntity plugin = call.getArgument(0); stored.put(plugin.getId(), plugin); return plugin;
        });
        when(marketplacePluginVersionRepository.save(any(MarketplacePluginVersionEntity.class))).thenAnswer(call -> call.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service(), "restoreMarketplaceCatalog", bundle);
        var imported = stored.get("private-import");
        assertThat(imported.getDraftRevision()).isEqualTo(1);
        assertThat(objectMapper.readTree(imported.getDraftManifestJson()).path("version").asText()).isEqualTo("2.0.0");
        imported.setDraftManifestJson("{\"unfinished\":true}");
        imported.setDraftRevision(7);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service(), "restoreMarketplaceCatalog", bundle);
        assertThat(imported.getDraftManifestJson()).isEqualTo("{\"unfinished\":true}");
        assertThat(imported.getDraftRevision()).isEqualTo(7);
    }

    @Test
    void importCannotReparentForeignPrivateVersionOrDatasetIdsUnderAPublicDefinition() throws Exception {
        var plugin = marketplacePlugin("private-a", "private-a", "DATA");
        plugin.setVisibility("CUSTOMER_PRIVATE"); plugin.setOwnerCustomerId("customer-a");
        when(marketplacePluginRepository.findById("private-a")).thenReturn(Optional.of(plugin));
        var version = marketplaceVersion("private-version", "private-a", "1.0.0", "{}");
        when(marketplacePluginVersionRepository.findById("private-version")).thenReturn(Optional.of(version));
        var bundle = objectMapper.readTree("""
            {"manifest":{"deployment":{"id":"source","customerId":"customer-b"},"marketplaceCatalog":{
              "plugins":[{"id":"public-new","slug":"public-new","visibility":"PUBLIC"}],
              "versions":[{"id":"private-version","pluginId":"public-new","version":"1.0.0","manifest":{}}]}}}
            """);
        var request = new DeploymentImportPreviewRequest(bundle, ImportMode.CONFIG_ONLY_CLONE, null, "clone", "dev", null, "customer-b", null, null, null);
        assertThatThrownBy(() -> service().previewImport(request)).hasMessageContaining("404");
        var ownRequest = new DeploymentImportPreviewRequest(bundle, ImportMode.CONFIG_ONLY_CLONE, null, "clone", "dev", null, "customer-a", null, null, null);
        assertThatThrownBy(() -> service().previewImport(ownRequest)).hasMessageContaining("cannot reassign");
        ((com.fasterxml.jackson.databind.node.ObjectNode) bundle.path("manifest").path("marketplaceCatalog")).remove("versions");
        ((com.fasterxml.jackson.databind.node.ObjectNode) bundle.path("manifest").path("marketplaceCatalog")).putArray("datasets")
            .addObject().put("id", "private-dataset").put("pluginId", "public-new");
        var dataset = new MarketplacePluginDatasetEntity(); dataset.setId("private-dataset"); dataset.setPluginId("private-a");
        when(marketplacePluginDatasetRepository.findById("private-dataset")).thenReturn(Optional.of(dataset));
        assertThatThrownBy(() -> service().previewImport(request)).hasMessageContaining("404");
        verifyNoInteractions(deploymentService);
    }

    @Test
    void configOnlyExportContainsSecretInventoryButNoSecretValueOrEnvelope() {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        PlatformSecretEntity secret = deploymentSecret("MANAGED_DEPLOYMENT_SECRET", "super-secret-value", deployment.getId());
        stubExportState(deployment, draft, secret);

        var summary = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "config backup", null, true, true)
        );

        String bundleText = summary.bundle().toString();
        assertThat(bundleText).doesNotContain("super-secret-value");
        assertThat(summary.bundle().has("secretEnvelope")).isFalse();
        assertThat(summary.secretSummary().items()).hasSize(1);
        assertThat(summary.secretSummary().items().get(0).valueIncluded()).isFalse();
        assertThat(summary.secretSummary().items().get(0).secretName()).isEqualTo("MANAGED_DEPLOYMENT_SECRET");
        assertThat(summary.bundle().path("manifest").path("activeDraft").path("entityConfigContractVersion").asText())
            .isEqualTo(EntityConfigContractService.CONTRACT_VERSION_V04);
    }

    @Test
    void configOnlyExportDoesNotCarryOperationalStateSnapshots() {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        deployment.setStatus("ACTIVE");
        deployment.setRuntimeBaseUrl("https://old-runtime.example.test");
        deployment.setConnectorBaseUrl("https://old-connector.example.test");
        DeploymentDraftEntity draft = draft(deployment.getId());
        stubExportState(deployment, draft);
        when(releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deployment.getId()))
            .thenReturn(Optional.of(release(deployment.getId(), "APPLIED_VERIFIED")));
        when(verificationRunRepository.findByDeploymentIdOrderByCreatedAtDesc(deployment.getId()))
            .thenReturn(List.of(verificationRun(deployment.getId(), "PASSED")));
        when(resourceHandleRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId()))
            .thenReturn(List.of(providerHandle(deployment.getId(), "exited:unhealthy")));
        when(managedVectorResourceRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId()))
            .thenReturn(List.of(managedVectorResource(deployment.getId(), "UNHEALTHY")));

        var summary = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "clean config export", null, true, true)
        );

        var manifest = summary.bundle().path("manifest");
        assertThat(manifest.path("bundlePurpose").asText()).isEqualTo("DEPLOYABLE_CONFIGURATION");
        assertThat(manifest.has("sourceOperationalSnapshot")).isFalse();
        assertThat(manifest.has("latestRelease")).isFalse();
        assertThat(manifest.has("latestVerification")).isFalse();
        assertThat(manifest.has("providerResourceHandles")).isFalse();
        assertThat(manifest.has("managedVectorResources")).isFalse();
        assertThat(manifest.has("versions")).isFalse();
        assertThat(manifest.path("deployment").has("status")).isFalse();
        assertThat(manifest.path("deployment").has("runtimeBaseUrl")).isFalse();
        assertThat(manifest.path("deployment").has("connectorBaseUrl")).isFalse();
        assertThat(summary.bundle().toString())
            .doesNotContain("exited:unhealthy")
            .doesNotContain("old-runtime.example.test")
            .doesNotContain("old-connector.example.test");
    }

    @Test
    void sealedExportEncryptsDeploymentSecretValues() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        PlatformSecretEntity secret = deploymentSecret("MANAGED_DEPLOYMENT_SECRET", "super-secret-value", deployment.getId());
        stubExportState(deployment, draft, secret);
        KeyPair keyPair = rsaKeyPair();

        var summary = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "disaster recovery smoke",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );

        String bundleText = summary.bundle().toString();
        assertThat(summary.bundle().has("secretEnvelope")).isTrue();
        assertThat(bundleText).doesNotContain("super-secret-value");
        assertThat(summary.secretSummary().includedValues()).isEqualTo(1);

        assertThat(sealingService.unseal(summary.bundle().path("secretEnvelope"), privateKeyPem(keyPair))
            .path("secrets")
            .get(0)
            .path("value")
            .asText()).isEqualTo("super-secret-value");
    }

    @Test
    void sealedExportKeepsDocumentStorageCredentialsEnvironmentBound() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        String managedName = DeploymentDocumentStorageBindingService.secretKey(
            deployment.getId(),
            "dtp-coolify-staging"
        ) + "_SECRET_KEY";
        PlatformSecretEntity secret = deploymentSecret(managedName, "customer-storage-secret", deployment.getId());
        stubExportState(deployment, draft, secret);
        KeyPair keyPair = rsaKeyPair();

        var summary = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "document storage portability",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );

        assertThat(summary.secretSummary().environmentBound()).isEqualTo(1);
        assertThat(summary.secretSummary().includedValues()).isZero();
        assertThat(summary.secretSummary().items())
            .filteredOn(item -> managedName.equals(item.secretName()))
            .singleElement()
            .satisfies(item -> {
                assertThat(item.classification()).isEqualTo(SecretClassification.ENVIRONMENT_BOUND);
                assertThat(item.restorePolicy()).isEqualTo("REMAP_OR_SUPPLY_IN_TARGET_ENVIRONMENT");
                assertThat(item.valueIncluded()).isFalse();
            });
        assertThat(summary.bundle().toString()).doesNotContain("customer-storage-secret");
        assertThat(sealingService.unseal(summary.bundle().path("secretEnvelope"), privateKeyPem(keyPair))
            .path("secrets")).isEmpty();
    }

    @Test
    void sealedExportKeepsOperationalStateAsNonAuthoritativeSnapshotOnly() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        stubExportState(deployment, draft);
        when(releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deployment.getId()))
            .thenReturn(Optional.of(release(deployment.getId(), "APPLIED_VERIFIED")));
        when(verificationRunRepository.findByDeploymentIdOrderByCreatedAtDesc(deployment.getId()))
            .thenReturn(List.of(verificationRun(deployment.getId(), "PASSED")));
        when(resourceHandleRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId()))
            .thenReturn(List.of(providerHandle(deployment.getId(), "exited:unhealthy")));
        when(managedVectorResourceRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId()))
            .thenReturn(List.of(managedVectorResource(deployment.getId(), "UNHEALTHY")));
        KeyPair keyPair = rsaKeyPair();

        var summary = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "dr evidence snapshot",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );

        var manifest = summary.bundle().path("manifest");
        assertThat(manifest.path("bundlePurpose").asText())
            .isEqualTo("SEALED_BACKUP_CONFIGURATION_WITH_SOURCE_OPERATIONAL_SNAPSHOT");
        assertThat(manifest.has("providerResourceHandles")).isFalse();
        assertThat(manifest.has("managedVectorResources")).isFalse();

        var snapshot = manifest.path("sourceOperationalSnapshot");
        assertThat(snapshot.path("authoritativeForTargetImport").asBoolean()).isFalse();
        assertThat(snapshot.path("purpose").asText()).contains("Historical source-environment evidence only");
        assertThat(snapshot.path("latestRelease").path("status").asText()).isEqualTo("APPLIED_VERIFIED");
        assertThat(snapshot.path("providerResourceHandles")).hasSize(1);
        assertThat(snapshot.path("providerResourceHandles").get(0).path("status").asText()).isEqualTo("exited:unhealthy");
        assertThat(snapshot.path("managedVectorResources")).hasSize(1);
    }

    @Test
    void sealedExportScopesDraftSecretInventoryToExplicitRefsAndEnvRefs() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        draft.setProviderConfigJson("""
            {
              "runtimeApiKey": "${CONNECTOR_API_KEY}",
              "authorization": {
                "tokenHeaderName": "consentToken",
                "apiKeyHeaderName": "API_KEY_HEADER_SECRET",
                "secretRef": "MCP_SECRET_PRODUS_STAGING_MCP_API_KEY"
              },
              "curatedModuleId": "default"
            }
            """);
        PlatformSecretEntity runtimeSecret = deploymentSecret("CONNECTOR_API_KEY", "connector-runtime-key", deployment.getId());
        PlatformSecretEntity mcpSecret = deploymentSecret("MCP_SECRET_PRODUS_STAGING_MCP_API_KEY", "produs-mcp-key", deployment.getId());
        stubExportState(deployment, draft, runtimeSecret, mcpSecret);
        KeyPair keyPair = rsaKeyPair();

        var summary = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "produs lift shift",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );

        assertThat(summary.secretSummary().missingReference()).isZero();
        assertThat(summary.secretSummary().includedValues()).isEqualTo(2);
        assertThat(summary.secretSummary().items().stream().map(item -> item.secretName()).toList())
            .containsExactlyInAnyOrder("CONNECTOR_API_KEY", "MCP_SECRET_PRODUS_STAGING_MCP_API_KEY")
            .doesNotContain("consentToken", "API_KEY_HEADER_SECRET");
        assertThat(sealingService.unseal(summary.bundle().path("secretEnvelope"), privateKeyPem(keyPair))
            .path("secrets")
            .findValuesAsText("secretName"))
            .containsExactlyInAnyOrder("CONNECTOR_API_KEY", "MCP_SECRET_PRODUS_STAGING_MCP_API_KEY");
    }

    @Test
    void unauthorizedRestoreIsRejectedBeforeCatalogDraftInstallOrSecretMutation() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        PlatformSecretEntity secret = deploymentSecret("MANAGED_DEPLOYMENT_SECRET", "original-secret", deployment.getId());
        stubExportState(deployment, draft, secret);
        KeyPair keyPair = rsaKeyPair();
        var export = service.exportDeployment(deployment.getId(), new DeploymentExportRequest(
            ExportMode.SEALED_BACKUP, "reviewed-offer restore test",
            new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)), true, true
        ));
        var bundle = (com.fasterxml.jackson.databind.node.ObjectNode) export.bundle();
        ((com.fasterxml.jackson.databind.node.ArrayNode) bundle.path("manifest").path("marketplaceCatalog").path("plugins"))
            .addObject().put("id", "mkp-unreviewed").put("slug", "unreviewed-plugin").put("pluginType", "DATA");
        ((com.fasterxml.jackson.databind.node.ObjectNode) bundle.path("integrity"))
            .put("manifestHash", sealingService.sha256(bundle.path("manifest")));
        when(customerOfferDeploymentRepository.existsById(deployment.getId())).thenReturn(true);
        org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
            .when(deploymentAccessService).requireDeploymentAdminAccess(deployment);
        clearInvocations(draftRepository, versionRepository, marketplacePluginInstallRepository, marketplacePluginRepository,
            marketplacePluginVersionRepository, marketplacePluginDatasetRepository, secretBindingRepository,
            platformSecretRepository, vectorizationPlanRepository, vectorizationSourceConnectionRepository,
            vectorizationPlanRevisionRepository, managedProductServiceRepository, platformAuditService);

        assertThatThrownBy(() -> service.importDeployment(new DeploymentImportRequest(
            bundle, ImportMode.RESTORE_IN_PLACE, deployment.getId(), null, null, null, null, null,
            privateKeyPem(keyPair), "restore reviewed deployment"
        )))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(deployment.getActiveDraftId()).isEqualTo(draft.getId());
        assertThat(deployment.getStatus()).isEqualTo("DRAFT");
        assertThat(secret.getSecretValue()).isEqualTo("original-secret");
        verify(deploymentRepository, never()).save(any());
        verifyNoInteractions(draftRepository, versionRepository, marketplacePluginInstallRepository, marketplacePluginRepository,
            marketplacePluginVersionRepository, marketplacePluginDatasetRepository, secretBindingRepository,
            platformSecretRepository, vectorizationPlanRepository, vectorizationSourceConnectionRepository,
            vectorizationPlanRevisionRepository, managedProductServiceRepository, platformAuditService);
    }

    @Test
    void restoreInPlaceCreatesNewDraftAndRestoresSealedSecretsWithoutChangingDeploymentId() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        PlatformSecretEntity secret = deploymentSecret("MANAGED_DEPLOYMENT_SECRET", "super-secret-value", deployment.getId());
        stubExportState(deployment, draft, secret);
        when(customerOfferDeploymentRepository.existsById(deployment.getId())).thenReturn(true);
        KeyPair keyPair = rsaKeyPair();
        var export = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "restore smoke",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );
        when(draftRepository.findTopByDeploymentIdOrderByRevisionNumberDesc(deployment.getId())).thenReturn(Optional.of(draft));
        when(draftRepository.save(any(DeploymentDraftEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(platformSecretRepository.save(any(PlatformSecretEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.importDeployment(new DeploymentImportRequest(
            export.bundle(),
            ImportMode.RESTORE_IN_PLACE,
            deployment.getId(),
            null,
            null,
            null,
            null,
            null,
            privateKeyPem(keyPair),
            "restore in place smoke"
        ));

        assertThat(result.deploymentId()).isEqualTo(deployment.getId());
        ArgumentCaptor<DeploymentDraftEntity> draftCaptor = ArgumentCaptor.forClass(DeploymentDraftEntity.class);
        verify(draftRepository).save(draftCaptor.capture());
        assertThat(draftCaptor.getValue().getDeploymentId()).isEqualTo(deployment.getId());
        assertThat(draftCaptor.getValue().getRevisionNumber()).isEqualTo(2);
        assertThat(draftCaptor.getValue().getStatus()).isEqualTo("IMPORTED_RESTORE_DRAFT");

        ArgumentCaptor<PlatformSecretEntity> secretCaptor = ArgumentCaptor.forClass(PlatformSecretEntity.class);
        verify(platformSecretRepository).save(secretCaptor.capture());
        assertThat(secretCaptor.getValue().getDeploymentId()).isEqualTo(deployment.getId());
        assertThat(secretCaptor.getValue().getSecretValue()).isEqualTo("super-secret-value");
    }

    @Test
    void restoreInPlacePreservesVectorizationHistoryAndAppendsRestoredRevision() {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity deployment = deployment();
        DeploymentDraftEntity draft = draft(deployment.getId());
        stubExportState(deployment, draft);
        VectorizationSourceConnectionEntity sourceConnection =
            vectorizationSourceConnection(deployment.getId(), "MANAGED_VECTOR_SOURCE_TOKEN");
        VectorizationPlanEntity sourcePlan = vectorizationPlan(deployment.getId(), sourceConnection.getId());
        VectorizationPlanRevisionEntity sourceRevision =
            vectorizationRevision(deployment.getId(), sourcePlan.getId(), sourceConnection.getId());
        sourcePlan.setActiveRevisionId(sourceRevision.getId());
        when(vectorizationSourceConnectionRepository.findByDeploymentId(deployment.getId()))
            .thenReturn(Optional.of(sourceConnection));
        when(vectorizationPlanRepository.findByDeploymentId(deployment.getId()))
            .thenReturn(Optional.of(sourcePlan));
        when(vectorizationPlanRevisionRepository.findByPlanIdOrderByRevisionNumberDesc(sourcePlan.getId()))
            .thenReturn(List.of(sourceRevision));
        when(vectorizationPlanRevisionRepository.findTopByPlanIdOrderByRevisionNumberDesc(sourcePlan.getId()))
            .thenReturn(Optional.of(sourceRevision));
        var export = service.exportDeployment(
            deployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "restore vectorization smoke", null, true, true)
        );
        when(draftRepository.findTopByDeploymentIdOrderByRevisionNumberDesc(deployment.getId()))
            .thenReturn(Optional.of(draft));
        when(draftRepository.save(any(DeploymentDraftEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(vectorizationSourceConnectionRepository.save(any(VectorizationSourceConnectionEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(vectorizationPlanRevisionRepository.save(any(VectorizationPlanRevisionEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(vectorizationPlanRepository.save(any(VectorizationPlanEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        service.importDeployment(new DeploymentImportRequest(
            export.bundle(),
            ImportMode.RESTORE_IN_PLACE,
            deployment.getId(),
            null,
            null,
            null,
            null,
            null,
            null,
            "restore vectorization in place"
        ));

        verify(vectorizationPlanRevisionRepository, never()).deleteByDeploymentId(deployment.getId());
        verify(vectorizationSourceConnectionRepository, never()).deleteByDeploymentId(deployment.getId());
        ArgumentCaptor<VectorizationSourceConnectionEntity> sourceCaptor =
            ArgumentCaptor.forClass(VectorizationSourceConnectionEntity.class);
        verify(vectorizationSourceConnectionRepository).save(sourceCaptor.capture());
        assertThat(sourceCaptor.getValue().getId()).isEqualTo(sourceConnection.getId());
        ArgumentCaptor<VectorizationPlanRevisionEntity> revisionCaptor =
            ArgumentCaptor.forClass(VectorizationPlanRevisionEntity.class);
        verify(vectorizationPlanRevisionRepository).save(revisionCaptor.capture());
        assertThat(revisionCaptor.getValue().getRevisionNumber())
            .isEqualTo(sourceRevision.getRevisionNumber() + 1);
        assertThat(revisionCaptor.getValue().getId()).isNotEqualTo(sourceRevision.getId());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void cloneImportCreatesFreshTenantWhenTargetTenantIsNotExplicit(boolean developer) {
        cloneIntoFreshTenant(developer, false);
    }

    @Test
    void cloneFromLuceneStarterPreservesWeaviateProviderAfterCustomerSwitch() {
        cloneIntoFreshTenant(false, true);
    }

    private void cloneIntoFreshTenant(boolean developer, boolean switchedProvider) {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        if (developer) sourceDeployment.restrictToStaging();
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        if (switchedProvider) {
            sourceDeployment.setTemplateId("custom-start-from-scratch");
            sourceDraft.setProviderConfigJson("""
                {"vectorStrategy":"weaviate","vectorProvisioningMode":"EXTERNAL_EXISTING","curatedModuleId":"default"}
                """);
            var template = mock(DeploymentTemplateSummary.class);
            when(template.id()).thenReturn(sourceDeployment.getTemplateId());
            when(template.vectorStrategy()).thenReturn("lucene");
            when(deploymentService.listTemplates()).thenReturn(List.of(template));
        }
        PlatformSecretEntity secret = deploymentSecret("MANAGED_DEPLOYMENT_SECRET", "super-secret-value", sourceDeployment.getId());
        stubExportState(sourceDeployment, sourceDraft, secret);
        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "clone smoke", null, true, true)
        );

        DeploymentEntity importedDeployment = deployment();
        importedDeployment.setId("dep-imported");
        importedDeployment.setName("Imported Deployment");
        importedDeployment.setEnvironmentName("staging");
        importedDeployment.setTenantId("ten-imported");
        importedDeployment.setActiveDraftId("drf-imported");
        DeploymentDraftEntity importedDraft = draft(importedDeployment.getId());
        importedDraft.setId("drf-imported");
        importedDraft.setRevisionNumber(1);
        when(deploymentService.createDeployment(any(CreateDeploymentRequest.class))).thenReturn(new DeploymentSummary(
            importedDeployment.getId(),
            importedDeployment.getName(),
            importedDeployment.getEnvironmentName(),
            importedDeployment.getTemplateId(),
            "CONVERSATIONAL",
            null,
            null,
            importedDeployment.getStatus(),
            null,
            importedDeployment.getRuntimeBaseUrl(),
            false,
            false,
            false,
            importedDeployment.getCreatedAt(),
            com.ai.fabric.platform.backend.deployment.model.DeploymentPolicySummary.from(
                com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.UNRESTRICTED)
        ));
        when(deploymentRepository.findById(importedDeployment.getId())).thenReturn(Optional.of(importedDeployment));
        when(draftRepository.findById(importedDraft.getId())).thenReturn(Optional.of(importedDraft));
        when(draftRepository.save(any(DeploymentDraftEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.importDeployment(new DeploymentImportRequest(
            export.bundle(),
            ImportMode.CONFIG_ONLY_CLONE,
            null,
            "Imported Deployment",
            "staging",
            null,
            null,
            null,
            null,
            "clone smoke"
        ));

        assertThat(result.deploymentId()).isEqualTo(importedDeployment.getId());
        assertThat(importedDeployment.getEnvironmentPolicy()).isEqualTo(sourceDeployment.getEnvironmentPolicy());
        ArgumentCaptor<CreateDeploymentRequest> requestCaptor = ArgumentCaptor.forClass(CreateDeploymentRequest.class);
        verify(deploymentService).createDeployment(requestCaptor.capture());
        assertThat(requestCaptor.getValue().customerId()).isEqualTo(sourceDeployment.getCustomerId());
        assertThat(requestCaptor.getValue().tenantId()).isNull();
        if (switchedProvider) {
            assertThat(requestCaptor.getValue().vectorProvisioningMode()).isEqualTo("LOCAL_MANAGED");
            assertThat(importedDraft.getProviderConfigJson()).isEqualTo(sourceDraft.getProviderConfigJson().trim());
        }
        ArgumentCaptor<DeploymentDraftEntity> draftCaptor = ArgumentCaptor.forClass(DeploymentDraftEntity.class);
        verify(draftRepository).save(draftCaptor.capture());
        assertThat(draftCaptor.getValue().getEntityConfigContractVersion())
            .isEqualTo(EntityConfigContractService.CONTRACT_VERSION_V04);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "managed-configuration-assistant, LOCAL_MANAGED, Build with AI cannot be cloned",
        "custom-start-from-scratch, EXTERNAL_EXISTING, The exported search provider"
    })
    void previewAndExecutionRejectIneligibleClonesBeforeCreatingADraft(String template, String mode, String reason) {
        var service = service();
        var source = deployment();
        source.setTemplateId(template);
        var draft = draft(source.getId());
        draft.setProviderConfigJson("""
            {"vectorStrategy":"lucene","vectorProvisioningMode":"%s"}
            """.formatted(mode));
        stubExportState(source, draft, deploymentSecret("MANAGED_DEPLOYMENT_SECRET", "test-only", source.getId()));
        var bundle = service.exportDeployment(source.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "test", null, false, false)).bundle();
        var preview = service.previewImport(new DeploymentImportPreviewRequest(bundle, ImportMode.CONFIG_ONLY_CLONE,
            null, "copy", "staging", null, null, null, null, null));
        assertThat(preview.blockingIssues()).anyMatch(issue -> issue.startsWith(reason));
        assertThatThrownBy(() -> service.importDeployment(new DeploymentImportRequest(bundle, ImportMode.CONFIG_ONLY_CLONE,
            null, "copy", "staging", null, null, null, null, null))).hasMessageContaining(reason);
        verify(deploymentService, never()).createDeployment(any());
        var restore = service.previewImport(new DeploymentImportPreviewRequest(bundle, ImportMode.RESTORE_IN_PLACE,
            source.getId(), null, "staging", null, null, null, null, null));
        assertThat(restore.blockingIssues()).isEmpty();
    }

    @Test void editedBundleCannotRelaxKnownSourceOrExistingTargetPolicy() {
        var source = deployment(); source.restrictToStaging();
        when(deploymentRepository.findById(source.getId())).thenReturn(Optional.of(source));
        var bundle = objectMapper.createObjectNode();
        bundle.putObject("source").put("deploymentId", source.getId());
        bundle.putObject("manifest").putObject("deployment").put("environmentPolicy", "UNRESTRICTED");
        var target = deployment(); target.setId("copy");
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service(), "inheritEnvironmentPolicy", target, bundle);
        assertThat(target.getEnvironmentPolicy()).isEqualTo(com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.STAGING_ONLY);
        var normal = deployment(); normal.setId("normal-source");
        when(deploymentRepository.findById(normal.getId())).thenReturn(Optional.of(normal));
        ((com.fasterxml.jackson.databind.node.ObjectNode) bundle.path("source")).put("deploymentId", normal.getId());
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(service(), "inheritEnvironmentPolicy", target, bundle);
        assertThat(target.getEnvironmentPolicy()).isEqualTo(com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.STAGING_ONLY);
    }

    @Test
    void importOfBundleWithoutEntityContractMetadataRemainsV03UntilExplicitMigration() {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        stubExportState(sourceDeployment, sourceDraft);
        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "legacy bundle", null, true, true)
        );
        var legacyBundle = export.bundle().deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) legacyBundle.path("manifest").path("activeDraft"))
            .remove("entityConfigContractVersion");
        ((com.fasterxml.jackson.databind.node.ObjectNode) legacyBundle.path("integrity"))
            .put("manifestHash", sealingService.sha256(legacyBundle.path("manifest")));

        DeploymentEntity importedDeployment = deployment();
        importedDeployment.setId("dep-imported");
        importedDeployment.setActiveDraftId("drf-imported");
        DeploymentDraftEntity importedDraft = draft(importedDeployment.getId());
        importedDraft.setId("drf-imported");
        when(deploymentService.createDeployment(any(CreateDeploymentRequest.class))).thenReturn(new DeploymentSummary(
            importedDeployment.getId(),
            importedDeployment.getName(),
            importedDeployment.getEnvironmentName(),
            importedDeployment.getTemplateId(),
            "CONVERSATIONAL",
            null,
            null,
            importedDeployment.getStatus(),
            null,
            importedDeployment.getRuntimeBaseUrl(),
            false,
            false,
            false,
            importedDeployment.getCreatedAt(),
            com.ai.fabric.platform.backend.deployment.model.DeploymentPolicySummary.from(
                com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.UNRESTRICTED)
        ));
        when(deploymentRepository.findById(importedDeployment.getId())).thenReturn(Optional.of(importedDeployment));
        when(draftRepository.findById(importedDraft.getId())).thenReturn(Optional.of(importedDraft));
        when(draftRepository.save(any(DeploymentDraftEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.importDeployment(new DeploymentImportRequest(
            legacyBundle,
            ImportMode.CONFIG_ONLY_CLONE,
            null,
            "Imported Deployment",
            "staging-import",
            null,
            null,
            null,
            null,
            "legacy import"
        ));

        ArgumentCaptor<DeploymentDraftEntity> draftCaptor = ArgumentCaptor.forClass(DeploymentDraftEntity.class);
        verify(draftRepository).save(draftCaptor.capture());
        assertThat(draftCaptor.getValue().getEntityConfigContractVersion())
            .isEqualTo(EntityConfigContractService.CONTRACT_VERSION_V03);
    }

    @Test
    void sealedCloneRestoresVectorizationControlPlaneFromBundle() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        PlatformSecretEntity sourceToken = deploymentSecret("MANAGED_PRODUS_EXPORT_TOKEN", "safe-export-token", sourceDeployment.getId());
        stubExportState(sourceDeployment, sourceDraft, sourceToken);
        VectorizationSourceConnectionEntity sourceConnection = vectorizationSourceConnection(sourceDeployment.getId(), sourceToken.getName());
        VectorizationPlanEntity sourcePlan = vectorizationPlan(sourceDeployment.getId(), sourceConnection.getId());
        VectorizationPlanRevisionEntity sourceRevision = vectorizationRevision(sourceDeployment.getId(), sourcePlan.getId(), sourceConnection.getId());
        sourcePlan.setActiveRevisionId(sourceRevision.getId());
        when(vectorizationSourceConnectionRepository.findByDeploymentId(sourceDeployment.getId())).thenReturn(Optional.of(sourceConnection));
        when(vectorizationPlanRepository.findByDeploymentId(sourceDeployment.getId())).thenReturn(Optional.of(sourcePlan));
        when(vectorizationPlanRevisionRepository.findByPlanIdOrderByRevisionNumberDesc(sourcePlan.getId())).thenReturn(List.of(sourceRevision));
        when(platformSecretRepository.findById(sourceToken.getName())).thenReturn(Optional.of(sourceToken));
        KeyPair keyPair = rsaKeyPair();

        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "vectorization lift shift",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );

        assertThat(export.bundle().path("manifest").path("vectorizationControlPlane").path("sourceConnection").path("id").asText())
            .isEqualTo(sourceConnection.getId());
        assertThat(export.secretSummary().items())
            .anySatisfy(item -> {
                assertThat(item.secretName()).isEqualTo(sourceToken.getName());
                assertThat(item.valueIncluded()).isTrue();
                assertThat(item.sources()).anyMatch(source -> source.startsWith("vectorization-source-connection"));
            });

        DeploymentEntity importedDeployment = deployment();
        importedDeployment.setId("dep-imported");
        importedDeployment.setName("Imported Deployment");
        importedDeployment.setEnvironmentName("production-staging");
        importedDeployment.setCustomerId("cust-imported");
        importedDeployment.setTenantId("ten-imported");
        importedDeployment.setActiveDraftId("drf-imported");
        DeploymentDraftEntity importedDraft = draft(importedDeployment.getId());
        importedDraft.setId("drf-imported");
        VectorizationPlanEntity importedBootstrapPlan = vectorizationPlan(importedDeployment.getId(), null);
        importedBootstrapPlan.setId("vpl-imported-bootstrap");
        importedBootstrapPlan.setCustomerId(importedDeployment.getCustomerId());
        importedBootstrapPlan.setTenantId(importedDeployment.getTenantId());
        importedBootstrapPlan.setName(importedDeployment.getName() + " vectorization");
        importedBootstrapPlan.setSyncState("BOOTSTRAP_REQUIRED");
        when(deploymentService.createDeployment(any(CreateDeploymentRequest.class))).thenReturn(new DeploymentSummary(
            importedDeployment.getId(),
            importedDeployment.getName(),
            importedDeployment.getEnvironmentName(),
            importedDeployment.getTemplateId(),
            "CONVERSATIONAL",
            null,
            null,
            importedDeployment.getStatus(),
            null,
            importedDeployment.getRuntimeBaseUrl(),
            false,
            false,
            false,
            importedDeployment.getCreatedAt(),
            com.ai.fabric.platform.backend.deployment.model.DeploymentPolicySummary.from(
                com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.UNRESTRICTED)
        ));
        when(deploymentRepository.findById(importedDeployment.getId())).thenReturn(Optional.of(importedDeployment));
        when(draftRepository.findById(importedDraft.getId())).thenReturn(Optional.of(importedDraft));
        when(vectorizationPlanRepository.findByDeploymentId(importedDeployment.getId())).thenReturn(Optional.of(importedBootstrapPlan));
        when(draftRepository.save(any(DeploymentDraftEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(platformSecretRepository.save(any(PlatformSecretEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(vectorizationSourceConnectionRepository.save(any(VectorizationSourceConnectionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(vectorizationPlanRevisionRepository.save(any(VectorizationPlanRevisionEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        List<String> savedPlanActiveRevisionIds = new ArrayList<>();
        when(vectorizationPlanRepository.save(any(VectorizationPlanEntity.class))).thenAnswer(invocation -> {
            VectorizationPlanEntity savedPlan = invocation.getArgument(0);
            savedPlanActiveRevisionIds.add(savedPlan.getActiveRevisionId());
            return savedPlan;
        });

        var result = service.importDeployment(new DeploymentImportRequest(
            export.bundle(),
            ImportMode.SEALED_CLONE,
            null,
            "Imported Deployment",
            "production-staging",
            "dtp-coolify-production",
            importedDeployment.getCustomerId(),
            importedDeployment.getTenantId(),
            privateKeyPem(keyPair),
            "sealed clone vectorization"
        ));

        assertThat(result.deploymentId()).isEqualTo(importedDeployment.getId());
        ArgumentCaptor<VectorizationSourceConnectionEntity> sourceCaptor = ArgumentCaptor.forClass(VectorizationSourceConnectionEntity.class);
        verify(vectorizationSourceConnectionRepository).save(sourceCaptor.capture());
        assertThat(sourceCaptor.getValue().getDeploymentId()).isEqualTo(importedDeployment.getId());
        assertThat(sourceCaptor.getValue().getCustomerId()).isEqualTo(importedDeployment.getCustomerId());
        assertThat(sourceCaptor.getValue().getSecretReferencesJson()).contains(sourceToken.getName());

        verify(vectorizationPlanRepository, never()).deleteByDeploymentId(importedDeployment.getId());
        InOrder replacementOrder = inOrder(
            vectorizationPlanRevisionRepository,
            vectorizationSourceConnectionRepository
        );
        replacementOrder.verify(vectorizationPlanRevisionRepository)
            .deleteByDeploymentId(importedDeployment.getId());
        replacementOrder.verify(vectorizationSourceConnectionRepository)
            .deleteByDeploymentId(importedDeployment.getId());
        replacementOrder.verify(vectorizationPlanRevisionRepository).flush();
        replacementOrder.verify(vectorizationSourceConnectionRepository).flush();
        replacementOrder.verify(vectorizationSourceConnectionRepository)
            .save(any(VectorizationSourceConnectionEntity.class));
        ArgumentCaptor<VectorizationPlanRevisionEntity> revisionCaptor = ArgumentCaptor.forClass(VectorizationPlanRevisionEntity.class);
        verify(vectorizationPlanRevisionRepository).save(revisionCaptor.capture());
        assertThat(revisionCaptor.getValue().getDeploymentId()).isEqualTo(importedDeployment.getId());
        assertThat(revisionCaptor.getValue().getSourceConnectionId()).isEqualTo(sourceCaptor.getValue().getId());
        assertThat(revisionCaptor.getValue().getMappingConfigJson()).contains("produs-safe-knowledge");

        ArgumentCaptor<VectorizationPlanEntity> planCaptor = ArgumentCaptor.forClass(VectorizationPlanEntity.class);
        verify(vectorizationPlanRepository, times(2)).save(planCaptor.capture());
        VectorizationPlanEntity finalSavedPlan = planCaptor.getAllValues().get(1);
        assertThat(savedPlanActiveRevisionIds).hasSize(2);
        assertThat(savedPlanActiveRevisionIds.get(0)).isNull();
        assertThat(savedPlanActiveRevisionIds.get(1)).isEqualTo(revisionCaptor.getValue().getId());
        assertThat(finalSavedPlan.getId()).isEqualTo(importedBootstrapPlan.getId());
        assertThat(finalSavedPlan.getDeploymentId()).isEqualTo(importedDeployment.getId());
        assertThat(finalSavedPlan.getSourceConnectionId()).isEqualTo(sourceCaptor.getValue().getId());
        assertThat(finalSavedPlan.getActiveRevisionId()).isEqualTo(revisionCaptor.getValue().getId());
        assertThat(finalSavedPlan.getSyncState()).isEqualTo("BOOTSTRAP_REQUIRED");
    }

    @Test
    void sealedCloneRestoresManagedProductServiceDependenciesWithoutSourceBinding() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        sourceDraft.setActionsConfigJson("""
            {
              "actions": [
                {
                  "id": "produs_catalog_export",
                  "adapterType": "mcp-tool",
                  "execution": {
                    "adapterType": "mcp-tool",
                    "mcp": {"serverRef": "produs-staging", "toolName": "produs.catalog.export"}
                  }
                }
              ]
            }
            """);
        PlatformManagedProductServiceEntity gateway = mcpGatewayService();
        PlatformSecretEntity gatewaySecret = deploymentSecret(
            gateway.getSecretName(),
            "gateway-secret-value",
            null
        );
        stubExportState(sourceDeployment, sourceDraft, gatewaySecret);
        when(managedProductServiceRepository.findByServiceRefIgnoreCase("mcp-execution-gateway"))
            .thenReturn(Optional.of(gateway));
        KeyPair keyPair = rsaKeyPair();

        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(
                ExportMode.SEALED_BACKUP,
                "managed service lift shift",
                new ExportRecipient(OPERATOR_PUBLIC_KEY, publicKeyPem(keyPair)),
                true,
                true
            )
        );

        assertThat(export.bundle().path("manifest").path("managedProductServiceDependencies")).hasSize(1);
        assertThat(export.bundle().path("manifest").path("managedProductServiceDependencies").get(0).path("serviceRef").asText())
            .isEqualTo("mcp-execution-gateway");
        assertThat(export.bundle().toString())
            .doesNotContain("https://mcp-execution-gateway.46.224.145.148.sslip.io")
            .doesNotContain("http://mcp-execution-gateway.internal");
        assertThat(export.secretSummary().items())
            .anySatisfy(item -> {
                assertThat(item.secretName()).isEqualTo(gateway.getSecretName());
                assertThat(item.valueIncluded()).isTrue();
                assertThat(item.sources()).anyMatch(source -> source.startsWith("managed-product-service"));
            });

        DeploymentEntity importedDeployment = deployment();
        importedDeployment.setId("dep-imported");
        importedDeployment.setName("Imported Deployment");
        importedDeployment.setEnvironmentName("production-staging");
        importedDeployment.setCustomerId("cust-imported");
        importedDeployment.setTenantId("ten-imported");
        importedDeployment.setActiveDraftId("drf-imported");
        DeploymentDraftEntity importedDraft = draft(importedDeployment.getId());
        importedDraft.setId("drf-imported");
        when(deploymentService.createDeployment(any(CreateDeploymentRequest.class))).thenReturn(new DeploymentSummary(
            importedDeployment.getId(),
            importedDeployment.getName(),
            importedDeployment.getEnvironmentName(),
            importedDeployment.getTemplateId(),
            "CONVERSATIONAL",
            null,
            null,
            importedDeployment.getStatus(),
            null,
            importedDeployment.getRuntimeBaseUrl(),
            false,
            false,
            false,
            importedDeployment.getCreatedAt(),
            com.ai.fabric.platform.backend.deployment.model.DeploymentPolicySummary.from(
                com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.UNRESTRICTED)
        ));
        when(deploymentRepository.findById(importedDeployment.getId())).thenReturn(Optional.of(importedDeployment));
        when(draftRepository.findById(importedDraft.getId())).thenReturn(Optional.of(importedDraft));
        when(draftRepository.save(any(DeploymentDraftEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(platformSecretRepository.save(any(PlatformSecretEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(managedProductServiceRepository.findByServiceRefIgnoreCase("mcp-execution-gateway"))
            .thenReturn(Optional.empty());
        when(managedProductServiceRepository.save(any(PlatformManagedProductServiceEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        service.importDeployment(new DeploymentImportRequest(
            export.bundle(),
            ImportMode.SEALED_CLONE,
            null,
            "Imported Deployment",
            "production-staging",
            "dtp-coolify-production",
            importedDeployment.getCustomerId(),
            importedDeployment.getTenantId(),
            privateKeyPem(keyPair),
            "sealed clone managed service"
        ));

        ArgumentCaptor<PlatformManagedProductServiceEntity> serviceCaptor =
            ArgumentCaptor.forClass(PlatformManagedProductServiceEntity.class);
        verify(managedProductServiceRepository).save(serviceCaptor.capture());
        PlatformManagedProductServiceEntity importedService = serviceCaptor.getValue();
        assertThat(importedService.getServiceRef()).isEqualTo("mcp-execution-gateway");
        assertThat(importedService.getBaseUrl()).isNull();
        assertThat(importedService.getPrivateNetworkUrl()).isNull();
        assertThat(importedService.getStatus()).isEqualTo("CREATED");
        assertThat(importedService.getEnvironmentScope()).isEqualTo("production-staging");
        assertThat(importedService.getDetailsJson()).contains("dtp-coolify-production");

        ArgumentCaptor<PlatformSecretEntity> secretCaptor = ArgumentCaptor.forClass(PlatformSecretEntity.class);
        verify(platformSecretRepository).save(secretCaptor.capture());
        assertThat(secretCaptor.getValue().getName()).isEqualTo(gateway.getSecretName());
        assertThat(secretCaptor.getValue().getDeploymentId()).isNull();
        assertThat(secretCaptor.getValue().getSecretValue()).isEqualTo("gateway-secret-value");
    }

    @Test
    void cloneImportRestoresMarketplaceInstallsAndRewritesDraftConfigReferences() throws Exception {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        sourceDeployment.setCustomerId("cust-source");
        sourceDeployment.setTenantId("ten-source");
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        sourceDraft.setMarketplaceDatasetConfigJson("""
            {
              "contractVersion": "MARKETPLACE_DATASET_CONFIG_V1",
              "datasets": [
                {
                  "datasetId": "produs-safe-service-category",
                  "marketplaceInstallId": "mpi-source-data",
                  "marketplacePluginId": "mkp-data-produs-safe-knowledge",
                  "marketplacePluginVersionId": "mkv-safe-knowledge-v1",
                  "entityType": "service-category",
                  "storageScope": "PLUGIN_SCOPED",
                  "sharingScope": "TENANT_SHARED",
                  "ingestionMode": "EXTERNAL_SYNC_FOLDER",
                  "updateStrategy": "REPLACE",
                  "handleRef": "plugin/mkp-data-produs-safe-knowledge/tenant/ten-source/produs-safe-service-category/f1c82e1ca554/service-category",
                  "datasetHash": "f1c82e1ca554",
                  "syncConnector": {"folderRef": "classpath:marketplace/produs-safe/*.jsonl"}
                }
              ]
            }
            """);
        sourceDraft.setKnowledgeSourceConfigJson("""
            {
              "sources": [
                {
                  "id": "produs-safe-service-category",
                  "adapterType": "shared-index",
                  "marketplaceInstallId": "mpi-source-data",
                  "handleRef": "plugin/mkp-data-produs-safe-knowledge/tenant/ten-source/produs-safe-service-category/f1c82e1ca554/service-category",
                  "filters": {
                    "knowledgeSourceHandleRef": "plugin/mkp-data-produs-safe-knowledge/tenant/ten-source/produs-safe-service-category/f1c82e1ca554/service-category"
                  }
                }
              ]
            }
            """);
        sourceDraft.setActionsConfigJson("""
            {
              "actions": [
                {
                  "id": "produs_catalog_export",
                  "marketplaceInstallId": "mpi-source-action",
                  "adapterType": "mcp-tool"
                }
              ]
            }
            """);
        sourceDraft.setSecurityConfigJson("""
            {
              "privateRuntimeAcceptedAudiences": "dep-test,produs-staging"
            }
            """);
        DeploymentMarketplacePluginInstallEntity dataInstall = marketplaceInstall(
            "mpi-source-data",
            sourceDeployment.getId(),
            "mkp-data-produs-safe-knowledge",
            "mkv-safe-knowledge-v1",
            "ENABLED"
        );
        DeploymentMarketplacePluginInstallEntity actionInstall = marketplaceInstall(
            "mpi-source-action",
            sourceDeployment.getId(),
            "mkp-action-produs-productization-read-mcp",
            "mkv-action-read-v1",
            "ENABLED"
        );
        MarketplacePluginEntity dataPlugin = marketplacePlugin(
            "mkp-data-produs-safe-knowledge",
            "produs-safe-knowledge",
            "DATA"
        );
        MarketplacePluginVersionEntity dataVersion = marketplaceVersion(
            "mkv-safe-knowledge-v1",
            dataPlugin.getId(),
            "1.0.0",
            validDataMarketplaceManifest()
        );
        MarketplacePluginDatasetEntity dataDataset = marketplaceDataset(
            "mpd-safe-service-category",
            dataPlugin.getId(),
            dataVersion.getId(),
            "produs-safe-service-category",
            "service-category"
        );
        dataDataset.setIngestionMode("EXTERNAL_DOCUMENT_STORAGE");
        dataDataset.setSourceConnectorConfigJson("{\"connectorType\":\"S3_COMPATIBLE_OBJECT_STORAGE\",\"bindingRef\":\"dsh-source-documents\"}");
        dataDataset.setDocumentPolicyJson("{\"allowedExtensions\":[\".txt\",\".json\"],\"maxSourceBytes\":1048576}");
        MarketplacePluginEntity actionPlugin = marketplacePlugin(
            "mkp-action-produs-productization-read-mcp",
            "produs-productization-read-mcp",
            "ACTION"
        );
        MarketplacePluginVersionEntity actionVersion = marketplaceVersion(
            "mkv-action-read-v1",
            actionPlugin.getId(),
            "1.0.0",
            validActionMarketplaceManifest()
        );
        stubExportState(sourceDeployment, sourceDraft);
        when(marketplacePluginInstallRepository.findByDeploymentIdOrderByUpdatedAtDesc(sourceDeployment.getId()))
            .thenReturn(List.of(dataInstall, actionInstall));
        when(marketplacePluginRepository.findById(dataPlugin.getId())).thenReturn(Optional.of(dataPlugin));
        when(marketplacePluginRepository.findById(actionPlugin.getId())).thenReturn(Optional.of(actionPlugin));
        when(marketplacePluginVersionRepository.findById(dataVersion.getId())).thenReturn(Optional.of(dataVersion));
        when(marketplacePluginVersionRepository.findById(actionVersion.getId())).thenReturn(Optional.of(actionVersion));
        when(marketplacePluginDatasetRepository.findByPluginVersionIdOrderByDatasetIdAsc(dataVersion.getId()))
            .thenReturn(List.of(dataDataset));
        when(marketplacePluginDatasetRepository.findByPluginVersionIdOrderByDatasetIdAsc(actionVersion.getId()))
            .thenReturn(List.of());
        VectorizationSourceConnectionEntity sourceConnection = vectorizationSourceConnection(
            sourceDeployment.getId(),
            "PRODUS_SAFE_KNOWLEDGE_EXPORT_TOKEN"
        );
        VectorizationPlanEntity sourcePlan = vectorizationPlan(sourceDeployment.getId(), sourceConnection.getId());
        sourcePlan.setActiveRevisionId("vpr-source");
        VectorizationPlanRevisionEntity sourceRevision = vectorizationRevision(
            sourceDeployment.getId(),
            sourcePlan.getId(),
            sourceConnection.getId()
        );
        sourceRevision.setMappingConfigJson("""
            {
              "entityMappings": {
                "produs-safe-knowledge": {
                  "recordIdField": "id",
                  "targetEntityTypeField": "vectorSpace",
                  "metadataStaticValuesByTargetEntityType": {
                    "service-category": {
                      "knowledgeSourceHandleRef": "plugin/mkp-data-produs-safe-knowledge/tenant/ten-source/produs-safe-service-category/f1c82e1ca554/service-category",
                      "knowledgeSourceId": "produs-safe-service-category",
                      "knowledgeSourceDatasetRef": "produs-safe-service-category"
                    }
                  }
                }
              }
            }
            """);
        when(vectorizationSourceConnectionRepository.findByDeploymentId(sourceDeployment.getId()))
            .thenReturn(Optional.of(sourceConnection));
        when(vectorizationPlanRepository.findByDeploymentId(sourceDeployment.getId()))
            .thenReturn(Optional.of(sourcePlan));
        when(vectorizationPlanRevisionRepository.findByPlanIdOrderByRevisionNumberDesc(sourcePlan.getId()))
            .thenReturn(List.of(sourceRevision));
        when(vectorizationPlanRepository.findByDeploymentId("dep-imported")).thenReturn(Optional.empty());

        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "marketplace lift shift", null, true, true)
        );
        assertThat(export.bundle().path("manifest").path("marketplaceCatalog").path("plugins"))
            .extracting(node -> node.path("id").asText())
            .containsExactlyInAnyOrder(dataPlugin.getId(), actionPlugin.getId());
        assertThat(export.bundle().path("manifest").path("marketplaceCatalog").path("versions"))
            .extracting(node -> node.path("id").asText())
            .containsExactlyInAnyOrder(dataVersion.getId(), actionVersion.getId());
        assertThat(export.bundle().path("manifest").path("marketplaceCatalog").path("datasets"))
            .extracting(node -> node.path("datasetId").asText())
            .containsExactly("produs-safe-service-category");
        assertThat(export.bundle().path("manifest").path("marketplaceCatalog").path("datasets").get(0)
            .path("sourceConnectorConfig").path("bindingRef").asText()).isEqualTo("dsh-source-documents");

        DeploymentEntity importedDeployment = deployment();
        importedDeployment.setId("dep-imported");
        importedDeployment.setName("Imported Deployment");
        importedDeployment.setEnvironmentName("production-staging");
        importedDeployment.setCustomerId("cust-imported");
        importedDeployment.setTenantId("ten-imported");
        importedDeployment.setActiveDraftId("drf-imported");
        DeploymentDraftEntity importedDraft = draft(importedDeployment.getId());
        importedDraft.setId("drf-imported");
        when(deploymentService.createDeployment(any(CreateDeploymentRequest.class))).thenReturn(new DeploymentSummary(
            importedDeployment.getId(),
            importedDeployment.getName(),
            importedDeployment.getEnvironmentName(),
            importedDeployment.getTemplateId(),
            "CONVERSATIONAL",
            null,
            null,
            importedDeployment.getStatus(),
            null,
            importedDeployment.getRuntimeBaseUrl(),
            false,
            false,
            false,
            importedDeployment.getCreatedAt(),
            com.ai.fabric.platform.backend.deployment.model.DeploymentPolicySummary.from(
                com.ai.fabric.platform.backend.deployment.model.DeploymentEnvironmentPolicy.UNRESTRICTED)
        ));
        when(deploymentRepository.findById(importedDeployment.getId())).thenReturn(Optional.of(importedDeployment));
        when(draftRepository.findById(importedDraft.getId())).thenReturn(Optional.of(importedDraft));
        when(draftRepository.save(any(DeploymentDraftEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(deploymentRepository.save(any(DeploymentEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(marketplacePluginRepository.save(any(MarketplacePluginEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(marketplacePluginVersionRepository.save(any(MarketplacePluginVersionEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(marketplacePluginDatasetRepository.findByPluginVersionIdAndDatasetId(
            "mkv-safe-knowledge-v1",
            "produs-safe-service-category"
        )).thenReturn(Optional.empty());
        when(marketplacePluginDatasetRepository.save(any(MarketplacePluginDatasetEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(marketplacePluginInstallRepository.findByDeploymentIdAndPluginIdAndPluginVersionId(
            importedDeployment.getId(),
            "mkp-data-produs-safe-knowledge",
            "mkv-safe-knowledge-v1"
        )).thenReturn(Optional.empty());
        when(marketplacePluginInstallRepository.findByDeploymentIdAndPluginIdAndPluginVersionId(
            importedDeployment.getId(),
            "mkp-action-produs-productization-read-mcp",
            "mkv-action-read-v1"
        )).thenReturn(Optional.empty());
        when(marketplacePluginInstallRepository.findByDeploymentIdAndPluginId(
            importedDeployment.getId(),
            "mkp-data-produs-safe-knowledge"
        )).thenReturn(Optional.empty());
        when(marketplacePluginInstallRepository.findByDeploymentIdAndPluginId(
            importedDeployment.getId(),
            "mkp-action-produs-productization-read-mcp"
        )).thenReturn(Optional.empty());
        when(marketplacePluginInstallRepository.save(any(DeploymentMarketplacePluginInstallEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        service.importDeployment(new DeploymentImportRequest(
            export.bundle(),
            ImportMode.CONFIG_ONLY_CLONE,
            null,
            "Imported Deployment",
            "production-staging",
            "dtp-coolify-production",
            importedDeployment.getCustomerId(),
            importedDeployment.getTenantId(),
            null,
            "marketplace import"
        ));

        ArgumentCaptor<DeploymentMarketplacePluginInstallEntity> installCaptor =
            ArgumentCaptor.forClass(DeploymentMarketplacePluginInstallEntity.class);
        verify(marketplacePluginInstallRepository, times(2)).save(installCaptor.capture());
        String importedDataInstallId = installCaptor.getAllValues().stream()
            .filter(install -> "mkp-data-produs-safe-knowledge".equals(install.getPluginId()))
            .findFirst()
            .orElseThrow()
            .getId();
        String importedActionInstallId = installCaptor.getAllValues().stream()
            .filter(install -> "mkp-action-produs-productization-read-mcp".equals(install.getPluginId()))
            .findFirst()
            .orElseThrow()
            .getId();
        assertThat(importedDataInstallId).isNotEqualTo("mpi-source-data");
        assertThat(importedActionInstallId).isNotEqualTo("mpi-source-action");

        ArgumentCaptor<MarketplacePluginDatasetEntity> datasetCaptor =
            ArgumentCaptor.forClass(MarketplacePluginDatasetEntity.class);
        verify(marketplacePluginDatasetRepository).save(datasetCaptor.capture());
        MarketplacePluginDatasetEntity savedDataset = datasetCaptor.getValue();
        assertThat(savedDataset.getPluginId()).isEqualTo("mkp-data-produs-safe-knowledge");
        assertThat(savedDataset.getPluginVersionId()).isEqualTo("mkv-safe-knowledge-v1");
        assertThat(savedDataset.getDatasetId()).isEqualTo("produs-safe-service-category");
        assertThat(savedDataset.getEntityType()).isEqualTo("service-category");
        assertThat(savedDataset.getSourceConnectorConfigJson()).contains("S3_COMPATIBLE_OBJECT_STORAGE");
        assertThat(savedDataset.getSourceConnectorConfigJson()).doesNotContain("dsh-source-documents");
        assertThat(savedDataset.getDocumentPolicyJson()).contains("maxSourceBytes", ".txt", ".json");

        ArgumentCaptor<DeploymentDraftEntity> draftCaptor = ArgumentCaptor.forClass(DeploymentDraftEntity.class);
        verify(draftRepository).save(draftCaptor.capture());
        DeploymentDraftEntity savedDraft = draftCaptor.getValue();
        assertThat(savedDraft.getMarketplaceDatasetConfigJson()).contains(importedDataInstallId);
        assertThat(savedDraft.getMarketplaceDatasetConfigJson()).doesNotContain("mpi-source-data", "ten-source");
        assertThat(savedDraft.getMarketplaceDatasetConfigJson()).contains("tenant/ten-imported");
        assertThat(savedDraft.getKnowledgeSourceConfigJson()).contains(importedDataInstallId);
        assertThat(savedDraft.getKnowledgeSourceConfigJson()).doesNotContain("mpi-source-data", "ten-source");
        assertThat(savedDraft.getKnowledgeSourceConfigJson()).contains("tenant/ten-imported");
        assertThat(savedDraft.getActionsConfigJson()).contains(importedActionInstallId);
        assertThat(savedDraft.getActionsConfigJson()).doesNotContain("mpi-source-action");
        assertThat(savedDraft.getSecurityConfigJson()).contains("dep-imported,produs-staging");
        assertThat(savedDraft.getSecurityConfigJson()).doesNotContain("dep-test");

        ArgumentCaptor<VectorizationPlanRevisionEntity> revisionCaptor =
            ArgumentCaptor.forClass(VectorizationPlanRevisionEntity.class);
        verify(vectorizationPlanRevisionRepository).save(revisionCaptor.capture());
        String importedMapping = revisionCaptor.getValue().getMappingConfigJson();
        assertThat(importedMapping).contains("tenant/ten-imported");
        assertThat(importedMapping).doesNotContain("tenant/ten-source");
        assertThat(importedMapping).contains("knowledgeSourceHandleRef");
    }

    @Test
    void importPreviewBlocksMarketplaceBundleWhenTargetMissingUnbundledCatalogRows() {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        sourceDraft.setMarketplaceDatasetConfigJson("""
            {
              "contractVersion": "MARKETPLACE_DATASET_CONFIG_V1",
              "datasets": [
                {
                  "datasetId": "produs-safe-service-category",
                  "marketplaceManaged": true,
                  "marketplaceInstallId": "mpi-source-data"
                }
              ]
            }
            """);
        DeploymentMarketplacePluginInstallEntity dataInstall = marketplaceInstall(
            "mpi-source-data",
            sourceDeployment.getId(),
            "mkp-data-produs-safe-knowledge",
            "mkv-safe-knowledge-v1",
            "ENABLED"
        );
        stubExportState(sourceDeployment, sourceDraft);
        when(marketplacePluginInstallRepository.findByDeploymentIdOrderByUpdatedAtDesc(sourceDeployment.getId()))
            .thenReturn(List.of(dataInstall));
        when(marketplacePluginRepository.findById("mkp-data-produs-safe-knowledge")).thenReturn(Optional.of(
            marketplacePlugin("mkp-data-produs-safe-knowledge", "produs-safe-knowledge", "DATA")));
        when(marketplacePluginVersionRepository.findById("mkv-safe-knowledge-v1")).thenReturn(Optional.of(
            marketplaceVersion("mkv-safe-knowledge-v1", "mkp-data-produs-safe-knowledge", "1.0.0", validDataMarketplaceManifest())));

        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "old bundle compatibility", null, true, true)
        );
        var oldStyleBundle = export.bundle().deepCopy();
        when(marketplacePluginRepository.findById("mkp-data-produs-safe-knowledge")).thenReturn(Optional.empty());
        when(marketplacePluginVersionRepository.findById("mkv-safe-knowledge-v1")).thenReturn(Optional.empty());
        ((com.fasterxml.jackson.databind.node.ObjectNode) oldStyleBundle.path("manifest")).remove("marketplaceCatalog");
        ((com.fasterxml.jackson.databind.node.ObjectNode) oldStyleBundle.path("integrity"))
            .put("manifestHash", sealingService.sha256(oldStyleBundle.path("manifest")));

        var preview = service.previewImport(new DeploymentImportPreviewRequest(
            oldStyleBundle,
            ImportMode.CONFIG_ONLY_CLONE,
            null,
            "Imported Deployment",
            "production-staging",
            "dtp-coolify-production",
            "cust-imported",
            "ten-imported",
            null,
            "preview old bundle"
        ));

        assertThat(preview.blockingIssues())
            .contains(
                "MARKETPLACE_PLUGIN_MISSING: mkp-data-produs-safe-knowledge",
                "MARKETPLACE_PLUGIN_VERSION_MISSING: mkv-safe-knowledge-v1",
                "MARKETPLACE_PLUGIN_DATASET_MISSING: mkv-safe-knowledge-v1/produs-safe-service-category"
            )
            .doesNotContain("BUNDLE_INTEGRITY_FAILED");
        assertThat(preview.warnings())
            .contains("Bundle does not include portable Marketplace catalog rows; target must already have referenced plugins.");
    }

    @Test
    void importPreviewBlocksBundledMarketplaceManifestOutsideV04Contract() {
        DeploymentBundleExportImportService service = service();
        DeploymentEntity sourceDeployment = deployment();
        DeploymentDraftEntity sourceDraft = draft(sourceDeployment.getId());
        DeploymentMarketplacePluginInstallEntity install = marketplaceInstall(
            "mpi-source-data",
            sourceDeployment.getId(),
            "mkp-data-produs-safe-knowledge",
            "mkv-safe-knowledge-v1",
            "ENABLED"
        );
        MarketplacePluginEntity plugin = marketplacePlugin(
            "mkp-data-produs-safe-knowledge",
            "produs-safe-knowledge",
            "DATA"
        );
        MarketplacePluginVersionEntity version = marketplaceVersion(
            "mkv-safe-knowledge-v1",
            plugin.getId(),
            "1.0.0",
            legacyDataMarketplaceManifest()
        );
        stubExportState(sourceDeployment, sourceDraft);
        when(marketplacePluginInstallRepository.findByDeploymentIdOrderByUpdatedAtDesc(sourceDeployment.getId()))
            .thenReturn(List.of(install));
        when(marketplacePluginRepository.findById(plugin.getId())).thenReturn(Optional.of(plugin));
        when(marketplacePluginVersionRepository.findById(version.getId())).thenReturn(Optional.of(version));
        when(marketplacePluginDatasetRepository.findByPluginVersionIdOrderByDatasetIdAsc(version.getId()))
            .thenReturn(List.of());

        var export = service.exportDeployment(
            sourceDeployment.getId(),
            new DeploymentExportRequest(ExportMode.CONFIG_ONLY, "invalid marketplace manifest", null, true, true)
        );
        var preview = service.previewImport(new DeploymentImportPreviewRequest(
            export.bundle(),
            ImportMode.CONFIG_ONLY_CLONE,
            null,
            "Imported Deployment",
            "production-staging",
            "dtp-coolify-production",
            "cust-imported",
            "ten-imported",
            null,
            "preview invalid marketplace manifest"
        ));

        assertThat(preview.blockingIssues())
            .anyMatch(issue -> issue.startsWith(
                "MARKETPLACE_PLUGIN_MANIFEST_INVALID: mkp-data-produs-safe-knowledge@1.0.0:"
            ))
            .anyMatch(issue -> issue.contains("AI_ENTITY_CONFIG_V0_4"))
            .anyMatch(issue -> issue.contains("LEGACY_ENTITY_PROPERTY_REMOVED"));
    }

    private DeploymentBundleExportImportService service() {
        return new DeploymentBundleExportImportService(
            objectMapper,
            deploymentRepository,
            draftRepository,
            versionRepository,
            releaseRepository,
            verificationRunRepository,
            resourceHandleRepository,
            managedVectorResourceRepository,
            marketplacePluginInstallRepository,
            marketplacePluginRepository,
            marketplacePluginVersionRepository,
            marketplacePluginDatasetRepository,
            marketplaceManifestService,
            secretBindingRepository,
            platformSecretRepository,
            publicApiDeploymentRepository,
            vectorizationPlanRepository,
            vectorizationSourceConnectionRepository,
            vectorizationPlanRevisionRepository,
            managedProductServiceRepository,
            productProvisioningProperties,
            deploymentAccessService,
            customerOfferDeploymentRepository,
            deploymentService,
            platformAuditService,
            sealingService,
            mock(com.ai.fabric.platform.backend.marketplace.service.MarketplacePluginDatasetDefinitionService.class)
        );
    }

    private void stubExportState(DeploymentEntity deployment, DeploymentDraftEntity draft, PlatformSecretEntity... secrets) {
        when(deploymentRepository.findById(deployment.getId())).thenReturn(Optional.of(deployment));
        when(deploymentAccessService.requireDeploymentAdminAccess(deployment)).thenReturn(deployment);
        when(draftRepository.findById(draft.getId())).thenReturn(Optional.of(draft));
        when(versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deployment.getId())).thenReturn(List.of());
        when(releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deployment.getId())).thenReturn(Optional.empty());
        when(verificationRunRepository.findByDeploymentIdOrderByCreatedAtDesc(deployment.getId())).thenReturn(List.of());
        when(marketplacePluginInstallRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId())).thenReturn(List.of());
        when(resourceHandleRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId())).thenReturn(List.of());
        when(managedVectorResourceRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId())).thenReturn(List.of());
        when(vectorizationPlanRepository.findByDeploymentId(deployment.getId())).thenReturn(Optional.empty());
        when(vectorizationSourceConnectionRepository.findByDeploymentId(deployment.getId())).thenReturn(Optional.empty());
        when(secretBindingRepository.findByDeploymentIdOrderBySecretPurposeAsc(deployment.getId())).thenReturn(List.of());
        when(publicApiDeploymentRepository.findByDeploymentId(deployment.getId())).thenReturn(List.of());
        when(platformSecretRepository.findByScopeTypeAndDeploymentIdOrderByUpdatedAtDesc(
            PlatformSecretScopeType.DEPLOYMENT_MANAGED,
            deployment.getId()
        )).thenReturn(List.of(secrets));
        for (PlatformSecretEntity secret : secrets) {
            when(platformSecretRepository.findById(secret.getName())).thenReturn(Optional.of(secret));
        }
    }

    private static DeploymentEntity deployment() {
        Instant now = Instant.now();
        DeploymentEntity deployment = new DeploymentEntity();
        deployment.setId("dep-test");
        deployment.setName("Test Deployment");
        deployment.setEnvironmentName("staging");
        deployment.setTemplateId("dev-openai-qdrant");
        deployment.setBehaviorType("CONVERSATIONAL");
        deployment.setStatus("DRAFT");
        deployment.setCustomerId("cust-test");
        deployment.setTenantId("ten-test");
        deployment.setActiveDraftId("drf-test");
        deployment.setRuntimeBaseUrl("https://runtime.example.test");
        deployment.setConnectorBaseUrl("https://connector.example.test");
        deployment.setCreatedAt(now);
        deployment.setUpdatedAt(now);
        return deployment;
    }

    private static DeploymentDraftEntity draft(String deploymentId) {
        Instant now = Instant.now();
        DeploymentDraftEntity draft = new DeploymentDraftEntity();
        draft.setId("drf-test");
        draft.setDeploymentId(deploymentId);
        draft.setRevisionNumber(1);
        draft.setStatus("DRAFT");
        draft.setActionsConfigJson("{\"actions\":[]}");
        draft.setEntityConfigJson("{\"ai-entities\":{}}");
        draft.setRoutingConfigJson("{\"actions\":{}}");
        draft.setProviderConfigJson("{\"runtimeSecret\":\"${MANAGED_DEPLOYMENT_SECRET}\",\"curatedModuleId\":\"default\"}");
        draft.setSecurityConfigJson("{}");
        draft.setPromptConfigJson("{}");
        draft.setKnowledgeSourceConfigJson(DeploymentDraftEntity.DEFAULT_KNOWLEDGE_SOURCE_CONFIG_JSON);
        draft.setShellConfigJson(DeploymentDraftEntity.DEFAULT_SHELL_CONFIG_JSON);
        draft.setMarketplaceDatasetConfigJson(DeploymentDraftEntity.DEFAULT_MARKETPLACE_DATASET_CONFIG_JSON);
        draft.setCreatedAt(now);
        draft.setUpdatedAt(now);
        return draft;
    }

    private static DeploymentReleaseEntity release(String deploymentId, String status) {
        Instant now = Instant.now();
        DeploymentReleaseEntity release = new DeploymentReleaseEntity();
        release.setId("rel-source");
        release.setDeploymentId(deploymentId);
        release.setDeploymentVersionId("ver-source");
        release.setStatus(status);
        release.setVerificationStatus("PASSED");
        release.setProvisioningStatus("ACTIVE");
        release.setProvisioningTarget("COOLIFY");
        release.setTargetProfileId("dtp-source");
        release.setProviderType(DeploymentProviderType.COOLIFY);
        release.setProviderResourceHandleId("dpr-source");
        release.setVerificationRunId("vrf-source");
        release.setProvisioningDetailsJson("{\"providerResourceHandleId\":\"dpr-source\"}");
        release.setCreatedAt(now);
        release.setAppliedAt(now);
        release.setUpdatedAt(now);
        return release;
    }

    private static DeploymentVerificationRunEntity verificationRun(String deploymentId, String status) {
        Instant now = Instant.now();
        DeploymentVerificationRunEntity run = new DeploymentVerificationRunEntity();
        run.setId("vrf-source");
        run.setDeploymentId(deploymentId);
        run.setReleaseId("rel-source");
        run.setDeploymentVersionId("ver-source");
        run.setVerificationType("POST_APPLY");
        run.setStatus(status);
        run.setSummaryMessage("verification passed");
        run.setChecksJson("[]");
        run.setCreatedAt(now);
        run.setCompletedAt(now);
        return run;
    }

    private static DeploymentProviderResourceHandleEntity providerHandle(String deploymentId, String status) {
        Instant now = Instant.now();
        DeploymentProviderResourceHandleEntity handle = new DeploymentProviderResourceHandleEntity();
        handle.setId("dpr-source");
        handle.setDeploymentId(deploymentId);
        handle.setReleaseId("rel-source");
        handle.setTargetProfileId("dtp-source");
        handle.setProviderType(DeploymentProviderType.COOLIFY);
        handle.setResourceKind("DATABASE");
        handle.setProviderResourceUuid("source-db-uuid");
        handle.setFqdn("source-runtime.example.test");
        handle.setStatus(status);
        handle.setLastObservedStatus(status);
        handle.setLastObservedAt(now);
        handle.setMetadataJson("{\"source\":\"coolify\"}");
        handle.setCreatedAt(now);
        handle.setUpdatedAt(now);
        return handle;
    }

    private static DeploymentManagedVectorResourceEntity managedVectorResource(String deploymentId, String status) {
        Instant now = Instant.now();
        DeploymentManagedVectorResourceEntity resource = new DeploymentManagedVectorResourceEntity();
        resource.setId("mvr-source");
        resource.setDeploymentId(deploymentId);
        resource.setDeploymentVersionId("ver-source");
        resource.setDeploymentReleaseId("rel-source");
        resource.setVendor("QDRANT");
        resource.setVectorStrategy("qdrant");
        resource.setVectorProvisioningMode("MANAGED");
        resource.setManagedMode("PLATFORM_MANAGED");
        resource.setResourceType("COLLECTION");
        resource.setResourceName("source-collection");
        resource.setResourceReference("source-collection");
        resource.setEndpoint("https://source-vector.example.test");
        resource.setResourceStatus(status);
        resource.setProvisioningState(status);
        resource.setSecretReferenceNamesJson("[]");
        resource.setDetailsJson("{}");
        resource.setCreatedAt(now);
        resource.setUpdatedAt(now);
        return resource;
    }

    private static PlatformSecretEntity deploymentSecret(String name, String value, String deploymentId) {
        PlatformSecretEntity secret = new PlatformSecretEntity();
        secret.setName(name);
        secret.setSecretValue(value);
        secret.setDeploymentId(deploymentId);
        secret.setScopeType(PlatformSecretScopeType.DEPLOYMENT_MANAGED);
        secret.setOwnerType(PlatformSecretOwnerType.PLATFORM_MANAGED);
        secret.setManagedByPlatform(true);
        secret.setCleanupPolicy(PlatformSecretCleanupPolicy.DELETE_ON_HARD_DELETE);
        secret.setSecretPurpose("runtime");
        secret.setUpdatedAt(Instant.now());
        return secret;
    }

    private static PlatformManagedProductServiceEntity mcpGatewayService() {
        Instant now = Instant.now();
        PlatformManagedProductServiceEntity service = new PlatformManagedProductServiceEntity();
        service.setId("psv-mcp-gateway");
        service.setServiceRef("mcp-execution-gateway");
        service.setDisplayName("MCP Execution Gateway");
        service.setProductFamily("MCP");
        service.setServiceKind("MCP_EXECUTION_GATEWAY_SERVICE");
        service.setDeploymentMode("SHARED");
        service.setTenantMode("MULTI_TENANT");
        service.setEnvironmentScope("staging");
        service.setDesiredReplicas(1);
        service.setActualReplicas(1);
        service.setMinReplicas(1);
        service.setMaxReplicas(3);
        service.setBaseUrl("https://mcp-execution-gateway.46.224.145.148.sslip.io");
        service.setPrivateNetworkUrl("http://mcp-execution-gateway.internal");
        service.setHealthPath("/actuator/health");
        service.setServiceRoot("product-services/mcp-execution-gateway-service");
        service.setDockerfilePath("product-services/mcp-execution-gateway-service/deploy/container/Dockerfile");
        service.setSecretName("MANAGED_PRODUCT_MCP_EXECUTION_GATEWAY_API_KEY");
        service.setStatus("ACTIVE");
        service.setDetailsJson("""
            {
              "providerType": "COOLIFY",
              "targetProfileId": "dtp-coolify-staging",
              "coolifyApplicationUuid": "staging-app",
              "lastReconcileStatus": "SUCCESS"
            }
            """);
        service.setCreatedAt(now);
        service.setUpdatedAt(now);
        return service;
    }

    private static DeploymentMarketplacePluginInstallEntity marketplaceInstall(String id,
                                                                               String deploymentId,
                                                                               String pluginId,
                                                                               String pluginVersionId,
                                                                               String status) {
        Instant now = Instant.now();
        DeploymentMarketplacePluginInstallEntity install = new DeploymentMarketplacePluginInstallEntity();
        install.setId(id);
        install.setDeploymentId(deploymentId);
        install.setPluginId(pluginId);
        install.setPluginVersionId(pluginVersionId);
        install.setStatus(status);
        install.setConfigJson("{}");
        install.setSecretRefsJson("{}");
        install.setCreatedAt(now);
        install.setUpdatedAt(now);
        return install;
    }

    private static MarketplacePluginEntity marketplacePlugin(String id, String slug, String pluginType) {
        Instant now = Instant.now();
        MarketplacePluginEntity plugin = new MarketplacePluginEntity();
        plugin.setId(id);
        plugin.setSlug(slug);
        plugin.setDisplayName(slug);
        plugin.setPluginType(pluginType);
        plugin.setPublisherSlug("produs");
        plugin.setPublisherDisplayName("ProdUS");
        plugin.setShortDescription("ProdUS Marketplace plugin.");
        plugin.setStatus("PUBLISHED");
        plugin.setCreatedAt(now);
        plugin.setUpdatedAt(now);
        return plugin;
    }

    private static String validDataMarketplaceManifest() {
        return dataMarketplaceManifest("""
            {
              "indexing": {"enabled": true, "max-characters": 8000},
              "analysis": {"enabled": false, "after": []},
              "searchable-fields": [
                {
                  "name": "content",
                  "destinations": ["SEMANTIC_SEARCH", "RAG_CONTEXT"],
                  "preprocessing": "CLEAN",
                  "max-length": 8000,
                  "priority": 100,
                  "required": true
                }
              ],
              "metadata-fields": [
                {
                  "name": "tenantId",
                  "data-type": "ID",
                  "destinations": ["VECTOR_METADATA"],
                  "priority": 100,
                  "required": true,
                  "sanitize-pii": false
                }
              ]
            }
            """);
    }

    private static String legacyDataMarketplaceManifest() {
        return dataMarketplaceManifest("""
            {
              "entity-type": "service-category",
              "description": "Legacy service category knowledge.",
              "features": ["embedding", "search"],
              "auto-embedding": true,
              "enable-search": true,
              "indexable": true
            }
            """);
    }

    private static String dataMarketplaceManifest(String entityConfig) {
        return """
            {
              "schemaVersion": 1,
              "pluginType": "DATA",
              "compatibility": {"requiredCapabilities": ["knowledgeSources"]},
              "pricing": {"pricingModel": "FREE"},
              "permissions": {
                "contributesKnowledgeSources": true,
                "requiresSharedDatasetAccess": true
              },
              "contributions": {
                "entityConfig": {
                  "ai-entities": {
                    "service-category": %s
                  }
                },
                "datasets": [
                  {
                    "datasetId": "produs-safe-service-category",
                    "entityType": "service-category",
                    "storageScope": "PLUGIN_SCOPED",
                    "sharingScope": "TENANT_SHARED",
                    "ingestionMode": "PACKAGED_SEED",
                    "updateStrategy": "UPSERT_BY_ID",
                    "seedDatasetRef": "classpath:marketplace/produs-safe-service-category.jsonl"
                  }
                ],
                "knowledgeSources": [
                  {
                    "sourceType": "shared-index",
                    "sourceKey": "produs-safe-service-category",
                    "datasetRef": "produs-safe-service-category",
                    "entityType": "service-category",
                    "attributionLabel": "ProdUS service categories"
                  }
                ]
              }
            }
            """.formatted(entityConfig);
    }

    private static String validActionMarketplaceManifest() {
        return """
            {
              "schemaVersion": 1,
              "pluginType": "ACTION",
              "compatibility": {"requiredCapabilities": ["actions"]},
              "pricing": {"pricingModel": "FREE"},
              "permissions": {"contributesActions": true},
              "contributions": {
                "actions": [
                  {
                    "actionId": "produs_catalog_export",
                    "adapterType": "mcp-tool",
                    "description": "Export the ProdUS catalog.",
                    "readOnly": true,
                    "execution": {
                      "adapterType": "mcp-tool",
                      "mcp": {
                        "serverRef": "produs",
                        "toolName": "produs_catalog_export"
                      }
                    }
                  }
                ]
              }
            }
            """;
    }

    private static MarketplacePluginVersionEntity marketplaceVersion(String id,
                                                                     String pluginId,
                                                                     String versionLabel,
                                                                     String manifestJson) {
        Instant now = Instant.now();
        MarketplacePluginVersionEntity version = new MarketplacePluginVersionEntity();
        version.setId(id);
        version.setPluginId(pluginId);
        version.setVersion(versionLabel);
        version.setReleaseChannel("stable");
        version.setStatus("PUBLISHED");
        version.setManifestJson(manifestJson);
        version.setCreatedAt(now);
        version.setPublishedAt(now);
        return version;
    }

    private static MarketplacePluginDatasetEntity marketplaceDataset(String id,
                                                                     String pluginId,
                                                                     String pluginVersionId,
                                                                     String datasetId,
                                                                     String entityType) {
        Instant now = Instant.now();
        MarketplacePluginDatasetEntity dataset = new MarketplacePluginDatasetEntity();
        dataset.setId(id);
        dataset.setPluginId(pluginId);
        dataset.setPluginVersionId(pluginVersionId);
        dataset.setDatasetId(datasetId);
        dataset.setEntityType(entityType);
        dataset.setStorageScope("PLUGIN_SCOPED");
        dataset.setSharingScope("TENANT_SHARED");
        dataset.setIngestionMode("EXTERNAL_SYNC_FOLDER");
        dataset.setUpdateStrategy("UPSERT_BY_ID");
        dataset.setVectorizationProfile("default");
        dataset.setHandleTemplate("plugin/${pluginId}/tenant/${tenantId}/${datasetId}/${datasetHash}/${entityType}");
        dataset.setConnectorType("FILE_FOLDER");
        dataset.setConnectorConfigJson("{\"folderRef\":\"classpath:marketplace/produs-safe/*.jsonl\"}");
        dataset.setDatasetHash("f1c82e1ca554");
        dataset.setCreatedAt(now);
        dataset.setUpdatedAt(now);
        return dataset;
    }

    private static VectorizationSourceConnectionEntity vectorizationSourceConnection(String deploymentId, String secretName) {
        Instant now = Instant.now();
        VectorizationSourceConnectionEntity connection = new VectorizationSourceConnectionEntity();
        connection.setId("vcn-source");
        connection.setDeploymentId(deploymentId);
        connection.setCustomerId("cust-test");
        connection.setTenantId("ten-test");
        connection.setName("ProdUS safe knowledge export");
        connection.setAdapterType("REST_API");
        connection.setAuthMode("BEARER");
        connection.setStatus("ACTIVE");
        connection.setConnectionConfigJson("{\"baseUrl\":\"https://produs-api.example.test\",\"path\":\"/api/ai/loomai/knowledge-export\"}");
        connection.setSecretReferencesJson("{\"platformSecretRefs\":{\"token\":\"" + secretName + "\"}}");
        connection.setDiscoverySummaryJson("{\"recordCount\":157}");
        connection.setCreatedAt(now);
        connection.setUpdatedAt(now);
        return connection;
    }

    private static VectorizationPlanEntity vectorizationPlan(String deploymentId, String sourceConnectionId) {
        Instant now = Instant.now();
        VectorizationPlanEntity plan = new VectorizationPlanEntity();
        plan.setId("vpl-source");
        plan.setDeploymentId(deploymentId);
        plan.setCustomerId("cust-test");
        plan.setTenantId("ten-test");
        plan.setName("ProdUS vectorization");
        plan.setStatus("ACTIVE");
        plan.setRunnerMode("PLATFORM_MANAGED_AUTO");
        plan.setSyncState("READY");
        plan.setSyncReasonCodesJson("[]");
        plan.setSyncReasonDetailsJson("{}");
        plan.setSourceConnectionId(sourceConnectionId);
        plan.setCreatedAt(now);
        plan.setUpdatedAt(now);
        return plan;
    }

    private static VectorizationPlanRevisionEntity vectorizationRevision(String deploymentId, String planId, String sourceConnectionId) {
        Instant now = Instant.now();
        VectorizationPlanRevisionEntity revision = new VectorizationPlanRevisionEntity();
        revision.setId("vpr-source");
        revision.setPlanId(planId);
        revision.setDeploymentId(deploymentId);
        revision.setRevisionNumber(3);
        revision.setStatus("ACTIVE");
        revision.setSourceConnectionId(sourceConnectionId);
        revision.setEntityScopeJson("[\"produs-safe-knowledge\"]");
        revision.setMappingConfigJson("{\"entityMappings\":{\"produs-safe-knowledge\":{\"targetEntityTypeField\":\"vectorSpace\"}}}");
        revision.setExecutionConfigJson("{\"pageSize\":100,\"batchSize\":100}");
        revision.setIndexedOutputHash("source-index-hash");
        revision.setCreatedByActorId("operator-test");
        revision.setCreatedAt(now);
        revision.setUpdatedAt(now);
        return revision;
    }

    private static KeyPair rsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static String publicKeyPem(KeyPair keyPair) {
        return pem("PUBLIC KEY", keyPair.getPublic().getEncoded());
    }

    private static String privateKeyPem(KeyPair keyPair) {
        return pem("PRIVATE KEY", keyPair.getPrivate().getEncoded());
    }

    private static String pem(String label, byte[] key) {
        return "-----BEGIN " + label + "-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key)
            + "\n-----END " + label + "-----\n";
    }
}
