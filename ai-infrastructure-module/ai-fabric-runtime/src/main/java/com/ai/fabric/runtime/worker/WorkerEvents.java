package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** All mutations happen under WorkerJournal.edit. Never call out from this reducer. */
final class WorkerEvents {
    private WorkerEvents() {}
    private static final Set<String> TERMINAL = Set.of("completed", "cancelled", "failed");
    private static final Set<String> TYPES = Set.of("progress", "observation", "input_required", "failed", "cancelled", "completed");
    static void check(boolean ok) {
        if (!ok) throw new ResponseStatusException(BAD_REQUEST, "INVALID_WORKER_MESSAGE");
    }
    static void consistent(boolean ok) {
        if (!ok) throw new ResponseStatusException(CONFLICT, "WORKER_REVISION_CONFLICT");
    }
    static String id(JsonNode value, String field) {
        String id = value.path(field).textValue();
        check(id != null && id.matches("[A-Za-z0-9_][A-Za-z0-9_.:-]{0,127}"));
        return id;
    }
    static String text(JsonNode value, String field, int max) {
        String s = value.path(field).textValue();
        check(s != null && !s.isBlank() && s.length() <= max);
        return s;
    }
    static void refs(JsonNode scope, JsonNode refs) {
        check(scope.isArray() && refs.isArray() && refs.size() <= 32);
        var unique = new HashSet<String>();
        for (var ref : refs) {
            check(ref.isTextual() && unique.add(ref.textValue()));
            if (!scope.valueStream().anyMatch(ref::equals))
                throw new ResponseStatusException(FORBIDDEN, "WORKER_EVIDENCE_OUT_OF_SCOPE");
        }
    }
    static void schedule(ObjectNode s) { s.put("due", 0); }

    // A lost start response is not proof of non-execution. An early callback
    // is evidence only once a receipt or status binds its job to this delegation.
    static boolean remotePending(JsonNode s) {
        if (!s.has("startIntent") || s.has("startRejected")) return false;
        if (!s.has("jobId")) return true;
        if (s.has("terminalReceipt")) return false;
        return !s.has("terminalSequence") || !s.get("jobId").equals(
            s.path("events").path(s.path("terminalSequence").asText()).at("/event/jobId"));
    }

    static boolean unresolvedCommand(JsonNode row) {
        if (!row.has("pending")) return false;
        // A signed terminal readback resolves the safety of a lost cancel (not
        // whether it caused the stop). It cannot settle a lost start or steer.
        return !"cancel".equals(row.path("commandKinds").path(row.path("pending").asText()).textValue())
            || !row.has("jobId") || !row.has("startIntent") || remotePending(row);
    }

    static void terminalReceipt(ObjectNode s, String state) {
        if (TERMINAL.contains(state) || "already_terminal".equals(state)) {
            s.put("terminalReceipt", state);
            schedule(s);
        }
    }

    static ObjectNode append(ObjectNode s, String type) {
        var history = s.withArray("timeline");
        check(history.size() < ("final".equals(type) ? 256 : 255));
        var entry = history.addObject().put("version", 1).put("type", type).put("cursor", UUID.randomUUID().toString());
        for (var k : List.of("runId","reviewGrantRef","snapshotRef")) entry.set(k, s.required(k));
        s.put("cursor", entry.path("cursor").textValue());
        schedule(s);
        return entry;
    }
    static void progress(ObjectNode s, String status, JsonNode data) {
        if (s.has("outcome") || s.path("timeline").size() >= 192) return;
        var entry = append(s, "progress").put("status", status);
        for (String k : List.of("progress", "total"))
            if (data.path(k).isNumber() && Double.isFinite(data.path(k).doubleValue()) && data.path(k).asDouble() >= 0)
                entry.set(k, data.get(k));
    }

    static ObjectNode accept(ObjectNode s, JsonNode message, JsonNode binding) {
        return accept(s,message,binding,null);
    }

    static ObjectNode accept(ObjectNode s, JsonNode message, JsonNode binding, byte[] original) {
        boolean adaptive = binding.has("decisionProfile");
        if (adaptive) {
            check(original!=null && original.length<=binding.required("maxEventBytes").intValue());
            consistent(binding.get("decisionProfile").equals(s.path("decisionProfile")));
        }
        check(message.path("version").isInt() && message.path("version").intValue() == 1);
        for (String key : List.of("runId", "delegationId"))
            if (!s.required(key).equals(message.path(key))) throw WorkerJournal.missing();
        for (String key : List.of("snapshotRef", "reviewGrantRef"))
            if (message.has(key) && !s.required(key).equals(message.get(key))) throw WorkerJournal.missing();
        String eventId = id(message, "eventId"), job = id(message, "jobId"), type = id(message, "type");
        int seq = message.path("sequence").intValue();
        check(TYPES.contains(type) && message.path("sequence").isInt() && seq > 0 && seq <= binding.path("maxEvents").asInt());
        if (!adaptive) check(message.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= binding.path("maxEventBytes").asInt());
        try { Instant.parse(text(message, "observedAt", 64)); }
        catch (java.time.DateTimeException invalid) { throw new ResponseStatusException(BAD_REQUEST); }
        var data = message.path("data");
        check(data.isObject());
        if (data.has("text")) text(data, "text", 4096);
        if (data.has("evidenceRefs")) refs(s.path("scope"), data.get("evidenceRefs"));
        consistent(s.has("startIntent") && !s.has("startRejected") && (!s.has("jobId") || job.equals(s.path("jobId").asText()))
            && (!s.has("earlyJob") || job.equals(s.path("earlyJob").asText())));
        var ids = s.withObject("/eventIds");
        var events = s.withObject("/events");
        String key = Integer.toString(seq);
        if (ids.has(eventId) || events.has(key)) {
            consistent(ids.path(eventId).asInt() == seq && message.equals(events.path(key).path("event")));
            if (adaptive) consistent(AdaptiveReview.digest(original).equals(events.path(key).path("digest").textValue()));
            return (ObjectNode) events.get(key).get("receipt");
        }
        consistent(!s.has("terminalSequence") || seq < s.path("terminalSequence").asInt());
        if (!s.has("jobId")) s.put("earlyJob", job);
        if (TERMINAL.contains(type)) {
            consistent(!s.has("terminalSequence") && seq > s.path("highest").asInt());
            s.put("terminalSequence", seq);
        }
        ids.put(eventId, seq);
        s.put("highest", Math.max(seq, s.path("highest").asInt()));
        var stored = events.putObject(key);
        if (adaptive) stored.put("digest",AdaptiveReview.digest(original));
        stored.set("event", message.deepCopy());
        if (TERMINAL.contains(type) && (s.has("stop") || s.has("outcome"))) {
            if (s.has("jobId")) s.put("remoteState", type);
            schedule(s);
        }
        advance(s, binding);
        return stored.putObject("receipt").put("eventId", eventId).put("receiptId", UUID.randomUUID().toString())
            .put("disposition", s.has("outcome") ? "late" : seq <= s.path("through").asInt() ? "stored" : "buffered")
            .put("contiguousThrough", s.path("through").asInt());
    }

    static void advance(ObjectNode s, JsonNode binding) {
        if (!s.has("jobId") || s.has("outcome") || s.has("stop")) return;
        consistent(!s.has("earlyJob") || s.get("jobId").equals(s.get("earlyJob")));
        int n = s.path("through").asInt();
        var events = s.path("events");
        while (events.has(Integer.toString(n + 1))) {
            var event = events.get(Integer.toString(++n)).get("event");
            var data = event.path("data");
            String type = event.get("type").textValue();
            if (binding.has("decisionProfile") && ("observation".equals(type) || "completed".equals(type))) {
                // A callback can beat its command ACK. Do not expose the unconfirmed decision.
                if (s.has("pending")) {
                    n--;
                    break;
                }
                AdaptiveReview.index(s,events.get(Integer.toString(n)),binding);
            }
            progress(s, type, data);
            if ("progress".equals(type)) continue;
            var observation = s.withArray("observations").addObject().put("sequence", n).put("type", type);
            for (String k : List.of("text", "evidenceRefs")) if (data.has(k)) observation.set(k, data.get(k));
            if (TERMINAL.contains(type)) s.put("remoteState", type);
            s.put("wake", n);
            schedule(s);
        }
        s.put("through", n);
        if (n < s.path("highest").asInt()) {
            if (!s.has("gapUntil")) s.put("gapUntil", Instant.now().getEpochSecond() + binding.path("gapSeconds").asInt());
            schedule(s);
        } else s.remove(List.of("gapUntil", "gapRequested"));
    }

    // This is a scheduling hint, not evidence or permission to execute a command.
    static boolean needsManagerDecision(JsonNode s, JsonNode binding) {
        if (!"running".equals(s.path("remoteState").asText()) || s.has("pending") || s.has("gapUntil")
            || s.has("terminalSequence") || s.has("terminalReceipt") || s.has("stop") || s.has("outcome")
            || s.path("steers").asInt() >= binding.path("maxSteers").asInt()) return false;
        var event = s.path("events").path(s.path("wake").asText()).path("event");
        var data = event.path("data");
        String command = data.path("respondingToCommandId").textValue();
        boolean observation = "observation".equals(event.path("type").asText()) && data.path("decisionRequired").isBoolean()
            && data.path("decisionRequired").booleanValue();
        boolean clarified = s.has("parentGoalId") && "input_required".equals(event.path("type").asText())
            && s.path("wake").equals(s.path("clarifiedSequence"));
        if ((!observation && !clarified) || command == null || !command.equals(s.path("lastAppliedCommand").textValue())) return false;
        var receipt = s.path("receipts").path(command);
        return s.has("jobId") && s.get("jobId").equals(event.path("jobId"))
            && s.get("jobId").equals(receipt.path("jobId")) && s.has("jobRevision")
            && s.get("jobRevision").equals(receipt.path("jobRevision"));
    }

    static final class ProposalRevisionConflict extends ResponseStatusException {
        final int currentRevision;
        ProposalRevisionConflict(int currentRevision) {
            super(CONFLICT, "WORKER_PROPOSAL_REVISION_CONFLICT");
            this.currentRevision = currentRevision;
        }
    }

    static ObjectNode propose(ObjectNode s, JsonNode input) {
        String status = id(input, "status");
        check(Set.of("provisional","revised","withdrawn","rejected").contains(status));
        var items = s.withObject("/proposals");
        boolean creating = !input.has("proposalId");
        String proposal = creating ? UUID.randomUUID().toString() : id(input, "proposalId");
        var prior = items.path(proposal);
        int revision = prior.path("revision").asInt();
        consistent(creating ? "provisional".equals(status) && !input.has("expectedRevision")
            : revision > 0 && !"provisional".equals(status) && !"rejected".equals(prior.path("status").asText()));
        var expected = input.path("expectedRevision");
        // Only a known, editable proposal can return a pre-mutation revision hint.
        if (!creating && (!expected.isIntegralNumber() || !expected.canConvertToInt() || expected.intValue() != revision))
            throw new ProposalRevisionConflict(revision);
        var evidence = input.path("evidenceRefs");
        refs(s.path("scope"), evidence);
        check(!evidence.isEmpty() || Set.of("withdrawn","rejected").contains(status));
        for (var ref : evidence) check(s.path("observations").valueStream()
            .anyMatch(o -> o.path("evidenceRefs").valueStream().anyMatch(ref::equals)));
        var entry = append(s, "proposal").put("proposalId", proposal).put("revision", revision + 1)
            .put("status", status).put("summary", text(input, "summary", 4096));
        entry.set("evidenceRefs", evidence.deepCopy());
        items.set(proposal, entry.deepCopy());
        return entry;
    }

    static boolean complete(JsonNode s) {
        return "completed".equals(s.path("remoteState").asText()) && s.has("terminalSequence")
            && "completed".equals(s.path("events").path(s.path("terminalSequence").asText()).at("/event/type").asText())
            && s.path("through").asInt() == s.path("terminalSequence").asInt()
            && s.path("coveredThrough").asInt() == s.path("through").asInt()
            && s.path("coverage").size() > 0 && s.path("coverage").size() == s.path("scope").size()
            && !s.has("pending") && !s.has("stop") && s.path("segmentWake").asInt() >= s.path("wake").asInt();
    }

    static void finish(ObjectNode s, String result, String summary, JsonNode binding) {
        if (s.has("outcome")) return;
        if ("completed".equals(result) && !complete(s)) result = "partial";
        var out = append(s, "final").put("status", result);
        if (summary != null && !summary.isBlank()) out.put("summary", summary.substring(0, Math.min(summary.length(),4096)));
        out.set("coverage", s.has("coverage") ? s.get("coverage") : s.arrayNode());
        var gaps = out.putArray("gaps");
        if (!"completed".equals(result)) gaps.add(s.path("stop").asText("Review incomplete"));
        var latest = out.putArray("proposals");
        for (var proposal : s.path("proposals"))
            latest.addObject().put("id", proposal.get("proposalId").textValue()).set("revision", proposal.get("revision"));
        s.put("outcome", result).put("purge", Instant.now().getEpochSecond() + binding.path("retentionSeconds").asLong());
    }
}
