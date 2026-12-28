package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.audit.entity.PlatformAuditEventEntity;
import com.ai.fabric.platform.backend.audit.repository.PlatformAuditEventRepository;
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
    private final PlatformAuditEventRepository events = mock(PlatformAuditEventRepository.class);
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
            mock(DeploymentVersionRepository.class),targets,mock(DeploymentAccessService.class),images,authorities,coolify,events);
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
        image.setCapabilityManifestJson("{\"aiFabricVersion\":\"1.0.0\"}");
        when(images.require("artifact")).thenReturn(image);
        when(targets.findById("old")).thenReturn(Optional.of(from));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain","old")).thenReturn(List.of(source));
    }

    @Test void onlyAnExpiredDisarmedReviewCanContinueAnInstalledFleetPlacement() throws Exception {
        var embedded = mock(FleetEmbeddedContinuation.class);
        when(embedded.installed("brain","new","current")).thenReturn(true);
        for (var blocked : List.of(review(null,expiry), review("release",1))) {
            org.springframework.test.util.ReflectionTestUtils.setField(blocked,"embedded",embedded);
            assertThat(blocked.fleetCandidate("brain","current")).isFalse();
        }
        var complete = review(null,1);
        org.springframework.test.util.ReflectionTestUtils.setField(complete,"embedded",embedded);
        assertThat(complete.fleetCandidate("brain","current")).isTrue();
        assertThat(complete.fleetCandidate("brain","another")).isFalse();
        assertThat(complete.fleetCandidate("another","current")).isFalse();
        image.setServiceName("ai-fabric-runtime");
        image.setArtifactRole("RUNTIME");
        Runnable check = () -> complete.requireFleet(brain,to,"current","artifact",pin.image(),"1.0.1");
        check.run();
        var item = mock(FleetLedger.Item.class);
        when(item.sourceRelease()).thenReturn("old");
        when(item.newRelease()).thenReturn("current");
        var manifest = mock(FleetReleaseTrust.Manifest.class);
        when(manifest.runtimeArtifact()).thenReturn("artifact");
        when(manifest.runtime()).thenReturn(new FleetReleaseTrust.Image(pin.image(),null,null));
        complete.requireFleet(brain,to,new FleetLedger.Handover(item,manifest,true));
        assertThatThrownBy(() -> complete.requireFleet(brain,to,new FleetLedger.Handover(item,manifest,false)))
            .isInstanceOf(ResponseStatusException.class);
        when(item.newRelease()).thenReturn("other");
        assertThatThrownBy(() -> complete.requireFleet(brain,to,new FleetLedger.Handover(item,manifest,true)))
            .isInstanceOf(ResponseStatusException.class);
        brain.setCustomerId("another");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        brain.setCustomerId("owner");
        to.setPlatformServicesAllowed(true);
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
    }

    @Test void retainedImageRequiresAnExactReceiptAndCurrentPinsAtDispatch() throws Exception {
        var r = review("release",expiry);
        var next = new DeploymentReleaseEntity();
        next.setId("next"); next.setDeploymentId("brain"); next.setDeploymentVersionId("version");
        next.setTargetProfileId("new"); next.setSourceArtifactId("artifact");
        Runnable reject = () -> assertThatThrownBy(() -> r.requireDispatch(brain,version,next,to))
            .isInstanceOf(ResponseStatusException.class);
        reject.run();
        var receipt = new PlatformAuditEventEntity();
        when(events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc(
            "DEPLOYMENT_RELEASE","next","SMART_BRAIN_REBUILD_REQUESTED")).thenReturn(Optional.of(receipt));
        receipt.setDetailsJson("{}"); reject.run();
        receipt.setDetailsJson("{\"deploymentId\":\"brain\",\"sourceRelease\":\"release\",\"target\":\"new\"}");
        assertThat(r.requireDispatch(brain,version,next,to).framework()).isEqualTo("1.0.0");
        assertThatThrownBy(() -> review(null,expiry).requireDispatch(brain,version,next,to))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> review("release",1).requireDispatch(brain,version,next,to))
            .isInstanceOf(ResponseStatusException.class);
        next.setTargetProfileId("elsewhere"); reject.run(); next.setTargetProfileId("new");
        next.setSourceArtifactId("different"); reject.run(); next.setSourceArtifactId("artifact");
        version.setConfigHash("different"); reject.run(); version.setConfigHash(HASH);
        source.setRuntimeAuthorityFingerprint("rotated"); reject.run(); source.setRuntimeAuthorityFingerprint(HASH);
        image.setCapabilityManifestJson("{\"aiFabricVersion\":\"1.0.1\"}"); reject.run();
        image.setCapabilityManifestJson("invalid"); reject.run();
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

    @Test void documentImageMustMatchReviewAndReaderEvenAtDispatch() throws Exception {
        var docs = new Pin("brain","owner","tenant","old","release","version",
            HASH,HASH,"artifact",pin.image(),"1.0.0","documents");
        var patch = new ProductionRecoveryReview.DocumentImage("release","patched","sha256:"+"b".repeat(64),HASH,
            "reader","rel-12345678","c".repeat(64));
        assertThatThrownBy(() -> ProductionRecoveryReview.validate(
            new Review("new",fingerprint,expiry,"release",List.of(pin),patch))).isInstanceOf(ResponseStatusException.class);
        var plan = new Review("new",fingerprint,expiry,"release",List.of(docs),patch);
        var r = new ProductionRecoveryReview(Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(plan)),
            mapper,mock(DeploymentRepository.class),releases,mock(DeploymentVersionRepository.class),targets,
            mock(DeploymentAccessService.class),images,authorities,coolify,events);
        image.setImageRepository("repo"); image.setCapabilityManifestHash(HASH);
        var updated = new DeploymentSourceArtifactEntity();
        updated.setServiceName("document-recovery-runtime"); updated.setImageRepository("repo");
        updated.setImageDigest(patch.digest()); updated.setPromotionChannel("production"); updated.setPromotedAt(Instant.now());
        updated.setCapabilityManifestHash(HASH); updated.setCapabilityManifestJson(image.getCapabilityManifestJson());
        when(images.require("patched")).thenReturn(updated);
        var next = new DeploymentReleaseEntity();
        next.setId(patch.replacement()); next.setDeploymentId("brain"); next.setDeploymentVersionId("version");
        next.setTargetProfileId("new"); next.setSourceArtifactId("patched");
        next.setDocumentBindingSnapshotJson("{\"resourceHandleId\":\"reader\"}");
        var receipt = new PlatformAuditEventEntity();
        when(events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc(
            "DEPLOYMENT_RELEASE",patch.replacement(),"SMART_BRAIN_REBUILD_REQUESTED")).thenReturn(Optional.of(receipt));
        var body = mapper.createObjectNode().put("deploymentId","brain").put("sourceRelease","release")
            .put("target","new").put("binding","reader").put("artifact","patched").put("image",patch.digest());
        Runnable reject = () -> assertThatThrownBy(() -> r.requireDispatch(brain,version,next,to))
            .isInstanceOf(ResponseStatusException.class);
        receipt.setDetailsJson(body.toString()); reject.run();
        receipt.setDetailsJson(body.put("inventory",HASH).toString()); reject.run();
        receipt.setDetailsJson(body.put("manifest",HASH).toString()); reject.run();
        receipt.setDetailsJson(body.put("manifest",patch.manifest()).toString());
        assertThat(r.requireDispatch(brain,version,next,to).framework()).isEqualTo("1.0.0");
        updated.setId(patch.artifact());
        assertThat(r.requirePublication(next, updated)).isEqualTo(patch);
        next.setId("rel-00000000");
        assertThatThrownBy(() -> r.requirePublication(next, updated)).isInstanceOf(ResponseStatusException.class);
        next.setId(patch.replacement());
        next.setSourceArtifactId("artifact"); reject.run(); next.setSourceArtifactId("patched");
        updated.setImageDigest(pin.image()); reject.run(); updated.setImageDigest(patch.digest());
        updated.setPromotionChannel("staging"); reject.run(); updated.setPromotionChannel("production");
        updated.setServiceName("ai-fabric-runtime"); reject.run(); updated.setServiceName("document-recovery-runtime");
        updated.setCapabilityManifestJson("{}"); reject.run(); updated.setCapabilityManifestJson(image.getCapabilityManifestJson());
        next.setDocumentBindingSnapshotJson("{\"resourceHandleId\":\"other\"}"); reject.run();
    }

    @Test void recoveredUpgradeNeedsIndependentWindowAndVerifiedOwnerImageAndReceipt() throws Exception {
        String newImage="sha256:"+"b".repeat(64);
        var w = new ProductionRecoveryReview.FleetWindow("release","rel-12345678",HASH,"dsa-next",newImage,"1.1.0");
        var candidate=new Review("new",fingerprint,expiry,null,List.of(pin),null,w);
        var versions=mock(DeploymentVersionRepository.class);
        when(versions.findById("version")).thenReturn(Optional.of(version));
        when(releases.findById("release")).thenReturn(Optional.of(source));
        var prior=new DeploymentReleaseEntity();
        prior.setId(w.recovered());prior.setTargetProfileId("new");prior.setDeploymentId("brain");
        prior.setStatus("APPLIED_VERIFIED");prior.setProvisioningStatus("ACTIVE");prior.setVerificationStatus("PASSED");
        prior.setVerificationRunId("check");prior.setAppliedAt(Instant.now());prior.setDeploymentVersionId("version");
        prior.setSourceArtifactId("artifact");prior.setRuntimeAuthorityFingerprint(HASH);
        when(releases.findById(w.recovered())).thenReturn(Optional.of(prior));
        var next=new DeploymentSourceArtifactEntity();
        next.setImageDigest(newImage);next.setPromotionChannel("production");next.setPromotedAt(Instant.now());
        next.setServiceName("ai-fabric-runtime");
        when(images.require(w.artifact())).thenReturn(next);
        var r=new ProductionRecoveryReview(Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(candidate)),
            mapper,mock(DeploymentRepository.class),releases,versions,targets,mock(DeploymentAccessService.class),
            images,authorities,coolify,events);
        assertThat(r.fleetCandidate("brain",w.recovered())).isTrue();
        assertThat(r.fleetCandidate("other",w.recovered())).isFalse();
        assertThat(r.fleetCandidate("brain","release")).isFalse();
        assertThat(r.armed("brain","release")).isFalse();
        assertThatThrownBy(()->ProductionRecoveryReview.validate(
            new Review("new",fingerprint,expiry,"release",List.of(pin),null,w))).isInstanceOf(ResponseStatusException.class);
        Runnable allow=()->r.requireFleet(brain,to,w.recovered(),w.artifact(),newImage,w.framework());
        Runnable reject=()->assertThatThrownBy(allow::run).isInstanceOf(ResponseStatusException.class);
        reject.run();
        var receipt=new PlatformAuditEventEntity();
        receipt.setDetailsJson("{\"deploymentId\":\"brain\",\"sourceRelease\":\"release\",\"target\":\"new\"}");
        when(events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc("DEPLOYMENT_RELEASE",
            w.recovered(),"SMART_BRAIN_REBUILD_REQUESTED")).thenReturn(Optional.of(receipt));
        from.setActive(false);
        allow.run();
        prior.setRuntimeAuthorityFingerprint("changed");reject.run();prior.setRuntimeAuthorityFingerprint(HASH);
        prior.setVerificationStatus("SKIPPED");reject.run();prior.setVerificationStatus("PASSED");
        brain.setCustomerId("other");reject.run();brain.setCustomerId("owner");
        next.setImageDigest(pin.image());reject.run();next.setImageDigest(newImage);
        to.setResourceDefaultsJson("{\"role\":\"other\"}");reject.run();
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
