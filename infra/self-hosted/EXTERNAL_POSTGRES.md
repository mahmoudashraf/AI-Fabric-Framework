# Self-installation with external PostgreSQL

For Amazon RDS use the instance DNS name (not an IP), a trusted CA bundle,
and the dedicated database and roles below. Limit database connectivity to
the installer and Platform host. Keep the recovery state, credentials and
original documents recoverable independently. An RDS snapshot alone does
not recover these. A successful attach reconnects the **control plane**;
it does not restart Brains or reconstruct vector indexes. Check the
[recovery runbook](../platform-database/README.md#console-recovery) before
allocating replacement resources. The managed staging action is not a
general self-hosted recovery switch.

This is the v2 installer contract. Use only with a signed release that explicitly
includes it. Do not use the v2 example with an earlier launcher or edit a live
v1 configuration to change its database.

## New installation

1. Use [the server example](install.server.example.json) for a new installation.
   For a fully local server use `"platformDatabase":{"mode":"local-postgres"}`
   instead of the whole external block. V1 installations and labs stay local.
   The choice only affects Platform. Coolify's PostgreSQL and Redis stay on the
   host, as do Brain databases, indexes and local uploads.
2. Supply a dedicated, empty UTF-8 PostgreSQL database with the public schema,
   a trusted TLS certificate and a DNS name reachable by the API and installer
   containers. Network policy must exclude other applications and Brains.
   The preflight accepts PostgreSQL 16-18. Confirm the exact version and CA
   with your administrator. No AWS account is needed on the server.
3. Ask the database administrator for two dedicated login roles, both without
   superuser, role creation, database creation, replication or RLS bypass.
   The migration account must be able to create the installation schema and
   create objects in public. The app account needs CONNECT and USAGE on public,
   not CREATE. No role inheritance from a privileged account. For example,
   with the two roles already created and connected to the new empty database:

```sql
REVOKE CONNECT, TEMPORARY ON DATABASE loomai_platform FROM PUBLIC;
GRANT CONNECT ON DATABASE loomai_platform TO loomai_migrator, loomai_platform_app;
GRANT CREATE ON DATABASE loomai_platform TO loomai_migrator;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO loomai_migrator;
GRANT USAGE ON SCHEMA public TO loomai_platform_app;
```

4. Place `platform.password`, `migration.password` (single lines, mode 0600)
   and `ca.pem` in a dedicated directory such as `/etc/loomai/database`
   (root only, mode 0700). Do not use the database master account. Set
   `export LOOMAI_DB_FILES=/etc/loomai/database` for the installation command.
   The launcher mounts this folder at `/run/loomai-private` only in the
   temporary installer. The API receives the app credential as a read-only
   file and the public CA bundle. Do not put passwords in JSON or command lines.
5. Follow the [standard release instructions](RELEASES.md). The installer
   checks the endpoint and role, claims only an empty database, runs the
   release's migrations without starting HTTP, grants app access, then starts
   the API. Check `loomai verify` and the owner login before handover. Disable
   the migration login and remove its file from the host after success; keep
   schema ownership. The same-schema release updater does not require DDL.

The database is bound to the installation ID and encryption key. A different
installation must not initialize or attach to it. If setup fails keep the
original private state and database, diagnose the failure and resume with the
same inputs. Never delete the binding or run a fresh bootstrap against the
old database. Normal startup does not switch to local storage on a network
failure. Restore the CA or connectivity instead.

## Recovery and rotation

Protect the full installation state and controller data independently from
the database. Use `loomai backup` and `loomai test-restore --checkpoint UUID`.
The database checkpoint contains Platform and Coolify dumps (not safe to
upload together as an RDS backup). The external Platform dump is rehearsed
in an isolated local PostgreSQL container with no network. Installation
files live separately in `recovery-state/UUID`. Preserve file owners, modes,
private directories, signed release inventory and keys. These files are not
an automatic backup of worker volumes. Encrypt each copy before transport.

For an external instance restored at a new endpoint, CA or password rotation:

1. Fence the previous API, stop its jobs and block automatic restart. Recover
   the complete private state at the original host path. Restore or separately
   reconcile Coolify and the worker. Do not run a fresh installation. Verify
   the signed release, availability of the pinned PostgreSQL client, DNS and
   the database restore, including `loomai_installer.identity`, Flyway history,
   app privileges and both original local identities.
2. Prepare a protected file `/etc/loomai/attach.json` with `installationId`
   from the saved identity, `sourceFenced: true` only after fencing, and the
   `platformDatabase` block from the example. Set its operation to
   `attach-existing`, omit `migrationRole` and `migrationPasswordFile`, and use
   the new endpoint and files but the same logical database and app role.
3. With the original state, release and launcher settings, run
   `loomai attach --config /etc/loomai/attach.json`. Attach is offline: the
   old API must be stopped. It verifies installation identity, initialized
   owner, app role and schema and refuses competing app sessions. It does
   not change data, bootstrap accounts or recreate missing workers.
4. Run `loomai check`, `loomai start`, then verify the accounts, current
   release, latest unpublished edits, trusted secrets and correct worker.
   For rotated owner passwords verify with the current login, not the initial
   password file. If attach is interrupted, restore the pre-attach state while
   stopped; do not fall back to a stale database after new writes.

For lost Brains reconcile pending actions and budget ledgers separately.
Never assume that an unused-looking new ledger means a new allowance.
