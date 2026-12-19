package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginEntity;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplacePluginVersionEntity;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginRepository;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplacePluginVersionRepository;
import com.ai.fabric.platform.backend.marketplace.service.MarketplaceManifestService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Installation-owned catalogue defaults only; never creates customer grants or deployed resources. */
@Service
public class SelfHostedCatalogBootstrapService {
    public static final String STAGING_TARGET = "dtp-self-hosted-staging";
    public static final String PRODUCTION_TARGET = "dtp-self-hosted-production";
    private static final String DOCUMENT_TEMPLATE = "mkp-template-document-knowledge-assistant";
    private static final String DOCUMENT_VERSION = "mkv-self-hosted-document-template-v2";
    private static final String MOUNTED_DATA = "mkp-data-document-knowledge-mounted-demo";
    private static final String MOUNTED_VERSION = "mkv-self-hosted-mounted-documents-v2";
    private static final String SUPPORT_VERSION = "mkv-self-hosted-support-template-v2";
    private static final List<String> SEEDED_TARGETS = List.of(
        "dtp-railway-stub-default", "dtp-railway-api-default", "dtp-coolify-staging", "dtp-coolify-production",
        "dtp-coolify-prod-staging", "dtp-coolify-staging-behavior", "dtp-coolify-production-behavior");

    private final InstallationProperties installation;
    private final MarketplacePluginRepository plugins;
    private final MarketplacePluginVersionRepository versions;
    private final MarketplaceManifestService manifests;
    private final DeploymentTargetProfileRepository targets;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public SelfHostedCatalogBootstrapService(InstallationProperties installation, MarketplacePluginRepository plugins,
        MarketplacePluginVersionRepository versions, MarketplaceManifestService manifests,
        DeploymentTargetProfileRepository targets, JdbcTemplate jdbc, ObjectMapper mapper) {
        this.installation = installation;
        this.plugins = plugins;
        this.versions = versions;
        this.manifests = manifests;
        this.targets = targets;
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Transactional
    public void reconcile() {
        if (!installation.selfHosted()) return;
        seed("support-documents.1.1.0.manifest.json", "ai-support-documents");
        seed("support-tickets.1.0.0.manifest.json", "support-tickets");
        seed("ai-support-workspace.1.3.0.manifest.json", "ai-support-workspace");
        var mounted = localMountedDocuments();
        if (mounted != null) {
            localTemplate(DOCUMENT_TEMPLATE, DOCUMENT_VERSION, mounted);
            localTemplate("mkp-template-ai-support-workspace", SUPPORT_VERSION, mounted);
        }
        disableUnusedSeededTargets();
        // V160 creates no offers; V232 only derives offers from existing operator inputs.
        // There is no seeded hosted grant to revoke, and immutable offers are not rewritten.
    }

    @Transactional(readOnly = true)
    public Catalogue catalogue() {
        if (!installation.selfHosted()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var choices = new ArrayList<Template>();
        choices.add(new Template("standard", null, null, "custom-start-from-scratch"));
        for (String pluginId : List.of(DOCUMENT_TEMPLATE, "mkp-template-ai-support-workspace")) {
            String versionId = DOCUMENT_TEMPLATE.equals(pluginId) ? DOCUMENT_VERSION : SUPPORT_VERSION;
            versions.findById(versionId).filter(version -> "PUBLISHED".equals(version.getStatus())
                && pluginId.equals(version.getPluginId()))
                .filter(version -> plugins.findById(pluginId).filter(plugin -> plugin.getOwnerCustomerId() == null
                    && "PUBLIC".equals(plugin.getVisibility()) && "ACTIVE".equals(plugin.getStatus())).isPresent())
                .ifPresent(version -> choices.add(new Template(
                DOCUMENT_TEMPLATE.equals(pluginId) ? "ai-customer-experience" : "ai-support-experience",
                pluginId, version.getVersion(), object(version.getManifestJson())
                    .at("/contributions/template/templateId").asText("custom-start-from-scratch"))));
        }
        return new Catalogue(List.copyOf(choices), List.of(target(STAGING_TARGET, "staging"),
            target(PRODUCTION_TARGET, "production")));
    }

    public record Catalogue(List<Template> templates, List<Target> targets) { }
    public record Template(String code, String pluginId, String pluginVersion, String templateId) { }
    public record Target(String id, String environment, boolean registered) { }

    private Target target(String id, String environment) {
        return new Target(id, environment, targets.findById(id).filter(profile -> profile.isActive()
            && environment.equals(profile.getEnvironmentName())).isPresent());
    }

    private void seed(String resource, String slug) {
        ObjectNode manifest;
        try (var stream = new ClassPathResource("selfhosted/catalogue/" + resource).getInputStream()) {
            manifest = (ObjectNode) mapper.readTree(stream);
        } catch (Exception error) {
            throw new IllegalStateException("Cannot read bundled self-hosted catalogue: " + resource, error);
        }
        String pluginId = manifest.path("pluginId").asText();
        var existing = plugins.findById(pluginId);
        // Never adopt an operator/private resource merely because its ID matches a bundled definition.
        if (existing.isPresent() && (existing.get().getOwnerCustomerId() != null
            || !"PUBLIC".equals(existing.get().getVisibility()) || !"ACTIVE".equals(existing.get().getStatus()))) return;
        MarketplacePluginEntity plugin = existing.orElseGet(() -> {
            var created = new MarketplacePluginEntity();
            created.setId(pluginId);
            created.setSlug(slug);
            created.setDisplayName(manifest.path("displayName").asText());
            created.setPluginType(manifest.path("pluginType").asText());
            created.setPublisherSlug("loom");
            created.setPublisherDisplayName("LoomAI");
            created.setShortDescription(manifest.path("description").asText());
            created.setStatus("ACTIVE");
            created.setCreatedAt(Instant.now());
            created.setUpdatedAt(created.getCreatedAt());
            return plugins.save(created);
        });
        if (versions.findByPluginIdAndVersion(pluginId, manifest.path("version").asText()).isPresent()) return;
        publish(plugin, "mkv-self-hosted-" + slug + "-" + manifest.path("version").asText(), manifest);
    }

    private MarketplacePluginVersionEntity localMountedDocuments() {
        var local = versions.findById(MOUNTED_VERSION);
        if (local.isPresent()) {
            if (!MOUNTED_DATA.equals(local.get().getPluginId()))
                throw new IllegalStateException("Self-hosted mounted document version ID is occupied");
            return local.get();
        }
        var source = latest(MOUNTED_DATA).orElse(null);
        if (source == null) return null;
        var manifest = object(source.getManifestJson()).deepCopy();
        manifest.put("version", source.getVersion() + "-self-hosted.2");
        manifest.put("displayName", "Local documents");
        ((ObjectNode) manifest.path("compatibility")).putArray("supportedDeploymentTargets")
            .add("custom-start-from-scratch").add("dev-openai-lucene");
        for (var entry : manifest.at("/contributions/datasets")) {
            var dataset = (ObjectNode) entry;
            dataset.put("storageScope", "CUSTOMER_SCOPED");
            var connector = (ObjectNode) dataset.path("sourceConnector");
            connector.put("connectorType", "MOUNTED_FOLDER");
            connector.put("storageOwnership", "BOUND_CONNECTION");
        }
        for (var entry : manifest.at("/contributions/knowledgeSources")) {
            var knowledgeSource = (ObjectNode) entry;
            if (!"deployment-private-vector".equals(knowledgeSource.path("adapterType").asText())) continue;
            var authModes = knowledgeSource.path("authModes");
            // Preserve explicit source permissions and filters; add only authenticated Console preview.
            if (authModes.isArray() && !authModes.isEmpty()
                && java.util.stream.StreamSupport.stream(authModes.spliterator(), false)
                    .noneMatch(mode -> "PLATFORM_PROXY_SESSION".equals(mode.asText()))) {
                ((com.fasterxml.jackson.databind.node.ArrayNode) authModes).add("PLATFORM_PROXY_SESSION");
            }
        }
        return publish(plugins.findById(MOUNTED_DATA).orElseThrow(), MOUNTED_VERSION, manifest);
    }

    private void localTemplate(String pluginId, String versionId, MarketplacePluginVersionEntity mounted) {
        var local = versions.findById(versionId);
        if (local.isPresent()) {
            if (!pluginId.equals(local.get().getPluginId()))
                throw new IllegalStateException("Self-hosted template version ID is occupied");
            return;
        }
        var plugin = plugins.findById(pluginId).orElse(null);
        if (plugin == null || plugin.getOwnerCustomerId() != null || !"PUBLIC".equals(plugin.getVisibility())
            || !"ACTIVE".equals(plugin.getStatus())) return;
        latest(pluginId).ifPresent(source -> {
            ObjectNode manifest = object(source.getManifestJson()).deepCopy();
            manifest.put("version", source.getVersion() + "-self-hosted.2");
            ((ObjectNode) manifest.path("compatibility")).putArray("supportedDeploymentTargets")
                .add("custom-start-from-scratch").add("dev-openai-lucene");
            var contribution = (ObjectNode) manifest.at("/contributions/template");
            contribution.put("templateId", "custom-start-from-scratch");
            var refs = contribution.putArray("requiredPluginRefs");
            String mountedRef = MOUNTED_DATA + "@" + mounted.getVersion();
            refs.add(mountedRef);
            var defaults = contribution.path("requiredPluginInstallDefaults").isObject()
                ? (ObjectNode) contribution.get("requiredPluginInstallDefaults")
                : contribution.putObject("requiredPluginInstallDefaults");
            defaults.putObject(mountedRef).putObject("config")
                .put("documentStorageBindingRef", "slot:document-storage");
            for (var reference : object(source.getManifestJson()).at("/contributions/template/requiredPluginRefs")) {
                String ref = reference.asText();
                if ("mkp-template-ai-support-workspace".equals(pluginId) && ref.startsWith("mkp-action-support-tickets@")) {
                    defaults.remove(ref);
                    continue;
                }
                if (!ref.startsWith("mkp-data-document-knowledge-s3@") && !ref.startsWith("mkp-data-ai-support-documents@"))
                    refs.add(ref);
                else defaults.remove(ref);
            }
            publish(plugin, versionId, manifest);
        });
    }

    private java.util.Optional<MarketplacePluginVersionEntity> latest(String pluginId) {
        if (plugins.findById(pluginId).filter(plugin -> plugin.getOwnerCustomerId() == null
            && "PUBLIC".equals(plugin.getVisibility()) && "ACTIVE".equals(plugin.getStatus())).isEmpty())
            return java.util.Optional.empty();
        return versions.findByPluginIdOrderByPublishedAtDesc(pluginId).stream()
            .filter(version -> "PUBLISHED".equals(version.getStatus()))
            .filter(version -> !version.getVersion().contains("-self-hosted.")).findFirst();
    }

    private MarketplacePluginVersionEntity publish(MarketplacePluginEntity plugin, String id, ObjectNode manifest) {
        // A collision is not authority to replace an immutable definition or another plugin's version.
        if (versions.existsById(id)) throw new IllegalStateException("Self-hosted catalogue version ID is occupied: " + id);
        var version = new MarketplacePluginVersionEntity();
        version.setId(id);
        version.setPluginId(plugin.getId());
        version.setVersion(manifest.path("version").asText());
        version.setReleaseChannel("GA");
        version.setStatus("PUBLISHED");
        version.setManifestJson(manifest.toString());
        version.setReviewedByActorId("system");
        version.setReviewedAt(Instant.now());
        version.setReviewNotes("010.79: bundled local configuration definition; not a runtime artifact, deployment or verified release.");
        version.setCreatedAt(version.getReviewedAt());
        version.setPublishedAt(version.getReviewedAt());
        manifests.parseAndValidate(plugin, version);
        return versions.save(version);
    }

    private void disableUnusedSeededTargets() {
        // Any existing Brain/service history makes this an operator-owned installation, not a clean seed.
        // Preserve all targets in that case rather than interrupting an active or retained resource.
        for (String query : List.of("select count(*) from platform_deployments",
            "select count(*) from deployment_provider_resource_handles",
            "select count(*) from platform_managed_product_services where deployment_id is not null or railway_service_id is not null or deployment_mode = 'DEDICATED_COOLIFY'",
            "select count(*) from platform_managed_inference_services where deployment_id is not null or railway_service_id is not null or deployment_mode = 'DEDICATED_COOLIFY'")) {
            if (jdbc.queryForObject(query, Long.class) != 0) return;
        }
        for (String id : SEEDED_TARGETS) {
            targets.findById(id).ifPresent(profile -> {
                if (!profile.isActive() && !profile.isDefaultForRuntime()
                    && !profile.isDefaultForRestartableServices() && !profile.isPlatformServicesAllowed()) return;
                profile.setActive(false);
                profile.setDefaultForRuntime(false);
                profile.setDefaultForRestartableServices(false);
                profile.setPlatformServicesAllowed(false);
                profile.setUpdatedAt(Instant.now());
                targets.save(profile);
            });
        }
    }

    private ObjectNode object(String json) {
        try {
            JsonNode node = mapper.readTree(json);
            if (node instanceof ObjectNode object) return object;
        } catch (Exception error) {
            throw new IllegalStateException("Invalid self-hosted catalogue definition", error);
        }
        throw new IllegalStateException("Self-hosted catalogue definition must be an object");
    }
}
