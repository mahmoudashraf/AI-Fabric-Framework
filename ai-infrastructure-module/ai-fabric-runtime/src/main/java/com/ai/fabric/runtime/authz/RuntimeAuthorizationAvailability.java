package com.ai.fabric.runtime.authz;

import ai.fabric.intent.orchestration.OrchestrationResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Request-local transport diagnostics; never an authorization grant or a model decision. */
public final class RuntimeAuthorizationAvailability {
    private static final String ATTRIBUTE = RuntimeAuthorizationAvailability.class.getName();
    public enum Failure { TIMEOUT, CONNECTION_FAILED, HTTP_UNAVAILABLE, INVALID_RESPONSE, INTERRUPTED, CONFIGURATION }
    private record Finding(String resource, Failure failure) { }
    private RuntimeAuthorizationAvailability() { }

    static void unavailable(Map<String, Object> entity, Failure failure) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            attributes.getRequest().setAttribute(ATTRIBUTE,
                new Finding(String.valueOf(entity.get("resourceId")), failure));
        }
    }

    public static OrchestrationResult describeEntryFailure(HttpServletRequest request, OrchestrationResult result) {
        if (request == null || result == null || result.isSuccess()
            || !(request.getAttribute(ATTRIBUTE) instanceof Finding finding)
            || !"rag:intent".equals(finding.resource())
            || (result.getData() != null && !result.getData().isEmpty())
            || (result.getChildren() != null && !result.getChildren().isEmpty())) return result;
        // The named entry access gate runs before planning or action execution. Later tool failures retain their receipts.
        var metadata = new LinkedHashMap<String, Object>(result.getMetadata() == null ? Map.of() : result.getMetadata());
        metadata.put("authorizationCheck", Map.of("state", "UNAVAILABLE", "reason", finding.failure().name()));
        return result.toBuilder().errorCode("AUTHORIZATION_UNAVAILABLE")
            .message("I could not verify your access because the authorization service is temporarily unavailable. No actions were performed. Please try again.")
            .sanitizedPayload(Map.of()).metadata(Map.copyOf(metadata)).build();
    }
}
