# LoomAI Self Hosted: local distribution workbench

For signed registry installation and reversible application upgrades, see
[Published Docker releases](RELEASES.md). The source-build and local-ID lab
commands below are development alternatives, not customer installation steps.

This is the 010.79 **local development distribution**, not a published or
production-qualified release. It makes no live infrastructure changes, does not
relicense the repository and does not claim that a healthy container is a
verified Brain.

## Connector placement

See [Connector installation](CONNECTORS.md) for the new embedded default,
the existing two-container arrangement and the independent customer-side
connector. A connector-only host is **not** a Coolify worker.

## Worker only

For an additional empty Ubuntu worker, use the [deployment host
baseline](../coolify/deployment-host/README.md) through the launcher. This
does not install Platform, Desk, a local controller or a Platform database.
Use a trusted checkout or a verified distribution that includes the signed
`worker/` scripts. Keep those scripts beside the launcher. Prepare a private
host file based on `host.example.json`, with the exact short hostname, Docker
version, a dedicated deployment user, public keys and reviewed SSH sources.

```sh
sh ./loomai worker plan /etc/loomai/worker.json
sudo env LOOMAI_OPERATOR_ADDRESS="$operator_ip" sh ./loomai worker check /etc/loomai/worker.json
sudo env LOOMAI_OPERATOR_ADDRESS="$operator_ip" sh ./loomai worker apply /etc/loomai/worker.json
```

Plan validates inputs offline. Check runs the on-host preflight without
installing anything. Both check and apply require a local systemd host and
refuse existing Platform/controller state, stopped or running containers and
Docker volumes. It never clears a server. Independently review firewall
forwarding, validate a second SSH login, register a new server and destination
in the external controller, and preflight the new non-default Console target
before using it. Never point an existing target at a replacement server.

## Desk Is Hosted SaaS

LoomAI Desk is not part of this installation. No Desk container, database or
identity provider is included, and the core must work without a Desk connection.
Optional human handoff will connect to an explicitly authorized LoomAI-hosted
Desk workspace. That separate integration still needs qualification of scoped
identity, conversation permissions, delivery, revocation and disconnected behavior.
Do not enable human-support UI or claim it works from local Brain verification.
Desk portability is not a release gate; local backups do not include hosted Desk.

## Included

- Digest-pinned official Coolify 4.7.9, its PostgreSQL 15 and Redis stack.
  Realtime is embedded in Coolify 4.7.9; a separate Soketi container is not
  required. The Compose adaptation preserves the official supporting services,
  `.env`/application storage, health checks, admin initialization and realtime
  ports. It replaces global names with installation-owned Compose resources and
  keeps management ports private. Sources: [official tagged base Compose](https://github.com/coollabsio/coolify/blob/v4.7.9/docker-compose.yml),
  [official tagged production Compose](https://github.com/coollabsio/coolify/blob/v4.7.9/docker-compose.prod.yml),
  [official installation guide](https://coolify.io/docs/start-with-self-hosted).
- Platform API, Console and independent Platform PostgreSQL. Application images
  are supplied explicitly; no existing hosted image is presented as a new build.
- Stable, independent installation keys and separate administrator/workspace
  owner credentials. Private state is outside the checkout, directory 0700 and
  files 0600. Repeat preparation never regenerates keys or identity.
- The current provider's document import root is
  `/srv/loomai/document-sources/<deployment>/<target-profile>`. Runtime uploads
  use a separate target-scoped named volume at `/app/document-sources/_uploads`.
  These native host paths and volumes must be included in backup/restore.
  Installer-state `documents/<target-profile>` directories and the API mount at
  `/var/lib/loomai/documents` are preparatory only; they are **not** the active
  runtime import/upload store and do not prove persistence or indexing.
- Optional `engage`, `vector` and `object` profiles. Engage uses the existing
  standalone workspace image/server with `PLATFORM_API_BASE_URL` and exact
  `CONSOLE_FRAME_ANCESTORS`. Qdrant has an installation-owned key and persistent
  volume. The experimental SeaweedFS S3 profile has a private credential file;
  it is not an implemented Platform storage provisioning adapter. No object
  storage, document isolation or retrieval qualification is inferred from startup.

No API, Console or Brain receives the host Docker socket. Coolify's SSH access
and the administrator's installer are privileged management boundaries.

## Build Local Artifacts

The backend recipe copies **only a prebuilt current JAR and built workspace
assets** into a non-root Temurin 21 JRE image. Its Dockerfile-specific ignore file
excludes source, `.git`, credentials, private documents and unrelated directories
from the build context. It does not derive its final layers from the old broad
backend image. Run compilation only after coordination with the main session;
do not run concurrent Maven builds against the same target directory.

```sh
mvn -f Platfrom/backend/pom.xml -DskipTests package
node Platfrom/backend/scripts/build-ai-workspace-assets.mjs --output Platfrom/backend/target/customer-hosted-assets
docker build -f infra/self-hosted/Dockerfile.backend -t loomai-self-hosted-backend:local .
docker build -f Platfrom/ui/Dockerfile -t loomai-self-hosted-console:local .
docker build -f workspace-apps/standalone-ai-workspace/Dockerfile -t loomai-self-hosted-engage:local .
```

Source builds belong on the development/build machine, not on the serving host.
Resolve local tags with `docker image inspect --format '{{.Id}}' IMAGE` and put
the actual full IDs into a private copy of `install.example.json`. Local lab IDs
are allowed for qualification only. A production package needs published image
manifest digests, signatures and SBOMs. A Docker config image ID is **not** a
registry manifest digest and cannot stand in for a runtime artifact pull pin.

## Docker-Only Server Entry

The serving host needs Linux/amd64, Docker Engine with Compose v2, and ordinary
shell tools. It does not need Node, npm, Maven, a repository checkout, new daemon
settings or an automatic package installer. The development machine builds the
trusted installer using `Dockerfile.installer`; release engineering must publish
its digest-pinned image along with this package.

Create a dedicated private parent, for example `/var/lib/loomai-install` mode
0700. Review a `mode: server` configuration with HTTPS Console/API addresses,
explicit local SSH address/user/port, private key path and an independently
verified Ed25519 host public key. Use the **same absolute state and SSH paths**
inside and outside the installer. The installer never edits host authorized keys,
installs Docker, changes firewalls, resizes a host or purchases resources.

```sh
export LOOMAI_INSTALLER_IMAGE='registry.example/loomai-installer@sha256:REVIEWED_DIGEST'
export LOOMAI_SSH_KEY_FILE='/root/private/loomai-deployment-key'
sh infra/self-hosted/loomai install --config /root/private/install.json --state /var/lib/loomai-install/state
sh infra/self-hosted/loomai status --state /var/lib/loomai-install/state
sh infra/self-hosted/loomai stop --state /var/lib/loomai-install/state
sh infra/self-hosted/loomai start --state /var/lib/loomai-install/state
```

The launcher mounts the host Docker socket **only into this trusted installer**
and uses host networking for localhost checks. This gives the administrator
host-equivalent management power, not ordinary workspace/AI authority. It mounts
the dedicated state parent at the same absolute path so Compose bind sources
are host paths, plus read-only config and SSH key inputs. Do not use a broad
shared parent containing unrelated private material. Do not expose this tool to
untrusted configuration or grant it to a Brain.

Native core ingress is implemented: after verifying the same Docker daemon and
exact Coolify destination, the installer joins API/Console and selected Engage
services to that native proxy network with installation-owned labels. It uses
the existing Traefik HTTP/HTTPS entry points and reported certificate resolver,
not a competing listener on 80/443. Configured HTTPS origins receive TLS and HTTP
redirect labels; the isolated lab uses HTTP routes and a unique private API alias.
Direct core management ports remain loopback-only on a real server. Public DNS,
certificate issuance, streaming and end-to-end browser/TLS qualification remain
separate gates; configured routes are not proof that certificates were issued.
Registration explicitly sends `forceHttps: true` for production server installs
and `false` for local labs unless the explicit private TLS helper is configured.
Loopback convenience never relaxes the runtime HTTPS readiness requirement for
non-loopback runtime URLs. Engage app delivery uses a low-priority, anchored,
single-label wildcard route under `apps.<native suffix>`, separate from runtime
hosts. Exact core routes have higher priority. Production requires customer DNS
and a certificate covering that app namespace; the wildcard router does **not**
request automatic HTTP-01 wildcard ACME. Customer wildcard certificates or a
separately qualified DNS-01 setup are required. See the [Traefik certificate
resolver documentation](https://doc.traefik.io/traefik/reference/install-configuration/tls/certificate-resolvers/acme/).

For independent company networks, the installer records its verified same-server
address in `PLATFORM_INSTALLATION_ENGAGEINGRESSADDRESS`. Only SELF_HOSTED mode and
one app label beneath the configured app namespace may use that exact address.
DNS must resolve exclusively to it, and ordinary certificate-chain, hostname and
healthy HTTPS checks still run. This uses the installation's actual wildcard
route rather than pretending that its Compose-managed Engage service is a hosted
Coolify application. It does not allow arbitrary private hosts, metadata endpoints,
custom-domain ownership bypasses or a SaaS-wide exception. The local browser test
uses an exact leaf-key pin plus separate strict CA probes; public DNS/TLS remains
unqualified until tested on the real company host.

## Whole-Server Local Lab

Use this for the primary single-server test. One privileged local Linux container
has its **own** Docker daemon, SSH server and persistent installation volumes.
All Coolify, Platform and Brain containers run in that daemon. It reuses the
real `infra/coolify/deployment-host/lab` worker image, cgroup delegation, native
SSH validation and persistent host-key mechanics. It mounts no laptop Docker
socket, root filesystem, SSH agent or live credentials. The default outer cap is
3 CPUs/6 GiB, leaving room on the 4 CPU/8 GiB development machine; this is not a
capacity promise. Never run concurrent full labs there.

```sh
node infra/self-hosted/lab/lab.mjs prepare --config /absolute/private/install.json --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs start --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs images --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run check --infrastructure-only --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run start --infrastructure-only --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run verify --infrastructure-only --state /absolute/private/lab
```

For full current images, use `update-local-images --backend LOCAL_IMAGE
--console LOCAL_IMAGE --state /absolute/private/lab`, then `images`. This is an
explicit local artifact replacement, not production upgrade tooling. It retains
the installation identity, encryption key, credentials and databases. Next:

```sh
node infra/self-hosted/lab/lab.mjs run install --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run verify --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs export-owner --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs stop --state /absolute/private/lab
```

Full `install` starts healthy services, validates/registers the actual native
Coolify server and environments, bootstraps the two local accounts once, and
submits the observed target inputs to the real admin registration endpoint.
It never automatically publishes a Brain. Ordinary `start` is only a lifecycle
operation; it does not bootstrap accounts or create credentials.

### Enable Engage On An Existing Lab

`enable-engage` is an explicit **configuration-only**, whole-server lab operation.
It never calls `prepare`, regenerates identity/credentials, pulls or transfers an
image, starts/restarts services, recreates the outer server or publishes a Brain.
Execute it only after the current Brain workflow is stable and no installer
command is active. The existing outer server must already publish its configured
Engage port on host loopback; otherwise the helper refuses rather than recreating
that server. Production instances and public/non-matching URLs are rejected.

Use the actual immutable ID of a fresh, tested Engage candidate. The cached
`59a9cf...` image is only a possible **dependency base**: its application source
is not current. The current `workspace-apps/standalone-ai-workspace/dist` and
`server.mjs` must replace the old application, with runtime dependencies checked
before reusing that base. Main owns this candidate build and the later Docker
commands; no build or activation is implied by these source instructions.

```sh
ENGAGE_IMAGE_ID=$(docker --context desktop-linux image inspect loomai-self-hosted-engage:local --format '{{.Id}}')
node infra/self-hosted/lab/lab.mjs enable-engage --image "$ENGAGE_IMAGE_ID" --url http://127.0.0.1:19882 --state /absolute/private/lab
```

The helper verifies the cached image and owned outer container, then updates
`input.json`, `inner-config.private.json`, the inner `installation.json` config,
and the mounted installer config copy. It adds only the `engage` profile/image/URL,
sets `ENGAGE_IMAGE`/`ENGAGE_PORT`, `LOOMAI_ENGAGE_BASE_URL`, and local API/framing
origins. Other profiles, application pins, identity, keys, credentials, database
settings, assistant flags and unrelated operator environment values are retained.
Existing approved framing origins are preserved. No hosted identity/provider is
injected; end-user authentication remains the company's explicit configuration.

If native ingress is already registered, the helper stages the Engage labels on
that exact network, preserves the private API alias, and marks the new route
**pending/unverified**. It never fabricates a healthy service or release receipt.
Repeating the same image and URL is a no-op and can repair an interrupted metadata
sync. Different inputs on an already enabled profile require a reviewed update.

When main chooses to apply the configuration, the explicit subsequent sequence is:

```sh
node infra/self-hosted/lab/lab.mjs transfer --image "$ENGAGE_IMAGE_ID" --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run start --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run provisioner --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run verify --state /absolute/private/lab
```

`start` may recreate API/Console to load the shell URL and framing configuration;
it is deliberately not run by `enable-engage`. Provisioner rechecks the native
network/routes before replacing the pending observation with actual HTTP proof.
Standalone authentication, assignment and a real conversation require their own
journey tests. Profile configuration alone is not an Engage qualification.

### Private TLS Qualification

Source helper `lab/tls.mjs` is for the **existing owned whole-server lab only**,
after enabling the current Engage profile and finishing any active installer
command. It does not pull/build images, create another container, restart services,
change Mac trust, configure global NSS, relax backend TLS verification, reset
identity, or publish/rewrite a Brain release. Its Docker-side configuration path
has not yet been executed by the packaging agent.

```sh
node infra/self-hosted/lab/tls.mjs configure --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run start --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run provisioner --state /absolute/private/lab
node infra/self-hosted/lab/lab.mjs run register --state /absolute/private/lab
node infra/self-hosted/lab/tunnel.mjs --state /absolute/private/lab
```

The first command uses local Node/OpenSSL plus the already running API image's
`keytool`; these are development-lab prerequisites, not serving-host requirements.
It creates a stable private CA and leaf under host-state `lab-tls/`, preserving
both keys on repeat. SANs are exactly `*.<native suffix>` and
`*.apps.<native suffix>`; one wildcard cannot span both depths. Expired or changed
inputs fail rather than silently rotating keys. The CA signing key never enters
the server. Only its public certificate and serving leaf/key are copied inside.
Back up the private CA with the installation keys; no system trust is modified.

After verifying the native Traefik file-provider bind/watch, the helper writes an
installation-specific certificate entry there. The native proxy can hot-load it;
no competing edge listener is added. It copies the API image's default Java
`cacerts`, imports only this CA, then stages a read-only **API-only** truststore
mount and standard Java truststore properties. Public roots are retained and
normal certificate-chain/hostname verification stays enabled. Rerun the helper
after an API base-image change to rebuild that copy from its current defaults.

`LOOMAI_APP_DOMAIN` and `PLATFORM_AI_WORKSPACE_STANDALONE_BASE_DOMAIN` both become
`apps.<native suffix>`. Shell metadata uses `https://apps.<native suffix>`;
actual apps use `https://<app slug>.apps.<native suffix>`. Engage's bootstrap API
is `https://api.<native suffix>`. Existing direct Console/API ports and private
assistant callback alias are retained. Only the exact native Console origin is
added to configured CORS/frame ancestors, never wildcard public origins.
The public app resolver's exact ACTIVE installation/origin checks are unchanged.

The tunnel listens only on `127.0.0.1:19890`, accepts CONNECT only, and forwards
opaque bytes through `docker exec -i` to fixed loopback ports inside the owned
server. One-label native/app hostnames may use 80/443; exact `127.0.0.1` may use
the configured API/Console/Engage ports. Other hosts, nested/lookalike names,
Docker/admin ports and arbitrary IPs are rejected without DNS lookup. Requests
never choose the actual TCP destination. Stop the foreground tunnel with Ctrl-C.

Generated host-state `lab-tls/chromium.private.json` contains the exact serving
leaf SPKI pin as `--ignore-certificate-errors-spki-list=<base64 SHA256>`, plus the
loopback proxy settings. Pass its `args` and `proxy` to an **owned-lab-only**
Playwright Chromium launch; leave `ignoreHTTPSErrors` false. Direct loopback UI
is bypassed, so Console 19881 remains reachable. This narrowly pinned test-browser
exception is not product TLS configuration or a system CA installation.

Configuration remains unverified until actual TLS handshakes/route checks run.
Provisioner checks core redirects and HTTPS with the CA and real hostname, while
register reconciles `forceHttps: true` only on the two exact local targets.
Existing HTTP releases are not rewritten. Normal subsequent release/app-domain
workflows still need real delivery readiness, assignment, authentication and
conversation proof, including unknown/inactive-app rejection. Compose labels are
not a Coolify application UUID or an `APP_DELIVERY` receipt; any delivery-binding
integration must use the backend's supported contract, not fabricated records.

The current lab state is `<private-operator-path>`, project
`loomai-self-hosted`, outer container `loomai-self-hosted-server-lab-server-1`.
Its inner state is `/var/lib/loomai-install/state`. Browser fixture export writes
only owner login credentials and the actual bootstrap response under
`owner-browser/` in the host private state directory; it excludes admin/API keys.
Browser ports are 19800 Coolify, 19888 API, 19881 Console, optional 19882 Engage.
They bind to host loopback. Inner published ports bind on the isolated server's
interfaces only; `isolatedLab` requires the explicit fixture environment.

The original worker's `vfs` driver duplicates layers and is unsuitable for bulk
image qualification on a nearly full laptop. On 2026-12-01, the first bulk load
failed with a real `layerdb` sync I/O error while host disk was 99% full. Transfer
stopped. Main later performed the explicitly owner-approved Docker Desktop
restart and unused build-cache cleanup; no application images or volumes were
deleted. See `QUALIFICATION.md`. Always review current disk headroom before
transferring more images.
The self-hosted-only entrypoint now defaults to `DOCKER_DRIVER=overlay2` on its
named ext4 Docker volume, retaining the existing baseline/SSH/cgroup mechanics.
`vfs` is an explicit fallback for diagnosis, not an automatic recovery. Driver
changes retain the other driver's cache; they never delete the volume. Verify
the actual new driver and a small image/container before transferring more.
The original deployment-host lab is unchanged.

The separate `mode: lab` layout in `compose.lab.yaml` remains available for
compatibility checks: core services use the outer Docker daemon and only the
SSH worker uses DinD. Do not confuse that layout with the whole-server proof.

## Safety And Operations

### Native Controller Callback

The owned whole-server lab's Sentinel runs on Docker `bridge`, not the native
proxy network. Container loopback and `coolify:8080` are not valid callbacks from
that network. An actual read-only probe from Sentinel reached the explicit owned
server address `http://172.19.0.2:19800/api/health` with HTTP 200. This is private
inside the isolated server; laptop management publishing remains loopback-only.

The updated provisioner sets only `sentinel_custom_url` through Coolify 4.7.9's
native `PATCH /api/v1/servers/{uuid}/sentinel`, on the exact installation-owned
server, then reads it back. It derives the URL from the verified private server
address and configured controller port, never WAN autodetection. No global FQDN,
SQL, token rotation, metrics setting or public proxy route is changed. A changed
URL makes Coolify's own model hook restart enabled Sentinel, so main must run the
updated provisioner **after the active release finishes**. A correct existing
URL is read-only on repeat. A saved setting is not a successful heartbeat receipt.

This automatic binding is isolated-lab-only. The production server's loopback-only
management publishing needs an explicitly qualified private callback route;
production callback policy remains pending rather than silently exposing a port.
The pinned native [Sentinel controller](https://github.com/coollabsio/coolify/blob/v4.7.9/app/Http/Controllers/Api/ServerSentinelController.php)
and [server settings hooks](https://github.com/coollabsio/coolify/blob/v4.7.9/app/Models/ServerSetting.php)
define the supported request and restart behavior. An `APP_URL` value alone does
not override an already saved Sentinel callback.

- Commands include `prepare`, `install`, `check`, `start`, `stop`, `status`, `bootstrap`,
  `provisioner`, `register`, `verify`, `check-updates`, `upgrade`, `rollback`,
  `recover`, `backup` and `test-restore`. No destructive Compose passthrough,
  uninstall, volume deletion, prune or implicit upgrade exists.
- `check` validates owned-resource labels, image availability, Linux/amd64,
  resource-limit support and local ports before startup. It does not install
  missing images automatically. The explicitly selected lab `images` command
  may pull pinned dependencies; it is not invoked by ordinary `start`.
- A repeat `prepare` refuses changed inputs. An incomplete preparation or lost
  identity is a recovery condition, not permission to generate replacement keys.
  A command lock prevents simultaneous installer lifecycle changes. Never remove
  a stale lock before checking the original process.
- `stop` retains all volumes and secrets. On a real host it does not stop
  dynamically deployed Brains. Stopping the whole DinD lab pauses that entire
  fixture, including Brains inside it. No unrelated laptop container is stopped.
- Back up Platform PostgreSQL, Coolify PostgreSQL/Redis/application storage,
  Brain databases/volumes/documents/indexes and the private installation state.
  Store the 32-byte base64 installation encryption key separately and encrypted.
  Named volumes are not backups. The [local release drill](../../verification-support/self-hosted-platform/RELEASE_VERIFICATION.md)
  exercised both control database dumps and interrupted same-schema updates,
  not full-machine recovery, schema downgrade or key rotation.
- Do not commit state files, inspect output, API tokens, browser sessions or
  model keys. No model key or provider budget is bundled. Bootstrap, native
  preflight, Brain deployment, document indexing, model quality and Engage are
  different qualification outcomes.

## Tests

```sh
node --test infra/self-hosted/test/*.test.mjs
sh -n infra/self-hosted/loomai
```

No test contacts a live LoomAI/Coolify/AWS service. The optional real lab commands
are explicit and use only the local Docker context. The production release gates
remain 010.79's licence/component review, signed artifacts, fresh Linux VM,
same-host staging/production isolation, real document/action/Engage journeys,
network hardening, restore and upgrade qualification.
