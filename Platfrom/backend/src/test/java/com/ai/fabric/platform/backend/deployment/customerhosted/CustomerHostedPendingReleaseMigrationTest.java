package com.ai.fabric.platform.backend.deployment.customerhosted;

import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import static org.assertj.core.api.Assertions.*;

class CustomerHostedPendingReleaseMigrationTest {
    @Test void entityMappingAllowsThePendingNullWhileTheDatabaseRetainsTheScopedInvariant() throws Exception {
        var column=com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity.class.getDeclaredField("appliedAt")
            .getAnnotation(jakarta.persistence.Column.class);
        assertThat(column).isNotNull(); assertThat(column.nullable()).isTrue();
    }
    @Test void productionAndTestMigrationsAllowOnlyGenuinelyPendingExternalReleasesWithoutInventingAppliedTimes() throws Exception {
        for (String migration : new String[]{"db/migration/V249__customer_hosted_pending_release_timestamp.sql",
            "db/test-migration/V120_35_1__customer_hosted_pending_release_timestamp_test.sql"}) {
            try (var connection=DriverManager.getConnection("jdbc:h2:mem:customer-hosted-migration-"+UUID.randomUUID()
                    +";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE","sa","")) {
                execute(connection,"CREATE TABLE platform_deployment_releases(id VARCHAR(64) PRIMARY KEY, provider_type VARCHAR(64),"
                    +"status VARCHAR(64) NOT NULL, provisioning_status VARCHAR(64) NOT NULL, verification_status VARCHAR(64) NOT NULL,"
                    +"applied_at TIMESTAMP WITH TIME ZONE NOT NULL)");
                var original=Instant.parse("2026-11-30T12:00:00Z");
                insert(connection,"existing","COOLIFY","APPLIED_VERIFIED","ACTIVE","PASSED",original);
                ScriptUtils.executeSqlScript(connection,new ClassPathResource(migration));
                assertThat(applied(connection,"existing")).isEqualTo(original);
                insert(connection,"pending","CUSTOMER_HOSTED_COMPOSE","CUSTOMER_INSTALLATION_PENDING","AWAITING_CUSTOMER","NOT_RUN",null);
                assertThat(applied(connection,"pending")).isNull();
                execute(connection,"UPDATE platform_deployment_releases SET status='CUSTOMER_INSTALLATION_CHECK_FAILED',"
                    +"verification_status='FAILED' WHERE id='pending'");
                assertThat(applied(connection,"pending")).isNull();
                assertThatThrownBy(() -> execute(connection,"UPDATE platform_deployment_releases SET status='APPLIED_VERIFIED',"
                    +"provisioning_status='ACTIVE',verification_status='PASSED' WHERE id='pending'")).isInstanceOf(SQLException.class);
                try (var statement=connection.prepareStatement("UPDATE platform_deployment_releases SET status='APPLIED_VERIFIED',"
                    +"provisioning_status='ACTIVE',verification_status='PASSED',applied_at=? WHERE id='pending'")) {
                    statement.setObject(1,original.plusSeconds(60).atOffset(java.time.ZoneOffset.UTC)); statement.executeUpdate();
                }
                assertThat(applied(connection,"pending")).isEqualTo(original.plusSeconds(60));
                assertThat(applied(connection,"existing")).isEqualTo(original);
                assertThatThrownBy(() -> insert(connection,"managed-null","COOLIFY","CUSTOMER_INSTALLATION_PENDING","AWAITING_CUSTOMER","NOT_RUN",null))
                    .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insert(connection,"unknown-null",null,"CUSTOMER_INSTALLATION_PENDING","AWAITING_CUSTOMER","NOT_RUN",null))
                    .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insert(connection,"verified-null","CUSTOMER_HOSTED_COMPOSE","APPLIED_VERIFIED","ACTIVE","PASSED",null))
                    .isInstanceOf(SQLException.class);
            }
        }
    }
    private void insert(Connection connection,String id,String provider,String status,String provisioning,String verification,Instant applied) throws SQLException {
        try (var statement=connection.prepareStatement("INSERT INTO platform_deployment_releases"
                +"(id,provider_type,status,provisioning_status,verification_status,applied_at) VALUES (?,?,?,?,?,?)")) {
            statement.setString(1,id); statement.setString(2,provider); statement.setString(3,status);
            statement.setString(4,provisioning); statement.setString(5,verification);
            statement.setObject(6,applied==null?null:applied.atOffset(java.time.ZoneOffset.UTC)); statement.executeUpdate();
        }
    }
    private Instant applied(Connection connection,String id) throws SQLException {
        try (var statement=connection.prepareStatement("SELECT applied_at FROM platform_deployment_releases WHERE id=?")) {
            statement.setString(1,id);
            try (var result=statement.executeQuery()) {
                result.next(); var value=result.getObject(1,java.time.OffsetDateTime.class); return value==null?null:value.toInstant();
            }
        }
    }
    private void execute(Connection connection,String sql) throws SQLException { try(var statement=connection.createStatement()){ statement.execute(sql); } }
}
