package com.ai.fabric.runtime.tasks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Set;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfSystemProperty(named = "produs.exchange", matches = ".+")
class ProdusJourneyActionsTest {
    @ParameterizedTest
    @ValueSource(strings = {"publication.json", "reviewed.json"})
    void explanationsAndActionChoicesMatchOwnerTasks(String name) throws Exception {
        var mapper = new ObjectMapper();
        var file = Path.of(System.getProperty("produs.exchange"), name);
        var publication = mapper.readTree(file.toFile());
        var config = publication.at("/manifest/behaviorConfig/managedTasks");
        var bytes = mapper.writeValueAsBytes(config.required("compiled"));
        var bundle = new ManagedTasksBundle(mapper, Base64.getEncoder().encodeToString(bytes),
            config.required("contentHash").asText());
        var fixture = publication.required("fixture");
        for (var task : bundle.tasks()) {
            var example = (ObjectNode) fixture.required("outputs").required(task.code()).deepCopy();
            // ProdUS declines longer explanations instead of saving a truncated draft.
            bundle.validateOutput(task, example.deepCopy().put("why", "x".repeat(1200)));
            bundle.validateOutput(task, example.deepCopy().put("why", "\uD83D\uDCA1".repeat(600)));
            for (int length : new int[]{1201, 1291}) {
                var tooLong = example.deepCopy().put("why", "x".repeat(length));
                assertThatThrownBy(() -> bundle.validateOutput(task, tooLong))
                        .as("%s must withhold a %d-character explanation", task.code(), length)
                        .isInstanceOf(IllegalArgumentException.class);
            }
            if (task.code().equals("journey-next")) continue; // Depends on owner history.
            boolean assessment = task.code().equals("journey-assess");
            if (assessment) {
                verifyAssessment(bundle, task, (ObjectNode) fixture.required("inputs").required(task.code()), example);
            }
            var available = assessment ? Set.of("hold", "request-evidence")
                : Set.of("hold", "request-evidence", example.required("nextAction").asText());
            for (var action : fixture.at("/input/available")) {
                example.put("nextAction", action.asText());
                if (available.contains(action.asText())) {
                    bundle.validateOutput(task, example);
                } else {
                    assertThatThrownBy(() -> bundle.validateOutput(task, example))
                        .as("%s must not offer %s", task.code(), action.asText())
                        .isInstanceOf(IllegalArgumentException.class);
                }
            }
        }
    }

    private void verifyAssessment(ManagedTasksBundle bundle, ManagedTasksBundle.Task task,
                                  ObjectNode input, ObjectNode output) {
        for (var topic : Set.of("demand", "alternative", "costs")) {
            bundle.validateInput(task, input.deepCopy().put("topic", topic));
            bundle.validateOutput(task, output.deepCopy().put("topic", topic));
        }
        assertThatThrownBy(() -> bundle.validateInput(task, input.deepCopy().without("topic")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bundle.validateOutput(task, output.deepCopy().without("topic")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bundle.validateInput(task, input.deepCopy().put("topic", "security")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bundle.validateOutput(task, output.deepCopy().put("topic", "security")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bundle.validateOutput(task, output.deepCopy().put("executed", true)))
            .isInstanceOf(IllegalArgumentException.class);
        var unsafe = input.deepCopy();
        unsafe.withArray("available").set(0, unsafe.textNode("prepare-plan"));
        assertThatThrownBy(() -> bundle.validateInput(task, unsafe)).isInstanceOf(IllegalArgumentException.class);
        var full = input.deepCopy();
        var facts = full.putArray("facts");
        assertThatThrownBy(() -> bundle.validateInput(task, full)).isInstanceOf(IllegalArgumentException.class);
        for (int i = 1; i <= 24; i++) facts.addObject().put("ref", "e" + i).put("kind", "note").put("text", "Observation");
        bundle.validateInput(task, full);
        facts.addObject().put("ref", "e25").put("kind", "note").put("text", "Observation");
        assertThatThrownBy(() -> bundle.validateInput(task, full)).isInstanceOf(IllegalArgumentException.class);
        var uncited = output.deepCopy();
        var citations = uncited.putArray("evidenceRefs");
        assertThatThrownBy(() -> bundle.validateOutput(task, uncited)).isInstanceOf(IllegalArgumentException.class);
        citations.add("e1").add("e1");
        assertThatThrownBy(() -> bundle.validateOutput(task, uncited)).isInstanceOf(IllegalArgumentException.class);
        var oversized = output.deepCopy();
        oversized.withArray("unknowns").add("x".repeat(401));
        assertThatThrownBy(() -> bundle.validateOutput(task, oversized)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bundle.validateOutput(task, output.deepCopy().put("suggestedOutcome", "x".repeat(1601))))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
