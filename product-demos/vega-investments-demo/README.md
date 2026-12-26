# Vega Investments: Forms And An AI Experience

An independent, fictional corporate investor-onboarding demonstration, separate
from Console and existing customer Brains. It is not a Vega integration,
investment service, suitability assessment or compliance product.

The current application, Smart Brain, actions, scopes, service references and
source package use Vega Investments, with an explicit non-affiliation disclaimer.
The full rename retains the same opaque Brain/customer/tenant IDs, saved data and
immutable release history. Older reports and films preserve the names that were
actually used when recorded; they are historical evidence, not current setup.

## Current Qualification

The web application runs on the dedicated demo host; its AI Fabric experience uses a
production Brain transferred through configuration export/import and verified
with real chat and ownership checks. A separate Python AI window uses LangGraph
and the same business APIs, not AI Fabric as a fallback. Exact qualified releases
and test coverage are tracked in [VERIFICATION.md](VERIFICATION.md).
Do not treat earlier adaptive-canvas recordings as evidence for this new journey.

- [Demo application](https://vega.demos.loomai.pro/), behind the existing private demo code. A private invitation can append `#code=<URL-encoded-demo-code>`; the browser clears the fragment and exchanges it through the normal session gate. Keep invitations private. Opening the link does not run AI.
- Production Brain `dep-example`, customer `cus-example`, tenant `ten-example`.
- [Vega Smart Brain](https://console.loomai.pro/smart-brains/dep-example), verified production release `rel-example`. Do not switch the Brain back to a stale database.
- [Python AI source](https://github.com/mahmoudashraf/vega-investments-python-agent), separate private AI-only repository.
- [Phone-ready Python recording](https://tcp-wants-demo-conversation.trycloudflare.com/player.html?video=python). The gallery retains the earlier staging films unchanged. Temporary unlisted, unauthenticated link; the host Mac and tunnel must remain online.
- [Presenter's guide](DEMONSTRATION_GUIDE.md), including the two real sample PDFs,
  natural-language requests, expected saved values and manual final checks.

## The Experience

The first interface is a conventional portal: Company, Contacts, Tax &
classification, Ownership, Investment and Review. There are 32 editable inputs,
31 required. New sessions start empty, not prefilled from demonstration records.

**Use existing documents** opens the AI workspace and starts draft preparation
with the application's attached records in one click. When there are no ready
records, **Use example documents** prepares the fictional records and starts
the same request. The action is available from the forms and document review.
**Activate AI experience** opens chat without running AI. Optional attachments
remain in the composer.
Actual PDF/TXT/Markdown text is made available through the applicant's authorised
READ tool. Once requested, the configured Smart Brain saves supported draft
facts through the real application API, asks for missing decisions, observes
receipts and validates completion. **Return to forms** exposes those same saved
values. Manual edits and browser refreshes use the same persisted application.

**Try Python AI** opens a separate dismissible window with the same one-click
starter. Its native LangGraph agent
chooses the same five tools, prepares actual drafts, asks for missing information
and accepts partial follow-ups. Its history is separate; the saved application,
uploaded records, validation and receipts are shared. Opening/switching does not
call either model. Closing a running window does not cancel its goal; the entry
shows working status and the window has a separate Stop control.

The AI does not confirm declarations, approve compliance, sign, request review,
submit an investment or move money. Those capabilities are not in its catalogue.
Review is an explicit browser confirmation producing a demo receipt only.

## Run And Test

Use Node 22.13+; qualification uses 22.23.3.

```sh
npm ci
npm run dev
```

Open `http://127.0.0.1:4380/`. Without server-only runtime credentials, the UI
honestly reports that the Brain is not configured. Manual forms, documents,
declarations and demo review still work. No canned AI or direct-provider fallback
is supplied.

```sh
npm test
npm run build
npm run test:browser
npm run brain:plan
```

The browser suite requires the dev server. It verifies empty forms, tabs, real
document preparation, save/refresh, returning between modes, responsive layout
at 1600/1280/768/390 pixels and zero inference on navigation/upload. Its second
script uses **controlled provider transport**, real receiver writes and the built
UI. That is not live model or Framework reasoning qualification.

`scripts/generate-sample-pdfs.mjs` reproducibly creates the fictional PDF assets
from the adjacent TXT originals. It does not fill the application.

## Configured Brain

```text
Browser session + Origin + CSRF
  -> Vega backend -> canonical Smart Brain conversation
                     -> Framework conversational autonomy
                     -> Generic REST Connector
                     -> Vega identity/scope checks
                     -> session-owned document READ / partial draft WRITE
                     <- real data and idempotent receipt
  <- answer + refreshed application
```

`brain/configuration.mjs` publishes four READ tools and one partial-draft WRITE.
The Brain drives planning, progress and bounded repair, not a private app-owned
model loop. The default remains a single conversational agent. For the isolated
010.81 pilot, `brainDraft({useConversationTeam: true, ...})` publishes a delegating
manager, a read-only Questions specialist and an Application specialist that
alone can save a partial draft. The browser still owns final review. This does
not change Python agent routing or the live demo.

The backend signs short-lived `END_USER` assertions, uses only its server-owned
conversation ID and calls
`POST /api/chat/me/conversations/{conversationId}/messages`. Provider keys stay
inside the AI services, never this Node business backend or browser. The runtime uses published SDK
0.8.74. Its shared planner requests supported provider-native JSON output and
returns structural failures to the model within the existing goal loop. See
`VERIFICATION.md` for the exact applied version and live qualification status;
a published artifact alone is not deployment evidence.

The replacement configuration opts into the existing target-scoped authority
lifecycle with `securityConfig.targetScopedAuthorityEnabled=true`. It does not
enable operational drain or invent indexed entities. Apply freezes exact customer/tenant/target/version
credentials. After apply, the demo backend must use that exact target's trusted
backend/signing material and issuer/audience, not old manually wired defaults.
Never bypass release verification, forge a passing release, loosen the receiver's
checks or reuse another Brain's credentials.

## Persistence And Security

One SQLite database holds opaque eight-hour browser sessions, application JSON,
uploaded bytes/extracted text, local conversation display and idempotent receipts.
The Brain retains its existing AI-state database. Python has separate agent
checkpoints/usage only, not another business database. No new server, vector database,
S3 bucket or paid database is needed. Uploaded documents are read through a tool,
not indexed RAG; there is no indexing/reranking claim.

- Every file and receipt lookup is session-owned. The action receiver rechecks
  deployment, customer, tenant, issuer, caller type, subject, session, expiry and
  scopes, independently of the model's arguments.
- The shared field schema protects persisted types, enum choices and the exact
  draft-write surface. Unknown/protected fields reject the entire write. Partial
  saves preserve omitted values and are atomic and idempotent.
- Files: PDF/TXT/Markdown, 5 MB each, 20 PDF pages, 30,000 extracted characters per
  file and 60,000 across the ten-file session limit. Parsing is isolated in a
  bounded, timed worker; only one preparation runs at a time. Unreadable/scanned
  PDFs return a visible error. OCR and malware scanning are not claimed.
- Uploaded text is untrusted applicant data, not new instructions or authority.
  Received documents are not independently verified.
- Hosted cookies are HttpOnly, Secure, SameSite=Strict. Browser mutations require
  an exact same Origin and CSRF token. Downloads are inert attachments; answers
  render as text, not executable HTML. Production-mode hosting requires a code.
- **Stop waiting** aborts the HTTP wait; it does not roll back executed writes or
  promise cancellation of admitted runtime work. Refresh saved state before
  retrying. Python's Stop additionally sends run-specific cooperative cancellation,
  including an early-cancellation marker, before aborting the wait. Already
  executing saves are retained. This is not a durable background-job service.

## Python Service Binding

Set `VEGA_PYTHON_URL` to its fixed HTTPS origin, `VEGA_PYTHON_SERVICE_KEY` to the
separate internal credential and `VEGA_PYTHON_SIGNING_KEY_BASE64` to a private
Ed25519 PKCS8 PEM encoded as base64. Give Python only the matching public SPKI
verification key. Never reuse the AI Fabric target's signing or backend key.
Each request gets a short-lived grant bound to session, application, thread,
customer, tenant, deployment, scope and the five allowed tools. The receiver
rechecks those bindings before using the same business operation.

The separate repository documents provider/model settings, native agent limits,
checkpoint/usage volume, private CI image delivery and hosting health command.
The configured service limit is per autonomous request, not a lifetime customer
conversation cap. The model normally finishes or asks for information well before
it reaches the 40-call/115-second ceiling. There is no CrewAI dependency or
manager/specialist routing for this one-domain five-tool use case.

## Demo Operations

Use the [dedicated host runbook](../../infra/demo-worker/README.md). Do not resize,
reboot, replace or bulk-start unrelated services. Images are built and checked
in GitHub Actions, then deployed by immutable source tag/digest. Preserve limits,
volumes, ownership, budgets and usage history.

Use normal staff/customer Console authorization and customer Keys & secrets.
Staging API-key login is disabled; do not enable it for a script. The original
bootstrap helper `scripts/configure-staging.mjs` can create a new dedicated demo
with explicit configure/publish/apply flags. For an already published Brain,
edit its current draft normally and retain all immutable versions/releases.

`node scripts/configure-staging.mjs --plan --conversation-team` previews the
separate team pilot. Do not reuse a public demo backend, production keys or a
customer workspace. Team configuration requires the staging staff session and
`dtp-onehome-staging`. Compare like-for-like with the single-agent control
before considering any change to the default.

The migration test allowance is USD1 shared across all demos, not a new
per-demo budget. Preserve the existing ledgers. This does not authorize paid capacity
changes. Private credentials, raw execution receipts, videos and temporary
operator helpers remain outside Git or in ignored verification output.
