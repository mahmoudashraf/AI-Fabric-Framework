package com.ai.fabric.runtime.worker;

import ai.fabric.intent.orchestration.workflow.ExternalDecision;
import ai.fabric.intent.orchestration.workflow.ExternalAssignmentHost.FollowUp;
import ai.fabric.intent.orchestration.workflow.ExternalReview;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.MessageDigest;
import java.util.*;
import static com.ai.fabric.runtime.worker.WorkerEvents.*;

/** Trusted correlation and evidence index. Call only on a pinned worker journal snapshot or under edit(). */
final class AdaptiveReview {
    private AdaptiveReview() {}

    static String digest(byte[] body) {
        try { return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static List<String> strings(JsonNode array) {
        check(array.isArray() && array.valueStream().allMatch(JsonNode::isTextual));
        return array.valueStream().map(JsonNode::textValue).toList();
    }

    static JsonNode current(JsonNode s) {
        return s.path("events").path(s.path("wake").asText()).required("event");
    }

    private static boolean discovery(JsonNode row) {
        return "adaptive.v2".equals(row.at("/decisionProfile/id").textValue());
    }

    static ExternalDecision.Offer offer(JsonNode row, JsonNode data) {
        var options = strings(data.path("decisionOptions")).stream().map(ExternalDecision.Option::valueOf).toList();
        var results = data.path("results").valueStream().map(r ->
            new ExternalDecision.ResultRef(id(r,"ref"),r.path("revision").intValue())).toList();
        return new ExternalDecision.Offer(options, results,
            discovery(row) ? ExternalReview.MAX_RESULTS - row.path("reviewIndex").size() : null);
    }

    static final class InvalidChoice extends IllegalArgumentException {
        InvalidChoice() { super("WORKER_DECISION_INVALID"); }
    }

    static void attachChoice(ObjectNode s, ObjectNode wire, Map<String,Object> params, JsonNode input) {
        var event = current(s);
        var data = event.required("data");
        var allowed = offer(s, data);
        var evidence = strings(data.required("evidenceRefs"));
        ExternalDecision decision;
        try {
            decision = allowed.select(params, evidence);
        } catch (IllegalArgumentException badParameters) {
            // Only a model choice rejected before intent creation is repairable, never an unknown remote effect.
            throw new InvalidChoice();
        }
        wire.put("eventId",id(event,"eventId")).put("eventSeq",event.required("sequence").intValue())
            .put("respondingToCommandId",id(data,"respondingToCommandId"))
            .put("option",decision.option().name());
        if (decision.instruction()!=null) wire.put("instruction",decision.instruction());
        if (input.has("resultRefs")) wire.set("resultRefs",input.get("resultRefs"));
        // Keep the prior revision handles, not the model's question, for validation after a lost ACK.
        var intent = s.withObject("/adaptiveCommands").putObject(id(wire,"commandId"));
        intent.put("option",decision.option().name());
        if (input.has("resultRefs")) intent.set("resultRefs",input.get("resultRefs").deepCopy());
    }

    static void index(ObjectNode row, JsonNode stored, JsonNode binding) {
        var event = stored.required("event");
        var data = event.required("data");
        String command = id(data,"respondingToCommandId");
        var applied = row.path("receipts").path(command);
        consistent(command.equals(row.path("lastAppliedCommand").textValue())
            && applied.path("jobId").equals(event.required("jobId"))
            && data.path("jobRevision").isInt() && applied.path("jobRevision").equals(data.get("jobRevision"))
            && row.path("jobRevision").equals(data.get("jobRevision"))
            && !row.path("observedCommands").has(command));
        var results = data.path("results");
        boolean expanded = discovery(row);
        check(data.path("decisionRequired").isBoolean() && results.isArray()
            && results.size() <= (expanded ? ExternalReview.MAX_RESULTS : 2)
            && data.path("evidenceRefs").isArray() && !data.path("evidenceRefs").isEmpty());
        boolean asked = "observation".equals(event.path("type").textValue());
        check(asked == data.get("decisionRequired").booleanValue() && asked == data.has("decisionOptions"));
        var last = row.path("adaptiveCommands").path(command);
        String choice = last.path("option").asText("");
        if (command.equals(row.path("startIntent").textValue())) {
            check(asked && results.isEmpty() && strings(data.path("decisionOptions")).equals(List.of("ADVANCE")));
        } else if ("FINISH".equals(choice)) {
            check(!asked && results.isEmpty());
        } else consistent(Set.of("FOLLOW_UP","ADVANCE").contains(choice));
        // An approved recheck cannot disappear behind a newly discovered result.
        var expected = new LinkedHashMap<String,Integer>();
        for (var prior : last.path("resultRefs")) expected.put(id(prior,"ref"),prior.required("revision").intValue());
        var index = row.withObject("/reviewIndex");
        for (var candidate : results) {
            String ref = id(candidate,"ref");
            var revision = candidate.path("revision");
            check(revision.isInt() && revision.intValue()>0 && candidate.size()==4);
            if (expanded && !expected.isEmpty()) consistent(expected.firstEntry().getKey().equals(ref));
            var previous = expected.remove(ref);
            if (previous==null) consistent((expanded || !"FOLLOW_UP".equals(choice)) && !index.has(ref) && revision.intValue()==1);
            else consistent(index.path(ref).path("revision").asInt()==previous && revision.intValue()==previous+1);
            var contrary = strings(candidate.required("contraryRefs"));
            check(contrary.isEmpty() || previous!=null);
            candidate(candidate);
            var next = index.putObject(ref);
            next.setAll((ObjectNode)candidate.deepCopy());
            next.put("eventId",id(event,"eventId")).put("eventSeq",event.required("sequence").intValue())
                .put("digest",stored.required("digest").textValue());
        }
        consistent(expected.isEmpty() && index.size() <= ExternalReview.MAX_RESULTS);
        if (asked) {
            check(row.path("steers").asInt() < binding.path("maxSteers").asInt());
            var options = offer(row, data).options();
            check(!options.contains(ExternalDecision.Option.FOLLOW_UP)
                || !row.has("followedUp") && "ADVANCE".equals(choice));
        }
        if ("FOLLOW_UP".equals(choice)) row.put("followedUp",true);
        row.withObject("/observedCommands").put(command,event.required("sequence").intValue());
    }

    static FollowUp followUp(JsonNode row) {
        if (!row.has("decisionProfile")) return null;
        for (var command : row.path("adaptiveCommands").properties()) {
            if (!"FOLLOW_UP".equals(command.getValue().path("option").textValue())) continue;
            var sequence = row.path("observedCommands").path(command.getKey());
            if (!sequence.isIntegralNumber()) return new FollowUp(FollowUp.Status.UNCONFIRMED,0,0);
            // index() already bound the authenticated observation to this applied command and job revision.
            var data = row.required("events").required(sequence.asText()).required("event").required("data");
            consistent(command.getKey().equals(data.required("respondingToCommandId").textValue()));
            int added = 0, revised = 0;
            for (var result : data.required("results")) {
                if (result.required("revision").intValue() == 1) added++;
                else revised++;
            }
            return new FollowUp(FollowUp.Status.EXECUTED,added,revised);
        }
        return new FollowUp(complete(row) ? FollowUp.Status.NOT_REQUESTED : FollowUp.Status.NOT_RUN,0,0);
    }

    private static ExternalReview.Candidate candidate(JsonNode n) {
        return new ExternalReview.Candidate(id(n,"ref"),n.required("revision").intValue(),
            text(n,"summary",512),strings(n.required("contraryRefs")));
    }

    static ExternalReview review(JsonNode s) {
        consistent(complete(s) && s.has("reviewIndex") && s.has("decisionProfile"));
        return new ExternalReview(s.required("reviewIndex").valueStream().map(AdaptiveReview::candidate).toList());
    }
}
