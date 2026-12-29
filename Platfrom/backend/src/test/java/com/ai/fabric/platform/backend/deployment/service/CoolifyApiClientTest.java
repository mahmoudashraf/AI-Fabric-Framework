package com.ai.fabric.platform.backend.deployment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CoolifyApiClientTest {
    @Test
    void lowRateWindowOnlySlowsEnvironmentReconciliation() {
        for (String remaining : List.of("0","5","6","unknown")) {
            var headers = java.net.http.HttpHeaders.of(java.util.Map.of(
                "X-RateLimit-Limit",List.of("200"),"X-RateLimit-Remaining",List.of(remaining)), (k,v)->true);
            assertThat(CoolifyApiClient.pauseSettingsBatch("/applications/app/envs",headers))
                .isEqualTo("0".equals(remaining) || "5".equals(remaining));
            assertThat(CoolifyApiClient.pauseSettingsBatch("/applications/app/start",headers)).isFalse();
        }
    }


    private final ObjectMapper objectMapper = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"start", "stop", "restart", "start-database", "stop-database", "restart-database"})
    void lifecycleMutationsUseTheNativePostContractWithoutRetry(String operation) throws Exception {
        var requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/", exchange -> {
            requests.incrementAndGet();
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestURI().getPath()).isEqualTo("/api/v1/"
                + (operation.endsWith("-database") ? "databases" : "applications") + "/owned/"
                + operation.replace("-database", ""));
            sendJson(exchange, 200, "{\"message\":\"Accepted\",\"deployment_uuid\":\"native-job\"}");
        });
        server.start();
        try {
            var client = new CoolifyApiClient(objectMapper);
            var result = switch (operation) {
                case "start" -> client.start(connection(server), "owned", false, false);
                case "stop" -> client.stop(connection(server), "owned", false);
                case "restart" -> client.restart(connection(server), "owned");
                case "start-database" -> client.startDatabase(connection(server), "owned");
                case "stop-database" -> client.stopDatabase(connection(server), "owned");
                case "restart-database" -> client.restartDatabase(connection(server), "owned");
                default -> throw new AssertionError("Unknown lifecycle operation");
            };
            assertThat(result.deploymentUuid()).isEqualTo("native-job");
            assertThat(requests.get()).isEqualTo(1);
        } finally { server.stop(0); }
    }

    @Test
    void emptyCpuAffinityIsSentWhileAbsentAffinityIsNotManaged() {
        var client = new CoolifyApiClient(objectMapper);
        for (String affinity : new String[] { null, "", "3" }) {
            var body = objectMapper.createObjectNode();
            var settings = new CoolifyApplicationRuntimeSettings(null, null, null, null,
                "1g", null, null, "1", affinity);
            org.springframework.test.util.ReflectionTestUtils.invokeMethod(client, "writeRuntimeSettings", body, settings);
            assertThat(body.has("limits_cpuset")).isEqualTo(affinity != null);
            if (affinity != null) assertThat(body.path("limits_cpuset").asText()).isEqualTo(affinity);
        }
    }


    @ParameterizedTest
    @ValueSource(strings = {"{\"count\":2,\"deployments\":[]}", "{\"deployments\":[]}",
        "{\"count\":\"0\",\"deployments\":[]}", "{\"count\":0,\"deployments\":{}}"})
    void deploymentHistoryRejectsTruncatedOrMalformedInventory(String response) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/deployments/applications/app", exchange -> sendJson(exchange, 200, response));
        server.start();
        try {
            assertThatThrownBy(() -> new CoolifyApiClient(objectMapper).applicationDeploymentHistory(connection(server), "app"))
                .hasMessage("COOLIFY_COMPLETE_DEPLOYMENT_HISTORY_REQUIRED");
        } finally { server.stop(0); }
    }

    @Test
    void deploymentHistoryUsesTheInstalledApiContractAndReturnsTypedJobs() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/deployments/applications/app", exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("GET");
            assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("skip=0&take=100");
            sendJson(exchange, 200, "{\"count\":1,\"deployments\":[{\"deployment_uuid\":\"job\",\"status\":\"failed\"}]}");
        });
        server.start();
        try {
            var jobs = new CoolifyApiClient(objectMapper).applicationDeploymentHistory(connection(server), "app");
            assertThat(jobs).hasSize(1); assertThat(jobs.getFirst().deploymentUuid()).isEqualTo("job");
            assertThat(jobs.getFirst().status()).isEqualTo("failed");
        } finally { server.stop(0); }
    }

    @ParameterizedTest
    @CsvSource({"project,429", "project,503", "environment,503", "database,503", "restart,503", "delete,503"})
    void ambiguousMutationResponseIsNeverAutomaticallyRepeated(String operation, int status) throws Exception {
        var requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Retry-After", "0");
            sendJson(exchange, status, "{\"message\":\"outcome uncertain\"}");
        });
        server.start();
        try {
            var client = new CoolifyApiClient(objectMapper);
            assertThatThrownBy(() -> {
                switch (operation) {
                    case "project" -> client.createProject(connection(server), "owned-project", "AI services");
                    case "environment" -> client.createEnvironment(connection(server), "project", "staging");
                    case "database" -> client.createPostgresDatabase(connection(server), new CoolifyCreatePostgresDatabaseRequest(
                        "project", "server", "staging", "environment", "destination", "ai-state", "AI state only",
                        "postgres:18", "ai_user", "synthetic-password", "ai_state", false, false));
                    case "restart" -> client.restart(connection(server), "application");
                    case "delete" -> client.delete(connection(server), "application", true, true, true, true);
                    default -> throw new AssertionError("Unknown test operation");
                }
            }).isInstanceOfSatisfying(CoolifyApiException.class, failure -> assertThat(failure.statusCode()).isEqualTo(status));
            assertThat(requests.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void assistantMountProofCannotApproveAnotherAppRevisionOrCredential() throws Exception {
        String mount = "file:/published/provider.properties,file:/published/workflow.properties";
        String proof = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
            .digest(("app\nrow\n2026-12-20T12:37:19.000000Z\n" + mount).getBytes(StandardCharsets.UTF_8)));
        String row = """
            {"key":"SPRING_CONFIG_ADDITIONAL_LOCATION","uuid":"row","is_preview":false,"is_runtime":true,
             "is_multiline":false,"is_literal":true,"is_shown_once":false,"is_buildtime":false,
             "updated_at":"2026-12-20T12:37:19.000000Z"}
            """.trim();
        var data = new AtomicReference<>("[" + row + "]");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/", exchange -> {
            var bytes = data.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var client = new CoolifyApiClient(objectMapper);
            client.requireReviewedAssistantMount(connection(server), "app", proof);
            assertThatThrownBy(() -> client.requireReviewedAssistantMount(connection(server), "other", proof))
                .hasMessageContaining("mount evidence");
            assertThatThrownBy(() -> client.requireRuntimeEnvironmentValue(connection(server), "app", "SPRING_CONFIG_ADDITIONAL_LOCATION"))
                .hasMessageContaining("Exact runtime environment");
            for (String tampered : new String[]{"", row + "," + row, row.replace("row", "other"),
                    row.replace("12:37", "12:38"), row.replace("SPRING_CONFIG_ADDITIONAL_LOCATION", "OPENAI_API_KEY"),
                    row.replace("false", "true"), row.replace("true", "false"),
                    row.replace("}", ",\"value\":\"other\"}"), row.replace("is_runtime", "missing")}) {
                data.set("[" + tampered + "]");
                assertThatThrownBy(() -> client.requireReviewedAssistantMount(connection(server), "app", proof))
                    .hasMessageContaining("mount evidence");
            }
        } finally { server.stop(0); }
    }

    @Test
    void credentialRestrictionRequiresOneUnmaskedRuntimeEnvironmentRecord() throws Exception {
        var inventory = new AtomicReference<String>("""
            [{"uuid":"env-one","key":"BASIC_INBOX_OPERATORS","value":"current-operator-configuration",
              "is_preview":false,"is_buildtime":false,"is_runtime":true}]
            """);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            byte[] bytes = inventory.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            var client = new CoolifyApiClient(objectMapper);
            assertThat(client.requireRuntimeEnvironmentValue(connection(server), "app-uuid", "BASIC_INBOX_OPERATORS"))
                .isEqualTo("current-operator-configuration");
            inventory.set("""
                [{"uuid":"env-one","key":"BASIC_INBOX_OPERATORS","value":"one","is_runtime":true},
                 {"uuid":"env-two","key":"BASIC_INBOX_OPERATORS","value":"two","is_runtime":true}]
                """);
            assertThatThrownBy(() -> client.requireRuntimeEnvironmentValue(connection(server), "app-uuid", "BASIC_INBOX_OPERATORS"))
                .hasMessageContaining("Exact runtime environment evidence");
            inventory.set("""
                [{"uuid":"env-one","key":"BASIC_INBOX_OPERATORS","value":null,"is_runtime":true}]
                """);
            assertThatThrownBy(() -> client.requireRuntimeEnvironmentValue(connection(server), "app-uuid", "BASIC_INBOX_OPERATORS"))
                .hasMessageContaining("Exact runtime environment evidence");
            inventory.set("""
                [{"uuid":"env-one","key":"BASIC_INBOX_OPERATORS","value":"preview-only","is_preview":true,"is_runtime":true}]
                """);
            assertThatThrownBy(() -> client.requireRuntimeEnvironmentValue(connection(server), "app-uuid", "BASIC_INBOX_OPERATORS"))
                .hasMessageContaining("Exact runtime environment evidence");
        } finally { server.stop(0); }
    }

    @Test
    void updatePublicApplicationSendsOnlyPatchAcceptedFields() throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        HttpServer server = patchServer(observedBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            client.updatePublicApplication(
                connection(server),
                "app-uuid",
                new CoolifyCreatePublicApplicationRequest(
                    "project-uuid",
                    "server-uuid",
                    "staging",
                    "environment-uuid",
                    "https://github.com/example/repo.git",
                    "Platform-V8",
                    "dockerfile",
                    "/",
                    "/runtime/Dockerfile",
                    "8080",
                    "destination-uuid",
                    "runtime-dep-123",
                    "Managed by AI Fabric deployment dep-123",
                    "http://dep-123.example.test",
                    true,
                    "/actuator/health",
                    "8080",
                    false,
                    false,
                    false,
                    false
                )
            );

            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(body.has("project_uuid")).isFalse();
            assertThat(body.has("server_uuid")).isFalse();
            assertThat(body.has("environment_name")).isFalse();
            assertThat(body.has("environment_uuid")).isFalse();
            assertThat(body.has("destination_uuid")).isFalse();
            assertThat(body.has("autogenerate_domain")).isFalse();
            assertThat(body.path("git_repository").asText()).isEqualTo("example/repo");
            assertThat(body.path("dockerfile_location").asText()).isEqualTo("/runtime/Dockerfile");
            assertThat(body.path("domains").asText()).isEqualTo("http://dep-123.example.test");
            assertThat(body.path("is_auto_deploy_enabled").asBoolean()).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void configuresStablePrivateApplicationNetworkIdentity() throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        HttpServer server = patchServer(observedBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            client.configurePrivateApplicationNetwork(
                connection(server),
                "app-uuid",
                "loomai-runtime-dep-123"
            );

            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(body.path("custom_network_aliases").asText()).isEqualTo("loomai-runtime-dep-123");
            assertThat(body.path("connect_to_docker_network").asBoolean()).isTrue();
            assertThat(body.size()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateDockerImageApplicationSendsOnlyPatchAcceptedFields() throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        HttpServer server = patchServer(observedBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            client.updateDockerImageApplication(
                connection(server),
                "app-uuid",
                new CoolifyCreateDockerImageApplicationRequest(
                    "project-uuid",
                    "server-uuid",
                    "staging",
                    "environment-uuid",
                    "ghcr.io/example/runtime",
                    "sha-123",
                    "8080",
                    "destination-uuid",
                    "runtime-dep-123",
                    "Managed by AI Fabric deployment dep-123",
                    "http://dep-123.example.test",
                    true,
                    "/actuator/health",
                    "8080",
                    new CoolifyApplicationRuntimeSettings(
                        10,
                        5,
                        18,
                        180,
                        "2g",
                        "2g",
                        "1g",
                        "1.5",
                        "3"
                    ),
                    false,
                    false,
                    false
                )
            );

            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(body.has("project_uuid")).isFalse();
            assertThat(body.has("server_uuid")).isFalse();
            assertThat(body.has("environment_name")).isFalse();
            assertThat(body.has("environment_uuid")).isFalse();
            assertThat(body.has("destination_uuid")).isFalse();
            assertThat(body.has("autogenerate_domain")).isFalse();
            assertThat(body.path("docker_registry_image_name").asText()).isEqualTo("ghcr.io/example/runtime");
            assertThat(body.path("docker_registry_image_tag").asText()).isEqualTo("sha-123");
            assertThat(body.path("domains").asText()).isEqualTo("http://dep-123.example.test");
            assertThat(body.path("health_check_interval").asInt()).isEqualTo(10);
            assertThat(body.path("health_check_timeout").asInt()).isEqualTo(5);
            assertThat(body.path("health_check_retries").asInt()).isEqualTo(18);
            assertThat(body.path("health_check_start_period").asInt()).isEqualTo(180);
            assertThat(body.path("limits_memory").asText()).isEqualTo("2g");
            assertThat(body.path("limits_memory_swap").asText()).isEqualTo("2g");
            assertThat(body.path("limits_memory_reservation").asText()).isEqualTo("1g");
            assertThat(body.path("limits_cpus").asText()).isEqualTo("1.5");
            assertThat(body.path("limits_cpuset").asText()).isEqualTo("3");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void createPublicApplicationSendsFullGitUrlForCoolifyCreateValidation() throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        HttpServer server = createPublicApplicationServer(observedBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            String uuid = client.createPublicApplication(
                connection(server),
                new CoolifyCreatePublicApplicationRequest(
                    "project-uuid",
                    "server-uuid",
                    "staging",
                    "environment-uuid",
                    "example/repo",
                    "Platform-V8",
                    "dockerfile",
                    "/",
                    "/runtime/Dockerfile",
                    "8080",
                    "destination-uuid",
                    "runtime-dep-123",
                    "Managed by AI Fabric deployment dep-123",
                    "http://dep-123.example.test",
                    true,
                    "/actuator/health",
                    "8080",
                    false,
                    false,
                    false,
                    false
                )
            );

            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(uuid).isEqualTo("app-uuid");
            assertThat(body.path("git_repository").asText()).isEqualTo("https://github.com/example/repo");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void createPostgresDatabaseSendsCoolifyDatabaseShape() throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        HttpServer server = createPostgresDatabaseServer(observedBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            String uuid = client.createPostgresDatabase(
                connection(server),
                new CoolifyCreatePostgresDatabaseRequest(
                    "project-uuid",
                    "server-uuid",
                    "production",
                    "environment-uuid",
                    "destination-uuid",
                    "ai-fabric-runtime-postgres-dep-123",
                    "Durable runtime chat database",
                    "postgres:16-alpine",
                    "runtime_user",
                    "pg-password",
                    "runtime_chat",
                    false,
                    false,
                    new CoolifyDatabaseRuntimeSettings("512M", "768M", "256M", "0.250", "3")
                )
            );

            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(uuid).isEqualTo("database-uuid");
            assertThat(body.path("project_uuid").asText()).isEqualTo("project-uuid");
            assertThat(body.path("server_uuid").asText()).isEqualTo("server-uuid");
            assertThat(body.path("environment_name").asText()).isEqualTo("production");
            assertThat(body.path("environment_uuid").asText()).isEqualTo("environment-uuid");
            assertThat(body.path("destination_uuid").asText()).isEqualTo("destination-uuid");
            assertThat(body.path("name").asText()).isEqualTo("ai-fabric-runtime-postgres-dep-123");
            assertThat(body.path("image").asText()).isEqualTo("postgres:16-alpine");
            assertThat(body.path("postgres_user").asText()).isEqualTo("runtime_user");
            assertThat(body.path("postgres_password").asText()).isEqualTo("pg-password");
            assertThat(body.path("postgres_db").asText()).isEqualTo("runtime_chat");
            assertThat(body.path("is_public").asBoolean()).isFalse();
            assertThat(body.path("instant_deploy").asBoolean()).isFalse();
            assertThat(body.path("limits_memory").asText()).isEqualTo("512M");
            assertThat(body.path("limits_memory_swap").asText()).isEqualTo("768M");
            assertThat(body.path("limits_memory_reservation").asText()).isEqualTo("256M");
            assertThat(body.path("limits_cpus").asText()).isEqualTo("0.250");
            assertThat(body.path("limits_cpuset").asText()).isEqualTo("3");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updatePostgresDatabaseSendsRuntimeLimits() throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        HttpServer server = updatePostgresDatabaseServer(observedBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);
            client.updatePostgresDatabase(connection(server), "database-uuid",
                new CoolifyCreatePostgresDatabaseRequest(
                    "project", "server", "production", "environment", "destination", "database",
                    "Managed database", "postgres:16-alpine", "runtime_user", "private", "runtime_chat",
                    false, false, new CoolifyDatabaseRuntimeSettings("512M", null, null, "0.250", null)
                ));

            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(body.path("limits_memory").asText()).isEqualTo("512M");
            assertThat(body.path("limits_cpus").asText()).isEqualTo("0.250");
            assertThat(body.has("project_uuid")).isFalse();
            assertThat(body.has("postgres_password")).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void projectAndEnvironmentEndpointsUseCoolifyApiShape() throws Exception {
        AtomicReference<String> observedProjectBody = new AtomicReference<>();
        AtomicReference<String> observedEnvironmentBody = new AtomicReference<>();
        HttpServer server = projectEnvironmentServer(observedProjectBody, observedEnvironmentBody);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);
            CoolifyConnection connection = connection(server);

            assertThat(client.listProjects(connection))
                .extracting(CoolifyProjectSummary::uuid)
                .containsExactly("project-uuid");
            assertThat(client.createProject(connection, "customer-acme", "Managed project"))
                .isEqualTo("created-project-uuid");
            JsonNode projectBody = objectMapper.readTree(observedProjectBody.get());
            assertThat(projectBody.path("name").asText()).isEqualTo("customer-acme");
            assertThat(projectBody.path("description").asText()).isEqualTo("Managed project");

            assertThat(client.listEnvironments(connection, "project-uuid"))
                .extracting(CoolifyEnvironmentSummary::name)
                .containsExactly("staging");
            assertThat(client.getEnvironment(connection, "project-uuid", "staging"))
                .get()
                .extracting(CoolifyEnvironmentSummary::uuid)
                .isEqualTo("environment-uuid");
            assertThat(client.createEnvironment(connection, "project-uuid", "production"))
                .isEqualTo("created-environment-uuid");
            JsonNode environmentBody = objectMapper.readTree(observedEnvironmentBody.get());
            assertThat(environmentBody.path("name").asText()).isEqualTo("production");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateEnvironmentVariablesWritesPreviewRowsIndividually() throws Exception {
        AtomicReference<String> observedBulkBody = new AtomicReference<>();
        AtomicReference<String> observedPreviewBody = new AtomicReference<>();
        AtomicInteger bulkRequests = new AtomicInteger();
        AtomicInteger previewRequests = new AtomicInteger();
        HttpServer server = environmentServer(observedBulkBody, observedPreviewBody, bulkRequests, previewRequests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            int updated = client.updateEnvironmentVariables(
                connection(server),
                "app-uuid",
                List.of(
                    new CoolifyEnvVar("PLATFORM_DEPLOYMENT_VERSION_ID", "ver-new", false, true, false, false),
                    new CoolifyEnvVar("PLATFORM_DEPLOYMENT_VERSION_ID", "ver-new", true, true, false, false)
                )
            );

            assertThat(updated).isEqualTo(2);
            assertThat(bulkRequests.get()).isEqualTo(1);
            assertThat(previewRequests.get()).isEqualTo(1);

            JsonNode bulkBody = objectMapper.readTree(observedBulkBody.get());
            assertThat(bulkBody.path("data")).hasSize(1);
            assertThat(bulkBody.path("data").get(0).path("key").asText()).isEqualTo("PLATFORM_DEPLOYMENT_VERSION_ID");
            assertThat(bulkBody.path("data").get(0).path("value").asText()).isEqualTo("ver-new");
            assertThat(bulkBody.path("data").get(0).path("is_preview").asBoolean()).isFalse();
            assertThat(bulkBody.path("data").get(0).path("is_buildtime").asBoolean()).isFalse();
            assertThat(bulkBody.path("data").get(0).path("is_runtime").asBoolean()).isTrue();

            JsonNode previewBody = objectMapper.readTree(observedPreviewBody.get());
            assertThat(previewBody.path("key").asText()).isEqualTo("PLATFORM_DEPLOYMENT_VERSION_ID");
            assertThat(previewBody.path("value").asText()).isEqualTo("ver-new");
            assertThat(previewBody.path("is_preview").asBoolean()).isTrue();
            assertThat(previewBody.path("is_buildtime").asBoolean()).isFalse();
            assertThat(previewBody.path("is_runtime").asBoolean()).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateEnvironmentVariablesSkipsRowsThatAlreadyMatch() throws Exception {
        AtomicInteger getRequests = new AtomicInteger();
        AtomicInteger writeRequests = new AtomicInteger();
        HttpServer server = matchingEnvironmentServer(getRequests, writeRequests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            int updated = client.updateEnvironmentVariables(
                connection(server),
                "app-uuid",
                List.of(
                    new CoolifyEnvVar("PLATFORM_DEPLOYMENT_VERSION_ID", "ver-current", false, true, false, false),
                    new CoolifyEnvVar("PLATFORM_DEPLOYMENT_VERSION_ID", "ver-current", true, true, false, false),
                    new CoolifyEnvVar("CONNECTOR_API_KEY", "managed-secret", false, true, false, true),
                    new CoolifyEnvVar("CONNECTOR_API_KEY", "managed-secret", true, true, false, true)
                )
            );

            assertThat(updated).isZero();
            assertThat(getRequests).hasValue(1);
            assertThat(writeRequests).hasValue(0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateEnvironmentVariablesCreatesMissingAndRotatedPreviewSecretsThenBecomesANoop() throws Exception {
        List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        HttpServer server = reconcilingEnvironmentServer("""
            [{"uuid":"old-preview","key":"SECRET","value":"old","is_preview":true,
              "is_literal":true,"is_multiline":false,"is_shown_once":true,"is_buildtime":false,"is_runtime":true}]
            """, requests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);
            List<CoolifyEnvVar> desired = List.of(
                new CoolifyEnvVar("SECRET", "new", true, true, false, true),
                new CoolifyEnvVar("EMPTY", "", true, true, false, false)
            );

            assertThat(client.updateEnvironmentVariables(connection(server), "app-uuid", desired)).isEqualTo(2);
            assertThat(requests).containsExactly("GET", "DELETE old-preview", "GET", "POST SECRET", "POST EMPTY", "GET");
            requests.clear();
            assertThat(client.updateEnvironmentVariables(connection(server), "app-uuid", desired)).isZero();
            assertThat(requests).containsExactly("GET");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateEnvironmentVariablesUpdatesFlagsWithoutDeletingAnUnchangedSecretValue() throws Exception {
        List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        HttpServer server = reconcilingEnvironmentServer("""
            [{"uuid":"preview","key":"SECRET","value":"  exact-value  ","is_preview":true,
              "is_literal":false,"is_multiline":false,"is_shown_once":true,"is_buildtime":true,"is_runtime":false}]
            """, requests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);
            List<CoolifyEnvVar> desired = List.of(
                new CoolifyEnvVar("SECRET", "  exact-value  ", true, true, false, true)
            );

            assertThat(client.updateEnvironmentVariables(connection(server), "app-uuid", desired)).isEqualTo(1);
            assertThat(requests).containsExactly("GET", "GET", "PATCH SECRET", "GET");
            requests.clear();
            assertThat(client.updateEnvironmentVariables(connection(server), "app-uuid", desired)).isZero();
            assertThat(requests).containsExactly("GET");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void updateEnvironmentVariablesReconcilesPreviewRowsAutomaticallyCreatedByBulkUpdate() throws Exception {
        List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        HttpServer server = reconcilingEnvironmentServer("[]", requests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);
            List<CoolifyEnvVar> desired = List.of(
                new CoolifyEnvVar("NEW_KEY", "runtime-value", false, true, false, false),
                new CoolifyEnvVar("NEW_KEY", "preview-value", true, true, false, false)
            );
            assertThat(client.updateEnvironmentVariables(connection(server), "app-uuid", desired)).isEqualTo(2);
            assertThat(requests).containsExactly("GET", "PATCH BULK", "GET", "PATCH NEW_KEY", "GET");
            requests.clear();
            assertThat(client.updateEnvironmentVariables(connection(server), "app-uuid", desired)).isZero();
            assertThat(requests).containsExactly("GET");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void documentRetryRejectsRemainingPreviewCredentialsWithoutModifyingTheController() throws Exception {
        var server=HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var rows=new AtomicReference<>("[{\"key\":\"SAFE\"}]");
        var writes=new AtomicInteger();
        server.createContext("/api/v1/applications/app/envs",exchange->{
            if (!"GET".equals(exchange.getRequestMethod())) writes.incrementAndGet();
            sendJson(exchange,200,rows.get());
        });
        server.start();
        try {
            var client=new CoolifyApiClient(objectMapper);
            Runnable verify=()->client.requireEnvironmentAbsent(connection(server),"app",java.util.Set.of("TEMP_KEY"));
            verify.run();
            for (var invalid:List.of("[]","[{}]","[{\"key\":\"SAFE\"},{\"is_preview\":true,\"key\":\"TEMP_KEY\"}]")) {
                rows.set(invalid);
                assertThatThrownBy(verify::run).isInstanceOf(CoolifyApiException.class);
            }
            assertThat(writes.get()).isZero();
        } finally { server.stop(0); }
    }

    @Test
    void reviewedHiddenKeysUseOnePatchAndRejectMissingOrDuplicateVariants() throws Exception {
        var server=HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var runtime="{\"uuid\":\"a\",\"key\":\"KEY\",\"is_shown_once\":true,\"is_literal\":true,\"is_preview\":false}";
        var preview=runtime.replace("\"a\"","\"b\"").replace("false","true");
        var inventory=new AtomicReference<>("["+runtime+","+preview+"]");
        var writes = new AtomicInteger();
        server.createContext("/api/v1/applications/app/envs", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) sendJson(exchange,200,inventory.get());
            else if ("PATCH".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getPath().endsWith("/bulk")) {
                var body=objectMapper.readTree(exchange.getRequestBody()).get("data");
                writes.incrementAndGet();
                sendJson(exchange,200,body.toString());
            } else sendJson(exchange,403,"{}");
        });
        server.start();
        try {
            var client=new CoolifyApiClient(objectMapper);
            var values=List.of(new CoolifyEnvVar("KEY","new",false,true,false,true),
                new CoolifyEnvVar("KEY","new",true,true,false,true));
            assertThat(client.replaceReviewedEnvironment(connection(server),"app",values)).isEqualTo(2);
            inventory.set("["+runtime+","+runtime+"]");
            assertThatThrownBy(()->client.replaceReviewedEnvironment(connection(server),"app",values))
                .hasMessageContaining("Conflicting");
            assertThat(writes.get()).isEqualTo(1);
            inventory.set("["+runtime+"]");
            assertThatThrownBy(()->client.replaceReviewedEnvironment(connection(server),"app",values))
                .hasMessageContaining("Missing");
        } finally { server.stop(0); }
    }

    @Test
    void embeddedUpgradeWritesRedactedSettingsWithoutDeletingOrWeakeningThem() throws Exception {
        var server = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var hidden = "{\"uuid\":\"secret\",\"key\":\"KEY\",\"is_shown_once\":true,\"is_literal\":true}";
        var selector = "{\"uuid\":\"mode\",\"key\":\"LOOMAI_CONNECTOR_PLACEMENT\",\"value\":\"EMBEDDED\",\"is_literal\":true}";
        var rows = new AtomicReference<>("[" + hidden + "," + selector + "]");
        var writes = new AtomicInteger();
        var deletes = new AtomicInteger();
        server.createContext("/api/v1/applications/app/envs", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) sendJson(exchange, 200, rows.get());
            else if ("PATCH".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getPath().endsWith("/bulk")) {
                writes.incrementAndGet();
                sendJson(exchange, 200, objectMapper.readTree(exchange.getRequestBody()).get("data").toString());
            } else {
                if ("DELETE".equals(exchange.getRequestMethod())) deletes.incrementAndGet();
                sendJson(exchange, 403, "{}");
            }
        });
        server.start();
        try {
            var client = new CoolifyApiClient(objectMapper);
            var values = List.of(new CoolifyEnvVar(ConnectorPlacement.SELECTOR, "EMBEDDED", false, true, false, false),
                new CoolifyEnvVar("KEY", "new", false, true, false, true));
            assertThat(client.updateEnvironmentVariables(connection(server), "app", values)).isEqualTo(2);
            rows.set("[" + hidden + "," + hidden + "," + selector + "]");
            assertThatThrownBy(() -> client.updateEnvironmentVariables(connection(server), "app", values))
                .hasMessageContaining("Conflicting");
            assertThat(writes.get()).isEqualTo(1);
            assertThat(deletes.get()).isZero();
        } finally { server.stop(0); }
    }

    @Test
    void updateEnvironmentVariablesReplacesOnlyStaleShownOnceSecretsBeforeUpsert() throws Exception {
        AtomicInteger deleteRequests = new AtomicInteger();
        AtomicReference<String> deletedPath = new AtomicReference<>();
        AtomicReference<String> observedBulkBody = new AtomicReference<>();
        AtomicReference<String> observedPreviewBody = new AtomicReference<>();
        HttpServer server = shownOnceEnvironmentServer(
            deleteRequests,
            deletedPath,
            observedBulkBody,
            observedPreviewBody
        );
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            int updated = client.updateEnvironmentVariables(
                connection(server),
                "app-uuid",
                List.of(
                    new CoolifyEnvVar("CONNECTOR_API_KEY", "managed-secret", false, true, false, true),
                    new CoolifyEnvVar("CONNECTOR_API_KEY", "managed-secret", true, true, false, true)
                )
            );

            assertThat(updated).isEqualTo(1);
            assertThat(deleteRequests).hasValue(1);
            assertThat(deletedPath).hasValue("/api/v1/applications/app-uuid/envs/env-stale");
            JsonNode bulkBody = objectMapper.readTree(observedBulkBody.get());
            assertThat(bulkBody.path("data").get(0).path("value").asText()).isEqualTo("managed-secret");
            assertThat(bulkBody.path("data").get(0).path("is_shown_once").asBoolean()).isTrue();
            assertThat(observedPreviewBody.get()).isNull();
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"4.0.0", "4.7.8", "4.7.10"})
    void reconcilesTheExactPersistentDirectoryStorageIdempotently(String version) throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        AtomicInteger getRequests = new AtomicInteger();
        AtomicInteger postRequests = new AtomicInteger();
        HttpServer server = storageServer(observedBody, getRequests, postRequests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            CoolifyApplicationStorageSummary created = client.reconcilePersistentDirectoryStorage(
                connection(server, version),
                "app-uuid",
                "loomai-documents-dep-docs-profile-staging",
                "/srv/loomai/document-sources/dep-docs/profile-staging",
                "/app/document-sources"
            );
            CoolifyApplicationStorageSummary reused = client.reconcilePersistentDirectoryStorage(
                connection(server, version),
                "app-uuid",
                "loomai-documents-dep-docs-profile-staging",
                "/srv/loomai/document-sources/dep-docs/profile-staging",
                "/app/document-sources"
            );

            assertThat(created.uuid()).isEqualTo("storage-uuid");
            assertThat(reused.uuid()).isEqualTo("storage-uuid");
            assertThat(postRequests).hasValue(1);
            assertThat(getRequests.get()).isGreaterThanOrEqualTo(3);
            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(body.path("type").asText()).isEqualTo("persistent");
            assertThat(body.path("name").asText()).isEqualTo("loomai-documents-dep-docs-profile-staging");
            assertThat(body.path("host_path").asText())
                .isEqualTo("/srv/loomai/document-sources/dep-docs/profile-staging");
            assertThat(body.path("mount_path").asText()).isEqualTo("/app/document-sources");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void reconcilesPinned479DirectoryStorageUsingTheNativeFileContractIdempotently() throws Exception {
        var observedBody = new AtomicReference<JsonNode>();
        var postRequests = new AtomicInteger();
        var inventory = new AtomicReference<JsonNode>(objectMapper.readTree("{\"persistent_storages\":[],\"file_storages\":[]}"));
        HttpServer server = directoryStorageServer(inventory, observedBody, postRequests, directoryStorageInventory("file"), 201);
        try {
            var client = new CoolifyApiClient(objectMapper);
            var connection = connection(server, "4.7.9");
            var created = client.reconcilePersistentDirectoryStorage(connection, "app-uuid", "owned-directory",
                "/srv/loomai/document-sources/dep-docs/profile-staging", "/app/document-sources");
            var reused = client.reconcilePersistentDirectoryStorage(connection, "app-uuid", "owned-directory",
                "/srv/loomai/document-sources/dep-docs/profile-staging", "/app/document-sources");

            assertThat(created.uuid()).isEqualTo("directory-uuid");
            assertThat(created.type()).isEqualTo("file");
            assertThat(created.directory()).isTrue();
            assertThat(created.hostPath()).isEqualTo("/srv/loomai/document-sources/dep-docs/profile-staging");
            assertThat(reused).isEqualTo(created);
            assertThat(postRequests).hasValue(1);
            assertThat(observedBody.get()).isEqualTo(objectMapper.readTree("""
                {"type":"file","is_directory":true,
                 "fs_path":"/srv/loomai/document-sources/dep-docs/profile-staging","mount_path":"/app/document-sources"}
                """));
        } finally { server.stop(0); }
    }

    @ParameterizedTest
    @CsvSource({"4.0.0,persistent", "4.7.9,persistent", "4.0.0,file", "4.7.9,file"})
    void reusesExactLegacyOrModernDirectoryStorageWithoutChangingItsType(String version, String type) throws Exception {
        var observedBody = new AtomicReference<JsonNode>();
        var postRequests = new AtomicInteger();
        var inventory = new AtomicReference<JsonNode>(directoryStorageInventory(type));
        HttpServer server = directoryStorageServer(inventory, observedBody, postRequests, null, 201);
        try {
            var result = new CoolifyApiClient(objectMapper).reconcilePersistentDirectoryStorage(connection(server, version),
                "app-uuid", "owned-directory", "/srv/loomai/document-sources/dep-docs/profile-staging", "/app/document-sources");
            assertThat(result.uuid()).isEqualTo("directory-uuid");
            assertThat(result.type()).isEqualTo(type);
            assertThat(result.directory()).isEqualTo("file".equals(type));
            assertThat(result.raw()).isEqualTo(inventory.get().path(type + "_storages").get(0));
            assertThat(postRequests).hasValue(0);
            assertThat(observedBody.get()).isNull();
        } finally { server.stop(0); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"different-directory", "regular-file", "host-file", "named-volume", "different-legacy-bind"})
    void rejectsConflictingDirectoryMountsWithoutWriting(String conflict) throws Exception {
        var observedBody = new AtomicReference<JsonNode>();
        var postRequests = new AtomicInteger();
        var existing = directoryStorageInventory(conflict.contains("legacy") || conflict.equals("named-volume") ? "persistent" : "file");
        var rows = existing.path(conflict.contains("legacy") || conflict.equals("named-volume") ? "persistent_storages" : "file_storages");
        var row = (ObjectNode) rows.get(0);
        switch (conflict) {
            case "different-directory" -> row.put("fs_path", "/srv/other-owner");
            case "regular-file" -> row.put("is_directory", false);
            case "host-file" -> row.put("is_host_file", true);
            case "named-volume" -> row.remove("host_path");
            case "different-legacy-bind" -> row.put("host_path", "/srv/other-owner");
            default -> throw new AssertionError("Unknown directory conflict");
        }
        HttpServer server = directoryStorageServer(new AtomicReference<>(existing), observedBody, postRequests, null, 201);
        try {
            assertThatThrownBy(() -> new CoolifyApiClient(objectMapper).reconcilePersistentDirectoryStorage(connection(server, "4.7.9"),
                "app-uuid", "owned-directory", "/srv/loomai/document-sources/dep-docs/profile-staging", "/app/document-sources"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already has a different storage mapped");
            assertThat(postRequests).hasValue(0);
        } finally { server.stop(0); }
    }

    @Test
    void directoryCreationRequiresExactDirectoryReadback() throws Exception {
        var observedBody = new AtomicReference<JsonNode>();
        var postRequests = new AtomicInteger();
        var inventory = new AtomicReference<JsonNode>(objectMapper.readTree("{\"persistent_storages\":[],\"file_storages\":[]}"));
        var wrongStorage = directoryStorageInventory("file");
        ((ObjectNode) wrongStorage.path("file_storages").get(0)).put("is_directory", false);
        HttpServer server = directoryStorageServer(inventory, observedBody, postRequests, wrongStorage, 201);
        try {
            assertThatThrownBy(() -> new CoolifyApiClient(objectMapper).reconcilePersistentDirectoryStorage(connection(server, "4.7.9"),
                "app-uuid", "owned-directory", "/srv/loomai/document-sources/dep-docs/profile-staging", "/app/document-sources"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("did not expose the reconciled document source storage mapping");
            assertThat(postRequests).hasValue(1);
        } finally { server.stop(0); }
    }

    @Test
    void directoryCreationDoesNotRetryOrFallBackAfterOutsideHostPathPolicyDenial() throws Exception {
        var observedBody = new AtomicReference<JsonNode>();
        var postRequests = new AtomicInteger();
        var inventory = new AtomicReference<JsonNode>(objectMapper.readTree("{\"persistent_storages\":[],\"file_storages\":[]}"));
        HttpServer server = directoryStorageServer(inventory, observedBody, postRequests, null, 403);
        try {
            assertThatThrownBy(() -> new CoolifyApiClient(objectMapper).reconcilePersistentDirectoryStorage(connection(server, "4.7.9"),
                "app-uuid", "owned-directory", "/srv/loomai/document-sources/dep-docs/profile-staging", "/app/document-sources"))
                .isInstanceOfSatisfying(CoolifyApiException.class, failure -> {
                    assertThat(failure.statusCode()).isEqualTo(403);
                    assertThat(failure.path()).isEqualTo("/applications/app-uuid/storages");
                });
            assertThat(observedBody.get().path("fs_path").asText()).isEqualTo("/srv/loomai/document-sources/dep-docs/profile-staging");
            assertThat(postRequests).hasValue(1);
            assertThat(inventory.get().path("file_storages")).isEmpty();
        } finally { server.stop(0); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"4.0.0", "4.7.9"})
    void reconcilesTheExactPersistentVolumeStorageIdempotently(String version) throws Exception {
        AtomicReference<String> observedBody = new AtomicReference<>();
        AtomicInteger getRequests = new AtomicInteger();
        AtomicInteger postRequests = new AtomicInteger();
        HttpServer server = volumeStorageServer(observedBody, getRequests, postRequests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            CoolifyApplicationStorageSummary created = client.reconcilePersistentVolumeStorage(
                connection(server, version),
                "app-uuid",
                "loomai-runtime-data-dep-123-profile-staging",
                "/app/data"
            );
            CoolifyApplicationStorageSummary reused = client.reconcilePersistentVolumeStorage(
                connection(server, version),
                "app-uuid",
                "loomai-runtime-data-dep-123-profile-staging",
                "/app/data"
            );

            assertThat(created.uuid()).isEqualTo("volume-uuid");
            assertThat(reused.uuid()).isEqualTo("volume-uuid");
            assertThat(postRequests).hasValue(1);
            assertThat(getRequests.get()).isGreaterThanOrEqualTo(3);
            JsonNode body = objectMapper.readTree(observedBody.get());
            assertThat(body.path("type").asText()).isEqualTo("persistent");
            assertThat(body.path("name").asText()).isEqualTo("loomai-runtime-data-dep-123-profile-staging");
            assertThat(body.path("mount_path").asText()).isEqualTo("/app/data");
            assertThat(body.has("host_path")).isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void listsDatabasePersistentStorageWithItsProviderIdentity() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/databases/database-uuid/storages", exchange -> sendJson(exchange, 200, """
            {
              "persistent_storages": [{
                "uuid": "database-storage-uuid",
                "name": "database-volume",
                "host_path": null,
                "mount_path": "/var/lib/postgresql/data"
              }],
              "file_storages": []
            }
            """));
        server.start();
        try {
            assertThat(new CoolifyApiClient(objectMapper).listDatabaseStorages(connection(server), "database-uuid"))
                .singleElement()
                .satisfies(storage -> {
                    assertThat(storage.uuid()).isEqualTo("database-storage-uuid");
                    assertThat(storage.name()).isEqualTo("database-volume");
                    assertThat(storage.mountPath()).isEqualTo("/var/lib/postgresql/data");
                });
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings={"{}","[]","{\"persistent_storages\":null,\"file_storages\":[]}",
        "{\"persistent_storages\":[],\"file_storages\":{}}"})
    void malformedStorageInventoryNeverMeansNoAttachedStorage(String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/applications/app-uuid/storages",exchange -> sendJson(exchange,200,body));
        server.createContext("/api/v1/databases/database-uuid/storages",exchange -> sendJson(exchange,200,body));
        server.start();
        try {
            var client = new CoolifyApiClient(objectMapper);
            assertThatThrownBy(() -> client.listApplicationStorages(connection(server),"app-uuid"))
                .isInstanceOf(CoolifyApiException.class).hasMessageContaining("storage inventory is malformed");
            assertThatThrownBy(() -> client.listDatabaseStorages(connection(server),"database-uuid"))
                .isInstanceOf(CoolifyApiException.class).hasMessageContaining("storage inventory is malformed");
        } finally { server.stop(0); }
    }

    @Test
    void updateEnvironmentVariablesDeletesOlderDuplicateRuntimeRowsForUpdatedKeys() throws Exception {
        AtomicInteger deleteRequests = new AtomicInteger();
        AtomicReference<String> deletedPath = new AtomicReference<>();
        HttpServer server = environmentDuplicateServer(deleteRequests, deletedPath);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            int updated = client.updateEnvironmentVariables(
                connection(server),
                "app-uuid",
                List.of(new CoolifyEnvVar(
                    "SHOPIFY_BRIDGE_PUBLIC_BASE_URL",
                    "https://bridge.example",
                    false,
                    true,
                    false,
                    false
                ))
            );

            assertThat(updated).isZero();
            assertThat(deleteRequests.get()).isEqualTo(1);
            assertThat(deletedPath.get()).isEqualTo("/api/v1/applications/app-uuid/envs/env-old");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void deleteEnvironmentVariablesByKeyRemovesEveryMatchingStandardAndPreviewRow() throws Exception {
        AtomicInteger deleteRequests = new AtomicInteger();
        List<String> deletedPaths = new java.util.concurrent.CopyOnWriteArrayList<>();
        HttpServer server = environmentBootstrapCleanupServer(deleteRequests, deletedPaths);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            int deleted = client.deleteEnvironmentVariablesByKey(
                connection(server),
                "app-uuid",
                Set.of("REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD", "REST_CONNECTOR_BOOTSTRAP_JDBC_USERNAME")
            );

            assertThat(deleted).isEqualTo(3);
            assertThat(deleteRequests).hasValue(3);
            assertThat(deletedPaths).containsExactlyInAnyOrder(
                "/api/v1/applications/app-uuid/envs/env-password",
                "/api/v1/applications/app-uuid/envs/env-password-preview",
                "/api/v1/applications/app-uuid/envs/env-username"
            );
        } finally {
            server.stop(0);
        }
    }

    @Test
    void deleteEnvironmentVariablesByKeyFailsWhenCoolifyStillReturnsBootstrapRows() throws Exception {
        HttpServer server = environmentBootstrapCleanupUnverifiedServer();
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            assertThatThrownBy(() -> client.deleteEnvironmentVariablesByKey(
                connection(server),
                "app-uuid",
                Set.of("REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD")
            ))
                .isInstanceOf(CoolifyApiException.class)
                .hasMessageContaining("could not be verified");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void deleteEnvironmentVariablesByKeyFailsWhenExpectedBootstrapKeyIsMissing() throws Exception {
        HttpServer server = environmentBootstrapCleanupUnverifiedServer();
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            assertThatThrownBy(() -> client.deleteEnvironmentVariablesByKey(
                connection(server),
                "app-uuid",
                Set.of(
                    "REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD",
                    "REST_CONNECTOR_BOOTSTRAP_JDBC_USERNAME"
                )
            ))
                .isInstanceOf(CoolifyApiException.class)
                .hasMessageContaining("every expected credential key");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void obsoleteFeatureCleanupPreservesDesiredAndUnownedKeysAndIsIdempotent() throws Exception {
        var deletedPaths = new java.util.concurrent.CopyOnWriteArrayList<String>();
        HttpServer server = featureCleanupServer(deletedPaths, false, 0, "");
        try {
            var client = new CoolifyApiClient(objectMapper);
            var desired = Set.of("AI_INFRASTRUCTURE_RAG_RETRIEVALPROFILE_MODE");
            assertThat(client.deleteObsoleteEnvironmentVariables(connection(server), "app-uuid",
                KnowledgeRetrievalSettings.managedEnvironmentKeys(), desired)).isEqualTo(2);
            assertThat(deletedPaths).containsExactlyInAnyOrder(
                "/api/v1/applications/app-uuid/envs/obsolete-standard",
                "/api/v1/applications/app-uuid/envs/obsolete-preview");
            assertThat(client.deleteObsoleteEnvironmentVariables(connection(server), "app-uuid",
                KnowledgeRetrievalSettings.managedEnvironmentKeys(), desired)).isZero();
            assertThat(deletedPaths).hasSize(2);
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @CsvSource({"1,{}", "1,null", "3,{}", "3,null"})
    void obsoleteFeatureCleanupRequiresReadableInventoryAndVerifiedReadback(int invalidRead, String response) throws Exception {
        var deletedPaths = new java.util.concurrent.CopyOnWriteArrayList<String>();
        HttpServer server = featureCleanupServer(deletedPaths, false, invalidRead, response);
        try {
            assertThatThrownBy(() -> new CoolifyApiClient(objectMapper).deleteObsoleteEnvironmentVariables(
                connection(server), "app-uuid", Set.of("LOOMAI_RERANKING_API_KEY"), Set.of()))
                .isInstanceOf(CoolifyApiException.class)
                .hasMessageContaining(invalidRead == 1 ? "inventory is unavailable" : "readback is unavailable");
            assertThat(deletedPaths).hasSize(invalidRead == 1 ? 0 : 2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void obsoleteFeatureCleanupRejectsUnverifiedRemoval() throws Exception {
        var deletedPaths = new java.util.concurrent.CopyOnWriteArrayList<String>();
        HttpServer server = featureCleanupServer(deletedPaths, true, 0, "");
        try {
            assertThatThrownBy(() -> new CoolifyApiClient(objectMapper).deleteObsoleteEnvironmentVariables(
                connection(server), "app-uuid", Set.of("LOOMAI_RERANKING_API_KEY"), Set.of()))
                .isInstanceOf(CoolifyApiException.class).hasMessageContaining("could not be verified");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void obsoleteFeatureCleanupRequiresExplicitOwnershipAndDesiredKeys() {
        var client = new CoolifyApiClient(objectMapper);
        assertThatThrownBy(() -> client.deleteObsoleteEnvironmentVariables(null, "app", null, Set.of()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.deleteObsoleteEnvironmentVariables(null, "app", Set.of(), null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(client.deleteObsoleteEnvironmentVariables(null, "app", Set.of(), Set.of())).isZero();
    }

    @Test
    void logsRetriesTransientRateLimitResponses() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = logsRateLimitServer(requests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            String logs = client.logs(connection(server), "app-uuid", 50);

            assertThat(logs).contains("Bridge started");
            assertThat(requests.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void logsRetriesBeyondThePreviousRateLimitAttemptCeiling() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = logsExtendedRateLimitServer(requests);
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            String logs = client.logs(connection(server), "app-uuid", 50);

            assertThat(logs).contains("Recovered after rate limit window");
            assertThat(requests.get()).isEqualTo(7);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void getDeploymentReadsCoolifyDeploymentStatusByUuid() throws Exception {
        HttpServer server = deploymentServer();
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            CoolifyDeploymentSummary deployment = client.getDeployment(connection(server), "deploy-uuid")
                .orElseThrow();

            assertThat(deployment.deploymentUuid()).isEqualTo("deploy-uuid");
            assertThat(deployment.applicationName()).isEqualTo("runtime-dep-123");
            assertThat(deployment.applicationUuid()).isEqualTo("app-uuid");
            assertThat(deployment.status()).isEqualTo("finished");
            assertThat(deployment.finishedAt()).isEqualTo("2026-05-05T18:28:52.000000Z");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void placementPreflightReadsConfiguredServerAndDestination() throws Exception {
        HttpServer server = serverDestinationServer();
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);
            CoolifyConnection connection = connection(server);

            JsonNode coolifyServer = client.getServer(connection, "server-uuid");
            JsonNode destination = client.getDestination(connection, "destination-uuid");

            assertThat(coolifyServer.path("name").asText()).isEqualTo("behavior-worker");
            assertThat(coolifyServer.path("settings").path("is_reachable").asBoolean()).isTrue();
            assertThat(destination.path("server_uuid").asText()).isEqualTo("server-uuid");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void placementPreflightFallsBackToResourceInventoryForCoolifyWithoutDestinationEndpoints() throws Exception {
        HttpServer server = destinationResourceFallbackServer();
        try {
            CoolifyApiClient client = new CoolifyApiClient(objectMapper);

            CoolifyDestinationPlacement placement = client.resolveDestinationPlacement(
                connection(server),
                "server-uuid",
                "destination-uuid"
            ).orElseThrow();

            assertThat(placement.destinationUuid()).isEqualTo("destination-uuid");
            assertThat(placement.serverUuid()).isEqualTo("server-uuid");
            assertThat(placement.verificationSource()).isEqualTo("RESOURCE_INVENTORY");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void transportFailuresUseCoolifyUpstreamExceptionContract() {
        CoolifyApiClient client = new CoolifyApiClient(objectMapper);

        assertThatThrownBy(() -> client.version(connection("http://127.0.0.1:1")))
            .isInstanceOfSatisfying(CoolifyApiException.class, exception -> {
                assertThat(exception.statusCode()).isEqualTo(502);
                assertThat(exception.path()).isEqualTo("/version");
                assertThat(exception).hasMessageContaining("Coolify API transport failed");
            });
    }

    private HttpServer patchServer(AtomicReference<String> observedBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid", exchange -> {
            if (!"PATCH".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"uuid\":\"app-uuid\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer createPublicApplicationServer(AtomicReference<String> observedBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/public", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 201, "{\"uuid\":\"app-uuid\"}");
        });
        server.start();
        return server;
    }

    private HttpServer createPostgresDatabaseServer(AtomicReference<String> observedBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/databases/postgresql", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 201, "{\"uuid\":\"database-uuid\"}");
        });
        server.start();
        return server;
    }

    private HttpServer updatePostgresDatabaseServer(AtomicReference<String> observedBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/databases/database-uuid", exchange -> {
            if (!"PATCH".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 200, "{\"uuid\":\"database-uuid\"}");
        });
        server.start();
        return server;
    }

    private HttpServer environmentServer(AtomicReference<String> observedBulkBody,
                                         AtomicReference<String> observedPreviewBody,
                                         AtomicInteger bulkRequests,
                                         AtomicInteger previewRequests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs/bulk", exchange -> {
            if (!"PATCH".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            bulkRequests.incrementAndGet();
            observedBulkBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 201, """
                [
                  {
                    "uuid": "env-standard",
                    "key": "PLATFORM_DEPLOYMENT_VERSION_ID",
                    "value": "ver-new",
                    "is_preview": false
                  }
                ]
                """);
        });
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                String runtimeValue = bulkRequests.get() == 0 ? "ver-old" : "ver-new";
                String previewValue = previewRequests.get() == 0 ? "ver-old" : "ver-new";
                sendJson(exchange, 200, """
                    [
                      {
                        "uuid": "env-standard",
                        "key": "PLATFORM_DEPLOYMENT_VERSION_ID",
                        "value": "%s",
                        "is_preview": false,
                        "is_literal": true,
                        "is_multiline": false,
                        "is_shown_once": false,
                        "is_buildtime": false,
                        "is_runtime": true,
                        "updated_at": "2026-05-06T20:00:00.000000Z"
                      },
                      {
                        "uuid": "env-preview",
                        "key": "PLATFORM_DEPLOYMENT_VERSION_ID",
                        "value": "%s",
                        "is_preview": true,
                        "is_literal": true,
                        "is_multiline": false,
                        "is_shown_once": false,
                        "is_buildtime": false,
                        "is_runtime": true,
                        "updated_at": "2026-05-06T20:00:01.000000Z"
                      }
                    ]
                    """.formatted(runtimeValue, previewValue));
                return;
            }
            if (!"PATCH".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            previewRequests.incrementAndGet();
            observedPreviewBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 201, """
                {
                  "uuid": "env-preview",
                  "key": "PLATFORM_DEPLOYMENT_VERSION_ID",
                  "value": "ver-new",
                  "is_preview": true
                }
                """);
        });
        server.start();
        return server;
    }

    private HttpServer matchingEnvironmentServer(
        AtomicInteger getRequests,
        AtomicInteger writeRequests
    ) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs/bulk", exchange -> {
            writeRequests.incrementAndGet();
            sendJson(exchange, 201, "[]");
        });
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                getRequests.incrementAndGet();
                sendJson(exchange, 200, """
                    [
                      {"uuid":"env-version","key":"PLATFORM_DEPLOYMENT_VERSION_ID","value":"ver-current","is_preview":false,"is_literal":true,"is_multiline":false,"is_shown_once":false,"is_buildtime":false,"is_runtime":true},
                      {"uuid":"env-version-preview","key":"PLATFORM_DEPLOYMENT_VERSION_ID","value":"ver-current","is_preview":true,"is_literal":true,"is_multiline":false,"is_shown_once":false,"is_buildtime":false,"is_runtime":true},
                      {"uuid":"env-secret","key":"CONNECTOR_API_KEY","value":"managed-secret","is_preview":false,"is_literal":true,"is_multiline":false,"is_shown_once":true,"is_buildtime":false,"is_runtime":true},
                      {"uuid":"env-secret-preview","key":"CONNECTOR_API_KEY","value":"managed-secret","is_preview":true,"is_literal":true,"is_multiline":false,"is_shown_once":true,"is_buildtime":false,"is_runtime":true}
                    ]
                    """);
                return;
            }
            writeRequests.incrementAndGet();
            sendJson(exchange, 201, "{}");
        });
        server.start();
        return server;
    }

    private HttpServer reconcilingEnvironmentServer(String initialRows, List<String> requests) throws IOException {
        AtomicReference<JsonNode> rows = new AtomicReference<>(objectMapper.readTree(initialRows));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs/bulk", exchange -> {
            requests.add("PATCH BULK");
            JsonNode body = objectMapper.readTree(exchange.getRequestBody());
            var savedRows = objectMapper.createArrayNode();
            rows.get().forEach(savedRows::add);
            for (JsonNode item : body.path("data")) {
                var standard = (com.fasterxml.jackson.databind.node.ObjectNode) item.deepCopy();
                standard.put("uuid", "saved-" + item.path("key").asText());
                savedRows.add(standard);
                var preview = standard.deepCopy();
                preview.put("uuid", standard.path("uuid").asText() + "-preview");
                preview.put("is_preview", true);
                savedRows.add(preview);
            }
            rows.set(savedRows);
            sendJson(exchange, 201, body.path("data").toString());
        });
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            String method = exchange.getRequestMethod();
            if ("GET".equals(method)) {
                requests.add("GET");
                sendJson(exchange, 200, rows.get().toString());
                return;
            }
            if ("DELETE".equals(method)) {
                String envUuid = exchange.getRequestURI().getPath().substring(exchange.getRequestURI().getPath().lastIndexOf('/') + 1);
                requests.add("DELETE " + envUuid);
                var retained = objectMapper.createArrayNode();
                rows.get().forEach(row -> {
                    if (!envUuid.equals(row.path("uuid").asText())) retained.add(row);
                });
                rows.set(retained);
                sendJson(exchange, 200, "{}");
                return;
            }
            JsonNode body = objectMapper.readTree(exchange.getRequestBody());
            String key = body.path("key").asText();
            requests.add(method + " " + key);
            var retained = objectMapper.createArrayNode();
            boolean found = false;
            for (JsonNode row : rows.get()) {
                if (key.equals(row.path("key").asText())
                    && body.path("is_preview").asBoolean() == row.path("is_preview").asBoolean()) {
                    found = true;
                } else {
                    retained.add(row);
                }
            }
            if ("PATCH".equals(method) && !found) {
                sendJson(exchange, 404, "{\"message\":\"Environment variable not found\"}");
                return;
            }
            var saved = (com.fasterxml.jackson.databind.node.ObjectNode) body.deepCopy();
            saved.put("uuid", "saved-" + key);
            retained.add(saved);
            rows.set(retained);
            sendJson(exchange, 201, saved.toString());
        });
        server.start();
        return server;
    }

    private HttpServer environmentDuplicateServer(AtomicInteger deleteRequests,
                                                  AtomicReference<String> deletedPath) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs/bulk", exchange -> {
            if (!"PATCH".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            sendJson(exchange, 201, """
                [
                  {
                    "uuid": "env-new",
                    "key": "SHOPIFY_BRIDGE_PUBLIC_BASE_URL",
                    "value": "https://bridge.example",
                    "is_preview": false,
                    "updated_at": "2026-05-06T20:42:28.000000Z"
                  }
                ]
                """);
        });
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/api/v1/applications/app-uuid/envs".equals(path)) {
                sendJson(exchange, 200, """
                    [
                      {
                        "uuid": "env-old",
                        "key": "SHOPIFY_BRIDGE_PUBLIC_BASE_URL",
                        "value": "https://old.example",
                        "is_preview": false,
                        "is_literal": true,
                        "is_multiline": false,
                        "is_shown_once": false,
                        "is_buildtime": false,
                        "is_runtime": true,
                        "updated_at": "2026-05-06T11:44:58.000000Z"
                      },
                      {
                        "uuid": "env-new",
                        "key": "SHOPIFY_BRIDGE_PUBLIC_BASE_URL",
                        "value": "https://bridge.example",
                        "is_preview": false,
                        "is_literal": true,
                        "is_multiline": false,
                        "is_shown_once": false,
                        "is_buildtime": false,
                        "is_runtime": true,
                        "updated_at": "2026-05-06T20:42:28.000000Z"
                      },
                      {
                        "uuid": "env-preview",
                        "key": "SHOPIFY_BRIDGE_PUBLIC_BASE_URL",
                        "value": "https://preview.example",
                        "is_preview": true,
                        "is_literal": true,
                        "is_multiline": false,
                        "is_shown_once": false,
                        "is_buildtime": false,
                        "is_runtime": true,
                        "updated_at": "2026-05-06T10:00:00.000000Z"
                      }
                    ]
                    """);
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod()) && path.endsWith("/env-old")) {
                deleteRequests.incrementAndGet();
                deletedPath.set(path);
                sendJson(exchange, 200, "{\"message\":\"deleted\"}");
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer shownOnceEnvironmentServer(
        AtomicInteger deleteRequests,
        AtomicReference<String> deletedPath,
        AtomicReference<String> observedBulkBody,
        AtomicReference<String> observedPreviewBody
    ) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs/bulk", exchange -> {
            if (!"PATCH".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            observedBulkBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 201, "[{\"uuid\":\"env-current\"}]");
        });
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && path.endsWith("/envs")) {
                String standardUuid = deleteRequests.get() == 0 ? "env-stale" : "env-current";
                String standardValue = deleteRequests.get() == 0 ? "test" : "managed-secret";
                sendJson(exchange, 200, """
                    [
                      {"uuid":"%s","key":"CONNECTOR_API_KEY","value":"%s","is_preview":false,"is_literal":true,"is_multiline":false,"is_shown_once":true,"is_buildtime":false,"is_runtime":true},
                      {"uuid":"env-preview","key":"CONNECTOR_API_KEY","value":"managed-secret","is_preview":true,"is_literal":true,"is_multiline":false,"is_shown_once":true,"is_buildtime":false,"is_runtime":true}
                    ]
                    """.formatted(standardUuid, standardValue));
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod()) && path.endsWith("/env-stale")) {
                deleteRequests.incrementAndGet();
                deletedPath.set(path);
                sendJson(exchange, 200, "{\"message\":\"deleted\"}");
                return;
            }
            if ("PATCH".equals(exchange.getRequestMethod()) && path.endsWith("/envs")) {
                observedPreviewBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                sendJson(exchange, 201, "{\"uuid\":\"env-preview\"}");
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer featureCleanupServer(List<String> deletedPaths, boolean keepDeleted, int invalidRead, String invalidResponse)
        throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var reads = new AtomicInteger();
        String base = "/api/v1/applications/app-uuid/envs";
        server.createContext(base, exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && base.equals(path)) {
                if (reads.incrementAndGet() == invalidRead) {
                    sendJson(exchange, 200, invalidResponse);
                    return;
                }
                var rows = objectMapper.createArrayNode();
                for (boolean preview : new boolean[] {false, true}) {
                    String id = preview ? "obsolete-preview" : "obsolete-standard";
                    if (keepDeleted || !deletedPaths.contains(base + "/" + id)) {
                        rows.addObject().put("uuid", id).put("key", "LOOMAI_RERANKING_API_KEY").put("is_preview", preview);
                    }
                }
                rows.addObject().put("uuid", "desired").put("key", "AI_INFRASTRUCTURE_RAG_RETRIEVALPROFILE_MODE");
                rows.addObject().put("uuid", "future").put("key", "AI_INFRASTRUCTURE_RAG_RETRIEVALPROFILE_CUSTOM");
                rows.addObject().put("uuid", "unrelated").put("key", "OPENAI_API_KEY");
                sendJson(exchange, 200, rows.toString());
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod()) && path.startsWith(base + "/")) {
                deletedPaths.add(path);
                sendJson(exchange, 200, "{}");
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer environmentBootstrapCleanupServer(
        AtomicInteger deleteRequests,
        List<String> deletedPaths
    ) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/api/v1/applications/app-uuid/envs".equals(path)) {
                var rows = objectMapper.createArrayNode();
                if (!deletedPaths.contains("/api/v1/applications/app-uuid/envs/env-password")) {
                    rows.addObject()
                        .put("uuid", "env-password")
                        .put("key", "REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD")
                        .put("is_preview", false);
                }
                if (!deletedPaths.contains("/api/v1/applications/app-uuid/envs/env-password-preview")) {
                    rows.addObject()
                        .put("uuid", "env-password-preview")
                        .put("key", "REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD")
                        .put("is_preview", true);
                }
                if (!deletedPaths.contains("/api/v1/applications/app-uuid/envs/env-username")) {
                    rows.addObject()
                        .put("uuid", "env-username")
                        .put("key", "REST_CONNECTOR_BOOTSTRAP_JDBC_USERNAME")
                        .put("is_preview", false);
                }
                rows.addObject()
                    .put("uuid", "env-operational")
                    .put("key", "REST_CONNECTOR_JDBC_PASSWORD")
                    .put("is_preview", false);
                sendJson(exchange, 200, rows.toString());
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod()) && path.contains("/envs/env-")) {
                deleteRequests.incrementAndGet();
                deletedPaths.add(path);
                sendJson(exchange, 200, "{\"message\":\"deleted\"}");
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer environmentBootstrapCleanupUnverifiedServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/envs", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/api/v1/applications/app-uuid/envs".equals(path)) {
                sendJson(exchange, 200, """
                    [{"uuid":"env-password","key":"REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD","is_preview":false}]
                    """);
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod()) && path.endsWith("/env-password")) {
                sendJson(exchange, 200, "{\"message\":\"accepted but not removed\"}");
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private JsonNode directoryStorageInventory(String type) {
        var inventory = objectMapper.createObjectNode();
        var persistent = inventory.putArray("persistent_storages");
        var files = inventory.putArray("file_storages");
        var row = ("file".equals(type) ? files : persistent).addObject()
            .put("uuid", "directory-uuid").put("mount_path", "/app/document-sources");
        if ("file".equals(type)) row.put("fs_path", "/srv/loomai/document-sources/dep-docs/profile-staging").put("is_directory", true);
        else row.put("host_path", "/srv/loomai/document-sources/dep-docs/profile-staging");
        return inventory;
    }

    private HttpServer directoryStorageServer(AtomicReference<JsonNode> inventory, AtomicReference<JsonNode> observedBody,
                                              AtomicInteger postRequests, JsonNode afterCreate, int createStatus) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/storages", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                sendJson(exchange, 200, inventory.get().toString());
            } else if ("POST".equals(exchange.getRequestMethod())) {
                postRequests.incrementAndGet();
                observedBody.set(objectMapper.readTree(exchange.getRequestBody()));
                if (afterCreate != null) inventory.set(afterCreate);
                sendJson(exchange, createStatus, createStatus == 403
                    ? "{\"message\":\"A mount outside the resource directory needs a token with the deploy permission.\"}" : "{}");
            } else {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
            }
        });
        server.start();
        return server;
    }

    private HttpServer storageServer(AtomicReference<String> observedBody,
                                     AtomicInteger getRequests,
                                     AtomicInteger postRequests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/storages", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                postRequests.incrementAndGet();
                observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                sendJson(exchange, 201, "{}");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod())) {
                int attempt = getRequests.incrementAndGet();
                if (attempt == 1) {
                    sendJson(exchange, 200, "{\"persistent_storages\":[],\"file_storages\":[]}");
                } else {
                    sendJson(exchange, 200, """
                        {
                          "persistent_storages": [
                            {
                              "uuid": "storage-uuid",
                              "name": "loomai-documents-dep-docs-profile-staging",
                              "host_path": "/srv/loomai/document-sources/dep-docs/profile-staging",
                              "mount_path": "/app/document-sources"
                            }
                          ],
                          "file_storages": []
                        }
                        """);
                }
                return;
            }
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer volumeStorageServer(AtomicReference<String> observedBody,
                                           AtomicInteger getRequests,
                                           AtomicInteger postRequests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/storages", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                postRequests.incrementAndGet();
                observedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                sendJson(exchange, 201, "{}");
                return;
            }
            if ("GET".equals(exchange.getRequestMethod())) {
                int attempt = getRequests.incrementAndGet();
                if (attempt == 1) {
                    sendJson(exchange, 200, "{\"persistent_storages\":[],\"file_storages\":[]}");
                } else {
                    sendJson(exchange, 200, """
                        {
                          "persistent_storages": [
                            {
                              "uuid": "volume-uuid",
                              "name": "loomai-runtime-data-dep-123-profile-staging",
                              "host_path": null,
                              "mount_path": "/app/data"
                            }
                          ],
                          "file_storages": []
                        }
                        """);
                }
                return;
            }
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer projectEnvironmentServer(AtomicReference<String> observedProjectBody,
                                                AtomicReference<String> observedEnvironmentBody) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("/api/v1/projects".equals(path) && "GET".equals(method)) {
                sendJson(exchange, 200, "[{\"uuid\":\"project-uuid\",\"name\":\"customer-existing\",\"description\":\"Existing\"}]");
                return;
            }
            if ("/api/v1/projects".equals(path) && "POST".equals(method)) {
                observedProjectBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                sendJson(exchange, 201, "{\"uuid\":\"created-project-uuid\"}");
                return;
            }
            if ("/api/v1/projects/project-uuid/environments".equals(path) && "GET".equals(method)) {
                sendJson(exchange, 200, "[{\"uuid\":\"environment-uuid\",\"name\":\"staging\",\"description\":\"Main\"}]");
                return;
            }
            if ("/api/v1/projects/project-uuid/staging".equals(path) && "GET".equals(method)) {
                sendJson(exchange, 200, "{\"uuid\":\"environment-uuid\",\"name\":\"staging\",\"description\":\"Main\"}");
                return;
            }
            if ("/api/v1/projects/project-uuid/environments".equals(path) && "POST".equals(method)) {
                observedEnvironmentBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                sendJson(exchange, 201, "{\"uuid\":\"created-environment-uuid\"}");
                return;
            }
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    private HttpServer logsRateLimitServer(AtomicInteger requests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/logs", exchange -> {
            int attempt = requests.incrementAndGet();
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            if (attempt == 1) {
                exchange.getResponseHeaders().add("Retry-After", "0");
                sendJson(exchange, 429, "{\"message\":\"rate limited\"}");
                return;
            }
            sendJson(exchange, 200, "{\"logs\":\"Bridge started\\nReady\"}");
        });
        server.start();
        return server;
    }

    private HttpServer logsExtendedRateLimitServer(AtomicInteger requests) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/applications/app-uuid/logs", exchange -> {
            int attempt = requests.incrementAndGet();
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            if (attempt <= 6) {
                exchange.getResponseHeaders().add("Retry-After", "0");
                sendJson(exchange, 429, "{\"message\":\"rate limited\"}");
                return;
            }
            sendJson(exchange, 200, "{\"logs\":\"Recovered after rate limit window\"}");
        });
        server.start();
        return server;
    }

    private HttpServer deploymentServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/deployments/deploy-uuid", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            sendJson(exchange, 200, """
                {
                  "deployment_uuid": "deploy-uuid",
                  "status": "finished",
                  "commit": "cdc9ef4",
                  "commit_message": "Resolve managed vector env for Coolify deployments",
                  "created_at": "2026-05-05T18:26:01.000000Z",
                  "updated_at": "2026-05-05T18:28:52.000000Z",
                  "finished_at": "2026-05-05T18:28:52.000000Z",
                  "application": {
                    "uuid": "app-uuid",
                    "name": "runtime-dep-123"
                  }
                }
                """);
        });
        server.start();
        return server;
    }

    private HttpServer serverDestinationServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/servers/server-uuid", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            sendJson(exchange, 200, """
                {
                  "uuid": "server-uuid",
                  "name": "behavior-worker",
                  "settings": {
                    "is_reachable": true,
                    "is_usable": true
                  }
                }
                """);
        });
        server.createContext("/api/v1/destinations/destination-uuid", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
                return;
            }
            sendJson(exchange, 200, """
                {
                  "uuid": "destination-uuid",
                  "server_uuid": "server-uuid"
                }
                """);
        });
        server.start();
        return server;
    }

    private HttpServer destinationResourceFallbackServer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/destinations/destination-uuid", exchange ->
            sendJson(exchange, 404, "{\"message\":\"Not found.\"}"));
        server.createContext("/api/v1/servers/server-uuid/destinations", exchange ->
            sendJson(exchange, 404, "{\"message\":\"Not found.\"}"));
        server.createContext("/api/v1/applications", exchange -> sendJson(exchange, 200, """
            [
              {
                "uuid": "app-uuid",
                "destination": {
                  "uuid": "destination-uuid",
                  "server": {"uuid": "server-uuid"}
                }
              }
            ]
            """));
        server.createContext("/api/v1/databases", exchange -> sendJson(exchange, 200, "[]"));
        server.start();
        return server;
    }

    private void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private CoolifyConnection connection(HttpServer server) {
        return connection("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private CoolifyConnection connection(HttpServer server, String version) {
        return connection("http://127.0.0.1:" + server.getAddress().getPort(), version);
    }

    private CoolifyConnection connection(String baseUrl) {
        return connection(baseUrl, "4.0.0");
    }

    private CoolifyConnection connection(String baseUrl, String version) {
        return new CoolifyConnection(
            baseUrl,
            "test-token",
            new CoolifyTargetProfileConfig(
                baseUrl,
                "project-uuid",
                "staging",
                "environment-uuid",
                "server-uuid",
                "destination-uuid",
                "example.test",
                version,
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
    }
}
