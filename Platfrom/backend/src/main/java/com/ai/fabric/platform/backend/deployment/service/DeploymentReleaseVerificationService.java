package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.config.PlatformVerificationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVerificationRunEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceVerificationPack;
import com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.deployment.skills.SkillBindings;
import com.ai.fabric.platform.backend.assistant.AuthoringNativeCapabilities;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityPurpose;
import com.ai.fabric.platform.backend.deployment.model.DeploymentArtifactBundleSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderConnectivityProbeSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderConnectivitySummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderPreflightSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.DeploymentTenantScopedVectorSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentVectorizationVerificationSummary;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplaceDatasetHandleEntity;
import com.ai.fabric.platform.backend.marketplace.entity.MarketplaceDatasetSyncRunEntity;
import com.ai.fabric.platform.backend.deployment.model.RailwayPreflightCheckSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayPreflightSummary;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplaceDatasetHandleRepository;
import com.ai.fabric.platform.backend.marketplace.repository.MarketplaceDatasetSyncRunRepository;
import com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport;
import com.ai.fabric.platform.backend.security.RuntimePrivateAssertionSigningService;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class DeploymentReleaseVerificationService {
    @Autowired
    private TaskClientProperties taskClients = new TaskClientProperties(List.of());
    @Autowired
    private org.springframework.beans.factory.ObjectProvider<com.ai.fabric.platform.backend.assistant.ManagedAssistantRuntime> managedAssistant;

    @Autowired
    private DeploymentDocumentBindingResolver documentBindingResolver;
    @Autowired
    private DeploymentReleaseRepository releaseRepository;
    @Autowired
    private DeploymentRuntimeAuthorityService runtimeAuthorityService;
    @Autowired
    private ReleaseArtifactResolver effectiveRuntimeArtifacts;
    @Autowired(required = false)
    private DeploymentExistingVectorBindingService existingVectorBindings;
    @Autowired(required = false)
    private ProductionRecoveryReview recoveryReview;
    private static final int JSON_PROBE_MAX_ATTEMPTS = 3;

    private final ObjectMapper objectMapper;
    private final PlatformVerificationProperties verificationProperties;
    private final PlatformSecretService platformSecretService;
    private final DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService;
    private final DeploymentArtifactService deploymentArtifactService;
    private final RailwayPreflightService railwayPreflightService;
    private final DeploymentProviderConnectivityService deploymentProviderConnectivityService;
    private final DeploymentTenantScopedVectorService deploymentTenantScopedVectorService;
    private final DeploymentVectorizationVerificationService deploymentVectorizationVerificationService;
    private final DeploymentConfigCompiler deploymentConfigCompiler;
    private final MarketplaceDatasetHandleRepository marketplaceDatasetHandleRepository;
    private final MarketplaceDatasetSyncRunRepository marketplaceDatasetSyncRunRepository;
    private final DeploymentTargetProfileService deploymentTargetProfileService;
    private final DeploymentProviderRegistry deploymentProviderRegistry;
    private final DeploymentBehaviorCatalogService deploymentBehaviorCatalogService;
    private final HttpClient httpClient;

    DeploymentReleaseVerificationService(ObjectMapper objectMapper,
                                         PlatformVerificationProperties verificationProperties,
                                         PlatformSecretService platformSecretService,
                                         DeploymentConfigCompiler deploymentConfigCompiler,
                                         DeploymentArtifactService deploymentArtifactService,
                                         RailwayPreflightService railwayPreflightService,
                                         DeploymentProviderConnectivityService deploymentProviderConnectivityService,
                                         DeploymentTenantScopedVectorService deploymentTenantScopedVectorService,
                                         DeploymentVectorizationVerificationService deploymentVectorizationVerificationService) {
        this(
            objectMapper,
            verificationProperties,
            platformSecretService,
            new DeploymentProviderSecretResolutionService(platformSecretService),
            deploymentConfigCompiler,
            deploymentArtifactService,
            railwayPreflightService,
            deploymentProviderConnectivityService,
            deploymentTenantScopedVectorService,
            deploymentVectorizationVerificationService,
            null,
            null,
            null,
            null
        );
    }

    @Autowired
    public DeploymentReleaseVerificationService(ObjectMapper objectMapper,
                                                PlatformVerificationProperties verificationProperties,
                                                PlatformSecretService platformSecretService,
                                                DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                                DeploymentConfigCompiler deploymentConfigCompiler,
                                                DeploymentArtifactService deploymentArtifactService,
                                                RailwayPreflightService railwayPreflightService,
                                                DeploymentProviderConnectivityService deploymentProviderConnectivityService,
                                                DeploymentTenantScopedVectorService deploymentTenantScopedVectorService,
                                                DeploymentVectorizationVerificationService deploymentVectorizationVerificationService,
                                                DeploymentTargetProfileService deploymentTargetProfileService,
                                                DeploymentProviderRegistry deploymentProviderRegistry) {
        this(
            objectMapper,
            verificationProperties,
            platformSecretService,
            deploymentProviderSecretResolutionService,
            deploymentConfigCompiler,
            deploymentArtifactService,
            railwayPreflightService,
            deploymentProviderConnectivityService,
            deploymentTenantScopedVectorService,
            deploymentVectorizationVerificationService,
            null,
            null,
            deploymentTargetProfileService,
            deploymentProviderRegistry
        );
    }

    public DeploymentReleaseVerificationService(ObjectMapper objectMapper,
                                                PlatformVerificationProperties verificationProperties,
                                                PlatformSecretService platformSecretService,
                                                DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                                DeploymentConfigCompiler deploymentConfigCompiler,
                                                DeploymentArtifactService deploymentArtifactService,
                                                RailwayPreflightService railwayPreflightService,
                                                DeploymentProviderConnectivityService deploymentProviderConnectivityService,
                                                DeploymentTenantScopedVectorService deploymentTenantScopedVectorService,
                                                DeploymentVectorizationVerificationService deploymentVectorizationVerificationService) {
        this(
            objectMapper,
            verificationProperties,
            platformSecretService,
            deploymentProviderSecretResolutionService,
            deploymentConfigCompiler,
            deploymentArtifactService,
            railwayPreflightService,
            deploymentProviderConnectivityService,
            deploymentTenantScopedVectorService,
            deploymentVectorizationVerificationService,
            null,
            null,
            null,
            null
        );
    }

    public DeploymentReleaseVerificationService(ObjectMapper objectMapper,
                                                PlatformVerificationProperties verificationProperties,
                                                PlatformSecretService platformSecretService,
                                                DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                                DeploymentConfigCompiler deploymentConfigCompiler,
                                                DeploymentArtifactService deploymentArtifactService,
                                                RailwayPreflightService railwayPreflightService,
                                                DeploymentProviderConnectivityService deploymentProviderConnectivityService,
                                                DeploymentTenantScopedVectorService deploymentTenantScopedVectorService,
                                                DeploymentVectorizationVerificationService deploymentVectorizationVerificationService,
                                                MarketplaceDatasetHandleRepository marketplaceDatasetHandleRepository,
                                                MarketplaceDatasetSyncRunRepository marketplaceDatasetSyncRunRepository) {
        this(
            objectMapper,
            verificationProperties,
            platformSecretService,
            deploymentProviderSecretResolutionService,
            deploymentConfigCompiler,
            deploymentArtifactService,
            railwayPreflightService,
            deploymentProviderConnectivityService,
            deploymentTenantScopedVectorService,
            deploymentVectorizationVerificationService,
            marketplaceDatasetHandleRepository,
            marketplaceDatasetSyncRunRepository,
            null,
            null
        );
    }

    public DeploymentReleaseVerificationService(ObjectMapper objectMapper,
                                                PlatformVerificationProperties verificationProperties,
                                                PlatformSecretService platformSecretService,
                                                DeploymentProviderSecretResolutionService deploymentProviderSecretResolutionService,
                                                DeploymentConfigCompiler deploymentConfigCompiler,
                                                DeploymentArtifactService deploymentArtifactService,
                                                RailwayPreflightService railwayPreflightService,
                                                DeploymentProviderConnectivityService deploymentProviderConnectivityService,
                                                DeploymentTenantScopedVectorService deploymentTenantScopedVectorService,
                                                DeploymentVectorizationVerificationService deploymentVectorizationVerificationService,
                                                MarketplaceDatasetHandleRepository marketplaceDatasetHandleRepository,
                                                MarketplaceDatasetSyncRunRepository marketplaceDatasetSyncRunRepository,
                                                DeploymentTargetProfileService deploymentTargetProfileService,
                                                DeploymentProviderRegistry deploymentProviderRegistry) {
        this.objectMapper = objectMapper;
        this.verificationProperties = verificationProperties;
        this.platformSecretService = platformSecretService;
        this.deploymentProviderSecretResolutionService = deploymentProviderSecretResolutionService;
        this.deploymentConfigCompiler = deploymentConfigCompiler;
        this.deploymentArtifactService = deploymentArtifactService;
        this.railwayPreflightService = railwayPreflightService;
        this.deploymentProviderConnectivityService = deploymentProviderConnectivityService;
        this.deploymentTenantScopedVectorService = deploymentTenantScopedVectorService;
        this.deploymentVectorizationVerificationService = deploymentVectorizationVerificationService;
        this.marketplaceDatasetHandleRepository = marketplaceDatasetHandleRepository;
        this.marketplaceDatasetSyncRunRepository = marketplaceDatasetSyncRunRepository;
        this.deploymentTargetProfileService = deploymentTargetProfileService;
        this.deploymentProviderRegistry = deploymentProviderRegistry;
        this.deploymentBehaviorCatalogService = new DeploymentBehaviorCatalogService(objectMapper);
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(verificationProperties.timeout())
            .build();
    }

    public DeploymentVerificationRunEntity verify(DeploymentEntity deployment,
                                                  DeploymentVersionEntity version,
                                                  DeploymentReleaseEntity release,
                                                  String verificationType) {
        var assistant = managedAssistant == null ? null : managedAssistant.getIfAvailable();
        if (assistant != null && assistant.matches(deployment)) return assistant.verify(deployment, version, release, verificationType);
        Instant now = Instant.now();
        ArrayNode checks = objectMapper.createArrayNode();
        DeploymentArtifactBundleSummary artifacts = deploymentArtifactService.toBundleSummary(version);
        if ("PRE_APPLY".equalsIgnoreCase(verificationType)) {
            verifyPreApply(checks, deployment, version, release, artifacts);
        } else {
            DeploymentEntity targetDeployment = null;
            RuntimeAuthorityBinding targetAuthority = null;
            try {
                if (!deployment.getId().equals(release.getDeploymentId())
                    || !deployment.getId().equals(version.getDeploymentId())
                    || !version.getId().equals(release.getDeploymentVersionId())
                    || !hasText(release.getTargetProfileId())) {
                    throw new IllegalStateException("Release candidate or target membership is inconsistent.");
                }
                if (documentBindingResolver != null) documentBindingResolver.requireUnchanged(deployment, version, release);
                else if (hasText(release.getDocumentBindingFingerprint())) throw new IllegalStateException("Document binding resolver is required.");
                if (runtimeAuthorityService != null) {
                    targetAuthority = runtimeAuthorityService.requireReleaseUnchangedForProvisioning(deployment, version, release).binding();
                }
                targetDeployment = new DeploymentEntity();
                org.springframework.beans.BeanUtils.copyProperties(deployment, targetDeployment);
                DeploymentReleaseEndpointService endpoints = new DeploymentReleaseEndpointService(objectMapper);
                targetDeployment.setRuntimeBaseUrl(endpoints.runtimeBaseUrl(release));
                targetDeployment.setConnectorBaseUrl(endpoints.connectorBaseUrl(release));
                if (deploymentTargetProfileService != null) {
                    var target = deploymentTargetProfileService.requireActiveProfile(release.getTargetProfileId());
                    targetDeployment.setEnvironmentName(target.getEnvironmentName());
                }
            } catch (RuntimeException error) {
                targetDeployment = null;
                addCheck(checks, "release_target_context", "FAILED",
                    "Selected release target evidence is unavailable or inconsistent; reconcile it before verification.", null);
            }
            if (targetDeployment != null) {
                VerificationExpectations expectations = buildExpectations(targetDeployment, version, release, artifacts, targetAuthority);
                boolean connectorVerificationRequired = connectorVerificationRequired(release, expectations);
                addBooleanCheck(
                    checks,
                    "release_candidate_matches_version",
                    version.getId().equals(release.getDeploymentVersionId()),
                    "Selected release references the immutable candidate version."
                );
                addBooleanCheck(
                    checks,
                    "runtime_base_url_present",
                    hasText(targetDeployment.getRuntimeBaseUrl()),
                    "Runtime base URL is populated."
                );
                if (connectorVerificationRequired) {
                    addBooleanCheck(
                        checks,
                        "connector_base_url_present",
                        hasText(targetDeployment.getConnectorBaseUrl()),
                        "Connector base URL is populated."
                    );
                } else {
                    addSkippedCheck(
                        checks,
                        "connector_base_url_present",
                        "Connector base URL is not required for a runtime-only image deployment without actions."
                    );
                }
                addBooleanCheck(
                    checks,
                    "provisioning_details_present",
                    hasText(release.getProvisioningDetailsJson()),
                    "Provisioning details were captured for this release."
                );
                addBooleanCheck(
                    checks,
                    "version_manifest_present",
                    hasText(version.getManifestJson()),
                    "Compiled manifest exists for the release version."
                );
                verifyPlatformAuthenticatedRuntimeTokenIssuance(checks, targetDeployment);
                verifyLiveEndpoints(checks, targetDeployment, release, expectations, connectorVerificationRequired,
                    retainsDocumentStorage(verificationType, release, expectations));
            }
        }

        int passed = 0;
        int warning = 0;
        int failed = 0;
        int skipped = 0;
        for (JsonNode check : checks) {
            String status = check.path("status").asText();
            if ("PASSED".equals(status)) {
                passed += 1;
            } else if ("WARNING".equals(status)) {
                warning += 1;
            } else if ("FAILED".equals(status)) {
                failed += 1;
            } else if ("SKIPPED".equals(status)) {
                skipped += 1;
            }
        }

        DeploymentVerificationRunEntity run = new DeploymentVerificationRunEntity();
        run.setId(generateId("vrf"));
        run.setDeploymentId(deployment.getId());
        run.setReleaseId(release.getId());
        run.setDeploymentVersionId(version.getId());
        run.setVerificationType(verificationType);
        run.setStatus(failed == 0 ? "PASSED" : "FAILED");
        run.setSummaryMessage(buildSummaryMessage(passed, warning, failed, skipped));
        run.setChecksJson(checks.toPrettyString());
        run.setCreatedAt(now);
        run.setCompletedAt(now);
        return run;
    }

    private void verifyPreApply(ArrayNode checks,
                                DeploymentEntity deployment,
                                DeploymentVersionEntity version,
                                DeploymentReleaseEntity release,
                                DeploymentArtifactBundleSummary artifacts) {
        JsonNode providerConfig = readJson(version.getProviderConfigJson());
        JsonNode securityConfig = readJson(version.getSecurityConfigJson());

        addBooleanCheck(
            checks,
            "version_manifest_present",
            hasText(version.getManifestJson()),
            "Compiled manifest exists for the release version."
        );
        addBooleanCheck(
            checks,
            "config_hash_present",
            hasText(version.getConfigHash()),
            "Published version has a config hash."
        );
        addBooleanCheck(
            checks,
            "provisioning_target_selected",
            hasText(release.getProvisioningTarget()),
            "Provisioning target is selected for this release."
        );
        DeploymentProviderType providerType = providerTypeFor(release);
        if (providerType == null) {
            addCheck(
                checks,
                "live_rollout_prerequisites",
                "FAILED",
                "Live deployment prerequisites cannot be verified because the release target is unsupported: "
                    + release.getProvisioningTarget() + ".",
                null
            );
            return;
        }
        if (Boolean.FALSE.equals(verificationProperties.livePreApplyGateEnabled())) {
            addSkippedCheck(
                checks,
                "live_rollout_prerequisites",
                "Live pre-apply rollout gate is disabled by platform verification configuration."
            );
            return;
        }
        if (!livePreApplyGateSupported(providerType)) {
            addSkippedCheck(
                checks,
                "live_rollout_prerequisites",
                "Live deployment prerequisites are skipped because this release target is " + providerType.legacyTarget() + "."
            );
            return;
        }

        if (ManagedDeploymentProfileCatalog.usesMilvus(providerConfig)) {
            try {
                ManagedDeploymentProfileCatalog.validateMilvusAuthentication(providerConfig, false);
                String authenticationType = ManagedDeploymentProfileCatalog.resolveMilvusAuthenticationType(providerConfig);
                if (DeploymentExistingVectorBindingService.required(providerConfig)) {
                    if (existingVectorBindings == null) {
                        throw new IllegalStateException("EXTERNAL_VECTOR_BINDING_SERVICE_REQUIRED");
                    }
                    providerConfig = existingVectorBindings.resolve(deployment, version, providerConfig, release.getTargetProfileId());
                    if (!authenticationType.equals(ManagedDeploymentProfileCatalog.resolveMilvusAuthenticationType(providerConfig))) {
                        throw new IllegalStateException("EXTERNAL_VECTOR_AUTHENTICATION_TYPE_CHANGED");
                    }
                }
                ManagedDeploymentProfileCatalog.validateMilvusAuthentication(providerConfig, true);
                addCheck(checks, "milvus_authentication_ready", "PASSED",
                    "Milvus authentication mode and runtime secret references are valid.", null);
            } catch (RuntimeException ex) {
                ObjectNode details = ex instanceof DeploymentExistingVectorBindingService.BindingFailure failure
                    ? objectMapper.createObjectNode().put("errorCode", failure.code()) : null;
                addCheck(checks, "milvus_authentication_ready", "FAILED",
                    "Milvus authentication or the required target-scoped external binding is unavailable or invalid.", details);
                return;
            }
        }

        addArtifactPresenceCheck(checks, "actions_artifact_url_present", "Actions artifact URL", artifacts.actionsArtifactUrl());
        addArtifactPresenceCheck(checks, "entities_artifact_url_present", "Entities artifact URL", artifacts.entityArtifactUrl());
        addArtifactPresenceCheck(checks, "routing_artifact_url_present", "Routing artifact URL", artifacts.routingArtifactUrl());
        addArtifactPresenceCheck(checks, "prompt_artifact_url_present", "Prompt artifact URL", artifacts.promptArtifactUrl());
        addArtifactPresenceCheck(checks, "marketplace_dataset_artifact_url_present", "Marketplace dataset artifact URL", artifacts.marketplaceDatasetArtifactUrl());
        addArtifactPresenceCheck(checks, "manifest_artifact_url_present", "Manifest artifact URL", artifacts.manifestUrl());

        addArtifactFetchCheck(checks, "actions_artifact_fetch_probe", "Actions artifact", artifacts.actionsArtifactUrl());
        addArtifactFetchCheck(checks, "entities_artifact_fetch_probe", "Entities artifact", artifacts.entityArtifactUrl());
        addArtifactFetchCheck(checks, "routing_artifact_fetch_probe", "Routing artifact", artifacts.routingArtifactUrl());
        addArtifactFetchCheck(checks, "prompt_artifact_fetch_probe", "Prompt artifact", artifacts.promptArtifactUrl());
        addArtifactFetchCheck(checks, "marketplace_dataset_artifact_fetch_probe", "Marketplace dataset artifact", artifacts.marketplaceDatasetArtifactUrl());
        addArtifactFetchCheck(checks, "manifest_artifact_fetch_probe", "Manifest artifact", artifacts.manifestUrl());

        verifyManagedSecrets(checks, deployment, providerConfig, securityConfig);
        verifyPlatformAuthenticatedRuntimeTokenIssuance(checks, deployment);
        verifyAuthzDeployability(checks, providerConfig, securityConfig);
        verifyTenantScopedSharedStorage(checks, deployment, providerConfig);
        verifyVectorizationControlPlane(
            checks,
            deployment,
            readJson(version.getEntityConfigJson()),
            readJson(version.getMarketplaceDatasetConfigJson())
        );
        verifyVectorizationRunnerRegistration(checks, deployment, readJson(version.getEntityConfigJson()), false);
        verifyManagedVectorProvisioning(checks, providerConfig, version.getEntityConfigJson());
        verifyProviderConnectivity(checks, deployment, version, release, providerConfig);
        verifyProvisioningProviderPreflight(checks, release, providerType);
    }

    private void verifyTenantScopedSharedStorage(ArrayNode checks,
                                                 DeploymentEntity deployment,
                                                 JsonNode providerConfig) {
        DeploymentTenantScopedVectorSummary summary = deploymentTenantScopedVectorService.build(deployment, providerConfig);
        if (!summary.sharedStorage()) {
            addSkippedCheck(
                checks,
                "tenant_scoped_shared_storage_boundary",
                "Tenant-scoped shared storage checks are skipped because this deployment is not using shared vector storage."
            );
            return;
        }
        if (!"READY".equalsIgnoreCase(summary.status())) {
            addCheck(
                checks,
                "tenant_scoped_shared_storage_boundary",
                "FAILED",
                blankToFallback(summary.summaryMessage(), "Shared tenant-scoped storage is not ready for rollout."),
                null
            );
            return;
        }
        if (summary.registry() != null && "BLOCKED".equalsIgnoreCase(summary.registry().status())) {
            addCheck(
                checks,
                "tenant_scoped_shared_storage_boundary",
                "FAILED",
                blankToFallback(summary.registry().message(), "Shared tenant-scoped storage failed customer-boundary or registry validation."),
                null
            );
            return;
        }
        addCheck(
            checks,
            "tenant_scoped_shared_storage_boundary",
            "PASSED",
            "Tenant-scoped shared storage is bound to a valid scoped provider root and is ready for rollout.",
            null
        );
    }

    private boolean retainsDocumentStorage(String verificationType, DeploymentReleaseEntity release,
                                           VerificationExpectations expectations) {
        if (!"POST_APPLY".equals(verificationType) || !hasExternalDocumentDataset(expectations.marketplaceDatasetConfig())
            || release.getCreatedAt() == null || release.getProviderType() == null
            || !hasText(release.getDocumentBindingFingerprint())
            || hasText(release.getPromotionCandidateJson()) || hasText(release.getPromotionCandidateFingerprint())) {
            return false;
        }
        // Reviewed recovery can replace the index while retaining the exact same storage credentials.
        if (recoveryReview != null && (recoveryReview.fleetDocuments(release.getDeploymentId(), release.getTargetProfileId()) != null
            || recoveryReview.documentRetryForDispatch(release) != null)) return false;
        return releaseRepository.findFirstByDeploymentIdAndTargetProfileIdAndCreatedAtBeforeOrderByCreatedAtDesc(
                release.getDeploymentId(), release.getTargetProfileId(), release.getCreatedAt())
            .filter(BrainRebuildService::verified)
            .filter(previous -> previous.getProviderType() == release.getProviderType())
            .filter(previous -> documentBindingResolver.retainsBinding(previous, release))
            .isPresent();
    }

    private void verifyLiveEndpoints(ArrayNode checks,
                                     DeploymentEntity deployment,
                                     DeploymentReleaseEntity release,
                                     VerificationExpectations expectations,
                                     boolean connectorVerificationRequired,
                                     boolean retainedDocuments) {
        if ("RAILWAY_STUB".equalsIgnoreCase(release.getProvisioningTarget())) {
            addSkippedCheck(checks, "runtime_health_http_probe",
                "Live runtime probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "connector_health_http_probe",
                "Live connector probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_admin_overview_http_probe",
                "Runtime admin overview probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_auth_overview_http_probe",
                "Runtime auth overview probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_actions_overview_http_probe",
                "Runtime actions overview probe skipped because the deployment is still using stub provisioning.");
            if (SkillBindings.bound(expectations.behaviorConfig())) {
                addCheck(checks, "runtime_skill_release_ready", "FAILED",
                    "Reviewed skills require verification against the actual applied runtime.", null);
            }
            addSkippedCheck(checks, "runtime_indexing_overview_http_probe",
                "Runtime indexing overview probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "document_source_connector_ready",
                "Document source connector readiness skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "document_active_sources_ready",
                "Document source activation verification skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "document_retrieval_evidence_ready",
                "Document retrieval evidence verification skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "connector_admin_overview_http_probe",
                "Connector admin overview probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "connector_actions_overview_http_probe",
                "Connector actions overview probe skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_config_matches_expected",
                "Runtime config validation skipped because the deployment is still using stub provisioning.");
            if (SpecialistAssistanceCompiler.enabled(expectations.behaviorConfig())) {
                addSkippedCheck(checks, SpecialistAssistanceVerificationPack.RELEASE_CHECK,
                    "Specialist assistance qualification requires a live runtime, not stub provisioning.");
            }
            if (com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.enabled(expectations.behaviorConfig())) {
                addSkippedCheck(checks, "runtime_managed_tasks_match_expected", "Managed Tasks qualification requires a live runtime, not stub provisioning.");
            }
            addSkippedCheck(checks, "runtime_prompt_config_matches_expected",
                "Runtime prompt config validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_knowledge_sources_match_expected",
                "Runtime knowledge source validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_shell_config_matches_expected",
                "Runtime shell config validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_auth_configuration_matches_expected",
                "Runtime auth validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_actions_match_expected",
                "Runtime action validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_action_metadata_matches_expected",
                "Runtime action metadata validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "runtime_entity_types_match_expected",
                "Runtime entity validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "connector_config_matches_expected",
                "Connector config validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "connector_actions_match_expected",
                "Connector action validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "connector_authz_configuration_matches_expected",
                "Connector authz validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "vectorization_control_plane_ready",
                "Vectorization control-plane validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "vectorization_runner_registration_ready",
                "Vectorization runner registration validation skipped because the deployment is still using stub provisioning.");
            addSkippedCheck(checks, "vectorization_runner_service_provisioned",
                "Vectorization runner provisioning validation skipped because the deployment is still using stub provisioning.");
            return;
        }

        addHttpProbe(
            checks,
            "runtime_health_http_probe",
            deployment.getRuntimeBaseUrl(),
            verificationProperties.runtimeHealthPath(),
            "Runtime"
        );

        Map<String, String> runtimeAdminHeaders = runtimeAdminHeaders(deployment, release);
        if (connectorVerificationRequired) {
            JsonProbeResult connectorHealth = awaitSuccessfulJsonProbe(
                deployment.getRuntimeBaseUrl(),
                verificationProperties.runtimeConnectorHealthPath(),
                runtimeAdminHeaders
            );
            addProbeCheck(checks, "connector_health_http_probe", "Connector health via runtime proxy", connectorHealth);
        } else {
            addSkippedCheck(
                checks,
                "connector_health_http_probe",
                "Connector health probe is not required for a runtime-only image deployment without actions."
            );
        }

        SettledOverviewProbes settledOverviews = connectorVerificationRequired
            ? awaitExpectedOverviewConsistency(deployment, runtimeAdminHeaders, expectations)
            : new SettledOverviewProbes(
                awaitExpectedRuntimeOverviewConsistency(deployment, runtimeAdminHeaders, expectations),
                null
            );
        JsonProbeResult runtimeOverview = settledOverviews.runtimeOverview();
        addProbeCheck(checks, "runtime_admin_overview_http_probe", "Runtime admin overview", runtimeOverview);
        validateRuntimeOverview(checks, runtimeOverview, expectations);
        if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.enabled(expectations.behaviorConfig())) {
            boolean workflowMatches = runtimeOverview.success() && runtimeOverview.body() != null
                && com.ai.fabric.platform.backend.assistant.SelfHostedManagedAssistantBootstrap.workflowMatches(
                    expectations.behaviorConfig().path("workflowAssistance"), runtimeOverview.body().path("workflowAssistance"));
            if (WorkflowAssistanceCompiler.applicationTask(expectations.behaviorConfig())) {
                workflowMatches = workflowMatches && backgroundTaskMatches(runtimeOverview.body().path("workflowAssistance"))
                    && WorkflowAssistanceCompiler.backgroundWrites(expectations.behaviorConfig())
                        == runtimeOverview.body().at("/workflowAssistance/protectedWrites").asBoolean(false);
            }
            if (WorkflowAssistanceCompiler.businessChat(expectations.behaviorConfig())) {
                workflowMatches = workflowMatches && "BUSINESS_CHAT".equals(runtimeOverview.body().at("/workflowAssistance/entryPoint").asText())
                    && runtimeOverview.body().at("/workflowAssistance/teamBound").asBoolean(false);
            }
            if (ExternalWorkerBinding.enabled(expectations.behaviorConfig())) {
                workflowMatches = workflowMatches && workerMatches(expectations.behaviorConfig(), runtimeOverview.body());
            }
            addCheck(checks, "runtime_workflow_assistance_matches_expected", workflowMatches ? "PASSED" : "FAILED",
                workflowMatches ? "Runtime workflow assistance is ready with the published profile bundle."
                    : "Runtime workflow assistance does not match the ready published profile bundle.", null);
        } else if (!ExternalWorkerBinding.profiles(expectations.behaviorConfig()).isEmpty()) {
            var actual = runtimeOverview.body() == null ? null : runtimeOverview.body().path("workflowAssistance");
            boolean retired = runtimeOverview.success() && actual != null && actual.path("enabled").isBoolean()
                && !actual.path("enabled").booleanValue() && !actual.path("workerBound").asBoolean()
                && !actual.has("externalSpecialists");
            addCheck(checks, "runtime_workflow_assistance_matches_expected", retired ? "PASSED" : "FAILED",
                retired ? "External worker disabled." : "Runtime has not verified removal of the worker binding.", null);
        }
        validateSpecialistAssistance(checks, runtimeOverview, expectations);
        validateManagedTasks(checks, runtimeOverview, expectations);
        String taskIdentity = runtimeOverview.body() == null ? "" : runtimeOverview.body().path("taskClientFingerprint").asText("");
        if (!taskIdentity.isEmpty() || !taskClients.bindings().isEmpty()) {
            boolean matches = runtimeOverview.success() && taskClients.matches(deployment, release.getTargetProfileId(),
                expectations.behaviorConfig(), taskIdentity);
            addCheck(checks, "runtime_task_client_identity", matches ? "PASSED" : "FAILED",
                matches ? "The dedicated task caller matches its authorized scope."
                    : "The task caller is missing, unavailable or differs from its authorization.", null);
        }
        if (DeploymentConversationalAutonomyConfig.enabled(expectations.providerConfig())) {
            boolean matches = runtimeOverview.success() && runtimeOverview.body() != null
                && DeploymentConversationalAutonomyConfig.statusMatches(expectations.providerConfig(), runtimeOverview.body().path("conversationalAutonomy"));
            addCheck(checks, "runtime_conversational_autonomy_matches_expected", matches ? "PASSED" : "FAILED",
                matches ? "Runtime autonomous conversation limits match the published policy."
                    : "Runtime autonomous conversation limits do not match the published policy.",
                objectMapper.createObjectNode().set("actual", runtimeOverview.body() == null
                    ? objectMapper.createObjectNode() : runtimeOverview.body().path("conversationalAutonomy")));
        }

        JsonProbeResult runtimeAuthOverview = awaitSuccessfulJsonProbe(
            deployment.getRuntimeBaseUrl(),
            verificationProperties.runtimeAuthOverviewPath(),
            runtimeAdminHeaders
        );
        addProbeCheck(checks, "runtime_auth_overview_http_probe", "Runtime auth overview", runtimeAuthOverview);
        validateRuntimeAuthOverview(checks, runtimeAuthOverview, expectations);

        JsonProbeResult runtimeActionsOverview = awaitSuccessfulJsonProbe(
            deployment.getRuntimeBaseUrl(),
            verificationProperties.runtimeActionsOverviewPath(),
            runtimeAdminHeaders
        );
        addProbeCheck(checks, "runtime_actions_overview_http_probe", "Runtime actions overview", runtimeActionsOverview);
        validateRuntimeActions(checks, runtimeActionsOverview, expectations);

        if (retainedDocuments) {
            // Indexing overview counts vectors and even connector status may read every approved object.
            String reason = "In-place upgrade retained the storage binding. Run explicit verification for knowledge evidence.";
            addSkippedCheck(checks, "runtime_indexing_overview_http_probe", reason);
            JsonNode types = runtimeOverview.body() == null ? null : runtimeOverview.body().path("supportedEntityTypes");
            boolean matches = runtimeOverview.success() && types != null && types.isArray()
                && textSet(types).equals(expectations.expectedEntityTypes());
            addCheck(checks, "runtime_entity_types_match_expected", matches ? "PASSED" : "FAILED",
                matches ? "Runtime configuration reports the expected entity types."
                    : "Runtime configuration did not confirm the expected entity types.", null);
            addSkippedCheck(checks, "document_source_connector_ready", reason);
            addSkippedCheck(checks, "document_active_sources_ready", reason);
            addSkippedCheck(checks, "document_retrieval_evidence_ready", reason);
        } else {
            JsonProbeResult runtimeIndexingOverview = awaitSuccessfulJsonProbe(
                deployment.getRuntimeBaseUrl(),
                verificationProperties.runtimeIndexingOverviewPath(),
                runtimeAdminHeaders,
                verificationProperties.runtimeIndexingOverviewTimeout()
            );
            addProbeCheck(checks, "runtime_indexing_overview_http_probe", "Runtime indexing overview", runtimeIndexingOverview);
            validateRuntimeIndexing(checks, runtimeIndexingOverview, expectations);
            verifyDocumentSourceConnector(checks, deployment, release, expectations);
        }

        if (connectorVerificationRequired) {
            JsonProbeResult connectorOverview = settledOverviews.connectorOverview();
            addProbeCheck(checks, "connector_admin_overview_http_probe", "Connector admin overview via runtime proxy", connectorOverview);
            validateConnectorOverview(checks, connectorOverview, expectations);
            validateConnectorAuthz(checks, connectorOverview, expectations);
        } else {
            addRuntimeOnlyConnectorChecks(checks);
        }
        validateMarketplaceDatasetSync(checks, deployment, release, expectations);

        if (connectorVerificationRequired) {
            JsonProbeResult connectorActionsOverview = awaitSuccessfulJsonProbe(
                deployment.getRuntimeBaseUrl(),
                verificationProperties.connectorActionsOverviewPath(),
                runtimeAdminHeaders
            );
            addProbeCheck(checks, "connector_actions_overview_http_probe", "Connector actions overview via runtime proxy", connectorActionsOverview);
            validateConnectorActions(checks, connectorActionsOverview, expectations);
        } else {
            addSkippedCheck(
                checks,
                "connector_actions_overview_http_probe",
                "Connector actions probe is not required for a runtime-only image deployment without actions."
            );
            addSkippedCheck(
                checks,
                "connector_actions_match_expected",
                "Connector action validation is not required for a runtime-only image deployment without actions."
            );
        }
        verifyVectorizationControlPlane(
            checks,
            deployment,
            expectations.entityConfig(),
            expectations.marketplaceDatasetConfig()
        );
        verifyVectorizationRunnerRegistration(checks, deployment, expectations.entityConfig(), true);
        verifyVectorizationRunnerServiceProvisioning(checks, deployment, release, expectations.entityConfig());
    }

    private JsonProbeResult awaitExpectedRuntimeOverviewConsistency(DeploymentEntity deployment,
                                                                    Map<String, String> runtimeAdminHeaders,
                                                                    VerificationExpectations expectations) {
        JsonProbeResult runtimeOverview = probeJson(
            deployment.getRuntimeBaseUrl(),
            verificationProperties.runtimeAdminOverviewPath(),
            runtimeAdminHeaders
        );
        if (runtimeOverviewMatchesExpected(runtimeOverview, expectations)) {
            return runtimeOverview;
        }

        Instant deadline = Instant.now().plus(verificationProperties.postApplyConsistencyTimeout());
        while (Instant.now().isBefore(deadline)) {
            if (!sleepQuietly(verificationProperties.postApplyConsistencyPollInterval())) {
                break;
            }
            runtimeOverview = probeJson(
                deployment.getRuntimeBaseUrl(),
                verificationProperties.runtimeAdminOverviewPath(),
                runtimeAdminHeaders
            );
            if (runtimeOverviewMatchesExpected(runtimeOverview, expectations)) {
                break;
            }
        }
        return runtimeOverview;
    }

    private void addRuntimeOnlyConnectorChecks(ArrayNode checks) {
        addSkippedCheck(
            checks,
            "connector_admin_overview_http_probe",
            "Connector admin probe is not required for a runtime-only image deployment without actions."
        );
        addSkippedCheck(
            checks,
            "connector_config_matches_expected",
            "Connector config validation is not required for a runtime-only image deployment without actions."
        );
        addSkippedCheck(
            checks,
            "connector_authz_configuration_matches_expected",
            "Connector authorization validation is not required for a runtime-only image deployment without actions."
        );
    }

    private boolean connectorVerificationRequired(DeploymentReleaseEntity release,
                                                  VerificationExpectations expectations) {
        JsonNode provisioningDetails = readJson(release == null ? null : release.getProvisioningDetailsJson());
        if (!"IMAGE_SOURCE".equalsIgnoreCase(provisioningDetails.path("sourceStrategy").asText(""))) {
            return true;
        }

        boolean connectorProvisioned = ConnectorPlacement.from(expectations.providerConfig()) == ConnectorPlacement.EMBEDDED
            || hasText(provisioningDetails.path("connectorApplicationUuid").asText(""))
            || hasText(provisioningDetails.path("connectorProviderResourceHandleId").asText(""))
            || hasText(provisioningDetails.path("coolify").path("services").path("connector").path("serviceId").asText(""));
        boolean actionsConfigured = !expectations.expectedActionNames().isEmpty()
            || !expectations.expectedRoutingActions().isEmpty();
        return connectorProvisioned || actionsConfigured;
    }

    private SettledOverviewProbes awaitExpectedOverviewConsistency(DeploymentEntity deployment,
                                                                   Map<String, String> runtimeAdminHeaders,
                                                                   VerificationExpectations expectations) {
        JsonProbeResult runtimeOverview = probeJson(
            deployment.getRuntimeBaseUrl(),
            verificationProperties.runtimeAdminOverviewPath(),
            runtimeAdminHeaders
        );
        JsonProbeResult connectorOverview = probeJson(
            deployment.getRuntimeBaseUrl(),
            verificationProperties.connectorAdminOverviewPath(),
            runtimeAdminHeaders
        );
        if (adminOverviewsMatchExpected(runtimeOverview, connectorOverview, expectations)) {
            return new SettledOverviewProbes(runtimeOverview, connectorOverview);
        }

        Instant deadline = Instant.now().plus(verificationProperties.postApplyConsistencyTimeout());
        while (Instant.now().isBefore(deadline)) {
            if (!sleepQuietly(verificationProperties.postApplyConsistencyPollInterval())) {
                break;
            }
            runtimeOverview = probeJson(
                deployment.getRuntimeBaseUrl(),
                verificationProperties.runtimeAdminOverviewPath(),
                runtimeAdminHeaders
            );
            connectorOverview = probeJson(
                deployment.getRuntimeBaseUrl(),
                verificationProperties.connectorAdminOverviewPath(),
                runtimeAdminHeaders
            );
            if (adminOverviewsMatchExpected(runtimeOverview, connectorOverview, expectations)) {
                break;
            }
        }
        return new SettledOverviewProbes(runtimeOverview, connectorOverview);
    }

    private JsonProbeResult awaitSuccessfulJsonProbe(String baseUrl,
                                                     String path,
                                                     Map<String, String> headers) {
        return awaitSuccessfulJsonProbe(baseUrl, path, headers, verificationProperties.timeout());
    }

    private JsonProbeResult awaitSuccessfulJsonProbe(String baseUrl,
                                                     String path,
                                                     Map<String, String> headers,
                                                     Duration timeout) {
        JsonProbeResult probe = probeJson(baseUrl, path, headers, timeout);
        if (probe.success()) {
            return probe;
        }

        Instant deadline = Instant.now().plus(verificationProperties.postApplyConsistencyTimeout());
        while (Instant.now().isBefore(deadline)) {
            if (!sleepQuietly(verificationProperties.postApplyConsistencyPollInterval())) {
                break;
            }
            probe = probeJson(baseUrl, path, headers, timeout);
            if (probe.success()) {
                break;
            }
        }
        return probe;
    }

    private boolean adminOverviewsMatchExpected(JsonProbeResult runtimeOverview,
                                                JsonProbeResult connectorOverview,
                                                VerificationExpectations expectations) {
        return runtimeOverviewMatchesExpected(runtimeOverview, expectations)
            && connectorOverviewMatchesExpected(connectorOverview, expectations);
    }

    private void verifyVectorizationControlPlane(ArrayNode checks,
                                                 DeploymentEntity deployment,
                                                 JsonNode entityConfig,
                                                 JsonNode marketplaceDatasetConfig) {
        DeploymentVectorizationVerificationSummary summary = deploymentVectorizationVerificationService.build(deployment, entityConfig);
        if (!summary.planPresent() && !summary.sourceConnectionPresent() && !summary.runnerPresent()) {
            addSkippedCheck(
                checks,
                "vectorization_control_plane_ready",
                "Vectorization checks are skipped because no vectorization plan, source connection, or runner registration exists for this deployment."
            );
            return;
        }

        ObjectNode details = objectMapper.createObjectNode();
        details.put("planPresent", summary.planPresent());
        details.put("sourceConnectionPresent", summary.sourceConnectionPresent());
        details.put("activeRevisionPresent", summary.activeRevisionPresent());
        details.put("configured", summary.configured());
        details.put("runnerRequired", summary.runnerRequired());
        details.set("availableEntityTypes", toArrayNode(new LinkedHashSet<>(summary.availableEntityTypes())));
        details.set("entityScope", toArrayNode(new LinkedHashSet<>(summary.entityScope())));
        if (summary.plan() != null) {
            details.put("planStatus", summary.plan().status());
            details.put("runnerMode", blankToFallback(summary.plan().runnerMode(), "UNKNOWN"));
            details.put("syncState", blankToFallback(summary.plan().syncState(), "UNKNOWN"));
        }
        if (summary.sourceConnection() != null) {
            details.put("sourceAdapter", blankToFallback(summary.sourceConnection().adapterType(), "UNKNOWN"));
            details.put("sourceAuthMode", blankToFallback(summary.sourceConnection().authMode(), "UNKNOWN"));
            details.put("sourceStatus", blankToFallback(summary.sourceConnection().status(), "UNKNOWN"));
        }

        if (documentIngestionOwnsVectorization(marketplaceDatasetConfig, summary)) {
            details.put("documentIngestionOwned", true);
            addCheck(
                checks,
                "vectorization_control_plane_ready",
                "PASSED",
                "Deployment-local document ingestion owns source discovery, versioning, chunking, and vector writes; a classic Data Sync source connection is not required.",
                details
            );
            return;
        }

        boolean passed = summary.configured()
            && summary.plan() != null
            && hasText(summary.plan().runnerMode())
            && hasText(summary.plan().syncState())
            && summary.sourceConnection() != null
            && hasText(summary.sourceConnection().adapterType())
            && hasText(summary.sourceConnection().authMode())
            && hasText(summary.sourceConnection().status());

        addCheck(
            checks,
            "vectorization_control_plane_ready",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Vectorization plan, linked source connection, and active revision are configured for this deployment."
                : "Vectorization control plane is partially configured or missing required linked state.",
            details
        );
    }

    private void verifyVectorizationRunnerRegistration(ArrayNode checks,
                                                       DeploymentEntity deployment,
                                                       JsonNode entityConfig,
                                                       boolean requireActiveRegistration) {
        DeploymentVectorizationVerificationSummary summary = deploymentVectorizationVerificationService.build(deployment, entityConfig);
        if (!summary.planPresent() && !summary.sourceConnectionPresent() && !summary.runnerPresent()) {
            addSkippedCheck(
                checks,
                "vectorization_runner_registration_ready",
                "Vectorization runner registration checks are skipped because vectorization is not configured for this deployment."
            );
            return;
        }
        if (!summary.runnerRequired()) {
            addSkippedCheck(
                checks,
                "vectorization_runner_registration_ready",
                "Vectorization runner registration is optional for the selected runner mode."
            );
            return;
        }

        ObjectNode details = objectMapper.createObjectNode();
        details.put("runnerPresent", summary.runnerPresent());
        details.put("requireActiveRegistration", requireActiveRegistration);
        details.put("runnerMode", summary.plan() == null ? "UNKNOWN" : blankToFallback(summary.plan().runnerMode(), "UNKNOWN"));
        if (summary.runner() != null) {
            details.put("registrationStatus", blankToFallback(summary.runner().registrationStatus(), "UNKNOWN"));
            details.put("compatibilityStatus", blankToFallback(summary.runner().compatibilityStatus(), "UNKNOWN"));
            if (summary.runner().tokenExpiresAt() != null) {
                details.put("tokenExpiresAt", summary.runner().tokenExpiresAt().toString());
            }
            if (summary.runner().lastSessionExpiresAt() != null) {
                details.put("lastSessionExpiresAt", summary.runner().lastSessionExpiresAt().toString());
            }
        }

        Instant now = Instant.now();
        if (!requireActiveRegistration && summary.platformManagedRunnerExpected()) {
            addCheck(
                checks,
                "vectorization_runner_registration_ready",
                "PASSED",
                VectorizationRunnerReadinessSupport.isExecutionReady(summary.runner(), now)
                    ? "Platform-managed vectorization runner registration is already active before apply."
                    : "Platform-managed vectorization runner registration will be established after provisioning. Pre-apply only requires vectorization control-plane readiness.",
                details
            );
            return;
        }

        boolean passed = VectorizationRunnerReadinessSupport.isExecutionReady(summary.runner(), now);

        addCheck(
            checks,
            "vectorization_runner_registration_ready",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Vectorization runner registration is active and execution-ready."
                : "Vectorization execution requires an active runner registration with a valid token or live runner session.",
            details
        );
    }

    private void verifyVectorizationRunnerServiceProvisioning(ArrayNode checks,
                                                              DeploymentEntity deployment,
                                                              DeploymentReleaseEntity release,
                                                              JsonNode entityConfig) {
        DeploymentVectorizationVerificationSummary summary = deploymentVectorizationVerificationService.build(deployment, entityConfig);
        if (!summary.platformManagedRunnerExpected()) {
            addSkippedCheck(
                checks,
                "vectorization_runner_service_provisioned",
                "A platform-managed vectorization runner service is not expected for the selected runner mode."
            );
            return;
        }

        JsonNode provisioningDetails = readJson(release.getProvisioningDetailsJson());
        JsonNode runnerService = managedVectorizationRunnerService(provisioningDetails);
        ObjectNode details = objectMapper.createObjectNode();
        details.put("serviceId", runnerService.path("serviceId").asText(""));
        details.put("serviceName", runnerService.path("serviceName").asText(""));
        details.put("deploymentId", runnerService.path("deploymentId").asText(""));
        details.put("deploymentStatus", runnerService.path("deploymentStatus").asText(""));

        boolean passed = runnerService.isObject()
            && (hasText(runnerService.path("serviceId").asText("")) || hasText(runnerService.path("serviceName").asText("")))
            && hasText(runnerService.path("deploymentStatus").asText(""));

        addCheck(
            checks,
            "vectorization_runner_service_provisioned",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Release provisioning details include the platform-managed vectorization runner service."
                : "Release provisioning details do not include the expected platform-managed vectorization runner service.",
            details
        );
    }

    private JsonNode managedVectorizationRunnerService(JsonNode provisioningDetails) {
        JsonNode railwayRunner = provisioningDetails
            .path("railway")
            .path("services")
            .path("vectorizationRunner");
        if (runnerServiceProvisioned(railwayRunner)) {
            return railwayRunner;
        }
        JsonNode coolifyRunner = provisioningDetails
            .path("coolify")
            .path("services")
            .path("vectorizationRunner");
        if (runnerServiceProvisioned(coolifyRunner)) {
            return coolifyRunner;
        }
        return railwayRunner.isObject() ? railwayRunner : coolifyRunner;
    }

    private boolean runnerServiceProvisioned(JsonNode runnerService) {
        return runnerService.isObject()
            && (hasText(runnerService.path("serviceId").asText("")) || hasText(runnerService.path("serviceName").asText("")))
            && hasText(runnerService.path("deploymentStatus").asText(""));
    }

    private Map<String, String> runtimeAdminHeaders(DeploymentEntity deployment, DeploymentReleaseEntity release) {
        if (runtimeAuthorityService != null) {
            return runtimeAuthorityService.issueReleaseVerificationHeaders(deployment, release, false);
        }
        // Direct-constructor unit fixtures predate target authority injection; Spring production always injects it.
        return RuntimePrivateAccessSupport.issueSystemHeaders(
            platformSecretService,
            objectMapper,
            deployment,
            "platform-release-verification",
            "release-verification-" + blankToFallback(deployment == null ? null : deployment.getId(), "unknown"),
            "platform-release-verification",
            RuntimePrivateAccessSupport.adminReadScopes(),
            Duration.ofMinutes(15)
        );
    }

    private Map<String, String> runtimeDocumentReadHeaders(DeploymentEntity deployment, DeploymentReleaseEntity release) {
        if (runtimeAuthorityService != null) {
            return runtimeAuthorityService.issueReleaseVerificationHeaders(deployment, release, true);
        }
        return RuntimePrivateAccessSupport.issueSystemHeaders(
            platformSecretService,
            objectMapper,
            deployment,
            "platform-release-verification",
            "document-release-verification-" + blankToFallback(deployment == null ? null : deployment.getId(), "unknown"),
            "platform-release-verification",
            RuntimePrivateAccessSupport.documentReadScopes(),
            Duration.ofMinutes(15)
        );
    }

    private void verifyDocumentSourceConnector(ArrayNode checks,
                                               DeploymentEntity deployment,
                                               DeploymentReleaseEntity release,
                                               VerificationExpectations expectations) {
        if (!hasExternalDocumentDataset(expectations.marketplaceDatasetConfig())) {
            addSkippedCheck(
                checks,
                "document_source_connector_ready",
                "Document source connector readiness is not required because the immutable version does not claim external document storage."
            );
            addSkippedCheck(
                checks,
                "document_active_sources_ready",
                "Active document source verification is not required because the immutable version does not claim external document storage."
            );
            addSkippedCheck(
                checks,
                "document_retrieval_evidence_ready",
                "Document retrieval evidence is not required because the immutable version does not claim external document storage."
            );
            return;
        }

        JsonProbeResult probe = awaitSuccessfulJsonProbe(
            deployment.getRuntimeBaseUrl(),
            "/api/documents/source-connector/status",
            runtimeDocumentReadHeaders(deployment, release)
        );
        Set<String> expectedConnectorTypes = expectedDocumentSourceConnectorValues(
            expectations.marketplaceDatasetConfig(),
            "connectorType", deployment, release
        );
        Set<String> expectedBindingRefs = expectedDocumentSourceConnectorValues(
            expectations.marketplaceDatasetConfig(),
            "bindingRef", deployment, release
        );
        JsonNode body = probe.body();
        String actualConnectorType = body == null ? "" : body.path("connectorType").asText("");
        String actualBindingRef = body == null ? "" : body.path("bindingRef").asText("");
        boolean passed = probe.success()
            && body != null
            && body.path("ready").asBoolean(false)
            && expectedConnectorTypes.size() == 1
            && expectedConnectorTypes.contains(actualConnectorType)
            && expectedBindingRefs.size() == 1
            && expectedBindingRefs.contains(actualBindingRef)
            && hasText(body.path("scopeDigest").asText(""))
            && !hasText(body.path("errorCode").asText(""));

        ObjectNode details = objectMapper.createObjectNode();
        if (probe.httpStatus() != null) {
            details.put("httpStatus", probe.httpStatus());
        }
        details.put("ready", body != null && body.path("ready").asBoolean(false));
        details.put("actualConnectorType", actualConnectorType);
        details.put("actualBindingRef", actualBindingRef);
        details.set("expectedConnectorTypes", toArrayNode(expectedConnectorTypes));
        details.set("expectedBindingRefs", toArrayNode(expectedBindingRefs));
        if (probe.errorMessage() != null) {
            details.put("error", probe.errorMessage());
        }
        if (body != null && hasText(body.path("errorCode").asText(""))) {
            details.put("connectorErrorCode", body.path("errorCode").asText());
        }
        addCheck(
            checks,
            "document_source_connector_ready",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Deployment-local document source connector is ready and matches the immutable source binding."
                : "Deployment-local document source connector is unavailable or does not match the immutable source binding.",
            details
        );
        if (!passed) {
            addDependentCheckSkipped(
                checks,
                "document_active_sources_ready",
                "Active document source verification was skipped because the document connector readiness check failed."
            );
            addDependentCheckSkipped(
                checks,
                "document_retrieval_evidence_ready",
                "Document retrieval evidence verification was skipped because the document connector readiness check failed."
            );
            return;
        }
        verifyActiveDocumentEvidence(checks, deployment, release, expectations);
    }

    private void verifyActiveDocumentEvidence(ArrayNode checks,
                                              DeploymentEntity deployment,
                                              DeploymentReleaseEntity release,
                                              VerificationExpectations expectations) {
        Map<String, String> headers = runtimeDocumentReadHeaders(deployment, release);
        Set<String> expectedDatasetIds = externalDocumentDatasetIds(expectations.marketplaceDatasetConfig());
        JsonProbeResult sourcesProbe = awaitSuccessfulJsonProbe(
            deployment.getRuntimeBaseUrl(),
            "/api/documents/sources",
            headers
        );
        Map<String, JsonNode> activeSourceByDataset = new LinkedHashMap<>();
        if (sourcesProbe.success() && sourcesProbe.body() != null && sourcesProbe.body().isArray()) {
            for (JsonNode source : sourcesProbe.body()) {
                String datasetId = source.path("datasetId").asText("").trim();
                if (expectedDatasetIds.contains(datasetId)
                    && "ACTIVE".equalsIgnoreCase(source.path("status").asText(""))
                    && source.path("activeVersion").canConvertToLong()
                    && source.path("activeVersion").asLong() > 0
                    && hasText(source.path("sourceId").asText(""))) {
                    activeSourceByDataset.putIfAbsent(datasetId, source);
                }
            }
        }

        ObjectNode sourceDetails = objectMapper.createObjectNode();
        sourceDetails.set("expectedDatasetIds", toArrayNode(expectedDatasetIds));
        sourceDetails.set("activeDatasetIds", toArrayNode(activeSourceByDataset.keySet()));
        sourceDetails.put("activeSourceCount", activeSourceByDataset.size());
        if (sourcesProbe.httpStatus() != null) sourceDetails.put("httpStatus", sourcesProbe.httpStatus());
        if (sourcesProbe.errorMessage() != null) sourceDetails.put("error", sourcesProbe.errorMessage());
        boolean activeSourcesReady = !expectedDatasetIds.isEmpty()
            && activeSourceByDataset.keySet().containsAll(expectedDatasetIds);
        addCheck(
            checks,
            "document_active_sources_ready",
            activeSourcesReady ? "PASSED" : "FAILED",
            activeSourcesReady
                ? "Every external document dataset has an active deployment-local source version."
                : "One or more external document datasets do not have an active deployment-local source version.",
            sourceDetails
        );
        if (!activeSourcesReady) {
            addDependentCheckSkipped(
                checks,
                "document_retrieval_evidence_ready",
                "Document retrieval evidence verification was skipped because an active source is missing."
            );
            return;
        }

        ObjectNode retrievalDetails = objectMapper.createObjectNode();
        ArrayNode datasetResults = objectMapper.createArrayNode();
        boolean retrievalReady = true;
        for (String datasetId : expectedDatasetIds) {
            JsonNode source = activeSourceByDataset.get(datasetId);
            String sourceId = source.path("sourceId").asText();
            long activeVersion = source.path("activeVersion").asLong();
            JsonProbeResult previewProbe = awaitSuccessfulJsonProbe(
                deployment.getRuntimeBaseUrl(),
                "/api/documents/sources/" + encodePathSegment(sourceId) + "/preview",
                headers
            );
            String query = firstContentPreview(previewProbe.body());
            JsonProbeResult retrievalProbe = hasText(query)
                ? probeJsonPost(
                    deployment.getRuntimeBaseUrl(),
                    "/api/documents/retrieval-proof",
                    headers,
                    objectMapper.createObjectNode().put("query", query).put("limit", 20),
                    verificationProperties.runtimeIndexingOverviewTimeout()
                )
                : JsonProbeResult.failure("The active source preview did not contain a usable evidence canary.");
            boolean datasetReady = retrievalProbe.success()
                && retrievalProofContains(
                    retrievalProbe.body(), datasetId, sourceId, activeVersion,
                    deployment.getTenantId(), deployment.getCustomerId(), deployment.getId(), release.getTargetProfileId()
                );
            retrievalReady &= datasetReady;
            ObjectNode datasetResult = objectMapper.createObjectNode();
            datasetResult.put("datasetId", datasetId);
            datasetResult.put("previewReady", hasText(query));
            datasetResult.put("retrievalReady", datasetReady);
            datasetResult.put("evidenceCount", retrievalProbe.body() == null
                ? 0 : retrievalProbe.body().path("evidenceCount").asInt(0));
            if (retrievalProbe.httpStatus() != null) datasetResult.put("httpStatus", retrievalProbe.httpStatus());
            if (retrievalProbe.errorMessage() != null) datasetResult.put("error", retrievalProbe.errorMessage());
            datasetResults.add(datasetResult);
        }
        retrievalDetails.set("datasets", datasetResults);
        addCheck(
            checks,
            "document_retrieval_evidence_ready",
            retrievalReady ? "PASSED" : "FAILED",
            retrievalReady
                ? "Every external document dataset returned evidence for its active source and target ownership boundary."
                : "One or more external document datasets did not return evidence for its active source and target ownership boundary.",
            retrievalDetails
        );
    }

    private Set<String> externalDocumentDatasetIds(JsonNode marketplaceDatasetConfig) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        if (marketplaceDatasetConfig == null || !marketplaceDatasetConfig.path("datasets").isArray()) return Set.of();
        for (JsonNode dataset : marketplaceDatasetConfig.path("datasets")) {
            if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText(""))) {
                String datasetId = dataset.path("datasetId").asText("").trim();
                if (hasText(datasetId)) values.add(datasetId);
            }
        }
        return Set.copyOf(values);
    }

    private String firstContentPreview(JsonNode preview) {
        if (preview == null || !preview.path("chunks").isArray()) return null;
        for (JsonNode chunk : preview.path("chunks")) {
            String content = chunk.path("contentPreview").asText("").trim();
            if (hasText(content)) return content.substring(0, Math.min(content.length(), 1000));
        }
        return null;
    }

    private boolean retrievalProofContains(JsonNode proof,
                                           String datasetId,
                                           String sourceId,
                                           long sourceVersion,
                                           String tenantId,
                                           String customerId,
                                           String deploymentId,
                                           String targetProfileId) {
        if (!hasText(tenantId) || !hasText(customerId) || sourceVersion < 1
            || proof == null || proof.path("evidenceCount").asInt(0) < 1 || !proof.path("evidence").isArray()) return false;
        for (JsonNode evidence : proof.path("evidence")) {
            JsonNode metadata = evidence.path("metadata");
            if (sourceId.equals(evidence.path("sourceId").asText(""))
                && evidence.path("sourceVersion").isIntegralNumber()
                && evidence.path("sourceVersion").canConvertToLong()
                && sourceVersion == evidence.path("sourceVersion").asLong(-1)
                && datasetId.equals(metadata.path("datasetId").asText(""))
                && tenantId.equals(metadata.path("tenantId").asText(""))
                && customerId.equals(metadata.path("customerId").asText(""))
                && deploymentId.equals(metadata.path("deploymentId").asText(""))
                && targetProfileId.equals(metadata.path("targetProfileId").asText(""))
                // Runtime checks origin provenance against its owned catalog; it need not be the current release.
                && metadata.path("releaseId").isTextual()
                && hasText(metadata.path("releaseId").asText())
                && metadata.path("releaseId").asText().length() <= 128) {
                return true;
            }
        }
        return false;
    }

    private String encodePathSegment(String value) {
        return URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    private Set<String> expectedDocumentSourceConnectorValues(JsonNode marketplaceDatasetConfig, String field,
                                                              DeploymentEntity deployment, DeploymentReleaseEntity release) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        if (marketplaceDatasetConfig == null || !marketplaceDatasetConfig.path("datasets").isArray()) {
            return Set.of();
        }
        for (JsonNode dataset : marketplaceDatasetConfig.path("datasets")) {
            if (!"EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText(""))) {
                continue;
            }
            String value = dataset.path("sourceConnector").path(field).asText("").trim();
            if ("bindingRef".equals(field) && documentBindingResolver != null) {
                value = documentBindingResolver.resolve(deployment.getId(), release.getTargetProfileId(), value).getId();
            }
            if (hasText(value)) {
                values.add(value);
            }
        }
        return Set.copyOf(values);
    }

    private VerificationExpectations buildExpectations(DeploymentEntity deployment,
                                                       DeploymentVersionEntity version,
                                                       DeploymentReleaseEntity release,
                                                       DeploymentArtifactBundleSummary artifacts,
                                                       RuntimeAuthorityBinding targetAuthority) {
        JsonNode actionsConfig = readJson(version.getActionsConfigJson());
        JsonNode entityConfig = readJson(version.getEntityConfigJson());
        JsonNode providerConfig = effectiveProviderConfig(version, release);
        JsonNode securityConfig = readJson(version.getSecurityConfigJson());
        JsonNode knowledgeSourceConfig = readJson(version.getKnowledgeSourceConfigJson());
        JsonNode shellConfig = readJson(version.getShellConfigJson());
        JsonNode marketplaceDatasetConfig = readJson(version.getMarketplaceDatasetConfigJson());
        JsonNode behaviorConfig = readJson(version.getBehaviorConfigJson());
        JsonNode compositionProvenance = readJson(version.getCompositionProvenanceJson());
        JsonNode provisioningDetails = readJson(release.getProvisioningDetailsJson());
        RuntimeSource runtimeSource = expectedRuntimeSource(release, provisioningDetails);
        JsonNode routingConfig = compileRoutingExpectations(deployment, version);

        Set<String> expectedActionNames = new LinkedHashSet<>();
        ArrayNode actions = objectMapper.createArrayNode();
        JsonNode configuredActions = actionsConfig.path("actions");
        if (configuredActions.isArray()) {
            for (JsonNode action : configuredActions) {
                if (!action.path("enabled").asBoolean(true)) continue;
                actions.add(action);
                String name = action.path("name").asText("").trim();
                if (hasText(name)) {
                    expectedActionNames.add(name);
                }
            }
        }
        Set<String> expectedServerOwnedRuntimeActionNames = serverOwnedRuntimeActionNames(behaviorConfig);
        expectedActionNames.addAll(expectedServerOwnedRuntimeActionNames);
        Set<String> expectedWorkflowNativeActionNames = workflowNativeActionNames(behaviorConfig);
        expectedActionNames.addAll(expectedWorkflowNativeActionNames);
        boolean conversationalAutonomy = DeploymentConversationalAutonomyConfig.enabled(readJson(version.getProviderConfigJson()));
        if (conversationalAutonomy) expectedActionNames.add(DeploymentConversationalAutonomyConfig.KNOWLEDGE_ACTION);

        Set<String> expectedConfirmationInterceptorNames = new LinkedHashSet<>();
        JsonNode confirmationInterceptors = actionsConfig.path("confirmationInterceptors");
        if (confirmationInterceptors.isArray()) {
            for (JsonNode rule : confirmationInterceptors) {
                String name = rule.path("name").asText("").trim();
                if (hasText(name)) {
                    expectedConfirmationInterceptorNames.add(name);
                }
            }
        }

        Set<String> expectedEntityTypes = new LinkedHashSet<>();
        JsonNode entities = entityConfig.path("ai-entities");
        if (entities.isObject()) {
            entities.fieldNames().forEachRemaining(name -> {
                if (hasText(name)) {
                    expectedEntityTypes.add(name.trim());
                }
            });
        }
        JsonNode manifest = readJson(version.getManifestJson());
        String expectedAiFabricFrameworkVersion =
            blankToFallback(version.getAiFabricFrameworkVersion(), "");
        String expectedEntityConfigContractVersion =
            blankToFallback(version.getEntityConfigContractVersion(), "");
        String expectedEntityConfigHash = blankToFallback(
            manifest.path("entityConfigHash").asText(""),
            ""
        );

        Set<String> expectedRoutingActions = new LinkedHashSet<>();
        JsonNode routingActions = routingConfig.path("actions");
        if (routingActions.isObject()) {
            routingActions.fieldNames().forEachRemaining(name -> {
                if (hasText(name)) {
                    expectedRoutingActions.add(name.trim());
                }
            });
        }

        Set<String> expectedKnowledgeSourceIds = textSet(knowledgeSourceConfig.path("sources"), "id");
        Set<String> expectedKnowledgeSourceTypes = knowledgeSourceTypes(knowledgeSourceConfig.path("sources"));
        Set<String> expectedKnowledgeSourceAdapterTypes = textSet(knowledgeSourceConfig.path("sources"), "adapterType");
        Map<String, String> expectedKnowledgeSourceEntityTypesById = activeKnowledgeSourceEntityTypesById(
            knowledgeSourceConfig.path("sources")
        );
        Set<String> expectedMarketplaceDatasetIds = textSet(marketplaceDatasetConfig.path("datasets"), "datasetId");
        Set<String> expectedMarketplaceDatasetHandleRefs = textSet(marketplaceDatasetConfig.path("datasets"), "handleRef");
        Set<String> expectedMarketplaceDatasetHashes = textSet(marketplaceDatasetConfig.path("datasets"), "datasetHash");
        Set<String> expectedShellModuleIds = textSet(shellConfig.path("modules"), "id");
        Set<String> expectedShellCardIds = textSet(shellConfig.path("cards"), "id");
        int expectedShellStarterPromptsCount = shellConfig.path("starterPrompts").isArray()
            ? shellConfig.path("starterPrompts").size()
            : 0;
        boolean expectedShellGreetingConfigured = hasText(shellConfig.path("greeting").path("message").asText(""))
            || hasText(shellConfig.path("greeting").path("title").asText(""));
        Set<String> expectedActionNamesWithPresentationHints = new LinkedHashSet<>(
            expectedActionNamesWithPresentationHints(actions)
        );
        expectedActionNamesWithPresentationHints.addAll(expectedServerOwnedRuntimeActionNames);
        expectedActionNamesWithPresentationHints.remove(SpecialistAssistanceCompiler.ACTION);
        Set<String> expectedActionNamesWithBuiltInModuleMappings = expectedActionNamesWithTextField(actions, "builtInModuleId");
        Set<String> expectedActionNamesWithBuiltInCardMappings = expectedActionNamesWithTextField(actions, "builtInCardId");
        Set<String> expectedActionNamesWithProvenance = new LinkedHashSet<>(expectedActionNames);
        expectedActionNamesWithProvenance.remove(SpecialistAssistanceCompiler.ACTION);
        expectedActionNamesWithProvenance.removeAll(expectedWorkflowNativeActionNames);
        if (conversationalAutonomy) expectedActionNamesWithProvenance.remove(DeploymentConversationalAutonomyConfig.KNOWLEDGE_ACTION);
        Set<String> expectedActionNamesWithPostActionWebhookPolicies = expectedActionNamesWithArrayField(actions, "postPolicies");
        Set<String> expectedWebhookTargetIds = textSet(actionsConfig.path("webhookTargets"), "id");
        int expectedPostActionWebhookPoliciesCount = expectedPostActionWebhookPoliciesCount(actions);
        LinkedHashSet<String> expectedRuntimeMigrationIds = new LinkedHashSet<>(
            deploymentBehaviorCatalogService.releaseRequirements(behaviorConfig).migrationIds()
        );
        if (hasExternalDocumentDataset(marketplaceDatasetConfig)) {
            expectedRuntimeMigrationIds.add(
                DeploymentSourceCapabilityManifestService.DOCUMENT_KNOWLEDGE_MIGRATION_ID
            );
        }
        expectedRuntimeMigrationIds.addAll(runtimeSource.additionalMigrationIds());

        boolean expectedAuthzEnabled = routingConfig.path("authz").path("enabled").asBoolean(false);
        boolean expectedRuntimeProxyEnabled = ManagedDeploymentProfileCatalog.connectorRuntimeProxyEnabled(providerConfig);
        boolean expectedTrustedBackendConfigured = platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY");
        boolean expectedPrivateAssertionValidationConfigured = platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY");
        boolean expectedPublicTokenValidationConfigured =
            platformSecretService.isSecretPresent("AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY")
                && ManagedDeploymentProfileCatalog.publicRuntimeRequested(securityConfig);
        String expectedIngressMode = "VERIFIED_CONTEXT_REQUIRED";
        String expectedPublicTokenIssuer = expectedPublicTokenValidationConfigured
            ? blankToFallback(ManagedDeploymentProfileCatalog.publicRuntimeTokenIssuer(securityConfig), "runtime-public-bootstrap")
            : "";
        Set<String> expectedPrivateAcceptedIssuers = expectedTrustedBackendConfigured
            ? csvSet(ManagedDeploymentProfileCatalog.effectivePrivateRuntimeAcceptedIssuers(securityConfig))
            : Set.of();
        Set<String> expectedPrivateAcceptedAudiences = expectedTrustedBackendConfigured
            ? csvSet(ManagedDeploymentProfileCatalog.effectivePrivateRuntimeAcceptedAudiences(
                securityConfig,
                artifacts.deploymentId()
            ))
            : Set.of();
        Set<String> expectedPublicAcceptedIssuers = csvSet(ManagedDeploymentProfileCatalog.publicRuntimeAcceptedIssuers(securityConfig));
        Set<String> expectedPublicAcceptedAudiences = csvSet(ManagedDeploymentProfileCatalog.publicRuntimeAcceptedAudiences(securityConfig));
        String expectedPublicDefaultAudience = ManagedDeploymentProfileCatalog.publicRuntimeDefaultAudience(securityConfig);
        boolean expectedPublicBootstrapEnabled = expectedPublicTokenValidationConfigured
            && ManagedDeploymentProfileCatalog.publicRuntimeBootstrapEnabled(securityConfig);
        if (targetAuthority != null) {
            expectedTrustedBackendConfigured = targetAuthority.secrets().containsKey(RuntimeAuthorityPurpose.TRUSTED_BACKEND_API_KEY);
            expectedPrivateAssertionValidationConfigured = targetAuthority.secrets().containsKey(RuntimeAuthorityPurpose.PRIVATE_ASSERTION_SIGNING_KEY);
            expectedPublicTokenValidationConfigured = targetAuthority.secrets().containsKey(RuntimeAuthorityPurpose.PUBLIC_TOKEN_SIGNING_KEY);
            expectedPrivateAcceptedIssuers = Set.of(targetAuthority.privateIssuer());
            expectedPrivateAcceptedAudiences = Set.of(targetAuthority.privateAudience());
            expectedPublicTokenIssuer = targetAuthority.publicIssuer();
            expectedPublicAcceptedIssuers = Set.of(targetAuthority.publicIssuer());
            expectedPublicAcceptedAudiences = Set.of(targetAuthority.publicAudience());
            expectedPublicDefaultAudience = targetAuthority.publicAudience();
            expectedPublicBootstrapEnabled = expectedPublicTokenValidationConfigured && targetAuthority.anonymousBootstrapEnabled();
        }

        return new VerificationExpectations(
            artifacts,
            actionsConfig,
            entityConfig,
            routingConfig,
            providerConfig,
            knowledgeSourceConfig,
            shellConfig,
            marketplaceDatasetConfig,
            securityConfig,
            behaviorConfig,
            expectedActionNames,
            expectedConfirmationInterceptorNames,
            expectedEntityTypes,
            version.getId(),
            behaviorConfig.path("type").asText(""),
            behaviorConfig.path("schemaVersion").asText(""),
            Integer.toString(behaviorConfig.path("contractVersion").asInt(-1)),
            compositionProvenance.path("compositionHash").asText(""),
            expectsSpecialistChains(behaviorConfig),
            expectedRuntimeMigrationIds,
            runtimeSource.capabilityManifestHash(),
            runtimeSource.commit(),
            expectedAiFabricFrameworkVersion,
            expectedEntityConfigContractVersion,
            expectedEntityConfigHash,
            expectedRoutingActions,
            blankToFallback(knowledgeSourceConfig.path("contractVersion").asText(""), "KNOWLEDGE_SOURCE_CONFIG_V1"),
            expectedKnowledgeSourceIds,
            expectedKnowledgeSourceTypes,
            expectedKnowledgeSourceAdapterTypes,
            expectedKnowledgeSourceEntityTypesById,
            blankToFallback(marketplaceDatasetConfig.path("contractVersion").asText(""), "MARKETPLACE_DATASET_CONFIG_V1"),
            expectedMarketplaceDatasetIds,
            expectedMarketplaceDatasetHandleRefs,
            expectedMarketplaceDatasetHashes,
            blankToFallback(shellConfig.path("contractVersion").asText(""), "SHELL_CONFIG_V1"),
            expectedShellModuleIds,
            expectedShellCardIds,
            expectedShellStarterPromptsCount,
            expectedShellGreetingConfigured,
            expectedActionNamesWithPresentationHints,
            expectedActionNamesWithBuiltInModuleMappings,
            expectedActionNamesWithBuiltInCardMappings,
            expectedActionNamesWithProvenance,
            expectedActionNamesWithPostActionWebhookPolicies,
            expectedWebhookTargetIds,
            expectedPostActionWebhookPoliciesCount,
            ManagedDeploymentProfileCatalog.resolveLlmProvider(providerConfig),
            ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerConfig),
            ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerConfig),
            ManagedDeploymentProfileCatalog.orchestrationModel(providerConfig),
            ManagedDeploymentProfileCatalog.orchestrationEndpointProfile(providerConfig),
            ManagedDeploymentProfileCatalog.orchestrationManagedServiceRef(providerConfig),
            ManagedDeploymentProfileCatalog.generationLlmProvider(providerConfig),
            ManagedDeploymentProfileCatalog.generationModel(providerConfig),
            ManagedDeploymentProfileCatalog.generationEndpointProfile(providerConfig),
            ManagedDeploymentProfileCatalog.generationManagedServiceRef(providerConfig),
            ManagedDeploymentProfileCatalog.embeddingEndpointProfile(providerConfig),
            ManagedDeploymentProfileCatalog.embeddingManagedServiceRef(providerConfig),
            ManagedDeploymentProfileCatalog.embeddingServiceMode(providerConfig),
            expectedAuthzEnabled,
            expectedRuntimeProxyEnabled,
            expectedIngressMode,
            expectedTrustedBackendConfigured,
            expectedPrivateAssertionValidationConfigured,
            expectedPublicTokenValidationConfigured,
            true,
            true,
            expectedPrivateAcceptedIssuers,
            expectedPrivateAcceptedAudiences,
            expectedPublicTokenIssuer,
            expectedPublicAcceptedIssuers,
            expectedPublicAcceptedAudiences,
            expectedPublicDefaultAudience,
            expectedPublicBootstrapEnabled
        );
    }

    JsonNode compileRoutingExpectations(DeploymentEntity deployment, DeploymentVersionEntity version) {
        return deploymentConfigCompiler.compileRoutingConfig(
            readJson(version.getActionsConfigJson()),
            readJson(version.getRoutingConfigJson()),
            readJson(version.getSecurityConfigJson()),
            readJson(version.getMarketplaceDatasetConfigJson()),
            deployment.getId(),
            deployment.getTenantId()
        );
    }

    private JsonNode effectiveProviderConfig(DeploymentVersionEntity version,
                                             DeploymentReleaseEntity release) {
        JsonNode fallback = readJson(version.getProviderConfigJson());
        if (release == null || !hasText(release.getProvisioningDetailsJson())) {
            return fallback;
        }
        try {
            JsonNode details = objectMapper.readTree(release.getProvisioningDetailsJson());
            JsonNode effective = details.path("effectiveProviderConfig");
            boolean placement = details.has("fleetPlacement") || details.has("fleetContinuation");
            if (!effective.isObject() && !placement) return fallback;
            // Managed vector resolution must not select or mask a physical role.
            ObjectNode resolved = (ObjectNode) (effective.isObject() ? effective : fallback).deepCopy();
            if (placement) resolved.put("connectorPlacement",
                FleetPlacement.effective(release,fallback,objectMapper).name());
            else if (fallback.has("connectorPlacement")) resolved.set("connectorPlacement", fallback.path("connectorPlacement"));
            else resolved.remove("connectorPlacement");
            return resolved;
        } catch (org.springframework.web.server.ResponseStatusException invalidPlacement) {
            throw invalidPlacement;
        } catch (Exception ex) {
            return fallback;
        }
    }

    private void validateSpecialistAssistance(ArrayNode checks,
                                               JsonProbeResult probe,
                                               VerificationExpectations expectations) {
        if (!SpecialistAssistanceCompiler.enabled(expectations.behaviorConfig())) return;
        JsonNode overview = probe.success() && probe.body() != null ? probe.body() : objectMapper.createObjectNode();
        var qualification = new SpecialistAssistanceVerificationPack(objectMapper).qualify(expectations.behaviorConfig(), overview);
        addCheck(checks, SpecialistAssistanceVerificationPack.RELEASE_CHECK,
            qualification.passed() ? "PASSED" : "FAILED",
            qualification.passed()
                ? "Runtime specialist assistance matches the immutable compiled bundle and registered invocation catalogue."
                : "Runtime specialist assistance does not match the published bundle, capability contract or ready invocation catalogue.",
            qualification.details());
    }

    private void validateManagedTasks(ArrayNode checks, JsonProbeResult probe, VerificationExpectations expectations) {
        JsonNode expected = expectations.behaviorConfig().path("managedTasks");
        JsonNode actual = probe.success() && probe.body() != null ? probe.body().path("managedTasks") : objectMapper.createObjectNode();
        if (!com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.enabled(expectations.behaviorConfig())) {
            if (actual.isMissingNode() || actual.isEmpty()) return;
            boolean disabled = !actual.path("enabled").asBoolean(true);
            addCheck(checks, "runtime_managed_tasks_match_expected", disabled ? "PASSED" : "FAILED",
                disabled ? "Managed Tasks are disabled in the applied runtime." : "Runtime still exposes Tasks that are disabled in this version.", null);
            return;
        }
        boolean matches = actual.path("enabled").asBoolean(false) && actual.path("ready").asBoolean(false)
            && ExternalWorkerBinding.enabled(expectations.behaviorConfig()) == actual.path("requiresTaskPool").booleanValue()
            && com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.CONTRACT.equals(actual.path("contractVersion").asText())
            && expected.path("contentHash").equals(actual.path("contentHash"))
            && expected.path("compiled").path("tasks").equals(actual.path("tasks"));
        addCheck(checks, "runtime_managed_tasks_match_expected", matches ? "PASSED" : "FAILED",
            matches ? "Runtime Tasks match the applied catalogue and registered specialists."
                : "Runtime Tasks do not match the applied catalogue, bundle hash or registered specialists.",
            objectMapper.valueToTree(Map.of("expectedHash", expected.path("contentHash").asText(), "actualHash", actual.path("contentHash").asText(),
                "expectedTaskCount", expected.path("compiled").path("tasks").size(), "actualTaskCount", actual.path("tasks").size())));
    }

    private void validateRuntimeOverview(ArrayNode checks,
                                         JsonProbeResult probe,
                                         VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "runtime_config_matches_expected", "Runtime config validation skipped because the admin overview probe failed.");
            return;
        }

        String entityConfigLocation = probe.body().path("entityConfigLocation").asText("");
        String promptConfigLocation = probe.body().path("promptConfigLocation").asText("");
        Set<String> actionSourcePaths = textSet(probe.body().path("actionCatalogSources"), "path");
        int actionsCount = probe.body().path("actionsCount").asInt(-1);
        int confirmationInterceptorsCount = probe.body().path("confirmationInterceptorsCount").asInt(-1);
        long postActionWebhookPoliciesCount = probe.body().path("postActionWebhookPoliciesCount").asLong(-1L);
        int webhookTargetsCount = probe.body().path("webhookTargetsCount").asInt(-1);
        Set<String> confirmationInterceptorRuleNames = textSet(probe.body().path("confirmationInterceptorRuleNames"));
        Set<String> confirmationInterceptorSources = textSet(probe.body().path("confirmationInterceptorSources"));
        Set<String> actionNamesWithPostActionWebhookPolicies = textSet(probe.body().path("actionNamesWithPostActionWebhookPolicies"));
        Set<String> webhookTargetIds = textSet(probe.body().path("webhookTargetIds"));
        Set<String> supportedEntityTypes = textSet(probe.body().path("supportedEntityTypes"));
        JsonNode aiFabricEntities = probe.body().path("aifabricEntities");

        ObjectNode details = objectMapper.createObjectNode();
        details.put(
            "expectedAiFabricFrameworkVersion",
            expectations.expectedAiFabricFrameworkVersion()
        );
        details.put(
            "actualAiFabricFrameworkVersion",
            probe.body().path("aiFabricFrameworkVersion").asText("")
        );
        details.put(
            "expectedEntityConfigContractVersion",
            expectations.expectedEntityConfigContractVersion()
        );
        details.put(
            "actualEntityConfigContractVersion",
            probe.body().path("entityConfigContractVersion").asText("")
        );
        details.put(
            "expectedEntityConfigHash",
            expectations.expectedEntityConfigHash()
        );
        details.put(
            "actualEntityConfigHash",
            probe.body().path("entityConfigHash").asText("")
        );
        details.put(
            "expectedDeploymentVersionId",
            expectations.expectedDeploymentVersionId()
        );
        details.put(
            "actualDeploymentVersionId",
            probe.body().path("deploymentVersionId").asText("")
        );
        JsonNode runtimeBehavior = probe.body().path("deploymentBehavior");
        details.put("expectedDeploymentBehaviorType", expectations.expectedDeploymentBehaviorType());
        details.put("actualDeploymentBehaviorType", runtimeBehavior.path("type").asText(""));
        details.put("expectedDeploymentBehaviorSchemaVersion", expectations.expectedDeploymentBehaviorSchemaVersion());
        details.put("actualDeploymentBehaviorSchemaVersion", runtimeBehavior.path("schemaVersion").asText(""));
        details.put("expectedDeploymentBehaviorContractVersion", expectations.expectedDeploymentBehaviorContractVersion());
        details.put("actualDeploymentBehaviorContractVersion", runtimeBehavior.path("contractVersion").asText(""));
        details.put("expectedDeploymentCompositionHash", expectations.expectedDeploymentCompositionHash());
        details.put("actualDeploymentCompositionHash", runtimeBehavior.path("compositionHash").asText(""));
        details.put("expectedSpecialistChainsEnabled", expectations.expectedSpecialistChainsEnabled());
        details.put("actualSpecialistChainsEnabled", runtimeBehavior.path("specialistChainsEnabled").asBoolean(false));
        details.put("actualSpecialistChainsReady", probe.body().path("specialistChains").path("ready").asBoolean(false));
        details.set("expectedRuntimeMigrationIds", toArrayNode(expectations.expectedRuntimeMigrationIds()));
        details.set(
            "actualRuntimeMigrationIds",
            toArrayNode(textSet(probe.body().path("runtimeMigrations").path("appliedMigrationIds")))
        );
        details.put("expectedRuntimeCapabilityManifestHash", expectations.expectedRuntimeCapabilityManifestHash());
        details.put("actualRuntimeCapabilityManifestHash", probe.body().path("runtimeCapabilityManifestHash").asText(""));
        details.put("expectedProductSourceCommit", expectations.expectedProductSourceCommit());
        details.put("actualProductSourceCommit", probe.body().path("productSourceCommit").asText(""));
        details.put(
            "aiFabricEntityDiagnosticsAvailable",
            aiFabricEntities.path("available").asBoolean(false)
        );
        details.put(
            "indexingQueueReady",
            aiFabricEntities.path("queue").path("ready").asBoolean(false)
        );
        details.put("expectedEntityConfigLocation", expectations.artifacts().entityArtifactUrl());
        details.put("actualEntityConfigLocation", entityConfigLocation);
        details.put("expectedPromptConfigLocation", expectations.artifacts().promptArtifactUrl());
        details.put("actualPromptConfigLocation", promptConfigLocation);
        details.put("expectedActionsArtifactUrl", expectations.artifacts().actionsArtifactUrl());
        details.put("actionsCount", actionsCount);
        details.put("expectedActionsCount", expectations.expectedActionNames().size());
        details.set("actionSourcePaths", toArrayNode(actionSourcePaths));
        details.put("confirmationInterceptorsCount", confirmationInterceptorsCount);
        details.put("expectedConfirmationInterceptorsCount", expectations.expectedConfirmationInterceptorNames().size());
        details.put("postActionWebhookPoliciesCount", postActionWebhookPoliciesCount);
        details.put("expectedPostActionWebhookPoliciesCount", expectations.expectedPostActionWebhookPoliciesCount());
        details.put("webhookTargetsCount", webhookTargetsCount);
        details.put("expectedWebhookTargetsCount", expectations.expectedWebhookTargetIds().size());
        details.set("confirmationInterceptorRuleNames", toArrayNode(confirmationInterceptorRuleNames));
        details.set("expectedConfirmationInterceptorRuleNames", toArrayNode(expectations.expectedConfirmationInterceptorNames()));
        details.set("confirmationInterceptorSources", toArrayNode(confirmationInterceptorSources));
        details.set("actionNamesWithPostActionWebhookPolicies", toArrayNode(actionNamesWithPostActionWebhookPolicies));
        details.set("expectedActionNamesWithPostActionWebhookPolicies", toArrayNode(expectations.expectedActionNamesWithPostActionWebhookPolicies()));
        details.set("webhookTargetIds", toArrayNode(webhookTargetIds));
        details.set("expectedWebhookTargetIds", toArrayNode(expectations.expectedWebhookTargetIds()));
        details.set("supportedEntityTypes", toArrayNode(supportedEntityTypes));
        details.set("expectedEntityTypes", toArrayNode(expectations.expectedEntityTypes()));

        boolean passed = runtimeOverviewMatchesExpected(probe, expectations);

        addCheck(
            checks,
            "runtime_config_matches_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Runtime loaded the expected action catalog source, confirmation interceptor rules, and entity configuration."
                : "Runtime admin overview does not match the published platform action or entity configuration.",
            details
        );

        boolean promptConfigPassed = runtimePromptConfigMatchesExpected(probe, expectations);
        addCheck(
            checks,
            "runtime_prompt_config_matches_expected",
            promptConfigPassed ? "PASSED" : "FAILED",
            promptConfigPassed
                ? "Runtime loaded the expected deployment prompt config artifact."
                : "Runtime prompt config does not match the published platform prompt artifact.",
            details.deepCopy()
        );

        ObjectNode knowledgeSourceDetails = details.deepCopy();
        knowledgeSourceDetails.put("expectedKnowledgeSourceConfigLocation", expectations.artifacts().knowledgeSourceArtifactUrl());
        knowledgeSourceDetails.put("actualKnowledgeSourceConfigLocation", probe.body().path("knowledgeSourceConfigLocation").asText(""));
        knowledgeSourceDetails.put("expectedKnowledgeSourceContractVersion", expectations.expectedKnowledgeSourceContractVersion());
        knowledgeSourceDetails.put("actualKnowledgeSourceContractVersion", probe.body().path("marketplaceSupport").path("knowledgeSourceContractVersion").asText(""));
        knowledgeSourceDetails.put("knowledgeSourcesCount", probe.body().path("knowledgeSourcesCount").asInt(-1));
        knowledgeSourceDetails.put("expectedKnowledgeSourcesCount", expectations.expectedKnowledgeSourceIds().size());
        knowledgeSourceDetails.set("knowledgeSourceIds", toArrayNode(textSet(probe.body().path("knowledgeSourceIds"))));
        knowledgeSourceDetails.set("expectedKnowledgeSourceIds", toArrayNode(expectations.expectedKnowledgeSourceIds()));
        knowledgeSourceDetails.set("knowledgeSourceTypes", toArrayNode(textSet(probe.body().path("knowledgeSourceTypes"))));
        knowledgeSourceDetails.set("expectedKnowledgeSourceTypes", toArrayNode(expectations.expectedKnowledgeSourceTypes()));
        knowledgeSourceDetails.set("knowledgeSourceAdapterTypes", toArrayNode(textSet(probe.body().path("knowledgeSourceAdapterTypes"))));
        knowledgeSourceDetails.set("expectedKnowledgeSourceAdapterTypes", toArrayNode(expectations.expectedKnowledgeSourceAdapterTypes()));
        knowledgeSourceDetails.set(
            "knowledgeSourceEntityTypesById",
            probe.body().path("knowledgeSourceEntityTypesById").deepCopy()
        );
        knowledgeSourceDetails.set(
            "expectedKnowledgeSourceEntityTypesById",
            objectMapper.valueToTree(expectations.expectedKnowledgeSourceEntityTypesById())
        );
        boolean knowledgeSourcesPassed = runtimeKnowledgeSourcesMatchExpected(probe, expectations);
        addCheck(
            checks,
            "runtime_knowledge_sources_match_expected",
            knowledgeSourcesPassed ? "PASSED" : "FAILED",
            knowledgeSourcesPassed
                ? "Runtime loaded the expected deployment knowledge source configuration."
                : "Runtime knowledge source state does not match the published deployment knowledge source configuration.",
            knowledgeSourceDetails
        );

        boolean knowledgeSourceRoutingReady = runtimeKnowledgeSourceRoutingReady(probe, expectations);
        ObjectNode knowledgeSourceRoutingDetails = knowledgeSourceDetails.deepCopy();
        knowledgeSourceRoutingDetails.set(
            "searchSourceDiagnostics",
            probe.body().path("searchSourceDiagnostics").deepCopy()
        );
        addCheck(
            checks,
            "runtime_knowledge_source_routing_ready",
            knowledgeSourceRoutingReady ? "PASSED" : "FAILED",
            knowledgeSourceRoutingReady
                ? "Every enabled knowledge source is typed and ready for exact routing."
                : "One or more enabled knowledge sources is untyped, missing, disabled, or degraded in runtime routing diagnostics.",
            knowledgeSourceRoutingDetails
        );

        ObjectNode shellDetails = details.deepCopy();
        shellDetails.put("expectedShellConfigLocation", expectations.artifacts().shellArtifactUrl());
        shellDetails.put("actualShellConfigLocation", probe.body().path("shellConfigLocation").asText(""));
        shellDetails.put("expectedShellContractVersion", expectations.expectedShellContractVersion());
        shellDetails.put("actualShellContractVersion", probe.body().path("marketplaceSupport").path("shellConfigContractVersion").asText(""));
        shellDetails.put("shellModulesCount", probe.body().path("shellModulesCount").asInt(-1));
        shellDetails.put("expectedShellModulesCount", expectations.expectedShellModuleIds().size());
        shellDetails.set("shellModuleIds", toArrayNode(textSet(probe.body().path("shellModuleIds"))));
        shellDetails.set("expectedShellModuleIds", toArrayNode(expectations.expectedShellModuleIds()));
        shellDetails.put("shellCardsCount", probe.body().path("shellCardsCount").asInt(-1));
        shellDetails.put("expectedShellCardsCount", expectations.expectedShellCardIds().size());
        shellDetails.set("shellCardIds", toArrayNode(textSet(probe.body().path("shellCardIds"))));
        shellDetails.set("expectedShellCardIds", toArrayNode(expectations.expectedShellCardIds()));
        shellDetails.put("shellStarterPromptsCount", probe.body().path("shellStarterPromptsCount").asInt(-1));
        shellDetails.put("expectedShellStarterPromptsCount", expectations.expectedShellStarterPromptsCount());
        shellDetails.put("shellGreetingConfigured", probe.body().path("shellGreetingConfigured").asBoolean(false));
        shellDetails.put("expectedShellGreetingConfigured", expectations.expectedShellGreetingConfigured());
        boolean shellPassed = runtimeShellConfigMatchesExpected(probe, expectations);
        addCheck(
            checks,
            "runtime_shell_config_matches_expected",
            shellPassed ? "PASSED" : "FAILED",
            shellPassed
                ? "Runtime loaded the expected deployment shell configuration."
                : "Runtime shell configuration does not match the published deployment shell configuration.",
            shellDetails
        );
    }

    private void validateRuntimeAuthOverview(ArrayNode checks,
                                            JsonProbeResult probe,
                                            VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "runtime_auth_configuration_matches_expected", "Runtime auth validation skipped because the auth overview probe failed.");
            return;
        }
        validateRuntimeAuth(checks, probe.body().path("auth"), expectations);
    }

    private void validateRuntimeAuth(ArrayNode checks,
                                     JsonNode auth,
                                     VerificationExpectations expectations) {
        ObjectNode details = objectMapper.createObjectNode();
        String actualIngressMode = auth.path("ingressMode").asText("");
        boolean actualRejectConflictingRequestIdentity = auth.path("rejectConflictingRequestIdentity").asBoolean(false);
        boolean actualRejectRequestIdentityWhenVerifiedContextPresent = auth.path("rejectRequestIdentityWhenVerifiedContextPresent").asBoolean(false);
        boolean actualTrustedBackendConfigured = auth.path("trustedBackendConfigured").asBoolean(false);
        boolean actualPrivateAssertionValidationConfigured = auth.path("privateAssertionValidationConfigured").asBoolean(false);
        Set<String> actualPrivateAssertionAcceptedIssuers = textSet(auth.path("privateAssertionAcceptedIssuers"));
        Set<String> actualPrivateAssertionAcceptedAudiences = textSet(auth.path("privateAssertionAcceptedAudiences"));
        boolean actualPublicTokenValidationConfigured = auth.path("publicTokenValidationConfigured").asBoolean(false);
        String actualPublicTokenIssuer = auth.path("publicTokenIssuer").asText("");
        Set<String> actualPublicAcceptedIssuers = textSet(auth.path("publicAcceptedIssuers"));
        Set<String> actualPublicAcceptedAudiences = textSet(auth.path("publicAcceptedAudiences"));
        String actualPublicDefaultAudience = auth.path("publicDefaultAudience").asText("");
        boolean actualPublicBootstrapEnabled = auth.path("publicBootstrap").path("enabled").asBoolean(false);

        details.put("expectedIngressMode", expectations.expectedIngressMode());
        details.put("actualIngressMode", actualIngressMode);
        details.put("expectedRejectConflictingRequestIdentity", expectations.expectedRejectConflictingRequestIdentity());
        details.put("actualRejectConflictingRequestIdentity", actualRejectConflictingRequestIdentity);
        details.put("expectedRejectRequestIdentityWhenVerifiedContextPresent", expectations.expectedRejectRequestIdentityWhenVerifiedContextPresent());
        details.put("actualRejectRequestIdentityWhenVerifiedContextPresent", actualRejectRequestIdentityWhenVerifiedContextPresent);
        details.put("expectedTrustedBackendConfigured", expectations.expectedTrustedBackendConfigured());
        details.put("actualTrustedBackendConfigured", actualTrustedBackendConfigured);
        details.put("expectedPrivateAssertionValidationConfigured", expectations.expectedPrivateAssertionValidationConfigured());
        details.put("actualPrivateAssertionValidationConfigured", actualPrivateAssertionValidationConfigured);
        details.set("expectedPrivateAssertionAcceptedIssuers", toArrayNode(expectations.expectedPrivateAcceptedIssuers()));
        details.set("actualPrivateAssertionAcceptedIssuers", toArrayNode(actualPrivateAssertionAcceptedIssuers));
        details.set("expectedPrivateAssertionAcceptedAudiences", toArrayNode(expectations.expectedPrivateAcceptedAudiences()));
        details.set("actualPrivateAssertionAcceptedAudiences", toArrayNode(actualPrivateAssertionAcceptedAudiences));
        details.put("expectedPublicTokenValidationConfigured", expectations.expectedPublicTokenValidationConfigured());
        details.put("actualPublicTokenValidationConfigured", actualPublicTokenValidationConfigured);
        details.put("expectedPublicTokenIssuer", expectations.expectedPublicTokenIssuer());
        details.put("actualPublicTokenIssuer", actualPublicTokenIssuer);
        details.set("expectedPublicAcceptedIssuers", toArrayNode(expectations.expectedPublicAcceptedIssuers()));
        details.set("actualPublicAcceptedIssuers", toArrayNode(actualPublicAcceptedIssuers));
        details.set("expectedPublicAcceptedAudiences", toArrayNode(expectations.expectedPublicAcceptedAudiences()));
        details.set("actualPublicAcceptedAudiences", toArrayNode(actualPublicAcceptedAudiences));
        details.put("expectedPublicDefaultAudience", blankToFallback(expectations.expectedPublicDefaultAudience(), ""));
        details.put("actualPublicDefaultAudience", actualPublicDefaultAudience);
        details.put("expectedPublicBootstrapEnabled", expectations.expectedPublicBootstrapEnabled());
        details.put("actualPublicBootstrapEnabled", actualPublicBootstrapEnabled);

        boolean passed = auth != null
            && auth.isObject()
            && expectations.expectedIngressMode().equals(actualIngressMode)
            && expectations.expectedRejectConflictingRequestIdentity() == actualRejectConflictingRequestIdentity
            && expectations.expectedRejectRequestIdentityWhenVerifiedContextPresent() == actualRejectRequestIdentityWhenVerifiedContextPresent
            && expectations.expectedTrustedBackendConfigured() == actualTrustedBackendConfigured
            && expectations.expectedPrivateAssertionValidationConfigured() == actualPrivateAssertionValidationConfigured
            && expectations.expectedPublicTokenValidationConfigured() == actualPublicTokenValidationConfigured
            && expectations.expectedPublicBootstrapEnabled() == actualPublicBootstrapEnabled;
        if (passed && expectations.expectedTrustedBackendConfigured()) {
            passed = expectations.expectedPrivateAcceptedIssuers().equals(actualPrivateAssertionAcceptedIssuers)
                && expectations.expectedPrivateAcceptedAudiences().equals(actualPrivateAssertionAcceptedAudiences);
        }
        if (passed && expectations.expectedPublicTokenValidationConfigured()) {
            passed = expectations.expectedPublicTokenIssuer().equals(actualPublicTokenIssuer)
                && expectations.expectedPublicAcceptedIssuers().equals(actualPublicAcceptedIssuers)
                && expectations.expectedPublicAcceptedAudiences().equals(actualPublicAcceptedAudiences)
                && blankToFallback(expectations.expectedPublicDefaultAudience(), "").equals(actualPublicDefaultAudience);
        }

        addCheck(
            checks,
            "runtime_auth_configuration_matches_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Runtime auth posture matches the published deployment security configuration."
                : "Runtime auth posture does not match the published deployment security configuration.",
            details
        );
    }

    private void validateRuntimeActions(ArrayNode checks,
                                        JsonProbeResult probe,
                                        VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "runtime_actions_match_expected", "Runtime action validation skipped because the actions overview probe failed.");
            return;
        }

        Set<String> loadedActionNames = textSet(probe.body().path("actions"), "name");
        int count = probe.body().path("count").asInt(-1);
        int confirmationInterceptorsCount = probe.body().path("confirmationInterceptorsCount").asInt(-1);
        long postActionWebhookPoliciesCount = probe.body().path("postActionWebhookPoliciesCount").asLong(-1L);
        int webhookTargetsCount = probe.body().path("webhookTargetsCount").asInt(-1);
        Set<String> confirmationInterceptorRuleNames = textSet(probe.body().path("confirmationInterceptorRuleNames"));
        Set<String> confirmationInterceptorSources = textSet(probe.body().path("confirmationInterceptorSources"));
        Set<String> actionNamesWithPostActionWebhookPolicies = textSet(probe.body().path("actionNamesWithPostActionWebhookPolicies"));
        Set<String> webhookTargetIds = textSet(probe.body().path("webhookTargetIds"));
        Set<String> actionNamesWithPresentationHints = actionNamesWithNonDefaultPresentationHints(probe.body().path("actions"));
        Set<String> actionNamesWithBuiltInModuleMappings = actionNamesWithTextField(probe.body().path("actions"), "builtInModuleId");
        Set<String> actionNamesWithBuiltInCardMappings = actionNamesWithTextField(probe.body().path("actions"), "builtInCardId");
        Set<String> actionNamesWithProvenance = actionNamesWithObjectField(probe.body().path("actions"), "provenance");

        ObjectNode details = objectMapper.createObjectNode();
        details.put("count", count);
        details.put("expectedCount", expectations.expectedActionNames().size());
        details.set("loadedActionNames", toArrayNode(loadedActionNames));
        details.set("expectedActionNames", toArrayNode(expectations.expectedActionNames()));
        details.put("confirmationInterceptorsCount", confirmationInterceptorsCount);
        details.put("expectedConfirmationInterceptorsCount", expectations.expectedConfirmationInterceptorNames().size());
        details.put("postActionWebhookPoliciesCount", postActionWebhookPoliciesCount);
        details.put("expectedPostActionWebhookPoliciesCount", expectations.expectedPostActionWebhookPoliciesCount());
        details.put("webhookTargetsCount", webhookTargetsCount);
        details.put("expectedWebhookTargetsCount", expectations.expectedWebhookTargetIds().size());
        details.set("confirmationInterceptorRuleNames", toArrayNode(confirmationInterceptorRuleNames));
        details.set("expectedConfirmationInterceptorRuleNames", toArrayNode(expectations.expectedConfirmationInterceptorNames()));
        details.set("confirmationInterceptorSources", toArrayNode(confirmationInterceptorSources));
        details.set("actionNamesWithPostActionWebhookPolicies", toArrayNode(actionNamesWithPostActionWebhookPolicies));
        details.set("expectedActionNamesWithPostActionWebhookPolicies", toArrayNode(expectations.expectedActionNamesWithPostActionWebhookPolicies()));
        details.set("webhookTargetIds", toArrayNode(webhookTargetIds));
        details.set("expectedWebhookTargetIds", toArrayNode(expectations.expectedWebhookTargetIds()));
        details.set("actionNamesWithPresentationHints", toArrayNode(actionNamesWithPresentationHints));
        details.set("expectedActionNamesWithPresentationHints", toArrayNode(expectations.expectedActionNamesWithPresentationHints()));
        details.set("actionNamesWithBuiltInModuleMappings", toArrayNode(actionNamesWithBuiltInModuleMappings));
        details.set("expectedActionNamesWithBuiltInModuleMappings", toArrayNode(expectations.expectedActionNamesWithBuiltInModuleMappings()));
        details.set("actionNamesWithBuiltInCardMappings", toArrayNode(actionNamesWithBuiltInCardMappings));
        details.set("expectedActionNamesWithBuiltInCardMappings", toArrayNode(expectations.expectedActionNamesWithBuiltInCardMappings()));
        details.set("actionNamesWithProvenance", toArrayNode(actionNamesWithProvenance));
        details.set("expectedActionNamesWithProvenance", toArrayNode(expectations.expectedActionNamesWithProvenance()));

        boolean passed = probe.body().path("success").asBoolean(false)
            && count == expectations.expectedActionNames().size()
            && loadedActionNames.equals(expectations.expectedActionNames())
            && confirmationInterceptorsCount == expectations.expectedConfirmationInterceptorNames().size()
            && postActionWebhookPoliciesCount == expectations.expectedPostActionWebhookPoliciesCount()
            && webhookTargetsCount == expectations.expectedWebhookTargetIds().size()
            && confirmationInterceptorRuleNames.equals(expectations.expectedConfirmationInterceptorNames())
            && actionNamesWithPostActionWebhookPolicies.equals(expectations.expectedActionNamesWithPostActionWebhookPolicies())
            && webhookTargetIds.equals(expectations.expectedWebhookTargetIds())
            && confirmationInterceptorSources.contains(expectations.artifacts().actionsArtifactUrl());

        addCheck(
            checks,
            "runtime_actions_match_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Runtime actions overview matches the published action catalog and confirmation interceptor rules."
                : "Runtime actions overview does not match the published action catalog or confirmation interceptor rules.",
            details
        );

        boolean metadataPassed = probe.body().path("success").asBoolean(false)
            && actionNamesWithPresentationHints.equals(expectations.expectedActionNamesWithPresentationHints())
            && actionNamesWithBuiltInModuleMappings.equals(expectations.expectedActionNamesWithBuiltInModuleMappings())
            && actionNamesWithBuiltInCardMappings.equals(expectations.expectedActionNamesWithBuiltInCardMappings())
            && actionNamesWithProvenance.equals(expectations.expectedActionNamesWithProvenance());

        addCheck(
            checks,
            "runtime_action_metadata_matches_expected",
            metadataPassed ? "PASSED" : "FAILED",
            metadataPassed
                ? "Runtime action metadata includes the expected presentation, shell mapping, and provenance hints."
                : "Runtime action metadata does not match the published action contribution hints.",
            details.deepCopy()
        );
    }

    private void validateRuntimeIndexing(ArrayNode checks,
                                         JsonProbeResult probe,
                                         VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "runtime_entity_types_match_expected", "Runtime entity validation skipped because the indexing overview probe failed.");
            return;
        }

        Set<String> entityTypes = textSet(probe.body().path("entityTypes"));
        Set<String> countsByEntityType = fieldNames(probe.body().path("countsByEntityType"));

        ObjectNode details = objectMapper.createObjectNode();
        details.set("entityTypes", toArrayNode(entityTypes));
        details.set("countsByEntityTypeKeys", toArrayNode(countsByEntityType));
        details.set("expectedEntityTypes", toArrayNode(expectations.expectedEntityTypes()));
        details.put("supportsVectorScan", probe.body().path("supportsVectorScan").asBoolean(false));

        boolean passed = probe.body().path("success").asBoolean(false)
            && entityTypes.equals(expectations.expectedEntityTypes())
            && countsByEntityType.containsAll(expectations.expectedEntityTypes());

        addCheck(
            checks,
            "runtime_entity_types_match_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Runtime indexing overview matches the expected entity types."
                : "Runtime indexing overview does not match the expected entity types.",
            details
        );
    }

    private void validateConnectorOverview(ArrayNode checks,
                                           JsonProbeResult probe,
                                           VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "connector_config_matches_expected", "Connector config validation skipped because the admin overview probe failed.");
            return;
        }

        JsonNode runtimeProxy = probe.body().path("runtimeProxy");
        JsonNode connector = probe.body().path("connector");

        String routingConfigLocation = probe.body().path("routingConfigLocation").asText("");
        boolean runtimeProxyEnabled = runtimeProxy.path("enabled").asBoolean(false);
        String runtimeProxyBaseUrl = runtimeProxy.path("baseUrl").asText("");
        boolean apiKeyConfigured = connector.path("inboundAuth").path("apiKey").path("valueConfigured").asBoolean(false);
        int actionsCount = probe.body().path("actionsCount").asInt(-1);

        ObjectNode details = objectMapper.createObjectNode();
        details.put("expectedRoutingConfigLocation", expectations.artifacts().routingArtifactUrl());
        details.put("actualRoutingConfigLocation", routingConfigLocation);
        details.put("expectedRuntimeProxyEnabled", expectations.expectedRuntimeProxyEnabled());
        details.put("runtimeProxyEnabled", runtimeProxyEnabled);
        details.put("runtimeProxyBaseUrl", runtimeProxyBaseUrl);
        details.put("connectorApiKeyConfigured", apiKeyConfigured);
        details.put("actionsCount", actionsCount);
        details.put("expectedActionsCount", expectations.expectedRoutingActions().size());

        boolean passed = connectorOverviewMatchesExpected(probe, expectations);

        addCheck(
            checks,
            "connector_config_matches_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Connector overview matches the published routing and runtime proxy configuration."
                : "Connector overview does not match the published routing and runtime proxy configuration.",
            details
        );
    }

    private void validateConnectorAuthz(ArrayNode checks,
                                        JsonProbeResult probe,
                                        VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "connector_authz_configuration_matches_expected", "Connector authz validation skipped because the admin overview probe failed.");
            return;
        }

        JsonNode authz = probe.body().path("authz");
        boolean enabled = authz.path("enabled").asBoolean(false);
        String path = authz.path("path").asText("");
        String upstreamBaseUrl = authz.path("upstream").path("baseUrl").asText("");

        ObjectNode details = objectMapper.createObjectNode();
        details.put("expectedEnabled", expectations.expectedAuthzEnabled());
        details.put("actualEnabled", enabled);
        details.put("path", path);
        details.put("upstreamBaseUrl", upstreamBaseUrl);

        boolean passed = enabled == expectations.expectedAuthzEnabled()
            && (!enabled || (hasText(path) && hasText(upstreamBaseUrl)));

        addCheck(
            checks,
            "connector_authz_configuration_matches_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Connector authz configuration matches the published routing configuration."
                : "Connector authz configuration does not match the published routing configuration.",
            details
        );
    }

    private void validateConnectorActions(ArrayNode checks,
                                          JsonProbeResult probe,
                                          VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            addDependentCheckSkipped(checks, "connector_actions_match_expected", "Connector action validation skipped because the actions overview probe failed.");
            return;
        }

        Set<String> routedActionIds = textSet(probe.body().path("actions"), "actionId");
        int count = probe.body().path("count").asInt(-1);

        ObjectNode details = objectMapper.createObjectNode();
        details.put("count", count);
        details.put("expectedCount", expectations.expectedRoutingActions().size());
        details.set("routedActionIds", toArrayNode(routedActionIds));
        details.set("expectedRoutingActionIds", toArrayNode(expectations.expectedRoutingActions()));

        boolean passed = probe.body().path("success").asBoolean(false)
            && count == expectations.expectedRoutingActions().size()
            && routedActionIds.equals(expectations.expectedRoutingActions());

        addCheck(
            checks,
            "connector_actions_match_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Connector actions overview matches the published routing configuration."
                : "Connector actions overview does not match the published routing configuration.",
            details
        );
    }

    private void verifyManagedSecrets(ArrayNode checks,
                                      DeploymentEntity deployment,
                                      JsonNode providerConfig,
                                      JsonNode securityConfig) {
        String vectorStrategy = ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerConfig);
        addInferenceProviderSecretCheck(
            checks,
            deployment.getId(),
            "default_llm_provider_secret_available",
            ManagedDeploymentProfileCatalog.resolveLlmProvider(providerConfig),
            null,
            "Default LLM provider credential is available for the selected deployment profile."
        );
        addInferenceProviderSecretCheck(
            checks,
            deployment.getId(),
            "orchestration_provider_secret_available",
            ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerConfig),
            ManagedDeploymentProfileCatalog.orchestrationApiKeySecretRef(providerConfig),
            "Purpose-scoped orchestration credential is available for the selected deployment profile."
        );
        addInferenceProviderSecretCheck(
            checks,
            deployment.getId(),
            "generation_provider_secret_available",
            ManagedDeploymentProfileCatalog.generationLlmProvider(providerConfig),
            ManagedDeploymentProfileCatalog.generationApiKeySecretRef(providerConfig),
            "Purpose-scoped generation credential is available for the selected deployment profile."
        );
        addInferenceEmbeddingSecretCheck(
            checks,
            deployment.getId(),
            providerConfig
        );
        if (ManagedDeploymentProfileCatalog.usesMilvus(providerConfig)
            && (ManagedDeploymentProfileCatalog.milvusTokenAuthentication(providerConfig)
                || DeploymentExistingVectorBindingService.required(providerConfig))) {
            boolean tokenAuth = ManagedDeploymentProfileCatalog.milvusTokenAuthentication(providerConfig);
            boolean present = tokenAuth
                ? platformSecretService.isSecretPresent(ManagedDeploymentProfileCatalog.milvusRuntimeTokenSecretName(providerConfig))
                : platformSecretService.isSecretPresent(ManagedDeploymentProfileCatalog.milvusRuntimeUsernameSecretName(providerConfig))
                    && platformSecretService.isSecretPresent(ManagedDeploymentProfileCatalog.milvusRuntimePasswordSecretName(providerConfig));
            ObjectNode details = objectMapper.createObjectNode();
            details.put("authenticationType", ManagedDeploymentProfileCatalog.resolveMilvusAuthenticationType(providerConfig));
            details.put("secretPurpose", tokenAuth ? "MILVUS_TOKEN" : "MILVUS_RUNTIME_CREDENTIALS");
            addCheck(checks, "milvus_secret_available", present ? "PASSED" : "FAILED",
                present ? "Milvus runtime credential is available at the configured secret reference."
                    : "Milvus runtime credential is missing at the configured secret reference.", details);
        } else {
            String requiredVectorSecretName = ManagedDeploymentProfileCatalog.requiredVectorSecretName(providerConfig);
            if (hasText(requiredVectorSecretName)) {
                addProviderSecretCheck(
                    checks,
                    deployment.getId(),
                    vectorStrategy + "_secret_available",
                    requiredVectorSecretName,
                    "Required vector database credential is available for the selected deployment profile."
                );
            }
            for (String optionalVectorSecretName : ManagedDeploymentProfileCatalog.optionalVectorSecretNames(providerConfig)) {
                DeploymentProviderSecretResolutionService.ResolvedSecretValue resolved =
                    resolveOptionalVectorSecret(deployment.getId(), optionalVectorSecretName, providerConfig);
                if (resolved.resolved()) {
                    addProviderSecretCheck(
                        checks,
                        deployment.getId(),
                        optionalVectorSecretName.toLowerCase(Locale.ROOT) + "_available",
                        optionalVectorSecretName,
                        optionalVectorSecretName + " is available for the selected vector database profile."
                    );
                } else {
                    addSkippedCheck(
                        checks,
                        optionalVectorSecretName.toLowerCase(Locale.ROOT) + "_available",
                        optionalVectorSecretName + " is optional and not present. Deployment will continue without it."
                    );
                }
            }
        }
        if (ManagedDeploymentProfileCatalog.connectorApiKeyEnabled(securityConfig)) {
            addDeploymentGeneratedSecretCheck(
                checks,
                "connector_api_key_available",
                DeploymentExecutionSecretService.connectorInvocationApiKeyName(deployment.getId()),
                "Connector inbound API key will be generated and injected during provisioning."
            );
            addDeploymentGeneratedSecretCheck(
                checks,
                "runtime_connector_api_key_available",
                DeploymentExecutionSecretService.connectorInvocationApiKeyName(deployment.getId()),
                "The same deployment-scoped key will authenticate runtime-to-connector calls."
            );
        } else {
            addSkippedCheck(
                checks,
                "connector_api_key_available",
                "Connector API key enforcement is disabled for this deployment profile."
            );
            addSkippedCheck(
                checks,
                "runtime_connector_api_key_available",
                "Runtime-to-connector API key is not required when connector API key enforcement is disabled."
            );
        }
        addDeploymentGeneratedSecretCheck(
            checks,
            "connector_admin_api_key_managed",
            DeploymentExecutionSecretService.connectorAdminApiKeyName(deployment.getId()),
            "Connector admin proxy authentication will use a generated deployment-scoped key."
        );
        if (ManagedDeploymentProfileCatalog.adminApiKeyEnabled(securityConfig)) {
            addSecretCheck(
                checks,
                "runtime_trusted_backend_api_key_available",
                RuntimePrivateAccessSupport.TRUSTED_BACKEND_SECRET_NAME,
                "Trusted backend machine credential is available for protected runtime admin endpoints."
            );
            addSecretCheck(
                checks,
                "runtime_private_assertion_signing_key_available",
                "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY",
                "Private assertion signing key is available for protected runtime admin endpoints."
            );
        } else {
            addSkippedCheck(
                checks,
                "runtime_trusted_backend_api_key_available",
                "Private runtime admin protection is not required because admin endpoint protection is disabled."
            );
            addSkippedCheck(
                checks,
                "runtime_private_assertion_signing_key_available",
                "Private runtime admin protection is not required because admin endpoint protection is disabled."
            );
        }
    }

    private void addInferenceProviderSecretCheck(ArrayNode checks,
                                                 String deploymentId,
                                                 String checkName,
                                                 String provider,
                                                 String directSecretRef,
                                                 String message) {
        String normalizedProvider = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        if (!hasText(normalizedProvider) && !hasText(directSecretRef)) {
            addSkippedCheck(checks, checkName, "No purpose-scoped secret is required for this provider surface.");
            return;
        }
        if (hasText(directSecretRef)) {
            addSecretCheck(checks, checkName, directSecretRef, message);
            return;
        }
        addProviderSecretCheck(
            checks,
            deploymentId,
            checkName,
            ManagedDeploymentProfileCatalog.secretNameForLlmProvider(normalizedProvider),
            message
        );
    }

    private void addInferenceEmbeddingSecretCheck(ArrayNode checks,
                                                  String deploymentId,
                                                  JsonNode providerConfig) {
        String directSecretRef = ManagedDeploymentProfileCatalog.embeddingApiKeySecretRef(providerConfig);
        if (hasText(directSecretRef)) {
            addSecretCheck(
                checks,
                "embedding_provider_secret_available",
                directSecretRef,
                "Embedding provider credential is available for the selected deployment profile."
            );
            return;
        }
        addProviderSecretCheck(
            checks,
            deploymentId,
            "embedding_provider_secret_available",
            resolveEmbeddingSecretName(ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerConfig)),
            "Embedding provider credential is available for the selected deployment profile."
        );
    }

    private void verifyAuthzDeployability(ArrayNode checks,
                                          JsonNode providerConfig,
                                          JsonNode securityConfig) {
        String authzMode = ManagedDeploymentProfileCatalog.resolveAuthzMode(securityConfig);
        String connectorProfile = ManagedDeploymentProfileCatalog.resolveConnectorProfile(providerConfig);
        String configuredBaseUrl = securityConfig.path("authzBaseUrl").asText("").trim();

        ObjectNode details = objectMapper.createObjectNode();
        details.put("authzMode", authzMode);
        details.put("connectorProfile", connectorProfile);
        details.put("configuredAuthzBaseUrl", configuredBaseUrl);

        boolean passed = ManagedDeploymentProfileCatalog.AUTHZ_MODE_DENY_ALL.equals(authzMode)
            || ManagedDeploymentProfileCatalog.AUTHZ_MODE_ALLOW_VERIFIED.equals(authzMode)
            || hasText(configuredBaseUrl)
            || ManagedDeploymentProfileCatalog.CONNECTOR_PROFILE_HOSTED.equals(connectorProfile);
        String message;
        if (ManagedDeploymentProfileCatalog.AUTHZ_MODE_DENY_ALL.equals(authzMode)) {
            message = "Runtime authz mode is DENY_ALL, so no upstream authz target is required.";
        } else if (ManagedDeploymentProfileCatalog.AUTHZ_MODE_ALLOW_VERIFIED.equals(authzMode)) {
            message = "Runtime authz mode is ALLOW_VERIFIED, so verified caller identity is sufficient without an upstream authz target.";
        } else if (hasText(configuredBaseUrl)) {
            message = "Runtime authz mode has an explicit upstream base URL.";
        } else if (ManagedDeploymentProfileCatalog.CONNECTOR_PROFILE_HOSTED.equals(connectorProfile)) {
            message = "Runtime authz mode will use the platform-managed connector base URL during provisioning.";
        } else {
            message = "REMOTE_HTTP authz requires either a configured authz base URL or a hosted connector profile.";
        }
        addCheck(
            checks,
            "runtime_authz_target_resolves",
            passed ? "PASSED" : "FAILED",
            message,
            details
        );
    }

    private void verifyManagedVectorProvisioning(ArrayNode checks,
                                                 JsonNode providerConfig,
                                                 String entityConfigJson) {
        String vectorStrategy = ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerConfig);
        JsonNode entityConfig = readJson(entityConfigJson);
        if (ManagedDeploymentProfileCatalog.pineconePlatformManaged(providerConfig)) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("indexName", ManagedDeploymentProfileCatalog.pineconeIndexName(providerConfig));
            details.put("cloud", ManagedDeploymentProfileCatalog.pineconeCloud(providerConfig));
            details.put("region", ManagedDeploymentProfileCatalog.pineconeRegion(providerConfig));
            details.put("metric", ManagedDeploymentProfileCatalog.pineconeMetric(providerConfig));
            boolean ready = hasText(ManagedDeploymentProfileCatalog.pineconeIndexName(providerConfig))
                && hasText(ManagedDeploymentProfileCatalog.pineconeRegion(providerConfig))
                && platformSecretService.isSecretPresent("PINECONE_API_KEY");
            addCheck(
                checks,
                "managed_vector_provisioning_ready",
                ready ? "PASSED" : "FAILED",
                ready
                    ? "Managed Pinecone serverless index provisioning prerequisites are satisfied."
                    : "Managed Pinecone serverless provisioning requires pineconeIndexName, pineconeRegion, and PINECONE_API_KEY.",
                details
            );
            return;
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_QDRANT.equals(vectorStrategy)
            && ManagedDeploymentProfileCatalog.qdrantPlatformManaged(providerConfig)) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("entityTypeCount", entityConfig.path("ai-entities").size());
            if (ManagedDeploymentProfileCatalog.qdrantManagedCollectionsEnabled(providerConfig)
                && hasText(ManagedDeploymentProfileCatalog.qdrantHost(providerConfig))) {
                details.put("qdrantHost", ManagedDeploymentProfileCatalog.qdrantHost(providerConfig));
                boolean ready = entityConfig.path("ai-entities").size() > 0;
                addCheck(
                    checks,
                    "managed_vector_provisioning_ready",
                    ready ? "PASSED" : "FAILED",
                    ready
                        ? "Platform-managed shared-root Qdrant collection provisioning prerequisites are satisfied."
                        : "Platform-managed shared-root Qdrant provisioning requires at least one configured entity type.",
                    details
                );
                return;
            }
            details.put("qdrantCloudAccountId", ManagedDeploymentProfileCatalog.qdrantCloudAccountId(providerConfig));
            details.put("qdrantCloudProviderId", ManagedDeploymentProfileCatalog.qdrantCloudProviderId(providerConfig));
            details.put("qdrantCloudRegionId", ManagedDeploymentProfileCatalog.qdrantCloudRegionId(providerConfig));
            details.put("qdrantCloudPackageId", ManagedDeploymentProfileCatalog.qdrantCloudPackageId(providerConfig));
            boolean ready = hasText(ManagedDeploymentProfileCatalog.qdrantCloudRegionId(providerConfig))
                && entityConfig.path("ai-entities").size() > 0
                && platformSecretService.isSecretPresent("QDRANT_CLOUD_MANAGEMENT_API_KEY");
            addCheck(
                checks,
                "managed_vector_provisioning_ready",
                ready ? "PASSED" : "FAILED",
                ready
                    ? "Managed Qdrant Cloud cluster provisioning prerequisites are satisfied."
                    : "Managed Qdrant Cloud provisioning requires qdrantCloudRegionId, at least one configured entity type, and QDRANT_CLOUD_MANAGEMENT_API_KEY.",
                details
            );
            return;
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_QDRANT.equals(vectorStrategy)
            && ManagedDeploymentProfileCatalog.qdrantManagedCollectionsEnabled(providerConfig)) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("qdrantHost", ManagedDeploymentProfileCatalog.qdrantHost(providerConfig));
            details.put("entityTypeCount", entityConfig.path("ai-entities").size());
            boolean ready = hasText(ManagedDeploymentProfileCatalog.qdrantHost(providerConfig))
                && entityConfig.path("ai-entities").size() > 0;
            addCheck(
                checks,
                "managed_vector_provisioning_ready",
                ready ? "PASSED" : "FAILED",
                ready
                    ? "Managed Qdrant collection provisioning prerequisites are satisfied."
                    : "Managed Qdrant collection provisioning requires qdrantHost and at least one configured entity type.",
                details
            );
            return;
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_MILVUS.equals(vectorStrategy)
            && ManagedDeploymentProfileCatalog.milvusPlatformManaged(providerConfig)) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("zillizCloudProjectId", ManagedDeploymentProfileCatalog.zillizCloudProjectId(providerConfig));
            details.put("zillizCloudRegionId", ManagedDeploymentProfileCatalog.zillizCloudRegionId(providerConfig));
            details.put("zillizCloudClusterPlan", ManagedDeploymentProfileCatalog.zillizCloudClusterPlan(providerConfig));
            details.put("zillizCloudCuType", ManagedDeploymentProfileCatalog.zillizCloudCuType(providerConfig));
            details.put("zillizCloudCuSize", ManagedDeploymentProfileCatalog.zillizCloudCuSize(providerConfig));
            String clusterPlan = ManagedDeploymentProfileCatalog.zillizCloudClusterPlan(providerConfig);
            boolean dedicatedPlan = "Standard".equals(clusterPlan) || "Enterprise".equals(clusterPlan);
            boolean ready = hasText(ManagedDeploymentProfileCatalog.zillizCloudProjectId(providerConfig))
                && hasText(ManagedDeploymentProfileCatalog.zillizCloudRegionId(providerConfig))
                && platformSecretService.isSecretPresent("ZILLIZ_CLOUD_API_KEY")
                && (!dedicatedPlan
                    || (hasText(ManagedDeploymentProfileCatalog.zillizCloudCuType(providerConfig))
                    && ManagedDeploymentProfileCatalog.zillizCloudCuSize(providerConfig) > 0));
            addCheck(
                checks,
                "managed_vector_provisioning_ready",
                ready ? "PASSED" : "FAILED",
                ready
                    ? "Managed Zilliz Cloud provisioning prerequisites are satisfied."
                    : "Managed Zilliz Cloud provisioning requires zillizCloudProjectId, zillizCloudRegionId, and ZILLIZ_CLOUD_API_KEY. Dedicated plans also require zillizCloudCuType and zillizCloudCuSize.",
                details
            );
            return;
        }
        addSkippedCheck(
            checks,
            "managed_vector_provisioning_ready",
            "No managed external vector provisioning is enabled for this deployment profile."
        );
    }

    private void verifyProviderConnectivity(ArrayNode checks,
                                            DeploymentEntity deployment,
                                            DeploymentVersionEntity version,
                                            DeploymentReleaseEntity release,
                                            JsonNode providerConfig) {
        var name = "Published version " + version.getVersionLabel();
        var entities = readJson(version.getEntityConfigJson());
        var fleetImage = recoveryReview == null ? null : recoveryReview.fleetPublication(release);
        var image = fleetImage != null ? fleetImage : recoveryReview == null ? null : recoveryReview.documentRetryForDispatch(release);
        // The sealed publication replaces Weaviate. Never probe the obsolete origin with a deployment key.
        DeploymentProviderConnectivityProbeSummary index = null;
        if (image != null) {
            try {
                index = RecoveryIndexProbe.read(objectMapper,deployment,release,image,fleetImage!=null);
            } catch (IllegalStateException unavailable) {
                index = new DeploymentProviderConnectivityProbeSummary("weaviate_ready_api","Weaviate readiness API",
                    "FAILED","","Check the sealed private index on the recovery worker.");
            }
        }
        var summary = image == null
            ? deploymentProviderConnectivityService.probe(version.getDeploymentId(),name,providerConfig,entities)
            : deploymentProviderConnectivityService.probe(version.getDeploymentId(),name,providerConfig,entities,index);

        ObjectNode summaryDetails = objectMapper.createObjectNode();
        summaryDetails.put("llmProvider", summary.llmProvider());
        summaryDetails.put("embeddingProvider", summary.embeddingProvider());
        summaryDetails.put("vectorStrategy", summary.vectorStrategy());
        summaryDetails.put("managedVectorProvisioningEnabled", summary.managedVectorProvisioningEnabled());
        summaryDetails.put("managedVectorProvisioningMode", summary.managedVectorProvisioningMode());
        summaryDetails.put("probeCount", summary.probes().size());
        addCheck(
            checks,
            "provider_connectivity_summary",
            summary.probes().stream().anyMatch(probe -> "FAILED".equals(probe.status()) || "BLOCKED".equals(probe.status()))
                ? "FAILED"
                : summary.probes().stream().allMatch(probe -> "SKIPPED".equals(probe.status()))
                    ? "SKIPPED"
                    : "PASSED",
            summary.summaryMessage(),
            summaryDetails
        );

        for (DeploymentProviderConnectivityProbeSummary probe : summary.probes()) {
            ObjectNode details = objectMapper.createObjectNode();
            if (hasText(probe.endpoint())) {
                details.put("endpoint", probe.endpoint());
            }
            details.put("providerSummary", summary.summaryMessage());
            if (summary.managedVectorProvisioningEnabled()) {
                details.put("managedVectorProvisioningMode", summary.managedVectorProvisioningMode());
            }
            addCheck(
                checks,
                "provider_connectivity_" + probe.key(),
                switch (probe.status()) {
                    case "READY" -> "PASSED";
                    case "SKIPPED" -> "SKIPPED";
                    default -> "FAILED";
                },
                probe.message(),
                details
            );
        }
    }

    private void verifyRailwayPreflight(ArrayNode checks) {
        RailwayPreflightSummary preflight = railwayPreflightService.run();
        for (RailwayPreflightCheckSummary check : preflight.checks()) {
            ObjectNode details = objectMapper.createObjectNode();
            if (hasText(check.details())) {
                details.put("details", check.details());
            }
            details.put("mode", preflight.mode());
            if (hasText(preflight.workspaceId())) {
                details.put("workspaceId", preflight.workspaceId());
            }
            if (hasText(preflight.repository())) {
                details.put("repository", preflight.repository());
            }
            if (hasText(preflight.branch())) {
                details.put("branch", preflight.branch());
            }
            addCheck(
                checks,
                "railway_preflight_" + check.key(),
                normalizeVerificationStatus(check.status()),
                check.message(),
                details
            );
        }
    }

    private void verifyProvisioningProviderPreflight(ArrayNode checks,
                                                     DeploymentReleaseEntity release,
                                                     DeploymentProviderType providerType) {
        if (providerType == DeploymentProviderType.RAILWAY_API) {
            verifyRailwayPreflight(checks);
            return;
        }
        if (providerType != DeploymentProviderType.COOLIFY) {
            addSkippedCheck(
                checks,
                "provider_preflight",
                "Provider preflight is not available for release target " + providerType.legacyTarget() + "."
            );
            return;
        }
        if (deploymentTargetProfileService == null || deploymentProviderRegistry == null) {
            addCheck(
                checks,
                "provider_preflight",
                "FAILED",
                "Provider preflight services are not configured for release verification.",
                null
            );
            return;
        }
        if (!hasText(release.getTargetProfileId())) {
            addCheck(
                checks,
                "provider_preflight",
                "FAILED",
                "Coolify release gating requires a selected deployment target profile.",
                null
            );
            return;
        }
        try {
            DeploymentTargetProfileEntity profile = deploymentTargetProfileService.requireActiveProfile(release.getTargetProfileId());
            if (profile.getProviderType() != providerType) {
                ObjectNode details = objectMapper.createObjectNode();
                details.put("targetProfileId", profile.getId());
                details.put("profileProviderType", profile.getProviderType().name());
                details.put("releaseProviderType", providerType.name());
                addCheck(
                    checks,
                    "provider_preflight",
                    "FAILED",
                    "Selected target profile provider type does not match the release provider type.",
                    details
                );
                return;
            }
            DeploymentProviderPreflightSummary preflight = deploymentProviderRegistry.require(providerType).preflight(profile);
            ObjectNode details = objectMapper.createObjectNode();
            details.put("targetProfileId", preflight.targetProfileId());
            details.put("providerType", preflight.providerType().name());
            if (hasText(preflight.baseUrl())) {
                details.put("baseUrl", preflight.baseUrl());
            }
            if (hasText(preflight.version())) {
                details.put("version", preflight.version());
            }
            ArrayNode providerChecks = objectMapper.createArrayNode();
            if (preflight.checks() != null) {
                preflight.checks().forEach(providerChecks::add);
            }
            details.set("checks", providerChecks);
            if (preflight.details() != null && !preflight.details().isNull() && !preflight.details().isMissingNode()) {
                details.set("providerDetails", preflight.details());
            }
            addCheck(
                checks,
                "provider_preflight",
                providerPreflightGateStatus(preflight.status()),
                hasText(preflight.message()) ? preflight.message() : "Provider preflight completed.",
                details
            );
        } catch (RuntimeException ex) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("targetProfileId", release.getTargetProfileId());
            details.put("providerType", providerType.name());
            details.put("errorType", ex.getClass().getSimpleName());
            if (hasText(ex.getMessage())) {
                details.put("errorMessage", ex.getMessage());
            }
            addCheck(
                checks,
                "provider_preflight",
                "FAILED",
                "Provider preflight failed before release provisioning could start.",
                details
            );
        }
    }

    private DeploymentProviderType providerTypeFor(DeploymentReleaseEntity release) {
        if (release == null) {
            return null;
        }
        if (release.getProviderType() != null) {
            return release.getProviderType();
        }
        try {
            return DeploymentProviderType.fromLegacyMode(release.getProvisioningTarget());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private boolean livePreApplyGateSupported(DeploymentProviderType providerType) {
        return providerType == DeploymentProviderType.RAILWAY_API || providerType == DeploymentProviderType.COOLIFY;
    }

    private String providerPreflightGateStatus(String status) {
        if ("PASSED".equalsIgnoreCase(status)) {
            return "PASSED";
        }
        if ("WARNING".equalsIgnoreCase(status)) {
            return "WARNING";
        }
        return "FAILED";
    }

    private void verifyPlatformAuthenticatedRuntimeTokenIssuance(ArrayNode checks,
                                                                 DeploymentEntity deployment) {
        ObjectNode details = objectMapper.createObjectNode();
        details.put("issuer", "platform-poc:SESSION");
        details.put("subjectType", "INTERNAL_PLATFORM_USER");
        details.put("authMode", "PLATFORM_PROXY_SESSION");
        details.put("callerType", "PLATFORM_PROXY");
        details.put("expectedAudience", blankToFallback(deployment == null ? null : deployment.getId(), ""));
        details.set("requestedScopes", toArrayNode(new LinkedHashSet<>(List.of("chat:query"))));
        try {
            Map<String, String> headers = RuntimePrivateAccessSupport.issueHeaders(
                platformSecretService,
                objectMapper,
                new RuntimePrivateAssertionSigningService.RuntimePrivateAssertionClaims(
                    "platform-verification-operator",
                    "INTERNAL_PLATFORM_USER",
                    "PLATFORM_PROXY_SESSION",
                    "PLATFORM_PROXY",
                    "platform-poc-verification-" + blankToFallback(deployment == null ? null : deployment.getId(), "unknown"),
                    blankToFallback(deployment == null ? null : deployment.getId(), "unknown"),
                    trimToNull(deployment == null ? null : deployment.getCustomerId()),
                    trimToNull(deployment == null ? null : deployment.getTenantId()),
                    "platform-poc:SESSION",
                    Instant.now().plus(Duration.ofMinutes(5)),
                    List.of(blankToFallback(deployment == null ? null : deployment.getId(), "unknown")),
                    List.of("chat:query")
                )
            );

            String trustedBackendHeader = headers.get(RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER);
            String authorizationHeader = headers.get(RuntimePrivateAccessSupport.PRIVATE_AUTHORIZATION_HEADER);
            details.put("trustedBackendApiKeyHeaderPresent", hasText(trustedBackendHeader));
            details.put("authorizationHeaderPresent", hasText(authorizationHeader));

            JsonNode payload = parsePrivateAssertionPayload(authorizationHeader);
            details.put("subjectId", payload.path("sub").asText(""));
            details.put("sessionId", payload.path("sessionId").asText(""));
            details.put("actualIssuer", payload.path("iss").asText(""));
            details.put("actualSubjectType", payload.path("subjectType").asText(""));
            details.put("actualAuthMode", payload.path("authMode").asText(""));
            details.put("actualCallerType", payload.path("callerType").asText(""));
            details.put("actualAudience", payload.path("aud").asText(""));
            details.set("grantedScopes", payload.path("scopes").isArray()
                ? payload.path("scopes").deepCopy()
                : objectMapper.createArrayNode());

            boolean passed = hasText(trustedBackendHeader)
                && hasText(authorizationHeader)
                && "platform-verification-operator".equals(payload.path("sub").asText(""))
                && "INTERNAL_PLATFORM_USER".equals(payload.path("subjectType").asText(""))
                && "PLATFORM_PROXY_SESSION".equals(payload.path("authMode").asText(""))
                && "PLATFORM_PROXY".equals(payload.path("callerType").asText(""))
                && "platform-poc:SESSION".equals(payload.path("iss").asText(""))
                && blankToFallback(deployment == null ? null : deployment.getId(), "unknown").equals(payload.path("aud").asText(""));

            addCheck(
                checks,
                "platform_authenticated_runtime_token_creation_ready",
                passed ? "PASSED" : "FAILED",
                passed
                    ? "Platform can mint the private runtime assertion used for authenticated POC/operator traffic."
                    : "Platform could not mint the private runtime assertion expected for authenticated POC/operator traffic.",
                details
            );
        } catch (Exception ex) {
            details.put("errorMessage", blankToFallback(ex.getMessage(), ex.getClass().getSimpleName()));
            addCheck(
                checks,
                "platform_authenticated_runtime_token_creation_ready",
                "FAILED",
                "Platform could not mint the private runtime assertion expected for authenticated POC/operator traffic.",
                details
            );
        }
    }

    private void addSecretCheck(ArrayNode checks,
                                String name,
                                String secretName,
                                String message) {
        if (!hasText(secretName)) {
            addSkippedCheck(checks, name, "No managed secret is required for this provider profile.");
            return;
        }
        ObjectNode details = objectMapper.createObjectNode();
        details.put("secretName", secretName);
        boolean present = platformSecretService.isSecretPresent(secretName);
        addCheck(
            checks,
            name,
            present ? "PASSED" : "FAILED",
            present ? message : "Required platform secret is missing: " + secretName,
            details
        );
    }

    private void addDeploymentGeneratedSecretCheck(ArrayNode checks,
                                                   String name,
                                                   String secretName,
                                                   String message) {
        ObjectNode details = objectMapper.createObjectNode();
        details.put("secretName", secretName);
        details.put("scopeType", "DEPLOYMENT_MANAGED");
        details.put("bindingMode", "PLATFORM_GENERATED_DURING_PROVISIONING");
        addCheck(checks, name, "PASSED", message, details);
    }

    private void addProviderSecretCheck(ArrayNode checks,
                                        String deploymentId,
                                        String name,
                                        String secretPurpose,
                                        String message) {
        if (!hasText(secretPurpose)) {
            addSkippedCheck(checks, name, "No managed secret is required for this provider profile.");
            return;
        }
        if (isPlatformManagedSecretPurpose(secretPurpose)) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("secretPurpose", secretPurpose);
            boolean present = platformSecretService.isSecretPresent(secretPurpose);
            details.put("reasonCode", present ? "PLATFORM_SECRET_PRESENT" : "PLATFORM_SECRET_MISSING");
            details.put("bindingMode", "PLATFORM_GLOBAL");
            details.put("scopeType", "PLATFORM_SECRET");
            addCheck(
                checks,
                name,
                present ? "PASSED" : "FAILED",
                present
                    ? message
                    : "Required platform-managed secret is missing: " + secretPurpose,
                details
            );
            return;
        }
        DeploymentProviderSecretResolutionService.ResolvedSecretValue resolved =
            resolveOptionalProviderSecret(deploymentId, secretPurpose);
        ObjectNode details = objectMapper.createObjectNode();
        details.put("secretPurpose", secretPurpose);
        details.put("reasonCode", resolved.summary().reasonCode());
        details.put("bindingMode", resolved.summary().bindingMode());
        if (hasText(resolved.summary().scopeType())) {
            details.put("scopeType", resolved.summary().scopeType());
        }
        if (hasText(resolved.summary().ownerType())) {
            details.put("ownerType", resolved.summary().ownerType());
        }
        if (hasText(resolved.primarySecretName())) {
            details.put("secretName", resolved.primarySecretName());
        }
        if (hasText(resolved.secondarySecretName())) {
            details.put("secondarySecretName", resolved.secondarySecretName());
        }
        addCheck(
            checks,
            name,
            resolved.resolved() ? "PASSED" : "FAILED",
            resolved.resolved() ? message : resolved.summary().diagnosticMessage(),
            details
        );
    }

    private DeploymentProviderSecretResolutionService.ResolvedSecretValue resolveOptionalProviderSecret(String deploymentId,
                                                                                                        String secretPurpose) {
        return switch (secretPurpose) {
            case "MILVUS_USERNAME", "MILVUS_PASSWORD", "MILVUS_RUNTIME_CREDENTIALS" ->
                deploymentProviderSecretResolutionService.resolve(deploymentId, "MILVUS_RUNTIME_CREDENTIALS", null, null);
            default -> deploymentProviderSecretResolutionService.resolve(deploymentId, secretPurpose, null);
        };
    }

    private DeploymentProviderSecretResolutionService.ResolvedSecretValue resolveOptionalVectorSecret(String deploymentId,
                                                                                                      String secretPurpose,
                                                                                                      JsonNode providerConfig) {
        return switch (secretPurpose) {
            case "QDRANT_API_KEY" -> deploymentProviderSecretResolutionService.resolve(
                deploymentId,
                "QDRANT_API_KEY",
                ManagedDeploymentProfileCatalog.qdrantRuntimeApiKeySecretName(providerConfig)
            );
            default -> resolveOptionalProviderSecret(deploymentId, secretPurpose);
        };
    }

    private boolean isPlatformManagedSecretPurpose(String secretPurpose) {
        return switch (secretPurpose) {
            case "QDRANT_CLOUD_MANAGEMENT_API_KEY", "ZILLIZ_CLOUD_API_KEY" -> true;
            default -> false;
        };
    }

    private void addArtifactPresenceCheck(ArrayNode checks,
                                          String name,
                                          String label,
                                          String url) {
        ObjectNode details = objectMapper.createObjectNode();
        if (hasText(url)) {
            details.put("url", url);
        }
        addCheck(
            checks,
            name,
            hasText(url) ? "PASSED" : "FAILED",
            hasText(url)
                ? label + " is published as a signed artifact URL."
                : label + " is missing from the published deployment artifact bundle.",
            details
        );
    }

    private void addArtifactFetchCheck(ArrayNode checks,
                                       String name,
                                       String label,
                                       String url) {
        ArtifactProbeResult probe = probeArtifact(url);
        ObjectNode details = objectMapper.createObjectNode();
        if (probe.uri() != null) {
            details.put("url", probe.uri().toString());
        }
        if (probe.httpStatus() != null) {
            details.put("httpStatus", probe.httpStatus());
        }
        if (probe.durationMs() != null) {
            details.put("durationMs", probe.durationMs());
        }
        if (probe.errorMessage() != null) {
            details.put("error", probe.errorMessage());
        }
        addCheck(
            checks,
            name,
            probe.success() ? "PASSED" : "FAILED",
            probe.success()
                ? label + " can be fetched from the platform delivery URL."
                : label + " could not be fetched from the platform delivery URL.",
            details
        );
    }

    private JsonProbeResult probeJson(String baseUrl,
                                      String path,
                                      Map<String, String> headers) {
        return probeJson(baseUrl, path, headers, verificationProperties.timeout());
    }

    private JsonProbeResult probeJsonPost(String baseUrl,
                                          String path,
                                          Map<String, String> headers,
                                          JsonNode body,
                                          Duration timeout) {
        if (!hasText(baseUrl)) return JsonProbeResult.failure("Base URL is missing.");
        URI uri;
        try {
            uri = buildProbeUri(baseUrl, path);
        } catch (IllegalArgumentException ex) {
            return JsonProbeResult.failure("Probe URI is invalid: " + ex.getMessage());
        }
        long startedAt = System.nanoTime();
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body.toString()));
        headers.forEach(requestBuilder::header);
        int attempts = 0;
        while (true) {
            attempts++;
            try {
                HttpResponse<String> response = httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
                long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
                JsonNode responseBody = null;
                String parseError = null;
                String rawBody = response.body();
                if (hasText(rawBody)) {
                    try { responseBody = objectMapper.readTree(rawBody); }
                    catch (Exception ex) { parseError = ex.getMessage(); }
                }
                return new JsonProbeResult(uri, response.statusCode(), durationMs, responseBody, rawBody,
                    parseError, null, response.headers());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return JsonProbeResult.failure(uri, "Probe was interrupted.");
            } catch (Exception ex) {
                if (isRetryableJsonProbeException(ex) && attempts < JSON_PROBE_MAX_ATTEMPTS) continue;
                return JsonProbeResult.failure(uri, ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }
    }

    private JsonProbeResult probeJson(String baseUrl,
                                      String path,
                                      Map<String, String> headers,
                                      Duration timeout) {
        if (!hasText(baseUrl)) {
            return JsonProbeResult.failure("Base URL is missing.");
        }

        URI uri;
        try {
            uri = buildProbeUri(baseUrl, path);
        } catch (IllegalArgumentException ex) {
            return JsonProbeResult.failure("Probe URI is invalid: " + ex.getMessage());
        }

        long startedAt = System.nanoTime();
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .GET();
        headers.forEach(requestBuilder::header);

        int attempts = 0;
        while (true) {
            attempts++;
            try {
                HttpResponse<String> response = httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
                long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
                JsonNode body = null;
                String parseError = null;
                String rawBody = response.body();
                if (hasText(rawBody)) {
                    try {
                        body = objectMapper.readTree(rawBody);
                    } catch (Exception ex) {
                        parseError = ex.getMessage();
                    }
                }
                return new JsonProbeResult(uri, response.statusCode(), durationMs, body, rawBody, parseError, null, response.headers());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return JsonProbeResult.failure(uri, "Probe was interrupted.");
            } catch (Exception ex) {
                if (isRetryableJsonProbeException(ex) && attempts < JSON_PROBE_MAX_ATTEMPTS) {
                    continue;
                }
                return JsonProbeResult.failure(uri, ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }
    }

    private RuntimeSource expectedRuntimeSource(DeploymentReleaseEntity release, JsonNode provisioningDetails) {
        if (!hasText(release.getSourceArtifactId())) {
            return new RuntimeSource(provisioningDetails.path("sourceCapabilityManifestHash").asText(""),
                provisioningDetails.path("sourceGitCommit").asText(""), Set.of());
        }
        if (effectiveRuntimeArtifacts == null) throw new IllegalStateException("EFFECTIVE_RUNTIME_ARTIFACT_RESOLVER_REQUIRED");
        var artifact = effectiveRuntimeArtifacts.resolve(release);
        String validityMigration = "provider-budget-validity-extensions-v1";
        Set<String> migrations = textSet(readJson(artifact.getCapabilityManifestJson()).path("migrationIds"));
        return new RuntimeSource(artifact.getCapabilityManifestHash(), artifact.getGitCommitSha(),
            migrations.contains(validityMigration) ? Set.of(validityMigration) : Set.of());
    }

    private record RuntimeSource(String capabilityManifestHash, String commit, Set<String> additionalMigrationIds) { }

    private boolean runtimeOverviewMatchesExpected(JsonProbeResult probe,
                                                   VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            return false;
        }
        Set<String> actionSourcePaths = textSet(probe.body().path("actionCatalogSources"), "path");
        Set<String> confirmationInterceptorRuleNames = textSet(probe.body().path("confirmationInterceptorRuleNames"));
        Set<String> confirmationInterceptorSources = textSet(probe.body().path("confirmationInterceptorSources"));
        Set<String> supportedEntityTypes = textSet(probe.body().path("supportedEntityTypes"));
        JsonNode aiFabricEntities = probe.body().path("aifabricEntities");
        return probe.body().path("success").asBoolean(false)
            && expectations.expectedAiFabricFrameworkVersion().equals(
                probe.body().path("aiFabricFrameworkVersion").asText("")
            )
            && expectations.expectedEntityConfigContractVersion().equals(
                probe.body().path("entityConfigContractVersion").asText("")
            )
            && expectations.expectedEntityConfigHash().equals(
                probe.body().path("entityConfigHash").asText("")
            )
            && expectations.expectedDeploymentVersionId().equals(
                probe.body().path("deploymentVersionId").asText("")
            )
            && expectations.expectedDeploymentBehaviorType().equals(
                probe.body().path("deploymentBehavior").path("type").asText("")
            )
            && expectations.expectedDeploymentBehaviorSchemaVersion().equals(
                probe.body().path("deploymentBehavior").path("schemaVersion").asText("")
            )
            && expectations.expectedDeploymentBehaviorContractVersion().equals(
                probe.body().path("deploymentBehavior").path("contractVersion").asText("")
            )
            && expectations.expectedDeploymentCompositionHash().equals(
                probe.body().path("deploymentBehavior").path("compositionHash").asText("")
            )
            && expectations.expectedSpecialistChainsEnabled()
                == probe.body().path("deploymentBehavior").path("specialistChainsEnabled").asBoolean(false)
            && (!expectations.expectedSpecialistChainsEnabled()
                || probe.body().path("specialistChains").path("ready").asBoolean(false))
            && (!SpecialistAssistanceCompiler.enabled(expectations.behaviorConfig())
                || new SpecialistAssistanceVerificationPack(objectMapper).qualify(expectations.behaviorConfig(), probe.body()).passed())
            && textSet(probe.body().path("runtimeMigrations").path("appliedMigrationIds"))
                .containsAll(expectations.expectedRuntimeMigrationIds())
            && optionalExpectedValueMatches(
                expectations.expectedRuntimeCapabilityManifestHash(),
                probe.body().path("runtimeCapabilityManifestHash").asText("")
            )
            && optionalExpectedValueMatches(
                expectations.expectedProductSourceCommit(),
                probe.body().path("productSourceCommit").asText("")
            )
            && (expectations.expectedEntityTypes().isEmpty()
                || aiFabricEntities.path("available").asBoolean(false)
                    && aiFabricEntities.path("queue").path("ready").asBoolean(false))
            && expectations.artifacts().entityArtifactUrl().equals(probe.body().path("entityConfigLocation").asText(""))
            && runtimePromptConfigMatchesExpected(probe, expectations)
            && runtimeKnowledgeSourcesMatchExpected(probe, expectations)
            && runtimeShellConfigMatchesExpected(probe, expectations)
            && runtimeInferenceProfileMatchesExpected(probe, expectations)
            && actionSourcePaths.contains(expectations.artifacts().actionsArtifactUrl())
            && probe.body().path("actionsCount").asInt(-1) == expectations.expectedActionNames().size()
            && probe.body().path("confirmationInterceptorsCount").asInt(-1) == expectations.expectedConfirmationInterceptorNames().size()
            && probe.body().path("postActionWebhookPoliciesCount").asLong(-1L) == expectations.expectedPostActionWebhookPoliciesCount()
            && probe.body().path("webhookTargetsCount").asInt(-1) == expectations.expectedWebhookTargetIds().size()
            && confirmationInterceptorRuleNames.equals(expectations.expectedConfirmationInterceptorNames())
            && confirmationInterceptorSources.contains(expectations.artifacts().actionsArtifactUrl())
            && textSet(probe.body().path("actionNamesWithPostActionWebhookPolicies")).equals(expectations.expectedActionNamesWithPostActionWebhookPolicies())
            && textSet(probe.body().path("webhookTargetIds")).equals(expectations.expectedWebhookTargetIds())
            && supportedEntityTypes.equals(expectations.expectedEntityTypes());
    }

    static boolean expectsSpecialistChains(JsonNode behaviorConfig) {
        return behaviorConfig != null
            && ("AGENTIC_SPECIALIST_TEAM".equals(behaviorConfig.path("type").asText(""))
                || (SpecialistAssistanceCompiler.enabled(behaviorConfig)
                    && !behaviorConfig.path(SpecialistAssistanceCompiler.FIELD).path("resolutions").isEmpty()));
    }

    boolean workerDrained(DeploymentEntity deployment, DeploymentReleaseEntity release, JsonNode behavior) {
        if (runtimeAuthorityService == null) return false;
        var probe = probeJson(deployment.getRuntimeBaseUrl(), verificationProperties.runtimeAdminOverviewPath(),
            runtimeAuthorityService.issueWorkerDrainOverviewHeaders(deployment, release));
        return probe.success() && drainMatches(behavior, release.getId(), probe.body());
    }

    static boolean requiresWorkerDrain(JsonNode behavior) {
        // A retired release may still own jobs. Recognize its entry point for retirement only.
        return ExternalWorkerBinding.enabled(behavior) || (WorkflowAssistanceCompiler.enabled(behavior)
            && "EXTERNAL_WORKER".equals(behavior.at("/workflowAssistance/entryPoint").textValue()));
    }

    static boolean drainMatches(JsonNode behavior, String release, JsonNode overview) {
        if (overview == null || !requiresWorkerDrain(behavior)) return false;
        var actual = overview.path(WorkflowAssistanceCompiler.FIELD);
        var drain = actual.path("workerDrain");
        String hash = behavior.at("/workflowAssistance/contentHash").textValue();
        // A spent budget can make the old host unready; it cannot prove that the job queue is empty.
        String expected = ExternalWorkerBinding.enabled(behavior) ? "BUSINESS_CHAT" : "EXTERNAL_WORKER";
        return expected.equals(behavior.at("/workflowAssistance/entryPoint").textValue())
            && expected.equals(actual.path("entryPoint").textValue())
            && hash != null && !hash.isBlank() && hash.equals(actual.path("contentHash").textValue())
            && release != null && !release.isBlank() && release.equals(drain.path("releaseId").textValue())
            && drain.path("draining").booleanValue() && drain.path("pending").isIntegralNumber()
            && drain.path("pending").bigIntegerValue().signum() == 0;
    }

    static boolean workerMatches(JsonNode behavior, JsonNode overview) {
        if (!ExternalWorkerBinding.enabled(behavior) || overview == null) return false;
        var actual = overview.path(WorkflowAssistanceCompiler.FIELD);
        String hash = behavior.at("/workflowAssistance/contentHash").textValue();
        return "BUSINESS_CHAT".equals(actual.path("entryPoint").textValue())
            && actual.path("enabled").booleanValue() && actual.path("workerBound").booleanValue() && actual.path("ready").booleanValue()
            && actual.path("teamBound").booleanValue() && actual.path("assignmentBound").booleanValue()
            && "BRAIN_CHAT_DATABASE".equals(actual.path("checkpointStore").textValue())
            && !actual.has("workerMethodMapDigest") && !actual.has("workerMethods")
            && !actual.has("workerCapabilities") && actual.path("externalSpecialists").isArray()
            && actual.path("externalSpecialists").size() == ExternalWorkerBinding.profiles(behavior).size()
            && java.util.stream.StreamSupport.stream(actual.path("externalSpecialists").spliterator(), false)
                .map(JsonNode::textValue).collect(java.util.stream.Collectors.toSet()).equals(ExternalWorkerBinding.profiles(behavior).stream()
                .map(p -> p.path("id").asText()).collect(java.util.stream.Collectors.toSet()))
            && hash != null && !hash.isBlank() && hash.equals(actual.path("contentHash").textValue());
    }

    static boolean backgroundTaskMatches(JsonNode status) {
        return WorkflowAssistanceCompiler.APPLICATION_TASK.equals(status.path("entryPoint").textValue())
            && status.path("ready").booleanValue() && status.path("autonomousEnabled").booleanValue()
            && "BRAIN_CHAT_DATABASE".equals(status.path("checkpointStore").textValue());
    }

    private Set<String> workflowNativeActionNames(JsonNode behaviorConfig) {
        if (!WorkflowAssistanceCompiler.enabled(behaviorConfig)) return Set.of();
        JsonNode config = behaviorConfig.path(WorkflowAssistanceCompiler.FIELD);
        JsonNode bundle = config.path("compiled");
        new WorkflowAssistanceCompiler(objectMapper).verifyCompiled(bundle, config.path("contentHash").asText());
        if (ExternalWorkerBinding.enabled(behaviorConfig)) return Set.of(ExternalWorkerBinding.PROPOSAL);
        for (JsonNode profile : bundle.path("profiles")) {
            if (!textSet(profile.path("requiredScopes")).contains("configuration:author")) continue;
            for (String action : textSet(profile.path("allowedActions"))) {
                if (!AuthoringNativeCapabilities.READS.contains(action) && !AuthoringNativeCapabilities.WRITES.contains(action)) continue;
                // The runtime contributor installs the whole native catalogue; published profiles separately constrain tool visibility.
                Set<String> names = new LinkedHashSet<>(AuthoringNativeCapabilities.READS);
                names.addAll(AuthoringNativeCapabilities.WRITES);
                return Set.copyOf(names);
            }
        }
        return Set.of();
    }

    static Set<String> serverOwnedRuntimeActionNames(JsonNode behaviorConfig) {
        if (behaviorConfig == null) {
            return Set.of();
        }
        Set<String> actions = new LinkedHashSet<>();
        if (SpecialistAssistanceCompiler.enabled(behaviorConfig)) {
            actions.add(SpecialistAssistanceCompiler.ACTION);
        }
        JsonNode actionBinding = behaviorConfig.path("conversationHandover").path("actionBinding");
        if ("SERVER_OWNED_RUNTIME_ACTION".equals(actionBinding.path("implementation").asText(""))) {
            String actionId = actionBinding.path("actionId").asText("").trim();
            if (!actionId.isEmpty()) actions.add(actionId);
        }
        return Set.copyOf(actions);
    }

    static boolean hasExternalDocumentDataset(JsonNode marketplaceDatasetConfig) {
        if (marketplaceDatasetConfig == null || !marketplaceDatasetConfig.path("datasets").isArray()) {
            return false;
        }
        for (JsonNode dataset : marketplaceDatasetConfig.path("datasets")) {
            if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText(""))) {
                return true;
            }
        }
        return false;
    }

    static boolean documentIngestionOwnsVectorization(JsonNode marketplaceDatasetConfig,
                                                      DeploymentVectorizationVerificationSummary summary) {
        if (!hasExternalDocumentDataset(marketplaceDatasetConfig)
            || summary == null
            || !summary.planPresent()
            || summary.plan() == null
            || summary.sourceConnectionPresent()
            || summary.sourceConnection() != null
            || summary.runnerRequired()
            || !"ACTIVE".equalsIgnoreCase(summary.plan().status())
            || summary.plan().runnerMode() == null
            || summary.plan().runnerMode().isBlank()
            || summary.entityScope() == null
            || summary.entityScope().isEmpty()) {
            return false;
        }
        return summary.entityScope().stream()
            .allMatch(entityType -> entityType != null && "document".equalsIgnoreCase(entityType.trim()));
    }

    private boolean runtimePromptConfigMatchesExpected(JsonProbeResult probe,
                                                       VerificationExpectations expectations) {
        return probe.success()
            && probe.body() != null
            && probe.body().path("success").asBoolean(false)
            && expectations.artifacts().promptArtifactUrl().equals(probe.body().path("promptConfigLocation").asText(""));
    }

    private boolean runtimeKnowledgeSourcesMatchExpected(JsonProbeResult probe,
                                                         VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            return false;
        }
        JsonNode marketplaceSupport = probe.body().path("marketplaceSupport");
        return probe.body().path("success").asBoolean(false)
            && blankToFallback(expectations.artifacts().knowledgeSourceArtifactUrl(), "").equals(probe.body().path("knowledgeSourceConfigLocation").asText(""))
            && expectations.expectedKnowledgeSourceContractVersion().equals(marketplaceSupport.path("knowledgeSourceContractVersion").asText(""))
            && probe.body().path("knowledgeSourcesCount").asInt(-1) == expectations.expectedKnowledgeSourceIds().size()
            && textSet(probe.body().path("knowledgeSourceIds")).equals(expectations.expectedKnowledgeSourceIds())
            && textSet(probe.body().path("knowledgeSourceTypes")).equals(expectations.expectedKnowledgeSourceTypes())
            && textSet(probe.body().path("knowledgeSourceAdapterTypes")).equals(expectations.expectedKnowledgeSourceAdapterTypes())
            && textMap(probe.body().path("knowledgeSourceEntityTypesById"))
                .entrySet()
                .containsAll(expectations.expectedKnowledgeSourceEntityTypesById().entrySet());
    }

    private boolean runtimeKnowledgeSourceRoutingReady(JsonProbeResult probe,
                                                       VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            return false;
        }
        Map<String, String> expected = expectations.expectedKnowledgeSourceEntityTypesById();
        if (expected.isEmpty()) {
            return true;
        }
        JsonNode sources = probe.body().path("searchSourceDiagnostics").path("sources");
        if (!sources.isArray()) {
            return false;
        }
        Map<String, JsonNode> diagnosticsById = new LinkedHashMap<>();
        for (JsonNode source : sources) {
            String sourceId = source.path("sourceId").asText("").trim();
            if (hasText(sourceId)) {
                diagnosticsById.put(sourceId, source);
            }
        }
        return expected.entrySet().stream().allMatch(entry -> {
            JsonNode diagnostic = diagnosticsById.get(entry.getKey());
            return diagnostic != null
                && diagnostic.path("enabled").asBoolean(false)
                && entry.getValue().equals(diagnostic.path("entityType").asText(""))
                && "READY".equalsIgnoreCase(diagnostic.path("healthStatus").asText(""));
        });
    }

    private void validateMarketplaceDatasetSync(ArrayNode checks,
                                                DeploymentEntity deployment,
                                                DeploymentReleaseEntity release,
                                                VerificationExpectations expectations) {
        if (marketplaceDatasetHandleRepository == null || marketplaceDatasetSyncRunRepository == null) {
            addSkippedCheck(
                checks,
                "marketplace_dataset_sync_matches_expected",
                "Marketplace dataset sync verification is unavailable in this verification context."
            );
            return;
        }
        if (expectations.expectedMarketplaceDatasetIds().isEmpty()) {
            addSkippedCheck(
                checks,
                "marketplace_dataset_sync_matches_expected",
                "No marketplace datasets are expected for this release."
            );
            return;
        }

        List<MarketplaceDatasetHandleEntity> handles = marketplaceDatasetHandleRepository.findByDeploymentIdOrderByUpdatedAtDesc(deployment.getId());
        Map<String, MarketplaceDatasetSyncRunEntity> latestRunsByHandleId = new LinkedHashMap<>();
        marketplaceDatasetSyncRunRepository.findByReleaseIdOrderByCreatedAtAsc(release.getId())
            .forEach(run -> latestRunsByHandleId.put(run.getDatasetHandleId(), run));

        ObjectNode details = objectMapper.createObjectNode();
        details.put("expectedMarketplaceDatasetContractVersion", expectations.expectedMarketplaceDatasetContractVersion());
        details.put("actualMarketplaceDatasetContractVersion", expectations.marketplaceDatasetConfig().path("contractVersion").asText(""));
        details.set("expectedDatasetIds", toArrayNode(expectations.expectedMarketplaceDatasetIds()));
        details.set("expectedHandleRefs", toArrayNode(expectations.expectedMarketplaceDatasetHandleRefs()));
        details.set("expectedDatasetHashes", toArrayNode(expectations.expectedMarketplaceDatasetHashes()));

        ArrayNode actualDatasets = objectMapper.createArrayNode();
        boolean passed = true;
        for (JsonNode dataset : expectations.marketplaceDatasetConfig().path("datasets")) {
            String expectedDatasetId = trimToNull(dataset.path("datasetId").asText(""));
            String expectedHandleRef = trimToNull(dataset.path("handleRef").asText(""));
            String expectedDatasetHash = trimToNull(dataset.path("datasetHash").asText(""));

            ObjectNode actual = objectMapper.createObjectNode();
            actual.put("datasetId", blankToFallback(expectedDatasetId, ""));
            actual.put("handleRef", blankToFallback(expectedHandleRef, ""));
            actual.put("expectedDatasetHash", blankToFallback(expectedDatasetHash, ""));

            MarketplaceDatasetHandleEntity handle = handles.stream()
                .filter(item -> expectedHandleRef != null && expectedHandleRef.equals(item.getHandleRef()))
                .findFirst()
                .orElse(null);
            if (handle == null) {
                actual.put("status", "MISSING");
                actualDatasets.add(actual);
                passed = false;
                continue;
            }

            actual.put("actualDatasetHash", blankToFallback(handle.getDatasetHash(), ""));
            actual.put("status", blankToFallback(handle.getStatus(), ""));
            actual.put("lastSyncAt", handle.getLastSyncAt() != null ? handle.getLastSyncAt().toString() : null);
            MarketplaceDatasetSyncRunEntity run = latestRunsByHandleId.get(handle.getId());
            if (run != null) {
                actual.put("releaseRunStatus", blankToFallback(run.getStatus(), ""));
                actual.put("releaseRunDocumentCount", run.getDocumentCount() == null ? -1 : run.getDocumentCount());
                actual.put("releaseRunError", blankToFallback(run.getErrorMessage(), ""));
            } else {
                actual.put("releaseRunStatus", "MISSING");
            }
            actualDatasets.add(actual);

            boolean runPassed = run != null
                && ("PASSED".equalsIgnoreCase(run.getStatus()) || "SKIPPED".equalsIgnoreCase(run.getStatus()));
            boolean documentCountValid = run != null
                && ("SKIPPED".equalsIgnoreCase(run.getStatus())
                    || (run.getDocumentCount() != null && run.getDocumentCount() > 0));
            passed = passed
                && "READY".equalsIgnoreCase(handle.getStatus())
                && expectedDatasetHash != null
                && expectedDatasetHash.equals(handle.getDatasetHash())
                && runPassed
                && documentCountValid;
        }
        details.set("actualDatasets", actualDatasets);

        addCheck(
            checks,
            "marketplace_dataset_sync_matches_expected",
            passed ? "PASSED" : "FAILED",
            passed
                ? "Marketplace DATA plugin datasets were synchronized and are ready for this release."
                : "Marketplace DATA plugin datasets are missing, stale, or unsynchronized for this release.",
            details
        );
    }

    private boolean runtimeShellConfigMatchesExpected(JsonProbeResult probe,
                                                      VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            return false;
        }
        JsonNode marketplaceSupport = probe.body().path("marketplaceSupport");
        return probe.body().path("success").asBoolean(false)
            && blankToFallback(expectations.artifacts().shellArtifactUrl(), "").equals(probe.body().path("shellConfigLocation").asText(""))
            && expectations.expectedShellContractVersion().equals(marketplaceSupport.path("shellConfigContractVersion").asText(""))
            && probe.body().path("shellModulesCount").asInt(-1) == expectations.expectedShellModuleIds().size()
            && textSet(probe.body().path("shellModuleIds")).equals(expectations.expectedShellModuleIds())
            && probe.body().path("shellCardsCount").asInt(-1) == expectations.expectedShellCardIds().size()
            && textSet(probe.body().path("shellCardIds")).equals(expectations.expectedShellCardIds())
            && probe.body().path("shellStarterPromptsCount").asInt(-1) == expectations.expectedShellStarterPromptsCount()
            && probe.body().path("shellGreetingConfigured").asBoolean(false) == expectations.expectedShellGreetingConfigured();
    }

    private boolean runtimeInferenceProfileMatchesExpected(JsonProbeResult probe,
                                                           VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            return false;
        }
        JsonNode inferenceProfile = probe.body().path("inferenceProfile");
        JsonNode marketplaceSupport = probe.body().path("marketplaceSupport");
        return probe.body().path("success").asBoolean(false)
            && "INFERENCE_PROFILE_RUNTIME_V1".equals(marketplaceSupport.path("inferenceProfileContractVersion").asText(""))
            && expectations.expectedLlmProvider().equals(trimToEmpty(inferenceProfile.path("llmProvider").asText(null)))
            && expectations.expectedEmbeddingProvider().equals(trimToEmpty(inferenceProfile.path("embeddingProvider").asText(null)))
            && expectations.expectedOrchestrationProvider().equals(trimToEmpty(inferenceProfile.path("orchestrationProvider").asText(null)))
            && expectations.expectedOrchestrationModel().equals(trimToEmpty(inferenceProfile.path("orchestrationModel").asText(null)))
            && expectations.expectedOrchestrationEndpointProfile().equals(trimToEmpty(inferenceProfile.path("orchestrationEndpointProfile").asText(null)))
            && expectations.expectedOrchestrationManagedServiceRef().equals(trimToEmpty(inferenceProfile.path("orchestrationManagedServiceRef").asText(null)))
            && expectations.expectedGenerationProvider().equals(trimToEmpty(inferenceProfile.path("generationProvider").asText(null)))
            && expectations.expectedGenerationModel().equals(trimToEmpty(inferenceProfile.path("generationModel").asText(null)))
            && expectations.expectedGenerationEndpointProfile().equals(trimToEmpty(inferenceProfile.path("generationEndpointProfile").asText(null)))
            && expectations.expectedGenerationManagedServiceRef().equals(trimToEmpty(inferenceProfile.path("generationManagedServiceRef").asText(null)))
            && expectations.expectedEmbeddingEndpointProfile().equals(trimToEmpty(inferenceProfile.path("embeddingEndpointProfile").asText(null)))
            && expectations.expectedEmbeddingManagedServiceRef().equals(trimToEmpty(inferenceProfile.path("embeddingManagedServiceRef").asText(null)))
            && expectations.expectedEmbeddingServiceMode().equals(trimToEmpty(inferenceProfile.path("embeddingServiceMode").asText(null)));
    }

    private boolean connectorOverviewMatchesExpected(JsonProbeResult probe,
                                                     VerificationExpectations expectations) {
        if (!probe.success() || probe.body() == null) {
            return false;
        }
        JsonNode runtimeProxy = probe.body().path("runtimeProxy");
        JsonNode connector = probe.body().path("connector");
        boolean apiKeyConfigured = connector.path("inboundAuth").path("apiKey").path("valueConfigured").asBoolean(false);
        boolean runtimeProxyEnabled = runtimeProxy.path("enabled").asBoolean(false);
        String runtimeProxyBaseUrl = runtimeProxy.path("baseUrl").asText("");
        ConnectorPlacement expected = ConnectorPlacement.from(expectations.providerConfig());
        return probe.body().path("success").asBoolean(false)
            && expected.name().equals(runtimeProxy.path("placement").asText("SEPARATE"))
            && (expected != ConnectorPlacement.EMBEDDED || ConnectorPlacement.ORIGIN.equals(runtimeProxyBaseUrl))
            && expectations.artifacts().routingArtifactUrl().equals(probe.body().path("routingConfigLocation").asText(""))
            && runtimeProxyEnabled == expectations.expectedRuntimeProxyEnabled()
            && (!expectations.expectedRuntimeProxyEnabled() || hasText(runtimeProxyBaseUrl))
            && probe.body().path("actionsCount").asInt(-1) == expectations.expectedRoutingActions().size()
            && apiKeyConfigured == !expectations.routingConfig().path("connector").path("inbound-auth").path("allow-unauthenticated").asBoolean(false);
    }

    private Set<String> expectedActionNamesWithPresentationHints(JsonNode actions) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            if (!hasText(actionName)) {
                continue;
            }
            String configuredHint = action.path("resultPresentationHint").asText("").trim();
            String accessMode = action.path("accessMode").asText("").trim();
            boolean nonDefaultConfiguredHint = hasText(configuredHint) && !"DEFAULT".equalsIgnoreCase(configuredHint);
            boolean inferredWriteOnlyStatus = !hasText(configuredHint) && "WRITE_ONLY".equalsIgnoreCase(accessMode);
            if (nonDefaultConfiguredHint || inferredWriteOnlyStatus) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private Set<String> expectedActionNamesWithTextField(JsonNode actions, String field) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            if (hasText(actionName) && hasText(action.path(field).asText("").trim())) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private Set<String> expectedActionNamesWithObjectField(JsonNode actions, String field) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            if (hasText(actionName) && action.path(field).isObject() && action.path(field).size() > 0) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private Set<String> expectedActionNamesWithArrayField(JsonNode actions, String field) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            if (hasText(actionName) && action.path(field).isArray() && !action.path(field).isEmpty()) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private int expectedPostActionWebhookPoliciesCount(JsonNode actions) {
        if (!actions.isArray()) {
            return 0;
        }
        int count = 0;
        for (JsonNode action : actions) {
            JsonNode postPolicies = action.path("postPolicies");
            if (postPolicies.isArray()) {
                count += postPolicies.size();
            }
        }
        return count;
    }

    private Set<String> actionNamesWithNonDefaultPresentationHints(JsonNode actions) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            String hint = action.path("resultPresentationHint").asText("").trim();
            if (hasText(actionName) && hasText(hint) && !"DEFAULT".equalsIgnoreCase(hint)) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private Set<String> actionNamesWithTextField(JsonNode actions, String field) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            if (hasText(actionName) && hasText(action.path(field).asText("").trim())) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private Set<String> actionNamesWithObjectField(JsonNode actions, String field) {
        if (!actions.isArray()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode action : actions) {
            String actionName = action.path("name").asText("").trim();
            if (hasText(actionName) && action.path(field).isObject() && action.path(field).size() > 0) {
                names.add(actionName);
            }
        }
        return Set.copyOf(names);
    }

    private boolean isRetryableJsonProbeException(Exception ex) {
        return ex instanceof HttpTimeoutException;
    }

    private ArtifactProbeResult probeArtifact(String url) {
        if (!hasText(url)) {
            return ArtifactProbeResult.failure("Artifact URL is missing.");
        }

        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception ex) {
            return ArtifactProbeResult.failure("Artifact URL is invalid: " + ex.getMessage());
        }

        long startedAt = System.nanoTime();
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(verificationProperties.timeout())
            .header("Accept", "*/*")
            .GET()
            .build();

        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
            return new ArtifactProbeResult(uri, response.statusCode(), durationMs, null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ArtifactProbeResult.failure(uri, "Artifact probe was interrupted.");
        } catch (Exception ex) {
            return ArtifactProbeResult.failure(uri, ex.getClass().getSimpleName() + ": " + ex.getMessage());
        }
    }

    private void addProbeCheck(ArrayNode checks,
                               String name,
                               String label,
                               JsonProbeResult probe) {
        ObjectNode details = objectMapper.createObjectNode();
        if (probe.uri() != null) {
            details.put("url", probe.uri().toString());
        }
        if (probe.httpStatus() != null) {
            details.put("httpStatus", probe.httpStatus());
        }
        if (probe.durationMs() != null) {
            details.put("durationMs", probe.durationMs());
        }
        if (probe.parseError() != null) {
            details.put("parseError", probe.parseError());
        }
        if (probe.errorMessage() != null) {
            details.put("error", probe.errorMessage());
        }
        if (probe.rawBody() != null && !probe.rawBody().isBlank()) {
            details.put("bodySnippet", abbreviate(probe.rawBody()));
        }
        addCheck(
            checks,
            name,
            probe.success() ? "PASSED" : "FAILED",
            probe.success()
                ? label + " responded with JSON successfully."
                : label + " probe failed.",
            details
        );
    }

    private void addHttpProbe(ArrayNode checks,
                              String name,
                              String baseUrl,
                              String path,
                              String label) {
        if (!hasText(baseUrl)) {
            addCheck(checks, name, "FAILED", label + " base URL is missing; cannot run live probe.", null);
            return;
        }

        URI uri;
        try {
            uri = buildProbeUri(baseUrl, path);
        } catch (IllegalArgumentException ex) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("baseUrl", baseUrl);
            details.put("path", path);
            addCheck(checks, name, "FAILED", label + " health URI is invalid: " + ex.getMessage(), details);
            return;
        }

        long startedAt = System.nanoTime();
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(verificationProperties.timeout())
            .GET()
            .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
            ObjectNode details = objectMapper.createObjectNode();
            details.put("url", uri.toString());
            details.put("httpStatus", response.statusCode());
            details.put("durationMs", durationMs);

            boolean healthy = isHealthyResponse(response, details);
            addCheck(
                checks,
                name,
                healthy ? "PASSED" : "FAILED",
                healthy
                    ? label + " health endpoint responded successfully."
                    : label + " health endpoint did not report a healthy state.",
                details
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            ObjectNode details = objectMapper.createObjectNode();
            details.put("url", uri.toString());
            addCheck(checks, name, "FAILED", label + " health probe was interrupted.", details);
        } catch (Exception ex) {
            ObjectNode details = objectMapper.createObjectNode();
            details.put("url", uri.toString());
            details.put("error", ex.getClass().getSimpleName());
            addCheck(checks, name, "FAILED", label + " health probe failed: " + ex.getMessage(), details);
        }
    }

    private boolean isHealthyResponse(HttpResponse<String> response, ObjectNode details) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return false;
        }

        String body = response.body();
        if (!hasText(body)) {
            return true;
        }

        try {
            JsonNode payload = objectMapper.readTree(body);
            JsonNode status = payload.path("status");
            if (status.isTextual()) {
                details.put("bodyStatus", status.asText());
                return "UP".equalsIgnoreCase(status.asText());
            }
        } catch (Exception ex) {
            details.put("bodySnippet", abbreviate(body));
        }

        return true;
    }

    private URI buildProbeUri(String baseUrl, String path) {
        String normalizedBaseUrl = baseUrl.endsWith("/")
            ? baseUrl.substring(0, baseUrl.length() - 1)
            : baseUrl;
        String normalizedPath = path.startsWith("/") ? path : "/" + path;
        return URI.create(normalizedBaseUrl + normalizedPath);
    }

    private JsonNode readJson(String value) {
        try {
            return value == null || value.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse deployment version config JSON.", ex);
        }
    }

    private Set<String> textSet(JsonNode node) {
        Set<String> values = new LinkedHashSet<>();
        if (node == null || node.isMissingNode()) {
            return values;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                String value = item.asText("").trim();
                if (hasText(value)) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    private Set<String> textSet(JsonNode node, String field) {
        Set<String> values = new LinkedHashSet<>();
        if (node == null || node.isMissingNode() || !node.isArray()) {
            return values;
        }
        for (JsonNode item : node) {
            String value = item.path(field).asText("").trim();
            if (hasText(value)) {
                values.add(value);
            }
        }
        return values;
    }

    private Set<String> knowledgeSourceTypes(JsonNode sources) {
        Set<String> values = new LinkedHashSet<>();
        if (sources == null || !sources.isArray()) {
            return values;
        }
        for (JsonNode source : sources) {
            String value = source.path("type").asText("").trim();
            if (!hasText(value)) {
                value = source.path("sourceType").asText("").trim();
            }
            if (!hasText(value)) {
                value = source.path("adapterType").asText("").trim();
            }
            if (hasText(value)) {
                values.add(value);
            }
        }
        return values;
    }

    private Map<String, String> activeKnowledgeSourceEntityTypesById(JsonNode sources) {
        Map<String, String> values = new LinkedHashMap<>();
        if (sources == null || !sources.isArray()) {
            return values;
        }
        for (JsonNode source : sources) {
            if (source.path("enabled").isBoolean() && !source.path("enabled").asBoolean()) {
                continue;
            }
            String sourceId = source.path("id").asText("").trim();
            String entityType = source.path("entityType").asText("").trim();
            if (hasText(sourceId) && hasText(entityType)) {
                values.put(sourceId, entityType);
            }
        }
        return Map.copyOf(values);
    }

    private Map<String, String> textMap(JsonNode node) {
        Map<String, String> values = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return values;
        }
        node.fields().forEachRemaining(entry -> {
            String value = entry.getValue().asText("").trim();
            if (hasText(entry.getKey()) && hasText(value)) {
                values.put(entry.getKey().trim(), value);
            }
        });
        return values;
    }

    private Set<String> fieldNames(JsonNode node) {
        Set<String> values = new LinkedHashSet<>();
        if (node == null || !node.isObject()) {
            return values;
        }
        node.fieldNames().forEachRemaining(values::add);
        return values;
    }

    private Set<String> csvSet(String value) {
        Set<String> values = new LinkedHashSet<>();
        if (!hasText(value)) {
            return values;
        }
        for (String item : value.split(",")) {
            String trimmed = item == null ? "" : item.trim();
            if (hasText(trimmed)) {
                values.add(trimmed);
            }
        }
        return values;
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean optionalExpectedValueMatches(String expected, String actual) {
        return !hasText(expected) || expected.trim().equals(trimToEmpty(actual));
    }

    private ArrayNode toArrayNode(Set<String> values) {
        ArrayNode arrayNode = objectMapper.createArrayNode();
        values.forEach(arrayNode::add);
        return arrayNode;
    }

    private void addBooleanCheck(ArrayNode checks, String name, boolean passed, String message) {
        addCheck(checks, name, passed ? "PASSED" : "FAILED", message, null);
    }

    private void addSkippedCheck(ArrayNode checks, String name, String message) {
        addCheck(checks, name, "SKIPPED", message, null);
    }

    private void addDependentCheckSkipped(ArrayNode checks, String name, String message) {
        addCheck(checks, name, "SKIPPED", message, null);
    }

    private void addCheck(ArrayNode checks,
                          String name,
                          String status,
                          String message,
                          ObjectNode details) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("name", name);
        node.put("status", status);
        node.put("message", message);
        if (details != null && !details.isEmpty()) {
            node.set("details", details);
        }
        checks.add(node);
    }

    private String buildSummaryMessage(int passed, int warning, int failed, int skipped) {
        StringBuilder summary = new StringBuilder();
        summary.append(passed).append(" passed");
        if (warning > 0) {
            summary.append(", ").append(warning).append(" warning");
            if (warning != 1) {
                summary.append("s");
            }
        }
        summary.append(", ").append(failed).append(" failed, ").append(skipped).append(" skipped");
        return summary.toString();
    }

    private String normalizeVerificationStatus(String status) {
        if (!hasText(status)) {
            return "FAILED";
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "PASSED", "FAILED", "WARNING", "SKIPPED" -> normalized;
            default -> "FAILED";
        };
    }

    private String resolveProviderSecretName(String llmProvider) {
        return ManagedDeploymentProfileCatalog.secretNameForLlmProvider(llmProvider);
    }

    private String resolveEmbeddingSecretName(String embeddingProvider) {
        return ManagedDeploymentProfileCatalog.secretNameForEmbeddingProvider(embeddingProvider);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private boolean sleepQuietly(Duration duration) {
        try {
            Thread.sleep(Math.max(duration.toMillis(), 1L));
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private String blankToFallback(String value, String fallback) {
        return hasText(value) ? value.trim() : fallback;
    }

    private String trimToNull(String value) {
        return hasText(value) ? value.trim() : null;
    }

    private String abbreviate(String value) {
        if (!hasText(value)) {
            return "";
        }
        return value.length() <= 240 ? value : value.substring(0, 237) + "...";
    }

    private String generateId(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private JsonNode parsePrivateAssertionPayload(String authorizationHeader) throws Exception {
        if (!hasText(authorizationHeader) || !authorizationHeader.startsWith("Bearer rpa1.")) {
            throw new IllegalArgumentException("Runtime private assertion header is missing or malformed.");
        }
        String token = authorizationHeader.substring("Bearer ".length());
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("Runtime private assertion payload is malformed.");
        }
        byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
        return objectMapper.readTree(payload);
    }

    private record JsonProbeResult(
        URI uri,
        Integer httpStatus,
        Long durationMs,
        JsonNode body,
        String rawBody,
        String parseError,
        String errorMessage,
        HttpHeaders headers
    ) {
        private static JsonProbeResult failure(String message) {
            return new JsonProbeResult(null, null, null, null, null, null, message, HttpHeaders.of(Map.of(), (a, b) -> true));
        }

        private static JsonProbeResult failure(URI uri, String message) {
            return new JsonProbeResult(uri, null, null, null, null, null, message, HttpHeaders.of(Map.of(), (a, b) -> true));
        }

        private boolean success() {
            return errorMessage == null
                && parseError == null
                && httpStatus != null
                && httpStatus >= 200
                && httpStatus < 300
                && body != null
                && !body.isMissingNode();
        }
    }

    private record SettledOverviewProbes(
        JsonProbeResult runtimeOverview,
        JsonProbeResult connectorOverview
    ) {
    }

    private record ArtifactProbeResult(
        URI uri,
        Integer httpStatus,
        Long durationMs,
        String errorMessage
    ) {
        private static ArtifactProbeResult failure(String message) {
            return new ArtifactProbeResult(null, null, null, message);
        }

        private static ArtifactProbeResult failure(URI uri, String message) {
            return new ArtifactProbeResult(uri, null, null, message);
        }

        private boolean success() {
            return errorMessage == null
                && httpStatus != null
                && httpStatus >= 200
                && httpStatus < 300;
        }
    }

    private record VerificationExpectations(
        DeploymentArtifactBundleSummary artifacts,
        JsonNode actionsConfig,
        JsonNode entityConfig,
        JsonNode routingConfig,
        JsonNode providerConfig,
        JsonNode knowledgeSourceConfig,
        JsonNode shellConfig,
        JsonNode marketplaceDatasetConfig,
        JsonNode securityConfig,
        JsonNode behaviorConfig,
        Set<String> expectedActionNames,
        Set<String> expectedConfirmationInterceptorNames,
        Set<String> expectedEntityTypes,
        String expectedDeploymentVersionId,
        String expectedDeploymentBehaviorType,
        String expectedDeploymentBehaviorSchemaVersion,
        String expectedDeploymentBehaviorContractVersion,
        String expectedDeploymentCompositionHash,
        boolean expectedSpecialistChainsEnabled,
        Set<String> expectedRuntimeMigrationIds,
        String expectedRuntimeCapabilityManifestHash,
        String expectedProductSourceCommit,
        String expectedAiFabricFrameworkVersion,
        String expectedEntityConfigContractVersion,
        String expectedEntityConfigHash,
        Set<String> expectedRoutingActions,
        String expectedKnowledgeSourceContractVersion,
        Set<String> expectedKnowledgeSourceIds,
        Set<String> expectedKnowledgeSourceTypes,
        Set<String> expectedKnowledgeSourceAdapterTypes,
        Map<String, String> expectedKnowledgeSourceEntityTypesById,
        String expectedMarketplaceDatasetContractVersion,
        Set<String> expectedMarketplaceDatasetIds,
        Set<String> expectedMarketplaceDatasetHandleRefs,
        Set<String> expectedMarketplaceDatasetHashes,
        String expectedShellContractVersion,
        Set<String> expectedShellModuleIds,
        Set<String> expectedShellCardIds,
        int expectedShellStarterPromptsCount,
        boolean expectedShellGreetingConfigured,
        Set<String> expectedActionNamesWithPresentationHints,
        Set<String> expectedActionNamesWithBuiltInModuleMappings,
        Set<String> expectedActionNamesWithBuiltInCardMappings,
        Set<String> expectedActionNamesWithProvenance,
        Set<String> expectedActionNamesWithPostActionWebhookPolicies,
        Set<String> expectedWebhookTargetIds,
        int expectedPostActionWebhookPoliciesCount,
        String expectedLlmProvider,
        String expectedEmbeddingProvider,
        String expectedOrchestrationProvider,
        String expectedOrchestrationModel,
        String expectedOrchestrationEndpointProfile,
        String expectedOrchestrationManagedServiceRef,
        String expectedGenerationProvider,
        String expectedGenerationModel,
        String expectedGenerationEndpointProfile,
        String expectedGenerationManagedServiceRef,
        String expectedEmbeddingEndpointProfile,
        String expectedEmbeddingManagedServiceRef,
        String expectedEmbeddingServiceMode,
        boolean expectedAuthzEnabled,
        boolean expectedRuntimeProxyEnabled,
        String expectedIngressMode,
        boolean expectedTrustedBackendConfigured,
        boolean expectedPrivateAssertionValidationConfigured,
        boolean expectedPublicTokenValidationConfigured,
        boolean expectedRejectConflictingRequestIdentity,
        boolean expectedRejectRequestIdentityWhenVerifiedContextPresent,
        Set<String> expectedPrivateAcceptedIssuers,
        Set<String> expectedPrivateAcceptedAudiences,
        String expectedPublicTokenIssuer,
        Set<String> expectedPublicAcceptedIssuers,
        Set<String> expectedPublicAcceptedAudiences,
        String expectedPublicDefaultAudience,
        boolean expectedPublicBootstrapEnabled
    ) {
    }
}
