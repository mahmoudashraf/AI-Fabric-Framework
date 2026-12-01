package com.ai.fabric.runtime.documents;

import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Creates files only in the dedicated writable child volume; imported host files stay read-only. */
@Service
@ConditionalOnProperty(prefix = "loomai.documents", name = "enabled", havingValue = "true")
public class DocumentUploadService {
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    private final DocumentKnowledgeProperties properties;
    private final DocumentRuntimeIdentity identity;
    private final DocumentSourceConnector connector;
    private final ObjectMapper mapper;

    public DocumentUploadService(DocumentKnowledgeProperties properties, DocumentRuntimeIdentity identity,
                                 DocumentSourceConnector connector, ObjectMapper mapper) {
        this.properties = properties; this.identity = identity; this.connector = connector; this.mapper = mapper;
    }

    public Status status(RuntimeResolvedIdentity caller) {
        identity.requireBoundary(caller);
        boolean enabled = properties.isUploadEnabled()
            && properties.getConnector().getType() == DocumentKnowledgeProperties.ConnectorType.MOUNTED_FOLDER;
        boolean writable = false;
        if (enabled) try { writable = Files.isWritable(root()); } catch (RuntimeException ignored) { }
        return new Status(enabled && writable, (int)Math.min(MAX_BYTES, properties.getPolicy().getMaxSourceBytes()), properties.getPolicy().getAllowedExtensions(),
            enabled && writable ? null : "Install a compatible bundle with its dedicated document-upload volume, or upload files to your configured source directly.");
    }

    public synchronized Receipt upload(RuntimeResolvedIdentity caller, Request request, String operationKey) {
        identity.requireBoundary(caller);
        if (!status(caller).enabled()) throw failure(HttpStatus.CONFLICT, "DOCUMENT_UPLOAD_NOT_AVAILABLE");
        if (operationKey == null || !operationKey.matches("[A-Za-z0-9_.:-]{8,160}"))
            throw failure(HttpStatus.BAD_REQUEST, "DOCUMENT_UPLOAD_OPERATION_KEY_REQUIRED");
        if (request == null || request.datasetId() == null || !properties.getAllowedDatasetIds().contains(request.datasetId()))
            throw failure(HttpStatus.FORBIDDEN, "DOCUMENT_DATASET_NOT_ALLOWED");
        String filename = request.filename();
        if (filename == null || filename.length() > 180 || filename.startsWith(".")
            || filename.contains("/") || filename.contains("\\") || filename.chars().anyMatch(c -> c < 32 || c == 127))
            throw failure(HttpStatus.BAD_REQUEST, "DOCUMENT_UPLOAD_FILENAME_INVALID");
        int dot = filename.lastIndexOf('.');
        String extension = dot < 0 ? "" : filename.substring(dot).toLowerCase(Locale.ROOT);
        if (!properties.getPolicy().getAllowedExtensions().contains(extension))
            throw failure(HttpStatus.BAD_REQUEST, "DOCUMENT_UPLOAD_TYPE_NOT_ALLOWED");
        byte[] bytes;
        try {
            if (request.contentBase64() == null || request.contentBase64().length() > ((MAX_BYTES + 2) / 3) * 4)
                throw new IllegalArgumentException();
            bytes = Base64.getDecoder().decode(request.contentBase64());
            if (bytes.length == 0 || bytes.length > Math.min(MAX_BYTES, properties.getPolicy().getMaxSourceBytes()))
                throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) { throw failure(HttpStatus.BAD_REQUEST, "DOCUMENT_UPLOAD_SIZE_OR_ENCODING_INVALID"); }
        if (Set.of(".txt", ".json").contains(extension)) try {
            StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
            if (".json".equals(extension)) mapper.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(bytes);
        } catch (Exception invalid) { throw failure(HttpStatus.BAD_REQUEST, "DOCUMENT_UPLOAD_TEXT_INVALID"); }
        Path root = root();
        String operation = DocumentConnectorSupport.sha256(operationKey);
        String fingerprint = DocumentConnectorSupport.sha256(request.datasetId() + "|" + filename + "|" + hash(bytes));
        Path directory = root.resolve(operation);
        try {
            // One immutable filename/content receipt per operation; never overwrite a prior upload.
            if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
                Path receipt = directory.resolve(".receipt"), file = directory.resolve(filename);
                if (Files.isSymbolicLink(directory) || !Files.isRegularFile(receipt, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(receipt) != 64 || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(file) != bytes.length || !fingerprint.equals(Files.readString(receipt)))
                    throw failure(HttpStatus.CONFLICT, "DOCUMENT_UPLOAD_OPERATION_CHANGED_OR_INCOMPLETE");
            } else {
                try (var files = Files.walk(root)) {
                    var all = files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && !p.getFileName().toString().startsWith(".")).toList();
                    long size = 0; for (var file : all) size += Files.size(file);
                    if (all.size() >= properties.getPolicy().getMaxSources()
                        || size + bytes.length > properties.getPolicy().getMaxTotalIndexedBytes())
                        throw failure(HttpStatus.CONFLICT, "DOCUMENT_UPLOAD_STORAGE_LIMIT");
                }
                Files.createDirectory(directory);
                Files.write(directory.resolve(filename), bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                Files.writeString(directory.resolve(".receipt"), fingerprint, StandardOpenOption.CREATE_NEW);
            }
            String reference = "_uploads/" + operation + "/" + filename;
            var source = connector.stat(reference);
            if (!hash(Files.readAllBytes(directory.resolve(filename))).equals(hash(bytes)))
                throw failure(HttpStatus.CONFLICT, "DOCUMENT_UPLOAD_CONTENT_CHANGED");
            return new Receipt(request.datasetId(), source.objectReference(), source.displayName(), source.contentLength(), hash(bytes), false);
        } catch (DocumentKnowledgeException invalid) { throw invalid; }
        catch (Exception invalid) { throw failure(HttpStatus.CONFLICT, "DOCUMENT_UPLOAD_STORAGE_UNAVAILABLE"); }
    }

    private Path root() {
        try {
            Path parent = Path.of(properties.getConnector().getMountedFolder().getRoot()).toAbsolutePath().normalize();
            Path root = parent.resolve("_uploads");
            if (Files.isSymbolicLink(parent) || Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !root.toRealPath().startsWith(parent.toRealPath())) throw new IllegalArgumentException();
            return root;
        } catch (Exception invalid) { throw failure(HttpStatus.CONFLICT, "DOCUMENT_UPLOAD_VOLUME_UNAVAILABLE"); }
    }
    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception invalid) { throw new IllegalStateException(invalid); }
    }
    private static DocumentKnowledgeException failure(HttpStatus status, String code) {
        return new DocumentKnowledgeException(code, status, code);
    }
    public record Request(String datasetId, String filename, String contentBase64) { }
    public record Status(boolean enabled, int maxBytes, List<String> extensions, String message) { }
    public record Receipt(String datasetId, String objectReference, String displayName, long sizeBytes, String sha256, boolean indexed) { }
}
