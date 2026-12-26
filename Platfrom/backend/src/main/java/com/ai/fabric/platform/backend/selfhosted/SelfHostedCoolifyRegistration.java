package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderCredentialEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderCredentialRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileResolver;
import com.ai.fabric.platform.backend.deployment.service.CoolifyApiClient;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class SelfHostedCoolifyRegistration {
    public static final String CREDENTIAL = "self-hosted-coolify";
    private static final String TOKEN = "MANAGED_SELF_HOSTED_COOLIFY_TOKEN";
    private final InstallationProperties installation;
    private final DeploymentProviderCredentialRepository credentials;
    private final DeploymentTargetProfileRepository targets;
    private final PlatformSecretService secrets;
    private final CoolifyTargetProfileResolver resolver;
    private final ObjectMapper mapper;
    private final PlatformAuditService audit;
    private final CoolifyApiClient client;

    public SelfHostedCoolifyRegistration(InstallationProperties installation,
        DeploymentProviderCredentialRepository credentials, DeploymentTargetProfileRepository targets,
        PlatformSecretService secrets, CoolifyTargetProfileResolver resolver, ObjectMapper mapper,
        PlatformAuditService audit, CoolifyApiClient client) {
        this.installation = installation;
        this.credentials = credentials;
        this.targets = targets;
        this.secrets = secrets;
        this.resolver = resolver;
        this.mapper = mapper;
        this.audit = audit;
        this.client = client;
    }

    public record Request(String baseUrl, String apiToken, String projectUuid, String serverUuid,
        String destinationUuid, String stagingEnvironmentUuid, String productionEnvironmentUuid,
        String apiVersionPinned, String publicDomainSuffix, String runtimeDatabaseImage, Boolean forceHttps, Boolean allowEmbeddedConnector) {
        @Override public String toString() { return "SelfHostedCoolifyRequest[credentials redacted]"; }
    }
    public record Result(List<String> targetProfileIds, String verificationStatus) { }

    @Transactional
    public Result register(Request request) {
        if (!installation.selfHosted()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (request == null) throw invalid("Local Coolify registration is required.");
        String url = text(request.baseUrl(), 2048);
        try {
            URI uri = URI.create(url);
            if (!List.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !List.of("", "/").contains(uri.getPath())) throw invalid("Invalid Coolify controller URL.");
        } catch (IllegalArgumentException error) { throw invalid("Invalid Coolify controller URL."); }
        String token = text(request.apiToken(), 8192);
        String project = text(request.projectUuid(), 64);
        String server = text(request.serverUuid(), 64);
        String destination = text(request.destinationUuid(), 64);
        String staging = text(request.stagingEnvironmentUuid(), 64);
        String production = text(request.productionEnvironmentUuid(), 64);
        if (staging.equals(production)) throw invalid("Staging and production require distinct native environments.");
        String version = text(request.apiVersionPinned(), 64);
        String databaseImage = request.runtimeDatabaseImage();
        if (databaseImage != null && !databaseImage.matches("[a-z0-9][a-z0-9._/:-]{0,240}@sha256:[a-f0-9]{64}"))
            throw invalid("The installation database image must use an immutable repository digest.");
        String suffix = request.publicDomainSuffix() == null ? "" : request.publicDomainSuffix().trim();
        if (suffix.length() > 253 || !suffix.isEmpty() && !suffix.matches("[a-zA-Z0-9.-]+"))
            throw invalid("Invalid local app domain suffix.");
        Instant now = Instant.now();
        var credential = credentials.findById(CREDENTIAL).orElseGet(DeploymentProviderCredentialEntity::new);
        if (credential.getId() != null && (credential.getProviderType() != DeploymentProviderType.COOLIFY
            || !TOKEN.equals(credential.getSecretRef()))) throw conflict();
        credential.setId(CREDENTIAL);
        credential.setName("This installation's Coolify controller");
        credential.setProviderType(DeploymentProviderType.COOLIFY);
        credential.setSecretRef(TOKEN);
        credential.setStatus("ACTIVE");
        if (credential.getCreatedAt() == null) credential.setCreatedAt(now);
        credential.setUpdatedAt(now);
        secrets.upsertManagedSecret(TOKEN, token, Map.of("installation", "SELF_HOSTED"));
        credentials.saveAndFlush(credential);
        var stage = profile("staging", staging, url, project, server, destination, version, suffix, request.forceHttps(), now);
        var prod = profile("production", production, url, project, server, destination, version, suffix, request.forceHttps(), now);
        var connection = resolver.requireConnection(stage);
        if (client.listProjects(connection).stream().noneMatch(value -> project.equals(value.uuid())))
            throw invalid("The local Coolify project could not be verified.");
        var environments = client.listEnvironments(connection, project);
        if (environments.stream().noneMatch(value -> staging.equals(value.uuid()) && "staging".equals(value.name())
                && project.equals(value.projectUuid()))
            || environments.stream().noneMatch(value -> production.equals(value.uuid()) && "production".equals(value.name())
                && project.equals(value.projectUuid())))
            throw invalid("Staging and production must belong to the registered local Coolify project.");
        // Native controller evidence protects placement; registration never fabricates a deployed release.
        for (var target : List.of(stage, prod)) {
            var checked = resolver.preflight(target);
            if (!"PASSED".equals(checked.status()))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Local Coolify placement verification did not pass.");
        }
        for (var target : List.of(stage, prod)) {
            // Fill installation prerequisites only; repeat setup must not overwrite operator configuration.
            try {
                var defaults = mapper.readTree(target.getResourceDefaultsJson());
                if (!(defaults instanceof ObjectNode object)) throw conflict();
                if (!object.has("runtimeDatabaseMode")) object.put("runtimeDatabaseMode", "COOLIFY_POSTGRES");
                if (databaseImage != null && !object.has("runtimeDatabaseImage")) object.put("runtimeDatabaseImage", databaseImage);
                if (Boolean.TRUE.equals(request.allowEmbeddedConnector())) {
                    if (!object.has("allowEmbeddedConnector")) object.put("allowEmbeddedConnector", true);
                    if (object.path("allowEmbeddedConnector").asBoolean(false) && !object.has("limitsCpus")) {
                        if (!object.has("runtimeLimitsCpus")) object.put("runtimeLimitsCpus", "1.0");
                        if (!object.has("connectorLimitsCpus")) object.put("connectorLimitsCpus", "0.25");
                    }
                }
                target.setResourceDefaultsJson(object.toString());
            } catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw conflict(); }
            targets.save(target);
        }
        audit.record("SELF_HOSTED_COOLIFY_REGISTERED", "INSTALLATION", CREDENTIAL,
            Map.of("serverUuid", server, "destinationUuid", destination,
                "targetIds", List.of(stage.getId(), prod.getId())));
        return new Result(List.of(stage.getId(), prod.getId()), "PASSED");
    }

    private DeploymentTargetProfileEntity profile(String environment, String environmentUuid, String url,
        String project, String server, String destination, String version, String suffix, Boolean forceHttps, Instant now) {
        String id = "dtp-self-hosted-" + environment;
        var entity = targets.findById(id).orElseGet(DeploymentTargetProfileEntity::new);
        ObjectNode config = mapper.createObjectNode().put("baseUrl", url).put("projectUuid", project)
            .put("serverUuid", server).put("destinationUuid", destination).put("environmentName", environment)
            .put("environmentUuid", environmentUuid).put("apiVersionPinned", version)
            .put("autogenerateDomain", false).put("forceHttps", Boolean.TRUE.equals(forceHttps))
            .put("defaultPublicDomainSuffix", suffix);
        if (entity.getId() != null) {
            try {
                var previous = mapper.readTree(entity.getProviderConfigJson());
                if (entity.getProviderType() != DeploymentProviderType.COOLIFY || !CREDENTIAL.equals(entity.getCredentialRefId())
                    || !previous.path("serverUuid").asText().equals(server)
                    || !previous.path("destinationUuid").asText().equals(destination)
                    || !previous.path("projectUuid").asText().equals(project)
                    || !previous.path("environmentUuid").asText().equals(environmentUuid)
                    || !previous.path("baseUrl").asText().equals(url)) throw conflict();
                if (forceHttps != null && previous.path("forceHttps").asBoolean() != forceHttps) {
                    ((ObjectNode) previous).put("forceHttps", forceHttps);
                    entity.setProviderConfigJson(previous.toString());
                    entity.setUpdatedAt(now);
                }
                return entity;
            } catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw conflict(); }
        }
        entity.setId(id);
        entity.setName("This server - " + environment);
        entity.setProviderType(DeploymentProviderType.COOLIFY);
        entity.setEnvironmentName(environment);
        entity.setRegion("on-premises");
        entity.setActive(true);
        entity.setDefaultForRuntime("staging".equals(environment));
        entity.setDefaultForRestartableServices(false);
        entity.setPlatformServicesAllowed(false);
        entity.setSourceStrategy("IMAGE_SOURCE");
        entity.setCredentialRefId(CREDENTIAL);
        entity.setProviderConfigJson(config.toString());
        entity.setNetworkPolicyJson("{}");
        entity.setResourceDefaultsJson(mapper.createObjectNode().put("runtimeLimitsMemory", "768m")
            .put("connectorLimitsMemory", "512m").put("customerProjectGroupingEnabled", true)
            .put("runtimeDatabaseMode", "COOLIFY_POSTGRES").toString());
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return entity;
    }

    private String text(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit || value.contains("\n") || value.contains("\r"))
            throw invalid("Local Coolify registration contains a missing or invalid field.");
        return value.trim();
    }
    private ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT, "Existing installation placement cannot be replaced by registration."); }
}
