package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.deployment.service.FleetLedger.*;
import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

@Service
@RequiredArgsConstructor
@Transactional
public class FleetCoordinator {
    public record Selection(String deploymentId,String targetId,String releaseId) {}
    public record Plan(String operationKey,Signed release,List<Selection> targets) {}
    public record Command(String operationKey,long revision,String scopeHash,Signed observation) {}
    public record Supersession(Command failure, Plan replacement) {}
    public record Force(String operationKey,long revision,String scopeHash,String confirmDeploymentId,
                        String sourceRelease,String runtimeArtifact,FleetWorkStop.Reason reason) {}

    // This capability never crosses the HTTP boundary. Only a checked, stopped canary gets one.
    static final class Replacement {
        private final Item item;
        private final String phase;
        private Replacement(Item item) { this(item, "FORCED"); }
        private Replacement(Item item, String phase) {
            this.item = item;
            this.phase = phase;
        }
        Item item() { return item; }
        String phase() { return phase; }
    }
    public enum Op { APPROVE, START, PAUSE, RESUME, CANCEL, DRAIN, RELEASE, APPLY, RECHECK, REINDEX, VERIFY, FAIL, ROLLBACK }
    private final FleetLedger ledger;
    private final FleetInspection inspection;
    private final FleetReleaseTrust trust;
    private final FleetRollback rollback;
    private final DeploymentService deployments;
    private final DeploymentVersionRepository versions;
    private final DeploymentTargetMutationService mutation;

    public List<Campaign> list() {
        FleetInventory.actor();
        return ledger.list(null);
    }

    public Report status(String id) {
        FleetInventory.actor();
        return ledger.read(id,false);
    }

    public Report preview(Plan request) {
        long started = System.nanoTime();
        String actor = FleetInventory.actor();
        require(request != null && request.targets()!=null && !request.targets().isEmpty()
            && request.targets().size()<=20,"FLEET_CHOOSE_TARGETS");
        ledger.lock();
        String command = inspection.hash(request);
        String replay = ledger.replay(request.operationKey(),command,actor);
        if (replay!=null) return status(replay);
        var m = trust.release(request.release());
        inspection.checkRelease(m);
        var ids = new HashSet<String>();
        var snapshots = new ArrayList<FleetInspection.Snapshot>();
        var fingerprints = new ArrayList<Object>();
        for (var target:request.targets()) {
            require(target!=null && target.deploymentId()!=null && target.targetId()!=null && target.releaseId()!=null
                && ids.add(target.deploymentId()),"FLEET_DISTINCT_BRAINS_REQUIRED");
            mutation.requireAvailableForMutation(target.deploymentId(),target.targetId());
            require(!inspection.recoveryReserved(target.deploymentId(),target.targetId(),target.releaseId()),"FLEET_RECOVERY_RESERVED");
            var s = inspection.inspect(target.deploymentId(),target.targetId(),target.releaseId(),m,true,null);
            inspection.requireWindow(s,m);
            snapshots.add(s);
            fingerprints.add(List.of(target,s.observed(),s.config(),s.desired().getId(),s.mode(),s.changes()));
        }
        String run = id("fleet");
        String digest = inspection.hash(request.release().payload());
        String scope = inspection.hash(List.of(run,digest,fingerprints));
        ledger.release(digest,request.release(),actor);
        ledger.create(run,digest,scope,m.environment(),actor);
        int index = 0;
        for (var s:snapshots)
            ledger.add(run,index++,s,m.runtimeArtifact().equals(s.current().getSourceArtifactId()));
        String state = snapshots.stream().anyMatch(s -> !s.changes().isEmpty())?"NEEDS_REVIEW":"PREFLIGHT";
        ledger.event(run,0,null,request.operationKey(),command,actor,"PLAN",state,scope,null,started);
        return status(run);
    }

    /** Replace a failed journey only with a signed, same-Brain, image-only plan. Never certify the failed run. */
    public Report supersede(String id, Supersession request) {
        long started = System.nanoTime();
        String actor = FleetInventory.actor();
        require(request!=null && request.failure()!=null && request.replacement()!=null,"FLEET_COMMAND_REQUIRED");
        var failure = request.failure();
        var plan = request.replacement();
        var active = ledger.lock();
        String hash = inspection.hash(List.of(id,"SUPERSEDE",request));
        String replay = ledger.replay(failure.operationKey(),hash,actor);
        String planned = ledger.replay(plan.operationKey(),inspection.hash(plan),actor);
        if (replay!=null) {
            require(id.equals(replay) && planned!=null,"FLEET_OPERATION_KEY_REUSED");
            return status(planned);
        }
        require(planned==null && !failure.operationKey().equals(plan.operationKey()),"FLEET_OPERATION_KEY_REUSED");
        var previous = ledger.read(id,false);
        var run = previous.run();
        require(id.equals(active) && "FAILED".equals(run.state()) && run.approvedBy()!=null
            && previous.items().size()==1 && run.revision()==failure.revision()
            && run.scopeHash().equals(failure.scopeHash()),"FLEET_STALE_REVIEW");
        var item = previous.items().getFirst();
        require("FAILED".equals(item.state()) && "JOURNEY_FAILED".equals(item.reason())
            && "EMBEDDED".equals(item.mode()) && item.newRelease()!=null && item.rollbackRelease()==null
            && List.of(new Selection(item.deploymentId(),item.targetId(),item.newRelease())).equals(plan.targets()),
            "FLEET_FAILED_JOURNEY_REQUIRED");
        var replacement = trust.release(plan.release());
        var prior = previous.manifest();
        require(prior.framework().equals(replacement.framework()) && prior.environment().equals(replacement.environment())
            && prior.service().equals(replacement.service()) && !prior.runtimeArtifact().equals(replacement.runtimeArtifact())
            && !prior.runtime().index().equals(replacement.runtime().index()),"FLEET_IMAGE_ONLY_REQUIRED");
        var proof = proof(previous,item,failure,"SUPERSEDE",item.newRelease(),prior.runtime().index());
        require(proof.observedAt()>run.updatedAt().getEpochSecond()
            && proof.checks().contains("replacement:"+replacement.runtime().index())
            && proof.checks().contains("artifact:"+replacement.runtimeArtifact()),"FLEET_FRESH_PROOF_REQUIRED");
        // preview locks and checks the live release, version, placement, config and new artifact.
        // A failed preview rolls back the claim removal and the entire transition.
        ledger.clear(item,item.newRelease());
        var next = preview(plan);
        var candidate = next.items().getFirst();
        require("PREFLIGHT".equals(candidate.state()) && item.desiredVersion().equals(candidate.sourceVersion())
            && item.desiredVersion().equals(candidate.desiredVersion()) && item.desiredConfig().equals(candidate.desiredConfig())
            && prior.runtimeArtifact().equals(candidate.sourceArtifact()) && prior.runtime().index().equals(candidate.sourceImage())
            && item.mode().equals(candidate.mode()),"FLEET_POST_APPLY_DRIFT");
        ledger.event(id,run.revision(),item.id(),failure.operationKey(),hash,actor,"SUPERSEDE","SUPERSEDED",
            proof.checkDigest().substring(7),proof,started);
        ledger.active(null);
        return next;
    }

    public Report force(String id,String itemId,Force request) {
        long started = System.nanoTime();
        String actor = FleetInventory.actor();
        require(request!=null && request.reason()!=null,"FLEET_FORCE_CONFIRMATION_REQUIRED");
        String active = ledger.lock();
        String hash = inspection.hash(List.of(id,itemId,"FORCE",request));
        String replay = ledger.replay(request.operationKey(),hash,actor);
        if (replay!=null) return status(replay);
        require(id.equals(active),"FLEET_NOT_ACTIVE");
        var target = stopTarget(id,itemId,request.revision(),request.scopeHash());
        var item = target.item();
        var manifest = target.report().manifest();
        require(item.deploymentId().equals(request.confirmDeploymentId())
            && item.sourceRelease().equals(request.sourceRelease())
            && manifest.runtimeArtifact().equals(request.runtimeArtifact()),"FLEET_FORCE_CONFIRMATION_REQUIRED");
        require(!deployments.isRecoveryDestination(item.targetId()) && "ai-fabric-runtime".equals(manifest.service())
            && !item.sourceImage().equals(manifest.runtime().index()),"FLEET_FORCE_NOT_SUPPORTED");
        // A framework upgrade reserves the version ID at preview but persists it only at APPLY.
        require(deployments.compatibleFleetCandidate(target.source().brain(),target.source().desired(),manifest.runtimeArtifact()),
            "FLEET_ARTIFACT_INCOMPATIBLE");
        var stop = inspection.forceStop(target.source());
        // Commit the exclusive claim and authorization before requesting any provider effect.
        ledger.reservePlacement(item);
        ledger.state(itemId,"FORCE_STOP","FORCE_"+request.reason().name());
        ledger.event(id,request.revision(),itemId,request.operationKey(),hash,actor,"FORCE_"+request.reason().name(),
            "RUNNING",hash,null,started);
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
            new org.springframework.transaction.support.TransactionSynchronization() {
                @Override public void afterCommit() { stop.run(); }
            });
        return status(id);
    }

    /** Both events commit together. An observer may continue only this explicitly opted-in run. */
    public Report execute(String id,Command request) {
        long started = System.nanoTime();
        String actor = FleetInventory.actor();
        require(request!=null && request.observation()==null,"FLEET_COMMAND_REQUIRED");
        String active = ledger.lock();
        String hash = inspection.hash(List.of(id,"EXECUTE",request));
        String replay = ledger.replay(request.operationKey(),hash,actor);
        if (replay!=null) return status(replay);
        require(active==null,"FLEET_BUSY_OR_UNAPPROVED");
        var approved = move(id,null,Op.APPROVE,
            new Command(id("approve"),request.revision(),request.scopeHash(),null));
        var run = move(id,null,Op.START,
            new Command(id("start"),approved.run().revision(),request.scopeHash(),null)).run();
        ledger.event(id,run.revision(),null,request.operationKey(),hash,actor,"EXECUTE",run.state(),
            hash,null,started);
        return status(id);
    }

    public Report move(String id,String itemId,Op op,Command request) {
        long started = System.nanoTime();
        String actor = FleetInventory.actor();
        require(request!=null && op!=null,"FLEET_COMMAND_REQUIRED");
        String active = ledger.lock();
        String hash = inspection.hash(Arrays.asList(id,itemId,op,request));
        String replay = ledger.replay(request.operationKey(),hash,actor);
        if (replay!=null) return status(replay);
        boolean control = Set.of(Op.PAUSE,Op.CANCEL,Op.VERIFY,Op.ROLLBACK,Op.RELEASE,Op.FAIL).contains(op);
        var report = ledger.read(id,!control);
        require(report.items().stream().noneMatch(i -> FleetPlacement.MODE.equals(i.mode())), "FLEET_PLACEMENT_ONLY");
        var run = report.run();
        require(run.revision()==request.revision() && run.scopeHash().equals(request.scopeHash()),"FLEET_STALE_REVIEW");
        if (!control) inspection.checkRelease(report.manifest());
        var current = report.items().stream().filter(i -> !"VERIFIED".equals(i.state())).findFirst()
            .orElseThrow(() -> denied("FLEET_ALREADY_COMPLETE"));
        boolean action = Set.of(Op.DRAIN,Op.APPLY,Op.RECHECK,Op.REINDEX,Op.VERIFY,Op.ROLLBACK,Op.RELEASE,Op.FAIL).contains(op);
        require(action ? current.id().equals(itemId) : itemId==null,"FLEET_CANARY_ORDER");
        require(!Set.of("CANCELLED","VERIFIED","ROLLED_BACK","SUPERSEDED").contains(run.state()),"FLEET_CLOSED");
        boolean pending = current.newRelease()!=null;
        boolean forced = "FORCE_STOP".equals(current.state());
        Proof proof = null;
        String state;
        switch (op) {
            case APPROVE -> {
                require("PREFLIGHT".equals(run.state()),"FLEET_REVIEW_REQUIRED");
                for (var item : report.items()) preflight(item,report.manifest());
                state="APPROVED";
            }
            case START -> {
                require("APPROVED".equals(run.state()) && active==null,"FLEET_BUSY_OR_UNAPPROVED");
                preflight(current,report.manifest());
                ledger.active(id);
                state="RUNNING";
            }
            case PAUSE -> {
                require(id.equals(active) && !"PAUSED".equals(run.state()),"FLEET_NOT_RUNNING");
                state="PAUSED";
            }
            case RESUME -> {
                require(id.equals(active) && "PAUSED".equals(run.state()),"FLEET_NOT_PAUSED");
                state=pending ? "VERIFYING" : "RUNNING";
            }
            case CANCEL -> {
                // Do not abandon a committed apply, drain, or unknown provider outcome.
                require(!pending && !forced && !"DRAINING".equals(current.state()),"FLEET_RECONCILE_FIRST");
                if (id.equals(active)) ledger.active(null);
                state="CANCELLED";
            }
            default -> {
                require(id.equals(active) && run.approvedBy()!=null,"FLEET_NOT_ACTIVE");
                switch (op) {
                    case DRAIN -> {
                        require("RUNNING".equals(run.state()) && "PREFLIGHT".equals(current.state()),"FLEET_NOT_READY");
                        preflight(current,report.manifest());
                        proof = proof(report,current,request,"PREPARE",current.sourceRelease(),current.sourceImage());
                        ledger.state(itemId,"DRAINING",null);
                        state="RUNNING";
                    }
                    case RELEASE -> {
                        require(!pending && (forced || "DRAINING".equals(current.state())),"FLEET_RECONCILE_FIRST");
                        if (forced) ledger.clear(current,current.sourceRelease());
                        // A reservation added after drain must not block proof that the original writer is back.
                        checkSource(current,report.manifest(),false);
                        proof = proof(report,current,request,"REOPENED",current.sourceRelease(),current.sourceImage());
                        ledger.state(itemId,"CANCELLED","ORIGINAL_RESTORED");
                        ledger.active(null);
                        state="CANCELLED";
                    }
                    case APPLY -> {
                        require("RUNNING".equals(run.state()) && (forced || "DRAINING".equals(current.state()))
                            && !pending,"FLEET_DRAIN_REQUIRED");
                        // The transaction restores the source claim if any check or enqueue fails.
                        if (forced) ledger.clear(current,current.sourceRelease());
                        var s = preflight(current,report.manifest());
                        proof = proof(report,current,request,forced?"FORCED":"DRAINED",current.sourceRelease(),current.sourceImage());
                        var desired = s.desired();
                        if (desired != s.version()) versions.saveAndFlush(desired);
                        String artifact = report.manifest().runtimeArtifact();
                        compatible(current,desired.getId(),artifact);
                        var release = forced
                            ? deployments.applyForcedFleetVersion(new Replacement(current),artifact,request.operationKey())
                            : deployments.isRecoveryDestination(current.targetId())
                            ? deployments.applyRecoveredFleetVersion(current,artifact,request.operationKey())
                            : deployments.applyVersion(current.deploymentId(),desired.getId(),null,
                                current.targetId(),artifact,request.operationKey());
                        ledger.claim(current,desired.getId(),release.id(),false);
                        state="APPLYING";
                    }
                    case RECHECK -> {
                        if (pending && "FAILED".equals(run.state()) && "FAILED".equals(current.state())
                                && "RELEASE_NOT_VERIFIED".equals(current.reason()) && "EMBEDDED".equals(current.mode())
                                && current.rollbackRelease()==null && current.changedFields().isEmpty()) {
                            long rechecks = report.evidence().stream()
                                .filter(e -> itemId.equals(e.itemId()) && "RECHECK".equals(e.phase())).count();
                            var latest = inspection.latest(current.deploymentId(),current.targetId());
                            require(current.newRelease().equals(latest.getId()),"FLEET_RELEASE_DRIFT");
                            boolean interrupted = DeploymentReleaseExecutionService.INTERRUPTED.equals(latest.getErrorMessage());
                            require(interrupted || rechecks <= 1,"FLEET_RECHECK_NOT_REQUESTED");
                            String phase = interrupted ? "STOPPED_REAPPLY" : rechecks == 1 ? "ENVIRONMENT_RECHECK" : "DESK_RECHECK";
                            proof=proof(report,current,request,phase,current.newRelease(),report.manifest().runtime().index());
                            require(proof.observedAt()>report.evidence().getLast().at().getEpochSecond(),"FLEET_FRESH_PROOF_REQUIRED");
                            // Renew only this same claim. The force receipt, failed step and original
                            // operator are checked before commit; a mismatch rolls back the renewal.
                            ledger.clear(current,current.newRelease());
                            ledger.claim(current,current.desiredVersion(),current.newRelease(),false);
                            require(ledger.forcedDispatch(current.deploymentId(),current.targetId(),current.sourceRelease(),
                                current.newRelease(),current.desiredVersion(),report.manifest().runtimeArtifact()),
                                "FLEET_RECHECK_NOT_REQUESTED");
                            deployments.recheckStoppedWriter(new Replacement(current,phase),report.manifest().runtimeArtifact(),
                                ledger.applyKey(itemId,actor));
                            state="APPLYING";
                            break;
                        }
                        if (pending && "APPLYING".equals(run.state()) && "APPLYING".equals(current.state())
                                && current.rollbackRelease()==null && "EMBEDDED".equals(current.mode())) {
                            require(ledger.forcedDispatch(current.deploymentId(),current.targetId(),current.sourceRelease(),
                                current.newRelease(),current.desiredVersion(),report.manifest().runtimeArtifact())
                                && report.evidence().stream().noneMatch(e -> itemId.equals(e.itemId()) && "RECHECK".equals(e.phase())),
                                "FLEET_RECHECK_NOT_REQUESTED");
                            proof=proof(report,current,request,"FORCED",current.sourceRelease(),current.sourceImage());
                            deployments.recheckStoppedWriter(new Replacement(current),report.manifest().runtimeArtifact(),
                                ledger.applyKey(itemId,actor));
                            state=run.state();
                            break;
                        }
                        boolean mount="MOUNT_CHECK_REQUIRED".equals(current.reason());
                        require(pending && current.rollbackRelease()==null && "VERIFYING".equals(run.state())
                            && "VERIFYING".equals(current.state()) && (mount || "INDEX_CHECK_REQUIRED".equals(current.reason())),
                            "FLEET_RECHECK_NOT_REQUESTED");
                        var latest=inspection.latest(current.deploymentId(),current.targetId());
                        require(current.newRelease().equals(latest.getId()) && mount=="FAILED".equals(latest.getStatus()),
                            "FLEET_RELEASE_DRIFT");
                        var approval=ledger.handover(current.deploymentId(),current.targetId(),latest.getDeploymentVersionId(),
                            latest.getSourceArtifactId(),null,latest.getId(),false);
                        require(approval.item().id().equals(itemId),"FLEET_CLAIM_DRIFT");
                        proof=proof(report,current,request,mount?"MOUNT_RECHECK":"INDEX_RECHECK",latest.getId(),report.manifest().runtime().index());
                        inspection.recheck(approval,latest,ledger.applyKey(itemId,actor));
                        state="APPLYING";
                        ledger.state(itemId,state,null);
                    }
                    case REINDEX -> {
                        boolean restore = current.rollbackRelease()!=null;
                        String release = restore ? current.rollbackRelease() : current.newRelease();
                        require(pending && Set.of("APPLYING","VERIFYING","ROLLING_BACK").contains(run.state())
                            && (restore ? "ROLLING_BACK" : "VERIFYING").equals(current.state())
                            && current.reason()!=null && current.reason().startsWith("REINDEX_")
                            && inspection.needsDocumentProof(current.deploymentId(),current.targetId()),
                            "FLEET_REINDEX_NOT_REQUESTED");
                        var latest = inspection.latest(current.deploymentId(),current.targetId());
                        require(release.equals(latest.getId()),"FLEET_RELEASE_DRIFT");
                        var handover=ledger.handover(current.deploymentId(),current.targetId(),latest.getDeploymentVersionId(),
                            latest.getSourceArtifactId(),null,release,restore);
                        require(handover.item().id().equals(itemId),"FLEET_CLAIM_DRIFT");
                        proof=proof(report,current,request,"REINDEX",release,
                            restore ? current.sourceImage() : report.manifest().runtime().index());
                        String reason=inspection.reindex(handover,latest);
                        state=current.state();
                        ledger.state(current.id(),state,reason);
                    }
                    case VERIFY -> {
                        require(pending || ("CHECK_CURRENT".equals(current.state()) && "RUNNING".equals(run.state())),
                            "FLEET_NOT_APPLIED");
                        var outcome = reconcile(report,current,request);
                        state = outcome.state();
                        proof = outcome.proof();
                        if ("VERIFIED".equals(state) || "ROLLED_BACK".equals(state)) ledger.active(null);
                        else if ("PAUSED".equals(run.state())) state="PAUSED";
                    }
                    case FAIL -> {
                        require(pending && current.rollbackRelease()==null,"FLEET_NOT_APPLIED");
                        var last = inspection.latest(current.deploymentId(),current.targetId());
                        require(last.getId().equals(current.newRelease()) && ("APPLIED_VERIFIED".equals(last.getStatus())
                            || (current.reason()!=null && current.reason().startsWith("REINDEX_")
                                && inspection.needsDocumentProof(current.deploymentId(),current.targetId())
                                && inspection.missingIndexOnly(last)))
                            && current.desiredVersion().equals(last.getDeploymentVersionId())
                            && report.manifest().runtimeArtifact().equals(last.getSourceArtifactId()),"FLEET_UNCERTAIN_OUTCOME");
                        proof = proof(report,current,request,"FAILED",current.newRelease(),report.manifest().runtime().index());
                        ledger.state(itemId,"FAILED","JOURNEY_FAILED");
                        state="FAILED";
                    }
                    case ROLLBACK -> {
                        require(pending && current.rollbackRelease()==null && "FAILED".equals(current.state()),
                            "FLEET_ROLLBACK_REQUIRES_CONFIRMED_FAILURE");
                        var latest = inspection.latest(current.deploymentId(),current.targetId());
                        require(latest.getId().equals(current.newRelease())
                            && current.desiredVersion().equals(latest.getDeploymentVersionId())
                            && report.manifest().runtimeArtifact().equals(latest.getSourceArtifactId())
                            && Set.of("APPLIED_VERIFIED","FAILED","APPLIED_VERIFICATION_FAILED","PRE_APPLY_BLOCKED").contains(latest.getStatus()),
                            "FLEET_UNCERTAIN_OUTCOME");
                        proof = proof(report,current,request,"ROLLBACK",current.newRelease(),report.manifest().runtime().index());
                        var original = rollback.predecessor(current);
                        if (!deployments.compatibleDocumentRollback(original))
                            compatible(current,current.sourceVersion(),current.sourceArtifact());
                        ledger.clear(current,current.newRelease());
                        var release = deployments.restoreFleetVersion(original,request.operationKey());
                        ledger.claim(current,current.sourceVersion(),release.id(),true);
                        state="ROLLING_BACK";
                    }
                    default -> throw denied("FLEET_COMMAND_REQUIRED");
                }
            }
        }
        ledger.event(id,run.revision(),itemId,request.operationKey(),hash,actor,op.name(),state,
            proof==null ? hash : proof.checkDigest().substring(7),proof,started);
        return status(id);
    }

    record StopTarget(Report report, Item item, FleetInspection.Snapshot source) {}

    // Caller holds the fleet gate. An approval to stop work cannot select another
    // canary or substitute a new candidate after the signed preparation step.
    StopTarget stopTarget(String id, String itemId, long revision, String scopeHash) {
        var report = ledger.read(id,true);
        var run = report.run();
        require(run.revision()==revision && run.scopeHash().equals(scopeHash),"FLEET_STALE_REVIEW");
        var item = report.items().stream().filter(i -> !"VERIFIED".equals(i.state())).findFirst()
            .orElseThrow(() -> denied("FLEET_ALREADY_COMPLETE"));
        require(run.approvedBy()!=null && "RUNNING".equals(run.state()) && item.id().equals(itemId)
            && "DRAINING".equals(item.state()) && item.newRelease()==null && !FleetPlacement.MODE.equals(item.mode())
            && report.evidence().stream().anyMatch(e -> itemId.equals(e.itemId()) && "DRAIN".equals(e.phase())),
            "FLEET_DRAIN_REQUIRED");
        inspection.checkRelease(report.manifest());
        return new StopTarget(report,item,preflight(item,report.manifest()));
    }

    private void compatible(Item i,String version,String artifact) {
        require(deployments.listCompatibleSourceArtifacts(i.deploymentId(),version).stream()
            .anyMatch(a -> artifact.equals(a.id())),"FLEET_ARTIFACT_INCOMPATIBLE");
    }

    private FleetInspection.Snapshot preflight(Item i,Manifest m) {
        require(!inspection.recoveryReserved(i.deploymentId(),i.targetId(),i.sourceRelease()),"FLEET_RECOVERY_RESERVED");
        var source = checkSource(i,m,"FORCE_STOP".equals(i.state()));
        inspection.requireWindow(source,m);
        return source;
    }

    private FleetInspection.Snapshot checkSource(Item i,Manifest m,boolean stopped) {
        mutation.requireAvailableForMutation(i.deploymentId(),i.targetId());
        require(i.desiredVersion()!=null, "FLEET_REPLAN_REQUIRED");
        var s = stopped
            ? inspection.stopped(i,m)
            : inspection.inspect(i.deploymentId(),i.targetId(),i.sourceRelease(),m,true,i.desiredVersion());
        require(i.desiredVersion().equals(s.desired().getId()), "FLEET_VERSION_DRIFT");
        require(i.fingerprint().equals(s.observed()) && i.desiredConfig().equals(s.config()) && s.changes().isEmpty(),
            "FLEET_PLAN_DRIFT");
        return s;
    }

    private record Outcome(String state,Proof proof) {}

    private Outcome reconcile(Report report,Item i,Command command) {
        var m = report.manifest();
        boolean rollback = i.rollbackRelease()!=null;
        boolean unchanged = i.newRelease()==null;
        String expected = rollback ? i.rollbackRelease() : unchanged ? i.sourceRelease() : i.newRelease();
        var r = inspection.latest(i.deploymentId(),i.targetId());
        require(expected.equals(r.getId()) && (rollback || unchanged ? i.sourceVersion() : i.desiredVersion())
            .equals(r.getDeploymentVersionId()) && (rollback ? i.sourceArtifact() : m.runtimeArtifact()).equals(r.getSourceArtifactId()),
            "FLEET_RELEASE_DRIFT");
        if (DeploymentTargetMutationService.ACTIVE_RELEASE_STATUSES.contains(r.getStatus())) {
            ledger.state(i.id(),rollback?"ROLLING_BACK":"VERIFYING","AWAITING_RELEASE");
            return new Outcome("VERIFYING",null);
        }
        if (!unchanged && !rollback && !"FAILED".equals(i.state()) && Set.of("PRE_APPLY_BLOCKED","FAILED").contains(r.getStatus())
                && inspection.needsDocumentProof(i.deploymentId(),i.targetId()) && inspection.canRecheck(r)) {
            ledger.state(i.id(),"VERIFYING","FAILED".equals(r.getStatus())?"MOUNT_CHECK_REQUIRED":"INDEX_CHECK_REQUIRED");
            return new Outcome("VERIFYING",null);
        }
        if (!unchanged && !"FAILED".equals(i.state()) && !"DOCUMENTS_INDEXED".equals(i.reason())
                && inspection.needsDocumentProof(i.deploymentId(),i.targetId())
                && (BrainRebuildService.verified(r) || inspection.missingIndexOnly(r))) {
            String phase=rollback ? "ROLLING_BACK" : "VERIFYING";
            ledger.state(i.id(),phase,i.reason()!=null && i.reason().startsWith("REINDEX_") ? i.reason() : "REINDEX_REQUIRED");
            return new Outcome(phase,null);
        }
        if (!"APPLIED_VERIFIED".equals(r.getStatus()) || !"PASSED".equals(r.getVerificationStatus())) {
            ledger.state(i.id(),"FAILED","RELEASE_NOT_VERIFIED");
            return new Outcome("FAILED",null);
        }
        var s = inspection.inspect(i.deploymentId(),i.targetId(),expected,m,false,null);
        require(i.desiredConfig().equals(s.config()) && i.mode().equals(s.mode()) &&
            (rollback ? i.sourceImage() : m.runtime().index()).equals(s.image()),"FLEET_POST_APPLY_DRIFT");
        var proof = proof(report,i,command,rollback?"RESTORED":"VERIFIED",expected,s.image());
        if (!inspection.verified(s)) {
            ledger.state(i.id(),"FAILED","LIVE_VERIFICATION_FAILED");
            return new Outcome("FAILED",proof);
        }
        if (!unchanged) ledger.clear(i,expected);
        ledger.state(i.id(),rollback?"ROLLED_BACK":"VERIFIED",null);
        boolean more = !report.items().getLast().id().equals(i.id());
        return new Outcome(rollback?"ROLLED_BACK":more?"RUNNING":"VERIFIED",proof);
    }

    private Proof proof(Report report,Item item,Command request,String phase,String release,String image) {
        var checks = new HashSet<>(Set.of("placement","image","entrypoint","framework","authority","connector","storage","peers"));
        switch (phase) {
            case "FAILED" -> checks.addAll(List.of("journeyFailure","isolated","idle"));
            case "SUPERSEDE" -> checks.addAll(List.of("journeyFailure","isolated","idle","terminal","noReplay",
                "backup","restore","clients","compatibleSchema"));
            case "REOPENED" -> checks.addAll(List.of("originalWriter","clients","readback","isolation"));
            case "PREPARE" -> checks.addAll(List.of("registry","backup","restore","compatibility","clients","owner"));
            case "FORCED" -> checks.addAll(List.of("oldWriterStopped","admissionsClosed","workAbandoned",
                "noReplay","sameDatabase","exclusive","backup","clients","compatibleSchema"));
            case "DESK_RECHECK","ENVIRONMENT_RECHECK" -> checks.addAll(List.of("oldWriterStopped","admissionsClosed","noDispatch",
                "noReplay","sameDatabase","exclusive","backup","clients","compatibleSchema","deskReachable","idle"));
            case "STOPPED_REAPPLY" -> checks.addAll(List.of("oldWriterStopped","admissionsClosed","noPendingDeploy",
                "noReplay","sameDatabase","exclusive","backup","clients","compatibleSchema","deskReachable","idle",
                "bootstrapRemoved","environmentReadback"));
            case "DRAINED","ROLLBACK","INDEX_RECHECK","MOUNT_RECHECK" -> checks.addAll(List.of("drained","idle","exclusive","backup","clients","compatibleSchema"));
            default -> checks.addAll(List.of("permissions","isolation","readback","journey","clients","savedResult"));
        }
        if ("MANAGED_ASSISTANT".equals(item.mode())) checks.addAll(List.of("workflow","mount","budget"));
        if (inspection.needsDocumentProof(item.deploymentId(),item.targetId())) {
            switch (phase) {
                case "PREPARE" -> checks.addAll(List.of("documentSelection","rollbackSelection","indexBackup"));
                case "DRAINED","ROLLBACK","INDEX_RECHECK","MOUNT_RECHECK" -> checks.addAll(List.of("documentSelection","privateIndex","emptyIndex"));
                case "REINDEX" -> checks.addAll(List.of("documentSelection","privateIndex","isolated","readOnlyReader"));
                case "VERIFIED","RESTORED" -> checks.addAll(List.of("documentSelection","privateIndex","reindexed"));
            }
        }
        if ("MOUNT_RECHECK".equals(phase)) checks.addAll(List.of("readOnlyMount","noDispatch"));
        var proof = trust.proof(request.observation(),report.run().scopeHash(),phase,report.run().environment(),
            item.deploymentId(),item.targetId(),release,image,checks);
        if ("ENVIRONMENT_RECHECK".equals(phase))
            require(proof.checks().contains("environmentReadback"),"FLEET_FRESH_PROOF_REQUIRED");
        if ("FORCE_STOP".equals(item.state()) || "FORCED".equals(phase) || "DESK_RECHECK".equals(phase)
                || "ENVIRONMENT_RECHECK".equals(phase) || "STOPPED_REAPPLY".equals(phase)) {
            var authorization = report.evidence().stream().filter(e -> item.id().equals(e.itemId())
                && e.phase().startsWith("FORCE_")).findFirst().orElseThrow(() -> denied("FLEET_FORCE_NOT_APPROVED"));
            require(proof.observedAt()>authorization.at().getEpochSecond()
                && proof.checks().contains("authorization:"+authorization.digest()),"FLEET_POST_STOP_PROOF_REQUIRED");
        }
        if ("DRAINED".equals(phase) || "REOPENED".equals(phase)) {
            require(report.evidence().stream()
                .filter(e -> item.id().equals(e.itemId()) && e.phase().startsWith("STOP_WORK_"))
                .allMatch(e -> proof.observedAt() > e.at().getEpochSecond()), "FLEET_POST_STOP_PROOF_REQUIRED");
        }
        return proof;
    }
}
