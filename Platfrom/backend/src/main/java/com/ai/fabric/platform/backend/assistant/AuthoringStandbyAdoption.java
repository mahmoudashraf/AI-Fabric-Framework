package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileResolver;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.assistant.AuthoringRecovery.*;
import static com.ai.fabric.platform.backend.deployment.model.PreservedExternalBindingKinds.MANAGED_ASSISTANT;

/** Finalize management only after the normal private listener proves the new store identity.
 * The registered resource is external: no provider deletes, key rotation or ledger writes. */
@Service
@ConditionalOnProperty(name="platform.recovery.authoring-enabled", havingValue="true")
class AuthoringStandbyAdoption {
    private final String expectedHandle;
    private final JdbcTemplate jdbc;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentRepository brains;
    private final DeploymentReleaseRepository releases;
    private final CoolifyTargetProfileResolver connections;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;

    AuthoringStandbyAdoption(@Value("${platform.recovery.authoring-retire-handle:}") String expectedHandle,
            JdbcTemplate jdbc, DeploymentProviderResourceHandleRepository handles, DeploymentTargetProfileRepository targets,
            DeploymentRepository brains, DeploymentReleaseRepository releases, CoolifyTargetProfileResolver connections,
            PlatformAuditService audit, ObjectMapper mapper) {
        this.expectedHandle = expectedHandle;
        this.jdbc = jdbc;
        this.handles = handles;
        this.targets = targets;
        this.brains = brains;
        this.releases = releases;
        this.connections = connections;
        this.audit = audit;
        this.mapper = mapper;
    }

    static void checkPrior(String expected, DeploymentTargetProfileEntity target, DeploymentReleaseEntity release,
            List<DeploymentProviderResourceHandleEntity> previous, String app, String url) {
        require(expected != null && expected.matches("asst-[a-f0-9-]{36}") && previous.size() == 1
            && TARGET.equals(target.getId()) && target.isActive() && "production".equals(target.getEnvironmentName())
            && !target.isDefaultForRuntime() && !target.isDefaultForRestartableServices()
            && !target.isPlatformServicesAllowed() && target.getProviderType() == DeploymentProviderType.COOLIFY
            && expected.equals(release.getProviderResourceHandleId()) && TARGET.equals(release.getTargetProfileId())
            && BRAIN.equals(release.getDeploymentId()) && "APPLIED_VERIFIED".equals(release.getStatus())
            && "PASSED".equals(release.getVerificationStatus()));
        var old = previous.getFirst();
        require(expected.equals(old.getId()) && MANAGED_ASSISTANT.equals(old.getResourceKind())
            && TARGET.equals(old.getTargetProfileId()) && BRAIN.equals(old.getDeploymentId())
            && old.getProviderType() == DeploymentProviderType.COOLIFY && "ACTIVE".equals(old.getStatus())
            && url.equals(old.getFqdn()) && release.getId().equals(old.getReleaseId())
            && old.getProviderResourceUuid() != null && !app.equals(old.getProviderResourceUuid()));
    }

    @Transactional
    public Map<String,String> commit(Pin pin, String workerId, String url, JsonNode budget,
                                    ManagedAssistantRuntime runtime, ProductionRecoveryReview reviews) {
        require(!expectedHandle.isBlank());
        var brain = brains.findByIdForUpdate(BRAIN).orElseThrow();
        var release = releases.findByIdForUpdate(pin.release()).orElseThrow();
        jdbc.queryForList("select id from deployment_target_profiles where id in (?,?) order by id for update nowait",
            TARGET,workerId);
        jdbc.queryForList("select id from deployment_provider_resource_handles where target_profile_id=? for update nowait",
            TARGET);
        var target = targets.findById(TARGET).orElseThrow();
        var worker = targets.findById(workerId).orElseThrow();
        var reviewed = reviews.inspect(BRAIN,pin.release());
        require(workerId.equals(reviewed.worker()) && "authoring".equals(reviewed.route()) && !reviewed.armed());
        var previous = handles.findByTargetProfileIdOrderByUpdatedAtDesc(TARGET);
        checkPrior(expectedHandle, target, release, previous, pin.app(), url);
        var old = previous.getFirst();
        var version = release.getDeploymentVersionId();
        require(worker.isActive() && !worker.isPlatformServicesAllowed() && !TARGET.equals(workerId)
            && "production".equals(worker.getEnvironmentName()) && version.equals(brain.getActiveVersionId())
            && handles.findByProviderResourceUuidOrderByIdAsc(pin.app()).isEmpty());
        var details = object(release.getProvisioningDetailsJson());
        var prior = object(old.getMetadataJson());
        require(expectedHandle.equals(details.path("providerResourceHandleId").asText())
            && old.getProviderResourceUuid().equals(details.path("applicationId").asText())
            && !prior.path("infrastructureOwned").asBoolean(true) && details.path("softwareOnly").asBoolean()
            && !pin.store().equals(prior.at("/budget/storeUuid").asText())
            && !prior.at("/budget/storeUuid").asText().isBlank());
        var config = connections.requireConnection(worker).config();
        var defaults = ManagedAssistantRuntime.adoptionDefaults(object(worker.getResourceDefaultsJson()),
            "jdbc:postgresql://loomai-authoring-recovery-db:5432/authoring?currentSchema=loomai_authoring_v1","8097");
        // Maintenance must be idle, including asynchronous work. Refuse a concurrent writer instead of waiting.
        jdbc.execute("lock table platform_authoring_sessions, platform_authoring_goals in share row exclusive mode nowait");
        require(Boolean.TRUE.equals(jdbc.queryForObject("""
            select current_database()='platform' and current_user='platform_service'
              and not exists (select from platform_authoring_sessions where active_turn_id is not null)
              and not exists (select from platform_authoring_goals where state not in ('COMPLETE','FAILED','CANCELLED'))
              and not exists (select from platform_deployment_releases where target_profile_id=? and deployment_id<>?)
              and (select id from platform_deployment_releases where deployment_id=? order by created_at desc limit 1)=?
            """, Boolean.class,TARGET,BRAIN,BRAIN,pin.release())));
        Instant now = Instant.now();
        var replacement = new DeploymentProviderResourceHandleEntity();
        replacement.setId("asst-" + UUID.randomUUID());
        replacement.setDeploymentId(BRAIN);
        replacement.setTargetProfileId(TARGET);
        replacement.setProviderType(DeploymentProviderType.COOLIFY);
        replacement.setResourceKind(MANAGED_ASSISTANT);
        replacement.setProviderResourceUuid(pin.app());
        replacement.setProviderServerUuid(config.serverUuid());
        replacement.setProviderProjectUuid(config.projectUuid());
        replacement.setProviderEnvironmentUuid(config.environmentUuid());
        replacement.setFqdn(url);
        replacement.setReleaseId(pin.release());
        replacement.setStatus("ACTIVE");
        replacement.setCreatedAt(now);
        replacement.setUpdatedAt(now);
        var metadata = mapper.createObjectNode().put("applicationName", APP_NAME).put("runtimeBaseUrl",url)
            .put("adoptedBy", PlatformSecurityContext.actorIdOrSystem()).put("adoptedAt",now.toString())
            .put("infrastructureOwned",false).put("replacesHandle",expectedHandle)
            .put("mountedPublication",pin.workflow()).put("replacementModel",MODEL);
        metadata.set("budget",budget);
        replacement.setMetadataJson(metadata.toString());
        old.setStatus("SUPERSEDED");
        handles.saveAndFlush(old);
        handles.saveAndFlush(replacement);
        target.setCredentialRefId(worker.getCredentialRefId());
        target.setProviderConfigJson(worker.getProviderConfigJson());
        target.setRegion(worker.getRegion());
        target.setNetworkPolicyJson(worker.getNetworkPolicyJson());
        target.setResourceDefaultsJson(defaults.toString());
        target.setSourceStrategy("IMAGE_SOURCE");
        target.setUpdatedAt(now);
        targets.saveAndFlush(target);
        details.put("applicationId",pin.app()).put("budgetStoreUuid",pin.store())
            .put("providerResourceHandleId",replacement.getId());
        release.setProviderResourceHandleId(replacement.getId());
        release.setProvisioningDetailsJson(details.toString());
        release.setUpdatedAt(now);
        releases.saveAndFlush(release);
        runtime.requireInstalled(brain,release);
        audit.record("AUTHORING_REPLACEMENT_BOUND","DEPLOYMENT_RELEASE",pin.release(),
            Map.of("priorHandle",expectedHandle,"newHandle",replacement.getId(),"worker",workerId,
                "workflow",pin.workflow(),"replacementModel",MODEL));
        return Map.of("state","AUTHORING_REPLACEMENT_BOUND","release",pin.release());
    }

    private ObjectNode object(String value) {
        try { return (ObjectNode) mapper.readTree(value); }
        catch (Exception e) { throw new IllegalStateException("Invalid authoring management record."); }
    }
}
