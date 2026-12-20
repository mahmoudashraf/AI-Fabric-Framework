package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.deployment.service.CoolifyApplicationSummary;
import com.ai.fabric.platform.backend.deployment.service.CoolifyTargetProfileConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AuthoringRecoveryTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AuthoringRecovery.Pin pin = new AuthoringRecovery.Pin(AuthoringRecovery.TARGET, "rel-01", "app",
        "sha256:workflow", "store", "receipt", "gpt-5.4-mini", 100, "private", "protected");

    @Test void verifiesExactPrivateWorkerImageAndNoOtherExposure() {
        var raw = mapper.createObjectNode().put("ports_exposes","8097").put("build_pack","dockerimage")
            .put("additional_servers_count",0).put("additional_networks_count",0);
        raw.putObject("destination").put("uuid","dest").putObject("server").put("uuid","worker");
        var target = mock(CoolifyTargetProfileConfig.class);
        when(target.serverUuid()).thenReturn("worker");
        when(target.destinationUuid()).thenReturn("dest");
        var app = new CoolifyApplicationSummary("app", AuthoringRecovery.APP_NAME,null,"running:healthy",
            "runtime","sha256-image",raw);
        AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:image");
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("other",app,target,"runtime","sha256:image"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:changed"))
            .isInstanceOf(ResponseStatusException.class);
        raw.put("ports_mappings","8097:8097");
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:image"))
            .isInstanceOf(ResponseStatusException.class);
        raw.remove("ports_mappings");
        when(target.serverUuid()).thenReturn("different");
        assertThatThrownBy(() -> AuthoringRecovery.requireApp("app",app,target,"runtime","sha256:image"))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void rejectsAnyLedgerDriftOrWrongPublishedWorkflow() {
        ObjectNode info = mapper.createObjectNode().put("success",true)
            .put("deploymentVersionId","v").put("aiFabricFrameworkVersion","f");
        var workflow = info.putObject("workflowAssistance").put("ready",true).put("enabled",true)
            .put("autonomousEnabled",true).put("contentHash",pin.workflow());
        ObjectNode budget = mapper.createObjectNode().put("storeUuid","store").put("runtimeFingerprint","receipt")
            .put("deploymentId",AuthoringRecovery.BRAIN).put("customerId","loomai-internal")
            .put("targetProfileId",AuthoringRecovery.TARGET).put("environment","production")
            .put("state","ACTIVE").put("stopped",false).put("effectiveExpiresAt",Instant.now().plusSeconds(100).toString());
        budget.putObject("effectiveLimits").put("costNanoUsd",100);
        AuthoringRecovery.requireReadback(pin,"v","f",info,budget);
        for (String field : new String[]{"runtimeFingerprint","customerId","targetProfileId","storeUuid","environment","state"}) {
            var changed = budget.deepCopy().put(field, "other");
            assertThatThrownBy(() -> AuthoringRecovery.requireReadback(pin,"v","f",info,changed))
                .isInstanceOf(ResponseStatusException.class);
        }
        budget.putObject("effectiveLimits").put("costNanoUsd",101);
        assertThatThrownBy(() -> AuthoringRecovery.requireReadback(pin,"v","f",info,budget))
            .isInstanceOf(ResponseStatusException.class);
        budget.putObject("effectiveLimits").put("costNanoUsd",100);
        workflow.put("contentHash","other");
        assertThatThrownBy(() -> AuthoringRecovery.requireReadback(pin,"v","f",info,budget))
            .isInstanceOf(ResponseStatusException.class);
    }
}
