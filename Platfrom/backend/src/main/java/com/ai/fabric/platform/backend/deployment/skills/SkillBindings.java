package com.ai.fabric.platform.backend.deployment.skills;

import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** Only pins are authored. Generated resources and release receipts must never become an instruction source. */
public final class SkillBindings {
    public static final String FIELD = "skillBindings";
    public static final String RELEASE = "skillRelease";
    private static final List<String> FIELDS = List.of("targetKind", "target", "name", "version", "digest");

    private SkillBindings() {}

    public record Pin(String targetKind, String target, String name, String version, String digest) {
        boolean task() { return "TASK".equals(targetKind); }

        ObjectNode json() {
            return JsonNodeFactory.instance.objectNode().put("targetKind", targetKind).put("target", target)
                .put("name", name).put("version", version).put("digest", digest);
        }
    }

    public static boolean bound(JsonNode behavior) {
        return behavior != null && behavior.has(FIELD) && !(behavior.path(FIELD).isArray() && behavior.path(FIELD).isEmpty());
    }

    public static List<Pin> pins(JsonNode behavior) {
        if (!bound(behavior)) return List.of();
        JsonNode bindings = behavior.path(FIELD);
        require(bindings.isArray() && bindings.size() <= ProdusSkillPackage.maxBindings(),
            "Choose at most one approved skill for each supported target.");
        var sorted = new TreeMap<String, Pin>();
        for (JsonNode item : bindings) {
            require(item.isObject() && item.size() == FIELDS.size() && FIELDS.stream().allMatch(key ->
                item.path(key).isTextual() && !item.path(key).asText().isBlank() && item.path(key).asText().length() <= 64),
                "Skill bindings accept only targetKind, target, name, version and digest.");
            Pin pin = new Pin(item.get("targetKind").textValue(), item.get("target").textValue(),
                item.get("name").textValue(), item.get("version").textValue(), item.get("digest").textValue());
            require((pin.task() || "WORKER_PHASE".equals(pin.targetKind())) && pin.digest().matches("[a-f0-9]{64}")
                && sorted.putIfAbsent(pin.targetKind() + ":" + pin.target(), pin) == null,
                "Skill targets must be unique and use exact approved SHA-256 pins.");
            if (pin.task()) {
                JsonNode selected = null;
                for (JsonNode task : behavior.at("/managedTasks/tasks")) {
                    if (pin.target().equals(task.path("code").textValue())) {
                        require(selected == null, "Skill target task is ambiguous.");
                        selected = task;
                    }
                }
                require(ManagedTaskCompiler.enabled(behavior) && selected != null && !selected.has("specialistRef")
                    && selected.path("instructions").isTextual() && "JSON".equals(selected.path("outputMode").textValue())
                    && selected.path("inputSchema").isObject() && selected.path("outputSchema").isObject(),
                    "A skill requires its enabled inline JSON task. Shared specialist overrides are not permitted.");
                // Scope is supplied evidence only: even a READ or retrieval grant widens this contract.
                for (String field : List.of("readActions", "writeActions", "vectorSpaces")) {
                    require(!selected.has(field) || selected.path(field).isArray() && selected.path(field).isEmpty(),
                        "The reviewed task cannot access actions or knowledge collections.");
                }
                require(ProdusSkillPackage.INPUT.equals(ProdusSkillPackage.schemaDigest(selected.get("inputSchema")))
                    && ProdusSkillPackage.schemaDigest(selected.get("outputSchema")).equals(ProdusSkillPackage.OUTPUT.get(pin.target())),
                    "The selected method requires the exact journey.v1 input and task-specific result schema.");
            } else {
                require(ExternalWorkerBinding.enabled(behavior), "A source phase skill requires an enabled external worker.");
            }
        }
        // ProdUS SOURCE grants pin one complete map. A partial map cannot be admitted by that worker.
        var phases = sorted.values().stream().filter(pin -> !pin.task()).map(Pin::target).collect(Collectors.toSet());
        require(ProdusSkillPackage.completeWorkerMap(phases),
            "Select both PERFORMANCE and RELIABILITY, all six engineering methods, all eleven improvement methods, "
                + "all 26 source methods, or no worker methods.");
        return List.copyOf(sorted.values());
    }

    public static void validateDraft(JsonNode behavior) {
        require(!behavior.has(RELEASE) && !behavior.has("skillOptions") && !behavior.has("workerMethodMapDigest"),
            "Skill approval and release metadata are server-owned.");
        if (pins(behavior).isEmpty()) return;
        for (String field : List.of("managedTasks", "workflowAssistance", "specialistAssistance")) {
            require(!behavior.path(field).has("compiled") && !behavior.path(field).has("contentHash"),
                "Save authored skill pins without generated resources.");
        }
    }

    public static JsonNode authored(JsonNode behavior) {
        if (!bound(behavior)) return behavior;
        ObjectNode result = behavior.deepCopy();
        for (String field : List.of("managedTasks", "workflowAssistance", "specialistAssistance")) {
            if (result.path(field) instanceof ObjectNode config) config.remove(List.of("compiled", "contentHash"));
        }
        result.set(FIELD, normalized(behavior));
        return result;
    }

    public static ArrayNode normalized(JsonNode behavior) {
        var result = JsonNodeFactory.instance.arrayNode();
        for (var pin : pins(behavior)) result.add(pin.json());
        return result;
    }

    public static String summary(JsonNode behavior) {
        if (behavior == null) return null;
        if (!bound(behavior)) return "No skills";
        return pins(behavior).stream().map(pin -> pin.target() + ": " + pin.name() + "@" + pin.version()
            + " (" + pin.digest().substring(0, 12) + ")").collect(Collectors.joining(", "));
    }

    static ArrayNode workerMethods(JsonNode behavior) {
        var methods = JsonNodeFactory.instance.arrayNode();
        for (Pin pin : pins(behavior)) {
            if (pin.task()) continue;
            methods.addObject().put("target", pin.target()).put("name", pin.name())
                .put("version", pin.version()).put("digest", pin.digest());
        }
        return methods;
    }

    public static String workerDigest(JsonNode behavior) {
        // Cross-product wire identity: ASCII phase order and the final LF are significant.
        String rows = pins(behavior).stream().filter(pin -> !pin.task())
            .map(pin -> String.join(":", pin.target(), pin.name(), pin.version(), pin.digest()) + "\n")
            .collect(Collectors.joining());
        return rows.isEmpty() ? "" : ProdusSkillPackage.digest("produs.skills.v1\n" + rows);
    }

    static void require(boolean valid, String reason) {
        if (!valid) throw new ResponseStatusException(BAD_REQUEST, reason);
    }
}
