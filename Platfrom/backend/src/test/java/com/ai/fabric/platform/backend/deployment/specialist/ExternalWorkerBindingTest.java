package com.ai.fabric.platform.backend.deployment.specialist;

import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationEndpointPolicy;
import com.ai.fabric.platform.backend.mcp.connection.McpConnectionEntity;
import com.ai.fabric.platform.backend.mcp.connection.McpConnectionRepository;
import com.ai.fabric.platform.backend.mcp.connection.McpDiscoverySnapshotEntity;
import com.ai.fabric.platform.backend.mcp.connection.McpDiscoverySnapshotRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

public class ExternalWorkerBindingTest {
    public static void configurePublishedWorker(com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity version) {
        var fixture = new ExternalWorkerBindingTest();
        fixture.behavior.put("schemaVersion", "loomai-deployment-behavior-v1").put("contractVersion", 1);
        version.setBehaviorConfigJson(fixture.compile().toString());
        version.setActionsConfigJson(fixture.actions.toString());
    }

    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkflowAssistanceCompiler compiler = new WorkflowAssistanceCompiler(mapper);
    private final ObjectNode behavior = mapper.createObjectNode().put("type", "CONVERSATIONAL");
    private final ObjectNode config = behavior.putObject("workflowAssistance");
    private final ObjectNode worker = mapper.createObjectNode();
    private final ObjectNode root = config.putArray("profiles").addObject();
    private final ObjectNode actions = mapper.createObjectNode();
    private final ObjectNode discovery = mapper.createObjectNode();
    private final List<String> commands = List.of("start", "steer", "status", "cancel");

    ExternalWorkerBindingTest() {
        config.put("entryPoint", "BUSINESS_CHAT").put("managerMode", "DELEGATE_ONLY").put("defaultProfileId", "manager").put("enabled", true).putArray("taskBindings");
        config.putObject("goal").put("enabled", true).put("maxElapsedSeconds", 600).put("continuationDelaySeconds", 0)
            .put("maxConsecutiveNoProgress", 4).put("maxConsecutivePlannerFailures", 2);
        config.putObject("policy").put("maxActionSteps", 4).put("maxWriteSteps", 3).put("maxModelCalls", 8)
            .put("maxCorrections", 2).put("deadlineSeconds", 60);
        root.put("id", "manager").put("name", "Manager").put("purpose", "Review").put("instructions", "Report gaps.");
        worker.put("bindingId", "reviews").put("revision", 1).put("applicationSubject", "app:review")
            .put("workerKeyId", "worker").put("deliveryKeyId", "app").put("deliveryUrl", "https://app.example.org/review/events")
            .put("maxSteers", 2).put("maxCalls", 15).put("maxTokens", 10000).put("maxCostMicros", 100000)
            .put("maxEvents", 100).put("maxEventBytes", 32768).put("gapSeconds", 30).put("retentionSeconds", 600);
        root.put("execution", "INTERNAL").putArray("delegatedProfiles").add("repository-review");
        root.putArray("readActions");
        root.putArray("writeActions");
        var profile = config.withArray("profiles").addObject().put("execution", "EXTERNAL").put("id", "repository-review")
            .put("name", "Repository reviewer").put("purpose", "Review approved evidence.").put("instructions", "Report gaps.");
        profile.putArray("readActions");
        profile.putArray("writeActions");
        profile.set("external", worker);
        discovery.put("connectionId", "conn").put("connectionRevision", 1).put("complete", true);
        for (String command : commands) {
            String tool = "remote." + command;
            String name = "mcp_" + digest("conn\n" + tool).substring(0, 24);
            boolean read = "status".equals(command);
            worker.put(command + "Action", name);
            var action = actions.withArray("actions").addObject().put("name", name).put("enabled", true)
                .put("adapterType", "mcp-tool").put("accessMode", read ? "READ" : "WRITE_ONLY")
                .put("anonymousAllowed", false).put("requiresConfirmation", false);
            var execution = action.putObject("execution").put("adapterType", "mcp-tool");
            execution.putObject("retry").put("maxAttempts", 1);
            String hash = "sha256:" + digest(tool);
            execution.putObject("mcp").put("connectionId", "conn").put("serverRef", "server").put("connectionRevision", 1)
                .put("targetProfileId", "stage").put("toolName", tool).put("toolSchemaHash", hash).put("schemaDriftPolicy", "BLOCK_RELEASE");
            var schema = action.putObject("inputSchema").put("type", "object").put("additionalProperties", false);
            var properties = schema.putObject("properties");
            var fields = new java.util.ArrayList<>(List.of("version", "runId", "delegationId", "commandId", "reviewGrantRef", "snapshotRef", "deadline"));
            fields.addAll(switch (command) {
                case "start" -> List.of("instruction", "evidenceScope");
                case "steer" -> List.of("jobId", "expectedJobRevision", "instruction", "evidenceRefs");
                case "status" -> List.of("jobId", "lookupCommandId", "fromSequence");
                default -> List.of("reason", "jobId");
            });
            for (String key : fields) {
                boolean required = !"lookupCommandId".equals(key) && !"fromSequence".equals(key)
                    && (!"jobId".equals(key) || "steer".equals(command));
                properties.putObject(key).put("type", switch (key) {
                    case "version", "expectedJobRevision", "fromSequence" -> "integer";
                    case "evidenceScope", "evidenceRefs" -> "array";
                    default -> "string";
                });
                if (required) schema.withArray("required").add(key);
                action.withArray("params").addObject().put("name", key).put("required", required);
            }
            discovery.withArray("tools").addObject().put("name", tool).put("compatible", true).put("schemaHash", hash)
                .set("inputSchema", schema.deepCopy());
        }
    }

    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception impossible) { throw new AssertionError(impossible); }
    }

    private String action(String command) { return worker.path(command + "Action").asText(); }

    private ObjectNode compile() {
        var authority = new SpecialistAssistanceCompiler.Authority(Map.of(action("status"), Set.of("review:read")), Set.of(),
            Map.of(action("start"), Set.of("review:write"), action("steer"), Set.of(), action("cancel"), Set.of()));
        var provider = mapper.createObjectNode();
        provider.putObject("conversationalAutonomy").put("enabled", true).put("maxElapsedSeconds", 600);
        return compiler.compileBehavior(behavior, authority, provider, actions);
    }

    @Test void comparisonShowsOnlyProfilesAndActivationState() {
        assertThat(ExternalWorkerBinding.specialistSummary(behavior)).isEqualTo("Enabled: repository-review");
        config.put("enabled", false);
        assertThat(ExternalWorkerBinding.specialistSummary(behavior)).isEqualTo("Disabled: repository-review");
    }

    private ObjectNode configureAdaptive() {
        var profile = worker.putObject("decisionProfile").put("id","adaptive.v1")
            .put("decisionDigest","sha256:2b16dbcd8d51fef21b2b7eaeb84a9bd4489dde819bc42da7a0d8d10edb9ff1f5")
            .put("outcomeDigest","sha256:92627cf45f2b1de6169c65ffec5712cc08572ba44f1b90b126b6cd2237517198");
        var steer = (ObjectNode)actions.at("/actions/1");
        for (String field : List.of("eventId","eventSeq","respondingToCommandId","option","resultRefs")) {
            steer.withObject("/inputSchema/properties").putObject(field).put("type",
                field.equals("eventSeq") ? "integer" : field.equals("resultRefs") ? "array" : "string");
            steer.withArray("params").addObject().put("name",field);
        }
        return profile;
    }

    @Test void adaptiveRequiresBothSchemaPinsAndCannotRunOnAnOlderImage() {
        var profile = configureAdaptive();
        var published = compile();
        assertThat(new DeploymentBehaviorCatalogService(mapper).releaseRequirements(published).capabilities())
            .contains(ExternalWorkerBinding.CAPABILITY_ADAPTIVE);
        var projected = ExternalWorkerBinding.runtimeCatalogue(published,actions).at("/actions/1");
        assertThat(projected.path("params").findValuesAsText("name"))
            .containsExactly("instruction","evidenceRefs","option","resultRefs");
        for (String field : List.of("eventSeq","eventId","respondingToCommandId","expectedJobRevision","jobId"))
            assertThat(projected.at("/inputSchema/properties").has(field)).isFalse();
        for (String field : List.of("id","decisionDigest","outcomeDigest")) {
            var saved = profile.get(field);
            profile.put(field,"unreviewed");
            assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
            profile.set(field,saved);
        }
        profile.put("id","adaptive.v2");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        profile.put("decisionDigest","sha256:0d8a5afa25abdf04806bcab06e6843e1aa35ea7dbc78fbf278380452a5e576c9");
        for (int bytes : List.of(8192,32768)) {
            worker.put("maxEventBytes",bytes);
            assertThat(new DeploymentBehaviorCatalogService(mapper).releaseRequirements(compile()).capabilities())
                .contains(ExternalWorkerBinding.CAPABILITY_DISCOVERY)
                .doesNotContain(ExternalWorkerBinding.CAPABILITY_GUIDANCE);
        }
        for (int bytes : List.of(8191,32769)) {
            worker.put("maxEventBytes",bytes);
            assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        }
        worker.put("maxEventBytes",8192).put("maxSteers",7);
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
    }

    @Test void guidanceChangesOnlyThePinnedProfileNotItsToolsOrGrants() {
        var before = compile();
        var member = (ObjectNode) config.at("/profiles/1");
        member.put("managerGuidance","Investigate material uncertainty only.");
        var after = compile();
        var bundle = after.at("/workflowAssistance/compiled");
        assertThat(bundle.at("/profiles/1/managerGuidance")).isEqualTo(member.get("managerGuidance"));
        assertThat(new DeploymentBehaviorCatalogService(mapper).releaseRequirements(after).capabilities())
            .contains(ExternalWorkerBinding.CAPABILITY_GUIDANCE, ExternalWorkerBinding.CAPABILITY_EXECUTION);
        assertThat(after.at("/workflowAssistance/contentHash")).isNotEqualTo(before.at("/workflowAssistance/contentHash"));
        var stripped = (ObjectNode) bundle.deepCopy();
        ((ObjectNode)stripped.at("/profiles/1")).remove("managerGuidance");
        assertThat(stripped).isEqualTo(before.at("/workflowAssistance/compiled"));
        member.put("managerGuidance","x".repeat(4001));
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        member.remove("managerGuidance");
        root.put("managerGuidance","Not a specialist");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
    }

    @Test void rejectsLegacyMixedAndDirectCommandExposure() {
        worker.putArray("workerCapabilities").add("REPOSITORY_REVIEW");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        worker.remove("workerCapabilities");
        config.putObject("worker");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        config.remove("worker");
        config.withArray("/profiles/1/readActions").add(action("status"));
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
    }

    @Test void aToolFreeManagerAccountsForExternalDispatchWithoutReceivingWorkerActions() {
        var adviser = config.withArray("profiles").addObject();
        adviser.put("execution", "INTERNAL").put("id", "adviser").put("name", "Adviser")
            .put("purpose", "Explain").put("instructions", "No repository access.");
        adviser.putArray("readActions");
        adviser.putArray("writeActions");
        ((ObjectNode) config.at("/profiles/0")).withArray("delegatedProfiles").add("adviser");
        var bundle = compile().at("/workflowAssistance/compiled");
        var manager = bundle.at("/resources/3/spec");
        assertThat(manager.at("/execution/workflow/maxWrites").asInt()).isEqualTo(3);
        assertThat(manager.at("/execution/writePolicy").textValue()).isEqualTo("DISABLED");
        assertThat(manager.at("/capabilities/actions/proposableWrites")).isEmpty();
        assertThat(bundle.at("/profiles/0/allowedActions")).isEmpty();
        assertThat(bundle.at("/profiles/0/requiredScopes").toString()).contains("specialist:workflow-adviser@1")
            .doesNotContain("action:", "review:write", "worker:start");
        assertThat(bundle.at("/resources/7/spec/execution/workflow/maxWrites").intValue()).isZero();
        assertThat(bundle.at("/profiles/2/allowedActions")).isEmpty();
    }

    @Test void publishesOneNonInteractiveNativeGoalAndHashesThePins() {
        var published = compile();
        var bundle = published.at("/workflowAssistance/compiled");
        String hash = published.at("/workflowAssistance/contentHash").asText();
        compiler.verifyCompiled(bundle, hash);
        assertThat(published.at("/workflowAssistance/policy")).isEqualTo(config.get("policy"));
        assertThat(published.at("/workflowAssistance/goal")).isEqualTo(config.get("goal"));
        assertThat(bundle.at("/policy/maxActionSteps").asInt()).isEqualTo(8);
        assertThat(bundle.at("/goal/maxConsecutivePlannerFailures").asInt()).isEqualTo(4);
        assertThat(bundle.at("/profiles/1/external")).isEqualTo(worker);
        assertThat(bundle.path("entryPoint").asText()).isEqualTo("BUSINESS_CHAT");
        assertThat(bundle.path("workerActionPins")).hasSize(4);
        assertThat(bundle.at("/profiles/1/allowedActions")).hasSize(5);
        assertThat(bundle.at("/profiles/1/requiredScopes").toString()).contains("action:worker_record_proposal", "review:write")
            .doesNotContain("configuration:author");
        assertThat(behavior.toString()).doesNotContain(ExternalWorkerBinding.PROPOSAL);
        var spec = bundle.at("/resources/5/spec");
        assertThat(spec.at("/execution/workflow/goal/enabled").booleanValue()).isTrue();
        assertThat(spec.at("/conversation/binding").asText()).isEqualTo("DISABLED");
        assertThat(spec.at("/conversation/interactionCapability").asText()).isEqualTo("NON_INTERACTIVE");
        assertThat(spec.at("/conversation/recordValidatedTurns").booleanValue()).isFalse();
        assertThat(spec.at("/capabilities/actions/proposableWrites")).hasSize(4);
        assertThat(new DeploymentBehaviorCatalogService(mapper).releaseRequirements(published).capabilities())
            .contains(ExternalWorkerBinding.CAPABILITY, WorkflowAssistanceCompiler.GOAL_CAPABILITY, "mcp-live-progress-v1")
            .contains(WorkflowAssistanceCompiler.TEAM_CAPABILITY, ExternalWorkerBinding.CAPABILITY_GRANTS);
        ((ObjectNode) actions.at("/actions/0/execution/mcp")).put("toolSchemaHash", "sha256:" + "f".repeat(64));
        assertThat(compile().at("/workflowAssistance/contentHash").asText()).isNotEqualTo(hash);
        assertThatThrownBy(() -> ExternalWorkerBinding.runtimeCatalogue(published, actions)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void plannerSeesOnlyModelArgumentsWhileAppliedMcpRetainsTheWholeWireContract() {
        var original = actions.deepCopy();
        var projected = ExternalWorkerBinding.runtimeCatalogue(compile(), actions);
        assertThat(actions).isEqualTo(original);
        assertThat(actions.at("/actions/0/inputSchema/properties")).hasSize(9);
        var expected = List.of(List.of("instruction"), List.of("instruction", "evidenceRefs"), List.<String>of(), List.of("reason"));
        int index = 0;
        for (var item : projected.path("actions")) {
            var names = expected.get(index++);
            assertThat(item.path("params").findValuesAsText("name")).isEqualTo(names);
            assertThat(item.at("/inputSchema/properties")).hasSize(names.size());
            if (names.isEmpty()) assertThat(item.path("inputSchema").has("required")).isFalse();
            else assertThat(item.at("/inputSchema/required").toString()).isEqualTo(mapper.valueToTree(names).toString());
        }
        config.put("enabled", false);
        ExternalWorkerBinding.disableCommands(behavior, actions);
        for (var item : actions.path("actions")) assertThat(item.path("enabled").asBoolean(true)).isFalse();
        assertThat(compile().path("workflowAssistance").has("compiled")).isFalse();
        assertThat(ExternalWorkerBinding.runtimeCatalogue(mapper.createObjectNode(), original)).isSameAs(original);
    }

    @Test void untrustedBindingsCannotAddAuthorityOrRemoveBounds() {
        for (String key : List.of("applicationSubject", "revision", "maxCalls", "maxTokens", "maxSteers", "maxCostMicros",
            "maxEvents", "maxEventBytes", "gapSeconds", "retentionSeconds", "deliveryKeyId", "workerKeyId")) {
            var prior = worker.remove(key);
            assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
            worker.set(key, prior);
        }
        for (String url : List.of("http://service.org/events", "https://x.internal/events", "https://127.0.0.1/events",
            "https://user@service.org/events", "https://service.org/events?key=1", "https://service.org/../events",
            "https://service.org/./events", "https://service.org/a/../../events", "https://service.org/%2e%2e/events",
            "https://service.org/authorize", "https://app.example.org:8080/events")) {
            worker.put("deliveryUrl", url);
            assertThat(catchThrowable(this::compile)).as("Rejected destination: %s", url).isInstanceOf(ResponseStatusException.class);
        }
        worker.put("deliveryUrl", "https://app.example.org/review/events").put("secret", "forbidden");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        worker.remove("secret");
        worker.put("maxTokens", 10.5);
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        worker.put("maxTokens", 1000).put("deliveryKeyId", "worker");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        worker.put("deliveryKeyId", "app");
        root.putArray("delegatedProfiles").add("child");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        root.putArray("delegatedProfiles").add("repository-review");
        config.withArray("taskBindings").addObject().put("task", "SETUP").put("profileId", "manager");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        config.putArray("taskBindings");
        config.remove("goal");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
    }

    @Test void rejectsConfirmationOrAccessChangesAndAliases() {
        var start = (ObjectNode) actions.at("/actions/0");
        start.put("requiresConfirmation", true);
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        start.put("requiresConfirmation", false).put("accessMode", "READ");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        start.put("accessMode", "WRITE_ONLY").put("anonymousAllowed", true);
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        start.put("anonymousAllowed", false);
        var mcp = (ObjectNode) start.at("/execution/mcp");
        mcp.put("connectionRevision", 2);
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        mcp.put("connectionRevision", 1).put("connectionId", "different");
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
        mcp.put("connectionId", "conn");
        actions.withArray("actions").add(start.deepCopy().put("name", "alias"));
        assertThatThrownBy(this::compile).isInstanceOf(ResponseStatusException.class);
    }

    @Test void discoveryNeedsAnActualZeroToTwoTargetSteerTool() {
        configureAdaptive().put("id","adaptive.v2").put("decisionDigest","sha256:0d8a5afa25abdf04806bcab06e6843e1aa35ea7dbc78fbf278380452a5e576c9");
        var steer = (ObjectNode) actions.at("/actions/1/inputSchema");
        var required = steer.putArray("required");
        steer.get("properties").fieldNames().forEachRemaining(field -> {
            if (!List.of("instruction","resultRefs").contains(field)) required.add(field);
        });
        var refs = steer.withObject("/properties/resultRefs");
        var connections = mock(McpConnectionRepository.class);
        var discoveries = mock(McpDiscoverySnapshotRepository.class);
        var service = new ExternalWorkerPublication(connections,discoveries,mapper,mock(ExternalIntegrationEndpointPolicy.class));
        var deployment = new DeploymentEntity();
        var snapshot = reviewedSnapshot(deployment,connections,discoveries);
        ((ObjectNode)discovery.at("/tools/1")).set("inputSchema",steer);
        for (int[] limits : List.of(new int[]{0,2},new int[]{1,2},new int[]{0,1})) {
            refs.put("minItems",limits[0]).put("maxItems",limits[1]);
            snapshot.setSnapshotJson(discovery.toString()); snapshot.setContentHash(digest(discovery.toString()));
            var published = compile();
            if (limits[0]==0 && limits[1]==2) service.requireReviewed(deployment,published,actions,null);
            else assertThatThrownBy(() -> service.requireReviewed(deployment,published,actions,null))
                .hasMessageContaining("zero to two");
        }
    }

    @Test void publicationChecksSavedDiscoveryOwnershipTargetAndSchemaWithoutInvokingBusinessTools() {
        var connections = mock(McpConnectionRepository.class);
        var discoveries = mock(McpDiscoverySnapshotRepository.class);
        var endpoints = mock(ExternalIntegrationEndpointPolicy.class);
        var service = new ExternalWorkerPublication(connections, discoveries, mapper, endpoints);
        var deployment = new DeploymentEntity();
        reviewedSnapshot(deployment,connections,discoveries);
        var row = connections.findById("conn").orElseThrow();
        var published = compile();
        service.requireReviewed(deployment, published, actions, null);
        verifyNoInteractions(endpoints);
        service.requireReviewed(deployment, published, actions, "stage");
        verify(endpoints).requireWorkerDeliveryDns("app.example.org");
        String start = action("start"), steer = action("steer");
        worker.put("startAction", steer).put("steerAction", start);
        assertThatThrownBy(() -> service.requireReviewed(deployment, compile(), actions, null)).hasMessageContaining("v1 worker");
        worker.put("startAction", start).put("steerAction", steer);
        assertThatThrownBy(() -> service.requireReviewed(deployment, published, actions, "prod")).isInstanceOf(ResponseStatusException.class);
        row.setCustomerId("foreign");
        assertThatThrownBy(() -> service.requireReviewed(deployment, published, actions, null)).isInstanceOf(ResponseStatusException.class);
        row.setCustomerId("customer"); row.setConnectionModel("PUBLIC");
        assertThatThrownBy(() -> service.requireReviewed(deployment, published, actions, null)).isInstanceOf(ResponseStatusException.class);
        row.setConnectionModel("BUSINESS");
        ((ObjectNode) actions.at("/actions/0/inputSchema")).put("additionalProperties", true);
        assertThatThrownBy(() -> service.requireReviewed(deployment, published, actions, null)).isInstanceOf(ResponseStatusException.class);
    }

    private McpDiscoverySnapshotEntity reviewedSnapshot(DeploymentEntity deployment, McpConnectionRepository connections,
                                                         McpDiscoverySnapshotRepository discoveries) {
        deployment.setId("dep"); deployment.setCustomerId("customer");
        var row = new McpConnectionEntity();
        row.setDeploymentId("dep"); row.setCustomerId("customer"); row.setConnectionModel("BUSINESS");
        row.setStatus("ACTIVE"); row.setAuthStatus("CONFIGURED"); row.setRevision(1);
        row.setServerRef("server"); row.setTargetProfileId("stage"); row.setLastDiscoveryId("snapshot");
        when(connections.findById("conn")).thenReturn(Optional.of(row));
        var snapshot = new McpDiscoverySnapshotEntity();
        snapshot.setConnectionId("conn"); snapshot.setConnectionRevision(1);
        snapshot.setSnapshotJson(discovery.toString()); snapshot.setContentHash(digest(discovery.toString()));
        when(discoveries.findById("snapshot")).thenReturn(Optional.of(snapshot));
        return snapshot;
    }
}
