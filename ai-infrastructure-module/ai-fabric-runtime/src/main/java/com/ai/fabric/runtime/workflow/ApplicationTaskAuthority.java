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
record ApplicationTaskAuthority(String owner, String session, String clarification,
                                List<ChatQueryRequest.SpecialistApproval> approvals, long clarificationRevision) {
    ApplicationTaskAuthority {
        approvals = approvals == null ? List.of() : List.copyOf(approvals);
    }
    ApplicationTaskAuthority(String owner, String session, String clarification) { this(owner, session, clarification, List.of(), 0); }

    static String approvalScope(RuntimeAuthContext auth, String release, String conversation, String key, String query,
                                ChatQueryRequest.SpecialistApproval approval) {
        return assignmentScope(List.of("conversation-assignment-v1", auth.getTenantId(), auth.getCustomerId(), auth.getDeploymentId(),
            release, auth.ownerId(), conversation, key, query, approval.specialistId(), approval.reviewGrantRef(),
            approval.snapshotRef(), approval.objective()));
    }

    static String internalScope(RuntimeAuthContext auth, String release, String conversation, String key, String query) {
        return assignmentScope(List.of("conversation-internal-v1", auth.getTenantId(), auth.getCustomerId(),
            auth.getDeploymentId(), release, auth.ownerId(), conversation, key, query));
    }

    private static String assignmentScope(List<String> fields) {
        // Length framing binds exact UTF-8 fields. No raw grant or objective goes into caller scopes.
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            for (var field : fields) {
                byte[] value = field.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                hash.update(java.nio.ByteBuffer.allocate(4).putInt(value.length).array());
                hash.update(value);
            }
            return "assignment:" + java.util.HexFormat.of().formatHex(hash.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static void verifyApprovals(WorkflowAssistanceBundle bundle, String release, RuntimeAuthContext auth, String conversation,
                                String key, String query, List<ChatQueryRequest.SpecialistApproval> grants) {
        if (grants == null || grants.size() > bundle.externalIds().size()) throw denied();
        // An explicit internal turn cannot be made by stripping the grants from an approved message.
        if (grants.isEmpty() && !auth.getGrantedScopes().contains(internalScope(auth, release, conversation, key, query)))
            throw denied();
        var seen = new java.util.HashSet<String>();
        for (var grant : grants) {
            if (grant == null || grant.specialistId() == null || !bundle.externalIds().contains(grant.specialistId())
                || !seen.add(grant.specialistId()) || !validKey(grant.reviewGrantRef()) || !validKey(grant.snapshotRef())
                || grant.objective() == null || grant.objective().isBlank() || grant.objective().length() > 2048
                || !auth.getGrantedScopes().contains(approvalScope(auth, release, conversation, key, query, grant))) throw denied();
        }
    }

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
        if (!bundle.backendWork() || release == null || release.isBlank()) throw denied();
        if (body.getConfigurationWork() != null || body.getApplicationTask() == null
            || !validKey(key)
            || body.getQuery() == null || body.getQuery().isBlank() || body.getQuery().length() > 8000
            || body.getConversationId() == null || body.getConversationId().isBlank()
            || body.getContext() != null || body.getAttachments() != null || body.getActionDraftSubmission() != null
            || body.getPromptPreview() != null || body.getMode() != null || body.getPosition() != null
            || !body.getUnexpectedFields().isEmpty()) throw new ResponseStatusException(BAD_REQUEST, "INVALID_APPLICATION_TASK");
        if (bundle.assignmentChat()) {
            if (!"CONVERSATION".equals(body.getApplicationTask())) throw denied();
            verifyApprovals(bundle, release, auth, body.getConversationId(), key, body.getQuery(), body.getSpecialistApprovals());
        } else if (body.getSpecialistApprovals() != null) throw denied();
        WorkflowAssistanceBundle.Profile profile;
        try { profile = bundle.select(body.getApplicationTask(), null); }
        catch (IllegalArgumentException invalid) { throw new ResponseStatusException(BAD_REQUEST, "WORKFLOW_TASK_UNAVAILABLE"); }
        if (!auth.getGrantedScopes().containsAll(profile.requiredScopes())) throw denied();
        String goal = (bundle.assignmentChat() ? ai.fabric.execution.gateway.GoalExecutionRequest.TEAM_PREFIX : "task-") + java.util.UUID.nameUUIDFromBytes(String.join("\u0000", auth.getTenantId(),
            auth.getDeploymentId(), auth.ownerId(), body.getConversationId(), key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new ConfigurationWork(goal, key, body.getApplicationTask(), profile.id(), release, bundle.contentHash(),
            !bundle.assignmentChat() && !bundle.writesAllowed(profile), bundle.content().at("/policy/maxCorrections").intValue(), true, goal, goal, auth.getExpiresAt(), 1, 0, 1);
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
