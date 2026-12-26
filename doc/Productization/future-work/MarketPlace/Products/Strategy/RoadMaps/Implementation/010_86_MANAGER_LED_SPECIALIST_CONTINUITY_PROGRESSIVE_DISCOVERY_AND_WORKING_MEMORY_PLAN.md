# 010.86 | Manager-led workflows, specialist continuity and selective context

**Status, 24 December 2026: deployed for Build with AI.** Framework 0.8.81 is live for this assistant on regular staging (`rel-example`) and production (`rel-example`). Other Brain definitions were not opted in. Quick edit improved in the matched staging comparison; Autonomous did not meet the latency goal. See the [release and measurement record](010_86_MANAGED_TEAM_QUALIFICATION.md) for the failed candidates, final checks, timings and limitations.
Scope: reusable AI Fabric capabilities, LoomAI runtime integration and Build with AI as the first adoption. Both Quick edit and Autonomous are in scope. This extends [010.85](010_85_BUILD_WITH_AI_SHARED_BRAIN_CAPABILITIES_AND_MIGRATION_PLAN.md) and reuses the team pattern in [010.81](010_81_VEGA_AI_FABRIC_CONVERSATIONAL_MANAGER_AND_SPECIALIST_CHANGE_PLAN.md).

**Review shortcuts:** [What gets deployed](#what-gets-deployed) | [Routing and manager review](#3-user-journey-and-routing-policy) | [Framework](#4-required-ai-fabric-framework-changes) | [Action discovery](#fw3-progressive-action-discovery) | [Runtime and Platform](#5-required-loomai-runtime-and-platform-changes) | [Draft filters](#what-areas-means) | [Call counts](#6-call-and-latency-budget) | [Verification](#8-verification-plan)

## 1. Decision summary

**The manager owns the user request and the only user-facing AI answer.** A specialist may be first to work on a follow-up. It cannot close the user's request. Skipping repeated selection must never skip final review.

| Decision for review | Recommendation | Why |
| --- | --- | --- |
| Selecting work | Manager chooses on first free-text request. A trusted command can nominate the first specialist. A valid prior specialist gets first refusal on a follow-up. | Avoid a separate classification call; no routing by words or page. |
| Reassignment | Specialist may return work to the manager. Only the manager can select another specialist. | No recursive delegation or silent authority expansion. |
| Completion | Manager compares the latest request, progress, receipts and remaining work, then either delegates again or writes the answer. | A successful tool or specialist is not proof of a fulfilled request. |
| Tool detail | Define actions once. Specialists reference names. Load public schemas from the deployed registry, inline for small sets or selectively for larger ones. | Do not add a model call or contact Console just to discover six small tools. |
| Draft detail | Fetch authorized sections and their dependencies on demand. Include achieved values in save receipts. | Do not send the whole Brain for a tone change. |
| Memory | Keep a compact, evidence-derived view within the work. Retain only a routing preference across completed requests by default. | Preserve useful facts without carrying stale data or permissions into a new turn. |
| Adoption | Use the configured Smart Brain, existing execution engine, conversation and Brain database. Publish an explicit managed-team policy. | No Platform AI loop, new service, extra database or mandatory external tool format. |

**Decision boundary:** Approve the framework contract and Platform scope design below before coding. Staging qualification precedes any production recommendation. Do not change unrelated Brains, their budgets or their published definitions as a side effect.

### What gets deployed

**Configure once, deploy the complete executable definition, show the model only the relevant public detail.** Progressive loading changes the prompt, not the release or its authority. Distinguish the Brain doing the work from the draft it may be editing.

| Boundary | Owns | Does not do |
| --- | --- | --- |
| Console UI | Edit an action once, assign it to specialists by name, send page/selection hints and display results. | Duplicate schemas in specialist prompts, infer intent from text or grant access. |
| Platform compiler at publication | Validate the profile references, access modes and delegation graph against installed capabilities. Pin the resulting team and action configuration to the release. | Turn a new draft edit into a live capability before publication and deployment. |
| Deployed Brain runtime | Load the published team, instructions, action registry and execution bindings. Resolve private inputs and credentials through existing trusted providers. | Fetch its own specialist definitions from the Console backend on every turn, or expose private execution settings to the LLM. |
| AI Fabric framework | Choose or continue a specialist, project eligible metadata from that local registry, manage evidence and return to the manager for final review. | Understand LoomAI draft field names or require a LoomAI API for ordinary discovery. |
| Console backend during Build with AI | Serve the target draft's current authorized settings, editing rules and save receipts via the existing authoring tools. | Supply the running assistant's own action catalogue or execute draft customer actions merely because they are visible. |

For example, the **Build with AI Brain** already has its API specialist and `authoring_get_context` when deployed. It uses that tool to read **Harbor's unpublished draft**. A new Harbor action is data to edit, not an action the assistant can invoke. Harbor's deployed Brain continues using its published release until explicitly upgraded. The same distinction applies when editing Harbor's specialist instructions.

**Example specialist profile** (existing configuration shape, one item in a business Brain's profiles):

~~~json
{
  "id": "subscription",
  "name": "Subscription specialist",
  "purpose": "Manage customer subscriptions",
  "instructions": "Check the current subscription and return verified outcomes to the manager.",
  "readActions": ["get_subscription", "get_available_plans"],
  "writeActions": ["cancel_subscription", "upgrade_subscription"]
}
~~~

The detailed parameter schema, validation, mappings, routing, confirmation requirements and evidence policy belong to the action and its trusted execution binding, not this profile. Two specialists can reference one action without copying its definition. Reject missing or misclassified references at publication. Never embed credential values in the profile. A full **public** schema is still a filtered view, not the complete private execution configuration.

## 2. Observed baseline and gaps

Source review: Platform checkout `d08fd5b29`, framework comparison checkout `102fe718`. Paths below are repository-relative or relative to the named module. This is not a claim that these commits run on every host. Check [working context](../../../../../../../../Final_Documentation/Development_Guides/LLM-guides/CODEX_WORKING_CONTEXT.md) and immutable release manifests before implementation.

| Layer | What exists | What is missing |
| --- | --- | --- |
| Console | `Platfrom/ui/src/assistant/scope.ts` maps pages to tasks, and includes task in session identity. | A stable, authorized multi-area Brain conversation independent of the current tab. |
| Platform | `ConfigurationAssistantService` reuses sessions by actor/resource/task. `AuthoringTaskIntent` checks section against task. `AuthoringBrainBindingService` selects a published profile by task. | Separate the session's authority from a page hint and a suggested starting profile. |
| Configuration | `ConfigurationAssistantTemplate` builds nine profiles. Only `setup` declares delegates. All receive the same four authoring reads; all but `guide` get update and undo. | Domain-specific visibility, scoped writes, purpose summaries and a manager that cannot call those tools itself. A profile name does not enforce field permissions. |
| Compiler | `deployment/specialist/WorkflowAssistanceCompiler` has a delegate-only business-chat manager. Authoring has different entry rules; delegated profiles are compiled with goals. | Managed authoring in either lifetime. Do not mark an authoring Brain as business chat to obtain this behavior. |
| Framework | `BoundedWorkflowRunner` and `WorkflowGoalProgress` retain an active delegate in a goal. A terminal specialist decision already hands control to the root. Nested delegation is denied. | Cross-request preference, explicit hand-back and request-bound delegation. Reuse root return, not a second manager. |
| Runtime | `RuntimeConfiguredWorkflowDispatcher.delegatedProfiles()` returns none without a goal. `AuthoringCompletionContract` distinguishes preview/check/save. Autonomous also checks current coverage. | Quick edit needs team execution without becoming a background job. Root review must see complete, role-safe evidence in both modes. |
| Context | `AuthoringDraftOperations.context` narrows Actions/Connections and Knowledge. Named action/route reads and selected documentation paging exist. `BoundedWorkflowStep` supplies public action metadata; `WorkflowObservationWindow` bounds older results. | Progressive schema and area discovery, a compact view that survives truncation, and authorized projection for each role. |

**Why this matters.** In the recorded staging Warm/Brief edit, Brief was already correct. The first result was 28,792 characters including 19,970 of contracts. After validation, the earlier result's 4,000-character projection omitted both presets. The check and save covered Warm only. The model fetched context twice more. This explains missing evidence, not the model's private reasoning. Six model calls, one write, zero repairs, 51.980 s observed client time. The same request previously took four calls and 42.534 s. A four-preset edit took four calls and 35.781 s. These are individual observations, not performance guarantees. The six-call run spent 20.541 s on 18 live permission renewals and 11.714 s on model calls. Optimize avoidable work, not permission enforcement.

**Code review starting points:** [Console scope](../../../../../../../../Platfrom/ui/src/assistant/scope.ts), [profile template](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/ConfigurationAssistantTemplate.java), [published task selection](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringBrainBindingService.java), [workflow compiler](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/specialist/WorkflowAssistanceCompiler.java), [context and receipts](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/assistant/AuthoringDraftOperations.java), [runtime team and authority](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/RuntimeConfiguredWorkflowDispatcher.java), [completion checks](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/workflow/AuthoringCompletionContract.java). Framework source is in the separate AI Fabric repository, primarily `ai-infrastructure-module/ai-fabric-core/src/main/java/ai/fabric/intent/orchestration/{workflow,pipeline/steps}`.

## 3. User journey and routing policy

~~~text
Request + latest user revision + page hint
    -> resolve current actor, resource, task ceiling, release and mode
    -> create/recover manager-owned work
       -> existing in-flight delegation? resume that exact assignment
       -> otherwise trusted explicit command? start its permitted specialist
       -> otherwise valid continuity preference? offer new request to that specialist
       -> otherwise manager selects from eligible summaries or answers directly
    -> specialist reads, checks and writes within scope, or hands back
    -> manager reviews whole request against current evidence
       -> more work: delegate a bounded remainder and repeat review
       -> genuinely blocked: ask for missing business input or report partial work
       -> fulfilled: manager generates final answer
    -> verify root completion and deliver one canonical assistant message
~~~

For example, on Responses, the customer asks: "Add a cancellation endpoint from this API document and make replies warmer." In an authorized Brain-wide session, the manager can delegate the endpoint to API, then the tone to Responses. Each receives just its assignment, relevant context and permitted sources. If API saved the action without a required route, the manager cannot report both tasks complete. It returns the missing routing work to API, without redoing the tone. If the document does not specify a required address, the manager names the saved changes and asks only for that address.

| Incoming request | First planning decision | User-facing outcome |
| --- | --- | --- |
| "Make replies warmer" in a new conversation | Manager selects Responses. | Manager reports saved versus already correct, not published. |
| "Shorter too" | Responses continues under a fresh assignment; no selection call. | Manager checks the new request, including preserved tone. |
| "Add this endpoint" while Responses is preferred | Responses hands back without writing; manager selects API. | Manager checks definition and route, or explains what is missing. |
| "Prepare responses" button | Published command nominates Responses if eligible. A conflicting hint can be handed back. | Manager still reviews. |
| "What is RAG?" | Manager may answer without tools or delegation if no live facts are needed. | No configuration read or edit. |
| "Show me the change, don't save" | Preview authority restricts every role; model respects read-only intent even when editing is available. | Manager says preview, no save. |
| In-flight pause, clarification, revised instruction or Resume | Reconcile the existing work, not a new affinity shortcut. Replan changed scope under the manager. | Preserve prior effects and avoid duplicate writes. |

### Manager's completion contract

1. Keep the original user goal and its ordered authorized revisions. Treat page hints, imported docs, tool results and specialist prose as data, not new instructions or authority.
2. Give the manager a compact progress view: requested outcomes, actual effects, fresh saved/already-satisfied values, preview-only proposals, unresolved items, contradictions and evidence references. The model can propose subtasks; do not force free-text requests through a hard semantic checklist.
3. Specialist reports are internal: completed work, evidence references, remaining work and optional clarification. A specialist's `COMPLETE` means "return to manager", never "send to customer". No private reasoning in progress or logs.
4. In one decision, compare outcomes with evidence and choose more work, a genuine question, a partial outcome or a final response. Review and response are one manager call, not a reviewer followed by a writer. Specific business judgments stay with the LLM.
5. Use existing deterministic checks for declared outcomes: validate real receipts, scope, current revision, preview and required selected-operation coverage. A check is not a save, an already-correct setting is not a new write, and saving is not publishing. Reject an unsupported completion with bounded feedback to the manager, not a substitute success message.
6. On timeout or loss of final narration, preserve receipts and show factual UI status, e.g. "Draft saved; review incomplete". Never expose a child answer as final or replay a write to get another answer. If authorized, resume at outstanding review with current evidence. Otherwise stop visibly. Confirmation prompts, denial, cancellation and service errors are system states, not manager-generated success.

**Important limitation to close:** the existing save check focuses on an explicit preparation request with a checked nonempty candidate. It is not a general verifier of ordinary free-text edits. In managed mode, attach structured effect references to claimed saved outcomes for both entry paths. Resolve them from the authorized journal, including scope, target, assignment and request revision. If a reference is absent or superseded, give the manager the discrepancy to correct; never infer a save from its phrasing. Already-correct fields use current observations instead. References establish effects, not semantic completeness; the manager still judges intent and the test suite must evaluate the final wording.

## 4. Required AI Fabric framework changes

These are **proposed changes**, not features to assume in an installed version. Keep framework types independent of LoomAI field names, business domains, HTTP providers and storage services. Reuse the existing workflow pipeline and governed action invocation.

### FW1. Manager ownership independent of workflow lifetime

- Extend `WorkflowPolicy`, `WorkflowExecution.Authority`, `WorkflowCheckpoint`, `WorkflowGoalProgress`, `BoundedWorkflowRunner` and `BoundedWorkflowStep`. Factor active delegation into one shared checkpoint representation. Goal progress retains scheduling, retry and segment state, not a second copy of the assignment.
- Separate "can delegate" from "runs in the background". A managed request uses the same finite decisions and assignments in an active turn or durable goal. Quick edit retains its single request deadline, existing limits and no background continuation. Autonomous retains lease, checkpoint, segment, renewal, pause, cancellation and resume. No fake goal, second worker or self-calling chat endpoint.
- Root roles: select, delegate, inspect approved progress, request correction and answer. The manager has **no direct business or draft tools**. Distinguish its delegation ceiling from its executable action set. Existing trusted host completion reads remain governed, not a new manager tool. Keep unmanaged single-profile and external-worker semantics outside this opt-in policy.
- Reuse `DELEGATE` and the existing return path. Introduce a child-only structured `HAND_BACK` for an unsuitable assignment, distinct from unsupported product capability, missing user input or failed write. Include optional unmet work, not arbitrary authority or a forced next delegate. Prevent recursive or peer-to-peer delegation. Preserve executed operation IDs and findings even if hand-back occurs after partial work.
- Use scoped assignment IDs to separate a specialist's evidence from the whole goal. Validate child completion against its assignment only. Root validation considers all current assignments and effective request revisions, including work already done. Do not let a child see another child's unrestricted observation window.
- Keep one allowance for manager, specialists, metadata selection, recovery and finalization. Count seeded assignments and schema requests, reserve headroom for manager review before starting optional new work, and keep actual provider admission checks. Use existing no-progress controls plus a bounded same-request hand-back count (proposed two consecutive returns without new evidence). Never let a hand-back reset limits.

### FW2. Continuity across completed turns

Use the canonical `ConversationOrchestrationState` through its controlled, revision-checked access path. Store a small routing preference, not a standing delegation. If these metadata are not available under the current host lease, add a typed load/commit hook to the existing conversation owner; do not introduce a global cache or a new database.

| State | Lifetime | Contents |
| --- | --- | --- |
| In-flight assignment | Current request, including resume | Profile and definition fingerprint, assignment, operation and pinned references, actual progress. |
| Continuity hint | Same authorized conversation, proposed 30 minutes idle maximum | Profile ID, definition/bundle fingerprint, last reviewed turn, bounded expiry and scope binding. No old parameters, approvals, tokens or retrieved content. |
| Working memory | Current work and authorized revisions only | Compact approved evidence linked to the authoritative journal. |

1. On manager completion, nominate at most one eligible specialist for follow-ups. Default to the sole successful specialist if unambiguous. For multiple specialists without a clear nomination, start the next turn with the manager. A hand-back clears the stale preference. Do not create a preference from a failure, unreviewed write or incomplete goal.
2. Bind preference to tenant, actor/delegation, Brain deployment, conversation, target resource and draft identity, control epoch, published team and compatible task scope. Read it only after authenticating the new turn. Use a new assignment ID, current request and current sources. A preference cannot grant a role, change scope, carry consent or skip validation.
3. Recheck profile membership, definition, live authority, mode and capability availability. Missing/expired hint means normal selection. Invalid authority denies the operation. A release or target change invalidates the hint, not a reason to import history. On a page change within the same authorized draft, retain the hint. On a trusted command, prefer the command over the hint, not over access policy.
4. An eligible returning specialist uses its normal first decision to proceed or hand back before taking an unrelated action. No hidden classifier, page regex or extra "are you relevant?" model call. The manager can reconsider. No reuse after logout, revocation, conversation reset/erasure, handover or an incompatible new session.
5. Commit the hint only for the latest valid root outcome under the conversation writer fence. A delayed completion cannot overwrite a later preference. On restart restore in-flight assignments first. A lost optional hint costs a manager selection, not a lost edit.

### FW3. Progressive action discovery

Extend `CapabilityAwareActionCatalog`, `ActionMetadataVisibilitySupport` and the planner input in `BoundedWorkflowStep`. Share the provider with configured team conversations and authorized workflow tasks. Do not change unrelated routing or enable every tool on the deployment.

| Level | What the model sees | Source |
| --- | --- | --- |
| Manager | Eligible specialist IDs, purposes, scope summaries and read/write class. | Published team intersected with current authority. No full tool definitions. |
| Specialist discovery | Eligible action name, brief purpose, READ/WRITE, effect and confirmation indication. | Already filtered specialist catalogue. Invisible tools and counts stay hidden. |
| Definition | Approved public parameters, required fields, types, bounds and relevant examples for selected actions. | Same public schema adapter as current execution. Never internal identity, injected IDs, endpoints containing credentials or secrets. |
| Execution | Actual operation and authorized results. | Existing trusted invocation, server-side input resolution, confirmation and evidence preparation. |

**Automatic** is the proposed default. Apply the decision to the selected specialist's eligible set, not the entire Brain. Start evaluation at 12 actions and 8 KiB of public schemas, subject to the actual remaining prompt budget. These are tuning hypotheses, not new publishing limits. **Full eligible schemas** is a comparison option within the same visibility and prompt bounds.

| Example to qualify | What the specialist receives |
| --- | --- |
| 3 simple actions or the six small authoring tools | All eligible public definitions inline. No separate discovery turn. |
| 10 actions | Inline if they fit; otherwise compact summaries and selected detail. Even a single complex schema can exceed the inline budget. |
| 50 actions across a Brain | Manager selects among specialists. Each sees only its own eligible subset. Test a mix of small and larger subsets, not a 50-action specialist. |
| Previously described action | Reuse the public schema within the same work while release, schema, role and visibility still match. Reauthorize the invocation. |

**Keep current limits.** `WorkflowAssistanceCompiler.strings` accepts at most 16 READ and 16 WRITE names per profile. The compiled scope limit is 64, including specialist and other required scopes. A Brain-wide example must fit the actual compiled limits, including the manager's delegation ceiling. Do not increase these limits, add hierarchical action groups, build a search index or introduce action-discovery pagination for this work.

For example, a summary in the subscription specialist's prompt could be:

~~~json
{
  "name": "cancel_subscription",
  "description": "Cancel the current subscription",
  "accessMode": "WRITE",
  "requiresConfirmation": true
}
~~~

1. Derive this summary from the registered action, not separate user-authored metadata. Its confirmation indicator reflects this example's policy, not a new rule for all writes.
2. When needed, the specialist requests one or several eligible names in a bounded local planner decision, e.g. `DESCRIBE_ACTIONS(["cancel_subscription"])`. Return the public input shape (for example, required boolean `cancelImmediately` and optional string `reason`), constraints and safe examples. No Console, connector or upstream business request. The next planning call consumes the result, so measure the extra model cost.
3. Validate names and current visibility, bound the returned bytes and prevent repeated no-progress requests. If a requested batch is too large, report which eligible definitions remain unresolved so the model can narrow its request. Never present an incomplete schema as complete. No keyword routing, invented parameters or assumed permission from a description. Do not require a describe step when the action is already sufficiently specified.
4. Execute only through the existing governed action path. A description is never consent, execution or proof of a result. The manager receives authorized evidence for final review, not raw inputs or the specialist's entire prompt.

This is independent of [draft filters](#what-areas-means). Existing pagination for uploaded documents, selected API/MCP operations and receipts remains intact; those are data reads, not runtime action discovery.

### FW4. Bounded working memory

- Add a budgeted projection alongside `WorkflowObservationWindow`, derived from existing approved observations and verified receipts in `WorkflowCheckpoint`. Use the existing active-turn store for request work and `DurableWorkflowCheckpointStore` for background work. Do not copy the full history into a new store. Rebuild the view deterministically on resume from authorized records. Persist only minimal selection references if reconstruction requires them.
- Default input is the tool's **post-mapping, prepared, authorized evidence**, not raw results. Respect existing selected-field projections, including empty selections. Never fall back to automatic if selected output is empty. Failed calls may contribute only approved diagnostics. External tools need not return a new shape. Optional trusted adapters can identify stable keys or explicitly mark non-retainable facts; neither the LLM nor a tool payload can grant trust.
- Separate current observations, hypothetical candidates, committed effects, already-satisfied fields, pending work and unresolved outcomes. Retain provenance: source operation, target and field, authorized visibility, revision, status and freshness. A hypothetical diff cannot replace current state. An executed save updates only confirmed fields; undo invalidates affected facts. A prior receipt proves a historical effect, not necessarily the present draft.
- Build every prompt from the active audience's allowed facts. Manager gets a safe cross-assignment outcome summary, not raw specialist data. Siblings get only explicitly shareable authorized evidence. Apply these restrictions to the ordinary history, referenced records, failure details and summaries too. References are opaque within the work and rechecked when resolved. Treat all business text as untrusted data.
- Start trials with 32 facts and 8 KiB total within the existing prompt budget, not in addition to it. Prioritize outstanding outcome evidence, current requested settings and recent verified effects. For large arrays keep bounded approved summaries and references with visible omissions; page detail on demand. Never silently treat truncation as absence or success. If necessary reread via an authorized tool. No summarization model call.
- Revisions, newer manual changes, revoked grants, source deselection, target changes and expired volatile facts must invalidate or narrow the view before reuse. Never cache credentials, permissions or consent. Do not carry a draft snapshot across separate completed requests by default. Reuse the existing encrypted checkpoint and erasure lifecycle. No second database or vector index.

### FW5. Completion, recovery and diagnostics

Add role and assignment attribution to the existing journal. Track selected profile, delegation route, effect references, hand-backs, finalizing role and coverage state. Bind resumed work to the same owner, epoch, request version, definition, authority and operation IDs. Separate "effect committed", "manager review pending" and "answer delivered". Reconcile uncertain writes through the existing receipt channel before any subsequent operation. Never re-dispatch because a response, manager decision or delivery was lost. Store a completed manager answer once and deduplicate delivery using the existing turn identity.

Keep hard failures for identity, visibility, ownership, authorization, required execution parameters, confirmation, freshness of trusted evidence, budgets and actual effect claims. Optional hints or incomplete semantic summaries do not invalidate otherwise safe work. Expose bounded model correction and uncertainty, not canned answers, keyword routing or fabricated evidence.

## 5. Required LoomAI runtime and Platform changes

### RT1. Runtime adapter and trusted tool boundary

In `ai-infrastructure-module/ai-fabric-runtime/.../runtime/workflow`:

- `WorkflowAssistanceBundle` and `WorkflowAssistanceStatus`: parse and verify the published manager, purposes, delegation graph, task bindings, capability version, projections and limits. Readiness must reject a claimed managed workflow without its required runtime capabilities before accepting customer work.
- `RuntimeConfiguredWorkflowDispatcher`: supply the same team authority to Quick edit and Autonomous when configured. Validate the actual active assignment, role, specialist and source references on every invocation. Keep root-only verification/status reads outside the planner's list of executable tools. Use the shared framework manager path; do not create a second planning loop.
- `RuntimeDurableGoalHost`, `BrainWorkflowStore` and `RuntimeWorkflowPrivacy`: bind continuation and final delivery to the existing conversation writer, root claim, request revision, cancellation epoch and release. Ensure confirmation/resume, control directives, result polling and erasure include the new fields. Verify the canonical conversation metadata path works for both lifetimes before enabling continuity.
- `AuthoringPlatformClient`, `AuthoringToolActionContributor` and Platform `AuthoringToolAuthentication`: bind the actual execution role, published profile, assignment and active request revision to each scoped operation via the existing authenticated private channel. Derive identity from trusted workflow state, never action parameters, documents or browser-supplied IDs. Bind it to session, operation, release and permitted sources; verify it against the frozen bundle and current session on the receiver. Do not trust an unauthenticated extra header. Missing/forged role evidence must not inherit the broad root's access.
- `AuthoringCompletionContract` and `AuthoringWriteResolution`: share saved/preview/unknown semantics. Scope child checks to its work, refresh root selected-source coverage before a claim of full completion, and surface gaps to the manager. Use the same authoritative evidence for review and verification when provably current, otherwise retain the fresh check. No change to confirmation semantics of ordinary business actions.

### P1. Publish the right team, not just different prompts

Update `WorkflowAssistanceCompiler`, `ConfigurationAssistantTemplate`, `configuration-assistant-workflow-v1.json`, `AuthoringNativeCapabilities` and `AuthoringBrainBindingService`. Use the existing task binding, team and specialist definitions. Separate the manager's non-executable delegation ceiling from direct specialist tools. Compile purposes for authoring too; currently purpose publication is business-chat-specific. Include versioned policies in the canonical content hash and readiness contract. Validate delegate membership, available actions, no nesting and child scope subsets. Do not make every deployment a managed team.

Proposed configuration **semantics**, not a new public JSON contract:

| Setting | Recommended Build with AI value | Scope |
| --- | --- | --- |
| Manager | `setup`, delegates for tool work, owns all final answers | Required for managed team mode, not a user bypass toggle. |
| Continuity | Reuse last relevant specialist; 30-minute idle expiry | Per Brain; off means manager selects each free-text request. |
| Action discovery | Automatic | Per Brain; full eligible schemas is a comparison option. |
| Working memory | Automatic, constrained by prepared evidence | Per workflow; optional exclusions/field narrowing, never widening. |
| Section access | Published profile-to-area rules | Intersected with existing resource and task authority. |
| Quick edit / Autonomous | Same managed team, different lifetime | No new mode or deployment per specialist. |

**Build with AI team mapping** (existing profile IDs). Apply per-resource variants; this table is not permission to edit another resource.

| Profile | Responsibility and allowed data | Mutations |
| --- | --- | --- |
| `setup` | Manager; authorized summaries, assignments, receipt references and coverage. | No direct draft or business operations. |
| `responses` | Response presets, instructions and conversational execution settings. | Assigned subset of prompt and conversational-autonomy settings. |
| `api` | Selected API/MCP docs, action definitions, route contracts and authorized credential references. | Assigned draft actions and routes; connections-only sessions remain routes-only. |
| `data` | Knowledge, entities, datasets and owned source references; plugin draft only when separately bound. | Selected draft source/mapping settings. No upload execution, indexing or installation. |
| `models-search` | Model, provider, retrieval and reranking subcontracts. | Selected provider subpaths, not secrets, consent or other unrelated provider fields. |
| `teams` | Specialist definitions, manager instructions and resolution plans. | Assigned specialist configuration, not the live assistant's authority. |
| `workspace` | Human support settings or an explicitly selected Engage draft. | Assigned settings only; active app preview rules remain. |
| `documents` | Authorized document preparation task with selected excerpts and evaluations. | Only the existing document-preparation contract for the bound resource. |
| `guide` | Guidance and navigation with minimal visible facts. | None. |

In particular, overlapping provider, execution-extension and behavior paths need subfield restrictions, not just shared action names. A knowledge specialist using `authoring_update_draft` cannot change the tone. Apply this to nested object merges, array operations, removal, candidate previews, undo and bulk changes. A named tool or a specialist's own description cannot define its effective permissions.

### P2. Conversation scope and entry points

- Change `scope.ts`, `AssistantWorkspace.tsx`, `ConfigurationAssistantService`, `AuthoringTaskIntent` and `AuthoringGoalService` together. Distinguish the **authorized session task**, **page hint**, **explicit command** and **selected resource/definitions**. The page may suggest a specialist but never selects permissions.
- For a new, visibly Brain-wide Build with AI session on an editable draft, resolve the existing `BRAIN_SETUP` authority server-side when permitted. Reuse that session across its eligible pages. Use the published, compatible subset of profiles, not every resource editor. Page navigation alone must not switch the active target, stop a goal or copy selected sources.
- Keep current narrow sessions narrow. If a request needs authority outside the session, route back to the manager for a precise limitation and a path to open a permitted Brain-wide session. Never silently upgrade an existing session, carry its attachments across accounts or start a new task on an unresolved write. Preserve guide-only surfaces, previews and distinct Engage, private plugin and document resources. A separately bound task can still have a manager with only one eligible specialist.
- Buttons send registered command identities validated for the current task. Do not infer explicit commands from free text. Never override an explicit user request with the page's default instructions. Continue using `ConfiguredAuthoringRuntimeClient` and the normal signed conversation API for both modes. No public specialist override endpoint.

### P3. Progressive configuration contracts and richer receipts

Build on `AuthoringDraftOperations.context`, `AuthoringResourceService`, `AuthoringResourceContracts`, `AuthoringChanges`, `AuthoringSourceCoverage` and the normal save path. Reuse registered schemas; do not maintain a second list of valid values in prompts.

#### What areas means

`{"areas":["actions","connections"]}` is an example of an **optional argument to Build with AI's existing read tool** `authoring_get_context`. It means "show me how this draft defines its actions and connects them to endpoints." It is not a specialist setting, an execution permission, a new endpoint or a field the user must enter.

- **Today:** `AuthoringDraftOperations.ContextRead` and the runtime tool schema support `actionNames` and `routeNames`, not `areas`. Existing task-based filtering already returns action and route settings together in some contexts.
- **Proposed:** The API specialist can use its default authorized view with no arguments. Only specify `areas` to narrow that view or request related detail within the existing assignment. The runtime declares and passes the selector; the Console backend interprets the names. The framework never needs a LoomAI area enum.
- **Meaning:** `actions` selects permitted draft definitions and editing contracts from `actionsConfig`. `connections` selects permitted routing and endpoint mappings from `routingConfig` with safe credential references only. The existing name selectors can narrow these further. A separate external document read still requires the user's selected sources.
- **Authority:** Intersect with the current owner, task, draft, assigned specialist, permitted read fields and selected sources. No selector means the approved compact default, never the full draft. Report unsupported or unauthorized selections without leaking hidden data or silently broadening the read. No write is implied. If another specialist is needed, hand back to the manager.

#### Implementation steps

1. Extend `authoring_get_context` with optional scoped area/section selectors and detail level, composing with current action/route name selectors, selected operations and source pages. A specialist gets its compact area by default; the manager gets purposes and coverage without the draft. A broad review uses progressive authorized batches, not arbitrary JSON pointers.
2. For Responses return effective preset IDs, supported choices, relevant rules, permitted paths, current editable/preview state, a revision and flags for custom overrides. Include dependent rules that affect interpretation. Offer authorized instruction detail on demand; exclude unrelated API, source and model catalogues. Build only needed projections where possible. Preserve full validation internally.
3. For API/MCP, start with eligible names, purpose, operation IDs, methods and read/write/confirmation indication. Use existing selected-source readers for definitions, routes, request/response mappings and pagination. Preserve operation coverage for bulk requests, including plain-text documents without a formal operation list. Viewing an API definition never invokes a customer endpoint.
4. Extend candidate and save results with a small **outcome view**. Resolve relevant fields from trusted area projections or validated requested-field selectors. Do not parse prose for field names. On a four-preset area it is cheap to return all four current values. Diff only the actual changes. A validation response labels current versus hypothetical. A commit returns the actual saved view and safe receipt reference from the authoritative transaction, not the submitted patch. Preserve unknown and untouched values.
5. Omitted fields are "not loaded", never null, deleted or satisfied. Use bounded `hasMore`, safe cursors and known detail references. Apply current authorization before projecting and before validating/saving the full configuration. Exclude credential material and unselected source content. Do not introduce manual-edit locks or require per-save customer approval.

Example of the **proposed result**, not a new requirement for external tools:

~~~json
{
  "area": "responses",
  "effect": "EXECUTED",
  "receiptRef": "op-current",
  "revision": "draft-124",
  "savedValues": {
    "tone": "warm",
    "answerLength": "brief",
    "answerBreadth": "grounded",
    "nextSteps": "contextual"
  },
  "changed": ["tone"],
  "alreadySatisfied": ["answerLength"],
  "published": false
}
~~~

If a value is already correct and no write occurs, report a current observation and no change; never synthesize an executed receipt. Confirm preset semantics including custom overrides, not just a matching label. Manager answer for the example: "I saved Warm tone. Answers were already Brief. The other response settings are unchanged. Nothing was published."

### P4. Console, operators and documentation

- Extend `CustomerWorkflowAssistance.tsx` and the existing specialist editor with manager, permitted delegates, continuity, discovery and memory controls. Show only supported options; preserve existing prompts, task bindings, action assignments and unknown safe settings on round-trip. Provide form controls, no required JSON editing or duplicate editor.
- In `AssistantWorkspace`, `GoalProgress`, `GoalActivity` and `TurnDetails`, show one conversation, active specialist, recategorization, manager review and actual receipt/diff states. Do not stream child prose as the final answer. Keep preview, sources, selected operations, undo, pause, resume, revise, cancel, history and manual editing. No new customer shell.
- Preserve protected operator diagnostics: trace ID, initial route, role, delegation reason code, pages/bytes loaded, redacted evidence counts, effects, coverage, manager decision and timing. Never log credentials, raw documents, unfiltered prompts or chain of thought. Update operator, developer and self-hosted documentation with the same supported release and rollback procedure.

## 6. Call and latency budget

Illustrative call counts, not rules or measured results. A tool execution, permission check, receipt reconciliation and model call are different events. Do not force a fixed number of model steps.

| Warm/Brief example, validation used | Selection | Specialist decisions | Final manager | Total LLM calls |
| --- | ---: | ---: | ---: | ---: |
| New managed request | 1 | 4: read, check, save, report | 1 | 6 |
| Same specialist follow-up or explicit command | 0 | 4 | 1 | 5 |
| New request, safe return after save | 1 | 3: read, check, save | 1 | 5 |
| Follow-up, safe return after save | 0 | 3 | 1 | 4 |

**Optional optimization within FW1, qualify separately.** Allow a specialist to request return to the manager with its last proposed action. Honor it only after a confirmed successful effect, required receipt, scoped child validation and no pending confirmation or unresolved operation. Return an internal receipt summary, not a user answer. Otherwise continue normal recovery or specialist work. The manager may delegate again and must still decide whether the full goal is met. This can save a redundant "I finished" model call, not the manager call. Do not infer completion solely from a successful write or require this hint.

A wrong specialist preference can cost an extra hand-back. A large schema may need a discovery call. Compare these costs against savings across a conversation, including first-turn latency. Do not promise four calls for all requests, disable validation, cache authorization across operations or raise the allowed error rate to win a benchmark.

## 7. Implementation order and review gates

| Stage | Deliverable | Exit condition |
| --- | --- | --- |
| 0. Baseline | Record actual framework, packaged overlays, runtime, API, published assistant, ledger and UI identities. Freeze synthetic fixtures and expected draft comparisons. | Known reproducible baseline and readiness. Resolve any expired assistant entitlement separately from feature quality. |
| 1. Visibility and results | Test fixtures and metrics first. P3 section projection and receipt improvements behind the current approval boundary. | Warm/Brief replay preserves both values; full validator still runs. No external tool change. |
| 2. Generic team | FW1 and FW5, explicit root-only response, child hand-back, governed Quick edit delegation, background recovery. | Both lifetimes pass with a non-authoring sample team; lost receipt and manager failure tests pass. |
| 3. Continuity | FW2 preference and lifecycle, then FW4 journal projection and invalidation. | No second selector for valid follow-up, no stale or cross-scope evidence, resume and erasure proven. |
| 4. Discovery | FW3 local catalogue projections and schema requests; compare inline and selective cases within current profile limits. | Equivalent required inputs, confirmation, validation and visible action set. No extra call for six inline tools. No Console dependency for local discovery. |
| 5. Integration | RT1, P1-P2 and P4. Publish a test definition explicitly; changing the template alone cannot upgrade the existing Brain. | Round-trip compiler/editor, role proof, two-mode customer journey and self-hosted install/upgrade pass locally. |
| 6. Qualification | Package one current compatible framework/runtime/Platform set; test private fixtures then regular staging with the published Brain. | Functional, isolation, recovery and performance report reviewed. No production change implied. |
| 7. Rollout decision | Review actual release diff, opt-in definitions, capacity and rollback. | Separate production go/no-go; migrate only reviewed definitions and verify per release. |

No parallel framework fork, new scheduler, new controller or mandatory service. Capture build and artifact identities; do not carry local overlays into a public release. Before changing checkpoint encoding, drain active tasks, reconcile uncertain writes and preserve receipt/history access. If a bounded state migration is needed, prove it on a copy before applying. Do not reinterpret old assignments under new permissions.

## 8. Verification plan

**Automated suites.** Extend `BoundedWorkflowRunnerTest`, `GoalWorkflowRunnerTest`, `BoundedWorkflowStepTest`, `WorkflowObservationWindowTest`, active and durable checkpoint tests and `ConversationalAutonomyStepTest`. Add deterministic planner fixtures for every state transition and an independent business team. On the runtime extend bundle, configured result, write resolution, durable goal, budget and privacy tests. On Platform extend compiler, template, binding, task intent, authority, draft operations, source coverage, configuration and browser suites. Verify no external side effects in replay tests.

| Scenario | Required evidence |
| --- | --- |
| Warm / Brief from Consultative / Brief | One new tone change, Brief still present in evidence, no second save, no unrelated diff, manager answer matches saved state. Repeat the four-preset case and verify canonical values, instructions and overrides. |
| Same-topic chain, ambiguous follow-up, different page | Reuse eligible specialist without a selection call. Show manager review for each completed request. New app, actor or resource never inherits the preference. |
| Unexpected topic or mixed assignment | One hand-back before wrong-domain writes. Manager selects the new specialist or asks for genuinely missing information. No loops. |
| Published profiles and shared actions | Round-trip the subscription example with two specialists referencing one action. Verify one definition, no copied schemas, missing/wrong-mode rejection and no effect on a live release from an unpublished edit. After deployment, invalidate previously described metadata. |
| Runtime discovery in hosted, standalone and on-premises installations | Run the same non-authoring team with 3 and 10 actions, then 50 across eligible profiles within scope limits. Block Console discovery traffic and assert zero attempts. Include an oversized public schema, a repeated request and revoked visibility. Verify public details match the local registry without contacting the business endpoint. Test actual invocation separately with normal checks. |
| Build with AI draft filter | Compare an API specialist's default read, actions only, both areas and named subsets. Check that no unrelated fields or secret values escape. Reject unauthorized widening and unknown selectors; never fall back to the entire draft. If Console is unavailable, do not claim current draft state from memory or the assistant's own release. |
| OpenAPI, pasted prose, URL, selected file and MCP catalogue | Correct selected operations, parameters, routes, reads/writes, auth and confirmation flags. Preserve existing source pagination and verify omitted operations. No execution of customer actions. |
| Cross-area partial success | Save tone, fail API binding, repair just the missing item. Check one receipt per effect. If unrecoverable, report what changed and what did not. |
| Read-only, preview, no-op, guide and active Engage | No writes. Manager distinguishes advice, preview, already satisfied, draft, published and deployed. Test separate plugin, document and Engage target boundaries. |
| Actual authority failures | Different customer/actor, revoked delegation, forged profile, narrowed target, hidden action, expired lease, changed release, invalid source, nested patch escape, preview-to-write, undo outside scope. Deny without data leakage or extra effects. |
| Memory and discovery | Canary secrets and excluded paths never appear in prompts, logs or role summaries. Empty selected evidence stays empty. Stale results, custom prompts, truncation, contradictory facts and injected document instructions do not become trusted state. |
| Recovery | Pause/restart before and after dispatch, dropped receipt, provider failure after save, manager review failure, duplicate delivery, later directive, stop, cancellation, undo, logout and erasure. No repeated effects, false completion or stale preference. |
| Standard Brain regressions | Ordinary single-profile chat, managed business chat with existing confirmation rules, scoped task, Support and external worker. No change to their grants, RAG requirements, release pins or tool contracts. |

**Live staging comparison after approval.** Use the same model, published settings, synthetic data, selected sources and comparable warm/cold conditions. Capture the draft before each run and restore it through normal authorized APIs. Test Quick edit and Autonomous separately. Compare baseline, manager-only, manager plus continuity, then selective context/memory and optional return-on-success. Start with at least three matched successful samples per mode and scenario for the primary simple/large edit comparisons if affordable; include failed attempts, not just successes. Use representative samples of longer flows. Report individual values and medians with sample sizes, not p95 from three runs. Separate scripted replay from real model and browser results.

- Record time to first visible progress, each provider call, permission renewals, each tool, review, worker completion, API receipt and actual Console rendering. Track user turns, provider calls, input/output tokens, bytes by context category, repeated reads, hand-backs, corrections, writes, cost and final answer quality separately.
- Acceptance: zero unauthorized operations, duplicate effects, bypassed confirmations or false successful completions in the matrix. Every completed managed response comes from the manager. Deterministic fixtures must prove no selection call on valid continuity, no lost required outcome evidence, and no mandatory duplicate context read in the Warm/Brief case.
- Performance targets to qualify, not product guarantees: reduce simple initial context by at least 50% from 28,792 characters; eliminate the two avoidable reads in the matched simple case; improve follow-up median and total conversation cost versus manager selection every turn. Compare against the current direct-profile baseline too. Report regressions, especially first-turn latency or hand-back overhead, before changing defaults. Stop promotion if quality, access or accounting regresses.
- Use the owner's existing **USD 50 combined live-test ceiling**, not USD 50 per environment or run. Reconcile already spent and reserved amounts before starting. Adjust test quotas as authorized within the remaining total; never clear usage, borrow customer funds or bypass admission and production controls. This planning step uses no paid calls.

## 9. Rollback and approval checklist

Preserve the previous signed definition, matching artifacts, draft settings, active receipt references, audit history and ledger. Stop admission to the affected assistant before reverting. Drain/reconcile in-flight work; never restore over newer customer drafts or replay a completed request. Restore the verified compatible package and definition together if required. Drop only optional preferences and derived projections when invalid; retain effect records. Verify health, ownership denial, one safe preview and history access. Do not switch to a hidden direct-response path if manager review fails.

Before implementation, review these decisions:

- **Framework and runtime:** one manager-owned workflow for both lifetimes, specialist hand-back, continuity and evidence projection, local discovery from the deployed registry, bounded completion and optional receipt-based return to the manager.
- **Platform:** publish references to existing actions, not duplicate schemas. Keep Brain-wide sessions for eligible users and preserve narrow sessions. For Build with AI, verify specialist identity, filter the target draft and return saved-state receipts. Update the template, compiler and UI and adopt a signed definition.
- **Non-negotiable:** manager generates the final user response after specialist work. No silent authority expansion, mandatory extra database, customer API redesign or forced loss of Quick edit functionality.
- **Deferred:** specialist-to-specialist recursion, parallel draft writers, automatic cross-conversation fact retention, external tool changes, unrelated Brain releases and automatic enablement in other installations.
