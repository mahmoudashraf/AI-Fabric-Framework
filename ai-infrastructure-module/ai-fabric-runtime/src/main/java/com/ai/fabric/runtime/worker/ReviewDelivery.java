package com.ai.fabric.runtime.worker;

import ai.fabric.execution.gateway.ExecutionHandleStatus;
import ai.fabric.intent.orchestration.workflow.WorkflowCheckpoint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import static com.ai.fabric.runtime.worker.WorkerEvents.*;

/** Envelopes are created after terminal execution commit, then frozen in the encrypted journal before I/O. */
final class ReviewDelivery {
    private ReviewDelivery() {}

    static boolean pending(JsonNode row) {
        return row.has("decisionProfile") && !row.has("reviewAck");
    }

    static void stage(ObjectMapper mapper, ObjectNode row, ExecutionHandleStatus terminal,
                      Instant committed, WorkflowCheckpoint checkpoint) {
        if (!pending(row) || row.has("reviewBody") || committed==null) return;
        var root = mapper.createObjectNode();
        boolean chat = row.has("parentGoalId");
        var scope = root.putObject("scope").put("route",chat ? "chat" : "direct")
            .put("deliveryCutoff",row.required("deliveryCutoff").longValue())
            .put("executionCutoff",row.required("deadline").longValue()).put("consentExpiry",row.required("grantExpiry").longValue());
        for (var key : List.of("tenant","customer","deployment","release","bindingId","bindingRevision","specialistId",
                "applicationSubject","decisionProfile","snapshotRef","reviewGrantRef"))
            scope.set(key,row.required(key));
        var correlation = root.putObject("correlation");
        for (var key : List.of("runId","delegationId","jobId","parentGoalId","assignmentId"))
            if (row.hasNonNull(key)) correlation.set(key,row.get(key));
        // No application data is reconstructed from model text or the final proposal list.
        var payload = root.putObject("payload").put("outcomeRevision",row.path("reviewRevision").asInt()+1)
            .put("committedAt",committed.toString());
        boolean timely = committed.toEpochMilli()<row.required("deadline").longValue();
        boolean completed = terminal==ExecutionHandleStatus.SUCCEEDED && timely && complete(row)
            && (chat ? "COMPLETED".equals(row.path("handback").textValue()) : "completed".equals(row.path("outcome").textValue()));
        Object selection = checkpoint!=null && checkpoint.state()==WorkflowCheckpoint.State.COMPLETE && !checkpoint.steps().isEmpty()
            ? checkpoint.steps().getLast().observation().get("managerReview") : null;
        if (completed && AdaptiveReview.review(row).accepts(selection)) {
            payload.put("kind","reviewed-outcome.v1").put("outcome","completed")
                .set("terminalSequence",row.required("terminalSequence"));
            var target = payload.putArray("results");
            for (var decision : mapper.<JsonNode>valueToTree(selection).required("results")) {
                ObjectNode item = target.addObject().setAll((ObjectNode)decision);
                var source = row.required("reviewIndex").required(id(item,"ref"));
                for (var field : List.of("eventId","eventSeq","digest")) item.set(field,source.required(field));
            }
        } else {
            boolean uncertain = remotePending(row) || row.has("pending");
            String reason = uncertain ? "unknown_dispatch" : !timely ? "expired" : completed ? "invalid_manager_decision"
                : row.has("startRejected") ? "rejected" : switch (terminal) {
                    case EXPIRED -> "expired";
                    case CANCELLED -> "cancelled";
                    case SUCCEEDED -> "partial";
                    default -> "failed";
                };
            payload.put("kind","review-settlement.v1").put("terminal",!uncertain).put("reason",reason);
        }
        try {
            byte[] bytes = mapper.writeValueAsBytes(root);
            row.put("reviewBody",new String(bytes,java.nio.charset.StandardCharsets.UTF_8))
                .put("reviewDigest",AdaptiveReview.digest(bytes))
                .put("reviewRevision",payload.required("outcomeRevision").intValue())
                .put("reviewUncertain",!payload.path("terminal").asBoolean(true));
        } catch (java.io.IOException e) { throw new IllegalStateException("WORKER_RECEIPT_SERIALIZATION",e); }
    }

    static void acknowledge(ObjectNode row, String digest, JsonNode ack) {
        consistent(row.has("reviewBody") && digest.equals(row.required("reviewDigest").textValue()) && ack!=null
            && ack.isObject() && ack.size()==3 && ack.path("outcomeRevision").equals(row.required("reviewRevision"))
            && digest.equals(ack.path("bodyDigest").textValue()));
        String receipt = id(ack,"receiptId");
        if (row.has("reviewAck")) consistent(receipt.equals(row.get("reviewAck").textValue()));
        row.put("reviewAck",receipt);
        if (row.path("reviewUncertain").asBoolean()) {
            row.set("uncertainReceipt",ack.deepCopy());
        }
    }

    static void reconcile(ObjectNode row) {
        if (row.has("uncertainReceipt") && row.path("reviewUncertain").asBoolean() && !remotePending(row) && !row.has("pending")) {
            row.remove(List.of("reviewBody","reviewDigest","reviewAck","reviewUncertain","reviewFailures","reviewRetryAt"));
            schedule(row);
        }
    }
}
