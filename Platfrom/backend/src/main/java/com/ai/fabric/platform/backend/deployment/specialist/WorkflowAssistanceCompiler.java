package com.ai.fabric.platform.backend.deployment.specialist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** Publication of configurable workflow specialists, not another inference/execution loop. */
public final class WorkflowAssistanceCompiler {
    public static final String FIELD = "workflowAssistance";
    public static final String CONTRACT = "LOOMAI_WORKFLOW_ASSISTANCE_V1";
    public static final String CAPABILITY = "configured-workflow-assistance";
    public static final String GOAL_CAPABILITY = "goal-driven-workflow-assistance";
    public static final String APPLICATION_TASK = "APPLICATION_TASK";
    public static final String WRITE_CAPABILITY = "background-connector-write-v1";
    public static boolean backgroundWrites(JsonNode behavior) {
        if (!applicationTask(behavior)) return false;
        for (var profile : behavior.at("/workflowAssistance/profiles"))
            if (!profile.path("writeActions").isEmpty()) return true;
        return false;
    }
    public static final String BACKGROUND_CAPABILITY = "background-application-task-v1";
    public static boolean applicationTask(JsonNode behavior) {
        return enabled(behavior) && APPLICATION_TASK.equals(behavior.at("/workflowAssistance/entryPoint").textValue());
    }
    public static final String TEAM_CAPABILITY = "conversation-delegation-v1";
    public static boolean businessChat(JsonNode behavior) {
        return enabled(behavior) && "BUSINESS_CHAT".equals(behavior.path(FIELD).path("entryPoint").asText());
    }
    public static final String EXTENDED_BUNDLE_CAPABILITY = "workflow-bundle-capacity-v2";
    public static final String PROJECTOR = "workflow-answer@1";
    // Base64 stays below Linux's single environment-entry limit, including its key.
    public static final int MAX_BYTES = 96_000;
    private final ObjectMapper mapper;
    public WorkflowAssistanceCompiler(ObjectMapper mapper) { this.mapper = mapper; }
    public static boolean enabled(JsonNode behavior) { return behavior.path(FIELD).path("enabled").asBoolean(false); }
    public static boolean goalEnabled(JsonNode behavior) { return enabled(behavior) && behavior.path(FIELD).path("goal").path("enabled").asBoolean(false); }
    public static boolean extendedBundleRequired(JsonNode behavior) {
        var bundle = behavior.path(FIELD).path("compiled");
        return bundle.isObject() && bundle.toString().getBytes(StandardCharsets.UTF_8).length > 65_536;
    }

    public void validateConfiguration(JsonNode behavior) {
        var config = behavior.path(FIELD);
        if (config.isMissingNode() || config.isNull()) return;
        require(config.isObject() && config.path("enabled").isBoolean(), "Workflow assistance needs an explicit enabled flag.");
        only(config, "enabled", "profiles", "taskBindings", "defaultProfileId", "policy", "goal", "compiled", "contentHash",
            "entryPoint", "managerMode", "managedTeam");
        ExternalWorkerBinding.validate(config);
        if (!enabled(behavior)) return;
        boolean managed = config.has("managedTeam");
        if (managed) {
            var options = config.path("managedTeam");
            only(options, "version", "continuityMinutes", "discovery", "workingMemory");
            number(options, "version", 1, 1);
            number(options, "continuityMinutes", 0, 60);
            require(goalEnabled(behavior) && !applicationTask(behavior)
                && "DELEGATE_ONLY".equals(config.path("managerMode").asText())
                && options.path("workingMemory").isBoolean()
                && List.of("AUTOMATIC", "FULL").contains(options.path("discovery").asText()),
                "Managed teams require a delegation-only manager, a supported discovery mode and a goal policy.");
            require(config.at("/policy/maxModelCalls").asInt() >= 3,
                "Allow calls for manager selection, specialist work and manager review.");
        }
        if (businessChat(behavior)) {
            require("DELEGATE_ONLY".equals(config.path("managerMode").asText()) && config.path("taskBindings").isArray()
                && config.path("taskBindings").isEmpty(), "A conversation manager delegates only and cannot bind authoring tasks.");
            require(goalEnabled(behavior), "A conversation team requires autonomous execution.");
        } else if (applicationTask(behavior)) {
            require(!config.has("managerMode") && goalEnabled(behavior) && config.path("taskBindings").isArray()
                && !config.path("taskBindings").isEmpty(), "Background autonomy needs a goal and an explicit task binding.");
            require(backgroundWrites(behavior) || config.at("/policy/maxWriteSteps").asInt(-1) == 0,
                "Read-only background tasks require a zero write limit.");
            require(!backgroundWrites(behavior) || config.at("/policy/maxWriteSteps").asInt(-1) > 0,
                "Selected business WRITE actions require a positive write limit.");
        } else {
            require((managed || !config.has("managerMode")) && !config.has("entryPoint"), "Unknown workflow entry point.");
        }
        require("CONVERSATIONAL".equals(behavior.path("type").asText()), "Interactive workflow assistance requires Conversational behavior.");
        var policy = config.path("policy");
        only(policy, "maxActionSteps", "maxWriteSteps", "maxModelCalls", "maxCorrections", "deadlineSeconds");
        boolean autonomous = goalEnabled(behavior);
        if (config.hasNonNull("goal")) {
            var goal = config.path("goal");
            only(goal, "enabled", "maxElapsedSeconds", "continuationDelaySeconds", "maxConsecutiveNoProgress", "maxConsecutivePlannerFailures");
            require(goal.path("enabled").isBoolean(), "Goal execution needs an explicit enabled flag.");
            if (autonomous) {
                number(goal, "maxElapsedSeconds", 5, 2_592_000);
                number(goal, "continuationDelaySeconds", 0, 3600);
                number(goal, "maxConsecutiveNoProgress", 1, 1000);
                number(goal, "maxConsecutivePlannerFailures", 1, 100);
            }
        }
        boolean retainedGoalPolicy = config.hasNonNull("goal");
        number(policy, "maxActionSteps", 1, retainedGoalPolicy ? 64 : 8);
        number(policy, "maxWriteSteps", 0, retainedGoalPolicy ? 64 : 3);
        number(policy, "maxModelCalls", 1, retainedGoalPolicy ? 64 : 16);
        number(policy, "maxCorrections", 0, retainedGoalPolicy ? 8 : 2);
        number(policy, "deadlineSeconds", 5, retainedGoalPolicy ? 140 : 120);
        require(policy.path("maxWriteSteps").asInt() <= policy.path("maxActionSteps").asInt(), "Writes cannot exceed the action limit.");
        var profiles = config.path("profiles");
        require(profiles.isArray() && !profiles.isEmpty() && profiles.size() <= 9, "Configure between one and nine workflow profiles.");
        var ids = new LinkedHashSet<String>();
        for (var profile : profiles) {
            only(profile, "id", "name", "purpose", "instructions", "readActions", "writeActions", "delegatedProfiles", "execution", "external", "managerGuidance");
            if (profile.has("managerGuidance")) {
                require(ExternalWorkerBinding.external(profile), "Execution guidance belongs to an external specialist.");
                text(profile, "managerGuidance", 4000);
            }
            var id = text(profile, "id", 48);
            require(id.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*") && ids.add(id), "Workflow profile IDs must be unique lowercase identifiers.");
            text(profile, "name", 120); text(profile, "purpose", 500); text(profile, "instructions", 8000);
            var reads = strings(profile.path("readActions")); var writes = strings(profile.path("writeActions"));
            if (applicationTask(behavior)) {
                require(java.util.stream.Stream.concat(reads.stream(), writes.stream()).noneMatch(action ->
                    com.ai.fabric.platform.backend.assistant.AuthoringNativeCapabilities.READS.contains(action)
                    || com.ai.fabric.platform.backend.assistant.AuthoringNativeCapabilities.WRITES.contains(action)),
                    "Background application profiles accept only installed business READ and WRITE actions.");
            }
            require(!reads.contains(ExternalWorkerBinding.PROPOSAL) && !writes.contains(ExternalWorkerBinding.PROPOSAL),
                "The native worker proposal operation cannot be selected as a business action.");
            require(java.util.Collections.disjoint(reads, writes), "An action cannot be both READ and WRITE in one profile.");
        }
        for (var profile : profiles) {
            var delegates = profile.has("delegatedProfiles") ? strings(profile.path("delegatedProfiles")) : List.<String>of();
            if (!autonomous) continue;
            var rootReads = strings(profile.path("readActions")); var rootWrites = strings(profile.path("writeActions"));
            if (businessChat(behavior) || managed) {
                boolean manager = profile.path("id").equals(config.path("defaultProfileId"));
                // A signed assignment may delegate reasoning without granting any worker command.
                boolean conversationOnly = businessChat(behavior) && ExternalWorkerBinding.enabled(behavior)
                    && "INTERNAL".equals(profile.path("execution").textValue())
                    && profile.path("readActions").isArray() && profile.path("writeActions").isArray();
                require(manager ? delegates.size() == ids.size() - 1 && !delegates.isEmpty()
                    && rootReads.isEmpty() && rootWrites.isEmpty()
                    : delegates.isEmpty() && (conversationOnly || ExternalWorkerBinding.external(profile)
                        || !rootReads.isEmpty() || !rootWrites.isEmpty()),
                    "The manager delegates to every specialist. Only specialists can have direct tools.");
            }
            for (var target : delegates) {
                require(ids.contains(target) && !target.equals(profile.path("id").asText()), "Select an existing different delegated profile.");
                var child = findProfile(profiles, target);
                require(managed || businessChat(behavior) || rootReads.containsAll(strings(child.path("readActions"))) && rootWrites.containsAll(strings(child.path("writeActions"))),
                    "A delegated profile cannot widen its goal owner's action authority.");
            }
        }
        require(ids.contains(text(config, "defaultProfileId", 48)), "Choose a configured default profile.");
        var bindings = config.path("taskBindings");
        require(bindings.isArray() && bindings.size() <= 32, "Configure at most 32 task bindings.");
        var tasks = new LinkedHashSet<String>();
        for (var binding : bindings) {
            only(binding, "task", "profileId");
            String task = text(binding, "task", 64);
            require(task.matches("[A-Z][A-Z0-9_]{1,63}") && tasks.add(task), "Task identifiers must be unique registered identifiers.");
            require(ids.contains(text(binding, "profileId", 48)), "Task bindings must select a configured profile.");
        }
    }

    public ObjectNode compileBehavior(JsonNode behavior, SpecialistAssistanceCompiler.Authority authority) {
        return compileBehavior(behavior, authority, null);
    }

    public ObjectNode compileBehavior(JsonNode behavior, SpecialistAssistanceCompiler.Authority authority, JsonNode provider) {
        return compileBehavior(behavior, authority, provider, null);
    }

    public ObjectNode compileBehavior(JsonNode behavior, SpecialistAssistanceCompiler.Authority authority,
                                      JsonNode provider, JsonNode actionsConfig) {
        return compileBehavior(behavior, authority, provider, actionsConfig, null);
    }

    public ObjectNode compileBehavior(JsonNode behavior, SpecialistAssistanceCompiler.Authority authority,
                                      JsonNode provider, JsonNode actionsConfig, JsonNode routing) {
        validateConfiguration(behavior);
        ObjectNode result = behavior.deepCopy();
        if (result.path(FIELD).isObject()) ((ObjectNode) result.path(FIELD)).remove(List.of("compiled", "contentHash"));
        if (!enabled(behavior)) return result;
        require(authority != null, "Workflow capabilities require installed action authority.");
        var config = result.path(FIELD);
        var bundle = mapper.createObjectNode().put("contractVersion", CONTRACT);
        boolean external = ExternalWorkerBinding.enabled(behavior);
        if (config.has("managedTeam")) {
            bundle.put("managerMode", "DELEGATE_ONLY");
            bundle.set("managedTeam", config.path("managedTeam").deepCopy());
        }
        if (applicationTask(behavior)) bundle.put("entryPoint", APPLICATION_TASK);
        if (backgroundWrites(behavior)) bundle.set("writeReceivers", writeReceivers(config, actionsConfig, routing));
        if (external) bundle.set(ExternalWorkerBinding.PINS, ExternalWorkerBinding.allPins(behavior, actionsConfig));
        if (businessChat(behavior)) {
            require(provider != null && provider.path("conversationalAutonomy").path("enabled").asBoolean(false),
                "Enable autonomous conversations before publishing a conversation team.");
            var limits = provider.path("conversationalAutonomy");
            require(limits.path("defaultEnabled").asBoolean(true),
                "Enable autonomous conversations by default before publishing a conversation team.");
            // Provider limits govern execution, not the authored specialist draft.
            // Keep the reviewed inputs intact for release comparison and re-publication.
            var effective = external ? result.deepCopy() : result;
            var team = (ObjectNode) effective.path(FIELD);
            config = team;
            team.putObject("policy").put("maxActionSteps", limits.path("maxActionsPerSegment").asInt(8))
                .put("maxWriteSteps", limits.path("maxWritesPerSegment").asInt(3))
                .put("maxModelCalls", limits.path("maxModelCallsPerSegment").asInt(12))
                .put("maxCorrections", limits.path("maxCorrectionsPerSegment").asInt(3))
                .put("deadlineSeconds", limits.path("segmentSeconds").asInt(30));
            team.putObject("goal").put("enabled", true).put("continuationDelaySeconds", 0)
                .put("maxElapsedSeconds", limits.path("maxElapsedSeconds").asInt(120))
                .put("maxConsecutiveNoProgress", limits.path("maxConsecutiveNoProgress").asInt(8))
                .put("maxConsecutivePlannerFailures", limits.path("maxConsecutivePlannerFailures").asInt(4));
            bundle.put("entryPoint", "BUSINESS_CHAT").put("managerMode", "DELEGATE_ONLY");
            validateConfiguration(effective);
        }
        var policy = compiledPolicy(config);
        bundle.set("policy", policy); bundle.set("taskBindings", config.path("taskBindings").deepCopy());
        if (config.has("goal")) bundle.set("goal", config.path("goal").deepCopy());
        bundle.put("defaultProfileId", config.path("defaultProfileId").asText());
        var resources = bundle.putArray("resources"); var catalogue = bundle.putArray("profiles");
        var inputSchema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        inputSchema.putArray("required").add("query");
        inputSchema.putObject("properties").putObject("query").put("type", "string").put("minLength", 1).put("maxLength", 8000);
        resources.add(schema("workflow-query", "INPUT", inputSchema));
        var outputSchema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        outputSchema.putArray("required").add("answer").add("work");
        outputSchema.putObject("properties").putObject("answer").put("type", "string").put("maxLength", 8000);
        outputSchema.withObject("/properties").putObject("work").put("type", "object").put("additionalProperties", true);
        resources.add(schema("workflow-result", "OUTPUT", outputSchema));
        for (var profile : config.path("profiles")) {
            String id = profile.path("id").asText(); String name = "workflow-" + id;
            var reads = strings(profile.path("readActions")); var writes = strings(profile.path("writeActions"));
            boolean manager = (businessChat(behavior) || config.has("managedTeam")) && id.equals(config.path("defaultProfileId").asText());
            if (manager) {
                var readCeiling = new LinkedHashSet<String>(); var writeCeiling = new LinkedHashSet<String>();
                for (var child : config.path("profiles")) {
                    readCeiling.addAll(strings(child.path("readActions")));
                    writeCeiling.addAll(strings(child.path("writeActions")));
                }
                reads = List.copyOf(readCeiling); writes = List.copyOf(writeCeiling);
            }
            boolean remote = ExternalWorkerBinding.external(profile);
            if (remote) {
                var connection = profile.path("external");
                reads = List.of(connection.path("statusAction").textValue());
                writes = List.of(connection.path("startAction").textValue(), connection.path("steerAction").textValue(),
                    connection.path("cancelAction").textValue());
            }
            require(authority.readActionScopes().keySet().containsAll(reads), "A workflow profile references an unconfigured READ action.");
            require(authority.writeActionScopes().keySet().containsAll(writes), "A workflow profile references an unconfigured WRITE action.");
            if (remote) {
                writes = new ArrayList<>(writes);
                writes.add(ExternalWorkerBinding.PROPOSAL);
            }
            var prompt = resource("SpecialistPromptProfile", name);
            prompt.putObject("spec").put("constraints", profile.path("instructions").asText())
                .put("outputContract", "The workflow's final message is projected with actual work receipts. Never manufacture a saved or executed effect.");
            resources.add(prompt);
            var specialist = resource("Specialist", name);
            specialist.withObject("/metadata").put("displayName", profile.path("name").asText()).put("description", profile.path("purpose").asText());
            var spec = specialist.putObject("spec").put("mode", "executor");
            spec.putObject("instructions").put("objective", profile.path("purpose").asText()).put("promptProfileRef", name + "@1");
            var execution = spec.putObject("execution").put("strategy", "BOUNDED_ITERATIVE").put("writePolicy", writes.isEmpty() ? "DISABLED" : "ACTION_POLICY");
            // Dispatch and steering count against the team write limit. This is accounting,
            // not permission to propose a write or call a worker's MCP actions locally.
            boolean chargesWrites = !writes.isEmpty() || (manager && external);
            execution.putObject("workflow").put("enabled", true).put("maxActions", policy.path("maxActionSteps").asInt())
                .put("maxWrites", chargesWrites ? policy.path("maxWriteSteps").asInt() : 0)
                .put("maxModelCalls", policy.path("maxModelCalls").asInt()).put("maxCorrections", policy.path("maxCorrections").asInt())
                .put("timeout", "PT" + policy.path("deadlineSeconds").asInt() + "S");
            var delegates = goalEnabled(behavior) && profile.has("delegatedProfiles") ? strings(profile.path("delegatedProfiles")) : List.<String>of();
            if (goalEnabled(behavior)) {
                var goal = config.path("goal");
                var compiledGoal = execution.withObject("/workflow").putObject("goal").put("enabled", true)
                    .put("maxElapsed", "PT" + goal.path("maxElapsedSeconds").asInt() + "S")
                    .put("continuationDelay", "PT" + goal.path("continuationDelaySeconds").asInt() + "S")
                    .put("maxConsecutiveNoProgress", goal.path("maxConsecutiveNoProgress").asInt())
                    .put("maxConsecutivePlannerFailures", goal.path("maxConsecutivePlannerFailures").asInt());
                compiledGoal.set("delegatedProfiles", mapper.valueToTree(delegates));
            }
            var capabilities = spec.putObject("capabilities");
            capabilities.putObject("retrieval").put("enabled", false).putArray("vectorSpaces");
            var actions = capabilities.putObject("actions");
            var visible = new LinkedHashSet<>(reads); visible.addAll(writes);
            actions.set("visible", mapper.valueToTree(visible)); actions.set("requestableReads", mapper.valueToTree(reads));
            actions.set("proposableWrites", mapper.valueToTree(writes));
            var input = spec.putObject("input").put("schemaRef", "workflow-query@1").put("rendering", "PRIMARY_TEXT_WITH_JSON_CONTEXT")
                .put("primaryTextPointer", "/query").put("conversationTextPointer", "/query");
            input.putArray("contextPointers"); input.putObject("context").put("position", "resolver");
            var grounding = spec.putObject("grounding").put("requirement", reads.isEmpty() ? "NONE" : "WHEN_CAPABILITY_USED")
                .put("requireEvidenceCitations", false);
            grounding.putArray("sources"); grounding.putArray("validatorRefs");
            var output = spec.putObject("output").put("mode", "DIRECT_PROJECTION").put("schemaRef", "workflow-result@1")
                .put("directProjectorRef", PROJECTOR).put("conversationTextPointer", "/answer");
            output.putArray("finalValidatorRefs");
            spec.putObject("conversation").put("binding", remote ? "DISABLED" : "REQUIRED")
                .put("recordValidatedTurns", false).put("interactionCapability", remote ? "NON_INTERACTIVE" : "DIALOGUE_CAPABLE");
            spec.putObject("limits").put("maxDuration", "PT" + policy.path("deadlineSeconds").asInt() + "S")
                .put("maxInputCharacters", 100000).put("maxGroundingCharacters", 100000).put("maxEvidenceReferences", 16)
                .put("maxOutputCharacters", 16000).put("maxOutputTokens", 4096);
            resources.add(specialist);
            var entry = catalogue.addObject().put("id", id).put("name", profile.path("name").asText())
                .put("specialistRef", name + "@1");
            if (businessChat(behavior) || config.has("managedTeam")) entry.put("purpose", profile.path("purpose").asText());
            if (external) entry.put("execution", remote ? "EXTERNAL" : "INTERNAL");
            if (remote) entry.set("external", profile.path("external").deepCopy());
            if (remote && profile.has("managerGuidance"))
                entry.put("managerGuidance", text(profile, "managerGuidance", 4000));
            entry.set("allowedActions", mapper.valueToTree(visible));
            entry.set("delegatedProfiles", mapper.valueToTree(delegates));
            var scopes = new LinkedHashSet<String>(); scopes.add("specialist:" + name + "@1");
            delegates.forEach(target -> scopes.add("specialist:workflow-" + target + "@1"));
            reads.forEach(action -> { scopes.add("action:" + action); scopes.addAll(authority.readActionScopes().get(action)); });
            writes.forEach(action -> {
                scopes.add("action:" + action);
                if (!ExternalWorkerBinding.PROPOSAL.equals(action)) scopes.addAll(authority.writeActionScopes().get(action));
            });
            if (applicationTask(behavior)) {
                require(!scopes.contains("configuration:author"), "An application cannot request authoring access.");
                scopes.add("workflow:execute");
                if (!writes.isEmpty()) scopes.add("workflow:write");
            }
            require(!external || !scopes.contains("configuration:author"), "Worker profiles cannot grant authoring access.");
            require(scopes.size() <= 64, "The selected workflow resources exceed the execution scope limit.");
            entry.set("requiredScopes", mapper.valueToTree(scopes.stream().sorted().toList()));
        }
        require(serialized(bundle).getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES, "Workflow profiles exceed the published bundle size limit.");
        ((ObjectNode) result.path(FIELD)).set("compiled", canonical(bundle)); ((ObjectNode) result.path(FIELD)).put("contentHash", hash(bundle));
        return result;
    }
    // The receiver is a release property. Template substitution or a provider redirect cannot select it.
    private ObjectNode writeReceivers(JsonNode config, JsonNode actions, JsonNode routing) {
        ObjectNode pins = mapper.createObjectNode();
        for (var profile : config.path("profiles")) for (String name : strings(profile.path("writeActions"))) {
            if (pins.has(name)) continue;
            JsonNode selected = null;
            if (actions != null) for (var candidate : actions.path("actions")) {
                if (!name.equals(candidate.path("name").textValue())) continue;
                require(selected == null, "Background writes need a unique action.");
                selected = candidate;
            }
            require(selected != null && selected.path("enabled").asBoolean(true)
                && Set.of("WRITE_ONLY","READ_WRITE").contains(selected.path("accessMode").asText())
                && !selected.path("anonymousAllowed").asBoolean(true)
                && selected.path("requiresConfirmation").isBoolean() && !selected.path("requiresConfirmation").booleanValue()
                && !selected.at("/execution/mcp").isObject() && !"mcp-tool".equals(selected.path("adapterType").asText())
                && !"mcp-tool".equals(selected.at("/execution/adapterType").asText()),
                "Background writes require a private installed REST action without interactive confirmation: " + name);
            JsonNode explicit = routing == null ? mapper.createObjectNode() : routing.path("actions").path(name);
            ObjectNode route = mapper.createObjectNode();
            if (selected.path("route").isObject()) route.setAll((ObjectNode) selected.path("route"));
            if (explicit.isObject()) route.setAll((ObjectNode) explicit);
            String url = route.path("url").asText();
            boolean fixed;
            try {
                var uri = java.net.URI.create(url);
                fixed = "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.normalize().equals(uri)
                    && uri.getRawPath().matches("/[A-Za-z0-9._~/-]+");
            } catch (IllegalArgumentException malformed) { fixed = false; }
            require(fixed && "POST".equalsIgnoreCase(route.path("method").asText())
                && !route.has("connectionProfileRef") && !route.has("connection-profile-ref")
                && !route.has("sourceProjection") && !route.has("source-projection")
                && "Idempotency-Key".equalsIgnoreCase(route.path("idempotency-header").asText(route.path("idempotencyHeader").asText())),
                "Use a fixed HTTPS POST route with Idempotency-Key and receipt lookup support: " + name);
            pins.put(name, url);
        }
        return pins;
    }

    public void verifyCompiled(JsonNode bundle, String hash) {
        require(CONTRACT.equals(bundle.path("contractVersion").asText()) && bundle.path("resources").isArray()
            && serialized(bundle).getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES && hash(bundle).equals(hash), "The published workflow bundle is invalid.");
    }
    public String serialized(JsonNode value) { return canonical(value).toString(); }
    private String hash(JsonNode value) {
        try { return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(serialized(value).getBytes(StandardCharsets.UTF_8))); }
        catch (Exception impossible) { throw new IllegalStateException(impossible); }
    }
    private JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            var result = mapper.createObjectNode(); var fields = new java.util.TreeMap<String, JsonNode>();
            value.fields().forEachRemaining(e -> fields.put(e.getKey(), e.getValue()));
            fields.forEach((key, child) -> result.set(key, canonical(child))); return result;
        }
        if (value.isArray()) { var result = mapper.createArrayNode(); value.forEach(child -> result.add(canonical(child))); return result; }
        return value;
    }
    private ObjectNode resource(String kind, String name) {
        var result = mapper.createObjectNode().put("apiVersion", "ai.fabric/v1").put("kind", kind);
        result.putObject("metadata").put("name", name).put("version", "1"); return result;
    }
    private ObjectNode schema(String name, String direction, JsonNode schema) {
        var result = resource("SpecialistSchema", name); result.putObject("spec").put("direction", direction).put("draft", "2020-12").set("schema", schema); return result;
    }
    private JsonNode findProfile(JsonNode profiles, String id) {
        for (var profile : profiles) if (id.equals(profile.path("id").asText())) return profile;
        throw new IllegalArgumentException("Validated workflow profile is unavailable");
    }
    private ObjectNode compiledPolicy(JsonNode config) {
        ObjectNode result = config.path("policy").deepCopy();
        if (!config.path("goal").path("enabled").asBoolean(false)) {
            result.put("maxActionSteps", Math.min(result.path("maxActionSteps").asInt(), 8));
            result.put("maxWriteSteps", Math.min(result.path("maxWriteSteps").asInt(), 3));
            result.put("maxModelCalls", Math.min(result.path("maxModelCalls").asInt(), 16));
            result.put("maxCorrections", Math.min(result.path("maxCorrections").asInt(), 2));
            result.put("deadlineSeconds", Math.min(result.path("deadlineSeconds").asInt(), 120));
        }
        return result;
    }
    private void number(JsonNode value, String key, int min, int max) {
        require(value.path(key).isIntegralNumber() && value.path(key).canConvertToInt()
            && value.path(key).intValue() >= min && value.path(key).intValue() <= max, key + " is outside the execution allowance.");
    }
    private String text(JsonNode node, String field, int max) {
        require(node.path(field).isTextual() && !node.path(field).asText().isBlank() && node.path(field).asText().length() <= max,
            field + " is required and must fit its field limit."); return node.path(field).asText();
    }
    private List<String> strings(JsonNode values) {
        require(values.isArray() && values.size() <= 16, "Select at most 16 action names per access mode.");
        var result = new ArrayList<String>();
        for (var value : values) {
            require(value.isTextual() && !value.asText().isBlank() && value.asText().length() <= 128 && !result.contains(value.asText()), "Action names must be unique configured identifiers.");
            result.add(value.asText());
        }
        return List.copyOf(result);
    }
    private void only(JsonNode value, String... fields) {
        require(value.isObject(), "Expected a workflow configuration object.");
        var allowed = Set.of(fields); value.fieldNames().forEachRemaining(field -> require(allowed.contains(field), "Unsupported workflow field: " + field));
    }
    private static void require(boolean allowed, String reason) { if (!allowed) throw new ResponseStatusException(BAD_REQUEST, reason); }
}
