package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Operator approval for a separate execute-only caller. No draft or provider override supplies these fields. */
@ConfigurationProperties(prefix = "platform.task-client", ignoreUnknownFields = false)
public record TaskClientProperties(List<Binding> bindings) {
    private static final String ENV = "LOOMAI_TASK_CLIENT_";
    private static final String SECRET = "MANAGED_TASK_CLIENT_";
    private static final List<String> KEYS = List.of("API_KEY", "SIGNING_KEY", "SUBJECT", "CODES", "ISSUER", "AUDIENCE");

    public TaskClientProperties {
        bindings = bindings == null ? List.of() : List.copyOf(bindings);
    }

    public record Binding(String deploymentId, String customerId, String tenantId, String targetProfileId,
                          String taskBundleHash, List<String> codes, String subject, String issuer, String audience,
                          String apiKeySecretRef, String signingKeySecretRef) {
        public Binding {
            if (!identifier(deploymentId) || !identifier(customerId) || !identifier(tenantId) || !identifier(targetProfileId)
                || !identifier(subject) || !identifier(issuer) || !identifier(audience)
                || taskBundleHash == null || !taskBundleHash.matches("sha256:[0-9a-f]{64}")
                || codes == null || codes.isEmpty() || codes.size() > 16 || Set.copyOf(codes).size() != codes.size()
                || codes.stream().anyMatch(code -> code.length() > 40 || !code.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*"))
                || apiKeySecretRef == null || !apiKeySecretRef.matches(SECRET + "API_KEY_[A-Z0-9_]{1,100}")
                || signingKeySecretRef == null || !signingKeySecretRef.matches(SECRET + "SIGNING_KEY_[A-Z0-9_]{1,96}")) {
                throw new IllegalArgumentException("Invalid dedicated task client approval.");
            }
            codes = List.copyOf(codes);
        }

        private static boolean identifier(String value) {
            return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,255}");
        }

        String fingerprint() {
            String descriptor = String.join("\n", "task-client.v1", subject, issuer, audience, String.join(",", codes));
            try {
                return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(descriptor.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    private List<Binding> scoped(DeploymentEntity deployment, String target) {
        return bindings.stream().filter(b -> b.deploymentId().equals(deployment.getId())
            && b.targetProfileId().equals(target)).toList();
    }

    private List<Binding> matching(List<Binding> scoped, DeploymentEntity deployment, String taskHash) {
        return scoped.stream().filter(b -> b.customerId().equals(deployment.getCustomerId())
            && b.tenantId().equals(deployment.getTenantId())
            && b.taskBundleHash().equals(taskHash)).toList();
    }

    boolean matches(DeploymentEntity deployment, String target, JsonNode behavior, String actual) {
        var scoped = scoped(deployment, target);
        if (scoped.isEmpty()) return actual.isEmpty();
        var approved = matching(scoped, deployment, behavior.at("/managedTasks/contentHash").textValue());
        return approved.size() == 1 && approved.getFirst().fingerprint().equals(actual);
    }

    /** Keep the operator's signed session. Never substitute the customer's application identity. */
    public Map<String, String> consoleHeaders(DeploymentEntity deployment, String target, String taskHash,
                                              String code, PlatformSecretService secrets, Map<String, String> proxy) {
        var scoped = scoped(deployment, target);
        if (scoped.isEmpty()) return proxy;
        var matches = matching(scoped, deployment, taskHash);
        if (matches.size() != 1) throw new RailwayProvisioningConfigurationException("TASK_CLIENT_APPROVAL_MISMATCH");
        Binding binding = matches.getFirst();
        if (!binding.codes().contains(code)) return proxy;
        placeholder(secrets, binding, binding.apiKeySecretRef());
        String key = secrets.resolveSecretForDeployment(binding.apiKeySecretRef(), binding.deploymentId(), target);
        String header = com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER;
        if (key == null || key.isBlank() || !proxy.containsKey(header) || key.equals(proxy.get(header)))
            throw new RailwayProvisioningConfigurationException("TASK_CLIENT_TARGET_CREDENTIAL_REQUIRED");
        var headers = new java.util.HashMap<>(proxy);
        headers.put(header, key);
        headers.put("X-AIFABRIC-TASK-CALLER", "console");
        return Map.copyOf(headers);
    }

    // Reserve both the destination slots and the source references against draft-controlled env aliases.
    static void rejectAliases(List<RailwayEnvVarSummary> environment) {
        for (var entry : environment) {
            String value = entry.value();
            if (entry.key().startsWith(ENV) || entry.key().startsWith(SECRET)
                || entry.key().startsWith("AI_FABRIC_RUNTIME_AUTH_INGRESS_TASK_CLIENT_")
                || entry.key().startsWith("AI_FABRIC_RUNTIME_AUTH_INGRESS_TASKCLIENT_")
                || value != null && value.startsWith("${secret:") && value.substring("${secret:".length()).trim().startsWith(SECRET)) {
                throw new RailwayProvisioningConfigurationException("TASK_CLIENT_RESERVED_REFERENCE");
            }
        }
    }

    /** Called after the native task and workflow compilers have verified their published hashes. */
    List<RailwayEnvVarSummary> select(DeploymentEntity deployment, DeploymentVersionEntity version, String target,
                                      JsonNode behavior, PlatformSecretService secrets) {
        var scoped = scoped(deployment, target);
        // Managed providers upsert. Omission alone would leave an old caller enabled after unbinding.
        if (scoped.isEmpty()) return KEYS.stream().map(key -> new RailwayEnvVarSummary(ENV + key, "")).toList();
        var matches = matching(scoped, deployment, behavior.at("/managedTasks/contentHash").textValue());
        if (matches.size() != 1 || !deployment.getId().equals(version.getDeploymentId())
            || !ManagedTaskCompiler.enabled(behavior) || !ExternalWorkerBinding.enabled(behavior)) {
            throw new RailwayProvisioningConfigurationException("TASK_CLIENT_APPROVAL_MISMATCH");
        }
        var binding = matches.getFirst();
        if (com.ai.fabric.platform.backend.deployment.specialist.ExternalWorkerBinding.profiles(behavior).stream()
            .anyMatch(p -> binding.subject().equals(p.at("/external/applicationSubject").textValue()))) {
            throw new RailwayProvisioningConfigurationException("TASK_CLIENT_WORKER_SUBJECT_REUSED");
        }
        for (String code : binding.codes()) {
            var authored = task(behavior.at("/managedTasks/tasks"), code);
            var compiled = task(behavior.at("/managedTasks/compiled/tasks"), code);
            var scopes = compiled.path("requiredScopes");
            String ref = "task-" + code + "@1";
            if (authored.has("specialistRef") || compiled.has("referenceBundleHash") || !ref.equals(compiled.path("specialistRef").textValue())
                || !scopes.isArray() || scopes.size() != 1 || !("specialist:" + ref).equals(scopes.path(0).textValue())) {
                throw new RailwayProvisioningConfigurationException("TASK_CLIENT_INLINE_SCOPE_REQUIRED");
            }
        }
        return List.of(
            new RailwayEnvVarSummary(ENV + "API_KEY", placeholder(secrets, binding, binding.apiKeySecretRef())),
            new RailwayEnvVarSummary(ENV + "SIGNING_KEY", placeholder(secrets, binding, binding.signingKeySecretRef())),
            new RailwayEnvVarSummary(ENV + "SUBJECT", binding.subject()),
            new RailwayEnvVarSummary(ENV + "CODES", String.join(",", binding.codes())),
            new RailwayEnvVarSummary(ENV + "ISSUER", binding.issuer()),
            new RailwayEnvVarSummary(ENV + "AUDIENCE", binding.audience()));
    }

    private static JsonNode task(JsonNode tasks, String code) {
        JsonNode found = null;
        for (var candidate : tasks) {
            if (!code.equals(candidate.path("code").textValue())) continue;
            if (found != null) throw new RailwayProvisioningConfigurationException("TASK_CLIENT_DUPLICATE_TASK");
            for (String resource : List.of("readActions", "writeActions", "vectorSpaces")) {
                if (candidate.has(resource) && (!candidate.path(resource).isArray() || !candidate.path(resource).isEmpty())) {
                    throw new RailwayProvisioningConfigurationException("TASK_CLIENT_INLINE_SCOPE_REQUIRED");
                }
            }
            found = candidate;
        }
        if (found == null) throw new RailwayProvisioningConfigurationException("TASK_CLIENT_TASK_MISSING");
        return found;
    }

    private static String placeholder(PlatformSecretService secrets, Binding binding, String name) {
        var metadata = secrets.describeSecret(name);
        if (metadata == null || !name.equals(metadata.name()) || !metadata.present() || !"DATABASE".equals(metadata.source())
            || !metadata.managedByPlatform() || !"PLATFORM_MANAGED".equals(metadata.ownerType())
            || !"DEPLOYMENT_MANAGED".equals(metadata.scopeType()) || !binding.deploymentId().equals(metadata.deploymentId())
            || !binding.targetProfileId().equals(metadata.targetProfileId())) {
            throw new RailwayProvisioningConfigurationException("TASK_CLIENT_TARGET_CREDENTIAL_REQUIRED");
        }
        return "${secret:" + name + "}";
    }
}
