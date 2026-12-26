package com.ai.fabric.platform.backend.deployment.specialist;

import com.ai.fabric.platform.backend.assistant.AuthoringNativeCapabilities;
import com.ai.fabric.platform.backend.assistant.ConfigurationAssistantTemplate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WorkflowAssistanceCompilerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkflowAssistanceCompiler compiler = new WorkflowAssistanceCompiler(mapper);
    private final ConfigurationAssistantTemplate template = new ConfigurationAssistantTemplate(mapper);
    @Test void conversationTeamHasOnlyDerivedManagerAuthorityAndInheritedLimits() throws Exception {
        var behavior = mapper.createObjectNode().put("type", "CONVERSATIONAL");
        var config = (ObjectNode) template.behavior().path("workflowAssistance").deepCopy();
        behavior.set("workflowAssistance", config);
        config.put("entryPoint", "BUSINESS_CHAT").put("managerMode", "DELEGATE_ONLY").put("defaultProfileId", "manager");
        config.putArray("taskBindings");
        var profiles = config.putArray("profiles");
        for (String id : java.util.List.of("manager", "applicant", "questions")) {
            var item = profiles.addObject().put("id", id).put("name", id).put("purpose", "Help with " + id).put("instructions", "Assist.");
            item.putArray("readActions"); item.putArray("writeActions");
            if (id.equals("manager")) item.putArray("delegatedProfiles").add("applicant").add("questions");
            else item.putArray("readActions").add("load");
            if (id.equals("applicant")) item.putArray("writeActions").add("save");
        }
        var authority = new SpecialistAssistanceCompiler.Authority(Map.of("load", Set.of("draft:read")), Set.of(),
            Map.of("save", Set.of("draft:save")));
        var provider = mapper.readTree("{\"conversationalAutonomy\":{\"enabled\":true,\"maxActionsPerSegment\":6}}");
        var compiled = compiler.compileBehavior(behavior, authority, provider).at("/workflowAssistance/compiled");
        assertThat(compiled.path("entryPoint").asText()).isEqualTo("BUSINESS_CHAT");
        assertThat(compiled.at("/profiles/0/allowedActions")).hasSize(2);
        assertThat(compiled.at("/profiles/2/allowedActions")).hasSize(1);
        assertThat(compiled.at("/policy/maxActionSteps").asInt()).isEqualTo(6);
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, authority, null)).hasMessageContaining("autonomous");
        var limits = (ObjectNode) provider.path("conversationalAutonomy");
        limits.put("defaultEnabled", false);
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, authority, provider)).hasMessageContaining("by default");
        limits.put("defaultEnabled", true);
        assertThat(compiler.compileBehavior(behavior, authority, provider).at("/workflowAssistance/compiled")).isEqualTo(compiled);
        ((ObjectNode) profiles.get(0)).putArray("writeActions").add("save");
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, authority, provider)).hasMessageContaining("manager");
    }
    @Test void backgroundTaskRequiresExactBusinessAuthorityAndCannotBorrowAuthoringOrWriteAccess() throws Exception {
        var behavior = goalBehavior();
        var config = (ObjectNode) behavior.path("workflowAssistance");
        config.put("entryPoint", "APPLICATION_TASK").put("defaultProfileId", "catalogue");
        config.withObject("/policy").put("maxWriteSteps", 0);
        var profile = config.putArray("profiles").addObject().put("id", "catalogue").put("name", "Catalogue")
            .put("purpose", "Review supplier items").put("instructions", "Compare the approved catalogue items.");
        profile.putArray("readActions").add("read_catalogue");
        profile.putArray("writeActions");
        var routes = config.putArray("taskBindings");
        var installed = new SpecialistAssistanceCompiler.Authority(Map.of("read_catalogue", Set.of("items:read")), Set.of(), Map.of());
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, installed)).hasMessageContaining("explicit task");
        routes.addObject().put("task", "CATALOGUE_REVIEW").put("profileId", "catalogue");
        var compiled = compiler.compileBehavior(behavior, installed).path("workflowAssistance");
        compiler.verifyCompiled(compiled.path("compiled"), compiled.path("contentHash").asText());
        assertThat(compiled.at("/compiled/entryPoint").asText()).isEqualTo("APPLICATION_TASK");
        assertThat(compiled.at("/compiled/profiles/0/requiredScopes").toString())
            .contains("workflow:execute", "items:read", "action:read_catalogue").doesNotContain("configuration:author");
        assertThat(compiled.at("/compiled/resources").toString()).contains("DISABLED");
        String export = System.getProperty("background.fixture.export");
        if (export != null) Files.writeString(Path.of(export), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(compiled));
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, authority())).hasMessageContaining("unconfigured READ");
        profile.putArray("writeActions").add("save");
        assertThatThrownBy(() -> compiler.validateConfiguration(behavior)).hasMessageContaining("positive write limit");
        config.withObject("/policy").put("maxWriteSteps", 1);
        var allowed = new SpecialistAssistanceCompiler.Authority(installed.readActionScopes(), Set.of(),
            Map.of("save", Set.of("items:write")));
        var catalogue = mapper.readTree("""
            {"actions":[{"name":"save","enabled":true,"accessMode":"WRITE_ONLY","anonymousAllowed":false,"requiresConfirmation":false}]}
            """);
        var routing = mapper.readTree("""
            {"actions":{"save":{"method":"POST","url":"https://supplier.example/save","idempotency-header":"Idempotency-Key"}}}
            """);
        var writing = compiler.compileBehavior(behavior, allowed, null, catalogue, routing).path("workflowAssistance");
        assertThat(writing.at("/compiled/writeReceivers/save").asText()).isEqualTo("https://supplier.example/save");
        assertThat(writing.at("/compiled/profiles/0/requiredScopes").toString()).contains("workflow:write","items:write","action:save");
        if (export != null) Files.writeString(Path.of(export + ".writes"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(writing));
        ((ObjectNode) routing.at("/actions/save")).put("url", "https://supplier.example/{id}");
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, allowed, null, catalogue, routing)).hasMessageContaining("fixed HTTPS");
        ((ObjectNode) catalogue.at("/actions/0")).put("requiresConfirmation", true);
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, allowed, null, catalogue, routing)).hasMessageContaining("confirmation");
        profile.putArray("writeActions");
        assertThatThrownBy(() -> compiler.validateConfiguration(behavior)).hasMessageContaining("zero write limit");
        config.withObject("/policy").put("maxWriteSteps", 0);
        profile.putArray("readActions").add("authoring_get_context");
        assertThatThrownBy(() -> compiler.compileBehavior(behavior, authority())).hasMessageContaining("business READ");
    }

    private SpecialistAssistanceCompiler.Authority authority() {
        return new SpecialistAssistanceCompiler.Authority(AuthoringNativeCapabilities.READS.stream()
            .collect(Collectors.toMap(n -> n, n -> Set.of("configuration:author"))), Set.of(),
            AuthoringNativeCapabilities.WRITES.stream().collect(Collectors.toMap(n -> n, n -> Set.of("configuration:author"))));
    }
    @Test void publishesNativeWriteProfilesAndTaskBindingsWithoutInference() throws Exception {
        var published = compiler.compileBehavior(template.behavior(), authority());
        var config = published.path("workflowAssistance");
        compiler.verifyCompiled(config.path("compiled"), config.path("contentHash").asText());
        assertThat(config.path("compiled").path("profiles")).hasSize(9);
        assertThat(config.at("/compiled/managedTeam/version").asInt()).isEqualTo(1);
        assertThat(config.at("/compiled/defaultProfileId").asText()).isEqualTo("setup");
        assertThat(config.at("/compiled/managerMode").asText()).isEqualTo("DELEGATE_ONLY");
        for (var entry : config.at("/compiled/profiles")) assertThat(entry.path("purpose").asText()).isNotBlank();
        assertThat(config.path("compiled").path("taskBindings")).hasSize(13);
        for (var resource : config.path("compiled").path("resources")) {
            if (!"Specialist".equals(resource.path("kind").asText())) continue;
            assertThat(resource.at("/spec/execution/strategy").asText()).isEqualTo("BOUNDED_ITERATIVE");
            boolean guide = "workflow-guide".equals(resource.at("/metadata/name").asText());
            assertThat(resource.at("/spec/execution/writePolicy").asText()).isEqualTo(guide ? "DISABLED" : "ACTION_POLICY");
            assertThat(resource.at("/spec/execution/workflow/maxWrites").asInt()).isEqualTo(guide ? 0 : 3);
            assertThat(resource.at("/spec/conversation/recordValidatedTurns").asBoolean()).isFalse();
            assertThat(resource.at("/spec/capabilities/retrieval/enabled").asBoolean()).isFalse();
            assertThat(resource.at("/spec/capabilities/actions/proposableWrites")).hasSize(guide ? 0 : 2);
        }
        assertThat(compiler.serialized(config.path("compiled")).getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(WorkflowAssistanceCompiler.MAX_BYTES);
        String export = System.getProperty("workflow.fixture.export");
        if (export != null) Files.writeString(Path.of(export), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(config));
    }
    @Test void disabledAndAbsentConfigurationDoNotChangeExistingSpecialists() {
        var ordinary = mapper.createObjectNode().put("type", "CONVERSATIONAL");
        assertThat(compiler.compileBehavior(ordinary, null)).isEqualTo(ordinary);
        ordinary.putObject("workflowAssistance").put("enabled", false);
        assertThat(compiler.compileBehavior(ordinary, null)).isEqualTo(ordinary);
    }
    @Test void everyWorkerTreatsAReceiptAsOneStepRatherThanTheWholeRequestedOutcome() {
        var config = template.behavior().path("workflowAssistance");
        for (var profile : config.path("profiles")) {
            if ("setup".equals(profile.path("id").asText())) {
                assertThat(profile.path("instructions").asText()).contains("Do not repeat a verified effect", "Review all requested items");
                continue;
            }
            assertThat(profile.path("instructions").asText()).contains("Continue remaining authorized draft steps",
                "A receipt completes its own step, not necessarily the whole request",
                "Preserve user-requested intermediate saves and readbacks as separate tool operations",
                "use authoring_get_work_status to inspect the actual operation receipts");
        }
        var api = java.util.stream.StreamSupport.stream(config.path("profiles").spliterator(), false)
            .filter(profile -> "api".equals(profile.path("id").asText())).findFirst().orElseThrow();
        assertThat(api.path("instructions").asText()).contains("not a stopping rule for multi-step requests",
            "Do not put the second edit's value into the initial save",
            "Preview-only preparation still requires building supported candidate changes",
            "Never call authoring_update_draft in preview-only mode");
        assertThat(config.path("policy").path("maxWriteSteps").asInt()).isEqualTo(3);
    }
    @Test void installedAuthorityCannotBeManufacturedByTheManifest() {
        assertThatThrownBy(() -> compiler.compileBehavior(template.behavior(), new SpecialistAssistanceCompiler.Authority(Map.of(), Set.of(), Map.of())))
            .hasMessageContaining("unconfigured READ");
        var config = boundedBehavior();
        ((ObjectNode) config.at("/workflowAssistance/profiles/0")).putArray("readActions").add("unregistered_admin_tool");
        assertThatThrownBy(() -> compiler.compileBehavior(config, authority())).hasMessageContaining("unconfigured READ");
    }
    @Test void publicationRejectsUnboundedPolicyAndCrossAccessAliases() {
        var config = boundedBehavior();
        ((ObjectNode) config.at("/workflowAssistance/policy")).put("maxWriteSteps", 4);
        assertThatThrownBy(() -> compiler.validateConfiguration(config)).hasMessageContaining("maxWriteSteps");
        var invalid = boundedBehavior();
        ((ObjectNode) invalid.at("/workflowAssistance/profiles/0")).putArray("writeActions").add("authoring_get_context");
        assertThatThrownBy(() -> compiler.validateConfiguration(invalid)).hasMessageContaining("both READ and WRITE");
    }
    @Test void editableInstructionChangesAffectPublishedHashWithoutChangingCapabilities() {
        var config = template.behavior(); var before = compiler.compileBehavior(config, authority());
        ((ObjectNode) config.at("/workflowAssistance/profiles/0")).put("instructions", "Explain the actual operations before finishing.");
        var after = compiler.compileBehavior(config, authority());
        assertThat(after.at("/workflowAssistance/contentHash")).isNotEqualTo(before.at("/workflowAssistance/contentHash"));
        assertThat(after.at("/workflowAssistance/compiled/profiles")).isEqualTo(before.at("/workflowAssistance/compiled/profiles"));
        assertThatThrownBy(() -> compiler.verifyCompiled(after.at("/workflowAssistance/compiled"), before.at("/workflowAssistance/contentHash").asText()))
            .hasMessageContaining("invalid");
    }
    @Test void generatedFieldsAreRecompiledNotTrustedFromTheDraft() {
        var config = template.behavior();
        ((ObjectNode) config.path("workflowAssistance")).put("contentHash", "forged").putObject("compiled").put("forged", true);
        var result = compiler.compileBehavior(config, authority());
        assertThat(result.at("/workflowAssistance/compiled/forged").isMissingNode()).isTrue();
        assertThat(result.at("/workflowAssistance/contentHash").asText()).startsWith("sha256:");
    }
    @Test void goalSegmentsCompileWithFiniteLifetimeAndPinnedProfileDelegation() {
        var behavior = goalBehavior();
        var config = (ObjectNode) behavior.path("workflowAssistance");
        ((ObjectNode) config.path("policy")).put("maxCorrections", 8).put("maxModelCalls", 64).put("maxActionSteps", 64).put("maxWriteSteps", 32);
        var setup = profile(config, "setup"); setup.putArray("delegatedProfiles").add("api").add("responses");
        var compiled = compiler.compileBehavior(behavior, authority());
        var bundle = compiled.at("/workflowAssistance/compiled");
        assertThat(bundle.at("/goal/maxElapsedSeconds").asInt()).isEqualTo(86400);
        var resource = java.util.stream.StreamSupport.stream(bundle.path("resources").spliterator(), false)
            .filter(r -> "Specialist".equals(r.path("kind").asText()) && "workflow-setup".equals(r.at("/metadata/name").asText())).findFirst().orElseThrow();
        assertThat(resource.at("/spec/execution/workflow/goal/enabled").asBoolean()).isTrue();
        assertThat(resource.at("/spec/execution/workflow/goal/maxElapsed").asText()).isEqualTo("PT86400S");
        assertThat(resource.at("/spec/execution/workflow/goal/delegatedProfiles")).hasSize(2);
        assertThat(resource.at("/spec/execution/workflow/maxCorrections").asInt()).isEqualTo(8);
        var publishedSetup = java.util.stream.StreamSupport.stream(bundle.path("profiles").spliterator(), false)
            .filter(r -> "setup".equals(r.path("id").asText())).findFirst().orElseThrow();
        assertThat(publishedSetup.path("requiredScopes").toString()).contains("specialist:workflow-api@1", "specialist:workflow-responses@1");
        assertThat(publishedSetup.path("allowedActions")).hasSize(AuthoringNativeCapabilities.READS.size() + AuthoringNativeCapabilities.WRITES.size());
    }
    @Test void boundedModeDoesNotInheritGoalPolicyCeilings() {
        var behavior = boundedBehavior();
        ((ObjectNode) behavior.at("/workflowAssistance/policy")).put("maxCorrections", 8);
        assertThatThrownBy(() -> compiler.validateConfiguration(behavior)).hasMessageContaining("maxCorrections");
        assertThat(WorkflowAssistanceCompiler.goalEnabled(behavior)).isFalse();
    }
    @Test void disablingGoalsPreservesConfiguredDelegationWithoutGrantingItToBoundedExecution() {
        var behavior = legacyTeam();
        profile((ObjectNode) behavior.path("workflowAssistance"), "setup").put("instructions", "x".repeat(8000));
        ((ObjectNode) behavior.at("/workflowAssistance/goal")).put("enabled", false);
        ((ObjectNode) behavior.at("/workflowAssistance/policy")).put("maxActionSteps", 64).put("maxWriteSteps", 32)
            .put("maxModelCalls", 64).put("maxCorrections", 8).put("deadlineSeconds", 140);
        var compiled = compiler.compileBehavior(behavior, authority());
        assertThat(profile((ObjectNode) compiled.path("workflowAssistance"), "setup").path("delegatedProfiles")).hasSize(8);
        assertThat(compiled.at("/workflowAssistance/policy")).isEqualTo(behavior.at("/workflowAssistance/policy"));
        var bundle = compiled.at("/workflowAssistance/compiled");
        assertThat(bundle.at("/policy/maxActionSteps").asInt()).isEqualTo(8);
        assertThat(bundle.at("/policy/maxWriteSteps").asInt()).isEqualTo(3);
        assertThat(bundle.at("/policy/maxModelCalls").asInt()).isEqualTo(16);
        assertThat(bundle.at("/policy/maxCorrections").asInt()).isEqualTo(2);
        assertThat(bundle.at("/policy/deadlineSeconds").asInt()).isEqualTo(120);
        assertThat(WorkflowAssistanceCompiler.extendedBundleRequired(compiled)).isTrue();
        var requirements = new com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService(mapper).releaseRequirements(compiled);
        assertThat(requirements.capabilities()).contains(WorkflowAssistanceCompiler.EXTENDED_BUNDLE_CAPABILITY)
            .doesNotContain(WorkflowAssistanceCompiler.GOAL_CAPABILITY, "workflow-goal-profile-delegation-v1");
        for (var entry : bundle.path("profiles")) {
            assertThat(entry.path("delegatedProfiles")).isEmpty();
            assertThat(entry.path("requiredScopes").toString()).doesNotContain("specialist:workflow-foreign");
            assertThat(java.util.stream.StreamSupport.stream(entry.path("requiredScopes").spliterator(), false)
                .filter(scope -> scope.asText().startsWith("specialist:")).count()).isOne();
        }
        for (var resource : bundle.path("resources")) if ("Specialist".equals(resource.path("kind").asText())) {
            assertThat(resource.at("/spec/execution/workflow/goal").isMissingNode()).isTrue();
            assertThat(resource.at("/spec/execution/workflow/maxModelCalls").asInt()).isEqualTo(16);
            assertThat(resource.at("/spec/execution/workflow/maxCorrections").asInt()).isEqualTo(2);
        }
    }
    @Test void goalPolicyCannotRemoveFiniteLifetimeOrIntroduceUnknownProfiles() {
        var invalid = goalBehavior();
        ((ObjectNode) invalid.at("/workflowAssistance/goal")).put("maxElapsedSeconds", -1);
        assertThatThrownBy(() -> compiler.validateConfiguration(invalid)).hasMessageContaining("maxElapsedSeconds");
        var unknown = goalBehavior(); profile((ObjectNode) unknown.path("workflowAssistance"), "setup").putArray("delegatedProfiles").add("foreign");
        assertThatThrownBy(() -> compiler.validateConfiguration(unknown)).hasMessageContaining("existing different");
        var recursive = goalBehavior(); profile((ObjectNode) recursive.path("workflowAssistance"), "setup").putArray("delegatedProfiles").add("setup");
        assertThatThrownBy(() -> compiler.validateConfiguration(recursive)).hasMessageContaining("existing different");
    }
    @Test void delegatedProfileCannotEscalateReadOnlyGoalOwner() {
        var behavior = goalBehavior();
        profile((ObjectNode) behavior.path("workflowAssistance"), "guide").putArray("delegatedProfiles").add("api");
        assertThatThrownBy(() -> compiler.validateConfiguration(behavior)).hasMessageContaining("cannot widen");
    }
    @Test void startupBundleRemainsBoundedBelowTheEncodedEnvironmentLimit() {
        var oversized = goalBehavior();
        oversized.at("/workflowAssistance/profiles").forEach(profile ->
            ((ObjectNode) profile).put("instructions", "\u20ac".repeat(8000)));
        assertThatThrownBy(() -> compiler.compileBehavior(oversized, authority())).hasMessageContaining("bundle size limit");
        assertThat(4 * ((WorkflowAssistanceCompiler.MAX_BYTES + 2) / 3)
            + "LOOMAI_WORKFLOW_ASSISTANCE_BUNDLE_BASE64=".length() + 1).isLessThan(131072);
    }
    private ObjectNode legacyTeam() {
        var result = template.behavior();
        var config = (ObjectNode) result.path("workflowAssistance");
        config.remove(java.util.List.of("managedTeam", "managerMode"));
        config.put("defaultProfileId", "guide");
        for (var key : java.util.List.of("readActions", "writeActions"))
            profile(config, "setup").set(key, profile(config, "api").path(key).deepCopy());
        return result;
    }
    private ObjectNode boundedBehavior() {
        var result = legacyTeam(); var config = (ObjectNode) result.path("workflowAssistance");
        config.remove("goal"); ((ObjectNode) config.path("policy")).put("maxCorrections", 2);
        config.path("profiles").forEach(p -> ((ObjectNode) p).remove("delegatedProfiles"));
        return result;
    }
    private ObjectNode goalBehavior() {
        var result = boundedBehavior();
        ((ObjectNode) result.path("workflowAssistance")).putObject("goal").put("enabled", true)
            .put("maxElapsedSeconds", 86400).put("continuationDelaySeconds", 1)
            .put("maxConsecutiveNoProgress", 8).put("maxConsecutivePlannerFailures", 4);
        return result;
    }
    private ObjectNode profile(ObjectNode config, String id) {
        return (ObjectNode) java.util.stream.StreamSupport.stream(config.path("profiles").spliterator(), false)
            .filter(p -> id.equals(p.path("id").asText())).findFirst().orElseThrow();
    }
}
