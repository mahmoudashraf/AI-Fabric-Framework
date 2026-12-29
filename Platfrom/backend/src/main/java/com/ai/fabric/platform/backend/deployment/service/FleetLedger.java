package com.ai.fabric.platform.backend.deployment.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** All mutations run under the coordinator transaction and installation gate. */
@Component
@RequiredArgsConstructor
public class FleetLedger {
    private final JdbcTemplate db;

    public record Campaign(String id,String digest,String scopeHash,String environment,String state,long revision,
                           String createdBy,String approvedBy,Instant updatedAt) {}
    public record Item(String id,String deploymentId,String targetId,String sourceRelease,String sourceVersion,
                       String sourceArtifact,String sourceImage,String sourceFramework,String fingerprint,
                       String desiredConfig,String desiredVersion,String newRelease,String rollbackRelease,
                       String mode,String changedFields,String state,String reason) {}
    public record Evidence(long revision,String itemId,String actor,String phase,String outcome,String digest,
                           Instant at,long durationMs,Long freeMiB,Long requiredMiB,Long outageSeconds) {}
    public record Report(Campaign run, Manifest manifest, List<Item> items,List<Evidence> evidence) {}
    private final FleetReleaseTrust trust;

    static String id(String prefix) { return prefix+"-"+UUID.randomUUID(); }

    String lock() {
        return db.queryForObject("select active_run from platform_fleet_gate where slot=1 for update",String.class);
    }

    void active(String id) {
        db.update("update platform_fleet_gate set active_run=? where slot=1",id);
    }

    String replay(String key, String hash, String actor) {
        require(key!=null && key.matches("[a-zA-Z0-9_-]{12,100}"),"FLEET_OPERATION_KEY_REQUIRED");
        return db.query("select run_id,command_digest,actor from platform_fleet_evidence where operation_key=?", rs -> {
            if (!rs.next()) return null;
            require(hash.equals(rs.getString(2)) && actor.equals(rs.getString(3)),"FLEET_OPERATION_KEY_REUSED");
            return rs.getString(1);
        },key);
    }

    void release(String digest,Signed s,String actor) {
        if (db.queryForObject("select count(*) from platform_fleet_release where digest=?",Integer.class,digest)==0)
            db.update("insert into platform_fleet_release values(?,?,?,?,current_timestamp)",digest,s.payload(),s.signature(),actor);
    }

    void create(String id,String digest,String scope,String environment,String actor) {
        db.update("""
            insert into platform_fleet_run(id,manifest_digest,scope_hash,environment,state,revision,created_by,created_at,updated_at)
            values (?,?,?,?,'PREFLIGHT',0,?,current_timestamp,current_timestamp)
            """,id,digest,scope,environment,actor);
    }

    void add(String runId,int index,FleetInspection.Snapshot s,boolean unchanged) {
        db.update("""
            insert into platform_fleet_item(id,run_id,position_index,deployment_id,target_id,source_release,source_version,
                source_artifact,source_fingerprint,desired_config,desired_version,source_image,source_framework,mode,changed_fields,state,updated_at)
            values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,current_timestamp)
            """,id("item"),runId,index,s.brain().getId(),s.current().getTargetProfileId(),s.current().getId(),
            s.version().getId(),s.current().getSourceArtifactId(),s.observed(),s.config(),s.desired().getId(),s.image(),
            s.version().getAiFabricFrameworkVersion(),s.mode(),String.join(",",s.changes()),
            !s.changes().isEmpty() ? "NEEDS_REVIEW" : unchanged ? "CHECK_CURRENT" : "PREFLIGHT");
    }

    List<Campaign> list(String id) {
        return db.query("select * from platform_fleet_run " + (id==null ? "order by updated_at desc limit 100" : "where id=?"),
            (r,n) -> new Campaign(r.getString("id"),r.getString("manifest_digest"),r.getString("scope_hash"),
            r.getString("environment"),r.getString("state"),r.getLong("revision"),r.getString("created_by"),
            r.getString("approved_by"),r.getTimestamp("updated_at").toInstant()), id==null ? new Object[0] : new Object[]{id});
    }

    Report read(String id, boolean fresh) {
        require(id!=null,"FLEET_RUN_REQUIRED");
        var c = list(id).stream().findFirst().orElseThrow(() -> denied("FLEET_UNKNOWN_RUN"));
        var signature = db.queryForObject("select manifest,signature from platform_fleet_release where digest=?",
            (r,n) -> new Signed(r.getString(1),r.getString(2)),c.digest());
        var manifest = fresh ? trust.release(signature) : trust.history(signature);
        var items = db.query("select * from platform_fleet_item where run_id=? order by position_index", (r,n) ->
            new Item(r.getString("id"),r.getString("deployment_id"),r.getString("target_id"),r.getString("source_release"),
                r.getString("source_version"),r.getString("source_artifact"),r.getString("source_image"),
                r.getString("source_framework"),r.getString("source_fingerprint"),r.getString("desired_config"),
                r.getString("desired_version"),r.getString("new_release"),r.getString("rollback_release"),
                r.getString("mode"),r.getString("changed_fields"),r.getString("state"),r.getString("reason")),id);
        var evidence = db.query("select * from platform_fleet_evidence where run_id=? order by revision",(r,n) ->
            new Evidence(r.getLong("revision"),r.getString("item_id"),r.getString("actor"),r.getString("phase"),
                r.getString("outcome"),r.getString("evidence_digest"),r.getTimestamp("recorded_at").toInstant(),
                r.getLong("elapsed_ms"),r.getObject("free_mib",Long.class),r.getObject("required_mib",Long.class),
                r.getObject("outage_seconds",Long.class)),id);
        return new Report(c,manifest,items,evidence);
    }

    void state(String item,String state,String reason) {
        db.update("update platform_fleet_item set state=?, reason=?,updated_at=current_timestamp where id=?",state,reason,item);
    }

    void claim(Item i,String version,String release,boolean rollback) {
        db.update("insert into platform_fleet_claim values(?,?,?,?)",i.deploymentId(),i.id(),release,
            Timestamp.from(Instant.now().plusSeconds(1800)));
        if (rollback) db.update("update platform_fleet_item set rollback_release=? where id=?",release,i.id());
        else db.update("update platform_fleet_item set desired_version=?,new_release=? where id=?",version,release,i.id());
        state(i.id(),rollback?"ROLLING_BACK":"APPLYING",null);
    }

    void clear(Item i,String release) {
        require(db.update("delete from platform_fleet_claim where deployment_id=? and item_id=? and release_id=?",
            i.deploymentId(),i.id(),release)==1,"FLEET_CLAIM_DRIFT");
    }

    void renewStoppedClaim(Item item) {
        require(db.update("""
            update platform_fleet_claim set lease_until=?
            where deployment_id=? and item_id=? and release_id=?
            """,Timestamp.from(Instant.now().plusSeconds(1800)),item.deploymentId(),item.id(),item.newRelease())==1,
            "FLEET_CLAIM_DRIFT");
        state(item.id(),"APPLYING",null);
    }

    record Handover(Item item, Manifest manifest, boolean rollback) {}

    // A conversion belongs to the installed target. Only carry it across an
    // approved replacement of that same writer, never a new customer apply.
    boolean embeddedDispatch(String brain, String target, String source, String release, String version, String artifact) {
        record Dispatch(String campaign, boolean rollback) {}
        var runs = db.query("""
            select i.run_id,i.rollback_release from platform_fleet_gate g
            join platform_fleet_run r on r.id=g.active_run and r.approved_by is not null and r.approved_at is not null
            join platform_fleet_item i on i.run_id=r.id and i.deployment_id=? and i.target_id=?
            join platform_fleet_claim c on c.item_id=i.id and c.deployment_id=i.deployment_id
            where g.slot=1 and c.release_id=? and c.lease_until>current_timestamp and i.mode='EMBEDDED' and i.changed_fields=''
            """, (rs,n) -> new Dispatch(rs.getString(1),release.equals(rs.getString(2))), brain, target, release);
        if (runs.isEmpty()) return false;
        require(runs.size()==1,"FLEET_PLACEMENT_DRIFT");
        var dispatch = runs.getFirst();
        var report = read(dispatch.campaign(), !dispatch.rollback());
        var item = report.items().stream().filter(i -> !"VERIFIED".equals(i.state())).findFirst()
            .orElseThrow(() -> denied("FLEET_PLACEMENT_DRIFT"));
        boolean rollback = release.equals(item.rollbackRelease());
        require(rollback == dispatch.rollback() && brain.equals(item.deploymentId()) && target.equals(item.targetId())
            && "EMBEDDED".equals(item.mode())
            && source != null && source.equals(rollback ? item.newRelease() : item.sourceRelease())
            && version.equals(rollback ? item.sourceVersion() : item.desiredVersion())
            && artifact.equals(rollback ? item.sourceArtifact() : report.manifest().runtimeArtifact())
            && (rollback ? "ROLLING_BACK".equals(item.state()) : release.equals(item.newRelease())
                && item.rollbackRelease()==null && java.util.Set.of("APPLYING","VERIFYING").contains(item.state()))
            && report.evidence().stream().anyMatch(e -> item.id().equals(e.itemId())
                && (rollback ? "ROLLBACK" : "APPLY").equals(e.phase())), "FLEET_PLACEMENT_DRIFT");
        return true;
    }

    // The provider runs after commit, so use the active claim and ordered receipts,
    // not a caller-supplied force flag or a prior campaign for the same Brain.
    boolean forcedDispatch(String brain, String target, String source, String release, String version, String artifact) {
        var ids = db.queryForList("""
            select i.run_id from platform_fleet_gate g
            join platform_fleet_run r on r.id=g.active_run and r.approved_by is not null
            join platform_fleet_item i on i.run_id=r.id and i.deployment_id=? and i.target_id=?
            join platform_fleet_claim c on c.item_id=i.id and c.deployment_id=i.deployment_id
            join platform_fleet_evidence f on f.run_id=r.id and f.item_id=i.id
            join platform_fleet_evidence a on a.run_id=r.id and a.item_id=i.id
            where g.slot=1 and c.release_id=? and i.new_release=c.release_id and i.source_release=?
              and i.desired_version=? and i.rollback_release is null and i.state in ('APPLYING','VERIFYING')
              and f.phase in ('FORCE_MAINTENANCE','FORCE_RECOVERY','FORCE_SECURITY')
              and a.phase='APPLY' and a.revision>f.revision
            """,String.class,brain,target,release,source,version);
        if (ids.isEmpty()) return false;
        require(ids.size()==1 && read(ids.getFirst(),true).manifest().runtimeArtifact().equals(artifact),
            "FLEET_FORCE_SCOPE_DRIFT");
        return true;
    }

    // Only a previously verified installation is eligible. This signature is historical
    // provenance, not authorization for a new release or for a placement change.
    Report installed(String brain, String target, String release) {
        var matches = db.queryForList("""
            select i.run_id from platform_fleet_item i join platform_fleet_run r on r.id=i.run_id
            where i.deployment_id=? and i.target_id=? and i.mode='SEPARATE'
              and r.state='VERIFIED' and r.approved_at is not null and i.state='VERIFIED'
              and coalesce(i.new_release,i.source_release)=?
            order by i.updated_at desc
            """,String.class,brain,target,release);
        require(!matches.isEmpty(),"FLEET_VERIFIED_INSTALLATION_REQUIRED");
        return read(matches.getFirst(),false);
    }

    void reservePlacement(Item item) {
        db.update("insert into platform_fleet_claim values(?,?,?,?)",item.deploymentId(),item.id(),
            item.sourceRelease(),Timestamp.from(Instant.now().plusSeconds(1800)));
    }

    void requirePlacement(Item i) {
        require(db.queryForObject("""
            select count(*) from platform_fleet_claim where deployment_id=? and item_id=? and release_id=?
            """,Integer.class,i.deploymentId(),i.id(),i.sourceRelease())==1,"FLEET_CLAIM_DRIFT");
    }

    // A version can inherit an existing connection only during its approved handover
    // or after verification. A plan, a cancelled drain or a stale claim is not authority.
    String connectionFramework(String deployment, String target, String sourceVersion, String desiredVersion) {
        var rows = db.query("""
            select i.run_id, i.id, i.state from platform_fleet_item i
            join platform_fleet_run r on r.id=i.run_id
            left join platform_fleet_gate g on g.slot=1 and g.active_run=r.id
            left join platform_fleet_claim c on c.item_id=i.id and c.deployment_id=i.deployment_id
            where i.deployment_id=? and i.target_id=? and i.source_version=? and i.desired_version=?
              and i.changed_fields='' and i.rollback_release is null and r.environment='production'
              and r.approved_at is not null and r.approved_by is not null
              and ((g.slot=1 and r.state='RUNNING' and i.state='DRAINING' and i.new_release is null)
                or (g.slot=1 and i.state in ('APPLYING','VERIFYING') and c.release_id=i.new_release)
                or (i.state='VERIFIED' and i.new_release is not null))
            """, (rs,n) -> new String[]{rs.getString(1),rs.getString(2),rs.getString(3)},
            deployment,target,sourceVersion,desiredVersion);
        require(rows.size()==1,"FLEET_CONNECTION_SCOPE");
        var row = rows.getFirst();
        boolean verified = "VERIFIED".equals(row[2]);
        var report = read(row[0],!verified);
        String phase = verified ? "VERIFY" : "DRAINING".equals(row[2]) ? "DRAIN" : "APPLY";
        require("production".equals(report.manifest().environment()) && report.evidence().stream()
            .anyMatch(e -> row[1].equals(e.itemId()) && phase.equals(e.phase())),"FLEET_CONNECTION_RECEIPT");
        return report.manifest().framework();
    }

    // A signed manifest is not sufficient to dispatch. Demand the current approved
    // campaign, its single claim and the matching immutable command receipt.
    Handover handover(String deployment, String target, String version, String artifact,
                      String itemId, String dispatchRelease, boolean rollback) {
        boolean dispatch = dispatchRelease != null;
        require(dispatch != (itemId!=null), "FLEET_CONTEXT_REQUIRED");
        var ids = db.query("""
            select i.run_id,i.id from platform_fleet_gate g
            join platform_fleet_run f on f.id=g.active_run and f.approved_at is not null and f.approved_by is not null
            join platform_fleet_item i on i.run_id=f.id
            left join platform_fleet_claim c on c.item_id=i.id and c.deployment_id=i.deployment_id
            where g.slot=1 and i.deployment_id=? and i.target_id=? and f.environment='production'
              and i.changed_fields='' and ((? and c.release_id=?) or (not ? and i.id=?))
            """,(r,n) -> new String[]{r.getString(1),r.getString(2)},deployment,target,dispatch,dispatchRelease,dispatch,itemId);
        require(ids.size()==1,"FLEET_RECOVERY_SCOPE_MISSING");
        var match = ids.getFirst();
        var report = read(match[0],!rollback);
        var i = report.items().stream().filter(it -> !"VERIFIED".equals(it.state())).findFirst()
            .orElseThrow(() -> denied("FLEET_RECOVERY_SCOPE_MISSING"));
        var m = report.manifest();
        require(i.id().equals(match[1]) && "production".equals(m.environment())
            && version.equals(rollback ? i.sourceVersion() : i.desiredVersion())
            && artifact.equals(rollback ? i.sourceArtifact() : m.runtimeArtifact()),"FLEET_RECOVERY_SCOPE_DRIFT");
        if (dispatch) {
            var phase = rollback ? "ROLLBACK" : "APPLY";
            require(dispatchRelease.equals(rollback ? i.rollbackRelease() : i.newRelease())
                && (rollback ? i.state().equals("ROLLING_BACK") : java.util.Set.of("APPLYING","VERIFYING").contains(i.state())
                    && i.rollbackRelease()==null)
                && report.evidence().stream().anyMatch(e -> i.id().equals(e.itemId()) && phase.equals(e.phase())),
                "FLEET_RECOVERY_DISPATCH_MISSING");
        } else {
            require(rollback ? i.state().equals("FAILED") && i.newRelease()!=null && i.rollbackRelease()==null
                : report.run().state().equals("RUNNING") && i.state().equals("DRAINING") && i.newRelease()==null,
                "FLEET_RECOVERY_NOT_READY");
        }
        return new Handover(i,m,rollback);
    }

    String applyKey(String item,String actor) {
        var keys=db.queryForList("select operation_key from platform_fleet_evidence where item_id=? and phase='APPLY' and actor=?",
            String.class,item,actor);
        require(keys.size()==1,"FLEET_APPLY_RECEIPT_MISSING");
        return keys.getFirst();
    }

    void event(String run,long revision,String item,String key,String cmdHash,String actor,String phase,String state,
               String evidence,Proof proof,long started) {
        if ("APPROVE".equals(phase))
            db.update("update platform_fleet_run set approved_by=?, approved_at=current_timestamp where id=?",actor,run);
        require(db.update("update platform_fleet_run set state=?,revision=revision+1,updated_at=current_timestamp where id=? and revision=?",
            state,run,revision)==1,"FLEET_STALE_REVISION");
        db.update("""
            insert into platform_fleet_evidence(id,run_id,item_id,revision,operation_key,command_digest,evidence_digest,
                actor,phase,outcome,elapsed_ms,free_mib,required_mib,outage_seconds,recorded_at)
            values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,current_timestamp)
            """,id("audit"),run,item,revision+1,key,cmdHash,evidence,actor,phase,state,(System.nanoTime()-started)/1000000,
                proof==null?null:proof.freeMiB(),proof==null?null:proof.requiredMiB(),proof==null?null:proof.expectedOutageSeconds());
    }
}
