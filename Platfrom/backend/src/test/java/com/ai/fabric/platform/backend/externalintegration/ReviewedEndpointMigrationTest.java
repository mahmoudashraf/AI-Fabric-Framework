package com.ai.fabric.platform.backend.externalintegration;

import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Base64;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

class ReviewedEndpointMigrationTest {
    private final ExternalIntegrationFixture f = new ExternalIntegrationFixture();
    private final String dep = f.deployment.getId(), version = f.version.getId(), target = f.target.getId();
    private final String old = "release-generic", next = "release-new", auth = "authority-fingerprint";
    private final ObjectNode review = f.mapper.createObjectNode();
    private final String slot = f.profile.bindingSlotId();

    ReviewedEndpointMigrationTest() throws Exception {
        var b = f.bind();
        f.release();
        f.resolver.freezeRelease(dep, version, target, old, auth);
        var copy = new DeploymentReleaseEntity();
        BeanUtils.copyProperties(f.releases.findById(old).orElseThrow(), copy);
        copy.setId(next);
        when(f.releases.findById(next)).thenReturn(Optional.of(copy));
        var prior = f.authority.requireReleaseUnchanged(dep, target, old, auth);
        when(f.authority.requireReleaseUnchanged(dep, target, next, auth))
            .thenReturn(new RuntimeAuthorityBinding.Snapshot("next-snapshot", next, auth, prior.binding()));
        review.put("review", "change-1").put("deploymentId", dep).put("customerId", f.deployment.getCustomerId())
            .put("tenantId", f.deployment.getTenantId()).put("targetProfileId", target).put("sourceReleaseId", old)
            .putObject("slots").putObject(slot).put("bindingId", b.id()).put("approvalId", b.approvalId())
            .put("fromHost", "provider.example.com").put("toHost", "replacement.example.com");
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void enable(ObjectNode document) throws Exception {
        f.resolver.configureMigration(Base64.getEncoder().encodeToString(f.mapper.writeValueAsBytes(document)));
    }

    @Test void onlyNewReleaseMovesAndReviewIsFrozenWithOriginalAuthority() throws Exception {
        var before = f.resolver.releaseEnvironment(dep, version, target, old, auth);
        enable(review);
        assertThat(f.resolver.releaseEnvironment(dep, version, target, old, auth)).isEqualTo(before);
        assertThat(before.configEnvironment()).containsValue("https://provider.example.com/actions");
        f.resolver.freezeRelease(dep, version, target, next, auth);
        var after = f.resolver.releaseEnvironment(dep, version, target, next, auth);
        assertThat(after.configEnvironment().values()).containsExactly("https://replacement.example.com/actions");
        assertThat(after.secretEnvironment()).isEqualTo(before.secretEnvironment());
        enable(review.put("review", "different-review"));
        assertThatThrownBy(() -> f.resolver.releaseEnvironment(dep, version, target, next, auth))
            .hasMessageContaining("FROZEN_RELEASE_CHANGED");
        f.resolver.configureMigration("");
        assertThatThrownBy(() -> f.resolver.releaseEnvironment(dep, version, target, next, auth))
            .hasMessageContaining("FROZEN_RELEASE_CHANGED");
    }

    @Test void wrongOwnerWrongBindingMissingSlotAndWrongOriginNeverReachEffects() throws Exception {
        for (String field : new String[]{"customerId", "tenantId", "sourceReleaseId", "approvalId", "bindingId", "fromHost", "extra"}) {
            var doc = review.deepCopy();
            var slots = (ObjectNode) doc.get("slots");
            if ("extra".equals(field)) slots.set("another-slot", slots.get(slot));
            else if (doc.has(field)) doc.put(field, "foreign");
            else ((ObjectNode) slots.get(slot)).put(field, "other.example.com");
            enable(doc);
            assertThatThrownBy(() -> f.resolver.freezeRelease(dep, version, target, next, auth))
                .hasMessageContaining("ENDPOINT_REVIEW");
            assertThat(f.snapshots).doesNotContainKey(next);
        }
    }

    @Test void wrongTargetIsInertAndCredentialRotationRemainsEnforced() throws Exception {
        enable(review.deepCopy().put("targetProfileId", "another"));
        assertThat(f.resolver.resolveLocal(dep, version, target).getFirst().configEnvironment())
            .containsValue("https://provider.example.com/actions");
        enable(review);
        f.secretRows.clear();
        assertThatThrownBy(() -> f.resolver.requireForEffects(dep, version, target)).hasMessageContaining("CREDENTIAL");
    }

    @Test void unreviewedFieldsAndMalformedDestinationsAreRejectedAtStartup() {
        assertThatThrownBy(() -> enable(review.deepCopy().put("typo", "not-approved"))).hasMessageContaining("INVALID");
        var move = (ObjectNode) review.path("slots").path(slot);
        for (String value : new String[]{"localhost", "127.0.0.1", "*.example.com", "example.com:444", "example.com/path"}) {
            move.put("toHost", value);
            assertThatThrownBy(() -> enable(review)).hasMessageContaining("INVALID");
        }
    }
}
