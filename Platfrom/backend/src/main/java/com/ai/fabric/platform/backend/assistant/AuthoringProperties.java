package com.ai.fabric.platform.backend.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "platform.assistant")
public class AuthoringProperties {
    private boolean enabled;
    private boolean configuredBrainEnabled;
    private boolean documentFetchEnabled;
    private boolean validationFeedbackEnabled = true;
    private int validationFeedbackMaxCorrections = 2;
    private String runtimeUrl = "";
    private String managedReleaseId = "";
    private String workflowAuthorityPin = "";
    public String getWorkflowAuthorityPin() { return workflowAuthorityPin; }
    public void setWorkflowAuthorityPin(String value) { workflowAuthorityPin = value; }
    private String encryptionKey = "";
    private String apiKeySecretRef = "MANAGED_CONFIGURATION_ASSISTANT_API_KEY";
    private String signingKeySecretRef = "MANAGED_CONFIGURATION_ASSISTANT_SIGNING_KEY";
    private String deploymentId = "loomai-configuration-assistant";
    private String fleetTargetId = "";
    public String getFleetTargetId() { return fleetTargetId; }
    public void setFleetTargetId(String value) { fleetTargetId = value; }
    public boolean fleetManaged() { return fleetTargetId != null && !fleetTargetId.isBlank(); }
    public boolean validFleetIdentity() {
        return fleetManaged() && deploymentId != null && deploymentId.matches("dep-[a-f0-9]{8}")
            && "loomai-internal".equals(customerId) && "loomai-platform".equals(tenantId)
            && managedReleaseId.isBlank() && workflowAuthorityPin.isBlank() && runtimeUrl.isBlank();
    }
    private String customerId = "loomai-internal";
    private String tenantId = "loomai-platform";
    private String issuer = "loomai-platform-authoring";
    private String audience = "loomai-configuration-authoring";
    public boolean isEnabled() { return enabled; }
    public boolean isConfiguredBrainEnabled() { return configuredBrainEnabled; }
    public void setConfiguredBrainEnabled(boolean value) { configuredBrainEnabled = value; }
    public void setEnabled(boolean value) { enabled = value; }
    public boolean isDocumentFetchEnabled() { return documentFetchEnabled; }
    public void setDocumentFetchEnabled(boolean value) { documentFetchEnabled = value; }
    public boolean isValidationFeedbackEnabled() { return validationFeedbackEnabled; }
    public void setValidationFeedbackEnabled(boolean value) { validationFeedbackEnabled = value; }
    public int getValidationFeedbackMaxCorrections() { return validationFeedbackMaxCorrections; }
    public void setValidationFeedbackMaxCorrections(int value) { validationFeedbackMaxCorrections = value; }
    public String getRuntimeUrl() { return runtimeUrl; }
    public String getManagedReleaseId() { return managedReleaseId; }
    public void setManagedReleaseId(String value) { managedReleaseId = value; }
    public void setRuntimeUrl(String value) { runtimeUrl = value; }
    public String getEncryptionKey() { return encryptionKey; }
    public void setEncryptionKey(String value) { encryptionKey = value; }
    public String getApiKeySecretRef() {
        // A fresh installation must never inherit the former service's callback credential.
        return fleetManaged() ? "MANAGED_AUTHORING_TOOLS_" + deploymentId.toUpperCase(java.util.Locale.ROOT).replace('-', '_') : apiKeySecretRef;
    }
    public void setApiKeySecretRef(String value) { apiKeySecretRef = value; }
    public String getSigningKeySecretRef() { return signingKeySecretRef; }
    public void setSigningKeySecretRef(String value) { signingKeySecretRef = value; }
    public String getDeploymentId() { return deploymentId; }
    public void setDeploymentId(String value) { deploymentId = value; }
    public String getCustomerId() { return customerId; }
    public void setCustomerId(String value) { customerId = value; }
    public String getTenantId() {
        // The Platform binds one deployment per tenant. Never displace the existing assistant.
        return fleetManaged() ? tenantId + "-" + deploymentId : tenantId;
    }
    public void setTenantId(String value) { tenantId = value; }
    public String getIssuer() { return issuer; }
    public void setIssuer(String value) { issuer = value; }
    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }
}
