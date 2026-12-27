package com.ai.fabric.runtime.workflow;

import ai.fabric.execution.context.TrustedExecutionContext;
import ai.fabric.execution.gateway.*;
import ai.fabric.execution.specialist.SpecialistDefinition;
import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.execution.state.*;
import ai.fabric.intent.action.*;
import ai.fabric.intent.action.invocation.*;
import ai.fabric.intent.action.connector.*;
import com.ai.infrastructure.connector.rest.api.TraceContextDto;
import com.ai.infrastructure.connector.rest.api.VerifiedAuthContextDto;
import com.ai.infrastructure.connector.rest.service.WorkflowInvocationProof;
import ai.fabric.intent.orchestration.OrchestrationContext;
import ai.fabric.intent.orchestration.OrchestrationResult;
import ai.fabric.intent.orchestration.OrchestrationResultType;
import ai.fabric.intent.orchestration.control.OrchestrationControlException;
import ai.fabric.intent.orchestration.conversation.ApprovedConversationSnapshot;
import ai.fabric.intent.orchestration.workflow.*;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.ai.fabric.runtime.handover.RuntimeConversationTurn;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Bridges an already-owned canonical chat turn into configured native SDK execution. */
@Component
public final class RuntimeConfiguredWorkflowDispatcher implements WorkflowExecutionBindingProvider {
    private final WorkflowAssistanceBundle bundle;
    private final AuthoringPlatformClient platform;
    private final ObjectProvider<SpecialistRegistry> registries;
    private final ObjectProvider<AIExecutionGateway> gateways;
    private final ObjectProvider<AIExecutionConversationSnapshotRegistry> snapshots;
    private final ObjectProvider<DurableExecutionRepository> repositories;
    private final ObjectProvider<DurableExecutionSecurity> securities;
    private final ObjectProvider<AIActionRegistry> actions;
    private final ObjectMapper mapper;
    private final ObjectMapper checkpointValues;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Autowired
    private ObjectProvider<AIActionConnectorProperties> connectorSettings;
    @org.springframework.beans.factory.annotation.Autowired
    private ObjectProvider<ActionConnectorExecutor> connectors;

    boolean writeChannelReady(WorkflowAssistanceBundle.Profile profile) {
        if (!bundle.writesAllowed(profile)) return true;
        var settings = connectorSettings.getIfUnique();
        if (settings == null || settings.getApiKey() == null || settings.getApiKey().getValue() == null
            || settings.getApiKey().getValue().trim().length() < 32 || connectors.getIfUnique() == null) return false;
        var registry = required(actions);
        for (String name : profile.allowedActions()) {
            var handler = registry.findHandler(name).orElse(null);
            if (handler == null) return false;
            boolean pinned = bundle.writeReceiver(name) != null;
            if (pinned != !handler.getActionMetadata().getAccessMode().isReadOnly()
                || pinned && (!(handler instanceof ConnectorAIActionHandler) || handler.requiresConfirmation())) return false;
        }
        return true;
    }
    private final ThreadLocal<Invocation> current = new ThreadLocal<>();
    private ai.fabric.chat.control.ConversationControlGateway conversations;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setConversations(ai.fabric.chat.control.ConversationControlGateway gateway) { conversations = gateway; }
    private com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes budgetScopes;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setBudgetScopes(com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes scopes) { budgetScopes = scopes; }
    private record Invocation(ChatQueryRequest.ConfigurationWork work, RuntimeResolvedIdentity identity,
                              RuntimeConversationTurn turn, OrchestrationContext host, Instant deadline,
                              WorkflowAssistanceBundle.Profile profile, String owner, GoalExecutionClaim goal,
                              ai.fabric.intent.orchestration.workflow.ExternalAssignmentHost assignments) { }

    AutoCloseable installSegment(ChatQueryRequest.ConfigurationWork work, RuntimeResolvedIdentity identity,
        RuntimeConversationTurn turn, OrchestrationContext host, Instant deadline,
        WorkflowAssistanceBundle.Profile profile, GoalExecutionClaim claim,
        ai.fabric.intent.orchestration.workflow.ExternalAssignmentHost assignments) {
        if (bundle.assignmentChat() != (assignments != null)) throw new SecurityException("ASSIGNMENT_HOST_REQUIRED");
        if (current.get() != null) throw new IllegalStateException("WORKFLOW_HOST_ALREADY_BOUND");
        var invocation = new Invocation(work, identity, turn, host, deadline, profile, claim.leaseOwner(), claim, assignments);
        current.set(invocation);
        return () -> {
            if (current.get() != invocation) throw new IllegalStateException("WORKFLOW_HOST_BINDING_LOST");
            current.remove();
        };
    }

    public RuntimeConfiguredWorkflowDispatcher(WorkflowAssistanceBundle bundle, AuthoringPlatformClient platform,
        ObjectProvider<SpecialistRegistry> registries, ObjectProvider<AIExecutionGateway> gateways,
        ObjectProvider<AIExecutionConversationSnapshotRegistry> snapshots, ObjectProvider<DurableExecutionRepository> repositories,
        ObjectProvider<DurableExecutionSecurity> securities, ObjectProvider<AIActionRegistry> actions, ObjectMapper mapper, Clock clock) {
        this.bundle = bundle; this.platform = platform; this.registries = registries; this.gateways = gateways;
        this.snapshots = snapshots; this.repositories = repositories; this.securities = securities;
        this.actions = actions; this.mapper = mapper; this.clock = clock;
        this.checkpointValues = mapper.copy().enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_INTEGER_FOR_INTS,
            com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    public OrchestrationResult dispatch(ChatQueryRequest body, OrchestrationContext host, RuntimeResolvedIdentity identity,
        RuntimeConversationTurn turn, TrustedExecutionContext trusted) {
        var profile = validate(body, identity, turn);
        var work = body.getConfigurationWork();
        var auth = identity.getAuthContext();
        var definition = required(registries).require(profile.specialist());
        Instant deadline = earlier(earlier(turn.lease().expiresAt(), auth.getExpiresAt()),
            clock.instant().plus(definition.executionProfile().workflowPolicy().timeout()));
        var snapshot = turn.conversationSnapshot();
        // Reuse this exact canonical lease/history. The SDK receives a one-use
        // approval for the selected owner, not a second interactive turn.
        var approved = new ApprovedConversationSnapshot(snapshot.interactionTurnId(), snapshot.ownerId(), snapshot.conversationId(),
            profile.specialist().toString(), snapshot.revision(), snapshot.sourceTurnCount(), snapshot.historyMessages(), snapshot.capturedAt());
        var snapshotRegistry = required(snapshots);
        var binding = snapshotRegistry.approve(new ConversationBinding(identity.ownerId(), body.getConversationId()), approved);
        var invocation = new Invocation(work, identity, turn, host, deadline, profile, turn.lease().leaseId(), null, null);
        current.set(invocation);
        try {
            var input = mapper.createObjectNode().put("query", body.getQuery());
            AIExecutionResult<JsonNode> result = required(gateways).execute(new AIExecutionRequest<>(profile.specialist(), input,
                trusted, binding, deadline, work.turnId()));
            var workflow = workflowResult(result, mapper);
            var published = definition.executionProfile().workflowPolicy();
            workflow.put("deadline", deadline.toString());
            workflow.putObject("limits").put("actions", published.maxActions())
                .put("writes", work.previewOnly() ? 0 : published.maxWrites())
                .put("modelCalls", published.maxModelCalls()).put("corrections", work.maxCorrections());
            workflow.putObject("selection").put("profileId", profile.id()).put("name", profile.name())
                .put("specialistRef", profile.specialist().toString()).put("releaseId", work.releaseId()).put("bundleHash", bundle.contentHash());
            String state = workflow.path("state").asText();
            OrchestrationResultType type = switch (state) {
                case "COMPLETE" -> result.succeeded() ? OrchestrationResultType.INFORMATION_PROVIDED : OrchestrationResultType.ERROR;
                case "NEEDS_INPUT" -> OrchestrationResultType.CLARIFICATION_REQUIRED;
                case "CONFIRMATION_REQUIRED" -> OrchestrationResultType.CONFIRMATION_REQUIRED;
                default -> OrchestrationResultType.ERROR;
            };
            String message = projectReviewStatus(workflow) ? workflow.path("message").asText()
                : workflowMessage(result, workflow);
            var diagnostics = new java.util.LinkedHashMap<String, Object>(result.diagnostics());
            if (budgetScopes != null) budgetScopes.currentProviderDiagnostics().ifPresent(value -> diagnostics.put("providerDiagnostics", value));
            diagnostics.put("workflow", mapper.convertValue(workflow, new TypeReference<Map<String, Object>>() {}));
            var response = OrchestrationResult.builder().type(type).success(result.succeeded()).message(message)
                .errorCode(result.failure() == null ? null : result.failure().reason())
                .data(Map.of("workflow", mapper.convertValue(workflow, new TypeReference<Map<String, Object>>() {})))
                .metadata(diagnostics).build();
            finish(invocation, result);
            return response;
        } finally { snapshotRegistry.release(binding); current.remove(); }
    }

    static com.fasterxml.jackson.databind.node.ObjectNode workflowResult(AIExecutionResult<JsonNode> result, ObjectMapper mapper) {
        Object raw = result.output() == null ? result.diagnostics().get("workflow") : result.output().path("work");
        JsonNode converted = raw == null ? null : mapper.valueToTree(raw);
        var workflow = converted != null && converted.isObject()
            ? (com.fasterxml.jackson.databind.node.ObjectNode) converted : mapper.createObjectNode();
        if (result.failure() != null) {
            if (!workflow.path("state").isTextual()) workflow.put("state", "STOPPED");
            if (!workflow.path("stopCode").isTextual()) {
                String reason = result.failure().reason();
                workflow.put("stopCode", reason.matches("[A-Z][A-Z0-9_]{0,127}") ? reason : "NATIVE_EXECUTION_FAILED");
            }
            workflow.put("executionStatus", result.status().name());
        }
        return workflow;
    }

    /** Check immutable selection before financial admission or any model call. */
    public WorkflowAssistanceBundle.Profile validate(ChatQueryRequest body, RuntimeResolvedIdentity identity, RuntimeConversationTurn turn) {
        var work = Objects.requireNonNull(body.getConfigurationWork());
        var auth = identity.getAuthContext();
        boolean application = bundle.backendWork();
        if (application) ApplicationTaskAuthority.requireCaller(auth, clock.instant());
        if (!(application ? !platform.enabled() && body.getApplicationTask() != null && body.getApplicationTask().equals(work.task())
                && work.goalMode() && Objects.equals(work.authorityDeadline(), auth.getExpiresAt())
                : bundle.authoring() && platform.enabled() && body.getApplicationTask() == null)
            || turn == null || current.get() != null
            || !valid(work.sessionId()) || !(application ? ApplicationTaskAuthority.validKey(work.turnId()) : valid(work.turnId()))
            || auth == null
            || !application && !("authoring:" + work.sessionId()).equals(identity.ownerId())
            || !"PRIVATE_RUNTIME_BACKEND_MEDIATED".equals(String.valueOf(auth.getAuthMode()))
            || !"TRUSTED_BACKEND".equals(String.valueOf(auth.getCallerType()))
            || !auth.getGrantedScopes().contains(bundle.workScope())
            || !platform.releaseId().equals(work.releaseId()) || !bundle.contentHash().equals(work.bundleHash())
            || !turn.scope().ownerId().equals(identity.ownerId()) || !turn.scope().conversationId().equals(body.getConversationId()))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "CONFIGURED_AUTHORING_BINDING_DENIED");
        WorkflowAssistanceBundle.Profile profile;
        try { profile = bundle.select(work.task(), work.profileId()); }
        catch (IllegalArgumentException invalid) { throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, invalid.getMessage()); }
        if (!auth.getGrantedScopes().containsAll(profile.requiredScopes())) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "CONFIGURED_AUTHORING_SCOPES_DENIED");
        var registry = required(registries); var definition = registry.require(profile.specialist());
        if (application) {
            bundle.registered(profile, registry);
            if (work.previewOnly() == (bundle.assignmentChat() || bundle.writesAllowed(profile))) throw new SecurityException("APPLICATION_TASK_WRITE_MODE_INVALID");
        }
        if (!definition.executionProfile().workflowPolicy().enabled() || definition.inputAdapter().recordValidatedTurns())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "CONFIGURED_AUTHORING_PROFILE_INVALID");
        if (work.goalMode() && (!definition.executionProfile().workflowPolicy().goalMode()
            || !valid(work.goalId()) || !work.goalId().equals(work.authorityReference())
            || work.authorityDeadline() == null || !clock.instant().isBefore(work.authorityDeadline())
            || work.requestRevision() < 1 || work.cancellationEpoch() < 0 || work.segment() < 1))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "CONFIGURED_GOAL_BINDING_DENIED");
        return profile;
    }

    @Override public WorkflowExecution bind(String invocationId, SpecialistDefinition<?, ?> definition,
        AIExecutionRequest<?> request, OrchestrationContext context) {
        var external = com.ai.fabric.runtime.worker.WorkerRuntime.current();
        if (external != null) return external.bind(invocationId, definition, request, context);
        Invocation invocation = current.get();
        if (invocation == null || !definition.id().equals(invocation.profile().specialist())
            || !request.specialistId().equals(definition.id())) throw new IllegalArgumentException("WORKFLOW_HOST_AUTHORITY_REQUIRED");
        var repository = required(repositories); var security = required(securities);
        var registered = required(registries).requireRegistered(definition.id());
        String authorityHash = security.accessFingerprint(request.trustedExecutionContext());
        String requestHash = security.canonicalHash(Map.of("input", request.input(), "work", invocation.work(), "bundleHash", bundle.contentHash()));
        String workId = invocation.goal() == null ? invocation.work().turnId() : invocationId;
        var record = repository.findById(workId).orElse(null);
        if (invocation.goal() != null) {
            if (record == null || !record.goalExecution() || !invocation.work().authorityReference().equals(record.goalAuthorityReference())
                || !security.sameFingerprint(record.accessFingerprint(), authorityHash)) throw new SecurityException("WORKFLOW_GOAL_LEASE_REQUIRED");
            requestHash = record.requestFingerprint();
        }
        if (record == null) {
            var queued = DurableExecutionRecord.queued(workId, definition.id(), registered.contentHash(), authorityHash,
                security.idempotencyFingerprint(request.trustedExecutionContext(), workId), requestHash,
                security.protect(Map.of("workId", workId, "sessionId", invocation.work().sessionId(), "releaseId", invocation.work().releaseId(),
                    "conversationId", invocation.turn().scope().conversationId()),
                    "authoring-work:" + workId), invocation.deadline(), clock.instant(), Duration.ofDays(7));
            // Canonical chat owns this execution already. Never expose a QUEUED
            // window to the independent SDK background dispatcher.
            try { record = repository.create(queued.claimed(invocation.owner(), clock.instant(), invocation.deadline())); }
            catch (DurableExecutionRepository.DuplicateExecutionException duplicate) { record = repository.findById(workId).orElseThrow(); }
        }
        // Timestamp precision belongs to the persistent store. Read it back and
        // narrow the checkpoint ceiling instead of tolerating a later deadline.
        record = repository.findById(workId).orElseThrow(() -> new IllegalStateException("WORKFLOW_EXECUTION_MISSING"));
        if (!security.sameFingerprint(authorityHash, record.accessFingerprint()) || !security.sameFingerprint(requestHash, record.requestFingerprint())
            || !security.sameFingerprint(registered.contentHash(), record.specialistContentHash())) throw new IllegalArgumentException("WORKFLOW_REPLAY_CONFLICT");
        if (record.status() == ExecutionHandleStatus.QUEUED) {
            var claimed = record.claimed(invocation.owner(), clock.instant(), invocation.deadline());
            if (!repository.compareAndSet(record, claimed)) throw new IllegalStateException("WORKFLOW_EXECUTION_BUSY");
            record = claimed;
        }
        if (!invocation.owner().equals(record.leaseOwner())) throw new IllegalStateException("WORKFLOW_EXECUTION_BUSY");
        var store = ReviewCheckpointStore.forReviews(
            new DurableWorkflowCheckpointStore(repository, security, mapper, clock, record));
        var published = definition.executionProfile().workflowPolicy();
        if (invocation.work().maxCorrections() < 0 || invocation.work().maxCorrections() > published.maxCorrections())
            throw new IllegalArgumentException("WORKFLOW_CORRECTION_ALLOWANCE_INVALID");
        Duration segmentTimeout = published.timeout();
        if (invocation.goal() != null) {
            Duration leaseWindow = Duration.between(clock.instant(), invocation.deadline()).minusSeconds(2);
            if (leaseWindow.isNegative() || leaseWindow.isZero()) throw new WorkflowAllowance.Stop("WORKFLOW_AUTHORITY_EXPIRED");
            if (leaseWindow.compareTo(segmentTimeout) < 0) segmentTimeout = leaseWindow;
        }
        // Assignment commands consume the published write allowance without granting the manager any local writes.
        int maxWrites = bundle.assignmentChat() ? bundle.content().at("/policy/maxWriteSteps").intValue() : published.maxWrites();
        var effective = new WorkflowPolicy(true, published.maxActions(), invocation.work().previewOnly() ? 0 : maxWrites,
            published.maxModelCalls(), invocation.work().maxCorrections(), segmentTimeout,
            invocation.goal() == null ? WorkflowGoalPolicy.disabled() : published.goal());
        var root = new BoundedWorkflowRunner.Request(workId, requestHash, authorityHash, registered.contentHash(),
            invocation.goal() == null ? persistedDeadline(invocation.deadline(), record.deadline()) : record.deadline(), invocation.work().previewOnly());
        context.setOrchestrationTurnGuard(invocation.host().getOrchestrationTurnGuard());
        var metadata = new java.util.LinkedHashMap<>(context.getMetadata());
        metadata.putAll(invocation.host().getMetadata());
        metadata.put("authoringSessionId", invocation.work().sessionId()); metadata.put("authoringTurnId", invocation.work().turnId());
        if (invocation.goal() != null) {
            metadata.put("authoringGoalId", invocation.work().goalId()); metadata.put("authoringRequestRevision", invocation.work().requestRevision());
            metadata.put("authoringCancellationEpoch", invocation.work().cancellationEpoch()); metadata.put("authoringSegment", invocation.work().segment());
        }
        context.setMetadata(metadata);
        var team = bundle.assignmentChat() ? bundle.team(required(registries))
            : bundle.managed() ? bundle.authoringTeam(invocation.work().task(), required(registries)) : null;
        var continuity = team == null || conversations == null ? null : new ai.fabric.chat.control.ConversationWorkflowContinuity(
            conversations, invocation.turn().lease(), clock, record.createdAt(),
            security.canonicalHash(List.of(invocation.work().sessionId(), invocation.work().releaseId(),
                invocation.work().task(), invocation.turn().scope(), invocation.work().previewOnly())), invocation.work().turnId());
        var authority = new WorkflowWriteBinding() {
            public java.util.Optional<ConversationTeam> conversationTeam() { return java.util.Optional.ofNullable(team); }
            public java.util.Optional<WorkflowContinuity> continuity() { return java.util.Optional.ofNullable(continuity); }
            public String requestRevision() { return Long.toString(invocation.work().requestRevision()); }
            public Map<String, Object> managerEvidence(WorkflowCheckpoint.Step step) {
                return outcomeView(step);
            }
            public Map<String, Object> memoryEvidence(WorkflowCheckpoint.Step step) {
                var outcome = outcomeView(step);
                return outcome.isEmpty() ? Map.of() : outcome;
            }
            private Map<String, Object> outcomeView(WorkflowCheckpoint.Step step) {
                if (step.observation().get("result") instanceof Map<?, ?> data && data.get("outcomeView") instanceof Map<?, ?> view)
                    return mapper.convertValue(view, new TypeReference<Map<String, Object>>() {});
                return Map.of();
            }
            public boolean requiresWriteBinding() { return bundle.applicationTask(); }

            public Permit authorizeWrite(String action, String operation, String connectorUrl, boolean lookup, String parameters) {
                verifyBoundGuard(WorkflowBoundary.WRITE_PROOF);
                var auth = invocation.identity().getAuthContext();
                var settings = connectorSettings.getIfUnique();
                String receiver = bundle.writeReceiver(action);
                if (!bundle.applicationTask() || invocation.goal() == null || invocation.work().previewOnly()
                    || receiver == null || !writeChannelReady(invocation.profile())
                    || !definition.executionProfile().requestedCapabilities().proposableWriteActions().contains(action)
                    || !auth.getGrantedScopes().containsAll(invocation.profile().requiredScopes())
                    || !auth.getGrantedScopes().containsAll(List.of("workflow:write", "action:" + action))
                    || !connectorUrl.equals(settings.getBaseUrl().trim().replaceFirst("/$", "") + "/actions/execute"))
                    throw new SecurityException("WORKFLOW_WRITE_DENIED");
                ApplicationTaskAuthority.requireCaller(auth, clock.instant());
                var expiry = clock.instant().plusSeconds(30);
                for (Instant limit : List.of(invocation.deadline(), root.deadline(), auth.getExpiresAt()))
                    if (limit.isBefore(expiry)) expiry = limit;
                var trace = new TraceContextDto(operation, invocation.turn().scope().conversationId(),
                    new VerifiedAuthContextDto(auth.getSubjectId(), auth.getSubjectType().name(), auth.getAuthMode().name(),
                        auth.getCallerType().name(), auth.getSessionId(), auth.getDeploymentId(), auth.getCustomerId(),
                        auth.getTenantId(), auth.getIssuer(), expiry.toString(), List.copyOf(invocation.profile().requiredScopes()),
                        auth.getAudiences()));
                var claims = WorkflowInvocationProof.claims(receiver, action, workId, operation, invocation.work().requestRevision(),
                    invocation.work().releaseId(), expiry, lookup, parameters, trace);
                return new Permit(claims.key(), WorkflowInvocationProof.seal(claims, settings.getApiKey().getValue()), expiry);
            }

            public boolean resumeGoal() { return invocation.goal() != null && invocation.goal().resumeRequested(); }
            private String editorProfile() {
                String id = bundle.editorProfile(invocation.work().editorHint());
                return team != null && id != null && delegatedProfiles().stream().anyMatch(p -> p.profileId().equals(id)) ? id : null;
            }
            public java.util.Optional<WorkflowDelegation> initialDelegation() {
                String id = editorProfile();
                if (id == null || !invocation.work().editorHint().startsWith("PREPARE:")) return java.util.Optional.empty();
                return java.util.Optional.of(new WorkflowDelegation(id, "Prepare the selected editor task using the current request and sources. Hand back other work.", List.of(), List.of()));
            }
            public Map<String, Object> directiveContext() {
                var hint = editorProfile();
                if (invocation.goal() == null) return hint == null ? Map.of() : Map.of("editorHintOnly", hint);
                var last = platform.enabled() && !invocation.work().previewOnly()
                    ? store.find(workId).filter(c -> !c.steps().isEmpty()).map(c -> c.steps().getLast()).orElse(null)
                    : null;
                var data = new java.util.LinkedHashMap<>(plannerDirective(invocation.work().requestRevision(),
                    invocation.host().getMetadata().get("authoringGoalDirective"), last));
                if (hint != null) data.put("editorHintOnly", hint);
                return data;
            }
            public ai.fabric.intent.orchestration.workflow.ExternalAssignmentHost externalAssignments() {
                return invocation.assignments();
            }
            public List<WorkflowDelegationProfile> delegatedProfiles() {
                if (team != null) return team.members().stream().map(ConversationTeam.Member::profile)
                    .filter(p -> !p.external() || invocation.assignments() != null && invocation.assignments().eligible(p)).toList();
                return invocation.goal() == null ? List.of() : bundle.delegationProfiles(invocation.profile().id(), registryForDelegation());
            }
            private SpecialistRegistry registryForDelegation() { return required(registries); }
            public void verifyDelegation(WorkflowDelegation delegation) {
                checkAssignment(delegation, WorkflowBoundary.ASSIGNMENT_PROFILE);
            }
            private void checkAssignment(WorkflowDelegation delegation, WorkflowBoundary reason) {
                verifyBoundGuard(reason);
                if (delegatedProfiles().stream().noneMatch(profile -> profile.profileId().equals(delegation.profileId())))
                    throw new SecurityException("WORKFLOW_DELEGATION_PROFILE_DENIED");
                if (bundle.externalIds().contains(delegation.profileId())) {
                    if (!delegation.workReferences().isEmpty() || !delegation.sourceReferences().isEmpty())
                        throw new SecurityException("EXTERNAL_ASSIGNMENT_SCOPE_DENIED");
                    return;
                }
                var selected = bundle.byId(delegation.profileId());
                if (!request.trustedExecutionContext().grantedScopes().containsAll(selected.requiredScopes())
                    || !java.util.stream.Stream.of(workId, invocation.work().turnId(), invocation.work().goalId())
                        .filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet()).containsAll(delegation.workReferences()))
                    throw new SecurityException("WORKFLOW_DELEGATION_AUTHORITY_DENIED");
                Object sources = invocation.host().getMetadata().get("authoringSourceVersions");
                var pins = mapper.valueToTree(sources);
                if (delegation.sourceReferences().stream().anyMatch(id -> !pins.has(id)))
                    throw new SecurityException("WORKFLOW_DELEGATION_SOURCE_DENIED");
            }
            public void verifyDelegatedAction(WorkflowDelegation delegation, String action, Map<String, Object> parameters) {
                checkAssignment(delegation, WorkflowBoundary.ASSIGNMENT_ACTION);
                if (!bundle.byId(delegation.profileId()).allowedActions().contains(action)
                    || !invocation.profile().allowedActions().contains(action)
                    || !request.trustedExecutionContext().grantedScopes().contains("action:" + action))
                    throw new SecurityException("WORKFLOW_DELEGATED_ACTION_DENIED");
                if ("authoring_read_selected_sources".equals(action) && !delegation.sourceReferences().isEmpty()
                    && (!(parameters.get("sourceId") instanceof String source) || !delegation.sourceReferences().contains(source)))
                    throw new SecurityException("WORKFLOW_DELEGATED_SOURCE_DENIED");
            }
            public void verify(BoundedWorkflowRunner.Request ignored) {
                verifyAndGetGuard(ignored);
            }
            public ai.fabric.intent.orchestration.control.OrchestrationTurnGuard verifyAndGetGuard(BoundedWorkflowRunner.Request ignored) {
                return verifyBoundGuard(WorkflowBoundary.ORCHESTRATION);
            }
            // Older framework versions do not invoke this hook and retain live verification everywhere.
            public ai.fabric.intent.orchestration.control.OrchestrationTurnGuard verifyCheckpointAndGetGuard(BoundedWorkflowRunner.Request ignored) {
                return verifyBoundGuard(WorkflowBoundary.LOOP);
            }
            public WorkflowExecution.BoundaryVerifier boundaryVerifier() {
                return (work, boundary) -> {
                    if (!root.equals(work)) throw new SecurityException("WORKFLOW_BINDING_CHANGED");
                    return verifyBoundGuard(boundary);
                };
            }
            private ai.fabric.intent.orchestration.control.OrchestrationTurnGuard verifyBoundGuard(WorkflowBoundary boundary) {
                if (current.get() != invocation || !clock.instant().isBefore(invocation.deadline()))
                    throw new WorkflowAllowance.Stop("WORKFLOW_AUTHORITY_EXPIRED");
                var guard = context.getOrchestrationTurnGuard();
                if (invocation.goal() != null && guard instanceof com.ai.fabric.runtime.budget.RuntimeBudgetTurnScopes.Turn turn)
                    turn.verifyBoundary(boundary);
                else guard.verifyBeforeOrchestration();
                return guard;
            }
            public String fingerprint(Map<String, Object> parameters) { return security.canonicalHash(parameters); }
            public BoundedWorkflowRunner.CompletionFinding validateCompletion(WorkflowCheckpoint checkpoint) {
                if (bundle.backendWork()) return null;
                var save = AuthoringCompletionContract.validate(checkpoint, mapper);
                if (save != null || invocation.goal() == null && team == null) return save;
                verifyBoundGuard(WorkflowBoundary.COVERAGE);
                var status = status(Map.of("limit", 1));
                return AuthoringCompletionContract.coverage(status.path("result"), invocation.work().previewOnly());
            }
            public BoundedWorkflowRunner.CompletionFinding validateDelegatedCompletion(WorkflowCheckpoint checkpoint, WorkflowDelegation delegation) {
                checkAssignment(delegation, WorkflowBoundary.ASSIGNMENT_RESULT);
                return bundle.backendWork() ? null : AuthoringCompletionContract.validate(checkpoint, mapper);
            }
            public Map<String, Object> observation(AIActionMetaData metadata, ActionContext actionContext, GovernedActionInvocationOutcome outcome) {
                if (bundle.applicationTask() && !metadata.getAccessMode().isReadOnly()) {
                    var result = outcome.actionResult();
                    if (result == null || result.getData() == null || !outcome.executed()
                        && !"WORKFLOW_INPUT_REJECTED".equals(result.getErrorCode())) return Map.of();
                    return result.getData().toMap();
                }
                var handler = required(actions).findHandler(metadata.getName()).orElseThrow();
                // Mirror checkpoint JSON encoding, including decimal node normalization, before comparing restored receipts.
                try {
                    var projected = checkpointValues.convertValue(handler.buildPostActionLlmFacts(outcome.actionResult(), actionContext).orElse(Map.of()),
                        new TypeReference<Map<String, Object>>() {});
                    return checkpointValues.readValue(mapper.writeValueAsBytes(mapper.valueToTree(projected)), new TypeReference<Map<String, Object>>() {});
                } catch (java.io.IOException | IllegalArgumentException invalid) {
                    throw new IllegalStateException("WORKFLOW_OBSERVATION_ENCODING_FAILED");
                }
            }
            public boolean hasCorrectableValidationFindings(AIActionMetaData metadata, ActionContext actionContext, GovernedActionInvocationOutcome outcome) {
                if (!"authoring_check_candidate".equals(metadata.getName()) || outcome.actionResult() == null || outcome.actionResult().getData() == null) return false;
                JsonNode data = mapper.valueToTree(outcome.actionResult().getData().toMap());
                if (data.at("/result/requiresCorrection").isBoolean()) return data.at("/result/requiresCorrection").booleanValue();
                var findings = data.at("/result/findings");
                if (findings.path("valid").isBoolean() && !findings.path("valid").booleanValue()) return true;
                return findings.path("errorCount").asInt() > 0;
            }
            public boolean isCorrectableNoncommittedFailure(AIActionMetaData metadata, ActionContext actionContext, GovernedActionInvocationOutcome outcome) {
                if (outcome.actionResult() == null || outcome.actionResult().getData() == null) return false;
                if (bundle.applicationTask()) return bundle.writeReceiver(metadata.getName()) != null
                    && "WORKFLOW_INPUT_REJECTED".equals(outcome.actionResult().getErrorCode())
                    && Boolean.FALSE.equals(outcome.actionResult().getData().toMap().get("committed"));
                JsonNode data = mapper.valueToTree(outcome.actionResult().getData().toMap());
                return "AUTHORING_VALIDATION_REJECTED".equals(data.at("/result/code").asText())
                    && data.at("/result/committed").isBoolean() && !data.at("/result/committed").booleanValue();
            }
            public BoundedWorkflowRunner.Outcome reconcile(WorkflowCheckpoint.Step reserved) {
                verifyBoundGuard(WorkflowBoundary.RECONCILE);
                var metadata = required(actions).findMetadata(reserved.action()).orElseThrow(() -> new SecurityException("AUTHORING_RECEIPT_ACTION_UNKNOWN"));
                if (metadata.getAccessMode() == null || reserved.write() == (metadata.getAccessMode() == ActionAccessMode.READ))
                    throw new SecurityException("AUTHORING_RECEIPT_ACTION_MISMATCH");
                if (!reserved.write()) {
                    if (!invocation.profile().allowedActions().contains(reserved.action())
                        || !definition.executionProfile().requestedCapabilities().requestableReadActions().contains(reserved.action())
                        || !request.trustedExecutionContext().grantedScopes().contains("action:" + reserved.action()))
                        throw new SecurityException("AUTHORING_RECEIPT_SCOPE_DENIED");
                    // Reads have no saved-write receipt. Preserve the missing observation and let the planner choose its next action.
                    return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.REJECTED,
                        Map.of("code", "AUTHORING_READ_INTERRUPTED", "observationAvailable", false), "AUTHORING_READ_INTERRUPTED", true);
                }
                if (bundle.assignmentChat())
                    return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.OUTCOME_UNKNOWN,
                        Map.of("code", "CONVERSATION_WRITE_INTERRUPTED"), "CONVERSATION_WRITE_INTERRUPTED", false);
                if (bundle.applicationTask()) {
                    try {
                        var receipt = required(connectors).lookupWrite(reserved.action(), reserved.operationId(),
                            new WorkflowExecution(root, effective, store, this));
                        if (receipt.isSuccess() && receipt.getData() != null)
                            return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.EXECUTED,
                                receipt.getData().toMap(), null, false);
                    } catch (WorkflowWriteBinding.Indeterminate unresolved) {
                        // No proof of commit: keep this operation paused, never issue a second POST.
                    }
                    return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.OUTCOME_UNKNOWN,
                        Map.of(), "WORKFLOW_RECEIPT_UNRESOLVED", false);
                }
                boolean recover = invocation.goal() != null && !invocation.work().previewOnly()
                    && invocation.profile().allowedActions().contains(reserved.action())
                    && definition.executionProfile().requestedCapabilities().proposableWriteActions().contains(reserved.action())
                    && request.trustedExecutionContext().grantedScopes().contains("action:" + reserved.action());
                var data = status(Map.of("operationId", reserved.operationId()), recover ? reserved : null);
                var result = data.path("result");
                if (recover && result.has("status"))
                    return AuthoringWriteResolution.outcome(mapper, reserved, invocation.work().goalId(), result);
                // Older receivers only return a list; a missing item cannot authorize a retry.
                var receipts = result.isArray() ? result : result.path("operations");
                for (var receipt : receipts) if (reserved.operationId().equals(receipt.path("operationId").asText())
                    && reserved.action().equals(receipt.path("action").asText()) && "EXECUTED".equals(receipt.path("status").asText()))
                    return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.EXECUTED,
                        mapper.convertValue(receipt, new TypeReference<Map<String, Object>>() {}), null, false);
                return new BoundedWorkflowRunner.Outcome(WorkflowCheckpoint.Effect.OUTCOME_UNKNOWN, Map.of(), "AUTHORING_RECEIPT_UNRESOLVED", false);
            }
            private JsonNode status(Map<String, Object> parameters) {
                return status(parameters, null);
            }
            private JsonNode status(Map<String, Object> parameters, WorkflowCheckpoint.Step pending) {
                var registry = required(actions);
                String statusAction = "authoring_get_work_status";
                if (!definition.executionProfile().requestedCapabilities().requestableReadActions().contains(statusAction)
                    || !request.trustedExecutionContext().grantedScopes().contains("action:" + statusAction))
                    throw new SecurityException("AUTHORING_RECEIPT_SCOPE_DENIED");
                var statusOnly = new ai.fabric.intent.orchestration.capability.EffectiveCapabilityProfile(
                    definition.id().toString(), definition.executionProfile().mode(), false, java.util.Set.of(),
                    java.util.Set.of(statusAction), java.util.Set.of(statusAction), java.util.Set.of(), null, null,
                    security.canonicalHash(Map.of("workId", workId, "statusAction", statusAction)));
                var checkContext = context;
                if (pending != null) {
                    var attributes = new java.util.LinkedHashMap<>(context.getMetadata());
                    attributes.put("authoringRecovery", new AuthoringWriteResolution.Lookup(pending.action(), pending.operationId()));
                    checkContext = context.toBuilder().metadata(attributes).build();
                }
                var outcome = new DefaultGovernedActionInvocationService(registry).invoke(new GovernedActionInvocation(
                    statusAction, parameters, new ActionContext(checkContext, null), request.trustedExecutionContext(), statusOnly,
                    ActionConfirmationState.NOT_CONFIRMED, List.of()));
                if (outcome.executed() && outcome.actionResult() != null && outcome.actionResult().isSuccess()
                    && outcome.actionResult().getData() != null) {
                    return mapper.valueToTree(outcome.actionResult().getData().toMap());
                }
                throw new OrchestrationControlException("AUTHORING_RECEIPT_UNAVAILABLE", "The current saved-state receipts are unavailable.");
            }
        };
        return new WorkflowExecution(root, effective, store, authority);
    }

    static Map<String, Object> plannerDirective(long revision, Object updates, WorkflowCheckpoint.Step last) {
        var result = new java.util.LinkedHashMap<String, Object>();
        if (updates instanceof Map<?, ?> directive) {
            result.put("requestRevision", revision);
            for (String field : List.of("query", "sourceIds", "operationIds", "requestUpdates"))
                if (directive.containsKey(field)) result.put(field, directive.get(field));
        }
        // Revision one has no user updates. A Resume still needs the verified journal outcome.
        if (last != null) AuthoringWriteResolution.guideRecovery(result, last);
        return java.util.Collections.unmodifiableMap(result);
    }

    static Instant persistedDeadline(Instant requested, Instant persisted) {
        return requested.isBefore(persisted) ? requested : persisted;
    }

    // A stopped manager may leave a correction for the next planner in the protected
    // checkpoint. Neither that instruction nor a child report is a customer answer.
    static boolean projectReviewStatus(JsonNode projection) {
        if (!(projection instanceof com.fasterxml.jackson.databind.node.ObjectNode workflow)
            || !workflow.path("reviewedByManager").isBoolean() || workflow.path("reviewedByManager").booleanValue()
            || !workflow.path("message").isTextual()) return false;
        switch (workflow.path("state").asText()) {
            case "STOPPED", "FAILED", "PAUSED", "YIELDED", "RUNNING" -> { }
            default -> { return false; }
        }
        boolean saved = false;
        for (var step : workflow.path("steps")) {
            if (step.path("write").asBoolean(false) && "EXECUTED".equals(step.path("effect").asText())) {
                saved = true;
                break;
            }
        }
        workflow.put("message", saved
            ? "A change was saved. Final review is incomplete. Check the saved changes before continuing."
            : "Final review is incomplete. Check the operation status before continuing.");
        return true;
    }

    static String workflowMessage(AIExecutionResult<JsonNode> result, JsonNode workflow) {
        String message = result.output() == null ? workflow.path("message").asText(null) : result.output().path("answer").asText(null);
        if ((message == null || message.isBlank()) && "NEEDS_INPUT".equals(workflow.path("state").asText())) {
            var questions = new java.util.ArrayList<String>();
            for (var question : workflow.path("questions")) if (question.isTextual() && !question.asText().isBlank()) questions.add(question.asText());
            if (!questions.isEmpty()) return String.join("\n", questions);
        }
        return message;
    }

    private void finish(Invocation invocation, AIExecutionResult<?> result) {
        var repository = required(repositories); var security = required(securities);
        var record = repository.findById(invocation.work().turnId()).orElse(null);
        if (record == null || record.status() != ExecutionHandleStatus.RUNNING || !invocation.owner().equals(record.leaseOwner())) return;
        var terminal = record.completed(result.succeeded() ? ExecutionHandleStatus.SUCCEEDED : ExecutionHandleStatus.FAILED,
            security.protect(Map.of("diagnostics", result.diagnostics()), "authoring-result:" + record.invocationId()),
            result.failure() == null ? null : result.failure().reason(), clock.instant(), Duration.ofDays(7));
        if (!repository.compareAndSet(record, terminal)) throw new IllegalStateException("WORKFLOW_RESULT_CHECKPOINT_CONFLICT");
    }
    private boolean valid(String value) { return value != null && value.matches("[a-z][a-z0-9-]{1,119}"); }
    private Instant earlier(Instant first, Instant second) { return first.isBefore(second) ? first : second; }
    private <T> T required(ObjectProvider<T> provider) {
        T value = provider.getIfAvailable(); if (value == null) throw new IllegalStateException("CONFIGURED_WORKFLOW_INFRASTRUCTURE_UNAVAILABLE"); return value;
    }
}
