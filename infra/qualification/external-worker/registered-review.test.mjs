import { test } from "node:test";
import { createHash } from "node:crypto";
import assert from "node:assert/strict";
import { checkAutonomousReview, checkAutonomousSourceSteps, checkConnectedReview, checkReopenedFindings, checkReviewReport, explorationByTopic, reviewImport, reviewPreflight, reviewWorkflow } from "./registered-review.mjs";

test("reopened reports separate persisted fragments from missing data or stale history", () => {
  const item = {impact: "Lists stall.", reason: "No limit.", recommendation: "Page results.", verify: "Load test."};
  const {report: saved, consent} = studioReview(["SK_LIB_PERFORMANCE"]);
  saved.sourceUpdates[1].findings = [item, {...item, impact: "A bottl", verify: ""}];
  const reopened = structuredClone(saved);
  assert.deepEqual(checkReopenedFindings(saved, reopened, consent), {checked: 8, incomplete: [
    {topic: "SK_LIB_PERFORMANCE", index: 1, field: "impact"}, {topic: "SK_LIB_PERFORMANCE", index: 1, field: "verify"},
  ]});
  assert.throws(() => checkReopenedFindings(saved, {...reopened, ref: "prior"}, consent), /different review/);
  assert.throws(() => checkReopenedFindings(saved, {...reopened, reviewAreas: ["RELIABILITY"]}, consent), /selection changed/);
  assert.throws(() => checkReopenedFindings(saved, {...reopened, timeline: []}, consent), /assessment changed/);
  reopened.sourceUpdates[1].findings[0].reason = "Not the same.";
  assert.throws(() => checkReopenedFindings(saved, reopened, consent), /findings changed/);
});

test("history retains method receipts and distinguishes evidence from a defect", () => {
  const finding = {title: "Build check", evidenceKind: "CI_DEFINITION", effectiveness: "unverified",
    reason: "The workflow defines a packaging check."};
  const {report, consent} = studioReview(["SK_LIB_CONTROLS"]);
  Object.assign(report.sourceUpdates[1], {effectiveness: "unverified", findings: [finding]});
  assert.deepEqual(checkReopenedFindings(report, structuredClone(report), consent), {checked: 0, incomplete: []});
  assert.throws(() => checkReopenedFindings(report, {...report, deliveredMethods: []}, consent), /methods changed/);
  assert.throws(() => checkReopenedFindings(report, {...report, selectionDigest: "other"}, consent), /digest changed/);
  for (const edit of [{priority: "high"}, {service: "Release engineering"}, {confidence: "high"},
    {effectiveness: "verified"}, {evidenceKind: null}, {reason: ""}]) {
    const bad = structuredClone(report);
    Object.assign(bad.sourceUpdates[1].findings[0], edit);
    assert.throws(() => checkReopenedFindings(bad, structuredClone(bad), consent));
  }
});

function connectedFixture() {
  const pin = {provider: "GITHUB", repository: "example/review", revision: "a".repeat(40), repositoryId: "approved"};
  const report = {ref: "new", jobState: "completed", outcome: "completed", evidenceIds: ["approved"], source: pin,
    evidence: {ref: "approved"},
    sourceUpdates: ["OVERVIEW", "PERFORMANCE", "RELIABILITY"].map(topic => ({
      topic, paths: ["src/orders.ts"], reviewedLines: 4, eligibleFiles: 30, revision: pin.revision,
      findings: [{path: "src/orders.ts", line: 2}]})),
    timeline: [{type: "proposal", proposalId: "p", revision: 1},
      {type: "final", status: "completed", summary: "Check paging", gaps: [], coverage: ["ref"],
        proposals: [{id: "p", revision: 1}]}]};
  const trace = {startedRef: "new", priorRefs: [], writes: ["start"], ownerQuestions: 0};
  return {pin, report, trace};
}

function nativeFixture(areas) {
  const {pin, report, trace} = connectedFixture();
  pin.branch = "main";
  report.reviewAreas = areas;
  report.sourceUpdates = ["OVERVIEW", ...areas].map(topic => ({...structuredClone(report.sourceUpdates[0]), topic}));
  report.codexSnapshot = createHash("sha256").update(JSON.stringify(["repository-native-checkout-v2",
    pin.repositoryId, pin.provider, pin.repository, pin.branch, pin.revision])).digest("hex");
  const consent = {...trace, approveNativeCheckout: true, approvedCodexSnapshot: report.codexSnapshot,
    approvedAreas: [...report.reviewAreas]};
  for (const step of report.sourceUpdates) {
    delete step.reviewedLines;
    delete step.eligibleFiles;
    step.focus = [1];
    step.findings[0].file = 1;
  }
  Object.assign(report.sourceUpdates[0], {focus: [], paths: [], findings: []});
  return {pin, report, trace, consent};
}

const sha = text => createHash("sha256").update(text).digest("hex");
function studioReview(areas = ["SK_LIB_PERFORMANCE", "SK_LIB_RELIABILITY"]) {
  const {pin, report, trace, consent} = nativeFixture(areas);
  const markdown = areas.map(area => ["---", "id: " + area.slice(3), "name: Example", "category: Data",
    "description: Compare calls", "service: Engineering", "---", "## Objective", "Assess repeated work.",
    "## Instructions", "Trace the call path.", "## Findings", "Cite the observation.", ""].join("\n"));
  consent.approvedStudioMethods = areas.map((area, i) => ({area, name: "Example", category: "Data",
    description: "Compare calls", service: "Engineering", digest: sha(markdown[i])}));
  consent.approvedSelectionDigest = sha(JSON.stringify(markdown));
  report.selectionDigest = consent.approvedSelectionDigest;
  report.skills = structuredClone(consent.approvedStudioMethods);
  report.deliveredMethods = report.skills.map(({area, digest}) =>
    [area, "studio-" + area.slice(3).toLowerCase().split("_").join("-"), "1", digest].join(":"));
  return {pin, report, trace, consent};
}

test("Studio receipt order, identifiers and bytes must match independently frozen Markdown", () => {
  const {pin, report, consent} = studioReview(["SK_CACHE_POLICY", "SK_LIB_PERFORMANCE", "SK_RENDER_BUDGET"]);
  const [first, second, last] = report.deliveredMethods;
  for (const deliveredMethods of [undefined, [], [last, second, first], [first, second], [first, first, last],
    [first.replace(":1:", ":2:"), second, last], [first.slice(0,-64) + "0".repeat(64), second, last]]) {
    assert.throws(() => checkConnectedReview({...report, deliveredMethods}, pin, consent), /skill receipt/);
  }
  assert.throws(() => checkReviewReport(report, "SOURCE", consent.approvedAreas), /native checkout/);
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedStudioMethods: undefined}), /Studio metadata/);
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approveNativeCheckout: false}), /native checkout/);
  const changed = structuredClone(report);
  changed.skills[0].digest = "0".repeat(64);
  changed.deliveredMethods[0] = first.slice(0,-64) + changed.skills[0].digest;
  assert.throws(() => checkConnectedReview(changed, pin, consent), /Studio metadata/);
  assert.throws(() => checkReopenedFindings(report, changed, consent), /methods changed/);
  assert.throws(() => checkReopenedFindings(report, {...report, skills: changed.skills}, consent), /metadata changed/);
  assert.throws(() => checkReopenedFindings(changed, structuredClone(changed), consent), /Studio metadata/);
});

test("report or history cannot supply its own authorization or use a retired deployment map", () => {
  const {pin, report, consent} = studioReview();
  checkAutonomousReview(report, "SOURCE", consent);
  assert.throws(() => checkReopenedFindings(report, structuredClone(report)), /native checkout/);
  assert.throws(() => checkReopenedFindings(report, structuredClone(report), {...consent, startedRef: "another"}), /different review/);
  for (const digest of [undefined, "", "0".repeat(64), "A".repeat(64), "a".repeat(63)]) {
    const changed = {...report, selectionDigest: digest};
    assert.throws(() => checkConnectedReview(changed, pin, consent), /selection digest/);
    assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedSelectionDigest: digest}), /selection digest/);
    assert.throws(() => checkReopenedFindings(changed, structuredClone(changed), consent), /selection digest/);
    if (digest !== "0".repeat(64))
      assert.throws(() => checkConnectedReview(changed, pin, {...consent, approvedSelectionDigest: digest}), /selection digest/);
  }
  const reversed = studioReview([...consent.approvedAreas].reverse());
  assert.notEqual(reversed.consent.approvedSelectionDigest, consent.approvedSelectionDigest);
  assert.throws(() => checkConnectedReview({...report, selectionDigest: reversed.report.selectionDigest}, pin, consent));
  assert.throws(() => checkConnectedReview({...report, methodDigest: report.selectionDigest}, pin, consent), /retired/);
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedMethodDigest: report.selectionDigest}), /retired/);
  for (const areas of [["PERFORMANCE"], ["SK_CACHE_POLICY", "PERFORMANCE"]]) {
    const old = studioReview(areas);
    assert.throws(() => checkConnectedReview(old.report, old.pin, old.consent), /invalid source selection/);
  }
});

test("every reserved library topic is accepted only as a selected Studio skill", () => {
  const ids = ["PERFORMANCE", "RELIABILITY", "MAINTAINABILITY", "DEVOPS", "ARCHITECTURE", "CONTROLS",
    "SQL_QUERIES", "REQUEST_LATENCY", "CODE_SIZE", "FRONTEND_WEIGHT", "DELIVERY_PIPELINE",
    "LIVE_FUNCTIONS", "FEATURE_GAPS", "API_CONTRACTS", "CRITICAL_FLOW", "DATA_INTEGRITY", "BUSINESS_RULES",
    "TEST_GAPS", "AI_CODE_CLEANUP", "ERROR_RECOVERY", "OBSERVABILITY", "ENV_CONFIG", "INTEGRATIONS",
    "AI_QUALITY", "PAYMENTS", "RESOURCE_COST"];
  for (const id of ids) {
    const {report, pin, consent} = studioReview(["SK_LIB_" + id]);
    assert.deepEqual(checkConnectedReview(report, pin, consent), {citedFiles: 1});
    const bare = studioReview([id]);
    assert.throws(() => checkConnectedReview(bare.report, bare.pin, bare.consent), /invalid source selection/);
    const alias = studioReview(["SK_" + id]);
    assert.throws(() => checkConnectedReview(alias.report, alias.pin, alias.consent), /invalid Studio identifier/);
  }
});

test("Studio metadata is ordered, bounded and separate from method content", () => {
  for (const area of ["SK_A", "SK_BAD1", "SK_A__B", "SK_SK_OTHER", "SK_PERFORMANCE", "SK_OVERVIEW",
    "SK_" + "A".repeat(29)]) {
    const {pin, report, consent} = studioReview([area]);
    assert.throws(() => checkConnectedReview(report, pin, consent), /invalid Studio identifier/);
  }
  for (const areas of [["SK_AB", "SK_AB"], ["PERFORMANCE", "SK_AB", "SK_AC", "SK_AD", "SK_AE", "SK_AF", "SK_AG"]]) {
    const {pin, report, consent} = studioReview(areas);
    assert.throws(() => checkConnectedReview(report, pin, consent), /invalid source selection/);
  }
  const {pin, report, consent} = studioReview(["SK_AB", "SK_" + "A".repeat(28)]);
  checkConnectedReview(report, pin, consent);
  report.skills.reverse();
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedStudioMethods: report.skills}), /selected topics/);
  report.skills.reverse()[0].markdown = "Not owner metadata";
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedStudioMethods: report.skills}), /metadata only/);
});

test("a six-skill package has one ordered selection with no duplicate start or seventh steer", () => {
  const topics = ["SK_LIB_PAYMENTS", "SK_DATA_INTEGRITY_CHECK", "SK_LIB_RELIABILITY", "SK_LIB_LIVE_FUNCTIONS",
    "SK_LIB_SQL_QUERIES", "SK_LIB_ERROR_RECOVERY"];
  const {pin, report, consent} = studioReview(topics);
  assert.deepEqual(checkConnectedReview(report, pin, consent), {citedFiles: 1});
  assert.throws(() => checkConnectedReview(report, pin, {...consent, writes: ["start", "start"]}), /duplicate start/);
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedAreas: topics.slice(0, 5)}), /owner selection/);
  assert.throws(() => checkConnectedReview({...report, deliveredMethods: [...report.deliveredMethods].reverse()},
    pin, consent), /skill receipt/);
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedAreas: [...topics, "SK_API_CONTRACTS_CHECK"]}),
    /invalid source selection/);
});

test("native reviews require explicit checkout consent and report citations, not invented reads", () => {
  const {pin, report, trace, consent} = studioReview();
  assert.deepEqual(checkConnectedReview(report, pin, consent), {citedFiles: 1});
  assert.throws(() => checkConnectedReview(report, pin, trace));
  assert.throws(() => checkConnectedReview(report, {...pin, branch: "other"}, consent));
  assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedCodexSnapshot: "0".repeat(64)}));
  assert.throws(() => checkConnectedReview({...report, codexSnapshot: "0".repeat(64)}, pin, consent));
  const noProposal = {...report, timeline: report.timeline.slice(1)};
  assert.deepEqual(checkAutonomousSourceSteps(noProposal, pin, consent), {citedFiles: 1});
  assert.throws(() => checkConnectedReview(noProposal, pin, consent), /missing owner recommendation/);
  for (const change of [{paths: []}, {focus: [2]}, {reviewedLines: 90}, {revision: "b".repeat(40)}]) {
    const copy = structuredClone(report);
    Object.assign(copy.sourceUpdates[1], change);
    assert.throws(() => checkConnectedReview(copy, pin, consent));
  }
  for (const change of [{line: 0}, {file: 2}, {path: "../elsewhere"}]) {
    const copy = structuredClone(report);
    const step = copy.sourceUpdates[1];
    Object.assign(step.findings[0], change);
    step.paths = [step.findings[0].path];
    assert.throws(() => checkConnectedReview(copy, pin, consent));
  }
});

function recheckFixture(topic = "SK_LIB_DEVOPS") {
  const {pin, report, consent} = studioReview([topic]);
  const verification = {baseline: "b".repeat(40), target: pin.revision, repository: pin.repository,
    topic, path: "tools/build.sh", line: 12, journey: "journal", work: 10, step: "s1", note: 2};
  consent.approvedRecheck = {productId: "product", verification};
  Object.assign(report, {archived: false, ...structuredClone(consent.approvedRecheck)});
  Object.assign(report.sourceUpdates[1], {paths: ["tools/release.sh"], findings: [],
    verification: {outcome: "supported", path: "tools/release.sh", line: 27, reason: "The failed build now stops release."}});
  return {pin, report, consent};
}

test("a cited recheck reports the worker verdict, never an accepted repair", () => {
  for (const outcome of ["supported", "still-open", "inconclusive"]) {
    const {pin, report, consent} = recheckFixture();
    report.sourceUpdates[1].verification.outcome = outcome;
    report.timeline.at(-1).summary = "Fixed";
    assert.deepEqual(checkConnectedReview(report, pin, consent), {citedFiles: 1, verdict: outcome});
    const reopened = structuredClone(report);
    checkReopenedFindings(report, reopened, consent);
    reopened.verification.note++;
    assert.throws(() => checkReopenedFindings(report, reopened, consent), /changed recheck evidence/);
  }
});

test("an ordinary review without findings verifies no change", () => {
  const {pin, report, consent} = studioReview(["SK_LIB_DEVOPS"]);
  Object.assign(report.sourceUpdates[1], {paths: [], focus: [], findings: []});
  assert.deepEqual(checkConnectedReview(report, pin, consent), {citedFiles: 0});
  consent.approvedRecheck = recheckFixture().consent.approvedRecheck;
  assert.throws(() => checkConnectedReview(report, pin, consent));
});

test("a targeted verdict requires an independent matching approval, a new pin and attributable proof", () => {
  for (const mutate of [
    (r, t) => delete t.approvedRecheck,
    (r, t) => t.approveNativeCheckout = false,
    r => r.productId = "other",
    r => r.archived = true,
    r => r.verification.step = "s2",
    (r, t) => r.verification.repository = t.approvedRecheck.verification.repository = "another/repo",
    (r, t) => r.verification.target = t.approvedRecheck.verification.target = "c".repeat(40),
    (r, t) => r.verification.topic = t.approvedRecheck.verification.topic = "PERFORMANCE",
    (r, t) => r.verification.baseline = t.approvedRecheck.verification.baseline = r.source.revision,
    r => r.sourceUpdates[0].verification = r.sourceUpdates[1].verification,
    (r, t, s) => delete s.verification,
    (r, t, s) => s.verification.outcome = "fixed",
    (r, t, s) => s.verification.reason = " ",
    (r, t, s) => s.verification.line = 0,
    (r, t, s) => s.verification.path = s.paths[0] = "../release.sh",
    (r, t, s) => s.paths = [],
    (r, t, s) => s.findings.push({path: s.paths[0], line: 27, file: 1}),
    r => r.timeline.pop(),
  ]) {
    const {pin, report, consent} = recheckFixture();
    mutate(report, consent, report.sourceUpdates[1]);
    assert.throws(() => checkConnectedReview(report, pin, consent), String(mutate));
  }
  const {pin, report, consent} = recheckFixture("SK_LIB_CONTROLS");
  assert.throws(() => checkConnectedReview(report, pin, consent), /inventory cannot verify a fix/);
});

test("connected reviews distinguish finished worker steps from final approval and coverage", () => {
  const {pin, report, consent} = studioReview();
  const expired = {...report, outcome: "expired", timeline: [{type: "final", status: "expired"}]};
  assert.deepEqual(checkAutonomousSourceSteps(expired, pin, consent), {citedFiles: 1});
  assert.throws(() => checkConnectedReview(expired, pin, consent));
  assert.throws(() => checkAutonomousSourceSteps(expired, pin, {...consent, writes:["start","resume"]}));
  assert.throws(() => checkAutonomousSourceSteps({...expired,sourceUpdates:report.sourceUpdates.slice(0,2)},pin,consent));
  assert.throws(() => checkConnectedReview({...report, evidence: {ref: "different"}}, pin, consent), /unapproved evidence/);
  assert.throws(() => checkConnectedReview({...report, evidence: {other: "approved"}}, pin, consent), /coverage differs/);
  assert.throws(() => checkConnectedReview(report,{...pin,revision:"b".repeat(40)},consent));
});

for (const areas of [["SK_LIB_PERFORMANCE"], ["SK_LIB_RELIABILITY"], ["SK_LIB_CONTROLS"],
  ["SK_LIB_PERFORMANCE", "SK_LIB_RELIABILITY"], ["SK_LIB_RELIABILITY", "SK_LIB_PERFORMANCE"]]) {
  test("ordered owner approval: " + areas.join(" then "), () => {
    const {pin, report, consent} = studioReview(areas);
    const {sourceUpdates} = report;
    assert.equal(checkConnectedReview(report, pin, consent).citedFiles, 1);
    assert.throws(() => checkConnectedReview({...report, reviewAreas: []}, pin, consent), /owner selection/);
    for (const other of [sourceUpdates.slice(0, -1), [...sourceUpdates, sourceUpdates[1]],
      [sourceUpdates[1], ...sourceUpdates.slice(1)], [sourceUpdates[0], {...sourceUpdates[1], topic: "SK_EXTRA"}]]) {
      assert.throws(() => checkConnectedReview({...report, sourceUpdates: other}, pin, consent), /source sequence/);
    }
    for (const approvedAreas of [[], ["OVERVIEW"], ["OTHER"], ["SK_ITEM", "SK_ITEM"], null]) {
      assert.throws(() => checkConnectedReview(report, pin, {...consent, approvedAreas}), /invalid source selection/);
    }
  });
}

test("coverage separates fresh files, a new line in a prior file and an inconclusive check", () => {
  const observed = {paths: ["a"], reviewedLines: 40, findings: [{path:"a", line:2}]};
  const sourceUpdates = [
    {...observed, topic:"OVERVIEW"},
    {...observed, topic:"PERFORMANCE", paths:["a", "b"], findings:[{path:"a", line:5}]},
    {...observed, topic:"RELIABILITY", paths:["b", "c"], findings:[]},
  ];
  assert.deepEqual(explorationByTopic({sourceUpdates}).map(s =>
    [s.topic, s.files, s.newFiles, s.findings, s.priorCitations]), [
    ["OVERVIEW", 1, 1, 1, 0], ["PERFORMANCE", 2, 1, 1, 0], ["RELIABILITY", 2, 1, 0, 0],
  ]);
});

test("a replay, owner-assisted completion or partial inventory is not an autonomous pass", () => {
  const report = {ref: "new", jobState: "completed", outcome: "completed", evidenceIds: ["a", "b"],
    evidence: {a: "a", b: "b"},
    evidenceUpdates: [{step: 1}, {step: 2}], prioritizedCount: 2, detailCount: 1,
    timeline: [{type: "proposal", proposalId: "p", revision: 1},
      {type: "final", status: "completed", summary: "Check impact", gaps: [], coverage: ["a", "b"],
        proposals: [{id: "p", revision: 1}]}]};
  const trace = {startedRef: "new", priorRefs: ["old"], writes: ["start"], ownerQuestions: 0};
  checkAutonomousReview(report, "EVIDENCE", trace);
  const {skills} = studioReview(["SK_CACHE_POLICY"]).report;
  assert.throws(() => checkAutonomousReview({...report, skills}, "EVIDENCE", trace), /cannot use Studio/);
  assert.throws(() => checkAutonomousReview(report, "EVIDENCE", {...trace, approvedStudioMethods: skills}), /cannot use Studio/);
  assert.throws(() => checkAutonomousReview({...report, selectionDigest: "f".repeat(64)}, "EVIDENCE", trace), /source receipts/);
  assert.throws(() => checkAutonomousReview(report, "EVIDENCE", {...trace, approvedSelectionDigest: "f".repeat(64)}), /source receipts/);
  assert.throws(() => checkAutonomousReview({...report, reviewAreas: ["PERFORMANCE"]}, "EVIDENCE", trace),
    /unexpected source selection/);
  assert.throws(() => checkAutonomousReview(report, "EVIDENCE", {...trace, approvedAreas: ["PERFORMANCE"]}),
    /saved findings cannot request source areas/);
  for (const change of [{priorRefs: ["new"]}, {startedRef: "old"}, {writes: ["start","resume"]},
    {writes: ["start","start"]}, {ownerQuestions: 1}])
    assert.throws(() => checkAutonomousReview(report, "EVIDENCE", {...trace, ...change}));
  for (const change of [{prioritizedCount: 1}, {detailCount: 0}, {detailCount: 2}, {inputRequestId: "question"}])
    assert.throws(() => checkAutonomousReview({...report, ...change}, "EVIDENCE", trace));
});

test("a delivery receipt does not qualify missing steering or stale advice", () => {
  const event = {type: "proposal", proposalId: "p", revision: 1};
  const final = {type: "final", status: "completed", summary: "Check capacity", gaps: [],
    coverage: ["ref"], proposals: [{id: "p", revision: 2}]};
  const report = {jobState: "completed", outcome: "completed", evidenceIds: ["one"],
    evidence: {ref: "one"},
    timeline: [event, {...event, revision: 2}, final]};
  const detailed = {...report, evidenceUpdates: [{step: 1}, {step: 2}]};
  checkReviewReport(detailed, "EVIDENCE");
  assert.throws(() => checkReviewReport({...report, evidenceUpdates: [{step: 1}]}, "EVIDENCE"), /missing evidence/);
  assert.throws(() => checkReviewReport({...detailed, timeline: [event, final]}, "EVIDENCE"));
  assert.throws(() => checkReviewReport({...detailed, timeline: [final]}, "EVIDENCE"), /missing owner/);
  const source = {...report, sourceUpdates: [{topic: "OVERVIEW"}, {topic: "RELIABILITY"}, {topic: "PERFORMANCE"}]};
  assert.throws(() => checkReviewReport(source, "SOURCE"), /native checkout/);
  assert.throws(() => checkReviewReport({...source, sourceUpdates: source.sourceUpdates.slice(0, 2)}, "SOURCE"));
  assert.throws(() => checkReviewReport(source, "EVIDENCE"));
});

function fixture() {
  const deployment = {id: "dep-example", binding: {customerId: "customer", tenantId: "tenant"}};
  const connection = {id: "mcp-example", targetProfileId: "only-target", serverRef: "mcp_example",
    connectionModel: "BUSINESS", transport: "STREAMABLE_HTTP", status: "ACTIVE", authStatus: "CONFIGURED",
    revision: 3, lastDiscoveryId: "snap", endpointUrl: "https://review.example.org/mcp",
    deploymentId: deployment.id, customerId: deployment.binding.customerId};
  const tools = ["cancel", "start", "status", "steer"].map(command => ({
    name: "produs.review." + command, compatible: true, inputSchema: {type: "object"},
    annotations: {mode: command === "status" ? "READ" : "WRITE", confirmationRequired: command !== "status"},
    schemaHash: "sha256:" + createHash("sha256").update(command).digest("hex"),
  }));
  const snapshot = {id: "snap", connectionId: connection.id, connectionRevision: 3, complete: true, tools};
  const actions = tools.map(t => ({
    name: "mcp_" + createHash("sha256").update(connection.id + "\n" + t.name).digest("hex").slice(0, 24),
    enabled: true, anonymousAllowed: false, requiresConfirmation: false, adapterType: "mcp-tool",
    accessMode: t.annotations.mode === "READ" ? "READ" : "WRITE_ONLY", inputSchema: structuredClone(t.inputSchema),
    execution: {retry: {maxAttempts: 1}, mcp: {connectionId: connection.id, serverRef: connection.serverRef,
      targetProfileId: connection.targetProfileId, connectionRevision: 3, toolName: t.name,
      toolSchemaHash: t.schemaHash, schemaDriftPolicy: "BLOCK_RELEASE"}},
  }));
  const draft = {deploymentId: deployment.id, behaviorConfig: {type: "CONVERSATIONAL"}, actionsConfig: {actions}};
  const binding = {bindingId: "test", applicationSubject: "backend", workerKeyId: "worker", deliveryKeyId: "delivery"};
  return {draft, deployment, snapshot, connection, binding, actions,
    prepare: () => reviewWorkflow(draft, snapshot, connection, binding, deployment)};
}

function verified(worker) {
  const version = {id: "v1", deploymentId: "pilot"};
  const target = "review-target";
  const release = {id: "r1", targetProfileId: target, deploymentId: version.deploymentId,
    deploymentVersionId: version.id, status: "APPLIED_VERIFIED", verificationStatus: "PASSED", verificationRunId: "check"};
  const verification = {id: "check", deploymentId: version.deploymentId, deploymentVersionId: version.id,
    releaseId: release.id, status: "PASSED"};
  return {worker, version, release, verification, target};
}

test("publishing alone or an earlier verification cannot qualify a review", () => {
  const applied = verified(fixture().prepare().profiles[1].external);
  for (const change of [
    {version: {...applied.version, id: "next"}},
    {target: "other"},
    {verification: {...applied.verification, releaseId: "previous"}},
    {verification: {...applied.verification, status: "FAILED"}},
    {release: {...applied.release, status: "APPLYING"}},
  ]) {
    assert.throws(() => reviewPreflight({...applied, ...change}), /not verified/);
  }
});

test("one autonomous manager serves both review objectives without granting extra tools", () => {
  const w = fixture().prepare();
  assert.equal(w.entryPoint, "BUSINESS_CHAT");
  assert.equal(w.goal.enabled, true);
  assert.equal(w.profiles.length, 2);
  const [root, manager] = w.profiles;
  assert.equal(root.id, w.defaultProfileId);
  assert.deepEqual(root.delegatedProfiles, ["repository-review"]);
  assert.equal(manager.execution, "EXTERNAL");
  for (const profile of w.profiles) {
    assert.deepEqual(profile.readActions, []);
    assert.deepEqual(profile.writeActions, []);
  }
  assert.equal(manager.external.maxSteers, 6);
  assert.equal(w.goal.maxElapsedSeconds, 900);
  assert.equal(w.goal.maxConsecutiveNoProgress, 12);
  assert.equal(w.goal.maxConsecutivePlannerFailures, 2);
  assert.ok(manager.instructions.length <= 2048);
  for (const policy of ["explore independently", "same session", "file/line evidence",
    "Size alone is not a defect", "conditional fix", "Never choose files"]) {
    assert.ok(manager.instructions.includes(policy), policy);
  }
  assert.doesNotMatch(manager.instructions, /appliedSteers|through\s*[<>]/);
  for (const signal of ["managerDecisionRequired", "awaitingFirstObservation", "awaitingSteerResult",
    "terminalSequence", "beforeCompletion", "worker_record_proposal", "Terminal always wins",
    "before proposals"]) assert.ok(manager.instructions.includes(signal), signal);
  for (const term of ["OVERVIEW", "Studio topics", "severity", "confidence", "WAIT_EXTERNAL",
    "coverageReconciled", ...manager.readActions, ...manager.writeActions]) {
    assert.ok(manager.instructions.includes(term), term);
  }
});

test("only SOURCE uses checkout briefs, with one follow-up per approved topic, not a default expansion", () => {
  const {instructions} = fixture().prepare().profiles.find(p => p.id === "repository-review");
  assert.match(instructions, /Approved sequence in order, up to six areas/);
  assert.doesNotMatch(instructions, /Legacy pair/);
  assert.match(instructions, /ProdUS sets topic; reuse steer unchanged/);
  assert.match(instructions, /Source never proves runtime success/);
  assert.ok(instructions.split("\n").filter(line => line.includes("checkout")).every(line => line.startsWith("SOURCE ")));
  assert.match(instructions, /EVIDENCE only: Saved metadata, no source briefs/);
  assert.match(instructions, /remainingTopics cannot expand scope/);
  assert.match(instructions, /Summarize each selected area/);
  assert.match(instructions, /helper role, never people or assignments/);
  assert.match(instructions, /SK_LIB_CONTROLS: inventory only, effectiveness unverified/);
  assert.match(instructions, /report cited verdict and uncertainty/);
  assert.match(instructions, /Silence never proves fixed/);
  assert.doesNotMatch(instructions, /for BOTH follow-ups/);
  const steps = [...instructions.matchAll(/^SOURCE ([a-z]+)\.instruction="([^"\n]+)"$/gm)];
  assert.deepEqual(steps.map(m => m[1]), ["start", "steer"]);
  const briefs = steps.map(m => m[2]);
  assert.match(briefs[0], /^OVERVIEW:/);
  assert.match(briefs[0], /approvedAreas/);
  for (const brief of briefs) {
    assert.ok(brief.length < 500);
    assert.doesNotMatch(brief, /repo_find|repo_read/);
    for (const term of ["checkout directly", "file/line evidence", "no finding"]) {
      assert.ok(brief.includes(term), term);
    }
  }
  assert.match(briefs[1], /topic field/);
  assert.match(briefs[1], /pinned skill/);
  assert.match(briefs[1], /optimization and measurable verification/);
  assert.match(briefs[1], /No runtime claims/);
  assert.doesNotMatch(briefs[1], /PERFORMANCE|RELIABILITY|trace both caller/i);
  assert.match(briefs[1], /counterevidence/);
});

test("a token top-up cannot be used until the matching worker policy is applied", () => {
  const worker = fixture().prepare().profiles[1].external;
  const original = {chatAttempts: 8, totalTokens: 500_000, costNanoUsd: 1_000_000_000};
  const usage = {chatAttempts: 4, totalTokens: 98_186, costNanoUsd: 82_849_500};
  const next = {chatAttempts: 1, totalTokens: 402_048, costNanoUsd: 309_216_000};
  const expected = {totalTokens: 40_899, costNanoUsd: 33_291_750};
  assert.throws(() => reviewPreflight(verified(worker), original, usage, next, expected), /headroom: totalTokens/);
  const approved = {...original, totalTokens: 1_000_000};
  assert.throws(() => reviewPreflight(verified(worker), approved, usage, next, expected), /applied worker policy/);
  const applied = verified({...worker, maxTokens: approved.totalTokens});
  reviewPreflight(applied, approved, usage, next, expected);
  assert.throws(() => reviewPreflight(applied, approved, {...usage, chatAttempts: 8}, next, expected), /headroom: chatAttempts/);
  assert.throws(() => reviewPreflight(applied, approved, {...usage, costNanoUsd: 670_000_000}, next, expected), /headroom: cost/);
  assert.throws(() => reviewPreflight(applied, {...approved, costNanoUsd: 1_000_000_001}, usage, next, expected), /cost exceeds/);
  assert.throws(() => reviewPreflight(applied, approved, usage, {}, expected), /meter/);
});

test("one start can fit while the reservation for the final manager decision cannot", () => {
  const applied = verified({...fixture().prepare().profiles[1].external, maxTokens: 1_200_000});
  const limits = {chatAttempts: 27, totalTokens: 1_200_000, costNanoUsd: 1_000_000_000};
  const used = {chatAttempts: 26, totalTokens: 772_164, costNanoUsd: 640_964_250};
  const call = {chatAttempts: 1, totalTokens: 402_048, costNanoUsd: 309_216_000};
  const observed = {totalTokens: 27_851, costNanoUsd: 22_665_750};
  assert.throws(() => reviewPreflight(applied, limits, used, call), /expected usage/);
  assert.throws(() => reviewPreflight(applied, limits, used, call, observed), /totalTokens.*short 2063/);
  reviewPreflight(applied, limits, {...used, totalTokens: used.totalTokens - 2_063}, call, observed);
});

test("only a matching cost top-up covers the final call on the verified release", () => {
  const applied = verified({...fixture().prepare().profiles[1].external, maxTokens: 100_000_000, maxCostMicros: 1_050_000});
  const prior = {chatAttempts: 27, totalTokens: 100_000_000, costNanoUsd: 1_000_000_000};
  const limits = {...prior, chatAttempts: 28, costNanoUsd: 1_050_000_000};
  const approvedTopUp = {scope: {deploymentId: "pilot", targetProfileId: "review-target"}, releaseId: "r1",
    expectedEffectiveLimits: prior, additionalLimits: {chatAttempts: 1, totalTokens: 0, costNanoUsd: 50_000_000}};
  const check = approval => reviewPreflight({...applied, approvedTopUp: approval}, limits,
    {chatAttempts: 27, totalTokens: 800_015, costNanoUsd: 663_630_000},
    {chatAttempts: 1, totalTokens: 402_048, costNanoUsd: 309_216_000},
    {totalTokens: 40_899, costNanoUsd: 33_291_750});
  assert.throws(() => check(), /cost exceeds/);
  assert.throws(() => check({...approvedTopUp, releaseId: "other"}), /Top-up/);
  assert.throws(() => check({...approvedTopUp, scope: {...approvedTopUp.scope, deploymentId: "other"}}), /Top-up/);
  assert.throws(() => check({...approvedTopUp, additionalLimits: {costNanoUsd: 50_000_001}}), /Top-up/);
  check(approvedTopUp);
});

test("a second cost increase covers one start only, with no extra tokens or third increase", () => {
  const applied = verified({...fixture().prepare().profiles[1].external, maxTokens: 100_000_000, maxCostMicros: 1_100_000});
  const prior = {chatAttempts: 30, totalTokens: 100_000_000, costNanoUsd: 1_050_000_000};
  const approvedTopUp = {scope: {deploymentId: "pilot", targetProfileId: "review-target"}, releaseId: "r1",
    expectedEffectiveLimits: prior, additionalLimits: {chatAttempts: 1, totalTokens: 0, costNanoUsd: 50_000_000}};
  const limits = {...prior, chatAttempts: 31, costNanoUsd: 1_100_000_000};
  const check = (approval, effective = limits) => reviewPreflight({...applied, approvedTopUp: approval}, effective,
    {chatAttempts: 30, totalTokens: 879_298, costNanoUsd: 728_593_500},
    {chatAttempts: 1, totalTokens: 402_048, costNanoUsd: 309_216_000},
    {totalTokens: 40_899, costNanoUsd: 33_291_750});
  check(approvedTopUp);
  for (const edit of [{chatAttempts: 2}, {totalTokens: 1}]) {
    assert.throws(() => check({...approvedTopUp, additionalLimits: {...approvedTopUp.additionalLimits, ...edit}}), /Top-up/);
  }
  assert.throws(() => check({...approvedTopUp, expectedEffectiveLimits: limits},
    {...limits, chatAttempts: 32, costNanoUsd: 1_150_000_000}), /Top-up/);
});

test("one selected-topic start preserves both spending and token ceilings, including the final reservation", () => {
  const applied = verified({...fixture().prepare().profiles[1].external, maxTokens: 100_000_000, maxCostMicros: 1_100_000});
  const prior = {chatAttempts: 31, totalTokens: 100_000_000, costNanoUsd: 1_100_000_000};
  const approval = {scope: {deploymentId: "pilot", targetProfileId: "review-target"}, releaseId: "r1",
    expectedEffectiveLimits: prior, additionalLimits: {chatAttempts: 1, totalTokens: 0, costNanoUsd: 0}};
  const limits = {...prior, chatAttempts: 32};
  const check = (approvedTopUp, costNanoUsd = 33_291_750) => reviewPreflight({...applied, approvedTopUp}, limits,
    {chatAttempts: 31, totalTokens: 914_538, costNanoUsd: 757_416_000},
    {chatAttempts: 1, totalTokens: 402_048, costNanoUsd: 309_216_000},
    {totalTokens: 40_899, costNanoUsd});
  check(approval);
  assert.throws(() => check(approval, 33_368_001), /short 1/);
  for (const edit of [{chatAttempts: 2}, {totalTokens: 1}, {costNanoUsd: 1}]) {
    assert.throws(() => check({...approval, additionalLimits: {...approval.additionalLimits, ...edit}}), /Top-up/);
  }
  assert.throws(() => check({...approval, releaseId: "previous"}), /Top-up/);
});

test("imports only the four reviewed tools, independent of discovery order", () => {
  const f = fixture();
  const imported = reviewImport(f.snapshot, f.connection);
  assert.deepEqual(imported.tools.map(t => t.accessMode), ["WRITE_ONLY", "WRITE_ONLY", "READ", "WRITE_ONLY"]);
  const w = f.prepare();
  const remote = w.profiles[1];
  assert.equal(remote.external.statusAction, f.actions[2].name);
  assert.equal(remote.external.startAction, f.actions[1].name);
  assert.ok(!("workerCapabilities" in remote.external));
  assert.equal(remote.external.deliveryUrl, "https://review.example.org/api/loomai/worker-runs/v1/bindings/test/events");
  assert.ok(!remote.instructions.includes("%s"));
  assert.equal(f.draft.behaviorConfig.workflowAssistance, undefined);
});

for (const [name, edit] of Object.entries({
  customer: f => f.connection.customerId = "other",
  deployment: f => f.draft.deploymentId = "other",
  target: f => f.actions[2].execution.mcp.targetProfileId = "other",
  schema: f => f.actions[1].inputSchema.properties = {added: {}},
  pin: f => f.actions[2].execution.mcp.toolSchemaHash = f.snapshot.tools[0].schemaHash,
  mode: f => f.snapshot.tools[2].annotations.mode = "WRITE",
  extra: f => f.snapshot.tools.push(f.snapshot.tools[0]),
  anonymous: f => f.actions[0].anonymousAllowed = true,
  stale: f => f.connection.revision++,
  origin: f => f.connection.endpointUrl = "http://review.example.org/mcp",
  keys: f => f.binding.deliveryKeyId = "worker",
})) test("rejects drift: " + name, () => {
  const f = fixture();
  edit(f);
  assert.throws(f.prepare, assert.AssertionError);
});
