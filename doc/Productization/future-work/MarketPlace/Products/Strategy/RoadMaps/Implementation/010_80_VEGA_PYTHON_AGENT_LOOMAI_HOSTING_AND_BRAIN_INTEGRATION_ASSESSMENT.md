# Python Agents: LoomAI Hosting And Smart Brain Integration

Date: 1 December 2026
Status: assessment and recommendation, not an implemented Platform feature.
Scope: connect the existing independent Python AI service to Brain execution;
assess optional deployment from Console without replacing the Java runtime.

## Recommendation

**Support a separately running Python service as a Brain capability. Make
"Connect an existing agent" the initial customer path. Consider "Deploy a
reviewed agent with LoomAI" as a later hosting option using the same connection
contract. Do not require a different cloud provider or run arbitrary Python
inside the Brain JVM.**

"Separate service" describes a process and trust boundary, not necessarily a
different server, company or paid hosting product. Vega's Python service already
runs on our existing staging host. It can remain there for the first integration
proof. No additional VM, database, queue or orchestration framework is inherently
required for a short synchronous call.

Hosting and orchestration are independent decisions. The Brain should invoke
the same versioned interface regardless of who deploys the service.

## What Is Implemented Today

### Vega Has Two Independent Entry Points

- The staging React/Node application calls the verified production AI Fabric
  Brain through its standard authenticated runtime integration.
- Its Python window calls the independent LangGraph service through the demo
  backend. Python does not call AI Fabric and is not yet called by that Brain.
- Both use the same authorized business operations and actual application data.
  The owner guarantees only one experience runs at a time; no edit conflict,
  merging, override approval or version-lock mechanism is needed.
- The Python image is deployed through native Coolify operations and CI-built
  private images, not a customer-facing LoomAI Python deployment workflow.

Current live proof: Java SDK0.8.74 Brain `dep-example`, release
`rel-example`; demo source `096bd0f31`; Python source `51e0cd9404`.
The paired application journeys and access checks are qualified. **That is not
yet a live proof of Brain -> Python delegation.**

### Existing Foundations We Can Reuse

1. **HTTP actions:** the REST connector selects a configured action route,
   performs its authorization check before dispatch, maps request/result JSON,
   forwards verified trace context and supports route-specific timeouts.
   See [execution](../../../../../../../../ai-infrastructure-module/ai-infrastructure-generic-rest-connector/src/main/java/com/ai/infrastructure/connector/rest/service/RestActionExecutionService.java)
   and [verified context forwarding](../../../../../../../../ai-infrastructure-module/ai-infrastructure-generic-rest-connector/src/main/java/com/ai/infrastructure/connector/rest/util/TraceContextSupport.java).
2. **Brain-selected capabilities:** an enabled action can be offered to the
   existing LLM-driven execution path. A Python-backed action need not introduce
   a new kind of plugin, agent router or parallel orchestration system.
3. **Specialists:** current specialist clients bind registered AI Fabric
   definitions to the existing execution gateway. They are not a universal
   client for an arbitrary Python URL. The packaged Support assistance action is
   intentionally READ-only and must not be repurposed to smuggle delegated writes.
   See [Support bridge](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/specialist/assistance/SpecialistAssistanceActionContributor.java).
4. **Hosting foundations:** Platform registers digest-pinned Docker artifacts
   and manages owned supporting HTTP services, secret references, environment
   bindings, volumes and lifecycle verification. These are reusable foundations,
   not proof that arbitrary agents are accepted today. See
   [artifact policy](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/dependency/ManagedDependencyArtifactPolicy.java).

## Proposed Brain Flow

```mermaid
flowchart LR
  User[User in Engage or application] --> Auth[Existing Brain authentication]
  Auth --> Brain[Brain manager or autonomous workflow]
  Brain -->|Chooses configured subtask| Action[Authorized Python-backed action]
  Action --> Adapter[Scoped identity and result adapter]
  Adapter --> Python[Separate Python agent service]
  Python -->|Delegated READ or permitted draft WRITE| Business[Same authorized business API]
  Business -->|Results and real receipts| Python
  Python -->|Complete, needs input, or explicit failure| Adapter
  Adapter --> Brain
  Brain -->|Question, answer or permitted next step| User
```

The Brain remains the user-facing coordinator. Python owns only the delegated
subtask and its internal tool/model loop. For example, the manager could delegate
"prepare this application from the supplied records," while retaining support,
other product actions and the final user response. If Python needs a missing
choice, that state returns to the Brain. The manager can supply information it
already has or ask the user, then continue the same scoped child thread.

The main Brain can also call a narrow Python analysis tool without an internal
autonomous loop. Do not wrap every ordinary API call in another agent.

This matches the established agents-as-tools pattern; LangChain's documentation
describes supervisor-selected subagents returning results to the main agent.
[Official subagent documentation](https://docs.langchain.com/oss/python/langchain/multi-agent/subagents).

## Concrete Integration Gaps

### Identity Delegation

The current Python `/v1/runs` accepts a short-lived Ed25519 grant issued by the
Vega backend, plus a distinct service credential. Its claims bind the specific
session, application, Python thread, customer, tenant, Brain and tool scopes.
This is **not** the Java runtime's frozen assertion format.

The existing REST connector cannot be assumed to mint that Python grant merely
by configuring a URL or copying trace headers. Add a small trusted adapter or
extend the approved backend bridge to accept authenticated connector calls,
resolve the actual owned application, and issue the narrower child grant.
Reuse verified runtime authority; never trust model-supplied customer, subject,
application, tool list or thread identifiers. A shared service key alone does
not authorize access to another user's records.

Do not forward Platform administrator credentials, a user's browser cookie,
the Java signing key, or provider API keys to the child. An external provider
must be an approved recipient of the selected documents/context.

### Writes, Confirmation And Honest Outcomes

An agent allowed to save drafts is a **WRITE-capable action**, even if its HTTP
response contains only a summary. Declare that effect at the parent boundary.
Permitted draft writes can remain confirmation-free; high-impact operations
retain their own actual consent and authorization requirements.

The grant and child allowlist must intersect the parent's permitted operations.
Do not let a READ specialist obtain a generic write-capable delegation simply
because the child can write in another product mode. Business APIs still
authorize every child operation and return real receipts.

Return a stable envelope containing run identity, `COMPLETE` or `NEEDS_INPUT`,
answer/output, executed-effect receipts and usage. Preserve actual errors,
cancellation and uncertain write outcomes. The present Python payload has
answer/state/effects/usage foundations, but the parent result adapter and
multi-turn mapping have not been built or live-qualified.

### Timeouts, Cancellation And Retry Safety

- The REST connector's default upstream timeout is 8 seconds; the current Python
  goal allowance is 115 seconds. A default route is therefore not sufficient.
  Align the connector, gateway and parent deadline before qualification; pass
  only the remaining child allowance, not a fresh independent full deadline.
- A caller timeout does not prove that the child stopped or that no write ran.
  Wire cancellation to the actual owned child run and inspect real business
  receipts/state before retrying.
- Python currently prevents simultaneous runs on its thread but does not expose
  a generic completed-run lookup/replay API. Child business-write receipts do not
  by themselves make replay of the entire agent safe. Initially disable automatic
  retries of the delegated POST. Add a small owner-scoped run receipt/status
  contract before claiming safe whole-run retry or reconnect recovery.
- No durable restart-resume promise is needed for this helper. Keep active
  control/cancellation lightweight; do not add a broker or event scheduler solely
  for this integration.

### Context, Follow-ups And Budgets

Map the parent conversation to the child thread on the server. Send the requested
subtask and selected authorized context, not every document, secret and transcript.
Do not mix the current two demo windows' histories to simulate delegation.

Do not count a parent action as if it were the child's complete cost. A Python
agent may make multiple provider calls. Report those calls separately and enforce
a child spending allowance plus the parent's available overall budget. A simple
reserved child allocation is enough initially; a cross-language metering platform
is not a prerequisite. Never claim a parent token cap automatically limits an
external provider.

Avoid recursive Brain -> Python -> Brain delegation and two managers attempting
the same subtask. The child may call only its allowed business capabilities, not
spawn unrestricted agents.

## Deployment Choices

### Recommended Initial Path: Connect An Existing Service

Customer or LoomAI integration team deploys the agent independently. In a Brain's
AI capabilities, choose an existing HTTP connection, endpoint, credentials,
input/result contract, permissions and time/cost bounds. Test connectivity and
ownership before publishing. The normal publish/apply flow enables the action.

Advantages: smallest product change, language/vendor independence, no arbitrary
code execution on LoomAI servers, no new runtime packaging requirement. A team
can keep its existing agent host and operational practices.

Trade-off: the host owner manages image updates, availability and its provider
account. LoomAI must show connection failures honestly rather than implying it
can repair that hosting environment.

For Vega, reuse the already running Python service for the first proof. It does
not have to move to another infrastructure provider.

### Optional Later Path: Deploy A Reviewed Image With LoomAI

This is feasible using the existing managed-dependency direction, but it is not
currently a completed customer feature. Prefer a reviewed, digest-pinned LoomAI
agent image with a declared HTTP contract, owned AI-state volume and scoped
secrets. Do not mislabel it as the Java `RUNTIME` artifact.

Required additions:

1. A reviewed agent lifecycle/initialization contract and implementation. The
   current HTTP verifier supports named canary contracts, not this Python API.
2. Console setup and backend ownership/binding persistence for the agent service,
   reusing normal publication, placement, provider inventory and deletion paths.
3. Scoped credentials, health/readiness, model configuration, per-service resource
   and usage limits, logs/trace correlation, safe update and rollback semantics.
4. Staging/production-specific service and AI-state bindings. Export configuration
   and artifact identity, not live credentials, sessions or customer data.
5. Admission into the existing Brain environment allowance with explicit capacity
   accounting. Sharing a Brain slot does not make another container free.

Normal OS/container isolation is suitable only for reviewed trusted code within
its reviewed threat model. Arbitrary customer images, Git repositories or uploaded
Python introduce a separate sandbox, supply-chain, network and abuse-management
product. Defer that general-purpose hosting feature.

Neither open-source LangGraph nor our current FastAPI package requires buying
LangSmith hosting. Optional managed Agent Server deployment is a separate choice;
the official deployment guide lists cloud, hybrid and standalone options.
[Official deployment documentation](https://docs.langchain.com/oss/python/langgraph/deploy).

## Framework Versus Platform Changes

**Small synchronous capability proof:** existing HTTP actions can provide the
execution foundation. Implement the scoped backend/service adapter, parent-safe
result mapping, follow-up/thread mapping, receipt and deadline handling, then
qualify. Do not publish a new framework simply to transport JSON over HTTP.
This is an assessed foundation, not a claim the current end-to-end case works.

**First-class remote specialists:** a Python service is not presently a registered
AI Fabric specialist implementation. An ordinary registered AI Fabric specialist
can instead be configured to use the approved Python-backed action, subject to
its existing capability and write policy. That lets the existing manager select
a specialist without adding a remote execution engine; qualify the composition
and its additional model-call overhead. A generic remote execution adapter would
need to preserve the specialist input/output, authority, cancellation, needs-input
and usage contracts. That is a bounded framework/runtime extension if we decide
native specialist identity is needed; it is not necessary for the initial
Python-backed action.

**Long-running background or callback completion:** not included in this proof.
Use the earlier interoperability assessment for a separately reviewed external
wait/continuation primitive. Do not pretend a synchronous HTTP call provides
durable event completion or full A2A/MCP Tasks support.

## Suggested Delivery Order And Acceptance

1. Connect the existing Vega Python service to a dedicated staging Brain action
   through the scoped adapter. Preserve both current independent windows.
2. Verify READ-only delegation, authorized partial draft WRITE, missing-input
   continuation and saved forms. The model chooses the subtask and valid tools.
3. Test cross-user/tenant/Brain/thread requests, forbidden child tools, protected
   fields, expired/replayed grants and missing parent write authority.
4. Test parent cancellation, child timeout after a successful save, duplicate run
   submission, malformed output and spending exhaustion. No repeated uncertain
   writes or false success responses.
5. Compare the direct Python window with Brain-mediated delegation for the same
   document task: quality, model calls, actual provider cost and wall-clock time.
   The extra manager layer must provide useful coordination, not only overhead.
6. Only after that proof, decide whether Console-managed deployment is worth the
   lifecycle/capacity work. Prefer the approved-image path over arbitrary code.

No hosting or integration change was made for this assessment. Existing caps,
infrastructure, working Brain configuration and both qualified experiences remain
unchanged. The separate widescreen recording exercises the current Python window,
not a fictitious Brain-to-Python integration.

## Evidence Scope

- Platform source inspected on `Platform-V11`; unrelated dirty self-hosted/storage
  work remains in progress and is not counted as a deployed Python capability.
- Framework source inspected at `0808b2d5` in the separate `ai-fabric-framework`
  repository: `DefaultSpecialistClientFactory`, `DefaultAIExecutionGateway` and
  `ExecutionStrategy` show registered in-framework execution, not a configurable
  Python URL transport. This is source evidence, not a release-version claim.
- Python source inspected at functional `51e0cd9404`: `app.py`, `auth.py`,
  `tools.py`, `settings.py`; `/health`, `/v1/runs` and `/v1/cancel` only.
- Prior related design: [managed tasks and external-agent assessment](010_68_MANAGED_INTELLIGENCE_TASKS_AND_EXTERNAL_AGENT_INTEROPERABILITY_ASSESSMENT.md).
