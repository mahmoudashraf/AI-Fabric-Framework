package com.ai.fabric.platform.backend.deployment.budget;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.ai.fabric.platform.backend.deployment.service.ReleaseArtifactResolver;
import com.ai.fabric.platform.backend.deployment.service.DeploymentSourceCapabilityManifestService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** A startup flag cannot retrofit a guard into an older image. Require the reviewed immutable artifact. */
@Component
public class ProviderUsageRuntimeArtifactGate {
    private final ReleaseArtifactResolver artifacts;
    private final DeploymentSourceCapabilityManifestService manifests;

    public ProviderUsageRuntimeArtifactGate(ReleaseArtifactResolver artifacts,
        DeploymentSourceCapabilityManifestService manifests) {
        this.artifacts = artifacts; this.manifests = manifests;
    }

    public void require(DeploymentReleaseEntity release) {
        requireArtifact(release);
    }

    public void requireSpendingPolicy(DeploymentReleaseEntity release) {
        var artifact = requireArtifact(release);
        var manifest = manifests.normalize(manifests.read(artifact.getCapabilityManifestJson())).manifest();
        if (!contains(manifest.path("capabilities"), "deployment-local-spending-policy-v1")
            || !contains(manifest.path("migrationIds"), "brain-spending-policy-v34"))
            throw ProviderUsageAllowanceFailure.conflict("SPENDING_POLICY_RUNTIME_REQUIRED");
    }

    public void requireReranking(DeploymentReleaseEntity release) {
        var artifact = requireArtifact(release);
        var manifest = manifests.normalize(manifests.read(artifact.getCapabilityManifestJson())).manifest();
        if (!contains(manifest.path("capabilities"), "deployment-local-reranking-budget-v1")
            || !contains(manifest.path("capabilities"), "shared-profiled-retrieval-v1")
            || !contains(manifest.path("endpointClasses"), "reranking-budget-administration")
            || !contains(manifest.path("migrationIds"), "reranking-budget-binding-v1")
            || !contains(manifest.path("verificationPackIds"), "reranking-hard-limit-v1")) {
            throw new IllegalStateException("RERANKING_GUARDED_RUNTIME_ARTIFACT_REQUIRED");
        }
    }

    public DeploymentSourceArtifactEntity requireArtifact(DeploymentReleaseEntity release) {
        if (release == null || release.getSourceArtifactId() == null || release.getSourceArtifactId().isBlank()) fail();
        var artifact = artifacts.resolve(release);
        if (!"RUNTIME".equals(artifact.getArtifactRole()) || !"DOCKER_IMAGE".equals(artifact.getArtifactType())
            || artifact.getImageDigest() == null || !artifact.getImageDigest().matches("sha256:[a-f0-9]{64}")
            || artifact.getGitCommitSha() == null || !artifact.getGitCommitSha().matches("[a-f0-9]{40}")
            || artifact.getBuildRunId() == null || artifact.getBuildRunId().isBlank() || artifact.getPromotedAt() == null) fail();
        var manifest = manifests.normalize(manifests.read(artifact.getCapabilityManifestJson()));
        if (!java.util.Objects.equals(artifact.getCapabilityManifestHash(), manifest.hash())
            || manifest.hash() == null
            || !contains(manifest.manifest().path("capabilities"), "deployment-local-provider-budget-v1")
            || !contains(manifest.manifest().path("endpointClasses"), "provider-budget-administration")
            || !contains(manifest.manifest().path("migrationIds"), "provider-budget-accounting-v1")
            || !contains(manifest.manifest().path("verificationPackIds"), "provider-budget-hard-limit-v1")) fail();
        return artifact;
    }

    private static boolean contains(JsonNode values, String expected) {
        if (!values.isArray()) return false;
        for (var value : values) if (value.isTextual() && expected.equals(value.textValue())) return true;
        return false;
    }

    private static void fail() { throw new IllegalStateException("PROVIDER_USAGE_GUARDED_RUNTIME_ARTIFACT_REQUIRED"); }
}
