package com.ai.fabric.runtime.worker;

import ai.fabric.execution.gateway.*;
import ai.fabric.execution.specialist.*;
import ai.fabric.execution.state.*;
import ai.fabric.intent.action.*;
import ai.fabric.intent.action.invocation.*;
import ai.fabric.intent.orchestration.OrchestrationContext;
import ai.fabric.intent.orchestration.OrchestrationContextMetadataKeys;
import ai.fabric.intent.orchestration.capability.EffectiveCapabilityProfile;
import ai.fabric.intent.orchestration.pipeline.steps.OrchestrationPolicyResolutionStep;
import ai.fabric.intent.orchestration.workflow.WorkflowExecution;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import ai.fabric.intent.orchestration.workflow.WorkflowModelCallScope;
import com.ai.fabric.budget.ProviderBudgetLedger.*;
import com.ai.fabric.runtime.auth.*;
import com.ai.fabric.runtime.budget.*;
import com.ai.fabric.runtime.mcp.RuntimeManagedMcpExecutor;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceBundle;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.BiFunction;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkerJourneyTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JdbcDataSource db = new JdbcDataSource();
    private final WorkflowAssistanceBundle bundle = mock(WorkflowAssistanceBundle.class);
    private final ObjectNode binding = mapper.createObjectNode().put("bindingId","private")
        .put("applicationSubject","test-service").put("maxCalls",12).put("maxSteers",2)
        .put("startAction","start").put("steerAction","steer").put("statusAction","status").put("cancelAction","cancel")
        .put("maxEvents",20).put("maxEventBytes",8192).put("retentionSeconds",300).put("gapSeconds",5)
        .put("maxTokens",10000).put("maxCostMicros",10000);
    private final ObjectNode input = mapper.createObjectNode().put("bindingRef","private")
        .put("reviewGrantRef","grant").put("snapshotRef","snapshot").put("objective","Review retry coverage.");
    private final AtomicReference<GoalExecutionRequest> goal = new AtomicReference<>();
    private final AIExecutionGateway gateway = mock(DurableAIExecutionGateway.class);
    private final DurableExecutionRepository records = mock(JdbcDurableExecutionRepository.class);
    private final DurableExecutionRecord record = mock(DurableExecutionRecord.class);
    private final RuntimeBudgetBindingService budget = mock(RuntimeBudgetBindingService.class);
    private final SpecialistId specialist = SpecialistId.of("workflow-review","1");
    private final SpecialistRegistry specialists = mock(SpecialistRegistry.class);
    private final AIActionRegistry registry = mock(AIActionRegistry.class);
    private final OrchestrationPolicyResolutionStep policies = mock(OrchestrationPolicyResolutionStep.class);
    private final SpecialistCapabilityResolver capabilities = mock(SpecialistCapabilityResolver.class);
    private final Instant deadline = Instant.now().plusSeconds(1800);
    private final RuntimeResolvedIdentity owner = RuntimeResolvedIdentity.builder().authContext(RuntimeAuthContext.builder()
        .tenantId("tenant").customerId("customer").deploymentId("deployment").subjectId("test-service").issuer("issuer")
        .subjectType(RuntimeAuthSubjectType.TRUSTED_BACKEND).authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED)
        .callerType(RuntimeAuthCallerType.TRUSTED_BACKEND).expiresAt(deadline).grantedScopes(List.of("worker:start","action:status","action:cancel"))
        .build()).build();
    private WorkerRuntime runtime;

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provide(T instance) {
        ObjectProvider<T> result = mock(ObjectProvider.class);
        when(result.getObject()).thenReturn(instance);
        when(result.getIfAvailable()).thenReturn(instance);
        return result;
    }

    @Test void authorizationMustPinTheSameReviewedMethodsOnBothSides() {
        var state = mapper.createObjectNode();
        var grant = mapper.createObjectNode();
        WorkerChannel.requireMethodMap(state, grant);
        state.put("workerMethodMapDigest", "a".repeat(64));
        assertThatThrownBy(() -> WorkerChannel.requireMethodMap(state, grant)).isInstanceOf(ResponseStatusException.class);
        grant.put("workerMethodMapDigest", "a".repeat(64));
        WorkerChannel.requireMethodMap(state, grant);
        grant.put("workerMethodMapDigest", "b".repeat(64));
        assertThatThrownBy(() -> WorkerChannel.requireMethodMap(state, grant)).isInstanceOf(ResponseStatusException.class);
        state.remove("workerMethodMapDigest");
        assertThatThrownBy(() -> WorkerChannel.requireMethodMap(state, grant)).isInstanceOf(ResponseStatusException.class);
    }

    private WorkerRuntime open() {
        var env = new MockEnvironment().withProperty("AI_FABRIC_RUNTIME_TENANT_ID","tenant")
            .withProperty("AI_FABRIC_RUNTIME_CUSTOMER_ID","customer").withProperty("AI_FABRIC_RUNTIME_DEPLOYMENT_ID","deployment")
            .withProperty("PLATFORM_DEPLOYMENT_VERSION_ID","v1").withProperty("LOOMAI_WORKER_EVENT_SECRET","e".repeat(32))
            .withProperty("LOOMAI_WORKER_DELIVERY_SECRET","d".repeat(32));
        var security = new DurableExecutionSecurity(mapper,"worker-restart-encryption-secret-0001","worker-restart-fingerprint-secret-0001");
        return new WorkerRuntime(bundle,mapper,env,provide((DataSource) db),provide(records),provide(security),
            provide(gateway),provide(budget),provide(new RuntimeBudgetTurnScopes(budget)),provide(registry),
            provide(specialists),provide(mock(RuntimeManagedMcpExecutor.class)),provide(policies),provide(capabilities));
    }

    private ObjectNode event(int n, String type) {
        var e = mapper.createObjectNode().put("version",1).put("runId","run")
            .put("delegationId", goal.get().request().trustedExecutionContext().correlationId())
            .put("sequence",n).put("type",type).put("observedAt",Instant.now().toString()).put("jobId","job").put("eventId","e"+n);
        e.putObject("data").put("text","evidence-" + n).putArray("evidenceRefs").add("e1");
        return e;
    }

    private ActionContext action(int step) {
        var ctx = mock(ActionContext.class);
        var orchestration = mock(OrchestrationContext.class);
        when(ctx.orchestrationContext()).thenReturn(orchestration);
        when(orchestration.getWorkflowOperationId()).thenReturn("run:step:" + step);
        return ctx;
    }

    private ActionResult reply(Map<String,Object> args, String status, int revision) {
        var payload = new LinkedHashMap<String,Object>();
        for (String k : List.of("version","commandId","runId","delegationId")) payload.put(k,args.get(k));
        payload.put("status",status);
        payload.put("jobId","job");
        payload.put("jobRevision",revision);
        if (status.equals("completed")) {
            payload.put("coverage",List.of("e1"));
            payload.put("events",List.of());
            payload.put("eventWatermark",3);
            payload.put("jobState","completed");
        }
        return ActionResult.builder().success(true)
            .data(ActionPayload.object(Map.of("toolResult",Map.of("structuredContent",payload)))).build();
    }

    private void segment(int n, boolean pending, AIExecutionStatus status, Consumer<WorkerSession> actions) {
        var claim = new GoalExecutionClaim("run",goal.get().authorityReference(),"lease-" + n,deadline,1,false,true);
        when(record.leaseOwner()).thenReturn(claim.leaseOwner());
        var result = runtime.executeSegment(claim,goal.get().request(),request -> {
            actions.accept(WorkerRuntime.current());
            return new AIExecutionResult<>("run",specialist,status,
                status == AIExecutionStatus.SUCCEEDED ? Map.of("answer", "The requested evidence is present.") : null,
                List.of(),Map.of(),status == AIExecutionStatus.FAILED
                    ? new AIExecutionFailure("WORKER_START_REJECTED","Start rejected.",false) : null,Instant.now(),Instant.now());
        });
        assertThat(WorkerRuntime.current()).isNull();
        assertThat(runtime.beforeExternalCommit(claim,result)).isEqualTo(pending);
    }

    private void withStartedWorker(Runnable journey) {
        when(registry.findMetadata(anyString())).thenReturn(Optional.of(AIActionMetaData.builder().name("test").build()));
        db.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var grant = mapper.createObjectNode().put("expiresAt",deadline.toEpochMilli());
        grant.putArray("evidenceScope").add("e1");
        var scope = new Scope("customer","deployment","target","staging","test","none");
        var limits = new Limits(1,10000,1000000);
        var approval = new Approval("test",scope,limits,deadline);
        when(budget.scope()).thenReturn(scope);
        when(budget.requireActive()).thenReturn(new Snapshot(approval,0,0,new Usage(0,0,0),false,null,limits));
        when(budget.workerLimits(approval)).thenReturn(limits);
        when(budget.recordVerifiedWorkerIngress(owner)).thenReturn(new ChatReceipt(UUID.randomUUID(),1,true));
        when(records.supportsExternalGoals()).thenReturn(true);
        when(records.findById("run")).thenReturn(Optional.of(record));
        when(record.externalGoal()).thenReturn(true);
        when(record.status()).thenReturn(ExecutionHandleStatus.RUNNING);
        when(record.leaseUntil()).thenReturn(deadline);
        when(record.deadline()).thenReturn(deadline);
        when(record.attemptCount()).thenReturn(1);
        when(bundle.externalWorker()).thenReturn(true);
        when(bundle.worker()).thenReturn(binding);
        when(bundle.contentHash()).thenReturn("artifact");
        var configuration = mapper.createObjectNode();
        configuration.putObject("goal").put("maxElapsedSeconds",300);
        configuration.putObject("policy").put("maxCorrections",2);
        when(bundle.content()).thenReturn(configuration);
        when(bundle.workerProfile()).thenReturn(new WorkflowAssistanceBundle.Profile("review","review",specialist,
            Set.of("action:status","action:cancel"),Set.of("start","steer","status","cancel","worker_record_proposal"),List.of()));
        when(gateway.submitGoal(any())).thenAnswer(call -> {
            GoalExecutionRequest request = call.getArgument(0);
            goal.set(request);
            assertThat(runtime.prepareSubmission(request)).isEqualTo(request.request());
            return new ExecutionHandle("run",ExecutionDurability.values()[0],ExecutionHandleStatus.QUEUED,deadline,deadline,null);
        });
        try (var ignored = mockConstruction(WorkerChannel.class,(channel,c) -> when(channel.authorize(any())).thenReturn(grant))) {
            runtime = open();
            var started = runtime.start(owner,"key",input);
            assertThat(started.path("runId").asText()).isEqualTo("run");
            assertThat(runtime.start(owner,"key",input)).isEqualTo(started);
            assertThatThrownBy(() -> runtime.start(owner,"key",input.deepCopy().put("objective","Other")))
                .isInstanceOf(ResponseStatusException.class);
            when(record.goalAuthorityReference()).thenReturn(goal.get().authorityReference());
            journey.run();
        } finally { if (runtime != null) runtime.stop(); }
    }

    private void remoteStart(boolean accepted) {
        segment(1,false,AIExecutionStatus.WAITING_EXTERNAL, session ->
            session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),action(1),
                (id,args) -> accepted ? reply(args,"accepted",1) : ActionResult.builder().success(false).build()));
    }

    private ObjectNode cancel() {
        return runtime.control("run","cancel","stop-key",mapper.createObjectNode().put("expectedRevision",1).put("reason","Owner request"));
    }

    private void localTerminal(ExecutionHandleStatus status) {
        when(record.status()).thenReturn(status);
        when(record.terminal()).thenReturn(true);
        runtime.executionUpdated(new ExecutionSnapshot(new ExecutionHandle("run",ExecutionDurability.values()[0],
            status,deadline,deadline,null),null),goal.get().authorityReference());
    }

    private void tick() {
        String ref = goal.get().authorityReference();
        runtime.journal.edit(ref, row -> row.put("cleanupAfter",0).put("due",0));
        runtime.tick(ref);
        assertThat(WorkerRuntime.current()).isNull();
    }

    // Keep the actual governed invocation, authorization and journal. Replace only the policy setup and MCP transport.
    private void cleanupTools(BiFunction<String,Map<String,Object>,ActionResult> transport) {
        var definition = mock(SpecialistDefinition.class, RETURNS_DEEP_STUBS);
        when(definition.id()).thenReturn(specialist);
        when(definition.executionProfile().mode()).thenReturn("workflow");
        var registered = new RegisteredSpecialist(definition,SpecialistDefinitionSource.MANIFEST,"a".repeat(64),"test",Map.of());
        when(specialists.requireRegistered(specialist)).thenReturn(registered);
        when(record.specialistContentHash()).thenReturn(registered.contentHash());
        when(record.accessFingerprint()).thenReturn(runtime.security.accessFingerprint(goal.get().request().trustedExecutionContext()));
        when(policies.process(any())).thenAnswer(call -> call.getArgument(0));
        when(capabilities.resolve(any(),any(),any())).thenReturn(new EffectiveCapabilityProfile("review","workflow",false,
            Set.of(),Set.of("status","cancel"),Set.of("status"),Set.of("cancel"),null,null,"profile"));
        var pins = mapper.createObjectNode();
        when(bundle.workerActionPins()).thenReturn(pins);
        for (String action : List.of("cancel","status")) {
            boolean read = action.equals("status");
            var pin = pins.putObject(action).put("connectionId","connection").put("connectionRevision",1).put("serverRef","server")
                .put("toolName",action).put("toolSchemaHash","hash").put("targetProfileId","target");
            var mode = read ? ActionAccessMode.READ : ActionAccessMode.WRITE_ONLY;
            var meta = AIActionMetaData.builder().name(action).accessMode(mode).anonymousAllowed(false)
                .confirmationRequired(false).requiredParameters(read ? Set.of() : Set.of("reason")).build();
            var handler = mock(AIActionHandler.class);
            when(registry.findHandler(action)).thenReturn(Optional.of(handler));
            when(registry.findMetadata(action)).thenReturn(Optional.of(meta));
            when(handler.getActionMetadata()).thenReturn(meta);
            when(handler.validateActionAllowed(any())).thenReturn(true);
            when(handler.executeAction(anyMap(),any())).thenAnswer(call -> {
                ActionContext ctx = call.getArgument(1);
                assertThat(ctx.isAuthenticated()).isTrue();
                assertThat(ctx.authContext().getSubjectId()).isEqualTo("test-service");
                assertThat(ctx.authContext().getTenantId()).isEqualTo("tenant");
                assertThat(ctx.authContext().getGrantedScopes()).contains("action:" + action);
                var session = WorkerRuntime.current();
                session.verifyActionConfig(action,pin);
                return session.execute(action,mode,call.getArgument(0),ctx,(key,args) -> {
                    assertThat(key).isEqualTo(read ? null : args.get("commandId"));
                    assertThat(args).containsEntry("runId","run").containsEntry("reviewGrantRef","grant")
                        .containsEntry("snapshotRef","snapshot").containsEntry("delegationId",goal.get().request().trustedExecutionContext().correlationId());
                    return transport.apply(action,args);
                });
            });
        }
    }

    @Test void lostCancelResponseUsesStatusAcrossRestartAndNeverRepeatsTheWrite() {
        withStartedWorker(() -> {
            remoteStart(true);
            String ref = goal.get().authorityReference();
            var calls = new ArrayList<String>();
            cleanupTools((action,args) -> {
                calls.add(action);
                String cancelId = args.get("delegationId") + ":cancel";
                if (action.equals("cancel")) {
                    assertThat(args).containsEntry("commandId",cancelId);
                    assertThat(runtime.journal.read(ref).path("pending").textValue()).isEqualTo(cancelId);
                    return ActionResult.builder().success(false).errorCode("MCP_EXECUTION_OUTCOME_UNKNOWN").build();
                }
                assertThat(args).containsEntry("lookupCommandId",cancelId);
                return reply(args,calls.size() == 2 ? "unknown" : "completed",2);
            });
            assertThat(cancel().path("remoteCancellation").asText()).isEqualTo("unconfirmed");
            tick();
            verify(gateway).controlGoal(eq("run"),eq(GoalExecutionControl.CANCEL),any());
            assertThat(calls).containsExactly("cancel");
            localTerminal(ExecutionHandleStatus.CANCELLED);
            tick();
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",1L);
            assertThat(runtime.view("run",null).path("remoteCancellation").asText()).isEqualTo("unconfirmed");
            runtime.stop();
            runtime = open();
            tick();
            assertThat(calls).containsExactly("cancel","status","status");
            assertThat(runtime.drainStatus()).containsEntry("pending",0L);
            assertThat(runtime.view("run",null).path("outcome").asText()).isEqualTo("cancelled");
            assertThat(runtime.view("run",null).path("remoteState").asText()).isEqualTo("completed");
        });
    }

    @Test void lostStartIsLookedUpBeforeGovernedCancellationEvenAfterLocalFailure() {
        withStartedWorker(() -> {
            remoteStart(false);
            var calls = new ArrayList<String>();
            cleanupTools((action,args) -> {
                calls.add(action);
                if (action.equals("cancel")) return reply(args,"cancelled",2);
                assertThat(args).containsEntry("lookupCommandId","run:step:1");
                var status = new LinkedHashMap<>(args);
                status.putAll(Map.of("status","ok","jobId","job","jobRevision",1,"jobState","running","events",List.of()));
                return ActionResult.builder().success(true)
                    .data(ActionPayload.object(Map.of("toolResult",Map.of("structuredContent",status)))).build();
            });
            localTerminal(ExecutionHandleStatus.FAILED);
            tick();
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",1L);
            tick();
            assertThat(calls).containsExactly("status","cancel");
            assertThat(runtime.view("run",null).path("remoteCancellation").asText()).isEqualTo("confirmed");
            assertThat(runtime.drainStatus()).containsEntry("pending",0L);
        });
    }

    @Test void cancellationBeforeStartNeedsNoRemoteCleanup() {
        withStartedWorker(() -> {
            assertThat(cancel().path("remoteCancellation").asText()).isEqualTo("not_started");
            localTerminal(ExecutionHandleStatus.CANCELLED);
            tick();
            tick();
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",0L);
            verifyNoInteractions(capabilities,policies);
        });
    }

    @Test void rejectedStartIsNotAnAmbiguousRemoteJob() {
        withStartedWorker(() -> {
            segment(1,false,AIExecutionStatus.FAILED,session ->
                session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),action(1),
                    (id,args) -> reply(args,"rejected",1)));
            localTerminal(ExecutionHandleStatus.FAILED);
            tick();
            tick();
            assertThat(runtime.view("run",null).path("remoteCancellation").asText()).isEqualTo("not_started");
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",0L);
            verifyNoInteractions(capabilities,policies);
        });
    }

    @Test void stopBetweenPreparationAndDispatchPreventsAnyStartIntent() {
        withStartedWorker(() -> {
            var claim = new GoalExecutionClaim("run",goal.get().authorityReference(),"lease",deadline,1,false,true);
            when(record.leaseOwner()).thenReturn("lease");
            assertThatThrownBy(() -> runtime.executeSegment(claim,goal.get().request(), request -> {
                when(records.findById("run")).thenReturn(Optional.of(record)).thenAnswer(call -> {
                    cancel();
                    return Optional.of(record);
                });
                WorkerRuntime.current().execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),
                    action(1),(id,args) -> { throw new AssertionError("start after stop"); });
                throw new AssertionError("not fenced");
            })).isInstanceOf(SecurityException.class);
            assertThat(runtime.journal.read(goal.get().authorityReference()).has("startIntent")).isFalse();
        });
    }

    @Test void pendingCancellationAndForeignReceiptCannotClearDrain() {
        withStartedWorker(() -> {
            remoteStart(true);
            var calls = new ArrayList<String>();
            cleanupTools((action,args) -> {
                calls.add(action);
                if (action.equals("cancel")) return reply(args,"pending",2);
                assertThat(args).containsEntry("lookupCommandId",args.get("delegationId") + ":cancel");
                var foreign = new LinkedHashMap<>(args);
                foreign.put("delegationId","different");
                return reply(foreign,"completed",3);
            });
            cancel();
            localTerminal(ExecutionHandleStatus.CANCELLED);
            tick();
            tick();
            assertThat(calls).containsExactly("cancel","status");
            assertThat(runtime.view("run",null).path("remoteCancellation").asText()).isEqualTo("unconfirmed");
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",1L);
        });
    }

    @Test void expiredAuthorityCannotRunCleanupOrReleaseDrain() {
        withStartedWorker(() -> {
            remoteStart(true);
            localTerminal(ExecutionHandleStatus.EXPIRED);
            runtime.journal.edit(goal.get().authorityReference(),row -> row.put("deadline",System.currentTimeMillis()-1));
            tick();
            tick();
            verifyNoInteractions(capabilities,policies);
            assertThat(runtime.view("run",null).path("remoteCancellation").asText()).isEqualTo("unconfirmed");
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",1L);
        });
    }

    @Test void deniedCleanupCannotDrainUntilBoundLateTerminalWithoutReopeningTheGoal() {
        withStartedWorker(() -> {
            remoteStart(true);
            cleanupTools((action,args) -> { throw new AssertionError("Denied action reached transport"); });
            when(registry.findHandler("cancel").orElseThrow().validateActionAllowed(any())).thenReturn(false);
            cancel();
            localTerminal(ExecutionHandleStatus.CANCELLED);
            for (int i = 0; i < 9; i++) tick();
            verify(capabilities,times(6)).resolve(any(),any(),any());
            assertThat(runtime.beginDrain("v1")).containsEntry("pending",1L);
            assertThatThrownBy(() -> runtime.event(event(1,"cancelled").put("jobId","wrong")))
                .isInstanceOf(ResponseStatusException.class);
            assertThat(runtime.event(event(1,"cancelled")).path("disposition").asText()).isEqualTo("late");
            runtime.tick(goal.get().authorityReference());
            assertThat(runtime.drainStatus()).containsEntry("pending",0L);
            assertThat(runtime.view("run",null).path("remoteCancellation").asText()).isEqualTo("confirmed");
            verify(gateway,never()).wakeExternal(any(),any());
        });
    }

    @Test void boundCheckpointStorePreservesExternalGoalWithoutGrantingWaitPermission() {
        withStartedWorker(() -> segment(1, false, AIExecutionStatus.PAUSED, session -> {
            var request = goal.get().request();
            var definition = mock(SpecialistDefinition.class, RETURNS_DEEP_STUBS);
            when(definition.id()).thenReturn(specialist);
            when(definition.executionProfile().workflowPolicy().goalMode()).thenReturn(true);
            var registered = new RegisteredSpecialist(definition, SpecialistDefinitionSource.MANIFEST,
                "a".repeat(64), "test", Map.of());
            when(specialists.requireRegistered(specialist)).thenReturn(registered);
            when(record.invocationId()).thenReturn("run");
            when(record.specialistContentHash()).thenReturn(registered.contentHash());
            when(record.requestFingerprint()).thenReturn(runtime.security.canonicalHash(request.input()));
            when(record.accessFingerprint()).thenReturn(runtime.security.accessFingerprint(request.trustedExecutionContext()));

            var bound = session.bind("run", definition, request, mock(OrchestrationContext.class));
            assertThat(bound.checkpoints().externalGoal()).isTrue();
            assertThat(bound.authority().externalWaitingAllowed()).isFalse();
        }));
    }

    private void terminalReview(int revision, boolean allowed, Consumer<WorkerSession> check) {
        withStartedWorker(() -> {
            remoteStart(true);
            runtime.event(event(1,"observation"));
            runtime.event(event(2,"observation"));
            runtime.event(event(3,"completed"));
            var reads = new ArrayList<String>();
            cleanupTools((action, args) -> {
                reads.add(action);
                assertThat(args).containsEntry("fromSequence",4);
                return reply(args,"completed",revision);
            });
            segment(2,false,AIExecutionStatus.PAUSED,session -> {
                var request = goal.get().request();
                var definition = specialists.requireRegistered(specialist).definition();
                when(definition.executionProfile().workflowPolicy().goalMode()).thenReturn(true);
                when(definition.executionProfile().requestedCapabilities().requestableReadActions())
                    .thenReturn(allowed ? Set.of("status") : Set.of());
                when(record.invocationId()).thenReturn("run");
                when(record.requestFingerprint()).thenReturn(runtime.security.canonicalHash(request.input()));
                session.bind("run", definition, request, mock(OrchestrationContext.class));
                var allowance = mock(WorkflowAllowance.class);
                try (var ignored = WorkflowModelCallScope.open(allowance)) {
                    check.accept(session);
                }
                verify(allowance, times(allowed ? 1 : 0)).action(false);
                verify(allowance, never()).action(true);
                assertThat(reads).isEqualTo(allowed ? List.of("status") : List.of());
            });
        });
    }

    private void askDuringReview(int segment, Runnable arrival) {
        var claim = new GoalExecutionClaim("run",goal.get().authorityReference(),"lease-" + segment,deadline,1,false,true);
        when(record.status()).thenReturn(ExecutionHandleStatus.RUNNING);
        when(record.leaseOwner()).thenReturn(claim.leaseOwner());
        var result = runtime.executeSegment(claim,goal.get().request(),request -> {
            arrival.run();
            return new AIExecutionResult<>("run",specialist,AIExecutionStatus.PAUSED,null,List.of(),
                Map.of("workflow",Map.of("state","NEEDS_INPUT","questions",List.of("Which scope?"))),
                null,Instant.now(),Instant.now());
        });
        assertThat(runtime.beforeExternalCommit(claim,result)).isFalse();
        when(record.status()).thenReturn(ExecutionHandleStatus.PAUSED);
        runtime.executionUpdated(new ExecutionSnapshot(new ExecutionHandle("run",ExecutionDurability.values()[0],
            ExecutionHandleStatus.PAUSED,deadline,deadline,null),result),claim.authorityReference());
    }

    @Test void completionDuringPlanningResumesOnceWithoutInventingAnOwnerReply() {
        withStartedWorker(() -> {
            remoteStart(true);
            runtime.event(event(1,"observation"));
            var terminal = event(2,"completed");
            askDuringReview(2, () -> runtime.event(terminal));
            assertThat(runtime.view("run",null).has("questions")).isFalse();
            runtime.stop();
            runtime = open();
            when(gateway.controlGoal(eq("run"),eq(GoalExecutionControl.RESUME),any())).thenReturn(true);
            tick();
            var ref = goal.get().authorityReference();
            assertThat(runtime.journal.read(ref).has("input")).isFalse();
            // No new completion: even an identical question must now reach the owner.
            askDuringReview(3, () -> runtime.event(terminal));
            assertThat(runtime.view("run",null).at("/questions/0").asText()).isEqualTo("Which scope?");
            tick();
            verify(gateway).controlGoal(eq("run"),eq(GoalExecutionControl.RESUME),any());
            verify(gateway).submitGoal(any());
        });
    }

    @Test void terminalWithSequenceGapDoesNotOverrideAnOwnerQuestion() {
        withStartedWorker(() -> {
            remoteStart(true);
            askDuringReview(2, () -> runtime.event(event(2,"completed")));
            tick();
            assertThat(runtime.view("run",null).has("inputRequestId")).isTrue();
            verify(gateway,never()).controlGoal(any(),eq(GoalExecutionControl.RESUME),any());
        });
    }

    @Test void cancellationFencesInternalCoverageResume() {
        withStartedWorker(() -> {
            remoteStart(true);
            askDuringReview(2, () -> runtime.event(event(1,"completed")));
            cancel();
            tick();
            verify(gateway,never()).controlGoal(any(),eq(GoalExecutionControl.RESUME),any());
            verify(gateway).controlGoal(eq("run"),eq(GoalExecutionControl.CANCEL),any());
        });
    }

    @Test void finalReceiptIsReadOnceBeforePlanningWithoutAnotherModelDecision() {
        terminalReview(1,true,session -> {
            assertThat(session.directiveContext()).containsEntry("coverageReconciled",true);
            assertThat(session.directiveContext()).doesNotContainKey("beforeCompletion");
            assertThat(session.validateCompletion(null)).isNull();
        });
    }

    @Test void staleReceiptCannotConfirmCoverageOrTriggerRepeatedAutomaticReads() {
        terminalReview(0,true,session -> {
            assertThat(session.directiveContext()).containsEntry("coverageReconciled",false);
            assertThat(session.directiveContext()).containsKey("beforeCompletion");
            assertThat(session.validateCompletion(null)).isNotNull();
        });
    }

    @Test void missingReadPermissionPreventsAutomaticDispatch() {
        terminalReview(1,false,session ->
            assertThatThrownBy(session::directiveContext).isInstanceOf(SecurityException.class));
    }

    @Test void directiveIncludesMidSegmentDetailsWithoutConsumingTheirWake() {
        withStartedWorker(() -> {
            segment(1,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),
                    action(1),(id,args) -> reply(args,"accepted",1));
                assertThat(session.directiveContext()).containsEntry("awaitingFirstObservation",true);
                assertThat(session.validateCompletion(null).detail()).contains("WAIT_EXTERNAL");
                var handler = new WorkerProposalContributor(bundle).getHandlers().getFirst();
                var ctx = proposalAction(11,"action:worker_record_proposal");
                var early = handler.executeAction(Map.of("status","provisional","summary","Accepted start",
                    "evidenceRefs",List.of("run:step:1")),ctx);
                assertThat(early.getErrorCode()).isEqualTo("WORKER_AWAITING_EVIDENCE");
                assertThat(session.isCorrectableNoncommittedFailure(handler.getActionMetadata(),ctx,
                    new GovernedActionInvocationOutcome(GovernedActionInvocationStatus.FAILED,early,null))).isTrue();
                assertThat(session.directiveContext().get("findings")).isEqualTo(Map.of());
            });
            runtime.event(event(1,"observation"));
            segment(2,true,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                assertThat(session.directiveContext()).containsEntry("through",1).containsEntry("appliedSteers",0)
                    .containsEntry("awaitingFirstObservation",false);
                session.execute("steer",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Check policy","evidenceRefs",List.of("e1")),
                    action(2),(id,args) -> {
                        assertThat(session.directiveContext()).containsEntry("steers",1).containsEntry("appliedSteers",0);
                        return reply(args,"applied",2);
                    });
                runtime.event(event(2,"observation"));
                runtime.event(event(4,"observation"));
                var current = session.directiveContext();
                assertThat(current).containsEntry("through",2).containsEntry("appliedSteers",1)
                    .doesNotContainKeys("jobRevision","jobId","proposals");
                JsonNode observations = mapper.valueToTree(current.get("untrustedWorkerObservations"));
                assertThat(observations.valueStream().map(o -> o.path("text").asText())).containsExactly("evidence-1","evidence-2");
            });
            assertThat(runtime.journal.read(goal.get().authorityReference()).path("consumed").asInt()).isOne();
            segment(3,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                var directive = session.directiveContext();
                assertThat(directive.get("previousUntrustedObservations").toString()).contains("evidence-1").doesNotContain("evidence-4");
                JsonNode replay = mapper.valueToTree(directive.get("untrustedWorkerObservations"));
                assertThat(replay.valueStream().map(o -> o.path("text").asText())).containsExactly("evidence-2");
            });
        });
    }

    private ActionContext proposalAction(int step, String... scopes) {
        return new ActionContext(OrchestrationContext.builder().userId("test-service")
            .metadata(Map.of(OrchestrationContextMetadataKeys.GRANTED_SCOPES,List.of(scopes)))
            .workflowExecution(mock(WorkflowExecution.class)).workflowOperationId("run:step:" + step).build(),null);
    }

    @Test void onlyConfirmedPreMutationProposalConflictIsCorrectable() {
        withStartedWorker(() -> segment(1,true,AIExecutionStatus.WAITING_EXTERNAL,session -> {
            session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),
                action(1),(id,args) -> reply(args,"accepted",1));
            runtime.event(event(1,"observation"));
            var handler = new WorkerProposalContributor(bundle).getHandlers().getFirst();
            var meta = handler.getActionMetadata();
            var service = new DefaultGovernedActionInvocationService(handler);
            var actions = Set.of(meta.getName());
            var profile = new EffectiveCapabilityProfile("review","workflow",false,Set.of(),actions,Set.of(),actions,
                null,null,"test-profile");
            String scope = "action:worker_record_proposal";
            var proposal = session.propose(Map.of("status","provisional","summary","Check policy","evidenceRefs",List.of("e1")),action(2));
            assertThat(meta.getParameterSchemas()).containsOnlyKeys("finding","status","summary","evidenceRefs");
            assertThat(proposal).containsEntry("finding","F1").doesNotContainKeys("proposalId","revision","runId");
            assertThat(session.directiveContext().toString()).contains("F1").doesNotContain("proposalId","revision","reviewGrantRef");
            var edit = new LinkedHashMap<String,Object>(Map.of("status","revised","summary","First revision","evidenceRefs",List.of("e1")));
            var first = service.invoke(new GovernedActionInvocation(meta.getName(),edit,proposalAction(3,scope),
                null,profile,ActionConfirmationState.NOT_CONFIRMED,List.of()));
            assertThat(first.status()).isEqualTo(GovernedActionInvocationStatus.EXECUTED);
            var before = runtime.journal.read(goal.get().authorityReference()).path("proposals").deepCopy();

            edit.put("summary","Corrected finding");
            var ctx = proposalAction(4,scope);
            var stale = service.invoke(new GovernedActionInvocation(meta.getName(),edit,ctx,
                null,profile,ActionConfirmationState.NOT_CONFIRMED,List.of()));
            assertThat(stale.status()).isEqualTo(GovernedActionInvocationStatus.FAILED);
            assertThat(stale.actionResult().getErrorCode()).isEqualTo("WORKER_PROPOSAL_REVISION_CONFLICT");
            assertThat(session.isCorrectableNoncommittedFailure(meta,ctx,stale)).isTrue();
            var hint = session.observation(meta,ctx,stale);
            assertThat(hint).containsEntry("committed",false).doesNotContainKey("expectedRevision");

            var unknown = new GovernedActionInvocationOutcome(GovernedActionInvocationStatus.OUTCOME_UNKNOWN,
                stale.actionResult(),stale.publicFailure());
            assertThat(session.isCorrectableNoncommittedFailure(meta,ctx,unknown)).isFalse();
            assertThat(session.isCorrectableNoncommittedFailure(AIActionMetaData.builder().name("steer").build(),ctx,stale)).isFalse();
            var unscoped = proposalAction(5,"action:status");
            var denied = service.invoke(new GovernedActionInvocation(meta.getName(),edit,unscoped,
                null,profile,ActionConfirmationState.NOT_CONFIRMED,List.of()));
            assertThat(denied.status()).isEqualTo(GovernedActionInvocationStatus.DENIED);
            assertThat(session.isCorrectableNoncommittedFailure(meta,unscoped,denied)).isFalse();
            var authFailure = new GovernedActionInvocationOutcome(GovernedActionInvocationStatus.FAILED,
                handler.handleError(new SecurityException(),unscoped),null);
            assertThat(session.isCorrectableNoncommittedFailure(meta,unscoped,authFailure)).isFalse();
            assertThat(runtime.journal.read(goal.get().authorityReference()).path("proposals")).isEqualTo(before);
            assertThat(session.directiveContext().get("findings").toString()).contains("First revision");
            var corrected = service.invoke(new GovernedActionInvocation(meta.getName(),edit,proposalAction(6,scope),
                null,profile,ActionConfirmationState.NOT_CONFIRMED,List.of()));
            assertThat(corrected.status()).isEqualTo(GovernedActionInvocationStatus.EXECUTED);
            assertThat(corrected.actionResult().getData().toMap()).containsEntry("finding","F1")
                .doesNotContainKey("revision").containsEntry("summary","Corrected finding");
            assertThat(runtime.journal.read(goal.get().authorityReference()).path("proposals").elements()
                .next().path("revision").asInt()).isEqualTo(3);
        }));
    }

    @Test void onlyAnObservedUnambiguousFindingCanBeEdited() {
        withStartedWorker(() -> segment(1,true,AIExecutionStatus.WAITING_EXTERNAL,session -> {
            session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),
                action(1),(id,args) -> reply(args,"accepted",1));
            runtime.event(event(1,"observation"));
            var create = Map.<String,Object>of("status","provisional","summary","Inspect","evidenceRefs",List.of("e1"));
            var edit = new LinkedHashMap<>(create);
            edit.put("status","revised");
            session.directiveContext();
            var handler = new WorkerProposalContributor(bundle).getHandlers().getFirst();
            var refusal = handler.executeAction(edit,proposalAction(2,"action:worker_record_proposal"));
            assertThat(refusal.getErrorCode()).isEqualTo("WORKER_SELECT_FINDING");
            assertThat(refusal.getData().toMap()).containsEntry("committed",false);
            assertThat(session.propose(create,action(3))).containsEntry("finding","F1");
            assertThat(session.propose(create,action(4))).containsEntry("finding","F2");
            session.directiveContext();
            for (String invalid : List.of("","start","F3")) {
                if (!invalid.isEmpty()) edit.put("finding",invalid);
                assertThatThrownBy(() -> session.propose(edit,action(5))).isInstanceOf(WorkerSession.FindingSelectionRequired.class);
            }
            edit.put("finding","F2");
            edit.put("expectedRevision",1);
            assertThatThrownBy(() -> session.propose(edit,action(5))).isInstanceOf(WorkerSession.FindingSelectionRequired.class);
            edit.remove("expectedRevision");
            var receipt = session.propose(edit,action(6));
            assertThat(receipt).containsEntry("finding","F2");
            assertThat(session.propose(edit,action(6))).isEqualTo(receipt);
            var findings = mapper.valueToTree(session.directiveContext().get("findings"));
            assertThat(findings.at("/F1/status").asText()).isEqualTo("provisional");
            assertThat(findings.at("/F2/status").asText()).isEqualTo("revised");
        }));
    }

    private ObjectNode decision(int sequence, String op) {
        var e = event(sequence,"observation");
        e.withObject("/data").put("decisionRequired",true).put("respondingToCommandId",op);
        return e;
    }

    @Test void workerDecisionResumesSameGoalUntilSteeredAndIgnoresOldResponses() {
        withStartedWorker(() -> {
            segment(1,true,AIExecutionStatus.WAITING_EXTERNAL,session ->
                session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),action(1),(id,args) -> {
                    runtime.event(decision(1,id));
                    assertThat(session.directiveContext()).doesNotContainKey("managerDecisionRequired");
                    return reply(args,"accepted",1);
                }));
            segment(2,true,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                var context = session.directiveContext();
                assertThat(context).containsEntry("managerDecisionRequired",true).containsEntry("waitCorrections",0);
                assertThat(context.toString()).contains("steer","evidence-1").doesNotContain("run:step:1");
            });
            runtime.stop();
            runtime = open();
            segment(3,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                assertThat(session.directiveContext()).containsEntry("waitCorrections",1);
                session.execute("steer",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Check details","evidenceRefs",List.of("e1")),
                    action(2),(id,args) -> reply(args,"applied",2));
                assertThat(session.directiveContext()).doesNotContainKey("managerDecisionRequired");
            });
            runtime.event(decision(2,"run:step:1"));
            segment(4,false,AIExecutionStatus.WAITING_EXTERNAL,session ->
                assertThat(session.directiveContext()).doesNotContainKey("managerDecisionRequired"));
            runtime.event(decision(3,"run:step:2"));
            segment(5,true,AIExecutionStatus.WAITING_EXTERNAL,session ->
                assertThat(session.directiveContext()).containsEntry("managerDecisionRequired",true).containsEntry("waitCorrections",0));
        });
    }

    @Test void duplicateWhileWorkerIsBusyCannotConsumeTheNextDecisionEvenAcrossRestart() {
        withStartedWorker(() -> {
            remoteStart(true);
            runtime.event(decision(1,"run:step:1"));
            var params = Map.<String,Object>of("instruction","Check details","evidenceRefs",List.of("e1"));
            segment(2,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                assertThat(session.directiveContext()).containsEntry("managerDecisionRequired",true);
                session.execute("steer",ActionAccessMode.WRITE_ONLY,params,action(2),(id,args) -> reply(args,"applied",2));
                assertThat(session.directiveContext()).containsEntry("awaitingSteerResult",true).containsEntry("steers",1);
                var duplicate = session.execute("steer",ActionAccessMode.WRITE_ONLY,params,action(3),
                    (id,args) -> { throw new AssertionError("duplicate sent to worker"); });
                assertThat(duplicate.getData().toMap()).containsEntry("committed",false);
                assertThat(session.directiveContext()).containsEntry("steers",1);
            });
            runtime.stop();
            runtime = open();
            segment(3,true,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                assertThat(session.directiveContext()).containsEntry("awaitingSteerResult",true);
                runtime.event(decision(2,"run:step:1"));
                assertThat(session.directiveContext()).containsEntry("awaitingSteerResult",true);
                runtime.event(decision(3,"run:step:2"));
                var stale = session.execute("steer",ActionAccessMode.WRITE_ONLY,params,action(4),
                    (id,args) -> { throw new AssertionError("answered an unseen decision"); });
                assertThat(stale.isSuccess()).isFalse();
            });
            segment(4,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                assertThat(session.directiveContext()).containsEntry("managerDecisionRequired",true).containsEntry("steers",1);
                session.execute("steer",ActionAccessMode.WRITE_ONLY,
                    Map.of("instruction","Check the remaining topic","evidenceRefs",List.of("e1")),action(5),
                    (id,args) -> reply(args,"applied",3));
                assertThat(session.directiveContext()).containsEntry("appliedSteers",2);
            });
            assertThat(runtime.journal.read(goal.get().authorityReference()).path("receipts").size()).isEqualTo(3);
        });
    }

    @Test void earlyCompletionFeedbackRespectsEachNewWorkerDecisionEvenWithTheSameBrief() {
        withStartedWorker(() -> {
            remoteStart(true);
            var params = Map.<String,Object>of("instruction","Trace the current topic","evidenceRefs",List.of("e1"));
            runtime.event(decision(1,"run:step:1"));
            for (int step = 2; step <= 3; step++) {
                int current = step;
                segment(current,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                    var context = session.directiveContext();
                    assertThat(context).containsEntry("managerDecisionRequired",true)
                        .containsEntry("appliedSteers",current-2);
                    assertThat(session.validateCompletion(null).detail())
                        .isEqualTo(context.get("instructions")).contains("steer");
                    session.execute("steer",ActionAccessMode.WRITE_ONLY,params,action(current),
                        (id,args) -> reply(args,"applied",current));
                    assertThat(session.directiveContext()).containsEntry("awaitingSteerResult",true)
                        .containsEntry("appliedSteers",current-1);
                    assertThat(session.validateCompletion(null).detail()).contains("WAIT_EXTERNAL");
                });
                if (current == 2) runtime.event(decision(2,"run:step:2"));
            }
        });
    }

    @Test void summaryAloneGetsOneReviewReminderNotAnAutomaticWrite() {
        withStartedWorker(() -> {
            remoteStart(true);
            runtime.event(decision(1,"run:step:1"));
            segment(2,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                session.directiveContext();
                session.execute("steer",ActionAccessMode.WRITE_ONLY,Map.of("instruction","More detail","evidenceRefs",List.of("e1")),
                    action(2),(id,args) -> reply(args,"applied",2));
            });
            runtime.event(event(2,"observation"));
            runtime.event(event(3,"completed"));
            segment(3,false,AIExecutionStatus.SUCCEEDED,session -> {
                session.execute("status",ActionAccessMode.READ,Map.of(),action(3),(id,args) -> reply(args,"completed",2));
                assertThat(session.directiveContext().get("instructions").toString()).contains("worker_record_proposal");
                assertThat(session.validateCompletion(null).detail()).contains("worker_record_proposal");
                assertThat(session.validateCompletion(null)).isNull();
                assertThat(runtime.journal.read(goal.get().authorityReference()).path("proposals").isEmpty()).isTrue();
                session.propose(Map.of("status","provisional","summary","Review the evidence","evidenceRefs",List.of("e1")),action(4));
                assertThat(session.directiveContext()).doesNotContainKey("beforeCompletion");
            });
        });
    }

    @Test void repeatedWaitStopsVisiblyRatherThanLoopingOrSpendingAnotherStart() {
        withStartedWorker(() -> {
            remoteStart(true);
            var request = decision(1,"run:step:1");
            var receipt = runtime.event(request);
            segment(2,true,AIExecutionStatus.WAITING_EXTERNAL,s -> {});
            assertThat(runtime.event(request)).isEqualTo(receipt);
            runtime.event(decision(2,"run:step:1"));
            segment(3,true,AIExecutionStatus.WAITING_EXTERNAL,s -> {});
            segment(4,false,AIExecutionStatus.WAITING_EXTERNAL,s -> {});
            var row = runtime.journal.read(goal.get().authorityReference());
            assertThat(row.path("stop").asText()).isEqualTo("WORKER_DECISION_UNRESOLVED");
            assertThat(row.path("receipts").size()).isEqualTo(1);
            verify(budget,times(1)).recordVerifiedWorkerIngress(owner);
        });
    }

    @Test void decisionCannotOverrideGapsTerminalStateOrUnrelatedCommands() {
        withStartedWorker(() -> {
            remoteStart(true);
            var malformed = decision(1,"run:step:1");
            malformed.withObject("/data").put("decisionRequired","true");
            runtime.event(malformed);
            segment(2,false,AIExecutionStatus.WAITING_EXTERNAL,s ->
                assertThat(s.directiveContext()).doesNotContainKey("managerDecisionRequired"));
            runtime.event(decision(2,"unrelated"));
            segment(3,false,AIExecutionStatus.WAITING_EXTERNAL,s ->
                assertThat(s.directiveContext()).doesNotContainKey("managerDecisionRequired"));
            runtime.event(decision(3,"run:step:1"));
            runtime.event(event(5,"progress"));
            segment(4,false,AIExecutionStatus.WAITING_EXTERNAL,s ->
                assertThat(s.directiveContext()).doesNotContainKey("managerDecisionRequired"));
            runtime.event(event(4,"progress"));
            runtime.event(event(6,"failed"));
            segment(5,false,AIExecutionStatus.FAILED,s ->
                assertThat(s.directiveContext()).doesNotContainKey("managerDecisionRequired"));
        });
    }

    @Test void oneGrantOneAdmissionAndSameJobAcrossRestartSteeringAndRevision() {
        withStartedWorker(() -> {
            segment(1,true,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                session.execute("start",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Inspect snapshot"),action(1),(id,args) -> {
                    assertThat(id).isEqualTo(args.get("commandId"));
                    assertThat(runtime.event(event(1,"observation")).path("disposition").textValue()).isEqualTo("buffered");
                    return reply(args,"accepted",1);
                });
                assertThat(session.externalWaitingAllowed()).isTrue();
            });
            runtime.stop();
            runtime = open();
            segment(2,false,AIExecutionStatus.WAITING_EXTERNAL,session -> {
                assertThat(session.directiveContext().toString()).contains("evidence-1");
                assertThat(session.propose(Map.of("status","provisional","summary","Verify policy","evidenceRefs",List.of("e1")),
                    action(2))).containsEntry("finding","F1");
                assertThat(session.directiveContext().get("findings").toString()).doesNotContain("newEvidence");
                session.execute("steer",ActionAccessMode.WRITE_ONLY,Map.of("instruction","Check policy","evidenceRefs",List.of("e1")),
                    action(3),(id,args) -> {
                        assertThat(args).containsEntry("jobId","job").containsEntry("expectedJobRevision",1);
                        return reply(args,"applied",2);
                    });
            });
            runtime.stop();
            runtime = open();
            runtime.event(event(2,"observation"));
            runtime.event(event(3,"completed"));
            segment(3,false,AIExecutionStatus.SUCCEEDED,session -> {
                assertThat(session.externalWaitingAllowed()).isFalse();
                var closed = session.execute("steer",ActionAccessMode.WRITE_ONLY,Map.of(),action(4),
                    (id,args) -> { throw new AssertionError("post-terminal steering"); });
                assertThat(closed.isSuccess()).isFalse();
                assertThat(closed.getErrorCode()).isEqualTo("WORKER_STEER_CLOSED");
                assertThat(closed.getData().toMap()).containsEntry("committed",false).containsEntry("steeringAllowed",false);
                var steer = AIActionMetaData.builder().name("steer").build();
                var refused = new GovernedActionInvocationOutcome(GovernedActionInvocationStatus.FAILED,closed,null);
                assertThat(session.isCorrectableNoncommittedFailure(steer,action(4),refused)).isTrue();
                assertThat(session.isCorrectableNoncommittedFailure(steer,action(3),refused)).isFalse();
                assertThat(session.isCorrectableNoncommittedFailure(steer,action(4),
                    new GovernedActionInvocationOutcome(GovernedActionInvocationStatus.OUTCOME_UNKNOWN,closed,null))).isFalse();
                assertThat(session.directiveContext().get("beforeCompletion").toString()).contains("Reconcile final coverage via status");
                assertThat(session.validateCompletion(null).detail()).contains("Reconcile final coverage via status");
                session.execute("status",ActionAccessMode.READ,Map.of(),action(5),(id,args) -> reply(args,"completed",2));
                assertThat(session.directiveContext().get("findings").toString()).contains("newEvidence=true");
                assertThat(session.validateCompletion(null).detail()).contains("NOT saved");
                assertThat(session.validateCompletion(null)).isNull();
                assertThat(session.propose(Map.of("status","withdrawn","summary","Policy found","evidenceRefs",List.of("e1")),
                    action(6))).containsEntry("finding","F1");
                assertThat(session.validateCompletion(null)).isNull();
                assertThat(session.directiveContext()).doesNotContainKey("beforeCompletion");
            });
            when(record.status()).thenReturn(ExecutionHandleStatus.SUCCEEDED);
            when(record.terminal()).thenReturn(true);
            runtime.executionUpdated(new ExecutionSnapshot(new ExecutionHandle("run",ExecutionDurability.values()[0],
                ExecutionHandleStatus.SUCCEEDED,deadline,deadline,null),null),goal.get().authorityReference());
            assertThat(runtime.view("run",null).at("/assessment/proposals/0/revision").asInt()).isEqualTo(2);
            var cursor = runtime.view("run","").at("/events/0/cursor").asText();
            assertThat(runtime.view("run",cursor).path("events").size()).isEqualTo(5);
            verify(gateway,times(1)).submitGoal(any());
            verify(budget,times(1)).recordVerifiedWorkerIngress(any());
        });
    }
}
