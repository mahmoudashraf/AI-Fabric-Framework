package com.ai.fabric.platform.backend.deployment.customerhosted;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CustomerHostedBrainControllerTest {
    @Test void bundleAndExplicitCredentialDownloadsAreSeparateNoStoreAttachments() throws Exception {
        var service=mock(CustomerHostedBrainService.class);
        var mvc=MockMvcBuilders.standaloneSetup(new CustomerHostedBrainController(service)).build();
        when(service.bundle("brain","target")).thenReturn(new byte[]{80,75});
        when(service.credentials("brain","target",new CustomerHostedContracts.Confirmation(true))).thenReturn("TARGET_AUTHORITY='target-only-value'\n");
        mvc.perform(get("/api/deployments/brain/customer-hosted/targets/target/bundle"))
            .andExpect(status().isOk()).andExpect(content().contentType("application/zip"))
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(header().string("Content-Disposition","attachment; filename=smart-brain-compose.zip"));
        mvc.perform(post("/api/deployments/brain/customer-hosted/targets/target/credentials").contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":true}"))
            .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(header().string("Content-Disposition","attachment; filename=runtime-credentials.env"));
        mvc.perform(post("/api/deployments/brain/customer-hosted/targets/target/credentials").contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":false}"))
            .andExpect(status().isBadRequest());
        verify(service,times(1)).credentials(anyString(),anyString(),any());
    }
}
