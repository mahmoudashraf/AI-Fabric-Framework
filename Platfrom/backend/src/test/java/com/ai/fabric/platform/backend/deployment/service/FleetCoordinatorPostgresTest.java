package com.ai.fabric.platform.backend.deployment.service;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class FleetCoordinatorPostgresTest extends FleetCoordinatorTest {
    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Override DriverManagerDataSource database() {
        var db = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        // Every test exercises V253 on an empty schema, including both competing connections.
        var schema = "fleet_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(db).execute("create schema " + schema);
        db.setSchema(schema);
        return db;
    }
}
