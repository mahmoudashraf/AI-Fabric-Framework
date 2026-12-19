package com.ai.fabric.platform.backend.selfhosted;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

@Configuration
public class SelfHostedCatalogBootstrapConfiguration {
    @Bean
    @Order(-100)
    @ConditionalOnProperty(prefix = "platform.installation", name = "mode", havingValue = "SELF_HOSTED")
    ApplicationRunner selfHostedCatalogBootstrap(SelfHostedCatalogBootstrapService catalogue) {
        return args -> catalogue.reconcile();
    }
}
