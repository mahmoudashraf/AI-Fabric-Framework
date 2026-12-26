package com.ai.fabric.platform.backend.deployment.web;

import com.ai.fabric.platform.backend.deployment.service.BrainRebuildService;
import com.ai.fabric.platform.backend.deployment.service.ProductionRecoveryReview;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/deployments/{id}/rebuild/{source}")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@RequiredArgsConstructor
public class BrainRebuildController {
    private final BrainRebuildService service;

    @GetMapping("/production-review")
    public ProductionRecoveryReview.Result review(@PathVariable String id, @PathVariable String source) {
        return service.inspectProduction(id,source);
    }

    @GetMapping("/available")
    public boolean available(@PathVariable String id, @PathVariable String source) {
        return service.available(id,source);
    }

    @GetMapping("/preview")
    public BrainRebuildService.Preview preview(@PathVariable String id, @PathVariable String source) {
        return service.preview(id,source);
    }

    @PostMapping
    public BrainRebuildService.Job start(@PathVariable String id, @PathVariable String source,
                                         @RequestBody BrainRebuildService.Confirmation confirmation) {
        return service.start(id,source,confirmation);
    }

    @PostMapping("/recheck-index")
    public BrainRebuildService.Job recheckIndex(@PathVariable String id, @PathVariable String source,
                                                @RequestBody BrainRebuildService.Confirmation confirmation) {
        return service.recheckIndex(id,source,confirmation);
    }

    @PostMapping("/advance")
    public BrainRebuildService.Job advance(@PathVariable String id, @PathVariable String source,
                                           @RequestHeader("Idempotency-Key") String operationId) {
        return service.advance(id,source,operationId);
    }
}
