package com.ai.fabric.runtime.worker;

import ai.fabric.execution.context.*;
import ai.fabric.execution.gateway.*;
import ai.fabric.execution.specialist.SpecialistRegistry;
import ai.fabric.execution.state.*;
import ai.fabric.intent.action.AIActionRegistry;
import ai.fabric.intent.orchestration.pipeline.steps.OrchestrationPolicyResolutionStep;
import com.ai.fabric.budget.ProviderBudgetLedger.ChatReceipt;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.budget.*;
import com.ai.fabric.runtime.mcp.*;
import com.ai.fabric.runtime.workflow.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static com.ai.fabric.runtime.worker.WorkerEvents.*;

/** One installed host; only a published, separately authenticated worker can enter this path. */
@Component
public final class WorkerRuntime implements WorkflowAssistanceStatus.WorkerReadiness {
    private static final ThreadLocal<WorkerSession> ACTIVE = new ThreadLocal<>();
    private static final int CLEANUP_ATTEMPTS = 6;
    final ObjectProvider<OrchestrationPolicyResolutionStep> policies;
    final ObjectProvider<SpecialistCapabilityResolver> capabilities;
    private final ObjectProvider<AIExecutionGateway> gateways;
    private final ObjectProvider<RuntimeBudgetBindingService> budgets;
    private final ObjectProvider<RuntimeBudgetTurnScopes> turns;
    private final ObjectProvider<AIActionRegistry> actions;
    private final ObjectProvider<SpecialistRegistry> registries;
    private final ObjectProvider<RuntimeManagedMcpExecutor> mcp;
    final ObjectMapper mapper;
    final WorkflowAssistanceBundle bundle;
    final DurableExecutionRepository repository;
    final DurableExecutionSecurity security;
    final WorkerChannel channel;
    final WorkerJournal journal;
    final JsonNode binding;
    private final String tenant, customer, deployment, release, methodMapDigest;
    private final ScheduledExecutorService recovery;
    private final System.Logger log = System.getLogger(getClass().getName());

    public WorkerRuntime(WorkflowAssistanceBundle bundle, ObjectMapper mapper, Environment env,
        ObjectProvider<DataSource> dataSources, ObjectProvider<DurableExecutionRepository> repositories,
        ObjectProvider<DurableExecutionSecurity> securities, ObjectProvider<AIExecutionGateway> gateways,
        ObjectProvider<RuntimeBudgetBindingService> budgets, ObjectProvider<RuntimeBudgetTurnScopes> turns,
        ObjectProvider<AIActionRegistry> actions, ObjectProvider<SpecialistRegistry> registries,
        ObjectProvider<RuntimeManagedMcpExecutor> mcp, ObjectProvider<OrchestrationPolicyResolutionStep> policies,
        ObjectProvider<SpecialistCapabilityResolver> capabilities) {
        this.policies = policies; this.capabilities = capabilities;
        this.bundle = bundle; this.mapper = mapper; this.gateways = gateways; this.budgets = budgets;
        this.turns = turns; this.actions = actions; this.registries = registries; this.mcp = mcp;
        tenant = env.getProperty("AI_FABRIC_RUNTIME_TENANT_ID", "");
        customer = env.getProperty("AI_FABRIC_RUNTIME_CUSTOMER_ID", "");
        deployment = env.getProperty("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", "");
        release = env.getProperty("PLATFORM_DEPLOYMENT_RELEASE_ID", env.getProperty("PLATFORM_DEPLOYMENT_VERSION_ID", ""));
        methodMapDigest = env.getProperty("LOOMAI_WORKER_METHOD_MAP_DIGEST", "");
        if (!methodMapDigest.isEmpty() && (!bundle.externalWorker() || !methodMapDigest.matches("[a-f0-9]{64}")))
            throw new IllegalStateException("Invalid external worker method map identity.");
        if (!bundle.externalWorker()) {
            binding = null; repository = null; security = null; channel = null; journal = null; recovery = null;
            return;
        }
        binding = bundle.worker();
        repository = repositories.getObject();
        security = securities.getObject();
        channel = new WorkerChannel(mapper, binding, env.getRequiredProperty("LOOMAI_WORKER_EVENT_SECRET"),
            env.getRequiredProperty("LOOMAI_WORKER_DELIVERY_SECRET"));
        journal = new WorkerJournal(dataSources.getObject(), mapper, security, release);
        recovery = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("worker-recovery").unstarted(r));
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    void recover() {
        if (recovery != null) recovery.scheduleWithFixedDelay(() -> {
            try { for (String ref : journal.due()) tick(ref); }
            catch (RuntimeException e) { log.log(System.Logger.Level.WARNING, "Worker recovery scan failed: " + e.getClass().getSimpleName()); }
        }, 1, 1, TimeUnit.SECONDS);
    }
    @jakarta.annotation.PreDestroy void stop() { if (recovery != null) recovery.shutdownNow(); }
    public static WorkerSession current() { return ACTIVE.get(); }

    @Override public Map<String,Object> drainStatus() { return journal.drainStatus(false); }
    @Override public String methodMapDigest() { return methodMapDigest; }

    Map<String,Object> beginDrain(String expectedRelease) {
        consistent(release.equals(expectedRelease));
        return journal.drainStatus(true);
    }

    @Override public boolean ready(WorkflowAssistanceBundle published) {
        if (binding == null || !bundle.contentHash().equals(published.contentHash()) || tenant.isBlank()
            || deployment.isBlank() || customer.isBlank() || release.isBlank() || !repository.supportsExternalGoals()
            || !(gateways.getIfAvailable() instanceof DurableAIExecutionGateway)
            || mcp.getIfAvailable() == null || turns.getIfAvailable() == null) return false;
        try {
            var registry = actions.getObject();
            var profile = bundle.workerProfile();
            return profile.allowedActions().size() == 5
                && profile.allowedActions().stream().allMatch(a -> registry.findMetadata(a).isPresent())
                && budgets.getObject().requireActive() != null;
        } catch (RuntimeException unavailable) { return false; }
    }

    void requireOwner(RuntimeResolvedIdentity identity) {
        if (binding == null) throw WorkerJournal.missing();
        var a = identity.getAuthContext();
        if (a == null || a.getAuthMode() != RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED
            || a.getSubjectType() != RuntimeAuthSubjectType.TRUSTED_BACKEND || a.getCallerType() != RuntimeAuthCallerType.TRUSTED_BACKEND
            || !binding.path("applicationSubject").asText().equals(a.getSubjectId())
            || !tenant.equals(a.getTenantId()) || !customer.equals(a.getCustomerId()) || !deployment.equals(a.getDeploymentId())
            || a.getExpiresAt() == null || !Instant.now().isBefore(a.getExpiresAt()))
            throw new ResponseStatusException(FORBIDDEN, "WORKER_SERVICE_IDENTITY_REQUIRED");
    }

    private void pinned(JsonNode s) {
        if (!bundle.contentHash().equals(s.path("bindingHash").asText()) || !release.equals(s.path("release").asText())
            || !methodMapDigest.equals(s.path("workerMethodMapDigest").asText(""))
            || !deployment.equals(s.path("deployment").asText()) || !tenant.equals(s.path("tenant").asText())
            || !customer.equals(s.path("customer").asText())) throw WorkerJournal.missing();
    }
    private RuntimeResolvedIdentity identity(JsonNode s) {
        var a = RuntimeAuthContext.builder().subjectId(s.required("applicationSubject").textValue())
            .subjectType(RuntimeAuthSubjectType.TRUSTED_BACKEND).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
            .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED).deploymentId(deployment).customerId(customer)
            .tenantId(tenant).expiresAt(Instant.ofEpochMilli(s.path("deadline").asLong()))
            .issuer(s.path("issuer").asText(null)).audiences(Arrays.asList(mapper.convertValue(s.path("audiences"), String[].class)))
            .grantedScopes(List.of("worker:start")).build();
        return RuntimeResolvedIdentity.builder().authContext(a).build();
    }
    private TrustedExecutionContext trusted(JsonNode s) {
        var auth = identity(s).getAuthContext();
        return new TrustedExecutionContext(new ExecutionPrincipal(auth.getSubjectId(), ExecutionPrincipalType.SERVICE),
            new ExecutionSubjectRef("worker-review", s.required("reviewGrantRef").textValue()), ExecutionSource.APPLICATION,
            tenant, deployment, bundle.workerProfile().requiredScopes(), s.required("delegationId").textValue(),
            Instant.ofEpochMilli(s.path("created").asLong()),
            new ExecutionCallerIdentity(auth.getSubjectType().name(), auth.getAuthMode().name(), auth.getCallerType().name(),
                null, customer, auth.getIssuer(), auth.getAudiences(), auth.getExpiresAt()));
    }

    ObjectNode start(RuntimeResolvedIdentity caller, String key, ObjectNode input) {
        requireOwner(caller);
        if (!ready(bundle)) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "WORKER_NOT_READY");
        check(key.matches("[A-Za-z0-9_.:-]{1,128}") && input.size() == 4
            && id(input, "bindingRef").equals(binding.path("bindingId").asText()));
        var auth = caller.getAuthContext();
        if (!auth.getGrantedScopes().containsAll(bundle.workerProfile().requiredScopes()))
            throw new ResponseStatusException(FORBIDDEN, "WORKER_CAPABILITY_SCOPE_REQUIRED");
        String ref = "worker:" + security.canonicalHash(List.of(tenant, deployment, customer, auth.getSubjectId(),
            binding.path("bindingId").asText(), key));
        var s = mapper.createObjectNode().put("bindingId", binding.path("bindingId").asText())
            .put("deployment", deployment).put("tenant", tenant).put("customer", customer).put("release", release)
            .put("bindingHash", bundle.contentHash()).put("applicationSubject", auth.getSubjectId())
            .put("issuer", auth.getIssuer()).put("reviewGrantRef", id(input, "reviewGrantRef")).put("snapshotRef", id(input, "snapshotRef"))
            .put("objective", text(input, "objective", 8000)).put("fingerprint", security.canonicalHash(input))
            .put("delegationId", UUID.randomUUID().toString()).put("created", System.currentTimeMillis())
            .put("revision", 1).put("status", "ADMITTING");
        if (!methodMapDigest.isEmpty()) s.put("workerMethodMapDigest", methodMapDigest);
        s.set("audiences", mapper.valueToTree(auth.getAudiences()));
        var grant = channel.authorize(s);
        s.set("scope", grant.required("evidenceScope"));
        long deadline = Math.min(grant.path("expiresAt").asLong(), Math.min(auth.getExpiresAt().toEpochMilli(),
            s.path("created").asLong() + bundle.content().at("/goal/maxElapsedSeconds").asLong() * 1000));
        check(deadline > System.currentTimeMillis());
        s.put("deadline", deadline);
        journal.admit(ref, s);
        var state = journal.edit(ref, row -> {
            pinned(row);
            if (!row.has("budgetReceipt")) {
                var ledger = budgets.getObject();
                var snapshot = ledger.requireActive();
                var limits = ledger.workerLimits(snapshot.approval());
                // A dedicated allocation is a conservative ceiling even with concurrent reviews.
                if (limits.totalTokens() > binding.path("maxTokens").asLong()
                    || limits.costNanoUsd() > binding.path("maxCostMicros").asLong() * 1000)
                    throw new ResponseStatusException(FORBIDDEN, "WORKER_ALLOCATION_EXCEEDS_POLICY");
                row.put("approval", snapshot.approval().id());
                row.set("limits", mapper.valueToTree(limits));
                row.set("budgetReceipt", mapper.valueToTree(ledger.recordVerifiedWorkerIngress(caller)));
            }
            return row;
        });
        if (!state.has("runId")) state = submit(ref, state);
        return summary(state);
    }

    private AIExecutionRequest<JsonNode> request(String ref, JsonNode s) {
        JsonNode input = mapper.createObjectNode().put("query", s.path("objective").asText());
        return new AIExecutionRequest<>(bundle.workerProfile().specialist(), input, trusted(s), null,
            Instant.ofEpochMilli(s.path("deadline").asLong()), ref);
    }
    private ObjectNode submit(String ref, ObjectNode s) {
        var handle = gateways.getObject().submitGoal(new GoalExecutionRequest(request(ref, s), ref, true));
        if (handle.status() == ExecutionHandleStatus.REJECTED)
            throw new ResponseStatusException(CONFLICT, "WORKER_SUBMISSION_REJECTED");
        return journal.edit(ref, row -> {
            identify(row, handle.invocationId());
            if ("ADMITTING".equals(row.path("status").asText())) row.put("status", handle.status().name());
            return row;
        });
    }
    private void identify(ObjectNode s, String run) {
        consistent(!s.has("runId") || run.equals(s.path("runId").asText()));
        s.put("runId", run);
    }
    void live(JsonNode s) {
        pinned(s);
        if (s.has("stop") || s.has("outcome") || s.path("deadline").asLong() <= System.currentTimeMillis())
            throw new SecurityException("WORKER_INACTIVE");
    }
    void reauthorize(JsonNode s) {
        live(s);
        requireAuthority(s);
    }
    private void requireAuthority(JsonNode s) {
        channel.authorize(s);
        var account = budgets.getObject();
        var ledger = account.requireActive();
        if (!ledger.approval().id().equals(s.path("approval").asText())
            || !mapper.valueToTree(account.workerLimits(ledger.approval())).toString().equals(s.path("limits").toString()))
            throw new SecurityException("WORKER_ALLOCATION_CHANGED");
    }
    public AIExecutionRequest<?> prepareSubmission(GoalExecutionRequest submission) {
        var s = journal.read(submission.authorityReference());
        reauthorize(s);
        var expected = request(submission.authorityReference(), s);
        if (!submission.externalGoal() || !expected.equals(submission.request())) throw new SecurityException();
        return expected;
    }

    public AIExecutionResult<?> executeSegment(GoalExecutionClaim claim, AIExecutionRequest<?> persisted,
        Function<AIExecutionRequest<?>, AIExecutionResult<?>> execute) {
        String ref = claim.authorityReference();
        var s = journal.edit(ref, row -> {
            live(row);
            identify(row, claim.invocationId());
            row.remove("coverageResume");
            row.put("segmentWake", row.path("wake").asInt()).put("lease", claim.leaseOwner()).put("status", "RUNNING");
            return row;
        });
        reauthorize(s);
        var session = new WorkerSession(this, claim, s, actions.getObject(), registries.getObject());
        if (ACTIVE.get() != null) throw new SecurityException("WORKER_NESTING_DENIED");
        ACTIVE.set(session);
        try (var turn = turns.getObject().openWorkerSegment(identity(s), mapper.convertValue(s.get("budgetReceipt"), ChatReceipt.class), session);
             var ignored = RuntimeMcpCallScope.open(session)) {
            session.guard = turn;
            return execute.apply(persisted);
        } finally { ACTIVE.remove(); }
    }

    public boolean beforeExternalCommit(GoalExecutionClaim claim, AIExecutionResult<?> result) {
        return journal.edit(claim.authorityReference(), s -> {
            live(s);
            if (!claim.leaseOwner().equals(s.path("lease").asText()) || !claim.invocationId().equals(s.path("runId").asText()))
                throw new SecurityException("WORKER_STALE_SEGMENT");
            if (result.status() == AIExecutionStatus.SUCCEEDED && !complete(s)) throw new SecurityException("WORKER_INCOMPLETE");
            s.put("consumed", s.path("segmentWake").asInt());
            schedule(s);
            // A signed completion overtook this decision. Replan under a fresh lease before
            // exposing its question. The same terminal sequence cannot trigger a second resume.
            if (result.status() == AIExecutionStatus.PAUSED && result.failure() == null
                && result.diagnostics().get("workflow") instanceof Map<?,?> workflow
                && "NEEDS_INPUT".equals(workflow.get("state")) && !s.has("inputRequestId")
                && s.has("jobId") && !s.has("pending") && !s.has("gapUntil")
                && "completed".equals(s.path("remoteState").asText())
                && s.has("terminalSequence") && s.get("terminalSequence").equals(s.get("through"))
                && s.get("terminalSequence").equals(s.get("wake")) && s.path("wake").asInt() > s.path("consumed").asInt()) {
                s.put("coverageResume", true);
            }
            if (result.status() != AIExecutionStatus.WAITING_EXTERNAL) return false;
            if (s.path("wake").asInt() > s.path("consumed").asInt()) return true;
            if (!needsManagerDecision(s,binding)) return false;
            // Requeue the same goal. Duplicate observations cannot renew the per-command allowance.
            int corrections = s.path("waitCorrections").asInt();
            if (corrections >= Math.min(2, bundle.content().at("/policy/maxCorrections").asInt())) {
                s.put("stop","WORKER_DECISION_UNRESOLVED");
                return false;
            }
            s.put("waitCorrections",corrections + 1);
            return true;
        });
    }

    public void executionUpdated(ExecutionSnapshot snapshot, String ref) {
        var handle = snapshot.handle();
        var record = repository.findById(handle.invocationId()).orElseThrow();
        if (!record.externalGoal() || !ref.equals(record.goalAuthorityReference())) throw new SecurityException();
        if (record.status() != handle.status()) return;
        journal.edit(ref, s -> {
            pinned(s);
            identify(s, handle.invocationId());
            if (s.has("outcome")) return null;
            if (handle.status() == ExecutionHandleStatus.PAUSED && s.has("coverageResume")) {
                schedule(s);
                return null;
            }
            s.put("status", handle.status().name());
            if (handle.status() == ExecutionHandleStatus.WAITING_FOR_INPUT || handle.status() == ExecutionHandleStatus.PAUSED) {
                if (!s.has("inputRequestId") && snapshot.result() != null) {
                    JsonNode info = mapper.valueToTree(snapshot.result().diagnostics().get("workflow"));
                    if (info.path("questions").isArray() && !info.path("questions").isEmpty()) {
                        s.put("inputRequestId", UUID.randomUUID().toString());
                        s.set("questions", info.path("questions"));
                    }
                }
            }
            if (record.terminal()) {
                String status = switch (record.status()) {
                    case SUCCEEDED -> "completed";
                    case EXPIRED -> "expired";
                    case CANCELLED -> "cancelled";
                    default -> s.has("jobId") ? "partial" : "failed";
                };
                JsonNode output = snapshot.result() == null ? null : mapper.valueToTree(snapshot.result().output());
                finish(s, status, output == null ? null : output.path("answer").asText(null), binding);
            }
            schedule(s);
            return null;
        });
    }
    private ObjectNode summary(ObjectNode s) {
        var view = mapper.createObjectNode();
        for (String k : List.of("runId","status","outcome","revision","cursor","through","highest","remoteState","jobRevision",
            "inputRequestId","questions","deadline","coverage","proposals","stop","delivered","deliveryFailures","steers","modelCalls"))
            if (s.has(k)) view.set(k, s.get(k));
        if (s.has("outcome")) view.set("assessment", s.path("timeline").get(s.path("timeline").size()-1));
        if (s.has("pending")) view.put("unresolvedCommand", true);
        if (s.has("gapUntil")) view.put("missingSequence", s.path("through").asInt()+1);
        if (s.has("stop") || s.has("outcome")) {
            if (remotePending(s)) view.put("remoteCancellation","unconfirmed");
            else if (!s.has("startIntent") || s.has("startRejected")) view.put("remoteCancellation","not_started");
            else if ("cancelled".equals(s.path("remoteState").asText())) view.put("remoteCancellation","confirmed");
        }
        return view;
    }
    private ObjectNode owned(String ref) {
        var s = journal.read(ref);
        pinned(s);
        channel.authorize(s);
        return s;
    }
    ObjectNode view(String run, String after) {
        var s = owned(journal.lookup(run));
        if (after == null) return summary(s);
        var page = mapper.createObjectNode().put("runId", run).put("cursor", after);
        var items = page.putArray("events");
        boolean include = after.isEmpty();
        for (var entry : s.path("timeline")) {
            if (include) {
                items.add(entry);
                page.set("cursor", entry.get("cursor"));
                if (items.size() == 32) break;
            } else include = after.equals(entry.path("cursor").textValue());
        }
        if (!include) throw new ResponseStatusException(GONE, "WORKER_CURSOR_EXPIRED");
        return page;
    }
    ObjectNode control(String run, String command, String key, ObjectNode input) {
        check(key.matches("[A-Za-z0-9_.:-]{1,128}"));
        String ref = journal.lookup(run);
        owned(ref);
        String hash = security.canonicalHash(List.of(command, input));
        return journal.edit(ref, s -> {
            var controls = s.withObject("/controls");
            if (controls.has(key)) {
                consistent(hash.equals(controls.get(key).textValue()));
                return summary(s);
            }
            live(s);
            consistent(input.path("expectedRevision").isInt() && input.path("expectedRevision").asInt() == s.path("revision").asInt());
            if ("cancel".equals(command)) {
                text(input, "reason", 2048);
                s.put("stop", "CANCEL_REQUESTED");
            } else {
                consistent(s.has("inputRequestId") && s.get("inputRequestId").equals(input.path("inputRequestId")));
                s.put("input", text(input, "answer", 4096)).put("resume", true);
                s.remove(List.of("inputRequestId","questions"));
            }
            controls.put(key, hash);
            s.put("revision", s.path("revision").asInt() + 1);
            schedule(s);
            return summary(s);
        });
    }

    int maxBytes(String id) {
        if (binding == null || !id.equals(binding.path("bindingId").textValue())) throw WorkerJournal.missing();
        return binding.path("maxEventBytes").asInt();
    }
    void authenticate(String id, String key, String time, String nonce, String proof, byte[] bytes) {
        channel.verify("/api/worker-runs/v1/bindings/" + id + "/events", key, time, nonce, proof, bytes);
        journal.nonce(security.canonicalHash(List.of(id, nonce)));
    }
    ObjectNode event(ObjectNode event) {
        String ref = journal.lookup(id(event, "runId"));
        owned(ref);
        return journal.edit(ref, row -> accept(row, event, binding));
    }

    private boolean cleanupAllowed(JsonNode row) {
        return (row.has("stop") || row.has("outcome")) && remotePending(row)
            && !"GRANT_REVOKED".equals(row.path("stop").asText())
            && row.path("deadline").asLong() > System.currentTimeMillis()
            && row.path("purge").asLong(Long.MAX_VALUE) > Instant.now().getEpochSecond();
    }

    void checkCleanup(JsonNode row, JsonNode claim) {
        pinned(row);
        if (!cleanupAllowed(row) || !claim.required("cleanupAttempts").equals(row.path("cleanupAttempts"))
            || !claim.required("runId").equals(row.path("runId")) || !claim.required("delegationId").equals(row.path("delegationId")))
            throw new SecurityException("WORKER_CLEANUP_FENCED");
    }

    void authorizeCleanup(JsonNode row, JsonNode claim) {
        checkCleanup(row, claim);
        requireAuthority(row);
    }

    private void cleanup(String ref, long now) {
        try {
            if (ACTIVE.get() != null) throw new SecurityException("WORKER_NESTING_DENIED");
            var claim = journal.edit(ref, row -> {
                pinned(row);
                int attempts = row.path("cleanupAttempts").asInt();
                if (!cleanupAllowed(row) || attempts >= CLEANUP_ATTEMPTS || row.path("cleanupAfter").asLong() > now) return null;
                return row.put("cleanupAttempts", attempts + 1).put("cleanupAfter", now + 10);
            });
            if (claim == null) return;
            var session = new WorkerSession(this, ref, claim, actions.getObject(), registries.getObject());
            ACTIVE.set(session);
            try (var ignored = RuntimeMcpCallScope.open(session)) {
                session.cleanup(trusted(claim));
            } finally { ACTIVE.remove(); }
        } catch (RuntimeException failure) {
            log.log(System.Logger.Level.WARNING, "Worker shutdown unconfirmed: " + failure.getClass().getSimpleName());
        }
    }

    void tick(String ref) {
        long now = Instant.now().getEpochSecond();
        try {
            ObjectNode s = journal.edit(ref, row -> {
                if (row.path("due").asLong() > now) return null;
                row.put("due", now + 10);
                if (row.path("gapUntil").asLong(Long.MAX_VALUE) <= now && !row.has("outcome") && !row.has("stop"))
                    row.put("stop", "EVENT_GAP");
                if (row.path("deadline").asLong() <= System.currentTimeMillis() && !row.has("runId"))
                    row.put("purge", now + binding.path("retentionSeconds").asLong()).put("due", Long.MAX_VALUE);
                return row;
            });
            if (s == null) return;
            pinned(s);
            if (!s.has("runId")) {
                if (!s.has("purge") && s.has("budgetReceipt")) submit(ref,s);
                return;
            }
            String run = s.path("runId").textValue();
            if (!s.has("outcome")) {
                var gateway = gateways.getObject();
                if (s.has("stop")) {
                    try { gateway.controlGoal(run, GoalExecutionControl.CANCEL, trusted(s)); }
                    finally { if (cleanupAllowed(s)) cleanup(ref, now); }
                }
                else if (s.path("deadline").asLong() > System.currentTimeMillis()) {
                    try {
                        if (s.has("coverageResume")) reauthorize(s);
                        else channel.authorize(s);
                    }
                    catch (ResponseStatusException blocked) {
                        if (blocked.getStatusCode() == FORBIDDEN)
                            journal.edit(ref, row -> row.put("stop", "GRANT_REVOKED").put("due", 0));
                        throw blocked;
                    }
                    if (s.has("coverageResume")) gateway.controlGoal(run, GoalExecutionControl.RESUME, trusted(s));
                    else if (s.path("resume").asBoolean() && gateway.controlGoal(run, GoalExecutionControl.RESUME, trusted(s)))
                        journal.edit(ref, row -> row.remove("resume"));
                    if (!s.has("coverageResume") && (s.path("wake").asInt() > s.path("consumed").asInt()
                        || s.has("gapUntil") && !s.has("gapRequested"))) {
                        if (gateway.wakeExternal(run, trusted(s)) && s.has("gapUntil"))
                            journal.edit(ref, row -> row.put("gapRequested", true));
                    }
                }
            } else if (cleanupAllowed(s)) cleanup(ref, now);
            int index = s.path("delivered").asInt();
            if (s.path("retryDelivery").asLong() > now) return;
            if (index < s.path("timeline").size() && s.path("deliveryFailures").asInt() < 10) {
                try { channel.deliver((ObjectNode) s.path("timeline").get(index)); }
                catch (RuntimeException failure) {
                    journal.edit(ref, row -> {
                        int attempts = row.path("deliveryFailures").asInt()+1;
                        row.put("deliveryFailures", attempts).put("retryDelivery", now + Math.min(300, 1L << attempts));
                        return null;
                    });
                    throw failure;
                }
                journal.edit(ref, row -> {
                    if (row.path("delivered").asInt() == index)
                        row.put("delivered", index+1).put("deliveryFailures", 0).put("due", 0);
                    return null;
                });
            } else if (s.has("outcome")) journal.edit(ref, row -> {
                // Failed delivery is still pending for drain and replay until the retention window closes.
                boolean delivered = row.path("delivered").asInt() == row.path("timeline").size();
                if (cleanupAllowed(row) && row.path("cleanupAttempts").asInt() < CLEANUP_ATTEMPTS)
                    return row.put("due", row.path("cleanupAfter").asLong());
                return row.put("due", delivered ? Long.MAX_VALUE : row.required("purge").asLong());
            });
        } catch (RuntimeException failure) {
            log.log(System.Logger.Level.WARNING, "Worker reconciliation pending: " + failure.getClass().getSimpleName());
        }
    }
}
