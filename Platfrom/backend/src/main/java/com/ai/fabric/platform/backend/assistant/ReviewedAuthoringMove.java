package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityRepository;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.PreservedExternalBindingKinds;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

/** One-time operator adoption on the filtered, isolated staging writer. Never a general credential repair. */
@Service
@ConditionalOnProperty(name = "LOOMAI_REVIEWED_STAGING_AUTHORING", havingValue = "true")
public class ReviewedAuthoringMove {
    static final String BRAIN = "loomai-configuration-assistant";
    static final String TARGET = "configuration-authoring-staging";
    static final String APP = "qy5ewblujrqrvnzagyl8618c";
    static final String VERSION = "ver-7a6c5562";
    static final String WORKFLOW = "5a622b375c28bea1a6b94b076b32e327e0db63ddccdb659fdba012e157d9e1ca";
    static final String IMAGE = "127.0.0.1:15001/loomai/runtime";
    static final String DIGEST = "58e074ce0adfd32dd591debd606df2b16f75125c8fe0ce6d91de4fa58bb876cc";
    static final String URL = "http://loomai-authoring-runtime:8097";
    static final String TOOL = "MANAGED_CONFIGURATION_ASSISTANT_API_KEY";
    static final String MOUNT = "file:/published/provider.properties,file:/published/workflow.properties";
    private static final String BASE = "https://staging-api.loomai.pro";
    private static final String OLD = "asst-d9cac5bb-d557-4cbe-9d5b-47717d185ad3";
    private final Environment env;
    private final JdbcTemplate jdbc;
    private final DeploymentRepository brains;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentProviderResourceHandleRepository handles;
    private final RuntimeAuthorityRepository authorities;
    private final DeploymentRuntimeAuthorityService authority;
    private final PlatformSecretService secrets;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;

    public ReviewedAuthoringMove(Environment env, JdbcTemplate jdbc, DeploymentRepository brains,
            DeploymentTargetProfileRepository targets, DeploymentProviderResourceHandleRepository handles,
            RuntimeAuthorityRepository authorities, DeploymentRuntimeAuthorityService authority,
            PlatformSecretService secrets, PlatformAuditService audit, ObjectMapper mapper) {
        this.env = env; this.jdbc = jdbc; this.brains = brains; this.targets = targets; this.handles = handles;
        this.authorities = authorities; this.authority = authority; this.secrets = secrets; this.audit = audit; this.mapper = mapper;
    }

    static void require(boolean ok, String check) {
        if (!ok) throw new ResponseStatusException(CONFLICT, "STAGING_AUTHORING_" + check);
    }

    static void checkApp(CoolifyApplicationSummary app, CoolifyConnection connection) {
        var c = connection.config();
        require("http://172.29.171.2:8080/api/v1".equals(connection.baseUrl())
            && "eyqto7ukan4jss0n6kva3nhg".equals(c.serverUuid()) && "0gupic1qrsbuvqonmqbvarwy".equals(c.destinationUuid())
            && "k0smpuyfyay6u7jop0puq0nd".equals(c.projectUuid()) && "u1tx5jkatios27oojki6neco".equals(c.environmentUuid())
            && "staging".equals(c.environmentName()), "WORKER");
        require(APP.equals(app.uuid()) && "loomai-staging-authoring".equals(app.name())
            && "running:healthy".equals(app.status()) && IMAGE.equals(app.imageRepository())
            && ("sha256-" + DIGEST).equals(app.imageTag()) && (app.fqdn() == null || app.fqdn().isBlank())
            && app.raw().path("ports_mappings").asText("").isBlank()
            && "8097".equals(app.raw().path("ports_exposes").asText()), "APPLICATION");
    }

    static void checkRelease(String platform, String url, String target, String version, long generation,
            String digest, String compiledHash, String marker, String mount) {
        require(BASE.equals(platform) && URL.equals(url) && TARGET.equals(target) && VERSION.equals(version)
            && generation == 2 && ("sha256:" + DIGEST).equals(digest) && ("sha256:" + WORKFLOW).equals(compiledHash)
            && WORKFLOW.equals(marker) && MOUNT.equals(mount), "RELEASE");
    }

    static void checkNative(JsonNode info, JsonNode budget, Instant now) {
        var workflow = info.path("workflowAssistance");
        require(info.path("success").asBoolean() && VERSION.equals(info.path("deploymentVersionId").asText())
            && "0.8.72".equals(info.path("aiFabricFrameworkVersion").asText()) && workflow.path("ready").asBoolean()
            && workflow.path("enabled").asBoolean() && workflow.path("autonomousEnabled").asBoolean()
            && ("sha256:" + WORKFLOW).equals(workflow.path("contentHash").asText()), "WORKFLOW");
        var caps = budget.path("effectiveLimits");
        require("loomai-internal".equals(budget.path("customerId").asText()) && BRAIN.equals(budget.path("deploymentId").asText())
            && TARGET.equals(budget.path("targetProfileId").asText()) && "staging".equals(budget.path("environment").asText())
            && "ACTIVE".equals(budget.path("state").asText()) && !budget.path("stopped").asBoolean(true)
            && "staging-authoring-1218-qualification".equals(budget.path("approvalId").asText())
            && "5d183f5f-51e4-4359-a82f-c6aa8d1e32ae".equals(budget.path("storeUuid").asText())
            && "18f37199297129f6131c06e2c52c43d7a00b1b2e7218197de7fc0bc9dfe03e80".equals(budget.path("runtimeFingerprint").asText())
            && "2026-12-19T06:20:00Z".equals(budget.path("effectiveExpiresAt").asText())
            && now.isBefore(Instant.parse(budget.path("effectiveExpiresAt").asText()))
            && caps.path("costNanoUsd").asLong() == 450000000 && caps.path("chatAttempts").asLong() == 6
            && caps.path("totalTokens").asLong() == 600000 && budget.path("chatAttempts").asLong() == 2
            && budget.path("providerAttempts").asLong() == 3
            && budget.at("/accountedUsage/costNanoUsd").asLong() == 6654750, "BUDGET");
    }

    private void checkHistory() {
        require(Boolean.TRUE.equals(jdbc.queryForObject("""
            select (current_database()='loomai_staging' or current_database() ~ '^assistant_check_[a-f0-9]{14}$')
              and current_user='staging_service'
              and not exists (select from deployment_target_profiles where active and id <> 'dtp-onehome-staging')
              and (select count(*) from platform_deployment_releases where target_profile_id='configuration-authoring-staging')=34
              and not exists (select from platform_deployment_releases where target_profile_id='configuration-authoring-staging'
                 and deployment_id<>'loomai-configuration-assistant')
              and exists (select from platform_deployment_releases r join platform_deployment_versions v
                on v.id=r.deployment_version_id and v.deployment_id=r.deployment_id
                where r.id='rel-4ccbe01f' and r.status='APPLIED_VERIFIED' and r.verification_status='PASSED'
                and r.deployment_id='loomai-configuration-assistant' and r.target_profile_id='configuration-authoring-staging'
                and r.provider_resource_handle_id='asst-d9cac5bb-d557-4cbe-9d5b-47717d185ad3'
                and v.id='ver-7a6c5562' and v.status='PUBLISHED' and v.ai_fabric_framework_version='0.8.72'
                and v.config_hash='799c69919c819cba11e5dcab42c291c4e622709890d537dbe26ccb665c320774'
                and encode(sha256(convert_to(v.behavior_config_json::json->'workflowAssistance'->>'compiled','UTF8')),'hex')=?)
              and not exists (select from platform_secrets s where s.deployment_id='loomai-configuration-assistant'
                 and (s.target_profile_id is not null or s.scope_type <> 'DEPLOYMENT_OVERRIDE'))
              and not exists (select from platform_runtime_target_authorities a, jsonb_each(a.secret_revisions_json::jsonb) k
                 where a.target_profile_id='configuration-authoring-staging' and
                 (a.deployment_id<>'loomai-configuration-assistant' or exists
                   (select from platform_secrets s where s.name=k.value->>'reference')))
            """, Boolean.class, WORKFLOW)), "HISTORY");
    }

    @Transactional
    public Map<String, Object> adopt(ManagedAssistantRuntime runtime, AuthoringProperties props,
            ManagedAssistantRuntime.Install request, DeploymentTargetProfileEntity source,
            CoolifyApiClient coolify, CoolifyConnection connection, CoolifyApplicationSummary app) {
        var actor = PlatformSecurityContext.currentPrincipal();
        if (actor == null || actor.role() != PlatformRole.PLATFORM_ADMIN) throw new ResponseStatusException(FORBIDDEN);
        require(BASE.equals(env.getProperty("PLATFORM_PUBLIC_BASE_URL")) && URL.equals(props.getRuntimeUrl())
            && BRAIN.equals(props.getDeploymentId()) && "loomai-internal".equals(props.getCustomerId())
            && "loomai-platform".equals(props.getTenantId()) && TOOL.equals(props.getApiKeySecretRef())
            && "dtp-onehome-staging".equals(source.getId()) && "dpc-onehome-staging".equals(source.getCredentialRefId())
            && "staging".equals(source.getEnvironmentName()) && source.isActive() && APP.equals(request.applicationId()), "SCOPE");
        checkApp(app, connection);
        var brain = brains.findByIdForUpdate(BRAIN).orElseThrow();
        require("loomai-internal".equals(brain.getCustomerId()) && "loomai-platform".equals(brain.getTenantId())
            && "staging".equals(brain.getEnvironmentName()) && brain.getArchivedAt() == null
            && VERSION.equals(brain.getActiveVersionId()) && "drf-50aa3204".equals(brain.getActiveDraftId()), "OWNER");
        checkHistory();
        var target = targets.findById(TARGET).orElseThrow();
        require(!target.isActive() && !target.isDefaultForRuntime() && !target.isDefaultForRestartableServices()
            && !target.isPlatformServicesAllowed() && "staging".equals(target.getEnvironmentName())
            && target.getProviderType()==DeploymentProviderType.COOLIFY && "dpc-coolify-staging".equals(target.getCredentialRefId()), "PREVIOUS");
        var prior = handles.findByTargetProfileIdOrderByUpdatedAtDesc(TARGET);
        require(prior.size()==1 && OLD.equals(prior.getFirst().getId()) && BRAIN.equals(prior.getFirst().getDeploymentId())
            && "rel-4ccbe01f".equals(prior.getFirst().getReleaseId()) && "ACTIVE".equals(prior.getFirst().getStatus())
            && PreservedExternalBindingKinds.MANAGED_ASSISTANT.equals(prior.getFirst().getResourceKind())
            && handles.findByProviderResourceUuidOrderByIdAsc(APP).isEmpty(), "HANDLE");
        var auth = authorities.findByDeploymentIdAndTargetProfileId(BRAIN, TARGET).orElseThrow();
        require(auth.getGeneration()==1 && "ACTIVE".equals(auth.getState()) && brain.getCustomerId().equals(auth.getCustomerId())
            && brain.getTenantId().equals(auth.getTenantId()) && json(auth.getSecretRevisionsJson()).size()==9
            && json(auth.getSecretIntegrityJson()).size()==9 && !secrets.isSecretPresent(TOOL), "PREVIOUS_KEYS");
        String api = bootstrap("API"), signing = bootstrap("SIGNING"), tool = bootstrap("TOOL");
        require(Set.of(api, signing, tool).size()==3, "BOOTSTRAP");
        for (var field : Map.of("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", BRAIN,
                "AI_FABRIC_RUNTIME_CUSTOMER_ID", "loomai-internal", "AI_FABRIC_RUNTIME_TENANT_ID", "loomai-platform",
                "LOOMAI_RUNTIME_TARGET_PROFILE_ID", TARGET, "PLATFORM_DEPLOYMENT_VERSION_ID", VERSION,
                "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY", api, "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY", signing,
                "LOOMAI_CONFIGURATION_ASSISTANT_TOOL_KEY", tool, "SPRING_CONFIG_ADDITIONAL_LOCATION", MOUNT,
                "LOOMAI_CONFIGURATION_ASSISTANT_PLATFORM_BASE_URL", BASE).entrySet()) {
            require(field.getValue().equals(coolify.requireRuntimeEnvironmentValue(connection, APP, field.getKey())), "ENVIRONMENT");
        }
        var headers = runtime.bootstrapHeaders(api, signing);
        var budget = runtime.read("/api/admin/provider-budget", headers);
        checkNative(runtime.read("/api/admin/overview", headers), budget, Instant.now());
        require(budget.path("storeUuid").asText().equals(request.expectedStoreUuid())
            && budget.path("runtimeFingerprint").asText().equals(request.expectedRuntimeFingerprint())
            && !budget.path("storeUuid").equals(json(prior.getFirst().getMetadataJson()).at("/budget/storeUuid")), "LEDGER");
        var defaults = ManagedAssistantRuntime.adoptionDefaults(json(source.getResourceDefaultsJson()),
            coolify.requireRuntimeEnvironmentValue(connection, APP, "SPRING_DATASOURCE_URL"), "8097");
        target.setCredentialRefId(source.getCredentialRefId()); target.setRegion(source.getRegion());
        target.setProviderConfigJson(source.getProviderConfigJson()); target.setNetworkPolicyJson(source.getNetworkPolicyJson());
        target.setResourceDefaultsJson(defaults.toString()); target.setSourceStrategy("IMAGE_SOURCE");
        target.setUpdatedAt(Instant.now()); target.setActive(true); targets.saveAndFlush(target);
        // The filtered copy contains no corresponding secret bytes. Advance the
        // generation before asking the normal authority service for fresh slots.
        auth.setGeneration(2); auth.setSecretRevisionsJson("{}"); auth.setSecretIntegrityJson("{}");
        auth.setUpdatedAt(Instant.now()); authorities.saveAndFlush(auth);
        var fresh = authority.freezeCandidate(BRAIN, TARGET, VERSION, List.of());
        require(fresh.binding().generation()==2 && fresh.binding().secrets().size()==9
            && !fresh.binding().anonymousBootstrapEnabled(), "KEYS");
        secrets.upsertManagedSecret(TOOL, tool, Map.of("deploymentId", BRAIN, "purpose", "STAGING_AUTHORING_TOOL"));
        var h = new DeploymentProviderResourceHandleEntity();
        h.setId("asst-" + UUID.randomUUID()); h.setDeploymentId(BRAIN); h.setTargetProfileId(TARGET);
        h.setProviderType(DeploymentProviderType.COOLIFY); h.setResourceKind(PreservedExternalBindingKinds.MANAGED_ASSISTANT);
        h.setProviderResourceUuid(APP); h.setFqdn(URL); h.setStatus("BOUND");
        h.setProviderServerUuid(connection.config().serverUuid()); h.setProviderProjectUuid(connection.config().projectUuid());
        h.setProviderEnvironmentUuid(connection.config().environmentUuid()); h.setCreatedAt(Instant.now()); h.setUpdatedAt(h.getCreatedAt());
        var meta = mapper.createObjectNode().put("applicationName",app.name()).put("runtimeBaseUrl", URL)
            .put("adoptedBy",actor.actorId()).put("adoptedAt",h.getCreatedAt().toString()).put("infrastructureOwned",false)
            .put("replacesHandle",OLD).put("stagingMountedWorkflow",WORKFLOW);
        meta.set("budget",budget); h.setMetadataJson(meta.toString()); handles.saveAndFlush(h);
        audit.record("AUTHORING_STAGING_REPLACEMENT_BOUND","DEPLOYMENT",BRAIN,
            Map.of("priorHandle",OLD,"replacementHandle",h.getId(),"targetProfileId",TARGET,"generation",2));
        return Map.of("deploymentId",BRAIN,"resourceHandleId",h.getId(),"targetProfileId",TARGET,"reused",false);
    }

    private String bootstrap(String purpose) {
        var value = env.getProperty("LOOMAI_STAGING_BOOTSTRAP_" + purpose);
        require(value != null && value.matches("[0-9a-f]{64}"), "MATERIAL");
        return value;
    }
    private JsonNode json(String encoded) {
        try { return mapper.readTree(encoded); }
        catch (Exception invalid) { throw new ResponseStatusException(CONFLICT,"STAGING_AUTHORING_RECORD"); }
    }
}
