package com.ai.infrastructure.connector.rest.service;

import com.ai.infrastructure.connector.rest.api.ActionExecuteRequestDto;
import com.ai.infrastructure.connector.rest.api.TraceContextDto;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfig;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.DirectDecrypter;
import com.nimbusds.jose.crypto.DirectEncrypter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Internal runtime-to-connector channel only. No token, issuer key or raw claims reach the business endpoint. */
public final class WorkflowInvocationProof {
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final Map<String, Long> consumed = new ConcurrentHashMap<>();

    public record Claims(String nonce, String receiver, String action, String work, String operation, long revision,
                         String release, long expires, boolean lookup, String parameterHash, TraceContextDto trace) {
        @Override public String toString() { return "Claims[redacted]"; }
        public String key() {
            var auth = trace.authContext();
            return "wf_" + hash(String.join("\u0000", auth.tenantId(), auth.customerId(), auth.deploymentId(),
                auth.subjectId(), release, work, action, operation));
        }
    }

    public static Claims claims(String receiver, String action, String work, String operation, long revision, String release,
                                Instant expires, boolean lookup, String parameters, TraceContextDto trace) {
        return new Claims(UUID.randomUUID().toString(), receiver, action, work, operation, revision, release,
            expires.toEpochMilli(), lookup, hash(parameters), trace);
    }

    public static String seal(Claims claims, String key) {
        try {
            var jwe = new JWEObject(new JWEHeader(JWEAlgorithm.DIR, EncryptionMethod.A256GCM),
                new Payload(JSON.writeValueAsBytes(claims)));
            jwe.encrypt(new DirectEncrypter(channelKey(key)));
            return jwe.serialize();
        } catch (Exception invalid) {
            throw new SecurityException("WORKFLOW_INVOCATION_UNAVAILABLE");
        }
    }

    record Verified(ActionExecuteRequestDto request, long expires) {}

    Verified consume(ActionExecuteRequestDto request, RestRoutingConfig config) {
        try {
            var input = request.workflowInvocation();
            var auth = config.getConnector().getInboundAuth();
            if (request.actionId() != null || request.params() != null || request.trace() != null
                || auth.isAllowUnauthenticated() || !auth.getApiKey().isEnabled()
                || input.reference().length() > 8192) throw new SecurityException();
            var jwe = JWEObject.parse(input.reference());
            if (!JWEAlgorithm.DIR.equals(jwe.getHeader().getAlgorithm())
                || !EncryptionMethod.A256GCM.equals(jwe.getHeader().getEncryptionMethod())
                || jwe.getHeader().getCompressionAlgorithm() != null) throw new SecurityException();
            jwe.decrypt(new DirectDecrypter(channelKey(auth.getApiKey().getValue())));
            var c = JSON.readValue(jwe.getPayload().toBytes(), Claims.class);
            var route = config.getActions().get(c.action());
            var now = System.currentTimeMillis();
            if (c.expires() <= now || c.expires() > now + 60_000 || c.revision() < 1
                || c.release().isBlank() || c.work().isBlank() || !c.operation().startsWith(c.work() + ":step:")
                || !c.action().equals(input.action()) || c.lookup() != input.lookup()
                || !c.parameterHash().equals(hash(input.parameters())) || !c.key().equals(request.idempotencyKey())
                || !c.receiver().equals(route.getWorkflowReceiver()) || !c.receiver().equals(route.getUrl())
                || !fixedReceiver(c.receiver()) || !"POST".equalsIgnoreCase(route.getMethod())
                || route.getConnectionProfileRef() != null || route.getSourceProjection() != null
                || !"Idempotency-Key".equalsIgnoreCase(route.getIdempotencyHeader())) throw new SecurityException();
            var parameters = JSON.readValue(input.parameters(), new TypeReference<Map<String, Object>>() {});
            if (parameters == null || c.lookup() && !parameters.isEmpty()) throw new SecurityException();
            consumed.entrySet().removeIf(entry -> entry.getValue() <= now);
            if (consumed.size() >= 4096 || consumed.putIfAbsent(c.nonce(), c.expires()) != null) throw new SecurityException();
            return new Verified(new ActionExecuteRequestDto(c.action(), parameters, c.key(), c.trace()), c.expires());
        } catch (Exception invalid) {
            throw new SecurityException("WORKFLOW_INVOCATION_DENIED");
        }
    }

    public static boolean fixedReceiver(String target) {
        try {
            var uri = URI.create(target);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.normalize().equals(uri)
                && uri.getRawPath().matches("/[A-Za-z0-9._~/-]+");
        } catch (RuntimeException invalid) { return false; }
    }

    private static byte[] channelKey(String key) throws Exception {
        if (key == null || key.trim().length() < 32) throw new SecurityException();
        return MessageDigest.getInstance("SHA-256").digest(("loomai.workflow-invocation.v1:" + key.trim()).getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
