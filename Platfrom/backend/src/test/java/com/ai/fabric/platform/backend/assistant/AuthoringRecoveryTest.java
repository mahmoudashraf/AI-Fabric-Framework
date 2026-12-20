package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.deployment.service.CoolifyApplicationSummary;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileConfig;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.CoolifyConnection;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileResolver;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview;
import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import org.springframework.jdbc.core.JdbcTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AuthoringRecoveryTest {
    @Test void privateWorkerMustSignTheActualReleaseAndFreshChallenge() {
        String app="a".repeat(24), key="ac".repeat(32), image="sha256:"+"b".repeat(64);
        var proof = java.util.HexFormat.of().parseHex("7521ca4afd42c452490c857a0a9d1c4d4c58e783d06b2ffb3203faac0d2108f1");
        var nonce = new byte[32];
        for (int i=0;i<nonce.length;i++) nonce[i]=(byte)i;
        AuthoringWorkerReceipt.verify(key,app,image,"rel-00ab1234",nonce,proof);
        assertThatThrownBy(() -> AuthoringWorkerReceipt.verify(key,app,image,"rel-00ab1235",nonce,proof))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> AuthoringWorkerReceipt.verify(key,app,image,"rel-00ab1234",nonce,new byte[31]))
            .isInstanceOf(ResponseStatusException.class);
        nonce[0]++;
        assertThatThrownBy(() -> AuthoringWorkerReceipt.verify(key,app,image,"rel-00ab1234",nonce,proof))
            .isInstanceOf(ResponseStatusException.class);
    }
    @Test void adoptionRequiresOneExplicitlyRetiredDedicatedHandleOnTheSameVerifiedRelease() {
        var old = new DeploymentProviderResourceHandleEntity();
        var source = new DeploymentReleaseEntity();
        var target = new DeploymentTargetProfileEntity();
        var controller = com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType.COOLIFY;
        var handle = "asst-" + java.util.UUID.randomUUID();
        var url = "http://private:8097";
        target.setId(AuthoringRecovery.TARGET);
        target.setProviderType(controller);
        target.setEnvironmentName("production");
        target.setActive(true);
        source.setProviderResourceHandleId(handle);
        source.setId(pin.release());
        source.setTargetProfileId(target.getId());
        source.setDeploymentId(AuthoringRecovery.BRAIN);
        source.setStatus("APPLIED_VERIFIED");
        source.setVerificationStatus("PASSED");
        old.setId(handle);
        old.setTargetProfileId(target.getId());
        old.setDeploymentId(source.getDeploymentId());
        old.setReleaseId(source.getId());
        old.setProviderType(controller);
        old.setResourceKind(com.ai.fabric.platform.backend.deployment.model.PreservedExternalBindingKinds.MANAGED_ASSISTANT);
        old.setFqdn(url);
        old.setProviderResourceUuid("previous");
        old.setStatus("ACTIVE");
        var one = java.util.List.of(old);
        Runnable check = () -> AuthoringStandbyAdoption.checkPrior(handle,target,source,one,"replacement",url);
        check.run();
        assertThatThrownBy(() -> AuthoringStandbyAdoption.checkPrior("",target,source,one,"replacement",url))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> AuthoringStandbyAdoption.checkPrior(handle,target,source,one,"previous",url))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> AuthoringStandbyAdoption.checkPrior(handle,target,source,java.util.List.of(old,old),"replacement",url))
            .isInstanceOf(ResponseStatusException.class);
        target.setPlatformServicesAllowed(true);
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        target.setPlatformServicesAllowed(false);
        old.setDeploymentId("other-owner");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        old.setDeploymentId(source.getDeploymentId());
        source.setVerificationStatus("FAILED");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        source.setVerificationStatus("PASSED");
        old.setStatus("SUPERSEDED");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        old.setStatus("ACTIVE");
        assertReplacement(target,source,old,url);
    }

    private void assertReplacement(DeploymentTargetProfileEntity target, DeploymentReleaseEntity release,
                                   DeploymentProviderResourceHandleEntity old, String url) {
        var jdbc = mock(JdbcTemplate.class);
        var handles = mock(DeploymentProviderResourceHandleRepository.class);
        var targets = mock(DeploymentTargetProfileRepository.class);
        var releases = mock(DeploymentReleaseRepository.class);
        var brains = mock(DeploymentRepository.class);
        var connections = mock(CoolifyTargetProfileResolver.class);
        var audit = mock(PlatformAuditService.class);
        var reviews = mock(ProductionRecoveryReview.class);
        var runtime = mock(ManagedAssistantRuntime.class);
        var brain = new DeploymentEntity();
        brain.setActiveVersionId("v1");
        release.setDeploymentVersionId("v1");
        release.setProvisioningDetailsJson(mapper.createObjectNode().put("providerResourceHandleId",old.getId())
            .put("applicationId","previous").put("softwareOnly",true).toString());
        old.setMetadataJson("{\"infrastructureOwned\":false,\"budget\":{\"storeUuid\":\"previous-store\"}}");
        var worker = new DeploymentTargetProfileEntity();
        worker.setId("new-worker");
        worker.setActive(true);
        worker.setCredentialRefId("new-ref");
        worker.setEnvironmentName("production");
        worker.setResourceDefaultsJson("{}");
        when(brains.findByIdForUpdate(AuthoringRecovery.BRAIN)).thenReturn(java.util.Optional.of(brain));
        when(releases.findByIdForUpdate(pin.release())).thenReturn(java.util.Optional.of(release));
        when(targets.findById(target.getId())).thenReturn(java.util.Optional.of(target));
        when(targets.findById(worker.getId())).thenReturn(java.util.Optional.of(worker));
        when(reviews.inspect(AuthoringRecovery.BRAIN,pin.release())).thenReturn(
            new ProductionRecoveryReview.Result(pin.release(),"f",worker.getId(),"authoring",false));
        when(handles.findByTargetProfileIdOrderByUpdatedAtDesc(target.getId())).thenReturn(java.util.List.of(old));
        when(connections.requireConnection(worker)).thenReturn(new CoolifyConnection(null,null,mock(CoolifyTargetProfileConfig.class)));
        var adoption = new AuthoringStandbyAdoption(old.getId(),jdbc,handles,targets,brains,releases,connections,audit,mapper,
            null,null,null);
        var budget = mapper.createObjectNode().put("storeUuid",pin.store());
        assertThatThrownBy(() -> adoption.commit(pin,worker.getId(),url,budget,runtime,reviews,null))
            .isInstanceOf(ResponseStatusException.class);
        verify(handles,never()).saveAndFlush(any());
        assertThat(old.getStatus()).isEqualTo("ACTIVE");
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(target.getId()),eq(AuthoringRecovery.BRAIN),
            eq(AuthoringRecovery.BRAIN),eq(pin.release()))).thenReturn(true);
        var proof = adoption.commit(pin,worker.getId(),url,budget,runtime,reviews,null);
        assertThat(proof.get("state")).isEqualTo("AUTHORING_REPLACEMENT_BOUND");
        assertThat(target.getCredentialRefId()).isEqualTo("new-ref");
        assertThat(old.getStatus()).isEqualTo("SUPERSEDED");
        assertThat(release.getProviderResourceHandleId()).isNotEqualTo(old.getId());
        verify(handles).saveAndFlush(argThat(h -> h.getId().equals(release.getProviderResourceHandleId())
            && h.getProviderResourceUuid().equals(pin.app()) && h.getMetadataJson().contains(pin.workflow())));
        verify(runtime).requireInstalled(brain,release);
    }

    @Test void onlyTheSelectedOperatorSessionCanPreviewAndItCannotWriteOrSilentlyFailOver() {
        var route = new AuthoringPreviewRoute();
        var now = Instant.now();
        var session = new AuthoringSessionEntity();
        session.actorId = "operator"; session.id = "cas-123"; session.status = "IDLE";
        session.resourceKind = "DEPLOYMENT_DRAFT"; session.task = "BEHAVIOUR";
        session.expiresAt = now.plusSeconds(3600);
        var binding = new AuthoringBrainBindingService.Binding(AuthoringRecovery.BRAIN, "release",
            "http://current:8097", "profile", "specialist", "hash", 1, 1, java.util.List.of());
        assertThatThrownBy(() -> route.select(session,"other","release","hash",now))
            .isInstanceOf(ResponseStatusException.class);
        route.select(session,"operator","release","hash",now);
        assertThat(route.destination(binding,"cas-unrelated","/messages",null,now).getHost()).isEqualTo("current");
        var request = mapper.createObjectNode();
        var work = request.putObject("configurationWork").put("sessionId",session.id);
        assertThatThrownBy(() -> route.destination(binding,session.id,"/messages",request,now))
            .isInstanceOf(ResponseStatusException.class);
        work.put("previewOnly",false);
        assertThatThrownBy(() -> route.destination(binding,session.id,"/messages",request,now))
            .isInstanceOf(ResponseStatusException.class);
        work.put("previewOnly",true);
        assertThat(route.destination(binding,session.id,"/messages",request,now).getPort()).isEqualTo(18097);
        assertThatThrownBy(() -> route.destination(binding,session.id,"/messages",request,now.plusSeconds(900)))
            .isInstanceOf(ResponseStatusException.class);
        work.put("sessionId","other");
        assertThatThrownBy(() -> route.destination(binding,session.id,"/messages",request,now))
            .isInstanceOf(ResponseStatusException.class);
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final AuthoringRecovery.Pin pin = new AuthoringRecovery.Pin(AuthoringRecovery.TARGET, "rel-01", "app",
        "sha256:workflow", "store", "receipt", "gpt-5.4-mini", 100, "private", "protected");

    @Test void previewIsBoundToOneUnpromotedBuildAndCannotPrepareOrAdopt() {
        var original = new DeploymentSourceArtifactEntity();
        var candidate = new DeploymentSourceArtifactEntity();
        for (var artifact : java.util.List.of(original, candidate)) {
            artifact.setArtifactRole("RUNTIME");
            artifact.setArtifactType("DOCKER_IMAGE");
            artifact.setServiceName("ai-fabric-runtime");
            artifact.setImageRepository("registry/runtime");
            artifact.setCapabilityManifestHash("a".repeat(64));
            artifact.setCapabilityManifestJson("{\"aiFabricVersion\":\"0.8.72\"}");
        }
        original.setId("old");
        original.setImageDigest("sha256:"+"a".repeat(64));
        candidate.setId("new");
        candidate.setImageTag("b".repeat(40));
        candidate.setGitCommitSha(candidate.getImageTag());
        candidate.setImageDigest("sha256:"+"b".repeat(64));
        candidate.setBuildRunId("987654");
        var image = new AuthoringRecovery.PreviewImage(pin.release(), pin.app(), "worker",
            original.getImageDigest(), candidate.getId(), candidate.getImageDigest(),
            candidate.getGitCommitSha(), candidate.getBuildRunId());
        image.check(pin,"worker",true,original,candidate);
        assertThatThrownBy(() -> image.check(pin,"worker",false,original,candidate))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> image.check(pin,"other",true,original,candidate))
            .isInstanceOf(ResponseStatusException.class);
        for (var change : java.util.List.<java.util.function.Consumer<DeploymentSourceArtifactEntity>>of(
                a -> a.setId("unreviewed"), a -> a.setArtifactRole("CONNECTOR"),
                a -> a.setPromotionChannel("production"), a -> a.setImageRepository("other"),
                a -> a.setImageDigest(original.getImageDigest()), a -> a.setGitCommitSha("c".repeat(40)),
                a -> a.setBuildRunId("11"), a -> a.setCapabilityManifestHash("e".repeat(64)),
                a -> a.setCapabilityManifestJson("{}"))) {
            var altered = new DeploymentSourceArtifactEntity();
            org.springframework.beans.BeanUtils.copyProperties(candidate, altered);
            change.accept(altered);
            assertThatThrownBy(() -> image.check(pin,"worker",true,original,altered))
                .isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test void verifiesExactPrivateWorkerImageAndNoOtherExposure() {
        var raw = mapper.createObjectNode().put("ports_exposes","8097").put("build_pack","dockerimage")
            .put("additional_servers_count",0).put("additional_networks_count",0);
        raw.putObject("destination").put("uuid","dest").putObject("server").put("uuid","worker");
        var target = mock(CoolifyTargetProfileConfig.class);
        when(target.serverUuid()).thenReturn("worker");
        when(target.destinationUuid()).thenReturn("dest");
        var app = new CoolifyApplicationSummary("app", AuthoringRecovery.APP_NAME,null,"running:healthy",
            "runtime","sha256-image",raw);
        AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:image");
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("other",app,target,"runtime","sha256:image"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:changed"))
            .isInstanceOf(ResponseStatusException.class);
        raw.put("ports_mappings","8097:8097");
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:image"))
            .isInstanceOf(ResponseStatusException.class);
        raw.remove("ports_mappings");
        when(target.serverUuid()).thenReturn("different");
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:image"))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void aPreviewAloneCannotApproveAnotherReleaseOrExtendItsLimits() {
        var image = new AuthoringRecovery.PreviewImage(pin.release(),pin.app(),"worker","old","artifact","new","revision","build");
        var review = new AuthoringRecovery.ReleaseApproval(image,"rel-cafe0123",400,20,12000,100,500);
        var now = Instant.ofEpochSecond(300);
        var budget = mapper.createObjectNode().put("effectiveExpiresAt",Instant.ofEpochSecond(500).toString());
        budget.putObject("effectiveLimits").put("chatAttempts",20).put("totalTokens",12000).put("costNanoUsd",100);
        review.check(image,review.release(),budget,now);
        assertThatThrownBy(()->review.check(null,review.release(),budget,now)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->review.check(image,pin.release(),budget,now)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->review.check(image,review.release(),budget,Instant.ofEpochSecond(400)))
            .isInstanceOf(ResponseStatusException.class);
        for(String name:java.util.List.of("chatAttempts","totalTokens","costNanoUsd")) {
            var changed=budget.deepCopy();
            ((ObjectNode)changed.get("effectiveLimits")).put(name,99999);
            assertThatThrownBy(()->review.check(image,review.release(),changed,now)).isInstanceOf(ResponseStatusException.class);
        }
        budget.put("effectiveExpiresAt",Instant.ofEpochSecond(501).toString());
        assertThatThrownBy(()->review.check(image,review.release(),budget,now)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void softwareReplacementFreezesItsOwnSnapshotWithoutModifyingSource() {
        var authority=mock(com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService.class);
        var candidates=mock(com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthoritySnapshotRepository.class);
        var repo=mock(DeploymentReleaseRepository.class);
        var adoption=new AuthoringStandbyAdoption("old",null,null,null,null,repo,null,null,mapper,authority,candidates,null);
        var source=new DeploymentReleaseEntity();
        source.setId(pin.release()); source.setDeploymentVersionId("v"); source.setSourceArtifactId("original");
        source.setRuntimeAuthorityFingerprint("fingerprint"); source.setRuntimeAuthoritySnapshotId("oldSnapshot");
        var image = new AuthoringRecovery.PreviewImage(pin.release(),pin.app(),"worker","old","artifact","new","revision","build");
        var review = new AuthoringRecovery.ReleaseApproval(image,"rel-cafe0123",400,20,12000,100,500);
        assertThatThrownBy(()->adoption.prepareSoftwareRelease(source,review,Instant.now())).isInstanceOf(ResponseStatusException.class);
        verify(repo,never()).saveAndFlush(any());
        var candidate=new com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthoritySnapshotEntity();
        candidate.setId("candidate");
        when(candidates.findByDeploymentIdAndTargetProfileIdAndVersionIdAndFingerprintAndReleaseIdIsNull(
            AuthoringRecovery.BRAIN,AuthoringRecovery.TARGET,"v","fingerprint")).thenReturn(java.util.List.of(candidate));
        when(authority.freezeRelease(AuthoringRecovery.BRAIN,AuthoringRecovery.TARGET,review.release(),"candidate","fingerprint"))
            .thenReturn(new com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding.Snapshot(
                "newSnapshot",review.release(),"fingerprint",null));
        var copy=adoption.prepareSoftwareRelease(source,review,Instant.now());
        assertThat(copy.getRuntimeAuthoritySnapshotId()).isEqualTo("newSnapshot");
        assertThat(copy.getSourceArtifactId()).isEqualTo("artifact");
        assertThat(copy.getStatus()).isEqualTo("VERIFYING");
        assertThat(copy.getVerificationRunId()).isNull();
        assertThat(source.getSourceArtifactId()).isEqualTo("original");
        assertThat(source.getRuntimeAuthoritySnapshotId()).isEqualTo("oldSnapshot");
        when(repo.existsById(review.release())).thenReturn(true);
        assertThatThrownBy(()->adoption.prepareSoftwareRelease(source,review,Instant.now())).isInstanceOf(ResponseStatusException.class);
    }


    @Test void rejectsAnyLedgerDriftOrWrongPublishedWorkflow() {
        ObjectNode info = mapper.createObjectNode().put("success",true)
            .put("deploymentVersionId","v").put("aiFabricFrameworkVersion","f");
        var workflow = info.putObject("workflowAssistance").put("ready",true).put("enabled",true)
            .put("autonomousEnabled",true).put("contentHash",pin.workflow());
        ObjectNode budget = mapper.createObjectNode().put("storeUuid","store").put("runtimeFingerprint","receipt")
            .put("deploymentId",AuthoringRecovery.BRAIN).put("customerId","loomai-internal")
            .put("targetProfileId",AuthoringRecovery.TARGET).put("environment","production")
            .put("state","ACTIVE").put("stopped",false).put("effectiveExpiresAt",Instant.now().plusSeconds(100).toString());
        budget.putObject("effectiveLimits").put("costNanoUsd",100);
        AuthoringRecovery.requireReadback(pin,"v","f",info,budget);
        for (String field : new String[]{"runtimeFingerprint","customerId","targetProfileId","storeUuid","environment","state"}) {
            var changed = budget.deepCopy().put(field, "other");
            assertThatThrownBy(() -> AuthoringRecovery.requireReadback(pin,"v","f",info,changed))
                .isInstanceOf(ResponseStatusException.class);
        }
        budget.putObject("effectiveLimits").put("costNanoUsd",101);
        assertThatThrownBy(() -> AuthoringRecovery.requireReadback(pin,"v","f",info,budget))
            .isInstanceOf(ResponseStatusException.class);
        budget.putObject("effectiveLimits").put("costNanoUsd",100);
        workflow.put("contentHash","other");
        assertThatThrownBy(() -> AuthoringRecovery.requireReadback(pin,"v","f",info,budget))
            .isInstanceOf(ResponseStatusException.class);
    }
}
