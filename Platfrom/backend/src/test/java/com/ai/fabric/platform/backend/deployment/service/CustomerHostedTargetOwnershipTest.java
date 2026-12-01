package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.config.PlatformProvisioningProperties;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.*;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerHostedTargetOwnershipTest {
    private DeploymentTargetProfileEntity profile() {
        var target = new DeploymentTargetProfileEntity(); target.setId("host"); target.setEnvironmentName("staging");
        target.setProviderType(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE);
        target.setProviderConfigJson("""
            {"customerHosted":{"contract":"loomai-customer-hosted-compose-v1","deploymentId":"brain",
              "customerId":"customer","tenantId":"tenant","targetId":"host","environment":"staging","fundingMode":"CUSTOMER_KEY"}}
            """);
        return target;
    }

    @Test void ownedRegistrationCannotBeReusedByAnotherBrainTenantOrFundingContract() {
        var deployment = new DeploymentEntity(); deployment.setId("brain"); deployment.setCustomerId("customer"); deployment.setTenantId("tenant");
        var target = profile();
        assertThat(CustomerHostedTargetOwnership.belongsTo(deployment, target)).isTrue();
        deployment.setId("other"); assertThat(CustomerHostedTargetOwnership.belongsTo(deployment, target)).isFalse();
        deployment.setId("brain"); deployment.setTenantId("foreign");
        assertThat(CustomerHostedTargetOwnership.belongsTo(deployment, target)).isFalse();
        deployment.setTenantId("tenant"); target.setProviderConfigJson(target.getProviderConfigJson().replace("CUSTOMER_KEY", "FUNDED"));
        assertThat(CustomerHostedTargetOwnership.belongsTo(deployment, target)).isFalse();
        target.setProviderConfigJson("{"); assertThat(CustomerHostedTargetOwnership.belongsTo(deployment, target)).isFalse();
        target.setProviderType(DeploymentProviderType.COOLIFY);
        assertThat(CustomerHostedTargetOwnership.belongsTo(deployment, target)).isTrue();
    }

    @Test void customerOwnedHostCannotBecomeASharedPlatformDefault() {
        var targets = mock(DeploymentTargetProfileRepository.class);
        var target = profile(); when(targets.findById("host")).thenReturn(Optional.of(target));
        var service = new DeploymentTargetProfileService(mock(PlatformProvisioningProperties.class), targets,
            new ObjectMapper(), mock(PlatformAuditService.class));
        for (var request : java.util.List.of(new PatchDeploymentTargetProfileRequest(null,true,null,null),
            new PatchDeploymentTargetProfileRequest(null,null,true,null), new PatchDeploymentTargetProfileRequest(null,null,null,true))) {
            assertThatThrownBy(() -> service.patchProfile("host", request)).hasMessageContaining("cannot become shared");
        }
        verify(targets, never()).save(any());
    }
}
