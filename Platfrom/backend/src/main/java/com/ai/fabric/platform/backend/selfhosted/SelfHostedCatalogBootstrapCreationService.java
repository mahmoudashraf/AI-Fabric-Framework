package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferEntitlementService;
import com.ai.fabric.platform.backend.deployment.model.CreateDeploymentRequest;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSummary;
import com.ai.fabric.platform.backend.deployment.model.UpsertDocumentStorageBindingRequest;
import com.ai.fabric.platform.backend.deployment.service.DeploymentDocumentStorageBindingService;
import com.ai.fabric.platform.backend.deployment.service.DeploymentService;
import com.ai.fabric.platform.backend.marketplace.model.CreateMarketplaceTemplateBootstrapRequest;
import com.ai.fabric.platform.backend.marketplace.service.MarketplaceTemplateBootstrapService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SelfHostedCatalogBootstrapCreationService {
    private final InstallationProperties installation;
    private final CustomerOfferEntitlementService access;
    private final SelfHostedCatalogBootstrapService catalogue;
    private final DeploymentService deployments;
    private final MarketplaceTemplateBootstrapService templates;
    private final DeploymentDocumentStorageBindingService documents;

    public SelfHostedCatalogBootstrapCreationService(InstallationProperties installation,
        CustomerOfferEntitlementService access, SelfHostedCatalogBootstrapService catalogue,
        DeploymentService deployments, MarketplaceTemplateBootstrapService templates,
        DeploymentDocumentStorageBindingService documents) {
        this.installation = installation;
        this.access = access;
        this.catalogue = catalogue;
        this.deployments = deployments;
        this.templates = templates;
        this.documents = documents;
    }

    public record Request(@NotBlank @Size(max = 120) String name, @NotBlank String templateCode) { }

    @Transactional
    public DeploymentSummary create(Request request) {
        if (!installation.selfHosted()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        // Real local customer membership is the ownership boundary; no commercial offer grant is needed.
        access.requireCustomerActor();
        var template = catalogue.catalogue().templates().stream()
            .filter(choice -> choice.code().equals(request.templateCode())).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an available local template."));
        if (template.pluginId() == null) {
            return deployments.createDeploymentConfiguration(new CreateDeploymentRequest(request.name(), "staging",
                template.templateId(), null, null, null, null, "CONVERSATIONAL"));
        }
        var created = templates.bootstrapConfiguration(template.pluginId(), new CreateMarketplaceTemplateBootstrapRequest(
            template.pluginVersion(), request.name(), "staging", template.templateId(), null, null, null));
        for (var target : catalogue.catalogue().targets()) {
            if (!target.registered()) continue;
            documents.upsert(created.id(), new UpsertDocumentStorageBindingRequest(target.id(), "MOUNTED_FOLDER",
                null, null, null, null, null, null, null, null, null, null, "/app/document-sources"));
        }
        return created;
    }
}
