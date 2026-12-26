package com.ai.fabric.platform.backend.externalintegration;

import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.CustomerHostedTargetOwnership;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetProfileIdentity;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.AuthorizationRequest;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.Operation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationContracts.*;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationPolicy.conflict;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationPolicy.identifier;

/**
 * A signed production snapshot identifies the exact public endpoints in use, including prior
 * address migrations. It never grants a binding. The destination still needs staff approval,
 * owner authorization and its own secrets. Do not substitute the bootstrap offer's old hosts.
 */
@Component
@ConditionalOnProperty(name = "platform.recovery.connection-reviews")
public final class ReviewedProductionTransfer {
    record OwnerWindow(String serverUuid, String serverAddress, String destinationUuid, long checkedAt, long until) {
        void requireOpen(long now) {
            check(identifier(serverUuid) && identifier(destinationUuid) && serverAddress != null
                && serverAddress.matches("[1-9][0-9]{0,2}(?:\\.(?:0|[1-9][0-9]{0,2})){3}")
                && java.util.Arrays.stream(serverAddress.split("\\.")).allMatch(part -> Integer.parseInt(part) <= 255)
                && checkedAt > 0 && checkedAt <= now && until > now && until - checkedAt <= 86400);
        }
    }
    record Pin(String brain, String release, String authority, String worker, String placement,
               Map<String,String> slots, OwnerWindow ownerWindow) {}
    private final Map<String,Pin> pins = new HashMap<>();
    private final ObjectMapper mapper;
    private final ExternalIntegrationStore store;
    private final ExternalIntegrationIntegrity integrity;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ai.fabric.platform.backend.deployment.service.FleetConnectionContinuity continuity;

    ReviewedProductionTransfer(@Value("${platform.recovery.connection-reviews}") String encoded,
                               ObjectMapper mapper, ExternalIntegrationStore store, ExternalIntegrationIntegrity integrity) {
        this.mapper=mapper;
        this.store=store;
        this.integrity=integrity;
        try {
            if (encoded.length()>16384) throw new IllegalArgumentException();
            Pin[] values = mapper.readerFor(Pin[].class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .readValue(Base64.getDecoder().decode(encoded));
            if (values.length<1 || values.length>2) throw new IllegalArgumentException();
            for (var pin:values) {
                if (!identifier(pin.brain()) || !identifier(pin.worker()) || !identifier(pin.release())
                    || !sha(pin.authority()) || !sha(pin.placement()) || pin.slots().size()!=2
                    || pin.slots().entrySet().stream().anyMatch(e -> !identifier(e.getKey()) || !sha(e.getValue()))
                    || pins.putIfAbsent(pin.brain(),pin)!=null) throw new IllegalArgumentException();
            }
        } catch (IOException | RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid production connection review");
        }
    }

    private static boolean sha(String value) {
        return value!=null && value.matches("[a-f0-9]{64}");
    }

    boolean applies(String brain,String target) {
        var pin=pins.get(brain);
        return pin!=null && pin.worker().equals(target);
    }

    // Only this service can issue a proof. Never accept a placement or an address from a request.
    public final class OwnerPlacement {
        private final Scope scope;
        private final String source;
        private final Pin pin;
        private OwnerPlacement(Scope scope, String source, Pin pin) {
            this.scope=scope;
            this.source=source;
            this.pin=pin;
        }
        public String source() { return source; }
        public String serverUuid() { return pin.ownerWindow().serverUuid(); }
        public String serverAddress() { return pin.ownerWindow().serverAddress(); }
        public String destinationUuid() { return pin.ownerWindow().destinationUuid(); }

        public void requireMatch(DeploymentEntity brain, DeploymentTargetProfileEntity target, AuthorizationRequest request) {
            pin.ownerWindow().requireOpen(Instant.now().getEpochSecond());
            check(scope.customerId().equals(brain.getCustomerId()) && scope.tenantId().equals(brain.getTenantId())
                && scope.deploymentId().equals(brain.getId()) && scope.versionId().equals(brain.getActiveVersionId())
                && scope.deploymentId().equals(request.deploymentId()) && scope.tenantId().equals(request.tenantId())
                && scope.offerId().equals(request.offerId()) && scope.targetProfileId().equals(target.getId())
                && scope.targetProfileId().equals(request.targetProfileId()) && request.releaseId()==null
                && request.changedSettings().isEmpty() && request.documentAudience()==null
                && switch (request.operation()) {
                    case READ -> request.bindingSlotId()==null && request.selectedProfileId()==null;
                    case BINDING_REPLACE, BINDING_REVOKE -> scope.bindingSlotId().equals(request.bindingSlotId())
                        && scope.profileId().equals(request.selectedProfileId());
                    default -> false;
                });
            requireTarget(pin,target);
        }
    }

    OwnerPlacement ownerPlacement(Scope scope) {
        var pin = pins.get(scope.deploymentId());
        check(applies(scope.deploymentId(),scope.targetProfileId()) && pin.ownerWindow()!=null);
        pin.ownerWindow().requireOpen(Instant.now().getEpochSecond());
        var projection = projection(snapshot(pin),scope.bindingSlotId());
        checkScope(projection,scope);
        var rows = store.approvals(scope);
        check(rows.size()==1);
        var row = rows.getFirst();
        integrity.require(row.value(),row.integrity());
        check(scope.equals(row.value().scope()) && pin.placement().equals(row.value().targetFingerprint()));
        checkSettings(projection,approval(projection),row.value().profile(),row.value().config(),row.value().accountScope());
        return new OwnerPlacement(scope,projection.scope().targetProfileId(),pin);
    }

    private void requireTarget(Pin pin, DeploymentTargetProfileEntity worker) {
        check("production".equals(worker.getEnvironmentName()) && worker.isActive() && !worker.isPlatformServicesAllowed()
            && "IMAGE_SOURCE".equals(worker.getSourceStrategy())
            && DeploymentProviderType.COOLIFY == worker.getProviderType()
            && !CustomerHostedTargetOwnership.isCustomerHosted(worker)
            && pin.worker().equals(worker.getId())
            && pin.placement().equals(DeploymentTargetProfileIdentity.fingerprint(mapper,worker)));
    }

    // Only the runtime resolver may project a new publication onto a reviewed predecessor.
    // Ownership, approval and binding operations still use the exact original version.
    String executionVersion(String brain, String worker, String requested) {
        check(applies(brain,worker));
        var rows = snapshot(pins.get(brain)).projections();
        String original = rows.getFirst().scope().versionId();
        check(rows.stream().allMatch(row -> original.equals(row.scope().versionId())));
        if (!original.equals(requested)) {
            check(continuity != null);
            continuity.requireEquivalent(brain,worker,original,requested);
        }
        return original;
    }

    List<Profile> destination(DeploymentEntity brain, DeploymentTargetProfileEntity worker,
                              String offer, String version, List<Profile> profiles) {
        var pin=pins.get(brain.getId());
        if (!applies(brain.getId(),worker.getId())) return profiles;
        requireTarget(pin,worker);
        var snapshot=snapshot(pin);
        check(profiles.size()==pin.slots().size() && pin.slots().keySet().equals(
            profiles.stream().map(Profile::bindingSlotId).collect(Collectors.toSet())));
        return profiles.stream().map(profile -> {
            var p=projection(snapshot,profile.bindingSlotId());
            var expected=new Scope(offer,brain.getCustomerId(),brain.getTenantId(),brain.getId(),version,
                worker.getId(),profile.bindingSlotId(),profile.id());
            checkScope(p,expected);
            return reviewedProfile(profile,worker.getId(),p,approval(p));
        }).toList();
    }

    void requireSettings(Scope scope, Profile current, Map<String,String> settings, Map<String,String> account) {
        if (!applies(scope.deploymentId(),scope.targetProfileId())) return;
        var p=projection(snapshot(pins.get(scope.deploymentId())),scope.bindingSlotId());
        checkScope(p,scope);
        checkSettings(p,approval(p),current,settings,account);
    }

    private ReleaseSnapshot snapshot(Pin pin) {
        var row=store.snapshot(pin.release()).orElseThrow(ReviewedProductionTransfer::blocked);
        integrity.require(row.value(),row.integrity());
        var source=row.value();
        check(pin.release().equals(source.releaseId()) && pin.authority().equals(source.runtimeAuthorityFingerprint())
            && source.projections().size()==pin.slots().size());
        for (var entry:pin.slots().entrySet()) {
            var p=projection(source,entry.getKey());
            check(pin.brain().equals(p.scope().deploymentId()) && entry.getValue().equals(p.fingerprint()));
        }
        return source;
    }

    private static Projection projection(ReleaseSnapshot snapshot,String slot) {
        var rows=snapshot.projections().stream().filter(p->slot.equals(p.scope().bindingSlotId())).toList();
        check(rows.size()==1);
        return rows.getFirst();
    }

    private Approval approval(Projection p) {
        var row=store.approval(p.approvalId()).orElseThrow(ReviewedProductionTransfer::blocked);
        integrity.require(row.value(),row.integrity());
        var source=p.scope();
        var record=row.value();
        // Earlier approvals may serve a later published version on the same account and target.
        check(p.approvalId().equals(record.id()) && record.scope().equals(new Scope(source.offerId(),
            source.customerId(),source.tenantId(),source.deploymentId(),record.scope().versionId(),
            source.targetProfileId(),source.bindingSlotId(),source.profileId())));
        return record;
    }

    static void checkScope(Projection p,Scope requested) {
        var source=p.scope();
        check(!requested.targetProfileId().equals(source.targetProfileId()) && requested.equals(new Scope(
            source.offerId(),source.customerId(),source.tenantId(),source.deploymentId(),source.versionId(),
            requested.targetProfileId(),source.bindingSlotId(),source.profileId())));
    }

    static Profile reviewedProfile(Profile profile,String target,Projection p,Approval prior) {
        // The compiler verifies the current manifest. The signed aliases additionally bind each
        // config and credential field to the exact plugin version of the deployed release.
        check(ExternalIntegrationResolver.sameContract(profile,prior.profile())
            && aliases(profile,profile.configFields()).equals(p.configEnvironment().keySet())
            && aliases(profile,profile.secretFields()).equals(p.secretEnvironment().keySet())
            && profile.targetProfileIds().contains(p.scope().targetProfileId())
            && !profile.targetProfileIds().contains(target) && !profile.endpointFields().isEmpty());
        var hosts=new HashSet<String>();
        for (var field:profile.endpointFields()) {
            String endpoint=p.configEnvironment().get(ExternalIntegrationCompilerResolver.alias(profile,field));
            check(endpoint!=null);
            URI uri;
            try { uri=URI.create(endpoint); } catch (IllegalArgumentException invalid) { throw blocked(); }
            check("https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getRawUserInfo()==null
                && uri.getPort()==-1 && uri.getRawQuery()==null && uri.getRawFragment()==null);
            hosts.add(uri.getHost());
        }
        check(hosts.size()==1);
        return new Profile(profile.schemaVersion(),profile.id(),profile.bindingSlotId(),profile.pluginId(),
            profile.pluginVersionId(),profile.manifestSha256(),Set.of(target),profile.configFields(),
            profile.secretFields(),profile.endpointFields(),profile.accountScopeFields(),hosts);
    }

    private static Set<String> aliases(Profile profile,Set<String> fields) {
        return fields.stream().map(field->ExternalIntegrationCompilerResolver.alias(profile,field)).collect(Collectors.toSet());
    }

    static void checkSettings(Projection p,Approval old,Profile current,Map<String,String> settings,Map<String,String> account) {
        check(old.accountScope().equals(account) && old.profile().configFields().equals(settings.keySet()));
        var expected=new HashMap<String,String>();
        settings.forEach((k,v)->expected.put(ExternalIntegrationCompilerResolver.alias(current,k),v));
        check(expected.equals(p.configEnvironment()));
    }

    private static org.springframework.web.server.ResponseStatusException blocked() {
        return conflict("PRODUCTION_CONNECTION_REVIEW_CHANGED");
    }
    private static void check(boolean value) { if (!value) throw blocked(); }
}
