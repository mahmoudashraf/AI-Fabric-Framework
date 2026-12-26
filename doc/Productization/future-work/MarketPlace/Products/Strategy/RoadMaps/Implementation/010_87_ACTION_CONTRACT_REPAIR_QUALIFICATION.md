# 010.87 | Nested action contracts and bounded correction

2026-12-25 UTC. Staging Build with AI only. Follow-up to the
[authorization qualification](010_87_STAGING_AUTHORIZATION_QUALIFICATION.md).
The previously recorded **after** release is this comparison's **before**.
No public framework publication, shared compiler promotion or production change
was made during this comparison. See the later [release audit](010_87_STAGING_AUTHORIZATION_QUALIFICATION.md#release-audit-after-the-01088-publication)
for what reached Central and which services actually consumed it.

## Reason for the change

A later inspection of the synthetic Autonomous traces found that all four
correction-bearing runs in a 12-run diagnostic sample initially submitted
`op` instead of `operation`. Two of those were in the matched comparison.
Their next proposals unnecessarily added the read wrapper `/configuration`
to paths. These are observable requests and rejection codes, not a claim
about private model reasoning. All 12 requested FULL, including successes.
The exact cause of the prior Quick edit correction was not established.

## Implementation

- Framework `fd5fd875`, documentation `f879fb2c` on the local framework
  candidate branch `codex/workflow-authority-01087`. Typed object/array schemas
  support a public, illustrative example and conditional field presence
  (`requiredWhen`). Validation and feedback use the same required-field
  rule. The example neither supplies missing input nor grants permission.
- For rejected, structurally invalid typed parameters, the workflow can
  show the planner a bounded location, missing names, short unexpected
  identifiers and enum choices. No submitted values, exception text,
  resolved server credentials or alias replacement are used to generate
  this hint. This is not a second retry engine. Native JSON Schema and
  receiver-specific validation paths retain their own behavior.
- The inline catalogue on a local six-tool projection was 9,139 characters
  before empty metadata removal (above the 8,192 limit), 6,355 after.
  This keeps the contract visible without changing the limit. Compaction
  operates on the projected prompt, not the executable registry.
- Runtime `22bba220d`: check and save share a definition requiring
  operation and relative path. SET/UPSERT need a value. UPSERT/REMOVE_ITEM
  need a key. The Platform still validates scope, named-item identity,
  protected fields, authorization, idempotency and persistence. No
  business path normalization or parsing of model prose.
- Staging pins `830e23e83`. Managed assistant `ver-example`, same signed
  workflow, settings, five file hashes, GPT-5.4 mini and reviewed
  RENEWABLE_V1 policy. Old `rel-example` / `dsa-example` replaced by
  `rel-example` / `dsa-example`, APPLIED_VERIFIED / PASSED. Same local
  snapshot coordinate `0.8.82-01087-SNAPSHOT`, different immutable image
  `sha256:112e84224299fbb575f32faa9443f88a7b7da828daacea32672fe62a8a1641f3`. Only the core library and three compiled authoring
  contributor files changed in the Boot archive. Image configuration
  checked against the base except for source revision labels.

## Verification method

132 selected framework tests and 179 selected runtime tests passed. Docker
was unavailable locally for the Testcontainers precision test. The separate
loopback PostgreSQL 16 harness passed all 12 cases including both deadline
rounding variants. The 21 staging pin and recovery tests passed. These
are focused checks, not the entire product suite.

A non-authoring batch test submits a malformed line. The first attempt is
rejected, the next model request receives the nested position, required and
unexpected fields and choices, and only the corrected attempt executes.
Additional checks cover denial and uncertain outcomes, excluded internal
parameters, the shared preview and save contract, and catalogue size.

Use the same signed-in staging customer, unpublished draft, BRAIN_SETUP
task, Responses editor, no sources, same command and polling cadence as
before. A simple request asks for Warm and Brief (already Brief).
The larger one asks for Technical, Advisory, Detailed and Off. Start at
Consultative, Grounded, Brief and Contextual every time. Require a fresh
turn, relevant specialist, manager response, one executed unpublished save,
readback of the ten configuration sections and exact restoration. Measure
submission to detected completion, not model time alone. Use cumulative
workflow model calls: the last provider diagnostic window can be shorter
than a multi-segment run.

## Matched results

Three live GPT-5.4 mini edits per row on each release, in the same order.
Times are seconds from customer API submission to the observed terminal
result, including polling, not browser rendering or setup. Calls and
corrections are **totals** for each row. Arrows mean before to after.

| Mode | Presets | Median (s) | Mean (s) | LLM calls | Corrections |
| --- | --- | ---: | ---: | ---: | ---: |
| Quick edit | Simple | 14.330 -> 14.038 | 14.064 -> 17.258 | 9 -> 10 | 0 -> 0 |
| Quick edit | Four | 17.122 -> 15.941 | 17.369 -> 16.430 | 10 -> 9 | 1 -> 0 |
| Autonomous | Simple | 34.363 -> 36.160 | 44.178 -> 35.882 | 12 -> 9 | 2 -> 0 |
| Autonomous | Four | 43.910 -> 42.284 | 58.756 -> 41.591 | 15 -> 12 | 4 -> 0 |

| Mode and size | Before: seconds / calls per run | After: seconds / calls per run |
| --- | --- | --- |
| Quick simple | 14.498/3, 14.330/3, 13.365/3 | 24.229/4, 14.038/3, 13.506/3 |
| Quick four | 17.122/3, 18.399/4, 16.585/3 | 15.941/3, 17.763/3, 15.585/3 |
| Autonomous simple | 34.363/3, 31.616/3, 66.554/6 | 38.217/3, 33.268/3, 36.160/3 |
| Autonomous four | 98.304/8, 43.910/4, 34.053/3 | 37.593/3, 42.284/4, 44.896/5 |

- Autonomous: 27 to 21 calls. Mean 51.467 to 38.736 s (-24.7%);
  median 39.137 to 37.905 s. The earlier long correction runs did not
  recur. The simple median still rose 5.2%.
- Quick edit: 19 calls both times. Mean 15.717 to 16.844 s (+7.2%);
  median 15.542 to 15.763 s. The first simple run used four calls
  without a correction. No overall Quick edit speedup demonstrated.
- Equally weighted mix: 46 to 40 calls (-13.0%), seven corrections
  across three edits to none. Mean 33.592 to 27.790 s (-17.3%),
  pooled median 25.008 to 28.749 s. The two modes have different
  latencies, so use the per-mode figures for product decisions.

Session handling: Console reuses an open session for the same user, draft
and task. The before set and the first 11 new edits shared a conversation;
these are fresh turns, not independent cold starts. The last submission
hit the 30-turn session limit (HTTP 400) before admission. At that point
the meter had advanced by 11 turns and 35 calls, with no active work.
Matched all 30 turn IDs to synthetic test records, closed only that
conversation and submitted the last request in a new one on the same
draft. The fifth call in that run was not recorded as a correction.
The table includes all 12 executed edits, not the cost of restarting
the session. No permission, retry, session or spending limit was relaxed.

## Reconciliation and limits

- Each of the 12 edits selected Responses, presented a manager-reviewed
  result, recorded one executed write and had exactly one distinct
  operation ID and one AUTHORING_WORK_DRAFT_SAVED audit row for the turn.
  All ten sections matched the expected draft after each write. No
  release or published version was created for the test draft. Restored
  the pre-test configuration after the last sample.
- Staging accounting: 223 to 235 attempts, 980 to 1,020 provider
  attempts, 161,312 input and 6,205 output tokens added, USD 4.41063525
  to 4.55954175 cumulative (+0.14890650). The provider delta agrees
  with the workflow counts. Readiness 200, reviewed release and image
  matched, API, ingress and recovery edge active, no temporary operator,
  active turns or pending goals. Anonymous API status denied (401);
  public gateway hid it (404).
- Small, sequential samples, different history depth and a simple
  request resembling the syntax example limit inference. This supports
  fewer expensive retries in these cases, not elimination of future
  errors. Live requests did not need correction; the feedback path
  itself was exercised with malformed input in a framework test.
  No claim of a full security audit or other customer workflow coverage.
  [Staging rollback procedure](../../../../../../../../infra/staging-candidate/README.md#01087--typed-action-contract-update).
