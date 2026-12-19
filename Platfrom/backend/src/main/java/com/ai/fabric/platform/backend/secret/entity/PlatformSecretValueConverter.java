package com.ai.fabric.platform.backend.secret.entity;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/** Encrypts newly stored self-hosted credentials without changing their scoped resolution contract. */
@Component
@Converter
public class PlatformSecretValueConverter implements AttributeConverter<String, String> {
    private static final String PREFIX = "loomai-secret:v1:";
    private static final byte[] AAD = "loomai-platform-secret-v1".getBytes(StandardCharsets.UTF_8);
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public PlatformSecretValueConverter(InstallationProperties installation, Environment environment) {
        String configured = environment.getProperty("platform.installation.secret-encryption-key", "");
        if (configured.isBlank()) {
            if (installation.selfHosted()) throw new IllegalStateException("A self-hosted installation requires its secret encryption key.");
            key = null;
        } else {
            byte[] decoded;
            try { decoded = Base64.getDecoder().decode(configured.trim()); }
            catch (IllegalArgumentException error) { throw new IllegalStateException("The installation encryption key must be base64 encoded."); }
            if (decoded.length != 32) throw new IllegalStateException("The installation encryption key must contain 32 bytes.");
            key = new SecretKeySpec(decoded, "AES");
        }
    }

    @Override public String convertToDatabaseColumn(String value) {
        if (value == null || key == null) return value;
        try {
            byte[] nonce = new byte[12]; random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(AAD);
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] encoded = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, encoded, 0, nonce.length);
            System.arraycopy(encrypted, 0, encoded, nonce.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(encoded);
        } catch (Exception error) { throw new IllegalStateException("Unable to encrypt the stored credential."); }
    }

    @Override public String convertToEntityAttribute(String stored) {
        // Existing hosted plaintext remains readable; new self-hosted writes are always encrypted.
        if (stored == null || !stored.startsWith(PREFIX)) return stored;
        if (key == null) throw new IllegalStateException("The stored credential requires its installation encryption key.");
        try {
            byte[] decoded = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (decoded.length < 28) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, decoded, 0, 12));
            cipher.updateAAD(AAD);
            return new String(cipher.doFinal(decoded, 12, decoded.length - 12), StandardCharsets.UTF_8);
        } catch (Exception error) { throw new IllegalStateException("Unable to decrypt the stored credential; restore the matching installation key."); }
    }
}
