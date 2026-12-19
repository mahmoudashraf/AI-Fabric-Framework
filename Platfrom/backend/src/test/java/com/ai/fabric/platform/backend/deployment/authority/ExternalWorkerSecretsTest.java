package com.ai.fabric.platform.backend.deployment.authority;

import com.ai.fabric.platform.backend.secret.entity.PlatformSecretEntity;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretOwnerType;
import com.ai.fabric.platform.backend.secret.entity.PlatformSecretScopeType;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityPurpose.*;
import static org.assertj.core.api.Assertions.*;

class ExternalWorkerSecretsTest {
    private final com.fasterxml.jackson.databind.node.ObjectNode worker = new ObjectMapper().createObjectNode()
        .put("bindingId", "review").put("applicationSubject", "app").put("workerKeyId", "event")
        .put("deliveryKeyId", "delivery").put("deliveryUrl", "https://app.example.org/events");

    private PlatformSecretEntity secret(RuntimeAuthorityPurpose purpose, String value) {
        var secret = new PlatformSecretEntity();
        secret.setName(ExternalWorkerSecrets.reference("dep", "target", worker, purpose));
        secret.setDeploymentId("dep"); secret.setTargetProfileId("target");
        secret.setOwnerType(PlatformSecretOwnerType.PLATFORM_MANAGED);
        secret.setScopeType(PlatformSecretScopeType.DEPLOYMENT_MANAGED);
        secret.setManagedByPlatform(true); secret.setUpdatedAt(Instant.now()); secret.setSecretValue(value);
        return secret;
    }

    @Test void purposeDestinationAndTargetHaveIndependentReferencesAndNoConnectorSlot() {
        var event = secret(WORKER_EVENT, "a".repeat(48));
        var delivery = secret(WORKER_DELIVERY, "b".repeat(48));
        var values = Map.of(event.getName(), event, delivery.getName(), delivery);
        assertThat(ExternalWorkerSecrets.requirePair("dep", "target", worker, values::get)).containsOnlyKeys(WORKER_EVENT, WORKER_DELIVERY);
        assertThat(WORKER_EVENT.runtimeEnvironmentNames()).containsExactly("LOOMAI_WORKER_EVENT_SECRET");
        assertThat(WORKER_DELIVERY.runtimeEnvironmentNames()).containsExactly("LOOMAI_WORKER_DELIVERY_SECRET");
        assertThat(WORKER_EVENT.connectorEnvironmentNames()).isEmpty();
        assertThat(WORKER_DELIVERY.connectorEnvironmentNames()).isEmpty();
        assertThatThrownBy(() -> ExternalWorkerSecrets.requirePair("dep", "other", worker, values::get))
            .isInstanceOf(ResponseStatusException.class);
        worker.put("deliveryUrl", "https://other.example.org/events");
        assertThatThrownBy(() -> ExternalWorkerSecrets.requirePair("dep", "target", worker, values::get))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> new PlatformSecretService(null, null, null)
            .resolveSecretForDeployment(event.getName(), "dep", "target")).hasMessageContaining("FROZEN_AUTHORITY");
    }

    @Test void rejectsReusedMissingUnscopedOrForeignCredentialsWithoutEchoingValues() {
        var event = secret(WORKER_EVENT, "a".repeat(48));
        var delivery = secret(WORKER_DELIVERY, "a".repeat(48));
        var values = Map.of(event.getName(), event, delivery.getName(), delivery);
        assertThatThrownBy(() -> ExternalWorkerSecrets.requirePair("dep", "target", worker, values::get))
            .isInstanceOf(ResponseStatusException.class).hasMessageNotContaining(event.getSecretValue());
        delivery.setSecretValue("b".repeat(48));
        event.setTargetProfileId(null);
        assertThatThrownBy(() -> ExternalWorkerSecrets.requirePair("dep", "target", worker, values::get))
            .isInstanceOf(ResponseStatusException.class);
        event.setTargetProfileId("target"); event.setDeploymentId("foreign");
        assertThatThrownBy(() -> ExternalWorkerSecrets.requirePair("dep", "target", worker, values::get))
            .isInstanceOf(ResponseStatusException.class);
        event.setDeploymentId("dep"); event.setManagedByPlatform(false);
        assertThatThrownBy(() -> ExternalWorkerSecrets.requirePair("dep", "target", worker, values::get))
            .isInstanceOf(ResponseStatusException.class);
    }
}
