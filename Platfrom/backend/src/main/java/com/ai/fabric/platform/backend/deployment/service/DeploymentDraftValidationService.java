package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.skills.ReviewedSkillCatalog;
import com.ai.fabric.platform.backend.deployment.skills.SkillBindings;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractIssue;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractService;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractValidation;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigValidationContext;
import com.ai.fabric.platform.backend.deployment.model.DraftValidationIssue;
import com.ai.fabric.platform.backend.deployment.model.DraftValidationResponse;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceAuthorityService;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler;
import com.ai.fabric.platform.backend.marketplace.service.PlatformManagedInferenceEndpointService;
import com.ai.fabric.platform.backend.marketplace.service.PlatformManagedInferenceServiceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class DeploymentDraftValidationService {
    @Autowired
    private ReviewedSkillCatalog skills;

    private static final Set<String> SUPPORTED_ACTION_ACCESS_MODES = Set.of("READ", "READ_WRITE", "WRITE_ONLY");
    private static final Set<String> SUPPORTED_CONFIRMATION_TYPES = Set.of("CONFIRMATION_POSITIVE", "CONFIRMATION_NEGATIVE");
    private static final Set<String> SUPPORTED_CONFIRMATION_DECISION_TYPES = Set.of("PROMPT_ACTION", "EXECUTE_ACTION", "REPLY");
    private static final Set<String> SUPPORTED_POST_POLICY_TYPES = Set.of("WEBHOOK");
    private static final Set<String> SUPPORTED_READ_ACTION_PLANNING_MODES = Set.of(
        "OFF", "SINGLE_PASS", "ITERATIVE"
    );
    private static final Set<String> SUPPORTED_READ_ACTION_RAG_COOPERATION_MODES = Set.of(
        "NONE", "RAG_IF_ACTIONS_INSUFFICIENT", "PARALLEL_ACTIONS_AND_RAG"
    );
    private static final Map<String, Set<String>> SUPPORTED_SEMANTIC_RECOVERY_VALUES = Map.of(
        "extractionFailure", Set.of("LLM_REPAIR_THEN_FAIL", "LLM_REPAIR_THEN_CLARIFY", "LLM_REPAIR_THEN_CONTEXT_ANSWER"),
        "missingTarget", Set.of("LLM_REPAIR_THEN_CLARIFY"),
        "missingVectorSpace", Set.of("LLM_REPAIR_THEN_CLARIFY", "BOUNDED_ALLOWED_FAN_OUT", "LLM_REPAIR_THEN_CONTEXT_ANSWER"),
        "invalidVectorSpace", Set.of("LLM_REPAIR_THEN_FAIL", "LLM_REPAIR_THEN_CLARIFY", "LLM_REPAIR_THEN_CONTEXT_ANSWER"),
        "unknownAction", Set.of("LLM_REPAIR_THEN_FAIL", "LLM_REPLAN_TO_INFORMATION"),
        "actionDomainMismatch", Set.of("DENY_AND_FAIL", "DENY_AND_LLM_REPLAN", "DENY_AND_ALLOWED_RAG"),
        "advancedNoEvidence", Set.of("RETURN_NO_EVIDENCE", "BOUNDED_ALLOWED_SPACE_RECOVERY")
    );
    private static final Pattern SAFE_ONCE_PARAM = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern SAFE_SECRET_REF = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final Pattern CANONICAL_ENTITY_TYPE = Pattern.compile("[a-z0-9][a-z0-9._-]{0,127}");
    private static final Pattern TEMPLATE_PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");
    private static final Set<String> SUPPORTED_SHELL_MODULE_IDS = Set.of(
        "search",
        "ai-search",
        "product-catalog",
        "products",
        "cart",
        "orders",
        "purchase-orders",
        "policies",
        "docs",
        "reviews",
        "actions",
        "customer-account",
        "addresses",
        "support"
    );
    private static final Set<String> SUPPORTED_SHELL_CARD_IDS = Set.of(
        "product-list",
        "product-detail",
        "cart-summary",
        "order-status",
        "purchase-order-status",
        "policy-summary",
        "review-summary",
        "support-ticket-status",
        "address-summary",
        "pricing-summary"
    );

    private final ObjectMapper objectMapper;
    private final PlatformManagedInferenceEndpointService platformManagedInferenceEndpointService;
    private final PlatformManagedInferenceServiceService platformManagedInferenceServiceService;
    private final EntityConfigContractService entityConfigContractService;
    private final DeploymentBehaviorCatalogService deploymentBehaviorCatalogService;
    private final SpecialistAssistanceAuthorityService specialistAuthority;

    public DeploymentDraftValidationService(ObjectMapper objectMapper) {
        this(
            objectMapper,
            null,
            null,
            new EntityConfigContractService(objectMapper),
            new DeploymentBehaviorCatalogService(objectMapper)
        );
    }

    public DeploymentDraftValidationService(ObjectMapper objectMapper,
                                            PlatformManagedInferenceEndpointService platformManagedInferenceEndpointService) {
        this(
            objectMapper,
            platformManagedInferenceEndpointService,
            null,
            new EntityConfigContractService(objectMapper),
            new DeploymentBehaviorCatalogService(objectMapper)
        );
    }

    public DeploymentDraftValidationService(ObjectMapper objectMapper,
                                            PlatformManagedInferenceEndpointService platformManagedInferenceEndpointService,
                                            PlatformManagedInferenceServiceService platformManagedInferenceServiceService) {
        this(
            objectMapper,
            platformManagedInferenceEndpointService,
            platformManagedInferenceServiceService,
            new EntityConfigContractService(objectMapper),
            new DeploymentBehaviorCatalogService(objectMapper)
        );
    }

    public DeploymentDraftValidationService(ObjectMapper objectMapper,
                                            PlatformManagedInferenceEndpointService platformManagedInferenceEndpointService,
                                            PlatformManagedInferenceServiceService platformManagedInferenceServiceService,
                                            EntityConfigContractService entityConfigContractService,
                                            DeploymentBehaviorCatalogService deploymentBehaviorCatalogService) {
        this(objectMapper, platformManagedInferenceEndpointService, platformManagedInferenceServiceService,
            entityConfigContractService, deploymentBehaviorCatalogService, null);
    }

    @Autowired
    public DeploymentDraftValidationService(ObjectMapper objectMapper,
                                            PlatformManagedInferenceEndpointService platformManagedInferenceEndpointService,
                                            PlatformManagedInferenceServiceService platformManagedInferenceServiceService,
                                            EntityConfigContractService entityConfigContractService,
                                            DeploymentBehaviorCatalogService deploymentBehaviorCatalogService,
                                            SpecialistAssistanceAuthorityService specialistAuthority) {
        this.objectMapper = objectMapper;
        this.platformManagedInferenceEndpointService = platformManagedInferenceEndpointService;
        this.platformManagedInferenceServiceService = platformManagedInferenceServiceService;
        this.entityConfigContractService = entityConfigContractService;
        this.deploymentBehaviorCatalogService = deploymentBehaviorCatalogService;
        this.specialistAuthority = specialistAuthority;
    }

    public DraftValidationResponse validate(DeploymentDraftEntity draft) {
        return validate(draft, null);
    }

    public DraftValidationResponse validate(DeploymentDraftEntity draft, String expectedBehaviorType) {
        try {
            JsonNode actionsNode = objectMapper.readTree(draft.getActionsConfigJson());
            JsonNode entityNode = objectMapper.readTree(draft.getEntityConfigJson());
            JsonNode routingNode = objectMapper.readTree(draft.getRoutingConfigJson());
            JsonNode providerNode = objectMapper.readTree(draft.getProviderConfigJson());
            JsonNode securityNode = objectMapper.readTree(draft.getSecurityConfigJson());
            JsonNode promptNode = objectMapper.readTree(draft.getPromptConfigJson());
            JsonNode knowledgeSourceNode = objectMapper.readTree(draft.getKnowledgeSourceConfigJson());
            JsonNode shellNode = objectMapper.readTree(draft.getShellConfigJson());
            JsonNode marketplaceDatasetNode = objectMapper.readTree(draft.getMarketplaceDatasetConfigJson());
            JsonNode behaviorNode = objectMapper.readTree(draft.getBehaviorConfigJson());

            List<DraftValidationIssue> issues = new ArrayList<>();
            ActionValidationSummary actionValidation = validateActions(actionsNode, issues);
            validateEntities(entityNode, providerNode, issues);
            validateRouting(routingNode, marketplaceDatasetNode, actionValidation, issues);
            validateProviders(providerNode, promptNode, issues);
            if (DeploymentConversationalAutonomyConfig.enabled(providerNode) && actionsNode.path("actions").isArray()) {
                for (var action : actionsNode.path("actions")) {
                    if (DeploymentConversationalAutonomyConfig.KNOWLEDGE_ACTION.equals(action.path("name").asText()))
                        issues.add(error("actions", "CONVERSATIONAL_AUTONOMY_ACTION_RESERVED", "$.actions",
                            "ai_search_knowledge is reserved for the runtime's authorized knowledge-search tool when autonomy is enabled."));
                }
            }
            validateEmbeddingDimensionsCompatibility(entityNode, providerNode, issues);
            validateSecurity(securityNode, issues);
            validateTargetAuthorizationConnection(securityNode, routingNode, issues);
            validatePrompts(promptNode, issues);
            validateKnowledgeSources(knowledgeSourceNode, providerNode, issues);
            validateShellConfig(shellNode, issues);
            validateMarketplaceDatasetConfig(marketplaceDatasetNode, providerNode, issues);
            validateKnowledgeSourceDatasetRefs(knowledgeSourceNode, marketplaceDatasetNode, issues);
            validateVectorKnowledgeSourceFilters(
                knowledgeSourceNode,
                entityNode,
                marketplaceDatasetNode,
                issues
            );
            boolean behaviorValid = validateBehavior(behaviorNode, expectedBehaviorType, issues);
            var selection = ReviewedSkillCatalog.Selection.EMPTY;
            try {
                SkillBindings.validateDraft(behaviorNode);
                if (SkillBindings.bound(behaviorNode)) {
                    if (skills == null) throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT, "The reviewed skill catalogue is unavailable.");
                    selection = skills.resolve(draft.getDeploymentId(), behaviorNode);
                }
            } catch (org.springframework.web.server.ResponseStatusException ex) {
                issues.add(error("behavior", "SKILL_BINDINGS_INVALID", "$.behaviorConfig.skillBindings", ex.getReason()));
            }
            if (SpecialistAssistanceCompiler.enabled(behaviorNode)) {
                try {
                    behaviorNode = new SpecialistAssistanceCompiler(objectMapper).compileBehavior(behaviorNode,
                        specialistAuthority == null ? null : specialistAuthority.resolve(draft.getDeploymentId(), actionsNode, knowledgeSourceNode));
                } catch (org.springframework.web.server.ResponseStatusException ex) {
                    issues.add(error("behavior", "SPECIALIST_ASSISTANCE_INVALID", "$.behaviorConfig.specialistAssistance", ex.getReason()));
                }
            }
            if (com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.enabled(behaviorNode)) {
                try {
                    selection.compileTasks(new com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler(objectMapper), behaviorNode,
                        specialistAuthority == null ? null : specialistAuthority.resolveTasks(draft.getDeploymentId(), actionsNode, knowledgeSourceNode));
                } catch (org.springframework.web.server.ResponseStatusException ex) {
                    issues.add(error("behavior", "MANAGED_TASKS_INVALID", "$.behaviorConfig.managedTasks", ex.getReason()));
                }
            }
            // Business chat uses installed action authority only, never the configuration assistant's native grants.
            if (behaviorValid && (WorkflowAssistanceCompiler.businessChat(behaviorNode) || WorkflowAssistanceCompiler.applicationTask(behaviorNode))) {
                try {
                    var authority = specialistAuthority == null ? null
                        : specialistAuthority.resolveTasks(draft.getDeploymentId(), actionsNode, knowledgeSourceNode);
                    new WorkflowAssistanceCompiler(objectMapper).compileBehavior(behaviorNode, authority, providerNode, actionsNode, routingNode);
                } catch (org.springframework.web.server.ResponseStatusException ex) {
                    issues.add(error("behavior", "WORKFLOW_ASSISTANCE_INVALID", "$.behaviorConfig.workflowAssistance", ex.getReason()));
                }
            }
            validateMarketplaceRequirements(behaviorNode, issues);

            int errorCount = countBySeverity(issues, "ERROR");
            int warningCount = countBySeverity(issues, "WARNING");

            return new DraftValidationResponse(
                draft.getId(),
                draft.getDeploymentId(),
                errorCount == 0,
                errorCount,
                warningCount,
                Instant.now(),
                List.copyOf(issues)
            );
        } catch (Exception ex) {
            List<DraftValidationIssue> issues = List.of(
                new DraftValidationIssue(
                    "ERROR",
                    "draft",
                    "DRAFT_PARSE_FAILED",
                    "$",
                    "Failed to parse draft configuration: " + ex.getMessage()
                )
            );
            return new DraftValidationResponse(
                draft.getId(),
                draft.getDeploymentId(),
                false,
                1,
                0,
                Instant.now(),
                issues
            );
        }
    }

    private void validateMarketplaceRequirements(JsonNode behaviorNode,
                                                 List<DraftValidationIssue> issues) {
        JsonNode requirements = behaviorNode == null
            ? null
            : behaviorNode.path("marketplaceRequirements");
        if (requirements == null || requirements.isMissingNode() || requirements.isNull()) {
            return;
        }
        JsonNode unresolved = requirements.path("unresolvedRequiredPluginRefs");
        if (!unresolved.isArray() || unresolved.isEmpty()) {
            return;
        }
        List<String> refs = new ArrayList<>();
        unresolved.forEach(node -> {
            String ref = node.asText("").trim();
            if (!ref.isEmpty()) {
                refs.add(ref);
            }
        });
        if (!refs.isEmpty()) {
            issues.add(error(
                "behavior",
                "MARKETPLACE_REQUIRED_PLUGIN_CONFIGURATION_REQUIRED",
                "$.behaviorConfig.marketplaceRequirements.unresolvedRequiredPluginRefs",
                "Configure and enable required Marketplace plugins before publication: " + String.join(", ", refs) + "."
            ));
        }
    }

    private boolean validateBehavior(JsonNode behaviorNode,
                                     String expectedBehaviorType,
                                     List<DraftValidationIssue> issues) {
        String behaviorType = expectedBehaviorType == null || expectedBehaviorType.isBlank()
            ? behaviorNode == null ? "" : behaviorNode.path("type").asText("")
            : expectedBehaviorType;
        DeploymentBehaviorCatalogService.Validation validation = deploymentBehaviorCatalogService.validate(
            behaviorNode,
            behaviorType
        );
        if (!validation.valid()) {
            issues.add(error(
                "behavior",
                validation.code(),
                "$.behaviorConfig",
                validation.message()
            ));
        }
        return validation.valid();
    }

    private ActionValidationSummary validateActions(JsonNode actionsNode, List<DraftValidationIssue> issues) {
        Set<String> actionNames = new HashSet<>();
        Set<String> actionsRequiringRoutes = new HashSet<>();
        Set<String> confirmableActionNames = new HashSet<>();
        Set<String> webhookTargetIds = validateWebhookTargets(actionsNode.path("webhookTargets"), issues);
        List<InlineActionRoute> inlineRoutes = new ArrayList<>();
        JsonNode actions = actionsNode.path("actions");
        if (!actions.isArray()) {
            issues.add(error("actions", "ACTIONS_ARRAY_REQUIRED", "$.actions", "actions must be an array."));
            return new ActionValidationSummary(actionNames, actionsRequiringRoutes, List.of(), webhookTargetIds);
        }

        if (actions.isEmpty()) {
            issues.add(warning("actions", "NO_ACTIONS_CONFIGURED", "$.actions", "No actions are currently configured."));
            return new ActionValidationSummary(actionNames, actionsRequiringRoutes, List.of(), webhookTargetIds);
        }

        for (int index = 0; index < actions.size(); index++) {
            JsonNode action = actions.get(index);
            String basePath = "$.actions[" + index + "]";
            if (!action.isObject()) {
                issues.add(error("actions", "ACTION_OBJECT_REQUIRED", basePath, "Each action entry must be an object."));
                continue;
            }

            String name = action.path("name").asText("").trim();
            if (name.isEmpty()) {
                issues.add(error("actions", "ACTION_NAME_REQUIRED", basePath + ".name", "Action name is required."));
            } else if (!actionNames.add(name)) {
                issues.add(error("actions", "DUPLICATE_ACTION_NAME", basePath + ".name", "Duplicate action name: " + name));
            }

            // Match the native catalog's required startup/execution enum without rewriting the draft.
            JsonNode accessMode = action.path("accessMode");
            if (accessMode.isMissingNode() || accessMode.isNull()
                || (accessMode.isTextual() && !StringUtils.hasText(accessMode.textValue().trim()))) {
                issues.add(error("actions", "ACTION_ACCESS_MODE_REQUIRED", basePath + ".accessMode",
                    "Action accessMode is required by the runtime contract; choose READ, READ_WRITE, or WRITE_ONLY."));
            } else if (!accessMode.isTextual()
                || !SUPPORTED_ACTION_ACCESS_MODES.contains(accessMode.textValue().trim().toUpperCase(Locale.ROOT))) {
                issues.add(error("actions", "ACTION_ACCESS_MODE_INVALID", basePath + ".accessMode",
                    "Action accessMode must be one of READ, READ_WRITE, or WRITE_ONLY for the runtime contract."));
            }

            JsonNode execution = action.path("execution");
            boolean mcpAction = "mcp-tool".equalsIgnoreCase(action.path("adapterType").asText())
                || "mcp-tool".equalsIgnoreCase(execution.path("adapterType").asText())
                || execution.path("mcp").isObject();
            if (!name.isEmpty() && !mcpAction) {
                actionsRequiringRoutes.add(name);
            }

            String description = action.path("description").asText("").trim();
            if (description.isEmpty()) {
                issues.add(warning("actions", "ACTION_DESCRIPTION_RECOMMENDED", basePath + ".description", "Action description should be provided."));
            }

            JsonNode requiredParameters = action.path("requiredParameters");
            if (!requiredParameters.isMissingNode() && !requiredParameters.isArray()) {
                issues.add(error("actions", "REQUIRED_PARAMETERS_ARRAY", basePath + ".requiredParameters", "requiredParameters must be an array of strings."));
            }

            JsonNode anonymousAllowed = action.path("anonymousAllowed");
            if (!anonymousAllowed.isMissingNode() && !anonymousAllowed.isBoolean()) {
                issues.add(error("actions", "ANONYMOUS_ALLOWED_BOOLEAN", basePath + ".anonymousAllowed", "anonymousAllowed must be a boolean."));
            }

            JsonNode route = action.path("route");
            if (!route.isMissingNode() && !route.isNull()) {
                if (!route.isObject()) {
                    issues.add(error("actions", "ACTION_ROUTE_OBJECT_REQUIRED", basePath + ".route", "route must be an object when provided."));
                } else if (!name.isEmpty()) {
                    inlineRoutes.add(new InlineActionRoute(name, route, basePath + ".route"));
                }
            }

            validatePostPolicies(action.path("postPolicies"), basePath, name, webhookTargetIds, issues);
            JsonNode facts = action.path("llmFacts");
            if (!facts.isMissingNode() && !facts.isNull()) {
                if (!facts.isObject()) {
                    issues.add(error("actions", "ACTION_EVIDENCE_CONFIG_INVALID", basePath + ".llmFacts",
                        "Evidence preparation must be an object. Omit it for automatic preparation."));
                } else if (facts.has("mode") && (!facts.path("mode").isTextual()
                    || !java.util.Set.of("AUTOMATIC", "SELECTED_FIELDS").contains(facts.path("mode").asText()))) {
                    // Mode selects the approved data exposure boundary; never silently widen an invalid selection.
                    issues.add(error("actions", "ACTION_EVIDENCE_MODE_INVALID", basePath + ".llmFacts.mode",
                        "Choose AUTOMATIC or SELECTED_FIELDS for evidence preparation."));
                } else if (("SELECTED_FIELDS".equals(facts.path("mode").asText()) || (!facts.has("mode") && !facts.isEmpty()))
                    && facts.path("copyFields").isEmpty() && facts.path("lists").isEmpty() && facts.path("objects").isEmpty()) {
                    issues.add(warning("actions", "ACTION_EVIDENCE_SELECTION_EMPTY", basePath + ".llmFacts",
                        "Selected-field evidence has no fields. Result data will not be supplied to answer generation."));
                }
            }

            if (action.path("requiresConfirmation").asBoolean(false) && !name.isEmpty()) {
                confirmableActionNames.add(name);
            }
        }

        validateConfirmationInterceptors(actionsNode.path("confirmationInterceptors"), actionNames, confirmableActionNames, issues);

        return new ActionValidationSummary(actionNames, actionsRequiringRoutes, List.copyOf(inlineRoutes), webhookTargetIds);
    }

    private Set<String> validateWebhookTargets(JsonNode webhookTargets, List<DraftValidationIssue> issues) {
        Set<String> ids = new HashSet<>();
        if (webhookTargets.isMissingNode() || webhookTargets.isNull()) {
            return ids;
        }
        if (!webhookTargets.isArray()) {
            issues.add(error("actions", "WEBHOOK_TARGETS_ARRAY_REQUIRED", "$.webhookTargets", "webhookTargets must be an array when provided."));
            return ids;
        }
        for (int index = 0; index < webhookTargets.size(); index++) {
            JsonNode target = webhookTargets.get(index);
            String basePath = "$.webhookTargets[" + index + "]";
            if (!target.isObject()) {
                issues.add(error("actions", "WEBHOOK_TARGET_OBJECT_REQUIRED", basePath, "Each webhook target entry must be an object."));
                continue;
            }

            String id = target.path("id").asText("").trim();
            if (id.isEmpty()) {
                issues.add(error("actions", "WEBHOOK_TARGET_ID_REQUIRED", basePath + ".id", "Webhook target id is required."));
            } else if (!ids.add(id)) {
                issues.add(error("actions", "DUPLICATE_WEBHOOK_TARGET_ID", basePath + ".id", "Duplicate webhook target id: " + id));
            }

            String urlSecretRef = target.path("urlSecretRef").asText("").trim();
            if (urlSecretRef.isEmpty()) {
                issues.add(error("actions", "WEBHOOK_TARGET_URL_SECRET_REF_REQUIRED", basePath + ".urlSecretRef", "Webhook target urlSecretRef is required."));
            } else if (!SAFE_SECRET_REF.matcher(urlSecretRef).matches()) {
                issues.add(error("actions", "WEBHOOK_TARGET_URL_SECRET_REF_INVALID", basePath + ".urlSecretRef", "Webhook target urlSecretRef must be an uppercase secret ref."));
            }

            String signingSecretRef = target.path("signingSecretRef").asText("").trim();
            if (!signingSecretRef.isEmpty() && !SAFE_SECRET_REF.matcher(signingSecretRef).matches()) {
                issues.add(error("actions", "WEBHOOK_TARGET_SIGNING_SECRET_REF_INVALID", basePath + ".signingSecretRef", "Webhook target signingSecretRef must be an uppercase secret ref."));
            }

            if (target.has("timeoutMs") && (!target.path("timeoutMs").canConvertToInt() || target.path("timeoutMs").asInt() <= 0)) {
                issues.add(error("actions", "WEBHOOK_TARGET_TIMEOUT_INVALID", basePath + ".timeoutMs", "Webhook target timeoutMs must be a positive integer."));
            }
            if (target.has("maxAttempts") && (!target.path("maxAttempts").canConvertToInt() || target.path("maxAttempts").asInt() <= 0)) {
                issues.add(error("actions", "WEBHOOK_TARGET_MAX_ATTEMPTS_INVALID", basePath + ".maxAttempts", "Webhook target maxAttempts must be a positive integer."));
            }
        }
        return ids;
    }

    private void validatePostPolicies(JsonNode postPolicies,
                                      String basePath,
                                      String actionName,
                                      Set<String> webhookTargetIds,
                                      List<DraftValidationIssue> issues) {
        if (postPolicies.isMissingNode() || postPolicies.isNull()) {
            return;
        }
        if (!postPolicies.isArray()) {
            issues.add(error("actions", "POST_POLICIES_ARRAY_REQUIRED", basePath + ".postPolicies", "postPolicies must be an array when provided."));
            return;
        }
        for (int index = 0; index < postPolicies.size(); index++) {
            JsonNode postPolicy = postPolicies.get(index);
            String policyPath = basePath + ".postPolicies[" + index + "]";
            if (!postPolicy.isObject()) {
                issues.add(error("actions", "POST_POLICY_OBJECT_REQUIRED", policyPath, "Each post policy must be an object."));
                continue;
            }
            String type = postPolicy.path("type").asText("").trim().toUpperCase(Locale.ROOT);
            if (!SUPPORTED_POST_POLICY_TYPES.contains(type)) {
                issues.add(error("actions", "POST_POLICY_TYPE_UNSUPPORTED", policyPath + ".type", "Unsupported post policy type."));
            }
            String targetRef = postPolicy.path("targetRef").asText("").trim();
            if (targetRef.isEmpty()) {
                issues.add(error("actions", "POST_POLICY_TARGET_REF_REQUIRED", policyPath + ".targetRef", "Webhook post policy targetRef is required."));
            } else if (!webhookTargetIds.contains(targetRef)) {
                issues.add(error(
                    "actions",
                    "POST_POLICY_TARGET_REF_UNKNOWN",
                    policyPath + ".targetRef",
                    "Webhook post policy references unknown target '" + targetRef + "'" + (actionName.isEmpty() ? "." : " for action '" + actionName + "'.")
                ));
            }
            String eventType = postPolicy.path("eventType").asText("").trim();
            if (eventType.isEmpty()) {
                issues.add(error("actions", "POST_POLICY_EVENT_TYPE_REQUIRED", policyPath + ".eventType", "Webhook post policy eventType is required."));
            }
        }
    }

    private void validateKnowledgeSources(JsonNode knowledgeSourceNode,
                                          JsonNode providerNode,
                                          List<DraftValidationIssue> issues) {
        if (knowledgeSourceNode == null || !knowledgeSourceNode.isObject()) {
            issues.add(error(
                "knowledgeSources",
                "KNOWLEDGE_SOURCE_CONFIG_OBJECT_REQUIRED",
                "$.knowledgeSourceConfig",
                "knowledgeSourceConfig must be an object."
            ));
            return;
        }

        JsonNode contractVersion = knowledgeSourceNode.path("contractVersion");
        if (!contractVersion.isMissingNode() && !contractVersion.isNull() && !contractVersion.isTextual()) {
            issues.add(error(
                "knowledgeSources",
                "KNOWLEDGE_SOURCE_CONTRACT_VERSION_INVALID",
                "$.knowledgeSourceConfig.contractVersion",
                "knowledgeSourceConfig.contractVersion must be a string when provided."
            ));
        }

        JsonNode sources = knowledgeSourceNode.path("sources");
        if (!sources.isMissingNode() && !sources.isArray()) {
            issues.add(error(
                "knowledgeSources",
                "KNOWLEDGE_SOURCE_SOURCES_ARRAY_REQUIRED",
                "$.knowledgeSourceConfig.sources",
                "knowledgeSourceConfig.sources must be an array when provided."
            ));
            return;
        }

        if (!sources.isArray()) {
            return;
        }

        Set<String> ids = new HashSet<>();
        String vectorStrategy = ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode);
        String vectorProvisioningMode = ManagedDeploymentProfileCatalog.resolveVectorProvisioningMode(providerNode);
        String vectorStoragePosture = ManagedDeploymentProfileCatalog.resolveVectorStoragePosture(providerNode);
        boolean sharedStorageCapable = ManagedDeploymentProfileCatalog.supportsSharedVectorStorage(
            vectorStrategy,
            vectorProvisioningMode
        );
        boolean sharedStorageSelected = ManagedDeploymentProfileCatalog.VECTOR_STORAGE_POSTURE_SHARED.equals(
            vectorStoragePosture
        );
        for (int index = 0; index < sources.size(); index++) {
            JsonNode source = sources.get(index);
            String basePath = "$.knowledgeSourceConfig.sources[" + index + "]";
            if (!source.isObject()) {
                issues.add(error("knowledgeSources", "KNOWLEDGE_SOURCE_OBJECT_REQUIRED", basePath, "Each knowledge source entry must be an object."));
                continue;
            }
            String id = source.path("id").asText("").trim();
            if (id.isEmpty()) {
                issues.add(error(
                    "knowledgeSources",
                    "KNOWLEDGE_SOURCE_ID_REQUIRED",
                    basePath + ".id",
                    "Every knowledge source requires a stable id."
                ));
            } else if (!ids.add(id.toLowerCase(Locale.ROOT))) {
                issues.add(error("knowledgeSources", "DUPLICATE_KNOWLEDGE_SOURCE_ID", basePath + ".id", "Duplicate knowledge source id: " + id));
            }
            JsonNode enabled = source.path("enabled");
            if (!enabled.isMissingNode() && !enabled.isBoolean()) {
                issues.add(error("knowledgeSources", "KNOWLEDGE_SOURCE_ENABLED_BOOLEAN", basePath + ".enabled", "enabled must be a boolean when provided."));
            }
            boolean active = !enabled.isBoolean() || enabled.asBoolean();
            String entityType = source.path("entityType").asText("").trim();
            if (active && entityType.isEmpty()) {
                issues.add(error(
                    "knowledgeSources",
                    "KNOWLEDGE_SOURCE_ENTITY_TYPE_REQUIRED",
                    basePath + ".entityType",
                    "Every enabled knowledge source requires a canonical entityType."
                ));
            } else if (!entityType.isEmpty() && !CANONICAL_ENTITY_TYPE.matcher(entityType).matches()) {
                issues.add(error(
                    "knowledgeSources",
                    "KNOWLEDGE_SOURCE_ENTITY_TYPE_INVALID",
                    basePath + ".entityType",
                    "Knowledge source entityType must use lowercase letters, digits, dots, underscores, or hyphens."
                ));
            }
            String sourceType = firstNonBlank(
                source.path("sourceType").asText("").trim(),
                source.path("adapterType").asText("").trim(),
                source.path("type").asText("").trim()
            );
            if (isSharedIndexSourceType(sourceType) && (!sharedStorageCapable || !sharedStorageSelected)) {
                issues.add(error(
                    "knowledgeSources",
                    "SHARED_INDEX_REQUIRES_SHARED_VECTOR_STORAGE",
                    basePath,
                    "shared-index knowledge sources require vectorStoragePosture=SHARED on a shared-storage-capable vector provider."
                ));
            }
        }
    }

    private boolean isSharedIndexSourceType(String value) {
        return "shared-index".equalsIgnoreCase(value)
            || "shared-vector".equalsIgnoreCase(value)
            || "shared_vector".equalsIgnoreCase(value);
    }

    private void validateShellConfig(JsonNode shellNode, List<DraftValidationIssue> issues) {
        if (shellNode == null || !shellNode.isObject()) {
            issues.add(error(
                "shell",
                "SHELL_CONFIG_OBJECT_REQUIRED",
                "$.shellConfig",
                "shellConfig must be an object."
            ));
            return;
        }

        JsonNode contractVersion = shellNode.path("contractVersion");
        if (!contractVersion.isMissingNode() && !contractVersion.isNull() && !contractVersion.isTextual()) {
            issues.add(error(
                "shell",
                "SHELL_CONTRACT_VERSION_INVALID",
                "$.shellConfig.contractVersion",
                "shellConfig.contractVersion must be a string when provided."
            ));
        }

        JsonNode modules = shellNode.path("modules");
        if (!modules.isMissingNode() && !modules.isArray()) {
            issues.add(error(
                "shell",
                "SHELL_MODULES_ARRAY_REQUIRED",
                "$.shellConfig.modules",
                "shellConfig.modules must be an array when provided."
            ));
        } else if (modules.isArray()) {
            for (int index = 0; index < modules.size(); index++) {
                JsonNode module = modules.get(index);
                String basePath = "$.shellConfig.modules[" + index + "]";
                if (!module.isObject()) {
                    issues.add(error("shell", "SHELL_MODULE_OBJECT_REQUIRED", basePath, "Each shell module entry must be an object."));
                    continue;
                }
                String id = module.path("id").asText("").trim();
                if (!id.isEmpty() && !SUPPORTED_SHELL_MODULE_IDS.contains(id)) {
                    issues.add(error("shell", "SHELL_MODULE_ID_UNSUPPORTED", basePath + ".id", "Unsupported shell module id: " + id));
                }
                JsonNode enabled = module.path("enabled");
                if (!enabled.isMissingNode() && !enabled.isBoolean()) {
                    issues.add(error("shell", "SHELL_MODULE_ENABLED_BOOLEAN", basePath + ".enabled", "shellConfig.modules[].enabled must be a boolean when provided."));
                }
            }
        }

        JsonNode cards = shellNode.path("cards");
        if (!cards.isMissingNode() && !cards.isArray()) {
            issues.add(error(
                "shell",
                "SHELL_CARDS_ARRAY_REQUIRED",
                "$.shellConfig.cards",
                "shellConfig.cards must be an array when provided."
            ));
        } else if (cards.isArray()) {
            for (int index = 0; index < cards.size(); index++) {
                JsonNode card = cards.get(index);
                String basePath = "$.shellConfig.cards[" + index + "]";
                if (!card.isObject()) {
                    issues.add(error("shell", "SHELL_CARD_OBJECT_REQUIRED", basePath, "Each shell card entry must be an object."));
                    continue;
                }
                String id = card.path("id").asText("").trim();
                if (!id.isEmpty() && !SUPPORTED_SHELL_CARD_IDS.contains(id)) {
                    issues.add(error("shell", "SHELL_CARD_ID_UNSUPPORTED", basePath + ".id", "Unsupported shell card id: " + id));
                }
                JsonNode enabled = card.path("enabled");
                if (!enabled.isMissingNode() && !enabled.isBoolean()) {
                    issues.add(error("shell", "SHELL_CARD_ENABLED_BOOLEAN", basePath + ".enabled", "shellConfig.cards[].enabled must be a boolean when provided."));
                }
            }
        }

        JsonNode greeting = shellNode.path("greeting");
        if (!greeting.isMissingNode() && !greeting.isObject()) {
            issues.add(error("shell", "SHELL_GREETING_OBJECT_REQUIRED", "$.shellConfig.greeting", "shellConfig.greeting must be an object when provided."));
        }

        JsonNode starterPrompts = shellNode.path("starterPrompts");
        if (!starterPrompts.isMissingNode() && !starterPrompts.isArray()) {
            issues.add(error(
                "shell",
                "SHELL_STARTER_PROMPTS_ARRAY_REQUIRED",
                "$.shellConfig.starterPrompts",
                "shellConfig.starterPrompts must be an array when provided."
            ));
        } else if (starterPrompts.isArray()) {
            for (int index = 0; index < starterPrompts.size(); index++) {
                JsonNode starterPrompt = starterPrompts.get(index);
                String basePath = "$.shellConfig.starterPrompts[" + index + "]";
                if (!starterPrompt.isObject()) {
                    issues.add(error("shell", "SHELL_STARTER_PROMPT_OBJECT_REQUIRED", basePath, "Each starter prompt entry must be an object."));
                    continue;
                }
                if (!starterPrompt.path("label").isTextual() || starterPrompt.path("label").asText("").trim().isEmpty()) {
                    issues.add(error("shell", "SHELL_STARTER_PROMPT_LABEL_REQUIRED", basePath + ".label", "shellConfig.starterPrompts[].label is required."));
                }
                if (!starterPrompt.path("query").isTextual() || starterPrompt.path("query").asText("").trim().isEmpty()) {
                    issues.add(error("shell", "SHELL_STARTER_PROMPT_QUERY_REQUIRED", basePath + ".query", "shellConfig.starterPrompts[].query is required."));
                }
                String moduleId = starterPrompt.path("moduleId").asText("").trim();
                if (!moduleId.isEmpty() && !SUPPORTED_SHELL_MODULE_IDS.contains(moduleId)) {
                    issues.add(error("shell", "SHELL_STARTER_PROMPT_MODULE_UNSUPPORTED", basePath + ".moduleId", "Unsupported starter prompt module id: " + moduleId));
                }
                String cardId = starterPrompt.path("cardId").asText("").trim();
                if (!cardId.isEmpty() && !SUPPORTED_SHELL_CARD_IDS.contains(cardId)) {
                    issues.add(error("shell", "SHELL_STARTER_PROMPT_CARD_UNSUPPORTED", basePath + ".cardId", "Unsupported starter prompt card id: " + cardId));
                }
            }
        }
    }

    private void validateMarketplaceDatasetConfig(JsonNode marketplaceDatasetNode,
                                                  JsonNode providerNode,
                                                  List<DraftValidationIssue> issues) {
        if (marketplaceDatasetNode == null || !marketplaceDatasetNode.isObject()) {
            issues.add(error(
                "marketplaceDatasets",
                "MARKETPLACE_DATASET_CONFIG_OBJECT_REQUIRED",
                "$.marketplaceDatasetConfig",
                "marketplaceDatasetConfig must be an object."
            ));
            return;
        }

        JsonNode contractVersion = marketplaceDatasetNode.path("contractVersion");
        if (!contractVersion.isMissingNode() && !contractVersion.isNull() && !contractVersion.isTextual()) {
            issues.add(error(
                "marketplaceDatasets",
                "MARKETPLACE_DATASET_CONTRACT_VERSION_INVALID",
                "$.marketplaceDatasetConfig.contractVersion",
                "marketplaceDatasetConfig.contractVersion must be a string when provided."
            ));
        }

        JsonNode datasets = marketplaceDatasetNode.path("datasets");
        if (!datasets.isArray()) {
            issues.add(error(
                "marketplaceDatasets",
                "MARKETPLACE_DATASETS_ARRAY_REQUIRED",
                "$.marketplaceDatasetConfig.datasets",
                "marketplaceDatasetConfig.datasets must be an array."
            ));
            return;
        }

        Set<String> datasetIds = new HashSet<>();
        Set<String> handleRefs = new HashSet<>();
        for (int index = 0; index < datasets.size(); index++) {
            JsonNode dataset = datasets.get(index);
            String basePath = "$.marketplaceDatasetConfig.datasets[" + index + "]";
            if (!dataset.isObject()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_OBJECT_REQUIRED", basePath, "Each marketplace dataset entry must be an object."));
                continue;
            }

            String datasetId = dataset.path("datasetId").asText("").trim();
            if (datasetId.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_ID_REQUIRED", basePath + ".datasetId", "marketplaceDatasetConfig.datasets[].datasetId is required."));
            } else if (!datasetIds.add(datasetId.toLowerCase(Locale.ROOT))) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_ID_DUPLICATE", basePath + ".datasetId", "Duplicate marketplace dataset id: " + datasetId));
            }

            String entityType = dataset.path("entityType").asText("").trim();
            if (entityType.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_ENTITY_TYPE_REQUIRED", basePath + ".entityType", "marketplaceDatasetConfig.datasets[].entityType is required."));
            }

            String storageScope = dataset.path("storageScope").asText("").trim();
            if (storageScope.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_STORAGE_SCOPE_REQUIRED", basePath + ".storageScope", "marketplaceDatasetConfig.datasets[].storageScope is required."));
            } else if (!Set.of("PLUGIN_SCOPED", "CUSTOMER_MANAGED", "CUSTOMER_SCOPED").contains(storageScope.toUpperCase(Locale.ROOT))) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_STORAGE_SCOPE_UNSUPPORTED", basePath + ".storageScope", "Supported marketplace dataset storageScope values: PLUGIN_SCOPED, CUSTOMER_MANAGED, CUSTOMER_SCOPED."));
            }

            String sharingScope = dataset.path("sharingScope").asText("").trim();
            if (sharingScope.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_SHARING_SCOPE_REQUIRED", basePath + ".sharingScope", "marketplaceDatasetConfig.datasets[].sharingScope is required."));
            } else if (!Set.of("TENANT_SHARED", "DEPLOYMENT_ONLY").contains(sharingScope.toUpperCase(Locale.ROOT))) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_SHARING_SCOPE_UNSUPPORTED", basePath + ".sharingScope", "Supported marketplace dataset sharingScope values: TENANT_SHARED, DEPLOYMENT_ONLY."));
            }

            String ingestionMode = dataset.path("ingestionMode").asText("").trim();
            if (ingestionMode.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_INGESTION_MODE_REQUIRED", basePath + ".ingestionMode", "marketplaceDatasetConfig.datasets[].ingestionMode is required."));
            } else if (!Set.of("PACKAGED_SEED", "EXTERNAL_SYNC_SQL", "EXTERNAL_SYNC_FOLDER", "EXTERNAL_SYNC_HTTP", "EXTERNAL_DOCUMENT_STORAGE").contains(ingestionMode.toUpperCase(Locale.ROOT))) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_INGESTION_MODE_UNSUPPORTED", basePath + ".ingestionMode", "Unsupported marketplace dataset ingestionMode: " + ingestionMode));
            }

            String updateStrategy = dataset.path("updateStrategy").asText("").trim();
            if (updateStrategy.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_UPDATE_STRATEGY_REQUIRED", basePath + ".updateStrategy", "marketplaceDatasetConfig.datasets[].updateStrategy is required."));
            }

            String handleRef = dataset.path("handleRef").asText("").trim();
            if (handleRef.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_HANDLE_REF_REQUIRED", basePath + ".handleRef", "marketplaceDatasetConfig.datasets[].handleRef is required."));
            } else if (!handleRefs.add(handleRef.toLowerCase(Locale.ROOT))) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_HANDLE_REF_DUPLICATE", basePath + ".handleRef", "Duplicate marketplace dataset handleRef: " + handleRef));
            }

            String datasetHash = dataset.path("datasetHash").asText("").trim();
            if (datasetHash.isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_HASH_REQUIRED", basePath + ".datasetHash", "marketplaceDatasetConfig.datasets[].datasetHash is required."));
            }

            if ("PACKAGED_SEED".equalsIgnoreCase(ingestionMode) && dataset.path("seedDatasetRef").asText("").trim().isEmpty()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_SEED_REF_REQUIRED", basePath + ".seedDatasetRef", "PACKAGED_SEED datasets require seedDatasetRef."));
            }
            if (("EXTERNAL_SYNC_SQL".equalsIgnoreCase(ingestionMode)
                || "EXTERNAL_SYNC_FOLDER".equalsIgnoreCase(ingestionMode)
                || "EXTERNAL_SYNC_HTTP".equalsIgnoreCase(ingestionMode))
                && !dataset.path("syncConnector").isObject()) {
                issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_SYNC_CONNECTOR_REQUIRED", basePath + ".syncConnector", "External sync datasets require a syncConnector object."));
            }
            if ("EXTERNAL_SYNC_SQL".equalsIgnoreCase(ingestionMode) && dataset.path("syncConnector").isObject()) {
                if (dataset.path("syncConnector").path("connectionRef").asText("").trim().isEmpty()) {
                    issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_SQL_CONNECTION_REF_REQUIRED", basePath + ".syncConnector.connectionRef", "EXTERNAL_SYNC_SQL datasets require syncConnector.connectionRef."));
                }
                if (dataset.path("syncConnector").path("query").asText("").trim().isEmpty()) {
                    issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_SQL_QUERY_REQUIRED", basePath + ".syncConnector.query", "EXTERNAL_SYNC_SQL datasets require syncConnector.query."));
                }
            }
            if ("EXTERNAL_SYNC_FOLDER".equalsIgnoreCase(ingestionMode) && dataset.path("syncConnector").isObject()) {
                if (dataset.path("syncConnector").path("folderRef").asText("").trim().isEmpty()) {
                    issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_FOLDER_REF_REQUIRED", basePath + ".syncConnector.folderRef", "EXTERNAL_SYNC_FOLDER datasets require syncConnector.folderRef."));
                }
            }
            if ("EXTERNAL_SYNC_HTTP".equalsIgnoreCase(ingestionMode)) {
                JsonNode syncConnector = dataset.path("syncConnector");
                if (!syncConnector.isObject()) {
                    issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_HTTP_CONNECTOR_REQUIRED", basePath + ".syncConnector", "EXTERNAL_SYNC_HTTP datasets require a compiled HTTP_JSON syncConnector."));
                } else {
                    if (!"HTTP_JSON".equalsIgnoreCase(syncConnector.path("connectorType").asText(""))) {
                        issues.add(error("marketplaceDatasets", "MARKETPLACE_DATASET_HTTP_CONNECTOR_INVALID", basePath + ".syncConnector.connectorType", "EXTERNAL_SYNC_HTTP datasets require connectorType=HTTP_JSON."));
                    }
                    JsonNode profile = syncConnector.path("connectionProfile");
                    JsonNode resource = syncConnector.path("protectedResource");
                    JsonNode source = syncConnector.path("httpSource");
                    JsonNode customerBackendIngestion = dataset.path("customerBackendIngestion");
                    if (!profile.isObject() || profile.path("profileId").asText("").isBlank()) {
                        issues.add(error("marketplaceDatasets", "MARKETPLACE_HTTP_PROFILE_REQUIRED", basePath + ".syncConnector.connectionProfile", "HTTP DATA sync requires a compiled connection profile."));
                    }
                    if (!resource.isObject() || resource.path("resourceId").asText("").isBlank()) {
                        issues.add(error("marketplaceDatasets", "MARKETPLACE_HTTP_RESOURCE_REQUIRED", basePath + ".syncConnector.protectedResource", "HTTP DATA sync requires one compiled protected resource binding."));
                    }
                    if (!source.isObject() || source.path("sourceId").asText("").isBlank()) {
                        issues.add(error("marketplaceDatasets", "MARKETPLACE_HTTP_SOURCE_REQUIRED", basePath + ".syncConnector.httpSource", "HTTP DATA sync requires a compiled deployment-local source."));
                    } else {
                        boolean sourceEnabledFieldValid = !source.has("enabled") || source.path("enabled").isBoolean();
                        if (!sourceEnabledFieldValid) {
                            issues.add(error(
                                "marketplaceDatasets",
                                "MARKETPLACE_HTTP_SOURCE_ENABLED_INVALID",
                                basePath + ".syncConnector.httpSource.enabled",
                                "HTTP DATA source enabled must be a boolean."
                            ));
                        }
                        boolean customerBackendEnabledFieldValid = !customerBackendIngestion.has("enabled")
                            || customerBackendIngestion.path("enabled").isBoolean();
                        if (customerBackendIngestion.isObject() && !customerBackendEnabledFieldValid) {
                            issues.add(error(
                                "marketplaceDatasets",
                                "MARKETPLACE_CUSTOMER_BACKEND_INGESTION_ENABLED_INVALID",
                                basePath + ".customerBackendIngestion.enabled",
                                "Customer backend ingestion enabled must be a boolean."
                            ));
                        }
                        if (sourceEnabledFieldValid && customerBackendEnabledFieldValid) {
                            boolean connectorPullEnabled = source.path("enabled").asBoolean(true);
                            boolean customerBackendPushEnabled = customerBackendIngestion.isObject()
                                && customerBackendIngestion.path("enabled").asBoolean(false);
                            if (connectorPullEnabled == customerBackendPushEnabled) {
                                issues.add(error(
                                    "marketplaceDatasets",
                                    "MARKETPLACE_HTTP_INGESTION_AUTHORITY_INVALID",
                                    basePath,
                                    "HTTP datasets require exactly one active ingestion authority: connector pull or customer-backend push."
                                ));
                            }
                        }
                    }
                }
            }
            if ("EXTERNAL_DOCUMENT_STORAGE".equalsIgnoreCase(ingestionMode)) {
                if (!"document".equals(entityType)
                    || !Set.of("CUSTOMER_MANAGED", "CUSTOMER_SCOPED").contains(storageScope.toUpperCase(Locale.ROOT))
                    || !"DEPLOYMENT_ONLY".equalsIgnoreCase(sharingScope)
                    || !"VERSIONED_REPLACE".equalsIgnoreCase(updateStrategy)) {
                    issues.add(error(
                        "marketplaceDatasets",
                        "DOCUMENT_DATASET_BOUNDARY_INVALID",
                        basePath,
                        "EXTERNAL_DOCUMENT_STORAGE requires entityType=document, CUSTOMER_MANAGED or CUSTOMER_SCOPED storage, DEPLOYMENT_ONLY sharing, and VERSIONED_REPLACE updates."
                    ));
                }
                JsonNode sourceConnector = dataset.path("sourceConnector");
                if (!sourceConnector.isObject()) {
                    issues.add(error("marketplaceDatasets", "DOCUMENT_SOURCE_CONNECTOR_REQUIRED", basePath + ".sourceConnector", "Document datasets require sourceConnector."));
                } else {
                    String connectorType = sourceConnector.path("connectorType").asText("").trim().toUpperCase(Locale.ROOT);
                    if (!Set.of("S3_COMPATIBLE_OBJECT_STORAGE", "MOUNTED_FOLDER").contains(connectorType)) {
                        issues.add(error("marketplaceDatasets", "DOCUMENT_SOURCE_CONNECTOR_UNSUPPORTED", basePath + ".sourceConnector.connectorType", "Unsupported document source connector type."));
                    }
                    if (sourceConnector.path("bindingRef").asText("").trim().isEmpty()) {
                        issues.add(error("marketplaceDatasets", "DOCUMENT_SOURCE_BINDING_REQUIRED", basePath + ".sourceConnector.bindingRef", "Document source connector bindingRef is required."));
                    }
                    // Preserve the ownership assertion and read-only source boundary independently of storage provider mode.
                    String requiredOwnership = "CUSTOMER_SCOPED".equalsIgnoreCase(storageScope) ? "BOUND_CONNECTION" : "CUSTOMER_MANAGED";
                    if (!requiredOwnership.equalsIgnoreCase(sourceConnector.path("storageOwnership").asText("").trim())) {
                        issues.add(error("marketplaceDatasets", "DOCUMENT_SOURCE_OWNERSHIP_INVALID", basePath + ".sourceConnector.storageOwnership", "Document source connector storageOwnership must be " + requiredOwnership + " for the declared storageScope."));
                    }
                    JsonNode allowedOperations = sourceConnector.path("allowedOperations");
                    Set<String> operations = new HashSet<>();
                    if (allowedOperations.isArray()) {
                        allowedOperations.forEach(operation -> operations.add(operation.asText("").trim().toUpperCase(Locale.ROOT)));
                    }
                    if (!allowedOperations.isArray() || !operations.equals(Set.of("LIST", "READ", "HEAD"))) {
                        issues.add(error("marketplaceDatasets", "DOCUMENT_SOURCE_OPERATIONS_INVALID", basePath + ".sourceConnector.allowedOperations", "Document source connectors require exactly LIST, READ, and HEAD; upload and delete authority are not runtime capabilities."));
                    }
                    if (!sourceConnector.path("deleteSourceOnRemoval").isBoolean()
                        || sourceConnector.path("deleteSourceOnRemoval").asBoolean()) {
                        issues.add(error("marketplaceDatasets", "DOCUMENT_SOURCE_DELETE_FORBIDDEN", basePath + ".sourceConnector.deleteSourceOnRemoval", "Document removal requires deleteSourceOnRemoval=false and may not delete source objects."));
                    }
                    String vectorStrategy = ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode);
                    if ("S3_COMPATIBLE_OBJECT_STORAGE".equals(connectorType)
                        && Set.of("memory", "lucene").contains(vectorStrategy)) {
                        issues.add(error(
                            "marketplaceDatasets",
                            "DOCUMENT_DURABLE_VECTOR_REQUIRED",
                            "$.providerConfig.vectorStrategy",
                            "S3-compatible Document Knowledge requires a durable external vector provider. Local memory and unmounted Lucene do not survive runtime replacement."
                        ));
                    }
                }
                JsonNode documentPolicy = dataset.path("documentPolicy");
                if (!documentPolicy.isObject()) {
                    issues.add(error("marketplaceDatasets", "DOCUMENT_POLICY_REQUIRED", basePath + ".documentPolicy", "Document datasets require a bounded documentPolicy."));
                } else {
                    requirePositiveDocumentPolicy(
                        documentPolicy,
                        "evidenceRetentionDays",
                        basePath + ".documentPolicy.evidenceRetentionDays",
                        issues
                    );
                    requirePositiveDocumentPolicy(
                        documentPolicy,
                        "commandRetentionDays",
                        basePath + ".documentPolicy.commandRetentionDays",
                        issues
                    );
                    requirePositiveDocumentPolicy(
                        documentPolicy,
                        "retentionBatchSize",
                        basePath + ".documentPolicy.retentionBatchSize",
                        issues
                    );
                }
                if (dataset.path("syncConnector").isObject() || dataset.hasNonNull("seedDatasetRef")) {
                    issues.add(error("marketplaceDatasets", "DOCUMENT_CONTROL_PLANE_SYNC_FORBIDDEN", basePath, "Document datasets may not use Platform-side seed or sync connectors."));
                }
            }
        }
    }

    private void requirePositiveDocumentPolicy(JsonNode policy,
                                               String field,
                                               String path,
                                               List<DraftValidationIssue> issues) {
        JsonNode value = policy.path(field);
        if (!value.isIntegralNumber() || value.asLong() <= 0) {
            issues.add(error(
                "marketplaceDatasets",
                "DOCUMENT_RETENTION_POLICY_INVALID",
                path,
                "Document retention policy values must be positive integers."
            ));
        }
    }

    private void validateKnowledgeSourceDatasetRefs(JsonNode knowledgeSourceNode,
                                                    JsonNode marketplaceDatasetNode,
                                                    List<DraftValidationIssue> issues) {
        if (!knowledgeSourceNode.isObject() || !knowledgeSourceNode.path("sources").isArray()) {
            return;
        }
        Set<String> datasetIds = new HashSet<>();
        Map<String, String> documentHandles = new LinkedHashMap<>();
        if (marketplaceDatasetNode != null && marketplaceDatasetNode.path("datasets").isArray()) {
            for (JsonNode dataset : marketplaceDatasetNode.path("datasets")) {
                String datasetId = dataset.path("datasetId").asText("").trim();
                if (!datasetId.isEmpty()) {
                    datasetIds.add(datasetId);
                    if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText())) {
                        documentHandles.put(datasetId, dataset.path("handleRef").asText());
                    }
                }
            }
        }
        for (int index = 0; index < knowledgeSourceNode.path("sources").size(); index++) {
            JsonNode source = knowledgeSourceNode.path("sources").get(index);
            if (!source.isObject()) {
                continue;
            }
            String datasetRef = source.path("datasetRef").asText("").trim();
            // The private-vector adapter deliberately rejects scoped document chunks without this exact binding.
            if (documentHandles.containsKey(datasetRef) && !documentHandles.get(datasetRef).equals(source.path("handleRef").asText(""))) {
                issues.add(error("knowledgeSources", "DOCUMENT_KNOWLEDGE_SOURCE_BINDING_REQUIRED",
                    "$.knowledgeSourceConfig.sources[" + index + "].handleRef",
                    "Bind this document knowledge source to its dataset's exact handleRef before publishing. This preserves document ownership filtering."));
            }
            if (!datasetRef.isEmpty() && !datasetIds.contains(datasetRef)) {
                issues.add(error(
                    "knowledgeSources",
                    "KNOWLEDGE_SOURCE_DATASET_REF_UNKNOWN",
                    "$.knowledgeSourceConfig.sources[" + index + "].datasetRef",
                    "Unknown marketplace datasetRef referenced by knowledge source: " + datasetRef
                ));
            }
        }
    }

    private void validateVectorKnowledgeSourceFilters(JsonNode knowledgeSourceNode,
                                                      JsonNode entityNode,
                                                      JsonNode marketplaceDatasetNode,
                                                      List<DraftValidationIssue> issues) {
        if (!knowledgeSourceNode.isObject() || !knowledgeSourceNode.path("sources").isArray()) {
            return;
        }
        Map<String, String> datasetEntityTypes = new LinkedHashMap<>();
        if (marketplaceDatasetNode != null && marketplaceDatasetNode.path("datasets").isArray()) {
            for (JsonNode dataset : marketplaceDatasetNode.path("datasets")) {
                String datasetId = dataset.path("datasetId").asText("").trim();
                String entityType = dataset.path("entityType").asText("").trim();
                if (!datasetId.isEmpty() && !entityType.isEmpty()) {
                    datasetEntityTypes.put(datasetId, entityType);
                }
            }
        }

        for (int sourceIndex = 0; sourceIndex < knowledgeSourceNode.path("sources").size(); sourceIndex++) {
            JsonNode source = knowledgeSourceNode.path("sources").get(sourceIndex);
            if (!source.isObject() || !source.path("filters").isObject() || source.path("filters").isEmpty()) {
                continue;
            }
            String sourceType = firstNonBlank(
                source.path("sourceType").asText("").trim(),
                source.path("adapterType").asText("").trim(),
                source.path("type").asText("").trim()
            );
            if (!isVectorBackedKnowledgeSourceType(sourceType)) {
                continue;
            }
            String entityType = source.path("entityType").asText("").trim();
            if (entityType.isEmpty()) {
                entityType = datasetEntityTypes.getOrDefault(
                    source.path("datasetRef").asText("").trim(),
                    ""
                );
            }
            String basePath = "$.knowledgeSourceConfig.sources[" + sourceIndex + "].filters";
            if (entityType.isEmpty()) {
                issues.add(error(
                    "knowledgeSources",
                    "KNOWLEDGE_SOURCE_FILTER_ENTITY_TYPE_REQUIRED",
                    basePath,
                    "Vector-backed knowledge source filters require an entityType or a resolvable datasetRef."
                ));
                continue;
            }

            Set<String> vectorMetadataFields = vectorMetadataFields(entityNode, entityType);
            Iterator<Map.Entry<String, JsonNode>> filters = source.path("filters").fields();
            while (filters.hasNext()) {
                Map.Entry<String, JsonNode> filter = filters.next();
                String filterPath = basePath + "." + filter.getKey();
                if (filter.getValue() == null
                    || filter.getValue().isNull()
                    || filter.getValue().isContainerNode()) {
                    issues.add(error(
                        "knowledgeSources",
                        "KNOWLEDGE_SOURCE_FILTER_VALUE_SCALAR_REQUIRED",
                        filterPath,
                        "Vector-backed knowledge source filter values must be non-null scalars."
                    ));
                }
                if (!vectorMetadataFields.contains(filter.getKey())) {
                    issues.add(error(
                        "knowledgeSources",
                        "KNOWLEDGE_SOURCE_FILTER_NOT_VECTOR_METADATA",
                        filterPath,
                        "Knowledge source filter '" + filter.getKey()
                            + "' must be declared as VECTOR_METADATA on entity type '" + entityType + "'."
                    ));
                }
            }
        }
    }

    private Set<String> vectorMetadataFields(JsonNode entityNode, String entityType) {
        Set<String> fields = new HashSet<>();
        JsonNode metadataFields = entityNode.path("ai-entities").path(entityType).path("metadata-fields");
        if (!metadataFields.isArray()) {
            return fields;
        }
        for (JsonNode metadataField : metadataFields) {
            String name = metadataField.path("name").asText("").trim();
            if (name.isEmpty() || !metadataField.path("destinations").isArray()) {
                continue;
            }
            for (JsonNode destination : metadataField.path("destinations")) {
                if ("VECTOR_METADATA".equalsIgnoreCase(destination.asText(""))) {
                    fields.add(name);
                    break;
                }
            }
        }
        return fields;
    }

    private boolean isVectorBackedKnowledgeSourceType(String value) {
        return "deployment-private-vector".equalsIgnoreCase(value)
            || isSharedIndexSourceType(value);
    }

    private void validateConfirmationInterceptors(JsonNode confirmationInterceptorsNode,
                                                  Set<String> actionNames,
                                                  Set<String> confirmableActionNames,
                                                  List<DraftValidationIssue> issues) {
        if (confirmationInterceptorsNode.isMissingNode() || confirmationInterceptorsNode.isNull()) {
            return;
        }
        if (!confirmationInterceptorsNode.isArray()) {
            issues.add(error(
                "actions",
                "CONFIRMATION_INTERCEPTORS_ARRAY_REQUIRED",
                "$.confirmationInterceptors",
                "confirmationInterceptors must be an array."
            ));
            return;
        }

        Set<String> ruleNames = new HashSet<>();
        for (int index = 0; index < confirmationInterceptorsNode.size(); index++) {
            JsonNode rule = confirmationInterceptorsNode.get(index);
            String basePath = "$.confirmationInterceptors[" + index + "]";
            if (!rule.isObject()) {
                issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_OBJECT_REQUIRED", basePath, "Each confirmation interceptor must be an object."));
                continue;
            }

            String name = rule.path("name").asText("").trim();
            if (name.isEmpty()) {
                issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_NAME_REQUIRED", basePath + ".name", "Confirmation interceptor name is required."));
            } else if (!ruleNames.add(name.toLowerCase(Locale.ROOT))) {
                issues.add(error("actions", "DUPLICATE_CONFIRMATION_INTERCEPTOR_NAME", basePath + ".name", "Duplicate confirmation interceptor name: " + name));
            }

            JsonNode trigger = rule.path("trigger");
            if (!trigger.isObject()) {
                issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_TRIGGER_REQUIRED", basePath + ".trigger", "trigger object is required."));
            } else {
                JsonNode pendingActions = trigger.path("pendingActions");
                if (!pendingActions.isArray() || pendingActions.isEmpty()) {
                    issues.add(error(
                        "actions",
                        "CONFIRMATION_INTERCEPTOR_PENDING_ACTIONS_REQUIRED",
                        basePath + ".trigger.pendingActions",
                        "trigger.pendingActions must be a non-empty array."
                    ));
                } else {
                    for (int pendingIndex = 0; pendingIndex < pendingActions.size(); pendingIndex++) {
                        String actionName = pendingActions.path(pendingIndex).asText("").trim();
                        if (actionName.isEmpty()) {
                            issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_PENDING_ACTION_REQUIRED", basePath + ".trigger.pendingActions[" + pendingIndex + "]", "Pending action name is required."));
                        } else if (!actionNames.contains(actionName)) {
                            issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_UNKNOWN_PENDING_ACTION", basePath + ".trigger.pendingActions[" + pendingIndex + "]", "Unknown action referenced by trigger.pendingActions: " + actionName));
                        }
                    }
                }

                String confirmation = trigger.path("confirmation").asText("").trim();
                if (!SUPPORTED_CONFIRMATION_TYPES.contains(confirmation)) {
                    issues.add(error(
                        "actions",
                        "CONFIRMATION_INTERCEPTOR_CONFIRMATION_INVALID",
                        basePath + ".trigger.confirmation",
                        "trigger.confirmation must be CONFIRMATION_POSITIVE or CONFIRMATION_NEGATIVE."
                    ));
                }

                JsonNode onceParam = trigger.path("onceParam");
                if (!onceParam.isMissingNode()) {
                    if (!onceParam.isTextual() || !SAFE_ONCE_PARAM.matcher(onceParam.asText().trim()).matches()) {
                        issues.add(error(
                            "actions",
                            "CONFIRMATION_INTERCEPTOR_ONCE_PARAM_INVALID",
                            basePath + ".trigger.onceParam",
                            "trigger.onceParam must match [A-Za-z_][A-Za-z0-9_]*."
                        ));
                    }
                }
            }

            JsonNode decision = rule.path("decision");
            String decisionType = "";
            if (!decision.isObject()) {
                issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_DECISION_REQUIRED", basePath + ".decision", "decision object is required."));
            } else {
                decisionType = decision.path("type").asText("").trim();
                if (!SUPPORTED_CONFIRMATION_DECISION_TYPES.contains(decisionType)) {
                    issues.add(error(
                        "actions",
                        "CONFIRMATION_INTERCEPTOR_DECISION_TYPE_INVALID",
                        basePath + ".decision.type",
                        "decision.type must be PROMPT_ACTION, EXECUTE_ACTION, or REPLY."
                    ));
                }

                if (Set.of("PROMPT_ACTION", "EXECUTE_ACTION").contains(decisionType)) {
                    String actionName = decision.path("action").asText("").trim();
                    if (actionName.isEmpty()) {
                        issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_DECISION_ACTION_REQUIRED", basePath + ".decision.action", "decision.action is required for action decisions."));
                    } else if (!actionNames.contains(actionName)) {
                        issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_DECISION_UNKNOWN_ACTION", basePath + ".decision.action", "Unknown action referenced by decision.action: " + actionName));
                    } else if ("PROMPT_ACTION".equals(decisionType) && !confirmableActionNames.contains(actionName)) {
                        issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_PROMPT_ACTION_NOT_CONFIRMABLE", basePath + ".decision.action", "PROMPT_ACTION targets must reference actions with requiresConfirmation=true."));
                    }
                }
                if ("REPLY".equals(decisionType) && decision.path("message").asText("").trim().isEmpty()) {
                    issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_DECISION_MESSAGE_REQUIRED", basePath + ".decision.message", "decision.message is required for REPLY decisions."));
                }

                JsonNode params = decision.path("params");
                if (!params.isMissingNode() && !params.isObject()) {
                    issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_PARAMS_OBJECT_REQUIRED", basePath + ".decision.params", "decision.params must be an object when provided."));
                } else if (params.isObject()) {
                    validateConfirmationTemplatePlaceholders(params, basePath + ".decision.params", issues);
                }
                if (decision.path("message").isTextual()) {
                    validateConfirmationTemplatePlaceholders(decision.path("message"), basePath + ".decision.message", issues);
                }
            }

            JsonNode stack = rule.path("stack");
            if (!stack.isMissingNode()) {
                if (!stack.isObject()) {
                    issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_STACK_OBJECT_REQUIRED", basePath + ".stack", "stack must be an object when provided."));
                } else {
                    JsonNode popCurrent = stack.path("popCurrent");
                    if (!popCurrent.isMissingNode() && !popCurrent.isBoolean()) {
                        issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_POP_CURRENT_BOOLEAN", basePath + ".stack.popCurrent", "stack.popCurrent must be a boolean."));
                    }
                    JsonNode popPreviousIfActionIn = stack.path("popPreviousIfActionIn");
                    if (!popPreviousIfActionIn.isMissingNode()) {
                        if (!popPreviousIfActionIn.isArray()) {
                            issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_POP_PREVIOUS_ARRAY", basePath + ".stack.popPreviousIfActionIn", "stack.popPreviousIfActionIn must be an array when provided."));
                        } else {
                            for (int stackIndex = 0; stackIndex < popPreviousIfActionIn.size(); stackIndex++) {
                                String actionName = popPreviousIfActionIn.path(stackIndex).asText("").trim();
                                if (actionName.isEmpty()) {
                                    issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_POP_PREVIOUS_ACTION_REQUIRED", basePath + ".stack.popPreviousIfActionIn[" + stackIndex + "]", "Action name is required."));
                                } else if (!actionNames.contains(actionName)) {
                                    issues.add(error("actions", "CONFIRMATION_INTERCEPTOR_POP_PREVIOUS_UNKNOWN_ACTION", basePath + ".stack.popPreviousIfActionIn[" + stackIndex + "]", "Unknown action referenced by stack.popPreviousIfActionIn: " + actionName));
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void validateConfirmationTemplatePlaceholders(JsonNode node,
                                                          String path,
                                                          List<DraftValidationIssue> issues) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                validateConfirmationTemplatePlaceholders(entry.getValue(), path + "." + entry.getKey(), issues);
            }
            return;
        }
        if (node.isArray()) {
            for (int index = 0; index < node.size(); index++) {
                validateConfirmationTemplatePlaceholders(node.get(index), path + "[" + index + "]", issues);
            }
            return;
        }
        if (!node.isTextual()) {
            return;
        }

        Matcher matcher = TEMPLATE_PLACEHOLDER.matcher(node.asText());
        while (matcher.find()) {
            String expression = matcher.group(1) != null ? matcher.group(1).trim() : "";
            String targetPath = expression;
            int fallbackSeparator = expression.indexOf('|');
            if (fallbackSeparator >= 0) {
                targetPath = expression.substring(0, fallbackSeparator).trim();
            }
            boolean supported = targetPath.startsWith("pending.actionParams.")
                || targetPath.startsWith("stack.previous.actionParams.");
            if (!supported) {
                issues.add(error(
                    "actions",
                    "CONFIRMATION_INTERCEPTOR_TEMPLATE_UNSUPPORTED",
                    path,
                    "Unsupported confirmation interceptor template placeholder: {{" + expression + "}}. Supported roots are pending.actionParams.* and stack.previous.actionParams.*."
                ));
            }
        }
    }

    private void validateEntities(JsonNode entityNode,
                                  JsonNode providerNode,
                                  List<DraftValidationIssue> issues) {
        EntityConfigContractValidation validation = entityConfigContractService.validate(
            entityNode,
            new EntityConfigValidationContext(
                false,
                ManagedDeploymentProfileCatalog.sharedVectorStorageRequested(providerNode)
            )
        );
        for (EntityConfigContractIssue issue : validation.issues()) {
            issues.add(error("knowledge", issue.code(), issue.path(), issue.message()));
        }
        if (entityNode.path("ai-entities").isObject() && entityNode.path("ai-entities").isEmpty()) {
            issues.add(warning("knowledge", "NO_ENTITY_TYPES_CONFIGURED", "$.ai-entities", "No entity types are configured yet."));
        }
    }

    private void validateEmbeddingDimensionsCompatibility(JsonNode entityNode,
                                                          JsonNode providerNode,
                                                          List<DraftValidationIssue> issues) {
        String vectorStrategy = ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode);
        int vectorDimensions = entityNode.path("ai-config").path("vector-dimensions").asInt(0);
        int openAiEmbeddingDimensions = 0;
        if (ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_OPENAI.equals(
            ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerNode)
        )) {
            openAiEmbeddingDimensions = ManagedDeploymentProfileCatalog.configuredOpenAiEmbeddingDimensions(providerNode);
            if (vectorDimensions > 0
                && openAiEmbeddingDimensions > 0
                && vectorDimensions != openAiEmbeddingDimensions) {
                issues.add(error(
                    "knowledge",
                    "EMBEDDING_DIMENSIONS_MISMATCH",
                    "$.ai-config.vector-dimensions",
                    "vector-dimensions must match openaiEmbeddingDimensions so runtime embeddings fit the vector store."
                ));
            }
        }

        int maxVectorDimensions = ManagedDeploymentProfileCatalog.maxVectorDimensions(vectorStrategy);
        if (maxVectorDimensions == Integer.MAX_VALUE) {
            return;
        }

        if (vectorDimensions > maxVectorDimensions) {
            issues.add(error(
                "knowledge",
                "VECTOR_DIMENSIONS_EXCEED_BACKEND_LIMIT",
                "$.ai-config.vector-dimensions",
                "vector-dimensions exceeds the maximum supported by vectorStrategy=" + vectorStrategy + " (" + maxVectorDimensions + ")."
            ));
        }

        if (openAiEmbeddingDimensions > 0) {
            if (openAiEmbeddingDimensions > maxVectorDimensions) {
                issues.add(error(
                    "providers",
                    "OPENAI_EMBEDDING_DIMENSIONS_EXCEED_BACKEND_LIMIT",
                    "$.openaiEmbeddingDimensions",
                    "openaiEmbeddingDimensions exceeds the maximum supported by vectorStrategy=" + vectorStrategy + " (" + maxVectorDimensions + ")."
                ));
            }
        }
    }

    private void validateRouting(JsonNode routingNode,
                                 JsonNode marketplaceDatasetNode,
                                 ActionValidationSummary actionValidation,
                                 List<DraftValidationIssue> issues) {
        Set<String> actionNames = actionValidation.actionNames();
        Map<String, SourceProjectionSource> httpDataSources = marketplaceHttpDataSources(marketplaceDatasetNode);
        JsonNode connector = routingNode.path("connector");
        if (!connector.isObject()) {
            issues.add(error("routing", "CONNECTOR_OBJECT_REQUIRED", "$.connector", "connector object is required."));
        } else {
            validateConnector(connector, issues);
        }

        JsonNode authz = routingNode.path("authz");
        if (authz.isObject()) {
            validateAuthz(authz, connector, issues);
        }

        JsonNode actionRoutes = routingNode.path("actions");
        if (!actionRoutes.isMissingNode() && !actionRoutes.isNull() && !actionRoutes.isObject()) {
            issues.add(error("routing", "ROUTES_OBJECT_REQUIRED", "$.actions", "actions routing object is required."));
            return;
        }
        JsonNode explicitRoutes = actionRoutes.isObject() ? actionRoutes : objectMapper.createObjectNode();
        Map<String, JsonNode> inlineRoutesByAction = new LinkedHashMap<>();
        for (InlineActionRoute inlineRoute : actionValidation.inlineRoutes()) {
            inlineRoutesByAction.put(inlineRoute.actionName(), inlineRoute.route());
        }

        if (explicitRoutes.isEmpty() && actionValidation.inlineRoutes().isEmpty()
            && (actionNames.isEmpty() || !actionValidation.actionsRequiringRoutes().isEmpty())) {
            issues.add(warning("routing", "NO_ROUTES_CONFIGURED", "$.actions", "No action routes are configured yet."));
        }

        Iterator<String> routeNames = explicitRoutes.fieldNames();
        while (routeNames.hasNext()) {
            String routeName = routeNames.next();
            if (!actionNames.contains(routeName)) {
                issues.add(error("routing", "ROUTE_WITHOUT_ACTION", "$.actions." + routeName, "Route exists for undefined action: " + routeName));
                continue;
            }

            JsonNode route = explicitRoutes.path(routeName);
            if (!route.isObject()) {
                issues.add(error("routing", "ROUTE_OBJECT_REQUIRED", "$.actions." + routeName, "Each action route must be an object."));
                continue;
            }

            JsonNode mergedRoute = inlineRoutesByAction.containsKey(routeName)
                ? mergeRouteNodes(inlineRoutesByAction.get(routeName), route)
                : route;
            validateRoute("$.actions." + routeName, mergedRoute, connector, httpDataSources, issues);
        }

        Set<String> actionsWithInlineRoutes = new HashSet<>();
        for (InlineActionRoute inlineRoute : actionValidation.inlineRoutes()) {
            actionsWithInlineRoutes.add(inlineRoute.actionName());
            validateRoute(inlineRoute.path(), inlineRoute.route(), connector, httpDataSources, issues);
        }

        for (String actionName : actionValidation.actionsRequiringRoutes()) {
            if (!explicitRoutes.has(actionName) && !actionsWithInlineRoutes.contains(actionName)) {
                issues.add(warning("routing", "ACTION_WITHOUT_ROUTE", "$.actions", "No route is configured yet for action: " + actionName));
            }
        }
    }

    private void validateConnector(JsonNode connector, List<DraftValidationIssue> issues) {
        JsonNode inboundAuth = connector.path("inbound-auth");
        if (!inboundAuth.isObject()) {
            issues.add(error("routing", "INBOUND_AUTH_REQUIRED", "$.connector.inbound-auth", "connector.inbound-auth object is required."));
            return;
        }

        boolean allowUnauthenticated = inboundAuth.path("allow-unauthenticated").asBoolean(false);
        JsonNode apiKey = inboundAuth.path("api-key");
        boolean apiKeyEnabled = apiKey.path("enabled").asBoolean(false);
        if (!allowUnauthenticated && !apiKeyEnabled) {
            issues.add(error(
                "routing",
                "INBOUND_AUTH_INCOMPLETE",
                "$.connector.inbound-auth",
                "Inbound auth is not configured. Enable connector.inbound-auth.api-key.enabled or explicitly allow unauthenticated access."
            ));
        }

        if (apiKeyEnabled) {
            if (apiKey.path("header").asText("").trim().isEmpty()) {
                issues.add(error("routing", "CONNECTOR_API_KEY_HEADER_REQUIRED", "$.connector.inbound-auth.api-key.header", "connector inbound API key header is required when api-key.enabled=true."));
            }
            if (apiKey.path("value").asText("").trim().isEmpty()) {
                issues.add(error("routing", "CONNECTOR_API_KEY_VALUE_REQUIRED", "$.connector.inbound-auth.api-key.value", "connector inbound API key value is required when api-key.enabled=true."));
            }
        }

        String baseUrl = connector.path("upstream").path("base-url").asText("").trim();
        if (!baseUrl.isEmpty() && !isAbsoluteHttpUrl(baseUrl)) {
            issues.add(error("routing", "CONNECTOR_UPSTREAM_URL_INVALID", "$.connector.upstream.base-url", "connector.upstream.base-url must be a valid absolute http(s) URL."));
        }
    }

    private void validateAuthz(JsonNode authz, JsonNode connector, List<DraftValidationIssue> issues) {
        if (!authz.path("enabled").asBoolean(false)) {
            return;
        }

        String path = authz.path("path").asText("").trim();
        if (path.isEmpty()) {
            issues.add(error("routing", "AUTHZ_PATH_REQUIRED", "$.authz.path", "authz.path is required when authz.enabled=true."));
        } else if (!isRelativePath(path)) {
            issues.add(error("routing", "AUTHZ_PATH_INVALID", "$.authz.path", "authz.path must be a relative path starting with '/'."));
        }

        String authzBaseUrl = authz.path("upstream").path("base-url").asText("").trim();
        String connectorBaseUrl = connector.path("upstream").path("base-url").asText("").trim();
        String effectiveBaseUrl = !authzBaseUrl.isEmpty() ? authzBaseUrl : connectorBaseUrl;
        if (effectiveBaseUrl.isEmpty()) {
            issues.add(error("routing", "AUTHZ_BASE_URL_REQUIRED", "$.authz.upstream.base-url", "authz.enabled=true requires authz.upstream.base-url or connector.upstream.base-url."));
        } else if (!isAbsoluteHttpUrl(effectiveBaseUrl)) {
            issues.add(error("routing", "AUTHZ_BASE_URL_INVALID", "$.authz.upstream.base-url", "Authz upstream base URL must be a valid absolute http(s) URL."));
        }
    }

    private void validateRoute(String basePath,
                               JsonNode route,
                               JsonNode connector,
                               Map<String, SourceProjectionSource> httpDataSources,
                               List<DraftValidationIssue> issues) {
        String url = route.path("url").asText("").trim();
        String path = route.path("path").asText("").trim();
        JsonNode sourceProjection = route.get("source-projection");
        boolean sourceProjectionPresent = sourceProjection != null && !sourceProjection.isNull();
        boolean sourceProjectionValidShape = sourceProjectionPresent && sourceProjection.isObject();
        int targetCount = (url.isEmpty() ? 0 : 1) + (path.isEmpty() ? 0 : 1) + (sourceProjectionPresent ? 1 : 0);

        if (targetCount == 0) {
            issues.add(error("routing", "ROUTE_TARGET_REQUIRED", basePath, "Each action route must define exactly one of url, path, or source-projection."));
        } else if (targetCount > 1) {
            issues.add(error("routing", "ROUTE_TARGET_CONFLICT", basePath, "Action route targets are mutually exclusive; define only one of url, path, or source-projection."));
        }

        if (sourceProjectionPresent && !sourceProjectionValidShape) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_OBJECT_REQUIRED", basePath + ".source-projection", "source-projection must be an object."));
        } else if (sourceProjectionValidShape) {
            validateSourceProjectionRoute(basePath, route, sourceProjection, httpDataSources, issues);
        } else if (!url.isEmpty()) {
            if (!isAbsoluteHttpUrl(url) && !isManagedEnvironmentReference(url)) {
                issues.add(error("routing", "ROUTE_URL_INVALID", basePath + ".url",
                    "Action route url must be a valid absolute http(s) URL without path placeholders. For path parameters, use route.path with {{params.name}} and configure connector.upstream.base-url from the documented server. Remove url when switching to path."));
            }
        } else {
            String connectorBaseUrl = connector.path("upstream").path("base-url").asText("").trim();
            if (connectorBaseUrl.isEmpty()) {
                issues.add(error("routing", "ROUTE_PATH_REQUIRES_CONNECTOR_UPSTREAM", basePath + ".path", "Path-based routes require connector.upstream.base-url to be configured."));
            }
            if (!isRelativePath(path)) {
                issues.add(error("routing", "ROUTE_PATH_INVALID", basePath + ".path", "Action route path must be a relative path starting with '/'."));
            }
        }

        if (!sourceProjectionPresent) {
            String method = route.path("method").asText("").trim();
            if (method.isEmpty()) {
                issues.add(error("routing", "ROUTE_METHOD_REQUIRED", basePath + ".method", "Action route method is required."));
            } else if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS").contains(method.toUpperCase(Locale.ROOT))) {
                issues.add(warning("routing", "ROUTE_METHOD_UNRECOGNIZED", basePath + ".method", "Action route method is not part of the current supported template set: " + method));
            }
        }

        JsonNode successHttpStatus = route.path("response").path("success-http-status");
        if (!successHttpStatus.isMissingNode() && !successHttpStatus.isArray()) {
            issues.add(error("routing", "SUCCESS_STATUS_ARRAY_REQUIRED", basePath + ".response.success-http-status", "response.success-http-status must be an array of HTTP status codes."));
        } else if (successHttpStatus.isArray()) {
            for (int index = 0; index < successHttpStatus.size(); index++) {
                int status = successHttpStatus.path(index).asInt(-1);
                if (status < 100 || status > 599) {
                    issues.add(error("routing", "SUCCESS_STATUS_INVALID", basePath + ".response.success-http-status[" + index + "]", "response.success-http-status must contain valid HTTP status codes."));
                }
            }
        }
    }

    private void validateSourceProjectionRoute(String basePath,
                                               JsonNode route,
                                               JsonNode sourceProjection,
                                               Map<String, SourceProjectionSource> httpDataSources,
                                               List<DraftValidationIssue> issues) {
        String sourceRef = sourceProjection.path("source-ref").asText("").trim();
        SourceProjectionSource source = httpDataSources.get(sourceRef);
        if (sourceRef.isEmpty()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_SOURCE_REQUIRED", basePath + ".source-projection.source-ref", "source-projection.source-ref is required."));
        } else if (source == null) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_SOURCE_UNKNOWN", basePath + ".source-projection.source-ref", "source-projection.source-ref must reference a configured marketplace HTTP data source."));
        } else if (!source.enabled()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_SOURCE_DISABLED", basePath + ".source-projection.source-ref", "source-projection.source-ref must reference an enabled marketplace HTTP data source."));
        } else if (source.entityFields().isEmpty()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_ENTITY_FIELDS_REQUIRED", basePath + ".source-projection.source-ref", "source-projection requires mapped entity fields on the referenced HTTP data source."));
        }

        JsonNode filters = sourceProjection.path("filters");
        if (!filters.isMissingNode() && !filters.isArray()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTERS_ARRAY_REQUIRED", basePath + ".source-projection.filters", "source-projection.filters must be an array."));
        } else if (filters.isArray() && filters.size() > 20) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTER_LIMIT_EXCEEDED", basePath + ".source-projection.filters", "source-projection supports at most 20 filters."));
        } else if (filters.isArray()) {
            for (int index = 0; index < filters.size(); index++) {
                validateSourceProjectionFilter(
                    basePath + ".source-projection.filters[" + index + "]",
                    filters.get(index),
                    source,
                    issues
                );
            }
        }

        JsonNode outputFields = sourceProjection.path("output-fields");
        if (!outputFields.isMissingNode() && !outputFields.isArray()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_OUTPUT_FIELDS_ARRAY_REQUIRED", basePath + ".source-projection.output-fields", "source-projection.output-fields must be an array."));
        } else if (outputFields.isArray() && outputFields.size() > 100) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_OUTPUT_FIELD_LIMIT_EXCEEDED", basePath + ".source-projection.output-fields", "source-projection supports at most 100 output fields."));
        } else if (outputFields.isArray() && source != null) {
            for (int index = 0; index < outputFields.size(); index++) {
                String field = outputFields.path(index).asText("").trim();
                if (field.isEmpty() || !source.entityFields().contains(field)) {
                    issues.add(error(
                        "routing",
                        "ROUTE_SOURCE_PROJECTION_OUTPUT_FIELD_UNKNOWN",
                        basePath + ".source-projection.output-fields[" + index + "]",
                        "source-projection output fields must use mapped entity fields from the referenced HTTP data source."
                    ));
                }
            }
        }

        String limitParam = sourceProjection.path("limit-param").asText("limit").trim();
        if (!SAFE_ONCE_PARAM.matcher(limitParam).matches()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_LIMIT_PARAM_INVALID", basePath + ".source-projection.limit-param", "source-projection.limit-param must be a safe parameter identifier."));
        }

        int defaultLimit = sourceProjection.path("default-limit").asInt(10);
        int maxLimit = sourceProjection.path("max-limit").asInt(50);
        if (defaultLimit < 1 || defaultLimit > 500) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_DEFAULT_LIMIT_INVALID", basePath + ".source-projection.default-limit", "source-projection.default-limit must be between 1 and 500."));
        }
        if (maxLimit < 1 || maxLimit > 500) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_MAX_LIMIT_INVALID", basePath + ".source-projection.max-limit", "source-projection.max-limit must be between 1 and 500."));
        }
        if (defaultLimit > maxLimit) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_LIMIT_ORDER_INVALID", basePath + ".source-projection", "source-projection.default-limit must not exceed max-limit."));
        }

        int maxStalenessSeconds = sourceProjection.path("max-staleness-seconds").asInt(1800);
        if (maxStalenessSeconds < 10 || maxStalenessSeconds > 604_800) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_STALENESS_INVALID", basePath + ".source-projection.max-staleness-seconds", "source-projection.max-staleness-seconds must be between 10 and 604800."));
        }

        if (sourceProjection.has("require-successful-sync")
            && !sourceProjection.path("require-successful-sync").isBoolean()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_SYNC_REQUIREMENT_INVALID", basePath + ".source-projection.require-successful-sync", "source-projection.require-successful-sync must be a boolean."));
        }

        boolean providerOnlySettingsPresent = !route.path("connection-profile-ref").asText("").trim().isEmpty()
            || !route.path("protected-resource-binding-ref").asText("").trim().isEmpty()
            || !route.path("idempotency-header").asText("").trim().isEmpty()
            || (route.path("headers").isObject() && !route.path("headers").isEmpty())
            || (route.path("trusted-resource-placements").isArray() && !route.path("trusted-resource-placements").isEmpty())
            || (route.path("required-capability-grants").isArray() && !route.path("required-capability-grants").isEmpty())
            || (route.path("request").path("query").isObject() && !route.path("request").path("query").isEmpty())
            || (route.path("request").has("body") && !route.path("request").path("body").isNull());
        if (providerOnlySettingsPresent) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_PROVIDER_SETTINGS_CONFLICT", basePath, "source-projection routes cannot contain provider or HTTP request settings."));
        }
    }

    private void validateSourceProjectionFilter(String path,
                                                JsonNode filter,
                                                SourceProjectionSource source,
                                                List<DraftValidationIssue> issues) {
        if (!filter.isObject()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTER_OBJECT_REQUIRED", path, "Each source-projection filter must be an object."));
            return;
        }
        String param = filter.path("param").asText("").trim();
        if (!SAFE_ONCE_PARAM.matcher(param).matches()) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTER_PARAM_INVALID", path + ".param", "Source-projection filter param must be a safe parameter identifier."));
        }
        JsonNode fields = filter.path("fields");
        if (!fields.isArray() || fields.isEmpty() || fields.size() > 10) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTER_FIELDS_INVALID", path + ".fields", "Source-projection filter fields must contain between 1 and 10 mapped entity fields."));
        } else if (source != null) {
            for (int index = 0; index < fields.size(); index++) {
                String field = fields.path(index).asText("").trim();
                if (field.isEmpty() || !source.entityFields().contains(field)) {
                    issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTER_FIELD_UNKNOWN", path + ".fields[" + index + "]", "Source-projection filter fields must use mapped entity fields from the referenced HTTP data source."));
                }
            }
        }
        String operator = filter.path("operator").asText("EQUALS_IGNORE_CASE").trim().toUpperCase(Locale.ROOT);
        Set<String> supportedOperators = Set.of(
            "EQUALS_IGNORE_CASE",
            "NUMBER_LESS_THAN_OR_EQUAL",
            "ANY_TOKEN_EQUALS_IGNORE_CASE"
        );
        if (!supportedOperators.contains(operator)) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_FILTER_OPERATOR_UNSUPPORTED", path + ".operator", "Source-projection filter operator is unsupported."));
        } else if ("NUMBER_LESS_THAN_OR_EQUAL".equals(operator) && (!fields.isArray() || fields.size() != 1)) {
            issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_NUMERIC_FILTER_FIELD_COUNT_INVALID", path + ".fields", "Numeric source-projection filters require exactly one field."));
        } else if ("ANY_TOKEN_EQUALS_IGNORE_CASE".equals(operator)) {
            String delimiter = filter.path("token-delimiter").asText(",");
            if (delimiter.isEmpty() || delimiter.length() > 10) {
                issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_TOKEN_DELIMITER_INVALID", path + ".token-delimiter", "Token filter delimiter must contain 1 to 10 characters."));
            }
        }
        JsonNode absentValues = filter.path("absent-values");
        if (!absentValues.isMissingNode()) {
            if (!absentValues.isArray() || absentValues.size() > 20) {
                issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_ABSENT_VALUES_INVALID", path + ".absent-values", "Source-projection absent-values must be an array with at most 20 entries."));
                return;
            }
            for (int index = 0; index < absentValues.size(); index++) {
                JsonNode absentValue = absentValues.get(index);
                String value = absentValue != null && absentValue.isTextual() ? absentValue.asText().trim() : "";
                if (value.isEmpty() || value.length() > 100) {
                    issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_ABSENT_VALUE_INVALID", path + ".absent-values[" + index + "]", "Source-projection absent values must be non-blank strings of 100 characters or fewer."));
                    continue;
                }
                if ("NUMBER_LESS_THAN_OR_EQUAL".equals(operator)) {
                    try {
                        new BigDecimal(value);
                    } catch (NumberFormatException exception) {
                        issues.add(error("routing", "ROUTE_SOURCE_PROJECTION_NUMERIC_ABSENT_VALUE_INVALID", path + ".absent-values[" + index + "]", "Numeric source-projection absent values must be numeric."));
                    }
                }
            }
        }
    }

    private Map<String, SourceProjectionSource> marketplaceHttpDataSources(JsonNode marketplaceDatasetNode) {
        Map<String, SourceProjectionSource> sources = new LinkedHashMap<>();
        JsonNode datasets = marketplaceDatasetNode.path("datasets");
        if (!datasets.isArray()) {
            return sources;
        }
        for (JsonNode dataset : datasets) {
            JsonNode source = dataset.path("syncConnector").path("httpSource");
            String sourceId = source.path("sourceId").asText("").trim();
            if (!sourceId.isEmpty()) {
                Set<String> entityFields = new HashSet<>();
                JsonNode mappedFields = source.path("mapping").path("entityFields");
                if (mappedFields.isObject()) {
                    mappedFields.fieldNames().forEachRemaining(entityFields::add);
                }
                sources.put(
                    sourceId,
                    new SourceProjectionSource(source.path("enabled").asBoolean(true), Set.copyOf(entityFields))
                );
            }
        }
        return sources;
    }

    private JsonNode mergeRouteNodes(JsonNode baseRoute, JsonNode overrideRoute) {
        if (!(baseRoute instanceof com.fasterxml.jackson.databind.node.ObjectNode baseObject)) {
            return overrideRoute;
        }
        if (!(overrideRoute instanceof com.fasterxml.jackson.databind.node.ObjectNode overrideObject)) {
            return baseRoute;
        }
        com.fasterxml.jackson.databind.node.ObjectNode merged = baseObject.deepCopy();
        mergeInto(merged, overrideObject);
        if (overrideObject.has("source-projection") && !overrideObject.path("source-projection").isNull()) {
            merged.remove(List.of("url", "path"));
        } else if (overrideObject.has("url") && !overrideObject.path("url").asText("").trim().isEmpty()) {
            merged.remove(List.of("path", "source-projection"));
        } else if (overrideObject.has("path") && !overrideObject.path("path").asText("").trim().isEmpty()) {
            merged.remove(List.of("url", "source-projection"));
        }
        return merged;
    }

    private void mergeInto(com.fasterxml.jackson.databind.node.ObjectNode target,
                           com.fasterxml.jackson.databind.node.ObjectNode source) {
        source.fields().forEachRemaining(entry -> {
            JsonNode existing = target.get(entry.getKey());
            JsonNode overrideValue = entry.getValue();
            if (existing instanceof com.fasterxml.jackson.databind.node.ObjectNode existingObject
                && overrideValue instanceof com.fasterxml.jackson.databind.node.ObjectNode overrideObject) {
                mergeInto(existingObject, overrideObject);
                return;
            }
            target.set(entry.getKey(), overrideValue.deepCopy());
        });
    }

    private void validateProviders(JsonNode providerNode, JsonNode promptNode, List<DraftValidationIssue> issues) {
        validateRequiredString(providerNode, "llmProvider", "providers", issues);
        validateRequiredString(providerNode, "embeddingProvider", "providers", issues);
        validateRequiredString(providerNode, "vectorStrategy", "providers", issues);
        validateRequiredString(providerNode, "runtimeProfile", "providers", issues);
        validateRequiredString(providerNode, "connectorProfile", "providers", issues);

        String llmProvider = providerNode.path("llmProvider").asText("").trim();
        if (!llmProvider.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_LLM_PROVIDERS.contains(llmProvider.toLowerCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_LLM_PROVIDER",
                "$.llmProvider",
                "llmProvider must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_LLM_PROVIDERS + "."
            ));
        }

        String embeddingProvider = providerNode.path("embeddingProvider").asText("").trim();
        if (!embeddingProvider.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_EMBEDDING_PROVIDERS.contains(embeddingProvider.toLowerCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_EMBEDDING_PROVIDER",
                "$.embeddingProvider",
                "embeddingProvider must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_EMBEDDING_PROVIDERS + "."
            ));
        }

        String vectorStrategy = providerNode.path("vectorStrategy").asText("").trim();
        if (!vectorStrategy.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_VECTOR_STRATEGIES.contains(vectorStrategy.toLowerCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_VECTOR_STRATEGY",
                "$.vectorStrategy",
                "vectorStrategy must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_VECTOR_STRATEGIES + "."
            ));
        }

        String vectorProvisioningMode = providerNode.path("vectorProvisioningMode").asText("").trim();
        if (!vectorProvisioningMode.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_VECTOR_PROVISIONING_MODES.contains(
                vectorProvisioningMode.toUpperCase(Locale.ROOT)
            )) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_VECTOR_PROVISIONING_MODE",
                "$.vectorProvisioningMode",
                "vectorProvisioningMode must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_VECTOR_PROVISIONING_MODES + "."
            ));
        }
        String effectiveVectorProvisioningMode = ManagedDeploymentProfileCatalog.resolveVectorProvisioningMode(providerNode);
        if (!vectorStrategy.isEmpty()
            && !ManagedDeploymentProfileCatalog.supportsVectorProvisioningMode(vectorStrategy, effectiveVectorProvisioningMode)) {
            issues.add(error(
                "providers",
                "VECTOR_PROVISIONING_MODE_INVALID",
                "$.vectorProvisioningMode",
                ManagedDeploymentProfileCatalog.vectorProvisioningModeGuidance(vectorStrategy)
            ));
        }

        String vectorStoragePosture = providerNode.path("vectorStoragePosture").asText("").trim();
        if (!vectorStoragePosture.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_VECTOR_STORAGE_POSTURES.contains(
                vectorStoragePosture.toUpperCase(Locale.ROOT)
            )) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_VECTOR_STORAGE_POSTURE",
                "$.vectorStoragePosture",
                "vectorStoragePosture must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_VECTOR_STORAGE_POSTURES + "."
            ));
        }

        String effectiveVectorStoragePosture = ManagedDeploymentProfileCatalog.resolveVectorStoragePosture(providerNode);
        if (ManagedDeploymentProfileCatalog.supportsLocalManagedVector(vectorStrategy)
            && !ManagedDeploymentProfileCatalog.VECTOR_STORAGE_POSTURE_EMBEDDED.equals(effectiveVectorStoragePosture)) {
            issues.add(error(
                "providers",
                "EMBEDDED_VECTOR_STORAGE_REQUIRED",
                "$.vectorStoragePosture",
                "Local vector backends require vectorStoragePosture=EMBEDDED."
            ));
        }
        if (ManagedDeploymentProfileCatalog.supportsExternalExistingVector(vectorStrategy)
            && ManagedDeploymentProfileCatalog.VECTOR_STORAGE_POSTURE_EMBEDDED.equals(effectiveVectorStoragePosture)) {
            issues.add(error(
                "providers",
                "EMBEDDED_VECTOR_STORAGE_UNSUPPORTED",
                "$.vectorStoragePosture",
                "External vector backends require vectorStoragePosture=DEDICATED or SHARED."
            ));
        }
        if (ManagedDeploymentProfileCatalog.VECTOR_STORAGE_POSTURE_SHARED.equals(effectiveVectorStoragePosture)) {
            if (!ManagedDeploymentProfileCatalog.supportsSharedVectorStorage(vectorStrategy, effectiveVectorProvisioningMode)) {
                issues.add(error(
                    "providers",
                    "SHARED_VECTOR_STORAGE_UNSUPPORTED",
                    "$.vectorStoragePosture",
                    "Shared vector storage requires a shared-storage-capable provider and supported provisioning mode."
                ));
            }
            if (ManagedDeploymentProfileCatalog.VECTOR_PROVISIONING_MODE_PLATFORM_MANAGED.equals(effectiveVectorProvisioningMode)
                && ManagedDeploymentProfileCatalog.managedVectorProvisioningRequested(providerNode)
                && !ManagedDeploymentProfileCatalog.supportsPlatformManagedSharedVectorStorage(
                    vectorStrategy,
                    effectiveVectorProvisioningMode
                )) {
                issues.add(error(
                    "providers",
                    "SHARED_VECTOR_STORAGE_MANAGED_PROVISIONING_UNSUPPORTED",
                    "$.vectorStoragePosture",
                    "Platform-managed shared vector storage is currently supported only for Qdrant Cloud."
                ));
            }
        }

        String runtimeProfile = providerNode.path("runtimeProfile").asText("").trim();
        if (!runtimeProfile.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_RUNTIME_PROFILES.contains(runtimeProfile.toLowerCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_RUNTIME_PROFILE",
                "$.runtimeProfile",
                "runtimeProfile must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_RUNTIME_PROFILES + "."
            ));
        }

        if (providerNode.has("connectorPlacement")
            && !Set.of("SEPARATE", "EMBEDDED").contains(providerNode.path("connectorPlacement").asText(""))) {
            issues.add(error("providers", "INVALID_CONNECTOR_PLACEMENT", "$.connectorPlacement",
                "Choose SEPARATE or EMBEDDED connector placement."));
        }
        String connectorProfile = providerNode.path("connectorProfile").asText("").trim();
        if (!connectorProfile.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_CONNECTOR_PROFILES.contains(connectorProfile.toLowerCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_CONNECTOR_PROFILE",
                "$.connectorProfile",
                "connectorProfile must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_CONNECTOR_PROFILES + "."
            ));
        }

        String embeddingServiceMode = providerNode.path("embeddingServiceMode").asText("").trim();
        if (!embeddingServiceMode.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_INFERENCE_SERVICE_MODES.contains(embeddingServiceMode.toUpperCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                "UNSUPPORTED_EMBEDDING_SERVICE_MODE",
                "$.embeddingServiceMode",
                "embeddingServiceMode must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_INFERENCE_SERVICE_MODES + "."
            ));
        }

        validateAzureProviders(providerNode, issues);
        validateProviderBaseUrls(providerNode, issues);
        validatePurposeSpecificLlmProviders(providerNode, issues);
        validateOrchestrationModeOverrides(providerNode, issues);
        validateDecisionRecovery(providerNode, issues);
        try { DeploymentConversationalAutonomyConfig.validate(providerNode); }
        catch (IllegalArgumentException invalid) {
            issues.add(error("providers", "CONVERSATIONAL_AUTONOMY_INVALID", "$.conversationalAutonomy", invalid.getMessage()));
        }
        try {
            KnowledgeRetrievalSettings.runtimeEnvironment(providerNode, promptNode);
        } catch (IllegalArgumentException invalid) {
            issues.add(error("providers", "KNOWLEDGE_RETRIEVAL_INVALID", "$.knowledgeRetrieval", invalid.getMessage()));
        }
        validateProviderTuning(providerNode, issues);
        validateOpenAiProvider(providerNode, issues);
        validateAnthropicProvider(providerNode, issues);
        validateOnnxProvider(providerNode, issues);
        validateQdrantVectorProvider(providerNode, issues);
        validatePineconeVectorProvider(providerNode, issues);
        validateWeaviateVectorProvider(providerNode, issues);
        validateMilvusVectorProvider(providerNode, issues);
    }

    private void validateOrchestrationModeOverrides(JsonNode providerNode,
                                                    List<DraftValidationIssue> issues) {
        JsonNode overrides = providerNode.path("orchestrationModeOverrides");
        if (overrides.isMissingNode() || overrides.isNull()) {
            return;
        }
        if (!overrides.isObject()) {
            issues.add(error(
                "providers",
                "ORCHESTRATION_MODE_OVERRIDES_OBJECT_REQUIRED",
                "$.orchestrationModeOverrides",
                "orchestrationModeOverrides must be an object."
            ));
            return;
        }
        Iterator<String> modes = overrides.fieldNames();
        while (modes.hasNext()) {
            String mode = modes.next();
            if (!"executor".equals(mode)) {
                issues.add(error(
                    "providers",
                    "ORCHESTRATION_MODE_OVERRIDE_UNSUPPORTED",
                    "$.orchestrationModeOverrides." + mode,
                    "Only the executor orchestration mode currently accepts deployment-owned overrides."
                ));
            }
        }

        JsonNode executor = overrides.path("executor");
        if (executor.isMissingNode() || executor.isNull()) {
            return;
        }
        if (!executor.isObject()) {
            issues.add(error(
                "providers",
                "EXECUTOR_MODE_OVERRIDE_OBJECT_REQUIRED",
                "$.orchestrationModeOverrides.executor",
                "The executor orchestration mode override must be an object."
            ));
            return;
        }
        executor.fieldNames().forEachRemaining(field -> {
            if (!Set.of("vectorSpaceSelectionRequired", "knowledgeBaseOverviewEnabled", "rag", "readActionResolution", "semanticRecovery").contains(field)) {
                issues.add(error(
                    "providers",
                    "EXECUTOR_MODE_OVERRIDE_FIELD_UNSUPPORTED",
                    "$.orchestrationModeOverrides.executor." + field,
                    "Only vectorSpaceSelectionRequired, knowledgeBaseOverviewEnabled, rag, readActionResolution and semanticRecovery may be overridden for executor mode."
                ));
            }
        });

        JsonNode vectorSpaceSelectionRequired = executor.path("vectorSpaceSelectionRequired");
        if (!vectorSpaceSelectionRequired.isMissingNode()
            && !vectorSpaceSelectionRequired.isNull()
            && !vectorSpaceSelectionRequired.isBoolean()) {
            issues.add(error(
                "providers",
                "VECTOR_SPACE_SELECTION_REQUIRED_BOOLEAN_REQUIRED",
                "$.orchestrationModeOverrides.executor.vectorSpaceSelectionRequired",
                "vectorSpaceSelectionRequired must be a boolean."
            ));
        }

        JsonNode knowledgeBaseOverviewEnabled = executor.path("knowledgeBaseOverviewEnabled");
        if (!knowledgeBaseOverviewEnabled.isMissingNode()
            && !knowledgeBaseOverviewEnabled.isNull()
            && !knowledgeBaseOverviewEnabled.isBoolean()) {
            issues.add(error(
                "providers",
                "KNOWLEDGE_BASE_OVERVIEW_ENABLED_BOOLEAN_REQUIRED",
                "$.orchestrationModeOverrides.executor.knowledgeBaseOverviewEnabled",
                "knowledgeBaseOverviewEnabled must be a boolean."
            ));
        }

        JsonNode rag = executor.path("rag");
        if (!rag.isMissingNode() && !rag.isNull()) {
            validateExecutorRagOverride(rag, issues);
        }

        JsonNode readAction = executor.path("readActionResolution");
        if (!readAction.isMissingNode() && !readAction.isNull()) {
            validateReadActionResolutionOverride(readAction, issues);
        }

        JsonNode semanticRecovery = executor.path("semanticRecovery");
        if (!semanticRecovery.isMissingNode() && !semanticRecovery.isNull()) {
            validateSemanticRecoveryOverride(semanticRecovery, issues);
        }

        // Named fan-out recovery requires an explicit operator-owned retrieval execution budget.
        if ("BOUNDED_ALLOWED_FAN_OUT".equalsIgnoreCase(semanticRecovery.path("missingVectorSpace").asText("").trim())
            && (!rag.path("fanoutEnabled").isBoolean()
                || !rag.path("fanoutEnabled").booleanValue()
                || !isValidExecutorRagMaxSpaces(rag.path("maxSpaces")))) {
            issues.add(error(
                "providers",
                "EXECUTOR_RAG_FANOUT_BUDGET_REQUIRED",
                "$.orchestrationModeOverrides.executor.semanticRecovery.missingVectorSpace",
                "BOUNDED_ALLOWED_FAN_OUT requires explicit rag.fanoutEnabled=true and rag.maxSpaces between 1 and 12 to bound retrieval execution."
            ));
        }
    }

    private void validateDecisionRecovery(JsonNode provider, List<DraftValidationIssue> issues) {
        JsonNode recovery = provider.path("decisionRecovery");
        if (recovery.isMissingNode()) return;
        if (!recovery.isObject()) {
            issues.add(error("providers", "DECISION_RECOVERY_OBJECT_REQUIRED", "$.decisionRecovery",
                "Internal decision recovery must be an object."));
            return;
        }
        for (String field : List.of("maxRepairRounds", "repairAdmissionTimeoutMs")) {
            JsonNode value = recovery.path(field);
            if (value.isMissingNode()) continue;
            int min = "maxRepairRounds".equals(field) ? 0 : 1000;
            int max = "maxRepairRounds".equals(field) ? 10 : 300000;
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max)
                issues.add(error("providers", "DECISION_RECOVERY_LIMIT_INVALID", "$.decisionRecovery." + field,
                    field + " must be a whole number from " + min + " to " + max + "."));
        }
    }

    private void validateExecutorRagOverride(JsonNode rag,
                                             List<DraftValidationIssue> issues) {
        String basePath = "$.orchestrationModeOverrides.executor.rag";
        if (!rag.isObject()) {
            issues.add(error(
                "providers",
                "EXECUTOR_RAG_OVERRIDE_OBJECT_REQUIRED",
                basePath,
                "rag must be an object."
            ));
            return;
        }
        rag.fieldNames().forEachRemaining(field -> {
            if (!Set.of("fanoutEnabled", "maxSpaces").contains(field)) {
                issues.add(error(
                    "providers",
                    "EXECUTOR_RAG_OVERRIDE_FIELD_UNSUPPORTED",
                    basePath + "." + field,
                    "Only fanoutEnabled and maxSpaces may be overridden; retrieval allowlists are generated from authorized sources."
                ));
            }
        });
        JsonNode fanoutEnabled = rag.path("fanoutEnabled");
        if (!fanoutEnabled.isMissingNode() && !fanoutEnabled.isNull() && !fanoutEnabled.isBoolean()) {
            issues.add(error(
                "providers",
                "EXECUTOR_RAG_FANOUT_ENABLED_BOOLEAN_REQUIRED",
                basePath + ".fanoutEnabled",
                "fanoutEnabled must be a boolean."
            ));
        }
        JsonNode maxSpaces = rag.path("maxSpaces");
        if (!maxSpaces.isMissingNode() && !maxSpaces.isNull() && !isValidExecutorRagMaxSpaces(maxSpaces)) {
            issues.add(error(
                "providers",
                "EXECUTOR_RAG_MAX_SPACES_INVALID",
                basePath + ".maxSpaces",
                "maxSpaces must be an integer between 1 and 12."
            ));
        }
    }

    private boolean isValidExecutorRagMaxSpaces(JsonNode maxSpaces) {
        return maxSpaces.isIntegralNumber() && maxSpaces.canConvertToInt()
            && maxSpaces.intValue() >= 1 && maxSpaces.intValue() <= 12;
    }

    private void validateReadActionResolutionOverride(JsonNode readAction,
                                                      List<DraftValidationIssue> issues) {
        String basePath = "$.orchestrationModeOverrides.executor.readActionResolution";
        if (!readAction.isObject()) {
            issues.add(error(
                "providers",
                "READ_ACTION_RESOLUTION_OVERRIDE_OBJECT_REQUIRED",
                basePath,
                "readActionResolution must be an object."
            ));
            return;
        }
        readAction.fieldNames().forEachRemaining(field -> {
            if (!Set.of("planningMode", "maxIterations", "maxPlannerContextChars",
                "maxActionEvidenceCharsPerAction", "maxActionEvidenceItems", "ragCooperationMode").contains(field)) {
                issues.add(error(
                    "providers",
                    "READ_ACTION_RESOLUTION_OVERRIDE_FIELD_UNSUPPORTED",
                    basePath + "." + field,
                    "Only planningMode, maxIterations, maxPlannerContextChars, maxActionEvidenceCharsPerAction, maxActionEvidenceItems and ragCooperationMode may be overridden."
                ));
            }
        });

        validateOptionalEnum(
            readAction,
            "planningMode",
            SUPPORTED_READ_ACTION_PLANNING_MODES,
            "READ_ACTION_RESOLUTION_PLANNING_MODE_INVALID",
            basePath,
            issues
        );
        validateOptionalEnum(
            readAction,
            "ragCooperationMode",
            SUPPORTED_READ_ACTION_RAG_COOPERATION_MODES,
            "READ_ACTION_RESOLUTION_RAG_COOPERATION_MODE_INVALID",
            basePath,
            issues
        );
        JsonNode maxIterations = readAction.path("maxIterations");
        if (!maxIterations.isMissingNode() && !maxIterations.isNull()
            && (!maxIterations.isIntegralNumber() || maxIterations.asInt() < 1 || maxIterations.asInt() > 5)) {
            issues.add(error(
                "providers",
                "READ_ACTION_RESOLUTION_MAX_ITERATIONS_INVALID",
                basePath + ".maxIterations",
                "maxIterations must be an integer between 1 and 5."
            ));
        }
        // Operator-owned execution budgets, not validation of the model's semantic decisions.
        validateReadActionResolutionBudget(readAction, "maxPlannerContextChars", Integer.MAX_VALUE,
            "READ_ACTION_RESOLUTION_MAX_PLANNER_CONTEXT_CHARS_INVALID", basePath, issues);
        validateReadActionResolutionBudget(readAction, "maxActionEvidenceCharsPerAction", Integer.MAX_VALUE,
            "READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_CHARS_PER_ACTION_INVALID", basePath, issues);
        validateReadActionResolutionBudget(readAction, "maxActionEvidenceItems", 100,
            "READ_ACTION_RESOLUTION_MAX_ACTION_EVIDENCE_ITEMS_INVALID", basePath, issues);
    }

    private void validateReadActionResolutionBudget(JsonNode readAction,
                                                    String field,
                                                    int maximum,
                                                    String code,
                                                    String basePath,
                                                    List<DraftValidationIssue> issues) {
        JsonNode value = readAction.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()
            || value.intValue() < 1 || value.intValue() > maximum) {
            issues.add(error(
                "providers",
                code,
                basePath + "." + field,
                field + " must be an integer between 1 and " + maximum + "."
            ));
        }
    }

    private void validateSemanticRecoveryOverride(JsonNode semanticRecovery,
                                                   List<DraftValidationIssue> issues) {
        String basePath = "$.orchestrationModeOverrides.executor.semanticRecovery";
        if (!semanticRecovery.isObject()) {
            issues.add(error(
                "providers",
                "SEMANTIC_RECOVERY_OVERRIDE_OBJECT_REQUIRED",
                basePath,
                "semanticRecovery must be an object."
            ));
            return;
        }
        semanticRecovery.fieldNames().forEachRemaining(field -> {
            Set<String> supported = SUPPORTED_SEMANTIC_RECOVERY_VALUES.get(field);
            if (supported == null) {
                issues.add(error(
                    "providers",
                    "SEMANTIC_RECOVERY_OVERRIDE_FIELD_UNSUPPORTED",
                    basePath + "." + field,
                    "Unsupported semantic recovery decision point."
                ));
                return;
            }
            validateOptionalEnum(
                semanticRecovery,
                field,
                supported,
                "SEMANTIC_RECOVERY_POLICY_INVALID",
                basePath,
                issues
            );
        });
    }

    private void validateOptionalEnum(JsonNode node,
                                      String field,
                                      Set<String> supported,
                                      String code,
                                      String basePath,
                                      List<DraftValidationIssue> issues) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        String normalized = value.isTextual()
            ? value.asText("").trim().toUpperCase(Locale.ROOT)
            : "";
        if (!supported.contains(normalized)) {
            issues.add(error(
                "providers",
                code,
                basePath + "." + field,
                field + " must be one of " + supported + "."
            ));
        }
    }

    private void validateAzureProviders(JsonNode providerNode, List<DraftValidationIssue> issues) {
        String embeddingProvider = ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerNode);
        boolean azureLlm = ManagedDeploymentProfileCatalog.usesLlmProvider(providerNode, ManagedDeploymentProfileCatalog.LLM_PROVIDER_AZURE);
        boolean azureEmbedding = ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_AZURE.equals(embeddingProvider);

        if ((azureLlm || azureEmbedding) && ManagedDeploymentProfileCatalog.azureEndpoint(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "AZURE_ENDPOINT_REQUIRED",
                "$.azureEndpoint",
                "azureEndpoint is required when Azure is selected for LLM or embeddings."
            ));
        }
        if (azureLlm && ManagedDeploymentProfileCatalog.azureDeploymentName(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "AZURE_DEPLOYMENT_NAME_REQUIRED",
                "$.azureDeploymentName",
                "azureDeploymentName is required when llmProvider=azure."
            ));
        }
        if (azureEmbedding && ManagedDeploymentProfileCatalog.azureEmbeddingDeploymentName(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "AZURE_EMBEDDING_DEPLOYMENT_NAME_REQUIRED",
                "$.azureEmbeddingDeploymentName",
                "azureEmbeddingDeploymentName is required when embeddingProvider=azure."
            ));
        }
        if (!ManagedDeploymentProfileCatalog.azureEndpoint(providerNode).isBlank()
            && !isAbsoluteHttpUrl(ManagedDeploymentProfileCatalog.azureEndpoint(providerNode))) {
            issues.add(error(
                "providers",
                "AZURE_ENDPOINT_INVALID",
                "$.azureEndpoint",
                "azureEndpoint must be a valid absolute http(s) URL."
            ));
        }
    }

    private void validateProviderBaseUrls(JsonNode providerNode, List<DraftValidationIssue> issues) {
        validateOptionalAbsoluteHttpUrl(providerNode, "openaiBaseUrl", "OPENAI_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "openaiEmbeddingBaseUrl", "OPENAI_EMBEDDING_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "anthropicBaseUrl", "ANTHROPIC_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "cohereBaseUrl", "COHERE_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "geminiBaseUrl", "GEMINI_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "embeddingBaseUrl", "EMBEDDING_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "azureEmbeddingEndpoint", "AZURE_EMBEDDING_ENDPOINT_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "orchestrationBaseUrl", "ORCHESTRATION_BASE_URL_INVALID", issues);
        validateOptionalAbsoluteHttpUrl(providerNode, "generationBaseUrl", "GENERATION_BASE_URL_INVALID", issues);
        validateManagedServiceRef(providerNode, "orchestrationManagedServiceRef", "ORCHESTRATION", ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerNode), issues);
        validateManagedServiceRef(providerNode, "generationManagedServiceRef", "GENERATION", ManagedDeploymentProfileCatalog.generationLlmProvider(providerNode), issues);
        validateManagedServiceRef(providerNode, "embeddingManagedServiceRef", "EMBEDDING", ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerNode), issues);
        validateManagedEndpointProfile(providerNode, "orchestrationEndpointProfile", ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerNode), issues);
        validateManagedEndpointProfile(providerNode, "generationEndpointProfile", ManagedDeploymentProfileCatalog.generationLlmProvider(providerNode), issues);
        validateManagedEndpointProfile(providerNode, "embeddingEndpointProfile", ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerNode), issues);
    }

    private void validatePurposeSpecificLlmProviders(JsonNode providerNode, List<DraftValidationIssue> issues) {
        validateOptionalProviderSelection(providerNode, "orchestrationLlmProvider", "ORCHESTRATION_PROVIDER_INVALID", issues);
        validateOptionalProviderSelection(providerNode, "generationLlmProvider", "GENERATION_PROVIDER_INVALID", issues);
        validatePurposeSpecificLlmOverride(providerNode, "orchestration", ManagedDeploymentProfileCatalog.orchestrationLlmProvider(providerNode), issues);
        validatePurposeSpecificLlmOverride(providerNode, "generation", ManagedDeploymentProfileCatalog.generationLlmProvider(providerNode), issues);
    }

    private void validatePurposeSpecificLlmOverride(JsonNode providerNode,
                                                    String purpose,
                                                    String provider,
                                                    List<DraftValidationIssue> issues) {
        if (provider.isBlank()) {
            return;
        }
        String baseUrlField = purpose + "BaseUrl";
        String deploymentField = purpose + "DeploymentName";
        String apiVersionField = purpose + "ApiVersion";
        String baseUrl = text(providerNode, baseUrlField);
        switch (provider) {
            case ManagedDeploymentProfileCatalog.LLM_PROVIDER_OPENAI,
                ManagedDeploymentProfileCatalog.LLM_PROVIDER_ANTHROPIC,
                ManagedDeploymentProfileCatalog.LLM_PROVIDER_COHERE,
                ManagedDeploymentProfileCatalog.LLM_PROVIDER_GEMINI -> {
                if (!baseUrl.isBlank() && !isAbsoluteHttpUrl(baseUrl)) {
                    issues.add(error(
                        "providers",
                        purpose.toUpperCase(Locale.ROOT) + "_BASE_URL_INVALID",
                        "$." + baseUrlField,
                        baseUrlField + " must be a valid absolute http(s) URL."
                    ));
                }
            }
            case ManagedDeploymentProfileCatalog.LLM_PROVIDER_AZURE -> {
                if (!baseUrl.isBlank() && !isAbsoluteHttpUrl(baseUrl)) {
                    issues.add(error(
                        "providers",
                        purpose.toUpperCase(Locale.ROOT) + "_AZURE_ENDPOINT_INVALID",
                        "$." + baseUrlField,
                        baseUrlField + " must be a valid absolute http(s) URL."
                    ));
                }
                if (baseUrl.isBlank() && ManagedDeploymentProfileCatalog.azureEndpoint(providerNode).isBlank()) {
                    issues.add(error(
                        "providers",
                        purpose.toUpperCase(Locale.ROOT) + "_AZURE_ENDPOINT_REQUIRED",
                        "$." + baseUrlField,
                        baseUrlField + " or azureEndpoint is required when " + purpose + "LlmProvider=azure."
                    ));
                }
                if (text(providerNode, deploymentField).isBlank()
                    && ManagedDeploymentProfileCatalog.azureDeploymentName(providerNode).isBlank()) {
                    issues.add(error(
                        "providers",
                        purpose.toUpperCase(Locale.ROOT) + "_AZURE_DEPLOYMENT_REQUIRED",
                        "$." + deploymentField,
                        deploymentField + " or azureDeploymentName is required when " + purpose + "LlmProvider=azure."
                    ));
                }
                String apiVersion = text(providerNode, apiVersionField);
                if (!apiVersion.isBlank() && apiVersion.length() > 100) {
                    issues.add(error(
                        "providers",
                        purpose.toUpperCase(Locale.ROOT) + "_AZURE_API_VERSION_INVALID",
                        "$." + apiVersionField,
                        apiVersionField + " must be a reasonable API version string."
                    ));
                }
            }
            default -> {
            }
        }
    }

    private void validateManagedEndpointProfile(JsonNode providerNode,
                                                String fieldName,
                                                String selectedProvider,
                                                List<DraftValidationIssue> issues) {
        String endpointProfile = text(providerNode, fieldName);
        if (endpointProfile.isBlank() || platformManagedInferenceEndpointService == null) {
            return;
        }
        if (skipDedicatedEmbeddingServiceValidation(providerNode, fieldName, endpointProfile)) {
            return;
        }
        try {
            var endpoint = platformManagedInferenceEndpointService.requireActive(endpointProfile);
            String expectedProvider = selectedProvider == null ? "" : selectedProvider.trim().toLowerCase(Locale.ROOT);
            String actualProvider = endpoint.getProviderType() == null ? "" : endpoint.getProviderType().trim().toLowerCase(Locale.ROOT);
            if (!expectedProvider.isBlank() && !actualProvider.isBlank() && !expectedProvider.equals(actualProvider)) {
                issues.add(error(
                    "providers",
                    fieldName.toUpperCase(Locale.ROOT) + "_PROVIDER_MISMATCH",
                    "$." + fieldName,
                    "Endpoint profile '" + endpointProfile + "' uses provider '" + endpoint.getProviderType()
                        + "' but the deployment selects '" + selectedProvider + "'."
                ));
            }
        } catch (Exception ex) {
            issues.add(error(
                "providers",
                fieldName.toUpperCase(Locale.ROOT) + "_UNKNOWN",
                "$." + fieldName,
                ex.getMessage()
            ));
        }
    }

    private void validateManagedServiceRef(JsonNode providerNode,
                                           String fieldName,
                                           String purpose,
                                           String selectedProvider,
                                           List<DraftValidationIssue> issues) {
        String serviceRef = text(providerNode, fieldName);
        if (serviceRef.isBlank() || platformManagedInferenceServiceService == null) {
            return;
        }
        if (skipDedicatedEmbeddingServiceValidation(providerNode, fieldName, serviceRef)) {
            return;
        }
        try {
            platformManagedInferenceServiceService.requireActiveEndpointForService(serviceRef, purpose, selectedProvider);
        } catch (Exception ex) {
            issues.add(error(
                "providers",
                fieldName.toUpperCase(Locale.ROOT) + "_UNKNOWN",
                "$." + fieldName,
                ex.getMessage()
            ));
        }
    }

    private boolean skipDedicatedEmbeddingServiceValidation(JsonNode providerNode,
                                                            String fieldName,
                                                            String value) {
        if (!"embeddingManagedServiceRef".equals(fieldName) && !"embeddingEndpointProfile".equals(fieldName)) {
            return false;
        }
        if (ManagedDeploymentProfileCatalog.dedicatedEmbeddingServiceRequested(providerNode)) {
            return true;
        }
        if ("embeddingManagedServiceRef".equals(fieldName) && value.startsWith("dedicated-embedding-")) {
            return true;
        }
        return "embeddingEndpointProfile".equals(fieldName)
            && value.startsWith("dep-")
            && value.endsWith("-embedding-worker");
    }

    private void validateProviderTuning(JsonNode providerNode, List<DraftValidationIssue> issues) {
        validateBooleanIfPresent(providerNode, "enableFallback", "ENABLE_FALLBACK_BOOLEAN_REQUIRED", issues);

        validateBooleanIfPresent(providerNode, "openaiValidateOnStartup", "OPENAI_VALIDATE_ON_STARTUP_BOOLEAN_REQUIRED", issues);
        validatePositiveInteger(providerNode, "openaiMaxTokens", "providers", issues);
        validatePositiveInteger(providerNode, "openaiTimeout", "providers", issues);
        validatePositiveInteger(providerNode, "openaiPriority", "providers", issues);
        validateTemperature(providerNode, "openaiTemperature", "OPENAI_TEMPERATURE_INVALID", issues);

        validatePositiveInteger(providerNode, "anthropicMaxTokens", "providers", issues);
        validatePositiveInteger(providerNode, "anthropicTimeout", "providers", issues);
        validatePositiveInteger(providerNode, "anthropicPriority", "providers", issues);
        validateTemperature(providerNode, "anthropicTemperature", "ANTHROPIC_TEMPERATURE_INVALID", issues);

        validateBooleanIfPresent(providerNode, "azureValidateOnStartup", "AZURE_VALIDATE_ON_STARTUP_BOOLEAN_REQUIRED", issues);
        validatePositiveInteger(providerNode, "azureTimeout", "providers", issues);
        validatePositiveInteger(providerNode, "azurePriority", "providers", issues);

        validateBooleanIfPresent(providerNode, "cohereValidateOnStartup", "COHERE_VALIDATE_ON_STARTUP_BOOLEAN_REQUIRED", issues);
        validatePositiveInteger(providerNode, "cohereMaxTokens", "providers", issues);
        validatePositiveInteger(providerNode, "cohereTimeout", "providers", issues);
        validatePositiveInteger(providerNode, "coherePriority", "providers", issues);
        validateTemperature(providerNode, "cohereTemperature", "COHERE_TEMPERATURE_INVALID", issues);

        validateBooleanIfPresent(providerNode, "geminiValidateOnStartup", "GEMINI_VALIDATE_ON_STARTUP_BOOLEAN_REQUIRED", issues);
        validatePositiveInteger(providerNode, "geminiMaxTokens", "providers", issues);
        validatePositiveInteger(providerNode, "geminiTimeout", "providers", issues);
        validatePositiveInteger(providerNode, "geminiPriority", "providers", issues);
        validateTemperature(providerNode, "geminiTemperature", "GEMINI_TEMPERATURE_INVALID", issues);

        validatePositiveInteger(providerNode, "weaviateTimeout", "providers", issues);
        validatePositiveInteger(providerNode, "milvusTimeout", "providers", issues);

        validatePositiveInteger(providerNode, "orchestrationMaxTokens", "providers", issues);
        validatePositiveInteger(providerNode, "orchestrationTimeout", "providers", issues);
        validateTemperature(providerNode, "orchestrationTemperature", "ORCHESTRATION_TEMPERATURE_INVALID", issues);

        validatePositiveInteger(providerNode, "generationMaxTokens", "providers", issues);
        validatePositiveInteger(providerNode, "generationTimeout", "providers", issues);
        validateTemperature(providerNode, "generationTemperature", "GENERATION_TEMPERATURE_INVALID", issues);
    }

    private void validateOpenAiProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.usesOpenAi(providerNode)) {
            return;
        }
        validatePositiveInteger(providerNode, "openaiEmbeddingDimensions", "providers", issues);
    }

    private void validateAnthropicProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.usesAnthropic(providerNode)) {
            return;
        }
        if (ManagedDeploymentProfileCatalog.anthropicModel(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "ANTHROPIC_MODEL_REQUIRED",
                "$.anthropicModel",
                "anthropicModel must resolve to a non-empty value when llmProvider=anthropic."
            ));
        }
    }

    private void validateOnnxProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.EMBEDDING_PROVIDER_ONNX.equals(
            ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(providerNode)
        )) {
            return;
        }
        validatePositiveInteger(providerNode, "onnxMaxSequenceLength", "providers", issues);
        if (!providerNode.path("onnxUseGpu").isMissingNode()
            && !providerNode.path("onnxUseGpu").isBoolean()) {
            issues.add(error(
                "providers",
                "ONNX_USE_GPU_BOOLEAN_REQUIRED",
                "$.onnxUseGpu",
                "onnxUseGpu must be a boolean when provided."
            ));
        }
    }

    private void validatePineconeVectorProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_PINECONE.equals(
            ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode)
        )) {
            return;
        }
        boolean managedIndexEnabled = ManagedDeploymentProfileCatalog.pineconeManagedIndexEnabled(providerNode);
        boolean platformManagedMode = ManagedDeploymentProfileCatalog.pineconePlatformManaged(providerNode);
        boolean externalExistingMode = ManagedDeploymentProfileCatalog.pineconeExternalExisting(providerNode);
        String indexName = ManagedDeploymentProfileCatalog.pineconeIndexName(providerNode);
        String apiHost = ManagedDeploymentProfileCatalog.pineconeApiHost(providerNode);
        String environment = ManagedDeploymentProfileCatalog.pineconeEnvironment(providerNode);
        if (indexName.isBlank() && apiHost.isBlank()) {
            issues.add(error(
                "providers",
                "PINECONE_INDEX_OR_HOST_REQUIRED",
                "$.pineconeIndexName",
                "pineconeIndexName or pineconeApiHost is required when vectorStrategy=pinecone."
            ));
        }
        if (externalExistingMode && apiHost.isBlank() && environment.isBlank()) {
            issues.add(error(
                "providers",
                "PINECONE_ENVIRONMENT_REQUIRED",
                "$.pineconeEnvironment",
                "pineconeEnvironment is required when pineconeApiHost is not provided."
            ));
        }
        if (!providerNode.path("pineconeManagedIndexEnabled").isMissingNode()
            && !providerNode.path("pineconeManagedIndexEnabled").isBoolean()) {
            issues.add(error(
                "providers",
                "PINECONE_MANAGED_INDEX_BOOLEAN_REQUIRED",
                "$.pineconeManagedIndexEnabled",
                "pineconeManagedIndexEnabled must be a boolean when provided."
            ));
        }
        if (!providerNode.path("pineconeDeletionProtectionEnabled").isMissingNode()
            && !providerNode.path("pineconeDeletionProtectionEnabled").isBoolean()) {
            issues.add(error(
                "providers",
                "PINECONE_DELETION_PROTECTION_BOOLEAN_REQUIRED",
                "$.pineconeDeletionProtectionEnabled",
                "pineconeDeletionProtectionEnabled must be a boolean when provided."
            ));
        }
        if ((managedIndexEnabled || platformManagedMode) && indexName.isBlank()) {
            issues.add(error(
                "providers",
                "PINECONE_MANAGED_INDEX_NAME_REQUIRED",
                "$.pineconeIndexName",
                "pineconeIndexName is required when Pinecone platform-managed provisioning is enabled."
            ));
        }
        if ((managedIndexEnabled || platformManagedMode) && ManagedDeploymentProfileCatalog.pineconeRegion(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "PINECONE_REGION_REQUIRED",
                "$.pineconeRegion",
                "pineconeRegion is required when Pinecone platform-managed provisioning is enabled."
            ));
        }
        String cloud = ManagedDeploymentProfileCatalog.pineconeCloud(providerNode);
        if (!cloud.isBlank() && !ManagedDeploymentProfileCatalog.SUPPORTED_PINECONE_CLOUDS.contains(cloud)) {
            issues.add(error(
                "providers",
                "PINECONE_CLOUD_INVALID",
                "$.pineconeCloud",
                "pineconeCloud must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_PINECONE_CLOUDS + "."
            ));
        }
        String metric = ManagedDeploymentProfileCatalog.pineconeMetric(providerNode);
        if (!metric.isBlank() && !ManagedDeploymentProfileCatalog.SUPPORTED_PINECONE_METRICS.contains(metric)) {
            issues.add(error(
                "providers",
                "PINECONE_METRIC_INVALID",
                "$.pineconeMetric",
                "pineconeMetric must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_PINECONE_METRICS + "."
            ));
        }
        validatePositiveInteger(providerNode, "pineconeDimensions", "providers", issues);
    }

    private void validateQdrantVectorProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_QDRANT.equals(
            ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode)
        )) {
            return;
        }
        boolean platformManagedMode = ManagedDeploymentProfileCatalog.qdrantPlatformManaged(providerNode);
        if (platformManagedMode) {
            if (ManagedDeploymentProfileCatalog.qdrantCloudRegionId(providerNode).isBlank()) {
                issues.add(error(
                    "providers",
                    "QDRANT_CLOUD_REGION_REQUIRED",
                    "$.qdrantCloudRegionId",
                    "qdrantCloudRegionId is required when vectorProvisioningMode=PLATFORM_MANAGED for Qdrant."
                ));
            }
            String providerId = ManagedDeploymentProfileCatalog.qdrantCloudProviderId(providerNode);
            if (!ManagedDeploymentProfileCatalog.SUPPORTED_QDRANT_CLOUD_PROVIDERS.contains(providerId)) {
                issues.add(error(
                    "providers",
                    "QDRANT_CLOUD_PROVIDER_INVALID",
                    "$.qdrantCloudProviderId",
                    "qdrantCloudProviderId must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_QDRANT_CLOUD_PROVIDERS + "."
                ));
            }
        } else if (ManagedDeploymentProfileCatalog.qdrantHost(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "QDRANT_HOST_REQUIRED",
                "$.qdrantHost",
                "qdrantHost is required when vectorStrategy=qdrant and the deployment uses an external existing cluster."
            ));
        }
        validatePositiveInteger(providerNode, "qdrantPort", "providers", issues);
        validatePositiveInteger(providerNode, "qdrantGrpcPort", "providers", issues);
        validatePositiveInteger(providerNode, "qdrantTimeout", "providers", issues);
        if (!providerNode.path("qdrantPreferGrpc").isMissingNode()
            && !providerNode.path("qdrantPreferGrpc").isBoolean()) {
            issues.add(error(
                "providers",
                "QDRANT_PREFER_GRPC_BOOLEAN_REQUIRED",
                "$.qdrantPreferGrpc",
                "qdrantPreferGrpc must be a boolean when provided."
            ));
        }
        if (!providerNode.path("qdrantManagedCollectionsEnabled").isMissingNode()
            && !providerNode.path("qdrantManagedCollectionsEnabled").isBoolean()) {
            issues.add(error(
                "providers",
                "QDRANT_MANAGED_COLLECTIONS_BOOLEAN_REQUIRED",
                "$.qdrantManagedCollectionsEnabled",
                "qdrantManagedCollectionsEnabled must be a boolean when provided."
            ));
        }
    }

    private void validateWeaviateVectorProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_WEAVIATE.equals(
            ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode)
        )) {
            return;
        }
        if (ManagedDeploymentProfileCatalog.weaviateHost(providerNode).isBlank()) {
            issues.add(error(
                "providers",
                "WEAVIATE_HOST_REQUIRED",
                "$.weaviateHost",
                "weaviateHost is required when vectorStrategy=weaviate."
            ));
        }
        validatePositiveInteger(providerNode, "weaviatePort", "providers", issues);
        if (!providerNode.path("weaviateConsistencyLevelStrong").isMissingNode()
            && !providerNode.path("weaviateConsistencyLevelStrong").isBoolean()) {
            issues.add(error(
                "providers",
                "WEAVIATE_CONSISTENCY_BOOLEAN_REQUIRED",
                "$.weaviateConsistencyLevelStrong",
                "weaviateConsistencyLevelStrong must be a boolean when provided."
            ));
        }
        if (!providerNode.path("weaviateNativeMultiTenancyEnabled").isMissingNode()
            && !providerNode.path("weaviateNativeMultiTenancyEnabled").isBoolean()) {
            issues.add(error(
                "providers",
                "WEAVIATE_NATIVE_MULTI_TENANCY_BOOLEAN_REQUIRED",
                "$.weaviateNativeMultiTenancyEnabled",
                "weaviateNativeMultiTenancyEnabled must be a boolean when provided."
            ));
        }
        if (ManagedDeploymentProfileCatalog.sharedVectorStorageRequested(providerNode)
            && !ManagedDeploymentProfileCatalog.weaviateNativeMultiTenancyEnabled(providerNode)) {
            issues.add(error(
                "providers",
                "WEAVIATE_NATIVE_MULTI_TENANCY_REQUIRED",
                "$.weaviateNativeMultiTenancyEnabled",
                "Shared Weaviate storage requires native multi-tenancy to be enabled so tenant isolation is enforced by the provider."
            ));
        }
    }

    private void validateMilvusVectorProvider(JsonNode providerNode, List<DraftValidationIssue> issues) {
        JsonNode bindingRequired = providerNode.path(DeploymentExistingVectorBindingService.REQUIRED_FIELD);
        if (!bindingRequired.isMissingNode() && (!bindingRequired.isBoolean()
            || bindingRequired.booleanValue() && (!ManagedDeploymentProfileCatalog.milvusExternalExisting(providerNode)
                || !ManagedDeploymentProfileCatalog.sharedVectorStorageRequested(providerNode)))) {
            issues.add(error("providers", "MILVUS_EXTERNAL_BINDING_MODE_INVALID", "$.milvusExternalBindingRequired",
                "An explicit external binding requires a boolean flag, external-existing Milvus and scoped shared storage."));
        }
        if (!ManagedDeploymentProfileCatalog.VECTOR_STRATEGY_MILVUS.equals(
            ManagedDeploymentProfileCatalog.resolveVectorStrategy(providerNode)
        )) {
            return;
        }
        try { ManagedDeploymentProfileCatalog.validateMilvusAuthentication(providerNode, false); }
        catch (IllegalArgumentException error) {
            issues.add(error("providers", "MILVUS_AUTHENTICATION_INVALID", "$.milvusAuthenticationType",
                "Milvus authentication requires one valid credential mode and its reviewed external binding; literal credentials are not supported."));
        }
        boolean platformManagedMode = ManagedDeploymentProfileCatalog.milvusPlatformManaged(providerNode);
        if (platformManagedMode) {
            if (ManagedDeploymentProfileCatalog.zillizCloudProjectId(providerNode).isBlank()) {
                issues.add(error(
                    "providers",
                    "ZILLIZ_CLOUD_PROJECT_REQUIRED",
                    "$.zillizCloudProjectId",
                    "zillizCloudProjectId is required when vectorProvisioningMode=PLATFORM_MANAGED for Milvus."
                ));
            }
            if (ManagedDeploymentProfileCatalog.zillizCloudRegionId(providerNode).isBlank()) {
                issues.add(error(
                    "providers",
                    "ZILLIZ_CLOUD_REGION_REQUIRED",
                    "$.zillizCloudRegionId",
                    "zillizCloudRegionId is required when vectorProvisioningMode=PLATFORM_MANAGED for Milvus."
                ));
            }
            String clusterPlan = ManagedDeploymentProfileCatalog.zillizCloudClusterPlan(providerNode);
            if (!ManagedDeploymentProfileCatalog.SUPPORTED_ZILLIZ_CLOUD_PLANS.contains(clusterPlan)) {
                issues.add(error(
                    "providers",
                    "ZILLIZ_CLOUD_PLAN_INVALID",
                    "$.zillizCloudClusterPlan",
                    "zillizCloudClusterPlan must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_ZILLIZ_CLOUD_PLANS + "."
                ));
            }
            boolean dedicatedPlan = "Standard".equals(clusterPlan) || "Enterprise".equals(clusterPlan);
            if (dedicatedPlan && ManagedDeploymentProfileCatalog.zillizCloudCuType(providerNode).isBlank()) {
                issues.add(error(
                    "providers",
                    "ZILLIZ_CLOUD_CU_TYPE_REQUIRED",
                    "$.zillizCloudCuType",
                    "zillizCloudCuType is required when zillizCloudClusterPlan is Standard or Enterprise."
                ));
            }
            String cuType = ManagedDeploymentProfileCatalog.zillizCloudCuType(providerNode);
            if (!cuType.isBlank() && !ManagedDeploymentProfileCatalog.SUPPORTED_ZILLIZ_CLOUD_CU_TYPES.contains(cuType)) {
                issues.add(error(
                    "providers",
                    "ZILLIZ_CLOUD_CU_TYPE_INVALID",
                    "$.zillizCloudCuType",
                    "zillizCloudCuType must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_ZILLIZ_CLOUD_CU_TYPES + "."
                ));
            }
            if (dedicatedPlan && ManagedDeploymentProfileCatalog.zillizCloudCuSize(providerNode) <= 0) {
                issues.add(error(
                    "providers",
                    "ZILLIZ_CLOUD_CU_SIZE_REQUIRED",
                    "$.zillizCloudCuSize",
                    "zillizCloudCuSize must be a positive integer when zillizCloudClusterPlan is Standard or Enterprise."
                ));
            }
        } else if (ManagedDeploymentProfileCatalog.milvusHost(providerNode).isBlank()
            && !DeploymentExistingVectorBindingService.required(providerNode)) {
            issues.add(error(
                "providers",
                "MILVUS_HOST_REQUIRED",
                "$.milvusHost",
                "milvusHost is required when vectorStrategy=milvus."
            ));
        }
        validatePositiveInteger(providerNode, "milvusPort", "providers", issues);
        validatePositiveInteger(providerNode, "zillizCloudCuSize", "providers", issues);
        if (!providerNode.path("milvusSecure").isMissingNode()
            && !providerNode.path("milvusSecure").isBoolean()) {
            issues.add(error(
                "providers",
                "MILVUS_SECURE_BOOLEAN_REQUIRED",
                "$.milvusSecure",
                "milvusSecure must be a boolean when provided."
            ));
        }
        if (!providerNode.path("milvusFlushOnWrite").isMissingNode()
            && !providerNode.path("milvusFlushOnWrite").isBoolean()) {
            issues.add(error(
                "providers",
                "MILVUS_FLUSH_ON_WRITE_BOOLEAN_REQUIRED",
                "$.milvusFlushOnWrite",
                "milvusFlushOnWrite must be a boolean when provided."
            ));
        }
    }

    private void validateTargetAuthorizationConnection(JsonNode securityNode, JsonNode routingNode,
                                                       List<DraftValidationIssue> issues) {
        if (!ManagedDeploymentProfileCatalog.targetScopedAuthorityEnabled(securityNode)
            || !ManagedDeploymentProfileCatalog.AUTHZ_MODE_REMOTE_HTTP.equals(
                ManagedDeploymentProfileCatalog.resolveAuthzMode(securityNode))) {
            return;
        }
        String direct = securityNode.path("authzBaseUrl").asText("").trim();
        if (!direct.isEmpty()) {
            if (!isAbsoluteHttpUrl(direct)) {
                issues.add(error("security", "REMOTE_AUTHZ_BASE_URL_INVALID", "$.authzBaseUrl",
                    "Your authorization service needs a valid absolute HTTP(S) address."));
            }
            return;
        }
        // A selected remote policy needs an executable check, not an implicit permission fallback.
        if (!routingNode.path("authz").path("enabled").asBoolean(false)) {
            issues.add(error("security", "REMOTE_AUTHZ_CONNECTION_REQUIRED", "$.authzBaseUrl",
                "Connect your authorization service before publishing remote authorization: provide its address "
                    + "or enable and configure the connector's authorization route. Verified-caller authorization "
                    + "is a separate explicit choice for a self-contained Brain, not a fallback for a failed service."));
        }
    }

    private void validateSecurity(JsonNode securityNode, List<DraftValidationIssue> issues) {
        validateRequiredString(securityNode, "authzMode", "security", issues);
        if (!securityNode.path("targetScopedAuthorityEnabled").isMissingNode()
            && !securityNode.path("targetScopedAuthorityEnabled").isBoolean()) {
            issues.add(error("security", "TARGET_SCOPED_AUTHORITY_BOOLEAN_REQUIRED", "$.targetScopedAuthorityEnabled",
                "targetScopedAuthorityEnabled must be a boolean when provided."));
        }

        if (!securityNode.path("adminApiKeyEnabled").isBoolean()) {
            issues.add(error("security", "ADMIN_API_KEY_BOOLEAN_REQUIRED", "$.adminApiKeyEnabled", "adminApiKeyEnabled must be a boolean."));
        }
        if (!securityNode.path("connectorApiKeyEnabled").isBoolean()) {
            issues.add(error("security", "CONNECTOR_API_KEY_BOOLEAN_REQUIRED", "$.connectorApiKeyEnabled", "connectorApiKeyEnabled must be a boolean."));
        }

        String authzMode = securityNode.path("authzMode").asText("").trim();
        if (!authzMode.isEmpty()
            && !ManagedDeploymentProfileCatalog.SUPPORTED_AUTHZ_MODES.contains(authzMode.toUpperCase(Locale.ROOT))) {
            issues.add(error(
                "security",
                "UNSUPPORTED_AUTHZ_MODE",
                "$.authzMode",
                "authzMode must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_AUTHZ_MODES + "."
            ));
        }
        if ("REMOTE_HTTP".equals(authzMode) && securityNode.path("authzBaseUrl").asText("").trim().isEmpty()) {
            issues.add(warning("security", "REMOTE_AUTHZ_BASE_URL_RECOMMENDED", "$.authzBaseUrl", "REMOTE_HTTP is selected but authzBaseUrl is not configured in the draft."));
        }

        validateOptionalString(securityNode, "corsAllowedOrigins", "security", issues);
        validateOptionalString(securityNode, "corsAllowedOriginPatterns", "security", issues);
        validateOptionalString(securityNode, "publicRuntimeTokenIssuer", "security", issues);
        validateOptionalString(securityNode, "publicRuntimeAcceptedIssuers", "security", issues);
        validateOptionalString(securityNode, "publicRuntimeAcceptedAudiences", "security", issues);
        validateOptionalString(securityNode, "publicRuntimeDefaultAudience", "security", issues);
        validateOptionalString(securityNode, "externalIdentityProvider", "security", issues);
        validateOptionalString(securityNode, "externalIdentityIssuer", "security", issues);
        validateOptionalString(securityNode, "externalIdentityJwkSetUri", "security", issues);
        validateOptionalString(securityNode, "externalIdentityAudience", "security", issues);
        validateOptionalString(securityNode, "externalIdentityGrantedScopes", "security", issues);
        if (!securityNode.path("corsAllowCredentials").isMissingNode()
            && !securityNode.path("corsAllowCredentials").isBoolean()) {
            issues.add(error("security", "CORS_ALLOW_CREDENTIALS_BOOLEAN_REQUIRED", "$.corsAllowCredentials", "corsAllowCredentials must be a boolean when provided."));
        }
        if (!securityNode.path("publicRuntimeBootstrapEnabled").isMissingNode()
            && !securityNode.path("publicRuntimeBootstrapEnabled").isBoolean()) {
            issues.add(error("security", "PUBLIC_RUNTIME_BOOTSTRAP_BOOLEAN_REQUIRED", "$.publicRuntimeBootstrapEnabled", "publicRuntimeBootstrapEnabled must be a boolean when provided."));
        }
        if (!securityNode.path("externalIdentityBrokerEnabled").isMissingNode()
            && !securityNode.path("externalIdentityBrokerEnabled").isBoolean()) {
            issues.add(error("security", "EXTERNAL_IDENTITY_BROKER_BOOLEAN_REQUIRED", "$.externalIdentityBrokerEnabled", "externalIdentityBrokerEnabled must be a boolean when provided."));
        }
        if (!securityNode.path("externalIdentityRequireVerifiedEmail").isMissingNode()
            && !securityNode.path("externalIdentityRequireVerifiedEmail").isBoolean()) {
            issues.add(error("security", "EXTERNAL_IDENTITY_EMAIL_BOOLEAN_REQUIRED", "$.externalIdentityRequireVerifiedEmail", "externalIdentityRequireVerifiedEmail must be a boolean when provided."));
        }

        String allowedOrigins = securityNode.path("corsAllowedOrigins").asText("").trim();
        String allowedOriginPatterns = securityNode.path("corsAllowedOriginPatterns").asText("").trim();
        String publicRuntimeTokenIssuer = securityNode.path("publicRuntimeTokenIssuer").asText("").trim();
        String publicRuntimeAcceptedIssuers = securityNode.path("publicRuntimeAcceptedIssuers").asText("").trim();
        String publicRuntimeAcceptedAudiences = securityNode.path("publicRuntimeAcceptedAudiences").asText("").trim();
        String publicRuntimeDefaultAudience = securityNode.path("publicRuntimeDefaultAudience").asText("").trim();
        boolean allowCredentials = securityNode.path("corsAllowCredentials").asBoolean(false);

        validateCsvOrigins(allowedOrigins, "$.corsAllowedOrigins", issues);
        validateCsvOriginPatterns(allowedOriginPatterns, "$.corsAllowedOriginPatterns", issues);
        validateSecurityTokenIdentifier(publicRuntimeTokenIssuer, "$.publicRuntimeTokenIssuer", "PUBLIC_RUNTIME_TOKEN_ISSUER_INVALID", issues);
        validateSecurityTokenIdentifier(publicRuntimeDefaultAudience, "$.publicRuntimeDefaultAudience", "PUBLIC_RUNTIME_DEFAULT_AUDIENCE_INVALID", issues);
        validateSecurityTokenIdentifierCsv(publicRuntimeAcceptedIssuers, "$.publicRuntimeAcceptedIssuers", "PUBLIC_RUNTIME_ACCEPTED_ISSUER_INVALID", issues);
        validateSecurityTokenIdentifierCsv(publicRuntimeAcceptedAudiences, "$.publicRuntimeAcceptedAudiences", "PUBLIC_RUNTIME_ACCEPTED_AUDIENCE_INVALID", issues);

        if (ManagedDeploymentProfileCatalog.externalIdentityBrokerEnabled(securityNode)) {
            String provider = ManagedDeploymentProfileCatalog.externalIdentityProvider(securityNode);
            if (!"SUPABASE".equals(provider)) {
                issues.add(error("security", "EXTERNAL_IDENTITY_PROVIDER_UNSUPPORTED", "$.externalIdentityProvider", "The current release supports SUPABASE as the external identity provider."));
            }
            validateRequiredHttpsUrl(securityNode, "externalIdentityIssuer", "security", issues);
            validateRequiredHttpsUrl(securityNode, "externalIdentityJwkSetUri", "security", issues);
            if (ManagedDeploymentProfileCatalog.externalIdentityRequireVerifiedEmail(securityNode)) {
                try {
                    com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceAuthenticationProfileRegistry.validatePublicKey(
                        ManagedDeploymentProfileCatalog.externalIdentitySupabasePublicKey(securityNode));
                } catch (org.springframework.web.server.ResponseStatusException invalid) {
                    issues.add(error("security", "EXTERNAL_IDENTITY_PUBLIC_KEY_REQUIRED", "$.externalIdentitySupabasePublicKey",
                        "Verified Supabase email requires the project's publishable or legacy anon key for its authenticated user lookup."));
                }
            }
            validateSecurityTokenIdentifier(
                ManagedDeploymentProfileCatalog.externalIdentityAudience(securityNode),
                "$.externalIdentityAudience", "EXTERNAL_IDENTITY_AUDIENCE_INVALID", issues);
            validateSecurityScopeCsv(
                ManagedDeploymentProfileCatalog.externalIdentityGrantedScopes(securityNode),
                "$.externalIdentityGrantedScopes", "EXTERNAL_IDENTITY_SCOPE_INVALID", issues);
            if (allowedOrigins.isBlank()) {
                issues.add(error("security", "EXTERNAL_IDENTITY_ORIGINS_REQUIRED", "$.corsAllowedOrigins", "External identity broker requires exact CORS origins."));
            }
        }

        if (allowCredentials && containsWildcardOrigin(allowedOrigins)) {
            issues.add(error(
                "security",
                "CORS_WILDCARD_WITH_CREDENTIALS",
                "$.corsAllowedOrigins",
                "corsAllowedOrigins cannot contain '*' when corsAllowCredentials=true."
            ));
        }
    }

    private void validatePrompts(JsonNode promptNode, List<DraftValidationIssue> issues) {
        if (!promptNode.isObject()) {
            issues.add(error("prompts", "PROMPT_CONFIG_OBJECT_REQUIRED", "$", "promptConfig must be an object."));
            return;
        }

        try {
            DeploymentAiBehaviourProfiles.normalize(promptNode);
        } catch (org.springframework.web.server.ResponseStatusException invalid) {
            issues.add(error("prompts", "AI_BEHAVIOUR_CONFIG_INVALID", "$.aiBehaviour", invalid.getReason()));
        }

        List<String> promptKeys = List.of(
            "systemPrompt",
            "intentExtractionPrompt",
            "actionSelectionPrompt",
            "clarificationPrompt",
            "answerGenerationPrompt",
            "retrievalPrompt",
            "assistantUiPrompt"
        );
        int populatedCount = 0;
        for (String key : promptKeys) {
            JsonNode value = promptNode.path(key);
            if (value.isMissingNode() || value.isNull()) {
                continue;
            }
            if (!value.isTextual()) {
                issues.add(error("prompts", "PROMPT_TEXT_REQUIRED", "$." + key, key + " must be a string when provided."));
                continue;
            }
            String text = value.asText();
            if (!text.trim().isEmpty()) {
                populatedCount++;
            }
        }

        JsonNode ragSimilarityThreshold = promptNode.path("ragSimilarityThreshold");
        boolean thresholdConfigured = !ragSimilarityThreshold.isMissingNode() && !ragSimilarityThreshold.isNull();
        if (thresholdConfigured) {
            Double parsed = ManagedDeploymentProfileCatalog.readDouble(promptNode, "ragSimilarityThreshold");
            if (parsed == null || parsed < 0.0d || parsed > 1.0d) {
                issues.add(error(
                    "prompts",
                    "RAG_SIMILARITY_THRESHOLD_INVALID",
                    "$.ragSimilarityThreshold",
                    "ragSimilarityThreshold must be a number between 0.0 and 1.0 when provided."
                ));
            }
        }

        JsonNode ragMaxDocumentsUsedForContext = promptNode.path("ragMaxDocumentsUsedForContext");
        boolean maxDocumentsUsedForContextConfigured = !ragMaxDocumentsUsedForContext.isMissingNode() && !ragMaxDocumentsUsedForContext.isNull();
        if (maxDocumentsUsedForContextConfigured) {
            validatePositiveInteger(promptNode, "ragMaxDocumentsUsedForContext", "prompts", issues);
        }

        JsonNode ragMaxContextChars = promptNode.path("ragMaxContextChars");
        boolean maxContextCharsConfigured = !ragMaxContextChars.isMissingNode() && !ragMaxContextChars.isNull();
        if (maxContextCharsConfigured) {
            validatePositiveInteger(promptNode, "ragMaxContextChars", "prompts", issues);
        }

        JsonNode responseGenerationMaxTokensConcise = promptNode.path("responseGenerationMaxTokensConcise");
        boolean conciseGenerationTokensConfigured =
            !responseGenerationMaxTokensConcise.isMissingNode() && !responseGenerationMaxTokensConcise.isNull();
        if (conciseGenerationTokensConfigured) {
            validatePositiveInteger(promptNode, "responseGenerationMaxTokensConcise", "prompts", issues);
        }

        JsonNode responseGenerationMaxTokensStandard = promptNode.path("responseGenerationMaxTokensStandard");
        boolean standardGenerationTokensConfigured =
            !responseGenerationMaxTokensStandard.isMissingNode() && !responseGenerationMaxTokensStandard.isNull();
        if (standardGenerationTokensConfigured) {
            validatePositiveInteger(promptNode, "responseGenerationMaxTokensStandard", "prompts", issues);
        }

        JsonNode responseGenerationMaxTokensDeep = promptNode.path("responseGenerationMaxTokensDeep");
        boolean deepGenerationTokensConfigured =
            !responseGenerationMaxTokensDeep.isMissingNode() && !responseGenerationMaxTokensDeep.isNull();
        if (deepGenerationTokensConfigured) {
            validatePositiveInteger(promptNode, "responseGenerationMaxTokensDeep", "prompts", issues);
        }

        JsonNode smartSuggestionsEnabled = promptNode.path("smartSuggestionsEnabled");
        boolean suggestionsConfigured = !smartSuggestionsEnabled.isMissingNode() && !smartSuggestionsEnabled.isNull();
        if (suggestionsConfigured && !isStrictBooleanNode(smartSuggestionsEnabled)) {
            issues.add(error(
                "prompts",
                "SMART_SUGGESTIONS_ENABLED_INVALID",
                "$.smartSuggestionsEnabled",
                "smartSuggestionsEnabled must be true or false when provided."
            ));
        }

        if (populatedCount == 0
            && !thresholdConfigured
            && !maxDocumentsUsedForContextConfigured
            && !maxContextCharsConfigured
            && !conciseGenerationTokensConfigured
            && !standardGenerationTokensConfigured
            && !deepGenerationTokensConfigured
            && !suggestionsConfigured
            && !promptNode.path("aiBehaviour").isObject()) {
            issues.add(warning(
                "prompts",
                "NO_PROMPTS_CONFIGURED",
                "$",
                "No prompt templates are configured yet. The deployment will continue using framework defaults."
            ));
        }
    }

    private boolean isStrictBooleanNode(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return false;
        }
        if (node.isBoolean()) {
            return true;
        }
        if (!node.isTextual()) {
            return false;
        }
        String value = node.asText("").trim();
        return "true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value);
    }

    private void validateRequiredString(JsonNode node, String key, String section, List<DraftValidationIssue> issues) {
        if (node.path(key).asText("").trim().isEmpty()) {
            issues.add(error(section, "REQUIRED_VALUE_MISSING", "$." + key, key + " is required."));
        }
    }

    private void validateOptionalString(JsonNode node, String key, String section, List<DraftValidationIssue> issues) {
        JsonNode value = node.path(key);
        if (!value.isMissingNode() && !value.isNull() && !value.isTextual()) {
            issues.add(error(section, "STRING_VALUE_REQUIRED", "$." + key, key + " must be a string when provided."));
        }
    }

    private void validatePositiveInteger(JsonNode node, String key, String section, List<DraftValidationIssue> issues) {
        JsonNode value = node.path(key);
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        if (ManagedDeploymentProfileCatalog.readInt(node, key) <= 0) {
            issues.add(error(section, "POSITIVE_INTEGER_REQUIRED", "$." + key, key + " must be a positive integer when provided."));
        }
    }

    private void validateOptionalProviderSelection(JsonNode node,
                                                   String key,
                                                   String code,
                                                   List<DraftValidationIssue> issues) {
        String value = node.path(key).asText("").trim();
        if (value.isEmpty()) {
            return;
        }
        if (!ManagedDeploymentProfileCatalog.SUPPORTED_LLM_PROVIDERS.contains(value.toLowerCase(Locale.ROOT))) {
            issues.add(error(
                "providers",
                code,
                "$." + key,
                key + " must be one of " + ManagedDeploymentProfileCatalog.SUPPORTED_LLM_PROVIDERS + " when provided."
            ));
        }
    }

    private void validateBooleanIfPresent(JsonNode node,
                                          String key,
                                          String code,
                                          List<DraftValidationIssue> issues) {
        JsonNode value = node.path(key);
        if (!value.isMissingNode() && !value.isNull() && !value.isBoolean()) {
            issues.add(error("providers", code, "$." + key, key + " must be a boolean when provided."));
        }
    }

    private void validateTemperature(JsonNode node,
                                     String key,
                                     String code,
                                     List<DraftValidationIssue> issues) {
        JsonNode value = node.path(key);
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        Double parsed = ManagedDeploymentProfileCatalog.readDouble(node, key);
        if (parsed == null || parsed < 0.0 || parsed > 2.0) {
            issues.add(error("providers", code, "$." + key, key + " must be a number between 0.0 and 2.0 when provided."));
        }
    }

    private void validateOptionalAbsoluteHttpUrl(JsonNode node,
                                                 String key,
                                                 String code,
                                                 List<DraftValidationIssue> issues) {
        String value = node.path(key).asText("").trim();
        if (!value.isBlank() && !isAbsoluteHttpUrl(value)) {
            issues.add(error("providers", code, "$." + key, key + " must be a valid absolute http(s) URL."));
        }
    }

    private void validateRequiredHttpsUrl(JsonNode node,
                                          String key,
                                          String section,
                                          List<DraftValidationIssue> issues) {
        String value = node.path(key).asText("").trim();
        boolean valid = false;
        try {
            URI uri = URI.create(value);
            valid = "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.getFragment() == null;
        } catch (RuntimeException ignored) {
            valid = false;
        }
        if (!valid) {
            issues.add(error(section, "EXTERNAL_IDENTITY_HTTPS_URL_REQUIRED", "$." + key,
                key + " must be a valid absolute HTTPS URL."));
        }
    }

    private String text(JsonNode node, String key) {
        if (node == null || key == null) {
            return "";
        }
        return node.path(key).asText("").trim();
    }

    private int countBySeverity(List<DraftValidationIssue> issues, String severity) {
        int count = 0;
        for (DraftValidationIssue issue : issues) {
            if (severity.equals(issue.severity())) {
                count++;
            }
        }
        return count;
    }

    private DraftValidationIssue error(String section, String code, String path, String message) {
        return new DraftValidationIssue("ERROR", section, code, path, message);
    }

    private DraftValidationIssue warning(String section, String code, String path, String message) {
        return new DraftValidationIssue("WARNING", section, code, path, message);
    }

    private boolean isRelativePath(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String normalized = value.trim();
        return normalized.startsWith("/") && !normalized.contains("://");
    }

    private boolean isAbsoluteHttpUrl(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null) {
                return false;
            }
            String normalized = scheme.trim().toLowerCase(Locale.ROOT);
            return "http".equals(normalized) || "https".equals(normalized);
        } catch (Exception ex) {
            return false;
        }
    }

    private boolean isManagedEnvironmentReference(String value) {
        return value != null && value.matches("\\$\\{MANAGED_[A-Z0-9_]{1,119}}");
    }

    private void validateCsvOrigins(String csv, String path, List<DraftValidationIssue> issues) {
        for (String item : splitCsv(csv)) {
            if (!isOrigin(item)) {
                issues.add(error("security", "CORS_ALLOWED_ORIGIN_INVALID", path, "Invalid CORS allowed origin: " + item));
            }
        }
    }

    private void validateCsvOriginPatterns(String csv, String path, List<DraftValidationIssue> issues) {
        for (String item : splitCsv(csv)) {
            if (!isOriginPattern(item)) {
                issues.add(error("security", "CORS_ALLOWED_ORIGIN_PATTERN_INVALID", path, "Invalid CORS allowed origin pattern: " + item));
            }
        }
    }

    private void validateSecurityScopeCsv(String csv, String path, String code, List<DraftValidationIssue> issues) {
        for (String scope : splitCsv(csv)) {
            // Exact specialist resource scopes contain a version suffix, e.g. specialist:area@1.
            if (!scope.matches("[A-Za-z0-9._:@/-]{1,200}")) {
                issues.add(error("security", code, path, "Invalid runtime public token scope: " + scope));
            }
        }
    }

    private void validateSecurityTokenIdentifierCsv(String csv,
                                                    String path,
                                                    String code,
                                                    List<DraftValidationIssue> issues) {
        for (String item : splitCsv(csv)) {
            validateSecurityTokenIdentifier(item, path, code, issues);
        }
    }

    private void validateSecurityTokenIdentifier(String value,
                                                 String path,
                                                 String code,
                                                 List<DraftValidationIssue> issues) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!value.matches("[A-Za-z0-9._:/-]{1,200}")) {
            issues.add(error("security", code, path, "Invalid runtime public token identifier: " + value));
        }
    }

    private String firstNonBlank(String... values) {
        if (values == null) {
            return "";
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return List.of(csv.split(",")).stream()
            .map(String::trim)
            .filter(item -> !item.isEmpty())
            .toList();
    }

    private boolean containsWildcardOrigin(String csv) {
        return splitCsv(csv).stream().anyMatch("*"::equals);
    }

    private boolean isOrigin(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null) {
                return false;
            }
            String normalized = scheme.trim().toLowerCase(Locale.ROOT);
            if (!"http".equals(normalized) && !"https".equals(normalized)) {
                return false;
            }
            String path = uri.getPath();
            return (path == null || path.isEmpty() || "/".equals(path))
                && uri.getQuery() == null
                && uri.getFragment() == null;
        } catch (Exception ex) {
            return false;
        }
    }

    private boolean isOriginPattern(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (!(normalized.startsWith("http://") || normalized.startsWith("https://"))) {
            return false;
        }
        String remainder = value.substring(value.indexOf("://") + 3);
        return !remainder.isBlank()
            && !remainder.contains("/")
            && !remainder.contains("?")
            && !remainder.contains("#")
            && !remainder.contains(" ");
    }

    private record ActionValidationSummary(Set<String> actionNames,
                                           Set<String> actionsRequiringRoutes,
                                           List<InlineActionRoute> inlineRoutes,
                                           Set<String> webhookTargetIds) {
    }

    private record InlineActionRoute(String actionName, JsonNode route, String path) {
    }

    private record SourceProjectionSource(boolean enabled, Set<String> entityFields) {
    }
}
