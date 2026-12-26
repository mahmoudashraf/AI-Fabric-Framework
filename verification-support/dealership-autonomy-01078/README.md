# Dealership autonomy qualification

Plan: 010.78 Dealership Autonomous Demo and Live Value Qualification.

Current status on 1 December 2026: **implementation in progress, no mode
change or paid inference**. The actual public demo maps to `dep-example`.
Its registered artifact declares SDK 0.8.62 and lacks
`conversational-autonomy-v1`. Upgrade qualification is required before an
honest Standard/Autonomous comparison.

A subsequent running-container inspection confirms Framework 0.8.62 embedded
JAR entries in the actual application. Native overview returned 401 using the
existing operator verification context; the budget endpoint returned 404.
Effective settings and financial headroom are therefore **not verified**.
These results are in `2026-12-01_NATIVE_PREFLIGHT.json`; they do not authorize
bypassing authentication or treating a missing endpoint as unlimited funding.

Later scoped authentication succeeds with overview HTTP 200. The original
verification context used a different trusted key than the target. The demo's
actual configured provider-budget flag is false, explaining the 404; it does
not establish a paid test allocation. The frozen private observation is under
`.codex/private/dealership-autonomy-01078` outside the repository.

Earlier public/private staging timeouts were traced to host-wide OOM after the
existing server was reduced to 8 GB, not a bad SSH key. The owner approved
non-destructive Rescue recovery and selective container startup. Staging is
reachable again with 26 selected containers running and 31 paused; Framework
demos remain intact with autostart disabled. Core HTTPS health checks pass,
including the simulator dependencies from production. See
`STAGING_RECOVERY.md` and `2026-12-01_STAGING_FILTERED_DOCKER.json`.

The owner separately approved the bounded Framework recorder fix; candidate
0.8.73 is committed as `61b70668`, with 61 focused cases, release source guards
and the complete local 32-module release reactor passing. Hosted qualification
and publication still require reconciliation. Neither a mode comparison nor a
production Framework rollout is claimed by the server recovery.

`2026-12-01_READ_ONLY_PREFLIGHT.json` contains a deliberately projected record
of public GETs and authenticated Platform metadata GETs. It does not contain
keys, browser identities, customer data or model payloads. It does not prove
native embedded JARs, budget availability or answer quality.
The separate native preflight records the later JAR entry inspection, not an
official artifact checksum comparison or successful AI conversation.

## Prepared material

- `scenarios.json`: 12 core and 8 additional journeys, all **planned**.
- `preflight.mjs`: GET-only public health/manifest and optional operator
  release/artifact readback. A changed installation/runtime stops the check.
- `preflight.test.mjs`: mocked contract, scope, secret-projection and
  no-inference tests. These are not live AI quality tests.
- `ConversationRecordingReadinessProbe.java` / `run-recording-probe.mjs`:
  offline gate characterization using cached SDK artifacts and a synthetic
  trusted workflow binding. 0.8.72 skips its successful outcome; the local
  0.8.73 candidate admits it while unbound metadata remains skipped. This is
  not publication proof, a paid chat or a full ownership/epoch test.

```sh
node --test verification-support/dealership-autonomy-01078/preflight.test.mjs
node verification-support/dealership-autonomy-01078/preflight.mjs
```

An authorized operator can provide their existing private operations module
using `--operator-module /absolute/private/operations.mjs`. The helper calls
only its `platform('production', path, {method: 'GET'})` read interface. Keep
that module and all credentials outside the repository. `--out` accepts a new
output file and refuses to overwrite an earlier observed run.

The paid execution harness is intentionally not enabled by this preflight.
Read actual financial headroom and prepare the existing staging runtime first.
Use the public manifest's canonical conversation routes, freeze A1/B1 on the
same new SDK, and do not use the old legacy query runner as proof of autonomy.

Any future raw transcripts, provider metadata or identity-bearing receiver
records belong in private evidence storage. Commit only reviewed, redacted
reports. All semantic grading must use source facts and real receipts rather
than lexical answer matching.
