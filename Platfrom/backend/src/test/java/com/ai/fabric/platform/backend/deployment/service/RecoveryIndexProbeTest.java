package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecoveryIndexProbeTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private final DeploymentEntity brain=new DeploymentEntity();
    private final DeploymentReleaseEntity release=new DeploymentReleaseEntity();
    private final ProductionRecoveryReview.DocumentImage image=new ProductionRecoveryReview.DocumentImage(
        "old","artifact","image","inventory","binding","replacement","manifest");
    private final Instant now=Instant.ofEpochSecond(1000);
    private final ObjectNode receipt;

    RecoveryIndexProbeTest() {
        brain.setId("brain");
        brain.setCustomerId("customer");
        brain.setTenantId("tenant");
        release.setId("replacement");
        release.setDeploymentId("brain");
        release.setTargetProfileId("worker");
        release.setDeploymentVersionId("version");
        release.setSourceArtifactId("artifact");
        release.setVerificationRunId("attempt");
        release.setCreatedAt(now.minusSeconds(600));
        release.setUpdatedAt(now.minusSeconds(30));
        String scope=DeploymentEvidenceFingerprint.hash(mapper,mapper.createObjectNode().put("customer","customer")
            .put("tenant","tenant").put("deployment","brain").put("target","worker"));
        receipt=mapper.createObjectNode().put("blockedRun","attempt").put("release","replacement")
            .put("manifest","manifest").put("scope",scope).put("checkedAt",990).put("ready",200)
            .put("anonymous",401).put("singleTenant",true).put("restrictedFilteredRead",true).put("unassignedDenied",true);
    }

    @Test void onlyMatchingPostApplyFailureMayPrepareTheFirstIndex() {
        release.setStatus("APPLIED_VERIFICATION_FAILED");
        release.setVerificationStatus("FAILED");
        release.setProvisioningStatus("ACTIVE");
        var run=new DeploymentVerificationRunEntity();
        run.setId("attempt");
        run.setDeploymentId("brain");
        run.setDeploymentVersionId("version");
        run.setReleaseId("replacement");
        run.setVerificationType("POST_APPLY");
        run.setStatus("FAILED");
        run.setCompletedAt(now);
        var checks=mapper.createArrayNode();
        checks.addObject().put("name","document_source_connector_ready").put("status","PASSED");
        checks.addObject().put("name","document_active_sources_ready").put("status","FAILED");
        checks.addObject().put("name","document_retrieval_evidence_ready").put("status","SKIPPED");
        run.setChecksJson(checks.toString());
        assertThat(BrainRebuildService.missingIndexOnly(release,run,mapper)).isTrue();
        run.setReleaseId("foreign");
        assertThat(BrainRebuildService.missingIndexOnly(release,run,mapper)).isFalse();
        run.setReleaseId("replacement");
        run.setChecksJson(checks.deepCopy().add(checks.get(0)).toString());
        assertThat(BrainRebuildService.missingIndexOnly(release,run,mapper)).isFalse();
        checks.addObject().put("name","other").put("status","FAILED");
        run.setChecksJson(checks.toString());
        assertThat(BrainRebuildService.missingIndexOnly(release,run,mapper)).isFalse();
        run.setChecksJson("invalid");
        assertThat(BrainRebuildService.missingIndexOnly(release,run,mapper)).isFalse();
    }

    @Test void privateIndexDoesNotProbeObsoleteOrigin() throws Exception {
        var http=mock(HttpClient.class);
        var service=new DeploymentProviderConnectivityService(mock(PlatformSecretService.class),mapper,http);
        var proof=RecoveryIndexProbe.verify(mapper,brain,release,image,receipt,now);
        var summary=service.probe("brain","version",mapper.createObjectNode().put("llmProvider","openai")
            .put("embeddingProvider","openai").put("vectorStrategy","weaviate")
            .put("weaviateHost","retired.invalid"),mapper.createObjectNode(),proof);
        assertThat(summary.probes()).containsExactly(proof);
        assertThat(proof.status()).isEqualTo("READY");
        verifyNoInteractions(http);
    }

    @Test void mountCorrectionCannotReplayAStartOrAnUnknownProviderOutcome() {
        release.setStatus("FAILED");release.setProvisioningStatus("FAILED");
        release.setCurrentStepKey("apply_failed");release.setVerificationStatus("SKIPPED");
        release.setAppliedAt(release.getCreatedAt());
        var run=new DeploymentVerificationRunEntity();
        run.setId("attempt");run.setDeploymentId("brain");run.setDeploymentVersionId("version");
        run.setReleaseId("replacement");run.setStatus("PASSED");run.setVerificationType("PRE_APPLY");run.setCompletedAt(now);
        var details=mapper.createObjectNode();
        var steps=details.putObject("progress").putArray("steps");
        steps.addObject().put("key","queue_release").put("status","QUEUED");
        steps.addObject().put("key","preflight_verification").put("status","COMPLETED");
        steps.addObject().put("key","prepare_apply").put("status","RUNNING");
        for (String step : List.of("coolify_preflight","prepare_desk_target_binding","ensure_deployment_execution_secrets",
                "resolve_coolify_source","resolve_coolify_customer_scope","reconcile_coolify_runtime_application",
                "record_coolify_runtime_handle_provisional","reconcile_coolify_document_source_storage"))
            steps.addObject().put("key",step).put("status","COMPLETED");
        steps.addObject().put("key","verify_document_publication").put("status","FAILED");
        steps.addObject().put("key","apply_failed").put("status","FAILED");
        RecoveryIndexProbe.requireMountFailure(release,run,details);
        assertThatThrownBy(() -> RecoveryIndexProbe.requireMountFailure(release,run,details.deepCopy().put("mountRecheck","attempt")))
            .isInstanceOf(IllegalStateException.class);
        steps.addObject().put("key","trigger_coolify_runtime_deploy").put("status","RUNNING");
        assertThatThrownBy(() -> RecoveryIndexProbe.requireMountFailure(release,run,details)).isInstanceOf(IllegalStateException.class);
    }

    @Test void fleetPreflightCannotBeUsedAsALegacyRecheckOrForAnotherIndex() {
        assertThatThrownBy(() -> RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,receipt,now))
            .isInstanceOf(IllegalStateException.class);
        var fleet = receipt.deepCopy();
        fleet.remove("blockedRun");
        fleet.put("phase","FLEET_PRE_APPLY").put("predecessor","old").put("runtimeImage","image")
            .put("inventory","inventory").put("empty",true).put("checkedAt",999);
        release.setCreatedAt(now);
        release.setVerificationRunId(null);
        assertThat(RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,fleet,now).status()).isEqualTo("READY");
        rejected(fleet);
        fleet.fieldNames().forEachRemaining(key -> {
            var invalid = fleet.deepCopy();
            invalid.remove(key);
            assertThatThrownBy(() -> RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,invalid,now))
                .isInstanceOf(IllegalStateException.class);
        });
        for (var invalid : List.of(fleet.deepCopy().put("checkedAt",700),fleet.deepCopy().put("empty",false),
                fleet.deepCopy().put("blockedRun","attempt"),fleet.deepCopy().put("predecessor","wrong"),
                fleet.deepCopy().put("runtimeImage","wrong"),fleet.deepCopy().put("inventory","wrong"))) {
            assertThatThrownBy(() -> RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,invalid,now))
                .isInstanceOf(IllegalStateException.class);
        }
        var retry=fleet.deepCopy().put("phase","FLEET_RECHECK").put("checkedAt",now.getEpochSecond()).put("blockedRun","attempt");
        assertThatThrownBy(() -> RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,retry,now))
            .isInstanceOf(IllegalStateException.class);
        release.setVerificationRunId("attempt");
        release.setStatus("PRE_APPLY_BLOCKED");
        assertThat(RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,retry,now).status()).isEqualTo("READY");
        release.setStatus("PRE_APPLY_VERIFYING");
        assertThat(RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,retry,now).status()).isEqualTo("READY");
        for (var invalid : List.of(fleet,retry.deepCopy().put("blockedRun","other"),retry.deepCopy().put("empty",false),
                retry.deepCopy().put("checkedAt",999),retry.deepCopy().put("phase","FLEET_PRE_APPLY"))) {
            assertThatThrownBy(() -> RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,invalid,now))
                .isInstanceOf(IllegalStateException.class);
        }
        release.setStatus("PROVISIONING");
        assertThatThrownBy(() -> RecoveryIndexProbe.verifyFleet(mapper,brain,release,image,retry,now))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test void everyBoundaryIsRequired() {
        receipt.fieldNames().forEachRemaining(field->{
            var incomplete=receipt.deepCopy();
            incomplete.remove(field);
            rejected(incomplete);
        });
        for (var field:List.of("singleTenant","restrictedFilteredRead","unassignedDenied"))
            rejected(receipt.deepCopy().put(field,false));
        rejected(receipt.deepCopy().put("anonymous",200));
        rejected(receipt.deepCopy().put("checkedAt",700));
        rejected(receipt.deepCopy().put("checkedAt",1001));
        rejected(receipt.deepCopy().put("blockedRun","changed"));
        rejected(receipt.deepCopy().put("manifest","other"));
        rejected(receipt.deepCopy().put("release","other"));
        brain.setTenantId("foreign");
        rejected(receipt);
        brain.setTenantId("tenant");
        release.setTargetProfileId("other");
        rejected(receipt);
    }

    private void rejected(ObjectNode node) {
        assertThatThrownBy(()->RecoveryIndexProbe.verify(mapper,brain,release,image,node,now))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test void requeueIsLimitedToTheExactFailedPreflight() {
        release.setStatus("PRE_APPLY_BLOCKED");
        release.setProvisioningStatus("BLOCKED");
        release.setCurrentStepKey("preflight_verification");
        release.setVerificationStatus("FAILED");
        var run=new DeploymentVerificationRunEntity();
        run.setId("attempt");
        run.setDeploymentId("brain");
        run.setDeploymentVersionId("version");
        run.setReleaseId("replacement");
        run.setStatus("FAILED");
        run.setVerificationType("PRE_APPLY");
        run.setCompletedAt(now);
        var checks=mapper.createArrayNode();
        checks.addObject().put("status","FAILED").put("name","provider_connectivity_summary");
        checks.addObject().put("status","FAILED").put("name","provider_connectivity_weaviate_ready_api");
        RecoveryIndexProbe.requireBlocked(release,run,checks);
        var extra=checks.deepCopy();
        extra.addObject().put("status","FAILED").put("name","something_else");
        assertThatThrownBy(()->RecoveryIndexProbe.requireBlocked(release,run,extra)).isInstanceOf(IllegalStateException.class);
        run.setReleaseId("other");
        assertThatThrownBy(()->RecoveryIndexProbe.requireBlocked(release,run,checks)).isInstanceOf(IllegalStateException.class);
        run.setReleaseId("replacement");
        release.setStatus("PROVISIONING");
        assertThatThrownBy(()->RecoveryIndexProbe.requireBlocked(release,run,checks)).isInstanceOf(IllegalStateException.class);
    }
}
