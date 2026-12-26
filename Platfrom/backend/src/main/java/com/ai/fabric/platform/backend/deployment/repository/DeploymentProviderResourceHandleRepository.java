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

    @Query(value = """
        SELECT COUNT(DISTINCT o.resource_kind) FROM platform_managed_resource_ownership o
        JOIN deployment_provider_resource_handles h ON h.deployment_id=o.deployment_id
          AND h.target_profile_id=o.target_profile_id AND h.resource_kind=o.resource_kind
          AND h.provider_resource_uuid=o.resource_identity
        WHERE o.deployment_id=:deployment AND o.target_profile_id=:target
          AND o.tenant_id=:tenant AND o.customer_id=:customer AND o.provider='coolify' AND o.state='OWNED'
          AND o.resource_kind IN ('APPLICATION','CONNECTOR_APPLICATION','RUNTIME_POSTGRES_DATABASE')
        """, nativeQuery=true)
    long ownedDocumentRetryResources(@Param("deployment") String deploymentId, @Param("target") String targetProfileId,
                                     @Param("tenant") String tenantId, @Param("customer") String customerId);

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
