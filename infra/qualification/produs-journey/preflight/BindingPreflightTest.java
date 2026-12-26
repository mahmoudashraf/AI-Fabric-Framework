package com.ai.fabric.platform.backend.deployment.specialist;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.service.TaskClientProperties;
import com.ai.fabric.platform.backend.deployment.service.TaskClientProperties.Binding;
import com.ai.fabric.platform.backend.deployment.skills.BindingPreflight;
import com.ai.fabric.platform.backend.deployment.skills.ReviewedSkillCatalog;
import com.ai.fabric.platform.backend.deployment.skills.SkillBindings;
import com.ai.fabric.platform.backend.deployment.skills.SkillFixtures;
import com.ai.fabric.platform.backend.deployment.skills.SkillPackageProperties;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;

/** Native synthetic fixtures. Test files live only in the launcher's private build directory. */
public class BindingPreflightTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        var dir = Path.of(args[0]);
        var review = SkillFixtures.review(dir.resolve("AI-Skills"), "customer", "tenant", "2.1.3");
        var root = review.sourceDirectory().toString();
        var pins = BindingPreflight.run("pins", root, review.catalogDigest());
        assertThat(pins.get("skillBindings")).hasSize(2);
        var brain = JSON.createObjectNode().put("id", "brain").put("templateId", "business");
        brain.putObject("binding").put("customerId", "customer").put("tenantId", "tenant");
        var fixture = new ExternalWorkerBindingTest();
        var authored = (ObjectNode) new DeploymentBehaviorCatalogService(JSON).defaultConfig("CONVERSATIONAL");
        authored.set("managedTasks", SkillFixtures.behavior(review, true).get("managedTasks"));
        authored.withArray("/managedTasks/tasks").add(JSON.readTree(
            Path.of("../../infra/qualification/produs-journey/journey-assess.task.v1.json").toFile()));
        authored.set("workflowAssistance", (JsonNode) ReflectionTestUtils.getField(fixture, "config"));
        authored.setAll(pins);
        var draft = JSON.createObjectNode().put("deploymentId", "brain");
        draft.set("behaviorConfig", authored);
        ObjectNode registration = JSON.valueToTree(review);
        registration.put("sourceDirectory", "/in-container/AI-Skills");
        String[] inputs = {"check", root, file(dir, "review", registration), file(dir, "brain", brain), file(dir, "draft", draft)};
        var candidate = BindingPreflight.run(inputs);

        var catalog = new ReviewedSkillCatalog(null, null, new SkillPackageProperties(List.of(review)));
        ReviewedSkillCatalog.Selection selected = ReflectionTestUtils.invokeMethod(catalog, "lookup", "customer", "tenant", authored);
        var published = selected.compileTasks(new ManagedTaskCompiler(JSON), authored, null);
        published.set(SkillBindings.FIELD, SkillBindings.normalized(authored));
        ObjectNode workflow = ReflectionTestUtils.invokeMethod(fixture, "compile");
        published.set("workflowAssistance", workflow.get("workflowAssistance"));
        var receipt = selected.receipt(published);
        assertThat(candidate.at("/externalSpecialists/0").asText()).isEqualTo("repository-review");
        assertThat(receipt.has("workerMethodMapDigest")).isFalse();
        assertThat(candidate.get("taskBundleHash")).isEqualTo(receipt.get("taskBundleHash"));
        var manifest = JSON.createObjectNode().put("deploymentId", "brain").put("templateId", "business").put("versionId", "ver-test");
        manifest.set("actionsConfig", (JsonNode) ReflectionTestUtils.getField(fixture, "actions"));
        manifest.set("behaviorConfig", published);
        var provenance = manifest.putObject("compositionProvenance");
        provenance.set(SkillBindings.RELEASE, receipt);
        provenance.putObject("sectionHashes").put("skills", digest(receipt)).put("behavior", digest(published));
        var client = new Binding("brain", "customer", "tenant", "stage", receipt.get("taskBundleHash").asText(),
            List.of("journey-next", "journey-experiment", "journey-interpret", "journey-plan", "journey-assess"),
            "app:tasks", "issuer", "audience", "MANAGED_TASK_CLIENT_API_KEY_TEST", "MANAGED_TASK_CLIENT_SIGNING_KEY_TEST");
        checkRegistration(registration, client);
        String fingerprint = ReflectionTestUtils.invokeMethod(client, "fingerprint");
        var overview = JSON.createObjectNode().put("taskClientFingerprint", fingerprint);
        overview.putObject("managedTasks").put("enabled", true).put("ready", true).put("requiresTaskPool", true)
            .put("contractVersion", ManagedTaskCompiler.CONTRACT).put("contentHash", client.taskBundleHash())
            .set("tasks", published.at("/managedTasks/compiled/tasks"));
        overview.putObject("workflowAssistance").put("enabled", true).put("workerBound", true).put("ready", true)
            .put("entryPoint", "BUSINESS_CHAT").put("teamBound", true).put("contentHash", receipt.get("workflowBundleHash").asText())
            .put("assignmentBound", true).put("checkpointStore", "BRAIN_CHAT_DATABASE")
            .set("externalSpecialists", candidate.get("externalSpecialists"));
        String[] all = {inputs[0], root, inputs[2], inputs[3], inputs[4], file(dir, "manifest", manifest),
            file(dir, "client", JSON.valueToTree(client)), file(dir, "overview", overview)};
        assertThat(BindingPreflight.run(all).path("overviewMatched").booleanValue()).isTrue();

        reject(all, 2, r -> r.put("license", " "));
        reject(all, 2, r -> r.put("evaluation", "changed after publication"));
        reject(all, 2, r -> r.withArray("approvedSkills").remove(0));
        reject(all, 2, r -> r.withArray("approvedSkills").add("performance-review"));
        reject(all, 3, b -> b.withObject("/binding").put("tenantId", "different"));
        reject(all, 4, d -> d.withArray("/behaviorConfig/managedTasks/tasks").remove(4));
        reject(all, 4, d -> d.withObject("/behaviorConfig/workflowAssistance/profiles/1").put("id", "other"));
        reject(all, 4, d -> d.withArray("/behaviorConfig/skillBindings").remove(1));
        reject(all, 4, d -> d.withObject("/behaviorConfig/managedTasks").put("contentHash", "generated"));
        reject(all, 4, d -> d.withArray("/behaviorConfig/managedTasks/tasks/0/readActions").add("read"));
        reject(all, 4, d -> d.withObject("/behaviorConfig/managedTasks/tasks/2/inputSchema").put("title", "drift"));
        reject(all, 4, d -> d.withObject("/behaviorConfig/managedTasks/tasks/2").put("instructions", "x".repeat(7999)));
        reject(all, 5, m -> m.withObject("/behaviorConfig/managedTasks/compiled/tasks/0").put("name", "drift"));
        reject(all, 5, m -> m.withObject("/compositionProvenance/sectionHashes").put("skills", "0".repeat(64)));
        reject(all, 6, c -> c.put("taskBundleHash", "sha256:" + "a".repeat(64)));
        reject(all, 6, c -> c.put("subject", "app:review"));
        reject(all, 6, c -> c.put("targetProfileId", "wrong"));
        reject(all, 6, c -> c.withArray("codes").add(c.withArray("codes").remove(0)));
        reject(all, 7, o -> o.put("taskClientFingerprint", "unavailable"));
        reject(all, 7, o -> o.withObject("/managedTasks").put("requiresTaskPool", false));
        reject(all, 7, o -> o.withObject("/workflowAssistance").remove("externalSpecialists"));
        reject(all, 7, o -> o.withObject("/workflowAssistance").put("assignmentBound", false));
        reject(all, 7, o -> o.withObject("/workflowAssistance").put("checkpointStore", "UNAVAILABLE"));
        Files.writeString(review.sourceDirectory().resolve("remediation-planning/SKILL.md"), "changed");
        assertThatThrownBy(() -> BindingPreflight.run("pins", root, review.catalogDigest()))
            .isInstanceOf(IllegalArgumentException.class);
        System.out.println("PASS: synthetic pins, candidate, manifest, client, overview and rejection checks");
    }

    private static void checkRegistration(ObjectNode review, Binding client) throws Exception {
        // Only synthetic strings: no system properties, application config or actual environment.
        var settings = new HashMap<String, Object>();
        review.fields().forEachRemaining(f -> settings.put("PLATFORM_SKILLS_REVIEWS_0_" + f.getKey().toUpperCase(Locale.ROOT),
            f.getValue().isArray() ? String.join(",", JSON.convertValue(f.getValue(), String[].class)) : f.getValue().asText()));
        JSON.valueToTree(client).fields().forEachRemaining(f -> settings.put("PLATFORM_TASKCLIENT_BINDINGS_0_" + f.getKey().toUpperCase(Locale.ROOT),
            f.getValue().isArray() ? String.join(",", client.codes()) : f.getValue().asText()));
        var source = new SystemEnvironmentPropertySource("systemEnvironment", settings);
        var binder = new Binder(ConfigurationPropertySources.from(source));
        assertThat(binder.bind("platform.skills", SkillPackageProperties.class).get().reviews())
            .containsExactly(JSON.treeToValue(review, SkillPackageProperties.Review.class));
        assertThat(binder.bind("platform.task-client", TaskClientProperties.class).get().bindings()).containsExactly(client);
    }

    private static String file(Path dir, String name, JsonNode node) throws Exception {
        return Files.writeString(dir.resolve(name + ".json"), node.toString()).toString();
    }

    private static String digest(JsonNode value) throws Exception {
        var bytes = JSON.writer().with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .writeValueAsBytes(JSON.convertValue(value, Object.class));
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void reject(String[] inputs, int index, Consumer<ObjectNode> change) throws Exception {
        var file = Path.of(inputs[index]);
        var value = (ObjectNode) JSON.readTree(file.toFile());
        change.accept(value);
        var copy = inputs.clone();
        copy[index] = file(file.getParent(), "negative", value);
        assertThatThrownBy(() -> BindingPreflight.run(copy)).isInstanceOfAny(IllegalArgumentException.class,
            com.fasterxml.jackson.databind.JsonMappingException.class, org.springframework.web.server.ResponseStatusException.class);
    }
}
