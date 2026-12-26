package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** Checks publication equivalence only. Never creates an approval or authorizes a binding edit. */
@Component
@RequiredArgsConstructor
public class FleetConnectionContinuity {
    private final FleetLedger ledger;
    private final DeploymentVersionRepository versions;
    private final ObjectMapper mapper;

    public void requireEquivalent(String brain, String target, String previous, String current) {
        String framework = ledger.connectionFramework(brain, target, previous, current);
        var before = published(brain, previous);
        var after = published(brain, current);
        require(framework.equals(after.getAiFabricFrameworkVersion())
            && !framework.equals(before.getAiFabricFrameworkVersion())
            && FleetInspection.configuration(mapper, before).equals(FleetInspection.configuration(mapper, after)),
            "FLEET_CONNECTION_DRIFT");
    }

    private DeploymentVersionEntity published(String brain, String id) {
        return versions.findById(id).filter(v -> brain.equals(v.getDeploymentId()) && "PUBLISHED".equals(v.getStatus()))
            .orElseThrow(() -> denied("FLEET_CONNECTION_VERSION"));
    }
}
