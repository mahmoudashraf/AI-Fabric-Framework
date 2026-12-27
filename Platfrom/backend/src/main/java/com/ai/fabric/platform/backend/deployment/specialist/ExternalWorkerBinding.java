package com.ai.fabric.platform.backend.deployment.specialist;

import com.ai.fabric.platform.backend.assistant.AuthoringNativeCapabilities;
import com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationEndpointPolicy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** The worker is an execution and egress grant. Never infer an operation from a tool name or description. */
public final class ExternalWorkerBinding {
    public static final String CAPABILITY = "external-worker-runs-v1";
    public static final String CAPABILITY_GRANTS = "external-specialists-v2";
    public static final String CAPABILITY_ADAPTIVE = "external-worker-adaptive-v1";
    public static final String CAPABILITY_DISCOVERY = "external-worker-adaptive-v2";
    public static final String CAPABILITY_GUIDANCE = "external-specialist-manager-guidance-v1";
    public static final String CAPABILITY_EXECUTION = "external-specialist-shared-execution-v1";
    public static final String PROPOSAL = "worker_record_proposal";
    public static final String PINS = "workerActionPins";
    private static final List<String> COMMANDS = List.of("startAction", "steerAction", "statusAction", "cancelAction");
    private static final Set<String> HOST_FIELDS = Set.of("version", "runId", "delegationId", "commandId", "reviewGrantRef",
        "snapshotRef", "deadline", "evidenceScope", "jobId", "expectedJobRevision", "fromSequence", "lookupCommandId",
        "eventId", "eventSeq", "respondingToCommandId");
    private static final Set<String> FIELDS = Set.of("bindingId", "revision", "applicationSubject", "workerKeyId",
        "deliveryKeyId", "deliveryUrl", "startAction", "steerAction", "statusAction", "cancelAction", "maxSteers",
        "maxCalls", "maxTokens", "maxCostMicros", "maxEvents", "maxEventBytes", "gapSeconds", "retentionSeconds");

    private ExternalWorkerBinding() {}

    public static boolean external(JsonNode profile) {
        return "EXTERNAL".equals(profile.path("execution").textValue());
    }

    public static java.util.List<JsonNode> profiles(JsonNode behavior) {
        if (behavior == null) return List.of();
        var result = new java.util.ArrayList<JsonNode>();
        for (var profile : behavior.at("/workflowAssistance/profiles"))
            if (external(profile)) result.add(profile);
        return List.copyOf(result);
    }

    public static Set<String> reservedActions(JsonNode behavior) {
        var names = new java.util.HashSet<String>();
        for (var profile : profiles(behavior)) {
            names.add(PROPOSAL);
            for (String field : COMMANDS) {
                String name = profile.path("external").path(field).textValue();
                if (name != null) names.add(name);
            }
        }
        return Set.copyOf(names);
    }

    public static boolean enabled(JsonNode behavior) {
        return WorkflowAssistanceCompiler.enabled(behavior) && !profiles(behavior).isEmpty();
    }

    public static String specialistSummary(JsonNode behavior) {
        if (behavior == null) return null;
        var ids = profiles(behavior).stream().map(p -> p.path("id").asText()).sorted().toList();
        if (ids.isEmpty()) return "Not configured";
        return (enabled(behavior) ? "Enabled: " : "Disabled: ") + String.join(", ", ids);
    }

    static void validate(JsonNode config) {
        var bindings = new HashSet<String>();
        var reserved = new HashSet<String>();
        for (var profile : config.path("profiles")) {
            require(!profile.has("execution") || external(profile) || "INTERNAL".equals(profile.path("execution").textValue()),
                "Choose internal or external execution.");
            require(external(profile) == profile.has("external"), "Only external specialists require a connection.");
            if (!external(profile)) continue;
            require("BUSINESS_CHAT".equals(config.path("entryPoint").textValue())
                && !profile.path("id").equals(config.path("defaultProfileId"))
                && config.at("/goal/enabled").asBoolean(false)
                && profile.path("readActions").isEmpty() && profile.path("writeActions").isEmpty()
                && (!profile.has("delegatedProfiles") || profile.path("delegatedProfiles").isEmpty()),
                "An external specialist needs an autonomous team and cannot have direct tools or delegates.");
            var worker = profile.path("external");
            validateConnection(config, worker);
            require(bindings.add(worker.path("bindingId").asText()), "Worker callback bindings must be unique.");
            for (String field : COMMANDS) require(reserved.add(worker.path(field).asText()),
                "A mapped command can belong to only one specialist.");
        }
        for (var profile : config.path("profiles"))
            for (var key : List.of("readActions", "writeActions"))
                for (var action : profile.path(key)) require(!reserved.contains(action.asText()),
                    "Worker commands cannot be used as ordinary actions.");
    }

    private static void validateConnection(JsonNode config, JsonNode worker) {
        boolean adaptive = worker.has("decisionProfile");
        require(worker.isObject() && worker.size() == FIELDS.size() + (adaptive ? 1 : 0) && FIELDS.stream().allMatch(worker::hasNonNull),
            "External workers require exactly the published binding fields. Store credentials separately.");
        require(config.at("/policy/maxWriteSteps").asInt() > 0, "Worker commands require a positive write limit.");
        for (String field : List.of("bindingId", "workerKeyId", "deliveryKeyId")) {
            require(text(worker, field).matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"), "Invalid worker " + field + ".");
        }
        require(!worker.get("workerKeyId").equals(worker.get("deliveryKeyId")), "Use separate event and delivery key IDs.");
        require(text(worker, "applicationSubject").matches("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,199}"),
            "A worker requires an exact application subject.");
        deliveryHost(worker);
        positive(worker, "revision", Integer.MAX_VALUE);
        positive(worker, "maxSteers", adaptive ? 6 : 1_000);
        if (adaptive) {
            var profile = worker.path("decisionProfile");
            boolean discovery = "adaptive.v2".equals(profile.path("id").textValue());
            String decision = discovery ? "sha256:0d8a5afa25abdf04806bcab06e6843e1aa35ea7dbc78fbf278380452a5e576c9"
                : "sha256:2b16dbcd8d51fef21b2b7eaeb84a9bd4489dde819bc42da7a0d8d10edb9ff1f5";
            require(profile.isObject() && profile.size() == 3 && (discovery || "adaptive.v1".equals(profile.path("id").textValue()))
                && decision.equals(profile.path("decisionDigest").textValue())
                && "sha256:92627cf45f2b1de6169c65ffec5712cc08572ba44f1b90b126b6cd2237517198".equals(profile.path("outcomeDigest").textValue()),
                "Review the decision and outcome schemas for this external worker.");
            if (discovery) require(worker.path("maxEventBytes").asInt() >= 8192 && worker.path("maxEventBytes").asInt() <= 32768,
                "Discovery requires a signed event size between 8192 and 32768 bytes.");
            require(worker.path("maxEvents").asInt() >= worker.path("maxSteers").asInt() + 1,
                "Reserve room for the initial observation and all replies, including the terminal event.");
        }
        positive(worker, "maxCalls", 10_000);
        positive(worker, "maxTokens", 100_000_000);
        positive(worker, "maxCostMicros", 1_000_000_000);
        positive(worker, "maxEvents", 100_000);
        positive(worker, "maxEventBytes", 262_144);
        positive(worker, "gapSeconds", 86_400);
        positive(worker, "retentionSeconds", 31_536_000);
        require(worker.path("retentionSeconds").intValue() >= worker.path("gapSeconds").intValue(),
            "Worker event retention cannot be shorter than the replay gap timeout.");

        var names = new HashSet<String>();
        for (String command : COMMANDS) {
            String name = text(worker, command);
            require(name.matches("[A-Za-z][A-Za-z0-9_.-]{0,127}") && names.add(name)
                && !PROPOSAL.equals(name) && !AuthoringNativeCapabilities.READS.contains(name)
                && !AuthoringNativeCapabilities.WRITES.contains(name), "Map four distinct business MCP actions.");
        }
    }

    public static String deliveryHost(JsonNode worker) {
        String url = text(worker, "deliveryUrl");
        try {
            URI uri = URI.create(url);
            // URI.normalize() preserves attempts to walk above the root, including /../events.
            if (url.length() <= 2048 && uri.getHost() != null && uri.getRawPath().endsWith("/events")
                && !uri.getRawPath().contains("/../") && !uri.getRawPath().contains("/./")
                && (uri.getRawAuthority().equals(uri.getHost()) || uri.getRawAuthority().equals(uri.getHost() + ":443"))) {
                return new ExternalIntegrationEndpointPolicy().requireUrl(url, Set.of(uri.getHost())).getHost();
            }
        } catch (IllegalArgumentException | ResponseStatusException invalid) {
            // Never echo submitted URLs, which may contain rejected credentials.
        }
        throw new ResponseStatusException(BAD_REQUEST, "Worker delivery requires a public HTTPS /events URL without credentials, query or fragment.");
    }

    /** Bind exact reviewed action metadata into the canonical workflow hash as well as the actions artifact. */
    public static ObjectNode pins(JsonNode worker, JsonNode actions) {
        require(actions != null && actions.path("actions").isArray(), "Worker actions require the deployment MCP catalogue.");
        var result = JsonNodeFactory.instance.objectNode();
        var tools = new HashSet<String>();
        JsonNode first = null;
        for (String command : COMMANDS) {
            String name = text(worker, command);
            JsonNode selected = null;
            for (var action : actions.path("actions")) {
                if (!name.equals(action.path("name").textValue())) continue;
                require(selected == null, "Worker action names must be unambiguous.");
                selected = action;
            }
            boolean read = command.equals("statusAction");
            require(selected != null && selected.path("enabled").isBoolean() && selected.path("enabled").booleanValue()
                && "mcp-tool".equals(selected.path("adapterType").textValue())
                && "mcp-tool".equals(selected.at("/execution/adapterType").textValue())
                && (read ? "READ".equals(selected.path("accessMode").textValue())
                    : Set.of("WRITE_ONLY", "READ_WRITE").contains(selected.path("accessMode").asText()))
                && selected.path("anonymousAllowed").isBoolean() && !selected.path("anonymousAllowed").booleanValue()
                && selected.path("requiresConfirmation").isBoolean() && !selected.path("requiresConfirmation").booleanValue()
                && selected.at("/execution/retry/maxAttempts").isIntegralNumber()
                && selected.at("/execution/retry/maxAttempts").canConvertToInt()
                && selected.at("/execution/retry/maxAttempts").intValue() == 1,
                "Worker actions must be enabled, non-anonymous, preauthorized MCP commands with one attempt and the mapped access mode.");
            var mcp = selected.at("/execution/mcp");
            var pin = result.putObject(name);
            for (String field : List.of("connectionId", "serverRef", "targetProfileId", "toolName", "toolSchemaHash")) {
                pin.put(field, text(mcp, field));
            }
            require(mcp.path("connectionRevision").isIntegralNumber() && mcp.path("connectionRevision").canConvertToLong()
                && mcp.path("connectionRevision").longValue() > 0 && tools.add(pin.path("toolName").textValue())
                && pin.path("toolSchemaHash").textValue().matches("sha256:[a-f0-9]{64}")
                && "BLOCK_RELEASE".equals(mcp.path("schemaDriftPolicy").textValue()),
                "Import distinct worker tools with an exact connection revision and blocking schema hash.");
            pin.set("connectionRevision", mcp.get("connectionRevision"));
            if (first == null) first = pin;
            for (String field : List.of("connectionId", "serverRef", "targetProfileId", "connectionRevision")) {
                require(first.get(field).equals(pin.get(field)), "All worker commands must use one reviewed MCP connection and revision.");
            }
        }
        for (var action : actions.path("actions")) {
            if (!action.path("enabled").asBoolean(true) || result.has(action.path("name").asText())) continue;
            var mcp = action.at("/execution/mcp");
            require(!first.get("connectionId").equals(mcp.get("connectionId")) || !tools.contains(mcp.path("toolName").asText()),
                "Worker commands cannot also be exposed through a second action.");
        }
        return result;
    }

    /** A disabled binding must not turn its previously private tools into ordinary chat tools. */
    public static void disableCommands(JsonNode behavior, JsonNode actions) {
        if (enabled(behavior)) return;
        var reserved = reservedActions(behavior);
        for (var action : actions.path("actions"))
            if (action.isObject() && reserved.contains(action.path("name").asText()))
                ((ObjectNode) action).put("enabled", false);
    }

    public static ObjectNode allPins(JsonNode behavior, JsonNode actions) {
        var result = JsonNodeFactory.instance.objectNode();
        for (var profile : profiles(behavior)) result.setAll(pins(profile.path("external"), actions));
        return result;
    }

    /** Only the Runtime planner sees this projection. The applied MCP manifest keeps its complete wire schema. */
    public static JsonNode runtimeCatalogue(JsonNode behavior, JsonNode actions) {
        if (!enabled(behavior)) return actions;
        var pins = behavior.at("/workflowAssistance/compiled").path(PINS);
        require(pins.equals(allPins(behavior, actions)), "Worker action pins changed.");
        JsonNode catalogue = actions.deepCopy();
        for (var node : catalogue.path("actions")) {
            if (!pins.has(node.path("name").asText())) continue;
            var action = (ObjectNode) node;
            action.put("groundingEligible", false).put("readActionResolutionEligible", false);
            require(action.path("params").isArray() && action.at("/inputSchema/properties").isObject(),
                "Worker tools need explicit MCP parameter definitions.");
            var params = action.withArray("params");
            for (int i = params.size() - 1; i >= 0; i--) {
                var param = params.get(i);
                require(!param.hasNonNull("resolveFrom"), "Worker command context is supplied only by the trusted host.");
                if (HOST_FIELDS.contains(param.path("name").asText())) params.remove(i);
            }
            var schema = (ObjectNode) action.get("inputSchema");
            ((ObjectNode) schema.get("properties")).remove(HOST_FIELDS);
            if (schema.has("required")) {
                require(schema.path("required").isArray(), "Worker tools need an explicit required parameter list.");
                var required = schema.withArray("required");
                for (int i = required.size() - 1; i >= 0; i--) {
                    if (HOST_FIELDS.contains(required.get(i).asText())) required.remove(i);
                }
                if (required.isEmpty()) schema.remove("required");
            }
        }
        return catalogue;
    }

    private static String text(JsonNode node, String key) {
        var value = node.path(key);
        require(value.isTextual() && !value.textValue().isBlank() && value.textValue().equals(value.textValue().strip()),
            "A worker requires an exact " + key + ".");
        return value.textValue();
    }

    private static void positive(JsonNode worker, String field, int max) {
        var value = worker.path(field);
        require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 1 && value.intValue() <= max,
            "Worker " + field + " must be an integer between 1 and " + max + ".");
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new ResponseStatusException(BAD_REQUEST, reason);
    }
}
