package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.Receipt;
import com.ai.fabric.platform.backend.deployment.service.SharedServiceTransferStore.Placement;
import com.ai.fabric.platform.backend.deployment.service.SharedServiceTransferStore.Snapshot;
import com.ai.fabric.platform.backend.productservice.service.PlatformManagedProductServiceService;
import com.ai.fabric.platform.backend.security.PlatformRole;
import com.ai.fabric.platform.backend.security.PlatformSecurityContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.denied;
import static com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.required;

/** One-time legacy-to-owned handover. No source mutation, credential copying, traffic or DNS effects. */
@Service
@ConditionalOnProperty(name = "platform.shared-transfer.enabled", havingValue = "true")
@EnableConfigurationProperties(SharedServiceTransferPolicy.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class SharedServiceTransfer {
    public enum Step { PREPARE, RECOVER, ACTIVATE }
    public record Review(String reviewId, Instant expiresAt, Step step, String serviceRef, String registryId,
                         String sourceProfile, String sourceApplication, String destinationProfile,
                         String destinationApplication, String repository, String digest, String sourceCommit,
                         String evidenceRef, String activationEvidence, String deploymentUuid,
                         List<String> domains, int stores, long routeGeneration, boolean clearDuplicateProviderIds,
                         boolean storeTierMismatch, int verifiedOriginLinks, String legacyImageTag, String snapshot,
                         SharedServiceTransferPolicy.BridgePlacement bridgePlacement,
                         SharedServiceTransferPolicy.EngageRecovery engageRecovery) {
        String requiredConfirmation() {
            boolean replacement = "shopify-bridge-prod".equals(serviceRef)
                && !legacyImageTag.equals(sourceCommit + SharedServiceTransferPolicy.Product.SHOPIFY.tagSuffix);
            return step.name()+" "+serviceRef+(storeTierMismatch ? " KEEP EXISTING TIERS" : "")
                +(replacement ? " REPLACE BRIDGE "+sourceCommit : "")
                +(bridgePlacement!=null ? " VERIFY PROJECT "+bridgePlacement.liveProject() : "")
                +(engageRecovery!=null ? " AUDIT "+engageRecovery.eventId()+" "+engageRecovery.application() : "");
        }
    }
    public record Confirmation(String reviewId, String confirmation) { }
    public record Result(String serviceRef, String destinationApplication, String receiptId, Step completed) { }
    private record DeploymentProof(String applicationId, Instant createdAt, Instant finishedAt) { }
    private record Pending(Review review, String actor, DeploymentProof proof) { }
    private record Check(Placement placement, Snapshot snapshot, Receipt receipt,
                         CoolifyCreateDockerImageApplicationRequest request, DeploymentProof proof) { }

    private final SharedServiceTransferPolicy policy;
    private final PlatformManagedProductServiceService services;
    private final PlatformManagedProductProvisioningService provisioning;
    private final DeploymentTargetProfileRepository profiles;
    private final CoolifyTargetProfileResolver resolver;
    private final CoolifyApiClient api;
    private final PlatformManagedServiceOwnership ownership;
    private final PlatformManagedServiceOwnershipJournal journal;
    private final SharedServiceTransferStore store;
    private final AtomicReference<Pending> pending = new AtomicReference<>();

    public SharedServiceTransfer(SharedServiceTransferPolicy policy, PlatformManagedProductServiceService services,
            PlatformManagedProductProvisioningService provisioning, DeploymentTargetProfileRepository profiles,
            CoolifyTargetProfileResolver resolver, CoolifyApiClient api, PlatformManagedServiceOwnership ownership,
            PlatformManagedServiceOwnershipJournal journal, SharedServiceTransferStore store) {
        this.policy = policy;
        this.services = services;
        this.provisioning = provisioning;
        this.profiles = profiles;
        this.resolver = resolver;
        this.api = api;
        this.ownership = ownership;
        this.journal = journal;
        this.store = store;
    }

    public Review review() {
        String actor = actor();
        Check check = inspect();
        Review review = describe(check, UUID.randomUUID().toString(), Instant.now().plusSeconds(600));
        pending.set(new Pending(review,actor,check.proof()));
        return review;
    }

    public Result confirm(Step step, Confirmation command) {
        String actor = actor();
        Pending issued = pending.get();
        if (issued == null || !issued.actor().equals(actor) || issued.review().step()!=step || command==null
            || !issued.review().reviewId().equals(command.reviewId())
            || !issued.review().requiredConfirmation().equals(command.confirmation())
            || !issued.review().expiresAt().isAfter(Instant.now()) || !pending.compareAndSet(issued,null)) throw denied();
        Check check = inspect();
        var review = issued.review();
        if (!review.equals(describe(check,review.reviewId(),review.expiresAt()))
            || !Objects.equals(issued.proof(),check.proof()) || !review.expiresAt().isAfter(Instant.now()))
            throw denied();
        Receipt receipt;
        if (step==Step.PREPARE) {
            var placement = check.placement();
            var target = placement.target();
            var candidate = journal.create(target.owner(),target.location(),() -> store.guard(placement,check.snapshot()),() -> {
                ownership.verifyVacantDestination(target,placement.domains());
                String id = required(api.createDockerImageApplication(target.connection(),check.request()),128);
                if (id.equals(policy.sourceApplication())) throw denied();
                var app = ownership.inspectTransfer(placement.source(),target,id,placement.domains());
                verifyImage(app);
                if ((app.fqdn()!=null && !app.fqdn().isBlank()) || app.status()==null ||
                    !Set.of("exited","stopped","created","exited:unhealthy","exited:unknown").contains(app.status())) throw denied();
                return app;
            },CoolifyApplicationSummary::uuid);
            receipt = owned(placement,candidate.uuid());
            store.prepared(placement,check.snapshot(),receipt);
        } else if (step==Step.RECOVER) {
            receipt = journal.recoverEngage(check.receipt(),policy.engageRecovery(),
                owned -> store.prepared(check.placement(),check.snapshot(),owned));
        } else {
            receipt = check.receipt();
            store.activate(check.placement(),check.snapshot(),receipt);
        }
        return new Result(policy.serviceRef(),receipt.uuid(),receipt.id(),step);
    }

    private String actor() {
        var principal = PlatformSecurityContext.currentPrincipal();
        if (principal==null || principal.role()!=PlatformRole.PLATFORM_ADMIN)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"PLATFORM_ADMIN_REQUIRED");
        return required(principal.actorId(),128);
    }

    private Review describe(Check check, String id, Instant expires) {
        var snapshot = check.snapshot();
        boolean prepared = check.receipt()!=null;
        var step = policy.engageRecovery()!=null ? Step.RECOVER : prepared ? Step.ACTIVATE : Step.PREPARE;
        return new Review(id,expires,step,policy.serviceRef(),policy.registryId(),
            policy.sourceProfile(),policy.sourceApplication(),policy.destinationProfile(),
            step==Step.RECOVER ? policy.engageRecovery().application() : prepared ? check.receipt().uuid() : null,
            policy.product().repository,policy.imageDigest(),policy.sourceCommit(),policy.evidenceRef(),
            prepared ? policy.activationEvidence() : null,prepared ? policy.deploymentUuid() : null,
            List.of(check.placement().domains().split(",")),snapshot.stores(),
            snapshot.routes()==null ? 0 : snapshot.routes().generation(),snapshot.legacyAliases(),
            snapshot.storeTierMismatch(),snapshot.origins().count(),check.placement().sourceTag(),snapshot.fingerprint(),
            policy.bridgePlacement(),policy.engageRecovery());
    }

    private Check inspect() {
        var product = policy.product();
        var service = services.requireService(policy.serviceRef());
        if (!policy.registryId().equals(service.getId()) || !product.kind.equals(service.getServiceKind())
            || !policy.serviceRef().equals(service.getServiceRef())) throw denied();
        var from = profiles.findById(policy.sourceProfile()).orElseThrow(PlatformManagedServiceOwnershipJournal::denied);
        var to = profiles.findById(policy.destinationProfile()).orElseThrow(PlatformManagedServiceOwnershipJournal::denied);
        if (!policy.environment().equals(from.getEnvironmentName()) || !policy.environment().equals(to.getEnvironmentName())
            || !policy.sourceProfile().equals(from.getId()) || !policy.destinationProfile().equals(to.getId())
            || to.isDefaultForRuntime() || to.isDefaultForRestartableServices()
            || required(to.getCredentialRefId(),128).equals(from.getCredentialRefId())) throw denied();
        var source = ownership.placementContext(service,from,resolver.requireConnection(from),policy.sourceName());
        var target = ownership.placementContext(service,to,resolver.requireConnection(to),provisioning.sharedServiceName(service));
        var config = target.connection().config();
        if (source.placement().endpoint().equals(target.placement().endpoint())
            || source.connection().token().equals(target.connection().token())
            || !target.placement().endpoint().startsWith("https://") || !config.forceHttps()) throw denied();
        var old = policy.bridgePlacement()==null ? ownership.inspectTransfer(source,source,policy.sourceApplication())
            : ownership.inspectLegacyBridge(source,policy.sourceApplication(),policy.bridgePlacement());
        requireImageDeployment(old);
        String sourceTag = policy.legacyImageTag();
        if (!"running:healthy".equals(old.status()) || !product.repository.equals(old.imageRepository())
            || !sourceTag.equals(old.imageTag())) throw denied();
        var placement = new Placement(from,to,source,target,domains(old.fqdn()),sourceTag);
        var snapshot = store.snapshot(placement);
        var previous = journal.latest(policy.registryId());
        var capacity = provisioning.coolifyManagedServiceRuntimeSettings(service);
        if (policy.engageRecovery()!=null) {
            var intent = previous.orElseThrow(PlatformManagedServiceOwnershipJournal::denied);
            var proof = policy.engageRecovery();
            if (!intent.owner().equals(target.owner()) || !intent.location().equals(target.location())
                || !intent.id().equals(proof.intent()) || snapshot.routes()==null
                || proof.routeGeneration()!=snapshot.routes().generation()) throw denied();
            var app = ownership.inspectTransfer(source,target,proof.application(),placement.domains());
            verifyImage(app);
            CoolifyApplicationCapacity.requireReadback(app,capacity,"MANAGED_PRODUCT_RUNTIME_CAPACITY_DRIFT");
            ownership.requireExclusivePlacement(target,null,proof.application());
            verifyEmptyCreation(target.connection(),app,journal.pendingSince(intent),proof);
            return new Check(placement,snapshot,intent,null,null);
        }
        if (previous.isEmpty()) {
            // Activation evidence must come from the new application, after the separate rehearsal.
            if (policy.activationEvidence()!=null || policy.deploymentUuid()!=null) throw denied();
            ownership.verifyVacantDestination(target,placement.domains());
            var request = new CoolifyCreateDockerImageApplicationRequest(config.projectUuid(),config.serverUuid(),
                config.environmentName(),config.environmentUuid(),product.repository,policy.immutableTag(),"8080",
                config.destinationUuid(),target.location().name(),"Managed product service "+policy.serviceRef(),
                null,true,product==SharedServiceTransferPolicy.Product.ENGAGE ? "/health" : "/actuator/health",
                "8080",capacity,false,true,false);
            return new Check(placement,snapshot,null,request,null);
        }

        policy.requireActivationReview();
        var receipt = owned(placement,previous.get().uuid());
        store.requirePrepared(snapshot,receipt);
        var replacement = ownership.inspectTransfer(source,target,receipt.uuid());
        verifyImage(replacement);
        if (!"running:healthy".equals(replacement.status()) || !placement.domains().equals(domains(replacement.fqdn()))) throw denied();
        ownership.requireExclusivePlacement(target,replacement.fqdn(),receipt.uuid());
        CoolifyApplicationCapacity.requireReadback(replacement,capacity,"MANAGED_PRODUCT_RUNTIME_CAPACITY_DRIFT");
        var proof = verifyDeployment(target.connection(),receipt.uuid());
        return new Check(placement,snapshot,receipt,null,proof);
    }

    private void verifyEmptyCreation(CoolifyConnection connection, CoolifyApplicationSummary app, Instant pending,
                                     SharedServiceTransferPolicy.EngageRecovery proof) {
        var raw = app.raw();
        if (!connection.token().startsWith(proof.tokenId()+"|") || !"exited:unhealthy".equals(app.status())
            || app.fqdn()!=null || raw.hasNonNull("ports_mappings") || raw.hasNonNull("custom_docker_run_options")
            || !raw.path("health_check_enabled").asBoolean() || !"/health".equals(raw.path("health_check_path").asText())
            || !"8080".equals(raw.path("health_check_port").asText())
            || !api.applicationDeploymentHistory(connection,app.uuid()).isEmpty()
            || !api.hasNoApplicationSettings(connection,app.uuid())) throw denied();
        var audit = api.transferCreationAudit(connection);
        if (audit==null || !audit.path("data").isArray() || audit.path("last_page").asInt()!=1
            || audit.path("current_page").asInt()!=1 || audit.path("total").asInt(-1)!=audit.path("data").size()) throw denied();
        int found=0;
        for (var event : audit.path("data")) {
            if (!app.uuid().equals(event.path("resource_uuid").asText())) continue;
            if (event.path("id").asLong(-1)>proof.eventId()) throw denied();
            if (event.path("id").asLong(-1)!=proof.eventId()) continue;
            if (!"api.application.created".equals(event.path("event").asText())
                || !"api".equals(event.path("source").asText()) || !"api_token".equals(event.path("actor_type").asText())
                || !"application".equals(event.path("resource_type").asText())
                || proof.teamId()!=event.path("team_id").asLong(-1)
                || !app.name().equals(event.path("resource_name").asText())) throw denied();
            try {
                var created = Instant.parse(event.path("created_at").asText());
                if (!created.equals(Instant.parse(raw.path("created_at").asText()))
                    || created.isBefore(pending.minusSeconds(1)) || created.isAfter(pending.plusSeconds(10))) throw denied();
            } catch (DateTimeParseException invalid) { throw denied(); }
            found++;
        }
        if (found!=1) throw denied();
    }

    private DeploymentProof verifyDeployment(CoolifyConnection connection, String applicationUuid) {
        var history = api.applicationDeploymentHistory(connection,applicationUuid);
        if (history.size()!=1) throw denied();
        var listed = history.getFirst();
        if (!policy.deploymentUuid().equals(listed.deploymentUuid()) || !"finished".equals(listed.status())
            || listed.raw()==null || listed.createdAt()==null || listed.finishedAt()==null
            || (listed.applicationUuid()!=null && !applicationUuid.equals(listed.applicationUuid()))) throw denied();

        // Coolify lists application_id as a string. Only the job detail joins it to application.uuid.
        var exact = api.getDeployment(connection,policy.deploymentUuid()).orElseThrow(PlatformManagedServiceOwnershipJournal::denied);
        if (!listed.deploymentUuid().equals(exact.deploymentUuid()) || !listed.status().equals(exact.status())
            || !listed.createdAt().equals(exact.createdAt()) || !listed.finishedAt().equals(exact.finishedAt())
            || !applicationUuid.equals(exact.applicationUuid()) || exact.raw()==null) throw denied();
        String id = exact.raw().path("application").path("id").asText("");
        if (!id.matches("[1-9][0-9]{0,18}")) throw denied();
        for (var job : List.of(listed,exact)) {
            var raw = job.raw();
            if (!id.equals(raw.path("application_id").asText())
                || (raw.hasNonNull("application_uuid") && !applicationUuid.equals(raw.path("application_uuid").asText()))
                || (raw.path("application").hasNonNull("id") && !id.equals(raw.path("application").path("id").asText()))
                || !"0".equals(raw.path("pull_request_id").asText()) || !raw.path("rollback").isBoolean()
                || raw.path("rollback").asBoolean()) throw denied();
        }
        try {
            var created = Instant.parse(exact.createdAt());
            var finished = Instant.parse(exact.finishedAt());
            if (finished.isBefore(created) || finished.isAfter(Instant.now())) throw denied();
            return new DeploymentProof(id,created,finished);
        } catch (DateTimeParseException invalid) {
            throw denied();
        }
    }

    private Receipt owned(Placement placement, String uuid) {
        var receipt = journal.latest(policy.registryId()).orElseThrow(PlatformManagedServiceOwnershipJournal::denied);
        if (receipt.generation()!=1 || policy.sourceApplication().equals(uuid)) throw denied();
        return journal.require(receipt.id(),placement.target().owner(),placement.target().location(),required(uuid,128),false);
    }

    private void verifyImage(CoolifyApplicationSummary app) {
        requireImageDeployment(app);
        if (!policy.product().repository.equals(app.imageRepository()) || !policy.immutableTag().equals(app.imageTag())) throw denied();
    }

    private void requireImageDeployment(CoolifyApplicationSummary app) {
        // Only Coolify's Docker Image build pack resolves the sha256- field to a digest pull.
        if (app.raw()==null || !"dockerimage".equals(app.raw().path("build_pack").asText())
            || app.raw().hasNonNull("dockerfile") || !"8080".equals(app.raw().path("ports_exposes").asText()))
            throw denied();
    }

    private String domains(String value) {
        var urls = Arrays.stream(required(value,65535).split(",",-1)).map(String::trim).toList();
        if (urls.stream().distinct().count()!=urls.size()) throw denied();
        for (String url : urls) {
            URI parsed;
            try { parsed=URI.create(url); } catch (IllegalArgumentException ex) { throw denied(); }
            if (parsed.getHost()==null || !url.equals("https://"+parsed.getHost().toLowerCase(java.util.Locale.ROOT))) throw denied();
        }
        return String.join(",",urls);
    }
}
