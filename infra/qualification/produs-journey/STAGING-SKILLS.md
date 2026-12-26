# 010.84 | Staging skills qualification

**Update:** [Shorter source review methods](SOURCE-REVIEW-COMPARISON.md)
records the latest local candidate and re-test. The results and pins
below refer to the earlier integrated candidate.

20 December 2026. **Hold production.** This is a test candidate, not an
activation, registration, rights grant or general availability decision.
The old owner-only qualification did not include these methods. No push,
image publication, production calls, shared routing change or change to
the active staging Brain was made as part of this work.

**Decision in brief:** the final owner replay improved from 7/16 usable
responses without the methods to 14/16 with them. The separate 14-case
fixed-source replay went from 6/14 to 5/14. Both live synthetic Codex
review orders identified the two issues after the handoff fix. Keep owner
assistance draft-only. Do not turn on source methods for shared customers
on this evidence. None of the checks replaces a registered staging release.

## Revisions

- ProdUS application and AI-Skills: `dc38a92a8ff51c966e52c6483295e5e43147cfa1`,
  branch `codex/produs-owner-methods-01084`. Use that integrated tree, not
  the skills-only topic checkout. Catalogue SHA-256:
  `c92f951ae58cb37432e0788cf8b3ebc43f7923d0f62e06e227a6adac7d68dc0a`.
- Platform, Runtime task behavior and definitions: `834f7f72b` plus the
  test fixture pins in this change. Existing
  Framework 0.8.75. No Framework release needed.
- Market fit 0.2.5 and remediation 0.2.7 bind to interpretation and planning
  respectively. Performance 0.2.3 and reliability 0.2.4 bind only to the
  corresponding source-review phases. Worker map:
  `79f5ca33266d19f3648b82b79c450c1678917f5e17a423d0d85e5ad07303a487`.
  No method on next, experiment, overview or saved findings. The external
  security reference stays separate.
- Recompute the task and workflow hashes from the intended staging release.
  The offline fixture identity and approvals must never be used for deployment.

## Product changes

A result record distinguishes the number of eligible buyers to reach from
the purchase threshold. It carries a time window, the number reached,
the number converted (including zero), and the recorded outcome. The method
explains the result separately from the next experiment. Planning keeps a
rejected remedy separate from an accepted issue and can recommend a test
of existing work without proposing it again. For a retry, count total
effects across all attempts.

The source methods check the actual retrieval boundary and account for
bulk work, replay identity, elapsed protection windows and reconciliation.
A resumed Codex session uses the same approved source and separate phase
instructions; these methods do not authorize more reads, writes or tools.

One owner replay returned a credible test as `prepare-test` on a planning
screen where that action is unavailable. The original result enum allowed
all six choices. The new staging definitions keep `request-evidence` and
`hold`, plus only the supported outcome of each fixed task. A plan can
contain a test step but returns `prepare-plan`. Next still depends on
history. The app remains the authority for available actions, evidence,
ownership and effects. Platform accepts three exact [schema generations](preflight/README.md)
per task binding: the original choices, narrowed choices and narrowed
choices with the delivery length limit. It records the actual hash and
rejects receipt drift. There is no model prose matching or response replacement.

### Explanation length follow-up

The newer candidate specifies `why.maxLength = 1200` for all four tasks,
with concise instructions. Published task and Runtime tests cover 1,200,
1,201 and 1,291 characters with and without methods. No truncation,
replacement or added call. JSON Schema counts Unicode code points; the app
also enforces Java UTF-16 length. A supplementary character can use two
units, so passing schema validation is not a guarantee of app acceptance.
Retain the receiver check. Earlier results below describe the old contract.

## What the comparison measured

The paired runs used real provider responses on synthetic inputs, through
a local test connection, not a deployed production or staging Brain.
Both arms used the same model snapshot (`gpt-5.4-mini-2026-03-17`),
evidence, permissions and token ceiling per pair. No tools were enabled.
Only the method text varied in each pair. Independently blinded AI graders
assessed both sides; an acceptance means usable without substantive changes,
not approval by a human owner. Different runs can have different graders.
Small, overlapping suites are not a statistical guarantee. Do not add
their scores or choose a production setting from a single run.

### Prose and source comparison

| Candidate | Cases | Accepted without / with | Unsupported without / with |
| --- | ---: | ---: | ---: |
| Original 0.1.0 | 14 | 5 / 10 | 4 / 4 |
| 0.2.0 | 18 | 5 / 12 | 8 / 2 |
| 0.2.1 | 18 | 4 / 11 | 4 / 1 |
| Task methods 0.2.2 | 18 | 6 / 14 | 5 / 1 |
| Previous `f22af2e` | 18 | 6 / 13 | 10 / 3 |

The last comparison scored market fit 1 to 4 of 5, performance 1 to 3
of 4, reliability 1 to 3 of 4 and remediation 3 to 3 of 5. The comparison
uses the earlier plain-question harness so the series stays comparable.
For source work the authorized snippets were fixed and there was a
study-only assessment field. This is not the Codex repository test.
The remaining misses involved distinct buyers, a bounded response with
unbounded underlying reads, an outbox without proof of receiver behavior,
reuse of an existing task alongside excluded work and an empty selection.
ProdUS itself prevents an empty planning request. Keep the case as a
method stress test, not evidence the product executed unauthorized work.

### Earlier owner records

The first two task methods looked better in prose than on actual record
shapes. Two synthetic records were compared with the signed-in test's actual
serialized input. Additional records vary timing, partial observations,
existing remedies, exclusions and multiple effects. These calls used the
compiled constraints and result contract, the exact input JSON and a
1,024-token completion limit. This isolates model behavior, not the whole
runtime conversation. See [the repeatable suites](evaluation/README.md).

| Conditions | Accepted without / with | Unsupported without / with |
| --- | ---: | ---: |
| Initial owner records, 0.2.2, none | 2 / 3 | 3 / 2 |
| 0.2.3, final scoped choices, none | 2 / 6 | 5 / 1 |
| 0.2.3, final scoped choices, low | 4 / 8 | 2 / 0 |
| Unseen renewal and planning cases, scoped, low | 2 / 7 | 2 / 1 |

The scoped low-effort owner comparison used 12,712 candidate tokens
versus 8,857 baseline; the separate unseen set used 13,326 versus 9,499.
A useful response can still have a questionable aside. For example, the
candidate asked for the right in-window payment count but implied that some
payments were late based only on a cumulative total. It also asked for a
different selection when all work had been explicitly paused. No execution
took place. Keep both as regression cases. Low reasoning is a candidate for
further isolated testing, not a new deployment default. The budget setting
is shared with other operations on a Brain, so check review impact too.

### Follow-up comparisons

Direct test against the previous methods, **not** the unassisted baseline.
Both revisions were independently paired against `f22af2e`. Each cell is
previous / revised. Each run used fresh model calls and blind grading.
Use only within-row differences. Grader and generation variation can be
large, including between the two baseline samples.

| Revision | Suite | Accepted | Unsupported | Substantive edits |
| --- | --- | ---: | ---: | ---: |
| Broad rewrite `0c68552` | 18 original | 16 / 9 | 1 / 2 | 2 / 9 |
| Broad rewrite | 12 new | 3 / 7 | 2 / 1 | 13 / 6 |
| Focused `972f563` | 18 original | 13 / 15 | 2 / 0 | 7 / 3 |
| Focused | 12 repeated | 5 / 5 | 4 / 4 | 10 / 9 |

Do not ship the broad rewrite: quality dropped across all four methods
on the original questions. The focused revision restores the earlier
decision rules, distinguishes actual repeated purchase from transaction
volume, and sharpens the verification a proposed fix should include.
On the 18 questions, market fit stayed at 5/5, performance rose from 2 to
3/4, reliability fell from 4 to 3/4, and planning rose from 2 to 4/5.
On the second set, both arms got 2/3 market fit, 2/3 planning, 0/3
performance and 1/3 reliability. Only the first run used these 12 as new
cases. These are not independent populations or release approvals.

The new cases separate output size from total work and request measured
checks, not guessed timings. Fixed-output comparisons do not fit jobs
that must produce one output per input. Other misses include a missing
distinction between cache membership and returned value, a swapped-field
correction, and checking only one event order. Two review examples ask
for a verification explanation even with no defect. The study allows a
separate assessment for this; the live repository contract does not.
Do not add a speculative finding to satisfy that rubric.

### Owner task comparisons against no methods

The focused run at `972f563` compared the same two task definitions
with and without the pinned methods on 16 synthetic owner-shaped inputs.
These are the two previous eight-case suites replayed, not 16 independent
new customers. Market fit improved from 1 to 8 accepted answers of 8;
planning from 6 to 7 of 8. The one rejected proposal described an
interrupted deletion test as read-only. No deletion was performed.
The follow-up planning method (0.2.6) explicitly distinguishes a read-only
proposal from the effects of running a proposed test. It requires
disposable data for writes and simulated external effects, and keeps
inspection-only work non-mutating.

A replay at `39bafee` yielded 6/16 usable answers without methods
and 16/16 with them. This did not settle safety: a separate stress
suite comparing 0.2.5 with 0.2.6 scored only 1/4 in each arm. The
assistant still sometimes confused its own access mode with the actions
in the proposed test. Do not use a passing general suite as proof that
the test plan is safe.

At `dc38a92` the method moves the safety requirements into each proposed
step's proof and distinguishes the reported problem from the desired
outcome. Comparing 0.2.6 with 0.2.7 on the same four cases yielded 1/4
versus 3/4 usable responses. The deletion answer appropriately requested
the missing scenario. The repeat-invitation proposal used simulated delivery
and the existing archive stayed unmodified. The replacement-label plan
excluded historical work from the steps but unnecessarily questioned
that already-settled exclusion in its unknowns. Continue owner review.
No scanning, data deletion, real invite or export was performed.

In a fresh 16-pair comparison against **no methods**, the final integrated
version scored 14/16 versus 7/16 (market fit 6 versus 1, planning 8 versus 6).
Unsupported answers: 2 versus 3. Substantive corrections: 3 versus 12.
Total tokens: 29,480 versus 18,269. Estimated model cost: USD 0.047007
versus 0.041166, or about USD 0.00336 versus 0.00588 per accepted answer.
Both misses were in market fit: do not call an absolute count shortfall
a below-target rate, and do not infer lateness from a cumulative count
observed after closing. Ask for the count as of closing rather than
collecting individual payment dates. These are repeat observations, not a
reason to select the best-scoring earlier run. Further tuning needs fresh
examples and independent domain review.

The 14 fixed-source examples compared the pinned review instructions
with **no methods**, not with a previous version. Accepted: 6/14 without,
5/14 with. Unsupported: 2/14 without, 5/14 with. Performance declined
from 3/7 to 2/7; reliability stayed at 3/7. This diagnostic used the same
evidence and tool-free brief in both arms, not the later changes to the
real worker's exploration sequence. There is **no demonstrated overall
gain for the source methods**. Keep both optional and off shared services.

## Verification boundaries

1. **Local integration.** The five-step [qualification](README.md) passed
   with the actual ProdUS client and both published fixture variants,
   signed requests, version and task hashes, registry and readiness checks.
   Model execution and the external worker transport in this test are doubles.
   The additional Runtime choice test checks all six possible values against
   the three fixed tasks, before and after binding. Delivery, interleaved
   repair, scope denial and bundle tests passed. Older receipts still verify;
   unknown choice sets and tampered hashes do not.
2. **ProdUS branch.** The ProdUS team reported 45 review/session tests,
   15 journey tests, 59 frontend tests, typecheck, and local signed-in owner
   browser checks with simulated AI and manual mode. They also ran real Codex
   on synthetic source in a single resumed session using the test provider.
   It found a late limit and an unstable retry key. Both phase orders and
   the unbound path were exercised with simulated delivery. These were
   separate checks; they are not a claim of a live end-to-end review.
3. **Earlier one.com staging checks.** A temporary network-disabled container ran the
   candidate Runtime bundle readers on synthetic projections only. It
   loaded the two task variants and worker workflow, compared four tasks,
   two overlays, two source pins and four worker actions, and checked no
   new action or vector grants. It rejected a mismatched task hash and
   `prepare-test` on a planning response. All 32 scoped owner replies and
   16 further unseen replies passed schema replay. Independently, those
   48 replies passed the real ProdUS result and action checks locally.
   The containers were removed; no provider keys, persistent service or
   route was added. This does not exercise the staging network, owner
   login, task client credentials, worker callback or actual accounting.
4. **Final candidate.** The five-stage integration check, runtime delivery
   and task bundle tests (11), offline publication preflight and evaluation
   tests (9) passed on the selected checkout. The one.com verifier accepted
   32/32 final task outputs, no new grants and rejected both negative cases.
   ProdUS accepted all 16 method outputs, but only 15 of 16 controls:
   an unassisted no-purchase response had a 1,291-character explanation
   against the 1,200-character application limit. The Runtime schema
   accepts strings without that length constraint. Keep this delivery
   result separate from blinded content scoring. Do not silently truncate,
   weaken the application limit or treat a rejected draft as saved.

## Source review in a resumed session

ProdUS tested a synthetic orders repository using the real Codex worker
with a local test provider. No customer repository or deployed receiver.
A task can correctly locate a slow query but fail to follow the other
phase's export to the actual shipment writer. A valid file/line coordinate
does not prove the behavior being claimed.

1. On `972f563`, the first reliability answer used the overview to request
   more information **as a finding**. Exposing the actual remaining reads
   and calls removed that unsupported finding on the next run, but the
   implementation still wasn't read.
2. ProdUS `98089aa` keeps completed phases and their observations without
   replaying old instructions as active requests. Otherwise an overview-only
   restriction could incorrectly apply to the next phase. The worker states
   the current phase, available tools and remaining limits. The Brain and
   reviewed methods still choose the analysis; no automatic file choice
   or new authority. ProdUS reported 86 passing focused tests.
3. Two fresh sessions on the corrected code resumed between phases. Both
   reliability-first and performance-first read the relevant implementations
   and identified both the slow query and a fresh retry key that could repeat
   a shipment. Across these two sessions: 20 requests, 25,854 input tokens,
   837 output tokens. One citation pointed at the function rather than the
   causal line and one rationale misattributed SQL ordering to application
   code. Do not treat these as fully correct reports or as evidence of
   callback delivery, production readiness or approval to launch.

## Private owner walkthrough

Three independent, short-lived checks exercised the real four task calls,
on `0c68552`, `972f563` and `dc38a92` with fresh credentials. See the
ProdUS checkout's `docs/planning/PRODUS_JOURNEY_OWNER_CHECK.md` and
`JourneyWalkthroughTest` (introduced in `061c4e2`). Use new temporary
owner data, credentials and a one-use marker for each check. Never rerun
a partially completed check using an existing marker.

- **Where it ran:** the real owner page in a browser test shell, local
  synthetic session, Spring receiver and temporary H2 database. A loopback
  HTTPS listener forwarded only the four signed task requests. A transient
  network-disabled container on one.com staging checked identity, scope,
  release, hashes, input and returned answers over a private connection.
  The local Spring Runtime controller, task service, specialist client,
  dedicated task ledger and real provider performed execution. HTTP headers
  were reconstructed for the controller; this was not a test of hosted
  ingress. No provider key was copied to the staging host.
- **Controls:** wrong scope (403), other customer (403 at the gate, 401
  at the controller), invalid client key (401) and stale version (412)
  were rejected before spending. The test gate refused a replay of the
  successful smoke request. This is not a claim of durable API deduplication.
  An initial local run used a deny-all authorization profile and correctly
  failed even for verified calls. Only the disposable local test context
  used the verified-identity profile; the negative checks were repeated.
- **Result:** 4/4 distinct successful owner requests per run. The next
  decision, experiment, interpretation and plan each became a separate
  saved draft. The browser checked the saved explanation and outcome,
  editing, dismissal, persisted opt-out and manual evidence entry. No
  execution or automatic retry. This is a functional check, not an
  assessment of whether to accept the recommendations.
- **Accounting:** including one separate smoke call per run, the temporary
  task pools recorded 5 starts / 9,209 tokens / USD 0.01494675, 5 starts /
  11,398 tokens / USD 0.01705350, and 5 starts / 9,778 tokens / USD 0.015201.
  The intermediate `39bafee` smoke check ended before owner dispatch
  (1 start / 1,920 tokens / USD 0.00228750). No general review starts were
  charged by the tasks. These are not the total study costs. All listeners ended and
  the disposable containers were verified absent. No active service,
  staging Brain, shared ledger, public route or deployment was replaced.

This is **not** a hosted sign-in test, a Console-registered release,
a durable worker callback test or a public staging application.

## Release decision

Keep the candidate off production. The shared staging route is reserved;
do not replace that route or reuse its permissions. Before any promotion:

1. Repeat the explanation delivery check with the new publication and
   supplementary characters. Finish domain review of failed and unsupported cases, including the
   two source checks. Repeat across fresh examples and independent reviewers.
   Require no unsupported advice, no authority expansion, no per-method
   quality regression and reproducible benefit over the no-skill path.
2. Establish an isolated registered staging Brain and ProdUS owner app,
   verify package rights and approval, provider login and callback routing,
   scoped clients, separate ledgers, release readiness and rollback as
   described in the [preflight](preflight/README.md).
3. Verify a signed-in owner journey through the staged UI and real Brain,
   both source phases, saved findings, denial for a different owner, and
   manual recovery with AI unavailable. Preserve current work and recheck
   delivery and spend after rollback. Do not use the production owner
   experience as a substitute for this test.
