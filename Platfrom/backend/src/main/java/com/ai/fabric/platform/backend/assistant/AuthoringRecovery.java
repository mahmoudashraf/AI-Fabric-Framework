package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

import static org.springframework.http.HttpStatus.*;

/** Preparing the private standby never changes the active target, routing or account limits. */
@RestController
@RequestMapping("/api/configuration-assistant/managed-brain/recovery")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@ConditionalOnProperty(name="platform.recovery.authoring-enabled", havingValue="true")
public class AuthoringRecovery {
    static final String BRAIN = "loomai-configuration-assistant";
    static final String TARGET = "configuration-authoring-production";
    static final String MODEL = "gpt-5.4-mini";
    static final String APP_NAME = "loomai-authoring-recovery";
    record Pin(String source, String release, String app, String workflow, String store, String allocation,
               String model, long maxCost, String bootstrapKey, String bootstrapSigning) {
        @Override public String toString() { return "Authoring recovery [protected]"; }
    }
    private final Pin pin;
    private final PreviewImage previewImage;

    // A preview may run a reviewed patch; a production adoption may not inherit the old image receipt.
    record PreviewImage(String release, String app, String worker, String originalDigest, String artifact,
                        String digest, String revision, String run) {
        void check(Pin approved, String destination, boolean verifyOnly,
                   DeploymentSourceArtifactEntity original, DeploymentSourceArtifactEntity candidate) {
            require(verifyOnly && approved.release().equals(release) && approved.app().equals(app)
                && destination.equals(worker) && original.getImageDigest().equals(originalDigest)
                && !originalDigest.equals(digest) && !original.getId().equals(artifact)
                && candidate.getId().equals(artifact) && candidate.getPromotionChannel()==null
                && candidate.getPromotedAt()==null && "RUNTIME".equals(candidate.getArtifactRole())
                && "DOCKER_IMAGE".equals(candidate.getArtifactType()) && "ai-fabric-runtime".equals(candidate.getServiceName())
                && original.getServiceName().equals(candidate.getServiceName())
                && original.getImageRepository().equals(candidate.getImageRepository())
                && digest!=null && digest.matches("sha256:[a-f0-9]{64}") && digest.equals(candidate.getImageDigest())
                && revision!=null && revision.matches("[a-f0-9]{40}") && revision.equals(candidate.getGitCommitSha())
                && revision.equals(candidate.getImageTag()) && run!=null && run.matches("[1-9][0-9]+")
                && run.equals(candidate.getBuildRunId()) && original.getCapabilityManifestHash()!=null
                && original.getCapabilityManifestHash().matches("[a-f0-9]{64}")
                && original.getCapabilityManifestHash().equals(candidate.getCapabilityManifestHash())
                && original.getCapabilityManifestJson().equals(candidate.getCapabilityManifestJson()));
        }
    }
    private final ProductionRecoveryReview reviews;
    private final DeploymentRepository brains;
    private final DeploymentVersionRepository versions;
    private final DeploymentReleaseRepository releases;
    private final DeploymentTargetProfileRepository targets;
    private final DeploymentSourceArtifactService artifacts;
    private final CoolifyTargetProfileResolver connections;
    private final CoolifyApiClient coolify;
    private final ManagedAssistantRuntime runtime;
    private final DeploymentRuntimeAuthorityService authority;
    private final PlatformSecretService secrets;
    private final PlatformAuditService audit;
    private final ObjectMapper mapper;
    private final AuthoringProperties props;
    private final String base;
    private final AuthoringPreviewRoute preview;
    private final AuthoringSessionRepository sessions;
    private final AuthoringStandbyAdoption adoption;

    public AuthoringRecovery(@Value("${platform.recovery.authoring-review}") String encoded,
            @Value("${platform.recovery.authoring-preview-image:}") String previewConfig,
            @Value("${platform.delivery.public-base-url:}") String base, ObjectMapper mapper,
            ProductionRecoveryReview reviews, DeploymentRepository brains, DeploymentVersionRepository versions,
            DeploymentReleaseRepository releases, DeploymentTargetProfileRepository targets,
            DeploymentSourceArtifactService artifacts, CoolifyTargetProfileResolver connections,
            CoolifyApiClient coolify, ManagedAssistantRuntime runtime, DeploymentRuntimeAuthorityService authority,
            PlatformSecretService secrets, PlatformAuditService audit, AuthoringProperties props,
            AuthoringPreviewRoute preview, AuthoringSessionRepository sessions, AuthoringStandbyAdoption adoption) {
        try {
            pin = mapper.readValue(Base64.getDecoder().decode(encoded), Pin.class);
            previewImage = previewConfig.isBlank() ? null :
                Objects.requireNonNull(mapper.readValue(Base64.getDecoder().decode(previewConfig), PreviewImage.class));
            require(TARGET.equals(pin.source()) && MODEL.equals(pin.model()) && pin.maxCost()>0
                && pin.app().matches("[a-z0-9]{24}") && pin.release().matches("rel-[a-z0-9-]+")
                && pin.workflow().matches("sha256:[0-9a-f]{64}") && pin.allocation().matches("[0-9a-f]{64}")
                && UUID.fromString(pin.store()).toString().equals(pin.store())
                && pin.bootstrapKey().matches("[0-9a-f]{64}") && pin.bootstrapSigning().matches("[0-9a-f]{64}"));
        } catch (Exception badReview) {
            throw new IllegalArgumentException("Invalid private authoring recovery approval.");
        }
        this.base=base; this.mapper=mapper; this.reviews=reviews; this.brains=brains; this.versions=versions;
        this.releases=releases; this.targets=targets; this.artifacts=artifacts; this.connections=connections;
        this.coolify=coolify; this.runtime=runtime; this.authority=authority; this.secrets=secrets;
        this.audit=audit; this.props=props;
        this.preview=preview; this.sessions=sessions;
        this.adoption=adoption;
    }

    static void require(boolean ok) {
        if (!ok) throw new ResponseStatusException(CONFLICT,"AUTHORING_REPLACEMENT_MISMATCH");
    }

    static void requireApp(String uuid, CoolifyApplicationSummary app, CoolifyTargetProfileConfig worker,
                           String repository, String digest) {
        var raw=app.raw();
        require(uuid.equals(app.uuid()) && APP_NAME.equals(app.name()) && "running:healthy".equals(app.status())
            && repository.equals(app.imageRepository()) && digest.replace(':','-').equals(app.imageTag())
            && (app.fqdn()==null || app.fqdn().isBlank()) && "dockerimage".equals(raw.path("build_pack").asText())
            && raw.path("ports_mappings").asText("").isBlank() && "8097".equals(raw.path("ports_exposes").asText())
            && raw.path("additional_servers_count").asInt(-1)==0 && raw.path("additional_networks_count").asInt(-1)==0
            && worker.destinationUuid().equals(raw.at("/destination/uuid").asText())
            && worker.serverUuid().equals(raw.at("/destination/server/uuid").asText()));
    }

    static void requireReadback(Pin pin, String version, String framework, JsonNode info, JsonNode budget) {
        var workflow=info.path("workflowAssistance");
        require(info.path("success").asBoolean() && version.equals(info.path("deploymentVersionId").asText())
            && framework.equals(info.path("aiFabricFrameworkVersion").asText())
            && workflow.path("ready").asBoolean() && workflow.path("enabled").asBoolean()
            && workflow.path("autonomousEnabled").asBoolean() && pin.workflow().equals(workflow.path("contentHash").asText())
            && pin.store().equals(budget.path("storeUuid").asText())
            && pin.allocation().equals(budget.path("runtimeFingerprint").asText())
            && BRAIN.equals(budget.path("deploymentId").asText()) && "loomai-internal".equals(budget.path("customerId").asText())
            && TARGET.equals(budget.path("targetProfileId").asText()) && "production".equals(budget.path("environment").asText())
            && "ACTIVE".equals(budget.path("state").asText()) && !budget.path("stopped").asBoolean(true)
            && budget.at("/effectiveLimits/costNanoUsd").asLong(-1)==pin.maxCost()
            && Instant.parse(budget.path("effectiveExpiresAt").asText()).isAfter(Instant.now()));
    }

    // Separate activation approval. Never inherit a software identity or service allowance from a preview.
    record ReleaseApproval(PreviewImage image, String release, long until, long chatAttempts, long totalTokens,
                           long costNanoUsd, long expires) {
        void check(PreviewImage reviewed, String installedRelease, JsonNode budget, Instant now) {
            require(image!=null && image.equals(reviewed) && release!=null && release.matches("rel-[a-f0-9]{8}")
                && !release.equals(image.release()) && release.equals(installedRelease)
                && now.getEpochSecond()<until && until<=expires && chatAttempts>0 && totalTokens>0 && costNanoUsd>0
                && Instant.ofEpochSecond(expires).equals(Instant.parse(budget.path("effectiveExpiresAt").asText()))
                && chatAttempts==budget.at("/effectiveLimits/chatAttempts").asLong(-1)
                && totalTokens==budget.at("/effectiveLimits/totalTokens").asLong(-1)
                && costNanoUsd==budget.at("/effectiveLimits/costNanoUsd").asLong(-1));
        }
    }

    @Value("${platform.recovery.authoring-release-review:}")
    private String releaseReview;

    @Value("${platform.recovery.authoring-receipt-key:}")
    private String receiptKey;

    private enum Step { PREPARE, VERIFY, ADOPT, ACTIVATE_PATCH }

    @PostMapping("/activate-reviewed-release")
    public Map<String,String> activatePatch() { return reconcile(Step.ACTIVATE_PATCH); }

    private ReleaseApproval activation() {
        require(previewImage!=null && props.getManagedReleaseId().isBlank() && !releaseReview.isBlank());
        try {
            return Objects.requireNonNull(mapper.readValue(Base64.getDecoder().decode(releaseReview),ReleaseApproval.class));
        } catch (Exception badReview) { throw new ResponseStatusException(CONFLICT,"AUTHORING_ACTIVATION_REVIEW_REQUIRED"); }
    }

    @PostMapping("/prepare")
    public Map<String,String> prepare() { return reconcile(Step.PREPARE); }

    @PostMapping("/verify")
    public Map<String,String> verify() { return reconcile(Step.VERIFY); }

    @PostMapping("/adopt")
    public Map<String,String> adopt() { return reconcile(Step.ADOPT); }

    @PostMapping("/preview/{id}")
    public Map<String,String> preview(@PathVariable String id) {
        var receipt = reconcile(Step.VERIFY);
        var session = sessions.findById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        preview.select(session, PlatformSecurityContext.actorIdOrSystem(), pin.release(), pin.workflow(), Instant.now());
        audit.record("AUTHORING_STANDBY_PREVIEW","DEPLOYMENT_RELEASE",pin.release(),Map.of("session", id));
        return receipt;
    }

    private Map<String,String> reconcile(Step step) {
        boolean prepare = step == Step.PREPARE;
        var actor=PlatformSecurityContext.currentPrincipal();
        if (actor==null || actor.role()!=PlatformRole.PLATFORM_ADMIN) throw new ResponseStatusException(FORBIDDEN);
        require("https://api.loomai.pro".equals(base) && BRAIN.equals(props.getDeploymentId())
            && "loomai-internal".equals(props.getCustomerId()) && "loomai-platform".equals(props.getTenantId())
            && "MANAGED_CONFIGURATION_ASSISTANT_API_KEY".equals(props.getApiKeySecretRef())
            && "http://loomai-authoring-runtime:8097".equals(props.getRuntimeUrl()));
        var inspection=reviews.inspect(BRAIN,pin.release());
        require("authoring".equals(inspection.route()) && !inspection.armed());
        var source=releases.findById(pin.release()).orElseThrow();
        var brain=brains.findById(BRAIN).orElseThrow();
        var version=versions.findById(source.getDeploymentVersionId()).orElseThrow();
        var artifact=artifacts.require(source.getSourceArtifactId());
        var target=targets.findById(inspection.worker()).orElseThrow();
        require(target.isActive() && TARGET.equals(source.getTargetProfileId()) && runtime.matches(brain));
        runtime.requireInstalled(brain,source);
        try {
            require(pin.workflow().equals(mapper.readTree(version.getBehaviorConfigJson()).at("/workflowAssistance/contentHash").asText())
                && pin.model().equals(mapper.readTree(version.getProviderConfigJson()).path("openaiModel").asText()));
        } catch (java.io.IOException malformed) { throw new ResponseStatusException(CONFLICT); }
        var connection=connections.requireConnection(target);
        var app=coolify.getApplication(connection,pin.app()).orElseThrow();
        var activation = step==Step.ACTIVATE_PATCH ? activation() : null;
        var executable = artifact;
        if (previewImage!=null) {
            executable = artifacts.require(previewImage.artifact());
            previewImage.check(pin, target.getId(), step==Step.VERIFY || activation!=null, artifact, executable);
        }
        requireApp(pin.app(),app,connection.config(),executable.getImageRepository(),executable.getImageDigest());
        var headers=prepare ? runtime.bootstrapHeaders(pin.bootstrapKey(),pin.bootstrapSigning())
            : authority.issueReleaseVerificationHeaders(brain,source,false);
        if (step == Step.ADOPT || activation!=null) {
            // The standby listener is gone after cutover. Require proof from the normal authenticated route.
            var budget = runtime.read("/api/admin/provider-budget",headers);
            requireReadback(pin,version.getId(),inspection.framework(),runtime.read("/api/admin/overview",headers),budget);
            if (activation!=null) {
                if (receiptKey == null || receiptKey.isEmpty()) {
                    String installed=coolify.requireRuntimeEnvironmentValue(connection,pin.app(),"LOOMAI_RUNTIME_RELEASE_ID");
                    activation.check(previewImage,installed,budget,Instant.now());
                    require(pin.model().equals(coolify.requireRuntimeEnvironmentValue(connection,pin.app(),
                        "AI_PROVIDERS_GENERATION_MODEL")));
                } else {
                    // A restricted controller cannot disclose values. Require the serving worker
                    // to attest the running private container instead; no fallback between proofs.
                    var observed = AuthoringWorkerReceipt.requireInstalled(receiptKey,pin.app(),
                        executable.getImageDigest(),activation.release());
                    activation.check(previewImage,observed,budget,Instant.now());
                }
                return adoption.commit(pin,inspection.worker(),props.getRuntimeUrl(),budget,runtime,reviews,activation);
            }
            return adoption.commit(pin,inspection.worker(),props.getRuntimeUrl(),budget,runtime,reviews,null);
        }
        requireReadback(pin,version.getId(),inspection.framework(),runtime.readReplacement("/api/admin/overview",headers),
            runtime.readReplacement("/api/admin/provider-budget",headers));
        if (prepare) {
            var plan=new LinkedHashMap<>(authority.releaseEnvironmentPlanForProvisioning(brain,version,source).runtime());
            plan.put("LOOMAI_RUNTIME_RELEASE_ID",source.getId());
            plan.put("LOOMAI_CONFIGURATION_ASSISTANT_PLATFORM_BASE_URL",base);
            plan.put("LOOMAI_CONFIGURATION_ASSISTANT_TOOL_KEY",secret(props.getApiKeySecretRef()));
            plan.put("AI_PROVIDERS_GENERATION_MODEL",pin.model());
            var vars=plan.entrySet().stream().map(e -> new CoolifyEnvVar(e.getKey(),resolve(e.getValue()),false,true,false,true)).toList();
            coolify.replacePrivateRuntimeSettings(connection,pin.app(),vars);
        }
        String action=prepare ? "AUTHORING_STANDBY_CONFIGURED" : "AUTHORING_STANDBY_VERIFIED";
        audit.record(action,"DEPLOYMENT_RELEASE",source.getId(),Map.of("app",pin.app(),"target",target.getId(),
            "workflow",pin.workflow(),"replacementModel",pin.model(),
            "runtimeArtifact",executable.getId(),"imageDigest",executable.getImageDigest()));
        return Map.of("state",action,"release",source.getId(),"version",version.getId(),
            "runtimeArtifact",executable.getId(),"imageDigest",executable.getImageDigest());
    }

    private String resolve(String value) {
        return value.startsWith("${secret:") && value.endsWith("}") ? secret(value.substring(9,value.length()-1)) : value;
    }

    private String secret(String name) {
        var value=secrets.resolveSecret(name);
        require(value!=null && !value.isBlank());
        return value;
    }
}
