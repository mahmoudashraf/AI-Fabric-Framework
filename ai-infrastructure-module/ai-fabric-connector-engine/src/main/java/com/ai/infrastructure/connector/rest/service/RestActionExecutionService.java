package com.ai.infrastructure.connector.rest.service;

import com.ai.infrastructure.connector.rest.api.ActionExecuteRequestDto;
import com.ai.infrastructure.connector.rest.api.ActionResultDto;
import com.ai.infrastructure.connector.rest.api.ActionTargetRefDto;
import com.ai.infrastructure.connector.rest.api.TraceContextDto;
import com.ai.infrastructure.connector.rest.api.VerifiedAuthContextDto;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfig;
import com.ai.infrastructure.connector.rest.template.TemplateEngine;
import com.ai.infrastructure.connector.rest.util.TraceContextSupport;
import com.ai.infrastructure.connector.rest.util.UrlBuilder;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Slf4j
@Service
public class RestActionExecutionService {

    private static final String AUTHZ_CONTRACT_VERSION = "AUTH_CONTEXT_V1";
    private static final String ERROR_INVALID_REQUEST = "INVALID_REQUEST";
    private static final String ERROR_ACTION_NOT_SUPPORTED = "ACTION_NOT_SUPPORTED";
    private static final String ERROR_AUTHZ_DENIED = "AUTHZ_DENIED";
    private static final String ERROR_AUTHZ_UNAVAILABLE = "AUTHZ_UNAVAILABLE";
    private static final String ERROR_TIMEOUT = "TIMEOUT";
    private static final String ERROR_SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE";

    private final RestRoutingConfig config;
    private final TemplateEngine templateEngine;
    private final ObjectMapper objectMapper;
    private final IdempotencyStore idempotencyStore;
    private final RestAuthzProxyService authzProxyService;
    private final ProviderHttpClient providerHttpClient;
    private final ProtectedResourceService protectedResourceService;
    private final SourceProjectionQueryService sourceProjectionQueryService;

    private final HttpClient httpClient;
    private final WorkflowInvocationProof proofs = new WorkflowInvocationProof();

    public RestActionExecutionService(RestRoutingConfig config,
                                     TemplateEngine templateEngine,
                                     ObjectMapper objectMapper,
                                     IdempotencyStore idempotencyStore,
                                     RestAuthzProxyService authzProxyService) {
        this(config, templateEngine, objectMapper, idempotencyStore, authzProxyService, null, null, null);
    }

    public RestActionExecutionService(RestRoutingConfig config,
                                     TemplateEngine templateEngine,
                                     ObjectMapper objectMapper,
                                     IdempotencyStore idempotencyStore,
                                     RestAuthzProxyService authzProxyService,
                                     ProviderHttpClient providerHttpClient,
                                     ProtectedResourceService protectedResourceService) {
        this(
            config,
            templateEngine,
            objectMapper,
            idempotencyStore,
            authzProxyService,
            providerHttpClient,
            protectedResourceService,
            null
        );
    }

    @Autowired
    public RestActionExecutionService(RestRoutingConfig config,
                                     TemplateEngine templateEngine,
                                     ObjectMapper objectMapper,
                                     IdempotencyStore idempotencyStore,
                                     RestAuthzProxyService authzProxyService,
                                     ProviderHttpClient providerHttpClient,
                                     ProtectedResourceService protectedResourceService,
                                     SourceProjectionQueryService sourceProjectionQueryService) {
        this.config = config;
        this.templateEngine = templateEngine;
        this.objectMapper = objectMapper;
        this.idempotencyStore = idempotencyStore;
        this.authzProxyService = authzProxyService;
        this.providerHttpClient = providerHttpClient;
        this.protectedResourceService = protectedResourceService;
        this.sourceProjectionQueryService = sourceProjectionQueryService;

        Duration connectTimeout = Duration.ofMillis(Math.max(100, config != null && config.getConnector() != null && config.getConnector().getHttp() != null
            ? config.getConnector().getHttp().getConnectTimeoutMs()
            : 2000));

        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .build();
    }

    public ActionResultDto execute(ActionExecuteRequestDto request) {
        long start = System.currentTimeMillis();

        if (request != null && request.workflowInvocation() != null) {
            WorkflowInvocationProof.Verified verified;
            try { verified = proofs.consume(request, config); }
            catch (SecurityException denied) { return ActionResultDto.failure("WORKFLOW_INVOCATION_DENIED", "Invalid invocation."); }
            var bound = verified.request();
            var result = executeOnce(config.getActions().get(bound.actionId()), bound, start,
                verified.expires(), request.workflowInvocation().lookup());
            // Only explicit pre-dispatch failures may be classified as not sent.
            return result.workflowDisposition() != null ? result
                : ActionResultDto.disposition(bound.idempotencyKey(), "NOT_DISPATCHED", null, null);
        }
        String actionId = request != null ? request.actionId() : null;
        if (!StringUtils.hasText(actionId)) {
            return ActionResultDto.failure(ERROR_INVALID_REQUEST, "actionId is required.");
        }

        RestRoutingConfig.ActionRoute route = config != null && config.getActions() != null
            ? config.getActions().get(actionId.trim())
            : null;

        if (route == null) {
            return ActionResultDto.failure(ERROR_ACTION_NOT_SUPPORTED, "Action is not supported.");
        }

        if (config != null && config.getConnector() != null && config.getConnector().getIdempotency() != null
            && config.getConnector().getIdempotency().isEnabled()
            && StringUtils.hasText(request.idempotencyKey())) {
            return idempotencyStore.executeIdempotent(actionId.trim(), request.idempotencyKey().trim(), () -> executeOnce(route, request, start));
        }

        return executeOnce(route, request, start);
    }

    private ActionResultDto executeOnce(RestRoutingConfig.ActionRoute route, ActionExecuteRequestDto request, long startMs) {
        return executeOnce(route, request, startMs, 0, false);
    }

    private ActionResultDto executeOnce(RestRoutingConfig.ActionRoute route, ActionExecuteRequestDto request,
                                        long startMs, long expires, boolean lookup) {
        boolean providerRoute = StringUtils.hasText(route.getConnectionProfileRef());
        boolean projectionRoute = route.getSourceProjection() != null;
        ResolvedUpstream resolved = providerRoute || projectionRoute ? null : resolveUpstream(route);
        Map<String, Object> ctx = templateEngine.contextFor(request, resolved);
        URI uri = null;
        if (resolved != null) {
            try {
                uri = buildUpstreamUri(resolved, route, ctx);
            } catch (IllegalArgumentException ex) {
                return ActionResultDto.failure(ERROR_INVALID_REQUEST, ex.getMessage());
            }
        }
        ActionResultDto authzResult = authorizeAction(route, request, ctx);
        if (authzResult != null) {
            return authzResult;
        }

        if (providerRoute) {
            return executeProviderRoute(route, request, ctx, startMs);
        }
        if (projectionRoute) {
            return executeProjectionRoute(route, request, ctx, startMs);
        }

        String method = StringUtils.hasText(route.getMethod()) ? route.getMethod().trim().toUpperCase(Locale.ROOT) : "POST";

        int timeoutMs = route.getTimeoutMs() != null
            ? route.getTimeoutMs()
            : (config != null && config.getConnector() != null && config.getConnector().getHttp() != null ? config.getConnector().getHttp().getTimeoutMs() : 8000);
        Duration timeout = Duration.ofMillis(Math.max(100, timeoutMs));

        Map<String, String> headers = buildHeaders(route, request);
        Object requestBodyTemplate = route.getRequest() != null ? route.getRequest().getBody() : null;
        Object resolvedBody = !lookup && requestBodyTemplate != null ? templateEngine.resolve(requestBodyTemplate, ctx) : null;
        String jsonBody = resolvedBody != null ? writeJson(resolvedBody) : "";

        if (expires != 0) {
            if (!uri.toString().equals(route.getWorkflowReceiver()) || expires <= System.currentTimeMillis())
                return ActionResultDto.failure("WORKFLOW_INVOCATION_DENIED", "Invalid invocation.");
            var outbound = buildHttpRequest(uri, lookup ? "HEAD" : method, headers, jsonBody, timeout);
            try {
                // No normalizer, business JSON, or configured retry policy can manufacture a receipt.
                var response = httpClient.send(outbound, HttpResponse.BodyHandlers.discarding());
                return disposition(request.idempotencyKey(), response.statusCode(), response.headers(), lookup);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception uncertain) {
                // Never expose upstream exception details or classify a connection loss as a rejection.
            }
            return ActionResultDto.disposition(request.idempotencyKey(), "UNKNOWN", null, null);
        }
        HttpRequest httpRequest = buildHttpRequest(uri, method, headers, jsonBody, timeout);

        RestRoutingConfig.Retry retry = config != null && config.getConnector() != null && config.getConnector().getHttp() != null
            ? config.getConnector().getHttp().getRetry()
            : null;

        boolean canRetry = isSafeMethod(method) || StringUtils.hasText(request.idempotencyKey());
        int maxAttempts = retry != null && retry.isEnabled() && canRetry ? Math.max(1, retry.getMaxAttempts()) : 1;
        int backoffMs = retry != null ? Math.max(0, retry.getBackoffMs()) : 0;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                ActionResultDto out = normalizeResponse(
                    route,
                    request,
                    response.statusCode(),
                    response.body(),
                    null,
                    Map.of(),
                    ctx,
                    startMs
                );

                if (attempt < maxAttempts && shouldRetryResponse(retry, response)) {
                    sleep(backoffMs, attempt);
                    continue;
                }

                return out;
            } catch (InterruptedException ie) {
                // Preserve the interrupt flag for cooperative cancellation; do not retry.
                Thread.currentThread().interrupt();
                return ActionResultDto.failure(ERROR_SERVICE_UNAVAILABLE, "Upstream request interrupted.");
            } catch (Exception ex) {
                if (attempt < maxAttempts && shouldRetryException(retry, ex)) {
                    sleep(backoffMs, attempt);
                    continue;
                }
                String msg = isTimeout(ex) ? "Upstream request timed out." : "Upstream service unavailable.";
                return ActionResultDto.failure(isTimeout(ex) ? ERROR_TIMEOUT : ERROR_SERVICE_UNAVAILABLE, msg);
            }
        }

        return ActionResultDto.failure(ERROR_SERVICE_UNAVAILABLE, "Upstream service unavailable.");
    }

    static ActionResultDto disposition(String key, int status, java.net.http.HttpHeaders headers, boolean lookup) {
        if (headers.allValues("LoomAI-Operation").equals(List.of(key))) {
            var receipts = headers.allValues("LoomAI-Receipt");
            if ((status == 200 || status == 201 || status == 204) && receipts.size() == 1
                && receipts.getFirst().matches("[A-Za-z0-9._:-]{1,128}")
                && headers.allValues("LoomAI-Uncommitted").isEmpty())
                return ActionResultDto.disposition(key, "EXECUTED", receipts.getFirst(), null);
            if (!lookup && status == 422 && receipts.isEmpty()
                && headers.allValues("LoomAI-Uncommitted").equals(List.of("true"))) {
                var fields = headers.allValues("LoomAI-Invalid-Field");
                return ActionResultDto.disposition(key, "REJECTED", null,
                    fields.size() == 1 && fields.getFirst().matches("[A-Za-z][A-Za-z0-9_.]{0,63}") ? fields.getFirst() : null);
            }
        }
        return ActionResultDto.disposition(key, "UNKNOWN", null, null);
    }

    private ActionResultDto executeProjectionRoute(
        RestRoutingConfig.ActionRoute route,
        ActionExecuteRequestDto request,
        Map<String, Object> ctx,
        long startMs
    ) {
        if (sourceProjectionQueryService == null) {
            return ActionResultDto.failure(ERROR_SERVICE_UNAVAILABLE, "Source projection query service is unavailable.");
        }
        try {
            Map<String, Object> response = sourceProjectionQueryService.query(
                route.getSourceProjection(),
                request != null ? request.params() : Map.of()
            );
            return normalizeResponse(route, request, 200, writeJson(response), null, Map.of(), ctx, startMs);
        } catch (SourceProjectionQueryService.ProjectionQueryException exception) {
            return ActionResultDto.failure(exception.errorCode(), exception.getMessage());
        }
    }

    private ActionResultDto executeProviderRoute(
        RestRoutingConfig.ActionRoute route,
        ActionExecuteRequestDto request,
        Map<String, Object> ctx,
        long startMs
    ) {
        if (providerHttpClient == null || protectedResourceService == null) {
            return ActionResultDto.failure(ERROR_SERVICE_UNAVAILABLE, "Provider integration services are unavailable.");
        }
        try {
            Object resolvedQuery = route.getRequest() != null
                ? templateEngine.resolve(route.getRequest().getQuery(), ctx)
                : Map.of();
            Map<String, Object> query = resolvedQuery instanceof Map<?, ?> map ? toStringObjectMap(map) : Map.of();
            Object body = route.getRequest() != null && route.getRequest().getBody() != null
                ? templateEngine.resolve(route.getRequest().getBody(), ctx)
                : null;
            Map<String, String> headers = new LinkedHashMap<>();
            if (route.getHeaders() != null) {
                route.getHeaders().forEach((name, template) -> {
                    Object value = templateEngine.resolve(template, ctx);
                    if (StringUtils.hasText(name) && value != null) {
                        headers.put(name.trim(), value.toString());
                    }
                });
            }
            if (request != null && request.trace() != null) {
                headers.putAll(TraceContextSupport.forwardHeaders(request.trace()));
            }
            boolean forwardsIdempotency = request != null
                && StringUtils.hasText(request.idempotencyKey())
                && StringUtils.hasText(route.getIdempotencyHeader());
            if (forwardsIdempotency) {
                headers.put(route.getIdempotencyHeader().trim(), request.idempotencyKey().trim());
            }
            ProtectedResourceService.BoundRequest bound = protectedResourceService.apply(
                route.getProtectedResourceBindingRef(),
                route.getConnectionProfileRef(),
                route.getRequiredCapabilityGrants(),
                route.getTrustedResourcePlacements(),
                route.getPath(),
                query,
                headers,
                body,
                request != null ? request.params() : Map.of()
            );
            int timeoutMs = route.getTimeoutMs() != null
                ? route.getTimeoutMs()
                : config.getConnector().getHttp().getTimeoutMs();
            ProviderHttpClient.ProviderResponse response = providerHttpClient.execute(new ProviderHttpClient.ProviderRequest(
                route.getConnectionProfileRef(),
                route.getMethod(),
                bound.path(),
                bound.query(),
                bound.headers(),
                bound.body() != null ? writeJson(bound.body()) : null,
                timeoutMs,
                5 * 1024 * 1024,
                isSafeMethod(route.getMethod()) || forwardsIdempotency
            ));
            String errorCode = response.successful()
                ? null
                : providerHttpClient.classify(route.getConnectionProfileRef(), response.status(), response.body()).name();
            return normalizeResponse(
                route,
                request,
                response.status(),
                response.body(),
                errorCode,
                response.correlationHeaders(),
                ctx,
                startMs
            );
        } catch (ProviderCallException ex) {
            return ActionResultDto.failure(ex.errorClass().name(), ex.getMessage());
        }
    }

    private ActionResultDto authorizeAction(RestRoutingConfig.ActionRoute route,
                                            ActionExecuteRequestDto request,
                                            Map<String, Object> ctx) {
        RestRoutingConfig.ActionAuthz routeAuthz = route != null ? route.getAuthz() : null;
        if (routeAuthz == null || !routeAuthz.isEnabled()) {
            return null;
        }

        TraceContextDto trace = request != null ? request.trace() : null;
        VerifiedAuthContextDto authContext = trace != null ? trace.authContext() : null;
        if (authContext == null || !StringUtils.hasText(authContext.subjectId())) {
            return ActionResultDto.failure(
                ERROR_AUTHZ_DENIED,
                "Verified auth context is required for connector action authorization."
            );
        }

        ConnectorActionAuthzRequest authzRequest = buildAuthzRequest(routeAuthz, request, ctx, trace, authContext);
        String jsonBody;
        try {
            jsonBody = objectMapper.writeValueAsString(authzRequest);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize connector authz request JSON: " + ex.getMessage(), ex);
        }

        RestAuthzProxyService.ProxyResponse proxyResponse;
        try {
            proxyResponse = authzProxyService.forward(jsonBody);
        } catch (IllegalStateException ex) {
            return ActionResultDto.failure(ERROR_AUTHZ_UNAVAILABLE, ex.getMessage());
        }

        if (proxyResponse == null || proxyResponse.status() < 200 || proxyResponse.status() >= 300) {
            return ActionResultDto.failure(
                ERROR_AUTHZ_UNAVAILABLE,
                "Connector action authorization check failed before execution."
            );
        }

        ConnectorActionAuthzResponse authzResponse;
        try {
            authzResponse = objectMapper.readValue(proxyResponse.body(), ConnectorActionAuthzResponse.class);
        } catch (Exception ex) {
            return ActionResultDto.failure(
                ERROR_AUTHZ_UNAVAILABLE,
                "Connector action authorization response was invalid."
            );
        }

        if (authzResponse == null || !Boolean.TRUE.equals(authzResponse.granted())) {
            String reason = authzResponse != null && StringUtils.hasText(authzResponse.reason())
                ? authzResponse.reason().trim()
                : "Connector action authorization denied execution.";
            return ActionResultDto.failure(ERROR_AUTHZ_DENIED, reason);
        }

        return null;
    }

    private boolean shouldRetryResponse(RestRoutingConfig.Retry retry, HttpResponse<String> response) {
        if (retry == null || !retry.isEnabled() || response == null) {
            return false;
        }
        int status = response.statusCode();
        List<Integer> retryOn = retry.getRetryOn() != null ? retry.getRetryOn() : List.of();
        return retryOn.contains(status);
    }

    private boolean shouldRetryException(RestRoutingConfig.Retry retry, Exception ex) {
        if (retry == null || !retry.isEnabled() || ex == null) {
            return false;
        }
        if (ex instanceof IllegalArgumentException || ex instanceof IllegalStateException) {
            return false;
        }
        return isTimeout(ex);
    }

    private boolean isTimeout(Exception ex) {
        if (ex == null || ex.getMessage() == null) {
            return false;
        }
        String msg = ex.getMessage().toLowerCase(Locale.ROOT);
        return msg.contains("timed out") || msg.contains("timeout");
    }

    private void sleep(int backoffMs, int attempt) {
        if (backoffMs <= 0) {
            return;
        }
        long multiplier = Math.max(1L, 1L << Math.min(8, Math.max(0, attempt - 1)));
        long delay = Math.min((long) backoffMs * multiplier, 5000L);
        try {
            Thread.sleep(delay);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private ActionResultDto normalizeResponse(RestRoutingConfig.ActionRoute route,
                                              ActionExecuteRequestDto request,
                                              int status,
                                              String rawBody,
                                              String classifiedError,
                                              Map<String, String> providerCorrelation,
                                              Map<String, Object> ctx,
                                              long startMs) {
        RestRoutingConfig.Response responseConfig = route.getResponse();
        boolean success = isSuccessStatus(responseConfig, status);

        Object parsedBody = parseJsonLenient(rawBody);
        if (success) {
            parsedBody = filterResponseCollections(responseConfig, parsedBody);
            parsedBody = projectResponseCollectionFields(responseConfig, parsedBody);
        }
        Map<String, Object> bodyCtx = new LinkedHashMap<>(ctx);
        bodyCtx.put("status", status);
        bodyCtx.put("body", parsedBody);

        Map<String, Object> data;
        if (responseConfig != null && responseConfig.getResult() != null) {
            Object templated = templateEngine.resolve(responseConfig.getResult(), bodyCtx);
            data = normalizeToDataMap(templated);
        } else {
            data = normalizeToDataMap(parsedBody);
        }
        if (providerCorrelation != null && !providerCorrelation.isEmpty()) {
            Map<String, Object> withEvidence = new LinkedHashMap<>(data);
            withEvidence.put("providerCorrelation", Map.copyOf(providerCorrelation));
            data = Map.copyOf(withEvidence);
        }

        String message;
        if (responseConfig != null && StringUtils.hasText(responseConfig.getMessage())) {
            Object templated = templateEngine.resolve(responseConfig.getMessage(), bodyCtx);
            message = templated != null ? templated.toString() : null;
        } else {
            message = success ? "Action executed." : "Upstream call failed.";
        }

        List<ActionTargetRefDto> pinnedTargets = List.of();
        if (responseConfig != null && responseConfig.getPinnedTargets() != null) {
            Object templated = templateEngine.resolve(responseConfig.getPinnedTargets(), bodyCtx);
            pinnedTargets = parsePinnedTargets(templated);
        }
        if (responseConfig != null && responseConfig.getPinnedTargetsFromCollection() != null) {
            pinnedTargets = mergePinnedTargets(
                pinnedTargets,
                parsePinnedTargetsFromCollection(responseConfig.getPinnedTargetsFromCollection(), parsedBody)
            );
        }

        String errorCode = null;
        if (!success) {
            errorCode = StringUtils.hasText(classifiedError)
                ? classifiedError
                : status > 0 ? ("UPSTREAM_HTTP_" + status) : ERROR_SERVICE_UNAVAILABLE;
        }
        String groundingSufficiency = resolveGroundingSufficiency(responseConfig, success, data);

        long tookMs = System.currentTimeMillis() - startMs;
        log.info("Action '{}' -> {} {} (status={}, success={}, tookMs={})",
            request != null ? request.actionId() : "unknown",
            "upstream",
            route.getMethod(),
            status,
            success,
            tookMs
        );

        return new ActionResultDto(
            success,
            message,
            data,
            pinnedTargets,
            groundingSufficiency,
            errorCode
        );
    }

    private String resolveGroundingSufficiency(RestRoutingConfig.Response responseConfig,
                                               boolean success,
                                               Map<String, Object> data) {
        if (!success) {
            return null;
        }
        if (responseConfig != null && responseConfig.getGroundingSufficiency() != null) {
            return responseConfig.getGroundingSufficiency().name();
        }
        if (data == null) {
            return null;
        }
        Object items = data.get("_items");
        Object count = data.get("_count");
        if (items instanceof List<?> list && list.isEmpty()
            && count instanceof Number number && number.intValue() == 0) {
            return RestRoutingConfig.Response.GroundingSufficiency.INSUFFICIENT.name();
        }
        return null;
    }

    private Object filterResponseCollections(RestRoutingConfig.Response responseConfig, Object parsedBody) {
        if (responseConfig == null || responseConfig.getCollectionFilters() == null
            || responseConfig.getCollectionFilters().isEmpty()) {
            return parsedBody;
        }
        JsonNode root = objectMapper.valueToTree(parsedBody);
        if (!(root instanceof ObjectNode objectRoot)) {
            throw malformedProviderResponse("Provider response filters require a JSON object response.");
        }
        for (RestRoutingConfig.ResponseCollectionFilter filter : responseConfig.getCollectionFilters()) {
            JsonNode selected = objectRoot.at(filter.getCollectionJsonPointer());
            if (!(selected instanceof ArrayNode sourceItems)) {
                throw malformedProviderResponse("Provider response collection filter did not resolve to a list.");
            }
            ArrayNode included = objectMapper.createArrayNode();
            for (JsonNode item : sourceItems) {
                if (!item.isObject()) {
                    throw malformedProviderResponse("Provider response collection contains a non-object item.");
                }
                if (matchesInclusionConditions(item, filter.getInclusionConditions())) {
                    included.add(item.deepCopy());
                }
            }
            replaceObjectField(objectRoot, filter.getCollectionJsonPointer(), included);
            if (StringUtils.hasText(filter.getCountJsonPointer())) {
                replaceObjectField(
                    objectRoot,
                    filter.getCountJsonPointer(),
                    objectMapper.getNodeFactory().numberNode(included.size())
                );
            }
        }
        return objectMapper.convertValue(objectRoot, Object.class);
    }

    private Object projectResponseCollectionFields(
        RestRoutingConfig.Response responseConfig,
        Object parsedBody
    ) {
        if (responseConfig == null || responseConfig.getCollectionFieldProjections() == null
            || responseConfig.getCollectionFieldProjections().isEmpty()) {
            return parsedBody;
        }
        JsonNode root = objectMapper.valueToTree(parsedBody);
        if (!(root instanceof ObjectNode objectRoot)) {
            throw malformedProviderResponse("Provider response field projections require a JSON object response.");
        }
        for (RestRoutingConfig.ResponseCollectionFieldProjection projection
            : responseConfig.getCollectionFieldProjections()) {
            JsonNode selected = objectRoot.at(projection.getCollectionJsonPointer());
            if (!(selected instanceof ArrayNode sourceItems)) {
                throw malformedProviderResponse("Provider response field projection did not resolve to a list.");
            }
            for (JsonNode item : sourceItems) {
                if (!(item instanceof ObjectNode objectItem)) {
                    throw malformedProviderResponse("Provider response collection contains a non-object item.");
                }
                for (Map.Entry<String, String> field : projection.getFields().entrySet()) {
                    String targetField = field.getKey();
                    if (objectItem.has(targetField)) {
                        throw malformedProviderResponse(
                            "Provider response field projection would overwrite an existing field."
                        );
                    }
                    JsonNode source = objectItem.at(field.getValue());
                    if (source.isMissingNode() || source.isNull()) {
                        throw malformedProviderResponse(
                            "Provider response field projection source is missing."
                        );
                    }
                    objectItem.set(targetField, source.deepCopy());
                }
            }
        }
        return objectMapper.convertValue(objectRoot, Object.class);
    }

    private boolean matchesInclusionConditions(
        JsonNode item,
        List<RestRoutingConfig.RecordInclusionCondition> conditions
    ) {
        return conditions.stream().allMatch(condition -> {
            JsonNode value = item.at(condition.getJsonPointer());
            if (!value.isValueNode()) {
                return false;
            }
            String actual = value.asText("").trim();
            return condition.getAllowedValues().stream()
                .anyMatch(allowed -> allowed.equalsIgnoreCase(actual));
        });
    }

    private void replaceObjectField(ObjectNode root, String pointerValue, JsonNode replacement) {
        JsonPointer pointer;
        try {
            pointer = JsonPointer.compile(pointerValue);
        } catch (IllegalArgumentException ex) {
            throw malformedProviderResponse("Provider response filter contains an invalid JSON Pointer.");
        }
        JsonPointer leaf = pointer.last();
        JsonNode parent = root.at(pointer.head());
        String property = leaf != null ? leaf.getMatchingProperty() : null;
        if (!(parent instanceof ObjectNode parentObject) || !StringUtils.hasText(property)) {
            throw malformedProviderResponse("Provider response filter must address an object field.");
        }
        parentObject.set(property, replacement);
    }

    private ProviderCallException malformedProviderResponse(String message) {
        return new ProviderCallException(ProviderErrorClass.MALFORMED_RESPONSE, 0, message);
    }

    private boolean isSuccessStatus(RestRoutingConfig.Response responseConfig, int status) {
        List<Integer> ok = responseConfig != null ? responseConfig.getSuccessHttpStatus() : null;
        if (ok != null && !ok.isEmpty()) {
            return ok.contains(status);
        }
        return status >= 200 && status < 300;
    }

    private List<ActionTargetRefDto> parsePinnedTargets(Object templated) {
        if (templated == null) {
            return List.of();
        }
        try {
            if (templated instanceof List<?> list) {
                List<ActionTargetRefDto> out = new ArrayList<>();
                for (Object item : list) {
                    if (item == null) {
                        continue;
                    }
                    ActionTargetRefDto ref = objectMapper.convertValue(item, ActionTargetRefDto.class);
                    if (ref != null) {
                        out.add(ref);
                    }
                }
                return Collections.unmodifiableList(out);
            }
            return List.of(objectMapper.convertValue(templated, ActionTargetRefDto.class));
        } catch (Exception ex) {
            return List.of();
        }
    }

    private List<ActionTargetRefDto> parsePinnedTargetsFromCollection(
        RestRoutingConfig.PinnedTargetsFromCollection config,
        Object parsedBody
    ) {
        JsonNode root = objectMapper.valueToTree(parsedBody);
        JsonNode selected = root.at(config.getCollectionJsonPointer());
        if (!(selected instanceof ArrayNode records)) {
            throw malformedProviderResponse("Pinned target collection did not resolve to a list.");
        }
        List<ActionTargetRefDto> out = new ArrayList<>();
        for (JsonNode record : records) {
            if (out.size() >= config.getMaxTargets()) {
                break;
            }
            if (!record.isObject()) {
                throw malformedProviderResponse("Pinned target collection contains a non-object item.");
            }
            JsonNode idNode = record.at(config.getIdJsonPointer());
            if (!idNode.isValueNode() || !StringUtils.hasText(idNode.asText())) {
                throw malformedProviderResponse("Pinned target record has no configured identity.");
            }
            List<String> content = new ArrayList<>();
            config.getContentFields().forEach((label, pointer) -> {
                JsonNode value = record.at(pointer);
                if (!value.isNull() && value.isValueNode() && StringUtils.hasText(value.asText())) {
                    content.add(label + ": " + value.asText().trim());
                } else if (value.isArray() && !value.isEmpty()) {
                    content.add(label + ": " + value);
                }
            });
            String contentText = content.isEmpty() ? null : String.join("\n", content);
            if (contentText != null && contentText.length() > config.getMaxContentChars()) {
                contentText = contentText.substring(0, config.getMaxContentChars()).trim();
            }
            Map<String, String> metadata = new LinkedHashMap<>();
            config.getMetadataFields().forEach((name, pointer) -> {
                JsonNode value = record.at(pointer);
                if (value.isValueNode() && StringUtils.hasText(value.asText())) {
                    metadata.put(name, value.asText().trim());
                }
            });
            out.add(new ActionTargetRefDto(
                idNode.asText().trim(),
                StringUtils.hasText(config.getVectorSpace()) ? config.getVectorSpace().trim() : null,
                contentText,
                Collections.unmodifiableMap(metadata)
            ));
        }
        return out.isEmpty() ? List.of() : Collections.unmodifiableList(out);
    }

    private List<ActionTargetRefDto> mergePinnedTargets(
        List<ActionTargetRefDto> first,
        List<ActionTargetRefDto> second
    ) {
        Map<String, ActionTargetRefDto> merged = new LinkedHashMap<>();
        addPinnedTargets(merged, first);
        addPinnedTargets(merged, second);
        return merged.isEmpty() ? List.of() : List.copyOf(merged.values());
    }

    private void addPinnedTargets(
        Map<String, ActionTargetRefDto> merged,
        List<ActionTargetRefDto> refs
    ) {
        if (refs == null) {
            return;
        }
        for (ActionTargetRefDto ref : refs) {
            if (ref == null || !StringUtils.hasText(ref.id())) {
                continue;
            }
            String key = (StringUtils.hasText(ref.vectorSpace()) ? ref.vectorSpace().trim() : "")
                + "\u0000" + ref.id().trim();
            merged.putIfAbsent(key, ref);
        }
    }

    private Object parseJsonLenient(String rawBody) {
        if (!StringUtils.hasText(rawBody)) {
            return null;
        }
        try {
            return objectMapper.readValue(rawBody, Object.class);
        } catch (Exception ex) {
            return Map.of("raw", rawBody);
        }
    }

    private Map<String, Object> normalizeToDataMap(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> {
                if (k == null) {
                    return;
                }
                out.put(k.toString(), v);
            });
            return Collections.unmodifiableMap(out);
        }
        if (value instanceof List<?> list) {
            return Map.of("_items", list, "_count", list.size());
        }
        return Map.of("value", value);
    }

    private HttpRequest buildHttpRequest(URI uri,
                                         String method,
                                         Map<String, String> headers,
                                         String jsonBody,
                                         Duration timeout) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(uri)
            .timeout(timeout);

        String m = StringUtils.hasText(method) ? method.trim().toUpperCase(Locale.ROOT) : "POST";
        if ("POST".equals(m) || "PUT".equals(m) || "PATCH".equals(m)) {
            builder.method(m, HttpRequest.BodyPublishers.ofString(jsonBody != null ? jsonBody : "", StandardCharsets.UTF_8));
        } else {
            builder.method(m, HttpRequest.BodyPublishers.noBody());
        }

        builder.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (!StringUtils.hasText(k) || v == null) {
                    return;
                }
                builder.header(k.trim(), v);
            });
        }
        return builder.build();
    }

    private URI buildUpstreamUri(ResolvedUpstream resolved, RestRoutingConfig.ActionRoute route, Map<String, Object> ctx) {
        String baseUrl = resolved.baseUrl;
        String path = StringUtils.hasText(route.getUrl())
            ? resolved.path
            : templateEngine.resolvePath(resolved.path, ctx);

        String url = UrlBuilder.join(baseUrl, path);

        Map<String, Object> queryTemplate = route.getRequest() != null ? route.getRequest().getQuery() : null;
        if (queryTemplate == null || queryTemplate.isEmpty()) {
            return URI.create(url);
        }

        Object resolvedQueryObj = templateEngine.resolve(queryTemplate, ctx);
        Map<String, Object> resolvedQuery = resolvedQueryObj instanceof Map<?, ?> map ? toStringObjectMap(map) : Map.of();
        if (resolvedQuery.isEmpty()) {
            return URI.create(url);
        }

        StringBuilder sb = new StringBuilder(url);
        sb.append(url.contains("?") ? "&" : "?");
        boolean first = true;
        for (Map.Entry<String, Object> entry : resolvedQuery.entrySet()) {
            if (!StringUtils.hasText(entry.getKey()) || entry.getValue() == null) {
                continue;
            }
            if (!first) {
                sb.append("&");
            }
            first = false;
            sb.append(URLEncoder.encode(entry.getKey().trim(), StandardCharsets.UTF_8));
            sb.append("=");
            sb.append(URLEncoder.encode(entry.getValue().toString(), StandardCharsets.UTF_8));
        }
        return URI.create(sb.toString());
    }

    private Map<String, Object> toStringObjectMap(Map<?, ?> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (k == null) {
                return;
            }
            out.put(k.toString(), v);
        });
        return out;
    }

    private Map<String, String> buildHeaders(RestRoutingConfig.ActionRoute route, ActionExecuteRequestDto request) {
        Map<String, String> out = new LinkedHashMap<>();

        if (route.getHeaders() != null) {
            route.getHeaders().forEach((k, v) -> {
                if (!StringUtils.hasText(k) || v == null) {
                    return;
                }
                out.put(k.trim(), v);
            });
        }

        RestRoutingConfig.Connector connector = config != null ? config.getConnector() : null;
        RestRoutingConfig.Upstream upstream = connector != null ? connector.getUpstream() : null;
        RestRoutingConfig.UpstreamAuth auth = upstream != null ? upstream.getAuth() : null;
        if (auth != null && auth.getType() == RestRoutingConfig.UpstreamAuth.AuthType.API_KEY) {
            if (StringUtils.hasText(auth.getHeader()) && StringUtils.hasText(auth.getValue())) {
                out.put(auth.getHeader().trim(), auth.getValue().trim());
            }
        }

        if (request != null && StringUtils.hasText(request.idempotencyKey())
            && StringUtils.hasText(route.getIdempotencyHeader())) {
            String header = route.getIdempotencyHeader().trim();
            out.keySet().removeIf(header::equalsIgnoreCase);
            out.put(header, request.idempotencyKey().trim());
        }

        if (request != null && request.trace() != null) {
            // HTTP header names are case-insensitive; verified trace remains authoritative.
            TraceContextSupport.forwardHeaders(request.trace()).forEach((name, value) -> {
                out.keySet().removeIf(name::equalsIgnoreCase);
                out.put(name, value);
            });
        }

        return out;
    }

    private ConnectorActionAuthzRequest buildAuthzRequest(RestRoutingConfig.ActionAuthz routeAuthz,
                                                          ActionExecuteRequestDto request,
                                                          Map<String, Object> ctx,
                                                          TraceContextDto trace,
                                                          VerifiedAuthContextDto authContext) {
        String subjectId = authContext.subjectId().trim();
        String sessionId = TraceContextSupport.effectiveSessionId(trace);
        String resourceId = resolveAuthzText(routeAuthz.getResourceId(), ctx);
        if (!StringUtils.hasText(resourceId)) {
            resourceId = "action:" + (request != null ? request.actionId() : "unknown");
        }
        String operationType = resolveAuthzText(routeAuthz.getOperationType(), ctx);
        if (!StringUtils.hasText(operationType)) {
            operationType = "EXECUTE_ACTION";
        }
        List<String> requestedScopes = resolveRequestedScopes(routeAuthz.getRequestedScopes(), ctx);
        Map<String, Object> requestContext = resolveRequestContext(routeAuthz.getRequestContext(), ctx);
        requestContext.putIfAbsent("actionId", request != null ? request.actionId() : null);
        requestContext.putIfAbsent("conversationId", trace != null ? trace.conversationId() : null);
        requestContext.putIfAbsent("idempotencyKey", request != null ? request.idempotencyKey() : null);

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("actionId", request != null ? request.actionId() : null);
        metadata.put("routeAuthzEnabled", true);
        if (!requestedScopes.isEmpty()) {
            metadata.put("requestedScopes", requestedScopes);
        }

        return new ConnectorActionAuthzRequest(
            AUTHZ_CONTRACT_VERSION,
            trace != null ? trace.requestId() : null,
            requestedScopes,
            resourceId,
            operationType,
            immutableNoNullValues(requestContext),
            immutableNoNullValues(metadata),
            request != null && request.params() != null ? immutableNoNullValues(request.params()) : Map.of(),
            new ConnectorVerifiedAuthContext(
                subjectId,
                authContext.subjectType(),
                authContext.authMode(),
                authContext.callerType(),
                sessionId,
                authContext.deploymentId(),
                authContext.customerId(),
                TraceContextSupport.effectiveTenantId(trace),
                authContext.issuer(),
                authContext.expiresAt(),
                authContext.grantedScopes() != null ? List.copyOf(authContext.grantedScopes()) : List.of()
            )
        );
    }

    private String resolveAuthzText(String template, Map<String, Object> ctx) {
        if (!StringUtils.hasText(template)) {
            return null;
        }
        Object resolved = templateEngine.resolve(template, ctx);
        if (resolved == null) {
            return null;
        }
        String out = resolved.toString().trim();
        return out.isEmpty() ? null : out;
    }

    private List<String> resolveRequestedScopes(List<String> templates, Map<String, Object> ctx) {
        if (templates == null || templates.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String template : templates) {
            String resolved = resolveAuthzText(template, ctx);
            if (StringUtils.hasText(resolved)) {
                out.add(resolved);
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private Map<String, Object> resolveRequestContext(Object template, Map<String, Object> ctx) {
        if (template == null) {
            return new LinkedHashMap<>();
        }
        Object resolved = templateEngine.resolve(template, ctx);
        if (!(resolved instanceof Map<?, ?> raw)) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(toStringObjectMap(raw));
    }

    private Map<String, Object> immutableNoNullValues(Map<String, ?> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (!StringUtils.hasText(key) || value == null) {
                return;
            }
            out.put(key.trim(), value);
        });
        return out.isEmpty() ? Map.of() : Map.copyOf(out);
    }

    private ResolvedUpstream resolveUpstream(RestRoutingConfig.ActionRoute route) {
        RestRoutingConfig.Connector connector = config != null ? config.getConnector() : null;
        RestRoutingConfig.Upstream upstream = connector != null ? connector.getUpstream() : null;

        if (StringUtils.hasText(route.getUrl())) {
            URI uri = URI.create(route.getUrl().trim());
            String base = uri.getScheme() + "://" + uri.getAuthority();
            String p = uri.getRawPath();
            String query = uri.getRawQuery();
            String fullPath = (p != null ? p : "") + (StringUtils.hasText(query) ? "?" + query : "");
            return new ResolvedUpstream(base, fullPath);
        }

        String baseUrl = upstream != null ? upstream.getBaseUrl() : null;
        if (!StringUtils.hasText(baseUrl)) {
            throw new IllegalStateException("connector.upstream.base-url is required when using action route path.");
        }

        String path = route.getPath();
        if (!StringUtils.hasText(path)) {
            throw new IllegalStateException("Action route must set either url or path.");
        }

        return new ResolvedUpstream(baseUrl.trim(), path.trim());
    }

    private boolean isSafeMethod(String method) {
        String m = method != null ? method.trim().toUpperCase(Locale.ROOT) : "";
        return "GET".equals(m) || "HEAD".equals(m);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize upstream request JSON: " + ex.getMessage(), ex);
        }
    }

    public record ResolvedUpstream(String baseUrl, String path) {
    }

    record ConnectorActionAuthzRequest(
        String contractVersion,
        String requestId,
        List<String> requestedScopes,
        String resourceId,
        String operationType,
        Map<String, Object> requestContext,
        Map<String, Object> metadata,
        Map<String, Object> userAttributes,
        ConnectorVerifiedAuthContext authContext
    ) {
    }

    record ConnectorVerifiedAuthContext(
        String subjectId,
        String subjectType,
        String authMode,
        String callerType,
        String sessionId,
        String deploymentId,
        String customerId,
        String tenantId,
        String issuer,
        String expiresAt,
        List<String> grantedScopes
    ) {
    }

    record ConnectorActionAuthzResponse(
        Boolean granted,
        String reason,
        String policyVersion
    ) {
    }
}
