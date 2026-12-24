package com.ai.fabric.runtime.admin;

import ai.fabric.intent.action.connector.AIActionConnectorProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RuntimeConnectorAdminProxyServiceTest {
    @Test
    void firstAndSubsequentRequestsUseTheConfiguredAdminHeader() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/status", exchange -> {
            try (exchange) {
                boolean valid = "local-test".equals(exchange.getRequestHeaders().getFirst("X-Test-Admin"));
                exchange.sendResponseHeaders(valid ? 204 : 403, -1);
            }
        });
        server.start();
        try {
            var properties = new AIActionConnectorProperties();
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var admin = new AIActionConnectorProperties.AdminApiKeyProperties();
            admin.setHeader("X-Test-Admin");
            admin.setValue("local-test");
            properties.setAdmin(admin);
            var proxy = new RuntimeConnectorAdminProxyService(properties);
            assertThat(proxy.forwardGet("/status").status()).isEqualTo(204);
            assertThat(proxy.forwardGet("/status").status()).isEqualTo(204);
        } finally {
            server.stop(0);
        }
    }
}
