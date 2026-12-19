package com.ai.fabric.runtime.mcp;

import ai.fabric.http.OutboundHttpExecutionRequest;
import ai.fabric.http.OutboundHttpExecutor;
import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.action.ActionResult;
import ai.fabric.intent.orchestration.OrchestrationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuntimeMcpCallScopeTest {
    private static final String RESULT = "{\"type\":\"result\",\"result\":{\"success\":true,\"data\":{\"receipt\":1}}}\n";
    private static final Map<String, Object> CONFIG = Map.of("execution",
        Map.of("mcp", Map.of("connectionId", "owned", "toolName", "scan", "connectionRevision", 2)));
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final ActionContext context = new ActionContext(OrchestrationContext.builder()
        .userId("service").requestId("internal").metadata(Map.of("deploymentId", "dep-1")).build(), null);
    private final OutboundHttpExecutor json = mock(OutboundHttpExecutor.class);
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<JsonNode> sent = new AtomicReference<>();
    private HttpServer server;
    private String origin;
    private RuntimeManagedMcpExecutor executor;
    private volatile HttpHandler response;

    @BeforeEach void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        executor = new RuntimeManagedMcpExecutor(json, mapper, origin, "target-key", "dep-1", "staging");
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                sent.set(mapper.readTree(exchange.getRequestBody()));
                if (!"application/x-ndjson".equals(exchange.getRequestHeaders().getFirst("Accept"))) {
                    exchange.sendResponseHeaders(406, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson");
                response.handle(exchange);
            }
        });
        server.start();
    }

    private void respond(String frames) {
        response = exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(frames.getBytes(StandardCharsets.UTF_8));
        };
    }

    @AfterEach void cleanUp() {
        server.stop(0);
        assertThat(RuntimeMcpCallScope.current()).isNull();
        verifyNoInteractions(json);
    }

    private ActionResult invoke(ActionAccessMode mode) {
        return executor.execute("scan", mode, Map.of("jobId", "untrusted"), context, CONFIG);
    }

    @Test void verifiesPinsThenLetsHostSupplyExactlyOneCommandAndObserveTheRealReceipt() throws Exception {
        var thread = Thread.currentThread();
        var sequence = new ArrayList<String>();
        var retained = new AtomicReference<BiFunction<String, Map<String, Object>, ActionResult>>();
        respond("{\"type\":\"progress\",\"progress\":0.5,\"message\":\"private\"}\n" + RESULT);
        var interceptor = new RuntimeMcpCallScope.Interceptor() {
            @Override public void verifyActionConfig(String id, JsonNode mcp) {
                assertThat(id).isEqualTo("scan");
                assertThat(mcp).isEqualTo(mapper.valueToTree(CONFIG).at("/execution/mcp"));
                sequence.add("pins");
            }

            @Override public ActionResult execute(String id, ActionAccessMode mode, Map<String, Object> params,
                ActionContext actual, BiFunction<String, Map<String, Object>, ActionResult> call) {
                assertThat(actual).isSameAs(context);
                assertThat(params).containsEntry("jobId", "untrusted");
                assertThatThrownBy(() -> invoke(mode)).isInstanceOf(IllegalStateException.class);
                sequence.add("execute");
                retained.set(call);
                var receipt = call.apply("command-1", Map.of("commandId", "command-1", "jobId", "bound"));
                assertThatThrownBy(() -> call.apply("duplicate", params)).isInstanceOf(IllegalStateException.class);
                assertThat(receipt.getData().toMap()).containsOnly(entry("receipt", 1));
                sequence.add("receipt");
                return receipt;
            }

            @Override public void progress(JsonNode frame) {
                assertThat(Thread.currentThread()).isSameAs(thread);
                assertThat(frame.path("progress").asDouble()).isEqualTo(0.5);
                assertThat(frame.size()).isEqualTo(2);
                sequence.add("tick");
            }
        };
        try (var scope = RuntimeMcpCallScope.open(interceptor)) {
            assertThatThrownBy(() -> RuntimeMcpCallScope.open(interceptor)).isInstanceOf(IllegalStateException.class);
            var another = new AtomicReference<RuntimeMcpCallScope>();
            Thread.startVirtualThread(() -> another.set(RuntimeMcpCallScope.current())).join();
            assertThat(another.get()).isNull();
            assertThat(invoke(ActionAccessMode.WRITE_ONLY).isSuccess()).isTrue();
        }
        assertThatThrownBy(() -> retained.get().apply("duplicate", Map.of())).isInstanceOf(IllegalStateException.class);
        assertThat(sequence).containsExactly("pins", "execute", "tick", "receipt");
        assertThat(sent.get().path("idempotencyKey").asText()).isEqualTo("command-1");
        assertThat(sent.get().at("/params/commandId").asText()).isEqualTo("command-1");
        assertThat(sent.get().at("/params/jobId").asText()).isEqualTo("bound");
        assertThat(calls.get()).isOne();
    }

    @Test void aPinMismatchOrMissingWriteKeyCannotDispatch() {
        var host = mock(RuntimeMcpCallScope.Interceptor.class);
        doThrow(new SecurityException()).when(host).verifyActionConfig(eq("scan"), any());
        assertThatThrownBy(() -> {
            try (var ignored = RuntimeMcpCallScope.open(host)) { invoke(ActionAccessMode.READ); }
        }).isInstanceOf(SecurityException.class);
        verify(host, never()).execute(any(), any(), any(), any(), any());
        try (var ignored = RuntimeMcpCallScope.open(null, frame -> {})) {
            assertThatThrownBy(() -> invoke(ActionAccessMode.WRITE_ONLY)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(calls.get()).isZero();
    }

    @Test void coalescesBurstsIgnoresInvalidOrLateTicksAndPreservesTheTerminalResult() {
        var frames = new StringBuilder("""
            {"type":"unknown","progress":99}
            {"type":"progress","progress":"99"}
            {"type":"progress","progress":1e999}
            {"type":"progress","progress":0.25,"total":0,"secret":"private"}
            {"type":"progress","progress":0.25,"total":1}
            {"type":"progress","progress":0.1}
            """);
        for (int i = 1; i <= 2500; i++) frames.append("{\"type\":\"progress\",\"progress\":").append(i).append("}\n");
        respond(frames + RESULT + "{\"type\":\"progress\",\"progress\":9999}\n");
        var ticks = new ArrayList<JsonNode>();
        try (var scope = RuntimeMcpCallScope.open(null, ticks::add)) {
            assertThat(invoke(ActionAccessMode.READ).isSuccess()).isTrue();
        }
        assertThat(sent.get().has("idempotencyKey")).isFalse();
        assertThat(ticks.size()).isBetween(2, 100);
        assertThat(ticks.getFirst().size()).isEqualTo(2);
        assertThat(ticks.getFirst().path("progress").asDouble()).isEqualTo(0.25);
        assertThat(ticks.getLast().path("progress").asDouble()).isEqualTo(2500);
        assertThat(ticks.stream().map(t -> t.get("progress").asDouble()).toList()).isSorted().doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"type\":\"progress\",\"progress\":1}\n",
        "{\"type\":\"error\",\"errorCode\":\"private\"}\n",
        "{\"type\":\"result\",\"result\":{\"success\":true}}",
        "{\"type\":\"result\",\"result\":{\"success\":true,\"success\":false}}\n",
        "{\"type\":\"result\",\"result\":{\"success\":false,\"errorCode\":\"MCP_TOOL_NOT_AVAILABLE\"}}\n",
        RESULT + RESULT, RESULT + "{\"type\":\"error\"}\n", "not-json\n"
    })
    void brokenOrAmbiguousWriteStreamIsUnknownAndNeverReplayed(String frames) {
        respond(frames);
        try (var scope = RuntimeMcpCallScope.open("command-2", frame -> {})) {
            var result = invoke(ActionAccessMode.WRITE_ONLY);
            assertThat(result.getErrorCode()).isEqualTo("MCP_EXECUTION_OUTCOME_UNKNOWN");
            assertThat(result.getMessage()).doesNotContain("private");
        }
        assertThat(calls.get()).isOne();
    }

    @Test void redirectCannotForwardTargetCredentialsAndAggregateBytesAreBounded() {
        response = exchange -> {
            exchange.getResponseHeaders().add("Location", origin + "/elsewhere");
            exchange.sendResponseHeaders(307, -1);
        };
        try (var ignored = RuntimeMcpCallScope.open("command-3", frame -> {})) {
            assertThat(invoke(ActionAccessMode.WRITE_ONLY).getErrorCode()).isEqualTo("MCP_EXECUTION_OUTCOME_UNKNOWN");
        }
        assertThat(calls.get()).isOne();
        respond("\n".repeat(RuntimeMcpStreamClient.MAX_RESPONSE_BYTES) + RESULT);
        try (var ignored = RuntimeMcpCallScope.open("command-4", frame -> {})) {
            assertThat(invoke(ActionAccessMode.WRITE_ONLY).getErrorCode()).isEqualTo("MCP_EXECUTION_OUTCOME_UNKNOWN");
        }
        assertThat(calls.get()).isEqualTo(2);
    }

    private CountDownLatch stallAfterTick() {
        var hold = new CountDownLatch(1);
        response = exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write("{\"type\":\"progress\",\"progress\":1}\n".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            try { hold.await(8, TimeUnit.SECONDS); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        };
        return hold;
    }

    @Test void interruptionAfterDispatchLeavesNoScopeOrRetry() throws Exception {
        var hold = stallAfterTick();
        var observed = new CountDownLatch(1);
        var result = new AtomicReference<ActionResult>();
        var cleaned = new AtomicReference<Boolean>();
        var caller = Thread.startVirtualThread(() -> {
            try (var ignored = RuntimeMcpCallScope.open("command-5", frame -> observed.countDown())) {
                result.set(invoke(ActionAccessMode.WRITE_ONLY));
            }
            cleaned.set(RuntimeMcpCallScope.current() == null && Thread.currentThread().isInterrupted());
        });
        try {
            assertThat(observed.await(3, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            assertThat(caller.join(Duration.ofSeconds(3))).isTrue();
            assertThat(result.get().getErrorCode()).isEqualTo("MCP_EXECUTION_OUTCOME_UNKNOWN");
            assertThat(cleaned.get()).isTrue();
            assertThat(calls.get()).isOne();
        } finally {
            hold.countDown();
        }
    }

    @Test void progressCannotExtendTheBodyDeadline() {
        var hold = stallAfterTick();
        var request = new OutboundHttpExecutionRequest(origin, HttpMethod.POST, Map.of(), "{}",
            RuntimeMcpStreamClient.CONNECT_TIMEOUT, Duration.ofSeconds(1));
        var client = new RuntimeMcpStreamClient(mapper);
        List<JsonNode> ticks = new ArrayList<>();
        long start = System.nanoTime();
        try {
            assertThatThrownBy(() -> client.execute(request, ticks::add)).isInstanceOf(IOException.class);
            assertThat(ticks).hasSize(1);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        } finally {
            hold.countDown();
        }
    }
}
