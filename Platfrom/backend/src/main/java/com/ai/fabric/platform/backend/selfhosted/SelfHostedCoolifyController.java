package com.ai.fabric.platform.backend.selfhosted;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/self-hosted")
@ConditionalOnProperty(prefix = "platform.installation", name = "mode", havingValue = "SELF_HOSTED")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class SelfHostedCoolifyController {
    private final SelfHostedCoolifyRegistration registration;
    public SelfHostedCoolifyController(SelfHostedCoolifyRegistration registration) { this.registration = registration; }
    @PostMapping("/coolify")
    public SelfHostedCoolifyRegistration.Result register(@RequestBody SelfHostedCoolifyRegistration.Request request) {
        return registration.register(request);
    }
}
