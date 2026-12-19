package com.ai.fabric.platform.backend.deployment.web;

import com.ai.fabric.platform.backend.deployment.service.BrainRebuildService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/deployments/{id}/rebuild/{source}")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
@RequiredArgsConstructor
public class BrainRebuildController {
    private final BrainRebuildService service;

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

    @PostMapping("/advance")
    public BrainRebuildService.Job advance(@PathVariable String id, @PathVariable String source,
                                           @RequestHeader("Idempotency-Key") String operationId) {
        return service.advance(id,source,operationId);
    }
}
