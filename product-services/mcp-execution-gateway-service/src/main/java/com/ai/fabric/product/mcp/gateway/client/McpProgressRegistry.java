package com.ai.fabric.product.mcp.gateway.client;

import com.ai.fabric.product.mcp.gateway.model.McpGatewayContracts.Progress;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Owned by exactly one SDK session. A token from another session is never looked up globally. */
final class McpProgressRegistry {
    private static final Logger log = LoggerFactory.getLogger(McpProgressRegistry.class);
    private final Map<String, Call> calls = new HashMap<>();
    private long ignored;

    synchronized String register(Consumer<Progress> listener) {
        String token = UUID.randomUUID().toString();
        calls.put(token, new Call(listener));
        return token;
    }

    synchronized void remove(String token) {
        calls.remove(token);
    }

    synchronized void clear() {
        calls.clear();
        if (ignored > 0) log.debug("Ignored {} invalid or uncorrelated MCP notifications.", ignored);
    }

    synchronized void notification(Object params) {
        if (!(params instanceof Map<?, ?> fields) || !(fields.get("progressToken") instanceof String token)) {
            ignored++;
            return;
        }
        Call call = calls.get(token);
        double progress = fields.get("progress") instanceof Number value ? value.doubleValue() : Double.NaN;
        if (call == null || !Double.isFinite(progress) || progress < 0 || progress <= call.last) {
            ignored++;
            return;
        }
        double total = fields.get("total") instanceof Number number ? number.doubleValue() : Double.NaN;
        call.last = progress;
        // The listener only enqueues; never do network I/O on the SDK's notification thread.
        call.listener.accept(new Progress(progress, Double.isFinite(total) && total > 0 && total >= progress ? total : null));
    }

    private static final class Call {
        private final Consumer<Progress> listener;
        private double last = -1;

        private Call(Consumer<Progress> listener) {
            this.listener = listener;
        }
    }
}
