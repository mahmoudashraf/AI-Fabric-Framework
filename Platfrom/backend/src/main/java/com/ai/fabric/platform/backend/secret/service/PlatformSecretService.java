package com.ai.fabric.platform.backend.secret.service;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretCleanupPolicy;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretOwnerType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretScopeType;
import com.ai.fabric.platform.backend.secret.model.PlatformSecretSummary;
import com.ai.fabric.platform.backend.secret.repository.PlatformSecretRepository;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class PlatformSecretService {

    public static final String MANAGED_SECRET_PREFIX = "MANAGED_";
    private static final Map<String, SecretDefinition> SUPPORTED_SECRETS = createSupportedSecrets();

    private final PlatformSecretRepository platformSecretRepository;
    private final PlatformAuditService platformAuditService;
    private final Environment environment;

    public PlatformSecretService(PlatformSecretRepository platformSecretRepository,
                                 PlatformAuditService platformAuditService,
                                 Environment environment) {
        this.platformSecretRepository = platformSecretRepository;
        this.platformAuditService = platformAuditService;
        this.environment = environment;
    }

    public List<PlatformSecretSummary> listSecrets() {
        Map<String, PlatformSecretEntity> stored = new LinkedHashMap<>();
        platformSecretRepository.findAll().forEach(secret -> stored.put(secret.getName(), secret));
        return SUPPORTED_SECRETS.entrySet().stream()
            .map(entry -> toSummary(entry.getKey(), entry.getValue(), stored.get(entry.getKey())))
            .toList();
    }

    public List<String> requiredSecretNames() {
        return SUPPORTED_SECRETS.entrySet().stream()
            .filter(entry -> entry.getValue().required())
            .map(Map.Entry::getKey)
            .toList();
    }

    public List<PlatformSecretSummary> listDeploymentSecrets(String deploymentId) {
        return platformSecretRepository.findByScopeTypeAndDeploymentIdOrderByUpdatedAtDesc(
            PlatformSecretScopeType.DEPLOYMENT_OVERRIDE, deploymentId).stream()
            .filter(secret -> deploymentId.equals(secret.getDeploymentId()) && secret.getTargetProfileId() == null)
            .map(secret -> toSummary(secret.getName(), new SecretDefinition(secret.getName(), "Customer-supplied deployment credential.", false), secret))
            .toList();
    }

    public boolean isSecretPresent(String name) {
        return resolveSecret(name) != null;
    }

    public boolean isSupportedSecretName(String name) {
        return SUPPORTED_SECRETS.containsKey(name);
    }

    public PlatformSecretSummary describeSecret(String name) {
        SecretDefinition definition = SUPPORTED_SECRETS.get(name);
        if (definition == null) {
            if (!isManagedSecretName(name)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported platform secret: " + name);
            }
            definition = managedSecretDefinition();
        }
        PlatformSecretEntity stored = platformSecretRepository.findById(name).orElse(null);
        return toSummary(name, definition, stored);
    }

    public String resolveSecret(String name) {
        requireOrdinarySecret(name);
        return resolveSecretValue(name, platformSecretRepository.findById(name).orElse(null));
    }

    private String resolveSecretValue(String name, PlatformSecretEntity stored) {
        SecretDefinition definition = SUPPORTED_SECRETS.get(name);
        if (stored != null && stored.getSecretValue() != null && !stored.getSecretValue().isBlank()) {
            return stored.getSecretValue();
        }
        if (definition == null) {
            return null;
        }
        String envValue = environment.getProperty(name);
        if (envValue != null && !envValue.isBlank()) {
            return envValue;
        }
        if (definition.required()) {
            return null;
        }
        return null;
    }

    private static void requireOrdinarySecret(String name) {
        // Never export a worker signing credential through editable provider, connector or header placeholders.
        if (name != null && name.startsWith(com.ai.fabric.platform.backend.deployment.authority.ExternalWorkerSecrets.PREFIX))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "WORKER_SECRET_REQUIRES_FROZEN_AUTHORITY");
    }

    /** Prevent a customer-authored reference from exporting another deployment or target's credential. */
    public String resolveSecretForDeployment(String name, String deploymentId, String targetProfileId) {
        requireOrdinarySecret(name);
        PlatformSecretEntity stored = platformSecretRepository.findById(name).orElse(null);
        if (stored != null && (stored.getDeploymentId() != null || stored.getTargetProfileId() != null)) {
            if (deploymentId == null || !deploymentId.equals(stored.getDeploymentId())
                || stored.getTargetProfileId() != null && (!stored.getTargetProfileId().equals(targetProfileId)
                    || stored.getScopeType() != PlatformSecretScopeType.DEPLOYMENT_MANAGED
                    || stored.getOwnerType() != PlatformSecretOwnerType.PLATFORM_MANAGED || !stored.isManagedByPlatform())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SECRET_MATERIALIZATION_SCOPE_MISMATCH");
            }
            // A missing owned value must never fall through to an identically named global environment value.
            return stored.getSecretValue() == null || stored.getSecretValue().isBlank() ? null : stored.getSecretValue();
        }
        return resolveSecretValue(name, stored);
    }

    public boolean isManagedSecretName(String name) {
        return name != null
            && name.startsWith(MANAGED_SECRET_PREFIX)
            && name.matches("^[A-Z0-9_]+$");
    }

    @Transactional
    public PlatformSecretSummary updateSecret(String name, String value) {
        SecretDefinition definition = requireSupportedSecret(name);
        if (value == null || value.isBlank()) {
            return clearSecret(name);
        }

        PlatformSecretEntity entity = platformSecretRepository.findById(name).orElseGet(PlatformSecretEntity::new);
        entity.setName(name);
        entity.setSecretValue(value.trim());
        entity.setUpdatedAt(Instant.now());
        applyGlobalMetadata(entity, name);
        platformSecretRepository.save(entity);
        platformAuditService.record(
            "SECRET_UPDATED",
            "PLATFORM_SECRET",
            name,
            Map.of("source", "DATABASE", "required", definition.required())
        );
        return toSummary(name, definition, entity);
    }

    @Transactional
    public PlatformSecretSummary upsertManagedSecret(String name, String value, Map<String, ?> auditDetails) {
        return storeManagedSecret(name, value, normalize(auditDetails == null ? null : auditDetails.get("deploymentId")),
            null, auditDetails);
    }

    @Transactional
    public PlatformSecretSummary upsertTargetManagedSecret(String name, String value, String deploymentId,
                                                           String targetProfileId, Map<String, ?> auditDetails) {
        String owner = normalize(deploymentId);
        String target = normalize(targetProfileId);
        if (owner == null || owner.length() > 64 || target == null || target.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Managed target secrets require deploymentId and targetProfileId.");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        if (auditDetails != null) details.putAll(auditDetails);
        details.put("deploymentId", owner);
        details.put("targetProfileId", target);
        return storeManagedSecret(name, value, owner, target, details);
    }

    private PlatformSecretSummary storeManagedSecret(String name, String value, String deploymentId,
                                                      String targetProfileId, Map<String, ?> auditDetails) {
        if (!isManagedSecretName(name)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported managed platform secret name: " + name);
        }
        PlatformSecretEntity entity = platformSecretRepository.findById(name).orElseGet(PlatformSecretEntity::new);
        String reportedTarget = normalize(auditDetails == null ? null : auditDetails.get("targetProfileId"));
        if (entity.getName() != null && (entity.getScopeType() != PlatformSecretScopeType.DEPLOYMENT_MANAGED
            || entity.getDeploymentId() != null && deploymentId != null && !entity.getDeploymentId().equals(deploymentId)
            || entity.getTargetProfileId() != null && (targetProfileId != null && !entity.getTargetProfileId().equals(targetProfileId)
                || reportedTarget != null && !entity.getTargetProfileId().equals(reportedTarget)))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Managed secret ownership cannot be reassigned.");
        }
        if (value == null || value.isBlank()) {
            return clearManagedSecret(name, auditDetails);
        }

        String retainedDeploymentId = entity.getDeploymentId();
        entity.setName(name);
        entity.setSecretValue(value.trim());
        entity.setUpdatedAt(Instant.now());
        applyManagedMetadata(entity, name, auditDetails);
        entity.setDeploymentId(deploymentId == null ? retainedDeploymentId : deploymentId);
        if (targetProfileId != null) entity.setTargetProfileId(targetProfileId);
        platformSecretRepository.save(entity);
        platformAuditService.record(
            "MANAGED_SECRET_UPDATED",
            "PLATFORM_SECRET",
            name,
            auditDetails == null ? Map.of() : Map.copyOf(auditDetails)
        );
        return toSummary(name, managedSecretDefinition(), entity);
    }

    @Transactional
    public PlatformSecretSummary clearManagedSecret(String name, Map<String, ?> auditDetails) {
        if (!isManagedSecretName(name)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported managed platform secret name: " + name);
        }
        platformSecretRepository.deleteById(name);
        platformAuditService.record(
            "MANAGED_SECRET_CLEARED",
            "PLATFORM_SECRET",
            name,
            auditDetails == null ? Map.of() : Map.copyOf(auditDetails)
        );
        return toSummary(name, managedSecretDefinition(), null);
    }

    @Transactional
    public PlatformSecretSummary clearSecret(String name) {
        SecretDefinition definition = requireSupportedSecret(name);
        platformSecretRepository.deleteById(name);
        platformAuditService.record(
            "SECRET_CLEARED",
            "PLATFORM_SECRET",
            name,
            Map.of("required", definition.required())
        );
        return toSummary(name, definition, null);
    }

    private PlatformSecretSummary toSummary(String name,
                                            SecretDefinition definition,
                                            PlatformSecretEntity stored) {
        boolean databasePresent = stored != null
            && stored.getSecretValue() != null
            && !stored.getSecretValue().isBlank();
        boolean envPresent = false;
        if (!databasePresent) {
            String envValue = environment.getProperty(name);
            envPresent = envValue != null && !envValue.isBlank();
        }

        String source = databasePresent ? "DATABASE" : envPresent ? "ENV" : "MISSING";
        boolean present = databasePresent || envPresent;
        String updatedAt = stored == null || stored.getUpdatedAt() == null
            ? null
            : stored.getUpdatedAt().toString();

        return new PlatformSecretSummary(
            name,
            definition.displayName(),
            definition.description(),
            definition.required(),
            present,
            source,
            updatedAt,
            stored == null || stored.getScopeType() == null ? inferredScopeType(name).name() : stored.getScopeType().name(),
            stored == null || stored.getOwnerType() == null ? inferredOwnerType(name).name() : stored.getOwnerType().name(),
            stored == null || stored.getSecretPurpose() == null || stored.getSecretPurpose().isBlank()
                ? inferredSecretPurpose(name)
                : stored.getSecretPurpose(),
            stored != null ? stored.getDeploymentId() : null,
            stored != null && stored.isManagedByPlatform(),
            stored == null || stored.getCleanupPolicy() == null ? inferredCleanupPolicy(name).name() : stored.getCleanupPolicy().name(),
            stored == null ? null : stored.getTargetProfileId()
        );
    }

    private void applyGlobalMetadata(PlatformSecretEntity entity, String name) {
        entity.setScopeType(PlatformSecretScopeType.GLOBAL_PLATFORM);
        entity.setDeploymentId(null);
        entity.setTargetProfileId(null);
        entity.setSecretPurpose(name);
        entity.setOwnerType(PlatformSecretOwnerType.PLATFORM);
        entity.setManagedByPlatform(false);
        entity.setCleanupPolicy(PlatformSecretCleanupPolicy.KEEP);
    }

    private void applyManagedMetadata(PlatformSecretEntity entity, String name, Map<String, ?> auditDetails) {
        entity.setScopeType(PlatformSecretScopeType.DEPLOYMENT_MANAGED);
        String deploymentId = auditDetails == null ? null : normalize(auditDetails.get("deploymentId"));
        entity.setDeploymentId(deploymentId);
        entity.setSecretPurpose(inferredSecretPurpose(name));
        entity.setOwnerType(PlatformSecretOwnerType.PLATFORM_MANAGED);
        entity.setManagedByPlatform(true);
        entity.setCleanupPolicy(PlatformSecretCleanupPolicy.DELETE_ON_HARD_DELETE);
    }

    private PlatformSecretScopeType inferredScopeType(String name) {
        return isManagedSecretName(name)
            ? PlatformSecretScopeType.DEPLOYMENT_MANAGED
            : PlatformSecretScopeType.GLOBAL_PLATFORM;
    }

    private PlatformSecretOwnerType inferredOwnerType(String name) {
        return isManagedSecretName(name)
            ? PlatformSecretOwnerType.PLATFORM_MANAGED
            : PlatformSecretOwnerType.PLATFORM;
    }

    private PlatformSecretCleanupPolicy inferredCleanupPolicy(String name) {
        return isManagedSecretName(name)
            ? PlatformSecretCleanupPolicy.DELETE_ON_HARD_DELETE
            : PlatformSecretCleanupPolicy.KEEP;
    }

    private String inferredSecretPurpose(String name) {
        if (name == null) {
            return null;
        }
        if (SUPPORTED_SECRETS.containsKey(name)) {
            return name;
        }
        if (name.startsWith("MANAGED_PINECONE_API_KEY_DEP_")) {
            return "PINECONE_API_KEY";
        }
        if (name.startsWith("MANAGED_QDRANT_DB_API_KEY_DEP_")) {
            return "QDRANT_API_KEY";
        }
        if (name.startsWith("MANAGED_MILVUS_USERNAME_DEP_") || name.startsWith("MANAGED_MILVUS_PASSWORD_DEP_")) {
            return "MILVUS_RUNTIME_CREDENTIALS";
        }
        if (name.startsWith("MANAGED_EXTERNAL_VECTOR_TOKEN_")) {
            return "MILVUS_TOKEN";
        }
        if (name.startsWith("MANAGED_VECTORIZATION_RUNNER_TOKEN_DEP_")) {
            return "VECTORIZATION_RUNNER_REGISTRATION_TOKEN";
        }
        if (name.startsWith("MANAGED_RUNTIME_POSTGRES_PASSWORD_DEP_")) {
            return "RUNTIME_POSTGRES_PASSWORD";
        }
        return name;
    }

    private String normalize(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private SecretDefinition requireSupportedSecret(String name) {
        SecretDefinition definition = SUPPORTED_SECRETS.get(name);
        if (definition == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported platform secret: " + name);
        }
        return definition;
    }

    private SecretDefinition managedSecretDefinition() {
        return new SecretDefinition(
            "Managed Platform Secret",
            "Deployment-scoped managed secret stored by Platform automation for provisioned services and source integrations.",
            false
        );
    }

    private static Map<String, SecretDefinition> createSupportedSecrets() {
        Map<String, SecretDefinition> secrets = new LinkedHashMap<>();
        secrets.put(
            "OPENAI_API_KEY",
            new SecretDefinition(
                "OpenAI API Key",
                "Provider credential used by runtime deployments that target OpenAI.",
                true
            )
        );
        secrets.put(
            "ANTHROPIC_API_KEY",
            new SecretDefinition(
                "Anthropic API Key",
                "Provider credential used by runtime deployments that target Anthropic.",
                false
            )
        );
        secrets.put(
            "AZURE_OPENAI_API_KEY",
            new SecretDefinition(
                "Azure OpenAI API Key",
                "Provider credential used by runtime deployments that target Azure OpenAI.",
                false
            )
        );
        secrets.put(
            "COHERE_API_KEY",
            new SecretDefinition(
                "Cohere API Key",
                "Provider credential used by runtime deployments that target Cohere.",
                false
            )
        );
        secrets.put(
            "GEMINI_API_KEY",
            new SecretDefinition(
                "Gemini API Key",
                "Provider credential used by runtime deployments that target Google Gemini.",
                false
            )
        );
        secrets.put(
            "CONNECTOR_API_KEY",
            new SecretDefinition(
                "Connector API Key",
                "Inbound API key used to protect deployed REST connector instances.",
                true
            )
        );
        secrets.put(
            "ACTIONS_CONNECTOR_API_KEY",
            new SecretDefinition(
                "Runtime To Connector API Key",
                "Shared key used by deployed runtimes when they call the REST connector.",
                true
            )
        );
        secrets.put(
            "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY",
            new SecretDefinition(
                "Runtime Trusted Backend API Key",
                "Shared machine credential used by trusted platform or storefront backends when they call private runtime deployments.",
                false
            )
        );
        secrets.put(
            "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY",
            new SecretDefinition(
                "Runtime Private Assertion Signing Key",
                "Signing key used by trusted private-runtime callers when they mint signed end-user or platform-proxy assertions for runtime /api/chat/me/* routes.",
                false
            )
        );
        secrets.put(
            "AI_FABRIC_RUNTIME_PUBLIC_TOKEN_SIGNING_KEY",
            new SecretDefinition(
                "Runtime Public Token Signing Key",
                "Signing key used by runtime deployments when they validate signed public bearer tokens for public-runtime integrations.",
                false
            )
        );
        secrets.put(
            "LOOMAI_ASSIGNMENT_API_KEY",
            new SecretDefinition(
                "LoomAI Consumer Runtime Assignment API Key",
                "Scoped machine credential used only by approved consumers to read their current runtime assignment.",
                false
            )
        );
        secrets.put(
            "PLATFORM_OPERATOR_API_KEY",
            new SecretDefinition(
                "Platform Operator API Key",
                "Optional platform API key that grants PLATFORM_OPERATOR access for approved headless automation.",
                false
            )
        );
        secrets.put(
            "PLATFORM_ADMIN_API_KEY",
            new SecretDefinition(
                "Platform Admin API Key",
                "Optional platform API key that grants PLATFORM_ADMIN access for approved headless automation.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_APP_API_KEY",
            new SecretDefinition(
                "Shopify App API Key",
                "Client identifier used by the shared Shopify Bridge Service for Shopify OAuth install flow and merchant session verification.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_APP_API_SECRET",
            new SecretDefinition(
                "Shopify App API Secret",
                "Client secret used by the shared Shopify Bridge Service for Shopify OAuth install flow, token exchange, and session signature verification.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_WEBHOOK_SHARED_SECRET",
            new SecretDefinition(
                "Shopify Webhook Shared Secret",
                "Optional override secret used by the shared Shopify Bridge Service when verifying incoming Shopify webhooks. When absent, the Shopify app API secret is used.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_ADMIN_API_KEY",
            new SecretDefinition(
                "Shopify Bridge Admin API Key",
                "Private operator key used by platform verification jobs to call shared Shopify Bridge admin endpoints for live store readiness checks.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_SHARED_SECRET",
            new SecretDefinition(
                "Shopify Bridge Shared Secret",
                "Shared credential used by deployment connectors when they call the managed Shopify Bridge Service.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_ADMIN_ACCESS_TOKEN",
            new SecretDefinition(
                "Shopify Test Store Admin API Token",
                "Optional Shopify Admin API token used only by live verification jobs that inspect or manage the configured Shopify test store.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_MERCHANT_AUTHORIZATION",
            new SecretDefinition(
                "Shopify Merchant Verification Authorization",
                "Optional merchant-session authorization value used by live Shopify verification jobs when a merchant-authenticated path is required.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_CLIENT_ID",
            new SecretDefinition(
                "Shopify Customer Account MCP Client ID",
                "External Shopify Customer Account MCP OAuth client identifier used after protected customer data posture is approved.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_CLIENT_SECRET",
            new SecretDefinition(
                "Shopify Customer Account MCP Client Secret",
                "External Shopify Customer Account MCP OAuth client secret used by the Bridge callback to exchange PKCE authorization codes.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_PROTECTED_DATA_APPROVED",
            new SecretDefinition(
                "Shopify Customer Account MCP Protected Data Approval Flag",
                "Set to true only after protected customer data posture is approved for the target Shopify Customer Account MCP actions.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_REDIRECT_URI",
            new SecretDefinition(
                "Shopify Customer Account MCP Redirect URI",
                "Registered Customer Account MCP OAuth/PKCE redirect URI for the staging Bridge customer login callback.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_STOREFRONT_DOMAIN",
            new SecretDefinition(
                "Shopify Customer Account MCP Storefront Domain",
                "Optional custom storefront domain used for Shopify Customer Account OAuth discovery and safe post-login returns while sessions remain bound to the canonical myshopify.com shop.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_STATE_TTL",
            new SecretDefinition(
                "Shopify Customer Account MCP Auth State TTL",
                "Optional Bridge Customer Account OAuth state TTL, for example PT10M.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_SESSION_TTL",
            new SecretDefinition(
                "Shopify Customer Account MCP Session TTL",
                "Optional Bridge Customer Account shopper-session binding TTL, for example P30D.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_CONNECT_TIMEOUT",
            new SecretDefinition(
                "Shopify Customer Account MCP Connect Timeout",
                "Optional Bridge Customer Account OAuth discovery/token connect timeout, for example PT5S.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_READ_TIMEOUT",
            new SecretDefinition(
                "Shopify Customer Account MCP Read Timeout",
                "Optional Bridge Customer Account OAuth discovery/token read timeout, for example PT30S.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CUSTOMER_ACCOUNT_MCP_SCOPES",
            new SecretDefinition(
                "Shopify Customer Account MCP Scopes",
                "Allowed Customer Account MCP OAuth scopes, for example customer-account-mcp-api:full.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CHECKOUT_MCP_CLIENT_ID",
            new SecretDefinition(
                "Shopify Checkout MCP Client ID",
                "Checkout MCP client identifier from Shopify Dev Dashboard Catalog for agentic checkout live verification.",
                false
            )
        );
        secrets.put(
            "SHOPIFY_BRIDGE_CHECKOUT_MCP_CLIENT_SECRET",
            new SecretDefinition(
                "Shopify Checkout MCP Client Secret",
                "Checkout MCP client secret from Shopify Dev Dashboard Catalog. Used only by the managed MCP Execution Gateway.",
                false
            )
        );
        secrets.put(
            "PARTNER_SUPABASE_JWT",
            new SecretDefinition(
                "Partner Verification Supabase JWT",
                "Short-lived test partner Supabase access token used only by the platform release gate to verify Partner Enablement authenticated flows.",
                false
            )
        );
        secrets.put(
            "QDRANT_API_KEY",
            new SecretDefinition(
                "Qdrant API Key",
                "Optional credential used when platform-managed deployments target a protected Qdrant cluster.",
                false
            )
        );
        secrets.put(
            "QDRANT_CLOUD_MANAGEMENT_API_KEY",
            new SecretDefinition(
                "Qdrant Cloud Management API Key",
                "Management credential used by the platform when it provisions Qdrant Cloud clusters and deployment-scoped database API keys.",
                false
            )
        );
        secrets.put(
            "PINECONE_API_KEY",
            new SecretDefinition(
                "Pinecone API Key",
                "Provider credential used when platform-managed deployments target Pinecone.",
                false
            )
        );
        secrets.put(
            "WEAVIATE_API_KEY",
            new SecretDefinition(
                "Weaviate API Key",
                "Optional credential used when platform-managed deployments target a protected Weaviate cluster.",
                false
            )
        );
        secrets.put(
            "ZILLIZ_CLOUD_API_KEY",
            new SecretDefinition(
                "Zilliz Cloud API Key",
                "Management credential used by the platform when it provisions or cleans up platform-managed Zilliz Cloud clusters for Milvus deployments.",
                false
            )
        );
        secrets.put(
            "MILVUS_TOKEN",
            new SecretDefinition(
                "Milvus Token",
                "Runtime token for Milvus token-authenticated profiles. Required external bindings use target-scoped secrets only.",
                false
            )
        );
        secrets.put(
            "MILVUS_USERNAME",
            new SecretDefinition(
                "Milvus Username",
                "Optional username used when platform-managed deployments authenticate to Milvus.",
                false
            )
        );
        secrets.put(
            "MILVUS_PASSWORD",
            new SecretDefinition(
                "Milvus Password",
                "Optional password used when platform-managed deployments authenticate to Milvus.",
                false
            )
        );
        secrets.put(
            "PLATFORM_ARTIFACT_SIGNING_KEY",
            new SecretDefinition(
                "Platform Artifact Signing Key",
                "Signing key used to generate deployment artifact URLs for runtime and connector config delivery.",
                true
            )
        );
        secrets.put(
            "COOLIFY_STAGING_API_TOKEN",
            new SecretDefinition(
                "Coolify Staging API Token",
                "Bearer token used by operator automation to verify and provision applications on the staging Coolify host.",
                false
            )
        );
        secrets.put(
            "COOLIFY_PRODUCTION_API_TOKEN",
            new SecretDefinition(
                "Coolify Production API Token",
                "Bearer token used by operator automation to verify and provision applications on the production Coolify host.",
                false
            )
        );
        return Map.copyOf(secrets);
    }

    private record SecretDefinition(
        String displayName,
        String description,
        boolean required
    ) {
    }
}
