package com.ai.fabric.platform.backend.deployment.service;

import com.ai.fabric.platform.backend.deployment.authority.RuntimeAuthorityBinding;
import com.ai.fabric.platform.backend.deployment.customerhosted.CustomerHostedBundlePackager;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentReleaseEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentSourceArtifactEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentVersionEntity;
import com.ai.fabric.platform.backend.deployment.model.RailwayEnvVarSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningPlanSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayProvisioningServicesSummary;
import com.ai.fabric.platform.backend.deployment.model.RailwayServicePlanSummary;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConnectorPlacementTest {
    private final ObjectMapper mapper = new ObjectMapper();

    static void qualify(DeploymentSourceArtifactEntity image, DeploymentVersionEntity version) throws Exception {
        var mapper = new ObjectMapper();
        var manifest = new DeploymentSourceCapabilityManifestService(mapper).normalize(mapper.readTree("""
            {"schemaVersion":"loomai-runtime-capabilities-v1","aiFabricVersion":"0.8.74",
             "supportedBehaviorTypes":["CONVERSATIONAL"],"supportedActivationSources":["USER_QUERY"],
             "supportedChannelBindings":["CHAT"],"supportedExecutionExtensions":[],
             "capabilities":["embedded-connector-v1"],"endpointClasses":[],"migrationIds":[],"verificationPackIds":[]}
            """));
        version.setAiFabricFrameworkVersion("0.8.74");
        image.setArtifactRole("RUNTIME"); image.setArtifactType("DOCKER_IMAGE"); image.setPromotedAt(Instant.now());
        image.setGitCommitSha("c".repeat(40)); image.setBuildRunId("test"); image.setPromotionChannel("staging");
        image.setImageDigest("sha256:" + "d".repeat(64));
        image.setCapabilityManifestJson(manifest.manifest().toString());
        image.setCapabilityManifestHash(manifest.hash());
    }

    @Test
    void rejectsUnknownPlacementIneligibleTargetsUnauthenticatedPlansAndImageDrift() throws Exception {
        var config = mapper.createObjectNode();
        assertThat(ConnectorPlacement.from(config)).isEqualTo(ConnectorPlacement.SEPARATE);
        assertThatThrownBy(() -> ConnectorPlacement.from(config.put("connectorPlacement", "OTHER")))
            .hasMessageContaining("INVALID_CONNECTOR_PLACEMENT");
        var mode = ConnectorPlacement.EMBEDDED;
        assertThatThrownBy(() -> mode.requireTarget(config, "candidate")).hasMessageContaining("APPROVED_TARGET");
        mode.requireTarget(config.put("allowEmbeddedConnector", true), "candidate");
        var image = new DeploymentSourceArtifactEntity();
        var version = new DeploymentVersionEntity();
        qualify(image, version);
        assertThatThrownBy(() -> mode.requireCompatible(version, image, config.put("connectorApiKeyEnabled", false), mapper))
            .hasMessageContaining("INVOCATION_KEY");
        image.setCapabilityManifestHash("changed");
        assertThatThrownBy(() -> mode.requireCompatible(version, image, null, mapper)).hasMessageContaining("MANIFEST_MISMATCH");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void customerComposeHasExactlyOneActionHostAndPreservesSecretReferences(boolean embedded) throws Exception {
        var deployment = new DeploymentEntity(); deployment.setId("demo");
        var version = new DeploymentVersionEntity(); version.setId("v1"); version.setManifestJson("{}");
        version.setProviderConfigJson(embedded ? "{\"connectorPlacement\":\"EMBEDDED\"}" : "{}");
        version.setActionsArtifactYaml("actions: {}"); version.setRoutingArtifactYaml("actions: {}");
        version.setEntityArtifactYaml("entities: {}"); version.setPromptConfigJson("{}");
        version.setKnowledgeSourceConfigJson("{}"); version.setShellConfigJson("{}"); version.setMarketplaceDatasetConfigJson("{}");
        var release = new DeploymentReleaseEntity(); release.setId("r1"); release.setTargetProfileId("self");
        release.setProvisioningDetailsJson("{\"runtimeBaseUrl\":\"https://customer.example\"}");
        var image = new DeploymentSourceArtifactEntity(); image.setId("artifact"); image.setImageRepository("example/runtime");
        if (embedded) qualify(image, version);
        else image.setImageDigest("sha256:" + "a".repeat(64));
        var binding = new RuntimeAuthorityBinding("customer","tenant","demo","self","v1","hash",1,
            "issuer","aud","public","public-aud",false,false,List.of(), Map.of());
        var authority = new RuntimeAuthorityBinding.EnvironmentPlan(Map.of(),
            Map.of("APP_ADMIN_API_KEY", "${secret:GENERATED_ADMIN}"));
        var plans = mock(RailwayProvisioningPlanService.class);
        var plan = mock(RailwayProvisioningPlanSummary.class);
        when(plans.buildCustomerHostedPlan(deployment, version)).thenReturn(plan);
        String service = "http://connector:8082";
        when(plan.services()).thenReturn(new RailwayProvisioningServicesSummary(
            new RailwayServicePlanSummary("runtime", null, null, null, List.of(
                new RailwayEnvVarSummary("ACTIONS_CONNECTOR_BASE_URL", service), new RailwayEnvVarSummary("AUTHZ_BASE_URL", service))),
            new RailwayServicePlanSummary("connector", null, null, null, List.of(
                new RailwayEnvVarSummary("CONNECTOR_API_KEY", "${secret:CONNECTOR_API_KEY}")))));
        var bundle = new CustomerHostedBundlePackager(plans, mapper)
            .materialize(deployment, version, release, image, binding, authority);
        var compose = new YAMLMapper().readTree(bundle.files().get("compose.yaml"));
        var services = compose.path("services");
        assertThat(services.has("connector")).isEqualTo(!embedded);
        assertThat(compose.path("volumes").has("connector-data")).isEqualTo(!embedded);
        var runtime = services.path("runtime").path("environment");
        String target = embedded ? ConnectorPlacement.ORIGIN : service;
        assertThat(runtime.path("ACTIONS_CONNECTOR_BASE_URL").asText()).isEqualTo(target);
        assertThat(runtime.path("AUTHZ_BASE_URL").asText()).isEqualTo(target);
        assertThat(runtime.has(ConnectorPlacement.SELECTOR)).isEqualTo(embedded);
        assertThat(runtime.has("APP_ADMIN_API_KEY")).isFalse();
        var connector = embedded ? runtime : services.path("connector").path("environment");
        String prefix = embedded ? ConnectorPlacement.PREFIX : "";
        assertThat(connector.path(prefix + "APP_ADMIN_API_KEY").asText()).contains("runtime-credentials.env");
        assertThat(connector.path(prefix + "REST_CONNECTOR_JDBC_USERNAME").asText()).isEqualTo("brain_connector");
        assertThat(bundle.requiredLocalSecrets()).contains("CONNECTOR_DATABASE_PASSWORD", "CONNECTOR_API_KEY")
            .doesNotContain("APP_ADMIN_API_KEY");
    }
}
