package com.ai.fabric.runtime.boot;

import ai.fabric.http.OutboundHttpExecutor;
import ai.fabric.intent.action.connector.AIActionConnectorProperties;
import ai.fabric.intent.action.connector.ActionConnectorExecutor;
import ai.fabric.intent.action.connector.McpActionExecutor;
import com.ai.fabric.embedded.EmbeddedConnectorHost;
import com.ai.fabric.embedded.LocalActionTransport;
import com.ai.infrastructure.connector.rest.config.ConversationChannelConnectorProperties;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfig;
import com.ai.infrastructure.connector.rest.controller.ConversationChannelWebhookController;
import com.ai.infrastructure.connector.rest.controller.ProviderWebhookController;
import com.ai.infrastructure.connector.rest.persistence.IntegrationStateRepository;
import com.ai.infrastructure.connector.rest.service.ProviderWebhookService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "loomai.connector.placement", havingValue = "EMBEDDED")
public class EmbeddedConnectorConfiguration {
    @Bean
    EmbeddedConnectorHost embeddedConnectorHost(AIActionConnectorProperties properties) throws IOException {
        return new EmbeddedConnectorHost(properties, System.getenv());
    }

    @Bean
    LocalActionTransport localActionTransport(EmbeddedConnectorHost host) {
        return new LocalActionTransport(host);
    }

    @Bean
    @Primary
    ActionConnectorExecutor embeddedActionExecutor(AIActionConnectorProperties properties, LocalActionTransport local,
                                                  OutboundHttpExecutor remote, ObjectProvider<ObjectMapper> mapper,
                                                  Clock clock, ObjectProvider<McpActionExecutor> mcp) {
        return new ActionConnectorExecutor(properties, request -> local.execute(request, remote), mapper, clock, mcp);
    }

    @Bean
    com.ai.fabric.runtime.budget.RuntimeBudgetHealthGroups embeddedReadinessGroups() {
        return new com.ai.fabric.runtime.budget.RuntimeBudgetHealthGroups("embeddedConnector");
    }

    @Bean
    HealthIndicator embeddedConnectorHealthIndicator(EmbeddedConnectorHost host) {
        return () -> (host.ready() ? Health.up() : Health.down()).build();
    }

    // The runtime listener gets only the two signed ingress adapters. Private
    // admin and authz routes stay in the isolated loopback servlet context.
    @Bean
    ProviderWebhookController embeddedProviderWebhook(EmbeddedConnectorHost host) {
        return new ProviderWebhookController(host.component(RestRoutingConfig.class), host.component(ProviderWebhookService.class));
    }

    @Bean
    @ConditionalOnProperty(name = "LOOMAI_EMBEDDED_REST_CONNECTOR_CONVERSATION_CHANNEL_ENABLED", havingValue = "true")
    ConversationChannelWebhookController embeddedChannelWebhook(EmbeddedConnectorHost host) {
        return new ConversationChannelWebhookController(host.component(ConversationChannelConnectorProperties.class),
            host.component(ObjectMapper.class), host.component(IntegrationStateRepository.class));
    }
}
