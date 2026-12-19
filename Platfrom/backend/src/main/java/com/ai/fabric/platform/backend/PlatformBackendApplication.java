package com.ai.fabric.platform.backend;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.flywaydb.core.Flyway;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
@EnableScheduling
public class PlatformBackendApplication {

    public static void main(String[] args) throws IOException {
        // One-off installer process. Never start HTTP, scheduled jobs or bootstrap with the DDL role.
        if (args.length > 0 && "--migrate-installation-database".equals(args[0])) {
            if (args.length != 3 || !args[1].matches(
                    "jdbc:postgresql://[a-z0-9.-]+:[0-9]+/[a-z0-9_]+[?]sslmode=verify-full&sslrootcert=/[A-Za-z0-9_./-]+[.]pem&connectTimeout=5")) {
                throw new IllegalArgumentException("Expected verified PostgreSQL installation endpoint");
            }
            byte[] credential = System.in.readNBytes(4097);
            if (credential.length == 0 || credential.length > 4096) {
                throw new IllegalArgumentException("Invalid migration credential");
            }
            Flyway.configure().dataSource(args[1], args[2], new String(credential, StandardCharsets.UTF_8))
                    .locations("classpath:db/migration").cleanDisabled(true).load().migrate();
            return;
        }
        SpringApplication.run(PlatformBackendApplication.class, args);
    }
}
