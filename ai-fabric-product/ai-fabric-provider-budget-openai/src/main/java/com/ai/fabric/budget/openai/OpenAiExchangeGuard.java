package com.ai.fabric.budget.openai;

import com.ai.fabric.budget.BudgetException;
import com.ai.fabric.budget.ProviderBudgetLedger;
import com.ai.fabric.budget.ProviderBudgetLedger.Usage;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;

import static com.ai.fabric.budget.openai.OpenAiBudgetException.Code.*;
import static com.ai.fabric.budget.openai.ReviewedOpenAiRateCard.*;
import static com.ai.fabric.budget.openai.OpenAiBudgetTransportException.FailureStage.*;

/** Installed as a network interceptor: every exchange gets a new reservation, even follow-ups. */
final class OpenAiExchangeGuard implements Interceptor {
    private static final Logger LOG = LoggerFactory.getLogger(OpenAiExchangeGuard.class);
    static final String BASE_URL = "https://api.openai.com/v1";
    static final int MAX_BODY_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ERROR_METADATA_BYTES = 8192;
    private static final Set<String> CHAT_FIELDS = Set.of("model", "messages", "max_tokens", "max_completion_tokens",
        "n", "stream", "frequency_penalty", "presence_penalty", "logit_bias", "logprobs", "top_logprobs",
        "response_format", "seed", "stop", "temperature", "top_p", "user", "parallel_tool_calls", "store",
        "metadata", "service_tier", "prompt_cache_key", "tools", "tool_choice", "modalities", "reasoning_effort");
    private static final Set<String> MINI_UNREVIEWED_OPTIONS = Set.of("temperature", "top_p", "logprobs", "top_logprobs",
        "frequency_penalty", "presence_penalty", "logit_bias", "seed", "stop");
    private static final Set<String> EMBEDDING_FIELDS = Set.of("model", "input", "dimensions", "encoding_format", "user");
    private static final Set<String> FINISH_REASONS = Set.of("stop", "length", "tool_calls", "content_filter", "function_call");
    private final ObjectMapper json = new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final ProviderBudgetLedger ledger;
    private final OpenAiBudgetScopeResolver scopes;
    private final HttpUrl origin;
    private final OpenAiMeteringStops meteringStops;
    private final GuardedReasoningEffort reasoningEffort;

    OpenAiExchangeGuard(ProviderBudgetLedger ledger, OpenAiBudgetScopeResolver scopes) {
        this(ledger, scopes, HttpUrl.get(BASE_URL), new OpenAiMeteringStops(ledger));
    }

    // Package-private loopback fixture construction; the public resolver never accepts a transport or endpoint.
    OpenAiExchangeGuard(ProviderBudgetLedger ledger, OpenAiBudgetScopeResolver scopes, HttpUrl origin) {
        this(ledger, scopes, origin, new OpenAiMeteringStops(ledger));
    }

    OpenAiExchangeGuard(ProviderBudgetLedger ledger, OpenAiBudgetScopeResolver scopes, HttpUrl origin,
        OpenAiMeteringStops meteringStops) {
        this(ledger, scopes, origin, meteringStops, GuardedReasoningEffort.NONE);
    }

    OpenAiExchangeGuard(ProviderBudgetLedger ledger, OpenAiBudgetScopeResolver scopes, HttpUrl origin,
        OpenAiMeteringStops meteringStops, GuardedReasoningEffort reasoningEffort) {
        this.ledger = java.util.Objects.requireNonNull(ledger);
        this.scopes = java.util.Objects.requireNonNull(scopes);
        this.origin = origin;
        this.meteringStops = java.util.Objects.requireNonNull(meteringStops);
        this.reasoningEffort = java.util.Objects.requireNonNull(reasoningEffort);
    }

    @Override public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        Plan plan;
        OpenAiBudgetScopeResolver.Binding binding = null;
        UUID attemptId = UUID.randomUUID();
        try {
            var prepared = prepare(request);
            plan = prepared.plan();
            request = prepared.request();
            binding = binding(request, plan);
            meteringStops.requireUnbreached(binding);
            var invocation = request.tag(OpenAiBudgetInvocation.class);
            ProviderBudgetLedger.ReservationReceipt receipt;
            if (invocation != null && invocation.trackedTurn() != null) {
                receipt = ledger.reserveTrackedAttempt(binding.approvalId(), binding.scope(), invocation.trackedTurn(), attemptId, plan.upperBound());
            } else if (invocation != null && invocation.taskIngressId() != null) {
                receipt = ledger.reserveTaskAttempt(binding.approvalId(), binding.scope(), invocation.taskIngressId(), attemptId, plan.upperBound());
            } else {
                receipt = ledger.reserveAttempt(binding.approvalId(), binding.scope(), attemptId, plan.upperBound());
            }
            if (receipt == null || !receipt.newlyReserved()) throw new OpenAiBudgetException(ATTEMPT_REPLAY);
        } catch (RuntimeException denied) {
            OpenAiBudgetTransportException failure = binding != null && meteringStops.contains(binding)
                ? meteringFailure(attemptId, denied) : sanitized(attemptId, denied);
            observe(request, failure);
            throw failure;
        }

        Response response = null;
        var diagnostic = new ExchangeDiagnostic(plan);
        String requestEvidence = pricingEvidence(binding, plan, "native-json-usage:" + attemptId);
        try {
            request = request.newBuilder().header("X-Client-Request-Id", attemptId.toString()).build();
            response = chain.proceed(request);
            requestEvidence = pricingEvidence(binding, plan, evidenceReference(response, attemptId));
            diagnostic.status = response.code();
            diagnostic.requestId = providerRequestId(response);
            if (!response.isSuccessful()) {
                diagnostic.stage = HTTP_NON_SUCCESS;
                errorMetadata(response, diagnostic);
                throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
            }
            diagnostic.stage = BODY_MISSING;
            if (response.body() == null) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
            diagnostic.stage = ENCODING;
            if (response.header("Content-Encoding") != null && !"identity".equalsIgnoreCase(response.header("Content-Encoding")))
                throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
            diagnostic.stage = CONTENT_TYPE;
            if (!jsonContent(response)) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
            diagnostic.stage = BODY_READ;
            byte[] bytes = response.body().byteStream().readNBytes(MAX_BODY_BYTES + 1);
            diagnostic.stage = BODY_TOO_LARGE;
            if (bytes.length > MAX_BODY_BYTES) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
            diagnostic.stage = JSON;
            JsonNode nativeResponse = json.readTree(bytes);
            diagnostic.nativeMetadata(nativeResponse);
            Usage actual = actual(plan, nativeResponse, diagnostic);
            String providerRequestId = providerRequestId(response);
            Response result = response.newBuilder().body(ResponseBody.create(bytes, response.body().contentType())).build();
            response.close();
            response = null;
            // Successful settlement is performed once, from the native body, before the SDK sees it.
            diagnostic.stage = SETTLEMENT;
            ledger.settle(binding.approvalId(), binding.scope(), attemptId, actual, requestEvidence);
            observeCompletion(request, plan, nativeResponse, actual, attemptId, providerRequestId);
            return result;
        } catch (Exception unknown) {
            if (response != null) {
                try { response.close(); } catch (RuntimeException ignored) { /* Preserve the original unknown outcome. */ }
            }
            boolean breach = unknown instanceof OpenAiBudgetException failure && failure.code() == METERING_BOUND_BREACH;
            RuntimeException stopFailure = null;
            if (breach) {
                try { meteringStops.stop(binding); }
                catch (RuntimeException unavailable) { stopFailure = unavailable; }
            }
            try {
                ledger.markAmbiguous(binding.approvalId(), binding.scope(), attemptId,
                    (breach ? "METERING_BOUND_BREACH:" : "NATIVE_EXCHANGE_UNVERIFIED:") + requestEvidence);
            } catch (RuntimeException unavailable) {
                // RESERVED already holds the complete bound if the ambiguity update cannot commit.
            }
            var metadata = diagnostic.snapshot(unknown);
            var failure = breach ? meteringFailure(attemptId, stopFailure, metadata)
                : new OpenAiBudgetTransportException(attemptId, null, ATTEMPT_AMBIGUOUS, metadata);
            logFailure(failure);
            observe(request, failure);
            throw failure;
        }
    }

    private static boolean jsonContent(Response response) {
        return response.body() != null && "application/json".equals(response.body().contentType() == null ? null
            : response.body().contentType().type() + "/" + response.body().contentType().subtype());
    }

    private void errorMetadata(Response response, ExchangeDiagnostic diagnostic) {
        if (!jsonContent(response) || response.header("Content-Encoding") != null
            && !"identity".equalsIgnoreCase(response.header("Content-Encoding"))) return;
        try {
            byte[] bytes = response.body().byteStream().readNBytes(MAX_ERROR_METADATA_BYTES + 1);
            if (bytes.length <= MAX_ERROR_METADATA_BYTES) diagnostic.nativeMetadata(json.readTree(bytes));
        } catch (Exception unavailable) {
            // A diagnostic body-read/parse failure cannot replace the known HTTP rejection.
        }
    }

    private static void logFailure(OpenAiBudgetTransportException failure) {
        try {
            LOG.warn("GUARDED_OPENAI_EXCHANGE_FAILURE attemptId={} guardCode={} metadata={}", failure.attemptId(),
                failure.guardCode().orElse(null), failure.failureMetadata().orElse(null));
        } catch (RuntimeException unavailable) {
            // Logging is optional and cannot change the reserved/ambiguous financial outcome.
        }
    }

    private static final class ExchangeDiagnostic {
        private final Plan plan;
        private OpenAiBudgetTransportException.FailureStage stage = TRANSPORT;
        private Integer status;
        private String requestId;
        private String responseModel;
        private String tier;
        private String errorType;
        private String errorCode;
        private String errorParam;

        ExchangeDiagnostic(Plan plan) { this.plan = plan; }

        void nativeMetadata(JsonNode response) {
            if (response == null || !response.isObject()) return;
            responseModel = response.path("model").textValue();
            tier = response.path("service_tier").textValue();
            JsonNode error = response.path("error");
            errorType = error.path("type").textValue();
            errorCode = error.path("code").textValue();
            errorParam = error.path("param").textValue();
        }

        OpenAiBudgetTransportException.FailureMetadata snapshot(Exception failure) {
            var type = failure instanceof java.net.SocketTimeoutException ? OpenAiBudgetTransportException.FailureType.SOCKET_TIMEOUT
                : failure instanceof java.io.InterruptedIOException ? OpenAiBudgetTransportException.FailureType.INTERRUPTED_IO
                : failure instanceof java.net.ConnectException ? OpenAiBudgetTransportException.FailureType.CONNECT
                : failure instanceof javax.net.ssl.SSLException ? OpenAiBudgetTransportException.FailureType.TLS
                : failure instanceof com.fasterxml.jackson.core.JsonProcessingException ? OpenAiBudgetTransportException.FailureType.JSON
                : failure instanceof IOException ? OpenAiBudgetTransportException.FailureType.IO
                : failure instanceof OpenAiBudgetException ? OpenAiBudgetTransportException.FailureType.GUARD
                : failure instanceof BudgetException ? OpenAiBudgetTransportException.FailureType.BUDGET
                : OpenAiBudgetTransportException.FailureType.OTHER;
            return new OpenAiBudgetTransportException.FailureMetadata(stage, status, requestId, plan.model(),
                plan.chat() ? plan.outputCap() : null, responseModel, tier, errorType, errorCode, null, errorParam, type);
        }
    }

    private static void observe(Request request, OpenAiBudgetTransportException failure) {
        OpenAiBudgetInvocation invocation = request.tag(OpenAiBudgetInvocation.class);
        if (invocation != null) invocation.denied(failure);
    }

    private static void observeCompletion(Request request, Plan plan, JsonNode response, Usage usage,
        UUID attemptId, String providerRequestId) {
        OpenAiBudgetInvocation invocation = request.tag(OpenAiBudgetInvocation.class);
        if (invocation == null) return;
        try {
            JsonNode choices = response.path("choices");
            JsonNode choice = plan.chat() && choices.isArray() && choices.size() == 1 ? choices.get(0) : null;
            JsonNode content = choice == null ? null : choice.path("message").get("content");
            Integer length = null;
            Boolean empty = null;
            if (content != null && content.isNull()) {
                length = 0;
                empty = true;
            } else if (content != null && content.isTextual()) {
                length = content.textValue().length();
                empty = content.textValue().isBlank();
            }
            String finish = choice == null ? null : choice.path("finish_reason").textValue();
            if (finish == null || !FINISH_REASONS.contains(finish)) finish = null;
            Long reasoning = plan.chat() ? optionalTokens(response.path("usage").path("completion_tokens_details").get("reasoning_tokens")) : null;
            if (reasoning != null && reasoning > usage.outputTokens()) reasoning = null;
            invocation.completed(new OpenAiBudgetInvocation.Completion(invocation.operationId(), attemptId, providerRequestId,
                plan.chat() ? OpenAiBudgetInvocation.Operation.CHAT_COMPLETION : OpenAiBudgetInvocation.Operation.EMBEDDING,
                plan.model(), response.path("model").textValue(), plan.chat() ? plan.outputCap() : null, finish,
                usage.inputTokens(), plan.chat() ? usage.outputTokens() : null, reasoning, length, empty));
        } catch (RuntimeException unavailable) {
            // Metadata extraction is non-authoritative; never change the already-settled exchange.
        }
    }

    private static Long optionalTokens(JsonNode node) {
        return node != null && node.isIntegralNumber() && node.canConvertToLong() && node.longValue() >= 0 ? node.longValue() : null;
    }

    private static String providerRequestId(Response response) {
        var values = response.headers("x-request-id");
        // Only the provider's identifier shape may cross the diagnostic boundary, never arbitrary header prose.
        return values.size() == 1 && values.getFirst().length() <= 128 && values.getFirst().matches("req_[A-Za-z0-9_-]+")
            ? values.getFirst() : null;
    }

    private static String evidenceReference(Response response, UUID attemptId) {
        var values = response.headers("x-request-id");
        if (values.size() == 1 && values.getFirst().length() <= 128 && values.getFirst().matches("[A-Za-z0-9._:-]+")) {
            return "openai-request:" + values.getFirst() + ":client-attempt:" + attemptId;
        }
        return "native-json-usage:" + attemptId;
    }

    private record Prepared(Request request, Plan plan) {}

    Plan plan(Request request) throws IOException { return prepare(request).plan(); }

    private Prepared prepare(Request request) throws IOException {
        HttpUrl url = request.url();
        if (!"POST".equals(request.method()) || !url.scheme().equals(origin.scheme()) || !url.host().equals(origin.host())
            || url.port() != origin.port() || !url.username().isEmpty() || !url.password().isEmpty()
            || url.query() != null || url.fragment() != null || request.body() == null) throw unsupported();
        Buffer buffer = new Buffer();
        request.body().writeTo(buffer);
        if (buffer.size() > MAX_BODY_BYTES) throw unsupported();
        byte[] requestBytes = buffer.readByteArray();
        JsonNode body;
        try { body = json.readTree(requestBytes); }
        catch (Exception invalid) { throw unsupported(); }
        if (body == null || !body.isObject()) throw unsupported();
        String prefix = origin.encodedPath().replaceAll("/$", "");
        var invocation = request.tag(OpenAiBudgetInvocation.class);
        boolean tracking = invocation != null && invocation.trackedTurn() != null;
        if ((prefix + "/chat/completions").equals(url.encodedPath())) {
            var plan = chatPlan(body, requestBytes.length);
            // Other reviewed models retain their independently validated output contract.
            if (!tracking || !isGpt54Mini(plan.model())) return new Prepared(request, plan);
            // Only change validated JSON. The model context remains the hard metering boundary.
            ((com.fasterxml.jackson.databind.node.ObjectNode) body).remove("max_completion_tokens");
            byte[] bytes = json.writeValueAsBytes(body);
            var wire = request.newBuilder().post(RequestBody.create(bytes, request.body().contentType()))
                .header("Content-Length", Integer.toString(bytes.length)).build();
            long output = chatContextTokens(plan.model());
            return new Prepared(wire, new Plan(true, plan.model(), output, chat(plan.model(), chatInputBound(plan.model()), output)));
        }
        if ((prefix + "/embeddings").equals(url.encodedPath())) return new Prepared(request, embeddingPlan(body));
        throw unsupported();
    }

    private Plan chatPlan(JsonNode body, int requestBytes) {
        fields(body, CHAT_FIELDS);
        String model = body.path("model").asText();
        if (!isReviewedChatModel(model) || (body.has("stream") && !body.get("stream").isBoolean())
            || body.path("stream").asBoolean() || (body.has("n") && integer(body.get("n")) != 1)
            || !"default".equals(body.path("service_tier").asText())) throw unsupported();
        boolean astra = ASTRA_MODEL.equals(model);
        if (astra && body.has("n")) throw unsupported();
        if (isGpt54Mini(model) || astra) {
            if (astra && reasoningEffort == GuardedReasoningEffort.NONE) throw unsupported();
            if (!reasoningEffort.wireValue().equals(body.path("reasoning_effort").asText())
                || MINI_UNREVIEWED_OPTIONS.stream().anyMatch(body::has)) throw unsupported();
        } else if (body.has("reasoning_effort")) throw unsupported();
        if (body.has("modalities") && (!body.get("modalities").isArray() || body.get("modalities").size() != 1
            || !"text".equals(body.get("modalities").get(0).asText()))) throw unsupported();
        if (body.has("max_tokens") || !body.has("max_completion_tokens"))
            throw new OpenAiBudgetException(UNSUPPORTED_OUTPUT_LIMIT_MODE);
        long output = integer(body.get("max_completion_tokens"));
        if (output < 1 || output > CHAT_MAX_OUTPUT_TOKENS) throw unsupported();
        var messages = body.path("messages");
        if (!messages.isArray() || messages.isEmpty()) throw unsupported();
        // Funding boundary: byte-fallback text tokens cannot exceed UTF-8 bytes. Reserve
        // another 32K tokens for framing; native tools/server-side context are excluded.
        if (astra && (requestBytes > ASTRA_REQUEST_BYTES || messages.size() > ASTRA_MAX_MESSAGES
            || Math.addExact(requestBytes, ASTRA_FRAMING_TOKENS) > ASTRA_INPUT_TOKENS))
            throw new OpenAiBudgetException(SHORT_CONTEXT_INPUT_BOUND_EXCEEDED);
        if (astra && (body.has("tools") || body.has("tool_choice") || body.has("parallel_tool_calls"))) throw unsupported();
        for (JsonNode message : messages) {
            if (!message.isObject()) throw unsupported();
            fields(message, Set.of("role", "content", "name", "tool_calls", "tool_call_id", "refusal"));
            if (!Set.of("system", "developer", "user", "assistant", "tool").contains(message.path("role").asText())) throw unsupported();
            if (astra && ("tool".equals(message.path("role").asText()) || message.has("tool_calls")
                || message.has("tool_call_id") || message.has("refusal"))) throw unsupported();
            JsonNode content = message.get("content");
            if (content != null && !content.isNull() && !content.isTextual()) {
                if (!content.isArray()) throw unsupported();
                for (JsonNode part : content) {
                    fields(part, Set.of("type", "text"));
                    if (!"text".equals(part.path("type").asText()) || !part.path("text").isTextual()) throw unsupported();
                }
            }
            if (message.has("tool_calls")) functionTools(message.get("tool_calls"));
        }
        if (body.has("tools")) functionTools(body.get("tools"));
        // The ledger has component-wise bounds; this deliberately overholds the shared context envelope.
        return new Plan(true, model, output, chat(model, chatInputBound(model), output));
    }

    private Plan embeddingPlan(JsonNode body) {
        fields(body, EMBEDDING_FIELDS);
        if (!EMBEDDING_MODEL.equals(body.path("model").asText())) throw unsupported();
        JsonNode input = body.path("input");
        long bound;
        if (input.isTextual() && !input.textValue().isEmpty()) bound = EMBEDDING_INPUT_TOKENS;
        else if (input.isArray() && !input.isEmpty()) {
            if (input.get(0).isIntegralNumber()) bound = tokenArray(input);
            else if (input.get(0).isArray()) {
                if (input.size() > 2048) throw unsupported();
                long total = 0;
                for (JsonNode item : input) total = Math.addExact(total, tokenArray(item));
                if (total > EMBEDDING_REQUEST_TOKENS) throw unsupported();
                bound = total;
            } else {
                if (input.size() > 2048) throw unsupported();
                for (JsonNode item : input) if (!item.isTextual() || item.textValue().isEmpty()) throw unsupported();
                bound = Math.min(Math.multiplyExact(input.size(), EMBEDDING_INPUT_TOKENS), EMBEDDING_REQUEST_TOKENS);
            }
        } else throw unsupported();
        return new Plan(false, EMBEDDING_MODEL, 0, embedding(bound));
    }

    private static long tokenArray(JsonNode input) {
        if (!input.isArray() || input.isEmpty() || input.size() > EMBEDDING_INPUT_TOKENS) throw unsupported();
        for (JsonNode token : input) if (integer(token) > Integer.MAX_VALUE) throw unsupported();
        return input.size();
    }

    private OpenAiBudgetScopeResolver.Binding binding(Request request, Plan plan) {
        var headers = request.headers("Authorization");
        if (headers.size() != 1 || !headers.getFirst().startsWith("Bearer ")) throw new OpenAiBudgetException(CREDENTIAL_SCOPE_MISMATCH);
        String identity = credentialIdentity(headers.getFirst().substring(7));
        var invocation = request.tag(OpenAiBudgetInvocation.class);
        var binding = invocation != null && invocation.trackedTurn() != null
            ? scopes.requireTrackedBinding(identity, plan.model(), invocation.trackedTurn())
            : scopes.requireBinding(identity, plan.model());
        if (binding == null || !identity.equals(binding.scope().credentialIdentity())) throw new OpenAiBudgetException(CREDENTIAL_SCOPE_MISMATCH);
        if (!supportsModel(binding.scope().rateCardReference(), plan.model())
            && !(ASTRA_MODEL.equals(plan.model()) && ASTRA_REFERENCE.equals(binding.additionalRateCardReference())))
            throw new OpenAiBudgetException(RATE_CARD_MISMATCH);
        return binding;
    }

    private Usage actual(Plan plan, JsonNode response, ExchangeDiagnostic diagnostic) {
        diagnostic.stage = RESPONSE_OBJECT;
        if (response == null || !response.isObject()) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
        diagnostic.stage = PROVIDER_ERROR;
        if (response.has("error")) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
        diagnostic.stage = RESPONSE_MODEL;
        String model = response.path("model").asText();
        if (plan.chat() ? !matchesChatResponse(plan.model(), model) : !EMBEDDING_MODEL.equals(model))
            throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
        var usage = response.path("usage");
        diagnostic.stage = USAGE_OBJECT;
        if (!usage.isObject()) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
        diagnostic.stage = USAGE_INPUT_TOKENS;
        long input = integer(usage.get("prompt_tokens"));
        diagnostic.stage = USAGE_OUTPUT_TOKENS;
        long output = plan.chat() ? integer(usage.get("completion_tokens")) : 0;
        diagnostic.stage = USAGE_TOTAL_TOKENS;
        long total = integer(usage.get("total_tokens"));
        diagnostic.stage = USAGE_SUM;
        if (Math.addExact(input, output) != total) throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
        diagnostic.stage = USAGE_BOUND;
        if (input > plan.upperBound().inputTokens() || output > plan.outputCap()
            || (plan.chat() && total > chatContextTokens(plan.model())))
            throw new OpenAiBudgetException(METERING_BOUND_BREACH);
        diagnostic.stage = SERVICE_TIER;
        if (response.has("service_tier") && (!response.get("service_tier").isTextual()
            || !"default".equals(response.get("service_tier").textValue())))
            throw new OpenAiBudgetException(ATTEMPT_AMBIGUOUS);
        return plan.chat() ? chat(plan.model(), input, output) : embedding(input);
    }

    private static void functionTools(JsonNode tools) {
        if (!tools.isArray()) throw unsupported();
        for (JsonNode tool : tools) {
            if (!tool.isObject() || !"function".equals(tool.path("type").asText()) || !tool.path("function").isObject()) throw unsupported();
        }
    }

    private static String pricingEvidence(OpenAiBudgetScopeResolver.Binding binding, Plan plan, String evidence) {
        return ASTRA_MODEL.equals(plan.model()) ? "pricing:" + ASTRA_REFERENCE + ":amendment:"
            + binding.pricingAmendmentId() + ":" + evidence : evidence;
    }

    private static void fields(JsonNode body, Set<String> allowed) {
        if (!body.isObject()) throw unsupported();
        body.fieldNames().forEachRemaining(field -> { if (!allowed.contains(field)) throw unsupported(); });
    }

    private static long integer(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) throw unsupported();
        return node.longValue();
    }

    private static OpenAiBudgetException unsupported() { return new OpenAiBudgetException(UNSUPPORTED_REQUEST); }

    private static OpenAiBudgetTransportException sanitized(UUID attemptId, RuntimeException error) {
        if (error instanceof BudgetException budget) return new OpenAiBudgetTransportException(attemptId, budget.code(), null);
        return new OpenAiBudgetTransportException(attemptId, null,
            error instanceof OpenAiBudgetException guard ? guard.code() : UNSUPPORTED_CONFIGURATION);
    }

    private static OpenAiBudgetTransportException meteringFailure(UUID attemptId, RuntimeException stopFailure) {
        return meteringFailure(attemptId, stopFailure, null);
    }

    private static OpenAiBudgetTransportException meteringFailure(UUID attemptId, RuntimeException stopFailure,
        OpenAiBudgetTransportException.FailureMetadata metadata) {
        BudgetException.Code code = stopFailure == null ? null : stopFailure instanceof BudgetException budget
            ? budget.code() : BudgetException.Code.STORAGE_UNAVAILABLE;
        return new OpenAiBudgetTransportException(attemptId, code, METERING_BOUND_BREACH, metadata);
    }

    record Plan(boolean chat, String model, long outputCap, Usage upperBound) { }
}
