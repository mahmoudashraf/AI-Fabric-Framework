package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskCompiler;
import com.ai.fabric.platform.backend.deployment.tasks.ManagedTaskFixtures;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretOwnerType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretScopeType;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskClientPropertiesTest {
    @Test void consoleKeepsOperatorAssertionAndSuppliesOnlyTheTargetTaskKey() {
        var config = new TaskClientProperties(List.of(binding));
        var key = com.ai.fabric.platform.backend.security.RuntimePrivateAccessSupport.TRUSTED_BACKEND_API_KEY_HEADER;
        var proxy = java.util.Map.of(key, "root", "X-AIFABRIC-RUNTIME-AUTHORIZATION", "operator");
        assertThat(config.consoleHeaders(deployment, "target", binding.taskBundleHash(), "other", secrets, proxy)).isSameAs(proxy);
        assertThatThrownBy(() -> config.consoleHeaders(deployment, "target", "old", "plan", secrets, proxy))
            .hasMessageContaining("MISMATCH");
        store(API, "different");
        assertThatThrownBy(() -> config.consoleHeaders(deployment, "target", binding.taskBundleHash(), "plan", secrets, proxy))
            .hasMessageContaining("CREDENTIAL_REQUIRED");
        store(API, "target");
        assertThat(config.consoleHeaders(deployment, "target", binding.taskBundleHash(), "plan", secrets, proxy))
            .containsEntry(key, "synthetic-" + API).containsEntry("X-AIFABRIC-TASK-CALLER", "console")
            .containsEntry("X-AIFABRIC-RUNTIME-AUTHORIZATION", "operator").doesNotContainValue("root");
        verify(repository, never()).findById(SIGNING);
    }

    private static final String API = "MANAGED_TASK_CLIENT_API_KEY_FIXTURE";
    private static final String SIGNING = "MANAGED_TASK_CLIENT_SIGNING_KEY_FIXTURE";
    private final DeploymentEntity deployment = new DeploymentEntity();
    private final DeploymentVersionEntity version = new DeploymentVersionEntity();
    private final PlatformSecretRepository repository = mock(PlatformSecretRepository.class);
    private final PlatformSecretService secrets = new PlatformSecretService(repository, null, new MockEnvironment());
    private ObjectNode behavior;
    private TaskClientProperties.Binding binding;

    @BeforeEach void prepare() throws Exception {
        deployment.setId("dep");
        deployment.setCustomerId("customer");
        deployment.setTenantId("tenant");
        version.setDeploymentId("dep");
        var mapper = new ObjectMapper();
        var authored = ManagedTaskFixtures.behavior(mapper);
        authored.withArray("/managedTasks/tasks").add(((ObjectNode) authored.at("/managedTasks/tasks/0")).deepCopy().put("code", "plan"));
        behavior = new ManagedTaskCompiler(mapper).compileBehavior(authored, null);
        behavior.putObject("workflowAssistance").put("enabled", true).put("entryPoint", "BUSINESS_CHAT")
            .putArray("profiles").addObject().put("id", "repository-review").put("execution", "EXTERNAL").putObject("external").put("applicationSubject", "app:worker");
        binding = approval(List.of("plan", "assess-request"), API, SIGNING);
    }

    private TaskClientProperties.Binding approval(List<String> codes, String api, String signing) {
        return new TaskClientProperties.Binding("dep", "customer", "tenant", "target",
            behavior.at("/managedTasks/contentHash").asText(), codes, "app:tasks", "journey", "brain", api, signing);
    }

    private void store(String name, String target) {
        var entity = new PlatformSecretEntity();
        entity.setName(name);
        entity.setSecretValue("synthetic-" + name);
        entity.setDeploymentId("dep");
        entity.setTargetProfileId(target);
        entity.setOwnerType(PlatformSecretOwnerType.PLATFORM_MANAGED);
        entity.setScopeType(PlatformSecretScopeType.DEPLOYMENT_MANAGED);
        entity.setManagedByPlatform(true);
        when(repository.findById(name)).thenReturn(Optional.of(entity));
    }

    private List<RailwayEnvVarSummary> select(TaskClientProperties.Binding... approvals) {
        return new TaskClientProperties(List.of(approvals)).select(deployment, version, "target", behavior, secrets);
    }

    @Test void publishesOnlyTargetOwnedReferencesAndClearsAllSixOnRemoval() {
        store(API, "target");
        store(SIGNING, "target");
        var env = select(binding);
        assertThat(env).containsExactly(
            new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_API_KEY", "${secret:" + API + "}"),
            new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_SIGNING_KEY", "${secret:" + SIGNING + "}"),
            new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_SUBJECT", "app:tasks"),
            new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_CODES", "plan,assess-request"),
            new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_ISSUER", "journey"),
            new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_AUDIENCE", "brain"));
        for (String ref : List.of(API, SIGNING)) {
            assertThat(secrets.resolveSecretForDeployment(ref, "dep", "target")).isEqualTo("synthetic-" + ref);
        }
        assertThat(select()).containsExactlyElementsOf(env.stream().map(e -> new RailwayEnvVarSummary(e.key(), "")).toList());
        assertThat(new TaskClientProperties(List.of(binding)).select(deployment, version, "other", behavior, secrets)).isEqualTo(select());
    }

    @Test void rejectsMissingOrUnscopedCredentialsAndUntrustedAliases() {
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("TARGET_CREDENTIAL");
        store(API, "target");
        store(SIGNING, null);
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("TARGET_CREDENTIAL");
        store(SIGNING, "other");
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("TARGET_CREDENTIAL");
        assertThatThrownBy(() -> approval(List.of("plan"), API, API)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> approval(List.of("plan"), "OPENAI_API_KEY", SIGNING)).isInstanceOf(IllegalArgumentException.class);
        for (var alias : List.of(new RailwayEnvVarSummary("LOOMAI_TASK_CLIENT_SUBJECT", "forged"),
            new RailwayEnvVarSummary("OTHER", "${secret: " + API + "}"))) {
            assertThatThrownBy(() -> TaskClientProperties.rejectAliases(List.of(alias))).hasMessageContaining("RESERVED");
        }
    }

    @Test void staleAmbiguousAndWrongOwnerApprovalsFailBeforeSecretLookup() {
        assertThatThrownBy(() -> select(binding, binding)).hasMessageContaining("MISMATCH");
        assertThatThrownBy(() -> select(approval(List.of("missing"), API, SIGNING))).hasMessageContaining("TASK_MISSING");
        deployment.setTenantId("other");
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("MISMATCH");
        deployment.setTenantId("tenant");
        behavior.withObject("/managedTasks").put("contentHash", "sha256:" + "0".repeat(64));
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("MISMATCH");
        verifyNoInteractions(repository);
    }

    @Test void neitherAuthoredNorEffectiveScopeCanWidenAndWorkerIdentityIsSeparate() {
        var task = (ObjectNode) behavior.at("/managedTasks/tasks/0");
        for (String field : List.of("readActions", "writeActions", "vectorSpaces", "specialistRef")) {
            task.putArray(field).add("extra");
            assertThatThrownBy(() -> select(binding)).hasMessageContaining("INLINE_SCOPE");
            task.remove(field);
        }
        behavior.withObject("/workflowAssistance/profiles/0/external").put("applicationSubject", "app:tasks");
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("SUBJECT_REUSED");
        behavior.withObject("/workflowAssistance/profiles/0/external").put("applicationSubject", "app:worker");
        ((ObjectNode) behavior.at("/managedTasks/compiled/tasks/0")).withArray("requiredScopes").add("action:extra");
        assertThatThrownBy(() -> select(binding)).hasMessageContaining("INLINE_SCOPE");
        verifyNoInteractions(repository);
    }
}
