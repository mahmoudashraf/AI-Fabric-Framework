package com.ai.fabric.platform.backend.externalintegration;

import com.ai.fabric.platform.backend.customerselfservice.service.CustomerOfferCodec;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentEntity;
import com.ai.fabric.platform.backend.deployment.entity.DeploymentTargetProfileEntity;
import com.ai.fabric.platform.backend.deployment.model.DeploymentProviderType;
import com.ai.fabric.platform.backend.deployment.service.ConnectorPlacement;
import com.ai.fabric.platform.backend.deployment.service.DeploymentTargetProfileIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.ai.fabric.platform.backend.externalintegration.ExternalIntegrationContracts.*;
import static org.assertj.core.api.Assertions.*;

class ReviewedStagingTransferTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final CustomerOfferCodec codec = new CustomerOfferCodec(mapper);
    private final DeploymentEntity brain = new DeploymentEntity();
    private final DeploymentTargetProfileEntity target = new DeploymentTargetProfileEntity();
    private final Profile original = new Profile(PROFILE_SCHEMA, "checks", "reads", "plugin", "v1", "a".repeat(64),
        Set.of("old"), Set.of("url"), Set.of("key"), Set.of("url"), Set.of(), Set.of("old.example.com"));
    private final Scope scope = new Scope("offer","owner","tenant","brain","version","new","reads","checks");
    private final Map<String,String> account = Map.of("domain","owner");
    private final String base = "https://new.example.com";
    private final String encoded;
    private final ReviewedStagingTransfer transfer;

    ReviewedStagingTransferTest() throws Exception {
        brain.setId("brain"); brain.setCustomerId("owner"); brain.setTenantId("tenant"); brain.setEnvironmentName("staging");
        target.setId("new"); target.setActive(true); target.setEnvironmentName("staging");
        target.setProviderType(DeploymentProviderType.COOLIFY); target.setSourceStrategy("IMAGE_SOURCE");
        target.setProviderConfigJson("{}");
        target.setNetworkPolicyJson("{}");
        target.setResourceDefaultsJson("{}");
        var slot = new ReviewedStagingTransfer.Slot(codec.hash(original), Map.of("url","/api/status"),account);
        var review = new ReviewedStagingTransfer.Review("review","brain","owner","tenant","offer","old","old.example.com",
            "new",DeploymentTargetProfileIdentity.fingerprint(mapper,target),"new.example.com",Map.of("reads",slot));
        encoded = Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(review));
        transfer = new ReviewedStagingTransfer(encoded,base,mapper,codec,new ExternalIntegrationEndpointPolicy());
    }

    private List<Profile> project() { return transfer.destination(brain,target,"offer",List.of(original)); }

    @Test void onlyAnExplicitlyPinnedPrivateDeskReleaseCanUseTheReviewedCallbackOrigin() {
        assertThat(transfer.privateDeskOrigin(brain, target, "version", true, false)).isNull();
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "deskVersion", "version");
        assertThat(transfer.privateDeskOrigin(brain, target, "version", true, false)).isEqualTo(base);
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain, target, "other", true, false))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain, target, "version", false, false))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain, target, "version", true, true))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        target.setId("old");
        assertThat(transfer.privateDeskOrigin(brain, target, "version", false, true)).isNull();
        target.setId("new");
        brain.setTenantId("other");
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain, target, "version", true, false))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        brain.setTenantId("tenant");
        target.setEnvironmentName("production");
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain, target, "version", true, false))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
    }

    @Test void embeddedOriginRequiresAnExplicitMatchingReviewAndOnePrivateRuntime() {
        String runtime = "http://loomai-runtime-brain:8097";
        brain.setConnectorBaseUrl(runtime);
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "deskVersion", "version");
        assertThatThrownBy(() -> transfer.ticketOrigin(brain,target,"version",runtime))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain,target,"version",true,false,ConnectorPlacement.EMBEDDED))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "deskPlacement", ConnectorPlacement.EMBEDDED);
        assertThat(transfer.ticketOrigin(brain,target,"version",runtime)).isEqualTo(base);
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain,target,"version",true,true,ConnectorPlacement.EMBEDDED))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.privateDeskOrigin(brain,target,"version",true,false))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        brain.setConnectorBaseUrl("http://loomai-connector-brain:8082");
        assertThatThrownBy(() -> transfer.ticketOrigin(brain,target,"version",runtime))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
    }

    @Test void ticketOriginIsPinnedToBothPrivateServicesAndTheReviewedVersion() {
        String address = "http://loomai-runtime-brain:8097";
        assertThat(transfer.ticketOrigin(brain,target,"version",address)).isEqualTo(address);
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "deskVersion", "version");
        assertThatThrownBy(() -> transfer.ticketOrigin(brain,target,"version",address))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        brain.setConnectorBaseUrl("http://loomai-connector-brain:8082");
        assertThat(transfer.ticketOrigin(brain,target,"version",address)).isEqualTo(base);
        assertThatThrownBy(() -> transfer.ticketOrigin(brain,target,"version",address+"/other"))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.ticketOrigin(brain,target,"other",address))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
        target.setProviderConfigJson("{\"server\":\"changed\"}");
        assertThatThrownBy(() -> transfer.ticketOrigin(brain,target,"version",address))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
    }

    @Test void retiredDeskRequiresExplicitOptInAndExactStagingOwnership() {
        assertThat(transfer.chatOnly(brain, target)).isFalse();
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "chatOnly", true);
        assertThatThrownBy(() -> transfer.chatOnly(brain, target)).hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "deskVersion", "version");
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "supportRelease", "rel");
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "supportConsumer", "app");
        assertThat(transfer.chatOnly(brain, target)).isTrue();
        brain.setCustomerId("other");
        assertThatThrownBy(() -> transfer.chatOnly(brain, target)).hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
        brain.setCustomerId("owner");
        brain.setEnvironmentName("production");
        assertThatThrownBy(() -> transfer.chatOnly(brain, target)).hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
    }

    @Test void privateWorkspaceRequiresExactReleaseConsumerAndOriginalPrivateServices() {
        brain.setRuntimeBaseUrl("http://loomai-runtime-brain:8097");
        brain.setConnectorBaseUrl("http://loomai-connector-brain:8082");
        assertThat(transfer.workspaceOrigin(brain,target,"version","rel","app")).isEqualTo(brain.getRuntimeBaseUrl());
        assertThat(transfer.replacement("brain","owner","app","old","new")).isNull();
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "deskVersion", "version");
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "supportRelease", "rel");
        org.springframework.test.util.ReflectionTestUtils.setField(transfer, "supportConsumer", "app");
        assertThat(transfer.workspaceOrigin(brain,target,"version","rel","app"))
            .isEqualTo("https://support-runtime.staging.internal:8443");
        assertThat(transfer.replacement("brain","owner","app","old","new")).isEqualTo("rel");
        assertThatThrownBy(() -> transfer.replacement("brain","other","app","old","new"))
            .hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.replacement("brain","owner","app","different","new"))
            .hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.workspaceOrigin(brain,target,"version","rel","other"))
            .hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
        assertThatThrownBy(() -> transfer.workspaceOrigin(brain,target,"version","other","app"))
            .hasMessageContaining("STAGING_SUPPORT_ROUTE_CHANGED");
        brain.setEnvironmentName("production");
        assertThatThrownBy(() -> transfer.workspaceOrigin(brain,target,"version","rel","app"))
            .hasMessageContaining("STAGING_DESK_ROUTE_CHANGED");
    }

    @Test void refusesAnAdditionalRedirectOfTheTransferredEndpoints() {
        transfer.requireIndependent(null);
        transfer.requireIndependent(new ReviewedEndpointMigration("other","release","brain","owner","tenant","old",Map.of()));
        assertThatThrownBy(() -> transfer.requireIndependent(
            new ReviewedEndpointMigration("other","release","brain","owner","tenant","new",Map.of())))
            .hasMessageContaining("STAGING_TRANSFER_CONFLICTING_REVIEW");
    }

    @Test void onlyReviewedDestinationAndExactEndpoint() {
        var projected = project().getFirst();
        assertThat(projected.targetProfileIds()).containsExactly("new");
        assertThat(projected.allowedHosts()).containsExactly("new.example.com");
        assertThat(projected.secretFields()).isEqualTo(original.secretFields());
        assertThat(original.targetProfileIds()).containsExactly("old");
        transfer.requireSettings(scope,Map.of("url",base+"/api/status"),account);
        assertThatThrownBy(() -> transfer.requireSettings(scope,Map.of("url",base+"/api/admin"),account))
            .hasMessageContaining("STAGING_TRANSFER_ENDPOINT_CHANGED");
        assertThatThrownBy(() -> transfer.requireSettings(scope,Map.of("url",base+"/api/status"),Map.of("domain","other")))
            .hasMessageContaining("STAGING_TRANSFER_ENDPOINT_CHANGED");
        target.setId("old");
        assertThat(project()).containsExactly(original);
    }

    @Test void neverCarriesAuthorityAcrossOwnersOrWorkers() {
        brain.setCustomerId("other");
        assertThatThrownBy(this::project).hasMessageContaining("STAGING_TRANSFER_SCOPE_CHANGED");
        brain.setCustomerId("owner"); brain.setTenantId("another");
        assertThatThrownBy(this::project).hasMessageContaining("STAGING_TRANSFER_SCOPE_CHANGED");
        brain.setTenantId("tenant"); target.setEnvironmentName("production");
        assertThatThrownBy(this::project).hasMessageContaining("STAGING_TRANSFER_SCOPE_CHANGED");
        target.setEnvironmentName("staging"); target.setProviderConfigJson("{\"server\":\"elsewhere\"}");
        assertThatThrownBy(this::project).hasMessageContaining("STAGING_TRANSFER_SCOPE_CHANGED");
    }

    @Test void rejectsWrongOfferOrContractAndOtherBase() {
        assertThatThrownBy(() -> transfer.destination(brain,target,"different",List.of(original)))
            .hasMessageContaining("STAGING_TRANSFER_SCOPE_CHANGED");
        assertThatThrownBy(() -> transfer.destination(brain,target,"offer",List.of()))
            .hasMessageContaining("STAGING_TRANSFER_SCOPE_CHANGED");
        var changed = new Profile(PROFILE_SCHEMA,"checks","reads","plugin","v2","b".repeat(64),
            Set.of("old"),Set.of("url"),Set.of("key"),Set.of("url"),Set.of(),Set.of("old.example.com"));
        assertThatThrownBy(() -> transfer.destination(brain,target,"offer",List.of(changed)))
            .hasMessageContaining("STAGING_TRANSFER_CONTRACT_CHANGED");
        assertThatThrownBy(() -> new ReviewedStagingTransfer(encoded,"https://other.example.com",mapper,codec,
            new ExternalIntegrationEndpointPolicy())).hasMessageContaining("STAGING_TRANSFER_REVIEW_INVALID");
    }
}
