package com.ai.fabric.platform.backend.assistant;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/configuration-assistant/managed-brain")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class ManagedAssistantController {
    private final ManagedAssistantRuntime runtime;
    private final SelfHostedManagedAssistantBootstrap localBootstrap;
    public ManagedAssistantController(ManagedAssistantRuntime runtime, SelfHostedManagedAssistantBootstrap localBootstrap) {
        this.runtime = runtime; this.localBootstrap = localBootstrap;
    }
    @PostMapping("/install")
    public Map<String, Object> install(@RequestBody ManagedAssistantRuntime.Install request) { return runtime.install(request); }
    @PostMapping("/install-local")
    public SelfHostedManagedAssistantBootstrap.Installation installLocal(@RequestBody SelfHostedManagedAssistantBootstrap.Install request) {
        return localBootstrap.install(request);
    }
    @PostMapping("/drafts/{environment:staging|production}")
    public SelfHostedManagedAssistantBootstrap.Installation createDraft(@PathVariable String environment,
            @RequestBody SelfHostedManagedAssistantBootstrap.Install request) {
        return localBootstrap.installFleetDraft(request, environment);
    }
}
