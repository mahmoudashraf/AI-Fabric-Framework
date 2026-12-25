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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Offline, text-only import. Nothing under the inspected repository, user home or externalReferences is loaded. */
public final class ProdusSkillPackage {
    private static final String BASELINE_CATALOG = "0976d1024e6dc6bcc6433bc32dea886f529d2d051c4a566cbddce02ea2e381ce";
    private static final ObjectMapper JSON = strict(new ObjectMapper());
    private static final ObjectMapper YAML = strict(new ObjectMapper(new YAMLFactory()));
    // Exact reviewed schemas in infra/qualification/produs-journey/managed-tasks.v1.json.
    static final String INPUT = "02094d9347ebd8713c4c1e57c26e4e0e4e7713181e7c8fcbe513b83348084823";
    static final Map<String, String> OUTPUT = Map.of(
        "journey-interpret", "b61e31c58c678b1804791c4c67d862e051ef00322b976c223d709b055f85e8e7",
        "journey-plan", "24a30117d456f6902b9c6f6ffc50ae31c4885ccf6ee842680a6eeb02d8cfa0d1");
    // Narrow choices before the recipient's explanation length limit was declared.
    static final Map<String, String> PREVIOUS_OUTPUT = Map.of(
        "journey-interpret", "fb5ba9aa5487024bcbcb358f80f45a4c504e635503dbeb306917b319cff06db2",
        "journey-plan", "26fd483badb595ed9aba7624dad6a86dbeb1ba676bfe4fd9dd4661bb6f6e934b");
    // Existing drafts and published receipts use the original six-choice vocabulary.
    static final Map<String, String> LEGACY_OUTPUT = Map.of(
        "journey-interpret", "408eabef294a4e8d7aba4d21d31f2ea98b993da74ed38208b6676414c00b7375",
        "journey-plan", "4c4653b6157430de19684df2b6c7a384a7770a1f72d9d3268e09c584cd41d92f");
    // The catalogue proposes a binding. Only this reviewed executor contract can authorize one.
    private static final Map<String, Target> BASE = Map.of(
        "market-fit-assessment", new Target("TASK", "journey-interpret", "buyer-demand"),
        "remediation-planning", new Target("TASK", "journey-plan", "accepted-findings"));

    static int maxBindings() { return BASE.size(); }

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
            // The package may also describe Studio skills. Never load, approve or execute those files.
            var supported = new java.util.TreeMap<>(BASE);
            List<Method> methods = new ArrayList<>();
            for (String name : supported.keySet()) {
                Target target = supported.get(name);
                JsonNode entry = catalog.path("skills").path(name);
                JsonNode proposed = entry.path("proposedBinding");
                String version = entry.path("version").textValue();
                String digest = entry.path("sha256").textValue();
                require(entry.isObject() && entry.size() == 4 && (name + "/SKILL.md").equals(entry.path("path").textValue())
                    && version != null && version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
                    && proposed.isObject() && proposed.size() == 2
                    && target.code().equals(proposed.path("task").textValue())
                    && target.scope().equals(proposed.path("scope").textValue()));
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
