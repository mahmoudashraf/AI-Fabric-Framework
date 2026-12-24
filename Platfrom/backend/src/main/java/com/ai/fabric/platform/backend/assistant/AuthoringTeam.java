package com.ai.fabric.platform.backend.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Intersect an immutable published assignment with the live session. A page never grants access. */
final class AuthoringTeam {
    private AuthoringTeam() {}
    private static final String EXTENSIONS = "/behaviorConfig/executionExtensions";
    private static final String AUTONOMY = "/providerConfig/conversationalAutonomy";
    private static final List<String> PRESETS = List.of("tone", "answerLength", "answerBreadth", "nextSteps");
    // A permissive JSON draft can persist arbitrary keys. An unknown new field cannot
    // be presented as an executable response setting by the specialist.
    private static final Set<String> RESPONSE_FIELDS = Set.of(
        "systemPrompt", "intentExtractionPrompt", "actionSelectionPrompt", "clarificationPrompt",
        "answerGenerationPrompt", "retrievalPrompt", "assistantUiPrompt", "aiBehaviour",
        "ragSimilarityThreshold", "ragMaxDocumentsUsedForContext", "ragMaxContextChars",
        "responseGenerationMaxTokensConcise", "responseGenerationMaxTokensStandard",
        "responseGenerationMaxTokensDeep", "smartSuggestionsEnabled");
    private static final String GENERATION_SCOPE = "The overall generation output token limit belongs to models-search, "
        + "not response length, mode-specific limits or prompt instructions.";
    private static final Map<String, List<String>> AREAS = Map.of(
        "actions", List.of("/actionsConfig"), "connections", List.of("/routingConfig"),
        "knowledge", List.of("/entityConfig", "/knowledgeSourceConfig", "/marketplaceDatasetConfig"),
        "responses", List.of("/promptConfig", AUTONOMY),
        "models", List.of("/providerConfig"),
        "teams", List.of("/behaviorConfig/specialistAssistance", "/behaviorConfig/specialistBundles",
            "/behaviorConfig/triggers", EXTENSIONS),
        "support", List.of("/behaviorConfig/conversationHandover", "/behaviorConfig/humanReview", EXTENSIONS));

    static boolean eligible(String task, String profile) {
        return switch (task) {
            case "BRAIN_SETUP" -> Set.of("api", "data", "responses", "models-search", "teams", "workspace", "guide").contains(profile);
            case "ACTIONS", "CONNECTIONS" -> "api".equals(profile);
            case "BEHAVIOUR" -> "responses".equals(profile);
            case "KNOWLEDGE", "DATA_PLUGIN" -> "data".equals(profile);
            case "MODELS", "SEARCH" -> "models-search".equals(profile);
            case "SPECIALISTS" -> "teams".equals(profile);
            case "ENGAGE", "HUMAN_SUPPORT" -> "workspace".equals(profile);
            case "DOCUMENT_PREPARATION" -> "documents".equals(profile);
            case "KIT", "CONFIGURATION" -> "guide".equals(profile);
            default -> false;
        };
    }

    static void verify(AuthoringDraftOperations.Caller caller, JsonNode binding, String task, String workId) {
        var assignments = binding.path("assignments");
        if (assignments.isEmpty()) {
            if (caller.profile() != null) throw denied();
            return;
        }
        // Only the authenticated host may reconcile or check coverage without an assignment.
        if (caller.profile() == null && "authoring_get_work_status".equals(caller.action())) return;
        if (caller.profile() == null || !eligible(task, caller.profile())
            || !assignments.path(caller.profile()).isArray()
            || "guide".equals(caller.profile()) && !AuthoringNativeCapabilities.READS.contains(caller.action())
            || step(workId, caller.assignment()) >= step(workId, caller.operation())) throw denied();
        for (var action : assignments.path(caller.profile())) if (action.asText().equals(caller.action())) return;
        throw denied();
    }

    private static long step(String workId, String id) {
        String prefix = workId + ":step:";
        if (workId == null || id == null || !id.startsWith(prefix) || !id.substring(prefix.length()).matches("[1-9][0-9]{0,9}")) throw denied();
        return Long.parseLong(id.substring(prefix.length()));
    }

    private static List<String> areas(String profile) {
        return switch (profile) {
            case "api" -> List.of("actions", "connections");
            case "responses" -> List.of("responses");
            case "models-search" -> List.of("models");
            case "data" -> List.of("knowledge");
            case "teams" -> List.of("teams");
            case "workspace" -> List.of("support");
            case "guide" -> List.of();
            default -> throw denied();
        };
    }

    static List<String> paths(String profile, String kind, List<String> granted) {
        if (profile == null) return granted;
        if ("guide".equals(profile)) return List.of();
        if (!"DEPLOYMENT_DRAFT".equals(kind)) return granted;
        var allowed = areas(profile).stream().flatMap(area -> AREAS.get(area).stream()).toList();
        return allowed.stream().filter(path -> granted.stream().anyMatch(parent ->
            path.equals(parent) || path.startsWith(parent + "/"))).toList();
    }

    // Check the effective merged values, not just the JSON pointers supplied by the planner.
    static void verifyChanges(String profile, JsonNode before, JsonNode after) {
        verifyChanges(profile, before, after, false);
    }

    static void verifyChanges(String profile, JsonNode before, JsonNode after, boolean restoringReceipt) {
        if (profile == null) return;
        if ("guide".equals(profile) || "models-search".equals(profile) && !before.at(AUTONOMY).equals(after.at(AUTONOMY))) throw denied();
        if (!restoringReceipt && "responses".equals(profile)) {
            var prompts = before.path("promptConfig");
            for (var entry : after.path("promptConfig").properties()) {
                if (!RESPONSE_FIELDS.contains(entry.getKey()) && !prompts.has(entry.getKey()))
                    throw new AuthoringContractException("RESPONSE_FIELD_UNSUPPORTED",
                        "This is not a supported response field. Read the full response contract or return HAND_BACK "
                        + "for work outside this assignment. " + GENERATION_SCOPE);
            }
        }
        if (!before.at(EXTENSIONS).equals(after.at(EXTENSIONS))) {
            Set<String> editable = switch (profile) {
                case "teams" -> Set.of("SPECIALIST_ASSISTANCE");
                case "workspace" -> Set.of("HUMAN_REVIEW", "CONVERSATION_HANDOVER");
                default -> throw denied();
            };
            if (!unrelated(before.at(EXTENSIONS), editable).equals(unrelated(after.at(EXTENSIONS), editable))) throw denied();
        }
    }
    private static List<JsonNode> unrelated(JsonNode extensions, Set<String> editable) {
        if (!extensions.isMissingNode() && !extensions.isArray()) throw denied();
        var retained = new ArrayList<JsonNode>();
        for (var extension : extensions) if (!editable.contains(extension.asText())) retained.add(extension);
        return retained;
    }

    private static String assignmentScope(String profile) {
        return switch (profile) {
            case "api" -> "API definitions and connections only. No response tone, length, breadth or next-step settings verified here.";
            case "responses" -> "Response style, instructions and conversational autonomy only. " + GENERATION_SCOPE;
            case "models-search" -> "Model providers, generation output token limits, search and reranking only. Not specialist teams, plans or manager instructions.";
            case "teams" -> "Specialist and manager settings only.";
            case "data" -> "Knowledge and data-source settings only.";
            case "workspace" -> "Workspace and human support settings only.";
            case "documents" -> "Document preparation only.";
            default -> "This assignment only.";
        };
    }

    static void context(ObjectMapper mapper, String profile, String kind, String task,
                        AuthoringDraftOperations.ContextRead request, ObjectNode result, List<String> granted) {
        boolean filtered = request != null && request.areas() != null;
        boolean full = request != null && "FULL".equals(request.detail());
        if (request != null && request.detail() != null && !full && !"SUMMARY".equals(request.detail())) throw invalid();
        if (profile == null && !filtered) return;
        if (profile == null || !"DEPLOYMENT_DRAFT".equals(kind)) {
            if (filtered) throw invalid();
            return;
        }
        var eligible = areas(profile).stream().filter(area -> AREAS.get(area).stream().anyMatch(granted::contains)).toList();
        var selected = filtered ? request.areas() : eligible;
        if (filtered && (selected.isEmpty() || selected.size() > eligible.size() || !eligible.containsAll(selected)
            || selected.stream().distinct().count() != selected.size())) throw invalid();
        if (request != null && (request.actionNames() != null && !request.actionNames().isEmpty() && !selected.contains("actions")
            || request.routeNames() != null && !request.routeNames().isEmpty() && !selected.contains("connections"))) throw invalid();
        var paths = selected.stream().flatMap(area -> AREAS.get(area).stream()).filter(granted::contains).toList();
        var raw = result.path("configuration");
        var view = result.putObject("configuration");
        for (String path : paths) {
            JsonNode value = raw.at(path);
            if (value.isMissingNode()) continue;
            int split = path.lastIndexOf('/');
            ObjectNode object = split == 0 ? view : view.withObject(path.substring(0, split));
            object.set(path.substring(split + 1), value.deepCopy());
        }
        if ("models-search".equals(profile) && view.path("providerConfig") instanceof ObjectNode provider)
            provider.remove("conversationalAutonomy");
        var old = result.path("contracts");
        var contracts = result.putObject("contracts");
        String focusedTask = switch (profile) {
            case "api" -> "ACTIONS";
            case "data" -> "KNOWLEDGE";
            case "teams" -> "SPECIALISTS";
            case "workspace" -> "HUMAN_SUPPORT";
            case "models-search" -> "SEARCH";
            case "responses" -> "BEHAVIOUR";
            default -> "KIT";
        };
        AuthoringResourceContracts.populate(mapper, contracts, focusedTask);
        contracts.set("allowedPaths", mapper.valueToTree(paths));
        contracts.set("changeContract", old.path("changeContract"));
        if (contracts.path("collectionShapes") instanceof ObjectNode shapes)
            shapes.remove(shapes.properties().stream().map(Map.Entry::getKey).filter(key ->
                paths.stream().noneMatch(path -> key.startsWith(path + "/") || "action.params".equals(key) && "/actionsConfig".equals(path))).toList());
        for (String field : switch (profile) {
            case "api" -> List.of("actionContract", "secretReferences");
            case "responses" -> List.of("aiBehaviourProfiles", "aiBehaviourConfigurationExample", "behaviorContract");
            case "teams" -> List.of("managerInstructionTargets", "authorizedSpecialistCapabilities", "specialistContract");
            case "models-search" -> List.of("llmProviders", "embeddingProviders", "searchSettings", "secretReferences");
            case "workspace" -> List.of("humanSupportContract");
            case "data" -> List.of("secretReferences");
            default -> List.<String>of();
        }) if (old.has(field)) contracts.set(field, old.get(field));
        if ("api".equals(profile) && !full && !"SELECTED_DEFINITIONS".equals(result.path("configurationSelection").asText())) {
            for (var action : view.at("/actionsConfig/actions")) if (action instanceof ObjectNode item)
                item.retain("name", "displayName", "description", "category", "accessMode", "requiresConfirmation", "anonymousAllowed", "operationId");
            if (view.at("/routingConfig/actions") instanceof ObjectNode routes)
                routes.forEach(route -> {
                    if (route instanceof ObjectNode item) item.retain("method", "path", "operationId", "type");
                });
            result.put("configurationSelection", "SUMMARIES_ONLY");
            contracts.put("definitionRead", "Read actionNames and/or routeNames before editing an existing definition. Use detail FULL for complete area settings. Never replace a list from summaries.");
        }
        if (selected.contains("responses") && paths.contains("/promptConfig") && !full) {
            var behavior = view.at("/promptConfig/aiBehaviour");
            var prompts = view.putObject("promptConfig");
            if (behavior.isObject()) prompts.set("aiBehaviour", presetIds(behavior, mapper));
            prompts.put("hasPromptDetails", raw.path("promptConfig").size() > (behavior.isObject() ? 1 : 0));
            contracts.remove("aiBehaviourConfigurationExample");
            for (var group : contracts.at("/aiBehaviourProfiles/groups"))
                for (var option : group.path("options")) if (option instanceof ObjectNode item) item.retain("id", "label", "description");
            contracts.put("behaviorContract", "For preset selections SET /promptConfig/aiBehaviour/{group}/presetId to the exact option id. "
                + "Console supplies canonical instructions. Only send changed IDs requested this turn. Values to preserve are the "
                + "currentState here, never values from previous requests. Omit unchanged groups. For a simple save use "
                + "authoring_update_draft directly (validation included), with parameters.changes and top-level returnAfterSuccess:true. "
                + "Use authoring_check_candidate for preview. For custom instructions or other prompt details "
                + "read authoring_get_context with detail FULL first; only a summary is visible here.");
        }
        result.remove(List.of("binding", "goal", "selectedSourcePreviews", "currentValidation"));
        if (result.path("selectedSourceCount").asInt() > 0)
            result.put("sourceDetail", "Read selected documentation only if needed for this assignment. "
                + "If only metadata was returned, call authoring_read_selected_sources with sourceId and contentOffset:0 "
                + "for the text. Do not repeat identical reads. For work outside your area HAND_BACK to the manager.");
        if (!"api".equals(profile)) result.remove(List.of("sourceCoverage", "lastCandidateCoverage", "preparationScope"));
        result.set("areas", mapper.valueToTree(selected));
        result.put("configurationScope", "Only requested permitted settings are shown. Unshown values are unknown, not missing.");
        if ("BRAIN_SETUP".equals(task) && !"guide".equals(profile)) {
            result.put("assignmentScope", assignmentScope(profile)
                + " If the current request belongs elsewhere, return {\"type\":\"HAND_BACK\"} to the manager now. "
                + "Do not ask the user for an internal field or try to edit another specialist's settings. "
                + "For a mixed request handle only your part; the manager can assign the rest.");
        }
        var evidence = outcome(mapper, profile, "OBSERVED", view, null);
        if ("responses".equals(profile) && paths.contains("/promptConfig")) {
            if (full) contracts.set("supportedPromptFields", mapper.valueToTree(new TreeSet<>(RESPONSE_FIELDS)));
            evidence.put("modelBoundary", GENERATION_SCOPE + " Return HAND_BACK for that work.");
        }
        if ("models-search".equals(profile) && paths.contains("/providerConfig")) {
            String key = generationLimitField(view.path("providerConfig"));
            evidence.put("searchEdit", "Evidence items for AI is /providerConfig/knowledgeRetrieval/maxResults. "
                + "Candidate allowances are separate. Set only requested changes. Return after saving; "
                + "if the current settings already match, report them without writing again.");
            evidence.put("generationLimit", "For the overall generation output token limit SET /providerConfig/"
                + key + " to the requested positive integer. Omit all settings to preserve. "
                + "For a requested save use authoring_update_draft directly with returnAfterSuccess:true.");
        }
        // The next source read can displace the detailed contract. Retain only shape and scope, not definitions.
        if ("api".equals(profile)) {
            evidence.set("areas", mapper.valueToTree(selected));
            evidence.put("contextRead", "Use authoring_get_context with {} for assigned areas. Omit areas by default. "
                + "Use actionNames or routeNames for exact definitions, detail FULL for settings.");
            if ("SELECTED_DEFINITIONS".equals(result.path("configurationSelection").asText()) && request != null) {
                // Exact lookup only. A label is not a key; never broaden the selection silently.
                var names = new HashSet<String>();
                for (var item : view.at("/actionsConfig/actions")) names.add(item.path("name").textValue());
                var routes = view.at("/routingConfig/actions");
                boolean missing = request.actionNames() != null && !names.containsAll(request.actionNames())
                    || request.routeNames() != null && request.routeNames().stream().anyMatch(name -> !routes.has(name));
                if (missing) {
                    evidence.put("lookup", "NO_EXACT_MATCH");
                    evidence.put("nextRead", "At least one requested internal name did not match. "
                        + "Call authoring_get_context with parameters:{} next, without areas, actionNames or routeNames. "
                        + "Match the user's description to the returned summaries, then read by exact name. "
                        + "Do not ask for internal names, assume no actions exist or create a duplicate.");
                } else {
                    evidence.put("lookup", "MATCHED");
                }
            } else if (paths.contains("/actionsConfig") && paths.contains("/routingConfig")) {
                evidence.put("newHttpOperation", "For a new HTTP operation save BOTH changes together in parameters.changes. "
                    + "UPSERT /actionsConfig/actions with key equal to value.name; value includes name, displayName, description, "
                    + "category, accessMode (READ|READ_WRITE|WRITE_ONLY), anonymousAllowed, requiresConfirmation, params array. "
                    + "SET /routingConfig/actions/{escapedActionName} to the matching route with method and exactly one target. "
                    + "For a fixed endpoint with no path parameters and no configured upstream use url (absolute documented server + path); "
                    + "path requires connector.upstream.base-url. Access and consent fields belong on the action, not route. "
                    + "Never infer permission, invent credentials or overwrite an existing action using summaries. "
                    + "For a requested save use authoring_update_draft (includes validation), returnAfterSuccess:true. "
                    + "Check only for previews or validation; a check never saves.");
            }
            if (view.at("/actionsConfig/actions").isArray() && !view.at("/actionsConfig/actions").isEmpty()
                && !"NO_EXACT_MATCH".equals(evidence.path("lookup").asText())) {
                evidence.put("labelEdit", "For a rename first read the exact actionNames if viewing summaries. "
                    + "Keep the internal name and route. Never use the name as an array index. "
                    + "Use this one change in parameters.changes, substituting the same name twice:");
                evidence.set("labelChange", contracts.path("actionFieldChangeExample"));
            }
        }
        result.set("outcomeView", evidence);
    }

    private static ObjectNode presetIds(JsonNode behavior, ObjectMapper mapper) {
        var ids = mapper.createObjectNode();
        for (String name : PRESETS) if (behavior.at("/" + name + "/presetId").isTextual())
            ids.putObject(name).put("presetId", behavior.at("/" + name + "/presetId").textValue())
                .put("custom", "custom".equals(behavior.at("/" + name + "/presetId").textValue()));
        return ids;
    }

    // A previous assistant answer is not the draft: manual edits may have replaced it.
    // Keep the current user text next to the live selection, never a previous turn or a partial directive.
    static void responseRequest(ObjectNode result, JsonNode turn, boolean revised) {
        var evidence = result.path("outcomeView");
        if (!"responses".equals(evidence.path("profile").textValue()) || !evidence.hasNonNull("currentState")) return;
        var request = turn.path("hint").asText("");
        if (request.isBlank()) request = turn.path("query").asText("");
        if (!revised && !request.isBlank() && request.length() <= 1200) result.put("currentUserRequest", request);
        result.put("editRule", "Start from this live currentState. Earlier answers may describe reverted edits. "
            + "Send only the difference explicitly requested now, including any revisions. "
            + "To preserve a setting omit it from changes; NEVER set it to a historical selection.");
    }

    static void responseTransitions(ObjectNode evidence, JsonNode before, JsonNode saved) {
        if (!"responses".equals(evidence.path("profile").textValue()) || !evidence.has("currentState")) return;
        var changed = evidence.putObject("changedPresets");
        var retained = evidence.putObject("preservedPresets");
        var original = before.path("promptConfig").deepCopy();
        var persisted = saved.path("promptConfig").deepCopy();
        for (String group : PRESETS) {
            var from = original.path("aiBehaviour").path(group);
            var to = persisted.path("aiBehaviour").path(group);
            if (!from.equals(to)) {
                changed.putObject(group).put("from", from.path("presetId").textValue())
                    .put("to", to.path("presetId").textValue());
            } else if (to.path("presetId").isTextual()) {
                retained.put(group, to.path("presetId").textValue());
            }
        }
        if (original.path("aiBehaviour") instanceof ObjectNode groups) groups.remove(PRESETS);
        if (persisted.path("aiBehaviour") instanceof ObjectNode groups) groups.remove(PRESETS);
        evidence.put("otherPromptsUnchanged", original.equals(persisted));
    }

    // A retry with the same operation ID is handled by the receipt lookup first.
    // A new step cannot claim a second effect for an already satisfied mutation.
    static void checkRepeatedSave(String profile, JsonNode receipts, String parameterHash,
                                  JsonNode current, JsonNode candidate) {
        if (profile == null || !current.equals(candidate)) return;
        for (var item : receipts) {
            if (profile.equals(item.path("profile").textValue())
                && "EXECUTED".equals(item.path("status").textValue())
                && "authoring_update_draft".equals(item.path("action").textValue())
                && parameterHash.equals(item.path("parameterFingerprint").textValue()))
                throw new AuthoringContractException("DRAFT_ALREADY_SAVED",
                    "These changes were already saved in this request and still match. No new write was made. "
                    + "Return to the manager with the existing receipt. Do not repeat the save.");
        }
    }

    private static void searchEvidence(ObjectNode result, JsonNode provider) {
        var search = provider.path("knowledgeRetrieval");
        if (!search.isObject()) return;
        var state = result.putObject("savedSearchSettings");
        for (String name : List.of("maxResults", "maxCandidates", "vectorCandidates", "lexicalCandidates",
            "maxContextCharacters", "rankConstant"))
            if (search.path(name).isIntegralNumber()) state.set(name, search.path(name));
        if (search.path("enabled").isBoolean()) state.set("enabled", search.path("enabled"));
        if (Set.of("DENSE", "HYBRID", "KEYWORD").contains(search.path("mode").asText("")))
            state.set("mode", search.path("mode"));
        if (search.at("/reranking/enabled").isBoolean()) state.set("rerankingEnabled", search.at("/reranking/enabled"));
        if (state.isEmpty()) result.remove("savedSearchSettings");
        else result.put("searchCoverage", "Verified settings after save: maxResults is Evidence items for AI, "
            + "not the candidate limits. Do not reassign or repeat saved settings.");
    }

    private static String generationLimitField(JsonNode provider) {
        return provider.has("generationMaxTokens") || !provider.has("openaiMaxTokens")
            ? "generationMaxTokens" : "openaiMaxTokens";
    }

    static ObjectNode outcome(ObjectMapper mapper, String profile, String state, JsonNode configuration, JsonNode diff) {
        var result = mapper.createObjectNode().put("profile", profile).put("state", state);
        if ("responses".equals(profile) && !"CHECKED_NOT_SAVED".equals(state) && configuration.has("promptConfig"))
            result.set("currentState", presetIds(configuration.at("/promptConfig/aiBehaviour"), mapper));
        if (diff != null && ("SAVED_DRAFT".equals(state) || "UNDONE".equals(state))) {
            // The manager sees only the approved outcome view, not the full draft or child observations.
            result.put("receiptScope", assignmentScope(profile));
            result.put("requestCoverage", "Only the listed fields are evidenced by this effect. "
                + "Other requested areas need their own observations or receipts, even if this assignment is COMPLETE.");
            if ("models-search".equals(profile)) {
                var provider = configuration.path("providerConfig");
                var field = generationLimitField(provider);
                for (var change : diff) {
                    String path = change.path("path").asText();
                    if (("/providerConfig/" + field).equals(path) && provider.path(field).isIntegralNumber())
                        result.set("generationOutputLimit", provider.path(field));
                    if (path.equals("/providerConfig/knowledgeRetrieval") || path.startsWith("/providerConfig/knowledgeRetrieval/"))
                        searchEvidence(result, provider);
                }
            }
        }
        if (diff != null) {
            var fields = result.putArray("fields");
            for (var change : diff) if (change.path("path").isTextual() && fields.size() < 30) fields.add(change.path("path").asText());
        }
        return result;
    }

    private static AuthoringContractException invalid() {
        return new AuthoringContractException("AUTHORING_SELECTION_UNAVAILABLE", "Choose only settings available to this assignment. Retry authoring_get_context with {} "
            + "to read the assigned settings. Omit areas, names and detail; never supply the editor name. "
            + "For work outside this specialist's scope return HAND_BACK rather than requesting internal fields.");
    }
    private static ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "AUTHORING_ASSIGNMENT_DENIED");
    }
}
