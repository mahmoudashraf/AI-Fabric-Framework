package com.ai.fabric.product.mcp.gateway;

import com.ai.fabric.product.mcp.gateway.client.McpTestClients;
import com.ai.fabric.product.mcp.gateway.config.McpGatewayProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "mcp.gateway.internal-api-key=fixture-internal-key", "mcp.gateway.read-timeout=PT5S"
})
class McpGatewayProgressTest {
    private static final String NDJSON = "application/x-ndjson";
    private static final String KEY = "fixture-internal-key";
    private static final String HASH = "sha256:e865aa232d4f3aa93699dab0fe7d9fb8d52d0fc340adf9c230673e566d1cb556";
    private final AtomicReference<JsonNode> call = new AtomicReference<>();
    private final AtomicReference<String> session = new AtomicReference<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger calls = new AtomicInteger();
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @Autowired FixtureClient fixture;
    private HttpServer upstream;
    private volatile String scenario = "live";

    @TestConfiguration
    static class Config {
        @Bean @Primary FixtureClient fixtureClient(ObjectMapper mapper, McpGatewayProperties properties) {
            return new FixtureClient(mapper, properties);
        }
    }

    static final class FixtureClient extends McpTestClients {
        private volatile URI receiver;

        FixtureClient(ObjectMapper mapper, McpGatewayProperties properties) {
            super(mapper, properties);
        }

        @Override public McpSession initialize(URI endpoint, McpRequestOptions options) {
            assertThat(endpoint).isEqualTo(URI.create("https://1.1.1.1/mcp"));
            return super.initialize(receiver, options);
        }

        @Override public JsonNode toolsCall(URI endpoint, String tool, JsonNode arguments, McpRequestOptions options) {
            assertThat(endpoint).isEqualTo(URI.create("https://1.1.1.1/mcp"));
            return super.toolsCall(receiver, tool, arguments, options);
        }
    }

    @BeforeEach void setup() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/mcp", this::serve);
        upstream.start();
        fixture.receiver = URI.create("http://127.0.0.1:" + upstream.getAddress().getPort() + "/mcp");
    }

    @AfterEach void stop() {
        release.countDown();
        upstream.stop(0);
    }

    @Test void authenticatedManagedPostFlushesBeforeResultAndKeepsActivityOutOfEvidence() throws Exception {
        HttpURLConnection connection = post(KEY, NDJSON, request());
        try (var lines = reader(connection)) {
            assertThat(connection.getContentType()).startsWith(NDJSON);
            assertThat(connection.getHeaderField("X-Accel-Buffering")).isEqualTo("no");
            assertThat(connection.getHeaderField("Cache-Control")).contains("no-store");
            assertThat(mapper.readTree(lines.readLine())).isEqualTo(mapper.readTree(
                "{\"type\":\"progress\",\"progress\":0.25,\"total\":2.5}"));
            assertThat(release.getCount()).isOne();
            assertThat(session.get()).isEqualTo("fixture-session");
            String token = call.get().at("/params/_meta/progressToken").asText();
            assertThat(token).isNotBlank().isNotEqualTo("caller-token");
            assertThat(call.get().at("/params/arguments").toString()).doesNotContain(token);
            release.countDown();
            String line = lines.readLine();
            assertThat(line).doesNotContain(token, "fixture-private", "progressToken", "notifications/", "unrelated");
            JsonNode terminal = mapper.readTree(line);
            assertThat(terminal.path("type").asText()).isEqualTo("result");
            assertThat(terminal.at("/result/success").booleanValue()).isTrue();
            assertThat(terminal.at("/result/data/toolResult/structuredContent/receipt").asText()).isEqualTo("done");
            assertThat(lines.readLine()).isNull();
            assertThat(calls.get()).isOne();
        } finally {
            release.countDown();
        }
    }

    @Test void streamingRequiresGatewayKeyAndAuthenticatedManagedBinding() throws Exception {
        assertThat(post("wrong", NDJSON, request()).getResponseCode()).isEqualTo(401);
        var anonymous = request();
        anonymous.withObject("/trace").put("authenticated", false);
        assertThat(post(KEY, NDJSON, anonymous).getResponseCode()).isEqualTo(403);
        var unbound = request();
        unbound.withObject("/trace/actionConfig/execution/mcp").remove("connectionId");
        assertThat(post(KEY, NDJSON, unbound).getResponseCode()).isEqualTo(403);
        assertThat(calls.get()).isZero();
    }

    @Test void jsonOnlyServerAndOrdinaryJsonClientKeepTheSameResult() throws Exception {
        scenario = "json";
        JsonNode original;
        try (var lines = reader(post(KEY, "*/*", request()))) {
            original = mapper.readTree(lines.readLine());
            assertThat(original.path("success").booleanValue()).isTrue();
            assertThat(call.get().at("/params").has("_meta")).isFalse();
            assertThat(lines.readLine()).isNull();
        }
        try (var lines = reader(post(KEY, NDJSON, request()))) {
            JsonNode terminal = mapper.readTree(lines.readLine());
            assertThat(terminal.path("type").asText()).isEqualTo("result");
            assertThat(terminal.path("result")).isEqualTo(original);
            assertThat(lines.readLine()).isNull();
        }
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test void progressThenDisconnectIsOneUnknownWriteWithoutReplay() throws Exception {
        scenario = "disconnect";
        try (var lines = reader(post(KEY, NDJSON, request()))) {
            assertThat(mapper.readTree(lines.readLine()).path("type").asText()).isEqualTo("progress");
            JsonNode terminal = mapper.readTree(lines.readLine());
            assertThat(terminal.at("/result/errorCode").asText()).isEqualTo("MCP_EXECUTION_OUTCOME_UNKNOWN");
            assertThat(lines.readLine()).isNull();
        }
        assertThat(calls.get()).isOne();
    }

    @Test void directCheckoutDoesNotOptItsUpstreamIntoSessionProgress() throws Exception {
        scenario = "json";
        var checkout = request();
        checkout.withObject("/trace/actionConfig/execution/mcp").put("endpointKind", "CHECKOUT_UCP");
        try (var lines = reader(post(KEY, NDJSON, checkout))) {
            assertThat(mapper.readTree(lines.readLine()).at("/result/success").booleanValue()).isTrue();
            assertThat(lines.readLine()).isNull();
        }
        assertThat(session.get()).isNull();
        assertThat(call.get().at("/params").has("_meta")).isFalse();
        assertThat(calls.get()).isOne();
    }

    private ObjectNode request() throws IOException {
        return (ObjectNode) mapper.readTree("""
            {"actionId":"lookup","params":{},"trace":{"authenticated":true,"progressToken":"caller-token",
             "authContext":{"subjectId":"owner","subjectType":"END_USER"},
             "actionConfig":{"name":"lookup","adapterType":"mcp-tool","accessMode":"WRITE_ONLY",
              "execution":{"mcp":{"serverRef":"inventory","connectionId":"managed","connectionRevision":1,
                "toolName":"search_catalog","toolSchemaHash":"%s"}},
              "mcpServers":{"inventory":{"connectionId":"managed","connectionRevision":1,"endpointUrl":"https://1.1.1.1/mcp",
                "auth":{"mode":"NONE"}}}}}}
            """.formatted(HASH));
    }

    private HttpURLConnection post(String key, String accept, JsonNode body) throws IOException {
        var uri = URI.create("http://127.0.0.1:" + port + "/api/internal/mcp/actions/execute");
        var connection = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(7500);
        connection.setDoOutput(true);
        connection.setRequestProperty("X-MCP-GATEWAY-API-KEY", key);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("Content-Type", "application/json");
        try (var out = connection.getOutputStream()) { out.write(mapper.writeValueAsBytes(body)); }
        return connection;
    }

    private BufferedReader reader(HttpURLConnection connection) throws IOException {
        assertThat(connection.getResponseCode()).isEqualTo(200);
        return new BufferedReader(new InputStreamReader(connection.getInputStream(), UTF_8));
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            JsonNode request = mapper.readTree(exchange.getRequestBody());
            if (!request.has("id")) {
                exchange.sendResponseHeaders(202, -1);
                return;
            }
            var reply = mapper.createObjectNode().put("jsonrpc", "2.0");
            reply.set("id", request.get("id"));
            ObjectNode result = reply.putObject("result");
            switch (request.get("method").textValue()) {
                case "initialize" -> {
                    exchange.getResponseHeaders().set("MCP-Session-Id", "fixture-session");
                    result.put("protocolVersion", "2025-11-25").putObject("capabilities").putObject("tools");
                }
                case "tools/list" -> result.putArray("tools").addObject().put("name", "search_catalog")
                    .putObject("inputSchema").put("type", "object");
                case "tools/call" -> {
                    calls.incrementAndGet();
                    call.set(request);
                    session.set(exchange.getRequestHeaders().getFirst("MCP-Session-Id"));
                    result.putObject("structuredContent").put("receipt", "done");
                    if (!"json".equals(scenario)) {
                        events(exchange, request.at("/params/_meta/progressToken").asText(), reply);
                        return;
                    }
                }
                default -> throw new IOException("Unexpected request.");
            }
            byte[] bytes = mapper.writeValueAsBytes(reply);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private void events(HttpExchange exchange, String token, ObjectNode reply) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        var out = exchange.getResponseBody();
        var tick = mapper.createObjectNode().put("jsonrpc", "2.0").put("method", "notifications/progress");
        var params = tick.putObject("params").put("progressToken", "caller-token").put("progress", 8);
        out.write(event(tick));
        params.put("progressToken", token).put("progress", 0.25).put("total", 2.5).put("message", "fixture-private " + token);
        out.write(event(tick));
        out.flush();
        if ("disconnect".equals(scenario)) return;
        try {
            if (!release.await(10, TimeUnit.SECONDS)) return;
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return;
        }
        out.write(event(tick));
        params.put("progress", 0.1);
        out.write(event(tick));
        out.write(event(reply.deepCopy().put("id", "unrelated")));
        out.write(event(reply));
        params.put("progress", 2);
        out.write(event(tick));
    }

    private byte[] event(JsonNode message) {
        return ("event: message\ndata: " + message + "\n\n").getBytes(UTF_8);
    }
}
