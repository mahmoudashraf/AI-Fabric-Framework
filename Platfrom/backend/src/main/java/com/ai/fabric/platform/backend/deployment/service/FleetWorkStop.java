package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.budget.ProviderUsageRuntimeClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** Only the outgoing release can classify or stop its work. This never dispatches a deployment. */
@Service
@Transactional
@RequiredArgsConstructor
public class FleetWorkStop {
    public enum Reason { MAINTENANCE, RECOVERY, SECURITY }
    public enum Action { REQUEST_CANCEL, RETIRE_EXPIRED_DELIVERY, SETTLING, UNRESOLVED }
    public enum Route { DIRECT, CHAT }
    public record Work(String reference, Route route, Action action) {}
    public record Review(long revision, String scopeHash) {}
    public record Preview(String operationId, String scope, String releaseId, long expiresAt,
                          boolean draining, List<Work> work) {}
    public record Confirmation(Review review, String operationId, String confirmDeploymentId, Reason reason) {}
    private record Receipt(String operationId, String scope, String releaseId, int cancellations, int expiredDeliveries) {}

    private final FleetLedger ledger;
    private final FleetCoordinator coordinator;
    private final FleetInspection inspection;
    private final DeploymentTargetContextService contexts;
    private final DeploymentRuntimeAuthorityService authority;
    private final ProviderUsageRuntimeClient client;
    private final ObjectMapper mapper;

    public Preview preview(String run, String item, Review review) {
        var actor = FleetInventory.actor();
        require(run.equals(ledger.lock()) && review != null, "FLEET_NOT_ACTIVE");
        var target = coordinator.stopTarget(run,item,review.revision(),review.scopeHash());
        var scope = scope(target,actor);
        var result = exchange(target,scope,null,Preview.class);
        require(scope.equals(result.scope()) && target.item().sourceRelease().equals(result.releaseId())
            && result.work()!=null && result.work().size()<=128
            && result.work().stream().allMatch(w -> w != null && w.action()!=null && w.route()!=null
                && w.reference()!=null && w.reference().matches("[a-zA-Z0-9:_/+=.-]{16,160}")),
            "FLEET_WORK_RECEIPT_INVALID");
        return result;
    }

    public FleetLedger.Report confirm(String run, String item, Confirmation command) {
        long started = System.nanoTime();
        String actor = FleetInventory.actor();
        String active = ledger.lock();
        require(command!=null && command.review()!=null && command.reason()!=null && command.operationId()!=null
            && command.operationId().matches("[0-9a-f-]{36}"), "FLEET_STOP_CONFIRMATION_REQUIRED");
        String key = "stop-" + command.operationId();
        String hash = inspection.hash(List.of(run,item,command));
        var replay = ledger.replay(key,hash,actor);
        if (replay!=null) return coordinator.status(replay);
        require(run.equals(active), "FLEET_NOT_ACTIVE");
        var target = coordinator.stopTarget(run,item,command.review().revision(),command.review().scopeHash());
        var source = target.item();
        require(source.deploymentId().equals(command.confirmDeploymentId()),"FLEET_STOP_CONFIRMATION_REQUIRED");
        var scope = scope(target,actor);
        var result = exchange(target,scope,command,Receipt.class);
        require(scope.equals(result.scope()) && source.sourceRelease().equals(result.releaseId())
            && command.operationId().equals(result.operationId()) && result.cancellations()>=0
            && result.expiredDeliveries()>=0 && result.cancellations()+(long)result.expiredDeliveries()<=128
            && result.cancellations()+result.expiredDeliveries()>0, "FLEET_WORK_RECEIPT_INVALID");
        ledger.state(item,"DRAINING","STOP_REQUESTED_"+result.cancellations()+"_EXPIRED_DELIVERIES_"+result.expiredDeliveries());
        ledger.event(run,command.review().revision(),item,key,hash,actor,"STOP_WORK_"+command.reason(),"RUNNING",
            inspection.hash(result),null,started);
        return coordinator.status(run);
    }

    private String scope(FleetCoordinator.StopTarget target, String actor) {
        var run = target.report().run();
        // The source fingerprint includes tenant, customer, authority, storage and placement.
        return inspection.hash(List.of("stop-work",actor,run.id(),run.revision(),run.scopeHash(),
            run.digest(),target.item(),target.report().manifest().runtimeArtifact()));
    }

    private <T> T exchange(FleetCoordinator.StopTarget target, String scope, Confirmation stop, Class<T> type) {
        var item = target.item();
        var brain = target.source().brain();
        var context = contexts.resolveOwnedRead(item.deploymentId(),item.targetId(),item.sourceRelease(),
            brain.getCustomerId(),brain.getTenantId());
        try {
            var behavior = mapper.readTree(context.version().getBehaviorConfigJson());
            var workflow = behavior.at("/workflowAssistance/contentHash");
            require(DeploymentReleaseVerificationService.requiresWorkerDrain(behavior)
                && workflow.isTextual() && !workflow.asText().isBlank(), "FLEET_NO_WORKER_DRAIN");
            var request = mapper.createObjectNode().put("scope",scope).put("targetId",item.targetId())
                .put("releaseId",item.sourceRelease()).put("workflowHash",workflow.asText());
            if (stop!=null) request.put("operationId",stop.operationId()).put("reason",stop.reason().name());
            byte[] body = mapper.writeValueAsBytes(request);
            var headers = authority.issueWorkerUpgradeHeaders(context.deployment(),context.release(),body,stop!=null);
            JsonNode response = client.workerUpgrade(context.runtimeBaseUrl(),stop!=null,body,headers);
            require(response!=null && response.isObject(),"FLEET_WORK_RECEIPT_INVALID");
            return mapper.treeToValue(response,type);
        } catch (java.io.IOException | IllegalStateException unavailable) {
            throw denied(stop==null ? "FLEET_WORK_PREVIEW_UNAVAILABLE" : "FLEET_STOP_UNVERIFIED_REFRESH_PREVIEW");
        }
    }
}
