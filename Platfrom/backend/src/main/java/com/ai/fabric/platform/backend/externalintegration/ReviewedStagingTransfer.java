package com.ai.fabric.platform.backend.externalintegration;

import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferCodec;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.service.ConnectorPlacement;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetProfileIdentity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationContracts.*;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationPolicy.conflict;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationPolicy.identifier;

/**
 * Operator-pinned destination review for a staging move. Compiler evidence is
 * verified against the unchanged original offer first. No approval, credential,
 * release or customer permission is inherited from that offer's old target.
 */
@Component
@ConditionalOnProperty(name = "LOOMAI_REVIEWED_STAGING_TRANSFER")
public final class ReviewedStagingTransfer {
    record Slot(String originalProfileHash, Map<String, String> paths, Map<String, String> account) { }
    record Review(String reviewId, String deploymentId, String customerId, String tenantId, String offerId,
                  String originalTarget, String originalHost, String target, String targetFingerprint,
                  String host, Map<String, Slot> slots) { }

    private final Review review;
    private final CustomerOfferCodec codec;
    private final ObjectMapper mapper;

    @Value("${LOOMAI_REVIEWED_STAGING_DESK_VERSION:}")
    private String deskVersion = "";
    @Value("${LOOMAI_REVIEWED_STAGING_DESK_PLACEMENT:SEPARATE}")
    private ConnectorPlacement deskPlacement = ConnectorPlacement.SEPARATE;

    @Value("${LOOMAI_REVIEWED_STAGING_SUPPORT_RELEASE:}")
    private String supportRelease = "";
    @Value("${LOOMAI_REVIEWED_STAGING_SUPPORT_CONSUMER:}")
    private String supportConsumer = "";
    @Value("${LOOMAI_REVIEWED_STAGING_SUPPORT_CHAT_ONLY:false}")
    private boolean chatOnly;

    ReviewedStagingTransfer(@Value("${LOOMAI_REVIEWED_STAGING_TRANSFER}") String encoded,
                             @Value("${PLATFORM_PUBLIC_BASE_URL:}") String base,
                             ObjectMapper mapper, CustomerOfferCodec codec, ExternalIntegrationEndpointPolicy endpoints) {
        this.mapper = mapper;
        this.codec = codec;
        try {
            if (encoded.length() > 16384) throw invalid();
            review = mapper.readerFor(Review.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .readValue(Base64.getDecoder().decode(encoded));
            if (review == null || !identifier(review.reviewId()) || !identifier(review.customerId())
                || !identifier(review.tenantId()) || !identifier(review.deploymentId()) || !identifier(review.offerId())
                || !identifier(review.target()) || !identifier(review.originalTarget()) || review.originalTarget().equals(review.target())
                || review.targetFingerprint() == null || !review.targetFingerprint().matches("[a-f0-9]{64}")
                || !base.equals("https://" + review.host()) || base.equals("https://" + review.originalHost())
                || review.slots() == null || review.slots().isEmpty() || review.slots().size() > 2) throw invalid();
            endpoints.requireHost(review.originalHost());
            endpoints.requireHost(review.host());
            review.slots().forEach((id, slot) -> {
                if (!identifier(id) || slot == null || slot.originalProfileHash() == null
                    || !slot.originalProfileHash().matches("[a-f0-9]{64}") || slot.account() == null || slot.account().isEmpty()
                    || slot.paths() == null || slot.paths().isEmpty()) throw invalid();
                slot.paths().forEach((field, path) -> {
                    if (!identifier(field) || path == null || !path.startsWith("/api/")) throw invalid();
                    endpoints.requireUrl(base + path, Set.of(review.host()));
                });
            });
        } catch (IOException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    List<Profile> destination(DeploymentEntity deployment, DeploymentTargetProfileEntity target,
                              String offerId, List<Profile> profiles) {
        if (!applies(deployment.getId(), target.getId())) return profiles;
        if (!"staging".equals(deployment.getEnvironmentName()) || !"staging".equals(target.getEnvironmentName())
            || !target.isActive() || !review.customerId().equals(deployment.getCustomerId())
            || !review.tenantId().equals(deployment.getTenantId()) || !review.offerId().equals(offerId)
            || !review.targetFingerprint().equals(DeploymentTargetProfileIdentity.fingerprint(mapper, target))
            || profiles.size() != review.slots().size()
            || !review.slots().keySet().equals(profiles.stream().map(Profile::bindingSlotId).collect(java.util.stream.Collectors.toSet())))
            throw conflict("STAGING_TRANSFER_SCOPE_CHANGED");
        return profiles.stream().map(profile -> {
            var slot = review.slots().get(profile.bindingSlotId());
            if (!slot.originalProfileHash().equals(codec.hash(profile))
                || !profile.allowedHosts().equals(Set.of(review.originalHost()))
                || !profile.targetProfileIds().equals(Set.of(review.originalTarget()))
                || !profile.configFields().equals(profile.endpointFields())
                || !profile.endpointFields().equals(slot.paths().keySet())) throw conflict("STAGING_TRANSFER_CONTRACT_CHANGED");
            return new Profile(profile.schemaVersion(), profile.id(), profile.bindingSlotId(), profile.pluginId(),
                profile.pluginVersionId(), profile.manifestSha256(), Set.of(review.target()), profile.configFields(),
                profile.secretFields(), profile.endpointFields(), profile.accountScopeFields(), Set.of(review.host()));
        }).toList();
    }

    void requireSettings(Scope scope, Map<String, String> config, Map<String, String> account) {
        if (!applies(scope.deploymentId(), scope.targetProfileId())) return;
        var slot = review.slots().get(scope.bindingSlotId());
        if (slot == null || !slot.account().equals(account) || !slot.paths().keySet().equals(config.keySet())
            || !slot.paths().entrySet().stream().allMatch(e -> ("https://" + review.host() + e.getValue()).equals(config.get(e.getKey()))))
            throw conflict("STAGING_TRANSFER_ENDPOINT_CHANGED");
    }

    void requireIndependent(ReviewedEndpointMigration migration) {
        if (migration != null && applies(migration.deploymentId(), migration.targetProfileId()))
            throw conflict("STAGING_TRANSFER_CONFLICTING_REVIEW");
    }

    boolean applies(String deploymentId, String targetId) {
        return review.deploymentId().equals(deploymentId) && review.target().equals(targetId);
    }

    /** A retired staging Desk cannot be replaced by an arbitrary endpoint or the production Desk. */
    public boolean chatOnly(DeploymentEntity brain, DeploymentTargetProfileEntity target) {
        if (!chatOnly || !applies(brain.getId(), target.getId())) return false;
        if (supportConsumer.isBlank() || supportRelease.isBlank() || deskVersion.isBlank()
            || !"staging".equals(brain.getEnvironmentName()) || !"staging".equals(target.getEnvironmentName())
            || !target.isActive() || !review.customerId().equals(brain.getCustomerId())
            || !review.tenantId().equals(brain.getTenantId())
            || !review.targetFingerprint().equals(DeploymentTargetProfileIdentity.fingerprint(mapper, target))) {
            throw conflict("STAGING_SUPPORT_ROUTE_CHANGED");
        }
        return true;
    }

    /** Desk uses a restricted HTTPS edge. Neither private service has a public domain. */
    public String privateDeskOrigin(DeploymentEntity deployment, DeploymentTargetProfileEntity target,
                                    String versionId, boolean hasPrivateNetwork, boolean hasPublicDomain) {
        return privateDeskOrigin(deployment, target, versionId, hasPrivateNetwork, hasPublicDomain,
            ConnectorPlacement.SEPARATE);
    }

    public String privateDeskOrigin(DeploymentEntity deployment, DeploymentTargetProfileEntity target,
                                    String versionId, boolean hasPrivateNetwork, boolean hasPublicDomain,
                                    ConnectorPlacement placement) {
        if (deskVersion.isBlank() || !applies(deployment.getId(), target.getId())) return null;
        if (placement != deskPlacement || !deskVersion.equals(versionId) || !hasPrivateNetwork || hasPublicDomain
            || !"staging".equals(deployment.getEnvironmentName()) || !"staging".equals(target.getEnvironmentName())
            || !target.isActive() || !review.customerId().equals(deployment.getCustomerId())
            || !review.tenantId().equals(deployment.getTenantId())
            || !review.targetFingerprint().equals(DeploymentTargetProfileIdentity.fingerprint(mapper, target))) {
            throw conflict("STAGING_DESK_ROUTE_CHANGED");
        }
        return "https://" + review.host();
    }

    /** A private TLS listener, never an operator-supplied or customer-supplied URL. */
    public static final String SUPPORT_TLS = "https://support-runtime.staging.internal:8443";

    public String workspaceOrigin(DeploymentEntity projection, DeploymentTargetProfileEntity target,
                                  String version, String release, String consumer) {
        String runtime = projection.getRuntimeBaseUrl();
        if (supportRelease.isBlank() || !applies(projection.getId(), target.getId())) return runtime;
        if (deskVersion.isBlank() || supportConsumer.isBlank() || !supportConsumer.equals(consumer)
            || !supportRelease.equals(release) || !("https://" + review.host()).equals(
                ticketOrigin(projection, target, version, runtime))) {
            throw conflict("STAGING_SUPPORT_ROUTE_CHANGED");
        }
        return SUPPORT_TLS;
    }

    /** Resolve only the approved successor of a disabled staging destination, never a caller-selected release. */
    public String replacement(String brain, String customer, String consumer, String previous, String target) {
        if (supportRelease.isBlank()) return null;
        if (deskVersion.isBlank() || !applies(brain, target) || !review.customerId().equals(customer)
            || supportConsumer.isBlank() || !supportConsumer.equals(consumer)
            || !review.originalTarget().equals(previous)) throw conflict("STAGING_SUPPORT_ROUTE_CHANGED");
        return supportRelease;
    }

    /** Only for Desk registration. Console uses a separate private route. */
    public String ticketOrigin(DeploymentEntity deployment, DeploymentTargetProfileEntity target,
                               String version, String runtime) {
        if (deskVersion.isBlank() || !applies(deployment.getId(), target.getId())) return runtime;
        String runtimeOrigin = "http://loomai-runtime-" + deployment.getId() + ":8097";
        String connectorOrigin = deskPlacement == ConnectorPlacement.EMBEDDED ? runtimeOrigin
            : "http://loomai-connector-" + deployment.getId() + ":8082";
        boolean exact = runtimeOrigin.equals(runtime) && connectorOrigin.equals(deployment.getConnectorBaseUrl());
        return privateDeskOrigin(deployment, target, version, exact, false, deskPlacement);
    }

    private static IllegalStateException invalid() {
        return new IllegalStateException("STAGING_TRANSFER_REVIEW_INVALID");
    }
}
