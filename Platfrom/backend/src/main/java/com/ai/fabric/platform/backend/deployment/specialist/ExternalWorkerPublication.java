package com.ai.fabric.platform.backend.deployment.specialist;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationEndpointPolicy;
import com.ai.fabric.platform.backend.mcp.connection.McpConnectionRepository;
import com.ai.fabric.platform.backend.mcp.connection.McpDiscoverySnapshotRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.CONFLICT;

/** Draft metadata is not proof of business authorization or discovery. Apply also runs the live MCP metadata gate. */
@Service
public class ExternalWorkerPublication {
    private final McpConnectionRepository connections;
    private final McpDiscoverySnapshotRepository discoveries;
    private final ObjectMapper mapper;
    private final ExternalIntegrationEndpointPolicy endpoints;

    public ExternalWorkerPublication(McpConnectionRepository connections, McpDiscoverySnapshotRepository discoveries,
                                     ObjectMapper mapper, ExternalIntegrationEndpointPolicy endpoints) {
        this.connections = connections;
        this.discoveries = discoveries;
        this.mapper = mapper;
        this.endpoints = endpoints;
    }

    public void requireReviewed(DeploymentEntity deployment, JsonNode behavior, JsonNode actions, String applyTarget) {
        var config = behavior.path(WorkflowAssistanceCompiler.FIELD);
        var bundle = config.path("compiled");
        var compiler = new WorkflowAssistanceCompiler(mapper);
        compiler.validateConfiguration(behavior);
        compiler.verifyCompiled(bundle, config.path("contentHash").asText());
        if (!ExternalWorkerBinding.enabled(behavior) || !"BUSINESS_CHAT".equals(bundle.path("entryPoint").textValue())
            || !ExternalWorkerBinding.allPins(behavior, actions).equals(bundle.path(ExternalWorkerBinding.PINS))) throw drift();
        var compiled = new HashMap<String, JsonNode>();
        for (var member : bundle.path("profiles")) if (ExternalWorkerBinding.external(member))
            compiled.put(member.path("id").asText(), member.path("external"));
        for (var profile : ExternalWorkerBinding.profiles(behavior)) {
            var worker = profile.path("external");
            if (!worker.equals(compiled.remove(profile.path("id").asText()))) throw drift();
            requireConnection(deployment, worker, actions, applyTarget);
        }
        if (!compiled.isEmpty()) throw drift();
    }

    private void requireConnection(DeploymentEntity deployment, JsonNode worker, JsonNode actions, String applyTarget) {
        var pins = ExternalWorkerBinding.pins(worker, actions);
        var first = pins.path(worker.path("startAction").textValue());
        String id = first.path("connectionId").textValue();
        var row = connections.findById(id).orElseThrow(ExternalWorkerPublication::drift);
        if (deployment.getCustomerId() == null || !deployment.getCustomerId().equals(row.getCustomerId())
            || !deployment.getId().equals(row.getDeploymentId()) || !"ACTIVE".equals(row.getStatus())
            || !"BUSINESS".equals(row.getConnectionModel())
            || !("CONFIGURED".equals(row.getAuthStatus()) || "CONNECTED".equals(row.getAuthStatus()))
            || row.getRevision() != first.path("connectionRevision").longValue()
            || !first.path("serverRef").textValue().equals(row.getServerRef())
            || !first.path("targetProfileId").textValue().equals(row.getTargetProfileId())
            || row.getLastDiscoveryId() == null) throw drift();
        var snapshot = discoveries.findById(row.getLastDiscoveryId()).orElseThrow(ExternalWorkerPublication::drift);
        if (!id.equals(snapshot.getConnectionId()) || row.getRevision() != snapshot.getConnectionRevision()
            || !digest(snapshot.getSnapshotJson()).equals(snapshot.getContentHash())) throw drift();
        JsonNode saved;
        try { saved = mapper.readTree(snapshot.getSnapshotJson()); }
        catch (Exception invalid) { throw drift(); }
        if (!saved.path("complete").isBoolean() || !saved.path("complete").booleanValue()
            || !id.equals(saved.path("connectionId").textValue()) || row.getRevision() != saved.path("connectionRevision").asLong(-1)
            || !saved.path("tools").isArray()) throw drift();
        var tools = new HashMap<String, JsonNode>();
        for (var tool : saved.path("tools")) if (tools.put(tool.path("name").textValue(), tool) != null) throw drift();
        for (var action : actions.path("actions")) {
            String name = action.path("name").asText();
            if (!pins.has(name)) continue;
            var pin = pins.get(name);
            String toolName = pin.path("toolName").textValue();
            var tool = tools.get(toolName);
            if (tool == null || !tool.path("compatible").booleanValue()
                || !name.equals("mcp_" + digest(id + "\n" + toolName).substring(0, 24))
                || !pin.get("toolSchemaHash").equals(tool.path("schemaHash"))
                || !tool.path("inputSchema").isObject() || !tool.path("inputSchema").equals(action.path("inputSchema"))
                || !java.util.Objects.equals(tool.hasNonNull("outputSchema") ? tool.get("outputSchema") : null,
                    action.hasNonNull("outputSchema") ? action.get("outputSchema") : null)) throw drift();
            requireCommandInputs(worker, name, tool.path("inputSchema"));
        }
        if (applyTarget != null) {
            if (!applyTarget.equals(row.getTargetProfileId())) throw drift();
            endpoints.requireWorkerDeliveryDns(ExternalWorkerBinding.deliveryHost(worker));
        }
    }

    // The trusted host has a fixed wire contract. A current hash alone does not make a steer tool a start tool.
    private static void requireCommandInputs(JsonNode worker, String name, JsonNode schema) {
        var fields = new HashMap<String, String>();
        boolean adaptive = worker.has("decisionProfile") && name.equals(worker.path("steerAction").textValue());
        fields.put("version", "integer");
        for (String key : java.util.List.of("runId", "delegationId", "commandId", "reviewGrantRef", "snapshotRef", "deadline"))
            fields.put(key, "string");
        if (name.equals(worker.path("startAction").textValue())) {
            fields.put("instruction", "string");
            fields.put("evidenceScope", "array");
        } else if (name.equals(worker.path("steerAction").textValue())) {
            fields.put("instruction", "string");
            fields.put("evidenceRefs", "array");
            fields.put("jobId", "string");
            fields.put("expectedJobRevision", "integer");
            if (adaptive) {
                fields.put("option", "string");
                fields.put("resultRefs", "array");
                fields.put("eventId", "string");
                fields.put("eventSeq", "integer");
                fields.put("respondingToCommandId", "string");
            }
        } else if (name.equals(worker.path("cancelAction").textValue())) {
            fields.put("reason", "string");
        } else {
            fields.put("fromSequence", "integer");
            fields.put("lookupCommandId", "string");
        }
        boolean compatible = "object".equals(schema.path("type").textValue()) && fields.entrySet().stream()
            .allMatch(entry -> entry.getValue().equals(schema.path("properties").path(entry.getKey()).path("type").textValue()));
        for (var required : schema.path("required")) {
            if (!fields.containsKey(required.textValue()) || "lookupCommandId".equals(required.textValue())) compatible = false;
            if (adaptive && ("instruction".equals(required.textValue()) || "resultRefs".equals(required.textValue()))) compatible = false;
        }
        if (adaptive && schema.path("properties").size() != fields.size()) compatible = false;
        if (adaptive && "adaptive.v2".equals(worker.at("/decisionProfile/id").textValue())) {
            // The tool must be able to execute both explicit discovery [] and a two-target revision.
            var refs = schema.at("/properties/resultRefs");
            if (refs.has("minItems") && (!refs.get("minItems").isIntegralNumber() || refs.get("minItems").asLong(-1) != 0)
                || refs.has("maxItems") && (!refs.get("maxItems").isIntegralNumber() || refs.get("maxItems").asLong() < 2))
                throw new ResponseStatusException(CONFLICT, "The adaptive steer tool must accept zero to two result references.");
        }
        if (!compatible) throw new ResponseStatusException(CONFLICT, "The selected tool does not accept the mapped v1 worker command arguments.");
    }

    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    private static ResponseStatusException drift() {
        return new ResponseStatusException(CONFLICT,
            "Worker tools must match the owned, active business connection, target and discovery schemas. Refresh and reimport the four tools.");
    }
}
