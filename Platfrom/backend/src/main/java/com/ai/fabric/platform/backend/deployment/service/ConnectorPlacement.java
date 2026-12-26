package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Physical hosting only. The two logical plans, profiles and credentials remain independent. */
public enum ConnectorPlacement {
    SEPARATE, EMBEDDED;

    public static final String CAPABILITY = "embedded-connector-v1";
    public static final String PREFIX = "LOOMAI_EMBEDDED_";
    public static final String ORIGIN = "http://127.0.0.1:8082";
    public static final String SELECTOR = "LOOMAI_CONNECTOR_PLACEMENT";

    public static ConnectorPlacement from(JsonNode provider) {
        if (provider == null || !provider.has("connectorPlacement")) return SEPARATE;
        return switch (provider.path("connectorPlacement").asText("")) {
            case "SEPARATE" -> SEPARATE;
            case "EMBEDDED" -> EMBEDDED;
            default -> throw conflict("INVALID_CONNECTOR_PLACEMENT");
        };
    }

    public void requireCompatible(DeploymentVersionEntity version, DeploymentSourceArtifactEntity image,
                                  JsonNode security, com.fasterxml.jackson.databind.ObjectMapper mapper) {
        if (this == SEPARATE) return;
        if (image == null) throw conflict("EMBEDDED_CONNECTOR_REQUIRES_COMPATIBLE_RUNTIME_IMAGE");
        var manifests = new DeploymentSourceCapabilityManifestService(mapper);
        var normalized = manifests.normalize(manifests.read(image.getCapabilityManifestJson()));
        if (normalized.hash() == null || !normalized.hash().equals(image.getCapabilityManifestHash()))
            throw conflict("EMBEDDED_CONNECTOR_MANIFEST_MISMATCH");
        var manifest = normalized.manifest();
        if (!ManagedDeploymentProfileCatalog.connectorApiKeyEnabled(security)) {
            throw conflict("EMBEDDED_CONNECTOR_REQUIRES_INVOCATION_KEY");
        }
        if ("RUNTIME".equals(image.getArtifactRole()) && "DOCKER_IMAGE".equals(image.getArtifactType())
            && image.getPromotedAt() != null && image.getImageDigest() != null
            && image.getGitCommitSha() != null && image.getGitCommitSha().matches("[a-f0-9]{40}")
            && image.getPromotionChannel() != null && !image.getPromotionChannel().isBlank()
            && image.getBuildRunId() != null && !image.getBuildRunId().isBlank()
            && image.getImageDigest().matches("sha256:[a-f0-9]{64}")
            && version.getAiFabricFrameworkVersion() != null && !version.getAiFabricFrameworkVersion().isBlank()
            && version.getAiFabricFrameworkVersion().equals(manifest.path("aiFabricVersion").asText())
            && manifest.path("capabilities").isArray()) {
            for (var capability : manifest.path("capabilities")) {
                if (CAPABILITY.equals(capability.textValue())) return;
            }
        }
        throw conflict("EMBEDDED_CONNECTOR_REQUIRES_COMPATIBLE_RUNTIME_IMAGE");
    }

    void requireTarget(JsonNode defaults, String artifactId) {
        if (this == EMBEDDED && (!defaults.path("allowEmbeddedConnector").isBoolean()
            || !defaults.path("allowEmbeddedConnector").asBoolean() || artifactId == null || artifactId.isBlank()))
            throw conflict("EMBEDDED_CONNECTOR_REQUIRES_APPROVED_TARGET_AND_IMAGE");
    }

    public static String connectorKey(String key) {
        if ("JAVA_OPTS".equals(key) || "PORT".equals(key)) return null;
        if (key == null || !key.matches("[A-Za-z_][A-Za-z0-9_]*") || key.startsWith(PREFIX)
            || SELECTOR.equals(key)) throw conflict("INVALID_EMBEDDED_CONNECTOR_KEY");
        return PREFIX + key;
    }

    static List<CoolifyEnvVar> combine(List<CoolifyEnvVar> runtime, List<CoolifyEnvVar> connector) {
        var result = new ArrayList<CoolifyEnvVar>();
        for (var item : runtime) {
            if (item.key().startsWith(PREFIX) || SELECTOR.equals(item.key())) {
                throw conflict("RESERVED_CONNECTOR_ENVIRONMENT_KEY");
            }
            result.add(item);
        }
        for (boolean preview : List.of(false, true)) {
            result.add(new CoolifyEnvVar(SELECTOR, EMBEDDED.name(), preview, true, false, false));
        }
        for (var item : connector) {
            String key = connectorKey(item.key());
            if (key != null) result.add(new CoolifyEnvVar(key, item.value(), item.preview(), item.literal(), item.multiline(), true));
        }
        return List.copyOf(result);
    }

    // Preserve the sum of both role budgets until an independently reviewed compact limit is available.
    static CoolifyApplicationRuntimeSettings combine(CoolifyApplicationRuntimeSettings runtime,
                                                     CoolifyApplicationRuntimeSettings connector) {
        if (!Objects.equals(runtime.limitsCpuSet(), connector.limitsCpuSet())) {
            throw conflict("EMBEDDED_CONNECTOR_REQUIRES_SAME_CPU_SET");
        }
        try {
            BigDecimal runtimeCpu = new BigDecimal(runtime.limitsCpus());
            BigDecimal connectorCpu = new BigDecimal(connector.limitsCpus());
            if (runtimeCpu.signum() <= 0 || connectorCpu.signum() <= 0
                || CoolifyCapacityValues.memoryBytes(runtime.limitsMemory()) <= 0
                || CoolifyCapacityValues.memoryBytes(connector.limitsMemory()) <= 0) {
                throw conflict("EMBEDDED_CONNECTOR_REQUIRES_POSITIVE_LIMITS");
            }
            String cpu = runtimeCpu.add(connectorCpu).toPlainString();
            return new CoolifyApplicationRuntimeSettings(runtime.healthCheckIntervalSeconds(), runtime.healthCheckTimeoutSeconds(),
                runtime.healthCheckRetries(), runtime.healthCheckStartPeriodSeconds(),
                sum(runtime.limitsMemory(), connector.limitsMemory()),
                sum(runtime.limitsMemorySwap(), connector.limitsMemorySwap()),
                sum(runtime.limitsMemoryReservation(), connector.limitsMemoryReservation()), cpu, runtime.limitsCpuSet());
        } catch (IllegalArgumentException | ArithmeticException | NullPointerException invalid) {
            throw conflict("EMBEDDED_CONNECTOR_REQUIRES_COMPATIBLE_LIMITS");
        }
    }

    private static String sum(String first, String second) {
        if (first == null && second == null) return null;
        return Long.toString(Math.addExact(CoolifyCapacityValues.memoryBytes(first), CoolifyCapacityValues.memoryBytes(second)));
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
