package com.ai.fabric.runtime.documents;

import com.ai.fabric.runtime.documents.DocumentRuntimeIdentity.Boundary;
import com.ai.fabric.runtime.documents.entity.DocumentSourceEntity;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The manifest is mounted privately; its digest comes from the reviewed storage binding, never the upload. */
final class ApprovedS3Documents {
    private static final int MAX_BYTES = 512 * 1024;
    private static final ObjectMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
            DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
            DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .build();

    record Manifest(int schemaVersion, JsonNode owner, String bindingRef, String bucket, String region, String prefix,
                    String datasetId, List<Entry> documents) { }

    record Entry(String reference, String versionId, String etag, long size, String sha256,
                 boolean publicApproved, DocumentPreparation.Processing processing) {
        void verify(String version, String tag, Long length) {
            if (!versionId.equals(version) || !etag.equals(tag) || length == null || size != length) throw changed();
        }

        boolean permits(String visibility, Map<String, ?> metadata) {
            if (!"tenant".equals(visibility) || metadata == null) return false;
            return publicationMatches(metadata)
                && metadata.keySet().stream().allMatch(Set.of("publicationStatus", "sourceCategory")::contains)
                && (!metadata.containsKey("sourceCategory") || "customer-document".equals(metadata.get("sourceCategory")));
        }

        boolean publicationMatches(Map<String, ?> metadata) {
            return publicApproved ? "PUBLIC_APPROVED".equals(metadata.get("publicationStatus"))
                : !metadata.containsKey("publicationStatus");
        }
    }

    private final Path path;
    private final String digest;
    private final Map<String, Object> owner;
    private final String dataset;
    private final Map<String, Entry> entries;

    private ApprovedS3Documents(Path path, String digest, Manifest manifest, Map<String, Object> owner, Map<String, Entry> entries) {
        this.path = path;
        this.digest = digest;
        this.owner = owner;
        dataset = manifest.datasetId();
        this.entries = Map.copyOf(entries);
    }

    static ApprovedS3Documents load(DocumentKnowledgeProperties properties, DocumentRuntimeIdentity identity) {
        var connector = properties.getConnector();
        var s3 = connector.getS3();
        String file = s3.getApprovedManifestPath();
        String digest = s3.getApprovedManifestSha256();
        if (file == null && digest == null) return null;
        try {
            if (connector.getType() != DocumentKnowledgeProperties.ConnectorType.S3_COMPATIBLE_OBJECT_STORAGE
                || !valid(file, 4096) || digest == null || !digest.matches("[a-f0-9]{64}")
                || !s3.isObjectVersioningAvailable() || (s3.getEndpoint() != null && !s3.getEndpoint().isBlank()))
                throw unavailable();
            Path path = Path.of(file);
            var manifest = JSON.readValue(verifiedBytes(path, digest), Manifest.class);
            var policy = properties.getPolicy();
            var boundary = identity.requireConfiguredBoundary();
            // A legacy approval must never silently expand to other releases. V2 deliberately
            // owns the selection at the same tenant/customer/Brain/target as ordinary documents.
            var owner = switch (manifest.schemaVersion()) {
                case 1 -> boundary.metadata();
                case 2 -> boundary.ownerMetadata();
                default -> throw unavailable();
            };
            if (!manifest.owner().equals(JSON.valueToTree(owner))
                || !valid(manifest.bindingRef(), 128) || !manifest.bindingRef().equals(connector.getBindingRef())
                || !valid(manifest.bucket(), 63) || !manifest.bucket().equals(s3.getBucket())
                || !valid(manifest.region(), 64) || !manifest.region().equals(s3.getRegion())
                || !valid(manifest.prefix(), 1024)
                || !manifest.prefix().equals(DocumentConnectorSupport.normalizePrefix(s3.getPrefix()))
                || !manifest.datasetId().matches("[a-z0-9][a-z0-9._-]{0,127}")
                || !properties.getAllowedDatasetIds().contains(manifest.datasetId())
                || manifest.documents().isEmpty() || manifest.documents().size() > Math.min(policy.getMaxSources(), 200))
                throw unavailable();
            Map<String, Entry> entries = new LinkedHashMap<>();
            for (Entry entry : manifest.documents()) {
                String reference = entry.reference();
                if (!reference.equals(DocumentConnectorSupport.normalizeReference(reference))
                    || !(manifest.prefix() + reference).equals(DocumentConnectorSupport.normalizeReference(manifest.prefix() + reference))
                    || policy.getAllowedExtensions().stream().noneMatch(DocumentConnectorSupport.extension(reference)::equalsIgnoreCase)
                    || !valid(entry.versionId(), 512) || "null".equalsIgnoreCase(entry.versionId())
                    || !valid(entry.etag(), 256) || "*".equals(entry.etag()) || entry.etag().contains(",")
                    || !entry.sha256().matches("[a-f0-9]{64}") || entry.size() <= 0 || entry.size() > policy.getMaxSourceBytes()
                    || entries.putIfAbsent(reference, entry) != null) throw unavailable();
                for (String language : entry.processing().ocrLanguage().split("\\+"))
                    if (!properties.getOcrLanguages().contains(language)) throw unavailable();
            }
            return new ApprovedS3Documents(path, digest, manifest, owner, entries);
        } catch (IOException | RuntimeException invalid) {
            // Parsing errors may contain private paths and values.
            throw unavailable();
        }
    }

    private static boolean valid(String value, int limit) {
        return value != null && !value.isBlank() && value.equals(value.strip()) && value.length() <= limit
            && value.chars().noneMatch(Character::isISOControl);
    }

    private static byte[] verifiedBytes(Path path, String digest) {
        if (!path.isAbsolute() || !path.equals(path.normalize()) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw unavailable();
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES || !digest.equals(DocumentConnectorSupport.sha256(bytes))) throw unavailable();
            return bytes;
        } catch (IOException failure) {
            throw unavailable();
        }
    }

    Set<String> references() { return entries.keySet(); }
    String digest() { return digest; }

    boolean matchesEvidence(DocumentSourceEntity source, Map<String, ?> metadata) {
        // Called after permits has revalidated the approval scope, file digest and source row.
        var entry = entries.get(source.getObjectLocator());
        return entry != null && entry.publicationMatches(metadata);
    }

    Entry require(String reference) {
        verifiedBytes(path, digest);
        Entry entry = entries.get(reference);
        if (entry == null) throw forbidden();
        return entry;
    }

    Entry registration(Boundary boundary, DocumentKnowledgeService.RegisterSourceCommand command) {
        Entry entry = require(command.objectReference());
        if (!matches(boundary) || !dataset.equals(command.datasetId())
            || !entry.permits(command.visibility(), command.metadata())) throw forbidden();
        return entry;
    }

    private boolean matches(Boundary boundary) {
        return owner.equals(owner.containsKey("releaseId") ? boundary.metadata() : boundary.ownerMetadata());
    }

    boolean permits(Boundary boundary, DocumentSourceEntity source, ObjectMapper mapper) {
        try {
            if (!matches(boundary) || (owner.containsKey("releaseId") && !boundary.releaseId().equals(source.getReleaseId()))
                || !dataset.equals(source.getDatasetId())) return false;
            Entry entry = require(source.getObjectLocator());
            entry.verify(source.getProviderVersionId(), source.getProviderEtag(), source.getContentLength());
            return entry.permits(source.getVisibility(), mapper.readValue(source.getMetadataJson(), Map.class))
                && entry.processing().equals(mapper.readValue(source.getPreparationJson(), DocumentPreparation.class).processing());
        } catch (IOException | RuntimeException denied) {
            return false;
        }
    }

    static DocumentKnowledgeException unavailable() {
        return new DocumentKnowledgeException("DOCUMENT_APPROVAL_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
            "The approved document selection is unavailable or does not match this deployment.");
    }

    static DocumentKnowledgeException forbidden() {
        return new DocumentKnowledgeException("DOCUMENT_APPROVAL_REQUIRED", HttpStatus.FORBIDDEN,
            "This operation is not approved for the current document selection.");
    }

    static DocumentKnowledgeException changed() {
        return new DocumentKnowledgeException("DOCUMENT_SOURCE_CHANGED", HttpStatus.CONFLICT,
            "The document does not match the approved version.");
    }
}
