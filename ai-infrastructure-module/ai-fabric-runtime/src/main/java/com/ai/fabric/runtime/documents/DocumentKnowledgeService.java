package com.ai.fabric.runtime.documents;

import ai.fabric.core.AICoreService;
import ai.fabric.dto.AISearchRequest;
import ai.fabric.dto.AISearchResponse;
import ai.fabric.dto.RAGRequest;
import ai.fabric.spi.RAGProvider;
import com.ai.fabric.runtime.auth.RuntimeAccessSubjects;
import ai.fabric.entity.IndexingQueueEntry;
import ai.fabric.indexing.api.AIProcessOperation;
import ai.fabric.indexing.api.IndexingStrategy;
import ai.fabric.indexing.api.IndexingWorkQuery;
import ai.fabric.indexing.api.IndexingWorkStatus;
import ai.fabric.indexing.document.DocumentIndexingQueueAdapter;
import ai.fabric.indexing.document.DocumentQueueSubmissionException;
import ai.fabric.indexing.document.model.DocumentIngestionChunk;
import ai.fabric.indexing.document.model.DocumentIngestionManifest;
import ai.fabric.indexing.document.model.DocumentIngestionPlan;
import ai.fabric.indexing.document.model.DocumentIngestionWarning;
import ai.fabric.indexing.document.model.DocumentManifestChunk;
import ai.fabric.indexing.document.model.DocumentMetadataKeys;
import ai.fabric.indexing.document.springai.SpringAiDocumentIndexingAdapter;
import ai.fabric.indexing.document.springai.SpringAiDocumentIndexingOptions;
import ai.fabric.indexing.document.springai.SpringAiDocumentReaderFactory;
import ai.fabric.indexing.document.springai.SpringAiTrustedResourcePolicy;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.ai.fabric.runtime.documents.DocumentRuntimeIdentity.Boundary;
import com.ai.fabric.runtime.documents.DocumentSourceConnector.DiscoveryPage;
import com.ai.fabric.runtime.documents.DocumentSourceConnector.MaterializedDocument;
import com.ai.fabric.runtime.documents.DocumentSourceConnector.SourceObject;
import com.ai.fabric.runtime.documents.entity.DocumentCommandEntity;
import com.ai.fabric.runtime.documents.entity.DocumentManifestChunkEntity;
import com.ai.fabric.runtime.documents.entity.DocumentManifestEntity;
import com.ai.fabric.runtime.documents.entity.DocumentSourceEntity;
import com.ai.fabric.runtime.documents.entity.DocumentWorkEntity;
import com.ai.fabric.runtime.documents.repository.DocumentCommandRepository;
import com.ai.fabric.runtime.documents.repository.DocumentManifestChunkRepository;
import com.ai.fabric.runtime.documents.repository.DocumentManifestRepository;
import com.ai.fabric.runtime.documents.repository.DocumentSourceRepository;
import com.ai.fabric.runtime.documents.repository.DocumentWorkRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@ConditionalOnProperty(prefix = "loomai.documents", name = "enabled", havingValue = "true")
public class DocumentKnowledgeService {
    private static final Set<String> EXTRACTION_METADATA_KEYS = Set.of("pageNumber", "extractionMethod", "documentFormat");

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final Set<String> SYSTEM_METADATA_KEYS = Set.of(
        "tenantId",
        "customerId",
        "deploymentId",
        "targetProfileId",
        "releaseId",
        "datasetId",
        "knowledgeSourceHandleRef"
    );

    private final DocumentKnowledgeProperties properties;
    private final DocumentSourceConnector connector;
    private final DocumentSourceRepository sourceRepository;
    private final DocumentManifestRepository manifestRepository;
    private final DocumentManifestChunkRepository chunkRepository;
    private final DocumentWorkRepository workRepository;
    private final DocumentCommandRepository commandRepository;
    private final SpringAiDocumentReaderFactory readerFactory;
    private final SpringAiDocumentIndexingAdapter planningAdapter;
    private final DocumentIndexingQueueAdapter queueAdapter;
    private final IndexingWorkQuery workQuery;
    private final AICoreService coreService;
    private RAGProvider ragProvider;
    private ai.fabric.rag.VectorDatabaseService vectorDatabaseService;
    private final DocumentActiveVersionFilter activeVersionFilter;
    private final DocumentRuntimeIdentity runtimeIdentity;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private volatile RetentionCleanupResult lastRetentionCleanup;
    private int maxReaderDocuments = 20;

    @Autowired(required = false)
    public void setIndexingLimits(ai.fabric.config.AIIndexingProperties indexing) {
        maxReaderDocuments = Math.min(50, indexing.getDocuments().getMaxDocumentsPerPlan());
    }

    @Autowired(required = false)
    public void setVectorDatabaseService(ai.fabric.rag.VectorDatabaseService vectorDatabaseService) {
        this.vectorDatabaseService = vectorDatabaseService;
    }

    public DocumentKnowledgeService(
        DocumentKnowledgeProperties properties,
        DocumentSourceConnector connector,
        DocumentSourceRepository sourceRepository,
        DocumentManifestRepository manifestRepository,
        DocumentManifestChunkRepository chunkRepository,
        DocumentWorkRepository workRepository,
        DocumentCommandRepository commandRepository,
        SpringAiDocumentReaderFactory readerFactory,
        SpringAiDocumentIndexingAdapter planningAdapter,
        DocumentIndexingQueueAdapter queueAdapter,
        IndexingWorkQuery workQuery,
        AICoreService coreService,
        DocumentActiveVersionFilter activeVersionFilter,
        DocumentRuntimeIdentity runtimeIdentity,
        ObjectMapper objectMapper,
        Clock clock
    ) {
        this.properties = properties;
        this.connector = connector;
        this.sourceRepository = sourceRepository;
        this.manifestRepository = manifestRepository;
        this.chunkRepository = chunkRepository;
        this.workRepository = workRepository;
        this.commandRepository = commandRepository;
        this.readerFactory = readerFactory;
        this.planningAdapter = planningAdapter;
        this.queueAdapter = queueAdapter;
        this.workQuery = workQuery;
        this.coreService = coreService;
        this.activeVersionFilter = activeVersionFilter;
        this.runtimeIdentity = runtimeIdentity;
        runtimeIdentity.requireConfiguredBoundary();
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Autowired(required = false)
    public void setRagProvider(RAGProvider provider) { this.ragProvider = provider; }

    public DocumentSourceConnector.ConnectorStatus connectorStatus(RuntimeResolvedIdentity identity) {
        requireBoundary(identity);
        return connector.status();
    }

    public DiscoveryResult discover(RuntimeResolvedIdentity identity, String datasetId, String cursor, int limit) {
        Boundary boundary = requireBoundary(identity);
        String allowedDatasetId = requireAllowedDataset(datasetId);
        DiscoveryPage page = connector.discover(cursor, limit);
        List<DiscoveredSource> sources = page.objects().stream()
            .map(this::normalizeAndValidate)
            .map(object -> new DiscoveredSource(
                object.objectReference(),
                object.displayName(),
                normalizedMediaType(object),
                object.contentLength(),
                safeProviderRevision(object.providerVersionId()),
                safeProviderRevision(object.etag()),
                object.lastModified(),
                object.providerRevisionFingerprint(),
                registeredSource(
                    boundary,
                    allowedDatasetId,
                    object.objectReference()
                ).map(DocumentSourceEntity::getId).orElse(null)
            ))
            .toList();
        return new DiscoveryResult(sources, page.nextCursor());
    }

    @Transactional
    public synchronized SourceSummary register(
        RuntimeResolvedIdentity identity,
        RegisterSourceCommand command,
        String idempotencyKey
    ) {
        Boundary boundary = requireBoundary(identity);
        RegisterSourceCommand normalized = normalize(command);
        var selection = properties.getConnector().getS3().selection();
        var approved = selection == null ? null : selection.registration(boundary, normalized);
        String requestHash = DocumentConnectorSupport.sha256(
            normalized.datasetId() + "|" + normalized.objectReference() + "|"
                + normalized.visibility() + "|" + writeJson(normalized.metadata())
        );
        boolean claimed = claimCommand(
            boundary,
            "REGISTER",
            normalized.datasetId() + ":" + normalized.objectReference(),
            idempotencyKey,
            requestHash
        );

        SourceObject object = normalizeAndValidate(connector.stat(normalized.objectReference()));
        String logicalKey = logicalKey(boundary, normalized.datasetId(), object.objectReference());
        Optional<DocumentSourceEntity> existing = registeredSource(boundary, normalized.datasetId(), object.objectReference());
        if (existing.isPresent()) {
            DocumentSourceEntity source = existing.get();
            if (!claimed || source.getStatus() != DocumentSourceEntity.Status.DELETED) {
                return toSummary(source);
            }
            enforceRegistrationLimits(boundary, object.contentLength());
            restoreDeletedRegistration(source, object, normalized);
            return toSummary(sourceRepository.saveAndFlush(source));
        }
        if (!claimed) {
            throw conflict("Idempotent document registration no longer has a matching source record.");
        }
        enforceRegistrationLimits(boundary, object.contentLength());

        Instant now = now();
        DocumentSourceEntity source = new DocumentSourceEntity();
        source.setId("doc-" + logicalKey.substring(0, 32));
        source.setLogicalSourceKey(logicalKey);
        source.setDatasetId(normalized.datasetId());
        source.setTenantId(boundary.tenantId());
        source.setCustomerId(boundary.customerId());
        source.setDeploymentId(boundary.deploymentId());
        source.setTargetProfileId(boundary.targetProfileId());
        source.setReleaseId(boundary.releaseId());
        source.setConnectorType(connector.type().name());
        source.setConnectorBindingRef(required(properties.getConnector().getBindingRef(), "connector bindingRef", 128));
        source.setConnectorScopeDigest(DocumentSourceScope.storageDigest(properties, objectMapper));
        source.setObjectLocator(object.objectReference());
        source.setObjectLocatorDigest(DocumentConnectorSupport.sha256(object.objectReference()));
        source.setDisplayName(object.displayName());
        source.setMediaType(normalizedMediaType(object));
        source.setProviderVersionId(bounded(object.providerVersionId(), 512));
        source.setProviderEtag(bounded(object.etag(), 256));
        source.setProviderRevisionFingerprint(object.providerRevisionFingerprint());
        source.setContentLength(object.contentLength());
        source.setProviderLastModified(object.lastModified());
        source.setSourceVersion(1);
        source.setVisibility(normalized.visibility());
        source.setMetadataJson(writeJson(normalized.metadata()));
        if (approved != null) {
            var pinned = validatePreparation(new DocumentPreparation(approved.processing(), null, null));
            source.setPreparationJson(writeJson(pinned));
        }
        source.setStatus(DocumentSourceEntity.Status.REGISTERED);
        source.setCreatedAt(now);
        source.setUpdatedAt(now);
        return toSummary(sourceRepository.saveAndFlush(source));
    }

    public synchronized List<SourceSummary> list(RuntimeResolvedIdentity identity) {
        Boundary boundary = requireBoundary(identity);
        List<DocumentSourceEntity> sources = sourceRepository
            .findByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc(
                boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId());
        return sources.stream().filter(source -> DocumentSourceScope.permits(boundary, properties, objectMapper, source))
            .map(this::toSummary).toList();
    }

    public synchronized SourceDetail detail(RuntimeResolvedIdentity identity, String sourceId) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        return new SourceDetail(
            toSummary(source),
            manifestRepository.findBySourceIdOrderBySourceVersionAsc(source.getId()).stream()
                .map(this::toManifestSummary)
                .toList()
        );
    }

    @Transactional
    public synchronized RefreshResult refresh(
        RuntimeResolvedIdentity identity,
        String sourceId,
        String idempotencyKey
    ) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        if (!claimCommand(boundary, "REFRESH", sourceId, idempotencyKey, sourceId)) {
            return new RefreshResult("IDEMPOTENT_REPLAY", toSummary(source));
        }
        reconcileSource(source, false);
        source = requireSource(boundary, sourceId);
        requireMutable(source);
        SourceObject current = normalizeAndValidate(connector.stat(source.getObjectLocator()));
        if (Objects.equals(current.providerRevisionFingerprint(), source.getProviderRevisionFingerprint())) {
            return new RefreshResult("UNCHANGED", toSummary(source));
        }
        long nextVersion = Math.max(source.getSourceVersion(), source.getActiveSourceVersion() == null
            ? 0 : source.getActiveSourceVersion()) + 1;
        source.setSourceVersion(nextVersion);
        source.setProviderVersionId(bounded(current.providerVersionId(), 512));
        source.setProviderEtag(bounded(current.etag(), 256));
        source.setProviderRevisionFingerprint(current.providerRevisionFingerprint());
        source.setContentFingerprint(null);
        source.setContentLength(current.contentLength());
        source.setProviderLastModified(current.lastModified());
        source.setMediaType(normalizedMediaType(current));
        source.setDisplayName(current.displayName());
        source.setStatus(source.getActiveSourceVersion() == null
            ? DocumentSourceEntity.Status.REGISTERED
            : DocumentSourceEntity.Status.ACTIVE);
        clearFailure(source);
        source.setUpdatedAt(now());
        return new RefreshResult("CHANGED", toSummary(sourceRepository.saveAndFlush(source)));
    }

    public PreparationSnapshot preparation(RuntimeResolvedIdentity identity, String sourceId) {
        DocumentSourceEntity source = requireSource(requireBoundary(identity), sourceId);
        return preparationSnapshot(source);
    }

    public DocumentPreparation activePreparation(RuntimeResolvedIdentity identity, String sourceId) {
        var source = requireSource(requireBoundary(identity), sourceId);
        if(source.getActiveSourceVersion()==null) throw conflict("This document has no active index.");
        var manifest=manifestRepository.findBySourceIdAndSourceVersion(sourceId,source.getActiveSourceVersion())
            .orElseThrow(() -> conflict("Active document manifest is missing."));
        try { return objectMapper.readValue(manifest.getPreparationJson()==null ? "{}" : manifest.getPreparationJson(),DocumentPreparation.class); }
        catch(Exception failure) { throw new IllegalStateException("Active document preparation is invalid.",failure); }
    }

    @Transactional
    public synchronized PreparationSnapshot savePreparation(RuntimeResolvedIdentity identity, String sourceId, PreparationUpdate update) {
        DocumentSourceEntity source = requireSource(requireBoundary(identity), sourceId);
        requireMutable(source);
        if (update == null || update.expectedRevision() != source.getRowVersion()) throw conflict("Document settings changed. Reload before saving.");
        DocumentPreparation candidate = validatePreparation(sourceId, update.configuration());
        DocumentPreparation previous = preparation(source);
        if (!candidate.processing().equals(previous.processing())) {
            if (properties.getConnector().getS3().selection() != null) throw ApprovedS3Documents.forbidden();
            source.setSourceVersion(Math.max(source.getSourceVersion(), source.getActiveSourceVersion() == null ? 0 : source.getActiveSourceVersion()) + 1);
            source.setContentFingerprint(null);
        }
        source.setPreparationJson(writeJson(candidate));
        source.setUpdatedAt(now());
        return preparationSnapshot(sourceRepository.saveAndFlush(source));
    }

    public DocumentPreparation validatePreparation(DocumentPreparation value) {
        if (value == null) throw badRequest("Document preparation settings are required.");
        for (String language : value.processing().ocrLanguage().split("\\+"))
            if (!properties.getOcrLanguages().contains(language)) throw badRequest("The selected OCR language is not installed on this runtime.");
        return value;
    }

    public DocumentPreparation validatePreparation(String sourceId, DocumentPreparation value) {
        var candidate = validatePreparation(value);
        if (candidate.questions().stream().flatMap(question -> question.relevanceJudgments().stream())
            .anyMatch(label -> !sourceId.equals(label.sourceId())))
            throw badRequest("Expected evidence must belong to this document source.");
        return candidate;
    }

    private DocumentPreparation preparation(DocumentSourceEntity source) {
        try { return objectMapper.readValue(source.getPreparationJson() == null ? "{}" : source.getPreparationJson(), DocumentPreparation.class); }
        catch (Exception failure) { throw new IllegalStateException("Stored document preparation is invalid.", failure); }
    }

    private PreparationSnapshot preparationSnapshot(DocumentSourceEntity source) {
        return new PreparationSnapshot(source.getId(), source.getRowVersion(), source.getSourceVersion(), source.getActiveSourceVersion(),
            preparation(source), properties.getOcrLanguages(), java.nio.file.Files.isExecutable(java.nio.file.Path.of(properties.getOcrExecutable())),
            source.getActiveSourceVersion() != null && source.getActiveSourceVersion() != source.getSourceVersion(), searchConfiguration());
    }

    private SearchConfiguration searchConfiguration() {
        ai.fabric.rag.RetrievalCapabilities capability = null;
        String status = "NOT_CHECKED";
        if (vectorDatabaseService != null) {
            try {
                capability = vectorDatabaseService.retrievalCapabilities(properties.getEntityType());
                status = capability == null ? "UNAVAILABLE" : "REPORTED";
            } catch (RuntimeException unavailable) { status = "UNAVAILABLE"; }
        }
        return new SearchConfiguration("BRAIN", ragProvider != null,
            ragProvider == null ? null : ragProvider.sharedRetrievalProfile(), status, capability);
    }

    public record SearchConfiguration(String owner, boolean sharedRetrievalAvailable,
        ai.fabric.rag.RetrievalProfile profile, String readinessStatus, ai.fabric.rag.RetrievalCapabilities capabilities) { }

    public record PreparationUpdate(long expectedRevision, DocumentPreparation configuration) { }
    public record PreparationSnapshot(String sourceId, long revision, long sourceVersion, Long activeSourceVersion,
        DocumentPreparation configuration, List<String> ocrLanguages, boolean ocrAvailable, boolean reindexRequired,
        SearchConfiguration searchConfiguration) {
        public PreparationSnapshot(String sourceId, long revision, long sourceVersion, Long activeSourceVersion,
            DocumentPreparation configuration, List<String> ocrLanguages, boolean ocrAvailable, boolean reindexRequired) {
            this(sourceId, revision, sourceVersion, activeSourceVersion, configuration, ocrLanguages, ocrAvailable, reindexRequired, null);
        }
        public List<EvaluationRetrievalVariant> getEvaluationVariants() {
            return searchConfiguration != null && searchConfiguration.sharedRetrievalAvailable()
                ? List.of(EvaluationRetrievalVariant.values()) : List.of(EvaluationRetrievalVariant.CONFIGURED);
        }
        public boolean getRelevanceLabelsSupported() { return true; }
    }

    public synchronized PreviewResult preview(RuntimeResolvedIdentity identity, String sourceId) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        PreparedDocument prepared = prepare(source);
        int previewLimit = Math.max(1, Math.min(properties.getPolicy().getPreviewMaxChunks(), 100));
        int characterLimit = Math.max(50, Math.min(properties.getPolicy().getPreviewMaxCharactersPerChunk(), 2_000));
        List<ChunkPreview> chunks = prepared.plan().chunks().stream()
            .limit(previewLimit)
            .map(chunk -> previewChunk(chunk, characterLimit))
            .toList();
        return new PreviewResult(
            prepared.plan().planId(),
            toSummary(source),
            prepared.plan().documentCount(),
            prepared.plan().chunks().size(),
            prepared.plan().totalContentLength(),
            prepared.plan().chunks().size() > chunks.size(),
            chunks,
            prepared.plan().warnings(),
            prepared.extraction()
        );
    }

    @Transactional
    public synchronized OperationResult index(
        RuntimeResolvedIdentity identity,
        String sourceId,
        String idempotencyKey
    ) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        if (!claimCommand(
            boundary,
            "INDEX",
            sourceId + ":" + source.getSourceVersion(),
            idempotencyKey,
            source.getProviderRevisionFingerprint()
        )) {
            return operationResult(source, latestManifest(source), "IDEMPOTENT_REPLAY");
        }
        reconcileSource(source, false);
        source = requireSource(boundary, sourceId);
        if (source.getStatus() == DocumentSourceEntity.Status.DELETING
            || source.getStatus() == DocumentSourceEntity.Status.DELETE_PENDING
            || source.getStatus() == DocumentSourceEntity.Status.DELETED) {
            throw conflict("Deleted document sources cannot be indexed.");
        }

        Optional<DocumentManifestEntity> existing = manifestRepository
            .findBySourceIdAndSourceVersion(source.getId(), source.getSourceVersion());
        if (existing.isPresent() && existing.get().getState() != DocumentManifestEntity.State.FAILED) {
            return operationResult(source, existing.get(), "UNCHANGED");
        }

        PreparedDocument prepared = prepare(source);
        DocumentManifestEntity manifest;
        if (existing.isPresent()) {
            manifest = existing.get();
            if (workRepository.findByManifestIdAndOperationOrderByCreatedAtAsc(
                manifest.getManifestId(), DocumentWorkEntity.Operation.DELETE
            ).stream().anyMatch(work -> !work.isTerminal())) {
                throw conflict("Failed candidate cleanup is still in progress.");
            }
            manifest.setFailureCode(null);
            manifest.setFailureMessage(null);
            manifest.setState(DocumentManifestEntity.State.DRAFT);
            manifest.setUpdatedAt(now());
        } else {
            manifest = persistManifest(source, prepared);
        }
        source.setContentFingerprint(prepared.contentFingerprint());
        source.setStatus(source.getActiveSourceVersion() == null
            ? DocumentSourceEntity.Status.INDEXING
            : DocumentSourceEntity.Status.REPLACING);
        clearFailure(source);
        source.setUpdatedAt(now());
        sourceRepository.saveAndFlush(source);

        int indexAttempt = manifest.getIndexSubmissionAttempt() + 1;
        manifest.setIndexSubmissionAttempt(indexAttempt);
        manifest.setAcceptedIndexWorkCount(0);
        manifest.setDeletePurpose(null);
        manifest.setDeletedAt(null);
        manifestRepository.saveAndFlush(manifest);

        try {
            List<IndexingQueueEntry> accepted = queueAdapter.submit(
                prepared.plan(),
                IndexingStrategy.ASYNC,
                localNow()
            );
            List<String> workIds = requireWorkIds(accepted, manifest.getChunkCount());
            persistWork(manifest, DocumentWorkEntity.Operation.INDEX, indexAttempt, workIds);
            manifest.setAcceptedIndexWorkCount(workIds.size());
            manifest.setState(DocumentManifestEntity.State.INDEX_SUBMITTED);
            manifest.setUpdatedAt(now());
            manifestRepository.saveAndFlush(manifest);
            return operationResult(source, manifest, "ACCEPTED");
        } catch (DocumentQueueSubmissionException exception) {
            List<String> acceptedWorkIds = exception.getAcceptedWorkIds();
            persistWork(manifest, DocumentWorkEntity.Operation.INDEX, indexAttempt, acceptedWorkIds);
            manifest.setAcceptedIndexWorkCount(acceptedWorkIds.size());
            manifest.setFailureCode(safeCode(exception.getCode().name()));
            manifest.setFailureMessage(safeMessage(exception.getMessage()));
            manifest.setState(acceptedWorkIds.isEmpty()
                ? DocumentManifestEntity.State.FAILED
                : DocumentManifestEntity.State.INDEX_PARTIAL);
            manifest.setUpdatedAt(now());
            manifestRepository.saveAndFlush(manifest);
            failSourcePreservingActive(source, exception.getCode().name(), exception.getMessage());
            return operationResult(source, manifest, "FAILED");
        }
    }

    @Transactional
    public synchronized OperationResult reconcile(
        RuntimeResolvedIdentity identity,
        String sourceId,
        String idempotencyKey
    ) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        if (!claimCommand(boundary, "RECONCILE", sourceId, idempotencyKey, sourceId)) {
            return operationResult(source, latestManifest(source), "IDEMPOTENT_REPLAY");
        }
        reconcileSource(source, true);
        source = requireSource(boundary, sourceId);
        DocumentManifestEntity current = manifestRepository
            .findBySourceIdAndSourceVersion(sourceId, source.getSourceVersion())
            .orElseGet(() -> manifestRepository
                .findFirstBySourceIdAndStateOrderBySourceVersionDesc(sourceId, DocumentManifestEntity.State.ACTIVE)
                .orElse(null));
        return operationResult(source, current, "RECONCILED");
    }

    @Transactional
    public synchronized OperationResult removeIndex(
        RuntimeResolvedIdentity identity,
        String sourceId,
        String idempotencyKey
    ) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        if (!claimCommand(boundary, "DELETE_INDEX", sourceId, idempotencyKey, sourceId)) {
            return operationResult(source, latestManifest(source), "IDEMPOTENT_REPLAY");
        }
        reconcileSource(source, false);
        source = requireSource(boundary, sourceId);
        if (source.getStatus() == DocumentSourceEntity.Status.DELETED) {
            return operationResult(source, null, "UNCHANGED");
        }

        List<DocumentManifestEntity> indexing = manifestRepository.findBySourceIdAndStateInOrderBySourceVersionAsc(
            sourceId,
            List.of(
                DocumentManifestEntity.State.INDEX_SUBMITTED,
                DocumentManifestEntity.State.INDEX_PARTIAL
            )
        );
        if (!indexing.isEmpty()) {
            source.setStatus(DocumentSourceEntity.Status.DELETE_PENDING);
            source.setUpdatedAt(now());
            sourceRepository.saveAndFlush(source);
            return operationResult(source, indexing.getFirst(), "DELETE_PENDING");
        }

        List<DocumentManifestEntity> manifests = manifestRepository.findBySourceIdAndStateInOrderBySourceVersionAsc(
            sourceId,
            List.of(
                DocumentManifestEntity.State.ACTIVE,
                DocumentManifestEntity.State.SUPERSEDED,
                DocumentManifestEntity.State.FAILED,
                DocumentManifestEntity.State.DELETE_SUBMITTED,
                DocumentManifestEntity.State.DELETE_PARTIAL,
                DocumentManifestEntity.State.DELETE_FAILED
            )
        );
        if (manifests.isEmpty()) {
            markSourceDeleted(source);
            return operationResult(source, null, "DELETED");
        }
        source.setStatus(DocumentSourceEntity.Status.DELETING);
        source.setUpdatedAt(now());
        sourceRepository.saveAndFlush(source);
        for (DocumentManifestEntity manifest : manifests) {
            submitDeletes(manifest, DocumentManifestEntity.DeletePurpose.SOURCE_REMOVAL, true);
        }
        return operationResult(source, manifests.getLast(), "ACCEPTED");
    }

    public RetrievalProof retrievalProof(
        RuntimeResolvedIdentity identity,
        String query,
        int requestedLimit
    ) {
        Boundary boundary = requireBoundary(identity);
        String safeQuery = required(query, "query", 1_000);
        int limit = Math.max(1, Math.min(requestedLimit > 0 ? requestedLimit : 5, 20));
        var search = searchForProof(identity, safeQuery, limit, 0.0d, boundary.ownerMetadata());
        AISearchResponse response = search.response();
        List<RetrievalEvidence> evidence = response == null || response.getResults() == null
            ? List.of()
            : response.getResults().stream()
                .map(this::toRetrievalEvidence)
                .filter(Objects::nonNull)
                .filter(item -> StringUtils.hasText(item.sourceId()))
                .filter(item -> activeVersionFilter.accepts(properties.getEntityType(), item.metadata()))
                .filter(item -> boundary.matchesOwner(item.metadata()))
                .limit(limit)
                .toList();
        return new RetrievalProof(
            safeQuery,
            evidence.size(),
            evidence,
            response != null && response.getProcessingTimeMs() != null ? response.getProcessingTimeMs() : 0L,
            search.diagnostics()
        );
    }

    public RetrievalProof retrieveSource(RuntimeResolvedIdentity identity, String sourceId, String query, DocumentPreparation.EvaluationOptions options) {
        return retrieveSource(identity, sourceId, query, options, EvaluationRetrievalVariant.CONFIGURED);
    }

    public RetrievalProof retrieveSource(RuntimeResolvedIdentity identity, String sourceId, String query,
                                         DocumentPreparation.EvaluationOptions options, EvaluationRetrievalVariant variant) {
        Boundary boundary = requireBoundary(identity);
        DocumentSourceEntity source = requireSource(boundary, sourceId);
        if (source.getActiveSourceVersion() == null) throw conflict("Index this document before evaluating its retrieval.");
        Map<String, Object> filters = new LinkedHashMap<>(boundary.ownerMetadata());
        filters.put(DocumentMetadataKeys.SOURCE_ID, sourceId);
        filters.put(DocumentMetadataKeys.SOURCE_VERSION, source.getActiveSourceVersion());
        var search = searchForProof(identity, required(query, "query", 1000), options.maxDocuments(), options.similarityThreshold(), filters,
            EvaluationRetrievalVariant.effective(variant));
        AISearchResponse response = search.response();
        List<RetrievalEvidence> evidence = response == null || response.getResults() == null ? List.of() : response.getResults().stream()
            .map(row -> toRetrievalEvidence(row, options.maxContextCharacters())).filter(Objects::nonNull).filter(item -> sourceId.equals(item.sourceId()))
            .filter(item -> Objects.equals(source.getActiveSourceVersion(), item.sourceVersion()))
            .filter(item -> activeVersionFilter.accepts(properties.getEntityType(), item.metadata()))
            .filter(item -> boundary.matchesOwner(item.metadata())).limit(options.maxDocuments()).toList();
        return new RetrievalProof(query, evidence.size(), evidence, response != null && response.getProcessingTimeMs() != null ? response.getProcessingTimeMs() : 0L, search.diagnostics());
    }

    private ProofSearch searchForProof(RuntimeResolvedIdentity identity, String query, int limit, double threshold,
                                       Map<String, Object> filters) {
        return searchForProof(identity, query, limit, threshold, filters, EvaluationRetrievalVariant.CONFIGURED);
    }

    private ProofSearch searchForProof(RuntimeResolvedIdentity identity, String query, int limit, double threshold,
                                       Map<String, Object> filters, EvaluationRetrievalVariant variant) {
        if (variant != EvaluationRetrievalVariant.CONFIGURED && ragProvider == null)
            throw conflict("Shared retrieval is unavailable for this evaluation variant.");
        AISearchResponse response;
        Map<String, Object> diagnostics = Map.of("retrievalPath", "existing-dense-search");
        var profile = ragProvider == null ? null : ragProvider.sharedRetrievalProfile();
        if (variant == EvaluationRetrievalVariant.DENSE_BASELINE) {
            if (ragProvider == null) throw conflict("Shared retrieval is unavailable for a baseline evaluation.");
            var bounds = profile == null ? ai.fabric.rag.RetrievalProfile.dense() : profile;
            profile = new ai.fabric.rag.RetrievalProfile(ai.fabric.rag.RetrievalProfile.Mode.DENSE,
                bounds.vectorCandidates(), bounds.lexicalCandidates(), bounds.maxCandidates(), bounds.maxResults(),
                bounds.maxContextCharacters(), bounds.rankConstant(), bounds.failurePolicy());
        }
        if (ragProvider != null && profile != null) {
            var retrieved = ragProvider.performRAGQuery(RAGRequest.builder().query(query)
                .entityType(properties.getEntityType()).limit(limit).threshold(threshold)
                .metadata(filters).authContext(RuntimeAccessSubjects.from(identity)).retrievalProfile(profile)
                .rerankingEnabled(variant == EvaluationRetrievalVariant.CONFIGURED ? null : false).build());
            if (retrieved == null || !Boolean.TRUE.equals(retrieved.getSuccess())) {
                throw conflict("The configured evaluation search could not be completed.");
            }
            var rows = retrieved.getDocuments() == null ? List.<Map<String, Object>>of() : retrieved.getDocuments().stream().map(document -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", document.getId()); row.put("content", document.getContent()); row.put("score", document.getScore());
                row.put("metadata", document.getMetadata());
                return row;
            }).toList();
            response = AISearchResponse.builder().results(rows).processingTimeMs(retrieved.getProcessingTimeMs()).build();
            diagnostics = retrieved.getMetadata() == null ? Map.of("retrievalPath", "shared-profile") : retrieved.getMetadata();
        } else {
            response = coreService.performSearch(AISearchRequest.builder().query(query)
                .entityType(properties.getEntityType()).limit(Math.min(100, limit * 5)).threshold(threshold).metadata(filters).build());
        }
        return new ProofSearch(response, diagnostics);
    }

    private record ProofSearch(AISearchResponse response, Map<String, Object> diagnostics) { }

    public RetentionStatus retentionStatus(RuntimeResolvedIdentity identity) {
        requireBoundary(identity);
        return new RetentionStatus(
            retention(properties.getEvidenceRetention(), "evidence retention").toString(),
            retention(properties.getCommandRetention(), "command retention").toString(),
            retentionBatchSize(),
            lastRetentionCleanup
        );
    }

    @Transactional
    public synchronized RetentionCleanupResult cleanupRetention(RuntimeResolvedIdentity identity) {
        Boundary boundary = requireBoundary(identity);
        return cleanupRetentionInternal(boundary, "VERIFIED_BOUNDARY");
    }

    @Scheduled(fixedDelayString = "${loomai.documents.retention-cleanup-interval:PT6H}")
    @Transactional
    public synchronized void cleanupRetentionScheduled() {
        cleanupRetentionInternal(runtimeIdentity.requireConfiguredBoundary(), "DEPLOYMENT_SCHEDULED");
    }

    @Scheduled(fixedDelayString = "${loomai.documents.reconcile-interval:PT15S}")
    @Transactional
    public synchronized void reconcilePending() {
        Collection<DocumentManifestEntity.State> pendingStates = List.of(
            DocumentManifestEntity.State.INDEX_SUBMITTED,
            DocumentManifestEntity.State.INDEX_PARTIAL,
            DocumentManifestEntity.State.DELETE_SUBMITTED,
            DocumentManifestEntity.State.DELETE_PARTIAL
        );
        LinkedHashSet<String> sourceIds = new LinkedHashSet<>();
        Boundary boundary = runtimeIdentity.requireConfiguredBoundary();
        manifestRepository.findByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdAndStateIn(
            boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId(), pendingStates
        ).forEach(manifest -> sourceIds.add(manifest.getSourceId()));
        sourceIds.stream().limit(100).forEach(sourceId -> ownedSource(boundary, sourceId)
            .ifPresent(source -> reconcileSource(source, false)));
    }

    private RetentionCleanupResult cleanupRetentionInternal(Boundary boundary, String scope) {
        Instant evidenceCutoff = now().minus(retention(properties.getEvidenceRetention(), "evidence retention"));
        Instant commandCutoff = now().minus(retention(properties.getCommandRetention(), "command retention"));
        PageRequest batch = PageRequest.of(0, retentionBatchSize());
        List<DocumentManifestEntity> candidates = manifestRepository
            .findByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdAndStateAndUpdatedAtBeforeOrderByUpdatedAtAsc(
                boundary.tenantId(),
                boundary.customerId(),
                boundary.deploymentId(),
                boundary.targetProfileId(),
                DocumentManifestEntity.State.DELETED,
                evidenceCutoff,
                batch
            );
        long manifestsDeleted = 0;
        long chunksDeleted = 0;
        long workDeleted = 0;
        for (DocumentManifestEntity manifest : candidates) {
            DocumentSourceEntity source = ownedSource(boundary, manifest.getSourceId()).orElse(null);
            if (source == null || Objects.equals(source.getActiveSourceVersion(), manifest.getSourceVersion())) {
                continue;
            }
            chunksDeleted += chunkRepository.countByManifestId(manifest.getManifestId());
            workDeleted += workRepository.findByManifestIdOrderByCreatedAtAsc(manifest.getManifestId()).size();
            chunkRepository.deleteByManifestId(manifest.getManifestId());
            workRepository.deleteByManifestId(manifest.getManifestId());
            manifestRepository.delete(manifest);
            manifestsDeleted++;
        }
        long commandsDeleted = commandRepository
            .deleteByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdAndCreatedAtBefore(
                boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId(), commandCutoff
            );
        RetentionCleanupResult result = new RetentionCleanupResult(
            scope,
            evidenceCutoff,
            commandCutoff,
            manifestsDeleted,
            chunksDeleted,
            workDeleted,
            commandsDeleted,
            now(),
            false
        );
        lastRetentionCleanup = result;
        return result;
    }

    private Duration retention(Duration configured, String label) {
        if (configured == null || configured.isZero() || configured.isNegative()) {
            throw new IllegalStateException("Document " + label + " must be a positive duration.");
        }
        return configured;
    }

    private int retentionBatchSize() {
        return Math.max(1, Math.min(properties.getRetentionBatchSize(), 1_000));
    }

    private void reconcileSource(DocumentSourceEntity source, boolean retryFailedDeletes) {
        List<DocumentManifestEntity> manifests = manifestRepository.findBySourceIdOrderBySourceVersionAsc(source.getId());
        for (DocumentManifestEntity manifest : manifests) {
            if (manifest.getState() == DocumentManifestEntity.State.INDEX_SUBMITTED) {
                WorkEvaluation evaluation = evaluate(
                    manifest,
                    DocumentWorkEntity.Operation.INDEX,
                    manifest.getIndexSubmissionAttempt()
                );
                if (evaluation.terminal() && evaluation.failed()) {
                    failManifest(manifest, evaluation.errorCode(), evaluation.message());
                    failSourcePreservingActive(source, evaluation.errorCode(), evaluation.message());
                    submitDeletes(
                        manifest,
                        DocumentManifestEntity.DeletePurpose.FAILED_CANDIDATE_CLEANUP,
                        false
                    );
                } else if (evaluation.successful()) {
                    activate(source, manifest);
                }
            } else if (manifest.getState() == DocumentManifestEntity.State.INDEX_PARTIAL) {
                WorkEvaluation evaluation = evaluate(
                    manifest,
                    DocumentWorkEntity.Operation.INDEX,
                    manifest.getIndexSubmissionAttempt()
                );
                if (evaluation.terminal()) {
                    submitDeletes(
                        manifest,
                        DocumentManifestEntity.DeletePurpose.FAILED_CANDIDATE_CLEANUP,
                        false
                    );
                }
            } else if (manifest.getState() == DocumentManifestEntity.State.DELETE_SUBMITTED) {
                WorkEvaluation evaluation = evaluate(
                    manifest,
                    DocumentWorkEntity.Operation.DELETE,
                    manifest.getDeleteSubmissionAttempt()
                );
                if (evaluation.terminal() && evaluation.failed()) {
                    retryOrFailDelete(source, manifest, evaluation.errorCode(), evaluation.message(), false);
                } else if (evaluation.successful()) {
                    finalizeDelete(manifest);
                }
            } else if (manifest.getState() == DocumentManifestEntity.State.DELETE_PARTIAL) {
                WorkEvaluation evaluation = evaluate(
                    manifest,
                    DocumentWorkEntity.Operation.DELETE,
                    manifest.getDeleteSubmissionAttempt()
                );
                if (evaluation.empty() || evaluation.terminal()) {
                    retryOrFailDelete(
                        source,
                        manifest,
                        "DOCUMENT_DELETE_ACCEPTANCE_INCOMPLETE",
                        "Exact document index deletion was not fully accepted.",
                        false
                    );
                }
            } else if (manifest.getState() == DocumentManifestEntity.State.DELETE_FAILED
                && retryFailedDeletes) {
                submitDeletes(manifest, manifest.getDeletePurpose(), true);
            }
        }

        source = sourceRepository.findById(source.getId()).orElse(source);
        if (source.getStatus() == DocumentSourceEntity.Status.DELETE_PENDING
            && manifestRepository.findBySourceIdAndStateInOrderBySourceVersionAsc(
                source.getId(), List.of(
                    DocumentManifestEntity.State.INDEX_SUBMITTED,
                    DocumentManifestEntity.State.INDEX_PARTIAL
                )
            ).isEmpty()) {
            source.setStatus(DocumentSourceEntity.Status.DELETING);
            sourceRepository.saveAndFlush(source);
            manifestRepository.findBySourceIdAndStateInOrderBySourceVersionAsc(
                source.getId(),
                List.of(
                    DocumentManifestEntity.State.ACTIVE,
                    DocumentManifestEntity.State.SUPERSEDED,
                    DocumentManifestEntity.State.FAILED,
                    DocumentManifestEntity.State.DELETE_PARTIAL,
                    DocumentManifestEntity.State.DELETE_FAILED
                )
            ).forEach(manifest -> submitDeletes(
                manifest,
                DocumentManifestEntity.DeletePurpose.SOURCE_REMOVAL,
                true
            ));
        }
        if (source.getStatus() == DocumentSourceEntity.Status.DELETING) {
            List<DocumentManifestEntity> remaining = manifestRepository.findBySourceIdAndStateInOrderBySourceVersionAsc(
                source.getId(),
                List.of(
                    DocumentManifestEntity.State.DRAFT,
                    DocumentManifestEntity.State.INDEX_SUBMITTED,
                    DocumentManifestEntity.State.INDEX_PARTIAL,
                    DocumentManifestEntity.State.ACTIVE,
                    DocumentManifestEntity.State.SUPERSEDED,
                    DocumentManifestEntity.State.DELETE_SUBMITTED,
                    DocumentManifestEntity.State.DELETE_PARTIAL,
                    DocumentManifestEntity.State.DELETE_FAILED
                )
            );
            if (remaining.isEmpty()) {
                markSourceDeleted(source);
            }
        }
    }

    private void activate(DocumentSourceEntity source, DocumentManifestEntity candidate) {
        Optional<DocumentManifestEntity> oldActive = manifestRepository
            .findFirstBySourceIdAndStateOrderBySourceVersionDesc(source.getId(), DocumentManifestEntity.State.ACTIVE)
            .filter(value -> value.getSourceVersion() != candidate.getSourceVersion());
        candidate.setState(DocumentManifestEntity.State.ACTIVE);
        candidate.setActivatedAt(now());
        candidate.setFailureCode(null);
        candidate.setFailureMessage(null);
        candidate.setUpdatedAt(now());
        manifestRepository.saveAndFlush(candidate);

        source.setActiveSourceVersion(candidate.getSourceVersion());
        source.setStatus(DocumentSourceEntity.Status.ACTIVE);
        clearFailure(source);
        source.setUpdatedAt(now());
        sourceRepository.saveAndFlush(source);

        oldActive.ifPresent(old -> {
            old.setState(DocumentManifestEntity.State.SUPERSEDED);
            old.setSupersededAt(now());
            old.setUpdatedAt(now());
            manifestRepository.saveAndFlush(old);
            submitDeletes(
                old,
                DocumentManifestEntity.DeletePurpose.SUPERSEDED_REPLACEMENT,
                false
            );
        });
    }

    private PreparedDocument prepare(DocumentSourceEntity source) {
        Boundary boundary = runtimeIdentity.requireConfiguredBoundary();
        if (!DocumentSourceScope.permits(boundary, properties, objectMapper, source)) {
            throw new EntityNotFoundException("Document source was not found in the configured storage scope.");
        }
        SourceObject current = normalizeAndValidate(connector.stat(source.getObjectLocator()));
        if (!Objects.equals(current.providerRevisionFingerprint(), source.getProviderRevisionFingerprint())) {
            throw conflict("The external document revision changed. Refresh the source before preview or indexing.");
        }
        try (MaterializedDocument materialized = connector.materialize(current)) {
            var resource = new FileSystemResource(materialized.path());
            var policy = SpringAiTrustedResourcePolicy.trustedRoot(materialized.trustedRoot());
            String extension = DocumentConnectorSupport.extension(current.objectReference());
            DocumentPreparation.Processing processing = preparation(source).processing();
            org.springframework.ai.document.DocumentReader reader = ".json".equals(extension)
                ? readerFactory.jsonReader(
                    resource,
                    policy,
                    properties.getPolicy().getJsonContentKeys().toArray(String[]::new)
                )
                : readerFactory.textReader(resource, policy);
            if (ai.fabric.document.RichDocumentReader.FORMATS.contains(extension.substring(1))) {
                var readOptions = new ai.fabric.document.DocumentReadOptions(processing.ocrMode(), processing.ocrLanguage(), processing.ocrDpi(),
                    maxReaderDocuments, properties.getPolicy().getMaxTotalCharacters(), Math.min(properties.getPolicy().getMaxSourceBytes(), 50L * 1024 * 1024),
                    16_000_000, java.time.Duration.ofSeconds(60), 20);
                reader = new ai.fabric.document.RichDocumentReader(resource, policy, extension, readOptions,
                    new ai.fabric.document.TesseractOcrEngine(java.nio.file.Path.of(properties.getOcrExecutable()), Set.copyOf(properties.getOcrLanguages())));
            }
            Map<String, Object> optionalMetadata = new LinkedHashMap<>(readMetadata(source.getMetadataJson()));
            optionalMetadata.keySet().removeAll(SYSTEM_METADATA_KEYS);
            optionalMetadata.keySet().removeAll(DocumentMetadataKeys.ALL);
            optionalMetadata.remove("originalFilename");
            optionalMetadata.keySet().removeAll(EXTRACTION_METADATA_KEYS);
            // Ownership is budgeted first; persisted optional metadata never supplies reserved fields.
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("tenantId", source.getTenantId());
            metadata.put("customerId", source.getCustomerId());
            metadata.put("deploymentId", source.getDeploymentId());
            metadata.put("targetProfileId", source.getTargetProfileId());
            metadata.put("releaseId", source.getReleaseId());
            metadata.put("datasetId", source.getDatasetId());
            metadata.put("knowledgeSourceHandleRef", datasetHandleRef(source.getDatasetId()));
            metadata.put("originalFilename", source.getDisplayName());
            metadata.putAll(optionalMetadata);
            Set<String> allowedKeys = new LinkedHashSet<>(properties.getPolicy().getAllowedMetadataKeys());
            allowedKeys.addAll(SYSTEM_METADATA_KEYS);
            allowedKeys.add("originalFilename");
            allowedKeys.addAll(EXTRACTION_METADATA_KEYS);
            SpringAiDocumentIndexingOptions.Builder options = SpringAiDocumentIndexingOptions.builder()
                .entityType(required(properties.getEntityType(), "loomai.documents.entity-type", 128))
                .sourceId(source.getId())
                .sourceVersion(source.getSourceVersion())
                .sourceName(source.getDisplayName())
                .tenantId(source.getTenantId())
                .visibility(source.getVisibility())
                .operation(source.getActiveSourceVersion() == null ? AIProcessOperation.CREATE : AIProcessOperation.UPDATE)
                .splitWithTokenTextSplitter(true)
                .tokenChunkSize(processing.chunkTokens())
                .overlapTokens(processing.overlapTokens())
                .minChunkSizeChars(processing.minChunkChars())
                .minChunkLengthToEmbed(processing.minEmbedChars())
                .maxDocuments(maxReaderDocuments)
                .maxChunks(properties.getPolicy().getMaxChunksPerSource())
                .maxContentLength(properties.getPolicy().getMaxChunkCharacters())
                .maxTotalContentLength(properties.getPolicy().getMaxTotalCharacters())
                .maxMetadataEntries(24)
                .maxMetadataValueLength(256)
                .allowedMetadataKeys(allowedKeys)
                .correlationId("document-" + source.getId() + "-v" + source.getSourceVersion())
                .occurredAt(now());
            metadata.forEach(options::metadata);
            DocumentIngestionPlan plan = planningAdapter.plan(reader, options.build());
            if (plan.chunks().stream().anyMatch(chunk -> {
                Map<String, Object> vectorMetadata = chunk.indexDocument().vectorMetadata();
                return !boundary.matchesOwner(vectorMetadata)
                    || !source.getReleaseId().equals(vectorMetadata.get("releaseId"))
                    || !source.getId().equals(vectorMetadata.get(DocumentMetadataKeys.SOURCE_ID))
                    || !source.getDatasetId().equals(vectorMetadata.get("datasetId"));
            })) {
                throw new DocumentKnowledgeException(
                    "DOCUMENT_INDEX_SCOPE_INVALID", HttpStatus.SERVICE_UNAVAILABLE,
                    "Document preparation did not preserve runtime ownership metadata."
                );
            }
            DocumentIngestionManifest manifest = planningAdapter.manifest(plan);
            return new PreparedDocument(plan, manifest, materialized.contentFingerprint(),
                reader instanceof ai.fabric.document.RichDocumentReader rich ? rich.report() : null);
        } catch (ai.fabric.document.DocumentReadException failure) {
            throw new DocumentKnowledgeException(failure.code(), HttpStatus.UNPROCESSABLE_ENTITY, failure.getMessage());
        } catch (ai.fabric.indexing.document.model.DocumentIngestionException failure) {
            if (failure.getCause() instanceof ai.fabric.document.DocumentReadException readFailure)
                throw new DocumentKnowledgeException(readFailure.code(), HttpStatus.UNPROCESSABLE_ENTITY, readFailure.getMessage());
            if (failure.getCode() != ai.fabric.indexing.document.model.DocumentIngestionFailureCode.DOCUMENT_LIMIT_EXCEEDED) throw failure;
            throw new DocumentKnowledgeException(failure.getCode().name(), HttpStatus.UNPROCESSABLE_ENTITY,
                "Document preparation exceeds this runtime's document, chunk or metadata limits. Reduce the source size or adjust its preparation settings.");
        }
    }

    private DocumentManifestEntity persistManifest(DocumentSourceEntity source, PreparedDocument prepared) {
        DocumentIngestionManifest framework = prepared.manifest();
        Instant now = now();
        DocumentManifestEntity entity = new DocumentManifestEntity();
        entity.setManifestId(framework.manifestId());
        entity.setManifestSchemaVersion(framework.schemaVersion());
        entity.setPlanId(framework.planId());
        entity.setSourceId(framework.sourceId());
        entity.setSourceVersion(framework.sourceVersion());
        entity.setProviderRevisionFingerprint(source.getProviderRevisionFingerprint());
        entity.setSourceName(framework.sourceName());
        entity.setEntityType(framework.entityType());
        entity.setTenantId(source.getTenantId());
        entity.setCustomerId(source.getCustomerId());
        entity.setDeploymentId(source.getDeploymentId());
        entity.setTargetProfileId(source.getTargetProfileId());
        entity.setReleaseId(source.getReleaseId());
        entity.setVisibility(framework.visibility());
        entity.setState(DocumentManifestEntity.State.DRAFT);
        entity.setChunkCount(framework.chunks().size());
        entity.setWarningsJson(writeJson(prepared.plan().warnings()));
        entity.setPreparationJson(writeJson(preparation(source)));
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        manifestRepository.saveAndFlush(entity);

        List<DocumentManifestChunkEntity> chunks = framework.chunks().stream()
            .map(chunk -> toChunk(entity, chunk))
            .toList();
        chunkRepository.saveAllAndFlush(chunks);
        return entity;
    }

    private DocumentManifestChunkEntity toChunk(DocumentManifestEntity manifest, DocumentManifestChunk chunk) {
        DocumentManifestChunkEntity entity = new DocumentManifestChunkEntity();
        entity.setId(uuid());
        entity.setManifestId(manifest.getManifestId());
        entity.setSourceDocumentId(chunk.sourceDocumentId());
        entity.setChunkId(chunk.chunkId());
        entity.setChunkIndex(chunk.chunkIndex());
        entity.setEntityId(chunk.entityId());
        entity.setContentFingerprint(chunk.contentFingerprint());
        return entity;
    }

    private void submitDeletes(
        DocumentManifestEntity manifest,
        DocumentManifestEntity.DeletePurpose purpose,
        boolean operatorOverride
    ) {
        if (manifest.getState() == DocumentManifestEntity.State.DELETE_SUBMITTED
            || manifest.getState() == DocumentManifestEntity.State.DELETED) {
            return;
        }
        DocumentManifestEntity.DeletePurpose effectivePurpose = purpose == null
            ? manifest.getDeletePurpose()
            : purpose;
        if (effectivePurpose == null) {
            throw new IllegalStateException("Document delete purpose is required.");
        }
        int maxAttempts = Math.max(1, Math.min(properties.getMaxAutomaticDeleteAttempts(), 10));
        if (!operatorOverride && manifest.getDeleteSubmissionAttempt() >= maxAttempts) {
            markDeleteFailed(
                manifest,
                "DOCUMENT_DELETE_RETRY_EXHAUSTED",
                "Exact document index deletion requires operator reconciliation."
            );
            return;
        }
        int deleteAttempt = manifest.getDeleteSubmissionAttempt() + 1;
        manifest.setDeletePurpose(effectivePurpose);
        manifest.setDeleteSubmissionAttempt(deleteAttempt);
        manifest.setAcceptedDeleteWorkCount(0);
        manifest.setUpdatedAt(now());
        manifestRepository.saveAndFlush(manifest);

        DocumentIngestionManifest exactManifest = toFrameworkManifest(manifest);
        try {
            List<IndexingQueueEntry> accepted = queueAdapter.submitDeletes(
                exactManifest,
                IndexingStrategy.ASYNC,
                localNow(),
                now()
            );
            List<String> ids = requireWorkIds(accepted, manifest.getChunkCount());
            persistWork(manifest, DocumentWorkEntity.Operation.DELETE, deleteAttempt, ids);
            manifest.setAcceptedDeleteWorkCount(ids.size());
            manifest.setState(DocumentManifestEntity.State.DELETE_SUBMITTED);
            if (effectivePurpose != DocumentManifestEntity.DeletePurpose.FAILED_CANDIDATE_CLEANUP) {
                manifest.setFailureCode(null);
                manifest.setFailureMessage(null);
            }
            manifest.setUpdatedAt(now());
            manifestRepository.saveAndFlush(manifest);
        } catch (DocumentQueueSubmissionException exception) {
            List<String> acceptedWorkIds = exception.getAcceptedWorkIds();
            persistWork(manifest, DocumentWorkEntity.Operation.DELETE, deleteAttempt, acceptedWorkIds);
            manifest.setAcceptedDeleteWorkCount(acceptedWorkIds.size());
            manifest.setState(DocumentManifestEntity.State.DELETE_PARTIAL);
            if (effectivePurpose != DocumentManifestEntity.DeletePurpose.FAILED_CANDIDATE_CLEANUP) {
                manifest.setFailureCode(safeCode(exception.getCode().name()));
                manifest.setFailureMessage(safeMessage("Exact document index deletion submission was incomplete."));
            }
            manifest.setUpdatedAt(now());
            manifestRepository.saveAndFlush(manifest);
        }
    }

    private void retryOrFailDelete(
        DocumentSourceEntity source,
        DocumentManifestEntity manifest,
        String code,
        String message,
        boolean operatorOverride
    ) {
        int maxAttempts = Math.max(1, Math.min(properties.getMaxAutomaticDeleteAttempts(), 10));
        if (!operatorOverride && manifest.getDeleteSubmissionAttempt() >= maxAttempts) {
            markDeleteFailed(manifest, code, message);
            if (manifest.getDeletePurpose() == DocumentManifestEntity.DeletePurpose.SOURCE_REMOVAL) {
                source.setStatus(DocumentSourceEntity.Status.FAILED);
            }
            source.setLastFailureCode(safeCode(code));
            source.setLastFailureMessage(safeMessage(message));
            source.setUpdatedAt(now());
            sourceRepository.saveAndFlush(source);
            return;
        }
        manifest.setState(DocumentManifestEntity.State.DELETE_PARTIAL);
        manifest.setUpdatedAt(now());
        manifestRepository.saveAndFlush(manifest);
        submitDeletes(manifest, manifest.getDeletePurpose(), operatorOverride);
    }

    private void markDeleteFailed(DocumentManifestEntity manifest, String code, String message) {
        manifest.setState(DocumentManifestEntity.State.DELETE_FAILED);
        if (manifest.getDeletePurpose() != DocumentManifestEntity.DeletePurpose.FAILED_CANDIDATE_CLEANUP) {
            manifest.setFailureCode(safeCode(code));
            manifest.setFailureMessage(safeMessage(message));
        }
        manifest.setUpdatedAt(now());
        manifestRepository.saveAndFlush(manifest);
    }

    private void finalizeDelete(DocumentManifestEntity manifest) {
        boolean failedCandidate = manifest.getDeletePurpose()
            == DocumentManifestEntity.DeletePurpose.FAILED_CANDIDATE_CLEANUP;
        manifest.setState(failedCandidate
            ? DocumentManifestEntity.State.FAILED
            : DocumentManifestEntity.State.DELETED);
        manifest.setDeletedAt(now());
        manifest.setUpdatedAt(now());
        manifestRepository.saveAndFlush(manifest);
    }

    private DocumentIngestionManifest toFrameworkManifest(DocumentManifestEntity manifest) {
        List<DocumentManifestChunk> chunks = chunkRepository
            .findByManifestIdOrderByChunkIndexAsc(manifest.getManifestId()).stream()
            .map(chunk -> new DocumentManifestChunk(
                chunk.getSourceDocumentId(),
                chunk.getChunkId(),
                chunk.getChunkIndex(),
                chunk.getEntityId(),
                chunk.getContentFingerprint()
            ))
            .toList();
        return new DocumentIngestionManifest(
            manifest.getManifestSchemaVersion(),
            manifest.getManifestId(),
            manifest.getPlanId(),
            manifest.getSourceId(),
            manifest.getSourceVersion(),
            manifest.getSourceName(),
            manifest.getEntityType(),
            manifest.getTenantId(),
            manifest.getVisibility(),
            manifest.getCreatedAt(),
            chunks
        );
    }

    private WorkEvaluation evaluate(
        DocumentManifestEntity manifest,
        DocumentWorkEntity.Operation operation,
        int submissionAttempt
    ) {
        List<DocumentWorkEntity> work = workRepository
            .findByManifestIdAndOperationAndSubmissionAttemptOrderByCreatedAtAsc(
                manifest.getManifestId(),
                operation,
                submissionAttempt
            );
        if (work.isEmpty()) {
            return WorkEvaluation.emptyEvaluation();
        }
        boolean allTerminal = true;
        boolean allSuccessful = true;
        String failureCode = null;
        String failureMessage = null;
        for (DocumentWorkEntity row : work) {
            Optional<IndexingWorkStatus> current = workQuery.findByWorkId(row.getFrameworkWorkId());
            if (current.isEmpty()) {
                allTerminal = false;
                allSuccessful = false;
                continue;
            }
            IndexingWorkStatus status = current.get();
            row.setLastWorkState(status.status().name());
            row.setTerminal(status.isTerminal());
            row.setSuccessful(status.isSuccessfulTerminal());
            row.setFailureCode(safeCode(status.errorCode()));
            row.setFailureMessage(safeMessage(status.deadLetterReason()));
            row.setLastObservedAt(now());
            workRepository.save(row);
            if (status.requiresOperatorReview()) {
                failureCode = StringUtils.hasText(status.errorCode())
                    ? status.errorCode()
                    : "INDEXING_WORK_FAILED";
                failureMessage = StringUtils.hasText(status.deadLetterReason())
                    ? status.deadLetterReason()
                    : "Document indexing work requires operator review.";
            }
            allTerminal &= status.isTerminal();
            allSuccessful &= status.isSuccessfulTerminal();
        }
        if (!allTerminal) {
            return WorkEvaluation.inProgress();
        }
        return allSuccessful
            ? WorkEvaluation.success()
            : WorkEvaluation.failure(failureCode, failureMessage);
    }

    private void persistWork(
        DocumentManifestEntity manifest,
        DocumentWorkEntity.Operation operation,
        int submissionAttempt,
        List<String> workIds
    ) {
        if (workIds == null) {
            return;
        }
        Instant now = now();
        for (String workId : workIds) {
            if (!StringUtils.hasText(workId)) {
                continue;
            }
            String normalizedWorkId = workId.trim();
            DocumentWorkEntity row = workRepository
                .findByManifestIdAndOperationAndFrameworkWorkId(
                    manifest.getManifestId(), operation, normalizedWorkId
                )
                .orElseGet(DocumentWorkEntity::new);
            if (row.getId() == null) {
                row.setId(uuid());
                row.setManifestId(manifest.getManifestId());
                row.setOperation(operation);
                row.setFrameworkWorkId(normalizedWorkId);
                row.setCreatedAt(now);
            }
            row.setSubmissionAttempt(submissionAttempt);
            row.setLastWorkState("ACCEPTED");
            row.setTerminal(false);
            row.setSuccessful(false);
            row.setFailureCode(null);
            row.setFailureMessage(null);
            row.setLastObservedAt(now);
            workRepository.save(row);
        }
        workRepository.flush();
    }

    private boolean claimCommand(
        Boundary boundary,
        String operation,
        String resourceKey,
        String idempotencyKey,
        String requestHash
    ) {
        String key = required(idempotencyKey, "Idempotency-Key", 128);
        Optional<DocumentCommandEntity> existing = commandRepository
            .findByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdAndReleaseIdAndOperationAndIdempotencyKey(
                boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId(), boundary.releaseId(), operation, key
            );
        if (existing.isPresent()) {
            if (!Objects.equals(existing.get().getRequestHash(), requestHash)
                || !Objects.equals(existing.get().getResourceKey(), resourceKey)) {
                throw conflict("Idempotency-Key was already used for a different document command.");
            }
            return false;
        }
        DocumentCommandEntity command = new DocumentCommandEntity();
        command.setId(uuid());
        command.setTenantId(boundary.tenantId());
        command.setCustomerId(boundary.customerId());
        command.setDeploymentId(boundary.deploymentId());
        command.setTargetProfileId(boundary.targetProfileId());
        command.setReleaseId(boundary.releaseId());
        command.setOperation(operation);
        command.setResourceKey(bounded(resourceKey, 256));
        command.setIdempotencyKey(key);
        command.setRequestHash(requestHash);
        command.setCreatedAt(now());
        commandRepository.saveAndFlush(command);
        return true;
    }

    private void restoreDeletedRegistration(
        DocumentSourceEntity source,
        SourceObject object,
        RegisterSourceCommand command
    ) {
        source.setConnectorType(connector.type().name());
        source.setConnectorBindingRef(bounded(properties.getConnector().getBindingRef(), 128));
        source.setObjectLocator(object.objectReference());
        source.setObjectLocatorDigest(DocumentConnectorSupport.sha256(object.objectReference()));
        source.setDisplayName(object.displayName());
        source.setMediaType(normalizedMediaType(object));
        source.setProviderVersionId(bounded(object.providerVersionId(), 512));
        source.setProviderEtag(bounded(object.etag(), 256));
        source.setProviderRevisionFingerprint(object.providerRevisionFingerprint());
        source.setContentFingerprint(null);
        source.setContentLength(object.contentLength());
        source.setProviderLastModified(object.lastModified());
        source.setSourceVersion(source.getSourceVersion() + 1);
        source.setActiveSourceVersion(null);
        source.setVisibility(command.visibility());
        source.setMetadataJson(writeJson(command.metadata()));
        source.setStatus(DocumentSourceEntity.Status.REGISTERED);
        source.setDeletedAt(null);
        clearFailure(source);
        source.setUpdatedAt(now());
    }

    private DocumentManifestEntity latestManifest(DocumentSourceEntity source) {
        return manifestRepository.findBySourceIdAndSourceVersion(source.getId(), source.getSourceVersion())
            .orElseGet(() -> {
                List<DocumentManifestEntity> manifests = manifestRepository
                    .findBySourceIdOrderBySourceVersionAsc(source.getId());
                return manifests.isEmpty() ? null : manifests.getLast();
            });
    }

    private RegisterSourceCommand normalize(RegisterSourceCommand command) {
        if (command == null) {
            throw badRequest("Document source registration is required.");
        }
        String datasetId = required(command.datasetId(), "datasetId", 128);
        if (!datasetId.matches("[a-z0-9][a-z0-9._-]{0,127}")) {
            throw badRequest("datasetId is invalid.");
        }
        requireAllowedDataset(datasetId);
        String reference = DocumentConnectorSupport.normalizeReference(command.objectReference());
        String visibility = StringUtils.hasText(command.visibility())
            ? required(command.visibility(), "visibility", 64)
            : "internal";
        if (!Set.of("internal", "private", "tenant").contains(visibility.toLowerCase(Locale.ROOT))) {
            throw badRequest("visibility is not allowed by the document policy.");
        }
        return new RegisterSourceCommand(
            datasetId,
            reference,
            visibility.toLowerCase(Locale.ROOT),
            normalizeMetadata(command.metadata())
        );
    }

    private String requireAllowedDataset(String value) {
        String datasetId = required(value, "datasetId", 128);
        boolean allowed = properties.getAllowedDatasetIds() != null
            && properties.getAllowedDatasetIds().stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .anyMatch(datasetId::equals);
        if (!allowed) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_DATASET_NOT_ALLOWED",
                HttpStatus.FORBIDDEN,
                "Document dataset is not enabled for this deployment."
            );
        }
        return datasetId;
    }

    private Map<String, Object> normalizeMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        if (metadata.size() > 16) {
            throw badRequest("Document metadata exceeds the configured entry limit.");
        }
        Set<String> allowed = new LinkedHashSet<>(properties.getPolicy().getAllowedMetadataKeys());
        Map<String, Object> normalized = new LinkedHashMap<>();
        metadata.forEach((key, value) -> {
            if (!StringUtils.hasText(key) || !allowed.contains(key) || SYSTEM_METADATA_KEYS.contains(key)
                || DocumentMetadataKeys.ALL.contains(key) || EXTRACTION_METADATA_KEYS.contains(key) || "originalFilename".equals(key)) {
                throw badRequest("Document metadata key is not allowed: " + bounded(key, 64));
            }
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) {
                throw badRequest("Document metadata values must be scalar.");
            }
            String safeValue = value.toString();
            if (safeValue.length() > 256) {
                throw badRequest("Document metadata value exceeds the configured boundary.");
            }
            normalized.put(key, value);
        });
        return Map.copyOf(normalized);
    }

    private SourceObject normalizeAndValidate(SourceObject object) {
        if (object == null) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_SOURCE_NOT_FOUND",
                HttpStatus.NOT_FOUND,
                "Document source was not found."
            );
        }
        String reference = DocumentConnectorSupport.normalizeReference(object.objectReference());
        String extension = DocumentConnectorSupport.extension(reference).toLowerCase(Locale.ROOT);
        boolean allowedExtension = properties.getPolicy().getAllowedExtensions().stream()
            .map(value -> value.toLowerCase(Locale.ROOT))
            .anyMatch(extension::equals);
        if (!allowedExtension) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_TYPE_UNSUPPORTED",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document source type is not supported."
            );
        }
        String mediaType = normalizedMediaType(object);
        boolean allowedMedia = properties.getPolicy().getAllowedMediaTypes().stream()
            .map(value -> value.toLowerCase(Locale.ROOT))
            .anyMatch(mediaType::equals);
        if (!allowedMedia
            || (".txt".equals(extension) && !"text/plain".equals(mediaType))
            || (".json".equals(extension) && !"application/json".equals(mediaType))) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_TYPE_UNSUPPORTED",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document media type does not match the configured document policy."
            );
        }
        if (object.contentLength() <= 0 || object.contentLength() > properties.getPolicy().getMaxSourceBytes()) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_LIMIT_EXCEEDED",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document source exceeds the configured size boundary."
            );
        }
        return new SourceObject(
            reference,
            bounded(object.displayName(), 255),
            mediaType,
            object.contentLength(),
            object.providerVersionId(),
            object.etag(),
            object.lastModified(),
            required(object.providerRevisionFingerprint(), "providerRevisionFingerprint", 64)
        );
    }

    private String normalizedMediaType(SourceObject object) {
        String value = object.mediaType();
        if (StringUtils.hasText(value)) {
            String normalized = value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
            if (!"application/octet-stream".equals(normalized)) {
                if (normalized.endsWith("+json")) {
                    return "application/json";
                }
                return normalized;
            }
        }
        return switch(DocumentConnectorSupport.extension(object.objectReference()).toLowerCase(Locale.ROOT)) {
            case ".json" -> "application/json";
            case ".pdf" -> "application/pdf";
            case ".doc" -> "application/msword";
            case ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case ".png" -> "image/png";
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".tif", ".tiff" -> "image/tiff";
            default -> "text/plain";
        };
    }

    private void enforceRegistrationLimits(Boundary boundary, long bytes) {
        long sourceCount = sourceRepository.countByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdAndStatusNot(
            boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId(), DocumentSourceEntity.Status.DELETED
        );
        if (sourceCount >= properties.getPolicy().getMaxSources()) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_SOURCE_LIMIT_EXCEEDED",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document source count exceeds the configured deployment limit."
            );
        }
        long currentBytes = sourceRepository.sumContentLengthForBoundary(
            boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId());
        if (currentBytes + bytes > properties.getPolicy().getMaxTotalIndexedBytes()) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_BYTE_LIMIT_EXCEEDED",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document source bytes exceed the configured deployment limit."
            );
        }
    }

    private DocumentSourceEntity requireSource(Boundary boundary, String sourceId) {
        String id = required(sourceId, "sourceId", 64);
        return ownedSource(boundary, id)
            .orElseThrow(() -> new EntityNotFoundException("Document source was not found."));
    }

    private Optional<DocumentSourceEntity> ownedSource(Boundary boundary, String sourceId) {
        return sourceRepository.findByIdAndTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileId(
            sourceId, boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId())
            .filter(source -> DocumentSourceScope.permits(boundary, properties, objectMapper, source));
    }

    private Optional<DocumentSourceEntity> registeredSource(Boundary boundary, String datasetId, String reference) {
        // Typed ownership also finds existing release-bearing keys without rewriting source or vector IDs.
        List<DocumentSourceEntity> candidates = sourceRepository
            .findByTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileIdAndDatasetIdAndConnectorTypeAndConnectorBindingRefAndObjectLocatorDigest(
                boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId(), datasetId,
                connector.type().name(), required(properties.getConnector().getBindingRef(), "connector bindingRef", 128),
                DocumentConnectorSupport.sha256(reference))
            .stream().filter(source -> reference.equals(source.getObjectLocator())).toList();
        if (candidates.stream().anyMatch(source -> !StringUtils.hasText(source.getConnectorScopeDigest()))) {
            throw new DocumentKnowledgeException("DOCUMENT_SOURCE_SCOPE_UNVERIFIED", HttpStatus.CONFLICT,
                "Historical document storage identity is unverified; use a fresh deployment rather than adopting its registration.");
        }
        candidates = candidates.stream()
            .filter(source -> DocumentSourceScope.permits(boundary, properties, objectMapper, source)).toList();
        if (candidates.size() > 1) {
            throw conflict("Multiple document registrations exist for this target and source binding; explicit reconciliation is required.");
        }
        return candidates.stream().findFirst();
    }

    private void requireMutable(DocumentSourceEntity source) {
        if (Set.of(
            DocumentSourceEntity.Status.INDEXING,
            DocumentSourceEntity.Status.REPLACING,
            DocumentSourceEntity.Status.DELETE_PENDING,
            DocumentSourceEntity.Status.DELETING,
            DocumentSourceEntity.Status.DELETED
        ).contains(source.getStatus())) {
            throw conflict("Document source has lifecycle work in progress or is deleted.");
        }
    }

    private Boundary requireBoundary(RuntimeResolvedIdentity identity) {
        return runtimeIdentity.requireBoundary(identity);
    }

    private void failManifest(DocumentManifestEntity manifest, String code, String message) {
        manifest.setState(DocumentManifestEntity.State.FAILED);
        manifest.setFailureCode(safeCode(code));
        manifest.setFailureMessage(safeMessage(message));
        manifest.setUpdatedAt(now());
        manifestRepository.saveAndFlush(manifest);
    }

    private void failSourcePreservingActive(DocumentSourceEntity source, String code, String message) {
        source.setStatus(source.getActiveSourceVersion() == null
            ? DocumentSourceEntity.Status.FAILED
            : DocumentSourceEntity.Status.ACTIVE);
        source.setLastFailureCode(safeCode(code));
        source.setLastFailureMessage(safeMessage(message));
        source.setUpdatedAt(now());
        sourceRepository.saveAndFlush(source);
    }

    private void markSourceDeleted(DocumentSourceEntity source) {
        source.setStatus(DocumentSourceEntity.Status.DELETED);
        source.setActiveSourceVersion(null);
        source.setDeletedAt(now());
        source.setUpdatedAt(now());
        clearFailure(source);
        sourceRepository.saveAndFlush(source);
    }

    private void clearFailure(DocumentSourceEntity source) {
        source.setLastFailureCode(null);
        source.setLastFailureMessage(null);
    }

    private SourceSummary toSummary(DocumentSourceEntity source) {
        return new SourceSummary(
            source.getId(),
            source.getDatasetId(),
            source.getDisplayName(),
            source.getObjectLocatorDigest(),
            source.getConnectorType(),
            source.getConnectorBindingRef(),
            source.getMediaType(),
            source.getContentLength(),
            source.getSourceVersion(),
            source.getActiveSourceVersion(),
            source.getProviderRevisionFingerprint(),
            safeProviderRevision(source.getProviderVersionId()),
            safeProviderRevision(source.getProviderEtag()),
            source.getProviderLastModified(),
            source.getVisibility(),
            source.getStatus().name(),
            source.getLastFailureCode(),
            source.getLastFailureMessage(),
            source.getUpdatedAt()
        );
    }

    private ManifestSummary toManifestSummary(DocumentManifestEntity manifest) {
        List<WorkSummary> work = workRepository.findByManifestIdOrderByCreatedAtAsc(manifest.getManifestId()).stream()
            .map(row -> new WorkSummary(
                row.getFrameworkWorkId(),
                row.getOperation().name(),
                row.getSubmissionAttempt(),
                row.getLastWorkState(),
                row.isTerminal(),
                row.isSuccessful(),
                row.getFailureCode(),
                row.getFailureMessage(),
                row.getLastObservedAt()
            ))
            .toList();
        return new ManifestSummary(
            manifest.getManifestId(),
            manifest.getSourceVersion(),
            manifest.getProviderRevisionFingerprint(),
            manifest.getState().name(),
            manifest.getChunkCount(),
            manifest.getAcceptedIndexWorkCount(),
            manifest.getAcceptedDeleteWorkCount(),
            manifest.getIndexSubmissionAttempt(),
            manifest.getDeleteSubmissionAttempt(),
            manifest.getDeletePurpose() == null ? null : manifest.getDeletePurpose().name(),
            readWarnings(manifest.getWarningsJson()),
            manifest.getFailureCode(),
            manifest.getFailureMessage(),
            manifest.getCreatedAt(),
            manifest.getActivatedAt(),
            manifest.getSupersededAt(),
            manifest.getDeletedAt(),
            work
        );
    }

    private OperationResult operationResult(
        DocumentSourceEntity source,
        DocumentManifestEntity manifest,
        String outcome
    ) {
        return new OperationResult(
            outcome,
            toSummary(sourceRepository.findById(source.getId()).orElse(source)),
            manifest == null ? null : toManifestSummary(
                manifestRepository.findById(manifest.getManifestId()).orElse(manifest)
            )
        );
    }

    private ChunkPreview previewChunk(DocumentIngestionChunk chunk, int limit) {
        String content = chunk.indexDocument().semanticSearchText();
        boolean truncated = content.length() > limit;
        return new ChunkPreview(
            chunk.sourceDocumentId(),
            chunk.chunkId(),
            chunk.chunkIndex(),
            chunk.chunkCount(),
            chunk.entityId(),
            truncated ? content.substring(0, limit) : content,
            chunk.contentLength(),
            truncated,
            chunk.contentFingerprint(),
            chunk.warnings(),
            chunk.indexDocument().vectorMetadata().get("pageNumber"),
            chunk.indexDocument().vectorMetadata().get("extractionMethod")
        );
    }

    private RetrievalEvidence toRetrievalEvidence(Map<String, Object> row) {
        return toRetrievalEvidence(row, 4_000);
    }

    private RetrievalEvidence toRetrievalEvidence(Map<String, Object> row, int maxCharacters) {
        if (row == null || row.isEmpty()) {
            return null;
        }
        Map<String, Object> metadata = metadata(row.get("metadata"));
        String entityId = text(row.get("id"));
        if (!StringUtils.hasText(entityId)) {
            return null;
        }
        return new RetrievalEvidence(
            entityId,
            text(metadata.get(DocumentMetadataKeys.SOURCE_ID)),
            longValue(metadata.get(DocumentMetadataKeys.SOURCE_VERSION)),
            text(metadata.get(DocumentMetadataKeys.SOURCE_NAME)),
            text(metadata.get(DocumentMetadataKeys.CHUNK_ID)),
            intValue(metadata.get(DocumentMetadataKeys.CHUNK_INDEX)),
            bounded(text(row.get("content")), maxCharacters),
            doubleValue(row.get("score")),
            Map.copyOf(metadata)
        );
    }

    private List<String> requireWorkIds(List<IndexingQueueEntry> entries, int expected) {
        if (entries == null || entries.size() != expected) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_INDEXING_ACCEPTANCE_INCOMPLETE",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document indexing queue returned incomplete acceptance evidence."
            );
        }
        List<String> ids = entries.stream()
            .map(IndexingQueueEntry::getId)
            .filter(Objects::nonNull)
            .map(String::valueOf)
            .toList();
        if (ids.size() != expected || new LinkedHashSet<>(ids).size() != expected) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_INDEXING_ACCEPTANCE_INCOMPLETE",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "Document indexing queue returned incomplete work identifiers."
            );
        }
        return ids;
    }

    private String logicalKey(Boundary boundary, String datasetId, String reference) {
        return DocumentConnectorSupport.sha256(writeJson(List.of(
            boundary.tenantId(), boundary.customerId(), boundary.deploymentId(), boundary.targetProfileId(),
            datasetId, connector.type().name(), required(properties.getConnector().getBindingRef(), "connector bindingRef", 128),
            DocumentSourceScope.storageDigest(properties, objectMapper), reference
        )));
    }

    private String datasetHandleRef(String datasetId) {
        try {
            JsonNode configured = objectMapper.readTree(properties.getDatasetHandleRefsJson());
            String handleRef = configured.path(datasetId).asText("").trim();
            if (!StringUtils.hasText(handleRef) || handleRef.length() > 512) {
                throw new IllegalStateException("Document dataset handle is missing for dataset " + datasetId + ".");
            }
            return handleRef;
        } catch (DocumentKnowledgeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new DocumentKnowledgeException(
                "DOCUMENT_DATASET_HANDLE_INVALID",
                HttpStatus.SERVICE_UNAVAILABLE,
                "Document dataset routing is not configured.",
                exception
            );
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to serialize document lifecycle evidence", exception);
        }
    }

    private Map<String, Object> readMetadata(String value) {
        if (!StringUtils.hasText(value)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(value, MAP_TYPE);
        } catch (Exception exception) {
            throw new IllegalStateException("Stored document metadata is invalid", exception);
        }
    }

    private List<DocumentIngestionWarning> readWarnings(String value) {
        if (!StringUtils.hasText(value)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(
                value,
                objectMapper.getTypeFactory().constructCollectionType(List.class, DocumentIngestionWarning.class)
            );
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private Map<String, Object> metadata(Object value) {
        if (value instanceof Map<?, ?> raw) {
            Map<String, Object> result = new LinkedHashMap<>();
            raw.forEach((key, item) -> {
                if (key != null && item != null) {
                    result.put(key.toString(), item);
                }
            });
            return result;
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            try {
                return objectMapper.readValue(text, MAP_TYPE);
            } catch (Exception ignored) {
                return Map.of();
            }
        }
        return Map.of();
    }

    private String safeProviderRevision(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return DocumentConnectorSupport.sha256(value.trim());
    }

    private String safeCode(String value) {
        return bounded(value, 128);
    }

    private String safeMessage(String value) {
        return bounded(value, 512);
    }

    private String bounded(String value, int max) {
        if (value == null) {
            return null;
        }
        String normalized = value
            .replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", " ")
            .replaceAll("\\s+", " ")
            .trim();
        return normalized.length() <= max ? normalized : normalized.substring(0, max);
    }

    private String required(String value, String name, int max) {
        if (!StringUtils.hasText(value)) {
            throw badRequest(name + " is required.");
        }
        String normalized = value.trim();
        if (normalized.length() > max) {
            throw badRequest(name + " exceeds the configured boundary.");
        }
        return normalized;
    }

    private String text(Object value) {
        return value == null ? null : value.toString();
    }

    private Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? null : Long.parseLong(value.toString());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private Integer intValue(Object value) {
        Long number = longValue(value);
        return number == null ? null : number.intValue();
    }

    private Double doubleValue(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return value == null ? null : Double.parseDouble(value.toString());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String uuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private Instant now() {
        return clock.instant();
    }

    private LocalDateTime localNow() {
        return LocalDateTime.ofInstant(now(), ZoneOffset.UTC);
    }

    private DocumentKnowledgeException badRequest(String message) {
        return new DocumentKnowledgeException("INVALID_DOCUMENT_REQUEST", HttpStatus.BAD_REQUEST, message);
    }

    private DocumentKnowledgeException conflict(String message) {
        return new DocumentKnowledgeException("DOCUMENT_LIFECYCLE_CONFLICT", HttpStatus.CONFLICT, message);
    }

    public record RegisterSourceCommand(
        String datasetId,
        String objectReference,
        String visibility,
        Map<String, Object> metadata
    ) { }

    public record DiscoveredSource(
        String objectReference,
        String displayName,
        String mediaType,
        long contentLength,
        String providerVersionDigest,
        String etagDigest,
        Instant lastModified,
        String providerRevisionFingerprint,
        String registeredSourceId
    ) { }

    public record DiscoveryResult(List<DiscoveredSource> sources, String nextCursor) { }

    public record SourceSummary(
        String sourceId,
        String datasetId,
        String displayName,
        String objectLocatorDigest,
        String connectorType,
        String connectorBindingRef,
        String mediaType,
        long contentLength,
        long candidateVersion,
        Long activeVersion,
        String providerRevisionFingerprint,
        String providerVersionDigest,
        String etagDigest,
        Instant providerLastModified,
        String visibility,
        String status,
        String failureCode,
        String failureMessage,
        Instant updatedAt
    ) { }

    public record RefreshResult(String outcome, SourceSummary source) { }

    public record SourceDetail(SourceSummary source, List<ManifestSummary> manifests) { }

    public record PreviewResult(
        String planId,
        SourceSummary source,
        int documentCount,
        int chunkCount,
        int totalContentLength,
        boolean chunksTruncated,
        List<ChunkPreview> chunks,
        List<DocumentIngestionWarning> warnings,
        ai.fabric.document.RichDocumentReader.Report extraction
    ) {
        public PreviewResult(String planId, SourceSummary source, int documentCount, int chunkCount, int totalContentLength,
            boolean chunksTruncated, List<ChunkPreview> chunks, List<DocumentIngestionWarning> warnings) {
            this(planId,source,documentCount,chunkCount,totalContentLength,chunksTruncated,chunks,warnings,null);
        }
    }

    public record ChunkPreview(
        String sourceDocumentId,
        String chunkId,
        int chunkIndex,
        int chunkCount,
        String entityId,
        String contentPreview,
        int contentLength,
        boolean truncated,
        String contentFingerprint,
        List<DocumentIngestionWarning> warnings,
        Object pageNumber,
        Object extractionMethod
    ) {
        public ChunkPreview(String sourceDocumentId,String chunkId,int chunkIndex,int chunkCount,String entityId,String contentPreview,
            int contentLength,boolean truncated,String contentFingerprint,List<DocumentIngestionWarning> warnings) {
            this(sourceDocumentId,chunkId,chunkIndex,chunkCount,entityId,contentPreview,contentLength,truncated,contentFingerprint,warnings,null,null);
        }
    }

    public record OperationResult(String outcome, SourceSummary source, ManifestSummary manifest) { }

    public record ManifestSummary(
        String manifestId,
        long sourceVersion,
        String providerRevisionFingerprint,
        String state,
        int chunkCount,
        int acceptedIndexWorkCount,
        int acceptedDeleteWorkCount,
        int indexSubmissionAttempt,
        int deleteSubmissionAttempt,
        String deletePurpose,
        List<DocumentIngestionWarning> warnings,
        String failureCode,
        String failureMessage,
        Instant createdAt,
        Instant activatedAt,
        Instant supersededAt,
        Instant deletedAt,
        List<WorkSummary> work
    ) { }

    public record WorkSummary(
        String workId,
        String operation,
        int submissionAttempt,
        String state,
        boolean terminal,
        boolean successful,
        String failureCode,
        String failureMessage,
        Instant lastObservedAt
    ) { }

    public record RetrievalProof(
        String query,
        int evidenceCount,
        List<RetrievalEvidence> evidence,
        long processingTimeMs,
        Map<String, Object> diagnostics
    ) {
        public RetrievalProof(String query, int count, List<RetrievalEvidence> evidence, long milliseconds) {
            this(query, count, evidence, milliseconds, Map.of());
        }
    }

    public record RetrievalEvidence(
        String entityId,
        String sourceId,
        Long sourceVersion,
        String sourceName,
        String chunkId,
        Integer chunkIndex,
        String content,
        Double score,
        Map<String, Object> metadata
    ) { }

    public record RetentionStatus(
        String evidenceRetention,
        String commandRetention,
        int batchSize,
        RetentionCleanupResult lastCleanup
    ) { }

    public record RetentionCleanupResult(
        String scope,
        Instant evidenceCutoff,
        Instant commandCutoff,
        long manifestsDeleted,
        long chunksDeleted,
        long workDeleted,
        long commandsDeleted,
        Instant completedAt,
        boolean customerSourceObjectsDeleted
    ) { }

    private record PreparedDocument(DocumentIngestionPlan plan, DocumentIngestionManifest manifest, String contentFingerprint,
        ai.fabric.document.RichDocumentReader.Report extraction) { }
    private record WorkEvaluation(
        boolean terminal,
        boolean successful,
        boolean failed,
        boolean empty,
        String errorCode,
        String message
    ) {
        private static WorkEvaluation success() {
            return new WorkEvaluation(true, true, false, false, null, null);
        }
        private static WorkEvaluation inProgress() {
            return new WorkEvaluation(false, false, false, false, null, null);
        }
        private static WorkEvaluation emptyEvaluation() {
            return new WorkEvaluation(false, false, false, true, null, null);
        }
        private static WorkEvaluation failure(String code, String message) {
            return new WorkEvaluation(
                true,
                false,
                true,
                false,
                StringUtils.hasText(code) ? code : "INDEXING_WORK_FAILED",
                StringUtils.hasText(message) ? message : "Document indexing work requires operator review."
            );
        }
    }
}
