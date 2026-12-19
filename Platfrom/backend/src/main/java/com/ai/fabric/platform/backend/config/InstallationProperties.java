package com.ai.fabric.platform.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Server-owned installation policy, never a customer role or request parameter. */
@ConfigurationProperties(prefix = "platform.installation")
public class InstallationProperties {
    private Mode mode = Mode.SAAS;
    private String bootstrapToken;
    private String secretEncryptionKey;
    private String engageIngressAddress;

    public InstallationProperties() { }

    public InstallationProperties(Mode mode) {
        setMode(mode);
    }

    public Mode getMode() { return mode; }
    public Mode mode() { return mode; }
    public void setMode(Mode mode) { this.mode = mode == null ? Mode.SAAS : mode; }
    public String getBootstrapToken() { return bootstrapToken; }
    public String bootstrapToken() { return bootstrapToken; }
    public void setBootstrapToken(String bootstrapToken) { this.bootstrapToken = bootstrapToken; }
    public String getSecretEncryptionKey() { return secretEncryptionKey; }
    public void setSecretEncryptionKey(String secretEncryptionKey) { this.secretEncryptionKey = secretEncryptionKey; }
    public String getEngageIngressAddress() { return engageIngressAddress; }
    public void setEngageIngressAddress(String engageIngressAddress) { this.engageIngressAddress = engageIngressAddress; }

    public boolean selfHosted() {
        return mode == Mode.SELF_HOSTED;
    }

    @Override
    public String toString() {
        return "InstallationProperties[mode=" + mode + ", secrets=REDACTED]";
    }

    public enum Mode { SAAS, SELF_HOSTED }
}
