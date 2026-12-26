# Autonomous Build With AI Qualification

## 010.86 managed-team verification

Use the [qualification record](../../doc/Productization/future-work/MarketPlace/Products/Strategy/RoadMaps/Implementation/010_86_MANAGED_TEAM_QUALIFICATION.md) for current version, limits
and test outcomes. The older 010.75 area runner below is **not** the managed
release procedure. Do not reuse old host names or infer remaining funds from this file.

- Run `node --test verification-support/autonomous-build-with-ai/*.test.mjs`
  for the offline fixtures and report checks. No login or model call.
- `managed-team-journey.mjs` exports cases and assertions, not credentials or a
  live operator. Use a normal customer session with a dedicated, unpublished
  test draft. Confirm its identity, no versions, releases, active goal or
  pending turn. Snapshot every configuration area; never reuse customer data.
- Check that the status endpoint reports a ready managed team with autonomy.
  Open one `DEPLOYMENT_DRAFT` session with task `BRAIN_SETUP`. Each chain
  runs in order. For the teams case only, seed its disabled plan via
  `cases.teams.target.seed` on an empty copy and verify it before testing.
  Use the selected source only when supplied. Set the editor section to
  `item.section`, not to the expected specialist. Use `AUTONOMOUS` when
  `item.autonomous`, otherwise `BOUNDED`. Use preview-only for guidance.
- Record the prior turn and goal IDs, submit once with a fresh idempotency
  key, wait for the matching terminal result, and fetch the draft again.
  Call `verifyTurn(id, before, after, turn, goal)`. Check that versions and
  releases remain empty. Review the actual answer for correctness.
  Restore and compare the exact snapshot between chains. Stop on an
  unexpected result, reconcile saves before retrying, and keep failures.
- For timed trials use `managed-team-metrics.mjs` with private JSON files
  named `01086-TRIAL-SIZE-N-MODE.json` as arguments. Each sample must have a
  distinct turn ID. Time from submit to result; capture browser paint separately.
  A correct final state with extra attempted writes does not qualify for
  a one-write comparison. Missing usage is not zero. Do not commit live samples.

Status, 25 November: staging and production assistant qualification passed.
Three fresh production API preparations, required write-body mappings and all
eight Quick edit cases plus three extra compatibility checks passed. Primary
Harbor is now ACTIVE on verified v14 / Framework0.8.70, but its first natural
customer-chat batch passed six of eight cases; the new walkthrough is not yet
qualified. A published artifact alone is not proof of an applied or qualified
customer workflow.

Current production: backend `dea4450e9`, UI `0390c345b`, Runtime `8c9d40db2`,
Framework0.8.70, authoring release `rel-example` / `ver-example`, verified and
ACTIVE. Nine profiles and native autonomous execution are enabled, with the
staging-qualified Astra generation purpose. Available configuration tasks default
to Autonomous; explicit Quick edit, explanation-only guidance and normal draft
review/publication boundaries remain. Servers, keys, storage and spending caps
are unchanged. Earlier checkpoints below are historical, not current state.

Production controls passed through a composite record: real Pause, quiet
refresh/navigation, exact foreign denials, logout/re-auth restoration and Resume
with a new executed draft save. That goal completed before Cancel could be
clicked; its original NOT_PROVEN cancellation result remains. A separate active
native goal was cancelled through the normal UI, followed by an independent
25-second quiet window with no new inference or draft change. Both cases passed
exact cleanup and normal sign-outs. No product or authorization relaxation was
needed for the corrected test-launch/navigation assumptions.

Private actual acceptance: `assistant-production-acceptance.private.json` in
the private01076 root, status `PASS_ASSISTANT_PRODUCTION`. Conservative accounted
qualification use at that checkpoint was USD22.04900275 staging and USD10.01386
production, combined USD32.06286275; the USD50 ceiling and USD5 Harbor reserve
remain. This is not a claim that the primary app/video journey is finished.

The final read-only observer after primary Harbor preparation again confirmed
Framework0.8.70, nine autonomous profiles, Astra generation, zero active goals,
and unchanged financial identity/limits. Accounted assistant qualification use
was then USD32.76204275 combined; the separate Harbor reserve and USD50 owner
ceiling remain. No usage was reset.

### Primary Harbor Follow-Through

Actual v14 `ver-example` / `rel-example` is APPLIED_VERIFIED, with verification
`vrf-39795a8b`: 30 passed, zero failed and four skipped checks. The same existing
Engage installation was explicitly disabled for editing, connected to v14,
saved, checked and activated. Routing reconciliation generation76 completed;
all thirteen app readiness checks passed. No new app, server, bucket, database
or vector service was created.

The original eight business cases passed catalogue, delivery, returns,
confirmed enquiry, receipt lookup and rejection with zero write effect. Two
remain quality failures, not assistant-authoring failures:

- The planner supplied `Harbor Standing Desk` where the API requires a returned
  catalogue ID. The actual action description already requires the exact ID.
  The API returned404; a separate exact-ID question succeeded with price499,
  stock8 and adjustableHeight=true. The action/route itself is functional.
- The care question attempted the authorized knowledge source successfully but
  received zero raw results. A focused care-guide question returned the newly
  indexed guide and correct instructions. A similarity-threshold cause is not
  established; no global retrieval setting or evidence boundary was changed.

The confirmed fictional enquiry increased the lab count by exactly one; receipt
lookup returned the same reference/product/status. Rejection increased it by
zero. No email, purchase or stock reservation occurred. Original failures and
the two isolation probes remain in private
`harbor-autonomy-01076-continuation/business-qualification.private.json`, status
`PARTIAL_PRIMARY_HARBOR`, separate from `PASS_ASSISTANT_PRODUCTION`.

The first new recording was interrupted by an unhandled recorder-observer
timeout. Its raw files remain private and are not presented as a completed
walkthrough. The continuation was deliberately not recorded. The customer was
normally signed out, local identity cleared, browser closed with zero recorded
page errors, and all verification processes collected.

### Customer-Chat Autonomy Experiment, 25 November

At the owner's request, the actual Harbor visitor interface was checked for a
configuration-only switch to autonomy. The active app still uses v14. Its saved
draft has no workflow-assistance profile. A normal fresh visitor repeat again
failed the product-name follow-up: `harbor_get_product` received the name rather
than its returned ID and got404. The care question passed this repeat, with two
authorized document search results and correct guidance. Neither result used
autonomous execution.

Two live mode probes returned HTTP200 with type ERROR and
`Unsupported mode: autonomous`; no workflow/goal result was observed. A complete
native-goal request using only the browser-issued visitor authorization returned
HTTP403. The earlier incomplete request returned400 at parsing; its checker
report remains INCOMPLETE, not an authorization success. The separate complete
request closes that check without changing any permission.

Source tracing confirms the integration limit: `ChatRuntimeController` dispatches
the goal host only for `configurationWork`, and
`RuntimeConfiguredWorkflowDispatcher.validate` requires the private authoring
identity, canonical turn and configuration-authoring scope. Compiled authoring
profiles also disable direct retrieval. A safe customer-chat experiment therefore
needs a normal customer workflow host and authorized retrieval/confirmation
adapters, not a mode label, larger chat retry count or public authoring scope.
No autonomous-versus-normal quality improvement is claimed from these probes.

Final owner readback proved the entire draft hash unchanged and the existing app
status/release/consumer/row version/configuration unchanged. Both normal owner
sign-outs and browser closures passed. No draft, publication, business write,
credential grant, infrastructure or global setting was changed. Actual evidence
is private `harbor-public-autonomy-20261125/` and the independently completed
`harbor-public-autonomy-boundary-20261125/` report.

## Contract

See [010.76](../../doc/Productization/future-work/MarketPlace/Products/Strategy/RoadMaps/Implementation/010_76_GOAL_DRIVEN_FULL_AUTONOMY_AND_ADAPTIVE_AUTHORING_PLAN.md)
and [the development guide](../../Final_Documentation/Development_Guides/AUTONOMOUS_BUILD_WITH_AI.md).
The configured Brain/framework owns inference, recovery and continuation.
Platform supplies authenticated authority, resource adapters and a bounded UI
projection. No private generation endpoint, automatic publishing, manual-edit
lock, ordinary Support write grant or extra infrastructure is introduced.

### Framework Versus Product Responsibility

Basic autonomy is in the public Framework 0.8.70, not a Platform-owned inference
loop. `BoundedWorkflowRunner` owns model-led planning, authorized READ/WRITE
steps, observation, configured repairs and goal continuation. The execution
module supplies the generic goal gateway and segment scheduling. These APIs
have no dependency on the Console UI or Platform authoring services; another
application supplies their action, authorization and execution-host contracts.

The product Runtime implements those host contracts for the configured Brain,
canonical conversation and normal scoped Platform tools. Platform supplies the
editable resource, document context, delegated identity and visible controls.
Opt-in goal profiles do not turn every ordinary chat or read-only specialist
chain into an unbounded writer. Real permission, confirmation, funding and
execution limits remain in force.

As of 25 November, staging B7/R8 source `dea4450e9` passed all five release
gates and twelve read-only deployment checks. Its fresh one-Prepare Harbor UI
run passed all five API operations with six model calls, zero repairs and one
save. These are not production acceptance. The control run proved repaired
Resume admission, foreign denials, logout/cancel quietness and source withdrawal,
but a lost READ observation still paused on the WRITE-only receipt path. That
adapter distinction is being corrected separately. Production remains unchanged;
the first basic-controls report remains NOT_PROVEN, not relabeled as success.

The bounded Runtime adapter correction passed41 focused tests (25 native
HTTP/scheduler integrations and16 host tests). Interrupted authorized READs now
retain an honest missing-observation finding for the next planner step. Unknown
WRITE outcomes still require real receipt reconciliation and are never replayed.
Current metadata/source/scope checks prevent treating a write as a retryable read.
Both real paused-READ tests failed before the correction. These local checks are
not the pending new-image live Resume acceptance.

## Completed Local Checks

- Framework candidate `d59a452d8e1368c16b0a5e0fb68afd0dd5d493cf`: all 32
  reactor projects passed, 2,769 tests, zero failures/errors and four opt-in
  skips. Focused goal/gateway/window tests: 109 passed. Public Framework Build
  45497827404 passed, including real apps, Incident Room and vector contracts.
  Immutable tag `ai-fabric-framework-v0.8.70` and a single Central release run
  45500458316 completed successfully. Official Central BOM/JARs are available;
  all nine critical JAR versions and checksums were independently recorded.
- Compiler/catalogue/version alignment: 21 passed. Active goals require the
  declared native capabilities; disabling goals retains saved settings and
  narrows effective Quick edit limits without granting delegation.
- Runtime additive V29 migration and existing Smart Brain nonterminal-state
  compatibility: 3 passed. Migration preserves protected requests, results and
  checkpoints and is safe to apply again.
- Final affected Runtime checks: 71 passed, including seven host checks and
  twelve native durable-goal cases. Provider transport/resolver: 128 passed;
  ledger: 78 passed; connector: 163 passed; Relay: 35 passed. The preserved full
  Runtime run found one stale migration-count assertion among 839 tests; that
  assertion was corrected and its seven-test PostgreSQL class passed. A fresh
  complete product Runtime reactor then passed: 163 connector, 847 Runtime and
  35 Relay tests, zero failures/errors and five opt-in skips (1,045 total).
- Assistant UI units: 88 passed. Browser qualification: 90 groups passed,
  including desktop/mobile, old-server availability, progress restoration,
  latest user directives, actual receipt pagination and safe diagnostics.
- Customer authentication/session transport units: 26 passed; all 38 browser
  scenarios passed. Logout first
  revokes the verified customer's goal authority, separately clears its native
  cookie, then clears browser identity. Failed revocation remains visible and
  does not claim successful sign-out.
- Switching from a customer to a staff session/key does not leave that retained
  customer's work authorized when its browser session is cleared. Separate
  credential-only and cookie-only revocations prevent identity mixing.
- Typecheck, UI build and whitespace checks passed.

These local results are not evidence of a deployed version or reliable natural
language completion. Full framework/backend/Runtime regression and the hosted
cases below remain release gates.

Runtime/provider implementation and version alignment were committed and pushed
as `19282a279420b74d8ffda1df36302adcea199e1c`; Runtime image CI 45503364904
passed. Backend/UI authoring source is
`0b3197a65097e6ad907803aeb8aa9fd1a385f8be`. Its core image 45505263980,
storage 45505263845, quota/Desk 45505263933 and full code regression
45505285987 gates passed. The latter passed on attempt two after the first
attempt stopped before compilation on a Maven Central HTTP 429 response.

Full backend pre-closure checks passed: 6,191 tests, zero failures/errors and
one skip. Final assistant/materialization/safety closure checks: 484 passed.
Staging Runtime artifact `dsa-example` was registered against the nine official
JAR checksums and immutable image digest
`sha256:51fcd9f7eb8752bf5fbcd93e8720f9094e1ea20801a2936c326b8990a017f538`.
Staging backend and UI are healthy on the exact backend/UI source, with existing
environment, capacity and storage preserved. Configured authoring release
`rel-example` failed before verification: its 68,170-byte workflow bundle exceeded
the entrypoint downloader's stale 65,536-byte limit, despite the compiler/parser
declaring 96,000 bytes. Production remained unchanged.

Runtime bootstrap correction `997815dc10e3089571ebc125d0f1e39d2c87dc73`
aligns both the download and post-download limits for workflow bundles only.
Ordinary Support specialist bundles retain their 65,536-byte limit. Eleven
focused shell/parser tests passed, including the exact workflow boundary,
over-limit download and post-download checks, empty/failed/insecure downloads,
hash mismatch and conflicting transports. Corrected Runtime image CI
45510010248 is running. No hosted goal completion or production rollout is
claimed at this checkpoint; the failed release remains recorded.

## Hosted Acceptance Gates

### Current Staging Finding, 25 November

Latest checkpoint: B5 backend `91edaf5e6e6828ce95a60aace919c1f601cef713`,
UI B1, and verified R5 authoring runtime
`aef8d6a2b7a414540eabe9398b99be034cc20f82` on release `rel-example` /
version `ver-example`. Runtime image CI 45532500069 passed and all nine official
Framework 0.8.70 JAR checksums matched. Same-version apply retained mini/8192,
all nine profiles, saved configuration, keys, capacity, storage and original
funding/usage. Both registration and apply logouts passed.

The preceding B5/R4 one-Prepare UI baseline `s25-b5-guidance-1` passed all five
Harbor action/route, company-credential, visitor-access and confirmation checks
without user correction. It used three segments, 18 model calls, five
corrections, three write attempts and two executed saves, costing USD0.3557505. Normal test resource
cleanup and both logouts passed. This is the first complete semantic pass, not
the three fresh runs or complete production qualification required below.

Fresh R5 mini run `s25-r5-mini-1` also passed all five operations, with 15 model
calls, four corrections and two saves over three segments. Cleanup and both
logouts passed. Charge delta USD0.36495075; cumulative staging USD5.61559275.

R5 enables separately authorized Astra pricing without replacing funding. Its
staging amendment is now verified with all six original financial tables
unchanged. The helper's raw-versus-normalized manifest ordering was corrected
with 112 offline checks. An immediate receipt timestamp check then required a
GET-only reconciliation; the existing POST was not replayed. Own logout passed.
Normal model-only publication passed on staging: version `ver-example`, release
`rel-example`, verified/ACTIVE with Astra/8192/timeout40. Financial rows, keys,
primary model and other configuration remained unchanged, with verified logout.
The first paid Astra UI run `s25-r5-astra-1` failed before any action or save with
PROVIDER_BUDGET_INTERRUPTED. Its uncertain provider outcome retains a conservative
USD2.88768 bound, not a confirmed invoice charge. Cleanup and both logouts passed.
Safe native diagnostics are being added to distinguish HTTP rejection, invalid
response metadata and I/O before another paid attempt. Existing guards, rates,
funding and the original failed record remain unchanged. This is not model-quality
acceptance or a production rollout.
Production autonomy and the new walkthrough remain unqualified. Exact restart
recovery is deferred by owner; basic authority, cancellation and erasure are not.
The earlier checkpoints below remain historical evidence.

Backend B3 `e2dd3ab1ba4b8927da663376619f851fe7dd0fdc` passed all four
source-exact gates (code 45518192520 attempt two). Runtime R3
`8921e6aa579d869b91086c394871db35304b94f4` passed image CI 45520284390 and
68 focused local checks. Staging authoring release `rel-example` is verified
and ACTIVE on published version `ver-example`, preserving ledger, keys, host
capacity and storage. Production is unchanged.

The first real R3 Harbor one-Prepare attempt admitted native work but paused
before any save. Actual provider metadata, not a guessed host setting, shows
four planning responses exhausted a 4096-token cap entirely on reasoning, with
no content. The actual controlling setting is the generation purpose override
AI_PROVIDERS_GENERATION_MAX_TOKENS=4096; its planner does not use the specialist's
final-output limit. The attempt recorded 0/5 coverage,
zero writes and USD0.10646625; normal cleanup and both own logouts completed.
Its report remains at the private `harbor-staging-s25-r3-bulk-1/` directory.
The existing generation-budget configuration and malformed web usage projection are being
corrected before another paid attempt. This is not hosted completion evidence.

R4 `0546601da6ab763f20987f80f7b33b6560b038c4` subsequently passed full Runtime
image CI 45524600734 and 68 focused checks, including real Boot/Jackson3 HTTP
serialization. Staging version `ver-example` / release `rel-example` is verified
on artifact `dsa-example`; actual Java process generation cap is 8192/MEDIUM.
Twelve readonly host/SDK/schema/authority/accounting/storage gates passed.

Fresh `s25-r4-bulk-1` completed structurally from one normal UI Prepare across
three segments: 10 tool steps, 14 model calls, three corrections, one save and
5/5 coverage. **Semantic acceptance remains FAIL**: the private actions wrongly
require visitor sign-in although their company API credential is already bound
and the documentation says no visitor login. Correct scoped key references do
not override visitor authorization. Retain the original failed checker report
and separate semantic reevaluation; no SDK authorization relaxation is allowed.
Generic authoring guidance is being corrected before fresh qualification.

- Official immutable framework release, successful public build and nine
  official Central JAR checksums matched inside the Runtime image.
- Core backend/UI and Runtime image provenance, passing relevant CI and healthy
  staged release without changing infrastructure, keys, ledgers or capacity.
- Three fresh empty Harbor draft preparations per environment, using only the
  ordinary customer UI and one initial Prepare request. All five documented
  operations, private credential references, optional filters and WRITE
  confirmation must be present. No manual recovery coaching or hidden helper
  writes count as assistant success.
- Active-request continuation, pause/cancellation, source withdrawal/erasure,
  denied foreign resources and no duplicate writes. Exact restart recovery and
  post-crash continuation are deferred, not credited as passed.
- Existing Quick edit, preview, Undo, manual editing, other page profiles and
  separate read-only Support behavior retained.
- Actual Harbor knowledge/indexing retained, explicit publish/apply/verify,
  assigned Engage app answers and a confirmed synthetic enquiry with receipt.
  Cancelling an enquiry must create no business effect.
- New honest walkthrough, at most 20 minutes, clear cursor highlights and
  playable video. Previous partial recording remains historical, not relabelled.

Private authenticated receipts, provider metadata and release intents belong in
`<private-operator-path>`, not Git. Never include credentials,
raw provider responses or private reasoning in this record.

## Latest Staging Qualification - 25 November

R7 `7983f1e7d5e917ae0fb20e3ee77d2145ee60386d` is verified on staging with
Framework 0.8.70 and the configured Astra generation purpose. Three fresh Harbor
UI requests each prepared all five documented operations with six model calls,
zero corrections and one executed draft save, without coaching or manual repair.
Scoped credential references, visitor permissions and confirmation semantics
passed. All temporary resources/sessions were removed and both logouts passed.
The earlier unsuccessful attempts above remain retained as separate evidence.

Quick edit then exposed a request-format regression before inference: its sender
omitted the new primitive goal-mode fields and the Runtime's actual JSON parser
returned HTTP400. All eight failed cases had zero provider calls and no saves.
The bounded sender now explicitly sends false/zero mode fields; it does not add
goal authority or relax strict parsing. Eight wire checks, 108 focused backend
checks and a real Runtime HTTP regression passed locally. Backend B6
`820ef3b35e178c504e55aa42ea03112f8d22e90a` passed all four release gates and
staging rollout. Eight real customer-API cases plus follow-up/Undo, response
presets and search changes passed, with actual cleanup and both logouts. A fresh
normal UI Harbor run on B6/R7 again saved all five operations in six model calls
without correction. The prior failed reports were not rewritten.

Basic controls proved pause/refresh/navigation quietness, exact foreign versus
nonexistent-ID denials, normal logout/re-auth restoration and cancellation.
Goal control/journal endpoints intentionally use 403; session/source reads use 404.
The first harness's blanket 404 assumption was corrected without changing product
permissions. Forty-six backend integration tests also verify unchanged state and
no receiver interaction for foreign, missing and expired requests.

Real Resume qualification found a Runtime host bug: its canonical state remained
PAUSED after accepting Resume, so the next SDK segment correctly fenced itself.
The bounded host fix passed 35 native HTTP/scheduler/unit checks but is not yet
released. The corresponding Platform fix gives each authorized new Resume a fresh
fence epoch while preserving delivery retries; 65 integration/client checks pass.
Existing replay and permission fences remain enforced. Encrypted source-body export
needs the actual owned Platform user ID, which auth-session responses do not
expose; the private verifier now obtains scoped read-only metadata rather than
inventing an ID or weakening erasure checks. Erasure is not yet proven live.
Production autonomy and the primary Harbor walkthrough remain unqualified.

## Spending And Rollback

The owner approved at most USD50 combined qualification spend. Durable additive
test limits are staging USD25 and production USD20, with USD5 reserved for Harbor
checks. Existing grants, recorded usage and expiry remain intact. This does not
authorize infrastructure or billing-capacity changes.

Autonomous availability follows the published Brain policy and Runtime
capabilities. Pause active goals before a policy/runtime rollback; do not erase
receipts, reset usage or route unfinished work through the retired inference
path. Quick edit remains available when goal mode is disabled.
