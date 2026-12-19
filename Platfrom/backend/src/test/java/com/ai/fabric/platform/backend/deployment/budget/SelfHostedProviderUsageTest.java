package com.ai.fabric.platform.backend.deployment.budget;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.customerselfservice.repository.CustomerOfferDeploymentRepository;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferCodec;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferEntitlementService;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.operations.CoreReleaseAuthorizationStore;
import com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsClient;
import com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsProperties;
import com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsService;
import com.ai.fabric.platform.backend.secret.model.DeploymentSecretResolutionSummary;
import com.ai.fabric.platform.backend.secret.service.DeploymentProviderSecretResolutionService.ResolvedSecretValue;
import com.ai.fabric.platform.backend.security.service.CustomerStaffAccessPolicy;
import com.ai.fabric.platform.backend.security.service.PlatformCustomerAccessService;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.core.context.SecurityContextHolder;

import static com.ai.fabric.platform.backend.deployment.budget.ProviderUsageAllowanceContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real local allowance persistence; no provider request, export receipt or funding default is fabricated. */
class SelfHostedProviderUsageTest {
    private final ProviderUsageCoreReleaseTest.Fixture f = new ProviderUsageCoreReleaseTest.Fixture();
    private final DeploymentOperationsProperties properties = new DeploymentOperationsProperties();
    private SelfHostedProviderUsageAdmission admission;
    private CoreReleaseAuthorizationStore authorizations;
    private ProviderUsageModeResolver modes;

    @BeforeEach void setup() throws Exception {
        f.initialize();
        authorizations = new CoreReleaseAuthorizationStore(f.jdbc, f.mapper);
        admission = admission(InstallationProperties.Mode.SELF_HOSTED);
        modes = new ProviderUsageModeResolver(properties, f.jdbc, authorizations, admission);
        f.service = service(admission);
        ownedKey();
    }

    @AfterEach void cleanup() { f.clearIdentity(); }

    @Test void customerKeyRequiresBothTrustedInstallationPolicyAndExplicitMode() {
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("FUNDED");
        properties.setProviderUsageMode("CUSTOMER_KEY");
        var saas = new ProviderUsageModeResolver(properties, f.jdbc, authorizations, admission(InstallationProperties.Mode.SAAS));
        assertThatThrownBy(() -> saas.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("CUSTOMER_KEY_NOT_SUPPORTED");
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("CUSTOMER_KEY");
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_grants", Integer.class)).isZero();
        assertNoDebit();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GLOBAL_PLATFORM", "DEPLOYMENT_MANAGED", "ALLOW_STANDARD_PRECEDENCE", "PLATFORM", "fallback", "foreign"})
    void inheritedManagedForeignOrOptionalCredentialsAreNeverCompanyOwned(String change) {
        var summary = new DeploymentSecretResolutionSummary("foreign".equals(change) ? "other" : "deployment", "OPENAI_API_KEY", "fixture", false,
            true, "ALLOW_STANDARD_PRECEDENCE".equals(change) ? change : "REQUIRE_OVERRIDE",
            List.of("GLOBAL_PLATFORM", "DEPLOYMENT_MANAGED").contains(change) ? change : "DEPLOYMENT_OVERRIDE",
            "PLATFORM".equals(change) ? change : "DEPLOYMENT", "company-key", null, "fallback".equals(change), "RESOLVED", "");
        when(f.secrets.resolve("deployment", "OPENAI_API_KEY", null)).thenReturn(new ResolvedSecretValue(summary, f.secretValue.get(), null));
        properties.setProviderUsageMode("CUSTOMER_KEY");
        assertThatThrownBy(() -> modes.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("CUSTOMER_OWNED_CREDENTIAL_REQUIRED").hasMessageNotContaining(f.secretValue.get());
        assertNoDebit();
    }

    @Test void unresolvedCredentialsInactiveCustomersAndNonmanagedTargetsFailBeforeIssuance() {
        properties.setProviderUsageMode("CUSTOMER_KEY");
        f.secretValue.set(null);
        assertThatThrownBy(() -> modes.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("CREDENTIAL_UNRESOLVED");
        f.secretValue.set("fictional-company-key"); f.customer.setStatus("DISABLED");
        assertThatThrownBy(() -> modes.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("CUSTOMER_INACTIVE");
        f.customer.setStatus("ACTIVE"); f.profile.setActive(false);
        assertThatThrownBy(() -> modes.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("MANAGED_TARGET_REQUIRED");
        f.profile.setActive(true); f.profile.setProviderType(DeploymentProviderType.CUSTOMER_HOSTED_COMPOSE);
        assertThatThrownBy(() -> modes.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("MANAGED_TARGET_REQUIRED");
        assertNoDebit();
    }

    @Test void companyAdminLimitsUseTheSameDurableAllocationAndStoreWithoutAnEntitlement() {
        f.service.approveGrant(f.runtimeGrant()); authorize("CUSTOMER_KEY");
        SecurityContextHolder.clearContext();
        assertThat(modes.forRelease(f.deploymentRows.get("deployment"), release())).contains("CUSTOMER_KEY");
        var allocation = f.service.prepareForAuthorizedRelease("release-deployment");
        assertThat(allocation.caps()).isEqualTo(f.runtimeGrant().credits());
        assertThat(allocation.credentialSha256()).isEqualTo(ProviderUsageAllowanceCodec.sha256(f.secretValue.get()));
        assertThat(service(admission).prepareForAuthorizedRelease("release-deployment")).isEqualTo(allocation);
        var store = UUID.randomUUID();
        f.service.markInitializedForAuthorizedRelease("release-deployment", store, allocation.runtimeAllocationFingerprint());
        var active = f.service.markActiveForAuthorizedRelease("release-deployment", store, allocation.runtimeAllocationFingerprint());
        assertThat(f.service.findForAuthorizedRelease("release-deployment")).contains(active);
        assertThat(active.state()).isEqualTo(InitializationState.ACTIVE);
        assertThat(active.storeUuid()).isEqualTo(store);
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allocations", Integer.class)).isEqualTo(1);
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allowance_events WHERE event_type='ALLOWANCE_ALLOCATED'", Integer.class)).isEqualTo(1);
        assertThat(f.jdbc.queryForObject("SELECT allocated_total_tokens FROM provider_usage_grants", Long.class)).isEqualTo(active.caps().totalTokens());
        assertThat(f.jdbc.queryForObject("SELECT provider_usage_mode FROM platform_release_authorizations", String.class)).isEqualTo("CUSTOMER_KEY");
    }

    @Test void localModeDoesNotInventCreditsWhenNoCompanyBudgetWasApproved() {
        authorize("CUSTOMER_KEY");
        assertThatThrownBy(() -> f.service.prepareForAuthorizedRelease("release-deployment"))
            .hasMessageContaining("REVIEWED_GRANT_REQUIRED");
        assertNoDebit();
    }

    @Test void approvalBeforeFirstApplyDoesNotMisclassifyTheNewLocalContractAsFunded() {
        f.service.approveGrant(f.runtimeGrant()); properties.setProviderUsageMode("CUSTOMER_KEY");
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("CUSTOMER_KEY");
        assertNoDebit();
        authorize("CUSTOMER_KEY");
        var allocation = f.service.prepareForAuthorizedRelease("release-deployment");
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("CUSTOMER_KEY");
        assertThat(modes.forRelease(f.deploymentRows.get("deployment"), release())).contains("CUSTOMER_KEY");
        assertThat(allocation.caps()).isEqualTo(f.runtimeGrant().credits());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FUNDED", "TEAM_AUTHORIZED"})
    void aLocalAllocationCannotChangeContractOrAuthorizeAnUnrecordedRelease(String mode) {
        f.service.approveGrant(f.runtimeGrant()); authorize("CUSTOMER_KEY");
        f.service.prepareForAuthorizedRelease("release-deployment");
        var unauthorized = release(); unauthorized.setId("unrecorded-release");
        assertThatThrownBy(() -> modes.forRelease(f.deploymentRows.get("deployment"), unauthorized))
            .hasMessageContaining("CORE_AUTHORIZATION_REQUIRED");
        // Even a trusted record for another contract must not silently adopt the local wallet.
        authorizations.save(f.deploymentRows.get("deployment"), f.versionRows.get("version-deployment"), unauthorized,
            "new-apply", mode, new com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsContracts.EffectiveDecision(
                "DISABLED", "BYPASSED", "DISABLED_MANUAL_TEAM", "a".repeat(64), null, null, ProviderUsageAllowanceContract.NOW));
        assertThatThrownBy(() -> modes.forRelease(f.deploymentRows.get("deployment"), unauthorized))
            .hasMessageContaining("EXISTING_CONTRACT_CONFLICT");
    }

    @ParameterizedTest
    @CsvSource({"FUNDED,false", "FUNDED,true", "TEAM_AUTHORIZED,false", "TEAM_AUTHORIZED,true"})
    void modeDriftFailsBeforeAuthorizationAndLeavesTheLocalContractUsable(String mode, boolean allocated) {
        authorize("CUSTOMER_KEY");
        SafeAllowanceProjection active = null;
        if (allocated) {
            f.service.approveGrant(f.runtimeGrant());
            var allocation = f.service.prepareForAuthorizedRelease("release-deployment");
            var store = UUID.randomUUID();
            f.service.markInitializedForAuthorizedRelease("release-deployment", store, allocation.runtimeAllocationFingerprint());
            active = f.service.markActiveForAuthorizedRelease("release-deployment", store, allocation.runtimeAllocationFingerprint());
        }
        var client = mock(DeploymentOperationsClient.class);
        var offers = mock(CustomerOfferDeploymentRepository.class);
        var entitlements = mock(CustomerOfferEntitlementService.class);
        var operations = new DeploymentOperationsService(properties, client, authorizations, modes, offers, entitlements,
            f.mapper, new CustomerOfferCodec(f.mapper));
        properties.setProviderUsageMode(mode);
        properties.setTeamAuthorizedTargets(Set.of("target"));
        var upgrade = release(); upgrade.setId("mode-drift-upgrade");
        assertThatThrownBy(() -> operations.authorize(f.deploymentRows.get("deployment"),
            f.versionRows.get("version-deployment"), upgrade, "mode-drift-upgrade"))
            .hasMessageContaining("EXISTING_CONTRACT_CONFLICT");
        assertThat(authorizations.find(upgrade.getId())).isEmpty();
        assertThat(f.jdbc.queryForList("SELECT provider_usage_mode FROM platform_release_authorizations", String.class))
            .containsExactly("CUSTOMER_KEY");
        verifyNoInteractions(client, offers, entitlements);

        properties.setProviderUsageMode("CUSTOMER_KEY");
        operations.authorize(f.deploymentRows.get("deployment"), f.versionRows.get("version-deployment"), upgrade, "mode-drift-upgrade");
        assertThat(authorizations.find(upgrade.getId()).orElseThrow().providerUsageMode()).isEqualTo("CUSTOMER_KEY");
        assertThat(modes.forRelease(f.deploymentRows.get("deployment"), upgrade)).contains("CUSTOMER_KEY");
        if (allocated) {
            assertThat(f.service.findForAuthorizedRelease("release-deployment")).contains(active);
            assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allocations", Integer.class)).isEqualTo(1);
            assertThat(f.jdbc.queryForObject("SELECT allocated_total_tokens FROM provider_usage_grants", Long.class)).isEqualTo(active.caps().totalTokens());
        } else assertNoDebit();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FUNDED", "TEAM_AUTHORIZED"})
    void losingTheSelfHostedProfileCannotConvertAnExistingLocalContract(String mode) {
        authorize("CUSTOMER_KEY");
        properties.setProviderUsageMode(mode); properties.setTeamAuthorizedTargets(Set.of("target"));
        var defaultInstallation = new ProviderUsageModeResolver(properties, f.jdbc, authorizations, admission(InstallationProperties.Mode.SAAS));
        assertThatThrownBy(() -> defaultInstallation.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("EXISTING_CONTRACT_CONFLICT");
        assertNoDebit();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FUNDED", "TEAM_AUTHORIZED"})
    void incompatibleRecordedModesAreFencedEvenBeforeTheFirstLocalAllocation(String mode) {
        authorize("CUSTOMER_KEY");
        var incompatible = release(); incompatible.setId("incompatible-recorded-release");
        assertThatThrownBy(() -> modes.forRelease(f.deploymentRows.get("deployment"), incompatible))
            .hasMessageContaining("CORE_AUTHORIZATION_REQUIRED");
        authorizations.save(f.deploymentRows.get("deployment"), f.versionRows.get("version-deployment"), incompatible,
            "incompatible-recorded-release", mode, new com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsContracts.EffectiveDecision(
                "DISABLED", "BYPASSED", "DISABLED_MANUAL_TEAM", "b".repeat(64), null, null, ProviderUsageAllowanceContract.NOW));
        assertThatThrownBy(() -> modes.forRelease(f.deploymentRows.get("deployment"), incompatible))
            .hasMessageContaining("EXISTING_CONTRACT_CONFLICT");
        assertNoDebit();
    }

    @Test void localContractProtectionIsTargetScopedAndDoesNotReplaceEstablishedTeamPolicy() {
        authorize("CUSTOMER_KEY");
        properties.setProviderUsageMode("TEAM_AUTHORIZED"); properties.setTeamAuthorizedTargets(Set.of("other-target"));
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "other-target")).isEqualTo("TEAM_AUTHORIZED");
        properties.setProviderUsageMode("FUNDED");
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "other-target")).isEqualTo("FUNDED");
        assertNoDebit();
    }

    @Test void aNewLocalReleaseRetainsTheExactCompanyLimitsAllocationAndActiveStore() {
        f.service.approveGrant(f.runtimeGrant()); authorize("CUSTOMER_KEY");
        var allocation = f.service.prepareForAuthorizedRelease("release-deployment");
        var store = UUID.randomUUID();
        f.service.markInitializedForAuthorizedRelease("release-deployment", store, allocation.runtimeAllocationFingerprint());
        var active = f.service.markActiveForAuthorizedRelease("release-deployment", store, allocation.runtimeAllocationFingerprint());
        var upgrade = release(); upgrade.setId("local-upgrade");
        authorizations.save(f.deploymentRows.get("deployment"), f.versionRows.get("version-deployment"), upgrade,
            "local-upgrade", "CUSTOMER_KEY", new com.ai.fabric.platform.backend.deployment.operations.DeploymentOperationsContracts.EffectiveDecision(
                "DISABLED", "BYPASSED", "DISABLED_MANUAL_TEAM", "b".repeat(64), null, null, ProviderUsageAllowanceContract.NOW));
        f.jdbc.update("INSERT INTO platform_deployment_releases VALUES (?,?,?,?,?,?,?)", "local-upgrade", "deployment",
            "version-deployment", "target", "VERIFYING", "ACTIVE", "artifact");
        properties.setProviderUsageMode("CUSTOMER_KEY");
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("CUSTOMER_KEY");
        assertThat(modes.forRelease(f.deploymentRows.get("deployment"), upgrade)).contains("CUSTOMER_KEY");
        assertThat(f.service.prepareForAuthorizedRelease("local-upgrade")).isEqualTo(active);
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allocations", Integer.class)).isEqualTo(1);
        assertThat(f.jdbc.queryForObject("SELECT allocated_total_tokens FROM provider_usage_grants", Long.class)).isEqualTo(active.caps().totalTokens());
    }

    @Test void aRecordedCustomerKeyDecisionCannotEnableSaasIssuanceOrBypassRevokedOwnership() {
        f.service.approveGrant(f.runtimeGrant()); authorize("CUSTOMER_KEY");
        assertThatThrownBy(() -> service(admission(InstallationProperties.Mode.SAAS)).prepareForAuthorizedRelease("release-deployment"))
            .hasMessageContaining("CUSTOMER_KEY_NOT_SUPPORTED");
        f.secretValue.set(null);
        assertThatThrownBy(() -> f.service.prepareForAuthorizedRelease("release-deployment"))
            .hasMessageContaining("CREDENTIAL_UNRESOLVED");
        assertNoDebit();
    }

    @ParameterizedTest
    @ValueSource(strings = {"gpt-unknown", "gateway", "fallback", "uncapped"})
    void providerExecutionStillRequiresTheReviewedModelsEndpointsAndFiniteOutputCaps(String change) {
        f.service.approveGrant(f.runtimeGrant()); authorize("CUSTOMER_KEY");
        String config = ProviderUsageAllowanceContract.DECLARED_PROVIDER_CONFIG;
        config = switch (change) {
            case "gateway" -> config.replace("\"enableFallback\":false", "\"openaiBaseUrl\":\"http://local-gateway/v1\"");
            case "fallback" -> config.replace("\"enableFallback\":false", "\"enableFallback\":true");
            case "uncapped" -> config.replace("2048", "0");
            default -> config.replace("gpt-4o-mini", change);
        };
        f.versionRows.get("version-deployment").setProviderConfigJson(config);
        assertThatThrownBy(() -> f.service.prepareForAuthorizedRelease("release-deployment"))
            .isInstanceOf(ProviderUsageAllowanceFailure.class);
        assertNoDebit();
    }

    @Test void selectingLocalModePreservesExistingSaasFundingEvenBeforeFirstAllocation() {
        authorize("FUNDED"); properties.setProviderUsageMode("CUSTOMER_KEY");
        f.secretValue.set(null);
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("FUNDED");
        assertThat(modes.forRelease(f.deploymentRows.get("deployment"), release())).contains("FUNDED");
        assertThatThrownBy(() -> f.service.prepareForAuthorizedRelease("release-deployment"))
            .hasMessageContaining("REVIEWED_GRANT_REQUIRED");
        assertNoDebit();
    }

    @Test void historicalFundedUsageNeverBecomesCustomerKeyOrLosesItsStore() {
        f.service.approveGrant(f.runtimeGrant()); authorize("FUNDED");
        var first = f.service.prepareForAuthorizedRelease("release-deployment");
        var store = UUID.randomUUID();
        f.service.markInitializedForAuthorizedRelease("release-deployment", store, first.runtimeAllocationFingerprint());
        var active = f.service.markActiveForAuthorizedRelease("release-deployment", store, first.runtimeAllocationFingerprint());
        properties.setProviderUsageMode("CUSTOMER_KEY");
        String payload = f.jdbc.queryForObject("SELECT payload_json FROM provider_usage_allocations", String.class);
        assertThat(modes.resolve(f.deploymentRows.get("deployment"), "target")).isEqualTo("FUNDED");
        assertThat(f.service.prepareForAuthorizedRelease("release-deployment")).isEqualTo(active);
        assertThat(f.jdbc.queryForObject("SELECT payload_json FROM provider_usage_allocations", String.class)).isEqualTo(payload);
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allocations", Integer.class)).isEqualTo(1);
    }

    @Test void aTeamContractCannotBeSilentlyConvertedOrUsedAsALocalWildcard() {
        authorize("TEAM_AUTHORIZED"); properties.setProviderUsageMode("CUSTOMER_KEY");
        assertThatThrownBy(() -> modes.resolve(f.deploymentRows.get("deployment"), "target"))
            .hasMessageContaining("EXISTING_CONTRACT_CONFLICT");
        assertThat(modes.forRelease(f.deploymentRows.get("deployment"), release())).contains("TEAM_AUTHORIZED");
        assertNoDebit();
    }

    @Test void aNewCustomerKeyAuthorizationCannotAdoptAnUnattributedHistoricalWallet() {
        var grant = f.runtimeGrant(); f.service.approveGrant(grant);
        var old = f.seedHistoricalAllocation(new AllocationCommand(grant.id(), "deployment", "target", grant.credits(),
            grant.binding(), grant.rateCardReference(), ProviderUsageAllowanceCodec.sha256(f.secretValue.get())));
        authorize("CUSTOMER_KEY");
        assertThatThrownBy(() -> f.service.prepareForAuthorizedRelease("release-deployment"))
            .hasMessageContaining("EXISTING_CONTRACT_CONFLICT");
        assertThat(f.jdbc.queryForObject("SELECT approval_id FROM provider_usage_allocations", String.class)).isEqualTo(old.approvalId());
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allocations", Integer.class)).isEqualTo(1);
    }

    private void ownedKey() {
        when(f.secrets.resolve(anyString(), eq("OPENAI_API_KEY"), isNull())).thenAnswer(call -> {
            String key = f.secretValue.get();
            var summary = new DeploymentSecretResolutionSummary(call.getArgument(0), "OPENAI_API_KEY", "fixture", false,
                key != null, "REQUIRE_OVERRIDE", "DEPLOYMENT_OVERRIDE", "DEPLOYMENT", "company-key", null, false, "RESOLVED", "");
            return new ResolvedSecretValue(summary, key, null);
        });
    }

    private SelfHostedProviderUsageAdmission admission(InstallationProperties.Mode mode) {
        return new SelfHostedProviderUsageAdmission(new InstallationProperties(mode), f.targets, f.customers, f.secrets, f.jdbc, authorizations);
    }

    private ProviderUsageAllowanceService service(SelfHostedProviderUsageAdmission policy) {
        return new ProviderUsageAllowanceService(f.source, new DataSourceTransactionManager(f.source), f.mapper,
            f.deployments, f.targets, f.versions, f.customers,
            new PlatformCustomerAccessService(f.users, f.customers, mock(CustomerStaffAccessPolicy.class)),
            f.deploymentAccess, f.secrets, Clock.fixed(ProviderUsageAllowanceContract.NOW, ZoneOffset.UTC), authorizations, policy);
    }

    private void authorize(String mode) {
        f.authorizeRelease("deployment");
        f.jdbc.update("UPDATE platform_release_authorizations SET provider_usage_mode=?", mode);
    }

    private DeploymentReleaseEntity release() {
        var release = new DeploymentReleaseEntity();
        release.setId("release-deployment"); release.setDeploymentId("deployment"); release.setTargetProfileId("target");
        release.setDeploymentVersionId("version-deployment"); release.setSourceArtifactId("artifact");
        release.setProviderType(DeploymentProviderType.COOLIFY);
        return release;
    }

    private void assertNoDebit() {
        assertThat(f.jdbc.queryForObject("SELECT count(*) FROM provider_usage_allocations", Integer.class)).isZero();
        assertThat(f.jdbc.queryForList("SELECT allocated_total_tokens FROM provider_usage_grants", Long.class)).allMatch(value -> value == 0);
    }
}
