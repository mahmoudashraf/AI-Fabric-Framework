# ALDER Verification - 1 December 2026

## Authorization Fix And Replacement Journey - Current Work

This section supersedes the older recommendation-only authorization findings
below. It does not reinterpret historical failed releases as passing.

- Runtime/connector commit `6ef198c434d6ccbf38253c97b5153007d7ef35dd`, CI run
  `46566724010`, immutable image digest
  `sha256:1e1332ce6736122ed22d43e738122196bd87fba76c425af380c5181b6157d4d4`.
  SDK remains 0.8.72. CI passed after retrying a Maven Central HTTP429 publish
  failure; no test gate was skipped.
- Defaults now allow 5000ms connection establishment, 10000ms connector authz
  and 15000ms outer runtime authz. Both hops still deny on any failure.
- 197 focused runtime/connector tests passed. Live fresh-JVM tests against the
  new image passed 12/12 valid cold/warm checks. Cold inner calls took up to
  4101ms. Eight changed-identity/scope/expiry cases explicitly denied.
- A loopback-only temporary service that **always denies** forced a real
  100ms authorization timeout on the canonical chat route. The result was
  unsuccessful, `authorizationCheck.reason=TIMEOUT`, zero actions, and the
  accurate “could not verify your access” answer. No model invocation occurred.
- The real authorizer and normal limits were restored. A signed request for a
  nonexistent end-user session still returned “Access denied by policy”, with
  zero actions and no availability reclassification. Injection did not grant
  access, alter any customer permissions or bypass certificate verification.
- Staging Platform commit `4f4aa9b1fa7c9089d997bc82f39c07b2b0bb3eec` corrects
  native Coolify start/stop/restart to POST. 57 focused tests and CI passed.
  Normal release `rel-c166f12c` provisioned the new runtime and connector.
  Its post-verification **failed** because the older manually wired private
  demo has no frozen target-authority snapshot. That result is retained.
  A first replacement release `rel-86e69729` correctly stopped on operational
  drain's indexed-entity prerequisite; no dummy entity or false absence claim
  was added. The replacement now explicitly opts into the existing target-scoped
  authority lifecycle, independently of drain. No verification bypass is used.

Replacement UI: empty six-tab application, 32 editable fields (31 required),
separate AI experience, bounded real PDF/TXT/Markdown extraction, shared saved
fields and a scoped partial-draft WRITE tool. Serving app source `51861ac99`,
version `ver-0abaf4ad`, normal Platform release `rel-3dbb91ad` passed apply and
verification. The app uses the frozen target's private authority, not manually
invented administrator chat credentials. It starts new sessions with distinct
application UUIDs; old demonstration cookies are not resumed.

Current repeated checks passed 29 API/contract tests, local browser cases at
1600/1280/768/390px, controlled provider transport at 1600/390px and hosted
desktop/phone checks. They cover all 32 saved inputs, manual declarations,
refresh persistence, actual PDF preparation, CSRF/Origin enforcement, no automatic
inference and cross-session isolation. Controlled replies are **not model quality**.

Two real-model attempts on SDK 0.8.72 failed qualification. The first stopped
after a READ with zero saved fields. The next read both documents and genuinely
saved 29/31 required fields, then failed structured completion with `NO_JSON_FOUND`.
The successful write and its receipt remained intact. Neither recording is
presented as a successful replacement walkthrough.

The generic runtime ingress fix `d0a47199f` binds verified customer, tenant and
Brain claims to configured target ownership, including correctly signed foreign
claims. Runtime CI `46576496649` passed. Both live 21-check security matrices
passed: foreign ingress claims 401, known other-user conversations 404 before
inference, known other-user application reads/writes 403, protected fields 400,
and owned writes 200. Victim application and conversation content stayed unchanged.
The expiry of the fresh caller token is excluded from stored-history comparison;
all other claims and history remain checked. Release `rel-53153001` is still
awaiting native health completion at this checkpoint, not marked verified early.

Framework candidate 0.8.74 (`4f07e88b`) connects existing provider-native JSON
output to the shared workflow planner and keeps repair instructions out of its
customer message. Failure injection passed several malformed decisions, one
governed write and a malformed completion, followed by model repair with one
write total. Broader local core/chat/provider suites passed; full public CI is
pending. Three paid-provider tests are intentionally disabled without credentials.
Prepared ALDER version `ver-6f8caf2a` allows six corrections per segment and eight
consecutive no-progress decisions. Publication is not application: it has not yet
been deployed. Live multi-user quality qualification and the new recording remain
open until that immutable framework/runtime release is available.

The following sections describe the earlier adaptive-canvas demo only.

## Current Result

The separate [staging demo](https://alder-investor-demo.46.224.145.148.sslip.io)
is healthy behind its private access code. Three real-model goals completed,
followed by the explicit upload/declaration/review journey. A real UI recording
and screenshot-backed [presenter guide](DEMONSTRATION_GUIDE.md) are available.

This is a staging demonstration, not a fully qualified investment product or a
green normal Platform deployment. The native-start compatibility gap below
remains open and its failed release records were not rewritten.

## Identified Deployment

- Customer `cus-15cb6129`, tenant `ten-f41887a8`, Brain `dep-9258e18b`.
- Draft `drf-71eafcc2`, published version `ver-3e2d59d3`.
- Staging target `dtp-coolify-staging-behavior`, artifact `dsa-2b7be33f`.
- Actual packaged SDK: `ai-fabric-core-0.8.72.jar`; autonomy classes confirmed.
- Model: `gpt-5.4-mini-2026-03-17`, maximum output 2048 tokens. No Astra use.
- App image: `ghcr.io/mahmoudashraf/alder-investor-demo:c3272348163689d5aad9ff6476cc3638c05888c9`.
- [Image CI run 46560179444](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46560179444)
  passed backend, build and browser gates before image publication.
- Dedicated app `cyf9w4cl8mzwzhnl7vdasrko`, runtime
  `boyrmsvjmc6k4izcskpymtty`, connector `pjaxyauzgh5a9cslnsrknmgv`,
  PostgreSQL `mohqix4vazheufbrwqnxclra`. All native health checks passed.
- The slim Node app uses the real Node HTTP health probe
  `node /app/server/healthcheck.mjs`, not a disabled health check.

## Real AI Acceptance

The successful recording contains three normal-speed requests, no scripted
model replies and no direct provider calls from the demo application.

1. **Prepare from existing records**: 13.022 seconds end to end. Actual workflow
   state COMPLETE; `alder_prepare_application` WRITE executed, then
   `alder_validate_application` READ executed. Draft preparation receipt exists;
   exactly the extract and declaration remained. No invented compliance approval.
2. **Change contact and check remaining work**: 3.728 seconds. COMPLETE;
   `alder_update_contact` WRITE executed. `team@example.test` was saved while the
   remaining application fields were preserved. Approved prior history supplied
   the still-missing requirements; no unnecessary clarification occurred.
3. **Compare approved guides**: 6.716 seconds. COMPLETE;
   `alder_compare_funds` READ executed. Successful typed result selected the
   comparison workspace. Answer cited guide sections 4.2 and 5.1, did not invent
   redemption dates/returns or recommend a fund. Original sources opened in UI.

Actual stored execution diagnostics confirmed `conversationalAutonomy.enabled`
and ACTIVE_REQUEST on all three turns, plus COMPLETE workflow receipts. The
public history endpoint intentionally excludes those diagnostics; its empty
metadata is not proof that autonomy was skipped. No specialist team or
multiagent qualification is claimed for this configuration.

The same owned canonical conversation retained three completed presentations;
the later turns used two and four approved history messages respectively.
Backend activity separately proves the two AI writes and the subsequent user
upload, declaration and review request. The review request is a demo record,
not a Desk assignment, compliance decision, email or investment submission.

## Hosted Security And UI Checks

- An owner could download their actual uploaded canary. A different active
  browser session received 404 for that known file and had an empty upload list.
- Real runtime: owner read of the known canonical conversation returned 200;
  another legitimately signed active session received 404 for that exact ID.
- Missing CSRF, foreign Origin and an unauthenticated internal action call
  returned 403. No authentication or ownership check was disabled to pass tests.
- All four working views passed hosted 1600x1000 and 390x844 checks without
  JavaScript page errors, missing image assets or horizontal page overflow.
- The recorded explicit document upload and declaration enabled review; the
  separate confirmation produced a real REVIEW_REQUESTED state and activity.

## Local And CI Coverage

- 21 backend/contract tests passed, zero skipped; production bundle built.
- 24 local manual/offline/responsive browser scenarios and four adaptive-receiver
  scenarios passed, including 1600, 1280, 768 and 390 pixel widths.
- Scripted adaptive tests use a controlled runtime transport and a real HTTP
  receiver. They are not counted as real-model acceptance.
- Local tests cover exact trusted identity/scope binding, known cross-session
  objects, idempotent write replay, changed-payload rejection, atomic rollback,
  post-review invalidation, uploaded-file limits, inert downloads, rejected
  executable UI payloads, and a simulated provider failure after a saved write.
- The initial CI runner install failure was fixed by pinning supported Ubuntu
  24.04; the browser gate was not skipped.

## Failures Retained And Remaining Limits

1. **Normal Platform apply compatibility is not closed.** On recovered Coolify
   4.7.9, Platform sends GET for database/application start while the installed
   API requires POST. Releases `rel-98f09dbf` and `rel-9e3690f3` failed with 405
   and remain FAILED/SKIPPED. Only ALDER's new services were started using the
   supported native POST API. Their actual rendered version, packaged SDK,
   health and working API contract were verified independently. No fake apply
   receipt, direct database status edit or broad Platform rollout was made.
2. **Initial authorization denial: cold-connection failure reproduced.** The
   original request spent 1673 ms in access control before stopping, with no
   planner/model/action work. The matched retest reproduced connection timeouts
   with the current 500/1500 ms transport limits and granted the same authorized
   identity after warming. Longer bounded probe timeouts passed without relaxing
   any identity checks. The original transport exception was not logged, so its
   precise historical exception remains unproven. Candidate settings are tested,
   not deployed; see the authorization retest below.
3. The first Node app hosting attempt failed because Coolify's HTTP probe needed
   missing curl/wget. A portable Node probe was added to the image and selected
   through Coolify's supported command-health option. The next deployment passed.
4. Only the approved three successful model goals were run, plus the denied
   pre-planner attempt. This is not an exhaustive live model/consent/adversarial
   evaluation. No live provider-failure or runtime interruption injection ran.
5. USD3 was approved for this qualification. Other test caps were unchanged.
   The normal team-authorized runtime has its provider-budget ledger disabled;
   no exact token/invoice cost receipt is available for these calls. Do not
   describe a guessed token estimate as a measured financial settlement. No
   further paid qualification calls were made after the three successful goals.
6. Guides are approved synthetic READ-tool sources, not indexed RAG. Uploaded
   extracts are received and unverified, without OCR, malware scanning, S3 or
   automatic indexing. No real identity/financial document should be uploaded.
7. Stop waiting cancels the backend wait, not necessarily already admitted runtime
   work. Active-request autonomy is not a durable background-job guarantee.

## Authorization Retest - 03:00 UTC

No model calls, business actions, service restarts, capacity changes or live
configuration changes were needed. `scripts/AuthorizationProbe.java` was compiled
for Java 21 and run in fresh probe JVMs inside the actual ALDER runtime and
connector containers. Credentials arrived through stdin, never command arguments
or output. TLS certificate checks remained enabled. These are actual authorization
HTTP calls, not mocked policy results or full chat-model retests.

The control and candidate runs used the same 128 MiB probe heap, one active CPU
and Serial GC. These temporary probe settings did not change either serving JVM.
The runtime container has one CPU; the connector is limited to one quarter CPU.

- **Current 500 ms connect / 1500 ms request limits:** 4 of 6 first/cold requests
  threw `HttpConnectTimeoutException`; 7 of 18 total calls timed out. Later calls
  on the same clients returned genuine grants with the identical verified identity.
- **Candidate 5000 ms connect, 10000 ms inner request and 15000 ms outer request:**
  all 18 valid calls granted, including all six cold first requests. Cold runtime
  calls took 508-1417 ms; cold connector calls took 3702-4098 ms. Warm candidate
  calls took 5-13 ms. This qualifies individual hops, not a simultaneous restart
  of the coupled serving services.
- **Eight negative cases:** changed customer, tenant, deployment, issuer, subject,
  session, missing scope and expired identity all returned `granted:false` under
  the longer probe timeouts. The policy was reached and explicitly denied them;
  transport failures were not counted as passing policy-negative tests.
- A preliminary 32 MiB probe run also reproduced failures. A 2000 ms connect
  candidate still failed on the connector. Those exploratory results are retained
  privately, but are not mixed into the matched 128 MiB comparison above.

**Finding:** both runtime remote access policy and connector authz forwarding use
short default HTTP deadlines. A connection failure is collapsed into a generic
access denial. Reusing the warmed Java HTTP clients then hides the cold-start
problem. This reproduces a strong explanation for the initial 1673 ms denial;
it is not evidence that the investor lacked ownership or a required permission.

**Recommended next change, not applied:** qualify bounded per-deployment timeout
configuration first, with the outer runtime deadline greater than the connector's
inner deadline. Use the candidate values above for ALDER's next release test;
retain fail-closed behavior on genuine denials and unavailable authorization.
Add safe, classified transport-failure diagnostics so a timeout is distinguishable
from a policy rejection. Do not add allow-on-timeout, replay business actions,
change prompts/models or rely only on warm-up calls to hide the problem.

Sanitized results: ignored `verification/auth-denial/summary.json`. Raw identity,
credential and operator records remain in private `alder-auth-20261201` material.
The compiled diagnostic class was removed from both containers and host temp
storage after testing. Existing application state and recorded walkthrough remain
unchanged.

## Recording

- `verification/video-attempt-2/ALDER-live-walkthrough.mp4`: H.264/yuv420p,
  1600x1000, 141.4 seconds, approximately 5.3 MB, fast-start metadata.
- Three real AI goals, source inspection, mouse highlight, chapter captions,
  manual upload/declaration/review, full form, documents and goal canvas.
- No voiceover. The access-code entry was excluded from the export.
- Full-file decode and local byte-range playback checks passed. Selected frames
  were inspected; the final guide embeds three actual staging screenshots.
- The failed earlier attempt is retained under ignored `verification/video/`;
  it is not represented as the successful walkthrough.

## Boundaries Preserved

No production app, existing Brain, Framework source, shared provider credential,
Build with AI budget, VM size, paid cloud capacity or recovered paused fleet was
changed. The new demo uses only its own staging project, app, runtime, connector,
database and volume. Private credentials and raw operator receipts remain outside
Git. Video/test outputs stay ignored; only selected guide screenshots are tracked.
