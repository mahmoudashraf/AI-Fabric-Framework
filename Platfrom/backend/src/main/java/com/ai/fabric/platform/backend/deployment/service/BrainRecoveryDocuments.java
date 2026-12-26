package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.repository.PlatformAuditEventRepository;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.documentstorage.model.DocumentStorageContracts.Bind;
import com.ai.fabric.platform.backend.documentstorage.model.DocumentStorageContracts.PrepareSelection;
import com.ai.fabric.platform.backend.documentstorage.repository.DocumentStorageSelectionRepository;
import com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService;
import com.ai.fabric.platform.backend.documentstorage.service.DocumentStorageSelectionService;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.ai.fabric.platform.backend.documentstorage.service.CustomerDocumentStorageService.sha256;
import static org.springframework.http.HttpStatus.CONFLICT;

@Service
@RequiredArgsConstructor
class BrainRecoveryDocuments {
    private final CustomerDocumentStorageService storage;
    private final DocumentStorageSelectionRepository selections;
    private final DeploymentDocumentBindingResolver resolver;
    private final DocumentStorageSelectionService ingestion;
    private final PlatformSecretService secrets;
    private final PlatformAuditEventRepository events;
    private final ObjectMapper mapper;

    record Document(String id, String name, String dataset, boolean publicApproved, String fingerprint) {}
    record Library(String connection, String folder, List<Document> documents) {}

    void requireMissingSelection(String id, DeploymentReleaseEntity source) {
        check(selections.findByDeploymentIdAndTargetProfileIdAndReleaseIdOrderByUploadIdAsc(
            id,source.getTargetProfileId(),source.getId()).isEmpty());
        requireUnmodified(id,source);
    }

    Library approved(DeploymentEntity brain, DeploymentVersionEntity version, DeploymentReleaseEntity source) {
        var id = brain.getId();
        var from = source.getTargetProfileId();
        var rows = selections.findByDeploymentIdAndTargetProfileIdAndReleaseIdOrderByUploadIdAsc(id, from, source.getId());
        if (!resolver.required(version)) {
            check(rows.isEmpty() && !StringUtils.hasText(source.getDocumentBindingFingerprint()));
            return new Library("", "", List.of());
        }
        resolver.requireUnchanged(brain, version, source);
        var metadata = read(source.getDocumentBindingSnapshotJson()).path("safeMetadata");
        var connection = metadata.path("storageConnectionId").asText("");
        check(!rows.isEmpty() && !connection.isBlank() && metadata.path("readOnly").asBoolean());
        for (var dataset : read(version.getMarketplaceDatasetConfigJson()).path("datasets")) {
            if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText())) {
                check(DeploymentDocumentBindingResolver.DOCUMENT_STORAGE_SLOT.equals(
                    dataset.path("sourceConnector").path("bindingRef").asText()));
            }
        }
        requireUnmodified(id,source);
        var origin = storage.ready(id, connection);
        var prefix = secrets.resolveSecretForDeployment(
            DeploymentDocumentStorageBindingService.secretKey(id, from) + "_PREFIX", id, from);
        check(StringUtils.hasText(prefix) && prefix.startsWith(origin.getRootPrefix())
            && sha256(prefix).equals(metadata.path("allowedPrefixDigest").asText())
            && origin.getBucket().equals(metadata.path("bucketAlias").asText()));
        var folder = prefix.substring(origin.getRootPrefix().length());
        check(!folder.isBlank() && folder.equals(CustomerDocumentStorageService.relativePrefix(folder)));
        var documents = new ArrayList<Document>();
        for (var selection : rows) {
            check("ACTIVE".equals(selection.getStatus()) && selection.getLastError() == null
                && StringUtils.hasText(selection.getSourceId()) && StringUtils.hasText(selection.getDatasetId()));
            var upload = storage.requireUpload(id, connection, selection.getUploadId());
            check(upload.getObjectKey().startsWith(prefix) && StringUtils.hasText(upload.getProviderVersionId())
                && !"null".equals(upload.getProviderVersionId()) && StringUtils.hasText(upload.getEtag())
                && StringUtils.hasText(upload.getSha256()));
            var fingerprint = DeploymentEvidenceFingerprint.hash(mapper, mapper.valueToTree(List.of(
                upload.getObjectKey(), upload.getSizeBytes(), upload.getSha256(), upload.getEtag(),
                upload.getProviderVersionId(), upload.getRevision(), selection.getSourceId(), selection.getRevision())));
            documents.add(new Document(upload.getId(),upload.getFilename(),selection.getDatasetId(),
                selection.isPublicApproved(),fingerprint));
        }
        return new Library(connection,folder,List.copyOf(documents));
    }

    void requireUnmodified(String id, DeploymentReleaseEntity release) {
        // A direct removal or custom preparation supersedes an ACTIVE upload receipt, including on resume.
        for (var event : events.findByTargetTypeAndTargetIdAndActionIn("DEPLOYMENT", id, List.of(
                "DOCUMENT_INDEX_REMOVAL_REQUESTED", "DOCUMENT_SOURCE_REFRESH_REQUESTED", "DOCUMENT_PREPARATION_SAVED"))) {
            var scope = read(event.getDetailsJson()).path("releaseId").asText("");
            check(!scope.isBlank() && !release.getId().equals(scope));
        }
    }

    void bind(String id, String target, Library library, String key) {
        if (!library.documents().isEmpty()) {
            storage.bind(id, library.connection(), new Bind(target, library.folder(), key + "-reader"));
        }
    }

    void checkBinding(DeploymentEntity brain, DeploymentVersionEntity version, String target, Library library) {
        var metadata = resolver.snapshot(brain, version, target).path("safeMetadata");
        var connection = storage.ready(brain.getId(), library.connection());
        check(metadata.path("readOnly").asBoolean()
            && library.connection().equals(metadata.path("storageConnectionId").asText())
            && connection.getBucket().equals(metadata.path("bucketAlias").asText())
            && sha256(connection.getRootPrefix()+library.folder()).equals(metadata.path("allowedPrefixDigest").asText()));
    }

    void requireIndexed(String id, DeploymentReleaseEntity release, Library library) {
        var rows = selections.findByDeploymentIdAndTargetProfileIdAndReleaseIdOrderByUploadIdAsc(
            id,release.getTargetProfileId(),release.getId());
        check(!library.documents().isEmpty() && rows.size()==library.documents().size()
            && rows.stream().map(row->row.getSourceId()).distinct().count()==rows.size());
        for (var doc : library.documents()) {
            check(rows.stream().anyMatch(row -> doc.id().equals(row.getUploadId())
                && doc.dataset().equals(row.getDatasetId()) && doc.publicApproved()==row.isPublicApproved()
                && "ACTIVE".equals(row.getStatus()) && row.getLastError()==null
                && org.springframework.util.StringUtils.hasText(row.getSourceId())));
        }
    }

    // Keep the Fleet gate in the caller's transaction. The existing ingestion
    // service persists the source and operation IDs before making remote calls;
    // rolling those writes back with a lost Fleet reply would duplicate work.
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public int advanceIndex(DeploymentReleaseEntity release, Library library, String key) {
        String id = release.getDeploymentId();
        requireUnmodified(id,release);
        var rows = selections.findByDeploymentIdAndTargetProfileIdAndReleaseIdOrderByUploadIdAsc(
            id,release.getTargetProfileId(),release.getId());
        var pending = new java.util.LinkedHashMap<String,Document>();
        for (var doc : library.documents()) check(pending.put(doc.id(),doc)==null);
        var started = new java.util.HashSet<String>();
        Document resume = null;
        for (var row : rows) {
            var doc = pending.get(row.getUploadId());
            check(doc!=null && started.add(doc.id()) && doc.dataset().equals(row.getDatasetId())
                && doc.publicApproved()==row.isPublicApproved());
            if ("ACTIVE".equals(row.getStatus()) && row.getLastError()==null) {
                check(StringUtils.hasText(row.getSourceId()));
                pending.remove(doc.id());
            } else {
                check(resume==null && Set.of("REGISTERING","REGISTERED","INDEXING","PREPARING","REPLACING","ACTIVE")
                    .contains(row.getStatus()));
                resume=doc;
            }
        }
        int active = library.documents().size()-pending.size();
        if (pending.isEmpty()) return active;
        long deadline = System.nanoTime()+java.time.Duration.ofSeconds(15).toNanos();
        do {
            var doc = resume==null ? pending.values().iterator().next() : resume;
            var result = ingestion.restore(id,library.connection(),new PrepareSelection(release.getTargetProfileId(),
                release.getId(),List.of(doc.id()),doc.dataset(),doc.publicApproved(),key+"-"+active));
            check(result.items().size()==1 && result.items().getFirst().message()==null
                && doc.id().equals(result.items().getFirst().uploadId()));
            var receipt = result.items().getFirst();
            if (!result.complete()) {
                check(Set.of("REGISTERED","INDEXING","PREPARING","REPLACING").contains(receipt.status()));
                break;
            }
            check("ACTIVE".equals(receipt.status()) && StringUtils.hasText(receipt.sourceId()));
            pending.remove(doc.id());
            active++;
            resume=null;
        } while (!pending.isEmpty() && System.nanoTime()<deadline);
        return active;
    }

    int restore(String id, DeploymentReleaseEntity release, Library library, String key) {
        int active = 0;
        for (var doc : library.documents()) {
            var result = ingestion.restore(id, library.connection(), new PrepareSelection(release.getTargetProfileId(),
                release.getId(), List.of(doc.id()), doc.dataset(), doc.publicApproved(), key + "-" + active));
            if (!result.complete()) {
                var item = result.items().getFirst();
                check(item.message() == null && Set.of("INDEXING","PREPARING","REPLACING","REGISTERED").contains(item.status()));
                break;
            }
            active++;
        }
        return active;
    }

    private JsonNode read(String value) {
        try { return mapper.readTree(value); }
        catch (Exception e) { throw new ResponseStatusException(CONFLICT, "Review the document approval record."); }
    }

    private static void check(boolean ok) {
        if (!ok) throw new ResponseStatusException(CONFLICT,
            "Review the approved document versions and read access in Knowledge before rebuilding.");
    }
}
