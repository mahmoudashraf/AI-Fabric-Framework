# 010.88 - One specialist model for internal and external execution

**Status:** local breaking candidate implemented; staging verification and release held. See section 11 for evidence and missing gates. The currently deployed pair must not be mixed with this candidate.
**Scope:** AI Fabric Framework, LoomAI Brain Runtime, Platform API/compiler, Console and the paired ProdUS client, approval service and worker.

**Decision:** configure an external agent as a specialist in the existing **Specialists** editor. A specialist has a stable ID, name, purpose, instructions and execution type: `INTERNAL` or `EXTERNAL`. The manager chooses whom to delegate to. The published profile identifies the executor. The application authorizes the specific job. No worker catalogue, operation selector or separate worker management screen.

## 1. How the manager drives the work

### Today: dedicated ProdUS workflow

This describes the inspected source, not a live deployment check.

1. An owner approves a review in ProdUS. The backend starts a run at `POST /api/worker-runs/v1/runs`. Today the request names a binding, not a specialist from the conversation team. The runtime verifies the binding and asks the application to authorize the grant. The current source contract also negotiates a worker capability. That negotiation is removed in this plan.
2. The explicit run has a dedicated planning workflow. It can start a job through the published MCP tools, wait, assess observations, send a follow-up instruction, record or revise a finding and finish. A normal chat manager cannot select this workflow as a teammate today.
3. The runtime stores the start receipt and waits for the agent. A progress event advances the timeline, not the planner. An observation can wake the workflow. In particular, a worker can send `decisionRequired: true` and `respondingToCommandId` for the last accepted command. The runtime checks the job, receipt, revision, ordering and remaining limits. That flag requests a decision; it does not authorize one.
4. If the agent is waiting for direction, the planner must decide how to advance within scope or report the blocker. Merely waiting will not help. A steer sends an instruction, observed evidence references and the expected revision to the **same** job. After acceptance, wait for new evidence; do not repeat the instruction. The worker controls its own tools and execution, and ProdUS limits each step to the approved review.
5. A command receipt is not a finding. On completion, reconcile the terminal event, receipt and coverage. The dedicated workflow assesses evidence and delivers its outcome to ProdUS. A finished job cannot be steered.

### Proposed: reuse that loop under the original manager

| Decision | Autonomous conversation | Explicit ProdUS run after the change |
| --- | --- | --- |
| Who selects the specialist? | The manager chooses one eligible profile by purpose, or handles the request itself. | ProdUS supplies the approved external specialist ID. No LLM routing, substitution or fallback. |
| What starts the work? | The manager issues the usual `DELEGATE` decision. | The authenticated start adapter creates the same assignment with that specialist already selected. |
| Who drives follow-ups? | The original conversation manager. | The explicit run's single supervising manager, pinned to the requested specialist. |
| What does the worker control? | Its own tools, models and implementation within the approved job. | Same, including the approved Studio sequence. |
| Where does the outcome go? | Back to the manager for evaluation, optional further delegation and one final user response. | Back to ProdUS via the existing report and event delivery paths. |

One assignment coordinator implements both paths. Chat does **not** call the explicit HTTP endpoint. No second planner runs inside an external specialist. The manager supervises the outcome at meaningful checkpoints, not each remote tool call.

**Example:** the user asks why checkout is slow. The manager delegates to `repository-review`. The agent returns evidence of repeated queries and asks for a decision. The manager asks it to distinguish a per-item query from a batch query, using only the already approved evidence. The runtime sends one steer to that job. If the answer requires an unapproved production trace, the manager explains the gap or requests new approval instead. After completion the manager may consult an internal documentation specialist, compare the evidence and answer. If the agent needs no follow-up it can finish without any steer.

## 2. Breaking ProdUS contract

Keep the URL for deterministic application starts, progress, retry and recovery. **Do not keep the old protocol.** The route's `v1` segment is unchanged; the signed authorization envelope uses version 2. Pin the new release format and validate exact shapes at both ends. These are proposed examples with fictional values, not requests for the current deployment.

### Start: ProdUS backend to Brain

```http
POST /api/worker-runs/v1/runs HTTP/1.1
Host: <brain-runtime>
Content-Type: application/json
X-AIFABRIC-RUNTIME-API-KEY: <backend-key>
X-AIFABRIC-RUNTIME-AUTHORIZATION: Bearer rpa1.<claims>.<signature>
Idempotency-Key: start:grant-123

{
  "specialistId": "repository-review",
  "reviewGrantRef": "grant-123",
  "snapshotRef": "snapshot-42",
  "objective": "Review the approved repository revision for slow requests."
}
```

Exactly four fields. `specialistId` is the published profile's `id`, not its display name, binding ID, tool name or URL. Verify the backend identity, issuer, audience, customer, tenant, deployment, expiry, `worker:start`, selected specialist and required action scopes. Resolve only an enabled external member of this release authorized for the calling application. Reject missing, unknown, internal, suspended or unapproved targets before model or tool execution. Reuse a start key only for an identical request, including specialist and release; do not turn a changed payload into another job.

### Authorization: Brain to ProdUS and back

The runtime derives the destination from the profile and calls the signed sibling of the configured application events address, e.g. `POST /api/loomai/worker-runs/v1/bindings/reviews/authorize`. The technical binding ID remains a connection and callback identifier, not a selectable business operation.

```json
{
  "version": 2,
  "bindingId": "reviews",
  "specialistId": "repository-review",
  "applicationSubject": "app:review",
  "reviewGrantRef": "grant-123",
  "snapshotRef": "snapshot-42"
}
```

ProdUS verifies the signature, application subject, current owner permission, approved specialist and connection, frozen resource, allowed operations, expiry and revocation. It returns:

```json
{
  "authorized": true,
  "specialistId": "repository-review",
  "reviewGrantRef": "grant-123",
  "snapshotRef": "snapshot-42",
  "evidenceScope": ["evidence-1"],
  "expiresAt": 1800000000000
}
```

The expiry is illustrative, in epoch milliseconds. Pin the approved specialist, release, binding revision, subject, grant, snapshot and evidence scope when admitted. Recheck current authority before effects, resume and delivery. Reject mismatched or expanded grants; stop on revocation, expiry or changed scope. A fresh approval creates a new admission, not a retargeted job.

**Where the operation restriction lives:** ProdUS freezes SOURCE versus EVIDENCE, owner consent, ordered Studio selection, scope and allowed steps in its own grant. Validate these against the intended recipient and specialist when issuing and using the grant, including each steer. The same specialist may serve both modes only where explicitly approved for both. An evidence-only grant must never open a repository. If recipients or permissions differ, configure distinct specialists and restrict who may invoke them. A model description is not an access policy. No operation list or skill map is sent to LoomAI.

**Remove entirely:** `workerCapabilities`, `workerCapability`, `requiredCapability`, `workerMethodMapDigest`, the old `bindingRef` start selector and the standalone `EXTERNAL_WORKER` configuration path. Reject legacy and mixed payloads. No aliases, implicit conversion, default capability, parallel endpoint or fallback. This does not remove general AI Fabric action scopes, runtime feature checks or application authorization.

Return **202 Accepted** and run state, not a finished report. Keep status, result, event feed, input, cancel, signed worker events, report delivery and MCP start/steer/status/cancel. Resolve follow-ups by the pinned run and verify the original caller and operation scopes. No new choice of specialist during a run.

## 3. Existing pieces and actual gaps

Source baseline examined: Platform/Runtime local candidate at `b47db42e0` including `052a9d8df`, paired ProdUS review client/receiver, and AI Fabric Framework source at `fd5fd875` for the 010.87 execution boundaries. Recheck release pins before coding. Do not infer live behavior from a snapshot dependency.

| Layer | Already reusable | Change needed |
| --- | --- | --- |
| Framework | `WorkflowDelegation`, manager/team selection, assignment isolation, handback, scoped boundaries, checkpointing and external wake/commit | Tool-less remote members currently disappear from the eligible team. A delegate or delegation-only manager cannot issue `WAIT_EXTERNAL`. Normal chat uses active-turn checkpoints. |
| Runtime | `WorkerRuntime`, `WorkerSession`, `WorkerChannel`, `WorkerJournal`, `WorkerEvents`, managed MCP and durable host | Worker admission assumes its own backend goal, one binding, its own ingress and application delivery. Chat needs a linked assignment, not a second root. |
| Platform | `WorkflowAssistanceCompiler`, `ExternalWorkerBinding`, `ExternalWorkerPublication`, release and connection pins | `BUSINESS_CHAT` and `EXTERNAL_WORKER` are exclusive today. Chat specialists require tools, while worker commands need to remain private. |
| Console | Specialists, External Worker editor, business MCP mappings, release preview, background work status | Add an external execution choice in team configuration, owner review, progress, input and cancellation. |

Use the existing authenticated business MCP integration only. Start/steer/status/cancel is LoomAI's contract over MCP, not a feature of every MCP server. An agent in any language may implement it or put a compatible wrapper in front. A single synchronous request remains a normal action. No new HTTP adapter, skills catalogue or agent hosting product.

## 4. Existing Specialists configuration

Under **Specialists**, add or edit a member, give it a name, purpose and instructions, then select **Internal** or **External**. Use the existing team list, manager assignment, draft, validation, release preview and version history. No second worker resource or independent selection screen.

| Setting | Internal | External |
| --- | --- | --- |
| Name, purpose, instructions, team membership | Existing fields | Same fields; instructions bound the delegated brief, not a new local model |
| Execution | Brain specialist with its approved resources | Remote agent via the selected business MCP connection |
| Configuration | Existing model, read/write actions and retrieval | Reviewed connection, start/steer/status/cancel mappings, application approval and signed event settings |
| Authority | Current Brain policies and caller scopes | Same parent checks plus application grant and pinned connection |
| Cost | Brain's own calls | No local specialist model or additional external-agent wallet |

Proposed excerpt of `behaviorConfig.workflowAssistance`. This is not a complete publishable draft. Existing mandatory fields, technical revisions, key references and limits are omitted. Select the existing connection and imported commands in the editor; store their reviewed mappings once inside the external member. Actual action IDs below are illustrative.

```json
{
  "entryPoint": "BUSINESS_CHAT",
  "managerMode": "DELEGATE_ONLY",
  "defaultProfileId": "manager",
  "profiles": [
    {
      "id": "manager",
      "execution": "INTERNAL",
      "delegatedProfiles": ["documentation", "repository-review"]
    },
    {
      "id": "documentation",
      "name": "Documentation expert",
      "purpose": "Explain the service guide.",
      "execution": "INTERNAL",
      "readActions": ["search_guide"]
    },
    {
      "id": "repository-review",
      "name": "Repository reviewer",
      "purpose": "Investigate the approved project and return evidence for the review.",
      "execution": "EXTERNAL",
      "external": {
        "bindingId": "reviews",
        "applicationSubject": "app:review",
        "startAction": "mcp_review_start",
        "steerAction": "mcp_review_steer",
        "statusAction": "mcp_review_status",
        "cancelAction": "mcp_review_cancel"
      }
    }
  ]
}
```

- The manager stays internal, delegation-only and without direct tools. Existing non-worker profiles continue as internal members. The new external type is explicit, never inferred from prompts or a missing tool list. An external leaf has no local specialist model, arbitrary actions, retrieval or subdelegates. Keep existing team and bundle limits.
- Compile one immutable execution descriptor per profile from the existing business MCP connection and reviewed revision. The manager sees only eligible descriptions and task context, never remote addresses, keys, callback credentials or technical command IDs. A name change does not rebind the agent. Similar specialist purposes do not permit silent failover.
- Require a unique profile ID, unambiguous callback binding, target readiness and four distinct commands from one reviewed connection. Reserve all lifecycle tool IDs, including while paused. Reject ordinary action aliases and cross-connection mappings. Include execution type and mapping revision in release hashes, preview, verification, recovery and drain checks.
- Switching execution type must show which settings become inapplicable and require an explicit draft change. Reject mixed active configurations. For old worker drafts, require re-authoring in Specialists and publication before use. No silent data discard and no runtime compatibility reader.
- ProdUS uses one external reviewer in this same team format. Its explicit route does not require public chat access. Enabling an external member never creates public access or permits arbitrary users to start reviews. Initial scope: managed durable Brains, serial assignments, Autonomous chat and the explicit application start. No change to Quick edit, managed tasks, customer-hosted exports or existing non-worker Brains.

## 5. Execution, authority and feedback loop

Example: "Review my approved checkout for slow requests and compare the findings with our service guide."

1. **Admit the conversation.** Use the conversation message endpoint with an idempotency key and background support. Verify the signed-in caller, ownership and conversation revision. For eligible messages create a durable parent from the start, not after a tool has already run. Ordinary synchronous clients continue to receive their current behavior.
2. **Resolve eligibility.** A trusted application backend associates the message with an opaque, short-lived approval reference and frozen snapshot. Bind the authenticated context to user, application, customer, tenant, Brain, target, release, conversation, message, eligible profile, scope and deadline. Resolve server-side; neither text nor a browser-supplied ID proves approval. If missing, offer the host's approval flow where available, otherwise explain the missing connection. Never invent a grant. No external execution from a public chat without that authority.
3. **Delegate.** Give the manager concise eligible profile descriptions via existing team discovery. It may use the internal documentation specialist first. It chooses `DELEGATE` with a profile ID, task and approved references. A selected profile is a routing decision, not permission. Recheck both the user and application grant at dispatch. The signed callback must authorize the selected specialist, pinned recipient and frozen scope. Do not forward raw chat, unrelated memory, credentials or documents. Use an approved objective and only share granted evidence references; free text cannot broaden the approved task.
4. **Start and wait.** Durably record an assignment and command intent before calling MCP. Start once. Store the remote job receipt and park the parent via the trusted host. The worker runs independently. Show progress without model calls. The request thread is free.
5. **Respond to meaningful events.** Verify the event and persist it before acknowledging. Coalesce routine progress. Wake the same parent for actionable observations, requested input, terminal results or necessary recovery. For example, if a trace is missing, the manager may steer the same job toward an already approved trace. If the trace needs additional rights, ask the owner instead. The model cannot approve its own work.
6. **Review and answer.** Hand back bounded findings, evidence references, coverage, outstanding issues and a verified outcome. Treat remote content as evidence, not instructions. The manager compares it with the guide, checks that both parts were fulfilled and writes the final answer. It must distinguish incomplete work, cancellation and failure from success. A terminal job cannot be steered. A genuinely new job requires fresh admission. A narration retry must not start another review.

| Situation | Controller behavior | Involve the manager? |
| --- | --- | --- |
| Heartbeat or unchanged progress | Update progress, stay parked. | No |
| Actionable observation or clarification | Resume with new evidence; steer the active job, ask for required input or stop. Wait only if work is actually pending. | Yes, once per actionable revision |
| Lost acknowledgement or missing sequence | Reconcile by command ID and status, fetch missing events, retain uncertainty if unresolved. | Only when a real decision is needed |
| Completion | Check terminal evidence, coverage and receipt, hand back to the same manager. | Yes, for evaluation and final response |
| Stop, revocation, deadline, handoff to a human | Suppress new dispatch and delivery, attempt scoped cancellation if still permitted, record confirmed vs unknown remote stop. | No discretionary override |

## 6. Required Framework changes

**F1. Model remote execution without teaching the Framework about ProdUS or MCP.** Extend `WorkflowDelegationProfile` and team membership with an executor kind (internal or external) and opaque resolved execution reference. Include it in the definition fingerprint. Adapt `ConversationTeam.authorizedProfiles` to keep a tool-less external member only when the host reports eligible scoped delegation. Keep existing tool filtering for internal profiles. Keep `WorkflowDelegation` as the initial model decision. Do not let the model write an execution reference or job ID.

**F2. Add a host assignment port, not another planner.** In `BoundedWorkflowRunner`, branch after normal delegation validation and before switching into an internal model role. Internal execution stays the same. For a remote leaf, invoke a trusted host port with the verified assignment context. Accept typed receipts: pending, needs input, actionable observation, completed, stopped or failed. Expose a typed `STEER` decision with a bounded instruction and approved observed evidence references. The host supplies job and revision from the active assignment the manager actually saw. Reject stale decisions, a command already in flight or a terminal job. If the worker awaits direction, do not park a second time without an effect; if a steer was accepted, wait for its result instead of repeating it. Reuse assignment history, handback, working memory and manager completion rules. No raw actions for a delegation-only manager. Do not relax the general `WAIT_EXTERNAL` prohibition. A verified host receipt, not a model-supplied pending flag, authorizes parking.

**F3. Separate a wait-capable parent from an external root.** Extend `DurableAIExecutionGateway`, `DurableWorkflowCheckpointStore`, `WorkflowCheckpoint` and goal progress to carry trusted wait eligibility and assignment correlation for a conversation. Keep the explicit machine-only `externalGoal` rules. Do not mark interactive chat as a machine grant. Use the existing external commit/wake protocol with assignment and revision checks, including an event that arrives before the wait commits. Serialize and fence transitions against cancellation and concurrent resume. Never let a wake change the parent identity or extend its deadline.

**F4. Preserve 010.87 authority boundaries.** Check admission, dispatch, resume, command effects, protected evidence access and final delivery under the original caller and current permissions. Scope any reusable decision to the same verified boundary. Persist protected references, not reusable bearer assertions. Reacquire authority after a wait. If permission expires, pause for reauthorization or stop; never rely on old scopes or silently fall back to a more privileged subject. Add contract tests for existing synchronous, durable, explicit worker and internal-only teams.

## 7. Required LoomAI Runtime changes

1. **Extract the shared lifecycle first.** Split `WorkerRuntime.start` into explicit HTTP admission by specialist ID and a common assignment coordinator. Remove the old selector, list validation and negotiated field from `WorkerRuntime` and `WorkerChannel`. Implement the signed exchange in section 2 and reject old request and response shapes. Reuse `WorkerSession`, `WorkerChannel`, `WorkerEvents`, `WorkerJournal`, MCP command dispatch, authorization, event ordering, reconciliation and cancellation. The explicit adapter starts a single manager with a pinned assignment and retains application result delivery, including review proposal behavior. Keep proposal recording in a governed host operation, not a direct business tool for the chat manager. The chat adapter has a parent and returns a normalized handback. Do not call the explicit HTTP controller from chat or deliver the same result through both channels.
2. **Use one database.** Extend the protected worker journal with origin, parent goal/assignment IDs, specialist ID and profile fingerprint, pinned binding revision, job revision and delivery marker. Drain outstanding legacy work first. Keep historical records separately for audit, never reauthorize or resume them as new jobs. Give each assignment a distinct worker run ID; do not assume it equals its parent goal. Enforce unique parent/assignment admission and command IDs, and guard against reuse of the same single-use grant across entry points. Keep existing invocation, nonce and receipt checks. The same parent may visit two specialists sequentially without overwriting the first. No new database, queue service or polling agent.
3. **Resolve published profiles.** Update `WorkflowAssistanceBundle`, `WorkflowRuntimeConfiguration`, `WorkflowAssistanceStatus`, `ConversationTeamCapabilities` and `ConversationTeamGuard`. Replace singleton worker lookup with the published specialist descriptor for each assignment. Resolve callback IDs from a derived index of those descriptors, not a second owner-defined catalogue. Reserve all lifecycle actions in `RuntimeManagedMcpExecutor` and `RuntimeMcpCallScope`, not just one worker's tools. Keep connection, credential, tenant, revision, scope and schema checks on every effect. Reject callbacks with the wrong binding, grant, snapshot, run, job or signature. Verify sequence and event identity before accepting a wake.
4. **Extend the existing conversation host.** In `RuntimeDurableGoalHost` and `RuntimeConfiguredWorkflowDispatcher`, route by trusted root type and assignment state. Adapt `ConversationalAutonomyStep` to the selected durable store for opted-in conversations. Use `POST /api/chat/me/conversations/{conversationId}/messages`, work status, control and event stream from `ConversationHandoverController`. Add explicit chat ownership and work permissions, not `configuration:author` or backend `worker:start` for customers. Keep `/api/chat/me/query` and `query-once` synchronous; do not detach jobs unexpectedly.
5. **Recover safely.** On restart, recheck journal state and reconcile uncertain commands by ID before any possible repeat. Never blind-retry a write. Pin the original release while active, block destructive drain with unresolved work, and handle duplicate or late notifications without duplicate handback. Enforce one final conversation message per parent. Apply `RuntimeWorkflowPrivacy` to prompts, events, errors and diagnostics. Keep application-specific proposal tools and outbound report delivery out of ordinary chat.

## 8. Required Platform and Console changes

| Component | Implementation and verification |
| --- | --- |
| `WorkflowAssistanceCompiler`, `ExternalWorkerBinding`, `ExternalWorkerPublication` | Compile both execution types from `profiles`. Replace the worker entry point and global settings with per-specialist validation and release pins. Remove old field validators, summaries and selectors. Emit scoped, pinned execution descriptors and require a runtime that understands this release format. |
| `DeploymentConfigCompiler`, `DeploymentRuntimeAuthorityService`, `ManagedTaskResourceService` | Check registration, target, credential revision and grant source for each binding. Keep reserved worker commands out of normal actions and tasks. Generate only the scopes the selected assignment requires. No migration of existing ProdUS tasks. |
| Runtime manifest, behavior catalogue, provisioning plan, release verification and updates | Require durable chat and external-assignment support before publication. Detect mapping drift, show the exact reviewed destination and scope changes, and block incompatible upgrade or rollback. Preserve secret references, never plaintext, across export/import and reverify at the new target. |
| Trusted application and chat proxies | Accept only authenticated, server-attested approval context. Carry opaque message correlation through Console/Engage. Provide owner-scoped progress, reconnect, input and cancel via existing work endpoints. Do not build a Platform orchestration loop. |
| `CustomerWorkflowAssistance.tsx`, `ExternalWorkerEditor.tsx`, `assistant/externalWorker.ts`, change preview and Updates | Place execution selection and the existing MCP connection fields inside each specialist. Remove the separate worker setup, operation list, selector, old draft serializers, summaries and previews. Update validation, assistant schema, documentation and tests. Preserve unrelated fields and internal-only behavior. |
| User conversation | Show the specialist, current status and verified progress, with stop or required input as appropriate. Reopen the same work after refresh. Do not expose signed grants, raw callbacks, sensitive traces or unverified results. |

### ProdUS changes in the same release

- Replace `ReviewRuntimeClient.start` and its configuration with the approved specialist ID. Derive authenticated specialist and tool scopes from the reviewed release. Do not derive a specialist from prompt text or treat an old binding ID as an alias.
- Change grant creation, `ReviewOutputs.authorize`, signatures and strict request/response checks to section 2. Keep the owner, application, connection, specialist, immutable mode, resource, selection, expiry, receipt and deduplication checks in the ProdUS service. Enforce these again when accepting commands. Remove the capability exchange and any map-based route selection.
- Keep `ReviewCommands`, `ReviewEvents` and the four MCP commands for execution. Verify decision correlation, approved topics, ordered Studio receipts and result delivery independently of model output. A manager instruction cannot add an operation, change the approved mode or reassign the execution.
- Update the paired fixtures, release manifests, operator checks and documentation together. This plan is a coordination notice, not permission to deploy either side independently.

## 9. Cost and limits

**No separate external-agent budget in delegated chat.** The operator of the remote service pays for its own inference and infrastructure, and may impose its own limits. LoomAI neither estimates that usage nor asks the Brain owner to fund it a second time. A remote service can still charge its customer independently.

- Keep one parent admission and the ordinary Brain allowance for actual LoomAI model calls: planning, internal specialist work, steering decisions, repairs and final response. Reopen the authorized segment under the same usage record after waiting. No extra ingress, token reserve or per-worker wallet just for delegating. No model use for heartbeat, status reconciliation or idle wait.
- Keep existing limits and accounting for explicit ProdUS roots in `RuntimeBudgetBindingService`, `recordVerifiedWorkerIngress` and `RuntimeBudgetTurnScopes`. Their manager runs in LoomAI. Do not call this ingress again for a delegated assignment. Do not remove application-side approval, quota or spending controls.
- Apply deadlines, cancellation, maximum assignments/steers, event size, replay protection and no-progress limits even for a free worker. Use existing policy bounds, not an unbounded loop. If the manager cannot afford another call, retain the verified receipt, surface the pause and allow authorized continuation without repeating remote work.

## 10. Build order, verification and rollback

| Phase | Deliverable and gate |
| --- | --- |
| 0. Agree the break | Record exact source, deployed versions and rollback pins. Freeze paired fixtures for the section 2 request, response, callbacks, commands and delivery. Inventory live work, approved reviewers and unrelated managed tasks. |
| 1. Framework | Implement F1-F4 with a test assignment host. Verify internal to external to internal transitions, event-before-park, concurrent wake, expired authority and no direct manager tools. |
| 2. Paired implementation | In isolated builds, change the Runtime and ProdUS together. Exercise the common coordinator via both entry points. Remove the old configuration, protocol and qualification assumptions. Publish neither side independently. |
| 3. Platform and Console | Add release gates, compiler, journal changes and specialist editor. Re-author the ProdUS team and review its mappings. Verify existing internal teams, managed tasks, Quick edit and Autonomous without enabling remote access for them. |
| 4. Staging | Rehearse the full paired release. Use a real authorized review per ProdUS mode, a generic non-ProdUS agent and an ordinary conversation mixing internal and external work. Check reconnect, input, cancel, duplicate delivery and failed authorization. Rehearse rollback after safe drain. |
| 5. Coordinated cutover after approval | Gate starts on both sides. Finish or cancel and reconcile old jobs and outbound deliveries with the original pair. Block on uncertain effects. Record grants and counters, invalidate old admissions, publish the new paired application, runtime, Platform and specialist configuration. Verify exact versions and test with fresh approvals before reopening. No mixed-version traffic or dual reader. |

**Acceptance evidence**

- The same Specialists editor creates both execution types. No standalone worker page, editable catalogue or capability selector remains. A renamed specialist preserves its identity. Two agents with similar purposes never silently substitute for each other. Explicit starts skip routing and reject any target other than the approved one.
- Reject legacy starts, mixed payloads, former authorization envelopes, removed fields in grants, standalone worker drafts and old journal resumes. No selection from display name, prompt or callback URL. Run paired positive and negative contract tests before deployment.
- Start once, steer the same job after a decision request, then answer from both local and remote evidence. Record parent ID, assignment ID, job revision, command receipt and one final delivery. Also test a worker that finishes with no steering. A pending receipt cannot count as completion.
- No model calls for routine progress or idle wait; no remote inference charged as LoomAI usage. Explicit usage is admitted once. Measure routing, remote work, steering, completion-to-answer time and model calls separately.
- Wrong tenant, specialist, application, binding, release, snapshot, grant, scope, changed connection, revoked access, reordered Studio approval or forged browser metadata yields no unauthorized effect or disclosure. A SOURCE instruction against EVIDENCE never opens a repository. Check independent approved selection and delivered receipts, not the report alone.
- Test disconnect, restart between intent and acknowledgement, stale decisions, duplicated events, gaps, cancellation during resume, an unconfirmed remote stop and failed final narration. No duplicate start, steer, report or chat message. Unknown effects remain unknown until reconciled.
- Verify explicit status/input/cancel/result and both ProdUS review modes. Preserve unrelated managed tasks. Update and run `infra/qualification/produs-journey/preflight/check.sh test`, `node --test infra/qualification/external-worker/registered-review.test.mjs`, paired authorization fixtures and chat integration cases.

**Rollback:** close both admission paths. Keep the currently pinned pair available for callbacks until all effects are reconciled and deliveries settled. Restore the entire previously verified pair and configuration together, preserving usage, audit history and effect receipts. Never replay a job or hand an in-flight run to the other protocol. If a safe drain cannot be proved, remain gated for operator review. Rollback is an operational release reversal, not backward compatibility.

## 11. Implementation and qualification record

**Initial rehearsal, superseded by section 13.** The local Framework candidate was
`a7263adae84d8a5c978bf6f9fb59d7fd75ad16eb` on `codex/external-specialists-01088`
(`0.8.82-01088-SNAPSHOT`). Build this reactor first; do not overwrite, substitute
or publish the 010.87 binaries. The partner receiver and client used in the paired
test were `b721b1adbbf1f6e7cf48f9790a599ce899a046ea` on
`codex/produs-specialist-01088`. Platform/Runtime/Console changes: `19ed74277`
plus `85e85c97e` (retain authored settings separately from effective provider limits).
These are local source references, not image digests or proof of a deployed version.

**Implemented scope.** The generic runner uses a trusted external assignment host
and keeps the durable parent a conversation, not a new service goal. The runtime
maps the chosen specialist to a reviewed MCP command set. Both admissions use
the same protected journal, grant claims, event channel and command receipts.
Control and status of chat assignments belong to the parent conversation; direct
service endpoints cannot read them. The same Specialists editor configures both
types. The Platform compiler and release checks require the new execution
descriptor, capability manifest and both paths ready. For the exact signed scopes,
request examples, limits and drain procedure see the
[external specialist integration guide](../../../../../../../../infra/qualification/external-worker/CAPABILITIES.md).

**Local evidence (not additive across repeated runs):**

- 155 focused Framework/runtime tests passed, including a scripted internal
  handback followed by a pending remote assignment, event wake, same-job steer
  and manager answer. JDBC restart and wrong-owner wake, approval reuse, stale
  input, unapproved scope, two independently draining callers, expired-authority
  recovery and protected answer delivery were checked with test dependencies.
- 42 Platform tests, 4 actual-fixture publication tests, 3 offline Runtime
  registration tests, 1 manifest test, 55 Console unit tests and 40 registered-review
  tests passed. TypeScript checked. The committed binding preflight passed,
  including negative checks for missing assignment support or shared storage. The
  synthetic registration test is not a real durable chat host.
- The two codebases exchanged v2 authorization messages locally with a simulated
  approval repository for both review modes. A legacy field and a changed
  specialist were rejected. No real grants, model calls or application traffic.
- ProdUS separately reported 36 focused checks and its Studio browser test.
  The complete partner suite, a clean versioned reactor build and real
  end-to-end staging runs are still required.

**Console and Engage follow-up (local, not a rollout).** The new optional
`private-specialist-chat` profile binds a customer, a consumer, a verified
release and one exact HTTPS site. It is not enabled by default. The operator
sets the four pins described in the integration guide. Console opens the
authenticated private site. It does not forward an administrator session or
make an anonymous chat eligible for external work. A manager-only or internal
specialist turn uses an explicit, separately signed empty approval set.
External consent authorizes eligibility, not an immediate start. Opening
the review is not consent; approving is not sending. Chat progress, follow-up
and cancellation refer to the parent work and use the current revision.

- The earlier partner pin above covers direct starts only. The additional
  Engage changes are in the partner's separate worktree; pin and rerun them
  from the reviewed commits before deployment. The paired synthetic messages
  from its EngageRuntimeTest passed Runtime assertion and task preparation on
  both paths. Mutated release, idempotency key, query or approvals were rejected.
- 112 workspace backend checks, 50 focused Console checks, 33 Engage navigation
  scenarios (including the signed-in link with no unexpected writes), the private
  adapter regression, widget/Console type checks, 40 registered-review
  checks and synthetic binding preflight passed. The built installer,
  generic pack and widget ran in Chromium at 1280 and 390 px against a
  simulated adapter, including same-key retry, input, cancellation and withholding
  a result without manager review. No live owner consent or model inference.
- The local package-cache prune completed. Free disk was about 1.9 GiB
  afterwards. Check physical disk space again before any full clean builds.
  The 8 GB staging host had 1,098,072 KiB available and no swap. Its nested
  worker had 1,536,604 KiB available, **not additive** to host capacity.
  The only running Brains were Support (including the indexer) and Build
  with AI. Both are dependencies of the active staging API service pair.
  No idle Brain was stopped, and no live configuration, credentials or
  traffic changed.

**Original staging sequence (superseded by section 12 for the existing demo):**

1. Verify build space and rebuild the candidate Framework, Platform, Console,
   generic experience pack, widget, Runtime and paired ProdUS with matching pins.
   Rerun the paired qualification script, including its new EngageExchange.
   The focused JVM checks used incremental compilation, not clean images.
2. Allocate an isolated non-production route for the staging receiver, its own DB,
   worker, browser, and Brain. At preflight staging had about 1.1 GiB available.
   The companion's host minimum is 2,024,288 KiB for the receiver alone or
   2,859,872 KiB for the full owner path **before** the database, authentication,
   transport, runtime and peak headroom. Do not reuse the production-bound demo.
3. Use an isolated owner and DB. Register and pin the verified release,
   staging-only identity, private adapter, origin, assignment revision and
   specialist binding. Run the direct owner workflow separately from chat.
   Test an internal request with no remote job, then review a fixed ordered
   SOURCE selection with the owner and send through Engage. Check one work ID,
   exact grant, MCP start, inputs, completion, signed receipts and manager
   review. Exercise negative and replay cases without real customer data.
   The current staging units provide SOURCE only, not EVIDENCE.
4. Run phase 4, record actual release pins, timings and job/receipt counts,
   including an independent worker and an internal-only control. Test the old
   pair's drain and rollback in isolation. Require joint readiness before any
   publication or traffic change. No shared environments were changed here.

## 12. Existing ProdUS deployment: production-hosted demo fallback

The owner selected the existing ProdUS deployment if staging was full. Do not
create a second Brain. The staging physical host still had about 1.1 GiB
available and no idle Brain. The existing demo host also fell below its
reserve. Reuse the existing deployment and registered worker; do not place a
second stack beside the demo. No new host or server resize.

**Read-only live baseline, not activation proof.** Re-read before any change.
ProdUS `dep-example` has one applied target, `rel-example` /
`ver-example`, draft revision 23. The live compiler and Brain use 0.8.75.
The compatible artifact endpoint returned only `dsa-example`, matching
the running image. Retention is necessary but does not prove rollback.
There were 86 registered Runtime images, 64 promoted for production, none
declaring `external-specialists-v2`. No paid review, owner grant, allowance
renewal, drain, assignment, rollout or traffic switch by Platform.

**Local evidence, not live tests.**

- Framework `a7263ada` built locally. Runtime/Platform paired check at
  `b4a449259` used ProdUS `eb75c59` and `PRODUS_ASSESS=true`.
  The mixed fixture used the five-task contract. Adding an explicit
  conversation-only internal adviser grants no actions to that adviser or
  the manager, keeps the external specialist unchanged and preserves the
  compiled tasks. The chat and workflow repositories share one temporary
  file database. A fixture without this store cannot report assignment ready.
- The real codecs accepted signed internal and external messages. Mutations
  of the release, key, question and approvals were rejected. The simulated
  receiver verifies admission and a closed chat cannot claim a fresh job.
  This is not an end-to-end model response, hosted worker or live grant.
- Narrow local source branches: `codex/produs-01088-api-candidate`
  (`dc24c7c93`, base `798eaf27a`) and
  `codex/produs-01088-console-candidate` (`9e155486a`, base `a509fab73`).
  The latter built with the Engage preview and passed 97 focused tests.
  The API subset passed its targeted tests; its older publication fixtures
  are not a substitute for comparing the live five-task configuration.
  Do not publish the shared development history or any private handoff.

**Production gates.**

1. Use the approved shared Framework release route. Verify Maven distribution
   and a digest-pinned Runtime before changing the shared compiler. This
   changes the default for future releases; do not redeploy unrelated Brains.
   Never substitute the snapshot or relax manifest or promotion checks.
2. Rehearse both directions with matching API, Console, Runtime, receiver,
   workers, origin and issuer. The previous six worker-phase pins are not
   task approvals. Remove them from the new draft only; never convert them
   into new task pins. Retire obsolete SOURCE registrations from the
   candidate configuration, retain recoverable originals, and verify the
   five task definitions, hash and task-client identity before applying.
3. Gate starts on both sides. Verify the exact old workflow hash, release,
   signed drain and zero pending jobs and deliveries. Legacy worker recognition
   is for retirement only; it is not authorization to start or resume. Keep
   usage and historical receipts. Do not restart an old drained writer.
4. Require a verified published replacement and an active Console assignment.
   No locally fabricated installation ID, assignment revision or customer
   session. Recheck current authorization and remaining funds before any call.
   With ProdUS, test one internal conversation (zero remote starts) and one
   explicitly owner-approved, read-only external review. Check delivery,
   manager response, safe reopen and receipts on desktop and mobile.
   Keep starts closed on uncertainty. Recheck other Brains and placement.

## 13. Shared release qualification (25 December 2026 UTC)

Release path selected by the owner: normal public Framework, scoped Platform
images, one existing ProdUS deployment. No per-Brain compiler or duplicate Brain.

- [Framework CI](https://github.com/Loom-AI-Labs/ai-fabric-framework/actions/runs/51858217911)
  and [signed deployment](https://github.com/Loom-AI-Labs/ai-fabric-framework/actions/runs/51860321742)
  passed at `d15d615a`. Local release reactor: 2,869 passed, 7 skipped.
  [0.8.82 is on Central](https://repo.maven.apache.org/maven2/io/github/loom-ai-labs/ai-fabric-bom/0.8.82/).
  Downloaded the BOM and six JARs from Central, matched published checksums
  and verified that detached signatures exist; not a local PGP trust check.
- [API build](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51861469043):
  `730c37a68`, `sha256:ea078a3c7788ae0f118b5f7d434528411dcb8a1d1c0d634f843e1d2e156b8d26`. Supersedes `19e8b0bc6`.
- [Console build](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51858298236):
  `9e155486a`, `sha256:77d6a059b00275a6e38cb074314e4c745d2c6125363b13b1514cf3da5f16d244`.
- Verified both candidate image IDs, source labels and amd64 architecture
  alongside the retained API `798eaf27a` and Console `a509fab73` on the XL.
  The original worker also retains the image for `dsa-example`. These are
  availability checks, not a rollback rehearsal or proof of activation.
- The API branch lacked the conversation-team fixture. Restoring the exact
  prior Runtime fixture exposed a Spring startup failure: a private per-member
  constructor was added alongside the application constructor. Explicitly
  selecting the latter restored ordinary Brain startup. All 118 focused
  Runtime checks and 96 additional background and recovery checks passed
  locally. [Runtime qualification](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51861751340)
  ran the real PostgreSQL migration and conversation-team test; missing or
  skipped suites block publication.
- Paired offline with ProdUS `3c29980` using the five-task qualification
  fixture. Restored the approved task-specific next actions, explanation
  bounds and exact task receipt hashes omitted from the older API branch.
  Both worker modes, resume, signed Engage messages and denials for changed
  release, key, query, approval, legacy and cross-specialist calls passed.
  This does not authorize a real repository review.
- Read-only draft rehearsal, revision 23: preserve all five tasks, approval
  boundaries and all four MCP commands unchanged. The new compiler reproduced
  the approved task hash. Move only the worker configuration onto
  `repository-review` at binding revision 2. The manager delegates to that
  specialist or the conversation-only `adviser`; neither local profile has
  action authority. Retire the six worker-phase entries, not the task client.
- No Engage installation was registered at baseline. Do not repurpose the
  existing unrelated consumer. Bind a dedicated consumer to the verified
  release, pin the owner and exact HTTPS origin, then use the actual public
  installation ID and assignment revision for the paired readback.
- The old direct configuration has a 900-second goal. The conversation
  policy permits at most 300 seconds, including waiting for external work.
  A child cannot outlive its parent, owner authorization or signed request.
  Keep the two steps metered; do not auto-retry on timeout.
- XL preflight: preserved root-only forward/reverse images and link settings
  plus the pre-change authoring draft in
  `/var/backups/loomai-01088-798eaf27a-20261225`. Kept the task client and
  six neighboring services unchanged in the dry run. Old review catalogues
  remain in protected storage for rollback only. Recheck all pins,
  approvals and pending operations at switch time.

### 13.1 Outgoing authority and control-plane switch

- Only ProdUS new starts were held. The receiver drained the old release
  once, confirmed zero pending, and the worker ledger agreed. No old job,
  data or account was replayed. The first apply was rejected before
  creating a release: the old snapshot contained a single event and delivery
  key pair; specialist profiles now pin sets of revisions.
- [Drain-only API fix](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51864347511)
  at `24dce260f`, `sha256:97d493e0f76b8d9d41fc01e720a1d2acf99a49424028543b20d6728dc00b7a99`, supersedes the initial API above.
  The persisted retiring release may reconstitute the two original key
  revisions **only** for a two-minute overview read. Both current secrets
  must have the same deployment, destination, ownership and frozen
  fingerprint. A changed revision or owner blocks retirement. No old
  profile compilation, credential publication or mixed-protocol start.
  The overview must still match the old workflow, exact release, draining
  flag and zero pending work. 86 focused tests passed.
- The original apply operation key was reused only after confirming no
  replacement existed. Version `ver-example` and artifact `dsa-example`
  created `rel-example` on the existing worker. This is not proof of
  application-level acceptance. Keep owner starts gated until private
  routing, workload readiness and the installation readback agree.
- The pre-change compiler cannot be mixed with the specialist protocol.
  A rollback means holding both new-start paths, settling outstanding calls,
  draining the active release with its matching receiver and checking the
  original API, Console, link, catalogue and receiver set. Re-apply the
  retained version and compatible image as a verified release with its own
  matching pins. Never restart a drained writer, downgrade the database,
  reuse approval handles, or reset usage. Do not blindly swap an old API
  underneath an active new-format release.

### 13.2 Initial deployed pair (superseded by 13.3)

- The existing ProdUS deployment reached `APPLIED_VERIFIED / PASSED`.
  Preflight: 25 passed, 8 skipped. Post-apply: 30 passed, 7 skipped.
  Skipped infrastructure checks are not provider, document or vector test
  results. Runtime and connector action inventories, workflow team, private
  task client and the five managed tasks passed. The separate connector
  has no local REST routes here; the four MCP commands run through the
  existing managed connection.
- The running worker's signed bundle matched
  `sha256:311ee335c0f0aa04913f9d14eab20976e090b1cdba3dc4bb79f1cb154c52b594`.
  Verified exactly the manager, adviser and repository-review profiles.
  Manager and adviser have no local tools. Manager profile scopes are
  `specialist:workflow-manager@1`, `specialist:workflow-adviser@1` and
  `specialist:workflow-repository-review@1`. Assignment profiles use the
  bare identifiers. This does not grant worker start authority to the UI.
  The task pin remains
  `sha256:43999076f975d0487522cdb58b715bddf7a05d14dc1db2ff4e7975d8ae4d36f4`.
- Created a dedicated release-bound consumer. The earlier consumer is
  unrelated to ProdUS and was not modified. The exact HTTPS site, consumer,
  release and customer match the protected operator settings. All ten
  Engage checks passed; activation and subsequent ACTIVE readback
  agreed on the assignment revision. No private grant in the browser.
- The Console asset served over HTTPS matched the reviewed image, including
  specialist execution selection, delegated-manager view and private host
  profile. The live control and web templates match the checked-in copies.
  Placement passed for all three required releases and 30 registry records.

### 13.3 Manager admission correction, 26 December 2026 UTC

- The first owner chat was admitted, then failed with
  `WORKFLOW_POLICY_EXCEEDED` before a model call or worker grant.
  The compiler emitted a zero write allowance on the parent while the
  team could spend up to three writes on worker start and steering.
  The engine checks the whole team before choosing either specialist.
- [Compiler correction](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51866984878)
  `5155257e0` aligns the parent accounting limit with the team. It does not
  enable local manager writes: write policy remains disabled and both
  manager and adviser retain empty tool lists. Restoring only the old limit
  reproduced the prior workflow hash. All five managed tasks and the four
  approved worker commands are unchanged.
- With starts blocked, the previous receiver drained `rel-example` with
  zero pending work. `rel-example` / `ver-example` passed preflight
  and post-apply on the same deployment and artifact. Current workflow:
  `sha256:eaa746202afa1f7a0915b048d798e14639fddb23537803f0bda5db824bcdf97b`.
  The existing consumer was rebound at revision 2 with the site disabled.
  After changing only the private adapter release and checking all three
  links, activation returned the new assignment. The allowed site received
  the private bootstrap address, not a Runtime address (200); an
  unregistered origin was refused (403).

### 13.4 Owner requests and remaining launch correction

26 December, existing ProdUS demo on the production worker, not a staging
copy. The receiver and both workers reported the same release, revision 2
and matching site assignment before the owner session opened.

| Owner request | Live outcome | Runtime observation |
| --- | --- | --- |
| Internal adviser | Manager-reviewed answer and repeat read passed; no repository grant or job. | 16.45 s, three provider attempts. |
| Owner-approved SOURCE review | Stopped before the external job. Do not report a successful review. | 7.81 s, one provider attempt, one assignment, no pending worker command. |

These are parent execution times, not page-load times. The provider ledger
moved from 553 to 557 attempts with none outstanding. The receiver confirmed
the signed approval, but recorded no command, worker job, output or charge
for repository work. Keep the uncertain grant fenced. Never replay it.

The published profile contains four MCP commands and the proposal action.
The actual runtime environment contained only `worker_record_proposal`.
The launch plan had read the external profile's intentionally empty manual
action lists. The effective-capability check requires the deployment to
allow every action requested by the specialist. The generic stop code did
not itself identify the failing line.

Local API candidate `1f672bae0` (not deployed) adds just the verified
compiled worker pins to the deployment ceiling. No manager, chat, grant or
framework permission change. A new end-to-end plan regression first
reproduced the proposal-only result, then passed with exactly the four
pins and proposal, no unrelated action and a tool-free manager. 79 focused
Platform tests passed. The paired offline checks passed for signed internal
and external messages, including rejection of changed release, key, query
and grants. They are not a live worker review.

For the next joint window: preserve all usage and confirm no unresolved
work, verify the newly rendered launch plan against the signed pins,
reapply through the existing release process, match the receiver, worker
and site revisions, and recheck the running action ceiling before asking
for a fresh owner-approved send. Do not relax the authority checks or
substitute an unverified environment override.

## References

- [Specialist and private Engage contract](../../../../../../../../infra/qualification/external-worker/CAPABILITIES.md)
- [Worker admission](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/worker/WorkerRuntime.java)
- [Current steering, wait and completion decisions](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/worker/WorkerSession.java)
- [Current event ordering and decision correlation](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/worker/WorkerEvents.java)
- [Platform workflow compiler](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/specialist/WorkflowAssistanceCompiler.java)
- [010.82 durable worker orchestration](010_82_PRODUS_MCP_PROGRESS_AND_DURABLE_EXTERNAL_WORKER_ORCHESTRATION_CHANGE_PLAN.md)
- [010.86 manager and specialist continuity](010_86_MANAGER_LED_SPECIALIST_CONTINUITY_PROGRESSIVE_DISCOVERY_AND_WORKING_MEMORY_PLAN.md)
- [010.87 unified authorization](010_87_UNIFIED_WORKFLOW_AUTHORIZATION_AND_BUILD_WITH_AI_EXECUTION_PLAN.md)
