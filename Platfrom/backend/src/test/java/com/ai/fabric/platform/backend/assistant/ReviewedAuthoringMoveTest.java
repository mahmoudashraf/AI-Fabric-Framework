package com.ai.fabric.platform.backend.assistant;

import com.ai.fabric.platform.backend.deployment.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static com.ai.fabric.platform.backend.assistant.ReviewedAuthoringMove.*;
import static org.junit.jupiter.api.Assertions.*;

class ReviewedAuthoringMoveTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String BASE = "https://staging-api.loomai.pro";

    @Test void privateWorkerAndExactImageOnly() {
        var url = "http://172.29.171.2:8080/api/v1";
        var config = new CoolifyTargetProfileConfig(url, "k0smpuyfyay6u7jop0puq0nd", "staging",
            "u1tx5jkatios27oojki6neco", "eyqto7ukan4jss0n6kva3nhg", "0gupic1qrsbuvqonmqbvarwy",
            null, null, 5, 120, false, true, "8097", null, null);
        var connection = new CoolifyConnection(url, "fixture", config);
        var raw = mapper.createObjectNode().put("ports_exposes", "8097");
        var app = new CoolifyApplicationSummary(APP, "loomai-staging-authoring", null, "running:healthy",
            IMAGE, "sha256-" + DIGEST, raw);
        checkApp(app, connection);
        assertThrows(ResponseStatusException.class, () -> checkApp(app, new CoolifyConnection("https://elsewhere", "", config)));
        raw.put("ports_mappings", "8097:8097");
        assertThrows(ResponseStatusException.class, () -> checkApp(app, connection));
    }

    @Test void noFallbackToOrdinaryProviderProvisioning() {
        String[] fields = {BASE, URL, TARGET, VERSION, "sha256:" + DIGEST, "sha256:" + WORKFLOW, WORKFLOW, MOUNT};
        check(fields, 2);
        assertThrows(ResponseStatusException.class, () -> check(fields, 1));
        for (int i = 0; i < fields.length; i++) {
            String[] wrong = fields.clone();
            wrong[i] = "other";
            assertThrows(ResponseStatusException.class, () -> check(wrong, 2));
        }
    }

    private void check(String[] f, int generation) {
        checkRelease(f[0], f[1], f[2], f[3], generation, f[4], f[5], f[6], f[7]);
    }

    @Test void rejectDifferentLedgerOwnerSpendExpiryOrWorkflow() {
        var now = Instant.parse("2026-12-18T15:00:00Z");
        var info = mapper.createObjectNode().put("success",true).put("deploymentVersionId",VERSION)
            .put("aiFabricFrameworkVersion","0.8.72");
        info.putObject("workflowAssistance").put("enabled",true).put("ready",true)
            .put("autonomousEnabled",true).put("contentHash","sha256:" + WORKFLOW);
        var budget = mapper.createObjectNode().put("customerId","loomai-internal").put("deploymentId",BRAIN)
            .put("targetProfileId",TARGET).put("environment","staging").put("state","ACTIVE").put("stopped",false)
            .put("approvalId","staging-authoring-1218-qualification")
            .put("storeUuid","5d183f5f-51e4-4359-a82f-c6aa8d1e32ae")
            .put("runtimeFingerprint","18f37199297129f6131c06e2c52c43d7a00b1b2e7218197de7fc0bc9dfe03e80")
            .put("effectiveExpiresAt","2026-12-19T06:20:00Z").put("chatAttempts",2).put("providerAttempts",3);
        budget.putObject("effectiveLimits").put("costNanoUsd",450000000).put("chatAttempts",6).put("totalTokens",600000);
        budget.putObject("accountedUsage").put("costNanoUsd",6654750);
        checkNative(info, budget, now);
        for (String field : new String[]{"customerId","deploymentId","targetProfileId","approvalId","storeUuid",
                "runtimeFingerprint","environment","accountedUsage","effectiveLimits","stopped"}) {
            var altered = budget.deepCopy();
            altered.remove(field);
            assertThrows(ResponseStatusException.class, () -> checkNative(info, altered, now));
        }
        assertThrows(ResponseStatusException.class, () -> checkNative(info, budget, Instant.parse("2026-12-19T06:20:00Z")));
        info.remove("workflowAssistance");
        assertThrows(ResponseStatusException.class, () -> checkNative(info, budget, now));
    }
}
