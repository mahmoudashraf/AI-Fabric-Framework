package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;

import com.ai.fabric.platform.backend.config.PlatformDeliveryProperties;
import com.ai.fabric.platform.backend.config.PlatformInferenceProvisioningProperties;
import com.ai.fabric.platform.backend.config.PlatformProvisioningProperties;
import com.ai.fabric.platform.backend.config.PlatformVectorizationProperties;
import com.ai.fabric.platform.backend.config.PlatformVectorizationRunnerProvisioningProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.desk.DeskTargetConfigurationResolver;
import com.ai.fabric.platform.backend.desk.DeskSupportTicketConfiguration;
import com.ai.fabric.platform.backend.deployment.dependency.ManagedDependencyLifecycleService;
import com.ai.fabric.platform.backend.deployment.dependency.ManagedDependencyRuntimeEnvironmentResolver;
import com.ai.fabric.platform.backend.deployment.model.RailwayArtifactUrlsSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningPlanSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningServicesSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningStepSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayServicePlanSummary;
import com.ai.fabric.platform.backend.productservice.entity.PlatformManagedProductServiceEntity;
import com.ai.fabric.platform.backend.productservice.repository.PlatformManagedProductServiceRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.shopify.entity.ShopifyStoreConnectionEntity;
import com.ai.fabric.platform.backend.shopify.repository.ShopifyStoreConnectionRepository;
import com.ai.fabric.platform.backend.vectorization.entity.VectorizationPlanEntity;
import com.ai.fabric.platform.backend.vectorization.repository.VectorizationPlanRepository;
import com.ai.fabric.platform.backend.vectorization.service.VectorizationManagedSecretNames;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

@Service
public class RailwayProvisioningPlanService {

    private static final String RUNTIME_TRUSTED_BACKEND_SECRET = "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY";
    private static final String RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY_SECRET = "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY";
    private static final String RUNTIME_PUBLIC_TOKEN_SIGNING_KEY_SECRET = "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY";
    private static final String SHOPIFY_BRIDGE_SHARED_SECRET_ENV = "SHOPIFY_BRIDGE_SHARED_SECRET";
    private static final String SHOPIFY_BRIDGE_TOKEN_BROKER_SECRET_REF =
        "MCP_SECRET_SHOPIFY_BRIDGE_TOKEN_BROKER_API_KEY";
    private static final Pattern MCP_SECRET_REF_PATTERN = Pattern.compile("^MCP_SECRET_[A-Z0-9_]+$");
    private static final Pattern DEPLOYMENT_SECRET_PLACEHOLDER_PATTERN =
        Pattern.compile("^\\$\\{([A-Z][A-Z0-9_]{1,127})}$");

    private final PlatformProvisioningProperties provisioningProperties;
    private final PlatformDeliveryProperties deliveryProperties;
    private final PlatformVectorizationProperties vectorizationProperties;
    private final PlatformVectorizationRunnerProvisioningProperties vectorizationRunnerProvisioningProperties;
    private final PlatformInferenceProvisioningProperties inferenceProvisioningProperties;
    private final DeploymentArtifactService artifactService;
    private final DeploymentSourceResolver deploymentSourceResolver;
    private final PlatformSecretService platformSecretService;
    private final DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService;
    private final VectorizationPlanRepository vectorizationPlanRepository;
    private final TenantScopedVectorHandleResolver tenantScopedVectorHandleResolver;
    private final ObjectMapper objectMapper;

    @Autowired
    private TaskClientProperties taskClients = new TaskClientProperties(List.of());

    @Value("${platform.ai-fabric.executor-rag-similarity-threshold:0.5}")
    private double executorRagSimilarityThreshold = 0.5;

    @Autowired(required = false)
    private ShopifyStoreConnectionRepository shopifyStoreConnectionRepository;

    @Autowired(required = false)
    private PlatformManagedProductServiceRepository platformManagedProductServiceRepository;

    @Autowired(required = false)
    private DeploymentProviderResourceHandleRepository deploymentProviderResourceHandleRepository;

    @Autowired(required = false)
    private ManagedDependencyRuntimeEnvironmentResolver managedDependencyRuntimeEnvironmentResolver;

    @Autowired(required = false)
    private DeploymentExistingVectorBindingService existingVectorBindings;

    @Autowired(required = false)
    private DeskTargetConfigurationResolver deskTargetConfigurationResolver;

    @Autowired(required = false)
    private DeskSupportTicketConfiguration deskSupportTicketConfiguration;

    RailwayProvisioningPlanService(PlatformProvisioningProperties provisioningProperties,
                                   PlatformDeliveryProperties deliveryProperties,
                                   DeploymentArtifactService artifactService,
                                   DeploymentSourceResolver deploymentSourceResolver,
                                   PlatformSecretService platformSecretService,
                                   ObjectMapper objectMapper) {
        this(
            provisioningProperties,
            deliveryProperties,
            new PlatformVectorizationProperties(null, null, null, null, null, 0, null, null),
            new PlatformVectorizationRunnerProvisioningProperties(null, null, null, null, null),
            new PlatformInferenceProvisioningProperties(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
            artifactService,
            deploymentSourceResolver,
            platformSecretService,
            new DeploymentProviderSecretResolutionService(platformSecretService),
            null,
            objectMapper
        );
    }

    RailwayProvisioningPlanService(PlatformProvisioningProperties provisioningProperties,
                                   PlatformDeliveryProperties deliveryProperties,
                                   PlatformVectorizationProperties vectorizationProperties,
                                   PlatformVectorizationRunnerProvisioningProperties vectorizationRunnerProvisioningProperties,
                                   DeploymentArtifactService artifactService,
                                   DeploymentSourceResolver deploymentSourceResolver,
                                   PlatformSecretService platformSecretService,
                                   VectorizationPlanRepository vectorizationPlanRepository,
                                   ObjectMapper objectMapper) {
        this(
            provisioningProperties,
            deliveryProperties,
            vectorizationProperties,
            vectorizationRunnerProvisioningProperties,
            new PlatformInferenceProvisioningProperties(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
            artifactService,
            deploymentSourceResolver,
            platformSecretService,
            vectorizationPlanRepository,
            objectMapper
        );
    }

    RailwayProvisioningPlanService(PlatformProvisioningProperties provisioningProperties,
                                   PlatformDeliveryProperties deliveryProperties,
                                   PlatformVectorizationProperties vectorizationProperties,
                                   PlatformVectorizationRunnerProvisioningProperties vectorizationRunnerProvisioningProperties,
                                   PlatformInferenceProvisioningProperties inferenceProvisioningProperties,
                                   DeploymentArtifactService artifactService,
                                   DeploymentSourceResolver deploymentSourceResolver,
                                   PlatformSecretService platformSecretService,
                                   VectorizationPlanRepository vectorizationPlanRepository,
                                   ObjectMapper objectMapper) {
        this(
            provisioningProperties,
            deliveryProperties,
            vectorizationProperties,
            vectorizationRunnerProvisioningProperties,
            inferenceProvisioningProperties,
            artifactService,
            deploymentSourceResolver,
            platformSecretService,
            new DeploymentProviderSecretResolutionService(platformSecretService),
            vectorizationPlanRepository,
            objectMapper
        );
    }

    RailwayProvisioningPlanService(PlatformProvisioningProperties provisioningProperties,
                                   PlatformDeliveryProperties deliveryProperties,
                                   PlatformVectorizationProperties vectorizationProperties,
                                   PlatformVectorizationRunnerProvisioningProperties vectorizationRunnerProvisioningProperties,
                                   DeploymentArtifactService artifactService,
                                   DeploymentSourceResolver deploymentSourceResolver,
                                   PlatformSecretService platformSecretService,
                                   DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                   VectorizationPlanRepository vectorizationPlanRepository,
                                   ObjectMapper objectMapper) {
        this(
            provisioningProperties,
            deliveryProperties,
            vectorizationProperties,
            vectorizationRunnerProvisioningProperties,
            new PlatformInferenceProvisioningProperties(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
            artifactService,
            deploymentSourceResolver,
            platformSecretService,
            deploymentProviderSecretResolutionService,
            vectorizationPlanRepository,
            objectMapper
        );
    }

    RailwayProvisioningPlanService(PlatformProvisioningProperties provisioningProperties,
                                   PlatformDeliveryProperties deliveryProperties,
                                   PlatformVectorizationProperties vectorizationProperties,
                                   PlatformVectorizationRunnerProvisioningProperties vectorizationRunnerProvisioningProperties,
                                   PlatformInferenceProvisioningProperties inferenceProvisioningProperties,
                                   DeploymentArtifactService artifactService,
                                   DeploymentSourceResolver deploymentSourceResolver,
                                   PlatformSecretService platformSecretService,
                                   DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                   VectorizationPlanRepository vectorizationPlanRepository,
                                   ObjectMapper objectMapper) {
        this(
            provisioningProperties,
            deliveryProperties,
            vectorizationProperties,
            vectorizationRunnerProvisioningProperties,
            inferenceProvisioningProperties,
            artifactService,
            deploymentSourceResolver,
            platformSecretService,
            deploymentProviderSecretResolutionService,
            vectorizationPlanRepository,
            new TenantScopedVectorHandleResolver(),
            objectMapper
        );
    }

    @Autowired
    public RailwayProvisioningPlanService(PlatformProvisioningProperties provisioningProperties,
                                          PlatformDeliveryProperties deliveryProperties,
                                          PlatformVectorizationProperties vectorizationProperties,
                                          PlatformVectorizationRunnerProvisioningProperties vectorizationRunnerProvisioningProperties,
                                          PlatformInferenceProvisioningProperties inferenceProvisioningProperties,
                                          DeploymentArtifactService artifactService,
                                          DeploymentSourceResolver deploymentSourceResolver,
                                          PlatformSecretService platformSecretService,
                                          DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                          VectorizationPlanRepository vectorizationPlanRepository,
                                          TenantScopedVectorHandleResolver tenantScopedVectorHandleResolver,
                                          ObjectMapper objectMapper) {
        this.provisioningProperties = provisioningProperties;
        this.deliveryProperties = deliveryProperties;
        this.vectorizationProperties = vectorizationProperties;
        this.vectorizationRunnerProvisioningProperties = vectorizationRunnerProvisioningProperties;
        this.inferenceProvisioningProperties = inferenceProvisioningProperties;
        this.artifactService = artifactService;
        this.deploymentSourceResolver = deploymentSourceResolver;
        this.platformSecretService = platformSecretService;
        this.deploymentProviderSecretResolutionService = deploymentProviderSecretResolutionService;
        this.vectorizationPlanRepository = vectorizationPlanRepository;
        this.tenantScopedVectorHandleResolver = tenantScopedVectorHandleResolver;
        this.objectMapper = objectMapper;
    }

    public RailwayProvisioningPlanSummary buildPlan(DeploymentEntity deployment, DeploymentVersionEntity version) {
        return buildPlan(deployment, version, null, null);
    }

    public RailwayProvisioningPlanSummary buildPlan(DeploymentEntity deployment,
                                                    DeploymentVersionEntity version,
                                                    JsonNode providerConfigOverride) {
        return buildPlan(deployment, version, providerConfigOverride, null);
    }

    public RailwayProvisioningPlanSummary buildPlan(DeploymentEntity deployment,
                                                    DeploymentVersionEntity version,
                                                    JsonNode providerConfigOverride,
                                                    String targetProfileId) {
        return buildPlan(deployment, version, providerConfigOverride, targetProfileId, null);
    }

    public RailwayProvisioningPlanSummary buildPlan(DeploymentEntity deployment,
                                                    DeploymentVersionEntity version,
                                                    JsonNode providerConfigOverride,
                                                    String targetProfileId,
                                                    String runtimeAuthorityFingerprint) {
        return buildPlan(deployment, version, providerConfigOverride, targetProfileId, runtimeAuthorityFingerprint, false);
    }

    /** Local published projections and BYOK placeholders only; never resolves platform provider credentials. */
    public RailwayProvisioningPlanSummary buildCustomerHostedPlan(DeploymentEntity deployment, DeploymentVersionEntity version) {
        com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedPolicy.requireEligible(version, objectMapper);
        if (vectorizationPlanRepository != null) {
            var runner = vectorizationPlanRepository.findByDeploymentId(deployment.getId()).orElse(null);
            if (runner != null && "PLATFORM_MANAGED_AUTO".equalsIgnoreCase(runner.getRunnerMode()))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CUSTOMER_HOSTED_CONTROL_BOUND_VECTORIZATION_RUNNER_NOT_PORTABLE");
        }
        DeploymentEntity local = new DeploymentEntity();
        org.springframework.beans.BeanUtils.copyProperties(deployment, local);
        local.setRuntimeBaseUrl("http://runtime:8097");
        local.setConnectorBaseUrl("http://connector:8082");
        return buildPlan(local, version, null, null, null, true);
    }

    private RailwayProvisioningPlanSummary buildPlan(DeploymentEntity deployment, DeploymentVersionEntity version,
            JsonNode providerConfigOverride, String targetProfileId, String runtimeAuthorityFingerprint, boolean customerHosted) {
        String sourceRepository = deploymentSourceResolver.resolveRepository(deployment);
        String sourceBranch = deploymentSourceResolver.resolveBranch(deployment);
        String runtimeBaseUrl = deployment.getRuntimeBaseUrl() != null
            ? deployment.getRuntimeBaseUrl()
            : "https://runtime-" + deployment.getId() + ".placeholder.local";
        String connectorBaseUrl = deployment.getConnectorBaseUrl() != null
            ? deployment.getConnectorBaseUrl()
            : "https://connector-" + deployment.getId() + ".placeholder.local";
        JsonNode immutableProviderConfig = readJson(version.getProviderConfigJson());
        JsonNode providerConfig = providerConfigOverride != null && providerConfigOverride.isObject()
            ? providerConfigOverride
            : immutableProviderConfig;
        ManagedDeploymentProfileCatalog.validateMilvusAuthentication(providerConfig, false);
        if (DeploymentExistingVectorBindingService.required(immutableProviderConfig)) {
            if (!immutableProviderConfig.equals(providerConfig)) {
                throw new RailwayProvisioningConfigurationException("EXTERNAL_VECTOR_IMMUTABLE_CONFIG_OVERRIDE");
            }
            if (existingVectorBindings == null) {
                throw new RailwayProvisioningConfigurationException("EXTERNAL_VECTOR_BINDING_SERVICE_REQUIRED");
            }
            providerConfig = existingVectorBindings.resolve(deployment, version, immutableProviderConfig, targetProfileId);
            if (!ManagedDeploymentProfileCatalog.resolveMilvusAuthenticationType(immutableProviderConfig)
                .equals(ManagedDeploymentProfileCatalog.resolveMilvusAuthenticationType(providerConfig))) {
                throw new RailwayProvisioningConfigurationException("EXTERNAL_VECTOR_AUTHENTICATION_TYPE_CHANGED");
            }
        } else if (DeploymentExistingVectorBindingService.required(providerConfig)) {
            throw new RailwayProvisioningConfigurationException("EXTERNAL_VECTOR_PUBLISHED_REQUIREMENT_MISSING");
        }
        ManagedDeploymentProfileCatalog.validateMilvusAuthentication(providerConfig, true);
        if (StringUtils.hasText(targetProfileId)) {
            providerConfig = tenantScopedVectorHandleResolver.targetScopedProviderConfig(deployment, providerConfig, targetProfileId);
        }
        JsonNode actionsConfig = readJson(version.getActionsConfigJson());
        JsonNode entityConfig = readJson(version.getEntityConfigJson());
        JsonNode routingConfig = readJson(version.getRoutingConfigJson());
        JsonNode securityConfig = readJson(version.getSecurityConfigJson());
        JsonNode behaviorConfig = readJson(version.getBehaviorConfigJson());
        boolean targetMaterializedDesk = DeskTargetConfigurationResolver.usesDesk(behaviorConfig);
        if (targetMaterializedDesk) {
            if (deskTargetConfigurationResolver == null) {
                throw new RailwayProvisioningConfigurationException("Desk target configuration resolver is unavailable.");
            }
            behaviorConfig = deskTargetConfigurationResolver.resolve(deployment, version, targetProfileId, behaviorConfig);
        }
        JsonNode knowledgeSourceConfig = readJson(version.getKnowledgeSourceConfigJson());
        JsonNode marketplaceDatasetConfig = readJson(version.getMarketplaceDatasetConfigJson());
        JsonNode compositionProvenance = readJson(version.getCompositionProvenanceJson());
        ManagedDependencyLifecycleService.RuntimeEnvironmentProjection dependencyEnvironment =
            customerHosted || managedDependencyRuntimeEnvironmentResolver == null
                ? new ManagedDependencyLifecycleService.RuntimeEnvironmentProjection(null, null)
                : managedDependencyRuntimeEnvironmentResolver.resolve(deployment.getId(), targetProfileId,
                    version.getId(), runtimeAuthorityFingerprint);
        boolean externalHttpIntegration = hasExternalHttpDataset(marketplaceDatasetConfig);
        CustomerBackendIngestionContract customerIngestion = customerBackendIngestionContract(
            marketplaceDatasetConfig
        );

        var artifacts = customerHosted ? new com.ai.fabric.platform.backend.deployment.model.DeploymentArtifactBundleSummary(
            deployment.getId(), version.getId(), version.getVersionLabel(), version.getConfigHash(),
            "file:/opt/loomai/config/ai-actions.yml", "file:/opt/loomai/config/ai-entity-config.yml",
            "file:/opt/loomai/config/actions-routing.yml", "file:/opt/loomai/config/ai-prompt-config.json",
            "file:/opt/loomai/config/ai-knowledge-source-config.json", "file:/opt/loomai/config/ai-shell-config.json",
            "file:/opt/loomai/config/ai-marketplace-dataset-config.json", "file:/opt/loomai/config/deployment-manifest.json")
            : artifactService.toBundleSummary(version);
        JsonNode manifest = readJson(version.getManifestJson());
        String aiFabricFrameworkVersion = requireReleaseMetadata(
            "aiFabricFrameworkVersion",
            version.getAiFabricFrameworkVersion()
        );
        String entityConfigContractVersion = requireReleaseMetadata(
            "entityConfigContractVersion",
            version.getEntityConfigContractVersion()
        );
        String entityConfigHash = requireReleaseMetadata(
            "entityConfigHash",
            manifest.path("entityConfigHash").asText("")
        );
        String deploymentVersionId = requireReleaseMetadata(
            "deploymentVersionId",
            version.getId()
        );
        RailwayArtifactUrlsSummary artifactUrls = new RailwayArtifactUrlsSummary(
            artifacts.actionsArtifactUrl(),
            artifacts.entityArtifactUrl(),
            artifacts.routingArtifactUrl(),
            artifacts.promptArtifactUrl(),
            artifacts.knowledgeSourceArtifactUrl(),
            artifacts.shellArtifactUrl(),
            artifacts.manifestUrl()
        );

        List<RailwayEnvVarSummary> runtimeEnv = new ArrayList<>();
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ACTIONS_CATALOG_PATH", artifactUrls.actions()));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_CONFIG_DEFAULT_FILE", artifactUrls.entities()));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", deployment.getId()));
        addOptionalEnv(runtimeEnv, "LOOMAI_RUNTIME_TARGET_PROFILE_ID", targetProfileId);
        addOptionalEnv(runtimeEnv, "AI_FABRIC_RUNTIME_CUSTOMER_ID", deployment.getCustomerId());
        addOptionalEnv(runtimeEnv, "AI_FABRIC_RUNTIME_TENANT_ID", deployment.getTenantId());
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_FRAMEWORK_VERSION",
            aiFabricFrameworkVersion
        ));
        String deploymentBehaviorType = behaviorConfig.path("type").asText("");
        if ("CONVERSATIONAL".equals(deploymentBehaviorType)) {
            if (!Double.isFinite(executorRagSimilarityThreshold)
                || executorRagSimilarityThreshold < 0.0 || executorRagSimilarityThreshold > 1.0) {
                throw new IllegalStateException("EXECUTOR_RAG_SIMILARITY_THRESHOLD_INVALID");
            }
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_ORCHESTRATION_MODES_EXECUTOR_RAG_SIMILARITY_THRESHOLD",
                Double.toString(executorRagSimilarityThreshold)
            ));
        }
        boolean specialistAssistanceEnabled = SpecialistAssistanceCompiler.enabled(behaviorConfig);
        boolean managedTasksEnabled = com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.enabled(behaviorConfig);
        boolean workflowsEnabled = com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.enabled(behaviorConfig);
        boolean worker = com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.enabled(behaviorConfig);
        if (worker && customerHosted) throw new IllegalStateException("External workers require managed target authority.");
        // Environment updates are upserts. A retired worker map must not survive the move to specialists.
        if (!customerHosted) runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKER_METHOD_MAP_DIGEST", ""));
        boolean background = com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.applicationTask(behaviorConfig);
        if (worker || background) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_ASYNC_REPOSITORY", "JDBC"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA", "false"));
        }
        if (background) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_ASYNC_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainJobEncryptionSecretName(deployment.getId()) + "}"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_ASYNC_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainJobFingerprintSecretName(deployment.getId()) + "}"));
        }
        if (!worker) {
            // Provider updates are upserts. Retiring a worker must clear both credential slots.
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKER_EVENT_SECRET", ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKER_DELIVERY_SECRET", ""));
        }
        boolean structuredBehavior = "AGENTIC_SPECIALIST_TEAM".equals(deploymentBehaviorType)
            || "SMART_BRAIN".equals(deploymentBehaviorType) || specialistAssistanceEnabled;
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_EXECUTION_OUTPUT_FINALIZATION_MAX_ATTEMPTS",
            structuredBehavior ? "2" : "1"
        ));
        boolean specialistChainsEnabled = "AGENTIC_SPECIALIST_TEAM".equals(deploymentBehaviorType)
            || (specialistAssistanceEnabled && !behaviorConfig.path("specialistAssistance").path("resolutions").isEmpty());
        if (specialistAssistanceEnabled) {
            SpecialistAssistanceCompiler compiler = new SpecialistAssistanceCompiler(objectMapper);
            JsonNode assistance = behaviorConfig.path(SpecialistAssistanceCompiler.FIELD);
            JsonNode compiled = assistance.path("compiled");
            String hash = assistance.path("contentHash").asText();
            compiler.verifyCompiled(compiled, hash);
            boolean artifactDelivery = !customerHosted && com.ai.fabric.platform.backend.deployment.specialist.SpecialistBundleDelivery
                .requiresArtifact(behaviorConfig, objectMapper);
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_BASE64", artifactDelivery ? "" :
                java.util.Base64.getEncoder().encodeToString(compiler.serialized(compiled).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_URL", artifactDelivery
                ? artifactService.specialistAssistanceArtifactUrl(version) : ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_HASH", hash));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_MANIFESTS_ENABLED", "true"));
            JsonNode limits = assistance.path("limits");
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_SPECIALIST_CHAINS_MAX_DURATION", "PT" + limits.path("deadlineSeconds").asInt() + "S"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_SPECIALIST_CHAINS_MAX_MANAGER_DECISIONS", limits.path("maxDecisions").asText()));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_SPECIALIST_CHAINS_MAX_WORKER_INVOCATIONS", limits.path("maxWorkerInvocations").asText()));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_SPECIALIST_CHAINS_MAX_PARALLEL_WORKERS", limits.path("maxParallelWorkers").asText()));
        } else {
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_BASE64", ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_URL", ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_SPECIALIST_ASSISTANCE_BUNDLE_HASH", ""));
        }
        if (managedTasksEnabled) {
            var compiler = new com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler(objectMapper);
            JsonNode tasks = behaviorConfig.path("managedTasks");
            compiler.verifyCompiled(tasks.path("compiled"), tasks.path("contentHash").asText());
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MANAGED_TASKS_BUNDLE_BASE64", java.util.Base64.getEncoder().encodeToString(
                compiler.serialized(tasks.path("compiled")).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MANAGED_TASKS_BUNDLE_HASH", tasks.path("contentHash").asText()));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_MANIFESTS_ENABLED", "true"));
        } else {
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MANAGED_TASKS_BUNDLE_BASE64", ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MANAGED_TASKS_BUNDLE_HASH", ""));
        }
        if (workflowsEnabled) {
            var configuration = behaviorConfig.path("workflowAssistance");
            var compiler = new com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler(objectMapper);
            compiler.verifyCompiled(configuration.path("compiled"), configuration.path("contentHash").asText());
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64", customerHosted
                ? java.util.Base64.getEncoder().encodeToString(compiler.serialized(configuration.path("compiled")).getBytes(java.nio.charset.StandardCharsets.UTF_8)) : ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_URL", customerHosted ? "" : artifactService.workflowAssistanceArtifactUrl(version)));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH", configuration.path("contentHash").asText()));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_MANIFESTS_ENABLED", "true"));
        } else {
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64", ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_URL", ""));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH", ""));
        }
        if (specialistAssistanceEnabled || managedTasksEnabled || workflowsEnabled) {
            LinkedHashSet<String> spaces = new LinkedHashSet<>(List.of("document"));
            LinkedHashSet<String> allowedActions = new LinkedHashSet<>();
            for (JsonNode area : behaviorConfig.path("specialistAssistance").path("areas")) {
                if (!specialistAssistanceEnabled) break;
                area.path("vectorSpaces").forEach(value -> spaces.add(value.asText()));
                area.path("readActions").forEach(value -> allowedActions.add(value.asText()));
            }
            for (JsonNode task : behaviorConfig.path("managedTasks").path("tasks")) {
                if (!managedTasksEnabled) break;
                task.path("vectorSpaces").forEach(value -> spaces.add(value.asText()));
                task.path("readActions").forEach(value -> allowedActions.add(value.asText()));
            }
            if (managedTasksEnabled) for (JsonNode task : behaviorConfig.at("/managedTasks/compiled/tasks")) {
                task.path("vectorSpaces").forEach(value -> spaces.add(value.asText()));
                task.path("readActions").forEach(value -> allowedActions.add(value.asText()));
                task.path("writeActions").forEach(value -> allowedActions.add(value.asText()));
            }
            if (workflowsEnabled) for (var profile : behaviorConfig.at("/workflowAssistance/profiles")) {
                profile.path("readActions").forEach(value -> allowedActions.add(value.asText()));
                profile.path("writeActions").forEach(value -> allowedActions.add(value.asText()));
            }
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_CAPABILITIES_REGISTERED_VECTOR_SPACES", String.join(",", spaces)));
            if (worker) {
                // External commands are pinned during compilation, not declared as manual READ/WRITE actions.
                // This deployment ceiling does not grant them to the manager or ordinary chat.
                behaviorConfig.at("/workflowAssistance/compiled/workerActionPins").fieldNames().forEachRemaining(allowedActions::add);
                allowedActions.add(com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.PROPOSAL);
            }
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_CAPABILITIES_ALLOWED_ACTIONS", String.join(",", allowedActions)));
        }
        boolean deploymentKnowledgeSpecialistEnabled = !"SMART_BRAIN".equals(deploymentBehaviorType);
        boolean humanReviewEnabled = contains(behaviorConfig.path("executionExtensions"), "HUMAN_REVIEW");
        boolean taskReceipts = com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.requiresReceipts(behaviorConfig, actionsConfig);
        boolean conversationHandoverEnabled = contains(
            behaviorConfig.path("executionExtensions"),
            "CONVERSATION_HANDOVER"
        );
        JsonNode conversationHandover = behaviorConfig.path("conversationHandover");
        boolean canonicalChat = StandaloneConversationRuntimeArtifactGate.required(providerConfig);
        boolean canonicalConversationsEnabled = background || conversationHandoverEnabled || canonicalChat;
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_EXECUTION_SPECIALIST_CHAINS_ENABLED",
            Boolean.toString(specialistChainsEnabled)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_EXECUTION_SPECIALIST_CHAINS_DURABLE_ENABLED",
            Boolean.toString(specialistChainsEnabled)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_EXECUTION_MANIFEST_LOCATIONS",
            executionManifestLocations(deploymentBehaviorType)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DEPLOYMENT_KNOWLEDGE_SPECIALIST_ENABLED",
            Boolean.toString(deploymentKnowledgeSpecialistEnabled)
        ));
        if (specialistChainsEnabled) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_SPECIALIST_CHAIN_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.chainEncryptionSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_SPECIALIST_CHAIN_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.chainFingerprintSecretName(deployment.getId()) + "}"
            ));
        }
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_SMART_BRAIN_ENABLED",
            Boolean.toString("SMART_BRAIN".equals(deploymentBehaviorType))
        ));
        if ("SMART_BRAIN".equals(deploymentBehaviorType)) {
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_RUNTIME_PUBLIC_BASE_URL", runtimeBaseUrl));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_ASYNC_REPOSITORY", "JDBC"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_EXECUTION_ASYNC_INITIALIZE_SCHEMA", "false"));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_EXECUTION_ASYNC_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainJobEncryptionSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_EXECUTION_ASYNC_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainJobFingerprintSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_SMART_BRAIN_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainEncryptionSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_SMART_BRAIN_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainFingerprintSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_SMART_BRAIN_DELIVERY_SIGNING_SECRET",
                "${secret:" + DeploymentExecutionSecretService.smartBrainDeliverySigningSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_DEPLOYMENT_MANIFEST_URL",
                artifactUrls.manifest()
            ));
        }
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_EXECUTION_RECEIPTS_ENABLED",
            Boolean.toString(humanReviewEnabled || taskReceipts)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_EXECUTION_REVIEWS_ENABLED",
            Boolean.toString(humanReviewEnabled)
        ));
        JsonNode reviewProposals = behaviorConfig.path("humanReview").path("actionProposals");
        boolean reviewProposalsEnabled = humanReviewEnabled && reviewProposals.path("enabled").asBoolean(false);
        runtimeEnv.add(new RailwayEnvVarSummary(
            "APP_HUMAN_REVIEW_PROPOSALS_ENABLED", Boolean.toString(reviewProposalsEnabled)
        ));
        if (reviewProposalsEnabled) {
            java.util.List<String> reviewActions = new java.util.ArrayList<>();
            reviewProposals.path("allowedActions").forEach(action -> reviewActions.add(action.asText()));
            if (reviewActions.isEmpty()) {
                throw new RailwayProvisioningConfigurationException("REVIEW_PROPOSAL_ACTIONS_REQUIRED");
            }
            runtimeEnv.add(new RailwayEnvVarSummary(
                "APP_HUMAN_REVIEW_PROPOSALS_ALLOWED_ACTIONS", String.join(",", reviewActions)
            ));
            JsonNode lookup = reviewProposals.path("targetLookup");
            if (lookup.isObject()) {
                runtimeEnv.add(new RailwayEnvVarSummary("APP_HUMAN_REVIEW_PROPOSALS_TARGET_LOOKUP_ACTION", lookup.path("action").asText()));
                runtimeEnv.add(new RailwayEnvVarSummary("APP_HUMAN_REVIEW_PROPOSALS_TARGET_LOOKUP_PARAMETER", lookup.path("parameter").asText()));
                if (lookup.hasNonNull("vectorSpace")) {
                    runtimeEnv.add(new RailwayEnvVarSummary("APP_HUMAN_REVIEW_PROPOSALS_TARGET_LOOKUP_VECTOR_SPACE", lookup.path("vectorSpace").asText()));
                }
            }
        }
        if (humanReviewEnabled || taskReceipts) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_EXECUTION_RECEIPTS_TTL",
                "PT25H"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_ACTION_RECEIPT_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.actionReceiptEncryptionSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_ACTION_RECEIPT_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.actionReceiptFingerprintSecretName(deployment.getId()) + "}"
            ));
        }
        if (humanReviewEnabled) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_REVIEW_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.reviewEncryptionSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_REVIEW_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.reviewFingerprintSecretName(deployment.getId()) + "}"
            ));
        }
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_CONVERSATION_HANDOVER_ENABLED",
            Boolean.toString(conversationHandoverEnabled)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_CONVERSATION_CONTROL_ENABLED", Boolean.toString(canonicalConversationsEnabled)));
        if (canonicalConversationsEnabled && !conversationHandoverEnabled) {
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_CONVERSATION_CONTROL_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.conversationHandoverEncryptionSecretName(deployment.getId()) + "}"));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_CONVERSATION_CONTROL_FINGERPRINT_SECRET",
                "${secret:" + DeploymentExecutionSecretService.conversationControlFingerprintSecretName(deployment.getId()) + "}"));
            // A private task must not grant any additional public chat scopes.
            if (canonicalChat && !ManagedDeploymentProfileCatalog.externalIdentityBrokerEnabled(securityConfig)) {
                String scopes = "chat:query,chat:suggestions,chat:conversations,chat:messages,chat:handover:read";
                runtimeEnv.add(new RailwayEnvVarSummary("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_DEFAULT_SCOPES", scopes));
                runtimeEnv.add(new RailwayEnvVarSummary("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES", scopes));
                runtimeEnv.add(new RailwayEnvVarSummary("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ANONYMOUS_GRANTED_SCOPES", scopes));
            }
        }
        if (conversationHandoverEnabled) {
            JsonNode channel = conversationHandover.path("channel");
            if (targetMaterializedDesk) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "LOOMAI_CONVERSATION_HANDOVER_DISPATCH_MAX_ATTEMPTS", "8"
                ));
            }
            String handoverChatScopes = String.join(",",
                "chat:query",
                "chat:suggestions",
                "chat:conversations",
                "chat:messages",
                "chat:handover:request",
                "chat:handover:control",
                "chat:handover:read"
            );
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ANONYMOUS_GRANTED_SCOPES",
                handoverChatScopes
            ));
            if (!ManagedDeploymentProfileCatalog.externalIdentityBrokerEnabled(securityConfig)) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_DEFAULT_SCOPES",
                    handoverChatScopes
                ));
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES",
                    handoverChatScopes
                ));
            }
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_CONVERSATION_HANDOVER_CHANNEL_BINDING_ID",
                requireReleaseMetadata("conversationHandover.channelBindingId", conversationHandover.path("channelBindingId").asText(""))
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_CONVERSATION_HANDOVER_ENCRYPTION_SECRET",
                "${secret:" + DeploymentExecutionSecretService.conversationHandoverEncryptionSecretName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_CONVERSATION_HANDOVER_CALLBACK_SIGNING_SECRET",
                secretReference(channel, "runtimeCallbackSigningSecretRef", targetMaterializedDesk)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_CONVERSATION_HANDOVER_ANONYMOUS_ALLOWED",
                Boolean.toString(conversationHandover.path("intake").path("anonymousAllowed").asBoolean(true))
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_CONVERSATION_HANDOVER_INTAKE_SCHEMA_JSON",
                conversationHandover.path("intake").toString()
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_CONVERSATION_HANDOVER_REQUIRED_INTAKE_FIELDS",
                requiredIntakeFields(conversationHandover.path("intake").path("fields"))
            ));
        }
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DEPLOYMENT_BEHAVIOR_TYPE",
            requireReleaseMetadata("deploymentBehaviorType", deploymentBehaviorType)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DEPLOYMENT_BEHAVIOR_SCHEMA_VERSION",
            requireReleaseMetadata("deploymentBehaviorSchemaVersion", behaviorConfig.path("schemaVersion").asText(""))
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DEPLOYMENT_BEHAVIOR_CONTRACT_VERSION",
            requireReleaseMetadata(
                "deploymentBehaviorContractVersion",
                behaviorConfig.path("contractVersion").isInt()
                    ? Integer.toString(behaviorConfig.path("contractVersion").asInt())
                    : ""
            )
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DEPLOYMENT_COMPOSITION_HASH",
            requireReleaseMetadata("compositionHash", compositionProvenance.path("compositionHash").asText(""))
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_REBUILD_INCOMPATIBLE_GENERATED_STATE",
            Boolean.toString(version.isReindexRequired())
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_ENTITY_CONFIG_CONTRACT_VERSION",
            entityConfigContractVersion
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_ENTITY_CONFIG_HASH",
            entityConfigHash
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_ENTITY_ARTIFACT_URL",
            artifactUrls.entities()
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "PLATFORM_DEPLOYMENT_VERSION_ID",
            deploymentVersionId
        ));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROMPTS_DEPLOYMENT_CONFIG_FILE", artifactUrls.prompts()));
        addOptionalEnv(runtimeEnv, "AI_KNOWLEDGE_SOURCES_DEPLOYMENT_CONFIG_FILE", artifactUrls.knowledgeSources());
        addOptionalEnv(runtimeEnv, "AI_SHELL_DEPLOYMENT_CONFIG_FILE", artifactUrls.shell());
        runtimeEnv.add(new RailwayEnvVarSummary("ACTIONS_CONNECTOR_BASE_URL", connectorBaseUrl));
        if (externalHttpIntegration || conversationHandoverEnabled) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_CONNECTOR_PUBLIC_BASE_URL",
                connectorBaseUrl
            ));
        }
        if (customerHosted) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_LLM_PROVIDER", "openai"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_EMBEDDING_PROVIDER", "openai"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_VECTOR_DB_TYPE", "lucene"));
            runtimeEnv.add(new RailwayEnvVarSummary("OPENAI_ENABLED", "true"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_ENABLE_FALLBACK", "false"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_SERVICE_FEATURES_ENABLE_GENERATION", "true"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS", "true"));
            addOpenAiEnv(runtimeEnv, deployment, providerConfig, "openai", "openai",
                resolveVectorDimensions(entityConfig, "openai", "lucene"), true);
            addPurposeSpecificLlmEnv(runtimeEnv, deployment, providerConfig, true);
        } else {
            addRuntimeProviderEnv(runtimeEnv, deployment, providerConfig, entityConfig);
        }
        addDocumentKnowledgeEnv(runtimeEnv, deployment, marketplaceDatasetConfig, targetProfileId, customerHosted);
        addRuntimeConnectorAuthEnv(runtimeEnv, deployment, securityConfig);
        addRuntimeMcpGatewayEnv(runtimeEnv, deployment, actionsConfig, targetProfileId);
        addRuntimeWebhookTargetEnv(runtimeEnv, actionsConfig);
        addOptionalEnv(runtimeEnv, "AI_CURATED_PACK", resolveRuntimeCuratedPack(providerConfig));
        addRuntimeOrchestrationModeOverrides(runtimeEnv, providerConfig);
        KnowledgeRetrievalSettings.runtimeEnvironment(providerConfig, readJson(version.getPromptConfigJson())).forEach((name, value) ->
            runtimeEnv.add(new RailwayEnvVarSummary(name, value)));
        if (KnowledgeRetrievalSettings.rerankingEnabled(providerConfig)) {
            var rerankingKey = deploymentProviderSecretResolutionService.resolve(deployment.getId(), "RERANKING_API_KEY", null);
            if (rerankingKey == null || !rerankingKey.resolved() || rerankingKey.value() == null || rerankingKey.value().isBlank()
                || !"REQUIRE_OVERRIDE".equals(rerankingKey.summary().bindingMode())
                || !"DEPLOYMENT_OVERRIDE".equals(rerankingKey.summary().scopeType()) || rerankingKey.summary().fallbackUsed()) {
                throw new IllegalStateException("Configure a deployment-owned Cohere reranking key in Keys & secrets before applying.");
            }
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_RERANKING_API_KEY", "${secret:" + rerankingKey.primarySecretName() + "}"));
        }
        addRuntimeDecisionRecovery(runtimeEnv, providerConfig);
        DeploymentConversationalAutonomyConfig.environment(providerConfig)
            .forEach((key, value) -> runtimeEnv.add(new RailwayEnvVarSummary(key, value)));
        addRuntimeReadActionResolutionEnv(runtimeEnv,
            com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.runtimeCatalogue(behaviorConfig, actionsConfig), behaviorConfig);
        addRuntimeRetrievalVectorSpaceAllowlistEnv(
            runtimeEnv,
            providerConfig,
            entityConfig,
            knowledgeSourceConfig,
            marketplaceDatasetConfig
        );
        if (!customerHosted) addRuntimeIngressAuthEnv(runtimeEnv, deployment, securityConfig);
        addManagedDependencyEnvironment(runtimeEnv, dependencyEnvironment.runtime());
        if (customerIngestion.enabled()) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ENABLED",
                "true"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_DEPLOYMENT_ID",
                deployment.getId()
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_TENANT_ID",
                deployment.getTenantId()
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ALLOWED_UPSERT_ENTITY_TYPES",
                String.join(",", customerIngestion.upsertEntityTypes())
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ALLOWED_DELETE_ENTITY_TYPES",
                String.join(",", customerIngestion.deleteEntityTypes())
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_ALLOWED_WORK_STATUS_ENTITY_TYPES",
                String.join(",", customerIngestion.workStatusEntityTypes())
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_WORK_STATUS_ENABLED",
                Boolean.toString(customerIngestion.workStatusEnabled())
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_CUSTOMER_INGESTION_READINESS_ENABLED",
                Boolean.toString(customerIngestion.readinessEnabled())
            ));
        }
        if (externalHttpIntegration || conversationHandoverEnabled) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_ENABLED",
                "true"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_API_KEY_HEADER",
                "X-AIFABRIC-INTEGRATION-KEY"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_API_KEY_VALUE",
                "${secret:" + DeploymentExecutionSecretService.integrationServiceApiKeyName(deployment.getId()) + "}"
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_DEPLOYMENT_ID",
                deployment.getId()
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTH_INGRESS_INTEGRATION_SERVICE_TENANT_ID",
                deployment.getTenantId()
            ));
        }
        if (externalHttpIntegration || customerIngestion.enabled()) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_DATA_SYNC_ALLOW_TRUSTED_PLATFORM_INTERNAL_SYNC_BYPASS",
                "true"
            ));
        }
        addRuntimePublicTokenValidationEnv(runtimeEnv, securityConfig, customerHosted);
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_AUTHZ_MODE",
            ManagedDeploymentProfileCatalog.resolveAuthzMode(securityConfig)
        ));
        addCorsEnv(runtimeEnv, securityConfig);
        String runtimeAuthzBaseUrl = resolveRuntimeAuthzBaseUrl(securityConfig, connectorBaseUrl);
        addOptionalEnv(runtimeEnv, "AUTHZ_BASE_URL", runtimeAuthzBaseUrl);

        TaskClientProperties.rejectAliases(runtimeEnv);
        if (!customerHosted && StringUtils.hasText(targetProfileId)) {
            runtimeEnv.addAll(taskClients.select(deployment, version, targetProfileId, behaviorConfig, platformSecretService));
        }

        RailwayServicePlanSummary runtime = new RailwayServicePlanSummary(
            provisioningProperties.runtimeServiceNamePrefix() + "-" + deployment.getId(),
            resolveRootDirectory(provisioningProperties.runtimeDockerfilePath(), provisioningProperties.runtimeServiceRoot()),
            provisioningProperties.runtimeDockerfilePath(),
            runtimeBaseUrl,
            runtimeEnv
        );

        List<RailwayEnvVarSummary> connectorEnv = new ArrayList<>();
        connectorEnv.add(new RailwayEnvVarSummary("REST_CONNECTOR_ROUTING_CONFIG_LOCATION", artifactUrls.routing()));
        addConnectorProfileEnv(connectorEnv, providerConfig, runtimeBaseUrl, securityConfig, customerHosted);
        if (ManagedDeploymentProfileCatalog.connectorApiKeyEnabled(securityConfig)) {
            connectorEnv.add(new RailwayEnvVarSummary(
                "CONNECTOR_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.connectorInvocationApiKeyName(deployment.getId()) + "}"
            ));
        }
        connectorEnv.add(new RailwayEnvVarSummary(
            "APP_ADMIN_API_KEY",
            "${secret:" + DeploymentExecutionSecretService.connectorAdminApiKeyName(deployment.getId()) + "}"
        ));
        connectorEnv.add(new RailwayEnvVarSummary("APP_ADMIN_API_KEY_HEADER", "X-ADMIN-API-KEY"));
        if (DeskSupportTicketConfiguration.requested(actionsConfig, routingConfig)) {
            if (deskSupportTicketConfiguration == null)
                throw new IllegalStateException("Managed ticket action configuration is unavailable.");
            deskSupportTicketConfiguration.connectorEnvironment(deployment, version, targetProfileId)
                .forEach((key, value) -> connectorEnv.add(new RailwayEnvVarSummary(key, value)));
        }
        if (customerHosted) {
            for (String ref : com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedPolicy.placeholders(routingConfig, marketplaceDatasetConfig))
                connectorEnv.add(new RailwayEnvVarSummary(ref, "${" + ref + "}"));
        } else addConnectorSecretEnv(connectorEnv, routingConfig, marketplaceDatasetConfig);
        if (externalHttpIntegration || conversationHandoverEnabled) {
            String connectorDatabaseRole = integrationConnectorDatabaseRole(deployment.getId());
            connectorEnv.add(new RailwayEnvVarSummary("AI_FABRIC_RUNTIME_INTERNAL_BASE_URL", runtimeBaseUrl));
            connectorEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_INTEGRATION_SERVICE_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.integrationServiceApiKeyName(deployment.getId()) + "}"
            ));
            connectorEnv.add(new RailwayEnvVarSummary("REST_CONNECTOR_PERSISTENCE_ENABLED", "true"));
            connectorEnv.add(new RailwayEnvVarSummary("REST_CONNECTOR_PERSISTENCE_SCHEMA", "integration_connector"));
            connectorEnv.add(new RailwayEnvVarSummary("REST_CONNECTOR_DATABASE_ROLE", connectorDatabaseRole));
            connectorEnv.add(new RailwayEnvVarSummary("REST_CONNECTOR_JDBC_USERNAME", connectorDatabaseRole));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_JDBC_PASSWORD",
                "${secret:" + DeploymentExecutionSecretService.integrationConnectorDatabasePasswordName(deployment.getId()) + "}"
            ));
        }
        connectorEnv.add(new RailwayEnvVarSummary(
            "REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED",
            Boolean.toString(conversationHandoverEnabled)
        ));
        if (conversationHandoverEnabled) {
            JsonNode channel = conversationHandover.path("channel");
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_BINDING_ID",
                conversationHandover.path("channelBindingId").asText("")
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_BASE_URL",
                runtimeBaseUrl
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.integrationServiceApiKeyName(deployment.getId()) + "}"
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_RUNTIME_CALLBACK_SIGNING_SECRET",
                secretReference(channel, "runtimeCallbackSigningSecretRef", targetMaterializedDesk)
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_BASE_URL",
                channel.path("providerBaseUrl").asText("")
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_API_KEY",
                secretReference(channel, "providerApiKeySecretRef", targetMaterializedDesk)
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_CONVERSATION_CHANNEL_PROVIDER_WEBHOOK_SIGNING_SECRET",
                secretReference(channel, "providerWebhookSigningSecretRef", targetMaterializedDesk)
            ));
            if (targetMaterializedDesk) {
                // Coolify temporarily removes the route during a managed Desk restart.
                connectorEnv.add(new RailwayEnvVarSummary(
                    "REST_CONNECTOR_CONVERSATION_CHANNEL_ADDITIONAL_RETRYABLE_PROVIDER_HTTP_STATUSES", "404"
                ));
            }
        }
        if (!customerHosted) addShopifyBridgeConnectorEnv(connectorEnv, deployment);
        addCorsEnv(connectorEnv, securityConfig);
        addManagedDependencyEnvironment(connectorEnv, dependencyEnvironment.connector());
        TaskClientProperties.rejectAliases(connectorEnv);

        RailwayServicePlanSummary restConnector = new RailwayServicePlanSummary(
            provisioningProperties.connectorServiceNamePrefix() + "-" + deployment.getId(),
            resolveRootDirectory(
                provisioningProperties.connectorDockerfilePath(),
                provisioningProperties.connectorServiceRoot()
            ),
            provisioningProperties.connectorDockerfilePath(),
            connectorBaseUrl,
            connectorEnv
        );

        RailwayServicePlanSummary vectorizationRunner = customerHosted ? null : buildVectorizationRunnerPlan(deployment);
        RailwayServicePlanSummary embeddingWorker = customerHosted ? null : buildDedicatedEmbeddingWorkerPlan(deployment, providerConfig);

        boolean managedVectorProvisioningEnabled = ManagedDeploymentProfileCatalog.managedVectorProvisioningRequested(providerConfig);
        List<RailwayProvisioningStepSummary> steps = new ArrayList<>();
        steps.add(new RailwayProvisioningStepSummary(1, "publish_artifacts", "Resolve immutable config artifact URLs for the selected version."));
        steps.add(new RailwayProvisioningStepSummary(2, "preflight_verification", "Block rollout unless platform, secrets, and artifact delivery prerequisites are satisfied."));
        int nextStepOrder = 3;
        if (managedVectorProvisioningEnabled) {
            steps.add(new RailwayProvisioningStepSummary(
                nextStepOrder++,
                "ensure_vector_backend",
                "Create or reconcile managed external vector resources before runtime deployment."
            ));
        }
        steps.add(new RailwayProvisioningStepSummary(nextStepOrder++, "prepare_project", "Create or reuse the Railway project for this customer environment."));
        if (embeddingWorker != null) {
            steps.add(new RailwayProvisioningStepSummary(
                nextStepOrder++,
                "configure_embedding_worker",
                "Create or update the deployment-dedicated embedding worker and its environment variables."
            ));
        }
        steps.add(new RailwayProvisioningStepSummary(nextStepOrder++, "configure_runtime", "Create or update the runtime service root and its environment variables."));
        steps.add(new RailwayProvisioningStepSummary(nextStepOrder++, "configure_rest_connector", "Create or update the REST connector service root and its environment variables."));
        if (vectorizationRunner != null) {
            steps.add(new RailwayProvisioningStepSummary(nextStepOrder++, "configure_vectorization_runner", "Create or update the vectorization runner service root and its environment variables."));
        }
        steps.add(new RailwayProvisioningStepSummary(nextStepOrder++, "trigger_deploy", vectorizationRunner == null
            ? "Commit staged changes or trigger Railway deployment/redeploy for runtime and REST connector."
            : embeddingWorker == null
                ? "Commit staged changes or trigger Railway deployment/redeploy for runtime and REST connector."
                : "Commit staged changes or trigger Railway deployment/redeploy for embedding worker, runtime, REST connector, and optional vectorization runner."));
        steps.add(new RailwayProvisioningStepSummary(nextStepOrder++, "wait_for_active", "Wait for Railway deployment states to become active."));
        steps.add(new RailwayProvisioningStepSummary(nextStepOrder, "run_verification", "Run post-deploy verification against runtime and runtime-backed connector operational endpoints."));

        return new RailwayProvisioningPlanSummary(
            deployment.getId(),
            deployment.getName(),
            deployment.getEnvironmentName(),
            deployment.getTemplateId(),
            version.getId(),
            version.getVersionLabel(),
            version.getConfigHash(),
            provisioningProperties.mode(),
            buildProjectName(deployment),
            sourceRepository,
            sourceBranch,
            provisioningProperties.workspaceId().isBlank() ? null : provisioningProperties.workspaceId(),
            artifactServiceSignedStrategy(),
            artifactUrls,
            new RailwayProvisioningServicesSummary(runtime, restConnector, vectorizationRunner, embeddingWorker),
            steps
        );
    }

    private void addManagedDependencyEnvironment(List<RailwayEnvVarSummary> environment,
                                                  java.util.Map<String, String> additions) {
        java.util.Set<String> existing = environment.stream().map(RailwayEnvVarSummary::key)
            .collect(java.util.stream.Collectors.toSet());
        (additions == null ? java.util.Map.<String, String>of() : additions).forEach((key, value) -> {
            if (!existing.add(key)) {
                throw new IllegalStateException("Managed dependency environment conflicts with reviewed runtime configuration: " + key);
            }
            environment.add(new RailwayEnvVarSummary(key, value));
        });
        var reference = java.util.regex.Pattern.compile("\\$\\{(MANAGED_[A-Z0-9_]{1,119})}");
        for (var variable : environment) {
            if (variable.value() == null) continue;
            var matcher = reference.matcher(variable.value());
            while (matcher.find()) {
                if (!existing.contains(matcher.group(1))) {
                    throw new IllegalStateException("DEPENDENCY_RUNTIME_BINDING_MISSING:" + matcher.group(1));
                }
            }
        }
    }

    private String artifactServiceSignedStrategy() {
        return deliveryProperties.signedArtifactsEnabled()
            ? "SIGNED_REMOTE_CONFIG_BUNDLES"
            : "REMOTE_CONFIG_BUNDLES";
    }

    private String normalizeName(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("-{2,}", "-")
            .replaceAll("(^-|-$)", "");
    }

    private String buildProjectName(DeploymentEntity deployment) {
        String environment = fallbackName(normalizeName(deployment.getEnvironmentName()), "dev");
        String deploymentSlug = fallbackName(normalizeName(deployment.getName()), "deployment");
        String idSuffix = fallbackName(
            normalizeName(shortDeploymentId(deployment.getId())),
            "default"
        );
        String suffix = environment + "-" + idSuffix;
        int maxLength = provisioningProperties.projectNameMaxLength();
        int maxBaseLength = Math.max(1, maxLength - suffix.length() - 1);
        String truncatedBase = trimHyphenated(deploymentSlug.substring(0, Math.min(deploymentSlug.length(), maxBaseLength)));
        if (truncatedBase.isBlank()) {
            truncatedBase = "deployment";
            if (truncatedBase.length() > maxBaseLength) {
                truncatedBase = truncatedBase.substring(0, maxBaseLength);
            }
            truncatedBase = trimHyphenated(truncatedBase);
        }
        String projectName = trimHyphenated(truncatedBase + "-" + suffix);
        if (projectName.length() > maxLength) {
            projectName = trimHyphenated(projectName.substring(0, maxLength));
        }
        return fallbackName(projectName, "deployment-" + idSuffix);
    }

    private String shortDeploymentId(String deploymentId) {
        String normalized = normalizeName(deploymentId);
        if (normalized.startsWith("dep-")) {
            normalized = normalized.substring(4);
        }
        return normalized.length() <= 8 ? normalized : normalized.substring(0, 8);
    }

    private String fallbackName(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private String trimHyphenated(String value) {
        return value == null ? "" : value.replaceAll("(^-|-$)", "");
    }

    private JsonNode readJson(String value) {
        try {
            return value == null || value.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse deployment version config JSON.", ex);
        }
    }

    private String text(JsonNode node, String field) {
        if (node == null) {
            return "";
        }
        return node.path(field).asText("").trim();
    }

    private void addShopifyBridgeConnectorEnv(List<RailwayEnvVarSummary> connectorEnv, DeploymentEntity deployment) {
        if (connectorEnv == null) {
            return;
        }
        String bridgeSecretName = resolveShopifyBridgeSecretName(deployment);
        if (!hasText(bridgeSecretName)) {
            return;
        }
        connectorEnv.add(new RailwayEnvVarSummary(
            SHOPIFY_BRIDGE_SHARED_SECRET_ENV,
            "${secret:" + bridgeSecretName + "}"
        ));
    }

    private String resolveShopifyBridgeSecretName(DeploymentEntity deployment) {
        if (deployment == null
            || shopifyStoreConnectionRepository == null
            || platformManagedProductServiceRepository == null) {
            return null;
        }
        ShopifyStoreConnectionEntity store = shopifyStoreConnectionRepository.findByDeploymentId(deployment.getId()).orElse(null);
        if (store == null || !hasText(store.getProductServiceId())) {
            return null;
        }
        PlatformManagedProductServiceEntity productService =
            platformManagedProductServiceRepository.findById(store.getProductServiceId()).orElse(null);
        if (productService == null || !hasText(productService.getSecretName())) {
            return null;
        }
        if (!"SHOPIFY_BRIDGE_SERVICE".equalsIgnoreCase(productService.getServiceKind())) {
            return null;
        }
        return productService.getSecretName().trim();
    }

    private void addRuntimeProviderEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                       DeploymentEntity deployment,
                                       JsonNode providerConfig,
                                       JsonNode entityConfig) {
        String llmProvider = ManagedDeploymentProfileCatalog.resolveLlmProvider(providerConfig);
        String embeddingProvider = ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerConfig);
        String vectorStrategy = ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerConfig);
        int vectorDimensions = resolveVectorDimensions(entityConfig, embeddingProvider, vectorStrategy);

        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_LLM_PROVIDER", llmProvider));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_EMBEDDING_PROVIDER", embeddingProvider));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_VECTOR_DB_TYPE", vectorStrategy));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_SERVICE_FEATURES_ENABLE_GENERATION", "true"));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS", "true"));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_ENABLE_FALLBACK",
            Boolean.toString(ManagedDeploymentProfileCatalog.providerEnableFallback(providerConfig))
        ));

        boolean usesOpenAi = ManagedDeploymentProfileCatalog.usesOpenAi(providerConfig);
        runtimeEnv.add(new RailwayEnvVarSummary("OPENAI_ENABLED", Boolean.toString(usesOpenAi)));
        if (usesOpenAi) {
            addOpenAiEnv(runtimeEnv, deployment, providerConfig, llmProvider, embeddingProvider, vectorDimensions);
        }

        addAnthropicEnv(runtimeEnv, deployment, providerConfig, llmProvider);
        addAzureEnv(runtimeEnv, deployment, providerConfig, llmProvider, embeddingProvider);
        addCohereEnv(runtimeEnv, deployment, providerConfig, llmProvider, embeddingProvider);
        addGeminiEnv(runtimeEnv, deployment, providerConfig, llmProvider, embeddingProvider, vectorDimensions);
        addPurposeSpecificLlmEnv(runtimeEnv, deployment, providerConfig, false);
        addOnnxEnv(runtimeEnv, providerConfig, embeddingProvider);
        addVectorBackendEnv(runtimeEnv, deployment, providerConfig, vectorStrategy, vectorDimensions);
    }

    private void addDocumentKnowledgeEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                         DeploymentEntity deployment,
                                         JsonNode marketplaceDatasetConfig,
                                         String targetProfileId, boolean customerHosted) {
        if (marketplaceDatasetConfig == null || !marketplaceDatasetConfig.path("datasets").isArray()) {
            return;
        }
        List<JsonNode> documentDatasets = new ArrayList<>();
        for (JsonNode dataset : marketplaceDatasetConfig.path("datasets")) {
            if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText(""))) {
                documentDatasets.add(dataset);
            }
        }
        if (documentDatasets.isEmpty()) {
            return;
        }
        if (!customerHosted && deploymentProviderResourceHandleRepository == null) {
            throw new IllegalStateException("Document storage resource bindings are unavailable.");
        }

        JsonNode first = documentDatasets.getFirst();
        JsonNode sourceConnector = first.path("sourceConnector");
        String bindingRef = requireDocumentValue(sourceConnector, "bindingRef");
        String connectorType = requireDocumentValue(sourceConnector, "connectorType").toUpperCase(Locale.ROOT);
        JsonNode policy = first.path("documentPolicy");
        LinkedHashSet<String> datasetIds = new LinkedHashSet<>();
        ObjectNode datasetHandleRefs = objectMapper.createObjectNode();
        for (JsonNode dataset : documentDatasets) {
            String datasetId = requireDocumentValue(dataset, "datasetId");
            datasetIds.add(datasetId);
            datasetHandleRefs.put(datasetId, requireDocumentValue(dataset, "handleRef"));
            if (!bindingRef.equals(dataset.path("sourceConnector").path("bindingRef").asText(""))
                || !connectorType.equalsIgnoreCase(dataset.path("sourceConnector").path("connectorType").asText(""))
                || !Objects.equals(policy, dataset.path("documentPolicy"))) {
                throw new IllegalStateException(
                    "All document datasets in one runtime must use the same source binding, connector type, and policy."
                );
            }
        }

        DeploymentProviderResourceHandleEntity binding = customerHosted ? null : new DeploymentDocumentBindingResolver(
            deploymentProviderResourceHandleRepository, null, objectMapper
        ).resolve(deployment.getId(), targetProfileId, bindingRef);
        JsonNode safeBinding = customerHosted ? objectMapper.createObjectNode().put("connectorType", connectorType) : readJson(binding.getMetadataJson());
        if (!connectorType.equalsIgnoreCase(safeBinding.path("connectorType").asText(""))) {
            throw new IllegalStateException("Document storage connector type does not match its binding.");
        }

        String secretKey = customerHosted ? "CUSTOMER_DOCUMENTS" : DeploymentDocumentStorageBindingService.secretKey(
            deployment.getId(),
            binding.getTargetProfileId()
        );
        runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_ENABLED", "true"));
        runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_ENTITY_TYPE", "document"));
        runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_ALLOWED_DATASET_IDS", String.join(",", datasetIds)));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DOCUMENTS_DATASET_HANDLE_REFS_JSON",
            writeJson(datasetHandleRefs)
        ));
        runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", connectorType));
        runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_BINDING_REF", customerHosted ? bindingRef : binding.getId()));

        addDocumentPolicyEnv(runtimeEnv, policy);
        if (customerHosted) {
            if (DeploymentDocumentStorageBindingService.S3_CONNECTOR.equals(connectorType)) {
                for (String suffix : List.of("ENDPOINT", "REGION", "BUCKET", "ACCESS_KEY", "SECRET_KEY", "ALLOWED_ENDPOINT_HOST"))
                    runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_" + suffix, "${CUSTOMER_DOCUMENTS_S3_" + suffix + "}"));
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_PREFIX", "${CUSTOMER_DOCUMENTS_S3_PREFIX}"));
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_SESSION_TOKEN", "${CUSTOMER_DOCUMENTS_S3_SESSION_TOKEN}"));
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_PATH_STYLE_ACCESS", "${CUSTOMER_DOCUMENTS_S3_PATH_STYLE_ACCESS}"));
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_OBJECT_VERSIONING_AVAILABLE", "${CUSTOMER_DOCUMENTS_S3_OBJECT_VERSIONING_AVAILABLE}"));
            } else if (DeploymentDocumentStorageBindingService.MOUNTED_CONNECTOR.equals(connectorType)) {
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_MOUNTED_ROOT", "/customer-documents"));
            } else throw new RailwayProvisioningConfigurationException("CUSTOMER_HOSTED_DOCUMENT_CONNECTOR_NOT_SUPPORTED");
            return;
        }
        if (DeploymentDocumentStorageBindingService.S3_CONNECTOR.equals(connectorType)) {
            requireDocumentSecret(secretKey + "_ENDPOINT");
            requireDocumentSecret(secretKey + "_REGION");
            requireDocumentSecret(secretKey + "_BUCKET");
            boolean roleReader="AWS_ROLE_BROKER".equals(safeBinding.path("credentialsMode").asText());
            if(!roleReader){requireDocumentSecret(secretKey + "_ACCESS_KEY");requireDocumentSecret(secretKey + "_SECRET_KEY");}
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_ENDPOINT", "${secret:" + secretKey + "_ENDPOINT}"));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_REGION", "${secret:" + secretKey + "_REGION}"));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_BUCKET", "${secret:" + secretKey + "_BUCKET}"));
            if (platformSecretService.isSecretPresent(secretKey + "_PREFIX")) {
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_PREFIX", "${secret:" + secretKey + "_PREFIX}"));
            }
            if(roleReader){
                requireDocumentSecret(secretKey+"_READER_URL");requireDocumentSecret(secretKey+"_READER_TOKEN");
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_READER_URL","${secret:"+secretKey+"_READER_URL}"));
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_READER_TOKEN","${secret:"+secretKey+"_READER_TOKEN}"));
            }else{
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_ACCESS_KEY", "${secret:" + secretKey + "_ACCESS_KEY}"));
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_SECRET_KEY", "${secret:" + secretKey + "_SECRET_KEY}"));
            }
            if (!roleReader && platformSecretService.isSecretPresent(secretKey + "_SESSION_TOKEN")) {
                runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_SESSION_TOKEN", "${secret:" + secretKey + "_SESSION_TOKEN}"));
            }
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_DOCUMENTS_S3_PATH_STYLE_ACCESS",
                Boolean.toString(safeBinding.path("pathStyleAccess").asBoolean(true))
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_DOCUMENTS_S3_OBJECT_VERSIONING_AVAILABLE",
                Boolean.toString(safeBinding.path("objectVersioningAvailable").asBoolean(false))
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_DOCUMENTS_S3_ALLOW_INSECURE_ENDPOINT",
                Boolean.toString(safeBinding.path("allowInsecureEndpoint").asBoolean(false))
            ));
            String endpointHost = safeBinding.path("endpointHost").asText("").trim();
            if (endpointHost.isEmpty()) {
                throw new IllegalStateException("Document storage endpoint host is missing from its binding.");
            }
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_S3_ALLOWED_ENDPOINT_HOST", endpointHost));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_DOCUMENTS_S3_ALLOW_PRIVATE_ENDPOINT",
                Boolean.toString(safeBinding.path("privateEndpointApproved").asBoolean(false))
            ));
        } else if (DeploymentDocumentStorageBindingService.MOUNTED_CONNECTOR.equals(connectorType)) {
            requireDocumentSecret(secretKey + "_MOUNTED_ROOT");
            runtimeEnv.add(new RailwayEnvVarSummary(
                "LOOMAI_DOCUMENTS_MOUNTED_ROOT",
                "${secret:" + secretKey + "_MOUNTED_ROOT}"
            ));
        } else {
            throw new IllegalStateException("Unsupported document storage connector type: " + connectorType);
        }
    }

    private void addDocumentPolicyEnv(List<RailwayEnvVarSummary> runtimeEnv, JsonNode policy) {
        if (policy == null || !policy.isObject()) {
            throw new IllegalStateException("Document policy is missing from immutable deployment configuration.");
        }
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "maxSourceBytes", "LOOMAI_DOCUMENTS_MAX_SOURCE_BYTES");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "maxSources", "LOOMAI_DOCUMENTS_MAX_SOURCES");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "maxTotalIndexedBytes", "LOOMAI_DOCUMENTS_MAX_TOTAL_INDEXED_BYTES");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "maxChunksPerSource", "LOOMAI_DOCUMENTS_MAX_CHUNKS_PER_SOURCE");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "maxChunkCharacters", "LOOMAI_DOCUMENTS_MAX_CHUNK_CHARACTERS");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "maxTotalCharacters", "LOOMAI_DOCUMENTS_MAX_TOTAL_CHARACTERS");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "previewMaxChunks", "LOOMAI_DOCUMENTS_PREVIEW_MAX_CHUNKS");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "previewMaxCharactersPerChunk", "LOOMAI_DOCUMENTS_PREVIEW_MAX_CHARACTERS");
        addDocumentRetentionDaysEnv(runtimeEnv, policy, "evidenceRetentionDays", "LOOMAI_DOCUMENTS_EVIDENCE_RETENTION");
        addDocumentRetentionDaysEnv(runtimeEnv, policy, "commandRetentionDays", "LOOMAI_DOCUMENTS_COMMAND_RETENTION");
        addRequiredDocumentPolicyEnv(runtimeEnv, policy, "retentionBatchSize", "LOOMAI_DOCUMENTS_RETENTION_BATCH_SIZE");
        addDocumentArrayEnv(runtimeEnv, policy, "allowedExtensions", "LOOMAI_DOCUMENTS_ALLOWED_EXTENSIONS");
        addDocumentArrayEnv(runtimeEnv, policy, "allowedMediaTypes", "LOOMAI_DOCUMENTS_ALLOWED_MEDIA_TYPES");
        addDocumentArrayEnv(runtimeEnv, policy, "jsonContentKeys", "LOOMAI_DOCUMENTS_JSON_CONTENT_KEYS");
        addDocumentArrayEnv(runtimeEnv, policy, "allowedMetadataKeys", "LOOMAI_DOCUMENTS_ALLOWED_METADATA_KEYS");
        runtimeEnv.add(new RailwayEnvVarSummary(
            "LOOMAI_DOCUMENTS_TRUSTED_AUTO_INDEXING_ALLOWED",
            Boolean.toString(policy.path("trustedAutoIndexingAllowed").asBoolean(false))
        ));
    }

    private void addRequiredDocumentPolicyEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                              JsonNode policy,
                                              String field,
                                              String envName) {
        JsonNode value = policy.path(field);
        if (!value.isIntegralNumber() || value.asLong() <= 0) {
            throw new IllegalStateException("Document policy is missing a positive " + field + ".");
        }
        runtimeEnv.add(new RailwayEnvVarSummary(envName, Long.toString(value.asLong())));
    }

    private void addDocumentRetentionDaysEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                             JsonNode policy,
                                             String field,
                                             String envName) {
        JsonNode value = policy.path(field);
        if (!value.isIntegralNumber() || value.asLong() <= 0 || value.asLong() > 3_650) {
            throw new IllegalStateException("Document policy is missing a bounded positive " + field + ".");
        }
        runtimeEnv.add(new RailwayEnvVarSummary(envName, "P" + value.asLong() + "D"));
    }

    private void addDocumentArrayEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                     JsonNode policy,
                                     String field,
                                     String envName) {
        JsonNode values = policy.path(field);
        if (!values.isArray() || values.isEmpty()) {
            return;
        }
        List<String> normalized = new ArrayList<>();
        values.forEach(value -> {
            if (StringUtils.hasText(value.asText(""))) {
                normalized.add(value.asText().trim());
            }
        });
        addOptionalEnv(runtimeEnv, envName, String.join(",", normalized));
    }

    private void requireDocumentSecret(String name) {
        if (!platformSecretService.isSecretPresent(name)) {
            throw new IllegalStateException("Document storage binding secret is missing: " + name);
        }
    }

    private String requireDocumentValue(JsonNode node, String field) {
        String value = text(node, field);
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException("Document deployment configuration is missing " + field + ".");
        }
        return value;
    }

    private String resolveRuntimeCuratedPack(JsonNode providerConfig) {
        String explicit = text(providerConfig, "curatedPackId");
        if (StringUtils.hasText(explicit)) {
            return explicit;
        }
        String curatedModuleId = text(providerConfig, "curatedModuleId");
        if (!StringUtils.hasText(curatedModuleId)) {
            return null;
        }
        String normalized = curatedModuleId.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "default", "commerce", "support" -> normalized;
            default -> null;
        };
    }

    private void addRuntimeReadActionResolutionEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                                   JsonNode actionsConfig,
                                                   JsonNode behaviorConfig) {
        LinkedHashSet<String> eligibleActions = new LinkedHashSet<>();
        for (JsonNode action : actionsConfig == null ? objectMapper.createArrayNode() : actionsConfig.path("actions")) {
            if (action == null
                || !action.path("groundingEligible").asBoolean(false)
                || !action.path("readActionResolutionEligible").asBoolean(false)) {
                continue;
            }
            String accessMode = text(action, "accessMode");
            if (!"READ".equalsIgnoreCase(accessMode) && !"READ_ONLY".equalsIgnoreCase(accessMode)) {
                continue;
            }
            String actionName = text(action, "name");
            if (StringUtils.hasText(actionName)) {
                eligibleActions.add(actionName.trim());
            }
        }
        if (SpecialistAssistanceCompiler.enabled(behaviorConfig)) {
            eligibleActions.add(SpecialistAssistanceCompiler.ACTION);
        }
        if (eligibleActions.isEmpty()) {
            return;
        }
        addOptionalEnv(
            runtimeEnv,
            "LOOMAI_RUNTIME_READ_ACTION_RESOLUTION_ALLOWED_ACTIONS",
            String.join(",", eligibleActions.stream().sorted().toList())
        );
    }

    private void addRuntimeOrchestrationModeOverrides(List<RailwayEnvVarSummary> runtimeEnv,
                                                       JsonNode providerConfig) {
        JsonNode executor = providerConfig == null
            ? null
            : providerConfig.path("orchestrationModeOverrides")
                .path("executor");
        if (executor == null || !executor.isObject()) {
            return;
        }
        JsonNode vectorSpaceSelectionRequired = executor.path("vectorSpaceSelectionRequired");
        if (vectorSpaceSelectionRequired.isBoolean()) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_ORCHESTRATION_MODES_EXECUTOR_VECTOR_SPACE_SELECTION_REQUIRED",
                Boolean.toString(vectorSpaceSelectionRequired.asBoolean())
            ));
        }
        JsonNode knowledgeBaseOverviewEnabled = executor.path("knowledgeBaseOverviewEnabled");
        if (knowledgeBaseOverviewEnabled.isBoolean()) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_ORCHESTRATION_MODES_EXECUTOR_KNOWLEDGE_BASE_OVERVIEW_ENABLED",
                Boolean.toString(knowledgeBaseOverviewEnabled.asBoolean())
            ));
        }
        JsonNode rag = executor.path("rag");
        if (rag.isObject()) {
            JsonNode fanoutEnabled = rag.path("fanoutEnabled");
            if (fanoutEnabled.isBoolean()) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "AI_ORCHESTRATION_MODES_EXECUTOR_RAG_FANOUT_ENABLED",
                    Boolean.toString(fanoutEnabled.asBoolean())
                ));
            }
            JsonNode maxSpaces = rag.path("maxSpaces");
            if (maxSpaces.isIntegralNumber() && maxSpaces.canConvertToInt()
                && maxSpaces.intValue() >= 1 && maxSpaces.intValue() <= 12) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "AI_ORCHESTRATION_MODES_EXECUTOR_RAG_MAX_SPACES",
                    Integer.toString(maxSpaces.intValue())
                ));
            }
        }
        JsonNode readAction = executor.path("readActionResolution");
        if (readAction != null && readAction.isObject()) {
            addOptionalEnv(
                runtimeEnv,
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_PLANNING_MODE",
                text(readAction, "planningMode").toUpperCase(Locale.ROOT)
            );
            JsonNode maxIterations = readAction.path("maxIterations");
            if (maxIterations.isIntegralNumber()) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_MAX_ITERATIONS",
                    Integer.toString(maxIterations.asInt())
                ));
            }
            addReadActionResolutionBudgetEnv(runtimeEnv, readAction, "maxPlannerContextChars",
                "MAX_PLANNER_CONTEXT_CHARS", Integer.MAX_VALUE);
            addReadActionResolutionBudgetEnv(runtimeEnv, readAction, "maxActionEvidenceCharsPerAction",
                "MAX_ACTION_EVIDENCE_CHARS_PER_ACTION", Integer.MAX_VALUE);
            addReadActionResolutionBudgetEnv(runtimeEnv, readAction, "maxActionEvidenceItems",
                "MAX_ACTION_EVIDENCE_ITEMS", 100);
            addOptionalEnv(
                runtimeEnv,
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_RAG_COOPERATION_MODE",
                text(readAction, "ragCooperationMode").toUpperCase(Locale.ROOT)
            );
        }

        JsonNode semanticRecovery = executor.path("semanticRecovery");
        if (semanticRecovery != null && semanticRecovery.isObject()) {
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "extractionFailure", "EXTRACTION_FAILURE");
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "missingTarget", "MISSING_TARGET");
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "missingVectorSpace", "MISSING_VECTOR_SPACE");
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "invalidVectorSpace", "INVALID_VECTOR_SPACE");
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "unknownAction", "UNKNOWN_ACTION");
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "actionDomainMismatch", "ACTION_DOMAIN_MISMATCH");
            addSemanticRecoveryEnv(runtimeEnv, semanticRecovery, "advancedNoEvidence", "ADVANCED_NO_EVIDENCE");
        }
    }

    private void addRuntimeDecisionRecovery(List<RailwayEnvVarSummary> runtimeEnv, JsonNode providerConfig) {
        JsonNode recovery = providerConfig.path("decisionRecovery");
        if (!recovery.isObject()) return;
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ORCHESTRATION_DECISION_RECOVERY_ENABLED", "true"));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ORCHESTRATION_DECISION_RECOVERY_FINAL_CONTEXT_ANSWER_ENABLED", "true"));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ORCHESTRATION_DECISION_RECOVERY_MAX_REPAIR_ROUNDS",
            Integer.toString(recovery.path("maxRepairRounds").asInt(3))));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ORCHESTRATION_DECISION_RECOVERY_REPAIR_ADMISSION_TIMEOUT_MS",
            Integer.toString(recovery.path("repairAdmissionTimeoutMs").asInt(30000))));
    }

    private void addReadActionResolutionBudgetEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                                  JsonNode readAction,
                                                  String field,
                                                  String envSuffix,
                                                  int maximum) {
        JsonNode value = readAction.path(field);
        if (value.isIntegralNumber() && value.canConvertToInt()
            && value.intValue() >= 1 && value.intValue() <= maximum) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_ORCHESTRATION_MODES_EXECUTOR_READ_ACTION_RESOLUTION_" + envSuffix,
                Integer.toString(value.intValue())
            ));
        }
    }

    private void addSemanticRecoveryEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                        JsonNode semanticRecovery,
                                        String field,
                                        String envSuffix) {
        addOptionalEnv(
            runtimeEnv,
            "AI_ORCHESTRATION_MODES_EXECUTOR_SEMANTIC_RECOVERY_" + envSuffix,
            text(semanticRecovery, field).toUpperCase(Locale.ROOT)
        );
    }

    private void addRuntimeRetrievalVectorSpaceAllowlistEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                                            JsonNode providerConfig,
                                                            JsonNode entityConfig,
                                                            JsonNode knowledgeSourceConfig,
                                                            JsonNode marketplaceDatasetConfig) {
        Set<String> vectorSpaces = new TreeSet<>();
        JsonNode entities = entityConfig == null ? null : entityConfig.path("ai-entities");
        if (entities != null && entities.isObject()) {
            entities.fieldNames().forEachRemaining(name -> addVectorSpace(vectorSpaces, name));
        }
        JsonNode sources = knowledgeSourceConfig == null ? null : knowledgeSourceConfig.path("sources");
        if (sources != null && sources.isArray()) {
            for (JsonNode source : sources) {
                if (source.path("enabled").isBoolean() && !source.path("enabled").asBoolean()) {
                    continue;
                }
                addVectorSpace(vectorSpaces, text(source, "entityType"));
            }
        }
        JsonNode datasets = marketplaceDatasetConfig == null ? null : marketplaceDatasetConfig.path("datasets");
        if (datasets != null && datasets.isArray()) {
            for (JsonNode dataset : datasets) {
                addVectorSpace(vectorSpaces, text(dataset, "entityType"));
                JsonNode httpSource = dataset.path("syncConnector").path("httpSource");
                addVectorSpace(vectorSpaces, text(httpSource, "vectorSpace"));
                addVectorSpace(vectorSpaces, text(httpSource, "entityType"));
            }
        }
        // Recovery may use only explicitly configured sources, never every registered space.
        if (vectorSpaces.isEmpty() && providerConfig != null
            && "BOUNDED_ALLOWED_FAN_OUT".equalsIgnoreCase(text(
                providerConfig.path("orchestrationModeOverrides").path("executor").path("semanticRecovery"),
                "missingVectorSpace"
            ))) {
            throw new IllegalStateException("BOUNDED_FAN_OUT_REQUIRES_CONFIGURED_RETRIEVAL_SOURCES");
        }
        if (!vectorSpaces.isEmpty()) {
            addOptionalEnv(
                runtimeEnv,
                "LOOMAI_RUNTIME_RETRIEVAL_VECTOR_SPACES_ALLOWLIST",
                String.join(",", vectorSpaces)
            );
        }
    }

    private void addVectorSpace(Set<String> vectorSpaces, String value) {
        if (vectorSpaces != null && StringUtils.hasText(value)) {
            vectorSpaces.add(value.trim());
        }
    }

    private int resolveVectorDimensions(JsonNode entityConfig, String embeddingProvider, String vectorStrategy) {
        int configured = entityConfig.path("ai-config").path("vector-dimensions").asInt(0);
        if (configured > 0) {
            return configured;
        }
        return ManagedDeploymentProfileCatalog.defaultVectorDimensions(embeddingProvider, vectorStrategy);
    }

    private void addOpenAiEnv(List<RailwayEnvVarSummary> runtimeEnv,
                              DeploymentEntity deployment,
                              JsonNode providerConfig,
                              String llmProvider,
                              String embeddingProvider,
                              int vectorDimensions) {
        addOpenAiEnv(runtimeEnv, deployment, providerConfig, llmProvider, embeddingProvider, vectorDimensions, false);
    }

    private void addOpenAiEnv(List<RailwayEnvVarSummary> runtimeEnv, DeploymentEntity deployment,
            JsonNode providerConfig, String llmProvider, String embeddingProvider, int vectorDimensions, boolean customerHosted) {
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_OPENAI_ENABLED", "true"));
        if (customerHosted) runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_OPENAI_API_KEY", "${OPENAI_API_KEY}"));
        else addResolvedSingleSecretEnv(
            runtimeEnv,
            deployment,
            "OPENAI_API_KEY",
            preferredLlmProviderSecretRef(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_OPENAI),
            "OPENAI_API_KEY",
            "AI_PROVIDERS_OPENAI_API_KEY"
        );
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_OPENAI_BASE_URL", ManagedDeploymentProfileCatalog.openAiBaseUrl(providerConfig));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_OPENAI_VALIDATE_ON_STARTUP",
            Boolean.toString(ManagedDeploymentProfileCatalog.openAiValidateOnStartup(providerConfig))
        ));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_OPENAI_MAX_TOKENS", ManagedDeploymentProfileCatalog.openAiMaxTokens(providerConfig));
        addOptionalDoubleEnv(runtimeEnv, "AI_PROVIDERS_OPENAI_TEMPERATURE", ManagedDeploymentProfileCatalog.openAiTemperature(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_OPENAI_TIMEOUT", ManagedDeploymentProfileCatalog.openAiTimeout(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_OPENAI_PRIORITY", ManagedDeploymentProfileCatalog.openAiPriority(providerConfig));
        if (ManagedDeploymentProfileCatalog.usesLlmProvider(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_OPENAI)) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_OPENAI_MODEL",
                ManagedDeploymentProfileCatalog.openAiModel(providerConfig)
            ));
            if (ManagedDeploymentProfileCatalog.LLM_PROVIDER_OPENAI.equals(llmProvider)) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "OPENAI_MODEL",
                    ManagedDeploymentProfileCatalog.openAiModel(providerConfig)
                ));
            }
        }
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_OPENAI.equals(embeddingProvider)) {
            int effectiveDimensions = ManagedDeploymentProfileCatalog.effectiveOpenAiEmbeddingDimensions(
                providerConfig,
                vectorDimensions
            );
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_OPENAI_EMBEDDING_BASE_URL", ManagedDeploymentProfileCatalog.openAiEmbeddingBaseUrl(providerConfig));
            if (customerHosted) runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_OPENAI_EMBEDDING_API_KEY", "${OPENAI_API_KEY}"));
            else addResolvedSingleSecretEnv(
                runtimeEnv,
                deployment,
                "OPENAI_API_KEY",
                ManagedDeploymentProfileCatalog.embeddingApiKeySecretRef(providerConfig),
                "AI_PROVIDERS_OPENAI_EMBEDDING_API_KEY"
            );
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_OPENAI_EMBEDDING_MODEL",
                ManagedDeploymentProfileCatalog.openAiEmbeddingModel(providerConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_OPENAI_EMBEDDING_DIMENSIONS",
                Integer.toString(effectiveDimensions)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "OPENAI_EMBEDDING_MODEL",
                ManagedDeploymentProfileCatalog.openAiEmbeddingModel(providerConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary("OPENAI_EMBEDDING_DIMENSIONS", Integer.toString(effectiveDimensions)));
        }
    }

    private void addAnthropicEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                 DeploymentEntity deployment,
                                 JsonNode providerConfig,
                                 String llmProvider) {
        if (!ManagedDeploymentProfileCatalog.usesAnthropic(providerConfig)) {
            return;
        }
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_ANTHROPIC_ENABLED", "true"));
        addResolvedSingleSecretEnv(
            runtimeEnv,
            deployment,
            "ANTHROPIC_API_KEY",
            preferredLlmProviderSecretRef(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_ANTHROPIC),
            "AI_PROVIDERS_ANTHROPIC_API_KEY"
        );
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ANTHROPIC_BASE_URL", ManagedDeploymentProfileCatalog.anthropicBaseUrl(providerConfig));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_ANTHROPIC_MODEL",
            ManagedDeploymentProfileCatalog.anthropicModel(providerConfig)
        ));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_ANTHROPIC_MAX_TOKENS", ManagedDeploymentProfileCatalog.anthropicMaxTokens(providerConfig));
        addOptionalDoubleEnv(runtimeEnv, "AI_PROVIDERS_ANTHROPIC_TEMPERATURE", ManagedDeploymentProfileCatalog.anthropicTemperature(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_ANTHROPIC_TIMEOUT", ManagedDeploymentProfileCatalog.anthropicTimeout(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_ANTHROPIC_PRIORITY", ManagedDeploymentProfileCatalog.anthropicPriority(providerConfig));
    }

    private void addAzureEnv(List<RailwayEnvVarSummary> runtimeEnv,
                             DeploymentEntity deployment,
                             JsonNode providerConfig,
                             String llmProvider,
                             String embeddingProvider) {
        if (!ManagedDeploymentProfileCatalog.usesAzure(providerConfig)) {
            return;
        }
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_AZURE_ENABLED", "true"));
        addResolvedSingleSecretEnv(
            runtimeEnv,
            deployment,
            "AZURE_OPENAI_API_KEY",
            preferredLlmProviderSecretRef(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_AZURE),
            "AI_PROVIDERS_AZURE_API_KEY"
        );
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_AZURE_ENDPOINT", ManagedDeploymentProfileCatalog.azureEndpoint(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_AZURE_API_VERSION", ManagedDeploymentProfileCatalog.azureApiVersion(providerConfig));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_AZURE_VALIDATE_ON_STARTUP",
            Boolean.toString(ManagedDeploymentProfileCatalog.azureValidateOnStartup(providerConfig))
        ));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_AZURE_TIMEOUT", ManagedDeploymentProfileCatalog.azureTimeout(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_AZURE_PRIORITY", ManagedDeploymentProfileCatalog.azurePriority(providerConfig));
        if (ManagedDeploymentProfileCatalog.usesLlmProvider(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_AZURE)) {
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_AZURE_DEPLOYMENT_NAME", ManagedDeploymentProfileCatalog.azureDeploymentName(providerConfig));
        }
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_AZURE.equals(embeddingProvider)) {
            addOptionalEnv(
                runtimeEnv,
                "AI_PROVIDERS_AZURE_EMBEDDING_DEPLOYMENT_NAME",
                ManagedDeploymentProfileCatalog.azureEmbeddingDeploymentName(providerConfig)
            );
            addOptionalEnv(
                runtimeEnv,
                "AI_PROVIDERS_AZURE_EMBEDDING_ENDPOINT",
                ManagedDeploymentProfileCatalog.azureEmbeddingEndpoint(providerConfig)
            );
            addOptionalEnv(
                runtimeEnv,
                "AI_PROVIDERS_AZURE_EMBEDDING_API_VERSION",
                ManagedDeploymentProfileCatalog.azureEmbeddingApiVersion(providerConfig)
            );
            addResolvedSingleSecretEnv(
                runtimeEnv,
                deployment,
                "AZURE_OPENAI_API_KEY",
                ManagedDeploymentProfileCatalog.embeddingApiKeySecretRef(providerConfig),
                "AI_PROVIDERS_AZURE_EMBEDDING_API_KEY"
            );
        }
    }

    private void addCohereEnv(List<RailwayEnvVarSummary> runtimeEnv,
                              DeploymentEntity deployment,
                              JsonNode providerConfig,
                              String llmProvider,
                              String embeddingProvider) {
        if (!ManagedDeploymentProfileCatalog.usesCohere(providerConfig)) {
            return;
        }
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_COHERE_ENABLED", "true"));
        addResolvedSingleSecretEnv(
            runtimeEnv,
            deployment,
            "COHERE_API_KEY",
            preferredLlmProviderSecretRef(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_COHERE),
            "AI_PROVIDERS_COHERE_API_KEY"
        );
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_COHERE_BASE_URL", ManagedDeploymentProfileCatalog.cohereBaseUrl(providerConfig));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_COHERE_VALIDATE_ON_STARTUP",
            Boolean.toString(ManagedDeploymentProfileCatalog.cohereValidateOnStartup(providerConfig))
        ));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_COHERE_MAX_TOKENS", ManagedDeploymentProfileCatalog.cohereMaxTokens(providerConfig));
        addOptionalDoubleEnv(runtimeEnv, "AI_PROVIDERS_COHERE_TEMPERATURE", ManagedDeploymentProfileCatalog.cohereTemperature(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_COHERE_TIMEOUT", ManagedDeploymentProfileCatalog.cohereTimeout(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_COHERE_PRIORITY", ManagedDeploymentProfileCatalog.coherePriority(providerConfig));
        if (ManagedDeploymentProfileCatalog.usesLlmProvider(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_COHERE)) {
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_COHERE_MODEL", ManagedDeploymentProfileCatalog.cohereModel(providerConfig));
        }
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_COHERE.equals(embeddingProvider)) {
            addOptionalEnv(
                runtimeEnv,
                "AI_PROVIDERS_COHERE_EMBEDDING_MODEL",
                ManagedDeploymentProfileCatalog.cohereEmbeddingModel(providerConfig)
            );
        }
    }

    private void addGeminiEnv(List<RailwayEnvVarSummary> runtimeEnv,
                              DeploymentEntity deployment,
                              JsonNode providerConfig,
                              String llmProvider,
                              String embeddingProvider,
                              int vectorDimensions) {
        if (!ManagedDeploymentProfileCatalog.usesGemini(providerConfig)) {
            return;
        }
        runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_GEMINI_ENABLED", "true"));
        addResolvedSingleSecretEnv(
            runtimeEnv,
            deployment,
            "GEMINI_API_KEY",
            preferredLlmProviderSecretRef(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_GEMINI),
            "AI_PROVIDERS_GEMINI_API_KEY"
        );
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GEMINI_BASE_URL", ManagedDeploymentProfileCatalog.geminiBaseUrl(providerConfig));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_GEMINI_VALIDATE_ON_STARTUP",
            Boolean.toString(ManagedDeploymentProfileCatalog.geminiValidateOnStartup(providerConfig))
        ));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_GEMINI_MAX_TOKENS", ManagedDeploymentProfileCatalog.geminiMaxTokens(providerConfig));
        addOptionalDoubleEnv(runtimeEnv, "AI_PROVIDERS_GEMINI_TEMPERATURE", ManagedDeploymentProfileCatalog.geminiTemperature(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_GEMINI_TIMEOUT", ManagedDeploymentProfileCatalog.geminiTimeout(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_GEMINI_PRIORITY", ManagedDeploymentProfileCatalog.geminiPriority(providerConfig));
        if (ManagedDeploymentProfileCatalog.usesLlmProvider(providerConfig, ManagedDeploymentProfileCatalog.LLM_PROVIDER_GEMINI)) {
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GEMINI_MODEL", ManagedDeploymentProfileCatalog.geminiModel(providerConfig));
        }
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_GEMINI.equals(embeddingProvider)) {
            addOptionalEnv(
                runtimeEnv,
                "AI_PROVIDERS_GEMINI_EMBEDDING_MODEL",
                ManagedDeploymentProfileCatalog.geminiEmbeddingModel(providerConfig)
            );
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_GEMINI_EMBEDDING_DIMENSIONS",
                Integer.toString(vectorDimensions)
            ));
        }
    }

    private void addOnnxEnv(List<RailwayEnvVarSummary> runtimeEnv,
                            JsonNode providerConfig,
                            String embeddingProvider) {
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_ONNX.equals(embeddingProvider)) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_ONNX_ENABLED", "true"));
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ONNX_MODEL_ALIAS", ManagedDeploymentProfileCatalog.onnxModelAlias(providerConfig));
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ONNX_MODEL_PATH", ManagedDeploymentProfileCatalog.onnxModelPath(providerConfig));
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ONNX_TOKENIZER_PATH", ManagedDeploymentProfileCatalog.onnxTokenizerPath(providerConfig));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_ONNX_MAX_SEQUENCE_LENGTH",
                Integer.toString(ManagedDeploymentProfileCatalog.onnxMaxSequenceLength(providerConfig))
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_ONNX_USE_GPU",
                Boolean.toString(ManagedDeploymentProfileCatalog.onnxUseGpu(providerConfig))
            ));
        }
    }

    private void addVectorBackendEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                     DeploymentEntity deployment,
                                     JsonNode providerConfig,
                                     String vectorStrategy,
                                     int vectorDimensions) {
        boolean sharedStorage = ManagedDeploymentProfileCatalog.sharedVectorStorageRequested(providerConfig);
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_LUCENE.equals(vectorStrategy)) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_VECTOR_DB_LUCENE_VECTOR_DIMENSION",
                Integer.toString(vectorDimensions)
            ));
            return;
        }
        if (ManagedDeploymentProfileCatalog.usesMemoryVector(providerConfig)) {
            return;
        }
        if (ManagedDeploymentProfileCatalog.usesQdrant(providerConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_QDRANT_ENABLED", "true"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_QDRANT_HOST", ManagedDeploymentProfileCatalog.qdrantHost(providerConfig)));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_QDRANT_PORT", Integer.toString(ManagedDeploymentProfileCatalog.qdrantPort(providerConfig))));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_QDRANT_GRPC_PORT", Integer.toString(ManagedDeploymentProfileCatalog.qdrantGrpcPort(providerConfig))));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_QDRANT_PREFER_GRPC", Boolean.toString(ManagedDeploymentProfileCatalog.qdrantPreferGrpc(providerConfig))));
            addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_QDRANT_TIMEOUT", ManagedDeploymentProfileCatalog.qdrantTimeout(providerConfig));
            String qdrantCollectionPrefix = tenantScopedVectorHandleResolver.resolveQdrantCollectionPrefix(deployment, providerConfig);
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_QDRANT_COLLECTION_PREFIX", qdrantCollectionPrefix);
            String runtimeSecretName = ManagedDeploymentProfileCatalog.qdrantRuntimeApiKeySecretName(providerConfig);
            addResolvedSingleSecretEnv(runtimeEnv, deployment, "QDRANT_API_KEY", runtimeSecretName, "AI_PROVIDERS_QDRANT_API_KEY");
            return;
        }
        if (ManagedDeploymentProfileCatalog.usesPinecone(providerConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_PINECONE_ENABLED", "true"));
            String runtimeSecretName = ManagedDeploymentProfileCatalog.pineconeRuntimeApiKeySecretName(providerConfig);
            addResolvedSingleSecretEnv(runtimeEnv, deployment, "PINECONE_API_KEY", runtimeSecretName, "AI_PROVIDERS_PINECONE_API_KEY");
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_PINECONE_ENVIRONMENT", ManagedDeploymentProfileCatalog.pineconeEnvironment(providerConfig));
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_PINECONE_INDEX_NAME", ManagedDeploymentProfileCatalog.pineconeIndexName(providerConfig));
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_PINECONE_PROJECT_ID", ManagedDeploymentProfileCatalog.pineconeProjectId(providerConfig));
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_PINECONE_API_HOST", ManagedDeploymentProfileCatalog.pineconeApiHost(providerConfig));
            String pineconeNamespacePrefix = tenantScopedVectorHandleResolver.resolvePineconeNamespacePrefix(deployment, providerConfig);
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_PINECONE_NAMESPACE_PREFIX", pineconeNamespacePrefix);
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_PINECONE_DIMENSIONS", Integer.toString(
                ManagedDeploymentProfileCatalog.pineconeDimensions(providerConfig) > 0
                    ? ManagedDeploymentProfileCatalog.pineconeDimensions(providerConfig)
                    : vectorDimensions
            )));
            return;
        }
        if (ManagedDeploymentProfileCatalog.usesWeaviate(providerConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_WEAVIATE_ENABLED", "true"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_WEAVIATE_SCHEME", ManagedDeploymentProfileCatalog.weaviateScheme(providerConfig)));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_WEAVIATE_HOST", ManagedDeploymentProfileCatalog.weaviateHost(providerConfig)));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_WEAVIATE_PORT", Integer.toString(ManagedDeploymentProfileCatalog.weaviatePort(providerConfig))));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_PROVIDERS_WEAVIATE_CONSISTENCY_LEVEL_STRONG",
                Boolean.toString(ManagedDeploymentProfileCatalog.weaviateConsistencyLevelStrong(providerConfig))
            ));
            addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_WEAVIATE_TIMEOUT", ManagedDeploymentProfileCatalog.weaviateTimeout(providerConfig));
            String weaviateClassPrefix = tenantScopedVectorHandleResolver.resolveWeaviateClassPrefix(deployment, providerConfig);
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_WEAVIATE_CLASS_PREFIX", weaviateClassPrefix);
            boolean nativeMultiTenancyEnabled = tenantScopedVectorHandleResolver.resolveWeaviateNativeMultiTenancyEnabled(providerConfig);
            if (sharedStorage || nativeMultiTenancyEnabled) {
                runtimeEnv.add(new RailwayEnvVarSummary(
                    "AI_PROVIDERS_WEAVIATE_NATIVE_MULTI_TENANCY_ENABLED",
                    Boolean.toString(nativeMultiTenancyEnabled)
                ));
                String weaviateTenantName = tenantScopedVectorHandleResolver.resolveWeaviateTenantName(deployment, providerConfig);
                addOptionalEnv(runtimeEnv, "AI_PROVIDERS_WEAVIATE_TENANT_NAME", weaviateTenantName);
            }
            addResolvedSingleSecretEnv(runtimeEnv, deployment, "WEAVIATE_API_KEY", null, "AI_PROVIDERS_WEAVIATE_API_KEY");
            return;
        }
        if (ManagedDeploymentProfileCatalog.usesMilvus(providerConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_ENABLED", "true"));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_HOST", ManagedDeploymentProfileCatalog.milvusHost(providerConfig)));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_PORT", Integer.toString(ManagedDeploymentProfileCatalog.milvusPort(providerConfig))));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_DATABASE_NAME", ManagedDeploymentProfileCatalog.milvusDatabaseName(providerConfig)));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_SECURE", Boolean.toString(ManagedDeploymentProfileCatalog.milvusSecure(providerConfig))));
            runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_FLUSH_ON_WRITE", Boolean.toString(ManagedDeploymentProfileCatalog.milvusFlushOnWrite(providerConfig))));
            addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_MILVUS_TIMEOUT", ManagedDeploymentProfileCatalog.milvusTimeout(providerConfig));
            String milvusCollectionPrefix = tenantScopedVectorHandleResolver.resolveMilvusCollectionPrefix(deployment, providerConfig);
            addOptionalEnv(runtimeEnv, "AI_PROVIDERS_MILVUS_COLLECTION_PREFIX", milvusCollectionPrefix);
            if (ManagedDeploymentProfileCatalog.milvusTokenAuthentication(providerConfig)) {
                String tokenSecretName = ManagedDeploymentProfileCatalog.milvusRuntimeTokenSecretName(providerConfig);
                runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_TOKEN", "${secret:" + tokenSecretName + "}"));
                return;
            }
            String runtimeUsernameSecretName = ManagedDeploymentProfileCatalog.milvusRuntimeUsernameSecretName(providerConfig);
            String runtimePasswordSecretName = ManagedDeploymentProfileCatalog.milvusRuntimePasswordSecretName(providerConfig);
            if (DeploymentExistingVectorBindingService.required(providerConfig)) {
                runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_USERNAME", "${secret:" + runtimeUsernameSecretName + "}"));
                runtimeEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_MILVUS_PASSWORD", "${secret:" + runtimePasswordSecretName + "}"));
                return;
            }
            addResolvedPairedSecretEnv(
                runtimeEnv,
                deployment,
                "MILVUS_RUNTIME_CREDENTIALS",
                runtimeUsernameSecretName,
                runtimePasswordSecretName,
                "AI_PROVIDERS_MILVUS_USERNAME",
                "AI_PROVIDERS_MILVUS_PASSWORD"
            );
        }
    }

    private void addResolvedSingleSecretEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                            DeploymentEntity deployment,
                                            String secretPurpose,
                                            String managedSecretName,
                                            String... envNames) {
        DeploymentProviderSecretResolutionService.ResolvedSecretValue resolved =
            deploymentProviderSecretResolutionService.resolve(deployment.getId(), secretPurpose, managedSecretName);
        String secretName = resolved.resolved()
            ? resolved.primarySecretName()
            : fallbackSecretName(secretPurpose, managedSecretName);
        if (!hasText(secretName)) {
            return;
        }
        for (String envName : envNames) {
            runtimeEnv.add(new RailwayEnvVarSummary(envName, "${secret:" + secretName + "}"));
        }
    }

    private void addResolvedPairedSecretEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                            DeploymentEntity deployment,
                                            String secretPurpose,
                                            String managedPrimarySecretName,
                                            String managedSecondarySecretName,
                                            String primaryEnvName,
                                            String secondaryEnvName) {
        DeploymentProviderSecretResolutionService.ResolvedSecretValue resolved =
            deploymentProviderSecretResolutionService.resolve(
                deployment.getId(),
                secretPurpose,
                managedPrimarySecretName,
                managedSecondarySecretName
            );
        String primarySecretName = resolved.resolved()
            ? resolved.primarySecretName()
            : fallbackSecretName("MILVUS_USERNAME", managedPrimarySecretName);
        String secondarySecretName = resolved.resolved()
            ? resolved.secondarySecretName()
            : fallbackSecretName("MILVUS_PASSWORD", managedSecondarySecretName);
        if (!hasText(primarySecretName) || !hasText(secondarySecretName)) {
            return;
        }
        runtimeEnv.add(new RailwayEnvVarSummary(primaryEnvName, "${secret:" + primarySecretName + "}"));
        runtimeEnv.add(new RailwayEnvVarSummary(secondaryEnvName, "${secret:" + secondarySecretName + "}"));
    }

    private String fallbackSecretName(String defaultSecretName, String managedSecretName) {
        if (hasText(managedSecretName) && platformSecretService.isSecretPresent(managedSecretName)) {
            return managedSecretName;
        }
        return defaultSecretName;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String requireReleaseMetadata(String field, String value) {
        if (!hasText(value)) {
            throw new IllegalStateException(
                "Published deployment version is missing required release "
                    + "metadata: "
                    + field
            );
        }
        return value.trim();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void addPurposeSpecificLlmEnv(List<RailwayEnvVarSummary> runtimeEnv, DeploymentEntity deployment,
                                        JsonNode providerConfig, boolean customerHosted) {
        String orchestrationProvider = ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerConfig);
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_LLM_PROVIDER", orchestrationProvider);
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_MODEL", ManagedDeploymentProfileCatalog.orchestrationModel(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_MAX_TOKENS", ManagedDeploymentProfileCatalog.orchestrationMaxTokens(providerConfig));
        addOptionalDoubleEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_TEMPERATURE", ManagedDeploymentProfileCatalog.orchestrationTemperature(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_TIMEOUT", ManagedDeploymentProfileCatalog.orchestrationTimeout(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_ENDPOINT_PROFILE", ManagedDeploymentProfileCatalog.orchestrationEndpointProfile(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_MANAGED_SERVICE_REF", ManagedDeploymentProfileCatalog.orchestrationManagedServiceRef(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_BASE_URL", ManagedDeploymentProfileCatalog.orchestrationBaseUrl(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_DEPLOYMENT_NAME", ManagedDeploymentProfileCatalog.orchestrationDeploymentName(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_ORCHESTRATION_API_VERSION", ManagedDeploymentProfileCatalog.orchestrationApiVersion(providerConfig));
        addPurposeScopedSecretEnv(
            runtimeEnv,
            deployment,
            "AI_PROVIDERS_ORCHESTRATION_API_KEY",
            ManagedDeploymentProfileCatalog.orchestrationApiKeySecretRef(providerConfig),
            ManagedDeploymentProfileCatalog.secretNameForLlmProvider(orchestrationProvider),
            customerHosted
        );

        String generationProvider = ManagedDeploymentProfileCatalog.generationLlmProvider(providerConfig);
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_LLM_PROVIDER", generationProvider);
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_MODEL", ManagedDeploymentProfileCatalog.generationModel(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_MAX_TOKENS", ManagedDeploymentProfileCatalog.generationMaxTokens(providerConfig));
        addOptionalDoubleEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_TEMPERATURE", ManagedDeploymentProfileCatalog.generationTemperature(providerConfig));
        addOptionalIntEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_TIMEOUT", ManagedDeploymentProfileCatalog.generationTimeout(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_ENDPOINT_PROFILE", ManagedDeploymentProfileCatalog.generationEndpointProfile(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_MANAGED_SERVICE_REF", ManagedDeploymentProfileCatalog.generationManagedServiceRef(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_BASE_URL", ManagedDeploymentProfileCatalog.generationBaseUrl(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_DEPLOYMENT_NAME", ManagedDeploymentProfileCatalog.generationDeploymentName(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_GENERATION_API_VERSION", ManagedDeploymentProfileCatalog.generationApiVersion(providerConfig));
        addPurposeScopedSecretEnv(
            runtimeEnv,
            deployment,
            "AI_PROVIDERS_GENERATION_API_KEY",
            ManagedDeploymentProfileCatalog.generationApiKeySecretRef(providerConfig),
            ManagedDeploymentProfileCatalog.secretNameForLlmProvider(generationProvider),
            customerHosted
        );
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_EMBEDDING_ENDPOINT_PROFILE", ManagedDeploymentProfileCatalog.embeddingEndpointProfile(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_EMBEDDING_MANAGED_SERVICE_REF", ManagedDeploymentProfileCatalog.embeddingManagedServiceRef(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_EMBEDDING_SERVICE_MODE", ManagedDeploymentProfileCatalog.embeddingServiceMode(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_EMBEDDING_BASE_URL", ManagedDeploymentProfileCatalog.embeddingBaseUrl(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_EMBEDDING_DEPLOYMENT_NAME", ManagedDeploymentProfileCatalog.embeddingDeploymentName(providerConfig));
        addOptionalEnv(runtimeEnv, "AI_PROVIDERS_EMBEDDING_API_VERSION", ManagedDeploymentProfileCatalog.embeddingApiVersion(providerConfig));
        addPurposeScopedSecretEnv(
            runtimeEnv,
            deployment,
            "AI_PROVIDERS_EMBEDDING_API_KEY",
            ManagedDeploymentProfileCatalog.embeddingApiKeySecretRef(providerConfig),
            ManagedDeploymentProfileCatalog.secretNameForEmbeddingProvider(ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerConfig)),
            customerHosted
        );
    }

    private String preferredLlmProviderSecretRef(JsonNode providerConfig, String providerName) {
        String normalizedProvider = trimToNull(providerName);
        if (normalizedProvider == null) {
            return trimToNull(ManagedDeploymentProfileCatalog.embeddingApiKeySecretRef(providerConfig));
        }
        if (normalizedProvider.equals(trimToNull(ManagedDeploymentProfileCatalog.generationLlmProvider(providerConfig)))) {
            String generationRef = trimToNull(ManagedDeploymentProfileCatalog.generationApiKeySecretRef(providerConfig));
            if (generationRef != null) {
                return generationRef;
            }
        }
        if (normalizedProvider.equals(trimToNull(ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerConfig)))) {
            String orchestrationRef = trimToNull(ManagedDeploymentProfileCatalog.orchestrationApiKeySecretRef(providerConfig));
            if (orchestrationRef != null) {
                return orchestrationRef;
            }
        }
        String embeddingProvider = trimToNull(ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerConfig));
        if (normalizedProvider.equals(embeddingProvider)) {
            return trimToNull(ManagedDeploymentProfileCatalog.embeddingApiKeySecretRef(providerConfig));
        }
        return null;
    }

    private void addPurposeScopedSecretEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                           DeploymentEntity deployment,
                                           String envName,
                                           String directSecretRef,
                                           String fallbackSecretName,
                                           boolean customerHosted) {
        String direct = trimToNull(directSecretRef);
        if (hasText(direct)) {
            runtimeEnv.add(new RailwayEnvVarSummary(envName, "${secret:" + direct + "}"));
            return;
        }
        if (hasText(fallbackSecretName)) {
            String selectedName = fallbackSecretName;
            if (!customerHosted) {
                var resolved = deploymentProviderSecretResolutionService.resolve(deployment.getId(), fallbackSecretName, null);
                if (resolved.resolved()) selectedName = resolved.primarySecretName();
                else if (resolved.summary() != null && "REQUIRE_OVERRIDE".equals(resolved.summary().bindingMode()))
                    throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED,
                        "Required deployment provider credential is unavailable for " + fallbackSecretName + ".");
            }
            runtimeEnv.add(new RailwayEnvVarSummary(envName, "${secret:" + selectedName + "}"));
        }
    }

    private void addRuntimeConnectorAuthEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                            DeploymentEntity deployment,
                                            JsonNode securityConfig) {
        if (ManagedDeploymentProfileCatalog.connectorApiKeyEnabled(securityConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "ACTIONS_CONNECTOR_API_KEY",
                "${secret:" + DeploymentExecutionSecretService.connectorInvocationApiKeyName(deployment.getId()) + "}"
            ));
        }
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_ACTIONS_CONNECTOR_ADMIN_API_KEY",
            "${secret:" + DeploymentExecutionSecretService.connectorAdminApiKeyName(deployment.getId()) + "}"
        ));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ACTIONS_CONNECTOR_ADMIN_API_KEY_HEADER", "X-ADMIN-API-KEY"));
    }

    private void addRuntimeMcpGatewayEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                         DeploymentEntity deployment,
                                         JsonNode actionsConfig, String targetProfileId) {
        if (!hasMcpToolActions(actionsConfig)) {
            return;
        }
        boolean managed = false;
        boolean legacy = false;
        for (JsonNode action : actionsConfig.path("actions")) {
            if (!"mcp-tool".equals(action.path("adapterType").asText()) && !action.path("execution").path("mcp").isObject()) continue;
            if (action.path("execution").path("mcp").path("connectionId").isTextual()
                && !action.path("execution").path("mcp").path("connectionId").asText().isBlank()) managed = true;
            else legacy = true;
        }
        if (managed) {
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MCP_ENABLED", "true"));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MCP_PLATFORM_BASE_URL", deliveryProperties.publicBaseUrl()));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MCP_DEPLOYMENT_ID", deployment.getId()));
            runtimeEnv.add(new RailwayEnvVarSummary("LOOMAI_MCP_TARGET_PROFILE_ID", targetProfileId));
        }
        if (!legacy) return;
        if (platformManagedProductServiceRepository == null) {
            throw new IllegalStateException("MCP tool actions require the managed MCP execution gateway service repository.");
        }
        PlatformManagedProductServiceEntity gateway = platformManagedProductServiceRepository
            .findByServiceRefIgnoreCase("mcp-execution-gateway")
            .orElseThrow(() -> new IllegalStateException("MCP tool actions require managed product service mcp-execution-gateway."));
        String baseUrl = trimToNull(gateway.getPrivateNetworkUrl());
        if (baseUrl == null) {
            baseUrl = trimToNull(gateway.getBaseUrl());
        }
        String secretName = trimToNull(gateway.getSecretName());
        if (!hasText(baseUrl) || !hasText(secretName)) {
            throw new IllegalStateException("MCP execution gateway requires base URL and admin secret before runtime provisioning.");
        }
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_BASE_URL", baseUrl));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_API_KEY", "${secret:" + secretName + "}"));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_API_KEY_HEADER", "X-MCP-GATEWAY-API-KEY"));
        runtimeEnv.add(new RailwayEnvVarSummary("AI_ACTIONS_CONNECTOR_MCP_GATEWAY_EXECUTE_PATH", "/api/internal/mcp/actions/execute"));
        for (String secretRef : collectMcpSecretRefs(actionsConfig)) {
            String sourceSecretName = resolveMcpSecretSourceName(deployment, secretRef);
            runtimeEnv.add(new RailwayEnvVarSummary(secretRef, "${secret:" + sourceSecretName + "}"));
        }
    }

    private String resolveMcpSecretSourceName(DeploymentEntity deployment, String secretRef) {
        if (SHOPIFY_BRIDGE_TOKEN_BROKER_SECRET_REF.equals(secretRef)) {
            String bridgeSecretName = resolveShopifyBridgeSecretName(deployment);
            if (hasText(bridgeSecretName)) {
                return bridgeSecretName;
            }
        }
        return secretRef;
    }

    private boolean hasMcpToolActions(JsonNode actionsConfig) {
        JsonNode actions = actionsConfig == null ? null : actionsConfig.path("actions");
        if (actions == null || !actions.isArray()) {
            return false;
        }
        for (JsonNode action : actions) {
            String adapterType = text(action, "adapterType");
            if ("mcp-tool".equalsIgnoreCase(adapterType)) {
                return true;
            }
            JsonNode execution = action.path("execution");
            if (execution.isObject()) {
                String executionAdapterType = text(execution, "adapterType");
                if ("mcp-tool".equalsIgnoreCase(executionAdapterType) || execution.path("mcp").isObject()) {
                    return true;
                }
            }
        }
        return false;
    }

    private Set<String> collectMcpSecretRefs(JsonNode node) {
        Set<String> secretRefs = new LinkedHashSet<>();
        collectMcpSecretRefs(node, secretRefs);
        return secretRefs;
    }

    private void collectMcpSecretRefs(JsonNode node, Set<String> secretRefs) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isTextual()) {
            String value = trimToNull(node.asText());
            if (value != null && MCP_SECRET_REF_PATTERN.matcher(value).matches()) {
                secretRefs.add(value);
            }
            return;
        }
        if (node.isObject()) {
            // Managed connection credentials belong only to the Platform broker,
            // including when the same Brain also contains legacy MCP actions.
            if (node.path("connectionId").isTextual() && !node.path("connectionId").asText().isBlank()) return;
            node.elements().forEachRemaining(child -> collectMcpSecretRefs(child, secretRefs));
            return;
        }
        if (node.isArray()) {
            node.elements().forEachRemaining(child -> collectMcpSecretRefs(child, secretRefs));
        }
    }

    private void addRuntimeWebhookTargetEnv(List<RailwayEnvVarSummary> runtimeEnv, JsonNode actionsConfig) {
        Set<String> secretRefs = new LinkedHashSet<>();
        JsonNode webhookTargets = actionsConfig.path("webhookTargets");
        if (!webhookTargets.isArray()) {
            return;
        }
        for (JsonNode target : webhookTargets) {
            if (!target.isObject()) {
                continue;
            }
            String urlSecretRef = trimToNull(text(target, "urlSecretRef"));
            if (hasText(urlSecretRef)) {
                secretRefs.add(urlSecretRef);
            }
            String signingSecretRef = trimToNull(text(target, "signingSecretRef"));
            if (hasText(signingSecretRef)) {
                secretRefs.add(signingSecretRef);
            }
        }
        for (String secretRef : secretRefs) {
            runtimeEnv.add(new RailwayEnvVarSummary(secretRef, "${secret:" + secretRef + "}"));
        }
    }

    private void addRuntimeIngressAuthEnv(List<RailwayEnvVarSummary> runtimeEnv,
                                          DeploymentEntity deployment,
                                          JsonNode securityConfig) {
        boolean trustedBackendConfigured = platformSecretService.isSecretPresent(RUNTIME_TRUSTED_BACKEND_SECRET);
        boolean privateAssertionConfigured = platformSecretService.isSecretPresent(RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY_SECRET);
        boolean publicTokenConfigured = platformSecretService.isSecretPresent(RUNTIME_PUBLIC_TOKEN_SIGNING_KEY_SECRET)
            && ManagedDeploymentProfileCatalog.publicRuntimeRequested(securityConfig);
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_AUTH_INGRESS_MODE",
            "VERIFIED_CONTEXT_REQUIRED"
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_REJECT_CONFLICTING_REQUEST_IDENTITY",
            "true"
        ));
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_REJECT_REQUEST_IDENTITY_WHEN_VERIFIED_CONTEXT_PRESENT",
            "true"
        ));
        if (trustedBackendConfigured) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                RUNTIME_TRUSTED_BACKEND_SECRET,
                "${secret:" + RUNTIME_TRUSTED_BACKEND_SECRET + "}"
            ));
            addOptionalEnv(
                runtimeEnv,
                "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS",
                ManagedDeploymentProfileCatalog.effectivePrivateRuntimeAcceptedIssuers(securityConfig)
            );
            addOptionalEnv(
                runtimeEnv,
                "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES",
                ManagedDeploymentProfileCatalog.effectivePrivateRuntimeAcceptedAudiences(
                    securityConfig,
                    deployment == null ? null : deployment.getId()
                )
            );
        }
        if (privateAssertionConfigured) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY_SECRET,
                "${secret:" + RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY_SECRET + "}"
            ));
        }
    }

    private void addRuntimePublicTokenValidationEnv(List<RailwayEnvVarSummary> runtimeEnv, JsonNode securityConfig, boolean customerHosted) {
        if ((!customerHosted && !platformSecretService.isSecretPresent(RUNTIME_PUBLIC_TOKEN_SIGNING_KEY_SECRET))
            || !ManagedDeploymentProfileCatalog.publicRuntimeRequested(securityConfig)) {
            return;
        }
        runtimeEnv.add(new RailwayEnvVarSummary(
            RUNTIME_PUBLIC_TOKEN_SIGNING_KEY_SECRET,
            "${secret:" + RUNTIME_PUBLIC_TOKEN_SIGNING_KEY_SECRET + "}"
        ));
        addOptionalEnv(
            runtimeEnv,
            "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ISSUER",
            ManagedDeploymentProfileCatalog.publicRuntimeTokenIssuer(securityConfig)
        );
        addOptionalEnv(
            runtimeEnv,
            "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_ISSUERS",
            ManagedDeploymentProfileCatalog.publicRuntimeAcceptedIssuers(securityConfig)
        );
        addOptionalEnv(
            runtimeEnv,
            "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_ACCEPTED_AUDIENCES",
            ManagedDeploymentProfileCatalog.publicRuntimeAcceptedAudiences(securityConfig)
        );
        addOptionalEnv(
            runtimeEnv,
            "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_DEFAULT_AUDIENCE",
            ManagedDeploymentProfileCatalog.publicRuntimeDefaultAudience(securityConfig)
        );
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ENABLED",
            Boolean.toString(ManagedDeploymentProfileCatalog.publicRuntimeBootstrapEnabled(securityConfig))
        ));
        if (ManagedDeploymentProfileCatalog.AUTHZ_MODE_ALLOW_VERIFIED.equals(
            ManagedDeploymentProfileCatalog.resolveAuthzMode(securityConfig)
        ) && ManagedDeploymentProfileCatalog.publicRuntimeBootstrapEnabled(securityConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_AUTHZ_ALLOW_ANONYMOUS_SESSIONS",
                "true"
            ));
        }
        addOptionalEnv(
            runtimeEnv,
            "AI_FABRIC_RUNTIME_PUBLIC_BOOTSTRAP_ALLOWED_ORIGINS",
            effectiveCorsAllowedOrigins(securityConfig)
        );
        runtimeEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_BROKER_ENABLED",
            Boolean.toString(ManagedDeploymentProfileCatalog.externalIdentityBrokerEnabled(securityConfig))
        ));
        if (ManagedDeploymentProfileCatalog.externalIdentityBrokerEnabled(securityConfig)) {
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_PROVIDER",
                ManagedDeploymentProfileCatalog.externalIdentityProvider(securityConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_ISSUER",
                ManagedDeploymentProfileCatalog.externalIdentityIssuer(securityConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_JWK_SET_URI",
                ManagedDeploymentProfileCatalog.externalIdentityJwkSetUri(securityConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_AUDIENCE",
                ManagedDeploymentProfileCatalog.externalIdentityAudience(securityConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_REQUIRE_VERIFIED_EMAIL",
                Boolean.toString(ManagedDeploymentProfileCatalog.externalIdentityRequireVerifiedEmail(securityConfig))
            ));
            addOptionalEnv(runtimeEnv, "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_SUPABASE_PUBLIC_KEY",
                ManagedDeploymentProfileCatalog.externalIdentitySupabasePublicKey(securityConfig));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_ALLOWED_ORIGINS",
                effectiveCorsAllowedOrigins(securityConfig)
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_EXTERNAL_IDENTITY_GRANTED_SCOPES",
                ManagedDeploymentProfileCatalog.externalIdentityGrantedScopes(securityConfig)
            ));
            // Only the owner's explicit identity policy grants scopes; compiled specialists never extend it.
            String authenticatedScopes = ManagedDeploymentProfileCatalog.externalIdentityGrantedScopes(securityConfig);
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_DEFAULT_SCOPES", authenticatedScopes
            ));
            runtimeEnv.add(new RailwayEnvVarSummary(
                "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_AUTHENTICATED_ALLOWED_SCOPES", authenticatedScopes
            ));
        }
    }

    private String effectiveCorsAllowedOrigins(JsonNode securityConfig) {
        String configured = text(securityConfig, "corsAllowedOrigins");
        return configured.isEmpty() ? provisioningProperties.corsAllowedOrigins() : configured;
    }

    private void addConnectorProfileEnv(List<RailwayEnvVarSummary> connectorEnv,
                                        JsonNode providerConfig,
                                        String runtimeBaseUrl,
                                        JsonNode securityConfig, boolean customerHosted) {
        boolean runtimeProxyEnabled = ManagedDeploymentProfileCatalog.connectorRuntimeProxyEnabled(providerConfig);
        connectorEnv.add(new RailwayEnvVarSummary(
            "REST_CONNECTOR_RUNTIME_PROXY_ENABLED",
            Boolean.toString(runtimeProxyEnabled)
        ));
        if (!runtimeProxyEnabled) {
            return;
        }
        connectorEnv.add(new RailwayEnvVarSummary("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", runtimeBaseUrl));
        connectorEnv.add(new RailwayEnvVarSummary(
            "REST_CONNECTOR_RUNTIME_PROXY_TIMEOUT_MS",
            Integer.toString(provisioningProperties.runtimeProxyTimeoutMs())
        ));
        if (customerHosted || platformSecretService.isSecretPresent(RUNTIME_TRUSTED_BACKEND_SECRET)) {
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_RUNTIME_PROXY_API_KEY",
                "${secret:" + RUNTIME_TRUSTED_BACKEND_SECRET + "}"
            ));
            connectorEnv.add(new RailwayEnvVarSummary(
                "REST_CONNECTOR_RUNTIME_PROXY_API_KEY_HEADER",
                RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER
            ));
        }
    }

    private RailwayServicePlanSummary buildVectorizationRunnerPlan(DeploymentEntity deployment) {
        if (vectorizationPlanRepository == null) {
            return null;
        }
        VectorizationPlanEntity plan = vectorizationPlanRepository.findByDeploymentId(deployment.getId()).orElse(null);
        if (plan == null || !"PLATFORM_MANAGED_AUTO".equalsIgnoreCase(plan.getRunnerMode())) {
            return null;
        }
        List<RailwayEnvVarSummary> runnerEnv = new ArrayList<>();
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_PLATFORM_BASE_URL",
            deliveryProperties.publicBaseUrl()
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_REGISTRATION_TOKEN",
            "${secret:" + VectorizationManagedSecretNames.registrationTokenSecretName(deployment.getId()) + "}"
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_RUNNER_INSTANCE_ID",
            vectorizationRunnerServiceName(deployment)
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_PRODUCT_VERSION",
            vectorizationProperties.requiredProductVersion()
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_COMPATIBILITY_VERSION",
            vectorizationProperties.requiredCompatibilityVersion()
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_POLL_INTERVAL",
            vectorizationRunnerProvisioningProperties.pollInterval().toString()
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_REQUEST_TIMEOUT",
            vectorizationRunnerProvisioningProperties.requestTimeout().toString()
        ));
        runnerEnv.add(new RailwayEnvVarSummary(
            "AI_FABRIC_VECTORIZATION_RUNNER_DEPLOYMENT_ID",
            deployment.getId()
        ));
        return new RailwayServicePlanSummary(
            vectorizationRunnerServiceName(deployment),
            resolveRootDirectory(
                vectorizationRunnerProvisioningProperties.dockerfilePath(),
                vectorizationRunnerProvisioningProperties.serviceRoot()
            ),
            vectorizationRunnerProvisioningProperties.dockerfilePath(),
            null,
            runnerEnv
        );
    }

    public String vectorizationRunnerServiceName(DeploymentEntity deployment) {
        return vectorizationRunnerProvisioningProperties.serviceNamePrefix() + "-" + deployment.getId();
    }

    public String dedicatedEmbeddingWorkerServiceName(DeploymentEntity deployment) {
        return inferenceProvisioningProperties.dedicatedEmbeddingServiceNamePrefix() + "-" + deployment.getId();
    }

    private RailwayServicePlanSummary buildDedicatedEmbeddingWorkerPlan(DeploymentEntity deployment,
                                                                        JsonNode providerConfig) {
        if (!ManagedDeploymentProfileCatalog.dedicatedEmbeddingServiceRequested(providerConfig)) {
            return null;
        }
        List<RailwayEnvVarSummary> workerEnv = new ArrayList<>();
        workerEnv.add(new RailwayEnvVarSummary("AI_SERVICE_FEATURES_ENABLE_GENERATION", "false"));
        workerEnv.add(new RailwayEnvVarSummary("AI_SERVICE_FEATURES_ENABLE_EMBEDDINGS", "true"));
        workerEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_EMBEDDING_PROVIDER", ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_ONNX));
        workerEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_ENABLE_FALLBACK", "false"));
        workerEnv.add(new RailwayEnvVarSummary("AI_PROVIDERS_ONNX_ENABLED", "true"));
        addOptionalEnv(workerEnv, "AI_PROVIDERS_ONNX_MODEL_ALIAS", blankToFallback(ManagedDeploymentProfileCatalog.onnxModelAlias(providerConfig), "bge-small-en-v1.5"));
        workerEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_ONNX_MAX_SEQUENCE_LENGTH",
            Integer.toString(ManagedDeploymentProfileCatalog.onnxMaxSequenceLength(providerConfig))
        ));
        workerEnv.add(new RailwayEnvVarSummary(
            "AI_PROVIDERS_ONNX_USE_GPU",
            Boolean.toString(ManagedDeploymentProfileCatalog.onnxUseGpu(providerConfig))
        ));
        return new RailwayServicePlanSummary(
            dedicatedEmbeddingWorkerServiceName(deployment),
            resolveRootDirectory(
                inferenceProvisioningProperties.dedicatedEmbeddingDockerfilePath(),
                inferenceProvisioningProperties.dedicatedEmbeddingServiceRoot()
            ),
            inferenceProvisioningProperties.dedicatedEmbeddingDockerfilePath(),
            null,
            workerEnv
        );
    }

    private String resolveRuntimeAuthzBaseUrl(JsonNode securityConfig, String connectorBaseUrl) {
        if (!ManagedDeploymentProfileCatalog.AUTHZ_MODE_REMOTE_HTTP.equals(
            ManagedDeploymentProfileCatalog.resolveAuthzMode(securityConfig)
        )) {
            return "";
        }
        String configured = text(securityConfig, "authzBaseUrl");
        return configured.isEmpty() ? connectorBaseUrl : configured;
    }

    private void addCorsEnv(List<RailwayEnvVarSummary> env, JsonNode securityConfig) {
        String allowedOrigins = text(securityConfig, "corsAllowedOrigins");
        String allowedOriginPatterns = text(securityConfig, "corsAllowedOriginPatterns");
        boolean allowCredentials = securityConfig.path("corsAllowCredentials").isBoolean()
            ? securityConfig.path("corsAllowCredentials").asBoolean()
            : provisioningProperties.corsAllowCredentials();

        addOptionalEnv(
            env,
            "CORS_ALLOWED_ORIGINS",
            allowedOrigins.isEmpty() ? provisioningProperties.corsAllowedOrigins() : allowedOrigins
        );
        addOptionalEnv(
            env,
            "CORS_ALLOWED_ORIGIN_PATTERNS",
            allowedOriginPatterns.isEmpty() ? provisioningProperties.corsAllowedOriginPatterns() : allowedOriginPatterns
        );
        env.add(new RailwayEnvVarSummary(
            "CORS_ALLOW_CREDENTIALS",
            Boolean.toString(allowCredentials)
        ));
    }

    private void addOptionalEnv(List<RailwayEnvVarSummary> env, String key, String value) {
        if (value != null && !value.isBlank()) {
            env.add(new RailwayEnvVarSummary(key, value));
        }
    }

    private boolean contains(JsonNode values, String expected) {
        if (values == null || !values.isArray()) {
            return false;
        }
        for (JsonNode value : values) {
            if (expected.equals(value.asText(""))) {
                return true;
            }
        }
        return false;
    }

    private String secretReference(JsonNode node, String field, boolean targetMaterializedDesk) {
        String secretName = node == null ? "" : node.path(field).asText("").trim();
        if (!secretName.matches("^[A-Z][A-Z0-9_]{2,127}$")) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Conversation Handover requires a valid deployment secret reference for " + field + "."
            );
        }
        if (!targetMaterializedDesk && secretName.startsWith("MANAGED_")) {
            return "${" + secretName + "}";
        }
        return "${secret:" + secretName + "}";
    }

    private String requiredIntakeFields(JsonNode fields) {
        if (fields == null || !fields.isArray()) {
            return "";
        }
        LinkedHashSet<String> required = new LinkedHashSet<>();
        for (JsonNode field : fields) {
            String key = field.path("id").asText("").trim();
            if (field.path("required").asBoolean(false) && StringUtils.hasText(key)) {
                required.add(key);
            }
        }
        return String.join(",", required);
    }

    private boolean hasExternalHttpDataset(JsonNode config) {
        JsonNode datasets = config == null ? null : config.path("datasets");
        if (datasets == null || !datasets.isArray()) {
            return false;
        }
        for (JsonNode dataset : datasets) {
            if ("EXTERNAL_SYNC_HTTP".equals(dataset.path("ingestionMode").asText(""))) {
                return true;
            }
        }
        return false;
    }

    private CustomerBackendIngestionContract customerBackendIngestionContract(JsonNode config) {
        LinkedHashSet<String> upsertEntityTypes = new LinkedHashSet<>();
        LinkedHashSet<String> deleteEntityTypes = new LinkedHashSet<>();
        LinkedHashSet<String> workStatusEntityTypes = new LinkedHashSet<>();
        boolean workStatusEnabled = false;
        boolean readinessEnabled = false;
        JsonNode datasets = config == null ? null : config.path("datasets");
        if (datasets == null || !datasets.isArray()) {
            return CustomerBackendIngestionContract.disabled();
        }
        for (JsonNode dataset : datasets) {
            if (dataset.path("customerBackendIngestion").path("enabled").asBoolean(false)) {
                String entityType = dataset.path("entityType").asText("").trim();
                JsonNode operations = dataset.path("customerBackendIngestion").path("operations");
                if (StringUtils.hasText(entityType) && operations.isArray()) {
                    if (contains(operations, "UPSERT")) {
                        upsertEntityTypes.add(entityType);
                    }
                    if (contains(operations, "DELETE")) {
                        deleteEntityTypes.add(entityType);
                    }
                    if (contains(operations, "WORK_STATUS")) {
                        workStatusEntityTypes.add(entityType);
                        workStatusEnabled = true;
                    }
                    readinessEnabled = readinessEnabled || contains(operations, "READINESS");
                }
            }
        }
        return new CustomerBackendIngestionContract(
            List.copyOf(upsertEntityTypes),
            List.copyOf(deleteEntityTypes),
            List.copyOf(workStatusEntityTypes),
            workStatusEnabled,
            readinessEnabled
        );
    }

    private record CustomerBackendIngestionContract(
        List<String> upsertEntityTypes,
        List<String> deleteEntityTypes,
        List<String> workStatusEntityTypes,
        boolean workStatusEnabled,
        boolean readinessEnabled
    ) {
        private static CustomerBackendIngestionContract disabled() {
            return new CustomerBackendIngestionContract(List.of(), List.of(), List.of(), false, false);
        }

        private boolean enabled() {
            return !upsertEntityTypes.isEmpty()
                || !deleteEntityTypes.isEmpty()
                || workStatusEnabled
                || readinessEnabled;
        }
    }

    private String integrationConnectorDatabaseRole(String deploymentId) {
        String normalized = deploymentId == null ? "unknown" : deploymentId.toLowerCase(Locale.ROOT);
        normalized = normalized.replaceAll("[^a-z0-9_]+", "_").replaceAll("_{2,}", "_");
        normalized = normalized.replaceAll("^_+", "").replaceAll("_+$", "");
        if (!StringUtils.hasText(normalized)) {
            normalized = "unknown";
        }
        String role = "integration_" + normalized;
        return role.length() > 63 ? role.substring(0, 63).replaceAll("_+$", "") : role;
    }

    private void addConnectorSecretEnv(List<RailwayEnvVarSummary> connectorEnv, JsonNode... configs) {
        LinkedHashSet<String> existingKeys = new LinkedHashSet<>();
        for (RailwayEnvVarSummary env : connectorEnv) {
            if (env != null && StringUtils.hasText(env.key())) {
                existingKeys.add(env.key().trim());
            }
        }
        LinkedHashSet<String> refs = new LinkedHashSet<>();
        if (configs != null) {
            for (JsonNode config : configs) {
                collectDeploymentSecretPlaceholders(config, refs);
            }
        }
        for (String ref : refs) {
            if (existingKeys.add(ref)) {
                connectorEnv.add(new RailwayEnvVarSummary(ref, "${secret:" + ref + "}"));
            }
        }
    }

    private void collectDeploymentSecretPlaceholders(JsonNode node, Set<String> refs) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isTextual()) {
            java.util.regex.Matcher matcher = DEPLOYMENT_SECRET_PLACEHOLDER_PATTERN.matcher(node.asText());
            // Managed symbols belong to their binding resolver; persisted credentials still need scoped materialization.
            if (matcher.matches() && (!matcher.group(1).startsWith("MANAGED_")
                || platformSecretService.isSecretPresent(matcher.group(1)))) {
                refs.add(matcher.group(1));
            }
            return;
        }
        node.elements().forEachRemaining(child -> collectDeploymentSecretPlaceholders(child, refs));
    }

    private String executionManifestLocations(String behaviorType) {
        return switch (behaviorType == null ? "" : behaviorType.trim()) {
            case "AGENTIC_SPECIALIST_TEAM" -> String.join(",",
                "classpath:ai-specialists/deployment-intelligence-team.yml",
                "classpath:ai-specialists/deployment-knowledge-specialist.yml",
                "classpath:ai-chains/deployment-intelligence-team.yml"
            );
            case "SMART_BRAIN" -> "classpath:ai-specialists/smart-brain-event-analyst.yml";
            default -> "classpath:ai-specialists/deployment-knowledge-specialist.yml";
        };
    }

    private String blankToFallback(String value, String fallback) {
        if (value != null && !value.isBlank()) {
            return value;
        }
        return fallback;
    }

    private String writeJson(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to serialize document dataset routing.", exception);
        }
    }

    private void addOptionalIntEnv(List<RailwayEnvVarSummary> env, String key, int value) {
        if (value > 0) {
            env.add(new RailwayEnvVarSummary(key, Integer.toString(value)));
        }
    }

    private void addOptionalDoubleEnv(List<RailwayEnvVarSummary> env, String key, Double value) {
        if (value != null) {
            env.add(new RailwayEnvVarSummary(key, Double.toString(value)));
        }
    }

    private String resolveRootDirectory(String dockerfilePath, String configuredRootDirectory) {
        if (dockerfilePath != null && !dockerfilePath.isBlank()) {
            // The Railway-specific Dockerfiles in this repo expect repo-root build context.
            return null;
        }
        return configuredRootDirectory;
    }
}
