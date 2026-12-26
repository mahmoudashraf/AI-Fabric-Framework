package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.customerselfservice.repository.CustomerOfferDeploymentRepository;
import com.ai.fabric.platform.backend.deployment.authority.DeploymentRuntimeAuthorityService;
import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentProviderResourceHandleEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderResourceActionSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayArtifactUrlsSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningPlanSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningServicesSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayServicePlanSummary;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentProviderResourceHandleRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentRepository;
import com.ai.fabric.platform.backend.deployment.repository.DeploymentTargetProfileRepository;
import com.ai.fabric.platform.backend.secret.service.PlatformSecretService;
import com.ai.fabric.platform.backend.tenant.entity.PlatformCustomerEntity;
import com.ai.fabric.platform.backend.tenant.repository.PlatformCustomerRepository;
import com.ai.fabric.platform.backend.vectorization.service.VectorizationRunnerProvisioningService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CoolifyDeploymentProviderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void brokeredMcpApplyVerifiesMetadataWithoutReprovisioningSharedGateway() throws Exception {
        var provider = provider();
        var readiness = mock(com.ai.fabric.platform.backend.mcp.runtime.McpConnectionReadiness.class);
        var provisioning = mock(PlatformManagedProductProvisioningService.class);
        ReflectionTestUtils.setField(provider, "mcpReadiness", readiness);
        provider.setPlatformManagedProductProvisioningService(provisioning);
        var config = objectMapper.readTree("{\"actions\":[{\"name\":\"search\",\"adapterType\":\"mcp-tool\",\"execution\":{\"mcp\":{\"connectionId\":\"mcp-owned\"}}}]}");
        var version = new DeploymentVersionEntity(); version.setDeploymentId("dep-owned");
        version.setActionsConfigJson(config.toString());
        version.setManifestJson(objectMapper.createObjectNode().set("actionsConfig", config).toString());
        var profile = new DeploymentTargetProfileEntity(); profile.setId("target-owned");
        ReflectionTestUtils.invokeMethod(provider, "ensureManagedProductDependencies", profile, version, mock(ProvisioningProgressTracker.class));
        verify(readiness).verify("dep-owned", "target-owned", config);
        verifyNoInteractions(provisioning);
    }

    @Test
    void explicitEmptyAffinityClearsRolePinWithoutFallingBackToGenericPin() throws Exception {
        var defaults = objectMapper.readTree("{\"limitsCpuSet\":\"3\",\"runtimeLimitsCpuSet\":\"\"}");
        CoolifyApplicationRuntimeSettings runtime = ReflectionTestUtils.invokeMethod(
            provider(), "serviceRuntimeSettings", defaults, "runtime");
        CoolifyApplicationRuntimeSettings connector = ReflectionTestUtils.invokeMethod(
            provider(), "serviceRuntimeSettings", defaults, "connector");
        assertThat(runtime.limitsCpuSet()).isEmpty();
        assertThat(connector.limitsCpuSet()).isEqualTo("3");
    }

    @Test
    void profilesChangeOnlySelectedJvmAndRollbackRestoresSeededOptions() throws Exception {
        var provider = provider();
        var expected = objectMapper.readTree(getClass().getResource("/brain-jvm-profiles.json"));
        String runtime = expected.get("standard").get("runtime").asText();
        String connector = expected.get("standard").get("connector").asText();
        var defaults = objectMapper.createObjectNode()
            .put("runtimeJavaOpts", runtime).put("connectorJavaOpts", connector)
            .put("runtimeLimitsMemory", "768MiB").put("connectorLimitsMemory", "512m")
            .put("javaOpts", "-Xmx99m").put("runtimeJvmProfile", "idle-v1");
        java.util.function.Function<String, String> options = role ->
            ReflectionTestUtils.invokeMethod(provider, "serviceJavaOptions", defaults, role);

        assertThat(options.apply("runtime")).isEqualTo(expected.get("idle-v1").get("runtime").asText());
        assertThat(options.apply("connector")).isEqualTo(connector);
        defaults.put("connectorJvmProfile", "idle-v1");
        assertThat(options.apply("connector")).isEqualTo(expected.get("idle-v1").get("connector").asText());
        defaults.put("runtimeJvmProfile", "compact-v1").put("connectorJvmProfile", "compact-v1");
        assertThat(options.apply("runtime")).isEqualTo(expected.get("compact-v1").get("runtime").asText());
        assertThat(options.apply("connector")).isEqualTo(expected.get("compact-v1").get("connector").asText());
        assertThat(options.apply("vectorization-runner")).isEqualTo("-Xmx99m");
        defaults.remove("runtimeJvmProfile");
        defaults.remove("connectorJvmProfile");
        assertThat(options.apply("runtime")).isEqualTo(runtime);
        assertThat(options.apply("connector")).isEqualTo(connector);
    }

    @Test
    void newBrainTrialNeverUsesReleaseOrUpdateTimeForOlderBrains() {
        var provider = provider();
        var brain = deployment();
        String original = "-XX:ActiveProcessorCount=1 -Xms64m -Xmx768m";
        var defaults = objectMapper.createObjectNode()
            .put("runtimeJavaOpts", original).put("runtimeLimitsMemory", "1g")
            .put("runtimeJvmProfile", "compact-v1").put("brainJvmProfileCreatedFrom", "2026-05-02T00:00:00Z");
        java.util.function.Supplier<String> options = () ->
            ReflectionTestUtils.invokeMethod(provider, "deploymentJavaOptions", defaults, "runtime", brain, false);
        brain.setUpdatedAt(Instant.parse("2026-06-01T00:00:00Z"));
        assertThat(options.get()).isEqualTo(original);
        brain.setCreatedAt(null);
        assertThat(options.get()).isEqualTo(original);
        brain.setCreatedAt(Instant.parse("2026-05-02T00:00:00Z"));
        assertThat(options.get()).contains("-Xmx384m");
        defaults.remove("runtimeJvmProfile");
        assertThat(options.get()).isEqualTo(original);
    }

    @Test
    void malformedNewBrainCutoffDoesNotSelectEveryDeployment() {
        var provider = provider();
        var profile = profile();
        for (String value : List.of("null", "true", "\"\"", "\"2026-05-02T12:00:00\"")) {
            profile.setResourceDefaultsJson("{\"brainJvmProfileCreatedFrom\":" + value + "}");
            assertThatThrownBy(() -> provider.preflight(profile))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("brainJvmProfileCreatedFrom");
        }
    }

    @Test
    void rejectsUnsafeJvmTrialDuringPreflightInsteadOfOverwritingCustomSettings() {
        var provider = provider();
        var profile = profile();
        var defaults = objectMapper.createObjectNode()
            .put("runtimeJvmProfile", "compact-v1")
            .put("runtimeJavaOpts", "-XX:ActiveProcessorCount=1 -Xms64m -Xmx768m");
        for (String memory : List.of("", "767m", "8wrong", "9223372036854775807g")) {
            profile.setResourceDefaultsJson(defaults.put("runtimeLimitsMemory", memory).toString());
            assertThatThrownBy(() -> provider.preflight(profile))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("768 MiB");
        }
        defaults.put("runtimeLimitsMemory", "1g")
            .put("connectorJvmProfile", "compact-v1")
            .put("connectorJavaOpts", "-XX:ActiveProcessorCount=1 -Xms32m -Xmx512m")
            .put("connectorLimitsMemory", "511m");
        profile.setResourceDefaultsJson(defaults.toString());
        assertThatThrownBy(() -> provider.preflight(profile)).hasMessageContaining("512 MiB");
        defaults.put("connectorLimitsMemory", "512m");
        for (String original : List.of("", "-Xmx400m", "-XX:ActiveProcessorCount=1 -Xms32m -Xmx512m -Xss1m")) {
            profile.setResourceDefaultsJson(defaults.put("connectorJavaOpts", original).toString());
            assertThatThrownBy(() -> provider.preflight(profile)).hasMessageContaining("standard connector");
        }
        profile.setResourceDefaultsJson(defaults.put("connectorJvmProfile", "unknown").toString());
        assertThatThrownBy(() -> provider.preflight(profile)).hasMessageContaining("idle-v1 or compact-v1");
    }

    @Test
    void everyJvmRoleReceivesAnExplicitBoundedStartupHealthBudget() throws Exception {
        var defaults = objectMapper.readTree("{\"runtimeHealthCheckStartPeriodSeconds\":240}");
        for (String role : List.of("runtime", "connector", "vectorization-runner")) {
            CoolifyApplicationRuntimeSettings settings = ReflectionTestUtils.invokeMethod(
                provider(), "serviceRuntimeSettings", defaults, role);
            assertThat(settings).isEqualTo(new CoolifyApplicationRuntimeSettings(
                10, 5, 18, "runtime".equals(role) ? 240 : 180, null, null, null, null, null));
        }
    }

    @Test
    void explicitRoleHealthSettingsOverrideGenericSettingsWithoutAffectingOtherRoles() throws Exception {
        var defaults = objectMapper.readTree("""
            {"healthCheckIntervalSeconds":7,"healthCheckTimeoutSeconds":8,
             "healthCheckRetries":9,"healthCheckStartPeriodSeconds":120,
             "connectorHealthCheckIntervalSeconds":11,"connectorHealthCheckTimeoutSeconds":12,
             "connectorHealthCheckRetries":13,"connectorHealthCheckStartPeriodSeconds":240}
            """);
        CoolifyApplicationRuntimeSettings connector = ReflectionTestUtils.invokeMethod(
            provider(), "serviceRuntimeSettings", defaults, "connector");
        assertThat(connector).isEqualTo(new CoolifyApplicationRuntimeSettings(
            11, 12, 13, 240, null, null, null, null, null));
        for (String role : List.of("runtime", "vectorization-runner")) {
            CoolifyApplicationRuntimeSettings settings = ReflectionTestUtils.invokeMethod(
                provider(), "serviceRuntimeSettings", defaults, role);
            assertThat(settings).isEqualTo(new CoolifyApplicationRuntimeSettings(
                7, 8, 9, 120, null, null, null, null, null));
        }
    }

    @Test
    void invalidExplicitHealthSettingsNeverSilentlyUseTheStartupDefault() throws Exception {
        for (String invalid : List.of("0", "-1", "not-a-number")) {
            var defaults = objectMapper.createObjectNode().put("connectorHealthCheckRetries", invalid);
            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(
                provider(), "serviceRuntimeSettings", defaults, "connector"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("connectorHealthCheckRetries must be a positive integer");
        }
    }

    @Test
    void reviewedImageDigestControlsTheActualCoolifyPullAndRejectsTagDrift() {
        var image = artifact(); image.setImageDigest("sha256:" + "a".repeat(64));
        assertThat(CoolifyDeploymentProvider.sourceImageTag(image)).isEqualTo("sha256-" + "a".repeat(64));
        var exact = new CoolifyApplicationSummary("app", "runtime", null, "running:healthy", image.getImageRepository(),
            "sha256-" + "a".repeat(64), objectMapper.createObjectNode());
        CoolifyDeploymentProvider.requireImmutableRuntimeImage(image, exact);
        var mutableTag = new CoolifyApplicationSummary("app", "runtime", null, "running:healthy", image.getImageRepository(),
            image.getImageTag(), objectMapper.createObjectNode());
        assertThatThrownBy(() -> CoolifyDeploymentProvider.requireImmutableRuntimeImage(image, mutableTag))
            .hasMessage("COOLIFY_SOURCE_IMAGE_DIGEST_DRIFT");
        image.setImageDigest("sha256:not-a-digest");
        assertThatThrownBy(() -> CoolifyDeploymentProvider.sourceImageTag(image))
            .hasMessage("COOLIFY_SOURCE_IMAGE_DIGEST_INVALID");
    }

    @Test
    void productizedRuntimeDatabaseRequiresExplicitBoundedCapacity() throws Exception {
        var offers = mock(CustomerOfferDeploymentRepository.class);
        when(offers.existsById("dep-123")).thenReturn(true);
        CoolifyDeploymentProvider provider = provider();
        provider.setCustomerOfferDeploymentRepository(offers);
        DeploymentTargetProfileEntity profile = profile();

        assertThatThrownBy(() -> provider.runtimeDatabaseCapacity(
            deployment(), profile, objectMapper.readTree("{}")))
            .hasMessageContaining("RUNTIME_DATABASE_CAPACITY_INVALID");

        var settings = provider.runtimeDatabaseCapacity(deployment(), profile, objectMapper.readTree(
            "{\"runtimeDatabaseCpuMillicores\":250,\"runtimeDatabaseMemoryMiB\":512}"));
        assertThat(settings.limitsCpus()).isEqualTo("0.250");
        assertThat(settings.limitsMemory()).isEqualTo("512M");
    }

    @Test void independentOperationsKeepsDatabaseLimitsWithoutRequiringAReservation() throws Exception {
        var offers = mock(CustomerOfferDeploymentRepository.class);
        when(offers.existsById("dep-123")).thenReturn(true);
        var provider = provider(); provider.setCustomerOfferDeploymentRepository(offers);
        var limits = provider.runtimeDatabaseCapacity(deployment(), profile(), objectMapper.readTree(
            "{\"runtimeDatabaseCpuMillicores\":250,\"runtimeDatabaseMemoryMiB\":512}"));
        assertThat(limits.limitsCpus()).isEqualTo("0.250"); assertThat(limits.limitsMemory()).isEqualTo("512M");
        assertThatThrownBy(() -> provider.runtimeDatabaseCapacity(deployment(), profile(), objectMapper.readTree("{}")))
            .hasMessageContaining("RUNTIME_DATABASE_CAPACITY_INVALID");
    }

    @Test void coldReplacementStopsOwnedWorkersThenRuntimeWithoutDrainOrRuntimeAccess() throws Exception {
        var provider = org.mockito.Mockito.spy(provider());
        var connection = new CoolifyConnection("https://coolify.test", "private", mock(CoolifyTargetProfileConfig.class));
        var runtime = application("runtime-uuid", "running:healthy");
        var connector = application("connector-uuid", "running:healthy");
        var runner = application("runner-uuid", "running:healthy");
        var defaults = objectMapper.createObjectNode();
        var tracker = mock(ProvisioningProgressTracker.class);
        org.mockito.Mockito.doReturn("native-stop-observed").when(provider)
            .stopApplicationBeforeSingleWriterReplacement(eq(connection), any(), eq(defaults), eq(tracker));
        provider.stopBeforeColdReplacement(connection, runtime, connector, runner, defaults, tracker);
        var order = inOrder(provider);
        order.verify(provider).stopApplicationBeforeSingleWriterReplacement(connection, connector, defaults, tracker);
        order.verify(provider).stopApplicationBeforeSingleWriterReplacement(connection, runner, defaults, tracker);
        order.verify(provider).stopApplicationBeforeSingleWriterReplacement(connection, runtime, defaults, tracker);
        org.mockito.Mockito.doThrow(new IllegalStateException("NATIVE_STOP_UNCONFIRMED")).when(provider)
            .stopApplicationBeforeSingleWriterReplacement(connection, connector, defaults, tracker);
        assertThatThrownBy(() -> provider.stopBeforeColdReplacement(connection, runtime, connector, runner, defaults, tracker))
            .hasMessage("NATIVE_STOP_UNCONFIRMED");
    }

    @Test void coldReplacementUsesNativeStopReadbackForEveryOwnedRoleInOrder() {
        var api = mock(CoolifyApiClient.class);
        var provider = provider(api);
        var connection = connection();
        var runtime = application("runtime-uuid", "running:healthy");
        var connector = application("connector-uuid", "running:healthy");
        var runner = application("runner-uuid", "running:healthy");
        for (String id : List.of(connector.uuid(), runner.uuid(), runtime.uuid())) {
            when(api.getApplication(connection, id)).thenReturn(
                Optional.of(application(id, "running:healthy")), Optional.of(application(id, "exited:unhealthy")));
        }

        provider.stopBeforeColdReplacement(connection, runtime, connector, runner,
            objectMapper.createObjectNode(), ProvisioningProgressTracker.noop());

        var order = inOrder(api);
        for (String id : List.of(connector.uuid(), runner.uuid(), runtime.uuid())) {
            order.verify(api).getApplication(connection, id);
            order.verify(api).stop(connection, id, false);
            order.verify(api).getApplication(connection, id);
        }
        verifyNoMoreInteractions(api);
    }

    @Test void coldReplacementCannotStopLaterRolesWhenAnOwnedRoleHasUnknownNativeState() {
        var api = mock(CoolifyApiClient.class);
        var provider = provider(api);
        var connection = connection();
        var connector = application("connector-uuid", "unknown");
        when(api.getApplication(connection, connector.uuid())).thenReturn(Optional.of(connector));

        assertThatThrownBy(() -> provider.stopBeforeColdReplacement(connection,
            application("runtime-uuid", "running:healthy"), connector,
            application("runner-uuid", "running:healthy"), objectMapper.createObjectNode(),
            ProvisioningProgressTracker.noop())).hasMessageContaining("authoritatively report");

        verify(api).getApplication(connection, connector.uuid());
        verifyNoMoreInteractions(api);
    }

    @Test
    void productizedCoolifyReleaseFailsClosedWithoutFrozenTargetAuthority() {
        var offers = mock(CustomerOfferDeploymentRepository.class);
        when(offers.existsById("dep-123")).thenReturn(true);
        CoolifyDeploymentProvider provider = provider();
        provider.setCustomerOfferDeploymentRepository(offers);

        assertThatThrownBy(() -> provider.mergeFrozenRuntimeAuthorityEnvironment(
            deployment(), version(), release(), "runtime", new LinkedHashMap<>()
        )).isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("frozen target authority");
    }


    @Test
    void privateManagedTasksRequireFrozenAuthorityWithoutAnOfferOrPublicAccess() {
        var provider = provider();
        var candidate = version();
        candidate.setSecurityConfigJson("{\"publicRuntimeBootstrapEnabled\":false}");
        candidate.setBehaviorConfigJson("{\"managedTasks\":{\"enabled\":true}}");

        assertThatThrownBy(() -> provider.mergeFrozenRuntimeAuthorityEnvironment(
            deployment(), candidate, release(), "runtime", new LinkedHashMap<>()))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("frozen target authority");

        candidate.setBehaviorConfigJson("{\"managedTasks\":{\"enabled\":false}}");
        provider.mergeFrozenRuntimeAuthorityEnvironment(deployment(), candidate, release(), "runtime", new LinkedHashMap<>());
    }

    @Test
    void exactReleaseAuthorityOverridesServicePlanAndResolvesManagedSecretsWithoutLeakingReferences() {
        PlatformSecretService secrets = mock(PlatformSecretService.class);
        when(secrets.resolveSecret("TARGET_KEY")).thenReturn("resolved-target-secret");
        var authorities = mock(DeploymentRuntimeAuthorityService.class);
        var release = release();
        release.setRuntimeAuthoritySnapshotId("snapshot-1");
        release.setRuntimeAuthorityFingerprint("a".repeat(64));
        when(authorities.releaseEnvironmentPlanForProvisioning(any(), any(), eq(release))).thenReturn(
            new RuntimeAuthorityBinding.EnvironmentPlan(
                Map.of(
                    "AI_FABRIC_RUNTIME_DEPLOYMENT_ID", "dep-123",
                    "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY", "${secret:TARGET_KEY}"
                ),
                Map.of("APP_ADMIN_API_KEY", "${secret:TARGET_KEY}")
            )
        );
        CoolifyDeploymentProvider provider = fixtureProvider(
            mock(DeploymentTargetProfileRepository.class),
            mock(DeploymentProviderResourceHandleRepository.class),
            mock(DeploymentSourceArtifactService.class),
            mock(RailwayProvisioningPlanService.class),
            mock(CoolifyTargetProfileResolver.class),
            mock(CoolifyApiClient.class),
            secrets,
            objectMapper
        );
        provider.setDeploymentRuntimeAuthorityService(authorities);
        var environment = new LinkedHashMap<String, CoolifyEnvVar>();
        environment.put("AI_FABRIC_RUNTIME_DEPLOYMENT_ID", new CoolifyEnvVar(
            "AI_FABRIC_RUNTIME_DEPLOYMENT_ID", "unsafe-service-value", false, true, false, false
        ));

        provider.mergeFrozenRuntimeAuthorityEnvironment(
            deployment(), version(), release, "runtime", environment
        );

        assertThat(environment.get("AI_FABRIC_RUNTIME_DEPLOYMENT_ID").value()).isEqualTo("dep-123");
        assertThat(environment.get("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY").value())
            .isEqualTo("resolved-target-secret")
            .doesNotContain("TARGET_KEY", "${secret:");
        assertThat(environment.get("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY").shownOnce()).isTrue();
        verify(secrets).resolveSecretForDeployment("TARGET_KEY", "dep-123", "dtp-coolify-staging");
    }

    @Test
    void optedInPrivateBackendCannotProvisionWithoutCompleteFrozenTargetAuthority() {
        var candidate = version();
        candidate.setSecurityConfigJson("{\"publicRuntimeBootstrapEnabled\":false,\"targetScopedAuthorityEnabled\":true}");
        var provider = provider();
        assertThatThrownBy(() -> provider.mergeFrozenRuntimeAuthorityEnvironment(
            deployment(), candidate, release(), "runtime", new LinkedHashMap<>()))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("frozen target authority");
        var partial = release();
        partial.setRuntimeAuthoritySnapshotId("snapshot-without-fingerprint");
        assertThatThrownBy(() -> provider.mergeFrozenRuntimeAuthorityEnvironment(
            deployment(), candidate, partial, "runtime", new LinkedHashMap<>()))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("frozen target authority");
    }

    @Test
    void rejectsExpectedProviderWebhookWithoutHttpsConnectorDomain() {
        CoolifyDeploymentProvider provider = provider();
        DeploymentVersionEntity version = version();
        version.setMarketplaceDatasetConfigJson(externalHttpDatasetWithExpectedWebhook());

        assertThatThrownBy(() -> provider.validateExpectedWebhookConnectorDomain(version, "http://connector.example.test"))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("deterministic HTTPS connector domain");
    }

    @Test
    void acceptsExpectedProviderWebhookWithHttpsConnectorDomain() {
        CoolifyDeploymentProvider provider = provider();
        DeploymentVersionEntity version = version();
        version.setMarketplaceDatasetConfigJson(externalHttpDatasetWithExpectedWebhook());

        provider.validateExpectedWebhookConnectorDomain(version, "https://connector.example.test");
    }

    @Test
    void heartbeatsWhileTrackedCoolifyOperationIsStillRunning() {
        CoolifyDeploymentProvider provider = fixtureProvider(
            mock(DeploymentTargetProfileRepository.class),
            mock(DeploymentProviderResourceHandleRepository.class),
            mock(DeploymentSourceArtifactService.class),
            mock(RailwayProvisioningPlanService.class),
            mock(CoolifyTargetProfileResolver.class),
            mock(CoolifyApiClient.class),
            objectMapper
        );
        AtomicInteger heartbeats = new AtomicInteger();
        CountDownLatch twoHeartbeats = new CountDownLatch(2);
        ProvisioningProgressTracker tracker = new ProvisioningProgressTracker() {
            @Override
            public void stepStarted(String key, String description) {
            }

            @Override
            public void stepCompleted(String key, String description) {
            }

            @Override
            public void stepFailed(String key, String description, String errorMessage) {
            }

            @Override
            public void heartbeat() {
                heartbeats.incrementAndGet();
                twoHeartbeats.countDown();
            }
        };

        String result = provider.trackedWithHeartbeat(
            tracker,
            "configure_coolify_runtime_environment",
            "Update runtime environment variables in Coolify.",
            () -> {
                try {
                    assertThat(twoHeartbeats.await(2, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                return "completed";
            },
            Duration.ofMillis(20)
        );

        assertThat(result).isEqualTo("completed");
        assertThat(heartbeats.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void reconcilesMountedDocumentStorageOnlyForTheExplicitDemoConnector() {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            objectMapper
        );
        DeploymentEntity deployment = deployment();
        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = connection();
        CoolifyApplicationSummary runtime = new CoolifyApplicationSummary(
            "runtime-uuid",
            "runtime-dep-123",
            "https://runtime.example",
            "running",
            null,
            null,
            objectMapper.createObjectNode()
        );
        RailwayServicePlanSummary mountedPlan = new RailwayServicePlanSummary(
            "runtime",
            "/",
            "/Dockerfile",
            null,
            List.of(new RailwayEnvVarSummary(
                "LOOMAI_DOCUMENTS_CONNECTOR_TYPE",
                "MOUNTED_FOLDER"
            ))
        );

        provider.reconcileMountedDocumentSourceStorage(connection, deployment, profile, runtime, mountedPlan);

        verify(coolifyApiClient).reconcilePersistentDirectoryStorage(
            connection,
            "runtime-uuid",
            "loomai-documents-dep-123-dtp-coolify-staging",
            "/srv/loomai/document-sources/dep-123/dtp-coolify-staging",
            "/app/document-sources"
        );
    }

    @Test
    void reconcilesPersistentRuntimeDataOnlyForLocalLucene() {
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        CoolifyDeploymentProvider provider = provider(coolifyApiClient);
        DeploymentEntity deployment = deployment();
        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = connection();
        CoolifyApplicationSummary runtime = application("runtime-uuid", "running:healthy");
        RailwayServicePlanSummary lucenePlan = runtimePlan("lucene");
        RailwayServicePlanSummary memoryPlan = runtimePlan("memory");

        provider.reconcileLocalLuceneRuntimeStorage(connection, deployment, profile, runtime, lucenePlan);
        provider.reconcileLocalLuceneRuntimeStorage(connection, deployment, profile, runtime, memoryPlan);

        verify(coolifyApiClient).reconcilePersistentVolumeStorage(
            connection,
            "runtime-uuid",
            "loomai-runtime-data-dep-123-dtp-coolify-staging",
            "/app/data"
        );
    }

    @Test void selfHostedRegisteredTargetKeepsProductionDocumentsUploadsAndLuceneTargetScoped() {
        var api = mock(CoolifyApiClient.class);
        var provider = provider(api);
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED));
        var deployment = deployment();
        var staging = profile(); staging.setId("dtp-self-hosted-staging"); staging.setCredentialRefId("self-hosted-coolify");
        var production = profile(); production.setId("dtp-self-hosted-production");
        production.setEnvironmentName("production"); production.setCredentialRefId("self-hosted-coolify");
        var mounted = new RailwayServicePlanSummary("runtime", "/", "/Dockerfile", null,
            List.of(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "MOUNTED_FOLDER")));
        var connection = connection();
        provider.reconcileMountedDocumentSourceStorage(connection, deployment, staging, application("stage-runtime", "running"), mounted);
        provider.reconcileMountedDocumentSourceStorage(connection, deployment, production, application("prod-runtime", "running"), mounted);
        provider.reconcileLocalLuceneRuntimeStorage(connection, deployment, staging, application("stage-runtime", "running"), runtimePlan("lucene"));
        provider.reconcileLocalLuceneRuntimeStorage(connection, deployment, production, application("prod-runtime", "running"), runtimePlan("lucene"));
        verify(api).reconcilePersistentDirectoryStorage(connection, "stage-runtime", "loomai-documents-dep-123-dtp-self-hosted-staging",
            "/srv/loomai/document-sources/dep-123/dtp-self-hosted-staging", "/app/document-sources");
        verify(api).reconcilePersistentDirectoryStorage(connection, "prod-runtime", "loomai-documents-dep-123-dtp-self-hosted-production",
            "/srv/loomai/document-sources/dep-123/dtp-self-hosted-production", "/app/document-sources");
        var volumes = ArgumentCaptor.forClass(String.class);
        var mounts = ArgumentCaptor.forClass(String.class);
        verify(api, times(4)).reconcilePersistentVolumeStorage(eq(connection), anyString(), volumes.capture(), mounts.capture());
        assertThat(volumes.getAllValues()).doesNotHaveDuplicates();
        assertThat(mounts.getAllValues()).containsExactly("/app/document-sources/_uploads", "/app/document-sources/_uploads", "/app/data", "/app/data");
    }

    @Test void mountedProductionStillRejectsSaasAndUnregisteredOrInactiveSelfHostedTargets() {
        var api = mock(CoolifyApiClient.class);
        var provider = provider(api);
        var profile = profile(); profile.setId("dtp-self-hosted-production"); profile.setEnvironmentName("production"); profile.setCredentialRefId("self-hosted-coolify");
        var plan = new RailwayServicePlanSummary("runtime", "/", "/Dockerfile", null,
            List.of(new RailwayEnvVarSummary("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "MOUNTED_FOLDER")));
        assertThatThrownBy(() -> provider.reconcileMountedDocumentSourceStorage(connection(), deployment(), profile, application("runtime", "running"), plan))
            .hasMessageContaining("not supported for production");
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED));
        for (String ref : List.of("other-coolify", "self-hosted-coolify-suffix", "SELF-HOSTED-COOLIFY", "")) {
            profile.setCredentialRefId(ref);
            assertThatThrownBy(() -> provider.reconcileMountedDocumentSourceStorage(connection(), deployment(), profile, application("runtime", "running"), plan))
                .hasMessageContaining("not supported for production");
        }
        profile.setCredentialRefId("self-hosted-coolify"); profile.setId("dtp-unregistered");
        assertThatThrownBy(() -> provider.reconcileMountedDocumentSourceStorage(connection(), deployment(), profile, application("runtime", "running"), plan))
            .hasMessageContaining("not supported for production");
        profile.setId("dtp-self-hosted-production"); profile.setActive(false);
        assertThatThrownBy(() -> provider.reconcileMountedDocumentSourceStorage(connection(), deployment(), profile, application("runtime", "running"), plan))
            .hasMessageContaining("not supported for production");
        profile.setActive(true); profile.setProviderType(DeploymentProviderType.RAILWAY_STUB);
        assertThatThrownBy(() -> provider.reconcileMountedDocumentSourceStorage(connection(), deployment(), profile, application("runtime", "running"), plan))
            .hasMessageContaining("not supported for production");
        verifyNoInteractions(api);
    }

    @Test void selfHostedUploadEnvironmentChangesOnlyTheOptInFlagForTheExactMountedTarget() {
        var provider = provider();
        var target = profile(); target.setId("dtp-self-hosted-staging"); target.setCredentialRefId("self-hosted-coolify");
        var env = new LinkedHashMap<String, CoolifyEnvVar>();
        for (var item : Map.of("LOOMAI_DOCUMENTS_ENABLED", "true", "LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "MOUNTED_FOLDER",
            "LOOMAI_DOCUMENTS_MOUNTED_ROOT", "/app/document-sources", "LOOMAI_DOCUMENTS_ALLOWED_DATASET_IDS", "owned-dataset").entrySet()) {
            env.put(item.getKey(), new CoolifyEnvVar(item.getKey(), item.getValue(), false, true, false, false));
        }
        var original = new LinkedHashMap<>(env);
        provider.mergeSelfHostedDocumentUploadEnvironment(target, env);
        assertThat(env).isEqualTo(original);
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED));
        target.setCredentialRefId("other-coolify");
        provider.mergeSelfHostedDocumentUploadEnvironment(target, env);
        assertThat(env).isEqualTo(original);
        target.setCredentialRefId("self-hosted-coolify");
        provider.mergeSelfHostedDocumentUploadEnvironment(target, env);
        assertThat(env.get("LOOMAI_DOCUMENTS_UPLOAD_ENABLED").value()).isEqualTo("true");
        env.remove("LOOMAI_DOCUMENTS_UPLOAD_ENABLED");
        assertThat(env).isEqualTo(original);
        env.put("LOOMAI_DOCUMENTS_MOUNTED_ROOT", new CoolifyEnvVar("LOOMAI_DOCUMENTS_MOUNTED_ROOT", "/unapproved", false, true, false, false));
        provider.mergeSelfHostedDocumentUploadEnvironment(target, env);
        assertThat(env).doesNotContainKey("LOOMAI_DOCUMENTS_UPLOAD_ENABLED");
        env.put("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", new CoolifyEnvVar("LOOMAI_DOCUMENTS_CONNECTOR_TYPE", "S3_COMPATIBLE_OBJECT_STORAGE", false, true, false, false));
        provider.mergeSelfHostedDocumentUploadEnvironment(target, env);
        assertThat(env).doesNotContainKey("LOOMAI_DOCUMENTS_UPLOAD_ENABLED");
    }

    @Test
    void stopsRunningApplicationBeforeSingleWriterReplacement() {
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        CoolifyDeploymentProvider provider = provider(coolifyApiClient);
        CoolifyConnection connection = connection();
        CoolifyApplicationSummary running = application("runtime-uuid", "running:healthy");
        CoolifyApplicationSummary stopped = application("runtime-uuid", "exited:unhealthy");
        when(coolifyApiClient.getApplication(connection, "runtime-uuid"))
            .thenReturn(Optional.of(running), Optional.of(stopped));

        provider.stopApplicationBeforeSingleWriterReplacement(
            connection,
            running,
            objectMapper.createObjectNode(),
            mock(ProvisioningProgressTracker.class)
        );

        verify(coolifyApiClient).stop(connection, "runtime-uuid", false);
    }

    @Test
    void doesNotStopAnApplicationThatIsAlreadyExited() {
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        CoolifyDeploymentProvider provider = provider(coolifyApiClient);
        CoolifyConnection connection = connection();
        CoolifyApplicationSummary stopped = application("runtime-uuid", "exited:unhealthy");
        when(coolifyApiClient.getApplication(connection, "runtime-uuid")).thenReturn(Optional.of(stopped));

        provider.stopApplicationBeforeSingleWriterReplacement(
            connection,
            stopped,
            objectMapper.createObjectNode(),
            mock(ProvisioningProgressTracker.class)
        );

        verify(coolifyApiClient, never()).stop(eq(connection), eq("runtime-uuid"), eq(false));
    }


    @Test
    void rejectsHistoricalApplicationDeleteWithoutCreationReceipt() {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = connection();
        DeploymentProviderResourceHandleEntity handle = providerHandle("APPLICATION", "app-uuid");

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.delete(connection, "app-uuid", true, false, true, true))
            .thenReturn(new CoolifyActionResponse("Application deletion queued.", null, objectMapper.createObjectNode()));
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.empty());

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            objectMapper
        );

        assertThatThrownBy(() -> provider.delete(handle, "verification cleanup"))
            .hasMessageContaining("RECONCILIATION_REQUIRED");
        verify(coolifyApiClient, never()).delete(eq(connection), anyString(), eq(true), eq(false), eq(true), eq(true));
    }

    @Test
    void rejectsHistoricalDatabaseDeleteAndSecretClearWithoutCreationReceipt() {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = connection();
        DeploymentProviderResourceHandleEntity handle = providerHandle("RUNTIME_POSTGRES_DATABASE", "database-uuid");
        handle.setDeploymentId("dep-123");
        handle.setMetadataJson("{\"passwordSecretName\":\"MANAGED_RUNTIME_DATABASE_PASSWORD\"}");

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.deleteDatabase(connection, "database-uuid", true, true, true, true))
            .thenReturn(new CoolifyActionResponse("Database deletion queued.", null, objectMapper.createObjectNode()));
        when(coolifyApiClient.getDatabase(connection, "database-uuid")).thenReturn(Optional.empty());
        when(platformSecretService.isManagedSecretName("MANAGED_RUNTIME_DATABASE_PASSWORD")).thenReturn(true);

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );

        assertThatThrownBy(() -> provider.delete(handle, "verification cleanup"))
            .hasMessageContaining("RECONCILIATION_REQUIRED");
        verify(coolifyApiClient, never()).deleteDatabase(eq(connection), anyString(), eq(true), eq(true), eq(true), eq(true));
        verify(platformSecretService, never()).clearManagedSecret(anyString(), any());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,false", "true,false", "false,true"})
    void provisionsDockerImageApplicationOnlyAfterObsoleteFeatureSettingsAreRemoved(boolean cleanupFails, boolean embedded) throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setResourceDefaultsJson("""
            {
              "runtimeLimitsMemory": "1g",
              "runtimeLimitsMemorySwap": "1g",
              "runtimeLimitsMemoryReservation": "512m",
              "runtimeLimitsCpus": "1.0",
              "runtimeLimitsCpuSet": "3",
              "runtimeJavaOpts": "-XX:ActiveProcessorCount=1 -Xms256m -Xmx768m",
              "runtimeHealthCheckIntervalSeconds": 10,
              "runtimeHealthCheckTimeoutSeconds": 5,
              "runtimeHealthCheckRetries": 18,
              "runtimeHealthCheckStartPeriodSeconds": 180
            }
            """);
        DeploymentSourceArtifactEntity artifact = artifact();
        var version = version();
        if (embedded) {
            ConnectorPlacementTest.qualify(artifact, version);
            version.setProviderConfigJson("{\"connectorPlacement\":\"EMBEDDED\"}");
            version.setSecurityConfigJson("{\"authzBaseUrl\":\"https://policy.example\"}");
            var defaults = (ObjectNode) objectMapper.readTree(profile.getResourceDefaultsJson());
            profile.setResourceDefaultsJson(defaults.put("allowEmbeddedConnector", true)
                .put("connectorLimitsMemory", "384m").put("connectorLimitsMemorySwap", "384m")
                .put("connectorLimitsMemoryReservation", "128m").put("connectorLimitsCpuSet", "3")
                .put("connectorLimitsCpus", "0.25").toString());
        }
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running",
            "ghcr.io/example/runtime",
            CoolifyDeploymentProvider.sourceImageTag(artifact),
            objectMapper.readTree("""
                {"uuid":"app-uuid","status":"running","limits_memory":"1408m","limits_memory_swap":"1408m",
                 "limits_memory_reservation":"640m","limits_cpus":"1.25","limits_cpuset":"3"}
                """)
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact);
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(embedded
            ? new RailwayProvisioningPlanSummary("dep-123", "Demo", "staging", "template", "ver-123", "v1",
                "hash", "api", "demo", "repo", "branch", null, "REMOTE_CONFIG_BUNDLES", null,
                new RailwayProvisioningServicesSummary(
                    new RailwayServicePlanSummary("runtime", null, null, null, List.of(
                        new RailwayEnvVarSummary("ACTIONS_CONNECTOR_BASE_URL", "old"),
                        new RailwayEnvVarSummary("AUTHZ_BASE_URL", "old"))),
                    new RailwayServicePlanSummary("connector", null, null, null, List.of(
                        new RailwayEnvVarSummary("APP_ADMIN_API_KEY", "fixture"),
                        new RailwayEnvVarSummary("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", "old")))), List.of())
            : railwayPlan());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createDockerImageApplication(eq(connection), any())).thenReturn("app-uuid");
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("app-uuid"), any())).thenReturn(6);
        when(coolifyApiClient.start(connection, "app-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            objectMapper
        );
        DeploymentReleaseEntity release = release();

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(application), List.of());

        if (cleanupFails) {
            when(coolifyApiClient.deleteObsoleteEnvironmentVariables(eq(connection), eq("app-uuid"), any(), any()))
                .thenThrow(new IllegalStateException("FEATURE_CLEANUP_NOT_VERIFIED"));
            assertThatThrownBy(() -> provider.provision(deployment(), version, release, ProvisioningProgressTracker.noop()))
                .hasMessageContaining("FEATURE_CLEANUP_NOT_VERIFIED");
            verify(coolifyApiClient, never()).updateEnvironmentVariables(any(), anyString(), any());
            verify(coolifyApiClient, never()).start(any(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(),
                org.mockito.ArgumentMatchers.anyBoolean());
            return;
        }
        ProvisioningResult result = provider.provision(deployment(), version, release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 1);

        assertThat(result.target()).isEqualTo("COOLIFY");
        assertThat(result.runtimeBaseUrl()).isEqualTo("http://dep-123.runtime.example.test");
        assertThat(result.detailsJson()).contains("providerResourceHandleId", "app-uuid", "dsa-123");
        ArgumentCaptor<CoolifyCreateDockerImageApplicationRequest> request =
            ArgumentCaptor.forClass(CoolifyCreateDockerImageApplicationRequest.class);
        verify(coolifyApiClient).createDockerImageApplication(eq(connection), request.capture());
        assertThat(request.getValue().domains()).isEqualTo("http://dep-123.runtime.example.test");
        assertThat(request.getValue().portsExposes()).isEqualTo("8097");
        assertThat(request.getValue().healthCheckPath()).isEqualTo("/actuator/health/liveness");
        assertThat(request.getValue().healthCheckPort()).isEqualTo("8097");
        if (embedded) {
            assertThat(result.detailsJson()).contains("EMBEDDED", ConnectorPlacement.CAPABILITY).doesNotContain("connectorApplicationUuid", "fixture");
            assertThat(result.connectorBaseUrl()).isEqualTo(result.runtimeBaseUrl());
            assertThat(request.getValue().runtimeSettings().limitsCpus()).isEqualTo("1.25");
            assertThat(CoolifyCapacityValues.memoryBytes(request.getValue().runtimeSettings().limitsMemory())).isEqualTo(1408L << 20);
            ArgumentCaptor<List<CoolifyEnvVar>> embeddedEnv = ArgumentCaptor.forClass(List.class);
            verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("app-uuid"), embeddedEnv.capture());
            var values = envByKey(embeddedEnv.getValue());
            assertThat(values.get(ConnectorPlacement.SELECTOR).value()).isEqualTo("EMBEDDED");
            assertThat(values.get("ACTIONS_CONNECTOR_BASE_URL").value()).isEqualTo(ConnectorPlacement.ORIGIN);
            assertThat(values.get("AUTHZ_BASE_URL").value()).isEqualTo("https://policy.example");
            assertThat(values.get("LOOMAI_EMBEDDED_APP_ADMIN_API_KEY").shownOnce()).isTrue();
            assertThat(values.get("LOOMAI_EMBEDDED_REST_CONNECTOR_RUNTIME_PROXY_BASE_URL").value()).isEqualTo("http://127.0.0.1:8097");
            return;
        }
        assertThat(request.getValue().runtimeSettings()).isEqualTo(
            new CoolifyApplicationRuntimeSettings(10, 5, 18, 180, "1g", "1g", "512m", "1.0", "3")
        );
        ArgumentCaptor<List<CoolifyEnvVar>> environment = ArgumentCaptor.forClass(List.class);
        verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("app-uuid"), environment.capture());
        var order = inOrder(coolifyApiClient);
        order.verify(coolifyApiClient).deleteObsoleteEnvironmentVariables(eq(connection), eq("app-uuid"),
            eq(KnowledgeRetrievalSettings.managedEnvironmentKeys()),
            eq(environment.getValue().stream().map(CoolifyEnvVar::key).collect(Collectors.toSet())));
        order.verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("app-uuid"), any());
        order.verify(coolifyApiClient).start(connection, "app-uuid", true, true);
        assertThat(envByKey(environment.getValue()).get("JAVA_OPTS").value())
            .isEqualTo("-XX:ActiveProcessorCount=1 -Xms256m -Xmx768m");
    }

    @Test
    void provisionsRuntimeConnectorAndVectorizationRunnerFromOneImmutableDeploymentImage() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        VectorizationRunnerProvisioningService vectorizationRunnerProvisioningService =
            mock(VectorizationRunnerProvisioningService.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setResourceDefaultsJson("""
            {
              "runtimeLimitsMemory": "1g",
              "runtimeLimitsCpus": "1.0",
              "runtimeLimitsCpuSet": "7",
              "runtimeJavaOpts": "-XX:ActiveProcessorCount=1 -Xms64m -Xmx768m",
              "runtimeJvmProfile": "compact-v1",
              "connectorLimitsMemory": "768m",
              "connectorLimitsMemorySwap": "768m",
              "connectorLimitsMemoryReservation": "384m",
              "connectorLimitsCpus": "0.5",
              "connectorLimitsCpuSet": "6",
              "connectorJavaOpts": "-XX:ActiveProcessorCount=1 -Xms128m -Xmx512m",
              "vectorizationRunnerLimitsMemory": "768m",
              "vectorizationRunnerLimitsMemorySwap": "768m",
              "vectorizationRunnerLimitsMemoryReservation": "384m",
              "vectorizationRunnerLimitsCpus": "0.5",
              "vectorizationRunnerLimitsCpuSet": "5",
              "vectorizationRunnerJavaOpts": "-XX:ActiveProcessorCount=1 -Xms128m -Xmx512m"
            }
            """);
        DeploymentSourceArtifactEntity artifact = artifact();
        artifact.setImageDigest("sha256:" + "a".repeat(64));
        CoolifyConnection connection = connection();
        CoolifyApplicationSummary runtimeApplication = new CoolifyApplicationSummary(
            "runtime-uuid",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            artifact.getImageRepository(),
            "sha256-" + "a".repeat(64),
            objectMapper.readTree("{\"uuid\":\"runtime-uuid\",\"status\":\"running:healthy\"}")
        );
        CoolifyApplicationSummary connectorApplication = new CoolifyApplicationSummary(
            "connector-uuid",
            "ai-fabric-connector-dep-123",
            "http://dep-123-connector.runtime.example.test",
            "running:healthy",
            artifact.getImageRepository(),
            "sha256-" + "a".repeat(64),
            objectMapper.readTree("{\"uuid\":\"connector-uuid\",\"status\":\"running:healthy\"}")
        );
        CoolifyApplicationSummary runnerApplication = new CoolifyApplicationSummary(
            "runner-uuid",
            "ai-fabric-vectorization-runner-dep-123",
            null,
            "running:healthy",
            artifact.getImageRepository(),
            "sha256-" + "a".repeat(64),
            objectMapper.readTree("{\"uuid\":\"runner-uuid\",\"status\":\"running:healthy\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact);
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class)))
            .thenReturn(railwayPlanWithConnectorRunnerAndSecrets());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            anyString()
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createDockerImageApplication(eq(connection), any()))
            .thenReturn("runtime-uuid")
            .thenReturn("connector-uuid")
            .thenReturn("runner-uuid");
        when(coolifyApiClient.getApplication(connection, "runtime-uuid")).thenReturn(Optional.of(runtimeApplication));
        when(coolifyApiClient.getApplication(connection, "connector-uuid")).thenReturn(Optional.of(connectorApplication));
        when(coolifyApiClient.getApplication(connection, "runner-uuid")).thenReturn(Optional.of(runnerApplication));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("runtime-uuid"), any())).thenReturn(12);
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("connector-uuid"), any())).thenReturn(8);
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("runner-uuid"), any())).thenReturn(10);
        when(coolifyApiClient.start(connection, "runtime-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Runtime deployment queued.", "runtime-deploy", objectMapper.createObjectNode()));
        when(coolifyApiClient.start(connection, "connector-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Connector deployment queued.", "connector-deploy", objectMapper.createObjectNode()));
        when(coolifyApiClient.start(connection, "runner-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Runner deployment queued.", "runner-deploy", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(platformSecretService.resolveSecret("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY")).thenReturn("runtime-secret");
        when(platformSecretService.resolveSecret("MANAGED_VECTORIZATION_RUNNER_TOKEN_DEP_DEP_123"))
            .thenReturn("runner-token");
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );
        provider.setVectorizationRunnerProvisioningService(vectorizationRunnerProvisioningService);

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(runtimeApplication, connectorApplication, runnerApplication), List.of());

        ProvisioningResult result = provider.provision(
            deployment(),
            version(),
            release(),
            ProvisioningProgressTracker.noop()
        );
        assertCreatedReceipts(receipts, 3);

        assertThat(result.runtimeBaseUrl()).isEqualTo("http://dep-123.runtime.example.test");
        assertThat(result.connectorBaseUrl()).isEqualTo("http://dep-123-connector.runtime.example.test");
        assertThat(result.detailsJson()).contains(
            "\"vectorizationRunner\"",
            "\"vectorizationRunnerProviderResourceHandleId\"",
            "\"deploymentStatus\" : \"SUCCESS\""
        );
        ArgumentCaptor<CoolifyCreateDockerImageApplicationRequest> requests =
            ArgumentCaptor.forClass(CoolifyCreateDockerImageApplicationRequest.class);
        verify(coolifyApiClient, times(3)).createDockerImageApplication(eq(connection), requests.capture());
        assertThat(requests.getAllValues())
            .extracting(CoolifyCreateDockerImageApplicationRequest::imageRepository)
            .containsOnly("ghcr.io/example/runtime");
        assertThat(requests.getAllValues())
            .extracting(CoolifyCreateDockerImageApplicationRequest::imageTag)
            .containsOnly("sha256-" + "a".repeat(64));
        assertThat(requests.getAllValues())
            .extracting(CoolifyCreateDockerImageApplicationRequest::portsExposes)
            .containsExactly("8097", "8082", "8099");
        assertThat(requests.getAllValues())
            .extracting(CoolifyCreateDockerImageApplicationRequest::runtimeSettings)
            .containsExactly(
                new CoolifyApplicationRuntimeSettings(10, 5, 18, 180,
                    "1g", null, null, "1.0", "7"),
                new CoolifyApplicationRuntimeSettings(10, 5, 18, 180,
                    "768m", "768m", "384m", "0.5", "6"),
                new CoolifyApplicationRuntimeSettings(10, 5, 18, 180,
                    "768m", "768m", "384m", "0.5", "5")
            );
        verify(coolifyApiClient, never()).createPublicApplication(eq(connection), any());

        ArgumentCaptor<List<CoolifyEnvVar>> runtimeEnvironment = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<CoolifyEnvVar>> connectorEnvironment = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<CoolifyEnvVar>> runnerEnvironment = ArgumentCaptor.forClass(List.class);
        verify(coolifyApiClient).updateEnvironmentVariables(
            eq(connection), eq("runtime-uuid"), runtimeEnvironment.capture()
        );
        verify(coolifyApiClient).updateEnvironmentVariables(
            eq(connection), eq("connector-uuid"), connectorEnvironment.capture()
        );
        verify(coolifyApiClient).updateEnvironmentVariables(
            eq(connection), eq("runner-uuid"), runnerEnvironment.capture()
        );
        assertThat(envByKey(runtimeEnvironment.getValue()).get("PLATFORM_COOLIFY_SERVICE_ROLE").value())
            .isEqualTo("runtime");
        assertThat(envByKey(runtimeEnvironment.getValue()).get("JAVA_OPTS").value())
            .contains("-Xmx384m", "-Dserver.tomcat.threads.min-spare=2", "-Dspring.datasource.hikari.minimum-idle=1");
        assertThat(envByKey(connectorEnvironment.getValue()).get("PLATFORM_COOLIFY_SERVICE_ROLE").value())
            .isEqualTo("connector");
        assertThat(envByKey(runnerEnvironment.getValue()).get("PLATFORM_COOLIFY_SERVICE_ROLE").value())
            .isEqualTo("vectorization-runner");
        assertThat(envByKey(connectorEnvironment.getValue()).get("JAVA_OPTS").value())
            .isEqualTo("-XX:ActiveProcessorCount=1 -Xms128m -Xmx512m");
        assertThat(envByKey(runnerEnvironment.getValue()).get("JAVA_OPTS").value())
            .isEqualTo("-XX:ActiveProcessorCount=1 -Xms128m -Xmx512m");
        verify(vectorizationRunnerProvisioningService).ensureManagedRegistration(any());
    }

    @Test
    void rejectsDuplicateExactNameApplicationsBeforeMutation() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);

        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary duplicateOne = new CoolifyApplicationSummary(
            "duplicate-one",
            "ai-fabric-runtime-dep-123",
            null,
            "exited:unhealthy",
            null,
            null,
            objectMapper.createObjectNode()
        );
        CoolifyApplicationSummary duplicateTwo = new CoolifyApplicationSummary(
            "duplicate-two",
            "ai-fabric-runtime-dep-123",
            null,
            "running:healthy",
            null,
            null,
            objectMapper.createObjectNode()
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact());
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of(duplicateOne, duplicateTwo));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            objectMapper
        );

        assertThatThrownBy(() -> provider.provision(
            deployment(),
            version(),
            release(),
            ProvisioningProgressTracker.noop()
        ))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("RECONCILIATION_REQUIRED");

        verify(coolifyApiClient, never()).createDockerImageApplication(eq(connection), any());
        verify(coolifyApiClient, never()).updateEnvironmentVariables(eq(connection), anyString(), any());
        verify(resourceHandleRepository, never()).save(any());
    }

    @Test
    void refusesExactNameRecoveryWhenHistoricalHandleUuidIsStale() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformCustomerRepository platformCustomerRepository = mock(PlatformCustomerRepository.class);

        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "default-project",
                "staging",
                "default-env",
                "server",
                "destination",
                "runtime.example.test",
                "4.1.1",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        PlatformCustomerEntity customer = new PlatformCustomerEntity();
        customer.setId("customer");
        customer.setName("Acme");
        customer.setSlug("acme");
        customer.setStatus("ACTIVE");
        customer.setPlatformManaged(true);
        customer.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        customer.setUpdatedAt(Instant.parse("2026-05-01T00:00:00Z"));

        DeploymentProviderResourceHandleEntity staleHandle = new DeploymentProviderResourceHandleEntity();
        staleHandle.setId("dprh-stale");
        staleHandle.setDeploymentId("dep-123");
        staleHandle.setTargetProfileId("dtp-coolify-staging");
        staleHandle.setResourceKind("APPLICATION");
        staleHandle.setProviderType(DeploymentProviderType.COOLIFY);
        staleHandle.setProviderResourceUuid("missing-app-uuid");
        staleHandle.setProviderProjectUuid("customer-project");
        staleHandle.setProviderEnvironmentUuid("customer-env");
        staleHandle.setMetadataJson("{\"applicationName\":\"ai-fabric-runtime-dep-123\"}");
        staleHandle.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));

        CoolifyApplicationSummary recoveredApplication = new CoolifyApplicationSummary(
            "current-app-uuid",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.readTree("{\"uuid\":\"current-app-uuid\",\"status\":\"running:healthy\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact());
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(platformCustomerRepository.findById("customer")).thenReturn(Optional.of(customer));
        when(coolifyApiClient.listProjects(connection)).thenReturn(List.of(new CoolifyProjectSummary(
            "customer-project",
            "customer-acme",
            "",
            objectMapper.createObjectNode()
        )));
        when(coolifyApiClient.listEnvironments(connection, "customer-project")).thenReturn(List.of(
            new CoolifyEnvironmentSummary(
                "customer-env",
                "staging",
                "customer-project",
                "",
                objectMapper.createObjectNode()
            )
        ));
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.of(staleHandle));
        when(coolifyApiClient.getApplication(connection, "missing-app-uuid")).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of(recoveredApplication));
        when(coolifyApiClient.getApplication(connection, "current-app-uuid"))
            .thenReturn(Optional.of(recoveredApplication));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("current-app-uuid"), any())).thenReturn(8);
        when(coolifyApiClient.start(connection, "current-app-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            null,
            platformCustomerRepository,
            objectMapper
        );

        assertThatThrownBy(() -> provider.provision(
            deployment(),
            version(),
            release(),
            ProvisioningProgressTracker.noop()
        )).hasMessageContaining("RECONCILIATION_REQUIRED");
        verify(coolifyApiClient, never()).updateDockerImageApplication(eq(connection), eq("current-app-uuid"), any());
        verify(coolifyApiClient, never()).createDockerImageApplication(eq(connection), any());
        verify(coolifyApiClient, never()).delete(eq(connection), anyString(), eq(true), eq(false), eq(true), eq(true));
        verify(resourceHandleRepository, never()).save(any());
    }

    @Test
    void provisionsPublicGitApplicationFromRailwayPlan() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setSourceStrategy("GIT_SOURCE");
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"app-uuid\",\"status\":\"running:healthy\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPublicApplication(eq(connection), any())).thenReturn("app-uuid");
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("app-uuid"), any())).thenReturn(10);
        when(coolifyApiClient.start(connection, "app-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setSourceArtifactId(null);

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(application), List.of());

        ProvisioningResult result = provider.provision(deployment(), version(), release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 1);

        assertThat(result.target()).isEqualTo("COOLIFY");
        assertThat(result.detailsJson()).contains(
            "GIT_SOURCE",
            "mahmoudashraf/AI-Fabric-Framework",
            "Platform-V8",
            "/ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile"
        );
        ArgumentCaptor<CoolifyCreatePublicApplicationRequest> request =
            ArgumentCaptor.forClass(CoolifyCreatePublicApplicationRequest.class);
        verify(coolifyApiClient).createPublicApplication(eq(connection), request.capture());
        assertThat(request.getValue().gitRepository()).isEqualTo("mahmoudashraf/AI-Fabric-Framework");
        assertThat(request.getValue().gitBranch()).isEqualTo("Platform-V8");
        assertThat(request.getValue().buildPack()).isEqualTo("dockerfile");
        assertThat(request.getValue().baseDirectory()).isEqualTo("/");
        assertThat(request.getValue().dockerfileLocation()).isEqualTo("/ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile");
        assertThat(request.getValue().autoDeployEnabled()).isFalse();
        assertThat(request.getValue().portsExposes()).isEqualTo("8097");
        assertThat(request.getValue().healthCheckPath()).isEqualTo("/actuator/health/liveness");
        assertThat(request.getValue().healthCheckPort()).isEqualTo("8097");
        verify(coolifyApiClient).getDeployment(connection, "deploy-uuid");
        verifyNoInteractions(sourceArtifactService);
    }

    @Test
    void provisionsProductionRuntimeWithManagedPostgresDatasource() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setId("dtp-coolify-production");
        profile.setEnvironmentName("production");
        profile.setResourceDefaultsJson("""
            {
              "runtimeDatabaseMode": "COOLIFY_POSTGRES",
              "runtimeDatabaseNamePrefix": "ai-fabric-runtime-postgres",
              "runtimeDatabaseName": "runtime_chat",
              "runtimeDatabaseUsername": "runtime_user",
              "runtimeDatabaseImage": "postgres:16-alpine",
              "runtimeDatabasePort": "5432",
              "runtimeDatabasePublic": false,
              "runtimeDatabaseCpuMillicores": 250,
              "runtimeDatabaseMemoryMiB": 512
            }
            """);
        DeploymentSourceArtifactEntity artifact = artifact();
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "production",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.readTree("{\"uuid\":\"app-uuid\",\"status\":\"running\"}")
        );
        CoolifyDatabaseSummary database = new CoolifyDatabaseSummary(
            "db-uuid",
            "ai-fabric-runtime-postgres-dep-123",
            "running",
            "postgresql",
            "runtime_user",
            "runtime_chat",
            objectMapper.readTree("{\"uuid\":\"db-uuid\",\"name\":\"ai-fabric-runtime-postgres-dep-123\",\"status\":\"running\",\"limits_memory\":\"512m\",\"limits_cpus\":\"0.25\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-production")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact);
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-production"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-production"),
            eq("RUNTIME_POSTGRES_DATABASE")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createDockerImageApplication(eq(connection), any())).thenReturn("app-uuid");
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));
        when(platformSecretService.resolveSecret("MANAGED_RUNTIME_POSTGRES_PASSWORD_DEP_DEP_123_PROFILE_DTP_COOLIFY_PRODUCTION"))
            .thenReturn("pg-password");
        when(coolifyApiClient.listDatabases(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPostgresDatabase(eq(connection), any())).thenReturn("db-uuid");
        when(coolifyApiClient.getDatabase(connection, "db-uuid")).thenReturn(Optional.of(database));
        when(coolifyApiClient.startDatabase(connection, "db-uuid"))
            .thenReturn(new CoolifyActionResponse("Database start queued.", "db-deploy-uuid", objectMapper.createObjectNode()));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("app-uuid"), any())).thenAnswer(invocation -> {
            ArgumentCaptor<DeploymentProviderResourceHandleEntity> provisionalHandles =
                ArgumentCaptor.forClass(DeploymentProviderResourceHandleEntity.class);
            verify(resourceHandleRepository, times(2)).save(provisionalHandles.capture());
            assertThat(provisionalHandles.getAllValues())
                .extracting(DeploymentProviderResourceHandleEntity::getResourceKind)
                .containsExactlyInAnyOrder("APPLICATION", "RUNTIME_POSTGRES_DATABASE");
            return 14;
        });
        when(coolifyApiClient.start(connection, "app-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setTargetProfileId("dtp-coolify-production");

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(application), List.of(database));

        ProvisioningResult result = provider.provision(deployment(), version(), release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 2);

        assertThat(result.detailsJson()).contains(
            "runtimeDatabaseProviderResourceHandleId",
            "db-uuid",
            "COOLIFY_POSTGRES"
        );
        ArgumentCaptor<CoolifyCreatePostgresDatabaseRequest> databaseRequest =
            ArgumentCaptor.forClass(CoolifyCreatePostgresDatabaseRequest.class);
        verify(coolifyApiClient).createPostgresDatabase(eq(connection), databaseRequest.capture());
        assertThat(databaseRequest.getValue().name()).isEqualTo("ai-fabric-runtime-postgres-dep-123");
        assertThat(databaseRequest.getValue().postgresUser()).isEqualTo("runtime_user");
        assertThat(databaseRequest.getValue().postgresDatabase()).isEqualTo("runtime_chat");
        assertThat(databaseRequest.getValue().isPublic()).isFalse();
        assertThat(databaseRequest.getValue().runtimeSettings().limitsMemory()).isEqualTo("512M");
        assertThat(databaseRequest.getValue().runtimeSettings().limitsCpus()).isEqualTo("0.250");

        ArgumentCaptor<List<CoolifyEnvVar>> envCaptor = ArgumentCaptor.forClass(List.class);
        verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("app-uuid"), envCaptor.capture());
        Map<String, String> env = envCaptor.getValue().stream()
            .filter(envVar -> !envVar.preview())
            .filter(envVar -> envVar.key() != null && envVar.value() != null)
            .collect(Collectors.toMap(CoolifyEnvVar::key, CoolifyEnvVar::value));
        assertThat(env).containsEntry("SPRING_DATASOURCE_URL", "jdbc:postgresql://db-uuid:5432/runtime_chat");
        assertThat(env).containsEntry("SPRING_DATASOURCE_DRIVER_CLASS_NAME", "org.postgresql.Driver");
        assertThat(env).containsEntry("SPRING_DATASOURCE_USERNAME", "runtime_user");
        assertThat(env).containsEntry("SPRING_DATASOURCE_PASSWORD", "pg-password");
        assertThat(env).containsEntry("PLATFORM_RUNTIME_DATABASE_MODE", "COOLIFY_POSTGRES");
        assertThat(env).containsEntry("PLATFORM_RUNTIME_DATABASE_RESOURCE_UUID", "db-uuid");
    }

    @Test
    void provisionsConversationHandoverConnectorWithRestrictedDatabaseRole() throws Exception {
        provisionConversationHandover(false, false);
    }

    @Test
    void selfHostedHandoverUsesTargetScopedAliasesForPrivateCallbacks() throws Exception {
        provisionConversationHandover(true, false, false, true);
    }

    @Test
    void selfHostedAliasesRemainDistinctForTargetsAndBrainsEvenWithLongNormalizedIds() {
        var provider = provider();
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED));
        var brain = deployment(); brain.setId("brain-" + "a".repeat(80));
        var stage = profile(); stage.setId("target-" + "b".repeat(80) + "-staging");
        var prod = profile(); prod.setId("target-" + "b".repeat(80) + "-production");
        var otherBrain = deployment(); otherBrain.setId(brain.getId() + "-other");
        String stageRuntime = ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", brain, stage, "runtime");
        String prodRuntime = ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", brain, prod, "runtime");
        String stageConnector = ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", brain, stage, "connector");
        String otherRuntime = ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", otherBrain, stage, "runtime");
        assertThat(Set.of(stageRuntime, prodRuntime, stageConnector, otherRuntime)).hasSize(4);
        for (String name : List.of(stageRuntime, prodRuntime, stageConnector, otherRuntime)) {
            assertThat(name).matches("[a-z0-9-]+").hasSizeLessThanOrEqualTo(63);
        }
        assertThat((String) ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", brain, stage, "runtime"))
            .isEqualTo(stageRuntime);
    }

    @ParameterizedTest
    @ValueSource(strings = {"runtime", "connector", "vectorization-runner"})
    void selfHostedGeneratedDomainsUseExactTargetIdentityWithoutTruncatingTheDnsLabel(String role) {
        var provider = provider();
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED));
        var brain = deployment(); brain.setId("brain-" + "a".repeat(80));
        var staging = profile(); staging.setId("target-" + "b".repeat(80) + "-staging");
        var production = profile(); production.setId("target-" + "b".repeat(80) + "-production");
        production.setEnvironmentName("production");
        var otherBrain = deployment(); otherBrain.setId(brain.getId() + "-other");
        // Identical connection labels and suffixes still require different hosts for the exact targets.
        var config = connection().config();
        var defaults = objectMapper.createObjectNode();
        String stageDomain = ReflectionTestUtils.invokeMethod(provider, "resolveDomain", brain, staging, defaults, config, false, role);
        String prodDomain = ReflectionTestUtils.invokeMethod(provider, "resolveDomain", brain, production, defaults, config, false, role);
        String otherDomain = ReflectionTestUtils.invokeMethod(provider, "resolveDomain", otherBrain, staging, defaults, config, false, role);
        assertThat(Set.of(stageDomain, prodDomain, otherDomain)).hasSize(3);
        for (String domain : List.of(stageDomain, prodDomain, otherDomain)) {
            assertThat(domain).matches("http://loomai-" + role + "-[a-f0-9]{32}\\.runtime\\.example\\.test");
            assertThat(java.net.URI.create(domain).getHost().split("\\.")[0]).hasSizeLessThanOrEqualTo(63);
        }
        staging.setName("Renamed display label");
        assertThat((String) ReflectionTestUtils.invokeMethod(provider, "resolveDomain", brain, staging, defaults, config, false, role))
            .isEqualTo(stageDomain);
    }

    @Test void saasGeneratedDomainsKeepExistingHostnamesForEveryRole() {
        var provider = provider();
        for (var role : Map.of("runtime", "dep-123", "connector", "dep-123-connector",
            "vectorization-runner", "dep-123-vectorization-runner").entrySet()) {
            assertThat((String) ReflectionTestUtils.invokeMethod(provider, "resolveDomain", deployment(), profile(),
                objectMapper.createObjectNode(), connection().config(), false, role.getKey()))
                .isEqualTo("http://" + role.getValue() + ".runtime.example.test");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void generatedDomainScopingPreservesExplicitDomainsHttpsAndProviderAutogeneration(boolean selfHosted) {
        var provider = provider();
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(selfHosted
            ? InstallationProperties.Mode.SELF_HOSTED : InstallationProperties.Mode.SAAS));
        var config = mock(CoolifyTargetProfileConfig.class);
        when(config.forceHttps()).thenReturn(true);
        when(config.defaultPublicDomainSuffix()).thenReturn("runtime.example.test");
        var defaults = objectMapper.createObjectNode().put("domain", "existing.example.test")
            .put("connectorDomain", "https://existing-connector.example.test");
        for (String role : List.of("runtime", "connector", "vectorization-runner")) {
            assertThat((String) ReflectionTestUtils.invokeMethod(provider, "resolveDomain", deployment(), profile(), defaults, config, false, role))
                .isEqualTo("connector".equals(role) ? "https://existing-connector.example.test" : "https://existing.example.test");
            assertThat((String) ReflectionTestUtils.invokeMethod(provider, "resolveDomain", deployment(), profile(), defaults, config, true, role))
                .isNull();
        }
        assertThat((String) ReflectionTestUtils.invokeMethod(provider, "resolveDomain", deployment(), profile(),
            objectMapper.createObjectNode(), config, false, "runtime")).startsWith("https://");
        when(config.defaultPublicDomainSuffix()).thenReturn(null);
        assertThat((String) ReflectionTestUtils.invokeMethod(provider, "resolveDomain", deployment(), profile(),
            objectMapper.createObjectNode(), config, false, "runtime")).isNull();
    }

    @Test
    void firstDeskPromotionPreparesTargetBeforePlanningAndRegistersPublicCallbackBeforeEnvironmentOrDeploy() throws Exception {
        provisionConversationHandover(true, false);
    }

    @Test
    void rejectedDeskRegistrationStopsBeforeAnyEnvironmentUpdateOrApplicationDeployment() throws Exception {
        provisionConversationHandover(true, true);
    }

    @Test
    void ticketOnlyApplyPreparesItsManagedCredentialBeforePlanningWithoutHumanCallback() throws Exception {
        provisionConversationHandover(false, false, true);
    }

    private void provisionConversationHandover(boolean deskEnabled, boolean rejectRegistration) throws Exception {
        provisionConversationHandover(deskEnabled, rejectRegistration, false);
    }

    private void provisionConversationHandover(boolean deskEnabled, boolean rejectRegistration, boolean ticketActions) throws Exception {
        provisionConversationHandover(deskEnabled, rejectRegistration, ticketActions, false);
    }

    private void provisionConversationHandover(boolean deskEnabled, boolean rejectRegistration, boolean ticketActions, boolean selfHosted) throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setId("dtp-coolify-production");
        profile.setEnvironmentName("production");
        profile.setResourceDefaultsJson("""
            {
              "runtimeDatabaseMode": "COOLIFY_POSTGRES",
              "runtimeDatabaseNamePrefix": "ai-fabric-runtime-postgres",
              "runtimeDatabaseName": "runtime_chat",
              "runtimeDatabaseUsername": "runtime_user",
              "runtimeDatabaseImage": "postgres:16-alpine",
              "runtimeDatabasePort": "5432",
              "runtimeDatabasePublic": false
            }
            """);
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "production",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary runtimeApplication = new CoolifyApplicationSummary(
            "runtime-uuid",
            "ai-fabric-runtime-dep-123",
            "https://dep-123.runtime.example.test",
            "running:healthy",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.createObjectNode()
        );
        CoolifyApplicationSummary connectorApplication = new CoolifyApplicationSummary(
            "connector-uuid",
            "ai-fabric-connector-dep-123",
            "https://dep-123-connector.runtime.example.test",
            "running:healthy",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.createObjectNode()
        );
        CoolifyDatabaseSummary database = new CoolifyDatabaseSummary(
            "db-uuid",
            "ai-fabric-runtime-postgres-dep-123",
            "running:healthy",
            "postgresql",
            "runtime_user",
            "runtime_chat",
            objectMapper.createObjectNode()
        );
        DeploymentVersionEntity handoverVersion = version();
        handoverVersion.setBehaviorConfigJson("""
            {
              "executionExtensions": ["CONVERSATION_HANDOVER"]
            }
            """);
        if (deskEnabled) {
            var behavior = (ObjectNode) objectMapper.readTree(handoverVersion.getBehaviorConfigJson());
            behavior.putObject("conversationHandover").put("marketplacePluginId", "mkp-integration-loomai-desk");
            handoverVersion.setBehaviorConfigJson(behavior.toString());
        }
        if (ticketActions) {
            handoverVersion.setBehaviorConfigJson("{}");
            handoverVersion.setActionsConfigJson("""
                {"actions":[{"route":{"url":"${MANAGED_DESK_TICKET_COMMANDS_URL}",
                 "headers":{"X-LoomAI-Ticket-Connector-Key":"${MANAGED_DESK_TICKET_CONNECTOR_KEY}"}}}]}
                """);
        }

        when(targetProfileRepository.findById("dtp-coolify-production")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact());
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class)))
            .thenReturn(railwayPlanWithHandoverPersistence());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-production"),
            anyString()
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createDockerImageApplication(eq(connection), any()))
            .thenReturn("runtime-uuid")
            .thenReturn("connector-uuid");
        when(coolifyApiClient.getApplication(connection, "runtime-uuid")).thenReturn(Optional.of(runtimeApplication));
        when(coolifyApiClient.getApplication(connection, "connector-uuid")).thenReturn(Optional.of(connectorApplication));
        when(platformSecretService.resolveSecret(
            "MANAGED_RUNTIME_POSTGRES_PASSWORD_DEP_DEP_123_PROFILE_DTP_COOLIFY_PRODUCTION"
        )).thenReturn("runtime-db-password");
        when(platformSecretService.resolveSecret(
            DeploymentExecutionSecretService.integrationConnectorDatabasePasswordName("dep-123")
        )).thenReturn("connector-db-password");
        when(coolifyApiClient.listDatabases(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPostgresDatabase(eq(connection), any())).thenReturn("db-uuid");
        when(coolifyApiClient.getDatabase(connection, "db-uuid")).thenReturn(Optional.of(database));
        when(coolifyApiClient.startDatabase(connection, "db-uuid"))
            .thenReturn(new CoolifyActionResponse("Database start queued.", "db-deploy", objectMapper.createObjectNode()));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("runtime-uuid"), any())).thenReturn(14);
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("connector-uuid"), any())).thenReturn(18);
        when(coolifyApiClient.start(connection, "connector-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Connector deployment queued.", "connector-deploy-1", objectMapper.createObjectNode()))
            .thenReturn(new CoolifyActionResponse("Connector redeployment queued.", "connector-deploy-2", objectMapper.createObjectNode()));
        when(coolifyApiClient.deleteEnvironmentVariablesByKey(
            eq(connection),
            eq("connector-uuid"),
            any()
        )).thenReturn(4);
        when(coolifyApiClient.start(connection, "runtime-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Runtime deployment queued.", "runtime-deploy", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setTargetProfileId("dtp-coolify-production");

        var deskProvisioner = mock(com.ai.fabric.platform.backend.desk.DeskBindingProvisioner.class);
        ReflectionTestUtils.setField(provider, "deskBindingProvisioner", deskProvisioner);
        ReflectionTestUtils.setField(provider, "installation", new InstallationProperties(selfHosted
            ? InstallationProperties.Mode.SELF_HOSTED : InstallationProperties.Mode.SAAS));
        if (rejectRegistration) {
            org.mockito.Mockito.doThrow(new IllegalStateException("DESK_REGISTRATION_REJECTED"))
                .when(deskProvisioner).registerCallback(any(), eq(profile), eq("https://dep-123-connector.runtime.example.test"));
        }

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(runtimeApplication, connectorApplication), List.of(database));

        if (rejectRegistration) {
            assertThatThrownBy(() -> provider.provision(deployment(), handoverVersion, release, ProvisioningProgressTracker.noop()))
                .hasMessageContaining("DESK_REGISTRATION_REJECTED");
            verify(coolifyApiClient, never()).updateEnvironmentVariables(any(), anyString(), any());
            verify(coolifyApiClient, never()).start(any(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyBoolean());
            return;
        }
        ProvisioningResult result = provider.provision(
            deployment(),
            handoverVersion,
            release,
            ProvisioningProgressTracker.noop()
        );
        assertCreatedReceipts(receipts, 3);
        if (deskEnabled || ticketActions) {
            var order = inOrder(deskProvisioner, railwayProvisioningPlanService, coolifyApiClient);
            order.verify(deskProvisioner).prepareForApply(any(), eq(handoverVersion), eq(release), eq(profile));
            order.verify(railwayProvisioningPlanService).buildPlan(any(), eq(handoverVersion), isNull(), eq("dtp-coolify-production"), nullable(String.class));
            if (deskEnabled)
                order.verify(deskProvisioner).registerCallback(any(), eq(profile), eq("https://dep-123-connector.runtime.example.test"));
            else verify(deskProvisioner, never()).registerCallback(any(), any(), anyString());
            order.verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("runtime-uuid"), any());
            order.verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("connector-uuid"), any());
            order.verify(coolifyApiClient).start(eq(connection), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyBoolean());
        } else {
            verifyNoInteractions(deskProvisioner);
        }

        assertThat(result.detailsJson()).contains("connector-uuid", "db-uuid", "COOLIFY_POSTGRES");
        // The remaining shared fixture assertions concern the optional human-channel private network.
        if (ticketActions) return;
        String runtimeAlias = selfHosted
            ? ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", deployment(), profile, "runtime")
            : "loomai-runtime-dep-123";
        String connectorAlias = selfHosted
            ? ReflectionTestUtils.invokeMethod(provider, "integrationInternalName", deployment(), profile, "connector")
            : "loomai-connector-dep-123";
        if (selfHosted) {
            var requests = ArgumentCaptor.forClass(CoolifyCreateDockerImageApplicationRequest.class);
            verify(coolifyApiClient, times(2)).createDockerImageApplication(eq(connection), requests.capture());
            assertThat(requests.getAllValues()).extracting(CoolifyCreateDockerImageApplicationRequest::domains)
                .containsExactly("http://" + runtimeAlias + ".runtime.example.test", "http://" + connectorAlias + ".runtime.example.test");
        }
        verify(coolifyApiClient).configurePrivateApplicationNetwork(
            connection,
            "runtime-uuid",
            runtimeAlias
        );
        verify(coolifyApiClient).configurePrivateApplicationNetwork(
            connection,
            "connector-uuid",
            connectorAlias
        );
        ArgumentCaptor<List<CoolifyEnvVar>> runtimeEnvCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<CoolifyEnvVar>> connectorEnvCaptor = ArgumentCaptor.forClass(List.class);
        verify(coolifyApiClient).updateEnvironmentVariables(
            eq(connection),
            eq("runtime-uuid"),
            runtimeEnvCaptor.capture()
        );
        verify(coolifyApiClient).updateEnvironmentVariables(
            eq(connection),
            eq("connector-uuid"),
            connectorEnvCaptor.capture()
        );
        Map<String, CoolifyEnvVar> runtimeEnv = envByKey(runtimeEnvCaptor.getValue());
        Map<String, CoolifyEnvVar> connectorEnv = envByKey(connectorEnvCaptor.getValue());
        assertThat(runtimeEnv.get("AI_FABRIC_CONNECTOR_PUBLIC_BASE_URL").value())
            .isEqualTo("https://dep-123-connector.runtime.example.test");
        assertThat(connectorEnv.get("AI_FABRIC_RUNTIME_INTERNAL_BASE_URL").value())
            .isEqualTo("http://" + runtimeAlias + ":8097");
        assertThat(connectorEnv.get("REST_CONNECTOR_JDBC_URL").value())
            .isEqualTo("jdbc:postgresql://db-uuid:5432/runtime_chat");
        assertThat(connectorEnv.get("REST_CONNECTOR_JDBC_USERNAME").value()).isEqualTo("integration_dep_123");
        assertThat(connectorEnv.get("REST_CONNECTOR_JDBC_PASSWORD").value()).isEqualTo("connector-db-password");
        assertThat(connectorEnv.get("REST_CONNECTOR_BOOTSTRAP_JDBC_USERNAME").value()).isEqualTo("runtime_user");
        assertThat(connectorEnv.get("REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD").value())
            .isEqualTo("runtime-db-password");
        verify(coolifyApiClient).deleteEnvironmentVariablesByKey(
            connection,
            "connector-uuid",
            Set.of(
                "REST_CONNECTOR_BOOTSTRAP_JDBC_URL",
                "REST_CONNECTOR_BOOTSTRAP_JDBC_USERNAME",
                "REST_CONNECTOR_BOOTSTRAP_JDBC_PASSWORD",
                "REST_CONNECTOR_DATABASE_ROLE"
            )
        );
        verify(coolifyApiClient, times(2)).start(connection, "connector-uuid", true, true);
    }

    @Test
    void rejectsDuplicateExactNameRuntimeDatabasesBeforeConfiguration() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setId("dtp-coolify-production");
        profile.setEnvironmentName("production");
        profile.setResourceDefaultsJson("""
            {
              "runtimeDatabaseMode": "COOLIFY_POSTGRES",
              "runtimeDatabaseNamePrefix": "ai-fabric-runtime-postgres"
            }
            """);
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "production",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.createObjectNode()
        );
        CoolifyDatabaseSummary duplicateOne = new CoolifyDatabaseSummary(
            "db-one",
            "ai-fabric-runtime-postgres-dep-123",
            "running:healthy",
            "postgresql",
            "runtime_user",
            "runtime_chat",
            objectMapper.createObjectNode()
        );
        CoolifyDatabaseSummary duplicateTwo = new CoolifyDatabaseSummary(
            "db-two",
            "ai-fabric-runtime-postgres-dep-123",
            "exited:unhealthy",
            "postgresql",
            "runtime_user",
            "runtime_chat",
            objectMapper.createObjectNode()
        );

        when(targetProfileRepository.findById("dtp-coolify-production")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact());
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-production"),
            anyString()
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createDockerImageApplication(eq(connection), any())).thenReturn("app-uuid");
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));
        when(platformSecretService.resolveSecret("MANAGED_RUNTIME_POSTGRES_PASSWORD_DEP_DEP_123_PROFILE_DTP_COOLIFY_PRODUCTION"))
            .thenReturn("pg-password");
        when(coolifyApiClient.listDatabases(connection)).thenReturn(List.of(duplicateOne, duplicateTwo));
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setTargetProfileId("dtp-coolify-production");

        assertThatThrownBy(() -> provider.provision(
            deployment(),
            version(),
            release,
            ProvisioningProgressTracker.noop()
        ))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("RECONCILIATION_REQUIRED");

        verify(coolifyApiClient, never()).createPostgresDatabase(eq(connection), any());
        verify(coolifyApiClient, never()).updateEnvironmentVariables(eq(connection), anyString(), any());
        verify(resourceHandleRepository, never()).save(any());
    }

    @Test
    void managedVectorProvisioningPassesTheExactReleaseTargetInBothBranches() {
        for (boolean required : List.of(true, false)) {
            for (String target : List.of("dtp-coolify-staging", "dtp-coolify-production")) {
                var vectorProvisioning = mock(DeploymentManagedVectorProvisioningService.class);
                var vectorResources = mock(DeploymentManagedVectorResourceService.class);
                var provider = fixtureProvider(mock(DeploymentTargetProfileRepository.class),
                    mock(DeploymentProviderResourceHandleRepository.class), mock(DeploymentSourceArtifactService.class),
                    mock(RailwayProvisioningPlanService.class), vectorProvisioning, vectorResources,
                    mock(CoolifyTargetProfileResolver.class), mock(CoolifyApiClient.class), null, null, null, objectMapper);
                var deployment = deployment();
                var version = version();
                var release = release();
                release.setTargetProfileId(target);
                var result = new ManagedVectorProvisioningResult(objectMapper.createObjectNode(), objectMapper.createObjectNode());
                when(vectorProvisioning.requiresProvisioning(version)).thenReturn(required);
                when(vectorProvisioning.ensureProvisioned(deployment, version, target)).thenReturn(result);

                ManagedVectorProvisioningResult actual = ReflectionTestUtils.invokeMethod(provider,
                    "ensureManagedVectorProvisioned", deployment, version, release, ProvisioningProgressTracker.noop());

                assertThat(actual).isSameAs(result);
                verify(vectorProvisioning).ensureProvisioned(deployment, version, target);
                verify(vectorProvisioning, never()).ensureProvisioned(any(), any());
                verify(vectorResources).syncProvisionedResources(deployment, version, release, result);
            }
        }
    }

    @Test
    void managedVectorProvisioningKeepsTargetValidationFailuresVisible() {
        var vectorProvisioning = mock(DeploymentManagedVectorProvisioningService.class);
        var vectorResources = mock(DeploymentManagedVectorResourceService.class);
        var provider = fixtureProvider(mock(DeploymentTargetProfileRepository.class),
            mock(DeploymentProviderResourceHandleRepository.class), mock(DeploymentSourceArtifactService.class),
            mock(RailwayProvisioningPlanService.class), vectorProvisioning, vectorResources,
            mock(CoolifyTargetProfileResolver.class), mock(CoolifyApiClient.class), null, null, null, objectMapper);
        var deployment = deployment();
        var version = version();
        var release = release();
        release.setTargetProfileId(null);
        when(vectorProvisioning.requiresProvisioning(version)).thenReturn(true);
        when(vectorProvisioning.ensureProvisioned(deployment, version, null))
            .thenThrow(new RailwayProvisioningConfigurationException("MANAGED_VECTOR_TARGET_REQUIRED"));

        assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(provider, "ensureManagedVectorProvisioned",
            deployment, version, release, ProvisioningProgressTracker.noop()))
            .hasMessageContaining("MANAGED_VECTOR_TARGET_REQUIRED");
        verify(vectorProvisioning).ensureProvisioned(deployment, version, null);
        verify(vectorProvisioning, never()).ensureProvisioned(any(), any());
        verifyNoInteractions(vectorResources);
    }

    @Test
    void provisionsPublicGitApplicationWithResolvedManagedVectorProviderConfig() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        DeploymentManagedVectorProvisioningService managedVectorProvisioningService =
            mock(DeploymentManagedVectorProvisioningService.class);
        DeploymentManagedVectorResourceService managedVectorResourceService =
            mock(DeploymentManagedVectorResourceService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setSourceStrategy("GIT_SOURCE");
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"app-uuid\",\"status\":\"running:healthy\"}")
        );
        JsonNode effectiveProviderConfig = objectMapper.readTree("""
            {
              "vectorStrategy": "qdrant",
              "qdrantHost": "https://managed-qdrant.example",
              "qdrantRuntimeApiKeySecretName": "MANAGED_QDRANT_RUNTIME_KEY"
            }
            """);
        ManagedVectorProvisioningResult managedVectorResult = new ManagedVectorProvisioningResult(
            effectiveProviderConfig,
            objectMapper.readTree("{\"enabled\":true,\"vectorStrategy\":\"qdrant\",\"mode\":\"MANAGED_CLOUD_CLUSTER\"}")
        );
        RailwayProvisioningPlanSummary plan = railwayPlanWithRuntimeEnv(List.of(
            new RailwayEnvVarSummary("AI_CONFIG_DEFAULT_FILE", "https://artifacts.example/entities.yaml"),
            new RailwayEnvVarSummary("AI_PROVIDERS_QDRANT_HOST", "https://managed-qdrant.example")
        ));

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(managedVectorProvisioningService.requiresProvisioning(any())).thenReturn(true);
        when(managedVectorProvisioningService.ensureProvisioned(any(), any(), eq("dtp-coolify-staging")))
            .thenReturn(managedVectorResult);
        when(railwayProvisioningPlanService.buildPlan(any(), any(), eq(effectiveProviderConfig), anyString(), nullable(String.class))).thenReturn(plan);
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPublicApplication(eq(connection), any())).thenReturn("app-uuid");
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("app-uuid"), any())).thenReturn(3);
        when(coolifyApiClient.start(connection, "app-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            managedVectorProvisioningService,
            managedVectorResourceService,
            targetProfileResolver,
            coolifyApiClient,
            null,
            null,
            null,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setSourceArtifactId(null);

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(application), List.of());

        ProvisioningResult result = provider.provision(deployment(), version(), release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 1);

        verify(railwayProvisioningPlanService).buildPlan(any(), any(), eq(effectiveProviderConfig), anyString(), nullable(String.class));
        verify(managedVectorResourceService).syncProvisionedResources(any(), any(), any(), eq(managedVectorResult));
        ArgumentCaptor<List<CoolifyEnvVar>> env = ArgumentCaptor.forClass(List.class);
        verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("app-uuid"), env.capture());
        Map<String, String> values = env.getValue().stream()
            .filter(value -> !value.preview())
            .filter(value -> value.value() != null)
            .collect(Collectors.toMap(CoolifyEnvVar::key, CoolifyEnvVar::value));
        assertThat(values).containsEntry("AI_PROVIDERS_QDRANT_HOST", "https://managed-qdrant.example");
        assertThat(result.detailsJson()).contains(
            "\"managedVectorProvisioning\"",
            "\"effectiveProviderConfig\"",
            "managed-qdrant.example"
        );
    }

    @Test
    void provisionsApplicationInsideCustomerCoolifyProjectAndEnvironment() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformCustomerRepository platformCustomerRepository = mock(PlatformCustomerRepository.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setSourceStrategy("GIT_SOURCE");
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "default-project",
                "staging",
                "default-env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"app-uuid\",\"status\":\"running:healthy\",\"project_uuid\":\"customer-project\"}")
        );
        PlatformCustomerEntity customer = new PlatformCustomerEntity();
        customer.setId("customer");
        customer.setName("Shopping Companion Test");
        customer.setSlug("shopping-companion-test");
        customer.setStatus("ACTIVE");
        customer.setPlatformManaged(true);
        customer.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        customer.setUpdatedAt(Instant.parse("2026-05-01T00:00:00Z"));

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(platformCustomerRepository.findById("customer")).thenReturn(Optional.of(customer));
        when(coolifyApiClient.listProjects(connection)).thenReturn(List.of());
        when(coolifyApiClient.createProject(eq(connection), eq("customer-shopping-companion-test"), anyString()))
            .thenReturn("customer-project");
        when(coolifyApiClient.listEnvironments(connection, "customer-project")).thenReturn(List.of());
        when(coolifyApiClient.createEnvironment(connection, "customer-project", "staging")).thenReturn("customer-env");
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPublicApplication(eq(connection), any())).thenReturn("app-uuid");
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("app-uuid"), any())).thenReturn(10);
        when(coolifyApiClient.start(connection, "app-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            null,
            platformCustomerRepository,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setSourceArtifactId(null);

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            "customer-project", "customer-env", List.of(application), List.of());

        ProvisioningResult result = provider.provision(deployment(), version(), release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 1);

        assertThat(result.detailsJson()).contains(
            "\"customerProjectGroupingEnabled\" : true",
            "\"projectUuid\" : \"customer-project\"",
            "\"projectName\" : \"customer-shopping-companion-test\"",
            "\"environmentUuid\" : \"customer-env\""
        );
        ArgumentCaptor<CoolifyCreatePublicApplicationRequest> request =
            ArgumentCaptor.forClass(CoolifyCreatePublicApplicationRequest.class);
        verify(coolifyApiClient).createPublicApplication(eq(connection), request.capture());
        assertThat(request.getValue().projectUuid()).isEqualTo("customer-project");
        assertThat(request.getValue().environmentName()).isEqualTo("staging");
        assertThat(request.getValue().environmentUuid()).isEqualTo("customer-env");

        ArgumentCaptor<DeploymentProviderResourceHandleEntity> handle =
            ArgumentCaptor.forClass(DeploymentProviderResourceHandleEntity.class);
        verify(resourceHandleRepository, atLeastOnce()).save(handle.capture());
        assertThat(handle.getValue().getProviderProjectUuid()).isEqualTo("customer-project");
        assertThat(handle.getValue().getProviderEnvironmentUuid()).isEqualTo("customer-env");
        assertThat(handle.getValue().getMetadataJson()).contains("customer-shopping-companion-test");
        verifyNoInteractions(sourceArtifactService);
    }

    @Test
    void refusesToDeleteOrReplaceExistingHandleWhenCoolifyProjectScopeChanges() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformCustomerRepository platformCustomerRepository = mock(PlatformCustomerRepository.class);

        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "default-project",
                "staging",
                "default-env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        PlatformCustomerEntity customer = new PlatformCustomerEntity();
        customer.setId("customer");
        customer.setName("Acme");
        customer.setSlug("acme");
        customer.setStatus("ACTIVE");
        customer.setPlatformManaged(true);
        customer.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        customer.setUpdatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        DeploymentProviderResourceHandleEntity oldHandle = new DeploymentProviderResourceHandleEntity();
        oldHandle.setId("dprh-old");
        oldHandle.setDeploymentId("dep-123");
        oldHandle.setTargetProfileId("dtp-coolify-staging");
        oldHandle.setResourceKind("APPLICATION");
        oldHandle.setProviderType(DeploymentProviderType.COOLIFY);
        oldHandle.setProviderResourceUuid("old-app");
        oldHandle.setProviderProjectUuid("default-project");
        oldHandle.setProviderEnvironmentUuid("default-env");
        oldHandle.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        CoolifyApplicationSummary newApplication = new CoolifyApplicationSummary(
            "new-app",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.readTree("{\"uuid\":\"new-app\",\"status\":\"running:healthy\",\"project_uuid\":\"customer-project\"}")
        );
        CoolifyApplicationSummary conflictingOldApplication = new CoolifyApplicationSummary(
            "old-app",
            "ai-fabric-runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            "ghcr.io/example/runtime",
            "sha",
            objectMapper.readTree("{\"uuid\":\"old-app\",\"status\":\"running:healthy\",\"project_uuid\":\"default-project\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(sourceArtifactService.require("dsa-123")).thenReturn(artifact());
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class))).thenReturn(railwayPlan());
        when(platformCustomerRepository.findById("customer")).thenReturn(Optional.of(customer));
        when(coolifyApiClient.listProjects(connection)).thenReturn(List.of());
        when(coolifyApiClient.createProject(eq(connection), eq("customer-acme"), anyString()))
            .thenReturn("customer-project");
        when(coolifyApiClient.listEnvironments(connection, "customer-project")).thenReturn(List.of());
        when(coolifyApiClient.createEnvironment(connection, "customer-project", "staging")).thenReturn("customer-env");
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.of(oldHandle));
        when(coolifyApiClient.delete(connection, "old-app", true, false, true, true))
            .thenReturn(new CoolifyActionResponse("Deleted.", null, objectMapper.createObjectNode()));
        when(coolifyApiClient.getApplication(connection, "old-app")).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection))
            .thenReturn(List.of())
            .thenReturn(List.of(conflictingOldApplication));
        when(coolifyApiClient.createDockerImageApplication(eq(connection), any()))
            .thenThrow(new CoolifyApiException("duplicate app", 409, "/applications/dockerimage"))
            .thenReturn("new-app");
        when(coolifyApiClient.getApplication(connection, "new-app")).thenReturn(Optional.of(newApplication));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("new-app"), any())).thenReturn(8);
        when(coolifyApiClient.start(connection, "new-app", true, true))
            .thenReturn(new CoolifyActionResponse("Deployment request queued.", "deploy-uuid", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            null,
            platformCustomerRepository,
            objectMapper
        );

        assertThatThrownBy(() -> provider.provision(deployment(), version(), release(), ProvisioningProgressTracker.noop()))
            .hasMessageContaining("RECONCILIATION_REQUIRED");
        verify(coolifyApiClient, never()).delete(connection, "old-app", true, false, true, true);
        verify(coolifyApiClient, never()).updateDockerImageApplication(eq(connection), eq("old-app"), any());
        verify(coolifyApiClient, never()).createDockerImageApplication(eq(connection), any());
        verify(resourceHandleRepository, never()).save(any());
    }

    @Test
    void provisionsPublicGitRuntimeAndConnectorApplicationsWithResolvedSecrets() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setSourceStrategy("GIT_SOURCE");
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary runtimeApplication = new CoolifyApplicationSummary(
            "runtime-uuid",
            "runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"runtime-uuid\",\"status\":\"running:healthy\"}")
        );
        CoolifyApplicationSummary connectorApplication = new CoolifyApplicationSummary(
            "connector-uuid",
            "rest-connector-dep-123",
            "http://dep-123-connector.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"connector-uuid\",\"status\":\"running:healthy\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class)))
            .thenReturn(railwayPlanWithConnectorAndSecrets());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("APPLICATION")
        )).thenReturn(Optional.empty());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            eq("CONNECTOR_APPLICATION")
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPublicApplication(eq(connection), any()))
            .thenReturn("runtime-uuid")
            .thenReturn("connector-uuid");
        when(coolifyApiClient.getApplication(connection, "runtime-uuid")).thenReturn(Optional.of(runtimeApplication));
        when(coolifyApiClient.getApplication(connection, "connector-uuid")).thenReturn(Optional.of(connectorApplication));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("runtime-uuid"), any())).thenReturn(12);
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("connector-uuid"), any())).thenReturn(8);
        when(coolifyApiClient.start(connection, "runtime-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Runtime deployment queued.", "runtime-deploy", objectMapper.createObjectNode()));
        when(coolifyApiClient.start(connection, "connector-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Connector deployment queued.", "connector-deploy", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(platformSecretService.resolveSecret("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY")).thenReturn("runtime-secret");
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );
        DeploymentReleaseEntity release = release();
        release.setSourceArtifactId(null);

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(runtimeApplication, connectorApplication), List.of());

        ProvisioningResult result = provider.provision(deployment(), version(), release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 2);

        assertThat(result.runtimeBaseUrl()).isEqualTo("http://dep-123.runtime.example.test");
        assertThat(result.connectorBaseUrl()).isEqualTo("http://dep-123-connector.runtime.example.test");
        assertThat(result.detailsJson()).contains(
            "runtimeProviderResourceHandleId",
            "connectorProviderResourceHandleId",
            "connector-uuid"
        );

        ArgumentCaptor<CoolifyCreatePublicApplicationRequest> request =
            ArgumentCaptor.forClass(CoolifyCreatePublicApplicationRequest.class);
        verify(coolifyApiClient, times(2)).createPublicApplication(eq(connection), request.capture());
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::dockerfileLocation)
            .containsExactly(
                "/ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
                "/ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile"
            );
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::domains)
            .containsExactly(
                "http://dep-123.runtime.example.test",
                "http://dep-123-connector.runtime.example.test"
            );
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::portsExposes)
            .containsExactly("8097", "8082");
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::healthCheckPath)
            .containsExactly("/actuator/health/liveness", "/actuator/health/liveness");
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::healthCheckPort)
            .containsExactly("8097", "8082");

        ArgumentCaptor<List<CoolifyEnvVar>> runtimeEnv = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<CoolifyEnvVar>> connectorEnv = ArgumentCaptor.forClass(List.class);
        verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("runtime-uuid"), runtimeEnv.capture());
        verify(coolifyApiClient).updateEnvironmentVariables(eq(connection), eq("connector-uuid"), connectorEnv.capture());
        Map<String, CoolifyEnvVar> runtimeEnvByKey = envByKey(runtimeEnv.getValue());
        Map<String, CoolifyEnvVar> connectorEnvByKey = envByKey(connectorEnv.getValue());

        assertThat(runtimeEnvByKey.get("ACTIONS_CONNECTOR_BASE_URL").value())
            .isEqualTo("http://dep-123-connector.runtime.example.test");
        assertThat(runtimeEnvByKey.get("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY").value())
            .isEqualTo("runtime-secret");
        assertThat(runtimeEnvByKey.get("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY").shownOnce()).isTrue();
        assertThat(runtimeEnv.getValue())
            .filteredOn(env -> "PLATFORM_DEPLOYMENT_VERSION_ID".equals(env.key()))
            .extracting(CoolifyEnvVar::preview)
            .containsExactly(false, true);
        assertThat(connectorEnvByKey.get("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL").value())
            .isEqualTo("http://dep-123.runtime.example.test");
        assertThat(connectorEnvByKey.get("AI_FABRIC_RUNTIME_INTERNAL_BASE_URL").value())
            .isEqualTo("http://dep-123.runtime.example.test");
        assertThat(connectorEnvByKey.get("REST_CONNECTOR_RUNTIME_PROXY_API_KEY").value())
            .isEqualTo("runtime-secret");
        assertThat(connectorEnvByKey.get("REST_CONNECTOR_RUNTIME_PROXY_API_KEY").shownOnce()).isTrue();
        assertThat(connectorEnv.getValue())
            .filteredOn(env -> "PLATFORM_DEPLOYMENT_VERSION_ID".equals(env.key()))
            .extracting(CoolifyEnvVar::preview)
            .containsExactly(false, true);
        InOrder dependencyStartOrder = inOrder(coolifyApiClient);
        dependencyStartOrder.verify(coolifyApiClient).start(connection, "runtime-uuid", true, true);
        dependencyStartOrder.verify(coolifyApiClient).start(connection, "connector-uuid", true, true);
        verifyNoInteractions(sourceArtifactService);
    }

    @Test
    void provisionsCoolifyVectorizationRunnerApplicationWhenPlanRequiresIt() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);
        PlatformSecretService platformSecretService = mock(PlatformSecretService.class);
        VectorizationRunnerProvisioningService vectorizationRunnerProvisioningService =
            mock(VectorizationRunnerProvisioningService.class);

        DeploymentTargetProfileEntity profile = profile();
        profile.setSourceStrategy("GIT_SOURCE");
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary runtimeApplication = new CoolifyApplicationSummary(
            "runtime-uuid",
            "runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"runtime-uuid\",\"status\":\"running:healthy\"}")
        );
        CoolifyApplicationSummary connectorApplication = new CoolifyApplicationSummary(
            "connector-uuid",
            "rest-connector-dep-123",
            "http://dep-123-connector.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"connector-uuid\",\"status\":\"running:healthy\"}")
        );
        CoolifyApplicationSummary runnerApplication = new CoolifyApplicationSummary(
            "runner-uuid",
            "vectorization-runner-dep-123",
            null,
            "running:healthy",
            null,
            null,
            objectMapper.readTree("{\"uuid\":\"runner-uuid\",\"status\":\"running:healthy\"}")
        );

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.health(connection)).thenReturn(objectMapper.readTree("{\"status\":\"ok\"}"));
        when(railwayProvisioningPlanService.buildPlan(any(), any(), isNull(), anyString(), nullable(String.class)))
            .thenReturn(railwayPlanWithConnectorRunnerAndSecrets());
        when(resourceHandleRepository.findFirstByDeploymentIdAndTargetProfileIdAndResourceKindOrderByUpdatedAtDesc(
            eq("dep-123"),
            eq("dtp-coolify-staging"),
            anyString()
        )).thenReturn(Optional.empty());
        when(coolifyApiClient.listApplications(connection)).thenReturn(List.of());
        when(coolifyApiClient.createPublicApplication(eq(connection), any()))
            .thenReturn("runtime-uuid")
            .thenReturn("connector-uuid")
            .thenReturn("runner-uuid");
        when(coolifyApiClient.getApplication(connection, "runtime-uuid")).thenReturn(Optional.of(runtimeApplication));
        when(coolifyApiClient.getApplication(connection, "connector-uuid")).thenReturn(Optional.of(connectorApplication));
        when(coolifyApiClient.getApplication(connection, "runner-uuid")).thenReturn(Optional.of(runnerApplication));
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("runtime-uuid"), any())).thenReturn(12);
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("connector-uuid"), any())).thenReturn(8);
        when(coolifyApiClient.updateEnvironmentVariables(eq(connection), eq("runner-uuid"), any())).thenReturn(10);
        when(coolifyApiClient.start(connection, "runtime-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Runtime deployment queued.", "runtime-deploy", objectMapper.createObjectNode()));
        when(coolifyApiClient.start(connection, "connector-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Connector deployment queued.", "connector-deploy", objectMapper.createObjectNode()));
        when(coolifyApiClient.start(connection, "runner-uuid", true, true))
            .thenReturn(new CoolifyActionResponse("Runner deployment queued.", "runner-deploy", objectMapper.createObjectNode()));
        stubFinishedDeployments(coolifyApiClient, connection);
        when(platformSecretService.resolveSecret("AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY")).thenReturn("runtime-secret");
        when(platformSecretService.resolveSecret("MANAGED_VECTORIZATION_RUNNER_TOKEN_DEP_DEP_123")).thenReturn("runner-token");
        when(resourceHandleRepository.save(any(DeploymentProviderResourceHandleEntity.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            platformSecretService,
            objectMapper
        );
        provider.setVectorizationRunnerProvisioningService(vectorizationRunnerProvisioningService);
        DeploymentReleaseEntity release = release();
        release.setSourceArtifactId(null);

        var receipts = creationReceipts(provider, resourceHandleRepository, coolifyApiClient, connection, profile,
            List.of(runtimeApplication, connectorApplication, runnerApplication), List.of());

        ProvisioningResult result = provider.provision(deployment(), version(), release, ProvisioningProgressTracker.noop());
        assertCreatedReceipts(receipts, 3);

        assertThat(result.detailsJson()).contains(
            "\"coolify\"",
            "\"vectorizationRunner\"",
            "\"vectorizationRunnerProviderResourceHandleId\"",
            "\"deploymentStatus\" : \"SUCCESS\""
        );
        ArgumentCaptor<CoolifyCreatePublicApplicationRequest> request =
            ArgumentCaptor.forClass(CoolifyCreatePublicApplicationRequest.class);
        verify(coolifyApiClient, times(3)).createPublicApplication(eq(connection), request.capture());
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::dockerfileLocation)
            .contains(
                "/ai-fabric-product/ai-fabric-vectorization-runner/deploy/railway/Dockerfile"
            );
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::portsExposes)
            .containsExactly("8097", "8082", "8099");
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::healthCheckPath)
            .containsExactly(
                "/actuator/health/liveness",
                "/actuator/health/liveness",
                "/actuator/health/liveness"
            );
        assertThat(request.getAllValues())
            .extracting(CoolifyCreatePublicApplicationRequest::healthCheckPort)
            .containsExactly("8097", "8082", "8099");
        verify(vectorizationRunnerProvisioningService).ensureManagedRegistration(any());
        verifyNoInteractions(sourceArtifactService);
    }

    @Test
    void statusRedactsRawCoolifySecrets() throws Exception {
        DeploymentTargetProfileRepository targetProfileRepository = mock(DeploymentTargetProfileRepository.class);
        DeploymentProviderResourceHandleRepository resourceHandleRepository = mock(DeploymentProviderResourceHandleRepository.class);
        DeploymentSourceArtifactService sourceArtifactService = mock(DeploymentSourceArtifactService.class);
        RailwayProvisioningPlanService railwayProvisioningPlanService = mock(RailwayProvisioningPlanService.class);
        CoolifyTargetProfileResolver targetProfileResolver = mock(CoolifyTargetProfileResolver.class);
        CoolifyApiClient coolifyApiClient = mock(CoolifyApiClient.class);

        DeploymentTargetProfileEntity profile = profile();
        CoolifyConnection connection = new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
        CoolifyApplicationSummary application = new CoolifyApplicationSummary(
            "app-uuid",
            "runtime-dep-123",
            "http://dep-123.runtime.example.test",
            "running:healthy",
            null,
            null,
            objectMapper.readTree("""
                {
                  "uuid": "app-uuid",
                  "name": "runtime-dep-123",
                  "status": "running:healthy",
                  "fqdn": "http://dep-123.runtime.example.test",
                  "git_branch": "Platform-V8",
                  "manual_webhook_secret_github": "should-not-leak",
                  "destination": {
                    "uuid": "destination-uuid",
                    "network": "coolify",
                    "server": {
                      "uuid": "server-uuid",
                      "name": "localhost",
                      "settings": {
                        "sentinel_token": "should-not-leak-either"
                      }
                    }
                  }
                }
                """)
        );
        DeploymentProviderResourceHandleEntity handle = new DeploymentProviderResourceHandleEntity();
        handle.setId("dprh-123");
        handle.setProviderType(DeploymentProviderType.COOLIFY);
        handle.setProviderResourceUuid("app-uuid");
        handle.setTargetProfileId("dtp-coolify-staging");

        when(targetProfileRepository.findById("dtp-coolify-staging")).thenReturn(Optional.of(profile));
        when(targetProfileResolver.requireConnection(profile)).thenReturn(connection);
        when(coolifyApiClient.getApplication(connection, "app-uuid")).thenReturn(Optional.of(application));

        CoolifyDeploymentProvider provider = fixtureProvider(
            targetProfileRepository,
            resourceHandleRepository,
            sourceArtifactService,
            railwayProvisioningPlanService,
            targetProfileResolver,
            coolifyApiClient,
            objectMapper
        );

        var summary = provider.status(handle);

        assertThat(summary.status()).isEqualTo("RUNNING_HEALTHY");
        assertThat(summary.details().path("git_branch").asText()).isEqualTo("Platform-V8");
        assertThat(summary.details().path("destinationUuid").asText()).isEqualTo("destination-uuid");
        assertThat(summary.details().path("serverUuid").asText()).isEqualTo("server-uuid");
        assertThat(summary.details().toString())
            .doesNotContain("should-not-leak")
            .doesNotContain("manual_webhook_secret")
            .doesNotContain("sentinel_token");
    }

    private ManagedResourceOwnershipFixture creationReceipts(CoolifyDeploymentProvider provider,
            DeploymentProviderResourceHandleRepository handles, CoolifyApiClient client, CoolifyConnection connection,
            DeploymentTargetProfileEntity profile, List<CoolifyApplicationSummary> applications,
            List<CoolifyDatabaseSummary> databases) {
        return creationReceipts(provider, handles, client, connection, profile, connection.config().projectUuid(),
            connection.config().environmentUuid(), applications, databases);
    }

    private ManagedResourceOwnershipFixture creationReceipts(CoolifyDeploymentProvider provider,
            DeploymentProviderResourceHandleRepository handles, CoolifyApiClient client, CoolifyConnection connection,
            DeploymentTargetProfileEntity profile, String projectUuid, String environmentUuid,
            List<CoolifyApplicationSummary> applications, List<CoolifyDatabaseSummary> databases) {
        var receipts = new ManagedResourceOwnershipFixture();
        var deployments = mock(DeploymentRepository.class);
        when(deployments.findById("dep-123")).thenReturn(Optional.of(deployment()));
        var ownership = new CoolifyResourceOwnership(receipts.ownership, objectMapper, deployments, receipts.jdbc, receipts.transactions);
        ReflectionTestUtils.setField(provider, "resourceOwnership", ownership);
        var location = ownership.location(connection, projectUuid, environmentUuid);
        var scope = ownership.scope(deployment(), profile.getId());
        var liveApplications = new LinkedHashMap<String, CoolifyApplicationSummary>();
        var liveDatabases = new LinkedHashMap<String, CoolifyDatabaseSummary>();

        // Readbacks become visible only after the fake create, while the real journal records its intent.
        doAnswer(call -> {
            CoolifyCreateDockerImageApplicationRequest request = call.getArgument(1);
            assertPendingCreation(receipts, ownership, scope, location, request.name());
            assertThat(request.projectUuid()).isEqualTo(projectUuid);
            assertThat(request.environmentUuid()).isEqualTo(environmentUuid);
            var planned = applications.stream().filter(value -> request.name().equals(value.name())).findFirst().orElseThrow();
            liveApplications.put(planned.uuid(), placedApplication(planned, connection));
            return planned.uuid();
        }).when(client).createDockerImageApplication(eq(connection), any());
        doAnswer(call -> {
            CoolifyCreatePublicApplicationRequest request = call.getArgument(1);
            assertPendingCreation(receipts, ownership, scope, location, request.name());
            assertThat(request.projectUuid()).isEqualTo(projectUuid);
            assertThat(request.environmentUuid()).isEqualTo(environmentUuid);
            var planned = applications.stream().filter(value -> request.name().equals(value.name())).findFirst().orElseThrow();
            liveApplications.put(planned.uuid(), placedApplication(planned, connection));
            return planned.uuid();
        }).when(client).createPublicApplication(eq(connection), any());
        doAnswer(call -> {
            CoolifyCreatePostgresDatabaseRequest request = call.getArgument(1);
            assertPendingCreation(receipts, ownership, scope, location, request.name());
            assertThat(request.projectUuid()).isEqualTo(projectUuid);
            assertThat(request.environmentUuid()).isEqualTo(environmentUuid);
            var planned = databases.stream().filter(value -> request.name().equals(value.name())).findFirst().orElseThrow();
            liveDatabases.put(planned.uuid(), new CoolifyDatabaseSummary(planned.uuid(), planned.name(), planned.status(),
                planned.databaseType(), planned.postgresUser(), planned.postgresDatabase(),
                placedResource(planned.raw(), planned.uuid(), planned.name(), connection)));
            return planned.uuid();
        }).when(client).createPostgresDatabase(eq(connection), any());
        when(client.listApplications(connection)).thenAnswer(call -> List.copyOf(liveApplications.values()));
        when(client.listDatabases(connection)).thenAnswer(call -> List.copyOf(liveDatabases.values()));
        when(client.getApplication(eq(connection), anyString())).thenAnswer(call -> Optional.ofNullable(liveApplications.get(call.getArgument(1))));
        when(client.getDatabase(eq(connection), anyString())).thenAnswer(call -> Optional.ofNullable(liveDatabases.get(call.getArgument(1))));
        when(client.listProjects(connection)).thenAnswer(call -> {
            if (!projectUuid.equals(connection.config().projectUuid()) && liveApplications.isEmpty() && liveDatabases.isEmpty())
                return List.of();
            return List.of(new CoolifyProjectSummary(projectUuid, "synthetic-project", null,
                objectMapper.createObjectNode().put("id", 11).put("uuid", projectUuid)));
        });
        when(client.getEnvironment(connection, projectUuid, environmentUuid)).thenAnswer(call -> {
            var raw = objectMapper.createObjectNode().put("id", 22).put("uuid", environmentUuid).put("project_id", 11);
            var applicationInventory = raw.putArray("applications");
            liveApplications.values().forEach(value -> applicationInventory.add(value.raw()));
            var databaseInventory = raw.putArray("postgresqls");
            liveDatabases.values().forEach(value -> databaseInventory.add(value.raw()));
            return Optional.of(new CoolifyEnvironmentSummary(environmentUuid, profile.getEnvironmentName(), projectUuid, null, raw));
        });
        when(handles.save(any(DeploymentProviderResourceHandleEntity.class))).thenAnswer(call -> {
            DeploymentProviderResourceHandleEntity handle = call.getArgument(0);
            var metadata = objectMapper.readTree(handle.getMetadataJson());
            String name = metadata.path("RUNTIME_POSTGRES_DATABASE".equals(handle.getResourceKind())
                ? "databaseName" : "applicationName").asText();
            ownership.requireHandle(scope, location, handle.getResourceKind(), name, handle);
            return handle;
        });
        return receipts;
    }

    private void assertPendingCreation(ManagedResourceOwnershipFixture receipts, CoolifyResourceOwnership ownership,
            ManagedResourceOwnershipService.Scope scope, CoolifyResourceOwnership.Location location, String name) {
        var ids = receipts.jdbc.queryForList("SELECT id FROM platform_managed_resource_ownership WHERE resource_name=?",
            String.class, name);
        assertThat(ids).hasSize(1);
        var receipt = receipts.ownership.receipt(ids.getFirst());
        assertThat(receipt.state()).isEqualTo("CREATE_PENDING");
        assertThat(receipt.scope()).isEqualTo(scope);
        assertThat(receipt.provider()).isEqualTo("coolify");
        assertThat(receipt.parent()).isEqualTo(ownership.parent(location));
    }

    private CoolifyApplicationSummary placedApplication(CoolifyApplicationSummary planned, CoolifyConnection connection) {
        return new CoolifyApplicationSummary(planned.uuid(), planned.name(), planned.fqdn(), planned.status(),
            planned.imageRepository(), planned.imageTag(),
            placedResource(planned.raw(), planned.uuid(), planned.name(), connection));
    }

    private ObjectNode placedResource(JsonNode raw, String uuid, String name, CoolifyConnection connection) {
        ObjectNode observed = raw.deepCopy();
        observed.put("uuid", uuid).put("name", name).put("environment_id", 22);
        observed.putObject("destination").put("uuid", connection.config().destinationUuid())
            .putObject("server").put("uuid", connection.config().serverUuid());
        return observed;
    }

    private void assertCreatedReceipts(ManagedResourceOwnershipFixture receipts, int count) {
        assertThat(receipts.jdbc.queryForList("SELECT state FROM platform_managed_resource_ownership", String.class))
            .hasSize(count).containsOnly("OWNED");
    }

    private DeploymentEntity deployment() {
        DeploymentEntity deployment = new DeploymentEntity();
        deployment.setId("dep-123");
        deployment.setName("Demo");
        deployment.setEnvironmentName("staging");
        deployment.setTemplateId("template");
        deployment.setBehaviorType("CONVERSATIONAL");
        deployment.setStatus("VERSION_PUBLISHED");
        deployment.setCustomerId("customer");
        deployment.setTenantId("tenant");
        deployment.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        deployment.setUpdatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        return deployment;
    }

    private CoolifyConnection connection() {
        return new CoolifyConnection(
            "http://coolify.example",
            "mock-token",
            new CoolifyTargetProfileConfig(
                "http://coolify.example",
                "project",
                "staging",
                "env",
                "server",
                "destination",
                "runtime.example.test",
                "4.0.0",
                5,
                600,
                false,
                false,
                "8080",
                "/actuator/health",
                "8080"
            )
        );
    }

    private DeploymentProviderResourceHandleEntity providerHandle(String resourceKind, String resourceUuid) {
        DeploymentProviderResourceHandleEntity handle = new DeploymentProviderResourceHandleEntity();
        handle.setId("dprh-123");
        handle.setProviderType(DeploymentProviderType.COOLIFY);
        handle.setProviderResourceUuid(resourceUuid);
        handle.setTargetProfileId("dtp-coolify-staging");
        handle.setResourceKind(resourceKind);
        return handle;
    }

    private DeploymentVersionEntity version() {
        DeploymentVersionEntity version = new DeploymentVersionEntity();
        version.setId("ver-123");
        version.setDeploymentId("dep-123");
        version.setSourceDraftId("draft");
        version.setVersionLabel("v1");
        version.setStatus("PUBLISHED");
        version.setConfigHash("hash");
        version.setProviderConfigJson("{}");
        version.setSecurityConfigJson("{}");
        version.setEntityConfigJson("{}");
        version.setActionsConfigJson("{}");
        version.setRoutingConfigJson("{}");
        version.setPromptConfigJson("{}");
        version.setActionsArtifactYaml("");
        version.setEntityArtifactYaml("");
        version.setRoutingArtifactYaml("");
        version.setManifestJson("{}");
        version.setPublishedAt(Instant.parse("2026-05-01T00:00:00Z"));
        return version;
    }

    private CoolifyDeploymentProvider provider() {
        return provider(mock(CoolifyApiClient.class));
    }

    private CoolifyDeploymentProvider fixtureProvider(DeploymentTargetProfileRepository targets,
        DeploymentProviderResourceHandleRepository handles, DeploymentSourceArtifactService artifacts,
        RailwayProvisioningPlanService plans, CoolifyTargetProfileResolver resolver,
        CoolifyApiClient api, ObjectMapper mapper) {
        return fixtureProvider(targets, handles, artifacts, plans, null, null, resolver, api, null, null, null, mapper);
    }

    private CoolifyDeploymentProvider fixtureProvider(DeploymentTargetProfileRepository targets,
        DeploymentProviderResourceHandleRepository handles, DeploymentSourceArtifactService artifacts,
        RailwayProvisioningPlanService plans, CoolifyTargetProfileResolver resolver,
        CoolifyApiClient api, PlatformSecretService secrets, ObjectMapper mapper) {
        return fixtureProvider(targets, handles, artifacts, plans, null, null, resolver, api, secrets, null, null, mapper);
    }

    private CoolifyDeploymentProvider fixtureProvider(DeploymentTargetProfileRepository targets,
        DeploymentProviderResourceHandleRepository handles, DeploymentSourceArtifactService artifacts,
        RailwayProvisioningPlanService plans, CoolifyTargetProfileResolver resolver,
        CoolifyApiClient api, PlatformSecretService secrets, PlatformCustomerRepository customers, ObjectMapper mapper) {
        return fixtureProvider(targets, handles, artifacts, plans, null, null, resolver, api, secrets, customers, null, mapper);
    }

    private CoolifyDeploymentProvider fixtureProvider(DeploymentTargetProfileRepository targets,
        DeploymentProviderResourceHandleRepository handles, DeploymentSourceArtifactService artifacts,
        RailwayProvisioningPlanService plans, DeploymentManagedVectorProvisioningService vectorProvisioning,
        DeploymentManagedVectorResourceService vectorResources, CoolifyTargetProfileResolver resolver,
        CoolifyApiClient api, PlatformSecretService secrets, PlatformCustomerRepository customers,
        DeploymentExecutionSecretService executionSecrets, ObjectMapper mapper) {
        if (secrets != null) {
            when(secrets.resolveSecretForDeployment(anyString(), anyString(), nullable(String.class)))
                .thenAnswer(call -> secrets.resolveSecret(call.getArgument(0)));
        }
        var provider = new CoolifyDeploymentProvider(targets, handles, artifacts, plans, vectorProvisioning, vectorResources,
            resolver, api, secrets, customers, executionSecrets, mapper);
        ReflectionTestUtils.setField(provider, "releaseArtifacts", new ReleaseArtifactResolver(artifacts));
        return provider;
    }

    private CoolifyDeploymentProvider provider(CoolifyApiClient coolifyApiClient) {
        return fixtureProvider(
            mock(DeploymentTargetProfileRepository.class),
            mock(DeploymentProviderResourceHandleRepository.class),
            mock(DeploymentSourceArtifactService.class),
            mock(RailwayProvisioningPlanService.class),
            mock(CoolifyTargetProfileResolver.class),
            coolifyApiClient,
            objectMapper
        );
    }

    private CoolifyApplicationSummary application(String uuid, String status) {
        return new CoolifyApplicationSummary(
            uuid,
            "runtime-dep-123",
            "https://runtime.example",
            status,
            null,
            null,
            objectMapper.createObjectNode()
        );
    }

    private RailwayServicePlanSummary runtimePlan(String vectorStrategy) {
        return new RailwayServicePlanSummary(
            "runtime",
            "/",
            "/Dockerfile",
            null,
            List.of(new RailwayEnvVarSummary("AI_VECTOR_DB_TYPE", vectorStrategy))
        );
    }

    private String externalHttpDatasetWithExpectedWebhook() {
        return """
            {
              "datasets": [{
                "datasetId": "inventory",
                "ingestionMode": "EXTERNAL_SYNC_HTTP",
                "syncConnector": {
                  "webhook": {
                    "sourceId": "inventory-events",
                    "registrationExpected": true
                  }
                }
              }]
            }
            """;
    }

    private DeploymentReleaseEntity release() {
        DeploymentReleaseEntity release = new DeploymentReleaseEntity();
        release.setId("rel-123");
        release.setDeploymentId("dep-123");
        release.setDeploymentVersionId("ver-123");
        release.setTargetProfileId("dtp-coolify-staging");
        release.setProviderType(DeploymentProviderType.COOLIFY);
        release.setProvisioningTarget("COOLIFY");
        release.setSourceArtifactId("dsa-123");
        return release;
    }

    private DeploymentTargetProfileEntity profile() {
        DeploymentTargetProfileEntity profile = new DeploymentTargetProfileEntity();
        profile.setId("dtp-coolify-staging");
        profile.setName("Coolify staging");
        profile.setProviderType(DeploymentProviderType.COOLIFY);
        profile.setEnvironmentName("staging");
        profile.setActive(true);
        profile.setSourceStrategy("IMAGE_SOURCE");
        profile.setProviderConfigJson("{}");
        profile.setNetworkPolicyJson("{}");
        profile.setResourceDefaultsJson("{}");
        profile.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        profile.setUpdatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        return profile;
    }

    private DeploymentSourceArtifactEntity artifact() {
        DeploymentSourceArtifactEntity artifact = new DeploymentSourceArtifactEntity();
        artifact.setId("dsa-123");
        artifact.setServiceName("ai-fabric-runtime");
        artifact.setArtifactType("DOCKER_IMAGE");
        artifact.setImageRepository("ghcr.io/example/runtime");
        artifact.setImageTag("sha");
        artifact.setCreatedAt(Instant.parse("2026-05-01T00:00:00Z"));
        return artifact;
    }

    private RailwayProvisioningPlanSummary railwayPlan() {
        return railwayPlanWithRuntimeEnv(List.of(
            new RailwayEnvVarSummary("AI_CONFIG_DEFAULT_FILE", "https://artifacts.example/entities.yaml")
        ));
    }

    private RailwayProvisioningPlanSummary railwayPlanWithRuntimeEnv(List<RailwayEnvVarSummary> runtimeEnv) {
        RailwayServicePlanSummary runtime = new RailwayServicePlanSummary(
            "runtime-dep-123",
            null,
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "https://runtime-dep-123.placeholder.local",
            runtimeEnv
        );
        return new RailwayProvisioningPlanSummary(
            "dep-123",
            "Demo",
            "staging",
            "template",
            "ver-123",
            "v1",
            "hash",
            "api",
            "demo-staging",
            "mahmoudashraf/AI-Fabric-Framework",
            "Platform-V8",
            null,
            "REMOTE_CONFIG_BUNDLES",
            new RailwayArtifactUrlsSummary(
                "https://artifacts.example/actions.yaml",
                "https://artifacts.example/entities.yaml",
                "https://artifacts.example/routing.yaml",
                "https://artifacts.example/prompts.yaml",
                "https://artifacts.example/manifest.json"
            ),
            new RailwayProvisioningServicesSummary(runtime, null),
            List.of()
        );
    }

    private RailwayProvisioningPlanSummary railwayPlanWithConnectorAndSecrets() {
        RailwayServicePlanSummary runtime = new RailwayServicePlanSummary(
            "runtime-dep-123",
            null,
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "https://runtime-dep-123.placeholder.local",
            List.of(
                new RailwayEnvVarSummary("AI_CONFIG_DEFAULT_FILE", "https://artifacts.example/entities.yaml"),
                new RailwayEnvVarSummary("ACTIONS_CONNECTOR_BASE_URL", "https://connector-dep-123.placeholder.local"),
                new RailwayEnvVarSummary(
                    "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY",
                    "${secret:AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY}"
                )
            )
        );
        RailwayServicePlanSummary connector = new RailwayServicePlanSummary(
            "rest-connector-dep-123",
            null,
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile",
            "https://connector-dep-123.placeholder.local",
            List.of(
                new RailwayEnvVarSummary("REST_CONNECTOR_ROUTING_CONFIG_LOCATION", "https://artifacts.example/routing.yaml"),
                new RailwayEnvVarSummary("AI_FABRIC_RUNTIME_INTERNAL_BASE_URL", "https://runtime-dep-123.placeholder.local"),
                new RailwayEnvVarSummary("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", "https://runtime-dep-123.placeholder.local"),
                new RailwayEnvVarSummary(
                    "REST_CONNECTOR_RUNTIME_PROXY_API_KEY",
                    "${secret:AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY}"
                )
            )
        );
        return new RailwayProvisioningPlanSummary(
            "dep-123",
            "Demo",
            "staging",
            "template",
            "ver-123",
            "v1",
            "hash",
            "api",
            "demo-staging",
            "mahmoudashraf/AI-Fabric-Framework",
            "Platform-V8",
            null,
            "REMOTE_CONFIG_BUNDLES",
            new RailwayArtifactUrlsSummary(
                "https://artifacts.example/actions.yaml",
                "https://artifacts.example/entities.yaml",
                "https://artifacts.example/routing.yaml",
                "https://artifacts.example/prompts.yaml",
                "https://artifacts.example/manifest.json"
            ),
            new RailwayProvisioningServicesSummary(runtime, connector),
            List.of()
        );
    }

    private RailwayProvisioningPlanSummary railwayPlanWithHandoverPersistence() {
        RailwayServicePlanSummary runtime = new RailwayServicePlanSummary(
            "runtime-dep-123",
            null,
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "https://runtime-dep-123.placeholder.local",
            List.of(new RailwayEnvVarSummary(
                "AI_FABRIC_CONNECTOR_PUBLIC_BASE_URL",
                "https://connector-dep-123.placeholder.local"
            ))
        );
        RailwayServicePlanSummary connector = new RailwayServicePlanSummary(
            "rest-connector-dep-123",
            null,
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile",
            "https://connector-dep-123.placeholder.local",
            List.of(
                new RailwayEnvVarSummary(
                    "AI_FABRIC_RUNTIME_INTERNAL_BASE_URL",
                    "https://runtime-dep-123.placeholder.local"
                ),
                new RailwayEnvVarSummary("REST_CONNECTOR_PERSISTENCE_ENABLED", "true"),
                new RailwayEnvVarSummary("REST_CONNECTOR_PERSISTENCE_SCHEMA", "integration_connector"),
                new RailwayEnvVarSummary("REST_CONNECTOR_DATABASE_ROLE", "integration_dep_123"),
                new RailwayEnvVarSummary("REST_CONNECTOR_JDBC_USERNAME", "integration_dep_123"),
                new RailwayEnvVarSummary(
                    "REST_CONNECTOR_JDBC_PASSWORD",
                    "${secret:" + DeploymentExecutionSecretService.integrationConnectorDatabasePasswordName("dep-123") + "}"
                )
            )
        );
        return new RailwayProvisioningPlanSummary(
            "dep-123",
            "Demo",
            "staging",
            "template",
            "ver-123",
            "v1",
            "hash",
            "api",
            "demo-staging",
            "mahmoudashraf/AI-Fabric-Framework",
            "Platform-V8",
            null,
            "REMOTE_CONFIG_BUNDLES",
            new RailwayArtifactUrlsSummary(
                "https://artifacts.example/actions.yaml",
                "https://artifacts.example/entities.yaml",
                "https://artifacts.example/routing.yaml",
                "https://artifacts.example/prompts.yaml",
                "https://artifacts.example/manifest.json"
            ),
            new RailwayProvisioningServicesSummary(runtime, connector),
            List.of()
        );
    }

    private RailwayProvisioningPlanSummary railwayPlanWithConnectorRunnerAndSecrets() {
        RailwayServicePlanSummary runtime = new RailwayServicePlanSummary(
            "runtime-dep-123",
            null,
            "ai-infrastructure-module/ai-fabric-runtime/deploy/railway/Dockerfile",
            "https://runtime-dep-123.placeholder.local",
            List.of(
                new RailwayEnvVarSummary("AI_CONFIG_DEFAULT_FILE", "https://artifacts.example/entities.yaml"),
                new RailwayEnvVarSummary("ACTIONS_CONNECTOR_BASE_URL", "https://connector-dep-123.placeholder.local"),
                new RailwayEnvVarSummary(
                    "AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY",
                    "${secret:AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY}"
                )
            )
        );
        RailwayServicePlanSummary connector = new RailwayServicePlanSummary(
            "rest-connector-dep-123",
            null,
            "ai-infrastructure-module/ai-infrastructure-generic-rest-connector/deploy/railway/Dockerfile",
            "https://connector-dep-123.placeholder.local",
            List.of(
                new RailwayEnvVarSummary("REST_CONNECTOR_ROUTING_CONFIG_LOCATION", "https://artifacts.example/routing.yaml"),
                new RailwayEnvVarSummary("REST_CONNECTOR_RUNTIME_PROXY_BASE_URL", "https://runtime-dep-123.placeholder.local"),
                new RailwayEnvVarSummary(
                    "REST_CONNECTOR_RUNTIME_PROXY_API_KEY",
                    "${secret:AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY}"
                )
            )
        );
        RailwayServicePlanSummary runner = new RailwayServicePlanSummary(
            "vectorization-runner-dep-123",
            null,
            "ai-fabric-product/ai-fabric-vectorization-runner/deploy/railway/Dockerfile",
            null,
            List.of(
                new RailwayEnvVarSummary("AI_FABRIC_VECTORIZATION_RUNNER_PLATFORM_BASE_URL", "https://platform.example"),
                new RailwayEnvVarSummary(
                    "AI_FABRIC_VECTORIZATION_RUNNER_REGISTRATION_TOKEN",
                    "${secret:MANAGED_VECTORIZATION_RUNNER_TOKEN_DEP_DEP_123}"
                ),
                new RailwayEnvVarSummary("AI_FABRIC_VECTORIZATION_RUNNER_RUNNER_INSTANCE_ID", "vectorization-runner-dep-123"),
                new RailwayEnvVarSummary("AI_FABRIC_VECTORIZATION_RUNNER_DEPLOYMENT_ID", "dep-123")
            )
        );
        return new RailwayProvisioningPlanSummary(
            "dep-123",
            "Demo",
            "staging",
            "template",
            "ver-123",
            "v1",
            "hash",
            "api",
            "demo-staging",
            "mahmoudashraf/AI-Fabric-Framework",
            "Platform-V8",
            null,
            "REMOTE_CONFIG_BUNDLES",
            new RailwayArtifactUrlsSummary(
                "https://artifacts.example/actions.yaml",
                "https://artifacts.example/entities.yaml",
                "https://artifacts.example/routing.yaml",
                "https://artifacts.example/prompts.yaml",
                "https://artifacts.example/manifest.json"
            ),
            new RailwayProvisioningServicesSummary(runtime, connector, runner),
            List.of()
        );
    }

    private Map<String, CoolifyEnvVar> envByKey(List<CoolifyEnvVar> env) {
        return env.stream()
            .filter(item -> !item.preview())
            .collect(Collectors.toMap(CoolifyEnvVar::key, item -> item));
    }

    private void stubFinishedDeployments(CoolifyApiClient coolifyApiClient, CoolifyConnection connection) {
        when(coolifyApiClient.getDeployment(eq(connection), anyString()))
            .thenAnswer(invocation -> Optional.of(finishedDeployment(invocation.getArgument(1))));
    }

    private CoolifyDeploymentSummary finishedDeployment(String deploymentUuid) {
        return new CoolifyDeploymentSummary(
            deploymentUuid,
            "runtime-dep-123",
            "app-uuid",
            "finished",
            "HEAD",
            "test deploy",
            "2026-05-05T00:00:00Z",
            "2026-05-05T00:00:01Z",
            "2026-05-05T00:00:01Z",
            objectMapper.createObjectNode()
        );
    }
}
