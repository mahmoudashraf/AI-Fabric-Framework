package com.ai.fabric.platform.backend.deployment.skills;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentWorkspaceAccessSummary;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.service.DeploymentAccessService;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReviewedSkillCatalogTest {
    @TempDir Path temp;
    private final ObjectMapper mapper = new ObjectMapper();
    private final DeploymentAccessService access = mock(DeploymentAccessService.class);
    private final DeploymentRepository deployments = mock(DeploymentRepository.class);
    private final DeploymentEntity deployment = new DeploymentEntity();
    private SkillPackageProperties.Review review;
    private ReviewedSkillCatalog catalog;
    private ObjectNode behavior;

    @BeforeEach void prepare() throws Exception {
        deployment.setId("d");
        deployment.setCustomerId("owner");
        deployment.setTenantId("tenant");
        when(deployments.findById("d")).thenReturn(Optional.of(deployment));
        when(access.summarizeAccess(deployment)).thenReturn(new DeploymentWorkspaceAccessSummary("DEPLOYMENT_ADMIN", true, true, true));
        review = SkillFixtures.review(temp.resolve("one"), "owner", "tenant", "0.1.0");
        catalog = catalog(review);
        behavior = SkillFixtures.behavior(review, false);
    }

    private ReviewedSkillCatalog catalog(SkillPackageProperties.Review... reviews) {
        return new ReviewedSkillCatalog(deployments, access, new SkillPackageProperties(List.of(reviews)));
    }

    @Test void noImplicitPublicationAndNoCrossOwnerOrRevokedAccess() {
        assertThat(catalog().options("d")).isEmpty();
        assertThat(catalog.options("d")).hasSize(2);
        for (var option : catalog.options("d")) {
            assertThat(option.path("sizeBytes").asInt()).isPositive();
            assertThat(option.path("inputScope").asText()).isIn("buyer-demand", "accepted-findings");
            assertThat(option.path("requiredCapabilities")).hasSize(1);
        }
        assertThat(catalog.options("d").toString()).doesNotContain("TEST-METHOD", "reviewer", "sourceDirectory");
        var selection = catalog.resolve("d", behavior);
        catalog.checkImport("owner", "tenant", behavior, selection.attribution());
        assertThatThrownBy(() -> catalog.checkImport("other", "tenant", behavior, selection.attribution()))
            .isInstanceOf(ResponseStatusException.class);
        deployment.setTenantId("other");
        assertThat(catalog.options("d")).isEmpty();
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).isInstanceOf(ResponseStatusException.class);
        deployment.setTenantId("tenant");
        when(access.requireDeploymentAdminAccess(deployment)).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void retiredWorkerBindingsAreVisibleOnlyToHistoricalComparison() {
        var old = behavior.deepCopy();
        old.withArray("skillBindings").addObject().put("targetKind", "WORKER_PHASE").put("name", "NOT_FOR_DISPLAY");
        assertThat(SkillBindings.summary(old)).contains("Retired").doesNotContain("NOT_FOR_DISPLAY");
        assertThat(SkillBindings.comparison(old)).isNotEqualTo(SkillBindings.comparison(behavior));
        assertThatThrownBy(() -> SkillBindings.validateDraft(old)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> catalog.resolve("d", old)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void changedMissingUnapprovedAndExtraFilesCannotEnterTheCatalogue() throws Exception {
        Path file = review.sourceDirectory().resolve("market-fit-assessment/SKILL.md");
        var unexpected = Files.writeString(file.getParent().resolve("hook.sh"), "fixture");
        assertThat(catalog(review).options("d")).isEmpty();
        Files.delete(unexpected);
        Files.writeString(file, "altered");
        assertThat(catalog(review).options("d")).isEmpty();
        Files.delete(file);
        assertThat(catalog(review).options("d")).isEmpty();
        Files.createSymbolicLink(file, review.sourceDirectory().resolve("catalog.json"));
        assertThat(catalog(review).options("d")).isEmpty();
        assertThatThrownBy(() -> catalog().resolve("d", behavior)).isInstanceOf(ResponseStatusException.class);
        assertThat(catalog.resolve("d", behavior).taskOverlays().get("journey-interpret")).contains("TEST-METHOD");
    }

    @Test void duplicateUnsafeOrUnexpectedResourcesRemainBlockedEvenWithARecomputedCatalogHash() throws Exception {
        var file = review.sourceDirectory().resolve("catalog.json");
        var contents = Files.readString(file);
        for (String candidate : List.of(contents.replace("market-fit-assessment/SKILL.md", "../SKILL.md"),
            contents.replace("remediation-planning/SKILL.md", "market-fit-assessment/SKILL.md"),
            contents.replace("\"formatVersion\":1", "\"formatVersion\":1,\"formatVersion\":1"),
            contents.replace("\"status\":", "\"scripts\":[],\"status\":"))) {
            Files.writeString(file, candidate);
            assertThatThrownBy(() -> ProdusSkillPackage.read(review.sourceDirectory(), ProdusSkillPackage.digest(candidate)))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void studioMethodsAreNeverLoadedEvenAlongsideApprovedTaskPackages() throws Exception {
        var mixed = SkillFixtures.review(temp.resolve("mixed"), "owner", "tenant", "0.1.0", List.of("app-owned"));
        Files.delete(mixed.sourceDirectory().resolve("app-owned/SKILL.md"));
        var available = catalog(mixed);
        assertThat(available.options("d")).hasSize(2).allMatch(x -> x.path("targetKind").asText().equals("TASK"));
        var receipt = available.resolve("d", behavior).receipt(behavior);
        assertThat(receipt.has("workerMethods") || receipt.has("workerMethodMapDigest")).isFalse();
        var legacy = behavior.deepCopy();
        ((ObjectNode)legacy.withArray("skillBindings").get(0)).put("targetKind", "WORKER_PHASE");
        assertThatThrownBy(() -> available.resolve("d", legacy)).hasMessageContaining("Only managed tasks");
        assertThatThrownBy(() -> SkillBindings.validateDraft(behavior.deepCopy().put("workerMethodMapDigest", "stale")))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test void pinsCannotOverrideTheExecutorOrTheJourneyContract() {
        for (String field : List.of("vectorSpaces", "readActions", "writeActions")) {
            var changed = behavior.deepCopy();
            changed.withObject("/managedTasks/tasks/2").putArray(field).add("extra");
            assertThatThrownBy(() -> catalog.resolve("d", changed)).hasMessageContaining("actions or knowledge");
        }
        var change = behavior.deepCopy();
        change.withObject("/managedTasks/tasks/2/inputSchema").put("additionalProperties", true);
        assertThatThrownBy(() -> catalog.resolve("d", change)).hasMessageContaining("journey.v1");
        var wrong = behavior.deepCopy();
        wrong.withObject("/managedTasks/tasks/3").set("outputSchema", behavior.at("/managedTasks/tasks/2/outputSchema"));
        assertThatThrownBy(() -> catalog.resolve("d", wrong)).hasMessageContaining("journey.v1");
        var shared = behavior.deepCopy();
        shared.withObject("/managedTasks/tasks/2").put("specialistRef", "shared@1");
        assertThatThrownBy(() -> catalog.resolve("d", shared)).hasMessageContaining("Shared specialist");
        var pins = behavior.withArray(SkillBindings.FIELD);
        var first = (ObjectNode) pins.get(0);
        pins.add(first.deepCopy());
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).hasMessageContaining("at most one");
        pins.remove(2);
        first.put("text", "client override");
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).hasMessageContaining("accept only");
        first.remove("text");
        first.put("digest", "a".repeat(64));
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).hasMessageContaining("not approved");
    }

    @Test void receiptsRetainTheExactApprovedChoiceSetIncludingEarlierReleases() {
        var compiler = new ManagedTaskCompiler(mapper);
        var previous = behavior.deepCopy();
        for (String code : List.of("journey-plan", "journey-interpret")) {
            ((ObjectNode) SkillBindings.selectedTask(previous, code).at("/outputSchema/properties/why")).remove("maxLength");
        }
        var legacy = previous.deepCopy();
        for (String code : List.of("journey-plan", "journey-interpret")) {
            ((ObjectNode) SkillBindings.selectedTask(legacy, code).at("/outputSchema/properties/nextAction"))
                .set("enum", behavior.at("/managedTasks/tasks/0/outputSchema/properties/nextAction/enum").deepCopy());
        }
        for (var source : List.of(behavior, previous, legacy)) {
            var selection = catalog.resolve(deployment, source);
            var compiled = selection.compileTasks(compiler, source, null);
            var receipt = selection.receipt(compiled);
            var expected = source == behavior ? ProdusSkillPackage.OUTPUT
                : source == previous ? ProdusSkillPackage.PREVIOUS_OUTPUT : ProdusSkillPackage.LEGACY_OUTPUT;
            assertThat(receipt.path("bindings")).hasSize(2);
            for (var binding : receipt.path("bindings")) {
                assertThat(binding.required("outputSchemaDigest").asText())
                    .isEqualTo(expected.get(binding.required("target").asText()));
            }
            catalog.verifyRelease(deployment, compiled, receipt);
            ((ObjectNode) receipt.at("/bindings/0")).put("outputSchemaDigest", "0".repeat(64));
            assertThatThrownBy(() -> catalog.verifyRelease(deployment, compiled, receipt)).isInstanceOf(ResponseStatusException.class);
        }
        var changedLimit = behavior.deepCopy();
        changedLimit.withObject("/managedTasks/tasks/2/outputSchema/properties/why").put("maxLength", 1201);
        assertThatThrownBy(() -> catalog.resolve("d", changedLimit)).hasMessageContaining("journey.v1");
        var wider = behavior.deepCopy();
        wider.withArray("/managedTasks/tasks/3/outputSchema/properties/nextAction/enum").add("prepare-test");
        assertThatThrownBy(() -> catalog.resolve("d", wider)).hasMessageContaining("journey.v1");
    }

    @Test void repeatCompileAndExportPreserveOnlyAuthoredInputsAndExactApprovals() {
        var selection = catalog.resolve(deployment, behavior);
        var compiler = new ManagedTaskCompiler(mapper);
        var compiled = selection.compileTasks(compiler, behavior, null);
        var editable = SkillBindings.authored(compiled);
        assertThat(editable).isEqualTo(behavior);
        assertThat(editable.toString()).doesNotContain("TEST-METHOD");
        assertThat(compiled.toString()).containsOnlyOnce("TEST-METHOD-market-fit-assessment")
            .containsOnlyOnce("TEST-METHOD-remediation-planning").doesNotContain("TEST-METHOD-performance-review");
        assertThat(selection.compileTasks(compiler, editable, null)).isEqualTo(compiled);
        assertThatThrownBy(() -> SkillBindings.validateDraft(compiled)).isInstanceOf(ResponseStatusException.class);
        var receipt = selection.receipt(compiled);
        catalog.verifyRelease(deployment, compiled, receipt);
        assertThatThrownBy(() -> catalog().verifyRelease(deployment, compiled, receipt)).isInstanceOf(ResponseStatusException.class);
        receipt.put("taskBundleHash", "changed");
        assertThatThrownBy(() -> catalog.verifyRelease(deployment, compiled, receipt)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void exactVersionUpgradeAndTaskRollbackNeverConsultTheLatestPin() throws Exception {
        var next = SkillFixtures.review(temp.resolve("two"), "owner", "tenant", "0.2.0");
        var both = catalog(review, next);
        var original = SkillFixtures.behavior(review, true);
        var upgraded = SkillFixtures.behavior(next, true);
        for (var item : List.of(original, upgraded)) {
            item.withObject("/workflowAssistance").put("contentHash", "same-workflow");
        }
        var before = both.resolve("d", original).receipt(original);
        var after = both.resolve("d", upgraded).receipt(upgraded);
        assertThat(before.required("bindings")).isNotEqualTo(after.required("bindings"));
        assertThat(SkillBindings.summary(original)).isNotEqualTo(SkillBindings.summary(upgraded));
        assertThatThrownBy(() -> both.verifyRelease(deployment, original, after)).isInstanceOf(ResponseStatusException.class);
        both.verifyRelease(deployment, upgraded, after);
        both.verifyRelease(deployment, original, before);
        assertThatThrownBy(() -> catalog(next).verifyRelease(deployment, original, before)).isInstanceOf(ResponseStatusException.class);
    }
}
