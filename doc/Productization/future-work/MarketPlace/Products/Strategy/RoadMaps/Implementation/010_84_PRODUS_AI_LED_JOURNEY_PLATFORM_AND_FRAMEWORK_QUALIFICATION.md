# 010.84 | ProdUS journey: LoomAI implementation and qualification

**21 December 2026 | Engineering companion | Existing ProdUS development deployment**

### Current decision

Use the existing demos application and workers with the registered ProdUS
Brain, not an additional staging stack. The direct Codex run using both
review methods and the subsequent [J3 owner journey](../../../../../../../../infra/qualification/produs-journey/NATIVE-CODEX.md)
are now verified live. The owner reopened an archived review, chose two
notes, requested one `journey-plan` draft, edited it, approved work, checked
the workspace receipt and added evidence. This required no change to the
manager release, worker, task bundle, model or framework. It is not a rollout
of additional planning or market-fit methods.

**J4-J6, 21 December.** See the [deployment and owner checks](../../../../../../../../infra/qualification/produs-journey/NATIVE-CODEX.md#j4-j6-operating-evidence-pilot-decisions-and-reuse-21-december)
and the joint plan in ProdUS. Operating evidence, comparisons, milestone
readback, owner proof, manual returns, reminders and the decision summary
belong to ProdUS. Only explicit selections go to the existing task contracts.
The API confirms scope and effects; a model suggestion cannot release the
product, buy a service or mark a fix verified. The existing Brain handled
selected workflow and return evidence through `journey-next` and buyer
evidence through `journey-interpret`. No new Runtime or Framework release
was required. The optional J6 adapter is qualified on six synthetic inputs
in a separate read-only assistant; no customer data or new provider, budget
renewal, routing change, automatic skill activation or marketing launch.

### Earlier native qualification (superseded)

The [native checkout candidate](../../../../../../../../infra/qualification/produs-journey/NATIVE-CODEX.md)
lets Codex work directly in the approved repository. LoomAI sets objectives
and receives results; it does not mediate file access. Four local live-model
reviews passed on synthetic snapshots, with and without optional methods.
Keep those methods opt-in. ProdUS `d0b0910` passed all three phases in one
native Codex session on one.com with live model calls. The Docker probe
could not create nested namespaces; a temporary unprivileged Linux service
passed the same read, write-denial and sibling-denial checks without a
separate VM or file broker. The owner API test used local synthetic
identity, GitHub and manager transport; the saved report passed desktop
and mobile browser replay. A registered staging manager, live callbacks
and hosted owner sign-in still need verification before release. The native
source checker verifies the approved checkout digest and citations instead
of file-reader metrics. A saved summary alone remains insufficient: the
full gate still requires the manager's proposal and final receipt. The four task
definitions now declare the existing explanation delivery limit; earlier
receipt hashes remain supported. No production changes.

### Previous file-tool comparison

Keep the optional methods and updated task definitions out of production.
The subsequent [shorter source review comparison](../../../../../../../../infra/qualification/produs-journey/SOURCE-REVIEW-COMPARISON.md)
found 11/22 usable answers with the new methods versus 10/22 without.
Reliability improved on fixed inputs, but both variants misreported a
fixed retry in autonomous investigation. Keep the source methods opt-in
for tests, and the manager's existing topic-specific guidance unchanged.

### Earlier integrated candidate

The [staging evaluation](../../../../../../../../infra/qualification/produs-journey/STAGING-SKILLS.md)
records the integrated candidate, blinded comparisons, four-task owner
walkthrough and both source-review orders. The staging checks used a
temporary one.com verifier and local execution with a synthetic owner.
The real worker ran separately on synthetic source. Neither exercise is
an applied staging release or a hosted sign-in, worker callback and rollback
check. Keep the release on hold pending those checks and domain review
of the remaining quality misses. On the final synthetic replay the task
methods improved owner answers from 7 to 14 of 16. Source methods did
not improve fixed-evidence acceptance (6 to 5 of 14). Keep them separate
in the release decision. The earlier owner pilot below is the baseline,
not approval for this phase.

### Earlier owner pilot

The [production qualification record](../../../../../../../../infra/qualification/produs-journey/OWNER-VERIFICATION.md)
supersedes the local-only rollout status below. The ProdUS demo now calls
four scoped tasks on the same production Brain as its saved-findings
reviewer. This is not a general commercial rollout or a live qualification
of the optional skill packages.

## Implementation record

Use [the offline qualification and operator guide](../../../../../../../../infra/qualification/produs-journey/README.md)
with the connected ProdUS branch `codex/produs-journey-01084`, including its
client contract test (`59099af`). The historical design and baseline findings
below describe the starting point; they are not a statement about production.

| Area | Local result | What still needs independent evidence |
| --- | --- | --- |
| One Brain | The four read-only tasks compile beside the existing autonomous reviewer. Both reviewed and unbound configurations load using Framework 0.8.75. The manager identity and four remote command pins are unchanged. No new Framework release. | Apply to an authorized isolated target and check effective discovery and readiness; not shared staging. |
| Access | The ProdUS client's actual signed requests pass through Runtime MVC and the published task definitions. ProdUS parses the results and rejects changed task hashes. The dedicated task identity cannot authorize worker calls or add tools. Console checks the applied caller fingerprint, bundle, worker map and migration. | Protected credentials, production network path, actual owner grants and expiry checks on the deployed pair. |
| Accounting | V32 and a separate task-only allocation protect existing reviews. Admin-only planning, exact receipt reconciliation, concurrent starts, holds, settlement, restart and incomplete restores are covered. There is no default child funding. | Separate operator and spend approval. Use compatible binaries for rollback; never downgrade a funded ledger. |
| Methods | Operators approve exact packages for a tenant. Administrators select from those in Tasks and the specialist worker editor. Updates includes pin changes. Imported pins are checked in the destination. Task text is compiled once, not appended to editable instructions. The worker authorizes the reviewed phase map against each job. | Domain review of [paired results](../../../../../../../../infra/qualification/produs-journey/evaluation/README.md) and operational verification before activation. Neither test approval metadata nor simulated results is a live approval. |
| Product | ProdUS owns decisions, evidence, expert access and approved effects. Its signed client test uses synthetic model results, not production evidence. See the joint plan and ProdUS tests for the owner screens and manual fallback. | Owner walkthrough and review of persisted effects on the approved deployment. Do not infer business completion from a successful task reply. |

**Local verification.** The five-stage runner compared the shared fixture,
published and loaded both bundles, exchanged all four calls with the actual
ProdUS client, and compared Runtime readback. Focused suites passed: 389
Platform backend tests, 134 Runtime tests and 167 provider/ledger tests.
Separately, 53 PostgreSQL tests passed on an isolated native PostgreSQL 16
instance using a temporary database-startup adapter because Docker was
unavailable. The standard container runner was not qualified here. All 82
Console component and logic checks and the TypeScript check passed. Browser
fixtures covered 69 task cases and 15 specialist cases, including mobile
selection, consent, unavailability and removal. The six evaluation harness
tests use simulations only. Counts are scoped, not a sum of unique end-to-end
customer journeys.

**Decision at the end of local testing:** do not enable assistance based on these results alone.
The quality comparison, any paid pilot, provider changes, public research,
additional skills and new specialist roles remain separate decisions. No
production traffic, account limits, or live owner records were changed during that phase.

The joint plan of record is `ProdUS/docs/planning/PRODUS_AI_LED_JOURNEY_IMPLEMENTATION_PLAN.md`. The requirements are `ProdUS/docs/planning/PRODUS_AI_LED_PRODUCT_VALIDATION_PROPOSAL.md`. ProdUS documentation commit `ba0bb63` contains the original plan and requirements; `1345cf4` adds the mandatory disconnected journey and `9a0750d` the skills catalogue, delivery sequence and fixture D. These are not application releases. J0–J6 below use the same package IDs. Continue the [010.82 review contract](010_82_PRODUS_MCP_PROGRESS_AND_DURABLE_EXTERNAL_WORKER_ORCHESTRATION_CHANGE_PLAN.md); do not replace it. The previous global redesign is on hold.

## 1. Technical decision

**Keep one registered Brain. Preserve its signed external-worker profile. Add a separate Managed Tasks entry path for the product journey.** The existing worker profile is deliberately narrow; it is not an agent with unrestricted business tools. An external worker command, an AI task and an owner-approved business command have three different contracts.

| Work | Calls and persistence | What not to do |
| --- | --- | --- |
| Interpret a decision, design a test, interpret results or propose work | ProdUS backend → private Managed Task → typed proposal → authorized draft/decision record in ProdUS | Do not put the product journey in the Build with AI authoring session or assume that task completion equals business execution. |
| Run an approved source or saved-evidence review | ProdUS → private worker run → existing manager → one authorized worker role → signed progress and final delivery → review record | Do not widen the four-command grant, use chat to approve a repository, or start another review on page refresh. |
| Create actual product records or prepare human work | Product owner → frozen, selective approval → ProdUS domain operations → receipts → next authorized decision | No bearer credentials in the model, unbounded agent loop, arbitrary tool routing, or HTTP calls from the browser to private Runtime. |

**Decision after coordination with ProdUS:** resolve reviewed skills at publish time, not in a second orchestrator. Existing AI Fabric Framework instructions support the initial static design. Reusable skill management needs Platform code; explicit source-phase activation needs ProdUS code. A new Framework release is conditional, not a prerequisite. Shared-budget separation remains mandatory. See sections 2 and 5 for the evidence and gates. This is not a claim of live readiness.

## 2. Capability audit

Evidence: Platform release source `3095a2430`, compared with `bf426751a` for the relevant compiler, worker, workflow and task paths. The difference in this comparison was the unrelated `AuthoringPlatformClient`. The Runtime parent pins Framework `0.8.75`. Framework release checkout `a80b947a` includes `123d56a9`. ProdUS's connected-review reference is `fbc28b6`, not the divergent docs checkout. Confirm those pins and actual deployed configuration before changing anything.

Paths starting at `deployment/` are under `Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/`. Runtime paths start at `ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/`. Framework paths refer to the separate `ai-fabric-framework` repository.

| Component | Validated in code | Boundary and decision |
| --- | --- | --- |
| Platform `deployment/specialist/ExternalWorkerBinding.java`, `ExternalWorkerPublication.java` | One autonomous root; zero child delegates or authoring task bindings. Exactly status READ plus start, steer and cancel WRITEs. Reviewed command pins, endpoint and tool metadata. | No arbitrary workspace tools in the manager. Native `worker_record_proposal` is a fifth internal operation, not a fifth external command or business write. |
| `deployment/specialist/WorkflowAssistanceCompiler.java` | Business chat supports a delegate-only manager with distinct specialist profiles. Entry point selection is exclusive within this workflow configuration. | Do not try to publish both a chat team and an external worker as the same root. Separate Managed Tasks are not entries in `workflowAssistance.taskBindings`. |
| `deployment/tasks/ManagedTaskCompiler.java` | Independently compiled typed specialists: schema-constrained JSON or text, authorized resources, optional governed actions/confirmation. Inline definitions are single-pass, non-interactive and do not record conversation turns. | Start with no business writes, no vectors and no unscoped reads. ProdUS supplies the authorized current snapshot. Durable interaction state is not task memory. |
| `deployment/service/DeploymentConfigCompiler.java` and Runtime `specialist/assistance/SpecialistAssistanceConfiguration.java` | Platform compiles task resources before workflow resources. Runtime combines the enabled resource lists into its specialist loader. | Local bundle load passed. Still test actual publication, deployment, full registry startup, request admission and rollback together. |
| Runtime `tasks/ManagedTaskController.java`, `ManagedTaskService.java` and `ManagedTasksBundle.java` | Private identity, task scopes, optional version precondition, validation, bounded execution, evidence and receipt envelopes, input-required and failure states. | Submit product-scoped snapshots; task authorization alone does not establish a particular ProdUS owner's product access. A correlation ID is not deduplication. |
| Runtime `worker/WorkerController.java`, `WorkerRuntime.java`, `WorkerSession.java`, `WorkerJournal.java`; `workflow/RuntimeDurableGoalHost.java` | Owner-bound worker runs and events, execution segments, durable receipts, command correlation, cancellation, completion handling and publication limits. | Keep this path for authorized long-running reviews. Do not hold a worker grant open for a multi-week buyer experiment or expert reply. |
| Framework `ai-fabric-core`: `BoundedWorkflowRunner`, `WorkflowPolicy`, `WorkflowGoalPolicy`; `ai-fabric-execution`: `DurableGoalExecutionHost` | Action/decision loop, bounded corrections, allowed delegation, confirmation, missing input, controlled external wait, authority/lease checks and finite operation limits. | Core supplies primitives, not a ProdUS workflow database. The runtime host and ProdUS own authentication, event delivery and records. Framework support is not permission to mix modes in a deployed profile. |
| ProdUS `review/ReviewRuntimeClient.java`, `ReviewOutputs.java`, `OwnerReviewStore.java` | Scoped review calls, job-bound observations, ordered proposal revisions, result storage. | Preserve expiry and per-owner checks. No copying raw private evidence to durable journey records just to evade retention. |
| ProdUS `mcp/LoomAIMcpToolService.java`, `ai/LoomAIToolAllowlist.java`, `ownerWorkspaceAssistantActions.ts` | General tool discovery is broader than the dispatcher. Some confirmed execution is page-local. General listing/lookup paths use broad repository reads. | Before reuse, restrict by verified owner/product in the server query and test denials. This is a code-level gap, not evidence of a live disclosure. Prefer direct authorized projections for the first release. |

History for the current approach is recorded in `infra/qualification/external-worker/registered-production.md` and `produs-operating-profile.md`. Earlier approved runs established a sampled review, not whole-repository assurance, a launch decision or permission to spend again.

### Skill-specific findings

Read-only comparison on 20 December: Platform `d55de2180` versus `3095a2430` for task/specialist compilers and Runtime task/workflow/worker directories (only `AuthoringPlatformClient` differed), Framework release checkout `a80b947a` and ProdUS operational checkout `fbc28b6`. No general skill catalogue, version binding or native `SKILL.md` loader was found in the inspected LoomAI paths. Do not confuse specialist manifests with portable skills.

| Path inspected | Existing behaviour | Consequence |
| --- | --- | --- |
| Platform `deployment/tasks/ManagedTaskCompiler.java` and `deployment/specialist/WorkflowAssistanceCompiler.java` | Produce `SpecialistPromptProfile` resources and hashed bundles. A task using `specialistRef` cannot override its instructions or capabilities. | Compose approved text into the owning definition before compilation. Do not inject skill fields into closed task schemas or override a referenced specialist. Show other consumers before changing a shared profile. |
| Runtime `tasks/ManagedTasksBundle.java` and `workflow/WorkflowAssistanceBundle.java` | Verify hashes and allowed fields; the workflow compares loaded specialist instructions with the compiled overlay. | Keep native bundles intact. Hold the release-to-skill mapping in Platform. An instruction hash proves content was loaded, not that it reached the provider. |
| Framework `SpecialistPromptProfileRegistry`, `DefaultSpecialistManifestCompiler`, `SpecialistInstructions`, `DefaultAIExecutionGateway` | Resolve prompt references into specialist instructions independently of execution capabilities. The gateway passes rendered specialist instructions into orchestration. | Reuse these contracts first. Prove actual provider delivery for each supported mode; no provider SDK, business skill registry or file installer belongs in core. |
| ProdUS `review/ReviewSkill.java`, `EvidenceAppServer.java`, `SecurityDetail.java` | Install one packaged, digest-checked reporting profile. Saved security detail explicitly selects it, verifies activation and supplies bounded guidance. | Retain this narrow metadata-only profile. It is not the upstream discovery package and cannot be used for source review. |
| ProdUS `review/RepositorySession.java`, `RepositoryTurn.java` | Prepares a session home but sends text-only turns. The restricted relay reconstructs provider input, instructions, tool list and schema. | Installing files or changing only the Codex turn is insufficient. Change phase selection **and** the relay; prove positive delivery and negative isolation. |
| ProdUS `ReviewGrants.resolve`, `ReviewProperties.pilotScope`, `ReviewRuntimeClient.target`, `OwnerReviewStore.ownerGrant` | Approval snapshots cover evidence and scope, not an explicit method digest. The target includes scope hashes and is checked even on old report reads. | Bind new methodology separately to new grants. Changing the existing target hash to version a method could hide historical reports. |

**Measured publication constraint (source calculation, not a deployed test):** the inline task editor/compiler accepts up to 8,000 instruction characters, but the Framework limits the final constraints and output contract to 8,000 characters **each**. The current compiler appends 336 characters for a read-only task, leaving at most 7,664 for its base instructions, separators and method together. It prefixes the serialized output schema with 60 characters. Validate the final strings, not those estimates. Count actual UTF-8 bundle bytes as well. A valid standalone skill can still be too large. Reject an incompatible binding before publish with the measured excess; never truncate policy, evidence rules or output requirements.

## 3. Proposed private task contract

Configure these four **new** task codes in the existing Brain. Keep prompts, schema versions and approved model settings in the Brain release. Keep product rules, access checks, financial arithmetic and action implementations in ProdUS. Do not copy the business instructions into worker prompts or create an independent provider client for the journey.

| Code | Input in addition to the current decision | Return a constrained result | First consumer |
| --- | --- | --- | --- |
| `journey-next` | Available capability IDs, unresolved questions, evidence references, recent effects, limits | Next permitted action, rationale, affected decision, supporting/contrary references, material unknown or one question | J1. Focus on the next commitment, not an assumed stage sequence. |
| `journey-experiment` | Buyer, offer, current alternative, permitted comparisons and owner constraints | Test draft with target population, channel, metric, denominator, threshold, time/effort limit, fallback and brief | J2. Owner approves criteria before testing. |
| `journey-interpret` | Frozen criteria, comparable observations, scenarios, actual worker or expert returns | Supporting facts, contrary evidence, assumptions, gaps, suggested decision and next action | J2/J4/J5. No fabricated outcomes or auto-approval. |
| `journey-plan` | Accepted scope, candidate findings, existing workspace state, service IDs, real offer references and exclusions | Proposed steps with dependency references, operation kind, requested inputs, proof required and unresolved choices | J3. ProdUS generates the real effect preview and prices; a proposal grants no authority. |

Do not run all four tasks on every visit. Reuse a current result when the authorized inputs have not changed. The recommendation may select another supported operation within the same explicitly funded interaction. ProdUS dispatches only a registered operation and persists the result. Do not duplicate the AI planner in a fixed sequence, match phrases or ask the user to repair internal instructions.

**Initial interaction bound for qualification:** one requested decision and at most one additional preparation task within the admitted cost, with no recursive self-invocation. Stop at a useful saved draft, a missing material fact, owner approval, changed scope, insufficient funds or a non-recoverable failure. No progress ends this interaction; a later event can re-enter with current state. Use the existing autonomous worker for deeper review. This bound applies to short journey tasks, not to reducing the existing manager's review limits.

### Wire contract and authority

- ProdUS authenticates the owner, resolves the selected product or private idea draft and authorizes evidence before calling Runtime. Use a short-lived trusted backend assertion; never reuse a worker or authoring scope for a journey task. Bind exact customer, tenant, deployment and purpose. Do not rely on a user-supplied product ID. Keep signing material in protected backend storage.
- Existing `GET /api/tasks/v1/tasks` lists only readable entries. Existing `POST /api/tasks/v1/tasks/{taskCode}/execute` takes `{input, correlationId}`, requires `task:<code>:execute` and accepts `If-Match` for the quoted applied configuration version. **Require it in the ProdUS client.** The Runtime precondition is optional for other clients. Keep `task:<code>:confirm` and all worker actions out of the journey caller.
- The existing action decision route is `POST /api/tasks/v1/tasks/{taskCode}/action-proposals/{receiptId}/decisions`. Do not use it for a ProdUS plan acceptance: a single tool confirmation is not authority for a multi-record commercial commitment. Unexpected confirmation/review responses from a read-only task are configuration drift, not invitations to auto-confirm.
- Existing review path: `/api/worker-runs/v1/runs` with result, events, input and cancel subroutes. Reuse the approved owner review service, idempotency and command receipts; never let the model submit arbitrary job IDs, target URLs or tokens. Do not authorize source through a saved-evidence grant.
- Keep the catalogue within 16 tasks and 65,536 compiled bytes; each inline task has 5–120 seconds and 128–4,096 output tokens. Runtime limits input/output bytes to 65,536; generated specialist input/output character limits are also 32,000. Use the smaller effective bound including wrappers. Pass small scoped projections and stable references. Do not silently truncate critical contrary evidence. The local probe did not qualify final schema sizes.

### Minimal message shapes (proposal, not existing API fields)

These fields are inside the ProdUS adapter, not new top-level Runtime parameters. Schemas should be small and versioned. This is an illustration, not a mandatory role or product taxonomy.

~~~json
{
  "input": {
    "contract": "journey.v1",
    "decisionRef": "decision-17",
    "goal": "Can I invite twenty studios?",
    "scope": {"audience": "design studios", "volume": 20},
    "available": ["prepare-operating-test", "request-evidence"],
    "facts": [
      {"ref": "hours-1", "kind": "owner-reported", "hoursAvailable": 12},
      {"ref": "scenario-4", "kind": "calculated", "hoursRequired": 19}
    ],
    "lastEffects": []
  },
  "correlationId": "journey-17-attempt-1"
}
~~~

~~~json
{
  "nextAction": "prepare-operating-test",
  "why": "The expected workload exceeds available time by seven hours.",
  "evidenceRefs": ["hours-1", "scenario-4"],
  "unknowns": ["Support time during a busy week"],
  "suggestedOutcome": "Measure support time before expanding."
}
~~~

The adapter resolves references only against the authorized input snapshot. Keep authoritative identity, approval, recipients, budget, item IDs and expected versions outside model control. The LLM chooses among offered operations, including a request for evidence. Ambiguous rationale or a missing optional explanation may be displayed as uncertainty. An unrecognized operation, untrusted target, out-of-scope reference, invalid required input or revoked permission cannot trigger a write. Do not treat the words "approved" or "fixed" as an instruction.

## 4. Execution and recovery

For J1–J3 implement a small ProdUS journey coordinator around existing domain services. Do not build another generalized automation platform, generic HTTP executor or independent retry engine.

1. **Persist intent before any call.** Claim the owner/draft-or-product, decision version, task code, event and input snapshot once. Use an outbox for external calls. Store a unique interaction key before dispatch. Restrict the claim to one active caller and retain a safe cost reservation. A lookup or page render has no effect.
2. **Validate the outcome.** Require a successful typed result, matching release and authorized references. `INPUT_REQUIRED` saves a meaningful question. An expired version requires reloading scope and preparing a new preview. A budget rejection stops the attempt. A malformed or partial result preserves evidence and exposes the gap. No hidden fallback model or duplicate charge.
3. **Resolve effects on the server.** Compute amounts, scope, links, module dependencies, selections, recipients and record versions. A consented draft save may occur immediately. For a commitment, present an immutable effect preview and bind approval to the exact selected subset. Changing scope, cost, target or audience invalidates affected authorization. Use one explicit internal batch where safe, not a stream of model confirmations.
4. **Apply with exact identity.** Recheck the current actor and permission for every step. New code must share the same domain services as manual users, not call controller methods with a fabricated principal. Enforce operation enums, not string fragments. For a workspace service use explicit `NONE` / `SELECTED` / `ALL_REVIEWED` semantics. For NONE send `addMatchingFindings=false`. Expand an approved all-set into frozen IDs; reject missing, added or excluded IDs. At `WorkspaceController.java:685`, an empty list currently means all candidates.
5. **Read back and reconcile.** Command IDs bind approval, step and target. One protective unique constraint and an atomic receipt per effect prevent replay. A timeout with uncertain effect must reconcile by command ID or stop for operator review. The managed-task endpoint generates a fresh run ID per invocation: do not blindly retry a lost response, even for read-only model calls. Preserve ambiguity in cost accounting.
6. **Re-enter with the right facts.** Store the outcome separately from any subsequent explanation. If interpretation fails after an action succeeded, show the saved action and recover only the interpretation. Coalesce repeated incoming events. Expert response, accepted result, new commit or changed workload can trigger reevaluation under an active grant. Otherwise mark the decision due and wait for the owner. No idle model polling.

## 5. Change allocation and gates

### Reusable skills: one source, two execution paths

Follow the joint catalogue and fixture D. A skill defines a **method**, not a new model, permission, tool or specialist. ProdUS authors the business methods. Platform reviews and binds immutable versions to a Brain. The manager decides the objective and next permitted action. The existing executor enforces scope. ProdUS remains the authority for business facts, consent, costs and effects.

**Source location:** ProdUS commit `dc9a331` adds four text-only draft methods at `AI-Skills/<name>/SKILL.md` as ordinary tracked files, not a separate repository or submodule. Read `AI-Skills/catalog.json` from the reviewed ProdUS build revision, never from the repository under review. Its bindings are proposals, not grants. The upstream security entry is a reference only, pinned to `Loom-AI-Labs/Security-Risk-Scanner` v0.1.0 commit `bdcbfdfb3a80b733e07b2d6db4b84105ebd5a653`. Do not ship, fetch or activate that package in place of the restricted saved-detail profile.

#### J0: package and release contract

1. **Source and review.** Use the [Agent Skills specification](https://agentskills.io/specification) for portable `SKILL.md` instructions and [explicit Codex activation](https://learn.chatgpt.com/docs/build-skills) where supported. Keep release metadata separate from the portable format. Start with a reviewed, source-controlled catalogue and a deterministic build, not a new service or public Marketplace type. One source produces the bounded task text and worker resources. Verify licence, authorship, dependency digests and scope. Do not package customer data, credentials, repository-supplied instructions, test answers or executable hooks. No arbitrary downloads or script execution.
2. **Platform ownership.** Add a versioned catalogue and Brain draft bindings in Platform. Separate publish authority from the ability to select an approved version. Check tenant visibility, Brain administrator or active delegation, supported target, required capabilities and policy on save, import and publication. A skill can narrow usage but cannot enable a provider, grant a tool, increase a budget or satisfy confirmation. Treat an unsupported capability as unavailable; never silently install it. Do not import another customer's private package or trust unrestricted user text as a system instruction.
3. **Compile and freeze.** Resolve exact versions before the existing compilers. Keep authored instructions separate from generated content to prevent duplication on re-save, export or republish. Include only reviewed text and explicitly selected bounded references in fixed order. Reject missing dependencies, conflicting bindings, duplicate or unsafe paths and digest mismatches. Bind the canonical method map into the immutable Platform release record alongside generated bundle hashes; include worker-only changes in the release diff even if the prompt is unchanged. No floating version, live registry lookup or global install during a run.
4. **Verify and activate.** Compare the applied release, task/workflow hashes and expected worker method map against the actual loaded deployment and worker readiness before opening admission. Keep the previous verified combination for rollback. A mismatch blocks the affected assisted operation before provider spend, not unrelated manual work. A Brain with no bindings must retain its existing compiled behaviour. Export/import preserves exact pins and attribution, rechecks destination authority and reports missing dependencies before activation.

Minimum logical records, **not** new fields on the current Runtime wire:

| Record | Fields and rule |
| --- | --- |
| Approved method version | Publisher/visibility, name, immutable version, package digest including referenced files, compatible executors, supported input/output contract, required capabilities, evaluation result and approval state. A changed byte requires a new version. |
| Release binding | Brain release, target kind and exact task/profile or accepted review phase, approved method version and digest, ordered reference set, rendered content digest and compiled bundle or worker map digest. Rollback restores the matching set, not a newly resolved version. |
| Invocation evidence | Authorized decision/run, release, task or accepted topic, resolved version and digest, executor, delivery state, outcome, cost and duration. Distinguish selected, loaded, supplied, completed and accepted. Never infer use from an LLM assertion. Keep prompt text, internal keys and raw customer evidence out of telemetry. |

#### J1–J5: task and review bindings

| Binding | Execution and limits |
| --- | --- |
| `journey-next` and `journey-experiment` | Keep the base decision and test contracts. Later add only compact, relevant discovery or test-design guidance. A skill must not turn a proposal into an automatic action. |
| `journey-interpret` → `market-fit-assessment` | First business proof using the buyer experiment snapshot. Return scoped conclusions and contrary evidence under the existing proposed schema. Do not apply buyer criteria to operations or technical proof. |
| `journey-plan` → `remediation-planning` | First planning proof using accepted findings. Propose a selected subset, ordering and verification. No direct worker calls, workspace writes or hidden paid review. |
| Approved SOURCE topic PERFORMANCE or RELIABILITY | Select `performance-review` or `reliability-review` respectively from the accepted phase, not the previous answer, turn count or a model-supplied name. OVERVIEW retains the existing orientation brief. Use the same approved thread, tools and limits. |
| Saved security detail | Only the restricted `security-risk-review` profile, never repository tools or source methods. Keep other saved-evidence reviews independent. Remediation planning is a subsequent owner-authorized decision, not another source review. |

**One effective method per target initially.** Bind the two business methods to narrowly scoped task definitions for qualification. A static overlay affects every invocation of its definition. Before reusing a task for unlike decisions, separate the typed task variants with distinct codes and scopes within the existing limits, or keep the generic task unbound until a narrower variant is available. Resolve the code from the authorized operation and decision type. For an ambiguous goal let the Brain propose a supported action; never route by matching words. Never accept arbitrary skill text or file paths in `taskInput`. Do not load the entire library into each prompt or run all methods as a pipeline. Check both task-count and total-byte limits before expanding.

**ProdUS source worker changes:**

- Replace the single hard-coded installer for new source phases with a verified, build-packaged set of approved resources. Retain the existing restricted edition for saved detail. Do not inherit the operator's personal skills or the target repository's instructions. Verify the accepted topic, allowed scope and installed bytes on start and resume. Keep one thread; never create a replacement thread to bypass a failed resume.
- In `RepositorySession`, select the exact approved skill for that turn. In `RepositoryTurn`, validate activation and supply the canonical method exactly once in each applicable reconstructed provider request. Keep the manager's short objective and the worker's tool, privacy, citation, formatting and safety rules separate. Do not forward the raw CLI environment. Do not repeat a prior phase's method in history. A wording repair gets no new reads or expanded authority. Measure bytes and tokens over the entire turn, including repeated tool calls.
- Persist the approved method-map digest alongside **new** review grants and include it in their snapshot calculation and verification. Bind the job to that immutable map. Prove the API, deployed Brain and worker agree before accepting a start. Keep `pilotScope`, historical target identity, existing signed `snapshotRef` field and the four external commands intact. Never derive the map from current defaults on resume. Old reports remain readable under their original owner and retention checks; archived grants never authorize new execution. Drain outstanding work before replacing a required map, or block the change. A revoked method stops further calls without deleting records or resetting usage.

**Console and portability:** In the existing Brain task and specialist editors, offer a reviewed method selector with purpose, current version, compatible inputs, required capabilities, size and affected consumers. Use Updates for version diffs and approval, including effective worker phases, and show verified versus pending deployment. Reuse existing draft APIs and access checks. Do not create a second manager editor, general upload surface or customer-wide redesign. Keep the ProdUS customer experience outcome-led. An external compatible assistant may consume the portable folder; it does not inherit LoomAI credentials, actions or approval rights. Certify each adapter separately.

#### Framework and Runtime decision

| Scope | Change now in the implementation plan | Change only if demonstrated |
| --- | --- | --- |
| Platform and Console | Add reviewed package resolution, draft bindings, effective-size checks, immutable publication records, change preview, activation checks and trace correlation. Use the existing task/profile compilers. | Broaden distribution or add guided authoring after the catalogue proves useful across products. |
| Private Runtime | Reuse hash-verified native resources and current endpoints. Correlate release, execution ID and method binding. Verify delivery through a controlled provider capture. | Add a generic, content-free delivery marker at the adapter if present traces cannot show effective delivery. Add a task/operation funding control if required by the budget gate below. |
| Open-source AI Fabric | No mandatory release for static skills. Add regression coverage for compiled overlays, scope, schema, limits, repair and resume. Do not teach core about ProdUS, Codex folders or market fit. | If measured task proliferation, context size or per-turn selection defeats static binding, propose a generic resolver for trusted precompiled references, not package download. Require an allowed reference, pinned version/digest, execution context, remaining size budget and non-sensitive provenance. Intersect capabilities, preserve checkpoint identity and test simultaneous tenants, revocation and retries. Qualify with a product-neutral failing test before changing core. |
| ProdUS | Author and evaluate methods, pin the grant snapshot, activate Codex per phase, verify the relay, persist results and keep manual controls. | Extend the signed protocol only if the existing snapshot and release binding cannot be verified end to end. No new MCP operation or separate Brain is justified by skills alone. |

### Mandatory before activation

- **ProdUS:** implement the owner-bound context adapter and action/approval records, service-level execution and verification, truthful discovery, capability filtering, independent journey admission, next-action surface and manual paths. Own human offers, actual formulas and verification. Keep customer-facing JSON optional. Do not use one owner's quote or evidence for another.
- **LoomAI Platform:** start with four versioned, read-only task definitions using existing configuration, explicitly scoped credentials, release diff and rollback. Apply the additional release controls above before activating skill bindings. Add an automated fixture covering mixed task/worker compilation, publication and runtime startup, and validate that deployment checks include both capabilities. Enforce task/worker separation through effective action eligibility, not just instructions. Never expose worker commands as general journey tools.
- **Runtime and funding:** `budget/RuntimeBudgetBindingService.java:282–314` accounts managed-task ingress and worker starts through the same deployment-level interactive ledger. Per-owner ProdUS worker reservations are separate from that ledger. A task code, correlation ID or second caller does **not** create a separate provider allocation. The historic test allowance is not approval for a new run.
- **AI Fabric Framework:** retain `0.8.75` pending a demonstrated generic failure. Keep the current manager/worker release and independent permissions; no new planner, permanent agent memory or business-specific framework API.

**Budget gate.** Before any live call reserve separate approved headroom for the journey, preserving existing review starts, token capacity and spend. Admit a bounded task only if the server can guarantee the remaining reserved review capacity even with concurrent calls and incomplete settlement. A local forecast or counter alone is insufficient. Prove single admission authority for all spend paths and enforce worst-case reservations atomically, or add a generic task/operation sublimit in the Platform-managed Runtime budget layer. The latter is required if isolation cannot otherwise be proven. Enforce both child and deployment ceilings before the provider call, settle once, retain outstanding reservations and deny unknown state. Do not enlarge existing allowances or reset recorded spend.

### Change only if the integrated test demonstrates a gap

| Finding | Smallest acceptable response |
| --- | --- |
| Mixed release cannot publish, load or keep separate scopes | Fix the generic Platform compiler, capability verification or Runtime registry at the failing boundary. Preserve reviewed worker pins. Never drop the worker for convenience. |
| Product action discovery can grant a task access to reserved review commands | Exclude the bound commands in task authoring, compilation and execution; add negative tests. Do not rely on the model to avoid them. |
| No safe reconciliation after a lost paid-task response | Block automatic replay. Add caller-bound idempotency and receipt/status lookup to the Runtime task ingress if automatic paid recovery becomes a requirement. Keep product receipts distinct. |
| New business research requires a provider | Use manual dated sources first. Add an explicitly approved read-only connector, controlled egress, cost ceiling, provenance and a clear unavailable state before enabling research. |
| A future use case needs a manager to delegate inside an external-worker goal | Separate change proposal with tests for authority intersection, call budgets, checkpoints and event correlation. Current worker mode rejects this combination. Do not enable it just to add more agents. |
| Reproducible defect in core checkpointing, delegation, execution or shared budget primitives | Supply a product-neutral failing test, patch the owning module, publish a new immutable version only after approval and rerun review regressions. Do not change core for product policy. |

## 6. Validation record and first release checklist

**Executed locally, 20 December 2026, offline Maven / JDK 21.** These are existing component tests, not tests of a completed journey. No live customer operation, provider call or deployment was requested.

| Checkout | Focused test classes | Passed |
| --- | --- | ---: |
| ProdUS `fbc28b6` | AiAssistedProductCreationServiceTest, ReviewAllowanceTest, ReviewRuntimeClientTest, ReviewArchiveTest, ConnectedRepositoriesTest, ReviewRepositoryTurnTest | 58 |
| Platform backend `3095a2430` | ManagedTaskCompilerTest, ManagedTaskResourceServiceTest, ManagedTaskOperationsServiceTest, ExternalWorkerBindingTest, WorkflowAssistanceCompilerTest, ExternalWorkerSecretsTest | 61 |
| Runtime `3095a2430` | ManagedTasksBundleTest, ManagedTaskServiceTest, ManagedTaskWebTest, WorkflowAssistanceBundleTest, WorkerEventsTest, RuntimeManagedTaskBudgetTest, WorkerJourneyTest | 73 |
| Framework `a80b947a` | BoundedWorkflowRunnerTest, GoalWorkflowRunnerTest, BoundedWorkflowStepTest | 57 |

**249 tests passed, zero skipped.** Reproduce per module using `mvn -o -f <module>/pom.xml -Dtest=<comma-separated class names> test` with dependencies cached. Modules respectively: `backend`, `Platfrom/backend`, `ai-infrastructure-module/ai-fabric-runtime` and Framework `ai-infrastructure-module/ai-fabric-core`.

**Additional local compatibility check.** In a temporary probe use `ExternalWorkerBindingTest`'s synthetic worker and authority. Add the four proposed task codes, each with a minimal one-field JSON input and output, 45-second deadline, 1,024 tokens, no actions or vector spaces. Compile tasks before the workflow, check the task hash and unchanged worker bundle, and require both `managed-intelligence-tasks` and `external-worker-runs-v1` in the capability set. Pass the result to Runtime using its own dependencies. Construct both bundles and load them through `SpecialistAssistanceConfiguration` and the official Framework loader. Observed: four worker pins, five manager operations including the native proposal, four tasks, five specialist manifests, zero loader diagnostics. Keep backend and Runtime classpaths separate; their schema-library versions are not interchangeable.

**At baseline:** the temporary check did not exercise the final contracts, mixed dispatch or spending isolation. The permanent J0 suite and remaining live gates are recorded above.

### Required disconnected qualification (fixture C)

**Release gate, not yet verified.** Follow fixture C in the joint plan. Start the failure checks at J0, extend them with each package and require the complete manual journey before enabling the release. Use an isolated test deployment and simulated failures, not a network outage on a shared environment.

| Test condition | Required evidence |
| --- | --- |
| Cold start without AI credentials; block LoomAI and provider traffic | ProdUS starts and sign-in works. Complete the manual journey on desktop and mobile. Verify persisted decisions, calculations, proof and permissions after reload. Record zero attempted model or LoomAI calls, AI reservations and charges on the manual path. |
| Disable assistance for one owner; separately simulate timeout, unavailable provider and exhausted allowance | Only AI operations become unavailable. Other owners retain their settings. Existing evidence and manual operations remain accessible under normal permissions. A missing AI check never becomes a pass. |
| Return malformed, incomplete, outdated and well-formed but wrong proposals | Confirm invalid or outdated results cannot change accepted facts. Demonstrate selective edits, rejection, manual continuation and reversible draft restoration. No unapproved effect or loss of owner edits. |
| Lose an acknowledgement, then retry from the manual UI | Reconcile the same approved effect by command ID. Show at most one receipt and effect, no duplicate charge and no block on unrelated work. If unresolved, keep the affected operation pending review. |
| Reconnect after manual edits and a permission change | Reload causes no new AI work. An explicit request uses current facts and permissions. Revoked access, old approvals and rejected actions stay inactive. |

Attach redacted test results, outbound request counts, before/after usage totals and saved record or receipt references to the release decision. Passing assisted fixtures A and B does not waive C. A failure blocks activation; if already enabled, disable new assisted work while preserving manual access and reconciling accepted commands.

### Required skill qualification (fixture D)

**Draft checks, 20 December 2026.** All four 0.1.0 manifests passed format validation and the offline catalogue check. Independent assistant trials used the twelve synthetic scenarios from `AI-Skills/evaluations/cases.json` without their scoring criteria. Manual comparison found the intended distinctions in all four areas: distinct paying buyers versus subscriptions, batching versus late pagination, protected local replay versus ambiguous external delivery, and reuse of existing work versus excluded scope. These are qualitative examples, not a controlled comparison, a live worker run or evidence of provider delivery. Repeat from the ProdUS root with `node AI-Skills/check.mjs --inputs` to obtain blind inputs only.

**Fixture D remains an activation gate.** The permanent tests add package, authority, delivery and accounting coverage to the earlier baseline. Repeat the checks for each enabled method or executor; a recording provider cannot prove answer quality:

1. **Package and publish:** exercise missing or modified content, conflicting owners, unapproved imports, unsupported resources, exact limit and one character/byte over, repeated compilation and clean unbound output. Validate the resulting bundles with the real Framework loader. Check version-only and worker-only diffs.
2. **Effective delivery:** use a synthetic recording provider, distinctive non-secret fixture content and a real adapter path. Inspect final requests for task, overview, each source phase, repair, resumed turn and saved detail. Verify the intended method once where applicable, no stale or unrelated guidance, no cross-owner data, no new tools or provider calls. Production telemetry must not retain request bodies.
3. **Authority and continuity:** reject mismatched map, tampered snapshot, revoked access, stale approval or a forged topic before use. Reopen historical reports after upgrade and rollback. Preserve scope, charges, receipts and manual fixture C. Verify pending work is drained or stays pinned, never migrated mid-review.
4. **Quality:** compare baseline and candidate on the same cases, model, evidence, permissions and budgets. Include a no-purchase case, incomplete or contrary evidence, a performance false alarm, a failed-write recovery case and a rejected remediation plan. Score grounding, contrary evidence, correct uncertainty, actionable next step, unsupported conclusions and coverage. Record completion rate, edits, elapsed time, tokens and cost per useful outcome. Review differences with the domain owner. Do not promote on polished phrasing alone.
5. **Adoption:** require all isolation, delivery, accounting and rollback checks to pass. Agree quality and cost tolerances before comparison; reject regressions outside them. Reuse the same package in a second compatible assistant before claiming cross-tool support. No live qualification, new spending or release is authorized by this plan.

### Go/no-go

1. **J0:** compare worker hashes and action visibility before and after. Release verification must reject schema drift, cross-owner reads, stale assertions, expired consent, access to worker tools through journey tasks and concurrent overspend. Exercise task and worker requests in both orders, simultaneously and after restart. Verify no new scope for the worker.
2. **J1/J2:** run the no-repository fixture with positive, negative and incomplete results; exercise unavailable research and human help. Check estimates against real offers. Validate privacy of the expert response, public preview and returned evidence.
3. **J3/J4:** replay a saved authorized review into a plan. Exercise denial, empty selection, a stale confirmation, lost acknowledgement, partial progress and retry. Require matching read-back IDs and no duplicate, charge or automatic review. Verify both existing worker paths separately. Retain real uncertainty in verification.
4. **J5/J6:** exercise stale evidence, changed revision, closed product and owner withdrawal. A missing check stays missing. Inspect cost and execution records against actual effects. Only separately approved synthetic owners and budget on the ProdUS demos target; no changes to shared staging.
5. **Stop and roll back** if isolation, evidence or cost checks fail. Disable new journey admission first. Drain/reconcile accepted work using the existing release fences. Keep compatible review configuration, return to the prior verified release if needed, preserve receipts, permissions, usage and data. Never reset a ledger, replace a failed outcome with success or silently grant additional capabilities.
