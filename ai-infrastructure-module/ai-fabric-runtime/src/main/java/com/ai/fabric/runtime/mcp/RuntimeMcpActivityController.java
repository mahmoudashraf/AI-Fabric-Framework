package com.ai.fabric.runtime.mcp;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.Semaphore;

@RestController
@ConditionalOnProperty(name = "loomai.mcp.enabled", havingValue = "true")
public final class RuntimeMcpActivityController {
    private final RuntimeMcpActivity activity;
    private final Semaphore waitingReaders = new Semaphore(32);

    RuntimeMcpActivityController(RuntimeMcpActivity activity) {
        this.activity = activity;
    }

    @GetMapping("/api/operation-activity/v1/requests/{requestId}/events")
    public ResponseEntity<RuntimeMcpActivity.Snapshot> events(
        @PathVariable("requestId") String requestId,
        @RequestParam(name = "after", defaultValue = "0") long after,
        @RequestParam(name = "waitMs", defaultValue = "0") long waitMs,
        HttpServletRequest request) throws InterruptedException {
        if (after < 0 || waitMs < 0 || waitMs > 10_000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (waitMs > 0 && !waitingReaders.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        try {
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(activity.read(request, requestId, after, waitMs));
        } finally {
            if (waitMs > 0) waitingReaders.release();
        }
    }
}
