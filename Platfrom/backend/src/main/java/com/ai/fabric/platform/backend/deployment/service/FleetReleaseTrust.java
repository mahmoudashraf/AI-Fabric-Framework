package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Only the installation's trusted release signer can attest to built images and host observations. */
@Component
public class FleetReleaseTrust {
    public record Signed(String payload, String signature) {}
    public record Image(String index, String platform, String imageId) {}
    public record Manifest(int policy, String environment, String framework, String frameworkChecksum,
        String platformRevision, String runtimeRevision, String architecture, String service, String runtimeArtifact,
        String capabilityHash, Image runtime, Image connector, Image api, Image console,
        List<String> predecessors, List<String> modes, List<String> migrations, String testDigest,
        long expiresAt) {}
    public record Proof(String environment, String deploymentId, String targetId, String releaseId,
        String scopeHash, String phase, String image, String checkDigest, long observedAt,
        long freeMiB, long requiredMiB, long expectedOutageSeconds, Set<String> checks) {}

    private final ObjectMapper mapper;
    private final String publicKey;

    public FleetReleaseTrust(ObjectMapper mapper, @Value("${platform.fleet.review-public-key:}") String publicKey) {
        this.mapper = mapper;
        this.publicKey = publicKey;
    }

    public boolean configured() { return publicKey != null && !publicKey.isBlank(); }

    private <T> T signed(Signed envelope, String purpose, Class<T> type) {
        require(configured(), "FLEET_SIGNER_NOT_CONFIGURED");
        require(envelope != null && envelope.payload() != null && envelope.payload().length() <= 32768
            && envelope.signature() != null && envelope.signature().length() <= 128, "FLEET_SIGNATURE_REQUIRED");
        try {
            var verifier = Signature.getInstance("Ed25519");
            var raw = Base64.getDecoder().decode(publicKey);
            verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(raw)));
            verifier.update(("loomai.fleet.v1:" + purpose + "\n" + envelope.payload()).getBytes(StandardCharsets.UTF_8));
            if (verifier.verify(Base64.getDecoder().decode(envelope.signature()))) {
                return mapper.readerFor(type).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature())
                    .readValue(envelope.payload());
            }
        } catch (Exception rejected) {
            // Never echo signed inputs, key material or the parser error.
        }
        throw denied("FLEET_UNTRUSTED_EVIDENCE");
    }

    Manifest history(Signed envelope) { return signed(envelope, "release", Manifest.class); }

    public Manifest release(Signed envelope) {
        var m = history(envelope);
        require(m != null && m.policy() == 1 && matches(m.environment(), "staging|production")
            && matches(m.architecture(), "linux/(amd64|arm64)") && matches(m.framework(), "[0-9]+[.][0-9]+[.][0-9]+")
            && hash(m.frameworkChecksum()) && hash(m.testDigest()) && hash(m.capabilityHash())
            && matches(m.platformRevision(), "[0-9a-f]{40}") && matches(m.runtimeRevision(), "[0-9a-f]{40}")
            && matches(m.runtimeArtifact(), "dsa-[a-z0-9-]{1,64}") && m.expiresAt() > Instant.now().getEpochSecond()
            && matches(m.service(), "ai-fabric-runtime|loomai-configuration-assistant")
            && m.migrations() != null && m.predecessors() != null && !m.predecessors().isEmpty()
            && m.modes() != null && !m.modes().isEmpty()
            && image(m.api()) && image(m.console()) && image(m.runtime()) && image(m.connector()),
            "FLEET_RELEASE_INVALID");
        return m;
    }

    public void artifact(Manifest m, DeploymentSourceArtifactEntity source, String compiler) {
        require(source != null && m.runtimeArtifact().equals(source.getId()) && m.framework().equals(compiler)
            && m.service().equals(source.getServiceName()) && "RUNTIME".equals(source.getArtifactRole())
            && "DOCKER_IMAGE".equals(source.getArtifactType()) && source.getPromotedAt() != null
            && m.environment().equals(source.getPromotionChannel()) && m.runtimeRevision().equals(source.getGitCommitSha())
            && m.runtime().index().equals(source.getImageDigest())
            && m.capabilityHash().equals("sha256:" + source.getCapabilityManifestHash()), "FLEET_ARTIFACT_DRIFT");
        try {
            var capabilities = mapper.readTree(source.getCapabilityManifestJson());
            require(m.framework().equals(capabilities.path("aiFabricVersion").textValue())
                && capabilities.path("migrationIds").isArray()
                && Set.copyOf(m.migrations()).equals(Set.of(mapper.treeToValue(capabilities.get("migrationIds"), String[].class))),
                "FLEET_MIGRATIONS_CHANGED");
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            throw denied("FLEET_CAPABILITY_INVALID");
        }
    }

    public Proof proof(Signed envelope, String scope, String phase, String environment, String id, String target,
                       String release, String expectedImage, Set<String> required) {
        var p = signed(envelope, "observation", Proof.class);
        long now = Instant.now().getEpochSecond();
        require(p != null && environment.equals(p.environment()) && scope.equals(p.scopeHash())
            && phase.equals(p.phase()) && id.equals(p.deploymentId()) && target.equals(p.targetId())
            && release.equals(p.releaseId()) && expectedImage.equals(p.image()) && hash(p.checkDigest())
            && p.observedAt() <= now && now - p.observedAt() <= 300 && p.checks() != null
            && p.checks().containsAll(required), "FLEET_FRESH_PROOF_REQUIRED");
        require(p.requiredMiB() > 0 && p.freeMiB() >= p.requiredMiB() && p.expectedOutageSeconds() >= 0,
            "FLEET_CAPACITY_UNVERIFIED");
        return p;
    }

    private static boolean image(Image i) {
        return i != null && hash(i.index()) && hash(i.platform()) && hash(i.imageId());
    }
    private static boolean hash(String s) { return matches(s, "sha256:[a-f0-9]{64}"); }
    private static boolean matches(String s, String pattern) { return s != null && s.matches(pattern); }
    static void require(boolean ok, String cause) { if (!ok) throw denied(cause); }
    static ResponseStatusException denied(String code) { return new ResponseStatusException(HttpStatus.CONFLICT, code); }
}
