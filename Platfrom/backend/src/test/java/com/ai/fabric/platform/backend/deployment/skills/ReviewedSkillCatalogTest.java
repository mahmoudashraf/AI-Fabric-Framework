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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
        assertThat(catalog.options("d")).hasSize(4);
        for (var option : catalog.options("d")) {
            assertThat(option.path("sizeBytes").asInt()).isPositive();
            assertThat(option.path("inputScope").asText()).isIn("buyer-demand", "accepted-findings", "SOURCE");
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
            contents.replace("performance-review/SKILL.md", "reliability-review/SKILL.md"),
            contents.replace("\"formatVersion\":1", "\"formatVersion\":1,\"formatVersion\":1"),
            contents.replace("\"status\":", "\"scripts\":[],\"status\":"))) {
            Files.writeString(file, candidate);
            assertThatThrownBy(() -> ProdusSkillPackage.read(review.sourceDirectory(), ProdusSkillPackage.digest(candidate)))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void engineeringRequiresEveryNewApprovalWithoutRewritingTheOriginalReceipt() throws Exception {
        var additions = List.of("architecture-review", "maintainability-review", "devops-review", "control-evidence");
        var more = SkillFixtures.review(temp.resolve("expanded"), "owner", "tenant", "0.1.0", additions);
        var both = catalog(review, more);
        var original = SkillFixtures.behavior(review, true);
        var prior = catalog.resolve("d", original).receipt(original);
        both.verifyRelease(deployment, original, prior);
        var all = SkillFixtures.behavior(more, true);
        var receipt = both.resolve("d", all).receipt(all);
        assertThat(receipt.path("workerMethods")).hasSize(6);
        assertThat(receipt.path("workerMethodMapDigest")).isNotEqualTo(prior.path("workerMethodMapDigest"));
        assertThat(receipt.at("/workerMethods/0/target").asText()).isEqualTo("ARCHITECTURE");
        both.verifyRelease(deployment, all, receipt);
        assertThatThrownBy(() -> catalog.resolve("d", all)).hasMessageContaining("not approved");
        assertThatThrownBy(() -> both.verifyRelease(deployment, all, prior)).isInstanceOf(ResponseStatusException.class);
        ((ObjectNode) all.withArray(SkillBindings.FIELD).get(0)).put("target", "OTHER");
        assertThatThrownBy(() -> both.resolve("d", all)).hasMessageContaining("all six");
        all.withArray(SkillBindings.FIELD).remove(0);
        assertThatThrownBy(() -> both.resolve("d", all)).hasMessageContaining("all six");
        var partial = SkillFixtures.review(temp.resolve("partial"), "owner", "tenant", "0.1.0", additions.subList(0, 1));
        assertThat(catalog(partial).options("d")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {11, 26})
    void largerMapsAreOptInAndExistingGrantsKeepTheirOwnDigest(int size) throws Exception {
        var names = new java.util.ArrayList<>(List.of("architecture-review", "maintainability-review",
            "devops-review", "control-evidence"));
        var improvements = List.of("sql-query-review", "request-latency-review", "code-size-review",
            "frontend-weight-review", "delivery-pipeline-review");
        var product = List.of("live-functions-review", "feature-gaps-review", "api-contracts-review",
            "critical-flow-review", "data-integrity-review", "business-rules-review", "test-gaps-review",
            "ai-code-cleanup-review", "error-recovery-review", "observability-review", "env-config-review",
            "integrations-review", "ai-quality-review", "payments-review", "resource-cost-review");
        if (size == 26) names.addAll(improvements);
        var additions = size == 26 ? product : improvements;
        var existing = SkillFixtures.review(temp.resolve("existing"), "owner", "tenant", "0.1.0", names);
        var previous = catalog(review, existing);
        var original = SkillFixtures.behavior(existing, true);
        var prior = previous.resolve("d", original).receipt(original);
        names.addAll(additions);
        var extended = SkillFixtures.review(temp.resolve("extended"), "owner", "tenant", "0.1.0", names);
        // Only the additional approvals come from the new package.
        var extra = new SkillPackageProperties.Review(extended.sourceDirectory(), extended.revision(),
            extended.catalogDigest(), extended.publisher(), extended.license(), extended.approvedBy(),
            extended.evaluation(), extended.customerId(), extended.tenantId(), additions);
        var all = catalog(review, existing, extra);
        all.verifyRelease(deployment, original, prior);
        assertThat(all.resolve("d", original).receipt(original)).isEqualTo(prior);
        var candidate = SkillFixtures.behavior(extended, true);
        assertThatThrownBy(() -> previous.resolve("d", candidate)).hasMessageContaining("not approved");
        var receipt = all.resolve("d", candidate).receipt(candidate);
        assertThat(receipt.path("workerMethods")).hasSize(size);
        assertThat(receipt.path("workerMethodMapDigest")).isNotEqualTo(prior.path("workerMethodMapDigest"));
        all.verifyRelease(deployment, candidate, receipt);
        assertThatThrownBy(() -> all.verifyRelease(deployment, candidate, prior)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> all.verifyRelease(deployment, original, receipt)).isInstanceOf(ResponseStatusException.class);
        var pins = candidate.path(SkillBindings.FIELD);
        for (int i = 0; i < pins.size(); i++) {
            if (!"WORKER_PHASE".equals(pins.get(i).path("targetKind").asText())) continue;
            var partial = candidate.deepCopy();
            partial.withArray(SkillBindings.FIELD).remove(i);
            assertThatThrownBy(() -> all.resolve("d", partial)).hasMessageContaining("all 26");
        }
        var incomplete = SkillFixtures.review(temp.resolve("incomplete"), "owner", "tenant", "0.1.0",
            names.subList(0, names.size() - 1));
        assertThat(catalog(incomplete).options("d")).isEmpty();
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
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).hasMessageContaining("unique");
        pins.remove(2);
        first.put("text", "client override");
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).hasMessageContaining("accept only");
        first.remove("text");
        first.put("digest", "a".repeat(64));
        assertThatThrownBy(() -> catalog.resolve("d", behavior)).hasMessageContaining("not approved");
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

    @Test void exactVersionUpgradeAndWorkerRollbackNeverConsultTheLatestPin() throws Exception {
        var next = SkillFixtures.review(temp.resolve("two"), "owner", "tenant", "0.2.0");
        var both = catalog(review, next);
        var original = SkillFixtures.behavior(review, true);
        var upgraded = SkillFixtures.behavior(next, true);
        for (var item : List.of(original, upgraded)) {
            var pins = item.withArray(SkillBindings.FIELD);
            for (int i = pins.size() - 1; i >= 0; i--) {
                if ("TASK".equals(pins.get(i).path("targetKind").asText())) pins.remove(i);
            }
            item.withObject("/workflowAssistance").put("contentHash", "same-workflow");
        }
        var before = both.resolve("d", original).receipt(original);
        var after = both.resolve("d", upgraded).receipt(upgraded);
        assertThat(before.path("workerMethodMapDigest")).isNotEqualTo(after.path("workerMethodMapDigest"));
        assertThat(SkillBindings.summary(original)).isNotEqualTo(SkillBindings.summary(upgraded));
        assertThatThrownBy(() -> both.verifyRelease(deployment, original, after)).isInstanceOf(ResponseStatusException.class);
        both.verifyRelease(deployment, upgraded, after);
        both.verifyRelease(deployment, original, before);
        assertThatThrownBy(() -> catalog(next).verifyRelease(deployment, original, before)).isInstanceOf(ResponseStatusException.class);
        original.withArray(SkillBindings.FIELD).remove(1);
        assertThatThrownBy(() -> both.resolve("d", original)).hasMessageContaining("both PERFORMANCE");
    }
}
