package com.ai.fabric.runtime.documents;

import com.ai.fabric.runtime.documents.ApprovedS3Documents.Entry;
import com.ai.fabric.runtime.documents.entity.DocumentSourceEntity;
import com.ai.fabric.runtime.documents.repository.DocumentSourceRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

// Compiled separately against each pinned runtime. Only the repository lookup is simulated.
public class SupportReleaseCheck {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DATASET = "document-knowledge";

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String password = new String(System.in.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).strip();
        if (password.length() != 40) throw new IllegalArgumentException("Expected a disposable database");
        String url = "jdbc:postgresql://127.0.0.1:" + port + "/rehearsal?sslmode=verify-full&sslrootcert="
            + Path.of("server.crt").toAbsolutePath();
        var flyway = Flyway.configure().dataSource(url, "rehearsal", password)
            .locations("classpath:db/runtime-migration").baselineOnMigrate(true).baselineVersion("0")
            .validateOnMigrate(true).load();
        flyway.migrate();
        flyway.validate();
        require(flyway.migrate().migrationsExecuted == 0, "migration not idempotent");
        try (var db = DriverManager.getConnection(url, "rehearsal", password)) {
            var release = args[1];
            var identity = new DocumentRuntimeIdentity("tenant", "customer", "deployment", "target", release);
            var owner = identity.requireConfiguredBoundary();
            var config = new DocumentKnowledgeProperties();
            config.setDatasetHandleRefsJson("{\"document-knowledge\":\"knowledge\"}");
            var connector = config.getConnector();
            connector.setType(DocumentKnowledgeProperties.ConnectorType.S3_COMPATIBLE_OBJECT_STORAGE);
            connector.setBindingRef("dsh-test-binding");
            var s3 = connector.getS3();
            s3.setObjectVersioningAvailable(true);
            s3.setBucket("test-documents");
            s3.setRegion("eu-north-1");
            s3.setPrefix("fictional/");
            var documents = IntStream.range(0, 14).mapToObj(n -> new Entry("file-" + n + ".txt",
                "pinned-" + n, "\"tag-" + n + "\"", 100, DocumentConnectorSupport.sha256("synthetic-" + n),
                n < 12, DocumentPreparation.Processing.defaults())).toList();
            var manifest = new ApprovedS3Documents.Manifest(1, owner, connector.getBindingRef(),
                s3.getBucket(), s3.getRegion(), s3.getPrefix(), DATASET, documents);
            byte[] bytes = JSON.writeValueAsBytes(manifest);
            var path = Files.write(Path.of(release + ".json").toAbsolutePath(), bytes);
            s3.setApprovedManifestPath(path.toString());
            s3.setApprovedManifestSha256(DocumentConnectorSupport.sha256(bytes));
            s3.install(ApprovedS3Documents.load(config, identity));
            var digest = DocumentSourceScope.storageDigest(config, JSON);
            // Only add a new release after proving the prior generation is still present but out of scope.
            try (var statement = db.prepareStatement("""
                INSERT INTO loomai_document_source (id,logical_source_key,dataset_id,tenant_id,customer_id,
                  deployment_id,target_profile_id,release_id,connector_type,connector_binding_ref,connector_scope_digest,
                  object_locator,object_locator_digest,display_name,provider_version_id,provider_etag,
                  provider_revision_fingerprint,content_length,source_version,active_source_version,visibility,
                  metadata_json,lifecycle_status,created_at,updated_at,preparation_json)
                VALUES (?,?,?,'tenant','customer','deployment','target',?,?,?, ?,?,?,?,?,?,?,?,1,1,'tenant',
                  ?,'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?)
                """)) {
                if ("add".equals(args[2])) for (var doc : documents) {
                    var key = DocumentConnectorSupport.sha256(JSON.writeValueAsString(List.of(
                        owner.tenantId(), owner.customerId(), owner.deploymentId(), owner.targetProfileId(),
                        DATASET, connector.getType().name(), connector.getBindingRef(), digest, doc.reference())));
                    List<?> fields = List.of("doc-" + key.substring(0, 32), key, DATASET, release,
                        connector.getType().name(), connector.getBindingRef(), digest, doc.reference(),
                        DocumentConnectorSupport.sha256(doc.reference()), doc.reference(), doc.versionId(),
                        doc.etag(), doc.sha256(), doc.size(), doc.publicApproved()
                            ? "{\"publicationStatus\":\"PUBLIC_APPROVED\"}" : "{}",
                        JSON.writeValueAsString(DocumentPreparation.defaults()));
                    for (int i = 0; i < fields.size(); i++) statement.setObject(i + 1, fields.get(i));
                    statement.executeUpdate();
                }
            }
            var rows = new HashMap<String, DocumentSourceEntity>();
            try (var statement = db.createStatement(); var rs = statement.executeQuery("SELECT * FROM loomai_document_source")) {
                while (rs.next()) {
                    var row = new DocumentSourceEntity();
                    row.setId(rs.getString("id"));
                    row.setTenantId(rs.getString("tenant_id"));
                    row.setCustomerId(rs.getString("customer_id"));
                    row.setDeploymentId(rs.getString("deployment_id"));
                    row.setTargetProfileId(rs.getString("target_profile_id"));
                    row.setReleaseId(rs.getString("release_id"));
                    row.setDatasetId(rs.getString("dataset_id"));
                    row.setConnectorBindingRef(rs.getString("connector_binding_ref"));
                    row.setConnectorType(rs.getString("connector_type"));
                    row.setConnectorScopeDigest(rs.getString("connector_scope_digest"));
                    row.setObjectLocator(rs.getString("object_locator"));
                    row.setProviderVersionId(rs.getString("provider_version_id"));
                    row.setProviderEtag(rs.getString("provider_etag"));
                    row.setContentLength(rs.getLong("content_length"));
                    row.setVisibility(rs.getString("visibility"));
                    row.setMetadataJson(rs.getString("metadata_json"));
                    row.setPreparationJson(rs.getString("preparation_json"));
                    row.setStatus(DocumentSourceEntity.Status.valueOf(rs.getString("lifecycle_status")));
                    row.setActiveSourceVersion(rs.getLong("active_source_version"));
                    rows.put(row.getId(), row);
                }
            }
            var repo = (DocumentSourceRepository) Proxy.newProxyInstance(SupportReleaseCheck.class.getClassLoader(),
                new Class<?>[]{DocumentSourceRepository.class}, (proxy, method, values) -> {
                    require(method.getName().equals("findByIdAndTenantIdAndCustomerIdAndDeploymentIdAndTargetProfileId"),
                        "unexpected lookup");
                    require(List.of(values).subList(1, 5).equals(List.of("tenant", "customer", "deployment", "target")),
                        "unscoped lookup");
                    return Optional.ofNullable(rows.get(values[0]));
                });
            var filter = new DocumentActiveVersionFilter(repo, identity, config, JSON);
            int admitted = 0;
            int publicCount = 0;
            for (var row : rows.values()) {
                var meta = new HashMap<String, Object>(owner.ownerMetadata());
                meta.put("releaseId", row.getReleaseId());
                meta.put("datasetId", row.getDatasetId());
                meta.put("knowledgeSourceHandleRef", "knowledge");
                meta.put("_aiDocumentSourceId", row.getId());
                meta.put("_aiDocumentSourceVersion", 1);
                boolean published = JSON.readTree(row.getMetadataJson()).has("publicationStatus");
                if (published) meta.put("publicationStatus", "PUBLIC_APPROVED");
                boolean accepted = filter.accepts(config.getEntityType(), meta);
                require(accepted == release.equals(row.getReleaseId()), "wrong source generation");
                if (accepted) {
                    admitted++;
                    if (published) publicCount++;
                    rejectChange(filter, meta, "customerId", "other");
                    rejectChange(filter, meta, "_aiDocumentSourceVersion", 2);
                    rejectChange(filter, meta, "releaseId", "other");
                    rejectChange(filter, meta, "knowledgeSourceHandleRef", "other");
                    rejectChange(filter, meta, "publicationStatus", published ? "private" : "PUBLIC_APPROVED");
                    row.setProviderVersionId("unapproved");
                    require(!filter.accepts(meta), "changed file version");
                } else {
                    rejectChange(filter, meta, "releaseId", release);
                }
            }
            require(rows.size() == Integer.parseInt(args[3]), "lost retained rows");
            int expected = "empty".equals(args[2]) ? 0 : 14;
            require(admitted == expected && publicCount == (expected == 0 ? 0 : 12), "wrong audience");
            String version = flyway.info().current().getVersion().toString();
            require(version.equals(args[4]), "unexpected migration version " + version);
            System.out.printf("%s %s: schema=%s, retained=%d, admitted=%d, public=%d%n",
                release, args[2], version, rows.size(), admitted, publicCount);
        }
    }

    private static void rejectChange(DocumentActiveVersionFilter filter, Map<String, Object> metadata,
                                     String key, Object value) {
        var altered = new HashMap<>(metadata);
        altered.put(key, value);
        require(!filter.accepts(altered), "accepted changed " + key);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
