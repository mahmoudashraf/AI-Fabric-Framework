package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.repository.PlatformAuditEventRepository;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.documentstorage.entity.DocumentStorageSelectionEntity;
import com.ai.fabric.platform.backend.documentstorage.model.DocumentStorageContracts.PrepareSelection;
import com.ai.fabric.platform.backend.documentstorage.model.DocumentStorageContracts.SelectionItem;
import com.ai.fabric.platform.backend.documentstorage.model.DocumentStorageContracts.SelectionResult;
import com.ai.fabric.platform.backend.documentstorage.repository.DocumentStorageSelectionRepository;
import com.ai.fabric.platform.backend.documentstorage.service.DocumentStorageSelectionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FleetDocumentIndexTest {
    private final DocumentStorageSelectionRepository rows=mock(DocumentStorageSelectionRepository.class);
    private final DocumentStorageSelectionService ingestion=mock(DocumentStorageSelectionService.class);
    private final PlatformAuditEventRepository events=mock(PlatformAuditEventRepository.class);
    private final BrainRecoveryDocuments service=new BrainRecoveryDocuments(null,rows,null,ingestion,null,events,new ObjectMapper());
    private final DeploymentReleaseEntity release=new DeploymentReleaseEntity();
    private final BrainRecoveryDocuments.Library library=new BrainRecoveryDocuments.Library("connection","prefix",List.of(
        new BrainRecoveryDocuments.Document("first","one","support",true,"hash1"),
        new BrainRecoveryDocuments.Document("second","two","support",false,"hash2")));
    private final PrepareSelection first = new PrepareSelection("target","new",List.of("first"),"support",true,"approval-0");
    private final PrepareSelection second = new PrepareSelection("target","new",List.of("second"),"support",false,"approval-1");

    FleetDocumentIndexTest() {
        release.setId("new");release.setDeploymentId("brain");release.setTargetProfileId("target");
    }

    private void stored(DocumentStorageSelectionEntity... records) {
        when(rows.findByDeploymentIdAndTargetProfileIdAndReleaseIdOrderByUploadIdAsc("brain","target","new"))
            .thenReturn(List.of(records));
    }

    private static DocumentStorageSelectionEntity row(String upload,String phase,boolean published) {
        var record=new DocumentStorageSelectionEntity();
        record.setUploadId(upload); record.setDatasetId("support"); record.setSourceId("source-"+upload);
        record.setPublicApproved(published);record.setStatus(phase);
        return record;
    }

    private static SelectionResult result(String id,String status) {
        return new SelectionResult(List.of(new SelectionItem(id,"source-"+id,status,null,null)),"ACTIVE".equals(status));
    }

    @Test void resumesOnlyIncompleteFileAndReplaysFinalReadWithoutNewCommands() {
        stored();
        when(ingestion.restore("brain","connection",first)).thenReturn(result("first","ACTIVE"));
        when(ingestion.restore("brain","connection",second)).thenReturn(result("second","INDEXING"),result("second","ACTIVE"));
        assertThat(service.advanceIndex(release,library,"approval")).isEqualTo(1);
        stored(row("first","ACTIVE",true),row("second","INDEXING",false));
        assertThat(service.advanceIndex(release,library,"approval")).isEqualTo(2);
        stored(row("first","ACTIVE",true),row("second","ACTIVE",false));
        assertThat(service.advanceIndex(release,library,"approval")).isEqualTo(2);
        service.requireIndexed("brain",release,library);
        verify(ingestion).restore("brain","connection",first);
        verify(ingestion,times(2)).restore("brain","connection",second);
        verifyNoMoreInteractions(ingestion);
    }

    @Test void rejectOldOrMixedRecordsBeforeCallingRuntime() {
        for (var bad : List.of(row("second","ACTIVE",true),row("unknown","REGISTERED",false),
                               row("first","FAILED",true))) {
            stored(bad);
            assertThatThrownBy(() -> service.advanceIndex(release,library,"approval")).isInstanceOf(ResponseStatusException.class);
        }
        stored(row("first","INDEXING",true),row("second","REGISTERED",false));
        assertThatThrownBy(() -> service.advanceIndex(release,library,"approval")).isInstanceOf(ResponseStatusException.class);
        stored(row("first","ACTIVE",true),row("first","ACTIVE",true));
        assertThatThrownBy(() -> service.advanceIndex(release,library,"approval")).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(ingestion);
    }

    @Test void rejectAnUnrelatedReceiptBeforeContinuing() {
        stored();
        when(ingestion.restore("brain","connection",first)).thenReturn(result("second","ACTIVE"));
        assertThatThrownBy(() -> service.advanceIndex(release,library,"approval")).isInstanceOf(ResponseStatusException.class);
        verify(ingestion,never()).restore("brain","connection",second);
    }
}
