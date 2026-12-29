package com.ai.fabric.platform.backend.assistant;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.DeploymentReleaseEndpointService;
import com.ai.fabric.platform.backend.deployment.specialist.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthoringBrainBindingServiceTest {
    final ObjectMapper mapper = new ObjectMapper(); final AuthoringProperties properties = new AuthoringProperties();
    final DeploymentRepository brains = mock(DeploymentRepository.class);
    final DeploymentReleaseRepository releases = mock(DeploymentReleaseRepository.class);
    final DeploymentVersionRepository versions = mock(DeploymentVersionRepository.class);
    final DeploymentReleaseEndpointService endpoints = mock(DeploymentReleaseEndpointService.class);
    final DeploymentRuntimeAuthorityService authority = mock(DeploymentRuntimeAuthorityService.class);
    AuthoringBrainBindingService service; DeploymentEntity brain; DeploymentReleaseEntity release; DeploymentVersionEntity version;
    @BeforeEach void setup() {
        properties.setEnabled(true); properties.setConfiguredBrainEnabled(true);
        service = new AuthoringBrainBindingService(properties, brains, releases, versions, endpoints, authority, mapper);
        brain = new DeploymentEntity(); brain.setId(properties.getDeploymentId()); brain.setCustomerId(properties.getCustomerId());
        brain.setTenantId(properties.getTenantId()); brain.setActiveVersionId("version");
        release = new DeploymentReleaseEntity(); release.setId("release"); release.setDeploymentId(brain.getId());
        release.setDeploymentVersionId("version"); release.setStatus("APPLIED_VERIFIED"); release.setVerificationStatus("PASSED");
        version = new DeploymentVersionEntity(); version.setId("version"); version.setDeploymentId(brain.getId()); version.setStatus("PUBLISHED");
        publish(new ConfigurationAssistantTemplate(mapper).behavior());
        when(brains.findById(brain.getId())).thenReturn(Optional.of(brain));
        when(releases.findTopByDeploymentIdOrderByCreatedAtDesc(brain.getId())).thenReturn(Optional.of(release));
        when(releases.findById("release")).thenReturn(Optional.of(release));
        when(versions.findById("version")).thenReturn(Optional.of(version));
        when(endpoints.runtimeBaseUrl(release)).thenReturn("https://assistant.example.test");
    }
    void publish(ObjectNode behavior) {
        var installed = new SpecialistAssistanceCompiler.Authority(AuthoringNativeCapabilities.READS.stream().collect(Collectors.toMap(n -> n, n -> Set.of("configuration:author"))),
            Set.of(), AuthoringNativeCapabilities.WRITES.stream().collect(Collectors.toMap(n -> n, n -> Set.of("configuration:author"))));
        version.setBehaviorConfigJson(new WorkflowAssistanceCompiler(mapper).compileBehavior(behavior, installed).toString());
    }
    @Test void pageSelectionUsesThePublishedWorkerAndFrozenRelease() {
        var selected = service.resolve("ACTIONS");
        assertThat(selected.assignments()).containsOnlyKeys("api");
        assertThat(selected.scopes()).doesNotContain("specialist:workflow-data@1");
        assertThat(selected.profileId()).isEqualTo("setup"); assertThat(selected.runtimeUrl()).isEqualTo("https://assistant.example.test");
        assertThat(selected.scopes()).contains("configuration:author", "chat:messages");
        verify(authority).requireReleaseUnchangedForProvisioning(brain, version, release);
    }
    @Test void fleetRenewalIsPinnedToOneVerifiedEmbeddedReleaseWithoutAHostReleaseOverride() {
        properties.setDeploymentId("dep-ab12cd34");
        properties.setFleetTargetId("dtp-fleet-staging");
        setup();
        brain.setTemplateId("managed-configuration-assistant");
        release.setTargetProfileId(properties.getFleetTargetId());
        release.setProvisioningStatus("ACTIVE");
        when(endpoints.details(release)).thenReturn(mapper.createObjectNode().put("connectorPlacement", "EMBEDDED"));
        var selected = service.resolve("ACTIONS");
        assertThat(service.renewable(selected)).isTrue();
        service.renewHeaders(selected, "ACTIONS", "session");
        verify(authority).issueReviewedIntegrationSessionHeaders(brain, version, release, "authoring:session", selected.scopes());
        release.setId("rel-changed");
        assertThatThrownBy(() -> service.renewHeaders(selected, "ACTIONS", "session")).hasMessageContaining("409");
        release.setTargetProfileId("other");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("503");
        release.setTargetProfileId(properties.getFleetTargetId());
        when(endpoints.details(release)).thenReturn(mapper.createObjectNode().put("connectorPlacement", "SEPARATE"));
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("503");
    }
    @Test void newerUnverifiedReleaseCannotSilentlyFallBackToOldSuccessfulHistory() {
        release.setStatus("PROVISIONING");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("MANAGED_BRAIN_UNAVAILABLE");
        verifyNoInteractions(authority);
    }
    @Test void eachRenewalChecksTheExactProfileAndDelegatesOneFreshAuthorityCheckToIssuance() {
        var pinned = service.resolve("ACTIONS");
        clearInvocations(authority);
        when(authority.issueReviewedIntegrationSessionHeaders(brain, version, release, "authoring:session", pinned.scopes()))
            .thenReturn(Map.of("signed", "first"))
            .thenThrow(new IllegalStateException("Frozen authority changed"));
        assertThat(service.renewHeaders(pinned, "ACTIONS", "session")).containsEntry("signed", "first");
        assertThatThrownBy(() -> service.renewHeaders(pinned, "ACTIONS", "session")).hasMessageContaining("Frozen authority changed");
        verify(authority, times(2)).issueReviewedIntegrationSessionHeaders(brain, version, release, "authoring:session", pinned.scopes());
        verifyNoMoreInteractions(authority);
    }
    @Test void changedTaskOrReleaseCannotRenewTheOriginalScopes() {
        var pinned = service.resolve("ACTIONS");
        clearInvocations(authority);
        assertThatThrownBy(() -> service.renewHeaders(pinned, "KIT", "session")).hasMessageContaining("PINNED_DEFINITION_UNAVAILABLE");
        release.setVerificationStatus("FAILED");
        assertThatThrownBy(() -> service.renewHeaders(pinned, "ACTIONS", "session")).hasMessageContaining("MANAGED_BRAIN_UNAVAILABLE");
        verifyNoInteractions(authority);
    }
    @Test void localPublishedEndpointIsUnavailableUntilTheActualReleaseAndVerificationBothPass() {
        when(endpoints.runtimeBaseUrl(release)).thenReturn("http://local-assistant-runtime:8097");
        release.setStatus("PROVISIONING");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("MANAGED_BRAIN_UNAVAILABLE");
        release.setStatus("APPLIED_VERIFIED"); release.setVerificationStatus("PENDING");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("MANAGED_BRAIN_UNAVAILABLE");
        verifyNoInteractions(authority);
        release.setVerificationStatus("PASSED");
        assertThat(service.resolve("ACTIONS").runtimeUrl()).isEqualTo("http://local-assistant-runtime:8097");
        assertThat(properties.getRuntimeUrl()).isEmpty();
        verify(authority).requireReleaseUnchangedForProvisioning(brain, version, release);
    }
    @Test void exactOptInNeverReusesPublicationBetweenHostAndIssuance() {
        properties.setManagedReleaseId("release");
        var binding = service.resolve("CONFIGURATION");
        assertThat(service.renewable(binding)).isFalse();
        var row = mock(DeploymentReleaseRepository.Publication.class);
        when(row.getPublicationDeployment()).thenReturn(brain);
        when(row.getPublicationRelease()).thenReturn(release);
        when(row.getPublicationVersion()).thenReturn(version);
        when(releases.findPublication(brain.getId(), "release")).thenReturn(Optional.of(row));
        String pin = brain.getId() + "/release/" + binding.bundleHash();
        properties.setWorkflowAuthorityPin("VALIDATE_V1/" + pin);
        assertThat(service.resolve("CONFIGURATION")).isEqualTo(binding);
        assertThat(service.renewable(binding)).isFalse();
        properties.setWorkflowAuthorityPin("RENEWABLE_V1/" + pin);
        assertThat(service.renewable(binding)).isTrue();
        service.renewHeaders(binding, "CONFIGURATION", "session");
        verify(authority).issueReviewedIntegrationSessionHeaders(brain, version, release, "authoring:session", binding.scopes());
        release.setVerificationStatus("FAILED");
        assertThatThrownBy(() -> service.renewHeaders(binding, "CONFIGURATION", "session")).hasMessageContaining("UNAVAILABLE");
        release.setVerificationStatus("PASSED");
        properties.setWorkflowAuthorityPin("RENEWABLE_V1/" + pin + "-different");
        assertThatThrownBy(() -> service.resolve("CONFIGURATION")).hasMessageContaining("UNAVAILABLE");
        verify(releases, times(4)).findPublication(brain.getId(), "release");
    }

    @Test void disabledUnpublishedOrChangedAuthorityCannotBeUsed() {
        properties.setConfiguredBrainEnabled(false);
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("UNAVAILABLE");
        properties.setConfiguredBrainEnabled(true); version.setStatus("DRAFT");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("UNAVAILABLE");
        version.setStatus("PUBLISHED"); brain.setActiveVersionId("other-version");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("UNAVAILABLE");
        brain.setActiveVersionId(version.getId());
        doThrow(new IllegalStateException("Frozen authority changed")).when(authority).requireReleaseUnchangedForProvisioning(brain, version, release);
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("Frozen authority changed");
    }
    @Test void publishedInstructionsAndBindingsChangeSelectionWithoutApplicationChanges() {
        var before = service.resolve("ACTIONS"); var configuration = new ConfigurationAssistantTemplate(mapper).behavior();
        ((ObjectNode) configuration.at("/workflowAssistance/profiles/0")).put("instructions", "Explain actual receipts briefly.");
        publish(configuration);
        var after = service.resolve("ACTIONS");
        assertThat(after.bundleHash()).isNotEqualTo(before.bundleHash());
        assertThat(after.assignments()).containsOnlyKeys("api");
        ((ObjectNode) configuration.at("/workflowAssistance/taskBindings/0")).put("profileId", "data");
        publish(configuration);
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("UNAVAILABLE");
        // Legacy releases retain their original binding selection until republished.
        var old = (ObjectNode) configuration.path("workflowAssistance");
        old.remove(java.util.List.of("managerMode", "managedTeam"));
        var owner = (ObjectNode) old.at("/profiles/8");
        owner.putArray("delegatedProfiles");
        publish(configuration);
        assertThat(service.resolve("ACTIONS").profileId()).isEqualTo("data");
    }
    @Test void explicitReleaseMustStillBeCurrentAndVerified() {
        properties.setManagedReleaseId("release"); assertThat(service.resolve("ACTIONS").releaseId()).isEqualTo("release");
        release.setVerificationStatus("FAILED");
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("UNAVAILABLE");
    }
    @Test void wholeBrainSetupAndKitGuidanceUseDistinctPublishedAuthority() {
        var setup = service.resolve("BRAIN_SETUP");
        assertThat(setup.profileId()).isEqualTo("setup"); assertThat(setup.maxWrites()).isEqualTo(3);
        assertThat(setup.scopes()).contains("action:authoring_update_draft");
        var guide = service.resolve("KIT");
        assertThat(guide.maxWrites()).isZero();
        assertThat(guide.scopes()).doesNotContain("action:authoring_update_draft", "action:authoring_undo_request");
        assertThat(service.resolve("HUMAN_SUPPORT").scopes()).contains("action:authoring_update_draft");
    }
    @Test void disabledWorkflowRetainsOnlyItsVerifiedConversationMaintenanceBinding() {
        properties.setConfiguredBrainEnabled(false);
        var configuration = new ConfigurationAssistantTemplate(mapper).behavior();
        ((ObjectNode) configuration.path("workflowAssistance")).put("enabled", false); publish(configuration);
        assertThatThrownBy(() -> service.resolve("ACTIONS")).hasMessageContaining("UNAVAILABLE");
        var maintenance = service.conversationBinding();
        assertThat(maintenance.maxWrites()).isZero(); assertThat(maintenance.specialistId()).isEmpty();
        assertThat(maintenance.scopes()).doesNotContain("action:authoring_update_draft");
        assertThat(maintenance.releaseId()).isEqualTo("release");
    }
}
