package com.ai.fabric.runtime.workflow;

import com.ai.fabric.runtime.auth.RuntimePrivateAssertionService;
import com.ai.fabric.runtime.config.RuntimeAuthProperties;
import com.ai.fabric.runtime.web.dto.ChatQueryRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Run only against synthetic ProdUS EngageRuntimeTest fixtures, never a live sign-in. */
public final class EngageExchange {
    public static void main(String[] args) throws Exception {
        var mapper = new ObjectMapper();
        var cases = mapper.readTree(Path.of(args[0]).toFile());
        var properties = new RuntimeAuthProperties();
        properties.getIngress().getPrivateAssertions().setSigningKey("test-assertion-signing-key-0000002");
        var verifier = new RuntimePrivateAssertionService(properties);
        var bundle = mock(WorkflowAssistanceBundle.class);
        when(bundle.externalIds()).thenReturn(Set.of("repository-review"));
        when(bundle.backendWork()).thenReturn(true);
        when(bundle.assignmentChat()).thenReturn(true);
        when(bundle.content()).thenReturn(mapper.readTree("{\"policy\":{\"maxCorrections\":2}}"));
        when(bundle.contentHash()).thenReturn("fixture");
        when(bundle.select("CONVERSATION", null)).thenReturn(new WorkflowAssistanceBundle.Profile(
            "manager", "Manager", null, Set.of("specialist:workflow-manager@1", "specialist:workflow-repository-review@1")));

        for (String variant : List.of("internal", "external")) {
            var sample = cases.required(variant);
            String conversation = "00000000-0000-4000-8000-000000000003";
            assertThat(sample.required("path").asText()).isEqualTo("/api/chat/me/conversations/" + conversation + "/messages");
            var headers = sample.required("headers");
            var auth = verifier.validateAssertionHeader(headers.required(verifier.authorizationHeaderName()).asText());
            assertThat(auth.ownerId()).isEqualTo("00000000-0000-4000-8000-000000000001");
            assertThat(auth.getIssuer()).isEqualTo("test-issuer");
            assertThat(auth.getAudiences()).containsExactly("dep-test");
            assertThat(auth.getCustomerId()).isEqualTo("customer");
            assertThat(auth.getTenantId()).isEqualTo("tenant");
            assertThat(auth.getDeploymentId()).isEqualTo("dep-test");
            var key = headers.required("Idempotency-Key").asText();
            var body = mapper.treeToValue(sample.required("body"), ChatQueryRequest.class);
            body.setConversationId(conversation);
            assertThat(body.getSpecialistApprovals()).hasSize("internal".equals(variant) ? 0 : 1);
            var now = Instant.now();
            ApplicationTaskAuthority.prepare(bundle, "rel-test", auth, body, key, now);
            assertThatThrownBy(() -> ApplicationTaskAuthority.prepare(bundle, "changed", auth, body, key, now))
                .isInstanceOf(ResponseStatusException.class);
            assertThatThrownBy(() -> ApplicationTaskAuthority.prepare(bundle, "rel-test", auth, body, key + "-other", now))
                .isInstanceOf(ResponseStatusException.class);
            String query = body.getQuery();
            body.setQuery(query.strip() + "!");
            assertThatThrownBy(() -> ApplicationTaskAuthority.prepare(bundle, "rel-test", auth, body, key, now))
                .isInstanceOf(ResponseStatusException.class);
            body.setQuery(query);
            body.setSpecialistApprovals("external".equals(variant) ? List.of() : List.of(
                new ChatQueryRequest.SpecialistApproval("repository-review", "grant", "snapshot", "Inspect")));
            assertThatThrownBy(() -> ApplicationTaskAuthority.prepare(bundle, "rel-test", auth, body, key, now))
                .isInstanceOf(ResponseStatusException.class);
        }
        System.out.println("PASS: signed internal and external ProdUS Engage messages, changed release/key/query/grants denied");
    }
}
