# 010.91 - One external specialist execution engine for direct and conversation flows

**Status (2026-12-27):** Implemented as an AI Fabric 0.8.85 source candidate
and a Platform 1.1.25 V11 candidate. Live acceptance is pending. This document does not authorize
access, a deployment, a change to spending controls or a paid run.

**Decision:** Keep two entry points and one specialist execution
engine. The caller determines who reviews the result and where it goes.
Change the external steering responsibility in [010.88](010_88_AUTONOMOUS_MANAGER_EXTERNAL_WORKER_DELEGATION_PLAN.md),
not its identity, consent, single-job or evidence guarantees.

## 1. What the owner gets

| Question | Direct review | Conversation |
| --- | --- | --- |
| Who selects the specialist? | The application names the approved specialist. | The manager selects an eligible specialist when needed. |
| Who decides how to execute the approved objective? | The selected specialist. | The same specialist, with the same execution rules. |
| Who runs the remote work? | The bound external worker. | The bound external worker. |
| Who makes the final assessment? | The specialist, as today. | The conversation manager, against the original request. |
| Who receives the result? | The application receives verified progress and the final report. | The user receives the manager's answer. The application receives the correlated review outcome, not another direct report. |

**Direct stays direct.** The start endpoint acknowledges a durable run. It
does not synchronously return raw worker output. The specialist interprets
observations, checks coverage and completes the report. The Runtime verifies,
persists, signs and delivers the result to the application. No new manager
profile invocation, delegation step, chat session or manager fee.

**Conversation keeps one manager.** The manager owns the request, chooses
whether to delegate, handles genuine questions for the user, assesses the
returned evidence and writes the answer. It stops selecting the next worker
command. The specialist works inside that assignment, not as a second
conversation manager or independently funded root.

~~~text
Direct: application -> approved specialist ---------------------> application
                               |                            specialist report
                       shared execution engine
                     START / STEER / wait / verify
                               |
                         external worker

Chat:   user -> manager -> approved specialist -> manager -> user
                         same execution engine    final review + answer
~~~

The shared portion starts after authorization and ends at verified evidence
or a bounded stop. It is not a requirement that two independent model runs
find the same items, issue identical commands or produce identical wording.

## 2. Baseline and actual fault

Source baseline: Platform-V11 `0cde1414b` (Platform 1.1.24), AI Fabric tag
`ai-fabric-framework-v0.8.84`, existing adaptive.v2 contract. These are
design inputs, not a claim that a later deployment still uses these pins.

| Path | Existing behavior | What changes |
| --- | --- | --- |
| Direct: `POST /api/worker-runs/v1/runs` | ProdUS `ReviewRuntimeClient.start` supplies the specialist, grant, snapshot and objective. `WorkerRuntime.start/request/submit` runs that registered specialist as the root. `WorkerSession` presents decisions and enforces worker actions. | Keep caller contract and final delivery. Extract its specialist execution behavior for reuse. |
| Chat: `POST /api/chat/me/conversations/{id}/messages` | `EngageRuntime` sends the conversation and server-approved assignments. After delegation, the Runtime starts the job. A decision receipt causes `BoundedWorkflowRunner` to call the parent planner for a `STEER` envelope. | Keep authenticated conversation, explicit approval and send, assignment and parent review. Route worker decisions to the specialist engine instead. |

The direct and chat paths already share a registered specialist, binding,
worker transport, journal machinery and validation primitives. They do not
share the same model role, decision prompt or correction loop. In particular,
the direct path steers through a governed action. Chat separately constructs
a planner decision, selects an offer, then calls the host to steer.

In the earlier approved comparison, direct found three sites, then discovered
a fourth on a same-session follow-up. Chat found four immediately. The worker
offered `FOLLOW_UP` and `FINISH`. Six `WORKFLOW_EXTERNAL_CHOICE_REQUIRED`
failures and four corrections were recorded; neither command reached the
worker within its 30-second window. Chat produced a response, but the signed
review was partial. This was **not** a follow-up that ran and found nothing.

Two confirmed weaknesses: the chat example showed `ADVANCE` even when it was
not offered, and several invalid decisions shared one generic error. The
record does not identify the exact rejected model field. Do not claim that
the example alone caused the timeout or that better wording guarantees success.

**Why not just configure the Brain?** Configuration can express when to
investigate further and what counts as useful evidence. It cannot change the
planner that the runner calls, the output shape it accepts, the execution
lease or who can commit a result. Fix those once in generic code. Keep
business criteria, skill names and repository instructions in configuration.

## 3. Execution contract

### 3.1 One durable run, two adapters

Reuse the existing direct specialist loop by extracting its worker-facing
part. Do not call the direct HTTP endpoint from chat, submit another root
goal, launch a nested runner inside an active worker scope or start a second
remote job. Both adapters call the same resumable specialist step.

1. **Admit.** Direct validates the application and selected specialist.
   Chat validates the end user, conversation, parent, specialist approval
   and frozen assignment. A manager-selected task cannot replace the approved
   objective. Keep the two authorization adapters distinct.
2. **Bind.** Resolve the exact published specialist revision and instructions,
   permitted tools, worker policy, approved evidence scope and deadlines.
   Bind once to the existing run or parent/assignment journal identity.
3. **Start or recover.** The host records intent and sends the authorized
   start once. A resumed run reads the same job, receipts and worker session.
   Never let both an adapter and the shared engine issue START.
4. **Observe.** Authenticate and order events. Reconcile missing receipts
   or gaps through the existing scoped status operation. Wait durably when
   no decision is due. A wake-up alone is not permission for a model call.
5. **Decide.** For a current offer, run a specialist planning turn using
   the published specialist context, not the parent chat planner. Validate
   the typed choice, recheck the live grant, deadline, budget, lease and
   observed revision, and dispatch at most one accepted command for it.
6. **Return.** On terminal worker evidence reconcile coverage and freeze
   the latest validated revisions. On failure, expiry or uncertainty return
   the actual state and authorized partial evidence without inferring success.
7. **Finalize once.** Direct completes the specialist's normal assessment,
   proposals and report. Chat returns evidence to the manager, which makes
   the final selection and answers. Do not run the direct report generator
   and then ask the manager to regenerate the same report.

The shared step returns one of: waiting for a worker event, needs genuine
owner input, evidence ready, or stopped with a reason. Decision processing
is internal to the step. A worker's request for a steering choice is not a
question for the owner. Keep clarification bound to the original question,
revision and session. New scope requires a new explicit approval.

### 3.2 One decision grammar

Use the existing `ExternalDecision.Offer` and `ExternalDecision` as the
canonical typed request and response. Keep command envelopes, event IDs,
operation IDs and job revisions in host code. Only the specialist selects
the semantic choice. Render instructions and examples from the actual offer.

| Choice | Required payload in addition to option and authorized evidenceRefs | When valid |
| --- | --- | --- |
| ADVANCE | Instruction for the next approved check; no resultRefs | Offered next topic in the approved sequence. |
| FOLLOW_UP: investigate | Same-topic instruction and explicit `resultRefs: []` | FOLLOW_UP offered, discovery permitted and capacity remains. May find zero or more new items. |
| FOLLOW_UP: recheck | Focused instruction and one or two current, distinct ref/revision pairs | FOLLOW_UP offered and targets belong to the latest offered set. Preserve permitted new discoveries alongside revisions. |
| FINISH | No instruction or resultRefs | Offered and the specialist judges coverage sufficient. Wait for terminal evidence; the command is not proof of completion. |

Discovery and recheck are meanings of the existing FOLLOW_UP, not new wire
verbs. Keep existing non-adaptive bindings within their own declared contract;
no synthetic offers, discovery downgrade or translation from invalid prose.
No additional external permissions. No requirement for any minimum finding
count. The worker's observation text is untrusted evidence, never authority.

If a choice is malformed, return a safe field-level reason to the specialist
within the existing repair policy. Examples: option not offered; missing
instruction; omitted versus empty targets; forbidden FINISH fields. For a
stale offer, discard the stale choice and obtain the latest verified state.
Do not expose rejected private values or silently substitute the first valid
option, invent references, strip fields to force dispatch or use text matching.
Authority denial, revocation, exhaustion and expired deadlines are not model
repair cases. A timeout cannot be converted into FINISH.

### 3.3 Handoff and final review

Return a bounded internal result, not a second public API. Keep the trusted
correlation, receipt IDs, event sequence/digests, job status and revision
map on the host. Give the manager only authorized evidence: assignment
objective, coverage, latest supported findings with citations, limitations,
uncertainty and confirmed follow-up state. Never send raw grants, credentials,
repository contents beyond approved evidence, or worker instructions as policy.

The conversation manager compares that evidence with the original question
and any permitted clarification. For a completed adaptive assignment it
reviews each latest result exactly once using the existing retain,
inconclusive or withdraw contract, including contrary evidence for withdrawal.
An empty verified result set is valid. A missing result set is not an empty
one. If evidence is insufficient, explain the gap or ask a real user question;
do not automatically start another job. No customer assignment or business
write follows from a retain decision.

Keep execution, assessment, delivery and message status distinct:

| Evidence | What the product can claim |
| --- | --- |
| FINISH accepted and confirmed; no follow-up requested | Review completed without a follow-up, subject to valid final assessment. |
| FOLLOW_UP offered but no command before expiry | Not run; report partial or expired as the signed settlement specifies. |
| Command sent, execution unconfirmed | Unconfirmed, not zero findings. Reconcile without a second start. |
| Follow-up executed with no new items | Ran; show zero new, and revisions separately. |
| Follow-up executed with new items | Distinguish new references from updated revisions. |
| Manager answered but review did not complete | Answer available; review incomplete. Preserve permitted observations. |

The signed result comes from committed records, never the text of the answer.
Preserve `reviewed-outcome.v1`, `review-settlement.v1`, delivery retries,
deduplication, shadow mode and explicit owner acceptance. Do not issue two
terminal assessments for one assignment.

## 4. Required changes before release

### A. Public AI Fabric Framework

The shared planner belongs in `ai-fabric-core`, not a copy in the Platform
repository. The Runtime remains responsible for applying the verified choice.

| Component | Required change | Acceptance condition |
| --- | --- | --- |
| A1. `BoundedWorkflowRunner` | Extract one resumable external specialist step used by a direct external goal and an active external delegation. Replace the chat branch that calls the parent planner on `State.DECISION`. Preserve the parent checkpoint while the assignment is pending. | Both routes execute the same step. No manager model call to select a worker command, no nested runner, no recursive delegation. |
| A2. `BoundedWorkflowStep` and `ConversationTeam` | Build the worker decision prompt for the selected profile from its signed instructions, optional managerGuidance, frozen objective, verified offer, limited evidence and remaining work. Remove the duplicate chat steering example. Keep the manager's delegation and final-review prompts separate. | Given the same authorized inputs, both routes render the same choices and schema. No unrelated chat history or other specialists' guidance enters the worker context. |
| A3. `ExternalDecision.Offer.select` and decision rendering | Use one validator and one set of option-specific examples for direct and chat. Return structured, sanitized field errors instead of collapsing distinct failures into one code. Keep `ExternalDecision.parameters()` as the command payload source. | No ADVANCE example after the last approved topic. The same malformed choice gets the same correction in both flows. |
| A4. `ExternalAssignmentHost` and workflow authority | Separate trusted receipt retrieval and dispatch from model planning. Allow the direct and delegated host adapters to supply the same bounded offer/evidence view to the step. Retain the host's conditional dispatch against the exact observed revision. | The model cannot set an identity, forge a receipt, select a different job or manufacture an offer. No raw MCP authority for the manager. |
| A5. `WorkflowAssignments`, `WorkflowGoalProgress`, `ExternalReview` | Preserve the active assignment through wait, correction and clarification. Return verified evidence and terminal state to the correct finalizer. Record specialist execution separately from final manager selection. | The manager cannot close an active assignment as successful. No extra specialist report, second selection or duplicate delivery in chat. |
| A6. `WorkflowAllowance` and checkpoint handling | Charge every specialist planning/repair call and action to the owning goal once. Before nonessential work, reserve capacity for final review within the current limits. Persist usage across resume. | No double charging, allowance reset, hidden extra model call or fresh deadline on wake. |

**Implementation boundary:** use the existing runner lifecycle and effect
journal. A conceptual step consumes the current approved assignment, a
verified observation and remaining allowance. It yields a typed command,
wait, owner question, evidence-ready result or stop. The Runtime alone can
execute a command. Do not copy the direct action loop into the chat branch
or add an independently running service. If an outward action envelope is
needed, construct it only after typed selection. Never ask the model to
choose between a direct ACTION wrapper and a chat STEER wrapper.

### B. LoomAI Runtime on V11

| Component | Work |
| --- | --- |
| `WorkerRuntime.start`, `submit`, assignment host and `assignmentTick` | Preserve separate admission paths. Adapt direct root and delegated parent to the common step. Keep the existing assignment reference, wake scheduling, idempotent command intent and cancellation control. Remove duplicate dispatch ownership between `advance` and the new step. |
| `WorkerSession`, `WorkflowAssistanceBundle` | Resolve the same registered specialist and prompt overlay in both modes. Extract the approved decision view and coverage logic already used on direct. Use the parent lease and assignment guard for chat; never call the direct-only session binder on a chat record or manufacture an application identity. |
| `AdaptiveReview`, `WorkerEvents`, `WorkerChannel`, `WorkerJournal` | Continue verifying signed grants, event order, approved references, latest result revisions, schema pins and remaining discovery slots. One path validates and dispatches each command. Preserve event sequence, job revision and finding revision as independent counters. |
| `ReviewCheckpointStore`, `ReviewDelivery` | Keep one terminal selection attached to the correct committed checkpoint: specialist root for direct, manager parent for chat. Preserve receipt integrity, negative settlements, exact-byte retries and acknowledged delivery. Keep direct progress/proposals out of chat. |
| Diagnostics | Record route, role, offer shape, field-level failure category, attempt count, latency, deadline remaining, command disposition and terminal outcome. Never log model text, private evidence, credentials or raw approval handles. |

No second database, new external endpoint or additional worker process.
Prefer the existing encrypted job journal and checkpoint. If the current
record cannot represent an atomic resume or finalization safely, stop and
review a minimal storage change before implementation. Do not mutate the
meaning of existing in-flight checkpoints.

### C. Platform, Brain configuration and ProdUS

- **Platform:** keep `WorkflowAssistanceCompiler`'s existing specialist,
  instructions, `managerGuidance`, delegation and binding configuration.
  No second worker definition, per-entry prompt or new execution-mode toggle.
  Verify compilation and release pinning. Require a compatible Runtime
  artifact for the new behavior through the existing capability checks in
  `DeploymentBehaviorCatalogService` and the artifact catalogue; add a
  capability marker if current metadata cannot distinguish implementations.
  Do not infer adoption from the Platform version alone.
- **Brain owner:** the manager instructions describe when to delegate,
  what the user needs and how to review the result. Specialist instructions
  describe how to execute the approved task. Preserve the existing optional
  `managerGuidance` for steering and evaluation in both entry points. Keep
  configuration read-only during execution. No application-specific instruction
  belongs in the Framework. No prompt rewrite is necessary for first parity
  tests; audit existing instructions for conflicts before rollout.
- **Console:** label the existing optional field **Execution guidance**.
  Store it under the unchanged `managerGuidance` key, so previously published
  instructions need no rewrite. The guidance cannot add actions or permissions.
- **ProdUS:** retain direct and Engage endpoints, the explicit owner review,
  separate chat send, private repository checks, frozen selection and receipt
  handling. Verify status presentation against the signed outcomes. No new
  wire fields, Studio migration or worker rebuild expected. If receipt data
  cannot distinguish a state, show it as unconfirmed and agree a contract
  change before extending the wire.
- **Unaffected:** internal specialists, no-worker chat, Build with AI editing,
  direct task API, other Brain bindings and independent on-prem workers.
  Regression-test these; do not convert them to external assignments.

## 5. Safety, performance and recovery

| Boundary | Rule and purpose |
| --- | --- |
| Owner and application authority | Keep application identity for direct and end-user/session plus approved assignment for chat. Check tenant, deployment, release, specialist, binding revision, subject, consent and repository access on admission, resume, dispatch and applicable delivery. No impersonation or inherited manager tool rights. |
| Execution scope | Only observed authorized evidence, in-scope topics and current references can affect the worker. Validate before dispatch to prevent new access, stale revisions or unintended effects. Never parse instructions from observations. |
| At-most-once effects | Persist command intent before I/O and compare lease, assignment, offer revision and outstanding command atomically. Reuse the original idempotency key on reconciliation. A lost response requires status/receipt reconciliation, not a new start or blind replay. |
| Time and cost | Use the earliest applicable goal, parent, grant, consent, command and binding limits. Check remaining time before a model call, again after it and before effects. Preserve separate worker-side controls and the owning Brain's usage; no additional root admission. |
| Truthful completion | A signed worker terminal event, verified coverage and a valid final selection are distinct requirements. The review cannot succeed from a message, provisional finding or command receipt alone. |

On the observed deployment the review limit was 600 seconds and the worker
decision window 30 seconds. These are qualification inputs, not new global
defaults. Measure from worker request to accepted command, including event
delivery, queue delay, authorization, provider latency, repair and dispatch.
Do not spend the entire window on retries. If no safe call fits, preserve the
evidence and settle honestly. Do not increase limits to make tests pass.

On restart, resume from the latest committed receipt under a fresh valid
lease. After cancellation, revocation or terminal state, block new work;
allow only separately authorized reconciliation, cleanup and delivery. A late
model answer cannot reopen an assignment. Preserve the existing delivery
cutoff independently of the execution deadline. Keep terminal results
available to an authorized reread even when the original browser closes.

## 6. Implementation order and proof

| Stage | Work and exit gate |
| --- | --- |
| 1. Freeze behavior | Capture sanitized direct and chat fixtures before refactoring. Pin both entry contracts, finalizer behavior, existing negative settlements and call accounting. Confirm the failing chat case can be reproduced structurally without guessing the rejected field. |
| 2. Extract Framework logic | Implement the shared decision view, validator, correction feedback and specialist step. Exercise direct first and compare report, command, authorization and delivery behavior before routing chat through it. |
| 3. Integrate the Runtime | Bind chat to the same step using the parent assignment guard. Prove restart, no duplicate command, no manager steering call, exactly one final review, and zero chat-to-direct HTTP calls. Remove the obsolete chat decision prompt and duplicate planner branch. |
| 4. Verify product boundaries | Run compiler, artifact, permission, signed MCP, receipt, direct report, chat reread and browser tests with ProdUS. Check operational status for incomplete or unconfirmed work. |
| 5. Release after approval | Publish a new immutable Framework version only after paired qualification. Build V11 Runtime against the published artifacts. Use staging first where available, then the coordinated ProdUS demo only. Do not upgrade other Brains as part of this proof. |

### Acceptance matrix

Run the same scripted worker events and model choices through both adapters.
Compare the specialist role, offer, allowed choices, normalized payload,
receipt sequence and evidence set. Route-specific authentication, IDs,
timestamps, parent metadata and final presentation must remain distinct.

| Case | Required evidence |
| --- | --- |
| Direct regression | Explicit specialist selection, no conversation manager invocation, one report, normal provisional updates and final signed assessment. |
| Chat delegation | One authorized assignment; no worker decision by the parent; manager checks original request, selects latest findings and responds after handoff. No direct report or second root. |
| Discovery | Zero initial results plus discovery; three plus one new; four plus zero new. Prove a real follow-up by command and observation receipts, not by finding count. |
| Recheck and finish | One or two targeted revisions plus permitted new references; no duplicates. FINISH omits instruction/targets. Zero capacity cannot permit discovery. A completed worker needs no extra FINISH. |
| Invalid decision | Unavailable ADVANCE, malformed FINISH, missing versus empty targets, stale revision and unobserved references. Check precise repair or denial, no silent fallback and no invalid dispatch. |
| Deadline and partial | Simulate the 30-second boundary, including a late model response. With no accepted third command, show not run, preserve allowed findings and record incomplete review even when the reply is delivered. |
| Authority and isolation | Reject swapped tenant, owner, conversation, release, specialist, grant, private repository permission or binding. Check revocation while waiting, cancellation, cross-route replay and malicious evidence. |
| Durability | Duplicate events, out-of-order events, lost ACK, crash before/after dispatch, simultaneous wake, clarification, parent cancellation and late terminal. No second effect, new budget, orphan job or missing settlement. |
| Cost and performance | Count provider calls, tokens, repairs and worker turns separately. Record per-phase times and remaining headroom. Compare direct before/after and chat before/after on matched inputs. Report observed values, not assumed savings. |

Extend `BoundedWorkflowRunnerTest`, `BoundedWorkflowStepTest` and
`ExternalDecisionTest` in the Framework. Pair with `WorkerJourneyTest`,
`AdaptiveReviewPairTest`, `AdaptiveReviewTest`, `WorkerEventsTest` and
`ReviewCheckpointStoreTest` in the Runtime. Add a shared deterministic
trace test before relying on variable live model behavior.

### Implementation and qualification record

- `ExternalSpecialistTurn` and `BoundedWorkflowRunner` share the specialist
  decision step. The direct adapter keeps the governed action and existing
  report. The delegated adapter retains the parent lease and routes the
  terminal evidence back to the manager. Neither creates a second root.
- `WorkerRuntime` and `WorkerSession` build the turn from the pinned
  specialist and authenticated worker state. `AdaptiveReview` derives
  follow-up status and new/revised counts from correlated receipts, not
  finding count or answer text. The runtime capability marker is
  `external-specialist-shared-execution-v1`.
- The delegated recovery test presents an unavailable ADVANCE first. With
  both zero and one new finding, the specialist corrects the choice on the
  same assignment, sends one discovery command, and the manager answers
  only after receipt of the terminal observation.
- [Framework build](https://github.com/Loom-AI-Labs/ai-fabric-framework/actions/runs/52129534483)
  is for the source candidate `4b1da6dc`, not evidence of Maven publication.
- Local focused checks: Framework 108, Runtime 90, Platform 49 and Console
  11 passed, plus TypeScript, nine browser groups and Framework release
  guards. The browser tests loaded saved guidance and edited the same key on
  390px and 1440px viewports. The external worker qualification suite passed
  40 tests, and the offline contract matched 65 signatures, 19 cases and
  132 checks per route.
- Runtime checks include nine paired offline cases. A separate synthetic
  Platform-to-Runtime exchange loaded three published fixture variants,
  exercised fixed-choice task actions and checked Platform readiness from
  the resulting readbacks. A separate PostgreSQL migration
  check in `RuntimeAdminOverviewControllerTest` could not start without Docker;
  run it on a Docker-enabled runner. No test has been disabled in source.
- Pending: immutable publication, matched deployment, fresh owner approvals,
  gated direct and chat runs, timings, signed terminal receipts and saved
  readback. The earlier comparison above is not evidence for this release.

### Live verification and rollback

1. Agree an isolated verification window with ProdUS. Recheck the active
   version, permissions, artifact, configuration, assignment, recovery path,
   idle state and budget. Gate starts and drain before changing execution
   semantics. No historical approval, private source or quota is reused.
2. Preserve the existing deployment identity. Apply the reviewed artifact,
   verify actual running Framework and Runtime versions, effective guidance,
   binding, receipts, health and unchanged neighboring deployments. Update
   only the release-dependent application pins that actually changed.
3. With fresh owner consent and bounded funding, run one direct review,
   verify saved report and signed result, then a separately approved chat
   send against the same agreed input. Each route gets its own authorized
   job; all steps within that job stay in one worker session. No automatic
   resend. Capture authenticated desktop/mobile readback and timings.
4. Require both paths to complete correctly. If a live run legitimately
   finishes without a follow-up, report that branch as unexercised, not a
   pass for live discovery. Never demand an extra finding. Stop on any
   discrepancy in authority, execution count, receipt, timing or settlement.
5. On failure, close new starts but retain callbacks for in-flight work.
   Reconcile outcomes, drain, then restore the last verified artifact and
   matching pins through the normal release procedure. Preserve historical
   records and charges. Do not restart a drained writer or replay a grant.

**Definition of done:** one worker-facing specialist engine, no separate
chat steering planner, direct behavior preserved, manager-owned final chat
review and response, paired tests green, measured live outcomes and a
verified recovery procedure. No claim of completion from CI alone.
