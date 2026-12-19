package com.ai.fabric.platform.backend.deployment.service;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Volume;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class SelfHostedMountedUploadDockerTest {
    @Test void managedMountStartsNonRootWithOnlyPersistentUploadsWritableAndTargetsSeparate() throws Exception {
        var docker = DockerClientFactory.instance().client();
        String staging = "self-hosted-uploads-stage-" + UUID.randomUUID();
        String production = "self-hosted-uploads-prod-" + UUID.randomUUID();
        docker.createVolumeCmd().withName(staging).exec();
        try {
            docker.createVolumeCmd().withName(production).exec();
            try (var stage = runtime(staging, "staging"); var prod = runtime(production, "production")) {
                stage.start(); prod.start();
                assertUpload(stage, "staging");
                assertUpload(prod, "production");
                stage.stop();
                try (var restarted = runtime(staging, "staging")) {
                    restarted.start();
                    assertUpload(restarted, "staging");
                    assertUpload(prod, "production");
                }
            } finally {
                docker.removeVolumeCmd(production).exec();
            }
        } finally {
            docker.removeVolumeCmd(staging).exec();
        }
    }

    private GenericContainer<?> runtime(String volume, String identity) throws Exception {
        byte[] entrypoint = Files.readAllBytes(Path.of("../../ai-infrastructure-module/ai-fabric-runtime/docker-entrypoint.sh"));
        String java = """
            #!/bin/sh
            set -eu
            [ "$(id -u)" = 10001 ]
            [ -w /app/document-sources/_uploads ]
            [ ! -w /app/document-sources ]
            [ ! -w /app/document-sources/import.txt ]
            [ "$(cat /app/document-sources/import.txt)" = original ]
            if [ ! -f /app/document-sources/_uploads/receipt.txt ]; then
              printf '%s' "$TEST_TARGET" > /app/document-sources/_uploads/receipt.txt
            fi
            [ "$(cat /app/document-sources/_uploads/receipt.txt)" = "$TEST_TARGET" ]
            echo UPLOAD_READY
            exec sleep 300
            """;
        return new GenericContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> {
                cmd.withEntrypoint("sh");
                cmd.getHostConfig().withBinds(new Bind(volume, new Volume("/app/document-sources/_uploads")));
            })
            .withCommand("/test/runtime-entrypoint.sh")
            .withEnv("PATH", "/test/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            .withEnv("LOOMAI_DOCUMENTS_UPLOAD_ENABLED", "true")
            .withEnv("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "MOUNTED_FOLDER")
            .withEnv("LOOMAI_DOCUMENTS_MOUNTED_ROOT", "/app/document-sources")
            .withEnv("TEST_TARGET", identity)
            .withCopyToContainer(Transferable.of(entrypoint, 0755), "/test/runtime-entrypoint.sh")
            .withCopyToContainer(Transferable.of("original".getBytes(StandardCharsets.UTF_8), 0644), "/app/document-sources/import.txt")
            .withCopyToContainer(Transferable.of("#!/bin/sh\nexec su-exec \"$@\"\n".getBytes(StandardCharsets.UTF_8), 0755), "/test/bin/gosu")
            .withCopyToContainer(Transferable.of(java.getBytes(StandardCharsets.UTF_8), 0755), "/test/bin/java")
            .waitingFor(Wait.forLogMessage(".*UPLOAD_READY.*", 1)).withStartupTimeout(Duration.ofSeconds(30));
    }

    private void assertUpload(GenericContainer<?> runtime, String expected) throws Exception {
        var result = runtime.execInContainer("cat", "/app/document-sources/_uploads/receipt.txt");
        assertThat(result.getExitCode()).isZero();
        assertThat(result.getStdout()).isEqualTo(expected);
    }
}
