# Updating the existing ProdUS development deployment

This runbook is specific to the owner-authorized ProdUS deployment. The app
and both workers share the existing review database; the manager is registered
separately in LoomAI. Do not treat a successful deploy as a successful review.

## Boundaries

* Studio, the API/receiver and the saved-findings worker run their respective
  published images. Keep the existing identity, edge, grants and data volumes.
  The [product routes](owner-products.conf) support product creation, listing
  and the owner's repository summary refresh. The last route rebuilds signals
  from saved data; it never grants or starts a review. Install inside the
  owner nginx server block. The receiver authenticates and checks ownership.
* The native source worker uses the filesystem exported from the published
  repository-worker image. Docker on this host cannot run the nested Codex
  sandbox with its normal policy. Do **not** relax Docker or Codex isolation.
  The [service](produs-source.service) uses a locked no-login identity,
  a read-only root, per-job storage and private credentials. The CLI receives
  neither the provider key nor the database credentials.
* The Compose source-worker container is **only a network holder**. Use the
  same pinned source image, entrypoint `["/bin/sleep","infinity"]`, empty
  command, UID/GID 10001, read-only filesystem, all capabilities dropped,
  no new privileges, no credentials, mounts or ports. Keep just the three
  internal networks, 24 MiB, 0.05 CPU, eight processes and automatic restart.
  The [network unit](produs-source-net.service) uses a
  [checked namespace](produs-source.network.sh); only the database and the
  existing GitHub and model egress proxies are needed. Do not expose the
  host network or Docker socket to the reviewer.
* Mount [egress.cjs](egress.cjs) read-only at `/egress.cjs` in the existing
  internal AI proxy. Its only destination is `api.openai.com:443`. Keep
  its idle timeout (55s) longer than the model request deadline (45s).
  Test CONNECT denial for an unapproved name and a verified TLS handshake
  for the approved name. Never log payloads or add a public port.

## Verified image pins, 21 December 2026

Use the immutable digests from [82b3044](https://github.com/mahmoudashraf/ProdUS/actions/runs/50845659453)
for the engineering recheck. The native worker root must match the holder.
The checked repository revision is separate from these running service pins.
All images are in `ghcr.io/mahmoudashraf/`.

| Image | SHA-256 |
| --- | --- |
| produs-review-studio | `350457f579352aca450610c00a0820cb37164943db3ed9cb796cf65b450472d1` |
| produs-review-api | `a622a5e4758f968289c84448b099603ead1abed280784ae52799cd867df7b54a` |
| produs-evidence-worker | `00a792e91f1cb0de4256c9a88cef8c57546fd12485c6f7bcca20bb0c0cae2421` |
| produs-repository-worker | `02af6d57ad1da91c95bf4fc87d13fd263b8f69a7ddc2186436141c412e74b514` |

Prior pins for recovery: [1d797ee](https://github.com/mahmoudashraf/ProdUS/actions/runs/50807398511)
and, for the repository worker only, [df66dae](https://github.com/mahmoudashraf/ProdUS/actions/runs/50813671810).
Drain before switching versions. Older workers cannot interpret verification
grants. Do not process new grants on the previous workers or drop stored proof.

| Image | SHA-256 |
| --- | --- |
| produs-review-studio | `89b674a38ff0476f5403004e96e2dee52e9694ef90835b2b3bba7649af728382` |
| produs-review-api | `e4411ef47f1a28c6e5f35ef4e268d8134d5c8b72e7eac553d84543dcd3d2e04d` |
| produs-evidence-worker | `a4b09d4ef783c9794d7f03d781e655ce234960c6fc7b0f48accde46ed3216fb1` |
| produs-repository-worker | `bffe3392b3ad01dd2ba7329b4eec930b02c92e303bd1ebb25cdebddf37484881` |

Previous repository worker (1d797ee): `3401e9782a49aefcfd743c3fca69498cdcef739db5d7fe6f0b244bb4cd86a3f2`.
If reverting only the recap, revert the holder and native root together;
the previous version can omit earlier findings from the closing assessment.

## Release checklist

1. Check the verified CI revision and all four immutable image digests. Check
   free space and memory. Verify a full read of a fresh database backup and
   compare protected copies of current service configuration and scope pins.
   Do not print credentials or serialize them into this repository.
2. Ensure no active owner grants, reserved worker calls or pending deliveries
   before a worker policy change. Retain old starts, reservations, reports and
   grant history. Never reinterpret an older approval as native checkout access.
   Check table ownership before starting a new receiver. On this installation
   the database operator, **not** the app, owns `review_allowances` and
   `review_allowance_starts`. For V049, quiesce the receiver, check the
   Liquibase lock and last applied changeset, and use the release's Liquibase
   version to generate PostgreSQL update SQL for the pending changes only.
   Apply both 4900 and 4901 with their generated checksums in a transaction.
   Continue the existing changelog order if generating offline. Use the table
   owner only for its own DDL. Verify unchanged owners, counts, reservations
   and custom ceiling constraint before committing. Require normal Liquibase
   validation at startup. Never grant the receiver ownership, clear checksums
   or mark the migration applied without executing it.
   For V050 apply the same procedure after 4901. Pause review writers,
   verify a fresh backup and recheck counts. Run 5000 as the grant table
   owner, 5001 as the allowance table owner, and record the actual changes
   as the changelog owner. The new upper bound is not an allocation.
   A six-area review followed by a one-area check needs two owner starts
   and up to nine worker turns. The planner and manager have separate
   usable starts; check both before requesting a new plan or recheck.
   A spent task pool must not be refilled via an ordinary manager top-up.
3. For a manager update, publish only the owner-reviewed skills. Keep the
   original two approvals from `produs-review-skills.env` and add only the
   four new SOURCE approvals from `produs-engineering.env`. The second
   catalogue contains eight files, but is not a grant for task methods or
   duplicate approvals. See the [release pins](../engineering-methods.json).
   For the optional 26-method catalogue keep both of those registrations.
   The root-only raw `produs-source-26.env` uses review index 2 and the
   [product catalogue pins](../product-methods.json). Verify its source
   revision and catalogue digest before packaging. Approve precisely the
   20 SOURCE names not present in the six-method map, with actual owner,
   publisher, licence and evaluation provenance. Supply the base64 catalogue
   as `PRODUS_SOURCE_CATALOG` and only the additional verified SKILL.md
   bytes as `PRODUS_SOURCE_<PHASE>`. The entrypoint reuses the eight identical
   files from the engineering catalogue and derives the customer and tenant
   from the reviewed task binding. No host mount. Verify all 28 files,
   26 SOURCE options and zero new TASK approvals. This is registration
   only; do not infer activation or permission to start a review.
   On XL, back up both the API image setting and the shared Platform client
   pin before a change. Roll them forward or back together. Check the
   **running** digest of `loomai-stockholm-link@platform`,
   `loomai-worker-link` and `loomai-authoring-link` against the live image.
   Updating the shared environment does not refresh existing processes.
   Restart only stale Platform links, verify each SSH child and listener,
   then check authenticated provider preflight and Build with AI readiness.
   A running systemd unit or a successful liveness response is insufficient.
   Do not retarget the controller or change unrelated links.
   Compare the catalogue and file hashes, target tenant and customer, published
   worker map, task hash and action pins. Drain the previous release, require
   zero pending work, apply with an idempotency key and wait for APPLIED_VERIFIED
   and PASSED. Check the actual runtime and connector health and method digest.
   Pin the journey client to the new version, keeping the task hash unchanged
   unless that contract is also explicitly being released.
4. For a worker update, verify the image revision and CLI checksum. Export
   without starting the image. Use a root-owned per-revision root filesystem
   without setuid/setgid bits. The session directory must be empty, owned by
   the worker and mode 0700. Keep the internal Docker DNS configuration.
   Before enabling any work, test the actual CLI: permit a checkout read,
   deny a sibling read and a checkout write, keep network disabled for tools.
5. Stop the source and network units before replacing the holder. Switch
   the current root symlink and matching protected worker properties. Install
   the units and namespace helper at their declared paths. Start the holder,
   network unit and source unit in order. Recreate only the changed Compose
   services by digest, without dependencies. Confirm matching receiver and
   worker scope and recent heartbeats for **both** review types. Never use
   container uptime alone to attest readiness.
6. For full repositories the optional `produs.review.extended-repository-review`
   must match on the receiver and source worker. Standard uses 62 seconds and
   100,000 worker micros per phase. Extended uses 140 seconds and 300,000
   per phase, including overview. The policy fingerprint changes. Preserve
   the saved-findings fingerprint, reservation history and all other limits.
   A new profile without the matching approved binding must fail admission.
7. Use a real development owner and the approved public branch at an exact
   commit. Check GitHub, the connected revision and the displayed consent.
   Start exactly once. Use only reads afterward. Verify one overview plus
   one ordered receipt per selected topic, every selected method digest,
   matching thread and revision, source
   citations, completed coverage and final recommendation. Sign in again
   and reopen the result from recent reviews. Never report a paused, pending,
   recovered-by-hand or partial result as autonomous completion.
7. Check the meaning of the saved recommendation separately from delivery.
   Include a case where early turns find a problem and later turns have no
   finding or only an inventory. Compare the assessment and proposal with
   the underlying observations. Check that earlier material findings inform
   the proposed next step and that an inventory is not treated as a defect.
   Do not require particular words or a nonzero finding count. A receipt
   proves which method ran, not that it found everything.

The Brain publishes a complete method map, not an owner's choice of topics.
With the engineering map, an approval can contain any nonempty ordered subset
of six. Never infer consent from the catalogue. Check all seven turns for the
full review, the exact pinned revision and the same reservation ledger. With
the extended profile this requires one start and 2,100,000 worker micros held
up front, not a charge for measured usage. The manager's separate time limit
is 900 seconds or the earlier grant expiry. V049 permits provisioning this
amount; it does not replenish balances or override a custom binding lock.
Keep the two-method [original map](../journey-v1.json) for historical receipts.

If a release fails, stop new starts, confirm the prior serving release and
resolve outstanding jobs before reverting the affected images, profile and
client together. Keep old roots private. Do not restore a pre-run database
over later activity, reset usage, replay an ambiguous start or reuse an
expired approval. Check the TLS gateway and both worker heartbeats again.
