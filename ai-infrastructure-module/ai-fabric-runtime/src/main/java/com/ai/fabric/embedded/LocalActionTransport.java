package com.ai.fabric.embedded;

import ai.fabric.http.OutboundHttpExecutionRequest;
import ai.fabric.http.OutboundHttpExecutionResponse;
import ai.fabric.http.OutboundHttpExecutor;
import com.ai.infrastructure.connector.rest.api.ActionExecuteRequestDto;
import com.ai.infrastructure.connector.rest.api.ActionResultDto;
import com.ai.infrastructure.connector.rest.controller.RestConnectorErrorHandler;
import com.ai.infrastructure.connector.rest.security.ApiKeyAuthFilter;
import com.ai.infrastructure.connector.rest.service.ProviderCallException;
import com.ai.infrastructure.connector.rest.service.RestActionExecutionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.http.HttpMethod;

/** Only injected into AI Fabric's connector executor. Never a general outbound HTTP bean. */
public final class LocalActionTransport implements AutoCloseable {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final EmbeddedConnectorHost host;
    private final ApiKeyAuthFilter auth;
    private final RestActionExecutionService actions;
    private final ObjectMapper mapper;
    private final RestConnectorErrorHandler errors;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS,
        new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("embedded-action-", 0).factory());

    public LocalActionTransport(EmbeddedConnectorHost host) {
        this.host = host;
        this.auth = host.component(ApiKeyAuthFilter.class);
        this.actions = host.component(RestActionExecutionService.class);
        this.mapper = host.component(ObjectMapper.class);
        this.errors = host.component(RestConnectorErrorHandler.class);
    }

    public OutboundHttpExecutionResponse execute(OutboundHttpExecutionRequest request, OutboundHttpExecutor remote) {
        if (!(EmbeddedConnectorHost.ORIGIN + "/actions/execute").equals(request.url())) {
            // AI Fabric also sends direct MCP requests through this executor.
            if (!host.isGateway(request.url())) {
                return error(403, "ACCESS_DENIED");
            }
            return remote.execute(request);
        }
        if (!host.running() || workers.isShutdown()) return error(503, "SERVICE_UNAVAILABLE");
        if (request.method() != HttpMethod.POST || auth.invocationRejection(header -> request.headers().entrySet()
            .stream().filter(e -> header.equalsIgnoreCase(e.getKey())).map(Map.Entry::getValue)
            .findFirst().orElse(null)) != null) {
            return error(401, "UNAUTHORIZED");
        }
        if (request.body() == null || request.body().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return error(413, "INVALID_REQUEST");
        }
        Duration deadline = request.readTimeout() == null ? Duration.ofSeconds(15) : request.readTimeout();
        if (deadline.isZero() || deadline.isNegative() || Thread.currentThread().isInterrupted()) {
            return error(200, "CANCELLED");
        }
        Future<OutboundHttpExecutionResponse> work;
        try {
            work = workers.submit(() -> invoke(request.body()));
        } catch (RejectedExecutionException full) {
            return error(503, "SERVICE_UNAVAILABLE");
        }
        try {
            return work.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            work.cancel(true);
            Thread.currentThread().interrupt();
            return error(200, "CANCELLED");
        } catch (TimeoutException timeout) {
            work.cancel(true);
            // Do not tell the framework that an uncertain write is safe to retry.
            return error(200, "OUTCOME_UNKNOWN");
        } catch (ExecutionException failed) {
            return error(200, "OUTCOME_UNKNOWN");
        }
    }

    private OutboundHttpExecutionResponse invoke(String body) {
        try {
            return response(200, actions.execute(mapper.readValue(body, ActionExecuteRequestDto.class)));
        } catch (ProviderCallException failure) {
            var value = errors.handleProviderCall(failure);
            return response(value.getStatusCode().value(), value.getBody());
        } catch (IllegalArgumentException failure) {
            return response(200, errors.handleBadRequest(failure));
        } catch (IllegalStateException failure) {
            return response(200, errors.handleInvalidState(failure));
        } catch (java.io.IOException malformed) {
            return error(400, "INVALID_REQUEST");
        } catch (Exception failure) {
            return error(200, "OUTCOME_UNKNOWN");
        }
    }

    private OutboundHttpExecutionResponse error(int status, String code) {
        return response(status, ActionResultDto.failure(code, "Connector invocation failed: " + code));
    }

    private OutboundHttpExecutionResponse response(int status, ActionResultDto result) {
        try {
            byte[] bytes = mapper.writeValueAsBytes(result);
            if (bytes.length > MAX_BYTES) return error(200, "RESPONSE_TOO_LARGE");
            return new OutboundHttpExecutionResponse(status, new String(bytes, StandardCharsets.UTF_8),
                Map.of("Content-Type", List.of("application/json")));
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Could not serialize connector result");
        }
    }

    @Override
    public void close() {
        workers.shutdownNow();
    }
}
