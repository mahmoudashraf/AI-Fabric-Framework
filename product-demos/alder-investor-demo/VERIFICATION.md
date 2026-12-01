# ALDER Verification - 1 December 2026

## Passed Locally

- `npm run build`: Vite production bundle built successfully.
- `npm test`: 21 backend and contract tests passed, zero skipped.
- `npm run test:browser`: 24 manual/offline/responsive scenarios and four
  adaptive-receiver scenarios passed. Captured application, comparison,
  documents and canvas at 1600x1050, 1280x900, 768x1024 and 390x844.
- Browser checks observed no JavaScript page errors, missing image assets,
  horizontal page overflow or overlap between the main scroll area and the
  docked command component.
- Session reload, draft contact saves, keyboard-contained document panels,
  source inspection, actual upload/confirmation/review receipts and full-form
  editing were exercised through the browser.
- Backend tests include two known real demo sessions and an actual owned
  uploaded document. Other-session reads and forged trusted-context combinations
  fail; a successful owner read does not imply cross-owner access.
- Connector calls require exact deployment/customer/tenant/issuer/subject/session,
  expiry and action scope. Browser mutations separately require session, exact
  origin and CSRF. Write replay returns the same receipt; changed payloads using
  the same key fail. Failed atomic writes roll back state and receipt together.
- API tests verify no available AI tool can confirm declarations or submit an
  investment. Upload receipt is explicitly not compliance verification.
- The typed-rendering test ignores narrative JSON, failed tool output, unknown
  schemas, unregistered layouts and extra executable fields.

## Test Qualification Boundaries

The adaptive browser test uses a scripted runtime transport and invokes the real
application receiver with the same verified-context shape as the Connector.
It proves request shaping, real application writes, receipts, the descriptor
handoff, view switching and history persistence. It does **not** run the LLM,
Framework planner, real signed-assertion validator or deployed Connector.

After staging recovery, normal staff-session authentication created dedicated
customer `cus-15cb6129`, tenant `ten-f41887a8`, Brain `dep-9258e18b` and draft
`drf-71eafcc2` through the ordinary APIs. First validation correctly rejected two
`WRITE` access modes. They were corrected to the actual `WRITE_ONLY` contract;
the next live validation was publish-ready, with only the expected warning for
no indexed entity types. Failed and successful receipts are preserved privately.
No Framework/Platform validator was changed. No publication, apply, new running
container or real inference has yet occurred at this checkpoint.

The first browser attempt exposed the local Vite/API origin mismatch, which was
fixed using an explicit allowed local origin, not disabled CSRF. It also exposed
command-dock overlap; the main pane now has its own reserved scroll area. Harness
fixes waited for the persisted checkbox update and actual image loading rather
than treating asynchronous UI state as immediate. Subsequent full checks passed.

## Pending On Staging Availability

- Host the isolated demo app with a private access code on the existing staging
  infrastructure; no VM/capacity/billing change is approved or performed here.
- Create the dedicated ALDER Brain, bind owned credentials, validate, publish,
  apply the exact compatible runtime and observe hosted verification.
- Read effective canonical conversations, autonomous policy, auth, model and
  finite spending allowance. No paid ALDER inference has been submitted.
- Run the real-model acceptance journeys listed in README, including actual
  Connector calls, receiver receipts, cross-session conversation denial,
  uncertain-write recovery and desktop/phone behavior.
- Record model quality, completion/recovery reliability, token usage and costs.

The owner has now confirmed staging is running. Its ordinary API is healthy;
legacy operator API-key mode returned 401, while normal authorized staff login
succeeded. Authentication was not relaxed. No existing Brain, production app,
Platform/Framework code, shared secret or budget was modified.
SQLite upload data, screenshots, browser reports and credentials remain ignored.
