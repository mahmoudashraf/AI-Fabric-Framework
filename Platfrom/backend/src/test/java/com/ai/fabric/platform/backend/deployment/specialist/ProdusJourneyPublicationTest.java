package com.ai.fabric.platform.backend.deployment.specialist;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentDraftEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.entityconfig.EntityConfigContractService;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentAccessService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentConfigCompiler;
import com.ai.fabric.platform.backend.deployment.skills.ReviewedSkillCatalog;
import com.ai.fabric.platform.backend.deployment.skills.SkillBindings;
import com.ai.fabric.platform.backend.deployment.skills.SkillPackageProperties;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationEndpointPolicy;
import com.ai.fabric.platform.backend.mcp.connection.McpConnectionEntity;
import com.ai.fabric.platform.backend.mcp.connection.McpConnectionRepository;
import com.ai.fabric.platform.backend.mcp.connection.McpDiscoverySnapshotEntity;
import com.ai.fabric.platform.backend.mcp.connection.McpDiscoverySnapshotRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProdusJourneyPublicationTest {
    private static final Path FIXTURES = Path.of("../../infra/qualification/produs-journey");
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentBehaviorCatalogService catalog = new DeploymentBehaviorCatalogService(mapper);
    private final DeploymentEntity deployment = new DeploymentEntity();
    private final DeploymentDraftEntity draft = new DeploymentDraftEntity();
    private final ObjectNode behavior = (ObjectNode) catalog.defaultConfig("CONVERSATIONAL");
    private DeploymentConfigCompiler compiler;
    private final boolean assess = Boolean.parseBoolean(System.getProperty("produs.assess", "true"));
    private ObjectNode contract;
    private JsonNode legacy;
    private JsonNode pins;

    @BeforeEach void prepare() throws Exception {
        legacy = mapper.readTree(FIXTURES.resolve("journey-v1.json").toFile());
        pins = mapper.readTree(FIXTURES.resolve("journey-assess.pins.v1.json").toFile());
        contract = legacy.deepCopy();
        // Reuse the four-command test's synthetic discovery and wire schemas, never a live connection.
        var fixture = new ExternalWorkerBindingTest();
        var config = (ObjectNode) ReflectionTestUtils.getField(fixture, "config");
        var actions = (ObjectNode) ReflectionTestUtils.getField(fixture, "actions");
        var discovery = (ObjectNode) ReflectionTestUtils.getField(fixture, "discovery");
        behavior.set("workflowAssistance", config);
        behavior.set("managedTasks", mapper.readTree(FIXTURES.resolve("managed-tasks.v1.json").toFile()));
        if (assess) {
            var sample = mapper.readTree(FIXTURES.resolve("journey-assess.v1.json").toFile());
            contract.putObject("inputs").set("journey-assess", sample.required("input"));
            ((ObjectNode) contract.required("outputs")).set("journey-assess", sample.required("output"));
            behavior.withArray("/managedTasks/tasks").add(mapper.readTree(FIXTURES.resolve("journey-assess.task.v1.json").toFile()));
        }
        deployment.setId("journey-local");
        deployment.setTenantId("tenant");
        deployment.setCustomerId("customer");
        deployment.setBehaviorType("CONVERSATIONAL");
        deployment.setTemplateId("business");
        draft.setActionsConfigJson(actions.toString());
        draft.setEntityConfigJson("{\"ai-config\":{\"vector-dimensions\":512},\"ai-entities\":{}}");
        draft.setRoutingConfigJson("{}");
        draft.setProviderConfigJson("{\"conversationalAutonomy\":{\"enabled\":true,\"maxElapsedSeconds\":600}}");
        draft.setSecurityConfigJson("{}");
        draft.setPromptConfigJson("{}");
        draft.setKnowledgeSourceConfigJson("{}");
        draft.setShellConfigJson("{}");
        draft.setMarketplaceDatasetConfigJson("{}");

        var connection = new McpConnectionEntity();
        connection.setDeploymentId(deployment.getId());
        connection.setCustomerId(deployment.getCustomerId());
        connection.setConnectionModel("BUSINESS");
        connection.setStatus("ACTIVE");
        connection.setAuthStatus("CONFIGURED");
        connection.setRevision(1);
        connection.setServerRef("server");
        connection.setTargetProfileId("stage");
        connection.setLastDiscoveryId("snapshot");
        var connections = mock(McpConnectionRepository.class);
        when(connections.findById("conn")).thenReturn(Optional.of(connection));
        var snapshot = new McpDiscoverySnapshotEntity();
        snapshot.setConnectionId("conn");
        snapshot.setConnectionRevision(1);
        snapshot.setSnapshotJson(discovery.toString());
        snapshot.setContentHash(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(discovery))));
        var discoveries = mock(McpDiscoverySnapshotRepository.class);
        when(discoveries.findById("snapshot")).thenReturn(Optional.of(snapshot));

        var worker = config.at("/profiles/1/external");
        var authority = mock(SpecialistAssistanceAuthorityService.class);
        when(authority.resolveTasks(eq(deployment.getId()), any(), any())).thenReturn(new SpecialistAssistanceCompiler.Authority(
            Map.of(worker.get("statusAction").asText(), Set.of("review:read")), Set.of(),
            Map.of(worker.get("startAction").asText(), Set.of("review:write"),
                worker.get("steerAction").asText(), Set.of(), worker.get("cancelAction").asText(), Set.of())));
        // Publish the Platform default independently of the Runtime readback and local shell overrides.
        var environment = new MockEnvironment();
        for (var source : new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        compiler = new DeploymentConfigCompiler(mapper, new EntityConfigContractService(mapper), null,
            environment.getRequiredProperty("platform.ai-fabric.framework-version"), authority);
        ReflectionTestUtils.setField(compiler, "externalWorkers",
            new ExternalWorkerPublication(connections, discoveries, mapper, mock(ExternalIntegrationEndpointPolicy.class)));
    }

    @Test void templatesMatchProdusPayloadsExactly() throws Exception {
        String upstream = System.getProperty("produs.fixture");
        if (upstream != null) {
            assertThat(legacy).as("ProdUS journey-v1.json changed; review the contract before refreshing")
                .isEqualTo(mapper.readTree(Path.of(upstream).toFile()));
        }
        var tasks = behavior.at("/managedTasks/tasks");
        var codes = new java.util.ArrayList<>(List.of("journey-next", "journey-experiment", "journey-interpret", "journey-plan"));
        if (assess) codes.add("journey-assess");
        assertThat(tasks.findValuesAsText("code")).containsExactlyInAnyOrderElementsOf(codes);
        assertThat(contract.path("outputs")).hasSize(tasks.size());
        for (var task : tasks) {
            String code = task.get("code").asText();
            for (String field : List.of("readActions", "writeActions", "vectorSpaces")) {
                assertThat(task.required(field)).as("%s %s", code, field).isEqualTo(mapper.createArrayNode());
            }
            var input = task.get("inputSchema");
            var output = task.get("outputSchema");
            var example = "journey-assess".equals(code) ? contract.required("inputs").required(code) : contract.required("input");
            assertShape(input, example);
            assertShape(output, contract.get("outputs").required(code));
            assertThat(input.at("/properties/contract/const")).isEqualTo(contract.at("/input/contract"));
            assertThat(input.at("/properties/available/items/enum")).isEqualTo(example.required("available"));
            var choices = output.at("/properties/nextAction/enum");
            if ("journey-assess".equals(code)) {
                assertThat(choices).isEqualTo(example.required("available"));
                assertThat(input.at("/properties/topic/enum")).isEqualTo(mapper.valueToTree(List.of("demand", "alternative", "costs")));
                assertThat(output.at("/properties/topic")).isEqualTo(input.at("/properties/topic"));
                assertThat(contract.at("/outputs/journey-assess/topic")).isEqualTo(example.required("topic"));
            } else if ("journey-next".equals(code)) {
                assertThat(choices).isEqualTo(example.required("available"));
            } else {
                // ProdUS JourneyTasks.input exposes one task-specific choice besides request/hold.
                assertThat(choices).isEqualTo(mapper.createArrayNode().add("request-evidence").add("hold")
                    .add(contract.path("outputs").required(code).required("nextAction").asText()));
            }
            if ("journey-plan".equals(code)) {
                assertThat(output.at("/properties/steps/items/properties/kind/enum")).isEqualTo(contract.get("stepKinds"));
            }
        }
    }

    private void assertShape(JsonNode schema, JsonNode example) {
        if (example.isObject()) {
            assertThat(schema.path("type").asText()).isEqualTo("object");
            assertThat(schema.required("additionalProperties")).isEqualTo(mapper.getNodeFactory().booleanNode(false));
            var keys = example.properties().stream().map(Map.Entry::getKey).toList();
            assertThat(schema.get("properties").properties().stream().map(Map.Entry::getKey)).containsExactlyInAnyOrderElementsOf(keys);
            assertThat(schema.get("required")).containsExactlyInAnyOrderElementsOf(keys.stream().map(mapper.getNodeFactory()::textNode).toList());
            for (var key : keys) assertShape(schema.get("properties").get(key), example.get(key));
        } else if (example.isArray()) {
            assertThat(schema.path("type").asText()).isEqualTo("array");
            assertShape(schema.get("items"), example.isEmpty() ? mapper.getNodeFactory().textNode("") : example.get(0));
        } else {
            assertThat(schema.path("type").asText()).isEqualTo(example.isIntegralNumber() ? "integer" : "string");
        }
    }

    @Test void publishesMixedReleaseWithoutChangingWorkerAuthorityOrBytes() throws Exception {
        var baseline = behavior.deepCopy();
        baseline.remove("managedTasks");
        var before = publish(baseline);
        var mixed = publish(behavior);
        assertThat(draft.getBehaviorConfigJson()).isEqualTo(behavior.toString());
        assertThat(publish(behavior).configHash()).isEqualTo(mixed.configHash()).isNotEqualTo(before.configHash());
        assertThat(mixed.actionsArtifactYaml()).isEqualTo(before.actionsArtifactYaml());
        var published = mapper.readTree(mixed.behaviorConfigJson());
        var workflow = published.get("workflowAssistance");
        assertThat(workflow).isEqualTo(mapper.readTree(before.behaviorConfigJson()).get("workflowAssistance"));
        assertThat(workflow.at("/compiled/workerActionPins")).hasSize(4);
        assertThat(workflow.at("/compiled/profiles/1/allowedActions")).hasSize(5);
        assertThat(workflow.at("/compiled/taskBindings")).isEmpty();
        var tasks = published.at("/managedTasks/compiled");
        assertThat(tasks.path("tasks")).hasSize(assess ? 5 : 4);
        assertThat(published.at("/managedTasks/contentHash")).isEqualTo(pins.at(assess ? "/taskBundles/plain" : "/taskBundles/originalPlain"));
        assertThat(workflow.required("contentHash")).isEqualTo(pins.required("workflow"));
        // Prove the new digest changes only assignment accounting, not worker authority or tools.
        var previousWorkflow = workflow.required("compiled").deepCopy();
        var accounting = (ObjectNode) previousWorkflow.at("/resources/3/spec/execution/workflow");
        assertThat(accounting.required("maxWrites")).isEqualTo(previousWorkflow.at("/policy/maxWriteSteps"));
        accounting.put("maxWrites", 0);
        new WorkflowAssistanceCompiler(mapper).verifyCompiled(previousWorkflow,
            "sha256:0c25b157d36c32f2c265d5b8495b8a1bb9c3c04cec80acc860e34f3df43d2f3c");
        assertThat(mapper.readTree(mixed.manifestJson()).required("versionId")).isEqualTo(pins.required("configurationVersion"));
        if (assess) {
            var original = behavior.deepCopy();
            original.withArray("/managedTasks/tasks").remove(4);
            var previous = mapper.readTree(publish(original).behaviorConfigJson());
            assertThat(previous.at("/managedTasks/contentHash")).isNotEqualTo(published.at("/managedTasks/contentHash"));
            assertThat(previous.get("workflowAssistance")).isEqualTo(workflow);
            for (var section : List.of("tasks", "resources")) {
                for (var item : previous.at("/managedTasks/compiled/" + section)) {
                    assertThat(tasks.required(section)).contains(item);
                }
            }
        }
        for (var task : tasks.path("tasks")) {
            assertThat(task.get("requiredScopes")).containsExactly(mapper.getNodeFactory().textNode("specialist:task-" + task.get("code").asText() + "@1"));
            if ("journey-assess".equals(task.required("code").asText())) {
                for (String schema : List.of("inputSchema", "outputSchema")) {
                    byte[] bytes = mapper.writeValueAsBytes(task.required(schema));
                    String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                    assertThat("sha256:" + digest).as(schema).isEqualTo(pins.required(schema).asText());
                }
            }
        }
        var requirements = catalog.releaseRequirements(published);
        assertThat(requirements.capabilityManifestRequired()).isTrue();
        assertThat(requirements.capabilities()).contains("managed-intelligence-tasks", "external-worker-runs-v1", "external-specialists-v2",
            "mcp-live-progress-v1", "deployment-local-provider-budget-task-pool-v1", WorkflowAssistanceCompiler.GOAL_CAPABILITY)
            .contains(WorkflowAssistanceCompiler.TEAM_CAPABILITY).doesNotContain(ManagedTaskCompiler.EXTENDED_CAPABILITY);
        assertThat(requirements.endpointClasses()).contains("managed-task-execute", "external-worker-control")
            .doesNotContain("managed-task-decision");
        assertThat(requirements.migrationIds()).contains("external-worker-runs-v31", "provider-budget-task-pool-v1");
        compiler.requireRuntimeArtifactCompatible(version(mixed));
        export(mixed, "publication.json");
    }

    @Test void conversationSpecialistNeedsNoWorkerCommandsOrTaskChanges() throws Exception {
        // For release qualification, compare only the approved task projection, never the rest of a live draft.
        String source = System.getProperty("produs.fixture.taskSource");
        String expected = System.getProperty("produs.fixture.taskHash");
        if (source != null || expected != null) {
            assertThat(source).isNotBlank();
            assertThat(expected).matches("sha256:[a-f0-9]{64}");
            assertThat(System.getProperty("produs.exchange")).isNull();
            var tasks = mapper.readTree(Path.of(source).toFile()).required("behaviorConfig").required("managedTasks");
            assertThat(tasks.required("tasks")).hasSize(5);
            behavior.set("managedTasks", tasks);
        }
        var before = mapper.readTree(publish(behavior).behaviorConfigJson());
        var candidate = behavior.deepCopy();
        var profiles = candidate.withArray("/workflowAssistance/profiles");
        ((ObjectNode) profiles.get(0)).withArray("delegatedProfiles").add("adviser");
        var adviser = profiles.addObject().put("execution", "INTERNAL").put("id", "adviser")
            .put("name", "Adviser").put("purpose", "Discuss the supplied question.")
            .put("instructions", "Use only conversation context. Return your findings to the manager.");
        adviser.putArray("readActions");
        adviser.putArray("writeActions");
        var mixed = publish(candidate);
        var compiled = mapper.readTree(mixed.behaviorConfigJson());
        assertThat(compiled.required("managedTasks")).isEqualTo(before.required("managedTasks"));
        if (expected != null) assertThat(compiled.at("/managedTasks/contentHash").textValue()).isEqualTo(expected);
        var members = compiled.at("/workflowAssistance/compiled/profiles");
        assertThat(members.get(0).required("allowedActions")).isEmpty();
        assertThat(members.get(2).required("allowedActions")).isEmpty();
        assertThat(members.get(2).required("requiredScopes").toString()).isEqualTo("[\"specialist:workflow-adviser@1\"]");
        assertThat(members.get(1)).isEqualTo(before.at("/workflowAssistance/compiled/profiles/1"));
        export(mixed, "conversation.json");
    }

    @Test
    @EnabledIfSystemProperty(named = "produs.skills", matches = ".+")
    void approvedCatalogueChangesOnlyTasksAndExternalSpecialistsAreIndependent() throws Exception {
        var deployments = mock(DeploymentRepository.class);
        when(deployments.findById(deployment.getId())).thenReturn(Optional.of(deployment));
        var access = mock(DeploymentAccessService.class, RETURNS_DEEP_STUBS);
        when(access.summarizeAccess(deployment).canAdmin()).thenReturn(true);
        var directory = Path.of(System.getProperty("produs.skills"));
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(directory.resolve("catalog.json"))));
        var original = mapper.createObjectNode()
            .put("sourceRevision", "de1a7303034697070bad7a6f8f2795f581f0d824")
            .put("catalogDigest", "f339cebee3e0d3b578328b13fb2a8f515d1564124a94f4e32ceb53180321f902");
        var catalogues = List.<JsonNode>of(original,
            mapper.readTree(FIXTURES.resolve("engineering-methods.json").toFile()),
            mapper.readTree(FIXTURES.resolve("improvement-methods.json").toFile()),
            mapper.readTree(FIXTURES.resolve("product-methods.json").toFile()));
        // Approve only from an independent fixture, never from the directory under test.
        var selectedCatalogue = catalogues.stream().filter(item -> digest.equals(item.required("catalogDigest").asText()))
            .findFirst().orElseThrow(() -> new AssertionError("Unreviewed ProdUS catalogue: " + digest));
        var approved = new java.util.ArrayList<>(List.of("market-fit-assessment", "remediation-planning"));
        var review = new SkillPackageProperties.Review(directory,
            selectedCatalogue.required("sourceRevision").asText(), digest,
            "ProdUS", "Local fixture only", "synthetic-admin", "010.84 offline fixture",
            deployment.getCustomerId(), deployment.getTenantId(), approved);
        var skills = new ReviewedSkillCatalog(deployments, access, new SkillPackageProperties(List.of(review)));
        ReflectionTestUtils.setField(compiler, "skills", skills);
        var baseline = publish(behavior);
        var unbound = mapper.readTree(baseline.behaviorConfigJson());
        var candidate = behavior.deepCopy();
        var bindings = candidate.putArray(SkillBindings.FIELD);
        var options = skills.options(deployment.getId());
        assertThat(options).hasSize(approved.size());
        for (var option : options) {
            ObjectNode pin = option.deepCopy();
            bindings.add(pin.retain("targetKind", "target", "name", "version", "digest"));
        }
        var selected = skills.resolve(deployment, candidate);
        var reviewed = publish(candidate);
        compiler.requireRuntimeArtifactCompatible(version(reviewed));
        assertThat(publish(candidate).configHash()).isEqualTo(reviewed.configHash()).isNotEqualTo(baseline.configHash());
        var compiled = mapper.readTree(reviewed.behaviorConfigJson());
        if (selectedCatalogue != original) {
            assertThat(compiled.at("/managedTasks/contentHash"))
                .isEqualTo(pins.at(assess ? "/taskBundles/reviewed" : "/taskBundles/originalReviewed"));
        }
        assertThat(compiled.get("workflowAssistance")).isEqualTo(unbound.get("workflowAssistance"));
        assertThat(compiled.at("/managedTasks/tasks")).isEqualTo(unbound.at("/managedTasks/tasks"));
        assertThat(compiled.at("/managedTasks/contentHash")).isNotEqualTo(unbound.at("/managedTasks/contentHash"));
        var receipt = mapper.readTree(reviewed.compositionProvenanceJson()).required(SkillBindings.RELEASE);
        assertThat(receipt.required("bindings")).hasSize(approved.size());
        assertThat(receipt.has("workerMethods") || receipt.has("workerMethodMapDigest")).isFalse();
        assertThat(compiled.at("/workflowAssistance/compiled/profiles/1/external"))
            .isEqualTo(candidate.at("/workflowAssistance/profiles/1/external"));
        assertThat(selected.taskOverlays()).containsOnlyKeys("journey-interpret", "journey-plan");
        var expected = unbound.at("/managedTasks/compiled").deepCopy();
        for (var task : behavior.at("/managedTasks/tasks")) {
            var code = task.get("code").asText();
            String overlay = selected.taskOverlays().get(code);
            if (overlay == null) continue;
            for (var resource : expected.path("resources")) {
                if ("SpecialistPromptProfile".equals(resource.path("kind").asText())
                    && ("task-" + code).equals(resource.at("/metadata/name").asText())) {
                    var spec = (ObjectNode) resource.get("spec");
                    String base = task.get("instructions").asText();
                    spec.put("constraints", base + overlay + spec.get("constraints").asText().substring(base.length()));
                }
            }
        }
        assertThat(compiled.at("/managedTasks/compiled")).isEqualTo(expected);
        var restricted = candidate.deepCopy();
        restricted.withObject("/workflowAssistance/profiles/1/external").put("revision", 2);
        var changed = mapper.readTree(publish(restricted).behaviorConfigJson());
        assertThat(changed.get("managedTasks")).isEqualTo(compiled.get("managedTasks"));
        assertThat(changed.at("/workflowAssistance/contentHash")).isNotEqualTo(compiled.at("/workflowAssistance/contentHash"));
        assertThat(publish(behavior).configHash()).isEqualTo(baseline.configHash());
        var revoked = new ReviewedSkillCatalog(deployments, access, new SkillPackageProperties(List.of()));
        assertThatThrownBy(() -> revoked.verifyRelease(deployment, compiled, receipt)).isInstanceOf(ResponseStatusException.class);
        export(reviewed, "reviewed.json");
    }

    @Test void oldWorkerMethodListsCannotAuthorizeARelease() {
        for (int count : List.of(6, 26)) {
            var candidate = behavior.deepCopy();
            var pins = candidate.putArray(SkillBindings.FIELD);
            for (int i = 0; i < count; i++) {
                pins.addObject().put("targetKind", "WORKER_PHASE").put("target", "PHASE_" + i)
                    .put("name", "review-" + i).put("version", "1.0.0").put("digest", "a".repeat(64));
            }
            assertThatThrownBy(() -> SkillBindings.validateDraft(candidate)).isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> publish(candidate)).isInstanceOf(ResponseStatusException.class);
        }
    }

    private void export(DeploymentConfigCompiler.CompiledDeploymentVersion mixed, String name) throws Exception {
        String directory = System.getProperty("produs.exchange");
        if (directory != null && !directory.isBlank()) {
            var exchange = mapper.createObjectNode();
            exchange.set("manifest", mapper.readTree(mixed.manifestJson()));
            exchange.set("runtimeActions", new YAMLMapper().readTree(mixed.actionsArtifactYaml()));
            exchange.set("fixture", contract);
            Files.write(Path.of(directory, name), mapper.writeValueAsBytes(exchange), StandardOpenOption.CREATE_NEW);
        }
    }

    @Test void rejectsRecompiledToolDriftAndTamperedPublishedTaskSchema() throws Exception {
        var mixed = publish(behavior);
        var version = version(mixed);
        var changed = mapper.readTree(version.getBehaviorConfigJson());
        ((ObjectNode) changed.at("/managedTasks/compiled/tasks/0/outputSchema")).put("additionalProperties", true);
        version.setBehaviorConfigJson(changed.toString());
        assertThatThrownBy(() -> compiler.requireRuntimeArtifactCompatible(version))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("task bundle hash");

        var actions = mapper.readTree(draft.getActionsConfigJson());
        ((ObjectNode) actions.at("/actions/0/inputSchema")).put("additionalProperties", true);
        draft.setActionsConfigJson(actions.toString());
        assertThatThrownBy(() -> publish(behavior)).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("discovery schemas");
    }

    private DeploymentConfigCompiler.CompiledDeploymentVersion publish(ObjectNode candidate) {
        var validation = catalog.validate(candidate, deployment.getBehaviorType());
        assertThat(validation.valid()).as(validation.message()).isTrue();
        draft.setBehaviorConfigJson(candidate.toString());
        return compiler.compile(deployment, draft, "journey-v1", "Local journey qualification", false);
    }

    private DeploymentVersionEntity version(DeploymentConfigCompiler.CompiledDeploymentVersion compiled) {
        var version = new DeploymentVersionEntity();
        version.setId("journey-v1");
        version.setDeploymentId(deployment.getId());
        version.setEntityConfigContractVersion(EntityConfigContractService.CONTRACT_VERSION_V04);
        version.setAiFabricFrameworkVersion(compiler.frameworkVersion());
        version.setEntityConfigJson(draft.getEntityConfigJson());
        version.setEntityArtifactYaml(compiled.entityArtifactYaml());
        version.setProviderConfigJson(draft.getProviderConfigJson());
        version.setActionsConfigJson(draft.getActionsConfigJson());
        version.setActionsArtifactYaml(compiled.actionsArtifactYaml());
        version.setBehaviorConfigJson(compiled.behaviorConfigJson());
        version.setCompositionProvenanceJson(compiled.compositionProvenanceJson());
        version.setManifestJson(compiled.manifestJson());
        return version;
    }
}
