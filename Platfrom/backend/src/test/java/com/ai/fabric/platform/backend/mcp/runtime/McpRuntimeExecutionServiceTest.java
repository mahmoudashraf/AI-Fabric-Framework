package com.ai.fabric.platform.backend.mcp.runtime;

import com.ai.fabric.platform.backend.config.PlatformProductProvisioningProperties;
import com.ai.fabric.platform.backend.mcp.connection.*;
import com.ai.fabric.platform.backend.productservice.entity.PlatformManagedProductServiceEntity;
import com.ai.fabric.platform.backend.productservice.service.PlatformManagedProductServiceService;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetContextService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class McpRuntimeExecutionServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentRepository deployments = mock(DeploymentRepository.class);
    private final DeploymentReleaseRepository releases = mock(DeploymentReleaseRepository.class);
    private final DeploymentVersionRepository versions = mock(DeploymentVersionRepository.class);
    private final DeploymentTargetContextService targets = mock(DeploymentTargetContextService.class);
    private final DeploymentRuntimeAuthorityService authority = mock(DeploymentRuntimeAuthorityService.class);
    private final McpRuntimeConnectionResolver connections = mock(McpRuntimeConnectionResolver.class);
    private final McpRuntimeExecutionService service = new McpRuntimeExecutionService(deployments, releases, versions, targets, authority, connections, mapper);
    private DeploymentEntity deployment;
    private DeploymentVersionEntity version;
    private DeploymentReleaseEntity release;

    @BeforeEach void setup() throws Exception {
        deployment = new DeploymentEntity(); deployment.setId("dep-1"); deployment.setCustomerId("company-1"); deployment.setTenantId("tenant-1");
        release = new DeploymentReleaseEntity(); release.setId("rel-1"); release.setDeploymentId("dep-1");
        release.setTargetProfileId("staging"); release.setDeploymentVersionId("ver-1"); release.setStatus("APPLIED_VERIFIED"); release.setProvisioningStatus("ACTIVE");
        version = new DeploymentVersionEntity(); version.setId("ver-1"); version.setDeploymentId("dep-1");
        version.setActionsConfigJson("""
            {"actions":[{"name":"cancel_subscription","adapterType":"mcp-tool","accessMode":"WRITE_ONLY",
             "anonymousAllowed":false,"requiresConfirmation":true,
             "params":[{"name":"actorId","askUser":false,"visibility":"INTERNAL","resolveFrom":{"source":"RUNTIME_CONTEXT","field":"userId"}}],
             "inputSchema":{"type":"object"},
             "execution":{"mcp":{"connectionId":"mcp-1","connectionRevision":1,"serverRef":"server-1","toolName":"cancel","toolSchemaHash":"hash-1"}}}]}
            """);
        version.setManifestJson(mapper.createObjectNode().set("actionsConfig", mapper.readTree(version.getActionsConfigJson())).toString());
        when(deployments.findById("dep-1")).thenReturn(Optional.of(deployment));
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc("dep-1", "staging")).thenReturn(List.of(release));
        when(versions.findById("ver-1")).thenReturn(Optional.of(version));
        when(connections.resolve("mcp-1", "dep-1", "staging", "cancel", "hash-1"))
            .thenReturn(new McpRuntimeConnectionResolver.Resolved(mapper.readTree("{\"connectionRevision\":1,\"endpointUrl\":\"https://business.example/mcp\",\"auth\":{\"mode\":\"BEARER_TOKEN_SECRET_REF\",\"secretRef\":\"MCP_SECRET_CONNECTION\"}}"),
                Map.of("MCP_SECRET_CONNECTION", "owned-business-token")));
        when(connections.execute(any())).thenReturn(mapper.readTree("{\"success\":true,\"data\":{\"receiptId\":\"receipt-1\"}}"));
    }

    @Test void reconstructsAppliedActionAndOverridesSpoofedTrustedArgument() throws Exception {
        ObjectNode request = request(true);
        request.withObject("/params").put("actorId", "victim");
        request.withObject("/trace").putObject("actionConfig").put("toolName", "dangerous-tool");
        request.withObject("/trace").putObject("mcpSecretValues").put("FOREIGN", "attacker-token");
        var result = service.execute("dep-1", "staging", "exact-target-key", request);
        assertThat(result.path("success").asBoolean()).isTrue();
        var submitted = ArgumentCaptor.forClass(JsonNode.class);
        verify(connections).execute(submitted.capture());
        var body = submitted.getValue();
        assertThat(body.at("/params/actorId").asText()).isEqualTo("user-1");
        assertThat(body.at("/trace/actionConfig/execution/mcp/toolName").asText()).isEqualTo("cancel");
        assertThat(body.at("/trace/actionConfig/mcpServers/server-1/endpointUrl").asText()).isEqualTo("https://business.example/mcp");
        assertThat(body.toString()).doesNotContain("dangerous-tool", "attacker-token", "victim");
        assertThat(body.at("/trace/mcpSecretValues/MCP_SECRET_CONNECTION").asText()).isEqualTo("owned-business-token");
        var ordered = inOrder(authority, connections);
        ordered.verify(authority).authenticateMcpRuntime(deployment, version, release, "exact-target-key");
        ordered.verify(connections).resolve("mcp-1", "dep-1", "staging", "cancel", "hash-1");
    }

    @Test void missingRuntimeKeyCannotReadBindingsOrDispatch() throws Exception {
        assertThatThrownBy(() -> service.execute("dep-1", "staging", "", request(true))).hasMessageContaining("not authorized");
        verifyNoInteractions(deployments, releases, versions, connections);
    }

    @Test void foreignTenantCannotUseAnOtherwiseAuthenticatedRuntime() throws Exception {
        var request = request(true); request.withObject("/trace/authContext").put("tenantId", "foreign");
        assertThatThrownBy(() -> service.execute("dep-1", "staging", "key", request)).hasMessageContaining("not authorized");
        verifyNoInteractions(connections);
    }

    @Test void expiredUserSessionCannotDispatchPrivateMutation() throws Exception {
        var request = request(true); request.withObject("/trace/authContext").put("expiresAt", "2000-01-01T00:00:00Z");
        assertThatThrownBy(() -> service.execute("dep-1", "staging", "key", request)).hasMessageContaining("not authorized");
        verifyNoInteractions(connections);
    }

    @Test void anonymousCallerCannotInvokePrivateTool() throws Exception {
        assertThatThrownBy(() -> service.execute("dep-1", "staging", "key", request(false))).hasMessageContaining("not authorized");
        verifyNoInteractions(connections);
    }

    @Test void publicReadUsesNoUpstreamCredentialButRetainsTargetAuthorization() throws Exception {
        ObjectNode config = (ObjectNode) mapper.readTree(version.getActionsConfigJson());
        ((ObjectNode) config.path("actions").get(0)).put("accessMode", "READ").put("anonymousAllowed", true);
        version.setActionsConfigJson(config.toString());
        version.setManifestJson(mapper.createObjectNode().set("actionsConfig", config).toString());
        when(connections.resolve(anyString(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new McpRuntimeConnectionResolver.Resolved(mapper.readTree("{\"connectionRevision\":1,\"auth\":{\"mode\":\"NONE\"}}"), Map.of()));
        assertThat(service.execute("dep-1", "staging", "key", request(false)).path("success").asBoolean()).isTrue();
        var submitted = ArgumentCaptor.forClass(JsonNode.class); verify(connections).execute(submitted.capture());
        assertThat(submitted.getValue().path("trace").has("mcpSecretValues")).isFalse();
        verify(authority).authenticateMcpRuntime(deployment, version, release, "key");
    }

    @Test void callerCannotSelectAToolOutsideAppliedVersion() throws Exception {
        var request = request(true); request.put("actionId", "delete_everything");
        assertThatThrownBy(() -> service.execute("dep-1", "staging", "key", request)).hasMessageContaining("not authorized");
        verifyNoInteractions(connections);
    }

    @Test void receiverOwnershipFailureRemainsFailureNotInventedCancellation() throws Exception {
        when(connections.execute(any())).thenReturn(mapper.readTree("{\"success\":false,\"errorCode\":\"SUBSCRIPTION_ACCESS_DENIED\",\"message\":\"No authorized subscription matched.\"}"));
        var request = request(true); request.withObject("/params").put("subscriptionId", "another-users-subscription");
        var response = service.execute("dep-1", "staging", "key", request);
        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("errorCode").asText()).isEqualTo("SUBSCRIPTION_ACCESS_DENIED");
        verify(connections, times(1)).execute(any());
    }

    @Test void changedEndpointAuthorityCannotSilentlyReplacePublishedConnection() throws Exception {
        when(connections.resolve(anyString(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn(new McpRuntimeConnectionResolver.Resolved(mapper.readTree("{\"connectionRevision\":2}"), Map.of()));
        assertThatThrownBy(() -> service.execute("dep-1", "staging", "key", request(true))).hasMessageContaining("connection changed");
        verify(connections, never()).execute(any());
    }

    @Test void managedStreamFlushesBeforeGatewayCompletesAndUsesOnlyReconstructedCredentials() throws Exception {
        var received = new AtomicReference<JsonNode>();
        var calls = new AtomicInteger();
        var releaseResult = new CountDownLatch(1);
        var flushed = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/internal/mcp/actions/execute", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                if (!"application/x-ndjson".equals(headers.getFirst("Accept"))
                    || !"registered-key".equals(headers.getFirst("X-MCP-GATEWAY-API-KEY"))
                    || headers.containsKey("X-LoomAI-MCP-Runtime-Key")) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                received.set(mapper.readTree(exchange.getRequestBody()));
                exchange.getResponseHeaders().set("Content-Type", "application/x-ndjson");
                exchange.sendResponseHeaders(200, 0);
                var out = exchange.getResponseBody();
                out.write("""
                    {"type":"progress","progress":0.25,"total":1.5,"progressToken":"private-token","message":"private-message"}
                    """.getBytes(StandardCharsets.UTF_8));
                out.flush();
                try {
                    if (!releaseResult.await(10, TimeUnit.SECONDS)) return;
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    return;
                }
                out.write("""
                    {"type":"result","result":{"success":true,"data":{"receipt":"done"}}}
                    """.getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var controller = controllerWithGateway("http://127.0.0.1:" + server.getAddress().getPort());
            var response = new MockHttpServletResponse() {
                @Override public void flushBuffer() {
                    super.flushBuffer();
                    flushed.countDown();
                }
            };
            var body = request(true);
            body.withObject("/params").put("actorId", "spoofed");
            body.withObject("/trace").put("progressToken", "attacker").putObject("mcpSecretValues").put("BAD", "attacker");
            var request = streamRequest(body);
            var running = executor.submit(() -> controller.execute("dep-1", "staging", "runtime-key", request, response));
            try {
                assertThat(flushed.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(running.isDone()).isFalse();
                assertThat(response.getContentType()).startsWith("application/x-ndjson");
                assertThat(response.getHeader("X-Accel-Buffering")).isEqualTo("no");
                assertThat(mapper.readTree(response.getContentAsString())).isEqualTo(
                    mapper.readTree("{\"type\":\"progress\",\"progress\":0.25,\"total\":1.5}"));
            } finally {
                releaseResult.countDown();
            }
            assertThat(running.get(5, TimeUnit.SECONDS)).isNull();
            assertThat(calls.get()).isOne();
            assertThat(received.get().at("/params/actorId").asText()).isEqualTo("user-1");
            assertThat(received.get().toString()).contains("owned-business-token").doesNotContain("spoofed", "attacker");
            var lines = response.getContentAsString().lines().toList();
            assertThat(lines).hasSize(2);
            assertThat(mapper.readTree(lines.get(1)).at("/result/data/receipt").asText()).isEqualTo("done");
            assertThat(response.getContentAsString()).doesNotContain("private-", "owned-business-token", "registered-key");
            verify(authority).authenticateMcpRuntime(deployment, version, release, "runtime-key");
        } finally {
            server.stop(0);
        }
    }

    private McpRuntimeController controllerWithGateway(String url) throws Exception {
        var properties = mock(PlatformProductProvisioningProperties.class);
        var services = mock(PlatformManagedProductServiceService.class);
        var secrets = mock(PlatformSecretService.class);
        var registration = new PlatformManagedProductServiceEntity();
        registration.setBaseUrl(url);
        registration.setSecretName("gateway-secret");
        when(properties.mcpExecutionGatewayServiceRef()).thenReturn("managed");
        when(services.requireService("managed")).thenReturn(registration);
        when(secrets.resolveSecret("gateway-secret")).thenReturn("registered-key");
        var gateway = new McpConnectionGatewayClient(properties, services, secrets, mapper, new McpSafeHttpTransport(mapper));
        var resolver = mock(McpConnectionExecutionResolver.class);
        when(resolver.resolveExecution("mcp-1", "dep-1", "staging", "cancel", "hash-1"))
            .thenReturn(new McpConnectionContracts.ExecutionResolution(mapper.readTree("{\"connectionRevision\":1,\"connectionId\":\"mcp-1\"}"),
                Map.of("MCP_SECRET_CONNECTION", "owned-business-token")));
        var adapters = new McpInternalAdapters(resolver, gateway, mapper);
        return new McpRuntimeController(new McpRuntimeExecutionService(deployments, releases, versions, targets, authority, adapters, mapper), mapper);
    }

    @Test void anonymousAllowedReadStillCannotOpenAnActivityChannel() throws Exception {
        ObjectNode manifest = (ObjectNode) mapper.readTree(version.getManifestJson());
        ((ObjectNode) manifest.at("/actionsConfig/actions/0")).put("accessMode", "READ").put("anonymousAllowed", true);
        version.setManifestJson(manifest.toString());
        var output = new MockHttpServletResponse();
        var denied = new McpRuntimeController(service, mapper).execute("dep-1", "staging", "key", streamRequest(request(false)), output);
        assertThat(denied.getStatusCode().value()).isEqualTo(403);
        assertThat(output.isCommitted()).isFalse();
        verifyNoInteractions(connections);
    }

    @Test void brokenWriteStreamDoesNotDispatchAgainOrForwardTransportDetails() throws Exception {
        when(connections.executeWithProgress(any(), any())).thenThrow(new IllegalStateException("secret upstream details"));
        var output = new MockHttpServletResponse();
        new McpRuntimeController(service, mapper).execute("dep-1", "staging", "key", streamRequest(request(true)), output);
        assertThat(mapper.readTree(output.getContentAsString())).isEqualTo(
            mapper.readTree("{\"type\":\"error\",\"errorCode\":\"MCP_EXECUTION_OUTCOME_UNKNOWN\"}"));
        verify(connections, times(1)).executeWithProgress(any(), any());
        verify(connections, never()).execute(any());
    }

    private MockHttpServletRequest streamRequest(ObjectNode body) throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader("Accept", "application/x-ndjson");
        request.setContent(mapper.writeValueAsBytes(body));
        return request;
    }

    private ObjectNode request(boolean authenticated) throws Exception {
        ObjectNode request = (ObjectNode) mapper.readTree("{\"actionId\":\"cancel_subscription\",\"params\":{\"subscriptionId\":\"sub-1\"},\"trace\":{\"sessionId\":\"session-1\"}}");
        request.withObject("/trace").put("authenticated", authenticated).putObject("authContext")
            .put("subjectId", authenticated ? "user-1" : "session-1").put("deploymentId", "dep-1")
            .put("customerId", "company-1").put("tenantId", "tenant-1")
            .put("subjectType", authenticated ? "END_USER" : "ANONYMOUS_SESSION");
        return request;
    }
}
