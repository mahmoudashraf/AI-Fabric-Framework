package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A separately reviewed retry of a managed connector that already created its restricted role. */
record DocumentRetry(String failed, String manifest, String authority, String storage,
                     String application, String connector, String database) {
    void validate(ProductionRecoveryReview.DocumentImage image) {
        require(failed.matches("rel-[0-9a-f]{8}") && !failed.equals(image.replacement())
            && !failed.equals(image.release()) && !manifest.equals(image.manifest())
            && List.of(manifest,authority,storage).stream().allMatch(x -> x.matches("[0-9a-f]{64}")));
        var ids = List.of(application,connector,database);
        require(ids.stream().distinct().count()==3 && ids.stream().allMatch(x -> x.matches("[a-z0-9]{20,32}")));
    }

    void requireReceipt(ProductionRecoveryReview.Pin source, String target, ProductionRecoveryReview.DocumentImage image,
                        DeploymentReleaseEntity prior, JsonNode receipt, JsonNode progress) {
        require(failed.equals(prior.getId()) && source.brain().equals(prior.getDeploymentId())
            && source.version().equals(prior.getDeploymentVersionId()) && target.equals(prior.getTargetProfileId())
            && image.artifact().equals(prior.getSourceArtifactId()) && prior.getProviderType()==DeploymentProviderType.COOLIFY
            && "FAILED".equals(prior.getStatus()) && "FAILED".equals(prior.getProvisioningStatus())
            && "SKIPPED".equals(prior.getVerificationStatus()) && "apply_failed".equals(prior.getCurrentStepKey())
            && authority.equals(prior.getRuntimeAuthorityFingerprint()) && storage.equals(prior.getDocumentBindingFingerprint()));
        var steps = progress.path("progress").path("steps");
        require(steps.isArray() && steps.size()>=3
            && step(steps.get(steps.size()-3),"wait_for_coolify_connector","COMPLETED")
            && step(steps.get(steps.size()-2),"remove_coolify_connector_database_bootstrap_credentials","FAILED")
            && step(steps.get(steps.size()-1),"apply_failed","FAILED"));
        require(source.brain().equals(receipt.path("deploymentId").textValue())
            && target.equals(receipt.path("target").textValue()) && source.release().equals(receipt.path("sourceRelease").textValue())
            && receipt.path("approvedCount").asInt()==14 && image.binding().equals(receipt.path("binding").textValue())
            && image.digest().equals(receipt.path("image").textValue()) && image.artifact().equals(receipt.path("artifact").textValue())
            && image.inventory().equals(receipt.path("inventory").textValue()) && manifest.equals(receipt.path("manifest").textValue()));
    }

    private static boolean step(JsonNode step, String key, String status) {
        return key.equals(step.path("key").textValue()) && status.equals(step.path("status").textValue());
    }

    void requireOwned(DeploymentProviderResourceHandleRepository repo, DeploymentEntity brain, String target, String binding) {
        requireOwned(repo,brain,target,binding,List.of(failed));
    }

    void requireOwned(DeploymentProviderResourceHandleRepository repo, DeploymentEntity brain, String target, String binding,
                      List<String> allowedReleases) {
        var rows = repo.findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc(brain.getId(),target);
        require(rows.size()==4 && repo.ownershipRecordCount(brain.getId(),target)==3
            && repo.ownedDocumentRetryResources(brain.getId(),target,brain.getTenantId(),brain.getCustomerId())==3);
        var expected = new HashMap<>(Map.of("APPLICATION",application,"CONNECTOR_APPLICATION",connector,
            "RUNTIME_POSTGRES_DATABASE",database,"EXTERNAL_DOCUMENT_STORAGE_BINDING",binding));
        for (var row:rows) {
            var kind=row.getResourceKind();
            var id=expected.remove(kind);
            require(id!=null && row.getProviderType()==DeploymentProviderType.COOLIFY
                && brain.getId().equals(row.getDeploymentId()) && target.equals(row.getTargetProfileId()));
            if ("EXTERNAL_DOCUMENT_STORAGE_BINDING".equals(kind)) {
                require(id.equals(row.getId()) && row.getReleaseId()==null && "CONFIGURED".equals(row.getStatus()));
            } else {
                require(row.getReleaseId()!=null && allowedReleases.contains(row.getReleaseId())
                    && id.equals(row.getProviderResourceUuid()));
            }
        }
    }

    static void require(boolean ok) {
        if (!ok) throw new ResponseStatusException(HttpStatus.CONFLICT,
            "Review the failed document recovery, resource ownership and restricted connector role.");
    }
}
