# Bare Brain Defaults And Worker Monitoring Acceptance

Date: 1 December 2026. Status: verified on staging and production.

## Scope

The owner approved fixing bare-template authority/authorization and enrolling the
already-owned additional worker in central monitoring. No server was resized,
purchased, moved or reinstalled. No existing Brain deployment was upgraded,
restarted or repointed by this work.

The follow-on customer-hosted Docker export feature is a separate workstream;
its local/container qualification is not implied by this acceptance record.

## Creation And Authorization

Backend commit `db7a33d51d38666bc225feee11101ce723f870a3` passed CI
`46573623027` and environment/quota regression CI `46573623012`. Its exact
OCI source revision and registry digest were verified on both backend services.

New Brain creation now records:

```json
{
  "authzMode": "ALLOW_VERIFIED",
  "targetScopedAuthorityEnabled": true,
  "publicRuntimeBootstrapEnabled": false,
  "adminApiKeyEnabled": true,
  "connectorApiKeyEnabled": true
}
```

This is a deliberate starting policy for a self-contained new Brain, not a
fallback after authorization failure. Signed caller/tenant/Brain identity and
conversation ownership remain required. No public/anonymous access was enabled.
Existing drafts, versions and configured remote policies were not migrated.
The target flag reuses the existing canonical authority-freeze/materialization
path introduced by `31ce9e1a4`; no second signing-key mechanism was added.

An explicitly selected `REMOTE_HTTP` policy with target-scoped authority now
requires a valid direct HTTP(S) authorization address or an enabled, configured
connector authorization route. Missing configuration blocks publication with
`REMOTE_AUTHZ_CONNECTION_REQUIRED`; the selected policy stays `REMOTE_HTTP`.
Legacy drafts without the opt-in target flag keep their existing validation.
Live tests in both environments proved the missing-connection rejection and
structural acceptance of a configured URL, then restored the original defaults.
The URL validation test is not a claim of remote-service reachability.

## Fresh Production Proof

- Isolated verification customer: `cus-24dcadad`.
- New Brain: `dep-bb7534cc`, **Bare defaults production verification**.
- Version: `ver-b38fc7aa`; release: `rel-9bac9ab8`.
- Target: `dtp-coolify-onehome-production`, worker `85.190.125.162`.
- Runtime artifact: `dsa-b941860f`, Framework `0.8.72`, digest
  `sha256:cbd93713d6fac218a1de81d5450dd34387fc5cae91eaf334c3c153d23991fc7b`.
- Normal publication/apply reached `APPLIED_VERIFIED`, verification
  `vrf-9ebe3734`: **27 passed, 0 failed, 7 not applicable**.
- Read-only SQL confirmed a real frozen authority snapshot and fingerprint;
  none was synthesized or inserted to make verification pass.

No manual token issuer, public-bootstrap workaround or raw key was added to this
Brain. Its two actual model responses confirmed synthetic opening hours and
answered the follow-up closing time using the same conversation. The normal
authorized history API returned both turns. Unauthenticated
`/api/chat/me/query` and `/api/admin/overview` requests returned 401.

[Open this verification Brain](https://console.loomai.pro/smart-brains/dep-bb7534cc/try?targetProfileId=dtp-coolify-onehome-production).
Administrator access to the isolated verification workspace is required.

Both this new canary and the original `dep-000c5857` are running for inspection.
The isolated workspace now uses 2 of its 2 infrastructure slots. The original
canary was not edited or restarted. Staging qualification `dep-1b272288` is a
draft-only test and has no provisioned infrastructure.

This is a bare infrastructure/conversation proof, not RAG, business writes,
standalone Engage, load/capacity or high-availability qualification. The seven
not-applicable checks are not hidden failures or evidence that indexing ran.

## Central Monitoring

The production Operations service now includes source `production-worker-02`
with its own ingest-only credential. Its previous source, read credential,
image and unrelated environment settings were preserved. Both Platform backends
append this source without replacing staging or production monitoring sources.

The worker runs the existing bounded, hardened systemd collector and minute
timer. Only fixed native host/container measurements are collected; container
environment values and application logs are not telemetry payloads. The worker
holds only its source-scoped ingest key, not the fleet reader or Operations
administrator credential. Configuration is root-owned mode 0600; temporary
installation copies were removed from the operator home directory.

Collector commit `0841b6abd` fixes native Coolify database identity projection:
managed database containers omit `coolify.name`, so their observed Compose
project identifies the provider resource. Platform still resolves ownership
against its own exact server/target-scoped resource handles, not names or
customer labels. Both canaries' runtime, connector and PostgreSQL containers
map correctly in production; proxy/sentinel remain unassigned shared services.

Live security checks:

- Worker ingest key reading a server or fleet: 403.
- Unknown credential: 401.
- Read key submitting a sample: 403.
- Worker key submitting another server's valid sample: 403
  `TELEMETRY_SOURCE_MISMATCH`, before storage.
- Authorized latest/history reads: 200 with real fresh samples and multiple
  one-minute history buckets. CPU, memory, disk and measured network rates were
  present; initial missing rates were not invented as zero.

Normal staff-session browser checks passed on both environments: fleet view,
new-host history selection, inspector open/close and exact authenticated API
responses, without JavaScript errors. Test-owned browser sessions were logged
out; existing user sessions were not touched.

[Production monitoring](https://console.loomai.pro/infrastructure/monitoring)
requires a Platform administrator session. Staging can display the host's
measurements but does not inherit production's Brain ownership records.

UI commit `d0fcb6f565335908737fa417d6bdf6be3780c05a`, CI `46575381961`,
fixes only fractional-byte chart formatting. Exact healthy source/digest and
unchanged UI environment settings were verified in staging then production.
No customer layout or navigation redesign was included.

## Non-Regression And Tests

Read-only before/after hashes matched all **60 existing deployment rows,
287 drafts and 225 published versions**. All nine existing target profiles,
156 provider resource identity/placement bindings and pre-existing native Brain
application identity/image/placement projections were unchanged. The separately
approved Platform backend/UI and Operations service restarts are not Brain
rollouts. No usage allowance, funding mode or quota was changed.

- Focused backend tests: 211 passed, zero failures/skips.
- Collector/updater tests: 47 passed.
- Monitoring model/browser regressions: 18 passed.
- UI production build: passed; existing bundle-size warning remains.
- Both relevant image publication workflows succeeded. Production controller
  route inspection confirmed GET and POST lifecycle support; no speculative
  compatibility adapter or controller upgrade was added.

Private credentials, native receipts, exact image proofs and screenshots remain
in `~/.codex/private/loomai-bare-monitoring-20261201/`. They are not included in
this public-safe record.
