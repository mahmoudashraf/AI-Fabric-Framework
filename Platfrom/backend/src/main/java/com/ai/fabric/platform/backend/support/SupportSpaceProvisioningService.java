package com.ai.fabric.platform.backend.support;

import com.ai.fabric.platform.backend.aiworkspace.model.AIWorkspaceConnectionMode;
import com.ai.fabric.platform.backend.aiworkspace.model.AIWorkspaceInstallationStatus;
import com.ai.fabric.platform.backend.deployment.service.BrainRebuildService;
import com.ai.fabric.platform.backend.desk.DeskBindingRepository;
import com.ai.fabric.platform.backend.aiworkspace.repository.AIWorkspaceInstallationRepository;
import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceAssignmentService;
import com.ai.fabric.platform.backend.aiworkspace.entity.AIWorkspaceInstallationEntity;
import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceSupportReadinessAdapter;
import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceConnectionProfileRegistry;
import com.ai.fabric.platform.backend.desk.DeskServiceClient;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.externalintegration.ReviewedStagingTransfer;
import com.ai.fabric.platform.backend.tenant.repository.PlatformConsumerRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;

/** Explicit server-side provisioning of Console's private-host support identity. */
@Service
public class SupportSpaceProvisioningService implements AIWorkspaceSupportReadinessAdapter {
    private final SupportSettings settings;
    private final SupportRequesterAssertionService assertions;
    private final SupportTicketClient tickets;
    private final DeskServiceClient desk;
    private final AIWorkspaceInstallationRepository installations;
    private final PlatformConsumerRepository consumers;
    private final AIWorkspaceAssignmentService assignments;
    private final Environment environment;
    private final ObjectMapper mapper;
    private ReviewedStagingTransfer transfer;
    private DeploymentTargetProfileRepository targets;
    private BrainRebuildService rebuilds;
    private DeskBindingRepository deskBindings;

    @org.springframework.beans.factory.annotation.Autowired
    void recovery(@org.springframework.context.annotation.Lazy BrainRebuildService rebuilds,
                  DeskBindingRepository deskBindings, DeploymentTargetProfileRepository targets) {
        this.rebuilds = rebuilds;
        this.deskBindings = deskBindings;
        this.targets = targets;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void reviewedTransfer(ReviewedStagingTransfer transfer, DeploymentTargetProfileRepository targets) {
        this.transfer = transfer;
        this.targets = targets;
    }
    public SupportSpaceProvisioningService(SupportSettings settings, SupportRequesterAssertionService assertions,
        SupportTicketClient tickets, DeskServiceClient desk, AIWorkspaceInstallationRepository installations,
        PlatformConsumerRepository consumers, AIWorkspaceAssignmentService assignments, Environment environment,
        ObjectMapper mapper) {
        this.settings = settings; this.assertions = assertions; this.tickets = tickets; this.desk = desk;
        this.installations = installations; this.consumers = consumers; this.assignments = assignments;
        this.environment = environment; this.mapper = mapper;
    }
    public JsonNode prepare() {
        var b = settings.binding();
        var installation = installations.findByInstallationId(environment.getProperty("platform.support.installation-id", ""))
            .filter(i -> b.customerId().equals(i.getCustomerId()) && i.getConnectionMode() == AIWorkspaceConnectionMode.BACKEND_MEDIATED_PRIVATE_RUNTIME)
            .orElseThrow(SupportPolicy::unavailable);
        var consumer = consumers.findById(installation.getConsumerEntityId()).orElseThrow(SupportPolicy::unavailable);
        // An active app cannot move until its next Desk space exists. Only prepare
        // the reviewed destination; this does not change the consumer assignment.
        String replacement = null;
        boolean recovery = false;
        if (!b.targetProfileId().equals(consumer.getBoundTargetProfileId()) && consumer.getBoundTargetProfileId()!=null
                && targets!=null && targets.findById(consumer.getBoundTargetProfileId())
                    .filter(t -> !t.isActive() && "production".equals(t.getEnvironmentName())).isPresent()) {
            if (rebuilds==null || !supports(installation) || installation.getStatus()!=AIWorkspaceInstallationStatus.ACTIVE
                || !b.deploymentId().equals(consumer.getBoundDeploymentId()) || !b.customerId().equals(consumer.getCustomerId())
                || consumer.getBoundReleaseId()==null) throw SupportPolicy.unavailable();
            replacement = rebuilds.verifiedSupportReplacement(b.deploymentId(),b.customerId(),b.tenantId(),
                consumer.getBoundReleaseId(),consumer.getBoundTargetProfileId(),b.targetProfileId());
            if (replacement==null) throw SupportPolicy.unavailable();
            recovery = true;
        } else if (transfer != null && !b.targetProfileId().equals(consumer.getBoundTargetProfileId())) {
            if (!supports(installation) || !b.deploymentId().equals(consumer.getBoundDeploymentId())
                || !b.customerId().equals(consumer.getCustomerId()) || consumer.getBoundTargetProfileId() == null
                || targets.findById(consumer.getBoundTargetProfileId())
                    .filter(t -> !t.isActive() && "staging".equals(t.getEnvironmentName())).isEmpty()) {
                throw SupportPolicy.unavailable();
            }
            replacement = transfer.replacement(b.deploymentId(), b.customerId(), consumer.getConsumerId(),
                consumer.getBoundTargetProfileId(), b.targetProfileId());
            if (replacement == null) throw SupportPolicy.unavailable();
        }
        var assignment = replacement == null ? assignments.resolveCurrent(consumer)
            : assignments.resolveTarget(consumer, b.deploymentId(), replacement);
        if (replacement != null && !replacement.equals(assignment.release().getId())) throw SupportPolicy.unavailable();
        if (recovery) {
            var expected = assignment.release();
            deskBindings.findByDeploymentIdAndTargetProfileId(b.deploymentId(),b.targetProfileId())
                .filter(row -> settings.deskBindingId().equals(row.getId()) && "ENABLED".equals(row.getStatus())
                    && b.customerId().equals(row.getCustomerId()) && b.tenantId().equals(row.getTenantId())
                    && expected.getId().equals(row.getReleaseId()) && expected.getDeploymentVersionId().equals(row.getVersionId()))
                .orElseThrow(SupportPolicy::unavailable);
            if (!assignment.runtimeBaseUrl().startsWith("https://")
                    || !assignment.runtimeBaseUrl().equals(assignment.deployment().getRuntimeBaseUrl()))
                throw SupportPolicy.unavailable();
        } else if (replacement != null && !ReviewedStagingTransfer.SUPPORT_TLS.equals(assignment.runtimeBaseUrl()))
            throw SupportPolicy.unavailable();
        if (!b.deploymentId().equals(assignment.deployment().getId()) || !b.targetProfileId().equals(assignment.release().getTargetProfileId()))
            throw SupportPolicy.unavailable();
        String deskOrigin = assignment.runtimeBaseUrl();
        if (transfer != null) {
            var target = targets.findById(b.targetProfileId()).orElseThrow(SupportPolicy::unavailable);
            deskOrigin = transfer.ticketOrigin(assignment.deployment(), target, assignment.version().getId(),
                assignment.deployment().getRuntimeBaseUrl());
        }
        if (recovery && !assignment.runtimeBaseUrl().equals(deskOrigin)) throw SupportPolicy.unavailable();
        assertions.prepare();
        var path = "/api/desk/admin/v1/bindings/" + settings.deskBindingId() + "/support-space";
        var connection = tickets.connection();
        var previous = desk.getOptional(connection, path).orElse(null);
        var body = mapper.createObjectNode().put("spaceId", settings.deskBindingId()).put("name", "LoomAI support")
            .put("enabled", true).put("humanHandoverEnabled", true).put("providerId", "desk")
            .put("providerBindingId", settings.deskBindingId()).put("runtimeBaseUrl", deskOrigin)
            .put("runtimeTrustedKeyHeader", com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER)
            .put("connectorKey", assertions.connectorKey()).put("closedRetentionDays", 30);
        body.putObject("conversation").put("mode", "executor");
        if (previous != null) body.put("expectedVersion", previous.path("version").asText());
        body.set("identity", mapper.valueToTree(Map.of("mode", "TRUSTED_PRIVATE_HOST", "issuer", assertions.issuer(),
            "jwksUri", assertions.jwksUri(), "audience", assertions.audience(settings.deskBindingId()),
            "requesterNamespace", "loomai-console:" + settings.deskBindingId(), "privateServerKey", assertions.serverKey())));
        try {
            // These are the installation's approved navigation origins. Private-host bearer
            // routes still reject browser Origin headers independently in Desk.
            body.set("allowedOrigins", mapper.readTree(installation.getAllowedOriginsJson() == null
                ? "[]" : installation.getAllowedOriginsJson()));
            var topics = new java.util.ArrayList<String>();
            for (var topic : mapper.readTree(installation.getConfigurationJson()).path("support").path("topics"))
                topics.add(topic.path("code").asText());
            body.set("topics", mapper.valueToTree(topics));
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw SupportPolicy.unavailable(); }
        return desk.put(connection, path, body);
    }

    @Override public boolean supports(AIWorkspaceInstallationEntity installation) {
        return "support".equals(installation.getExperiencePackCode())
            && installation.getConnectionMode() == AIWorkspaceConnectionMode.BACKEND_MEDIATED_PRIVATE_RUNTIME
            && AIWorkspaceConnectionProfileRegistry.SUPPORT_CASE_HOST.equals(installation.getConnectionProfileCode());
    }

    @Override public void validate(AIWorkspaceInstallationEntity installation, AIWorkspaceAssignmentService.Assignment assignment) {
        var b = settings.binding();
        if (!environment.getProperty("platform.support.installation-id", "").equals(installation.getInstallationId())
            || !b.customerId().equals(installation.getCustomerId())
            || !b.deploymentId().equals(assignment.deployment().getId())
            || !b.targetProfileId().equals(assignment.release().getTargetProfileId())) throw SupportPolicy.unavailable();
        var space = desk.get(tickets.connection(), "/api/desk/admin/v1/bindings/" + settings.deskBindingId() + "/support-space");
        if (!settings.deskBindingId().equals(space.path("spaceId").asText())
            || !settings.deskBindingId().equals(space.path("bindingId").asText())
            || !settings.deskBindingId().equals(space.path("providerBindingId").asText())
            || !"desk".equals(space.path("providerId").asText())
            || !"TRUSTED_PRIVATE_HOST".equals(space.path("identity").path("mode").asText())
            || !assertions.issuer().equals(space.path("identity").path("issuer").asText())
            || !assertions.audience(settings.deskBindingId()).equals(space.path("identity").path("audience").asText()))
            throw SupportPolicy.unavailable();
        try {
            var config = mapper.readTree(installation.getConfigurationJson());
            if (config.path("capabilities").path("tickets").asBoolean(false) && !space.path("enabled").asBoolean(false))
                throw SupportPolicy.unavailable();
            if (config.path("capabilities").path("handover").asBoolean(false)
                && (!space.path("humanHandoverEnabled").asBoolean(false)
                    || !mapper.readTree(assignment.version().getBehaviorConfigJson()).path("conversationHandover").path("enabled").asBoolean(false)))
                throw SupportPolicy.unavailable();
        } catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw SupportPolicy.unavailable(); }
    }
}
