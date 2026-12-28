package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.lifecycle.DeploymentTargetMutationService;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentReleaseRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.ai.fabric.platform.backend.deployment.service.FleetLedger.*;
import static com.ai.fabric.platform.backend.deployment.service.FleetReleaseTrust.*;

/** Move two existing roles into one JVM. No publication, image replacement or new client authority. */
@Service
@RequiredArgsConstructor
@Transactional
public class FleetPlacement {
    static final String MODE = "SEPARATE_TO_EMBEDDED";
    static final String RUNTIME = "http://127.0.0.1:8097";
    private final FleetLedger ledger;
    private final FleetReleaseTrust trust;
    private final FleetInspection inspection;
    private final DeploymentTargetMutationService mutation;
    private final DeploymentProviderResourceHandleRepository handles;
    private final DeploymentReleaseRepository releases;
    private final DeploymentTargetProfileService targets;
    private final DeploymentSourceArtifactService artifacts;
    private final DeploymentReleaseEndpointService endpoints;
    private final CoolifyTargetProfileResolver connections;
    private final CoolifyDeploymentProvider provider;
    private final CoolifyApiClient api;
    private final ObjectMapper mapper;

    public record Request(String operationKey,String deploymentId,String targetId,String releaseId) {}
    public record Binding(String runtime,String connector,String version,String snapshot,String contract,
                          boolean desk,boolean remotePolicy) {}

    static ConnectorPlacement effective(DeploymentReleaseEntity r,JsonNode published,ObjectMapper mapper) {
        if (r.getProvisioningDetailsJson()==null) return ConnectorPlacement.from(published);
        try {
            var details = mapper.readTree(r.getProvisioningDetailsJson());
            if (details==null || !details.has("fleetPlacement") && !details.has("fleetContinuation"))
                return ConnectorPlacement.from(published);
            boolean continued = details.has("fleetContinuation");
            var change = details.path(continued ? "fleetContinuation" : "fleetPlacement");
            if (continued) {
                require(!details.has("fleetPlacement") && ConnectorPlacement.CAPABILITY.equals(details.path("connectorContract").asText())
                    && !change.path("handle").asText("").isBlank()
                    && change.path("handle").asText().equals(details.path("runtimeProviderResourceHandleId").asText())
                    && !change.path("application").asText("").isBlank()
                    && change.path("application").asText().equals(details.path("runtimeApplicationUuid").asText()),
                    "FLEET_PLACEMENT_DRIFT");
            }
            require(r.getId().equals(change.path("releaseId").asText())
                && r.getDeploymentVersionId().equals(change.path("versionId").asText())
                && r.getTargetProfileId().equals(change.path("targetId").asText())
                && r.getSourceArtifactId().equals(change.path("artifactId").asText())
                && change.path("campaign").asText().matches("fleet-[a-f0-9-]{36}")
                && (continued || change.path("evidence").asText().matches("sha256:[a-f0-9]{64}"))
                && ConnectorPlacement.EMBEDDED==ConnectorPlacement.from(details),"FLEET_PLACEMENT_DRIFT");
            return ConnectorPlacement.EMBEDDED;
        } catch (java.io.IOException malformed) { throw denied("FLEET_PLACEMENT_DRIFT"); }
    }

    public Report request(Request request) {
        long start = System.nanoTime();
        String actor = FleetInventory.actor();
        require(request!=null && request.deploymentId()!=null && request.targetId()!=null
            && request.releaseId()!=null,"FLEET_CHOOSE_TARGETS");
        String active = ledger.lock();
        var hash = inspection.hash(List.of(MODE,request));
        var replay = ledger.replay(request.operationKey(),hash,actor);
        if (replay!=null) return ledger.read(replay,false);
        require(active==null && trust.configured(),"FLEET_BUSY_OR_UNAPPROVED");
        mutation.requireAvailableForMutation(request.deploymentId(),request.targetId());
        var prior = ledger.installed(request.deploymentId(),request.targetId(),request.releaseId());
        inspection.checkRelease(prior.manifest());
        var s = inspection.inspect(request.deploymentId(),request.targetId(),request.releaseId(),prior.manifest(),false,null);
        require("SEPARATE".equals(s.mode()) && s.current().getSourceArtifactId().equals(prior.manifest().runtimeArtifact())
            && "ai-fabric-runtime".equals(prior.manifest().service()),"FLEET_SEPARATE_REQUIRED");
        var binding = prepare(s).binding();
        String run = id("fleet");
        String scope = inspection.hash(List.of(MODE,run,s.observed(),s.config(),binding,1280,640,"1"));
        ledger.create(run,prior.run().digest(),scope,prior.run().environment(),actor);
        ledger.add(run,0,new FleetInspection.Snapshot(s.brain(),s.current(),s.version(),s.version(),
            s.observed(),s.config(),s.image(),MODE,List.of("connectorPlacement","runtimeLimits")),false);
        var item = ledger.read(run,false).items().getFirst();
        ledger.active(run);
        ledger.reservePlacement(item);
        ledger.state(item.id(),"AWAITING_HOST",null);
        ledger.event(run,0,item.id(),request.operationKey(),hash,actor,"APPROVE","AWAITING_HOST",scope,null,start);
        return ledger.read(run,false);
    }

    public Binding binding(String id) {
        FleetInventory.actor();
        require(id.equals(ledger.lock()),"FLEET_NOT_ACTIVE");
        return checked(ledger.read(id,false)).binding();
    }

    private Prepared checked(Report report) {
        require(report.items().size()==1 && MODE.equals(report.items().getFirst().mode())
            && report.run().approvedBy()!=null,"FLEET_PLACEMENT_ONLY");
        var i = report.items().getFirst();
        ledger.requirePlacement(i);
        inspection.checkRelease(report.manifest());
        var s = inspection.placement(i,report.manifest());
        require("SEPARATE".equals(s.mode()) && i.fingerprint().equals(s.observed()) && i.desiredConfig().equals(s.config())
            && i.sourceVersion().equals(s.version().getId()) && i.sourceArtifact().equals(s.current().getSourceArtifactId()),
            "FLEET_PLACEMENT_DRIFT");
        var prepared = prepare(s);
        require(report.run().scopeHash().equals(inspection.hash(List.of(MODE,report.run().id(),s.observed(),
            s.config(),prepared.binding(),1280,640,"1"))),"FLEET_PLAN_DRIFT");
        return prepared;
    }

    private record Prepared(FleetInspection.Snapshot snapshot,CoolifyConnection connection,
        DeploymentProviderResourceHandleEntity runtime, DeploymentProviderResourceHandleEntity connector,
        Binding binding,Map<String,String> values,String oldUrl,String privateUrl,String publicUrl) {
        @Override public String toString() { return "FleetPlacement[redacted]"; }
    }

    private Prepared prepare(FleetInspection.Snapshot s) {
        var r = s.current();
        var t = targets.requireActiveProfile(r.getTargetProfileId());
        var c = connections.requireConnection(t);
        var details = endpoints.details(r);
        var security = json(s.version().getSecurityConfigJson());
        ConnectorPlacement.EMBEDDED.requireCompatible(s.version(),artifacts.require(r.getSourceArtifactId()),security,mapper);
        var resources = new HashMap<String,DeploymentProviderResourceHandleEntity>();
        for (var h:handles.findByReleaseIdOrderByUpdatedAtDesc(r.getId())) {
            if (!Set.of("APPLICATION","CONNECTOR_APPLICATION","RUNTIME_POSTGRES_DATABASE").contains(h.getResourceKind())) continue;
            require(r.getDeploymentId().equals(h.getDeploymentId()) && t.getId().equals(h.getTargetProfileId())
                && r.getProviderType()==h.getProviderType() && resources.put(h.getResourceKind(),h)==null,"FLEET_HANDLE_DRIFT");
        }
        var runtime = resources.get("APPLICATION");
        var connector = resources.get("CONNECTOR_APPLICATION");
        require(runtime!=null && connector!=null && runtime.getProviderResourceUuid().equals(details.path("runtimeApplicationUuid").asText())
            && connector.getProviderResourceUuid().equals(details.path("connectorApplicationUuid").asText())
            && !runtime.getProviderResourceUuid().equals(connector.getProviderResourceUuid())
            && Objects.equals(runtime.getProviderEnvironmentUuid(),connector.getProviderEnvironmentUuid())
            && Objects.equals(runtime.getProviderProjectUuid(),connector.getProviderProjectUuid()),"FLEET_HANDLE_DRIFT");
        provider.requirePlacementOwner(c,runtime);
        provider.requirePlacementOwner(c,connector);
        var values = provider.placementEnvironment(s,t,c,resources.get("RUNTIME_POSTGRES_DATABASE"));
        require(values.keySet().containsAll(Set.of("APP_ADMIN_API_KEY","CONNECTOR_API_KEY","REST_CONNECTOR_ROUTING_CONFIG_LOCATION"))
            && !Objects.equals(values.get("APP_ADMIN_API_KEY"),values.get("CONNECTOR_API_KEY"))
            && values.keySet().stream().noneMatch(k -> k.contains("BOOTSTRAP")),"FLEET_CONNECTOR_CONTRACT");
        String old = endpoints.connectorBaseUrl(r);
        String url = endpoints.runtimeBaseUrl(r);
        boolean desk = "true".equals(values.get("REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED"));
        boolean policy = "REMOTE_HTTP".equals(ManagedDeploymentProfileCatalog.resolveAuthzMode(security));
        String policyOrigin = security.path("authzBaseUrl").asText("").trim();
        require(old!=null && url!=null && !old.equals(url),"FLEET_ENDPOINT_DRIFT");
        // An older publication can pin a previous placement. It is not proof of the active
        // policy endpoint: bind the actual pre-move origin to the independent host observation.
        if (policy && !policyOrigin.isEmpty() && !policyOrigin.equals(old)) {
            require(releases.findByDeploymentIdOrderByCreatedAtDesc(r.getDeploymentId()).stream()
                .filter(prior -> r.getDeploymentId().equals(prior.getDeploymentId())
                    && "APPLIED_VERIFIED".equals(prior.getStatus()) && "PASSED".equals(prior.getVerificationStatus())
                    && prior.getProvisioningDetailsJson()!=null)
                .anyMatch(prior -> policyOrigin.equals(endpoints.connectorBaseUrl(prior))),
                "FLEET_INDEPENDENT_POLICY_REQUIRES_SEPARATE");
        }
        var observed = new TreeMap<>(values);
        if (policy) observed.put("AUTHZ_BASE_URL",old);
        String internal = desk ? "http://loomai-connector-"+r.getDeploymentId()+":8082" : old;
        return new Prepared(s,c,runtime,connector,new Binding(runtime.getProviderResourceUuid(),
            connector.getProviderResourceUuid(),s.version().getId(),s.observed(),inspection.hash(observed),desk,policy),
            values,old,internal,url);
    }

    private ObjectNode json(String value) {
        try { return (ObjectNode)mapper.readTree(value); }
        catch (Exception bad) { throw denied("FLEET_CONFIG_INVALID"); }
    }

    public Report advance(String id,String action,FleetCoordinator.Command command) {
        long start = System.nanoTime();
        String actor = FleetInventory.actor();
        require(command!=null,"FLEET_COMMAND_REQUIRED");
        String active = ledger.lock();
        String hash = inspection.hash(List.of(id,action,command));
        var replay = ledger.replay(command.operationKey(),hash,actor);
        if (replay!=null) return ledger.read(replay,false);
        var report = ledger.read(id,false);
        var run = report.run();
        require(id.equals(active) && run.revision()==command.revision() && run.scopeHash().equals(command.scopeHash())
            && report.items().size()==1 && MODE.equals(report.items().getFirst().mode()),"FLEET_STALE_REVIEW");
        var item = report.items().getFirst();
        ledger.requirePlacement(item);
        var phase = "EMBED_"+action.toUpperCase(Locale.ROOT);
        String state;
        Proof proof = null;
        if ("cancel".equals(action)) {
            require("AWAITING_HOST".equals(run.state()),"FLEET_RECONCILE_FIRST");
            state = "CANCELLED";
        } else {
            var checks = new HashSet<>(Set.of("owner","placement","image","authority","storage","connector","clients","peers"));
            boolean write = "apply".equals(action) || "restore".equals(action);
            checks.addAll(write ? Set.of("idle","exclusive","backup","targetApproval","capacity","credentials")
                : Set.of("readback","permissions","journey","isolation","capacity","singleWriter"));
            proof = trust.proof(command.observation(),run.scopeHash(),phase,run.environment(),item.deploymentId(),
                item.targetId(),item.sourceRelease(),item.sourceImage(),checks);
            var plan = checked(report);
            if (write) {
                boolean embed = "apply".equals(action);
                require(embed ? "AWAITING_HOST".equals(run.state())
                    : Set.of("AWAITING_CHECKS","INTERRUPTED").contains(run.state()),"FLEET_NOT_READY");
                // Restore uses the retained pre-move pair even if dispatch stopped part way through.
                requireContract(plan,proof,false);
                require(proof.requiredMiB()>=(embed?1280:1792),"FLEET_CAPACITY_UNVERIFIED");
                state=dispatch(plan,embed);
            } else {
                boolean embed = "verify".equals(action);
                require(embed ? "AWAITING_CHECKS".equals(run.state()) :
                    ("restored".equals(action) && "RESTORING".equals(run.state())),"FLEET_NOT_READY");
                requireContract(plan,proof,embed);
                finish(plan,embed,id,proof);
                state = embed ? "VERIFIED" : "ROLLED_BACK";
            }
        }
        if (Set.of("CANCELLED","VERIFIED","ROLLED_BACK").contains(state)) {
            ledger.clear(item,item.sourceRelease());
            ledger.active(null);
        }
        ledger.state(item.id(),state,null);
        ledger.event(id,run.revision(),item.id(),command.operationKey(),hash,actor,phase,state,
            proof==null ? hash : proof.checkDigest().substring(7),proof,start);
        return ledger.read(id,false);
    }

    private void requireContract(Prepared plan, Proof proof, boolean embedded) {
        String expected = plan.binding().contract();
        if (embedded && plan.binding().remotePolicy()) {
            var observed = new TreeMap<>(plan.values());
            observed.put("AUTHZ_BASE_URL",ConnectorPlacement.ORIGIN);
            expected = inspection.hash(observed);
        }
        require(proof.checkDigest().equals("sha256:"+expected),"FLEET_CREDENTIAL_DRIFT");
    }

    static CoolifyApplicationRuntimeSettings limits(boolean embedded) {
        String max = embedded ? "1280m" : "1024m";
        return new CoolifyApplicationRuntimeSettings(null,null,null,null,max,max,
            embedded ? "640m" : "512m","1",null);
    }

    private String dispatch(Prepared p,boolean embed) {
        var b = p.binding();
        var c = p.connection();
        var runtime = api.getApplication(c,b.runtime()).orElseThrow();
        var connector = api.getApplication(c,b.connector()).orElseThrow();
        if (embed) require("running:healthy".equals(runtime.status()) && "running:healthy".equals(connector.status()),
            "FLEET_PLACEMENT_DRIFT");
        if (embed) {
            CoolifyApplicationCapacity.requireReadback(runtime,limits(false),"FLEET_CUSTOM_PROFILE");
            CoolifyApplicationCapacity.requireReadback(connector,new CoolifyApplicationRuntimeSettings(
                null,null,null,null,"768m","768m","384m","0.25",null),"FLEET_CUSTOM_PROFILE");
        }
        var env = new ArrayList<CoolifyEnvVar>();
        var role = new ArrayList<CoolifyEnvVar>();
        for (boolean preview : List.of(false,true)) {
            env.add(new CoolifyEnvVar("ACTIONS_CONNECTOR_BASE_URL",embed ? ConnectorPlacement.ORIGIN : p.privateUrl(),preview,true,false,false));
            if (b.remotePolicy()) env.add(new CoolifyEnvVar("AUTHZ_BASE_URL",embed ? ConnectorPlacement.ORIGIN : p.oldUrl(),preview,true,false,false));
            if (b.desk()) env.add(new CoolifyEnvVar("AI_FABRIC_CONNECTOR_PUBLIC_BASE_URL",embed ? p.publicUrl() : p.oldUrl(),preview,true,false,false));
            p.values().forEach((k,v) -> role.add(new CoolifyEnvVar(k,v,preview,true,false,true)));
        }
        var settings = embed ? ConnectorPlacement.combine(env,role) : env;
        try {
            api.replaceReviewedEnvironment(c,b.runtime(),settings);
            if (!embed) api.reconcileEmbeddedConnectorKeys(c,b.runtime(),Set.of());
            api.resizeFleetRuntime(c,b.runtime(),embed);
            // Keep the provider's full stop window: a controller can report one stale
            // heartbeat after Docker has already released the previous writer.
            var limits = mapper.createObjectNode().put("replacementStopPollSeconds",2);
            provider.stopBeforeColdReplacement(c,runtime,connector,null,limits,ProvisioningProgressTracker.noop());
            api.start(c,b.runtime(),true,true);
            if (!embed) api.start(c,b.connector(),true,true);
            return embed ? "AWAITING_CHECKS" : "RESTORING";
        } catch (RuntimeException uncertain) {
            // The controller may have accepted the last request. Keep the claim; never replay the change.
            return "INTERRUPTED";
        }
    }

    private void finish(Prepared p,boolean embed,String id,Proof proof) {
        var b = p.binding();
        var runtime = api.getApplication(p.connection(),b.runtime()).orElseThrow();
        var connector = api.getApplication(p.connection(),b.connector()).orElseThrow();
        require("running:healthy".equals(runtime.status()) && (embed ? provider.applicationStopped(connector)
            : "running:healthy".equals(connector.status())), "FLEET_RECONCILE_FIRST");
        CoolifyApplicationCapacity.requireReadback(runtime,limits(embed),"FLEET_CAPACITY_DRIFT");
        if (embed) {
            var r = p.snapshot().current();
            var details = (ObjectNode)endpoints.details(r);
            var receipt = details.putObject("fleetPlacement");
            receipt.put("releaseId",r.getId()).put("versionId",b.version()).put("artifactId",r.getSourceArtifactId())
                .put("targetId",r.getTargetProfileId()).put("campaign",id).put("evidence",proof.checkDigest())
                .put("previousConnector",b.connector()).put("previousOrigin",p.oldUrl());
            details.remove(List.of("connectorApplicationUuid","connectorProviderResourceHandleId","connectorDeploymentUuid",
                "connectorFqdn","connectorStatusMessage","connectorEnvironmentVariableCount"));
            if (details.at("/coolify/services") instanceof ObjectNode services) services.remove("connector");
            details.put("connectorPlacement","EMBEDDED").put("connectorContract",ConnectorPlacement.CAPABILITY)
                .put("connectorBaseUrl",p.publicUrl()).put("connectorStatus","EMBEDDED");
            r.setProvisioningDetailsJson(details.toString());
            var brain = p.snapshot().brain();
            if (p.oldUrl().equals(brain.getConnectorBaseUrl()) && p.publicUrl().equals(brain.getRuntimeBaseUrl()))
                brain.setConnectorBaseUrl(p.publicUrl());
            var meta = json(p.runtime().getMetadataJson());
            meta.put("connectorPlacement","EMBEDDED").put("connectorContract",ConnectorPlacement.CAPABILITY)
                .put("fleetPlacement",id);
            p.runtime().setMetadataJson(meta.toString());
            p.runtime().setUpdatedAt(Instant.now());
            p.connector().setResourceKind("RETAINED_CONNECTOR");
            p.connector().setStatus("STOPPED");
            p.connector().setLastObservedStatus(connector.status());
            p.connector().setLastObservedAt(Instant.now());
            p.connector().setUpdatedAt(Instant.now());
        }
        require(inspection.verified(p.snapshot()),"FLEET_LIVE_CHECK_FAILED");
        if (b.desk()) {
            var target = targets.requireActiveProfile(p.snapshot().current().getTargetProfileId());
            provider.refreshPlacementCallback(p.snapshot(),target,embed ? runtime : connector,
                embed ? p.publicUrl() : p.oldUrl());
        }
    }
}
