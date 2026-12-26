package com.ai.fabric.product.mcp.gateway.web;

import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.ActionExecuteResponse;
import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.Progress;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/** One writer per response. Keep the first tick and coalesce the rest without queuing behind servlet I/O. */
final class McpProgressStream {
    private static final long INTERVAL = TimeUnit.MILLISECONDS.toNanos(100);
    private static final Map<String, String> UNKNOWN = Map.of("type", "error", "errorCode", "MCP_EXECUTION_OUTCOME_UNKNOWN");
    // Bound even a stalled worker by the Platform's existing total gateway budget, never by time since last tick.
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(65);
    private final ObjectWriter writer;
    private Progress first;
    private Progress latest;
    private boolean started;
    private long nextFlush;
    private Map<String, ?> terminal;

    McpProgressStream(ObjectMapper mapper) {
        writer = mapper.writer().without(SerializationFeature.INDENT_OUTPUT);
    }

    void write(HttpServletResponse response, Function<Consumer<Progress>, ActionExecuteResponse> execute) throws IOException {
        response.setContentType(MediaType.APPLICATION_NDJSON_VALUE);
        response.setHeader("Cache-Control", "no-store, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        var out = response.getOutputStream();
        Thread worker = Thread.ofVirtual().inheritInheritableThreadLocals(false).start(() -> {
            try {
                finish(Map.of("type", "result", "result", execute.apply(this::offer)));
            } catch (RuntimeException failure) {
                finish(UNKNOWN);
            }
        });
        try {
            while (true) {
                Map<String, ?> frame = next();
                out.write(writer.writeValueAsBytes(frame));
                out.write('\n');
                out.flush();
                if (!"progress".equals(frame.get("type"))) return;
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new IOException("MCP execution stream interrupted.");
        } finally {
            worker.interrupt();
        }
    }

    private synchronized void offer(Progress tick) {
        if (terminal != null) return;
        if (!started) {
            started = true;
            first = tick;
        } else {
            boolean alreadyPending = latest != null;
            latest = tick;
            if (alreadyPending) return;
        }
        notifyAll();
    }

    private synchronized void finish(Map<String, ?> result) {
        terminal = result;
        notifyAll();
    }

    private synchronized Map<String, ?> next() throws InterruptedException {
        while (first == null && terminal == null) {
            long now = System.nanoTime();
            long remaining = deadline - now;
            if (remaining <= 0) return UNKNOWN;
            if (latest != null) remaining = Math.min(remaining, nextFlush - now);
            if (remaining <= 0) break;
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        Progress tick = first != null ? first : latest;
        if (tick == null) return terminal;
        if (first != null) first = null;
        else latest = null;
        nextFlush = System.nanoTime() + INTERVAL;
        return tick.total() == null ? Map.of("type", "progress", "progress", tick.progress())
            : Map.of("type", "progress", "progress", tick.progress(), "total", tick.total());
    }
}
