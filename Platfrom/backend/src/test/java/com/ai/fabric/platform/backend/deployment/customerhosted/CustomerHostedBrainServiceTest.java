package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.ai.fabric.platform.backend.audit.service.PlatformAuditService;
import com.ai.fabric.platform.backend.deployment.authority.*;
import com.ai.fabric.platform.backend.deployment.behavior.DeploymentBehaviorCatalogService;
import com.ai.fabric.platform.backend.deployment.entity.*;
import com.ai.fabric.platform.backend.deployment.model.*;
import com.ai.fabric.platform.backend.deployment.repository.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.security.RuntimePrivateAssertionSigningService;
import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedContracts.*;

class CustomerHostedBrainServiceTest {
    final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    final DeploymentRepository deployments = mock(DeploymentRepository.class);
    final DeploymentVersionRepository versions = mock(DeploymentVersionRepository.class);
    final DeploymentSourceArtifactRepository sources = mock(DeploymentSourceArtifactRepository.class);
    final DeploymentTargetProfileRepository targets = mock(DeploymentTargetProfileRepository.class);
    final DeploymentReleaseRepository releases = mock(DeploymentReleaseRepository.class);
    final DeploymentVerificationRunRepository runs = mock(DeploymentVerificationRunRepository.class);
    final DeploymentAccessService access = mock(DeploymentAccessService.class);
    final DeploymentConfigCompiler compiler = mock(DeploymentConfigCompiler.class);
    final DeploymentSourceCapabilityManifestService capabilities = mock(DeploymentSourceCapabilityManifestService.class);
    final DeploymentBehaviorCatalogService behaviors = mock(DeploymentBehaviorCatalogService.class);
    final DeploymentRuntimeAuthorityService authority = mock(DeploymentRuntimeAuthorityService.class);
    final PlatformSecretService secrets = mock(PlatformSecretService.class);
    final CustomerHostedEndpointPolicy endpoints = mock(CustomerHostedEndpointPolicy.class);
    final CustomerHostedProbeTransport probes = mock(CustomerHostedProbeTransport.class);
    final CustomerHostedBundlePackager packager = mock(CustomerHostedBundlePackager.class);
    final PlatformAuditService audit = mock(PlatformAuditService.class);
    final Map<String,DeploymentTargetProfileEntity> targetRows = new LinkedHashMap<>();
    final Map<String,DeploymentReleaseEntity> releaseRows = new LinkedHashMap<>();
    final DeploymentEntity deployment = new DeploymentEntity();
    final DeploymentVersionEntity version = new DeploymentVersionEntity();
    final DeploymentSourceArtifactEntity source = new DeploymentSourceArtifactEntity();
    final CustomerHostedBrainService service;

    CustomerHostedBrainServiceTest() throws Exception {
        deployment.setId("brain"); deployment.setCustomerId("customer"); deployment.setTenantId("tenant"); deployment.setStatus("ACTIVE");
        deployment.setRuntimeBaseUrl("https://existing-brain.example"); deployment.setActiveVersionId("existing-version");
        deployment.restrictToStaging();
        version.setId("version"); version.setDeploymentId("brain"); version.setStatus("PUBLISHED"); version.setConfigHash("config");
        version.setAiFabricFrameworkVersion("0.8.72"); version.setEntityConfigContractVersion("AI_ENTITY_CONFIG_V0_4");
        version.setProviderConfigJson("{\"llmProvider\":\"openai\",\"embeddingProvider\":\"openai\",\"vectorStrategy\":\"lucene\"}");
        version.setBehaviorConfigJson("{\"type\":\"CONVERSATIONAL\"}");
        version.setManifestJson("{\"entityConfigHash\":\"entity-hash\",\"compositionHash\":\"composition\"}");
        source.setId("source"); source.setImageRepository("ghcr.io/example/runtime"); source.setImageDigest("sha256:"+"a".repeat(64));
        source.setCapabilityManifestHash("b".repeat(64)); source.setPromotedAt(Instant.now()); source.setCapabilityManifestJson("{\"aiFabricVersion\":\"0.8.72\"}");
        when(deployments.findById("brain")).thenReturn(Optional.of(deployment)); when(deployments.findByIdForUpdate("brain")).thenReturn(Optional.of(deployment));
        when(versions.findById("version")).thenReturn(Optional.of(version)); when(sources.findById("source")).thenReturn(Optional.of(source));
        when(targets.saveAndFlush(any())).thenAnswer(i -> { var t = (DeploymentTargetProfileEntity)i.getArgument(0); targetRows.put(t.getId(),t); return t; });
        when(targets.findById(anyString())).thenAnswer(i -> Optional.ofNullable(targetRows.get(i.getArgument(0))));
        when(releases.saveAndFlush(any())).thenAnswer(i -> { var r = (DeploymentReleaseEntity)i.getArgument(0); releaseRows.put(r.getId(),r); return r; });
        when(releases.findByDeploymentIdAndTargetProfileIdOrderByCreatedAtDesc(anyString(),anyString())).thenAnswer(i -> releaseRows.values().stream()
            .filter(r -> Objects.equals(r.getDeploymentId(),i.getArgument(0)) && Objects.equals(r.getTargetProfileId(),i.getArgument(1))).toList());
        when(releases.findByDeploymentIdOrderByCreatedAtDesc("brain")).thenAnswer(i -> List.copyOf(releaseRows.values()));
        when(endpoints.normalize(anyString())).thenAnswer(i -> URI.create(i.getArgument(0)));
        when(capabilities.read(anyString())).thenAnswer(i -> mapper.readTree(i.getArgument(0).toString()));
        when(capabilities.normalize(any())).thenReturn(new DeploymentSourceCapabilityManifestService.NormalizedCapabilityManifest(mapper.readTree(source.getCapabilityManifestJson()),source.getCapabilityManifestHash()));
        when(authority.freezeCandidateForAuthorizedApply(anyString(),anyString(),anyString(),anyList())).thenAnswer(i -> snapshot(i.getArgument(1), null));
        when(authority.freezeReleaseForAuthorizedApply(anyString(),anyString(),anyString(),anyString(),anyString())).thenAnswer(i -> snapshot(i.getArgument(1), i.getArgument(2)));
        when(authority.requireReleaseUnchangedForRead(any(),any(),any())).thenAnswer(i -> { var r=(DeploymentReleaseEntity)i.getArgument(2); return snapshot(r.getTargetProfileId(),r.getId()); });
        when(authority.releaseEnvironmentPlanForProvisioning(any(),any(),any())).thenReturn(new RuntimeAuthorityBinding.EnvironmentPlan(Map.of(),Map.of()));
        when(packager.materialize(any(),any(),any(),any(),any(),any())).thenReturn(new CustomerHostedBundlePackager.PackageContents(Map.of("compose.yaml","services: {}"),LOCAL_SECRETS));
        when(secrets.resolveSecretForDeployment(anyString(),eq("brain"),anyString())).thenReturn("target-only-private-credential-0123456789");
        service = new CustomerHostedBrainService(deployments,versions,sources,targets,releases,runs,access,compiler,capabilities,behaviors,authority,secrets,
            new RuntimePrivateAssertionSigningService(secrets,mapper),endpoints,probes,packager,audit,mapper);
    }
    @Test void unmeteredBundlesRejectBackgroundTasksBeforeCreatingAHost() {
        version.setBehaviorConfigJson("""
            {"type":"CONVERSATIONAL","workflowAssistance":{"enabled":true,"entryPoint":"APPLICATION_TASK"}}
            """);
        assertThat(CustomerHostedPolicy.blockers(version, mapper)).extracting(blocker -> blocker.code())
            .contains("BACKGROUND_BUDGET_REQUIRED");
    }

    @Test void registrationCreatesCanonicalPendingReleaseWithoutTouchingExistingBrainAndRetriesExactly() {
        var registered = service.register("brain", request("staging"));
        assertThat(registered.state()).isEqualTo("HOST_NOT_DEPLOYED"); assertThat(registered.verified()).isFalse();
        var release = releaseRows.get(registered.releaseId());
        assertThat(release.getProviderType()).isEqualTo(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE);
        assertThat(release.getAppliedAt()).isNull(); assertThat(release.getRuntimeAuthorityFingerprint()).isEqualTo("fingerprint");
        assertThat(deployment.getRuntimeBaseUrl()).isEqualTo("https://existing-brain.example"); assertThat(deployment.getActiveVersionId()).isEqualTo("existing-version");
        assertThat(service.register("brain",request("staging")).releaseId()).isEqualTo(registered.releaseId());
        assertThat(targetRows).hasSize(1); assertThat(releaseRows).hasSize(1);
        verify(deployments,never()).save(any()); verifyNoInteractions(probes,secrets);
    }
    @Test void previewReportsOnlyMaterializedCustomerInputsNotRawPublishedAuthorityRefs() {
        version.setSecurityConfigJson("{\"connectorApiKeySecretRef\":\"${CONNECTOR_API_KEY}\"}");
        when(packager.materialize(any(),any(),any(),any(),any(),any())).thenReturn(new CustomerHostedBundlePackager.PackageContents(
            Map.of("compose.yaml","services: {}"),List.of("OPENAI_API_KEY","POSTGRES_PASSWORD","CONNECTOR_DATABASE_PASSWORD")));
        var preview=service.preview("brain",new Selection("version","source"));
        assertThat(preview.eligible()).isTrue();
        assertThat(preview.requiredLocalSecrets()).containsExactly("CONNECTOR_DATABASE_PASSWORD","OPENAI_API_KEY","POSTGRES_PASSWORD");
        assertThat(preview.requiredLocalSecrets()).doesNotContain("CONNECTOR_API_KEY"); verifyNoInteractions(secrets);
    }
    @Test void websiteOriginsUseBrowserCanonicalCaseAndDefaultPortBeforeFreezingAuthority() {
        var base = request("staging");
        var registration = new Registration(base.name(), base.environment(), base.runtimeBaseUrl(),
            List.of("https://APP.example:443/", "https://app.example", "https://app.example:8443/"),
            base.versionId(), base.sourceArtifactId(), true, base.operationKey());
        var result = service.register("brain", registration);
        verify(authority).freezeCandidateForAuthorizedApply("brain", result.targetId(), "version",
            List.of("https://app.example", "https://app.example:8443"));
        assertThatThrownBy(() -> service.register("brain", new Registration(base.name(), base.environment(), base.runtimeBaseUrl(),
            List.of("http://app.example"), base.versionId(), base.sourceArtifactId(), true, "reject-http-origin-20261201")))
            .hasMessageContaining("CUSTOMER_HOSTED_ORIGINS_INVALID");
    }
    @Test void stagingAndOwnershipAndPublishedVersionBoundariesFailBeforeCreatingAnyTarget() {
        assertThatThrownBy(() -> service.register("brain",request("production"))).hasMessageContaining("STAGING_ONLY");
        assertThat(targetRows).isEmpty();
        version.setDeploymentId("other-brain");
        assertThatThrownBy(() -> service.register("brain",request("staging"))).isInstanceOf(ResponseStatusException.class);
        assertThat(targetRows).isEmpty(); version.setDeploymentId("brain"); version.setStatus("DRAFT");
        assertThatThrownBy(() -> service.preview("brain",new Selection("version","source"))).isInstanceOf(ResponseStatusException.class);
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(access).requireDeploymentAdminAccess(deployment);
        assertThatThrownBy(() -> service.list("brain")).isInstanceOf(ResponseStatusException.class);
    }
    @Test void ownerChangesInvalidateExportAndOnlySeparateAuthenticatedRetrievalResolvesTargetKeys() {
        var registered = service.register("brain",request("staging"));
        service.bundle("brain",registered.targetId()); verifyNoInteractions(secrets);
        String credentials = service.credentials("brain",registered.targetId(),new Confirmation(true));
        assertThat(credentials).contains("AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY=");
        assertThat(credentials).doesNotContain("OPENAI_API_KEY", "TEAM_AUTHORIZED");
        verify(secrets,never()).resolveSecret(anyString());
        deployment.setCustomerId("other-customer");
        assertThatThrownBy(() -> service.bundle("brain",registered.targetId())).hasMessageContaining("OWNERSHIP_CHANGED");
    }
    @Test void failedVerificationStaysUnbindableAndStoresCanonicalChecksWithoutCallingInference() throws Exception {
        var target = service.register("brain",request("staging"));
        when(probes.get(anyString(),anyString(),anyMap())).thenThrow(CustomerHostedPolicy.conflict("UNREACHABLE"));
        var result = service.verify("brain",target.targetId());
        assertThat(result.state()).isEqualTo("VERIFICATION_FAILED"); assertThat(result.verified()).isFalse();
        assertThat(releaseRows.get(target.releaseId()).getAppliedAt()).isNull();
        var run = ArgumentCaptor.forClass(DeploymentVerificationRunEntity.class); verify(runs).save(run.capture());
        var check = mapper.readTree(run.getValue().getChecksJson()).get(0);
        assertThat(check.path("name").asText()).isEqualTo("installation_check_failed");
        assertThat(check.path("status").asText()).isEqualTo("FAILED"); assertThat(check.has("code")).isFalse();
        verify(probes).get(anyString(),eq("/actuator/health/readiness"),anyMap());
        verifyNoMoreInteractions(probes);
    }
    @Test void successfulVerificationUsesRealRuntimeAssertionEnumContractAndCanonicalIdentityReadbacks() throws Exception {
        var target = service.register("brain",request("staging"));
        positiveReadbacks();
        var foreignKinds=new HashSet<String>();
        when(probes.rejectsForeignIdentity(anyString(),anyMap())).thenAnswer(i -> {
            Map<String,String> headers=i.getArgument(1);
            String[] token=headers.get("X-AIFABRIC-RUNTIME-AUTHORIZATION").substring("Bearer ".length()).split("\\.");
            var mac=javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec("target-only-private-credential-0123456789".getBytes(java.nio.charset.StandardCharsets.UTF_8),"HmacSHA256"));
            assertThat(Base64.getUrlDecoder().decode(token[2])).isEqualTo(mac.doFinal(token[1].getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            JsonNode claims=mapper.readTree(Base64.getUrlDecoder().decode(token[1]));
            boolean foreignCustomer=!claims.path("customerId").asText().equals("customer");
            boolean foreignBrain=!claims.path("deploymentId").asText().equals("brain");
            assertThat(foreignCustomer ^ foreignBrain).isTrue();
            assertThat(claims.path("tenantId").asText()).isEqualTo("tenant");
            assertThat(claims.path("iss").asText()).isEqualTo("private-issuer");
            assertThat(claims.path("aud").asText()).isEqualTo("private-audience");
            assertThat(claims.path("subjectType").asText()).isEqualTo("TRUSTED_BACKEND");
            assertThat(claims.path("authMode").asText()).isEqualTo("PRIVATE_RUNTIME_BACKEND_MEDIATED");
            assertThat(claims.path("scopes")).isEqualTo(mapper.valueToTree(List.of("runtime:admin:overview","chat:query")));
            foreignKinds.add(foreignCustomer?"customer":"brain");
            return true;
        });
        var result = service.verify("brain",target.targetId());
        assertThat(result.verified()).isTrue(); assertThat(result.state()).isEqualTo("VERIFIED");
        assertThat(foreignKinds).containsExactlyInAnyOrder("customer","brain");
        var release=releaseRows.get(target.releaseId()); assertThat(release.getStatus()).isEqualTo("APPLIED_VERIFIED");
        assertThat(release.getVerificationStatus()).isEqualTo("PASSED"); assertThat(release.getProvisioningStatus()).isEqualTo("ACTIVE");
        assertThat(release.getAppliedAt()).isNotNull();
        var originalAppliedAt=Instant.now().minusSeconds(600); release.setAppliedAt(originalAppliedAt);
        assertThat(service.verify("brain",target.targetId()).verified()).isTrue();
        assertThat(release.getAppliedAt()).isEqualTo(originalAppliedAt);
        verify(probes,times(6)).get(anyString(),anyString(),anyMap());
        verify(probes,times(4)).rejectsForeignIdentity(anyString(),anyMap()); verify(secrets,never()).resolveSecret(anyString());
    }
    @Test void acceptingEitherSignedForeignIdentityLeavesInstallationUnverifiedAndUnapplied() throws Exception {
        var target=service.register("brain",request("staging")); positiveReadbacks();
        when(probes.rejectsForeignIdentity(anyString(),anyMap())).thenReturn(false);
        var customerFailure=service.verify("brain",target.targetId());
        assertThat(customerFailure.verified()).isFalse(); assertThat(customerFailure.state()).isEqualTo("VERIFICATION_FAILED");
        assertThat(customerFailure.checks()).extracting(Check::code).contains("FOREIGN_CUSTOMER_IDENTITY_NOT_REJECTED");
        assertThat(releaseRows.get(target.releaseId()).getAppliedAt()).isNull();
        when(probes.rejectsForeignIdentity(anyString(),anyMap())).thenReturn(true,false);
        var brainFailure=service.verify("brain",target.targetId());
        assertThat(brainFailure.verified()).isFalse(); assertThat(brainFailure.state()).isEqualTo("VERIFICATION_FAILED");
        assertThat(brainFailure.checks()).extracting(Check::code).contains("FOREIGN_BRAIN_IDENTITY_NOT_REJECTED");
        assertThat(releaseRows.get(target.releaseId()).getAppliedAt()).isNull();
        assertThat(releaseRows.get(target.releaseId()).getStatus()).isNotEqualTo("APPLIED_VERIFIED");
    }
    private void positiveReadbacks() {
        when(probes.get(anyString(),anyString(),anyMap())).thenAnswer(i -> {
            String path=i.getArgument(1);
            if (path.equals("/actuator/health/readiness")) return mapper.readTree("{\"status\":\"UP\"}");
            Map<String,String> headers=i.getArgument(2);
            String token=headers.get("X-AIFABRIC-RUNTIME-AUTHORIZATION").substring("Bearer ".length());
            JsonNode claims=mapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
            // RuntimePrivateAssertionService parses these through RuntimeAuthSubjectType/RuntimeAuthMode.valueOf.
            assertThat(claims.path("subjectType").asText()).isEqualTo("TRUSTED_BACKEND");
            assertThat(claims.path("authMode").asText()).isEqualTo("PRIVATE_RUNTIME_BACKEND_MEDIATED");
            assertThat(claims.path("callerType").asText()).isEqualTo("TRUSTED_BACKEND");
            if (path.equals("/api/admin/overview")) return mapper.readTree("""
                {"success":true,"deploymentVersionId":"version","aiFabricFrameworkVersion":"0.8.72","entityConfigContractVersion":"AI_ENTITY_CONFIG_V0_4",
                 "entityConfigHash":"entity-hash","deploymentBehavior":{"compositionHash":"composition"},"runtimeCapabilityManifestHash":"%s",
                 "auth":{"verifiedContextRequired":true,"rejectConflictingRequestIdentity":true,"rejectRequestIdentityWhenVerifiedContextPresent":true,
                   "publicTokenIssuer":"public-issuer","publicDefaultAudience":"public-audience",
                   "privateAssertionAcceptedIssuers":["private-issuer"],"privateAssertionAcceptedAudiences":["private-audience"]}}
                """.formatted(source.getCapabilityManifestHash()));
            assertThat(path).isEqualTo("/api/chat/me/auth-context");
            return mapper.createObjectNode().put("subjectId",claims.path("sub").asText()).put("sessionId",claims.path("sessionId").asText())
                .put("deploymentId","brain").put("customerId","customer").put("tenantId","tenant").put("issuer","private-issuer")
                .set("audiences",mapper.valueToTree(List.of("private-audience")));
        });
    }
    private Registration request(String environment) {
        return new Registration("Customer host",environment,"https://brain.customer.example",List.of("https://customer.example"),"version","source",true,"operation_key_123456");
    }
    private RuntimeAuthorityBinding.Snapshot snapshot(String targetId,String releaseId) {
        var refs = new EnumMap<RuntimeAuthorityPurpose,RuntimeAuthorityBinding.SecretRevision>(RuntimeAuthorityPurpose.class);
        for (var purpose:List.of(RuntimeAuthorityPurpose.TRUSTED_BACKEND_API_KEY,RuntimeAuthorityPurpose.PRIVATE_ASSERTION_SIGNING_KEY,RuntimeAuthorityPurpose.PUBLIC_TOKEN_SIGNING_KEY))
            refs.put(purpose,new RuntimeAuthorityBinding.SecretRevision("TARGET_"+purpose.name(),"revision"));
        var binding = new RuntimeAuthorityBinding("customer","tenant","brain",targetId,"version","config",1,"private-issuer","private-audience","public-issuer","public-audience",false,false,List.of("https://customer.example"),refs);
        return new RuntimeAuthorityBinding.Snapshot("snapshot",releaseId,"fingerprint",binding);
    }
}
