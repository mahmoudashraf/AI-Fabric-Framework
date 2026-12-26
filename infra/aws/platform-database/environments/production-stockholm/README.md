> Public example: the account, host and resource identifiers are placeholders, not a live deployment configuration. Do not apply these values.

# Stockholm production pilot

**20 December 2026: serving production Platform and Operations.**
Do not repeat bootstrap or transfer. See the [live handover record](../../../../platform-database/PRODUCTION.md).
This is the explicit New Frontiers free-plan exception, not an installation
default. Keep staging separate. The PostgreSQL instance and gateway consume
account credits while running, even with no workload. Recheck credits and
the account expiration date before relying on it. Loss of free-plan access
can affect both environments. Do not upgrade billing automatically.

## Inventory and repeat checks

The XL handover is complete. Keep `gateway.slot = "b"`, the XL public key
and client IPv4 192.0.2.23. There is no active replacement. Check
`gateway` **and** `replacement` in the current state before planning.
Never apply a pre-move variables file or rely on the default slot.

- New private PostgreSQL 18.6 instance `loomai-production-control`, one
  db.t4g.micro, 20 GiB encrypted gp3, single AZ, deletion protection, forced
  TLS. No public endpoint. One day of AWS automatic recovery, **no separate
  archive, manual snapshot or load test**. This is not 35-day production
  protection. The owner elected to defer those exercises before customers.
- Dedicated VPC 10.219.41.0/24, private subnets in two zones. Only the
  forwarding host at 10.219.41.11 can reach the DB port. The t4g.micro
  gateway permits TCP 2222 from the verified Platform host only. The
  [gateway procedure](../production-access/README.md) covers pinning,
  restricted forwarding and replacement. Use this root, not that root's
  Frankfurt provider, plan or state. The shared implementation lives in
  [modules/production-access](../../modules/production-access).
- Use the encrypted, versioned, public-blocked production state bucket
  `loomai-production-control-state-123456789012-eu-north-1`, key
  `platform-database/production-stockholm/terraform.tfstate`. Require S3
  locking and the backend and provider account restriction. The operator
  must use a short-lived session. Keep private variables, credentials,
  state and plans outside Git.
- The original provisioning had two reviewed plans: network and empty
  database first, then gateway. **Never omit gateway on a repeat plan.**
  Read the existing AMI, exact client address and public key from the
  approved installation inventory. The private key never leaves the
  production host. A change to the public key or image replaces the
  instance and invalidates the SSH pin. The fixed IP is managed separately;
  manually verify its live association on every review.
  For the initial installation, the reviewed image was
  `example-resource`. Reconfirm it using the live instance record.
  Reconfirm the egress against the gateway's single allowed client and
  use only the first two fields of the production host's
  `/etc/loomai/stockholm-control/link.pub` as the public key.

```sh
node infra/aws/platform-database/preflight.mjs production 123456789012 18.6 eu-north-1 single-az stockholm-free
dir=infra/aws/platform-database/environments/production-stockholm
terraform -chdir="$dir" init -lockfile=readonly \
  -backend-config=bucket=loomai-production-control-state-123456789012-eu-north-1 \
  -backend-config='allowed_account_ids=["123456789012"]'
terraform -chdir="$dir" plan -var-file="$REVIEWED_ABSOLUTE_PRIVATE_VARIABLES"
```

## Moving a client without sharing its private key

The following procedure describes the completed move from slot `a`
(10.219.41.10) to `b` (10.219.41.11). **Reverse the slots for the next
move.** Each uses its own restricted instance, source IPv4, host
key, client key, network rule and fixed public address. The database
remains private. Keeping both consumes additional credits; monitor the
approved overlap limit and remove the unused slot before leaving a move
on hold. Never rotate the single live instance just to test a new host.

1. Confirm live addresses, instance IDs, associations, source hosts and the
   existing AMI. Generate the new client key on its own host only. In the
   protected variables keep the existing `gateway` values and add a nested
   `replacement` object containing only `client_ipv4` and `public_key`.
   The initial state moves from index 0 to key `a` are metadata only.
2. Require exactly three creates (the alternate instance, address and
   firewall), one change (add one /32 on TCP 5432), zero replacements
   and zero deletes. Reject any database, route or working client change.
   Verify the boot key via authenticated AWS console output and check the
   new address against the associated instance. Never trust an observed
   network key alone.
3. On the new client use the per-service checks below. Verify denial across
   databases and no schema creation, not just a successful TLS handshake.
   No database migrations, password resets or bootstrap tasks are needed.
4. After verified cutover promote by setting `gateway.slot` to `b`, moving
   the replacement's two values into the main gateway object, retaining
   the AMI and omitting `replacement`. If **not** switching, instead keep
   `a` and the original values and omit `replacement`. In either case
   require exactly the inactive slot's three deletes and one ingress
   change. Verify the retained instance, association and login again.
   In the next move, reverse the letters. Do not reuse the retired pin.

## Pre-cutover evidence (19-20 December)

The production API and Operations containers had the same egress IP.
The server key was obtained independently from authenticated EC2 console
output. The host verified the RDS endpoint and regional CA with TLS 1.3.
Shell access and forwarding to the wrong port were denied. The bootstrap
[SQL](../../../../platform-database/tools/stockholm-roles.sql) is for the
first install **only**. Both empty service databases and their owners
exist. Real temporary service logins reached their own database over TLS,
had no schema creation or owner membership, and were refused access to the
other database. The temporary passwords were cleared. Service and migration
roles were NOLOGIN at that stage. Temporary operator links were stopped. Repeat
infrastructure plan: no changes.

The [per-service forwarder](../../../../platform-database/tools/stockholm-link.py)
was tested on the actual production host with disposable containers from
both source images. Their application entry points were replaced with sleep;
no credentials, application traffic or data were used. Both verified the
database hostname over TLS 1.3 after restarting the forwarder. An existing
certificate is reused only if its digest matches. The probes and transient
services were removed. This is **not** a test of a serving app restart.

For permanent setup review each service's exact application ID, hostname,
network, JDBC settings and image ID against the script. Run it from a
root-owned, non-writable installation under a supervised service with
restart on failure, once per client. Use `python3 -IBu stockholm-link.py
SERVICE IMAGE_ID RDS_HOST GATEWAY_IPV4`; never pass the optional disposable
probe ID. IMAGE_ID is the local immutable Docker image ID, not the tag or
registry manifest digest. The supervisor needs host Docker and namespace
access. Do not mount its credentials or the Docker socket in the apps.
Only the network namespace is shared with the forwarding process.
Prepare the reviewed CA, client key and host pin in the root-only directory
above. Require a verified SQL query from each app and check startup timing,
reconnect and worker isolation before switching. Re-review image IDs and
the CA digest at every release or certificate rotation.

The [systemd template](../../../../platform-database/tools/loomai-stockholm-link@.service)
uses only `platform` and `operations` instances. Install the script and
template as root. Each private `SERVICE.env` in the directory above must
contain only the reviewed IMAGE_ID, RDS_HOST and GATEWAY_IPV4, not a
password. No connection should be enabled until the release is approved.
Create the service's empty `SERVICE.active` file only at activation; enable
and start its instance before starting the corresponding app. For rollback
stop and disable the instance and remove its marker **after** stopping
the affected app. Removing the marker alone does not stop a running unit.

On 20 December, the original schema definitions were tested in two
rollback-only transactions on the actual private database under the
respective owner roles. All 166 Platform tables and four functions, and
14 Operations tables and one sequence were accepted. No records were sent.
Both public schemas were checked empty after rollback. This does not test
the upgraded schema or a live writer.

First-installation checks (historical; for actual scope and exceptions see the handover record):

1. Publish the reviewed Platform image pair, record immutable revisions,
   verify staging compatibility and obtain the short write pause. Keep
   rollback image IDs. Do not publish unrelated local history.
2. Verify permanent, supervised, service-only connectivity, certificate
   verification, startup after restart and worker denial. Keep database
   admin access off service containers. Issue independent service credentials.
3. Follow the [production data boundaries](../../../../platform-database/PRODUCTION.md).
   Wrap and verify legacy secrets on a fenced local copy; keep its key
   independently recoverable. Keep Thinker history and linked executions
   local. Transfer only approved Platform and Operations public tables;
   keep authoring runtime schema, Brains, conversations, vectors, Coolify
   and Desk on their current hosts. Never stop the shared PostgreSQL host.
4. Compare rows and sequences and verify schema, grants, release access,
   customer sign-in, Support, Build with AI and monitoring before enabling
   new writes. Disable migration logins. Retain the old databases fenced;
   after any new writes reconcile before rollback. Do not treat a live
   empty DB or the earlier isolated rehearsal as a completed migration.

## First transfer procedure (not for recurring use)

Only use these scripts on the reviewed source host, with the authorized
maintenance window and the pinned old and new releases. They deliberately
refuse a populated destination. Do not treat them as a refresh or failover
command. Neither script stops or starts any application.

1. Keep the original database settings on the production host in a
   root-only file, checked against the running services. Record rollback
   revisions and the IDs of unrelated containers. Check both new release
   digests, the image revision labels, the extracted backend JAR digest,
   available memory and the active customer/worker release. Run the
   [isolated rehearsal](../../../../platform-database/PRODUCTION.md)
   with that JAR before stopping anything.
2. The private working directory is `/run/loomai-stockholm-transfer`
   (root, 0700, tmpfs, no swap). The reviewed files retain their paths
   relative to the repo. Use `installation.key` (base64 of 32 random
   bytes), plus `ROLE.pass` in libpq password file format, all 0600.
   Verify the separate recovery key and passwords without displaying
   them. Use separate service and expiring migration logins. The RDS
   administrator stays off-host. The operator's temporary forward listens
   only at 127.0.0.1:17532; keep verified RDS TLS inside the tunnel.
   Check expiry before the window. Close the forward immediately after
   both migration logins have been revoked and verified.
3. From this private directory, first run the checks shown below. Do
   not enter maintenance on failure. Confirm all other deployment work
   finished. Stop only Console, Platform API and Operations via Coolify.
   Do not stop or modify the shared Postgres container. Verify the old
   writers have drained and the separately running authoring runtime
   has no privileges on the affected tables.

   ```sh
   tools=infra/platform-database/tools
   bash "$tools/stockholm-restore.sh" operations check
   bash "$tools/stockholm-restore.sh" platform check
   ```

4. After the stop, the [frozen copy](../../../../platform-database/tools/stockholm-frozen-copy.sh)
   independently checks the writer state and the reviewed ProdUS release.
   It runs the lab again using the durable installation key, compares
   source contents and the event sequence, and emits only the approved
   control transfer into `ready/`. Do not bypass a rejected release,
   schema or ownership check.

   ```sh
   bash "$tools/stockholm-frozen-copy.sh" candidate.jar "$REVIEWED_JAR_SHA256" infra/platform-database/catalog/inventory.sql
   bash "$tools/stockholm-restore.sh" operations restore
   bash "$tools/stockholm-restore.sh" platform restore
   ```

5. The [restore](../../../../platform-database/tools/stockholm-restore.sh)
   runs a separate transaction per service, then checks the contents using
   the actual service role. If only one succeeds, never start a mixed pair.
   Revoke migration login and clear its passwords. Repeat both checks with
   `verify` instead of `restore` while still fenced. Retain only the two
   service logins. Use the permanent private link units and approved
   settings for both apps. Disable startup migrations; use the installation
   key for Platform only. Start Operations, Platform, then Console. Check
   the client identities in PostgreSQL, readiness, public denial, authorized
   Brain inventory, worker status and unchanged original DB and vector
   containers. Remove temporary material after verification. Never log
   raw export data, failed SQL records, secrets or an environment dump.
6. Before target writes, a failed cutover can restore only the old settings
   and image revisions, leaving failed target copies isolated for review.
   Once any new writes occur, including background jobs, stop and reconcile
   them before any reversal. Keep the original databases for recovery.
