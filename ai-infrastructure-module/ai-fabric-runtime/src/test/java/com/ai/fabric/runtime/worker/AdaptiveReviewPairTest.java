package com.ai.fabric.runtime.worker;

import ai.fabric.execution.gateway.ExecutionHandleStatus;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static com.ai.fabric.runtime.worker.WorkerEvents.*;
import static org.junit.jupiter.api.Assertions.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Consume the real bytes from ProdUS ReviewIntegrationTest, not hand-built Runtime-shaped events. */
@EnabledIfEnvironmentVariable(named="PRODUS_ADAPTIVE_FIXTURES", matches=".+")
class AdaptiveReviewPairTest {
    private final ObjectMapper mapper=new ObjectMapper();

    @Test void directFinish() throws Exception { replay("direct-finish"); }
    @Test void chatFinish() throws Exception { replay("chat-finish"); }
    @Test void directFollow() throws Exception { replay("direct-follow"); }
    @Test void chatFollow() throws Exception { replay("chat-follow"); }

    private void replay(String name) throws Exception {
        var f=mapper.readTree(Files.readAllBytes(Path.of(System.getenv("PRODUS_ADAPTIVE_FIXTURES"),name+".json")));
        var expected=f.required("expected");
        var scope=expected.required("scope");
        var status=f.required("status");
        var root=mapper.createObjectNode().put("maxSteers",6).put("gapSeconds",5)
                .put("maxEvents",7).put("maxEventBytes",8192);
        root.set("decisionProfile",scope.required("decisionProfile"));
        var s=mapper.createObjectNode().put("remoteState","running");
        s.setAll((ObjectNode)scope);
        s.setAll((ObjectNode)expected.required("correlation"));
        s.put("deadline",scope.required("executionCutoff").longValue())
                .put("grantExpiry",scope.required("consentExpiry").longValue());
        s.set("scope",status.required("coverage"));
        boolean follow=name.endsWith("follow");
        int step=0;
        for (var body:status.required("eventBodies")) {
            step++;
            var bytes=body.textValue().getBytes(UTF_8);
            var event=mapper.readTree(bytes);
            var command=event.at("/data/respondingToCommandId").textValue();
            var receipt=status.required("receipts").valueStream()
                    .filter(r->command.equals(r.path("commandId").textValue())).findFirst().orElseThrow();
            if (step==1) s.put("startIntent",command);
            else {
                assertTrue(needsManagerDecision(s,root));
                var params=mapper.createObjectNode().put("option",step==2?"ADVANCE":follow?"FOLLOW_UP":"FINISH");
                params.set("evidenceRefs",s.get("scope"));
                if (step==2 || follow) params.put("instruction","Check the selected evidence.");
                if (step==3 && follow) {
                    var current=AdaptiveReview.current(s).at("/data/results/0");
                    params.putArray("resultRefs").addObject().put("ref",current.path("ref").asText())
                            .put("revision",current.path("revision").asInt());
                }
                var wire=mapper.createObjectNode().put("commandId",command);
                AdaptiveReview.attachChoice(s,wire,mapper.convertValue(params,new com.fasterxml.jackson.core.type.TypeReference<>(){}),params);
                assertEquals(step-1,wire.get("eventSeq").intValue());
                assertEquals(AdaptiveReview.current(s).get("eventId"),wire.get("eventId"));
                s.put("steers",step-1);
            }
            s.put("pending",command);
            var early=accept(s,event,root,bytes);
            assertEquals(step-1,s.path("through").asInt());
            s.remove("pending");
            s.put("lastAppliedCommand",command);
            s.set("jobRevision",receipt.required("jobRevision"));
            s.withObject("/receipts").set(command,receipt);
            advance(s,root);
            assertEquals(step,s.path("through").asInt());
            assertEquals(early,accept(s,event,root,bytes));
        }
        assertEquals(3,step);
        s.set("coverage",status.required("coverage"));
        s.set("coveredThrough",status.required("eventWatermark"));
        s.put("segmentWake",step);
        if (name.startsWith("chat")) s.put("handback","COMPLETED");
        else s.put("outcome","completed");
        var claims=AdaptiveReview.review(s).candidates();
        assertEquals(1,claims.size());
        var candidate=claims.getFirst();
        assertEquals(follow?2:1,candidate.revision());
        var decision=Map.of("outcome","completed","results",List.of(Map.of("ref",candidate.ref(),
                "revision",java.math.BigInteger.valueOf(candidate.revision()),"decision","inconclusive","reason","No query log is available.")));
        var result=new WorkflowCheckpoint.Step("a","profile:review",false,Map.of(),"hash",
                WorkflowCheckpoint.Effect.EXECUTED,Map.of("managerReview",decision),"WORKFLOW_ASSIGNMENT");
        var checkpoint=new WorkflowCheckpoint("w","a","b","c",Instant.ofEpochMilli(s.path("deadline").asLong()),1,
                WorkflowAllowance.Usage.empty(),List.of(result),WorkflowCheckpoint.State.COMPLETE,"",List.of(),null);
        ReviewDelivery.stage(mapper,s,ExecutionHandleStatus.SUCCEEDED,
                Instant.parse(expected.at("/payload/committedAt").asText()),checkpoint);
        assertEquals(expected,mapper.readTree(s.required("reviewBody").textValue()));
    }
}
