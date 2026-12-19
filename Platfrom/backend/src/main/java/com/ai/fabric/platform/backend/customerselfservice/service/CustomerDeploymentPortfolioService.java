package com.ai.fabric.platform.backend.customerselfservice.service;

import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.CustomerDeploymentSummary;
import com.ai.fabric.platform.backend.customerselfservice.repository.CustomerOfferDeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.ai.fabric.platform.backend.customerselfservice.model.CustomerSelfServiceException.Code.RESOURCE_SCOPE_MISMATCH;
import static com.ai.fabric.platform.backend.customerselfservice.model.CustomerSelfServiceException.deny;

@Service
public class CustomerDeploymentPortfolioService {
    private final CustomerOfferEntitlementService access;
    private final CustomerOfferDeploymentRepository associations;
    private final DeploymentRepository deployments;
    private final com.ai.fabric.platform.backend.config.InstallationProperties installation;

    public CustomerDeploymentPortfolioService(CustomerOfferEntitlementService access,
                                              CustomerOfferDeploymentRepository associations,
                                              DeploymentRepository deployments) {
        this(access, associations, deployments, new com.ai.fabric.platform.backend.config.InstallationProperties());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CustomerDeploymentPortfolioService(CustomerOfferEntitlementService access,
        CustomerOfferDeploymentRepository associations, DeploymentRepository deployments,
        com.ai.fabric.platform.backend.config.InstallationProperties installation) {
        this.access = access;
        this.associations = associations;
        this.deployments = deployments;
        this.installation = installation;
    }

    @Transactional(readOnly = true)
    public List<CustomerDeploymentSummary> deployments() {
        var actor = access.requireCustomerActor();
        if (installation.selfHosted()) {
            return deployments.findByCustomerIdAndArchivedAtIsNullOrderByUpdatedAtDesc(actor.customerId()).stream()
                .map(deployment -> new CustomerDeploymentSummary(deployment.getId(), deployment.getName(),
                    deployment.getEnvironmentName(), deployment.getStatus(), deployment.getTenantId(), null,
                    "production".equalsIgnoreCase(deployment.getEnvironmentName())
                        ? com.ai.fabric.platform.backend.selfhosted.SelfHostedCatalogBootstrapService.PRODUCTION_TARGET
                        : com.ai.fabric.platform.backend.selfhosted.SelfHostedCatalogBootstrapService.STAGING_TARGET,
                    null, 0, deployment.getActiveVersionId(), deployment.getCreatedAt())).toList();
        }
        return associations.findByCustomerIdOrderByCreatedAtDesc(actor.customerId()).stream().flatMap(association -> {
            var deployment = deployments.findById(association.getDeploymentId())
                .orElseThrow(() -> deny(RESOURCE_SCOPE_MISMATCH));
            if (!actor.customerId().equals(deployment.getCustomerId())
                || !association.getTenantId().equals(deployment.getTenantId())) {
                throw deny(RESOURCE_SCOPE_MISMATCH);
            }
            if (deployment.getArchivedAt() != null) return java.util.stream.Stream.<CustomerDeploymentSummary>empty();
            return java.util.stream.Stream.of(new CustomerDeploymentSummary(deployment.getId(), deployment.getName(), deployment.getEnvironmentName(),
                deployment.getStatus(), deployment.getTenantId(), association.getOfferId(),
                association.getBootstrapTargetProfileId(), association.getOfferFingerprint(),
                association.getAuthorizationEntitlementRevision(), deployment.getActiveVersionId(), association.getCreatedAt()));
        }).toList();
    }
}
