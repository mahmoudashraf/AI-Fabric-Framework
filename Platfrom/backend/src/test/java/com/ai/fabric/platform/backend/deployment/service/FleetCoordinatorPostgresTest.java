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

    @Override void restrictRecoveryRole(JdbcTemplate jdbc) {
        var db = (DriverManagerDataSource) jdbc.getDataSource();
        var role = "operator_" + UUID.randomUUID().toString().replace("-", "");
        var password = UUID.randomUUID().toString();
        var schema = jdbc.queryForObject("select current_schema()", String.class);
        jdbc.execute("create role " + role + " login password '" + password + "'");
        jdbc.execute("grant usage on schema " + schema + " to " + role);
        jdbc.execute("grant select on all tables in schema " + schema + " to " + role);
        jdbc.execute("grant insert,delete on platform_fleet_claim to " + role);
        jdbc.execute("grant update on platform_fleet_gate,platform_fleet_item,platform_fleet_run to " + role);
        jdbc.execute("grant insert on platform_fleet_evidence to " + role);
        db.setUsername(role);
        db.setPassword(password);
    }
}
