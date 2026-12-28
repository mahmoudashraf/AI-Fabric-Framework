package com.ai.fabric.runtime.worker;

import com.ai.fabric.runtime.auth.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Fleet maintenance authority is distinct from application drain votes and worker controls. */
@RestController
final class WorkerUpgradeController {
    private final RuntimeRequestAuthResolver auth;
    private final WorkerRuntime workers;
    private final ObjectMapper mapper;
    private final String target;

    WorkerUpgradeController(RuntimeRequestAuthResolver auth, WorkerRuntime workers, ObjectMapper mapper,
            @Value("${LOOMAI_RUNTIME_TARGET_PROFILE_ID:${PLATFORM_TARGET_PROFILE_ID:}}") String target) {
        this.auth = auth;
        this.workers = workers;
        this.mapper = mapper;
        this.target = target;
    }

    @PostMapping("/api/admin/worker-upgrade/{phase:preview|confirm}")
    Object command(HttpServletRequest request, @PathVariable("phase") String phase) throws IOException {
        var identity = auth.resolveVerifiedPrivateContext(request, "worker upgrade");
        var context = identity.getAuthContext();
        String scope = "runtime:admin:worker-upgrade:" + phase;
        auth.requireScope(identity, scope, "worker upgrade");
        byte[] body = request.getInputStream().readNBytes(4097);
        if (body.length > 4096 || context == null || context.getSubjectType() != RuntimeAuthSubjectType.SYSTEM_PROCESS
                || context.getAuthMode() != RuntimeAuthMode.PRIVATE_RUNTIME_BACKEND_MEDIATED
                || context.getCallerType() != RuntimeAuthCallerType.TRUSTED_BACKEND
                || !"platform-fleet-upgrade".equals(context.getSubjectId())
                || !List.of(scope).equals(context.getGrantedScopes())
                || context.getExpiresAt() == null || !context.getExpiresAt().isAfter(Instant.now())
                || !AdaptiveReview.digest(body).equals(context.getSessionId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "WORKER_UPGRADE_AUTHORITY_REQUIRED");

        var command = WorkerJson.input(mapper).readTree(body);
        String plan = command.path("scope").asText("");
        if (target.isBlank() || !target.equals(command.path("targetId").textValue()) || !plan.matches("[a-f0-9]{64}"))
            throw WorkerJournal.missing();
        var upgrade = workers.upgrade(context, command.path("releaseId").textValue(), command.path("workflowHash").textValue());
        if ("preview".equals(phase)) return upgrade.preview(plan);
        return upgrade.confirm(plan, command.path("operationId").textValue(), command.path("reason").textValue());
    }
}
