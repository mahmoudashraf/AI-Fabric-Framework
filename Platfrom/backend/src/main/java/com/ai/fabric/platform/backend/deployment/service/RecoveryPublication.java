package com.ai.fabric.platform.backend.deployment.service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** The worker volume must match the reviewed selection before the application starts. */
final class RecoveryPublication {
    static final String MOUNT = "/run/loomai-review";
    private static final String S3 = "LOOMAI_DOCUMENTS_S3_";
    private static final String VECTOR = "AI_PROVIDERS_WEAVIATE_";
    private static final Set<String> REPLACED = Set.of(
        VECTOR+"API_KEY", VECTOR+"HOST", VECTOR+"PORT", VECTOR+"SCHEME",
        S3+"ENDPOINT", S3+"ALLOWED_ENDPOINT_HOST");

    private RecoveryPublication() {}

    static boolean replaced(String key) { return REPLACED.contains(key); }

    static String volumeKey(ProductionRecoveryReview.DocumentImage image, DocumentFleetTransition transition) {
        if (transition==null) return image.replacement();
        if (transition.forwardRelease().equals(image.replacement())) {
            require(transition.brainManifest().equals(image.manifest()));
            return transition.brainManifest();
        }
        require(transition.rollbackRelease().equals(image.replacement()) && transition.rollbackManifest().equals(image.manifest()));
        return image.replacement();
    }

    static void awaitMount(String app, String key, Supplier<List<CoolifyApplicationStorageSummary>> read) {
        // The operator attaches the volume only after verifying the committed release and the local read-only bind.
        // Never ask Coolify to create a blank volume on a missing or wrong worker.
        long stop = System.nanoTime() + java.time.Duration.ofSeconds(90).toNanos();
        do {
            var mounts = read.get();
            if (!mounts.isEmpty()) {
                var volume = mounts.getFirst();
                require(mounts.size()==1 && "persistent".equals(volume.type())
                    && (app+"-approved-"+key).equals(volume.name()) && MOUNT.equals(volume.mountPath())
                    && (volume.hostPath()==null || volume.hostPath().isBlank()));
                return;
            }
            try { Thread.sleep(1500); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Document recovery interrupted.");
            }
        } while (System.nanoTime() < stop);
        throw new IllegalStateException("The approved document volume was not attached in time.");
    }

    static Map<String,String> environment(ProductionRecoveryReview.DocumentImage image,
                                          Map<String,CoolifyEnvVar> env, boolean runtime) {
        require(REPLACED.stream().noneMatch(env::containsKey));
        if (!runtime) return Map.of();
        require(matches(env, "LOOMAI_DOCUMENTS_BINDING_REF", image.binding())
            && matches(env, "LOOMAI_RUNTIME_RELEASE_ID", image.replacement())
            && matches(env, "LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "S3_COMPATIBLE_OBJECT_STORAGE")
            && matches(env, S3+"OBJECT_VERSIONING_AVAILABLE", "true")
            && matches(env, S3+"PATH_STYLE_ACCESS", "false")
            && matches(env, S3+"ALLOW_PRIVATE_ENDPOINT", "false")
            && matches(env, S3+"ALLOW_INSECURE_ENDPOINT", "false")
            && matches(env, VECTOR+"NATIVE_MULTI_TENANCY_ENABLED", "true")
            && matches(env, VECTOR+"ENABLED", "true")
            && !env.containsKey("SPRING_CONFIG_ADDITIONAL_LOCATION")
            && !env.containsKey("WEAVIATE_API_KEY"));
        // The entrypoint replaces SPRING_CONFIG_IMPORT with the approved entity configuration.
        // A mandatory additional location keeps the restricted indexer key out of Coolify.
        return Map.of("SPRING_CONFIG_ADDITIONAL_LOCATION", "file:"+MOUNT+"/index.properties",
            "LOOMAI_DOCUMENTS_CONNECTOR_S3_APPROVEDMANIFESTPATH", MOUNT+"/selection.json",
            "LOOMAI_DOCUMENTS_CONNECTOR_S3_APPROVEDMANIFESTSHA256", image.manifest());
    }

    private static boolean matches(Map<String,CoolifyEnvVar> env, String name, String value) {
        return env.containsKey(name) && value.equals(env.get(name).value());
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalStateException("Recheck the recovery volume, reader and private index.");
    }
}
