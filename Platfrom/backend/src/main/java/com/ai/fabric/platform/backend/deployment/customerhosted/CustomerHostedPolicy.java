package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.ManagedDeploymentProfileCatalog;
import com.fasterxml.jackson.databind.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import java.nio.charset.StandardCharsets;

import static com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedContracts.*;

/** Export boundary: unsupported privileged dependencies block export; no feature is silently removed. */
public final class CustomerHostedPolicy {
    public static final String CONTRACT = "loomai-customer-hosted-compose-v1";
    private static final Pattern CREDENTIAL_FIELD = Pattern.compile(
        "(?i)^(?:[a-z0-9]+[-_]?)?(api[-_]?key|password|token|secret|access[-_]?key|secret[-_]?key|authorization|clientSecret|signingKey|privateKey)$");
    private static final Set<String> SIGNED_QUERY_FIELDS = Set.of("sig", "signature", "x-amz-credential", "x-amz-signature",
        "x-amz-security-token", "x-goog-credential", "x-goog-signature");
    private CustomerHostedPolicy() { }

    public static List<Blocker> blockers(DeploymentVersionEntity version, ObjectMapper mapper) {
        List<Blocker> result = new ArrayList<>();
        JsonNode provider = tree(version.getProviderConfigJson(), mapper);
        JsonNode behavior = tree(version.getBehaviorConfigJson(), mapper);
        JsonNode actions = tree(version.getActionsConfigJson(), mapper);
        if (!Set.of("CONVERSATIONAL", "SMART_BRAIN", "AGENTIC_SPECIALIST_TEAM").contains(behavior.path("type").asText()))
            result.add(new Blocker("BEHAVIOR_NOT_SUPPORTED", "The published behavior has no supported immutable runtime contract."));
        if (!"openai".equals(ManagedDeploymentProfileCatalog.resolveLlmProvider(provider))
            || !"openai".equals(ManagedDeploymentProfileCatalog.resolveEmbeddingProvider(provider))
            || ManagedDeploymentProfileCatalog.selectedLlmProviders(provider).stream().anyMatch(p -> !"openai".equals(p))
            || ManagedDeploymentProfileCatalog.providerEnableFallback(provider))
            result.add(new Blocker("BYOK_PROVIDER_NOT_SUPPORTED", "Initial BYOK export requires OpenAI without provider fallback."));
        if (!"lucene".equals(ManagedDeploymentProfileCatalog.resolveVectorStrategy(provider)))
            result.add(new Blocker("VECTOR_PROVIDER_NOT_SUPPORTED", "Initial export requires a customer-local Lucene index; no shared vector credentials are portable."));
        if (com.ai.fabric.platform.backend.desk.DeskTargetConfigurationResolver.usesDesk(behavior)
            || com.ai.fabric.platform.backend.desk.DeskSupportTicketConfiguration.requested(actions, tree(version.getRoutingConfigJson(), mapper)))
            result.add(new Blocker("MANAGED_DESK_NOT_PORTABLE", "Managed Desk credentials and broker bindings cannot be transferred to a customer-controlled host."));
        // Standalone exports explicitly turn off the provider budget. Never ship an unmetered goal host.
        if (com.ai.fabric.platform.backend.deployment.specialist.WorkflowAssistanceCompiler.applicationTask(behavior))
            result.add(new Blocker("BACKGROUND_BUDGET_REQUIRED",
                "Background tasks need a runtime spending allowance. Use a budgeted target or disable background tasks before export."));
        if (containsMcp(actions))
            result.add(new Blocker("MANAGED_MCP_NOT_PORTABLE", "The current MCP adapter requires a privileged LoomAI execution broker; customer-hosted MCP is not yet supported."));
        for (String value : configs(version)) if (privilegedBinding(tree(value, mapper))) {
            result.add(new Blocker("PRIVILEGED_PLATFORM_DEPENDENCY", "An internal authoring, managed service or control credential dependency has no customer-hosted contract."));
            break;
        }
        if (com.ai.fabric.platform.backend.deployment.service.KnowledgeRetrievalSettings.rerankingEnabled(provider))
            result.add(new Blocker("RERANKING_NOT_SUPPORTED", "A separate customer-funded reranking contract is required."));
        for (String value : configs(version)) if (containsCredential(tree(value, mapper))) {
            result.add(new Blocker("INLINE_CREDENTIAL_NOT_EXPORTABLE", "Remove inline credentials from the published configuration and publish a secret-reference-only version."));
            break;
        }
        return List.copyOf(result);
    }

    public static void requireEligible(DeploymentVersionEntity version, ObjectMapper mapper) {
        var blockers = blockers(version, mapper);
        if (!blockers.isEmpty()) throw conflict(blockers.getFirst().code());
    }

    public static Set<String> placeholders(JsonNode... nodes) {
        var refs = new TreeSet<String>();
        for (JsonNode node : nodes) collectReferences(node, refs);
        return refs;
    }
    private static boolean containsMcp(JsonNode node) {
        for (var action : node.path("actions")) {
            if ("mcp-tool".equalsIgnoreCase(action.path("adapterType").asText())
                || "mcp-tool".equalsIgnoreCase(action.path("execution").path("adapterType").asText())
                || action.path("execution").path("mcp").isObject()) return true;
        }
        return false;
    }
    private static boolean privilegedBinding(JsonNode node) {
        return privilegedBinding(node, "");
    }
    private static boolean privilegedBinding(JsonNode node, String field) {
        if (node.isTextual()) {
            String value = node.asText();
            boolean privilegedScope = Set.of("requiredScopes", "scopes").contains(field) && value.equals("configuration:author");
            boolean endpointReference = field.toLowerCase(Locale.ROOT).matches(".*(url|uri|endpoint|secretref|apisecretref)$");
            return privilegedScope
                || (endpointReference && (value.contains(".railway.internal") || value.contains("${MANAGED_DESK_")
                    || value.contains("MCP_SECRET_SHOPIFY_BRIDGE_TOKEN_BROKER_API_KEY")));
        }
        if (node.isObject()) for (var it = node.fields(); it.hasNext();) {
            var entry = it.next();
            if (Set.of("managedServiceRef", "managedProductServiceRef", "platformBrokerRef").contains(entry.getKey())
                && entry.getValue().isTextual() && !entry.getValue().asText().isBlank()) return true;
            if (privilegedBinding(entry.getValue(), entry.getKey())) return true;
        }
        if (node.isArray()) for (var child : node) if (privilegedBinding(child, field)) return true;
        return false;
    }
    private static void collectReferences(JsonNode node, Set<String> refs) {
        if (node.isTextual()) {
            var matcher = Pattern.compile("\\$\\{(?:secret:)?([A-Z][A-Z0-9_]{1,127})}").matcher(node.asText());
            while (matcher.find()) refs.add(matcher.group(1));
        }
        for (var child : node) collectReferences(child, refs);
    }

    public static boolean customerKeyRelease(DeploymentEntity deployment, DeploymentReleaseEntity release, ObjectMapper mapper) {
        if (release.getProviderType() != DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE) return false;
        JsonNode details = tree(release.getProvisioningDetailsJson(), mapper).path("customerHosted");
        if (!CONTRACT.equals(details.path("contract").asText())
            || !"CUSTOMER_KEY".equals(details.path("fundingMode").asText())
            || !details.path("confirmCustomerManagedCredentials").asBoolean()
            || !Objects.equals(deployment.getId(), release.getDeploymentId())
            || !Objects.equals(deployment.getId(), details.path("deploymentId").asText())
            || !Objects.equals(deployment.getCustomerId(), details.path("customerId").asText())
            || !Objects.equals(deployment.getTenantId(), details.path("tenantId").asText())
            || !Objects.equals(release.getTargetProfileId(), details.path("targetId").asText())
            || !Objects.equals(release.getDeploymentVersionId(), details.path("versionId").asText())
            || !Objects.equals(release.getSourceArtifactId(), details.path("sourceArtifactId").asText()))
            throw conflict("CUSTOMER_HOSTED_OWNERSHIP_CHANGED");
        return true;
    }

    /** Shared external document boundary: no managed handle or mutable deployment-global endpoint is trusted. */
    public static String verifiedRuntimeOrigin(DeploymentEntity deployment, DeploymentTargetProfileEntity target,
                                               DeploymentReleaseEntity release, DeploymentVersionEntity version) {
        var mapper = new ObjectMapper();
        if (target.getProviderType() != DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE
            || !com.ai.fabric.platform.backend.deployment.service.CustomerHostedTargetOwnership.belongsTo(deployment, target)
            || !target.isActive() || target.getProviderType() != release.getProviderType()
            || !"APPLIED_VERIFIED".equals(release.getStatus()) || !"ACTIVE".equals(release.getProvisioningStatus())
            || !"PASSED".equals(release.getVerificationStatus()) || release.getAppliedAt() == null
            || !deployment.getId().equals(version.getDeploymentId()) || !Objects.equals(release.getDeploymentVersionId(), version.getId())
            || !"PUBLISHED".equals(version.getStatus()))
            throw conflict("Verify this customer-hosted installation before managing documents.");
        customerKeyRelease(deployment, release, mapper);
        var details = tree(release.getProvisioningDetailsJson(), mapper);
        var metadata = details.path("customerHosted");
        if (!metadata.equals(tree(target.getProviderConfigJson(), mapper).path("customerHosted"))
            || !Objects.equals(version.getConfigHash(), metadata.path("versionConfigHash").asText())
            || !metadata.path("runtimeBaseUrl").asText().equals(details.path("runtimeBaseUrl").asText())
            || !details.hasNonNull("customerHostedVerifiedAt"))
            throw conflict("Customer-hosted document target evidence has changed. Verify the installation again.");
        return metadata.path("runtimeBaseUrl").asText();
    }

    public static boolean hasDocumentDataset(DeploymentVersionEntity version) {
        for (var dataset : tree(version.getMarketplaceDatasetConfigJson(), new ObjectMapper()).path("datasets"))
            if ("EXTERNAL_DOCUMENT_STORAGE".equals(dataset.path("ingestionMode").asText())) return true;
        return false;
    }

    static List<String> configs(DeploymentVersionEntity version) {
        return Arrays.asList(version.getActionsConfigJson(), version.getEntityConfigJson(), version.getRoutingConfigJson(),
            version.getProviderConfigJson(), version.getSecurityConfigJson(), version.getPromptConfigJson(),
            version.getKnowledgeSourceConfigJson(), version.getShellConfigJson(), version.getMarketplaceDatasetConfigJson(),
            version.getBehaviorConfigJson(), version.getCompositionProvenanceJson(), version.getManifestJson());
    }
    private static boolean containsCredential(JsonNode node) {
        if (node.isObject()) {
            for (var it = node.fields(); it.hasNext();) {
                var field = it.next();
                if (CREDENTIAL_FIELD.matcher(field.getKey()).matches() && field.getValue().isTextual()) {
                    if (literalCredential(field.getValue().asText())) return true;
                }
                if (field.getValue().isTextual() && urlCredential(field.getKey(), field.getValue().asText())) return true;
                if (containsCredential(field.getValue())) return true;
            }
        } else if (node.isArray()) for (var child : node) if (containsCredential(child)) return true;
        return false;
    }
    private static boolean literalCredential(String value) {
        String literal = value.replaceAll("\\$\\{[A-Za-z0-9_:\\-]+}", "").trim();
        return !value.isBlank() && !Set.of("", "Bearer", "Basic").contains(literal);
    }
    /** Export trust boundary: URI credentials must not escape in configuration artifacts. No URL is fetched. */
    private static boolean urlCredential(String field, String value) {
        if (!field.toLowerCase(Locale.ROOT).matches(".*(url|uri|endpoint|path)$") || value.isBlank()) return false;
        try {
            var uri = UriComponentsBuilder.fromUriString(value).build();
            if (uri.getUserInfo() != null) return true;
            for (var entry : uri.getQueryParams().entrySet()) {
                String name = UriUtils.decode(entry.getKey(), StandardCharsets.UTF_8);
                if (!CREDENTIAL_FIELD.matcher(name).matches() && !SIGNED_QUERY_FIELDS.contains(name.toLowerCase(Locale.ROOT))) continue;
                for (String queryValue : entry.getValue()) {
                    if (queryValue == null) continue;
                    String decoded = UriUtils.decode(queryValue, StandardCharsets.UTF_8);
                    if (!decoded.isBlank() && !decoded.matches("\\$\\{[A-Za-z0-9_:\\-]+}")) return true;
                }
            }
            return false;
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }
    static JsonNode tree(String json, ObjectMapper mapper) {
        try { return mapper.readTree(json == null || json.isBlank() ? "{}" : json); }
        catch (Exception invalid) { throw conflict("CUSTOMER_HOSTED_CONFIG_INVALID"); }
    }
    static ResponseStatusException conflict(String code) { return new ResponseStatusException(HttpStatus.CONFLICT, code); }
}
