# 010.89 | Brain Fleet Upgrade

Historical milestone: Platform 1.1.14 (V11), 26 December 2026.
All six active placements then used Framework 0.8.82. Section 23 records that
inventory. Earlier sections record design, intermediate states and failures;
they are not instructions to repeat a completed operation. No customer data
or credentials belong in this document.

### Combined approval (Platform 1.1.33)

For a reviewed, signed plan use **Approve and start**. The admin endpoint
`POST /api/platform/brain-upgrades/plans/{id}/execute` takes the operation
key, revision and scope hash. Approval, gate acquisition, start and the
automation opt-in receipt commit together. Retrying the identical command
reads the record. Approve only and manual start do not opt in.

The independent workstation can watch that exact preview before approval:

    node infra/platform-database/tools/fleet-runner.mjs /absolute/private/adapter.mjs RUN_ID SCOPE_HASH

The adapter is an operator-installed, owner-only module, not supplied by the
plan. It exports two functions:

* `request(path, body?)` uses the installation's authenticated admin transport
  for GET or POST and returns a decoded report. Reject redirects, non-success
  and timeouts. Do not retry a mutation on an unknown result.
* `observe({ report, item, actions, operationKey })` returns `{action:'wait'}`
  or `{action, observation:{payload,signature}}` from real, independent
  checks. Use the local release reviewer and section 6. Consult current
  release and client state before each step. Never mark an absent check
  successful. Use the supplied operation key when signing a client binding.

The adapter must support PREPARE for drain, DRAINED for apply, consumer
receipts for each required bind, and VERIFIED only after authenticated
readback. A failed journey needs FAILED evidence. A confirmed failure
needs ROLLBACK evidence for restoration, followed by client checks and
RESTORED. A rollback is not campaign success. The runner does not authorize
force, stop work, edit funding, accept unsigned evidence or change placement.
Pauses, manual intervention, ambiguous outcomes and document work requiring
separate review stop the runner. Only a VERIFIED campaign exits successfully.
Without a configured observer, use the manual signed steps. A Console launch
alone is not evidence of a completed or unattended deployment.

## 1. Why this is needed

The compiler default describes future publications. It cannot identify the
code serving an existing Brain. A container tag cannot identify an extra
class directory loaded at startup either. During 010.87 the regular staging
API ran selected updates ahead of its base image. The production branch
contained separate recovery and ownership safeguards. Neither branch alone
was the product baseline.

Make Platform-V11 the product integration line. Preserve its history. Merge
reviewed product deltas from each release branch back into it; compare actual
trees, not commit counts. Keep private host configuration and credentials out
of Git, including history reachable by a public push. Review any public V11
update from a clean public parent, not a merge of an unaudited local history.
Require checks on both changed and retained capabilities before promotion.
Build once, test on staging, promote the exact immutable digests. Do not
rebuild from the staging folder or push staging settings to production.

## 2. Release manifest and inventory

1. Create a signed manifest with framework version and checksums, source
   revisions, API/Console/runtime/connector image digests by architecture,
   migrations and compatible predecessors, capability contract, supported
   application modes, policy version and test evidence. Record digests
   separately for a multi-platform index, platform manifest and image ID.
2. Inventory every registered target, including dormant and failed records.
   Join the latest verified deployment version and current release to the
   provider's actual runtime, connector, worker, image and readiness. Compare
   compiled workflow, provider and artifact fingerprints, mounted application
   code, entrypoint, live framework and effective permissions. A version
   string, accepted deploy request or container health alone cannot pass.
3. Classify current, eligible, needs review, inactive, missing, drifted,
   unknown or failed. No matched identity means no mutation. Preserve parked
   state, unpublished edits, history, configuration, model choices, budgets,
   data, vectors, external credentials and placement. Never create a second
   permanent Brain just to upgrade a running one. No automatic bulk starts.
4. For each target produce a diff, expected outage, resource headroom,
   rollback path, owner/tenant, change approval, evidence age and reasons
   for blocks. Store identifiers and hashes, never credential values,
   conversation text, signed URLs, grants or document bodies.

## 3. Coordinator and data model

Use the existing Platform database and release executor. No new database,
model-based decisions or second configuration compiler. Proposed records:

| Record | Fields and invariants |
| --- | --- |
| fleet_release | Unique manifest digest, verified source, component digests and compatibility contract. Immutable once approved. |
| fleet_run | Environment, manifest, actor, approved scope hash, canary order, concurrency, review time, stop condition and state. |
| fleet_item | Unique run + deployment + target, old and desired version/release/artifact, assignment and policy fingerprints, rollback release, operation key, lease, state and failure category. |
| fleet_evidence | Append-only item, phase, time, check ID, outcome, duration, redacted evidence digest, approver reference. |

Start with one running item globally per campaign. Lock by environment,
deployment and target; acquire a separate shared-component lock. A normal
Console apply, promotion or recovery must take the same deployment lock.
Persist transitions before side effects. On restart, compare actual provider
state to the operation key and release log. Never re-send a write when its
outcome is unknown. Reconcile or require an operator decision. Use optimistic
revisions for competing operators. Cancel means stop new items, not kill a
worker mid-command.

State path: DISCOVERED -> PREFLIGHT -> APPROVED -> DRAINING -> APPLYING ->
VERIFYING -> VERIFIED. Also support SKIPPED_INACTIVE, NEEDS_REVIEW, BLOCKED,
ROLLING_BACK, ROLLED_BACK and FAILED. A failed canary stops the next wave.
No batch passes with an unknown, skipped mandatory check or unresolved item.

## 4. Per-Brain transaction

1. Recheck operator, environment, deployment owner, target permission,
   artifact signature, registry reachability, compatibility, storage, TLS,
   quotas, capacity and database migration compatibility. Compare reviewed
   source version to live immediately before applying. Test restoration of
   the last known-good combination before draining. Do not mutate a draft
   to make an old publication look compatible.
2. Use DeploymentController's compatible-source-artifacts and applyVersion
   paths with an exact target, approved artifact and stable operation key.
   If compatible, retain the published version. If recompilation is required,
   derive a new immutable version from the **applied** snapshot, show a
   semantic diff and preserve the owner's working draft. Reject missing
   fields, a changed action scope or new destination until reviewed.
3. Hold new starts. Wait for model reservations, authoring writes, review
   grants, jobs, events, receipts and handoffs to settle. Confirm an exclusive
   writer, checkpoint or drain via the current authenticated application.
   Back up runtime state and retain the previous matching release set.
4. Apply through DeploymentService and provider provisioning. Preserve the
   old connector topology. An explicit separate-to-embedded conversion with
   a new placement is a different operation, never an automatic side effect.
   Keep the standalone on-premises path. Verify CPU/memory, locked credential
   revisions, matching document inventory and any required migrations.
5. Require APPLIED_VERIFIED and PASSED, then independently check identity,
   actual process, image, authority, routes, release-bound clients and
   negative access tests. Compare effective action scopes to the compiled
   profiles, including external command pins, with no manager escalation.
6. Rebind only reviewed consumers, assignment revisions and private links.
   Run real journeys with authorized test accounts and bounded costs.
   Never replay an old request or consent. Verify the saved result and
   receipts; restore synthetic draft contents. Re-read peers and health
   before reopening traffic. Report worker time separately from browser time.
7. On failure hold starts, reconcile effects and charges, then roll back
   only to a compatible matched set through a fresh verified apply. Re-pin
   the resulting release and clients. Never start the drained writer, lower
   security, reuse consent, downgrade a database or reset usage. If rollback
   is incompatible, isolate that target and escalate.

### Normal or force upgrade (Platform 1.1.27)

Both choices start with the same signed plan, approved canary and PREPARE
observation. Normal upgrade requires DRAINED and an empty queue. The optional
cooperative stop below belongs to the normal path. Force does **not** require
Runtime support, an empty queue, an application drain vote, or settlement of
old deliveries. It never marks an external operation successful.

For a managed Coolify Runtime with a dedicated PostgreSQL database:

1. Block ingress, verify the rollback image and database backup. On the
   approved host run `infra/platform-database/tools/fleet-force-host.py prepare`
   with --brain, --target, --release, --item, --runtime and --database (full
   container IDs), --image (installed Docker ID), --application and --postgres
   (owned provider UUIDs). This checks the actual database link before stop.
   For a Brain with no registered worker, pass `--idle-without-worker` to
   **both** prepare and abandon. This requires the live release identity,
   a dedicated database whose stored approval rows identify only that Brain
   and target, empty worker registration and run tables, and no unfinished
   specialist, chain or pending notification. Fleet checks again under lock.
   No worker registration, grant or financial approval is created or renewed.
2. In DRAINING, choose **Force upgrade**, enter the exact Brain ID and reason.
   The admin POST to the item's /force endpoint binds operationKey, revision,
   scopeHash, confirmDeploymentId, sourceRelease, runtimeArtifact and reason.
   Fleet commits the authorization and exclusive claim before requesting the
   provider stop. A lost reply is not permission to stop another writer.
3. Fetch the current report. Only for the same active item in FORCE_STOP,
   verify the provider stop and run the same host tool with phase abandon
   and --authorization set to that item's FORCE_* event digest. It refuses
   a live writer or changed database. The transaction closes admissions,
   removes pending work from the dispatch queue, cancels unfinished specialist
   executions and records counts and a fingerprint in that Brain's database.
   Completed work, customer data, grants, billing and external receipts are not
   reconciled or replayed. A lost transaction response requires readback of
   loomai_fleet_abandonment, not another operation.
4. Submit a fresh signed FORCED observation to Install replacement with the
   stop receipt, authorization:<digest>, oldWriterStopped, admissionsClosed,
   workAbandoned, noReplay, sameDatabase and the normal ownership, backup,
   exclusivity and compatibility checks. This is not a pending=0 drain.
   Recheck database identity, dependent clients and deployment health before
   verification. If recovering the original writer instead, REOPENED also
   requires the same authorization digest. Never restore abandoned work.

For a previously converted embedded writer, dispatch checks the exact active
claim and ordered Force and Apply receipts. Only that replacement expects a
stopped application. If its initial placement check refused the stopped
writer before the provider update, an operator can submit one fresh FORCED
observation to the item's /recheck command while still APPLYING. The original
actor, candidate, verification, authority and execution key must match. This
does not apply to unknown outcomes, provider updates or failed deployments
after the placement check. Keep the original failure evidence.

### Stop work for upgrade

Normal drain remains the default. For an approved Fleet canary in DRAINING,
an authenticated Platform administrator can instead request a bounded stop of
external worker reviews. This is not "Cancel plan", a provider process kill,
or authority to stop unrelated jobs. The **serving** Runtime must implement
the current maintenance contract. There is no legacy adapter or database
override. A replacement image cannot retroactively add this feature.

1. Close new starts, keep signed callbacks available, and collect each
   application's existing authenticated drain vote. Prepare the Fleet drain
   using the signed PREPARE observation. Preview before confirmation in
   **Brain fleet > Stop work for upgrade**. An open release can be inspected
   but cannot be stopped. A preview covers at most 128 pending operations;
   an oversized inventory is refused rather than truncated.
2. POST `/api/platform/brain-upgrades/runs/{run}/items/{item}/stop-work/preview`
   with `{revision, scopeHash}`. The server rechecks placement, release,
   candidate and authority. The outgoing Runtime returns opaque references,
   direct/chat routes, dispositions and, only if actionable, a two-minute
   approval ID. It binds the operator and exact plan to the work snapshot.
   The private assertion is scoped to one phase and the exact request body.
3. Verify the affected operations, select MAINTENANCE, RECOVERY or SECURITY,
   and enter the exact deployment ID. POST the sibling `stop-work/confirm`
   with `{review: {revision, scopeHash}, operationId, confirmDeploymentId, reason}`.
   Confirmation serializes against admission and changes to the worker rows.
   Drift requires a new preview. An identical retry returns the prior receipt,
   not another cancellation. Never reuse approval after changing the plan.
4. REQUEST_CANCEL schedules the existing governed cancellation path (including
   the parent goal for chat); it does not prove remote shutdown. SETTLING work
   is left alone. RETIRE_EXPIRED_DELIVERY records an expired, unacknowledged
   outcome without inventing an ACK, replaying a delivery or changing usage.
   Only proven terminal work is eligible. Unconfirmed starts, writes, foreign
   releases, event gaps or ambiguous retained markers block the whole stop.
   The Runtime records an immutable per-item disposition and evidence digest;
   the Fleet history records actor, reason, plan revision and receipt digest.
5. Recheck the work list and actual release. Apply still requires the exact
   authenticated release and workflow, draining=true, pending=0 and independent
   DRAINED evidence collected after the stop. A stop never starts deployment.
   Keep all other checks in step 4, including reservations, ownership and
   rollback verification. Do not restart stopped reviews on rollback.

Local checks: WorkerUpgradeTest, WorkerJourneyTest, WorkerEventsTest,
FleetCoordinatorTest, ExternalWorkerReleaseTest and
`node Platfrom/ui/scripts/fleet-work-stop.browser.mjs`. These are not live
release evidence.

## 5. Console and APIs

Add an operator-only Fleet view to Operations, not a global customer control.
Customers see their own current and proposed releases under the existing
Brain deployment page only. Use environment and active-state filters,
actual/desired versions, last verified time, affected applications, pending
owner actions and a diff with rollback readiness. Separate preview, approve,
start canary, pause, resume, retry verification and rollback. Show failure
and blocked reasons without leaking other tenants. Keep release history and
provide a redacted export. Never infer authority from UI visibility.

Proposed endpoints under /api/platform/brain-upgrades: GET inventory,
POST plans, GET plans/{id}, POST plans/{id}/approve, POST runs,
GET runs/{id}, POST runs/{id}/{pause,resume,cancel} and POST
runs/{id}/items/{item}/{verify,rollback}. Mutations use operation keys and
an expected revision. Reauthorize on every transition. No client-supplied
arbitrary image, credential, owner, raw command or connection destination.
Only the release service may act on provider resources.

## 6. Verification matrix

| Target | Required tests beyond deployment health |
| --- | --- |
| Platform pair | Both authenticated and anonymous checks, Console and Partner routing, private AWS link, no shadow classes, protected artifact fetch, known release signatures, stable neighbor identities. |
| ProdUS canary | Five tasks and exact task hash preserved. Manager/adviser have no repository tools. Four worker commands plus proposal available only through the governed specialist. Both workers agree on release, revision and scope. Verify internal answer, fresh owner review, one external job, ordered receipts, manager conclusion, signed-in reopen, desktop and mobile. |
| Build with AI | Match immutable workflow, caller, release and authority review. Quick edit and Autonomous: one small and one multi-field edit, true saved values, no duplicate writes or publish, refresh, cancellation, changed release/actor denial and prior draft restore. Compare calls, corrections, renewal latency and end-to-end timing. |
| Support | Owner isolation, approved documents, grounded answer with source, diagnostics and signed handoff. No cross-environment Desk substitution. Verify fresh permission and document versions before indexing. |
| Vega | Existing login and authorization, isolated read-only question, grounded facts, zero writes, no share across accounts. |
| Dormant or customer-hosted | Check compatibility without starting or replacing customer processes. Expose required owner actions and the exact verified bundle. |

## 7. Delivery phases

1. Read-only inventory and drift reporter. Unit tests: duplicate, stopped,
   shadowed, unknown, stale and differently scoped targets. Compare against
   provider and registry readbacks before allowing plans.
2. Preview and review persistence. Test tenant separation, signature mismatch,
   concurrent applies, forged version, deleted approver and replay.
3. Single-item executor using existing apply and verification. Inject lost
   acknowledgements, stale leases, restart, exhausted budget and rollback.
   Exercise deployment and rollback against isolated PostgreSQL and Docker.
4. Operations UI and controlled waves. First proof on staging, then one
   approved production canary. Prove failure halts the wave. Keep automatic
   upgrades off until an operator can inspect and stop a real rehearsal.
5. Release automation: block drift on product paths between V11 and release
   branches, verify pinned images and attach signed evidence. No release may
   bake in a private environment's credentials or settings. Track coverage,
   failures, rollback duration, remaining blocked targets and stale checks.

## 8. First operator run: 0.8.82

Baseline, 26 December UTC. The production placement check found three
running Brains among 30 records; records are not all active applications.
Keep this evidence separate from the target result.

| Order | Starting state | Required gate |
| --- | --- | --- |
| Platform | Staging API base ec932f599 with four overlays and compiler default 0.8.76; production 5155257e0 with compiler 0.8.82 | Same verified API and UI builds, staging before production. |
| 1 | ProdUS rel-example, 0.8.82, worker commands missing at launch | First Brain; approved in-place demo. Prior uncertain review fenced, no replay. |
| 2 | Staging authoring rel-example, private 0.8.82-01087-SNAPSHOT | Replace snapshot with official build and renew exact release pin. |
| 3 | Staging Support rel-example, 0.8.74 | Check retired staging Desk dependency before drain. |
| 4 | Production authoring rel-example, 0.8.81 | Match staging proof and exact release-bound authorization. |
| 5 | Production Vega rel-example, 0.8.75 | Retain existing placement, client identity and reusable data. |
| Recovery | Production Support rel-example, failed on 0.8.67 | Diagnose Coolify permissions and verify the owner-approved recovery manifest. Not a running upgrade. |

Previous evidence: [authorization](010_87_STAGING_AUTHORIZATION_QUALIFICATION.md),
[worker coordination](010_88_AUTONOMOUS_MANAGER_EXTERNAL_WORKER_DELEGATION_PLAN.md),
[production host](../../../../../../../../infra/platform-database/PRODUCTION-HOST.md).

## 9. Source reconciliation and release hold

December 26, before any fleet promotion. The original 335 commits measured
local V11 history ahead of the remote branch, not 335 missing features. API
and Console fixes had shipped from different branches. Comparing only their
commit counts or only the framework version missed differences in both
directions. The original remote V11 reference was `13f61701f`.

| Local checkpoint | What was checked |
| --- | --- |
| `0a26661ab` | Reconciled 29 files on V11, including owner-reviewed transfers, recovery and the Console administrator check. |
| `9255f9443` | Joined API `b8d4cc3d2` and Console `ea0ff9ce3` with both image builds enabled from one revision. Not sufficient on its own. |
| `7e4576528` | Brought forward the release-bound exact S3 object reader from `20004787f`, without granting folder listing. |
| `b574fd92e` | Adapted `d8b769629` to the current segment guard. Only expired authoring assertions can schedule bounded recovery; no uncertain writes, active delegations, revoked access, or user pauses. |
| `c97c16707` | Combined candidate on `codex/platform-v11-0882-integrated`. Includes MCP progress, monitoring, browser checks, explicit controller selection and container build inputs. No new framework publication. |
| `f820e12b3` | Candidate merged into local V11 without replacing its operator documentation, deployment assessments or private local history. |

Run the source check in the operator checkout before every promotion:

```sh
bash infra/platform-database/tools/check-platform-release-source.sh Platform-V11 90e0667a7
```

Replace the second argument with the exact proposed release commit. It must
be an ancestor of the integration revision, not the other way around. The
check passed for the combined candidate and rejected the earlier joint
build `9255f9443`. It compares committed product source, selected build
workflows and image inputs, not uncommitted changes, live hosts, demo apps,
host credentials, private operator files, or self-install distribution.
Review the latter separately when affected. A successful comparison does
not authorize publication. Do not push the entire local V11 history.

Local evidence: 261 Runtime checks passed with synthetic providers. Docker
was unavailable for the additional PostgreSQL test; its migration and
ownership assertions passed separately on a temporary PostgreSQL 16
instance. Also passed: 79 Console tests, the background-edit browser
scenario, 35 MCP gateway tests, nine monitoring tests and the offline
controller selection check. No live owner requests or provider calls
were used to reconcile the branches.

## 10. Verified Platform release, 26 December UTC

The public branch is still `Platform-V11`. Platform 1.0.0 replaces API
0.1.0-SNAPSHOT and Console 0.1.0. It does not renumber AI Fabric. Public
revision `90e0667a72f93cda3fcf5ee6333aa97936163064` includes the Desk
test correction in `ed420aa95`. GitHub build 51877792775 produced both
Platform images. See the staging and production templates for exact
Linux image digests. No local operator history was pushed.

1. Staging: restored and verified 166 tables and 64,357 rows before the
   upgrade. Stopped writes, checked migration role and TLS, applied V250
   through V252 and disabled the migration login. The new protected
   archive restored 167 tables and 64,361 rows. Removed the old class
   and Console mounts. API and Console source labels matched. Public
   pages, customer login, managed team and Autonomous readiness, Support
   workspace and history passed. The staging Desk session is unavailable;
   the retired Desk endpoint must not be replaced with production Desk.
2. Production: promoted the identical two Platform images. Verified the
   private links and all six other service identities, authenticated
   customer, deployment list, managed assistant readiness, chat history,
   Desk page and the three active Brain placements. A passing Desk page
   is not Support availability: the production Support ticket session
   returned 503 and workspace returned 401 before this update.
3. Runtime build 51876212394 (`c97c16707`) is the unified 0.8.82 image;
   its Runtime sources and capability file did not change in the two
   later Platform commits. Registered the image index as `dsa-example`
   and verified the content hash against the previous manifest. Do not
   infer that existing releases upgraded from the new compiler default.

## 11. Fleet rollout evidence, 26 December UTC

Platform 1.1.0 on V11 added the staff Fleet console, scoped customer
status and the six V253 tables. The initial staging preview caught two
implementation gaps: the composition digest includes the framework
version, and mounted releases need a stable version ID before apply.
Do not use 1.1.0 previews to upgrade any older framework.

Platform **1.1.1** (`b7c65b020a827424608897d0ef06493cd4aa62bf`,
GitHub run 51886775434) validates both composition digests before comparing
all other provenance, including permission and workflow hashes. It pins the
reviewed target version without publishing it in preview. 46 focused
backend tests, Console type checking, document regression, Desk and quota
workflows passed. Staging, then production, ran identical API and Console
images. See the installation templates for Linux digests.

- Staging V253: the independent protected restore verified 173 tables
  and 64,372 rows. A staging worker restart during earlier image loading
  was a host memory exhaustion, not a successful stress test. Both apps
  recovered. Check host and guest headroom separately; do not load a
  full image concurrently with a database restore on this host.
- Production V253: the encrypted pre-change archive was decrypted and
  hash checked. An isolated restore contained 167 tables, 66 deployment
  records, 257 versions, 325 drafts, 323 releases and 173 resource
  handles. Rehearsed the six additional tables and rollback. The actual
  migration used the reviewed image and a temporary login, then disabled
  it. Evidence and signed release records are insert-only to the service.
  All six non-Platform service IDs were preserved during the upgrade.
- Both environments passed authenticated customer listing, managed
  assistant readiness, own-Brain version reads, negative foreign-Brain
  and staff inventory checks. The staging rehearsal exercised replay,
  unapproved start, stale approval, missing proof, skip-drain rejection,
  pause, resume and cancellation. A cancelled rehearsal is not an upgrade.
- ProdUS was first: `rel-example`, `ver-example`, `dsa-example`,
  0.8.82. Pre/post release checks passed (33/37 checks respectively).
  The real internal adviser completed with manager review and no worker
  grant. The first external review stopped at orientation with no skill
  receipt. Its expired record was preserved. The updated SOURCE worker
  identified orientation as a phase with no findings expected. With
  fresh owner consent, manager STEER continued on the same worker job.
  Both steps and both delivery receipts matched the approved single
  Studio skill, with a manager-reviewed answer and authenticated reread.
  The successful external run took about 152 seconds, ten settled manager
  calls, 14,563 tokens and USD 0.0151185 in manager usage, excluding worker
  charges. Test starts closed afterwards. Fleet `CHECK_CURRENT` independently
  verified this release without a duplicate deployment or model call.

## 12. Live Fleet results and remaining gates

**26 December 2026 UTC.** Both regular environments ran V11 1.1.1
on schema 253. Framework 0.8.82 runtime source is `c97c16707`, build
`51876212394`. The private staging cache uses the Linux manifest;
production uses the multi-platform image index. These are different
digests of the same reviewed build, not interchangeable strings.

| Environment / Brain | Verified state | Evidence |
| --- | --- | --- |
| Production ProdUS | 0.8.82, `rel-example` | First, retained and independently verified. Both owner journeys passed. No further starts authorized by the check. |
| Staging Build with AI | 0.8.82, `rel-example`, `ver-example` | Replaced `rel-example`; verified one writer, workflow, authority, mount, allowance and both customer edits. |
| Staging Support | 0.8.74, `rel-example` | Preview cancelled without drain. Retired staging Desk failed TLS verification from the API host. |
| Production Build with AI | 0.8.82, `rel-example`, `ver-example` | Replaced `rel-example`; application, team and ledger retained. Temporary maintenance review removed. |
| Production Vega | 0.8.75, `rel-example` | Apply refused before a new version or release was committed. Original pair and website verified and reopened; signed original-writer proof accepted. |

Both actual upgrades finished `APPLIED_VERIFIED / PASSED` in release
history and `VERIFIED` at revision 6 in Fleet. The assistant's production
restore checked 71 tables, 310 rows and 120 settled calls. The seven
published inputs matched. Only the expiry changed (to 23:00 UTC on 26
December); neither usage nor any cap was reset. The private relay is now
pinned to the new release and image. Preserve the previous signed pins,
encrypted archives and offline decryption material separately. Never start
an older writer with the new relay or reset a ledger to its pre-test state.

### Real customer edits

The same four changes were requested together: Technical tone, Advisory
breadth, Detailed answer length and optional next steps Off. Each environment
used its own unpublished test draft. Both started from Consultative,
Grounded, Balanced and Contextual. Each used the Responses specialist,
manager review, one executed save and zero repairs. Each test verified the
unchanged fields, reread the response, verified no publication and restored
the exact prior configuration. These were authenticated Console API journeys,
not a browser timing benchmark. One sample per cell, not percentiles.

| Environment | Quick edit | Autonomous | Accounted usage increase for both |
| --- | --- | --- | --- |
| Staging | 25.805 s / 5 calls | 34.982 s / 3 calls | USD 0.02969925 |
| Production | 28.903 s / 4 calls | 68.282 s / 3 calls | USD 0.02776350 |

Production Autonomous took 33.3 s longer than staging despite equal call
counts. Compare queue dispatch, provider, persistence, authorization and
poll/readback timings on repeated runs before attributing this to a cause.
The two historical expired paused goals were not resumed.

### Small edits and cancellation, 26 December UTC

The follow-up used the same published 0.8.82 assistants, 1.1.1 Console API,
model and private unpublished drafts. One measured run per cell, no retries
of a completed save. Times include admission, execution and polling through
the first successful customer read. They are not provider-only timings.

| Environment | Request | Quick edit | Autonomous |
| --- | --- | --- | --- |
| Staging | Warm only | 14.346 s / 3 calls | 31.423 s / 3 calls |
| Staging | Warm and Brief | 15.814 s / 4 calls | 31.922 s / 3 calls |
| Production | Warm only | 19.664 s / 3 calls | 67.371 s / 3 calls |
| Production | Warm and Brief | 21.517 s / 3 calls | 68.371 s / 3 calls |

All eight used the Responses specialist, returned a manager-reviewed
result, saved exactly once, needed no corrections and published nothing.
For the first staging Quick edit the test incorrectly expected Warm alone
despite asking for both presets. The two recorded before/after values and
the other sections matched the saved baseline. Restored both fields from
that receipt; no duplicate model submission. All twelve edit cases across
the two tables ended with the full original configuration restored.

Each mode was separately cancelled while active, using the exact current
turn ID on a read-only comparison request. Quick edit returned CANCELLED
in 2.911 s staging / 4.422 s production. Autonomous was still queued and
returned CANCELLED in 4.479 s / 5.493 s. Authenticated immediate and
delayed (at least 12 seconds) reads showed no active turn, operations,
new revision, publication or configuration change. This does not prove
that cancellation can undo an already committed external action.
Together these additional edits and cancellations moved staging from
1,028 to 1,042 provider attempts (USD 0.045942) and production from
127 to 140 (USD 0.04951425). Do not infer a cost per cancellation.

### Remaining decisions

1. **Vega**: `dtp-coolify-xl-brain-01` is still reserved by the production
   recovery review. Its expired authorization and empty armed selection do
   not release the reservation. Both `DeploymentService.applyVersionInternal`
   and `DeploymentProvisioningService.provision` enforce the recovery path.
   Fleet returned the generic HTTP 409 `FLEET_CHECK_REFUSED`. No version
   `ver-example` exists. The full database backup, unlike the first
   schema-filtered rehearsal, restored 70 tables and 33 rows; decryption
   matched the checksum. Demo sign-in, private API rejection, cookie,
   origin and CSRF checks, plus both HTTPS readiness endpoints passed on the
   original release. No new Vega model answer was tested. Do not disable
   the shared recovery gate. Review a transition limited to an already
   recovered deployment, its exact predecessor, owner, target, image,
   placement and authority. Verify both forward and rollback dispatch;
   continue to deny arbitrary apply and unrelated or stale approvals.
2. **Staging Support**: `CoolifyDeploymentProvider` prepares the target Desk
   binding and registers the signed HTTPS callback during deployment. The
   old Desk endpoint is not usable. Decide whether to provide an isolated
   staging Desk or separately approve a configuration change. Do not disable
   TLS verification, substitute production Desk or drop ticket permissions.
   Recheck the customer bindings, new version, image, sockets, consumer
   revision, docs, callback, handoff and rollback as one change.
3. **Other releases**: do not upgrade stopped or historical records by
   inferring activity from a database row. Production Support is a separate
   recovery item, not an upgraded Brain. Customer history access is not
   proof of an available Support conversation or a Desk ticket path.

Run the host precheck in the production handover before maintenance.
Do not resume a cancelled attempt. After either prerequisite changes, use a
new signed manifest and preview against the actual live release. The host
check is an operator safeguard; the 1.1.1 Console itself does not distinguish
the recovery reservation at preview time.

## 13. Fleet regression gate and 1.1.2 release procedure

- Public V11 test change `0b2104ff6` introduced identical suites on H2 and a
  disposable PostgreSQL 16 Docker container. The GitHub workflow fails if
  either report has skips or if case names differ. The database and gate
  transactions are real; the deployment provider is simulated. Tests cover
  two concurrent operators, one dispatch, failed first canary in a two-item
  plan and a failed rollback after expiry. The claim stays held until an
  authoritative reconciliation. Do not substitute these tests for a live
  provider restore or a signed post-upgrade verification.
- The first 1.1.2 candidate `d72de0bc6` failed the customer export UI checks
  on a missing status response. It was never activated. Use only
  [V11 e33944746](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51896438860)
  for the corrected pair. [Fleet](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51896438771)
  ran 15 cases on each engine; [customer-hosted export](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51896438742)
  passed, including missing status and mismatched identity.
- No schema, authorization grant, runtime or worker configuration changes.
  Inventory explicitly distinguishes a reserved recovery target. Preview,
  approval, start, drain and apply recheck that reservation. Reopening the
  independently verified original writer still requires a signed proof and
  matching source. Customer Updates uses the selected target, not a global
  fallback. New failed or ambiguous attempts suppress previous passes;
  approvals cannot carry over to an unrelated release.

## 14. Final paired verification, Platform 1.1.2

Staging first, then production on 26 December UTC. Both serving API and
Console revisions are `e3394474632986543f44f96cb02410065d975e6d`. The
release input comparison passed on the local integration tree and GitHub
Platform-V11. Only reviewed changes descended from public V11 were sent
to GitHub. Host configuration, credentials, operator handoffs and the
unrelated local history were not pushed. The approved runtime remains
0.8.82; a newer Platform version does not upgrade a Brain implicitly.

| Linux amd64 | Immutable manifest |
| --- | --- |
| API | `sha256:b5014ef064d5c067f9c11f31d5ad95defd81631aff3989f9960c83f2c9b40982` |
| Console | `sha256:aa91198ddbb4dadc50dc4f9bd51e22e3db55f60b826b0a04e9d256f5d6d50fcd` |

- **Staging:** the first maintenance attempt held the directory lock
  needed by the authoring readiness check. The 1.1.1 rollback recovered
  when that lock was released. Cleared only the failed staging supervisor
  counter after confirming no API process remained; left its rate limit
  unchanged. Corrected the operation to use a distinct release lock. The
  verified 1.1.2 pair, ingress, private assistant, Support path and worker
  passed. The guest and both Brain releases were retained. Inventory
  returned 59 target records and the assistant campaign was VERIFIED at
  revision 6. Staging ticket session still returns 503: staging Desk is
  retired; history and workspace reads returned successfully.
- **Production:** verified the previous and next rendered configuration
  before switching. Only API, Console and their matching private links
  were updated. The six neighboring service containers kept their IDs.
  Both serving images and mounts, the AWS TLS connection, V253, task pin,
  migration login restriction and lack of active claims were checked after
  the change. Placement found the same three running Brains out of 30
  registry records. A separate worker monitor had restarted at 04:23 UTC
  before this switch. The running assistant's seven published inputs,
  effective authority and all 140 settled provider calls were retained.
- **Operator:** Operations -> Brain fleet, or
  [production Fleet](https://console.loomai.pro/infrastructure/brain-upgrades).
  Staff inventory returned 82 production deployment/target rows, not 82
  running Brains. ProdUS and the assistant had VERIFIED campaigns, Vega
  returned RESERVED_FOR_RECOVERY and its cancelled attempt remained closed.
  Target-specific reads returned 0.8.82, 0.8.82 and 0.8.75 respectively.
  No new grants, drains, paid submissions or automatic upgrades resulted
  from those reads.
- **Customer:** Smart Brain -> Updates -> Last verified framework. The
  regular staging Console rendered the selected historical 0.8.75 value
  at 1366 and 390 px with no document overflow. The production test
  customer's two prior releases use an inactive staging destination.
  Its scoped reads succeeded but the UI correctly refused that destination;
  this is not a screenshot verification of an active production customer
  label. Both anonymous and authenticated customer checks denied operator
  inventory. Direct customer navigation redirected to deployments with
  no inventory read. Unknown targets returned no values.
- **Production Support recovery, not a Fleet upgrade:** the customer
  ticket-session endpoint returned 503. A read-only check against the
  running API configuration and production database confirmed a matching
  customer, tenant and non-archived deployment, but the configured production
  target was inactive. `SupportTicketClient.connection()` requires an active
  target and raises `SUPPORT_NOT_CONFIGURED` before the HTTP request to Desk.
  Desk and its database were healthy; that does not verify ticket handoff.
  The 15 verified production releases for this deployment all refer to the
  inactive target. The only release on an active production target was
  `FAILED` with verification `SKIPPED`. The historical 0.8.67 release is
  absent from live placement.
  Do not reactivate the retired target or switch the binding to a failed
  release. Recover and verify the approved Support configuration, data
  access and signed callback on an eligible production target first. Then
  verify an authenticated ticket session and a synthetic round trip through
  Desk with requester isolation before reporting Support available.

The live assistant saves and cancellations in section 12 occurred on
1.1.1 with the same running Brain images, not on a newly compiled Brain
after the 1.1.2 UI and preflight change. The two remaining upgrades still
require the separate decisions in section 12. Neither an expired recovery
approval nor an unavailable ticket service is a reason to weaken Fleet.

## 15. Recovered-worker handover: Vega, 26 December UTC

The [1.1.3 V11 build](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51909774987)
passed staging before production. The scoped operator review bound a
previously recovered runtime to its original rebuild receipt, worker,
owner, authority, source version and one promoted image. A normal apply
or expired review cannot authorize this transition. The original cancelled
campaign was not resumed. A fresh plan compiled the published inputs,
without taking a draft or changing connector placement.

- Fleet campaign `fleet-example-identifier`:
  VERIFIED at revision 6. Vega moved from `rel-example` / `ver-example`
  (0.8.75) to `rel-example` / `ver-example` (0.8.82).
- The demo gate held only new assistant POSTs. A fresh encrypted database
  backup was decrypted off-host; an isolated PostgreSQL restore matched
  every table count (70 tables, 33 rows). One existing database remained
  attached. The runtime and connector both used the reviewed image and
  passed readiness with zero restarts. The runtime reached its connector.
  The published actions, security, prompts, provider, knowledge, routing
  and behavior matched the previous version. Database migration 32 passed.
- The actual demo backend made a signed conversation read; anonymous access
  was rejected. Independent test sessions verified a saved workspace edit,
  isolation, origin and CSRF enforcement. No paid answer was requested:
  Vega has no hard provider meter. The gate was removed after Fleet and
  Platform verification. Rechecked both assistant routes and the signed
  read after reopening. All 30 records were checked against the three
  running placements; ProdUS and Build with AI retained their releases.

For rollback, check schema compatibility and current ownership again before
issuing a new reviewed release. Do not restore old data over newer writes.
Keep the historical split inventory separate from the post-drain pins.

## 16. Private-index recovery: production Support, 26 December UTC

This is **recovery**, not a Fleet promotion to 0.8.82. Preserve the frozen
0.8.67 publication, a separate runtime image for exact object reads, and
the existing failure records. Never run a second writer, recreate a second
database, or substitute a full bucket read for the reviewed selection.

- 1.1.4 restricted the retry to the previous connector bootstrap failure,
  verified ownership of the existing resources and refused residual
  bootstrap settings. 1.1.5 allowed the administrator to check the frozen
  authority of a retired source without enabling it for live requests.
- Source `rel-example`, failed attempt `rel-example`, new release
  `rel-example`, version `ver-example`. The worker has a separate
  read-only publication for this release. The first new preflight checked
  the retired HTTPS endpoint in the published configuration. The sealed
  publication actually uses a dedicated local Weaviate index. The certificate
  error was correct for the old origin; do not disable certificate checks.
- [V11 1.1.6](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51916818975)
  rechecks the private index only for a reviewed document retry. The
  operator checks the worker over its authenticated maintenance connection,
  deposits only a short-lived result on the matching API, previews again
  and explicitly rechecks. No customer request can supply evidence, change
  the probe host or issue an extra authorization. The request must match
  the original actor, approval, operation, application, release and worker.
- `vrf-7de54bca` failed two checks, the Weaviate probe and its summary.
  The other 27 passed. `vrf-23f58b12` on the same release passed all 29
  applicable checks, with the same eight skipped. This proves preflight
  only, not application readiness, index completeness or customer access.
- First post-apply: the connector was ready, but the new database had
  no active source. The old recovery order required full verification
  before the first index. A fresh database cannot meet both requirements.
  Keep that failure, do not change its status or mark it as a pass.
- [1.1.7](https://github.com/mahmoudashraf/AI-Fabric-Framework/commit/689f97f3a1c61fe8f619815ff5d17c482010b8c3)
  admits the first index only for the reviewed replacement, with an active
  runtime, a matching finished post-apply run, a working source connector,
  missing active sources as the only failure and a skipped evidence check.
  Reconcile the existing command for each approved document. Require all
  14 exact upload, dataset and publication decisions, distinct active sources
  and no recorded errors. Rerun the full verification suite; do not give
  an indexing result the authority of a verified release.
- Prepare the replacement Desk space only after the new binding is enabled
  on this exact release and version. Confirm the retired source, active
  consumer, customer, tenant and HTTPS origin. Keep the existing installation,
  browser origins and unpublished draft. Use the normal revision-checked
  binding operation, not an installation disable or database edit. A new
  space does not inherit historical tickets or staff assignments.

**Recovery timing.** During the first live run the interval between
completed advances grew from 43 seconds (first to second receipt) to
79 seconds (eighth to ninth). Each advance starts by revalidating the
manifest and reconciling earlier selections in order. Do not retry
concurrently. Retain the same operation key and check the saved status
after a client timeout. For larger selections, evaluate a single scoped
batch read of active source version receipts before advancing the first
unfinished item. Keep per-source approval and version checks and verify
the full set again before switching.

### 16.1 Verified recovery and remaining gates

At 08:32:47 UTC, `vrf-24dcc690` passed the existing post-deployment
verification on `rel-example`: 32 passed, zero failed and four skipped.
The original failure remains recorded. All 14 approved uploads had
distinct active sources, no recorded errors and the expected publication
decisions. The private store held 23 chunks. The independent worker report
matched the Platform digest. Search with a stored example vector returned
the correct source; the public filter admitted 12 sources and excluded two.
Another customer had no matches and an unassigned tenant was denied.
This tests retrieval, not a model-generated answer.

The recovered Desk binding became enabled. An administrator prepared the
new space and moved the existing Support consumer from revision 17 to 18
using the normal workspace readiness check. Installation revision 5 and
the draft stayed intact. The original assertion issuer and audience did
not match the new release, causing a workspace 503 despite working Desk
reads. Both were pinned to the verified authority snapshot. After removing
the temporary recovery review, the real customer checks passed again:
workspace, conversations, ticket session and list, signed runtime
authentication and shell configuration. Reading a different conversation
returned 404. All six neighboring services retained their IDs.

| Live placement | Framework | Release |
| --- | --- | --- |
| Production ProdUS | 0.8.82 | `rel-example` |
| Production Build with AI | 0.8.82 | `rel-example` |
| Production Vega | 0.8.82 | `rel-example` |
| Production Support | 0.8.67 | `rel-example` |
| Staging Build with AI | 0.8.82 | `rel-example` |
| Staging Support | 0.8.74 | `rel-example` |

The post-drain check compared 30 production records with four live
placements. Parked applications are not serving releases. Do not report
fleet-wide 0.8.82 yet:

1. Production Support needs a reviewed document-runtime transition. Pin the
   next runtime/connector images, sealed reader and exact release manifest,
   check each source version and audience, account for release-scoped vector
   filtering and retain a recoverable prior index. Rehearse rollback. Check
   the private network, proxy alias, authority, Desk callback and consumer
   revision before cutover. Never substitute the standard runtime path.
2. Staging Support still depends on retired staging Desk. Do not use the
   production Desk as a substitute. Decide on an isolated non-production
   Desk or an explicitly revised staging feature set before another apply.
3. The original Desk space still contains 15 tickets and two agents. The
   replacement has no agents. Assignment is a separate authorization decision;
   signed-in reads are not a human handoff test. No new tickets, agent grants,
   or unmetered model answer calls were made during this recovery.

## 17. Support compatibility rehearsal, 26 December 2026 UTC

Run `node infra/platform-database/lab/support-release-rehearsal.mjs` from
the repository with Node 20, JDK 21, PostgreSQL 16 tools, OpenSSL, tar
and unzip. Allow at least 1,500 MiB free and roughly 850 MiB of downloads.
The lab verifies each public OCI manifest, Linux amd64 selection and
runtime layer against the two registry digests in `support-image-pair.mjs`.
It starts only a temporary local TLS PostgreSQL cluster. It does not start
Spring, call a storage provider, send prompts or connect to a deployed DB.

On the clean run, the exact recovery 0.8.67 and standard 0.8.82 migrations,
document readers, storage scopes and active-version filters passed all
eight steps. The repository lookup uses a test adapter over synthetic
database rows. These are not results from a running vector store.

| Image and release identity | Schema | Retained rows | Admitted | Public |
| --- | ---: | ---: | ---: | ---: |
| Recovery, original | 26 | 14 | 14 | 12 |
| Standard, candidate before indexing | 32 | 14 | 0 | 0 |
| Standard, candidate with its own sources | 32 | 28 | 14 | 12 |
| Standard, same candidate after restart | 32 | 28 | 14 | 12 |
| Recovery, original identity, compatibility check only | 32 | 28 | 14 | 12 |
| Recovery, new rollback before indexing | 32 | 28 | 0 | 0 |
| Recovery, new rollback with its own sources | 32 | 42 | 14 | 12 |
| Standard, candidate after rollback rehearsal | 32 | 42 | 14 | 12 |

All migrations were repeatable. The negative checks rejected other
customers, changed releases, source versions, handles, object versions,
changed publication decisions and old rows relabeled as current.
The original identity check is **not** permission to restart a drained
writer. A rollback through a new release ID also needs its own approved
manifest and verified index. Never downgrade the schema or rewrite the
original rows.

Worker 01 reported 100 sources and 104,857,600 bytes as the configured
limits. The approved selection totals 68,073 bytes. Three sets would
require 42 source rows and 204,219 source bytes. These are counts of
original files, not measured vector storage, ingestion costs or guaranteed
capacity. Other workloads and indexing overhead still count.

Before a live transition:

1. Require a reviewed path for the recovery artifact and exact approved
   reader through Fleet for **both** forward and rollback releases. Bind
   the version, owner, target, artifact digest, source inventory, scope,
   document decisions and application pins to each reserved release.
   Ordinary runtime handover is intentionally insufficient.
2. Keep the prior index recoverable. The live probe counts every chunk in
   its single tenant. The runtime can filter stale hits after retrieval;
   that alone does not prove that stale results cannot crowd out relevant
   hits. Prefer a separate sealed index generation, or prove release
   filtering before ranking. Do not weaken the aggregate count check.
3. Exercise a private, full-stack rehearsal, including index rebuild,
   search and rollback, before changing live Support. Require the same
   exact file versions, approved processing, 12 public / 2 restricted
   decisions, negative tenant checks, signed Desk callback and normal
   authenticated conversation route. Preserve the consumer and installation
   unless the revision-bound replacement is verified.

## 18. Support release policy, 26 December 2026 UTC

This supersedes the release-specific document selection and staging Desk
requirements in sections 16 and 17. A release is still audited, but publishing
a new runtime is not a new decision about which files Support may read.

- The [0.8.82 runtime build](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51945086769)
  at V11 `cdefe293f` reads schema 2. Its owner is the tenant, customer, Brain
  and target, without a release ID. Preserve the read-only storage binding,
  dataset, bucket, region, prefix, exact immutable object versions, content
  checks and processing and publication decisions. No bucket discovery.
- On the worker, derive the stable selection from the encrypted approval
  using `brain_support_manifest`. Compare with a separately reviewed digest;
  do not translate an arbitrary supplied manifest. Set `brainManifest` to
  that digest. The stable mount uses this digest. Keep `manifest` and the
  old read-only mount during the rollback window. Never edit a v1 file or
  disable its original release check. Do not include private files in Git.
- Reindex once for the v1-to-v2 transition. Verify one active source for
  each of 14 approved versions (12 public, 2 restricted), no stale hits,
  no access across tenants, normal signed-in Support and the production
  Desk connection. Keep the original index available for rollback. Later
  same-owner runtime upgrades can reuse the v2 approval, including when
  reindexing. Changing the owner, target, reader or files requires review.
- The staging-only chat projection was withdrawn before application.
  Never use its cancelled preview, remove ticket commands or substitute
  production Desk. Use the restored service and the full publication.

### Verified checkpoints

- [1.1.8 images](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51946648621),
  [Fleet on H2 and PostgreSQL](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51946648614),
  [storage](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51946648677)
  and [Desk and quota](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51946648718)
  passed. Staging API and Console briefly served 1.1.8. A customer accessed chat,
  signed identity and shell; tickets, handoff and Desk IDs were absent or
  disabled. Staff and other conversations were denied. The staging Support
  preview reached PREFLIGHT with no unexpected changes. Do not equate that
  with a new runtime, consumer assignment or completed Fleet upgrade.
- Production worker: both mounts were regenerated or verified from the
  encrypted originals. Only the runtime uid has a named read ACL. Restarting
  the one-shot publication service did not replace either container.
  The prior index had 14 sources, 23 chunks, correct audience counts, a
  matching similarity lookup, no foreign customer hits and tenant denial.
- The candidate image (index `sha256:b9b3da1e7d91eaa6a3e2373b45f3c8f11e0b45837a886f129c1c2884afde2e84`)
  passed `infra/platform-database/lab/SupportApprovalCheck.java` as uid
  10001 on the production worker with no network, no provider or database
  credentials and only two selection files mounted read-only. The old list
  rejected the alternate release. The new one accepted both releases with
  the identical 14 entries, including access flags, and rejected changed
  customer, tenant, Brain, target and reader. This is not evidence of a
  production traffic switch or a completed index rebuild.

## 19. Staging Desk restored and Support upgraded via Fleet (26 December)

- Platform-V11 1.1.9 (`45c572fbc`) removes the staging-only projection.
  [Images](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51949856003),
  [Fleet](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51949856004),
  [storage](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51949856046)
  and [Desk](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51949856024)
  passed. The staged Fleet Apply used those images.
- Staging Desk is separate on the second Hetzner host. Compare all 24
  archived table digests first. Serve only the scoped database (20 compared
  row groups, four empty auth/operational tables, no old destinations,
  outbound mail off). Customer bootstrap includes tickets and handoff;
  staff and foreign conversations are denied. This is not yet proof of
  a live reply on the upgraded connector.
- Use Fleet campaign `fleet-example-identifier` for
  `dep-example`, target `dtp-onehome-staging`, from `rel-example` to
  version `ver-example` with the separate connector. PREFLIGHT shows
  no configuration delta. The pre-upgrade tenant audit found 13 approved
  documents and 18 vectors; filtered queries passed and foreign access
  was denied. Require restore, drain, apply and fresh verification before
  reporting completion.

### Live application and consumer handoff

- Encrypted backup after drain; two isolated restores and V31/V32
  rehearsals retained all 74 existing tables and added four. The initial
  ledger contained 110 settled provider attempts. Fleet issued one Apply.
  The platform verified release `rel-example` / `ver-example` with
  artifact `dsa-example`. Check the final runtime and connector, not
  intermediate bootstrap containers. Neither retains database setup
  credentials. The staging Desk baseline was two tickets, one returned
  conversation, three completed callbacks and no pending notifications.
- The ordinary binding endpoint correctly returned a conflict while
  Fleet held the deployment. Never unlock early or record an untested
  journey. [Platform 1.1.10](https://github.com/mahmoudashraf/AI-Fabric-Framework/commit/66524bab025f969a896153aec093b4189963c358)
  adds the signed consumer handoff. [Images](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51956299829),
  [Fleet](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51956299748),
  [storage](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51956299728)
  and [export](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51956299741)
  passed. The staging control plane advanced during maintenance; the
  applied runtime manifest and original proof were not rewritten.
- Fleet BIND (revision 5 to 6) preserved the existing customer, tenant,
  consumer, target and installation. The verified assignment advanced
  from revision 22 to 23. The Fleet claim remained in force until Verify.
  See `infra/staging-candidate/README.md` for the signed review and
  fail-closed APPLY, ASSIGN and SERVING sequence.

### Verification on regular staging

- API and Console 1.1.10, customer gateway and both private Desk links
  healthy. Signed-in customer access, assistant team and Autonomous
  readiness, Support shell and identity all passed. Staff operations and
  an unrelated conversation were denied. Customer login saw tickets and
  handoff on the correct Desk binding with two agents.
- Index audit: 13 documents, 18 vectors, correct ownership, scoped
  searches and negative tenant checks. After the upgrade a single real
  documentation question returned an answer in 16.947 seconds with
  knowledge evidence, 18 source entries and no actions. Both messages
  were saved and the signed-in reread matched the answer exactly.
- A separate synthetic handoff reached WAITING in Desk, cancellation
  reached CANCELLED and the customer reread AI_ACTIVE. Two new dispatch
  receipts, unchanged ticket count and no queued notifications. This
  verifies request and cancellation, not a human agent writing a reply.
- Fleet Verify recorded revision 7, run and item VERIFIED. Readback:
  APPLIED_VERIFIED, ACTIVE, PASSED; application, connector and database
  RUNNING_HEALTHY, Desk ENABLED. No open claim, gate, release or goal.
  Staging remained on one.com; only its Desk runs on Hetzner.
- Post-verification Console top-up acknowledged for two staging attempts,
  10 used of 12. At readback 236,599 of 750,000 tokens, USD 0.18979845
  of USD 0.53, 116 settled provider attempts and none outstanding. No
  change to spend, tokens, expiry or prior usage. Recheck the effective
  allowance and time before any further paid test. Production Support
  remains separate; do not reuse these grants, artifacts or approvals.

### Platform parity after the staging release

The same 1.1.10 pair passed on the production XL at 14:09 UTC. The only
rendered changes were the API and Console images and corresponding private
link image ID. Customer login, signed runtime, ticket session and access
denials passed before and after. ProdUS confirmed both paired specialist
checks against the exact retained release. No fresh approval or model call.
See `infra/platform-database/PRODUCTION-HOST.md` for rollback boundaries.

### Production Support image audit

See `infra/platform-database/RECOVERY-RUNTIME-REVIEW.md`, 26 December,
14:18 UTC. The actual recovery delta matched V11, including all seven
implementation files and two test files. The original and recovery
images contained no separate connector, runner or unpacked library
changes. The 0.8.82 candidate retained the affected classes and migration
checksums. 264 focused tests passed. No production Support switch or
approval of a different document set follows from this result.

## 20. Production Support Fleet transition, 26 December, Platform 1.1.11

Platform `1dfddea00` plus `c9349b0f3` (base `66524bab0`) passed the
[V11 image build](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51964635339).
This Platform release did not promote or switch the Support runtime.
Keep the active Support writer, its private index and original release
on 0.8.67 during qualification.

- Use an explicit document transition in the existing unarmed production
  Fleet review, separate from ordinary runtime handover and from Rebuild.
  Require the exact original, failed attempt and successful recovery
  receipts, the two previous image approvals, the runtime and connector
  identities, the database and the read-only storage handle. Never offer
  the special image as a normal deployment source. Both APPLY and dispatch
  require the existing approved Fleet item and unchanged normalized
  configuration, now including the document transition digest.
- The file grant for the standard runtime has no release ID. Reuse the
  verified schema 2 selection; mount by its digest. Independently verify
  each full storage snapshot before excluding only the compiled version
  ID for comparison. Preserve all reader revisions. Reserve two operation
  IDs against replay. Only the legacy rollback reader needs a separate
  schema 1 seal for its new release; derive that seal from the original
  encrypted source. Do not replace the serving selection.
- [Worker checks](../../../../../../../../infra/platform-database/PRODUCTION-HOST.md)
  are separate from the V11 public source. Fleet PREPARE must include
  documentSelection, rollbackSelection and indexBackup. DRAINED and
  ROLLBACK need documentSelection, privateIndex and emptyIndex. VERIFIED
  and RESTORED require documentSelection, privateIndex and reindexed in
  addition to all existing signed checks. No manual assertion of success.
- Local checks: 420 Platform tests in 22 suites, no skips, and 33 operator
  tests passed. An independent production read matched all six secret
  revision timestamps, previous recovery metadata, reader and inventory.
  The revised worker probe passed against the original running deployment:
  14 sources, 12 public, 2 restricted, 23 chunks, matching per-source
  decisions, single private tenant and unassigned tenant denied.

### Signed reindex and verification

The selection digest covers all approved uploads, their exact object
versions, source and approval revisions, datasets, and individual publication
decisions. Validate the entire bound folder including nested objects. A
read-only check matched the existing 14 approvals (12 public) on AWS.
No fresh selection or directory listing is implied by a release change.

For the reviewed transition, Check release requests reindexing only after
successful application or a verification failure solely due to the absent
index. Reindex approved documents requires a fresh signed REINDEX observation
and the exact active claim, release, target, version and reviewed artifact.
Persist each source operation independently; resume the outstanding source
before starting another. Pausing does not unlock the Brain. A frozen file
approval is not an indexing receipt. Require every original decision to match,
re-run release verification and retain the claim until live proof is accepted.

Local qualification: 425 backend tests (23 suites, none skipped), 33 operator
tests and Console type checks passed. Chromium at 1440 and 390 pixels using
simulated responses checked mandatory proof, explicit confirmation, exactly
one scoped reindex request, progress readback and pause. These were not
production ingestion or traffic tests.

### Live Platform checks, 15:11 UTC

The three remote suites (Fleet, storage, environment quota and Desk)
passed. Staging and then production installed the identical Linux amd64
pair. Both accepted a signed-in customer, returned Support history and a
signed runtime session, advertised tickets and handoff, and reported the
managed assistant ready with Autonomous enabled. Fleet inventory was
not accessible to the customer; an unrelated conversation returned 404.
Both Console roots and Smart Brains pages returned 200. No paid calls,
new tickets or changes to existing Brain placements were needed.

Staging retained the verified revision 7 Support campaign and both
verified releases. On the XL, all four Brain releases, three private
links, six neighboring containers and the ProdUS binding matched. No
Fleet claim or active campaign remained in either environment.

### Remaining gates

1. Exercise the Fleet-held reindex path against an empty private generation
   before cutting traffic. Verify the new release independently.
2. Rehearse both directions with the published settings and retained
   source image. Independently prove all sources, authorization, grounded
   answers, saved reread, consumer and signed Desk handoff. Restore the
   original writer on any failed rehearsal. Do not touch ProdUS.
3. Register the verified schema 2 artifact through
   the normal process. Do not treat other 0.8.82 images as equivalent.
   Record the actual campaign, images, releases and post-upgrade results.

## 21. Single-release recovery, Platform 1.1.12 and 1.1.13

Production Support's first attempt found that the previously reviewed
integration pins covered the unchanged published configuration on 0.8.67
but not its 0.8.82 compilation. Fleet released the drain and cancelled
before a provider dispatch. [1.1.12](https://github.com/mahmoudashraf/AI-Fabric-Framework/commit/593b0ed5724a601b689481613de80b8569627812)
limits continuity to matching, normalized publications under an active
reviewed handover or its verified result. A draft or changed binding is
not authority. Staging and production verified that Platform pair.

The next attempt reached PRE_APPLY_BLOCKED: the index receipt was 319
seconds old against a 300-second limit. No provider resources had been
created. Original serving was restored with 14 sources and 23 chunks.
[1.1.13](https://github.com/mahmoudashraf/AI-Fabric-Framework/commit/ce2753679900684d04660baa0c48ee924359154f)
retains the original claim and request. VERIFY identifies an eligible
index-only block. RECHECK requires new signed evidence plus a fresh
worker receipt bound to the failed verification. It queues only that
same release, once. A changed actor, target, publication, earlier attempt,
provider effect or other failed check prevents the retry.

Release checks: [Fleet](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51973867129),
[storage](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51973866993),
[Desk and quotas](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51973867029),
[images](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51973867012).
Use the [operator procedure](../../../../../../../../infra/platform-database/PRODUCTION-HOST.md)
for the private probe and reindex. The live campaign, not a rehearsal,
is the completion record.

## 22. Production Support read-only mount (26 December)

Platform 1.1.14, V11 `7f8338643`. The corrected preflight exposed the
legacy Coolify storage mapping before either service started. The operator
restored the previous runtime's index, kept the original volume, checked the
approved list and indexer, and updated the existing persistent mount via
Coolify. Its name is now derived from the application and approved Brain
manifest. It does not change on a runtime-only release.

The normal cold pipeline starts from preflight, not from a completed
provider step. MOUNT_RECHECK is limited to the specific failed publication
step with no candidate resource handles, no dispatch and a confirmed new
mount. It requires the active claim, same actor, same operation, same
deployment, new signed drain evidence and the fresh worker probe. The
previous failure and progress are preserved. Other provisioning failures
do not qualify. See the [operator guide](../../../../../../../../infra/platform-database/PRODUCTION-HOST.md).

The preceding Support runtime and separate connector took 191 and 190
seconds respectively. Allow at least that combined time on a comparable
worker before adding Platform checks, reindex, routing and handoff.
Do not infer a deployment failure from the gap between process readiness
and Coolify job completion. Check the actual queue before retrying.

GitHub: [Fleet](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51975743253),
[storage](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51975743172),
[Desk and quotas](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51975743261),
[images](https://github.com/mahmoudashraf/AI-Fabric-Framework/actions/runs/51975743191).

## 23. Verified fleet, 26 December 2026 17:06 UTC

Both environments run the API and Console from Platform-V11 `7f8338643`,
schema 253. The framework version is common; the image, application version,
connector mode and authorization remain specific to each deployment.

| Environment | Brain | Active release | Version |
| --- | --- | --- | --- |
| Production | ProdUS | `rel-example` | `ver-example` |
| Production | Build with AI | `rel-example` | `ver-example` |
| Production | Vega | `rel-example` | `ver-example` |
| Production | Support | `rel-example` | `ver-example` |
| Staging | Build with AI | `rel-example` | `ver-example` |
| Staging | Support | `rel-example` | `ver-example` |

ProdUS went first. The owner session verified the internal adviser and
the external repository review with explicit consent, one START and one
STEER, two receipts and a saved, manager-reviewed answer. The final Support
switch did not replay either request or change the task binding. Dormant
registrations were not started. The 30 production registry records are not
30 running Brains.

### Production Support campaign

The operator used the regular production Fleet path directly, not an
additional test deployment or a rollback rehearsal. Run
`fleet-example-identifier` and item
`item-example-identifier` reached VERIFIED at revision 27.
Source `rel-example` used the former 0.8.67 recovery image. The destination
uses standard artifact `dsa-example` (V11 Runtime `cdefe293f`), the
published settings and the separate connector. No release ID is needed
to approve the same files again. Index receipts still identify the writer.

1. The original post-apply check `vrf-989a8b4b` found only missing active
   sources. Fleet retained the claim and reindexed the existing selection.
   The first request at 16:50 UTC reported zero complete. The last finished
   at 17:01 UTC, revision 25. All 14 distinct sources were ACTIVE with no
   errors. Independent filtered search matched the publication decisions
   (12 public, 2 restricted) and all 23 passages; an unassigned tenant was
   denied. The private reader stayed read-only without listing permission.
2. The stored rerun `vrf-fec9dcbe` passed 32 checks including retrieval,
   authorization and actions, with zero failures. Signed BIND at revision 26
   switched exactly one consumer, binding revision 18 to 19. Original failed
   receipts remain visible as history.
3. A production customer asked how to verify document readiness. The answer
   took 13.711 seconds with 18 source entries and no actions. The two saved
   messages included the same answer. An unrelated conversation returned
   404. Desk received the handoff and cancellation, WAITING to CANCELLED,
   with two receipts, no new ticket or notification and no open callback.
   Customer state returned to AI_ACTIVE. No human reply was tested.
4. VERIFY released the claim and gate. After removing temporary authorization
   and restarting only the API, the regular customer login, signed runtime,
   staff denial and Support session passed again. The XL placement check
   matched all four verified production releases, with no extra writer.
   Six neighboring services and the private links were unchanged. Keep
   the old volume and index backup for reviewed recovery, not a second
   active writer. See the [operator procedure](../../../../../../../../infra/platform-database/PRODUCTION-HOST.md).

## 24. Routine upgrades leave the document index alone (Platform 1.1.15)

This is a follow-up to section 23, not part of the verified 1.1.14 release.
Only decoupling document work is in scope. No Coolify timing, connector
deployment or runtime changes.

For an automatic in-place apply, including Fleet verification, compare the
immediately preceding release on the same Brain and target. Require a
verified active predecessor, matching provider and authenticated storage
snapshots. Ignore only the version ID after checking each snapshot against
its own version. Current ownership, credential revisions, runtime authority
and published configuration are still verified. Do not compare documents.

With that continuity, do not call the indexing overview (counts vectors),
storage status (can list or stat objects), source list, preview or retrieval
proof. Report those probes as SKIPPED. Compare configured entity types using
the authenticated runtime overview. An upgrade does not issue indexing
commands, copy receipts or assert that the knowledge is fresh.

Missing or changed authority, first installations, promotions, the sealed
recovery transition and manual verification do not use this shortcut.
Explicit activation that requires fresh knowledge evidence still requires
an actual verification; SKIPPED is not a substitute. Restore an absent
index with the existing recovery procedure, not a routine release.

The 14-file reindex in section 23 was a one-time recovery transition.
Its duration is not an estimate of the savings on an ordinary upgrade.
Platform-V11 6d30b5bd6 passed the Fleet and storage workflows and the
paired image build. The API and Console were verified first on staging
and then on production on 26 December 2026. Both staging and all four
production Brain releases were retained. No Brain was redeployed to
benchmark this change. On the next eligible upgrade, check for SKIPPED
document probes and compare elapsed time with a similar ordinary upgrade.
Use separate manual verification when fresh knowledge evidence is needed.

## 25. Convert an installed standalone pair without republishing

The operator action in **Operations > Brain fleet > Embed connector**
submits one idempotent placement request. It is not a version upgrade or a
customer operation. It pins the verified source, image, target, approval,
physical resources, configuration, account, two role credentials and limits.
It never publishes a pending draft. Managed Build with AI has no connector
pair; customer-hosted connectors, unverified images and custom limits do not
qualify. Leave **Standalone** selected for a separate on-premises connector.

The browser does not have a host signing key. One click queues the request,
not an unattended apply. A trusted operator must be available for these
steps; do not distribute the operator key to the API, controller or workers.

1. Read the campaign and its placement binding. Require the single active
   claim and exact current release. Inspect both owned apps on that worker
   with `fleet-connector-observe.py DEPLOYMENT TARGET RELEASE SEPARATE`.
   The reported contract must equal the release-derived digest. A remote
   policy must be the *live* connector, not just a historical published URL.
   Never redirect an independent policy service. Verify idle work, immutable
   images, storage and peer identity, available memory and a protected copy
   of both configurations. Check Desk and any private network dependencies.
2. With the signed EMBED_APPLY observation for that campaign, Fleet updates
   both controller environment variants and stops the pair before starting
   one runtime. The connector keeps its own logical configuration and keys.
   The standard 1024 + 768 MiB pair becomes 1280 MiB hard, 640 MiB reserved,
   one CPU instead of 1.25. Do not change the database, mounted publications,
   document selection or vector store. Do not start a second writer.
3. Check the pre-approved private routes, then repeat the host observation
   in EMBEDDED mode. Verify runtime identity, local connector and policy,
   authorization denials, app access and single-writer status. Sign the
   **observed** contract, not the planned one. Fleet repeats release checks,
   rebinds the existing public Desk callback if applicable, records the
   placement against this release and parks the stopped connector. The
   private staging Desk edge keeps its public URL and must match the
   verified placement pin. Test Desk after reopening the edge.
4. Cancel before dispatch only. On ambiguity, keep the claim, inspect the
   actual controller and hosts and do not blindly repeat the request.
   Before verification, use EMBED_RESTORE with the saved original contract,
   restore any pinned routes, then EMBED_RESTORED with a fresh SEPARATE
   observation. After VERIFIED, reverting is a separate reviewed operation;
   never restart the retained app beside an embedded listener.

The effective placement belongs to this target/release. A future publication
must also select a compatible embedded target and connector setting; do not
assume this conversion rewrites old signed versions or pending drafts.
Acceptance uses initial and warmed cgroup samples, not an endurance claim.

See the [26 December live results](../../../../../../../../infra/platform-database/EMBEDDED-CONNECTOR-RESULTS.md)
for all four verified placements, observed resource use and limitations.
