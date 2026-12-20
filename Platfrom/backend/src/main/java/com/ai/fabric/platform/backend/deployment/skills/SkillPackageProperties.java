package com.ai.fabric.platform.backend.deployment.skills;

import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Server-owned review receipts, not editable Brain settings. No reviews means no selectable packages. */
@ConfigurationProperties("platform.skills")
public record SkillPackageProperties(List<Review> reviews) {
    public SkillPackageProperties {
        reviews = reviews == null ? List.of() : List.copyOf(reviews);
    }

    public record Review(Path sourceDirectory, String revision, String catalogDigest, String publisher,
                         String license, String approvedBy, String evaluation, String customerId,
                         String tenantId, List<String> approvedSkills) {
        public Review {
            if (sourceDirectory == null || revision == null || !revision.matches("[a-f0-9]{40}")
                || catalogDigest == null || !catalogDigest.matches("[a-f0-9]{64}")
                || !"ProdUS".equals(publisher) || !present(license) || !present(approvedBy) || !present(evaluation)
                || !present(customerId) || !present(tenantId) || approvedSkills == null || approvedSkills.isEmpty()) {
                throw new IllegalArgumentException("A skill review requires exact source pins, attribution, approval, evaluation and tenant scope.");
            }
            approvedSkills = List.copyOf(approvedSkills);
        }

        private static boolean present(String value) {
            return value != null && !value.isBlank() && value.length() <= 256;
        }
    }
}
