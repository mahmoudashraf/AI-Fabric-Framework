package com.ai.fabric.runtime.worker;

import ai.fabric.execution.gateway.ExecutionHandleStatus;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import ai.fabric.intent.orchestration.workflow.ExternalSpecialistTurn;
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
    @Test void directDiscover() throws Exception { replay("direct-discover"); }
    @Test void chatDiscover() throws Exception { replay("chat-discover"); }
    @Test void directExpand() throws Exception { replay("direct-expand"); }
    @Test void chatExpand() throws Exception { replay("chat-expand"); }
    @Test void privateChatDiscover() throws Exception {
        var file = Path.of(System.getenv("PRODUS_ADAPTIVE_FIXTURES"), "chat-private-discover.json");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(file), "Optional private-chat simulation not supplied");
        replay("chat-private-discover");
    }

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
        boolean discover=name.endsWith("discover"), expand=name.endsWith("expand");
        boolean follow=discover || expand || name.endsWith("follow");
        assertEquals(discover || expand ? "adaptive.v2" : "adaptive.v1", scope.at("/decisionProfile/id").asText());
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
                    var targets=params.putArray("resultRefs");
                    if (!discover) targets.addObject().put("ref",current.path("ref").asText())
                            .put("revision",current.path("revision").asInt());
                }
                var wire=mapper.createObjectNode().put("commandId",command);
                var view = WorkerRuntime.workerEvidence(s, root);
                var turn = new ExternalSpecialistTurn("review","Review the authorized evidence",null,
                    "Approved question",view.text(),view.refs(),view.offer(),Instant.ofEpochMilli(s.path("deadline").asLong()),"steer");
                var choice = turn.validate(mapper.convertValue(params,new com.fasterxml.jackson.core.type.TypeReference<>(){})).choice();
                assertEquals(params,mapper.valueToTree(choice.parameters()));
                assertEquals(step == 2,turn.systemPrompt().contains("\"ADVANCE\""));
                AdaptiveReview.attachChoice(s,wire,choice.parameters(),params);
                assertEquals(step-1,wire.get("eventSeq").intValue());
                assertEquals(params.get("resultRefs"),wire.get("resultRefs"));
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
        var observed = AdaptiveReview.followUp(s);
        assertEquals(follow ? "EXECUTED" : "NOT_REQUESTED",observed.status().name());
        assertEquals(discover ? 3 : expand ? 1 : 0,observed.newResults());
        assertEquals(follow && !discover ? 1 : 0,observed.revisions());
        var claims=AdaptiveReview.review(s).candidates();
        assertEquals(discover ? 3 : expand ? 4 : 1,claims.size());
        assertEquals(follow && !discover ? 2 : 1,claims.getFirst().revision());
        var decision=Map.of("outcome","completed","results",claims.stream().map(candidate -> Map.of("ref",candidate.ref(),
                "revision",java.math.BigInteger.valueOf(candidate.revision()),"decision","inconclusive","reason","No query log is available.")).toList());
        var result=new WorkflowCheckpoint.Step("a","profile:review",false,Map.of(),"hash",
                WorkflowCheckpoint.Effect.EXECUTED,Map.of("managerReview",decision),"WORKFLOW_ASSIGNMENT");
        var checkpoint=new WorkflowCheckpoint("w","a","b","c",Instant.ofEpochMilli(s.path("deadline").asLong()),1,
                WorkflowAllowance.Usage.empty(),List.of(result),WorkflowCheckpoint.State.COMPLETE,"",List.of(),null);
        ReviewDelivery.stage(mapper,s,ExecutionHandleStatus.SUCCEEDED,
                Instant.parse(expected.at("/payload/committedAt").asText()),checkpoint);
        assertEquals(expected,mapper.readTree(s.required("reviewBody").textValue()));
    }
}
