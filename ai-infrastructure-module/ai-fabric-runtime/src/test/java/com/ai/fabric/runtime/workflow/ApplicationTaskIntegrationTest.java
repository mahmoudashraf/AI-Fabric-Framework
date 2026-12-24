package com.ai.fabric.runtime.workflow;

import ai.fabric.core.AICoreService;
import ai.fabric.dto.AIGenerationResponse;
import ai.fabric.execution.state.DurableExecutionRepository;
import ai.fabric.intent.action.*;
import ai.fabric.intent.action.connector.*;
import ai.fabric.http.OutboundHttpExecutionResponse;
import com.ai.infrastructure.connector.rest.api.ActionExecuteRequestDto;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfig;
import com.ai.infrastructure.connector.rest.service.RestActionExecutionService;
import com.ai.infrastructure.connector.rest.template.TemplateEngine;
import java.net.http.*;
import ai.fabric.intent.orchestration.workflow.WorkflowModelCallScope;
import com.ai.fabric.budget.*;
import com.ai.fabric.budget.openai.ReviewedOpenAiRateCard;
import com.ai.fabric.runtime.AIFabricRuntimeApplication;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.budget.*;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import static com.ai.fabric.runtime.RuntimePrivateAssertionTestSupport.addPrivateRuntimeHeaders;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = AIFabricRuntimeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    args = "--spring.config.import=classpath:test-runtime-entity-config.yml", properties = {
        "server.address=127.0.0.1", "spring.jpa.hibernate.ddl-auto=update", "OPENAI_ENABLED=false", "loomai.provider-budget.enabled=false",
        "loomai.runtime.release-id=release-test", "LOOMAI_CONVERSATION_CONTROL_ENABLED=true",
        "ai.execution.async.repository=JDBC", "ai.execution.manifests.enabled=true",
        "ai.execution.capabilities.allowed-actions=read_catalogue,save",
        "ACTIONS_CONNECTOR_BASE_URL=https://connector.example", "ACTIONS_CONNECTOR_API_KEY=connector-integration-test-credentials-only",
        "AI_FABRIC_RUNTIME_AUTHZ_MODE=ALLOW_VERIFIED", "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY=runtime-application-test-key",
        "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY=runtime-application-test-signing-key",
        "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS=backend-test", "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES=dep-test",
        "ai.execution.async.encryption-secret=goal-host-test-encryption-secret-at-least-32-characters",
        "ai.execution.async.fingerprint-secret=goal-host-test-fingerprint-secret-at-least-32-characters",
        "ai.execution.async.recovery-interval=PT0.1S",
        "loomai.conversation-handover.callback-signing-secret=goal-host-conversation-owner-secret-at-least-32-characters",
        "loomai.conversation-handover.encryption-secret=goal-host-conversation-encryption-secret-at-least-32-characters",
        "logging.level.ai.fabric=WARN"
    })
@Import(ApplicationTaskIntegrationTest.Offline.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ApplicationTaskIntegrationTest {
    @TempDir static Path directory;
    String conversation = "supplier-" + UUID.randomUUID();
    @LocalServerPort int port;
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    @Autowired WorkflowAssistanceBundle bundle;
    @Autowired WorkflowAssistanceStatus health;
    @Autowired RuntimeAuthProperties properties;
    @Autowired RuntimeBudgetBindingService funded;
    @Autowired DurableExecutionRepository jobs;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.web.context.WebApplicationContext web;
    @MockitoSpyBean AICoreService core;
    static final ObjectMapper MAPPER = new ObjectMapper();
    static final AtomicInteger reads = new AtomicInteger();
    static final List<String> effects = new java.util.concurrent.CopyOnWriteArrayList<>();
    static volatile boolean loseResponse;
    static volatile boolean receiptMissing;
    static final String TEST_KEY = "connector-integration-test-credentials-only";

    @DynamicPropertySource static void published(DynamicPropertyRegistry properties) throws Exception {
        var bytes = new ClassPathResource("application-task-writes.json").getContentAsByteArray();
        String hash = WorkflowAssistanceBundleTest.hash(bytes);
        properties.add("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64", () -> Base64.getEncoder().encodeToString(bytes));
        properties.add("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH", () -> hash);
        // Optional disposable loopback PostgreSQL qualification. Never take a deployment URL from the environment.
        String port = System.getenv("LOOMAI_BACKGROUND_TEST_POSTGRES_PORT");
        if (port == null) {
            properties.add("spring.datasource.url", () -> "jdbc:h2:file:" + directory.resolve("brain") + ";MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE");
        } else {
            int localPort = Integer.parseInt(port);
            properties.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:" + localPort + "/loomai_background_test");
            properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
            properties.add("spring.datasource.username", () -> "tasktest");
            properties.add("spring.datasource.password", () -> Objects.requireNonNull(System.getenv("LOOMAI_BACKGROUND_TEST_PASSWORD")));
        }
    }

    private JsonNode request(String owner, String path, String key, Object body, int statusCode) throws Exception {
        var scopes = new ArrayList<>(bundle.select("CATALOGUE_REVIEW", null).requiredScopes());
        scopes.addAll(List.of("chat:query", "chat:messages", "chat:conversations"));
        if ("no-write".equals(owner)) scopes.remove("workflow:write");
        var auth = RuntimeAuthContext.builder().subjectId(owner).sessionId("session-" + owner)
            .subjectType(RuntimeAuthSubjectType.END_USER).authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED)
            .callerType(RuntimeAuthCallerType.TRUSTED_BACKEND).tenantId("tenant-test").customerId("customer-test").deploymentId("dep-test")
            .issuer("backend-test").audiences(List.of("dep-test")).expiresAt(Instant.now().plusSeconds(180)).grantedScopes(scopes).build();
        var headers = new org.springframework.mock.web.MockHttpServletRequest();
        addPrivateRuntimeHeaders(headers, properties, auth);
        String route = "/api/chat/me/conversations/" + conversation + path;
        var request = HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + route)).timeout(Duration.ofSeconds(15));
        if (key != null) request.header("Idempotency-Key", key);
        if (path.isEmpty()) request.DELETE();
        else if (body != null) request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(MAPPER.writeValueAsBytes(body)));
        headers.getHeaderNames().asIterator().forEachRemaining(name -> request.header(name, headers.getHeader(name)));
        var response = CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as("Private conversation %s", path).isEqualTo(statusCode);
        return MAPPER.readTree(response.body());
    }

    @Test void oneBrainOneDatabaseAcrossAdmissionSchedulerReadReplayAndFinalAnswer() throws Exception {
        var profile = bundle.select("CATALOGUE_REVIEW", null);
        bundle.registered(profile, web.getBean(ai.fabric.execution.specialist.SpecialistRegistry.class));
        assertThat(web.getBean(AIActionConnectorProperties.class).getApiKey().getValue()).isEqualTo(TEST_KEY);
        assertThat(web.getBean(RuntimeConfiguredWorkflowDispatcher.class).writeChannelReady(profile)).isTrue();
        assertThat(health.status()).containsEntry("ready", true).containsEntry("checkpointStore", "BRAIN_CHAT_DATABASE");
        assertThat(web.getBeansOfType(DataSource.class)).hasSize(1);
        long before = funded.readCurrent().chatAttempts();
        var calls = new AtomicInteger();
        doAnswer(call -> {
            WorkflowModelCallScope.beforeModelCall();
            return AIGenerationResponse.builder().content(calls.getAndIncrement() == 0
                ? "{\"type\":\"ACTION\",\"action\":\"read_catalogue\",\"parameters\":{}}"
                : "{\"type\":\"COMPLETE\",\"message\":\"Three items are available.\"}").build();
        }).when(core).generateContent(any(), any());
        var message = Map.of("applicationTask", "CATALOGUE_REVIEW", "query", "How many items are available?");
        var accepted = request("alice", "/messages", "review-one", message, 202);
        String id = accepted.path("workId").asText();
        assertThat(id).isNotBlank();
        assertThat(request("alice", "/messages", "review-one", message, 202).path("workId").asText()).isEqualTo(id);
        String path = "/work/" + id;
        request("bob", path, null, null, 404);
        long until = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        while (System.nanoTime() < until && jdbc.queryForObject(
            "SELECT COUNT(*) FROM ai_conversation_message WHERE participant_role='AI' AND conversation_id=?", Integer.class, conversation) == 0) Thread.sleep(50);
        var view = request("alice", path, null, null, 200).path("goal");
        assertThat(view.path("state").asText()).as("%s", view).isEqualTo("COMPLETE");
        assertThat(view.path("answer").asText()).isEqualTo("Three items are available.");
        assertThat(view.has("providerDiagnostics")).isFalse();
        var saved = jobs.findById(id).orElseThrow();
        assertThat(saved.protectedRequest()).doesNotContain("How many items");
        assertThat(saved.protectedWorkflowCheckpoint()).isNotBlank().doesNotContain("Three items");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_conversation_message WHERE conversation_id=?", Integer.class, conversation)).isEqualTo(2);
        assertThat(funded.readCurrent().chatAttempts()).isEqualTo(before + 1);
        assertThat(calls).hasValue(2);
        assertThat(reads).hasValue(1);
        request("alice", "", "erase-one", null, 204);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_conversation_message WHERE conversation_id=?", Integer.class, conversation)).isZero();
        assertThat(jobs.findById(id).orElseThrow().protectedWorkflowCheckpoint()).isNull();
        assertThat(funded.readCurrent().chatAttempts()).isEqualTo(before + 1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = { false, true })
    void protectedWriteAndReadOnlyReconciliation(boolean lose) throws Exception {
        effects.clear();
        loseResponse = lose;
        receiptMissing = lose;
        var calls = new AtomicInteger();
        doAnswer(call -> {
            WorkflowModelCallScope.beforeModelCall();
            String reply = calls.getAndIncrement() == 0
                ? "{\"type\":\"ACTION\",\"action\":\"save\",\"parameters\":{}}"
                : "{\"type\":\"COMPLETE\",\"message\":\"Selection saved.\"}";
            return AIGenerationResponse.builder().content(reply).build();
        }).when(core).generateContent(any(), any());
        var message = Map.of("applicationTask", "CATALOGUE_REVIEW", "query", "Save the approved selection.");
        request("no-write", "/messages", "denied", message, 403);
        assertThat(effects).isEmpty();
        String id = request("alice", "/messages", "save-one", message, 202).path("workId").asText();
        String path = "/work/" + id;
        if (lose) {
            awaitState(id, "PAUSED");
            assertThat(effects).hasSize(1);
            request("alice", path + "/control", "check", Map.of("command","RESUME","requestRevision",1),200);
            awaitState(id, "PAUSED");
            assertThat(effects).hasSize(2);
            assertThat(calls).hasValue(1);
            receiptMissing = false;
            request("alice", path + "/control", "recheck", Map.of("command","RESUME","requestRevision",2),200);
        }
        awaitState(id, "SUCCEEDED");
        var response = request("alice", path, null, null, 200);
        assertThat(response.at("/goal/answer").asText()).isEqualTo("Selection saved.");
        assertThat(effects).hasSize(lose ? 3 : 1);
        assertThat(effects.getFirst()).startsWith("POST:wf_");
        for (var lookup : effects.subList(1, effects.size())) assertThat(lookup).isEqualTo("HEAD:" + effects.getFirst().substring(5));
        assertThat(calls).hasValue(2);
        assertThat(jobs.findById(id).orElseThrow().protectedWorkflowCheckpoint()).doesNotContain("receipt-42",TEST_KEY);
    }

    @Test void clarificationResumesTheOriginalCheckpointOnceAndOnlyForItsOwner() throws Exception {
        long before = funded.readCurrent().chatAttempts();
        var calls = new AtomicInteger();
        doAnswer(call -> {
            WorkflowModelCallScope.beforeModelCall();
            if (calls.incrementAndGet() == 1) return AIGenerationResponse.builder()
                .content("{\"type\":\"NEEDS_INPUT\",\"questions\":[\"Which catalogue?\"]}").build();
            ai.fabric.dto.AIGenerationRequest generation = call.getArgument(0);
            assertThat(MAPPER.readTree(generation.getPrompt()).at("/directiveContext/query").asText()).isEqualTo("Office.");
            return AIGenerationResponse.builder().content("{\"type\":\"COMPLETE\",\"message\":\"Office selected.\"}").build();
        }).when(core).generateContent(any(), any());
        var message = Map.of("applicationTask", "CATALOGUE_REVIEW", "query", "Review my selection.");
        String id = request("alice", "/messages", "review-two", message, 202).path("workId").asText();
        String path = "/work/" + id;
        awaitState(id, "PAUSED");
        var paused = request("alice", path, null, null, 200).path("goal");
        assertThat(paused.path("state").asText()).isEqualTo("WAITING_FOR_INPUT");
        assertThat(paused.path("requestRevision").asLong()).isEqualTo(1);
        var command = Map.of("command", "RESUME", "requestRevision", 1, "directive", Map.of("query", "Office."));
        request("bob", path + "/control", "wrong-owner", command, 404);
        request("alice", path + "/control", "clarification", command, 200);
        request("alice", path + "/control", "clarification", command, 200);
        request("alice", path + "/control", "stale", Map.of("command", "CANCEL", "requestRevision", 1), 409);
        awaitState(id, "SUCCEEDED");
        var result = request("alice", path, null, null, 200).path("goal");
        assertThat(result.path("answer").asText()).isEqualTo("Office selected.");
        assertThat(result.path("requestRevision").asLong()).isEqualTo(2);
        assertThat(calls).hasValue(2);
        assertThat(funded.readCurrent().chatAttempts()).isEqualTo(before + 1);
    }

    @Test void aCancelledTaskCannotRunAgainOrChangeAuthority() throws Exception {
        doAnswer(call -> {
            WorkflowModelCallScope.beforeModelCall();
            return AIGenerationResponse.builder().content("{\"type\":\"NEEDS_INPUT\",\"questions\":[\"Which items?\"]}").build();
        }).when(core).generateContent(any(), any());
        var message = Map.of("applicationTask", "CATALOGUE_REVIEW", "query", "Check the supplier.");
        String id = request("alice", "/messages", "37cc4afb-eb1c-435f-ae5f-6694a8d33c28", message, 202).path("workId").asText();
        String path = "/work/" + id + "/control";
        awaitState(id, "PAUSED");
        request("alice", path, "widen", Map.of("command", "RESUME", "requestRevision", 1,
            "directive", Map.of("sourceIds", List.of("other"))), 400);
        request("alice", path, "cancel", Map.of("command", "CANCEL", "requestRevision", 1), 200);
        awaitState(id, "CANCELLED");
        request("alice", path, "resume", Map.of("command", "RESUME", "requestRevision", 2), 409);
    }

    private void awaitState(String id, String expected) throws Exception {
        long until = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (System.nanoTime() < until && !jobs.findById(id).orElseThrow().status().name().equals(expected)) Thread.sleep(25);
        assertThat(jobs.findById(id).orElseThrow().status().name()).isEqualTo(expected);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Offline {
        @Bean RuntimeBudgetBindingService applicationBudget(DataSource source) {
            var scope = new ProviderBudgetLedger.Scope("customer-test", "dep-test", "target-test", "staging",
                ReviewedOpenAiRateCard.credentialIdentity("offline-model-not-a-real-provider-key"), ReviewedOpenAiRateCard.REFERENCE);
            var service = new RuntimeBudgetBindingService(new RuntimeBudgetConfiguration(true, scope, "tenant-test"),
                new JdbcProviderBudgetLedger(source), source, Clock.systemUTC());
            var approval = new ProviderBudgetLedger.Approval("application-budget", scope,
                new ProviderBudgetLedger.Limits(10, 1000000, 2000000000L), Instant.now().plusSeconds(3600));
            var receipt = service.initialize(new RuntimeBudgetAllocation(approval, RuntimeBudgetAllocation.fingerprint(approval)));
            service.activate(new RuntimeBudgetBindingService.Activation(receipt.approvalId(), receipt.storeUuid(), receipt.runtimeFingerprint()));
            return service;
        }
        @Bean RuntimeBudgetTurnScopes applicationScopes(RuntimeBudgetBindingService budgets) { return new RuntimeBudgetTurnScopes(budgets); }
        @Bean @org.springframework.context.annotation.Primary
        AIActionConnectorProperties channel() {
            var settings = new AIActionConnectorProperties();
            settings.setBaseUrl("https://connector.example");
            settings.getApiKey().setValue(TEST_KEY);
            settings.setMaxAttempts(5);
            return settings;
        }
        @Bean @org.springframework.context.annotation.Primary
        ActionConnectorExecutor protectedConnector(AIActionConnectorProperties settings) throws Exception {
            var config = new RestRoutingConfig();
            config.getConnector().getInboundAuth().getApiKey().setEnabled(true);
            config.getConnector().getInboundAuth().getApiKey().setValue(TEST_KEY);
            var route = new RestRoutingConfig.ActionRoute();
            route.setUrl("https://supplier.example/save");
            route.setWorkflowReceiver(route.getUrl());
            route.setIdempotencyHeader("Idempotency-Key");
            config.getActions().put("save",route);
            var service = new RestActionExecutionService(config,new TemplateEngine(),MAPPER,null,null);
            var http = mock(HttpClient.class);
            doAnswer(invocation -> {
                HttpRequest outbound = invocation.getArgument(0);
                var key = outbound.headers().firstValue("Idempotency-Key").orElseThrow();
                effects.add(outbound.method() + ":" + key);
                assertThat(outbound.toString()).doesNotContain(TEST_KEY);
                if (loseResponse && "POST".equals(outbound.method())) throw new java.io.IOException("Simulated lost response after commit");
                HttpResponse<?> response = mock(HttpResponse.class);
                when(response.statusCode()).thenReturn(receiptMissing ? 404 : 200);
                when(response.headers()).thenReturn(HttpHeaders.of(Map.of("LoomAI-Operation", List.of(key),
                    "LoomAI-Receipt", List.of("receipt-42")), (a,b) -> true));
                return response;
            }).when(http).send(any(),any());
            org.springframework.test.util.ReflectionTestUtils.setField(service, "httpClient", http);
            return new ActionConnectorExecutor(settings, outbound -> {
                try {
                    var input = MAPPER.readValue(outbound.body(),ActionExecuteRequestDto.class);
                    var result = service.execute(input);
                    return new OutboundHttpExecutionResponse(200, MAPPER.writeValueAsString(result), Map.of());
                } catch (java.io.IOException e) { throw new IllegalStateException(e); }
            },null,Clock.systemUTC());
        }
        @Bean AIActionRegistryContributor supplierWrite(ActionConnectorExecutor connector) {
            var metadata = AIActionMetaData.builder().name("save").displayName("Save").description("Save the selection.")
                .category("catalogue").accessMode(ActionAccessMode.WRITE_ONLY).sideEffectLevel(ActionSideEffectLevel.MUTATING)
                .anonymousAllowed(false).confirmationRequired(false).parameterSchemas(Map.of()).requiredParameters(Set.of()).build();
            return () -> List.of(new ConnectorAIActionHandler(metadata,false,null,Set.of(),connector));
        }
        @Bean AIActionRegistryContributor supplierTools() {
            return () -> List.of(new AIActionHandler() {
                public AIActionMetaData getActionMetadata() {
                    return AIActionMetaData.builder().name("read_catalogue").displayName("Read catalogue").description("Available items.")
                        .category("catalogue").accessMode(ActionAccessMode.READ).sideEffectLevel(ActionSideEffectLevel.NONE)
                        .anonymousAllowed(false).confirmationRequired(false).groundingEligible(true).readActionResolutionEligible(true)
                        .parameterSchemas(Map.of()).requiredParameters(Set.of()).build();
                }
                public boolean requiresConfirmation() { return false; }
                public String getConfirmationMessage(Map<String, Object> p, ActionContext c) { return null; }
                public boolean validateActionAllowed(ActionContext c) { return c.authContext().getGrantedScopes().contains("items:read"); }
                public ActionResult executeAction(Map<String, Object> p, ActionContext c) {
                    reads.incrementAndGet();
                    return ActionResult.builder().success(true).data(ActionPayload.object(Map.of("items", 3))).build();
                }
                public Optional<Map<String, Object>> buildPostActionLlmFacts(ActionResult result, ActionContext c) {
                    return Optional.of(result.getData().toMap());
                }
            });
        }
    }
}
