package com.ai.fabric.runtime.tasks;

import ai.fabric.execution.gateway.AIExecutionResult;
import ai.fabric.execution.gateway.AIExecutionStatus;
import ai.fabric.execution.specialist.SpecialistId;
import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.execution.specialist.client.SpecialistClient;
import ai.fabric.execution.specialist.client.SpecialistClientFactory;
import com.ai.fabric.runtime.auth.RuntimeRequestAuthResolver;
import com.ai.fabric.runtime.budget.RuntimeBudgetBindingService;
import com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes;
import com.ai.fabric.runtime.budget.TaskPoolFixture;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static com.ai.fabric.runtime.tasks.ManagedTaskFixtures.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Replay only synthetic ProdUS requests inside MVC. No socket, provider credential or business command. */
public final class ProdusJourneyWire {
    private ProdusJourneyWire() {}

    public static String check(Path dir, JsonNode publication, SpecialistRegistry registry, ManagedTasksBundle tasks,
                             ManagedTaskGuard guards, WorkflowAssistanceBundle worker) throws Exception {
        var requests = MAPPER.readTree(dir.resolve("requests.json").toFile());
        var responses = MAPPER.createObjectNode();
        var manifest = publication.required("manifest");
        var root = new RuntimeAuthProperties();
        var grant = root.getIngress().getTaskClient();
        grant.setApiKey("a".repeat(42));
        grant.setSigningKey("b".repeat(42));
        grant.setSubject("fixture-task-client");
        grant.setIssuer("fixture-issuer");
        grant.setAudience("fixture-task-api");
        grant.setCodes(tasks.tasks().stream().map(ManagedTasksBundle.Task::code).toList());
        var factory = mock(SpecialistClientFactory.class);
        var budgets = mock(RuntimeBudgetBindingService.class);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var service = new ManagedTaskService(tasks, provider(SpecialistRegistry.class, registry),
                provider(SpecialistClientFactory.class, factory),
                provider(RuntimeBudgetTurnScopes.class, new RuntimeBudgetTurnScopes(budgets)),
                provider(com.ai.fabric.runtime.specialist.assistance.SpecialistAssistanceBundle.class, null),
                provider(ai.fabric.execution.action.ActionProposalCoordinator.class, null),
                provider(ai.fabric.execution.review.ReviewDecisionGateway.class, null),
                provider(ai.fabric.intent.action.AIActionRegistry.class, null), guards, MAPPER, workers,
                manifest.required("deploymentId").asText(), "tenant", "customer", manifest.required("versionId").asText(), worker);
            var mvc = MockMvcBuilders.standaloneSetup(new ManagedTaskController(new RuntimeRequestAuthResolver(root), service))
                .setMessageConverters(new ManagedTaskConfiguration.TaskJsonConverter(MAPPER)).build();
            for (var task : tasks.tasks()) {
                String code = task.code();
                TaskPoolFixture.allow(budgets, code);
                var id = SpecialistId.parse(task.specialistRef());
                @SuppressWarnings("unchecked") SpecialistClient<JsonNode, JsonNode> client = mock(SpecialistClient.class);
                when(factory.bind(id, JsonNode.class, JsonNode.class)).thenReturn(client);
                JsonNode output = publication.at("/fixture/outputs").required(code);
                when(client.execute(any())).thenReturn(new AIExecutionResult<>("fixture", id, AIExecutionStatus.SUCCEEDED,
                    output, List.of(), Map.of(), null, Instant.now(), Instant.now()));
            }
            for (String code : grant.getCodes()) {
                var wire = requests.required(code);
                assertThat(MAPPER.readTree(wire.required("body").asText()).required("input")).isEqualTo(
                    code.equals("journey-assess") ? publication.at("/fixture/inputs/journey-assess") : publication.at("/fixture/input"));
                var http = post(wire.required("path").asText()).content(wire.required("body").asText());
                wire.required("headers").fields().forEachRemaining(entry ->
                    entry.getValue().forEach(value -> http.header(entry.getKey(), value.asText())));
                var response = mvc.perform(http).andReturn().getResponse();
                assertThat(response.getStatus()).as(code).isEqualTo(200);
                var result = MAPPER.readTree(response.getContentAsByteArray());
                assertThat(result.path("status").asText()).isEqualTo("SUCCEEDED");
                assertThat(result.required("taskCode").asText()).isEqualTo(code);
                assertThat(result.required("sideEffectsStatus").asText()).isEqualTo("NONE");
                assertThat(result.required("output")).isEqualTo(publication.at("/fixture/outputs").required(code));
                responses.set(code, result);
                TaskPoolFixture.verifyStart(budgets, code);
            }
        }
        Files.write(dir.resolve("responses.json"), MAPPER.writeValueAsBytes(responses), StandardOpenOption.CREATE_NEW);
        return new RuntimeRequestAuthResolver(root).taskClientFingerprint();
    }
}
