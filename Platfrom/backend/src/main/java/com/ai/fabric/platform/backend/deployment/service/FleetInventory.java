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

    public record Row(String deploymentId, String name, String customerId, String tenantId, String environment,
        String targetId, String releaseId, String versionId, String framework, String artifactId, String image,
        String status, String verifiedRelease, Instant verifiedAt, String disposition) {}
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
                   d.deletion_status,d.status as brain_state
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
                else reason = "LIVE_CHECK_REQUIRED";
                return new Row(rs.getString("id"), rs.getString("name"), rs.getString("customer_id"),
                    rs.getString("tenant_id"), rs.getString("env"), rs.getString("target_profile_id"),
                    rs.getString("release_id"), rs.getString("deployment_version_id"),
                    rs.getString("ai_fabric_framework_version"), rs.getString("source_artifact_id"),
                    rs.getString("image_digest"), status, rs.getString("last_good"), at == null ? null : at.toInstant(), reason);
            });
    }

    public CustomerView customer(String deploymentId) {
        var brain = access.requireDeploymentAccess(deployments.findById(deploymentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        var live = jdbc.query("""
            select v.ai_fabric_framework_version from platform_deployment_versions v
              join platform_deployment_releases r on r.deployment_version_id=v.id and r.deployment_id=v.deployment_id
            where v.deployment_id=? and v.id=? and r.status='APPLIED_VERIFIED' and r.verification_status='PASSED'
              and not exists(select 1 from platform_deployment_releases n where n.deployment_id=r.deployment_id
              and n.target_profile_id=r.target_profile_id and n.created_at>r.created_at)
            """, (rs,n) -> rs.getString(1), brain.getId(), brain.getActiveVersionId());
        String current = live.size()==1 ? live.getFirst() : null;
        var views = jdbc.query("""
            select i.state,f.manifest from platform_fleet_item i
            join platform_fleet_run r on r.id=i.run_id join platform_fleet_release f on f.digest=r.manifest_digest
            where i.deployment_id=? and r.approved_at is not null and r.state<>'CANCELLED'
            and (i.source_version=? or i.desired_version=?) order by i.updated_at desc limit 1
            """, (rs,n) -> new CustomerView(deploymentId, current,
                framework(rs.getString(2)), rs.getString(1)), deploymentId,
            brain.getActiveVersionId(),brain.getActiveVersionId());
        return views.isEmpty() ? new CustomerView(deploymentId,current,null,null) : views.getFirst();
    }
    private String framework(String manifest) throws java.sql.SQLException {
        try { return mapper.readTree(manifest).path("framework").asText(); }
        catch (java.io.IOException invalid) { throw new java.sql.SQLException("Invalid release record"); }
    }
}
