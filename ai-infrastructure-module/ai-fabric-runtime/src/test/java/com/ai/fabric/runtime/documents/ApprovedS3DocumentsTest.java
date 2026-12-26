package com.ai.fabric.runtime.documents;

import com.ai.fabric.runtime.documents.ApprovedS3Documents.Entry;
import com.ai.fabric.runtime.documents.ApprovedS3Documents.Manifest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApprovedS3DocumentsTest {
    @TempDir Path root;

    @Test void releaseIndependentSelectionRequiresAnExplicitFullBrainBoundary() throws Exception {
        var properties = new DocumentKnowledgeProperties();
        var later = new DocumentRuntimeIdentity("tenant-a", "customer-a", "deployment-a", "staging", "release-b");
        var legacy = new ExactFiles(root, properties);
        assertThatThrownBy(() -> ApprovedS3Documents.load(properties, later)).isInstanceOf(DocumentKnowledgeException.class);
        var files = new ExactFiles(root, properties, 2);
        var stable = ApprovedS3Documents.load(properties, later);
        assertThat(stable.digest()).isEqualTo(ApprovedS3Documents.load(properties, files.identity).digest());
        for (var foreign : List.of(
            new DocumentRuntimeIdentity("other", "customer-a", "deployment-a", "staging", "release-b"),
            new DocumentRuntimeIdentity("tenant-a", "other", "deployment-a", "staging", "release-b"),
            new DocumentRuntimeIdentity("tenant-a", "customer-a", "other", "staging", "release-b"),
            new DocumentRuntimeIdentity("tenant-a", "customer-a", "deployment-a", "production", "release-b"))) {
            assertThatThrownBy(() -> ApprovedS3Documents.load(properties, foreign)).isInstanceOf(DocumentKnowledgeException.class);
        }
        var mapper = new ObjectMapper();
        var source = mapper.readTree(Files.readAllBytes(files.manifest));
        assertThat(source.path("owner").has("releaseId")).isFalse();
        for (var fault : List.of("extra", "releaseId", "missing", "legacy", "unknown")) {
            var altered = (com.fasterxml.jackson.databind.node.ObjectNode) source.deepCopy();
            switch (fault) {
                case "missing" -> altered.withObject("/owner").remove("customerId");
                case "legacy" -> altered.put("schemaVersion", 1);
                case "unknown" -> altered.put("schemaVersion", 3);
                default -> altered.withObject("/owner").put(fault, "release-b");
            }
            byte[] bytes = mapper.writeValueAsBytes(altered);
            Files.write(files.manifest, bytes);
            properties.getConnector().getS3().setApprovedManifestSha256(DocumentConnectorSupport.sha256(bytes));
            assertThatThrownBy(() -> ApprovedS3Documents.load(properties, later)).isInstanceOf(DocumentKnowledgeException.class);
        }
        verifyNoInteractions(legacy.client, files.client);
    }

    @Test void exactModeRequiresExplicitReaderCredentialsEvenOnAConfiguredHost() throws Exception {
        var properties = new DocumentKnowledgeProperties();
        var files = new ExactFiles(root, properties);
        var config = new DocumentConnectorConfiguration();
        assertThatThrownBy(() -> config.documentSourceConnector(properties, files.temp, files.identity))
            .isInstanceOf(DocumentKnowledgeException.class);
        var s3 = properties.getConnector().getS3();
        s3.setAccessKey("fixture");
        assertThatThrownBy(() -> config.documentSourceConnector(properties, files.temp, files.identity))
            .isInstanceOf(DocumentKnowledgeException.class);
        s3.setSecretKey("fictional");
        try (var managed = config.documentSourceConnector(properties, files.temp, files.identity)) {
            assertThat(managed).isInstanceOf(S3DocumentSourceConnector.class);
            assertThatThrownBy(() -> managed.discover(null, 1)).isInstanceOf(DocumentKnowledgeException.class);
        }
    }

    @Test void sdkSendsOnlySignedVersionSpecificConditionalRequestsToALocalEndpoint() throws Exception {
        var properties = new DocumentKnowledgeProperties();
        var files = new ExactFiles(root, properties);
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var seen = new java.util.concurrent.ConcurrentLinkedQueue<String>();
        server.createContext("/", exchange -> {
            try (exchange) {
                var uri = exchange.getRequestURI();
                String method = exchange.getRequestMethod();
                var entry = files.documents.stream().filter(row -> uri.getPath().equals("/test-documents/private-folder/" + row.reference()))
                    .findFirst().orElse(null);
                var headers = exchange.getRequestHeaders();
                if (entry == null || !List.of("HEAD", "GET").contains(method)
                    || !("versionId=" + entry.versionId()).equals(uri.getQuery())
                    || !entry.etag().equals(headers.getFirst("If-Match")) || headers.getFirst("Authorization") == null) {
                    seen.add("denied");
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                seen.add(method + " " + entry.reference());
                exchange.getResponseHeaders().set("ETag", entry.etag());
                exchange.getResponseHeaders().set("x-amz-version-id", entry.versionId());
                exchange.getResponseHeaders().set("Content-Length", Long.toString(entry.size()));
                if ("HEAD".equals(method)) exchange.sendResponseHeaders(200, -1);
                else {
                    exchange.sendResponseHeaders(200, entry.size());
                    exchange.getResponseBody().write(files.body(entry.reference()));
                }
            }
        });
        server.start();
        try (var sdk = S3Client.builder().region(software.amazon.awssdk.regions.Region.EU_NORTH_1)
                .endpointOverride(java.net.URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .credentialsProvider(software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(
                    software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create("fixture", "fictional")))
                .httpClientBuilder(software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient.builder())
                .forcePathStyle(true).build()) {
            var connector = new S3DocumentSourceConnector(sdk, "test-documents", "private-folder/", "dsh-test-binding",
                true, properties.getPolicy(), files.temp, ApprovedS3Documents.load(properties, files.identity));
            assertThat(connector.status().ready()).as("inspected %s", seen).isTrue();
            assertThat(seen).containsExactlyInAnyOrderElementsOf(files.documents.stream().map(e -> "HEAD " + e.reference()).toList());
            for (var file : files.documents) {
                try (var download = connector.materialize(connector.stat(file.reference()))) {
                    assertThat(download.contentFingerprint()).isEqualTo(file.sha256());
                }
            }
            assertThat(seen).hasSize(56).doesNotContain("denied");
            assertThat(seen.stream().filter(call -> call.startsWith("GET "))).hasSize(14);
        } finally {
            server.stop(0);
        }
    }


    @Test void readinessChecksAllFourteenPinsWithoutListingOrDownloading() throws Exception {
        var files = new ExactFiles(root, new DocumentKnowledgeProperties());
        var connector = files.connector();
        assertThat(connector.status().ready()).isTrue();
        assertThat(files.inspected).containsExactlyInAnyOrderElementsOf(files.documents);
        assertThat(files.downloaded).isEmpty();
        for (var entry : files.documents) {
            try (var materialized = connector.materialize(connector.stat(entry.reference()))) {
                assertThat(materialized.contentFingerprint()).isEqualTo(entry.sha256());
                assertThat(Files.readAllBytes(materialized.path())).isEqualTo(files.body(entry.reference()));
            }
        }
        assertThat(files.downloaded).containsExactlyElementsOf(files.documents);
        assertThat(files.temp.root()).isEmptyDirectory();
        verify(files.client, never()).listObjectsV2(any(ListObjectsV2Request.class));
    }

    @Test void outOfScopeAndDiscoveryCannotReachStorage() throws Exception {
        var files = new ExactFiles(root, new DocumentKnowledgeProperties());
        var connector = files.connector();
        assertThatThrownBy(() -> connector.discover(null, 1)).isInstanceOf(DocumentKnowledgeException.class);
        for (String key : List.of("other.txt", "one/../file-1.txt", "/file-1.txt", "file-15.txt"))
            assertThatThrownBy(() -> connector.stat(key)).isInstanceOf(DocumentKnowledgeException.class);
        verifyNoInteractions(files.client);
    }

    @ParameterizedTest @ValueSource(strings = {"denied", "missing", "version", "etag", "size"})
    void oneUnverifiableObjectFailsTheEntireProbe(String fault) throws Exception {
        var files = new ExactFiles(root, new DocumentKnowledgeProperties());
        files.fault = fault;
        var connector = files.connector();
        var status = connector.status();
        assertThat(status.ready()).isFalse();
        assertThat(status.errorCode()).isEqualTo("DOCUMENT_CONNECTOR_UNAVAILABLE");
        assertThat(status.toString()).doesNotContain("file-3", "private-folder");
        assertThatThrownBy(() -> connector.stat("file-3.txt")).isInstanceOf(DocumentKnowledgeException.class);
        assertThat(files.downloaded).isEmpty();
        verify(files.client, never()).listObjectsV2(any(ListObjectsV2Request.class));
    }

    @ParameterizedTest @ValueSource(strings = {"get-version", "get-etag", "get-size", "corrupt", "short"})
    void changedDownloadCannotReachIndexingOrLeaveAFile(String fault) throws Exception {
        var files = new ExactFiles(root, new DocumentKnowledgeProperties());
        var connector = files.connector();
        var source = connector.stat("file-3.txt");
        files.fault = fault;
        assertThatThrownBy(() -> connector.materialize(source)).isInstanceOf(DocumentKnowledgeException.class);
        assertThat(files.downloaded).hasSize(1);
        assertThat(files.temp.root()).isEmptyDirectory();
    }

    @Test void removingOrChangingTheManifestRevokesAlreadyInspectedSources() throws Exception {
        var files = new ExactFiles(root, new DocumentKnowledgeProperties());
        var connector = files.connector();
        var source = connector.stat("file-0.txt");
        Files.writeString(files.manifest, "{}");
        assertThatThrownBy(() -> connector.materialize(source)).isInstanceOf(DocumentKnowledgeException.class);
        Files.delete(files.manifest);
        assertThat(connector.status().ready()).isFalse();
        assertThatThrownBy(() -> connector.discover(null, 5)).isInstanceOf(DocumentKnowledgeException.class);
        assertThat(files.downloaded).isEmpty();
        assertThat(files.inspected).hasSize(1);
    }

    @ParameterizedTest @ValueSource(strings = {"tenantId", "customerId", "deploymentId", "targetProfileId", "releaseId",
        "bindingRef", "bucket", "region", "prefix", "datasetId", "empty", "duplicate", "traversal", "missing-flag",
        "missing-processing", "unexpected", "missing-file", "unset-path", "unset-digest", "wrong-digest", "duplicate-key",
        "wrong-version", "blank-etag", "bad-size", "bad-hash", "endpoint", "unversioned", "oversize", "symlink", "mounted"})
    void invalidReviewCannotDowngradeToFolderDiscovery(String fault) throws Exception {
        var properties = new DocumentKnowledgeProperties();
        var files = new ExactFiles(root, properties);
        var s3 = properties.getConnector().getS3();
        s3.setAccessKey("fixture");
        s3.setSecretKey("fictional");
        var json = new ObjectMapper();
        var doc = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(files.manifest));
        var rows = doc.withArray("documents");
        var first = (com.fasterxml.jackson.databind.node.ObjectNode) rows.get(0);
        switch (fault) {
            case "tenantId", "customerId", "deploymentId", "targetProfileId", "releaseId" -> doc.withObject("/owner").put(fault, "other");
            case "empty" -> rows.removeAll();
            case "duplicate" -> rows.add(first);
            case "traversal" -> first.put("reference", "../secret.txt");
            case "missing-flag" -> first.remove("publicApproved");
            case "missing-processing" -> first.remove("processing");
            case "wrong-version" -> first.put("versionId", "null");
            case "blank-etag" -> first.put("etag", "");
            case "bad-size" -> first.put("size", 0);
            case "bad-hash" -> first.put("sha256", "bogus");
            case "endpoint" -> s3.setEndpoint("https://other.example");
            case "unversioned" -> s3.setObjectVersioningAvailable(false);
            case "mounted" -> properties.getConnector().setType(DocumentKnowledgeProperties.ConnectorType.MOUNTED_FOLDER);
            default -> { if (List.of("bindingRef", "region", "bucket", "prefix", "datasetId", "unexpected").contains(fault))
                doc.put(fault, "other"); }
        }
        String data = json.writeValueAsString(doc);
        if ("duplicate-key".equals(fault)) data = "{\"schemaVersion\":1," + data.substring(1);
        if ("oversize".equals(fault)) data = data + " ".repeat(512 * 1024);
        Files.writeString(files.manifest, data);
        s3.setApprovedManifestSha256(DocumentConnectorSupport.sha256(data));
        switch (fault) {
            case "missing-file" -> Files.delete(files.manifest);
            case "unset-path" -> s3.setApprovedManifestPath(null);
            case "unset-digest" -> s3.setApprovedManifestSha256(null);
            case "wrong-digest" -> s3.setApprovedManifestSha256("0".repeat(64));
            case "symlink" -> s3.setApprovedManifestPath(Files.createSymbolicLink(root.resolve("link"), files.manifest).toString());
        }
        assertThatThrownBy(() -> new DocumentConnectorConfiguration().documentSourceConnector(
            properties, files.temp, files.identity)).isInstanceOf(DocumentKnowledgeException.class)
            .hasMessageNotContaining("private-folder").hasMessageNotContaining("file-");
        verifyNoInteractions(files.client);
    }
}

final class ExactFiles {
    final DocumentRuntimeIdentity identity = new DocumentRuntimeIdentity("tenant-a", "customer-a", "deployment-a", "staging", "release-a");
    final Path manifest;
    final DocumentKnowledgeProperties properties;
    final List<Entry> inspected = new ArrayList<>(), downloaded = new ArrayList<>();
    final List<Entry> documents;
    final DocumentTemporaryFileManager temp;
    final S3Client client;
    String fault = "";

    ExactFiles(Path root, DocumentKnowledgeProperties properties) throws IOException {
        this(root, properties, 1);
    }

    ExactFiles(Path root, DocumentKnowledgeProperties properties, int schema) throws IOException {
        this.properties = properties;
        temp = new DocumentTemporaryFileManager(root.resolve("isolated"), Duration.ofHours(1), Clock.systemUTC());
        temp.initialize();
        var connector = properties.getConnector();
        connector.setType(DocumentKnowledgeProperties.ConnectorType.S3_COMPATIBLE_OBJECT_STORAGE);
        connector.setBindingRef("dsh-test-binding");
        properties.getPolicy().setAllowedMetadataKeys(List.of("sourceCategory", "publicationStatus"));
        var s3 = connector.getS3();
        s3.setObjectVersioningAvailable(true);
        s3.setBucket("test-documents");
        s3.setRegion("eu-north-1");
        s3.setPrefix("private-folder/");
        documents = IntStream.range(0, 14).mapToObj(n -> {
            String key = "file-" + n + ".txt";
            var defaults = DocumentPreparation.Processing.defaults();
            var processing = n < 12 ? defaults : new DocumentPreparation.Processing(400, 60, 100, 5,
                defaults.ocrMode(), "eng", 150);
            return new Entry(key, "approved-" + n, "\"tag-" + n + "\"", body(key).length,
                DocumentConnectorSupport.sha256(body(key)), n < 12, processing);
        }).toList();
        var owner = identity.requireConfiguredBoundary();
        var review = new Manifest(schema, new ObjectMapper().valueToTree(schema == 2 ? owner.ownerMetadata() : owner.metadata()),
            connector.getBindingRef(), s3.getBucket(),
            s3.getRegion(), s3.getPrefix(), "document-knowledge", documents);
        byte[] bytes = new ObjectMapper().writeValueAsBytes(review);
        manifest = Files.write(root.resolve("selection.json"), bytes);
        s3.setApprovedManifestPath(manifest.toString());
        s3.setApprovedManifestSha256(DocumentConnectorSupport.sha256(bytes));
        client = mock(S3Client.class, invocation -> {
            if ("headObject".equals(invocation.getMethod().getName())) {
                HeadObjectRequest head = invocation.getArgument(0);
                Entry entry = check(head.bucket(), head.key(), head.versionId(), head.ifMatch());
                inspected.add(entry);
                String fail = entry.reference().equals("file-3.txt") ? fault : "";
                if ("denied".equals(fail) || "missing".equals(fail))
                    throw S3Exception.builder().statusCode("denied".equals(fail) ? 403 : 404).message(head.key()).build();
                return HeadObjectResponse.builder().contentType("text/plain").lastModified(Instant.EPOCH)
                    .versionId("version".equals(fail) ? "other" : entry.versionId())
                    .eTag("etag".equals(fail) ? "other" : entry.etag())
                    .contentLength(entry.size() + ("size".equals(fail) ? 1 : 0)).build();
            }
            if ("getObject".equals(invocation.getMethod().getName())) {
                GetObjectRequest get = invocation.getArgument(0);
                Entry entry = check(get.bucket(), get.key(), get.versionId(), get.ifMatch());
                downloaded.add(entry);
                byte[] content = body(entry.reference());
                if ("corrupt".equals(fault)) content[0] ^= 1;
                if ("short".equals(fault)) content = java.util.Arrays.copyOf(content, content.length - 1);
                var response = GetObjectResponse.builder()
                    .versionId("get-version".equals(fault) ? "other" : entry.versionId())
                    .eTag("get-etag".equals(fault) ? "other" : entry.etag())
                    .contentLength(entry.size() + ("get-size".equals(fault) ? 1 : 0)).build();
                return new ResponseInputStream<>(response, new ByteArrayInputStream(content));
            }
            throw new AssertionError("Unapproved storage call: " + invocation.getMethod().getName());
        });
    }

    byte[] body(String key) {
        return (key + " Fictional document for testing approved customer access. ".repeat(20)).getBytes(StandardCharsets.UTF_8);
    }

    private Entry check(String bucket, String key, String version, String etag) {
        assertThat(bucket).isEqualTo("test-documents");
        Entry entry = documents.stream().filter(e -> key.equals("private-folder/" + e.reference())).findFirst().orElseThrow();
        assertThat(version).isEqualTo(entry.versionId());
        assertThat(etag).isEqualTo(entry.etag());
        return entry;
    }

    S3DocumentSourceConnector connector() {
        var config = properties.getConnector();
        var s3 = config.getS3();
        var selection = ApprovedS3Documents.load(properties, identity);
        s3.install(selection);
        return new S3DocumentSourceConnector(client, s3.getBucket(), s3.getPrefix(), config.getBindingRef(),
            true, properties.getPolicy(), temp, selection);
    }
}
