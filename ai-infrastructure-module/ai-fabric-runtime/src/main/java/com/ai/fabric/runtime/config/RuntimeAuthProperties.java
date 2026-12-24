package com.ai.fabric.runtime.config;

import com.ai.fabric.runtime.auth.RuntimeAuthIngressMode;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@Data
@ConfigurationProperties(prefix = "ai.fabric.runtime.auth")
public class RuntimeAuthProperties {

    public static final long MAX_AUTHENTICATED_TOKEN_LIFETIME_SECONDS = 300;

    private Ingress ingress = new Ingress();
    private PublicTokens publicTokens = new PublicTokens();
    private ExternalIdentityBroker externalIdentityBroker = new ExternalIdentityBroker();

    @Data
    public static class Ingress {
        private RuntimeAuthIngressMode mode = RuntimeAuthIngressMode.VERIFIED_CONTEXT_REQUIRED;
        private boolean rejectConflictingRequestIdentity = true;
        private boolean rejectRequestIdentityWhenVerifiedContextPresent = true;
        private List<String> acceptedIssuers = new ArrayList<>();
        private List<String> acceptedAudiences = new ArrayList<>();
        private TrustedBackend trustedBackend = new TrustedBackend();
        private TaskClient taskClient = new TaskClient();
        private IntegrationService integrationService = new IntegrationService();
        private CustomerIngestion customerIngestion = new CustomerIngestion();
        private PrivateAssertions privateAssertions = new PrivateAssertions();
    }

    @Data
    public static class TrustedBackend {
        private String apiKeyHeader = "X-AIFABRIC-RUNTIME-API-KEY";
        private String apiKeyValue;
    }

    @lombok.Getter
    @lombok.Setter
    public static class TaskClient {
        private String apiKey;
        private String signingKey;
        private String subject;
        private String issuer;
        private String audience;
        private List<String> codes = new ArrayList<>();
    }

    @Data
    public static class IntegrationService {
        private boolean enabled = false;
        private String apiKeyHeader = "X-AIFABRIC-INTEGRATION-KEY";
        private String apiKeyValue;
        private String deploymentId;
        private String tenantId;
    }

    @Data
    public static class CustomerIngestion {
        private boolean enabled = false;
        private String deploymentId;
        private String tenantId;
        private List<String> allowedUpsertEntityTypes = new ArrayList<>();
        private List<String> allowedDeleteEntityTypes = new ArrayList<>();
        private List<String> allowedWorkStatusEntityTypes = new ArrayList<>();
        private boolean workStatusEnabled = false;
        private boolean readinessEnabled = false;
    }

    @Data
    public static class PrivateAssertions {
        private String authorizationHeader = "X-AIFABRIC-RUNTIME-AUTHORIZATION";
        private String tokenScheme = "Bearer";
        private String signingKey;
    }

    @Data
    public static class PublicTokens {
        private String authorizationHeader = "Authorization";
        private String tokenScheme = "Bearer";
        private String signingKey;
        private String issuer = "runtime-public-bootstrap";
        private List<String> acceptedIssuers = new ArrayList<>();
        private List<String> acceptedAudiences = new ArrayList<>();
        private List<String> anonymousGrantedScopes = new ArrayList<>(List.of("chat:query", "chat:suggestions", "chat:conversations"));
        private List<String> authenticatedDefaultScopes = new ArrayList<>(List.of("chat:query", "chat:suggestions", "chat:conversations"));
        private List<String> authenticatedAllowedScopes = new ArrayList<>(List.of("chat:query", "chat:suggestions", "chat:conversations"));
        private String defaultAudience;
        private long ttlSeconds = 900;
        private long authenticatedTtlSeconds = MAX_AUTHENTICATED_TOKEN_LIFETIME_SECONDS;
        private Bootstrap bootstrap = new Bootstrap();
        private Defaults defaults = new Defaults();
    }

    @Data
    public static class Bootstrap {
        private boolean enabled = false;
        private boolean allowMissingOrigin = false;
        private List<String> allowedOrigins = new ArrayList<>();
        private int maxRequestsPerWindow = 30;
        private int rateLimitWindowSeconds = 60;
    }

    @Data
    public static class Defaults {
        private String deploymentId;
        private String customerId;
        private String tenantId;
    }

    @Data
    public static class ExternalIdentityBroker {
        private boolean enabled = false;
        private String provider = "SUPABASE";
        private String issuer;
        private String jwkSetUri;
        private String audience = "authenticated";
        private boolean requireVerifiedEmail = false;
        private String supabasePublicKey;
        private List<String> allowedOrigins = new ArrayList<>();
        private List<String> grantedScopes = new ArrayList<>(List.of("chat:query", "chat:suggestions", "chat:conversations"));
        private int maxRequestsPerWindow = 30;
        private int rateLimitWindowSeconds = 60;
    }
}
