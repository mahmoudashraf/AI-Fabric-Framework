package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.aiworkspace.service.AIWorkspaceRouteStore;
import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnership.Context;
import com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.Receipt;
import com.ai.fabric.platform.backend.deployment.service.SharedServiceTransferPolicy.Product;
import com.ai.fabric.platform.backend.shopify.service.ShopifyStoreCredentialService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.denied;

/** Only short database operations. Never hold the route or registry locks across Coolify calls. */
@Service
@ConditionalOnProperty(name = "platform.shared-transfer.enabled", havingValue = "true")
@Transactional(propagation = Propagation.REQUIRED)
public class SharedServiceTransferStore {
    private static final String PREPARED = "MANAGED_TRANSFER_PREPARED";
    private static final String SUBJECT = "MANAGED_PRODUCT_SERVICE";
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PlatformManagedServiceOwnership ownership;
    private final AIWorkspaceRouteStore routes;
    private final PlatformAuditService audit;
    private final SharedServiceTransferPolicy policy;

    public SharedServiceTransferStore(JdbcTemplate jdbc, ObjectMapper mapper, PlatformManagedServiceOwnership ownership,
            AIWorkspaceRouteStore routes, PlatformAuditService audit, SharedServiceTransferPolicy policy) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.ownership = ownership;
        this.routes = routes;
        this.audit = audit;
        this.policy = policy;
    }

    record Placement(DeploymentTargetProfileEntity sourceProfile, DeploymentTargetProfileEntity targetProfile,
                     Context source, Context target, String domains, String sourceTag) { }
    record Snapshot(String fingerprint, AIWorkspaceRouteStore.TransferRoutes routes, int stores,
                    boolean legacyAliases, boolean storeTierMismatch, PlatformManagedServiceOwnership.OriginReview origins) { }
    private record StoreProof(Map<String,Object> registration, Map<String,Object> owner,
                              String credentialRevision, boolean tierMismatch) { }

    public Snapshot snapshot(Placement placement) {
        var product = policy.product();
        var records = jdbc.queryForList("""
            SELECT details_json,base_url,private_network_url,secret_name,health_path,service_root,dockerfile_path
              FROM platform_managed_product_services
             WHERE id=? AND service_ref=? AND service_kind=? AND environment_scope=?
               AND deployment_mode='SHARED_PLATFORM_SERVICE' AND status='ACTIVE'
               AND desired_replicas=1 AND actual_replicas=1 AND deployment_id IS NULL
             FOR UPDATE
            """, policy.registryId(), policy.serviceRef(), product.kind, policy.environment());
        if (records.size()!=1) throw denied();
        var record = records.getFirst();
        var details = object((String)record.get("details_json"));
        boolean aliases = ownership.transferHasLegacyAliases(placement.source(),policy.sourceApplication());
        var source = placement.source().placement();
        if (!policy.registryId().equals(placement.source().owner().registryId())
            || !policy.sourceProfile().equals(placement.source().owner().targetProfileId())
            || !source.server().equals(details.path("coolifyServerUuid").asText(source.server()))
            || !source.destination().equals(details.path("coolifyDestinationUuid").asText(source.destination()))
            || !placement.domains().split(",")[0].equals(record.get("base_url"))
            || record.get("private_network_url") != null) throw denied();
        var ids = jdbc.queryForList("SELECT id FROM deployment_target_profiles WHERE id IN (?,?) ORDER BY id FOR UPDATE",
            String.class,policy.sourceProfile(),policy.destinationProfile());
        if (ids.size()!=2 || !placement.source().targetFingerprint().equals(ownership.targetFingerprint(policy.sourceProfile()))
            || !placement.target().targetFingerprint().equals(ownership.targetFingerprint(policy.destinationProfile()))) throw denied();

        AIWorkspaceRouteStore.TransferRoutes route = null;
        var origins = new PlatformManagedServiceOwnership.OriginReview(0,null);
        if (product == Product.ENGAGE) {
            route = routes.inspectTransfer(policy.registryId(),placement.sourceProfile(),policy.sourceApplication());
            if (!route.expected().stream().sorted().toList().equals(List.of(placement.domains().split(",")).stream().sorted().toList()))
                throw denied();
            origins = ownership.reviewEngageOrigins(placement.source(),policy.sourceApplication(),placement.domains());
        }
        StoreProof store = product == Product.ENGAGE ? null : storeSnapshot();
        var proof = mapper.createObjectNode();
        proof.put("clearDuplicateProviderIds",aliases);
        if (policy.bridgePlacement()!=null) proof.set("bridgePlacement",mapper.valueToTree(policy.bridgePlacement()));
        proof.set("registration",mapper.valueToTree(record));
        proof.set("store",mapper.valueToTree(store));
        proof.set("routes",mapper.valueToTree(route));
        proof.set("engageOrigins",mapper.valueToTree(origins));
        proof.set("placement",mapper.valueToTree(List.of(placement.source().targetFingerprint(),placement.target().targetFingerprint(),
            placement.source().location(),placement.target().location(),placement.domains(),placement.sourceTag(),
            policy.imageDigest(),policy.sourceCommit(),policy.registryId(),policy.serviceRef(),policy.sourceApplication(),
            policy.environment(),policy.evidenceRef())));
        return new Snapshot(DeploymentEvidenceFingerprint.hash(mapper,proof), route, store == null ? 0 : 1,
            aliases, store != null && store.tierMismatch(),origins);
    }

    private StoreProof storeSnapshot() {
        if (!jdbc.queryForList("""
            SELECT id FROM shopify_store_provisioning_jobs WHERE status IS NULL
                OR status NOT IN ('FAILED','CANCELLED','READY') OR lease_owner IS NOT NULL
            """).isEmpty()) throw denied();
        var stores = jdbc.queryForList("""
            SELECT c.id,c.shop_domain,c.product_service_id,c.customer_id,c.deployment_id,c.consumer_id,
                   c.install_status,c.sync_status,c.onboarding_status,c.widget_status,c.source_readiness_status,
                   c.details_json,s.service_ref,s.service_kind,s.status,s.environment_scope
              FROM shopify_store_connections c JOIN platform_managed_product_services s ON s.id=c.product_service_id
             ORDER BY c.id FOR UPDATE
            """);
        if (stores.size()!=1 || jdbc.queryForObject("SELECT COUNT(*) FROM shopify_store_connections", Long.class)!=1L)
            throw denied();
        var store = stores.getFirst();
        if (!"shopify-bridge-prod".equals(store.get("service_ref")) || !Product.SHOPIFY.kind.equals(store.get("service_kind"))
            || !policy.environment().equals(store.get("environment_scope"))
            || !"ACTIVE".equals(store.get("status")) || !"INSTALLED".equals(store.get("install_status"))
            || !"SYNCED".equals(store.get("sync_status")) || !"LIVE".equals(store.get("onboarding_status"))
            || !"ENABLED".equals(store.get("widget_status")) || !"READY".equals(store.get("source_readiness_status"))
            || (policy.product()==Product.SHOPIFY && !policy.registryId().equals(store.get("product_service_id")))) throw denied();
        var owners = jdbc.queryForList("""
            SELECT p.id,p.bound_release_id,p.bound_target_profile_id,p.binding_revision
              FROM platform_customers c JOIN platform_deployments d ON d.customer_id=c.id
              JOIN platform_consumers p ON p.customer_id=c.id AND p.bound_deployment_id=d.id
             WHERE c.id=? AND d.id=? AND LOWER(p.consumer_id)=LOWER(?)
               AND c.status='ACTIVE' AND p.status='ACTIVE'
               AND p.bound_release_id IS NOT NULL AND p.bound_target_profile_id IS NOT NULL FOR UPDATE
            """,store.get("customer_id"),store.get("deployment_id"),store.get("consumer_id"));
        if (owners.size()!=1) throw denied();
        var details = object((String)store.get("details_json"));
        var billing = details.path("billingState");
        var provisioned = details.path("packageState");
        var tiers = List.of("FREE","STARTER","ELITE");
        String billedTier = billing.path("tierKey").asText();
        String packageTier = provisioned.path("tierKey").asText();
        if (!"ACTIVE".equals(billing.path("status").asText()) || !tiers.contains(billedTier)
            || !tiers.contains(packageTier) || provisioned.path("packageKey").asText("").isBlank()
            || !details.path("webhook").isObject()) throw denied();
        return new StoreProof(store, owners.getFirst(), credentialRevision(store,details), !billedTier.equals(packageTier));
    }

    // This cutover covers the reviewed non-expiring installation only. Never fetch or refresh the token.
    private String credentialRevision(Map<String,Object> store, ObjectNode details) {
        var credentials = details.path("credentials");
        String shop = (String)store.get("shop_domain");
        if (shop==null || shop.isBlank() || !"READY".equals(credentials.path("status").asText())
            || !credentials.path("expiring").isBoolean() || credentials.path("expiring").asBoolean()
            || credentials.hasNonNull("refreshTokenSecretRef") || credentials.hasNonNull("accessTokenExpiresAt")
            || credentials.hasNonNull("refreshTokenExpiresAt") || credentials.path("scopesText").asText("").isBlank())
            throw denied();
        String ref = ShopifyStoreCredentialService.accessTokenSecretRef(shop);
        if (!ref.equals(credentials.path("accessTokenSecretRef").asText())) throw denied();
        var revisions = jdbc.query("""
            SELECT updated_at FROM platform_secrets WHERE name=? AND deployment_id=? AND target_profile_id IS NULL
              AND managed_by_platform=TRUE AND owner_type='PLATFORM_MANAGED' AND scope_type='DEPLOYMENT_MANAGED'
              FOR UPDATE
            """, (rs, row) -> rs.getTimestamp(1).toInstant().toString(),ref,store.get("deployment_id"));
        if (revisions.size()!=1) throw denied();
        return revisions.getFirst();
    }

    public void guard(Placement placement, Snapshot expected) {
        if (!expected.equals(snapshot(placement))) throw denied();
    }

    public void prepared(Placement placement, Snapshot expected, Receipt receipt) {
        guard(placement,expected);
        if (policy.bridgePlacement()!=null || policy.engageRecovery()!=null) {
            audit.record("MANAGED_TRANSFER_EXCEPTION_REVIEWED",SUBJECT,policy.registryId(),Map.of(
                "receiptId",receipt.id(),"sourceFingerprint",expected.fingerprint(),
                "evidence",policy.bridgePlacement()!=null ? policy.bridgePlacement() : policy.engageRecovery()));
        }
        audit.record(PREPARED,SUBJECT,policy.registryId(),Map.of(
            "sourceProfile",policy.sourceProfile(),"sourceApplication",policy.sourceApplication(),
            "destinationProfile",policy.destinationProfile(),"destinationApplication",receipt.uuid(),
            "sourceFingerprint",expected.fingerprint(),"receiptId",receipt.id(),"operatorEvidence",policy.evidenceRef(),
            "preservedTierMismatch",expected.storeTierMismatch(),
            "legacyImageTag",placement.sourceTag(),"destinationCommit",policy.sourceCommit()));
    }

    public void requirePrepared(Snapshot expected, Receipt receipt) {
        var events = jdbc.queryForList("""
            SELECT details_json FROM platform_audit_events WHERE target_type=? AND target_id=? AND action=?
            """, String.class,SUBJECT,policy.registryId(),PREPARED);
        if (events.size()!=1) throw denied();
        var event = object(events.getFirst());
        if (!expected.fingerprint().equals(event.path("sourceFingerprint").asText())
            || !receipt.id().equals(event.path("receiptId").asText())
            || !receipt.uuid().equals(event.path("destinationApplication").asText())) throw denied();
    }

    public void activate(Placement placement, Snapshot approved, Receipt receipt) {
        policy.requireActivationReview();
        jdbc.queryForObject("SELECT id FROM platform_managed_service_ownership_mutex WHERE id=1 FOR UPDATE", Integer.class);
        guard(placement,approved);
        requirePrepared(approved,receipt);
        if (jdbc.queryForList("""
            SELECT id FROM platform_managed_service_ownership WHERE id=? AND registry_id=? AND active_registry_id=?
              AND state='OWNED' AND resource_uuid=? AND target_profile_id=? AND service_ref=? AND service_kind=?
              AND endpoint=? AND parent_identity=? AND resource_name=? AND generation=1 FOR UPDATE
            """, String.class,receipt.id(),policy.registryId(),policy.registryId(),receipt.uuid(),policy.destinationProfile(),
            policy.serviceRef(),policy.product().kind,placement.target().location().endpoint(),placement.target().location().parent(),
            placement.target().location().name()).size()!=1) throw denied();

        var details = object(jdbc.queryForObject("SELECT details_json FROM platform_managed_product_services WHERE id=?",
            String.class,policy.registryId()));
        // Old display metadata is not evidence of the new controller's placement.
        details.remove("coolifyProjectName");
        details.put("coolifyApplicationName",placement.target().location().name())
            .put("coolifyServerUuid",placement.target().placement().server())
            .put("coolifyDestinationUuid",placement.target().placement().destination())
            .put("coolifyEnvironmentName",placement.target().connection().config().environmentName())
            .put("coolifyApplicationFqdn",placement.domains().split(",")[0]);
        if (approved.routes()!=null) {
            routes.transfer(policy.registryId(), placement.sourceProfile(), policy.sourceApplication(),
                placement.targetProfile(), receipt.uuid(), approved.routes());
            details.set("aiWorkspaceManagedDomains",mapper.valueToTree(approved.routes().managed()));
            details.remove(PlatformManagedServiceOwnership.ENGAGE_ORIGIN_PROOF);
            if (approved.origins().count()>0)
                details.put(PlatformManagedServiceOwnership.ENGAGE_ORIGIN_PROOF,approved.origins().fingerprint());
        }
        details.put("targetProfileId",policy.destinationProfile())
            .put("coolifyApplicationUuid",receipt.uuid())
            .put("coolifyProjectUuid",placement.target().placement().project())
            .put("coolifyEnvironmentUuid",placement.target().placement().environment())
            .put("coolifyFqdn",placement.domains())
            .put(PlatformManagedServiceOwnership.RECEIPT,receipt.id())
            .put("sharedOwnershipState","OWNED")
            .put("reviewedDockerTransfer",true)
            .put("imageRepository",policy.product().repository)
            .put("imageDigest",policy.imageDigest())
            .put("imageTag",policy.sourceCommit())
            .put("sourceCommit",policy.sourceCommit())
            .put("deploymentId",policy.deploymentUuid())
            .put("lastDeploymentId",policy.deploymentUuid());
        // The locked source was just rechecked: all three columns are null or exact Coolify aliases.
        if (jdbc.update("""
            UPDATE platform_managed_product_services SET details_json=?,updated_at=CURRENT_TIMESTAMP,
                   railway_project_id=NULL,railway_environment_id=NULL,railway_service_id=NULL WHERE id=?
            """,
            details.toString(),policy.registryId())!=1) throw denied();
        audit.record("MANAGED_TRANSFER_ACTIVATED",SUBJECT,policy.registryId(),Map.ofEntries(
            Map.entry("sourceProfile",policy.sourceProfile()),Map.entry("sourceApplication",policy.sourceApplication()),
            Map.entry("destinationProfile",policy.destinationProfile()),Map.entry("destinationApplication",receipt.uuid()),
            Map.entry("receiptId",receipt.id()),Map.entry("sourceFingerprint",approved.fingerprint()),
            Map.entry("clearedDuplicateProviderIds",approved.legacyAliases()),
            Map.entry("preservedTierMismatch",approved.storeTierMismatch()),
            Map.entry("operatorEvidence",policy.activationEvidence()),Map.entry("deploymentUuid",policy.deploymentUuid()),
            Map.entry("legacyImageTag",placement.sourceTag()),Map.entry("destinationCommit",policy.sourceCommit())));
    }

    private ObjectNode object(String value) {
        try { if (mapper.readTree(value) instanceof ObjectNode object) return object; }
        catch (Exception ignored) { /* Reject invalid records without including their contents. */ }
        throw denied();
    }
}
