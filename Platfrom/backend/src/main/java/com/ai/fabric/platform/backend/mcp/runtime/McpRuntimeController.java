package com.ai.fabric.platform.backend.mcp.runtime;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

@RestController
@RequestMapping("/api/mcp/runtime/{deploymentId}/{targetId}/actions")
public class McpRuntimeController {
    private static final int MAX_REQUEST_BYTES = 262_144;
    private final McpRuntimeExecutionService execution;
    private final ObjectMapper mapper;

    public McpRuntimeController(McpRuntimeExecutionService execution, ObjectMapper mapper) {
        this.execution = execution; this.mapper = mapper.copy();
        this.mapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
            .maxNestingDepth(64).maxStringLength(MAX_REQUEST_BYTES).build());
        this.mapper.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        this.mapper.enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.mapper.disable(SerializationFeature.INDENT_OUTPUT);
        this.mapper.getFactory().disable(com.fasterxml.jackson.core.JsonParser.Feature.INCLUDE_SOURCE_IN_LOCATION);
    }

    @PostMapping("/execute")
    public ResponseEntity<?> execute(@PathVariable String deploymentId, @PathVariable String targetId,
        @RequestHeader(value = "X-LoomAI-MCP-Runtime-Key", required = false) String key, HttpServletRequest request,
        HttpServletResponse response) throws IOException {
        if (key == null || key.isBlank() || key.length() > 512) return response(403, "MCP_ACCESS_DENIED", "An authenticated runtime target is required.");
        byte[] bytes = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
        if (bytes.length > MAX_REQUEST_BYTES) return response(413, "MCP_REQUEST_TOO_LARGE", "The MCP action request exceeds its configured limit.");
        JsonNode parsed;
        try {
            parsed = mapper.readTree(bytes);
        } catch (com.fasterxml.jackson.core.JsonProcessingException malformed) {
            return response(400, "MCP_INVALID_REQUEST", "A bounded JSON action request is required.");
        }
        try {
            if (MediaType.APPLICATION_NDJSON_VALUE.equalsIgnoreCase(request.getHeader("Accept"))) {
                stream(deploymentId, targetId, key, parsed, response);
                return null;
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(execution.execute(deploymentId, targetId, key, parsed));
        } catch (ResponseStatusException failure) {
            int status = failure.getStatusCode().value();
            return response(status, status == 401 || status == 403 ? "MCP_ACCESS_DENIED" : "MCP_CONNECTION_UNAVAILABLE",
                status == 401 || status == 403 ? "The runtime or customer is not authorized for this action."
                    : "The integration is unavailable. Ask the business administrator to check its connection and applied configuration.");
        }
    }

    private void stream(String deploymentId, String targetId, String key, JsonNode request,
                        HttpServletResponse response) throws IOException {
        try {
            JsonNode result = execution.execute(deploymentId, targetId, key, request, tick -> {
                var frame = mapper.createObjectNode().put("type", "progress").put("progress", tick.progress());
                if (tick.total() != null) frame.put("total", tick.total());
                try {
                    writeFrame(response, frame);
                } catch (IOException disconnected) {
                    throw new UncheckedIOException(disconnected);
                }
            });
            writeFrame(response, Map.of("type", "result", "result", result));
        } catch (McpRuntimeExecutionService.StreamFailure failure) {
            writeFrame(response, Map.of("type", "error", "errorCode", failure.errorCode));
        } catch (UncheckedIOException disconnected) {
            throw disconnected.getCause();
        }
    }

    private void writeFrame(HttpServletResponse response, Object frame) throws IOException {
        // Delay committing the response until after target, caller and applied binding authorization.
        if (!response.isCommitted()) {
            response.setContentType(MediaType.APPLICATION_NDJSON_VALUE);
            response.setHeader("Cache-Control", "no-store, no-transform");
            response.setHeader("X-Accel-Buffering", "no");
        }
        var out = response.getOutputStream();
        out.write(mapper.writeValueAsBytes(frame));
        out.write('\n');
        response.flushBuffer();
    }

    private ResponseEntity<?> response(int status, String code, String message) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("success", false, "errorCode", code, "message", message));
    }
}
