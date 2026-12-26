package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** An old compiler version is usable only for the exact verified predecessor, never an arbitrary apply. */
@Component
@RequiredArgsConstructor
class FleetRollback {
    private final JdbcTemplate db;
    private final DeploymentReleaseRepository releases;
    private final DeploymentSourceArtifactService artifacts;
    private final ObjectMapper mapper;

    static final class Predecessor {
        private final FleetLedger.Item item;
        private Predecessor(FleetLedger.Item item) { this.item = item; }
        String framework() { return item.sourceFramework(); }
        String deployment() { return item.deploymentId(); }
        String target() { return item.targetId(); }
        String version() { return item.sourceVersion(); }
        String artifact() { return item.sourceArtifact(); }
        String itemId() { return item.id(); }
    }

    Predecessor predecessor(FleetLedger.Item i) {
        var previous = releases.findById(i.sourceRelease()).orElseThrow(() -> denied("FLEET_PREDECESSOR_MISSING"));
        require(i.deploymentId().equals(previous.getDeploymentId()) && i.sourceVersion().equals(previous.getDeploymentVersionId())
            && i.targetId().equals(previous.getTargetProfileId()) && i.sourceArtifact().equals(previous.getSourceArtifactId())
            && "APPLIED_VERIFIED".equals(previous.getStatus()) && "PASSED".equals(previous.getVerificationStatus()),
            "FLEET_PREDECESSOR_CHANGED");
        check(i.sourceArtifact(),i.sourceImage(),i.sourceFramework());
        return new Predecessor(i);
    }

    private void check(String artifactId,String digest,String framework) {
        var a = artifacts.require(artifactId);
        require(a.getPromotedAt()!=null && digest.equals(a.getImageDigest()) && "RUNTIME".equals(a.getArtifactRole()),
            "FLEET_RETAINED_IMAGE_DRIFT");
        try {
            require(framework.equals(mapper.readTree(a.getCapabilityManifestJson()).path("aiFabricVersion").asText()),
                "FLEET_PREDECESSOR_CHANGED");
        } catch (java.io.IOException invalid) { throw denied("FLEET_INVALID_RETAINED_MANIFEST"); }
    }

    String dispatch(DeploymentEntity brain,DeploymentVersionEntity version,DeploymentReleaseEntity release) {
        var row = db.query("""
            select i.source_image,i.source_framework from platform_fleet_item i
            join platform_fleet_claim c on c.item_id=i.id and c.deployment_id=i.deployment_id and c.release_id=i.rollback_release
            join platform_fleet_run f on f.id=i.run_id and f.approved_at is not null
            join platform_fleet_evidence e on e.run_id=i.run_id and e.item_id=i.id and e.phase='ROLLBACK'
            join platform_deployment_releases old on old.id=i.source_release and old.deployment_id=i.deployment_id
              and old.deployment_version_id=i.source_version and old.source_artifact_id=i.source_artifact
              and old.target_profile_id=i.target_id and old.status='APPLIED_VERIFIED' and old.verification_status='PASSED'
            where i.state='ROLLING_BACK' and i.rollback_release=? and i.deployment_id=?
              and i.source_version=? and i.source_artifact=? and i.target_id=?
            """,(r,n) -> new String[]{r.getString(1),r.getString(2)}, release.getId(),brain.getId(),version.getId(),
            release.getSourceArtifactId(),release.getTargetProfileId());
        require(row.size()==1 && brain.getId().equals(release.getDeploymentId()) && brain.getId().equals(version.getDeploymentId())
            && version.getId().equals(release.getDeploymentVersionId()), "FLEET_ROLLBACK_AUTHORITY_MISSING");
        check(release.getSourceArtifactId(),row.getFirst()[0],row.getFirst()[1]);
        return row.getFirst()[1];
    }
}
