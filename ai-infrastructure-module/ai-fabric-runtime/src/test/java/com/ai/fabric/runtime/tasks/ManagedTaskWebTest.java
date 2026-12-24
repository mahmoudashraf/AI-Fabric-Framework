package com.ai.fabric.runtime.tasks;

import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.*;
import static com.ai.fabric.runtime.tasks.ManagedTaskServiceTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import ai.fabric.execution.action.ActionOutcomeView;
import ai.fabric.execution.action.ActionProposalDecision;
import ai.fabric.execution.action.ActionProposalDecisionRequest;
import ai.fabric.execution.action.ActionProposalDecisionResult;
import ai.fabric.execution.action.ActionProposalReceiptStatus;
import com.ai.fabric.runtime.RuntimePrivateAssertionTestSupport;
import com.ai.fabric.runtime.auth.RuntimePrivateAssertionService;
import com.ai.fabric.runtime.auth.RuntimeRequestAuthResolver;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.ai.fabric.runtime.budget.TaskPoolFixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.DelegatingWebMvcConfiguration;

class ManagedTaskWebTest {
    @Test void dedicatedTaskCredentialIsBoundToJustTheApprovedExecutionAndPool() throws Exception {
        var workflow = mock(com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle.class);
        when(workflow.externalWorker()).thenReturn(true);
        var properties = RuntimePrivateAssertionTestSupport.strictPrivateRuntimeProperties();
        var grant = properties.getIngress().getTaskClient();
        grant.setSubject("client-service-42");
        grant.setIssuer("backend-test");
        grant.setAudience("dep-123");
        grant.setApiKey("a".repeat(42));
        grant.setSigningKey("b".repeat(42));
        grant.setCodes(List.of("assess-request"));
        var taskSigner = new RuntimeAuthProperties();
        taskSigner.getIngress().getPrivateAssertions().setSigningKey(grant.getSigningKey());
        var signer = new RuntimePrivateAssertionService(taskSigner);
        var auth = new RuntimeRequestAuthResolver(properties);
        var caller = identity(EXECUTE).getAuthContext();
        String key = properties.getIngress().getTrustedBackend().getApiKeyHeader();
        String token = properties.getIngress().getPrivateAssertions().getAuthorizationHeader();
        String path = ManagedTaskController.PATH + "/assess-request/execute";
        String body = "{\"input\":{\"request\":\"Explain the next step\"}}";
        String version = "\"version-123\"";
        try (var h = new Harness(fixture(), workflow); var write = new Harness(writeFixture(), workflow)) {
            TaskPoolFixture.allow(h.budgets, "assess-request");
            var mvc = MockMvcBuilders.standaloneSetup(new ManagedTaskController(auth, h.service))
                .setMessageConverters(new ManagedTaskConfiguration.TaskJsonConverter(MAPPER)).build();
            for (var wrong : List.of(caller.toBuilder().customerId("another").build(),
                caller.toBuilder().subjectId("reviewer").build(), caller.toBuilder().tenantId("different").build(),
                caller.toBuilder().deploymentId("other").build(), identity(EXECUTE, "worker:execute").getAuthContext(),
                identity(READ).getAuthContext(), caller.toBuilder().issuer("other").build())) {
                assertThat(mvc.perform(post(path).header(key, grant.getApiKey())
                    .header(token, "Bearer " + signer.issueAssertion(wrong)).header("If-Match", version)
                    .contentType("application/json").content(body)).andReturn().getResponse().getStatus()).isIn(401, 403);
            }
            var signedHeader = "Bearer " + signer.issueAssertion(caller);
            for (var match : List.of("", "\"other\""))
                assertThat(mvc.perform(post(path).header(key, grant.getApiKey()).header(token, signedHeader)
                    .header("If-Match", match).contentType("application/json").content(body))
                    .andReturn().getResponse().getStatus()).isEqualTo(412);
            assertThat(mvc.perform(signed(post(path), properties, EXECUTE).header("If-Match", version)
                .contentType("application/json").content(body)).andReturn().getResponse().getStatus()).isEqualTo(401);
            var request = new org.springframework.mock.web.MockHttpServletRequest();
            request.addHeader(key, grant.getApiKey());
            request.addHeader(token, signedHeader);
            assertThatThrownBy(() -> auth.resolveVerifiedPrivateContext(request, "worker"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> auth.resolveTaskExecution(request, "other"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThatThrownBy(() -> write.service.requireIsolatedTask("assess-request"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            verifyNoInteractions(h.budgets, h.client, write.budgets, write.client);
            assertThat(mvc.perform(post(path).header(key, grant.getApiKey()).header(token, signedHeader)
                .header("If-Match", version).contentType("application/json").content(body))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
            TaskPoolFixture.verifyStart(h.budgets, "assess-request");
            verify(h.client).execute(any());
            var operator = caller.toBuilder().subjectType(com.ai.fabric.runtime.auth.RuntimeAuthSubjectType.INTERNAL_PLATFORM_USER)
                .callerType(com.ai.fabric.runtime.auth.RuntimeAuthCallerType.PLATFORM_PROXY)
                .authMode(com.ai.fabric.runtime.auth.RuntimeAuthMode.PLATFORM_PROXY_SESSION)
                .subjectId("operator-72").sessionId("target-proxy-1").build();
            var proxy = new RuntimePrivateAssertionService(properties);
            for (var forged : List.of(signer.issueAssertion(operator), proxy.issueAssertion(caller))) {
                assertThat(mvc.perform(post(path).header(key, grant.getApiKey()).header(token, "Bearer " + forged)
                    .header("X-AIFABRIC-TASK-CALLER", "console").header("If-Match", version)
                    .contentType("application/json").content(body)).andReturn().getResponse().getStatus()).isIn(401, 403);
            }
            assertThat(mvc.perform(post(path).header(key, grant.getApiKey()).header(token, "Bearer " + proxy.issueAssertion(operator))
                .header("X-AIFABRIC-TASK-CALLER", "console").header("If-Match", version)
                .contentType("application/json").content(body)).andReturn().getResponse().getStatus()).isEqualTo(200);
            verify(h.client, times(2)).execute(any());
        }
    }

    @Test void realMvcPreservesJsonOutputAndPrivateAuthenticationAndRejectsOverrides() throws Exception {
        try (var h = new Harness(fixture())) {
            var properties = RuntimePrivateAssertionTestSupport.strictPrivateRuntimeProperties();
            new WebApplicationContextRunner()
                .withUserConfiguration(DelegatingWebMvcConfiguration.class, ManagedTaskConfiguration.class,
                    ManagedTaskController.class, ManagedTaskBodyLimitAdvice.class)
                .withBean(com.fasterxml.jackson.databind.ObjectMapper.class, () -> MAPPER)
                .withBean(ManagedTaskService.class, () -> h.service)
                .withBean(RuntimeRequestAuthResolver.class, () -> new RuntimeRequestAuthResolver(properties))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    var execution = signed(post(ManagedTaskController.PATH + "/assess-request/execute"), properties, EXECUTE)
                        .contentType("application/json").content("{\"input\":{\"request\":\"Explain the next step\"}}");
                    var response = mvc.perform(execution).andReturn().getResponse();
                    assertThat(response.getStatus()).isEqualTo(200);
                    var result = MAPPER.readTree(response.getContentAsString());
                    assertThat(result.at("/output/answer").asText()).isEqualTo("A validated answer.");
                    assertThat(result.path("startedAt").isTextual()).isTrue();
                    assertThat(result.path("failure").isNull()).isTrue();
                    clearInvocations(h.budgets, h.client);
                    var stale = mvc.perform(signed(post(ManagedTaskController.PATH + "/assess-request/execute"), properties, EXECUTE)
                        .header("If-Match", "\"old-version\"").contentType("application/json")
                        .content("{\"input\":{\"request\":\"Do not dispatch\"}}")).andReturn().getResponse();
                    assertThat(stale.getStatus()).isEqualTo(412);
                    assertThat(mvc.perform(get(ManagedTaskController.PATH)).andReturn().getResponse().getStatus()).isEqualTo(401);
                    var hidden = mvc.perform(signed(get(ManagedTaskController.PATH), properties, EXECUTE)).andReturn().getResponse();
                    assertThat(MAPPER.readTree(hidden.getContentAsString()).path("tasks")).isEmpty();
                    var visible = mvc.perform(signed(get(ManagedTaskController.PATH), properties, READ)).andReturn().getResponse();
                    assertThat(MAPPER.readTree(visible.getContentAsString()).path("tasks")).hasSize(1);
                    for (String invalid : List.of("{\"input\":{\"request\":\"x\"},\"prompt\":\"override\"}",
                        "{\"input\":{\"request\":\"x\"},\"input\":{}}", "{\"input\":{\"request\":\"x\"}} {}")) {
                        var rejection = mvc.perform(signed(post(ManagedTaskController.PATH + "/assess-request/execute"), properties, EXECUTE)
                            .contentType("application/json").content(invalid)).andReturn().getResponse();
                        assertThat(rejection.getStatus()).as(invalid).isEqualTo(400);
                        assertThat(rejection.getContentAsString()).doesNotContain("override");
                    }
                    var huge = mvc.perform(signed(post(ManagedTaskController.PATH + "/assess-request/execute"), properties, EXECUTE)
                        .contentType("application/json").content("{\"input\":{\"request\":\"" + "x".repeat(65_536) + "\"}}"))
                        .andReturn().getResponse();
                    assertThat(huge.getStatus()).isEqualTo(413);
                    verifyNoInteractions(h.budgets, h.client);
                });
        }
    }

    @Test void decisionRouteRequiresItsOwnPrivateGrantAndReturnsTheCoordinatorOutcome() throws Exception {
        try (var h = new Harness(writeFixture())) {
            var properties = RuntimePrivateAssertionTestSupport.strictPrivateRuntimeProperties();
            var decision = new ActionProposalDecisionResult("action-receipt-1", ActionProposalReceiptStatus.SUCCEEDED,
                new ActionOutcomeView("update_preference", "Saved.", Map.of("reference", "preference-9")), null);
            when(h.proposals.decide(eq(new ActionProposalDecisionRequest("action-receipt-1", ActionProposalDecision.CONFIRM)),
                any(), any())).thenReturn(decision);
            new WebApplicationContextRunner()
                .withUserConfiguration(DelegatingWebMvcConfiguration.class, ManagedTaskConfiguration.class,
                    ManagedTaskController.class, ManagedTaskBodyLimitAdvice.class)
                .withBean(com.fasterxml.jackson.databind.ObjectMapper.class, () -> MAPPER)
                .withBean(ManagedTaskService.class, () -> h.service)
                .withBean(RuntimeRequestAuthResolver.class, () -> new RuntimeRequestAuthResolver(properties))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    String path = ManagedTaskController.PATH + "/assess-request/action-proposals/action-receipt-1/decisions";
                    String grant = "task:assess-request:confirm";
                    String body = "{\"decision\":\"CONFIRM\"}";
                    assertThat(mvc.perform(post(path).contentType("application/json").content(body))
                        .andReturn().getResponse().getStatus()).isEqualTo(401);
                    assertThat(mvc.perform(signed(post(path), properties, EXECUTE).contentType("application/json").content(body))
                        .andReturn().getResponse().getStatus()).isEqualTo(403);
                    assertThat(mvc.perform(signed(post(path), properties, grant).header("If-Match", "\"old-version\"")
                        .contentType("application/json").content(body)).andReturn().getResponse().getStatus()).isEqualTo(412);
                    for (String invalid : List.of("{\"decision\":\"EXECUTE\"}", "{\"decision\":\"CONFIRM\",\"parameters\":{}}",
                        "{\"decision\":\"CONFIRM\",\"decision\":\"REJECT\"}")) {
                        assertThat(mvc.perform(signed(post(path), properties, grant).contentType("application/json").content(invalid))
                            .andReturn().getResponse().getStatus()).isEqualTo(400);
                    }
                    assertThat(mvc.perform(signed(post(path), properties, grant).contentType("application/json")
                        .content("{\"decision\":\"" + "x".repeat(65_536) + "\"}"))
                        .andReturn().getResponse().getStatus()).isEqualTo(413);
                    verifyNoInteractions(h.proposals);
                    var response = mvc.perform(signed(post(path), properties, grant).header("If-Match", "\"version-123\"")
                        .contentType("application/json").content(body))
                        .andReturn().getResponse();
                    assertThat(response.getStatus()).isEqualTo(200);
                    var result = MAPPER.readTree(response.getContentAsString());
                    assertThat(result.at("/decision/receiptId").asText()).isEqualTo("action-receipt-1");
                    assertThat(result.at("/decision/outcome/data/reference").asText()).isEqualTo("preference-9");
                    assertThat(result.path("configurationVersion").asText()).isEqualTo("version-123");
                    verify(h.proposals).decide(any(), any(), any());
                    verifyNoInteractions(h.client, h.budgets);
                });
        }
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder signed(
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, RuntimeAuthProperties properties, String scope) {
        return request.header(properties.getIngress().getTrustedBackend().getApiKeyHeader(), "runtime-secret")
            .header(properties.getIngress().getPrivateAssertions().getAuthorizationHeader(),
                "Bearer " + new RuntimePrivateAssertionService(properties).issueAssertion(identity(scope).getAuthContext()));
    }
}
