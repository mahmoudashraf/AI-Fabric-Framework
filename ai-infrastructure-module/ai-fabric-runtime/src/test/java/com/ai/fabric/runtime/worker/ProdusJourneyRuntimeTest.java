package com.ai.fabric.runtime.worker;

import ai.fabric.chat.control.JdbcConversationControlStore;
import ai.fabric.execution.config.AIExecutionProperties;
import ai.fabric.execution.state.JdbcDurableExecutionRepository;
import ai.fabric.execution.gateway.AIExecutionGateway;
import ai.fabric.execution.gateway.DurableAIExecutionGateway;
import ai.fabric.execution.gateway.DurableGoalExecutionHost;
import ai.fabric.execution.specialist.*;
import ai.fabric.execution.specialist.client.DefaultSpecialistClientFactory;
import ai.fabric.execution.specialist.client.SpecialistClientFactory;
import ai.fabric.execution.specialist.manifest.*;
import ai.fabric.intent.action.AIActionRegistry;
import ai.fabric.intent.action.connector.*;
import com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes;
import com.ai.fabric.runtime.config.RuntimeCapabilityManifestService;
import com.ai.fabric.runtime.specialist.assistance.SpecialistAssistanceBundle;
import com.ai.fabric.runtime.specialist.assistance.SpecialistAssistanceConfiguration;
import com.ai.fabric.runtime.tasks.*;
import com.ai.fabric.runtime.workflow.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "produs.exchange", matches = ".+")
class ProdusJourneyRuntimeTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path exchange = Path.of(System.getProperty("produs.exchange"));
    @TempDir Path brainDirectory;
    private final ConnectorActionCatalogService catalog = mock(ConnectorActionCatalogService.class);
    private final ActionConnectorExecutor transport = mock(ActionConnectorExecutor.class);
    private final DurableAIExecutionGateway gateway = mock(DurableAIExecutionGateway.class);

    @ParameterizedTest
    @CsvSource({"publication.json,overview.json", "reviewed.json,reviewed-overview.json",
        "conversation.json,conversation-overview.json"})
    void publishedWorkerAndJourneyTasksShareOneReadyRegistry(String source, String readback) throws Exception {
        var publication = mapper.readTree(exchange.resolve(source).toFile());
        var manifest = publication.required("manifest");
        var behavior = manifest.required("behaviorConfig");
        var tasks = tasks(behavior.required("managedTasks"));
        var workflow = workflow(behavior.required("workflowAssistance"));
        var actions = publication.required("runtimeActions").required("actions");
        assertThat(workflow.workerActionPins()).hasSize(4);
        assertThat(workflow.byId("repository-review").allowedActions()).hasSize(5).contains("worker_record_proposal");
        when(catalog.getCatalog()).thenReturn(connectorCatalog(actions));
        when(transport.hasMcpActionExecutor()).thenReturn(true);

        String before;
        try (var baseline = start(manifest, new ManagedTasksBundle(mapper, "", ""), workflow)) {
            before = managerHash(baseline, workflow);
            assertThat(baseline.getBean(WorkflowAssistanceStatus.class).status())
                .containsEntry("assignmentBound", false).containsEntry("checkpointStore", "UNAVAILABLE");
        }
        try (var mixed = start(manifest, tasks, workflow)) {
            assertThat(managerHash(mixed, workflow)).isNotBlank().isEqualTo(before);
            var registry = mixed.getBean(SpecialistRegistry.class);
            if (source.equals("conversation.json")) {
                assertThat(workflow.byId("adviser").allowedActions()).isEmpty();
                assertThat(workflow.byId("manager").allowedActions()).isEmpty();
                assertThat(workflow.team(registry).members()).hasSize(2);
                assertThat(workflow.externalIds()).containsExactly("repository-review");
            }
            assertThat(tasks.tasks()).hasSize(publication.at("/fixture/outputs").size());
            for (var task : tasks.tasks()) verifyTask(registry, task, publication.required("fixture"));
            verifyTechnicalCases(registry, tasks);
            for (var resource : tasks.resources()) {
                if ("SpecialistPromptProfile".equals(resource.path("kind").asText())) {
                    var id = SpecialistId.parse(resource.at("/metadata/name").asText() + "@1");
                    assertThat(registry.require(id).instructions().promptOverlay())
                        .isEqualTo(resource.at("/spec/constraints").asText().trim());
                }
            }
            var taskService = mixed.getBean(ManagedTaskService.class);
            var workerService = mixed.getBean(WorkflowAssistanceStatus.class);
            assertThat(taskService.ready()).isTrue();
            assertThat(workerService.status()).containsEntry("ready", true).containsEntry("workerBound", true)
                .containsEntry("assignmentBound", true).containsEntry("checkpointStore", "BRAIN_CHAT_DATABASE");
            var overview = mapper.createObjectNode();
            if ("reviewed.json".equals(source) && Files.exists(exchange.resolve("requests.json"))) {
                overview.put("taskClientFingerprint", ProdusJourneyWire.check(exchange, publication, registry, tasks,
                    mixed.getBean(ManagedTaskGuard.class), workflow));
            }

            overview.set("managedTasks", mapper.valueToTree(taskService.status()));
            overview.set("workflowAssistance", mapper.valueToTree(workerService.status()));
            assertThat(overview.at("/workflowAssistance/profiles").findValues("external")).isEmpty();
            assertThat(workflow.worker("repository-review").has("revision")).isTrue();
            overview.set("capabilityManifest", mixed.getBean(RuntimeCapabilityManifestService.class).manifest());

            var drifted = actions.deepCopy();
            ((ObjectNode) drifted.at("/0/execution/mcp")).put("toolSchemaHash", "sha256:" + "f".repeat(64));
            when(catalog.getCatalog()).thenReturn(connectorCatalog(drifted));
            assertThat(workerService.status()).containsEntry("ready", false).containsEntry("workerBound", false);
            assertThat(taskService.ready()).isTrue();
            Files.write(exchange.resolve(readback), mapper.writeValueAsBytes(overview), StandardOpenOption.CREATE_NEW);
        }
    }

    @Test void neitherBundleAcceptsChangesUnderThePublishedHash() throws Exception {
        var behavior = mapper.readTree(exchange.resolve("publication.json").toFile()).at("/manifest/behaviorConfig");
        var tasks = behavior.required("managedTasks");
        ((ObjectNode) tasks.at("/compiled/tasks/0/inputSchema")).put("additionalProperties", true);
        assertThatThrownBy(() -> tasks(tasks)).isInstanceOf(IllegalStateException.class);
        var workflow = behavior.required("workflowAssistance");
        ((ObjectNode) workflow.at("/compiled/profiles/1/external")).put("revision", 2);
        assertThatThrownBy(() -> workflow(workflow)).isInstanceOf(IllegalStateException.class);
    }

    private ManagedTasksBundle tasks(JsonNode config) throws Exception {
        return new ManagedTasksBundle(mapper, encoded(config), config.required("contentHash").asText());
    }

    private WorkflowAssistanceBundle workflow(JsonNode config) throws Exception {
        return new WorkflowAssistanceBundle(mapper, encoded(config), config.required("contentHash").asText());
    }

    private String encoded(JsonNode config) throws Exception {
        return Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(config.required("compiled")));
    }

    private String managerHash(AnnotationConfigApplicationContext context, WorkflowAssistanceBundle worker) {
        return context.getBean(SpecialistRegistry.class).requireRegistered(worker.byId("repository-review").specialist()).contentHash();
    }

    @SuppressWarnings("unchecked")
    private void verifyTechnicalCases(SpecialistRegistry registry, ManagedTasksBundle tasks) throws Exception {
        var cases = mapper.readTree(Path.of("../../infra/qualification/produs-journey/evaluation/technical-cases.json").toFile());
        assertThat(cases).isNotEmpty();
        for (var sample : cases) {
            String code = sample.required("id").asText().split("/", 2)[0];
            var task = tasks.tasks().stream().filter(t -> t.code().equals(code)).findFirst().orElseThrow();
            var specialist = registry.require(SpecialistId.parse(task.specialistRef()));
            var input = (SpecialistInputAdapter<JsonNode>) specialist.inputAdapter();
            var output = (SpecialistOutputAdapter<JsonNode>) specialist.outputAdapter();
            var wrapper = mapper.createObjectNode().put("request", task.name() + ": " + task.description());
            wrapper.set("taskInput", sample.required("input"));
            input.validate(wrapper);
            output.validate(sample.required("example"));
            // A selected finding does not grant a task permission to execute an action.
            wrapper.withArray("/taskInput/writeActions").add("worker_record_proposal");
            assertThatThrownBy(() -> input.validate(wrapper)).isInstanceOf(RuntimeException.class);
        }
    }

    @SuppressWarnings("unchecked")
    private void verifyTask(SpecialistRegistry registry, ManagedTasksBundle.Task task, JsonNode fixture) {
        var definition = registry.require(SpecialistId.parse(task.specialistRef()));
        var execution = definition.executionProfile();
        assertThat(execution.writeEnabled()).isFalse();
        assertThat(execution.workflowPolicy().enabled()).isFalse();
        assertThat(execution.requestedCapabilities().visibleActions()).isEmpty();
        assertThat(execution.requestedCapabilities().retrievalEnabled()).isFalse();
        assertThat(task.requiredScopes()).containsExactly("specialist:task-" + task.code() + "@1");
        var input = (SpecialistInputAdapter<JsonNode>) definition.inputAdapter();
        var wrapper = mapper.createObjectNode().put("request", task.name() + ": " + task.description());
        var sample = "journey-assess".equals(task.code())
            ? fixture.required("inputs").required(task.code()) : fixture.required("input");
        wrapper.set("taskInput", sample.deepCopy());
        input.validate(wrapper);
        var output = (SpecialistOutputAdapter<JsonNode>) definition.outputAdapter();
        var example = fixture.required("outputs").required(task.code());
        output.validate(example);
        ((ObjectNode) wrapper.get("taskInput")).put("contract", "journey.v2");
        assertThatThrownBy(() -> input.validate(wrapper)).isInstanceOf(RuntimeException.class);
        var invalid = (ObjectNode) example.deepCopy();
        invalid.put("nextAction", "worker_record_proposal");
        assertThatThrownBy(() -> output.validate(invalid)).isInstanceOf(RuntimeException.class);
    }

    private ConnectorActionCatalog connectorCatalog(JsonNode actions) {
        var definitions = new ArrayList<ConnectorActionDefinition>();
        for (var action : actions) {
            // The fixture supplies worker execution pins and access metadata, not a live MCP service.
            ObjectNode metadata = action.deepCopy();
            metadata.retain("name", "accessMode", "requiresConfirmation", "anonymousAllowed", "adapterType", "execution");
            definitions.add(mapper.convertValue(metadata, ConnectorActionDefinition.class));
        }
        return new ConnectorActionCatalog(definitions, List.of(), List.of(), List.of());
    }

    private AnnotationConfigApplicationContext start(JsonNode manifest, ManagedTasksBundle tasks, WorkflowAssistanceBundle worker) {
        var context = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("AI_FABRIC_RUNTIME_DEPLOYMENT_ID=" + manifest.required("deploymentId").asText(),
            "AI_FABRIC_RUNTIME_TENANT_ID=tenant", "AI_FABRIC_RUNTIME_CUSTOMER_ID=customer",
            "PLATFORM_DEPLOYMENT_VERSION_ID=" + manifest.required("versionId").asText(),
            "loomai.mcp.target-profile-id=stage").applyTo(context);
        context.registerBean(ai.fabric.config.OrchestrationProperties.class, () -> {
            var config = new ai.fabric.config.OrchestrationProperties();
            var limits = config.getAutonomy();
            limits.setEnabled(true); limits.setDefaultEnabled(true); limits.setMaxElapsedSeconds(600);
            limits.setMaxActionsPerSegment(8); limits.setMaxWritesPerSegment(3); limits.setMaxModelCallsPerSegment(12);
            limits.setMaxCorrectionsPerSegment(3); limits.setSegmentSeconds(30);
            limits.setMaxConsecutiveNoProgress(8); limits.setMaxConsecutivePlannerFailures(4);
            return config;
        });
        context.registerBean(ai.fabric.intent.orchestration.pipeline.steps.ConversationalAutonomyStep.class,
            () -> mock(ai.fabric.intent.orchestration.pipeline.steps.ConversationalAutonomyStep.class));
        context.registerBean(ai.fabric.intent.orchestration.pipeline.steps.BoundedWorkflowStep.class, () -> {
            var step = mock(ai.fabric.intent.orchestration.pipeline.steps.BoundedWorkflowStep.class);
            when(step.getOrder()).thenReturn(20);
            return step;
        });
        context.registerBean(ObjectMapper.class, () -> mapper);
        context.registerBean(ManagedTasksBundle.class, () -> tasks);
        context.registerBean(WorkflowAssistanceBundle.class, () -> worker);
        context.registerBean(SpecialistAssistanceBundle.class, () -> new SpecialistAssistanceBundle(mapper, "", ""));
        context.registerBean(ConnectorActionCatalogService.class, () -> catalog);
        context.registerBean(ConnectorActionsRegistryContributor.class,
            () -> new ConnectorActionsRegistryContributor(new AIActionConnectorProperties(), catalog, transport));
        context.register(WorkerProposalContributor.class, AIActionRegistry.class, WorkflowRuntimeConfiguration.class,
            SpecialistAssistanceConfiguration.class, RuntimeCapabilityManifestService.class);
        context.registerBean(SpecialistRegistry.class, () -> bootstrap(context, worker.profiles().size() + tasks.tasks().size()));
        context.registerBean(AIExecutionGateway.class, () -> gateway);
        context.registerBean(SpecialistClientFactory.class,
            () -> new DefaultSpecialistClientFactory(context.getBean(SpecialistRegistry.class), gateway, mapper));
        context.registerBean(AuthoringPlatformClient.class, () -> {
            var client = mock(AuthoringPlatformClient.class);
            when(client.releaseId()).thenReturn(manifest.required("versionId").asText());
            return client;
        });
        context.registerBean(RuntimeConfiguredWorkflowDispatcher.class, () -> mock(RuntimeConfiguredWorkflowDispatcher.class));
        context.registerBean(RuntimeBudgetTurnScopes.class, () -> mock(RuntimeBudgetTurnScopes.class));
        // Only the mixed runtime has the shared, persistent chat and execution store.
        if (!tasks.tasks().isEmpty()) {
            var database = new DriverManagerDataSource("jdbc:h2:file:" + brainDirectory.resolve("brain")
                + ";MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE", "sa", "");
            context.registerBean(DriverManagerDataSource.class, () -> database);
            context.registerBean(JdbcConversationControlStore.class, () -> new JdbcConversationControlStore(database, mapper, true));
            context.registerBean(JdbcDurableExecutionRepository.class, () -> new JdbcDurableExecutionRepository(database, true));
        }
        context.registerBean(DurableGoalExecutionHost.class, () -> mock(DurableGoalExecutionHost.class));
        context.registerBean(WorkflowAssistanceStatus.WorkerReadiness.class, () -> new WorkflowAssistanceStatus.WorkerReadiness() {
            @Override public boolean ready(WorkflowAssistanceBundle candidate) { return candidate == worker; }
        });
        context.register(WorkflowStatusTestConfiguration.class, ManagedTaskGuard.class, ManagedTaskConfiguration.class, ManagedTaskService.class);
        context.refresh();
        return context;
    }

    private SpecialistRegistry bootstrap(AnnotationConfigApplicationContext context, int count) {
        var properties = new AIExecutionProperties.Manifests();
        properties.setEnabled(true);
        properties.setFailFast(true);
        properties.setLocations(List.of());
        var resources = context.getBean(SpecialistManifestLoader.class).load(properties);
        assertThat(resources.diagnostics()).isEmpty();
        assertThat(resources.manifests()).hasSize(count);
        var definitions = new SpecialistDefinitionValidator(context.getBean(AIActionRegistry.class),
            Set.of("resolver", "executor"), Set.of());
        var registry = new SpecialistRegistryBootstrap(List.of(), resources, new DefaultSpecialistManifestCompiler(),
            definitions, new SpecialistGroundingValidatorRegistry(List.of()), new SpecialistFinalOutputValidatorRegistry(List.of()),
            new SpecialistDirectOutputProjectorRegistry(List.of(context.getBean(SpecialistDirectOutputProjector.class))),
            new SpecialistOutputNormalizerRegistry(List.of()), new SpecialistJsonSchemaValidator(), new CanonicalJsonSupport(mapper),
            mapper, Set.of("executor"), properties, SpecialistManifestMetrics.noop());
        assertThat(registry.status().diagnostics()).isEmpty();
        assertThat(registry.status().ready()).isTrue();
        return registry.registry();
    }
}
