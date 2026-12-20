package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.service.SharedServiceTransferPolicy.Product;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Isolated Coolify destination only. Never run against an existing services project. */
final class SharedServiceTransferLab {
    final CoolifyConnection connection;
    private final CoolifyApiClient client;

    SharedServiceTransferLab(PlatformManagedServiceOwnershipFixture f) throws IOException {
        var data = f.mapper.readTree(Path.of(System.getProperty("transfer.lab.file")).toFile());
        var config = new CoolifyTargetProfileConfig("https://127.0.0.1:29443",data.required("project").asText(),
            "staging",data.required("env").asText(),data.required("server").asText(),data.required("dest").asText(),
            "example.test",null,2,240,false,true,"8080","/health","8080");
        connection = new CoolifyConnection(config.baseUrl(),data.required("token").asText(),config);
        client = new CoolifyApiClient(f.mapper);
        var project = client.listProjects(connection).stream().filter(p -> config.projectUuid().equals(p.uuid()))
            .findFirst().orElseThrow();
        assertThat(project.name()).isEqualTo("loomai-transfer-private");
        var server = client.getServer(connection,config.serverUuid());
        assertThat(server.path("name").asText()).isEqualTo("isolated-transfer-worker");
        assertThat(server.path("ip").asText()).isEqualTo("172.18.0.1");
        assertThat(client.getEnvironment(connection,config.projectUuid(),config.environmentUuid())
            .orElseThrow().name()).isEqualTo("staging");
    }

    void attach(PlatformManagedServiceOwnershipFixture f) {
        doReturn(connection).when(f.resolver).requireConnection(f.target);
        // Keep all source calls local. Only these destination methods may leave the fixture.
        var api = f.api;
        var forward = org.mockito.AdditionalAnswers.delegatesTo(client);
        doAnswer(forward).when(api).listProjects(same(connection));
        doAnswer(forward).when(api).getEnvironment(same(connection),anyString(),anyString());
        doAnswer(forward).when(api).getServer(same(connection),anyString());
        doAnswer(forward).when(api).resolveDestinationPlacement(same(connection),anyString(),anyString());
        doAnswer(forward).when(api).listApplications(same(connection));
        doAnswer(forward).when(api).getApplication(same(connection),anyString());
        doAnswer(forward).when(api).listApplicationStorages(same(connection),anyString());
        doAnswer(forward).when(api).applicationDeploymentHistory(same(connection),anyString());
        doAnswer(forward).when(api).getDeployment(same(connection),anyString());
        doAnswer(forward).when(api).createDockerImageApplication(same(connection),any());
    }

    String deploy(String id, Product product, String domains, SharedServiceTransferPolicy policy)
        throws InterruptedException {
        var app = client.getApplication(connection,id).orElseThrow();
        assertThat(app.imageRepository()).isEqualTo(product.repository);
        assertThat(app.imageTag()).isEqualTo(policy.immutableTag());
        assertThat(app.fqdn() == null || app.fqdn().isBlank()).isTrue();
        assertThat(client.applicationDeploymentHistory(connection,id)).isEmpty();
        client.updateEnvironmentVariables(connection,id,syntheticSettings(product));
        client.updateApplicationDomains(connection,id,domains);
        client.start(connection,id,false,false);
        long deadline = System.nanoTime()+Duration.ofMinutes(4).toNanos();
        while (System.nanoTime() < deadline) {
            Thread.sleep(3000);
            var history = client.applicationDeploymentHistory(connection,id);
            if (history.isEmpty()) continue;
            assertThat(history.size()).isOne();
            var job = history.getFirst();
            assertThat(job.status()).isNotIn("failed","cancelled");
            if ("finished".equals(job.status()) &&
                "running:healthy".equals(client.getApplication(connection,id).orElseThrow().status())) {
                return job.deploymentUuid();
            }
        }
        throw new AssertionError("Isolated deployment not verified within four minutes");
    }

    private List<CoolifyEnvVar> syntheticSettings(Product product) {
        var values = new ArrayList<CoolifyEnvVar>();
        java.util.function.BiConsumer<String,String> set =
            (key,value) -> values.add(new CoolifyEnvVar(key,value,false,true,false,true));
        set.accept("PORT","8080");
        set.accept("HOST","0.0.0.0");
        switch (product) {
            case ENGAGE -> {
                set.accept("PLATFORM_API_BASE_URL","https://platform.invalid");
                set.accept("CONSOLE_FRAME_ANCESTORS","https://console.invalid");
            }
            case MCP -> set.accept("MCP_GATEWAY_INTERNAL_API_KEY",UUID.randomUUID().toString());
            case SHOPIFY -> {
                for (String key : List.of("SHOPIFY_API_KEY","SHOPIFY_API_SECRET","PLATFORM_ADMIN_API_KEY",
                    "SHARED_SECRET","MCP_GATEWAY_API_KEY","RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY",
                    "RUNTIME_TRUSTED_BACKEND_API_KEY","WEBHOOK_SHARED_SECRET")) {
                    set.accept("SHOPIFY_BRIDGE_"+key,UUID.randomUUID().toString());
                }
                set.accept("SHOPIFY_BRIDGE_PUBLIC_BASE_URL","https://shopify.example.test");
                set.accept("SHOPIFY_BRIDGE_PLATFORM_BASE_URL","https://platform.invalid");
                set.accept("SHOPIFY_BRIDGE_MCP_GATEWAY_BASE_URL","https://gateway.invalid");
            }
        }
        return values;
    }
}
