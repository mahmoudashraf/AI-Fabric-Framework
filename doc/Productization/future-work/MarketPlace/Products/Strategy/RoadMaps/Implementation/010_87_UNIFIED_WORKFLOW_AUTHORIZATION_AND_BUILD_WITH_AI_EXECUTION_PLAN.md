# 010.87 | Unified workflow authorization and Build with AI

**Status: implemented and active on regular staging only.** [Qualification, results and rollback](010_87_STAGING_AUTHORIZATION_QUALIFICATION.md). Matched and browser edits passed. The larger-edit latency target was missed and retries increased the Autonomous mean. Production and immutable publication are held for separate review.

## 1. Decision in one page

Use **one execution engine with two trusted sources of authorization**. Let the runtime do local work locally. Check changing permissions where the work can spend money, disclose information, change state or deliver a result. Keep the service that owns a resource responsible for authorizing the actual operation.

For example, when a user asks "Change the tone to Warm and keep answers Brief":

1. The Platform authenticates the customer, checks the chosen editable draft, and authorizes that request. The runtime verifies the signed identity and published Brain definition.
2. The runtime uses its deployed team, action catalogue and current conversation. Looking up the Responses specialist or assembling already authorized metadata does not, by itself, require another login or a new credential.
3. An LLM request is **not** just local reasoning. Before sending any context to a provider, check the current authority and provider allowance. This applies to the manager, specialist, corrections and final narration.
4. The specialist reads the target draft through a scoped Platform action. The Platform checks that specific resource. If Brief is already set, only tone needs changing. The save remains a separate authorized action with its own operation ID, validation and durable receipt.
5. The manager checks the actual saved result. Check current authority again before committing or releasing the response. A revoked user cannot obtain a new result using a cached decision. If the save committed before revocation, preserve its receipt; do not save again.

The same runtime flow can handle an application task such as looking up an order. The application backend delegates a bounded identity, and its business API authorizes the order lookup. It does not need a LoomAI Console account or a Platform authorization endpoint.

**What "same execution model" means:** the same framework runner, local checkpoints, protection points, runtime lifecycle, budget controls, governed dispatch, recovery rules and result gate. Not identical credentials, permissions, tools or a mandatory dependency on LoomAI. A standalone application must still work with no Console connectivity.

| Decision requested | Recommendation |
| --- | --- |
| Framework scope | Add typed reasons to the existing workflow authority callbacks. No extra orchestrator, scheduler or LLM call. |
| Runtime scope | Select an authority adapter once at trusted admission, restore it at each verified segment, and share one guard implementation. Keep the two ingress contracts separate. |
| Build with AI | Opt in to renewable authority only after equivalence tests. Keep fresh checks at protected boundaries and all existing receiver checks. Preserve the old path as the immediate rollback. |
| Platform scope | Separate the stateful renewal lifecycle from validation. Reuse verified work within a single authorization decision, never across independent operations. Optimize actual repeated queries after tracing them. |
| Cache | No user-permission TTL, Redis, Caffeine dependency, replicated permissions database or long-lived bearer tokens. Cache only immutable public definitions by release and request-local intermediate data. |
| Rollout | First deliver tracing and equivalent behavior. Then prove optimizations on isolated hosts and staging. Production activation and any publication of immutable artifacts require a separate release decision. |

**Non-goals:** no new account type, customer-facing permission editor, additional database, transfer of Brain data, new public endpoint, change to prompts, selection policy, model, pricing, confirmation policy or product grants. No redesign of ordinary chat, external workers, Support, ProdUS, connectors or on-premises networking. No changes to the existing ability to apply authorized draft edits without per-step approval. Publishing, deployment and unrelated operations remain outside that grant.

## 2. What the code does today

Source review: Platform workspace `9dff8916d`; separate AI Fabric repository, published 0.8.81 source `d6676309`. These are source references, not a claim about current production pins. The Platform branch contains work from multiple sessions. Re-inventory before any implementation or rollout.

Related: [010.85 shared Brain design](010_85_BUILD_WITH_AI_SHARED_BRAIN_CAPABILITIES_AND_MIGRATION_PLAN.md), [010.86 managed teams](010_86_MANAGER_LED_SPECIALIST_CONTINUITY_PROGRESSIVE_DISCOVERY_AND_WORKING_MEMORY_PLAN.md), [010.86 qualification](010_86_MANAGED_TEAM_QUALIFICATION.md).

### The important distinction

"Regular Brain" is not a single entry point. The closest comparison for **background** Build with AI is a trusted `APPLICATION_TASK`, not every chat. The framework already shares bounded execution. The difference is how the runtime obtains and refreshes the authority behind that execution.

| Path | Admission and lifetime today | Must preserve |
| --- | --- | --- |
| Application task | Trusted backend-mediated end user; signed owner, tenant, customer, deployment, issuer, audience, scopes and expiry. Runtime restores an application identity for the remaining delegated lifetime. | No Platform authoring authority, no privilege extension. Connector writes require their own receiver, scopes and invocation proof. |
| Build with AI Autonomous | Platform authorizes the real actor and resource, stores the encrypted goal authority and delegates a session-specific runtime identity. The worker calls the Platform again on segment acquisition and many guard visits. | Live customer permission, delegation, login, cancellation, version and source checks. Preserve the distinction between the internal assistant tenant and the customer's target workspace. |
| Build with AI Quick edit | Active request, existing authoring identity and manager workflow. It does not acquire a durable background goal for each edit. | No new background worker or renewal on each Quick edit step. Keep deadlines, scope, receipts and response authorization. |
| Business chat / external worker | Different entry points and host guards; either conversational controls or a separate worker lease and journal. | Compatibility tests, not migration. Do not assume application-task grants or inject authoring callbacks. |

**Do not change Build with AI's entry point to APPLICATION_TASK.** The compiler rejects a managed team on that entry point. The runtime rejects authoring scopes and tools on application tasks, and its write path requires a pinned connector receiver. Simply changing the flag, disabling the Platform client, or making an authoring root look like an application root would either fail or remove protections. Move the difference into trusted adapters, not into a shared role or bypass.

### Evidence and constraints

| Layer and source | Observed behavior | Implication |
| --- | --- | --- |
| Framework `WorkflowExecution.openModelScope`, `WorkflowAllowance.Admission`, `BoundedWorkflowRunner.run` | Two allowance paths exist: inherited model scope and runner-created allowance. READ accounting and correction bookkeeping already have a local checkpoint route. MODEL and WRITE require authority. | Instrument both. A local READ counter is not permission to retrieve data. Do not introduce double accounting. |
| Framework `BoundedWorkflowStep`, `OrchestrationTurnGuard`, `DefaultGovernedActionInvocationService` | The workflow and orchestration guards can differ. The invoker checks immediately before the handler. Results and actual effects have distinct callbacks. | Verify both guards if distinct. Never treat a checkpoint, after-action observation or planning decision as authorization to dispatch. |
| [Runtime goal host](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/RuntimeDurableGoalHost.java), lines 203-293, 342-369, 467 onward | Both paths check the local lease and control state. Application execution returns after local checks; authoring also calls `platform.renew`. The same orchestration check is reached from action and result hooks. Resume and some directives renew separately. | Remove product selection from the execution loop, not the guards. Renewing during a segment currently validates an identity; it does **not** automatically extend that segment's captured deadline. |
| [Application authority](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/ApplicationTaskAuthority.java) and [dispatcher](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/RuntimeConfiguredWorkflowDispatcher.java) | Scope, publication and caller checks precede work. Delegation, completion, connector proof and receipt reconciliation use different trusted integrations. | Keep product-specific resource and receipt semantics. Do not expose authoring tools to ordinary Brains. |
| [Compiler](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/specialist/WorkflowAssistanceCompiler.java) and [bundle loader](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/WorkflowAssistanceBundle.java) | Managed-team and application-task shapes are mutually constrained. Current signed bundle and action pins are security inputs. | Preserve the separation and old bundle interpretation. Do not introduce a user-editable trust selector. |
| [Platform goal service](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringGoalService.java), lines 77-171, 532-625 | Renewal locks session then goal, validates the resource and binding, may associate a work ID, advance segment, acknowledge a pending resume/directive and issue headers. Revocation and erasure update durable state. | This is **not** a cacheable GET or a safe shadow probe. Distinguish lifecycle transitions from repeated checks. |
| [Binding service](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringBrainBindingService.java) and [runtime authority issuer](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/authority/DeploymentRuntimeAuthorityService.java) | Host authentication checks release identity. Header issuance rechecks the pinned binding, current secret revisions and provisioning; reviewed integration headers currently last two minutes. | A matching release ID alone is insufficient. No fast path may silently drop issuer-side validation, assume a two-minute permission cache or extend login validity. |
| [Tool authentication](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringToolAuthentication.java) and [draft operations](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringDraftOperations.java) | The fixed-host renewal check is different from action authentication. Tool calls check identity, scope, assignment, session, resource and the operation. Status-only and recovery paths differ. | Preserve both layers. A valid host credential alone cannot edit a draft, authorize a customer or resolve a write. |

### Why prioritize this

The 010.86 matched staging sample (three per case) reduced total workflow calls from 54 to 39 but slowed Autonomous: 34.575 to 40.087 seconds for Warm / Brief and 37.320 to 49.292 seconds for four presets. In one production browser window a 120.143-second Autonomous edit had seven provider calls, 39 renewal records totaling 78.461 seconds, and 478 ms from final response to visible review. The production sample saw a median 12 SQL statements per renewal.

These were time-window counters, not a span per turn. They neither prove 39 redundant checks nor promise 78 seconds of savings. A renewal can combine expensive work with legitimate enforcement. Measure before reducing calls. The earlier 8-12 renewal estimate is not an acceptance criterion.

## 3. Target architecture

~~~text
Trusted caller -> existing authenticated entry point -> verified binding
                                                        |
                                      choose host authority adapter once
                                 +----------------------+-------------------+
                                 |                                          |
                        bounded application grant                 Platform authoring grant
                        signed expiry + owner                     scoped goal + live owner
                                 |                                          |
                                 +----------------------+-------------------+
                                                        |
                                ONE runtime execution scope per turn/segment
                                owner, release, scopes, limits, lease, epoch
                                                        |
                                   AI Fabric workflow + typed boundaries
                                      /              |                \
                           local checkpoint    provider admission    action dispatch
                           no new grant        authority + budget   authority + policy
                                                                       |
                                                          resource owner checks now
                                                                       |
                                       record actual outcome -> manager review
                                        -> authorized commit -> authorized delivery
~~~

### Three strategies, not three execution engines

| Strategy | What supplies the decision | Where allowed |
| --- | --- | --- |
| **Delegated** | Locally verify a bounded signed grant, current host lease, approved scopes, control state and expiry. No extension without a new trusted delegation. | Existing application tasks only where their issuer contract permits this. Business resource servers still authorize their operations. |
| **Renewable** | Same local checks plus current issuer validation at every protected boundary. Establish or renew segment authority on entry, resume or expiry as allowed. No reusable positive permission decision. | Planned Build with AI adapter. No request may select this mode or use it to evade a stricter deployment policy. |
| **Continuous** | Preserve today's full checks wherever the legacy host would request them, plus existing receiver checks. | Compatibility baseline for authoring and fallback before admitting new work if the optimization is disabled. Never a fallback from a failed authorization to weaker execution. |

These names describe **trusted host strategies**, not a new setting for customer prompts, specialists or JSON. Keep the framework neutral: it names *what is about to happen*; the host determines *how to authorize it*. Missing optional support uses the old guard for an old release. Missing or inconsistent **required** authority, adapter, identity, binding or capability denies admission; never guess the less restrictive strategy.

### What is kept in memory

- **Release lifetime:** the already validated specialist registry, public tool schemas, static profile references and compiled rules. Use deployment + release + bundle fingerprint; invalidate on reload, retirement or rotation. Never reuse a user-filtered view for another user.
- **Turn/segment lifetime:** an immutable execution context derived from existing verified identity and checkpoint references. Bind caller/issuer/audience, tenant, customer, acting subject and delegation, resource/draft, conversation/session/turn/goal/work ID, task, release and definition, preview flag, source pins, control epoch, revision, cancellation epoch, segment and lease. Keep the real customer identity and raw resource details at their current trust boundary; references and fingerprints are sufficient at the runtime.
- **One decision:** reuse an already resolved immutable binding or joined validation result inside the same authenticated call, transaction and lock scope. Do not carry a positive decision across model calls, network I/O, writes, hand-offs, waits, retries or different actors. New operations get new checks. An operation identifier provides idempotency, not permission.
- **Never cache as permission:** user role, login validity, delegation, resource ownership, editable paths, document access, write consent, positive budget decisions or a previous successful tool call. Expiry is an upper bound, not a promise that privileges will not change. No credential, token or principal object goes into prompts, traces, conversation memory or a new persistent store.

Local state is disposable. Keep durable goals, checkpoints, receipts and spending in their existing stores. Restore only from verified canonical state. No new service, database, shared in-memory cluster or invalidation bus is required.

## 4. Required framework changes

Target the separately versioned AI Fabric core. The source root below is `ai-infrastructure-module/ai-fabric-core/src/main/java/ai/fabric/`. Names of new types are illustrative, not a committed interface.

### F1. Describe the boundary at the existing checks

Extend `WorkflowExecution.Authority` and the runner's `Actions` bridge with an additive, defaulted, reason-aware verification method. Reuse the existing turn guard and checkpoint contract. A small internal enum, for example `WorkflowBoundary`, is sufficient. Do not accept boundary types from model decisions, request parameters, headers or action payloads.

~~~text
verify(work, reason)       -> legacy full verification unless explicitly supported
verifyCheckpoint(work)     -> existing local check, or full verification if unavailable
verifyBeforeAction(...)    -> live check at actual handler dispatch, never a planning permit
verifyBeforeResultCommit() -> active result/ownership check, not replaced by a receipt
~~~

- Keep old implementations source/binary compatible and the default at least as strict. Preserve the result-aware overload, delegation verification, action metadata/context and output filtering. If the current orchestration guard is not the one verified by the host, invoke the independent guard as today.
- Reuse the reason across framework and host for attribution, not as a bearer permission. Do not add a second authority cache or execution loop. Keep legacy call ordering until a parity test proves a change.
- The framework must not know about LoomAI roles, database tables, URLs, draft IDs, products, Supabase or Platform keys. The same contract must work with an in-process application host and no network authority provider.

### F2. Classify existing call sites and preserve execution semantics

| Call site | Required modification |
| --- | --- |
| `workflow/WorkflowExecution.openModelScope`, `WorkflowAllowance`, `WorkflowModelCallScope` | Label model admission, write admission, read accounting and corrections. Cover inherited and runner-created allowances. One actual provider attempt still has its own financial admission and settlement. No double charging on nested scopes. |
| `workflow/BoundedWorkflowRunner` | Identify start/resume, loop checkpoint, planning failure, returned decisions, delegation, history, action admission, dispatch, reconciliation and completion. Distinguish a pure in-memory computation from persistence, exposure or new authority. Preserve coverage checks, lease verification, versioned checkpoint writes, limits and bounded renewal of exhausted segments. |
| `pipeline/steps/BoundedWorkflowStep` | Forward the typed reason to the same verified host guard. Keep assignment, visibility, effective READ/WRITE mode, scope and preview restrictions. Preserve the live handler check when dispatch preparation used a checkpoint. |
| `control/OrchestrationTurnGuard`, `RAGOrchestrator`, `ConversationalAutonomyStep` | Keep existing guards for ordinary chat and legacy hosts. If adding default overloads, prove they preserve all wrappers, including budget, handover, retirement and result-aware denial. No global change from live to local. |
| `DefaultGovernedActionInvocationService`, provider integration, completion and recovery | Trace and test every actual provider dispatch, governed handler, receipt lookup and protected result. Do not remove final checks. Keep observations of actual outcomes separate from authorization. |

### F3. Enforce a conservative decision table

All rows retain local owner, deadline, lease, epoch and applicable budget/usage controls. "Live" means a current authoritative decision, not necessarily a second HTTP request. For Build with AI the Platform remains authoritative for changing customer rights. For delegated tasks preserve the issuer's existing signed grant and receiver checks.

| Boundary | Proposed Build with AI behavior | What must not happen |
| --- | --- | --- |
| Start / durable claim / next segment / resume / directive | Establish or re-establish authority through the trusted host. Revalidate original actor, session, task, goal, target, revision, expiry, source versions, release, work ID and pending control. | Reuse a previous segment's state, grant more time, or clear a command on an ordinary read. |
| Pure bookkeeping | Local checkpoint for counters, formatting already allowed metadata, in-memory routing, and processing an already authorized observation without exposing it. | No fresh protected read, new delegation grant, dispatch, provider call, outward projection or durable business effect based only on this check. |
| Delegation, hand-back, history and action descriptions | Local eligibility and pinned profile checks. Before a protected history/source read, exposing facts to a different role, persisting changed authority or sending context, validate that boundary. Keep the old guard if a combined path cannot be separated. | No inherited permissions from continuity, previous instructions or a different specialist. |
| Model, tool-selection LLM, repair, streaming start and manager narration | Verify live before each actual outbound attempt and preserve per-provider budget controls. Recheck after waits or retries. Keep existing stream controls. | A model call is not local computation. Never send protected facts or incur another charge based on a stale decision. |
| READ / candidate validation / selected documents | Verify action, published assignment and data access at the receiving service for the exact request. Keep pre-dispatch checks; initially retain current renewal too. | Treating READ accounting as access, silently widening source selection or serving cached private content after revocation. |
| WRITE / undo / confirmation | Preserve write admission and the immediate pre-dispatch guard. Reauthorize inside the owner's transaction against current target, paths and permission. Enforce exact confirmation policy, preview restrictions, idempotency and effect receipt. | Never skip, defer until after writing, or replace with a prior check, even after successful validation. |
| Status, coverage, uncertain write and recovery | Keep active-work checks and bounded historical status semantics distinct. Reauthorize recovery separately; use existing receipt lookup and resolution under locks. | A missing receipt is not proof of failure. Never issue a second mutation to see what happens. |
| Completion / commit / delivery | Authorize protected result commit, approved projection and customer delivery. Check recipient ownership on retrieval. Manager reviews actual receipts across segments. | A successful write does not authorize disclosure, imply publication or count as manager review. |
| Cancel / revoke / erase / handover / retirement | Process the authenticated control immediately, invalidate local work and enforce canonical state before further protected work. Preserve evidence of effects that already happened. | Do not require the old work to be renewable to stop it. A paused or erased task may not silently resume. |

A previously live check can become local **only** when the work between that check and the next fresh guard cannot read additional protected data, spend, disclose, mutate customer state, publish a result or durably expand authority. If that cannot be demonstrated, leave the full check in place. Do not replace every non-action decision with a checkpoint.

## 5. Required runtime changes

Runtime package: `ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/`.

### R1. Move identity-specific work out of the loop

1. Keep `ChatRuntimeController`, existing authenticated inputs, dispatcher validation and the signed release as the admission boundary. Select the adapter from the validated host and entry point, never from model output or a new request flag. Reject mixed inputs. Do not use `root.application() == null` as the sole authority discriminator.
2. Extract the two branches of `workflow/RuntimeDurableGoalHost.executeSegment` into a small host contract such as `openSegment`, `verifyBoundary`, `verifyControl` and `close`. Reuse `ApplicationTaskAuthority` for application grants. Move Platform renewal, response verification, pinned sources and authoritative controls into an authoring adapter backed by `AuthoringPlatformClient`. Do not introduce a generic HTTP transport in core.
3. Both adapters return the same immutable in-process execution scope. The common guard checks the active invocation, worker claim, session owner, conversation control epoch, segment lease, request revision, cancellation epoch, pause/cancel state and minimum deadline. Use the earliest of the valid grant, login/session bound, worker claim, conversation lease, task and segment deadlines applicable to this path. Check the clock again after waits. A new assertion is not permission to extend the current segment.
4. Preserve the current protected root format. Reconstruct the adapter from the verified release and original binding after restart. Reject mismatches; an incomplete authoring record must never restore as an application grant. Dispose of in-memory references in a finally block. No raw bearer credentials in durable state.
5. On expiry stop before the next protected effect. Use the existing safe checkpoint and bounded re-admission path where permitted. If the original session expired or was revoked, require real reauthentication or stop. A failed renewal is never a reason to continue locally, auto-switch policy, reset deadlines, create a new goal or replay a write.

### R2. Reuse one guard without removing specialized checks

- `RuntimeConfiguredWorkflowDispatcher`: translate framework reasons to the host guard. Keep task/profile, assignment, work references, manager-only delegation, source filters, permissions and preview checks. Preserve `AuthoringCompletionContract` and existing coverage reads. No manager tools added.
- `RuntimeBudgetTurnScopes`: preserve checkpoint and live delegation, provider reservations, cancellation, ledger settlement and the result-aware interruption path. Cover retries and nested scopes. Keep action authorization separate from provider accounting. No spending before authorization; settle all admitted attempts even when the result is suppressed.
- `RuntimeDurableGoalHost.control`: share the adapter for resume and directive verification, keeping authenticated ownership, ordering, replay hashes, cancellation epochs and atomic state transitions. A failed result guard cannot erase an executed receipt; return an appropriate interrupted status without leaking data.
- `WorkflowAssistanceBundle`, `WorkflowAssistanceStatus` and readiness: prove the selected adapter, release, public capability version and required dependencies match. No identity values or secrets in status. Keep ordinary conversation, external worker, embedded connector and standalone lookup/dispatch behavior intact.
- Do not replace `WorkflowInvocationProof` or the registered receiver checks for application writes. Do not make the authoring adapter impersonate a business connector. They are different resource owners behind the same governed call sites.

## 6. Required Platform changes

Platform paths below are relative to `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/`.

### P1. Separate state changes from live validation

**First slice:** retain the existing private `POST /api/internal/configuration-authoring/{sessionId}/{turnId}/authority` and its response format. Keep the legacy route guarded throughout. No new public API. Move the following logic into explicit internal operations so it can be measured and tested separately:

| Operation | Owner and invariant |
| --- | --- |
| Authenticate caller | `assistant/AuthoringToolController` + `AuthoringToolAuthentication`: verify fixed service credential, approved receiver, exact request and release. Renewal authenticates the host independently of an expired user assertion. Never accept a customer-provided alternative URL. |
| Resolve current authority | `AuthoringGoalService`, `AuthoringGoalLoginAuthority`, `AuthoringResourceService`: lock session then goal, check actor, active account, role, login session or identity link and expiry, current owner/delegation, target, task, allowed paths, editability, draft lifecycle and exact selected sources. An original grant is an upper bound, not authorization to adopt newly available permissions. |
| Bind or advance work | Only the authorized acquisition/control transition may bind a work ID, advance the segment or consume a matching pending control. Keep work identity, revision, epoch, segment progression, lease and idempotency rules. Never acknowledge a directive on a check-only request. |
| Verify the release and issue identity | `AuthoringBrainBindingService` + `deployment/authority/DeploymentRuntimeAuthorityService`: preserve exact deployment, release, published version, bundle, task, effective profile, scopes, current secret revisions, provisioning, issuer/audience and subject checks. Preserve the existing verified header format and runtime comparison. |
| Authorize actual tools | `AuthoringDraftOperations.authorized`, `AuthoringTeam`, `AuthoringResourceService`: keep the independent caller/assignment, resource, source, lifecycle and field checks on the real operation, including post-lock rechecks. Use the existing auditable mutation and undo transactions. |

A renewal may currently do more than one of these jobs. Do not put the existing method behind a TTL or invoke it twice to compare paths. Compare decisions against the **same** already authenticated inputs without a second header issuance or state transition.

### P2. Reduce duplicate work safely

1. Measure counts per reason and database query family first. Authentication, pinned binding lookup and issuance appear to revisit release authority, but existing batching and the ORM may already remove some cost. Do not assume every lookup is a separate query.
2. Within one transaction, use a typed, request-local verified release snapshot or a bounded projection for shared inputs. Keep the fixed-host check before acting on goal data. Recheck anything that can change between authentication and issuance unless protected by the same authoritative lock or version check. Preserve all provisioning and credential validation at issuance. Never reuse an authorization decision from a preceding HTTP request.
3. Retain the existing session/goal/draft lock order, atomic save/receipt behavior and short transactions. No network calls to a model or business API while holding a database lock. A normal authorized AI edit can still overwrite a requested manual value; no new manual review or edit lock.
4. **Conditional later slice:** only if tracing proves significant cost remains, consider a versioned, authenticated check-only operation within the private authority protocol. It must be independently bound to exact work, revision, release, segment, source set and caller, reject pending controls and expiry, enforce every current validation including provisioning and secret revision, and never issue a new grant or advance state. Keep the existing signed identity valid and checked; a plain "OK" cannot replace proof required by the runtime. If equivalent proof, fencing and replay protection cannot be demonstrated, retain full renewal. This is a separate review, not a prerequisite.
5. Do **not** merge pre-dispatch and receiver authorization by default. A future optimization needs evidence that the receiver checks the same actor, inputs, authority, release and operation at the actual effect, that no protected data is sent prematurely and that there is no authorization gap between checks. This plan keeps both.

### P3. Product integration and operations

- Leave the Console UI, assignment editor, Quick edit and Autonomous controls, task names, saved settings, signed definition and action list unchanged. Reuse status reporting for safe readiness diagnostics. Do not require users to understand leases or choose a security tier.
- Expose an operator-only capability for the reviewed runtime/Platform pair. Default legacy authoring to continuous. Enable renewable only for a specific verified assistant deployment and compatible version, not all Brains. Prefer an existing operator-controlled release gate; no customer-writable security field. If a new capability must be pinned, add a backward-compatible compiler/manifest check and publish a new signed release rather than editing one in place.
- No change to the Platform's role as owner of customer resources, controls and authorized result delivery. No new Platform-side planner. Keep budgets, retention, audit/erasure, consent, credential references and document scopes unchanged. No copying production data or credentials to staging.
- Self-hosted: test a trusted application backend with no reachable LoomAI Console. Test configured authoring with its existing approved private Platform receiver. No new external dependency, customer key distribution or additional container. Old bundles and installations must still start under their original policy.

## 7. Failure and recovery contracts

| Event | Required outcome |
| --- | --- |
| Logout, disabled user, role change, staff grant revoked, target ownership change | Deny the next protected operation using current authority even if a local scope is unexpired. Preserve existing session-versus-identity-link semantics; do not claim instant provider-side logout detection. No further disclosure to the revoked party. |
| Cancel, pause, handover or erasure while the model is running | Process control independently. Settle any admitted cost. Discard unauthorized output and block subsequent effects, even if the model returns a valid action. Never reconstruct erased content. |
| Source withdrawn, changed document, new directive or assignment | Re-evaluate pinned source versions and revision. Discard incompatible working memory. Do not read replacement sources, infer new consent or silently broaden the assignment. |
| New release, retired target, rotated signing or service credential | Reject incompatible binding or pause for a fresh authorized start. No mixing previous scopes with the new release. |
| Platform unavailable, timeout, missing guard, replayed or mismatched response | No cached permit for a protected boundary. Stop or pause under existing error semantics; keep private reasons out of user messages. Application-only workloads must not acquire a Platform dependency. |
| Write committed, reply lost or permission changed | Persist actual effect evidence even when the worker loses its lease. Reconcile by original operation ID under authorized lookup. An uncertain effect stays unresolved until proved; no blind retry. No success claim without manager review. |
| Duplicate controls, worker restart, interrupted review or stale completion | Canonical state wins. Keep work ID, pending commands, checkpoint and accounting; reacquire authority on the new segment. A stale worker cannot publish a result, issue another effect or refresh another owner's grant. |

The target is no **new** stale-authorization window. An in-flight external request cannot be unsent. Record the order of checks, effect commit and revocation. If a race cannot be resolved safely, keep the current full check and receiver-side enforcement. No background job or refresh token may outlive its authorized limits.

## 8. Build order and deliverables

Implement in small, independently reversible changes after design approval. Deliver evidence for each gate; do not force later steps if measurements disprove the expected benefit.

| Step | Deliverable | Gate before moving on |
| --- | --- | --- |
| 0. Reconcile and measure | Inventory the exact deployed framework, API, runtime, signed team, capability flags, active controls and rollback images. Attribute legacy guard visits by reason and caller. | A repeatable trace explains whether cost is at start, model admission, delegation, tool dispatch, reconciliation, finalization or delivery. Never assume 39 identical operations. |
| 1. Framework compatibility | Implement F1-F3 with unchanged verification by default. Record deterministic event sequences for old and new hosts. | Existing hosts compile and run against the new artifact, identical enforcement while disabled. Legacy guard composition and execution tests pass. |
| 2. Runtime parity | Extract R1-R2. Exercise both adapters against the same runner in strict mode. Add safe comparison counters for decisions that could be local. | No skipped guard, duplicate issuance, double spend, changed control/receipt or network dependency. Replay the candidate on isolated fixtures, not customer side effects. |
| 3. Platform optimization | Implement P1-P2 request-local work sharing and query consolidation; retain the private protocol. Version-gate via P3. | All existing and new denial tests pass. Demonstrate reduced SQL or elapsed time under the same database conditions. Do not change the user permission model. |
| 4. Opt-in local boundaries | Turn on only reviewed pure checkpoints. Measure each optimization separately. | Every removed remote visit has an explanation, retained guard and a negative test. No acceptance based only on total call count or successful UI output. |
| 5. Staging qualification | Install the compatible components under a separate approval. Run the controlled matrix below, including concurrent trials. | Publish a comparison with failures and security results. A slower or indeterminate candidate stays off in production. |
| 6. Production decision | Present exact changes, pins, isolation, remaining gaps, costs and rollback steps. | Separate go/no-go. No automatic adoption on other Brains or fresh installs. |

### Verification matrix

Use synthetic customer resources and controlled clocks. Use simulated providers for deterministic security cases. Do not place orders, execute business writes, publish customer drafts or change production allowances to test authorization.

| Suite | Required assertions |
| --- | --- |
| Framework guard contract | Both allowance paths; missing, same and different guard instances; unsupported reason; invalid proof; nested scopes; metadata-only steps; model/repair admission; action check before handler; failed validation; status reconciliation; review failure; result-aware commit. Prove no protected call can proceed on checkpoint-only authority. |
| Application parity | Application task with trusted identity and valid scoped READ and WRITE, plus read-only and preview variants. Check untrusted caller, expired grant, wrong issuer/audience/tenant, scope mismatch, connector destination, missing proof, revoked capability, required confirmation, wrong operation and unknown result. Zero authoring callbacks. |
| Authoring isolation | Two actors, two customers, identical-looking drafts; switch actor, target, role, session, assignment, action, operation, work ID, release, source, segment, revision or epoch independently. Reject mixed application/authoring credentials, data from another specialist, preview writes, and access through a manager or guide. No private facts or keys in model payloads or logs. |
| Revocation and stale state | Pause a deterministic test before each protected boundary. Revoke session or identity link, change delegated access or ownership, expire grant, rotate credentials, retire release, withdraw source, change draft lifecycle, cancel, erase or hand over. Continue the original attempt. Assert no new chargeable call, protected data release or unauthorized effect after the applicable guard. Test races on two replicas. |
| Recovery and concurrency | Drop response after commit, delay an original write, duplicate/resume requests, exhaust segment between two saves, restart worker, stale completion, timeout after dispatch, pending control on renewal, rollback while idle. Verify a single effect per operation, truthful receipt and exact accounting, no replay. |
| Compatibility | Existing manifest + legacy runtime, old Platform + compatible runtime in strict mode, upgraded Platform + old runtime, enabled pair, incompatible required capability, standalone customer network, local Docker including embedded and standalone connectors. Exercise ordinary chat, external worker and managed task regression suites without activating new privileges. |
| Live product behavior | Reuse the 010.86 12 matched edits, 13 journey checks and two browser checks. Verify exact readback, manager review, undo, authorized manual overwrite and unchanged unrelated fields. Include source selection, off-page API import and rename, mixed API + response edits, topic switch, history recall, model limits, search, team instruction edits, paused goals and read-only users. Restore test drafts and verify no publication. |

Start with framework `BoundedWorkflowRunnerTest`, `BoundedWorkflowStepTest`, `DefaultGovernedActionInvocationServiceTest` and allowance/goal fixtures. Extend runtime `ApplicationTaskAuthorityTest`, `ApplicationTaskIntegrationTest`, `RuntimeDurableGoalHostTest`, `RuntimeBudgetTurnScopesTest`, `RuntimeConfiguredWorkflowResultTest`, `WorkflowAssistanceBundleTest`. Platform: `AuthoringAuthoritySecurityIntegrationTest`, `AuthoringGoalLoginAuthorityTest`, `AuthoringGoalLogoutConfigurationTest`, `AuthoringToolAuthenticationTest`, `AuthoringBrainBindingServiceTest`, `DeploymentRuntimeAuthorityServiceTest`, `AuthoringDraftOperationsIntegrationTest` and `WorkflowAssistanceCompilerTest`. Add real transactional PostgreSQL tests for locking and concurrent revocation, not just mocked repositories.

### Performance and observability

- Use one opaque correlation identifier per test request and separate segment/attempt numbers. Attribute each check by reason, adapter, decision, failure category, elapsed time, database round trips and issuance count. Link provider, tool, receipt, completion, API and browser timings. Avoid high-cardinality metric labels, prompts, private identifiers, raw claims and credentials. Sum nested times only once.
- Compare strict baseline, adapter-only, optimized validation and optimized checkpoints separately. Same environment, release inputs, model, configuration, prompts, budgets, poll cadence and saved-state assertions. Run at least three matched samples per mode and size in each baseline/final group and a separate light-concurrency cohort. Include failures and retries; report raw values and medians, not p95 from three runs. Keep live trials inside approved limits without resetting usage.
- Measure renewals versus **total** authorization traffic. Count SQL, protected reads, provider attempts, repeated lookups, model tokens, cost, initial response, time to receipt, post-save review, end-to-end completion and browser paint. Track cold start separately. Use the provider ledger for multi-segment totals.
- Proposed go/no-go: zero unauthorized actions, data releases, duplicate effects, permission expansions, accounting discrepancies or false success reports. All planned functional checks pass. Target at least 30% less cumulative authorization time and 20% faster median Autonomous completion for both sizes, with no material Quick edit regression (investigate over 5%). Repeat noisy results. No target number of checks takes precedence over security. If protected calls dominate, optimize their cost instead of dropping them.

### 8.1 Optimization sequence: repeated checks, database work and transport

1. Count durable authorization visits by trusted reason. Keep continuous authorization as the control. Only treat pure in-process work as a checkpoint; record both local visits and live renewals. No permission cache, time-based reuse or background grant extension.
2. Trace an authenticated renewal from the fixed host check through session/goal locking, current user and resource validation, credential and provisioning verification and signing. Consolidate duplicate reads within that one transaction. Measure SQL count, time waiting on the database and total request latency before and after. Keep the resource receiver's independent decision. Do not parallelize the lock sequence.
3. Separate Platform-to-Stockholm network cost from Brain-to-Platform and model latency. Time a sequence of constant queries on an existing authenticated TLS connection from the staging host. Exclude connection startup, compare with client-side statement timings and record sample sizes. A constant query estimates round-trip cost, not server execution alone. Use only aggregated timings, not statements, bind values or account data. Inspect connection reuse and waits before proposing changes to routing, pooling, region or database size. No AWS mutations in this release.
4. Compare the matched runs and concurrency results, including failures and residual bottlenecks. Retain the strict path if equivalent enforcement is not demonstrated. Network topology changes and a new validation protocol remain independent decisions.

## 9. Rollout and rollback

1. Start from the current reviewed release, not a bulk push of the development branch. The [XL handover](../../../../../../../../infra/platform-database/PRODUCTION-HOST.md) recorded in `e3381eb8f` supersedes the 010.86 API/Console pins. It lists API `798eaf27a` and Console `a509fab73`. The API commit was not in the local object database during this review. Recheck the actual running revisions, obtain and diff source, and preserve later ProdUS source registrations, existing task/placement pins and environment. An additive catalogue is not approval to change the active task bundle.
2. Qualify locally with the framework candidate and disposable runtime, Platform and database fixtures. Establish a compatible rollback pair and strict default. If a new framework version is needed, use a fresh immutable version after release approval. Publish no credentials, host files or customer data.
3. Deploy backward-compatible Platform support first with optimization disabled, then the reviewed runtime on isolated staging. Verify exact artifacts and current permission boundaries before enabling the pilot on regular staging. Keep the published assistant configuration unchanged unless a reviewed capability declaration is required.
4. For a separately approved production release, drain active turns, queued/yielded work, pending controls, uncertain writes and unsettled charges. Account for paused work explicitly. Never rebind an in-flight operation to a new authority. Record the prior signed release, API/runtime identities, server configuration and verified rollback procedure. No production UI or unrelated Brain change is required.
5. On a denial mismatch, missing guard, accounting drift, duplicate write, unexplained authority renewal, readiness failure or performance regression, stop new optimized admissions. Fence or drain existing work safely. Reconcile actual receipts; never replay. Revert the operator gate to strict for newly admitted work, then restore compatible runtime and Platform in reverse order if necessary. Preserve current receipts, approved edits, controls and usage. Never roll back customer data to undo a software deployment.

### Review boundary

Owner approval covers implementation and staging qualification within the existing test ceiling, not production, immutable publication or disabling protections. The initial scope is typed framework boundaries, shared runtime execution, strictly equivalent authoring checks, measurement and safe per-decision optimization. A new check-only wire protocol, a distributed revocation service, longer-lived credentials, wider product adoption or any reduction in the strength of authorization needs a separate review.

Security review references: [OWASP Authorization Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html) (validate access on every protected request) and [OWASP Transaction Authorization Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Transaction_Authorization_Cheat_Sheet.html) (tie the final authorization check to execution). The checks and tests above are the proposed application-specific safeguards, not a certification.
