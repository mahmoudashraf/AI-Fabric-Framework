package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

/** Exercise the published binding and the real channel codec without contacting a server. */
public final class WorkerGrantExchange {
    public static void main(String[] args) throws Exception {
        var dir = Path.of(args[0]);
        var json = new ObjectMapper();
        var binding = json.readTree(dir.resolve("reviewed.json").toFile())
            .at("/manifest/behaviorConfig/workflowAssistance/compiled/profiles").valueStream()
            .filter(p -> "repository-review".equals(p.path("id").textValue()) && "EXTERNAL".equals(p.path("execution").textValue()))
            .findFirst().orElseThrow().required("external");
        var channel = new WorkerChannel(json, binding, "a".repeat(32), "b".repeat(32));
        var state = json.createObjectNode().put("snapshotRef", "snapshot").put("reviewGrantRef", "grant").put("specialistId", "repository-review");
        for (String key : List.of("bindingId", "applicationSubject")) state.set(key, binding.required(key));
        if (args[1].equals("request")) {
            json.writeValue(dir.resolve("authorize.json").toFile(), channel.authorizationRequest(state));
            return;
        }
        var responses = WorkerJson.input(json).readTree(java.nio.file.Files.readAllBytes(dir.resolve("grants.json")));
        assertThat(responses.size()).isEqualTo(2);
        for (var mode : List.of("SOURCE", "EVIDENCE")) {
            var grant = channel.validateGrant(state, responses.required(mode));
            assertThat(grant.required("specialistId").textValue()).isEqualTo("repository-review");
            var resumed = state.deepCopy().put("deadline", grant.required("expiresAt").longValue());
            resumed.set("scope", grant.required("evidenceScope"));
            channel.validateGrant(resumed, grant);
            var changed = ((com.fasterxml.jackson.databind.node.ObjectNode)grant).deepCopy().put("specialistId", "unrelated");
            assertThatThrownBy(() -> channel.validateGrant(resumed, changed)).isInstanceOf(ResponseStatusException.class);
            var mixed = ((com.fasterxml.jackson.databind.node.ObjectNode)grant).deepCopy().put("workerCapability", "RETIRED");
            assertThatThrownBy(() -> channel.validateGrant(resumed, mixed)).isInstanceOf(ResponseStatusException.class);
        }
        System.out.println("PASS: paired worker grants, both modes, resume and cross-specialist and legacy denial");
    }
}
