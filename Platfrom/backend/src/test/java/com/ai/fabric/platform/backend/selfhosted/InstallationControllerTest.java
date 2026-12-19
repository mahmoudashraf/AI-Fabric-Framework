package com.ai.fabric.platform.backend.selfhosted;

import com.ai.fabric.platform.backend.config.PlatformAIWorkspaceProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InstallationControllerTest {
    @Test void localConfigurationUsesTheConfiguredStandaloneDomainWithoutChangingIdentityPolicy() {
        var identities = mock(SelfHostedIdentityService.class);
        when(identities.summary()).thenReturn(new SelfHostedIdentityService.InstallationSummary("SELF_HOSTED", "LOCAL", false));
        var workspaces = new PlatformAIWorkspaceProperties(null, false, 0, null, null, null, "Apps.Company.Test", null);
        var response = new InstallationController(identities, workspaces).summary();
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody()).isEqualTo(new InstallationController.InstallationConfiguration("SELF_HOSTED", "LOCAL", false,
            new InstallationController.EngageConfiguration("apps.company.test")));
    }

    @Test void hostedIdentityAndSetupFieldsRemainUnchanged() {
        var identities = mock(SelfHostedIdentityService.class);
        when(identities.summary()).thenReturn(new SelfHostedIdentityService.InstallationSummary("SAAS", "SUPABASE", false));
        var workspaces = new PlatformAIWorkspaceProperties(null, false, 0, null, null, null, "apps.hosted.test", null);
        var response = new InstallationController(identities, workspaces).summary();
        assertThat(response.getBody()).isEqualTo(new InstallationController.InstallationConfiguration("SAAS", "SUPABASE", false,
            new InstallationController.EngageConfiguration("apps.hosted.test")));
    }
}
