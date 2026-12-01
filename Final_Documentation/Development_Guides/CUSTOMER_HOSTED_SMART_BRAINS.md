# Customer-Hosted Smart Brains

Implementation and qualification: 1 December 2026. See the acceptance record for
actual checks and release status; source presence is not deployment evidence.

## Product Contract

**Run on your infrastructure** exports a Docker Compose installation of one
published Smart Brain version. It is not a custom image build or a move of an
existing deployment. The runtime and connector use the same digest-pinned runtime
image in separate roles. PostgreSQL, separate database roles, persistent volumes,
loopback ingress, health checks and bounded container resources are included.

LoomAI remains the configuration, release and Engage-assignment control plane.
The customer operates the host, Docker, provider accounts, networking, TLS,
backups and local updates. No SSH credentials or host agent are requested.

Initial supported provider combination is OpenAI for generation/embedding with
local Lucene search. Portable REST actions, routing, knowledge/source definitions,
prompts, entities and supported compiled task/specialist/workflow bundles are
preserved. Requirements checks block unsupported privileged dependencies rather
than silently dropping them. Managed MCP/Desk brokers and hosted reranking do
not have an export contract in this implementation.

Existing conversations, vector indexes, uploaded documents, business data,
provider credentials and LoomAI funded usage are not copied. The new host starts
with fresh data; approved source content must be reingested separately.

## Customer Journey

1. Configure the Brain and publish a version using the existing Updates flow.
2. Open **Updates -> Run on your infrastructure**. No LoomAI-hosted target is
   required first. Choose the new installation environment, published version
   and compatible runtime image, then check requirements.
3. Register the customer's public HTTPS runtime origin and exact allowed website
   origins. Empty website origins mean no browser origin has been authorized.
   Staging-only resource policy still forbids production registration.
4. Download the Compose ZIP. Separately confirm and download its target-specific
   authority credentials. The ZIP contains neither those values nor provider
   keys. Supply customer-owned provider/service credentials in `local.env` on
   the host, never in the browser or a support message.
5. Follow the bundle's README to validate Compose configuration, start services
   and configure the customer's HTTPS reverse proxy.
6. Choose **Test connection**. Read-only probes must match readiness, published
   runtime metadata and signed target identity before the release is verified.
   Downloading or registering never claims that a runtime is running.
7. Test actual inference, business actions and reindexing from the customer's
   backend. The bundle includes a signed private-access example and identity
   check helper. Then explicitly assign the verified target/release to Engage;
   existing applications are never switched automatically.

Canonical screen:
`/smart-brains/:brainId/updates?panel=customer-hosted`.
This reuses the Smart Brain workspace, not a second deployment editor.

## Credentials And Ownership

- The backend derives customer/tenant ownership from the authorized Brain, not
  submitted headers or imported JSON. A customer-hosted target belongs to one
  exact Brain/customer/tenant and cannot become a shared Platform default.
- Issuance of authority credentials and verification require Brain administrator
  access. Configuration visibility alone does not authorize secret issuance.
- Authority is frozen through the existing target-scoped candidate/release
  snapshots. The destination receives its own issuers, audiences and purpose
  keys; it does not inherit the old runtime's global or target credentials.
- `CUSTOMER_KEY` funding applies only to the validated customer-hosted release
  contract. It is not a generic bypass for managed deployment accounting.
- Required local credentials are names/placeholders only. Values remain on the
  customer host. The archive blocks inline credential dependencies and contains
  per-file integrity hashes, not a claim of a publisher signature.
- Private API calls require the destination backend key plus a short-lived
  signed `rpa1` assertion. Keep both server-side. End-user authentication,
  consent, write confirmation and document visibility retain their configured
  runtime contracts.
- HTTPS probes resolve and pin public DNS, validate TLS, reject redirects and
  private/metadata addresses, bound response sizes/time and avoid credential
  logging. The loopback HTTP exception requires an explicit setting AND a
  local/test Spring profile; staging/production cannot use it.
- A customer controls its own machine and can modify it. Remote readback is
  connection/configuration evidence, not hardware attestation or protection
  against that host's administrator. Revocation cannot erase copied data or
  remove root access to the customer host.

## Operations Boundaries

External targets do not consume LoomAI's two managed-infrastructure slots. They
cannot enter the Coolify apply/restart path. Existing runtime administration
proxies assume trusted managed endpoints and are deliberately not used for
arbitrary customer hosts. Document Knowledge is a separate bounded exception:
Console uses the exact verified target/release, frozen authority and DNS-pinned
HTTPS transport for its declared document endpoints only. General runtime and
connector administration proxies remain unavailable. Use the direct API guide;
do not repoint the Brain's global runtime URL to make legacy Console chat work.

Knowledge supports source discovery, registration/approval, preparation, preview,
indexing/reconciliation, retrieval proof and index removal on a verified external
release. Normal Brain access/delegation, reviewed document audiences, operation
scopes, source ownership and idempotency remain in force. A failed or changed
installation cannot receive document-operation credentials through Console.

Compatible mounted-folder bundles additionally support Console uploads, at most
4 MiB per file. Uploaded files go into a separate persistent `document-uploads`
volume mounted at `/customer-documents/_uploads`; the imported customer folder
remains read-only. A dedicated `documents:upload` scope, allowed dataset/type,
storage bounds and immutable operation receipt are enforced on the runtime.
Uploading neither approves a source nor queues indexing. Follow discovery,
approval, preview and explicit indexing afterward. S3 source credentials remain
read-only: put files in that source using the customer's storage tools, then use
Console discovery/indexing. Old runtime images show upload unavailability rather
than pretending to accept files; install a compatible new bundle first.

Console journey: select the verified customer-hosted destination, open Knowledge
-> Storage & uploads, choose a document and upload it. Use Review and index
documents to discover it, approve its source/audience, inspect extraction and
explicitly index it. Check active evidence, then test chat through the bundle's
signed backend API or an explicitly assigned Engage channel. Console does not
gain a general external chat/admin proxy from enabling document operations.
The selected published version, not a later draft, determines document datasets,
limits and reviewed public audience. Its knowledge source must carry the exact
document dataset handle; publication flags a missing/mismatched handle before
the runtime's scoped-evidence filter would reject it.

The runtime's existing indexing workers consume the durable work queue, perform
document/vector processing and call the configured embedding provider. Their
index lives in the installation's persistent local Lucene storage. The optional
managed source-sync/vectorization runner is a different process for pulling or
reconciling business datasets; document indexing does not require another worker
container in this Compose profile.

Engage discovery uses the exact verified consumer/release endpoint and frozen
destination authority, not the latest draft, original target or shared keys.
Public anonymous access must be explicitly permitted by the published policy and
matching origin. An export is not permission to enable anonymous bootstrap.

Default host planning: at least 2 CPUs and 4 GiB free RAM plus OS/disk overhead;
Linux/amd64 with Docker Compose v2. Container limits and JVM heaps are documented
and overridable locally. No server purchase or resize is part of exporting.

Database/volume backup and schema compatibility are the customer's responsibility.
Never use `docker compose down -v` as an upgrade. Register and verify a new
immutable version before an explicit consumer cutover. Data migration, external
vector providers, offline/air-gapped licensing, HA and managed remote-host
administration are separate features, not implicit guarantees of this bundle.
Each registration receives new target authority. This flow copies configuration
to a new installation; it is not a same-target, state-preserving upgrade service.
Do not attach old encrypted state volumes to new target keys. State continuity
requires a separately qualified migration with compatible encryption keys.

Platform rollback is separate from customer-container rollback. Once external
registrations exist, keep a provider-aware backend (the exporter release or
later): older binaries cannot interpret `CUSTOMER_HOSTED_COMPOSE` records.
A UI-only rollback can retain that backend. Do not undo V249 or delete records
by hand to force an older backend to start; use a reviewed recovery plan.

## API

Base: `/api/deployments/{brainId}/customer-hosted`.

- `POST /preview`: selected version and source artifact; eligibility, blockers,
  required local credential names and excluded data. No keys or host mutation.
- `POST /targets`: name, environment, public HTTPS origin, allowed website
  origins, pinned version/artifact, BYOK confirmation and idempotency operation
  key. Creates an installation-pending target/release, not infrastructure.
- `GET /targets` and `GET /targets/{targetId}`: owned installation state.
- `GET /targets/{targetId}/bundle`: ZIP, no-store, no secret values.
- `POST /targets/{targetId}/credentials` with `{ "confirm": true }`: separate
  administrator-authorized target credential file, no-store and audited.
- `POST /targets/{targetId}/verify`: bounded read-only connection checks;
  records genuine verification, never inference or a business write.

Console document operations reuse
`/api/deployments/{brainId}/targets/{targetId}/releases/{releaseId}/document-knowledge`:
`GET/POST /uploads`, `POST /discover`, `GET/POST /sources`,
`GET /sources/{sourceId}/preview`, `POST /sources/{sourceId}/index` and
`POST /retrieval-proof`, plus the existing preparation/evaluation/reconciliation
commands. Mutations retain their documented idempotency requirements. Console
authenticates the operator and issues only the operation's scoped target
assertion server-side; the browser never receives the runtime's private keys.
The runtime independently checks caller identity, dataset/source audience and
operation scopes. These are not public upload endpoints or a general URL proxy.

## Implementation Owners

- Backend: `deployment/customerhosted`, existing authority snapshots, target
  authorization/visibility, provisioning materializer and Engage assignment.
- UI: `CustomerHostedBrainExport` under `BrainUpdatesPage`, with existing
  environment policy, role checks, auth-scoped caches and download cancellation.
- Database: the pending external installation alone may have no `applied_at`;
  the database constraint retains the existing applied timestamp requirement
  for other release states/providers.
- Runtime: published immutable image; no customer-specific source compilation.

Acceptance: `verification-support/customer-hosted-export/README.md`.
