package com.ai.infrastructure.connector.rest.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = false)
public record ActionResultDto(
    boolean success,
    String message,
    Map<String, Object> data,
    List<ActionTargetRefDto> pinnedTargets,
    String groundingSufficiency,
    String errorCode,
    Disposition workflowDisposition
) {
    public ActionResultDto(boolean success, String message, Map<String, Object> data,
                           List<ActionTargetRefDto> targets, String grounding, String error) {
        this(success, message, data, targets, grounding, error, null);
    }
    public record Disposition(String operation, String state, String receipt, String invalidField) {}

    public static ActionResultDto disposition(String operation, String state, String receipt, String invalidField) {
        return new ActionResultDto("EXECUTED".equals(state), null, null, null, null, null,
            new Disposition(operation, state, receipt, invalidField));
    }

    public static ActionResultDto ok(String message, Map<String, Object> data) {
        return new ActionResultDto(true, message, data, null, null, null);
    }

    public static ActionResultDto failure(String errorCode, String message) {
        return new ActionResultDto(false, message, null, null, null, errorCode);
    }

    public static ActionResultDto failure(String errorCode, String message, Map<String, Object> data) {
        return new ActionResultDto(false, message, data, null, null, errorCode);
    }
}
