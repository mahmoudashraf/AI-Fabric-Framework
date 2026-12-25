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
        "market-fit-assessment", "performance-review", "reliability-review", "remediation-planning");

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
                case "performance-review" -> binding.put("sourcePhase", "PERFORMANCE");
                case "reliability-review" -> binding.put("sourcePhase", "RELIABILITY");
                case "architecture-review" -> binding.put("sourcePhase", "ARCHITECTURE");
                case "maintainability-review" -> binding.put("sourcePhase", "MAINTAINABILITY");
                case "devops-review" -> binding.put("sourcePhase", "DEVOPS");
                case "control-evidence" -> binding.put("sourcePhase", "CONTROLS");
                case "sql-query-review" -> binding.put("sourcePhase", "SQL_QUERIES");
                case "request-latency-review" -> binding.put("sourcePhase", "REQUEST_LATENCY");
                case "code-size-review" -> binding.put("sourcePhase", "CODE_SIZE");
                case "frontend-weight-review" -> binding.put("sourcePhase", "FRONTEND_WEIGHT");
                case "delivery-pipeline-review" -> binding.put("sourcePhase", "DELIVERY_PIPELINE");
                case "live-functions-review" -> binding.put("sourcePhase", "LIVE_FUNCTIONS");
                case "feature-gaps-review" -> binding.put("sourcePhase", "FEATURE_GAPS");
                case "api-contracts-review" -> binding.put("sourcePhase", "API_CONTRACTS");
                case "critical-flow-review" -> binding.put("sourcePhase", "CRITICAL_FLOW");
                case "data-integrity-review" -> binding.put("sourcePhase", "DATA_INTEGRITY");
                case "business-rules-review" -> binding.put("sourcePhase", "BUSINESS_RULES");
                case "test-gaps-review" -> binding.put("sourcePhase", "TEST_GAPS");
                case "ai-code-cleanup-review" -> binding.put("sourcePhase", "AI_CODE_CLEANUP");
                case "error-recovery-review" -> binding.put("sourcePhase", "ERROR_RECOVERY");
                case "observability-review" -> binding.put("sourcePhase", "OBSERVABILITY");
                case "env-config-review" -> binding.put("sourcePhase", "ENV_CONFIG");
                case "integrations-review" -> binding.put("sourcePhase", "INTEGRATIONS");
                case "ai-quality-review" -> binding.put("sourcePhase", "AI_QUALITY");
                case "payments-review" -> binding.put("sourcePhase", "PAYMENTS");
                case "resource-cost-review" -> binding.put("sourcePhase", "RESOURCE_COST");
            }
        }
        Files.writeString(root.resolve("catalog.json"), catalog.toString());
        return new SkillPackageProperties.Review(root, "a".repeat(40), ProdusSkillPackage.digest(catalog.toString()),
            "ProdUS", "Fixture", "reviewer", "synthetic only", customer, tenant, additions.isEmpty() ? NAMES : additions);
    }

    public static ObjectNode behavior(SkillPackageProperties.Review review, boolean worker) throws IOException {
        var behavior = MAPPER.createObjectNode().put("type", "CONVERSATIONAL");
        behavior.set("managedTasks", MAPPER.readTree(Path.of("../../infra/qualification/produs-journey/managed-tasks.v1.json").toFile()));
        if (worker) behavior.putObject("workflowAssistance").put("enabled", true).put("entryPoint", "EXTERNAL_WORKER");
        var pins = behavior.putArray(SkillBindings.FIELD);
        for (var method : ProdusSkillPackage.read(review.sourceDirectory(), review.catalogDigest())) {
            if (worker || method.pin().task()) pins.add(method.pin().json());
        }
        return behavior;
    }
}
