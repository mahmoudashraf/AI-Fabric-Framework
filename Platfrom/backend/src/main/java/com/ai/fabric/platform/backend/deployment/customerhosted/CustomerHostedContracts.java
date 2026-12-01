package com.ai.fabric.platform.backend.deployment.customerhosted;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.List;

public final class CustomerHostedContracts {
    private CustomerHostedContracts() { }
    public record Selection(@NotBlank @Size(max=64) String versionId,
                            @NotBlank @Size(max=64) String sourceArtifactId) { }
    public record Registration(@NotBlank @Size(max=255) String name,
            @NotBlank @Pattern(regexp="[A-Za-z][A-Za-z0-9_-]{0,63}") String environment,
            @NotBlank @Size(max=2048) String runtimeBaseUrl,
            @NotNull @Size(max=32) List<@NotBlank @Size(max=512) String> allowedOrigins,
            @NotBlank @Size(max=64) String versionId, @NotBlank @Size(max=64) String sourceArtifactId,
            @AssertTrue boolean confirmCustomerManagedCredentials,
            @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{16,128}") String operationKey) { }
    public record Confirmation(@AssertTrue boolean confirm) { }
    public record Blocker(String code, String message) { }
    public record Check(String code, String message, String status) {
        static Check passed(String code, String message) { return new Check(code, message, "PASSED"); }
        static Check blocked(String code, String message) { return new Check(code, message, "BLOCKED"); }
    }
    public record Preview(boolean eligible, String versionId, String sourceArtifactId, String fundingMode,
                          List<Blocker> blockers, List<String> requiredLocalSecrets, List<String> excludedData) { }
    public record TargetSummary(String targetId, String releaseId, String deploymentId, String versionId,
            String sourceArtifactId, String environment, String name, String runtimeBaseUrl, String fundingMode,
            String state, boolean verified, List<Check> checks, List<String> requiredLocalSecrets,
            Instant createdAt, Instant verifiedAt) { }
    public static final List<String> LOCAL_SECRETS = List.of("OPENAI_API_KEY", "POSTGRES_PASSWORD", "CONNECTOR_DATABASE_PASSWORD");
    public static final List<String> EXCLUDED_DATA = List.of("Chat history", "Vector indexes and embeddings",
        "Business records and documents", "Provider credentials", "LoomAI grants and funded usage ledgers");
}
