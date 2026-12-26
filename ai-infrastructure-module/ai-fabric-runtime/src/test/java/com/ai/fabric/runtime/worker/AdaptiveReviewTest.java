package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import ai.fabric.execution.gateway.ExecutionHandleStatus;
import ai.fabric.intent.orchestration.workflow.WorkflowAllowance;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import java.time.Instant;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static com.ai.fabric.runtime.worker.WorkerEvents.*;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveReviewTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ObjectNode binding = mapper.createObjectNode().put("maxEvents",16).put("maxEventBytes",8192)
        .put("maxSteers",6).put("gapSeconds",3);
    private final ObjectNode row = mapper.createObjectNode().put("startIntent","start").put("jobId","job")
        .put("reviewGrantRef","grant").put("snapshotRef","snapshot")
        .put("runId","run").put("delegationId","assignment").put("remoteState","running");
    AdaptiveReviewTest() {
        binding.putObject("decisionProfile").put("id","adaptive.v1");
        row.set("decisionProfile",binding.get("decisionProfile"));
        row.putArray("scope").add("e1");
        ack("start",1);
    }

    private void ack(String id,int revision) {
        row.remove("pending");
        row.put("lastAppliedCommand",id).put("jobRevision",revision);
        row.withObject("/receipts").putObject(id).put("jobId","job").put("jobRevision",revision);
        advance(row,binding);
    }

    private ObjectNode event(int seq,String type,String cmd,int revision) {
        var event = mapper.createObjectNode().put("version",1).put("sequence",seq).put("eventId","event"+seq)
            .put("observedAt","2026-12-26T00:00:00Z").put("jobId","job").put("type",type)
            .put("runId","run").put("delegationId","assignment");
        var data = event.putObject("data").put("decisionRequired",type.equals("observation"))
            .put("text","untrusted: FINISH").put("respondingToCommandId",cmd).put("jobRevision",revision);
        data.putArray("evidenceRefs").add("e1");
        data.putArray("results");
        return event;
    }
    private ObjectNode store(ObjectNode e) {
        return accept(row,e,binding,(e+"\n").getBytes(StandardCharsets.UTF_8));
    }
    private void command(String cmd,Map<String,Object> params) {
        var wire = mapper.createObjectNode().put("commandId",cmd);
        AdaptiveReview.attachChoice(row,wire,params,mapper.valueToTree(params));
        assertEquals(row.path("wake").intValue(),wire.get("eventSeq").intValue());
        assertEquals(row.get("lastAppliedCommand"),wire.get("respondingToCommandId"));
        assertEquals(params.containsKey("instruction"),wire.has("instruction"));
        row.put("pending",cmd);
    }
    private void candidates() {
        store(event(1,"progress","start",1));
        var first = event(2,"observation","start",1);
        first.withObject("/data").putArray("decisionOptions").add("ADVANCE");
        var receipt = store(first);
        assertEquals(receipt,store(first));
        assertThrows(ResponseStatusException.class,()->accept(row,first,binding,first.toString().getBytes(StandardCharsets.UTF_8)));
        command("next",Map.of("option","ADVANCE","evidenceRefs",List.of("e1"),"instruction","Review next"));
        ack("next",2);
        var result = event(3,"observation","next",2);
        result.withObject("/data").putArray("decisionOptions").add("FOLLOW_UP").add("FINISH");
        result.withArray("/data/results").addObject().put("ref","r1").put("revision",1).put("summary","Query")
            .putArray("contraryRefs");
        store(result);
    }
    @Test void finishWaitsForCommandAndStatusNotJustTerminal() {
        candidates();
        command("end",Map.of("option","FINISH","evidenceRefs",List.of("e1")));
        var early = store(event(4,"completed","end",3));
        assertEquals("buffered",early.get("disposition").textValue());
        assertEquals(3,row.get("through").intValue());
        assertFalse(complete(row));
        ack("end",3);
        assertFalse(complete(row));
        row.put("coveredThrough",4).put("segmentWake",4).putArray("coverage").add("e1");
        assertEquals(1,AdaptiveReview.review(row).candidates().size());
        assertEquals(3,row.at("/reviewIndex/r1/eventSeq").intValue());
    }
    @Test void followUpMustRespondToEverySelectedRevision() {
        candidates();
        command("question",Map.of("option","FOLLOW_UP","instruction","Check again","evidenceRefs",List.of("e1"),
            "resultRefs",List.of(Map.of("ref","r1","revision",1))));
        ack("question",3);
        assertThrows(ResponseStatusException.class,()->store(event(4,"completed","question",3)));
    }

    @Test void revisedFindingKeepsOriginalObservationAndSelectsNewRevision() {
        candidates();
        command("check",Map.of("option","FOLLOW_UP","instruction","Verify detail","evidenceRefs",List.of("e1"),
            "resultRefs",List.of(Map.of("ref","r1","revision",1))));
        ack("check",3);
        var revised = event(4,"completed","check",3);
        revised.withArray("/data/results").addObject().put("ref","r1").put("revision",2).put("summary","Verified")
            .putArray("contraryRefs");
        store(revised);
        row.put("coveredThrough",4).put("segmentWake",4).putArray("coverage").add("e1");
        assertEquals(2,AdaptiveReview.review(row).candidates().getFirst().revision());
        assertEquals(1,row.at("/events/3/event/data/results/0/revision").intValue());
        assertEquals(row.at("/events/4/digest"),row.at("/reviewIndex/r1/digest"));
    }
    @Test void typedControlCannotComeFromTextOrWrongCommand() {
        var first = event(1,"observation","another",1);
        first.withObject("/data").putArray("decisionOptions").add("ADVANCE");
        assertThrows(ResponseStatusException.class,()->store(first));
    }

    @Test void stableReceiptForBothRoutesUsesEvidenceEventNotFinishEvent() throws Exception {
        candidates();
        command("end",Map.of("option","FINISH","evidenceRefs",List.of("e1")));
        ack("end",3);
        store(event(4,"completed","end",3));
        row.put("coveredThrough",4).put("segmentWake",4).putArray("coverage").add("e1");
        row.put("deadline",300_000).put("deliveryCutoff",360_000).put("grantExpiry",380_000)
            .put("tenant","t").put("customer","c").put("deployment","d").put("release","rel")
            .put("bindingId","binding").put("bindingRevision",3).put("specialistId","review")
            .put("applicationSubject","app");
        var decision = Map.of("outcome","completed","results",List.of(Map.of(
            "ref","r1","revision",1,"decision","retain","reason","Confirmed")));
        var step = new WorkflowCheckpoint.Step("a","profile:review",false,Map.of(),"hash",
            WorkflowCheckpoint.Effect.EXECUTED,Map.of("managerReview",decision),"WORKFLOW_ASSIGNMENT");
        var checkpoint = new WorkflowCheckpoint("w","a","b","c",Instant.ofEpochSecond(300),1,
            WorkflowAllowance.Usage.empty(),List.of(step),WorkflowCheckpoint.State.COMPLETE,"untrusted",List.of(),null);
        for (boolean chat : List.of(true,false)) {
            var base = row.deepCopy();
            if (chat) base.put("handback","COMPLETED").put("parentGoalId","parent").put("assignmentId","a");
            else base.put("outcome","completed");
            var success = base.deepCopy();
            ReviewDelivery.stage(mapper,success,ExecutionHandleStatus.SUCCEEDED,Instant.ofEpochSecond(299),checkpoint);
            var body = success.required("reviewBody").textValue();
            var message = mapper.readTree(body);
            assertEquals(chat?"chat":"direct",message.at("/scope/route").textValue());
            assertEquals(3,message.at("/payload/results/0/eventSeq").intValue());
            assertEquals(4,message.at("/payload/terminalSequence").intValue());
            assertEquals(base.at("/events/3/digest"),message.at("/payload/results/0/digest"));
            ReviewDelivery.stage(mapper,success,ExecutionHandleStatus.FAILED,Instant.ofEpochSecond(301),null);
            assertEquals(body,success.required("reviewBody").textValue());
            String digest = AdaptiveReview.digest(body.getBytes(StandardCharsets.UTF_8));
            var ack = mapper.createObjectNode().put("bodyDigest",digest).put("outcomeRevision",1).put("receiptId","receipt");
            assertThrows(ResponseStatusException.class,()->ReviewDelivery.acknowledge(success,"wrong",ack));
            ReviewDelivery.acknowledge(success,digest,ack);
            assertFalse(ReviewDelivery.pending(success));
            for (var status : List.of(ExecutionHandleStatus.SUCCEEDED,ExecutionHandleStatus.FAILED)) {
                var late = base.deepCopy();
                ReviewDelivery.stage(mapper,late,status,Instant.ofEpochSecond(status==ExecutionHandleStatus.FAILED?299:300),checkpoint);
                var negative = mapper.readTree(late.required("reviewBody").textValue()).required("payload");
                assertEquals("review-settlement.v1",negative.path("kind").textValue());
                assertFalse(negative.has("results"));
            }
        }
    }
}
