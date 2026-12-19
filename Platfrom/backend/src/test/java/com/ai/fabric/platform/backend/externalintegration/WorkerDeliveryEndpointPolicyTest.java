package com.ai.fabric.platform.backend.externalintegration;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkerDeliveryEndpointPolicyTest {
    private static final String HOST = "delivery.example.org";

    @Test
    void workerChecksEveryAnswerAndEnforcesTheRuntimeBound() throws Exception {
        var addresses = new InetAddress[9];
        Arrays.fill(addresses, InetAddress.getByName("1.1.1.1"));
        var policy = new ExternalIntegrationEndpointPolicy(name -> addresses);
        policy.requirePublicDns(Set.of(HOST));
        assertThatThrownBy(() -> policy.requireWorkerDeliveryDns(HOST))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ENDPOINT_DNS_UNPROVEN");

        var eight = Arrays.copyOf(addresses, 8);
        var worker = new ExternalIntegrationEndpointPolicy(name -> eight);
        worker.requireWorkerDeliveryDns(HOST);
        for (String ip : new String[]{"127.0.0.1", "192.88.99.1", "168.63.129.16", "2002::1", "2001::1"}) {
            eight[7] = InetAddress.getByName(ip);
            assertThatThrownBy(() -> worker.requireWorkerDeliveryDns(HOST))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("ENDPOINT_ADDRESS_FORBIDDEN");
        }
    }
}
