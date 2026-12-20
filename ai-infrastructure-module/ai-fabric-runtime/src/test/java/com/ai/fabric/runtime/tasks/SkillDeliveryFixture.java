package com.ai.fabric.runtime.tasks;

import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.MAPPER;
import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.fixture;
import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.hash;
import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.resource;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Fixture D starts at the published bundle boundary, not at the specialist registry. */
final class SkillDeliveryFixture {
    static final String INTERPRET = "journey-interpret";
    static final String PLAN = "journey-plan";
    static final String NEXT = "journey-next";

    static final String MARKET_ID = "market-fit-assessment";
    static final String REMEDIATION_ID = "remediation-planning";
    static final String MARKET = method(INTERPRET, MARKET_ID, """
        D-MARKET-07: Count distinct paying buyers.
        Keep the original denominator and explain contrary evidence. [D-END-07]""");
    static final String REMEDIATION = method(PLAN, REMEDIATION_ID, """
        D-PLAN-19: Use only accepted findings.
        Reuse open work and include a verification step. [D-END-19]""");

    static ObjectNode publishedTasks() {
        var bundle = MAPPER.createObjectNode().put("contractVersion", ManagedTasksBundle.CONTRACT);
        addTask(bundle, INTERPRET, "Interpret the buyer experiment.", MARKET);
        addTask(bundle, PLAN, "Plan work for accepted findings.", REMEDIATION);
        addTask(bundle, NEXT, "Recommend a next step.", null);
        return bundle;
    }

    private static void addTask(ObjectNode bundle, String code, String objective, String method) {
        var compiled = fixture();
        String name = "task-" + code;
        String ref = name + "@1";
        var task = (ObjectNode) compiled.at("/tasks/0");
        task.put("code", code).put("name", code).put("description", objective).put("specialistRef", ref);
        task.putArray("requiredScopes").add("specialist:" + ref);
        bundle.withArray("tasks").add(task);

        // Reuse the compiler's read-only wrapper, schema, policy and limits for all variants.
        for (var entry : compiled.path("resources")) {
            var metadata = (ObjectNode) entry.path("metadata");
            metadata.put("name", metadata.path("name").asText().replace("task-assess-request", name));
            bundle.withArray("resources").add(entry);
        }
        var specialist = (ObjectNode) resource(compiled, "Specialist");
        specialist.withObject("/metadata").put("displayName", code).put("description", objective);
        specialist.withObject("/spec/input").put("schemaRef", name + "-input@1");
        specialist.withObject("/spec/output").put("schemaRef", name + "-output@1");
        specialist.withObject("/spec/instructions").put("objective", objective).put("promptProfileRef", ref);
        if (method != null) {
            var profile = (ObjectNode) resource(compiled, "SpecialistPromptProfile").path("spec");
            profile.put("constraints", method + "\n" + profile.path("constraints").asText());
        }
    }

    // Optional local replay: -DskillDelivery.skillsDir=/path/to/ProdUS/AI-Skills.
    // Never copy a second catalogue into Runtime or follow paths supplied by a task.
    private static String method(String task, String name, String synthetic) {
        var directory = System.getProperty("skillDelivery.skillsDir");
        if (directory == null) return "name: " + name + "\n" + synthetic;
        try {
            var root = Path.of(directory);
            var entry = MAPPER.readTree(root.resolve("catalog.json").toFile()).path("skills").path(name);
            String path = name + "/SKILL.md";
            byte[] bytes = Files.readAllBytes(root.resolve(path));
            if (!path.equals(entry.path("path").asText()) || !task.equals(entry.at("/proposedBinding/task").asText())
                || !hash(bytes).equals("sha256:" + entry.path("sha256").asText())) {
                throw new IllegalStateException("Unexpected catalogue binding or content for " + name);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
