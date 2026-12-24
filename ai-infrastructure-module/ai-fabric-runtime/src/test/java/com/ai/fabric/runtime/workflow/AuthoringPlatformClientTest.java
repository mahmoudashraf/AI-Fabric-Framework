package com.ai.fabric.runtime.workflow;

import ai.fabric.dto.AIAccessSubjectContext;
import ai.fabric.intent.action.ActionContext;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.function.SingletonSupplier;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthoringPlatformClientTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String RECEIVER = "http://platform-api:8080";
    private static final String KEY = "private-callback-fixture";
    private static final String RELEASE = "release-local";

    @Test void httpIsDeniedByDefaultEvenWithAnExactOriginAndSelfHostedMode() {
        assertThatThrownBy(() -> client(RECEIVER, false, "SELF_HOSTED", RECEIVER))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Platform receiver");
    }

    @Test void optingInDoesNotRelaxHostedHttps() {
        assertThatThrownBy(() -> client(RECEIVER, true, "SAAS", RECEIVER)).isInstanceOf(IllegalStateException.class);
        assertThat(client("https://platform.example.test", false, "SAAS", "").enabled()).isTrue();
    }

    @Test void privateHttpRequiresTheExactPinnedReceiverIncludingItsPort() {
        assertThat(client(RECEIVER, true, "SELF_HOSTED", RECEIVER).enabled()).isTrue();
        for (String pin : List.of("", "http://other-service:8080", "http://platform-api:8081",
            "https://platform-api:8080", RECEIVER + "/"))
            assertThatThrownBy(() -> client(RECEIVER, true, "SELF_HOSTED", pin)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1:8080", "http://localhost:8080", "http://169.254.169.254:80",
        "http://[::1]:8080", "http://public.example.test:8080", "http://platform-api", "http://platform-api:65536",
        "http://user:password@platform-api:8080", "http://platform-api:8080/other", "http://platform-api:8080//",
        "http://platform-api:8080?receiver=other", "http://platform-api:8080#other"})
    void privateHttpOptInDoesNotPermitGeneralSsrfDestinationsOrUrlOverrides(String receiver) {
        assertThatThrownBy(() -> client(receiver, true, "SELF_HOSTED", receiver)).isInstanceOf(IllegalStateException.class);
    }

    @Test void configuredProfileBindsTheDefaultOffPolicyAndInstallerEnvironment() {
        profile().withPropertyValues("LOOMAI_CONFIGURATION_ASSISTANT_PLATFORM_BASE_URL=" + RECEIVER,
            "loomai.configuration-assistant.tool-key=" + KEY, "LOOMAI_RUNTIME_RELEASE_ID=" + RELEASE)
            .run(context -> assertThat(context).hasFailed());
        profile().withPropertyValues("LOOMAI_CONFIGURATION_ASSISTANT_PLATFORM_BASE_URL=" + RECEIVER,
            "loomai.configuration-assistant.tool-key=" + KEY, "LOOMAI_RUNTIME_RELEASE_ID=" + RELEASE,
            "LOOMAI_CONFIGURATION_ASSISTANT_ALLOW_PRIVATE_HTTP=true",
            "LOOMAI_CONFIGURATION_ASSISTANT_INSTALLATION_MODE=SELF_HOSTED",
            "LOOMAI_CONFIGURATION_ASSISTANT_PRIVATE_HTTP_ORIGIN=" + RECEIVER)
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(AuthoringPlatformClient.class);
                assertThat(context.getBean(AuthoringPlatformClient.class).enabled()).isTrue();
            });
    }

    @Test void onlyTheTrustedPendingOperationCanSignalRecoveryOnAStatusRead() {
        var client = client(RECEIVER, true, "SELF_HOSTED", RECEIVER);
        var transport = transport(client, 200);
        String read = "authoring_get_work_status", write = "authoring_update_draft", operation = "work:step:4";
        var ctx = context(List.of("configuration:author", "action:" + write, "action:" + read));
        var parameters = Map.<String, Object>of("operationId", operation);
        client.call(read, Map.of("operationId", operation, "authoringRecovery", write), ctx);
        when(ctx.metadata()).thenReturn(Map.of("authoringSessionId", "session-local", "authoringTurnId", "turn-local",
            "authoringGoalId", "goal-local", "authoringSegment", 2, "authoringRequestRevision", 1, "authoringCancellationEpoch", 0,
            "authoringRecovery", new AuthoringWriteResolution.Lookup(write, operation)));
        assertThatThrownBy(() -> client.call(read, Map.of("operationId", "work:step:3"), ctx))
            .isInstanceOf(SecurityException.class);
        client.call(read, parameters, ctx);
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport, times(2)).sendAsync(request.capture(), any(HttpResponse.BodyHandler.class));
        String header = "X-LOOMAI-AUTHORING-RESOLVE-WRITE";
        assertThat(request.getAllValues().getFirst().headers().firstValue(header)).isEmpty();
        assertThat(request.getAllValues().getLast().headers().firstValue(header)).contains(write);
    }

    @Test void actionArgumentsCannotOverrideTheReceiverAndTheActualHttpClientNeverFollowsRedirects() {
        var client = client(RECEIVER, true, "SELF_HOSTED", RECEIVER);
        var supplier = (SingletonSupplier<?>) ReflectionTestUtils.getField(client, "http");
        var http = (HttpClient) supplier.obtain();
        assertThat(http.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(supplier.obtain()).isSameAs(http);
        var transport = transport(client, 200);
        var reply = client.call("authoring_get_context", Map.of("url", "http://169.254.169.254/latest/meta-data"), context());
        assertThat(reply.status()).isEqualTo(200);
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport).sendAsync(request.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(request.getValue().uri().toString())
            .isEqualTo(RECEIVER + "/api/internal/configuration-authoring/session-local/turn-local/authoring_get_context");
        assertThat(request.getValue().headers().firstValue("X-LOOMAI-AUTHORING-SERVICE-KEY")).contains(KEY);
        verifyNoMoreInteractions(transport);
    }

    @ParameterizedTest @ValueSource(ints = {301, 302, 303, 307, 308})
    void readAndWriteRedirectsCannotReachMetadataOrReplayTheAction(int status) {
        for (String action : List.of("authoring_get_context", "authoring_update_draft")) {
            var client = client(RECEIVER, true, "SELF_HOSTED", RECEIVER);
            var transport = transport(client, status);
            assertThatThrownBy(() -> client.call(action, Map.of(), context())).hasMessage("AUTHORING_TOOL_TRANSPORT_INCOMPLETE");
            verify(transport, times(1)).sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
            verifyNoMoreInteractions(transport);
        }
    }

    @ParameterizedTest @ValueSource(ints = {301, 302, 303, 307, 308})
    void authorityRenewalCannotFollowARedirectOrForwardTheServiceKey(int status) {
        var client = client(RECEIVER, true, "SELF_HOSTED", RECEIVER);
        var transport = transport(client, status);
        var work = new ChatQueryRequest.ConfigurationWork("session-local", "turn-local", "CONFIGURATION", "guide",
            RELEASE, "bundle", false, 1, true, "authority-local", "goal-local", Instant.now().plusSeconds(60), 1, 0, 1);
        assertThatThrownBy(() -> client.renew(work, "work-local")).hasMessage("AUTHORING_GOAL_AUTHORITY_UNAVAILABLE");
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(transport, times(1)).sendAsync(request.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(request.getValue().uri().toString())
            .isEqualTo(RECEIVER + "/api/internal/configuration-authoring/session-local/turn-local/authority");
        verifyNoMoreInteractions(transport);
    }

    @Test void privateHttpDoesNotRelaxExistingToolAuthority() {
        var client = client(RECEIVER, true, "SELF_HOSTED", RECEIVER);
        var transport = mock(HttpClient.class);
        ReflectionTestUtils.setField(client, "http", SingletonSupplier.of(transport));
        var context = context(); when(context.authContext()).thenReturn(null);
        assertThatThrownBy(() -> client.call("authoring_update_draft", Map.of(), context)).hasMessage("AUTHORING_TOOL_AUTHORITY_REQUIRED");
        verifyNoInteractions(transport);
    }

    private AuthoringPlatformClient client(String receiver, boolean allow, String mode, String pin) {
        return new AuthoringPlatformClient(MAPPER, true, receiver, KEY, RELEASE, allow, mode, pin);
    }

    private ApplicationContextRunner profile() {
        return new ApplicationContextRunner().withInitializer(context -> {
            try {
                var sources = new YamlPropertySourceLoader().load("configured-authoring", new ClassPathResource("application-configured-authoring.yml"));
                sources.forEach(source -> context.getEnvironment().getPropertySources().addLast(source));
            } catch (java.io.IOException failure) { throw new IllegalStateException(failure); }
        }).withBean(ObjectMapper.class, () -> MAPPER).withBean(AuthoringPlatformClient.class);
    }

    @SuppressWarnings("unchecked")
    private HttpClient transport(AuthoringPlatformClient client, int status) {
        var transport = mock(HttpClient.class);
        var response = (HttpResponse<byte[]>) mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status); when(response.body()).thenReturn("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Location", List.of("http://169.254.169.254/latest/meta-data")), (name, value) -> true));
        when(transport.sendAsync(any(HttpRequest.class), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
            .thenReturn(CompletableFuture.completedFuture(response));
        ReflectionTestUtils.setField(client, "http", SingletonSupplier.of(transport));
        return transport;
    }

    private ActionContext context() {
        return context(List.of("configuration:author", "action:authoring_update_draft"));
    }
    private ActionContext context(List<String> scopes) {
        var context = mock(ActionContext.class);
        when(context.metadata()).thenReturn(Map.of("authoringSessionId", "session-local", "authoringTurnId", "turn-local"));
        when(context.authContext()).thenReturn(AIAccessSubjectContext.builder().subjectId("authoring:session-local")
            .subjectType("END_USER").authMode("PRIVATE_RUNTIME_BACKEND_MEDIATED").callerType("TRUSTED_BACKEND")
            .deploymentId("assistant-local").customerId("company-local").tenantId("tenant-local").issuer("platform-local")
            .audiences(List.of("assistant-local")).grantedScopes(scopes)
            .expiresAt(Instant.now().plusSeconds(60).toString()).build());
        return context;
    }
}
