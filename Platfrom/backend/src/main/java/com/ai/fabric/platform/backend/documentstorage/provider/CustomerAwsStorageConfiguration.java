package com.ai.fabric.platform.backend.documentstorage.provider;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Getter @Setter
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CustomerAwsStorageConfiguration.Options.class)
public class CustomerAwsStorageConfiguration {
    @Getter @Setter
    @ConfigurationProperties(prefix = "platform.document-storage.customer-aws")
    public static class Options {
        private boolean enabled;
        private String principalArn;
        private String readerBaseUrl;
    }
}
