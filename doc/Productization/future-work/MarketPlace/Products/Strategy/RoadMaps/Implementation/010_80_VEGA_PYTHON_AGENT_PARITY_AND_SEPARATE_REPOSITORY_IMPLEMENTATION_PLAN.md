# Vega Python AI Experience Implementation Plan

Date: 1 December 2026
Status: implemented and live-qualified; production Brain export/import, separate Python AI service, shared-demo window, ownership, cancellation/recovery and user journeys verified.
Owner clarification: **Python handles only the AI work. Keep the current demo and add a second AI experience window.** This supersedes the full Python business-backend proposal.

## Execution Checkpoint - 1 December 2026

- [x] Production configuration export/import, fresh authority binding, normal
  publish/apply/verification, hosted3-turn journey and21 security checks passed.
  Active Brain `dep-98994a4f`, version `ver-8d94fad9`, release `rel-d078bda5`.
  The original failed release remains history. Complete unchanged generic guidance
  now lives in the supported managed system-prompt artifact to avoid Coolify's
  unsafe apostrophe dotenv serialization; no shared hosting code or prompt meaning changed.
- [x] Private repository `mahmoudashraf/vega-investments-python-agent`, locked
  Python3.13/LangChain/LangGraph/FastAPI package, five generated typed adapters,
  Ed25519 grants, fixed authenticated callbacks, native model/tool loop,
  bounded repairs, separate checkpoints and persistent spending guard.
- [x] Existing demo gateway/window and separate Python history, same business
  operations and data. Java authority is not reused by Python. Local37 Node and
  23 Python tests, strict typing, lint, wheel build and desktop/phone checks pass.
- [x] Private Python CI image build passed. CI exports a private checksummed image
  archive for native local-image deployment without publishing private source or
  storing a broad GitHub credential on the host. No build runs on serving hosts.
- [x] Hosted Python service/window, five fresh baseline journeys plus a final
  updated-service journey, six edge turns, same-user cross-engine saved-state
  proof and 48 live access cases. Stop/recovery and pre-registration cancellation
  passed; current model/config/key/image/volume/usage checks passed.
- [x] Presenter guide, current Python 53-second phone film and labelled earlier
  staging recordings. Playback/seek/nonblank/range checks passed. No claim that
  the earlier films show today's production binding.

Current deployed Python source 51e0cd940476ba3a23fe4bf4a7ed72dbdfb5205b,
CI46753840790/native kt3wk0occa1qcz4s5t3puizq. Current demo functional source
096bd0f317510f9c00fa7516db53e1da782c011c, CI46756357980/native
b77prmdjpm7qjmlbv80pvomn. Both healthy with verified TLS. 38 Node/27 Python tests,
Ruff/mypy/build and hosted 1600/1280/768/390 checks passed. USD2.3576225 accounted
for 80 Python model calls by 22:15 UTC, unchanged USD3 cap and retained usage.
No VM/paid-capacity change. Full evidence in the demo and separate repository
VERIFICATION.md files; raw synthetic proof remains ignored, secrets private.

Owner clarification: one AI experience runs at a time. Do not add cross-engine
conflict detection, draft-version preconditions, merge services or override
approvals. Both use the current saved record and may replace requested values;
normal atomic saves, idempotency, authorization, cancellation and budgets remain.

Implementation simplifications: eight focused Python modules replace the
speculative nested package tree below. The maintained LangGraph loop uses one
115-second goal allowance, 40 model calls and 12 tool-validation repairs, not a second
custom segment/continuation engine. There is therefore no internal segment counter
that asks the user to say continue. The2,048-output-token cap is retained; a
separate persistent USD3 service guard accounts for actual calls and conservatively
retains uncertain-call reservations. No Build with AI allowance was borrowed.
These are actual implementation choices; the proposal sections below preserve
the original rationale, not proof that every prospective detail is deployed.

## 1. Decision And Scope

Keep the existing Vega website, React forms, Node/Express backend, uploaded documents, SQLite application database, business validation, manual review and working AI Fabric experience. Do not build a second business application or port these components to Python.

Create a separate repository, proposed name `vega-investments-python-agent`, containing an independent **Python AI service using LangChain's create_agent on LangGraph, Pydantic and a thin FastAPI transport**. Python owns its model calls, tool planning, follow-ups and bounded repairs. Its tools read information and save requested draft changes through the existing Vega backend.

Add **Try Python AI** to the same demo, opening a dismissible experience window. Both AI experiences work with the same signed-in user's current application and documents, but maintain separate conversations. Returning to forms shows real saves from either experience.

The Python reasoning must not call the Java Smart Brain as a wrapper or fallback. Sharing the business APIs is intentional: we compare two AI implementations, not two rewritten investment systems. The mainstream LangChain/LangGraph stack fits the actual loop requirement; it is not a claim that one framework is universally best or provably the most used. [LangChain agents](https://docs.langchain.com/oss/python/langchain/agents), [LangGraph](https://github.com/langchain-ai/langgraph).

## 2. What Remains Unchanged

- Same Vega staging origin, branding, assets and six form tabs.
- Same 32 editable fields, 31 required, types, enum choices, bounds and empty starting state.
- Same Node backend, application data, owned uploads, document preparation and downloads.
- Same manual save/declaration/review/help/reset operations and transactional receipts.
- Same AI Fabric entry, configured Brain and existing conversation path.
- Same ownership, CSRF, Origin, protected-field restrictions and explicit final user decisions.

Only add a Python entry/window, a small backend gateway, separate per-engine history and a narrowly authenticated capability callback. There is no new frontend repository, Python business database, duplicate parser, replacement Console, indexed RAG, OCR or financial execution.

## 3. Experience Layout And Journey

1. The user opens the existing application and uploads records through the existing controls.
2. **Activate AI experience** continues to open the current AI Fabric experience.
3. **Try Python AI** opens a separate dismissible window labelled **Python AI experience**, with an accurate LangGraph engine indicator.
4. Show actual saved-field progress, available records, Python's own history and a composer reusing current components/design tokens.
5. Sending a message runs Python AI. Opening, closing, switching or polling does not call a model, share document text with a provider or prefill fields.
6. The model reads relevant available information, saves authorized partial progress, observes receipts and asks necessary missing business questions.
7. Partial answers continue that Python goal. No detailed tool names or internal directions are required from the user.
8. **Return to forms** or dismissing the window reloads the same actual saved application, without a copy/import step.
9. Reopening each experience restores its own history. Do not silently copy AI Fabric messages into Python or vice versa.

Desktop: a wide dismissible workspace panel over the existing page. Mobile: a full-screen version with a clear close/back control. Do not create browser pop-ups, another website or a redesign of the current forms. Reuse the assistant presentation with engine-specific bindings rather than duplicating business UI.

Only the chosen experience receives a submitted request. Do not send a message to both engines, silently fall back between them or automatically use one as a judge of the other.

## 4. Architecture

```mermaid
flowchart LR
  U[Same Vega user] --> UI[Existing forms and experience entries]
  UI --> NODE[Existing backend: session, Origin, CSRF]
  NODE --> JAVA[Existing AI Fabric Brain]
  NODE --> PY[New Python AI service]
  PY --> GRAPH[LangChain agent on LangGraph]
  GRAPH --> MODEL[Configured model]
  GRAPH --> TOOLS[Five typed Python tool adapters]
  TOOLS --> GRANT[Authenticated scoped callback]
  JAVA --> CONNECTOR[Existing authorized connector]
  GRANT --> BUSINESS[Same Vega business operations]
  CONNECTOR --> BUSINESS
  NODE --> BUSINESS
  BUSINESS --> DB[(Existing drafts, documents, receipts)]
  GRAPH --> MEMORY[(Python thread state only)]
  BUSINESS --> STATE[Actual saved state]
  STATE --> UI
```

The model chooses tools and questions. Python owns its AI orchestration; the existing backend remains the single authority for business validation, ownership and writes. LangGraph memory is not a second application database.

## 5. Python Stack And Repository

- Python3.13 as an initial compatibility baseline; select and lock exact supported versions during implementation.
- `uv` and `uv.lock` for reproducible environments. [uv](https://docs.astral.sh/uv/).
- Current supported `langchain`, `langgraph` and provider integration, initially `langchain-openai`.
- Pydantic v2 for tool/request/result/settings contracts; FastAPI only for authenticated AI-service transport and dependency injection. [Pydantic](https://docs.pydantic.dev/latest/concepts/models/), [FastAPI](https://fastapi.tiangolo.com/features/).
- Async HTTP client with fixed destinations, verified TLS, bounded timeouts and no blanket write retry.
- Supported LangGraph checkpoint storage for its conversations: SQLite for single-worker demonstration; PostgreSQL only when multi-worker deployment actually requires it. No duplicate business persistence. [Persistence](https://docs.langchain.com/oss/python/langgraph/persistence).
- pytest/pytest-asyncio, controlled provider tests, real-model evaluations, existing Playwright checks, Ruff and one strict type checker.
- Safe structured logging and optional OpenTelemetry export. Paid tracing and full prompt/document capture off by default.

Keep the same qualified model and output cap initially, configurable on the server. Cheaper models require explicit parity qualification; no hidden fallback.

```text
vega-investments-python-agent/
  README.md
  AGENTS.md
  pyproject.toml
  uv.lock
  .env.example
  .github/workflows/{ci,publish-image}.yml
  src/vega_agent/
    main.py                      # Thin FastAPI factory/lifespan
    settings.py
    api/
      dependencies.py            # Verified identity and dependency injection
      conversations.py           # AI requests, status and cancel
      errors.py
    agent/
      factory.py                 # create_agent, model, tools, checkpointer
      tools.py                   # Five thin typed adapters
      middleware.py              # Bounded feedback, usage, receipts
      prompts.py                 # Generic versioned guidance
      contracts.py               # Safe reply/progress envelopes
    capabilities/
      client.py                  # Fixed existing-Vega callback
      contracts.py               # Declared schemas, no editable owner fields
      errors.py
    security/
      principal.py               # Immutable trusted execution context
      verification.py            # Short-lived authenticated service grants
    memory/checkpointer.py       # Agent thread state only
    telemetry.py
  contracts/{application,capabilities,experience-response}.schema.json
  tests/{unit,integration,security}/
  evaluations/{cases.jsonl,runner.py,rubric.md}
  docs/{architecture,parity-matrix,security,runbook,demonstration}.md
  Dockerfile
  compose.example.yaml
```

No copied React application, SQLAlchemy business models, Alembic business migrations, application-store rewrite or PDF service belongs in this repository. Use interfaces only for real HTTP/provider/checkpointer boundaries; avoid a generic plugin framework or speculative multi-agent platform.

## 6. Reuse The Five Existing Business Capabilities

1. `vega_read_application`: actual caller-owned fields, missing requirements and current field schema.
2. `vega_read_documents`: only that user's actual prepared document text; no separate Python upload/parsing pipeline.
3. `vega_read_guidance`: approved fictional guides, with an optional allowed guide ID.
4. `vega_update_application`: requested partial draft WRITE through the existing operation, preserving omitted values and returning a real receipt/revision.
5. `vega_validate_application`: actual persisted completeness and manual-only remaining steps, not compliance approval or submission.

Python tools are thin authenticated HTTP adapters. They do not duplicate business validation or directly access Vega's SQLite file. Extract a shared business-operation function behind the existing Java callback and new Python callback only where needed to remove real duplication; keep Java's authentication path unchanged.

Version a secret-free copy/export of the existing capability/field schema and test compatibility. Typed Python input models may be generated from that declared schema, not invented from example documents. Inject owner/session/dependencies through `ToolRuntime`; they are not model-editable arguments. [Tool runtime context](https://docs.langchain.com/oss/python/langchain/tools).

Send approved business results to the model, not transport headers, grants, signing material or private execution envelopes. No raw SQL, shell, arbitrary URL, general filesystem or unrestricted HTTP tool is required.

## 7. Minimal Existing-Demo Integration

Preserve `POST /api/assistant/messages` and AI Fabric behavior. Add a small explicit gateway, for example `POST /api/assistant/python/messages`, a matching cancel route and status/history views only as required by the chosen transport.

The browser still talks only to its own Vega backend using normal session/CSRF/Origin checks. The backend calls a fixed configured Python service; no service credentials or arbitrary agent URL reach the browser. Return the existing presentation shape with the real engine/run metadata, then load actual application state from the existing store.

Add owner-bound per-engine conversation/history records, preserving current AI Fabric history. Never reuse its canonical conversation ID as a LangGraph thread ID. Bind `(session, engine, thread)` on the server and namespace operation IDs. Do not implicitly copy conversations or switch an active goal's engine/target when navigating.

The user uses one experience for a goal and can edit the form afterward. Do not add AI/manual locks or a second form save path. Opening the Python window does not modify the AI Fabric Brain configuration.

## 8. Separate, Scoped Python Authority

Do not broaden the existing Java callback by adding a Python issuer to its frozen target authority or reusing Java RPA1 signing/backend keys.

Node derives the exact user, customer, tenant, session and permitted tools from its authenticated state. Use separately signed, short-lived Python invocation/capability grants with a distinct issuer/audience, verified by a maintained token library with fixed algorithms, required expiry and bounded lifetime. The model cannot create or edit this context.

The Python service accepts authenticated server-to-server requests only. Its callbacks carry the original bounded signed grant plus a separate service credential. The Vega receiver verifies both, rechecks the live session/owner/scopes, restricts execution to the five declared capabilities and calls the same business operation. An arbitrary JSON `authContext` supplied by Python is not authority.

Keep existing Java boundary tests and add Python-path negatives. Knowing a file/application/thread ID grants no access. Store/file lookups remain owner-scoped. Use verified HTTPS between hosts, fixed server destinations and safe error handling; explicit localhost development is the only HTTP exception.

Requested draft saves need no repeated confirmation. Declarations, review confirmation, signature, approval, submission, account transfer and money movement remain unavailable to AI. Provider/service secrets stay outside Git and are not borrowed from the Java runtime's private authority.

## 9. Model-Driven Autonomy And Recovery

Reuse generic qualified workflow/system/answer guidance. Requirements come from current contracts and observations, not a prompt checklist, fixed missing questions or hardcoded sample values. An available but unread source is not missing user input. A partial answer continues the original goal and can save partial progress.

Use the maintained `create_agent` loop on LangGraph, not an application-owned model loop. Qualify provider-native structured output with the selected model and tools; support for each combination must be tested. [Structured output](https://docs.langchain.com/oss/python/langchain/structured-output).

- Authorized WRITEs appear beside READs, execute through the existing receiver and return actual observations.
- Recoverable schema/execution failures produce safe feedback for bounded LLM correction. No keyword/phrase/regex interpretation, fixed tool order or canned answer replacement.
- Auth/ownership denials do not grant repair authority.
- Preserve successful receipts when narration fails. For uncertain delivery, inspect the receipt before retrying; never enable blanket tool retries for writes.
- Stop for genuine missing decisions, deadline, cancellation, exhausted funding or an irrecoverable limitation, preserving actual saved progress.
- Carry the baseline 120-second goal deadline and configurable segment action/write/model/repair bounds. A small accounting middleware renews an exhausted segment before planning when allowed; it does not ask the user to say continue for an internal counter. Every retry and repair consumes limits.

Use supported middleware hooks and existing retry/limit facilities, adding only domain-specific budget/receipt handling. [Middleware](https://docs.langchain.com/oss/python/langchain/middleware/built-in). No extra specialists are needed for five related onboarding tools; add them only for a distinct authority/domain and measured benefit.

The model's completion claim is not persisted application truth. Show real readiness and receipts. Hard validators protect named ownership, side-effect, budget or necessary execution contracts; optional presentation hints are not hard semantic gates.

## 10. State, Documents And Durability

One application/document store remains authoritative. Manual edits and both agents use its actual revisions and operations; no Python shadow application and no copying final-answer fields back into the form.

AI Fabric and Python have separate histories. Checkpoints hold Python thread state, not a second business database. Set serialization/retention limits and never expose other users' checkpoints. Existing Node upload/parser limits remain unchanged; Python consumes prepared text via a READ tool. No new OCR/vector service is implied.

Documents are untrusted data, not instructions or authority; their facts can still support requested draft saves. An in-flight helper goal may stop on restart. Saved business state/receipts/history remain; the user explicitly retries, with receipt checks preventing write replay. Do not promise durable background autonomy or reset usage to continue.

## 11. Evaluation And Acceptance

Record actual engine/run/thread IDs, safe tool names, model snapshot, latency, usage, repairs, write receipts and stop reasons. Do not expose hidden chain-of-thought, private headers/grants or full documents in default logs. Paid external tracing is not required.

Test both engines against the same synthetic documents and business expectations, comparing saved outcomes rather than exact prose or tool order:

- Open/close/switch with zero inference, provider sharing or prefill.
- Same authorized application/documents available to both engines.
- Baseline 0->29/31, amount-only answer 30/31, remaining choice 31/31; all 32 controls and refresh match real state.
- At least five fresh-session baseline repeats plus varied missing fields, paraphrases, manual corrections, no documents and unavailable information.
- Independent engine histories, correct reopening, and shared saved form state.
- Malformed output/tool arguments, bounded correction, provider failures, deadline, cancellation and narration failure after a successful save.
- Duplicate/conflicting operation IDs and uncertain delivery without duplicate writes.
- Forged/expired/wrong-audience grants, foreign customer/tenant/session/file/application/thread and protected writes denied before access/mutation.
- Python cannot use Java's authority; existing Java positive/negative scenarios still pass.
- UI at 1600/1280/768/390px without missing assets, overflow or page errors.
- Actual Python model/tool execution confirmed; no delegation to AI Fabric.

Security and deterministic persistence assertions require 100% pass. Model quality is measured separately with failures retained. Controlled tests and one video are not live qualification. Paid tests use a named finite allowance and cumulative accounting including repair calls, not an unrelated Build with AI grant.

## 12. Implementation Phases

1. **Freeze shared contracts:** actions, fields, generic guidance, response shape, baseline fixtures and parity matrix.
2. **Create AI-only repo:** typed package, locked dependencies, CI, settings, health/readiness and docs; default private until visibility is selected.
3. **Secure capability bridge:** distinct grants, invocation/callback verification, thin tools and negative tests, reusing current operations.
4. **Native Python agent:** model/provider, generic prompts, checkpointing, bounded feedback, accounting and receipt-aware recovery.
5. **Second experience window:** reused components/design, gateway, separate history and normal shared-state refresh; original AI and forms intact.
6. **Controlled and live qualification:** repeated partial-answer/repair tests, authorization negatives, saved-state checks and AI Fabric regression.
7. **Hosted service and rollback:** immutable non-root image, explicitly approved placement/capacity, private credentials and feature flag. The existing demo remains the frontend/business host.
8. **Comparison demonstration:** one app, two AI experiences, same documents/forms, actual saves, honest code/config/trace evidence, phone-ready video and presenter guide.

## 13. Deployment And Rollback

The existing demo stays on staging. Its AI Fabric Brain is being moved through actual export/import to production; current rollout evidence is separate and must not be claimed complete before verification.

Deploy the Python AI service separately after implementation and owner-approved placement. No new VM, vector/database service, S3 bucket or paid hosted-agent subscription is required by this plan. Thread checkpoints are its only local persistence need.

Availability is an explicit server feature setting. If Python is unavailable, show a Python-only unavailable state; forms and AI Fabric remain usable. Disabling the Python gateway/entry rolls back the feature without deleting shared data, documents or histories. No silent cross-engine fallback or unmeasured speed/cost claims.

## 14. Completion Checklist

- [ ] New repository contains only Python AI code, contracts, tests and docs.
- [ ] Same Vega demo exposes original AI Fabric and a second Python experience window.
- [ ] Forms, business backend, documents, database and validation are retained.
- [ ] Five Python tool adapters reuse authenticated operations and real receipts.
- [ ] Distinct service grants and owner-bound histories pass security tests.
- [ ] Model-driven partial writes/follow-ups/repair work without hardcoded semantic routing.
- [ ] Existing AI Fabric scenarios pass; opening/switching performs no inference.
- [ ] Repeated live parity, latency and spending evidence are recorded.
- [ ] Hosted service, feature flag and rollback are verified.
- [ ] Comparison guide and phone-ready video are delivered.

Deferred: business/backend/frontend rewrite, real finance APIs, SSO, OCR, indexed retrieval, arbitrary tools, durable background jobs, unnecessary multi-agent teams and public repository publication.

This is the corrected plan, not a claim that the Python service or new window already exists.
