package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.entity.PlatformAuditEventEntity;
import com.ai.fabric.platform.backend.audit.repository.PlatformAuditEventRepository;
import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.DeploymentReleaseSummary;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BrainRebuildServiceTest {
    private final DeploymentRepository brains=mock(DeploymentRepository.class);
    private final DeploymentReleaseRepository releases=mock(DeploymentReleaseRepository.class);
    private final DeploymentVersionRepository versions=mock(DeploymentVersionRepository.class);
    private final DeploymentTargetProfileRepository targets=mock(DeploymentTargetProfileRepository.class);
    private final DeploymentProviderResourceHandleRepository handles=mock(DeploymentProviderResourceHandleRepository.class);
    private final DeploymentAccessService access=mock(DeploymentAccessService.class);
    private final CustomerDocumentStorageService storage=mock(CustomerDocumentStorageService.class);
    private final DeploymentSourceArtifactService artifacts=mock(DeploymentSourceArtifactService.class);
    private final CustomerEnvironmentQuotaService quota=mock(CustomerEnvironmentQuotaService.class);
    private final DeploymentService apply=mock(DeploymentService.class);
    private final BrainRecoveryDocuments docs=mock(BrainRecoveryDocuments.class);
    private final PlatformAuditService audit=mock(PlatformAuditService.class);
    private final PlatformAuditEventRepository events=mock(PlatformAuditEventRepository.class);
    private final TransactionTemplate tx=mock(TransactionTemplate.class);
    private final BrainRebuildService service=new BrainRebuildService(brains,releases,versions,targets,handles,
        access,storage,artifacts,quota,apply,docs,audit,events,tx,new ObjectMapper());
    private final DeploymentEntity brain=new DeploymentEntity();
    private final DeploymentVersionEntity version=new DeploymentVersionEntity();
    private final DeploymentReleaseEntity source=release("rel","from");
    private final BrainRecoveryDocuments.Library library=new BrainRecoveryDocuments.Library("connection","docs/",
        List.of(new BrainRecoveryDocuments.Document("doc","policy.txt","dataset",false,"digest")));

    @Test void handoverRequiresExactActiveDocumentsIncludingPublicationScope() {
        var selections=mock(com.ai.fabric.platform.backend.documentstorage.repository.DocumentStorageSelectionRepository.class);
        var checker=new BrainRecoveryDocuments(null,selections,null,null,null,null,new ObjectMapper());
        var row=new com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageSelectionEntity();
        row.setUploadId("doc");
        row.setDatasetId("dataset");
        row.setSourceId("source");
        row.setStatus("INDEXING");
        when(selections.findByDeploymentIdAndTargetProfileIdAndReleaseIdOrderByUploadIdAsc("brain","from","rel"))
            .thenReturn(List.of(row));
        assertThatThrownBy(()->checker.requireIndexed("brain",source,library)).isInstanceOf(ResponseStatusException.class);
        row.setStatus("ACTIVE");
        checker.requireIndexed("brain",source,library);
        row.setPublicApproved(true);
        assertThatThrownBy(()->checker.requireIndexed("brain",source,library)).isInstanceOf(ResponseStatusException.class);
        row.setPublicApproved(false);
        row.setDatasetId("other");
        assertThatThrownBy(()->checker.requireIndexed("brain",source,library)).isInstanceOf(ResponseStatusException.class);
    }

    private DeploymentReleaseEntity release(String id,String target) {
        var r=new DeploymentReleaseEntity();
        r.setId(id); r.setTargetProfileId(target); r.setDeploymentId("brain"); r.setDeploymentVersionId("v18");
        r.setSourceArtifactId("image"); r.setStatus("APPLIED_VERIFIED"); r.setVerificationRunId("run");
        r.setVerificationStatus("PASSED"); r.setProvisioningStatus("ACTIVE");
        return r;
    }

    @BeforeEach void setup() {
        ReflectionTestUtils.setField(service,"placement","brain:rel:to");
        brain.setId("brain"); brain.setCustomerId("owner"); brain.setTenantId("tenant"); brain.setEnvironmentName("staging");
        version.setId("v18"); version.setVersionLabel("Version 18"); version.setStatus("PUBLISHED");
        version.setDeploymentId("brain"); version.setConfigHash("reviewed");
        when(storage.requireDeployment("brain")).thenReturn(brain);
        when(brains.findByIdForUpdate("brain")).thenReturn(Optional.of(brain));
        when(versions.findById("v18")).thenReturn(Optional.of(version));
        when(releases.findById("rel")).thenReturn(Optional.of(source));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain","from")).thenReturn(List.of(source));
        for (var id:List.of("from","to")) {
            var t=new DeploymentTargetProfileEntity();
            t.setId(id); t.setName("Staging "+id); t.setActive(true); t.setEnvironmentName("staging");
            t.setSourceStrategy("IMAGE_SOURCE"); t.setUpdatedAt(Instant.now()); t.setProviderType(DeploymentProviderType.COOLIFY);
            when(targets.findById(id)).thenReturn(Optional.of(t));
        }
        var artifact=new DeploymentSourceArtifactEntity();
        artifact.setImageDigest("sha256:"+"a".repeat(64));
        when(artifacts.require("image")).thenReturn(artifact);
        when(quota.summary("owner")).thenReturn(new CustomerEnvironmentQuotaService.Summary("owner",2,1,1,List.of()));
        when(docs.approved(brain,version,source)).thenReturn(library);
        when(tx.execute(any())).thenAnswer(call -> ((TransactionCallback<?>)call.getArgument(0)).doInTransaction(new SimpleTransactionStatus()));
    }

    @Test void rejectsUnapprovedPlacementsProductionAndAnotherOwner() {
        assertThat(service.available("other","rel")).isFalse();
        assertThat(service.available("brain","wrong")).isFalse();
        var destination=targets.findById("to").orElseThrow();
        destination.setEnvironmentName("production");
        assertThatThrownBy(()->service.preview("brain","rel")).isInstanceOf(ResponseStatusException.class);
        destination.setEnvironmentName("staging");
        source.setDeploymentId("foreign");
        assertThatThrownBy(()->service.preview("brain","rel")).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(apply,docs);
    }

    @Test void reviewDistinguishesAnExhaustedAllowanceFromUnlimitedSelfHosting() {
        when(quota.summary("owner")).thenReturn(
            new CustomerEnvironmentQuotaService.Summary("owner", 2, 2, 0, List.of()),
            new CustomerEnvironmentQuotaService.Summary("owner", null, 2, null, List.of()));

        assertThatThrownBy(() -> service.preview("brain", "rel"))
            .hasMessageContaining("No environment slot");
        assertThat(service.preview("brain", "rel").destination()).isEqualTo("Staging to");
        verifyNoInteractions(apply);
    }

    @Test void deniesStaleReviewMissingPermissionsAndReusedDestination() {
        var result=service.preview("brain","rel");
        var confirmation=new BrainRebuildService.Confirmation(result.operationId(),result.expires(),result.reviewId());
        assertThatThrownBy(()->service.recheckIndex("brain","rel",confirmation)).hasMessageContaining("private index");
        verifyNoInteractions(apply);
        assertThatThrownBy(()->service.start("brain","rel",new BrainRebuildService.Confirmation(result.operationId(),1,result.reviewId())))
            .hasMessageContaining("expired");
        assertThatThrownBy(()->service.start("brain","rel",new BrainRebuildService.Confirmation(result.operationId(),result.expires(),"invalid")))
            .hasMessageContaining("expired");
        version.setConfigHash("changed");
        assertThatThrownBy(()->service.start("brain","rel",confirmation)).hasMessageContaining("changed");
        version.setConfigHash("reviewed");
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("brain","to"))
            .thenReturn(List.of(new DeploymentProviderResourceHandleEntity()));
        assertThatThrownBy(()->service.start("brain","rel",confirmation)).hasMessageContaining("already has resources");
        when(access.requireDeploymentOperatorAccess(brain)).thenThrow(new SecurityException());
        assertThatThrownBy(()->service.start("brain","rel",confirmation)).isInstanceOf(SecurityException.class);
        verify(docs,never()).bind(any(),any(),any(),any());
        verifyNoInteractions(apply);
    }

    @Test void verifiedVersionAndImageReusedOnceThenOnlyNewReleaseReindexed() {
        var result=service.preview("brain","rel");
        assertThat(result.documents()).containsExactly("policy.txt");
        verifyNoInteractions(apply,audit);
        var confirmation=new BrainRebuildService.Confirmation(result.operationId(),result.expires(),result.reviewId());
        var summary=mock(DeploymentReleaseSummary.class);
        when(summary.id()).thenReturn("replacement");
        when(apply.applyVersion("brain","v18",null,"to","image",result.operationId())).thenReturn(summary);
        assertThat(service.start("brain","rel",confirmation).phase()).isEqualTo("queued");
        var receipt=new PlatformAuditEventEntity();
        receipt.setDetailsJson("{\"operationId\":\""+result.operationId()+"\"}");
        when(events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc(
            "DEPLOYMENT_RELEASE","replacement","SMART_BRAIN_REBUILD_REQUESTED")).thenReturn(Optional.of(receipt));
        var replacement=release("replacement","to");
        replacement.setStatus("PROVISIONING");
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain","to")).thenReturn(List.of(replacement));
        assertThat(service.start("brain","rel",confirmation).phase()).isEqualTo("starting");
        verify(docs).bind("brain","to",library,result.operationId());
        verify(apply).applyVersion("brain","v18",null,"to","image",result.operationId());
        verify(docs,never()).restore(any(),any(),any(),any());
        replacement.setStatus("APPLIED_VERIFIED");
        when(docs.restore("brain",replacement,library,result.operationId())).thenReturn(1);
        var completed=service.advance("brain","rel",result.operationId());
        assertThat(completed.phase()).isEqualTo("indexed");
        assertThat(completed.indexed()).isEqualTo(1);
        verify(docs).requireUnmodified("brain",replacement);
    }

    @Test void reviewedUnplacedFailureAllowsOneNewAttemptOnlyOnEmptyDestination() {
        when(docs.approved(brain,version,source)).thenReturn(new BrainRecoveryDocuments.Library("","",List.of()));
        var previous = service.preview("brain","rel");
        var failed = release("failed","to");
        failed.setCreatedAt(Instant.EPOCH);
        failed.setAppliedAt(Instant.EPOCH);
        failed.setUpdatedAt(Instant.EPOCH);
        failed.setStatus("FAILED");
        failed.setProvisioningStatus("FAILED");
        failed.setVerificationStatus("SKIPPED");
        var receipt = new PlatformAuditEventEntity();
        receipt.setDetailsJson("""
            {"operationId":"%s","sourceRelease":"rel","target":"to","deploymentId":"brain"}
            """.formatted(previous.operationId()));
        when(events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc(
            "DEPLOYMENT_RELEASE","failed","SMART_BRAIN_REBUILD_REQUESTED")).thenReturn(Optional.of(receipt));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain","to")).thenReturn(List.of(failed));
        assertThat(service.preview("brain","rel").existing().phase()).isEqualTo("failed");
        ReflectionTestUtils.setField(service,"unplacedRelease","failed");
        when(handles.ownershipRecordCount("brain","to")).thenReturn(1L, 0L);
        assertThatThrownBy(() -> service.preview("brain","rel")).hasMessageContaining("Reconcile");
        var retry = service.preview("brain","rel");
        assertThat(retry.existing()).isNull();
        assertThat(retry.operationId()).isNotEqualTo(previous.operationId());
        assertThatThrownBy(() -> service.start("brain","rel",new BrainRebuildService.Confirmation(
            previous.operationId(), previous.expires(), previous.reviewId()))).hasMessageContaining("expired");
        var replacement = release("new","to");
        var next = new PlatformAuditEventEntity();
        next.setDetailsJson("{\"operationId\":\""+retry.operationId()+"\"}");
        when(events.findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc(
            "DEPLOYMENT_RELEASE","new","SMART_BRAIN_REBUILD_REQUESTED")).thenReturn(Optional.of(next));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("brain","to"))
            .thenReturn(List.of(replacement,failed));
        assertThat(service.preview("brain","rel").existing().phase()).isEqualTo("applied");
        failed.setAppliedAt(Instant.EPOCH.plusSeconds(1));
        assertThatThrownBy(() -> service.preview("brain","rel")).hasMessageContaining("failed release");
        verifyNoInteractions(apply);
    }

    @Test void exactInventoryRequiresExistingScopedReaderAndNeverProvisionsAFallback() {
        var production=mock(ProductionRecoveryReview.class);
        var reader=mock(ReviewedRecoveryReader.class);
        var patch=new ProductionRecoveryReview.DocumentImage("rel","patched","sha256:"+"b".repeat(64),"a".repeat(64),
            "reader","rel-12345678","c".repeat(64));
        when(production.armed("brain","rel")).thenReturn(true);
        when(production.destination()).thenReturn("to");
        when(production.documentImage("brain","rel")).thenReturn(patch);
        ReflectionTestUtils.setField(service,"placement","");
        ReflectionTestUtils.setField(service,"production",production);
        targets.findById("to").orElseThrow().setEnvironmentName("production");
        assertThatThrownBy(() -> service.preview("brain","rel")).hasMessageContaining("object-only");
        ReflectionTestUtils.setField(service,"reviewedReader",reader);
        when(reader.verifiedLibrary(brain,version,source,"to",patch)).thenReturn(library);
        assertThatThrownBy(() -> service.preview("brain","rel")).hasMessageContaining("resources");
        var binding=new DeploymentProviderResourceHandleEntity();
        binding.setResourceKind(DeploymentDocumentStorageBindingService.RESOURCE_KIND);
        when(handles.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("brain","to")).thenReturn(List.of(binding));
        assertThat(service.preview("brain","rel").documents()).containsExactly("policy.txt");
        doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT))
            .when(docs).requireMissingSelection("brain", source);
        assertThatThrownBy(() -> service.preview("brain","rel")).isInstanceOf(ResponseStatusException.class);
        verify(docs,never()).approved(any(),any(),any());
        verify(docs,never()).bind(any(),any(),any(),any());
        verifyNoInteractions(apply);
    }

    @Test void directRemovalStopsReindexOnResume() {
        var removal = new PlatformAuditEventEntity();
        removal.setDetailsJson("{\"releaseId\":\"rel\"}");
        when(events.findByTargetTypeAndTargetIdAndActionIn(eq("DEPLOYMENT"),eq("brain"),any())).thenReturn(List.of(removal));
        var documents = new BrainRecoveryDocuments(storage,null,null,null,null,events,new ObjectMapper());
        assertThatThrownBy(() -> documents.requireUnmodified("brain",source)).hasMessageContaining("approved document");
        documents.requireUnmodified("brain",release("another","to"));
    }
}
