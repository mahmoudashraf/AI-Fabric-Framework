package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.PlatformProvisioningProperties;
import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorType;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.skills.ReviewedSkillCatalog;
import com.ai.fabric.platform.backend.deployment.skills.SkillBindings;
import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentPromptRevisionEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVerificationRunEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractService;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractValidation;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigValidationContext;
import com.ai.fabric.platform.backend.deployment.model.CreateDeploymentPromptRevisionRequest;
import com.ai.fabric.platform.backend.deployment.model.CreateDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.model.DeleteDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.model.DeploymentBehaviorSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentExecutionExtensionSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentConfigDiffCenterSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentConfigReferenceSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentConfigSectionDiffSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentConfigTemplateSourceSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentCuratedModuleSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentDeletionStatusSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentDraftResponse;
import com.ai.fabric.platform.backend.deployment.model.DeploymentLifecycleSnapshotSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentOverviewSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentPromptBaselineSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentPromptRevisionSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProductionReadinessScorecardSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderConnectivitySummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentReleaseSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSourceSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSourceArtifactSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSourceArtifactRole;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSourceOfTruthSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentTargetReference;
import com.ai.fabric.platform.backend.deployment.model.DeploymentTemplateSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentServiceConfigModelSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentServiceNavigationSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSecretUsageSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSecurityGovernanceSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentTenantBindingSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentVerificationRunSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentVerificationSnapshotSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentVersionSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentWorkspaceAccessSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentWorkspaceDraftSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentWorkspaceLifecycleSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentWorkspaceSummary;
import com.ai.fabric.platform.backend.deployment.model.DraftValidationIssue;
import com.ai.fabric.platform.backend.deployment.model.DraftValidationResponse;
import com.ai.fabric.platform.backend.deployment.model.ProbeDeploymentProviderConnectivityRequest;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningPlanSummary;
import com.ai.fabric.platform.backend.deployment.model.UpdateDeploymentTenantBindingRequest;
import com.ai.fabric.platform.backend.deployment.model.UpdateDeploymentSourceRequest;
import com.ai.fabric.platform.backend.deployment.model.UpdateDeploymentGuardrailsRequest;
import com.ai.fabric.platform.backend.deployment.model.UpdateDeploymentDraftRequest;
import com.ai.fabric.platform.backend.deployment.model.UpdateDeploymentCuratedModuleRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentDraftRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentPromptRevisionRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVerificationRunRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.ai.fabric.platform.backend.customerselfservice.repository.CustomerOfferDeploymentRepository;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import com.ai.fabric.platform.backend.tenant.service.PlatformCustomerConsumerService;
import com.ai.fabric.platform.backend.tenant.service.PlatformCustomerTenantService;
import com.ai.fabric.platform.backend.vectorization.entity.VectorizationPlanEntity;
import com.ai.fabric.platform.backend.vectorization.repository.VectorizationPlanRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
public class DeploymentService {
    @Autowired
    private ReviewedSkillCatalog skills;
    @Autowired(required = false)
    private ProductionRecoveryReview productionRecovery;
    @Autowired
    private FleetLedger fleetLedger;
    @Autowired
    private FleetEmbeddedContinuation embeddedContinuation;

    @Autowired
    private CustomerEnvironmentQuotaService environmentQuota;
    @Autowired(required = false)
    private MilvusTokenRuntimeArtifactGate milvusTokenArtifacts;
    @Autowired(required = false)
    private StandaloneConversationRuntimeArtifactGate standaloneConversationArtifacts;
    @Autowired(required = false)
    private DeploymentAiStateStorageBindingService aiStateStorageBindings;

    private final DeploymentRepository deploymentRepository;
    private final DeploymentDraftRepository draftRepository;
    private final DeploymentPromptRevisionRepository promptRevisionRepository;
    private final DeploymentVersionRepository versionRepository;
    private final DeploymentReleaseRepository releaseRepository;
    private final DeploymentVerificationRunRepository verificationRunRepository;
    private final DeploymentConfigCompiler deploymentConfigCompiler;
    private final DeploymentDraftValidationService deploymentDraftValidationService;
    private final DeploymentProvisioningService deploymentProvisioningService;
    private final RailwayProvisioningPlanService railwayProvisioningPlanService;
    private final DeploymentReleaseVerificationService deploymentReleaseVerificationService;
    private final DeploymentReleaseExecutionService deploymentReleaseExecutionService;
    private final DeploymentServiceConfigModelService deploymentServiceConfigModelService;
    private final DeploymentServiceNavigationService deploymentServiceNavigationService;
    private final DeploymentProductionReadinessScorecardService deploymentProductionReadinessScorecardService;
    private final DeploymentProviderConnectivityService deploymentProviderConnectivityService;
    private final DeploymentSecretUsageService deploymentSecretUsageService;
    private final DeploymentSecurityGovernanceService deploymentSecurityGovernanceService;
    private final DeploymentSourceOfTruthService deploymentSourceOfTruthService;
    private final DeploymentSourceResolver deploymentSourceResolver;
    private final DeploymentAccessService deploymentAccessService;
    private final DeploymentAssignmentService deploymentAssignmentService;
    private final DeploymentOperationApprovalService deploymentOperationApprovalService;
    private final DeploymentDeletionService deploymentDeletionService;
    private final DeploymentCuratedModuleCatalogService deploymentCuratedModuleCatalogService;
    private final PlatformCustomerTenantService platformCustomerTenantService;
    private final PlatformCustomerConsumerService platformCustomerConsumerService;
    private final PlatformProvisioningProperties provisioningProperties;

    @org.springframework.beans.factory.annotation.Value("${platform.brain.default-connector-placement:EMBEDDED}")
    private ConnectorPlacement newBrainConnectorPlacement = ConnectorPlacement.EMBEDDED;
    private final PlatformAuditService platformAuditService;
    private final EntityConfigContractService entityConfigContractService;
    private final DeploymentBehaviorCatalogService deploymentBehaviorCatalogService;
    private final DeploymentSourceArtifactService deploymentSourceArtifactService;
    private final DeploymentSourceCapabilityManifestService sourceCapabilityManifestService;
    private final DeploymentRuntimeAuthorityService runtimeAuthorityService;
    private final CustomerOfferDeploymentRepository customerOfferDeploymentRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    private DeploymentDocumentBindingResolver documentBindingResolver;

    @Autowired
    private DeploymentTargetContextService deploymentTargetContexts;

    @Autowired
    private org.springframework.context.ApplicationEventPublisher releaseEvents;

    @Autowired
    private com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationResolver externalIntegrations;

    @Autowired
    private com.ai.fabric.platform.backend.customerselfservice.service.CustomerSelfServiceOperationBoundary offerBoundary;

    @Autowired
    private com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsService deploymentOperations;

    @Autowired
    private com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService targetMutations;
    @Autowired
    private com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceDeploymentSecurityProjectionService workspaceSecurityProjection;
    private VectorizationPlanRepository vectorizationPlanRepository;

    private final List<DeploymentTemplateSummary> templates = List.of(
        template("managed-configuration-assistant", "Configuration Assistant",
            "Configured authoring specialists with scoped draft tools.",
            "openai", "openai", "memory"),
        template(
            "custom-start-from-scratch",
            "Custom / Start from scratch",
            "Neutral editable starter preset. The platform seeds safe defaults so the draft is valid immediately, but you can change providers, embeddings, vector backend, and security settings after create.",
            "openai",
            "openai",
            "lucene"
        ),
        template(
            "dev-openai-lucene",
            "OpenAI / Lucene",
            "Deployment-verified OpenAI stack using platform-managed runtime and local Lucene search.",
            "openai",
            "openai",
            "lucene"
        ),
        template(
            "dev-openai-memory",
            "OpenAI / Memory",
            "Deployment-verified OpenAI stack using runtime-local in-memory vectors for low-friction validation and proof-of-concept work.",
            "openai",
            "openai",
            "memory"
        ),
        template(
            "dev-openai-qdrant",
            "OpenAI / Qdrant Cloud",
            "Deployment-verified OpenAI stack with a platform-managed Qdrant Cloud cluster and managed vectorization runner. The platform can create a cluster or reconcile one with verified creation ownership, issue a deployment-scoped database key, reconcile owned collections, and attach a source-driven indexing worker automatically.",
            "openai",
            "openai",
            "qdrant",
            true,
            "MANAGED_CLOUD_CLUSTER",
            "After create, open Providers to choose the Qdrant Cloud region and Vectorization to configure the source. Apply will create or reuse a deployment-owned Qdrant Cloud cluster, one collection per configured entity type, and a managed vectorization runner."
        ),
        template(
            "dev-openai-pinecone",
            "OpenAI / Pinecone",
            "Deployment-verified OpenAI stack with a platform-managed Pinecone serverless index. The platform creates or reconciles the index and binds runtime to the resolved host automatically.",
            "openai",
            "openai",
            "pinecone",
            true,
            "MANAGED_SERVERLESS_INDEX",
            "After create, review the Pinecone cloud and region. Apply will create or reconcile the serverless index and bind runtime to the managed host when PINECONE_API_KEY is configured."
        ),
        template(
            "dev-openai-weaviate",
            "OpenAI / Weaviate Cloud",
            "Deployment-verified OpenAI stack for an existing Weaviate Cloud or other operator-managed Weaviate endpoint.",
            "openai",
            "openai",
            "weaviate"
        ),
        template(
            "dev-openai-milvus",
            "OpenAI / Zilliz Cloud",
            "Deployment-verified OpenAI stack with a platform-managed Zilliz Cloud cluster for Milvus.",
            "openai",
            "openai",
            "milvus",
            true,
            "MANAGED_ZILLIZ_CLOUD_CLUSTER",
            "After create, open Providers to choose the Zilliz Cloud project, region, and plan. Apply will create or reuse a deployment-owned Zilliz Cloud cluster and bind deployment-scoped Milvus runtime credentials automatically."
        ),
        template(
            "dev-azure-pinecone",
            "Azure / Pinecone",
            "Azure OpenAI with a platform-managed Pinecone serverless index. The platform creates or reconciles the index in your connected Pinecone project and binds runtime to the resolved host automatically.",
            "azure",
            "azure",
            "pinecone",
            true,
            "MANAGED_SERVERLESS_INDEX",
            "After create, review the Pinecone region and keep the generated index name or change it. Apply will create or reconcile the serverless index and bind runtime to the managed host when PINECONE_API_KEY is configured."
        ),
        template(
            "dev-anthropic-lucene",
            "Anthropic / Lucene",
            "Anthropic generation with ONNX embeddings and Lucene for a simple managed deployment path.",
            "anthropic",
            "onnx",
            "lucene"
        ),
        template(
            "dev-cohere-weaviate",
            "Cohere / Weaviate Cloud",
            "Cohere generation and embeddings with a Weaviate Cloud or other operator-managed Weaviate cluster.",
            "cohere",
            "cohere",
            "weaviate"
        ),
        template(
            "dev-gemini-milvus",
            "Gemini / Zilliz Cloud",
            "Gemini generation and embeddings with a platform-managed Zilliz Cloud cluster for Milvus.",
            "gemini",
            "gemini",
            "milvus",
            true,
            "MANAGED_ZILLIZ_CLOUD_CLUSTER",
            "After create, open Providers to choose the Zilliz Cloud project, region, and plan. Apply will create or reuse a deployment-owned Zilliz Cloud cluster and bind deployment-scoped Milvus runtime credentials automatically."
        )
    );

    public DeploymentService(DeploymentRepository deploymentRepository,
                             DeploymentDraftRepository draftRepository,
                             DeploymentPromptRevisionRepository promptRevisionRepository,
                             DeploymentVersionRepository versionRepository,
                             DeploymentReleaseRepository releaseRepository,
                             DeploymentVerificationRunRepository verificationRunRepository,
                             DeploymentConfigCompiler deploymentConfigCompiler,
                             DeploymentDraftValidationService deploymentDraftValidationService,
                             DeploymentProvisioningService deploymentProvisioningService,
                             RailwayProvisioningPlanService railwayProvisioningPlanService,
                             DeploymentReleaseVerificationService deploymentReleaseVerificationService,
                             DeploymentReleaseExecutionService deploymentReleaseExecutionService,
                             DeploymentServiceConfigModelService deploymentServiceConfigModelService,
                             DeploymentServiceNavigationService deploymentServiceNavigationService,
                             DeploymentProductionReadinessScorecardService deploymentProductionReadinessScorecardService,
                             DeploymentProviderConnectivityService deploymentProviderConnectivityService,
                             DeploymentSecretUsageService deploymentSecretUsageService,
                             DeploymentSecurityGovernanceService deploymentSecurityGovernanceService,
                             DeploymentSourceOfTruthService deploymentSourceOfTruthService,
                             DeploymentSourceResolver deploymentSourceResolver,
                             DeploymentAccessService deploymentAccessService,
                             DeploymentAssignmentService deploymentAssignmentService,
                             DeploymentOperationApprovalService deploymentOperationApprovalService,
                             DeploymentDeletionService deploymentDeletionService,
                             DeploymentCuratedModuleCatalogService deploymentCuratedModuleCatalogService,
                             PlatformCustomerTenantService platformCustomerTenantService,
                             PlatformCustomerConsumerService platformCustomerConsumerService,
                             PlatformProvisioningProperties provisioningProperties,
                             PlatformAuditService platformAuditService,
                             EntityConfigContractService entityConfigContractService,
                             DeploymentBehaviorCatalogService deploymentBehaviorCatalogService,
                             DeploymentSourceArtifactService deploymentSourceArtifactService,
                             DeploymentSourceCapabilityManifestService sourceCapabilityManifestService,
                             DeploymentRuntimeAuthorityService runtimeAuthorityService,
                             CustomerOfferDeploymentRepository customerOfferDeploymentRepository,
                             ObjectMapper objectMapper) {
        this.deploymentRepository = deploymentRepository;
        this.draftRepository = draftRepository;
        this.promptRevisionRepository = promptRevisionRepository;
        this.versionRepository = versionRepository;
        this.releaseRepository = releaseRepository;
        this.verificationRunRepository = verificationRunRepository;
        this.deploymentConfigCompiler = deploymentConfigCompiler;
        this.deploymentDraftValidationService = deploymentDraftValidationService;
        this.deploymentProvisioningService = deploymentProvisioningService;
        this.railwayProvisioningPlanService = railwayProvisioningPlanService;
        this.deploymentReleaseVerificationService = deploymentReleaseVerificationService;
        this.deploymentReleaseExecutionService = deploymentReleaseExecutionService;
        this.deploymentServiceConfigModelService = deploymentServiceConfigModelService;
        this.deploymentServiceNavigationService = deploymentServiceNavigationService;
        this.deploymentProductionReadinessScorecardService = deploymentProductionReadinessScorecardService;
        this.deploymentProviderConnectivityService = deploymentProviderConnectivityService;
        this.deploymentSecretUsageService = deploymentSecretUsageService;
        this.deploymentSecurityGovernanceService = deploymentSecurityGovernanceService;
        this.deploymentSourceOfTruthService = deploymentSourceOfTruthService;
        this.deploymentSourceResolver = deploymentSourceResolver;
        this.deploymentAccessService = deploymentAccessService;
        this.deploymentAssignmentService = deploymentAssignmentService;
        this.deploymentOperationApprovalService = deploymentOperationApprovalService;
        this.deploymentDeletionService = deploymentDeletionService;
        this.deploymentCuratedModuleCatalogService = deploymentCuratedModuleCatalogService;
        this.platformCustomerTenantService = platformCustomerTenantService;
        this.platformCustomerConsumerService = platformCustomerConsumerService;
        this.provisioningProperties = provisioningProperties;
        this.platformAuditService = platformAuditService;
        this.entityConfigContractService = entityConfigContractService;
        this.deploymentBehaviorCatalogService = deploymentBehaviorCatalogService;
        this.deploymentSourceArtifactService = deploymentSourceArtifactService;
        this.sourceCapabilityManifestService = sourceCapabilityManifestService;
        this.runtimeAuthorityService = runtimeAuthorityService;
        this.customerOfferDeploymentRepository = customerOfferDeploymentRepository;
        this.objectMapper = objectMapper;
    }

    public List<DeploymentTemplateSummary> listTemplates() {
        return templates.stream().filter(template -> !"managed-configuration-assistant".equals(template.id())).toList();
    }

    public List<DeploymentBehaviorSummary> listDeploymentBehaviors() {
        return deploymentBehaviorCatalogService.list();
    }

    public List<DeploymentExecutionExtensionSummary> listDeploymentExecutionExtensions() {
        return deploymentBehaviorCatalogService.listExecutionExtensions();
    }

    public List<DeploymentSourceArtifactSummary> listCompatibleSourceArtifacts(String deploymentId, String versionId) {
        return compatibleSourceArtifacts(deploymentId,versionId,null);
    }

    boolean compatibleDocumentRollback(FleetRollback.Predecessor original) {
        var docs = fleetDocuments(original.deployment(),original.target());
        return docs!=null && docs.previous().artifact().equals(original.artifact())
            && compatibleSourceArtifacts(original.deployment(),original.version(),original.artifact()).stream()
                .anyMatch(a -> original.artifact().equals(a.id()) && docs.previous().digest().equals(a.imageDigest())
                    && ProductionRecoveryReview.DOCUMENT_RUNTIME.equals(a.serviceName()));
    }

    private List<DeploymentSourceArtifactSummary> compatibleSourceArtifacts(String deploymentId, String versionId,
                                                                          String retainedArtifact) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        deploymentAccessService.requireDeploymentOperatorAccess(deployment);
        DeploymentVersionEntity version = versionRepository.findById(versionId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Version not found: " + versionId));
        return compatibleSourceArtifacts(deployment,version,retainedArtifact);
    }

    boolean compatibleFleetCandidate(DeploymentEntity deployment, DeploymentVersionEntity version, String artifact) {
        deploymentAccessService.requireDeploymentOperatorAccess(deployment);
        return compatibleSourceArtifacts(deployment,version,null).stream().anyMatch(a -> artifact.equals(a.id()));
    }

    private List<DeploymentSourceArtifactSummary> compatibleSourceArtifacts(DeploymentEntity deployment,
                                                                          DeploymentVersionEntity version,
                                                                          String retainedArtifact) {
        if (!deployment.getId().equals(version.getDeploymentId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Version does not belong to deployment: " + deployment.getId());
        }
        JsonNode behaviorConfig = readJson(version.getBehaviorConfigJson());
        DeploymentBehaviorCatalogService.Validation validation = deploymentBehaviorCatalogService.validate(
            behaviorConfig,
            deployment.getBehaviorType()
        );
        if (!validation.valid()) {
            throw new ResponseStatusException(CONFLICT, validation.message());
        }
        DeploymentBehaviorCatalogService.RuntimeRequirements requirements =
            deploymentBehaviorCatalogService.releaseRequirements(behaviorConfig);
        return deploymentSourceArtifactService.list(null).stream()
            .filter(artifact -> artifact.promotedAt() != null)
            .filter(artifact -> !ProductionRecoveryReview.DOCUMENT_RUNTIME.equals(artifact.serviceName())
                || retainedArtifact!=null && retainedArtifact.equals(artifact.id()))
            .filter(artifact -> DeploymentSourceArtifactRole.RUNTIME.name().equals(artifact.artifactRole()))
            .filter(artifact -> sourceArtifactSupports(artifact, version, requirements))
            .toList();
    }

    private boolean sourceArtifactSupports(DeploymentSourceArtifactSummary artifact,
                                           DeploymentVersionEntity version,
                                           DeploymentBehaviorCatalogService.RuntimeRequirements requirements) {
        try {
            if (StandaloneConversationRuntimeArtifactGate.required(readJson(version.getProviderConfigJson()))) {
                if (standaloneConversationArtifacts == null) return false;
                standaloneConversationArtifacts.require(version, artifact.id());
            }
            boolean documentKnowledgeRequired = requiresDocumentKnowledge(version);
            boolean externalHttpIntegrationRequired = requiresExternalHttpIntegration(version);
            boolean customerBackendIngestionRequired = requiresCustomerBackendIngestion(version);
            boolean managedMcpRequired = com.ai.fabric.platform.backend.mcp.runtime.McpConnectionReadiness.required(readJson(version.getActionsConfigJson()));
            boolean decisionRecoveryRequired = DeploymentDecisionRecoveryConfig.requested(readJson(version.getProviderConfigJson()));
            boolean autonomyRequired = DeploymentConversationalAutonomyConfig.enabled(readJson(version.getProviderConfigJson()));
            boolean profiledRetrievalRequired = KnowledgeRetrievalSettings.profileEnabled(readJson(version.getProviderConfigJson()));
            if (artifact.capabilityManifest() == null || artifact.capabilityManifest().isEmpty()) {
                return !requirements.capabilityManifestRequired()
                    && !documentKnowledgeRequired
                    && !externalHttpIntegrationRequired
                    && !customerBackendIngestionRequired
                    && !managedMcpRequired
                    && !decisionRecoveryRequired
                    && !autonomyRequired
                    && !profiledRetrievalRequired;
            }
            DeploymentSourceCapabilityManifestService.NormalizedCapabilityManifest normalized =
                sourceCapabilityManifestService.normalize(artifact.capabilityManifest());
            if (!StringUtils.hasText(artifact.capabilityManifestHash())
                || !artifact.capabilityManifestHash().equals(normalized.hash())) {
                return false;
            }
            if (!version.getAiFabricFrameworkVersion().equals(
                artifact.capabilityManifest().path("aiFabricVersion").asText("")
            )) {
                return false;
            }
            sourceCapabilityManifestService.requireSupports(artifact.capabilityManifest(), requirements);
            if (managedMcpRequired) sourceCapabilityManifestService.requireManagedMcpSupport(artifact.capabilityManifest());
            if (decisionRecoveryRequired) DeploymentDecisionRecoveryConfig.requireSupport(artifact.capabilityManifest());
            if (autonomyRequired) DeploymentConversationalAutonomyConfig.requireSupport(
                artifact.capabilityManifest(), readJson(version.getProviderConfigJson()));
            KnowledgeRetrievalSettings.requireRuntimeSupport(readJson(version.getProviderConfigJson()), artifact.capabilityManifest());
            if (documentKnowledgeRequired) {
                sourceCapabilityManifestService.requireDocumentKnowledgeSupport(artifact.capabilityManifest());
            }
            if (externalHttpIntegrationRequired) {
                sourceCapabilityManifestService.requireExternalHttpIntegrationSupport(artifact.capabilityManifest());
            }
            if (customerBackendIngestionRequired) {
                sourceCapabilityManifestService.requireCustomerBackendIngestionSupport(artifact.capabilityManifest());
            }
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private DeploymentTemplateSummary template(String id,
                                               String name,
                                               String description,
                                               String llmProvider,
                                               String embeddingProvider,
                                               String vectorStrategy) {
        return template(
            id,
            name,
            description,
            llmProvider,
            embeddingProvider,
            vectorStrategy,
            false,
            "NONE",
            "This template uses the selected provider/vector stack without platform-managed external vector resource creation by default."
        );
    }

    private DeploymentTemplateSummary template(String id,
                                               String name,
                                               String description,
                                               String llmProvider,
                                               String embeddingProvider,
                                               String vectorStrategy,
                                               boolean managedVectorProvisioningDefault,
                                               String managedVectorProvisioningMode,
                                               String managedVectorProvisioningSummary) {
        return new DeploymentTemplateSummary(
            id,
            name,
            description,
            llmProvider,
            embeddingProvider,
            vectorStrategy,
            ManagedDeploymentProfileCatalog.RUNTIME_PROFILE_MANAGED,
            ManagedDeploymentProfileCatalog.CONNECTOR_PROFILE_HOSTED,
            managedVectorProvisioningDefault,
            managedVectorProvisioningMode,
            managedVectorProvisioningSummary
        );
    }

    public List<DeploymentCuratedModuleSummary> listCuratedModules() {
        return deploymentCuratedModuleCatalogService.listModules();
    }

    public List<DeploymentSummary> listDeployments() {
        return listDeployments(false);
    }

    public List<DeploymentSummary> listDeployments(boolean includeArchived) {
        List<DeploymentEntity> deployments = selectDeployments(includeArchived);
        Map<String, DeploymentTenantBindingSummary> bindings = platformCustomerTenantService.summarizeBindings(deployments);
        return deployments.stream()
            .map(deployment -> toSummary(deployment, bindings.get(deployment.getId())))
            .toList();
    }

    public List<DeploymentOverviewSummary> listDeploymentOverviews(boolean includeArchived) {
        List<DeploymentEntity> deployments = selectDeployments(includeArchived);
        Map<String, DeploymentTenantBindingSummary> bindings = platformCustomerTenantService.summarizeBindings(deployments);
        return deployments.stream()
            .map(deployment -> toOverview(deployment, bindings.get(deployment.getId())))
            .toList();
    }

    public DeploymentOverviewSummary getDeploymentOverview(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        return toOverview(getDeployment(deploymentId));
    }

    public DeploymentOverviewSummary getDeploymentOverviewForExternalResolution(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        return toOverview(deployment);
    }

    public DeploymentWorkspaceSummary getDeploymentWorkspace(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        List<DeploymentVersionEntity> versions = versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId);
        List<DeploymentReleaseEntity> releases = releaseRepository.findByDeploymentIdOrderByCreatedAtDesc(deploymentId);
        List<DeploymentVerificationRunEntity> verificationRuns = verificationRunRepository
            .findByDeploymentIdOrderByCreatedAtDesc(deploymentId);
        DeploymentWorkspaceAccessSummary access = deploymentAccessService.summarizeAccess(deployment);

        DeploymentVersionEntity latestVersion = versions.stream().findFirst().orElse(null);
        DeploymentVersionEntity liveVersion = deployment.getActiveVersionId() == null
            ? null
            : versionRepository.findById(deployment.getActiveVersionId()).orElse(null);
        DeploymentReleaseEntity latestRelease = releases.stream().findFirst().orElse(null);
        DeploymentReleaseEntity liveRelease = liveVersion == null
            ? null
            : releaseRepository.findTopByDeploymentIdAndDeploymentVersionIdOrderByCreatedAtDesc(
                deploymentId,
                liveVersion.getId()
            ).orElse(null);

        return new DeploymentWorkspaceSummary(
            toOverview(deployment),
            templateForId(deployment.getTemplateId()),
            access,
            toWorkspaceDraftSummary(draft),
            toWorkspaceLifecycleSummary(draft, latestVersion, liveVersion, latestRelease, liveRelease),
            latestVersion == null ? null : toVersionSummary(latestVersion),
            latestRelease == null ? null : toReleaseSummary(latestRelease),
            verificationRuns.stream().findFirst().map(this::toVerificationRunSummary).orElse(null),
            versions.size(),
            releases.size(),
            verificationRuns.size(),
            hasExternalDocumentDataset(readJson(draft.getMarketplaceDatasetConfigJson())),
            liveVersion != null && requiresDocumentKnowledge(liveVersion),
            hasExternalHttpDataset(readJson(draft.getMarketplaceDatasetConfigJson())),
            liveVersion != null && requiresExternalHttpIntegration(liveVersion),
            hasConversationHandover(readJson(draft.getBehaviorConfigJson())),
            liveVersion != null && hasConversationHandover(readJson(liveVersion.getBehaviorConfigJson()))
        );
    }

    public DeploymentConfigDiffCenterSummary getDeploymentConfigDiffCenter(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        List<DeploymentVersionEntity> versions = versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId);
        DeploymentVersionEntity latestVersion = versions.stream().findFirst().orElse(null);
        DeploymentVersionEntity liveVersion = deployment.getActiveVersionId() == null
            ? null
            : versionRepository.findById(deployment.getActiveVersionId()).orElse(null);
        DeploymentTemplateSummary template = templateForId(deployment.getTemplateId());
        DeploymentSourceSummary source = deploymentSourceResolver.summarize(deployment);

        List<DeploymentConfigSectionDiffSummary> sections = new ArrayList<>();
        sections.add(sectionDiff(
            "actions",
            "Actions catalog",
            actionsSummary(readJson(draft.getActionsConfigJson())),
            latestVersion == null ? null : actionsSummary(readJson(latestVersion.getActionsConfigJson())),
            liveVersion == null ? null : actionsSummary(readJson(liveVersion.getActionsConfigJson())),
            draft.getActionsConfigJson(),
            latestVersion == null ? null : latestVersion.getActionsConfigJson(),
            liveVersion == null ? null : liveVersion.getActionsConfigJson()
        ));
        sections.add(sectionDiff(
            "entities",
            "Entity model",
            entitiesSummary(readJson(draft.getEntityConfigJson())),
            latestVersion == null ? null : entitiesSummary(readJson(latestVersion.getEntityConfigJson())),
            liveVersion == null ? null : entitiesSummary(readJson(liveVersion.getEntityConfigJson())),
            draft.getEntityConfigJson(),
            latestVersion == null ? null : latestVersion.getEntityConfigJson(),
            liveVersion == null ? null : liveVersion.getEntityConfigJson()
        ));
        sections.add(sectionDiff(
            "routing",
            "Actions routing",
            routingSummary(readJson(draft.getRoutingConfigJson())),
            latestVersion == null ? null : routingSummary(readJson(latestVersion.getRoutingConfigJson())),
            liveVersion == null ? null : routingSummary(readJson(liveVersion.getRoutingConfigJson())),
            draft.getRoutingConfigJson(),
            latestVersion == null ? null : latestVersion.getRoutingConfigJson(),
            liveVersion == null ? null : liveVersion.getRoutingConfigJson()
        ));
        sections.add(sectionDiff(
            "providers",
            "Provider posture",
            providerSummary(readJson(draft.getProviderConfigJson())),
            latestVersion == null ? null : providerSummary(readJson(latestVersion.getProviderConfigJson())),
            liveVersion == null ? null : providerSummary(readJson(liveVersion.getProviderConfigJson())),
            draft.getProviderConfigJson(),
            latestVersion == null ? null : latestVersion.getProviderConfigJson(),
            liveVersion == null ? null : liveVersion.getProviderConfigJson()
        ));
        sections.add(sectionDiff(
            "security",
            "Security posture",
            securitySummary(readJson(draft.getSecurityConfigJson())),
            latestVersion == null ? null : securitySummary(readJson(latestVersion.getSecurityConfigJson())),
            liveVersion == null ? null : securitySummary(readJson(liveVersion.getSecurityConfigJson())),
            draft.getSecurityConfigJson(),
            latestVersion == null ? null : latestVersion.getSecurityConfigJson(),
            liveVersion == null ? null : liveVersion.getSecurityConfigJson()
        ));
        sections.add(sectionDiff(
            "prompts",
            "Prompt bundle",
            promptSummary(readJson(draft.getPromptConfigJson())),
            latestVersion == null ? null : promptSummary(readJson(latestVersion.getPromptConfigJson())),
            liveVersion == null ? null : promptSummary(readJson(liveVersion.getPromptConfigJson())),
            draft.getPromptConfigJson(),
            latestVersion == null ? null : latestVersion.getPromptConfigJson(),
            liveVersion == null ? null : liveVersion.getPromptConfigJson()
        ));

        JsonNode draftBehavior = readJson(draft.getBehaviorConfigJson());
        JsonNode publishedBehavior = latestVersion == null ? null : readJson(latestVersion.getBehaviorConfigJson());
        JsonNode appliedBehavior = liveVersion == null ? null : readJson(liveVersion.getBehaviorConfigJson());
        if (SkillBindings.bound(draftBehavior) || SkillBindings.bound(publishedBehavior) || SkillBindings.bound(appliedBehavior)) {
            sections.add(sectionDiff("skills", "Reviewed skills",
                SkillBindings.summary(draftBehavior), SkillBindings.summary(publishedBehavior), SkillBindings.summary(appliedBehavior),
                SkillBindings.comparison(draftBehavior), SkillBindings.comparison(publishedBehavior),
                SkillBindings.comparison(appliedBehavior)));
        }
        var draftCapabilities = ExternalWorkerBinding.specialistSummary(draftBehavior);
        var publishedCapabilities = ExternalWorkerBinding.specialistSummary(publishedBehavior);
        var appliedCapabilities = ExternalWorkerBinding.specialistSummary(appliedBehavior);
        if (java.util.stream.Stream.of(draftBehavior, publishedBehavior, appliedBehavior)
            .anyMatch(config -> !ExternalWorkerBinding.profiles(config).isEmpty())) {
            sections.add(sectionDiff("externalSpecialists", "External specialists",
                draftCapabilities, publishedCapabilities, appliedCapabilities,
                draftCapabilities, publishedCapabilities, appliedCapabilities));
        }
        long draftDriftCount = sections.stream()
            .filter(section -> !"ALIGNED".equals(section.driftState()))
            .count();

        return new DeploymentConfigDiffCenterSummary(
            deployment.getId(),
            deployment.getName(),
            deployment.getEnvironmentName(),
            new DeploymentConfigReferenceSummary(
                "DRAFT",
                draft.getId(),
                "Draft r" + draft.getRevisionNumber(),
                null,
                draft.getUpdatedAt(),
                true
            ),
            latestVersion == null
                ? new DeploymentConfigReferenceSummary("LATEST_PUBLISHED", null, "Not published", null, null, false)
                : new DeploymentConfigReferenceSummary(
                    "LATEST_PUBLISHED",
                    latestVersion.getId(),
                    latestVersion.getVersionLabel(),
                    latestVersion.getConfigHash(),
                    latestVersion.getPublishedAt(),
                    true
                ),
            liveVersion == null
                ? new DeploymentConfigReferenceSummary("LIVE", null, "Not applied", null, null, false)
                : new DeploymentConfigReferenceSummary(
                    "LIVE",
                    liveVersion.getId(),
                    liveVersion.getVersionLabel(),
                    liveVersion.getConfigHash(),
                    liveVersion.getPublishedAt(),
                    true
                ),
            new DeploymentConfigTemplateSourceSummary(
                template.id(),
                template.name(),
                template.description(),
                template.llmProvider(),
                template.embeddingProvider(),
                template.vectorStrategy(),
                template.managedVectorProvisioningDefault()
                    && ManagedDeploymentProfileCatalog.supportsPlatformManagedVector(template.vectorStrategy())
                    ? ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED
                    : ManagedDeploymentProfileCatalog.defaultVectorProvisioningMode(template.vectorStrategy(), false),
                template.runtimeProfile(),
                template.connectorProfile(),
                source.repository(),
                source.branch(),
                source.repositoryOverride(),
                source.branchOverride(),
                source.overrideActive()
            ),
            sections,
            summarizeConfigDiffCenter(latestVersion, liveVersion, draftDriftCount, sections.size())
        );
    }

    public DeploymentServiceConfigModelSummary getDeploymentServiceConfigModel(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        DeploymentVersionEntity latestVersion = versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId).stream()
            .findFirst()
            .orElse(null);
        return deploymentServiceConfigModelService.build(
            deployment,
            draft,
            latestVersion,
            templateForId(deployment.getTemplateId()),
            deploymentSourceResolver.summarize(deployment)
        );
    }

    public DeploymentSecretUsageSummary getDeploymentSecretUsage(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        return deploymentSecretUsageService.build(deployment.getId(), draft);
    }

    public DeploymentSecretUsageSummary getScopedDeploymentSecretUsage(String deploymentId, String versionId, String targetProfileId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        deploymentAccessService.requireDeploymentOperatorAccess(deployment);
        if (versionId == null || versionId.isBlank() || targetProfileId == null || targetProfileId.isBlank()
            || !versionId.equals(versionId.strip()) || !targetProfileId.equals(targetProfileId.strip())) {
            throw new ResponseStatusException(BAD_REQUEST, "SECRET_USAGE_PUBLISHED_VERSION_AND_TARGET_REQUIRED");
        }
        DeploymentVersionEntity version = versionRepository.findById(versionId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "SECRET_USAGE_VERSION_NOT_FOUND"));
        if (!deploymentId.equals(version.getDeploymentId()) || !"PUBLISHED".equals(version.getStatus())) {
            throw new ResponseStatusException(CONFLICT, "SECRET_USAGE_PUBLISHED_VERSION_SCOPE_REQUIRED");
        }
        DeploymentTargetProfileEntity target = deploymentProvisioningService.selectedTargetProfile(targetProfileId);
        if (target == null || !target.isActive() || !targetProfileId.equals(target.getId())) {
            throw new ResponseStatusException(CONFLICT, "SECRET_USAGE_ACTIVE_TARGET_REQUIRED");
        }
        return deploymentSecretUsageService.build(deployment, resolveActiveDraft(deployment), version, targetProfileId);
    }

    public DeploymentProductionReadinessScorecardSummary getDeploymentProductionReadinessScorecard(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        return deploymentProductionReadinessScorecardService.build(
            deployment,
            draft,
            templateForId(deployment.getTemplateId())
        );
    }

    public DeploymentProviderConnectivitySummary getDeploymentProviderConnectivity(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        return deploymentProviderConnectivityService.probe(deployment, draft);
    }

    public DeploymentProviderConnectivitySummary probeDeploymentProviderConnectivity(String deploymentId,
                                                                                     ProbeDeploymentProviderConnectivityRequest request) {
        DeploymentEntity deployment = getDeploymentForEditorAction(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        JsonNode providerConfig = request == null || request.providerConfig() == null
            ? readJson(draft.getProviderConfigJson())
            : request.providerConfig();
        return deploymentProviderConnectivityService.probe(
            deployment.getId(),
            deployment.getName(),
            providerConfig,
            readJson(draft.getEntityConfigJson())
        );
    }

    public DeploymentServiceNavigationSummary getDeploymentServiceNavigation(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        DeploymentVersionEntity latestVersion = versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId).stream()
            .findFirst()
            .orElse(null);
        DeploymentVersionEntity liveVersion = deployment.getActiveVersionId() == null
            ? null
            : versionRepository.findById(deployment.getActiveVersionId()).orElse(null);
        DeploymentReleaseEntity latestRelease = releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
            .orElse(null);
        return deploymentServiceNavigationService.build(
            deployment,
            draft,
            templateForId(deployment.getTemplateId()),
            latestVersion,
            liveVersion,
            latestRelease
        );
    }

    public DeploymentSecurityGovernanceSummary getDeploymentSecurityGovernance(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        return deploymentSecurityGovernanceService.build(deployment, draft);
    }

    public DeploymentSourceOfTruthSummary getDeploymentSourceOfTruth(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        deployment = getDeployment(deploymentId);
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        DeploymentVersionEntity latestVersion = versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId).stream()
            .findFirst()
            .orElse(null);
        DeploymentVersionEntity liveVersion = deployment.getActiveVersionId() == null
            ? null
            : versionRepository.findById(deployment.getActiveVersionId()).orElse(null);
        DeploymentReleaseEntity latestRelease = releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
            .orElse(null);
        return deploymentSourceOfTruthService.build(
            deployment,
            draft,
            templateForId(deployment.getTemplateId()),
            latestVersion,
            liveVersion,
            latestRelease,
            latestRelease == null ? null : toReleaseSummary(latestRelease)
        );
    }

    @Transactional
    public DeploymentSummary createDeployment(CreateDeploymentRequest request) {
        return createDeployment(request, true);
    }

    @Transactional
    public DeploymentSummary createDeploymentConfiguration(CreateDeploymentRequest request) {
        return createDeployment(request, false);
    }

    private DeploymentSummary createDeployment(CreateDeploymentRequest request, boolean seedVectorizationPlan) {
        return createDeployment(request, seedVectorizationPlan, null);
    }

    @Transactional
    public DeploymentSummary createManagedConfigurationAssistant(String environment,
        com.ai.fabric.platform.backend.assistant.AuthoringProperties settings,
        com.ai.fabric.platform.backend.assistant.ConfigurationAssistantTemplate assistantTemplate) {
        var principal = com.ai.fabric.platform.backend.security.PlatformSecurityContext.currentPrincipal();
        if (principal == null || principal.role() != com.ai.fabric.platform.backend.security.PlatformRole.PLATFORM_ADMIN)
            throw new ResponseStatusException(FORBIDDEN, "Managed assistant installation requires a Platform administrator.");
        var existing = deploymentRepository.findById(settings.getDeploymentId());
        if (existing.isPresent()) {
            var deployment = deploymentAccessService.requireDeploymentAdminAccess(existing.get());
            if (!settings.getCustomerId().equals(deployment.getCustomerId()) || !settings.getTenantId().equals(deployment.getTenantId())
                || !environment.equals(deployment.getEnvironmentName())) throw new ResponseStatusException(CONFLICT, "Managed assistant ownership changed.");
            return toSummary(deployment);
        }
        var created = createDeployment(new CreateDeploymentRequest("Build with AI", environment, "managed-configuration-assistant", null,
            null, settings.getCustomerId(), settings.getTenantId(), "CONVERSATIONAL"), false, settings.getDeploymentId());
        var draft = resolveActiveDraft(deploymentRepository.findById(created.id()).orElseThrow());
        var provider = (ObjectNode) readJson(draft.getProviderConfigJson());
        provider.put("openaiModel", "gpt-5.4-mini").put("generationLlmProvider", "openai")
            .put("generationModel", "gpt-5.4-mini").put("generationMaxTokens", 8192).put("generationTimeout", 40)
            .put("canonicalConversationsEnabled", true);
        if (settings.fleetManaged()) {
            provider.put("connectorPlacement", ConnectorPlacement.EMBEDDED.name());
            provider.put("aiStateStorageMode", "MANAGED_POSTGRES");
        }
        draft.setProviderConfigJson(writeJson(provider));
        var security = (ObjectNode) readJson(draft.getSecurityConfigJson());
        security.put("authzMode", "ALLOW_VERIFIED").put("publicRuntimeBootstrapEnabled", false);
        draft.setSecurityConfigJson(writeJson(security));
        var behavior = (ObjectNode) readJson(draft.getBehaviorConfigJson());
        behavior.set("workflowAssistance", assistantTemplate.behavior().path("workflowAssistance"));
        draft.setBehaviorConfigJson(writeJson(behavior));
        draftRepository.save(draft);
        var deployment = deploymentRepository.findById(created.id()).orElseThrow();
        deployment.setTemplateDefaultsJson(writeJson(objectMapper.valueToTree(templateSettings(draft))));
        deploymentRepository.save(deployment);
        return created;
    }

    private DeploymentSummary createDeployment(CreateDeploymentRequest request, boolean seedVectorizationPlan, String managedIdentity) {
        if (managedIdentity == null && "managed-configuration-assistant".equals(request.templateId()))
            throw new ResponseStatusException(BAD_REQUEST, "Use the managed assistant installation workflow for this internal template.");
        requirePlatformAdminForExplicitBindingRequest(request.customerId(), request.tenantId());
        DeploymentBehaviorType behaviorType = DeploymentBehaviorType.require(request.behaviorType());
        DeploymentTemplateSummary template = templates.stream()
            .filter(item -> item.id().equals(request.templateId()))
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST, "Unknown templateId: " + request.templateId()));
        DeploymentCuratedModuleSummary curatedModule = deploymentCuratedModuleCatalogService.resolveSummary(
            request.curatedModuleId()
        );
        String vectorProvisioningMode = resolveInitialVectorProvisioningMode(template, request.vectorProvisioningMode());

        Instant now = Instant.now();

        DeploymentEntity deployment = new DeploymentEntity();
        deployment.setId(managedIdentity == null ? generateId("dep") : managedIdentity);
        deployment.setName(request.name().trim());
        deployment.setEnvironmentName(request.environment().trim());
        deployment.setTemplateId(template.id());
        deployment.setBehaviorType(behaviorType.name());
        deployment.setStatus("DRAFT");
        PlatformCustomerTenantService.ResolvedDeploymentBinding binding = platformCustomerTenantService.resolveBindingForNewDeployment(
            deployment.getName(),
            deployment.getEnvironmentName(),
            request.customerId(),
            request.tenantId()
        );
        deployment.setCustomerId(binding.customer().getId());
        deployment.setTenantId(binding.tenant().getId());
        deployment.setCreatedAt(now);
        deployment.setUpdatedAt(now);
        DeploymentDraftEntity draft = createInitialDraft(
            deployment,
            template,
            curatedModule.id(),
            vectorProvisioningMode,
            now
        );
        deployment.setActiveDraftId(draft.getId());
        deployment.setTemplateDefaultsJson(writeJson(objectMapper.valueToTree(templateSettings(draft))));
        deploymentRepository.save(deployment);
        draftRepository.save(draft);
        if (seedVectorizationPlan) {
            seedManagedVectorizationPlanIfNeeded(deployment, template, vectorProvisioningMode, now);
        }
        deploymentAssignmentService.grantCreatorAccessIfNeeded(deployment);
        platformAuditService.record(
            "DEPLOYMENT_CREATED",
            "DEPLOYMENT",
            deployment.getId(),
            Map.of(
                "templateId", template.id(),
                "behaviorType", behaviorType.name(),
                "curatedModuleId", curatedModule.id(),
                "vectorProvisioningMode", vectorProvisioningMode,
                "environment", request.environment().trim(),
                "draftId", draft.getId(),
                "customerId", binding.customer().getId(),
                "tenantId", binding.tenant().getId(),
                "autoCreatedTenant", binding.autoCreatedTenant()
            )
        );

        return toSummary(deployment);
    }

    @Autowired(required = false)
    void setVectorizationPlanRepository(VectorizationPlanRepository vectorizationPlanRepository) {
        this.vectorizationPlanRepository = vectorizationPlanRepository;
    }

    private void seedManagedVectorizationPlanIfNeeded(DeploymentEntity deployment,
                                                       DeploymentTemplateSummary template,
                                                       String vectorProvisioningMode,
                                                       Instant now) {
        if (vectorizationPlanRepository == null
            || !ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED.equals(vectorProvisioningMode)
            || !ManagedDeploymentProfileCatalog.supportsPlatformManagedVector(template.vectorStrategy())) {
            return;
        }
        if (vectorizationPlanRepository.findByDeploymentId(deployment.getId()).isPresent()) {
            return;
        }
        VectorizationPlanEntity plan = new VectorizationPlanEntity();
        plan.setId(generateId("vpl"));
        plan.setDeploymentId(deployment.getId());
        plan.setCustomerId(deployment.getCustomerId());
        plan.setTenantId(deployment.getTenantId());
        plan.setName(deployment.getName() + " vectorization");
        plan.setStatus("ACTIVE");
        plan.setRunnerMode("PLATFORM_MANAGED_AUTO");
        plan.setSyncState("BOOTSTRAP_REQUIRED");
        plan.setSyncReasonCodesJson(writeJson(objectMapper.createArrayNode()
            .add("PLAN_CREATED")
            .add("MANAGED_TEMPLATE_DEFAULT")));
        ObjectNode details = objectMapper.createObjectNode();
        details.put("templateId", template.id());
        details.put("vectorStrategy", template.vectorStrategy());
        details.put("sourceConnectionRequired", true);
        plan.setSyncReasonDetailsJson(writeJson(details));
        plan.setCreatedAt(now);
        plan.setUpdatedAt(now);
        vectorizationPlanRepository.save(plan);
    }

    @Transactional
    public DeploymentOverviewSummary updateDeploymentTenantBinding(String deploymentId,
                                                                  UpdateDeploymentTenantBindingRequest request) {
        DeploymentEntity deployment = getDeploymentForAdminAction(deploymentId);
        if (deploymentVersionRepositoryHasHistory(deploymentId) || deploymentReleaseRepositoryHasHistory(deploymentId)) {
            throw new ResponseStatusException(
                CONFLICT,
                "Deployment tenant binding can only be changed before any versions are published or releases are created."
            );
        }

        String currentCustomerId = deployment.getCustomerId();
        String currentTenantId = deployment.getTenantId();
        if (sameBindingRequest(deployment, request)) {
            return toOverview(deployment);
        }

        PlatformCustomerTenantService.ResolvedDeploymentBinding binding = platformCustomerTenantService.resolveBindingForExistingDeployment(
            deployment,
            request.customerId(),
            request.tenantId()
        );
        if (!deployment.getCustomerId().equals(binding.customer().getId())
            && platformCustomerConsumerService.hasBoundConsumer(deployment.getId())) {
            throw new ResponseStatusException(
                CONFLICT,
                "Deployment customer binding cannot be moved while a consumer is bound to the deployment."
            );
        }
        deployment.setCustomerId(binding.customer().getId());
        deployment.setTenantId(binding.tenant().getId());
        if (StringUtils.hasText(deployment.getActiveDraftId())) {
            JsonNode behavior = readJson(resolveActiveDraft(deployment).getBehaviorConfigJson());
            if (SkillBindings.bound(behavior)) skills.resolve(deployment, behavior);
        }
        deployment.setUpdatedAt(Instant.now());
        deploymentRepository.save(deployment);

        platformAuditService.record(
            "DEPLOYMENT_TENANT_BINDING_UPDATED",
            "DEPLOYMENT",
            deployment.getId(),
            Map.of(
                "previousCustomerId", currentCustomerId,
                "previousTenantId", currentTenantId,
                "customerId", deployment.getCustomerId(),
                "tenantId", deployment.getTenantId(),
                "autoCreatedTenant", binding.autoCreatedTenant()
            )
        );
        return toOverview(deployment);
    }

    @Transactional
    public DeploymentOverviewSummary archiveDeployment(String deploymentId) {
        DeploymentEntity deployment = getDeploymentForAdminAction(deploymentId);
        if (isArchived(deployment)) {
            return toOverview(deployment);
        }
        releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
            .filter(this::isReleaseInProgress)
            .ifPresent(release -> {
                throw new ResponseStatusException(
                    CONFLICT,
                    "Deployment cannot be archived while apply is in progress: " + release.getId()
                );
            });

        Instant now = Instant.now();
        deployment.setStatus("ARCHIVED");
        deployment.setArchivedAt(now);
        deployment.setUpdatedAt(now);
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DEPLOYMENT_ARCHIVED",
            "DEPLOYMENT",
            deployment.getId(),
            java.util.Map.of(
                "environment", deployment.getEnvironmentName(),
                "templateId", deployment.getTemplateId(),
                "archivedAt", now.toString()
            )
        );
        return toOverview(deployment);
    }

    @Transactional
    public DeploymentOverviewSummary restoreDeployment(String deploymentId) {
        return restoreDeploymentInternal(deploymentId, false);
    }

    @Transactional
    DeploymentOverviewSummary restoreDeploymentInternal(String deploymentId) {
        return restoreDeploymentInternal(deploymentId, true);
    }

    @Transactional
    DeploymentOverviewSummary restoreDeploymentInternal(String deploymentId, boolean skipAccessCheck) {
        DeploymentEntity deployment = skipAccessCheck
            ? deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId))
            : getDeploymentForAdminAction(deploymentId);
        if (!isArchived(deployment)) {
            return toOverview(deployment);
        }
        releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
            .filter(this::isReleaseInProgress)
            .ifPresent(release -> {
                throw new ResponseStatusException(
                    CONFLICT,
                    "Deployment cannot be restored while apply is in progress: " + release.getId()
                );
            });

        String restoredStatus = determineRestoredStatus(
            deployment,
            releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId).orElse(null)
        );
        deployment.setStatus(restoredStatus);
        deployment.setArchivedAt(null);
        deployment.setUpdatedAt(Instant.now());
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DEPLOYMENT_RESTORED",
            "DEPLOYMENT",
            deployment.getId(),
            java.util.Map.of(
                "environment", deployment.getEnvironmentName(),
                "templateId", deployment.getTemplateId(),
                "restoredStatus", restoredStatus
            )
        );
        return toOverview(deployment);
    }

    @Transactional
    public com.ai.fabric.platform.backend.deployment.model.DeploymentDeletionOperationSummary deleteDeployment(String deploymentId) {
        return deleteDeployment(deploymentId, new DeleteDeploymentRequest(false, null, null));
    }

    @Transactional
    public com.ai.fabric.platform.backend.deployment.model.DeploymentDeletionOperationSummary deleteDeployment(String deploymentId, String approvalId) {
        return deleteDeployment(deploymentId, new DeleteDeploymentRequest(false, approvalId, null));
    }

    @Transactional
    public com.ai.fabric.platform.backend.deployment.model.DeploymentDeletionOperationSummary deleteDeployment(String deploymentId,
                                                                                                                DeleteDeploymentRequest request) {
        return deploymentDeletionService.queueDeleteDeployment(deploymentId, request);
    }

    public DeploymentDraftResponse getActiveDraftForDeployment(String deploymentId) {
        return getActiveDraftForDeploymentInternal(deploymentId, false);
    }

    /**
     * Loads the active draft after an upstream platform workflow has already resolved and authorized the deployment.
     * Do not call this from controller or public API paths that have not performed their own deployment ownership check.
     */
    public DeploymentDraftResponse getActiveDraftForDeploymentForTrustedCaller(String deploymentId) {
        return getActiveDraftForDeploymentInternal(deploymentId, true);
    }

    DeploymentDraftResponse getActiveDraftForDeploymentInternal(String deploymentId) {
        return getActiveDraftForDeploymentInternal(deploymentId, true);
    }

    private DeploymentDraftResponse getActiveDraftForDeploymentInternal(String deploymentId, boolean skipAccessCheck) {
        DeploymentEntity deployment = skipAccessCheck
            ? deploymentRepository.findById(deploymentId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId))
            : getDeployment(deploymentId);
        assertNotArchived(deployment, "load draft");
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        return toDraftResponse(draft);
    }

    public List<DeploymentPromptRevisionSummary> listPromptRevisions(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        assertNotArchived(deployment, "load prompt revisions");
        return promptRevisionRepository.findByDeploymentIdOrderByCreatedAtDesc(deployment.getId()).stream()
            .map(this::toPromptRevisionSummary)
            .toList();
    }

    @Transactional
    public DeploymentPromptRevisionSummary createPromptRevision(String deploymentId,
                                                               CreateDeploymentPromptRevisionRequest request) {
        DeploymentEntity deployment = getDeploymentForEditorAction(deploymentId);
        assertNotArchived(deployment, "create prompt revision");
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        PlatformPrincipal principal = requirePrincipal();

        String revisionLabel = StringUtils.hasText(request.revisionLabel())
            ? request.revisionLabel().trim()
            : "Prompt revision " + draft.getRevisionNumber();
        String revisionSummary = StringUtils.hasText(request.revisionSummary()) ? request.revisionSummary().trim() : null;

        DeploymentPromptRevisionEntity revision = new DeploymentPromptRevisionEntity();
        revision.setId(generateId("prm"));
        revision.setDeploymentId(deployment.getId());
        revision.setSourceDraftId(draft.getId());
        revision.setRevisionLabel(revisionLabel);
        revision.setRevisionSummary(revisionSummary);
        revision.setPromptConfigJson(draft.getPromptConfigJson());
        revision.setCreatedByActorId(principal.actorId());
        revision.setCreatedByDisplayName(principal.displayName());
        revision.setCreatedAt(Instant.now());
        promptRevisionRepository.save(revision);

        platformAuditService.record(
            "DEPLOYMENT_PROMPT_REVISION_CREATED",
            "DEPLOYMENT_PROMPT_REVISION",
            revision.getId(),
            java.util.Map.of(
                "deploymentId", deployment.getId(),
                "sourceDraftId", draft.getId(),
                "revisionLabel", revisionLabel
            )
        );

        return toPromptRevisionSummary(revision);
    }

    @Transactional
    public DeploymentDraftResponse restorePromptRevision(String deploymentId, String revisionId) {
        DeploymentEntity deployment = getDeploymentForEditorAction(deploymentId);
        assertNotArchived(deployment, "restore prompt revision");
        DeploymentPromptRevisionEntity revision = promptRevisionRepository.findById(revisionId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Prompt revision not found: " + revisionId));
        if (!deployment.getId().equals(revision.getDeploymentId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Prompt revision does not belong to deployment: " + deploymentId);
        }

        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        Instant now = Instant.now();
        draft.setPromptConfigJson(revision.getPromptConfigJson());
        draft.setStatus("MODIFIED");
        draft.setUpdatedAt(now);
        draftRepository.save(draft);

        deployment.setStatus("DRAFT");
        deployment.setUpdatedAt(now);
        deploymentRepository.save(deployment);

        platformAuditService.record(
            "DEPLOYMENT_PROMPT_REVISION_RESTORED",
            "DEPLOYMENT_PROMPT_REVISION",
            revision.getId(),
            java.util.Map.of(
                "deploymentId", deployment.getId(),
                "draftId", draft.getId(),
                "revisionLabel", revision.getRevisionLabel()
            )
        );

        return toDraftResponse(draft);
    }

    @Transactional
    public DeploymentOverviewSummary updateDeploymentGuardrails(String deploymentId,
                                                               UpdateDeploymentGuardrailsRequest request) {
        DeploymentEntity deployment = getDeploymentForAdminAction(deploymentId);
        deployment.setApprovalRequiredForApply(false);
        deployment.setApprovalRequiredForDelete(request.approvalRequiredForDelete());
        deployment.setUpdatedAt(Instant.now());
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DEPLOYMENT_GUARDRAILS_UPDATED",
            "DEPLOYMENT",
            deployment.getId(),
            java.util.Map.of(
                "approvalRequiredForApply", false,
                "approvalRequiredForDelete", request.approvalRequiredForDelete()
            )
        );
        return toOverview(deployment);
    }

    @Transactional
    public DeploymentDraftResponse updateDraft(String draftId, UpdateDeploymentDraftRequest request) {
        return updateDraftInternal(draftId, request, false);
    }

    /** Capture composed bootstrap defaults before any version is published. Never changes a live release. */
    @Transactional
    public void captureTemplateDefaultsForTrustedBootstrap(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findByIdForUpdate(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        if (versionRepository.countByDeploymentId(deploymentId) != 0) {
            throw new ResponseStatusException(CONFLICT, "Template defaults are captured only during initial bootstrap.");
        }
        deployment.setTemplateDefaultsJson(writeJson(objectMapper.valueToTree(templateSettings(resolveActiveDraft(deployment)))));
        deploymentRepository.save(deployment);
    }

    @Transactional
    public DeploymentDraftResponse resetTemplateSettings(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findByIdForUpdate(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        deploymentAccessService.requireDeploymentEditorAccess(deployment);
        assertDeletionNotPending(deployment, "reset template settings on");
        assertNotArchived(deployment, "reset template settings");
        if (!StringUtils.hasText(deployment.getTemplateDefaultsJson())) {
            throw new ResponseStatusException(CONFLICT, "Original template settings are not recorded for this deployment.");
        }
        DeploymentDraftEntity draft = draftRepository.findByIdForUpdate(deployment.getActiveDraftId())
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Active draft not found."));
        assertActiveEditableDraft(deployment, draft, "be reset");
        UpdateDeploymentDraftRequest defaults;
        try {
            defaults = objectMapper.readValue(deployment.getTemplateDefaultsJson(), UpdateDeploymentDraftRequest.class);
        } catch (Exception error) {
            throw new IllegalStateException("Recorded template settings are invalid.", error);
        }
        DeploymentDraftResponse result = updateDraft(draft.getId(), defaults);
        platformAuditService.record("DEPLOYMENT_TEMPLATE_SETTINGS_RESET", "DEPLOYMENT", deploymentId,
            Map.of("draftId", draft.getId(), "templateId", deployment.getTemplateId()));
        return result;
    }

    private UpdateDeploymentDraftRequest templateSettings(DeploymentDraftEntity draft) {
        return new UpdateDeploymentDraftRequest(readJson(draft.getActionsConfigJson()), readJson(draft.getEntityConfigJson()),
            readJson(draft.getRoutingConfigJson()), readJson(draft.getProviderConfigJson()),
            readJson(draft.getSecurityConfigJson()), readJson(draft.getPromptConfigJson()),
            readJson(draft.getKnowledgeSourceConfigJson()), readJson(draft.getShellConfigJson()),
            readJson(draft.getMarketplaceDatasetConfigJson()), readJson(draft.getBehaviorConfigJson()));
    }

    /**
     * Updates a draft after an upstream platform workflow has already resolved and authorized the target draft/deployment.
     * Do not expose this as a direct controller path; external callers must use the checked updateDraft variants.
     */
    @Transactional
    public DeploymentDraftResponse updateDraftForTrustedCaller(String draftId, UpdateDeploymentDraftRequest request) {
        return updateDraftInternal(draftId, request, true);
    }

    @Transactional
    DeploymentDraftResponse updateDraftInternal(String draftId, UpdateDeploymentDraftRequest request) {
        return updateDraftInternal(draftId, request, true);
    }

    @Transactional
    DeploymentDraftResponse updateDraftInternal(String draftId,
                                                UpdateDeploymentDraftRequest request,
                                                boolean skipAccessCheck) {
        String deploymentId = draftRepository.findDeploymentIdById(draftId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Draft not found: " + draftId));
        DeploymentEntity deployment = deploymentRepository.findByIdForUpdate(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        if (!skipAccessCheck) deployment = getDeploymentForEditorAction(deploymentId);
        DeploymentDraftEntity draft = draftRepository.findByIdForUpdate(draftId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Draft not found: " + draftId));
        assertNotArchived(deployment, "update draft");
        assertActiveEditableDraft(deployment, draft, "be updated");

        if (request.actionsConfig() != null) {
            draft.setActionsConfigJson(writeJson(request.actionsConfig()));
        }
        if (request.entityConfig() != null) {
            if (!EntityConfigContractService.CONTRACT_VERSION_V04.equals(
                draft.getEntityConfigContractVersion()
            )) {
                throw new ResponseStatusException(
                    CONFLICT,
                    "Migrate this draft to AI_ENTITY_CONFIG_V0_4 before editing entity configuration."
                );
            }
            JsonNode providerConfig = request.providerConfig() != null
                ? request.providerConfig()
                : readJson(draft.getProviderConfigJson());
            EntityConfigContractValidation entityValidation = entityConfigContractService.requireValid(
                request.entityConfig(),
                new EntityConfigValidationContext(
                    false,
                    ManagedDeploymentProfileCatalog.sharedVectorStorageRequested(providerConfig)
                )
            );
            draft.setEntityConfigJson(writeJson(entityValidation.normalizedPlatformConfig()));
        }
        if (request.routingConfig() != null) {
            draft.setRoutingConfigJson(writeJson(request.routingConfig()));
        }
        if (request.providerConfig() != null) {
            draft.setProviderConfigJson(writeJson(request.providerConfig()));
        }
        if (request.securityConfig() != null) {
            draft.setSecurityConfigJson(writeJson(request.securityConfig()));
        }
        if (request.promptConfig() != null) {
            draft.setPromptConfigJson(writeJson(DeploymentAiBehaviourProfiles.normalize(request.promptConfig())));
        }
        if (request.knowledgeSourceConfig() != null) {
            draft.setKnowledgeSourceConfigJson(writeJson(request.knowledgeSourceConfig()));
        }
        if (request.shellConfig() != null) {
            draft.setShellConfigJson(writeJson(request.shellConfig()));
        }
        if (request.marketplaceDatasetConfig() != null) {
            draft.setMarketplaceDatasetConfigJson(writeJson(request.marketplaceDatasetConfig()));
        }
        if (request.behaviorConfig() != null) {
            DeploymentBehaviorCatalogService.Validation behaviorValidation = deploymentBehaviorCatalogService.validate(
                request.behaviorConfig(),
                deployment.getBehaviorType()
            );
            if (!behaviorValidation.valid()) {
                throw new ResponseStatusException(BAD_REQUEST, behaviorValidation.message());
            }
            JsonNode proposed = behaviorValidation.normalizedConfig();
            SkillBindings.validateDraft(proposed);
            var previous = readJson(draft.getBehaviorConfigJson());
            if (!ExternalWorkerBinding.profiles(previous).equals(ExternalWorkerBinding.profiles(proposed))
                || ExternalWorkerBinding.enabled(previous) != ExternalWorkerBinding.enabled(proposed)) {
                deploymentAccessService.requireDeploymentAdminAccess(deployment);
            }
            if (SkillBindings.bound(proposed)) {
                skills.resolve(deployment, proposed);
                proposed = SkillBindings.authored(proposed);
            } else if (SkillBindings.bound(previous)) {
                // Removing the last approved method also changes the executor's effective instructions.
                deploymentAccessService.requireDeploymentAdminAccess(deployment);
            }
            draft.setBehaviorConfigJson(writeJson(proposed));
        }

        draft.setStatus("MODIFIED");
        draft.setUpdatedAt(Instant.now());
        draftRepository.save(draft);

        deployment.setStatus("DRAFT");
        deployment.setUpdatedAt(draft.getUpdatedAt());
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DRAFT_UPDATED",
            "DEPLOYMENT_DRAFT",
            draft.getId(),
            java.util.Map.of(
                "deploymentId", draft.getDeploymentId(),
                "revisionNumber", draft.getRevisionNumber(),
                "status", draft.getStatus()
            )
        );

        return toDraftResponse(draft);
    }

    @Transactional
    public DeploymentOverviewSummary updateDeploymentSource(String deploymentId, UpdateDeploymentSourceRequest request) {
        DeploymentEntity deployment = getDeploymentForAdminAction(deploymentId);
        assertNotArchived(deployment, "update deployment source");
        releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
            .filter(this::isReleaseInProgress)
            .ifPresent(release -> {
                throw new ResponseStatusException(
                    CONFLICT,
                    "Deployment source cannot be changed while apply is in progress: " + release.getId()
                );
            });

        String repositoryOverride = deploymentSourceResolver.normalizeOverride(request.repository());
        String branchOverride = deploymentSourceResolver.normalizeOverride(request.branch());
        String effectiveRepository = repositoryOverride != null ? repositoryOverride : provisioningProperties.repository();
        String effectiveBranch = branchOverride != null ? branchOverride : provisioningProperties.branch();
        deploymentSourceResolver.validateEffectiveSource(effectiveRepository, effectiveBranch);

        deployment.setSourceRepositoryOverride(repositoryOverride);
        deployment.setSourceBranchOverride(branchOverride);
        deployment.setUpdatedAt(Instant.now());
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DEPLOYMENT_SOURCE_UPDATED",
            "DEPLOYMENT",
            deployment.getId(),
            java.util.Map.of(
                "repositoryOverride", repositoryOverride == null ? "" : repositoryOverride,
                "branchOverride", branchOverride == null ? "" : branchOverride,
                "effectiveRepository", effectiveRepository,
                "effectiveBranch", effectiveBranch
            )
        );

        return toOverview(deployment);
    }

    public DraftValidationResponse validateDraft(String draftId) {
        return validateDraftInternal(draftId, false);
    }

    DraftValidationResponse validateDraftInternal(String draftId) {
        return validateDraftInternal(draftId, true);
    }

    private DraftValidationResponse validateDraftInternal(String draftId, boolean skipAccessCheck) {
        DeploymentDraftEntity draft = draftRepository.findById(draftId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Draft not found: " + draftId));
        DeploymentEntity deployment;
        if (skipAccessCheck) {
            deployment = deploymentRepository.findById(draft.getDeploymentId())
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + draft.getDeploymentId()));
        } else {
            deployment = getDeploymentForEditorAction(draft.getDeploymentId());
        }
        return deploymentDraftValidationService.validate(draft, deployment.getBehaviorType());
    }

    @Transactional
    public DeploymentVersionSummary publishDraft(String draftId) {
        return publishDraftInternal(draftId, false);
    }

    DeploymentVersionSummary publishDraftForPublicApi(String draftId) {
        return publishDraftInternal(draftId, true);
    }

    /**
     * Publishes a draft after an upstream platform workflow has already resolved and authorized the target
     * deployment. Do not call this from controller or public API paths that have not performed their own
     * deployment ownership check.
     */
    public DeploymentVersionSummary publishDraftForTrustedCaller(String draftId) {
        return publishDraftInternal(draftId, true);
    }

    @Transactional
    DeploymentVersionSummary publishDraftInternal(String draftId, boolean skipAccessCheck) {
        String deploymentId = draftRepository.findDeploymentIdById(draftId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Draft not found: " + draftId));
        DeploymentEntity deployment = deploymentRepository.findByIdForUpdate(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        if (!skipAccessCheck) {
            deployment = deploymentAccessService.requireDeploymentEditorAccess(deployment);
            assertDeletionNotPending(deployment, "edit");
        }
        DeploymentDraftEntity draft = draftRepository.findByIdForUpdate(draftId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Draft not found: " + draftId));
        assertNotArchived(deployment, "publish draft");
        assertActiveEditableDraft(deployment, draft, "be published");
        workspaceSecurityProjection.synchronizeBeforePublication(deploymentId);
        DeploymentVersionEntity version = compilePublication(deployment, draft, null);
        versionRepository.save(version);
        Instant now = version.getPublishedAt();
        String versionLabel = version.getVersionLabel();
        boolean reindexRequired = version.isReindexRequired();

        draft.setStatus("PUBLISHED");
        draft.setUpdatedAt(now);
        draftRepository.save(draft);

        DeploymentDraftEntity nextDraft = new DeploymentDraftEntity();
        nextDraft.setId(generateId("drf"));
        nextDraft.setDeploymentId(deployment.getId());
        nextDraft.setRevisionNumber(draft.getRevisionNumber() + 1);
        nextDraft.setStatus("DRAFT");
        nextDraft.setActionsConfigJson(draft.getActionsConfigJson());
        nextDraft.setEntityConfigJson(draft.getEntityConfigJson());
        nextDraft.setEntityConfigContractVersion(draft.getEntityConfigContractVersion());
        nextDraft.setRoutingConfigJson(draft.getRoutingConfigJson());
        nextDraft.setProviderConfigJson(draft.getProviderConfigJson());
        nextDraft.setSecurityConfigJson(draft.getSecurityConfigJson());
        nextDraft.setPromptConfigJson(draft.getPromptConfigJson());
        nextDraft.setKnowledgeSourceConfigJson(draft.getKnowledgeSourceConfigJson());
        nextDraft.setShellConfigJson(draft.getShellConfigJson());
        nextDraft.setMarketplaceDatasetConfigJson(draft.getMarketplaceDatasetConfigJson());
        nextDraft.setBehaviorConfigJson(draft.getBehaviorConfigJson());
        nextDraft.setCreatedAt(now);
        nextDraft.setUpdatedAt(now);
        draftRepository.save(nextDraft);

        deployment.setActiveDraftId(nextDraft.getId());
        deployment.setStatus("VERSION_PUBLISHED");
        deployment.setUpdatedAt(now);
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DRAFT_PUBLISHED",
            "DEPLOYMENT_VERSION",
            version.getId(),
            java.util.Map.of(
                "deploymentId", deployment.getId(),
                "draftId", draft.getId(),
                "versionLabel", versionLabel,
                "reindexRequired", reindexRequired
            )
        );

        return toVersionSummary(version);
    }

    boolean isRecoveryDestination(String targetId) {
        return productionRecovery != null && productionRecovery.destination().equals(targetId);
    }

    boolean isRecoveredCandidate(String id, String release) {
        return productionRecovery != null && productionRecovery.fleetCandidate(id,release);
    }

    DocumentFleetTransition fleetDocuments(String id, String target) {
        return productionRecovery == null ? null : productionRecovery.fleetDocuments(id,target);
    }

    void requireDocumentHandover(FleetLedger.Handover approval, DeploymentVersionEntity version, DeploymentReleaseEntity release) {
        FleetReleaseTrust.require(fleetDocuments(release.getDeploymentId(),release.getTargetProfileId())!=null,
            "FLEET_DOCUMENT_REVIEW_MISSING");
        productionRecovery.requireFleetHandover(approval,version,release);
    }

    void requireRecoveredCandidate(DeploymentEntity brain, DeploymentTargetProfileEntity target, String release,
                                   FleetReleaseTrust.Manifest manifest) {
        FleetInventory.actor();
        productionRecovery.requireFleet(brain,target,release,manifest.runtimeArtifact(),
            manifest.runtime().index(),manifest.framework());
    }

    // Fleet releases compile a frozen publication, never the workspace's editable draft.
    DeploymentVersionEntity compileFleetVersion(DeploymentEntity deployment, DeploymentVersionEntity applied, String reservedVersion) {
        deploymentAccessService.requireDeploymentAdminAccess(deployment);
        assertDeletionNotPending(deployment, "upgrade");
        assertNotArchived(deployment, "upgrade");
        if (!deployment.getId().equals(applied.getDeploymentId())
            || !applied.getId().equals(deployment.getActiveVersionId())) {
            throw new ResponseStatusException(CONFLICT, "FLEET_ACTIVE_VERSION_CHANGED");
        }
        var source = draftRepository.findById(applied.getSourceDraftId())
            .filter(d -> deployment.getId().equals(d.getDeploymentId()) && "PUBLISHED".equals(d.getStatus()))
            .orElseThrow(() -> new ResponseStatusException(CONFLICT, "FLEET_PUBLICATION_MISSING"));
        if (reservedVersion != null && (!reservedVersion.matches("ver-[a-f0-9]{8}")
            || versionRepository.existsById(reservedVersion))) {
            throw new ResponseStatusException(CONFLICT, "FLEET_VERSION_UNAVAILABLE");
        }
        return compilePublication(deployment, source, reservedVersion);
    }

    private DeploymentVersionEntity compilePublication(DeploymentEntity deployment, DeploymentDraftEntity draft, String reservedVersion) {
        String deploymentId = deployment.getId();
        if (!EntityConfigContractService.CONTRACT_VERSION_V04.equals(
            draft.getEntityConfigContractVersion()
        )) {
            throw new ResponseStatusException(
                BAD_REQUEST,
                "Draft must be migrated to AI_ENTITY_CONFIG_V0_4 before publication."
            );
        }
        DeploymentBehaviorCatalogService.Validation behaviorValidation = deploymentBehaviorCatalogService.validate(
            readJson(draft.getBehaviorConfigJson()),
            deployment.getBehaviorType()
        );
        if (!behaviorValidation.valid()) {
            throw new ResponseStatusException(BAD_REQUEST, behaviorValidation.message());
        }
        Instant now = Instant.now();
        DraftValidationResponse validation = deploymentDraftValidationService.validate(draft, deployment.getBehaviorType());
        if (!validation.publishReady()) {
            String message = validation.issues().stream()
                .filter(issue -> "ERROR".equals(issue.severity()))
                .map(DraftValidationIssue::message)
                .limit(3)
                .reduce((left, right) -> left + " | " + right)
                .orElse("Draft validation failed.");
            throw new ResponseStatusException(BAD_REQUEST, message);
        }

        long nextVersion = versionRepository.countByDeploymentId(deployment.getId()) + 1;
        String versionId = reservedVersion == null ? generateId("ver") : reservedVersion;
        String versionLabel = "v" + nextVersion;

        DeploymentVersionEntity activeVersion = deployment.getActiveVersionId() != null
            ? versionRepository.findById(deployment.getActiveVersionId()).orElse(null)
            : null;
        boolean reindexRequired = deploymentConfigCompiler.requiresReindex(draft, activeVersion);
        DeploymentConfigCompiler.CompiledDeploymentVersion compiled = deploymentConfigCompiler.compile(
            deployment,
            draft,
            versionId,
            versionLabel,
            reindexRequired
        );

        DeploymentVersionEntity version = new DeploymentVersionEntity();
        version.setId(versionId);
        version.setDeploymentId(deployment.getId());
        version.setSourceDraftId(draft.getId());
        version.setVersionLabel(versionLabel);
        version.setStatus("PUBLISHED");
        version.setConfigHash(compiled.configHash());
        version.setReindexRequired(reindexRequired);
        version.setActionsConfigJson(!ExternalWorkerBinding.profiles(readJson(compiled.behaviorConfigJson())).isEmpty()
            ? readJson(compiled.manifestJson()).path("actionsConfig").toString() : draft.getActionsConfigJson());
        version.setEntityConfigJson(draft.getEntityConfigJson());
        version.setEntityConfigContractVersion(draft.getEntityConfigContractVersion());
        version.setAiFabricFrameworkVersion(deploymentConfigCompiler.frameworkVersion());
        version.setRoutingConfigJson(draft.getRoutingConfigJson());
        version.setProviderConfigJson(draft.getProviderConfigJson());
        version.setSecurityConfigJson(draft.getSecurityConfigJson());
        version.setPromptConfigJson(compiled.promptArtifactJson());
        version.setKnowledgeSourceConfigJson(draft.getKnowledgeSourceConfigJson());
        version.setShellConfigJson(draft.getShellConfigJson());
        version.setMarketplaceDatasetConfigJson(draft.getMarketplaceDatasetConfigJson());
        version.setBehaviorConfigJson(compiled.behaviorConfigJson());
        version.setCompositionProvenanceJson(compiled.compositionProvenanceJson());
        version.setActionsArtifactYaml(compiled.actionsArtifactYaml());
        version.setEntityArtifactYaml(compiled.entityArtifactYaml());
        version.setRoutingArtifactYaml(compiled.routingArtifactYaml());
        version.setManifestJson(compiled.manifestJson());
        version.setPublishedAt(now);
        return version;
    }

    public List<DeploymentVersionSummary> listVersions(String deploymentId) {
        getDeployment(deploymentId);
        return versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId).stream()
            .map(this::toVersionSummary)
            .toList();
    }

    public DeploymentVersionSummary latestVersion(String deploymentId) {
        getDeployment(deploymentId);
        return versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId).stream()
            .findFirst()
            .map(this::toVersionSummary)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "No published version found for deployment: " + deploymentId));
    }

    public DeploymentPromptBaselineSummary getPromptBaseline(String deploymentId) {
        getDeployment(deploymentId);
        DeploymentVersionEntity version = versionRepository.findByDeploymentIdOrderByPublishedAtDesc(deploymentId).stream()
            .findFirst()
            .orElse(null);
        if (version == null) {
            return new DeploymentPromptBaselineSummary(
                deploymentId,
                null,
                null,
                null,
                0,
                objectMapper.createObjectNode()
            );
        }
        try {
            return new DeploymentPromptBaselineSummary(
                deploymentId,
                version.getId(),
                version.getVersionLabel(),
                version.getPublishedAt(),
                countPopulatedPrompts(version.getPromptConfigJson()),
                objectMapper.readTree(version.getPromptConfigJson())
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read published prompt config", ex);
        }
    }

    @Transactional
    public DeploymentDraftResponse applyCuratedModuleToDraft(String deploymentId,
                                                             UpdateDeploymentCuratedModuleRequest request) {
        DeploymentEntity deployment = getDeploymentForEditorAction(deploymentId);
        assertNotArchived(deployment, "apply curated module to draft");
        DeploymentDraftEntity draft = resolveActiveDraft(deployment);
        DeploymentCuratedModuleSummary curatedModule = deploymentCuratedModuleCatalogService.resolveSummary(
            request.curatedModuleId()
        );

        JsonNode providerConfig = readJson(draft.getProviderConfigJson());
        ObjectNode providerRoot = providerConfig != null && providerConfig.isObject()
            ? ((ObjectNode) providerConfig).deepCopy()
            : objectMapper.createObjectNode();
        providerRoot.put("curatedModuleId", curatedModule.id());
        providerRoot.put("promptPresetId", curatedModule.promptPresetId());
        if (StringUtils.hasText(curatedModule.runtimeCuratedPack())) {
            providerRoot.put("curatedPackId", curatedModule.runtimeCuratedPack());
        } else {
            providerRoot.remove("curatedPackId");
        }

        draft.setProviderConfigJson(writeJson(providerRoot));
        draft.setPromptConfigJson(writeJson(defaultPromptConfig(curatedModule.id())));
        draft.setStatus("MODIFIED");
        draft.setUpdatedAt(Instant.now());
        draftRepository.save(draft);

        deployment.setStatus("DRAFT");
        deployment.setUpdatedAt(draft.getUpdatedAt());
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "DRAFT_CURATED_MODULE_APPLIED",
            "DEPLOYMENT_DRAFT",
            draft.getId(),
            java.util.Map.of(
                "deploymentId", deployment.getId(),
                "revisionNumber", draft.getRevisionNumber(),
                "curatedModuleId", curatedModule.id(),
                "promptPresetId", curatedModule.promptPresetId()
            )
        );

        return toDraftResponse(draft);
    }

    @Transactional
    public DeploymentReleaseSummary applyVersion(String deploymentId, String versionId) {
        return applyVersion(deploymentId, versionId, null);
    }

    @Transactional
    public DeploymentReleaseSummary applyVersion(String deploymentId, String versionId, String approvalId) {
        return applyVersion(deploymentId, versionId, approvalId, null, null);
    }

    @Transactional
    public DeploymentReleaseSummary applyVersion(String deploymentId,
                                                 String versionId,
                                                 String approvalId,
                                                 String targetProfileId,
                                                 String sourceArtifactId) {
        return applyVersionInternal(deploymentId, versionId, approvalId, false, targetProfileId, sourceArtifactId);
    }

    @Transactional
    public DeploymentReleaseSummary applyVersion(String deploymentId, String versionId, String approvalId,
                                                 String targetProfileId, String sourceArtifactId, String operationKey) {
        return applyVersionInternal(deploymentId, versionId, approvalId, false, targetProfileId, sourceArtifactId, operationKey);
    }

    /**
     * Applies a version after an upstream platform workflow has already resolved and authorized the deployment.
     * Do not call this from controller or public API paths that have not performed their own deployment ownership check.
     */
    @Transactional
    public DeploymentReleaseSummary applyVersionForTrustedCaller(String deploymentId, String versionId) {
        return applyVersionInternal(deploymentId, versionId, null, true, null, null);
    }

    /**
     * Applies a version to a specific target profile after an upstream platform workflow has already resolved
     * and authorized the deployment. This is intended for product-owned promotion flows that enforce their
     * own store/customer authorization before crossing into deployment release orchestration.
     */
    @Transactional
    public DeploymentReleaseSummary applyVersionForTrustedCaller(String deploymentId,
                                                                 String versionId,
                                                                 String targetProfileId,
                                                                 String sourceArtifactId) {
        return applyVersionInternal(deploymentId, versionId, null, true, targetProfileId, sourceArtifactId);
    }

    /**
     * Applies a version for a public API client only after PublicProvisioningApiService has resolved a binding
     * for the current client id and deployment id. This bypasses Platform role checks because public API clients
     * authenticate through the binding contract instead of Platform user roles.
     */
    @Transactional
    DeploymentReleaseSummary applyVersionForVerifiedPublicApiBinding(String deploymentId, String versionId) {
        return applyVersionForVerifiedPublicApiBinding(deploymentId, versionId, null, null);
    }

    @Transactional
    DeploymentReleaseSummary applyVersionForVerifiedPublicApiBinding(String deploymentId, String versionId,
                                                                     String targetProfileId, String sourceArtifactId) {
        return applyVersionInternal(deploymentId, versionId, null, true, targetProfileId, sourceArtifactId);
    }

    @Transactional
    DeploymentReleaseSummary applyVersionInternal(String deploymentId,
                                                  String versionId,
                                                  String approvalId,
                                                  boolean skipAccessCheck) {
        return applyVersionInternal(deploymentId, versionId, approvalId, skipAccessCheck, null, null);
    }

    @Transactional
    DeploymentReleaseSummary applyVersionInternal(String deploymentId,
                                                  String versionId,
                                                  String approvalId,
                                                  boolean skipAccessCheck,
                                                  String targetProfileId,
                                                  String sourceArtifactId) {
        return applyVersionInternal(deploymentId, versionId, approvalId, skipAccessCheck, targetProfileId, sourceArtifactId, null);
    }

    private DeploymentReleaseSummary applyVersionInternal(String deploymentId, String versionId, String approvalId,
                                                          boolean skipAccessCheck, String targetProfileId,
                                                          String sourceArtifactId, String operationKey) {
        return applyVersionInternal(deploymentId, versionId, approvalId, skipAccessCheck, targetProfileId,
            sourceArtifactId, operationKey, null);
    }

    @Transactional
    DeploymentReleaseSummary applyReviewedRecovery(DeploymentEntity brain, DeploymentVersionEntity version,
            DeploymentReleaseEntity source, DeploymentTargetProfileEntity to, String operationKey) {
        if (productionRecovery == null) throw new ResponseStatusException(CONFLICT, "Recovery is disabled.");
        return applyVersionInternal(brain.getId(), version.getId(), null, false, to.getId(),
            productionRecovery.recoveryArtifact(brain.getId(), source), operationKey, source);
    }

    private DeploymentReleaseSummary applyVersionInternal(String deploymentId, String versionId, String approvalId,
                                                          boolean skipAccessCheck, String targetProfileId,
                                                          String sourceArtifactId, String operationKey,
                                                          DeploymentReleaseEntity recoverySource) {
        return applyVersionInternal(deploymentId, versionId, approvalId, skipAccessCheck, targetProfileId, sourceArtifactId,
            operationKey, recoverySource, null, null);
    }

    @Transactional
    DeploymentReleaseSummary applyRecoveredFleetVersion(FleetLedger.Item item, String artifact, String key) {
        FleetInventory.actor();
        FleetReleaseTrust.require(isRecoveryDestination(item.targetId()),"FLEET_RECOVERY_RESERVED");
        return applyVersionInternal(item.deploymentId(),item.desiredVersion(),null,false,item.targetId(),
            artifact,key,null,null,item.id());
    }

    @Transactional
    DeploymentReleaseSummary applyForcedFleetVersion(FleetCoordinator.Replacement permit,String artifact,String key) {
        FleetInventory.actor();
        var item=permit.item();
        FleetReleaseTrust.require(!isRecoveryDestination(item.targetId()),"FLEET_RECOVERY_RESERVED");
        return applyVersionInternal(item.deploymentId(),item.desiredVersion(),null,false,item.targetId(),
            artifact,key,null,null,null,null,permit);
    }

    @Transactional
    DeploymentReleaseSummary restoreFleetVersion(FleetRollback.Predecessor original, String key) {
        FleetInventory.actor();
        return applyVersionInternal(original.deployment(), original.version(), null, false, original.target(),
            original.artifact(), key, null, original, original.itemId());
    }

    private DeploymentReleaseSummary applyVersionInternal(String deploymentId, String versionId, String approvalId,
                                                          boolean skipAccessCheck, String targetProfileId,
                                                          String sourceArtifactId, String operationKey,
                                                          DeploymentReleaseEntity recoverySource,
                                                          FleetRollback.Predecessor original, String fleetItem) {
        return applyVersionInternal(deploymentId, versionId, approvalId, skipAccessCheck, targetProfileId,
            sourceArtifactId, operationKey, recoverySource, original, fleetItem, null);
    }

    @Transactional
    void recheckRecoveryIndex(DeploymentEntity brain, DeploymentVersionEntity version, DeploymentReleaseEntity source,
                              DeploymentTargetProfileEntity target, String operationKey, String blockedRelease) {
        if (productionRecovery == null || !StringUtils.hasText(blockedRelease))
            throw new ResponseStatusException(CONFLICT, "A reviewed recovery is required.");
        applyVersionInternal(brain.getId(),version.getId(),null,false,target.getId(),
            productionRecovery.recoveryArtifact(brain.getId(),source),operationKey,source,null,null,blockedRelease);
    }

    private DeploymentReleaseSummary applyVersionInternal(String deploymentId, String versionId, String approvalId,
                                                          boolean skipAccessCheck, String targetProfileId,
                                                          String sourceArtifactId, String operationKey,
                                                          DeploymentReleaseEntity recoverySource,
                                                          FleetRollback.Predecessor original, String fleetItem,
                                                          String indexRecheck) {
        return applyVersionInternal(deploymentId,versionId,approvalId,skipAccessCheck,targetProfileId,
            sourceArtifactId,operationKey,recoverySource,original,fleetItem,indexRecheck,null);
    }

    private DeploymentReleaseSummary applyVersionInternal(String deploymentId, String versionId, String approvalId,
                                                          boolean skipAccessCheck, String targetProfileId,
                                                          String sourceArtifactId, String operationKey,
                                                          DeploymentReleaseEntity recoverySource,
                                                          FleetRollback.Predecessor original, String fleetItem,
                                                          String indexRecheck, FleetCoordinator.Replacement forced) {
        DeploymentEntity deployment = deploymentRepository.findByIdForUpdate(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        if (!skipAccessCheck) {
            deploymentAccessService.requireDeploymentOperatorAccess(deployment);
        }
        assertNotArchived(deployment, "apply version");
        DeploymentVersionEntity version = versionRepository.findById(versionId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Version not found: " + versionId));
        if (!deployment.getId().equals(version.getDeploymentId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Version does not belong to deployment: " + deploymentId);
        }
        DeploymentTargetProfileEntity targetProfile = deploymentProvisioningService.selectedTargetProfile(targetProfileId);
        ProductionRecoveryReview.RetainedImage retained = null;
        DocumentFleetTransition transition = null;
        if (recoverySource != null) {
            if (productionRecovery == null) throw new ResponseStatusException(CONFLICT, "Recovery is disabled.");
            retained = productionRecovery.requireApply(deployment, recoverySource, version, targetProfile);
        } else if (isRecoveryDestination(targetProfile.getId())) {
            if (fleetItem==null)
                throw new ResponseStatusException(CONFLICT, "This destination is reserved for reviewed recovery.");
            var handover = fleetLedger.handover(deploymentId,targetProfile.getId(),versionId,sourceArtifactId,
                fleetItem,null,original!=null);
            FleetInventory.actor();
            productionRecovery.requireFleet(deployment,targetProfile,handover);
            transition = fleetDocuments(deploymentId,targetProfile.getId());
            if (transition!=null) transition.requireHandover(objectMapper,handover,version);
        }
        if (CustomerHostedTargetOwnership.isCustomerHosted(targetProfile)) {
            throw new ResponseStatusException(CONFLICT,
                "CUSTOMER_HOSTED_USE_INSTALLATION_FLOW: Prepare and verify a deployment bundle under Run on your infrastructure. "
                    + "LoomAI does not start or replace containers on customer-managed hosts.");
        }
        DeploymentEnvironmentPolicyGuard.requireAllowed(deployment, targetProfile);
        if (!skipAccessCheck) {
            if (offerBoundary == null) throw new IllegalStateException("Reviewed offer authorization boundary is required.");
            var approved = offerBoundary.require(deployment, targetProfile.getId(), null,
                com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.Operation.APPLY,
                operationKey, java.util.Map.of(), null, null, null);
            if (StringUtils.hasText(sourceArtifactId) || "IMAGE_SOURCE".equals(targetProfile.getSourceStrategy())) {
                offerBoundary.requireArtifact(approved, sourceArtifactId);
            }
            offerBoundary.requireVersion(approved, version);
        }
        if (recoverySource == null && StringUtils.hasText(sourceArtifactId)
                && ProductionRecoveryReview.DOCUMENT_RUNTIME.equals(
                    deploymentSourceArtifactService.require(sourceArtifactId.trim()).getServiceName())
                && (original==null || transition==null || !transition.previous().artifact().equals(sourceArtifactId))) {
            throw new ResponseStatusException(CONFLICT, "This image is restricted to reviewed document recovery.");
        }
        releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
            .filter(this::isReleaseInProgress)
            .ifPresent(release -> {
                throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "Deployment already has an apply in progress: " + release.getId()
                );
            });
        environmentQuota.requireAvailable(deployment, targetProfile.getId());
        if (original != null) deploymentConfigCompiler.requireFleetPredecessor(version, original);
        else if (retained == null) deploymentConfigCompiler.requireRuntimeArtifactCompatible(version);
        else deploymentConfigCompiler.requireRetainedArtifactCompatible(version, retained);
        if (forced==null) requireExternalWorkerDrain(deployment, targetProfile.getId());
        else {
            // Recheck the stopped writer under the same deployment lock. No caller-provided bypass flag.
            var previous=releaseRepository.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(
                deploymentId,targetProfile.getId()).stream().findFirst().orElseThrow();
            FleetReleaseTrust.require(forced.item().sourceRelease().equals(previous.getId())
                && forced.item().sourceVersion().equals(previous.getDeploymentVersionId())
                && "APPLIED_VERIFIED".equals(previous.getStatus()) && "ACTIVE".equals(previous.getProvisioningStatus()),
                "FLEET_RELEASE_DRIFT");
        }
        JsonNode workerBehavior = readJson(version.getBehaviorConfigJson());
        if (com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.enabled(workerBehavior)) {
            deploymentConfigCompiler.requireWorkerPublication(deployment, workerBehavior, readJson(version.getActionsConfigJson()), targetProfile.getId());
        }
        if (targetMutations == null) throw new IllegalStateException("Core target mutation lock is required.");
        targetMutations.requireAvailableForMutation(deploymentId, targetProfile.getId());
        requireBehaviorReleaseSupport(deployment, version, sourceArtifactId, targetProfile);
        JsonNode reviewedProviderConfig = readJson(version.getProviderConfigJson());
        ConnectorPlacement placement = ConnectorPlacement.from(reviewedProviderConfig);
        if (placement == ConnectorPlacement.EMBEDDED) {
            if (targetProfile.getProviderType() != com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType.COOLIFY)
                throw ConnectorPlacement.conflict("EMBEDDED_CONNECTOR_REQUIRES_COOLIFY_OR_CUSTOMER_BUNDLE");
            FleetEmbeddedContinuation.checkTarget(embeddedContinuation, deploymentId, targetProfile.getId(),
                readJson(targetProfile.getResourceDefaultsJson()), sourceArtifactId);
            placement.requireCompatible(version, deploymentSourceArtifactService.require(sourceArtifactId),
                readJson(version.getSecurityConfigJson()), objectMapper);
        }
        if (StandaloneConversationRuntimeArtifactGate.required(reviewedProviderConfig)) {
            if (standaloneConversationArtifacts == null) throw new StandaloneConversationRuntimeArtifactGate.Required();
            standaloneConversationArtifacts.require(version, sourceArtifactId);
        }
        if (DeploymentAiStateStorageSelection.selected(reviewedProviderConfig) != null) {
            if (aiStateStorageBindings == null) throw new IllegalStateException("AI_STATE_STORAGE_BINDING_SERVICE_REQUIRED");
            aiStateStorageBindings.requireForApply(deployment, version, targetProfile.getId());
        }
        if (MilvusTokenRuntimeArtifactGate.required(reviewedProviderConfig)) {
            if (milvusTokenArtifacts == null) throw new IllegalStateException("MILVUS_TOKEN_ARTIFACT_GATE_REQUIRED");
            milvusTokenArtifacts.require(version, reviewedProviderConfig, sourceArtifactId);
        }

        Instant now = Instant.now();

        DeploymentReleaseEntity release = new DeploymentReleaseEntity();
        var publication = recoverySource == null ? null : productionRecovery.documentImage(deploymentId, recoverySource.getId());
        if (indexRecheck != null) {
            if (publication == null || publication.retry() == null || !publication.replacement().equals(indexRecheck)
                || !sourceArtifactId.equals(publication.artifact()) || !ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_WEAVIATE
                    .equals(ManagedDeploymentProfileCatalog.resolveVectorStrategy(reviewedProviderConfig)))
                throw new ResponseStatusException(CONFLICT,"The private index review has changed.");
            return requeueIndexPreflight(deployment,version,targetProfile,publication,operationKey,null);
        }
        if (publication != null && releaseRepository.existsById(publication.replacement())) {
            throw new ResponseStatusException(CONFLICT, "The reserved recovery release already exists.");
        }
        if (transition!=null) {
            release.setId(original==null ? transition.forwardRelease() : transition.rollbackRelease());
            FleetReleaseTrust.require(!releaseRepository.existsById(release.getId()),"FLEET_RELEASE_ALREADY_USED");
        } else {
            release.setId(publication == null ? generateId("rel") : publication.replacement());
        }
        release.setDeploymentId(deploymentId);
        release.setDeploymentVersionId(versionId);
        release.setStatus("APPLY_REQUESTED");
        release.setVerificationStatus("PENDING");
        release.setProvisioningStatus("QUEUED");
        release.setProvisioningTarget(targetProfile.getProviderType().legacyTarget());
        release.setTargetProfileId(targetProfile.getId());
        release.setProviderType(targetProfile.getProviderType());
        release.setSourceArtifactId(StringUtils.hasText(sourceArtifactId) ? sourceArtifactId.trim() : null);
        release.setCurrentStepKey("queue_release");
        release.setCurrentStepDescription("Apply request accepted and queued.");
        release.setErrorMessage(null);
        release.setProvisioningDetailsJson(initialReleaseDetails("queue_release", "Apply request accepted and queued."));
        release.setCreatedAt(now);
        release.setAppliedAt(now);
        release.setUpdatedAt(now);
        if (DeploymentAiStateStorageSelection.selected(reviewedProviderConfig) != null) {
            aiStateStorageBindings.freeze(deployment, version, release);
        }
        if (requiresDocumentKnowledge(version)) {
            if (documentBindingResolver == null) throw new IllegalStateException("Document binding resolver is required.");
            documentBindingResolver.freeze(deployment, version, release);
            if("AWS_ROLE_BROKER".equals(readJson(release.getDocumentBindingSnapshotJson()).path("safeMetadata").path("credentialsMode").asText())) {
                JsonNode storageManifest=sourceCapabilityManifestService.read(deploymentSourceArtifactService.require(sourceArtifactId).getCapabilityManifestJson());
                if(!java.util.stream.StreamSupport.stream(storageManifest.path("capabilities").spliterator(),false)
                    .anyMatch(value->"customer-aws-document-role-reader-v1".equals(value.asText())))
                    throw new ResponseStatusException(CONFLICT,"Choose a runtime image with customer AWS role-based document storage support before applying this binding.");
            }
        }
        boolean externalBindingsRequired = com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationRequirement
            .required(readJson(version.getCompositionProvenanceJson()));
        if (externalBindingsRequired) externalIntegrations.requireForEffects(deploymentId, versionId, targetProfile.getId());
        RuntimeAuthorityBinding.Snapshot authorityCandidate = freezeRuntimeAuthorityCandidateIfRequired(
            deployment,
            version,
            targetProfile
        );
        if (publication != null) productionRecovery.insertReserved(release, publication);
        if (transition!=null) productionRecovery.insertFleetDocumentRelease(release);
        if (authorityCandidate != null) {
            releaseRepository.saveAndFlush(release);
            RuntimeAuthorityBinding.Snapshot authorityRelease = runtimeAuthorityService.freezeReleaseForAuthorizedApply(
                deploymentId,
                targetProfile.getId(),
                release.getId(),
                authorityCandidate.snapshotId(),
                authorityCandidate.fingerprint()
            );
            release.setRuntimeAuthoritySnapshotId(authorityRelease.snapshotId());
            release.setRuntimeAuthorityFingerprint(authorityRelease.fingerprint());
            if (externalBindingsRequired) externalIntegrations.freezeRelease(deploymentId, versionId, targetProfile.getId(),
                release.getId(), authorityRelease.fingerprint());
        }
        if (externalBindingsRequired && authorityCandidate == null) throw new IllegalStateException("EXTERNAL_INTEGRATION_AUTHORITY_REQUIRED");
        releaseRepository.saveAndFlush(release);

        deployment.setStatus("APPLY_REQUESTED");
        if (deploymentOperations == null) throw new IllegalStateException("Core release authorization is required.");
        var decision = deploymentOperations.authorize(deployment, version, release, operationKey);
        ObjectNode details = (ObjectNode) readJson(release.getProvisioningDetailsJson());
        details.put("replacementStrategy", targetProfile.getProviderType()
            == com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType.COOLIFY
            ? "COLD_REPLACE" : "PROVIDER_NATIVE");
        details.set("deploymentOperations", objectMapper.valueToTree(decision));
        release.setProvisioningDetailsJson(details.toString());
        releaseRepository.save(release);
        deployment.setUpdatedAt(now);
        deploymentRepository.save(deployment);
        platformAuditService.record(
            "VERSION_APPLY_REQUESTED",
            "DEPLOYMENT_RELEASE",
            release.getId(),
            java.util.Map.of(
                "deploymentId", deploymentId,
                "versionId", versionId,
                "provisioningTarget", release.getProvisioningTarget(),
                "targetProfileId", release.getTargetProfileId(),
                "sourceArtifactId", release.getSourceArtifactId() == null ? "" : release.getSourceArtifactId()
            )
        );

        scheduleApplyAfterCommit(deploymentId, versionId, release.getId());
        return toReleaseSummary(release);
    }

    void recheckFleetIndex(DeploymentEntity deployment, DeploymentVersionEntity version,
            DeploymentTargetProfileEntity target, DeploymentReleaseEntity release, String operationKey,
            FleetLedger.Handover approval) {
        var image=productionRecovery.fleetPublication(release);
        FleetReleaseTrust.require(image!=null && !approval.rollback() && release.getId().equals(image.replacement()),
            "FLEET_DOCUMENT_REVIEW_MISSING");
        requeueIndexPreflight(deployment,version,target,image,operationKey,approval);
    }

    @Transactional
    void recheckStoppedWriter(FleetCoordinator.Replacement permit,String artifact,String operationKey) {
        FleetInventory.actor();
        var item=permit.item();
        var deployment=deploymentRepository.findByIdForUpdate(item.deploymentId()).orElseThrow();
        deploymentAccessService.requireDeploymentOperatorAccess(deployment);
        var version=versionRepository.findById(item.desiredVersion()).orElseThrow();
        var release=releaseRepository.findByIdForUpdate(item.newRelease()).orElseThrow();
        var latest=releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(item.deploymentId()).orElseThrow();
        var run=verificationRunRepository.findById(release.getVerificationRunId()).orElseThrow();
        var target=deploymentProvisioningService.selectedTargetProfile(item.targetId());
        DeploymentEnvironmentPolicyGuard.requireAllowed(deployment,target);
        FleetReleaseTrust.require(!isRecoveryDestination(item.targetId()) && "APPLY_FAILED".equals(deployment.getStatus())
            && item.sourceVersion().equals(deployment.getActiveVersionId()) && item.deploymentId().equals(version.getDeploymentId())
            && "PUBLISHED".equals(version.getStatus()) && latest.getId().equals(release.getId())
            && item.targetId().equals(release.getTargetProfileId()) && version.getId().equals(release.getDeploymentVersionId())
            && artifact.equals(release.getSourceArtifactId()) && !deploymentReleaseExecutionService.isApplyExecuting(release.getId())
            && "PRE_APPLY".equals(run.getVerificationType()) && "PASSED".equals(run.getStatus())
            && release.getId().equals(run.getReleaseId()) && version.getId().equals(run.getDeploymentVersionId())
            && deployment.getId().equals(run.getDeploymentId()),"FLEET_RECHECK_NOT_REQUESTED");
        var details=(ObjectNode)readJson(release.getProvisioningDetailsJson());
        if ("STOPPED_REAPPLY".equals(permit.phase())) {
            FleetEmbeddedContinuation.requireInterruptedBootstrap(release,details);
            FleetReleaseTrust.require(embeddedContinuation.installed(item.deploymentId(),item.targetId(),item.sourceRelease()),
                "FLEET_PLACEMENT_DRIFT");
        } else if ("ENVIRONMENT_RECHECK".equals(permit.phase())) {
            embeddedContinuation.requireEnvironmentFailure(release,details,item.sourceRelease());
        } else if ("FAILED".equals(item.state())) {
            FleetEmbeddedContinuation.requireDeskRegistrationFailure(release,details);
            FleetReleaseTrust.require(embeddedContinuation.installed(item.deploymentId(),item.targetId(),item.sourceRelease()),
                "FLEET_PLACEMENT_DRIFT");
        } else {
            FleetEmbeddedContinuation.requireStoppedWriterFailure(release,details);
        }
        var auth=deploymentOperations.require(deployment,version,release);
        FleetReleaseTrust.require(operationKey.equals(auth.operationKey()) && PlatformSecurityContext.actorIdOrSystem().equals(auth.actorId()),
            "FLEET_APPLY_RECEIPT_MISSING");
        runtimeAuthorityService.requireReleaseUnchangedForProvisioning(deployment,version,release);
        switch (permit.phase()) {
            case "STOPPED_REAPPLY" -> {
                details.put("bootstrapReapply",run.getId());
                details.set("previousBootstrapProgress", details.remove("progress"));
            }
            case "ENVIRONMENT_RECHECK" -> {
                details.put("environmentRecheck",run.getId());
                details.set("previousEnvironmentProgress", details.remove("progress"));
            }
            default -> {
                details.put("forceRecheck",run.getId());
                details.set("previousForceProgress", details.remove("progress"));
            }
        }
        release.setProvisioningDetailsJson(details.toString());
        queueReviewedRetry(deployment,release,"Stopped writer recheck queued.");
        platformAuditService.record("FLEET_FORCE_RECHECK_REQUESTED","DEPLOYMENT_RELEASE",release.getId(),
            java.util.Map.of("deploymentId",deployment.getId(),"previousVerification",run.getId(),"itemId",item.id()));
        scheduleApplyAfterCommit(deployment.getId(),version.getId(),release.getId());
    }

    // Re-enter the normal queue only before any provider effects. Preserve the original
    // operation, frozen authority, failed verification and authorization instead of issuing new ones.
    private DeploymentReleaseSummary requeueIndexPreflight(DeploymentEntity deployment, DeploymentVersionEntity version,
            DeploymentTargetProfileEntity target, ProductionRecoveryReview.DocumentImage image, String operationKey,
            FleetLedger.Handover approval) {
        var release = releaseRepository.findByIdForUpdate(image.replacement()).orElseThrow();
        var latest = releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deployment.getId()).orElseThrow();
        if (!latest.getId().equals(release.getId()) || release.getVerificationRunId()==null
            || release.getProviderResourceHandleId()!=null || deploymentReleaseExecutionService.isApplyExecuting(release.getId()))
            throw new ResponseStatusException(CONFLICT,"Review the current recovery before retrying.");
        var run = verificationRunRepository.findById(release.getVerificationRunId()).orElseThrow();
        boolean remount=approval!=null && "FAILED".equals(release.getStatus());
        if (remount) RecoveryIndexProbe.requireMountFailure(release,run,readJson(release.getProvisioningDetailsJson()));
        else RecoveryIndexProbe.requireBlocked(release,run,readJson(run.getChecksJson()));
        if (approval==null) productionRecovery.requireDispatch(deployment,version,release,target);
        else requireDocumentHandover(approval,version,release);
        productionRecovery.requirePublication(release,deploymentSourceArtifactService.require(image.artifact()));
        var auth = deploymentOperations.require(deployment,version,release);
        if (!operationKey.equals(auth.operationKey()) || !PlatformSecurityContext.actorIdOrSystem().equals(auth.actorId()))
            throw new ResponseStatusException(CONFLICT,"Recovery authorization changed.");
        runtimeAuthorityService.requireReleaseUnchangedForProvisioning(deployment,version,release);
        documentBindingResolver.requireUnchanged(deployment,version,release);
        var proof = RecoveryIndexProbe.read(objectMapper,deployment,release,image,approval!=null);
        var details = (ObjectNode)readJson(release.getProvisioningDetailsJson());
        if ((!remount && details.has("indexRecheck")) || details.has("mountRecheck") || details.has("postProvisionResume"))
            throw new ResponseStatusException(CONFLICT,"Review the previous index recheck.");
        if (remount) {
            details.put("mountRecheck",run.getId());
            details.set("previousMountProgress",details.remove("progress"));
        } else details.put("indexRecheck",run.getId());
        release.setProvisioningDetailsJson(details.toString());
        queueReviewedRetry(deployment,release,"Private index recheck queued.");
        platformAuditService.record(remount?"FLEET_MOUNT_RECHECK_REQUESTED":"REBUILD_INDEX_RECHECK_REQUESTED","DEPLOYMENT_RELEASE",release.getId(),
            java.util.Map.of("deploymentId",deployment.getId(),"previousVerification",run.getId(),"probe",proof.message()));
        scheduleApplyAfterCommit(deployment.getId(),version.getId(),release.getId());
        return toReleaseSummary(release);
    }

    private void queueReviewedRetry(DeploymentEntity deployment,DeploymentReleaseEntity release,String description) {
        release.setStatus("APPLY_REQUESTED");
        release.setProvisioningStatus("QUEUED");
        release.setVerificationStatus("PENDING");
        release.setCurrentStepKey("queue_release");
        release.setCurrentStepDescription(description);
        release.setErrorMessage(null);
        release.setUpdatedAt(Instant.now());
        deployment.setStatus("APPLY_REQUESTED");
        deployment.setUpdatedAt(release.getUpdatedAt());
        deploymentRepository.save(deployment);
        releaseRepository.saveAndFlush(release);
    }

    private RuntimeAuthorityBinding.Snapshot freezeRuntimeAuthorityCandidateIfRequired(
        DeploymentEntity deployment,
        DeploymentVersionEntity version,
        DeploymentTargetProfileEntity targetProfile
    ) {
        JsonNode securityConfig = readJson(version.getSecurityConfigJson());
        boolean productized = customerOfferDeploymentRepository.existsById(deployment.getId());
        boolean publicRuntimeRequested = ManagedDeploymentProfileCatalog.publicRuntimeRequested(securityConfig);
        JsonNode drain = readJson(version.getProviderConfigJson()).path("operationalDrainEnabled");
        boolean privateTasks = com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.enabled(
            readJson(version.getBehaviorConfigJson()));
        boolean privateWorkflows = com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.enabled(
            readJson(version.getBehaviorConfigJson()));
        boolean authorityRequired = productized || publicRuntimeRequested || privateTasks || privateWorkflows
            || ManagedDeploymentProfileCatalog.targetScopedAuthorityEnabled(securityConfig)
            || drain.isBoolean() && drain.booleanValue();
        if (!authorityRequired) {
            return null;
        }

        List<String> reviewedOrigins = reviewedRuntimeAuthorityOrigins(version, productized || publicRuntimeRequested);
        return runtimeAuthorityService.freezeCandidateForAuthorizedApply(
            deployment.getId(),
            targetProfile.getId(),
            version.getId(),
            reviewedOrigins
        );
    }



    private List<String> reviewedRuntimeAuthorityOrigins(DeploymentVersionEntity version, boolean required) {
        JsonNode securityConfig = readJson(version.getSecurityConfigJson());
        List<String> reviewedOrigins = Arrays.stream(securityConfig.path("corsAllowedOrigins").asText("").split(","))
            .map(String::trim)
            .filter(StringUtils::hasText)
            .toList();
        if (required && reviewedOrigins.isEmpty()) {
            throw new ResponseStatusException(
                CONFLICT,
                "Runtime authority requires reviewed exact HTTPS origins in published security corsAllowedOrigins."
            );
        }
        return reviewedOrigins;
    }

    private void requireBehaviorReleaseSupport(DeploymentEntity deployment,
                                               DeploymentVersionEntity version,
                                               String sourceArtifactId,
                                               DeploymentTargetProfileEntity targetProfile) {
        JsonNode behaviorConfig = readJson(version.getBehaviorConfigJson());
        DeploymentBehaviorCatalogService.Validation validation = deploymentBehaviorCatalogService.validate(
            behaviorConfig,
            deployment.getBehaviorType()
        );
        if (!validation.valid()) {
            throw new ResponseStatusException(CONFLICT, validation.message());
        }

        DeploymentBehaviorType behaviorType = DeploymentBehaviorType.require(deployment.getBehaviorType());
        DeploymentBehaviorCatalogService.RuntimeRequirements requirements =
            deploymentBehaviorCatalogService.releaseRequirements(behaviorConfig);
        boolean documentKnowledgeRequired = requiresDocumentKnowledge(version);
        boolean externalHttpIntegrationRequired = requiresExternalHttpIntegration(version);
        boolean customerBackendIngestionRequired = requiresCustomerBackendIngestion(version);
        boolean managedMcpRequired = com.ai.fabric.platform.backend.mcp.runtime.McpConnectionReadiness.required(readJson(version.getActionsConfigJson()));
        boolean decisionRecoveryRequired = DeploymentDecisionRecoveryConfig.requested(readJson(version.getProviderConfigJson()));
        boolean autonomyRequired = DeploymentConversationalAutonomyConfig.enabled(readJson(version.getProviderConfigJson()));
        boolean profiledRetrievalRequired = KnowledgeRetrievalSettings.profileEnabled(readJson(version.getProviderConfigJson()));
        boolean operationalDrainRequired = readJson(version.getProviderConfigJson()).path("operationalDrainEnabled").asBoolean(false);
        boolean taskReceiptsRequired = com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler
            .requiresReceipts(behaviorConfig, readJson(version.getActionsConfigJson()));
        if (!requirements.capabilityManifestRequired()
            && !documentKnowledgeRequired
            && !externalHttpIntegrationRequired
            && !customerBackendIngestionRequired
            && !managedMcpRequired
            && !operationalDrainRequired
            && !decisionRecoveryRequired
            && !autonomyRequired
            && !profiledRetrievalRequired) {
            if (!StringUtils.hasText(sourceArtifactId)) {
                return;
            }
            var conversationalArtifact = deploymentSourceArtifactService.require(sourceArtifactId);
            requireRuntimeArtifact(conversationalArtifact);
            JsonNode conversationalManifest = sourceCapabilityManifestService.read(
                conversationalArtifact.getCapabilityManifestJson()
            );
            if (conversationalManifest.isEmpty()) {
                return;
            }
        }
        if (!StringUtils.hasText(sourceArtifactId)) {
            throw new ResponseStatusException(
                CONFLICT,
                behaviorType.name() + " apply requires an explicit reviewed sourceArtifactId."
            );
        }

        String sourceStrategy = readJson(targetProfile.getResourceDefaultsJson())
            .path("sourceStrategy")
            .asText(targetProfile.getSourceStrategy());
        if (targetProfile.getProviderType() != com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType.COOLIFY
            || !"IMAGE_SOURCE".equalsIgnoreCase(sourceStrategy.replace('-', '_'))) {
            throw new ResponseStatusException(
                CONFLICT,
                "Capability-attested behaviors require a Coolify IMAGE_SOURCE target so the selected immutable artifact is the build that gets deployed."
            );
        }
        if ((!requirements.migrationIds().isEmpty() || documentKnowledgeRequired || externalHttpIntegrationRequired || operationalDrainRequired || taskReceiptsRequired)
            && !DeploymentAiStateStorageSelection.durable(readJson(version.getProviderConfigJson()),
                readJson(targetProfile.getResourceDefaultsJson()))) {
            throw new ResponseStatusException(
                CONFLICT,
                behaviorType.name()
                    + " requires a dedicated PostgreSQL AI-state store because its runtime contract includes durable migrations."
            );
        }

        var artifact = deploymentSourceArtifactService.require(sourceArtifactId);
        requireRuntimeArtifact(artifact);
        if (artifact.getPromotedAt() == null || !StringUtils.hasText(artifact.getPromotionChannel())) {
            throw new ResponseStatusException(CONFLICT, "Source artifact must be reviewed and promoted before apply.");
        }
        String expectedPromotionChannel = expectedPromotionChannel(targetProfile.getEnvironmentName());
        if (!DeploymentArtifactPromotionPolicy.allows(artifact.getPromotionChannel(), expectedPromotionChannel)) {
            throw new ResponseStatusException(
                CONFLICT,
                "Source artifact promotion channel " + artifact.getPromotionChannel()
                    + " does not match target environment " + targetProfile.getEnvironmentName() + "."
            );
        }
        JsonNode manifest = sourceCapabilityManifestService.read(artifact.getCapabilityManifestJson());
        DeploymentSourceCapabilityManifestService.NormalizedCapabilityManifest normalized =
            sourceCapabilityManifestService.normalize(manifest);
        if (!StringUtils.hasText(artifact.getCapabilityManifestHash())
            || !artifact.getCapabilityManifestHash().equals(normalized.hash())) {
            throw new ResponseStatusException(
                CONFLICT,
                "Source artifact capability manifest hash is missing or does not match its content."
            );
        }
        if (!version.getAiFabricFrameworkVersion().equals(manifest.path("aiFabricVersion").asText(""))) {
            throw new ResponseStatusException(
                CONFLICT,
                "Source artifact AI Fabric version does not match the published deployment version."
            );
        }
        sourceCapabilityManifestService.requireSupports(
            manifest,
            requirements
        );
        if (managedMcpRequired) sourceCapabilityManifestService.requireManagedMcpSupport(manifest);
        if (decisionRecoveryRequired) DeploymentDecisionRecoveryConfig.requireSupport(manifest);
        if (autonomyRequired) DeploymentConversationalAutonomyConfig.requireSupport(manifest, readJson(version.getProviderConfigJson()));
        KnowledgeRetrievalSettings.requireRuntimeSupport(readJson(version.getProviderConfigJson()), manifest);
        if (operationalDrainRequired) {
            com.ai.fabric.platform.backend.deployment.operations.lifecycle.RuntimeDrainArtifactGate.require(manifest);
        }
        if (documentKnowledgeRequired) {
            sourceCapabilityManifestService.requireDocumentKnowledgeSupport(manifest);
        }
        if (externalHttpIntegrationRequired) {
            sourceCapabilityManifestService.requireExternalHttpIntegrationSupport(manifest);
        }
        if (customerBackendIngestionRequired) {
            sourceCapabilityManifestService.requireCustomerBackendIngestionSupport(manifest);
        }
    }

    private void requireRuntimeArtifact(com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity artifact) {
        if (!DeploymentSourceArtifactRole.RUNTIME.name().equals(artifact.getArtifactRole())) {
            throw new ResponseStatusException(CONFLICT, "Deployment releases require a RUNTIME source artifact.");
        }
    }

    private boolean requiresDocumentKnowledge(DeploymentVersionEntity version) {
        return hasExternalDocumentDataset(readJson(version.getMarketplaceDatasetConfigJson()));
    }

    private boolean hasExternalDocumentDataset(JsonNode config) {
        if (!config.path("datasets").isArray()) {
            return false;
        }
        for (JsonNode dataset : config.path("datasets")) {
            if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText(""))) {
                return true;
            }
        }
        return false;
    }

    private boolean requiresExternalHttpIntegration(DeploymentVersionEntity version) {
        return hasExternalHttpDataset(readJson(version.getMarketplaceDatasetConfigJson()));
    }

    private boolean requiresCustomerBackendIngestion(DeploymentVersionEntity version) {
        JsonNode datasets = readJson(version.getMarketplaceDatasetConfigJson()).path("datasets");
        if (!datasets.isArray()) {
            return false;
        }
        for (JsonNode dataset : datasets) {
            if (dataset.path("customerBackendIngestion").path("enabled").asBoolean(false)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasExternalHttpDataset(JsonNode config) {
        if (!config.path("datasets").isArray()) {
            return false;
        }
        for (JsonNode dataset : config.path("datasets")) {
            if ("EXTERNAL_SYNC_HTTP".equals(dataset.path("ingestionMode").asText(""))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasConversationHandover(JsonNode behaviorConfig) {
        return behaviorConfig.path("conversationHandover").path("enabled").asBoolean(false);
    }

    private String expectedPromotionChannel(String environmentName) {
        if (!StringUtils.hasText(environmentName)) {
            return null;
        }
        String normalized = environmentName.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("prod")) {
            return "production";
        }
        if (normalized.contains("stag")) {
            return "staging";
        }
        return null;
    }

    public List<DeploymentReleaseSummary> listReleases(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        return releaseRepository.findByDeploymentIdOrderByCreatedAtDesc(deploymentId).stream()
            .map(this::toReleaseSummary)
            .toList();
    }

    @Transactional
    public DeploymentReleaseSummary reconcileLatestRelease(String deploymentId) {
        getDeploymentForOperatorAction(deploymentId);
        throw new ResponseStatusException(org.springframework.http.HttpStatus.GONE,
            "LEGACY_RELEASE_RECOVERY_RETIRED: inspect the release, recheck verification or submit an explicit new cold apply.");
    }

    public List<DeploymentVerificationRunSummary> listVerificationRuns(String deploymentId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        return verificationRunRepository.findByDeploymentIdOrderByCreatedAtDesc(deploymentId).stream()
            .map(this::toVerificationRunSummary)
            .toList();
    }

    public RailwayProvisioningPlanSummary previewRailwayPlan(String deploymentId, String versionId) {
        DeploymentEntity deployment = getDeployment(deploymentId);
        DeploymentVersionEntity version = versionRepository.findById(versionId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Version not found: " + versionId));
        if (!deploymentId.equals(version.getDeploymentId())) {
            throw new ResponseStatusException(BAD_REQUEST, "Version does not belong to deployment: " + deploymentId);
        }
        return railwayProvisioningPlanService.buildPlan(deployment, version);
    }

    @Transactional
    public DeploymentVerificationRunSummary rerunVerification(String deploymentId) {
        DeploymentEntity deployment = getDeploymentForOperatorAction(deploymentId);
        deployment = getDeploymentForOperatorAction(deploymentId);
        assertNotArchived(deployment, "rerun verification");
        if (deployment.getActiveVersionId() == null) {
            throw new ResponseStatusException(BAD_REQUEST, "Deployment has no active version to verify.");
        }

        String activeVersionId = deployment.getActiveVersionId();
        DeploymentVersionEntity version = versionRepository.findById(activeVersionId)
            .orElseThrow(() -> new ResponseStatusException(
                NOT_FOUND,
                "Active version not found: " + activeVersionId
            ));
        DeploymentReleaseEntity release = releaseRepository
            .findTopByDeploymentIdAndDeploymentVersionIdOrderByCreatedAtDesc(deploymentId, version.getId())
            .orElseThrow(() -> new ResponseStatusException(
                NOT_FOUND,
                "No applied release found for active version: " + version.getVersionLabel()
            ));
        return rerunVerification(deployment, version, release, true);
    }

    @Transactional
    public DeploymentVerificationRunSummary rerunVerification(String deploymentId, String releaseId) {
        if (releaseId == null) {
            return rerunVerification(deploymentId);
        }
        DeploymentEntity deployment = getDeploymentForOperatorAction(deploymentId);
        assertNotArchived(deployment, "rerun verification");
        if (!StringUtils.hasText(releaseId) || releaseId.trim().length() > 64) {
            throw new ResponseStatusException(BAD_REQUEST, "releaseId is required and must not exceed 64 characters.");
        }
        DeploymentReleaseEntity release = releaseRepository.findById(releaseId.trim())
            .filter(value -> deployment.getId().equals(value.getDeploymentId()))
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment release not found."));
        DeploymentTargetReference target = new DeploymentTargetReference(
            deployment.getId(), release.getTargetProfileId(), release.getId()
        );
        DeploymentTargetContextService.Context context = deploymentTargetContexts.resolve(
            target.deploymentId(), target.targetProfileId(), target.releaseId(), true
        );
        offerBoundary.require(context.deployment(), target.targetProfileId(), target.releaseId(),
            com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.Operation.VERIFY,
            "verification-recheck-" + UUID.randomUUID(), Map.of(), null, null, null);

        // Historical target evidence must not overwrite the deployment's current release projection.
        boolean updateDeploymentProjection = context.version().getId().equals(deployment.getActiveVersionId())
            && releaseRepository.findTopByDeploymentIdOrderByCreatedAtDesc(deploymentId)
                .map(latest -> context.release().getId().equals(latest.getId())).orElse(false);
        return rerunVerification(context.deployment(), context.version(), context.release(), updateDeploymentProjection);
    }

    private void requireExternalWorkerDrain(DeploymentEntity deployment, String targetId) {
        // Check the release serving authenticated MCP calls, not the editable draft or a different target.
        var current = releaseRepository.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(deployment.getId(), targetId)
            .stream().filter(row -> "ACTIVE".equals(row.getProvisioningStatus()) &&
                ("VERIFYING".equals(row.getStatus()) || "APPLIED_VERIFIED".equals(row.getStatus())
                    || "APPLIED_VERIFICATION_FAILED".equals(row.getStatus()))).findFirst().orElse(null);
        if (current == null) return;
        var prior = versionRepository.findById(current.getDeploymentVersionId())
            .orElseThrow(() -> new ResponseStatusException(CONFLICT, "ACTIVE_VERSION_NOT_FOUND"));
        var behavior = readJson(prior.getBehaviorConfigJson());
        if (!DeploymentReleaseVerificationService.requiresWorkerDrain(behavior)) return;
        var context = deploymentTargetContexts.resolveOwnedRead(deployment.getId(), targetId, current.getId(),
            deployment.getCustomerId(), deployment.getTenantId());
        if (!deploymentReleaseVerificationService.workerDrained(context.deployment(), current, behavior))
            throw new ResponseStatusException(CONFLICT, "WORKER_DRAIN_REQUIRED: Stop new reviews on the current release "
                + "and wait for active reviews and their deliveries to finish before replacing it.");
    }

    private DeploymentVerificationRunSummary rerunVerification(DeploymentEntity deployment,
                                                                DeploymentVersionEntity version,
                                                                DeploymentReleaseEntity release,
                                                                boolean updateDeploymentProjection) {
        if (com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService.ACTIVE_RELEASE_STATUSES.contains(release.getStatus())
            || deploymentReleaseExecutionService.isApplyExecuting(release.getId())) {
            throw new ResponseStatusException(CONFLICT, "RELEASE_APPLY_IN_PROGRESS");
        }

        DeploymentVerificationRunEntity verificationRun = runVerification(
            deployment,
            version,
            release,
            "MANUAL_RERUN",
            updateDeploymentProjection
        );
        platformAuditService.record(
            "VERIFICATION_RERUN_REQUESTED",
            "DEPLOYMENT_VERIFICATION_RUN",
            verificationRun.getId(),
            java.util.Map.of(
                "deploymentId", deployment.getId(),
                "releaseId", release.getId(),
                "versionId", version.getId()
            )
        );
        return toVerificationRunSummary(verificationRun);
    }

    @Transactional
    public void ensureBootstrapSample() {
        if (deploymentRepository.count() > 0) {
            return;
        }

        DeploymentSummary bootstrap = createDeployment(new CreateDeploymentRequest(
            "Sample Commerce Dev",
            "dev",
            "dev-openai-lucene",
            "commerce"
        ));
        DeploymentDraftResponse draft = getActiveDraftForDeployment(bootstrap.id());
        DeploymentVersionSummary version = publishDraft(draft.id());
        if ("RAILWAY_STUB".equalsIgnoreCase(provisioningProperties.mode())) {
            applyVersion(bootstrap.id(), version.id());
        }
    }

    private DeploymentEntity getDeployment(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        return deploymentAccessService.requireDeploymentAccess(deployment);
    }

    private DeploymentEntity getDeploymentForOperatorAction(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        deployment = deploymentAccessService.requireDeploymentOperatorAccess(deployment);
        assertDeletionNotPending(deployment, "perform operator actions on");
        return deployment;
    }

    private DeploymentEntity getDeploymentForEditorAction(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        deployment = deploymentAccessService.requireDeploymentEditorAccess(deployment);
        assertDeletionNotPending(deployment, "edit");
        return deployment;
    }

    private DeploymentEntity getDeploymentForAdminAction(String deploymentId) {
        DeploymentEntity deployment = deploymentRepository.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Deployment not found: " + deploymentId));
        deployment = deploymentAccessService.requireDeploymentAdminAccess(deployment);
        assertDeletionNotPending(deployment, "administer");
        return deployment;
    }

    private void requirePlatformAdminForExplicitBindingRequest(String customerId, String tenantId) {
        if (!StringUtils.hasText(customerId) && !StringUtils.hasText(tenantId)) {
            return;
        }
        PlatformPrincipal principal = PlatformSecurityContext.currentPrincipal();
        if (principal != null && principal.role() == PlatformRole.PLATFORM_OPERATOR && StringUtils.hasText(customerId)) {
            deploymentAccessService.requireStaffCustomerAccess(customerId.trim());
            return;
        }
        if (principal != null
            && principal.role() != PlatformRole.PLATFORM_ADMIN
            && principal.role() != PlatformRole.CUSTOMER_ADMIN) {
            throw new ResponseStatusException(
                FORBIDDEN,
                "Explicit customer or tenant binding is restricted to platform administrators and scoped customer administrators."
            );
        }
    }

    private boolean deploymentVersionRepositoryHasHistory(String deploymentId) {
        return versionRepository.countByDeploymentId(deploymentId) > 0;
    }

    private boolean deploymentReleaseRepositoryHasHistory(String deploymentId) {
        return releaseRepository.countByDeploymentId(deploymentId) > 0;
    }

    private boolean sameBindingRequest(DeploymentEntity deployment, UpdateDeploymentTenantBindingRequest request) {
        if (!StringUtils.hasText(request.tenantId())) {
            return false;
        }
        String requestedTenantId = request.tenantId().trim();
        String requestedCustomerId = StringUtils.hasText(request.customerId()) ? request.customerId().trim() : deployment.getCustomerId();
        return requestedTenantId.equals(deployment.getTenantId()) && requestedCustomerId.equals(deployment.getCustomerId());
    }

    private DeploymentDraftEntity latestDraft(String deploymentId) {
        return draftRepository.findTopByDeploymentIdOrderByRevisionNumberDesc(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "No draft found for deployment: " + deploymentId));
    }

    private DeploymentDraftEntity createInitialDraft(DeploymentEntity deployment,
                                                     DeploymentTemplateSummary template,
                                                     String curatedModuleId,
                                                     String vectorProvisioningMode,
                                                     Instant now) {
        DeploymentDraftEntity draft = new DeploymentDraftEntity();
        draft.setId(generateId("drf"));
        draft.setDeploymentId(deployment.getId());
        draft.setRevisionNumber(1);
        draft.setStatus("DRAFT");
        draft.setEntityConfigContractVersion(EntityConfigContractService.CONTRACT_VERSION_V04);
        draft.setActionsConfigJson(writeJson(defaultActionsConfig()));
        draft.setEntityConfigJson(writeJson(defaultEntityConfig(template)));
        draft.setRoutingConfigJson(writeJson(defaultRoutingConfig()));
        draft.setProviderConfigJson(writeJson(defaultProviderConfig(
            deployment,
            template,
            curatedModuleId,
            vectorProvisioningMode
        )));
        draft.setSecurityConfigJson(writeJson(defaultSecurityConfig()));
        draft.setPromptConfigJson(writeJson(defaultPromptConfig(curatedModuleId)));
        draft.setKnowledgeSourceConfigJson(writeJson(defaultKnowledgeSourceConfig()));
        draft.setShellConfigJson(writeJson(defaultShellConfig(curatedModuleId)));
        draft.setMarketplaceDatasetConfigJson(writeJson(defaultMarketplaceDatasetConfig()));
        draft.setBehaviorConfigJson(writeJson(
            deploymentBehaviorCatalogService.defaultConfig(deployment.getBehaviorType())
        ));
        draft.setCreatedAt(now);
        draft.setUpdatedAt(now);
        return draft;
    }

    private JsonNode defaultActionsConfig() {
        ObjectNode root = objectMapper.createObjectNode();
        ArrayNode actions = objectMapper.createArrayNode();
        root.set("actions", actions);
        return root;
    }

    private JsonNode defaultEntityConfig(DeploymentTemplateSummary template) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode aiConfig = root.putObject("ai-config");
        aiConfig.put(
            "vector-dimensions",
            ManagedDeploymentProfileCatalog.defaultVectorDimensions(template.embeddingProvider(), template.vectorStrategy())
        );
        root.set("ai-entities", objectMapper.createObjectNode());
        return root;
    }

    private JsonNode defaultRoutingConfig() {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode connector = root.putObject("connector");
        ObjectNode inboundAuth = connector.putObject("inbound-auth");
        inboundAuth.put("allow-unauthenticated", false);
        ObjectNode apiKey = inboundAuth.putObject("api-key");
        apiKey.put("enabled", true);
        apiKey.put("header", "X-AIFABRIC-API-KEY");
        apiKey.put("value", "${CONNECTOR_API_KEY}");
        connector.putObject("upstream");
        root.putObject("actions");
        return root;
    }

    private JsonNode defaultKnowledgeSourceConfig() {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("contractVersion", "KNOWLEDGE_SOURCE_CONFIG_V1");
        root.set("sources", objectMapper.createArrayNode());
        return root;
    }

    private JsonNode defaultShellConfig(String curatedModuleId) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("contractVersion", "SHELL_CONFIG_V1");
        root.set("modules", objectMapper.createArrayNode());
        root.set("cards", objectMapper.createArrayNode());
        root.set("starterPrompts", objectMapper.createArrayNode());
        root.set("greeting", objectMapper.createObjectNode());
        String normalizedCuratedModuleId = deploymentCuratedModuleCatalogService.normalizeModuleId(curatedModuleId);
        if ("support".equals(normalizedCuratedModuleId)) {
            root.put("defaultConversationMode", "thinker_deep");
            root.putArray("allowedConversationModes")
                .add("thinker_deep")
                .add("executor");
            root.with("greeting")
                .put("title", "Support Desk")
                .put("message", "Ask about help-center guidance, troubleshooting steps, support policies, or available support actions.");
            root.withArray("starterPrompts")
                .addObject()
                .put("id", "support-capabilities")
                .put("label", "What can you help me with?")
                .put("query", "What can you help me with?")
                .put("moduleId", "support");
            root.withArray("starterPrompts")
                .addObject()
                .put("id", "refund-policy")
                .put("label", "Summarize refund policy")
                .put("query", "Summarize the refund policy from the help center")
                .put("moduleId", "docs");
            root.withArray("starterPrompts")
                .addObject()
                .put("id", "notification-troubleshooting")
                .put("label", "Troubleshoot notifications")
                .put("query", "Help me troubleshoot why notifications are not sending")
                .put("moduleId", "support");
        }
        return root;
    }

    private JsonNode defaultMarketplaceDatasetConfig() {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("contractVersion", "MARKETPLACE_DATASET_CONFIG_V1");
        root.set("datasets", objectMapper.createArrayNode());
        return root;
    }

    private JsonNode defaultProviderConfig(DeploymentEntity deployment,
                                           DeploymentTemplateSummary template,
                                           String curatedModuleId,
                                           String vectorProvisioningMode) {
        ObjectNode root = objectMapper.createObjectNode();
        DeploymentCuratedModuleSummary curatedModule = deploymentCuratedModuleCatalogService.resolveSummary(curatedModuleId);
        String effectiveVectorProvisioningMode = ManagedDeploymentProfileCatalog.normalizeVectorProvisioningMode(
            vectorProvisioningMode,
            resolveInitialVectorProvisioningMode(template, vectorProvisioningMode)
        );
        root.put("llmProvider", template.llmProvider());
        root.put("embeddingProvider", template.embeddingProvider());
        root.put("vectorStrategy", template.vectorStrategy());
        root.put("vectorProvisioningMode", effectiveVectorProvisioningMode);
        root.put("runtimeProfile", template.runtimeProfile());
        root.put("connectorProfile", template.connectorProfile());
        // Seed new drafts only. Missing placement in a published version still means standalone.
        root.put("connectorPlacement", ("managed-configuration-assistant".equals(template.id())
            ? ConnectorPlacement.SEPARATE : newBrainConnectorPlacement).name());
        root.put("curatedModuleId", curatedModule.id());
        root.put("promptPresetId", curatedModule.promptPresetId());
        if (StringUtils.hasText(curatedModule.runtimeCuratedPack())) {
            root.put("curatedPackId", curatedModule.runtimeCuratedPack());
        }
        seedProviderDefaults(root, template);
        seedVectorDefaults(root, deployment, template, effectiveVectorProvisioningMode);
        ManagedBrainQualityDefaults.seedProviderConfig(root);
        return root;
    }

    private void seedProviderDefaults(ObjectNode root, DeploymentTemplateSummary template) {
        String llmProvider = template.llmProvider();
        String embeddingProvider = template.embeddingProvider();
        int defaultOpenAiEmbeddingDimensions = ManagedDeploymentProfileCatalog.defaultVectorDimensions(
            ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_OPENAI,
            template.vectorStrategy()
        );

        if (ManagedDeploymentProfileCatalog.LLM_PROVIDER_OPENAI.equals(llmProvider)
            || ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_OPENAI.equals(embeddingProvider)) {
            root.put("openaiModel", ManagedDeploymentProfileCatalog.defaultLlmModel(ManagedDeploymentProfileCatalog.LLM_PROVIDER_OPENAI));
            root.put("openaiEmbeddingModel", ManagedDeploymentProfileCatalog.defaultEmbeddingModel(ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_OPENAI));
            root.put("openaiEmbeddingDimensions", defaultOpenAiEmbeddingDimensions);
        }
        if (ManagedDeploymentProfileCatalog.LLM_PROVIDER_ANTHROPIC.equals(llmProvider)) {
            root.put("anthropicModel", ManagedDeploymentProfileCatalog.defaultLlmModel(ManagedDeploymentProfileCatalog.LLM_PROVIDER_ANTHROPIC));
        }
        if (ManagedDeploymentProfileCatalog.LLM_PROVIDER_AZURE.equals(llmProvider)
            || ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_AZURE.equals(embeddingProvider)) {
            root.put("azureApiVersion", ManagedDeploymentProfileCatalog.azureApiVersion(null));
        }
        if (ManagedDeploymentProfileCatalog.LLM_PROVIDER_COHERE.equals(llmProvider)
            || ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_COHERE.equals(embeddingProvider)) {
            root.put("cohereModel", ManagedDeploymentProfileCatalog.defaultLlmModel(ManagedDeploymentProfileCatalog.LLM_PROVIDER_COHERE));
            root.put("cohereEmbeddingModel", ManagedDeploymentProfileCatalog.defaultEmbeddingModel(ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_COHERE));
        }
        if (ManagedDeploymentProfileCatalog.LLM_PROVIDER_GEMINI.equals(llmProvider)
            || ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_GEMINI.equals(embeddingProvider)) {
            root.put("geminiModel", ManagedDeploymentProfileCatalog.defaultLlmModel(ManagedDeploymentProfileCatalog.LLM_PROVIDER_GEMINI));
            root.put("geminiEmbeddingModel", ManagedDeploymentProfileCatalog.defaultEmbeddingModel(ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_GEMINI));
        }
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_ONNX.equals(embeddingProvider)) {
            root.put("onnxModelAlias", ManagedDeploymentProfileCatalog.defaultEmbeddingModel(ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_ONNX));
            root.put("onnxMaxSequenceLength", 512);
            root.put("onnxUseGpu", false);
        }
    }

    private void seedVectorDefaults(ObjectNode root,
                                    DeploymentEntity deployment,
                                    DeploymentTemplateSummary template,
                                    String vectorProvisioningMode) {
        String vectorStrategy = template.vectorStrategy();
        int vectorDimensions = ManagedDeploymentProfileCatalog.defaultVectorDimensions(template.embeddingProvider(), vectorStrategy);

        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_QDRANT.equals(vectorStrategy)) {
            root.put("qdrantPort", ManagedDeploymentProfileCatalog.DEFAULT_QDRANT_PORT);
            root.put("qdrantGrpcPort", ManagedDeploymentProfileCatalog.DEFAULT_QDRANT_GRPC_PORT);
            root.put("qdrantPreferGrpc", false);
            boolean platformManaged = ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED.equals(vectorProvisioningMode);
            root.put("qdrantManagedCollectionsEnabled", template.managedVectorProvisioningDefault() || platformManaged);
            if (platformManaged) {
                root.put("qdrantCloudProviderId", "aws");
            }
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_PINECONE.equals(vectorStrategy)) {
            root.put("pineconeDimensions", vectorDimensions);
            root.put("pineconeCloud", "aws");
            root.put("pineconeRegion", "us-east-1");
            root.put("pineconeMetric", "cosine");
            root.put("pineconeDeletionProtectionEnabled", false);
            boolean platformManaged = ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED.equals(vectorProvisioningMode);
            root.put("pineconeManagedIndexEnabled", platformManaged);
            if (platformManaged) {
                root.put("pineconeIndexName", defaultManagedPineconeIndexName(deployment));
                root.put("pineconeEnvironment", "");
                root.put("pineconeProjectId", "");
                root.put("pineconeApiHost", "");
            }
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_WEAVIATE.equals(vectorStrategy)) {
            root.put("weaviateScheme", "https");
            root.put("weaviatePort", ManagedDeploymentProfileCatalog.DEFAULT_WEAVIATE_PORT);
            root.put("weaviateConsistencyLevelStrong", false);
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_MILVUS.equals(vectorStrategy)) {
            boolean platformManaged = ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED.equals(vectorProvisioningMode);
            root.put("milvusPort", platformManaged ? 443 : ManagedDeploymentProfileCatalog.DEFAULT_MILVUS_PORT);
            root.put("milvusDatabaseName", "default");
            root.put("milvusSecure", platformManaged);
            root.put("milvusFlushOnWrite", false);
            if (platformManaged) {
                root.put("zillizCloudProjectId", "");
                root.put("zillizCloudRegionId", "");
                root.put("zillizCloudClusterPlan", "Serverless");
            }
        }
    }

    private JsonNode defaultSecurityConfig() {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("authzMode", ManagedDeploymentProfileCatalog.AUTHZ_MODE_ALLOW_VERIFIED);
        root.put("targetScopedAuthorityEnabled", true);
        root.put("publicRuntimeBootstrapEnabled", false);
        root.put("adminApiKeyEnabled", true);
        root.put("connectorApiKeyEnabled", true);
        return root;
    }

    private JsonNode defaultPromptConfig(String curatedModuleId) {
        return ManagedBrainQualityDefaults.promptConfig(deploymentCuratedModuleCatalogService.promptPreset(curatedModuleId));
    }

    private String resolveInitialVectorProvisioningMode(DeploymentTemplateSummary template, String requestedMode) {
        boolean templatePlatformManaged = template.managedVectorProvisioningDefault()
            && ManagedDeploymentProfileCatalog.supportsPlatformManagedVector(template.vectorStrategy());
        String templateDefault = templatePlatformManaged
            ? ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED
            : ManagedDeploymentProfileCatalog.defaultVectorProvisioningMode(template.vectorStrategy(), false);
        String normalized = ManagedDeploymentProfileCatalog.normalizeVectorProvisioningMode(requestedMode, templateDefault);
        if (!ManagedDeploymentProfileCatalog.supportsVectorProvisioningMode(template.vectorStrategy(), normalized)) {
            throw new ResponseStatusException(
                BAD_REQUEST,
                "vectorProvisioningMode '" + normalized + "' is not supported for vectorStrategy '" + template.vectorStrategy() + "'."
            );
        }
        return normalized;
    }

    private String defaultManagedPineconeIndexName(DeploymentEntity deployment) {
        String base = deployment == null ? "" : deployment.getName();
        String normalized = base == null
            ? ""
            : base.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]+", "-").replaceAll("-{2,}", "-");
        normalized = normalized.replaceAll("^-+", "").replaceAll("-+$", "");
        String suffix = deployment == null || deployment.getId() == null ? "index" : deployment.getId().toLowerCase(Locale.ROOT);
        if (!StringUtils.hasText(normalized)) {
            return suffix;
        }
        String candidate = normalized + "-" + suffix;
        return candidate.length() <= 45 ? candidate : candidate.substring(0, 45).replaceAll("-+$", "");
    }

    private String generateId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String writeJson(JsonNode node) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize config", ex);
        }
    }

    private JsonNode readJson(String value) {
        try {
            return value == null || value.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse deployment config JSON.", ex);
        }
    }

    private DeploymentVerificationRunEntity runVerification(DeploymentEntity deployment,
                                                            DeploymentVersionEntity version,
                                                            DeploymentReleaseEntity release,
                                                            String verificationType,
                                                            boolean updateDeploymentProjection) {
        DeploymentVerificationRunEntity verificationRun = deploymentReleaseVerificationService.verify(
            deployment,
            version,
            release,
            verificationType
        );
        verificationRunRepository.save(verificationRun);

        release.setVerificationRunId(verificationRun.getId());
        release.setVerificationStatus(verificationRun.getStatus());
        release.setStatus("PASSED".equals(verificationRun.getStatus())
            ? "APPLIED_VERIFIED"
            : "APPLIED_VERIFICATION_FAILED");
        release.setCurrentStepKey("verification_complete");
        release.setCurrentStepDescription("Verification completed.");
        release.setErrorMessage(null);
        release.setUpdatedAt(Instant.now());
        releaseRepository.save(release);

        if (updateDeploymentProjection) {
            deployment.setStatus("PASSED".equals(verificationRun.getStatus()) ? "ACTIVE" : "VERIFICATION_FAILED");
            deployment.setUpdatedAt(Instant.now());
            deploymentRepository.save(deployment);
        }
        releaseEvents.publishEvent(new DeploymentReleaseVerificationCompleted(release.getId(), verificationRun.getId()));
        return verificationRun;
    }

    private DeploymentConfigSectionDiffSummary sectionDiff(String key,
                                                           String label,
                                                           String draftValue,
                                                           String latestPublishedValue,
                                                           String liveValue,
                                                           String draftJson,
                                                           String latestPublishedJson,
                                                           String liveJson) {
        boolean hasLatestPublished = latestPublishedJson != null;
        boolean hasLive = liveJson != null;
        boolean draftMatchesLatestPublished = hasLatestPublished && safeEquals(draftJson, latestPublishedJson);
        boolean draftMatchesLive = hasLive && safeEquals(draftJson, liveJson);
        boolean liveMatchesLatestPublished = hasLatestPublished && hasLive && safeEquals(liveJson, latestPublishedJson);
        String driftState = determineConfigDriftState(
            hasLatestPublished,
            hasLive,
            draftMatchesLatestPublished,
            draftMatchesLive,
            liveMatchesLatestPublished
        );
        return new DeploymentConfigSectionDiffSummary(
            key,
            label,
            draftValue,
            latestPublishedValue == null ? "Not published" : latestPublishedValue,
            liveValue == null ? "Not applied" : liveValue,
            draftMatchesLatestPublished,
            draftMatchesLive,
            liveMatchesLatestPublished,
            driftState,
            summarizeConfigDrift(label, driftState)
        );
    }

    private String determineConfigDriftState(boolean hasLatestPublished,
                                             boolean hasLive,
                                             boolean draftMatchesLatestPublished,
                                             boolean draftMatchesLive,
                                             boolean liveMatchesLatestPublished) {
        if (!hasLatestPublished) {
            return "DRAFT_ONLY";
        }
        if (!hasLive) {
            return draftMatchesLatestPublished ? "PUBLISHED_NOT_APPLIED" : "DRAFT_AHEAD_UNAPPLIED";
        }
        if (draftMatchesLatestPublished && draftMatchesLive) {
            return "ALIGNED";
        }
        if (draftMatchesLatestPublished) {
            return "LIVE_OUTDATED";
        }
        if (liveMatchesLatestPublished) {
            return "DRAFT_AHEAD";
        }
        if (draftMatchesLive) {
            return "DRAFT_AND_LIVE_REVERTED";
        }
        return "DIVERGED";
    }

    private String summarizeConfigDrift(String label, String driftState) {
        return switch (driftState) {
            case "DRAFT_ONLY" ->
                label + " only exists in the editable draft because nothing has been published yet.";
            case "PUBLISHED_NOT_APPLIED" ->
                label + " matches the latest published version, but no live release has been applied yet.";
            case "DRAFT_AHEAD_UNAPPLIED" ->
                label + " has unpublished draft edits and there is still no live applied release.";
            case "ALIGNED" ->
                label + " is aligned across draft, latest published version, and live deployment.";
            case "LIVE_OUTDATED" ->
                label + " matches the latest published version, but live is still behind.";
            case "DRAFT_AHEAD" ->
                label + " has unpublished draft changes while live still matches the latest published version.";
            case "DRAFT_AND_LIVE_REVERTED" ->
                label + " in draft matches live, but both differ from the latest published version.";
            default ->
                label + " differs across draft, latest published, and live states and needs operator review.";
        };
    }

    private String summarizeConfigDiffCenter(DeploymentVersionEntity latestVersion,
                                             DeploymentVersionEntity liveVersion,
                                             long draftDriftCount,
                                             int totalSections) {
        if (latestVersion == null) {
            return "Only the editable draft exists. Publish a version before you can compare release drift.";
        }
        if (liveVersion == null) {
            return "There is a published version but no live apply yet. "
                + draftDriftCount + " of " + totalSections + " config sections currently differ from the latest published state.";
        }
        if (draftDriftCount == 0 && latestVersion.getId().equals(liveVersion.getId())) {
            return "Draft, latest published version, and live deployment are aligned across all config sections.";
        }
        return draftDriftCount + " of " + totalSections + " config sections require operator review before the next publish or apply.";
    }

    private String actionsSummary(JsonNode actionsConfig) {
        JsonNode actions = actionsConfig.path("actions");
        if (!actions.isArray() || actions.isEmpty()) {
            return "0 actions";
        }
        List<String> names = new ArrayList<>();
        for (JsonNode action : actions) {
            String name = action.path("name").asText("").trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names.size() + " actions" + summarizeListSuffix(names);
    }

    private String entitiesSummary(JsonNode entityConfig) {
        JsonNode entities = entityConfig.path("ai-entities");
        if (!entities.isObject() || entities.isEmpty()) {
            return "0 entity types";
        }
        List<String> names = new ArrayList<>();
        entities.fieldNames().forEachRemaining(names::add);
        return names.size() + " entity types" + summarizeListSuffix(names);
    }

    private String routingSummary(JsonNode routingConfig) {
        JsonNode actions = routingConfig.path("actions");
        if (!actions.isObject() || actions.isEmpty()) {
            return "0 routed actions";
        }
        List<String> names = new ArrayList<>();
        actions.fieldNames().forEachRemaining(names::add);
        return names.size() + " routed actions" + summarizeListSuffix(names);
    }

    private String providerSummary(JsonNode providerConfig) {
        return "LLM=" + textValue(providerConfig, "llmProvider", "not configured")
            + " · Embeddings=" + textValue(providerConfig, "embeddingProvider", "not configured")
            + " · Vector=" + textValue(providerConfig, "vectorStrategy", "not configured")
            + " · Vector mode=" + ManagedDeploymentProfileCatalog.resolveVectorProvisioningMode(providerConfig)
            + " · Runtime=" + textValue(providerConfig, "runtimeProfile", "not configured")
            + " · Connector=" + textValue(providerConfig, "connectorProfile", "not configured")
            + " · Placement=" + textValue(providerConfig, "connectorPlacement", "SEPARATE")
            + " · Curated=" + textValue(providerConfig, "curatedModuleId", "default");
    }

    private String securitySummary(JsonNode securityConfig) {
        int originCount = countDelimitedValues(textValue(securityConfig, "corsAllowedOrigins", ""));
        int patternCount = countDelimitedValues(textValue(securityConfig, "corsAllowedOriginPatterns", ""));
        return "Authz=" + textValue(securityConfig, "authzMode", "not configured")
            + " · Private admin auth=" + enabledDisabled(securityConfig.path("adminApiKeyEnabled").asBoolean(false))
            + " · Connector key=" + enabledDisabled(securityConfig.path("connectorApiKeyEnabled").asBoolean(false))
            + " · CORS origins=" + originCount
            + " · CORS patterns=" + patternCount;
    }

    private String promptSummary(JsonNode promptConfig) {
        List<String> populated = new ArrayList<>();
        for (String key : List.of(
            "systemPrompt",
            "intentExtractionPrompt",
            "actionSelectionPrompt",
            "clarificationPrompt",
            "answerGenerationPrompt",
            "retrievalPrompt",
            "assistantUiPrompt"
        )) {
            String value = promptConfig.path(key).asText("").trim();
            if (!value.isEmpty()) {
                populated.add(key);
            }
        }
        return populated.size() + " populated prompts" + summarizeListSuffix(populated);
    }

    private String summarizeListSuffix(List<String> values) {
        if (values.isEmpty()) {
            return "";
        }
        List<String> sorted = values.stream()
            .map(value -> value == null ? "" : value.trim())
            .filter(value -> !value.isEmpty())
            .sorted(String.CASE_INSENSITIVE_ORDER)
            .toList();
        if (sorted.isEmpty()) {
            return "";
        }
        if (sorted.size() <= 3) {
            return ": " + String.join(", ", sorted);
        }
        return ": " + String.join(", ", sorted.subList(0, 3)) + ", +" + (sorted.size() - 3) + " more";
    }

    private String textValue(JsonNode node, String field, String fallback) {
        String value = node.path(field).asText("").trim();
        return value.isEmpty() ? fallback : value;
    }

    private int countDelimitedValues(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        int count = 0;
        for (String part : value.split(",")) {
            if (!part.trim().isEmpty()) {
                count += 1;
            }
        }
        return count;
    }

    private String enabledDisabled(boolean value) {
        return value ? "enabled" : "disabled";
    }

    private DeploymentSummary toSummary(DeploymentEntity deployment) {
        return toSummary(deployment, platformCustomerTenantService.summarizeBinding(deployment));
    }

    private DeploymentSummary toSummary(DeploymentEntity deployment,
                                        DeploymentTenantBindingSummary binding) {
        String activeVersion = null;
        if (deployment.getActiveVersionId() != null) {
            activeVersion = versionRepository.findById(deployment.getActiveVersionId())
                .map(DeploymentVersionEntity::getVersionLabel)
                .orElse(deployment.getActiveVersionId());
        } else if (deployment.getActiveDraftId() != null) {
            activeVersion = "draft";
        }

        DeploymentSourceSummary source = deploymentSourceResolver.summarize(deployment);

        return new DeploymentSummary(
            deployment.getId(),
            deployment.getName(),
            deployment.getEnvironmentName(),
            deployment.getTemplateId(),
            deployment.getBehaviorType(),
            binding,
            source,
            deployment.getStatus(),
            activeVersion,
            deployment.getRuntimeBaseUrl(),
            StringUtils.hasText(deployment.getConnectorBaseUrl()),
            deployment.isApprovalRequiredForApply(),
            deployment.isApprovalRequiredForDelete(),
            deployment.getCreatedAt(),
            com.ai.fabric.platform.backend.deployment.model.DeploymentPolicySummary.from(deployment.getEnvironmentPolicy())
        );
    }

    private DeploymentTemplateSummary templateForId(String templateId) {
        return templates.stream()
            .filter(item -> item.id().equals(templateId))
            .findFirst()
            .orElseGet(() -> new DeploymentTemplateSummary(
                templateId,
                templateId,
                "Template metadata unavailable.",
                "unknown",
                "unknown",
                "unknown",
                "unknown",
                "unknown",
                false,
                "NONE",
                "Template metadata unavailable."
            ));
    }

    private DeploymentOverviewSummary toOverview(DeploymentEntity deployment) {
        return toOverview(deployment, platformCustomerTenantService.summarizeBinding(deployment));
    }

    private DeploymentOverviewSummary toOverview(DeploymentEntity deployment, DeploymentTenantBindingSummary binding) {
        String activeVersion = null;
        if (deployment.getActiveVersionId() != null) {
            activeVersion = versionRepository.findById(deployment.getActiveVersionId())
                .map(DeploymentVersionEntity::getVersionLabel)
                .orElse(deployment.getActiveVersionId());
        } else if (deployment.getActiveDraftId() != null) {
            activeVersion = "draft";
        }

        DeploymentSourceSummary source = deploymentSourceResolver.summarize(deployment);

        DeploymentReleaseEntity latestRelease = releaseRepository
            .findTopByDeploymentIdOrderByCreatedAtDesc(deployment.getId())
            .orElse(null);
        DeploymentVerificationRunEntity latestVerification = verificationRunRepository
            .findByDeploymentIdOrderByCreatedAtDesc(deployment.getId())
            .stream()
            .findFirst()
            .orElse(null);

        return new DeploymentOverviewSummary(
            deployment.getId(),
            deployment.getName(),
            deployment.getEnvironmentName(),
            deployment.getTemplateId(),
            deployment.getBehaviorType(),
            binding,
            source,
            deploymentAccessService.summarizeAccess(deployment),
            deployment.getStatus(),
            activeVersion,
            determineHealthStatus(deployment, latestRelease, latestVerification),
            determineHealthSummary(deployment, latestRelease, latestVerification),
            deployment.getRuntimeBaseUrl(),
            StringUtils.hasText(deployment.getConnectorBaseUrl()),
            deployment.isApprovalRequiredForApply(),
            deployment.isApprovalRequiredForDelete(),
            toLifecycleSnapshot(latestRelease),
            toVerificationSnapshot(latestVerification),
            toDeletionSummary(deployment),
            deployment.getArchivedAt(),
            deployment.getCreatedAt(),
            deployment.getUpdatedAt()
        );
    }

    private DeploymentDeletionStatusSummary toDeletionSummary(DeploymentEntity deployment) {
        if (deployment.getDeletionStatus() == null || deployment.getDeletionStatus().isBlank()) {
            return null;
        }
        String message = switch (deployment.getDeletionStatus().trim().toUpperCase(Locale.ROOT)) {
            case "QUEUED" -> "Subject to deletion completion. Cleanup is queued.";
            case "RUNNING" -> "Subject to deletion completion. Cleanup is running.";
            case "FAILED" -> deployment.getDeletionFailureMessage() == null || deployment.getDeletionFailureMessage().isBlank()
                ? "Deletion failed. Review the notification details."
                : deployment.getDeletionFailureMessage();
            default -> "Deletion state recorded.";
        };
        return new DeploymentDeletionStatusSummary(
            deployment.getDeletionOperationId(),
            deployment.getDeletionStatus(),
            message,
            deployment.getDeletionRequestedAt(),
            deployment.getDeletionFailureMessage()
        );
    }

    private DeploymentDraftEntity resolveActiveDraft(DeploymentEntity deployment) {
        String draftId = deployment.getActiveDraftId();
        return draftId != null
            ? draftRepository.findById(draftId).orElseGet(() -> latestDraft(deployment.getId()))
            : latestDraft(deployment.getId());
    }

    private DeploymentDraftResponse toDraftResponse(DeploymentDraftEntity draft) {
        try {
            return new DeploymentDraftResponse(
                draft.getId(),
                draft.getDeploymentId(),
                draft.getRevisionNumber(),
                draft.getStatus(),
                objectMapper.readTree(draft.getActionsConfigJson()),
                objectMapper.readTree(draft.getEntityConfigJson()),
                objectMapper.readTree(draft.getRoutingConfigJson()),
                objectMapper.readTree(draft.getProviderConfigJson()),
                objectMapper.readTree(draft.getSecurityConfigJson()),
                objectMapper.readTree(draft.getPromptConfigJson()),
                objectMapper.readTree(draft.getKnowledgeSourceConfigJson()),
                objectMapper.readTree(draft.getShellConfigJson()),
                objectMapper.readTree(draft.getMarketplaceDatasetConfigJson()),
                draft.getCreatedAt(),
                draft.getUpdatedAt(),
                draft.getEntityConfigContractVersion(),
                objectMapper.readTree(draft.getBehaviorConfigJson())
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read draft config", ex);
        }
    }

    private DeploymentWorkspaceDraftSummary toWorkspaceDraftSummary(DeploymentDraftEntity draft) {
        return new DeploymentWorkspaceDraftSummary(
            draft.getId(),
            draft.getRevisionNumber(),
            draft.getStatus(),
            draft.getUpdatedAt()
        );
    }

    private DeploymentWorkspaceLifecycleSummary toWorkspaceLifecycleSummary(DeploymentDraftEntity draft,
                                                                           DeploymentVersionEntity latestVersion,
                                                                           DeploymentVersionEntity liveVersion,
                                                                           DeploymentReleaseEntity latestRelease,
                                                                           DeploymentReleaseEntity liveRelease) {
        boolean hasPublishedVersion = latestVersion != null;
        boolean hasLiveVersion = liveVersion != null;
        boolean savedDraftMatchesLatestPublished = hasPublishedVersion && draftMatchesVersion(draft, latestVersion);
        boolean liveMatchesLatestPublished = hasPublishedVersion
            && hasLiveVersion
            && latestVersion.getId().equals(liveVersion.getId());

        String savedDraftState = determineSavedDraftState(hasPublishedVersion, savedDraftMatchesLatestPublished);
        String liveState = determineLiveState(latestVersion, liveVersion, latestRelease);

        return new DeploymentWorkspaceLifecycleSummary(
            savedDraftState,
            liveState,
            hasPublishedVersion,
            hasLiveVersion,
            savedDraftMatchesLatestPublished,
            liveMatchesLatestPublished,
            latestVersion == null ? null : latestVersion.getId(),
            latestVersion == null ? null : latestVersion.getVersionLabel(),
            latestVersion == null ? null : latestVersion.getPublishedAt(),
            liveVersion == null ? null : liveVersion.getId(),
            liveVersion == null ? null : liveVersion.getVersionLabel(),
            liveRelease == null ? null : liveRelease.getAppliedAt(),
            summarizeWorkspaceLifecycle(savedDraftState, liveState, latestVersion, liveVersion)
        );
    }

    private String determineSavedDraftState(boolean hasPublishedVersion, boolean savedDraftMatchesLatestPublished) {
        if (!hasPublishedVersion) {
            return "NEVER_PUBLISHED";
        }
        return savedDraftMatchesLatestPublished ? "MATCHES_LATEST_PUBLISHED" : "UNPUBLISHED_CHANGES";
    }

    private String determineLiveState(DeploymentVersionEntity latestVersion,
                                      DeploymentVersionEntity liveVersion,
                                      DeploymentReleaseEntity latestRelease) {
        if (latestVersion == null) {
            return "NOT_PUBLISHED";
        }
        if (latestRelease != null
            && latestVersion.getId().equals(latestRelease.getDeploymentVersionId())
            && isReleaseInProgress(latestRelease)) {
            return "LATEST_APPLY_IN_PROGRESS";
        }
        if (latestRelease != null
            && latestVersion.getId().equals(latestRelease.getDeploymentVersionId())
            && ("FAILED".equals(latestRelease.getStatus()) || "PRE_APPLY_BLOCKED".equals(latestRelease.getStatus()))) {
            return "LATEST_APPLY_FAILED";
        }
        if (liveVersion == null) {
            return "LATEST_PUBLISHED_NOT_APPLIED";
        }
        if (latestVersion.getId().equals(liveVersion.getId())) {
            return "LIVE_MATCHES_LATEST_PUBLISHED";
        }
        return "LIVE_OUTDATED";
    }

    private String summarizeWorkspaceLifecycle(String savedDraftState,
                                               String liveState,
                                               DeploymentVersionEntity latestVersion,
                                               DeploymentVersionEntity liveVersion) {
        return switch (savedDraftState) {
            case "NEVER_PUBLISHED" -> "Only the editable draft exists. Publish a version before apply.";
            case "UNPUBLISHED_CHANGES" -> switch (liveState) {
                case "LIVE_MATCHES_LATEST_PUBLISHED" ->
                    "Live deployment matches the latest published version, but the saved draft now contains unpublished changes.";
                case "LIVE_OUTDATED" ->
                    "The saved draft contains unpublished changes and the live deployment is still behind the latest published version.";
                case "LATEST_APPLY_IN_PROGRESS" ->
                    "Apply is still running for the latest published version while the saved draft already contains newer unpublished changes.";
                case "LATEST_APPLY_FAILED" ->
                    "The latest published version failed to apply, and the saved draft has already moved ahead again.";
                case "LATEST_PUBLISHED_NOT_APPLIED" ->
                    "The saved draft contains unpublished changes and there is still no applied live version.";
                default ->
                    "The saved draft contains unpublished changes that are not yet reflected in a published or applied version.";
            };
            default -> switch (liveState) {
                case "LIVE_MATCHES_LATEST_PUBLISHED" ->
                    "Saved draft, latest published version, and live deployment are aligned.";
                case "LIVE_OUTDATED" ->
                    "Saved draft matches the latest published version, but the live deployment is still on "
                        + (liveVersion == null ? "an older release." : liveVersion.getVersionLabel() + ".");
                case "LATEST_APPLY_IN_PROGRESS" ->
                    "The latest published version is currently being applied.";
                case "LATEST_APPLY_FAILED" ->
                    "The latest published version failed to apply. Review diagnostics before retrying.";
                case "LATEST_PUBLISHED_NOT_APPLIED" ->
                    "A published version exists, but it has not been applied yet.";
                default ->
                    "Draft and release state need operator review.";
            };
        };
    }

    private boolean draftMatchesVersion(DeploymentDraftEntity draft, DeploymentVersionEntity version) {
        return safeEquals(draft.getActionsConfigJson(), version.getActionsConfigJson())
            && safeEquals(draft.getEntityConfigJson(), version.getEntityConfigJson())
            && safeEquals(draft.getEntityConfigContractVersion(), version.getEntityConfigContractVersion())
            && safeEquals(draft.getRoutingConfigJson(), version.getRoutingConfigJson())
            && safeEquals(draft.getProviderConfigJson(), version.getProviderConfigJson())
            && safeEquals(draft.getSecurityConfigJson(), version.getSecurityConfigJson())
            && safeEquals(draft.getPromptConfigJson(), version.getPromptConfigJson())
            && safeEquals(draft.getKnowledgeSourceConfigJson(), version.getKnowledgeSourceConfigJson())
            && safeEquals(draft.getShellConfigJson(), version.getShellConfigJson())
            && safeEquals(draft.getMarketplaceDatasetConfigJson(), version.getMarketplaceDatasetConfigJson())
            && behaviorMatches(draft, version);
    }

    private boolean behaviorMatches(DeploymentDraftEntity draft, DeploymentVersionEntity version) {
        if (safeEquals(draft.getBehaviorConfigJson(), version.getBehaviorConfigJson())) return true;
        JsonNode authored = readJson(draft.getBehaviorConfigJson());
        if (!SkillBindings.bound(authored) || SkillBindings.retired(authored)) return false;
        JsonNode published = readJson(version.getBehaviorConfigJson());
        return !SkillBindings.retired(published) && SkillBindings.authored(authored).equals(SkillBindings.authored(published));
    }

    private boolean safeEquals(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private DeploymentVersionSummary toVersionSummary(DeploymentVersionEntity version) {
        JsonNode behaviorConfig = readJson(version.getBehaviorConfigJson());
        return new DeploymentVersionSummary(
            version.getId(),
            version.getDeploymentId(),
            version.getSourceDraftId(),
            version.getVersionLabel(),
            version.getStatus(),
            version.getConfigHash(),
            version.isReindexRequired(),
            version.getPublishedAt(),
            version.getEntityConfigContractVersion(),
            version.getAiFabricFrameworkVersion(),
            behaviorConfig.path("type").asText(""),
            Integer.toString(behaviorConfig.path("contractVersion").asInt(-1)),
            deploymentBehaviorCatalogService.releaseRequirements(behaviorConfig).capabilityManifestRequired()
        );
    }

    private DeploymentPromptRevisionSummary toPromptRevisionSummary(DeploymentPromptRevisionEntity revision) {
        return new DeploymentPromptRevisionSummary(
            revision.getId(),
            revision.getDeploymentId(),
            revision.getSourceDraftId(),
            revision.getRevisionLabel(),
            revision.getRevisionSummary(),
            revision.getCreatedByActorId(),
            revision.getCreatedByDisplayName(),
            countPopulatedPrompts(revision.getPromptConfigJson()),
            revision.getCreatedAt()
        );
    }

    private int countPopulatedPrompts(String promptConfigJson) {
        try {
            JsonNode promptConfig = objectMapper.readTree(promptConfigJson);
            int count = 0;
            for (String key : List.of(
                "systemPrompt",
                "intentExtractionPrompt",
                "actionSelectionPrompt",
                "clarificationPrompt",
                "answerGenerationPrompt",
                "retrievalPrompt",
                "assistantUiPrompt"
            )) {
                if (promptConfig.path(key).isTextual() && !promptConfig.path(key).asText().trim().isEmpty()) {
                    count++;
                }
            }
            return count;
        } catch (Exception ex) {
            return 0;
        }
    }

    private PlatformPrincipal requirePrincipal() {
        PlatformPrincipal principal = PlatformSecurityContext.currentPrincipal();
        if (principal == null) {
            throw new ResponseStatusException(FORBIDDEN, "Platform authentication is required.");
        }
        return principal;
    }

    private DeploymentReleaseSummary toReleaseSummary(DeploymentReleaseEntity release) {
        try {
            return new DeploymentReleaseSummary(
                release.getId(),
                release.getDeploymentId(),
                release.getDeploymentVersionId(),
                release.getStatus(),
                release.getVerificationStatus(),
                release.getProvisioningStatus(),
                release.getProvisioningTarget(),
                release.getTargetProfileId(),
                release.getProviderType(),
                release.getSourceArtifactId(),
                release.getProviderResourceHandleId(),
                release.getCurrentStepKey(),
                release.getCurrentStepDescription(),
                release.getErrorMessage(),
                release.getVerificationRunId(),
                objectMapper.readTree(release.getProvisioningDetailsJson()),
                release.getCreatedAt(),
                release.getAppliedAt(),
                release.getUpdatedAt()
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read provisioning details", ex);
        }
    }

    private String initialReleaseDetails(String stepKey, String description) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode progress = root.putObject("progress");
        progress.put("currentStepKey", stepKey);
        progress.put("currentStepDescription", description);
        progress.put("currentStepStatus", "QUEUED");
        ArrayNode steps = progress.putArray("steps");
        ObjectNode queued = steps.addObject();
        queued.put("key", stepKey);
        queued.put("description", description);
        queued.put("status", "QUEUED");
        queued.put("startedAt", Instant.now().toString());
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to build initial release details.", ex);
        }
    }

    private DeploymentVerificationRunSummary toVerificationRunSummary(DeploymentVerificationRunEntity verificationRun) {
        try {
            return new DeploymentVerificationRunSummary(
                verificationRun.getId(),
                verificationRun.getDeploymentId(),
                verificationRun.getReleaseId(),
                verificationRun.getDeploymentVersionId(),
                verificationRun.getVerificationType(),
                verificationRun.getStatus(),
                verificationRun.getSummaryMessage(),
                objectMapper.readTree(verificationRun.getChecksJson()),
                verificationRun.getCreatedAt(),
                verificationRun.getCompletedAt()
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read verification checks", ex);
        }
    }

    private boolean isReleaseInProgress(DeploymentReleaseEntity release) {
        return switch (release.getStatus()) {
            case "APPLY_REQUESTED", "PRE_APPLY_VERIFYING", "PROVISIONING", "VERIFYING" -> true;
            default -> "QUEUED".equals(release.getProvisioningStatus())
                || "RUNNING".equals(release.getProvisioningStatus())
                || "AWAITING_CONFIRMATION".equals(release.getProvisioningStatus())
                || "RUNNING".equals(release.getVerificationStatus());
        };
    }

    private List<DeploymentEntity> selectDeployments(boolean includeArchived) {
        List<DeploymentEntity> deployments;
        if (includeArchived) {
            deployments = deploymentRepository.findAllByOrderByCreatedAtDesc();
        } else {
            deployments = deploymentRepository.findAllByOrderByCreatedAtDesc().stream()
                .filter(deployment -> deployment.getArchivedAt() == null || deletionPending(deployment))
                .toList();
        }
        return deploymentAccessService.filterVisibleDeployments(deployments);
    }

    private void assertNotArchived(DeploymentEntity deployment, String action) {
        if (isArchived(deployment)) {
            throw new ResponseStatusException(BAD_REQUEST, "Deployment is archived and cannot " + action + ".");
        }
    }

    private void assertActiveEditableDraft(DeploymentEntity deployment, DeploymentDraftEntity draft, String action) {
        if (!draft.getId().equals(deployment.getActiveDraftId())) {
            throw new ResponseStatusException(
                CONFLICT,
                "Only the active draft can " + action + ". Requested draft is historical: " + draft.getId()
            );
        }
        if ("PUBLISHED".equalsIgnoreCase(draft.getStatus())) {
            throw new ResponseStatusException(
                CONFLICT,
                "Published drafts are immutable and cannot " + action + "."
            );
        }
    }

    private void assertDeletionNotPending(DeploymentEntity deployment, String action) {
        if (!deletionPending(deployment)) {
            return;
        }
        throw new ResponseStatusException(
            CONFLICT,
            "Deployment is subject to deletion completion and cannot " + action + " right now."
        );
    }

    private boolean deletionPending(DeploymentEntity deployment) {
        return "QUEUED".equalsIgnoreCase(deployment.getDeletionStatus())
            || "RUNNING".equalsIgnoreCase(deployment.getDeletionStatus());
    }

    private boolean isArchived(DeploymentEntity deployment) {
        return deployment.getArchivedAt() != null || "ARCHIVED".equalsIgnoreCase(deployment.getStatus());
    }

    private String determineRestoredStatus(DeploymentEntity deployment, DeploymentReleaseEntity latestRelease) {
        if (latestRelease != null) {
            return switch (latestRelease.getStatus()) {
                case "APPLIED_VERIFIED", "APPLIED_VERIFICATION_FAILED" -> "ACTIVE";
                case "FAILED", "PRE_APPLY_BLOCKED" -> deployment.getActiveVersionId() != null ? "APPLY_FAILED" : "VERSION_PUBLISHED";
                default -> deployment.getActiveVersionId() != null ? "VERSION_PUBLISHED" : "DRAFT";
            };
        }
        return deployment.getActiveVersionId() != null ? "VERSION_PUBLISHED" : "DRAFT";
    }

    private DeploymentLifecycleSnapshotSummary toLifecycleSnapshot(DeploymentReleaseEntity release) {
        if (release == null) {
            return null;
        }
        return new DeploymentLifecycleSnapshotSummary(
            release.getId(),
            release.getDeploymentVersionId(),
            release.getStatus(),
            release.getProvisioningStatus(),
            release.getVerificationStatus(),
            release.getCurrentStepKey(),
            release.getCurrentStepDescription(),
            release.getUpdatedAt()
        );
    }

    private DeploymentVerificationSnapshotSummary toVerificationSnapshot(DeploymentVerificationRunEntity verificationRun) {
        if (verificationRun == null) {
            return null;
        }

        int passed = 0;
        int warning = 0;
        int failed = 0;
        int skipped = 0;
        try {
            JsonNode checks = objectMapper.readTree(verificationRun.getChecksJson());
            if (checks.isArray()) {
                for (JsonNode check : checks) {
                    String status = check.path("status").asText("UNKNOWN");
                    switch (status) {
                        case "PASSED" -> passed++;
                        case "WARNING" -> warning++;
                        case "FAILED" -> failed++;
                        case "SKIPPED" -> skipped++;
                        default -> {
                        }
                    }
                }
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to read verification summary counts", ex);
        }

        return new DeploymentVerificationSnapshotSummary(
            verificationRun.getId(),
            verificationRun.getStatus(),
            verificationRun.getSummaryMessage(),
            passed,
            warning,
            failed,
            skipped,
            verificationRun.getCompletedAt()
        );
    }

    private String determineHealthStatus(DeploymentEntity deployment,
                                         DeploymentReleaseEntity latestRelease,
                                         DeploymentVerificationRunEntity latestVerification) {
        if (deletionPending(deployment)) {
            return "ATTENTION";
        }
        if ("FAILED".equalsIgnoreCase(deployment.getDeletionStatus())) {
            return "ATTENTION";
        }
        if (isArchived(deployment)) {
            return "ARCHIVED";
        }
        if (latestRelease != null && isReleaseInProgress(latestRelease)) {
            return "PROVISIONING";
        }
        if (latestVerification != null) {
            return switch (latestVerification.getStatus()) {
                case "PASSED" -> "HEALTHY";
                case "FAILED" -> "ATTENTION";
                default -> "REVIEW";
            };
        }
        if (deployment.getActiveVersionId() != null) {
            return "READY_TO_APPLY";
        }
        return "DRAFT";
    }

    private String determineHealthSummary(DeploymentEntity deployment,
                                          DeploymentReleaseEntity latestRelease,
                                          DeploymentVerificationRunEntity latestVerification) {
        if (deletionPending(deployment)) {
            return "Subject to deletion completion. Platform records remain visible until cleanup finishes.";
        }
        if ("FAILED".equalsIgnoreCase(deployment.getDeletionStatus())) {
            return deployment.getDeletionFailureMessage() == null || deployment.getDeletionFailureMessage().isBlank()
                ? "Deletion failed. Review notifications for full details."
                : deployment.getDeletionFailureMessage();
        }
        if (isArchived(deployment)) {
            return "Archived. Hidden from active customer workflows.";
        }
        if (latestRelease != null && isReleaseInProgress(latestRelease)) {
            return latestRelease.getCurrentStepDescription() != null
                ? latestRelease.getCurrentStepDescription()
                : "Apply is still running.";
        }
        if (latestVerification != null) {
            return latestVerification.getSummaryMessage();
        }
        if (deployment.getActiveVersionId() != null) {
            return "A version is published and ready to apply.";
        }
        return "Draft configuration has not been published yet.";
    }

    private void scheduleApplyAfterCommit(String deploymentId, String versionId, String releaseId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deploymentReleaseExecutionService.executeApply(deploymentId, versionId, releaseId);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deploymentReleaseExecutionService.executeApply(deploymentId, versionId, releaseId);
            }
        });
    }
}
