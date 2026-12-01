package com.ai.fabric.runtime.documents;

import com.ai.fabric.runtime.auth.RuntimeAuthContext;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class DocumentUploadServiceTest {
    @TempDir Path root;
    DocumentKnowledgeProperties properties;
    DocumentUploadService service;
    MountedFolderDocumentSourceConnector connector;
    RuntimeResolvedIdentity caller(String customer) {
        return RuntimeResolvedIdentity.builder().authContext(RuntimeAuthContext.builder()
            .tenantId("tenant").customerId(customer).deploymentId("brain").build()).build();
    }
    @BeforeEach void setup() throws Exception {
        Files.createDirectory(root.resolve("_uploads"));
        properties = new DocumentKnowledgeProperties(); properties.setUploadEnabled(true);
        properties.getConnector().setType(DocumentKnowledgeProperties.ConnectorType.MOUNTED_FOLDER);
        properties.getConnector().getMountedFolder().setRoot(root.toString());
        properties.getPolicy().setAllowedExtensions(List.of(".txt", ".json"));
        var temporary = new DocumentTemporaryFileManager(root.resolve("temp"), Duration.ofHours(1), Clock.systemUTC());
        connector = new MountedFolderDocumentSourceConnector(root, "binding", properties.getPolicy(), temporary);
        service = new DocumentUploadService(properties, new DocumentRuntimeIdentity("tenant", "customer", "brain", "target", "release"), connector, new ObjectMapper());
    }
    DocumentUploadService.Request request(String filename, String content) {
        return new DocumentUploadService.Request("document-knowledge", filename, Base64.getEncoder().encodeToString(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    @Test void storesDiscoverableImmutableFileWithoutIndexingOrChangingImportedFiles() throws Exception {
        Files.writeString(root.resolve("import.txt"), "original");
        var receipt = service.upload(caller("customer"), request("policy.txt", "Approved hours 11 to 17"), "operation-key-123");
        assertThat(receipt.indexed()).isFalse();
        assertThat(Files.readString(root.resolve(receipt.objectReference()))).isEqualTo("Approved hours 11 to 17");
        assertThat(connector.discover(null, 10).objects()).extracting(DocumentSourceConnector.SourceObject::objectReference).contains(receipt.objectReference());
        assertThat(service.upload(caller("customer"), request("policy.txt", "Approved hours 11 to 17"), "operation-key-123")).isEqualTo(receipt);
        assertThatThrownBy(() -> service.upload(caller("customer"), request("policy.txt", "different"), "operation-key-123")).hasMessageContaining("OPERATION_CHANGED");
        assertThat(Files.readString(root.resolve("import.txt"))).isEqualTo("original");
    }
    @Test void foreignCustomerAndDatasetAreDeniedBeforeFileCreation() throws Exception {
        assertThatThrownBy(() -> service.upload(caller("foreign"), request("policy.txt", "data"), "operation-key-123")).hasMessageContaining("does not belong");
        var request = new DocumentUploadService.Request("foreign-dataset", "policy.txt", "YWJj");
        assertThatThrownBy(() -> service.upload(caller("customer"), request, "operation-key-123")).hasMessageContaining("DATASET_NOT_ALLOWED");
        try (var files = Files.list(root.resolve("_uploads"))) { assertThat(files.count()).isZero(); }
    }
    @Test void rejectsTraversalTypesEncodingAndOversizedInput() {
        for (var name : List.of("../escape.txt", "sub/file.txt", "sub\\file.txt", ".receipt", "program.exe"))
            assertThatThrownBy(() -> service.upload(caller("customer"), request(name, "data"), "operation-key-123")).isInstanceOf(DocumentKnowledgeException.class);
        assertThatThrownBy(() -> service.upload(caller("customer"), new DocumentUploadService.Request("document-knowledge", "policy.txt", "???"), "operation-key-123")).hasMessageContaining("ENCODING_INVALID");
        assertThatThrownBy(() -> service.upload(caller("customer"), request("large.txt", "a".repeat(DocumentUploadService.MAX_BYTES + 1)), "operation-key-123")).hasMessageContaining("ENCODING_INVALID");
        assertThatThrownBy(() -> service.upload(caller("customer"), request("bad.json", "{oops"), "operation-key-123")).hasMessageContaining("TEXT_INVALID");
    }
    @Test void uploadIsOptInAndCannotWriteIntoS3OrSymlinkedVolumes() throws Exception {
        properties.setUploadEnabled(false); assertThat(service.status(caller("customer")).enabled()).isFalse();
        properties.setUploadEnabled(true); properties.getConnector().setType(DocumentKnowledgeProperties.ConnectorType.S3_COMPATIBLE_OBJECT_STORAGE);
        assertThat(service.status(caller("customer")).enabled()).isFalse();
        properties.getConnector().setType(DocumentKnowledgeProperties.ConnectorType.MOUNTED_FOLDER);
        Files.delete(root.resolve("_uploads")); Files.createSymbolicLink(root.resolve("_uploads"), Files.createDirectory(root.resolve("foreign-volume")));
        assertThat(service.status(caller("customer")).enabled()).isFalse();
        assertThatThrownBy(() -> service.upload(caller("customer"), request("policy.txt", "data"), "operation-key-123")).hasMessageContaining("NOT_AVAILABLE");
    }
    @Test void storageAllowanceIsEnforcedBeforeAddingAnotherFile() {
        properties.getPolicy().setMaxSources(1);
        service.upload(caller("customer"), request("first.txt", "approved"), "operation-key-1");
        assertThatThrownBy(() -> service.upload(caller("customer"), request("second.txt", "approved"), "operation-key-2")).hasMessageContaining("STORAGE_LIMIT");
    }
    @Test void readinessAdvertisesTheStricterPublishedSourceSizeLimit() {
        properties.getPolicy().setMaxSourceBytes(1024);
        assertThat(service.status(caller("customer")).maxBytes()).isEqualTo(1024);
        assertThatThrownBy(() -> service.upload(caller("customer"), request("large.txt", "a".repeat(1025)), "operation-key-123")).hasMessageContaining("ENCODING_INVALID");
    }
}
