package com.ai.fabric.runtime.tasks;

import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.MAPPER;
import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.hash;
import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.identity;
import static com.ai.fabric.runtime.tasks.SkillDeliveryFixture.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.fabric.config.AIProviderConfig;
import com.ai.fabric.runtime.AIFabricRuntimeApplication;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(classes = {AIFabricRuntimeApplication.class, SkillDeliveryTest.Offline.class},
    args = "--spring.config.import=classpath:test-runtime-entity-config.yml",
    properties = {
        "spring.datasource.url=jdbc:h2:mem:skill-delivery;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "spring.jpa.hibernate.ddl-auto=create-drop", "AI_VECTOR_DB_TYPE=memory",
        "AI_EXECUTION_MANIFESTS_ENABLED=true", "AI_EXECUTION_OUTPUT_FINALIZATION_MAX_ATTEMPTS=2",
        "ai.providers.llm-provider=openai", "ai.providers.openai.enabled=true",
        "ai.providers.openai.api-key=synthetic-only", "ai.providers.openai.base-url=http://127.0.0.1:1/v1",
        "ai.service.features.enable-generation=true", "ai.service.features.enable-embeddings=false",
        "AI_FABRIC_RUNTIME_AUTHZ_MODE=ALLOW_VERIFIED",
        "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY=fixture-d-backend",
        "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY=fixture-d-assertion",
        "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_ISSUERS=backend-test", "AI_FABRIC_RUNTIME_AUTH_ACCEPTED_AUDIENCES=dep-123",
        "AI_FABRIC_RUNTIME_DEPLOYMENT_ID=dep-123", "AI_FABRIC_RUNTIME_TENANT_ID=tenant-123",
        "AI_FABRIC_RUNTIME_CUSTOMER_ID=customer-123", "PLATFORM_DEPLOYMENT_VERSION_ID=fixture-d",
        "logging.level.ai.fabric=WARN"
    })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SkillDeliveryTest {
    private static final String BUYER = "snapshot-A7: Two payments came from one studio.";
    private static final String FINDING = "snapshot-B8: Accepted item already has an open task.";
    private static final String OTHER = "snapshot-C9: The current decision is still open.";
    private static final String VALID = "{\"answer\":\"Synthetic proposal\"}";
    private static final String CORRECTION = "BOUNDED STRUCTURED-OUTPUT CORRECTION";

    @TestConfiguration(proxyBeanMethods = false)
    static class Offline {
        @Bean SkillDeliveryProvider recordingProvider(AIProviderConfig config) {
            return new SkillDeliveryProvider(config);
        }
    }

    @DynamicPropertySource
    static void published(DynamicPropertyRegistry properties) throws Exception {
        byte[] bytes = MAPPER.writeValueAsBytes(publishedTasks());
        properties.add("LOOMAI_MANAGED_TASKS_BUNDLE_BASE64", () -> Base64.getEncoder().encodeToString(bytes));
        properties.add("LOOMAI_MANAGED_TASKS_BUNDLE_HASH", () -> hash(bytes));
    }

    @Autowired ManagedTaskService tasks;
    @Autowired ManagedTasksBundle bundle;
    @Autowired SkillDeliveryProvider provider;

    @AfterEach void resetRecorder() {
        provider.requests.clear();
        provider.replies.clear();
    }

    @Test void deliversOnlyTheBoundMethodAndLeavesTheNextUnboundRequestClean() {
        provider.replies.add(() -> VALID);
        provider.replies.add(() -> VALID);
        execute(INTERPRET, "caller-a", BUYER);
        execute(NEXT, "caller-a", OTHER);

        assertThat(provider.requests).hasSize(2);
        assertMarket(provider.requests.getFirst());
        assertThat(messages(provider.requests.getLast()))
            .contains(OTHER, "task-journey-next@1")
            .doesNotContain(BUYER, FINDING, MARKET_ID, REMEDIATION_ID, CORRECTION);
    }

    @Test void interleavedTaskCannotReplaceTheOriginalMethodOrEvidenceDuringRepair() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        provider.replies.add(() -> {
            started.countDown();
            try {
                if (!release.await(15, TimeUnit.SECONDS)) throw new AssertionError("Interleaved task timed out");
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError(failure);
            }
            return "{}"; // Missing required answer: exercise real schema feedback.
        });
        provider.replies.add(() -> VALID);
        provider.replies.add(() -> VALID);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> execute(INTERPRET, "caller-a", BUYER));
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                execute(PLAN, "caller-b", FINDING);
            } finally {
                release.countDown();
            }
            first.get(15, TimeUnit.SECONDS);
        }

        assertThat(provider.requests).hasSize(3);
        assertMarket(provider.requests.getFirst());
        assertThat(messages(provider.requests.get(1)))
            .containsOnlyOnce(REMEDIATION).containsOnlyOnce(REMEDIATION_ID)
            .containsSubsequence("task-journey-plan@1", "SERVER-OWNED SPECIALIST INSTRUCTIONS",
                REMEDIATION, "APPLICATION INPUT DATA", FINDING)
            .doesNotContain(BUYER, MARKET_ID, OTHER, CORRECTION);
        assertThat(messages(provider.requests.getLast()))
            .startsWith(messages(provider.requests.getFirst()))
            .containsOnlyOnce(MARKET).containsOnlyOnce(MARKET_ID).containsOnlyOnce(CORRECTION)
            .doesNotContain(REMEDIATION_ID, FINDING, OTHER);
    }

    @Test void wrongTaskScopeDoesNotReachTheProvider() {
        assertThatThrownBy(() -> tasks.execute(INTERPRET, request(BUYER), identity("task:" + PLAN + ":execute")))
            .isInstanceOfSatisfying(ResponseStatusException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(provider.requests).isEmpty();
    }

    private void execute(String task, String caller, String input) {
        var original = identity("task:" + task + ":execute");
        var actor = original.toBuilder().authContext(original.getAuthContext().toBuilder().subjectId(caller).build()).build();
        var response = tasks.execute(task, request(input), actor);
        var body = response.getBody();
        assertThat(response.getStatusCode().value()).as("Task %s: %s", task, body).isEqualTo(200);
        assertThat(body.status()).isEqualTo("SUCCEEDED");
        assertThat(body.configurationVersion()).isEqualTo("fixture-d");
        assertThat(body.taskConfigurationHash()).isEqualTo(bundle.contentHash());
        assertThat(body.output().path("answer").asText()).isEqualTo("Synthetic proposal");
        assertThat(body.sideEffectsExecuted()).isFalse();
        assertThat(body.actionExecutions()).isEmpty();
    }

    private static ManagedTaskRequest request(String input) {
        return new ManagedTaskRequest(MAPPER.createObjectNode().put("request", input), null);
    }

    private static void assertMarket(Prompt prompt) {
        assertThat(messages(prompt)).containsOnlyOnce(MARKET).containsOnlyOnce(MARKET_ID)
            .containsSubsequence("task-journey-interpret@1", "SERVER-OWNED SPECIALIST INSTRUCTIONS",
                MARKET, "APPLICATION INPUT DATA", BUYER)
            .doesNotContain(REMEDIATION_ID, FINDING, OTHER, CORRECTION);
    }

    private static String messages(Prompt prompt) {
        assertThat(prompt.getOptions()).isInstanceOfSatisfying(ToolCallingChatOptions.class,
            options -> assertThat(options.getToolCallbacks()).isNullOrEmpty());
        return prompt.getInstructions().stream().map(Message::getText).collect(Collectors.joining("\n"));
    }
}
