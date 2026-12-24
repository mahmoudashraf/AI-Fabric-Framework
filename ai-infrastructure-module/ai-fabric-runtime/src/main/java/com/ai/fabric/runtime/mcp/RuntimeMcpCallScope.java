package com.ai.fabric.runtime.mcp;

import ai.fabric.intent.action.ActionAccessMode;
import ai.fabric.intent.action.ActionContext;
import ai.fabric.intent.action.ActionResult;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Trusted host only. Open around the synchronous managed workflow with try-with-resources. */
public final class RuntimeMcpCallScope implements AutoCloseable {
    public interface Interceptor {
        default void verifyActionConfig(String actionId, JsonNode mcp) { }

        /** The callback is valid at most once, on this thread, during this method only. */
        ActionResult execute(String actionId, ActionAccessMode accessMode, Map<String, Object> params,
                             ActionContext context, BiFunction<String, Map<String, Object>, ActionResult> call);

        void progress(JsonNode frame);
    }

    private static final ThreadLocal<RuntimeMcpCallScope> CURRENT = new ThreadLocal<>();
    private final Interceptor delegate;
    private boolean executing;

    private RuntimeMcpCallScope(Interceptor delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    public static RuntimeMcpCallScope open(Interceptor delegate) {
        if (current() != null) throw new IllegalStateException("A managed MCP scope is already active.");
        var scope = new RuntimeMcpCallScope(delegate);
        CURRENT.set(scope);
        return scope;
    }

    /** Convenience for a single already-authorized command with host-prepared arguments. */
    public static RuntimeMcpCallScope open(String commandId, Consumer<JsonNode> sink) {
        Objects.requireNonNull(sink);
        return open(new Interceptor() {
            private boolean used;

            @Override
            public ActionResult execute(String actionId, ActionAccessMode mode, Map<String, Object> params,
                                        ActionContext context, BiFunction<String, Map<String, Object>, ActionResult> call) {
                if (used) throw new IllegalStateException("A command scope permits only one dispatch.");
                used = true;
                return call.apply(commandId, params);
            }

            @Override public void progress(JsonNode frame) { sink.accept(frame); }
        });
    }

    static RuntimeMcpCallScope current() {
        return CURRENT.get();
    }

    void verifyActionConfig(String actionId, JsonNode mcp) {
        if (executing || current() != this) throw new IllegalStateException("Invalid managed MCP reentry.");
        executing = true;
        try {
            delegate.verifyActionConfig(actionId, mcp);
        } finally {
            executing = false;
        }
    }

    ActionResult intercept(String actionId, ActionAccessMode mode, Map<String, Object> params, ActionContext context,
                           BiFunction<String, Map<String, Object>, ActionResult> dispatch) {
        if (executing || current() != this) throw new IllegalStateException("Invalid managed MCP reentry.");
        class GuardedCall implements BiFunction<String, Map<String, Object>, ActionResult> {
            private boolean available = true;

            @Override public ActionResult apply(String key, Map<String, Object> args) {
                if (current() != RuntimeMcpCallScope.this || !available) {
                    throw new IllegalStateException("The managed MCP dispatch is no longer available.");
                }
                available = false;
                // Platform only forwards keys up to 128 characters. Never drop or mint a governed write key.
                if (key == null ? mode != ActionAccessMode.READ : key.isBlank() || key.length() > 128) {
                    throw new IllegalArgumentException("A bounded command identifier is required for managed writes.");
                }
                return dispatch.apply(key, Objects.requireNonNull(args));
            }
        }
        var call = new GuardedCall();
        executing = true;
        try {
            return Objects.requireNonNull(delegate.execute(actionId, mode, params, context, call));
        } finally {
            call.available = false;
            executing = false;
        }
    }

    void progress(JsonNode frame) {
        delegate.progress(frame);
    }

    @Override public void close() {
        if (executing || current() != this) throw new IllegalStateException("Invalid managed MCP scope closure.");
        CURRENT.remove();
    }
}
