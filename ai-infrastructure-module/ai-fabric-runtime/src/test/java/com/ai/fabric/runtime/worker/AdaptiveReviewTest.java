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
        candidates(1);
    }
    private void candidates(int count) {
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
        for (int i=1; i<=count; i++) result(result, "r"+i, 1);
        store(result);
    }
    private void result(ObjectNode event, String ref, int revision) {
        event.withArray("/data/results").addObject().put("ref",ref).put("revision",revision)
            .put("summary","Query").putArray("contraryRefs");
    }
    private void follow(String... ids) {
        command("check",Map.of("option","FOLLOW_UP","instruction","Check the current topic","evidenceRefs",List.of("e1"),
            "resultRefs",Arrays.stream(ids).map(id -> Map.of("ref",id,"revision",1)).toList()));
        ack("check",3);
    }
    private void discovery(int count) {
        binding.withObject("/decisionProfile").put("id","adaptive.v2");
        candidates(count);
    }
    @Test void fourResultsAndDecisionTimeoutAreNotAnExecutedDiscovery() {
        discovery(4);
        store(event(4,"failed","next",2));
        assertEquals(Map.of("status","NOT_RUN"),AdaptiveReview.followUp(row).view());
        assertEquals(4,row.path("reviewIndex").size());
        assertFalse(complete(row));
    }
    @Test void confirmedZeroIsDistinctFromAnUnconfirmedFollowUp() {
        discovery(4);
        follow();
        assertEquals(Map.of("status","UNCONFIRMED"),AdaptiveReview.followUp(row).view());
        store(event(4,"completed","check",3));
        assertEquals(Map.of("status","EXECUTED","newResults",0,"revisions",0),AdaptiveReview.followUp(row).view());
        assertEquals(4,row.path("reviewIndex").size());
    }
    @Test void earnedDiscoveryIsCountedOnceEvenOnReplay() {
        discovery(3);
        follow();
        var answer=event(4,"completed","check",3);
        result(answer,"r4",1);
        assertEquals(store(answer),store(answer));
        assertEquals(Map.of("status","EXECUTED","newResults",1,"revisions",0),AdaptiveReview.followUp(row).view());
        assertEquals(4,row.path("reviewIndex").size());
    }
    @Test void expandedFollowUpHasOrderedRevisionsAndFreshIds() {
        discovery(3);
        follow("r3","r2");
        var answer=event(4,"completed","check",3);
        result(answer,"r3",2);
        result(answer,"r2",2);
        result(answer,"r4",1);
        store(answer);
        row.put("coveredThrough",4).put("segmentWake",4).putArray("coverage").add("e1");
        assertEquals(4,AdaptiveReview.review(row).candidates().size());
        assertEquals(Map.of("status","EXECUTED","newResults",1,"revisions",2),AdaptiveReview.followUp(row).view());
        assertEquals(3,row.at("/reviewIndex/r1/eventSeq").asInt());
        for (String id : List.of("r2","r3","r4"))
            assertEquals(row.at("/events/4/digest"),row.at("/reviewIndex/"+id+"/digest"));
    }
    @Test void zeroTargetsAreNotMissingTargetsOrNewAuthority() {
        discovery(0);
        assertThrows(AdaptiveReview.InvalidChoice.class, () -> command("attack",
            Map.of("option","FOLLOW_UP","instruction","Inspect","evidenceRefs",List.of("e1"))));
        assertThrows(AdaptiveReview.InvalidChoice.class, () -> command("attack",
            Map.of("option","FOLLOW_UP","instruction","Inspect","evidenceRefs",List.of("other"),"resultRefs",List.of())));
        follow();
        assertTrue(row.at("/adaptiveCommands/check/resultRefs").isArray());
        var answer=event(4,"completed","check",3);
        for(int i=0;i<12;i++) result(answer,"fresh"+i,1);
        store(answer);
        assertEquals(12,row.path("reviewIndex").size());
    }
    @Test void discoveriesCannotReplaceTargetsExceedCapacityOrChangeOldIds() {
        discovery(3);
        follow("r1","r2");
        var valid=event(4,"completed","check",3);
        result(valid,"r1",2);
        result(valid,"r2",2);
        var bad=new ArrayList<ObjectNode>();
        var swapped=event(4,"completed","check",3);
        result(swapped,"r2",2);
        result(swapped,"r1",2);
        bad.add(swapped);
        var missed=event(4,"completed","check",3);
        result(missed,"fresh",1);
        bad.add(missed);
        for (String existing : List.of("r1","r3")) {
            var duplicate=valid.deepCopy();
            result(duplicate,existing,1);
            bad.add(duplicate);
        }
        var jump=valid.deepCopy();
        result(jump,"fresh",2);
        bad.add(jump);
        var contrary=valid.deepCopy();
        result(contrary,"fresh",1);
        contrary.withArray("/data/results/2/contraryRefs").add("r3");
        bad.add(contrary);
        var over=valid.deepCopy();
        for (int i=0;i<10;i++) result(over,"new"+i,1);
        bad.add(over);
        for (var candidate : bad)
            assertThrows(ResponseStatusException.class,()->accept(row.deepCopy(),candidate,binding,mapper.writeValueAsBytes(candidate)));
    }
    @Test void fullIndexAllowsRevisionsOnly() {
        discovery(12);
        assertThrows(AdaptiveReview.InvalidChoice.class, this::follow);
        follow("r1");
        var answer=event(4,"completed","check",3);
        result(answer,"r1",2);
        store(answer);
        assertEquals(12,row.path("reviewIndex").size());
    }
    @Test void v1CannotGainDiscoveriesOrLargerObservations() {
        assertThrows(ResponseStatusException.class, () -> new AdaptiveReviewTest().candidates(3));
        candidates();
        assertThrows(AdaptiveReview.InvalidChoice.class, this::follow);
        follow("r1");
        var answer=event(4,"completed","check",3);
        result(answer,"r1",2);
        result(answer,"new",1);
        assertThrows(ResponseStatusException.class,()->store(answer));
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
