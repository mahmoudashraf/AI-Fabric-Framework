package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.budget.ProviderUsageRuntimeClient;
import com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService;
import com.ai.fabric.platform.backend.deployment.model.DeploymentReleaseSummary;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSourceArtifactSummary;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentVersionRepository;
import com.ai.fabric.platform.backend.security.PlatformPrincipal;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.tenant.model.PlatformConsumerSummary;
import com.ai.fabric.platform.backend.tenant.service.PlatformCustomerConsumerService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static com.ai.fabric.platform.backend.deployment.service.FleetCoordinator.*;
import static com.ai.fabric.platform.backend.deployment.service.FleetLedger.*;
import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FleetCoordinatorTest {
    @Test void fleetPlacementBindsOnlyTheReviewedPhysicalRelease() throws Exception {
        var m = new ObjectMapper();
        var published = m.createObjectNode().put("connectorPlacement","SEPARATE");
        var r = new DeploymentReleaseEntity();
        r.setId("rel-ok");
        r.setDeploymentVersionId("ver-ok");
        r.setTargetProfileId("target");
        r.setSourceArtifactId("artifact");
        var details = m.createObjectNode().put("connectorPlacement","EMBEDDED");
        r.setProvisioningDetailsJson(details.toString());
        assertThat(FleetPlacement.effective(r,published,m)).isEqualTo(ConnectorPlacement.SEPARATE);
        details.putObject("fleetPlacement").put("campaign","fleet-"+UUID.randomUUID())
            .put("targetId","target").put("releaseId","rel-ok").put("versionId","ver-ok")
            .put("artifactId","artifact").put("evidence","sha256:"+"a".repeat(64));
        r.setProvisioningDetailsJson(details.toString());
        assertThat(FleetPlacement.effective(r,published,m)).isEqualTo(ConnectorPlacement.EMBEDDED);
        assertThat(ConnectorPlacement.from(published)).isEqualTo(ConnectorPlacement.SEPARATE);
        for (var field : List.of("releaseId","targetId","artifactId","versionId","campaign","evidence")) {
            var changed = details.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode)changed.path("fleetPlacement")).put(field,"wrong");
            r.setProvisioningDetailsJson(changed.toString());
            assertThatThrownBy(() -> FleetPlacement.effective(r,published,m)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        }
    }
    private final ObjectMapper mapper = new ObjectMapper();
    private KeyPair keys;
    private final FleetInspection inspection = mock(FleetInspection.class);
    private final DeploymentService deployments = mock(DeploymentService.class);
    private final DeploymentVersionRepository versions = mock(DeploymentVersionRepository.class);
    private final DeploymentTargetMutationService locks = mock(DeploymentTargetMutationService.class);
    private final FleetRollback rollback = mock(FleetRollback.class);
    private final String hex = "1".repeat(64);
    private final String digest = "sha256:"+hex;
    private final Image image = new Image(digest,digest,digest);
    private final String revision = "b".repeat(40);
    private final Selection selection = new Selection("brain","worker","old");
    private JdbcTemplate jdbc;
    private FleetCoordinator service;
    private FleetReleaseTrust trust;
    private FleetLedger ledger;
    private Plan plan;
    private final DeploymentReleaseEntity rel = new DeploymentReleaseEntity();
    private FleetInspection.Snapshot source;
    private final Set<String> checks = Set.of("registry","backup","restore","compatibility","clients","owner",
        "placement","image","entrypoint","framework","authority","connector","storage","peers",
        "drained","idle","exclusive","compatibleSchema","permissions","isolation","readback","journey","savedResult",
        "journeyFailure","isolated","originalWriter");

    DriverManagerDataSource database() {
        return new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
    }

    private void initializeLedger() {
        var db = database();
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V253__brain_fleet_upgrades.sql")).execute(db);
        jdbc = new JdbcTemplate(db);
        trust = new FleetReleaseTrust(mapper, Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        ledger = new FleetLedger(jdbc,trust);
        service = new FleetCoordinator(ledger,inspection,trust,rollback,deployments,versions,locks);
    }

    private void login(PlatformRole role) {
        login("tester",role);
    }

    private void login(String actor, PlatformRole role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new PlatformPrincipal(actor,role,"staff","session"),null,List.of()));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Signed sign(String purpose,Object value) throws Exception {
        String payload=mapper.writeValueAsString(value);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(keys.getPrivate());
        signer.update(("loomai.fleet.v1:"+purpose+"\n"+payload).getBytes(StandardCharsets.UTF_8));
        return new Signed(payload,Base64.getEncoder().encodeToString(signer.sign()));
    }

    @BeforeEach void start() throws Exception {
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        initializeLedger();
        login(PlatformRole.PLATFORM_ADMIN);
        var manifest = new Manifest(1,"staging","0.8.82",digest,revision,revision,"linux/amd64",
            "ai-fabric-runtime","dsa-new",digest,image,image,image,image,List.of("0.8.81"),List.of("EMBEDDED"),
            List.of(),digest,Instant.now().getEpochSecond()+600);
        plan=new Plan(id("op"),sign("release",manifest),List.of(selection));
        var brain=new DeploymentEntity(); brain.setId("brain");
        var before=new DeploymentVersionEntity(); before.setId("v1"); before.setAiFabricFrameworkVersion("0.8.81");
        var after=new DeploymentVersionEntity(); after.setId("v2"); after.setAiFabricFrameworkVersion("0.8.82");
        var old=new DeploymentReleaseEntity(); old.setId("old");old.setTargetProfileId("worker");old.setSourceArtifactId("dsa-old");
        source = new FleetInspection.Snapshot(brain,old,before,after,hex,hex,digest,"EMBEDDED",List.of());
        when(inspection.hash(any())).thenAnswer(call -> DeploymentEvidenceFingerprint.hash(mapper, mapper.valueToTree((Object)call.getArgument(0))));
        when(inspection.inspect(eq("brain"),eq("worker"),eq("old"),any(),eq(true),isNull())).thenReturn(source);
        when(inspection.inspect(eq("brain"),eq("worker"),eq("old"),any(),eq(true),eq("v2"))).thenReturn(source);
        var candidate=mock(DeploymentSourceArtifactSummary.class); when(candidate.id()).thenReturn("dsa-new");
        when(deployments.listCompatibleSourceArtifacts("brain","v2")).thenReturn(List.of(candidate));
        var saved=mock(DeploymentReleaseSummary.class);when(saved.id()).thenReturn("new");
        when(deployments.applyVersion(eq("brain"),eq("v2"),isNull(),eq("worker"),eq("dsa-new"),anyString())).thenReturn(saved);
        rel.setId("new");rel.setSourceArtifactId("dsa-new");rel.setDeploymentVersionId("v2");
        rel.setStatus("APPLIED_VERIFIED");rel.setVerificationStatus("PASSED");
        when(inspection.latest("brain","worker")).thenReturn(rel);
        when(inspection.inspect(eq("brain"),eq("worker"),eq("new"),any(),eq(false),isNull())).thenReturn(
            new FleetInspection.Snapshot(brain,rel,after,after,hex,hex,digest,"EMBEDDED",List.of()));
        when(inspection.verified(any())).thenReturn(true);
    }

    private Signed proof(Report r,String phase,String release,long offset) throws Exception {
        return sign("observation",new Proof(r.run().environment(),"brain","worker",release,r.run().scopeHash(),phase,
            digest,digest,Instant.now().getEpochSecond()+offset,1000,500,10,checks));
    }

    private Command command(Report r,Signed s) {
        return new Command(id("op"),r.run().revision(),r.run().scopeHash(),s);
    }

    private Report step(Report r,Op op,Signed signed) {
        String item=Set.of(Op.DRAIN,Op.RELEASE,Op.APPLY,Op.RECHECK,Op.REINDEX,Op.VERIFY,Op.FAIL,Op.ROLLBACK).contains(op)?r.items().getFirst().id():null;
        return service.move(r.run().id(),item,op,command(r,signed));
    }

    private Report running() {
        return step(step(service.preview(plan),Op.APPROVE,null),Op.START,null);
    }

    @Test void singleApprovalIsAtomicReplayableAndStillRequiresIndependentProof() throws Exception {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var preview = service.preview(plan);
        var run = preview.run();
        var launch = command(preview,null);
        assertThatThrownBy(() -> service.execute(run.id(),new Command(id("op"),1,"wrong",null)))
            .hasMessageContaining("FLEET_STALE_REVIEW");
        assertThatThrownBy(() -> service.execute(run.id(),command(preview,proof(preview,"PREPARE","old",0))))
            .hasMessageContaining("FLEET_COMMAND_REQUIRED");
        tx.executeWithoutResult(status -> {
            service.execute(run.id(),launch);
            status.setRollbackOnly();
        });
        assertThat(service.status(run.id()).run()).isEqualTo(run);
        assertThat(ledger.lock()).isNull();
        var executing = tx.execute(status -> service.execute(run.id(),launch));
        assertThat(executing.run().state()).isEqualTo("RUNNING");
        assertThat(executing.run().approvedBy()).isEqualTo("tester");
        assertThat(executing.evidence()).extracting(Evidence::phase)
            .containsExactly("PLAN","APPROVE","START","EXECUTE");
        assertThat(service.execute(run.id(),launch).run().revision()).isEqualTo(4);
        assertThatThrownBy(() -> service.execute(run.id(),command(preview,null)))
            .hasMessageContaining("FLEET_BUSY_OR_UNAPPROVED");
        assertThatThrownBy(() -> step(executing,Op.DRAIN,null)).isInstanceOf(ResponseStatusException.class);
        assertThat(step(executing,Op.DRAIN,proof(executing,"PREPARE","old",0)).items().getFirst().state())
            .isEqualTo("DRAINING");
        verify(deployments,never()).applyVersion(any(),any(),any(),any(),any(),any());
    }

    void restrictRecoveryRole(JdbcTemplate database) {
        // Only the PostgreSQL suite models staging's separate schema owner.
    }

    @Test void forceStopsOnlyTheConfirmedCanaryAndCannotUseOrdinaryDrainProof() throws Exception {
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var oldImage="sha256:"+"c".repeat(64);
        var old=new FleetInspection.Snapshot(source.brain(),source.current(),source.version(),source.desired(),
            hex,hex,oldImage,"EMBEDDED",List.of());
        when(inspection.inspect(eq("brain"),eq("worker"),eq("old"),any(),eq(true),any())).thenReturn(old);
        var stop=mock(Runnable.class);
        when(inspection.forceStop(old)).thenReturn(stop);
        var start=running();
        var prep=sign("observation",new Proof("staging","brain","worker","old",start.run().scopeHash(),"PREPARE",
            oldImage,digest,Instant.now().getEpochSecond(),1000,500,10,checks));
        var r=step(start,Op.DRAIN,prep);
        var item=r.items().getFirst().id();
        var run=r.run();
        var request=new Force(id("op"),run.revision(),run.scopeHash(),"brain","old","dsa-new",FleetWorkStop.Reason.RECOVERY);
        for (var bad:List.of(
            new Force(id("op"),run.revision(),run.scopeHash(),"other","old","dsa-new",request.reason()),
            new Force(id("op"),run.revision(),run.scopeHash(),"brain","other","dsa-new",request.reason()),
            new Force(id("op"),run.revision(),run.scopeHash(),"brain","old","other",request.reason()),
            new Force(id("op"),run.revision()-1,run.scopeHash(),"brain","old","dsa-new",request.reason()))) {
            assertThatThrownBy(()->service.force(run.id(),item,bad)).isInstanceOf(ResponseStatusException.class);
        }
        assertThatThrownBy(()->service.force(run.id(),item,request)).hasMessageContaining("FLEET_ARTIFACT_INCOMPATIBLE");
        verify(inspection,never()).forceStop(any());
        when(deployments.compatibleFleetCandidate(same(old.brain()),same(old.desired()),eq("dsa-new"))).thenReturn(true);
        tx.executeWithoutResult(status->{service.force(run.id(),item,request);status.setRollbackOnly();});
        verifyNoInteractions(stop);
        var forced=tx.execute(status->service.force(run.id(),item,request));
        assertThat(forced.items().getFirst().state()).isEqualTo("FORCE_STOP");
        assertThat(service.force(run.id(),item,request).run().revision()).isEqualTo(forced.run().revision());
        verify(deployments,never()).listCompatibleSourceArtifacts(anyString(),anyString());
        verify(versions,never()).saveAndFlush(any());
        verify(stop,times(1)).run();
        assertThatThrownBy(()->step(forced,Op.CANCEL,null)).hasMessageContaining("FLEET_RECONCILE_FIRST");
        when(inspection.stopped(any(),any())).thenReturn(old);
        var normal=sign("observation",new Proof("staging","brain","worker","old",run.scopeHash(),"DRAINED",
            oldImage,digest,Instant.now().getEpochSecond(),1000,500,10,checks));
        assertThatThrownBy(()->tx.execute(status->step(forced,Op.APPLY,normal))).hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        ledger.requirePlacement(forced.items().getFirst());
        var reopenChecks=new HashSet<>(checks);
        reopenChecks.addAll(Set.of("originalWriter","clients","readback","isolation"));
        var reopen=sign("observation",new Proof("staging","brain","worker","old",run.scopeHash(),"REOPENED",
            oldImage,digest,Instant.now().getEpochSecond(),1000,500,10,reopenChecks));
        assertThatThrownBy(()->tx.execute(status->step(forced,Op.RELEASE,reopen))).hasMessageContaining("FLEET_POST_STOP_PROOF_REQUIRED");
        ledger.requirePlacement(forced.items().getFirst());
        var evidence=forced.evidence().getLast();
        assertThat(evidence.phase()).isEqualTo("FORCE_RECOVERY");
        var verified=new HashSet<>(checks);
        verified.removeAll(Set.of("drained","idle"));
        verified.addAll(Set.of("oldWriterStopped","admissionsClosed","workAbandoned","noReplay","sameDatabase"));
        var unbound=sign("observation",new Proof("staging","brain","worker","old",run.scopeHash(),"FORCED",
            oldImage,digest,Instant.now().getEpochSecond(),1000,500,10,verified));
        assertThatThrownBy(()->tx.execute(status->step(forced,Op.APPLY,unbound))).hasMessageContaining("FLEET_POST_STOP_PROOF_REQUIRED");
        verified.add("authorization:"+evidence.digest());
        Thread.sleep(1100);
        var proof=sign("observation",new Proof("staging","brain","worker","old",run.scopeHash(),"FORCED",
            oldImage,digest,Instant.now().getEpochSecond(),1000,500,10,verified));
        var saved=mock(DeploymentReleaseSummary.class);
        when(saved.id()).thenReturn("new");
        when(deployments.applyForcedFleetVersion(any(),eq("dsa-new"),anyString())).thenReturn(saved);
        var queued=tx.execute(status->step(forced,Op.APPLY,proof));
        assertThat(queued.items().getFirst().newRelease()).isEqualTo("new");
        verify(deployments,never()).applyVersion(any(),any(),any(),any(),any(),any());
        var version=queued.items().getFirst().desiredVersion();
        assertThat(ledger.forcedDispatch("brain","worker","old","new",version,"dsa-new")).isTrue();
        assertThat(ledger.embeddedDispatch("brain","worker","old","new",version,"dsa-new")).isTrue();
        assertThat(ledger.forcedDispatch("brain","worker","other","new",version,"dsa-new")).isFalse();
        assertThat(ledger.forcedDispatch("brain","worker","old","other",version,"dsa-new")).isFalse();
        assertThatThrownBy(()->ledger.forcedDispatch("brain","worker","old","new",version,"wrong"))
            .hasMessageContaining("FLEET_FORCE_SCOPE_DRIFT");
        assertThatThrownBy(()->step(queued,Op.RECHECK,normal)).hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        tx.executeWithoutResult(status -> {
            var retried=step(queued,Op.RECHECK,proof);
            verify(deployments).recheckStoppedWriter(any(),eq("dsa-new"),anyString());
            assertThatThrownBy(()->step(retried,Op.RECHECK,proof)).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
            status.setRollbackOnly();
        });
        rel.setStatus("FAILED");
        var failed=step(queued,Op.VERIFY,null);
        assertThat(failed.items().getFirst().reason()).isEqualTo("RELEASE_NOT_VERIFIED");
        jdbc.update("update platform_fleet_claim set lease_until=?",java.sql.Timestamp.from(Instant.EPOCH));
        restrictRecoveryRole(jdbc);
        assertThatThrownBy(()->step(failed,Op.RECHECK,proof)).hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        verified.addAll(Set.of("deskReachable","noDispatch","idle"));
        Thread.sleep(1100);
        var desk=sign("observation",new Proof("staging","brain","worker","new",run.scopeHash(),"DESK_RECHECK",
            digest,digest,Instant.now().getEpochSecond(),1000,500,10,verified));
        login("different-operator",PlatformRole.PLATFORM_ADMIN);
        assertThatThrownBy(()->tx.execute(status->step(failed,Op.RECHECK,desk))).hasMessageContaining("FLEET_APPLY_RECEIPT_MISSING");
        assertThat(ledger.embeddedDispatch("brain","worker","old","new",version,"dsa-new")).isFalse();
        login(PlatformRole.PLATFORM_ADMIN);
        var recovered=tx.execute(status->step(failed,Op.RECHECK,desk));
        assertThat(recovered.run().state()).isEqualTo("APPLYING");
        assertThat(ledger.embeddedDispatch("brain","worker","old","new",version,"dsa-new")).isTrue();
        var secondFailure=step(recovered,Op.VERIFY,null);
        assertThatThrownBy(()->step(secondFailure,Op.RECHECK,desk)).hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        Thread.sleep(1100);
        verified.add("environmentReadback");
        var env=sign("observation",new Proof("staging","brain","worker","new",run.scopeHash(),"ENVIRONMENT_RECHECK",
            digest,digest,Instant.now().getEpochSecond(),1000,500,10,verified));
        var resumed=tx.execute(status->step(secondFailure,Op.RECHECK,env));
        assertThat(resumed.run().state()).isEqualTo("APPLYING");
        var last=step(resumed,Op.VERIFY,null);
        assertThatThrownBy(()->step(last,Op.RECHECK,env)).hasMessageContaining("FLEET_RECHECK_NOT_REQUESTED");
        rel.setErrorMessage(DeploymentReleaseExecutionService.INTERRUPTED);
        assertThatThrownBy(()->step(last,Op.RECHECK,env)).hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        Thread.sleep(1100);
        verified.remove("noDispatch");
        verified.addAll(Set.of("noPendingDeploy","bootstrapRemoved"));
        var interrupted=sign("observation",new Proof("staging","brain","worker","new",run.scopeHash(),"STOPPED_REAPPLY",
            digest,digest,Instant.now().getEpochSecond(),1000,500,10,verified));
        assertThat(tx.execute(status->step(last,Op.RECHECK,interrupted)).run().state()).isEqualTo("APPLYING");
    }

    @Test void workStopRequiresPreparedCanaryAndOneExplicitConfirmationWithoutApplying() throws Exception {
        var contexts = mock(DeploymentTargetContextService.class);
        var authority = mock(DeploymentRuntimeAuthorityService.class);
        var runtime = mock(ProviderUsageRuntimeClient.class);
        var stops = new FleetWorkStop(ledger,service,inspection,contexts,authority,runtime,mapper);
        var r = running();
        var item = r.items().getFirst().id();
        var id = r.run().id();
        var stale = new FleetWorkStop.Review(r.run().revision(),r.run().scopeHash());
        assertThatThrownBy(() -> stops.preview(id,item,stale)).hasMessageContaining("FLEET_DRAIN_REQUIRED");
        var drained = step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        var review = new FleetWorkStop.Review(drained.run().revision(),drained.run().scopeHash());
        assertThatThrownBy(() -> stops.preview(id,item,stale)).hasMessageContaining("FLEET_STALE_REVIEW");
        assertThatThrownBy(() -> stops.preview(id,"another",review)).hasMessageContaining("FLEET_DRAIN_REQUIRED");
        login(PlatformRole.CUSTOMER_ADMIN);
        assertThatThrownBy(() -> stops.preview(id,item,review)).hasMessageContaining("FLEET_OPERATOR_REQUIRED");
        verifyNoInteractions(runtime);
        login(PlatformRole.PLATFORM_ADMIN);
        source.version().setBehaviorConfigJson("""
            {"workflowAssistance":{"enabled":true,"entryPoint":"BUSINESS_CHAT","contentHash":"hash",
            "profiles":[{"id":"review","execution":"EXTERNAL"}]}}
            """);
        when(contexts.resolveOwnedRead("brain","worker","old",null,null)).thenReturn(
            new DeploymentTargetContextService.Context(source.brain(),null,source.current(),source.version(),"https://runtime",null));
        var operation = UUID.randomUUID().toString();
        when(runtime.workerUpgrade(eq("https://runtime"),anyBoolean(),any(),any())).thenAnswer(call -> {
            var body = mapper.readTree((byte[])call.getArgument(2));
            var result = mapper.createObjectNode().put("operationId",operation).put("releaseId","old");
            result.set("scope",body.required("scope"));
            if ((boolean)call.getArgument(1)) {
                assertThat(body.path("reason").asText()).isEqualTo("RECOVERY");
                return result.put("cancellations",1).put("expiredDeliveries",0);
            }
            result.put("draining",true).put("expiresAt",System.currentTimeMillis()+120000)
                .putArray("work").addObject().put("reference",hex).put("route","CHAT").put("action","REQUEST_CANCEL");
            return result;
        });
        var preview = stops.preview(id,item,review);
        login("other",PlatformRole.PLATFORM_ADMIN);
        assertThat(stops.preview(id,item,review).scope()).isNotEqualTo(preview.scope());
        login(PlatformRole.PLATFORM_ADMIN);
        var wrong = new FleetWorkStop.Confirmation(review,operation,"another",FleetWorkStop.Reason.RECOVERY);
        assertThatThrownBy(() -> stops.confirm(id,item,wrong)).hasMessageContaining("FLEET_STOP_CONFIRMATION_REQUIRED");
        var request = new FleetWorkStop.Confirmation(review,operation,"brain",FleetWorkStop.Reason.RECOVERY);
        var accepted = stops.confirm(id,item,request);
        assertThat(accepted.items().getFirst().state()).isEqualTo("DRAINING");
        assertThat(accepted.evidence().getLast().phase()).isEqualTo("STOP_WORK_RECOVERY");
        assertThat(stops.confirm(id,item,request).run().revision()).isEqualTo(accepted.run().revision());
        verify(runtime,times(1)).workerUpgrade(anyString(),eq(true),any(),any());
        verify(deployments,never()).applyVersion(any(),any(),any(),any(),any(),any());
        assertThatThrownBy(() -> step(accepted,Op.APPLY,proof(accepted,"PREPARE","old",0)))
            .hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        assertThatThrownBy(() -> step(accepted,Op.APPLY,proof(accepted,"DRAINED","old",-60)))
            .hasMessageContaining("FLEET_POST_STOP_PROOF_REQUIRED");
        assertThatThrownBy(() -> step(accepted,Op.RELEASE,proof(accepted,"REOPENED","old",-60)))
            .hasMessageContaining("FLEET_POST_STOP_PROOF_REQUIRED");
    }

    private Command handoff(Report r, String owner, String release, int skew) throws Exception {
        var op = id("op");
        var item = r.items().getFirst();
        var run = r.run();
        var review = new FleetConsumerHandoff.Review(run.scopeHash(), item.id(), owner, "tenant", "consumer",
            item.sourceRelease(), release, 8, run.revision(), op, Instant.now().getEpochSecond()+skew);
        return new Command(op, run.revision(), run.scopeHash(), sign("consumer", review));
    }

    @Test void onlyReviewedBindingCanUseItsOwnClaimAndOrdinaryMutationsStillWait() throws Exception {
        var consumers = mock(PlatformCustomerConsumerService.class);
        var handler = new FleetConsumerHandoff(ledger, inspection, trust, consumers);
        var started = running();
        var drain = step(started,Op.DRAIN,proof(started,"PREPARE","old",0));
        var queued = step(drain,Op.APPLY,proof(drain,"DRAINED","old",0));
        assertThat(ledger.embeddedDispatch("brain","worker","old","new","v2","dsa-new")).isTrue();
        assertThat(ledger.embeddedDispatch("brain","other","old","new","v2","dsa-new")).isFalse();
        assertThat(ledger.embeddedDispatch("brain","worker","old","unclaimed","v2","dsa-new")).isFalse();
        assertThatThrownBy(()->ledger.embeddedDispatch("brain","worker","stale","new","v2","dsa-new"))
            .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        assertThatThrownBy(()->ledger.embeddedDispatch("brain","worker","old","new","v2","wrong"))
            .hasMessageContaining("FLEET_PLACEMENT_DRIFT");
        var run = queued.run().id();
        var item = queued.items().getFirst().id();
        source.brain().setCustomerId("customer");
        source.brain().setTenantId("tenant");
        var repo = mock(DeploymentRepository.class);
        var history = mock(com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository.class);
        var guard = new DeploymentTargetMutationService(repo, history, null);
        org.springframework.test.util.ReflectionTestUtils.setField(guard, "jdbc", jdbc);
        when(repo.findByIdForUpdate("brain")).thenReturn(Optional.of(source.brain()));
        var cmd = handoff(queued, "customer","new",0);
        for (var bad : List.of(handoff(queued,"foreign","new",0), handoff(queued,"customer","wrong",0),
                handoff(queued,"customer","new",-310), command(queued,proof(queued,"VERIFIED","new",0)),
                new Command(id("op"),cmd.revision(),cmd.scopeHash(),cmd.observation()))) {
            assertThatThrownBy(() -> handler.bind(run,item,bad)).isInstanceOf(ResponseStatusException.class);
        }
        verifyNoInteractions(consumers);
        when(consumers.updateFleetBinding(any())).thenAnswer(invocation -> {
            FleetConsumerHandoff.Permit permit = invocation.getArgument(0);
            assertThat(permit.source()).isEqualTo("old");
            assertThat(permit.destination()).isEqualTo("new");
            assertThat(permit.revision()).isEqualTo(8);
            guard.requireClaimedBinding(permit);
            var result = mock(PlatformConsumerSummary.class);
            when(result.boundReleaseId()).thenReturn("new");
            when(result.boundDeploymentId()).thenReturn("brain");
            when(result.boundTargetProfileId()).thenReturn("worker");
            when(result.consumerId()).thenReturn("consumer");
            when(result.bindingRevision()).thenReturn(9L);
            return result;
        });
        jdbc.update("update platform_fleet_claim set release_id='wrong'");
        assertThatThrownBy(() -> handler.bind(run,item,cmd)).hasMessageContaining("CLAIM_DRIFT");
        jdbc.update("update platform_fleet_claim set release_id='new'");
        clearInvocations(consumers);
        var bound = handler.bind(run,item,cmd);
        assertThat(bound.evidence().getLast().phase()).isEqualTo("BIND");
        assertThat(handler.bind(run,item,cmd).run().revision()).isEqualTo(bound.run().revision());
        verify(consumers, times(1)).updateFleetBinding(any());
        assertThatThrownBy(() -> guard.requireAvailableForMutation("brain","worker"))
            .hasMessageContaining("FLEET_RELEASE_PENDING_RECONCILIATION");
        assertThat(step(bound,Op.VERIFY,proof(bound,"VERIFIED","new",0)).run().state()).isEqualTo("VERIFIED");
        guard.requireAvailableForMutation("brain","worker");
    }

    private Signed documentProof(Report run,String phase,String release) throws Exception {
        var extra=new java.util.HashSet<>(checks);
        extra.addAll(List.of("privateIndex","emptyIndex","documentSelection","rollbackSelection",
            "indexBackup","readOnlyReader","reindexed","readOnlyMount","noDispatch"));
        return sign("observation",new Proof(run.run().environment(),"brain","worker",release,run.run().scopeHash(),phase,
            digest,digest,Instant.now().getEpochSecond(),1000,500,10,extra));
    }

    @Test void explicitIndexingKeepsTheClaimUntilVerifiedAndNeverReplaysACommittedBatch() throws Exception {
        var manifest = new Manifest(1,"production","0.8.82",digest,revision,revision,"linux/amd64",
            "ai-fabric-runtime","dsa-new",digest,image,image,image,image,List.of("0.8.67"),List.of("SEPARATE"),
            List.of(),digest,Instant.now().getEpochSecond()+600);
        plan = new Plan(id("op"),sign("release",manifest),List.of(selection));
        when(deployments.isRecoveryDestination("worker")).thenReturn(true);
        when(inspection.needsDocumentProof("brain","worker")).thenReturn(true);
        var saved=mock(DeploymentReleaseSummary.class);when(saved.id()).thenReturn("new");
        when(deployments.applyRecoveredFleetVersion(any(),eq("dsa-new"),anyString())).thenReturn(saved);
        var run=running();
        var drain=step(run,Op.DRAIN,documentProof(run,"PREPARE","old"));
        var sent=step(drain,Op.APPLY,documentProof(run,"DRAINED","old"));
        assertThatThrownBy(() -> step(sent,Op.REINDEX,documentProof(sent,"REINDEX","new")))
            .hasMessageContaining("NOT_REQUESTED");
        rel.setStatus("PRE_APPLY_BLOCKED");rel.setVerificationStatus("FAILED");
        when(inspection.canRecheck(rel)).thenReturn(true);
        var blocked=step(sent,Op.VERIFY,null);
        assertThat(blocked.items().getFirst().reason()).isEqualTo("INDEX_CHECK_REQUIRED");
        assertThatThrownBy(() -> step(blocked,Op.RECHECK,documentProof(blocked,"DRAINED","old")))
            .hasMessageContaining("FRESH_PROOF");
        var retry=command(blocked,documentProof(blocked,"INDEX_RECHECK","new"));
        var id=blocked.items().getFirst().id();
        var queued=service.move(blocked.run().id(),id,Op.RECHECK,retry);
        assertThat(service.move(blocked.run().id(),id,Op.RECHECK,retry)).isEqualTo(queued);
        verify(inspection,times(1)).recheck(any(),eq(rel),anyString());
        verify(deployments,times(1)).applyRecoveredFleetVersion(any(),anyString(),anyString());
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim",Integer.class)).isEqualTo(1);
        rel.setStatus("FAILED");rel.setVerificationStatus("SKIPPED");
        var mount=step(queued,Op.VERIFY,null);
        assertThat(mount.items().getFirst().reason()).isEqualTo("MOUNT_CHECK_REQUIRED");
        assertThatThrownBy(() -> step(mount,Op.RECHECK,documentProof(mount,"INDEX_RECHECK","new")))
            .hasMessageContaining("FRESH_PROOF");
        var retried=step(mount,Op.RECHECK,documentProof(mount,"MOUNT_RECHECK","new"));
        verify(inspection,times(2)).recheck(any(),eq(rel),anyString());
        rel.setStatus("APPLIED_VERIFICATION_FAILED");rel.setVerificationStatus("FAILED");
        when(inspection.missingIndexOnly(rel)).thenReturn(true);
        var waiting=step(retried,Op.VERIFY,null);
        assertThat(waiting.items().getFirst().reason()).isEqualTo("REINDEX_REQUIRED");
        assertThatThrownBy(() -> step(waiting,Op.REINDEX,proof(waiting,"REINDEX","new",0)))
            .hasMessageContaining("FRESH_PROOF");
        assertThatThrownBy(() -> step(waiting,Op.REINDEX,documentProof(waiting,"REINDEX","old")))
            .hasMessageContaining("FRESH_PROOF");
        verify(inspection,never()).reindex(any(),any());
        when(inspection.reindex(any(),eq(rel))).thenReturn("REINDEX_3_OF_14","DOCUMENTS_INDEXED");
        var cmd=command(waiting,documentProof(waiting,"REINDEX","new"));
        var item=waiting.items().getFirst().id();
        var part=service.move(run.run().id(),item,Op.REINDEX,cmd);
        assertThat(part.items().getFirst().reason()).isEqualTo("REINDEX_3_OF_14");
        assertThat(service.move(run.run().id(),item,Op.REINDEX,cmd)).isEqualTo(part);
        verify(inspection,times(1)).reindex(any(),eq(rel));
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim",Integer.class)).isEqualTo(1);
        var done=step(part,Op.REINDEX,documentProof(part,"REINDEX","new"));
        assertThatThrownBy(() -> step(done,Op.REINDEX,documentProof(done,"REINDEX","new")))
            .hasMessageContaining("NOT_REQUESTED");
        rel.setStatus("APPLIED_VERIFIED");rel.setVerificationStatus("PASSED");
        assertThat(step(done,Op.VERIFY,documentProof(done,"VERIFIED","new")).run().state()).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim",Integer.class)).isZero();
    }

    @Test void onlyTheApprovedRecoveredCanaryCanDispatchAndRevert() throws Exception {
        var manifest = new Manifest(1,"production","0.8.82",digest,revision,revision,"linux/amd64",
            "ai-fabric-runtime","dsa-new",digest,image,image,image,image,List.of("0.8.81"),List.of("EMBEDDED"),
            List.of(),digest,Instant.now().getEpochSecond()+600);
        plan = new Plan(id("op"),sign("release",manifest),List.of(selection));
        when(deployments.isRecoveryDestination("worker")).thenReturn(true);
        var started=running();
        var item=started.items().getFirst().id();
        assertThatThrownBy(() -> ledger.connectionFramework("brain","worker","v1","v2"))
            .hasMessageContaining("CONNECTION_SCOPE");
        assertThatThrownBy(() -> ledger.handover("brain","worker","v2","dsa-new",item,null,false))
            .hasMessageContaining("NOT_READY");
        var drain=step(started,Op.DRAIN,proof(started,"PREPARE","old",0));
        var saved=mock(DeploymentReleaseSummary.class);when(saved.id()).thenReturn("new");
        when(deployments.applyRecoveredFleetVersion(any(),eq("dsa-new"),anyString())).thenReturn(saved);
        assertThat(ledger.handover("brain","worker","v2","dsa-new",item,null,false).item().id()).isEqualTo(item);
        assertThat(ledger.connectionFramework("brain","worker","v1","v2")).isEqualTo("0.8.82");
        assertThatThrownBy(() -> ledger.connectionFramework("brain","other","v1","v2")).hasMessageContaining("CONNECTION_SCOPE");
        assertThatThrownBy(() -> ledger.connectionFramework("brain","worker","other","v2")).hasMessageContaining("CONNECTION_SCOPE");
        var sent=step(drain,Op.APPLY,proof(drain,"DRAINED","old",0));
        assertThat(ledger.connectionFramework("brain","worker","v1","v2")).isEqualTo("0.8.82");
        verify(deployments,never()).applyVersion(any(),any(),any(),any(),any(),any());
        assertThat(ledger.handover("brain","worker","v2","dsa-new",null,"new",false).item().id()).isEqualTo(item);
        assertThatThrownBy(() -> ledger.handover("other","worker","v2","dsa-new",null,"new",false))
            .hasMessageContaining("SCOPE_MISSING");
        assertThatThrownBy(() -> ledger.handover("brain","worker","v2","dsa-old",null,"new",false))
            .hasMessageContaining("SCOPE_DRIFT");
        assertThatThrownBy(() -> ledger.handover("brain","worker","v1","dsa-old",null,"new",true))
            .hasMessageContaining("DISPATCH_MISSING");
        var failed=step(sent,Op.FAIL,proof(sent,"FAILED","new",0));
        assertThatThrownBy(() -> ledger.connectionFramework("brain","worker","v1","v2")).hasMessageContaining("CONNECTION_SCOPE");
        var original=mock(FleetRollback.Predecessor.class);
        when(rollback.predecessor(any())).thenReturn(original);
        var previous=mock(DeploymentSourceArtifactSummary.class); when(previous.id()).thenReturn("dsa-old");
        when(deployments.listCompatibleSourceArtifacts("brain","v1")).thenReturn(List.of(previous));
        var restored=mock(DeploymentReleaseSummary.class); when(restored.id()).thenReturn("replacement");
        when(deployments.restoreFleetVersion(eq(original),anyString())).thenReturn(restored);
        assertThat(ledger.handover("brain","worker","v1","dsa-old",item,null,true).rollback()).isTrue();
        step(failed,Op.ROLLBACK,proof(failed,"ROLLBACK","new",0));
        assertThatThrownBy(() -> ledger.handover("brain","worker","v2","dsa-new",null,"new",false))
            .hasMessageContaining("SCOPE_MISSING");
        assertThat(ledger.handover("brain","worker","v1","dsa-old",null,"replacement",true).rollback()).isTrue();
    }

    @Test void acceptsOnlySignedInAdministratorsAndUntamperedManifest() {
        for (var role:PlatformRole.values()) {
            if (role==PlatformRole.PLATFORM_ADMIN) continue;
            login(role);
            assertThatThrownBy(() -> service.preview(plan)).isInstanceOf(ResponseStatusException.class);
        }
        login(PlatformRole.PLATFORM_ADMIN);
        assertThatThrownBy(() -> trust.release(new Signed(plan.release().payload()+" ",plan.release().signature())))
            .hasMessageContaining("UNTRUSTED");
        assertThatThrownBy(() -> service.preview(new Plan(id("op"),plan.release(),List.of(selection,selection))))
            .hasMessageContaining("DISTINCT");
        verifyNoInteractions(deployments);
    }

    @Test void previewCannotWriteOrConsumeAStaleDecision() {
        var r=service.preview(plan);
        assertThat(r.items().getFirst().desiredVersion()).isEqualTo("v2");
        assertThat(service.preview(plan).run()).isEqualTo(r.run());
        assertThatThrownBy(() -> service.preview(new Plan(plan.operationKey(),plan.release(),List.of(new Selection("x","y","z")))))
            .hasMessageContaining("OPERATION_KEY_REUSED");
        step(r,Op.APPROVE,null);
        assertThatThrownBy(() -> step(r,Op.APPROVE,null)).hasMessageContaining("STALE_REVIEW");
        verifyNoInteractions(deployments,versions);
    }

    @Test void staleOrCrossPurposeEvidenceCannotDispatch() throws Exception {
        var r=running();
        assertThatThrownBy(() -> step(r,Op.DRAIN,proof(r,"PREPARE","old",-301))).hasMessageContaining("FRESH_PROOF");
        assertThatThrownBy(() -> step(r,Op.DRAIN,proof(r,"PREPARE","another",0))).hasMessageContaining("FRESH_PROOF");
        assertThatThrownBy(() -> step(r,Op.DRAIN,proof(r,"DRAINED","old",0))).hasMessageContaining("FRESH_PROOF");
        assertThatThrownBy(() -> step(r,Op.APPLY,null)).hasMessageContaining("DRAIN_REQUIRED");
        var paused=step(r,Op.PAUSE,null);
        assertThatThrownBy(() -> step(paused,Op.DRAIN,proof(r,"PREPARE","old",0))).hasMessageContaining("NOT_READY");
        assertThat(step(paused,Op.CANCEL,null).run().state()).isEqualTo("CANCELLED");
        verifyNoInteractions(deployments);
    }

    @Test void ordinaryProofCannotDrainOrReplaceARecoveredDocumentRuntime() throws Exception {
        var run=running();
        when(inspection.needsDocumentProof("brain","worker")).thenReturn(true);
        assertThatThrownBy(() -> step(run,Op.DRAIN,proof(run,"PREPARE","old",0)))
            .hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        var extended=new java.util.HashSet<>(checks);
        extended.addAll(Set.of("documentSelection","rollbackSelection","indexBackup"));
        var prepare=sign("observation",new Proof(run.run().environment(),"brain","worker","old",run.run().scopeHash(),
            "PREPARE",digest,digest,Instant.now().getEpochSecond(),1000,500,10,extended));
        var drained=step(run,Op.DRAIN,prepare);
        assertThatThrownBy(() -> step(drained,Op.APPLY,proof(drained,"DRAINED","old",0)))
            .hasMessageContaining("FLEET_FRESH_PROOF_REQUIRED");
        assertThat(step(drained,Op.RELEASE,proof(drained,"REOPENED","old",0)).run().state()).isEqualTo("CANCELLED");
        verifyNoInteractions(deployments,versions);
    }

    @Test void reservationStopsPlanningAndDrainButNotSignedReleaseOfOriginalWriter() throws Exception {
        when(inspection.recoveryReserved("brain","worker","old")).thenReturn(true);
        assertThatThrownBy(() -> service.preview(plan)).hasMessageContaining("RECOVERY_RESERVED");
        assertThat(ledger.list(null)).isEmpty();
        when(inspection.recoveryReserved("brain","worker","old")).thenReturn(false);
        var r = running();
        when(inspection.recoveryReserved("brain","worker","old")).thenReturn(true);
        assertThatThrownBy(() -> step(r,Op.DRAIN,proof(r,"PREPARE","old",0))).hasMessageContaining("RECOVERY_RESERVED");
        when(inspection.recoveryReserved("brain","worker","old")).thenReturn(false);
        var drain = step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        when(inspection.recoveryReserved("brain","worker","old")).thenReturn(true);
        assertThatThrownBy(() -> step(drain,Op.APPLY,proof(drain,"DRAINED","old",0))).hasMessageContaining("RECOVERY_RESERVED");
        assertThat(step(drain,Op.RELEASE,proof(r,"REOPENED","old",0)).run().state()).isEqualTo("CANCELLED");
        verifyNoInteractions(deployments,versions);
    }

    @Test void customerSeesOnlyTheExactTargetsLatestAttemptAndApprovedUpgrade() {
        jdbc.execute("""
            create table platform_deployment_versions (
                deployment_id varchar(64), id varchar(64), ai_fabric_framework_version varchar(64))
            """);
        jdbc.execute("""
            create table platform_deployment_releases (
                deployment_id varchar(64), target_profile_id varchar(64), id varchar(64),
                deployment_version_id varchar(64), status varchar(64), verification_status varchar(64), created_at int)
            """);
        jdbc.update("""
            insert into platform_deployment_versions values ('brain','v1','0.8.81'),('brain','v0','0.8.75')
            """);
        jdbc.update("""
            insert into platform_deployment_releases values
              ('brain','worker','old','v1','APPLIED_VERIFIED','PASSED',1),
              ('brain','elsewhere','earlier','v0','APPLIED_VERIFIED','PASSED',1),
              ('other','foreign','outside','v1','APPLIED_VERIFIED','PASSED',1)
            """);
        var deployments = mock(DeploymentRepository.class);
        var access = mock(DeploymentAccessService.class);
        var inventory = new FleetInventory(jdbc,mapper,deployments,access,inspection);
        var brain = source.brain();
        brain.setActiveVersionId("v1");
        when(deployments.findById("brain")).thenReturn(Optional.of(brain));
        when(access.requireDeploymentAccess(brain)).thenReturn(brain);
        var preview = service.preview(plan);
        assertThat(inventory.customer("brain","worker").proposedFramework()).isNull();
        step(preview,Op.APPROVE,null);
        assertThat(inventory.customer("brain","worker"))
            .isEqualTo(new FleetInventory.CustomerView("brain","0.8.81","0.8.82","PREFLIGHT"));
        assertThat(inventory.customer("brain",null)).isEqualTo(inventory.customer("brain","worker"));
        assertThat(inventory.customer("brain","elsewhere"))
            .isEqualTo(new FleetInventory.CustomerView("brain","0.8.75",null,null));
        assertThat(inventory.customer("brain","foreign"))
            .isEqualTo(new FleetInventory.CustomerView("brain",null,null,null));
        jdbc.update("insert into platform_deployment_releases values ('brain','elsewhere','tie','v1','APPLIED_VERIFIED','PASSED',1)");
        assertThat(inventory.customer("brain","elsewhere"))
            .isEqualTo(new FleetInventory.CustomerView("brain",null,null,null));
        assertThatThrownBy(() -> inventory.customer("brain"," ")).hasMessageContaining("TARGET_REQUIRED");
        jdbc.update("insert into platform_deployment_releases values ('brain','worker','later','v1','FAILED','FAILED',2)");
        assertThat(inventory.customer("brain","worker"))
            .isEqualTo(new FleetInventory.CustomerView("brain",null,null,null));
        when(access.requireDeploymentAccess(brain)).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> inventory.customer("brain","elsewhere")).isInstanceOf(ResponseStatusException.class);
    }

    @Test void inventoryReportsAnEmbeddedReplacementOnlyAfterVerification() throws Exception {
        jdbc.execute("""
            create table platform_deployments as select 'brain' id,'Demo' name,'cust' customer_id,'tenant' tenant_id,
                'stage' environment_name,cast(null as timestamp) archived_at,'v2' active_version_id,
                cast(null as varchar) deletion_status,'ACTIVE' status
            """);
        jdbc.execute("""
            create table platform_deployment_releases as select 'brain' deployment_id,'worker' target_profile_id,
                'new' id,'v2' deployment_version_id,'dsa-new' source_artifact_id,'APPLIED_VERIFIED' status,
                'PASSED' verification_status,current_timestamp updated_at,current_timestamp created_at
            """);
        jdbc.execute("""
            create table platform_deployment_versions as select 'brain' deployment_id,'v2' id,
                '0.8.82' ai_fabric_framework_version
            """);
        jdbc.execute("create table deployment_target_profiles as select 'worker' id,'stage' environment_name,true active");
        jdbc.execute("""
            create table deployment_source_artifacts as select 'dsa-new' id,'ai-fabric-runtime' service_name,'sha' image_digest
            """);
        jdbc.execute("create table deployment_provider_resource_handles(release_id varchar,resource_kind varchar,status varchar)");
        jdbc.update("""
            insert into deployment_provider_resource_handles values
                ('old','RETAINED_CONNECTOR','STOPPED'),('new','APPLICATION','ACTIVE')
            """);
        var inventory = new FleetInventory(jdbc,mapper,mock(DeploymentRepository.class),mock(DeploymentAccessService.class),inspection);
        var start = running();
        var drained = step(start,Op.DRAIN,proof(start,"PREPARE","old",0));
        var sent = step(drained,Op.APPLY,proof(drained,"DRAINED","old",0));
        assertThat(inventory.list().getFirst().connector()).isNull();
        rel.setStatus("APPLIED_VERIFIED");
        step(sent,Op.VERIFY,proof(sent,"VERIFIED","new",0));
        assertThat(inventory.list().getFirst().connector()).isEqualTo("EMBEDDED");
        jdbc.update("update deployment_provider_resource_handles set status='STOPPED' where resource_kind='APPLICATION'");
        assertThat(inventory.list().getFirst().connector()).isNull();
        jdbc.update("insert into deployment_provider_resource_handles values ('new','CONNECTOR_APPLICATION','ACTIVE')");
        assertThat(inventory.list().getFirst().connector()).isEqualTo("SEPARATE");
    }

    @Test void lostReplyRestartAndBusyCanaryDoNotDuplicateAWrite() throws Exception {
        var r=running();
        var drain=step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        var send=command(drain,proof(r,"DRAINED","old",0));
        var item=r.items().getFirst().id();
        service.move(r.run().id(),item,Op.APPLY,send);
        var restarted=new FleetCoordinator(ledger,inspection,trust,rollback,deployments,versions,locks);
        var queued=restarted.move(r.run().id(),item,Op.APPLY,send);
        assertThat(queued.run().state()).isEqualTo("APPLYING");
        assertThatThrownBy(() -> step(queued,Op.CANCEL,null)).hasMessageContaining("RECONCILE");
        rel.setStatus("PROVISIONING");
        var pending=step(queued,Op.VERIFY,null);
        assertThat(pending.run().state()).isEqualTo("VERIFYING");
        rel.setStatus("APPLIED_VERIFIED");
        assertThatThrownBy(() -> step(pending,Op.VERIFY,null)).hasMessageContaining("SIGNATURE_REQUIRED");
        var complete=step(pending,Op.VERIFY,proof(pending,"VERIFIED","new",0));
        assertThat(complete.run().state()).isEqualTo("VERIFIED");
        assertThat(complete.evidence()).hasSize(7);
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim",Integer.class)).isZero();
        verify(deployments,times(1)).applyVersion(eq("brain"),eq("v2"),isNull(),eq("worker"),eq("dsa-new"),anyString());
    }

    @Test void simultaneousOperatorsCannotBothDispatchTheSameCanary() throws Exception {
        var initial=running();
        var drain=step(initial,Op.DRAIN,proof(initial,"PREPARE","old",0));
        var evidence=proof(drain,"DRAINED","old",0);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var barrier=new CyclicBarrier(2);
        var outcomes=new ArrayList<String>();
        try (var pool=Executors.newFixedThreadPool(2)) {
            var results=new ArrayList<Future<String>>();
            for (String actor : List.of("first","second")) {
                results.add(pool.submit(() -> {
                    login(actor,PlatformRole.PLATFORM_ADMIN);
                    try {
                        barrier.await(10,TimeUnit.SECONDS);
                        return tx.execute(ignored -> step(drain,Op.APPLY,evidence).run().state());
                    } catch (ResponseStatusException refused) {
                        return refused.getReason();
                    } finally {
                        clear();
                    }
                }));
            }
            for (var result:results) outcomes.add(result.get(20,TimeUnit.SECONDS));
        }
        assertThat(outcomes).containsExactlyInAnyOrder("APPLYING","FLEET_STALE_REVIEW");
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_evidence where phase='APPLY'",Integer.class)).isOne();
        verify(deployments).applyVersion(eq("brain"),eq("v2"),isNull(),eq("worker"),eq("dsa-new"),anyString());
    }

    @Test void secondBrainCannotBeDrainedBeforeOrAfterAFailedCanary() throws Exception {
        var other = new DeploymentEntity();
        other.setId("second");
        var second = new FleetInspection.Snapshot(other,source.current(),source.version(),source.desired(),
            hex,hex,digest,"EMBEDDED",List.of());
        when(inspection.inspect(eq("second"),eq("worker"),eq("old"),any(),eq(true),nullable(String.class)))
            .thenReturn(second);
        plan = new Plan(id("op"),plan.release(),List.of(selection,new Selection("second","worker","old")));
        var first = running();
        var secondId = first.items().getLast().id();
        assertThatThrownBy(() -> service.move(first.run().id(),secondId,Op.DRAIN,command(first,null)))
            .hasMessageContaining("CANARY_ORDER");
        var drain = step(first,Op.DRAIN,proof(first,"PREPARE","old",0));
        var sent = step(drain,Op.APPLY,proof(first,"DRAINED","old",0));
        rel.setStatus("FAILED");
        var failed = step(sent,Op.VERIFY,null);
        assertThatThrownBy(() -> service.move(failed.run().id(),secondId,Op.DRAIN,command(failed,null)))
            .hasMessageContaining("CANARY_ORDER");
        assertThat(failed.items()).extracting(Item::state).containsExactly("FAILED","PREFLIGHT");
        assertThat(failed.items().getLast().newRelease()).isNull();
        verify(deployments,never()).applyVersion(eq("second"),any(),any(),any(),any(),any());
    }

    @Test void noAutomaticNextWaveOrRollbackOnCanaryFailure() throws Exception {
        var r=running();
        var d=step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        var applied=step(d,Op.APPLY,proof(r,"DRAINED","old",0));
        rel.setStatus("FAILED");
        var failure=step(applied,Op.VERIFY,null);
        assertThat(failure.run().state()).isEqualTo("FAILED");
        assertThatThrownBy(() -> step(failure,Op.ROLLBACK,proof(failure,"VERIFIED","new",0))).hasMessageContaining("FRESH_PROOF");
        assertThat(jdbc.queryForObject("select count(*) from platform_fleet_claim",Integer.class)).isOne();
        verifyNoInteractions(rollback);
    }

    private com.fasterxml.jackson.databind.node.ObjectNode manifest(String version,String permission) {
        var config=mapper.createObjectNode().put("aiFabricFrameworkVersion",version);
        var receipt=config.putObject("compositionProvenance").put("aiFabricFrameworkVersion",version);
        receipt.putObject("sectionHashes").put("security",permission);
        var digest=DeploymentEvidenceFingerprint.hash(mapper,receipt);
        receipt.put("compositionHash",digest);
        return config.put("compositionHash",digest);
    }

    @Test void onlyFrameworkMetadataIsNormalizedAfterVerifyingBothHashes() {
        var old=manifest("0.8.74","read");
        var next=manifest("0.8.82","read");
        var write=manifest("0.8.82","write");
        for (var config:List.of(old,next,write)) {
            FleetInspection.normalizeComposition(mapper,config);
            config.remove("aiFabricFrameworkVersion");
        }
        assertThat(FleetInspection.diff(old,next)).isEmpty();
        assertThat(FleetInspection.diff(old,write)).containsExactly("compositionProvenance");
        var stale=manifest("0.8.82","read");
        stale.withObject("/compositionProvenance/sectionHashes").put("security","write");
        assertThatThrownBy(() -> FleetInspection.normalizeComposition(mapper,stale))
            .hasMessageContaining("COMPOSITION_DRIFT");
        var altered=manifest("0.8.82","read").put("compositionHash",hex);
        assertThatThrownBy(() -> FleetInspection.normalizeComposition(mapper,altered))
            .hasMessageContaining("COMPOSITION_DRIFT");
    }

    @Test void cannotSubstituteVersionAfterPreview() {
        var r=service.preview(plan);
        source.desired().setId("different");
        assertThatThrownBy(() -> step(r,Op.APPROVE,null)).hasMessageContaining("VERSION_DRIFT");
        verifyNoInteractions(deployments,versions);
    }

    @Test void semanticDiffDoesNotIgnoreRemovedOrNewCapabilities() {
        var a=mapper.createObjectNode().put("actionsConfig","read").put("securityConfig","restricted");
        var b=mapper.createObjectNode().put("actionsConfig","write").put("providerConfig","new");
        assertThat(FleetInspection.diff(a,b)).containsExactly("actionsConfig","providerConfig","securityConfig");
    }

    @Test void cancelledDrainNeedsFreshOriginalWriterEvidence() throws Exception {
        var r=running();
        var drain=step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        assertThatThrownBy(() -> step(drain,Op.CANCEL,null)).hasMessageContaining("RECONCILE");
        var cancelled=step(drain,Op.RELEASE,proof(r,"REOPENED","old",0));
        assertThat(cancelled.run().state()).isEqualTo("CANCELLED");
        assertThat(ledger.lock()).isNull();
        verifyNoInteractions(deployments);
    }

    @Test void failedJourneyCanOnlyMoveToAnExplicitlySignedSameVersionImagePlan() throws Exception {
        var r=running();
        var drain=step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        var sent=step(drain,Op.APPLY,proof(r,"DRAINED","old",0));
        var failed=step(sent,Op.FAIL,proof(r,"FAILED","new",0));
        var id=failed.run().id();
        jdbc.update("update platform_fleet_run set updated_at=? where id=?",
            java.sql.Timestamp.from(Instant.now().minusSeconds(10)),id);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var nextImage=new Image("sha256:"+"2".repeat(64),digest,digest);
        var m=new Manifest(1,"staging","0.8.82",digest,revision,revision,"linux/amd64",
            "ai-fabric-runtime","dsa-fix",digest,nextImage,image,image,image,List.of("0.8.82"),List.of("EMBEDDED"),
            List.of(),digest,Instant.now().getEpochSecond()+600);
        var next=new Plan(id("op"),sign("release",m),List.of(new Selection("brain","worker","new")));
        var pins=new HashSet<>(checks);
        pins.addAll(List.of("terminal","noReplay","compatibleSchema","artifact:dsa-fix","replacement:"+nextImage.index()));
        var observation=sign("observation",new Proof("staging","brain","worker","new",failed.run().scopeHash(),
            "SUPERSEDE",digest,digest,Instant.now().getEpochSecond(),1000,500,10,pins));
        var request=new Supersession(command(failed,observation),next);
        var wrongTarget = new Plan(id("op"),next.release(),plan.targets());
        assertThatThrownBy(() -> service.supersede(id,new Supersession(request.failure(),wrongTarget)))
            .hasMessageContaining("FAILED_JOURNEY_REQUIRED");
        var unbound=command(failed,proof(failed,"SUPERSEDE","new",0));
        assertThatThrownBy(() -> service.supersede(id,new Supersession(unbound,next))).hasMessageContaining("FRESH_PROOF");
        rel.setTargetProfileId("worker");
        var v=source.desired();
        var drift=new FleetInspection.Snapshot(source.brain(),rel,v,v,hex,"3".repeat(64),digest,"EMBEDDED",List.of());
        var exact=new FleetInspection.Snapshot(source.brain(),rel,v,v,hex,hex,digest,"EMBEDDED",List.of());
        when(inspection.inspect(eq("brain"),eq("worker"),eq("new"),any(),eq(true),isNull())).thenReturn(drift,exact);
        assertThatThrownBy(() -> tx.execute(ignored -> service.supersede(id,request))).hasMessageContaining("POST_APPLY_DRIFT");
        assertThat(ledger.lock()).isEqualTo(id);
        assertThat(jdbc.queryForObject("select release_id from platform_fleet_claim",String.class)).isEqualTo("new");
        var result=tx.execute(ignored -> service.supersede(id,request));
        assertThat(result.run().state()).isEqualTo("PREFLIGHT");
        assertThat(result.run().approvedBy()).isNull();
        assertThat(service.status(id).run().state()).isEqualTo("SUPERSEDED");
        assertThat(service.status(id).items().getFirst().reason()).isEqualTo("JOURNEY_FAILED");
        assertThat(ledger.lock()).isNull();
        assertThat(service.supersede(id,request).run()).isEqualTo(result.run());
        assertThatThrownBy(() -> step(service.status(id),Op.VERIFY,null)).hasMessageContaining("FLEET_CLOSED");
    }

    @Test void failedRollbackPreservesEvenAnExpiredClaimUntilReconciliation() throws Exception {
        var initial=running();
        var drain=step(initial,Op.DRAIN,proof(initial,"PREPARE","old",0));
        var sent=step(drain,Op.APPLY,proof(initial,"DRAINED","old",0));
        var failed=step(sent,Op.FAIL,proof(initial,"FAILED","new",0));
        jdbc.update("update platform_fleet_claim set lease_until=? where deployment_id='brain'",
            java.sql.Timestamp.from(Instant.now().minusSeconds(60)));
        var original=mock(FleetRollback.Predecessor.class);
        when(rollback.predecessor(any())).thenReturn(original);
        var previous=mock(DeploymentSourceArtifactSummary.class); when(previous.id()).thenReturn("dsa-old");
        when(deployments.listCompatibleSourceArtifacts("brain","v1")).thenReturn(List.of(previous));
        when(deployments.restoreFleetVersion(eq(original),anyString())).thenThrow(new IllegalStateException("provider offline"));
        var evidence=proof(failed,"ROLLBACK","new",0);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        assertThatThrownBy(() -> tx.execute(ignore -> step(failed,Op.ROLLBACK,evidence)))
            .isInstanceOf(IllegalStateException.class).hasMessage("provider offline");
        assertThat(jdbc.queryForObject("select release_id from platform_fleet_claim where deployment_id='brain'",
            String.class)).isEqualTo("new");
        assertThat(ledger.lock()).isEqualTo(failed.run().id());
        assertThat(service.status(failed.run().id()).run()).isEqualTo(failed.run());
        assertThatThrownBy(() -> step(failed,Op.CANCEL,null)).hasMessageContaining("RECONCILE");
    }

    @Test void failedJourneyRestoresOnlyVerifiedPredecessorAndRequiresIndependentReadback() throws Exception {
        var r=running();
        var drain=step(r,Op.DRAIN,proof(r,"PREPARE","old",0));
        var sent=step(drain,Op.APPLY,proof(r,"DRAINED","old",0));
        var failed=step(sent,Op.FAIL,proof(r,"FAILED","new",0));
        var original=mock(FleetRollback.Predecessor.class);
        when(rollback.predecessor(any())).thenReturn(original);
        var previous=mock(DeploymentSourceArtifactSummary.class); when(previous.id()).thenReturn("dsa-old");
        when(deployments.listCompatibleSourceArtifacts("brain","v1")).thenReturn(List.of(previous));
        var saved=mock(DeploymentReleaseSummary.class); when(saved.id()).thenReturn("replacement");
        when(deployments.restoreFleetVersion(eq(original),anyString())).thenReturn(saved);
        var restore=step(failed,Op.ROLLBACK,proof(r,"ROLLBACK","new",0));
        assertThat(restore.run().state()).isEqualTo("ROLLING_BACK");
        assertThat(ledger.embeddedDispatch("brain","worker","new","replacement","v1","dsa-old")).isTrue();
        rel.setId("replacement");rel.setSourceArtifactId("dsa-old");rel.setDeploymentVersionId("v1");
        when(inspection.inspect(eq("brain"),eq("worker"),eq("replacement"),any(),eq(false),isNull())).thenReturn(source);
        assertThatThrownBy(() -> step(restore,Op.VERIFY,proof(r,"RESTORED","old",0))).hasMessageContaining("FRESH_PROOF");
        var complete=step(restore,Op.VERIFY,proof(r,"RESTORED","replacement",0));
        assertThat(complete.run().state()).isEqualTo("ROLLED_BACK");
        assertThat(ledger.embeddedDispatch("brain","worker","new","replacement","v1","dsa-old")).isFalse();
        verify(deployments).restoreFleetVersion(eq(original),anyString());
    }
}
