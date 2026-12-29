package com.ai.fabric.platform.backend.deployment.web;

import com.ai.fabric.platform.backend.deployment.service.*;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/platform/brain-upgrades")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@RequiredArgsConstructor
public class BrainFleetController {
    private final FleetInventory inventory;
    private final FleetCoordinator coordinator;
    private final FleetReleaseTrust trust;
    private final FleetConsumerHandoff handoff;
    private final FleetPlacement placement;
    private final FleetWorkStop workStop;
    private final FleetFirstInstallation firstInstallation;

    @PostMapping("/installations")
    public com.ai.fabric.platform.backend.deployment.model.DeploymentReleaseSummary install(
            @RequestBody FleetFirstInstallation.Apply request) {
        return firstInstallation.apply(request);
    }

    @PostMapping("/runs/{id}/supersede")
    public FleetLedger.Report supersede(@PathVariable String id, @RequestBody FleetCoordinator.Supersession request) {
        return coordinator.supersede(id,request);
    }

    @PostMapping("/runs/{id}/items/{item}/force")
    public FleetLedger.Report force(@PathVariable String id,@PathVariable String item,
                                    @RequestBody FleetCoordinator.Force request) {
        return coordinator.force(id,item,request);
    }

    @PostMapping("/runs/{id}/items/{item}/stop-work/preview")
    public FleetWorkStop.Preview previewStop(@PathVariable String id, @PathVariable String item,
                                              @RequestBody FleetWorkStop.Review review) {
        return workStop.preview(id,item,review);
    }

    @PostMapping("/runs/{id}/items/{item}/stop-work/confirm")
    public FleetLedger.Report confirmStop(@PathVariable String id, @PathVariable String item,
                                           @RequestBody FleetWorkStop.Confirmation confirmation) {
        return workStop.confirm(id,item,confirmation);
    }

    @PostMapping("/placements")
    public FleetLedger.Report embed(@RequestBody FleetPlacement.Request request) {
        return placement.request(request);
    }

    @GetMapping("/placements/{id}")
    public FleetPlacement.Binding binding(@PathVariable String id) { return placement.binding(id); }

    @PostMapping("/placements/{id}/{action:apply|verify|restore|restored|cancel}")
    public FleetLedger.Report placement(@PathVariable String id,@PathVariable String action,
                                        @RequestBody FleetCoordinator.Command command) {
        return placement.advance(id,action,command);
    }

    public record Inventory(List<FleetInventory.Row> targets,List<FleetLedger.Campaign> runs,boolean signingConfigured) {}

    @GetMapping("/inventory")
    public Inventory inventory() {
        return new Inventory(inventory.list(),coordinator.list(),trust.configured());
    }

    @GetMapping("/brains/{deploymentId}")
    @PreAuthorize("hasAnyRole('CUSTOMER_ADMIN','PLATFORM_ADMIN','PLATFORM_OPERATOR')")
    public FleetInventory.CustomerView customer(@PathVariable String deploymentId,
        @RequestParam(required=false) String targetProfileId) {
        return inventory.customer(deploymentId,targetProfileId);
    }

    @PostMapping("/plans")
    public FleetLedger.Report preview(@RequestBody FleetCoordinator.Plan plan) {
        return coordinator.preview(plan);
    }

    @GetMapping({"/plans/{id}", "/runs/{id}"})
    public FleetLedger.Report get(@PathVariable String id) {
        return coordinator.status(id);
    }

    @PostMapping("/plans/{id}/execute")
    public FleetLedger.Report execute(@PathVariable String id,@RequestBody FleetCoordinator.Command command) {
        return coordinator.execute(id,command);
    }

    @PostMapping("/plans/{id}/approve")
    public FleetLedger.Report approve(@PathVariable String id,@RequestBody FleetCoordinator.Command command) {
        return coordinator.move(id,null,FleetCoordinator.Op.APPROVE,command);
    }

    @PostMapping("/runs/{id}/{action:start|pause|resume|cancel}")
    public FleetLedger.Report control(@PathVariable String id,@PathVariable String action,
                                       @RequestBody FleetCoordinator.Command command) {
        return coordinator.move(id,null,FleetCoordinator.Op.valueOf(action.toUpperCase(Locale.ROOT)),command);
    }

    @PostMapping("/runs/{id}/items/{item}/bind")
    public FleetLedger.Report bind(@PathVariable String id, @PathVariable String item,
                                    @RequestBody FleetCoordinator.Command command) {
        return handoff.bind(id, item, command);
    }

    @PostMapping("/runs/{id}/items/{item}/{action:drain|release|apply|recheck|reindex|verify|fail|rollback}")
    public FleetLedger.Report item(@PathVariable String id,@PathVariable String item,@PathVariable String action,
                                    @RequestBody FleetCoordinator.Command command) {
        return coordinator.move(id,item,FleetCoordinator.Op.valueOf(action.toUpperCase(Locale.ROOT)),command);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<java.util.Map<String,String>> refused(ResponseStatusException error) {
        String reason = error.getReason();
        return org.springframework.http.ResponseEntity.status(error.getStatusCode()).body(java.util.Map.of("message",
            reason!=null && reason.matches("FLEET_[A-Z_]{1,88}") ? reason : "FLEET_CHECK_REFUSED"));
    }
}
