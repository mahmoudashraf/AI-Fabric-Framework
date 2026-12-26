# Reusable Conversational Autonomy

Owner request: make the shared autonomy engine available to any conversational
AI product, not just private Build with AI. See implementation plan 010.77 and
`Final_Documentation/External_User_Guides/SMART_BRAIN_CONVERSATIONAL_AUTONOMY.md`.

## Current Checkpoint

Updated 25 November 2026, 18:44 UTC: SDK **0.8.72** is published and deployed.
Both Console environments and their native Build with AI runtimes have passed
Autonomous and Quick edit live regression. Harbor is active on the same app and
Brain with Autonomous enabled, but its ordinary customer-chat quality trial is
**not qualified**. Do not interpret release readiness as conversational quality.

Actual deployed Main source: `23ff368a5ad82007c543d491a11f51cdc79e18b5`.
The public Harbor app still uses its existing physical **staging** target;
production Console administration does not make that a production Runtime.

## Evidence

- Shared SDK integration reuses the workflow goal runner, authorized knowledge
  search, normal business actions and pending confirmations. No public authoring
  scope, alternate model loop or silently ephemeral durable store.
- Final SDK72 core: 1,311 tests passed, zero skips; curated17 passed. The earlier
  complete72reactor passed all33 modules. Source release guards passed.
- SDK71 full hosted build45637489689 and release45640227468 passed. Nine official
  jars checksum verified. Rollout held before any apply because a reproduced
  named-mode execution-policy regression required corrected immutable SDK72.
- SDK72 final source: `636934bd97334e75dd8ebf07dbdd130b5fd0d5dc`; hosted framework
  build45648988414 is pending at this checkpoint. Never overwrite/reupload71.
- Platform focused285 and assistant157 backend tests passed on the first
  candidate; policy/assistant42 unit cases passed. Responses27 browser cases
  passed, including desktop/mobile/light/dark, errors, unknown-value preservation
  and read-only mode. Updates33 unit cases and its browser regression passed.
- Runtime first candidate and final SDK72 rerun: 878 passed/5 optional external
  skips each. Controller36 cases include public workflow-summary secret canaries.
  SDK72 Platform compiler/capability/real-Postgres binding checks:41 passed.
- Main e11 code45643840217 retained its failed footer-timing assertion. Corrected
  test waits for the real disabled state after Discard and all27 cases pass.
  Image, storage and quota checks passed; the next full code run remains required.

Private raw evidence is under `.codex/private/loomai-conversational-autonomy-01077`
outside the repository. Logs are in `/private/tmp/loomai-01077-*`. No credentials,
provider payloads or visitor authorization are committed here.

## Hosted Acceptance

- Final SDK source `636934bd97334e75dd8ebf07dbdd130b5fd0d5dc`: framework build
  `45648988414` and publisher `45659897069` passed. Nine official Central jars
  matched both actual Runtime images.
- Exact Main CI gates passed: Runtime `45663649124`, core `45663648966`, code
  `45663661477`, storage `45663667504`, quota/Desk `45663675930`. Quota attempt
  one hit Central HTTP429 before tests; the retained failed-job retry passed.
- Native Build with AI staging: `ver-example` / `rel-example`; production:
  `ver-example` / `rel-example`. Both retain all nine configured profiles.
  Empty-Brain import of five Harbor API operations passed without coaching,
  with one actual draft save. Quick edit, follow-up, Undo and existing unrelated
  configuration checks passed. Exact temporary Brains and sessions were removed.
- Same Harbor `dep-example` / `awi_pub_22c8a38f5cffca12415185e93e035898`:
  `ver-example` / `rel-example` / `dsa-example`, SDK72. Mode was saved and
  reviewed in the customer UI, then normally published, applied and activated.
  Final readback: ACTIVE, APPLIED_VERIFIED/PASSED, all 13 readiness checks passed.
- Console, native services and Harbor reuse existing infrastructure, identities,
  credentials and storage. Runtime image digest:
  `sha256:cbd93713d6fac218a1de81d5450dd34387fc5cae91eaf334c3c153d23991fc7b`.

## Ordinary Harbor Findings

Private `harbor-business-shared-072-2/report.private.json` is INCOMPLETE, not a
passing end-to-end demo. The actual UI trial found:

1. Catalogue answered with one product instead of the available three.
2. Product-name follow-up used history/knowledge after its fresh product READ
   was rejected. A plausible answer is not proof that the fresh read recovered.
3. Care and delivery questions produced useful sourced answers. Returns mixed
   up delivery and collection charges, omitting required policy facts.
4. The compound answer incorrectly treated a GBP499 order as above GBP500.
   Its original loose checker passed; semantic review rejects that conclusion.
5. Enquiry confirmation was correctly required, but the model invented product
   ID `harbor-standing-desk` rather than retaining returned ID `prd-desk-01`.
   Confirm returned upstream404. Before/after service counters remained14:
   **zero new enquiries**, not an uncertain successful write. No replay occurred.
6. Receipt, rejection and new visitor-authoring denial checks were not reached
   in this batch. Prior security checks are not a substitute for completing them.

Traced mechanical gap: ordinary autonomy terminates the pipeline with a successful
result, but `ConversationRecordingStep.shouldRecordAfterTermination` currently
skips it. Its new approved-reference extraction therefore never persists those
references. Live next-turn target seeding was false. Existing chat text alone
does not supply the owned product references required by later actions.

A bounded Framework follow-up was proposed to the owner, not implemented: record
trusted ordinary-autonomy outcomes through the existing owner/epoch-checked
recorder, then test READ -> retained references -> natural follow-up -> consent
and write, including known-other-owner denial. Catalogue and policy/arithmetic
quality need separate evidence-led qualification; do not assume this one fix
solves them. Keep other Brains Standard unless explicitly opted in.

The expected cold-stop phase during software replacement was not a connector
failure. A disabled app also required its normal unchanged-config Prepare step
before route provisioning and activation. Original harness failures are retained.

## Recordings

The owner requested an actual production autonomy recording. Exported H.264,
yuv420p, fast-start MP4, 1440x1000, mouse highlights, silent:

- `video/2026-11-25/build-with-ai-autonomous-production-walkthrough.mp4`:
  90.87 seconds. Production Console, empty draft, attached OpenAPI, autonomous
  preparation and five saved actions. No publishing is claimed in this clip.
- `video/2026-11-25/harbor-autonomous-live-trial-quality-findings.mp4`:
  71.8 seconds, original public-app diagnostic trial, **not qualified**.
  This app uses the existing staging Runtime. The recording stops around the
  confirmation attempt; its upstream404/no-effect result is in private evidence.

Both exports' start/middle/end frames were visually inspected. Sign-in and
credential scenes are excluded; raw recordings stay private. No public tunnel
was started. Videos/screenshots are ignored, not committed. The first clip can
be reproduced with `export-videos.mjs`; it refuses a failed report as a passing
walkthrough. The diagnostic clip is deliberately not combined into that success.

## Remaining Gates

1. Owner review, then qualify the bounded ordinary conversation-recording fix.
2. Re-test catalogue, fresh name-based reads, policy and compound answer quality.
3. Confirmed write exactly once, receipt, rejection/no effect and visitor denial
   on the actual upgraded public app. Preserve this failed trial.
4. Re-run Build with AI regression for any follow-up SDK release.

All rollouts must preserve capacity, storage, app identity, credentials, action
permissions, funding identity and recorded usage. The combined testing ceiling
is USD50. One audited USD3 reallocation within that ceiling changed the split to
staging28 + production20 + Harbor reserve2, with no reset of financial identity,
usage, expiry or original limits. Final assistant accounted usage is USD24.53210275
staging + USD12.48094 production = USD37.01304275. The Harbor reserve is a cap
allocation, not a measured cost. Active-request autonomy is not restart-durable
background execution. All local recording sessions were closed and collected.

## Historical Release Blocker, 25 November 16:10 UTC

Superseded by Hosted Acceptance above; retained as the actual earlier checkpoint.

Final framework build45648988414 is fully green, including all three jobs and
packaged real-app smokes. The exact SDK72 tag points to636934bd. Publication did
not start: two CLI workflow dispatches failed with an empty-response parse
error; reconciliation found no run. One directly observed REST dispatch returned
HTTP500 with an empty body, request2A8E:1995FD:15F60A4:218A27D:6B0707A3. GitHub's
official status then reported a Partial System Outage and degraded Git Operations.
This is a workflow-start failure, not a Sonatype processing/upload timeout.

No SDK72 publisher/upload exists as of the final readback. Never rerun the
original release script against its already-created intent/tag. After recovery,
reconcile delayed jobs first, then dispatch only if no release run exists. Keep
the original tag and source; do not invent another version or duplicate upload.

Main adoption20ab6e66d is committed locally but deliberately not pushed while
SDK72 is absent from Central. Full Runtime72 PASS878/5optional skips; focused
Platform41 PASS; both consecutive27-case browser runs PASS. All local test,
publication and read-only observer processes have stopped/been collected. No
new inference, synthetic business write, configuration fixture, runtime artifact
registration or deployment occurred after the earlier staging UI-only proof.

Prepared SDK72 helpers in `/private/tmp/loomai-01077-sdk72-*` pin final sources and
retain one-operation journals. Resume official-nine-jar proof, Main push/five CI
gates and the staged acceptance sequence above. Do not treat prepared helpers or
local success as live verification. Private budgets remain exactly USD22.04900275
staging and USD10.71304 production, with original identities/caps and Harbor reserve.

### GitHub Recovery, 17:14 UTC

The owner requested another check. GitHub reports operational/no active incidents.
No delayed job existed; a single recovered dispatch succeeded with HTTP204 and
started publisher45659897069 against the same verified SDK72 tag. Its final
readback remains IN_PROGRESS at Deploy signed artifacts; Central still returns404
for the72BOM. Do not dispatch again or interpret this as publication success.
The read-only local observer was stopped and all local sessions collected.
No Main push, Runtime registration, rollout, fixture, business write or inference
occurred. The staged verification gates above still remain pending.
