# Customer-Hosted Smart Brain Export Acceptance

Date: 1 December 2026. Backend source:
`ddb31f5a85b46d839a6dc6e421f3fc5906e4c271`; final UI source:
`f336cfb4fedb23bb6bb0300b6ac35c41faea42b9`.
Both are deployed and qualified on staging and production. No existing Brain
upgrade, resize, purchase or paid infrastructure change is part of this work.

## Local Docker Proof

Real authenticated customer accounts and a PostgreSQL control-plane database
using the production migrations were used. No H2-only acceptance shortcut,
fabricated verification response or modified exported runtime configuration was
used. A synthetic authenticated business API was added as a test-only Compose
service; it is not a product dependency or shipped bundle content.

- Normal customer UI: choose published version and image, check requirements,
  register a new installation with zero managed targets, and separately download
  the ZIP and target credentials. Desktop and 390px mobile checks passed without
  JavaScript exceptions or horizontal overflow.
- All 18 archive file hashes matched. Global secret canaries, actual provider
  credentials, business API credentials and separately issued authority values
  were absent from the decompressed archive. Required local credential names
  matched the actual final Compose environment.
- Downloaded configuration started runtime, connector and PostgreSQL with real
  health checks. The extra fixture service required its own test API key.
- A real model answer called that authenticated API and reported Monday-Friday,
  09:00-17:00. The follow-up correctly returned 17:00. Independent service-side
  call recording proved the read action ran; those facts were not seeded into
  the website or invented by an answer stub.
- Both turns were read back, the runtime container was restarted, and the same
  two turns survived. A third follow-up correctly used the prior closing time.
  Fresh assertion expiry is request metadata, not part of persisted history.
- Unauthenticated chat/admin requests returned 401. Validly signed assertions
  with another customer, Brain, tenant, issuer or audience returned 401. A
  chat-only caller could not use the admin overview (403).
- Customer B received 404 for customer A's target list, preview, ZIP,
  credentials and verification, including with a spoofed customer header.
  A foreign target under B's own Brain also returned 404.
- Managed apply returned the explicit customer-installation-flow conflict and
  left the Brain unchanged. Customer-hosted registration consumed zero managed
  infrastructure slots.
- Existing Channels navigation retained the exact target/release forward and
  back. No consumer was rebound by opening a page or downloading a bundle.

The first runtime proof used Framework 0.8.72, image source
`d0a47199fdc39462cc3a9d597f171e07376d0816`, digest
`sha256:0b5dbc70355f33bbb6b52a794238a6df0b673ad4431f81eb5f8b1ccd4b6fbb28`.
Its target-identity guard was independently checked rather than inferred from
the framework version string.

## Real Engage Proof

A second, explicitly published test version enabled anonymous bootstrap for one
reviewed HTTPS website origin. This did not change the private-only version or
general template defaults.

The exported Docker runtime passed the real HTTPS verifier, received its own
frozen authority, and was explicitly assigned to a new Engage consumer. The
existing generic-workspace installer and integrity-checked assets were loaded on
a separate HTTPS customer website. The public manifest resolved the assigned
customer-hosted runtime, not a deployment-global endpoint or old target key.

Both browser questions returned HTTP 200 and successful real model answers in
the same conversation: weekday hours, then closing time. The business API
independently recorded two authorized GET requests. Desktop/mobile captures were
reviewed; this is functionality evidence, not a new widget/theme redesign.
The existing translucent widget header remains theme-dependent.

## Defects Fixed During Qualification

1. Pending external registrations legitimately have no applied timestamp. V249
   and the entity mapping now permit that only for the explicit customer-pending
   states; managed and verified releases still require a genuine timestamp.
2. Early requirement discovery included a generated connector key. Requirements
   now come from final materialization; authority comes from the separate file.
3. A bound shell init script failed on the actual Docker Desktop mount. The
   generated bundle now uses a pure PostgreSQL init SQL file and `\getenv`, with
   a separately password-protected connector role/schema. Fresh volumes passed;
   no live database role was manually patched to make the test green.
4. Customer-safe target discovery originally removed the ownership IDs needed
   by navigation. It now exposes only the nonsecret Brain/customer/tenant IDs
   after authorization; infrastructure credentials/configuration remain hidden.
5. Runtime URL hints and validation now match the public HTTPS origin/443
   contract. Website origins normalize case/default port before authority freeze.

## Automated Checks

- 242 focused backend regression tests passed with PostgreSQL/Testcontainers;
  the subsequent origin-normalization and discovery checks passed 13 focused
  tests. The final CI suite includes the added origin case.
- 70 focused UI transport, download, auth-scope, policy, navigation and Updates
  tests passed. TypeScript and the production UI build passed.
- [Customer-hosted export CI](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46583346713): passed.
- [Platform image publication](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46583346800): passed.
- [Quota and Desk regression](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46583346691): passed.
- [Document storage regression](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46583346624): passed.
- The final UI-only draft-status change passed 46 focused tests and TypeScript.
  [UI publication](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46587913240)
  and [export regression](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46587913276)
  passed. Managed lifecycle wording remains unchanged; customer-hosted drafts
  say **For next export**, not that downloading applied a draft to the host.

## Hosted Qualification

Staging and production backends run the backend source above. Both UIs run the
final UI source, digest
`sha256:9dc5a1fd3df355cb0cae9e33da96fef6ec67eb63ecd37666f879054840d28ae5`.
Registry digests, OCI revisions and container health were checked.
Native Coolify deployment jobs were observed to finish;
existing environment variables were preserved. A separate concurrent ALDER
deployment occupied the staging queue and was not interrupted.

New hosted Brains publish for Framework 0.8.74. The 0.8.72 image was correctly
rejected by compatibility checks. Subsequent hosted qualification uses the
normal compatible-image catalogue's 0.8.74 artifact, source
`7663a6f44eb2b0119508f46ef5cfabc2cd07a989`, digest
`sha256:8bd781e9c74fbb35fa1249030d78f941ed6fddf51dc4d84f00fee71e0996cd57`.
Its [runtime CI](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/46582097154)
passed. No new framework change was made for the exporter.

The staging negative test pointed a fresh registration at the different local
test Brain. Readiness was UP but target authentication was rejected; verification
correctly recorded failure rather than accepting a healthy foreign runtime.
The failed pending record retained no invented applied timestamp.

Positive 0.8.74 staging acceptance passed: genuine target verification, fresh
archive/credential downloads through normal staff sign-in, exact version/image
readback, rejected foreign identity claims and zero managed infrastructure use.
The real API read returned both 09:00-17:00 and GBP85; two turns were stored.

One separate model-quality finding remains on both tested framework lines: the follow-up "What hourly rate did
you find?" unnecessarily declined the GBP85 fact. Diagnostics show both history
messages arrived untruncated (267 characters), and the read planner selected
`ANSWER_FROM_CONTEXT` / `contextOnlyContinuation=true` with no RAG requirement.
Generation then said it lacked approved evidence despite the prior stored
answer. This is not dropped export fields or missing conversation persistence;
it is not counted as a successful factual follow-up. No canned answer or
framework prompt rewrite was added to conceal it. The earlier closing-time
follow-up, restart follow-up and both actual Engage questions passed.

Production acceptance passed using its preserved configured Framework 0.8.72
line and the target-binding-qualified `d0a47199...` image above. Staging's 0.8.74
setting was not imposed on production. Existing environment values were preserved.
The older uninstalled catalogue candidate remains a pending test registration;
it was never started or accepted as a working installation. A separate qualified
target, source artifact `dsa-64943832`, was registered and installed.

Production positive proof: Brain `dep-a75a1f7d`, published `ver-83a873c3`, target
`ch-32d54026461c7d049668796d4740c7d866dc407846a91ce4`, release
`rel-ch-b6cff50e-1fd3-4e40-b46b-999b9f6acd55`. All five real HTTPS connection and
identity checks passed. Normal staff sign-in, ZIP/credential downloads, desktop
and phone layout passed. Both download paths were tested against the hosted API.
The final production browser repeat also clicked **Test connection** and obtained
five passing checks through the actual UI, verified the new draft-status label,
and repeated separate downloads. There were no JavaScript exceptions or mobile
horizontal overflow. The existing dismissible Build with AI panel was closed
for the final mobile capture so the export screen itself remained visible.
The archive matched all 18 file hashes and contained no actual provider,
business-service or authority credentials. The business API was called and
returned the correct weekday hours and GBP85. Both chat turns were persisted;
the rate follow-up is recorded as the quality finding above, not a factual pass.

A fresh production Engage consumer was explicitly bound to that exact release.
Its runtime assignment resolved the exported runtime and `TARGET_SCOPED`
audience, without relying on shared Platform keys. No pre-existing consumer was
changed. The positive public-widget chat proof was the separate local public
installation above; anonymous access was not enabled on this private production
test version.

Production non-regression checks compared all 61 original Brain rows, 289 drafts,
226 immutable versions and 28 original native applications. No original row or
non-control application image/placement changed. Staging's separate concurrent
ALDER work changed `dep-9258e18b`, its draft and two native ALDER apps; all other
original staging rows/apps and all original immutable versions matched. The
exporter made no request to mutate that deployment. Do not present the shared
staging workspace as a zero-delta run.

The final production comparison at 06:18 UTC again found no changes in those
original rows or non-control applications. The new worker's central-monitoring
entry `production-worker-02` was still FRESH after the export rollout.

## Scope And Reproduction

Use [the implementation guide](../../Final_Documentation/Development_Guides/CUSTOMER_HOSTED_SMART_BRAINS.md)
and the generated bundle README. Public HTTPS tunnels in this test are temporary
qualification transport, not a supported customer production address. Test data
is synthetic. Real credentials, cookies, archives containing separate credential
files and detailed private receipts are excluded from Git.

All exporter-owned local runtime/connector/PostgreSQL/fixture services, control
backend/UI/database and temporary HTTPS tunnels were stopped after qualification.
Their named data volumes and private receipts were retained; no `down -v` was
used. The unrelated pre-existing local dealership service was left running.
Connection-verification records describe the successful point-in-time tests;
the temporary qualification runtime is not a continuously available endpoint.

Initial live provider profile is OpenAI plus local Lucene/PostgreSQL. Existing
business data, conversations, vectors and source documents are not migrated.
S3 source configuration/local input projection is covered by materialization
tests, not a live migration of a customer's bucket. Managed Desk/MCP brokers,
hosted reranking, general external-vector export, air-gapped licensing, HA and
Console remote administration/indexing proxies remain outside this contract.

Runtime connection verification is bounded read-only evidence, not hardware
attestation, continuous health monitoring or a substitute for application tests.
The customer controls the host. No credential scheme can remove their root
access or erase copies of their own data.
