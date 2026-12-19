package com.ai.fabric.platform.backend.deployment.repository;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface DeploymentProviderResourceHandleRepository extends JpaRepository<DeploymentProviderResourceHandleEntity, String> {

    // A provider create intent can outlive an interrupted request even when no handle was saved.
    @Query(value = """
        SELECT COUNT(*) FROM platform_managed_resource_ownership
        WHERE deployment_id = :deployment AND target_profile_id = :target
        """, nativeQuery = true)
    long ownershipRecordCount(@Param("deployment") String deploymentId, @Param("target") String targetProfileId);

    Optional<DeploymentProviderResourceHandleEntity> findTopByDeploymentIdOrderByUpdatedAtDesc(String deploymentId);

    List<DeploymentProviderResourceHandleEntity> findByDeploymentIdOrderByUpdatedAtDesc(String deploymentId);

    List<DeploymentProviderResourceHandleEntity> findByReleaseIdOrderByUpdatedAtDesc(String releaseId);

    List<DeploymentProviderResourceHandleEntity> findByDeploymentIdAndTargetProfileIdOrderByUpdatedAtDesc(
        String deploymentId,
        String targetProfileId
    );

    List<DeploymentProviderResourceHandleEntity> findByTargetProfileIdOrderByUpdatedAtDesc(String targetProfileId);

    List<DeploymentProviderResourceHandleEntity> findByProviderTypeOrderByUpdatedAtDesc(DeploymentProviderType providerType);

    Optional<DeploymentProviderResourceHandleEntity> findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
        String deploymentId,
        String targetProfileId,
        String resourceKind
    );

    Optional<DeploymentProviderResourceHandleEntity> findFirstByProviderTypeAndProviderResourceUuid(
        DeploymentProviderType providerType,
        String providerResourceUuid
    );

    List<DeploymentProviderResourceHandleEntity> findByProviderResourceUuidOrderByIdAsc(String providerResourceUuid);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from DeploymentProviderResourceHandleEntity h where h.providerResourceUuid=:clusterId order by h.id")
    List<DeploymentProviderResourceHandleEntity> lockClusterBindings(@Param("clusterId") String clusterId);
}
