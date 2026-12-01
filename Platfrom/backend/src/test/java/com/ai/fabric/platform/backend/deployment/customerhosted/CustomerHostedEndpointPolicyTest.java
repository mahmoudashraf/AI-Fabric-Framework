package com.ai.fabric.platform.backend.deployment.customerhosted;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;

class CustomerHostedEndpointPolicyTest {
    @Test void documentProxyAllowsOnlyDeclaredPathsAndNeverFollowsRedirects() throws Exception {
        var env = new MockEnvironment(); env.setActiveProfiles("test");
        var mapper = new ObjectMapper();
        var transport = new CustomerHostedProbeTransport(new CustomerHostedEndpointPolicy(env, true), mapper);
        var requests = new AtomicInteger(); var redirects = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/documents/sources/source-1/index", exchange -> {
            requests.incrementAndGet();
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Idempotency-Key")).isEqualTo("index-once");
            assertThat(exchange.getRequestHeaders().getFirst("X-Target-Key")).isEqualTo("target-canary");
            byte[] body = "{\"source\":{\"status\":\"INDEXING\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, body.length); exchange.getResponseBody().write(body); exchange.close();
        });
        server.createContext("/api/documents/sources", exchange -> {
            exchange.getResponseHeaders().add("Location", "/secret-sink"); exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/secret-sink", exchange -> { redirects.incrementAndGet(); exchange.sendResponseHeaders(200, -1); exchange.close(); });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var response = transport.documents(base, "POST", "/api/documents/sources/source-1/index", Map.of("X-Target-Key", "target-canary"), mapper.createObjectNode(), "index-once");
            assertThat(response.statusCode()).isEqualTo(202); assertThat(requests.get()).isEqualTo(1);
            assertThat(transport.documents(base, "GET", "/api/documents/sources", Map.of(), null, null).statusCode()).isEqualTo(502);
            assertThat(redirects.get()).isZero();
            for (String path : List.of("/api/admin/overview", "/api/documents/../admin", "//foreign.example/path", "/api/documents/sources/source%2fother/index", "/api/documents/sources?url=https://foreign.example"))
                assertThatThrownBy(() -> transport.documents(base, "POST", path, Map.of(), null, null)).hasMessageContaining("PATH_INVALID");
            assertThatThrownBy(() -> transport.documents(base, "PUT", "/api/documents/sources", Map.of(), null, null)).hasMessageContaining("PATH_INVALID");
            assertThat(requests.get()).isEqualTo(1);
        } finally { server.stop(0); }
    }
    @Test void productionNeverAcceptsPrivateHttpOrLocalTestFlagAlone() {
        var environment = new MockEnvironment(); environment.setActiveProfiles("production");
        var policy = new CustomerHostedEndpointPolicy(environment, true);
        for (String value : List.of("http://127.0.0.1:8097", "http://localhost:8097", "https://127.0.0.1", "https://[::1]",
            "https://169.254.169.254", "https://runtime.local", "https://user:password@customer.example", "https://customer.example/path",
            "https://customer.example?token=secret", "https://customer.example#fragment", "https://customer.example:8443"))
            assertThatThrownBy(() -> policy.normalize(value)).hasMessageContaining("PUBLIC_HTTPS_ORIGIN_REQUIRED");
        assertThat(policy.normalize("https://brain.customer.example/").toString()).isEqualTo("https://brain.customer.example");
        environment.setActiveProfiles("local", "production");
        assertThatThrownBy(() -> new CustomerHostedEndpointPolicy(environment,true).normalize("http://127.0.0.1:8097")).isInstanceOf(RuntimeException.class);
    }
    @Test void onlyExplicitLocalProfileAndFlagPermitLoopbackNotDockerOrMetadataNetworks() {
        var env = new MockEnvironment(); env.setActiveProfiles("local");
        assertThatThrownBy(() -> new CustomerHostedEndpointPolicy(env,false).normalize("http://127.0.0.1:8097")).isInstanceOf(RuntimeException.class);
        var policy = new CustomerHostedEndpointPolicy(env,true);
        assertThat(policy.normalize("http://127.0.0.1:8097").toString()).isEqualTo("http://127.0.0.1:8097");
        assertThatThrownBy(() -> policy.normalize("http://172.17.0.1:8097")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> policy.normalize("http://169.254.169.254:80")).isInstanceOf(RuntimeException.class);
    }
    @Test void rejectsNonpublicAndTransitionAddresses() throws Exception {
        for (String value : List.of("127.0.0.1","10.0.0.1","172.16.1.1","192.168.0.1","169.254.169.254","100.100.100.200",
            "198.18.0.1","192.0.2.1","203.0.113.1","168.63.129.16","::1","fd00::1","fe80::1","2001:db8::1","2002::1"))
            assertThat(CustomerHostedEndpointPolicy.publicAddress(InetAddress.getByName(value))).as(value).isFalse();
        assertThat(CustomerHostedEndpointPolicy.publicAddress(InetAddress.getByName("8.8.8.8"))).isTrue();
    }
    @Test void localReadOnlyTransportNeverFollowsRedirectOrAcceptsArbitraryProbePaths() throws Exception {
        var env = new MockEnvironment(); env.setActiveProfiles("test");
        var transport = new CustomerHostedProbeTransport(new CustomerHostedEndpointPolicy(env,true), new ObjectMapper());
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var redirected = new AtomicInteger();
        server.createContext("/actuator/health/readiness", exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("GET");
            byte[] bytes = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.createContext("/api/admin/overview", exchange -> {
            exchange.getResponseHeaders().add("Location", "/unexpected"); exchange.sendResponseHeaders(302,-1); exchange.close();
        });
        server.createContext("/unexpected", exchange -> { redirected.incrementAndGet(); exchange.sendResponseHeaders(200,-1); exchange.close(); });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            assertThat(transport.get(url,"/actuator/health/readiness",Map.of()).path("status").asText()).isEqualTo("UP");
            assertThatThrownBy(() -> transport.get(url,"/api/admin/overview",Map.of("X-Private-Key","target-canary"))).isInstanceOf(RuntimeException.class);
            assertThat(redirected.get()).isZero();
            assertThatThrownBy(() -> transport.get(url,"/api/chat/me/query",Map.of())).hasMessageContaining("PROBE_PATH_INVALID");
        } finally { server.stop(0); }
    }
    @Test void foreignIdentityProbeAcceptsOnlyBounded401Or403AndNeverFollowsRedirects() throws Exception {
        var env=new MockEnvironment(); env.setActiveProfiles("test");
        var transport=new CustomerHostedProbeTransport(new CustomerHostedEndpointPolicy(env,true),new ObjectMapper());
        var status=new AtomicInteger(401); var redirects=new AtomicInteger();
        var oversized=new java.util.concurrent.atomic.AtomicBoolean();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/chat/me/auth-context",exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("GET");
            if(status.get()==302) exchange.getResponseHeaders().add("Location","/redirected");
            exchange.sendResponseHeaders(status.get(),oversized.get()?2*1024*1024+1:-1); exchange.close();
        });
        server.createContext("/redirected",exchange -> { redirects.incrementAndGet(); exchange.sendResponseHeaders(401,-1); exchange.close(); });
        server.start();
        try {
            String url="http://127.0.0.1:"+server.getAddress().getPort();
            for(int code:List.of(401,403,200,204,302,404,500)) {
                status.set(code);
                assertThat(transport.rejectsForeignIdentity(url,Map.of("X-Target-Test-Identity","signed-canary"))).isEqualTo(code==401||code==403);
            }
            assertThat(redirects.get()).isZero();
            status.set(403); oversized.set(true);
            assertThatThrownBy(() -> transport.rejectsForeignIdentity(url,Map.of())).isInstanceOf(RuntimeException.class);
        } finally { server.stop(0); }
    }
}
