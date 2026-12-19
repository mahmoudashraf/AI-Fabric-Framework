package com.ai.fabric.runtime.mcp;

import ai.fabric.execution.context.*;
import ai.fabric.http.OutboundHttpExecutionRequest;
import ai.fabric.http.OutboundHttpExecutionResponse;
import ai.fabric.http.OutboundHttpExecutor;
import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.action.ActionResult;
import ai.fabric.intent.orchestration.OrchestrationContext;
import ai.fabric.intent.orchestration.pipeline.PipelineContext;
import ai.fabric.intent.orchestration.request.ConversationPersistencePolicy;
import ai.fabric.intent.orchestration.request.OrchestrationRequest;
import ai.fabric.intent.orchestration.request.OrchestrationRequestPurpose;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class RuntimeMcpActivityTest {
    private static final String EVENTS = "/api/operation-activity/v1/requests/request-1/events";
    private static final String KEY = "X-AIFABRIC-RUNTIME-API-KEY";
    private static final String AUTH = "X-AIFABRIC-RUNTIME-AUTHORIZATION";
    private static final Map<String, Object> CONFIG = Map.of("execution", Map.of("mcp", Map.of("connectionId", "owned")));
    private final OutboundHttpExecutor json = mock(OutboundHttpExecutor.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final RuntimeAuthContext owner = RuntimeAuthContext.builder()
        .subjectId("user-1").subjectType(RuntimeAuthSubjectType.END_USER).sessionId("session-1")
        .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
        .deploymentId("dep-1").customerId("customer").tenantId("tenant").issuer("registered")
        .audiences(List.of("application")).grantedScopes(List.of("chat:query", "operation-activity:read"))
        .expiresAt(Instant.now().plusSeconds(120)).build();
    private RuntimePrivateAssertionService assertions;
    private RuntimeMcpActivity activity;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        var properties = new RuntimeAuthProperties();
        var ingress = properties.getIngress();
        ingress.getPrivateAssertions().setSigningKey("test-signing-key");
        ingress.getTrustedBackend().setApiKeyValue("test-backend");
        ingress.setAcceptedAudiences(List.of("application", "another-app"));
        ingress.setAcceptedIssuers(List.of("registered", "another-issuer"));
        var target = properties.getPublicTokens().getDefaults();
        target.setCustomerId("customer");
        target.setTenantId("tenant");
        target.setDeploymentId("dep-1");
        assertions = new RuntimePrivateAssertionService(properties);
        activity = new RuntimeMcpActivity(new RuntimeRequestAuthResolver(properties), properties, "dep-1", "staging");
        mvc = MockMvcBuilders.standaloneSetup(new RuntimeMcpActivityController(activity)).build();
    }

    @Test void authorizedGetSeesTickWhilePlatformStillHoldsResultAndNoProgressBecomesEvidence() throws Exception {
        var flushed = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var requestBody = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/mcp/runtime/dep-1/staging/actions/execute", exchange -> {
            try (exchange) {
                if (!"POST".equals(exchange.getRequestMethod())
                    || !"application/x-ndjson".equals(exchange.getRequestHeaders().getFirst("Accept"))
                    || !"target-key".equals(exchange.getRequestHeaders().getFirst("X-LoomAI-MCP-Runtime-Key"))) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson;charset=UTF-8");
                exchange.sendResponseHeaders(200, 0);
                var out = exchange.getResponseBody();
                out.write("""
                    {"type":"progress","progress":0.25,"total":3.5,"message":"secret","progressToken":"private"}
                    """.getBytes(StandardCharsets.UTF_8));
                out.flush();
                flushed.countDown();
                try {
                    if (!finish.await(10, TimeUnit.SECONDS)) return;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
                out.write("""
                    {"type":"result","result":{"success":true,"data":{"receipt":"done"}}}
                    """.getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var executor = new RuntimeManagedMcpExecutor(json, mapper, "http://127.0.0.1:" + server.getAddress().getPort(),
                "target-key", "dep-1", "staging");
            var result = pool.submit(() -> execute(post(owner), executor, context(owner)));
            try {
                assertThat(flushed.await(5, TimeUnit.SECONDS)).isTrue();
                var response = read(owner.toBuilder().expiresAt(Instant.now().plusSeconds(90)).build(), 0, 2000);
                assertThat(response.getStatus()).isEqualTo(200);
                assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
                var text = response.getContentAsString();
                assertThat(text).doesNotContain("private", "secret", "progressToken", "params", "subjectId", "target-key");
                var tick = mapper.readTree(text).at("/events/0");
                assertThat(tick.path("progress").asDouble()).isEqualTo(0.25);
                assertThat(tick.path("total").asDouble()).isEqualTo(3.5);
                assertThat(tick.path("invocationId").asText()).isNotBlank().isNotEqualTo("request-1");
                assertThat(tick.has("serverTime")).isTrue();
                assertThat(tick.path("cursor").asLong()).isEqualTo(1);
                assertThat(mapper.readTree(read(owner, 1, 0).getContentAsString()).path("events").size()).isZero();
                assertThat(result.isDone()).isFalse();
                assertThat(read(owner.toBuilder().subjectId("other").build(), 0, 0).getStatus()).isEqualTo(404);
                assertThat(requestBody.get()).contains("framework-request").doesNotContain("request-1", "test-backend");
            } finally {
                finish.countDown();
            }
            ActionResult receipt = result.get(5, TimeUnit.SECONDS);
            assertThat(receipt.isSuccess()).isTrue();
            assertThat(receipt.getData().toMap()).containsOnly(entry("receipt", "done"));
            assertThat(read(owner, 0, 0).getStatus()).isEqualTo(404);
            verifyNoInteractions(json);
        } finally {
            server.stop(0);
        }
    }

    @Test void feedAuthenticatesPrivateBackendAndIsolatesConcurrentOwnersSharingAnId() throws Exception {
        var other = owner.toBuilder().subjectId("user-2").build();
        var first = post(owner);
        var second = post(other);
        activity.preHandle(first, null, this);
        activity.preHandle(second, null, this);
        try {
            assertThatThrownBy(() -> activity.preHandle(post(owner), null, this))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(409));
            assertThat(mvc.perform(get(EVENTS)).andReturn().getResponse().getStatus()).isEqualTo(401);
            assertThat(mvc.perform(get(EVENTS).header(AUTH, bearer(owner))).andReturn().getResponse().getStatus()).isEqualTo(401);
            assertThat(read(owner.toBuilder().grantedScopes(List.of("chat:query")).build(), 0, 0).getStatus()).isEqualTo(403);
            assertThat(read(owner.toBuilder().tenantId("foreign").build(), 0, 0).getStatus()).isEqualTo(401);
            assertThat(read(owner.toBuilder().deploymentId("foreign").build(), 0, 0).getStatus()).isEqualTo(401);
            assertThat(read(owner.toBuilder().issuer("another-issuer").build(), 0, 0).getStatus()).isEqualTo(404);
            assertThat(read(owner.toBuilder().audiences(List.of("another-app")).build(), 0, 0).getStatus()).isEqualTo(404);
            assertThat(read(owner.toBuilder().sessionId("another-session").build(), 0, 0).getStatus()).isEqualTo(404);
            assertThat(read(owner.toBuilder().authMode(RuntimeAuthMode.PLATFORM_PROXY_SESSION)
                .callerType(RuntimeAuthCallerType.PLATFORM_PROXY).build(), 0, 0).getStatus()).isEqualTo(403);
            assertThat(read(owner.toBuilder().subjectId("session-1").subjectType(RuntimeAuthSubjectType.ANONYMOUS_SESSION)
                .build(), 0, 0).getStatus()).isEqualTo(403);
            assertThat(read(owner, 0, 10001).getStatus()).isEqualTo(400);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(first));
            var call = RuntimeMcpActivity.begin("tool", context(owner));
            try (call) {
                for (int i = 1; i <= 300; ++i) call.accept(mapper.createObjectNode().put("progress", i));
                assertThat(mapper.readTree(read(owner, 0, 0).getContentAsString()).path("events").size()).isEqualTo(16);
                assertThat(mapper.readTree(read(other, 0, 0).getContentAsString()).path("events").size()).isZero();
            }
            call.accept(mapper.createObjectNode().put("progress", 301));
            assertThat(mapper.readTree(read(owner, 0, 0).getContentAsString()).path("events").size()).isZero();
        } finally {
            RequestContextHolder.resetRequestAttributes();
            activity.afterCompletion(first, null, this, null);
            activity.afterCompletion(second, null, this, null);
        }
    }

    @Test void taskGrantsStayBoundToTheAdmittedTaskAndOriginalObserver() throws Exception {
        var service = owner.toBuilder().grantedScopes(List.of("task:SCAN:execute", "operation-activity:read")).build();
        var post = post(service);
        post.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("taskCode", "SCAN"));
        var trusted = new TrustedExecutionContext(new ExecutionPrincipal(service.getSubjectId(), ExecutionPrincipalType.SERVICE),
            new ExecutionSubjectRef("managed-task", "SCAN"), ExecutionSource.APPLICATION, "tenant", "dep-1",
            Set.of("action:tool"), null, Instant.now(), new ExecutionCallerIdentity(service.getSubjectType().name(),
                service.getAuthMode().name(), service.getCallerType().name(), service.getSessionId(), service.getCustomerId(),
                service.getIssuer(), service.getAudiences(), service.getExpiresAt()));
        var orchestration = OrchestrationContext.builder().userId("SCAN").build();
        var pipeline = PipelineContext.from(new OrchestrationRequest("execute", orchestration, trusted,
            ConversationPersistencePolicy.NEVER, null, null, null, OrchestrationRequestPurpose.SPECIALIST));
        var action = new ActionContext(orchestration, pipeline);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(post));
        try {
            activity.preHandle(post, null, this);
            try (var call = RuntimeMcpActivity.begin("tool", action)) {
                call.accept(mapper.createObjectNode().put("progress", 1));
                assertThat(read(service, 0, 0).getStatus()).isEqualTo(200);
                assertThat(read(owner, 0, 0).getStatus()).isEqualTo(404);
            }
            post.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("taskCode", "OTHER"));
            assertThatThrownBy(() -> RuntimeMcpActivity.begin("tool", action)).isInstanceOf(SecurityException.class);
        } finally {
            activity.afterCompletion(post, null, this, null);
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test void mismatchIsDeniedBeforeDispatchAndArgumentsCannotEnableProgress() throws Exception {
        var executor = new RuntimeManagedMcpExecutor(json, mapper, "http://127.0.0.1:1", "target-key", "dep-1", "staging");
        var wrong = context(owner.toBuilder().subjectId("other").build());
        assertThat(execute(post(owner), executor, wrong).getErrorCode()).isEqualTo("MCP_ACCESS_DENIED");
        verifyNoInteractions(json);
        var ordinary = post(owner);
        ordinary.removeHeader("X-LoomAI-MCP-Progress");
        when(json.execute(any())).thenReturn(new OutboundHttpExecutionResponse(200, "{\"success\":true}", Map.of()));
        assertThat(execute(ordinary, executor, context(owner)).isSuccess()).isTrue();
        var outbound = ArgumentCaptor.forClass(OutboundHttpExecutionRequest.class);
        verify(json).execute(outbound.capture());
        assertThat(outbound.getValue().headers()).doesNotContainKey("Accept");
        assertThat(mapper.readTree(outbound.getValue().body()).path("idempotencyKey").asText())
            .isNotBlank().isNotEqualTo("forged-key");
    }

    private ActionResult execute(MockHttpServletRequest request, RuntimeManagedMcpExecutor executor, ActionContext context) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            activity.preHandle(request, null, this);
            return executor.execute("tool", ActionAccessMode.WRITE_ONLY,
                Map.of("progress", true, "idempotencyKey", "forged-key"), context, CONFIG);
        } finally {
            activity.afterCompletion(request, null, this, null);
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private MockHttpServletRequest post(RuntimeAuthContext subject) {
        var request = new MockHttpServletRequest("POST", "/api/chat/me/query-once");
        request.addHeader(KEY, "test-backend");
        request.addHeader(AUTH, bearer(subject));
        request.addHeader("X-Request-ID", "request-1");
        request.addHeader("X-LoomAI-MCP-Progress", "true");
        return request;
    }

    private MockHttpServletResponse read(RuntimeAuthContext subject, long after, long wait) throws Exception {
        return mvc.perform(get(EVENTS).header(KEY, "test-backend").header(AUTH, bearer(subject))
            .param("after", Long.toString(after)).param("waitMs", Long.toString(wait))).andReturn().getResponse();
    }

    private String bearer(RuntimeAuthContext subject) { return "Bearer " + assertions.issueAssertion(subject); }

    private ActionContext context(RuntimeAuthContext subject) {
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("deploymentId", subject.getDeploymentId());
        metadata.put("tenantId", subject.getTenantId());
        metadata.put("customerId", subject.getCustomerId());
        metadata.put("subjectType", subject.getSubjectType().name());
        metadata.put("authMode", subject.getAuthMode().name());
        metadata.put("callerType", subject.getCallerType().name());
        metadata.put("grantedScopes", subject.getGrantedScopes().reversed());
        metadata.put("authIssuer", subject.getIssuer());
        metadata.put("authAudiences", subject.getAudiences());
        metadata.put("authExpiresAt", subject.getExpiresAt().toString());
        return new ActionContext(OrchestrationContext.builder().requestId("framework-request")
            .userId(subject.getSubjectId()).sessionId(subject.getSessionId()).metadata(metadata).build(), null);
    }
}
