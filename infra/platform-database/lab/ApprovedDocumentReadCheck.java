package com.ai.fabric.runtime.documents;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/** Offline entry point in the reviewed runtime image. No web listener, persistence or model access. */
public final class ApprovedDocumentReadCheck {
    public static void main(String[] args) {
        try {
            verify();
        } catch (Exception failure) {
            // Provider exceptions can contain keys, paths and signed request details.
            String code = failure instanceof DocumentKnowledgeException ex ? ex.code() : "CONFIGURATION";
            System.err.println("Read check stopped: " + code);
            System.exit(1);
        }
    }

    private static void verify() throws Exception {
        Path path = Path.of("/review/selection.json");
        var mapper = new ObjectMapper();
        var credentials = mapper.readTree(Files.readAllBytes(Path.of("/reader/credentials.json")));
        var properties = new DocumentKnowledgeProperties();
        var connector = properties.getConnector();
        connector.setType(DocumentKnowledgeProperties.ConnectorType.S3_COMPATIBLE_OBJECT_STORAGE);
        var s3 = connector.getS3();
        s3.setApprovedManifestPath(path.toString());
        s3.setApprovedManifestSha256(System.getenv("REVIEW_DIGEST"));
        byte[] bytes = Files.readAllBytes(path);
        if (!DocumentConnectorSupport.sha256(bytes).equals(s3.getApprovedManifestSha256()))
            throw new IllegalStateException();
        var manifest = mapper.readValue(bytes, ApprovedS3Documents.Manifest.class);
        if (manifest.documents().size() != 14 || manifest.documents().stream().filter(
            ApprovedS3Documents.Entry::publicApproved).count() != 12
            || !"support-documents".equals(manifest.datasetId())) throw new IllegalStateException();
        var owner = manifest.owner();
        var identity = new DocumentRuntimeIdentity(owner.tenantId(), owner.customerId(), owner.deploymentId(),
            owner.targetProfileId(), owner.releaseId());
        properties.setAllowedDatasetIds(List.of(manifest.datasetId()));
        properties.setTempRoot("/tmp/approved");
        connector.setBindingRef(manifest.bindingRef());
        s3.setBucket(manifest.bucket());
        s3.setRegion(manifest.region());
        s3.setPrefix(manifest.prefix());
        s3.setObjectVersioningAvailable(true);
        s3.setAccessKey(credentials.required("AccessKeyId").asText());
        s3.setSecretKey(credentials.required("SecretAccessKey").asText());
        checkRegistration(properties, identity, manifest);
        var config = new DocumentConnectorConfiguration();
        var temp = config.documentTemporaryFileManager(properties, Clock.systemUTC());
        temp.initialize();
        try (var reader = config.documentSourceConnector(properties, temp, identity)) {
            try {
                reader.discover(null, 1);
                throw new IllegalStateException();
            } catch (DocumentKnowledgeException denied) {
                if (!"DOCUMENT_APPROVAL_REQUIRED".equals(denied.code())) throw denied;
            }
            int count = 0;
            for (var approved : manifest.documents()) {
                var source = reader.stat(approved.reference());
                try (var file = reader.materialize(source)) {
                    if (!approved.sha256().equals(file.contentFingerprint())) throw new IllegalStateException();
                    count++;
                }
            }
            if (!reader.status().ready() || count != 14) throw new IllegalStateException();
            System.out.println("Verified 14 exact versions and contents; 12 public approvals; discovery blocked.");
        }
    }

    private static void checkRegistration(DocumentKnowledgeProperties properties, DocumentRuntimeIdentity identity,
                                          ApprovedS3Documents.Manifest manifest) {
        var selection = ApprovedS3Documents.load(properties, identity);
        var owner = manifest.owner();
        var otherTenant = new DocumentRuntimeIdentity.Boundary("unrelated-tenant", owner.customerId(),
            owner.deploymentId(), owner.targetProfileId(), owner.releaseId());
        var otherRelease = new DocumentRuntimeIdentity.Boundary(owner.tenantId(), owner.customerId(),
            owner.deploymentId(), owner.targetProfileId(), "rel-unrelated");
        Map<String, Object> published = Map.of("publicationStatus", "PUBLIC_APPROVED");
        for (var entry : manifest.documents()) {
            var allowed = new DocumentKnowledgeService.RegisterSourceCommand(manifest.datasetId(), entry.reference(),
                "tenant", entry.publicApproved() ? published : Map.of());
            if (!entry.equals(selection.registration(owner, allowed))) throw new IllegalStateException();
            expectDenied(selection, otherTenant, allowed);
            expectDenied(selection, otherRelease, allowed);
            expectDenied(selection, owner, new DocumentKnowledgeService.RegisterSourceCommand(manifest.datasetId(),
                entry.reference(), "tenant", entry.publicApproved() ? Map.of() : published));
        }
        expectDenied(selection, owner, new DocumentKnowledgeService.RegisterSourceCommand(manifest.datasetId(),
            "deliberately-unselected.txt", "tenant", published));
        System.out.println("Verified 14 registration decisions and 43 denials before any object access.");
    }

    private static void expectDenied(ApprovedS3Documents selection, DocumentRuntimeIdentity.Boundary owner,
                                     DocumentKnowledgeService.RegisterSourceCommand command) {
        try {
            selection.registration(owner, command);
            throw new IllegalStateException();
        } catch (DocumentKnowledgeException denied) {
            if (!"DOCUMENT_APPROVAL_REQUIRED".equals(denied.code())) throw denied;
        }
    }
}
