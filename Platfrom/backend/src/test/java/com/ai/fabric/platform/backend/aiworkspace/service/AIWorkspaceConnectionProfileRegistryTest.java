package com.ai.fabric.platform.backend.aiworkspace.service;

import com.ai.fabric.platform.backend.aiworkspace.model.AIWorkspaceConnectionMode;
import com.ai.fabric.platform.backend.config.PlatformAIWorkspaceProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;

class AIWorkspaceConnectionProfileRegistryTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AIWorkspaceConnectionProfileRegistry registry = new AIWorkspaceConnectionProfileRegistry(
        new PlatformAIWorkspaceProperties(null, false, 0, null, null, null, null, null));

    @Test void specialistBootstrapIsPinnedToAnApprovedConsumerAndExactSite() {
        var env = new org.springframework.mock.env.MockEnvironment();
        var profiles = new AIWorkspaceConnectionProfileRegistry(
            new PlatformAIWorkspaceProperties(null, false, 0, null, null, null, null, null), env);
        String prefix = "platform.ai-workspace.specialist-adapter.";
        String code = AIWorkspaceConnectionProfileRegistry.SPECIALISTS;
        String origin = "https://owner.example.test:18443";
        var mode = AIWorkspaceConnectionMode.BACKEND_MEDIATED_PRIVATE_RUNTIME;
        assertThat(profiles.summaries()).noneMatch(p -> p.code().equals(code));
        assertThatThrownBy(() -> profiles.resolve(code, "1.0.0", mode, mapper.createObjectNode()))
            .isInstanceOf(ResponseStatusException.class);
        env.withProperty(prefix + "customer-id", "one").withProperty(prefix + "consumer-id", "app")
            .withProperty(prefix + "release-id", "release").withProperty(prefix + "origin", origin);
        assertThat(profiles.resolve(code, "1.0.0", mode, mapper.createObjectNode()).endpoint())
            .isEqualTo(origin + "/api/engage/bootstrap");
        assertThatThrownBy(() -> profiles.resolve(code, "1.0.0", mode, mapper.createObjectNode().put("bootstrapUrl", origin)))
            .isInstanceOf(ResponseStatusException.class);
        var sites = java.util.List.of(origin);
        profiles.requireSpecialistBinding("one", "app", "release", sites);
        assertThatThrownBy(() -> profiles.requireSpecialistBinding("two", "app", "release", sites))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.requireSpecialistBinding("one", "other", "release", sites))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.requireSpecialistBinding("one", "app", "retired", sites))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.requireSpecialistBinding("one", "app", "release", java.util.List.of(origin, "https://other.test")))
            .isInstanceOf(ResponseStatusException.class);
        for (String invalid : java.util.List.of("http://owner.test", origin + "/path", "https://user@owner.test", origin + "#bad")) {
            env.withProperty(prefix + "origin", invalid);
            assertThat(profiles.summaries()).noneMatch(p -> p.code().equals(code));
        }
    }

    @Test void anonymousAndAuthenticatedConnectionsAcceptNoCustomerSuppliedCredentialsOrEndpoints() {
        for (var mode : java.util.List.of(AIWorkspaceConnectionMode.PUBLIC_RUNTIME_ANONYMOUS,
            AIWorkspaceConnectionMode.PUBLIC_RUNTIME_AUTHENTICATED)) {
            String code = mode == AIWorkspaceConnectionMode.PUBLIC_RUNTIME_ANONYMOUS
                ? AIWorkspaceConnectionProfileRegistry.ANONYMOUS : AIWorkspaceConnectionProfileRegistry.AUTHENTICATED;
            assertThat(registry.resolve(code, "1.0.0", mode, mapper.createObjectNode()).publicConfiguration()).isEmpty();
            for (String field : java.util.List.of("accessToken", "refreshToken", "endpoint", "shopDomain")) {
                assertThatThrownBy(() -> registry.resolve(code, "1.0.0", mode,
                    mapper.createObjectNode().put(field, "must-not-be-public")))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown connection configuration field");
            }
        }
    }

    @Test void shopifyConfigurationRejectsUnrecognizedFieldsBeforeResolvingTheBridge() {
        assertThatThrownBy(() -> registry.resolve(AIWorkspaceConnectionProfileRegistry.SHOPIFY, "1.0.0",
            AIWorkspaceConnectionMode.BACKEND_MEDIATED_PRIVATE_RUNTIME,
            mapper.createObjectNode().put("shopDomain", "test.myshopify.com").put("accessToken", "private-token")))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown connection configuration field");
    }

    @Test void supportCaseHostIsExplicitInternalAndNeverOfferedAsAPublicScriptProfile() {
        var enabled = new AIWorkspaceConnectionProfileRegistry(
            new PlatformAIWorkspaceProperties(null, false, 0, null, null, null, null, null),
            new org.springframework.mock.env.MockEnvironment().withProperty("platform.support.enabled", "true")
                .withProperty("platform.support.customer-id", "internal-owner"));
        var profile = enabled.resolve(AIWorkspaceConnectionProfileRegistry.SUPPORT_CASE_HOST, "1.0.0",
            AIWorkspaceConnectionMode.BACKEND_MEDIATED_PRIVATE_RUNTIME, mapper.createObjectNode());
        assertThat(profile.handler()).isEqualTo("host-controlled-private-runtime");
        assertThat(profile.endpoint()).isNull();
        assertThat(enabled.summaries()).noneMatch(item -> AIWorkspaceConnectionProfileRegistry.SUPPORT_CASE_HOST.equals(item.code()));
        enabled.requireCustomer(profile.code(), "internal-owner");
        assertThatThrownBy(() -> enabled.requireCustomer(profile.code(), "another-customer"))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("internal owner");
        assertThatThrownBy(() -> registry.resolve(profile.code(), "1.0.0", profile.mode(), mapper.createObjectNode()))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("not configured");
        assertThatThrownBy(() -> enabled.resolve(profile.code(), "1.0.0", profile.mode(), mapper.createObjectNode().put("caseId", "sup-1")))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Unknown connection configuration field");
    }
}
