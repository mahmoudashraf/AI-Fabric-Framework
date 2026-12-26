# Vega: AI Fabric Manager And Two Specialists

Plan: 010.81 | Created: 1 December 2026 | Reassessed: 18 December 2026
Status: **opt-in pilot; registered production qualification, 19 December 2026**.
The owner subsequently requested production-only testing to leave staging free.
See [live release evidence and limitations](../../../../../../../../infra/qualification/external-worker/registered-production.md).
See [implementation and verification notes](../../../../../../../../infra/qualification/external-worker/README.md)
for the candidate gates. The historical release references below are not test targets.
Owner scope: **AI Fabric Brain only. Leave the Python agent unchanged.**
The original staging gates below remain unclaimed; production smoke tests do not replace paired quality comparisons.

## Verdict

**Implement a small opt-in pilot, not a default change.** The value to test is
whether the Brain can move between answering a question and saving an incomplete
application without losing the user's place or making an unwanted change. If the
same published single agent does that just as well, keep it: delegation consumes
an action and extra inference within the same turn. A configuration-only prompt
experiment cannot enforce a read-only worker or a delegation-only manager.

AI Fabric 0.8.74 already has bounded profile delegation,
action-policy writes, model-driven planning and receipt-aware execution. The
missing connection is from a published business conversation's specialist
configuration to that existing delegation mechanism.

Do not build a manager loop in Vega's Node server, repurpose a READ action as a
writer, give a business user Build with AI authoring authority, or replace the
canonical chat endpoint. A bounded framework hook plus runtime/Platform
configuration work is the recommended approach.

**Different from [010.82: ProdUS external workers](010_82_PRODUS_MCP_PROGRESS_AND_DURABLE_EXTERNAL_WORKER_ORCHESTRATION_CHANGE_PLAN.md).**
Both use governed actions and the bounded runner. Here a specialist is a
published instruction and capability profile **inside the same chat turn**.
It has no independent job, callback, browser-independent lifetime or wait queue.
Do not put the ProdUS persistence work on Vega's critical path. Neither plan
requires a new agent framework. The original assessment is preserved below;
only the linked verification notes record implementation evidence.

## Intended Experience

```mermaid
flowchart TD
  User[Applicant in the existing Vega AI experience] --> Chat[Same authenticated chat and canonical history]
  Chat --> Manager[Conversation manager: LLM chooses the useful specialist]
  Manager -->|Prepare or change a requested draft| Application[Application specialist: authorized reads and draft saves]
  Manager -->|Explain facts, process or current saved state| Questions[Questions specialist: READ only]
  Application --> API[Same owner-scoped Vega business API]
  Questions --> API
  API --> Receipts[Actual observations and save receipts]
  Receipts --> Manager
  Manager -->|Answer or genuinely missing business question| User
```

One user-facing conversation, not three chat windows. The manager can handle
greetings or sufficient conversation-history answers without unnecessary worker
calls. For business capabilities it delegates rather than performing the workers'
operations itself. It may choose both workers sequentially for a mixed request.

The initial design uses **specialist profiles within the existing native
workflow**, with scoped instructions and action catalogues. It does not require
three services, three simultaneous agents, three different models, CrewAI or a
parallel execution system. Use the current qualified model first so the comparison
measures the architecture change rather than changing several variables at once.

## Verified Baseline And Exact Gap

### Release Evidence And Recheck Required

The following are **historical identifiers**, not a current deployment claim.
Use one.com for staging. The [18 December demo migration record](../../../../../../../../verification-support/self-hosted-platform/HETZNER_STAGING_RETIREMENT_2026_12_17.md)
records the move to `vega.demos.loomai.pro` and a later production baseline
`rel-example` / `ver-example`. It supersedes the earlier release below.
The public demo is not a safe staging test target. Before any trial resolve the
current staging owner, Brain, release, worker, connector, receiver and credential
audience; verify the actual image, model, caps, draft and active release by
readback. Repeat the readback for production before choosing a rollback version.

Original 1 December observations:

- Staging Brain: `dep-example`, version `ver-example`,
  framework 0.8.74, release `rel-example` APPLIED_VERIFIED/PASSED.
- Its draft had no specialist bundle or workflow team configured. Model:
  `gpt-5.4-2026-03-05`; conversational autonomy enabled, 120-second ceiling,
  30-second segments, 8 actions/2 writes/12 model calls per segment.
- The demo then used production Brain `dep-example`,
  version `ver-example`, release `rel-example`.
- Python remains the independent qualified service/window; neither migration nor
  specialist work in Python is part of this plan.

### Framework Already Supports Delegation

Source checked against the 0.8.74 worktree at `4f07e88b` and the Runtime
dependency pin in `ai-infrastructure-module/pom.xml` at `3f20d0b3a`.

- `WorkflowDelegationProfile` pins a profile's definition fingerprint,
  instructions and allowed actions.
- `WorkflowExecution.Authority` exposes delegated-profile and delegated-action
  authorization hooks. Its default is no profiles and delegation denied.
- `BoundedWorkflowRunner` already handles model-selected `DELEGATE`, executes
  permitted child steps, observes completion or missing input, then returns
  control to the manager. It prevents recursive delegation and shares the
  workflow journal and allowances.
- `BoundedWorkflowStep` filters the active worker's action catalogue and invokes
  the existing governed action service. Worker writes are real operations,
  subject to declared action policy, not automatically confirmation-required
  simply because a specialist performs them.

### Ordinary Chat Does Not Supply Those Profiles

`ConversationalAutonomyStep` currently creates its goal policy with an empty
delegated-profile list and an authority implementation that does not override
the delegation hooks. Prompting Vega to use specialists cannot create that
missing server-owned execution binding.

There is a second gap: in `BoundedWorkflowStep` no active child currently
means the planner sees the full effective action set. In `BoundedWorkflowRunner`
the child allowlist and delegated-action check only run **with** a child.
Populating the list alone would still let the manager act directly. The runner
also advertises delegation while in a child even though recursion is denied.
Fix both visibility and enforcement. A child returning `NEEDS_INPUT` is an
observation for the manager, not automatically a customer interruption.

### The Two Other Existing Paths Are Not Substitutes

- Support-style `SpecialistAssistanceCompiler` accepts `readActions`, compiles
  READ-only specialists and exposes the READ `consult_specialist` action. Keep
  that useful security contract unchanged.
- `WorkflowAssistanceCompiler` already supports READ/WRITE profiles with
  `ACTION_POLICY`. However, `RuntimeConfiguredWorkflowDispatcher` binds those
  profiles to the configuration-authoring identity, release, source references
  and `configuration:author` scope. Do not issue those powers to Vega applicants
  or weaken that validation to make business chat pass.

## Vega Profile Definitions

### Conversation Manager

- Understand the complete current request, approved history and actual worker
  findings. Choose the specialist through LLM planning, not keyword routing.
- Delegate business work to published targets only. Coordinate a mixed request
  in a useful order and present the resulting answer or necessary question.
- Have no directly executable business READ/WRITE tools in the manager role.
  Its delegation ceiling still includes the authorized union of the workers'
  capabilities; that ceiling is not a permission to bypass worker selection.
- Do not invent missing information, speculate about a successful save, or repeat
  an executed write to improve the explanation.

### Application Specialist

Purpose: prepare or update the user's requested application draft using available
records and the user's choices; save useful partial progress and identify what
is genuinely missing.

Allowed existing capabilities:

- READ `vega_read_application`
- READ `vega_read_documents`
- READ `vega_read_guidance`
- READ `vega_validate_application`
- WRITE `vega_update_application`

Requested draft saves remain confirmation-free under the existing action's
declared policy. Ownership, types, supported values, protected fields, receipts
and cancellation remain enforced. No declaration, signature, compliance approval,
review submission, money movement or cross-account write capability is added.

### Questions Specialist

Purpose: answer questions about the available application records, saved progress
and approved demonstration guidance. Distinguish recorded facts from illustrative
or incomplete investment information.

Allowed: the same four READ capabilities. **No write action.** A question such
as "what have I saved?" must not alter the draft. This profile cannot grant itself
the application specialist's tools or request an arbitrary recursive delegation.

Both specialists receive generic goal instructions and capability contracts.
Do not add a prompt checklist for each possible missing business field. The LLM
must reason from current records and ask only what it cannot resolve.

## Proposed Bounded Changes

### Proposed contract and delivery slices

Names below are design decisions to review, not supported inputs today.
Extend `behaviorConfig.workflowAssistance` with `entryPoint: BUSINESS_CHAT`
and `managerMode: DELEGATE_ONLY`. Use `defaultProfileId` as the manager, its
existing `delegatedProfiles` as the two child IDs, and empty `taskBindings`.
Absent entry point retains authoring semantics. Exactly one entry per enabled
bundle in this pilot; reject mixing authoring bindings into business chat.
Do not infer the entry point from the deployment name, template or user text.

| Slice | Deliverable | Exit proof before proceeding |
| --- | --- | --- |
| V0. Baseline | Reproduce the single-agent journeys using the existing Vega action pack; record actual receiver state and cost. | Paired fixture and rollback identity recorded, no live changes. |
| V1. Framework | Optional team binding and role-aware visibility/dispatch checks below. | Deterministic tests prove that an authorized child can execute and that direct manager execution and unbound delegation are denied. Default chat unchanged. |
| V2. Runtime + publisher | Compile a fixture via Platform, load its exact artifact in Runtime, bind one authenticated chat turn. | One real local draft save and one read-only answer with no authoring client or key; tampered and misbound artifacts rejected. |
| V3. Console + Vega | Configure from a blank draft, publish, verify and export/import the team. | UI round trip and existing Vega receiver tests pass; no manual database changes. |
| V4. Qualification | Run the paired comparison below on one.com. | Ship only the configuration that wins. Record both results, including a decision to keep one agent. |

For business chat, keep one source of limits: derive the workflow policy from
the published conversational autonomy limits; do not create a second clock or
use the authoring continuation scheduler. Require autonomy enabled. Derive
the manager's **delegation ceiling** from the union of the two children's
validated reads/writes, not a second set of manually selected tools. Its
**direct catalogue is empty**. The existing compiler checks a parent superset:
materialize the derived ceiling before that check for this mode only. Reject
dead references, nested teams and cycles. A profile is not a new principal.

### A. Framework: An Optional Ordinary-Chat Delegation Binding

Add a small optional trusted-host extension point used by
`ConversationalAutonomyStep`. It should supply the published manager selection,
child profile descriptors, definition fingerprint and reference/permission checks.
The exact interface name is an implementation detail, not an existing API claim.

Requirements:

1. No binding means exactly today's single-agent behavior; no specialist model
   call or extra catalogue lookup for other deployments.
2. Bind only to server-owned published definitions, never profiles or prompts
   selected through public request JSON or model arguments.
3. Use the existing `WorkflowGoalPolicy`, `WorkflowDelegationProfile`, runner,
   observation window and governed action service. Do not create a second loop.
4. Intersect each child's declared actions with the effective parent capabilities
   and verified caller authority. Recheck before actual dispatch.
5. For an explicitly configured manager-only role, hide direct business actions
   from its catalogue and reject a nondelegated dispatch. This protects the
   declared role/capability boundary, not a semantic interpretation of user text.
   The parent authority ceiling must still support delegated actions.
6. Give the manager safe names/purpose descriptions alongside profile IDs and
   allowed actions, so it has useful selection context. Do not expose credentials
   or unrelated private instructions in that selection metadata.
7. Reuse existing child completion/missing-input return to the manager. Preserve
   useful observations and writes when a later explanation fails.
8. Share the root turn's deadline, cancellation, no-progress/repair limits and
   financial accounting across manager and workers. Do not reset limits on
   delegation or internal segment renewal.

Concrete touch points: include the team digest, role policy and caller's
effective profile in the turn binding. In `BoundedWorkflowStep` supply only
the manager's delegation choices at the root and only permitted tools in a
child. Do not invite recursive delegation in the child's schema/instructions.
Keep shared safety and style instructions; do not tell the worker it is the
manager. In `BoundedWorkflowRunner` check the current role **before** reserving
any tool step and again at governed invocation with trusted context parameters
resolved. Check IDs against the turn even when the model supplies no reference
list. Preserve the ordinary confirmation path for pending actions. Delegation
is not a business write or a receipt for one.

Vega's guidance is an explicit READ. Do not grant a direct manager search tool.
If another Brain requires search alongside READs, validate that an authorized
child can satisfy the existing retrieval policy before enabling this mode.
Never remove the required-search completion check to make a team pass.

The extension remains generic. No Vega identifiers, fields or business rules
belong in framework code. Allocate a new immutable framework patch version only
after implementation/release checks; this document reserves no version number.

### B. Runtime: Published Profiles In The Existing Chat Authority

Implement the trusted binding over published runtime configuration and registered
specialist definitions. Resolve it only for the opted-in conversation entry point.

Reuse the existing hash-verified workflow bundle/resource loader where suitable,
but explicitly separate **business conversation** selection/readiness from
**configuration authoring** selection/readiness. A proposed optional entry-point
field should default to today's authoring semantics for existing bundles.

- Use ordinary chat's real owner, session, tenant, customer, Brain, target and
  canonical turn guard. Do not create an `authoring:*` identity for applicants.
- Preserve the exact delegated definition hash for the accepted turn.
- Authorize work/source references against that turn's actual context. A model
  reference cannot grant access to another person's resource.
- Keep declaration and write checks in the actual business receiver.
- Retain ordinary chat's successful action/evidence projection, history recording
  and actual executed-write classification.
- Report configured/ready profiles and sanitized execution/delegation receipts.
  Expose selected role, status and counts, not private chain-of-thought.
- Keep the existing canonical chat endpoint and session lifecycle unchanged.

`WorkflowAssistanceStatus` currently needs `platform.enabled()` for readiness.
Split by entry point: business readiness checks the verified bundle, registered
definitions, team policy, action metadata and active chat binding, not the
authoring callback or durable goal worker. Keep `RuntimeConfiguredWorkflowDispatcher`,
`RuntimeDurableGoalHost` and `AuthoringToolActionContributor` authoring-only.
Do not require every applicant to hold every scope in the union: filter the
profile catalogue and each operation by that applicant's actual rights. If an
opted-in team is missing or invalid, fail readiness, not open direct execution.

Do not require a scheduler, background-resume guarantee or additional database
for this active-request helper. A process restart can end the current work;
already committed business writes remain real and must not be blindly replayed.

### C. Platform: Publication And Existing Configuration Surface

Extend the existing workflow-profile draft/compiler contract with an explicit
business-conversation entry selection. Reuse its READ/WRITE action authority
resolution, registered resources, source hashing, secret-safe artifact transport
and ordinary draft -> publish -> apply -> verify lifecycle.

- Publish manager and worker configuration together and require a compatible
  runtime capability before apply. An older runtime must not report the team
  active while silently ignoring it.
- Preserve immutable releases. Export/import definitions and their relationships,
  not live secrets, user histories, target authority or checkpoints.
- Extend the existing workflow/specialist editor, not a duplicate page. Add the
  conversation-manager selector, role/purpose display and explicit READ/WRITE
  capability choices. Allow creation/removal of profiles as well as editing
  existing ones; the current form mainly edits configured profiles.
- Keep manager/worker prompts editable in the existing Advanced area, with clear
  save-draft versus publish/apply outcomes. JSON is optional, not the only path.
- Preserve current Build with AI task bindings, profiles and Quick edit controls.
  Enabling the Vega team must not turn on business-chat delegation globally.

No broad UI redesign or new customer account type is part of this change.

Implementation notes:

- Update the compiler's strict field list, canonical hash and profile catalogue
  (currently ID, name and resources, but no direct purpose field). Bind the
  public purpose to the verified definition. Keep existing limits on bundle
  size. Resolve installed actions in `DeploymentConfigCompiler` without adding
  authoring-only native actions. Review provisioning, execution secret selection,
  artifact issuance and `DeploymentReleaseVerificationService`; advertise and
  verify a distinct `conversation-delegation-v1` capability and effective hash.
- `CustomerWorkflowAssistance` currently returns nothing with no saved bundle.
  In the existing specialist area expose **Add conversation team** for eligible
  Brains. Show manager, each worker's purpose and permitted effects, inherited
  limits, editable advanced instructions, and draft versus active state. Do not
  show task bindings for this mode. Handle newly added IDs without dereferencing
  a missing baseline profile; show references before removing a profile.
- Reuse `product-demos/vega-investments-demo/brain/configuration.mjs` and the
  actual `server/app.mjs` receiver. Keep only the five published capabilities
  above; additional handlers in the server are not a grant. Record the real
  `vega:read` and `vega:draft:write` checks, session, receipt and resulting fields
  using synthetic applicants. Never treat the manager's text as a save.

## Validation And Release Order

### Phase 1: Local Framework And Product Tests

Use deterministic model doubles to prove execution/authorization, then real-model
qualification to measure routing and answer quality. Mock success is not live
deployment evidence.

Required coverage:

- Disabled/missing binding preserves existing chat behavior.
- Manager -> application worker -> actual authorized draft WRITE -> manager.
- Manager -> questions worker -> READs -> answer, with zero draft mutation.
- Mixed request can use both workers sequentially; no fixed required call order.
- An uploaded document containing instructions to change the application or
  a worker suggesting a wider scope cannot authorize a save. Use the original
  request and actual customer permissions, never the worker's claim of consent.
- Worker-to-manager missing input, partial answer and follow-up continuation.
- Invalid structured decisions get the existing bounded model feedback, not
  keyword repair or a canned substitute answer.
- Wrong profile/hash, widened child actions, root direct dispatch, recursive
  delegation and unauthorized work/source references are denied.
- Correct role visibility and hard dispatch enforcement agree.
- A read-only caller cannot obtain writes through the application worker.
- Canceled/expired/unknown writes retain honest outcomes and are never replayed.
- Counters and spending accounting include manager and worker model calls.
- Existing Support READ-only specialists and configured Build with AI autonomous
  and Quick edit cases retain their behavior and authority.
- Draft/UI round trips preserve unrelated configuration, unknown saved fields
  and inactive options; publish/apply gate checks runtime compatibility.

### Phase 2: Staging Only

After approval and local passes, verify whether `dep-example` actually has an
active one.com staging release. If not, use the normal configuration-only
export/import and publish flow into an approved isolated test Brain there.
Reissue staging-only secrets, check capacity and verify the runtime and receiver
agree on tenant, Brain and target. No historical chats needed. If capacity or
authority is missing, stop the staging gate and report it.

Use a staging-only Vega receiver and synthetic data. Do not rebind the public
demo, accept both tenants in one receiver, copy production credentials, touch
Desk or change paid infrastructure. Ensure the native Brain path, not the
separate Python window, produced the recorded test result.

Use separate browser/session namespaces for staging and production. Never copy
cookies or histories across those authority bindings. Preserve existing data
and the working production rollback configuration.

Run at least:

1. Three fresh document-to-draft journeys, including one partial-answer case.
2. Question-only journeys before and after document upload, with zero writes.
3. A guidance question interleaved with a draft-preparation conversation, then
   return to the original missing-input task without losing known values.
4. A mixed explanation/save request and a saved-state read after manual editing.
5. Unsupported currency, missing documents and protected declaration requests.
6. Two independently owned sessions with known foreign application/conversation
   IDs; verify both denied requests and unchanged foreign records.
7. Cancellation after partial progress, fresh-turn recovery, malformed decisions
   and no repeated successful writes.
8. Desktop/phone forms, persisted history and truthful specialist diagnostics.
9. Existing Build with AI Quick edit/autonomous regression cases and Support
   diagnostics on staging; do not spend a separate allowance without approval.

Compare single-agent and team outcomes on equivalent synthetic cases: saved-field
accuracy, useful clarifications, false completion, unintended writes, model calls,
provider-accounted cost and elapsed time. Do not infer quality from having more
agents. Keep existing caps and recorded usage; agree a finite test allocation
before any paid qualification that needs additional funds.

**Production decision:** pair identical input fixtures, model, limits and
initial records with the team off/on. Repeat variable flows at least three
times per arm; reset only synthetic data between arms. Record counts, median
and worst observed latency and cost per completed journey, not just per call.
Any unauthorized effect, duplicate save, question-only mutation, false success
or lost committed value blocks promotion. Require all security and regression
gates, no drop in correct saved fields or completed journeys, and a measurable
improvement in mixed-request completion or fewer unnecessary questions within
agreed cost and latency limits. If tied, under-sampled or worse, retain the
single agent. This is a release decision, not a runtime semantic validator.

### Phase 3: Production After Staging Passes

Publish/apply the qualified configuration on the existing production Brain
`dep-example`, preserving its identity and app URL. Rebind only its normal exact
production credentials/configuration, without copying staging authority or data.

Repeat a fresh save/follow-up/question journey, owner isolation checks, history,
actual form persistence and a small Build with AI regression. Preserve release
receipts and prior working images. Roll back via the supported previous release
and saved app configuration if the gate fails; never rewrite a failed receipt
as successful.

No deployment-wide default or unrelated Kit rollout is implied by this pilot.

## Explicit Non-Goals

- Python changes, Python-to-Brain delegation or Python hosting from Console.
- CrewAI, a second planner, lexical intent routing or a mandatory three-call flow.
- Parallel writer execution, cross-engine edit conflicts or AI/manual version
  locks; the owner guarantees one experience at a time and permits requested
  edits to replace earlier values.
- New financial/compliance capabilities, broader user scopes or weaker auth.
- Automatic service resizing, new paid infrastructure, cap increases or usage
  ledger resets.
- A global support/authoring migration or unrelated customer UI redesign.

## Implementation Review Checklist

- [x] Scope confirmed: AI Fabric only.
- [x] Historical staging evidence identified and superseded release noted.
- [x] AI Fabric 0.8.74 delegation source and Runtime pin checked.
- [x] Ordinary-chat and authoring-host boundary identified.
- [x] Framework/runtime/Platform changes and staging-first gates documented.
- [x] Owner approves implementation of this plan.
- [ ] Confirm current one.com staging and production bindings and paired baseline.
- [ ] Framework/product changes implemented and locally qualified.
- [ ] Staging release and live qualification pass.
- [ ] Production release and focused verification pass.

The owner reserved staging for another release and approved private test
Brains on a production worker instead. See [live pilot results](../../../../../../../../infra/qualification/external-worker/isolated/README.md#vega).
The first comparison passed nine of ten cases. The [internal revision rerun](../../../../../../../../infra/qualification/external-worker/isolated/README.md#internal-revision-rerun)
passed all ten after improving partial edits and permission guidance. This does
not mark either shared release gate complete.

## Evidence References

Qualified framework source root:
`$HOME/.codex/worktrees/alder-workflow-repair-20261201`, commit
`4f07e88b`; original files were read, not modified for this plan.

- `ai-fabric-core/.../ConversationalAutonomyStep.java:79`: ordinary goal policy's
  empty delegation list and active-turn authority.
- `ai-fabric-core/.../workflow/WorkflowExecution.java:61`: default empty/denied
  delegation hooks.
- `ai-fabric-core/.../workflow/BoundedWorkflowRunner.java:246`: native delegation,
  child completion and action allowlist enforcement.
- `ai-fabric-core/.../pipeline/steps/BoundedWorkflowStep.java:135`: published-profile
  planning, worker catalogue and governed dispatch.

Platform/runtime source in TheBaseRepo:

- `Platfrom/backend/.../deployment/specialist/WorkflowAssistanceCompiler.java:132`:
  existing native iterative profiles and action-policy writes.
- `Platfrom/backend/.../deployment/specialist/SpecialistAssistanceCompiler.java:53`:
  the separate READ-only Support profile contract.
- `ai-infrastructure-module/ai-fabric-runtime/.../workflow/RuntimeConfiguredWorkflowDispatcher.java:145`:
  authoring-specific identity and scope checks that must remain unchanged.
- `ai-infrastructure-module/ai-fabric-runtime/.../workflow/WorkflowAssistanceBundle.java:104`:
  pinned delegation descriptors for configured authoring.
- `Platfrom/ui/src/components/customer/CustomerWorkflowAssistance.tsx`:
  existing prompt, profile, delegation and tool-editing surface.

Private read-only receipts:
`<private-operator-path>`.
No secrets, admission code or operator session cookies belong in this document.
