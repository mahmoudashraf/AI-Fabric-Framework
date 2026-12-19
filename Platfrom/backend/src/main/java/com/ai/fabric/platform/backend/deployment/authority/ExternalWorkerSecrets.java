package com.ai.fabric.platform.backend.deployment.authority;

import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretOwnerType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretScopeType;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.web.server.ResponseStatusException;
import static com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityPurpose.*;
import static org.springframework.http.HttpStatus.CONFLICT;

/** Operator-provisioned shared credentials, never generated locally or chosen by a draft secret reference. */
public final class ExternalWorkerSecrets {
    public static final String PREFIX = "MANAGED_WORKER_";
    private ExternalWorkerSecrets() {}

    public static String reference(String deploymentId, String targetId, JsonNode worker, RuntimeAuthorityPurpose purpose) {
        String key = switch (purpose) {
            case WORKER_EVENT -> "workerKeyId";
            case WORKER_DELIVERY -> "deliveryKeyId";
            default -> throw new IllegalArgumentException("Not a worker secret purpose.");
        };
        String coordinates = String.join("\n", List.of(deploymentId, targetId, worker.get("bindingId").textValue(),
            worker.get("applicationSubject").textValue(), worker.get("deliveryUrl").textValue(), worker.get(key).textValue()));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(coordinates.getBytes(StandardCharsets.UTF_8));
            return "MANAGED_" + purpose.name() + "_" + HexFormat.of().withUpperCase().formatHex(hash);
        } catch (java.security.NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    static Map<RuntimeAuthorityPurpose, PlatformSecretEntity> requirePair(String deploymentId, String targetId,
            JsonNode worker, Function<String, PlatformSecretEntity> lookup) {
        var pair = new java.util.EnumMap<RuntimeAuthorityPurpose, PlatformSecretEntity>(RuntimeAuthorityPurpose.class);
        for (var purpose : List.of(WORKER_EVENT, WORKER_DELIVERY)) {
            String name = reference(deploymentId, targetId, worker, purpose);
            var secret = lookup.apply(name);
            if (secret == null || !name.equals(secret.getName()) || !deploymentId.equals(secret.getDeploymentId())
                || !targetId.equals(secret.getTargetProfileId()) || !secret.isManagedByPlatform()
                || secret.getOwnerType() != PlatformSecretOwnerType.PLATFORM_MANAGED
                || secret.getScopeType() != PlatformSecretScopeType.DEPLOYMENT_MANAGED || secret.getUpdatedAt() == null
                || secret.getSecretValue() == null || !secret.getSecretValue().matches("[!-~]{32,512}")) {
                throw new ResponseStatusException(CONFLICT, "An owned target signing credential is missing or invalid: " + name);
            }
            pair.put(purpose, secret);
        }
        if (pair.get(WORKER_EVENT).getSecretValue().equals(pair.get(WORKER_DELIVERY).getSecretValue()))
            throw new ResponseStatusException(CONFLICT, "Worker event verification and application delivery require different secrets.");
        return pair;
    }
}
