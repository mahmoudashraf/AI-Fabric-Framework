package com.ai.fabric.platform.backend.customerselfservice;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.customerselfservice.config.CustomerSelfServiceProperties;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerOfferContracts.TargetIntent;
import com.ai.fabric.platform.backend.customerselfservice.model.CustomerSelfServiceException;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerTargetPlacementService;
import com.ai.fabric.platform.backend.customerselfservice.service.CustomerReviewedCompositionService;
import com.ai.fabric.platform.backend.customerselfservice.entity.CustomerPlacementEvidenceEntity;
import com.ai.fabric.platform.backend.customerselfservice.repository.CustomerPlacementEvidenceRepository;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.*;
import com.ai.fabric.platform.backend.deployment.service.*;
import com.ai.fabric.platform.backend.externalintegration.ReviewedProductionTransfer.OwnerPlacement;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.ai.fabric.platform.backend.customerselfservice.model.CustomerSelfServiceException.Code.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerTargetPlacementServiceTest {
    private final CoolifyTargetProfileResolver resolver = mock(CoolifyTargetProfileResolver.class);
    private final CoolifyApiClient client = mock(CoolifyApiClient.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final CustomerReviewedCompositionService composition = mock(CustomerReviewedCompositionService.class);
    private final CustomerPlacementEvidenceRepository evidenceRepository = mock(CustomerPlacementEvidenceRepository.class);
    private final InstallationProperties installation = mock(InstallationProperties.class);
    private CustomerTargetPlacementService service;
    private DeploymentTargetProfileEntity profile;
    private CoolifyTargetProfileConfig config;
    private CoolifyConnection connection;
    private ObjectNode details;
    private ObjectNode server;

    @Test void reviewedConnectionRequiresOriginalTrustAndPhysicalSeparation() {
        var old = CustomerOfferTestFixtures.profile("old", "prod-server");
        var worker = CustomerOfferTestFixtures.profile("worker", "new-server");
        old.setEnvironmentName("production");
        worker.setEnvironmentName("production");
        var receipt = mock(OwnerPlacement.class);
        when(receipt.source()).thenReturn("old");
        when(receipt.serverUuid()).thenReturn("new-server");
        when(receipt.serverAddress()).thenReturn("192.0.2.1");
        when(receipt.destinationUuid()).thenReturn("destination");
        service.requireReviewedConnectionPlacement(old,worker,receipt);
        assertThatThrownBy(() -> service.requireConfiguredPlacement(worker,TargetIntent.CUSTOMER_PRODUCTION))
            .hasMessageContaining("PLACEMENT_DENIED");
        Runnable validate = () -> service.requireReviewedConnectionPlacement(old,worker,receipt);
        for (String address : List.of("46.224.145.148","46.225.162.106")) {
            when(receipt.serverAddress()).thenReturn(address);
            assertThatThrownBy(validate::run).hasMessageContaining("PLACEMENT_DENIED");
        }
        when(receipt.serverAddress()).thenReturn("192.0.2.1");
        when(receipt.destinationUuid()).thenReturn("not-approved");
        assertThatThrownBy(validate::run).hasMessageContaining("PLACEMENT_DENIED");
        when(receipt.destinationUuid()).thenReturn("destination");
        when(receipt.serverUuid()).thenReturn("other");
        assertThatThrownBy(validate::run).hasMessageContaining("PLACEMENT_DENIED");
        when(receipt.serverUuid()).thenReturn("new-server");
        old.setActive(false);
        assertThatThrownBy(validate::run).hasMessageContaining("PLACEMENT_DENIED");
        verifyNoInteractions(resolver,client);
    }

    @BeforeEach
    void setup() {
        service = new CustomerTargetPlacementService(new CustomerSelfServiceProperties(Map.of(
            TargetIntent.CUSTOMER_STAGING, new CustomerSelfServiceProperties.TrustedServer(
                "stage-server", "46.224.145.148", "host.docker.internal"),
            TargetIntent.CUSTOMER_PRODUCTION, new CustomerSelfServiceProperties.TrustedServer(
                "prod-server", "46.225.162.106", "host.docker.internal")), 60),
            resolver, client, composition, CustomerOfferTestFixtures.codec(), evidenceRepository, installation);
        profile = CustomerOfferTestFixtures.profile("staging-target", "stage-server");
        config = mock(CoolifyTargetProfileConfig.class);
        when(config.serverUuid()).thenReturn("stage-server");
        when(config.destinationUuid()).thenReturn("destination");
        when(composition.profileFingerprint(profile)).thenReturn("profile-hash");
        when(evidenceRepository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        connection = new CoolifyConnection("https://provider.test", "PRIVATE_TOKEN", config);
        when(resolver.requireConnection(profile)).thenReturn(connection);
        details = mapper.createObjectNode().put("serverUuid", "stage-server").put("destinationServerUuid", "stage-server")
            .put("serverReachable", true).put("serverUsable", true).put("destinationUuid", "destination");
        preflight("PASSED", Instant.now().minusSeconds(1));
        server = mapper.createObjectNode().put("uuid", "stage-server").put("ip", "host.docker.internal");
        server.putObject("settings").put("is_reachable", true).put("is_usable", true);
        when(client.getServer(connection, "stage-server")).thenReturn(server);
    }

    @Test
    void acceptsOnlyCurrentVerifiedPhysicalPlacement() {
        profile.setEnvironmentName("production");
        var evidence = service.probeAndRecord(profile, TargetIntent.CUSTOMER_STAGING);
        assertThat(evidence.getProfileFingerprint()).isEqualTo("profile-hash");
        assertThat(evidence.getDestinationUuid()).isEqualTo("destination");
        verify(client).getServer(connection, "stage-server");
    }

    @Test void configuredPlacementPreservesTrustedServerIdentityWithoutAProbeLease() {
        service.requireConfiguredPlacement(profile, TargetIntent.CUSTOMER_STAGING);
        verifyNoInteractions(resolver, client, evidenceRepository);
        profile.setProviderConfigJson("{\"serverUuid\":\"prod-server\",\"destinationUuid\":\"destination\"}");
        assertThatThrownBy(() -> service.requireConfiguredPlacement(profile, TargetIntent.CUSTOMER_STAGING))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, error -> assertThat(error.code()).isEqualTo(PLACEMENT_DENIED));
    }

    @Test
    void mislabeledProductionServerNeverBecomesCustomerStaging() {
        profile.setId("dtp-coolify-prod-staging");
        profile.setEnvironmentName("staging");
        when(config.serverUuid()).thenReturn("prod-server");
        assertCode(PLACEMENT_DENIED);
        verifyNoInteractions(client);
    }

    @Test
    void unreviewedProviderReportedAddressIsDeniedEvenWithCorrectConfiguredUuid() {
        server.put("ip", "other.internal");
        assertCode(PLACEMENT_DENIED);
    }

    @Test
    void actualUuidCannotBeGuessedFromTheProfile() {
        server.put("uuid", "other-server");
        assertCode(PLACEMENT_DENIED);
    }

    @Test
    void destinationMismatchDenies() {
        details.put("destinationServerUuid", "prod-server");
        assertCode(PREFLIGHT_REQUIRED);
    }

    @Test
    void staleWarningAndMissingPreflightDeny() {
        preflight("PASSED", Instant.now().minusSeconds(120));
        assertCode(PREFLIGHT_REQUIRED);
        preflight("WARNING", Instant.now().minusSeconds(1));
        assertCode(PREFLIGHT_REQUIRED);
        when(resolver.preflight(profile)).thenReturn(null);
        assertCode(PREFLIGHT_REQUIRED);
    }

    @Test
    void unavailableCredentialsDoNotLeakProviderErrorsOrFallback() {
        when(resolver.requireConnection(profile)).thenThrow(new IllegalStateException("PRIVATE_CREDENTIAL_REF"));
        assertCode(PREFLIGHT_REQUIRED);
    }

    @Test
    void missingTrustedConfigurationAndSharedServerTrustDeny() {
        service = new CustomerTargetPlacementService(new CustomerSelfServiceProperties(null, 0), resolver, client, composition,
            CustomerOfferTestFixtures.codec(), evidenceRepository, installation);
        assertCode(TRUSTED_PLACEMENT_REQUIRED);
        var trusted = new CustomerSelfServiceProperties.TrustedServer(
            "prod-server", "46.225.162.106", "host.docker.internal");
        service = new CustomerTargetPlacementService(new CustomerSelfServiceProperties(Map.of(
            TargetIntent.CUSTOMER_STAGING, trusted, TargetIntent.CUSTOMER_PRODUCTION, trusted), 60), resolver, client, composition,
            CustomerOfferTestFixtures.codec(), evidenceRepository, installation);
        assertCode(TRUSTED_PLACEMENT_REQUIRED);
    }

    @Test void selfHostedProbesBothTargetsOnTheSameTrustedHostWithSeparateEvidence() {
        sharedSelfHosted();
        var staging = service.probeAndRecord(profile, TargetIntent.CUSTOMER_STAGING);
        var production = CustomerOfferTestFixtures.profile("production-target", "stage-server");
        production.setProviderConfigJson("{\"serverUuid\":\"stage-server\",\"destinationUuid\":\"prod-destination\"}");
        var prodConfig = mock(CoolifyTargetProfileConfig.class);
        when(prodConfig.serverUuid()).thenReturn("stage-server");
        when(prodConfig.destinationUuid()).thenReturn("prod-destination");
        var prodConnection = new CoolifyConnection("https://provider.test", "PRIVATE_TOKEN", prodConfig);
        when(resolver.requireConnection(production)).thenReturn(prodConnection);
        when(composition.profileFingerprint(production)).thenReturn("prod-profile-hash");
        var prodDetails = details.deepCopy().put("destinationUuid", "prod-destination");
        when(resolver.preflight(production)).thenReturn(new DeploymentProviderPreflightSummary(production.getId(), DeploymentProviderType.COOLIFY,
            "PASSED", "not exposed", "https://provider.test", "4", List.of("destination_server_matches"), prodDetails, Instant.now().minusSeconds(1)));
        when(client.getServer(prodConnection, "stage-server")).thenReturn(server);

        service.requireConfiguredPlacement(profile, TargetIntent.CUSTOMER_STAGING);
        service.requireConfiguredPlacement(production, TargetIntent.CUSTOMER_PRODUCTION);
        var prod = service.probeAndRecord(production, TargetIntent.CUSTOMER_PRODUCTION);
        assertThat(prod.getServerUuid()).isEqualTo(staging.getServerUuid());
        assertThat(prod.getTargetProfileId()).isNotEqualTo(staging.getTargetProfileId());
        assertThat(prod.getDestinationUuid()).isEqualTo("prod-destination");
        assertThat(prod.getIntent()).isEqualTo(TargetIntent.CUSTOMER_PRODUCTION);
        when(evidenceRepository.findById(staging.getId())).thenReturn(Optional.of(staging));
        when(evidenceRepository.findById(prod.getId())).thenReturn(Optional.of(prod));
        assertThat(service.requireEvidenceById(production, TargetIntent.CUSTOMER_PRODUCTION, prod.getId())).isEqualTo(prod);
        assertThatThrownBy(() -> service.requireEvidenceById(production, TargetIntent.CUSTOMER_PRODUCTION, staging.getId()))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(PLACEMENT_DENIED));
        verify(client).getServer(connection, "stage-server");
        verify(client).getServer(prodConnection, "stage-server");
        verify(evidenceRepository, times(2)).saveAndFlush(any());
    }

    @Test void selfHostedNeverSkipsTrustedConfigurationPreflightOrEvidenceIdentity() {
        sharedSelfHosted();
        server.put("ip", "untrusted.internal");
        assertCode(PLACEMENT_DENIED);
        server.put("ip", "host.docker.internal");
        details.put("destinationServerUuid", "untrusted-server");
        assertCode(PREFLIGHT_REQUIRED);
        details.put("destinationServerUuid", "stage-server");
        preflight("PASSED", Instant.now().minusSeconds(120));
        assertCode(PREFLIGHT_REQUIRED);
        preflight("PASSED", Instant.now().minusSeconds(1));
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().minusSeconds(120), Instant.now().minusSeconds(60)));
        assertCachedCode(PLACEMENT_EVIDENCE_STALE);
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "foreign-destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59)));
        assertCachedCode(PLACEMENT_DENIED);
        profile.setActive(false);
        assertThatThrownBy(() -> service.requireConfiguredPlacement(profile, TargetIntent.CUSTOMER_STAGING))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(PLACEMENT_DENIED));
        profile.setActive(true);
        service = new CustomerTargetPlacementService(new CustomerSelfServiceProperties(null, 60), resolver, client, composition,
            CustomerOfferTestFixtures.codec(), evidenceRepository, installation);
        assertCode(TRUSTED_PLACEMENT_REQUIRED);
    }

    private void sharedSelfHosted() {
        when(installation.selfHosted()).thenReturn(true);
        var trusted = new CustomerSelfServiceProperties.TrustedServer("stage-server", "46.224.145.148", "host.docker.internal");
        service = new CustomerTargetPlacementService(new CustomerSelfServiceProperties(Map.of(
            TargetIntent.CUSTOMER_STAGING, trusted, TargetIntent.CUSTOMER_PRODUCTION, trusted), 60), resolver, client, composition,
            CustomerOfferTestFixtures.codec(), evidenceRepository, installation);
    }

    @Test void cachedAdmissionValidationHasNoProviderCallsAndMissingEvidenceDenies() {
        var proof = proof("profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59));
        cached(proof);
        assertThat(service.requireFreshEvidence(profile, TargetIntent.CUSTOMER_STAGING)).isEqualTo(proof);
        verifyNoInteractions(resolver, client);
        cached(null);
        assertCachedCode(PLACEMENT_EVIDENCE_REQUIRED);
        verifyNoInteractions(resolver, client);
    }

    @Test void staleExpiredAndFutureEvidenceDenyWithoutRefreshingInsideAdmission() {
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().minusSeconds(120), Instant.now().plusSeconds(10)));
        assertCachedCode(PLACEMENT_EVIDENCE_STALE);
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().minusSeconds(1), Instant.now().minusSeconds(1)));
        assertCachedCode(PLACEMENT_EVIDENCE_STALE);
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().plusSeconds(1), Instant.now().plusSeconds(60)));
        assertCachedCode(PLACEMENT_EVIDENCE_STALE);
        verifyNoInteractions(resolver, client);
    }

    @Test void profileFingerprintServerAddressUuidAndDestinationMismatchDeny() {
        cached(proof("old-profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59)));
        assertCachedCode(PLACEMENT_DENIED);
        cached(proof("profile-hash", "prod-server", "46.224.145.148", "destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59)));
        assertCachedCode(PLACEMENT_DENIED);
        cached(proof("profile-hash", "stage-server", "46.225.162.106", "destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59)));
        assertCachedCode(PLACEMENT_DENIED);
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "other-destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59)));
        assertCachedCode(PLACEMENT_DENIED);
        verifyNoInteractions(resolver, client);
    }

    @Test void historicalPlacementIdentityRequiresGenuineFreshProbeForTheSameTrustedPhysicalProfile() {
        var old = proof("profile-hash", "stage-server", "46.224.145.148", "destination",
            Instant.now().minusSeconds(900), Instant.now().minusSeconds(840));
        var fresh = service.probeAndRecord(profile, TargetIntent.CUSTOMER_STAGING);
        when(evidenceRepository.findById("evidence")).thenReturn(Optional.of(old));
        when(evidenceRepository.findById(fresh.getId())).thenReturn(Optional.of(fresh));

        assertThat(service.requireEvidenceIdentity(profile, TargetIntent.CUSTOMER_STAGING, "evidence", fresh.getId())).isSameAs(old);
        assertThat(old.getCheckedAt()).isBefore(Instant.now().minusSeconds(600));
        assertThat(old.getExpiresAt()).isBefore(Instant.now());
        verify(resolver).preflight(profile);
        verify(client).getServer(connection, "stage-server");
        verify(evidenceRepository).saveAndFlush(fresh);
        assertThatThrownBy(() -> service.requireEvidenceById(profile, TargetIntent.CUSTOMER_STAGING, "evidence"))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(PLACEMENT_EVIDENCE_STALE));
    }

    @Test void operationalReadsAcceptOnlyRecordedIdentityWithoutRenewingItsExpiredLease() {
        var old = proof("profile-hash", "stage-server", "46.224.145.148", "destination",
            Instant.now().minusSeconds(3600), Instant.now().minusSeconds(3540));
        cached(old);

        assertThat(service.requireOperationalReadEvidence(profile, TargetIntent.CUSTOMER_STAGING)).isSameAs(old);
        assertCachedCode(PLACEMENT_EVIDENCE_STALE);
        assertThat(old.getExpiresAt()).isBefore(Instant.now());
        verifyNoInteractions(resolver, client);
        verify(evidenceRepository, never()).saveAndFlush(any());
        cached(null);
        assertReadCode(PLACEMENT_EVIDENCE_REQUIRED);
    }

    @Test void expiredReadIdentityNeverAuthorizesForeignFingerprintTargetIntentOrPhysicalPlacement() {
        var oldTime = Instant.now().minusSeconds(3600);
        for (var old : List.of(
            proof("old-profile", "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)),
            proof("profile-hash", "other-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)),
            proof("profile-hash", "stage-server", "foreign-address", "destination", oldTime, oldTime.plusSeconds(60)),
            proof("profile-hash", "stage-server", "46.224.145.148", "foreign-destination", oldTime, oldTime.plusSeconds(60)),
            new CustomerPlacementEvidenceEntity("evidence", "foreign-profile", TargetIntent.CUSTOMER_STAGING, "profile-hash",
                "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)),
            new CustomerPlacementEvidenceEntity("evidence", profile.getId(), TargetIntent.CUSTOMER_PRODUCTION, "profile-hash",
                "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)))) {
            cached(old);
            assertReadCode(PLACEMENT_DENIED);
        }
        verifyNoInteractions(resolver, client);
    }

    @Test void operationalReadStillRequiresActiveProfileCurrentTrustedConfigurationAndGenuineProofTimes() {
        var oldTime = Instant.now().minusSeconds(3600);
        cached(proof("profile-hash", "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)));
        profile.setActive(false);
        assertReadCode(PLACEMENT_DENIED);
        profile.setActive(true);
        profile.setProviderType(DeploymentProviderType.RAILWAY_STUB);
        assertReadCode(PLACEMENT_DENIED);
        profile.setProviderType(DeploymentProviderType.COOLIFY);
        profile.setProviderConfigJson("{\"serverUuid\":\"other-server\",\"destinationUuid\":\"destination\"}");
        assertReadCode(PLACEMENT_DENIED);
        profile.setProviderConfigJson("{\"serverUuid\":\"stage-server\",\"destinationUuid\":\"other-destination\"}");
        assertReadCode(PLACEMENT_DENIED);
        profile.setProviderConfigJson("{\"serverUuid\":\"stage-server\",\"destinationUuid\":\"destination\"}");
        for (var invalid : List.of(
            proof("profile-hash", "stage-server", "46.224.145.148", "destination", null, oldTime),
            proof("profile-hash", "stage-server", "46.224.145.148", "destination", oldTime, null),
            proof("profile-hash", "stage-server", "46.224.145.148", "destination", oldTime, oldTime),
            proof("profile-hash", "stage-server", "46.224.145.148", "destination", Instant.now().plusSeconds(30), Instant.now().plusSeconds(60)))) {
            cached(invalid);
            assertReadCode(PLACEMENT_DENIED);
        }
        verifyNoInteractions(resolver, client);
    }

    @Test void historicalIdentityNeverSubstitutesForMissingStaleOrForeignCurrentEvidence() {
        var old = proof("profile-hash", "stage-server", "46.224.145.148", "destination",
            Instant.now().minusSeconds(900), Instant.now().minusSeconds(840));
        when(evidenceRepository.findById("evidence")).thenReturn(Optional.of(old));
        when(evidenceRepository.findById("fresh")).thenReturn(Optional.empty());
        assertIdentityCode(PLACEMENT_EVIDENCE_REQUIRED);
        when(evidenceRepository.findById("fresh")).thenReturn(Optional.of(old));
        assertIdentityCode(PLACEMENT_EVIDENCE_STALE);
        when(evidenceRepository.findById("fresh")).thenReturn(Optional.of(proof("profile-hash", "prod-server",
            "46.224.145.148", "destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59))));
        assertIdentityCode(PLACEMENT_DENIED);
        verifyNoInteractions(resolver, client);
    }

    @Test void freshProbeCannotAuthorizeForeignHistoricalProfileIntentOrPhysicalIdentity() {
        when(evidenceRepository.findById("fresh")).thenReturn(Optional.of(proof("profile-hash", "stage-server",
            "46.224.145.148", "destination", Instant.now().minusSeconds(1), Instant.now().plusSeconds(59))));
        var oldTime = Instant.now().minusSeconds(900);
        for (var old : List.of(
            proof("old-profile", "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)),
            proof("profile-hash", "other-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)),
            proof("profile-hash", "stage-server", "foreign-address", "destination", oldTime, oldTime.plusSeconds(60)),
            proof("profile-hash", "stage-server", "46.224.145.148", "foreign-destination", oldTime, oldTime.plusSeconds(60)),
            new CustomerPlacementEvidenceEntity("evidence", "foreign-profile", TargetIntent.CUSTOMER_STAGING, "profile-hash",
                "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)),
            new CustomerPlacementEvidenceEntity("evidence", profile.getId(), TargetIntent.CUSTOMER_PRODUCTION, "profile-hash",
                "stage-server", "46.224.145.148", "destination", oldTime, oldTime.plusSeconds(60)))) {
            when(evidenceRepository.findById("evidence")).thenReturn(Optional.of(old));
            assertIdentityCode(PLACEMENT_DENIED);
        }
        verifyNoInteractions(resolver, client);
    }

    private void assertIdentityCode(CustomerSelfServiceException.Code code) {
        assertThatThrownBy(() -> service.requireEvidenceIdentity(profile, TargetIntent.CUSTOMER_STAGING, "evidence", "fresh"))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }

    private void assertReadCode(CustomerSelfServiceException.Code code) {
        assertThatThrownBy(() -> service.requireOperationalReadEvidence(profile, TargetIntent.CUSTOMER_STAGING))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }

    private void preflight(String status, Instant checkedAt) {
        when(resolver.preflight(profile)).thenReturn(new DeploymentProviderPreflightSummary(profile.getId(), DeploymentProviderType.COOLIFY,
            status, "not exposed", "https://provider.test", "4", List.of("destination_server_matches"), details, checkedAt));
    }
    private void assertCode(CustomerSelfServiceException.Code code) {
        assertThatThrownBy(() -> service.probeAndRecord(profile, TargetIntent.CUSTOMER_STAGING))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
    private void assertCachedCode(CustomerSelfServiceException.Code code) {
        assertThatThrownBy(() -> service.requireFreshEvidence(profile, TargetIntent.CUSTOMER_STAGING))
            .isInstanceOfSatisfying(CustomerSelfServiceException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
    private void cached(CustomerPlacementEvidenceEntity evidence) {
        when(evidenceRepository.findFirstByTargetProfileIdAndIntentAndProfileFingerprintOrderByCheckedAtDesc(
            "staging-target", TargetIntent.CUSTOMER_STAGING, "profile-hash")).thenReturn(Optional.ofNullable(evidence));
    }
    private CustomerPlacementEvidenceEntity proof(String hash, String uuid, String address, String destination, Instant checkedAt, Instant expiresAt) {
        return new CustomerPlacementEvidenceEntity("evidence", "staging-target", TargetIntent.CUSTOMER_STAGING, hash, uuid, address, destination, checkedAt, expiresAt);
    }
}
