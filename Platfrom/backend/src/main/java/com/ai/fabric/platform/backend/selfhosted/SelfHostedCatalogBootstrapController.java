package com.ai.fabric.platform.backend.selfhosted;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import jakarta.validation.Valid;
import com.ai.fabric.platform.backend.deployment.model.DeploymentSummary;
import org.springframework.http.HttpStatus;

@RestController
public class SelfHostedCatalogBootstrapController {
    private final SelfHostedCatalogBootstrapService catalogue;
    private final SelfHostedCatalogBootstrapCreationService creation;

    public SelfHostedCatalogBootstrapController(SelfHostedCatalogBootstrapService catalogue,
        SelfHostedCatalogBootstrapCreationService creation) {
        this.catalogue = catalogue;
        this.creation = creation;
    }

    @GetMapping("/api/self-hosted/catalogue")
    public SelfHostedCatalogBootstrapService.Catalogue catalogue() {
        return catalogue.catalogue();
    }

    @PostMapping("/api/self-hosted/brains")
    @ResponseStatus(HttpStatus.CREATED)
    public DeploymentSummary create(@Valid @RequestBody SelfHostedCatalogBootstrapCreationService.Request request) {
        return creation.create(request);
    }
}
