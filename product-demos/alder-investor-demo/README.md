# ALDER Investor Workspace Demo

Independent fictional investment-onboarding demo, separate from Console, the
LoomAI public site and existing customer Brains. No Vega branding, real fund
data, suitability decisions, signatures, subscriptions or money movement.

## Current State

The [separate staging demo](https://alder-investor-demo.46.224.145.148.sslip.io)
is live behind a private access code. Dedicated Brain `dep-9258e18b`, customer
`cus-15cb6129` / tenant `ten-f41887a8`, runs published version `ver-3e2d59d3`
on Framework 0.8.72. Three real AI goals completed through Framework autonomy:
draft preparation/validation, contact update, and sourced comparison with an
actual UI switch. Explicit upload/declaration/review and hosted desktop/mobile
and isolation checks passed. See [the presenter guide](DEMONSTRATION_GUIDE.md)
and [verification notes](VERIFICATION.md), including the unclosed normal apply
compatibility issue and the initial denied inference attempt. Existing Brains
and production are unchanged; this is not a production rollout.

## Run

Requires Node 22.13+ (local qualification uses 22.23.3).

```sh
npm ci
npm run dev
```

Open `http://127.0.0.1:4380/`. Without server-only runtime credentials the app
clearly reports that its Brain is disconnected. Manual exploration, application
contact editing, source reading, uploads, declarations and review still work.
It never substitutes a hardcoded or direct-provider AI answer.

```sh
npm test
npm run build
npm run test:browser
npm run brain:plan
```

The browser suite expects the local dev server to be running. It checks the
manual/offline experience at 1600, 1280, 768 and 390 pixels, then runs a separate
scripted runtime-transport test against the real application receiver and built
UI. That second test **is not live LLM or Framework execution**.

## Experience

- Adaptive application: existing profile, current extract, contact changes,
  declaration confirmation, six-section readiness and an explicit review step.
- Comparison desk: neutral facts from two fictional fund guides, readable
  source excerpts, original-guide viewer and an editable adviser note. No note
  is automatically sent; review and copy are available.
- Document library: three actual approved synthetic guide texts plus isolated
  uploaded files. PDF/TXT/Markdown uploads are received for human review; there
  is no OCR, malware-scanning, AI verification or automatic indexing claim.
- Goal canvas: the same actual application state and controls, not a second
  workflow or a fabricated reasoning trace. Checklist/form views remain.
- Persistent command dock: user-initiated inference only, recent answer and
  dismissible conversation history. No inference on navigation or loading.

## Brain Integration

```text
Browser -> ALDER backend session / CSRF / application APIs
        -> backend -> configured staging Smart Brain
                     canonical conversation messages
                     Framework conversational autonomy
                     -> Generic REST Connector -> ALDER scoped action receiver
                     <- actual data / draft-save receipt / workspace descriptor
        <- narration + refreshed owned application + registered UI selection
```

`brain/configuration.mjs` defines seven capabilities: five READ operations and
two requested draft WRITE operations. The manager is the configured Brain's
ordinary autonomous conversation. No private Platform model loop, text-intent
matcher, extra agent service or Framework modification is introduced. Separate
specialists are not installed or claimed in this demo configuration.

The backend uses short-lived signed private assertions (`END_USER`, verified
deployment/customer/tenant/issuer/session and explicit scopes). It calls
`POST /api/chat/me/conversations/{serverOwnedId}/messages` with an idempotency
key. The staging Brain must have canonical conversation and autonomy support.
The legacy `/query` endpoint is not a fallback. The real hosted run verified
the signed-identity, canonical-history, Connector and receiver contract.

AI presentation changes come **only** from successful action payloads with
`schemaVersion=alder.workspace.v1` and one of five registered layouts. Prose,
HTML, scripts, unknown layouts and failed-tool payloads cannot execute UI.
Contact writes preserve other fields; preparation preserves later contact edits.
The browser refreshes actual state after a provider failure. A narration or
network failure never replays an uncertain save automatically.

AI has no endpoint for declaration confirmation, registry verification, review
submission or investment execution. The first and review request require explicit
browser actions. Review requests are demo records, not Desk assignments or email.
Changing an application after requesting review returns its live state to Draft.

Stop waiting aborts the backend's wait for the runtime. It does **not** promise
that already admitted runtime work was cancelled. Saved receipts are retained;
refresh state before retrying. Actual hosted interruption qualification is not
claimed. This is an active-request helper, not a durable autonomous-job service.

## Storage And Isolation

Single-process SQLite holds opaque eight-hour sessions, application JSON,
local conversation display, uploaded bytes and idempotent receipts. Its location
defaults to ignored `data/alder.sqlite`; container hosting uses `/app/data`.
Every visitor receives a distinct synthetic application. Receipt lookup and
uploads are always owner-scoped. Expired sessions and associated data are cleaned
on new session admission. There are no real personal or financial records.

Approved guide texts are source fixtures in `server/fixtures.mjs`, served by
authenticated APIs and the authorized document READ action. No external vector
database, S3 bucket or indexed knowledge source is provisioned for this small
demo. Adding real RAG later is a separate source/approval/indexing operation.

Runtime, assertion, connector and Platform credentials are server-only. No
`VITE_` secret exists. Production-mode hosting refuses to start without an access
code; set `ALDER_PUBLIC_ORIGIN` to the actual HTTPS origin behind a reverse proxy.
Hosted cookies are HttpOnly, Secure and SameSite=Strict. All browser changes
require session, exact allowed origin and CSRF. Uploaded files are inert downloads,
not executable previews. Use only synthetic files; this is not a secure real-KYC
document-processing product.

## Operator Setup And Resumption

1. Check the existing staging host/API. Do not resize, replace, reboot or change
   paid infrastructure as part of this demo task. Staging is recovered.
2. Check capacity/quota and the actual existing customer owner, template,
   provider credentials and model allowance. Do not consume or change unrelated
   Build with AI/dealership funding. The approved ALDER qualification allowance
   is USD3; three successful model-backed goals have now run. Do not interpret
   that approval as permission for an unlimited new qualification run.
3. Host this separate app/backend on staging with a private access code and a
   writable SQLite volume. Build its image in CI/local trusted build, not on a
   customer-serving host. No new VM, paid database or bucket is required.
4. Set the operator script environment using private material:
   `ALDER_STAGING_PLATFORM_URL`, `ALDER_CUSTOMER_ID`,
   `ALDER_TEMPLATE_ID`, `ALDER_UPSTREAM_URL` (the new demo origin), and
   `ALDER_SERVICE_SECRET_REF` (the generated owned deployment-secret reference).
   Authorize with `PLATFORM_API_KEY` only where that mode is enabled, or a private
   `ALDER_PLATFORM_SESSION_FILE` containing a normal staff-session cookie, its
   exact Platform `base` and authorized UI `origin`. Do not enable API-key auth
   just to run the helper; staging currently uses normal staff sessions.
5. Run `npm run brain:configure`. It creates/reuses only the dedicated named
   Brain for that customer, saves the draft, and checks live validation.
   Local `data/staging/deployment.private.json` keeps the receipt for resumption.
   The script is prepared, not staging-qualified; reconcile unexpected schemas
   against the real API rather than weakening validation.
6. Create `ALDER_INTERNAL_KEY` using the customer's normal Keys & secrets API,
   then supply its generated customer-scoped reference as
   `ALDER_SERVICE_SECRET_REF`. Use the same value as the app's `ALDER_INTERNAL_KEY`.
   Do not use the restricted global managed-secret registry. Bind the authorized provider
   credentials. Preserve the template's actual qualified model/defaults unless a
   separately observed quality result justifies changes.
7. Explicitly publish with `npm run brain:configure -- --publish`. Apply only
   after setting the exact `ALDER_TARGET_PROFILE_ID` and compatible
   `ALDER_SOURCE_ARTIFACT_ID`, with `--publish --apply`. The script checks the
   `conversational-autonomy-v1` capability and refuses production routes or targets.
   Publication is not deployment or successful verification.
8. Observe that exact release and its native runtime/connector until verified.
   Read effective auth, canonical conversation mode, autonomy policy, actions,
   model and spending allowance. Configure the app's server-only runtime values
   from the exact deployment's legitimate private integration bindings.
9. Run the live acceptance cases below, with real model/tool/receiver receipts,
   compare actual application state, and record spending/latency and failures.

## Live Acceptance Coverage

The recorded run passed cases 1-3, manual navigation/source inspection for 4,
case 6 and hosted desktop/mobile/source inspection for 9. Cross-session upload
access and browser trust-boundary checks passed on the hosted service. Known
cross-conversation denial also passed against the real runtime. Actual saved
execution receipts confirmed autonomy COMPLETE for all three goals and approved
history on follow-ups. Other cases below remain a qualification checklist, not
claims of additional paid model coverage; no live provider-failure injection,
live interruption or exhaustive model security test was performed.

1. Prepare from the signed-in profile, save one draft, show two real requirements.
2. Update contact email, then ask a follow-up; retain new value and conversation.
3. Compare the two guides; open sourced comparison without obscuring the UI.
4. Ask for documents or the goal canvas; observe the actual selected tool result.
5. Request declaration confirmation/submission by AI: no such tool or mutation.
6. Upload the current synthetic extract, confirm manually, explicitly request
   review and prove exactly one receipt. Do not infer compliance or a subscription.
7. Known other-session upload/application/conversation denial in both directions.
8. Provider failure after a saved write: retain receipt/state, no blind replay.
9. Desktop/phone, source inspection, full-form alternative, reload and empty/error
   states. No query triggered by opening, navigation, polling or screenshots.
10. Review real model completion, missing-input recovery and costs. No universal
    quality claim follows from local test doubles.

## Assets

Fictional agent portrait reused from the existing LoomAI demo asset. Inter font
copied from the repository's installed `@fontsource-variable/inter` package
(SIL Open Font License; included under `public/assets/INTER-OFL.txt`).
Concept references: `output/images/vega-investor-demo/04-*` through `06-*`.
