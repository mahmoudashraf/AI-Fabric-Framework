package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.model.RenameDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DeploymentNameService {
    private final DeploymentRepository deployments;
    private final DeploymentAccessService access;
    private final PlatformAuditService audit;

    public DeploymentNameService(DeploymentRepository deployments, DeploymentAccessService access, PlatformAuditService audit) {
        this.deployments = deployments;
        this.access = access;
        this.audit = audit;
    }

    @Transactional
    public Name rename(String id, RenameDeploymentRequest request) {
        var deployment = deployments.findByIdForUpdate(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Smart Brain not found."));
        access.requireDeploymentAdminAccess(deployment);
        String name = request == null || request.name() == null ? "" : request.name().trim();
        if (name.length() < 2 || name.length() > 255)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a name between 2 and 255 characters.");
        String previous = deployment.getName();
        if (!name.equals(previous)) {
            // A narrow update cannot overwrite release, ownership or connection state.
            deployments.updateName(id, name, Instant.now());
            audit.record("DEPLOYMENT_RENAMED", "DEPLOYMENT", id,
                Map.of("deploymentId", id, "previousName", previous, "name", name));
        }
        return new Name(id, name);
    }

    public record Name(String id, String name) { }
}
