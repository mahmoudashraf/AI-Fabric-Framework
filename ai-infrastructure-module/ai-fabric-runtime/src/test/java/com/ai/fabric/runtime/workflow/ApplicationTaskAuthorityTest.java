package com.ai.fabric.runtime.workflow;

import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApplicationTaskAuthorityTest {
    @Test void onlyTheOriginalSignedExternalTurnIsEligibleForAnExercise() {
        var bundle = mock(WorkflowAssistanceBundle.class);
        when(bundle.assignmentChat()).thenReturn(true);
        when(bundle.backendWork()).thenReturn(true);
        when(bundle.externalIds()).thenReturn(java.util.Set.of("review"));
        when(bundle.content()).thenReturn(WorkflowAssistanceBundleTest.MAPPER.createObjectNode());
        var profile = mock(WorkflowAssistanceBundle.Profile.class);
        when(profile.id()).thenReturn("manager");
        when(profile.requiredScopes()).thenReturn(java.util.Set.of("workflow:execute"));
        when(bundle.select("CONVERSATION", null)).thenReturn(profile);
        var now = Instant.parse("2026-01-01T12:00:00Z");
        var platform = mock(AuthoringPlatformClient.class);
        when(platform.releaseId()).thenReturn("rel-test");
        var host = new RuntimeDurableGoalHost(bundle, platform, null, null, null, null, null, null, null,
            null, null, null, null, WorkflowAssistanceBundleTest.MAPPER, java.time.Clock.fixed(now, java.time.ZoneOffset.UTC));
        var turns = mock(RuntimeBudgetTurnScopes.class);
        var grant = new ChatQueryRequest.SpecialistApproval("review", "grant", "snapshot", "Inspect");
        var owner = RuntimeAuthContext.builder().subjectId("owner").subjectType(RuntimeAuthSubjectType.END_USER)
            .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
            .tenantId("tenant").deploymentId("brain").customerId("customer").issuer("backend")
            .audiences(List.of("brain")).sessionId("chat").expiresAt(now.plusSeconds(60)).build();
        var scope = ApplicationTaskAuthority.approvalScope(owner, "rel-test", "chat", "key", "Review", grant);
        var caller = owner.toBuilder().grantedScopes(List.of("chat:query","chat:messages","workflow:execute",scope)).build();
        var identity = RuntimeResolvedIdentity.builder().authContext(caller).build();
        var request = new ChatQueryRequest();
        request.setConversationId("chat");
        request.setQuery("Review");
        request.setApplicationTask("CONVERSATION");
        request.setSpecialistApprovals(List.of(grant));
        request.setConfigurationWork(ApplicationTaskAuthority.prepare(bundle, "rel-test", caller, request, "key", now));
        host.openAssignmentTurn(turns, request, identity, null);
        verify(turns).openAssignment(identity, null, "review", scope);
        request.setQuery("Changed");
        assertThatThrownBy(() -> host.openAssignmentTurn(turns, request, identity, null))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoMoreInteractions(turns);
    }

    @Test void internalOnlyIsExplicitSignedAndCannotAuthorizeAnExternalAssignment() {
        var bundle = org.mockito.Mockito.mock(WorkflowAssistanceBundle.class);
        org.mockito.Mockito.when(bundle.externalIds()).thenReturn(java.util.Set.of("review"));
        var owner = RuntimeAuthContext.builder().subjectId("owner").subjectType(RuntimeAuthSubjectType.END_USER)
            .tenantId("tenant").deploymentId("brain").customerId("customer").build();
        var auth = owner.toBuilder().grantedScopes(List.of(
            ApplicationTaskAuthority.internalScope(owner, "release", "chat", "key", "Explain"))).build();
        ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "key", "Explain", List.of());
        assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "key",
            "Explain", null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "key",
            "Explain", List.of(new ChatQueryRequest.SpecialistApproval("review", "grant", "snapshot", "Inspect"))))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "other",
            "Explain", List.of())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "key",
            "Different", List.of())).isInstanceOf(ResponseStatusException.class);
    }

    @Test void conversationAssignmentCannotCrossOwnerMessageSnapshotOrRelease() {
        var bundle = org.mockito.Mockito.mock(WorkflowAssistanceBundle.class);
        org.mockito.Mockito.when(bundle.externalIds()).thenReturn(java.util.Set.of("review"));
        var grant = new ChatQueryRequest.SpecialistApproval("review", "grant", "snapshot", "Inspect file");
        var identity = RuntimeAuthContext.builder().subjectId("owner").subjectType(RuntimeAuthSubjectType.END_USER)
            .tenantId("tenant").deploymentId("brain").customerId("customer").build();
        var signature = ApplicationTaskAuthority.approvalScope(identity, "release", "chat", "key", "Review", grant);
        var auth = identity.toBuilder().grantedScopes(List.of(signature)).build();
        ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "key", "Review", List.of(grant));
        for (var wrong : List.of(auth.toBuilder().subjectId("other").build(), auth.toBuilder().tenantId("different").build(),
                auth.toBuilder().customerId("different").build(), auth.toBuilder().deploymentId("different").build(), identity))
            assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release", wrong, "chat", "key", "Review",
                List.of(grant))).isInstanceOf(ResponseStatusException.class);
        for (var changed : List.of(List.of(grant, grant), List.of(new ChatQueryRequest.SpecialistApproval("review", "grant", "other", "Inspect file")),
                List.of(new ChatQueryRequest.SpecialistApproval("review", "grant", "snapshot", "Other objective"))))
            assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release", auth, "chat", "key", "Review",
                changed)).isInstanceOf(ResponseStatusException.class);
        for (var field : List.of("release", "chat", "key", "Review"))
            assertThatThrownBy(() -> ApplicationTaskAuthority.verifyApprovals(bundle, "release".replace(field, "x"), auth,
                "chat".replace(field, "x"), "key".replace(field, "x"), "Review".replace(field, "x"), List.of(grant)))
                .isInstanceOf(ResponseStatusException.class);
    }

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
