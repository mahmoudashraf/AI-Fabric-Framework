package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.gateway.AIExecutionGateway;
import ai.fabric.execution.gateway.DurableAIExecutionGateway;
import ai.fabric.execution.gateway.DurableGoalExecutionHost;
import ai.fabric.execution.specialist.*;
import ai.fabric.intent.action.*;
import ai.fabric.intent.action.connector.*;
import ai.fabric.intent.orchestration.OrchestrationContext;
import ai.fabric.intent.orchestration.pipeline.PipelineContext;
import ai.fabric.intent.orchestration.workflow.ConversationTeam;
import ai.fabric.intent.orchestration.workflow.WorkflowDelegationProfile;
import com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import static com.ai.fabric.runtime.workflow.WorkflowAssistanceBundleTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConversationTeamBindingTest {
    @Test void advertisedTeamCannotRunAnUnboundOrdinaryTurn() {
        var descriptor = new WorkflowDelegationProfile("reader", "hash", "Read.", List.of("read"));
        var team = new ConversationTeam("team", "Coordinate.", List.of(new ConversationTeam.Member(descriptor, "Reader")));
        var guard = new ConversationTeamGuard(team, 47, mock(ConversationTeamCapabilities.class));
        var input = PipelineContext.from("Request", OrchestrationContext.builder().userId("applicant").mode("standard").build());
        assertThat(guard.process(input).isShouldTerminate()).isTrue();
    }

    @Test void entryPointsDoNotDefaultToAuthoringWhenMisspelledOrMixed() throws Exception {
        var original = (ObjectNode) fixture().path("compiled");
        assertThatThrownBy(() -> bundle(original.deepCopy().put("entryPoint", "OTHER"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bundle(original.deepCopy().put("managerMode", "DELEGATE_ONLY"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bundle(original.deepCopy().put("entryPoint", "BUSINESS_CHAT"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> bundle(original).worker("manager")).isInstanceOf(IllegalStateException.class);
        assertThat(bundle(original).externalIds()).isEmpty();
    }

    private static ObjectNode workerArtifact() {
        var content = MAPPER.createObjectNode().put("contractVersion", WorkflowAssistanceBundle.CONTRACT)
            .put("entryPoint", "BUSINESS_CHAT").put("managerMode","DELEGATE_ONLY").put("defaultProfileId", "manager");
        content.putArray("taskBindings");
        content.putObject("goal").put("enabled", true);
        content.putObject("policy").put("maxWriteSteps", 3);
        var resource = content.putArray("resources").addObject().put("kind", "SpecialistPromptProfile");
        resource.putObject("metadata").put("name", "workflow-review");
        resource.putObject("spec").put("constraints", "Review approved evidence.");
        var manager = content.putArray("profiles").addObject().put("id","manager").put("name","Manager")
            .put("specialistRef","workflow-manager@1");
        manager.putArray("requiredScopes").add("specialist:workflow-manager@1").add("specialist:workflow-review@1");
        manager.putArray("delegatedProfiles").add("review");
        var profile = content.withArray("profiles").addObject().put("id", "review").put("name", "Reviewer")
            .put("specialistRef","workflow-review@1").put("execution", "EXTERNAL");
        var scopes = profile.putArray("requiredScopes").add("specialist:workflow-review@1").add("action:worker_record_proposal");
        var names = profile.putArray("allowedActions").add("worker_record_proposal");
        var worker = profile.putObject("external").put("bindingId", "reviews").put("revision", 1)
            .put("applicationSubject", "app:review").put("workerKeyId", "event").put("deliveryKeyId", "delivery")
            .put("deliveryUrl", "https://app.example.org/review/events").put("maxSteers", 2).put("maxCalls", 15)
            .put("maxTokens", 10000).put("maxCostMicros", 100000).put("maxEvents", 100).put("maxEventBytes", 32768)
            .put("gapSeconds", 30).put("retentionSeconds", 600);
        var pins = content.putObject("workerActionPins");
        for (var command : List.of("start", "steer", "status", "cancel")) {
            String name = "remote_" + command;
            worker.put(command + "Action", name);
            names.add(name);
            scopes.add("action:" + name);
            pins.putObject(name).put("connectionId", "connection").put("serverRef", "server")
                .put("targetProfileId", "stage").put("connectionRevision", 1).put("toolName", command)
                .put("toolSchemaHash", "sha256:" + "a".repeat(64));
        }
        return content;
    }

    @Test void guidanceAndDiscoveryComeOnlyFromTheVerifiedExternalProfile() throws Exception {
        var content = workerArtifact();
        var member = content.withObject("/profiles/1").put("managerGuidance","Follow up on a material gap");
        var worker = member.withObject("/external");
        var profile = worker.putObject("decisionProfile").put("id","adaptive.v2")
            .put("decisionDigest","sha256:0d8a5afa25abdf04806bcab06e6843e1aa35ea7dbc78fbf278380452a5e576c9").put("outcomeDigest","sha256:92627cf45f2b1de6169c65ffec5712cc08572ba44f1b90b126b6cd2237517198");
        var verified = bundle(content);
        assertThat(verified.managerGuidance("review")).isEqualTo("Follow up on a material gap");
        assertThat(verified.managerGuidance("manager")).isNull();
        assertThat(verified.worker("review").has("managerGuidance")).isFalse();
        profile.put("id","adaptive.v1");
        assertThatThrownBy(() -> bundle(content)).isInstanceOf(IllegalStateException.class);
        profile.put("id","adaptive.v2");
        worker.put("maxEventBytes",32769);
        assertThatThrownBy(() -> bundle(content)).isInstanceOf(IllegalStateException.class);
        worker.put("maxEventBytes",8192);
        member.put("managerGuidance","x".repeat(4001));
        assertThatThrownBy(() -> bundle(content)).isInstanceOf(IllegalStateException.class);
        member.remove("managerGuidance");
        content.withObject("/profiles/0").put("managerGuidance","Misplaced");
        assertThatThrownBy(() -> bundle(content)).isInstanceOf(IllegalStateException.class);
    }

    @Test void workerIsAnIsolatedTeamMemberWithImmutablePins() throws Exception {
        var worker = bundle(workerArtifact());
        assertThat(worker.externalWorker()).isTrue();
        assertThat(worker.businessChat()).isTrue();
        assertThat(worker.authoring()).isFalse();
        assertThat(worker.byId("review").allowedActions()).hasSize(5);
        ((ObjectNode) worker.worker("review")).remove("deliveryKeyId");
        ((ObjectNode) worker.workerActionPins()).removeAll();
        assertThat(worker.worker("review").get("deliveryKeyId").textValue()).isEqualTo("delivery");
        assertThat(worker.workerActionPins()).hasSize(4);
        assertThatThrownBy(() -> worker.select("CONFIGURATION", null)).hasMessage("WORKFLOW_TASK_UNAVAILABLE");
        assertThat(worker.byId("manager").allowedActions()).isEmpty();
        var platform = mock(AuthoringPlatformClient.class);
        when(platform.enabled()).thenReturn(true);
        assertThat(new AuthoringToolActionContributor(worker, platform, MAPPER).getHandlers()).isEmpty();
    }

    @Test void malformedOrRetiredWorkerCannotAcquireAuthorityUnderANewHash() {
        var retired = workerArtifact().put("entryPoint", "EXTERNAL_WORKER");
        assertInvalid(retired);
        var mixed = workerArtifact();
        mixed.withObject("/profiles/1/external").putArray("workerCapabilities").add("RETIRED");
        assertInvalid(mixed);
        var wrong = workerArtifact();
        wrong.withObject("/profiles/1").put("execution", "INTERNAL");
        assertInvalid(wrong);
    }

    @Test void rehashedWorkerStillNeedsValidAuthorityPinsAndLimits() {
        var content = workerArtifact();
        content.withObject("/profiles/1/external").put("maxCostMicros", 0);
        assertInvalid(content);
        content = workerArtifact();
        content.withObject("/profiles/1/external").put("workerKeyId", "delivery");
        assertInvalid(content);
        content = workerArtifact();
        content.withObject("/profiles/1/external").put("deliveryUrl", "https://user@example.org/events");
        assertInvalid(content);
        content = workerArtifact();
        content.withObject("/workerActionPins/remote_start").put("connectionRevision", 2);
        assertInvalid(content);
        content = workerArtifact();
        content.withObject("/workerActionPins").remove("remote_status");
        assertInvalid(content);
        content = workerArtifact();
        content.withArray("/profiles/1/requiredScopes").add("configuration:author");
        assertInvalid(content);
        content = workerArtifact();
        content.withArray("taskBindings").addObject().put("task", "CONFIGURATION").put("profileId", "manager");
        assertInvalid(content);
    }

    private static void assertInvalid(ObjectNode content) {
        assertThatThrownBy(() -> bundle(content)).isInstanceOf(IllegalStateException.class);
    }

    @Test void workerReadbackRequiresTheActiveHostAndExactCommandCatalogue() throws Exception {
        var bundle = bundle(workerArtifact());
        var beans = new StaticListableBeanFactory();
        var specialists = mock(SpecialistRegistry.class);
        var root = bundle.byId("review");
        var registered = mock(RegisteredSpecialist.class, RETURNS_DEEP_STUBS);
        when(specialists.requireRegistered(root.specialist())).thenReturn(registered);
        when(registered.source()).thenReturn(SpecialistDefinitionSource.MANIFEST);
        when(registered.id()).thenReturn(root.specialist());
        when(registered.definition().instructions().promptOverlay()).thenReturn("Review approved evidence.");
        var execution = registered.definition().executionProfile();
        when(execution.workflowPolicy().goalMode()).thenReturn(true);
        when(execution.workflowPolicy().goal().delegatedProfiles()).thenReturn(List.of());
        when(execution.workflowPolicy().maxWrites()).thenReturn(3);
        when(execution.writeEnabled()).thenReturn(true);
        when(execution.writePolicy()).thenReturn(SpecialistWritePolicy.ACTION_POLICY);
        var capabilities = execution.requestedCapabilities();
        when(capabilities.visibleActions()).thenReturn(root.allowedActions());
        when(capabilities.requestableReadActions()).thenReturn(Set.of("remote_status"));
        when(capabilities.proposableWriteActions()).thenReturn(Set.of("remote_start", "remote_steer", "remote_cancel", "worker_record_proposal"));
        var actions = mock(AIActionRegistry.class);
        var catalog = mock(ConnectorActionCatalogService.class);
        var definitions = new ArrayList<ConnectorActionDefinition>();
        for (String name : root.allowedActions()) {
            var mode = name.equals("remote_status") ? ActionAccessMode.READ : ActionAccessMode.WRITE_ONLY;
            var metadata = AIActionMetaData.builder().name(name).accessMode(mode).anonymousAllowed(false).confirmationRequired(false).build();
            when(actions.findMetadata(name)).thenReturn(java.util.Optional.of(metadata));
            if (name.equals("worker_record_proposal")) {
                when(actions.findHandler(name)).thenReturn(java.util.Optional.of(mock(AIActionHandler.class)));
                continue;
            }
            when(actions.findHandler(name)).thenReturn(java.util.Optional.of(mock(ConnectorAIActionHandler.class)));
            var definition = mock(ConnectorActionDefinition.class);
            when(definition.name()).thenReturn(name);
            when(definition.adapterType()).thenReturn("mcp-tool");
            when(definition.accessMode()).thenReturn(mode);
            var pin = (ObjectNode) bundle.workerActionPins().get(name);
            when(definition.execution()).thenReturn(Map.of("adapterType", "mcp-tool", "retry", Map.of("maxAttempts", 1),
                "mcp", pin.put("schemaDriftPolicy", "BLOCK_RELEASE")));
            definitions.add(definition);
        }
        when(catalog.getCatalog()).thenReturn(new ConnectorActionCatalog(definitions, List.of(), List.of(), List.of()));
        beans.addBean("registry", specialists);
        beans.addBean("gateway", mock(DurableAIExecutionGateway.class));
        beans.addBean("host", mock(DurableGoalExecutionHost.class));
        beans.addBean("support", new WorkflowRuntimeConfiguration.WorkerSupport(MAPPER,
            beans.getBeanProvider(WorkflowAssistanceStatus.WorkerReadiness.class), actions, catalog, "stage"));
        var status = new WorkflowAssistanceStatus(bundle, beans.getBeanProvider(SpecialistRegistry.class),
            mock(AuthoringPlatformClient.class), MAPPER, beans.getBeanProvider(ConversationTeamGuard.class),
            beans.getBeanProvider(WorkflowRuntimeConfiguration.WorkerSupport.class));
        status.setDurableSupport(beans.getBeanProvider(AIExecutionGateway.class), beans.getBeanProvider(DurableGoalExecutionHost.class),
            beans.getBeanProvider(RuntimeBudgetTurnScopes.class));
        assertThat(status.status()).containsEntry("workerBound", false).containsEntry("ready", false);
        beans.addBean("worker", (WorkflowAssistanceStatus.WorkerReadiness) candidate -> candidate == bundle);
        // The isolated host can be ready without a conversation guard, but the team must not be.
        assertThat(beans.getBean(WorkflowRuntimeConfiguration.WorkerSupport.class).ready(bundle, specialists)).isTrue();
        assertThat(status.status()).containsEntry("workerBound", false).containsEntry("teamBound", false)
            .containsEntry("contentHash", bundle.contentHash()).doesNotContainKeys("worker", "workerActionPins");
        when(definitions.getFirst().execution()).thenReturn(Map.of());
        assertThat(beans.getBean(WorkflowRuntimeConfiguration.WorkerSupport.class).ready(bundle, specialists)).isFalse();
        assertThat(status.status()).containsEntry("workerBound", false).containsEntry("autonomousEnabled", false);
    }
}
