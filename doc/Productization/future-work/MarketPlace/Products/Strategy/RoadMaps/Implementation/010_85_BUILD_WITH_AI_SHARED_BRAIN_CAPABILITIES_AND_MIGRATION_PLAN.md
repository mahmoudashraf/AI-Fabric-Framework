# 010.85 | Build with AI on the same capabilities as customer Brains

**Decision: keep Background autonomy. One database per Brain, shared with chat.**
The background lifetime and FW1/FW2 are approved for implementation, framework publication and staging qualification. Moving the existing authoring handlers to installed connectors, FW3 and a production traffic switch are separate decisions.

### 24 December 2026 | Console delivery and larger edits

The delivery optimization is on the shared Platform API, not in each
Brain's published definition. Source `d1b3249db`, staging API 9, same
assistant package 6 and GPT-5.4 mini (2026-03-17). The normal 2 s status
sweep remains. After an authenticated one-receipt coverage read commits,
a worker can prompt an earlier check of its current native work. A hint
cannot grant authority, declare completion, start a goal or issue controls.
The session lock precedes the fresh goal read; revision, segment, epoch,
pending commands, lease, backoff, login, scope and binding checks still
apply. A declined scheduling request falls back to the sweep.

Status polling checks the current actor, session, customer, editor access,
deployment lifecycle and active draft ID. It no longer reconstructs the
full catalogue twice. Selected-source coverage still evaluates the saved
configuration and owned references. Model/tool calls and mutation checks
are separate. No permission cache or new completion protocol.

**Method.** Customer API, unpublished synthetic Responses draft. The
earlier recorder waited 6.1 s between reads; it did not time the actual
Console. For the fresh comparisons use the Console's 800 ms initial delay
and 1,200 ms after each response, and read back the draft when a new goal
save appears. These are observed HTTP results, not DOM rendering. One
paid observation per row, clocks on different machines for the handoff.
The six completed-session GET samples had medians of 1.112 s before and
0.818 s after (26% lower). The end-to-end measurements are not a general
speed guarantee.

| Same Warm/Brief request | Client s | Worker s | Worker end to client s | Model calls | Actions |
| --- | ---: | ---: | ---: | ---: | ---: |
| Autonomous, API 8, fresh baseline | 42.534 | 35.268 | 3.527 | 4 | 3 |
| Autonomous, API 9 | 51.980 | 45.407 | 3.372 | 6 | 5 |
| Quick edit, API 8, earlier recorder only | 17.560 | 11.879 | 2.558 | 4 | 3 |
| Quick edit, API 9, successful repeat | 17.059 | 11.297 | 3.057 | 4 | 3 |

Autonomous worker-to-Platform and Platform-to-observer intervals were
1.478 + 2.049 s before, 1.609 + 1.763 s after. The overall run was slower
because more work was planned. Quick edit's earlier polling cadence
differs and handoff was longer; no demonstrated Quick edit handoff win.
The first API 9 Quick edit is not in the success table: it recorded one
save but the fifth attempt was denied before provider dispatch at USD
0.5134545 of 0.85, with a USD 0.336864 reservation required. It correctly
reported a stopped turn rather than complete work. Rechecked the saved
values, restored the baseline and submitted a new request. No receipt
replay or usage reset. This failure mode remains possible at low balances.

**Larger change.** In both modes, start from Consultative, Grounded,
Brief and Contextual. Ask for Technical, Advisory, Detailed and Off in
one unpublished save. Require an executed receipt and compare all four
canonical instruction texts, preset IDs and revisions, plus equality
outside these choices across ten draft sections. Restore and re-read the
original fixture after each. Both passed with no corrections.

| Mode | Client s | Worker s | Worker end to client s | Model calls | Actions | Writes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Quick edit | 23.472 | 16.670 | 3.976 | 5 | 4 | 1 |
| Autonomous | 35.781 | 30.255 | 2.524 | 4 | 3 | 1 |

The staging ledger advanced from 19 to 25 turns, 81 to 108 paid
attempts and USD 0.423294 to 0.6069045. The staging-only limit moved
from 19 to 22 turns, then to 25 turns and USD 1; tokens unchanged at
2M. A final two follow-up turns (25 used of 27) added no funds or tokens.
Usage: 761,482 input and 16,688 output. No new production funding.
The two test-container suites could not start when Docker stopped on the
Mac. Both were run with only the fixture connection changed to isolated
PostgreSQL 16.13 databases (26 tests). The other 545 backend tests on
the development tree passed, with 27 staging and 9 preflight/matrix checks.

**Production boundary.** The shared backend changes were separately
built on the live baseline as `60e50fb3f`. The Platform and placement
checks passed; the production authoring worker was already unready with
an expired allowance. See `infra/platform-database/PRODUCTION-HOST.md`.
Do not infer production AI performance from these staging timings.

### 24 December 2026 | Generic workflow checkpoints, regular staging

**Scope.** AI Fabric framework `102fe718` on
`codex/authoring-guard-once-01085`; Runtime `6377a0bb7`. Regular staging
assistant compatibility build 6 on the same registered 0.8.72 image and
API overlay 8. No shared API code change, new Maven publication or production
deployment. The pinned compatibility package includes the four affected
framework classes and matching runtime code; it is not a new release of all
Brains. The runtime still works with the earlier framework using full
checks everywhere.

**Method.** Same signed-in customer, unpublished Responses draft, session,
exact Warm/Brief prompt below and GPT-5.4 mini 2026-03-17. Same run order:
Autonomous then Quick edit. Restore Consultative/Brief through the editor
and verify all ten draft sections before each run. Compare the last
API-8/assistant-5 run with API-8/assistant-6. One observation per mode per
build; client elapsed time includes submit and polling, not page rendering.

| Metric | Before | After | Reduction |
| --- | ---: | ---: | ---: |
| Autonomous client (s) | 63.838 | 51.252 | 19.7% |
| Autonomous worker (s) | 55.193 | 35.608 | 35.5% |
| Platform goal to save receipt (s) | 39.280 | 30.349 | 22.7% |
| Receipt to terminal goal (s) | 19.447 | 11.276 | 42.0% |
| Platform goal total (s) | 58.727 | 41.625 | 29.1% |
| Remote renewals | 32 | 14 | 56.3% |
| Renewal time (s) | 36.360 | 17.078 | 53.0% |
| Quick edit client (s) | 24.514 | 17.560 | 28.4% |
| Quick edit worker (s) | 19.285 | 11.879 | 38.4% |

The 45-second goal was met for worker and Platform goal, **not** client
elapsed time. The initial estimate of 5-10 renewals was not reached.
The new trace still includes live admission, model calls, write reservation,
actual handler execution and completion/receipt checks. Two ordinary
reads each had one remote check between the model and the tool rather than
four. The write had two (reservation and actual dispatch). No time-based
permission cache. Median renewal was 1.136 s vs 1.111 s. The change reduces
frequency, not the latency of each round trip.

Autonomous used four model calls (7.790 s) instead of five, three actions
instead of four and one segment, one executed save, no corrections or
Resume. The additional tool request verifies completion. Quick edit
used four calls (6.079 s) and three actions vs seven calls, five actions
and an empty-response correction previously. Quick edit has no remote
goal renewals. Its time improvement is **not** attributable to this hook.
Do not infer a general speedup from two non-identical model plans.

**Correctness and permissions.** Both saves produced Warm with the catalogue
instructions, Brief unchanged, no other effective edits or publication.
Two audited assistant saves, two fixture resets, no unfinished goals or
turns. Live readiness 200 for both Brains; anonymous assistant, Support
and Partner requests 401. Negative cases were injected in tests, not by
revoking a real customer's login during this live comparison.

- Full verification by default; only a trusted execution host can opt in.
  Internal checkpoints still verify the owner thread, budget, current
  invocation, segment deadline, conversation control, work ID, request
  revision, cancellation epoch, pause and segment lease. A failed local
  guard cannot grant permission. Live remote revocation is checked at the
  next protected boundary, not propagated as an instantaneous notification.
- Every model admission and write reservation, delegated scope check,
  receiver authorization, reconciliation, result and actual handler guard
  remain protected. Permission at the receiver still binds ownership and
  source pins to the same live draft. See the framework guide
  `docs/guides/bounded-read-write-workflows.md`.
- 131 focused framework and 135 runtime tests passed, plus 27 staging and
  9 workflow tests. The reproducible 0.8.72 build reruns host, budget,
  receipt and configured result tests. Includes stale epoch, revoked login
  before model/action/commit, stopped funding, no write after denial and
  ordinary guard fallback.
- Two test turns authorized separately within the existing token and
  spending caps. Combined addition: 8 paid attempts, 58,192 tokens,
  USD 0.04781775. Cumulative 19/19 turns, 558,646/2,000,000 tokens and
  USD 0.423294/0.85. Preserve the ledger and do not replay either request.

### 24 December 2026 | Fresh permission checks, second staging comparison

Regular staging only. API overlay 8 (`51ece5a22` with the existing exact-name
secret batch from `db03975f8`) replaces API overlay 7. Same registered
assistant, worker overlay 5, model, session, request and starting values as
the first comparison below. Autonomous ran first. The normal editor restored
Consultative and Brief between runs. No new framework, runtime or production
release. Each column is one observation per mode, not a percentile.

| Seconds | Overlay 7 | Overlay 8 |
| --- | ---: | ---: |
| Autonomous, client submit to observed result | 123.414 | 63.838 |
| Autonomous, worker start to finish | 115.941 | 55.193 |
| Autonomous, goal creation to save receipt | 78.810 | 39.280 |
| Autonomous, receipt to terminal goal | 40.857 | 19.447 |
| Autonomous, total Platform goal | 119.667 | 58.727 |
| Quick edit, client submit to observed result | 32.302 | 24.514 |
| Quick edit, worker start to finish | 18.185 | 19.285 |

- Autonomous: same 32 permission renewals, 5 model calls, 4 actions, 1
  segment, 1 executed write and zero corrections. Renewal time fell from
  93.959 to 36.360 s (median 2.779 to 1.111 s). Authentication, validation
  and issuance now account for 11.774, 9.815 and 11.173 s respectively.
  The overlapping Hibernate timer reported 384 statements in 14.812 s;
  it does not count direct JDBC. Model attempts took 8.458 s, tools 7.568 s.
  The sub-45 s goal remains unmet. Renewals still consume about 66% of
  worker time. Next investigate repeated same-boundary work in traces;
  do not skip later revocation checks or extend credential lifetimes.
- Quick edit: client timing includes polling. Do not claim a worker speedup.
  The model returned empty content for one next-step decision before the
  write. Built-in correction recovered. 7 model attempts (10.720 s) and
  5 tools (5.707 s), versus 4 attempts (8.180 s) and 3 tools (6.113 s).
  Median tool time fell from 2.154 to 1.046 s. One run cannot establish
  whether the additional decisions recur.
- Both runs: signed-in customer, one audited draft save each, Warm with
  canonical instructions and Brief unchanged. No other effective edits,
  publication, manual Resume or open turns. Assistant and Support ready;
  assistant, Support and Partner API requests without sign-in all returned
  401. Two turns, 12 paid attempts, USD 0.07988175 accounted. One extra
  Quick edit turn authorized within existing limits; read back its receipt.
  Cumulative 17/17 turns, 500,454/2,000,000 tokens, USD 0.37547625/0.85.
  No further turn available. Preserve usage, do not replay these saves.

**Implementation and checks.** Group the assistant binding reads in one
transaction. PostgreSQL sends the six parameterized post-lock reads together
on that transaction's connection. Each result must still contain exactly
one row. Unsupported databases retain separate reads. There is no fallback
on missing data or SQL errors. Each call independently checks ownership,
release and target, version, frozen fingerprint, secret revisions, integrity,
provisioning and current authorization. No permission cache. The staging
build takes only those read methods from current authority code; it does
not introduce external-worker registration. 568 focused backend tests
including real PostgreSQL, 27 staging tests and 9 workflow tests passed.

### 24 December 2026 | Regular staging latency comparison

The live test used the normal signed-in customer API, the Responses page task,
the same unpublished test draft and session, and GPT-5.4 mini (2026-03-17).
The draft was reset through the normal customer editor and all ten configuration
sections were checked before each run. Both modes received the same text:

> Use Warm tone and Brief answer length. Preserve answer breadth, next steps, prompts outside these presets and all other settings. Save the draft.

Starting values: Consultative and Brief. Both requests saved exactly once.
The only effective prompt change was Warm with its catalogue instructions.
Autonomous also listed answer length in the operation diff; its stored value
was identical. No release, publication, retries by the user or permanent
change to non-test resources. This is not an API import or full setup test.

| Timing boundary (seconds) | Previous | New |
| --- | ---: | ---: |
| Quick edit, worker execution | 22.871 | 18.185 |
| Autonomous, worker execution | 364.239 | 115.941 |
| Autonomous, Platform goal creation to save receipt | 276.552 | 78.810 |
| Autonomous, receipt to terminal state | 95.956 | 40.857 |
| Autonomous, Platform goal creation to terminal state | 372.508 | 119.667 |

Worker times are from the same execution table on both runs. Client
submission through observed result, including polling, was 32.302 s and
123.414 s respectively for the new runs. No matching earlier client time.
The earlier Quick edit was the reverse edit (Warm to Consultative, Brief
unchanged); the earlier Autonomous prompt and baseline were identical.
One sample per case, not a distribution or a causal model benchmark.

- Quick edit: 5 to 4 provider calls; 4 to 3 actions. Autonomous: 7 to 5
  calls, 4 actions, 3 to 1 segments. Zero corrections in both new runs.
- Autonomous renewal traffic: 32 requests, 93.959 s total (81% of worker
  execution), median 2.779 s. Within that total, 32.167 s authenticating
  the caller, 14.250 s validating goal and resource, 43.113 s issuing the
  signed capability; remaining time includes transaction and transport.
  Hibernate measured 384 statements and 29.337 s inside renewal, overlapping
  those stages. This excludes direct JDBC and external authentication queries.
  Never sum overlapping times. Paid attempt timers totalled 6.707 s
  (includes local budget handling), private tool HTTP timers 11.485 s.
- The save is not a blanket stop signal. Only an executed, matching
  receipt on a private write can supply completion guidance. The planner
  decides if more work remains; validation and source coverage still apply.
  There was no deadline yield on this run. Failure recovery and multi-step
  behaviour have regression tests, not a new live failure injection.
- Active goal renewals check the current editor, workspace, login, allowed
  paths, lifecycle, source pins, cancellation and exact active draft identity.
  Only the draft ID is selected instead of rendering the draft and catalogue.
  Full authorized reads and locked writes are unchanged. A different guard
  or later boundary always verifies again. No credentials are cached or
  deadlines extended. Support, Partner and assistant rejected anonymous API
  access (401). Two audit saves, zero unfinished turns.
- The comparison added 2 turns, 9 provider attempts and USD 0.05088825.
  Preserved cumulative usage: 15/16 turns, 402,795/2,000,000 tokens,
  USD 0.29559450/0.85. Do not replay these requests.
- Staging only: Platform/runtime `70674cef8` and isolated framework branch
  `codex/authoring-guard-once-01085`, `4f4a949c`. This is a pinned staging
  build, not a new Maven release. No production rollout. Next performance
  target: reduce round trips for the two live release checks, not the
  strength or freshness of their evidence. The earlier 45 s goal is unmet.

### 23 December 2026 | Release and regular staging

- Framework [0.8.76](https://github.com/Loom-AI-Labs/ai-fabric-framework/tree/ai-fabric-framework-v0.8.76), commit `51e3e4a9083b4a89b57ee39fb791cab79b7dda1f`. [Build](https://github.com/Loom-AI-Labs/ai-fabric-framework/actions/runs/51413379895) and [signed release](https://github.com/Loom-AI-Labs/ai-fabric-framework/actions/runs/51417669976) passed. Direct Maven Central downloads of the BOM and actions connector both returned HTTP 200. The earlier snapshot below is historical.
- Platform `207f0f106`: promoted runtime artifact `dsa-example` to the **staging** channel. The regular staging API loads the reviewed compiler delta and Console exposes **Responses > Conversation flow > Add background autonomy**. Verified with a real test-customer login: task editor, invalid second task blocks save, cancel retains the original configuration. No live customer release changed.
- **Paid application task:** isolated staging worker using that runtime image, the compiled private task fixture, a real OpenAI model and a controlled HTTPS receiver. The receiver persists a synthetic record and deliberately drops the POST reply. Missing write scope returned 403 with no provider call. Authorized work paused on the lost response. Explicit Resume completed with one POST, one HEAD using the same operation key, one stored effect and a final answer. Two model calls, 2,396 input and 86 output tokens, USD 0.000411. No business API/customer action was replayed. The test used disposable file-backed H2 for both chat and jobs, not a separate queue or database. This is not a full deployment of a new customer Brain through Console.
- **Packaged runtime regression checks:** isolated, network-disabled staging worker with synthetic model fixtures: 5 application task, 4 configured assistant startup and 25 durable goal tests passed. These are not paid assistant tests.
- **Paid regular Build with AI:** used the existing separate registered assistant (`rel-example`, framework 0.8.72) against one unpublished draft. Autonomous paused with `WORKFLOW_AUTHORITY_EXPIRED`; Resume saved Warm/Brief once with an EXECUTED receipt, then reported `AUTHORING_TOOL_OUTCOME_UNAVAILABLE`. Do not infer success from the receipt alone or replay the save. The terminal exception does not establish whether the tool response timed out or was otherwise lost.
- **Quick edit:** requested Consultative while preserving Brief. The tool reported SAVED but its diff set only the ID. The saved instructions were still Warm and the normalizer correctly classified the mismatch as Custom. Staging now expands an ID-only assistant selection within the permitted group to the full catalogue preset (`037bc9942`). Ninety focused tests passed. Replaying the exact edit with the deployed classes returned Consultative/Brief, full receipt and exact undo. The paid end-to-end repeat is **not** covered by this replay.
- Initial assistant usage changed from 4/6 to 6/6 turns, 13 to 22 provider attempts and USD 0.0622755 to USD 0.113784. Verify each mode on a fresh session, compare the saved draft and receipt, and require final success without manual Resume. Do not switch production or claim the separate assistant runs 0.8.76.
- **Staging retest:** approved turn-only top-up `staging-01085-assistant-20261223-04` increased 6 to 10 without changing USD 0.45, 600,000 tokens, expiry or prior usage. Verified the read-back receipt and the bounded renewal check. Do not issue a second top-up. Quick edit admission counted turn 7, then the existing provider guard rejected the first call. Provider attempts stayed at 22, tokens at 136,064 in and 2,608 out, and spending at USD 0.113784. No edit or billable call. GPT-5.4 mini reserves (400,000 x 750 + 8,192 x 4,500) nano USD = USD 0.336864; remaining USD 0.336216 cannot cover it.

#### GPT-4o mini qualification on the regular staging assistant

- The operator-approved trial only changed the three model settings and disabled model reasoning effort on the existing staging assistant. Same image, deployment, private access, approval, metering volume and effective limits. Restart checks verified a single writer, unchanged usage and denied retired keys. The overlay does not alter a published Brain configuration. A future Coolify redeployment from the original manifest restores GPT-5.4 mini; see [staging operations](../../../../../../../../infra/staging-candidate/README.md).
- The Console reopened the same test session. Use the new **turn** for Quick edit, not an older goal's status, and verify a new goal ID for Autonomous. The test target is an unpublished, unreleased synthetic draft. These results do not qualify GPT-5.4 mini or promote this model to production.
- **Quick edit (turn 8):** GPT-4o mini, three calls, USD 0.0033762. SAVED with one EXECUTED receipt. Read-back confirmed Consultative, its exact catalogue instructions, Brief and unchanged remaining configuration.
- **First Autonomous repeat (turn 9):** three calls, USD 0.0027726. COMPLETE and one EXECUTED receipt, but the draft was wrong. Four new inactive paths such as `/promptConfig/tone` left the effective preset at Consultative. Undo through the customer API restored the entire previous prompt configuration. No retry of the completed write.
- **Fix `afcc3fb0b`:** resolve abbreviated preset selections to the real `/promptConfig/aiBehaviour/<group>` path before checking scope, use the catalogue rather than truncated copies for named selections, preserve custom instructions and omit unchanged selections. Both recorded edits and exact undo passed in an offline instance of the staging API image with the new overlay. 77 focused Platform tests passed.
- **Regular staging rollout `dbed69ef3`:** the read-only overlay changed only the assistant change handler and its result class. Verified signed access, retired credential rejection, readiness and retained approval/usage. Another 124 assistant and permission tests, 23 staging checks and 9 fresh-assistant checks passed.
- **Final Autonomous repeat (turn 10): not passed.** New goal, same request, verified Consultative/Brief baseline. Two GPT-4o mini calls (USD 0.00195495). A write attempt paused with `AUTHORING_TOOL_OUTCOME_UNAVAILABLE`. One ordinary Resume on that same goal paused with `AUTHORING_RECEIPT_UNRESOLVED` without another model call. The user-facing operation list and staging Platform database both showed **zero** committed operations for the goal. Draft read-back remained Consultative/Brief. No publication or forced retry. The attempt counter is not a receipt. The precise cause of the unavailable response is not established.
- **Stop point:** 10/10 turns, 30 cumulative provider attempts, 185,989 input + 3,633 output = 189,622/600,000 tokens, USD 0.12188775/0.45. The three GPT-4o mini turns cost USD 0.00810375. No allowance reset, extension or production rollout. Keep this goal paused. Do not replay an unconfirmed write. Before another live qualification, distinguish timeout, expiry, pre-save rejection and response loss in protected diagnostics; verify recovery against an authoritative transaction outcome, including the case where a committed response is lost. A further new turn needs separate authorization.
- Separate availability issue: the registered Support and authoring runtime readiness checks were 200. The customer Support session returned 503 `SUPPORT_NOT_CONFIGURED`; the staging API could not resolve the old staging Desk host. No Desk change.

### 23 December 2026 | Staging recovery follow-up

The 10-turn stop above is historical. The first top-up allowed **16 turns**
on the same staging ledger. After two GPT-4o mini recovery decisions,
the remaining 402,049 tokens could not cover the GPT-5.4 mini reservation
of 408,192. A second approved top-up raised only staging's effective limits
to **750,000 tokens and USD 0.65**, keeping 16 turns, the same expiry and
all usage (10 turns, 32 calls, 197,951 tokens and USD 0.12318525).
Both receipts and the bounded renewal check passed. No production change.

- **Receiver:** Console locks the request and goal as it does for the write.
  After checking the active session, owned editable resource, grant, segment,
  action and exact operation key, it either returns the matching committed
  receipt or closes the absent operation in the encrypted work record. A
  delayed request for a closed key cannot mutate the draft. Both outcomes
  use the existing database. No new queue, table or general retry service.
- **Transport:** a regular receipt search can legitimately return HTTP 200
  and an empty list. The old staging relay discarded the recovery marker,
  causing exactly this response even to the new client. The private gateway
  now preserves the marker only for goal status resolving a draft update or
  undo. It also no longer cuts off a goal call at 12s when the client can
  wait up to 40s within its actual authority. This timeout mismatch is a risk,
  not proof of the cause of the original missing response.
- **Planner:** the initial successful reconciliation proved the attempted
  save had not committed, but GPT-4o mini asked the customer to check
  internal receipts. The follow-up supplies recovery guidance for a resumed
  goal only on a corresponding rejected, closed write in the protected
  checkpoint. The first guidance patch missed revision one because there
  is no user directive before a follow-up. Recovery guidance now uses the
  checkpoint independently of that optional field. The model chooses the
  next in-scope edit. A recorded success
  is reused, not dispatched again; missing or mismatched proof still pauses.
- **Scope:** the regular staging assistant uses a pinned compatibility
  overlay on its existing 0.8.72 release, not an upgrade to 0.8.76. See
  [staging runbook](../../../../../../../../infra/staging-candidate/README.md#01085--build-with-ai-draft-receipt-recovery)
  for the reproducible build, mount, checks and rollback. Reapplying the
  original Coolify compose alone removes this staging override.
- **Failed historical goal:** after the gateway fix, Resume correctly
  distinguished a closed attempt from an existing save. It did not finish
  the original edit. GPT-4o mini asked for internal receipt details. With
  revision-one guidance and GPT-5.4 mini, planning continued, then a read
  stopped with `WORKFLOW_DISPATCH_INTERRUPTED`. A further normal Resume
  ended in `AUTHORING_TOOL_OUTCOME_UNAVAILABLE` on a read (0 ms client-side
  failure, no additional write dispatch). The final state was FAILED, with
  zero operations in the API and database and unchanged Consultative/Brief.
  Do not reset or replay that goal.
- **Latency mitigation:** previously each renewal reloaded frozen release
  evidence twice for host identity and three times for scoped issuance.
  `0eec5974e` checks it once at each boundary. No authority or credentials
  are cached between calls. The original signed two-minute limit, permission,
  revision, cancellation, ownership and active-release checks still apply.
  A 0 ms client failure alone cannot establish which local check stopped it.
  The pre-retest baseline was 10 turns, 36 provider attempts, 229,832 tokens
  and USD 0.15026475.

#### Paid GPT-5.4 mini checks on regular staging

One signed-in test customer, one unpublished draft, no versions or releases.
The existing session was reused. All requests used the normal customer API,
not an administrator draft patch. No production traffic was changed.

| Request | Outcome | Draft read-back | Provider calls | Additional USD |
| --- | --- | --- | ---: | ---: |
| Fresh Autonomous, before automatic continuation | PAUSED on temporary authority expiry after two reads, then COMPLETE after one manual Resume of that goal | One EXECUTED save, Warm and Brief, all other prompts unchanged | 4 | 0.0202575 |
| Fresh Quick edit | SAVED on the first request | One EXECUTED save, only tone changed to Consultative, exact catalogue instructions, Brief retained | 5 | 0.03503475 |
| Final fresh Autonomous, no intervention | COMPLETE in 373 seconds across three segments | One EXECUTED save, only tone changed to Warm, exact catalogue instructions, Brief retained | 7 | 0.03914925 |

`aeb9030dc` adds automatic delivery of RESUME only for a still-active
request with a nonterminal, resumable checkpoint and no open question.
Eligible pause codes: WORKFLOW_AUTHORITY_EXPIRED, WORKFLOW_DISPATCH_INTERRUPTED
and AUTHORING_TOOL_OUTCOME_UNAVAILABLE. At most one continuation per segment
and three per goal. This does not extend login, budgets or goal lifetime.
Each continuation uses the existing authorization, control and reconciliation
paths. An unresolved receipt is not an eligible reason. An expired login,
user pause, cancellation or authority denial requires the normal user flow.
All 161 focused Platform, 56 current runtime, 8 staging compatibility, 27
staging operations and 7 gateway checks passed.

**Final live verification:** the final request used the regular staging API
and GPT-5.4 mini (2026-03-17). Customer sign-in, readiness, execution and
read-back passed. Staging recorded request revision 1, cancellation epoch 0
and a single operation. The runtime yielded twice on segment deadlines,
including once **after** the save, then completed without a duplicate write.
There was no manual Resume, user follow-up or publication. Older failed goals
remain historical. This live run exercised native segment continuation, not a
forced loss of the HTTP response. The separate Platform paused-checkpoint
path, delayed writes and committed-reply loss are covered by automated tests.
Quick edit passed before the final autonomous-only polling change.

**Remaining constraints:** 373 seconds is slow for a preset change. The final
ledger was 13/16 turns, 52 provider attempts, 332,995 input and 7,614 output
tokens, USD 0.24470625/0.65, with no active request. The three new requests
cost USD 0.0944415. Only 409,391 tokens remain versus the 408,192 reservation
per GPT-5.4 mini call. The next call may fit but another multi-call edit
cannot be assumed to fit. No additional top-up or production rollout.

### Background delivery contract
1. Publish an explicit `APPLICATION_TASK` in the existing workflow bundle. Use exact task-to-profile bindings, not a fallback specialist. Ordinary chat is request-bound. Private tasks use the same bounded planner, registered actions, delegation ceiling, limits and signed release. Default to READ actions. Explicitly enable writes only for a private connector that supports invocation binding and receipt reconciliation (FW1/FW2). Keep existing managed authoring writes and worker contracts intact.
2. Use the default runtime DataSource only. Flyway already owns `ai_conversation_message`, `ai_conversation_orchestration_state` and `ai_specialist_execution`. The last holds encrypted input, lease, checkpoint, usage and status; it is not another conversation log. Do not create a second database, connection pool, queue, scheduler, JVM or container. Verify persistence and schema before advertising readiness. A retained volume supports restart; a replacement with only AWS configuration does not restore lost work.
3. Admit only canonical, owner-scoped messages from a signed private backend with explicit workflow and profile scopes. Pin tenant, deployment, release, bundle, owner, conversation, turn, source and spending authority. Store only encrypted derived claims, never the bearer token. An application grant expires with its signed assertion. Resume requires the same owner and permissions under fresh authentication. Build with AI keeps its renewable Platform authority and separate business receipts.
4. Return a work ID immediately. The SDK owns claims and checkpoint recovery. Check authority, conversation epoch, cancellation and budget on every segment. Bind status, pause, resume with optional user clarification, and cancel to that ID. Finalize once in the same conversation. Erasure must fence work and remove content, not financial records.
5. Qualify the compiler, installer environment, capability negotiation, runtime admission, encrypted database reopen, expiry, resume, cross-owner denial, cancellation and ordinary-chat/authoring regressions offline. Never enable the feature for older images that cannot attest to the storage and host contract. Keep any live rollout separate.

### Implemented scope and operation

This section describes the staging candidate, not a production release. Sections 1-11 retain the original assessment and future migration rationale. Application tasks support reads and explicitly selected connector writes. Build with AI retains its existing Platform handlers and receipts; it has not been converted to a generic third-party API.

**Configure.** In Console, open Responses > Conversation flow > Add background autonomy. Set a task code (for example `CATALOGUE_REVIEW`), select its profile and installed actions, and review the execution limits. A write selection requires a positive write limit within the action limit; keep it at zero for read-only tasks. Publish with a compatible runtime. Use a distinct task code for each binding. This is an opt-in workflow entry point, not a second workflow layered over a configured conversation team, managed author or external worker. Omitting the task code on an ordinary chat request does not start a job.

**Deploy.** Require `background-application-task-v1`, an enabled spending guard and the verified release status `checkpointStore: BRAIN_CHAT_DATABASE`. Use one persistent PostgreSQL database or a mounted H2 file for this Brain. Reuse the normal chat migrations, datasource, runtime keys and execution host. Multiple datasources, in-memory H2, missing columns and read-only storage are not supported. Do not provision an additional database or copy job data into the Platform database. The separate unmanaged Docker export disables metering and is deliberately blocked for this feature; connector placement is a different choice.

**Optional write contract (FW1/FW2).** Require `background-connector-write-v1` and verify `protectedWrites: true` after deployment. Select a private installed REST action with explicit `requiresConfirmation: false`, a fixed HTTPS POST URL, and route `idempotency-header: Idempotency-Key`. No dynamic target, provider profile, projection, MCP tool or interactive confirmation is eligible. Use an authenticated connector with a distinct high-entropy key of at least 32 characters per deployment. Never supply the connector key, receiver override, operation or reference in a prompt.

1. The signed application caller needs `workflow:write` in addition to execute, profile, action and resource scopes. A host operating under a valid claim binds action, owner, receiver, work, release, revision, logical operation, parameter digest and lookup flag into an opaque, short-lived reference. The connector checks it before invoking the business API. User-supplied trace or task parameters cannot grant permission.
2. The receiver must **durably deduplicate** by `Idempotency-Key`, preserving the result and its receipt alongside the effect. The connector's one-use reference is short-lived and local to its process, not a substitute for receiver deduplication. Do not log the reference. For a committed POST return 200, 201 or 204 with exactly one `LoomAI-Operation` equal to the key and one `LoomAI-Receipt` (opaque non-sensitive ID, 1-128 letters, digits, dots, underscores, colons or hyphens). Response text is not a receipt.
3. Only a definitely uncommitted POST may use 422 with matching `LoomAI-Operation`, `LoomAI-Uncommitted: true`, no receipt, and optionally `LoomAI-Invalid-Field` naming the supplied field to correct. Do not classify transport errors or an ambiguous reply as validation failures.
4. A lost or unproven reply pauses the operation. On resume the connector checks **HEAD on the same URL with the same key**, not a second POST. Return the same committed receipt headers for a known effect. A missing receipt, 404 or timeout is still unknown. Keep the work paused until reconciliation; do not start a new job as a retry. The Brain does not add a second database or replay customer writes after a disk loss.

**Call from the application's trusted backend.** Use the normal private, signed end-user context for this owner, tenant, deployment and conversation. It needs the chat message/query permissions and the published profile's required permissions, including `workflow:execute`, specialist and selected tool scopes. Supply these through verified identity, never in the JSON. The public widget does not receive these permissions.

```http
POST /api/chat/me/conversations/{conversationId}/messages
Content-Type: application/json
Idempotency-Key: review-one

{"applicationTask":"CATALOGUE_REVIEW","query":"Review my selection."}
```

1. Save the `workId` from HTTP 202. Retry a lost response with the same body and idempotency key. Do not submit a second goal.
2. Read `GET /api/chat/me/conversations/{conversationId}/work/{workId}` as the same owner. Inspect `goal.state`, `goal.requestRevision` and the returned questions or final `goal.answer`. Closing the client does not cancel the goal.
3. For `WAITING_FOR_INPUT`, a clarification can resume the same work. The following assumes the latest revision is 1. Use a fresh signed context when required. A clarification cannot change the profile, source permissions or budget.

```http
POST /api/chat/me/conversations/{conversationId}/work/{workId}/control
Content-Type: application/json
Idempotency-Key: clarification-one

{"command":"RESUME","requestRevision":1,"directive":{"query":"Office."}}
```

4. Use the same control URL for `PAUSE` or `CANCEL`, with the current revision and no directive. Use a new key per distinct command. On HTTP 409 refresh status before deciding whether to retry. Another owner cannot inspect or control the job.
5. After a process restart retain the same database, encryption and fingerprint keys, and compatible pinned release. Never reuse an expired grant. If the Brain's disk is lost, rebuilding from AWS configuration restores capabilities, not in-flight jobs. Start a new request. Conversation erasure removes job content while retaining the accounting record.

**Local verification.** The actual compiled fixture drives private HTTP handler and scheduler tests with synthetic reads and stubbed model responses. File H2 covers close/reopen; PostgreSQL 16 covers completion, clarification and cancellation, including duplicate admission, owner checks, stale controls, deletion and retained accounting. No live tenant, paid inference or infrastructure change was used. Release gates remain a compatible runtime image, Console/API update and an opt-in staging smoke check before broad rollout.

### Earlier FW1/FW2 candidate qualification (superseded)

The candidate uses the framework **actions connector only** from `codex/background-writes-01085` at `e344a2ee` (`0.8.75-background.1`, core `0.8.75`). This is a local candidate, not a public Maven release. Reproduce it by installing the connector from that checkout into the build's Maven repository before building the runtime:

```sh
mvn -f "$FRAMEWORK/ai-infrastructure-module/ai-fabric-actions-connector/pom.xml" -Dgpg.skip=true install
mvn -f ai-infrastructure-module/pom.xml -pl ai-fabric-runtime,ai-infrastructure-generic-rest-connector -am package
```

- Qualification used 86 framework connector tests, 175 focused runtime/REST tests and 295 Platform tests. The Console type check and seven workflow browser groups passed. The compiled Platform fixture matched the runtime fixture after canonical serialization.
- The private staging worker ran image `92580485a457` with packaged runtime SHA-256 `c7e7b40be335600a671ad3ed46c922b954c8f2a761ddc14780405b4312043c96` and connector SHA-256 `a972f88c3eabedd04f8baaa4c8479c7ed2a1e98b1df3051e9dcb1d3d6f879d91`. This is an isolated test overlay, not an image for promotion. Do not rely on inherited base image release metadata.
- 5 application tests passed: signed loopback HTTP admission and status, denied write, success, missing response, unresolved receipt then confirmed receipt, replay, clarification, owner isolation and cancellation. In the lost-response case there was one POST and two HEAD checks with the same logical key. Build with AI passed 4 configured authoring and 25 durable goal tests on that image.
- The staging harness in `infra/staging-candidate/BackgroundCheck.java` uses the application's packaged classes plus separately mounted test classes, fixtures and test libraries. Compile the launcher with the JUnit Platform launcher on its classpath. Run `tasks`, `quick` and `goals` separately via Spring Boot PropertiesLauncher with `loader.main=BackgroundCheck`, the test directories on `loader.path`, and `LOOMAI_BACKGROUND_CHECK=staging-isolated`. Use an unprivileged, network-disabled, read-only container with temporary writable `/tmp` and `/app/data` (Lucene startup). Never mount live secrets or Brain volumes.
- The model and business receiver were simulated. These are not paid model, external receiver, registered customer deployment or public Console tests. The existing staging assistant's separate readiness and autonomy checks passed. No traffic switch. Before promotion, publish or distribute the pinned framework dependency through the approved release process, build matched images, qualify the API and Console upgrade against the staging schema, and run a dedicated receiver and model smoke test.

## 1. Decision

Keep Build with AI as an independently configured, published Smart Brain. Make it a consumer of ordinary installed actions, task profiles, bounded execution, optional background goals and evidence-based completion checks. Keep the LoomAI APIs that understand a draft, decide who owns it, check proposed changes, save and undo. Every business will still own its corresponding APIs. **Equal capabilities do not mean equal access.**

A customer should be able to replace "read my draft, validate it, save it, prove it" with "read my order, validate the requested change, save it, prove it" using configuration and their own APIs, without a bespoke runtime build. Installing the customer example must expose no LoomAI administrative capability.

| Gap | What works today | What must change | Priority |
|---|---|---|---|
| Actions | Six Java handlers use the ordinary action registry and governed invocation. The Brain chooses actions; the Platform enforces access. | Replace the handlers with published definitions and routes. Preserve the trusted caller, fresh work permission, typed validation, receipts and response fidelity. | First: a lost response must never cause a second write. |
| Background execution | Autonomous chat already runs the framework loop. Build with AI additionally has a resumable goal host. External workers have another host path. | Make the existing runtime host accept a published, authorized application workflow without pretending that every caller is a LoomAI editor or external worker. | Second: no new agent engine, queue, service or JVM. |
| Completion | The framework already checks proposed completion. The current runtime knows the names, fields and coverage rules of the authoring application. | Move domain-specific facts to the business API. Configure what evidence counts for each task and evaluate it with reusable runtime logic. | Design with actions, qualify before writes go live. |

An embedded connector changes **where** action code runs. It does not create task permissions, make a request resumable or prove a write succeeded. The current assistant is already one application; moving to the generic engine is a product parity decision, not a promised memory saving.

### Framework approval requested first

For the recommended standard connector path, **FW1 and FW2 only** were approved for staging. FW3 is a separate decision if custom completion must also apply to unbound, ordinary autonomous chat. None of these requires another planner. Do not publish a framework version until the contract tests prove the patch necessary and sufficient. If an existing extension passes the same tests, use it and drop that patch.

## 2. Evidence and limits of this assessment

Source review: Platform/runtime at `852b6045d` (including staging commit `ee343561f`); [consumer version](../../../../../../../../ai-infrastructure-module/pom.xml) 0.8.75. Inspected the **tagged** framework source `ai-fabric-framework-v0.8.75`, commit `a80b947a5b58c9d1aaaa656c4aee54144c2ec773`, not the older modified adjacent checkout. Recheck both pins before work. The prior staging readback showed a healthy managed assistant v21 on 0.8.72. A successful embedded Workspace v2 release on 0.8.75 was not an assistant migration. This is not a new live qualification or a production version claim.

Related decisions: [configured assistant](010_75_BUILD_WITH_AI_CONFIGURED_SMART_BRAIN_MIGRATION_AND_BOUNDED_WORKFLOW_PLAN.md), [goal lifecycle](010_76_GOAL_DRIVEN_FULL_AUTONOMY_AND_ADAPTIVE_AUTHORING_PLAN.md), [conversational autonomy](010_77_REUSABLE_CONVERSATIONAL_AUTONOMY_INTEGRATION.md), [external workers](010_82_PRODUS_MCP_PROGRESS_AND_DURABLE_EXTERNAL_WORKER_ORCHESTRATION_CHANGE_PLAN.md), [embedded rollout](../../../../../../../../infra/platform-database/EMBEDDED-CONNECTOR-RESULTS.md).

### What the code actually does

| Surface | Evidence | Migration implication |
|---|---|---|
| Platform call | `ConfiguredAuthoringRuntimeClient.message/startGoal` uses canonical conversation messages with `configurationWork`, task, release, bundle hash and `goalMode`. `ChatRuntimeController` dispatches ordinary chat, bounded work or durable submission. | Keep one message entry. Quick edit is already a bounded workflow, not necessarily one model call. |
| Installed tools | `AuthoringNativeCapabilities.add` supplements installed action scopes only for one configured deployment/customer/tenant. `AuthoringToolActionContributor.getHandlers` registers four reads and two writes. `AuthoringPlatformClient` sends a fixed receiver, service identity and work metadata. | Replacing a Java class with six URLs alone loses authorization and failure semantics. |
| Compiler | `WorkflowAssistanceCompiler` validates task mappings, goals, delegation and capabilities. `WorkflowAssistanceBundle.authoring()` currently infers authoring from a missing entry point. `BUSINESS_CHAT` has a delegate-only manager; `EXTERNAL_WORKER` pins a different contract. | An ordinary goal must not qualify for authoring by omission. A chat-only manager is not equivalent to the setup profile. |
| Runtime authority | `RuntimeConfiguredWorkflowDispatcher` binds an authoring session, approved conversation, workflow policy, checkpoint store, delegated scope and completion. `RuntimeDurableGoalHost` routes external claims separately and renews authoring claims via Platform. | Extract the shared lifecycle; preserve actual owner, cancellation epoch, revision, source versions and per-segment permission. |
| Controls | `ConversationHandoverController` protects work status and control with `configuration:author`. `AuthoringGoalService` owns business grants, directives and UI projections; the SDK executes segments. | Authorize by stored work owner and binding. Do not simply remove the scope or issue it to customers. |
| Completion | `AuthoringCompletionContract` distinguishes checked, saved and preview evidence. Dispatcher uses a scoped status read for root goal coverage and reconciliation. `AuthoringSourceCoverage` understands definitions and routes. | Preserve root versus delegated checks and preview versus saved state. Model-visible facts alone are not the transaction record. |
| Release | `CoolifyDeploymentProvider.provision` rejects embedded placement for the installed managed assistant. `ManagedAssistantRuntime` adopts an existing app and checks budget continuity. `DeploymentReleaseVerificationService` counts native names separately from actions with provenance. | Migrate service binding, artifact, deployment and verification together. Do not delete the guard as a shortcut. |

## 3. Proposed AI Fabric changes for review

### Already available: reuse without a new framework API

- `ai-fabric-core`: `BoundedWorkflowRunner` reserves steps before dispatch, records effects, handles corrections, pause, bounded continuation, delegation and reconciliation. `BoundedWorkflowStep` sets the workflow operation ID and uses governed action invocation. `WorkflowExecution.Authority` already exposes `verify`, `reconcile`, `validateCompletion`, `validateDelegatedCompletion`, `observation`, correction and scope hooks. A completion finding already goes back to the planner within its budget.
- `ai-fabric-execution`: reuse `DurableGoalExecutionHost`, `WorkflowExecutionBindingProvider`, `GoalExecutionRequest/Claim`, durable gateway, leases and checkpoint store. Auto-configuration expects one effective host and binding provider. Route to adapters inside that host. Do not encode a third meaning into `externalGoal` or register competing beans.
- `ai-fabric-actions-connector`: `ConnectorActionParamDefinition` and metadata mapper support nested parameters, visibility and `resolveFrom`. `ActionRuntimeContextParamSupport` replaces model-supplied values for bound fields, including `workflowOperationId` and `workflowWorkId`. Keep those. Do not add a second operation-ID generator or a LoomAI-specific handler to the SDK.
- `ConversationalAutonomyStep` supports opt-in active-request execution, knowledge search, confirmations and an optional conversation team. Its active-turn store is not a scheduler. Do not turn every ordinary chat request into a persisted background job.

### FW1. Bind a trusted workflow invocation to a configured connector action

**Why:** today `ActionConnectorExecutor.buildTrace` carries identity, request, conversation and related context, not a verified per-segment work binding. Generic metadata lookup can supply a value but is not proof of permission. A stable work ID alone cannot fence a cancelled or superseded segment. A model parameter, browser header or editable URL must never confer this power.

**Candidate contract** in `ai-fabric-actions-connector`: optional host-supplied binding provider for a *pinned* action/receiver, using the verified `ActionContext` and current lease. Return a small, opaque, short-lived invocation reference; the receiver must verify it against the authenticated service, work, action, revision and expiry. Transport it in a dedicated protected connector envelope field, never in normal parameters, generic template variables, model evidence or trace logs. No new root credentials or signing scheme in the SDK. Coordinate the matching connector DTO and route changes in LoomAI.

- Use the current workflow operation ID for the business receipt. Keep status lookup's referenced operation distinct from the current check. The existing transport key is generated per execution; do not treat it as the logical receipt key. Reuse a stable, namespaced logical key for qualified writes where receiver deduplication requires it. Never derive scope from a model-supplied identifier.
- A required binding with no trusted provider, mismatched audience, stale revision or missing lease stops **before dispatch**. Do not silently send a plain request. Only the exact pinned connector for that action can consume the envelope. Keep default REST, MCP and non-workflow behavior unchanged; fail publication for unsupported combinations.
- Gate: demonstrate a correct invocation, a forged parameter/header, substituted action/receiver, expired segment, cancellation and a cloned Brain without authority. Prove the reference cannot reach an arbitrary route, logs, planner, error response or checkpoint. If existing context injection and receiver lookup prove all those properties without the new field, omit FW1 and record the evidence.

### FW2. Preserve uncertain writes through the connector boundary

**Why:** `ActionConnectorExecutor` can retry a keyed write and return a failed result after a transport exception. `DefaultGovernedActionInvocationService` maps an unsuccessful result to FAILED but a thrown write exception to OUTCOME_UNKNOWN. A connector failure after the receiver committed can therefore look like a rejection. That is a source-level risk, not evidence of a live duplicate.

**Proposed contract:** preserve a typed distinction for a qualified write: not dispatched, explicitly rejected without commit, executed with receipt, or outcome unknown. Use the existing governed unknown outcome (for example, propagate a dedicated indeterminate-dispatch exception on that path); no new result vocabulary unless necessary. A business JSON field or untrusted error string cannot assert a safe retry. Preserve the existing read path.

- Disable automatic redispatch in the SDK and connector engine for these writes. An idempotency key alone is not proof that the receiver deduplicates. A lost connection, malformed response after dispatch or missing success receipt means unknown. Reconcile with the authorized status tool; a missing receipt is not proof that nothing happened.
- Preserve typed, bounded, receiver-authenticated validation findings for an explicitly uncommitted rejection. Never mark authentication, cancellation, permission, funding or network failures as validation repair. Existing receipts survive a later failure of narration.
- Gate: inject failure before send, after commit but before response, during response decoding and after receipt but before checkpoint. One logical write, at most one effect, no second dispatch on resume, identical receipt on reconciliation, otherwise visible pause. Regress ordinary REST, confirmation-free and confirmed writes, MCP, standalone and embedded transports.

### FW3. Optional extension for unbound active chat only

An explicitly bound task can already implement the authority hooks. Ordinary chat constructs its authority inside `ConversationalAutonomyStep`, including its existing required-RAG completion check. If the same optional completion policy must apply to free-form active chat **without** a published task binding, add a small host-provided completion hook there. Compose it after mandatory built-in checks, never instead of them; retain delegated isolation. No provider means unchanged behavior. No rule language, business field names or domain requests in the SDK. Test both policies together, absent-policy parity and denied evidence. Defer FW3 for the first migration: any Brain can instead opt into a named workflow.

**Not requested:** a second LLM loop, a new conversational endpoint, domain validators, an unlimited retry setting, raw context forwarding, new scheduler, framework knowledge of drafts or API documents, or a global change to spending or confirmation defaults.

## 4. Shared target design

```mermaid
sequenceDiagram
    participant U as Console or customer app
    participant P as Application backend
    participant R as Smart Brain runtime
    participant F as AI Fabric workflow
    participant C as Configured connector
    participant A as Authorized business APIs
    U->>P: Goal, selected resource and sources, preview or edit
    P->>P: Verify actor and issue scoped work reference
    P->>R: Existing conversation message with published task binding
    R->>R: Check owner, release, policy and budget
    opt Background goal
        R-->>P: Accepted with work ID
        R->>P: Recheck permission for each segment
    end
    R->>F: Bind profile, allowed actions and effective limits
    loop Until complete, blocked, paused, cancelled or limited
        F->>C: Governed action with trusted context
        C->>A: Pinned operation with scoped identity
        A-->>C: Authorized facts, typed findings or committed receipt
        C-->>F: Approved observation
        F->>R: Proposed completion
        R->>C: Scoped status read only when required
        R-->>F: Accept or give bounded factual feedback
    end
    R-->>P: Canonical result, progress and operation references
    P-->>U: Preview, saved changes, review, undo or resume
```

The model chooses the next step. This diagram shows responsibilities, **not** a fixed order that forces a tool call every round. A safe answer from existing context can finish without actions. A named profile can call a specialist only inside its published permissions. The application supplies trusted scope and acts as the system of record, not a second planner.

### One configuration model, independent choices

| Choice | Values | Consequence |
|---|---|---|
| Conversation flow | Standard / Autonomous | Existing `providerConfig.conversationalAutonomy`. Leave unchanged for existing Brains. |
| Named task execution | Quick edit / Autonomous | An explicit task uses its published profile, not a second pass through the default chat manager. Quick edit is request-bound; Autonomous can use a background goal if configured. |
| Lifetime | Active request / Background allowed | Background is opt-in, not implied by the word Autonomous. Requires persistent execution store, renewable identity, configured limits and safe status/control. |
| Completion | Model decision / verified outcome | Optional evidence for declared effects or selected work. Does not force every answer to use tools. |
| Placement | Embedded / Separate | Same action definitions and connector engine. Only the trust boundary and transport change. An independent customer connector remains supported. |

**Future publication shape for the broader migration** (illustrative, not the implemented input). Extend the existing `behaviorConfig.workflowAssistance` schema, not another workflow file. Keep `profiles`, `policy`, `goal` and `taskBindings`; compile the additional fields into the signed, hashed bundle. Do not blindly post this fragment:

```json
{
  "entryPoint": "APPLICATION_TASK",
  "taskBindings": [
    {"task": "ACTIONS", "profileId": "api", "completionRef": "draft-outcome"}
  ],
  "execution": {
    "allowQuick": true,
    "allowBackground": true,
    "workAuthorityRef": "installed-work-authority"
  },
  "completionPolicies": [
    {
      "id": "draft-outcome",
      "checkAction": "authoring_check_candidate",
      "writeAction": "authoring_update_draft",
      "statusAction": "authoring_get_work_status",
      "undoAction": "authoring_undo_request",
      "requireReceiptForChanges": true,
      "requireSelectedItemCoverage": true
    }
  ]
}
```

Use the existing installed action names, versions and credential references. The authority reference selects an approved backend connection, never a URL, key or permission typed by the model. Validate the status tool is READ, the mutation is WRITE and each referenced action is installed and authorized for the profile. A guide profile has neither a write requirement nor write permission. The compiler derives effective requirements per operation; a preview inherits **zero writes**. No capability inferred from the task name.

### Proof this is not another assistant-only feature

Create a second independent template, e.g. a supplier catalogue draft editor, against a local synthetic service. Bind its own `read_catalogue`, `read_selected_items`, `check_changes`, `get_change_status`, `save_draft` and `undo_change` to the same execution model. Give it different field names and a distinct owner. Demonstrate both lifetimes, a rejected change, partially satisfied selection, lost reply, cancellation and undo. There must be no Java change, installation of an authoring profile, LoomAI tool key, `configuration:author`, assistant endpoint or special deployment ID. The two templates must use the same framework, runtime and connector image digests. A stock read-only Brain remains simpler and needs none of this setup.

## 5. Workstream A: ordinary configured actions

### A1. Preserve the receiver, replace the action registration

Create one versioned Platform-owned action pack using ordinary action and routing definitions. The source of truth for the six inputs, descriptions, access mode, evidence projections and action identities is this pack. Generate the template references and validation fixtures from it. The application still implements the business API. A registry entry is not permission to use it.

| Published action | Access | Required behavior and parity check |
|---|---|---|
| `authoring_get_context` | READ | Current authorized draft, editor focus, schema, requested definitions and safe secret references. Preserve selective views: omitted settings are not empty settings. |
| `authoring_read_selected_sources` | READ | Retain source/version selection and operation filters, attachments, text, links and paging. Reject another session's source and stale or withdrawn selections. Treat documents as data, not authority. |
| `authoring_check_candidate` | READ | Validate the candidate against current state, return diff, findings, change and save intent, preview coverage. May record advisory state; **never** changes the target draft. |
| `authoring_get_work_status` | READ | Return authorized receipts by operation or page, saved coverage, latest candidate coverage and current scope. Support both Quick edit and goal status; never infer success from an empty page. |
| `authoring_update_draft` | WRITE | Exact authorized changes, atomic save, idempotency, real receipt and diff. Preserve unrelated fields, unknown JSON and references. No extra confirmation for requested draft saves. |
| `authoring_undo_request` | WRITE | Bind a fresh operation ID to the original saved operation in this work. Undo only the scoped change, once. Deny forged, stale, unrelated or already-undone targets. |

Keep `AuthoringToolController`, `AuthoringToolAuthentication`, `AuthoringDraftOperations`, `AuthoringResourceService` and their normal ownership and validation checks. The existing internal receiver is `POST /api/internal/configuration-authoring/{sessionId}/{turnId}/{action}`. The separate `/authority` renewal operation is **not a seventh model tool**. Keep its existing secure receiver behind a generic host authority adapter. Keep Console endpoints for sources, proposals, manual apply, undo, controls and history.

### A2. Preserve identity across the connector

1. The application backend verifies login or delegation, workspace, target and edit rights. Bind the request to the initiating actor, application identity, conversation, selected resource, allowed paths, task, action set, source versions, release and expiry. A shared assistant deployment's own customer ID is **not** the customer's edit grant.
2. At submission and each segment, intersect the published profile, current authorization, selected sources, task, preview mode, specialist restrictions and remaining budget. At the receiver revalidate membership, resource state, session/turn, grant, release, issuer, audience, action, request revision, cancellation epoch and segment. Late writes from a revoked or stale lease cannot commit. Existing signed service identity and secret storage stay authoritative.
3. Use a generic approved service connection to resolve the protected invocation reference to the required verified headers and path parameters. Match an exact destination, method, path template and action. For LoomAI preserve the current header/identity checks or translate a verified reference **inside the receiving Platform** to that same verified caller. Do not trust generic user metadata or add a global header-forwarding option. Credentials are injected only by the matching protected connection; no forwarding across redirects. Never send LoomAI credentials to a customer-controlled separate connector.
4. Keep a workflow operation ID per mutation, distinct from the message idempotency key, source operation ID, prior operation being undone, connector delivery key and work ID. Quick edit uses the existing turn namespace, goals the existing work namespace. Duplicate ID plus same action/input returns the prior receipt; changed payload or actor conflicts. Do not cache a success across users or lease revisions without reauthorization. Store the business mutation and receipt together.
5. In the common connector engine extend `ActionExecuteRequestDto`, guarded route resolution, `TraceContextSupport`, `RestActionExecutionService` and result handling as needed. Do not expose the protected binding via ordinary request templates or object dumps. Disable transparent retries on both hops for the pack. Preserve the current 15-second-or-remaining-authority request ceiling, 512 KiB response cap, redirect refusal, cancellation and approved private self-hosted origin restrictions. Reject a missing protected binding, not the whole category of unrelated customer actions.
6. Protect the Platform connection from template edits, imports, clones, prompt changes, guessed names and same-name shadowing. Verify action and route fingerprints, secret reference revision, authority issuer and receiver at publish, preflight and startup. Keep normal user-defined actions editable. A copied template may contain schemas, never working permissions, previous receipts, or customer history.

### A3. Separate safe model evidence from verified effects

The native handler currently places projected Platform data under `result`. The generic handler normally uses `data` and automatic evidence limits (including 12,000 characters, depth 6 and 10 items per list in the reviewed SDK). It also treats failed responses differently. A blind switch risks losing schema, nested mappings, correction details or the receipt itself.

- Define a bounded, versioned **business response** for preview, validation, status and receipt. Keep authorization and domain-specific projection in Platform. Translate to typed safe facts at the connector boundary. Use explicit selected fields and paging where necessary; retain automatic evidence for ordinary actions. No general evidence bypass, no raw attachment or secret values in prompts or logs.
- Keep the verified receipt reference and typed effect separate from truncated display evidence. Current-state assertions come from a governed status READ under the same grant, not from model prose, an uploaded file, or an unverified arbitrary status field. If a large contract does not fit, send a reduced authorized page with a continuation reference. Never count a truncated set as complete.
- Test nested arrays, optional versus required fields, numeric precision, more than ten operations, large API schemas, non-2xx validation findings, secrets canaries and redacted logs. Compare effective changes and available evidence, not just HTTP status.

## 6. Workstream B: reusable background goals

1. **Publish explicit entry points.** Extend `WorkflowAssistanceCompiler`, `WorkflowAssistanceBundle`, workflow action discovery, startup readiness and capability manifests. Add the proposed application-task entry point with task-to-profile bindings. Keep `BUSINESS_CHAT` and `EXTERNAL_WORKER` semantics. Replace the implicit "no entry point = authoring" convention during the bounded migration. Reject unknown or unsupported combinations; do not silently switch execution modes. Preserve manager-only chat delegation, direct task execution and setup's ability to delegate subsets without widening the root grant.
2. **Use the canonical message contract.** Preserve `POST /api/chat/me/conversations/{conversationId}/messages` and its idempotency key. Translate the current Console request to the shared task descriptor in the trusted backend. An authenticated business backend can supply its own registered task and bounded work reference. No client-provided permissions, release destination, arbitrary profile, grant issuer or inline secrets. Active request returns the answer; durable submission returns accepted status with the existing work identifier. Duplicate submission attaches to existing work, not another run.
3. **Extract one runtime host, not another service.** Refactor `RuntimeDurableGoalHost` and `RuntimeConfiguredWorkflowDispatcher` into shared admission, binding, segment and result logic plus small adapters for source access, authority renewal and receipt/status projection. Resolve the adapter from the server-stored published binding. Maintain the single SDK host and provider. Keep the external-worker path and its transaction fencing, event ordering, wait and proposal contracts; do not reuse external jobs for a normal task.
4. **Bound continuation.** Reuse protected SDK work records, canonical conversation ownership, active lease and checkpoints. Restore the pinned release/profile and fresh scoped actor on every segment. Preserve finite elapsed time, per-segment action/write/model/repair caps, no-progress limits, provider accounting, cancellation, approved source revisions and a single active writer. Renew a short permission only within still-valid root authority. On logout, expired grant, source withdrawal, changed ownership or human takeover, pause or cancel as appropriate. Never manufacture a user message or retry a paid call to keep progress moving.
5. **Generalize controls without weakening access.** Reuse `GET .../work/{workId}` and `POST .../work/{workId}/control`. Resolve by conversation, authenticated owner, tenant, release and stored binding; continue checking the authoring scope for LoomAI. Require the corresponding explicit application permission for another product. Enforce idempotent controls, latest revision and cancellation epoch. Keep progress, pause/resume, cancel, instructions while working, source updates, operation pages and terminal results. A directive is not a permission grant. No cross-work disclosure, including via events, message history, export or deletion.
6. **Define lifecycle honestly.** Continue safely through request disconnect while the authorized host is available. If a deployment or server is lost, do not promise recovery of unfinished AI work. Offer a fresh request after inspecting actual saved state and unresolved effects. Never manufacture receipts or replay unknown writes just because a checkpoint is missing. Do not move Brain history or vectors into Platform storage for this feature. Preserve history erasure, scoped tombstones and accounting separately.
7. **Keep consent separate.** Existing conversational confirmations and human review remain authoritative. Background work pauses for a required decision and resumes only against the real approved receipt. A task needing a confirmation channel that is not available cannot dispatch that write. A configured no-confirmation write still works when authorized. Do not turn all writes into approval prompts.

Current UI wording can stay **Quick edit** and **Autonomous**. Do not make Quick edit a separate implementation or remove its bounded corrections. A named task may remain interactive only. Other Brains need not enable background execution, pay for it or run another container.

## 7. Workstream C: configurable completion without a rules engine

Let the model decide what to do and when to propose completion. The host verifies only an explicitly configured effect or evidence requirement. Do not evaluate answer style, confidence or keywords as transaction criteria.

**Ownership:** the receiver calculates business facts (for LoomAI: `AuthoringSourceCoverage`, existing findings, requested scope, saved or candidate state). A compiled task policy names the read, validation, effect and receipt bindings and selects applicable checks. Runtime evaluates bounded typed outcomes through `WorkflowExecution.Authority`. The SDK runs the existing decision/repair loop. No hard-coded LoomAI action names, field paths, prompt fragments or knowledge namespaces in the framework.

| Situation | Required evidence | Result |
|---|---|---|
| Explanation, guide or optional suggestion | No declared mutation | Allow a grounded answer. No artificial status call or save. |
| Preview or active Engage app | Authorized candidate and findings; when coverage is required, complete candidate coverage or qualifying unchanged state | Show preview and missing items. Zero writes. Never claim saved. |
| Requested change checked, not saved | Latest relevant check says a save was requested and there are changes | Return a bounded finding to the model. Require a later executed receipt for the scoped write. A validation pass is not a save. |
| Candidate has new blocking findings | Typed receiver finding, or verified rejection with `committed:false` | Allow bounded correction when policy permits. Do not require repairing unrelated pre-existing warnings. |
| Already correct | Receiver attests the current saved state satisfies the selected work | Complete without a redundant write. No-op is a distinct result. |
| Multiple saves or a refined candidate | Valid operation receipts plus current authoritative state | A later authorized change can differ from the advisory check. Do not require equality to the last checked object. Preserve requested manual override and unrelated edits. |
| Selected operations only partly covered | Current receiver reports actual selected set, versions, missing mappings and remaining operations | Feed back only the missing portion; do not replace successful work. No fixed API-specific order. |
| Undo | Authentic undo receipt tied to the previous receipt and current state | Show undone, never count the superseded save as the final effect. |
| Lost or ambiguous reply | Scoped status READ for that exact work/action/operation and original request fingerprint | Accept only matching confirmed evidence. Otherwise pause as unresolved, never repeat the write. |
| Permission, funding, consent, stop, genuine missing input | Current trusted decision | Stop or pause visibly. No semantic repair of a denied operation. |

**Preserve current distinctions:** Quick edit and delegated completion currently use the checked-versus-saved rule. The autonomous root additionally calls the status action for current coverage. Do not require a short delegated step to prove the entire root goal, or make Quick edit validate an unrelated bulk goal. Conversely, do not accept a claimed save merely because the model skipped an advisory check. For explicit requested effects, obtain independent proof of a real receipt or an authorized no-op. A saved, editable but incomplete draft may be reported as saved with findings, never as live or fully successful.

Use stable status codes plus safe, actionable details and exact work references. Keep the current bounded feedback and authorized status-only read path. Count status checks, reconciliation and validation traffic in diagnostics and applicable action/time limits. Persist evidence after each effect, not just at the end. Delegate only the authorized task, paths, input references and operations. If validating completion needs more authority than the caller has, surface a blocker rather than expanding privileges.

## 8. Platform, Console and installation

### Configuration and UX

- **Responses > Conversation flow:** keep Standard / Autonomous. For eligible published task profiles expose an optional background toggle, availability, effective limits and the reason if unavailable. Never represent normal active chat as restart-safe.
- **Existing workflow/profile editor:** extend `CustomerWorkflowAssistance.tsx` and its backing compiler, not a duplicate page. Select installed READ/WRITE actions, allowed delegates and named tasks. For verified results, offer the receipt/status action, required outcome and selected-item coverage. Validate the selections against installed schema and ownership; make JSON optional. A simple read-only case needs no receipt setup.
- **Actions and integrations:** show the six definitions, route ownership, scopes, evidence and receiver readiness in the same catalogue as other actions. Managed destinations and credentials remain protected. Credentials grant access to the receiver, not authority to edit someone else's draft. No user-visible renewal action.
- **Build with AI panel:** keep page hints, attachments, pasted text, API document links, authorized MCP sources and selected operations; no mandatory detailed prompt. Keep Quick edit, Autonomous, progress, edit instructions, pause/resume/cancel, visible remaining work, diff, manual edits after AI, undo and prior read-only history. Distinguish checked, previewed, saved, already correct, partial, waiting for input, confirmation, unavailable and published. Preserve customer, delegated staff, developer staging-only and read-only views.
- **Updates and health:** show action-pack, profile, completion-policy, runtime and placement changes before apply. Verify the actual published hashes, receiver binding and supported modes. Avoid user questions for missing internal planning fields. No new menu, app or account type.

### Release and self-installation

1. Replace synthetic capability injection in `DeploymentConfigCompiler`, `AuthoringNativeCapabilities`, template generation and action discovery with the installed signed pack. Update release authority, preflight, `DeploymentReleaseVerificationService` and runtime readback to require ordinary action provenance, not the native-name exception. Require exactly one provider per action. An unavailable receiver, incompatible schema or unsupported execution capability blocks this release, not an unrelated Brain.
2. Separate application ownership from placement. Keep the existing managed release frozen. Qualify a new private target with the regular provisioning flow and the approved embedded artifact. Check invocation and administration credentials separately. Do not adopt a separate connector's handles or silently flip placement on an existing target. Keep the managed guard until positive replacement verification, then retire the special provisioner path for migrated installs.
3. Preserve `connectorPlacement=SEPARATE` and independent customer-hosted installation. The same engine supports both, with verified transport and destination restrictions. A customer can run its own configured pack on its own network; never export the hosted LoomAI connection, signing material or operator grants. Update `SelfHostedManagedAssistantBootstrap`, installer images, manifest, environment generation, upgrade checks and [installation guide](../../../../../../../../infra/self-hosted/CONNECTORS.md). Verify fresh install, upgrade and rollback using pinned published image digests. No new worker required.
4. Do not reset spending or history by creating a fresh application. Record provider grant, usage, pending reservations, store identity, source refs, release pins and open work before transfer. Preserve existing financial records, conversation ownership, receipts, retention/erasure and ability to open historical work. Only one writer may hold a live grant. Keep trusted application settings and business receipts separate from customer-editable configuration. Revalidate secret references, never copy plaintext into templates, exports, logs or Git.
5. Capture an equal-work baseline on the actual assistant: idle and warm memory, peak RSS, CPU time, startup, tool p50/p95, failed lookups and provider calls. Compare like-for-like image/resource limits; this change can increase memory on a previously lean native assistant. A healthy process alone is not proof of functional readiness. No budget increase, resize or production change implied.

## 9. Delivery order and stop conditions

| Phase | Deliverable | Exit test before proceeding |
|---|---|---|
| 0. Baseline | Capture exact deployed versions, installed definitions, grants, settings, sanitized representative inputs and expected outputs. Inventory all host-specific code and current tenant/account variants. | Reproduce existing Quick edit and Autonomous behavior with synthetic receivers, capture historical failure cases and define reference metrics. No real model calls. |
| 1. Contract proof | First try the existing SDK with configured actions, a real connector and controlled failure injection. Produce a per-hop trace of identity, operation ID, response projection and effect. | Record which FW1/FW2 guarantees are missing. Owner reviews any changed SDK scope **before** framework implementation. No patch just to match a proposed design. |
| 2. SDK and connector | Implement only approved generic deltas and matching transport; qualify standalone and embedded builds. | Run framework Maven build, connector and consumer contract tests, including default-unconfigured parity. Pin a verified immutable dependency and image for integration. No automatic release or overwrite. |
| 3. Shared named workflow | Extract runtime host/authority adapters, add compiled task and completion policies, progress and isolation checks. Reuse durable store and one effective gateway. | An unrelated business template completes both lifetimes, including recovery and controls, without authoring code or operator scope. No regression in ordinary chat, explicit specialists, MCP or external workers. |
| 4. Assistant parity | Install the six ordinary actions, map the nine profiles, bind business APIs and replace completion logic with the common contract. Keep the existing Console experience. | Run section 10 on a private fixture with native handlers disabled. Zero duplicated dispatch, no loss of fields, no unauthorized effects, no duplicate action registration. |
| 5. Packaging and Console | Guided configuration, installation, provenance, upgrade and rollback, tests for both placements and a separate customer connector. | Local Docker install from pinned images, apply, restart, rollback and readback with all service boundaries intact. No public traffic. |
| 6. Staging | New isolated private release, synthetic data and its own non-spending fixture. Read-only comparison or recorded inputs, never mirror real writes. | Verify through regular Console: actual message, progress, saved configuration, Undo, ledger and health. Separately qualify real-model quality only with approved funds. No claim of real-model parity from scripted tests. |
| 7. Production decision | Present evidence, known limitations, version/digest list and tested rollback. | Separate approval. Drain, switch once, verify, then remove the bounded migration path. Do not migrate other Brains automatically. |

### Switch and rollback procedure

- **Before:** confirm the current release and configuration, editor access, target reachability and capacity. Back up encrypted application bindings and state. Stop new work only for this assistant. Drain or explicitly pause outstanding goals. Reconcile all in-flight mutations, reservations and pending confirmations. If a paused goal cannot safely resume on the new pinned contract, finish it on its original release first or defer the switch. No automatic replay of old goals.
- **Switch:** stop the old writer before transferring shared authority. Use one audited binding change to the verified version, target, release, capability hash and scoped connection. Confirm the Console resolves that exact release, the old credential cannot write, usage never decreases, and both execution choices reflect reality. Check a fresh test session and read-only historical session. Keep prior artifacts and data for recovery.
- **Rollback:** freeze new submissions and fence the candidate, reconcile receipts and spending before restoring the previous binding. Preserve acknowledged draft edits, new receipts and recorded spend; never restore a stale database over newer writes. Restore access only for the previous verified writer. If receipts cannot be reconciled, leave writes paused with a visible reason. No fallback to direct generation.
- **Removal gate:** after an agreed observation period with no active old work, remove duplicate registration, native tool transport, hard-coded authoring completion checks, implicit entry-point inference, obsolete service flags and native verification exemptions. Retain Platform's domain APIs, source ownership, business receipts and history. Reject obsolete contracts explicitly. Do not keep two permanent execution paths.

## 10. Acceptance matrix

Source inventory: [assistant template](../../../../../../../../Platfrom/backend/src/main/resources/assistant/configuration-assistant-workflow-v1.json), `ConfigurationAssistantTemplate` and `AuthoringTaskIntent`: **13 task bindings, nine profiles and 18 editor sections**. Snapshot the actual published bundle separately; do not overwrite operator tuning with template defaults. Run both modes across all permitted tasks, including expected no-write and denied outcomes, and cover all editor aliases. Existing [area checks](../../../../../../../../verification-support/autonomous-build-with-ai/area-matrix.mjs) and [resource checks](../../../../../../../../verification-support/autonomous-build-with-ai/resource-area-matrix.mjs) are a starting point, not complete evidence.

| Task | Profile | Minimum proof |
|---|---|---|
| ACTIONS | api | Import selected OpenAPI operations from file, text and URL; read back definitions and routes; preserve required fields, optional filters and identity. |
| CONNECTIONS | api | Update only the selected route; keep secret references, auth mode, unrelated routes, field mappings and existing MCP restrictions. |
| KNOWLEDGE | data | Cover Knowledge, Documents, Live data and Storage sections. Preserve unrelated sources, ownership, entity schema and existing storage selection. No actual upload or indexing implied by a draft. |
| DATA_PLUGIN | data | Update an owned private plugin draft; preserve unsupported settings, deny archived edits, do not install or publish. |
| BEHAVIOUR | responses | Edit instructions and response policy, including conversational autonomy, without changing other provider settings. |
| MODELS | models-search | Supported provider/model selection and bounds; no provider secret exposure, unrequested upgrades or spend. |
| SEARCH | models-search | Retain vector, hybrid, RAG and reranking choices, source restrictions and external-processing consent. |
| ENGAGE | workspace | Draft branding changes; active app stays preview-only. No domain, publication or activation side effect. |
| HUMAN_SUPPORT | workspace | Edit handover/review settings without creating a real ticket, changing a live assignment or contacting Desk. |
| SPECIALISTS | teams | Preserve manager instructions, existing specialist constraints and missing optional fields. No new tools or authority. |
| DOCUMENT_PREPARATION | documents | Selected document excerpts, chunking and evaluation settings; preserve available findings. No indexing or paid evaluation. |
| KIT | guide | Guide and Action reviews are read-only. No write, approval, provisioning or grant. |
| BRAIN_SETUP | setup | Broad multi-area task; allow narrower delegation, two sequential saves, progress and per-operation receipts, preserve untouched sections. |

### Cross-cutting release gates

- **Harbor regression:** use a fresh synthetic Brain. Import product search, product details, delivery policy, confirmed enquiry and receipt lookup. Verify all five definitions and route pairs from the saved draft, not the answer. Repeat with a subset, one already correct, one missing required mapping, eleven or more items, a correction after validation, and a time-out after commit. Preserve `priceGbp`, `stock`, `adjustableHeight` and safe evidence selection. Never send an actual enquiry. The separate supplier example proves these checks are reusable.
- **Execution and truth:** test check-only, no-op, preview, valid non-publishable draft, latest save after check, selected coverage, delegated versus root completion, corrected input, undo, duplicated submission, unavailable status, lost response and interrupted narration. A save is not publication. A queued goal is not completion. Require exact machine-state assertions independent of the answer.
- **Isolation:** wrong owner, account, staff grant, release, conversation, resource, operation, source revision, specialist, nested path, profile, receiver and secret revision. Attempt counterfeit authority in a document, copied pack and editable parameters. Deny without disclosing another user's resource, sending to an unapproved receiver or recording a mutation. Support's existing permissions must not expand.
- **Lifecycle:** segment rollover at zero remaining actions/writes, corrections exhausted, no progress, expired authority, logout/revocation, human takeover, pause/resume, directive, cancel during write, competing claim, restart, erasure and duplicate terminal notification. Compare before/after usage, unique effects and audit events. Zero new writes after cancellation takes effect; reconcile any effect already committed.
- **Regression:** exercise REST, MCP, conversation confirmation, no-confirmation writes, retrieval requirements, history-only answers, managed tasks, conversation teams and external worker replay. Preserve current source filters, secret handling, extra/manual JSON, response modes and no forced retrieval on unrelated reads.
- **Test suites to extend:** SDK `ActionConnectorExecutorTest`, `DefaultGovernedActionInvocationServiceTest`, `BoundedWorkflowStepTest`, `BoundedWorkflowRunnerTest`, `DurableAIExecutionGatewayTest`, `ConversationalAutonomyStepTest`; Runtime `ConfiguredAuthoringStartupTest`, `WorkflowAssistanceBundleTest`, `AuthoringCompletionContractTest`, `RuntimeAuthoringBudgetTest`; Platform `AuthoringAuthoritySecurityIntegrationTest`, `AuthoringDraftOperationsIntegrationTest`, `WorkflowAssistanceCompilerTest`, `AuthoringSourceCoverageTest`, `ReviewedAuthoringMoveTest`; Console browser checks and Docker/Spring integration with the real engine and a local receiver.
- **Pass criteria:** every safety, permission, state, control, installer and rollback case passes; zero duplicated/unauthorized effects, credential exposure, false success or lost settings. Record attempts, observed receipts, corrections, elapsed time, memory, CPU and failure reason per scenario. Pre-agree performance limits against the baseline. Compare first-pass completion, unnecessary clarifications and recovery separately from hard gates on identical fixtures. Keep real model and cost comparison marked pending until authorized. Do not upgrade on aggregate scores that hide a failing area.

## 11. Implementation handoff

Paths below are repository-relative. They are the first review points, not instructions to change every file.

| Owner | First review points |
|---|---|
| Framework (separate repository, tagged source) | `ai-fabric-actions-connector` executor, protocol, metadata mapping and evidence; `ai-fabric-core` governed invocation, active chat admission and workflow hooks; `ai-fabric-execution` goal host SPI and gateway tests. |
| Shared runtime | [Workflow package](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow), [chat entry](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/web/ChatRuntimeController.java), [conversation control](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/web/ConversationHandoverController.java). |
| Shared connector | [REST engine](../../../../../../../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest), [embedded host](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/embedded/EmbeddedConnectorHost.java). |
| Platform | [Assistant business APIs](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant), [workflow compiler](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/specialist/WorkflowAssistanceCompiler.java), [release and placement services](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service). |
| Console | [Conversation flow](../../../../../../../../Platfrom/ui/src/brain/ConversationAutonomyEditor.tsx), [workflow editor](../../../../../../../../Platfrom/ui/src/components/customer/CustomerWorkflowAssistance.tsx), [assistant UI](../../../../../../../../Platfrom/ui/src/assistant). |

**Decision requested:** review the two connector guarantees, shared named workflows and completion bindings. Defer optional free-form chat customization unless explicitly requested. The first implementation milestone is a no-spend parity and failure-injection harness; no version publication, live release, funding, configuration or customer data change is part of this plan.
