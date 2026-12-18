package com.ai.fabric.platform.backend.externalintegration;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationContracts.*;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationPolicy.conflict;
import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationPolicy.identifier;

/** Operator-only review, never read from an offer, a draft or customer request data. */
record ReviewedEndpointMigration(String review, String sourceReleaseId, String deploymentId, String customerId,
                                 String tenantId, String targetProfileId, Map<String, Move> slots) {
    record Move(String bindingId, String approvalId, String fromHost, String toHost) {}

    static ReviewedEndpointMigration read(String encoded, ObjectMapper mapper, ExternalIntegrationEndpointPolicy endpoints) {
        if (encoded.isEmpty()) return null;
        try {
            if (encoded.length() > 16384) throw invalid();
            ReviewedEndpointMigration result = mapper.readerFor(ReviewedEndpointMigration.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .readValue(Base64.getDecoder().decode(encoded));
            if (result == null || !identifier(result.review) || !identifier(result.sourceReleaseId)
                || !identifier(result.deploymentId) || !identifier(result.customerId) || !identifier(result.tenantId)
                || !identifier(result.targetProfileId) || result.slots == null || result.slots.isEmpty()) throw invalid();
            result.slots.forEach((slot, move) -> {
                if (!identifier(slot) || move == null || !identifier(move.bindingId) || !identifier(move.approvalId)) throw invalid();
                endpoints.requireHost(move.fromHost);
                endpoints.requireHost(move.toHost);
                if (move.fromHost.equals(move.toHost)) throw invalid();
            });
            return result;
        } catch (IOException | IllegalArgumentException error) {
            throw invalid();
        }
    }

    // Authorize only a complete group of bindings from a previously sealed release.
    void requireSource(ReleaseSnapshot source, List<Profile> profiles) {
        Set<String> configured = profiles.stream().map(Profile::bindingSlotId).collect(Collectors.toSet());
        if (!sourceReleaseId.equals(source.releaseId()) || !configured.containsAll(slots.keySet())) throw invalid();
        slots.forEach((slot, move) -> {
            long matches = source.projections().stream().filter(p -> slot.equals(p.scope().bindingSlotId())
                && deploymentId.equals(p.scope().deploymentId()) && customerId.equals(p.scope().customerId())
                && tenantId.equals(p.scope().tenantId()) && targetProfileId.equals(p.scope().targetProfileId())
                && move.bindingId.equals(p.bindingId()) && move.approvalId.equals(p.approvalId())).count();
            if (matches != 1) throw invalid();
        });
    }

    static IllegalStateException invalid() {
        return new IllegalStateException("EXTERNAL_INTEGRATION_ENDPOINT_REVIEW_INVALID");
    }

    Move requireMove(Scope scope, Binding binding) {
        Move move = slots.get(scope.bindingSlotId());
        if (!customerId.equals(scope.customerId()) || !tenantId.equals(scope.tenantId())
            || !deploymentId.equals(scope.deploymentId()) || !targetProfileId.equals(scope.targetProfileId())
            || move == null || !move.bindingId.equals(binding.id()) || !move.approvalId.equals(binding.approvalId())) {
            throw conflict("ENDPOINT_REVIEW_STALE");
        }
        return move;
    }
}
