package com.ai.fabric.runtime.workflow;

import ai.fabric.core.AICoreService;
import ai.fabric.dto.AIGenerationRequest;
import ai.fabric.dto.AIGenerationResponse;
import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.intent.action.AIActionRegistry;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.action.ActionPayload;
import ai.fabric.intent.action.ActionResult;
import ai.fabric.intent.action.connector.ActionConnectorExecutor;
import ai.fabric.intent.orchestration.workflow.ConversationTeam;
import ai.fabric.intent.orchestration.workflow.WorkflowModelCallScope;
import com.ai.fabric.runtime.AIFabricRuntimeApplication;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.ai.fabric.runtime.web.ConversationHandoverController;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static com.ai.fabric.runtime.RuntimePrivateAssertionTestSupport.addPrivateRuntimeHeaders;
import static com.ai.fabric.runtime.workflow.WorkflowAssistanceBundleTest.MAPPER;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIf(value = "publisherAvailable", disabledReason = "Cross-project test requires the compiled Platform backend and Vega demo")
@SpringBootTest(classes = AIFabricRuntimeApplication.class,
    args = "--spring.config.import=classpath:test-runtime-entity-config.yml", properties = {
        "spring.datasource.url=jdbc:h2:mem:conversation-team;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.main.allow-circular-references=false",
        "OPENAI_ENABLED=false", "AI_VECTOR_DB_TYPE=memory", "loomai.provider-budget.enabled=false",
        "ACTIONS_CONNECTOR_BASE_URL=https://connector.invalid",
        "ai.chat.enabled=true", "ai.chat.control.enabled=true", "loomai.conversation-control.enabled=true",
        "loomai.conversation-handover.callback-signing-secret=team-test-conversation-owner-secret-at-least-32-characters",
        "loomai.conversation-handover.encryption-secret=team-test-conversation-encryption-secret-at-least-32-characters",
        "AI_FABRIC_RUNTIME_AUTHZ_MODE=ALLOW_VERIFIED",
        "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY=runtime-conversation-test-key",
        "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY=runtime-conversation-test-signing-key",
        "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS=vega-demo-backend",
        "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES=dep-test", "logging.level.ai.fabric=WARN"
    })
@DirtiesContext
class ConversationTeamIntegrationTest {
    private static final Path PLATFORM = Path.of("../../Platfrom/backend");
    @TempDir static Path temporary;
    @Autowired WorkflowAssistanceBundle bundle;
    @Autowired ConversationTeam team;
    @Autowired SpecialistRegistry specialists;
    @Autowired AIActionRegistry actions;
    @Autowired WorkflowAssistanceStatus status;
    @Autowired AuthoringPlatformClient platform;
    @Autowired ConversationHandoverController conversations;
    @Autowired RuntimeAuthProperties auth;
    @MockitoBean AICoreService core;
    @MockitoBean ActionConnectorExecutor connector;

    @DynamicPropertySource
    static void published(DynamicPropertyRegistry properties) throws Exception {
        // The isolated pilot has neither the Platform checkout nor Node. Only accept a test bundle
        // produced by the same compiler and synthetic Vega fixture used in the local test.
        String fixture = System.getProperty("vega.pilot.bundle");
        if (fixture != null) {
            var compiled = MAPPER.readTree(Path.of(fixture).toFile());
            install(properties, compiled.required("draft"), compiled.required("workflow"));
            return;
        }
        var repo = Path.of("../..").toRealPath();
        var node = new ProcessBuilder("node", "--input-type=module", "-e", """
            import {brainDraft} from "./brain/configuration.mjs";
            const draft = brainDraft({useConversationTeam:true, upstreamUrl:"https://vega.invalid", deploymentId:"dep-test"});
            process.stdout.write(JSON.stringify(draft));
            """).directory(repo.resolve("product-demos/vega-investments-demo").toFile())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        JsonNode draft;
        try (var input = node.getInputStream()) {
            draft = MAPPER.readTree(input);
        } finally {
            assertThat(node.waitFor()).isZero();
        }
        var workflow = compile(draft);
        String export = System.getProperty("vega.pilot.export");
        if (export != null) {
            try (var output = Files.newOutputStream(Path.of(export), java.nio.file.StandardOpenOption.CREATE_NEW)) {
                MAPPER.writeValue(output, Map.of("draft", draft, "workflow", workflow));
            }
        }
        install(properties, draft, workflow);
    }

    private static void install(DynamicPropertyRegistry properties, JsonNode draft, JsonNode workflow) throws Exception {
        byte[] bytes = MAPPER.writeValueAsBytes(workflow.path("compiled"));
        properties.add("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64", () -> Base64.getEncoder().encodeToString(bytes));
        properties.add("LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_HASH", () -> workflow.path("contentHash").asText());
        var catalog = temporary.resolve("ai-actions.yml");
        MAPPER.writeValue(catalog.toFile(), draft.path("actionsConfig"));
        properties.add("AI_ACTIONS_CATALOG_PATH", () -> catalog.toUri().toString());
        properties.add("ai.execution.capabilities.allowed-actions", () ->
            String.join(",", MAPPER.convertValue(workflow.at("/compiled/profiles/0/allowedActions"), String[].class)));
        draft.at("/providerConfig/conversationalAutonomy").fields().forEachRemaining(field ->
            properties.add("ai.orchestration.autonomy." + field.getKey(), () -> field.getValue().asText()));
    }

    // Exercise the checked-out publisher without linking the deployable Runtime to Platform.
    private static JsonNode compile(JsonNode draft) throws Exception {
        var source = PLATFORM.resolve("src/main/java/com/ai/fabric/platform/backend/deployment/specialist");
        var dependencies = PLATFORM.resolve("target/classes");
        int exit = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", temporary.toString(),
            "-classpath", System.getProperty("java.class.path") + File.pathSeparator + dependencies,
            source.resolve("WorkflowAssistanceCompiler.java").toString(),
            source.resolve("SpecialistAssistanceCompiler.java").toString(),
            source.resolve("ExternalWorkerBinding.java").toString());
        assertThat(exit).isZero();
        var reads = new LinkedHashMap<String, Set<String>>();
        var writes = new LinkedHashMap<String, Set<String>>();
        for (var action : draft.at("/actionsConfig/actions")) {
            var target = "READ".equals(action.path("accessMode").asText()) ? reads : writes;
            target.put(action.path("name").asText(), Set.of(MAPPER.convertValue(action.path("requiredScopes"), String[].class)));
        }
        String pkg = "com.ai.fabric.platform.backend.deployment.specialist.";
        var urls = new java.net.URL[]{temporary.toUri().toURL(), dependencies.toUri().toURL()};
        try (var loader = new URLClassLoader(urls, ConversationTeamIntegrationTest.class.getClassLoader())) {
            var authority = loader.loadClass(pkg + "SpecialistAssistanceCompiler$Authority");
            var installed = authority.getConstructor(Map.class, Set.class, Map.class).newInstance(reads, Set.of(), writes);
            var compiler = loader.loadClass(pkg + "WorkflowAssistanceCompiler");
            var publisher = compiler.getConstructor(com.fasterxml.jackson.databind.ObjectMapper.class).newInstance(MAPPER);
            return ((JsonNode) compiler.getMethod("compileBehavior", JsonNode.class, authority, JsonNode.class)
                .invoke(publisher, draft.path("behaviorConfig"), installed, draft.path("providerConfig"))).path("workflowAssistance");
        }
    }

    @Test void compilerArtifactBindsToRegisteredChatTeamWithoutAuthoring() {
        assertThat(platform.enabled()).isFalse();
        assertThat(team.definitionHash()).isEqualTo(bundle.contentHash());
        assertThat(team.members()).extracting(m -> m.profile().profileId()).containsExactly("application", "questions");
        for (var member : team.members()) {
            var registered = specialists.requireRegistered(bundle.byId(member.profile().profileId()).specialist());
            assertThat(member.profile().definitionFingerprint()).isEqualTo(registered.contentHash());
            assertThat(member.purpose()).isEqualTo(registered.definition().instructions().objective());
        }
        assertThat(team.members().getLast().profile().allowedActions()).hasSize(4).doesNotContain("vega_update_application");
        assertThat(actions.findMetadata("vega_update_application")).isPresent();
        assertThat(actions.findMetadata("authoring_update_draft")).isEmpty();
        assertThatThrownBy(() -> bundle.select("CONFIGURATION", null)).hasMessage("WORKFLOW_TASK_UNAVAILABLE");
        assertThat(status.status()).containsEntry("ready", true).containsEntry("teamBound", true)
            .containsEntry("entryPoint", "BUSINESS_CHAT").containsEntry("autonomousEnabled", true)
            .containsEntry("contentHash", bundle.contentHash());
    }

    private MockHttpServletRequest applicant(boolean write) {
        var scopes = new ArrayList<>(List.of("chat:query", "chat:messages", "chat:conversations", "vega:read"));
        if (write) scopes.add("vega:draft:write");
        var identity = RuntimeAuthContext.builder().subjectId("applicant").sessionId("vega-session")
            .subjectType(RuntimeAuthSubjectType.END_USER).authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED)
            .callerType(RuntimeAuthCallerType.TRUSTED_BACKEND).tenantId("tenant-test").customerId("customer-test")
            .deploymentId("dep-test").issuer("vega-demo-backend").audiences(List.of("dep-test"))
            .expiresAt(Instant.now().plusSeconds(180)).grantedScopes(scopes).build();
        var request = new MockHttpServletRequest();
        addPrivateRuntimeHeaders(request, auth, identity);
        return request;
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void canonicalTurnUsesThePublishedSpecialistAndOnlyOneGovernedOperation(boolean write) throws Exception {
        String id = write ? "application" : "questions";
        String action = write ? "vega_update_application" : "vega_read_application";
        var decisions = new ArrayDeque<>(List.of(
            "{\"type\":\"DELEGATE\",\"delegation\":{\"profileId\":\"" + id + "\",\"task\":\"Handle the applicant request\"}}",
            "{\"type\":\"ACTION\",\"action\":\"" + action + "\",\"parameters\":" + (write ? "{\"entity\":\"Sample Ltd\"}" : "{}") + "}",
            "{\"type\":\"COMPLETE\",\"message\":\"Operation complete.\"}",
            "{\"type\":\"COMPLETE\",\"message\":\"The saved company is Sample Ltd.\"}"));
        var calls = new ArrayList<JsonNode>();
        when(core.generateContent(any(), any())).thenAnswer(call -> {
            WorkflowModelCallScope.beforeModelCall();
            AIGenerationRequest generation = call.getArgument(0);
            calls.add(MAPPER.readTree(generation.getPrompt()));
            return AIGenerationResponse.builder().content(decisions.remove()).build();
        });
        when(connector.execute(anyString(), any(), anyMap(), any(), anyMap())).thenAnswer(call -> {
            assertThat((String) call.getArgument(0)).isEqualTo(action);
            ActionContext context = call.getArgument(3);
            assertThat(context.authContext().getSubjectId()).isEqualTo("applicant");
            assertThat(context.authContext().getGrantedScopes()).doesNotContain("configuration:author");
            if (write) assertThat((Map<String, Object>) call.getArgument(2)).containsEntry("entity", "Sample Ltd");
            return ActionResult.builder().success(true).data(ActionPayload.object(Map.of("entity", "Sample Ltd"))).build();
        });
        var body = new ChatQueryRequest();
        body.setQuery(write ? "Save Sample Ltd as my company." : "Which company have I saved?");
        body.setMode("executor");
        String conversation = "vega-" + UUID.randomUUID(), turn = "turn-" + UUID.randomUUID();
        var request = applicant(write);
        var result = conversations.message(conversation, turn, body, request).getBody();
        assertThat(result).isNotNull();
        assertThat(result.isSuccess()).as("canonical result %s", result).isTrue();
        assertThat(calls).hasSize(4);
        assertThat(calls.getFirst().path("actions")).isEmpty();
        assertThat(calls.getFirst().path("delegatedProfiles")).hasSize(2);
        if (!write) assertThat(calls.getFirst().path("delegatedProfiles").toString()).doesNotContain("vega_update_application");
        assertThat(calls.get(1).has("delegatedProfiles")).isFalse();
        assertThat(calls.get(1).path("actions").toString()).contains(action);
        if (!write) assertThat(calls.get(1).path("actions").toString()).doesNotContain("vega_update_application");
        assertThat(calls.getLast().path("actions")).isEmpty();
        assertThat(conversations.message(conversation, turn, body, request).getBody().getAnswer()).isEqualTo(result.getAnswer());
        verify(connector, times(1)).execute(anyString(), any(), anyMap(), any(), anyMap());
    }

    @Test void standardModeCannotBypassThePublishedManager() {
        var body = new ChatQueryRequest();
        body.setQuery("Save Sample Ltd as my company.");
        body.setMode("standard");
        var result = conversations.message("vega-" + UUID.randomUUID(), "turn-" + UUID.randomUUID(), body, applicant(true));
        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().isSuccess()).isFalse();
        verifyNoInteractions(connector);
        verify(core, never()).generateContent(any(), any());
    }

    @Test void rehashedCatalogueCannotChangeTheRegisteredQuestionsGrantOrPurpose() throws Exception {
        var changed = (com.fasterxml.jackson.databind.node.ObjectNode) bundle.content();
        changed.withArray("/profiles/2/allowedActions").add("vega_update_application");
        changed.withArray("/profiles/2/requiredScopes").add("action:vega_update_application").add("vega:draft:write");
        assertThatThrownBy(() -> WorkflowAssistanceBundleTest.bundle(changed).team(specialists)).isInstanceOf(IllegalStateException.class);
        var relabeled = (com.fasterxml.jackson.databind.node.ObjectNode) bundle.content();
        relabeled.withObject("/profiles/2").put("purpose", "Another purpose.");
        assertThatThrownBy(() -> WorkflowAssistanceBundleTest.bundle(relabeled).team(specialists)).isInstanceOf(IllegalStateException.class);
    }

    static boolean publisherAvailable() {
        if (System.getProperty("vega.pilot.bundle") != null) return true;
        return Files.isRegularFile(PLATFORM.resolve("target/classes/com/ai/fabric/platform/backend/assistant/AuthoringNativeCapabilities.class"))
            && Files.isRegularFile(Path.of("../../product-demos/vega-investments-demo/brain/configuration.mjs"));
    }
}
