package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.specialist.RegisteredSpecialist;
import ai.fabric.execution.specialist.SpecialistDefinitionSource;
import ai.fabric.execution.specialist.SpecialistId;
import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.execution.specialist.SpecialistWritePolicy;
import ai.fabric.intent.orchestration.workflow.ConversationTeam;
import ai.fabric.intent.orchestration.workflow.WorkflowDelegationProfile;
import ai.fabric.intent.orchestration.workflow.WorkflowTeamPolicy;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Immutable published profiles and task bindings; never selected from arbitrary request configuration. */
@Component
public final class WorkflowAssistanceBundle {
    public static final String CONTRACT = "LOOMAI_WORKFLOW_ASSISTANCE_V1";
    public static final String APPLICATION_TASK = "APPLICATION_TASK";
    public static final String APPLICATION_SCOPE = "workflow:execute";
    static final String BUSINESS_CHAT = "BUSINESS_CHAT";
    private final Map<String, JsonNode> external = new LinkedHashMap<>();
    static final String WORKER_PROPOSAL = "worker_record_proposal";
    private static final Map<String, Integer> WORKER_LIMITS = Map.of(
        "revision", Integer.MAX_VALUE, "maxSteers", 1000, "maxCalls", 10000, "maxTokens", 100_000_000,
        "maxCostMicros", 1_000_000_000, "maxEvents", 100_000, "maxEventBytes", 262_144,
        "gapSeconds", 86_400, "retentionSeconds", 31_536_000);
    private static final List<String> WORKER_COMMANDS = List.of("startAction", "steerAction", "statusAction", "cancelAction");
    public static final int MAX_BUNDLE_BYTES = 96_000;
    public static final int MAX_BASE64_CHARACTERS = 128_000;
    private final JsonNode content;
    private final String hash;
    private final Map<String, Profile> profiles;
    private final Map<String, String> managerGuidance = new LinkedHashMap<>();
    private final Map<String, String> bindings;
    private final String defaultProfile;
    public record Profile(String id, String name, SpecialistId specialist, Set<String> requiredScopes,
                          Set<String> allowedActions, java.util.List<String> delegatedProfiles) {
        public Profile(String id, String name, SpecialistId specialist, Set<String> requiredScopes) {
            this(id, name, specialist, requiredScopes, Set.of(), java.util.List.of());
        }
    }

    public WorkflowAssistanceBundle(ObjectMapper mapper,
        @Value("${LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64:}") String encoded,
        @Value("${LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH:}") String expectedHash) {
        if (encoded == null || encoded.isBlank()) {
            if (expectedHash != null && !expectedHash.isBlank()) throw invalid();
            content = mapper.createObjectNode(); hash = null; profiles = Map.of(); bindings = Map.of(); defaultProfile = null; return;
        }
        try {
            if (encoded.length() > MAX_BASE64_CHARACTERS) throw invalid();
            byte[] bytes = Base64.getDecoder().decode(encoded);
            hash = "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (bytes.length > MAX_BUNDLE_BYTES || !hash.equals(expectedHash)) throw invalid();
            content = mapper.copy().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(bytes);
            if (!CONTRACT.equals(content.path("contractVersion").asText()) || !content.path("resources").isArray()
                || content.path("resources").isEmpty() || content.path("resources").size() > 32
                || !content.path("profiles").isArray() || content.path("profiles").isEmpty() || content.path("profiles").size() > 9
                || !content.path("taskBindings").isArray() || content.path("taskBindings").size() > 32) throw invalid();
            var parsed = new LinkedHashMap<String, Profile>();
            for (var item : content.path("profiles")) {
                String id = text(item, "id", 48); String name = text(item, "name", 120);
                if (!id.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")) throw invalid();
                boolean remote = "EXTERNAL".equals(item.path("execution").textValue());
                if (remote != item.has("external") || !remote && item.has("execution")
                    && !"INTERNAL".equals(item.path("execution").textValue())) throw invalid();
                if (remote) external.put(id, item.path("external").deepCopy());
                if (item.has("managerGuidance")) {
                    if (!remote) throw invalid();
                    managerGuidance.put(id, text(item, "managerGuidance", ConversationTeam.MAX_MANAGER_GUIDANCE));
                }
                var specialist = SpecialistId.parse(text(item, "specialistRef", 128));
                var scopes = new LinkedHashSet<String>();
                if (!item.path("requiredScopes").isArray() || item.path("requiredScopes").size() > 64) throw invalid();
                for (var scope : item.path("requiredScopes")) {
                    if (!scope.isTextual() || !scope.textValue().matches("[A-Za-z][A-Za-z0-9._@:/-]{0,199}") || !scopes.add(scope.textValue())) throw invalid();
                }
                var allowed = new LinkedHashSet<String>();
                if (item.has("allowedActions")) {
                    if (!item.path("allowedActions").isArray() || item.path("allowedActions").size() > 64) throw invalid();
                    for (var action : item.path("allowedActions")) {
                        if (!action.isTextual() || !scopes.contains("action:" + action.textValue()) || !allowed.add(action.textValue())) throw invalid();
                    }
                }
                var delegates = new java.util.ArrayList<String>();
                if (item.has("delegatedProfiles")) {
                    if (!item.path("delegatedProfiles").isArray() || item.path("delegatedProfiles").size() > 8) throw invalid();
                    for (var delegate : item.path("delegatedProfiles")) {
                        if (!delegate.isTextual() || id.equals(delegate.textValue()) || delegates.contains(delegate.textValue())) throw invalid();
                        delegates.add(delegate.textValue());
                    }
                }
                if (!scopes.contains("specialist:" + specialist) || parsed.putIfAbsent(id,
                    new Profile(id, name, specialist, Set.copyOf(scopes), Set.copyOf(allowed), java.util.List.copyOf(delegates))) != null) throw invalid();
            }
            for (var profile : parsed.values()) if (!parsed.keySet().containsAll(profile.delegatedProfiles())) throw invalid();
            profiles = Map.copyOf(parsed);
            defaultProfile = text(content, "defaultProfileId", 48);
            if (!profiles.containsKey(defaultProfile)) throw invalid();
            var routes = new LinkedHashMap<String, String>();
            for (var route : content.path("taskBindings")) {
                String task = text(route, "task", 64); String profile = text(route, "profileId", 48);
                if (!task.matches("[A-Z][A-Z0-9_]{1,63}") || !profiles.containsKey(profile) || routes.putIfAbsent(task, profile) != null) throw invalid();
            }
            bindings = Map.copyOf(routes);
            if (content.has("entryPoint") && !businessChat() && !applicationTask()) throw invalid();
            if (managed()) {
                if (!authoring() && !businessChat() || !content.at("/goal/enabled").asBoolean()
                    || content.at("/policy/maxModelCalls").asInt() < 3) throw invalid();
                managedPolicy();
            } else if (!businessChat() && content.has("managerMode")) throw invalid();
            if (content.has("worker") || externalWorker() != content.has("workerActionPins") || externalWorker() && !businessChat()) throw invalid();
            if (!authoring() && !content.at("/goal/enabled").booleanValue()) throw invalid();
            if (applicationTask()) {
                if (bindings.isEmpty() || !content.has("writeReceivers")
                    && content.at("/policy/maxWriteSteps").asInt(-1) != 0) throw invalid();
                if (content.has("writeReceivers")) {
                    var pins = content.path("writeReceivers");
                    if (!pins.isObject() || pins.isEmpty() || content.at("/policy/maxWriteSteps").asInt(-1) < 1) throw invalid();
                    pins.fields().forEachRemaining(entry -> {
                        if (!com.ai.infrastructure.connector.rest.service.WorkflowInvocationProof.fixedReceiver(entry.getValue().textValue())
                            || profiles.values().stream().noneMatch(profile -> profile.allowedActions().contains(entry.getKey())))
                            throw invalid();
                    });
                }
                for (var profile : profiles.values()) {
                    if (writesAllowed(profile) != profile.requiredScopes().contains("workflow:write")
                        || !profile.requiredScopes().contains(APPLICATION_SCOPE) || profile.requiredScopes().contains("configuration:author")
                        || profile.allowedActions().contains(WORKER_PROPOSAL)
                        || !java.util.Collections.disjoint(profile.allowedActions(), AuthoringPlatformClient.READS)
                        || !java.util.Collections.disjoint(profile.allowedActions(), AuthoringPlatformClient.WRITES)) throw invalid();
                }
            } else if (!authoring() && !bindings.isEmpty()) throw invalid();
            if (externalWorker()) {
                var distinct = new java.util.HashSet<String>();
                var commands = new java.util.HashSet<String>();
                for (var id : external.keySet()) {
                    validateWorker(id);
                    if (!distinct.add(worker(id).path("bindingId").textValue())) throw invalid();
                    for (var field : WORKER_COMMANDS)
                        if (!commands.add(external.get(id).path(field).asText())) throw invalid();
                }
                for (var p : profiles.values())
                    if (!external.containsKey(p.id()) && !java.util.Collections.disjoint(commands, p.allowedActions())) throw invalid();
            }
            if (businessChat() || managed()) validateTeam();
        } catch (Exception failure) { throw invalid(); }
    }
    public boolean enabled() { return hash != null; }
    public boolean managed() { return content.has("managedTeam"); }
    private WorkflowTeamPolicy managedPolicy() {
        if (!managed()) return assignmentChat()
            ? new WorkflowTeamPolicy(true, 0, WorkflowTeamPolicy.Discovery.AUTOMATIC, false)
            : WorkflowTeamPolicy.disabled();
        var options = content.path("managedTeam");
        if (!options.isObject() || options.size() != 4 || !options.path("version").isIntegralNumber()
            || options.path("version").asLong() != 1 || !options.path("continuityMinutes").isIntegralNumber()
            || !options.path("continuityMinutes").canConvertToInt() || !options.path("workingMemory").isBoolean()) throw invalid();
        return new WorkflowTeamPolicy(true, options.path("continuityMinutes").intValue(),
            WorkflowTeamPolicy.Discovery.valueOf(options.path("discovery").asText()), options.path("workingMemory").booleanValue());
    }

    private boolean eligible(String task, String id) {
        return "BRAIN_SETUP".equals(task)
            ? java.util.Set.of("api", "data", "responses", "models-search", "teams", "workspace", "guide").contains(id)
            : ("CONFIGURATION".equals(task) ? "guide" : bindings.get(task)).equals(id);
    }

    public ConversationTeam authoringTeam(String task, SpecialistRegistry registry) {
        if (!managed() || !authoring() || !bindings.containsKey(task) && !"CONFIGURATION".equals(task)) throw invalid();
        var all = team(registry);
        var eligible = all.members().stream().filter(m -> eligible(task, m.profile().profileId())).toList();
        return new ConversationTeam(hash, all.managerInstructions(), eligible, all.policy());
    }
    public String contentHash() { return hash; }
    public JsonNode content() { return content.deepCopy(); }
    public Map<String, Profile> profiles() { return profiles; }
    public boolean authoring() { return enabled() && !content.has("entryPoint"); }
    public boolean applicationTask() { return APPLICATION_TASK.equals(content.path("entryPoint").textValue()); }
    public boolean assignmentChat() { return businessChat() && externalWorker(); }
    public boolean backendWork() { return applicationTask() || assignmentChat(); }
    public String workScope() { return backendWork() ? APPLICATION_SCOPE : "configuration:author"; }
    public String writeReceiver(String action) { return content.path("writeReceivers").path(action).textValue(); }
    public boolean writesAllowed(Profile profile) {
        return applicationTask() && profile.allowedActions().stream().anyMatch(action -> writeReceiver(action) != null);
    }
    public boolean businessChat() { return BUSINESS_CHAT.equals(content.path("entryPoint").textValue()); }
    public boolean externalWorker() { return !external.isEmpty(); }
    public Set<String> externalIds() { return Set.copyOf(external.keySet()); }
    public String managerGuidance(String id) { return managerGuidance.get(id); }
    public JsonNode worker(String id) {
        if (id == null || !external.containsKey(id)) throw invalid();
        return external.get(id).deepCopy();
    }
    public JsonNode workerActionPins() {
        if (!externalWorker()) throw invalid();
        return content.get("workerActionPins").deepCopy();
    }

    // Each remote leaf gets only the reviewed commands; no other team member inherits them.
    private void validateWorker(String id) {
        var root = byId(id);
        var worker = external.get(id);
        var pins = content.path("workerActionPins");
        if (defaultProfile.equals(id) || !root.delegatedProfiles().isEmpty() || root.requiredScopes().contains("configuration:author")
            || !worker.isObject() || worker.size() != WORKER_LIMITS.size() + WORKER_COMMANDS.size() + 5 + (worker.has("decisionProfile") ? 1 : 0)
            || !pins.isObject() || pins.size() != WORKER_COMMANDS.size() * external.size()
            || !content.at("/policy/maxWriteSteps").isIntegralNumber() || content.at("/policy/maxWriteSteps").intValue() < 1) throw invalid();
        for (var field : List.of("bindingId", "workerKeyId", "deliveryKeyId")) {
            if (!text(worker, field, 128).matches("[A-Za-z0-9][A-Za-z0-9._-]*")) throw invalid();
        }
        if (worker.get("workerKeyId").equals(worker.get("deliveryKeyId"))
            || !text(worker, "applicationSubject", 200).matches("[A-Za-z0-9][A-Za-z0-9._:@/-]*")) throw invalid();
        var url = URI.create(text(worker, "deliveryUrl", 2048));
        var host = url.getHost();
        if (!"https".equals(url.getScheme()) || host == null || host.length() > 253
            || !host.matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)*\\.[a-z]{2,63}")
            || Set.of("localhost", "local", "internal", "lan", "home", "invalid").contains(host.substring(host.lastIndexOf('.') + 1))
            || !Set.of(host, host + ":443").contains(url.getRawAuthority()) || url.getRawQuery() != null
            || url.getRawFragment() != null || !url.normalize().equals(url)
            || !url.getRawPath().matches("[A-Za-z0-9/_~.-]*/events") || url.getRawPath().contains("//")) throw invalid();
        WORKER_LIMITS.forEach((field, max) -> {
            var n = worker.path(field);
            if (!n.isIntegralNumber() || !n.canConvertToInt() || n.intValue() < 1 || n.intValue() > max) throw invalid();
        });
        if (worker.get("retentionSeconds").intValue() < worker.get("gapSeconds").intValue()) throw invalid();
        if (worker.has("decisionProfile")) {
            var profile = worker.path("decisionProfile");
            boolean discovery = "adaptive.v2".equals(profile.path("id").textValue());
            String decision = discovery ? "sha256:0d8a5afa25abdf04806bcab06e6843e1aa35ea7dbc78fbf278380452a5e576c9"
                : "sha256:2b16dbcd8d51fef21b2b7eaeb84a9bd4489dde819bc42da7a0d8d10edb9ff1f5";
            if (!profile.isObject() || profile.size() != 3 || !discovery && !"adaptive.v1".equals(profile.path("id").textValue())
                || discovery && (worker.path("maxEventBytes").asInt() < 8192 || worker.path("maxEventBytes").asInt() > 32768)
                || !decision.equals(profile.path("decisionDigest").textValue())
                || !"sha256:92627cf45f2b1de6169c65ffec5712cc08572ba44f1b90b126b6cd2237517198".equals(profile.path("outcomeDigest").textValue())
                || worker.path("maxSteers").asInt() > 6 || worker.path("maxEvents").asInt() <= worker.path("maxSteers").asInt())
                throw invalid();
        }
        var names = new LinkedHashSet<>(Set.of(WORKER_PROPOSAL));
        var tools = new LinkedHashSet<String>();
        JsonNode first = null;
        for (var command : WORKER_COMMANDS) {
            String name = text(worker, command, 128);
            var pin = pins.path(name);
            if (!name.matches("[A-Za-z][A-Za-z0-9_.-]*") || !names.add(name)
                || AuthoringPlatformClient.READS.contains(name) || AuthoringPlatformClient.WRITES.contains(name)
                || !pin.isObject() || pin.size() != 6 || !tools.add(text(pin, "toolName", MAX_BUNDLE_BYTES))
                || !text(pin, "toolSchemaHash", 71).matches("sha256:[a-f0-9]{64}")
                || !pin.path("connectionRevision").isIntegralNumber() || !pin.path("connectionRevision").canConvertToLong()
                || pin.path("connectionRevision").longValue() < 1) throw invalid();
            if (first == null) first = pin;
            for (var field : List.of("connectionId", "serverRef", "targetProfileId")) {
                if (!text(pin, field, MAX_BUNDLE_BYTES).equals(first.path(field).textValue())) throw invalid();
            }
            if (!first.get("connectionRevision").equals(pin.get("connectionRevision"))) throw invalid();
        }
        if (!names.equals(root.allowedActions())) throw invalid();
    }

    private void validateTeam() {
        var manager = byId(defaultProfile);
        if (!"DELEGATE_ONLY".equals(content.path("managerMode").textValue()) || manager.delegatedProfiles().isEmpty()
            || manager.delegatedProfiles().size() != profiles.size() - 1) throw invalid();
        var ceiling = new LinkedHashSet<String>();
        for (var id : manager.delegatedProfiles()) {
            var child = byId(id);
            boolean conversationOnly = assignmentChat() && !external.containsKey(id)
                && child.requiredScopes().equals(Set.of("specialist:" + child.specialist()));
            if (!child.delegatedProfiles().isEmpty() || child.allowedActions().isEmpty() && !conversationOnly
                || !manager.requiredScopes().contains("specialist:" + child.specialist())
                || !external.containsKey(id) && managed() && !manager.requiredScopes().containsAll(child.requiredScopes())) throw invalid();
            if (!external.containsKey(id)) ceiling.addAll(child.allowedActions());
        }
        if (!ceiling.equals(manager.allowedActions()) || ceiling.contains(WORKER_PROPOSAL)) throw invalid();
    }

    // Never use a catalogue entry to widen or relabel the registered manifest's execution grant.
    RegisteredSpecialist registered(Profile profile, SpecialistRegistry registry) {
        var registered = registry.requireRegistered(profile.specialist());
        var definition = registered.definition();
        var execution = definition.executionProfile();
        var capabilities = execution.requestedCapabilities();
        var allowed = new LinkedHashSet<>(capabilities.requestableReadActions());
        allowed.addAll(capabilities.proposableWriteActions());
        if (registered.source() != SpecialistDefinitionSource.MANIFEST
            || !("workflow-" + profile.id() + "@1").equals(registered.id().toString())
            || !execution.workflowPolicy().goalMode() || !profile.delegatedProfiles().equals(execution.workflowPolicy().goal().delegatedProfiles())
            || !allowed.equals(profile.allowedActions()) || !allowed.equals(capabilities.visibleActions())
            || execution.writePolicy() != (execution.writeEnabled() ? SpecialistWritePolicy.ACTION_POLICY : SpecialistWritePolicy.DISABLED)
            || !instructions(profile.id()).trim().equals(definition.instructions().promptOverlay())) throw invalid();
        if (applicationTask()) {
            var pinned = profile.allowedActions().stream().filter(action -> writeReceiver(action) != null)
                .collect(java.util.stream.Collectors.toSet());
            if (execution.writeEnabled() != !pinned.isEmpty() || !pinned.equals(capabilities.proposableWriteActions())
                || execution.workflowPolicy().maxWrites() != (pinned.isEmpty() ? 0 : content.at("/policy/maxWriteSteps").asInt()))
                throw invalid();
        }
        if (external.containsKey(profile.id()) && (!capabilities.requestableReadActions().equals(Set.of(worker(profile.id()).path("statusAction").textValue()))
            || execution.workflowPolicy().maxWrites() < 1)) throw invalid();
        return registered;
    }

    public ConversationTeam team(SpecialistRegistry registry) {
        if (!businessChat() && !(managed() && authoring())) throw invalid();
        var manager = byId(defaultProfile);
        var definitions = new LinkedHashMap<String, RegisteredSpecialist>();
        for (var item : content.path("profiles")) {
            String id = item.path("id").textValue();
            var registration = registered(byId(id), registry);
            if (!text(item, "purpose", 500).trim().equals(registration.definition().instructions().objective())) throw invalid();
            definitions.put(id, registration);
        }
        var members = manager.delegatedProfiles().stream().map(id -> {
            var registration = definitions.get(id);
            var instructions = registration.definition().instructions();
            if (external.containsKey(id))
                return new ConversationTeam.Member(WorkflowDelegationProfile.external(id, hash + ":" + registration.contentHash(),
                    instructions.promptOverlay()), instructions.objective(), managerGuidance(id));
            return new ConversationTeam.Member(new WorkflowDelegationProfile(id, registration.contentHash(),
                instructions.promptOverlay(), byId(id).allowedActions().stream().sorted().toList()), instructions.objective());
        }).toList();
        return new ConversationTeam(hash, definitions.get(defaultProfile).definition().instructions().promptOverlay(), members, managedPolicy());
    }
    public Profile byId(String id) {
        Profile profile = profiles.get(id);
        if (profile == null) throw new IllegalArgumentException("WORKFLOW_PROFILE_UNAVAILABLE");
        return profile;
    }
    public java.util.List<ai.fabric.intent.orchestration.workflow.WorkflowDelegationProfile> delegationProfiles(
        String rootProfile, ai.fabric.execution.specialist.SpecialistRegistry registry) {
        var result = new java.util.ArrayList<ai.fabric.intent.orchestration.workflow.WorkflowDelegationProfile>();
        for (String id : byId(rootProfile).delegatedProfiles()) {
            var profile = byId(id);
            result.add(new ai.fabric.intent.orchestration.workflow.WorkflowDelegationProfile(id,
                registry.requireRegistered(profile.specialist()).contentHash(), instructions(id),
                profile.allowedActions().stream().sorted().toList()));
        }
        return java.util.List.copyOf(result);
    }
    private String instructions(String id) {
        String instructions = null;
        for (var resource : content.path("resources")) {
            if ("SpecialistPromptProfile".equals(resource.path("kind").asText())
                && ("workflow-" + id).equals(resource.path("metadata").path("name").asText())) {
                if (instructions != null) throw invalid();
                instructions = text(resource.path("spec"), "constraints", 32000);
            }
        }
        if (instructions == null) throw invalid();
        return instructions;
    }
    String editorProfile(String hint) {
        if (!managed() || !authoring() || hint == null || !hint.matches("(PREPARE|PAGE):[A-Z][A-Z0-9_]{1,63}")) return null;
        return bindings.get(hint.substring(hint.indexOf(':') + 1));
    }

    public Profile select(String task, String requestedProfile) {
        if (assignmentChat() && "CONVERSATION".equals(task) && (requestedProfile == null || defaultProfile.equals(requestedProfile)))
            return byId(defaultProfile);
        if ((!authoring() && !applicationTask()) || task == null || !task.matches("[A-Z][A-Z0-9_]{1,63}")
            || !bindings.containsKey(task) && (applicationTask() || !"CONFIGURATION".equals(task))) throw new IllegalArgumentException("WORKFLOW_TASK_UNAVAILABLE");
        String configured = managed() ? defaultProfile : bindings.getOrDefault(task, defaultProfile);
        if (requestedProfile != null && !requestedProfile.isBlank() && !configured.equals(requestedProfile))
            throw new IllegalArgumentException("WORKFLOW_PROFILE_NOT_ALLOWED_FOR_TASK");
        var selected = profiles.get(configured);
        if (!managed()) return selected;
        var scopes = new LinkedHashSet<String>();
        scopes.add("specialist:" + selected.specialist());
        var delegates = selected.delegatedProfiles().stream().filter(id -> eligible(task, id)).toList();
        if (delegates.isEmpty()) throw invalid();
        delegates.forEach(id -> scopes.addAll(byId(id).requiredScopes()));
        return new Profile(selected.id(), selected.name(), selected.specialist(), Set.copyOf(scopes), selected.allowedActions(), delegates);
    }
    private static String text(JsonNode node, String field, int max) {
        var value = node.path(field);
        if (!value.isTextual() || value.textValue().isBlank() || value.textValue().length() > max) throw invalid();
        return value.textValue();
    }
    private static IllegalStateException invalid() { return new IllegalStateException("Workflow assistance requires a hash-verified published bundle within 96000 bytes and 128000 Base64 characters."); }
}
