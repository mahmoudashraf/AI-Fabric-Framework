package com.ai.fabric.platform.backend.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.CONFLICT;

/** An operator preview never changes the active app or carries over a restart. */
@Component
@ConditionalOnProperty(name="platform.recovery.authoring-enabled", havingValue="true")
class AuthoringPreviewRoute {
    private record Preview(String session, String release, String workflow, Instant until) {}
    private volatile Preview preview;

    synchronized void select(AuthoringSessionEntity session, String actor, String release, String workflow, Instant now) {
        if (session == null || !actor.equals(session.actorId) || !"DEPLOYMENT_DRAFT".equals(session.resourceKind)
            || !"BEHAVIOUR".equals(session.task) || !"IDLE".equals(session.status) || session.activeTurnId != null
            || !session.expiresAt.isAfter(now) || session.id == null || !session.id.startsWith("cas-")
            || preview != null && preview.until().isAfter(now) && !preview.session().equals(session.id)) {
            throw new ResponseStatusException(CONFLICT,"AUTHORING_PREVIEW_REQUIRES_IDLE_OPERATOR_SESSION");
        }
        preview = new Preview(session.id, release, workflow, now.plusSeconds(900));
    }

    URI destination(AuthoringBrainBindingService.Binding binding, String session, String suffix,
                    JsonNode body, Instant now) {
        Preview current = preview;
        if (current == null || !current.session().equals(session)) return URI.create(binding.runtimeUrl());
        if (!current.until().isAfter(now) || !current.release().equals(binding.releaseId())
            || !current.workflow().equals(binding.bundleHash())
            || !AuthoringRecovery.BRAIN.equals(binding.deploymentId())
            || "/messages".equals(suffix) && (body == null || !body.at("/configurationWork/previewOnly").isBoolean()
                || !body.at("/configurationWork/previewOnly").booleanValue()
                || !session.equals(body.at("/configurationWork/sessionId").asText()))) {
            throw new ResponseStatusException(CONFLICT, "AUTHORING_PREVIEW_NO_DRAFT_WRITES");
        }
        return URI.create("http://127.0.0.1:18097");
    }
}
