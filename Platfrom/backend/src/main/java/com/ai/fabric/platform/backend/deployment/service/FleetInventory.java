package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class FleetInventory {
    private final JdbcTemplate jdbc;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    private final DeploymentRepository deployments;
    private final DeploymentAccessService access;
    private final FleetInspection inspection;

    public record Row(String deploymentId, String name, String customerId, String tenantId, String environment,
        String targetId, String releaseId, String versionId, String framework, String artifactId, String image,
        String status, String verifiedRelease, Instant verifiedAt, String disposition, String connector) {}
    public record CustomerView(String deploymentId, String currentFramework, String proposedFramework, String state) {}

    static String actor() {
        var principal = PlatformSecurityContext.currentPrincipal();
        if (principal == null || principal.role() != PlatformRole.PLATFORM_ADMIN
            || principal.actorId() == null || principal.actorId().isBlank())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "FLEET_OPERATOR_REQUIRED");
        return principal.actorId();
    }

    // Never treat a retained release as evidence that a provider instance is running.
    public List<Row> list() {
        actor();
        return jdbc.query("""
            with ranked as (
              select deployment_id, target_profile_id, id, deployment_version_id, source_artifact_id,
                     status, verification_status, updated_at,
                     row_number() over (partition by deployment_id,target_profile_id order by created_at desc,id desc) as rn
              from platform_deployment_releases
            ), verified as (
              select deployment_id, target_profile_id, id, updated_at,
                     row_number() over (partition by deployment_id,target_profile_id order by created_at desc,id desc) as rn
              from platform_deployment_releases where status='APPLIED_VERIFIED' and verification_status='PASSED'
            )
            select d.id,d.name,d.customer_id,d.tenant_id,coalesce(t.environment_name,d.environment_name) as env,
                   r.target_profile_id,r.id as release_id,r.deployment_version_id,v.ai_fabric_framework_version,
                   r.source_artifact_id,a.image_digest,r.status,r.verification_status,
                   b.id as last_good,b.updated_at as verified_at,d.archived_at,d.active_version_id,t.active,
                   d.deletion_status,d.status as brain_state,
                   case when a.service_name='ai-fabric-runtime' and exists (
                        select 1 from platform_fleet_item i join platform_fleet_run f on f.id=i.run_id
                        where i.deployment_id=d.id and i.target_id=r.target_profile_id and i.state='VERIFIED'
                          and f.state='VERIFIED' and f.approved_at is not null
                          and coalesce(i.new_release,i.source_release)=r.id
                   ) then case
                        when exists(select 1 from deployment_provider_resource_handles h
                          where h.release_id=r.id and h.resource_kind='CONNECTOR_APPLICATION'
                          and h.status in ('ACTIVE','RUNNING_HEALTHY')) then 'SEPARATE'
                        when exists(select 1 from deployment_provider_resource_handles h
                          where h.release_id=r.id and h.resource_kind='RETAINED_CONNECTOR'
                          and h.status='STOPPED') then 'EMBEDDED'
                        -- After a replacement the stopped connector still belongs to the conversion release.
                        when r.status='APPLIED_VERIFIED' and r.verification_status='PASSED' and exists (
                          select 1 from platform_fleet_item i join platform_fleet_run f on f.id=i.run_id
                          join deployment_provider_resource_handles h on h.release_id=i.new_release
                          where i.deployment_id=d.id and i.target_id=r.target_profile_id and i.new_release=r.id
                            and i.mode='EMBEDDED' and i.state='VERIFIED' and f.state='VERIFIED'
                            and f.approved_at is not null and h.resource_kind='APPLICATION'
                            and h.status in ('ACTIVE','RUNNING_HEALTHY')
                        ) then 'EMBEDDED'
                   end end as connector
            from platform_deployments d
            left join ranked r on r.deployment_id=d.id and r.rn=1
            left join verified b on b.deployment_id=d.id and b.target_profile_id=r.target_profile_id and b.rn=1
            left join platform_deployment_versions v on v.deployment_id=d.id and v.id=r.deployment_version_id
            left join deployment_target_profiles t on t.id=r.target_profile_id
            left join deployment_source_artifacts a on a.id=r.source_artifact_id
            order by d.name,d.id,r.target_profile_id
            """, (rs, n) -> {
                var at = rs.getTimestamp("verified_at");
                var status = rs.getString("status");
                String reason;
                if (rs.getTimestamp("archived_at") != null || status == null || "RETIRED".equals(status)
                    || (rs.getString("deletion_status") != null && !rs.getString("deletion_status").isBlank()))
                    reason = "SKIPPED_INACTIVE";
                else if (status.startsWith("CUSTOMER_")) reason = "CUSTOMER_MANAGED";
                else if (!"APPLIED_VERIFIED".equals(status) || !"PASSED".equals(rs.getString("verification_status")))
                    reason = "RELEASE_NOT_VERIFIED";
                else if (!rs.getBoolean("active") || !Set.of("ACTIVE","DRAFT","VERSION_PUBLISHED")
                    .contains(rs.getString("brain_state"))) reason = "SKIPPED_INACTIVE";
                else if (!rs.getString("deployment_version_id").equals(rs.getString("active_version_id")))
                    reason = "VERSION_DRIFT";
                else if (inspection.recoveryReserved(rs.getString("id"), rs.getString("target_profile_id"),rs.getString("release_id")))
                    reason = "RESERVED_FOR_RECOVERY";
                else reason = "LIVE_CHECK_REQUIRED";
                return new Row(rs.getString("id"), rs.getString("name"), rs.getString("customer_id"),
                    rs.getString("tenant_id"), rs.getString("env"), rs.getString("target_profile_id"),
                    rs.getString("release_id"), rs.getString("deployment_version_id"),
                    rs.getString("ai_fabric_framework_version"), rs.getString("source_artifact_id"),
                    rs.getString("image_digest"), status, rs.getString("last_good"), at == null ? null : at.toInstant(), reason,
                    rs.getString("connector"));
            });
    }

    public CustomerView customer(String deploymentId, String targetProfileId) {
        var brain = access.requireDeploymentAccess(deployments.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        if (targetProfileId != null && (targetProfileId.isBlank() || targetProfileId.length() > 128))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "FLEET_TARGET_REQUIRED");
        // Only the latest attempt on this exact destination can describe its status.
        // Ambiguous ordering, an unrelated replacement, or a failed release cannot inherit a pass.
        var rows = jdbc.query("""
            select case when l.status='APPLIED_VERIFIED' and l.verification_status='PASSED'
                         then v.ai_fabric_framework_version end as framework,
                   l.target_profile_id,approved.state,approved.manifest
            from platform_deployment_releases l
            join platform_deployment_versions v on v.deployment_id=l.deployment_id and v.id=l.deployment_version_id
            left join (
                select i.deployment_id,i.target_id,i.source_release,i.new_release,i.rollback_release,
                       i.state,f.manifest,i.updated_at
                from platform_fleet_item i
                join platform_fleet_run r on r.id=i.run_id join platform_fleet_release f on f.digest=r.manifest_digest
                where i.deployment_id=? and r.approved_at is not null and r.state<>'CANCELLED'
            ) approved on approved.deployment_id=l.deployment_id and approved.target_id=l.target_profile_id
                and l.id in (approved.source_release,approved.new_release,approved.rollback_release)
            where l.deployment_id=? and ((? and v.id=?) or l.target_profile_id=?)
              and not exists(select 1 from platform_deployment_releases n where n.deployment_id=l.deployment_id
                and n.target_profile_id=l.target_profile_id and n.id<>l.id and n.created_at>=l.created_at)
            order by approved.updated_at desc
            """, (rs,n) -> new TargetView(rs.getString("framework"),rs.getString("manifest")==null ? null : framework(rs.getString("manifest")),rs.getString("state"),
                rs.getString("target_profile_id")),brain.getId(),brain.getId(),targetProfileId==null,
            brain.getActiveVersionId(),targetProfileId);
        if (rows.isEmpty() || rows.stream().anyMatch(row -> !java.util.Objects.equals(row.target(),rows.getFirst().target())))
            return new CustomerView(deploymentId,null,null,null);
        var latest = rows.getFirst();
        return new CustomerView(deploymentId,latest.framework(),latest.proposed(),latest.state());
    }
    private record TargetView(String framework,String proposed,String state,String target) {}
    private String framework(String manifest) throws java.sql.SQLException {
        try { return mapper.readTree(manifest).path("framework").asText(); }
        catch (java.io.IOException invalid) { throw new java.sql.SQLException("Invalid release record"); }
    }
}
