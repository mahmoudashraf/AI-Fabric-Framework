package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;

@EnabledIfSystemProperty(named = "produs.exchange", matches = ".+")
class ProdusJourneyReadinessTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path exchange = Path.of(System.getProperty("produs.exchange"));
    private final DeploymentBehaviorCatalogService catalog = new DeploymentBehaviorCatalogService(mapper);
    private final DeploymentSourceCapabilityManifestService sources = new DeploymentSourceCapabilityManifestService(mapper);

    @Test void requiresBothReadyEntriesAndTheCompleteMixedRuntimeContract() throws Exception {
        verify("publication.json", "overview.json");
        verify("reviewed.json", "reviewed-overview.json");
        verify("conversation.json", "conversation-overview.json");
    }

    private void verify(String publication, String readback) throws Exception {
        var manifest = mapper.readTree(exchange.resolve(publication).toFile()).required("manifest");
        var behavior = manifest.required("behaviorConfig");
        var overview = mapper.readTree(exchange.resolve(readback).toFile());
        var runtime = sources.normalize(overview.required("capabilityManifest")).manifest();
        assertThat(runtime.required("aiFabricVersion")).isEqualTo(manifest.required("aiFabricFrameworkVersion"));
        var requirements = catalog.releaseRequirements(behavior);
        sources.requireSupports(runtime, requirements);
        for (String capability : List.of("managed-intelligence-tasks", "external-worker-runs-v1", "external-specialists-v2",
            "mcp-live-progress-v1", "conversation-delegation-v1",
            "deployment-local-provider-budget-task-pool-v1")) {
            rejectWithout(runtime, requirements, "capabilities", capability);
        }
        rejectWithout(runtime, requirements, "migrationIds", "provider-budget-task-pool-v1");

        var tasks = overview.required("managedTasks");
        assertThat(tasks.path("enabled").booleanValue()).isTrue();
        assertThat(tasks.path("ready").booleanValue()).isTrue();
        assertThat(tasks.path("requiresTaskPool").booleanValue()).isTrue();
        assertThat(tasks.path("contractVersion").asText()).isEqualTo(ManagedTaskCompiler.CONTRACT);
        assertThat(tasks.required("contentHash")).isEqualTo(behavior.at("/managedTasks/contentHash"));
        assertThat(tasks.required("tasks")).isEqualTo(behavior.at("/managedTasks/compiled/tasks"));
        if (publication.equals("reviewed.json") && Files.exists(exchange.resolve("requests.json"))) {
            var owner = new com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity();
            owner.setId(manifest.required("deploymentId").asText());
            owner.setTenantId("tenant");
            owner.setCustomerId("customer");
            var codes = new java.util.ArrayList<String>();
            behavior.at("/managedTasks/compiled/tasks").forEach(task -> codes.add(task.required("code").asText()));
            var client = new TaskClientProperties(List.of(new TaskClientProperties.Binding(owner.getId(), "customer",
                "tenant", "stage", tasks.required("contentHash").asText(), codes, "fixture-task-client",
                "fixture-issuer", "fixture-task-api", "MANAGED_TASK_CLIENT_API_KEY_FIXTURE", "MANAGED_TASK_CLIENT_SIGNING_KEY_FIXTURE")));
            String identity = overview.required("taskClientFingerprint").asText();
            assertThat(client.matches(owner, "stage", behavior, identity)).isTrue();
            assertThat(client.matches(owner, "stage", behavior, "")).isFalse();
            assertThat(client.matches(owner, "stage", behavior, "unavailable")).isFalse();
            assertThat(client.matches(owner, "other", behavior, identity)).isFalse();
        }
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isTrue();
        var worker = (ObjectNode) overview.required("workflowAssistance");
        var mismatch = overview.deepCopy();
        ((ObjectNode) mismatch.required("workflowAssistance")).put("workerMethodMapDigest", "b".repeat(64));
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, mismatch)).isFalse();
        worker.put("workerBound", false);
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
        worker.put("workerBound", true).put("contentHash", tasks.get("contentHash").asText());
        assertThat(DeploymentReleaseVerificationService.workerMatches(behavior, overview)).isFalse();
    }

    private void rejectWithout(JsonNode runtime, DeploymentBehaviorCatalogService.RuntimeRequirements requirements,
                               String field, String value) {
        ObjectNode incomplete = runtime.deepCopy();
        var remaining = incomplete.putArray(field);
        for (var entry : runtime.required(field)) if (!value.equals(entry.asText())) remaining.add(entry);
        assertThat(remaining.size()).as("Required %s: %s", field, value).isEqualTo(runtime.required(field).size() - 1);
        assertThatThrownBy(() -> sources.requireSupports(incomplete, requirements))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining(value);
    }
}
