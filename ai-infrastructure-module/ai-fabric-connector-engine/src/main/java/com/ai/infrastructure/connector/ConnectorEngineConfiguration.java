package com.ai.infrastructure.connector;

import com.ai.infrastructure.connector.rest.config.ConversationChannelConnectorProperties;
import com.ai.infrastructure.connector.rest.config.RestConnectorAdminAuthProperties;
import com.ai.infrastructure.connector.rest.config.RestConnectorServiceProperties;
import com.ai.infrastructure.connector.rest.config.CorsConfiguration;
import com.ai.infrastructure.connector.rest.config.IntegrationPersistenceConfiguration;
import com.ai.infrastructure.connector.rest.config.RestConnectorConfiguration;
import com.ai.infrastructure.connector.rest.config.RestConnectorStartupValidator;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfigLoader;
import com.ai.infrastructure.connector.rest.controller.ConversationChannelOperationsController;
import com.ai.infrastructure.connector.rest.controller.IntegrationOperationsController;
import com.ai.infrastructure.connector.rest.controller.RestAuthzProxyController;
import com.ai.infrastructure.connector.rest.controller.RestConnectorAdminController;
import com.ai.infrastructure.connector.rest.controller.RestConnectorErrorHandler;
import com.ai.infrastructure.connector.rest.security.ApiKeyAuthFilter;
import com.ai.infrastructure.connector.rest.service.ConversationChannelDispatchWorker;
import com.ai.infrastructure.connector.rest.service.HttpDataSyncService;
import com.ai.infrastructure.connector.rest.service.InMemoryIdempotencyStore;
import com.ai.infrastructure.connector.rest.service.ProtectedResourceService;
import com.ai.infrastructure.connector.rest.service.ProviderHttpClient;
import com.ai.infrastructure.connector.rest.service.ProviderRateLimiter;
import com.ai.infrastructure.connector.rest.service.ProviderTokenService;
import com.ai.infrastructure.connector.rest.service.ProviderWebhookService;
import com.ai.infrastructure.connector.rest.service.RestActionExecutionService;
import com.ai.infrastructure.connector.rest.service.RestAuthzProxyService;
import com.ai.infrastructure.connector.rest.service.RuntimeDataSyncClient;
import com.ai.infrastructure.connector.rest.service.SourceProjectionQueryService;
import com.ai.infrastructure.connector.rest.service.WebhookVerificationService;
import com.ai.infrastructure.connector.rest.template.TemplateEngine;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

/** One component list for both hosts. Only the host chooses the public ingress adapters. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties({
    RestConnectorAdminAuthProperties.class, RestConnectorServiceProperties.class, ConversationChannelConnectorProperties.class
})
@Import({
    CorsConfiguration.class,
    IntegrationPersistenceConfiguration.class,
    RestConnectorConfiguration.class,
    RestConnectorStartupValidator.class,
    RestRoutingConfigLoader.class,
    ConversationChannelOperationsController.class,
    IntegrationOperationsController.class,
    RestAuthzProxyController.class,
    RestConnectorAdminController.class,
    RestConnectorErrorHandler.class,
    ApiKeyAuthFilter.class,
    ConversationChannelDispatchWorker.class,
    HttpDataSyncService.class,
    InMemoryIdempotencyStore.class,
    ProtectedResourceService.class,
    ProviderHttpClient.class,
    ProviderRateLimiter.class,
    ProviderTokenService.class,
    ProviderWebhookService.class,
    RestActionExecutionService.class,
    RestAuthzProxyService.class,
    RuntimeDataSyncClient.class,
    SourceProjectionQueryService.class,
    WebhookVerificationService.class,
    TemplateEngine.class
})
public class ConnectorEngineConfiguration {
}
