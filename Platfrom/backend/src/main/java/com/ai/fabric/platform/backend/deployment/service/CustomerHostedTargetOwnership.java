package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedPolicy;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Objects;

/** External target registration is scoped to one Brain, not shared fleet placement. */
public final class CustomerHostedTargetOwnership {
    private static final ObjectMapper JSON = new ObjectMapper();
    private CustomerHostedTargetOwnership() { }

    public static boolean isCustomerHosted(DeploymentTargetProfileEntity target) {
        return target != null && target.getProviderType() == DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE;
    }

    public static boolean belongsTo(DeploymentEntity deployment, DeploymentTargetProfileEntity target) {
        if (!isCustomerHosted(target)) return true;
        if (deployment == null || deployment.getCustomerId() == null || deployment.getTenantId() == null) return false;
        try {
            var binding = JSON.readTree(target.getProviderConfigJson()).path("customerHosted");
            return CustomerHostedPolicy.CONTRACT.equals(binding.path("contract").asText())
                && Objects.equals(deployment.getId(), binding.path("deploymentId").asText())
                && Objects.equals(deployment.getCustomerId(), binding.path("customerId").asText())
                && Objects.equals(deployment.getTenantId(), binding.path("tenantId").asText())
                && Objects.equals(target.getId(), binding.path("targetId").asText())
                && Objects.equals(target.getEnvironmentName(), binding.path("environment").asText())
                && "CUSTOMER_KEY".equals(binding.path("fundingMode").asText());
        } catch (Exception invalid) { return false; }
    }
}
