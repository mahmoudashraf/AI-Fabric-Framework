# 010.82 | ProdUS: live MCP progress and durable external workers

18 December 2026 | **Approved opt-in pilot** | LoomAI response to
`ProdUS/docs/planning/Scanners-AI-integration/LOOMAI_DURABLE_WORKER_ORCHESTRATION_CHANGE_REQUEST.md`
(Option 2). The original request stays in ProdUS. This is the design baseline.
See [implementation and verification notes](../../../../../../../../infra/qualification/external-worker/README.md)
for implemented surfaces and outstanding gates. The subsequent owner-approved
[registered production tests](../../../../../../../../infra/qualification/external-worker/registered-production.md)
leave staging free. No general rollout is implied.

See the [joint ProdUS operating profile](../../../../../../../../infra/qualification/external-worker/produs-operating-profile.md)
for the agreed manager and worker prompts, model settings, completion fixes
and acceptance tests. The [registered production checks](../../../../../../../../infra/qualification/external-worker/registered-production.md#autonomous-completion-and-review-depth)
verified both reviews without follow-up input on the same Brain. Scope was
one saved finding and a two-file snapshot; new starts are paused.

**19 December, owner-approved operating model:** use the existing ProdUS
Smart Brain for both owner-selected findings and read-only source reviews.
There is one autonomous manager, one backend binding and a shared worker
ceiling. Keep independent worker roles, approval scopes and heartbeats.
ProdUS, not the model, checks product ownership and snapshot consent.
The source worker alone can read the approved file export. A completion event
does not waive the authorized final status check. This supersedes the initial
synthetic-only restriction for the assigned product, not for other customers.

## Decision

**Yes to live progress. Yes to a narrow durable-worker pilot, conditional on
proving useful steering before completion.** Deliver and report them separately.

| Need | Minimum sufficient solution | Recommendation |
| --- | --- | --- |
| See activity during one tool call | A: correlate and forward MCP notifications while the call is open | Implement first. Useful independently of ProdUS. |
| Report a finished scan, with no need to change the work | A normal job receipt plus an existing status tool or a new evaluation of the final result | Lower cost if that is the whole requirement. Not Option 2. |
| Change the review while it is running, even after the owner leaves | B: durable same-run continuation on authorized worker events | Worth proving for ProdUS. Do not build a general workflow designer first. |
| Select a specialist within an active chat | [010.81 Vega](010_81_VEGA_AI_FABRIC_CONVERSATIONAL_MANAGER_AND_SPECIALIST_CHANGE_PLAN.md) | Independent pilot. No external job, worker inbox or durable chat requirement. |

A and B can be delivered independently. A progress token is **not** a job ID.
A worker with a JSON-only start receipt can support B without A. An active call
can report progress without ever supporting B. Neither new chat turns, a longer
HTTP timeout, unrestricted retries, nor more specialists can provide B.

This is [010.68 Phase C](010_68_MANAGED_INTELLIGENCE_TASKS_AND_EXTERNAL_AGENT_INTEROPERABILITY_ASSESSMENT.md)
extended from final-result waiting to **repeated intermediate decisions**.
Keep [010.77 conversational autonomy](010_77_REUSABLE_CONVERSATIONAL_AUTONOMY_INTEGRATION.md)
active-request based. Do not make ordinary chat or Build with AI pay for this.

**Investment gate:** start A and a small B restart/steering proof with a test
worker. Before generalizing, have the ProdUS team demonstrate an actual worker
that accepts steering on the same job, can reconcile lost receipts, and can
produce evidence references for that immutable snapshot. If it can only run
to completion, stop at the proof and keep B disabled. Do not silently emulate it.

## What the user should experience

An owner starts one authorized review of a booking product. The owner can leave.
The worker reports notification jobs but insufficient evidence about retry handling.
The Brain requests specific supporting evidence while the same review is running.
ProdUS displays a provisional gap. A later observation supplies a retry policy;
the Brain revises or withdraws that same proposal. Reopening the workspace
shows one timeline and one reconciled assessment, including any coverage gaps.
No finding is accepted, assigned or published automatically.

```mermaid
sequenceDiagram
    participant P as ProdUS backend
    participant R as LoomAI Runtime + AI Fabric
    participant DB as Runtime durable store
    participant M as Platform + MCP gateway
    participant W as Approved MCP facade + private worker
    P->>R: Start authorized review (stable request key)
    R->>DB: Admit one run, pinned grant and deadline
    R-->>P: 202 runId
    R->>DB: Persist delegation and command intent
    R->>M: Governed start(commandId, delegationId, snapshotRef)
    M->>W: tools/call
    W-->>M: Optional progress while call is open
    M-->>R: Correlated activity, no inference
    W-->>M: Accepted jobId
    M-->>R: Command receipt, not review completion
    R->>DB: Checkpoint and release lease
    loop Until terminal or bounded stop
        W->>R: Authenticated worker event
        R->>DB: Commit inbox + wake intent
        R-->>W: Durable receipt
        R->>DB: Claim same run and reauthorize
        R-->>P: Replayable proposal revision or status
        opt More evidence needed and job still running
            R->>DB: Persist steer intent
            R->>M: Governed steer(same job, new commandId)
            M->>W: Request further evidence
            W-->>M: Command receipt
            M-->>R: Verified response
        end
        R->>DB: Recheck pending events before waiting
    end
    R-->>P: Reconciled assessment or explicit incomplete outcome
```

## Source audit

Source baseline: TheBaseRepo `3f20d0b3a`, framework 0.8.74
(`ai-infrastructure-module/pom.xml`, AI Fabric worktree `4f07e88b`),
ProdUS source `28a49c7` plus the supplied request. This is not a claim about
hosted versions. Recheck all three pins before implementation.

| Actual path | Reuse | Missing or unsafe to assume |
| --- | --- | --- |
| Gateway: `McpStreamableHttpClient.callParams/open`, `McpGatewayExecutionService.executeAction`, `McpSdkTransportTest` | Existing SDK transport, negotiated session, limits and response correlation | No progress token; no-op notification handler. The test's tokenless notification and final response are written together. It proves neither live delivery nor isolation. |
| Runtime `RuntimeManagedMcpExecutor` -> Platform `McpRuntimeController`, `McpRuntimeExecutionService`, `McpConnectionGatewayClient` -> gateway | Target authentication, owner, active release, tool schema, connection revision, trusted parameters, server-side credentials | Final JSON forwarded synchronously. Trace is reconstructed, not a progress channel. Non-READ calls mint a new UUID; this cannot identify a resumed command. |
| Framework `BoundedWorkflowRunner`, `WorkflowCheckpoint`, `BoundedWorkflowStep` | Governed action reservation, observation projection, budgets, receipts and reconciliation | No external wait, job binding or worker-event input. Internal `DELEGATE` is an in-process role change. Do not treat a remote job as a child profile. |
| `DurableAIExecutionGateway.submitGoal`, `DurableWorkflowCheckpointStore`, `JdbcDurableExecutionRepository` | Protected payloads, idempotent submissions, compare-and-set versions, leases, recovery and host notifications | No event inbox, atomic wake/park protocol or external state. Current goal deadlines can pause; an expired external grant must not resume. |
| `AIExecutionAutoConfiguration` and `RuntimeDurableGoalHost` | One trusted goal host hook, reauthorization per segment | Auto-configuration resolves one host. Installed host is bound to authoring identity, task, conversation and Platform lease. A second unordered bean or a fake authoring identity is not a solution. |
| `SmartBrainOperationService`, `SmartBrainConfigurationService`, `SmartBrainDeliveryService`; `ManagedTaskService` | Operation vocabulary, trusted ingress, protected records, signed delivery patterns; synchronous tasks still useful | Existing trigger pins `smart-brain-event-analyst@1`, flattens several states to RUNNING and looks up by tenant/deployment. It isn't a per-review event feed. Completion webhooks are outbound. A synchronous Managed Task is not a resumable external run. |
| ProdUS `LoomAIMcpDiscoveryController`, `LoomAIMcpToolService`, `ScannerWorker` | Approved backend facade and private worker boundary; scan status and evidence reads | Current `/mcp` advertises 2024-11-05 and returns a single JSON response. No start/steer/reconcile/cancel contract for this review in the inspected catalogue. Do not assume the new worker exists or its API key authorizes callbacks. |

**Version verdict:** 0.8.74 is a foundation, not an implementation of either
end-to-end guarantee. A should not require new planning semantics. B needs a
reviewed framework change plus Runtime, Platform, gateway and ProdUS integration.
Do not reserve a release number or claim support from a version string alone.

## A. Live progress while an MCP call is active

Follow the negotiated [MCP progress contract](https://modelcontextprotocol.io/specification/2025-11-25/basic/utilities/progress).
Scope this to ordinary tool calls, not MCP Tasks. No protocol upgrade by
assumption. Test the actual negotiated transport; JSON-only servers stay valid
with no in-call progress. ProdUS must add a notification-capable response path
if it wants this UI during long calls.

1. **Runtime:** allocate an opaque tool-invocation ID before dispatch. Bind it
   to the authenticated deployment, target, caller, active operation/run and
   action. Use a trusted correlation handle, never user-supplied tool arguments.
   Allow only the same authorized owner/service to observe it.
2. **Gateway:** for opted-in calls generate a new unpredictable active token,
   register it before sending, and add `params._meta.progressToken` beside
   `name` and `arguments`. Handle the session and direct tool-call paths
   explicitly; enable only transports proved to deliver notifications. Match
   session **and** token to the active invocation. One call cannot update another.
3. **Forwarding:** implement an opt-in framed stream on the two existing
   authenticated internal execute hops (e.g. negotiated NDJSON with zero or
   more `progress` frames and exactly one terminal `result` or `error`).
   Extend the canonical request allowlist, gateway contracts, Platform relay and
   Runtime HTTP reader together. Flush frames and disable buffering on this path;
   retain destination, TLS, credential, response-size, total deadline and
   no-replay protections. Do not tunnel raw MCP SSE or add caller-selected URLs.
   Existing JSON calls and Shopify integrations stay unchanged. If a stream
   fails after dispatch, report unknown write outcome, never retry as JSON.
4. **Projection:** accept finite increasing numeric values, including fractions;
   accept an optional valid total and bounded display-safe message. Never invent
   a percentage or parse instructions from text. Ignore/count invalid, duplicate,
   unknown and late frames. Coalesce bursts with a bounded per-call buffer,
   flush the first useful update promptly, and never block final delivery on a
   slow viewer. Remove mapping in all exit paths, including abort and timeout.
5. **Observers:** implement a scoped operation activity feed, not just log lines.
   For an ordinary call register the authenticated backend's request correlation
   ID before dispatch and support a concurrent, read-only subscription, e.g.
   `GET /api/operation-activity/v1/requests/{requestId}/events`. Require the
   same verified caller and operation scope; the ID alone grants no access.
   Expire the short-lived feed when the call settles. For B use the run
   timeline below, with a durable cursor for replay. A timeline
   entry carries cursor, invocation ID, server time, progress, optional total
   and safe message. No raw token, argument, secret, model turn or evidence.
   In-call activity may be coalesced; a progress update never extends a deadline.
   Normal tool acceptance ends this token's lifetime. Later job progress uses B.

**Gate A:** use a controllable SSE fixture that reads the actual token, flushes
a tick and blocks the final response. Assert an authorized observer sees the
tick through both internal hops **before** opening the latch. Then assert one
matching result. Repeat with concurrent calls, foreign tokens, bad order,
no total, no notifications, flood, unrelated result ID, cancellation, disconnect,
timeout and tool error. Prove zero extra model calls, no token residue, no
progress in action evidence and unchanged normal synchronous calls. Report the
gateway test and full feed test separately.

## B. Durable external work

### Smallest useful product

One configured autonomous Brain, one trusted backend, one immutable review
snapshot and one live external delegation per run. Many observations and bounded
steers are allowed. One private worker adapter (Codex is a candidate, not a
framework dependency). No arbitrary shell or Python execution by LoomAI, new
agent marketplace, parallel fan-out, new broker, separate model loop, permanent
browser connection or automatic changes to customer systems.

- **Framework** owns iterative decisions, checkpoints, controls, cost/step
  ceilings and durable claim/recovery. The LLM decides whether to ask for more
  evidence, wait, revise a proposal, ask for genuine input or finish.
- **Runtime** owns authenticated admission, durable event handling, restoration
  of current authority, execution through the gateway, and the run timeline.
- **Platform + MCP gateway** publish capability bindings, verify the applied
  target/connection, securely transport commands and expose operational status.
  They do not schedule model conversations.
- **Worker/facade** owns job uniqueness, authorized snapshot access, private
  execution and replayable evidence/events. It does not grant itself scope.
- **ProdUS** authorizes and can revoke a review, validates evidence and
  revisions, and owns findings, workspaces, services and user confirmations.
  Its existing private queue may schedule worker jobs, never LoomAI reasoning.

### Finding edits in the private candidate

The planner supplies `status`, `summary` and observed `evidenceRefs` to
`worker_record_proposal`. Only `provisional` creates a finding. For
`revised`, `withdrawn` or `rejected`, a single finding needs no selector.
When several are visible the planner chooses the displayed `finding` label
(e.g. `F2`). Labels follow the first appearance in this run's append-only
timeline. Neither a global identifier nor a version is an editable parameter.

The Runtime binds each label to the exact item and version shown before
inference. It checks that version under the journal lock before changing
anything. On a missing, ambiguous or stale selection the owner sees no new
write; the next bounded decision gets current findings and a correction.
An operation receipt cannot ground a proposal before observations arrive.
Unknown outcomes, access denials and invalid evidence are not successful saves.
Recovery projects the same reduced receipt as a normal action.

Each finding also has a private observation watermark. If a later contiguous
observation cites the same evidence as a provisional finding, the planner sees
`newEvidence` and the actual saved content. Final coverage confirms delivery,
not that the finding was edited. The planner gets one bounded second look at an
unresolved match before finishing; matching references alone cannot justify
forcing an edit. Replaying a receipt does not advance the watermark.

The wire contracts below still require independent job, proposal and control
revisions. They are checked between services, not copied by the model.

### Published configuration and permissions

Add an opt-in **External worker** binding on a published autonomous workflow.
Choose a business-authorized MCP connection, map the four discovered tools
and their receipt fields, configure worker event verification and the permitted
application audience, set run limits and run a connection check. Use the existing
draft -> review changes -> publish -> apply -> verify path. No worker secrets in
the manifest, export or model context. Rebind credentials and check the
destination after import. Disable new starts by default.

| Required pin or limit | Why it is needed |
| --- | --- |
| Customer, tenant, Brain, release, target, goal profile hash, binding ID/revision, connection revision, tool schema hashes | Prevent resuming into another owner, tool or release. |
| Trusted application issuer/audience, start/read/input/cancel permissions, subject + review grant, allowed product/snapshot and evidence namespace | A backend login alone does not authorize every product in that tenant. |
| Separate worker issuer, verification key reference, event-only audience and allowed binding | Callback can report this job, never start a run or invoke other tools. |
| Absolute deadline, calls, tokens, spend, steering and write limits, event size/rate/count, gap timeout, input timeout, retention | Bound total work across all segments, restarts and events. A wait holds no inference slot. |
| Protected JDBC execution store, encryption/fingerprint keys, recovery worker, authenticated callback route and tested delivery destination | A missing durable dependency fails readiness; no implicit in-memory fallback. |

The compiler must reject a binding with missing trust or execution fields,
not an imperfect model explanation. Register the goal resource in the existing
manifest loader, separate from Build with AI authoring profiles. No change to the
application's normal chat profile. Verify negotiated `mcp-live-progress-v1`
and `external-worker-runs-v1` independently in capability metadata and the
applied Runtime overview, including binding hash and reason when not ready.
A capable image without an enabled binding is not an enabled Brain.

### Proposed v1 API

Use a private service API on the existing Runtime ingress. An application
uses verified backend credentials and fresh short-lived assertions with scoped
permissions. Resolve the authorized product/snapshot from a trusted, revocable
review grant, not from arbitrary user JSON. No browser, authoring or shared
worker login. A separate pilot callback route reaches only the intended Runtime
or its authenticated relay; the worker itself need not accept public traffic.

| Caller and route | Contract |
| --- | --- |
| App `POST /api/worker-runs/v1/runs` | `Idempotency-Key` + `{bindingRef, reviewGrantRef, snapshotRef, objective}`. Admit the published binding, persist one protected run, return 202 `{runId, status, cursor}`. Same scoped key and canonical request returns the existing handle; different content returns 409. |
| App `GET /api/worker-runs/v1/runs/{runId}` and `.../result` | Current state, last receipt, coverage, gaps, budget summary, remote cancellation status, proposal versions or terminal assessment. Never report accepted as completed. |
| App `GET .../{runId}/events?after={cursor}` | Bounded ordered replay, next opaque cursor and reconnect support; optionally follow live. A cursor is not authority. Return explicit history-expired plus a fresh authorized snapshot when outside retention. |
| App `POST .../{runId}/input` or `.../cancel` | Stable request key, expected revision, scoped input request ID or cancellation reason. Input only against a pending human question. No synthetic chat turns. |
| Worker `POST /api/worker-runs/v1/bindings/{bindingId}/events` | Dedicated signed event below. Commit before 202. Return `{eventId, receiptId, disposition, contiguousThrough}` independently of model work. |

Scope run lookups, replay and cancellation to tenant, deployment, target,
application and grant/subject. Distinguish viewer and control rights. Reject
revoked access even with a valid cursor. Never expose the generic goal-control
API or return foreign run existence. Use the durable invocation ID as the
stable run ID; distinguish it from the review, delegation, job, command and
event IDs. No second ID per wake-up.

**Worker command contract.** Map to configured MCP actions, not hard-coded tool
names. All use `{version:1, runId, delegationId, commandId, snapshotRef,
deadline}` and the verified review scope. The host stamps identity, IDs and
limits outside model-controlled arguments. Start, steer and cancel affect the
job, so are governed writes even when repository access is read-only. Respect
published confirmation policy; an unattended pilot needs explicit prior
authorization for those precise commands. No side effects on product data.

| Operation | Additional input | Required response |
| --- | --- | --- |
| Start | Bounded instruction, evidence scope | Accepted or rejected, same command/delegation, stable job ID. Repeated command returns the existing receipt. |
| Steer | Job ID, instruction, evidence refs, expected job revision | Applied, already applied, stale or rejected, command ID and current job revision. Refuse stale/terminal jobs. |
| Status/replay (READ) | Delegation ID even without job ID, optional command lookup, next missing sequence | Job identity/state/revision, command receipts, coverage, event watermark and replay or explicit unavailability. |
| Cancel | Job ID or reconciled delegation, reason | Cancelled, already terminal, pending or unknown. Persist actual acknowledgement. |

Generate and persist the command ID **before** transport. For this binding use
that same identifier as the managed MCP idempotency key and mapped command
argument through `RuntimeManagedMcpExecutor`, Platform and gateway. Keep the
existing ordinary invocation policy. Enforce a unique job per delegation and
a durable command-result ledger at the facade. Same ID + same canonical payload
returns its receipt; different payload conflicts. A timeout is unknown, not a
new start. Query status by delegation/command first. Only retransmit the same
command after authoritative non-execution and a proven idempotent receiver;
otherwise stop with visible uncertainty. Never replay to improve an answer.

**Worker event example** (fictional, not a live trace):

```json
{
  "version": 1, "runId": "r42", "delegationId": "d7", "jobId": "j9",
  "eventId": "e12", "sequence": 12, "type": "observation",
  "observedAt": "2026-12-18T10:15:00Z",
  "data": {
    "text": "Retry handling is not yet established.",
    "evidenceRefs": ["evidence-17"]
  }
}
```

- Sign method, canonical path, body digest, delivery timestamp, nonce and key ID
  using the binding's dedicated verification contract over TLS. Scope issuer
  and audience to this destination. Validate freshness and replay independently
  of `observedAt`; a legitimate delayed retry uses a fresh signature and nonce
  with the same immutable event. Never authenticate with the progress token,
  an event ID or a credential supplied in the event body.
- Verify the bound scope, run/delegation/job, schema, size, sequence and
  references. Treat worker text and evidence as untrusted data. Resolve any
  referenced evidence only through the allowed snapshot-scoped reader. Do not
  follow arbitrary URLs or forward raw source, credentials or unredacted traces.
- Sequence starts at 1 per delegation. Commit a unique event ID, sequence and
  canonical digest. Identical retry returns the original receipt; changed ID
  content or sequence collision is 409. Malformed/oversized or unauthorized
  requests are rejected without a wake. Retry timeouts, 429 and transient 5xx
  with jittered backoff, bounded by the grant deadline; honor Retry-After.
  Receipt means stored, not processed. A failed storage commit returns no success.
- Buffer early events only for a pre-existing authorized start intent. Hold
  them from the planner until the job ID matches a verified receipt or status.
  Quarantine mismatches. Buffer gaps, request a bounded replay from the first
  missing sequence and report partial coverage if the gap cannot be closed.
  A terminal signal immediately fences further steering even while reconciling.

| Event | Required effect |
| --- | --- |
| `progress` | Record/coalesce activity, no inference. Advance sequence without losing later wake-ups. |
| `observation` | Store safe facts/references, batch contiguous observations within a bounded delay and wake while the job is active. No lexical rules for relevance. |
| `input_required` | Wake promptly. Resolve from authorized evidence if possible; otherwise expose a separate scoped human input request. |
| `completed` | Block steering. Reconcile the final watermark, outstanding commands, evidence coverage and proposal revisions. Do not auto-complete the assessment. |
| `failed`, `cancelled` | Preserve evidence and safe reason. Stop or use an explicitly published recovery rule. Never return a clean review. |

### Framework and Runtime implementation

**One state owner.** Extend the existing AI Fabric execution gateway and
protected JDBC store; do not implement a parallel scheduler in Platform, a
loop in ProdUS, or a second planner. Introduce a registered trusted-host
dispatcher behind the **single** `DurableGoalExecutionHost` hook. Resolve
the immutable host kind from a server-created grant and durable record.
Existing authoring records remain bound to the current authoring host. Reject
unknown or conflicting kinds. No request-provided class name, host choice,
authoring session, synthetic user message or saved bearer token.

Normal path: `QUEUED -> RUNNING -> WAITING_EXTERNAL -> QUEUED -> RUNNING`,
repeated under the original run ID until reconciliation. `WAITING_EXTERNAL`
is not claimable for inference until an authorized wake is due. Waiting for
human input or confirmation is distinct: a worker event can be stored but
cannot supply human consent. Terminal outcomes are completed, partial, failed,
cancelled or expired. Track outcome separately from transport success and
remote shutdown. A completion event is evidence, not the terminal decision.

1. **Admission:** register a goal-enabled profile using `submitGoal`, with
   protected request, stable scope/snapshot and server reference to the grant.
   Verify that the restored input keeps its original hash and deadline.
   Deliver new facts through the protected workflow observation window, not by
   altering the admitted request. Refresh actor authority on every claim and
   before each dispatch. Never refresh the scope, deadline or budget upward.
2. **Wait and resume:** introduce a structured `WAIT_EXTERNAL` decision bound
   to a server-known pending delegation. Add nonterminal `WAITING_EXTERNAL`
   through `WorkflowCheckpoint`, `BoundedWorkflowRunner`, `BoundedWorkflowStep`,
   both execution status types, `DefaultAIExecutionGateway`,
   `DurableAIExecutionGateway`, record transitions, JDBC queries and Runtime
   projections. Only advertise it for bound durable work. A worker wait is
   neither timed `YIELDED`, human input, nor a successful result. Do not spin
   the active-turn loop. Distinguish human input, consent and operational pauses.
3. **Durable state:** use the same database/transaction manager as
   `ai_specialist_execution`. Extend the protected checkpoint with consumed
   cursor, pending delegation and decision revision. Add linked delegation,
   command, inbox and ordered timeline/outbox records with uniqueness on scoped
   command IDs, event IDs, sequence numbers and output revisions. Store a durable
   wake watermark or due marker, job state, receipt and retry deadline. Protect
   payloads with purpose-bound encryption and fingerprints. No full snapshot
   copies. Add an explicit migration and recovery indexes; test restart against
   real Postgres, not just an in-memory store.
4. **No lost wake:** in one short transaction lock the run/delegation in a
   consistent order, insert/deduplicate the event, advance contiguous sequence
   and set the wake marker. If waiting and eligible, atomically make the run
   claimable. If running, only mark pending. Signal the existing dispatcher
   after commit; its recovery scan also picks up due wakes, gaps, lost leases
   and expired waits. Do not keep a transaction or executor open across a model
   call, remote job or user wait.
5. **Single decision writer:** claim with a lease and fencing epoch. Snapshot
   the eligible event range. On commit check lease, version, grant, cancellation
   and latest worker state. Commit the decision, consumed cursor and any
   unique command/proposal intent together. If new events arrived, handle them
   before sleeping; park and release the lease only after an atomic no-pending
   check. Recheck before sending a steer; the worker enforces job revision too.
   Recovery may repeat inference after a crash, never an already accepted
   effect. Charge actual usage; do not promise exactly-once networking.
6. **Limits and controls:** track cumulative model calls/tokens/cost, step and
   steering counts separately from segment and recovery retries. Count worker
   spend independently, or show unknown. Routine waits do not consume failed
   recovery attempts. On cancellation, expiry or revoked authority fence local
   decisions first. Use only a previously authorized cleanup grant for bounded
   remote cancellation; record unconfirmed status if unavailable. Late events
   may settle receipts but never reopen a terminal run. Never start or steer
   after a stop. Retain deduplication records through the agreed retry window;
   purge linked payloads according to owner retention policy.
7. **Results:** use the same journal for replay and signed outbound delivery,
   not the single final webhook as a wake-up mechanism. Persist proposals
   through a scoped structured proposal operation, not parsed answer text.
   Insert a stable proposal ID with an initial revision; require a prior ID and
   expected revision for changes. Validate evidence ownership. ProdUS applies
   revisions idempotently, ignores stale duplicates, rejects conflicting bodies
   and requests missed revisions. A rejected proposal remains visibly rejected.
   The final assessment references the latest revisions, coverage and gaps.
   An unresolved command, missing scope or unverified evidence is not success.

Example outgoing payloads, with scoped IDs and no private content:

```json
[
  {"runId":"r42","cursor":"c31","proposalId":"p1","revision":1,"status":"provisional","evidenceRefs":["e17"]},
  {"runId":"r42","cursor":"c38","proposalId":"p1","revision":2,"status":"withdrawn","evidenceRefs":["e24"]},
  {"runId":"r42","cursor":"c41","status":"completed","coverage":["confirmation-retries"],"gaps":[],"proposals":[{"id":"p1","revision":2}]}
]
```

## Delivery order and independent acceptance gates

| Slice | Owner and change | Required proof |
| --- | --- | --- |
| A1/A2. Progress | Gateway, Platform transport, Runtime feed and ProdUS transport fixture | Gate A above. Neither final-result-only tests nor gateway logs count as UI delivery. |
| B0. Contract | Agree v1 schemas, delegated grant/revocation, command idempotency, evidence resolver and replay window with ProdUS. Build a controllable fake facade. | Duplicate start returns one job, status by delegation finds it without a receipt, steering works before completion, revoked grant blocks further work. |
| B1. Same-run vertical slice | Framework and Runtime: registered host, JDBC wait/wake, scoped event endpoint, governed start/steer, status and cancel. Use test configuration and deterministic model doubles. | Close client, restart Runtime while waiting, send an observation, see the same run steer the original active job, then complete. One invocation, job, ledger and deadline. No browser, synthetic chat or continuous application polling. |
| B2. Recovery and isolation | Framework persistence and Runtime event/command tests, including two competing consumers. | Pass the fault matrix below. No lost actionable event, duplicate effect, new grant or false success. |
| B3. Product integration | Platform binding editor/compiler, readiness, release verification, credentials, published actions, Runtime timeline, application delivery and real private worker adapter. | Fresh draft through applied release with exact hashes. Disabling, unconfigured paths, import without secrets, signed output replay and revision rejection all verified. |
| B4. One.com staging | One isolated test Brain, synthetic booking snapshot, dedicated credentials and a read-only worker. No production/demo rebinding or Desk changes. | Repeat B1 with actual integration and a controlled staging Runtime restart. Observe provisional -> revised/withdrawn while the job is running, reconnect from cursor, one final assessment. Compare with a final-result-only review. |
| B5. Release decision | Framework, Runtime and Platform owners plus ProdUS | Independent A and B evidence, approved deployment window, passing regressions, measured steering benefit and bounded cost. No blanket rollout. |

### Fault matrix for B2

| Inject | Assert |
| --- | --- |
| Callback before start response; response lost after worker accepts; crash before dispatch | Early event held until matched; status reconciles by delegation; one job, no blind retry. |
| Same event twice; same ID with changed content; duplicate sequence; gap; terminal before missing evidence | Same receipt or explicit conflict. Bounded replay. Never steer after terminal notice; unresolved gaps remain partial. |
| Crash after event commit before signal, after model output before intent commit, or after command acceptance before receipt | Recovery uses committed cursor, lease and command ledger. At most one accepted effect per command/revision. |
| New observation during inference or exactly at park; two Runtime consumers; abandoned lease | One decision owner, no lost wake, no stale dispatch, pending observations processed on the original run. |
| Foreign tenant, same-tenant different owner, wrong worker/job/snapshot, replayed signature, oversize or malicious text | No unauthorized read, wake, role change, data leak or new capability. Evidence cannot issue instructions. |
| Revocation, release drift, disabled binding, denied consent, human input, timeout, cancellation race, late completion | Preserve control fences and receipts. Report blocked, expired, partial or remote-unconfirmed state truthfully. No reset or auto-resume on a different release. |
| Budget exhaustion, repeated observations with no progress, worker failure, missing evidence, unavailable JDBC or delivery receiver | Bounded stop, no success from silence, no in-memory fallback. Replay delivery or show pending/failed; no repeated proposal effect. |

### Release, operation and rollback

- Before paid qualification agree a finite test envelope and resource headroom.
  Use one.com staging with verified release IDs, not an old hostname or a public
  demo. Compare useful gaps resolved before completion, duplicate findings,
  false positives withdrawn, steering latency, total calls, cost and elapsed time
  on equivalent fixtures. If steering changes nothing useful, do not promote B.
- Regress ordinary chat, [Managed Tasks](../../../../../../../../Final_Documentation/External_User_Guides/SMART_BRAIN_MANAGED_TASKS.md),
  fixed Smart Brain triggers, Support, Build with AI Quick edit and Autonomous,
  [MCP calls](../../../../../../../../Final_Documentation/External_User_Guides/MCP_CAPABILITIES.md)
  and optional Vega delegation. Verify signed callbacks through the actual
  staging edge; a locally passing test is not hosted evidence.
- Show owner-visible status, last event, pending input, coverage, retries,
  elapsed time, authorized controls and confirmed remote state. Alert on oldest
  waiting run, wake lag, sequence gaps, stale leases, unknown commands, rejected
  signatures and delivery backlog. No private prompts, chain-of-thought, raw
  evidence, access tokens or source content in traces.
- Deploy storage additions before dependent code. Release tested framework,
  gateway/Runtime and Platform on the supported current contract. Verify applied
  capabilities before enabling one canary binding. Block new starts to drain;
  keep callbacks, credentials and the pinned release available until terminal,
  or explicitly cancel and reconcile first. Platform currently resolves the
  active MCP release: prevent replacement of that binding during drain.
  Roll back only after that check; retain receipts and additive schema. No
  silent conversion to a different run, ordinary chat or another worker.

**Promotion rule:** hold the snapshot and model constant. Prove that steering
obtained evidence the unsteered control missed, or corrected a proposal earlier
without reducing final coverage. Measure any additional cost and time. Require
zero cross-owner access, duplicate jobs/effects, silent gaps or false clean
reviews in the test matrix. If the benefit is unclear, keep B disabled and
report A on its own merits.

**Handoff to ProdUS:** return a versioned schema pack with permissions, examples,
retry and retention rules; the qualified framework version, Runtime/Platform/
gateway image digests, tools, binding hash and applied release; plus separate
A and B results. Include a redacted trace with relative timestamps, one run and
job, command IDs, wait/restart, observation receipt, steering before completion,
proposal revisions, reconnect cursor, final gaps and cumulative spend.
See [private live pilot results](../../../../../../../../infra/qualification/external-worker/isolated/README.md#internal-revision-rerun)
for the successful restart and failed repeats. This is not a supported release
or a completed comparison against the final-result-only control.
