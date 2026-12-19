package com.ai.fabric.platform.backend.audit.repository;

import com.ai.fabric.platform.backend.audit.entity.PlatformAuditEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlatformAuditEventRepository extends JpaRepository<PlatformAuditEventEntity, String> {

    List<PlatformAuditEventEntity> findTop100ByOrderByCreatedAtDesc();

    List<PlatformAuditEventEntity> findTop500ByOrderByCreatedAtDesc();

    java.util.Optional<PlatformAuditEventEntity> findFirstByTargetTypeAndTargetIdAndActionOrderByCreatedAtDesc(
        String targetType, String targetId, String action);

    List<PlatformAuditEventEntity> findByTargetTypeAndTargetIdAndActionIn(
        String targetType, String targetId, java.util.Collection<String> actions);
}
