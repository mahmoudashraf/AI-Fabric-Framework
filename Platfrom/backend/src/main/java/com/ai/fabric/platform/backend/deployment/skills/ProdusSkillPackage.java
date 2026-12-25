package com.ai.fabric.platform.backend.deployment.skills;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Offline, text-only import. Nothing under the inspected repository, user home or externalReferences is loaded. */
public final class ProdusSkillPackage {
    private static final String BASELINE_CATALOG = "0976d1024e6dc6bcc6433bc32dea886f529d2d051c4a566cbddce02ea2e381ce";
    private static final ObjectMapper JSON = strict(new ObjectMapper());
    private static final ObjectMapper YAML = strict(new ObjectMapper(new YAMLFactory()));
    // Exact reviewed schemas in infra/qualification/produs-journey/managed-tasks.v1.json.
    static final String INPUT = "02094d9347ebd8713c4c1e57c26e4e0e4e7713181e7c8fcbe513b83348084823";
    static final Map<String, String> OUTPUT = Map.of(
        "journey-interpret", "408eabef294a4e8d7aba4d21d31f2ea98b993da74ed38208b6676414c00b7375",
        "journey-plan", "4c4653b6157430de19684df2b6c7a384a7770a1f72d9d3268e09c584cd41d92f");
    // The catalogue proposes a binding. Only this reviewed executor contract can authorize one.
    private static final Map<String, Target> BASE = Map.of(
        "market-fit-assessment", new Target("TASK", "journey-interpret", "buyer-demand"),
        "remediation-planning", new Target("TASK", "journey-plan", "accepted-findings"),
        "performance-review", new Target("WORKER_PHASE", "PERFORMANCE", "SOURCE"),
        "reliability-review", new Target("WORKER_PHASE", "RELIABILITY", "SOURCE"));
    private static final Map<String, Target> ENGINEERING = Map.of(
        "architecture-review", new Target("WORKER_PHASE", "ARCHITECTURE", "SOURCE"),
        "control-evidence", new Target("WORKER_PHASE", "CONTROLS", "SOURCE"),
        "devops-review", new Target("WORKER_PHASE", "DEVOPS", "SOURCE"),
        "maintainability-review", new Target("WORKER_PHASE", "MAINTAINABILITY", "SOURCE"));
    private static final Map<String, Target> IMPROVEMENTS = Map.of(
        "sql-query-review", new Target("WORKER_PHASE", "SQL_QUERIES", "SOURCE"),
        "request-latency-review", new Target("WORKER_PHASE", "REQUEST_LATENCY", "SOURCE"),
        "code-size-review", new Target("WORKER_PHASE", "CODE_SIZE", "SOURCE"),
        "frontend-weight-review", new Target("WORKER_PHASE", "FRONTEND_WEIGHT", "SOURCE"),
        "delivery-pipeline-review", new Target("WORKER_PHASE", "DELIVERY_PIPELINE", "SOURCE"));
    private static final Map<String, Target> PRODUCT = Stream.of(
        "LIVE_FUNCTIONS", "FEATURE_GAPS", "API_CONTRACTS", "CRITICAL_FLOW", "DATA_INTEGRITY",
        "BUSINESS_RULES", "TEST_GAPS", "AI_CODE_CLEANUP", "ERROR_RECOVERY", "OBSERVABILITY",
        "ENV_CONFIG", "INTEGRATIONS", "AI_QUALITY", "PAYMENTS", "RESOURCE_COST")
        .collect(Collectors.toUnmodifiableMap(
            phase -> phase.toLowerCase(Locale.ROOT).replace('_', '-') + "-review",
            phase -> new Target("WORKER_PHASE", phase, "SOURCE")));
    private static final List<Map<String, Target>> EXTENSIONS = List.of(ENGINEERING, IMPROVEMENTS, PRODUCT);

    static int maxBindings() {
        return BASE.size() + EXTENSIONS.stream().mapToInt(Map::size).sum();
    }

    // A grant pins an entire map, not the subset selected for this job.
    static boolean completeWorkerMap(Set<String> targets) {
        if (targets.isEmpty()) return true;
        var required = new HashSet<>(Set.of("PERFORMANCE", "RELIABILITY"));
        for (var extension : EXTENSIONS) {
            if (targets.size() <= required.size()) break;
            extension.values().forEach(method -> required.add(method.code()));
        }
        return required.equals(targets);
    }

    private ProdusSkillPackage() {}

    private static ObjectMapper strict(ObjectMapper mapper) {
        return mapper.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /** Local qualification of the dc9a331 baseline. Emits pins only; checking a package never approves it. */
    public static void main(String[] args) {
        if (args.length != 1) throw new IllegalArgumentException("Expected the local reviewed AI-Skills directory.");
        for (Method method : read(Path.of(args[0]), BASELINE_CATALOG)) {
            System.out.println(method.pin());
        }
    }

    static List<Method> read(Path directory, String catalogDigest) {
        try {
            Path root = directory.toAbsolutePath().normalize();
            require(root.toRealPath().equals(root) && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS));
            JsonNode catalog = JSON.readTree(verified(root.resolve("catalog.json"), catalogDigest));
            require(catalog.isObject() && catalog.size() == 4 && catalog.has("status") && catalog.has("externalReferences")
                && catalog.path("formatVersion").isIntegralNumber() && catalog.path("formatVersion").intValue() == 1
                && catalog.path("skills").isObject());
            // Retain the original catalogue's attribution for existing deployment receipts.
            // A new release must supply the complete extension, never arbitrary extra files.
            var supported = new java.util.TreeMap<>(BASE);
            for (var extension : EXTENSIONS) {
                if (catalog.path("skills").size() <= supported.size()) break;
                supported.putAll(extension);
            }
            require(catalog.path("skills").size() == supported.size());
            List<Method> methods = new ArrayList<>();
            for (String name : supported.keySet()) {
                Target target = supported.get(name);
                JsonNode entry = catalog.path("skills").path(name);
                JsonNode proposed = entry.path("proposedBinding");
                String version = entry.path("version").textValue();
                String digest = entry.path("sha256").textValue();
                require(entry.isObject() && entry.size() == 4 && (name + "/SKILL.md").equals(entry.path("path").textValue())
                    && version != null && version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
                    && proposed.isObject() && (target.kind().equals("TASK")
                        ? proposed.size() == 2 && target.code().equals(proposed.path("task").textValue())
                            && target.scope().equals(proposed.path("scope").textValue())
                        : proposed.size() == 1 && target.code().equals(proposed.path("sourcePhase").textValue())));
                // Paths are constructed from the allowlist, never resolved from the supplied catalogue.
                Path folder = root.resolve(name);
                require(Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS));
                try (var files = Files.list(folder)) {
                    require(files.limit(2).count() == 1);
                }
                String text = verified(folder.resolve("SKILL.md"), digest);
                int end = text.indexOf("\n---\n", 4);
                require(text.startsWith("---\n") && end > 4 && end <= 2048);
                JsonNode header = YAML.readTree(text.substring(4, end));
                String description = header.path("description").textValue();
                require(header.isObject() && header.size() == 3 && name.equals(header.path("name").textValue())
                    && description != null && !description.isBlank() && description.length() <= 1024
                    && header.path("metadata").size() == 1 && version.equals(header.at("/metadata/version").textValue()));
                require(!text.substring(end + 5).isBlank() && text.getBytes(StandardCharsets.UTF_8).length <= 8192);
                methods.add(new Method(new SkillBindings.Pin(target.kind(), target.code(), name, version, digest),
                    description, target.scope(), text));
            }
            return List.copyOf(methods);
        } catch (IOException failure) {
            throw new IllegalArgumentException("A required local skill file is missing or invalid.");
        }
    }

    private static String verified(Path path, String expected) throws IOException {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS));
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(16_385);
            require(data.length > 0 && data.length <= 16_384 && sha256(data).equals(expected));
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            require(!text.contains("\r") && !text.contains("\0"));
            return text;
        }
    }

    static String digest(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    static String schemaDigest(JsonNode schema) {
        try {
            return sha256(JSON.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsBytes(JSON.convertValue(schema, Object.class)));
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Invalid skill task schema.");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Skill package does not match the reviewed digest, file set or executor contract.");
    }

    private record Target(String kind, String code, String scope) {}
    record Method(SkillBindings.Pin pin, String description, String scope, String rendered) {}
}
