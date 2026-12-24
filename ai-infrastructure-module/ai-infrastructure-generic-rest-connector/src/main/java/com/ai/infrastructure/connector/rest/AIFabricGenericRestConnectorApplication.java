package com.ai.infrastructure.connector.rest;

import com.ai.infrastructure.connector.ConnectorEngineConfiguration;
import com.ai.infrastructure.connector.rest.controller.ConversationChannelWebhookController;
import com.ai.infrastructure.connector.rest.controller.ProviderWebhookController;
import com.ai.infrastructure.connector.rest.controller.RestActionsController;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Import;

@SpringBootApplication(scanBasePackages = "com.ai.infrastructure.connector.standalone", exclude = DataSourceAutoConfiguration.class, excludeName = {
    "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
    "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
    "ai.fabric.config.AIInfrastructureAutoConfiguration",
    "ai.fabric.datasync.config.AIDataSyncAutoConfiguration",
    "ai.fabric.chat.config.ChatSessionAutoConfigurationPackages",
    "ai.fabric.chat.config.ChatSessionAutoConfiguration"
})
@Import({ConnectorEngineConfiguration.class, RestActionsController.class,
    ProviderWebhookController.class, ConversationChannelWebhookController.class})
public class AIFabricGenericRestConnectorApplication {

    public static void main(String[] args) {
        SpringApplication.run(AIFabricGenericRestConnectorApplication.class, args);
    }
}
