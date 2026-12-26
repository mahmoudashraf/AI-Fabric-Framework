package com.ai.fabric.runtime.documents;

import java.io.DataInputStream;
import java.util.List;

/** Run only in the isolated candidate image. The host sends non-credential settings on stdin. */
public final class SupportApprovalCheck {
    public static void main(String[] args) throws Exception {
        var input = new DataInputStream(System.in);
        var tenant = input.readUTF();
        var customer = input.readUTF();
        var brain = input.readUTF();
        var target = input.readUTF();
        var release = input.readUTF();
        var properties = new DocumentKnowledgeProperties();
        var connector = properties.getConnector();
        connector.setBindingRef(input.readUTF());
        connector.setType(DocumentKnowledgeProperties.ConnectorType.S3_COMPATIBLE_OBJECT_STORAGE);
        var s3 = connector.getS3();
        s3.setBucket(input.readUTF());
        s3.setRegion(input.readUTF());
        s3.setPrefix(input.readUTF());
        s3.setObjectVersioningAvailable(true);
        properties.setAllowedDatasetIds(List.of(input.readUTF().split(",")));
        properties.getPolicy().setAllowedExtensions(List.of(input.readUTF().split(",")));
        s3.setApprovedManifestPath("/review/legacy.json");
        s3.setApprovedManifestSha256(input.readUTF());
        var current = new DocumentRuntimeIdentity(tenant, customer, brain, target, release);
        var next = new DocumentRuntimeIdentity(tenant, customer, brain, target, "rel-00000001");
        var legacy = ApprovedS3Documents.load(properties, current);
        reject(properties, next);
        s3.setApprovedManifestPath("/review/stable.json");
        s3.setApprovedManifestSha256(input.readUTF());
        if (input.read() != -1) throw new IllegalStateException();
        var approved = ApprovedS3Documents.load(properties, current);
        var upgraded = ApprovedS3Documents.load(properties, next);
        int count = 0;
        if (legacy.references().size() != 14 || !approved.references().equals(legacy.references())
            || !upgraded.references().equals(legacy.references())) throw new IllegalStateException();
        for (String file : legacy.references()) {
            var entry = legacy.require(file);
            if (!entry.equals(approved.require(file)) || !entry.equals(upgraded.require(file))) throw new IllegalStateException();
            if (entry.publicApproved()) count++;
        }
        if (count != 12) throw new IllegalStateException();
        reject(properties, new DocumentRuntimeIdentity(tenant, "other", brain, target, release));
        reject(properties, new DocumentRuntimeIdentity("other", customer, brain, target, release));
        reject(properties, new DocumentRuntimeIdentity(tenant, customer, "other", target, release));
        reject(properties, new DocumentRuntimeIdentity(tenant, customer, brain, "other", release));
        connector.setBindingRef("other");
        reject(properties, current);
        System.out.println("PASS 14 identical approvals; 12 public, 2 restricted; v1 pinned, v2 reusable; 5 scope denials");
    }

    private static void reject(DocumentKnowledgeProperties properties, DocumentRuntimeIdentity identity) {
        try {
            ApprovedS3Documents.load(properties, identity);
            throw new IllegalStateException("Unexpected approval");
        } catch (DocumentKnowledgeException expected) {
            if (!"DOCUMENT_APPROVAL_UNAVAILABLE".equals(expected.code())) throw expected;
        }
    }
}
