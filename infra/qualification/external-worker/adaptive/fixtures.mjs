/** CR-01 offline inputs only. No deployed URL, credentials or live identifiers. */
import { createHash, createHmac } from "node:crypto";
import { pathToFileURL } from "node:url";

export const digest = body => "sha256:" + createHash("sha256").update(body, "utf8").digest("hex");
const epoch = Date.parse("2026-01-01T00:00:00Z");
export const time = seconds => new Date(epoch + seconds * 1000).toISOString();
export const fixtureKey = sender => "public-offline-cr01-vector-not-a-key-" + sender;

function wire(sender, path, nonce, sent, body) {
  const timestamp = String(Math.floor(Date.parse(sent) / 1000));
  const hash = digest(body).slice(7);
  const signature = createHmac("sha256", fixtureKey(sender))
    .update(["POST", path, timestamp, nonce, hash].join("\n")).digest("base64url");
  return {path, headers: {"X-LoomAI-Key-Id": "fixture-" + sender, "X-LoomAI-Timestamp": timestamp,
    "X-LoomAI-Nonce": nonce, "X-LoomAI-Signature": signature}, body};
}

function routeCases(route) {
  const chat = route === "chat";
  const scope = {
    profile: "adaptive.v1", route, tenant: "t-test", customer: "customer-test", owner: "owner-test",
    product: "product-" + route, deploymentId: "dep-fixture", releaseId: "rel-fixture",
    applicationSubject: "app:fixture", specialistId: "repository-review", bindingId: "test-binding",
    bindingRevision: 2, producer: "fixture-runtime", audience: "fixture-receiver",
    admissionSlot: "slot-" + route, reviewGrantRef: "grant-" + route, snapshotRef: "snapshot-" + route,
    requestDigest: digest("request-" + route), selectionDigest: digest("approved-selection-" + route),
    executionCutoff: time(300), deliveryCutoff: time(360), consentExpiry: time(380)
  };
  const link = {runId: "run-" + route, delegationId: "delegation-" + route, jobId: "job-" + route,
    ...(chat ? {conversationId: "conv-test", parentWorkId: "parent-test", assignmentId: "assignment-test"} : {})};
  const messages = [];
  const cases = [];
  const add = (name, sender, type, payload, at = 305, options = {}) => {
    const path = "/offline/cr01/" + route + "/" + type;
    const value = {scope: {...scope, ...options.scope}, correlation: options.link ?? link, payload};
    const nonce = "offline-cr01-" + route + "-" + String(messages.length).padStart(4, "0");
    const body = (options.encode ?? JSON.stringify)(value);
    messages.push({name, ...wire(sender, path, nonce, time(at), body)});
    return messages.at(-1);
  };
  const scenario = (name, steps, setup = {}) => cases.push({name, setup, steps: steps.map(
    ([message, expected, at, revoked = false]) => ({message, expected, receivedAt: time(at), revoked}))});

  // Test-only time profile; not the live 148-second worker settings.
  const quote = (base, optional, micros = 300000) => ({base, optional, workerMicros: micros,
    executionSeconds: 60, overheadSeconds: 40, steers: base + optional,
    writes: 1 + base + optional, executions: 1 + base + optional,
    maximumMicros: (1 + base + optional) * micros});
  const admission = (name, terms, status, options = {}) =>
    add(name, "receiver", "admission", {quote: terms, holds: status}, 1, {link:{}, ...options});
  const ready = {manager: "held", owner: "held", worker: "held"};
  admission("held", quote(1, 1), ready);
  admission("held-again", quote(1, 1), ready);
  admission("manager-only", quote(1, 1), {manager: "held", owner: "denied", worker: "denied"});
  admission("no-manager", quote(1, 1), {...ready, manager: "denied"});
  admission("worker-denied", quote(1, 1), {...ready, worker: "denied"});
  admission("no-owner", quote(1, 1), {...ready, owner: "denied"});
  admission("uncertain", quote(1, 1), {...ready, worker: "unknown"});
  admission("uncertain-again", quote(1, 1), {...ready, worker: "unknown"});
  admission("denied-after-lookup", quote(1, 1), {...ready, worker: "denied"});
  admission("requoted", quote(1, 0), ready);
  admission("lost", quote(1, 1), {...ready, manager: "released"});
  admission("wrong-slot", quote(1, 1), ready, {scope: {admissionSlot: "another"}});
  admission("underquote", {...quote(1, 1), maximumMicros: 600000}, ready);
  admission("unaffordable", {...quote(1, 1), executionSeconds: 148}, ready);
  admission("six-plus-one", quote(6, 1), ready);
  admission("five-plus-one", {...quote(5, 1), executionSeconds: 30}, ready);
  admission("six-fixed", {...quote(6, 0), executionSeconds: 30}, ready);
  for (const name of ["manager-only","no-manager","no-owner","worker-denied"])
    scenario("partial reservation: " + name, [[name,"HOLD_DENIED",1]]);
  scenario("reconcile the same slot", [
    ["uncertain","FENCED",1],["wrong-slot","SCOPE",1],
    ["requoted","CONFLICT",1],["held","READY",1],["held-again","DUPLICATE",1],["lost","HOLD_DENIED",1]]);
  scenario("only release proven unused holds", [
    ["uncertain","FENCED",1],["uncertain-again","FENCED",1],["denied-after-lookup","HOLD_DENIED",1]]);
  scenario("reservation arithmetic", [
    ["underquote","QUOTE",1],["unaffordable","TIME",1],["six-plus-one","STEERS",1]]);
  for (const name of ["five-plus-one","six-fixed"]) scenario(name, [[name,"READY",1]]);

  const evidenceRefs = ["e-repo"];
  const a = {ref: "a", revision: 1}, b = {ref: "b", revision: 1}, next = {ref: "a", revision: 2};
  const event = (sequence, text, results, decisionOptions) => ({
    eventId: "event-" + sequence, sequence, respondingToCommandId: "cmd-" + sequence, evidenceRefs,
    results, text, decisionRequired: decisionOptions.length > 0, decisionOptions
  });
  const overview = event(1, "Orientation only.", [], ["ADVANCE"]);
  const checkpoint = event(2, "Caf\u00e9: two candidates.", [a,b], ["FOLLOW_UP","FINISH"]);
  const revised = event(3, "a revised; b unchanged.", [next], []);
  const initial = add("orientation", "worker", "observation", overview, 30);
  const prior = add("candidates", "worker", "observation", checkpoint, 100);
  const last = add("revision", "worker", "observation", revised, 175);
  add("changed-event","worker","observation",checkpoint,100,{encode: obj => JSON.stringify(obj) + " "});
  add("oversize","worker","observation",{...checkpoint,text:"\u20ac".repeat(4000)},100);
  const decision = (name, sequence, choice, extra = {}) => {
    const commandId = "cmd-" + (sequence + 1);
    add(name, "runtime", "decision", {commandId, expectedJobRevision: sequence,
      eventId: "event-" + sequence, eventSeq: sequence, choice, ...extra}, sequence === 1 ? 35 : 110);
  };
  const advance = {option: "ADVANCE", evidenceRefs, instruction: "Next approved topic."};
  const follow = {option: "FOLLOW_UP", evidenceRefs, resultRefs: [a], instruction: "Check the batching helper."};
  const finish = {option: "FINISH", evidenceRefs};
  decision("advance",1,advance);
  decision("early",1,finish);
  decision("follow",2,follow);
  decision("finish",2,finish);
  decision("finish-again",2,finish);
  decision("finish-extra",2,{...finish,instruction:"skip"});
  decision("mixed",2,{...follow,workerCapability:"retired"});
  decision("foreign",2,{...follow,evidenceRefs:["other"]});
  decision("stale",2,{...follow,resultRefs:[next]});
  decision("duplicate-ref",2,{...follow,resultRefs:[a,a]});
  decision("substitution",2,follow,{eventId:"event-1"});
  const start = [["orientation","OBSERVED",30],["early","OPTION",35],["advance","DECIDED",35],
    ["oversize","BYTES",100],["candidates","OBSERVED",100],["changed-event","CONFLICT",100]];
  scenario("follow-up uses the current checkpoint", [...start,
    ["finish-extra","SHAPE",110],["mixed","SHAPE",110],["foreign","EVIDENCE",110],
    ["stale","RESULT",110],["duplicate-ref","RESULT",110],["substitution","CORRELATION",110],
    ["follow","DECIDED",110],["finish","CONFLICT",110],["revision","OBSERVED",175]]);
  scenario("finish consumes a write but no paid execution", [...start,["finish","FINISHED",110],
    ["finish-again","DUPLICATE",110],["follow","CONFLICT",110]]);

  const result = (item, source, id, decision, reason) => ({
    ...item, eventId:"event-" + id, eventSeq:id, digest:digest(source.body), decision, reason
  });
  const retained = result(next,last,3,"retain","Confirmed by the second read.");
  const unresolved = result(b,prior,2,"inconclusive","Preloading remains possible.");
  const positive = {kind:"reviewed-outcome.v1", outcomeRevision:1, committedAt:time(299),
    outcome:"completed",terminalSequence:3,results:[retained,unresolved]};
  const negative = {kind:"review-settlement.v1",outcomeRevision:1,committedAt:time(290),
    terminal:false,reason:"unknown_dispatch"};
  const send = (name, payload, at = 305, options) => add(name,"runtime","outcome",payload,at,options);
  const saved = send("complete",positive);
  send("retry",positive,310);
  send("different-bytes", positive,310,{encode: obj => JSON.stringify(obj) + " "});
  send("late",{...positive,committedAt:time(300)});
  send("undeliverable",positive,360);
  send("unknown",negative,291,{link:{}});
  send("resolved",{...positive,outcomeRevision:2});
  send("rebound",{...positive,outcomeRevision:2},305,{link:{...link,runId:"other"}});
  send("failed",{...negative,terminal:true,reason:"failed"});
  send("failed-after",{...negative,outcomeRevision:2,terminal:true,reason:"failed"});
  send("leaky",{...negative,results:[retained]},291);
  send("late-negative",{...negative,terminal:true,reason:"expired",committedAt:time(301)});
  send("gap",{...positive,outcomeRevision:3});
  send("wrong-product",positive,305,{scope:{product:"other-product"}});
  send("wrong-owner",positive,305,{scope:{owner:"other-owner"}});
  send("wrong-subject",positive,305,{scope:{applicationSubject:"app:other"}});
  send("wrong-tenant",positive,305,{scope:{tenant:"t-other"}});
  send("wrong-selection",positive,305,{scope:{selectionDigest:digest("other-selection")}});
  send("wrong-grant",positive,305,{scope:{reviewGrantRef:"grant-other"}});
  send("wrong-route",positive,305,{scope:{route:chat?"direct":"chat"}});
  send("wrong-profile",positive,305,{scope:{profile:"fixed.v1"}});
  send("wrong-slot-outcome",positive,305,{scope:{admissionSlot:"another"}});
  send("wrong-release",positive,305,{scope:{releaseId:"rel-other"}});
  send("unknown-field",{...positive,accepted:true});
  send("wrong-digest",{...positive,results:[{...retained,digest:digest(initial.body)},unresolved]});
  send("missing",{...positive,results:[retained]});
  send("old-ref",{...positive,results:[result(a,prior,2,"retain","Old revision."),unresolved]});
  send("withdraw",{...positive,results:[{...retained,decision:"withdraw"},unresolved]});
  const receipt = {outcomeRevision:1,bodyDigest:digest(saved.body),receiptId:"stored-" + route};
  add("ack","receiver","receipt",receipt,306);
  add("replayed-ack","receiver","receipt",receipt,311);
  add("bad-ack","receiver","receipt",{...receipt,bodyDigest:digest(last.body)},306);
  const expired = {scope:{consentExpiry:time(340)}};
  send("consent-expired",positive,340,expired);
  const prefix = [...start,["follow","DECIDED",110],["revision","OBSERVED",175]];
  scenario("commit, delivery, lost ACK, revocation", [...prefix,["late","COMMIT_CUTOFF",305],
    ["complete","STORED",305],["bad-ack","RECEIPT",306],["ack","CONFIRMED",306],
    ["retry","DUPLICATE",310],["different-bytes","CONFLICT",310],
    ["retry","REVOKED",311,true],["undeliverable","DELIVERY_CUTOFF",360]]);
  scenario("revoke before ACK", [...prefix,["complete","STORED",305],["ack","REVOKED",306,true],
    ["retry","REVOKED",310,true]]);
  scenario("lost ACK after commit", [...prefix,["complete","STORED",305],["retry","DUPLICATE",310],
    ["replayed-ack","CONFIRMED",311]]);
  scenario("short consent", [["consent-expired","DELIVERY_CUTOFF",340]], {consentExpiry:time(340)});
  // The receiver finds the previously unlinked, verified child and its saved history by slot.
  scenario("unknown before child resolves once", [["unknown","FENCED",291],
    ["rebound","CORRELATION",305],["resolved","STORED",305],["failed-after","CONFLICT",306]],
    {reconcileAfterUnknown:prefix.filter(([,status]) => ["OBSERVED","DECIDED"].includes(status))});
  scenario("terminal failure cannot become success", [...prefix,["failed","STORED",305],["resolved","TERMINAL",306]]);
  scenario("terminal success cannot become failure", [...prefix,["complete","STORED",305],
    ["failed-after","TERMINAL",306]]);
  scenario("signed but not authorized", [...prefix,["leaky","SHAPE",291],["wrong-route","SCOPE",305],
    ["late-negative","COMMIT_CUTOFF",305],["gap","REVISION",305],["wrong-tenant","SCOPE",305],
    ["wrong-product","SCOPE",305],["wrong-owner","SCOPE",305],["wrong-subject","SCOPE",305],
    ["wrong-selection","SCOPE",305],["wrong-grant","SCOPE",305],
    ["wrong-profile","SCOPE",305],["wrong-slot-outcome","SCOPE",305],["wrong-release","SCOPE",305],
    ["rebound","CORRELATION",305],["unknown-field","SHAPE",305],["wrong-digest","RESULT",305],
    ["missing","RESULT",305],["old-ref","RESULT",305],["withdraw","CONTRARY",305]]);
  return {scope,link, messages, cases};
}

export function corpus() {
  return {version:"cr01-fixtures.v1",maxEventBytes:8192, routes:["direct","chat"].map(routeCases)};
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.stdout.write(JSON.stringify(corpus()) + "\n");
}
