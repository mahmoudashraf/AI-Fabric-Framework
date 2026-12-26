# LoomAI Self-Hosted: published Docker releases

For an external installation team, use the [customer installation guide](../../Final_Documentation/External_User_Guides/LOOMAI_SELF_HOSTED_INSTALLATION_GUIDE.md)
and [server configuration template](install.server.example.json). Deliver the
approved signed release and registry access separately.

For [connector placement and split-host installation](CONNECTORS.md),
deliver the verified `connector.py` alongside `loomai`. The next distribution
requires framework 0.8.75 and identical connector engine bytes in both JARs.
Existing signed releases keep their original pinned maintenance engine; do
not change old descriptors or use a different installer for a rollback.

### Managed workflow upgrades

The checked-in 0.8.75 distribution predates managed teams. The 010.86
application release does not re-sign that distribution. Never edit the
version or digest in an issued manifest to make it appear compatible.

1. Use a tested signed set of matching Console, API, runtime and connector
   images. Verify the runtime declares `managed-workflow-team-v1`, that the
   release compiler supports the same team version and that the same
   connector engine is present in both modes. For 0.8.79, include the
   interrupted-review projection in the runtime, not only the framework JAR.
2. Export the old signed definition and image pins, check the protected
   startup files and back up the Brain database, including the spend ledger.
   Stop new work, reconcile pending receipts and drain active goals. Do not
   mix histories, approval keys or ledgers across environments.
3. For a managed assistant, publish through the Platform with explicit
   roles, profile references and action grants. Keep action schemas in the
   deployed registry. The team may narrow access, never add it. Retain
   existing template bindings and source, confirmation and budget policies.
   Apply the exact approved artifact. Check verification, owner, target,
   workflow hash, conversation scope, ledger and authenticated readiness.
4. Test both modes on an unpublished draft: one write and manager review,
   follow-up reuse, topic change, read-only preview, revoked access and
   unchanged unrelated configuration. Review the actual saved fields. A
   receipt can survive an incomplete answer. Never repeat a save just to
   obtain another answer.
5. For rollback, block admission, reconcile unfinished work and apply the
   previous verified package, definition and startup mounts as a set using
   the normal release workflow. Preserve current usage, saved effects and
   permissions. Validate the previous binding before reopening. Do not
   restore a stale database over newer work. A component-only downgrade is
   not a rollback.

### HTTPS verification

For a prepared server, an operator can run
`node infra/self-hosted/verify-https.mjs /path/to/reviewed-install.json` from
an independent client with the source tools. The probe requires three stable
HTTPS observations, including the API configured in each web application.
It sends no credentials. Local container readiness alone can precede proxy
readiness. This optional operator check does not require Node on the Docker host
and cannot qualify cloud identity, a public Engage binding or a cutover.

One company installation uses a short-lived installer, Platform API, Console,
optional Engage, and a registered Smart Brain runtime. Coolify, PostgreSQL,
Redis and optional supporting images are pinned. Desk is a separate hosted
service. This is a connected Linux/amd64 distribution, not an offline bundle.
There is no dependency on a customer source checkout or local Java/Node build.

[Local verification and reproduction steps](../../verification-support/self-hosted-platform/RELEASE_VERIFICATION.md)
cover installation, interrupted maintenance, an unhealthy update and manual
rollback using two signed releases in an isolated registry.
The [two unattended server trials](../../verification-support/self-hosted-platform/ONEHOME_2026_12_17.md#unattended-retries-on-the-same-host)
used clean application state on a prepared Docker host. They do not establish
that an unprepared machine needs no host setup.

## Administrator setup

Use a dedicated Linux Docker host with a local Unix socket, Compose v2, SSH
placement verified on that same host, Docker resource limits, normal DNS/TLS,
and sufficient disk for two application generations and database backups.
Reserve the configured ports, the Coolify proxy network and the HTTP/HTTPS
listeners. Do not install over an unmanaged Coolify instance. Test corporate
proxy, trusted CA and DNS requirements before exposing it to company users.
See [network requirements](README.md#docker-only-server-entry).

A trusted administrator must first verify the release signing key fingerprint
and installer reference out of band. Never trust a replacement key supplied in
an update by itself. Protect the launcher like a root utility: it mounts the
Docker socket inside the ephemeral installer, never into Console, API or a Brain.
For a CI bundle, verify the checksums with an independently installed public key
and OpenSSL 3 in a clean staging directory **before** installing the launcher:

```sh
openssl pkeyutl -verify -pubin -inkey /etc/loomai/releases/trusted.pem -rawin -in SHA256SUMS -sigfile SHA256SUMS.signature
sha256sum -c SHA256SUMS
```

Only continue after both succeed. Install the verified launcher as
`/usr/local/bin/loomai` mode 0755 and the signed version files
`X.Y.Z.json` and `X.Y.Z.sig` under `/etc/loomai/releases`. Keep existing
versions and the original trusted.pem. Do not place the private signing key
on the company host. Set these in the administrator's protected environment:

```sh
export LOOMAI_INSTALLER_IMAGE='ghcr.io/OWNER/loomai-self-hosted/installer@sha256:REVIEWED_DIGEST'
export LOOMAI_SSH_KEY_FILE='/etc/loomai/deploy-key'
```

Use the installer digest in the verified manifest, not a mutable tag. The
examples below are local qualification version numbers, not public releases.
Create /var/lib/loomai-install mode 0700, configure /etc/loomai/install.json
from [the company example](install.server.example.json), replace every example
value, verify the actual host key, and use a dedicated SSH key file mode 0600.
For a private registry, authenticate Docker on the host and set
LOOMAI_DOCKER_CONFIG to a dedicated absolute Docker config.json containing
only read credentials for the release repositories (no external helpers).
Configure Coolify's own registry access for subsequent private runtime pulls.
Do not use a developer's personal token. No image names belong in install.json.

```sh
loomai install --version 1.0.0
loomai status
loomai verify
```

Before sharing the login link, check HTTPS on the configured Console and
Engage `/health` routes (when enabled) and API `/api/platform/installation`
from the client network. Wait for a trusted certificate and HTTP 200 from
each. A successful install can precede certificate issuance. Do not disable
certificate validation or repeat installation while certificates are pending.

Read initial credentials privately in /var/lib/loomai-install/state, rotate
them after first login and retain the original installation identity. The
explicit verify command checks first-login credentials; after rotation use
normal user login checks instead. Maintenance never resets those passwords.
The runtime is a registered artifact, not an automatic customer deployment.
Model providers, production promotion, funding and public DNS remain explicit.

## Updates and recovery

Stage the new signed version files under the same release directory. The
installer consumes this directory rather than contacting a vendor update site.
Run check-updates to refresh the admin-only **System updates** report. The
Console can prepare an administrator command, but cannot run it.

```sh
loomai check-updates --version 1.1.0
loomai backup
loomai test-restore --checkpoint BACKUP_UUID
loomai upgrade --version 1.1.0
loomai status
loomai rollback
```

Every update and rollback takes its own checkpoint before replacing any app.
Only approved transitions with identical migration content, infrastructure
pins and installer identity are supported. Database engine, Coolify, installer
engine and incompatible schema upgrades require a separately qualified path.
A changed runtime is registered for selection, not applied to existing Brains.
Review the native Brain version and artifact before applying it. Rolling back
the control plane does not remove newer runtime artifacts or rewrite assignments.
Rollback is one generation; it changes application images, never restores old
rows. Keep the previous images available locally or in the registry.

Failed application health checks trigger recovery to the original generation.
If interrupted, inspect `loomai status` and the private last-command log. Verify
no installation command is active before an operator removes an orphaned empty
.command-lock directory. Use `loomai recover` for a pending transaction.
If migration history differs, stop and investigate; do not force an older API.

New checkpoints in state/checkpoints contain two database dumps and checksums.
Matching private files are separate in state/recovery-state/<id>. Earlier
checkpoints may also contain credentials. Protect the two sets independently
with encryption, restricted access, retention and off-host copies. Never upload
the whole state tree as a cloud database backup. See [external PostgreSQL](EXTERNAL_POSTGRES.md).
test-restore
verifies hashes and restores both dumps into isolated temporary databases;
it never replaces a live database. These are **control-plane checkpoints**,
not disaster recovery for the entire machine. Independently protect Coolify
storage/Redis, Brain databases, runtime volumes, document import paths, uploads
and vector indexes as described in the [operations guide](README.md#safety-and-operations).
No update deletes volumes, prunes images, rebuilds indexes or restarts Brains.

## Publisher

The manual self-hosted-distribution workflow requires a protected environment,
an Ed25519 signing key secret LOOMAI_RELEASE_ED25519_PEM, and an approved
runtime image digest. Use a trusted revision and qualified predecessor list.
Reuse the original installer by digest for reversible releases. The workflow
builds the application images, inventories software and publishes to GHCR.
Keep registry access private until licensing and publication are approved.
Use registry retention and protected immutable version tags. Verify the signed
bundle separately before handing it to an administrator.

The same publisher is available as `node infra/self-hosted/publish.mjs INPUT.json
OUTPUT_DIRECTORY PRIVATE_KEY_FILE` on the trusted builder. Input has version,
namespace (ghcr.io/OWNER/loomai-self-hosted), upgradeFrom (array), commit (full
SHA), build (build ID), and inputs keyed by installer/backend/console/engage/runtime
pointing to prebuilt local images. It extracts migrations and capabilities from
the actual jars, pushes and reads back registry manifests and signs the release.
The CI workflow additionally signs checksums covering the launcher and inventories.
Never deploy an unsigned edit to a descriptor or reuse a version for other bytes.
