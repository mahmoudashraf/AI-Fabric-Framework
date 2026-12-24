package com.ai.infrastructure.connector.rest.service;

import com.ai.infrastructure.connector.rest.api.*;
import com.ai.infrastructure.connector.rest.config.RestRoutingConfig;
import java.net.http.HttpHeaders;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WorkflowInvocationProofTest {
    private static final String URL = "https://receiver.example/drafts";
    private static final String KEY = "synthetic-connector-service-key-only-01085";
    private final WorkflowInvocationProof verifier = new WorkflowInvocationProof();
    private final RestRoutingConfig settings = new RestRoutingConfig();

    WorkflowInvocationProofTest() {
        var key = settings.getConnector().getInboundAuth().getApiKey();
        key.setEnabled(true);
        key.setValue(KEY);
        var route = new RestRoutingConfig.ActionRoute();
        route.setMethod("POST");
        route.setIdempotencyHeader("Idempotency-Key");
        route.setUrl(URL);
        route.setWorkflowReceiver(URL);
        settings.getActions().put("save", route);
    }

    private ActionExecuteRequestDto signed(boolean lookup, int seconds) {
        var auth = new VerifiedAuthContextDto("owner","END_USER","PRIVATE_RUNTIME_BACKEND_MEDIATED","TRUSTED_BACKEND",
            "session","deployment","customer","tenant","issuer",Instant.now().plusSeconds(30).toString(),
            List.of("workflow:write","action:save"), List.of("deployment"));
        var claims = WorkflowInvocationProof.claims(URL,"save","work","work:step:1",1,"release",
            Instant.now().plusSeconds(seconds),lookup,"{}",new TraceContextDto("request","conversation",auth));
        return new ActionExecuteRequestDto(null,null,claims.key(),null,
            new ActionExecuteRequestDto.Invocation("save",WorkflowInvocationProof.seal(claims,KEY),"{}",lookup));
    }

    private void denied(ActionExecuteRequestDto request) {
        assertThatThrownBy(() -> verifier.consume(request,settings)).isInstanceOf(SecurityException.class)
            .hasMessage("WORKFLOW_INVOCATION_DENIED").hasNoCause();
    }

    @Test void verifiesOnceWithStableLookupIdentityAndNoTraceLeak() {
        var write = signed(false,30);
        assertThat(write.toString()).doesNotContain(write.workflowInvocation().reference(),KEY);
        var verified = verifier.consume(write,settings).request();
        assertThat(verified.trace().authContext().subjectId()).isEqualTo("owner");
        assertThat(verified.workflowInvocation()).isNull();
        denied(write);
        assertThat(verifier.consume(signed(true,30),settings).request().idempotencyKey()).isEqualTo(verified.idempotencyKey());
    }

    @Test void deniesSubstitutedOwnerActionReceiverParametersExpiryAndClonedChannel() {
        var write = signed(false,30);
        var opaque = write.workflowInvocation().reference();
        for (var forged : List.of(new ActionExecuteRequestDto.Invocation("other",opaque,"{}",false),
            new ActionExecuteRequestDto.Invocation("save",opaque,"{}",true),
            new ActionExecuteRequestDto.Invocation("save",opaque,"{\"owner\":\"someone-else\"}",false)))
            denied(new ActionExecuteRequestDto(null,null,write.idempotencyKey(),null,forged));
        denied(new ActionExecuteRequestDto("save",Map.of(),write.idempotencyKey(),null,write.workflowInvocation()));
        denied(signed(false,-1));
        settings.getActions().get("save").setUrl("https://other.example/drafts");
        denied(write);
        settings.getActions().get("save").setUrl(URL);
        settings.getConnector().getInboundAuth().getApiKey().setValue(KEY+"clone");
        denied(write);
    }

    @Test void noBusinessContentOrAmbiguousReplyCanProveRejectionOrSuccess() {
        var h = HttpHeaders.of(Map.of("LoomAI-Operation",List.of("key"),"LoomAI-Uncommitted",List.of("true"),
            "LoomAI-Invalid-Field",List.of("name")), (k,v) -> true);
        assertThat(RestActionExecutionService.disposition("key",422,h,false).workflowDisposition().invalidField()).isEqualTo("name");
        for (int status : List.of(200,202,401,403,408,429,500))
            assertThat(RestActionExecutionService.disposition("key",status,h,false).workflowDisposition().state()).isEqualTo("UNKNOWN");
        assertThat(RestActionExecutionService.disposition("key",422,h,true).workflowDisposition().state()).isEqualTo("UNKNOWN");
        assertThat(RestActionExecutionService.disposition("other",422,h,false).workflowDisposition().state()).isEqualTo("UNKNOWN");
    }
}
