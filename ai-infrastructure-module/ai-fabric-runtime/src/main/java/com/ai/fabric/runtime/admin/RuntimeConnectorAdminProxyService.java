package com.ai.fabric.runtime.admin;

import ai.fabric.intent.action.connector.AIActionConnectorProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.util.function.SingletonSupplier;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Service
public class RuntimeConnectorAdminProxyService {

    private static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    private final AIActionConnectorProperties connectorProperties;
    private final SingletonSupplier<HttpClient> httpClient;

    public RuntimeConnectorAdminProxyService(AIActionConnectorProperties connectorProperties) {
        this.connectorProperties = connectorProperties != null ? connectorProperties : new AIActionConnectorProperties();
        Duration connectTimeout = this.connectorProperties.getConnectTimeout() != null
            ? this.connectorProperties.getConnectTimeout()
            : Duration.ofSeconds(3);
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(connectTimeout);
        this.httpClient = SingletonSupplier.of(builder::build);
    }

    public ProxyResponse forwardGet(String upstreamPath) {
        return forward("GET", upstreamPath, null, null);
    }

    public ProxyResponse forwardPost(String upstreamPath, String body, String idempotencyKey) {
        return forward("POST", upstreamPath, body, RuntimeAdminMutationService.requireKey(idempotencyKey));
    }

    private ProxyResponse forward(String method, String upstreamPath, String body, String idempotencyKey) {
        String baseUrl = trimToNull(connectorProperties.getBaseUrl());
        if (!StringUtils.hasText(baseUrl)) {
            return ProxyResponse.json(503, "{\"success\":false,\"message\":\"Connector admin proxy baseUrl is not configured.\"}");
        }

        URI target;
        try {
            target = URI.create(joinUrl(baseUrl, upstreamPath));
        } catch (Exception ex) {
            return ProxyResponse.json(500, "{\"success\":false,\"message\":\"Invalid connector admin proxy baseUrl.\"}");
        }

        HttpRequest.Builder builder = HttpRequest.newBuilder(target)
            .timeout(connectorProperties.getReadTimeout() != null ? connectorProperties.getReadTimeout() : Duration.ofSeconds(15));
        if ("POST".equals(method)) {
            builder.header("Idempotency-Key", idempotencyKey)
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(StringUtils.hasText(body) ? body : "{}"));
        } else {
            builder.GET();
        }
        String authHeader = null;
        String authValue = null;
        if (connectorProperties.getAdmin() != null
            && StringUtils.hasText(connectorProperties.getAdmin().getHeader())
            && StringUtils.hasText(connectorProperties.getAdmin().getValue())) {
            authHeader = connectorProperties.getAdmin().getHeader().trim();
            authValue = connectorProperties.getAdmin().getValue().trim();
        } else if (connectorProperties.getApiKey() != null
            && StringUtils.hasText(connectorProperties.getApiKey().getHeader())
            && StringUtils.hasText(connectorProperties.getApiKey().getValue())) {
            authHeader = connectorProperties.getApiKey().getHeader().trim();
            authValue = connectorProperties.getApiKey().getValue().trim();
        }
        if (StringUtils.hasText(authHeader) && StringUtils.hasText(authValue)) {
            builder.header(
                authHeader,
                authValue
            );
        }

        try {
            HttpResponse<InputStream> response = httpClient.obtain().send(
                builder.build(),
                HttpResponse.BodyHandlers.ofInputStream()
            );
            String responseBody;
            try (InputStream input = response.body()) {
                byte[] bytes = input.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    return ProxyResponse.json(502, "{\"success\":false,\"message\":\"Connector admin response exceeded the runtime boundary.\"}");
                }
                responseBody = new String(bytes, StandardCharsets.UTF_8);
            }
            String contentType = response.headers()
                .firstValue("Content-Type")
                .orElse(MediaType.APPLICATION_JSON_VALUE);
            return new ProxyResponse(response.statusCode(), responseBody, contentType);
        } catch (java.net.http.HttpTimeoutException ex) {
            return ProxyResponse.json(504, "{\"success\":false,\"message\":\"Connector admin request timed out.\"}");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ProxyResponse.json(503, "{\"success\":false,\"message\":\"Connector admin request interrupted.\"}");
        } catch (Exception ex) {
            return ProxyResponse.json(503, "{\"success\":false,\"message\":\"Connector admin service is unavailable.\"}");
        }
    }

    private String joinUrl(String baseUrl, String path) {
        String base = baseUrl.trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String suffix = StringUtils.hasText(path) ? path.trim() : "/api/admin/overview";
        if (!suffix.startsWith("/")) {
            suffix = "/" + suffix;
        }
        return base + suffix;
    }

    private String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record ProxyResponse(int status, String body, String contentType) {
        static ProxyResponse json(int status, String body) {
            return new ProxyResponse(status, body, MediaType.APPLICATION_JSON_VALUE);
        }
    }
}
