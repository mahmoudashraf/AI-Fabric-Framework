# LoomAI Self-Hosted
Customer installation guide | Single Linux server | 17 December 2026

## Installation at a glance

Deploy a private LoomAI workspace on your company's Docker host. After your team prepares the host and verifies the signed release, one command installs LoomAI and Coolify. A separate acceptance test proves that a Smart Brain can use your documents.

**Scope:** Connected, assisted installation for Linux on AMD64. This is not an offline installer, a high-availability cluster or a migration of an existing LoomAI cloud account. Use only a release supplied for your organisation.

### What runs where

- **On your server:** Console, Platform API, local accounts, Coolify and its proxy, databases and supporting services. The example includes the Engage web client. Each deployed Brain adds its own workloads.
- **In your workspace:** Staging and production are separate deployment targets on the same machine. They share its capacity and failure risk. Creating a draft does not start a runtime.
- **Outside the server:** Approved registries and any model, embedding or connected services you choose. A remote provider may receive questions and document excerpts. Confirm data handling before using real documents.
- **Not included:** LoomAI Desk is a separate hosted service. Build with AI, managed storage, external search and public Engage delivery must not be assumed ready just because installation succeeded.

### Optional managed specialists

Build with AI is a separately configured Brain. Installing Console or changing
an image tag does not enable its specialists. Ask the release contact to verify
that the signed package supports `managed-workflow-team-v1` before publishing a
team. A package pinned to framework 0.8.75 does not support it. No additional
database is needed for specialist preferences.

Before admitting users, test a preview, a draft save and an unrelated follow-up
with a test account. Check the actual draft against the manager's answer, and
confirm the Brain was not published by the edit. If review is incomplete,
check saved operations before retrying. For details see
[Configure Smart Brains with AI](CONFIGURE_SMART_BRAINS_WITH_AI_ASSISTANT.md)
and the [release and rollback checklist](../../infra/self-hosted/RELEASES.md#managed-workflow-upgrades).

### Connector placement

On new installations, the connector shares the Brain process by default.
Choose **Separate** to run it independently on the same host or on a
dedicated customer server. Existing Brains keep their published placement.
For the optional installer setting, split-host requirements, credentials,
commands and rollback, follow [Install a customer-side connector](../../infra/self-hosted/CONNECTORS.md).
The customer connector needs no local Console, Coolify or Desk.

### Who does what

1. **LoomAI release contact:** Supply the signed release, registry permissions, approved version, installer digest and independently verifiable signing key.
2. **Infrastructure administrator:** Prepare networking, Docker, SSH, backups and the protected installation directory. Run pages 2 to 5.
3. **Security and workspace owners:** Approve providers, test the two roles and prove a private Brain answer on pages 6 and 7.
4. **Operations:** Rehearse recovery, sign off the acceptance record and maintain releases using pages 8 and 9.

**Go-live rule:** A green installer result means that the local targets were registered. It does not mean a Brain has answered correctly or a public app is ready. Record each outcome separately.

## Prepare the host and network

Use a dedicated server. Do not install over an unmanaged Coolify instance or a proxy using the same ports. Reserve the Docker network name `coolify` for this installation. The installer does not install Docker, edit firewall rules or add SSH keys.

### Host readiness

- Use Linux AMD64 with Docker Engine running locally, the Unix socket at `/var/run/docker.sock`, Compose v2 and working CPU and memory limits. Use Bash, OpenSSH, OpenSSL 3, curl, jq, sha256sum and ACL tools.
- Plan for at least 4 logical CPUs and 8 GiB as an initial trial, not a production sizing guarantee. Allow room for two image versions, live databases, imported files, indexes and recovery copies. Measure with a real Brain before adding another.
- Run the following as the infrastructure administrator in a protected root shell on the target host. Review output locally. Do not enable command tracing.

```bash
set -euo pipefail
umask 077
test "$(uname -m)" = x86_64
test -S /var/run/docker.sock
docker version
docker compose version
docker info --format '{{.NCPU}} CPUs / {{.MemTotal}} bytes'
df -h / /var/lib
ss -lnt
```

### DNS and firewall

- Point `console.ai.example.org`, `api.ai.example.org`, `apps.ai.example.org` and `*.ai.example.org` at the host. Replace the entire example zone. Test DNS from both the clients and the host, including containers. Do not publish unusable IPv6 records.
- Allow the intended audience on TCP 443 and allow TCP 80 for HTTP redirects and certificate validation as needed. Limit SSH to administration and the local deployment path. Permit DNS, time sync, registry, certificate and approved provider traffic.
- Keep management listeners private. Reserve 19800 to 19802, 19881, 19882 and 19888; reserve 19833 and 19834 if needed for search. Do not expose 8080, databases, Redis, registries or Docker. Check Docker firewall behaviour externally on IPv4 and IPv6.

**Private networks:** Agree a trusted certificate and name-resolution plan first. The client, API and runtimes must trust the chain. Do not disable TLS checks. Public app subdomains require an additional certificate plan on page 7.

## Prepare the deployment identity

Coolify connects back to the same server over SSH. The deployment account is a privileged machine identity, not the administrator's login or a Console account. Keep a separate, tested operator login throughout.

### Two keys with different jobs

1. **Server identity:** From an independently trusted server console, obtain the host's Ed25519 public key and verify the fingerprint. The two-field public value goes in `server.hostKey`. Never copy the server's private host key.
2. **Deployment identity:** Create a dedicated, non-interactive Ed25519 key pair in the protected directory below. Authorise only its public half for `loomops`. Limit access to the actual local host and controller source addresses. Never reuse a personal key.

```bash
install -d -m 0700 /etc/loomai /etc/loomai/releases
install -d -m 0700 /etc/loomai/docker /var/lib/loomai-install
cut -d ' ' -f1,2 /etc/ssh/ssh_host_ed25519_key.pub
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
test ! -e /etc/loomai/deploy-key
ssh-keygen -q -t ed25519 -N '' -f /etc/loomai/deploy-key
chmod 0600 /etc/loomai/deploy-key
```

### Verify the worker before installing

Provision `loomops` under company policy with Docker access and the required non-interactive sudo rights. Treat this as root-equivalent access. Authorise the key first. On a dedicated new host, grant access to the empty deployment directories and their future contents.

```bash
(
  umask 022
  for d in applications backups databases images proxy services; do
    path="/data/coolify/$d"
    mkdir -p "$path"
    setfacl -m u:loomops:rwx,d:u:loomops:rwx "$path"
    sudo -u loomops test -w "$path"
  done
)
docker info --format '{{.ID}}'
```

From the host, test SSH to the chosen address with that deployment key and strict host checking against the verified public key. Run `sudo -n true` and the same Docker ID command remotely. Both IDs must match. Verify the controller network can reach the SSH address too.

**Stop if:** The host key changes, SSH prompts for a password, the IDs differ or the worker cannot traverse and write its directories. Correct the access policy, not the identity checks.

## Verify the release

Obtain the signed directory from LoomAI: `loomai`, the versioned JSON and signature, `trusted.pem`, `SHA256SUMS`, `SHA256SUMS.signature` and the `inventory/` files. Keep its layout. The guide and example alone cannot install the product.

### Establish trust before executing anything

Install a public signing key verified through a separate channel at `/etc/loomai/releases/trusted.pem`. Compare its fingerprint with the release contact. Do not trust a new key merely because it came with a download.

In the clean release directory, set `V` to the approved numeric version and `LOOMAI_INSTALLER_IMAGE` to the separately confirmed full registry path with its SHA-256 digest. Use the same protected Bash session. Stop on any error.

```bash
set -euo pipefail
umask 077
: "${V:?Set approved release version}"
: "${LOOMAI_INSTALLER_IMAGE:?Set approved installer reference}"
export LOOMAI_INSTALLER_IMAGE
[[ "$V" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
[[ "$LOOMAI_INSTALLER_IMAGE" =~ @sha256:[a-f0-9]{64}$ ]]
KEY=/etc/loomai/releases/trusted.pem
openssl pkeyutl -verify -pubin -inkey "$KEY" -rawin \
  -in SHA256SUMS -sigfile SHA256SUMS.signature
grep -Eq '^[a-f0-9]{64}  loomai$' SHA256SUMS
sha256sum -c SHA256SUMS
cmp "$KEY" trusted.pem
openssl pkeyutl -verify -pubin -inkey "$KEY" -rawin \
  -in "$V.json" -sigfile "$V.sig"
test "$(jq -er .images.installer "$V.json")" = "$LOOMAI_INSTALLER_IMAGE"
install -m 0755 loomai /usr/local/bin/loomai
install -m 0600 "$V.json" "$V.sig" /etc/loomai/releases/
```

### Image access

Use dedicated read-only registry access in `/etc/loomai/docker/config.json`. Run `docker --config /etc/loomai/docker login REGISTRY_HOST` with your actual registry address. Enter the pull token at the prompt. The installer needs a config file usable without an external credential helper. Separately check that the worker can pull the approved Brain image.

**Security boundary:** The short-lived installer controls Docker. Only a trusted administrator should run it. Do not use mutable tags, share this access with a Brain or load a private signing key onto the server.

## Configure and install

Use the example supplied with your signed installer. Store the edited copy at `/etc/loomai/install.json` as root, mode 0600. Use distinct administrator and owner addresses. Select a permanent project name, three HTTPS origins with no path, your DNS suffix and the verified same-host SSH address.

**Choose where to keep configuration.** For releases supporting schema version 2, use the [external PostgreSQL setup](../../infra/self-hosted/EXTERNAL_POSTGRES.md) and [server example](../../infra/self-hosted/install.server.example.json). You supply the database; the installer does not buy AWS services. For a deliberately local installation, replace the entire `platformDatabase` section with `{"mode":"local-postgres"}`. This choice does not move any Brain database or vector index. Existing version 1 installations continue with local PostgreSQL. The example below is the legacy local layout; do not change a live installation by editing this setting.

```json
{
  "schemaVersion": 1,
  "mode": "server",
  "project": "loomai-company",
  "adminEmail": "admin@example.org",
  "ownerEmail": "owner@example.org",
  "workspaceName": "Company",
  "consoleUrl": "https://console.ai.example.org",
  "apiUrl": "https://api.ai.example.org",
  "publicDomainSuffix": "ai.example.org",
  "engageUrl": "https://apps.ai.example.org",
  "profiles": ["engage"],
  "server": {
    "address": "192.0.2.20",
    "port": 22,
    "user": "loomops",
    "privateKeyFile": "/etc/loomai/deploy-key",
    "hostKey": "ssh-ed25519 REPLACE_WITH_INDEPENDENTLY_VERIFIED_HOST_KEY"
  }
}
```

Replace all illustrative values, including the host public key. Keep only the path to the deployment private key. Do not insert private keys, passwords, provider tokens, image overrides or development settings in the JSON.

### Run on a prepared host

Keep the approved `V` and installer reference from page 4. The commands below assume the default paths. Restore the same protected environment for each later maintenance session. Do not use another Docker context.

```bash
export DOCKER_CONFIG=/etc/loomai/docker
export LOOMAI_DOCKER_CONFIG="$DOCKER_CONFIG/config.json"
export LOOMAI_SSH_KEY_FILE=/etc/loomai/deploy-key
test -s "$LOOMAI_DOCKER_CONFIG"
test -s "$LOOMAI_SSH_KEY_FILE"
jq -e . /etc/loomai/install.json >/dev/null
docker pull "$LOOMAI_INSTALLER_IMAGE"
loomai install --version "$V"
loomai status
loomai verify
```

**Pass:** `LOCAL_TARGETS_REGISTERED` and successful status and verification. Keep the generated state under `/var/lib/loomai-install/state`. It is private and essential for recovery. Do not delete it or start another installation if a command stops. See page 9.

## Verify access and hand over accounts

The installer checks local services and proxy routing. Certificate issuance can finish later. From a workstation on the intended network, substitute the real hostnames and check the public-facing routes separately. Use Bash with curl and jq.

```bash
set -euo pipefail
CONSOLE=https://console.ai.example.org
API=https://api.ai.example.org
ENGAGE=https://apps.ai.example.org
for url in "$CONSOLE/" "$ENGAGE/" "$API/api/platform/installation"; do
  code=$(curl -fsS --max-time 20 -o /dev/null -w '%{http_code}' "$url")
  test "$code" = 200
done
curl -fsS --max-time 20 "$API/api/platform/installation" |
  jq -e '.mode == "SELF_HOSTED" and
         .customerIdentityProvider == "LOCAL" and
         .setupRequired == false'
```

**Pass:** Every URL returns 200 with a trusted certificate for the right hostname. The final check prints `true`. If it fails, inspect DNS, proxy and certificate issuance. Never bypass certificate validation to pass this test.

### Give each person only their own login

The protected state file `first-admin.private.json` contains both first logins and installation material. An authorised administrator must transfer credentials individually through the company password manager. Never send the entire file, put passwords in screenshots or paste it into support chat.

1. **Platform administrator:** Use `email` and `password`. Sign in to your Console and confirm access to installation updates. Do not use this account for routine Brain work.
2. **Workspace owner:** Use `ownerEmail` and `ownerPassword` in a separate browser session. Check the correct workspace and Smart Brains list. Confirm the owner cannot manage updates. The authenticated updates API must return HTTP 403 for the owner.
3. **Session checks:** Sign out of each session. Reload a protected page and confirm a fresh login is required. Verify the Console talks only to the approved installation API.

**Before handover:** Run `loomai verify` before rotating first credentials because it uses the initial logins. Agree credential rotation and recovery with your administrator. Verify current credentials manually afterwards. Do not assume cloud login, SSO or email recovery is available.

## Prove a Smart Brain works

Run this test with fictional content only. The workspace owner needs a permitted model provider, a Brain-scoped secret and an approved test allowance that covers request size, tokens, cost and expiry. Contact the administrator if any are missing. Do not use a shared production API key.

### Private acceptance test

1. **Create a draft.** In Smart Brains, create a test Brain with the AI Customer Experience template. Under AI models, select the approved provider and reference its secret. Choose local Lucene search and the local document source for this test.
2. **Deploy to staging only.** Review the change and publish to the local staging target. Record the applied release ID. Confirm the runtime, connector and database are ready. An embedded connector is checked inside the runtime, not as a second app. Do not promote to production.
3. **Prepare a document.** Save the two sentences below as `trial-policy.txt`. Under Knowledge > Documents, use the staging source. Upload, discover and register the file, preview it, then approve and run indexing. Use the authorised owner API with the installation team if your release requires it.
4. **Verify the source.** Confirm the document version is active. If the only initial failure was `document_active_sources_ready`, recheck the same release. Require `APPLIED_VERIFIED`. Investigate any other failure before using the Brain.
5. **Ask a private question.** Open the Brain's Console test chat in a new conversation. Ask the question below without supplying the answer. Inspect the cited source. Check that someone without access cannot view the document or query the private Brain.

```text
The Birch pilot requires a deposit of GBP 217.
Cancellation requires at least 41 hours of notice.
```

**Question:** What deposit and cancellation notice does the Birch pilot require?

**Pass:** The answer gives GBP 217 and 41 hours, with evidence from the approved file. Record the release, source version and redacted result. Remove test credentials when no longer required. Expiry alone does not delete a stored secret.

### Optional public Engage acceptance

A healthy Engage shell is not a published app. Bind a verified release, approve only public content, confirm origin restrictions and test a real browser conversation. For app subdomains, arrange `*.apps.ai.example.org` DNS and a matching trusted certificate or validated DNS-01 setup. The wildcard route does not issue one automatically. Require separate approval before production.

## Back up and maintain

Agree a maintenance window, an off-host backup location and the maximum tolerable outage. Save the current version, image digests, release assignments, source counts and one known answer before changing anything.

### Back up both layers

- **Installation checkpoint:** Protect the installation identity, encryption keys, credentials, release files and the Platform and Coolify databases. For version 2 installers, keep the matching `recovery-state/<id>` files separately from `checkpoints/<id>`. Older checkpoints can contain secrets. Encrypt both sets with separate access controls and keep independent off-host copies. A database alone cannot recover your credentials.
- **Workload recovery:** Independently protect `/etc/loomai`, `/var/lib/loomai-install`, `/data/coolify`, `/srv/loomai/document-sources`, Coolify and Redis storage, Brain databases, volumes, uploads and search indexes. Use consistent snapshots or database-native backups. Retain the required image versions.
- **Rehearsal:** Restore to an isolated host with outbound actions disabled. Verify identities, release assignments, source permissions, files and a known answer. A successful checkpoint test alone does not prove full recovery.

### Apply a compatible release

Repeat release verification on page 4 for the approved candidate in a new directory. Preserve the original trust key, launcher, installer digest and previous signed files. Stop before replacing anything if the installer, schema, dependencies or supported predecessor do not match. Set `NEXT` to the verified candidate version.

```bash
loomai status
loomai check-updates --version "$NEXT"
loomai backup
```

Set `UUID` to the checkpoint identifier returned by backup. Check the test result before running the upgrade. This test uses temporary databases, not the live databases.

```bash
loomai test-restore --checkpoint "$UUID"
loomai upgrade --version "$NEXT"
loomai status
```

Repeat the access and Brain checks on pages 6 and 7 using the same document and an independent question. Existing Brains do not switch runtime automatically. Review any Brain upgrade separately.

**Rollback:** For an approved reversal of a completed compatible update, run `loomai rollback` once, then `loomai status` and repeat acceptance. This switches back one application generation. It does not restore old rows, undo later edits or downgrade a deployed Brain. For interrupted updates see page 9.

## Troubleshooting and sign-off

### When a check fails

- **Signature mismatch or denied image pull:** Stop. Confirm the key fingerprint, exact digest, registry path and pull permissions. Check the worker separately. Do not re-sign a modified package or use a floating tag.
- **Worker unavailable:** Check the verified host key, SSH source rules, key ownership, Docker ID, non-interactive sudo and directory permissions. Do not enable password or root login to work around a failure.
- **Website unavailable:** Check DNS, conflicting ports, proxy health and certificates. Wait for certificate issuance and retest from the intended network. A redirect is not proof of valid HTTPS.
- **Chat blocked:** Check verified release, active approved source, provider access, expiry and token reservation. A remaining cash balance alone may not be sufficient. Do not raise limits without approval.
- **Interrupted maintenance:** Check `loomai status` and the private command log. If a maintenance transaction is pending and no other command is running, use `loomai recover` and recheck status. Never force an older schema, remove a live lock, delete volumes or erase installation state. Escalate unresolved installation failures.

### Customer acceptance record

Record the following in your change ticket. Mark optional items as not in scope where appropriate. Keep secrets out of the record.

- **Installation:** Company, environment, date, operator, approved version, installer digest, DNS names and deployment targets.
- **Security:** Firewall checked externally, trusted certificates, separate roles, owner denied update access, sign-out and recovery procedure checked.
- **Brain:** Staging release ID, active document version, grounded answer and access-denial test. Record provider approval and remaining test credentials.
- **Continuity:** Checkpoint ID, isolated restore result, off-host backup owner, recovery target and rollback rehearsal date.
- **Decision:** Private workspace accepted or blocked; public Engage accepted, blocked or excluded; production separately approved or held.

**Escalation:** Contact the agreed LoomAI release contact via the approved secure channel. Provide the failed step, UTC time, version, redacted error and request ID. Do not send keys, tokens, raw logs, cookies, documents, the first-login file or database dumps.
