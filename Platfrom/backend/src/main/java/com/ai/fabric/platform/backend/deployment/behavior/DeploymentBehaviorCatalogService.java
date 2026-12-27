package com.ai.fabric.platform.backend.deployment.behavior;

import com.ai.fabric.platform.backend.deployment.model.DeploymentBehaviorSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentExecutionExtensionSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSpecialistBundleSummary;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceVerificationPack;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.net.URI;

@Service
public class DeploymentBehaviorCatalogService {

    public static final String SCHEMA_VERSION = "loomai-deployment-behavior-v1";
    public static final int CONTRACT_VERSION = 1;
    public static final String SPECIALIST_BUNDLE_CONTRACT_VERSION =
        "LOOMAI_SOURCE_ATTESTED_SPECIALIST_BUNDLE_V1";
    private static final String AGENTIC_SPECIALIST_BUNDLE_ID =
        "deployment-intelligence-team@1";
    private static final String AGENTIC_SPECIALIST_BUNDLE_HASH_V100 =
        "sha256:00b9f8f582195eb18857361d94c02c48ab703e72a9a5d70d9e4c2cd8ea51a0d8";
    private static final String AGENTIC_SPECIALIST_BUNDLE_HASH_V101 =
        "sha256:ab1a1185dbe5f8ba5dc6c67c10c196bd9a569f211c537a39efb2d47fef05a025";
    private static final String SMART_BRAIN_SPECIALIST_BUNDLE_ID =
        "smart-brain-event-analysis@1";
    private static final String SMART_BRAIN_SPECIALIST_BUNDLE_HASH_V100 =
        "sha256:1059173cfb1fe7e0794e971af43d373c4d047a02e9fb50b77c6fe0328094e61d";

    private final ObjectMapper objectMapper;
    private final Map<DeploymentBehaviorType, BehaviorContract> contracts;
    private final Map<String, ExecutionExtensionContract> extensionContracts;
    private final DeploymentBehaviorReadinessLookup readinessLookup;

    public DeploymentBehaviorCatalogService(ObjectMapper objectMapper) {
        this(objectMapper, (behaviorType, fallbackMaturity) -> fallbackMaturity);
    }

    @Autowired
    public DeploymentBehaviorCatalogService(ObjectMapper objectMapper,
                                            DeploymentBehaviorReadinessLookup readinessLookup) {
        this.objectMapper = objectMapper;
        this.readinessLookup = readinessLookup;
        this.contracts = buildContracts();
        this.extensionContracts = buildExtensionContracts();
    }

    public List<DeploymentBehaviorSummary> list() {
        return contracts.values().stream().map(this::toSummary).toList();
    }

    public List<DeploymentExecutionExtensionSummary> listExecutionExtensions() {
        return extensionContracts.values().stream().map(this::toSummary).toList();
    }

    public DeploymentBehaviorSummary requireSummary(String behaviorType) {
        return toSummary(requireContract(DeploymentBehaviorType.require(behaviorType)));
    }

    public JsonNode defaultConfig(String behaviorType) {
        return defaultConfig(DeploymentBehaviorType.require(behaviorType));
    }

    public JsonNode defaultConfig(DeploymentBehaviorType behaviorType) {
        BehaviorContract contract = requireContract(behaviorType);
        ObjectNode root = objectMapper.createObjectNode();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("type", behaviorType.name());
        root.put("contractVersion", CONTRACT_VERSION);

        ObjectNode activation = root.putObject("activation");
        activation.set("sources", strings(contract.activationSources()));

        root.set("channelBindings", strings(contract.channelBindings()));
        root.set("executionExtensions", objectMapper.createArrayNode());
        root.set("specialistBundles", objectMapper.createArrayNode());

        ObjectNode durability = root.putObject("durability");
        durability.put("mode", contract.durabilityMode());

        ObjectNode runtime = root.putObject("runtimeRequirements");
        runtime.set("capabilities", strings(contract.requiredRuntimeCapabilities()));
        runtime.set("endpointClasses", strings(contract.requiredRuntimeEndpointClasses()));
        runtime.set("migrationIds", strings(contract.requiredRuntimeMigrationIds()));
        runtime.set("verificationPackIds", strings(contract.baselineVerificationPackIds()));

        ObjectNode authority = root.putObject("authority");
        authority.put("trustedContextRequired", true);
        authority.put("requestMaySelectIdentityOrAuthority", false);
        authority.put("automaticWritesAllowed", false);
        if (behaviorType == DeploymentBehaviorType.SMART_BRAIN) {
            ObjectNode smartBrain = root.putObject("smartBrain");
            smartBrain.put("contractVersion", "LOOMAI_SMART_BRAIN_CONFIG_V1");
            smartBrain.put("maxEventBytes", 262_144);
            ObjectNode trigger = smartBrain.putArray("triggers").addObject();
            trigger.put("code", "event-analysis");
            trigger.put("name", "Event analysis");
            trigger.putArray("eventTypes").add("com.loomai.smart-brain.analysis.requested");
            trigger.put("specialistRef", "smart-brain-event-analyst@1");
            trigger.put("enabled", true);
            smartBrain.putArray("schedules");
            ObjectNode delivery = smartBrain.putObject("delivery");
            delivery.put("mode", "POLL");
            delivery.putNull("callbackUrl");
        }
        return root;
    }

    public Validation validate(JsonNode config, String expectedBehaviorType) {
        DeploymentBehaviorType expected;
        try {
            expected = DeploymentBehaviorType.require(expectedBehaviorType);
        } catch (ResponseStatusException ex) {
            return Validation.invalid("BEHAVIOR_TYPE_UNSUPPORTED", ex.getReason());
        }
        if (config == null || !config.isObject()) {
            return Validation.invalid("BEHAVIOR_CONFIG_OBJECT_REQUIRED", "behaviorConfig must be an object.");
        }
        if (!SCHEMA_VERSION.equals(config.path("schemaVersion").asText(""))) {
            return Validation.invalid(
                "BEHAVIOR_SCHEMA_VERSION_UNSUPPORTED",
                "behaviorConfig.schemaVersion must be " + SCHEMA_VERSION + "."
            );
        }
        if (config.path("contractVersion").asInt(-1) != CONTRACT_VERSION) {
            return Validation.invalid(
                "BEHAVIOR_CONTRACT_VERSION_UNSUPPORTED",
                "behaviorConfig.contractVersion must be " + CONTRACT_VERSION + "."
            );
        }
        DeploymentBehaviorType configured;
        try {
            configured = DeploymentBehaviorType.require(config.path("type").asText(""));
        } catch (ResponseStatusException ex) {
            return Validation.invalid("BEHAVIOR_TYPE_UNSUPPORTED", ex.getReason());
        }
        if (configured != expected) {
            return Validation.invalid(
                "BEHAVIOR_TYPE_MISMATCH",
                "behaviorConfig.type must match deployment behaviorType " + expected.name() + "."
            );
        }

        BehaviorContract contract = requireContract(expected);
        Validation activation = validateSelection(
            config.path("activation").path("sources"),
            contract.activationSources(),
            true,
            "BEHAVIOR_ACTIVATION_SOURCE_UNSUPPORTED",
            "activation.sources"
        );
        if (!activation.valid()) {
            return activation;
        }
        Validation channels = validateSelection(
            config.path("channelBindings"),
            contract.channelBindings(),
            true,
            "BEHAVIOR_CHANNEL_UNSUPPORTED",
            "channelBindings"
        );
        if (!channels.valid()) {
            return channels;
        }
        Validation extensions = validateSelection(
            config.path("executionExtensions"),
            contract.allowedExecutionExtensions(),
            false,
            "BEHAVIOR_EXTENSION_UNSUPPORTED",
            "executionExtensions"
        );
        if (!extensions.valid()) {
            return extensions;
        }
        if (!contract.durabilityMode().equals(config.path("durability").path("mode").asText(""))) {
            return Validation.invalid(
                "BEHAVIOR_DURABILITY_MISMATCH",
                "durability.mode is fixed by the selected deployment behavior."
            );
        }
        Validation runtimeCapabilities = requireExactValues(
            config.path("runtimeRequirements").path("capabilities"),
            contract.requiredRuntimeCapabilities(),
            "BEHAVIOR_RUNTIME_CAPABILITIES_MISMATCH",
            "runtimeRequirements.capabilities"
        );
        if (!runtimeCapabilities.valid()) {
            return runtimeCapabilities;
        }
        Validation endpointClasses = requireExactValues(
            config.path("runtimeRequirements").path("endpointClasses"),
            contract.requiredRuntimeEndpointClasses(),
            "BEHAVIOR_RUNTIME_ENDPOINTS_MISMATCH",
            "runtimeRequirements.endpointClasses"
        );
        if (!endpointClasses.valid()) {
            return endpointClasses;
        }
        Validation migrationIds = requireExactValues(
            config.path("runtimeRequirements").path("migrationIds"),
            contract.requiredRuntimeMigrationIds(),
            "BEHAVIOR_RUNTIME_MIGRATIONS_MISMATCH",
            "runtimeRequirements.migrationIds"
        );
        if (!migrationIds.valid()) {
            return migrationIds;
        }
        Validation verificationPacks = requireExactValues(
            config.path("runtimeRequirements").path("verificationPackIds"),
            contract.baselineVerificationPackIds(),
            "BEHAVIOR_VERIFICATION_PACKS_MISMATCH",
            "runtimeRequirements.verificationPackIds"
        );
        if (!verificationPacks.valid()) {
            return verificationPacks;
        }
        Validation specialistBundles = validateSpecialistBundles(
            config.path("specialistBundles"),
            contract.requiredSpecialistBundles()
        );
        if (!specialistBundles.valid()) {
            return specialistBundles;
        }
        try {
            new SpecialistAssistanceCompiler(objectMapper).validateConfiguration(config);
        } catch (ResponseStatusException ex) {
            return Validation.invalid("SPECIALIST_ASSISTANCE_INVALID", ex.getReason());
        }
        try {
            new com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler(objectMapper).validateConfiguration(config);
        } catch (ResponseStatusException ex) {
            return Validation.invalid("MANAGED_TASKS_INVALID", ex.getReason());
        }
        try {
            new com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler(objectMapper).validateConfiguration(config);
        } catch (ResponseStatusException ex) {
            return Validation.invalid("WORKFLOW_ASSISTANCE_INVALID", ex.getReason());
        }
        JsonNode authority = config.path("authority");
        if (!authority.path("trustedContextRequired").asBoolean(false)
            || authority.path("requestMaySelectIdentityOrAuthority").asBoolean(true)
            || authority.path("automaticWritesAllowed").asBoolean(true)) {
            return Validation.invalid(
                "BEHAVIOR_AUTHORITY_CONTRACT_MISMATCH",
                "The deployment behavior authority boundary cannot be widened by draft configuration."
            );
        }
        if (expected == DeploymentBehaviorType.SMART_BRAIN) {
            Validation smartBrain = validateSmartBrain(config.path("smartBrain"));
            if (!smartBrain.valid()) {
                return smartBrain;
            }
        }
        boolean conversationHandoverEnabled = stringSet(config.path("executionExtensions"))
            .contains("CONVERSATION_HANDOVER");
        if (conversationHandoverEnabled) {
            Validation conversationHandover = validateConversationHandover(config.path("conversationHandover"));
            if (!conversationHandover.valid()) {
                return conversationHandover;
            }
        } else if (config.has("conversationHandover") && !config.path("conversationHandover").isNull()) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_EXTENSION_REQUIRED",
                "conversationHandover configuration requires the CONVERSATION_HANDOVER execution extension."
            );
        }
        JsonNode proposals = config.path("humanReview").path("actionProposals");
        if (!proposals.isMissingNode() && !proposals.isNull()) {
            if (!stringSet(config.path("executionExtensions")).contains("HUMAN_REVIEW")) {
                return Validation.invalid("HUMAN_REVIEW_EXTENSION_REQUIRED",
                    "Action proposals require the HUMAN_REVIEW execution extension.");
            }
            JsonNode actions = proposals.path("allowedActions");
            if (!proposals.isObject() || !proposals.path("enabled").isBoolean()
                || !actions.isArray() || actions.size() > 16
                || (proposals.path("enabled").asBoolean() && actions.isEmpty())) {
                return Validation.invalid("REVIEW_PROPOSAL_ACTIONS_INVALID",
                    "Action proposals require an explicit enabled flag and at most 16 allowed action names.");
            }
            for (JsonNode action : actions) {
                if (!action.isTextual() || !action.asText().matches("[a-z][a-z0-9_]{0,119}")) {
                    return Validation.invalid("REVIEW_PROPOSAL_ACTIONS_INVALID",
                        "Each reviewable action must be an exact registered action name.");
                }
            }
            JsonNode lookup = proposals.path("targetLookup");
            if (!lookup.isMissingNode() && !lookup.isNull()
                && (!lookup.isObject() || !lookup.path("action").asText("").matches("[a-z][a-z0-9_]{0,119}")
                    || !lookup.path("parameter").asText("").matches("[A-Za-z][A-Za-z0-9_]{0,79}")
                    || (lookup.hasNonNull("vectorSpace") && !lookup.path("vectorSpace").asText("").matches("[a-z0-9][a-z0-9._-]{0,119}")))) {
                return Validation.invalid("REVIEW_TARGET_LOOKUP_INVALID",
                    "Target lookup requires an exact READ action/parameter and an optional authorized vector space.");
            }
        }
        return Validation.valid(config.deepCopy());
    }

    private Validation validateConversationHandover(JsonNode config) {
        if (!config.isObject()
            || !"LOOMAI_CONVERSATION_HANDOVER_CONFIG_V1".equals(config.path("contractVersion").asText(""))) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_CONFIG_INVALID",
                "conversationHandover.contractVersion must be LOOMAI_CONVERSATION_HANDOVER_CONFIG_V1."
            );
        }
        String bindingId = config.path("channelBindingId").asText("").trim();
        if (!config.path("enabled").asBoolean(false)
            || !"request_conversation_handover".equals(config.path("actionId").asText(""))
            || !isStableBindingIdOrManagedReference(bindingId)) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_CONFIG_INVALID",
                "Conversation Handover requires its canonical action and a stable channel binding ID."
            );
        }
        JsonNode actionBinding = config.path("actionBinding");
        if (!actionBinding.isObject()
            || !"request_conversation_handover".equals(actionBinding.path("actionId").asText(""))
            || !"REQUEST_HANDOVER".equals(actionBinding.path("operation").asText(""))
            || !"SERVER_OWNED_RUNTIME_ACTION".equals(actionBinding.path("implementation").asText(""))
            || !actionBinding.path("marketplaceManaged").asBoolean(false)
            || !StringUtils.hasText(actionBinding.path("marketplacePluginId").asText(""))
            || !StringUtils.hasText(actionBinding.path("marketplaceInstallId").asText(""))
            || !StringUtils.hasText(actionBinding.path("marketplacePluginVersion").asText(""))) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_ACTION_BINDING_INVALID",
                "Conversation Handover requires the reviewed server-owned runtime action binding."
            );
        }
        if (!"REQUIRE_USER_CONFIRMATION".equals(config.path("modelInitiatedPolicy").asText(""))
            || !config.path("userCanCancelPending").asBoolean(false)
            || !config.path("userCanResumeAi").asBoolean(false)
            || config.path("activeIdleAutoResume").asBoolean(true)
            || !"EXPIRED_REQUIRES_EXPLICIT_RECOVERY".equals(config.path("queueTimeoutOutcome").asText(""))
            || !"SAFE_TEXT_AND_ATTACHMENT_REFS".equals(config.path("transcriptProjection").asText(""))) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_POLICY_INVALID",
                "Conversation Handover V1 requires confirmation, explicit recovery, and safe transcript projection."
            );
        }
        int queueTimeoutSeconds = config.path("queueTimeoutSeconds").asInt(-1);
        if (queueTimeoutSeconds < 30 || queueTimeoutSeconds > 3_600) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_POLICY_INVALID",
                "conversationHandover.queueTimeoutSeconds must be between 30 and 3600."
            );
        }
        JsonNode intake = config.path("intake");
        if (!intake.isObject() || !intake.path("fields").isArray() || intake.path("fields").size() > 6) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_INTAKE_INVALID",
                "conversationHandover.intake requires a bounded fields array."
            );
        }
        JsonNode channel = config.path("channel");
        if (!channel.isObject()
            || !StringUtils.hasText(channel.path("adapterImplementationId").asText(""))
            || !StringUtils.hasText(channel.path("adapterVersion").asText(""))
            || !bindingId.equals(channel.path("bindingId").asText(""))
            || !StringUtils.hasText(channel.path("providerBaseUrl").asText(""))
            || !StringUtils.hasText(channel.path("providerApiKeySecretRef").asText(""))
            || !StringUtils.hasText(channel.path("runtimeCallbackSigningSecretRef").asText(""))
            || !StringUtils.hasText(channel.path("providerWebhookSigningSecretRef").asText(""))) {
            return Validation.invalid(
                "CONVERSATION_HANDOVER_CHANNEL_INVALID",
                "Conversation Handover requires one reviewed channel binding and deployment secret references."
            );
        }
        return Validation.valid(config.deepCopy());
    }

    private boolean isStableBindingIdOrManagedReference(String value) {
        return value.matches("^[a-z][a-z0-9-]{1,79}$")
            || value.matches("\\$\\{MANAGED_[A-Z0-9_]{1,119}}");
    }

    private Validation validateSpecialistBundles(JsonNode configured,
                                                  List<DeploymentSpecialistBundleSummary> required) {
        if (configured.isMissingNode() || configured.isNull()) {
            configured = objectMapper.createArrayNode();
        }
        if (!configured.isArray()) {
            return Validation.invalid(
                "BEHAVIOR_SPECIALIST_BUNDLES_INVALID",
                "specialistBundles must be an array."
            );
        }
        if (configured.size() != required.size()) {
            return Validation.invalid(
                "BEHAVIOR_SPECIALIST_BUNDLES_REQUIRED",
                required.isEmpty()
                    ? "The selected behavior does not accept specialist bundles."
                    : "Install the exact required specialist bundle for the selected behavior."
            );
        }
        Map<String, DeploymentSpecialistBundleSummary> expected = required.stream()
            .collect(java.util.stream.Collectors.toMap(
                DeploymentSpecialistBundleSummary::bundleId,
                value -> value,
                (left, right) -> left,
                LinkedHashMap::new
            ));
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (JsonNode item : configured) {
            if (!item.isObject()) {
                return Validation.invalid(
                    "BEHAVIOR_SPECIALIST_BUNDLES_INVALID",
                    "Every specialist bundle selection must be an object."
                );
            }
            String bundleId = item.path("bundleId").asText("").trim();
            DeploymentSpecialistBundleSummary requirement = expected.get(bundleId);
            if (requirement == null || !seen.add(bundleId)) {
                return Validation.invalid(
                    "BEHAVIOR_SPECIALIST_BUNDLES_INVALID",
                    "specialistBundles contains an unsupported or duplicate bundle: " + bundleId
                );
            }
            if (!SPECIALIST_BUNDLE_CONTRACT_VERSION.equals(item.path("contractVersion").asText(""))
                || !supportedSpecialistBundleHashes(bundleId).contains(item.path("contentHash").asText(""))
                || !exactStrings(item.path("specialistRefs"), requirement.specialistRefs())
                || !exactStrings(item.path("chainRefs"), requirement.chainRefs())
                || !StringUtils.hasText(item.path("marketplacePluginId").asText(""))
                || !StringUtils.hasText(item.path("marketplacePluginVersionId").asText(""))
                || !StringUtils.hasText(item.path("marketplacePluginVersion").asText(""))
                || !StringUtils.hasText(item.path("marketplaceInstallId").asText(""))
                || !item.path("marketplaceManaged").asBoolean(false)) {
                return Validation.invalid(
                    "BEHAVIOR_SPECIALIST_BUNDLES_INVALID",
                    "Specialist bundle selection does not match the reviewed behavior contract: " + bundleId
                );
            }
        }
        return Validation.valid(configured.deepCopy());
    }

    public boolean supportsSpecialistBundle(String behaviorType,
                                            String bundleId,
                                            String contractVersion,
                                            String contentHash,
                                            List<String> specialistRefs,
                                            List<String> chainRefs) {
        BehaviorContract behavior = requireContract(
            DeploymentBehaviorType.require(behaviorType)
        );
        return behavior.requiredSpecialistBundles().stream().anyMatch(expected ->
            expected.bundleId().equals(bundleId)
                && expected.contractVersion().equals(contractVersion)
                && supportedSpecialistBundleHashes(bundleId).contains(contentHash)
                && expected.specialistRefs().equals(specialistRefs)
                && expected.chainRefs().equals(chainRefs)
        );
    }

    private Set<String> supportedSpecialistBundleHashes(String bundleId) {
        return switch (bundleId) {
            case AGENTIC_SPECIALIST_BUNDLE_ID -> Set.of(
                AGENTIC_SPECIALIST_BUNDLE_HASH_V100,
                AGENTIC_SPECIALIST_BUNDLE_HASH_V101
            );
            case SMART_BRAIN_SPECIALIST_BUNDLE_ID -> Set.of(
                SMART_BRAIN_SPECIALIST_BUNDLE_HASH_V100
            );
            default -> Set.of();
        };
    }

    private boolean exactStrings(JsonNode values, List<String> expected) {
        if (!values.isArray()) {
            return false;
        }
        LinkedHashSet<String> actual = new LinkedHashSet<>();
        values.forEach(value -> actual.add(value.asText("")));
        return actual.size() == values.size() && actual.equals(new LinkedHashSet<>(expected));
    }

    private Validation validateSmartBrain(JsonNode config) {
        if (!config.isObject()
            || !"LOOMAI_SMART_BRAIN_CONFIG_V1".equals(config.path("contractVersion").asText(""))) {
            return Validation.invalid(
                "SMART_BRAIN_CONFIG_INVALID",
                "smartBrain.contractVersion must be LOOMAI_SMART_BRAIN_CONFIG_V1."
            );
        }
        int maxEventBytes = config.path("maxEventBytes").asInt(-1);
        if (maxEventBytes < 1_024 || maxEventBytes > 1_048_576) {
            return Validation.invalid(
                "SMART_BRAIN_EVENT_LIMIT_INVALID",
                "smartBrain.maxEventBytes must be between 1024 and 1048576."
            );
        }
        JsonNode triggers = config.path("triggers");
        if (!triggers.isArray() || triggers.isEmpty() || triggers.size() > 32) {
            return Validation.invalid(
                "SMART_BRAIN_TRIGGER_REGISTRY_INVALID",
                "smartBrain.triggers must contain between 1 and 32 registered triggers."
            );
        }
        LinkedHashSet<String> triggerCodes = new LinkedHashSet<>();
        for (JsonNode trigger : triggers) {
            String code = trigger.path("code").asText("").trim();
            if (!code.matches("^[a-z][a-z0-9-]{1,63}$") || !triggerCodes.add(code)) {
                return Validation.invalid(
                    "SMART_BRAIN_TRIGGER_REGISTRY_INVALID",
                    "Every Smart Brain trigger requires a unique lower-kebab-case code."
                );
            }
            if (!"smart-brain-event-analyst@1".equals(trigger.path("specialistRef").asText(""))) {
                return Validation.invalid(
                    "SMART_BRAIN_SPECIALIST_UNSUPPORTED",
                    "Smart Brain V1 triggers use the server-owned smart-brain-event-analyst@1 specialist."
                );
            }
            JsonNode eventTypes = trigger.path("eventTypes");
            if (!eventTypes.isArray() || eventTypes.isEmpty() || eventTypes.size() > 16) {
                return Validation.invalid(
                    "SMART_BRAIN_EVENT_TYPES_INVALID",
                    "Every Smart Brain trigger requires between 1 and 16 event types."
                );
            }
            LinkedHashSet<String> types = new LinkedHashSet<>();
            for (JsonNode eventType : eventTypes) {
                String value = eventType.asText("").trim();
                if (!value.matches("^[A-Za-z0-9][A-Za-z0-9._/-]{1,199}$") || !types.add(value)) {
                    return Validation.invalid(
                        "SMART_BRAIN_EVENT_TYPES_INVALID",
                        "Smart Brain event types must be unique stable identifiers."
                    );
                }
            }
        }
        JsonNode schedules = config.path("schedules");
        if (!schedules.isArray() || schedules.size() > 16) {
            return Validation.invalid(
                "SMART_BRAIN_SCHEDULES_INVALID",
                "smartBrain.schedules must be an array with at most 16 schedules."
            );
        }
        LinkedHashSet<String> scheduleCodes = new LinkedHashSet<>();
        for (JsonNode schedule : schedules) {
            String code = schedule.path("code").asText("").trim();
            String triggerCode = schedule.path("triggerCode").asText("").trim();
            String cron = schedule.path("cron").asText("").trim();
            String zoneId = schedule.path("zoneId").asText("").trim();
            if (!code.matches("^[a-z][a-z0-9-]{1,63}$")
                || !scheduleCodes.add(code)
                || !triggerCodes.contains(triggerCode)
                || cron.length() < 9
                || cron.length() > 120
                || zoneId.isEmpty()
                || zoneId.length() > 80) {
                return Validation.invalid(
                    "SMART_BRAIN_SCHEDULES_INVALID",
                    "Every schedule requires a unique code, registered triggerCode, Quartz cron expression, and zoneId."
                );
            }
            try {
                java.time.ZoneId.of(zoneId);
            } catch (RuntimeException exception) {
                return Validation.invalid("SMART_BRAIN_SCHEDULES_INVALID", "Smart Brain schedule zoneId is invalid.");
            }
        }
        JsonNode delivery = config.path("delivery");
        String mode = delivery.path("mode").asText("");
        if (!Set.of("POLL", "SIGNED_WEBHOOK").contains(mode)) {
            return Validation.invalid(
                "SMART_BRAIN_DELIVERY_INVALID",
                "smartBrain.delivery.mode must be POLL or SIGNED_WEBHOOK."
            );
        }
        String callbackUrl = delivery.path("callbackUrl").asText("").trim();
        if ("SIGNED_WEBHOOK".equals(mode)) {
            try {
                URI uri = URI.create(callbackUrl);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                    throw new IllegalArgumentException();
                }
            } catch (RuntimeException exception) {
                return Validation.invalid(
                    "SMART_BRAIN_DELIVERY_INVALID",
                    "Signed webhook delivery requires an HTTPS callback URL without embedded credentials."
                );
            }
        } else if (!callbackUrl.isEmpty()) {
            return Validation.invalid(
                "SMART_BRAIN_DELIVERY_INVALID",
                "POLL delivery must not declare a callback URL."
            );
        }
        return Validation.valid(config.deepCopy());
    }

    public RuntimeRequirements releaseRequirements(JsonNode behaviorConfig) {
        DeploymentBehaviorType behaviorType = DeploymentBehaviorType.require(
            behaviorConfig == null ? null : behaviorConfig.path("type").asText("")
        );
        BehaviorContract behavior = requireContract(behaviorType);
        LinkedHashSet<String> capabilities = new LinkedHashSet<>(behavior.requiredRuntimeCapabilities());
        LinkedHashSet<String> endpointClasses = new LinkedHashSet<>(behavior.requiredRuntimeEndpointClasses());
        LinkedHashSet<String> migrationIds = new LinkedHashSet<>(behavior.requiredRuntimeMigrationIds());
        LinkedHashSet<String> verificationPackIds = new LinkedHashSet<>(behavior.baselineVerificationPackIds());
        LinkedHashSet<String> executionExtensions = stringSet(behaviorConfig.path("executionExtensions"));
        if (com.ai.fabric.platform.backend.deployment.specialist.SpecialistBundleDelivery.requiresArtifact(behaviorConfig, objectMapper)) {
            capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.SpecialistBundleDelivery.CAPABILITY);
        }
        boolean managedTasks = com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.enabled(behaviorConfig);
        if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.enabled(behaviorConfig)) {
            capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.CAPABILITY);
            if (com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.enabled(behaviorConfig)) {
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.CAPABILITY);
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.CAPABILITY_GRANTS);
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.CAPABILITY_EXECUTION);
                for (var member : com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.profiles(behaviorConfig)) {
                    if (member.has("managerGuidance"))
                        capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.CAPABILITY_GUIDANCE);
                    if (member.path("external").has("decisionProfile"))
                        capabilities.add("adaptive.v2".equals(member.at("/external/decisionProfile/id").textValue())
                            ? com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.CAPABILITY_DISCOVERY
                            : com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.CAPABILITY_ADAPTIVE);
                }
                capabilities.add("mcp-live-progress-v1");
                migrationIds.add("external-worker-runs-v31");
                if (managedTasks) {
                    capabilities.add("deployment-local-provider-budget-task-pool-v1");
                    migrationIds.add("provider-budget-task-pool-v1");
                }
                endpointClasses.add("external-worker-control");
            }
            if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.applicationTask(behaviorConfig))
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.BACKGROUND_CAPABILITY);
            if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.backgroundWrites(behaviorConfig))
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.WRITE_CAPABILITY);
            if (behaviorConfig.at("/workflowAssistance/managedTeam").isObject())
                capabilities.add("managed-workflow-team-v1");
            if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.businessChat(behaviorConfig))
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.TEAM_CAPABILITY);
            if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.extendedBundleRequired(behaviorConfig))
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.EXTENDED_BUNDLE_CAPABILITY);
            capabilities.add("ai-fabric-execution");
            endpointClasses.add("chat-query");
            migrationIds.add("workflow-execution-checkpoint-v27");
            migrationIds.add("protected-conversation-message-capacity-v28");
            if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.goalEnabled(behaviorConfig)) {
                capabilities.add(com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.GOAL_CAPABILITY);
                for (JsonNode profile : behaviorConfig.at("/workflowAssistance/profiles")) {
                    if (profile.path("delegatedProfiles").isArray() && !profile.path("delegatedProfiles").isEmpty()) {
                        capabilities.add("workflow-goal-profile-delegation-v1");
                        break;
                    }
                }
                endpointClasses.add("canonical-goal-work-control");
                migrationIds.add("workflow-goal-continuation-v29");
            }
        }
        if (managedTasks) {
            capabilities.add(com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.CAPABILITY);
            capabilities.add("ai-fabric-execution");
            endpointClasses.add("managed-task-execute");
            for (JsonNode task : behaviorConfig.at("/managedTasks/tasks")) {
                if (!task.path("writeActions").isEmpty() || com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.referencesSpecialist(task)
                    || "HUMAN_REVIEW".equals(task.path("confirmationMode").asText())) {
                    capabilities.add(com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler.EXTENDED_CAPABILITY);
                    endpointClasses.add("managed-task-decision");
                    break;
                }
            }
        }
        for (String extensionCode : executionExtensions) {
            ExecutionExtensionContract extension = requireExecutionExtension(extensionCode);
            if (!extension.compatibleBehaviorTypes().contains(behaviorType)) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    extensionCode + " is not compatible with " + behaviorType.name() + "."
                );
            }
            capabilities.addAll(extension.requiredRuntimeCapabilities());
            endpointClasses.addAll(extension.requiredRuntimeEndpointClasses());
            migrationIds.addAll(extension.requiredRuntimeMigrationIds());
            verificationPackIds.addAll(extension.verificationPackIds());
        }
        return new RuntimeRequirements(
            behaviorType.name(),
            List.copyOf(stringSet(behaviorConfig.path("activation").path("sources"))),
            List.copyOf(stringSet(behaviorConfig.path("channelBindings"))),
            List.copyOf(executionExtensions),
            List.copyOf(capabilities),
            List.copyOf(endpointClasses),
            List.copyOf(migrationIds),
            List.copyOf(verificationPackIds),
            selectedSpecialistBundles(
                behaviorConfig.path("specialistBundles"),
                behavior.requiredSpecialistBundles()
            ),
            behavior.releaseRequiresCapabilityManifest() || !executionExtensions.isEmpty() || managedTasks
        );
    }

    private List<DeploymentSpecialistBundleSummary> selectedSpecialistBundles(
        JsonNode configured,
        List<DeploymentSpecialistBundleSummary> required
    ) {
        if (required.isEmpty()) {
            return List.of();
        }
        if (!configured.isArray()) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "The deployment behavior does not contain its reviewed specialist bundle selection."
            );
        }
        Map<String, JsonNode> selected = new LinkedHashMap<>();
        configured.forEach(item -> selected.put(item.path("bundleId").asText(""), item));
        return required.stream().map(expected -> {
            JsonNode item = selected.get(expected.bundleId());
            if (item == null || !supportedSpecialistBundleHashes(expected.bundleId())
                .contains(item.path("contentHash").asText(""))) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The deployment behavior specialist bundle selection is not a reviewed revision: "
                        + expected.bundleId()
                );
            }
            return new DeploymentSpecialistBundleSummary(
                expected.bundleId(),
                expected.contractVersion(),
                item.path("contentHash").asText(),
                expected.behaviorTypes(),
                expected.specialistRefs(),
                expected.chainRefs(),
                expected.resourceLocations()
            );
        }).toList();
    }

    public BehaviorContract requireContract(DeploymentBehaviorType behaviorType) {
        BehaviorContract contract = contracts.get(behaviorType);
        if (contract == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported behaviorType: " + behaviorType);
        }
        return contract;
    }

    private Validation validateSelection(JsonNode node,
                                         List<String> allowed,
                                         boolean requireNonEmpty,
                                         String code,
                                         String field) {
        if (!node.isArray()) {
            return Validation.invalid(code, field + " must be an array.");
        }
        Set<String> values = new LinkedHashSet<>();
        for (JsonNode entry : node) {
            String value = entry.asText("").trim();
            if (value.isEmpty() || !allowed.contains(value) || !values.add(value)) {
                return Validation.invalid(code, field + " contains an unsupported or duplicate value: " + value);
            }
        }
        if (requireNonEmpty && values.isEmpty()) {
            return Validation.invalid(code, field + " must select at least one value.");
        }
        return Validation.valid(node.deepCopy());
    }

    private Validation requireExactValues(JsonNode node,
                                          List<String> expected,
                                          String code,
                                          String field) {
        Validation selection = validateSelection(node, expected, !expected.isEmpty(), code, field);
        if (!selection.valid()) {
            return selection;
        }
        Set<String> actual = new LinkedHashSet<>();
        node.forEach(item -> actual.add(item.asText()));
        if (!actual.equals(new LinkedHashSet<>(expected))) {
            return Validation.invalid(code, field + " is server-owned and must match the selected behavior contract.");
        }
        return selection;
    }

    private DeploymentBehaviorSummary toSummary(BehaviorContract contract) {
        return new DeploymentBehaviorSummary(
            contract.type().name(),
            contract.name(),
            contract.description(),
            SCHEMA_VERSION,
            CONTRACT_VERSION,
            readinessLookup.bestMaturity(contract.type().name(), contract.maturity()),
            true,
            contract.releaseRequiresCapabilityManifest(),
            contract.availabilityMessage(),
            contract.activationSources(),
            contract.channelBindings(),
            contract.allowedExecutionExtensions(),
            contract.requiredRuntimeCapabilities(),
            contract.requiredRuntimeEndpointClasses(),
            contract.requiredRuntimeMigrationIds(),
            contract.baselineVerificationPackIds(),
            contract.requiredSpecialistBundles(),
            defaultConfig(contract.type())
        );
    }

    private DeploymentExecutionExtensionSummary toSummary(ExecutionExtensionContract contract) {
        return new DeploymentExecutionExtensionSummary(
            contract.code(),
            contract.name(),
            contract.description(),
            contract.maturity(),
            contract.availabilityMessage(),
            contract.compatibleBehaviorTypes().stream().map(Enum::name).toList(),
            contract.requiredRuntimeCapabilities(),
            contract.requiredRuntimeEndpointClasses(),
            contract.requiredRuntimeMigrationIds(),
            contract.verificationPackIds()
        );
    }

    private ArrayNode strings(List<String> values) {
        ArrayNode out = objectMapper.createArrayNode();
        values.forEach(out::add);
        return out;
    }

    private Map<DeploymentBehaviorType, BehaviorContract> buildContracts() {
        Map<DeploymentBehaviorType, BehaviorContract> result = new LinkedHashMap<>();
        result.put(DeploymentBehaviorType.CONVERSATIONAL, new BehaviorContract(
            DeploymentBehaviorType.CONVERSATIONAL,
            "Conversational Assistant",
            "A person asks and receives a bounded answer, clarification, structured result, or governed next step.",
            "PLATFORM_SELECTABLE",
            false,
            "Authoring is available. Hosted and market-ready claims are shown only when an exact template release has current stored evidence.",
            List.of("AUTHENTICATED_INTERACTIVE"),
            List.of("BACKEND_API", "DOCKED_COMPOSER", "MAX_MODE", "INLINE_ASSISTANT", "QUERY_ONCE"),
            List.of("GOVERNED_RESOLVER", "HUMAN_REVIEW", "CONVERSATION_HANDOVER", SpecialistAssistanceCompiler.EXTENSION),
            "OPTIONAL_BACKEND_SESSION",
            List.of("ai-fabric-core", "ai-fabric-chat-session"),
            List.of("chat-query", "query-once", "session-management"),
            List.of(),
            List.of("conversational-behavior-v1"),
            List.of()
        ));
        result.put(DeploymentBehaviorType.AGENTIC_SPECIALIST_TEAM, new BehaviorContract(
            DeploymentBehaviorType.AGENTIC_SPECIALIST_TEAM,
            "Agentic Specialist Team",
            "A bounded manager coordinates exact-version, read-only specialists for a larger task.",
            "PLATFORM_SELECTABLE",
            true,
            "Authoring is available. Apply requires a reviewed source artifact that proves durable specialist-chain support.",
            List.of("AUTHENTICATED_INTERACTIVE", "TRUSTED_APPLICATION"),
            List.of("BACKEND_API", "MAX_MODE"),
            List.of("HUMAN_REVIEW"),
            "JDBC_CHECKPOINTED",
            List.of("ai-fabric-execution", "specialist-chains", "jdbc-specialist-chain-state"),
            List.of("chain-execute", "chain-submit", "chain-status-result", "chain-cancel"),
            List.of("ai-specialist-chain-execution-v1"),
            List.of("agentic-specialist-team-v1"),
            List.of(agenticSpecialistBundle())
        ));
        result.put(DeploymentBehaviorType.SMART_BRAIN, new BehaviorContract(
            DeploymentBehaviorType.SMART_BRAIN,
            "Smart Brain",
            "Trusted events or schedules initiate durable, proactive read-only analysis without fabricating a chat turn.",
            "PLATFORM_SELECTABLE",
            true,
            "Authoring is available. Apply requires a reviewed source artifact that proves deployment-local event ingress and durable result delivery.",
            List.of("TRUSTED_APPLICATION", "CLOUD_EVENT", "SCHEDULED"),
            List.of("BACKEND_API", "SIGNED_WEBHOOK"),
            List.of(),
            "DURABLE_JOB",
            List.of("ai-fabric-execution", "smart-brain-durable-operations", "cloudevents-ingress", "deployment-result-store"),
            List.of("trigger-submit", "operation-status-result", "operation-cancel"),
            List.of(
                "ai-specialist-execution-v1",
                "loomai-smart-brain-operation-v1",
                "loomai-smart-brain-delivery-v1",
                "loomai-smart-brain-scheduler-v1"
            ),
            List.of("smart-brain-behavior-v1"),
            List.of(smartBrainSpecialistBundle())
        ));
        return Collections.unmodifiableMap(new LinkedHashMap<>(result));
    }

    private DeploymentSpecialistBundleSummary agenticSpecialistBundle() {
        return new DeploymentSpecialistBundleSummary(
            AGENTIC_SPECIALIST_BUNDLE_ID,
            SPECIALIST_BUNDLE_CONTRACT_VERSION,
            AGENTIC_SPECIALIST_BUNDLE_HASH_V101,
            List.of(DeploymentBehaviorType.AGENTIC_SPECIALIST_TEAM.name()),
            List.of(
                "deployment-intelligence-manager@1",
                "deployment-knowledge-specialist@1",
                "deployment-runtime-state-specialist@1"
            ),
            List.of("deployment-intelligence-team@1"),
            List.of(
                "classpath:ai-chains/deployment-intelligence-team.yml",
                "classpath:ai-specialists/deployment-intelligence-team.yml",
                "classpath:ai-specialists/deployment-knowledge-specialist.yml"
            )
        );
    }

    private DeploymentSpecialistBundleSummary smartBrainSpecialistBundle() {
        return new DeploymentSpecialistBundleSummary(
            SMART_BRAIN_SPECIALIST_BUNDLE_ID,
            SPECIALIST_BUNDLE_CONTRACT_VERSION,
            SMART_BRAIN_SPECIALIST_BUNDLE_HASH_V100,
            List.of(DeploymentBehaviorType.SMART_BRAIN.name()),
            List.of("smart-brain-event-analyst@1"),
            List.of(),
            List.of("classpath:ai-specialists/smart-brain-event-analyst.yml")
        );
    }

    private Map<String, ExecutionExtensionContract> buildExtensionContracts() {
        Map<String, ExecutionExtensionContract> result = new LinkedHashMap<>();
        result.put(SpecialistAssistanceCompiler.EXTENSION, new ExecutionExtensionContract(
            SpecialistAssistanceCompiler.EXTENSION,
            "Specialist Assistance",
            "One canonical conversation can consult configured read-only specialists and bounded official specialist chains.",
            "PLATFORM_SELECTABLE",
            "Apply requires a runtime attesting the compiled specialist assistance contract and canonical conversation completion boundary.",
            List.of(DeploymentBehaviorType.CONVERSATIONAL),
            List.of("ai-fabric-execution", SpecialistAssistanceCompiler.CAPABILITY, "specialist-chains", "jdbc-specialist-chain-state"),
            List.of(),
            List.of("ai-specialist-chain-execution-v1"),
            List.of(SpecialistAssistanceVerificationPack.ID)
        ));
        result.put("GOVERNED_RESOLVER", new ExecutionExtensionContract(
            "GOVERNED_RESOLVER",
            "Governed Resolver",
            "Turns one approved proposal into a registered, revalidated application action with a durable receipt.",
            "PLATFORM_SELECTABLE",
            "Apply requires a reviewed runtime artifact that exposes the governed proposal and receipt lifecycle.",
            List.of(DeploymentBehaviorType.CONVERSATIONAL),
            List.of("ai-fabric-execution", "governed-action-proposals", "jdbc-action-receipts"),
            List.of("action-proposal-submit", "action-proposal-confirm", "action-receipt-status"),
            List.of("ai-action-proposal-receipt-v1"),
            List.of("governed-resolver-v1")
        ));
        result.put("HUMAN_REVIEW", new ExecutionExtensionContract(
            "HUMAN_REVIEW",
            "Human Review",
            "Routes an action proposal into a durable, separately authorized reviewer decision lifecycle.",
            "PLATFORM_SELECTABLE",
            "Apply requires durable review tables, customer-owned reviewer authorization, safe review APIs, and a reviewed source artifact.",
            List.of(DeploymentBehaviorType.CONVERSATIONAL, DeploymentBehaviorType.AGENTIC_SPECIALIST_TEAM),
            List.of("ai-fabric-execution", "action-proposal-human-review", "jdbc-review-state"),
            List.of("review-inbox", "review-detail", "review-decision", "review-outcome"),
            List.of("ai-action-proposal-receipt-v1", "ai-review-task-v1", "ai-review-dispatch-v1"),
            List.of("human-review-action-proposal-v1")
        ));
        result.put("CONVERSATION_HANDOVER", new ExecutionExtensionContract(
            "CONVERSATION_HANDOVER",
            "Conversation Handover",
            "Temporarily transfers response ownership to a human channel while preserving deployment-local conversation authority.",
            "PLATFORM_SELECTABLE",
            "Apply requires the canonical handover action, a reviewed conversation-channel integration, durable control state, and current hosted evidence.",
            List.of(DeploymentBehaviorType.CONVERSATIONAL),
            List.of(
                "ai-fabric-chat-session",
                "conversation-control",
                "canonical-conversation-orchestration-state",
                "participant-messages",
                "conversation-turn-leases",
                "durable-conversation-handover",
                "conversation-channel-outbox",
                "conversation-event-stream"
            ),
            List.of(
                "canonical-conversation-message",
                "owner-handover-control",
                "conversation-event-stream-replay",
                "conversation-channel-dispatch",
                "conversation-channel-callback",
                "explicit-ai-resume"
            ),
            List.of(
                "loomai-conversation-handover-v1",
                "loomai-conversation-orchestration-state-v1"
            ),
            List.of("conversation-handover-v1")
        ));
        return Collections.unmodifiableMap(new LinkedHashMap<>(result));
    }

    private ExecutionExtensionContract requireExecutionExtension(String code) {
        ExecutionExtensionContract contract = extensionContracts.get(code);
        if (contract == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported execution extension: " + code);
        }
        return contract;
    }

    private LinkedHashSet<String> stringSet(JsonNode values) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (values != null && values.isArray()) {
            values.forEach(value -> {
                String normalized = value.asText("").trim();
                if (!normalized.isEmpty()) {
                    result.add(normalized);
                }
            });
        }
        return result;
    }

    public record BehaviorContract(
        DeploymentBehaviorType type,
        String name,
        String description,
        String maturity,
        boolean releaseRequiresCapabilityManifest,
        String availabilityMessage,
        List<String> activationSources,
        List<String> channelBindings,
        List<String> allowedExecutionExtensions,
        String durabilityMode,
        List<String> requiredRuntimeCapabilities,
        List<String> requiredRuntimeEndpointClasses,
        List<String> requiredRuntimeMigrationIds,
        List<String> baselineVerificationPackIds,
        List<DeploymentSpecialistBundleSummary> requiredSpecialistBundles
    ) {
    }

    public record RuntimeRequirements(
        String behaviorType,
        List<String> activationSources,
        List<String> channelBindings,
        List<String> executionExtensions,
        List<String> capabilities,
        List<String> endpointClasses,
        List<String> migrationIds,
        List<String> verificationPackIds,
        List<DeploymentSpecialistBundleSummary> specialistBundles,
        boolean capabilityManifestRequired
    ) {
    }

    private record ExecutionExtensionContract(
        String code,
        String name,
        String description,
        String maturity,
        String availabilityMessage,
        List<DeploymentBehaviorType> compatibleBehaviorTypes,
        List<String> requiredRuntimeCapabilities,
        List<String> requiredRuntimeEndpointClasses,
        List<String> requiredRuntimeMigrationIds,
        List<String> verificationPackIds
    ) {
    }

    public record Validation(boolean valid, String code, String message, JsonNode normalizedConfig) {
        static Validation valid(JsonNode normalizedConfig) {
            return new Validation(true, null, null, normalizedConfig);
        }

        static Validation invalid(String code, String message) {
            return new Validation(false, code, message, null);
        }
    }
}
