# Hosted staging: move the control databases, not the Brains

For the separate **live production installation**, use [the production release
runbook](PRODUCTION.md). Do not point the staging tools at production.

Stockholm RDS has been the staging database of record since 19 December
2026. The one.com operating procedure below is distinct from the generic
offline transfer tool. Do not repeat initialization on this installation.
[Infrastructure](../aws/platform-database/README.md) is a separate step.
The supported scope is staging's Platform public schema and Operations public
schema in separate databases. No production, Brain, worker, Desk or Coolify
database is a permissible input. Never copy an entire volume or database cluster.

**Stop for any empty-only pilot.** Do not create roles, supply passwords
or run a transfer against it. While AWS preflight identifies `emptyPilot`, use
only password-free TLS checks. `bash tools/check-staging-tls.sh <RDS DNS name>`
on the approved staging host uses OpenSSL 3, curl and Perl Time::HiRes.
Require reviewed retention, a separately verified backup and restore, and
approval for the move before following the live copy procedure below.

## One.com live procedure

Use only the protected staging directory `/etc/loomai/staging-candidate`.
The installed tools are in `control-1083/tools`. All node commands below
run from `infra/platform-database` on the operator machine, not on the server.
Use only the pinned one.com host and the Stockholm staging profile.

1. Establish the AWS preflight, one.com-only firewall, TLS, alert and
   independent restore proofs first. Apply the reviewed archived staging
   settings. Only on a fresh, empty target, `node tools/staging-operator.mjs setup`
   verifies the target and creates separate owners, migrators and service
   logins; `archive-key` provisions the dedicated uploader once. No secret
   is an argument, shell variable in an operator command or Terraform output.
   The two service credentials are sealed on one.com, not obtained from the
   empty application secret containers. Never copy master access to workloads.
2. Rehearse `python3 -IB control-1083/tools/staging-upload.py verify-uploader`
   before activation. Download and independently verify the returned exact
   version as described below. Keep a full local rollback checkpoint as well.
3. Stop `loomai-staging-allowance.timer`, wait for the service to be idle,
   stop `loomai-staging-pair.service` (includes customer ingress) and the
   Operations application. Leave the two source databases running. Verify
   no active releases, clients or jobs. The two reviewed, historical deletion
   records remain inert; never retry them as part of database migration.
4. Run `python3 -IB control-1083/tools/staging-rds.py transfer operations`
   then `transfer platform`. Require scratch restore, protected upload,
   exact S3 version verification and source/target comparisons for both.
   The local Platform history exception is restricted to the eight named
   tables. The destination must be empty. On failure inspect before retry;
   do not clear a partial target. Use `node tools/staging-operator.mjs disable-migration`.
5. Run `python3 -IB control-1083/tools/staging-rds.py activate`. This checks
   both receipts and disabled migrators, stops just the two old databases,
   disables their restart and creates `control-rds.active`. Run `start-reader`
   once for a pinned database client without permanent credentials, database
   storage or listener. Read checks use short-lived read-only transactions.
   The API uses a separate, supervised internal route with end-to-end TLS.
6. Start `loomai-staging-pair.service` and `bash monitor.sh up`. Check ingress,
   signed-in workspace, both Brain bindings, authentication denials,
   `python3 -IB stage-allowance.py --check` and `bash monitor.sh verify`.
   Restore the allowance timer. Never run the original Compose stack directly.
   On an abrupt interruption, inspect stale `control-rds.link`, network
   membership and the corresponding bridge ID before manual recovery.
   Never remove the active marker or start the old databases as a fallback.
7. Install `loomai-staging-archive.{service,timer}` from the tools directory
   in `/etc/systemd/system`, reload systemd, enable and start the timer, and
   start the service manually once. Confirm `Result=success`, two receipts
   in the service journal, and next run 00:35 UTC. The job validates each
   snapshot by restoring it in isolation before encrypting and uploading.
   It cannot read its own uploads. Independently retrieve and verify both
   exact versions using the operator command below. A failed or missing job
   needs immediate investigation; the RDS alarms do not monitor this timer.
8. Run `node tools/staging-vault.mjs recovery-root` to wrap the staging
   installation key to the operator's public key. Verify the encrypted copy
   by opening a synthetic test value. Keep the resulting private
   `<private-operator-path>` file separate from
   S3 and protect the operator's decryption key independently. Repeat on
   rotation. Do not confuse this with recovery of the Brain databases.

**Recovery after writes:** pause all writers and timers. Preserve the current
AWS state. Restore into a separate approved database, reconcile any changes
since the snapshot and recheck service ownership, encryption, permissions,
sequence state and signed releases before routing traffic. There is no
automatic return to the stale local databases. No demo, trial or runtime
volumes should be included.

## Independent restore drill

Deploy the reviewed `catalog` and `tools` files under the root-only
`/etc/loomai/staging-candidate/control-1083` on one.com. Never copy
credentials or backups into this repository or the Docker build context.
For these checks the remote host needs the pinned images already installed,
GPG, its local rollback key and the verified **public** recovery recipient
in `control-1083/recovery-public`. The operator needs the separate private
keyring in `<private-operator-path>`, pinned SSH identity and
the short-lived Stockholm AWS session. Keep an independent, protected
recovery copy of the operator key. Do not replace it to handle a failure.

- **Before switching only**, run `python3 -IB tools/staging-recovery.py local-restore-drill` as the
  staging operator on the server. This retains **full local-only** rollback
  copies under `/var/lib/loomai-stage-recovery`. Never upload these files.
- From the operator machine run `node tools/staging-vault.mjs local SERVICE`
  for a control-only rehearsal or `node tools/staging-vault.mjs archive SERVICE`
  to store a new protected version and restore its downloaded bytes. Use
  `operations` and `platform` separately, not concurrently. The encryption
  key for each dump is randomly generated and wrapped to the operator key.
  Only ciphertext leaves one.com. The archive mode verifies bucket controls,
  checksum, version and seven-day retention. This is not a scheduled job.
- To independently repeat the drill use `node tools/staging-vault.mjs verify SERVICE OBJECT_KEY VERSION_ID CHECKSUM`
  using the protected operator receipts under `<private-operator-path>`.
  No new capture or upload is performed. Use a trusted receipt, not an
  unverified object from a bucket listing. Restore only into the disposable
  networkless cluster, never onto the writer.
- **Before switching only**, on one.com run `python3 -IB tools/staging-route.py rehearse <RDS DNS name>`
  to check the two allowed client slots and a refused client. This requires
  the dedicated, unused `172.29.172.0/28` range, no host ports, and no database
  credentials. The short-lived forwarder is not a persistent service route.

The independent backup rehearsal deliberately excludes legacy Thinker and
Resolver history. A full-schema transfer now refuses populated history
instead of silently copying it. Do not delete source rows to pass that check.
Neither online backup is a frozen cutover snapshot. See [qualification](QUALIFICATION.md).

## Console recovery

There are two different operations. Do not use an isolated proof as authority
to replace a serving deployment. For a customer installation with external
PostgreSQL, first [reattach the control database](../self-hosted/EXTERNAL_POSTGRES.md).
The database is not a backup of the installation key, Coolify, local uploads
or Brain data.

**Managed replacement** (Java API and Console, disabled until reviewed).
An operator must first isolate the former writer, check that it cannot
restart, retain the old receipts, and verify an unused Coolify image target,
available capacity and independent access to the Platform encryption key,
registry and approved model credentials. Configure one placement on the
staging API as `platform.recovery.staging-placement=<deploymentId>:<verifiedReleaseId>:<newTargetProfileId>`.
Leave it empty on production. This setting attests to the external fencing
review; the action cannot detect a lost machine coming back by itself.

1. As a Platform administrator with administration and operation rights for
   this Brain, open **Smart Brains > Overview > This environment > Rebuild
   Smart Brain** on the source staging target. Check the destination, version
   and list of original documents. Reviews last five minutes. Reopen after
   a server restart or change to the reviewed configuration.
2. Confirm to restore the same published version and image through normal
   Apply. The usual quota, offer, secret authority and deployment permissions
   still apply. No source handles are removed, and a target with another
   release is refused. The read-only folder binding is recreated through
   the storage service; do not export its secrets. If Apply refuses after
   binding, reconcile the retained reader before retrying. Reuse only an
   exact match. Third-party credentials requiring new consent must be
   authorised separately.
3. Keep the overview open through indexing. A reload does not create another
   release: return to the source and confirm **Resume rebuild**. The API
   reconciles against its audited release receipt and the normal document
   operation keys. A failed release, changed selection, unversioned original,
   direct removal, custom preparation or unknown binding needs review.
   Use Knowledge to re-approve missing originals. Never use every upload as
   a substitute. Only active, recorded Console upload selections are eligible;
   direct runtime registrations and live business feeds are not reconstructed.
4. Verify a cited answer, denial across tenants, authorised actions, app
   assignments, Desk and callback trust before a separately approved traffic
   change. Clear the placement after completion. No automatic promotion,
   DNS change, old-volume deletion or replay of past actions.

**Private operator test** (verified on one.com). This recovery entry uses
the same dialog without requiring the serving web API. It operates only on
the pinned Support release below; it cannot create a permanent replacement.
Install `tools/rebuild-console.py` alongside the three reviewed files in
step 3 below. The workstation needs the repository UI dependencies, Playwright
Chromium, pinned administrator SSH, and the independent encrypted key backup.
From the repository root run
`node Platfrom/ui/scripts/stagingRecovery.mjs --review` for a read-only
preview or `--interactive` to open the local, authenticated operator window.
Only confirm a new paid run with explicit approval. `--verify` performs
the confirmation through Playwright. `--status` reads the latest receipt.
The 15-minute loopback UI passes only a fixed request over pinned SSH.
After confirmation a single staging service continues if the browser exits.
Inspect the protected `.rebuild-console/latest` and the named systemd unit
`loomai-support-rebuild` before retrying any interrupted or unknown result.
The host keeps the existing cumulative usage ledger and a fixed additional
USD 0.10 ceiling from the 19 December baseline of USD 0.0113802.

### Same-controller recovery and a failed first attempt

1. Inventory the whole Coolify team, not just the new environment. A different
   environment UUID is not a resource namespace. On the **new** target set unique
   `applicationNamePrefix`, `connectorApplicationNamePrefix`,
   `runtimeDatabaseNamePrefix` and, when applicable,
   `vectorizationRunnerApplicationNamePrefix`. Check for explicit name overrides,
   private DNS collisions and old ownership receipts. Verify the worker can
   retrieve signed startup files, reach the connector and be reached by the
   verifier. Do not adopt or rename the old resources.
2. If provisioning failed before anything was created, reconcile the provider,
   pending jobs, grants, resource handles and durable ownership records. A
   reservation is not proof of model use. Never fund a second allocation to
   get past a retry. A release's `appliedAt` is set on enqueue, not proof that
   provisioning succeeded. Retain the failed audit event.
3. Only for an independently confirmed empty, document-free destination:
   correct and re-review the target after the failure. Set
   `platform.recovery.unplaced-release=<failedReleaseId>` alongside the
   original placement. The prior audited request must match the Brain, source,
   version, artifact and target; provisioning must have failed with verification
   skipped. Any handle or create intent blocks a new attempt. The operator
   must open a **new review**; the old confirmation is invalid. One new release
   is allowed, not an automatic retry loop. Retain both settings for resume;
   clear both when retiring the recovery approval. Reconcile any other failure
   separately instead of editing the release history.

## Staging Support cold rebuild

This is a private drill, **not** an Apply, promotion or traffic switch.
It replaces the Brain's local state with empty stores on the surviving
staging installation. It does not bootstrap a replacement control server.

1. From the operator machine run `node infra/platform-database/tools/staging-vault.mjs check-root`.
   This compares the separately saved recovery copy with a fresh encrypted
   challenge from the active installation, without changing either. If the
   original host is already gone, use the protected offline copy and operator
   key in the replacement installation's secure recovery process. RDS cannot
   decrypt its own secrets. Keep the RDS access details, service credentials,
   image registry access and recovery material outside the lost host.
2. Review the exact published version, applied release, target, image digest
   and approved S3 revisions. The reviewed file list for this one release
   is [support-recovery.json](catalog/support-recovery.json). Its digest is
   over the sorted filename and object SHA-256 pairs, matching the original
   Support review. A second digest pins sorted filename, key, version, ETag,
   content SHA-256 and length for the selected records. The categories come from the reviewed Support library;
   each revision names a matching source file in Git. Neither the current
   documents at HEAD nor a previous search index are recovery inputs.
   A changed set requires a new review, not a changed hash alone.
3. Install the reviewed `tools/staging-rebuild.py`, `tools/recovery-meter.py`
   and catalog alongside the existing protected staging tools. Require the
   pinned worker SSH identity, the runtime and database images, the reviewed
   Support reader and the staging-only provider connection. The controller
   must have over 960 MiB free and the guest over 1,350 MiB. Do not pause
   other workloads to force a pass. Keep the original serving route unchanged.
4. In the protected staging directory on one.com use
   `python3 -IBu control-1083/tools/staging-rebuild.py answer` only with a
   fresh approval for paid checks. Other stop points are `boot`, `preview`
   and `index`. Each invocation starts clean. The cumulative meter reserves
   before forwarding and retains uncertain charges across attempts. It is
   pinned to the 19 December drill, the two reviewed text models and USD 0.50
   total, further limited by the Console ceiling above. Do not reset it or reuse the approval for another exercise.
5. Require empty PostgreSQL and Weaviate, matching RDS artifacts, S3
   authorization, source revisions, 13 previews, 13 active sources, one
   tenant, 18 newly generated vectors, owner and release labels, retrieval
   proof, a correctly cited chat answer and cross-user history denial.
   The temporary network has no public port. The S3 endpoint is the fixed
   private tunnel to regional AWS with end-to-end TLS and native signed
   requests. Only the disposable collection can be initialized by this
   writer. No connector, Desk callback or live Brain write is enabled.
6. Confirm removal of the printed random drill ID on both hosts, its
   temporary database, worker memory directory and private network. On
   interruption, review these exact resources manually. Never run a broad
   Docker prune or delete the provider meter. Recheck the existing apps.

## Before the window

From this directory, `node tools/inspect-staging.mjs` with existing SSH
options (`-i`, `-F`, `-o UserKnownHostsFile=...` as applicable) checks the pinned
staging host and exact database images using local PostgreSQL clients inside
the containers. It runs read-only transactions, not a dump or a cutover.
Re-run after quiescing all writers; live fingerprints can change at any time.

Build the transfer image with `docker build -t loomai-control-transfer .`.
For a synthetic transfer inside the container, use:

```sh
docker run --rm --network none --read-only --tmpfs /tmp:rw,size=256m,mode=1777 \
  --cap-drop ALL --security-opt no-new-privileges \
  --mount "type=bind,src=$PWD/test,dst=/control/test,readonly" \
  --entrypoint node loomai-control-transfer --test test/transfer.test.mjs
```

- Review `catalog/staging.json` against the live read-only metadata in
  `catalog/inventory.sql`. Review bodies of trigger functions, service ownership,
  structured values, data location and encryption separately. A list of table
  names cannot establish that every row is appropriate to transfer. Do not
  auto-update the catalog on mismatch. Review and reconcile all pending writes.
- Verify recovery of service signing, encryption and authorization keys in a
  separate secure domain. Rehearse a restore with no outbound effects. Verify
  source and target collation, server versions, available storage, compatibility
  of migration history and grants. Do not ship source files to a laptop.
- From a trusted host on the allowlisted staging route use PostgreSQL 18 client
  tools and the official regional CA bundle. Set PGSSLMODE=verify-full, PGHOST
  to the exact approved endpoint, PGSSLROOTCERT, PGUSER=loomai_dba, PGDATABASE=postgres
  and a protected PGPASSFILE. Verify AWS account, instance ID, network rules and
  identity before running `psql -X -f tools/staging-roles.sql` **once** on a new
  empty staging instance. If interrupted, inspect partial provisioning rather
  than recreating roles or dropping anything.
- Use `\password` in a secure psql session and independent, strong credentials
  for `platform_migrate`, `operations_migrate`, `staging_service` and
  `operations_service`. Populate only the matching application secrets. Never
  grant ownership to either service account. Do not use the RDS admin for
  the transfer. Check denial between services using each actual login.
- On the staging host use a protected PostgreSQL Unix socket for each local
  source. For Docker, use the running container's verified private socket
  directory, not a published TCP port. Verify its container, volume and
  ownership independently. Use fresh encrypted scratch storage per rehearsal.

## Descriptor

One file per service, absolute path, mode 0600 in a 0700 directory. No inline
passwords. Example only, with gates deliberately closed:

```json
{
  "environment": "staging",
  "service": "platform",
  "source": {
    "database": "loomai_staging",
    "role": "staging_owner",
    "socket": "/run/approved-source",
    "passFile": "/run/controlled/source.pgpass"
  },
  "target": {
    "host": "db.example.invalid",
    "database": "loomai_staging",
    "role": "platform_migrate",
    "passFile": "/run/controlled/platform.pgpass",
    "ca": "/run/controlled/eu-north-1-bundle.pem"
  },
  "privateScratch": "/run/controlled/export",
  "sourceFenced": false,
  "dataClassificationApproved": false,
  "reviewedSignature": ""
}
```

For Operations use `operations` for service, database and local role,
`operations_migrate` at the destination and separate paths. Do not use
`lab` in hosted descriptors. The local test uses disposable Unix sockets only.

## Offline rehearsal and cutover

1. Rehearse on separate, fenced copies first. Drain scheduled jobs, API
   writes, callbacks, deployment commands and monitoring writes. Maintain
   an external fence through verification and repointing. A session check
   cannot prevent a disconnected service from reopening a writer.
2. Run `node tools/transfer.mjs inspect /absolute/path.json`. Capture the
   count and signature, never the data. Confirm the independently reviewed
   scope and freeze, record the signature in the protected descriptor and
   set both approval fields true. Use fresh output paths. The digest is
   for drift detection only, not a signature of origin or a backup.
3. Run `node tools/transfer.mjs copy-frozen /absolute/path.json`. This
   requires an empty target and restores in one transaction as the non-login
   owner. It grants service access, checks ownership and verifies all table
   digests. Treat dump and list files as sensitive. Never send them to Git.
4. Run `node tools/transfer.mjs verify /absolute/path.json` separately for
   both services before opening either one. Disable migration logins after
   verification. Encrypt and retain rollback backups apart from the keys.
5. Do not switch just by changing JDBC URLs. Hosted boot, identity, allowance,
   backup and support checks must all validate the same new endpoint. Verify
   certificates, access denial from a Brain, monitoring ingestion, owner login,
   draft vs applied version, callback routing, and restore with the same
   credentials before enabling writes. Keep the old source offline and intact.
6. With zero target writes, stop the candidate and restore old application
   wiring if necessary. Once the new database accepts writes, **do not**
   point back at the stale local database. Fence first, reconcile changes
   and perform a reviewed forward recovery or verified reverse transfer.
