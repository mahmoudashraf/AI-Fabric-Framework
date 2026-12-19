package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.PlatformAIWorkspaceProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/platform/installation")
public class InstallationController {
    private final SelfHostedIdentityService identities;
    private final PlatformAIWorkspaceProperties workspaces;

    public InstallationController(SelfHostedIdentityService identities, PlatformAIWorkspaceProperties workspaces) {
        this.identities = identities;
        this.workspaces = workspaces;
    }

    @GetMapping
    public ResponseEntity<InstallationConfiguration> summary() {
        var summary = identities.summary();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new InstallationConfiguration(
            summary.mode(), summary.customerIdentityProvider(), summary.setupRequired(),
            new EngageConfiguration(workspaces.standaloneBaseDomain())));
    }

    @PostMapping("/bootstrap")
    public ResponseEntity<SelfHostedIdentityService.BootstrapResult> bootstrap(
        @RequestHeader(value = "X-LoomAI-Setup-Token", required = false) String token,
        @RequestBody SelfHostedIdentityService.BootstrapRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(identities.bootstrap(token, request));
    }

    public record InstallationConfiguration(String mode, String customerIdentityProvider, boolean setupRequired,
                                            EngageConfiguration engage) { }
    public record EngageConfiguration(String baseDomain) { }
}
