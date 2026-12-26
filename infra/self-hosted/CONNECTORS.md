# Install a customer-side connector

Use a verified distribution that includes `loomai` and `connector.py`. Keep both files together. Do not download an installer from an unverified bundle. Select the topology **before the first deployment**.

| Selection | What runs | When to use it |
|---|---|---|
| Embedded (new installations) | Runtime and connector in one process, plus PostgreSQL | A new Brain with one trust boundary; both roles restart together |
| Separate | Runtime and connector in two containers, plus PostgreSQL | Legacy installations and independent connector resource limits |
| Separate on another host | Runtime and its database on host A; connector and its own PostgreSQL on host B | Business APIs and their credentials stay on the customer's network |

Actions, authentication, confirmation and synchronization use the same connector engine. Choose only one topology per target. Never start both the original Compose file and the split packages. PostgreSQL on the connector host stores connector state and receipts, **not** Platform configuration, chat history or vector indexes. Desk remains a separate hosted service.

## Embedded on a self-installed Platform

1. With this installer, a **new** installation defaults to `"allowEmbeddedConnector": true`. This authorizes both local Coolify destinations and seeds new Brain drafts with embedded placement. Set it to `false` to install with standalone connectors only. Re-running setup retains the installation's previous choice, including older installations with no setting. An operator denial is never overridden.
2. Use the signed release that contains the matching engine in both roles (framework 0.8.75 and capability `embedded-connector-v1`). Both roles need positive CPU and memory limits and matching CPU sets. Do not reuse an old runtime tag. The standard installer does not promote an image into production for you.
3. On a new Brain, choose **Connector placement → Embedded in this Brain**, keep invocation authentication enabled, and publish to a new approved destination with the compatible image. Keep the connector profile (hosted or passive) appropriate for the app. A customer-hosted Compose export of this placement starts one runtime and one database. No independent connector listener should be reachable from another container.
4. Verify a permitted read, a denied request and any configured signed callback. Do not expose port 8082. An unhealthy embedded connector is a Brain failure; there is no automatic remote fallback.

## Clean replacement of an existing Brain

An ordinary upgrade or a rebuild from the same published version retains
its placement. An older version without a placement still means separate.
For a configuration-only replacement where runtime data is disposable:

1. Keep the original version for rollback. Compare the current draft with
   that version before publishing, so you do not publish unrelated edits.
2. Set **Connector placement** to **Embedded in this Brain** and publish a
   new version. Choose a fresh, authorized destination and compatible image.
   Do not reuse a destination already bound to a separate connector.
3. Reconnect the approved credentials and permissions on the new destination.
   Recreate indexes from approved documents as needed. Do not copy old
   conversations, queued work or connector receipts. Stop the original writer
   before enabling any replacement sync, write or callback. Never replay pending actions.
4. Verify authenticated reads, rejected requests and callback delivery before
   directing traffic to the replacement. For rollback, stop the new writer
   before returning traffic to the original. If history or deduplication
   records matter, arrange a data migration instead of this procedure.

## Split a new customer-hosted Brain

This option is for a customer operating **both sides**. The runtime can be on a different server. It is not a new cloud-to-LAN tunnel, a public connector URL accepted by LoomAI, or an automatic change to a managed Coolify Brain. Neither host needs the Platform, Coolify, a Docker socket mount in the application, or Desk. The connector starts only its application role and PostgreSQL from the pinned images.

**Prerequisites**: Linux AMD64, Python 3.10+, Docker Engine with Compose v2 and the default local context, one trusted administrator per host and sufficient disk for data and retained images. Use a private network between hosts. Configure DNS and TLS first:

- Host A: the registered runtime HTTPS origin points to the runtime's loopback port 8097. The connector needs the approved runtime callback routes in the reverse direction when used.
- Host B: a dedicated private HTTPS origin forwards to loopback port 8082. Limit it to host A. Allow the runtime's authenticated Actions, admin and authz calls; keep admin private. Expose only separately approved signed callback paths to their providers. Keep both database ports private.
- Use certificates trusted by the client containers, including the Java trust stores. Do not disable verification or forward secret headers to other origins. The hosted proxy profile requires the target's trusted backend proxy key; choose passive **before publication** if proxying is unnecessary. The connector host must be trusted for the capabilities you enable.

### On the trusted operator machine

1. Set **Connector placement → Separate container or on-premises host**, enable connector API-key authentication and publish. Register the runtime HTTPS origin in the Brain's customer-hosted installation flow. Download the Compose bundle and target credentials from the same installation. Verify your release and download provenance independently. Internal hashes detect file changes, not malicious substitution of an entire package.
2. Extract into a new private folder, put `runtime-credentials.env` beside `bundle.json` and confirm `split-host.json` is present. Never send the full download to host B. A legacy export, embedded placement or anonymous route is not eligible.
3. Run using absolute paths. The last directory must not exist.

```sh
chmod 700 /private/export
chmod 600 /private/export/runtime-credentials.env
sh ./loomai connector prepare /private/export https://connector.internal.example /private/release-1
```

Transfer only `release-1/connector` to B and only `release-1/runtime` to A using a protected channel. Preserve permissions and verify hashes through a trusted channel. Give each administrator the verified launcher files. Fill each host's own `local.env`; do not copy the other host's environment. The connector does not receive the model key or runtime assertion signing keys. Generated target keys are in `authority.env`. Keep these files owner-only. The runtime retains its own document mounts and any separately configured authorization service.

### On host B, then host A

Create private parent directories first. Keep state outside version directories. Use a different state path for each target. Database passwords are created once and reused. Set `LOOMAI_OFFLINE=true` to require preloaded images by repository digest, not just tag.

```sh
# Host B
sh ./loomai connector install /private/release-1/connector /private/state-connector
sh ./loomai connector check /private/state-connector

# Host A, after the connector proxy is ready
sh ./loomai brain install /private/release-1/runtime /private/state-runtime
sh ./loomai brain check /private/state-runtime
```

Host B checks both local services and image identity. Host A additionally checks private HTTPS from inside the runtime container, denial of an incorrect admin key, acceptance of the paired admin key and enabled invocation authentication. An install failure can leave private containers running for diagnosis. Fix the cause and retry the **same** install with the original state. Do not switch traffic yet. Run the runtime identity check in `PRIVATE_API.md` and Console's **Test connection**. Prove a synthetic read and a denied request, verify a signed reverse callback if used, and check local document access. Do not test by replaying a write.

### Upgrade and rollback

Back up **both** PostgreSQL databases, data volumes, documents, the state directories, protected inputs and original release folders. Test restoring them. The commands retain named volumes; they cannot undo an incompatible schema migration, an external write or a revoked credential. Upgrade only a reviewed compatible release for the **same** customer, Brain, destination, origins and database image. If Console issues a new destination, treat it as a fresh installation. Keep both sets of keys valid during the change. Stop traffic and scheduled writers before changing either side.

```sh
# Host B
sh ./loomai connector upgrade /private/release-2/connector /private/state-connector
# Host A
sh ./loomai brain upgrade /private/release-2/runtime /private/state-runtime
```

Re-run checks before accepting traffic. An unsuccessful upgrade does not promote the candidate in the state file. Reapply `install` with the current recorded folder to recover that host. To reverse a **completed** upgrade, run `sh ./loomai connector rollback /private/state-connector` on B followed by `sh ./loomai brain rollback /private/state-runtime` on A. Rollback checks the previous package and reuses the same database credentials and volumes. A retained release directory is required. Use `stop` in place of `check` to park either host without deleting data. Never use `down -v` for maintenance.
