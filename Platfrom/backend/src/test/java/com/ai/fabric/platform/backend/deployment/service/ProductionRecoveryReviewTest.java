package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview.Pin;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview.Review;
import com.ai.fabric.platform.backend.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductionRecoveryReviewTest {
    private static final String HASH = "a".repeat(64);
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentReleaseRepository releases = mock(DeploymentReleaseRepository.class);
    private final DeploymentTargetProfileRepository targets = mock(DeploymentTargetProfileRepository.class);
    private final DeploymentRuntimeAuthorityService authorities = mock(DeploymentRuntimeAuthorityService.class);
    private final DeploymentSourceArtifactService images = mock(DeploymentSourceArtifactService.class);
    private final CoolifyTargetProfileResolver coolify = mock(CoolifyTargetProfileResolver.class);
    private final DeploymentTargetProfileEntity to = target("new");
    private final DeploymentTargetProfileEntity from = target("old");
    private final DeploymentEntity brain = new DeploymentEntity();
    private final DeploymentVersionEntity version = new DeploymentVersionEntity();
    private final DeploymentReleaseEntity source = new DeploymentReleaseEntity();
    private final DeploymentSourceArtifactEntity image = new DeploymentSourceArtifactEntity();
    private final Pin pin = new Pin("brain","owner","tenant","old","release","version",
        HASH,HASH,"artifact","sha256:"+HASH,"1.0.0","runtime");
    private final long expiry = Instant.now().getEpochSecond()+300;
    private final String fingerprint = ProductionRecoveryReview.placementHash(mapper,to);

    private static DeploymentTargetProfileEntity target(String id) {
        var t = new DeploymentTargetProfileEntity();
        t.setId(id); t.setProviderType(DeploymentProviderType.COOLIFY); t.setEnvironmentName("production");
        t.setSourceStrategy("IMAGE_SOURCE"); t.setCredentialRefId("managed");
        t.setProviderConfigJson("{}"); t.setResourceDefaultsJson("{}"); t.setNetworkPolicyJson("{}");
        t.setPlatformServicesAllowed(false); t.setActive(true);
        return t;
    }

    private ProductionRecoveryReview review(String armed,long until) throws Exception {
        String encoded = Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(
            new Review("new",fingerprint,until,armed,List.of(pin))));
        return new ProductionRecoveryReview(encoded,mapper,mock(DeploymentRepository.class),releases,
            mock(DeploymentVersionRepository.class),targets,mock(DeploymentAccessService.class),images,authorities,coolify);
    }

    @BeforeEach void setup() {
        brain.setId("brain"); brain.setCustomerId("owner"); brain.setTenantId("tenant");
        brain.setActiveVersionId("version"); brain.setStatus("ACTIVE");
        version.setId("version"); version.setStatus("PUBLISHED"); version.setDeploymentId("brain");
        version.setConfigHash(HASH); version.setAiFabricFrameworkVersion("1.0.0");
        source.setId("release"); source.setDeploymentVersionId("version"); source.setDeploymentId("brain");
        source.setTargetProfileId("old"); source.setRuntimeAuthorityFingerprint(HASH);
        source.setStatus("APPLIED_VERIFIED"); source.setProvisioningStatus("ACTIVE");
        source.setAppliedAt(Instant.now()); source.setSourceArtifactId("artifact");
        source.setVerificationRunId("run"); source.setVerificationStatus("PASSED");
        image.setImageDigest(pin.image()); image.setPromotionChannel("production"); image.setPromotedAt(Instant.now());
        when(images.require("artifact")).thenReturn(image);
        when(targets.findById("old")).thenReturn(Optional.of(from));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain","old")).thenReturn(List.of(source));
    }

    @Test void rejectsAmbiguityAndSeparateAuthoringFlow() {
        var authoring = new Pin("author","owner","tenant","old","author-release","version",
            HASH,HASH,"artifact",pin.image(),"1.0.0","authoring");
        for (var invalid:List.of(new Review("new",fingerprint,expiry,null,List.of(pin,pin)),
                new Review("new",fingerprint,expiry,"author-release",List.of(pin,authoring)),
                new Review("new",fingerprint,expiry,"unknown",List.of(pin)))) {
            assertThatThrownBy(() -> ProductionRecoveryReview.validate(invalid)).isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test void onlyTheExactArmedPairCanStart() throws Exception {
        var r = review("release",expiry);
        assertThat(r.armed("brain","release")).isTrue();
        assertThat(r.armed("brain","other")).isFalse();
        assertThat(r.armed("other","release")).isFalse();
        assertThat(review("release",1).armed("brain","release")).isFalse();
        assertThat(review(null,expiry).armed("brain","release")).isFalse();
        to.setActive(false);
        assertThatThrownBy(() -> r.requireApply(brain,source,version,to)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(coolify,authorities);
    }

    @Test void requiresAdminAndFrozenAuthorityIncludingForInspection() throws Exception {
        var r = review(null,expiry);
        assertThatThrownBy(() -> r.verify(brain,source,version,from,to)).isInstanceOf(ResponseStatusException.class);
        try (var context = mockStatic(PlatformSecurityContext.class)) {
            context.when(PlatformSecurityContext::currentPrincipal).thenReturn(
                new PlatformPrincipal("operator",PlatformRole.PLATFORM_ADMIN,"Operator","test"));
            to.setActive(false);
            r.verify(brain,source,version,from,to);
            verify(authorities).requireReleaseUnchangedForRead(brain,version,source);
            assertThatThrownBy(() -> r.requireApply(brain,source,version,to)).isInstanceOf(ResponseStatusException.class);
            verifyNoInteractions(coolify);
        }
    }

    @Test void rejectsChangedOwnershipSourceAuthorityImageAndDestination() throws Exception {
        var r = review("release",expiry);
        try (var context = mockStatic(PlatformSecurityContext.class)) {
            context.when(PlatformSecurityContext::currentPrincipal).thenReturn(
                new PlatformPrincipal("operator",PlatformRole.PLATFORM_ADMIN,"Operator","test"));
            Runnable reject = () -> assertThatThrownBy(() -> r.requireApply(brain,source,version,to))
                .isInstanceOf(ResponseStatusException.class);
            brain.setCustomerId("other"); reject.run(); brain.setCustomerId(pin.customer());
            source.setTargetProfileId("other"); reject.run(); source.setTargetProfileId(pin.source());
            source.setRuntimeAuthorityFingerprint("new"); reject.run(); source.setRuntimeAuthorityFingerprint(HASH);
            image.setImageDigest("new"); reject.run(); image.setImageDigest(pin.image());
            to.setPlatformServicesAllowed(true); reject.run(); to.setPlatformServicesAllowed(false);
            to.setProviderConfigJson("{\"other\":true}"); reject.run(); to.setProviderConfigJson("{}");
            brain.restrictToStaging(); reject.run();
            verifyNoInteractions(coolify,authorities);
        }
    }
}
