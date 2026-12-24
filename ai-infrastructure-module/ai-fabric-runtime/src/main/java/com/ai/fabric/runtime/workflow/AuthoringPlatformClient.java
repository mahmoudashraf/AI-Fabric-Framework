package com.ai.fabric.runtime.workflow;

import ai.fabric.intent.action.ActionContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.function.SingletonSupplier;

/** Fixed operator-owned Platform receiver. No user URLs, credentials or automatic HTTP retries. */
@Component
public final class AuthoringPlatformClient {
    private static final org.slf4j.Logger METRICS = org.slf4j.LoggerFactory.getLogger(AuthoringPlatformClient.class);
    public static final Set<String> READS = Set.of("authoring_get_context", "authoring_read_selected_sources", "authoring_check_candidate", "authoring_get_work_status");
    public static final Set<String> WRITES = Set.of("authoring_update_draft", "authoring_undo_request");
    private final boolean enabled;
    private final URI base;
    private final String key;
    private final String releaseId;
    private final ObjectMapper mapper;
    private final SingletonSupplier<HttpClient> http =
        SingletonSupplier.of(() -> HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
    public record Reply(int status, JsonNode body) { }

    public AuthoringPlatformClient(ObjectMapper mapper,
        @Value("${loomai.configuration-assistant.enabled:false}") boolean enabled,
        @Value("${loomai.configuration-assistant.platform-base-url:}") String base,
        @Value("${loomai.configuration-assistant.tool-key:${AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY:}}") String key,
        @Value("${loomai.runtime.release-id:${LOOMAI_RUNTIME_RELEASE_ID:}}") String releaseId,
        @Value("${loomai.configuration-assistant.allow-private-http:false}") boolean allowPrivateHttp,
        @Value("${loomai.configuration-assistant.installation-mode:SAAS}") String installationMode,
        @Value("${loomai.configuration-assistant.private-http-origin:}") String privateHttpOrigin) {
        this.mapper = mapper; this.enabled = enabled; this.key = key; this.releaseId = releaseId;
        this.base = base == null || base.isBlank() ? null : URI.create(base);
        boolean privateHttp = this.base != null && allowPrivateHttp && "SELF_HOSTED".equals(installationMode)
            && base.equals(privateHttpOrigin) && "http".equals(this.base.getScheme())
            && this.base.getHost() != null && this.base.getHost().matches("[a-zA-Z](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
            && !"localhost".equalsIgnoreCase(this.base.getHost()) && this.base.getPort() > 0 && this.base.getPort() <= 65535;
        // Only an installer-pinned receiver on its administrator-owned private network may carry this service key over HTTP.
        if (enabled && (this.base == null || !("https".equals(this.base.getScheme()) || privateHttp) || this.base.getHost() == null
            || this.base.getUserInfo() != null || this.base.getQuery() != null || this.base.getFragment() != null
            || !(this.base.getPath().isEmpty() || "/".equals(this.base.getPath())) || key == null || key.isBlank() || releaseId.isBlank()))
            throw new IllegalStateException("Configured authoring requires an exact HTTPS or explicitly approved self-hosted private Platform receiver, private service credential and applied release.");
    }
    public boolean enabled() { return enabled; }
    public String releaseId() { return releaseId; }

    /** Fixed service authentication renews stored work authority; no old JWT is sent or persisted. */
    public JsonNode renew(com.ai.fabric.runtime.web.dto.ChatQueryRequest.ConfigurationWork work, String workId) {
        if (!enabled || !releaseId.equals(work.releaseId()) || !work.goalMode()) throw new IllegalStateException("AUTHORING_GOAL_UNAVAILABLE");
        String session = id(work.sessionId()); String turn = id(work.turnId());
        try {
            var body = mapper.createObjectNode().put("goalId", work.goalId()).put("requestRevision", work.requestRevision())
                .put("cancellationEpoch", work.cancellationEpoch()).put("segment", work.segment());
            if (workId != null) body.put("workId", workId);
            var request = HttpRequest.newBuilder(base.resolve("/api/internal/configuration-authoring/" + session + "/" + turn + "/authority"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json").header("Accept", "application/json")
                .header("X-LOOMAI-AUTHORING-SERVICE-KEY", key).header("X-LOOMAI-AUTHORING-RELEASE-ID", releaseId)
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body))).build();
            long started = System.nanoTime();
            var pending = http.obtain().sendAsync(request, ignored -> new WorkflowHttpBody());
            try {
                var response = pending.get(15, java.util.concurrent.TimeUnit.SECONDS);
                if (response.statusCode() >= 300 && response.statusCode() < 400)
                    throw new IllegalStateException("AUTHORING_PLATFORM_REDIRECT_DENIED");
                if (response.statusCode() != 200) throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.valueOf(response.statusCode()), "AUTHORING_GOAL_AUTHORITY_UNAVAILABLE");
                JsonNode lease = mapper.readerFor(JsonNode.class).with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(response.body());
                var timing = lease.path("timing");
                METRICS.info("authoring_renew segment={} elapsedMs={} authMs={} validateMs={} issueMs={} jdbcCount={} jdbcMs={} maxJdbcMs={}",
                    work.segment(), (System.nanoTime() - started) / 1_000_000, timing.path("authMs").asLong(-1),
                    timing.path("validateMs").asLong(-1), timing.path("issueMs").asLong(-1), timing.path("jdbcCount").asInt(-1),
                    timing.path("jdbcMs").asLong(-1), timing.path("maxJdbcMs").asLong(-1));
                return lease;
            } finally { if (!pending.isDone()) pending.cancel(true); }
        } catch (org.springframework.web.server.ResponseStatusException denied) { throw denied; }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException("AUTHORING_GOAL_AUTHORITY_INTERRUPTED"); }
        catch (Exception unavailable) { throw new IllegalStateException("AUTHORING_GOAL_AUTHORITY_UNAVAILABLE"); }
    }

    public Reply call(String action, Map<String, Object> parameters, ActionContext context) {
        String recovery = null;
        if (context.metadata().get("authoringRecovery") instanceof AuthoringWriteResolution.Lookup lookup) {
            if (!action.equals("authoring_get_work_status") || !WRITES.contains(lookup.action())
                || !lookup.operationId().equals(parameters.get("operationId")) || !context.metadata().containsKey("authoringGoalId")
                || !context.authContext().getGrantedScopes().containsAll(Set.of("action:" + action, "action:" + lookup.action())))
                throw new SecurityException("AUTHORING_RECEIPT_SCOPE_DENIED");
            recovery = lookup.action();
        }
        long start = System.nanoTime();
        try {
            Reply response = exchange(action, parameters, context, recovery);
            if (recovery != null || response.status() >= 400)
                LOG.info("Authoring tool recovery={} http={} elapsedMs={}", recovery != null, response.status(), elapsed(start));
            return response;
        } catch (RuntimeException failure) {
            LOG.warn("Authoring tool recovery={} transport={} elapsedMs={}", recovery != null,
                failure.getClass().getSimpleName(), elapsed(start));
            throw failure;
        }
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(AuthoringPlatformClient.class);
    private static long elapsed(long start) { return (System.nanoTime() - start) / 1_000_000; }

    private Reply exchange(String action, Map<String, Object> parameters, ActionContext context, String recoveryAction) {
        if (!enabled || !(READS.contains(action) || WRITES.contains(action))) throw new IllegalStateException("AUTHORING_TOOL_UNAVAILABLE");
        var metadata = context.metadata();
        String session = id(metadata.get("authoringSessionId")); String turn = id(metadata.get("authoringTurnId"));
        var auth = context.authContext();
        if (auth == null || !("authoring:" + session).equals(auth.getSubjectId())
            || !"PRIVATE_RUNTIME_BACKEND_MEDIATED".equals(auth.getAuthMode()) || !"TRUSTED_BACKEND".equals(auth.getCallerType())
            || !auth.getGrantedScopes().contains("configuration:author")) throw new IllegalStateException("AUTHORING_TOOL_AUTHORITY_REQUIRED");
        try {
            Instant expires = Instant.parse(auth.getExpiresAt());
            Duration remaining = Duration.between(Instant.now(), expires);
            if (remaining.isNegative() || remaining.isZero()) throw new IllegalStateException("AUTHORING_TOOL_AUTHORITY_EXPIRED");
            // A durable save includes both the draft and receipt transaction. Never
            // wait beyond the actual authority window, even on a slow connection.
            Duration limit = Duration.ofSeconds(metadata.containsKey("authoringGoalId") ? 40 : 15);
            if (remaining.compareTo(limit) > 0) remaining = limit;
            var request = HttpRequest.newBuilder(base.resolve("/api/internal/configuration-authoring/" + session + "/" + turn + "/" + action))
                .timeout(remaining).header("Content-Type", "application/json").header("Accept", "application/json")
                .header("X-LOOMAI-AUTHORING-SERVICE-KEY", key).header("X-LOOMAI-AUTHORING-RELEASE-ID", releaseId);
            if (recoveryAction != null) request.header("X-LOOMAI-AUTHORING-RESOLVE-WRITE", recoveryAction);
            var child = context.orchestrationContext() == null ? null : context.orchestrationContext().getWorkflowAssignment();
            if (child != null) {
                var operation = context.orchestrationContext().getWorkflowOperationId();
                if (operation == null || WRITES.contains(action) && !operation.equals(parameters.get("operationId")))
                    throw new SecurityException("AUTHORING_ASSIGNMENT_OPERATION_DENIED");
                request.header("X-LOOMAI-AUTHORING-PROFILE", child.task().profileId())
                    .header("X-LOOMAI-AUTHORING-ASSIGNMENT", child.operationId())
                    .header("X-LOOMAI-AUTHORING-OPERATION", operation);
            }
            Map<String, String> headers = new java.util.LinkedHashMap<>();
            headers.put("SUBJECT-ID", auth.getSubjectId()); headers.put("SUBJECT-TYPE", auth.getSubjectType());
            headers.put("MODE", auth.getAuthMode()); headers.put("CALLER-TYPE", auth.getCallerType());
            headers.put("DEPLOYMENT-ID", auth.getDeploymentId()); headers.put("CUSTOMER-ID", auth.getCustomerId());
            headers.put("TENANT-ID", auth.getTenantId()); headers.put("ISSUER", auth.getIssuer());
            headers.put("AUDIENCES", String.join(",", auth.getAudiences())); headers.put("SCOPES", String.join(",", auth.getGrantedScopes()));
            headers.put("EXPIRES-AT", auth.getExpiresAt());
            headers.forEach((name, value) -> { if (value == null || value.isBlank()) throw new IllegalStateException("AUTHORING_TOOL_IDENTITY_INCOMPLETE"); request.header("X-AIFABRIC-AUTH-" + name, value); });
            if (metadata.containsKey("authoringGoalId")) {
                request.header("X-LOOMAI-AUTHORING-GOAL-ID", id(metadata.get("authoringGoalId")))
                    .header("X-LOOMAI-AUTHORING-REQUEST-REVISION", String.valueOf(metadata.get("authoringRequestRevision")))
                    .header("X-LOOMAI-AUTHORING-CANCELLATION-EPOCH", String.valueOf(metadata.get("authoringCancellationEpoch")))
                    .header("X-LOOMAI-AUTHORING-SEGMENT", String.valueOf(metadata.get("authoringSegment")));
            }
            long started = System.nanoTime();
            var pending = http.obtain().sendAsync(request.POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(parameters))).build(), ignored -> new WorkflowHttpBody());
            try {
                var response = pending.get(remaining.toNanos(), java.util.concurrent.TimeUnit.NANOSECONDS);
                byte[] bytes = response.body();
                if (response.statusCode() >= 300 && response.statusCode() < 400)
                    throw new IllegalStateException("AUTHORING_PLATFORM_REDIRECT_DENIED");
                if (response.statusCode() >= 500) throw new IllegalStateException("AUTHORING_TOOL_RECEIVER_UNAVAILABLE");
                JsonNode body = bytes.length == 0 ? mapper.createObjectNode() : mapper.readerFor(JsonNode.class)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(bytes);
                return new Reply(response.statusCode(), body);
            } finally {
                if (!pending.isDone()) pending.cancel(true);
                METRICS.info("authoring_tool write={} elapsedMs={}", WRITES.contains(action), (System.nanoTime() - started) / 1_000_000);
            }
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new IllegalStateException("AUTHORING_TOOL_TIMEOUT");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new IllegalStateException("AUTHORING_TOOL_INTERRUPTED");
        } catch (Exception failure) {
            // A write may have committed before transport failed. The governed boundary
            // records an unknown outcome; recovery must read the receiver's receipt.
            throw new IllegalStateException("AUTHORING_TOOL_TRANSPORT_INCOMPLETE");
        }
    }
    private String id(Object value) {
        if (!(value instanceof String text) || !text.matches("[a-z][a-z0-9-]{1,119}")) throw new IllegalArgumentException("AUTHORING_WORK_ID_INVALID");
        return text;
    }
}
