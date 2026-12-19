package com.ai.fabric.product.mcp.gateway.service;

import com.ai.fabric.product.mcp.gateway.client.McpStreamableHttpClient;
import com.ai.fabric.product.mcp.gateway.config.McpGatewayProperties;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ActionExecuteRequest;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ActionExecuteResponse;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.DiscoveryRequest;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.DiscoveryResponse;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ExpectedTool;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.McpToolSummary;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.Progress;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ServerRequest;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ServerVerificationRequest;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ServerVerificationResponse;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ToolsCallRequest;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ToolsResultResponse;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ToolVerificationResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;

@Service
public class McpGatewayExecutionService {

    private static final Pattern EXACT_TEMPLATE = Pattern.compile("^\\{\\{\\s*([^{}]+?)\\s*}}$");
    private static final Pattern TEMPLATE = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");
    private static final Pattern SAFE_SECRET_REF = Pattern.compile("[A-Z][A-Z0-9_]{1,127}");
    private static final Pattern IPV4_LITERAL = Pattern.compile(
        "^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$"
    );
    private static final Set<String> BLOCKED_HEADER_NAMES = Set.of(
        "AUTHORIZATION",
        "COOKIE",
        "SET-COOKIE",
        "HOST",
        "ORIGIN",
        "REFERER",
        "X-FORWARDED-FOR",
        "X-FORWARDED-HOST",
        "X-FORWARDED-PROTO",
        "X-BRIDGE-API-KEY",
        "X-PLATFORM-API-KEY",
        "X-PLATFORM-PUBLIC-API-KEY",
        "X-MCP-GATEWAY-API-KEY"
    );
    private static final Set<String> CANONICAL_HASH_IGNORED_FIELDS = Set.of(
        "description",
        "title",
        "examples",
        "default",
        "annotations",
        "$comment"
    );
    private static final String SHOPIFY_CHECKOUT_TOKEN_URL = "https://api.shopify.com/auth/access_token";
    private static final String SHOPIFY_CHECKOUT_CLIENT_ID_SECRET_REF = "MCP_SECRET_SHOPIFY_CHECKOUT_MCP_CLIENT_ID";
    private static final String SHOPIFY_CHECKOUT_CLIENT_SECRET_SECRET_REF = "MCP_SECRET_SHOPIFY_CHECKOUT_MCP_CLIENT_SECRET";
    private static final Set<String> TOKEN_BROKER_HEADER_ALLOWLIST = Set.of(
        "X-BRIDGE-API-KEY",
        "X-MCP-TOKEN-BROKER-API-KEY",
        "X-LOOM-TOKEN-BROKER-KEY"
    );

    private final McpStreamableHttpClient mcpClient;
    private final ObjectMapper objectMapper;
    private final McpGatewayProperties properties;
    private final Environment environment;
    private final RestClient tokenRestClient;
    private final McpNativeSchemaValidator nativeSchemas = new McpNativeSchemaValidator();

    public McpGatewayExecutionService(McpStreamableHttpClient mcpClient,
                                      ObjectMapper objectMapper,
                                      McpGatewayProperties properties) {
        this(mcpClient, objectMapper, properties, null, RestClient.builder());
    }

    public McpGatewayExecutionService(McpStreamableHttpClient mcpClient,
                                      ObjectMapper objectMapper,
                                      McpGatewayProperties properties,
                                      Environment environment) {
        this(mcpClient, objectMapper, properties, environment, RestClient.builder());
    }

    @Autowired
    public McpGatewayExecutionService(McpStreamableHttpClient mcpClient,
                                      ObjectMapper objectMapper,
                                      McpGatewayProperties properties,
                                      Environment environment,
                                      RestClient.Builder restClientBuilder) {
        this.mcpClient = mcpClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.environment = environment;
        this.tokenRestClient = (restClientBuilder == null ? RestClient.builder() : restClientBuilder).build();
    }

    public DiscoveryResponse discover(DiscoveryRequest request) {
        try {
            JsonNode trace = objectMapper.valueToTree(request.trace() == null ? Map.of() : request.trace());
            JsonNode server = objectMapper.valueToTree(request.server() == null ? Map.of() : request.server());
            String serverRef = firstNonBlank(request.serverRef(), text(server, "serverRef", "id"));
            URI endpoint = resolveEndpoint(serverRef, null, trace, server, server);
            Map<String, String> headers = resolveAuthHeaders(trace, server.path("auth"));
            McpStreamableHttpClient.McpRequestOptions options =
                requestOptions(headers, server);
            try (McpStreamableHttpClient.McpSession session = mcpClient.initialize(endpoint, options)) {
                JsonNode result = listAllTools(session, resolveToolsListArguments(trace, server), options);
                List<McpToolSummary> tools = summarizeTools(result, request.allowedTools());
                return new DiscoveryResponse(
                    true,
                    "MCP tools/list completed.",
                    serverRef,
                    endpoint.toString(),
                    session.protocolVersion(),
                    tools,
                    null
                );
            }
        } catch (RuntimeException ex) {
            return new DiscoveryResponse(
                false,
                safeReason(ex, "MCP discovery failed."),
                firstNonBlank(request == null ? null : request.serverRef(), null),
                null,
                properties.protocolVersion(),
                List.of(),
                ex instanceof McpCatalogueException ? "MCP_DISCOVERY_INCOMPLETE" : protocolErrorCode(ex, "MCP_DISCOVERY_FAILED")
            );
        }
    }

    public ToolsResultResponse initializeAndList(ServerRequest request) {
        DiscoveryResponse discovery = discover(new DiscoveryRequest(
            request.serverRef(),
            request.server(),
            request.trace(),
            List.of()
        ));
        return new ToolsResultResponse(
            discovery.ready(),
            discovery.message(),
            discovery.serverRef(),
            "tools/list",
            objectMapper.valueToTree(discovery.tools()),
            discovery.errorCode()
        );
    }

    public ServerVerificationResponse verify(ServerVerificationRequest request) {
        List<String> allowedTools = request.expectedTools() == null
            ? List.of()
            : request.expectedTools().stream()
                .map(ExpectedTool::name)
                .filter(StringUtils::hasText)
                .toList();
        DiscoveryResponse discovery = discover(new DiscoveryRequest(
            request.serverRef(),
            request.server(),
            request.trace(),
            allowedTools
        ));
        if (!discovery.ready()) {
            return new ServerVerificationResponse(
                false,
                discovery.message(),
                discovery.serverRef(),
                discovery.protocolVersion(),
                List.of(),
                discovery.errorCode()
            );
        }

        Map<String, McpToolSummary> observed = discovery.tools().stream()
            .collect(java.util.stream.Collectors.toMap(
                McpToolSummary::name,
                tool -> tool,
                (left, ignored) -> left,
                LinkedHashMap::new
            ));
        List<ToolVerificationResult> results = new ArrayList<>();
        boolean blockingDrift = false;
        for (ExpectedTool expected : request.expectedTools() == null ? List.<ExpectedTool>of() : request.expectedTools()) {
            if (expected == null || !StringUtils.hasText(expected.name())) {
                continue;
            }
            String policy = schemaDriftPolicy(expected.schemaDriftPolicy());
            McpToolSummary actual = observed.get(expected.name().trim());
            boolean present = actual != null;
            boolean schemaMatches = !StringUtils.hasText(expected.schemaHash())
                || (actual != null && expected.schemaHash().trim().equals(actual.schemaHash()));
            String status;
            if (!present) {
                status = "TOOL_MISSING";
                blockingDrift = true;
            } else if (requiresTaskExecution(actual.execution())) {
                status = "TASK_EXECUTION_REQUIRED";
                blockingDrift = true;
            } else if (!schemaMatches) {
                status = "SCHEMA_DRIFT";
                if (schemaDriftBlocks(policy)) {
                    blockingDrift = true;
                }
            } else {
                status = "OK";
            }
            results.add(new ToolVerificationResult(
                expected.name().trim(),
                present,
                schemaMatches,
                trim(expected.schemaHash()),
                actual == null ? null : actual.schemaHash(),
                policy,
                status
            ));
        }

        boolean ready = !blockingDrift;
        return new ServerVerificationResponse(
            ready,
            ready ? "MCP server verification passed." : "MCP server verification found blocking drift.",
            discovery.serverRef(),
            discovery.protocolVersion(),
            results,
            ready ? null : "MCP_SCHEMA_DRIFT"
        );
    }

    public ToolsResultResponse toolsCall(ToolsCallRequest request) {
        try {
            JsonNode trace = objectMapper.valueToTree(request.trace() == null ? Map.of() : request.trace());
            JsonNode server = objectMapper.valueToTree(request.server() == null ? Map.of() : request.server());
            String serverRef = firstNonBlank(request.serverRef(), text(server, "serverRef", "id"));
            URI endpoint = resolveEndpoint(serverRef, request, trace, server, server);
            Map<String, String> headers = resolveAuthHeaders(trace, server.path("auth"));
            McpStreamableHttpClient.McpRequestOptions options =
                requestOptions(headers, server);
            try (McpStreamableHttpClient.McpSession session = mcpClient.initialize(endpoint, options)) {
                JsonNode result = mcpClient.toolsCall(
                    session,
                    request.toolName(),
                    objectMapper.valueToTree(request.arguments() == null ? Map.of() : request.arguments()),
                    options
                );
                boolean failed = result.path("isError").asBoolean(false);
                return new ToolsResultResponse(!failed, failed ? "MCP tool reported an error." : "MCP tools/call completed.",
                    serverRef, request.toolName(), result, failed ? "MCP_TOOL_ERROR" : null);
            }
        } catch (RuntimeException ex) {
            return new ToolsResultResponse(
                false,
                safeReason(ex, "MCP tools/call failed."),
                request == null ? null : request.serverRef(),
                request == null ? null : request.toolName(),
                null,
                protocolErrorCode(ex, "MCP_EXECUTION_FAILED")
            );
        }
    }

    public ActionExecuteResponse executeAction(ActionExecuteRequest request) {
        return executeAction(request, null);
    }

    /** Only the authenticated Platform's reconstructed managed binding may opt into activity. */
    public boolean permitsProgress(ActionExecuteRequest request) {
        if (request.trace() == null || request.actionConfig() != null || !StringUtils.hasText(request.actionId())) return false;
        JsonNode trace = objectMapper.valueToTree(request.trace());
        JsonNode action = trace.path("actionConfig");
        JsonNode mcp = action.path("execution").path("mcp");
        JsonNode server = action.path("mcpServers").path(mcp.path("serverRef").asText());
        return trace.path("authenticated").booleanValue()
            && StringUtils.hasText(trace.at("/authContext/subjectId").textValue())
            && !"ANONYMOUS_SESSION".equals(trace.at("/authContext/subjectType").asText())
            && request.actionId().equals(action.path("name").textValue())
            && "mcp-tool".equals(action.path("adapterType").textValue())
            && StringUtils.hasText(mcp.path("connectionId").textValue())
            && StringUtils.hasText(mcp.path("toolSchemaHash").textValue())
            && mcp.path("connectionId").equals(server.path("connectionId"))
            && mcp.path("connectionRevision").isIntegralNumber()
            && mcp.path("connectionRevision").equals(server.path("connectionRevision"));
    }

    public ActionExecuteResponse executeAction(ActionExecuteRequest request, Consumer<Progress> progress) {
        boolean writeAction = false;
        boolean toolCallStarted = false;
        try {
            JsonNode trace = objectMapper.valueToTree(request.trace() == null ? Map.of() : request.trace());
            JsonNode actionConfig = firstObject(
                objectMapper.valueToTree(request.actionConfig() == null ? Map.of() : request.actionConfig()),
                trace.path("actionConfig")
            );
            writeAction = Set.of("WRITE_ONLY", "READ_WRITE").contains(normalizedEnum(text(actionConfig, "accessMode")));
            JsonNode mcp = findMcpExecution(trace, actionConfig);
            if (!mcp.isObject()) {
                return failure("INVALID_MCP_ACTION_CONFIG", "MCP action config requires execution.mcp.");
            }
            String serverRef = text(mcp, "serverRef");
            String toolName = text(mcp, "toolName");
            if (!StringUtils.hasText(serverRef) || !StringUtils.hasText(toolName)) {
                return failure(
                    "INVALID_MCP_ACTION_CONFIG",
                    "MCP action config requires execution.mcp.serverRef and execution.mcp.toolName."
                );
            }
            JsonNode serverBinding = findServerBinding(trace, actionConfig, serverRef);
            URI endpoint = resolveEndpoint(serverRef, request, trace, mcp, serverBinding);
            JsonNode arguments = renderArguments(request, trace, mcp.path("argumentTemplate"));
            validateRequiredAnyArguments(mcp, arguments);
            if (actionConfig.has("inputSchema")) {
                nativeSchemas.validate(actionConfig.get("inputSchema"), arguments, "input");
            } else {
                validateArgumentsAgainstActionParams(actionConfig, arguments);
            }
            if (requiresTaskExecution(mcp)) {
                return failure("MCP_TASK_EXECUTION_REQUIRED", "MCP tool requires asynchronous task execution, which is not enabled.");
            }
            if (actionConfig.has("outputSchema")) {
                nativeSchemas.compile(actionConfig.get("outputSchema"));
            }
            Map<String, String> headers = resolveAuthHeaders(trace, mcpAuthConfig(mcp, serverBinding));
            McpStreamableHttpClient.McpRequestOptions options =
                requestOptions(headers, serverBinding);
            ToolVerificationResult drift = null;
            JsonNode result;
            if (usesDirectJsonRpcToolCall(mcp, serverBinding)) {
                // Direct checkout has no negotiated session. Keep its JSON-RPC request token-free.
                toolCallStarted = true;
                result = mcpClient.toolsCall(endpoint, toolName, arguments, options);
            } else {
                try (McpStreamableHttpClient.McpSession session = mcpClient.initialize(endpoint, options)) {
                    drift = verifyActionToolSchema(session, options, serverRef, toolName, mcp, serverBinding, trace);
                    if (drift != null && "TASK_EXECUTION_REQUIRED".equals(drift.status())) {
                        return failure("MCP_TASK_EXECUTION_REQUIRED", "MCP tool requires asynchronous task execution, which is not enabled.");
                    }
                    if (drift != null && (!drift.present() || !drift.schemaMatches()) && schemaDriftBlocks(drift.schemaDriftPolicy())) {
                        return failure(
                            "MCP_SCHEMA_DRIFT",
                            "MCP tool schema verification failed for " + toolName + "."
                        );
                    }
                    toolCallStarted = true;
                    result = progress == null ? mcpClient.toolsCall(session, toolName, arguments, options)
                        : mcpClient.toolsCall(session, toolName, arguments, options, progress);
                }
            }
            if (!result.path("isError").asBoolean(false) && actionConfig.has("outputSchema")) {
                nativeSchemas.validate(actionConfig.get("outputSchema"), result.path("structuredContent"), "output");
            }
            return normalizeResult(serverRef, toolName, actionConfig, mcp, result, drift);
        } catch (McpNativeSchemaValidator.ContractException ex) {
            if (writeAction && toolCallStarted && !"output".equals(ex.contract())) {
                return unknownWriteOutcome();
            }
            return failure(switch (ex.contract()) {
                case "input" -> "INVALID_MCP_ACTION_ARGUMENTS";
                case "output" -> "MCP_TOOL_OUTPUT_SCHEMA_MISMATCH";
                default -> "INVALID_MCP_ACTION_CONFIG";
            }, ex.getMessage() + (writeAction && toolCallStarted ?
                " The operation may have completed. Check the target system before retrying; the gateway did not retry." : ""));
        } catch (McpAuthGateException ex) {
            return failure(ex.errorCode(), ex.getMessage());
        } catch (McpArgumentGateException ex) {
            return failure(ex.errorCode(), ex.getMessage());
        } catch (McpStreamableHttpClient.RequestConfigurationException ex) {
            return failure("INVALID_MCP_ACTION_CONFIG", safeReason(ex, "MCP request configuration is invalid."));
        } catch (McpStreamableHttpClient.UpstreamAuthException ex) {
            return failure(ex.errorCode(), safeReason(ex, "MCP upstream access was denied."));
        } catch (IllegalArgumentException ex) {
            if (writeAction && toolCallStarted) {
                return unknownWriteOutcome();
            }
            return failure("INVALID_MCP_ACTION_CONFIG", ex.getMessage());
        } catch (ResponseStatusException ex) {
            if (writeAction && toolCallStarted) {
                return unknownWriteOutcome();
            }
            return failure(protocolErrorCode(ex, "MCP_EXECUTION_FAILED"), safeReason(ex, "MCP execution failed."));
        } catch (Exception ex) {
            if (writeAction && toolCallStarted) {
                return unknownWriteOutcome();
            }
            return failure("MCP_EXECUTION_FAILED", "MCP execution failed.");
        }
    }

    private ActionExecuteResponse unknownWriteOutcome() {
        return failure("MCP_EXECUTION_OUTCOME_UNKNOWN",
            "The write operation may have completed, but its outcome could not be confirmed. "
                + "Check the target system before retrying; the gateway did not retry.");
    }

    private List<McpToolSummary> summarizeTools(JsonNode result, List<String> allowedTools) {
        Set<String> allowed = allowedTools == null || allowedTools.isEmpty()
            ? Set.of()
            : allowedTools.stream()
                .filter(StringUtils::hasText)
                .map(String::trim)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        List<McpToolSummary> out = new ArrayList<>();
        JsonNode tools = result.path("tools");
        if (!tools.isArray()) {
            return List.of();
        }
        for (JsonNode tool : tools) {
            String name = text(tool, "name");
            if (!StringUtils.hasText(name) || (!allowed.isEmpty() && !allowed.contains(name))) {
                continue;
            }
            JsonNode inputSchema = tool.path("inputSchema");
            JsonNode outputSchema = tool.path("outputSchema");
            out.add(new McpToolSummary(
                name,
                text(tool, "title"),
                text(tool, "description"),
                inputSchema.isMissingNode() ? objectMapper.createObjectNode() : inputSchema.deepCopy(),
                outputSchema.isMissingNode() ? objectMapper.createObjectNode() : outputSchema.deepCopy(),
                schemaHash(name, inputSchema, outputSchema),
                tool.path("annotations").isMissingNode() ? objectMapper.createObjectNode() : tool.path("annotations").deepCopy(),
                tool.path("execution").isMissingNode() ? objectMapper.createObjectNode() : tool.path("execution").deepCopy()
            ));
        }
        return List.copyOf(out);
    }

    private String schemaHash(String toolName, JsonNode inputSchema, JsonNode outputSchema) {
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("toolName", toolName == null ? "" : toolName);
        payload.set("inputSchema", canonicalSchema(inputSchema));
        payload.set("outputSchema", canonicalSchema(outputSchema));
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(payload);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return "sha256:" + HexFormat.of().formatHex(digest.digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash MCP tool schema.", ex);
        }
    }

    private JsonNode canonicalSchema(JsonNode node) {
        return canonicalSchema(node, false, false);
    }

    private JsonNode canonicalSchema(JsonNode node, boolean propertyMap, boolean literal) {
        if (node == null || node.isMissingNode()) {
            return objectMapper.createObjectNode();
        }
        if (node.isObject()) {
            ObjectNode out = objectMapper.createObjectNode();
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            names.stream()
                .filter(name -> propertyMap || literal || !CANONICAL_HASH_IGNORED_FIELDS.contains(name))
                .sorted()
                .forEach(name -> {
                    boolean childLiteral = literal || (!propertyMap && Set.of("const", "enum").contains(name));
                    boolean childMap = !literal && !propertyMap && Set.of(
                        "properties", "patternProperties", "$defs", "definitions", "dependentSchemas", "dependencies"
                    ).contains(name);
                    JsonNode child = propertyMap || literal ? node.path(name) : sortableArray(name, node.path(name));
                    out.set(name, canonicalSchema(child, childMap, childLiteral));
                });
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = objectMapper.createArrayNode();
            for (JsonNode child : node) {
                out.add(canonicalSchema(child, false, literal));
            }
            return out;
        }
        return node.deepCopy();
    }

    private JsonNode sortableArray(String fieldName, JsonNode node) {
        if (!node.isArray() || !Set.of("required", "enum", "type").contains(fieldName)) {
            return node;
        }
        List<JsonNode> values = new ArrayList<>();
        node.forEach(value -> values.add(value.deepCopy()));
        values.sort(Comparator.comparing(JsonNode::toString));
        ArrayNode out = objectMapper.createArrayNode();
        values.forEach(out::add);
        return out;
    }

    private ToolVerificationResult verifyActionToolSchema(McpStreamableHttpClient.McpSession session,
                                                          McpStreamableHttpClient.McpRequestOptions options,
                                                          String serverRef,
                                                          String toolName,
                                                          JsonNode mcp,
                                                          JsonNode serverBinding,
                                                          JsonNode trace) {
        String expectedHash = text(mcp, "toolSchemaHash");
        if (!StringUtils.hasText(expectedHash)) {
            return null;
        }
        JsonNode listArguments = resolveToolsListArguments(trace, mcp, serverBinding);
        JsonNode toolsResult = listAllTools(session, listArguments, options);
        List<McpToolSummary> tools = summarizeTools(toolsResult, List.of(toolName));
        McpToolSummary actual = tools.stream()
            .filter(tool -> toolName.equals(tool.name()))
            .findFirst()
            .orElse(null);
        String policy = schemaDriftPolicy(text(mcp, "schemaDriftPolicy"));
        boolean present = actual != null;
        boolean schemaMatches = actual != null && expectedHash.trim().equals(actual.schemaHash());
        return new ToolVerificationResult(
            toolName,
            present,
            schemaMatches,
            expectedHash.trim(),
            actual == null ? null : actual.schemaHash(),
            policy,
            present ? requiresTaskExecution(actual.execution()) ? "TASK_EXECUTION_REQUIRED"
                : schemaMatches ? "OK" : "SCHEMA_DRIFT" : "TOOL_MISSING"
        );
    }

    private McpStreamableHttpClient.McpRequestOptions requestOptions(Map<String, String> headers, JsonNode server) {
        return new McpStreamableHttpClient.McpRequestOptions(properties.protocolVersion(), headers, text(server, "transport"));
    }

    private boolean requiresTaskExecution(JsonNode execution) {
        return "required".equals(execution.path("taskSupport").asText());
    }

    private JsonNode listAllTools(McpStreamableHttpClient.McpSession session, JsonNode arguments,
                                   McpStreamableHttpClient.McpRequestOptions options) {
        long deadline = System.nanoTime() + properties.discoveryTimeout().toNanos();
        Set<String> cursors = new HashSet<>();
        Set<String> names = new HashSet<>();
        ObjectNode catalogue = objectMapper.createObjectNode();
        ArrayNode tools = catalogue.putArray("tools");
        String cursor = null;
        long bytes = 0;
        for (int page = 0; page < properties.maxDiscoveryPages(); page++) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new McpCatalogueException("MCP tools/list exceeded the discovery deadline; catalogue is incomplete.");
            }
            JsonNode result = mcpClient.toolsList(session, cursor, arguments, options, Duration.ofNanos(remaining));
            if (System.nanoTime() > deadline || result == null || !result.path("tools").isArray()) {
                throw new McpCatalogueException("MCP tools/list did not return a complete valid catalogue.");
            }
            bytes += result.toString().getBytes(StandardCharsets.UTF_8).length;
            if (bytes > properties.maxCatalogueBytes()) {
                throw new McpCatalogueException("MCP tools/list exceeded the catalogue byte limit; catalogue is incomplete.");
            }
            for (JsonNode tool : result.path("tools")) {
                String name = text(tool, "name");
                if (!StringUtils.hasText(name) || !names.add(name)) {
                    throw new McpCatalogueException("MCP tools/list contains missing or duplicate tool identities; catalogue is incomplete.");
                }
                if (tools.size() >= properties.maxTools()) {
                    throw new McpCatalogueException("MCP tools/list exceeded the tool limit; catalogue is incomplete.");
                }
                tools.add(tool.deepCopy());
            }
            JsonNode next = result.path("nextCursor");
            if (next.isMissingNode() || next.isNull()) {
                return catalogue;
            }
            if (!next.isTextual() || next.asText().isEmpty() || !cursors.add(next.asText())) {
                throw new McpCatalogueException("MCP tools/list returned an invalid or repeated cursor; catalogue is incomplete.");
            }
            cursor = next.asText();
        }
        throw new McpCatalogueException("MCP tools/list exceeded the page limit; catalogue is incomplete.");
    }

    private static final class McpCatalogueException extends IllegalArgumentException {
        private McpCatalogueException(String message) {
            super(message);
        }
    }

    private void validateRequiredAnyArguments(JsonNode mcp, JsonNode arguments) {
        JsonNode requiredAny = mcp.path("requiredAnyArguments");
        if (!requiredAny.isArray() || requiredAny.isEmpty()) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (JsonNode entry : requiredAny) {
            String raw = entry.isTextual() ? entry.asText() : null;
            if (!StringUtils.hasText(raw)) {
                continue;
            }
            String path = raw.trim().startsWith("$") ? raw.trim() : "$." + raw.trim();
            names.add(raw.trim());
            if (hasMeaningfulValue(readRestrictedJsonPath(arguments, path))) {
                return;
            }
        }
        if (!names.isEmpty()) {
            throw new McpArgumentGateException(
                "INVALID_MCP_ACTION_ARGUMENTS",
                "MCP action requires at least one non-empty argument: " + String.join(", ", names) + "."
            );
        }
    }

    private void validateArgumentsAgainstActionParams(JsonNode actionConfig, JsonNode arguments) {
        JsonNode params = actionConfig.path("params");
        if (!params.isArray() || params.isEmpty() || arguments == null || !arguments.isObject()) {
            return;
        }
        for (JsonNode param : params) {
            String name = text(param, "name");
            if (!StringUtils.hasText(name)) {
                continue;
            }
            JsonNode argument = arguments.path(name);
            if (argument.isMissingNode() || argument.isNull()) {
                continue;
            }
            validateArgumentAgainstParamSchema(name, argument, param);
        }
    }

    private void validateArgumentAgainstParamSchema(String path, JsonNode argument, JsonNode param) {
        validateScalarConstraints(path, argument, param);
        String type = normalizedEnum(text(param, "type"));
        if ("ARRAY".equals(type)) {
            if (!argument.isArray()) {
                throw invalidMcpArgument(path, "must be an array");
            }
            JsonNode itemSchema = param.path("items");
            if (itemSchema.isObject()) {
                for (int i = 0; i < argument.size(); i++) {
                    JsonNode item = argument.get(i);
                    validateArgumentAgainstParamSchema(path + "[" + i + "]", item, itemSchema);
                }
            }
            return;
        }
        if ("OBJECT".equals(type)) {
            if (!argument.isObject()) {
                throw invalidMcpArgument(path, "must be an object");
            }
            validateObjectRequiredProperties(path, argument, param);
            validateObjectProperties(path, argument, param);
        }
    }

    private void validateObjectRequiredProperties(String path, JsonNode value, JsonNode schema) {
        JsonNode required = schema.path("requiredProperties");
        if (!required.isArray() || required.isEmpty()) {
            return;
        }
        if (!value.isObject()) {
            throw invalidMcpArgument(path, "must be an object");
        }
        List<String> missing = new ArrayList<>();
        for (JsonNode entry : required) {
            if (!entry.isTextual() || !StringUtils.hasText(entry.asText())) {
                continue;
            }
            String property = entry.asText().trim();
            if (!hasMeaningfulValue(value.path(property))) {
                missing.add(property);
            }
        }
        if (!missing.isEmpty()) {
            throw invalidMcpArgument(path, "is missing required properties: " + String.join(", ", missing));
        }
    }

    private void validateObjectProperties(String path, JsonNode value, JsonNode schema) {
        JsonNode properties = schema.path("properties");
        if (!properties.isObject()) {
            return;
        }
        var fields = properties.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String property = field.getKey();
            JsonNode propertySchema = field.getValue();
            if (!StringUtils.hasText(property) || propertySchema == null || !propertySchema.isObject()) {
                continue;
            }
            JsonNode propertyValue = value.path(property);
            if (propertyValue.isMissingNode() || propertyValue.isNull()) {
                continue;
            }
            validateArgumentAgainstParamSchema(path + "." + property, propertyValue, propertySchema);
        }
    }

    private void validateScalarConstraints(String path, JsonNode argument, JsonNode schema) {
        validateAllowedValues(path, argument, schema);
        validatePattern(path, argument, schema);
        validateNumericBounds(path, argument, schema);
    }

    private void validateAllowedValues(String path, JsonNode argument, JsonNode schema) {
        JsonNode allowedValues = schema.path("allowedValues");
        if (!allowedValues.isArray() || allowedValues.isEmpty()) {
            return;
        }
        if (!argument.isValueNode()) {
            throw invalidMcpArgument(path, "must be a scalar value");
        }
        String actual = argument.asText();
        for (JsonNode allowed : allowedValues) {
            if (allowed.isValueNode() && actual.equals(allowed.asText())) {
                return;
            }
        }
        throw invalidMcpArgument(path, "must be one of the configured allowed values");
    }

    private void validatePattern(String path, JsonNode argument, JsonNode schema) {
        String rawPattern = text(schema, "pattern");
        if (!StringUtils.hasText(rawPattern)) {
            return;
        }
        if (!argument.isTextual()) {
            throw invalidMcpArgument(path, "must be a string matching the configured pattern");
        }
        try {
            if (!Pattern.compile(rawPattern).matcher(argument.asText()).matches()) {
                throw invalidMcpArgument(path, "must match the configured pattern");
            }
        } catch (PatternSyntaxException ex) {
            throw new IllegalArgumentException("MCP action parameter " + path + " has an invalid configured pattern.");
        }
    }

    private void validateNumericBounds(String path, JsonNode argument, JsonNode schema) {
        JsonNode min = schema.path("min");
        JsonNode max = schema.path("max");
        if ((!min.isNumber() && !max.isNumber()) || !argument.isNumber()) {
            return;
        }
        double value = argument.asDouble();
        if (min.isNumber() && value < min.asDouble()) {
            throw invalidMcpArgument(path, "is below the configured minimum");
        }
        if (max.isNumber() && value > max.asDouble()) {
            throw invalidMcpArgument(path, "is above the configured maximum");
        }
    }

    private McpArgumentGateException invalidMcpArgument(String path, String reason) {
        return new McpArgumentGateException(
            "INVALID_MCP_ACTION_ARGUMENTS",
            "MCP action argument " + path + " " + reason + "."
        );
    }

    private boolean hasMeaningfulValue(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return false;
        }
        if (node.isTextual()) {
            return StringUtils.hasText(node.asText());
        }
        if (node.isArray()) {
            for (JsonNode child : node) {
                if (hasMeaningfulValue(child)) {
                    return true;
                }
            }
            return false;
        }
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                if (hasMeaningfulValue(fields.next().getValue())) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    private ActionExecuteResponse normalizeResult(String serverRef,
                                                  String toolName,
                                                  JsonNode actionConfig,
                                                  JsonNode mcp,
                                                  JsonNode result,
                                                  ToolVerificationResult drift) {
        ObjectNode data = objectMapper.createObjectNode();
        data.put("adapterType", "mcp-tool");
        data.put("mcpServerRef", serverRef);
        data.put("mcpToolName", toolName);
        data.put("evidenceType", "MCP_TOOL_RESULT");
        copyText(mcp, data, "toolSchemaHash");
        copyText(mcp, data, "schemaDriftPolicy");
        if (drift != null) {
            data.put("schemaDriftStatus", drift.status());
            if (StringUtils.hasText(drift.actualSchemaHash())) {
                data.put("actualToolSchemaHash", drift.actualSchemaHash());
            }
        }
        data.set("toolResult", result == null ? objectMapper.createObjectNode() : result.deepCopy());

        JsonNode responseMapping = mcp.path("responseMapping");
        if (responseMapping.isObject()) {
            ObjectNode mapped = objectMapper.createObjectNode();
            mapPath(responseMapping, result, mapped, "resultPath", "mappedResult");
            mapPath(responseMapping, result, mapped, "contentPath", "content");
            mapPath(responseMapping, result, mapped, "structuredContentPath", "structuredContent");
            mapPath(responseMapping, result, mapped, "citationsPath", "citations");
            mapPath(responseMapping, result, mapped, "resourceLinksPath", "resourceLinks");
            mapPath(responseMapping, result, mapped, "pinnedTargetsPath", "pinnedTargets");
            if (!mapped.isEmpty()) {
                data.set("normalizedEvidence", mapped);
            }
        }
        Map<String, Object> normalized = objectMapper.convertValue(data, new TypeReference<>() {
        });
        McpToolFailure toolFailure = detectToolFailure(serverRef, toolName, actionConfig, mcp, result);
        if (toolFailure != null) {
            return new ActionExecuteResponse(false, toolFailure.message(), normalized, toolFailure.errorCode(), List.of());
        }
        return new ActionExecuteResponse(true, "MCP tool result", normalized, null, List.of());
    }

    private McpToolFailure detectToolFailure(String serverRef,
                                             String toolName,
                                             JsonNode actionConfig,
                                             JsonNode mcp,
                                             JsonNode result) {
        if (result == null || result.isMissingNode() || result.isNull()) {
            return null;
        }
        String errorCode = mcpToolFailureErrorCode(serverRef, toolName, actionConfig, mcp);
        JsonNode errors = firstErrorsNode(
            result.path("errors"),
            result.path("structuredContent").path("errors"),
            result.path("data").path("errors")
        );
        if (!errors.isMissingNode()) {
            return new McpToolFailure(errorCode, firstErrorMessage(errors));
        }
        for (String text : textContentParts(result)) {
            JsonNode parsed = parseJsonObject(text);
            if (parsed == null) {
                continue;
            }
            errors = firstErrorsNode(
                parsed.path("errors"),
                parsed.path("structuredContent").path("errors"),
                parsed.path("data").path("errors")
            );
            if (!errors.isMissingNode()) {
                return new McpToolFailure(errorCode, firstErrorMessage(errors));
            }
        }
        if (result.path("isError").asBoolean(false)) {
            return new McpToolFailure(errorCode, firstNonBlank(textContent(result), "MCP tool reported an error."));
        }
        return null;
    }

    private String mcpToolFailureErrorCode(String serverRef, String toolName, JsonNode actionConfig, JsonNode mcp) {
        if (!isCustomerAccountMcp(serverRef, mcp)) {
            return "MCP_TOOL_REPORTED_ERROR";
        }
        return isReadOnlyAction(actionConfig, toolName)
            ? "OWNED_RESOURCE_NOT_FOUND"
            : "OWNED_RESOURCE_ACTION_FAILED";
    }

    private boolean isCustomerAccountMcp(String serverRef, JsonNode mcp) {
        String endpointKind = normalizedEnum(text(mcp, "endpointKind", "kind"));
        String authMode = normalizedEnum(text(mcp, "authMode", "mode"));
        String ref = normalizedEnum(firstNonBlank(serverRef, text(mcp, "serverRef", "id")));
        return endpointKind.contains("CUSTOMER_ACCOUNT")
            || "CUSTOMER_OAUTH_PKCE".equals(authMode)
            || ref.contains("CUSTOMER_ACCOUNT");
    }

    private boolean isReadOnlyAction(JsonNode actionConfig, String toolName) {
        String accessMode = normalizedEnum(text(actionConfig, "accessMode"));
        if (accessMode.contains("READ")) {
            return true;
        }
        if (accessMode.contains("WRITE") || actionConfig.path("requiresConfirmation").asBoolean(false)) {
            return false;
        }
        if (actionConfig.path("readOnly").asBoolean(false)) {
            return true;
        }
        return Set.of(
            "get_most_recent_order_status",
            "get_order_status",
            "get_store_credit_balances"
        ).contains(toolName == null ? "" : toolName.trim());
    }

    private JsonNode firstErrorsNode(JsonNode... candidates) {
        for (JsonNode candidate : candidates) {
            if (candidate == null || candidate.isMissingNode() || candidate.isNull()) {
                continue;
            }
            if (candidate.isArray() && !candidate.isEmpty()) {
                return candidate;
            }
            if (candidate.isObject() && !candidate.isEmpty()) {
                return candidate;
            }
        }
        return MissingNode.getInstance();
    }

    private String firstErrorMessage(JsonNode errors) {
        String message = null;
        if (errors != null && errors.isArray() && !errors.isEmpty()) {
            JsonNode first = errors.get(0);
            message = firstNonBlank(text(first, "message", "detail", "title"), first.toString());
        } else if (errors != null && errors.isObject()) {
            message = firstNonBlank(text(errors, "message", "detail", "title"), errors.toString());
        }
        return firstNonBlank(message, "MCP tool reported an error.");
    }

    private String textContent(JsonNode result) {
        List<String> parts = textContentParts(result);
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    private List<String> textContentParts(JsonNode result) {
        JsonNode content = result == null ? MissingNode.getInstance() : result.path("content");
        if (!content.isArray()) {
            return List.of();
        }
        List<String> parts = new ArrayList<>();
        for (JsonNode item : content) {
            if ("text".equalsIgnoreCase(text(item, "type")) && StringUtils.hasText(text(item, "text"))) {
                parts.add(text(item, "text"));
            }
        }
        return parts;
    }

    private JsonNode parseJsonObject(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        try {
            JsonNode parsed = objectMapper.readTree(text);
            return parsed != null && parsed.isObject() ? parsed : null;
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private void mapPath(JsonNode mapping, JsonNode source, ObjectNode target, String pathField, String targetField) {
        String path = text(mapping, pathField);
        if (!StringUtils.hasText(path)) {
            return;
        }
        JsonNode value = readRestrictedJsonPath(source, path);
        if (!value.isMissingNode() && !value.isNull()) {
            target.set(targetField, value.deepCopy());
        }
    }

    private JsonNode findMcpExecution(JsonNode trace, JsonNode actionConfig) {
        for (JsonNode candidate : List.of(
            actionConfig.path("execution").path("mcp"),
            trace.path("actionConfig").path("execution").path("mcp"),
            trace.path("action").path("execution").path("mcp"),
            trace.path("execution").path("mcp"),
            trace.path("mcp")
        )) {
            if (candidate.isObject()) {
                return candidate;
            }
        }
        return MissingNode.getInstance();
    }

    private JsonNode findServerBinding(JsonNode trace, JsonNode actionConfig, String serverRef) {
        for (JsonNode container : List.of(
            actionConfig.path("mcpServers"),
            trace.path("actionConfig").path("mcpServers"),
            trace.path("action").path("mcpServers"),
            trace.path("mcpServers")
        )) {
            JsonNode found = findServerBindingInContainer(container, serverRef);
            if (found.isObject()) {
                return found;
            }
        }
        JsonNode single = firstObject(trace.path("mcpServer"), actionConfig.path("mcpServer"));
        if (single.isObject()) {
            String ref = text(single, "serverRef", "id");
            if (!StringUtils.hasText(ref) || ref.equals(serverRef)) {
                return single;
            }
        }
        return objectMapper.createObjectNode();
    }

    private JsonNode findServerBindingInContainer(JsonNode container, String serverRef) {
        if (container.isObject()) {
            JsonNode byRef = container.path(serverRef);
            if (byRef.isObject()) {
                return byRef;
            }
            JsonNode server = container.path("servers").path(serverRef);
            if (server.isObject()) {
                return server;
            }
        }
        if (container.isArray()) {
            for (JsonNode entry : container) {
                if (!entry.isObject()) {
                    continue;
                }
                String ref = text(entry, "serverRef", "id");
                if (serverRef.equals(ref)) {
                    return entry;
                }
            }
        }
        return MissingNode.getInstance();
    }

    private URI resolveEndpoint(String serverRef, Object request, JsonNode trace, JsonNode mcp, JsonNode serverBinding) {
        String endpoint = firstText(mcp, serverBinding, List.of("endpointUrl", "endpoint", "url", "discoveryUrl"));
        if (!StringUtils.hasText(endpoint)) {
            String template = firstText(mcp, serverBinding, List.of("endpointUrlTemplate", "urlTemplate", "discoveryUrlTemplate"));
            if (StringUtils.hasText(template)) {
                endpoint = renderEndpointTemplate(template, request, trace);
            }
        }
        if (!StringUtils.hasText(endpoint)) {
            endpoint = endpointForKind(firstText(mcp, serverBinding, List.of("endpointKind", "kind")), request, trace);
        }
        if (!StringUtils.hasText(endpoint)) {
            throw new IllegalArgumentException("MCP server endpoint is required for " + firstNonBlank(serverRef, "server") + ".");
        }
        return requirePublicHttpsUri(endpoint, "MCP server endpoint");
    }

    private URI requirePublicHttpsUri(String rawUri, String fieldName) {
        URI uri = URI.create(rawUri.trim());
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)) {
            throw new IllegalArgumentException(fieldName + " must use https.");
        }
        String host = uri.getHost();
        if (!StringUtils.hasText(host)
            || StringUtils.hasText(uri.getUserInfo())
            || isBlockedOutboundHost(host)
            || resolvesToBlockedOutboundAddress(host)) {
            throw new IllegalArgumentException(fieldName + " host is not allowed.");
        }
        return uri;
    }

    private boolean resolvesToBlockedOutboundAddress(String host) {
        String normalized = normalizeOutboundHost(host);
        if (IPV4_LITERAL.matcher(normalized).matches() || normalized.contains(":")) {
            return false;
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(normalized)) {
                if (isBlockedOutboundAddress(address)) {
                    return true;
                }
            }
            return false;
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException("MCP outbound host could not be resolved.");
        }
    }

    private boolean isBlockedOutboundAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
            || address.isLoopbackAddress()
            || address.isLinkLocalAddress()
            || address.isSiteLocalAddress()
            || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 16) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            return first == 0
                || first == 0xfc
                || first == 0xfd
                || (first == 0xfe && (second & 0xc0) == 0x80);
        }
        return false;
    }

    private boolean isBlockedOutboundHost(String host) {
        String normalized = normalizeOutboundHost(host);
        if (!StringUtils.hasText(normalized)
            || "localhost".equals(normalized)
            || normalized.endsWith(".localhost")
            || normalized.endsWith(".local")
            || normalized.endsWith(".internal")
            || "metadata.google.internal".equals(normalized)) {
            return true;
        }
        if (IPV4_LITERAL.matcher(normalized).matches()) {
            String[] parts = normalized.split("\\.");
            int first = Integer.parseInt(parts[0]);
            int second = Integer.parseInt(parts[1]);
            return first == 0
                || first == 10
                || first == 127
                || first == 169 && second == 254
                || first == 172 && second >= 16 && second <= 31
                || first == 192 && second == 168
                || first >= 224;
        }
        if (!normalized.contains(":")) {
            return false;
        }
        return "::".equals(normalized)
            || "::1".equals(normalized)
            || normalized.startsWith("0:")
            || normalized.startsWith("fc")
            || normalized.startsWith("fd")
            || normalized.startsWith("fe80:")
            || normalized.startsWith("::ffff:0:")
            || normalized.startsWith("::ffff:127.")
            || normalized.startsWith("::ffff:169.254.")
            || normalized.startsWith("::ffff:10.")
            || normalized.startsWith("::ffff:192.168.");
    }

    private String normalizeOutboundHost(String host) {
        String normalized = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private String renderEndpointTemplate(String template, Object request, JsonNode trace) {
        Matcher matcher = TEMPLATE.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            JsonNode value = resolveTemplateValue(matcher.group(1), request, trace, false);
            if (value.isMissingNode() || value.isNull()) {
                throw new IllegalArgumentException("MCP endpoint template has an unresolved placeholder.");
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(value.asText()));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private JsonNode renderArguments(ActionExecuteRequest request, JsonNode trace, JsonNode argumentTemplate) {
        JsonNode params = objectMapper.valueToTree(request.params() == null ? Map.of() : request.params());
        if (argumentTemplate == null || argumentTemplate.isMissingNode() || argumentTemplate.isNull()) {
            return params.isObject() ? params : objectMapper.createObjectNode();
        }
        if (!argumentTemplate.isObject()) {
            throw new IllegalArgumentException("MCP argumentTemplate must be an object.");
        }
        JsonNode rendered = resolveProfileRefs(renderTemplateNode(argumentTemplate, request, trace), trace);
        JsonNode pruned = pruneEmptyArgumentValues(rendered);
        return pruned != null && pruned.isObject() ? pruned : objectMapper.createObjectNode();
    }

    private JsonNode resolveToolsListArguments(JsonNode trace, JsonNode... configurations) {
        if (configurations == null) {
            return objectMapper.createObjectNode();
        }
        for (JsonNode configuration : configurations) {
            if (configuration == null || !configuration.isObject()) {
                continue;
            }
            JsonNode configured = firstObject(
                configuration.path("toolsListArguments"),
                configuration.path("discoveryArguments")
            );
            if (!configured.isObject()) {
                continue;
            }
            JsonNode resolved = resolveProfileRefs(configured, trace);
            JsonNode pruned = pruneEmptyArgumentValues(resolved);
            if (pruned != null && pruned.isObject()) {
                return pruned;
            }
        }
        return objectMapper.createObjectNode();
    }

    private String endpointForKind(String endpointKind, Object request, JsonNode trace) {
        String kind = normalizedEnum(endpointKind);
        if (!StringUtils.hasText(kind)) {
            return null;
        }
        String shopDomain = resolveShopDomain(request, trace);
        if (!StringUtils.hasText(shopDomain)) {
            throw new IllegalArgumentException("MCP endpointKind " + kind + " requires trace.shopDomain or params.shopDomain.");
        }
        return switch (kind) {
            case "STOREFRONT_STANDARD", "SHOPIFY_STOREFRONT_STANDARD" ->
                "https://" + shopDomain + "/api/mcp";
            case "UCP_CATALOG", "UCP_CART", "CHECKOUT_UCP", "SHOPIFY_UCP", "SHOPIFY_UCP_CATALOG" ->
                "https://" + shopDomain + "/api/ucp/mcp";
            case "CUSTOMER_ACCOUNT", "SHOPIFY_CUSTOMER_ACCOUNT" -> discoverCustomerAccountMcpEndpoint(shopDomain);
            default -> throw new IllegalArgumentException("Unsupported MCP endpointKind: " + kind);
        };
    }

    private String discoverCustomerAccountMcpEndpoint(String shopDomain) {
        try {
            JsonNode response = tokenRestClient.get()
                .uri(URI.create("https://" + shopDomain + "/.well-known/customer-account-api"))
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(JsonNode.class);
            String endpoint = response == null ? null : firstNonBlank(
                text(response, "mcp_api"),
                text(response, "mcpApi", "mcp_endpoint", "mcpEndpoint")
            );
            if (!StringUtils.hasText(endpoint)) {
                throw new IllegalArgumentException("Customer Account MCP discovery response did not include mcp_api.");
            }
            return endpoint;
        } catch (RestClientException ex) {
            throw new IllegalArgumentException("Customer Account MCP endpoint discovery failed.");
        }
    }

    private String resolveShopDomain(Object request, JsonNode trace) {
        for (JsonNode candidate : List.of(
            trace.path("shopDomain"),
            trace.path("install").path("shopDomain"),
            trace.path("config").path("shopDomain")
        )) {
            String value = candidate.asText("").trim();
            if (StringUtils.hasText(value)) {
                return normalizeShopDomain(value);
            }
        }
        if (request instanceof ActionExecuteRequest executeRequest) {
            Object value = executeRequest.params() == null ? null : executeRequest.params().get("shopDomain");
            if (value != null && StringUtils.hasText(value.toString())) {
                return normalizeShopDomain(value.toString());
            }
        }
        return null;
    }

    private String normalizeShopDomain(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9][a-z0-9.-]*\\.myshopify\\.com")
            && !normalized.matches("[a-z0-9][a-z0-9.-]*\\.[a-z]{2,63}")) {
            throw new IllegalArgumentException("MCP Shopify shopDomain is invalid.");
        }
        return normalized;
    }

    private JsonNode renderTemplateNode(JsonNode node, Object request, JsonNode trace) {
        if (node.isObject()) {
            ObjectNode rendered = objectMapper.createObjectNode();
            node.fields().forEachRemaining(entry ->
                rendered.set(entry.getKey(), renderTemplateNode(entry.getValue(), request, trace)));
            return rendered;
        }
        if (node.isArray()) {
            ArrayNode rendered = objectMapper.createArrayNode();
            for (JsonNode child : node) {
                rendered.add(renderTemplateNode(child, request, trace));
            }
            return rendered;
        }
        if (!node.isTextual()) {
            return node.deepCopy();
        }
        String value = node.asText();
        Matcher exact = EXACT_TEMPLATE.matcher(value);
        if (exact.matches()) {
            JsonNode resolved = resolveTemplateValue(exact.group(1), request, trace, true);
            return resolved.isMissingNode() ? objectMapper.getNodeFactory().nullNode() : resolved.deepCopy();
        }
        Matcher matcher = TEMPLATE.matcher(value);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            JsonNode resolved = resolveTemplateValue(matcher.group(1), request, trace, true);
            matcher.appendReplacement(out, Matcher.quoteReplacement(resolved.isMissingNode() || resolved.isNull()
                ? ""
                : resolved.asText()));
        }
        matcher.appendTail(out);
        return objectMapper.getNodeFactory().textNode(out.toString());
    }

    private JsonNode pruneEmptyArgumentValues(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isTextual() && !StringUtils.hasText(node.asText())) {
            return null;
        }
        if (node.isObject()) {
            ObjectNode out = objectMapper.createObjectNode();
            node.fields().forEachRemaining(entry -> {
                JsonNode pruned = pruneEmptyArgumentValues(entry.getValue());
                if (pruned != null) {
                    out.set(entry.getKey(), pruned);
                }
            });
            return out.isEmpty() ? null : out;
        }
        if (node.isArray()) {
            ArrayNode out = objectMapper.createArrayNode();
            for (JsonNode child : node) {
                JsonNode pruned = pruneEmptyArgumentValues(child);
                if (pruned != null) {
                    out.add(pruned);
                }
            }
            return out.isEmpty() ? null : out;
        }
        return node.deepCopy();
    }

    private JsonNode resolveProfileRefs(JsonNode node, JsonNode trace) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return node;
        }
        if (node.isArray()) {
            ArrayNode out = objectMapper.createArrayNode();
            for (JsonNode child : node) {
                out.add(resolveProfileRefs(child, trace));
            }
            return out;
        }
        if (!node.isObject()) {
            return node;
        }
        ObjectNode out = objectMapper.createObjectNode();
        node.fields().forEachRemaining(entry -> out.set(entry.getKey(), resolveProfileRefs(entry.getValue(), trace)));
        String profileRef = text(out, "profileRef");
        if (StringUtils.hasText(profileRef)) {
            String profile = resolveProfileValue(trace, profileRef);
            if (!StringUtils.hasText(profile)) {
                throw new IllegalArgumentException("MCP profileRef is not available: " + profileRef);
            }
            out.remove("profileRef");
            out.put("profile", profile);
        }
        return out;
    }

    private String resolveProfileValue(JsonNode trace, String profileRef) {
        if (!StringUtils.hasText(profileRef)) {
            return null;
        }
        for (JsonNode container : List.of(
            trace.path("mcpProfileValues"),
            trace.path("profileValues"),
            trace.path("config")
        )) {
            String value = stripWrappingQuotes(container.path(profileRef).asText("").trim());
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        String normalizedRef = profileRef.trim().toUpperCase(Locale.ROOT);
        Set<String> allowlist = properties.profileRefAllowlist().stream()
            .map(value -> value.trim().toUpperCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (environment != null && allowlist.contains(normalizedRef)) {
            String value = stripWrappingQuotes(environment.getProperty(profileRef.trim()));
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private JsonNode mcpAuthConfig(JsonNode mcp, JsonNode serverBinding) {
        JsonNode auth = firstObject(mcp.path("auth"), serverBinding.path("auth"));
        if (auth.isObject() && !auth.isEmpty()) {
            return auth;
        }
        String authMode = firstNonBlank(text(mcp, "authMode"), text(serverBinding, "authMode"));
        if (!StringUtils.hasText(authMode)) {
            return objectMapper.createObjectNode();
        }
        ObjectNode out = objectMapper.createObjectNode();
        out.put("mode", authMode);
        for (String field : List.of(
            "tokenSecretRef",
            "secretRef",
            "headerName",
            "tokenUrl",
            "tokenEndpoint",
            "clientId",
            "clientIdSecretRef",
            "clientSecretRef",
            "scope",
            "audience",
            "tokenBrokerUrl",
            "tokenBrokerUrlTemplate",
            "tokenBrokerBaseUrlProfileRef",
            "tokenBrokerUrlProfileRef",
            "tokenBrokerPathTemplate",
            "tokenBrokerApiKeyHeader",
            "tokenBrokerApiKeySecretRef"
        )) {
            copyText(mcp, out, field);
            copyText(serverBinding, out, field);
        }
        if (mcp.path("requiredCustomerScopes").isArray()) {
            out.set("requiredCustomerScopes", mcp.path("requiredCustomerScopes").deepCopy());
        } else if (serverBinding.path("requiredCustomerScopes").isArray()) {
            out.set("requiredCustomerScopes", serverBinding.path("requiredCustomerScopes").deepCopy());
        }
        if (mcp.path("tokenBroker").isObject()) {
            out.set("tokenBroker", mcp.path("tokenBroker").deepCopy());
        } else if (serverBinding.path("tokenBroker").isObject()) {
            out.set("tokenBroker", serverBinding.path("tokenBroker").deepCopy());
        }
        return out;
    }

    private JsonNode resolveTemplateValue(String expression, Object request, JsonNode trace, boolean allowParams) {
        String key = expression == null ? "" : expression.trim();
        if ("actionId".equals(key) && request instanceof ActionExecuteRequest executeRequest) {
            return objectMapper.getNodeFactory().textNode(executeRequest.actionId() == null ? "" : executeRequest.actionId());
        }
        if ("idempotencyKey".equals(key) && request instanceof ActionExecuteRequest executeRequest) {
            return objectMapper.getNodeFactory().textNode(executeRequest.idempotencyKey() == null ? "" : executeRequest.idempotencyKey());
        }
        if (allowParams && key.startsWith("params.") && request instanceof ActionExecuteRequest executeRequest) {
            JsonNode params = objectMapper.valueToTree(executeRequest.params() == null ? Map.of() : executeRequest.params());
            return readDottedPath(params, key.substring("params.".length()));
        }
        if (key.startsWith("trace.")) {
            return readDottedPath(trace, key.substring("trace.".length()));
        }
        if (key.startsWith("config.")) {
            return readDottedPath(trace.path("config"), key.substring("config.".length()));
        }
        if (key.startsWith("install.")) {
            return readDottedPath(trace.path("install"), key.substring("install.".length()));
        }
        return MissingNode.getInstance();
    }

    private Map<String, String> resolveAuthHeaders(JsonNode trace, JsonNode auth) {
        if (!auth.isObject()) {
            return Map.of();
        }
        String mode = normalizedEnum(text(auth, "mode", "authMode"));
        if (!StringUtils.hasText(mode) || "NONE".equals(mode)) {
            return Map.of();
        }
        if ("BEARER_TOKEN_SECRET_REF".equals(mode) || "STATIC_BEARER_SECRET".equals(mode)) {
            String secretRef = text(auth, "tokenSecretRef", "secretRef");
            String secretValue = resolveSecretValue(trace, secretRef);
            if (!StringUtils.hasText(secretValue)) {
                throw new IllegalArgumentException("MCP bearer auth secret is not available.");
            }
            String bearer = secretValue.trim().regionMatches(true, 0, "Bearer ", 0, "Bearer ".length())
                ? secretValue.trim()
                : "Bearer " + secretValue.trim();
            return Map.of(HttpHeaders.AUTHORIZATION, bearer);
        }
        if ("API_KEY_HEADER_SECRET".equals(mode)) {
            String headerName = text(auth, "headerName");
            validateApiKeyHeader(headerName);
            String secretRef = text(auth, "secretRef", "valueSecretRef");
            String secretValue = resolveSecretValue(trace, secretRef);
            if (!StringUtils.hasText(secretValue)) {
                throw new IllegalArgumentException("MCP API key auth secret is not available.");
            }
            return Map.of(headerName.trim(), secretValue.trim());
        }
        if ("MULTIPLE_HEADERS_SECRET_REFS".equals(mode)) {
            JsonNode configured = auth.path("headers");
            if (!configured.isArray() || configured.isEmpty() || configured.size() > properties.maxAuthHeaders()) {
                throw new IllegalArgumentException("MCP multiple-header auth requires a bounded nonempty headers array.");
            }
            Map<String, String> headers = new LinkedHashMap<>();
            Set<String> names = new HashSet<>();
            for (JsonNode entry : configured) {
                String name = text(entry, "headerName");
                if (!"Authorization".equalsIgnoreCase(name)) {
                    validateApiKeyHeader(name);
                }
                if (!names.add(name.toUpperCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("MCP multiple-header auth contains duplicate header names.");
                }
                String value = resolveSecretValue(trace, text(entry, "secretRef"));
                if (!StringUtils.hasText(value)) {
                    throw new IllegalArgumentException("MCP multiple-header auth secret is not available.");
                }
                headers.put(name, value.trim());
            }
            return Map.copyOf(headers);
        }
        if ("OAUTH2_CLIENT_CREDENTIALS".equals(mode)) {
            String accessToken = fetchClientCredentialsToken(trace, auth, false);
            return Map.of(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
        }
        if ("SHOPIFY_AGENTIC_CLIENT_CREDENTIALS".equals(mode)) {
            String accessToken = fetchClientCredentialsToken(trace, auth, true);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
            String buyerIp = resolveShopifyBuyerIp(trace);
            if (StringUtils.hasText(buyerIp)) {
                headers.put("Shopify-Buyer-IP", buyerIp);
            }
            return Map.copyOf(headers);
        }
        if ("CUSTOMER_OAUTH_PKCE".equals(mode)) {
            String customerToken = resolveCustomerAccountAccessToken(trace, auth);
            if (!StringUtils.hasText(customerToken)) {
                throw new McpAuthGateException(
                    "CUSTOMER_ACCOUNT_AUTH_REQUIRED",
                    "Customer Account MCP requires a bound customer OAuth/PKCE access token."
                );
            }
            String bearer = customerToken.trim().regionMatches(true, 0, "Bearer ", 0, "Bearer ".length())
                ? customerToken.trim()
                : "Bearer " + customerToken.trim();
            return Map.of(HttpHeaders.AUTHORIZATION, bearer);
        }
        throw new IllegalArgumentException("MCP auth mode is not supported by the generic execution gateway: " + mode);
    }

    private boolean usesDirectJsonRpcToolCall(JsonNode mcp, JsonNode serverBinding) {
        String endpointKind = normalizedEnum(firstText(mcp, serverBinding, List.of("endpointKind", "kind")));
        String serverRef = normalizedEnum(firstText(mcp, serverBinding, List.of("serverRef", "id")));
        String authMode = normalizedEnum(firstText(mcp, serverBinding, List.of("authMode", "mode")));
        return "CHECKOUT_UCP".equals(endpointKind)
            || serverRef.contains("CHECKOUT")
            || ("SHOPIFY_AGENTIC_CLIENT_CREDENTIALS".equals(authMode) && endpointKind.contains("UCP"));
    }

    private String resolveShopifyBuyerIp(JsonNode trace) {
        String value = firstNonBlank(
            text(trace, "shopifyBuyerIp", "buyerIp", "clientIp", "remoteAddr"),
            firstNonBlank(
                text(trace.path("request"), "shopifyBuyerIp", "buyerIp", "clientIp", "remoteAddr"),
                text(trace.path("authContext"), "shopifyBuyerIp", "buyerIp", "clientIp", "remoteAddr")
            )
        );
        String candidate = firstForwardedIp(value);
        return isSafeIpLiteral(candidate) ? candidate : null;
    }

    private String firstForwardedIp(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String candidate = value.split(",", 2)[0].trim();
        if (candidate.startsWith("[") && candidate.contains("]")) {
            candidate = candidate.substring(1, candidate.indexOf(']'));
        }
        int portSeparator = candidate.lastIndexOf(':');
        if (portSeparator > 0 && candidate.indexOf(':') == portSeparator) {
            candidate = candidate.substring(0, portSeparator);
        }
        return candidate.trim();
    }

    private boolean isSafeIpLiteral(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        if (value.matches("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$")) {
            return true;
        }
        if (!value.contains(":") || !value.matches("^[0-9A-Fa-f:.]+$")) {
            return false;
        }
        try {
            return java.net.InetAddress.getByName(value) instanceof java.net.Inet6Address;
        } catch (Exception ex) {
            return false;
        }
    }

    private void validateApiKeyHeader(String headerName) {
        String normalized = headerName == null ? "" : headerName.trim().toUpperCase(Locale.ROOT);
        Set<String> allowlist = properties.apiKeyHeaderAllowlist().stream()
            .map(value -> value.trim().toUpperCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (BLOCKED_HEADER_NAMES.contains(normalized) || !allowlist.contains(normalized)) {
            throw new IllegalArgumentException("MCP API key headerName is not allowlisted.");
        }
    }

    private String fetchClientCredentialsToken(JsonNode trace, JsonNode auth, boolean shopifyAgenticCheckout) {
        String tokenUrl = text(auth, "tokenUrl", "tokenEndpoint", "tokenEndpointUrl");
        if (!StringUtils.hasText(tokenUrl) && shopifyAgenticCheckout) {
            tokenUrl = SHOPIFY_CHECKOUT_TOKEN_URL;
        }
        if (!StringUtils.hasText(tokenUrl)) {
            throw new IllegalArgumentException("MCP OAuth2 client credentials auth requires tokenUrl.");
        }
        URI tokenUri = requirePublicHttpsUri(tokenUrl, "MCP OAuth2 tokenUrl");
        String clientId = firstNonBlank(
            text(auth, "clientId"),
            firstNonBlank(
                resolveSecretValue(trace, text(auth, "clientIdSecretRef")),
                shopifyAgenticCheckout ? resolveSecretValue(trace, SHOPIFY_CHECKOUT_CLIENT_ID_SECRET_REF) : null
            )
        );
        String clientSecret = firstNonBlank(
            resolveSecretValue(trace, text(auth, "clientSecretRef", "secretRef")),
            shopifyAgenticCheckout ? resolveSecretValue(trace, SHOPIFY_CHECKOUT_CLIENT_SECRET_SECRET_REF) : null
        );
        if (!StringUtils.hasText(clientId) || !StringUtils.hasText(clientSecret)) {
            if (shopifyAgenticCheckout) {
                throw new McpAuthGateException(
                    "CHECKOUT_MCP_NOT_CONFIGURED",
                    "Checkout MCP client credentials are not configured."
                );
            }
            throw new IllegalArgumentException("MCP OAuth2 client credentials are not available.");
        }
        boolean jsonRequest = shopifyAgenticCheckout || "JSON".equals(normalizedEnum(text(auth, "tokenRequestFormat", "requestFormat")));
        String scope = text(auth, "scope", "scopes");
        String audience = text(auth, "audience");
        String resource = text(auth, "resource");
        try {
            JsonNode response;
            if (jsonRequest) {
                ObjectNode payload = objectMapper.createObjectNode();
                payload.put("grant_type", "client_credentials");
                payload.put("client_id", clientId.trim());
                payload.put("client_secret", clientSecret.trim());
                if (StringUtils.hasText(scope)) {
                    payload.put("scope", scope.trim());
                }
                if (StringUtils.hasText(audience)) {
                    payload.put("audience", audience.trim());
                }
                if (StringUtils.hasText(resource)) {
                    payload.put("resource", resource.trim());
                }
                response = tokenRestClient.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(JsonNode.class);
            } else {
                MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
                form.add("grant_type", "client_credentials");
                form.add("client_id", clientId.trim());
                form.add("client_secret", clientSecret.trim());
                if (StringUtils.hasText(scope)) {
                    form.add("scope", scope.trim());
                }
                if (StringUtils.hasText(audience)) {
                    form.add("audience", audience.trim());
                }
                if (StringUtils.hasText(resource)) {
                    form.add("resource", resource.trim());
                }
                response = tokenRestClient.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            }
            String accessToken = response == null ? null : response.path("access_token").asText("").trim();
            if (!StringUtils.hasText(accessToken)) {
                throw new IllegalArgumentException("MCP OAuth2 token response did not include access_token.");
            }
            return accessToken;
        } catch (RestClientException ex) {
            throw new IllegalArgumentException("MCP OAuth2 client credentials token request failed.");
        }
    }

    private String resolveCustomerAccountAccessToken(JsonNode trace, JsonNode auth) {
        String token = resolveSecretValue(trace, text(auth, "tokenSecretRef", "secretRef"));
        if (StringUtils.hasText(token)) {
            return token;
        }
        for (String field : List.of(
            "mcpCustomerAccessToken",
            "customerAccountAccessToken",
            "customerAccessToken",
            "customerAuthorization"
        )) {
            token = trace.path(field).asText("").trim();
            if (StringUtils.hasText(token)) {
                return token;
            }
        }
        for (String dottedPath : List.of(
            "customerAccount.accessToken",
            "customerAccount.authorization",
            "customer.accessToken",
            "shopper.customerAccessToken"
        )) {
            JsonNode value = readDottedPath(trace, dottedPath);
            token = value.asText("").trim();
            if (StringUtils.hasText(token)) {
                return token;
            }
        }
        token = fetchCustomerAccountTokenFromBroker(trace, auth);
        if (StringUtils.hasText(token)) {
            return token;
        }
        return null;
    }

    private String fetchCustomerAccountTokenFromBroker(JsonNode trace, JsonNode auth) {
        JsonNode broker = firstObject(auth.path("tokenBroker"), auth.path("customerTokenBroker"));
        String url = tokenBrokerUrl(trace, auth, broker);
        if (!StringUtils.hasText(url)) {
            return null;
        }
        URI uri = requirePublicHttpsUri(url, "MCP customer token broker URL");
        String headerName = firstNonBlank(
            firstNonBlank(text(broker, "apiKeyHeader", "headerName"), text(auth, "tokenBrokerApiKeyHeader")),
            "X-BRIDGE-API-KEY"
        );
        validateTokenBrokerHeader(headerName);
        String apiKey = resolveSecretValue(
            trace,
            firstNonBlank(
                text(broker, "apiKeySecretRef", "secretRef"),
                text(auth, "tokenBrokerApiKeySecretRef")
            )
        );
        if (!StringUtils.hasText(apiKey)) {
            throw new IllegalArgumentException("MCP customer token broker API key is not available.");
        }
        String shopDomain = resolveShopDomain(null, trace);
        String shopperSessionId = firstNonBlank(
            text(trace, "shopperSessionId", "shopper_session_id", "sessionId"),
            text(trace.path("authContext"), "shopperSessionId", "shopper_session_id", "sessionId")
        );
        if (!StringUtils.hasText(shopDomain) || !StringUtils.hasText(shopperSessionId)) {
            return null;
        }
        ObjectNode request = objectMapper.createObjectNode();
        request.put("shopperSessionId", shopperSessionId.trim());
        ArrayNode scopes = request.putArray("requiredScopes");
        JsonNode configuredScopes = auth.path("requiredCustomerScopes");
        if (configuredScopes.isArray()) {
            for (JsonNode scope : configuredScopes) {
                String value = scope.asText("").trim();
                if (StringUtils.hasText(value)) {
                    scopes.add(value);
                }
            }
        }
        try {
            JsonNode response = tokenRestClient.post()
                .uri(uri)
                .header(headerName.trim(), apiKey.trim())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(JsonNode.class);
            if (response == null || !response.path("success").asBoolean(false)) {
                return null;
            }
            return firstNonBlank(
                text(response, "accessToken"),
                text(response, "authorization", "customerAccessToken")
            );
        } catch (RestClientException ex) {
            throw new IllegalArgumentException("MCP customer token broker request failed.");
        }
    }

    private String tokenBrokerUrl(JsonNode trace, JsonNode auth, JsonNode broker) {
        String url = firstNonBlank(
            text(broker, "url", "endpointUrl"),
            text(auth, "tokenBrokerUrl")
        );
        if (StringUtils.hasText(url)) {
            return url;
        }
        String urlTemplate = firstNonBlank(
            text(broker, "urlTemplate", "endpointUrlTemplate"),
            text(auth, "tokenBrokerUrlTemplate")
        );
        if (StringUtils.hasText(urlTemplate)) {
            return renderEndpointTemplate(urlTemplate, null, trace);
        }
        String baseUrl = resolveProfileValue(
            trace,
            firstNonBlank(
                text(broker, "baseUrlProfileRef", "urlProfileRef"),
                text(auth, "tokenBrokerBaseUrlProfileRef", "tokenBrokerUrlProfileRef")
            )
        );
        if (!StringUtils.hasText(baseUrl)) {
            return null;
        }
        String pathTemplate = firstNonBlank(
            text(broker, "pathTemplate"),
            text(auth, "tokenBrokerPathTemplate")
        );
        if (!StringUtils.hasText(pathTemplate)) {
            return baseUrl;
        }
        String path = renderEndpointTemplate(pathTemplate, null, trace);
        return baseUrl.trim().replaceAll("/+$", "") + "/" + path.replaceAll("^/+", "");
    }

    private void validateTokenBrokerHeader(String headerName) {
        String normalized = headerName == null ? "" : headerName.trim().toUpperCase(Locale.ROOT);
        if (!TOKEN_BROKER_HEADER_ALLOWLIST.contains(normalized)) {
            throw new IllegalArgumentException("MCP customer token broker header is not allowed.");
        }
    }

    private String resolveSecretValue(JsonNode trace, String secretRef) {
        if (!StringUtils.hasText(secretRef)) {
            return null;
        }
        for (JsonNode container : List.of(
            trace.path("mcpSecretValues"),
            trace.path("secretValues"),
            trace.path("resolvedSecrets")
        )) {
            String value = stripWrappingQuotes(container.path(secretRef).asText("").trim());
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        if (properties.environmentSecretResolutionEnabled()
            && environment != null
            && SAFE_SECRET_REF.matcher(secretRef.trim()).matches()
            && secretRef.trim().startsWith(properties.environmentSecretRefPrefix())) {
            String value = stripWrappingQuotes(environment.getProperty(secretRef.trim()));
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private String stripWrappingQuotes(String value) {
        if (!StringUtils.hasText(value)) {
            return value;
        }
        String normalized = value.trim();
        if (normalized.length() < 2) {
            return normalized;
        }
        char first = normalized.charAt(0);
        char last = normalized.charAt(normalized.length() - 1);
        if ((first == '\'' || first == '"') && first == last) {
            return normalized.substring(1, normalized.length() - 1).trim();
        }
        return normalized;
    }

    private JsonNode readRestrictedJsonPath(JsonNode source, String path) {
        if (source == null || !StringUtils.hasText(path) || !path.startsWith("$")) {
            return MissingNode.getInstance();
        }
        JsonNode current = source;
        int index = 1;
        while (index < path.length()) {
            char ch = path.charAt(index);
            if (ch == '.') {
                int start = ++index;
                while (index < path.length() && path.charAt(index) != '.' && path.charAt(index) != '[') {
                    index++;
                }
                if (start == index) {
                    return MissingNode.getInstance();
                }
                current = current.path(path.substring(start, index));
            } else if (ch == '[') {
                int end = path.indexOf(']', index);
                if (end < 0) {
                    return MissingNode.getInstance();
                }
                try {
                    current = current.path(Integer.parseInt(path.substring(index + 1, end)));
                } catch (NumberFormatException ex) {
                    return MissingNode.getInstance();
                }
                index = end + 1;
            } else {
                return MissingNode.getInstance();
            }
        }
        return current;
    }

    private JsonNode readDottedPath(JsonNode source, String dottedPath) {
        if (source == null || !StringUtils.hasText(dottedPath)) {
            return MissingNode.getInstance();
        }
        JsonNode current = source;
        for (String segment : dottedPath.split("\\.")) {
            if (!StringUtils.hasText(segment)) {
                return MissingNode.getInstance();
            }
            current = current.path(segment.trim());
        }
        return current;
    }

    private JsonNode firstObject(JsonNode left, JsonNode right) {
        if (left != null && left.isObject() && !left.isEmpty()) {
            return left;
        }
        return right != null && right.isObject() ? right : objectMapper.createObjectNode();
    }

    private String firstText(JsonNode first, JsonNode second, List<String> fieldNames) {
        for (String fieldName : fieldNames) {
            String value = text(first, fieldName);
            if (StringUtils.hasText(value)) {
                return value;
            }
            value = text(second, fieldName);
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private void copyText(JsonNode source, ObjectNode target, String field) {
        String value = text(source, field);
        if (StringUtils.hasText(value)) {
            target.put(field, value);
        }
    }

    private String text(JsonNode node, String... fields) {
        if (node == null) {
            return null;
        }
        for (String field : fields) {
            String value = node.path(field).asText("").trim();
            if (StringUtils.hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private String firstNonBlank(String left, String right) {
        return StringUtils.hasText(left) ? left.trim() : StringUtils.hasText(right) ? right.trim() : null;
    }

    private String normalizedEnum(String value) {
        return value == null ? "" : value.trim().replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private String schemaDriftPolicy(String value) {
        String policy = normalizedEnum(value);
        return StringUtils.hasText(policy) ? policy : "BLOCK_RELEASE";
    }

    private boolean schemaDriftBlocks(String policy) {
        return !"WARN_ONLY".equals(schemaDriftPolicy(policy));
    }

    private String trim(String value) {
        return value == null ? null : value.trim();
    }

    private String safeReason(RuntimeException ex, String fallback) {
        if (ex instanceof ResponseStatusException statusException && StringUtils.hasText(statusException.getReason())) {
            return statusException.getReason();
        }
        return StringUtils.hasText(ex.getMessage()) ? ex.getMessage() : fallback;
    }

    private String protocolErrorCode(RuntimeException failure, String fallback) {
        return failure instanceof McpStreamableHttpClient.UpstreamAuthException auth ? auth.errorCode() : fallback;
    }

    private ActionExecuteResponse failure(String errorCode, String message) {
        return new ActionExecuteResponse(false, message, Map.of(), errorCode, List.of());
    }

    private record McpToolFailure(String errorCode, String message) {
    }

    private static class McpAuthGateException extends RuntimeException {
        private final String errorCode;

        McpAuthGateException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        String errorCode() {
            return errorCode;
        }
    }

    private static class McpArgumentGateException extends RuntimeException {
        private final String errorCode;

        McpArgumentGateException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        String errorCode() {
            return errorCode;
        }
    }
}
