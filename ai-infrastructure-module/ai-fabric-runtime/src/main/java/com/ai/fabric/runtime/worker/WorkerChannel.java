package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** The published destination is the only outbound host. No URL is taken from an event. */
final class WorkerChannel {
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(
        r -> Thread.ofPlatform().daemon().name("worker-http-deadline").unstarted(r));
    private final ObjectMapper mapper;
    private final ObjectReader input;
    private final JsonNode binding;
    private final URI destination;
    private final String inbound, outbound;

    WorkerChannel(ObjectMapper mapper, JsonNode binding, String inbound, String outbound) {
        this.mapper = mapper;
        this.input = WorkerJson.input(mapper);
        this.binding = binding;
        this.inbound = inbound;
        this.outbound = outbound;
        destination = URI.create(binding.path("deliveryUrl").asText());
        if (inbound.isBlank() || outbound.isBlank() || inbound.length() < 32 || outbound.length() < 32 || inbound.equals(outbound)
            || !"https".equals(destination.getScheme()) || destination.getHost() == null || destination.getUserInfo() != null
            || destination.getRawQuery() != null || destination.getFragment() != null
            || !Set.of(-1, 443).contains(destination.getPort()) || !destination.getRawPath().endsWith("/events"))
            throw new IllegalArgumentException("WORKER_CHANNEL_CONFIGURATION_INVALID");
    }

    static String signature(String secret, String path, String time, String nonce, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
            var input = "POST\n" + path + "\n" + time + "\n" + nonce + "\n" + digest;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception invalid) { throw new IllegalStateException("WORKER_SIGNATURE_UNAVAILABLE"); }
    }

    void verify(String path, String key, String time, String nonce, String proof, byte[] body) {
        if (!binding.path("workerKeyId").asText().equals(key) || time == null || !time.matches("[0-9]{10}")
            || Math.abs(Instant.now().getEpochSecond() - Long.parseLong(time)) > 300
            || nonce == null || !nonce.matches("[a-zA-Z0-9_-]{16,128}") || proof == null
            || !MessageDigest.isEqual(signature(inbound, path, time, nonce, body).getBytes(StandardCharsets.UTF_8),
                proof.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(UNAUTHORIZED, "WORKER_SIGNATURE_INVALID");
    }

    ObjectNode authorizationRequest(JsonNode state) {
        var request = mapper.createObjectNode().put("version", 2);
        for (String field : List.of("snapshotRef", "reviewGrantRef", "bindingId", "applicationSubject"))
            request.set(field, state.required(field));
        request.set("specialistId", state.required("specialistId"));
        return request;
    }

    JsonNode authorize(JsonNode state) {
        return validateGrant(state, post(destination.resolve("authorize"), authorizationRequest(state)));
    }

    JsonNode validateGrant(JsonNode state, JsonNode grant) {
        if (!grant.path("authorized").isBoolean() || !grant.path("authorized").booleanValue()
            || !state.required("snapshotRef").equals(grant.path("snapshotRef"))
            || !state.required("reviewGrantRef").equals(grant.path("reviewGrantRef")))
            throw new ResponseStatusException(FORBIDDEN, "WORKER_REVIEW_NOT_AUTHORIZED");
        requireSameGrant(binding, state, grant);
        return grant;
    }

    static void requireSameGrant(JsonNode binding, JsonNode state, JsonNode grant) {
        // A legacy, mixed, retargeted or malformed grant cannot authorize a command or a resume.
        if (!grant.isObject() || grant.size() != 6 || !grant.path("authorized").isBoolean()
            || !grant.path("authorized").booleanValue() || !grant.path("expiresAt").isIntegralNumber()
            || !grant.path("expiresAt").canConvertToLong() || !binding.required("bindingId").equals(state.path("bindingId"))
            || !binding.required("applicationSubject").equals(state.path("applicationSubject"))
            || !state.required("specialistId").equals(grant.path("specialistId"))
            || !state.required("reviewGrantRef").equals(grant.path("reviewGrantRef"))
            || !state.required("snapshotRef").equals(grant.path("snapshotRef")))
            throw new ResponseStatusException(FORBIDDEN, "WORKER_SPECIALIST_DENIED");
        var refs = grant.path("evidenceScope");
        WorkerEvents.refs(state.has("scope") ? state.get("scope") : refs, refs);
        if (refs.isEmpty() || grant.path("expiresAt").asLong() <= Instant.now().toEpochMilli()
            || state.has("scope") && (!state.get("scope").equals(refs)
                || grant.path("expiresAt").asLong() < state.path("deadline").asLong()))
            throw new ResponseStatusException(FORBIDDEN, "WORKER_SCOPE_CHANGED");
    }

    void deliver(ObjectNode entry) {
        requireReceipt(entry, post(destination, entry));
    }

    JsonNode deliverReview(JsonNode row) {
        byte[] bytes = row.required("reviewBody").textValue().getBytes(StandardCharsets.UTF_8);
        WorkerEvents.consistent(AdaptiveReview.digest(bytes).equals(row.required("reviewDigest").textValue()));
        var grant = authorize(row);
        if (grant.required("expiresAt").longValue()!=row.required("grantExpiry").longValue()
            || System.currentTimeMillis() >= row.required("deliveryCutoff").longValue())
            throw new ResponseStatusException(FORBIDDEN,"WORKER_REVIEW_AUTHORITY_ENDED");
        return postBytes(destination,bytes);
    }

    static void requireReceipt(ObjectNode entry, JsonNode receipt) {
        if (receipt == null || !entry.required("cursor").equals(receipt.path("cursor"))
            || !Set.of("stored", "duplicate").contains(receipt.path("disposition").asText()))
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "WORKER_DELIVERY_NOT_CONFIRMED");
    }

    static boolean publicAddress(InetAddress ip) {
        if (ip.isAnyLocalAddress() || ip.isLinkLocalAddress() || ip.isSiteLocalAddress()
            || ip.isLoopbackAddress() || ip.isMulticastAddress()) return false;
        var raw = ip.getAddress();
        int a = raw[0] & 255, b = raw[1] & 255;
        if (raw.length == 16) return (a & 224) == 32 && !(a == 32 && (b == 1 || b == 2));
        return a > 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
            && !(a == 192 && (b == 0 || b == 88)) && !(a == 198 && (b == 18 || b == 19 || b == 51))
            && !(a == 203 && b == 0) && !"168.63.129.16".equals(ip.getHostAddress());
    }

    private JsonNode post(URI uri, JsonNode data) {
        try { return postBytes(uri,mapper.writeValueAsBytes(data)); }
        catch (java.io.IOException failure) { throw new ResponseStatusException(SERVICE_UNAVAILABLE,"WORKER_CHANNEL_UNAVAILABLE"); }
    }

    private JsonNode postBytes(URI uri, byte[] body) {
        var request = new HttpPost(uri);
        var timer = TIMER.schedule(request::cancel, 7, TimeUnit.SECONDS);
        try {
            String now = Long.toString(Instant.now().getEpochSecond()), nonce = UUID.randomUUID().toString();
            request.setHeader("X-LoomAI-Key-Id", binding.path("deliveryKeyId").asText());
            request.setHeader("X-LoomAI-Timestamp", now);
            request.setHeader("X-LoomAI-Nonce", nonce);
            request.setHeader("X-LoomAI-Signature", signature(outbound, uri.getRawPath(), now, nonce, body));
            request.setEntity(new ByteArrayEntity(body, ContentType.APPLICATION_JSON));
            var manager = PoolingHttpClientConnectionManagerBuilder.create()
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(3))
                    .setSocketTimeout(Timeout.ofSeconds(5)).build())
                .setDnsResolver(new DnsResolver() {
                    public InetAddress[] resolve(String host) throws UnknownHostException {
                        if (!host.equalsIgnoreCase(uri.getHost())) throw new UnknownHostException();
                        var addresses = InetAddress.getAllByName(host);
                        if (addresses.length > 8 || Arrays.stream(addresses).anyMatch(ip -> !publicAddress(ip)))
                            throw new UnknownHostException();
                        return addresses;
                    }
                    public String resolveCanonicalHostname(String host) { return host; }
                }).build();
            try (var client = HttpClients.createMinimal(manager)) {
                return client.execute(request, response -> {
                    if (response.getCode() == 403 || response.getCode() == 401)
                        throw new ResponseStatusException(FORBIDDEN, "WORKER_REVIEW_NOT_AUTHORIZED");
                    if (response.getCode() < 200 || response.getCode() >= 300) throw new java.io.IOException();
                    if (response.getEntity() == null) throw new java.io.IOException();
                    byte[] bytes = response.getEntity().getContent().readNBytes(16385);
                    if (bytes.length > 16384) throw new java.io.IOException();
                    return input.readTree(bytes);
                });
            }
        } catch (ResponseStatusException denied) { throw denied; }
        catch (Exception failure) { throw new ResponseStatusException(SERVICE_UNAVAILABLE, "WORKER_CHANNEL_UNAVAILABLE"); }
        finally { timer.cancel(false); }
    }
}
