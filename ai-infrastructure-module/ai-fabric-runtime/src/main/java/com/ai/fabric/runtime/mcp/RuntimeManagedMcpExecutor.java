package com.ai.fabric.runtime.mcp;

import ai.fabric.http.OutboundHttpExecutionRequest;
import ai.fabric.http.OutboundHttpExecutor;
import ai.fabric.intent.action.*;
import ai.fabric.intent.action.connector.McpActionExecutor;
import com.ai.fabric.runtime.worker.WorkerRuntime;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Executes owned connections through Platform without receiving upstream credentials. */
@Component
@ConditionalOnProperty(name = "loomai.mcp.enabled", havingValue = "true")
public class RuntimeManagedMcpExecutor implements McpActionExecutor {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };
    private final OutboundHttpExecutor http;
    private final RuntimeMcpStreamClient stream;
    private final ObjectMapper mapper;
    private final String url;
    private final String key;
    private final String deploymentId;
    private ObjectProvider<WorkflowAssistanceBundle> workflows;

    public RuntimeManagedMcpExecutor(OutboundHttpExecutor http, ObjectMapper mapper,
        @Value("${loomai.mcp.platform-base-url}") String baseUrl,
        @Value("${loomai.mcp.execution-api-key}") String key,
        @Value("${loomai.mcp.deployment-id}") String deploymentId,
        @Value("${loomai.mcp.target-profile-id}") String targetId) {
        this.http = http; this.mapper = mapper; this.key = key; this.deploymentId = identifier(deploymentId);
        this.stream = new RuntimeMcpStreamClient(mapper);
        URI base = URI.create(baseUrl);
        if (!List.of("https", "http").contains(base.getScheme()) || base.getHost() == null
            || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
            || (base.getPath() != null && !base.getPath().isEmpty() && !"/".equals(base.getPath()))
            || key == null || key.isBlank()) throw new IllegalArgumentException("Managed MCP requires a configured Platform origin and target key.");
        this.url = baseUrl.replaceAll("/+$", "") + "/api/mcp/runtime/" + this.deploymentId + "/"
            + identifier(targetId) + "/actions/execute";
    }

    @Override public boolean isAvailable() { return true; }

    @Autowired(required = false)
    void setWorkflows(ObjectProvider<WorkflowAssistanceBundle> workflows) {
        this.workflows = workflows;
    }

    // A second published action name must not turn a worker-only tool into a chat capability.
    private boolean reservedForWorker(String actionId, JsonNode mcp) {
        var bundle = workflows == null ? null : workflows.getIfAvailable();
        if (bundle == null || !bundle.externalWorker()) return false;
        var pins = bundle.workerActionPins();
        if (pins == null || !pins.isObject() || pins.isEmpty() || actionId == null || pins.has(actionId)) return true;
        for (var pin : pins) {
            if (pin.path("connectionId").equals(mcp.path("connectionId"))
                && pin.path("toolName").equals(mcp.path("toolName"))) return true;
        }
        return false;
    }

    @Override public ActionResult execute(String actionId, ActionAccessMode accessMode, Map<String, Object> params,
                                          ActionContext context, Map<String, Object> actionConfig) {
        var scope = RuntimeMcpCallScope.current();
        JsonNode config = mapper.valueToTree(actionConfig);
        if (reservedForWorker(actionId, config.at("/execution/mcp"))
            && (scope == null || WorkerRuntime.current() == null)) {
            return failure("MCP_ACCESS_DENIED", "This action requires an authorized worker command.");
        }
        if (!config.path("execution").path("mcp").path("connectionId").isTextual()) {
            if (scope != null) return failure("MCP_ACCESS_DENIED", "A managed MCP connection is required.");
            return failure(ERROR_MCP_TOOL_NOT_AVAILABLE, "This action uses the existing MCP connector.");
        }
        if (context == null || !deploymentId.equals(context.authContext().getDeploymentId())
            || (scope != null && !context.isAuthenticated())) {
            return failure("MCP_ACCESS_DENIED", "The action needs its verified runtime context.");
        }
        Map<String, Object> arguments = params == null ? Map.of() : params;
        if (scope != null) {
            // A durable host owns its timeline. Never publish these frames into a surrounding servlet request.
            scope.verifyActionConfig(actionId, config.at("/execution/mcp"));
            return noFallback(scope.intercept(actionId, accessMode, arguments, context,
                (commandId, trusted) -> dispatch(actionId, accessMode, trusted, context, commandId, scope::progress)), accessMode);
        }
        try (var invocation = RuntimeMcpActivity.begin(actionId, context)) {
            String commandId = accessMode == ActionAccessMode.READ ? null : UUID.randomUUID().toString();
            return dispatch(actionId, accessMode, arguments, context, commandId, invocation);
        } catch (SecurityException denied) {
            return failure("MCP_ACCESS_DENIED", "The action does not match its verified operation.");
        }
    }

    private ActionResult dispatch(String actionId, ActionAccessMode accessMode, Map<String, Object> params,
                                  ActionContext context, String commandId, Consumer<JsonNode> progress) {
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("authContext", mapper.convertValue(context.authContext(), MAP));
        trace.put("authenticated", context.isAuthenticated());
        put(trace, "requestId", context.requestId());
        put(trace, "conversationId", context.conversationId());
        put(trace, "sessionId", context.sessionId());
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("actionId", actionId);
        request.put("params", params);
        request.put("trace", trace);
        put(request, "idempotencyKey", commandId);
        try {
            // A lost write response has an unknown outcome. This boundary never replays it.
            var outbound = new OutboundHttpExecutionRequest(url, HttpMethod.POST,
                Map.of("Content-Type", "application/json", "X-LoomAI-MCP-Runtime-Key", key), mapper.writeValueAsString(request),
                RuntimeMcpStreamClient.CONNECT_TIMEOUT, Duration.ofSeconds(75));
            int status;
            JsonNode body;
            if (progress != null) {
                var response = stream.execute(outbound, progress);
                status = response.status();
                body = response.body();
            } else {
                var response = http.execute(outbound);
                if (response == null || response.body() == null || response.body().length() > RuntimeMcpStreamClient.MAX_RESPONSE_BYTES) {
                    return invalidResult(accessMode, "The integration returned no bounded result.");
                }
                status = response.statusCode();
                body = mapper.readTree(response.body());
            }
            String upstreamCode = body.path("errorCode").asText("");
            if (List.of("MCP_UPSTREAM_AUTH_REQUIRED", "MCP_UPSTREAM_ACCESS_DENIED").contains(upstreamCode)) {
                return failure(upstreamCode,
                    "The business integration needs its administrator to check the company connection and permissions. Your normal app sign-in is unchanged; no personal MCP login is required.");
            }
            if (status < 200 || status >= 300) {
                if (accessMode != ActionAccessMode.READ && status >= 500) {
                    return failure("MCP_EXECUTION_OUTCOME_UNKNOWN",
                        "The write result could not be confirmed. Check the connected business system before retrying; this request was not automatically repeated.");
                }
                return failure(body.path("errorCode").asText("MCP_EXECUTION_FAILED"),
                    body.path("message").asText("The integration request was not authorized or could not complete."));
            }
            if (!body.path("success").isBoolean()) return invalidResult(accessMode, "The integration returned an invalid result contract.");
            ActionResult result = ActionResult.builder().success(body.path("success").booleanValue())
                .message(body.path("message").isTextual() ? body.path("message").textValue() : null)
                .errorCode(body.path("errorCode").isTextual() ? body.path("errorCode").textValue() : null).build();
            JsonNode data = body.get("data");
            if (data != null && !data.isNull()) {
                if (!data.isObject()) return invalidResult(accessMode, "The integration result must use the action payload contract.");
                Map<String, Object> fields = mapper.convertValue(data, MAP);
                if (data.has(ActionResultContracts.LIST_ITEMS)) {
                    JsonNode items = data.get(ActionResultContracts.LIST_ITEMS);
                    if (!items.isArray()) return invalidResult(accessMode, "The integration returned invalid list items.");
                    fields.remove(ActionResultContracts.LIST_ITEMS);
                    fields.remove(ActionResultContracts.LIST_COUNT);
                    fields.remove(ActionResultContracts.LIST_TOTAL_COUNT);
                    fields.remove(ActionResultContracts.LIST_CURSOR);
                    JsonNode count = data.get(ActionResultContracts.LIST_COUNT);
                    JsonNode total = data.get(ActionResultContracts.LIST_TOTAL_COUNT);
                    JsonNode cursor = data.get(ActionResultContracts.LIST_CURSOR);
                    if ((count != null && !count.isIntegralNumber()) || (total != null && !total.isIntegralNumber())
                        || (cursor != null && !cursor.isTextual())) return invalidResult(accessMode, "The integration returned invalid list metadata.");
                    result.setData(ActionListPayload.of(mapper.convertValue(items, new TypeReference<List<Object>>() { }),
                        count == null ? null : count.intValue(), total == null ? null : total.longValue(),
                        cursor == null ? null : cursor.textValue(), fields));
                } else result.setData(ActionObjectPayload.of(fields));
            }
            if (body.path("pinnedTargets").isArray()) result.setPinnedTargets(mapper.convertValue(body.get("pinnedTargets"), new TypeReference<List<ActionTargetRef>>() { }));
            if (body.path("groundingSufficiency").isTextual()) result.setGroundingSufficiency(ActionGroundingSufficiency.valueOf(body.path("groundingSufficiency").textValue()));
            return progress == null ? result : noFallback(result, accessMode);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return failure(accessMode == ActionAccessMode.READ ? "MCP_EXECUTION_FAILED" : "MCP_EXECUTION_OUTCOME_UNKNOWN",
                "The integration result could not be confirmed. The request was not automatically repeated.");
        }
    }

    // The connector treats this sentinel as permission to dispatch through a different gateway.
    private static ActionResult noFallback(ActionResult result, ActionAccessMode mode) {
        return ERROR_MCP_TOOL_NOT_AVAILABLE.equals(result.getErrorCode())
            ? invalidResult(mode, "The managed integration could not confirm the tool result.") : result;
    }

    private static void put(Map<String, Object> out, String name, String value) { if (value != null) out.put(name, value); }
    private static ActionResult invalidResult(ActionAccessMode mode, String message) {
        return mode == ActionAccessMode.READ ? failure("MCP_INVALID_RESPONSE", message)
            : failure("MCP_EXECUTION_OUTCOME_UNKNOWN", message
                + " The write may have completed. Check the connected business system before retrying; this request was not automatically repeated.");
    }
    private static String identifier(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Managed MCP needs exact resource identifiers.");
        return value;
    }
    private static ActionResult failure(String code, String message) { return ActionResult.builder().success(false).errorCode(code).message(message).build(); }
}
