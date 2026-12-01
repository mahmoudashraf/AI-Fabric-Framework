package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

/** Public integration metadata comes from the frozen destination, never copied source-target credentials. */
@Service
public class CustomerHostedRuntimeSecurityProjection {
    private final DeploymentRuntimeAuthorityService authority;
    private final ObjectMapper mapper;
    public CustomerHostedRuntimeSecurityProjection(DeploymentRuntimeAuthorityService authority, ObjectMapper mapper) {
        this.authority = authority; this.mapper = mapper;
    }

    public RuntimeAuthorityBinding binding(DeploymentEntity deployment, DeploymentVersionEntity version, DeploymentReleaseEntity release) {
        if (release.getProviderType() != DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE)
            throw new IllegalArgumentException("Customer-hosted release is required.");
        return authority.requireReleaseUnchangedForRead(deployment, version, release).binding();
    }

    public ObjectNode project(DeploymentVersionEntity version, RuntimeAuthorityBinding binding) {
        try {
            ObjectNode security = (ObjectNode) mapper.readTree(version.getSecurityConfigJson()).deepCopy();
            boolean publicRequested = ManagedDeploymentProfileCatalog.publicRuntimeRequested(security);
            security.put("privateRuntimeAcceptedIssuers", binding.privateIssuer());
            security.put("privateRuntimeAcceptedAudiences", binding.privateAudience());
            security.put("corsAllowedOrigins", String.join(",", binding.allowedOrigins()));
            security.put("corsAllowedOriginPatterns", "");
            if (publicRequested) {
                security.put("publicRuntimeTokenIssuer", binding.publicIssuer());
                security.put("publicRuntimeAcceptedIssuers", binding.publicIssuer());
                security.put("publicRuntimeAcceptedAudiences", binding.publicAudience());
                security.put("publicRuntimeDefaultAudience", binding.publicAudience());
            }
            return security;
        } catch (Exception invalid) { throw new IllegalStateException("Customer-hosted published security is unavailable."); }
    }
}
