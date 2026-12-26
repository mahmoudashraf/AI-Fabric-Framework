package com.ai.fabric.runtime.worker;

import com.ai.fabric.runtime.auth.RuntimeRequestAuthResolver;
import com.ai.fabric.runtime.auth.RuntimeResolvedIdentity;
import com.ai.fabric.runtime.workflow.WorkflowAssistanceStatus;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/worker-runs/v1")
final class WorkerController {
    private final WorkerRuntime workers;
    private final RuntimeRequestAuthResolver auth;
    private final WorkflowAssistanceStatus readiness;
    private final ObjectMapper json;
    private final ObjectReader input;

    WorkerController(WorkerRuntime workers, RuntimeRequestAuthResolver auth, ObjectMapper mapper, WorkflowAssistanceStatus readiness) {
        this.workers = workers;
        this.auth = auth;
        this.readiness = readiness;
        json = mapper;
        input = WorkerJson.input(mapper);
    }

    private RuntimeResolvedIdentity caller(HttpServletRequest request, String permission) {
        var caller = auth.resolveVerifiedPrivateContext(request, "external review");
        auth.requireScope(caller, "worker:" + permission, "external review");
        return caller;
    }
    private byte[] read(HttpServletRequest request, int limit) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(limit + 1);
        if (bytes.length > limit) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        return bytes;
    }
    private ObjectNode parse(byte[] bytes) {
        try {
            var body = input.readTree(bytes);
            if (body instanceof ObjectNode obj) return obj;
        } catch (IOException ignored) { }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "WORKER_BODY_INVALID");
    }

    @PostMapping("/releases/{releaseId}/drain")
    Object drain(HttpServletRequest request, @PathVariable("releaseId") String releaseId) {
        return workers.beginDrain(releaseId, caller(request, "drain"));
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Object start(HttpServletRequest request, @RequestHeader("Idempotency-Key") String key) throws IOException {
        var identity = caller(request, "start");
        if (!Boolean.TRUE.equals(readiness.status().get("workerBound")))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "WORKER_NOT_READY");
        return json.convertValue(workers.start(identity, key, parse(read(request, 16384))), Map.class);
    }

    @GetMapping({"/runs/{runId}", "/runs/{runId}/result"})
    Object status(HttpServletRequest request, @PathVariable("runId") String runId) {
        var target = workers.forRun(runId, caller(request, "read"));
        return json.convertValue(target.view(runId, null), Map.class);
    }

    @GetMapping("/runs/{runId}/events")
    Object replay(HttpServletRequest request, @PathVariable("runId") String runId, @RequestParam(name = "after", defaultValue = "") String after) {
        var target = workers.forRun(runId, caller(request, "read"));
        return json.convertValue(target.view(runId, after), Map.class);
    }

    @PostMapping("/runs/{runId}/{command:input|cancel}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Object control(HttpServletRequest request, @PathVariable("runId") String runId, @PathVariable("command") String command,
                   @RequestHeader("Idempotency-Key") String key) throws IOException {
        var target = workers.forRun(runId, caller(request, command));
        return json.convertValue(target.control(runId, command, key, parse(read(request, 16384))), Map.class);
    }

    @PostMapping("/bindings/{bindingId}/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Object event(HttpServletRequest request, @PathVariable("bindingId") String bindingId) throws IOException {
        if (request.getQueryString() != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        for (String name : java.util.List.of("Key-Id", "Timestamp", "Nonce", "Signature"))
            if (java.util.Collections.list(request.getHeaders("X-LoomAI-" + name)).size() != 1)
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var target = workers.forBinding(bindingId);
        byte[] body = read(request, target.maxBytes(bindingId));
        target.authenticate(bindingId, request.getHeader("X-LoomAI-Key-Id"), request.getHeader("X-LoomAI-Timestamp"),
            request.getHeader("X-LoomAI-Nonce"), request.getHeader("X-LoomAI-Signature"), body);
        return json.convertValue(target.event(parse(body),body), Map.class);
    }
}
