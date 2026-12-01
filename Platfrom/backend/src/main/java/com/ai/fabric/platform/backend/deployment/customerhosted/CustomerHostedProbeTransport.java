package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.fasterxml.jackson.databind.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.hc.client5.http.*;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.client5.http.config.*;
import org.apache.hc.client5.http.impl.classic.*;
import org.apache.hc.client5.http.impl.io.*;
import org.apache.hc.client5.http.ssl.*;
import org.apache.hc.core5.http.*;
import org.apache.hc.core5.http.config.*;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

/** Exact-origin probes and document operations. DNS is pinned; credentials never follow redirects. */
@Component
public class CustomerHostedProbeTransport {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final ExecutorService DNS = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(16), r -> { var t = new Thread(r, "customer-hosted-dns"); t.setDaemon(true); return t; },
        new ThreadPoolExecutor.AbortPolicy());
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(r -> {
        var t = new Thread(r, "customer-hosted-probe-deadline"); t.setDaemon(true); return t;
    });
    private final CustomerHostedEndpointPolicy policy;
    private final ObjectMapper mapper;
    public CustomerHostedProbeTransport(CustomerHostedEndpointPolicy policy, ObjectMapper mapper) {
        this.policy = policy; this.mapper = mapper;
    }
    public JsonNode get(String baseUrl, String path, Map<String, String> headers) {
        var response = request(baseUrl, path, headers);
        if (response.status() != 200) throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_PROBE_HTTP_REJECTED");
        try {
            JsonNode json = mapper.readTree(response.body());
            if (json == null || !json.isObject()) throw new IllegalArgumentException();
            return json;
        } catch (Exception invalid) { throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_RUNTIME_RESPONSE_INVALID"); }
    }
    public boolean rejectsForeignIdentity(String baseUrl, Map<String, String> headers) {
        int status = request(baseUrl, "/api/chat/me/auth-context", headers).status();
        return status == 401 || status == 403;
    }
    private ProbeResponse request(String baseUrl, String path, Map<String, String> headers) {
        if (!Set.of("/actuator/health/readiness", "/api/admin/overview", "/api/chat/me/auth-context").contains(path))
            throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_PROBE_PATH_INVALID");
        return request(baseUrl, "GET", path, headers, null, 5);
    }

    public JsonResponse documents(String baseUrl, String method, String path, Map<String,String> headers,
                                  JsonNode body, String idempotencyKey) {
        requireDocumentPath(method, path);
        try {
            byte[] bytes = body == null ? null : mapper.writeValueAsBytes(body);
            if (bytes != null && bytes.length > 6 * 1024 * 1024)
                throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_DOCUMENT_REQUEST_TOO_LARGE");
            var requestHeaders = new HashMap<>(headers);
            if (idempotencyKey != null) requestHeaders.put("Idempotency-Key", idempotencyKey);
            var response = request(baseUrl, method, path, requestHeaders, bytes, 80);
            if (response.status() < 200 || response.status() >= 300)
                return new JsonResponse(response.status() >= 300 && response.status() < 400 ? 502 : response.status(),
                    mapper.createObjectNode().put("message", "The customer-hosted document operation was rejected. Check this installation's configuration and permissions."));
            JsonNode json = response.body().length == 0 ? mapper.createObjectNode() : mapper.readTree(response.body());
            if (json == null || !(json.isObject() || json.isArray())) throw new IllegalArgumentException();
            return new JsonResponse(response.status(), json);
        } catch (org.springframework.web.server.ResponseStatusException invalid) { throw invalid; }
        catch (Exception invalid) { throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_DOCUMENT_RESPONSE_INVALID"); }
    }

    static void requireDocumentPath(String method, String path) {
        boolean get = "GET".equals(method) && (Set.of("/api/documents/source-connector/status", "/api/documents/uploads",
            "/api/documents/sources", "/api/documents/retention").contains(path)
            || path.matches("/api/documents/sources/[A-Za-z0-9_-]{1,128}(?:/(?:preview|preparation|preparation/active|evaluations(?:/eval-[a-f0-9-]{36})?))?"));
        boolean post = "POST".equals(method) && (Set.of("/api/documents/uploads", "/api/documents/sources",
            "/api/documents/sources/discover", "/api/documents/retrieval-proof", "/api/documents/retention/cleanup").contains(path)
            || path.matches("/api/documents/sources/[A-Za-z0-9_-]{1,128}/(?:refresh|index|reconcile|preparation(?:/check)?|evaluations(?:/eval-[a-f0-9-]{36}/cancel)?)"));
        boolean delete = "DELETE".equals(method) && path.matches("/api/documents/sources/[A-Za-z0-9_-]{1,128}");
        if (!(get || post || delete)) throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_DOCUMENT_PATH_INVALID");
    }

    private ProbeResponse request(String baseUrl, String method, String path, Map<String,String> headers, byte[] body, int seconds) {
        URI base = policy.normalize(baseUrl);
        Future<InetAddress[]> future = DNS.submit(() -> InetAddress.getAllByName(base.getHost()));
        InetAddress[] addresses;
        try {
            addresses = future.get(3, TimeUnit.SECONDS);
            if (addresses.length == 0 || addresses.length > 8 || Arrays.stream(addresses).anyMatch(a -> !policy.allowedAddress(base, a)))
                throw new IllegalArgumentException();
        } catch (Exception invalid) { throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_DNS_NOT_PUBLIC"); }
        finally { future.cancel(true); }
        if (org.slf4j.LoggerFactory.getLogger("org.apache.hc.client5.http.wire").isDebugEnabled()
            || org.slf4j.LoggerFactory.getLogger("org.apache.hc.client5.http.headers").isDebugEnabled())
            throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_HTTP_PAYLOAD_LOGGING_FORBIDDEN");
        DnsResolver pinned = new DnsResolver() {
            public InetAddress[] resolve(String host) throws UnknownHostException {
                if (!base.getHost().equals(host)) throw new UnknownHostException();
                return addresses.clone();
            }
            public String resolveCanonicalHostname(String host) throws UnknownHostException { resolve(host); return host; }
        };
        var request = new HttpUriRequestBase(method, base.resolve(path));
        if (body != null) request.setEntity(new ByteArrayEntity(body, ContentType.APPLICATION_JSON));
        request.setConfig(RequestConfig.custom().setConnectionRequestTimeout(Timeout.ofSeconds(2))
            .setResponseTimeout(Timeout.ofSeconds(seconds)).setHardCancellationEnabled(true).build());
        request.setHeader("Accept", "application/json"); request.setHeader("Accept-Encoding", "identity");
        headers.forEach(request::setHeader);
        try (var client = client(pinned, seconds)) {
            var cancellation = DEADLINES.schedule(() -> { request.cancel(); client.close(CloseMode.IMMEDIATE); }, seconds + 3, TimeUnit.SECONDS);
            try (var response = client.executeOpen(HttpHost.create(base), request, null)) {
                if ((response.getEntity() != null && response.getEntity().getContentLength() > MAX_BYTES)
                    || (response.getFirstHeader("Content-Encoding") != null
                        && !"identity".equalsIgnoreCase(response.getFirstHeader("Content-Encoding").getValue())))
                    throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_PROBE_HTTP_REJECTED");
                byte[] bytes = response.getEntity() == null ? new byte[0] : response.getEntity().getContent().readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new IllegalArgumentException();
                return new ProbeResponse(response.getCode(), bytes);
            } finally { request.cancel(); client.close(CloseMode.IMMEDIATE); cancellation.cancel(false); }
        } catch (Exception invalid) { throw CustomerHostedPolicy.conflict("CUSTOMER_HOSTED_RUNTIME_UNREACHABLE_OR_INVALID"); }
    }
    private record ProbeResponse(int status, byte[] body) { }
    public record JsonResponse(int statusCode, JsonNode body) { }
    private static CloseableHttpClient client(DnsResolver dns, int seconds) {
        var manager = new DirectManager().setDnsResolver(dns).setMaxConnTotal(1).setMaxConnPerRoute(1)
            .setConnectionFactory(ManagedHttpClientConnectionFactory.builder().http1Config(Http1Config.custom()
                .setMaxHeaderCount(64).setMaxLineLength(8192).build()).build())
            .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(3))
                .setSocketTimeout(Timeout.ofSeconds(seconds)).build())
            .setDefaultSocketConfig(SocketConfig.custom().setSoTimeout(Timeout.ofSeconds(seconds)).build())
            .setDefaultTlsConfig(TlsConfig.custom().setHandshakeTimeout(Timeout.ofSeconds(3)).build())
            .setTlsSocketStrategy(ClientTlsStrategyBuilder.create().setSslContext(SSLContexts.createDefault())
                .setTlsVersions("TLSv1.3", "TLSv1.2").setHostVerificationPolicy(HostnameVerificationPolicy.BOTH)
                .setHostnameVerifier(new DefaultHostnameVerifier()).buildClassic()).build();
        return HttpClients.createMinimal(manager);
    }
    private static final class DirectManager extends PoolingHttpClientConnectionManagerBuilder {
        @Override protected org.apache.hc.client5.http.io.HttpClientConnectionOperator createConnectionOperator(
                SchemePortResolver ports, DnsResolver dns, TlsSocketStrategy tls) {
            return new DefaultHttpClientConnectionOperator(proxy -> new Socket(Proxy.NO_PROXY), ports, dns,
                RegistryBuilder.<TlsSocketStrategy>create().register("https", tls).build());
        }
    }
}
