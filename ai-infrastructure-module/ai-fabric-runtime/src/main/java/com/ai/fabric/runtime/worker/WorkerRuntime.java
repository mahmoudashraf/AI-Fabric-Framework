package com.ai.fabric.runtime.worker;

import ai.fabric.execution.context.*;
import ai.fabric.intent.orchestration.workflow.*;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest.SpecialistApproval;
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
import org.springframework.beans.factory.annotation.Autowired;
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
    final WorkflowAssistanceBundle.Profile profile;
    private final Map<String, WorkerRuntime> members = new LinkedHashMap<>();
    private final String tenant, customer, deployment, release;
    private final ScheduledExecutorService recovery;
    private final System.Logger log = System.getLogger(getClass().getName());

    @Autowired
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
        if (bundle.externalWorker() && !env.getProperty("LOOMAI_WORKER_METHOD_MAP_DIGEST", "").isEmpty())
            throw new IllegalStateException("Retired external worker method map is not supported.");
        if (!bundle.externalWorker()) {
            profile = null; binding = null; repository = null; security = null; channel = null; journal = null; recovery = null;
            return;
        }
        profile = null;
        binding = null;
        channel = null;
        repository = repositories.getObject();
        security = securities.getObject();
        journal = new WorkerJournal(dataSources.getObject(), mapper, security, release);
        var eventKeys = keys(env, "LOOMAI_WORKER_EVENT_SECRET");
        var deliveryKeys = keys(env, "LOOMAI_WORKER_DELIVERY_SECRET");
        var used = new HashSet<String>();
        for (var id : bundle.externalIds()) {
            var inbound = eventKeys.path(id).textValue();
            var outbound = deliveryKeys.path(id).textValue();
            if (inbound == null || outbound == null || !used.add(inbound) || !used.add(outbound))
                throw new IllegalStateException("Missing or shared external specialist signing credential");
            members.put(id, new WorkerRuntime(this, id, inbound, outbound));
        }
        recovery = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("worker-recovery").unstarted(r));
    }

    private JsonNode keys(Environment env, String name) {
        try {
            var values = WorkerJson.input(mapper).readTree(env.getRequiredProperty(name));
            if (values.isObject() && values.size() == bundle.externalIds().size()) return values;
        } catch (Exception invalid) { /* Never log values from the protected key envelope. */ }
        throw new IllegalStateException("Invalid external specialist signing credential set");
    }

    // One host, journal and recovery scan. Immutable command contexts cannot select each other's channel.
    private WorkerRuntime(WorkerRuntime parent, String id, String inbound, String outbound) {
        bundle = parent.bundle; mapper = parent.mapper; gateways = parent.gateways; budgets = parent.budgets;
        turns = parent.turns; actions = parent.actions; registries = parent.registries; mcp = parent.mcp;
        policies = parent.policies; capabilities = parent.capabilities; tenant = parent.tenant;
        customer = parent.customer; deployment = parent.deployment; release = parent.release;
        repository = parent.repository; security = parent.security; journal = parent.journal; recovery = null;
        profile = bundle.byId(id);
        binding = bundle.worker(id);
        channel = new WorkerChannel(mapper, binding, inbound, outbound);
    }

    WorkerRuntime member(String id) {
        var target = members.get(id);
        if (target == null) throw WorkerJournal.missing();
        return target;
    }
    WorkerRuntime forBinding(String id) {
        return members.values().stream().filter(w -> id.equals(w.binding.path("bindingId").textValue()))
            .findFirst().orElseThrow(WorkerJournal::missing);
    }
    WorkerRuntime forRun(String run, RuntimeResolvedIdentity caller) {
        if (journal == null) throw WorkerJournal.missing();
        var row = journal.read(journal.lookup(run));
        if (row.has("parentGoalId")) throw WorkerJournal.missing();
        var target = member(row.path("specialistId").textValue());
        target.requireOwner(caller);
        return target;
    }
    private WorkerRuntime forReference(String reference) {
        return member(journal.read(reference).path("specialistId").textValue());
    }
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    void recover() {
        if (recovery != null) recovery.scheduleWithFixedDelay(() -> {
            try {
                for (String ref : journal.due()) {
                    try { forReference(ref).tick(ref); }
                    catch (RuntimeException rejected) {
                        log.log(System.Logger.Level.WARNING, "Worker record could not be recovered: " + rejected.getClass().getSimpleName());
                    }
                }
            }
            catch (RuntimeException e) { log.log(System.Logger.Level.WARNING, "Worker recovery scan failed: " + e.getClass().getSimpleName()); }
        }, 1, 1, TimeUnit.SECONDS);
    }
    @jakarta.annotation.PreDestroy void stop() { if (recovery != null) recovery.shutdownNow(); }
    public static WorkerSession current() { return ACTIVE.get(); }

    @Override public Map<String,Object> drainStatus() { return journal.drainStatus(false); }

    WorkerUpgrade upgrade(RuntimeAuthContext auth, String expectedRelease, String workflowHash) {
        if (journal == null || !release.equals(expectedRelease) || !bundle.contentHash().equals(workflowHash)
                || !tenant.equals(auth.getTenantId()) || !customer.equals(auth.getCustomerId())
                || !deployment.equals(auth.getDeploymentId())) throw WorkerJournal.missing();
        return journal.upgrade;
    }

    Map<String,Object> beginDrain(String expectedRelease, RuntimeResolvedIdentity caller) {
        consistent(release.equals(expectedRelease));
        String subject = caller.getAuthContext().getSubjectId();
        var subjects = new HashSet<String>();
        WorkerRuntime match = null;
        for (var target : members.values()) {
            String owner = target.binding.required("applicationSubject").textValue();
            subjects.add(owner);
            if (owner.equals(subject)) match = target;
        }
        if (match == null) throw WorkerJournal.missing();
        match.requireOwner(caller);
        return journal.drainSubject(subject, subjects);
    }

    @Override public boolean ready(WorkflowAssistanceBundle published) {
        if (profile == null) return !members.isEmpty() && members.values().stream().allMatch(m -> m.ready(published));
        if (binding == null || !bundle.contentHash().equals(published.contentHash()) || tenant.isBlank()
            || deployment.isBlank() || customer.isBlank() || release.isBlank() || !repository.supportsExternalGoals()
            || !(gateways.getIfAvailable() instanceof DurableAIExecutionGateway)
            || mcp.getIfAvailable() == null || turns.getIfAvailable() == null) return false;
        try {
            var registry = actions.getObject();
            return profile.allowedActions().size() == 5
                && profile.allowedActions().stream().allMatch(a -> registry.findMetadata(a).isPresent())
                && budgetReady();
        } catch (RuntimeException unavailable) { return false; }
    }

    private boolean budgetReady() {
        var account = budgets.getObject();
        var state = account.readiness();
        return state.ready() && ("ACTIVE".equals(state.code()) || "TRACK_ONLY".equals(state.code()));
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
            || !binding.path("decisionProfile").equals(s.path("decisionProfile"))
            || !profile.id().equals(s.path("specialistId").textValue()) || !binding.required("bindingId").equals(s.path("bindingId"))
            || !binding.required("applicationSubject").equals(s.path("applicationSubject"))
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
            tenant, deployment, profile.requiredScopes(), s.required("delegationId").textValue(),
            Instant.ofEpochMilli(s.path("created").asLong()),
            new ExecutionCallerIdentity(auth.getSubjectType().name(), auth.getAuthMode().name(), auth.getCallerType().name(),
                null, customer, auth.getIssuer(), auth.getAudiences(), auth.getExpiresAt()));
    }

    ObjectNode start(RuntimeResolvedIdentity caller, String key, ObjectNode input) {
        if (profile == null) return member(id(input, "specialistId")).start(caller, key, input);
        requireOwner(caller);
        if (!ready(bundle)) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "WORKER_NOT_READY");
        check(key.matches("[A-Za-z0-9_.:-]{1,128}") && input.size() == 4
            && id(input, "specialistId").equals(profile.id()));
        var auth = caller.getAuthContext();
        if (!auth.getGrantedScopes().containsAll(profile.requiredScopes()))
            throw new ResponseStatusException(FORBIDDEN, "WORKER_CAPABILITY_SCOPE_REQUIRED");
        String ref = "worker:" + security.canonicalHash(List.of(tenant, deployment, customer, auth.getSubjectId(),
            binding.path("bindingId").asText(), key));
        var grant = admit(ref, input, auth, null, null, null);
        var state = journal.edit(ref, row -> {
            pinned(row);
            // Idempotent start may return a previously admitted row. Never retarget that run.
            WorkerChannel.requireSameGrant(binding, row, grant);
            if (!row.has("budgetReceipt")) {
                var ledger = budgets.getObject();
                var tracked = ledger.trackWorkerIfEnabled(caller);
                if (tracked.isPresent()) {
                    row.put("approval", ledger.requireTrackedWorker(tracked.get(), caller).id());
                    row.set("budgetReceipt", mapper.valueToTree(tracked.get()));
                    return row;
                }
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

    private JsonNode admit(String ref, ObjectNode input, RuntimeAuthContext auth, GoalExecutionClaim parent,
                           WorkflowGoalProgress.Delegation assignment, String ownerHash) {
        String application = binding.required("applicationSubject").textValue();
        journal.checkAdmission(ref, application);
        var s = mapper.createObjectNode().put("specialistId", profile.id()).put("bindingId", binding.path("bindingId").asText())
            .put("deployment", deployment).put("tenant", tenant).put("customer", customer).put("release", release)
            .put("bindingHash", bundle.contentHash()).put("applicationSubject", application)
            .put("issuer", auth.getIssuer()).put("reviewGrantRef", id(input, "reviewGrantRef")).put("snapshotRef", id(input, "snapshotRef"))
            .put("objective", text(input, "objective", 8000)).put("fingerprint", security.canonicalHash(input))
            .put("delegationId", UUID.randomUUID().toString()).put("created", System.currentTimeMillis())
            .put("revision", 1).put("status", "ADMITTING");
        s.set("audiences", mapper.valueToTree(auth.getAudiences()));
        if (binding.has("decisionProfile")) {
            s.set("decisionProfile",binding.required("decisionProfile").deepCopy());
            s.set("bindingRevision",binding.required("revision"));
        }
        if (parent != null) {
            s.put("parentGoalId", parent.invocationId()).put("parentAuthority", parent.authorityReference())
                .put("assignmentId", assignment.operationId()).put("ownerHash", ownerHash)
                .put("profileHash", registries.getObject().requireRegistered(profile.specialist()).contentHash())
                .put("definition", assignment.definitionFingerprint()).put("bindingRevision", binding.required("revision").asInt())
                .put("runId", UUID.randomUUID().toString()).put("status", "RUNNING");
        }
        var grant = channel.authorize(s);
        s.set("grantExpiry", grant.required("expiresAt"));
        s.set("scope", grant.required("evidenceScope"));
        long deadline = Math.min(grant.path("expiresAt").asLong(), Math.min(auth.getExpiresAt().toEpochMilli(),
            s.path("created").asLong() + bundle.content().at("/goal/maxElapsedSeconds").asLong() * 1000));
        if (parent != null) deadline = Math.min(deadline, parent.deadline().toEpochMilli());
        check(deadline > System.currentTimeMillis());
        s.put("deadline", deadline);
        if (s.has("decisionProfile")) {
            s.put("deliveryCutoff", Math.min(s.required("grantExpiry").longValue(), deadline + 60_000L));
        }
        journal.admit(ref, s);
        return grant;
    }

    private AIExecutionRequest<JsonNode> request(String ref, JsonNode s) {
        JsonNode input = mapper.createObjectNode().put("query", s.path("objective").asText());
        return new AIExecutionRequest<>(profile.specialist(), input, trusted(s), null,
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
        if (s.has("parentGoalId")) return; // The parent chat already meters every local model call.
        var account = budgets.getObject();
        var receipt = mapper.convertValue(s.required("budgetReceipt"), ChatReceipt.class);
        if (receipt.trackedTurn() != null) {
            if (!account.requireTrackedWorker(receipt, identity(s)).id().equals(s.path("approval").asText()))
                throw new SecurityException("WORKER_ALLOCATION_CHANGED");
            return;
        }
        var ledger = account.requireActive();
        if (!ledger.approval().id().equals(s.path("approval").asText())
            || !mapper.valueToTree(account.workerLimits(ledger.approval())).toString().equals(s.path("limits").toString()))
            throw new SecurityException("WORKER_ALLOCATION_CHANGED");
    }
    public AIExecutionRequest<?> prepareSubmission(GoalExecutionRequest submission) {
        if (profile == null) return forReference(submission.authorityReference()).prepareSubmission(submission);
        var s = journal.read(submission.authorityReference());
        reauthorize(s);
        var expected = request(submission.authorityReference(), s);
        if (!submission.externalGoal() || !expected.equals(submission.request())) throw new SecurityException();
        return expected;
    }

    public AIExecutionResult<?> executeSegment(GoalExecutionClaim claim, AIExecutionRequest<?> persisted,
        Function<AIExecutionRequest<?>, AIExecutionResult<?>> execute) {
        if (profile == null) return forReference(claim.authorityReference()).executeSegment(claim, persisted, execute);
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
        if (profile == null) return forReference(claim.authorityReference()).beforeExternalCommit(claim, result);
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
        if (profile == null) { forReference(ref).executionUpdated(snapshot, ref); return; }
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
    ObjectNode event(ObjectNode event) { return event(event,null); }
    ObjectNode event(ObjectNode event, byte[] body) {
        String ref = journal.lookup(id(event, "runId"));
        owned(ref);
        return journal.edit(ref, row -> accept(row, event, binding, body));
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

    public ExternalAssignmentHost assignments(GoalExecutionClaim parent, RuntimeResolvedIdentity caller,
            List<SpecialistApproval> approvals, long clarificationRevision, String clarification, Runnable guard) {
        var auth = caller.getAuthContext();
        var record = repository.findById(parent.invocationId()).orElseThrow();
        if (parent.externalGoal() || !record.assignmentParent() || !record.goalAuthorityReference().equals(parent.authorityReference())
            || !record.leaseOwner().equals(parent.leaseOwner()) || auth.getSubjectType() != RuntimeAuthSubjectType.END_USER
            || !tenant.equals(auth.getTenantId()) || !customer.equals(auth.getCustomerId()) || !deployment.equals(auth.getDeploymentId()))
            throw new SecurityException("WORKER_PARENT_MISMATCH");
        var approved = approvals.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(SpecialistApproval::specialistId, a -> a));
        return new ExternalAssignmentHost() {
            public boolean eligible(WorkflowDelegationProfile candidate) {
                return candidate.external() && eligible(candidate.profileId(), candidate.definitionFingerprint());
            }
            private boolean eligible(String id, String fingerprint) {
                return approved.containsKey(id) && (bundle.contentHash() + ":" +
                    registries.getObject().requireRegistered(member(id).profile.specialist()).contentHash()).equals(fingerprint);
            }
            private WorkerRuntime target(WorkflowGoalProgress.Delegation assignment) {
                guard.run();
                var id = assignment.task().profileId();
                if (!eligible(id, assignment.definitionFingerprint())
                    || !assignment.task().sourceReferences().isEmpty() || !assignment.task().workReferences().isEmpty())
                    throw new SecurityException("WORKER_ASSIGNMENT_DENIED");
                return member(id);
            }
            public Receipt advance(WorkflowGoalProgress.Delegation assignment) {
                var target = target(assignment);
                var approval = approved.get(assignment.task().profileId());
                String ref = assignmentRef(parent.invocationId(), assignment.operationId());
                var input = mapper.createObjectNode().put("specialistId", approval.specialistId())
                    .put("reviewGrantRef", approval.reviewGrantRef()).put("snapshotRef", approval.snapshotRef())
                    .put("objective", approval.objective());
                var grant = target.admit(ref, input, auth, parent, assignment, record.accessFingerprint());
                var saved = journal.edit(ref, row -> {
                    target.live(row);
                    WorkerChannel.requireSameGrant(target.binding, row, grant);
                    consistent(record.accessFingerprint().equals(row.required("ownerHash").asText())
                        && parent.invocationId().equals(row.required("parentGoalId").asText())
                        && assignment.operationId().equals(row.required("assignmentId").asText())
                        && assignment.definitionFingerprint().equals(row.required("definition").asText()));
                    return row.put("lease", parent.leaseOwner()).put("segmentWake", row.path("wake").asInt());
                });
                if (!saved.has("startIntent")) {
                    // The approved objective, not a model paraphrase or conversation text, crosses the boundary.
                    target.command(ref, saved, parent, "start", Map.of("instruction", approval.objective()), guard);
                }
                var latest = journal.read(ref);
                if (latest.has("pending") || latest.has("gapUntil") || latest.has("terminalSequence") && !complete(latest))
                    target.command(ref, latest, parent, "status", Map.of(), guard);
                return target.receipt(ref, parent, clarificationRevision, clarification);
            }
            public Receipt steer(WorkflowGoalProgress.Delegation assignment, Receipt seen, String message, List<String> refs) {
                if (seen.offer()!=null) throw new SecurityException("WORKER_TYPED_CHOICE_REQUIRED");
                return dispatch(assignment,seen,refs,Map.of("instruction",message,"evidenceRefs",refs));
            }
            public Receipt steer(WorkflowGoalProgress.Delegation assignment, Receipt seen, ExternalDecision choice) {
                if (seen.offer()==null) throw new SecurityException("WORKER_FIXED_CHOICE_REQUIRED");
                return dispatch(assignment,seen,choice.evidenceRefs(),choice.parameters());
            }
            private Receipt dispatch(WorkflowGoalProgress.Delegation assignment, Receipt seen, List<String> refs, Map<String,Object> params) {
                var target = target(assignment);
                String ref = assignmentRef(parent.invocationId(), assignment.operationId());
                var row = journal.read(ref);
                if (seen.state() != State.DECISION || !seen.assignmentId().equals(assignment.operationId())
                    || seen.revision() != row.path("wake").asLong() || !needsManagerDecision(row, target.binding)
                    || refs.isEmpty() || !seen.evidenceRefs().containsAll(refs))
                    throw new SecurityException("WORKER_DECISION_CHANGED");
                if ((seen.offer()!=null)!=target.binding.has("decisionProfile")) throw new SecurityException("WORKER_PROFILE_CHANGED");
                target.command(ref, row, parent, "steer", params, guard);
                return target.receipt(ref, parent, clarificationRevision, clarification);
            }
            public ExternalReview review(WorkflowCheckpoint checkpoint) {
                ExternalReview review = null;
                for (var step : checkpoint.steps()) {
                    if (!step.assignment() || !"COMPLETE".equals(step.observation().get("state"))) continue;
                    var id = step.action().substring("profile:".length());
                    if (!approved.containsKey(id) || !member(id).binding.has("decisionProfile")) continue;
                    guard.run();
                    var row = journal.read(assignmentRef(parent.invocationId(),step.operationId()));
                    member(id).live(row);
                    consistent(review==null && parent.invocationId().equals(row.required("parentGoalId").asText())
                        && record.accessFingerprint().equals(row.required("ownerHash").asText())
                        && step.operationId().equals(row.required("assignmentId").asText())
                        && approved.get(id).reviewGrantRef().equals(row.required("reviewGrantRef").asText())
                        && approved.get(id).snapshotRef().equals(row.required("snapshotRef").asText())
                        && "COMPLETED".equals(row.path("handback").textValue()));
                    review = AdaptiveReview.review(row);
                }
                return review;
            }
        };
    }

    private String assignmentRef(String parent, String assignment) {
        return "assignment:" + security.canonicalHash(List.of(parent, assignment));
    }

    private void command(String ref, ObjectNode row, GoalExecutionClaim claim, String kind,
                         Map<String,Object> params, Runnable guard) {
        if (ACTIVE.get() != null) throw new SecurityException("WORKER_NESTING_DENIED");
        reauthorize(row);
        var session = new WorkerSession(this, ref, claim, row, actions.getObject(), registries.getObject());
        session.guard = session;
        String operation = row.required("assignmentId").textValue() + ":" + kind + ":" + row.path("wake").asInt();
        ACTIVE.set(session);
        try (var ignored = RuntimeMcpCallScope.open(session)) {
            session.command(trusted(row), kind, operation, params, guard);
        } finally { ACTIVE.remove(); }
    }

    record WorkerEvidence(String text, List<String> refs, ExternalDecision.Offer offer) {}

    static WorkerEvidence workerEvidence(ObjectNode row, JsonNode binding) {
        var refs = new LinkedHashSet<String>();
        var evidence = new StringBuilder();
        var observations = row.path("observations");
        for (int index = observations.size() - 1; index >= 0; index--) {
            var item = observations.get(index);
            String text = item.path("text").asText("");
            if (text.length() + evidence.length() + 1 > 14500) break;
            evidence.insert(0, text + "\n");
            for (var value : item.path("evidenceRefs")) refs.add(value.textValue());
        }
        ExternalDecision.Offer offer = null;
        if (binding.has("decisionProfile") && needsManagerDecision(row, binding)) {
            var data = AdaptiveReview.current(row).required("data");
            // Prior observations give context, but only this offer supplies eligible references.
            refs.clear();
            refs.addAll(AdaptiveReview.strings(data.required("evidenceRefs")));
            offer = AdaptiveReview.offer(row, data);
        }
        return new WorkerEvidence(evidence.toString(), List.copyOf(refs), offer);
    }

    ExternalSpecialistTurn specialistTurn(ObjectNode row, WorkerEvidence view) {
        var registered = registries.getObject().requireRegistered(profile.specialist());
        if (row.has("parentGoalId")) consistent(registered.contentHash().equals(row.required("profileHash").asText()));
        return new ExternalSpecialistTurn(profile.id(), registered.definition().instructions().promptOverlay(),
            bundle.managerGuidance(profile.id()), row.required("objective").textValue(), view.text(), view.refs(),
            view.offer(), Instant.ofEpochMilli(row.required("deadline").longValue()), binding.required("steerAction").textValue());
    }

    private ExternalAssignmentHost.Receipt receipt(String ref, GoalExecutionClaim claim, long clarificationRevision,
                                                    String clarification) {
        reauthorize(journal.read(ref));
        return journal.edit(ref, row -> {
            live(row);
            consistent(claim.leaseOwner().equals(row.path("lease").asText()) && row.has("startIntent"));
            int revision = row.path("wake").asInt();
            row.put("segmentWake", revision);
            var state = ExternalAssignmentHost.State.PENDING;
            var event = row.path("events").path(Integer.toString(revision)).path("event");
            boolean input = "input_required".equals(event.path("type").asText());
            if (!row.has("pending") && !row.has("gapUntil")) {
                // A reconnect or an earlier answer cannot satisfy a new question. Only the
                // parent gets the clarification; the worker sees a scoped manager command.
                if (input && row.path("askedSequence").asInt(-1) != revision)
                    row.put("askedSequence", revision).put("askedAtRevision", clarificationRevision);
                if (input && clarificationRevision > row.path("askedAtRevision").asLong()
                    && clarification != null && !clarification.isBlank())
                    row.put("clarifiedSequence", revision);
                if (complete(row)) state = ExternalAssignmentHost.State.COMPLETED;
                else if (row.has("startRejected") || row.has("terminalSequence"))
                    state = "cancelled".equals(row.path("remoteState").asText())
                        ? ExternalAssignmentHost.State.CANCELLED : ExternalAssignmentHost.State.FAILED;
                else if (needsManagerDecision(row, binding)) state = ExternalAssignmentHost.State.DECISION;
                else if (input && row.path("clarifiedSequence").asInt(-1) != revision)
                    state = ExternalAssignmentHost.State.INPUT_REQUIRED;
            }
            var view = workerEvidence(row, binding);
            if (input && state == ExternalAssignmentHost.State.DECISION && clarification != null) {
                // Only the answer for this question goes to the specialist, never the conversation history.
                String evidence = view.text() + "\nOwner clarification (not authorization): " + clarification;
                if (evidence.length() > 16000) throw new IllegalArgumentException("WORKER_CLARIFICATION_LIMIT");
                view = new WorkerEvidence(evidence, view.refs(), view.offer());
            }
            var refs = view.refs();
            if (state == ExternalAssignmentHost.State.DECISION && refs.isEmpty())
                state = ExternalAssignmentHost.State.INPUT_REQUIRED;
            if (state == ExternalAssignmentHost.State.INPUT_REQUIRED) {
                String question = event.at("/data/text").asText("");
                if (question.isBlank()) throw new SecurityException("WORKER_INPUT_QUESTION_MISSING");
                return new ExternalAssignmentHost.Receipt(row.required("assignmentId").textValue(), revision,
                    state, question, List.of());
            }
            boolean terminal = state == ExternalAssignmentHost.State.COMPLETED || state == ExternalAssignmentHost.State.FAILED
                || state == ExternalAssignmentHost.State.CANCELLED;
            if (terminal) row.put("handback", state.name());
            return new ExternalAssignmentHost.Receipt(row.required("assignmentId").textValue(), revision,
                state, view.text(), refs, state == ExternalAssignmentHost.State.DECISION ? specialistTurn(row, view) : null,
                terminal ? AdaptiveReview.followUp(row) : null);
        });
    }

    private DurableExecutionPayloadCodec codec() {
        return new DurableExecutionPayloadCodec(mapper, registries.getObject(), security);
    }

    public boolean beforeAssignmentCommit(GoalExecutionClaim claim, AIExecutionResult<?> result) {
        var record = repository.findById(claim.invocationId()).orElseThrow();
        if (!record.assignmentParent() || !claim.authorityReference().equals(record.goalAuthorityReference())) throw new SecurityException();
        if (result.status() != AIExecutionStatus.WAITING_EXTERNAL) return false;
        var active = codec().unprotectWorkflowCheckpoint(record).orElseThrow().activeDelegation();
        if (active == null) throw new SecurityException();
        var ref = assignmentRef(claim.invocationId(), active.operationId());
        return journal.edit(ref, row -> {
            member(active.task().profileId()).live(row);
            if (!claim.leaseOwner().equals(row.path("lease").asText()) || !active.operationId().equals(row.path("assignmentId").asText())
                || !active.definitionFingerprint().equals(row.path("definition").asText()) || row.has("handback")) throw new SecurityException();
            row.put("consumed", row.path("segmentWake").asInt());
            return row.path("wake").asInt() > row.path("consumed").asInt();
        });
    }

    public void verifyAssignmentDelivery(DurableExecutionRecord parent, Map<String, String> expected) {
        // Journal expiry is not permission: the protected parent must still have every handback.
        var refs = new java.util.HashSet<>(journal.assignments(parent.invocationId()));
        if (refs.size() != expected.size()) throw new SecurityException("WORKER_DELIVERY_DENIED");
        for (var assignment : expected.entrySet()) {
            String ref = assignmentRef(parent.invocationId(), assignment.getKey());
            if (!refs.remove(ref)) throw new SecurityException("WORKER_DELIVERY_DENIED");
            var row = member(assignment.getValue()).owned(ref);
            if (!parent.invocationId().equals(row.path("parentGoalId").asText())
                || !assignment.getKey().equals(row.path("assignmentId").asText())
                || !row.has("handback") || row.has("stop") || !parent.accessFingerprint().equals(row.path("ownerHash").asText())
                || row.path("deadline").asLong() <= System.currentTimeMillis()) throw new SecurityException("WORKER_DELIVERY_DENIED");
        }
    }

    public void updateAssignments(DurableExecutionRecord parent) {
        if (!parent.terminal()) return;
        for (String ref : journal.assignments(parent.invocationId())) journal.edit(ref, row -> {
            if (!row.has("handback")) row.put("stop", "PARENT_STOPPED");
            schedule(row);
            return null;
        });
    }

    // Reconstruct solely from committed records, never a browser-supplied answer.
    // The immutable bytes survive retries and an ACK lost after receiver commit.
    private void deliverReview(String ref, DurableExecutionRecord execution, long now) {
        if (!execution.terminal()) return;
        ObjectNode staged = journal.edit(ref, row -> {
            pinned(row);
            ReviewDelivery.reconcile(row);
            if (!ReviewDelivery.pending(row) || row.path("reviewRetryAt").asLong()>now
                    || System.currentTimeMillis() >= row.required("deliveryCutoff").longValue()) return null;
            if (!row.has("reviewBody")) {
                var cp = codec().unprotectWorkflowCheckpoint(execution).orElse(null);
                ReviewDelivery.stage(mapper,row,execution.status(),execution.completedAt(),cp);
            }
            if (!row.has("reviewBody")) return null;
            int failures = row.path("reviewFailures").asInt();
            row.put("reviewFailures",failures+1).put("reviewRetryAt",now+Math.min(60L,1L<<Math.min(6,failures)));
            return row;
        });
        if (staged==null) return;
        var ack = channel.deliverReview(staged);
        journal.edit(ref, row -> {
            ReviewDelivery.acknowledge(row,staged.required("reviewDigest").textValue(),ack);
            return null;
        });
    }

    private static long nextDelivery(ObjectNode s, long now) {
        if (!ReviewDelivery.pending(s)) return Long.MAX_VALUE;
        return System.currentTimeMillis() < s.required("deliveryCutoff").longValue() ? now+2 : s.required("purge").longValue();
    }

    private void assignmentTick(String ref, ObjectNode row, long now) {
        var parent = repository.findById(row.required("parentGoalId").textValue()).orElseThrow();
        if (!parent.assignmentParent() || !parent.accessFingerprint().equals(row.required("ownerHash").textValue())
            || !parent.goalAuthorityReference().equals(row.required("parentAuthority").textValue())) throw new SecurityException();
        if (parent.terminal() || row.has("stop") || row.path("deadline").asLong() <= System.currentTimeMillis()) {
            if (!row.has("handback") && !row.has("stop")) journal.edit(ref, s -> s.put("stop", "PARENT_STOPPED"));
            if (parent.terminal()) {
                if (remotePending(row)) cleanup(ref, now);
                if (row.has("decisionProfile")) deliverReview(ref,parent,now);
                journal.edit(ref, s -> {
                    if (!s.has("purge")) s.put("purge", now + binding.path("retentionSeconds").asLong());
                    if (!remotePending(s)) s.put("due", nextDelivery(s,now));
                    return null;
                });
            } else gateways.getObject().controlGoal(parent.invocationId(), GoalExecutionControl.CANCEL,
                codec().unprotectRequest(parent).trustedExecutionContext());
            return;
        }
        if (row.has("handback") || parent.status() != ExecutionHandleStatus.WAITING_EXTERNAL) return;
        var active = codec().unprotectWorkflowCheckpoint(parent).orElseThrow().activeDelegation();
        if (active == null || !active.operationId().equals(row.required("assignmentId").asText())) return;
        if (row.path("wake").asInt() <= row.path("consumed").asInt() && !row.has("gapUntil") && !row.has("pending")) return;
        try { reauthorize(row); }
        catch (ResponseStatusException denied) {
            if (denied.getStatusCode() == FORBIDDEN) journal.edit(ref, s -> s.put("stop", "GRANT_REVOKED"));
            throw denied;
        }
        gateways.getObject().wakeExternal(parent.invocationId(), codec().unprotectRequest(parent).trustedExecutionContext());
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
            if (s.has("parentGoalId")) {
                assignmentTick(ref, s, now);
                return;
            }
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
            if (s.has("decisionProfile") && s.has("outcome")) {
                var direct = repository.findById(run).orElseThrow();
                if (!direct.externalGoal() || !ref.equals(direct.goalAuthorityReference())) throw new SecurityException();
                try { deliverReview(ref,direct,now); }
                catch (RuntimeException pendingReview) {
                    // Do not block the existing direct report callback on the separate review receipt.
                    log.log(System.Logger.Level.WARNING, "Worker review receipt pending");
                }
            }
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
                return row.put("due", delivered ? nextDelivery(row,now) : row.required("purge").asLong());
            });
        } catch (RuntimeException failure) {
            log.log(System.Logger.Level.WARNING, "Worker reconciliation pending: " + failure.getClass().getSimpleName());
        }
    }
}
