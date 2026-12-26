package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.tenant.service.PlatformCustomerConsumerService;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** Moves one existing client of a verified release without releasing the Fleet claim. */
@Service
@RequiredArgsConstructor
public class FleetConsumerHandoff {
    private final FleetLedger ledger;
    private final FleetInspection inspection;
    private final FleetReleaseTrust trust;
    private final PlatformCustomerConsumerService consumers;

    record Review(String scopeHash, String itemId, String customerId, String tenantId, String consumerId,
                  String sourceRelease, String destinationRelease, long bindingRevision, long revision,
                  String operationKey, long observedAt) {}

    // Only minted inside the administrative Fleet transaction, never deserialized from a request.
    public static final class Permit {
        private final Review review;
        private final FleetLedger.Item item;
        private Permit(Review review, FleetLedger.Item item) {
            this.review = review;
            this.item = item;
        }
        public String customer() { return review.customerId(); }
        public String consumer() { return review.consumerId(); }
        public String source() { return review.sourceRelease(); }
        public String destination() { return review.destinationRelease(); }
        public long revision() { return review.bindingRevision(); }
        public String operationKey() { return review.operationKey(); }
        public String itemId() { return item.id(); }
        public String deployment() { return item.deploymentId(); }
        public String target() { return item.targetId(); }
    }

    @Transactional
    public FleetLedger.Report bind(String id, String itemId, FleetCoordinator.Command command) {
        long start = System.nanoTime();
        String actor = FleetInventory.actor();
        require(command != null, "FLEET_COMMAND_REQUIRED");
        String active = ledger.lock();
        String hash = inspection.hash(List.of(id, itemId, "BIND", command));
        String replay = ledger.replay(command.operationKey(), hash, actor);
        if (replay != null) return ledger.read(replay, false);
        var report = ledger.read(id, true);
        var run = report.run();
        require(id.equals(active) && run.approvedBy() != null && run.revision() == command.revision()
            && run.scopeHash().equals(command.scopeHash()), "FLEET_STALE_REVIEW");
        var item = report.items().stream().filter(i -> !"VERIFIED".equals(i.state())).findFirst()
            .orElseThrow(() -> denied("FLEET_ALREADY_COMPLETE"));
        boolean rollback = item.rollbackRelease() != null;
        String destination = rollback ? item.rollbackRelease() : item.newRelease();
        require(itemId.equals(item.id()) && destination != null && item.changedFields().isEmpty()
            && Set.of("APPLYING","VERIFYING","ROLLING_BACK").contains(run.state())
            && Set.of("APPLYING","VERIFYING","ROLLING_BACK").contains(item.state()), "FLEET_HANDOFF_NOT_READY");
        var review = trust.signed(command.observation(), "consumer", Review.class);
        long now = Instant.now().getEpochSecond();
        require(review != null && itemId.equals(review.itemId()) && run.scopeHash().equals(review.scopeHash())
            && command.operationKey().equals(review.operationKey()) && review.revision() == run.revision()
            && review.bindingRevision() > 0 && review.consumerId() != null && !review.consumerId().isBlank()
            && (item.sourceRelease().equals(review.sourceRelease()) || rollback && item.newRelease().equals(review.sourceRelease()))
            && destination.equals(review.destinationRelease()) && review.observedAt() <= now
            && review.observedAt() >= now - 300, "FLEET_HANDOFF_REVIEW_REQUIRED");
        var manifest = report.manifest();
        if (!rollback) inspection.checkRelease(manifest);
        var current = inspection.inspect(item.deploymentId(), item.targetId(), destination, manifest, false, null);
        require(current.brain().getCustomerId().equals(review.customerId())
            && current.brain().getTenantId().equals(review.tenantId())
            && (rollback ? item.sourceVersion() : item.desiredVersion()).equals(current.version().getId())
            && (rollback ? item.sourceArtifact() : manifest.runtimeArtifact()).equals(current.current().getSourceArtifactId())
            && (rollback ? item.sourceImage() : manifest.runtime().index()).equals(current.image())
            && item.desiredConfig().equals(current.config()) && item.mode().equals(current.mode()), "FLEET_HANDOFF_DRIFT");
        FleetReleaseTrust.require(!FleetPlacement.MODE.equals(item.mode()), "FLEET_PLACEMENT_ONLY");
        var result = consumers.updateFleetBinding(new Permit(review, item));
        require(destination.equals(result.boundReleaseId()) && result.bindingRevision() == review.bindingRevision()+1
            && item.deploymentId().equals(result.boundDeploymentId()) && item.targetId().equals(result.boundTargetProfileId())
            && review.consumerId().equals(result.consumerId()), "FLEET_HANDOFF_FAILED");
        ledger.event(id, run.revision(), itemId, command.operationKey(), hash, actor, "BIND", run.state(),
            inspection.hash(review), null, start);
        return ledger.read(id, false);
    }
}
