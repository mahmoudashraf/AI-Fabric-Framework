package com.ai.fabric.platform.backend.mcp.connection;

import com.ai.fabric.product.mcp.gateway.client.ReviewClient;
import com.ai.fabric.product.mcp.gateway.config.InternalApiKeyFilter;
import com.ai.fabric.product.mcp.gateway.config.McpGatewayProperties;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.*;
import com.ai.fabric.product.mcp.gateway.service.McpGatewayExecutionService;
import com.ai.fabric.product.mcp.gateway.web.McpGatewayController;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.produs.review.ReviewTool;
import jakarta.servlet.http.*;
import org.apache.catalina.startup.Tomcat;
import org.apache.hc.core5.ssl.SSLContexts;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Disposable single-grant admission. Does not boot Platform persistence or load an operator environment. */
public final class LocalBridge {
    static final String GATEWAY = "/api/internal/mcp/actions/execute";
    static final String INTERNAL = "X-MCP-GATEWAY-API-KEY";
    static final String SECRET = "MCP_SECRET_PILOT";
    static final String NDJSON = MediaType.APPLICATION_NDJSON_VALUE;
    static final ObjectMapper JSON = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).disable(JsonParser.Feature.INCLUDE_SOURCE_IN_LOCATION);
    static final Map<String,JsonNode> schemas = new HashMap<>();
    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(64).build());
        for (var tool : ReviewTool.catalog()) schemas.put((String) tool.get("name"), JSON.valueToTree(tool.get("inputSchema")));
        require(schemas.keySet().equals(Set.of("produs.review.start","produs.review.steer","produs.review.status","produs.review.cancel")));
    }

    static void require(boolean ok) { if (!ok) throw new SecurityException("Invalid isolated scope"); }
    static String id(String value) {
        require(value != null && value.matches("[A-Za-z0-9_-]{1,128}"));
        return value;
    }
    static int port(String name) {
        int n = Integer.parseInt(System.getenv(name));
        require(n >= 1024 && n <= 65535);
        return n;
    }
    static JsonNode file(String name) throws IOException {
        Path path = Path.of(name);
        require(Files.isRegularFile(path) && Files.size(path) <= 4194304);
        return JSON.readTree(Files.readAllBytes(path));
    }

    // The only acceptable connection is the synthetic WorkerPilotConfig fixture.
    static final String deployment = "dep-review-pilot", target = "dtp-test";
    static final String customer = "cus-review-pilot", tenant = "ten-review-pilot";
    static final String path = "/api/mcp/runtime/" + deployment + "/" + target + "/actions/execute";
    static final String connection = "mcp-00000000-0000-4000-8000-000000000082";
    static final String serverRef = "mcp_00000000000040008000000000000082";
    final int listen = port("PILOT_BRIDGE_PORT");
    final int receiver = port("PILOT_PORT");
    final URI gateway = URI.create("http://127.0.0.1:" + listen + GATEWAY);
    final String internal = UUID.randomUUID().toString();
    final McpGatewayProperties props = new McpGatewayProperties("isolated", "local", internal, INTERNAL,
        "2025-11-25", List.of("X-MCP-API-KEY"), List.of(), false, "MCP_SECRET_", Duration.ofSeconds(3), Duration.ofSeconds(30));
    final McpSafeHttpTransport http = new McpSafeHttpTransport(JSON);
    final Map<String,ObjectNode> actions = new HashMap<>();
    final AtomicInteger remaining = new AtomicInteger();
    final String runtimeKey, mcpKey, subject;
    final JsonNode grant;
    final long expires;
    String run, delegation, deadline;

    LocalBridge(BufferedReader keys) throws Exception {
        require(listen != receiver);
        mcpKey = keys.readLine();
        runtimeKey = keys.readLine();
        require(mcpKey.length() >= 32 && runtimeKey.length() >= 32 && !runtimeKey.equals(mcpKey));
        grant = file(System.getenv("PILOT_GRANT_FILE"));
        require(("https://127.0.0.1:" + receiver + "/mcp").equals(grant.path("mcpUrl").textValue()));
        subject = grant.at("/authorizeBody/applicationSubject").textValue();
        expires = grant.path("expiresAt").longValue();
        long now = System.currentTimeMillis();
        require(expires > now && expires <= now + 3600000 && "produs-backend".equals(subject)
            && "pilot".equals(grant.path("bindingId").textValue()));
        for (var key : List.of("reviewGrantRef","snapshotRef","bindingId"))
            require(grant.path(key).isTextual() && !grant.get(key).asText().isBlank()
                && grant.get(key).equals(grant.path("authorizeBody").path(key)));
        require(grant.path("evidenceScope").isArray() && !grant.get("evidenceScope").isEmpty());
    }

    Map<String,Object> server() {
        return Map.of("serverRef", serverRef, "connectionId", connection, "connectionRevision", 1,
            "endpointUrl", ReviewClient.IDENTITY.toString(), "transport", "STREAMABLE_HTTP",
            "auth", Map.of("mode", "API_KEY_HEADER_SECRET", "headerName", "X-MCP-API-KEY", "secretRef", SECRET));
    }

    Map<String,String> discover(McpGatewayExecutionService service) {
        var result = service.discover(new DiscoveryRequest(serverRef, server(),
            Map.of("mcpSecretValues", Map.of(SECRET, mcpKey)), List.of()));
        require(result.ready() && result.tools().size() == 4 && "2025-11-25".equals(result.protocolVersion()));
        var hashes = new TreeMap<String,String>();
        for (var tool : result.tools()) {
            require(tool.inputSchema().equals(schemas.get(tool.name())));
            require(hashes.put(tool.name(),tool.schemaHash()) == null);
        }
        return hashes;
    }

    static String actionName(String tool) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest((connection + "\n" + tool).getBytes(UTF_8));
            return "mcp_" + HexFormat.of().formatHex(bytes,0,12);
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    void bind(JsonNode fixture, Map<String,String> hashes) {
        var bundle = fixture.at("/workflow/compiled");
        var catalogue = fixture.at("/draft/actionsConfig/actions");
        require(deployment.equals(fixture.at("/runtimeEnv/LOOMAI_MCP_DEPLOYMENT_ID").textValue())
            && target.equals(fixture.at("/runtimeEnv/LOOMAI_MCP_TARGET_PROFILE_ID").textValue())
            && customer.equals(fixture.at("/runtimeEnv/AI_FABRIC_RUNTIME_CUSTOMER_ID").textValue())
            && tenant.equals(fixture.at("/runtimeEnv/AI_FABRIC_RUNTIME_TENANT_ID").textValue())
            && deployment.equals(fixture.at("/runtimeEnv/AI_FABRIC_RUNTIME_DEPLOYMENT_ID").textValue())
            && catalogue.isArray() && catalogue.size() == 4);
        JsonNode worker = java.util.stream.StreamSupport.stream(bundle.path("profiles").spliterator(), false)
            .filter(p -> "repository-review".equals(p.path("id").textValue()) && "EXTERNAL".equals(p.path("execution").textValue()))
            .findFirst().orElseThrow().required("external"), pins = bundle.path("workerActionPins");
        require("BUSINESS_CHAT".equals(bundle.path("entryPoint").textValue()) && pins.size() == 4
            && subject.equals(worker.path("applicationSubject").textValue())
            && grant.get("bindingId").equals(worker.path("bindingId")));
        remaining.set(Math.min(32, worker.path("maxCalls").intValue()));
        require(remaining.get() > 0);
        for (String op : List.of("start","steer","status","cancel")) {
            String name = id(worker.path(op + "Action").textValue());
            String tool = "produs.review." + op;
            JsonNode pin = pins.path(name);
            require(actionName(tool).equals(name) && connection.equals(pin.path("connectionId").textValue())
                && target.equals(pin.path("targetProfileId").textValue()) && serverRef.equals(pin.path("serverRef").textValue())
                && pin.path("connectionRevision").isIntegralNumber() && pin.get("connectionRevision").longValue() == 1
                && tool.equals(pin.path("toolName").textValue()) && hashes.get(tool).equals(pin.path("toolSchemaHash").textValue()));
            // Only copy the structural pins; never accept URLs, headers, templates or auth from the artifact.
            var action = JSON.createObjectNode().put("name",name).put("enabled",true).put("adapterType","mcp-tool")
                .put("accessMode", op.equals("status") ? "READ" : "WRITE_ONLY").put("anonymousAllowed",false);
            action.set("inputSchema", schemas.get(tool));
            action.putObject("execution").putObject("mcp").put("serverRef",serverRef).put("connectionId",connection)
                .put("connectionRevision",1).put("targetProfileId",target).put("toolName",tool)
                .put("toolSchemaHash",hashes.get(tool)).put("schemaDriftPolicy","BLOCK_RELEASE");
            JsonNode selected = null;
            for (var entry : catalogue) if (name.equals(entry.path("name").textValue())) selected = entry;
            require(selected != null && selected.path("enabled").booleanValue() && !selected.path("anonymousAllowed").asBoolean(true)
                && !selected.path("requiresConfirmation").asBoolean(true) && selected.at("/execution/retry/maxAttempts").intValue() == 1
                && action.get("adapterType").equals(selected.get("adapterType")) && action.get("accessMode").equals(selected.get("accessMode"))
                && action.get("inputSchema").equals(selected.get("inputSchema"))
                && action.at("/execution/mcp").equals(selected.at("/execution/mcp")));
            var binding = action.putObject("mcpServers");
            ObjectNode server = JSON.valueToTree(server());
            binding.set(serverRef,server.put("targetProfileId",target));
            require(actions.put(name,action) == null);
        }
    }

    synchronized ObjectNode canonical(JsonNode request) {
        var auth = request.at("/trace/authContext");
        require(request.at("/trace/authenticated").booleanValue() && subject.equals(auth.path("subjectId").textValue())
            && "TRUSTED_BACKEND".equals(auth.path("subjectType").textValue())
            && deployment.equals(auth.path("deploymentId").textValue()) && customer.equals(auth.path("customerId").textValue())
            && tenant.equals(auth.path("tenantId").textValue()));
        String name = request.path("actionId").textValue();
        var action = actions.get(name);
        JsonNode args = request.path("params");
        require(action != null && args.isObject() && args.path("version").isInt() && args.path("version").intValue() == 1);
        for (var field : List.of("reviewGrantRef","snapshotRef")) require(grant.get(field).equals(args.path(field)));
        for (var field : List.of("commandId","runId","delegationId","deadline"))
            require(args.path(field).isTextual() && !args.get(field).asText().isBlank());
        long until = Instant.parse(args.get("deadline").textValue()).toEpochMilli();
        require(until > System.currentTimeMillis() && until <= expires);
        if (auth.path("expiresAt").isTextual()) require(Instant.parse(auth.get("expiresAt").asText()).toEpochMilli() >= until);
        boolean write = !"READ".equals(action.path("accessMode").textValue());
        require(write ? args.get("commandId").equals(request.path("idempotencyKey")) : !request.has("idempotencyKey"));
        if (args.has("evidenceScope")) require(grant.get("evidenceScope").equals(args.get("evidenceScope")));
        if (args.has("evidenceRefs")) {
            var scope = new HashSet<JsonNode>();
            grant.get("evidenceScope").forEach(scope::add);
            args.get("evidenceRefs").forEach(ref -> require(scope.contains(ref)));
        }
        if (run == null) {
            run = args.get("runId").asText();
            delegation = args.get("delegationId").asText();
            deadline = args.get("deadline").asText();
        }
        require(run.equals(args.get("runId").asText()) && delegation.equals(args.get("delegationId").asText())
            && deadline.equals(args.get("deadline").asText()) && remaining.getAndDecrement() > 0);
        var result = JSON.createObjectNode().put("actionId",name);
        result.set("params",args);
        if (write) result.set("idempotencyKey",args.get("commandId"));
        var trace = result.putObject("trace").put("authenticated",true).put("userId",subject);
        trace.putObject("authContext").put("subjectId",subject).put("subjectType","TRUSTED_BACKEND")
            .put("customerId",customer).put("tenantId",tenant).put("deploymentId",deployment);
        trace.set("actionConfig",action);
        trace.putObject("mcpSecretValues").put(SECRET,mcpKey);
        return result;
    }

    static JsonNode read(HttpServletRequest request, int limit) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(limit+1);
        require(bytes.length <= limit);
        return JSON.readTree(bytes);
    }
    static void frame(HttpServletResponse response, Object value) {
        try {
            var out = response.getOutputStream();
            out.write(JSON.writeValueAsBytes(value));
            out.write('\n');
            response.flushBuffer();
        } catch (IOException disconnected) { throw new UncheckedIOException(disconnected); }
    }
    static void json(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getOutputStream().write(JSON.writeValueAsBytes(body));
    }

    void relay(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String key = request.getHeader("X-LoomAI-MCP-Runtime-Key");
        require(key != null && MessageDigest.isEqual(key.getBytes(UTF_8),runtimeKey.getBytes(UTF_8)));
        boolean stream = NDJSON.equalsIgnoreCase(request.getHeader("Accept"));
        String body = canonical(read(request,262144)).toString();
        var headers = Map.of(INTERNAL, internal);
        if (!stream) {
            json(response,200,http.json(http.managedGateway(gateway,headers,body,true)));
            return;
        }
        response.setContentType(NDJSON);
        response.setHeader("X-Accel-Buffering","no");
        try {
            JsonNode result = http.managedExecution(gateway,headers,body,tick -> {
                var update = JSON.createObjectNode().put("type","progress").put("progress",tick.progress());
                if (tick.total() != null) update.put("total",tick.total());
                frame(response,update);
            });
            frame(response,Map.of("type","result","result",result));
        } catch (UncheckedIOException closed) { throw closed; }
        catch (RuntimeException unknown) {
            frame(response,Map.of("type","error","errorCode","MCP_EXECUTION_OUTCOME_UNKNOWN"));
        }
    }

    static Tomcat start(int port, String path, McpGatewayProperties props, McpGatewayController gateway,
                        LocalBridge bridge) throws Exception {
        var server = new Tomcat();
        server.setBaseDir(System.getProperty("java.io.tmpdir"));
        server.setHostname("127.0.0.1");
        server.setPort(port);
        var connector = server.getConnector();
        require(connector.setProperty("address","127.0.0.1"));
        connector.setProperty("maxThreads","16");
        connector.setProperty("connectionTimeout","10000");
        var context = server.addContext("", System.getProperty("java.io.tmpdir"));
        var filter = new InternalApiKeyFilter(props);
        Tomcat.addServlet(context,"pilot",new HttpServlet() {
            @Override protected void service(HttpServletRequest req, HttpServletResponse res) throws IOException {
                res.setHeader("Cache-Control","no-store, no-transform");
                try {
                    require("POST".equals(req.getMethod()) && req.getQueryString() == null
                        && "127.0.0.1".equals(req.getRemoteAddr()) && req.getHeader("Authorization") == null);
                    if (GATEWAY.equals(req.getRequestURI())) {
                        filter.doFilter(req,res,(r,s) -> {
                            var call = JSON.treeToValue(read(req,524288),ActionExecuteRequest.class);
                            ResponseEntity<?> value = gateway.execute(call,req,res);
                            if (value != null) json(res,value.getStatusCode().value(),value.getBody());
                        });
                    } else {
                        require(bridge != null && path.equals(req.getRequestURI()));
                        bridge.relay(req,res);
                    }
                } catch (Exception failure) {
                    if (!res.isCommitted()) {
                        res.resetBuffer();
                        boolean denied = failure instanceof SecurityException;
                        json(res,denied ? 403 : 502,Map.of("success",false,"errorCode",
                            denied ? "MCP_ACCESS_DENIED" : "MCP_EXECUTION_OUTCOME_UNKNOWN"));
                    }
                }
            }
        });
        context.addServletMappingDecoded(GATEWAY,"pilot");
        if (bridge != null) context.addServletMappingDecoded(path,"pilot");
        server.start();
        require(connector.getLocalPort() > 0);
        return server;
    }

    static void check() throws Exception {
        String internal = UUID.randomUUID().toString();
        var props = new McpGatewayProperties("isolated","local",internal,INTERNAL,"2025-11-25",List.of(),List.of(),
            false,"MCP_SECRET_",Duration.ofSeconds(2),Duration.ofSeconds(3));
        var client = new ReviewClient(JSON,props,0,SSLContexts.createDefault());
        var service = new McpGatewayExecutionService(client,JSON,props);
        Tomcat server = start(0,null,props,new McpGatewayController(service,props,JSON),null);
        try {
            var uri = URI.create("http://127.0.0.1:" + server.getConnector().getLocalPort() + GATEWAY);
            var http = new McpSafeHttpTransport(JSON);
            require(http.managedGateway(uri,Map.of(),"{}",true).status() == 401);
            for (String tool : schemas.keySet()) {
                var request = JSON.createObjectNode().put("actionId","check");
                request.putObject("params");
                var trace = request.putObject("trace").put("authenticated",true);
                trace.putObject("authContext").put("subjectId","check").put("subjectType","TRUSTED_BACKEND");
                var action = trace.putObject("actionConfig").put("name","check").put("accessMode","WRITE_ONLY").put("adapterType","mcp-tool");
                action.set("inputSchema",schemas.get(tool));
                action.putObject("execution").putObject("mcp").put("connectionId","check").put("connectionRevision",1)
                    .put("serverRef","check").put("toolName",tool).put("toolSchemaHash","invalid-input-only");
                action.putObject("mcpServers").putObject("check").put("connectionId","check").put("connectionRevision",1)
                    .put("endpointUrl",ReviewClient.IDENTITY.toString());
                JsonNode rejection = http.managedExecution(uri,Map.of(INTERNAL,internal),request.toString(),
                    p -> { throw new AssertionError("Unexpected progress"); });
                require("INVALID_MCP_ACTION_ARGUMENTS".equals(rejection.path("errorCode").asText()));
            }
            System.out.println("PASS loopback gateway authentication, four real schema denials, Platform NDJSON decoding. No receiver calls.");
        } finally { server.stop(); server.destroy(); client.close(); }
    }

    public static void main(String[] args) {
        ((ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("ROOT")).setLevel(ch.qos.logback.classic.Level.OFF);
        java.util.logging.LogManager.getLogManager().reset();
        String phase = "arguments";
        try {
            if (args.length == 1 && "check".equals(args[0])) { check(); return; }
            boolean discover = args.length == 1 && "discover".equals(args[0]);
            require(discover || args.length == 2 && "serve".equals(args[0]));
            phase = "isolated grant and test inputs";
            var keys = new BufferedReader(new InputStreamReader(System.in, UTF_8));
            char[] password = keys.readLine().toCharArray();
            var pilot = new LocalBridge(keys);
            phase = "pilot truststore";
            var trust = KeyStore.getInstance("PKCS12");
            try (var in = Files.newInputStream(Path.of(System.getenv("PILOT_TRUSTSTORE")))) { trust.load(in,password); }
            Arrays.fill(password,'\0');
            require(trust.size() > 0);
            for (var alias : Collections.list(trust.aliases())) require(trust.isCertificateEntry(alias));
            var ssl = SSLContexts.custom().loadTrustMaterial(trust,null).build();
            var client = new ReviewClient(JSON,pilot.props,pilot.receiver,ssl);
            try {
                var service = new McpGatewayExecutionService(client,JSON,pilot.props);
                phase = "ProdUS review discovery";
                var hashes = pilot.discover(service);
                if (discover) { System.out.println(JSON.writeValueAsString(hashes)); return; }
                phase = "compiler pins";
                pilot.bind(file(args[1]),hashes);
                phase = "loopback listener";
                var server = start(pilot.listen,path,pilot.props,new McpGatewayController(service,pilot.props,JSON),pilot);
                try {
                    System.out.println("READY MCP bridge on 127.0.0.1:" + pilot.listen + " (four schema pins verified)");
                    Thread.sleep(Math.max(0,pilot.expires - System.currentTimeMillis()));
                } finally { server.stop(); server.destroy(); }
            } finally { client.close(); }
        } catch (Exception failure) {
            System.err.println("MCP pilot stopped at " + phase + " (" + failure.getClass().getSimpleName() + ")");
            System.exit(1);
        }
    }
}
