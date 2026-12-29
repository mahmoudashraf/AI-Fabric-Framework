package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.PreservedExternalBindingKinds;
import com.ai.fabric.platform.backend.deployment.model.UpdateDeploymentDraftRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetProfileService;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

/** Bootstrap only. Publication, funding, provisioning and verification remain normal deployment operations. */
@Service
public class SelfHostedManagedAssistantBootstrap {
    public record Install(String targetProfileId) { }
    public record Installation(String deploymentId, String draftId, String targetProfileId, String status) { }
    private static final Set<String> LOCAL_TARGETS = Set.of("dtp-self-hosted-staging", "dtp-self-hosted-production");
    private final InstallationProperties installation;
    private final AuthoringProperties properties;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentRepository deployments;
    private final DeploymentTargetProfileService targets;
    private final ObjectProvider<DeploymentService> deploymentService;
    private final ObjectProvider<ManagedAssistantRuntime> managedRuntime;
    private final ConfigurationAssistantTemplate template;
    private final PlatformSecretService secrets;
    private final DeploymentProviderSecretResolutionService providerSecrets;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;
    private final String platformUrl;

    public SelfHostedManagedAssistantBootstrap(InstallationProperties installation, AuthoringProperties properties,
        DeploymentProviderResourceHandleRepository handles, DeploymentRepository deployments,
        DeploymentTargetProfileService targets, ObjectProvider<DeploymentService> deploymentService,
        ObjectProvider<ManagedAssistantRuntime> managedRuntime, ConfigurationAssistantTemplate template,
        PlatformSecretService secrets, DeploymentProviderSecretResolutionService providerSecrets,
        PlatformAuditService audit, ObjectMapper mapper,
        @Value("${platform.assistant.platform-base-url:${platform.delivery.public-base-url:}}") String platformUrl) {
        this.installation = installation; this.properties = properties; this.handles = handles;
        this.deployments = deployments; this.targets = targets; this.deploymentService = deploymentService;
        this.managedRuntime = managedRuntime; this.template = template; this.secrets = secrets;
        this.providerSecrets = providerSecrets; this.audit = audit; this.mapper = mapper; this.platformUrl = platformUrl;
    }

    @Transactional
    public Installation install(Install request) {
        if (!installation.selfHosted() || properties.fleetManaged()) throw new ResponseStatusException(NOT_FOUND);
        return prepare(request, null);
    }

    @Transactional
    public Installation installFleetDraft(Install request, String environment) {
        if (installation.selfHosted() || !properties.validFleetIdentity() || environment == null) throw invalid();
        return prepare(request, environment);
    }

    private Installation prepare(Install request, String fleetEnvironment) {
        var actor = PlatformSecurityContext.currentPrincipal();
        if (actor == null || actor.role() != PlatformRole.PLATFORM_ADMIN) throw new ResponseStatusException(FORBIDDEN);
        if (request == null) throw invalid();
        var target = requireLocalTarget(request.targetProfileId());
        if (fleetEnvironment != null && !fleetEnvironment.equals(target.getEnvironmentName())) throw invalid();
        requiredPlatformUrl();
        if (properties.getManagedReleaseId() != null && !properties.getManagedReleaseId().isBlank()) throw invalid();
        if (adopted()) throw invalid();
        boolean creating = !deployments.existsById(properties.getDeploymentId());
        managedRuntime.getObject().ensureInternalOwner();
        var created = deploymentService.getObject().createManagedConfigurationAssistant(target.getEnvironmentName(), properties, template);
        var deployment = deployments.findById(created.id()).orElseThrow(SelfHostedManagedAssistantBootstrap::invalid);
        if (!usesLocalLifecycle(deployment) || deployment.getActiveDraftId() == null) throw invalid();
        if (creating && fleetEnvironment == null) {
            var draft = deploymentService.getObject().getActiveDraftForDeployment(deployment.getId());
            var provider = (ObjectNode) draft.providerConfig().deepCopy();
            provider.put("aiStateStorageMode", "MANAGED_POSTGRES");
            deploymentService.getObject().updateDraft(draft.id(),
                new UpdateDeploymentDraftRequest(null, null, null, provider, null, null));
        }
        // Never adopt a different deployment's tool credential, even on first installation.
        String existingToolKey = secrets.resolveSecret(properties.getApiKeySecretRef());
        if (fleetEnvironment != null && (creating != (existingToolKey == null || existingToolKey.isBlank())
            || !"DRAFT".equals(deployment.getStatus()) || deployment.getActiveVersionId() != null)) throw invalid();
        if (existingToolKey == null || existingToolKey.isBlank()) {
            byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
            secrets.upsertManagedSecret(properties.getApiKeySecretRef(), Base64.getUrlEncoder().withoutPadding().encodeToString(bytes),
                Map.of("deploymentId", deployment.getId(), "purpose", "LOCAL_CONFIGURATION_ASSISTANT_TOOLS"));
        }
        audit.record(fleetEnvironment == null ? "AUTHORING_LOCAL_DRAFT_INSTALLED" : "AUTHORING_FLEET_DRAFT_INSTALLED",
            "DEPLOYMENT", deployment.getId(),
            Map.of("targetProfileId", target.getId(), "draftId", deployment.getActiveDraftId()));
        return new Installation(deployment.getId(), deployment.getActiveDraftId(), target.getId(), deployment.getStatus());
    }

    public boolean usesLocalLifecycle(DeploymentEntity deployment) {
        if (deployment == null || !properties.getDeploymentId().equals(deployment.getId())) return false;
        if (properties.fleetManaged()) {
            if (!properties.validFleetIdentity() || installation.selfHosted() || adopted()) throw invalid();
        } else if (!installation.selfHosted()) return false;
        // The system identity and any adopted service are not transferable to another customer or lifecycle.
        if (!properties.getCustomerId().equals(deployment.getCustomerId()) || !properties.getTenantId().equals(deployment.getTenantId())) throw invalid();
        if (!properties.fleetManaged() && adopted()) return false;
        if (!"managed-configuration-assistant".equals(deployment.getTemplateId())) throw invalid();
        return true;
    }

    public void requireProvisioningTarget(DeploymentEntity deployment, DeploymentReleaseEntity release) {
        if (!usesLocalLifecycle(deployment)) return;
        if (release == null || !deployment.getId().equals(release.getDeploymentId())
            || release.getProviderType() != DeploymentProviderType.COOLIFY
            || !deployment.getEnvironmentName().equals(requireLocalTarget(release.getTargetProfileId()).getEnvironmentName())) throw invalid();
    }

    public Map<String, String> environment(DeploymentEntity deployment, DeploymentVersionEntity version, DeploymentReleaseEntity release) {
        if (!usesLocalLifecycle(deployment)) return Map.of();
        requireProvisioningTarget(deployment, release);
        if (version == null || !deployment.getId().equals(version.getDeploymentId())
            || !version.getId().equals(release.getDeploymentVersionId())) throw invalid();
        var key = providerSecrets.resolve(deployment.getId(), "OPENAI_API_KEY", null);
        if (key == null || !key.resolved() || key.value() == null || key.value().isBlank()
            || !deployment.getId().equals(key.summary().deploymentId()) || !"OPENAI_API_KEY".equals(key.summary().secretPurpose())
            || key.summary().fallbackUsed() || !"REQUIRE_OVERRIDE".equals(key.summary().bindingMode())
            || !"DEPLOYMENT_OVERRIDE".equals(key.summary().scopeType()) || !"DEPLOYMENT".equals(key.summary().ownerType())) throw invalid();
        var environment = new LinkedHashMap<String, String>();
        if (properties.fleetManaged()) {
            // Protected workflow messages need the JDBC security provider on the standard Runtime.
            environment.put("AI_EXECUTION_ASYNC_REPOSITORY", "JDBC");
            environment.put("AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA", "false");
            environment.put("LOOMAI_CONFIGURATION_ASSISTANT_PROTECT_HISTORY", "true");
        } else environment.put("SPRING_PROFILES_ACTIVE", "configured-authoring");
        String callback = requiredPlatformUrl();
        environment.put("LOOMAI_CONFIGURATION_ASSISTANT_PLATFORM_BASE_URL", callback);
        if ("http".equals(URI.create(callback).getScheme())) {
            environment.put("LOOMAI_CONFIGURATION_ASSISTANT_ALLOW_PRIVATE_HTTP", "true");
            environment.put("LOOMAI_CONFIGURATION_ASSISTANT_INSTALLATION_MODE", "SELF_HOSTED");
            environment.put("LOOMAI_CONFIGURATION_ASSISTANT_PRIVATE_HTTP_ORIGIN", callback);
        }
        var toolKey = secrets.resolveSecret(properties.getApiKeySecretRef());
        if (toolKey == null || toolKey.isBlank()) throw invalid();
        environment.put("LOOMAI_CONFIGURATION_ASSISTANT_TOOL_KEY", toolKey);
        environment.put("LOOMAI_CONFIGURATION_ASSISTANT_ENABLED", Boolean.toString(
            com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.enabled(parseBehavior(version))));
        environment.put("LOOMAI_AUTHORING_ENABLED", "false");
        environment.put("LOOMAI_CONVERSATION_CONTROL_ENABLED", "true");
        environment.put("AI_CHAT_CONTROL_ENABLED", "true");
        for (String field : Set.of("LOOMAI_DOCUMENTS_ENABLED", "LOOMAI_SMART_BRAIN_ENABLED", "LOOMAI_CONVERSATION_HANDOVER_ENABLED",
            "AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS", "AI_INDEXING_ENABLED", "AI_DATA_SYNC_ENABLED")) environment.put(field, "false");
        environment.put("OPENAI_API_KEY", key.value());
        ManagedAssistantRuntime.preserveProviderCredential(environment, key.value());
        return environment;
    }

    public static boolean workflowMatches(JsonNode expected, JsonNode actual) {
        boolean enabled = expected.path("enabled").asBoolean();
        return actual.path("ready").asBoolean() && actual.path("enabled").asBoolean() == enabled
            && (!enabled || !expected.path("contentHash").asText().isBlank()
                && expected.path("contentHash").asText().equals(actual.path("contentHash").asText()));
    }

    private boolean adopted() {
        return handles.findByDeploymentIdOrderByUpdatedAtDesc(properties.getDeploymentId()).stream()
            .anyMatch(handle -> PreservedExternalBindingKinds.MANAGED_ASSISTANT.equals(handle.getResourceKind()));
    }
    private com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity requireLocalTarget(String id) {
        if (properties.fleetManaged()) {
            if (!properties.validFleetIdentity() || !properties.getFleetTargetId().equals(id)) throw invalid();
            var target = targets.requireActiveProfile(id);
            if (!id.equals(target.getId()) || target.getProviderType() != DeploymentProviderType.COOLIFY
                || !"IMAGE_SOURCE".equals(target.getSourceStrategy())) throw invalid();
            try {
                var defaults = mapper.readTree(target.getResourceDefaultsJson());
                if (defaults == null || !defaults.path("allowEmbeddedConnector").isBoolean()
                    || !defaults.path("allowEmbeddedConnector").booleanValue()
                    || !"COOLIFY_POSTGRES".equals(defaults.path("runtimeDatabaseMode").asText())) throw invalid();
            } catch (java.io.IOException | IllegalArgumentException malformed) { throw invalid(); }
            return target;
        }
        if (id == null || !LOCAL_TARGETS.contains(id)) throw invalid();
        var target = targets.requireActiveProfile(id);
        if (target.getProviderType() != DeploymentProviderType.COOLIFY
            || !"self-hosted-coolify".equals(target.getCredentialRefId())
            || !id.equals("dtp-self-hosted-" + target.getEnvironmentName())) throw invalid();
        return target;
    }
    private String requiredPlatformUrl() {
        try {
            URI uri = URI.create(platformUrl);
            boolean local = installation.selfHosted() && "http".equals(uri.getScheme()) && uri.getHost() != null
                && uri.getHost().matches("[a-zA-Z][a-zA-Z0-9-]{0,62}") && !"localhost".equalsIgnoreCase(uri.getHost())
                && uri.getPort() > 0 && uri.getPort() <= 65535;
            // Only server configuration may select a private Docker callback address, never assistant input.
            if (!("https".equals(uri.getScheme()) || local) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) throw invalid();
            return platformUrl;
        } catch (IllegalArgumentException malformed) { throw invalid(); }
    }
    private JsonNode parseBehavior(DeploymentVersionEntity version) {
        try { return mapper.readTree(version.getBehaviorConfigJson()); }
        catch (Exception malformed) { throw invalid(); }
    }
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(CONFLICT, "AUTHORING_LOCAL_INSTALLATION_CONTRACT_CHANGED");
    }
}
