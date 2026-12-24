package com.ai.fabric.embedded;

import ai.fabric.intent.action.connector.AIActionConnectorProperties;
import com.ai.infrastructure.connector.ConnectorEngineConfiguration;
import com.ai.infrastructure.connector.rest.config.RestConnectorAdminAuthProperties;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfig;
import com.ai.infrastructure.connector.rest.security.ApiKeyAuthFilter;
import java.io.IOException;
import java.net.InetAddress;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * An independent bean registry, not a Spring parent/child pair: neither side
 * can accidentally resolve the other's datasource, credentials or schedulers.
 */
public final class EmbeddedConnectorHost implements AutoCloseable {
    public static final String ORIGIN = "http://127.0.0.1:8082";
    public static final String PREFIX = "LOOMAI_EMBEDDED_";
    private final AnnotationConfigServletWebServerApplicationContext context;
    private final String gatewayUrl;

    public EmbeddedConnectorHost(AIActionConnectorProperties actions, Map<String, ?> environment) throws IOException {
        if (!ORIGIN.equals(actions.getBaseUrl()) || !"/actions/execute".equals(actions.getExecutePath())
            || (actions.getHmac() != null && StringUtils.hasText(actions.getHmac().getSecret()))
            || (actions.getMcpGateway() != null && StringUtils.hasText(actions.getMcpGateway().getBaseUrl())
                && actions.getMcpGateway().getBaseUrl().trim().startsWith(ORIGIN))) {
            throw new IllegalStateException("Embedded connector requires its private origin, key authentication and separate MCP gateway");
        }
        var gateway = actions.getMcpGateway();
        if (gateway != null && StringUtils.hasText(gateway.getBaseUrl())) {
            String path = StringUtils.hasText(gateway.getExecutePath())
                ? gateway.getExecutePath().trim() : "/api/internal/mcp/actions/execute";
            gatewayUrl = gateway.getBaseUrl().trim().replaceFirst("/$", "") + (path.startsWith("/") ? path : "/" + path);
        } else {
            gatewayUrl = null;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        environment.forEach((key, value) -> {
            if (key.startsWith(PREFIX)) values.put(key.substring(PREFIX.length()), value);
        });
        if (!StringUtils.hasText((String) values.get("REST_CONNECTOR_ROUTING_CONFIG_LOCATION"))) {
            throw new IllegalStateException("Embedded connector requires an explicit routing artifact");
        }
        var isolated = new StandardEnvironment();
        var sources = isolated.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.addFirst(new SystemEnvironmentPropertySource("connector", values));
        new YamlPropertySourceLoader().load("connector-defaults", new ClassPathResource("connector-defaults.yml"))
            .forEach(sources::addLast);
        ConfigurationPropertySources.attach(isolated);
        context = new AnnotationConfigServletWebServerApplicationContext();
        context.setEnvironment(isolated);
        context.register(PrivateApi.class);
        context.registerBean("verifyBinding", SmartInitializingSingleton.class,
            () -> () -> verifyBinding(actions));
        try {
            context.refresh();
        } catch (RuntimeException | Error failure) {
            context.close();
            throw failure;
        }
    }

    private void verifyBinding(AIActionConnectorProperties actions) {
        var admin = component(RestConnectorAdminAuthProperties.class);
        var inbound = component(RestRoutingConfig.class).getConnector().getInboundAuth();
        var api = actions.getApiKey();
        if (inbound.isAllowUnauthenticated() || api == null || !StringUtils.hasText(api.getValue())
            || component(ApiKeyAuthFilter.class).invocationRejection(
                name -> name.equalsIgnoreCase(api.getHeader()) ? api.getValue() : null) != null
            || actions.getAdmin() == null || !StringUtils.hasText(admin.getApiKey())
            || !admin.getApiKey().equals(actions.getAdmin().getValue())
            || !StringUtils.hasText(admin.getApiKeyHeader())
            || !admin.getApiKeyHeader().equalsIgnoreCase(actions.getAdmin().getHeader())
            || admin.getApiKey().trim().equals(api.getValue().trim())) {
            throw new IllegalStateException("Embedded connector requires matching, distinct invocation and admin bindings");
        }
    }

    public <T> T component(Class<T> type) {
        return context.getBean(type);
    }

    boolean isGateway(String url) {
        return gatewayUrl != null && gatewayUrl.equals(url);
    }

    public boolean ready() {
        return running() && component(Health.class).available();
    }

    public boolean running() {
        return context.isActive() && context.isRunning() && context.getWebServer().getPort() == 8082;
    }

    @Override
    public void close() {
        context.close();
    }

    // Only the existing control and policy APIs use HTTP. No standalone execution
    // endpoint, runtime bean scanning or Boot auto-configuration in this context.
    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({ConnectorEngineConfiguration.class, Health.class})
    static class PrivateApi {
        @Bean
        TomcatServletWebServerFactory connectorServer() throws IOException {
            var server = new TomcatServletWebServerFactory(8082);
            server.setAddress(InetAddress.getByName("127.0.0.1"));
            server.addConnectorCustomizers(c -> {
                c.setProperty("minSpareThreads", "1");
                c.setProperty("maxThreads", "16");
                c.setProperty("maxConnections", "64");
            });
            return server;
        }

        @Bean
        ServletRegistrationBean<DispatcherServlet> connectorDispatcher(WebApplicationContext context) {
            var registration = new ServletRegistrationBean<>(new DispatcherServlet(context), "/");
            registration.setLoadOnStartup(1);
            return registration;
        }
    }

    @RestController
    static class Health {
        private final javax.sql.DataSource database;

        Health(org.springframework.beans.factory.ObjectProvider<javax.sql.DataSource> database) {
            this.database = database.getIfAvailable();
        }

        boolean available() {
            if (database == null) return true;
            try (var connection = database.getConnection()) {
                return connection.isValid(2);
            } catch (java.sql.SQLException unavailable) {
                return false;
            }
        }

        @GetMapping({"/actuator/health", "/actuator/health/readiness"})
        org.springframework.http.ResponseEntity<Map<String, String>> readiness() {
            return available() ? org.springframework.http.ResponseEntity.ok(health())
                : org.springframework.http.ResponseEntity.status(503).body(Map.of("status", "DOWN"));
        }

        @GetMapping("/actuator/health/liveness")
        Map<String, String> health() {
            return Map.of("status", "UP");
        }
    }
}
