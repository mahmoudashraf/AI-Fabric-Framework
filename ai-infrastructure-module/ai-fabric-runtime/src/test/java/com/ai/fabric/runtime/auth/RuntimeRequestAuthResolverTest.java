package com.ai.fabric.runtime.auth;

import com.ai.fabric.runtime.RuntimePrivateAssertionTestSupport;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeRequestAuthResolverTest {

    @ParameterizedTest
    @CsvSource({"dep-foreign,cus-123,ten-123", "dep-123,cus-foreign,ten-123",
        "dep-123,cus-123,ten-foreign", ",cus-123,ten-123", "dep-123,,ten-123", "dep-123,cus-123,"})
    void targetBoundPrivateCredentialRejectsForeignOrMissingOwnership(String deployment, String customer, String tenant) {
        RuntimeAuthProperties properties = boundProperties();
        MockHttpServletRequest request = targetRequest(properties, deployment, customer, tenant);

        assertThatThrownBy(() -> new RuntimeRequestAuthResolver(properties).resolveVerifiedForChat(request))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("401 UNAUTHORIZED")
            .hasMessageContaining("does not match this target");
        assertThatThrownBy(() -> new RuntimeRequestAuthResolver(properties).resolveVerifiedForConversation(request))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("401 UNAUTHORIZED");
    }

    @Test
    void targetBoundPrivateCredentialPreservesOwnedEndUserIdentity() {
        RuntimeAuthProperties properties = boundProperties();
        RuntimeAuthContext context = new RuntimeRequestAuthResolver(properties)
            .resolveVerifiedForChat(targetRequest(properties, "dep-123", "cus-123", "ten-123")).getAuthContext();
        assertThat(context.getSubjectId()).isEqualTo("applicant-123");
        assertThat(context.getCustomerId()).isEqualTo("cus-123");
        assertThat(context.getSessionId()).isEqualTo("session-123");
    }

    @Test
    void targetBoundPublicCredentialRejectsForeignOwnership() {
        RuntimeAuthProperties properties = boundProperties();
        RuntimePublicTokenService tokens = org.mockito.Mockito.mock(RuntimePublicTokenService.class);
        org.mockito.Mockito.when(tokens.isConfigured()).thenReturn(true);
        org.mockito.Mockito.when(tokens.validateBearerToken("Bearer signed-public-token"))
            .thenReturn(RuntimeAuthContext.builder().deploymentId("dep-123")
                .customerId("cus-foreign").tenantId("ten-123").build());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer signed-public-token");
        assertThatThrownBy(() -> new RuntimeRequestAuthResolver(properties, tokens).resolveVerifiedForChat(request))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("does not match this target");
    }

    private RuntimeAuthProperties boundProperties() {
        RuntimeAuthProperties properties = strictProperties();
        properties.getPublicTokens().getDefaults().setDeploymentId("dep-123");
        properties.getPublicTokens().getDefaults().setCustomerId("cus-123");
        properties.getPublicTokens().getDefaults().setTenantId("ten-123");
        return properties;
    }

    private MockHttpServletRequest targetRequest(RuntimeAuthProperties properties, String deployment, String customer, String tenant) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RuntimePrivateAssertionTestSupport.addPrivateRuntimeHeaders(request, properties,
            RuntimeAuthContext.builder().subjectId("applicant-123").subjectType(RuntimeAuthSubjectType.END_USER)
                .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED).callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
                .sessionId("session-123").deploymentId(deployment).customerId(customer).tenantId(tenant)
                .issuer("trusted-backend-app").audiences(java.util.List.of("dep-123"))
                .expiresAt(Instant.now().plusSeconds(120)).build());
        return request;
    }

    @Test
    void privateAssertionAuthPassesWhenIssuerAndAudienceMatchConfiguredPolicy() {
        RuntimeRequestAuthResolver resolver = new RuntimeRequestAuthResolver(strictProperties());
        MockHttpServletRequest request = verifiedRequest("trusted-backend-app", "dep-123,chat-surface");

        RuntimeResolvedIdentity identity = resolver.resolveVerifiedForChat(request);

        assertThat(identity.getAuthContext().getSubjectId()).isEqualTo("customer-123");
        assertThat(identity.getAuthContext().getIssuer()).isEqualTo("trusted-backend-app");
        assertThat(identity.getAuthContext().getAudiences()).containsExactly("dep-123", "chat-surface");
    }

    @Test
    void privateAssertionAuthRejectsUntrustedIssuer() {
        RuntimeRequestAuthResolver resolver = new RuntimeRequestAuthResolver(strictProperties());
        MockHttpServletRequest request = verifiedRequest("rogue-backend", "dep-123");

        assertThatThrownBy(() -> resolver.resolveVerifiedForChat(request))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("401 UNAUTHORIZED")
            .hasMessageContaining("Runtime verified auth issuer is not allowed");
    }

    @Test
    void privateAssertionAuthRejectsMissingAudienceWhenPolicyConfigured() {
        RuntimeRequestAuthResolver resolver = new RuntimeRequestAuthResolver(strictProperties());
        MockHttpServletRequest request = verifiedRequest("trusted-backend-app", null);

        assertThatThrownBy(() -> resolver.resolveVerifiedForChat(request))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("401 UNAUTHORIZED")
            .hasMessageContaining("Runtime verified auth audience is not allowed");
    }

    @Test
    void privateAssertionAuthRejectsNonMatchingAudience() {
        RuntimeRequestAuthResolver resolver = new RuntimeRequestAuthResolver(strictProperties());
        MockHttpServletRequest request = verifiedRequest("trusted-backend-app", "other-deployment");

        assertThatThrownBy(() -> resolver.resolveVerifiedForChat(request))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("401 UNAUTHORIZED")
            .hasMessageContaining("Runtime verified auth audience is not allowed");
    }

    private RuntimeAuthProperties strictProperties() {
        RuntimeAuthProperties properties = RuntimePrivateAssertionTestSupport.strictPrivateRuntimeProperties();
        properties.getIngress().setAcceptedIssuers(java.util.List.of("trusted-backend-app"));
        properties.getIngress().setAcceptedAudiences(java.util.List.of("dep-123"));
        return properties;
    }

    private MockHttpServletRequest verifiedRequest(String issuer, String audiences) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RuntimePrivateAssertionTestSupport.addPrivateRuntimeHeaders(
            request,
            strictProperties(),
            RuntimeAuthContext.builder()
                .subjectId("customer-123")
                .subjectType(RuntimeAuthSubjectType.END_USER)
                .authMode(RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED)
                .callerType(RuntimeAuthCallerType.TRUSTED_BACKEND)
                .sessionId("session-123")
                .deploymentId("dep-123")
                .issuer(issuer)
                .audiences(audiences == null ? java.util.List.of() : java.util.Arrays.stream(audiences.split(",")).map(String::trim).toList())
                .expiresAt(Instant.now().plusSeconds(300))
                .build()
        );
        return request;
    }
}
