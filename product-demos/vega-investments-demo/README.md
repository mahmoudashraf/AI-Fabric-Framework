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

The renamed dual-interface implementation is live-qualified on staging. The
actual Brain configuration tour and fresh three-turn customer recording are
tracked in [VERIFICATION.md](VERIFICATION.md).
Do not treat earlier adaptive-canvas recordings as evidence for this new journey.

- [Staging application](https://vega-investments-demo.46.224.145.148.sslip.io), behind the existing private demo code.
- Dedicated Brain `dep-9258e18b`, customer `cus-15cb6129`, tenant `ten-f41887a8`.
- [Vega Smart Brain](https://loomai-platform-ui.46.224.145.148.sslip.io/smart-brains/dep-9258e18b?targetProfileId=dtp-coolify-staging-behavior), verified staging v10.
- [Phone-ready recordings](https://tcp-wants-demo-conversation.trycloudflare.com/player.html): actual Console configuration and the three-goal customer journey. Temporary unlisted link; the host Mac and tunnel must remain online.
- [Presenter's guide](DEMONSTRATION_GUIDE.md), including the two real sample PDFs,
  natural-language requests, expected saved values and manual final checks.

## The Experience

The first interface is a conventional portal: Company, Contacts, Tax &
classification, Ownership, Investment and Review. There are 32 editable inputs,
31 required. New sessions start empty, not prefilled from demonstration records.

**Activate AI experience** opens a separate document/conversation workspace.
Actual PDF/TXT/Markdown text is made available through the applicant's authorised
READ tool. Once requested, the configured Smart Brain saves supported draft
facts through the real application API, asks for missing decisions, observes
receipts and validates completion. **Return to forms** exposes those same saved
values. Manual edits and browser refreshes use the same persisted application.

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
model loop. Specialists are not installed or claimed. This is one coherent
application-preparation goal, not a reason to add several agents.

The backend signs short-lived `END_USER` assertions, uses only its server-owned
conversation ID and calls
`POST /api/chat/me/conversations/{conversationId}/messages`. Provider keys never
reach this application or browser. The replacement runtime uses published SDK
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
The Brain retains its existing AI-state database. No new server, vector database,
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
  retrying. This is not a durable background-job service.

## Staging Operations

Use only the existing recovered staging host and Vega resources. Do not resize,
reboot, replace or bulk-start unrelated services. Images are built and checked
in GitHub Actions, then deployed by immutable source tag/digest. Preserve limits,
volumes, ownership, budgets and usage history.

Use normal staff/customer Console authorization and customer Keys & secrets.
Staging API-key login is disabled; do not enable it for a script. The original
bootstrap helper `scripts/configure-staging.mjs` can create a new dedicated demo
with explicit configure/publish/apply flags. For an already published Brain,
edit its current draft normally and retain all immutable versions/releases.

The demo real-model test allowance is the previously approved USD3 total, not
the separate Build with AI budget. This work does not authorize paid capacity
changes. Private credentials, raw execution receipts, videos and temporary
operator helpers remain outside Git or in ignored verification output.
