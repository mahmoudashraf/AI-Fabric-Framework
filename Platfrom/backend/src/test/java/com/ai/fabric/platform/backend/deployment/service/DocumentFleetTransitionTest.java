package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentFleetTransitionTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final String hash = "a".repeat(64);
    private final Pin source = new Pin("brain","owner","tenant","old","rel-00000001","v1",hash,hash,
        "dsa-source","sha256:"+hash,"0.8.67","documents");
    private final DeploymentReleaseEntity previous = release("rel-00000003","v1","dsa-recovery");
    private final DocumentRetry retry = new DocumentRetry("rel-00000002","b".repeat(64),hash,
        previous.getDocumentBindingFingerprint(),"a".repeat(24),"b".repeat(24),"c".repeat(24));
    private final DocumentImage image = new DocumentImage(source.release(),previous.getSourceArtifactId(),
        "sha256:"+"c".repeat(64),hash,"handle",previous.getId(),"d".repeat(64),retry);
    private final DocumentFleetTransition docs = new DocumentFleetTransition(image,14,hash,"e".repeat(64),
        "rel-00000004","rel-00000005","f".repeat(64));
    private final FleetWindow window = window(docs);

    private FleetWindow window(DocumentFleetTransition transition) {
        return new FleetWindow(source.release(),previous.getId(),hash,"dsa-forward","sha256:"+"1".repeat(64),
            "0.8.82",transition);
    }

    private void validate(FleetWindow candidate) {
        ProductionRecoveryReview.validate(new Review("target",hash,100,null,List.of(source),null,candidate));
    }

    private DeploymentReleaseEntity release(String id, String version, String artifact) {
        var r = new DeploymentReleaseEntity();
        r.setId(id);
        r.setDeploymentId("brain");
        r.setDeploymentVersionId(version);
        r.setTargetProfileId("target");
        r.setSourceArtifactId(artifact);
        r.setProviderType(DeploymentProviderType.COOLIFY);
        var storage = mapper.createObjectNode().put("schema","DOCUMENT_STORAGE_BINDING_V1")
            .put("deploymentId","brain").put("targetProfileId","target").put("versionId",version)
            .put("resourceHandleId","handle");
        storage.putObject("secretRevisions").put("SECRET_KEY","rev1");
        storage.putObject("safeMetadata").put("bucket","approved");
        freeze(r,storage);
        return r;
    }

    private void freeze(DeploymentReleaseEntity release, ObjectNode node) {
        release.setDocumentBindingSnapshotJson(node.toString());
        release.setDocumentBindingFingerprint(DeploymentEvidenceFingerprint.hash(mapper,node));
    }

    @Test void onlyTheExplicitDocumentWindowCanBridgeDistinctApprovedImages() throws Exception {
        validate(mapper.readValue(mapper.writeValueAsBytes(window),FleetWindow.class));
        assertThatThrownBy(() -> validate(window(null))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> validate(window(new DocumentFleetTransition(image,14,hash,image.manifest(),
            docs.forwardRelease(),docs.rollbackRelease(),docs.rollbackManifest())))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> validate(window(new DocumentFleetTransition(image,14,hash,docs.brainManifest(),
            docs.forwardRelease(),retry.failed(),docs.rollbackManifest())))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ProductionRecoveryReview.validate(new Review("target",hash,100,source.release(),
            List.of(source),image,window))).isInstanceOf(ResponseStatusException.class);
    }

    @Test void changedPublicationVersionOrDuplicateReceiptCannotReplaceApprovedFiles() {
        var one=new BrainRecoveryDocuments.Document("a","A","dataset",true,hash);
        var two=new BrainRecoveryDocuments.Document("b","B","dataset",false,hash);
        String pin=DeploymentEvidenceFingerprint.hash(mapper,mapper.valueToTree(List.of(
            List.of("a","dataset",true,hash),List.of("b","dataset",false,hash))));
        var reviewed=new DocumentFleetTransition(image,2,pin,docs.brainManifest(),docs.forwardRelease(),
            docs.rollbackRelease(),docs.rollbackManifest());
        reviewed.requireSelections(mapper,new BrainRecoveryDocuments.Library("read","folder",List.of(two,one)));
        for (var replacement:List.of(one,new BrainRecoveryDocuments.Document("b","B","dataset",true,hash),
                new BrainRecoveryDocuments.Document("b","B","dataset",false,"changed"))) {
            var changed=new BrainRecoveryDocuments.Library("read","folder",List.of(one,replacement));
            assertThatThrownBy(() -> reviewed.requireSelections(mapper,changed)).isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test void recoveryReceiptRequiresTheWholeSelectionNotJustTheFileCount() {
        var receipt = mapper.createObjectNode().put("retryOf",retry.failed()).put("approvedCount",14)
            .put("binding",image.binding()).put("artifact",image.artifact()).put("image",image.digest())
            .put("inventory",image.inventory()).put("manifest",image.manifest());
        docs.requirePredecessor(mapper,previous,receipt);
        for (String key : List.of("retryOf","binding","artifact","image","manifest","inventory","approvedCount")) {
            var invalid = receipt.deepCopy().put(key,"changed");
            assertThatThrownBy(() -> docs.requirePredecessor(mapper,previous,invalid)).isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test void onlyVersionMayChangeEvenWithAFreshlyRecomputedFingerprint() throws Exception {
        var forward = release(docs.forwardRelease(),"v2",window.artifact());
        assertThat(forward.getDocumentBindingFingerprint()).isNotEqualTo(previous.getDocumentBindingFingerprint());
        var publication = docs.publication(mapper,previous,forward,window);
        assertThat(publication.manifest()).isEqualTo(docs.brainManifest());
        assertThat(RecoveryPublication.volumeKey(publication,docs)).isEqualTo(docs.brainManifest());
        assertThat(docs.resourceOwners(forward.getId())).containsExactly(previous.getId());
        var original = (ObjectNode)mapper.readTree(forward.getDocumentBindingSnapshotJson());
        for (String key : List.of("versionId","resourceHandleId","targetProfileId","deploymentId","schema","extraField",
                "secretRevisions","safeMetadata")) {
            var changed = original.deepCopy();
            if (changed.path(key).isObject()) ((ObjectNode)changed.path(key)).put("extra","drift");
            else changed.put(key,"drift");
            freeze(forward,changed);
            assertThatThrownBy(() -> docs.publication(mapper,previous,forward,window)).isInstanceOf(ResponseStatusException.class);
        }
        forward.setDocumentBindingSnapshotJson(original.toString());
        assertThatThrownBy(() -> docs.publication(mapper,previous,forward,window)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void rollbackUsesItsOwnLegacySealAndCannotSubstituteTheForwardRelease() {
        var rollback = release(docs.rollbackRelease(),"v1",image.artifact());
        var publication = docs.publication(mapper,previous,rollback,window);
        assertThat(publication.manifest()).isEqualTo(docs.rollbackManifest());
        assertThat(publication.digest()).isEqualTo(image.digest());
        assertThat(RecoveryPublication.volumeKey(publication,docs)).isEqualTo(docs.rollbackRelease());
        assertThat(docs.resourceOwners(rollback.getId())).containsExactly(previous.getId(),docs.forwardRelease());
        assertThatThrownBy(() -> docs.resourceOwners("unknown")).isInstanceOf(ResponseStatusException.class);
        rollback.setId(docs.forwardRelease());
        assertThatThrownBy(() -> docs.publication(mapper,previous,rollback,window)).isInstanceOf(ResponseStatusException.class);
        rollback.setId(previous.getId());
        assertThatThrownBy(() -> docs.publication(mapper,previous,rollback,window)).isInstanceOf(ResponseStatusException.class);
    }

    private DeploymentVersionEntity compiled(String version, String framework) {
        var v=new DeploymentVersionEntity();
        v.setDeploymentId("brain");
        v.setId(version);
        v.setAiFabricFrameworkVersion(framework);
        var manifest=mapper.createObjectNode().put("deploymentId","brain")
            .put("aiFabricFrameworkVersion",framework).put("versionId",version);
        var proof=manifest.putObject("compositionProvenance").put("aiFabricFrameworkVersion",framework);
        proof.put("compositionHash",DeploymentEvidenceFingerprint.hash(mapper,proof));
        manifest.set("compositionHash",proof.get("compositionHash"));
        v.setManifestJson(manifest.toString());
        return v;
    }

    @Test void dispatchAndReversalRequireThePlannedDocumentApproval() {
        var v1=compiled("v1","0.8.67");
        var v2=compiled("v2","0.8.82");
        String approved=docs.configHash(mapper,FleetInspection.configuration(mapper,v2));
        var item=new FleetLedger.Item("item","brain","target",previous.getId(),"v1",image.artifact(),
            image.digest(),"0.8.67",hash,approved,"v2",docs.forwardRelease(),null,"SEPARATE","","APPLYING",null);
        var forward=new FleetLedger.Handover(item,null,false);
        var reversal=new FleetLedger.Handover(item,null,true);
        docs.requireHandover(mapper,forward,v2);
        docs.requireHandover(mapper,reversal,v1);
        var changed=new DocumentFleetTransition(image,14,hash,"7".repeat(64),docs.forwardRelease(),
            docs.rollbackRelease(),docs.rollbackManifest());
        changed.validate(source,window(changed));
        assertThatThrownBy(() -> changed.requireHandover(mapper,forward,v2)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> changed.requireHandover(mapper,reversal,v1)).isInstanceOf(ResponseStatusException.class);
    }
}
