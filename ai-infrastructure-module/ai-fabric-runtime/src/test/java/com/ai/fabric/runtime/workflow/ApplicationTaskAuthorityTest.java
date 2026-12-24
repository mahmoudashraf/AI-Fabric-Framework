package com.ai.fabric.runtime.workflow;

import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class ApplicationTaskAuthorityTest {
    @Test void trustedGrantIsScopedToOneOwnerAndExpiresWithoutMintingAnotherCredential() throws Exception {
        var compiled = (ObjectNode) WorkflowAssistanceBundleTest.MAPPER.readTree(
            new ClassPathResource("application-task-compiler-fixture.json").getContentAsByteArray());
        var bundle = WorkflowAssistanceBundleTest.bundle(compiled);
        var scopes = new ArrayList<>(bundle.select("CATALOGUE_REVIEW", null).requiredScopes());
        scopes.addAll(List.of("chat:query", "chat:messages"));
        var now = Instant.parse("2026-01-01T12:00:00Z");
        var auth = RuntimeAuthContext.builder().subjectId("alice").subjectType(RuntimeAuthSubjectType.END_USER)
            .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
            .tenantId("tenant").deploymentId("brain").customerId("customer").issuer("backend")
            .audiences(List.of("brain")).sessionId("original").expiresAt(now.plusSeconds(30)).grantedScopes(scopes).build();
        var body = new ChatQueryRequest();
        body.setQuery("Review"); body.setConversationId("thread"); body.setApplicationTask("CATALOGUE_REVIEW");
        var work = ApplicationTaskAuthority.prepare(bundle, "release", auth, body, "message-one", now);
        assertThat(work.authorityDeadline()).isEqualTo(auth.getExpiresAt());
        assertThat(work.previewOnly()).isTrue();
        assertThat(work.goalMode()).isTrue();
        assertThat(work.profileId()).isEqualTo("catalogue");
        assertThatThrownBy(() -> bundle.select("CONFIGURATION", null)).hasMessage("WORKFLOW_TASK_UNAVAILABLE");
        var grant = ApplicationTaskAuthority.capture(auth, null);
        var root = new RuntimeDurableGoalHost.Root(work, "thread", 1, "message-one", 0, null, null,
            auth.getIssuer(), auth.getAudiences(), auth.getCustomerId(), grant);
        var trusted = RuntimeDurableGoalHost.trusted(RuntimeResolvedIdentity.builder().authContext(auth).build(), "thread");
        assertThat(grant.restore(root, trusted, now).ownerId()).isEqualTo("alice");
        assertThatThrownBy(() -> grant.restore(root, trusted, now.plusSeconds(30)))
            .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode().value()).isEqualTo(401));
        for (var changed : List.of(auth.toBuilder().subjectId("bob").build(), auth.toBuilder().customerId("elsewhere").build(),
            auth.toBuilder().issuer("other").build(), auth.toBuilder().audiences(List.of("other")).build()))
            assertThatThrownBy(() -> grant.verifyOwner(root, changed, now)).isInstanceOf(ResponseStatusException.class);
        for (String scope : scopes) {
            var reduced = auth.toBuilder().grantedScopes(scopes.stream().filter(value -> !value.equals(scope)).toList()).build();
            assertThatThrownBy(() -> ApplicationTaskAuthority.prepare(bundle, "release", reduced, body, "message-one", now))
                .isInstanceOf(ResponseStatusException.class);
        }
        body.setConfigurationWork(work);
        assertThatThrownBy(() -> ApplicationTaskAuthority.prepare(bundle, "release", auth, body, "message-one", now))
            .isInstanceOf(ResponseStatusException.class);
        ((ObjectNode) compiled.at("/policy")).put("maxWriteSteps", 1);
        assertThatThrownBy(() -> WorkflowAssistanceBundleTest.bundle(compiled)).isInstanceOf(IllegalStateException.class);
    }
}
