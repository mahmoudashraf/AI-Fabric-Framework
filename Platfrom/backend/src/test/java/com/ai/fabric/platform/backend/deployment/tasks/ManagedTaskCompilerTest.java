package com.ai.fabric.platform.backend.deployment.tasks;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceCompiler;
import com.ai.fabric.platform.backend.deployment.specialist.SpecialistAssistanceFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class ManagedTaskCompilerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ManagedTaskCompiler compiler = new ManagedTaskCompiler(mapper);

    static ObjectNode behavior(ObjectMapper mapper) throws Exception {
        return ManagedTaskFixtures.behavior(mapper);
    }

    @Test
    void limitsFinalProfileIncludingPolicyAndOutputPrefix() throws Exception {
        var source = behavior(mapper);
        var task = (ObjectNode) source.at("/managedTasks/tasks/0");
        task.put("instructions", "a".repeat(7664));
        var profile = resource(compiler.compileBehavior(source, null).at("/managedTasks/compiled"), "Specialist");
        assertThat(profile.at("/spec/execution/writePolicy").asText()).isEqualTo("DISABLED");
        task.put("instructions", "a".repeat(7665));
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).hasMessageContaining("constraints limit by 1");
        task.put("instructions", "Assess.");
        var output = (ObjectNode) task.path("outputSchema");
        output.put("description", "");
        int available = 8000 - "Return only valid JSON satisfying this exact result schema: ".length() - compiler.serialized(output).length();
        output.put("description", "x".repeat(available));
        compiler.compileBehavior(source, null);
        output.put("description", "x".repeat(available + 1));
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).hasMessageContaining("outputContract limit by 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"status", "start", "steer", "cancel", "worker_record_proposal"})
    void pausedWorkerStillOwnsItsCommands(String command) throws Exception {
        var source = behavior(mapper);
        source.putObject("workflowAssistance").put("entryPoint", "BUSINESS_CHAT").put("enabled", false)
            .putArray("profiles").addObject().put("id", "repository-review").put("execution", "EXTERNAL").putObject("external").put("statusAction", "status").put("startAction", "start")
            .put("steerAction", "steer").put("cancelAction", "cancel");
        var task = (ObjectNode) source.at("/managedTasks/tasks/0");
        task.withArray("status".equals(command) ? "readActions" : "writeActions").add(command);
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).hasMessageContaining("reserved for the approved workflow");
    }

    @Test
    void compilesPureInputTasksWithoutVectorOrInstallationRequirements() throws Exception {
        JsonNode source = behavior(mapper);
        JsonNode result = compiler.compileBehavior(source, null);
        JsonNode bundle = result.at("/managedTasks/compiled");
        assertThat(bundle.path("resources")).hasSize(4);
        assertThat(bundle.at("/tasks/0/specialistRef").asText()).isEqualTo("task-assess-request@1");
        assertThat(bundle.at("/tasks/0/requiredScopes").toString()).isEqualTo("[\"specialist:task-assess-request@1\"]");
        JsonNode specialist = resource(bundle, "Specialist");
        assertThat(specialist.at("/spec/mode").asText()).isEqualTo("resolver");
        assertThat(specialist.at("/spec/execution/writePolicy").asText()).isEqualTo("DISABLED");
        assertThat(specialist.at("/spec/capabilities/retrieval/enabled").asBoolean()).isFalse();
        assertThat(specialist.at("/spec/conversation/interactionCapability").asText()).isEqualTo("NON_INTERACTIVE");
        assertThat(specialist.at("/spec/input/contextPointers").toString()).isEqualTo("[\"/taskInput\"]");
        compiler.verifyCompiled(bundle, result.at("/managedTasks/contentHash").asText());
        assertThat(source.at("/managedTasks/compiled").isMissingNode()).isTrue();
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/managed-tasks-fixture.json"), compiler.serialized(bundle));
    }

    @Test
    void stableHashIncludesInstructionsAndNeverTrustsClientCompiledResources() throws Exception {
        ObjectNode source = behavior(mapper);
        String original = compiler.compileBehavior(source, null).at("/managedTasks/contentHash").asText();
        ((ObjectNode) source.path("managedTasks")).putObject("compiled").put("malicious", true);
        ((ObjectNode) source.path("managedTasks")).put("contentHash", "forged");
        assertThat(compiler.compileBehavior(source, null).at("/managedTasks/contentHash").asText()).isEqualTo(original);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).put("instructions", "Return a concise structured recommendation.");
        assertThat(compiler.compileBehavior(source, null).at("/managedTasks/contentHash").asText()).isNotEqualTo(original);
    }

    @Test
    void textOutputHasARealStringProjectionContract() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).put("outputMode", "TEXT").remove("outputSchema");
        JsonNode bundle = compiler.compileBehavior(source, null).at("/managedTasks/compiled");
        assertThat(bundle.at("/tasks/0/outputSchema/properties/answer/type").asText()).isEqualTo("string");
        assertThat(resource(bundle, "Specialist").at("/spec/output/conversationTextPointer").asText()).isEqualTo("/answer");
    }

    @Test
    void explicitReadWithoutVectorsUsesOnlyInstalledReadAuthority() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).putArray("readActions").add("get_account");
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).isInstanceOf(ResponseStatusException.class);
        JsonNode bundle = compiler.compileBehavior(source, new SpecialistAssistanceCompiler.Authority(Map.of("get_account", Set.of("account:read")), Set.of()))
            .at("/managedTasks/compiled");
        assertThat(resource(bundle, "Specialist").at("/spec/mode").asText()).isEqualTo("executor");
        assertThat(resource(bundle, "Specialist").at("/spec/capabilities/retrieval/enabled").asBoolean()).isFalse();
        assertThat(bundle.at("/tasks/0/requiredScopes").toString()).contains("account:read", "action:get_account").doesNotContain("vector:");
    }

    @Test
    void knowledgeDoesNotGrantUnrelatedCollections() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).putArray("vectorSpaces").add("approved-guide");
        assertThatThrownBy(() -> compiler.compileBehavior(source, new SpecialistAssistanceCompiler.Authority(Map.of(), Set.of("foreign-guide"))))
            .isInstanceOf(ResponseStatusException.class);
        JsonNode bundle = compiler.compileBehavior(source, new SpecialistAssistanceCompiler.Authority(Map.of(), Set.of("approved-guide", "unrelated")))
            .at("/managedTasks/compiled");
        assertThat(bundle.at("/tasks/0/requiredScopes").toString()).contains("vector:approved-guide").doesNotContain("unrelated");
    }

    @Test
    void writeTaskUsesExistingActionPolicyWithoutRequiringVectorsOrInventingConfirmation() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).putArray("writeActions").add("update_preference");
        var authority = new SpecialistAssistanceCompiler.Authority(Map.of(), Set.of(), Map.of("update_preference", Set.of("preferences:write")));
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).hasMessageContaining("WRITE");
        var compiled = compiler.compileBehavior(source, authority);
        var bundle = compiled.at("/managedTasks/compiled");
        var specialist = resource(bundle, "Specialist");
        assertThat(specialist.at("/spec/execution/writePolicy").asText()).isEqualTo("ACTION_POLICY");
        assertThat(specialist.at("/spec/grounding/requirement").asText()).isEqualTo("NONE");
        assertThat(specialist.at("/spec/capabilities/actions/proposableWrites").toString()).isEqualTo("[\"update_preference\"]");
        assertThat(bundle.at("/tasks/0/requiredScopes").toString()).contains("preferences:write", "action:update_preference");
        assertThat(bundle.toString()).doesNotContain("confirmationRequired");
        assertThat(new DeploymentBehaviorCatalogService(mapper).releaseRequirements(source).capabilities())
            .contains(ManagedTaskCompiler.EXTENDED_CAPABILITY);
        assertThat(ManagedTaskCompiler.requiresReceipts(compiled, mapper.readTree("{\"actions\":[{\"name\":\"update_preference\",\"confirmationRequired\":false}]}"))).isFalse();
        assertThat(ManagedTaskCompiler.requiresReceipts(compiled, mapper.readTree("{\"actions\":[{\"name\":\"update_preference\",\"confirmationRequired\":true}]}"))).isTrue();
        Files.writeString(Path.of("target/managed-tasks-write-fixture.json"), compiler.serialized(bundle));
    }

    @Test
    void taskCannotRelabelReadAuthorityAsWriteOrSelectUnknownCapabilities() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).putArray("writeActions").add("get_account");
        assertThatThrownBy(() -> compiler.compileBehavior(source, new SpecialistAssistanceCompiler.Authority(Map.of("get_account", Set.of()), Set.of())))
            .hasMessageContaining("WRITE");
        ((ObjectNode) source.at("/managedTasks/tasks/0")).putArray("readActions").add("get_account");
        assertThatThrownBy(() -> compiler.compileBehavior(source, new SpecialistAssistanceCompiler.Authority(Map.of("get_account", Set.of()), Set.of(), Map.of("get_account", Set.of()))))
            .hasMessageContaining("both READ and WRITE");
    }

    @Test
    void referenceReusesPublishedSpecialistSchemasAndScopesWithoutDuplicatingResources() throws Exception {
        ObjectNode source = SpecialistAssistanceFixtures.behavior(mapper);
        ((ObjectNode) source.path("specialistAssistance")).withArray("resolutions").removeAll();
        source.set("managedTasks", mapper.readTree("""
            {"enabled":true,"tasks":[{"code":"check-account","name":"Check account","description":"Run the configured account specialist.",
             "specialistRef":"assist-area-account@1","deadlineSeconds":45}]}
            """));
        source = new SpecialistAssistanceCompiler(mapper).compileBehavior(source, SpecialistAssistanceFixtures.authority());
        var result = compiler.compileBehavior(source, SpecialistAssistanceFixtures.authority());
        var bundle = result.at("/managedTasks/compiled");
        assertThat(bundle.path("resources")).isEmpty();
        assertThat(bundle.at("/tasks/0/inputBinding").asText()).isEqualTo("DIRECT");
        assertThat(bundle.at("/tasks/0/inputSchema/properties/question/type").asText()).isEqualTo("string");
        assertThat(bundle.at("/tasks/0/outputSchema/properties/summary/type").asText()).isEqualTo("string");
        assertThat(bundle.at("/tasks/0/requiredScopes").toString()).contains("action:get_account_status", "account:read").doesNotContain("vector:product-guide");
        assertThat(bundle.at("/tasks/0/referenceBundleHash")).isEqualTo(source.at("/specialistAssistance/contentHash"));
        assertThatThrownBy(() -> {
            var changed = result.deepCopy();
            ((ObjectNode) changed.at("/managedTasks/tasks/0")).put("instructions", "Override specialist instructions");
            compiler.compileBehavior(changed, SpecialistAssistanceFixtures.authority());
        }).hasMessageContaining("owns its instructions");
        Files.writeString(Path.of("target/managed-tasks-reference-fixture.json"), compiler.serialized(bundle));
        Files.writeString(Path.of("target/managed-tasks-reference-assistance-fixture.json"), compiler.serialized(source.at("/specialistAssistance/compiled")));
        var mixed = source.deepCopy();
        mixed.putObject("workflowAssistance").put("entryPoint", "BUSINESS_CHAT").putArray("profiles").addObject().put("id", "repository-review").put("execution", "EXTERNAL").putObject("external")
            .put("statusAction", "get_account_status");
        assertThatThrownBy(() -> compiler.compileBehavior(mixed, SpecialistAssistanceFixtures.authority()))
            .hasMessageContaining("reserved for the approved workflow");
    }

    @Test
    void referenceCannotPointToArbitraryRuntimeSpecialistsOrChains() throws Exception {
        ObjectNode source = SpecialistAssistanceFixtures.behavior(mapper);
        source.set("managedTasks", mapper.readTree("""
            {"enabled":true,"tasks":[{"code":"check-account","name":"Check account","description":"Run the specialist.",
             "specialistRef":"assist-chain-investigate@1","deadlineSeconds":45}]}
            """));
        var compiled = new SpecialistAssistanceCompiler(mapper).compileBehavior(source, SpecialistAssistanceFixtures.authority());
        assertThatThrownBy(() -> compiler.compileBehavior(compiled, SpecialistAssistanceFixtures.authority())).hasMessageContaining("configured specialist");
        ((ObjectNode) compiled.at("/managedTasks/tasks/0")).put("specialistRef", "foreign-runtime@1");
        assertThatThrownBy(() -> compiler.compileBehavior(compiled, SpecialistAssistanceFixtures.authority())).hasMessageContaining("configured specialist");
    }

    @Test
    void humanReviewIsAnExplicitExistingBrainCapabilityNotAMandatoryWriteGate() throws Exception {
        ObjectNode source = behavior(mapper);
        var task = (ObjectNode) source.at("/managedTasks/tasks/0");
        task.put("confirmationMode", "HUMAN_REVIEW");
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).hasMessageContaining("Enable Human review");
        source.withArray("executionExtensions").add("HUMAN_REVIEW");
        assertThat(compiler.compileBehavior(source, null).at("/managedTasks/compiled/tasks/0/confirmationMode").asText()).isEqualTo("HUMAN_REVIEW");
    }

    @Test
    void preservesLocalDefinitionReferencesInsideWrappedTaskInput() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).set("inputSchema", mapper.readTree("""
            {"type":"object","$defs":{"label":{"type":"string"}},"properties":{"label":{"$ref":"#/$defs/label"}}}
            """));
        JsonNode compiled = compiler.compileBehavior(source, null).at("/managedTasks/compiled");
        assertThat(resource(compiled, "SpecialistSchema").at("/spec/schema/properties/taskInput/properties/label/$ref").asText())
            .isEqualTo("#/properties/taskInput/$defs/label");
        assertThat(compiled.at("/tasks/0/inputSchema/properties/label/$ref").asText()).isEqualTo("#/$defs/label");
    }

    @Test
    void schemaKeywordsInPropertyNamesOrExampleValuesDoNotBecomeConfigurationInstructions() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0")).set("inputSchema", mapper.readTree("""
            {"type":"object","properties":{"$id":{"type":"string"}},"default":{"$id":"literal-data"}}
            """));
        JsonNode bundle = compiler.compileBehavior(source, null).at("/managedTasks/compiled");
        assertThat(bundle.at("/tasks/0/inputSchema/default/$id").asText()).isEqualTo("literal-data");
        assertThat(resource(bundle, "SpecialistSchema").at("/spec/schema/properties/taskInput/properties/$id/type").asText()).isEqualTo("string");
    }

    @ParameterizedTest
    @ValueSource(strings = {"$ref", "$dynamicRef", "$recursiveRef", "$id"})
    void rejectsNetworkOrDynamicSchemaResolution(String keyword) throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0/inputSchema")).put(keyword, "https://private.example/schema");
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rejectsMalformedSchemaAndUnsupportedExecutionOverrides() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.at("/managedTasks/tasks/0/inputSchema")).put("required", true);
        assertThatThrownBy(() -> compiler.compileBehavior(source, null)).isInstanceOf(ResponseStatusException.class);
        ObjectNode changed = behavior(mapper);
        ((ObjectNode) changed.at("/managedTasks/tasks/0")).put("provider", "unconfigured");
        assertThatThrownBy(() -> compiler.compileBehavior(changed, null)).isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unsupported");
    }

    @Test
    void disabledTasksDoNotEmitExecutableResources() throws Exception {
        ObjectNode source = behavior(mapper);
        ((ObjectNode) source.path("managedTasks")).put("enabled", false).putObject("compiled");
        assertThat(compiler.compileBehavior(source, null).at("/managedTasks/compiled").isMissingNode()).isTrue();
    }

    @Test
    void capabilityRequirementsDoNotConvertConversationalBehaviorOrRequireADatabase() throws Exception {
        var requirements = new DeploymentBehaviorCatalogService(mapper).releaseRequirements(behavior(mapper));
        assertThat(requirements.capabilities()).contains(ManagedTaskCompiler.CAPABILITY);
        assertThat(requirements.endpointClasses()).contains("managed-task-execute");
        assertThat(requirements.behaviorType()).isEqualTo("CONVERSATIONAL");
        assertThat(requirements.migrationIds()).doesNotContain("loomai-smart-brain-operation-v1");
        assertThat(requirements.capabilityManifestRequired()).isTrue();
    }

    private JsonNode resource(JsonNode bundle, String kind) {
        for (JsonNode resource : bundle.path("resources")) if (kind.equals(resource.path("kind").asText())) return resource;
        throw new AssertionError(kind);
    }
}
