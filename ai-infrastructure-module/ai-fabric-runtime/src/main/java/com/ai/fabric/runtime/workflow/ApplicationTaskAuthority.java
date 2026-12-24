package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.context.TrustedExecutionContext;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest.ConfigurationWork;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** A signed backend assertion can delegate its remaining lifetime, never its bearer credential. */
record ApplicationTaskAuthority(String owner, String session, String clarification) {
    static ApplicationTaskAuthority capture(RuntimeAuthContext auth, String clarification) {
        return new ApplicationTaskAuthority(auth.ownerId(), auth.getSessionId(), clarification);
    }

    static void requireCaller(RuntimeAuthContext auth, Instant now) {
        if (auth == null || auth.getSubjectType() != RuntimeAuthSubjectType.END_USER
            || auth.getAuthMode() != RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED
            || auth.getCallerType() != RuntimeAuthCallerType.TRUSTED_BACKEND
            || auth.ownerId() == null || auth.ownerId().isBlank() || auth.ownerId().startsWith("authoring:")
            || auth.getTenantId() == null || auth.getDeploymentId() == null || auth.getCustomerId() == null
            || auth.getIssuer() == null || auth.getAudiences().isEmpty()
            || !auth.getGrantedScopes().containsAll(Set.of("chat:query", "chat:messages", WorkflowAssistanceBundle.APPLICATION_SCOPE))
            || auth.getGrantedScopes().contains("configuration:author")) throw denied();
        if (auth.getExpiresAt() == null || !now.isBefore(auth.getExpiresAt()))
            throw new ResponseStatusException(UNAUTHORIZED, "WORKFLOW_REAUTHENTICATION_REQUIRED");
    }

    static boolean validKey(String key) {
        return key != null && key.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,119}");
    }

    static ConfigurationWork prepare(WorkflowAssistanceBundle bundle, String release, RuntimeAuthContext auth,
                                     ChatQueryRequest body, String key, Instant now) {
        requireCaller(auth, now);
        if (!bundle.applicationTask() || release == null || release.isBlank()) throw denied();
        if (body.getConfigurationWork() != null || body.getApplicationTask() == null
            || !validKey(key)
            || body.getQuery() == null || body.getQuery().isBlank() || body.getQuery().length() > 8000
            || body.getConversationId() == null || body.getConversationId().isBlank()
            || body.getContext() != null || body.getAttachments() != null || body.getActionDraftSubmission() != null
            || body.getPromptPreview() != null || body.getMode() != null || body.getPosition() != null
            || !body.getUnexpectedFields().isEmpty()) throw new ResponseStatusException(BAD_REQUEST, "INVALID_APPLICATION_TASK");
        WorkflowAssistanceBundle.Profile profile;
        try { profile = bundle.select(body.getApplicationTask(), null); }
        catch (IllegalArgumentException invalid) { throw new ResponseStatusException(BAD_REQUEST, "WORKFLOW_TASK_UNAVAILABLE"); }
        if (!auth.getGrantedScopes().containsAll(profile.requiredScopes())) throw denied();
        String goal = "task-" + java.util.UUID.nameUUIDFromBytes(String.join("\u0000", auth.getTenantId(),
            auth.getDeploymentId(), auth.ownerId(), body.getConversationId(), key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new ConfigurationWork(goal, key, body.getApplicationTask(), profile.id(), release, bundle.contentHash(),
            !bundle.writesAllowed(profile), bundle.content().at("/policy/maxCorrections").intValue(), true, goal, goal, auth.getExpiresAt(), 1, 0, 1);
    }

    RuntimeResolvedIdentity restore(RuntimeDurableGoalHost.Root root, TrustedExecutionContext trusted, Instant now) {
        if (!owner.equals(trusted.initiator().principalId())) throw denied();
        var auth = RuntimeAuthContext.builder().subjectId(owner).sessionId(session).subjectType(RuntimeAuthSubjectType.END_USER)
            .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
            .tenantId(trusted.tenantId()).deploymentId(trusted.deploymentId()).customerId(root.customerId())
            .issuer(root.issuer()).audiences(root.audiences()).expiresAt(root.work().authorityDeadline())
            .grantedScopes(List.copyOf(trusted.grantedScopes())).build();
        requireCaller(auth, now);
        return RuntimeResolvedIdentity.builder().authContext(auth).warnings(List.of()).build();
    }

    void verifyOwner(RuntimeDurableGoalHost.Root root, RuntimeAuthContext caller, Instant now) {
        requireCaller(caller, now);
        if (!owner.equals(caller.ownerId()) || !Objects.equals(root.customerId(), caller.getCustomerId())
            || !Objects.equals(root.issuer(), caller.getIssuer())
            || !Set.copyOf(root.audiences()).equals(Set.copyOf(caller.getAudiences()))) throw denied();
    }

    private static ResponseStatusException denied() {
        return new ResponseStatusException(FORBIDDEN, "APPLICATION_TASK_AUTHORITY_REQUIRED");
    }
}
