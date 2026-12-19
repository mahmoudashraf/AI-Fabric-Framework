package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.*;

class InstallationPropertiesTest {
    @Test void defaultAndMissingModeRemainSaas() {
        assertThat(new InstallationProperties().selfHosted()).isFalse();
        assertThat(new InstallationProperties(null).getMode()).isEqualTo(InstallationProperties.Mode.SAAS);
    }

    @Test void bindsServerPolicyWithoutExposingSecretsInDiagnostics() {
        var environment = new MockEnvironment().withProperty("platform.installation.mode", "SELF_HOSTED")
            .withProperty("platform.installation.bootstrap-token", "private-installation-token")
            .withProperty("platform.installation.secret-encryption-key", "private-encryption-key");
        var properties = Binder.get(environment).bind("platform.installation", Bindable.of(InstallationProperties.class)).get();
        assertThat(properties.selfHosted()).isTrue();
        assertThat(properties.getBootstrapToken()).isEqualTo("private-installation-token");
        assertThat(properties.getSecretEncryptionKey()).isEqualTo("private-encryption-key");
        assertThat(properties.toString()).doesNotContain("private-installation-token", "private-encryption-key");
    }
}
