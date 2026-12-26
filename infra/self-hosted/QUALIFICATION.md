# Local Packaging Qualification

Current status: the connected local core journey has since passed. Read the
final results in `verification-support/self-hosted-platform/README.md` and the
latest 010.79 entry in `CODEX_WORKING_CONTEXT.md`. Earlier sections below retain
their original failed/in-progress observations; they are not current blockers.

## Initial Attempt 2026-12-01

- 17 focused installer tests passed: input validation, immutable image references,
  stable repeat preparation, independent installation keys, 32-byte base64
  encryption material, separate admin/owner credentials, private modes,
  symlink refusal, loss-of-identity handling and non-destructive commands.
- JavaScript syntax and shell launcher syntax checks passed.
- Built the whole-server fixture from the existing real worker and a copied
  Node binary. The final fixture does not inherit the broad backend image's
  layers or source directories.
- Started one local server with its own Docker 27.5.1 daemon, Ubuntu SSH fixture,
  persistent host key and no laptop Docker socket. The outer container became
  healthy with the 3 CPU/6 GiB cap. The existing dealership container remained
  running and healthy.
- The pinned PostgreSQL 15.20 dependency resolved and was pulled locally.
- The bulk image transfer **failed**, with native diagnostic:
  `sync /var/lib/docker/image/vfs/layerdb/tmp/write-set-3602103369/diff: input/output error`.
  No successful Coolify/API/UI startup, server-registration, bootstrap or Brain
  deployment is claimed. Only an untagged Redis image was listed afterward.
- All copy/pull processes ended before the disk pause. Read-only inspection
  reported host disk 99% full / 3.8 GiB available, Docker virtual disk 68% used /
  18 GiB available, and the lab's nested Docker directory about 203 MiB after
  cleanup of the failed import by the nested daemon itself.

Raw logs and generated identity/configuration are private under
`<private-operator-path>`. These bullets describe the initial
failed import, not the later recovered installation. No receipts were fabricated.

## Recovery And Core Handoff

- Main performed an explicitly owner-approved Docker Desktop restart and unused
  build-cache cleanup. No application images, named volumes or project data were
  removed; no disk resize or live deployment was performed.
- The self-hosted-only wrapper switched to actual `overlay2`, retaining existing
  volumes and the original deployment-host lab. A small cached image transferred
  with its actual image ID intact and ran with limits before further transfers.
- The pinned Coolify/PostgreSQL/Redis stack and Platform database became healthy
  inside the one-server fixture. Native SSH validation, destination discovery,
  distinct staging/production environments and dedicated team-token access passed.
- Lean current API and Console candidates were built from explicit artifacts.
  One-time setup created distinct local administrator/owner accounts and the
  workspace. Repeated installation kept setup closed, identity and credentials
  unchanged. The latest completed installation used backend `54d99347...` and
  passed native registration plus both exact local managed PostgreSQL image pins.
- Independent runtime bridge keys were generated locally without replacing
  existing values. Framework `0.8.74` was explicitly supplied by the installer.
- A real local registry push/pull produced runtime manifest
  `localhost:15000/runtime@sha256:d02b5b9d50f2edae20f82ee7afaea2dc8832fcddf75894e31c7276bc70cc8097`.
  The canonical private artifact includes capabilities extracted from that actual
  image; no Docker config ID was substituted for the registry manifest digest.
- Native core proxy HTTP routes passed. A container from the actual runtime
  image resolved the installation-specific private API alias on the verified
  `coolify` network and reached the local installation API. Assistant flags stayed
  off. Public DNS/TLS was not inferred from those private HTTP checks.
- The full core verifier passed container, identity, local admin/owner login and
  native proxy checks. Main's UI agent separately reported the real owner browser
  journey passing with local catalogue, unlimited policy presentation, responsive
  screens, logout and no external requests. Its private browser proof remains
  separate from packaging observations.

Main owns subsequent Brain, document and assistant release qualification. This
record does not invent or assert their deployment receipts.

## Engage Source Follow-Up

The explicit `enable-engage` helper and configuration tests were implemented
without running Docker, image builds/transfers, lifecycle commands, or modifying
the real lab's private state. Main owns the fresh Engage candidate and activation.

All 35 packaging tests pass, including 10 Engage configuration tests covering
identity/key preservation, repeat no-op, partial-configuration recovery, approved
framing origins, immutable-image/loopback validation, concurrent-command and
symlink refusal, exact native-destination labels, pending route honesty, both
configuration copies and later repeat preparation. These are temporary-file unit
tests, not fake installation or Engage success receipts.

## Not Yet Qualified

Real Engage profile activation/authentication, persistent target document upload,
actual Brain staging/production and assistant outcomes owned by main, public
DNS/TLS and standalone browser delivery, retrieval quality, backups/restores,
fresh-VM installation and upgrades. Read main's current evidence for later Brain
progress rather than treating this packaging record as a live status feed.

The optional S3 profile is experimental and untested. Qdrant service health alone
would not qualify tenant-scoped collections or document retrieval. The default
vertical uses no object-store provisioning adapter.

## Private TLS Source Follow-Up

Added source-only private TLS configuration and loopback CONNECT helpers. They
reuse the existing native Traefik and Engage services, separate app names under
`apps.<native suffix>`, preserve the installation/private API alias and stage an
API-only copy of default Java roots plus the local CA. Production app-wildcard
certificate/DNS inputs remain an explicit operator qualification requirement.

All 48 packaging tests passed, including nine new local tests with temporary private certificates and local test
sockets: stable CA/leaf keys, both exact wildcard SANs, wrong hostname and wrong
CA rejection with normal TLS verification, redirected input refusal, exact native
placement, anchored route priority, authority/origin preservation, and restricted
opaque CONNECT forwarding. These tests do not invoke Docker or touch real lab
state. The actual Docker/keytool/file-provider path, Chromium SPKI-pinned browser,
real app bootstrap/delivery and production DNS/certificates remain unobserved by
this packaging follow-up. Main retains CLI and release-journey ownership.

## Final Connected Core Qualification

- The actual native knowledge Brain and configured authoring Brain reached
  verified releases. Mounted upload, approval/indexing and cited answers passed.
- Quick edit and Autonomous saved real customer-draft changes, retained history
  and never published/deployed that draft. The real Console showed both modes.
- Generic Engage was created through Console, explicitly bound and activated,
  and answered from the one approved fictional policy anonymously. Desktop and
  phone source/answer captures received pixel and visual checks. Source details
  do not render infrastructure ownership metadata; original evidence/attachments
  remain intact. This is not an API-redaction or authorization shortcut.
- The private-network Engage route uses only the installer-owned namespace and
  exact verified server IP, with normal TLS chain/hostname/health checks. SaaS
  and custom-domain public-address rules remain unchanged.
- Forty real access checks and restart retention of identity, keys, saved
  configuration, assistant history and indexed manifests passed. An actual fresh
  local v2 template draft enabled authenticated Console preview without enabling
  anonymous document access.
- The trusted Docker-only installer image ran its core verification against the
  same daemon. Its actual local registry manifest is recorded privately; no
  repository digest was fabricated from an image config ID.
- Latest source tests: 219 installer/journey tests, 93 focused domain/routing
  tests, 75 authority/encryption tests, widget type/build checks and five source
  presentation tests. These sets overlap and are not whole-repository CI.

No live rollout, host resize, key/grant reset, application-image/volume deletion,
licence change or source publication occurred. Public distribution, clean Linux
host boot/firewalls, real customer DNS/certificates, backup restore, load sizing,
local identity/email and optional vector/object-storage workflows remain
separate qualification tracks.

Owner clarification, 2 December 2026: Desk is excluded from local installation
and remains LoomAI-hosted SaaS. No Desk container was installed. Its portability
is not required; optional hosted workspace linking/handoff needs its own security
and delivery qualification and is not a core release gate.
