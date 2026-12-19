package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferEntitlementService;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSummary;
import com.ai.fabric.platform.backend.deployment.model.UpsertDocumentStorageBindingRequest;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentService;
import com.ai.fabric.platform.backend.marketplace.service.MarketplaceTemplateBootstrapService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SelfHostedCatalogBootstrapCreationServiceTest {
    private final InstallationProperties installation = new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED);
    private final CustomerOfferEntitlementService access = mock(CustomerOfferEntitlementService.class);
    private final SelfHostedCatalogBootstrapService catalogue = mock(SelfHostedCatalogBootstrapService.class);
    private final DeploymentService deployments = mock(DeploymentService.class);
    private final MarketplaceTemplateBootstrapService templates = mock(MarketplaceTemplateBootstrapService.class);
    private final DeploymentDocumentStorageBindingService documents = mock(DeploymentDocumentStorageBindingService.class);
    private final SelfHostedCatalogBootstrapCreationService service = new SelfHostedCatalogBootstrapCreationService(
        installation, access, catalogue, deployments, templates, documents);

    @Test void localTemplateCreatesAnOwnedConfigurationAndBothCanonicalMountedBindings() {
        choices(true);
        var created = mock(DeploymentSummary.class);
        when(created.id()).thenReturn("actually-created-brain");
        when(templates.bootstrapConfiguration(anyString(), any())).thenReturn(created);

        assertThat(service.create(new SelfHostedCatalogBootstrapCreationService.Request("Local knowledge", "ai-customer-experience")))
            .isSameAs(created);

        verify(access).requireCustomerActor();
        verify(templates).bootstrapConfiguration(eq("local-template"), argThat(request -> request.customerId() == null
            && request.tenantId() == null && "staging".equals(request.environment())
            && "custom-start-from-scratch".equals(request.templateId())));
        var requests = ArgumentCaptor.forClass(UpsertDocumentStorageBindingRequest.class);
        verify(documents, times(2)).upsert(eq(created.id()), requests.capture());
        assertThat(requests.getAllValues()).extracting(UpsertDocumentStorageBindingRequest::targetProfileId)
            .containsExactly("dtp-self-hosted-staging", "dtp-self-hosted-production");
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.connectorType()).isEqualTo("MOUNTED_FOLDER");
            assertThat(request.mountedRoot()).isEqualTo("/app/document-sources");
            assertThat(request.accessKey()).isNull(); assertThat(request.secretKey()).isNull();
        });
        verifyNoInteractions(deployments);
        verifyNoMoreInteractions(access);
    }

    @Test void missingRegistrationDoesNotFabricateABindingOrBlockADraft() {
        choices(false);
        service.create(new SelfHostedCatalogBootstrapCreationService.Request("Waiting for hosting", "ai-customer-experience"));
        verifyNoInteractions(documents);
    }

    @Test void standardCreationUsesTheNormalOwnerResolutionWithoutAnOfferOrCloudPlan() {
        choices(true);
        service.create(new SelfHostedCatalogBootstrapCreationService.Request("Standalone", "standard"));
        verify(access).requireCustomerActor();
        verify(deployments).createDeploymentConfiguration(argThat(request -> request.customerId() == null
            && request.tenantId() == null && "staging".equals(request.environment())
            && "custom-start-from-scratch".equals(request.templateId())));
        verifyNoInteractions(templates, documents);
        verifyNoMoreInteractions(access);
    }

    @Test void saasModeCannotUseLocalCreation() {
        installation.setMode(InstallationProperties.Mode.SAAS);
        assertThatThrownBy(() -> service.create(new SelfHostedCatalogBootstrapCreationService.Request("Not local", "standard")))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class).hasMessageContaining("404");
        verifyNoInteractions(access, catalogue, deployments, templates, documents);
    }

    @Test void realMembershipAndTheLocalTemplateAllowlistRemainMandatory() {
        doThrow(new IllegalStateException("No local customer membership")).when(access).requireCustomerActor();
        assertThatThrownBy(() -> service.create(new SelfHostedCatalogBootstrapCreationService.Request("Denied", "standard")))
            .hasMessage("No local customer membership");
        verifyNoInteractions(catalogue, deployments, templates, documents);
    }

    @Test void arbitraryHostedTemplateIdsCannotBecomeALocalCreationChoice() {
        choices(true);
        assertThatThrownBy(() -> service.create(new SelfHostedCatalogBootstrapCreationService.Request("Denied", "hosted-offer-id")))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class).hasMessageContaining("400");
        verifyNoInteractions(deployments, templates, documents);
    }

    private void choices(boolean registered) {
        when(catalogue.catalogue()).thenReturn(new SelfHostedCatalogBootstrapService.Catalogue(List.of(
            new SelfHostedCatalogBootstrapService.Template("standard", null, null, "custom-start-from-scratch"),
            new SelfHostedCatalogBootstrapService.Template("ai-customer-experience", "local-template", "1.0.0-self-hosted.1", "custom-start-from-scratch")),
            List.of(new SelfHostedCatalogBootstrapService.Target("dtp-self-hosted-staging", "staging", registered),
                new SelfHostedCatalogBootstrapService.Target("dtp-self-hosted-production", "production", registered))));
    }
}
