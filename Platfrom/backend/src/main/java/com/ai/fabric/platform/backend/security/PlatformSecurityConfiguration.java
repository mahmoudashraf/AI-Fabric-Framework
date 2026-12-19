package com.ai.fabric.platform.backend.security;

import com.ai.fabric.platform.backend.config.PlatformAuthProperties;
import com.ai.fabric.platform.backend.config.PlatformConsumerRuntimeAssignmentApiProperties;
import com.ai.fabric.platform.backend.config.PlatformPublicApiProperties;
import com.ai.fabric.platform.backend.partner.config.PartnerSupabaseAuthProperties;
import com.ai.fabric.platform.backend.partner.repository.PartnerMemberRepository;
import com.ai.fabric.platform.backend.partner.security.PartnerSupabaseAuthenticationFilter;
import com.ai.fabric.platform.backend.productservice.repository.PlatformManagedProductServiceRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.service.PlatformIdentityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

import java.util.Map;

@Configuration
@EnableMethodSecurity
public class PlatformSecurityConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PlatformSecurityConfiguration.class);

    private final PlatformAuthProperties properties;
    private final PlatformPublicApiProperties publicApiProperties;
    private final PlatformConsumerRuntimeAssignmentApiProperties consumerRuntimeAssignmentApiProperties;
    private final ObjectMapper objectMapper;
    private final PlatformIdentityService platformIdentityService;
    private final PlatformSecretService platformSecretService;
    private final PlatformManagedProductServiceRepository productServiceRepository;
    private final PartnerSupabaseAuthProperties partnerSupabaseAuthProperties;
    private final ObjectProvider<JwtDecoder> partnerJwtDecoder;
    private final PartnerMemberRepository partnerMemberRepository;

    public PlatformSecurityConfiguration(PlatformAuthProperties properties,
                                         PlatformPublicApiProperties publicApiProperties,
                                         PlatformConsumerRuntimeAssignmentApiProperties consumerRuntimeAssignmentApiProperties,
                                         ObjectMapper objectMapper,
                                         PlatformIdentityService platformIdentityService,
                                         PlatformSecretService platformSecretService,
                                         PlatformManagedProductServiceRepository productServiceRepository,
                                         PartnerSupabaseAuthProperties partnerSupabaseAuthProperties,
                                         @org.springframework.beans.factory.annotation.Qualifier("partnerSupabaseJwtDecoder") ObjectProvider<JwtDecoder> partnerJwtDecoder,
                                         PartnerMemberRepository partnerMemberRepository) {
        this.properties = properties;
        this.publicApiProperties = publicApiProperties;
        this.consumerRuntimeAssignmentApiProperties = consumerRuntimeAssignmentApiProperties;
        this.objectMapper = objectMapper;
        this.platformIdentityService = platformIdentityService;
        this.platformSecretService = platformSecretService;
        this.productServiceRepository = productServiceRepository;
        this.partnerSupabaseAuthProperties = partnerSupabaseAuthProperties;
        this.partnerJwtDecoder = partnerJwtDecoder;
        this.partnerMemberRepository = partnerMemberRepository;
    }

    @PostConstruct
    void warnIfAuthDisabled() {
        if (!properties.enabled()) {
            log.warn(
                "Platform auth is disabled. Protected platform endpoints will reject requests unless another "
                    + "authenticated mechanism such as the public provisioning API is configured."
            );
        }
    }

    @Bean
    public SecurityFilterChain platformSecurityFilterChain(HttpSecurity http,
        com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleGatewayProperties lifecycle,
        com.ai.fabric.platform.backend.config.CustomerSupabaseAuthProperties customerSupabase,
        com.ai.fabric.platform.backend.security.service.CustomerSupabaseIdentityService customerIdentities,
        com.ai.fabric.platform.backend.desk.DeskActivationService deskActivation,
        com.ai.fabric.platform.backend.desk.DeskServiceClient deskClient,
        com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository targetProfiles) throws Exception {
        if (properties.enabled() && !apiKeyAuthAvailable() && !properties.sessionEnabled()) {
            throw new IllegalStateException("Platform auth is enabled but no authentication method is configured.");
        }

        http.csrf(csrf -> csrf.disable());
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        http.cors(Customizer.withDefaults());
        http.addFilterBefore(new com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleMachineFilter(lifecycle),
            AnonymousAuthenticationFilter.class);
        http.addFilterBefore(new CustomerSupabaseAuthenticationFilter(customerSupabase, customerIdentities, objectMapper),
            AnonymousAuthenticationFilter.class);
        http.addFilterBefore(
            new PlatformSessionAuthenticationFilter(properties, platformIdentityService),
            AnonymousAuthenticationFilter.class
        );
        http.addFilterBefore(
            new PlatformPublicApiAuthenticationFilter(publicApiProperties),
            AnonymousAuthenticationFilter.class
        );
        http.addFilterBefore(
            new PlatformConsumerRuntimeAssignmentAuthenticationFilter(
                consumerRuntimeAssignmentApiProperties,
                platformSecretService
            ),
            AnonymousAuthenticationFilter.class
        );
        http.addFilterBefore(
            new PlatformApiKeyAuthenticationFilter(properties, platformSecretService, productServiceRepository),
            AnonymousAuthenticationFilter.class
        );
        JwtDecoder jwtDecoder = partnerJwtDecoder.getIfAvailable();
        if (partnerSupabaseAuthProperties.enabled()) {
            if (jwtDecoder == null) {
                throw new IllegalStateException("Partner Supabase auth is enabled but no JwtDecoder is available.");
            }
            http.addFilterBefore(
                new PartnerSupabaseAuthenticationFilter(partnerSupabaseAuthProperties, jwtDecoder, partnerMemberRepository),
                AnonymousAuthenticationFilter.class
            );
        }
        // The bridge owns its path's principal even when a caller also presents a local cookie or API key.
        http.addFilterBefore(new com.ai.fabric.platform.backend.desk.DeskReviewBridgeAuthenticationFilter(
            deskActivation, customerIdentities, deskClient, targetProfiles, objectMapper), AnonymousAuthenticationFilter.class);
        http.authorizeHttpRequests(authorize -> {
            authorize.requestMatchers(org.springframework.http.HttpMethod.POST, "/api/platform/auth/customer-recovery").permitAll();
            // These integrations validate single-use OAuth state or exact runtime-target authority themselves.
            authorize.requestMatchers(org.springframework.http.HttpMethod.GET, "/api/mcp/oauth/callback", "/api/mcp/oauth/client-metadata").permitAll();
            authorize.requestMatchers(org.springframework.http.HttpMethod.POST, "/api/mcp/runtime/*/*/actions/execute").permitAll();
            // Dedicated machine token is checked against the exact owned read-only document binding.
            authorize.requestMatchers(org.springframework.http.HttpMethod.POST,"/api/document-storage/runtime/readers/*/*").permitAll();
            // Each exact internal tool verifies dedicated service credentials and the frozen work scope.
            authorize.requestMatchers(org.springframework.http.HttpMethod.POST,
                "/api/internal/configuration-authoring/*/*/authority",
                "/api/internal/configuration-authoring/*/*/authoring_get_context",
                "/api/internal/configuration-authoring/*/*/authoring_read_selected_sources",
                "/api/internal/configuration-authoring/*/*/authoring_check_candidate",
                "/api/internal/configuration-authoring/*/*/authoring_get_work_status",
                "/api/internal/configuration-authoring/*/*/authoring_update_draft",
                "/api/internal/configuration-authoring/*/*/authoring_undo_request").permitAll();
            authorize.requestMatchers("/internal/v1/deployment-lifecycle/**")
                .hasAuthority(com.ai.fabric.platform.backend.deployment.operations.lifecycle.LifecycleMachineFilter.AUTHORITY);
            authorize.requestMatchers(
                "/actuator/health/**",
                "/api/platform/auth/session",
                "/api/platform/auth/customer-config",
                "/api/platform/auth/customer-onboarding",
                "/api/platform/auth/login",
                "/api/platform/auth/logout",
                "/api/platform/installation",
                "/api/platform/installation/bootstrap",
                "/api/public/ai-workspace/**",
                "/api/public/experience-kits",
                "/api/public/support/requester-jwks",
                "/api/internal/support/diagnostics/support_get_case_summary",
                "/api/internal/support/diagnostics/support_get_deployment_status",
                "/api/internal/support/diagnostics/support_get_engage_readiness",
                "/api/internal/support/diagnostics/support_get_connection_sync_status",
                "/api/integrations/support/desk/context",
                "/api/integrations/support/ticket-commands",
                "/api/vectorization/runner/**",
                "/api/merchant/partner-access/*/workspace",
                "/api/merchant/partner-access/*/approve",
                "/api/merchant/partner-access/*/deny",
                "/api/merchant/partner-access/*/revoke",
                "/api/merchant/partner-access/*/production-promotions",
                "/api/merchant/partner-access/*/rollback-requests"
            ).permitAll();
            authorize.requestMatchers(
                "/api/deployments/*/versions/*/artifacts/ai-actions.yml",
                "/api/deployments/*/versions/*/artifacts/ai-entity-config.yml",
                "/api/deployments/*/versions/*/artifacts/actions-routing.yml",
                "/api/deployments/*/versions/*/artifacts/ai-prompt-config.json",
                "/api/deployments/*/versions/*/artifacts/ai-marketplace-dataset-config.json",
                "/api/deployments/*/versions/*/artifacts/ai-knowledge-source-config.json",
                "/api/deployments/*/versions/*/artifacts/ai-shell-config.json",
                "/api/deployments/*/versions/*/artifacts/specialist-assistance.json",
                "/api/deployments/*/versions/*/artifacts/workflow-assistance.json",
                "/api/deployments/*/versions/*/artifacts/deployment-manifest.json"
            ).permitAll();
            authorize.anyRequest().authenticated();
        });
        http.exceptionHandling(exceptions -> exceptions
            .authenticationEntryPoint((request, response, authException) ->
                writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized.", "UNAUTHORIZED"))
            .accessDeniedHandler((request, response, accessDeniedException) ->
                writeError(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden.", "FORBIDDEN"))
        );
        return http.build();
    }

    private boolean apiKeyAuthAvailable() {
        return properties.apiKeyEnabled()
            && (
                hasText(properties.operatorApiKey())
                || hasText(properties.adminApiKey())
                || hasText(platformSecretService.resolveSecret("PLATFORM_OPERATOR_API_KEY"))
                || hasText(platformSecretService.resolveSecret("PLATFORM_ADMIN_API_KEY"))
            );
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void writeError(HttpServletResponse response,
                            int status,
                            String message,
                            String errorCode) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), Map.of(
            "success", false,
            "message", message,
            "errorCode", errorCode
        ));
    }
}
