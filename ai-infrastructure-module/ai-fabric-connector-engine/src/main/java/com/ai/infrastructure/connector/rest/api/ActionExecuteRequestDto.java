package com.ai.infrastructure.connector.rest.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = false)
public record ActionExecuteRequestDto(
    String actionId,
    Map<String, Object> params,
    String idempotencyKey,
    TraceContextDto trace,
    Invocation workflowInvocation
) {
    public ActionExecuteRequestDto(String actionId, Map<String, Object> params, String idempotencyKey, TraceContextDto trace) {
        this(actionId, params, idempotencyKey, trace, null);
    }
    public record Invocation(String action, String reference, String parameters, boolean lookup) {
        @Override public String toString() { return "Invocation[redacted]"; }
    }
}

