package com.ai.fabric.runtime.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Offline CR-01 contract assertions, never loaded by the application.
 * Uses the real Runtime signature and strict reader; the state below is a
 * reference receiver for synthetic vectors, not a persistence implementation.
 */
public final class AdaptiveFixtureCheck {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectReader INPUT = WorkerJson.input(JSON);
    private static final Map<String,String> SENDERS = Map.of("observation","worker", "decision","runtime",
        "outcome","runtime", "admission","receiver", "receipt","receiver");
    private static final Set<String> ROLES = Set.of("manager","owner","worker");
    private static final Set<String> REASONS = Set.of("unknown_dispatch","failed","expired","rejected",
        "no_delegation","partial","cancelled","invalid_manager_decision");

    record Vector(String type, JsonNode body, String digest, int size, Instant sent) {}
    record Candidate(int revision, String digest, String eventId, int sequence) {}
    private final Map<String,Vector> messages = new HashMap<>();
    private final JsonNode link, scope;
    private final int maxBytes;

    private static void check(boolean valid, String reason) {
        if (!valid) throw new AssertionError(reason);
    }
    private static boolean fields(JsonNode node, String... names) {
        return node.isObject() && node.size() == names.length && Arrays.stream(names).allMatch(node::hasNonNull);
    }
    private static String digest(byte[] value) throws Exception {
        return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
    }
    private static boolean text(JsonNode n, int limit) {
        return n.isTextual() && !n.asText().isBlank() && n.asText().length() <= limit;
    }

    AdaptiveFixtureCheck(JsonNode fixture, int maxBytes) throws Exception {
        scope = fixture.required("scope");
        link = fixture.required("link");
        this.maxBytes = maxBytes;
        var nonces = new HashSet<String>();
        for (var vector : fixture.required("messages")) {
            var headers = vector.required("headers");
            var path = vector.required("path").textValue();
            String type = path.substring(path.lastIndexOf('/') + 1);
            String sender = SENDERS.get(type);
            String nonce = headers.required("X-LoomAI-Nonce").textValue();
            String ts = headers.required("X-LoomAI-Timestamp").textValue();
            check(sender != null && path.equals("/offline/cr01/" + scope.required("route").asText() + "/" + type)
                && ("fixture-" + sender).equals(headers.required("X-LoomAI-Key-Id").textValue())
                && nonces.add(nonce) && nonce.matches("[a-zA-Z0-9_-]{16,128}"), "transport identity");
            String body = vector.required("body").textValue();
            byte[] bytes = body.getBytes(UTF_8);
            String key = "public-offline-cr01-vector-not-a-key-" + sender;
            String signature = headers.required("X-LoomAI-Signature").textValue();
            check(WorkerChannel.signature(key,path,ts,nonce,bytes).equals(signature)
                && !WorkerChannel.signature(key,path,ts,nonce,(body+" ").getBytes(UTF_8)).equals(signature),
                "signature or byte integrity");
            var message = new Vector(type, INPUT.readTree(bytes), digest(bytes), bytes.length,
                Instant.ofEpochSecond(Long.parseLong(ts)));
            check(messages.putIfAbsent(vector.required("name").textValue(), message) == null, "duplicate vector");
        }
    }

    // One receiver per admission slot. Result kind never selects a different stream.
    final class Slot {
        final ObjectNode authorized = scope.deepCopy();
        final Map<Integer,Vector> events = new HashMap<>(), commands = new HashMap<>(), outcomes = new HashMap<>();
        final Map<String,Candidate> candidates = new HashMap<>();
        boolean terminal, closed;
        int executions = 1; // The orientation in the decision scenarios follows one START.
        JsonNode quote;
        final Set<String> held = new HashSet<>(), uncertain = new HashSet<>();
        String reservation, receiptId;

        String apply(Vector v, Instant received, boolean revoked) {
            var body = v.body();
            if (!fields(body,"scope","correlation","payload")) return "SHAPE";
            if (!authorized.equals(body.path("scope"))) return "SCOPE";
            if (received.isBefore(v.sent()) || received.isAfter(v.sent().plusSeconds(300))) return "TIME";
            if (revoked) return "REVOKED";
            var p = body.path("payload");
            if (v.type().equals("outcome") || v.type().equals("receipt")) {
                for (String cutoff : List.of("deliveryCutoff", "consentExpiry"))
                    if (!received.isBefore(Instant.parse(authorized.required(cutoff).asText()))) return "DELIVERY_CUTOFF";
            } else if (!received.isBefore(Instant.parse(authorized.required("executionCutoff").asText()))) return "TIME";
            boolean unknown = "review-settlement.v1".equals(p.path("kind").asText())
                && "unknown_dispatch".equals(p.path("reason").asText()) && !p.path("terminal").asBoolean();
            if (!link.equals(body.path("correlation")) && !((unknown || v.type().equals("admission")) && body.path("correlation").isObject()
                    && body.path("correlation").isEmpty() && outcomes.isEmpty() && events.isEmpty())) return "CORRELATION";
            return switch (v.type()) {
                case "admission" -> admission(v,p);
                case "observation" -> observe(v,p);
                case "decision" -> decide(v,p);
                case "outcome" -> outcome(v,p);
                case "receipt" -> {
                    if (!fields(p,"outcomeRevision","bodyDigest","receiptId") || !text(p.path("receiptId"),128)) yield "SHAPE";
                    var prior = outcomes.get(p.path("outcomeRevision").intValue());
                    if (prior == null || !prior.digest().equals(p.path("bodyDigest").textValue())) yield "RECEIPT";
                    String id = p.required("receiptId").asText();
                    if (receiptId != null && !receiptId.equals(id)) yield "RECEIPT";
                    receiptId = id;
                    yield "CONFIRMED";
                }
                default -> throw new AssertionError("unknown message");
            };
        }

        String admission(Vector v, JsonNode p) {
            var q = p.path("quote");
            var holds = p.path("holds");
            if (!fields(p,"quote","holds") || !fields(holds,"manager","owner","worker")
                    || !fields(q,"base","optional","workerMicros","executionSeconds","overheadSeconds","steers",
                        "writes","executions","maximumMicros")) return "SHAPE";
            for (var field : q) if (!field.isInt() || field.intValue() < 0) return "QUOTE";
            int base = q.path("base").intValue(), optional = q.path("optional").intValue();
            if (base < 1 || base > 6 || optional > 1 || base + optional > 6) return "STEERS";
            int calls = 1 + base + optional;
            if (q.path("steers").intValue() != calls - 1 || q.path("writes").intValue() != calls
                    || q.path("executions").intValue() != calls || q.path("workerMicros").intValue() != 300000
                    || q.path("maximumMicros").intValue() != calls * 300000) return "QUOTE";
            long seconds = calls * q.path("executionSeconds").longValue() + q.path("overheadSeconds").longValue();
            if (!v.sent().plusSeconds(seconds).isBefore(Instant.parse(scope.required("executionCutoff").asText()))) return "TIME";
            // One slot, one frozen quote. This synthetic profile allows compensation
            // only for confirmed unused holds before START. Unknown is not denial.
            if (quote != null && !q.equals(quote)) return "CONFLICT";
            quote = q;
            for (String role : ROLES) {
                String status = holds.required(role).textValue();
                if ("unknown".equals(status)) { uncertain.add(role); continue; }
                uncertain.remove(role);
                if ("held".equals(status)) held.add(role);
                else if ("denied".equals(status) || "released".equals(status)) held.remove(role);
                else throw new AssertionError("unrecognized hold");
            }
            if (!uncertain.isEmpty()) return "FENCED";
            if (!held.equals(ROLES)) {
                if (reservation == null) held.clear();
                return "HOLD_DENIED";
            }
            if (reservation != null) return reservation.equals(v.digest()) ? "DUPLICATE" : "CONFLICT";
            reservation = v.digest();
            return "READY";
        }

        String observe(Vector v, JsonNode p) {
            if (v.size() > maxBytes) return "BYTES";
            if (!fields(p,"eventId","sequence","respondingToCommandId","evidenceRefs","results","text",
                    "decisionRequired","decisionOptions") || !text(p.path("text"),4096)) return "SHAPE";
            int seq = p.path("sequence").intValue();
            if (events.containsKey(seq)) return events.get(seq).digest().equals(v.digest()) ? "DUPLICATE" : "CONFLICT";
            if (closed || seq != events.size()+1 || seq > 1 && !commands.containsKey(seq-1)
                    || !("cmd-"+seq).equals(p.path("respondingToCommandId").textValue())) return "CORRELATION";
            check(p.path("results").isArray() && p.path("results").size() <= 2, "invalid fixture results");
            for (var result : p.path("results")) {
                String ref = result.required("ref").textValue();
                var prior = candidates.get(ref);
                int revision = result.required("revision").intValue();
                check(revision == (prior == null ? 1 : prior.revision()+1), "revision gap");
                candidates.put(ref,new Candidate(revision,v.digest(),p.required("eventId").textValue(),seq));
            }
            events.put(seq,v);
            closed = !p.path("decisionRequired").asBoolean();
            return "OBSERVED";
        }

        String decide(Vector v, JsonNode p) {
            if (!fields(p,"commandId","expectedJobRevision","eventId","eventSeq","choice")) return "SHAPE";
            int seq = p.path("eventSeq").intValue();
            if (commands.containsKey(seq)) return commands.get(seq).digest().equals(v.digest()) ? "DUPLICATE" : "CONFLICT";
            if (closed || seq != events.size() || seq != p.path("expectedJobRevision").intValue()
                    || !("cmd-"+(seq+1)).equals(p.path("commandId").textValue())) return "CORRELATION";
            var observation = events.get(seq).body().required("payload");
            if (!observation.required("eventId").equals(p.path("eventId"))) return "CORRELATION";
            var choice = p.path("choice");
            String option = choice.path("option").asText();
            if (observation.path("decisionOptions").valueStream().noneMatch(o -> o.asText().equals(option))) return "OPTION";
            if (!observation.required("evidenceRefs").equals(choice.path("evidenceRefs"))
                    || choice.path("evidenceRefs").isEmpty()) return "EVIDENCE";
            boolean valid = switch (option) {
                case "ADVANCE" -> fields(choice,"option","evidenceRefs","instruction");
                case "FINISH" -> fields(choice,"option","evidenceRefs");
                case "FOLLOW_UP" -> fields(choice,"option","evidenceRefs","instruction","resultRefs");
                default -> false;
            };
            if (!valid || choice.has("instruction") && !text(choice.path("instruction"),2048)) return "SHAPE";
            if (choice.has("resultRefs")) {
                var refs = choice.path("resultRefs");
                if (!refs.isArray() || refs.isEmpty() || refs.size() > 2 || refs.valueStream().distinct().count() != refs.size()
                        || refs.valueStream().anyMatch(ref -> observation.path("results").valueStream().noneMatch(ref::equals)))
                    return "RESULT";
            }
            commands.put(seq,v);
            if ("FINISH".equals(option)) { closed = true; return "FINISHED"; }
            executions++;
            return "DECIDED";
        }

        String outcome(Vector v, JsonNode p) {
            boolean positive = "reviewed-outcome.v1".equals(p.path("kind").textValue());
            if (positive ? !fields(p,"kind","outcomeRevision","committedAt","outcome","terminalSequence","results")
                    : !"review-settlement.v1".equals(p.path("kind").textValue())
                      || !fields(p,"kind","outcomeRevision","committedAt","terminal","reason")) return "SHAPE";
            Instant commit = Instant.parse(p.path("committedAt").textValue());
            if (!commit.isBefore(Instant.parse(authorized.required("executionCutoff").asText()))
                    || commit.isAfter(v.sent())) return "COMMIT_CUTOFF";
            int revision = p.path("outcomeRevision").intValue();
            if (outcomes.containsKey(revision)) return outcomes.get(revision).digest().equals(v.digest()) ? "DUPLICATE" : "CONFLICT";
            if (terminal) return "TERMINAL";
            if (revision != outcomes.size()+1) return "REVISION";
            if (positive) {
                if (!closed || !"completed".equals(p.path("outcome").textValue())
                        || p.path("terminalSequence").intValue() != events.size()) return "INCOMPLETE";
                var remaining = new HashSet<>(candidates.keySet());
                if (!p.path("results").isArray()) return "SHAPE";
                for (var item : p.path("results")) {
                    String ref = item.path("ref").textValue();
                    if (!remaining.remove(ref)) return "RESULT";
                    var expected = candidates.get(ref);
                    if (item.path("revision").intValue() != expected.revision()
                            || !expected.eventId().equals(item.path("eventId").textValue())
                            || expected.sequence() != item.path("eventSeq").intValue()
                            || !expected.digest().equals(item.path("digest").textValue())) return "RESULT";
                    // No validated contrary observation exists in this fixture.
                    if ("withdraw".equals(item.path("decision").textValue())) return "CONTRARY";
                    if (!fields(item,"ref","revision","eventId","eventSeq","digest","decision","reason")
                            || !Set.of("retain","inconclusive").contains(item.path("decision").asText())
                            || !text(item.path("reason"),240)) return "SHAPE";
                }
                if (!remaining.isEmpty()) return "RESULT";
            } else if (!p.path("terminal").isBoolean() || !REASONS.contains(p.path("reason").asText())
                    || p.path("terminal").booleanValue() == "unknown_dispatch".equals(p.path("reason").asText())) {
                return "SHAPE";
            }
            terminal = positive || p.path("terminal").booleanValue();
            outcomes.put(revision,v);
            return terminal ? "STORED" : "FENCED";
        }
    }

    private int run(JsonNode scenario) {
        Slot s = new Slot();
        var setup = scenario.required("setup");
        if (setup.has("consentExpiry")) s.authorized.set("consentExpiry",setup.required("consentExpiry"));
        int count = 0;
        for (var step : scenario.required("steps")) {
            String name = step.required("message").asText();
            String got = s.apply(messages.get(name),Instant.parse(step.required("receivedAt").asText()),
                step.required("revoked").asBoolean());
            check(step.required("expected").asText().equals(got),
                scenario.path("name").asText() + " / " + name + ": " + got);
            if (messages.get(name).type().equals("admission")) {
                if (got.equals("FENCED")) check(s.reservation == null && s.held.equals(Set.of("manager","owner"))
                    && s.uncertain.equals(Set.of("worker")), "uncertain reservation lost");
                if (got.equals("HOLD_DENIED") && s.reservation == null)
                    check(s.held.isEmpty() && s.uncertain.isEmpty(), "unreconciled unused hold");
                if (got.equals("READY") || got.equals("DUPLICATE"))
                    check(s.held.size() == 3 && s.uncertain.isEmpty(), "missing or duplicate holds");
            }
            count++;
            if (name.equals("unknown") && setup.has("reconcileAfterUnknown")) {
                // Only a verified saved child history may resolve the unknown slot.
                for (var entry : setup.required("reconcileAfterUnknown")) {
                    var historical = messages.get(entry.required(0).asText());
                    check(entry.required(1).asText().equals(s.apply(historical,historical.sent(),false)), "history mismatch");
                }
            }
        }
        if (s.commands.containsKey(2)) {
            boolean finish = "FINISH".equals(s.commands.get(2).body().at("/payload/choice/option").asText());
            check(s.commands.size() == 2 && s.executions == (finish ? 2 : 3), "extra command or paid execution");
        }
        return count;
    }

    public static void main(String[] args) throws Exception {
        byte[] bytes = System.in.readAllBytes();
        JsonNode file = INPUT.readTree(bytes);
        check("cr01-fixtures.v1".equals(file.path("version").asText()),"wrong corpus version");
        var routes = new HashSet<>(List.of("direct","chat"));
        for (var route : file.required("routes")) {
            String name = route.at("/scope/route").asText();
            check(routes.remove(name) && "adaptive.v1".equals(route.at("/scope/profile").textValue()), "wrong route/profile");
            var harness = new AdaptiveFixtureCheck(route,file.required("maxEventBytes").intValue());
            int count = 0;
            for (var scenario : route.required("cases")) count += harness.run(scenario);
            System.out.printf("%s: %d signatures, %d cases, %d checks%n",name,harness.messages.size(),route.path("cases").size(),count);
        }
        check(routes.isEmpty(),"missing route");
        String hash = digest(bytes);
        System.out.println(hash);
        check(args.length == 1 && hash.equals(args[0]), "supply the reviewed corpus SHA-256; check for drift");
    }
}
