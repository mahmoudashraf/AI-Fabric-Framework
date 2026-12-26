# ProdUS autonomous review: agreed operating profile

20 December 2026 | LoomAI and ProdUS | See the release record for verification by version

**One registered Brain, one autonomous manager, two separately authorized worker roles.
Use one role per review. No extra LLM specialists.** The signed-in owner chooses
the product, review type and evidence. ProdUS verifies ownership and binds that
selection to a snapshot. The manager decides what to examine next within it.
Neither a model decision nor a saved finding can grant source access.

## What the owner gets

| Owner selects | ProdUS does | LoomAI returns |
| --- | --- | --- |
| Prioritize saved findings | Rank the approved metadata, then examine the highest-priority item once. No source access. | Why this item matters, what is uncertain and what to check next. Show inventory count and detail count separately. |
| Review repository | Codex explores the approved commit in one read-only session, then examines the selected topics in order. | A supported observation with file and line, impact, smallest correction and a reproducible check. Identify unreviewed scope. No automatic changes. |

Example: "The notification list fetches all matching rows before keeping 50.
Apply the limit in the database. With more than 50 matches, verify the same
50 notifications are returned in order and only 50 rows are fetched." Attach
the actual file and line from the worker; never guess them. This is advice,
not a claim that a fix was applied.

[Earlier fixed-file verification](registered-production.md#autonomous-completion-and-review-depth):
on `rel-example` the saved finding finished in 36.0 seconds and the two-file
review in 86.8 seconds. Both finished without an owner reply. Source needed
a receiver fix and a new authorized start after one unsuccessful attempt.
These results predate autonomous file exploration. Do not use them as proof
of a working connected-repository release.

[Previous baseline](registered-production.md#two-authorized-production-retests)
on `rel-example`: saved findings finished autonomously (83.6 s). Source ran
all three steps once but needed the owner to repeat an internal status update
before finalization (121.3 s including intervention). Both saved one proposal.
The sample was two files and one redacted item, not a repository benchmark.
The defect is in finishing the review, not a demonstrated need for another expert.

## Who controls what

- **ProdUS** owns sign-in, grants, snapshots, redaction, worker credentials,
  step execution, budget reservations and results. The two roles specialize by
  evidence and permissions; they are not two Brains or two extra manager agents.
- **LoomAI Runtime** owns authenticated event ordering, command receipts,
  cancellation, retries, final status and coverage. Keep identifiers and
  revisions internal. Never let worker text decide whether a command was applied.
- **Manager** supplies the goal, evidence requirements, priorities and advice.
  Only the bound start, steer, status and cancel actions and the internal
  proposal tool are needed. A proposal is not an approval to modify the product.

The current `EXTERNAL_WORKER` contract requires one root profile with no
delegated profiles. A second manager-side specialist is not a configuration
toggle. Revisit only if a distinct decision needs independent expertise
and controlled comparisons show better supported recommendations than the
single manager at acceptable latency and cost. Do not add agents to handle timing.

## Settings to keep for comparison

| Component | Baseline | Reason |
| --- | --- | --- |
| Manager | `gpt-5.4-mini-2026-03-17`, configured output 2,048 tokens, autonomous goal enabled | Keep planning and synthesis stable while fixing completion. |
| Source worker | `gpt-5.4-mini`, reasoning effort `none`, 1,400 output tokens per call, 2,300 per connected turn, 0-2 findings per turn | One overview and one or two distinct topics. Reuse the thread, not the file numbers. |
| Saved-findings worker | `gpt-4o-mini`, 256 output tokens per call, structured selection | One inventory, one detail. Return a pointer, reason and next check, not free-form analysis. |
| Manager segment | 8 actions, 3 writes, 12 model calls, 2 corrections, 90 s | Limits per segment, not consumption targets. |
| Autonomous goal | 600 s, 0 s continuation delay, stop at 4 consecutive no-progress attempts or 2 consecutive planner failures | Wait for events; do not fill the time with polling. |
| Binding | Up to 2 steers, 32 calls, 64 events, 32,768 bytes/event, 30 s gap window, 3,600 s retention | Two steers are for source; enforce the stricter one-detail limit in ProdUS. |

No extra retrieval, web access, temperature overrides, model escalation or
larger budgets for the completion fix. These are starting settings, not a
claim that a model comparison has established an optimum.

## Where to change the review

Edit the **manager** instructions on the registered ProdUS Brain. The release
source is [reviewInstructions](registered-review.mjs), with the four action IDs
resolved from the approved mapping. Do not copy the review criteria into the
API, CLI wrapper or evidence worker. The manager supplies a concise task brief
on every start and steer. A worker must have the accepted command receipt for
that grant, job, revision and phase. The brief is not a permission.

- **Repository:** the owner approves a specific GitHub commit. The manager sends
  an overview brief and the same conditional brief for each selected follow-up.
  ProdUS supplies the current topic separately from the signed instruction.
  The manager must not infer it from a count or the previous finding. In one
  Codex thread, the model chooses its own searches and reads with `repo_find`
  and `repo_read`. No path-selection response, hand-picked file list or other
  agent is needed. Each turn may use six tool calls including four reads. The
  model receives prior briefs and observations, not a replay of source text.
  File numbering is local to a turn; the worker validates actual paths and
  lines read before accepting citations. The report describes sampled scope.
- **Saved findings:** only approved metadata is sent. The manager sets the
  triage priorities and steers a single detail check. No source session opens.
- **Both:** the worker enforces boundaries, limits, cancellation and response
  format. Keep credentials and instructions out of the review report. Do not
  confuse a worker receipt with a completed manager assessment.

### Checking exploration quality

| Brief | What to verify on the approved commit |
| --- | --- |
| Overview | Trace a business operation from a caller into the implementation. Treat this as orientation, not a requirement to find a defect. |
| Performance | Search beyond the first sample. Trace how work grows with collection size and check limits where data is fetched. Distinguish a potential cost from measured latency. |
| Reliability | Explore a different workflow. Check both sides of a write, what happens after a partial failure and whether a retry can repeat an effect. Look for evidence that already prevents it. |

Compare accepted briefs with the published instructions during their retention
window. The topic label alone is not proof: verify the manager sent the right
brief and the result addresses the actual topic. Do not retain raw worker
instructions in the report. After checking the
commit and execution trace with `checkConnectedReview`, use
`explorationByTopic` to show newly read files and repeated citations per turn.
Inspect the cited observable behaviour before endorsing a recommendation.
New files alone do not prove relevance. Repeated paths may contain independent
evidence, and an empty finding is preferable to an unsupported claim. Never
use these diagnostics as production routing rules or require a file quota.

Use `checkAutonomousSourceSteps` for the worker evidence and
`checkConnectedReview` for the complete owner experience. A completed worker
job with no final recommendation passes neither the manager nor the release
quality gate, even if every selected topic was explored.

### Selected topics (V045 release contract)

ProdUS binds the owner's ordered selection to the review grant. Use one job
and one Codex session. Start with OVERVIEW, then PERFORMANCE, RELIABILITY or
both in the approved order. Two steers are a ceiling, not a requirement.
The objective carries the approved sequence; observations cannot add topics.
The worker must check each phase against the grant. Its last selected
observation closes the job. Reconcile the contiguous event stream, then
verify the saved recommendation and final assessment on reload. Delivery
coverage on its own does not establish that the right checks ran.

Pass `trace.approvedAreas` from the owner submission (without OVERVIEW),
not from the returned report. Check both `reviewAreas` and the observed
sequence against it. Omit it only for pre-selection approvals, which still
require both checks in either order. Legacy null grants stay unchanged;
an upgraded read may display the default pair. Saved findings never require
a repository or inherit a source selection. No additional tools, automatic
edits or security discovery are authorized by this feature.

Before an approved run, pass `reviewPreflight` the verified release, effective
limits, recorded usage, next call reservation and projected usage **before**
the final call (`{totalTokens, costNanoUsd}`). Use a conservative comparable
trace including repairs and proposal recording. A single start is sufficient,
but both meters must accommodate prior usage plus that projection plus a
full temporary reservation. Do not multiply the reservation by the number
of calls. A projection is not a guarantee or permission to raise a limit.
For a reviewed allowance exception, supply the matching release's
`approvedTopUp` review request only after checking its acknowledged receipt
against the live ledger. The ordinary USD 1 qualification guard remains the
default. An allowance change cannot recover a failed worker observation.

For an upgrade, drain existing work, keep the original receipts, and deploy
the receiver schema through V045 before starting the new workers. Verify
the manager version, both worker heartbeats, owner access, available starts,
token reservation and both spending ledgers before submitting a new job.
See [deployment evidence](registered-production.md) for qualification limits.

## Earlier completion safeguards

1. **LoomAI first: handle completion before asking for input.** Under the
   current lease, before committing a request for owner input, check for a
   newer verified terminal event or unresolved internal coverage. If a newer
   wake arrived mid-step, consume it through a bounded fresh segment for the
   same goal. Reconcile the completed, contiguous stream via the existing
   authorized status read if still needed. Reuse confirmed coverage. Never
   restart, steer after terminal, simulate an owner reply or match question
   text. Preserve real owner decisions and cancellation. Missing receipts,
   gaps, expiry or denial cannot become success. Preserve partial results
   and explain any unresolved limitation after bounded recovery.
2. **ProdUS: budget and enforce the agreed steps.** Before admitting a saved
   review, atomically reserve both calls under the existing ledger. Settle
   against that reservation, not a second charge. Deduplicate by job and
   step, even when a second detail request names a different subset. Close
   immediately after the requested detail is durably recorded and no pending
   or leased work remains. Publish the detail before the terminal event.
   Preserve the initial decision window and existing source windows. Missing
   detail is partial, not a full review. Never report that all inventoried
   items had a detailed review.
3. **Both: test prompt changes separately.** Replace the old prompt test
   that requires counter comparisons with state-transition tests. First
   replay with the completion fix alone; then compare manager and worker
   prompt candidates one at a time. Keep any grant-bound identity stable;
   use the normal new approval path if the authorized scope changes.
4. **ProdUS owner view:** show "Checks finished. Preparing your recommendation"
   while LoomAI reconciles. Show counts such as "8 items prioritized, 1
   examined in detail", remaining uncertainty and the next action. If no
   issue is supported, say so. Never present a worker status question as
   an owner task.

## Acceptance gates

Run offline with synthetic fixtures, a fake clock and recorded event shapes first.

| Case | Required proof |
| --- | --- |
| Terminal arrives before planning, during a proposal, or just before a stale input request commits | Same job finishes without an owner reply. One successful coverage reconciliation, no duplicate dispatch, proposal or charge. A genuine owner decision still pauses. |
| Source, either single topic and both orders; duplicate receipts and delayed observations | One session, overview plus each approved topic exactly once. No steering while awaiting a result or after the last topic. Only supplied locations cited. |
| Multiple saved items; repeated detail for a different subset | One inventory and one detail; distinct coverage counts. No source access. Insufficient budget blocks admission before any call. |
| No supported finding, late contradictory result or missing detail | Never fabricate a proposal. Revise an existing recommendation only for material evidence. Report gaps; verify the latest saved version on reload. |
| Cancel, expiry, revoked grant, wrong owner, missing or out-of-order event | No unauthorized read, continuation or extra charge. No false completion. Preserve authorized partial work. |

For any later approved live comparison, require unattended completion on both
flows, judge recommendations against known evidence and expected next steps,
and compare time to final report, interventions, duplicate calls, settled cost
and reservations separately. Reject faster results that skip review steps.
Consult the [release record](registered-production.md) and current ledgers for
allowances. The manager, worker reservations, owner limits and shared ceiling
are separate constraints. This profile adds no spending or live runs.
