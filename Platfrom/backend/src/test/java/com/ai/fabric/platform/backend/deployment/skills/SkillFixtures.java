package com.ai.fabric.platform.backend.deployment.skills;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Synthetic local packages only. Never copy the product's instructions or require an adjacent repository. */
public final class SkillFixtures {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<String> NAMES = List.of(
        "market-fit-assessment", "remediation-planning");

    private SkillFixtures() {}

    public static SkillPackageProperties.Review review(Path directory, String customer, String tenant, String version)
        throws IOException {
        return review(directory, customer, tenant, version, List.of());
    }

    static SkillPackageProperties.Review review(Path directory, String customer, String tenant, String version,
                                                 List<String> additions) throws IOException {
        var root = Files.createDirectories(directory).toRealPath();
        var catalog = MAPPER.createObjectNode().put("formatVersion", 1).put("status", "draft");
        catalog.putObject("externalReferences");
        var methods = catalog.putObject("skills");
        for (String name : java.util.stream.Stream.concat(NAMES.stream(), additions.stream()).toList()) {
            var content = "---\nname: " + name + "\ndescription: Synthetic\nmetadata:\n  version: \"" + version
                + "\"\n---\n\nTEST-METHOD-" + name + "\n";
            Files.writeString(Files.createDirectory(root.resolve(name)).resolve("SKILL.md"), content);
            var binding = methods.putObject(name).put("path", name + "/SKILL.md").put("version", version)
                .put("sha256", ProdusSkillPackage.digest(content)).putObject("proposedBinding");
            switch (name) {
                case "market-fit-assessment" -> binding.put("task", "journey-interpret").put("scope", "buyer-demand");
                case "remediation-planning" -> binding.put("task", "journey-plan").put("scope", "accepted-findings");
                default -> binding.put("sourcePhase", "APP_OWNED");
            }
        }
        Files.writeString(root.resolve("catalog.json"), catalog.toString());
        return new SkillPackageProperties.Review(root, "a".repeat(40), ProdusSkillPackage.digest(catalog.toString()),
            "ProdUS", "Fixture", "reviewer", "synthetic only", customer, tenant, NAMES);
    }

    public static ObjectNode behavior(SkillPackageProperties.Review review, boolean worker) throws IOException {
        var behavior = MAPPER.createObjectNode().put("type", "CONVERSATIONAL");
        behavior.set("managedTasks", MAPPER.readTree(Path.of("../../infra/qualification/produs-journey/managed-tasks.v1.json").toFile()));
        if (worker) behavior.putObject("workflowAssistance").put("enabled", true).put("entryPoint", "BUSINESS_CHAT")
            .putArray("profiles").addObject().put("id", "repository-review").put("execution", "EXTERNAL");
        var pins = behavior.putArray(SkillBindings.FIELD);
        for (var method : ProdusSkillPackage.read(review.sourceDirectory(), review.catalogDigest())) {
            pins.add(method.pin().json());
        }
        return behavior;
    }
}
