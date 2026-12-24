package com.ai.fabric.embedded;

import ai.fabric.http.OutboundHttpExecutionRequest;
import ai.fabric.http.OutboundHttpExecutionResponse;
import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.connector.AIActionConnectorProperties;
import ai.fabric.intent.action.connector.ActionConnectorExecutor;
import com.ai.fabric.runtime.admin.RuntimeConnectorAdminProxyService;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmbeddedConnectorHostTest {
    @TempDir Path directory;

    private AIActionConnectorProperties properties() {
        var settings = new AIActionConnectorProperties();
        settings.setBaseUrl(EmbeddedConnectorHost.ORIGIN);
        settings.getApiKey().setValue("invocation-test");
        settings.getAdmin().setValue("admin-test");
        return settings;
    }

    private Map<String, String> environment(int port) throws Exception {
        Path path = Files.writeString(directory.resolve("route.yml"), """
            connector:
              inbound-auth:
                api-key: {enabled: true, value: "${CONNECTOR_API_KEY}"}
              upstream:
                base-url: http://127.0.0.1:%d
              idempotency: {enabled: true}
            actions:
              lookup: {method: GET, path: /records}
              update: {method: POST, path: /records}
            """.formatted(port));
        return Map.of("LOOMAI_EMBEDDED_REST_CONNECTOR_ROUTING_CONFIG_LOCATION", path.toUri().toString(),
            "LOOMAI_EMBEDDED_CONNECTOR_API_KEY", "invocation-test",
            "LOOMAI_EMBEDDED_APP_ADMIN_API_KEY", "admin-test",
            "APP_ADMIN_API_KEY", "runtime-secret");
    }

    @Test
    void realExecutorPreservesPrivateAdminAndIdempotency() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        upstream.createContext("/records", exchange -> {
            calls.incrementAndGet();
            byte[] body = "{\"price\":119}".getBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        upstream.start();
        var settings = properties();
        settings.getMcpGateway().setBaseUrl("https://gateway.example");
        settings.getMcpGateway().setExecutePath("/mcp");
        try (var host = new EmbeddedConnectorHost(settings, environment(upstream.getAddress().getPort()));
             var local = new LocalActionTransport(host)) {
            assertThat(host.running()).isTrue();
            var proxy = new RuntimeConnectorAdminProxyService(settings);
            assertThat(proxy.forwardGet("/api/admin/overview").body()).contains("lookup").doesNotContain("invocation-test");
            settings.getAdmin().setValue("invocation-test");
            assertThat(proxy.forwardGet("/api/admin/overview").status()).isEqualTo(401);
            var executor = new ActionConnectorExecutor(settings,
                req -> local.execute(req, remote -> { throw new AssertionError("Unexpected HTTP fallback"); }),
                null, Clock.systemUTC());
            assertThat(executor.execute("lookup", ActionAccessMode.READ, Map.of(), null).isSuccess()).isTrue();
            assertThat(calls).hasValue(1);
            for (String key : new String[]{"admin-test", "wrong-key", "invocation-test", "invocation-test"}) {
                var request = new OutboundHttpExecutionRequest(EmbeddedConnectorHost.ORIGIN + "/actions/execute",
                    HttpMethod.POST, Map.of("x-aifabric-api-key", key),
                    "{\"actionId\":\"update\",\"params\":{},\"idempotencyKey\":\"same\"}", null, Duration.ofSeconds(3));
                var result = local.execute(request, remote -> { throw new AssertionError(); });
                assertThat(result.statusCode()).isEqualTo(key.equals("invocation-test") ? 200 : 401);
            }
            assertThat(calls).hasValue(2);
            var unknown = new OutboundHttpExecutionRequest("https://not-gateway.example/mcp", HttpMethod.POST,
                Map.of(), "{}", null, Duration.ofSeconds(1));
            assertThat(local.execute(unknown, req -> { throw new AssertionError(); }).statusCode()).isEqualTo(403);
            var gateway = new OutboundHttpExecutionRequest("https://gateway.example/mcp", HttpMethod.POST,
                Map.of(), "{}", null, Duration.ofSeconds(3));
            assertThat(local.execute(gateway, req -> new OutboundHttpExecutionResponse(202, "", Map.of()))
                .statusCode()).isEqualTo(202);
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void aLostWriteResponseNeverFallsBackOrTriggersANewAttempt() throws Exception {
        var received = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var count = new AtomicInteger();
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 2);
        upstream.createContext("/records", exchange -> {
            count.incrementAndGet();
            received.countDown();
            try {
                release.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        upstream.start();
        var settings = properties();
        settings.setReadTimeout(Duration.ofMillis(600));
        settings.setMaxAttempts(3);
        settings.setInitialBackoff(Duration.ofMillis(1));
        try (var host = new EmbeddedConnectorHost(settings, environment(upstream.getAddress().getPort()));
             var local = new LocalActionTransport(host)) {
            var attempts = new AtomicInteger();
            var executor = new ActionConnectorExecutor(settings, request -> {
                attempts.incrementAndGet();
                return local.execute(request, remote -> { throw new AssertionError("HTTP fallback"); });
            }, null, Clock.systemUTC());
            var result = executor.execute("update", ActionAccessMode.WRITE_ONLY, Map.of(), null);
            assertThat(received.getCount()).isZero();
            assertThat(result.isSuccess()).isFalse();
            assertThat(result.getErrorCode()).isEqualTo("OUTCOME_UNKNOWN");
            assertThat(attempts).hasValue(1);
            assertThat(count).hasValue(1);
        } finally {
            release.countDown();
            upstream.stop(0);
        }
    }

    @Test
    void mismatchedIdentityAndAmbiguousTransportPreventStartup() throws Exception {
        var properties = properties();
        var values = environment(1);
        properties.getApiKey().setValue("different-brain");
        assertThatThrownBy(() -> new EmbeddedConnectorHost(properties, values)).hasMessageContaining("bindings");
        properties.setBaseUrl("https://connector.example");
        assertThatThrownBy(() -> new EmbeddedConnectorHost(properties, values)).hasMessageContaining("private origin");
    }
}
