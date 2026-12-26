package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DocumentRetryTest {
    private static final String HASH="a".repeat(64);
    private final DocumentRetry retry = new DocumentRetry("rel-10101010",HASH,HASH,HASH,
        "a".repeat(24),"b".repeat(24),"c".repeat(24));
    private final ProductionRecoveryReview.DocumentImage doc = new ProductionRecoveryReview.DocumentImage(
        "source","image","sha256:"+"b".repeat(64),HASH,"reader","rel-20202020","c".repeat(64),retry);
    private final ProductionRecoveryReview.Pin source = new ProductionRecoveryReview.Pin("brain","customer","tenant",
        "from","source","version",HASH,HASH,"original","sha256:"+HASH,"1.0.0","documents");

    @Test void requiresAnIndependentApprovalAndAnUnchangedFailedCleanup() throws Exception {
        ProductionRecoveryReview.validate(new ProductionRecoveryReview.Review("to",HASH,10,"source",List.of(source),doc));
        assertThatThrownBy(()->ProductionRecoveryReview.validate(
            new ProductionRecoveryReview.Review("to",HASH,10,null,List.of(source),doc))).isInstanceOf(ResponseStatusException.class);
        var mapper=new ObjectMapper();
        var previous=new DeploymentReleaseEntity();
        previous.setId(retry.failed());previous.setDeploymentId("brain");previous.setDeploymentVersionId("version");
        previous.setTargetProfileId("to");previous.setSourceArtifactId("image");previous.setStatus("FAILED");
        previous.setProviderType(DeploymentProviderType.COOLIFY);previous.setProvisioningStatus("FAILED");
        previous.setCurrentStepKey("apply_failed");previous.setVerificationStatus("SKIPPED");
        previous.setRuntimeAuthorityFingerprint(HASH);previous.setDocumentBindingFingerprint(HASH);
        var details=mapper.readTree("""
            {"progress":{"steps":[{"key":"wait_for_coolify_connector","status":"COMPLETED"},
            {"key":"remove_coolify_connector_database_bootstrap_credentials","status":"FAILED"},
            {"key":"apply_failed","status":"FAILED"}]}}
            """);
        var receipt=mapper.createObjectNode().put("target","to").put("sourceRelease","source")
            .put("deploymentId","brain").put("approvedCount",14).put("binding","reader")
            .put("image",doc.digest()).put("artifact","image").put("inventory",HASH).put("manifest",HASH);
        Runnable check=()->retry.requireReceipt(source,"to",doc,previous,receipt,details);
        check.run();
        for (String key:List.of("target","sourceRelease","deploymentId","approvedCount","binding","image","artifact","inventory","manifest")) {
            var saved=receipt.remove(key);
            assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
            receipt.set(key,saved);
        }
        previous.setStatus("APPLIED_VERIFIED");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        previous.setStatus("FAILED");previous.setRuntimeAuthorityFingerprint("different");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        previous.setRuntimeAuthorityFingerprint(HASH);
        ((com.fasterxml.jackson.databind.node.ArrayNode) details.at("/progress/steps")).remove(1);
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
    }

    @Test void requiresAllPriorHandlesAndOwnershipForTheSameTenantAndCustomer() {
        var repo=mock(DeploymentProviderResourceHandleRepository.class);
        var brain=new DeploymentEntity();
        brain.setId("brain");brain.setCustomerId("customer");brain.setTenantId("tenant");
        var handles=new ArrayList<DeploymentProviderResourceHandleEntity>();
        Map.of("APPLICATION",retry.application(),"CONNECTOR_APPLICATION",retry.connector(),
            "RUNTIME_POSTGRES_DATABASE",retry.database(),"EXTERNAL_DOCUMENT_STORAGE_BINDING","reader").forEach((kind,id)->{
            var row=new DeploymentProviderResourceHandleEntity();
            row.setId(id);row.setResourceKind(kind);row.setDeploymentId("brain");row.setTargetProfileId("to");
            row.setProviderType(DeploymentProviderType.COOLIFY);row.setProviderResourceUuid(id);
            if ("reader".equals(id)) row.setStatus("CONFIGURED"); else row.setReleaseId(retry.failed());
            handles.add(row);
        });
        when(repo.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc("brain","to")).thenReturn(handles);
        when(repo.ownershipRecordCount("brain","to")).thenReturn(3L);
        when(repo.ownedDocumentRetryResources("brain","to","tenant","customer")).thenReturn(3L);
        Runnable check=()->retry.requireOwned(repo,brain,"to","reader");
        check.run();
        brain.setCustomerId("other");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
        brain.setCustomerId("customer");
        handles.stream().filter(h->retry.database().equals(h.getProviderResourceUuid())).findFirst().orElseThrow()
            .setProviderResourceUuid("different");
        assertThatThrownBy(check::run).isInstanceOf(ResponseStatusException.class);
    }

    @Test void retryNeverSubmitsBootstrapKeysOrAnAdminRole() {
        var env=new HashMap<String,CoolifyEnvVar>();
        for (var name:List.of("REST_CONNECTOR_JDBC_URL","REST_CONNECTOR_JDBC_USERNAME","REST_CONNECTOR_JDBC_PASSWORD",
                "REST_CONNECTOR_BOOTSTRAP_JDBC_URL","REST_CONNECTOR_BOOTSTRAP_JDBC_USERNAME",
                "REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD","REST_CONNECTOR_DATABASE_ROLE"))
            env.put(name,new CoolifyEnvVar(name,"limited",false,true,false,true));
        CoolifyDeploymentProvider.restrictRecoveredConnector(env,"admin");
        assertThat(env.keySet()).containsExactlyInAnyOrder("REST_CONNECTOR_JDBC_URL","REST_CONNECTOR_JDBC_USERNAME","REST_CONNECTOR_JDBC_PASSWORD");
        assertThatThrownBy(()->CoolifyDeploymentProvider.restrictRecoveredConnector(env,"limited")).isInstanceOf(ResponseStatusException.class);
        env.remove("REST_CONNECTOR_JDBC_PASSWORD");
        assertThatThrownBy(()->CoolifyDeploymentProvider.restrictRecoveredConnector(env,"admin")).isInstanceOf(ResponseStatusException.class);
    }
}
