package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentReleaseEndpointService;
import com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

/** Resolves only the operator's verified, normally published assistant release. */
@Service
@org.springframework.transaction.annotation.Transactional
public class AuthoringBrainBindingService {
    public record Binding(String deploymentId, String releaseId, String runtimeUrl, String profileId,
                          String specialistId, String bundleHash, int maxWrites, int maxCorrections,
                          List<String> scopes, boolean autonomousEnabled, Map<String, List<String>> assignments) {
        public Binding {
            assignments = assignments == null ? Map.of() : Map.copyOf(assignments);
        }
        public Binding(String deploymentId, String releaseId, String runtimeUrl, String profileId,
            String specialistId, String bundleHash, int maxWrites, int maxCorrections, List<String> scopes, boolean autonomousEnabled) {
            this(deploymentId, releaseId, runtimeUrl, profileId, specialistId, bundleHash, maxWrites, maxCorrections, scopes, autonomousEnabled, Map.of());
        }
        public Binding(String deploymentId, String releaseId, String runtimeUrl, String profileId,
            String specialistId, String bundleHash, int maxWrites, int maxCorrections, List<String> scopes) {
            this(deploymentId, releaseId, runtimeUrl, profileId, specialistId, bundleHash, maxWrites, maxCorrections, scopes, false);
        }
    }
    private final AuthoringProperties properties;
    private final DeploymentRepository deployments;
    private final DeploymentReleaseRepository releases;
    private final DeploymentVersionRepository versions;
    private final DeploymentReleaseEndpointService endpoints;
    private final DeploymentRuntimeAuthorityService authority;
    private final ObjectMapper mapper;
    public AuthoringBrainBindingService(AuthoringProperties properties, DeploymentRepository deployments,
        DeploymentReleaseRepository releases, DeploymentVersionRepository versions, DeploymentReleaseEndpointService endpoints,
        DeploymentRuntimeAuthorityService authority, ObjectMapper mapper) {
        this.properties = properties; this.deployments = deployments; this.releases = releases;
        this.versions = versions; this.endpoints = endpoints; this.authority = authority; this.mapper = mapper;
    }
    public Binding resolve(String task) {
        return resolve(task, false);
    }
    public Binding conversationBinding() { return resolve("CONFIGURATION", true); }
    private Binding resolve(String task, boolean conversationOnly) {
        var candidate = candidate(task, conversationOnly);
        authority.requireReleaseUnchangedForProvisioning(candidate.deployment(), candidate.version(), candidate.release());
        return candidate.binding();
    }

    // Request-local only. Always verify frozen authority before returning a binding or issuing headers.
    private record Candidate(DeploymentEntity deployment, DeploymentVersionEntity version,
                             DeploymentReleaseEntity release, Binding binding) {}
    private Candidate candidate(String task, boolean conversationOnly) {
        if (!properties.isEnabled() || !conversationOnly && !properties.isConfiguredBrainEnabled()) throw unavailable();
        var pin = properties.getWorkflowAuthorityPin();
        String releaseId = properties.getManagedReleaseId();
        DeploymentReleaseEntity release;
        DeploymentEntity deployment;
        DeploymentVersionEntity version;
        if (pin != null && !pin.isBlank()) {
            if (releaseId == null || releaseId.isBlank()) throw unavailable();
            // Authentication and issuance each load their own fresh publication.
            var row = releases.findPublication(properties.getDeploymentId(), releaseId).orElseThrow(AuthoringBrainBindingService::unavailable);
            release = row.getPublicationRelease();
            deployment = row.getPublicationDeployment();
            version = row.getPublicationVersion();
            if (!releaseId.equals(release.getId())) throw unavailable();
        } else {
            release = (releaseId == null || releaseId.isBlank()
                ? releases.findTopByDeploymentIdOrderByCreatedAtDesc(properties.getDeploymentId()) : releases.findById(releaseId))
                .orElseThrow(AuthoringBrainBindingService::unavailable);
            deployment = deployments.findById(release.getDeploymentId()).orElseThrow(AuthoringBrainBindingService::unavailable);
            version = versions.findById(release.getDeploymentVersionId()).orElseThrow(AuthoringBrainBindingService::unavailable);
        }
        if (!properties.getDeploymentId().equals(release.getDeploymentId()) || !"APPLIED_VERIFIED".equals(release.getStatus())
            || !"PASSED".equals(release.getVerificationStatus()) || !properties.getDeploymentId().equals(deployment.getId())
            || !properties.getCustomerId().equals(deployment.getCustomerId()) || !properties.getTenantId().equals(deployment.getTenantId())
            || !release.getDeploymentVersionId().equals(deployment.getActiveVersionId())
            || !release.getDeploymentVersionId().equals(version.getId()) || !deployment.getId().equals(version.getDeploymentId())
            || !"PUBLISHED".equals(version.getStatus())) throw unavailable();
        if (properties.fleetManaged() && (!properties.validFleetIdentity()
            || !"managed-configuration-assistant".equals(deployment.getTemplateId())
            || !properties.getFleetTargetId().equals(release.getTargetProfileId())
            || !"ACTIVE".equals(release.getProvisioningStatus())
            || !"EMBEDDED".equals(endpoints.details(release).path("connectorPlacement").asText()))) throw unavailable();
        JsonNode behavior;
        try { behavior = mapper.readTree(version.getBehaviorConfigJson()); }
        catch (Exception invalid) { throw unavailable(); }
        if (com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.enabled(behavior)) throw unavailable();
        if (pin != null && !pin.isBlank()) {
            String expected = deployment.getId() + "/" + release.getId() + "/" + behavior.at("/workflowAssistance/contentHash").asText();
            if (!pin.equals("VALIDATE_V1/" + expected) && !pin.equals("RENEWABLE_V1/" + expected)) throw unavailable();
        }
        if (conversationOnly) return new Candidate(deployment, version, release,
            new Binding(deployment.getId(), release.getId(), endpoints.runtimeBaseUrl(release), "", "",
            behavior.at("/workflowAssistance/contentHash").asText(), 0, 0,
            List.of("configuration:author", "chat:query", "chat:messages", "chat:conversations")));
        if (!WorkflowAssistanceCompiler.enabled(behavior)) throw unavailable();
        var config = behavior.path(WorkflowAssistanceCompiler.FIELD);
        var bundle = config.path("compiled"); String hash = config.path("contentHash").asText();
        new WorkflowAssistanceCompiler(mapper).verifyCompiled(bundle, hash);
        String profile = bundle.path("defaultProfileId").asText();
        for (var route : bundle.path("taskBindings")) if (task.equals(route.path("task").asText())) profile = route.path("profileId").asText();
        var assignments = new java.util.LinkedHashMap<String, List<String>>();
        if (bundle.has("managedTeam")) {
            var target = "CONFIGURATION".equals(task) ? "guide" : profile;
            profile = bundle.path("defaultProfileId").asText();
            if (!"setup".equals(profile) || bundle.at("/managedTeam/version").asInt() != 1) throw unavailable();
            for (var item : bundle.path("profiles")) {
                var id = item.path("id").asText();
                if (!AuthoringTeam.eligible(task, id) || !"BRAIN_SETUP".equals(task) && !target.equals(id)) continue;
                var actions = new java.util.ArrayList<String>();
                item.path("allowedActions").forEach(action -> actions.add(action.asText()));
                assignments.put(id, List.copyOf(actions));
            }
            if (assignments.isEmpty()) throw unavailable();
        }
        JsonNode selected = null;
        for (var item : bundle.path("profiles")) if (profile.equals(item.path("id").asText())) selected = item;
        if (selected == null) throw unavailable();
        var scopes = new LinkedHashSet<>(List.of("configuration:author", "chat:query", "chat:messages", "chat:conversations"));
        if (assignments.isEmpty()) selected.path("requiredScopes").forEach(scope -> scopes.add(scope.asText()));
        else {
            scopes.add("specialist:" + selected.path("specialistRef").asText());
            for (var child : bundle.path("profiles")) if (assignments.containsKey(child.path("id").asText()))
                child.path("requiredScopes").forEach(scope -> scopes.add(scope.asText()));
        }
        var binding = new Binding(deployment.getId(), release.getId(), endpoints.runtimeBaseUrl(release), profile,
            selected.path("specialistRef").asText(), hash,
            AuthoringNativeCapabilities.WRITES.stream().anyMatch(action -> scopes.contains("action:" + action)) ? bundle.at("/policy/maxWriteSteps").asInt() : 0,
            bundle.at("/policy/maxCorrections").asInt(), List.copyOf(scopes), bundle.at("/goal/enabled").asBoolean(), assignments);
        return new Candidate(deployment, version, release, binding);
    }
    boolean renewable(Binding pinned) {
        // Fleet pins each goal to the verified publication at admission. renewHeaders reloads and
        // compares the entire binding before every renewal, including release, profile and scope.
        if (properties.fleetManaged()) return properties.validFleetIdentity()
            && properties.getDeploymentId().equals(pinned.deploymentId())
            && !pinned.assignments().isEmpty() && pinned.autonomousEnabled();
        return !pinned.assignments().isEmpty() && pinned.autonomousEnabled()
            && ("RENEWABLE_V1/" + pinned.deploymentId() + "/" + pinned.releaseId() + "/" + pinned.bundleHash())
                .equals(properties.getWorkflowAuthorityPin());
    }
    Map<String, String> renewHeaders(Binding pinned, String task, String sessionId) {
        var current = candidate(task, false);
        if (!pinned.equals(current.binding())) throw new ResponseStatusException(
            org.springframework.http.HttpStatus.CONFLICT, "AUTHORING_PINNED_DEFINITION_UNAVAILABLE");
        // Issuance itself checks persisted release authority, secret revisions and provisioning.
        return authority.issueReviewedIntegrationSessionHeaders(current.deployment(), current.version(), current.release(),
            "authoring:" + sessionId, current.binding().scopes());
    }
    public Map<String, String> headers(Binding binding, String sessionId) {
        var current = candidate("CONFIGURATION", true);
        if (!binding.releaseId().equals(current.binding().releaseId()) || !binding.bundleHash().equals(current.binding().bundleHash())
            || !binding.deploymentId().equals(current.binding().deploymentId())) throw unavailable();
        // The issuer checks the frozen release, current secrets and provisioning inside its transaction.
        return authority.issueReviewedIntegrationSessionHeaders(current.deployment(), current.version(), current.release(),
            "authoring:" + sessionId, binding.scopes());
    }
    public com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding identity(String releaseId) {
        var current = candidate("CONFIGURATION", false);
        if (!current.binding().releaseId().equals(releaseId)) throw unavailable();
        return authority.requireReleaseUnchangedForProvisioning(current.deployment(), current.version(), current.release()).binding();
    }
    private static ResponseStatusException unavailable() { return new ResponseStatusException(SERVICE_UNAVAILABLE, "AUTHORING_MANAGED_BRAIN_UNAVAILABLE"); }
}
