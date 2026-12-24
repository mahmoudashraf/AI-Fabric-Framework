package com.ai.fabric.runtime.mcp;

import ai.fabric.execution.context.ExecutionSource;
import ai.fabric.intent.action.ActionContext;
import com.ai.fabric.runtime.auth.RuntimeAccessSubjects;
import com.ai.fabric.runtime.auth.RuntimeAuthCallerType;
import com.ai.fabric.runtime.auth.RuntimeAuthMode;
import com.ai.fabric.runtime.auth.RuntimeRequestAuthResolver;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** A private backend opts in on the originating POST. No tool argument or trace can register an observer. */
@Component
@ConditionalOnProperty(name = "loomai.mcp.enabled", havingValue = "true")
final class RuntimeMcpActivity implements WebMvcConfigurer, HandlerInterceptor {
    private static final String ATTRIBUTE = RuntimeMcpActivity.class.getName();
    private static final String OPT_IN = "X-LoomAI-MCP-Progress";
    private static final String REQUEST_ID = "X-Request-ID";
    private static final String SCOPE = "operation-activity:read";
    private static final int MAX_REQUESTS = 256;
    private static final int MAX_EVENTS = 16;
    private final Map<Key, Registration> active = new HashMap<>();
    private final RuntimeRequestAuthResolver auth;
    private final RuntimeAuthProperties properties;
    private final String deployment;
    private final String target;

    RuntimeMcpActivity(RuntimeRequestAuthResolver auth, RuntimeAuthProperties properties,
                       @Value("${loomai.mcp.deployment-id}") String deployment,
                       @Value("${loomai.mcp.target-profile-id}") String target) {
        this.auth = auth;
        this.properties = properties;
        this.deployment = deployment;
        this.target = target;
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/chat/me/query", "/api/chat/me/query-once",
            "/api/chat/me/conversations/{conversationId}/messages", "/api/tasks/v1/tasks/{taskCode}/execute",
            "/api/tasks/v1/tasks/{taskCode}/action-proposals/{receiptId}/decisions");
    }

    @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!"POST".equals(request.getMethod()) || !"true".equals(request.getHeader(OPT_IN))) return true;
        var caller = authorize(request);
        String id = request.getHeader(REQUEST_ID);
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}") || Collections.list(request.getHeaders(REQUEST_ID)).size() != 1
            || Collections.list(request.getHeaders(OPT_IN)).size() != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A single operation request identifier is required.");
        }
        var registration = new Registration(key(caller, id), caller);
        synchronized (active) {
            if (active.size() >= MAX_REQUESTS) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            if (active.putIfAbsent(registration.key, registration) != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The operation request is already active.");
            }
        }
        request.setAttribute(ATTRIBUTE, registration);
        return true;
    }

    @Override public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (request.getAttribute(ATTRIBUTE) instanceof Registration registration) {
            request.removeAttribute(ATTRIBUTE);
            synchronized (active) { active.remove(registration.key, registration); }
            registration.finish();
        }
    }

    private RuntimeResolvedIdentity authorize(HttpServletRequest request) {
        var caller = auth.resolveVerifiedPrivateContext(request, "operation activity");
        auth.requireScope(caller, SCOPE, "operation activity");
        var subject = caller.getAuthContext();
        var ingress = properties.getIngress();
        // Require registered private ingress and the configured deployment, even if public tokens are disabled.
        if (subject.getCallerType() != RuntimeAuthCallerType.TRUSTED_BACKEND
            || subject.getAuthMode() != RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED
            || subject.isAnonymousSession() || !deployment.equals(subject.getDeploymentId())
            || !StringUtils.hasText(subject.getTenantId()) || !StringUtils.hasText(subject.getCustomerId())
            || !ingress.getAcceptedIssuers().contains(subject.getIssuer())
            || Collections.disjoint(ingress.getAcceptedAudiences(), subject.getAudiences())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return caller;
    }

    private record Key(String requestId, String deployment, String target, String customer, String tenant,
                       String subject, String subjectType, String session, String issuer,
                       Set<String> audiences, Set<String> scopes) { }

    private Key key(RuntimeResolvedIdentity identity, String requestId) {
        var caller = identity.getAuthContext();
        return new Key(requestId, deployment, target, caller.getCustomerId(), caller.getTenantId(),
            caller.getSubjectId(), caller.getSubjectType().name(), caller.getSessionId(), caller.getIssuer(),
            Set.copyOf(caller.getAudiences()), Set.copyOf(caller.getGrantedScopes()));
    }

    Snapshot read(HttpServletRequest request, String requestId, long after, long waitMs) throws InterruptedException {
        var caller = authorize(request);
        Registration registration;
        synchronized (active) { registration = active.get(key(caller, requestId)); }
        if (registration == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return registration.snapshot(after, waitMs, caller.getAuthContext().getExpiresAt());
    }

    static Invocation begin(String actionId, ActionContext context) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)
            || !(attributes.getRequest().getAttribute(ATTRIBUTE) instanceof Registration registration)) return null;
        var expected = RuntimeAccessSubjects.from(registration.caller);
        var actual = context.authContext();
        // Legacy chat generates a local session when the signed assertion has none.
        if (expected.getSessionId() == null) expected.setSessionId(actual.getSessionId());
        var variables = attributes.getRequest().getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (variables instanceof Map<?, ?> route && route.get("taskCode") instanceof String taskCode) {
            // Managed Tasks uses the published task grants, not the service's admission grants.
            var pipeline = context.pipelineContext();
            var request = pipeline == null ? null : pipeline.getOrchestrationRequest();
            var trusted = request == null ? null : request.trustedExecutionContext();
            String operation = route.containsKey("receiptId") ? "confirm" : "execute";
            if (!registration.key.scopes().contains("task:" + taskCode + ":" + operation)
                || trusted == null || trusted.source() != ExecutionSource.APPLICATION || trusted.subject() == null
                || !"managed-task".equals(trusted.subject().subjectType()) || !taskCode.equals(trusted.subject().subjectId())) {
                throw new SecurityException("Unverified MCP task context.");
            }
        } else if (actual.getGrantedScopes() == null || !registration.key.scopes().equals(Set.copyOf(actual.getGrantedScopes()))) {
            throw new SecurityException("Unverified MCP operation grants.");
        }
        // TrustedExecutionContext represents grants as a set, so list order can change in transit.
        expected.setGrantedScopes(actual.getGrantedScopes());
        if (!context.isAuthenticated() || !StringUtils.hasText(context.requestId())
            || !StringUtils.hasText(actionId) || !expected.equals(actual)) {
            throw new SecurityException("Unverified MCP operation context.");
        }
        return registration.begin(context.requestId(), actionId);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Event(long cursor, String invocationId, Instant serverTime, double progress, Double total) { }
    record Snapshot(long cursor, List<Event> events) { }

    record Invocation(Registration registration, String actionRequestId, String actionId, String invocationId)
        implements Consumer<JsonNode>, AutoCloseable {
        @Override public void accept(JsonNode frame) { registration.publish(this, frame); }
        @Override public void close() { registration.settled(this); }
    }

    private static final class Registration {
        private final Key key;
        private final RuntimeResolvedIdentity caller;
        private final ArrayDeque<Event> events = new ArrayDeque<>();
        private final Set<Invocation> invocations = new HashSet<>();
        private long cursor;
        private boolean finished;

        private Registration(Key key, RuntimeResolvedIdentity caller) {
            this.key = key;
            this.caller = caller;
        }

        private boolean live() {
            return !finished && caller.getAuthContext().getExpiresAt().isAfter(Instant.now());
        }

        synchronized Invocation begin(String actionRequestId, String actionId) {
            if (!live()) throw new SecurityException("Expired MCP operation context.");
            var invocation = new Invocation(this, actionRequestId, actionId, UUID.randomUUID().toString());
            invocations.add(invocation);
            return invocation;
        }

        synchronized void publish(Invocation invocation, JsonNode frame) {
            if (!live() || !invocations.contains(invocation)) return;
            if (events.size() == MAX_EVENTS) events.removeFirst();
            events.addLast(new Event(++cursor, invocation.invocationId(), Instant.now(), frame.get("progress").doubleValue(),
                frame.has("total") ? frame.get("total").doubleValue() : null));
            notifyAll();
        }

        synchronized Snapshot snapshot(long after, long waitMs, Instant expiresAt) throws InterruptedException {
            long until = System.nanoTime() + waitMs * 1_000_000;
            while (live() && expiresAt.isAfter(Instant.now())) {
                var updates = events.stream().filter(event -> event.cursor() > after).toList();
                long remaining = (until - System.nanoTime()) / 1_000_000;
                if (!updates.isEmpty() || remaining <= 0) return new Snapshot(cursor, updates);
                wait(remaining);
            }
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        synchronized void settled(Invocation invocation) {
            invocations.remove(invocation);
            events.removeIf(event -> event.invocationId().equals(invocation.invocationId()));
            notifyAll();
        }

        synchronized void finish() {
            finished = true;
            invocations.clear();
            events.clear();
            notifyAll();
        }
    }
}
