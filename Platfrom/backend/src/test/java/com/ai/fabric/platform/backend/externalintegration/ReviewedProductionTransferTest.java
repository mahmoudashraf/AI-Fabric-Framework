package com.ai.fabric.platform.backend.externalintegration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.AuthorizationRequest;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.Operation;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetProfileIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationCompilerResolver.alias;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationContracts.*;
import static com.ai.fabric.platform.backend.externalintegration.ReviewedProductionTransfer.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReviewedProductionTransferTest {
    private final Scope source = scope("tenant","source","v2");
    private final Scope target = scope("tenant","worker","v2");
    private final Profile profile = profile("v1");
    private final Map<String,String> settings = Map.of("url","https://current.example/status","account","org");
    private final Map<String,String> account = Map.of("organization","org");
    private final Projection projection = new Projection("binding","approval",source,"a".repeat(64),
        Map.of(alias(profile,"url"),settings.get("url"),alias(profile,"account"),"org"), Map.of(alias(profile,"key"),"priorRef"));
    private final Approval original = new Approval("approval",scope("tenant","source","v1"),"offer-hash","cfg",
        "old-placement",profile,Map.of("url","https://old.example/status","account","org"),account,
        "original","owner","operation","fingerprint");

    private Scope scope(String tenant,String target,String version) {
        return new Scope("offer","customer",tenant,"brain",version,target,"status","service");
    }

    private Profile profile(String version) {
        return new Profile(PROFILE_SCHEMA,"service","status","plugin",version,"9".repeat(64),
            Set.of("source","staging"),Set.of("url","account"),Set.of("key"),Set.of("url"),
            Set.of("organization"),Set.of("old.example"));
    }

    @Test void usesActualSignedEndpointAndOneWorkerOnly() {
        checkScope(projection,target);
        Profile result = reviewedProfile(profile,"worker",projection,original);
        assertEquals(Set.of("current.example"),result.allowedHosts());
        assertEquals(Set.of("worker"),result.targetProfileIds());
        assertEquals(profile.secretFields(),result.secretFields());
        checkSettings(projection,original,profile,settings,account);
        assertThrows(ResponseStatusException.class,()->checkSettings(projection,original,profile,original.config(),account));
        assertThrows(ResponseStatusException.class,()->checkSettings(projection,original,profile,Map.of(
            "url","https://current.example/other","account","org"),account));
        assertThrows(ResponseStatusException.class,()->checkSettings(projection,original,profile,settings,Map.of("organization","other")));
    }

    @Test void acceptsLaterPluginOnlyWithSignedAliasesForEveryField() {
        var updated = profile("v2");
        var installed = new Projection("binding","approval",source,projection.fingerprint(),
            Map.of(alias(updated,"url"),settings.get("url"),alias(updated,"account"),"org"),
            Map.of(alias(updated,"key"),"laterRef"));
        var result = reviewedProfile(updated,"worker",installed,original);
        assertEquals("v2",result.pluginVersionId());
        checkSettings(installed,original,result,settings,account);
        var mixed = new Projection("binding","approval",source,projection.fingerprint(),
            installed.configEnvironment(),projection.secretEnvironment());
        assertThrows(ResponseStatusException.class,()->reviewedProfile(updated,"worker",mixed,original));
    }

    @Test void rejectsForeignOwnerVersionAndOverlappingDestination() {
        for (Scope scope: List.of(source,scope("tenant","worker","v3"),scope("other","worker","v2")))
            assertThrows(ResponseStatusException.class,()->checkScope(projection,scope));
        assertThrows(ResponseStatusException.class,()->reviewedProfile(profile,"staging",projection,original));
        assertThrows(ResponseStatusException.class,()->reviewedProfile(profile("v3"),"worker",projection,original));
        var bad = new Projection("binding","approval",source,projection.fingerprint(),
            Map.of(alias(profile,"url"),"https://user@current.example/status"),Map.of());
        assertThrows(ResponseStatusException.class,()->reviewedProfile(profile,"worker",bad,original));
    }

    @Test void verifiesTheSignedSourceAndApprovalBeforeComparingSettings() throws Exception {
        var mapper = new ObjectMapper();
        var store = mock(ExternalIntegrationStore.class);
        var integrity = mock(ExternalIntegrationIntegrity.class);
        var pin = new Pin("brain","release","c".repeat(64),"worker","d".repeat(64),
            Map.of("status",projection.fingerprint(),"other","b".repeat(64)),null);
        var transfer = new ReviewedProductionTransfer(Base64.getEncoder().encodeToString(
            mapper.writeValueAsBytes(List.of(pin))),mapper,store,integrity);
        transfer.requireSettings(source,profile,Map.of(),Map.of());
        verifyNoInteractions(store);
        assertThrows(ResponseStatusException.class,()->transfer.ownerPlacement(target));
        verifyNoInteractions(store);
        assertThrows(ResponseStatusException.class,()->transfer.requireSettings(target,profile,settings,account));
        var other = new Projection("b2","a2",new Scope("offer","customer","tenant","brain","v2",
            "source","other","other"),"b".repeat(64),Map.of(),Map.of());
        var snapshot = new ReleaseSnapshot("release",pin.authority(),List.of(projection,other));
        when(store.snapshot("release")).thenReturn(Optional.of(new ExternalIntegrationStore.Row<>(snapshot,"signature","CURRENT",1)));
        when(store.approval("approval")).thenReturn(Optional.of(new ExternalIntegrationStore.Row<>(original,"seal","APPROVED",1)));
        transfer.requireSettings(target,profile,settings,account);
        verify(integrity).require(snapshot,"signature");
        verify(integrity).require(original,"seal");
        doThrow(new IllegalStateException()).when(integrity).require(snapshot,"signature");
        assertThrows(IllegalStateException.class,()->transfer.requireSettings(target,profile,settings,account));
    }

    @Test void reviewWindowHasAFixedEndAndRequiresCanonicalAddresses() {
        new OwnerWindow("server","192.0.2.7","dest",100,140).requireOpen(100);
        for (var receipt : List.of(new OwnerWindow("server","192.0.2.7","dest",100,101),
                new OwnerWindow("server","192.0.2.7","dest",102,110),
                new OwnerWindow("server","192.0.2.7","dest",100,86501),
                new OwnerWindow("server","192.00.2.7","dest",100,110),
                new OwnerWindow("server","192.0.2.300","dest",100,110))) {
            assertThrows(ResponseStatusException.class, () -> receipt.requireOpen(101));
        }
    }

    @Test void ownerProofNeedsExactSignedOriginAndDestinationAndCurrentProfile() throws Exception {
        var mapper = new ObjectMapper();
        var store = mock(ExternalIntegrationStore.class);
        var integrity = mock(ExternalIntegrationIntegrity.class);
        var worker = new DeploymentTargetProfileEntity();
        worker.setId("worker"); worker.setEnvironmentName("production"); worker.setActive(true);
        worker.setSourceStrategy("IMAGE_SOURCE"); worker.setProviderType(DeploymentProviderType.COOLIFY);
        worker.setNetworkPolicyJson("{}"); worker.setResourceDefaultsJson("{}");
        worker.setProviderConfigJson("{\"serverUuid\":\"server\",\"destinationUuid\":\"dest\"}");
        var now = java.time.Instant.now().getEpochSecond();
        var pin = new Pin("brain","release","c".repeat(64),"worker",
            DeploymentTargetProfileIdentity.fingerprint(mapper,worker),
            Map.of("status",projection.fingerprint(),"other","b".repeat(64)),
            new OwnerWindow("server","192.0.2.1","dest",now,now+600));
        var transfer = new ReviewedProductionTransfer(Base64.getEncoder().encodeToString(
            mapper.writeValueAsBytes(List.of(pin))),mapper,store,integrity);
        var other = new Projection("b2","a2",new Scope("offer","customer","tenant","brain","v2",
            "source","other","other"),"b".repeat(64),Map.of(),Map.of());
        var snapshot = new ReleaseSnapshot("release",pin.authority(),List.of(projection,other));
        when(store.snapshot("release")).thenReturn(Optional.of(new ExternalIntegrationStore.Row<>(snapshot,"signature","FROZEN",1)));
        when(store.approval("approval")).thenReturn(Optional.of(new ExternalIntegrationStore.Row<>(original,"old","APPROVED",1)));
        var reviewed = new Approval("new",target,"offer-hash","cfg",pin.placement(),
            reviewedProfile(profile,"worker",projection,original),settings,account,"review","staff","op","fingerprint");
        var row = new ExternalIntegrationStore.Row<>(reviewed,"new","APPROVED",0);
        assertThrows(ResponseStatusException.class,()->transfer.ownerPlacement(target));
        when(store.approvals(target)).thenReturn(List.of(row,row));
        assertThrows(ResponseStatusException.class,()->transfer.ownerPlacement(target));
        when(store.approvals(target)).thenReturn(List.of(row));
        var proof = transfer.ownerPlacement(target);
        verify(integrity).require(reviewed,"new");
        var brain = new DeploymentEntity();
        brain.setId("brain"); brain.setTenantId("tenant"); brain.setCustomerId("customer"); brain.setActiveVersionId("v2");
        var request = new AuthorizationRequest("offer","worker","brain","tenant",null,Operation.BINDING_REPLACE,
            "op",Set.of(),"status","service",null);
        proof.requireMatch(brain,worker,request);
        var wrongSlot = new AuthorizationRequest("offer","worker","brain","tenant",null,Operation.BINDING_REPLACE,
            "op",Set.of(),"other","service",null);
        assertThrows(ResponseStatusException.class,()->proof.requireMatch(brain,worker,wrongSlot));
        brain.setActiveVersionId("v3");
        assertThrows(ResponseStatusException.class,()->proof.requireMatch(brain,worker,request));
        brain.setActiveVersionId("v2");
        worker.setResourceDefaultsJson("{\"memory\":512}");
        assertThrows(ResponseStatusException.class,()->proof.requireMatch(brain,worker,request));
        doThrow(new IllegalStateException()).when(integrity).require(reviewed,"new");
        assertThrows(IllegalStateException.class,()->transfer.ownerPlacement(target));
    }
}
