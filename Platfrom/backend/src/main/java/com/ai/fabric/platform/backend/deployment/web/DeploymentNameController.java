package com.ai.fabric.platform.backend.deployment.web;

import com.ai.fabric.platform.backend.deployment.model.RenameDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.service.DeploymentNameService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/deployments/{deploymentId}/name")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN','PLATFORM_OPERATOR','CUSTOMER_ADMIN')")
public class DeploymentNameController {
    private final DeploymentNameService names;

    public DeploymentNameController(DeploymentNameService names) { this.names = names; }

    @PutMapping
    public DeploymentNameService.Name rename(@PathVariable String deploymentId, @Valid @RequestBody RenameDeploymentRequest request) {
        return names.rename(deploymentId, request);
    }
}
