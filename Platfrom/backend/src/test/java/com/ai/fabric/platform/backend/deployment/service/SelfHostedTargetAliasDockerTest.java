package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SelfHostedTargetAliasDockerTest {
    @Test void bothTargetsResolveOnlyTheirOwnRuntimeAndConnectorOnOneDockerNetwork() throws Exception {
        var provider = new CoolifyDeploymentProvider(null, null, null, null, null, null, new ObjectMapper());
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED));
        var deployment = new DeploymentEntity(); deployment.setId("same-brain");
        var staging = new DeploymentTargetProfileEntity(); staging.setId("same-host-staging");
        var production = new DeploymentTargetProfileEntity(); production.setId("same-host-production");
        String stageRuntime = alias(provider, deployment, staging, "runtime");
        String stageConnector = alias(provider, deployment, staging, "connector");
        String prodRuntime = alias(provider, deployment, production, "runtime");
        String prodConnector = alias(provider, deployment, production, "connector");
        assertThat(Set.of(stageRuntime, stageConnector, prodRuntime, prodConnector)).hasSize(4);

        try (var network = Network.newNetwork();
             var sr = endpoint(network, stageRuntime, "staging-runtime");
             var sc = endpoint(network, stageConnector, "staging-connector");
             var pr = endpoint(network, prodRuntime, "production-runtime");
             var pc = endpoint(network, prodConnector, "production-connector")) {
            sr.start(); sc.start(); pr.start(); pc.start();
            assertTarget(sr, stageConnector, "staging-connector");
            assertTarget(sc, stageRuntime, "staging-runtime");
            assertTarget(pr, prodConnector, "production-connector");
            assertTarget(pc, prodRuntime, "production-runtime");
            assertTarget(sr, stageConnector, "staging-connector");
        }
    }

    private String alias(CoolifyDeploymentProvider provider, DeploymentEntity deployment,
                         DeploymentTargetProfileEntity profile, String role) {
        return ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", deployment, profile, role);
    }

    private GenericContainer<?> endpoint(Network network, String alias, String identity) {
        return new GenericContainer<>("nginx:1.27-alpine").withNetwork(network).withNetworkAliases(alias)
            .withCopyToContainer(Transferable.of(identity.getBytes(StandardCharsets.UTF_8)), "/usr/share/nginx/html/index.html")
            .withExposedPorts(80).waitingFor(Wait.forHttp("/").forStatusCode(200));
    }

    private void assertTarget(GenericContainer<?> caller, String alias, String expected) throws Exception {
        var response = caller.execInContainer("wget", "-qO-", "http://" + alias);
        assertThat(response.getExitCode()).isZero();
        assertThat(response.getStdout()).isEqualTo(expected);
    }
}
