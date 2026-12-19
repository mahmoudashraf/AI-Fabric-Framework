package com.ai.fabric.platform.backend.secret.entity;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import java.util.Base64;
import static org.assertj.core.api.Assertions.*;

class PlatformSecretValueConverterTest {
    private InstallationProperties mode(String mode) {
        var properties = new InstallationProperties();
        properties.setMode(InstallationProperties.Mode.valueOf(mode));
        return properties;
    }
    private PlatformSecretValueConverter converter(byte fill) {
        byte[] key = new byte[32]; java.util.Arrays.fill(key, fill);
        return new PlatformSecretValueConverter(mode("SELF_HOSTED"), new MockEnvironment()
            .withProperty("platform.installation.secret-encryption-key", Base64.getEncoder().encodeToString(key)));
    }
    @Test void encryptsWithFreshNonceAndRoundTrips() {
        var converter = converter((byte) 1);
        String first = converter.convertToDatabaseColumn("private-value");
        assertThat(first).startsWith("loomai-secret:v1:").doesNotContain("private-value");
        assertThat(converter.convertToDatabaseColumn("private-value")).isNotEqualTo(first);
        assertThat(converter.convertToEntityAttribute(first)).isEqualTo("private-value");
    }
    @Test void rejectsWrongKeyAndModifiedCiphertextWithoutLeakingValues() {
        String encrypted = converter((byte) 1).convertToDatabaseColumn("secret-canary");
        assertThatThrownBy(() -> converter((byte) 2).convertToEntityAttribute(encrypted))
            .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("secret-canary");
        assertThatThrownBy(() -> converter((byte) 1).convertToEntityAttribute("loomai-secret:v1:invalid"))
            .isInstanceOf(IllegalStateException.class);
    }
    @Test void requiresValidKeyForSelfHostedButLeavesSaasUntouched() {
        assertThatThrownBy(() -> new PlatformSecretValueConverter(mode("SELF_HOSTED"), new MockEnvironment()))
            .isInstanceOf(IllegalStateException.class);
        var legacy = new PlatformSecretValueConverter(mode("SAAS"), new MockEnvironment());
        assertThat(legacy.convertToDatabaseColumn("existing")).isEqualTo("existing");
        assertThat(legacy.convertToEntityAttribute("existing")).isEqualTo("existing");
        assertThat(converter((byte) 1).convertToEntityAttribute("legacy-owned-value")).isEqualTo("legacy-owned-value");
        assertThatThrownBy(() -> legacy.convertToEntityAttribute(converter((byte) 1).convertToDatabaseColumn("value")))
            .isInstanceOf(IllegalStateException.class);
    }
}
