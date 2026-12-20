package com.ai.fabric.platform.backend.deployment.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import static com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.denied;
import static com.ai.fabric.platform.backend.deployment.service.PlatformManagedServiceOwnershipJournal.required;

/** One operator-reviewed source, never a caller-supplied URL, image or application to adopt. */
@ConfigurationProperties("platform.shared-transfer")
public record SharedServiceTransferPolicy(
    String registryId, String serviceRef, String environment, String sourceProfile, String sourceApplication,
    String sourceName, String destinationProfile, String sourceCommit, String imageDigest, String evidenceRef,
    String activationEvidence, String deploymentUuid, String legacyBridgeCommit,
    BridgePlacement bridgePlacement, EngageRecovery engageRecovery
) {
    public record BridgePlacement(String registeredProject, String registeredEnvironment,
                                  String liveProject, String liveEnvironment) { }
    // The operator verifies the token ID and instant_deploy flag in the private
    // controller audit. The regular API deliberately redacts sensitive fields.
    public record EngageRecovery(String intent, String application, long eventId, long tokenId,
                                 long teamId, long routeGeneration) { }
    enum Product {
        ENGAGE("STANDALONE_AI_WORKSPACE_SERVICE", "loomai-standalone-ai-workspace", ""),
        SHOPIFY("SHOPIFY_BRIDGE_SERVICE", "loomai-shopify-bridge", "-shopify-bridge"),
        MCP("MCP_EXECUTION_GATEWAY_SERVICE", "loomai-mcp-execution-gateway", "-mcp-execution-gateway");

        final String kind;
        final String repository;
        final String tagSuffix;
        Product(String kind, String name, String tagSuffix) {
            this.kind = kind;
            this.repository = "ghcr.io/mahmoudashraf/" + name;
            this.tagSuffix = tagSuffix;
        }
    }

    Product product() {
        required(registryId,64);
        required(environment,64);
        required(sourceName,255);
        required(sourceApplication,128);
        if (required(sourceProfile,96).equals(required(destinationProfile,96))
            || !required(sourceCommit,40).matches("[a-f0-9]{40}")
            || !required(imageDigest,71).matches("sha256:[a-f0-9]{64}")
            || !required(evidenceRef,96).matches("[a-zA-Z0-9._-]+")) throw denied();
        var selected = switch (required(serviceRef,128)) {
            case "loomai-engage-web" -> Product.ENGAGE;
            case "shopify-bridge-prod" -> Product.SHOPIFY;
            case "mcp-execution-gateway" -> Product.MCP;
            default -> throw denied();
        };
        if (legacyBridgeCommit != null && (selected != Product.SHOPIFY
            || !legacyBridgeCommit.matches("[a-f0-9]{40}") || sourceCommit.equals(legacyBridgeCommit))) throw denied();
        if (bridgePlacement != null) {
            if (selected != Product.SHOPIFY || legacyBridgeCommit == null
                || required(bridgePlacement.registeredProject(),128).equals(required(bridgePlacement.liveProject(),128))
                || required(bridgePlacement.registeredEnvironment(),128).equals(required(bridgePlacement.liveEnvironment(),128)))
                throw denied();
        }
        if (engageRecovery != null && (selected != Product.ENGAGE || activationEvidence != null || deploymentUuid != null
            || !required(engageRecovery.intent(),64).matches("sown-[0-9a-f-]{36}")
            || !required(engageRecovery.application(),128).matches("[a-z0-9]{24}")
            || engageRecovery.application().equals(sourceApplication) || engageRecovery.eventId() < 1
            || engageRecovery.tokenId() < 1 || engageRecovery.teamId() < 0 || engageRecovery.routeGeneration() < 1))
            throw denied();
        return selected;
    }

    String legacyImageTag() {
        return (legacyBridgeCommit == null ? sourceCommit : legacyBridgeCommit) + product().tagSuffix;
    }

    String immutableTag() { return "sha256-" + imageDigest.substring(7); }

    void requireActivationReview() {
        if (!required(activationEvidence,96).matches("[a-zA-Z0-9._-]+") || evidenceRef.equals(activationEvidence)
            || !required(deploymentUuid,128).matches("[a-zA-Z0-9_-]+")) throw denied();
    }
}
