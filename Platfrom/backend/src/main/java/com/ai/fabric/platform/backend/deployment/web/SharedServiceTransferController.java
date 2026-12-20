package com.ai.fabric.platform.backend.deployment.web;

import com.ai.fabric.platform.backend.deployment.service.SharedServiceTransfer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "platform.shared-transfer.enabled", havingValue = "true")
@RequestMapping("/api/platform/shared-service-transfer")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class SharedServiceTransferController {
    private final SharedServiceTransfer transfer;

    public SharedServiceTransferController(SharedServiceTransfer transfer) { this.transfer = transfer; }

    @PostMapping("/review")
    public SharedServiceTransfer.Review review() { return transfer.review(); }

    @PostMapping(path = "/prepare", consumes = "application/json")
    public SharedServiceTransfer.Result prepare(@RequestBody SharedServiceTransfer.Confirmation command) {
        return transfer.confirm(SharedServiceTransfer.Step.PREPARE,command);
    }

    @PostMapping(path = "/recover", consumes = "application/json")
    public SharedServiceTransfer.Result recover(@RequestBody SharedServiceTransfer.Confirmation command) {
        return transfer.confirm(SharedServiceTransfer.Step.RECOVER,command);
    }

    @PostMapping(path = "/activate", consumes = "application/json")
    public SharedServiceTransfer.Result activate(@RequestBody SharedServiceTransfer.Confirmation command) {
        return transfer.confirm(SharedServiceTransfer.Step.ACTIVATE,command);
    }
}
