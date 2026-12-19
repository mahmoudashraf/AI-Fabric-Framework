package com.ai.fabric.platform.backend.aiworkspace.service;

import com.ai.fabric.platform.backend.config.InstallationProperties;
import com.ai.fabric.platform.backend.config.PlatformAIWorkspaceProperties;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SelfHostedEngageIngressTest {
    private final InstallationProperties installation = new InstallationProperties(InstallationProperties.Mode.SELF_HOSTED);
    private final PlatformAIWorkspaceProperties workspace = new PlatformAIWorkspaceProperties(null, false, 0, null, null, null,
        "apps.company.test", "https://apps.company.test");
    private final SelfHostedEngageIngress ingress = new SelfHostedEngageIngress(installation, workspace);

    @Test
    void onlyInstallerOwnedSingleLabelAndExactAddressAreAllowed() throws Exception {
        installation.setEngageIngressAddress("10.20.30.40");
        assertThat(ingress.owns("team.apps.company.test")).isTrue();
        assertThat(ingress.accepts("team.apps.company.test", InetAddress.getByName("10.20.30.40"))).isTrue();
        for (String host : new String[]{"apps.company.test", "nested.team.apps.company.test", "attacker.test", "team.apps.company.test.attacker.test"}) {
            assertThat(ingress.owns(host)).isFalse();
        }
        for (String ip : new String[]{"10.20.30.41", "127.0.0.1", "169.254.169.254", "1.1.1.1"}) {
            assertThat(ingress.accepts("team.apps.company.test", InetAddress.getByName(ip))).isFalse();
        }
    }

    @Test
    void saasMissingConfigurationAndMetadataEndpointsAreNeverAllowed() throws Exception {
        assertThat(ingress.owns("team.apps.company.test")).isFalse();
        installation.setEngageIngressAddress("10.20.30.40");
        installation.setMode(InstallationProperties.Mode.SAAS);
        assertThat(ingress.owns("team.apps.company.test")).isFalse();
        installation.setMode(InstallationProperties.Mode.SELF_HOSTED);
        for (String ip : new String[]{"0.0.0.0", "127.0.0.1", "169.254.169.254", "metadata.internal", "dead.beef"}) {
            installation.setEngageIngressAddress(ip);
            assertThat(ingress.accepts("team.apps.company.test", InetAddress.getByName("10.20.30.40"))).isFalse();
        }
    }

    @Test
    void declaredWildcardIsNotAppliedUntilActualHealthyTlsProbeSucceeds() {
        var scope = mock(SelfHostedEngageIngress.class);
        var verifier = mock(AIWorkspaceDomainVerifier.class);
        var routes = new AIWorkspaceDomainRouteService(null, null, null, null, null, workspace, null, scope, verifier);
        when(scope.owns("team.apps.company.test")).thenReturn(true);
        when(verifier.verifyRoute("team.apps.company.test"))
            .thenReturn(new AIWorkspaceDomainVerifier.Verification(false, "TLS failed"))
            .thenReturn(new AIWorkspaceDomainVerifier.Verification(true, null));
        assertThat(routes.isApplied("team.apps.company.test")).isFalse();
        assertThat(routes.isApplied("team.apps.company.test")).isTrue();
    }
}
