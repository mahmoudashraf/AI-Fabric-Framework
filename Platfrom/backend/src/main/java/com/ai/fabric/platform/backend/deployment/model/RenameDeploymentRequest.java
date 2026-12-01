package com.ai.fabric.platform.backend.deployment.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RenameDeploymentRequest(@NotBlank @Size(min = 2, max = 255) String name) {
}
