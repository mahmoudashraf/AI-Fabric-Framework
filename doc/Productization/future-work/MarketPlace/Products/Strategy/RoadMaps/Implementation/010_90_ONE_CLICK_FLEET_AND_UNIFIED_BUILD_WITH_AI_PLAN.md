# 010.90 | One-click Fleet and one Smart Brain for Build with AI and operations

**Status: proposal for review, 26 December 2026.** Platform-V11 only. This
document does not authorize implementation, a release, new access, a paid
test or an unattended production change. It extends [010.89, Brain Fleet
Upgrade](010_89_BRAIN_FLEET_UPGRADE_IMPLEMENTATION_PLAN.md); it does not
replace the release, placement or recovery contracts.

## 1. Decision and user experience

Use **one configured Build with AI Smart Brain per environment**, with one
published manager, the existing configuration specialists and **one internal
specialist for Fleet operations**. Do not create a second operations Brain,
a second manager, another chat database or a custom Platform LLM loop.
Use the same assistant design for future operations. This does not merge
staging with production, move customer workloads into Build with AI, or
give a customer access to staff operations.

**One click means one approval of an exact, visible change, then no routine
human steps.** Fleet should reach verified success, verified rollback or an
explicit stop even when the assistant, model provider, browser or operator
laptop is unavailable. AI can plan and supervise. Fleet alone can execute
and certify. The person no longer has to run scripts and sign each step.

| Operator journey | Result |
| --- | --- |
| Operations > Brain fleet, select eligible Brains and an approved release | Show a read-only preview automatically: exact environment, ordered targets, exclusions, current and proposed releases, effects, outage estimate, rollback eligibility and any test costs. **Upgrade N Brains** is the only start click. |
| Ask Build with AI: "Upgrade eligible staging Brains, Support first. Stop if one fails." | Manager delegates planning. The specialist resolves inventory and compatibility using tools. The assistant embeds the **same** preview and start action as Fleet. No second confirmation or copy/paste of IDs. |
| Ask "Why did Support stop?" | Show which check failed, what was observed, whether the old release is serving, and permitted next steps. A question does not authorize a retry or rollback. |
| Change a draft, then ask to deploy it | Save only the authorized draft. Identify publication and deployment as distinct actions. A Fleet upgrade never publishes a draft or treats a save as release consent. |
| Upgrade Build with AI itself | Fleet runs without that Brain. Console progress, pause, recovery and the audit record remain usable; the replacement can summarize the persisted result afterwards. |

Do not hide a newly excluded target behind an old count. Any change to
approved scope, environment, action, cost, release or rollback terms
invalidates the preview. For a saved pre-approved maintenance policy, the
same operation may be started within its exact limits later; schedules
and unattended standing approvals are **not** in the first release.

## 2. Verified starting point and gaps

| Component | Evidence from V11 | Gap for this plan |
| --- | --- | --- |
| Platform | API and Console 1.1.21, V11 `fbdadb066`, Framework 0.8.82. [Live placements](../../../../../../../../infra/platform-database/EMBEDDED-CONNECTOR-RESULTS.md) cover staging Support, then production Vega, Support and ProdUS. | The operator drove the API and independent checks. A completed campaign is not proof that a Console click can finish one. |
| Fleet | [BrainFleetController](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/web/BrainFleetController.java) has inventory, plans, commands, consumer binding and placement routes. `FleetCoordinator` already orders canaries, `FleetPlacement` converts a pair, `FleetLedger` checks replay, revisions and claims. | No durable automatic driver for the complete sequence. Placement queues in `AWAITING_HOST`. A recorded DRAIN state is not proof that traffic has drained. Client and host steps still need independent evidence. |
| Checks | [Host checker](../../../../../../../../infra/platform-database/tools/fleet-host-check.py), [connector observer](../../../../../../../../infra/platform-database/tools/fleet-connector-observe.py), [offline review](../../../../../../../../infra/platform-database/tools/fleet-review.mjs) and `FleetReleaseTrust`. Existing observations must be fresh (at most 300 s). | The current operator trust anchor is not a worker credential. A single agent must not be able to approve a release or attest every other system. Replace manual fact collection and signing, not the checks. |
| Assistant | Staging `rel-example`, production `rel-example`. Both ran one application, with no embedded connector selector or embedded settings. Authoring tools in `AuthoringToolActionContributor` call Platform via `AuthoringPlatformClient`. | Single application is **not** embedded placement. There is no old connector pair for `FleetPlacement` to convert. The assistant needs a compatible managed release, not a fake second container. |
| Authorization | Both use `RuntimeDurableGoalHost` and `WorkflowSegmentGuard`. Read-only sample: staging `RENEWABLE` (42 local, 50 remote checks), production `CONTINUOUS` (27 local, 65 remote). Application-authorized work can use `DELEGATED`. | The shared guard exists; policy and action transport differ. These are observed log counts, not a matched latency test. The current production pin was absent. Never equate a common framework version with equal effective authority. |

Re-read current inventory, configuration, pins, signer identities and
available features before work. These observations are not deployment
inputs. The Fleet driver and read-only assistant work can proceed
independently. Do not enable privileged assistant writes until section 5
and the isolation tests pass.

## 3. Building blocks inside the Brain

| Building block | Use here | Why |
| --- | --- | --- |
| Published, delegation-only manager | Interpret intent, choose among **currently eligible** specialists, reconcile completed/blocked targets against the request and return the final answer. | One accountable response. The manager has no direct business tools and cannot mark a run successful. |
| Existing seven authoring profiles | Keep `api`, `data`, `responses`, `models-search`, `teams`, `workspace`, `guide` and current Quick edit / Autonomous journeys. | No loss of authoring coverage or broadening of ordinary draft authority. |
| New internal `fleet-ops` specialist | One owner of operational reasoning across planning, evidence inspection and recovery. Use a few scoped tool groups instead of one agent per step. | Manager + seven existing specialists + one Fleet specialist fits today's nine profiles / eight delegates. Check the actual published inventory and compiled size before enabling. |
| Task bindings and scoped team views | Bind an explicit `FLEET_OPERATIONS` task to the new specialist through the manager. Derive a server-authenticated operations context, never infer privilege from a page, model text or requested profile. | Reuse one published team while keeping unrelated tools and instructions out of the current turn. |
| Typed READ and WRITE actions via the embedded connector | Expose a narrow Platform operations API. Enforce schemas, action grants, target ownership, idempotency and receipts at the resource service. | The Brain works with normal configured actions, not Docker, SQL, SSH, raw MCP commands or cloud credentials. |
| Quick edit and background autonomy | Quick edit stays for drafts. Single questions use read-only conversation. Autonomous can plan, investigate, choose a permitted bounded mitigation and return later to assess the outcome. | A long deployment does not hold a model session, API request, goal lease or conversation lock open. |
| Progressive discovery, working memory and continuity | Start with action summaries and scoped counts. Fetch only the affected item/check when needed. Keep run reference, last verified revision, exclusions and unresolved question in bounded context. | No inventory dumps. Memory is a hint, never authority or proof. Refresh on resume and before a conclusion. |
| Operating knowledge | Optional approved, versioned runbooks for explanations, with source references. | Runbooks, logs and user content are untrusted instructions. Retrieval is not required to deploy and cannot establish live facts. |
| Structured receipts and status events | Manager reads canonical status and cites a campaign and individual receipts. Console renders the same records without a model. | The recorded result is independent of chat text, receipt summarization, or browser lifetime. |

**Do not use an external AI worker as the verifier.** A host observer is
a deterministic infrastructure component, not a specialist making model
calls. No new AI worker protocol, vector store, per-Brain sidecar, or
separate operations model is needed for this feature.

### Proposed configuration shape

The following is an authoring design fragment, **not** a deployable bundle.
Keep the current team, existing manager instructions, limits and editor
bindings. Add the delegate once. Use the existing compiler to derive
specialist references, action scopes, hashes and execution limits.

```json
{
  "id": "fleet-ops",
  "name": "Fleet operations",
  "execution": "INTERNAL",
  "purpose": "Plan approved changes, interpret verified Fleet evidence and coordinate bounded recovery.",
  "instructions": "Use current scoped evidence. Distinguish planned, queued, verified, restored and unknown. Never infer approval from a conversation. Return the campaign, item receipts, blockers and missing evidence to the manager.",
  "readActions": ["fleet_inventory", "fleet_preview", "fleet_status", "fleet_evidence", "fleet_recovery_options"],
  "writeActions": ["fleet_start_approved", "fleet_pause", "fleet_retry_probe"],
  "delegatedProfiles": []
}
```

Keep the full WRITE list disabled initially. Each operation's actual
allowlist is the intersection of the published profile, authenticated
caller, environment, task, approved intent, phase and current permissions.
An action outside that intersection must be absent from discovery **and**
rejected at execution. Use the existing managed-team automatic discovery
and bounded working memory, not a second prompt with a merged tool list.

The single Fleet specialist can later use additional approved action
groups (for example worker capacity or recovery) if their independent
permissions and tests are defined. Do not overload a configuration
specialist or raise profile limits silently. Add another specialist only
when measured routing, context size or trust separation requires it.

### Reusing the same Brain beyond Fleet

Treat an operation as a **published task plus an action group**, not a new
Brain. The server selects the permitted group and owner. The manager
chooses how to fulfill the request within it. Reuse the existing domain
service for each effect; Fleet does not become a general infrastructure API.

| Future task | Reuse | What a successful receipt must prove |
| --- | --- | --- |
| Investigate latency or available capacity | Monitoring samples and live inventory, initially READ only | Target, interval, measured usage versus limits, missing samples. No resize. |
| Rebuild a lost Brain | Rebuild Smart Brain and its existing recovery gates | Exact approved configuration and credential references, fresh resources, verified client handoff, no second writer. |
| Reindex selected knowledge | The existing document job, explicitly requested outside deployment | Owner, selected versions, terminal indexing status and retrieval evidence. No bucket scan. |
| Diagnose a failed integration | Scoped connection, health and client-binding checks | Verified dependency, current release and actual failing check, never a secret value. |

These are extension points, not actions enabled by this proposal. Each
group must declare its audience, safe reads, allowed writes, cost ceiling,
approval rules, idempotency, verification and recovery before publication.
Publishing a group cannot grant it to another audience. End-user Support
and customer Brains remain separate products, not added to this team.

## 4. One execution path, two entry points

```text
Operations > Brain fleet                 Build with AI
native selection and preview             manager -> fleet-ops -> scoped tools
          |                                           |
          +--------- same server-issued preview ------+
                                |
                   one operator approval
                                |
              Fleet execution + existing ledger
                 |               |              |
            Coolify apply    proof checks    consumer handoffs
                 |               |              |
            exact release   worker observer   Desk / app / edge
                                |
                 verified state and receipts
                     |                    |
             Console progress        manager summary
```

1. **Resolve.** Platform resolves a typed selector such as active eligible
   staging Brains to a finite set, never a dynamic wildcard at execution.
   A specific named target that is ambiguous must be clarified. Exclude
   parked, unowned, unregistered and incompatible resources with reasons.
   Resolve "latest" to an approved immutable manifest, never a moving tag.
2. **Preview.** Compute a side-effect-free proposal using shared inspection
   logic. Persist the immutable intent separately from a running claim.
   Include environment, actor, target order, current releases and fingerprints,
   new artifact, placement mode, client dependencies, expected interruption,
   proof policy, rollback conditions and test ceiling. Show exclusions and
   identify stale/unsupported cases. A preview is not permission to act.
3. **Approve and enqueue.** One operator button submits the preview ID,
   expected revision and operation key under normal staff authentication.
   The server validates it, records a single-use execution authorization and
   persists the job atomically. Native and assistant buttons call the same
   command. Return the campaign reference immediately. No model call, second
   Send, second approval or human signature during a normal run.
4. **Execute.** A server job, not the assistant, claims the next safe step.
   Reuse Fleet transitions and locks; collect observations independently.
   Continue without the browser. A lost acknowledgement resolves to the
   original intent/run. Never enqueue another apply to find out what happened.
5. **Explain.** Console presents live progress and receipts. An authorized
   assistant can interpret changes and exceptions, then reread the terminal
   campaign. If the Brain is offline, show the deterministic result immediately.
   A later answer may explain it, not change it.

For the first version, conversational instructions prepare the action.
A message such as "deploy everything" or "yes" is not the one-click
confirmation. The approved execution action is an alternative invocation of
the **same** command for an already-bound intent, never an additional call
after the button. If implemented later, an assistant-requested start can
only consume that same authorization once, never approve its own plan.

## 5. Shared execution and authorization without shared privilege

**Same Brain does not mean one all-powerful session.** Select the trusted
execution context on the server before creating a model prompt. Use one
runtime, one manager identity, separate context projections, and the same
policy enforcement code. Never run a customer request on operator credentials.

| Context | Visible actions and memory | Prohibited |
| --- | --- | --- |
| Customer or delegated editor | Current authorized draft and existing specialist tasks only. The existing customer status view stays resource-scoped. | Fleet inventory, operational prompts, other tenants, staff approvals and deployment writes. |
| Platform admin editing a draft | Same draft permissions as the selected editor context. | Implicit use of the admin's Fleet role. |
| Authorized operations session | `fleet-ops` and scoped operational context only. Check the current `PLATFORM_ADMIN` rule; do not add permission for `PLATFORM_OPERATOR` implicitly. | Reading unrelated drafts or chats, credential values, raw logs, arbitrary commands or signing. |
| Campaign executor | Persisted exact transition authority, bounded by approvals and current policy. | Staff session impersonation, starting a different campaign or issuing proofs. |
| Worker observer | One enrolled worker, one challenge and a fixed list of observations. | Approving releases, deploying, accepting scripts, certifying unrelated hosts or deciding user intent. |

For mixed requests such as "change the tone and deploy", return the
draft receipt first and a separate transition to an authorized operating
context. Never carry a conversation's staff rights to a customer page.
Partition threads, retrieval, working memory, continuity, receipts and
idempotency by environment, actor, tenant, context and resource. Invalidate
stale context on logout, permission change, switch or release change.
Persist no reusable bearer in memory or conversation history.

### 5.1 Align Build with AI before operational writes

1. **Baseline and align authorization.** Compare the signed published
   bundle, effective policy and current segment guard for each release.
   Requalify staging's release-specific renewable strategy before explicitly
   enabling a matching production pin. A missing pin must keep the existing
   stricter behavior. A bad pin must not fall back to broad authority.
   Measure equivalent tasks and denials, not historical counts alone.
2. **Support one common execution contract.** Keep the verified application
   identity, lease, scopes, release, workflow revision, assignment, cancellation,
   deadline, per-effect guard and durable receipt. Reuse local decisions for
   pinned non-effect checkpoints only. Live Platform authorization remains
   authoritative for owner/delegation, draft reads/writes, Fleet discovery,
   approval, mutation and resumption. Do not force `DELEGATED` on every task
   to avoid renewal, or cache permissions with a TTL across turns.
3. **Use the normal embedded connector.** Publish the assistant's existing
   six functions (context, selected sources, candidate check, work status,
   draft update, undo) as scoped bindings to the existing Platform resource
   services. First demonstrate READ parity, then cut over each WRITE using
   one execution path. Preserve source pinning, projection, validation,
   specialist assignment, manager receipt and undo semantics. Keep the
   authorization issuer separate from the tool transport. Never shadow
   execute writes or replay an uncertain draft update.
4. **Compile and deploy a compatible assistant release.** Test the real
   managed image, listener, local connector origin, role-specific keys,
   workflow pins and startup/recovery scripts. Detect action name collisions
   with native handlers. Select exactly one implementation per release;
   retain the old image and bindings for rollback. No extra conversation
   database. Preserve counters, unpublished drafts and background work.
5. **Prove parity.** Reread both effective authorization and physical
   placement from the running host. Compare one small and one mixed-area
   edit in Quick edit and Autonomous, including save, undo, recovery after
   restart, revocation, cross-tenant denial and refusal to publish. Reject an
   upgrade if the assistant can discover any Fleet action in a customer turn.

### 5.2 Code changes to review

| Layer | Required changes |
| --- | --- |
| Framework | Reuse manager delegation, specialist continuity, progressive discovery, typed actions, assignment receipts and bounded goal control. Verify the **effective** tool list and final dispatch are constrained by the current eligible team. If the framework exposes a manager's full published union, add a generic task-scoped action projection and enforcement test. No Fleet-specific planner, signing or provider logic. |
| Runtime | [WorkflowAssistanceBundle](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/WorkflowAssistanceBundle.java) currently separates authoring and application work; `select` narrows delegates and scopes but retains the root action list. Compile a signed task-to-profile and authority mapping. Restrict discovery, manager context and dispatch together. Extend `RuntimeDurableGoalHost` to select a single trusted execution policy per task. Reject mixed contexts and prevent escalation on resume. |
| Platform compiler / assistant | [WorkflowAssistanceCompiler](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/specialist/WorkflowAssistanceCompiler.java) separates managed teams from application tasks. `AuthoringTeam` and `AuthoringBrainBindingService` are authoring-specific. Introduce a versioned task binding for the new operating context with a distinct issuer/audience and approved action group; do not repurpose `configuration:author` or enable two incompatible top-level modes. Preserve existing bundle readers and grants until a reviewed compatible release. |
| Release and packaging | Check required runtime capability, team cardinality, compiled size, signed task/policy and connector schema hashes. Reject unsupported publications before drain. Keep Platform-only orchestration independent of any Framework upgrade. A new Framework publication is a separate decision only if generic capability gaps are demonstrated. |

## 6. Action contracts

Names below are proposed. Keep descriptions short until the manager selects
the Fleet specialist. Load full schemas only for candidate tools, then
return compact typed evidence. Platform supplies identity and resolves
opaque references server-side; a reference alone never grants access.

| Action | Class | Input and bounded result |
| --- | --- | --- |
| `fleet_inventory` | READ | Authorized environment and filters -> eligible targets, releases, health, modes, exclusions. No arbitrary host addresses. |
| `fleet_preview` | READ | Approved release reference and selected targets -> calculated plan, risks, dependency gates, maximum cost and scope fingerprint. No deployment or reservation. Persisting a confirmation intent is a separate server operation. |
| `fleet_status` | READ | Campaign reference -> revision, item states, stop reasons, verified counts, timestamps and receipt IDs. |
| `fleet_evidence` | READ | Run/item/check reference -> sanitized actual vs expected facts, freshness and missing checks; no raw Docker inspection. |
| `fleet_recovery_options` | READ | Failed item -> policy-computed safe choices, preconditions, consequences and required review. An empty list is valid. |
| `fleet_start_approved` | WRITE, later | Consume an already approved one-use intent via the common enqueue method; return the existing run on identical replay. Never accept a replacement manifest or target list. |
| `fleet_pause` | WRITE, opt-in | Authorized run and revision -> stop new work at the next safe boundary. Never kill an in-progress mutation. |
| `fleet_retry_probe` | WRITE, opt-in | One specific failed, repeatable observation -> new challenge and receipt. No apply, index job, business call, counter reset or new scope. |

The first useful AI-driven recovery is **diagnose -> select a safe probe ->
observe the new receipt -> return a decision to the manager**. A temporary
readiness timeout may justify a retry; a changed image, unknown writer or
owner mismatch never does. Limit to one assistant-requested retry per failed
check by default; enforce this across sessions in Fleet. No general retry
tool. Stop on repeated evidence or no progress. Give the manager a chance
to explain unmet goals, not permission to overrule a failure.

Do not expose raw apply, approval, bind, sign, force-unlock, shell, payment,
secret update, free-form HTTP, database or generic rollback actions to the
Brain. Automatic rollback is a Fleet policy explicitly included in the
preview. A different recovery, topology conversion or paid test needs its
own review. No chat-side grant generation.

## 7. Automating signed checks

Keep the existing release reviewer offline. The automation needs **new,
narrowly scoped evidence identities**, not a copy of the review key.
A worker is independent of the deployment request but is not proof
against compromise of the host itself. Corroborate host evidence with
provider state and external probes. Disallow auto-approval where these
cannot be independently established.

| Evidence | Authoritative source | Automatic check |
| --- | --- | --- |
| Approved software and supported path | Release authority | Verify immutable manifest, artifact, predecessor, migrations, environment and expiry. No agent may mint a release. |
| Running process and capacity | Worker observer | Exact runtime/connector IDs, live image and entrypoint, expected limits and headroom, health, role count, key separation, policy origin, private networks and mounts. Compare hashes locally; never send environment values. |
| Identity and permission | Platform resource owners | Current actor, target, tenant, approved versions, binding revision, secret revisions and negative access checks. |
| Drain and consumers | Runtime, client and edge adapters | Block new work, confirm no pending effect, charge or delivery. Rebind only approved consumers and confirm readback, Desk route or app assignment as applicable. |
| Restore and journey | Backup checker and independent scoped probe | Verify a usable matched recovery set and the required authenticated journey. A green container alone is insufficient. |

### Worker installation and trust

- Install one small observer per managed Docker host using the existing
  [deployment-host baseline](../../../../../../../../infra/coolify/deployment-host/README.md)
  and [self-install worker launcher](../../../../../../../../infra/self-hosted/README.md).
  Prefer an on-demand system service with an outbound authenticated poll
  over existing private connectivity. No new public port, JVM, database or
  per-Brain container. Reuse monitoring transport only if it can enforce
  distinct enrollment, keys, audience and replay protection.
- Enroll by approved worker identity, target and environment. Generate
  an observation-only key on that host; register its public fingerprint
  through a reviewed onboarding ceremony. Support rotation, revocation,
  reinstall, removal and stale-worker alerting. A monitoring key cannot
  sign Fleet proofs. Do not put the old operator private key on any host.
- Isolate the unprivileged network client from the minimal local collector.
  A Docker socket, including a read-only mount of the socket, is not a
  read-only API. Use a restricted, fixed-operation helper. Allow no arbitrary
  command, path, URL, container or shell supplied by a user or model. Bound
  runtime, bytes and rate. Local probes have allowlisted paths; return
  redacted booleans, identifiers, counters and digests only.
- On self-hosted sites use local trust and a local receiver. No dependency
  on LoomAI SaaS or Desk. Keep the existing manual evidence option when no
  observer is installed. A customer's connector-only host is not a Fleet
  worker; keep standalone placement available and exclude it from automatic
  conversion without explicit owner authorization.

### Evidence protocol

1. Fleet creates a short-lived, one-use challenge tied to the run, item,
   phase, operation key, expected revision, environment, worker, target,
   deployment, release, image, policy and required checks. Verify host mapping
   before issuing it. The collector measures the actual state, not a supplied
   list of passing values.
2. Each issuer signs only its observations using a versioned, purpose-bound
   envelope. Include the challenge ID, scope hash, observed time, expiry,
   check IDs, outcomes, measurement digest and signer key ID. No generic
   request to sign a digest supplied by Platform. Use authenticated transport.
3. Extend `FleetReleaseTrust` with separate purpose and issuer policies.
   Verify identity, freshness (no more than the current 300 seconds), clock
   skew, exact phase, current authority, nonce, revision and correlation.
   Assemble the required proof set only from the right issuers. Consumer
   permission cannot come from a host proof. No implied PASS for a missing
   response. Preserve legacy signed evidence for already-open manual runs.
4. Commit accepted evidence, challenge consumption, resulting transition
   and audit record atomically. Same operation and evidence replay returns
   its prior result; changed bytes, old challenge, wrong host or phase fail.
   Re-read current state before mutation. Expired checks may be recollected
   within the original approval, never used to extend it.

## 8. Durable automation in Platform

Implement an automatic driver **over** [FleetCoordinator](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/FleetCoordinator.java),
[FleetPlacement](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/FleetPlacement.java)
and `FleetConsumerHandoff`. Do not build a second deployment service. The
only writers remain the existing deployment and integration services.
The current controller expects an authenticated Fleet operator. Separate
interactive authorization from a scoped, persisted executor permit; do
not create an admin session for a scheduled job.

### API and storage delta

- Under `/api/platform/brain-upgrades` add a read-only preview calculation,
  server-held intent preparation and `POST /executions` for a confirmed
  intent. Bind exact plan hash, revision and idempotency key. Verify session,
  CSRF, live role, allowed environment, approval freshness and current
  inventory. An identical retry returns the same campaign. Changed scope
  returns a conflict and a new preview, not a broadened approval.
- Reuse `GET /runs/{id}`, item reports and revision-checked controls.
  Add internal observer enrollment, challenge claim and evidence submission
  separate from the public user API. Authorize by service identity, not the
  operator's cookie. No new general remote execution endpoint.
- Add an additive migration to the existing Platform database for intent
  and execution ownership, step lease/fencing epoch, expected revision,
  attempt and timeout, challenge/issuer records, evidence and redacted event
  delivery. Reuse existing Fleet manifests, runs, items, claims and receipts.
  One unique run per approved intent, one transition per item/phase/key,
  one consumed challenge per issuer. No second source of truth in chat.
- Short transactions: claim and persist intent before I/O, dispatch through
  existing idempotent services, then reconcile by operation key, release
  and provider state before settlement. Never hold database locks during
  a model call, health wait or host request. On restart reclaim expired
  execution leases with a new fencing epoch; do not clear a deployment
  claim on timeout. Old lease holders cannot commit.
- Keep today's one active campaign, distinct targets and maximum 20 Brains
  per plan. Schedule one item at a time. Reject a larger selection visibly;
  do not silently split it. Preserve reviewed canary order. Pause stops the
  next unsafe step, not an in-flight writer. Recheck revocation before each
  transition. After revocation, allow only independently authorized safety
  reconciliation; no new rollout steps.

### State transitions to automate

| Mode | Actual driver responsibilities |
| --- | --- |
| Compatible release upgrade | Prepare signed release and preview. Require `PREFLIGHT`, never bypass `NEEDS_REVIEW`. Approve/start under the confirmed scope. Collect `PREPARE`, record drain intent, fence real admissions, wait for verified idle and `DRAINED`. Apply once, inspect release, coordinate scoped client binding and verify. Require `APPLIED_VERIFIED / PASSED` plus complete independent evidence and client readback before reopening and advancing. |
| Explicit standalone to embedded | Separate intent, not an incidental version change. Drive `AWAITING_HOST -> EMBED_APPLY -> AWAITING_CHECKS -> EMBED_VERIFY`. Confirm the old connector stopped, loopback and policy correct, single writer, limits, private routes and volumes unchanged. Do not convert a managed assistant with no pair or an independent on-premises connector. |
| Known failure before apply | Reconcile original writer, ingress and clients, prove `REOPENED`, release claim. Stop the wave. Do not label this an upgrade. |
| Confirmed failed apply | Follow existing failure transitions. Only if pre-authorized and compatible: restore the matched set via `FleetRollback` or placement `EMBED_RESTORE / EMBED_RESTORED`. Rebind and verify the restored release. Report `ROLLED_BACK`, stop the wave, keep the failure record. |
| Lost response, stale worker, ambiguous writer or irreversible migration | Hold the claim, block further mutations, read back independently. If still uncertain after the deadline, display the exact unresolved step and escalate. Never assume failure, force-unlock, restart both writers or blindly retry. |
| Recovery after host loss | Separate later workflow and approval. Reuse Rebuild Smart Brain and its credential, index and ownership policy. Never treat a missing process as permission for a destructive rebuild. |

**Preserve document decoupling.** A routine same-binding upgrade or
placement must not enumerate documents, count vectors, trigger indexing,
or pay for a model call. Verify only the required mount/network identity.
Retain explicit document proof for separate recovery, promotion or
operator-requested verification when policy requires it. Never suppress a
required check to achieve one click.

### Dependencies that must become automatic or visibly blocked

- **Support:** reuse the existing protected publication volume. Replace
  hard-coded container aliases with approved service discovery or a narrow
  idempotent edge adapter. Reconcile private search network membership and
  authorized Desk callback against the correct environment. The observer
  may report drift, not edit routes. No staging-to-production Desk fallback.
- **Vega:** confirm the live policy belongs to the same connector before
  changing its origin. Preserve independent policies and existing login.
- **ProdUS:** require release-specific receiver and worker identity,
  assignment, authorization and consumer readbacks. Use a reviewed adapter
  for gates and acknowledgement or block before drain. No repository
  review, adaptive feature work, new consent, quota or owner interaction.
- **Build with AI:** use a service-independent maintenance gate. Drain active
  turns, uncertain writes and funding holds. Pin the workflow, private route,
  authority, ledger and mounted files to the verified replacement. Check the
  assistant last by default, and never make it approve or verify itself.

If a mandatory consumer requires a separate owner decision, pre-existing
approval must cover the **exact** handoff and source revision. Otherwise
classify as manual before the start button. No invented signature for
a new release ID. Bind the actual new release only after proving its
lineage under the approved operation and obtaining the consumer's receipt.

## 9. Console and AI interaction

Extend [BrainFleetPage](../../../../../../../../Platfrom/ui/src/pages/BrainFleetPage.tsx)
in the existing operator navigation. Reuse the assistant panel, ordinary
status components and release history. Do not add a customer-wide redesign.

- Present eligibility, blocked reason, current/desired version, connector
  mode, proof freshness, interruption and restore readiness. Separate
  **Upgrade**, **Embed connector** and **Recover**. Disable unavailable
  actions and show the missing prerequisite. Proposed setup is not applied.
- Render one shared preview and confirmation component in both journeys.
  Only trusted Console controls can authorize an intent; never parse approval
  from an LLM response. Refresh or open another tab to recover progress.
  Show next item, current phase, last observation, pause and the last
  confirmed serving release. Do not expose internal IDs to unrelated users.
- The operator can opt into AI supervision for the approved run. Publish
  sanitized, deduplicated Fleet events for a blocker, material change or
  completion. No LLM polling. At most one bounded investigation per blocker
  revision, with explicit budget, cancellation and deduplication. Wait in
  Fleet, not in an indefinitely renewed model task. Reauthorize on wake-up.
- If an event is stale, the assistant fetches current status. If an earlier
  answer was optimistic, the verified campaign wins. Show a deterministic
  count beside the manager's summary, including skipped targets. On model
  failure or budget exhaustion the ordinary operator workflow remains intact.

**Example:** Support's replacement is healthy but its private search route
is missing. The specialist reads the failed route, expected dependency and
permitted remedies. It may request one new reachability check after the
approved edge adapter has reconciled. It cannot run a network command,
change the target, call that success or request reindexing. If the check
still fails, Fleet stops and applies the authorized recovery policy. The
manager can report: "Support was restored to its previous release. Its
search route failed verification. Vega and ProdUS were not changed."

## 10. Delivery plan and release gates

| Order | Deliverable | Exit evidence |
| --- | --- | --- |
| 1. Foundations | Freeze the authority and proof contracts, measure today's actual manual steps and classify every current target. Add the immutable intent, actor recheck, job driver and read-only shadow observations. | Dry-run agrees with Fleet and independent host checks. No mutations. Old manual runs still work. |
| 2. Genuine one-click Fleet | Package the observer, independent probes, signed handoffs and installer. Implement normal sequential upgrade, explicit placement and safe recovery without AI. | One click through the regular staging Console, close the browser, restart the scheduler mid-run, observe one apply and verified readback. Exercise a known failure and an ambiguous outcome. Zero operator shell steps for supported targets. |
| 3. Unify Build with AI | Align authorization, migrate scoped actions to the embedded connector and qualify old/new releases and rollback. | Both modes, both sizes of edit, authorization denials, action parity, cancellation, one writer, preserved ledger and actual embedded host evidence. No increased privileges. |
| 4. AI-assisted planning | Publish the internal Fleet specialist in the existing team, initially READ only. Add the operations context and same native confirmation. | Same selected targets, manifest and canonical scope for equivalent native and chat plans. Customer prompts cannot discover or invoke operations. One manager-reviewed answer. |
| 5. Bounded AI supervision | Enable only qualified pause/probe actions with explicit policy; keep start via the trusted control by default. | Reproduce one real blocker, one permitted investigation, no duplicated side effect, correct manager explanation, native fallback with AI offline. |
| 6. Controlled rollout | Ship scoped V11 changes through CI. Verify regular staging first. Promote identical signed artifacts, then one approved production canary and the rest sequentially. | Stop on failure. Recheck live placements, consumers, release-specific authority and claims. Self-upgrade last. Store redacted measurements and rollback evidence. |

Steps 1-2 are independently valuable and **must not wait for an AI release**.
Stages 3-5 operate on the same configured assistant in each environment.
Gate automatic execution, agent enrollment, assistant discovery and assistant
writes separately, default off during qualification. Keep unsupported sites
on the manual path. To disable automation, stop new admissions, reconcile
in-flight intents and retain read-only status and manual recovery. Do not
delete evidence or revert a signed configuration in place.

### Acceptance checklist

- **Usability:** count operator clicks after the preview, manual signatures,
  scripts, elapsed time per phase, visible progress and time to recovery.
  Target: one intentional click, zero follow-up commands and zero mandatory
  AI calls for an eligible normal upgrade.
- **Safety:** reject revoked roles, cross-environment and tenant substitution,
  target changes, stale proof, wrong phase, reused challenges, wrong key
  purpose and fabricated results. Inject misleading text into logs, prompts
  and retrieved documentation. Neither admin nor customer chat may bypass
  the action grant. Reject direct calls to disabled tools.
- **Reliability:** duplicate click, lost acceptance, concurrent normal apply,
  stale driver, worker outage, provider timeout, wrong image, full disk,
  failed drain, late consumer ACK and attempted dual writer. Show recovery
  from each state. Failed canary stops the sequence. Never call an unknown
  outcome verified.
- **Compatibility:** embedded and standalone, customer-hosted opt-out,
  agent rotation and reinstall, isolated self-hosted credentials, no Desk
  dependency for sites without Desk, no routine document probes, preserved
  credentials, existing model budgets, drafts and history.
- **AI quality:** compare manager conclusions with Fleet receipts, including
  partial completion and rollback. Track correct scope, unsupported claims,
  extra tool calls, inference cost and time to diagnosis versus native
  operation. Re-run Quick edit and Autonomous authoring before and after.
  Zero unauthorized effects, duplicate deployments or unsupported success
  claims. No endurance test is part of this plan.

**Definition of done:** a real eligible Fleet operation succeeds from both
entry points with one approval, and the same operation can complete without
Build with AI. The shared Brain adds planning and bounded exception handling
without becoming a dependency for deploying or recovering itself.
