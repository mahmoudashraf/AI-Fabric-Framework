# 010.83 | Protect LoomAI configuration and rebuild Smart Brains

**Decision draft | 19 December 2026 | Engineering, installation and operations**

Status: on 19 December 2026, the staging Platform and Operations databases
switched to Stockholm RDS. Staging resumed at 08:15 UTC. Encrypted S3 archive
restores passed both before and after cutover. Brain data and vectors remain
on Coolify. Desk and production are unchanged. A native point-in-time restore
to another instance and a complete physical host loss have not been exercised.
The regular staging Console rebuilt a parked customer Brain on a second
destination on the same worker, with fresh runtime, connector and database IDs.
The [production rehearsal](../../../../../../../../infra/platform-database/PRODUCTION.md)
restored the two public schemas in isolation on the existing host. The candidate
applied migrations 250-252, verified restricted database roles, exercised
credential wrapping on temporary rows, started the API and verified Brain
listing and clean restore. This was not a cloud transfer or live deployment.
This document alone does not authorize an AWS order, production rollout or
data move. See the [qualification record](../../../../../../../../infra/platform-database/QUALIFICATION.md).
Extends [010.79, self-hosted installation](010_79_LOOMAI_SELF_HOSTED_PLATFORM_ASSESSMENT_AND_IMPLEMENTATION_PLAN.md).
The [staging cutover](../../../../../../../../verification-support/self-hosted-platform/HETZNER_STAGING_RETIREMENT_2026_12_17.md)
is already complete. This is a database change, not a second server migration.

## 1. Decision in one page

**Protect the instructions for building a Brain outside the server that runs it.**
Use one managed PostgreSQL instance per LoomAI environment. New Frontiers
staging is restricted to Stockholm. Frankfurt is the proposed production
region only, subject to separate approval and a suitable account.
Put Platform and Deployment Operations in separate logical databases with
separate roles, not one RDS instance per Brain. Do not share staging and
production. Keep Brain databases, vector indexes, connector state and local
conversation data on their existing Coolify hosts. Keep Desk on Hetzner.

- For new company installations, recommend **Bring your own PostgreSQL** first.
  RDS is the LoomAI reference deployment, not a prerequisite or an automatic
  purchase. Preserve a deliberate **Local PostgreSQL** choice for a single-server
  evaluation, offline network or customer policy. Do not convert existing installs.
- Start with an **off-host recovery drill and local implementation**, then
  qualify staging. Do not move production just because the staging API boots.
  Require a restore, a replacement-host exercise and an acceptable latency report.
- Approved staging estimate: **$19.53/month plus usage in Stockholm** for
  the restricted pilot. For comparison only, the original Frankfurt estimates
  were **$22.07/month** with restricted ingress or **$62.22** with a dedicated
  AWS VPN. Both environments on restricted Single-AZ endpoints: **$57.28/month**.
  Preferred customer-serving setup with private links and a production standby:
  **$167.33/month** if both VPNs must be purchased. See [costs](#3-aws-cost-before-approval).
- For now, keep production unchanged until the pilot proves the benefit. Use
  a private connection for production by default. A standby shortens outages;
  it is not a backup. The inexpensive pilot is a choice, not a permission to
  expose a database.

**What success means:** lose a Coolify worker, install its replacement, pick
the affected Brain in Console, select its last verified release, reconnect the
approved resources, rebuild search and verify access before re-opening traffic.
No manual recreation of prompts or actions. No copying conversations. No
replaying customer requests. This is a proposed recovery capability, not a
claim that today's Apply button can recover a missing server.

## 2. Evidence and boundaries

### Read-only observations, 19 December 2026 UTC

These are database sizes, not disk capacity, growth projections or customer
counts. Measurements used PostgreSQL catalogues and aggregates only.

| Current service | PostgreSQL | Database size | User tables | Connections observed |
|---|---|---:|---:|---:|
| one.com staging Platform | 18.6 | 78 MB | 166 | 11 |
| one.com staging Operations / monitor | 16.15 | 41 MB | 14 | 6 |
| Production Platform, whole logical database | 18.3 | 117 MB | 233 | 21 |
| Production Deployment Operations | 18.3 | 115 MB | 14 | 6 |

The approximate footprints are 119 MB and 232 MB before filtering. Connections
include inspection and idle sessions, not peaks. All four sources reported
`plpgsql` only and zero large objects. Both Platform `public` migration histories
showed 248 entries, latest V249, no failed entries. This does not establish
checksum parity with each other or the latest repository image. Collect per-source
checksums and use the running release at the time of migration.

**Production exception:** the production Platform database contains 166 tables
in `public` and 67 in another schema with its own migration history. The latter
includes conversation control, specialist execution and provider budget tables.
Staging Platform has only the 166 public tables. Do **not** use a whole-database
dump to seed cloud production. Identify the second schema's actual writer,
runtime and charging responsibility, including whether it still serves requests.
Do not move, drop or repoint it. If it is active, keep its existing local database
and connection alive after Platform leaves. If shared credentials or search paths
prevent separation, stop and split those dependencies locally first. No server
or storage savings assumed.

| Boundary | Authoritative location after the change | Loss and recovery |
|---|---|---|
| Accounts, workspace roles, grants, entitlements, Kits, drafts, saved versions, releases, approvals, ownership, app/domain assignments, integration settings, Platform budgets and audit | Platform PostgreSQL on RDS | Restore or reconnect; preserve IDs, mappings and history. No new workspace or re-import for an ordinary server move. |
| Deployment lifecycle, allocations, command outcomes, monitoring and host records | Operations database on the same environment's RDS, separate credentials | Preserve outstanding outcomes and reconcile locks. Optional in independent installations without Operations. |
| Signing and encryption roots, secret decryption material, install identity, registry trust, configuration outside SQL | Separate protected recovery package and customer-controlled key custody | Required even with a perfect SQL backup. Validate by decrypting a test value without displaying it. |
| Brain SQL/H2 state, chat history, connector data, vector and text indexes | Current Coolify host or existing customer-owned service | No new AWS copy. Conversations may be lost. Rebuild derived indexes only from available, approved originals. |
| Brain-local spending, write receipts, queued jobs, review decisions and synchronization checkpoints | Keep local; protect separately from disposable chat where needed | Never infer unused funds, retry a write or resume a cursor on missing evidence. Fence until independently reconciled. |
| Original source documents and business records | Existing authorized S3, customer sources or explicitly retained on-premises originals | Record source/version manifest, permissions and recovery owner. A local-only upload lost with its disk cannot be reindexed. |
| Coolify controller database, Redis, worker keys, proxy, local volumes | Remain local | Restore from a separately protected local-controller backup or register a clean controller and issue new scoped bindings. Not an RDS dependency. |
| Desk and external identity provider | Existing hosted services | Keep Desk on Hetzner. Verify callbacks and sign-in, no Desk database move or identity duplication. |

A Platform row can contain support context, assistant inputs or attachment
metadata. Classify columns and JSON, not just table prefixes. Only approved
control data goes to RDS or its backups. If a required table embeds user content
outside the agreed boundary, separate its storage or get an explicit decision
before exporting; do not silently remove rows. The existing installer's
[document paths](../../../../../../../../infra/self-hosted/README.md) include host imports and
`/app/document-sources/_uploads`. A copy of the installer folder alone is not
a document backup. Keep original content on premises when required; use
another on-premises copy for local-only sources. No new cloud document migration.

## 3. AWS cost before approval

USD on-demand, 730 hours/month, before VAT, FX, discounts, free tier and
support plans. Incremental AWS estimate only. No credit for reducing current
hosting costs. No Brain storage, vector service, AI usage, new app servers,
NAT gateway, proxy, load balancer or third RDS instance included.

**Region check.** Five new TCP connections per host and region to each public
AWS RDS management endpoint, median connect time less DNS, in milliseconds:

| Source | Frankfurt | London | Stockholm |
|---|---:|---:|---:|
| one.com staging | 9.1 | 19.2 | 30.5 |
| Production API host | 4.7 | 15.4 | 26.8 |

This ranks candidates, not database query performance or residency approval.
Stockholm's comparable database-only totals were $40.57 Single-AZ or $66.33
with a production standby. Prefer Frankfurt for these hosts subject to
organizational residency approval and real transaction measurements. Chatty
SQL may add multiple round trips to one Console screen.

### Database only, Frankfurt

| Workload | Size and availability | Hourly | Compute/month | 20 GiB gp3/month | Total/month |
|---|---|---:|---:|---:|---:|
| Staging starting point | db.t4g.micro, Single-AZ | $0.019 | $13.87 | $2.74 | **$16.61** |
| Staging fallback or pilot production | db.t4g.small, Single-AZ | $0.037 | $27.01 | $2.74 | **$29.75** |
| Recommended production with customers | db.t4g.small, Multi-AZ, one standby | $0.074 | $54.02 | $5.48 | **$59.50** |
| Production if memory tests require it | db.t4g.medium, Multi-AZ, one standby | $0.149 | $108.77 | $5.48 | **$114.25** |

Database-only combined: **$46.36** pilot or **$76.11** with production standby.
Rates for a standby already include both nodes; gp3 is $0.137 or $0.274 per
GB-month respectively. Use baseline gp3, not provisioned extra IOPS. Sizes
are candidates, not a guarantee that 1 GiB RAM will suffice on staging.
Do not consolidate both environments onto one instance to save a few dollars.

### What the complete bill looks like

The VPSs are outside AWS. Private RDS needs a working private route; putting
the DB in a VPC does not create that route. No free private link was verified.

| Monthly scenario | Staging | Production | Both |
|---|---:|---:|---:|
| Existing private routes, no new route charge, both Single-AZ (conditional floor) | $18.42 | $31.56 | $49.98 |
| Pilot: two Single-AZ, restricted public endpoints | $22.07 | $35.21 | **$57.28** |
| Private paid VPN per environment, both Single-AZ | $62.22 | $75.36 | $137.58 |
| Restricted staging, private production with standby and VPN | $22.07 | $105.11 | $127.18 |
| Private paid VPN per environment, production standby | $62.22 | $105.11 | **$167.33** |
| Existing private routes, production standby (conditional floor) | $18.42 | $61.31 | $79.73 |

**Revised production pilot proposal (not an order).** Keeping the actual
Stockholm staging estimate of $19.53, the Frankfurt private Single-AZ
option with a small dedicated gateway is estimated at **$39.48/month for
production, $59.01/month combined**, plus variable usage. This avoids the
managed VPN charge and standby, not the 35-day recovery requirement.
The single gateway and database are failure points. The optional database
configuration was tested offline; the gateway still needs qualification.
See [rates and controls](../../../../../../../../infra/aws/platform-database/README.md#lower-cost-estimate-19-december-2026).

Reproducible monthly calculation per environment:

- Database = hourly price x 730 + gp3 price x 20. No per-Brain fee in this model.
- Allow $1.81 in baseline extras: three Secrets Manager secrets (master,
  Platform and Operations) x $0.40, 1,000 API calls at $0.05/10,000,
  five standard alarm metrics x $0.10, 4 GB S3 Standard of **encrypted control
  backups only** x $0.0245, 1,000 writes at $0.0054/1,000 and 1,000 reads at
  $0.0043/10,000. These are modeling inputs, not measured monthly retention.
  Use an existing independent recovery vault for encryption roots. Additional
  secrets, customer-managed KMS keys, notifications, logs and monitoring extra.
- Restricted pilot = one in-use IPv4 x $0.005/hour = $3.65. This is still a
  publicly addressed database even with filtering. Require stable, verified
  egress IPs, exact /32 rules, host-level container egress controls, TLS and
  separate permission. Never use broad ingress or automatic fallback to public.
- Private = one standard Site-to-Site VPN to a virtual private gateway per
  environment, $0.05/hour plus two tunnel IPs at $0.005/hour each = $43.80.
  Assumes existing compatible customer gateways or IPsec on the existing VPS,
  no Transit Gateway, accelerated VPN or paid gateway appliance. Check routing,
  DNS, overlapping subnets, tunnel failover and gateway costs before ordering.
- Variable use excluded from baseline: 50 GB of **billable** outbound data at
  $0.09/GB adds $4.50; 10 GB-month beyond backup allowance at $0.103 adds
  $1.03; 10 surplus burst vCPU-hours at $0.075 add $0.75. More gp3 storage,
  archive versions, cross-region copies and retained snapshots add charges.
  No assumption that a shared account's free transfer allowance is available.
- One 24-hour extra restore instance per environment at the same sizes would
  add about **$1.52** combined for Single-AZ or **$2.50** with production
  standby, database only, reusing connectivity. An isolated local Docker
  rehearsal has no new AWS charge. Do not retain a forgotten test instance.

### Stockholm comparison for New Frontiers

The project's selected region is Stockholm. Under the same restricted staging
assumptions, 730 hours at $0.016 plus 20 GiB at $0.120 totals $14.08 for
PostgreSQL. With one IPv4, three secrets, five alarms, 4 GB of archives
and the same request counts, the estimate is **$19.53/month plus usage**
(19 December 2026). See Stockholm RDS below, plus the regional price files
for [VPC](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/20261214171413/eu-north-1/index.json),
[Secrets Manager](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSSecretsManager/20261210175428/eu-north-1/index.json),
[CloudWatch](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonCloudWatch/20261217171758/eu-north-1/index.json)
and [S3](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonS3/20261214230727/eu-north-1/index.json).
The owner approved Stockholm for staging only on 19 December. Test login, list and
draft-save latency before cutover, as the one.com network probe was slower.

### Rate evidence and pricing gate

Read on 19 December 2026 from [AWS public price files](https://docs.aws.amazon.com/awsaccountbilling/latest/aboutv2/using-the-aws-price-list-bulk-api-fetching-price-list-files-manually.html).
Use OnDemand regular PostgreSQL InstanceUsage / Multi-AZUsage, not unused
reservations or the three-node cluster. Sources:

- [Frankfurt RDS](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonRDS/20261218175724/eu-central-1/index.json)
  and [Stockholm RDS](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonRDS/20261218175724/eu-north-1/index.json),
  [RDS pricing](https://aws.amazon.com/rds/postgresql/pricing/),
  [storage limits](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/CHAP_Storage.html).
- [Frankfurt VPC rates](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/20261214171413/eu-central-1/index.json),
  [VPN pricing](https://aws.amazon.com/vpn/pricing/), [public addresses](https://aws.amazon.com/vpc/pricing/),
  [connectivity options](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_VPC.Scenarios.html).
- Frankfurt [Secrets Manager](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSSecretsManager/20261210175428/eu-central-1/index.json),
  [CloudWatch](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonCloudWatch/20261217171758/eu-central-1/index.json),
  [S3](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonS3/20261214230727/eu-central-1/index.json)
  and [bandwidth](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSDataTransfer/20261216201215/eu-central-1/index.json).

The Stockholm session confirmed PostgreSQL 18.6 on db.t4g.micro with encrypted
20 GiB gp3. No account-specific discounts were assumed. Refresh the
[AWS Pricing Calculator](https://calculator.aws/),
check the [regional orderable options](https://docs.aws.amazon.com/cli/latest/reference/rds/describe-orderable-db-instance-options.html)
for a supported [PostgreSQL 18 minor](https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/postgresql-versions.html)
at least as recent as the source, class, storage, AZs, standby and quota.
A price SKU does not prove a version is available. Stop and reprice if the
class is unavailable, the network costs differ or the instance is too small.
Require approval for the actual service, region, network exposure and cost.

## 4. Implementation sequence

| Order | Deliverable | Owner | Exit gate |
|---|---|---|---|
| 0 | Inventory, source classification, encrypted off-host recovery exercise | Operations + security | Restore the present control plane in isolation without any original server file except the approved recovery kit. |
| 1 | Database contract and self-installer, local Docker matrix | Installer + backend | Fresh external and local installs, attach, backup, upgrade and rollback all pass. No AWS purchase. |
| 2 | Reusable infrastructure modules, service cutover scripts and pricing review | Infra | Plans validated without applying. Region, egress, costs and approval recorded separately per environment. |
| 3 | Staging Platform, then staging Operations | Operations | Staging restore, latency, role separation, outage and customer tests pass. |
| 4 | Replacement worker and Brain recovery workflow | Deployment team | Prove rebuild on a blank worker, including lost local data, before promising portability. |
| 5 | Production Platform, then production Operations | Release owner | New backups restored, release and access parity, rollback rehearsal and measured cost accepted. |

Steps 1 and 2 can proceed together once the data boundary is agreed. Keep
the RDS move, the Brain recovery product release and any future runtime data
migration independently reversible. No AI framework or routing change is
required to change the Platform database. Any new runtime persistence contract
is a separate decision.

### 0. Protect what exists before doing anything else

1. Inventory each writer using database, role, schema, grants and service
   identity, not just database/container name. Include scheduled jobs, Ops,
   admin tools, renewal jobs, callbacks, legacy runtimes and all schema
   dependencies (extensions, functions, views, sequences, triggers, grants,
   search paths, foreign tables and large objects). Map which services start
   automatically. Record 24-72 hours of peak connections, pool queues, memory,
   database growth, WAL, query timings and network volumes across a busy cycle.
2. Produce an explicit, versioned export manifest per service. Classify every
   object as migrate, stay local or blocker, including future write paths.
   Unexpected objects or dependencies stop the export. Validate the migration
   history of the **right schema** and all foreign keys. Schema selections
   [do not automatically include dependent objects](https://www.postgresql.org/docs/18/app-pgdump.html).
   Do not rely on a name filter or delete rows to make the checks pass.
3. Back up approved Platform and Operations schemas separately with compatible
   PostgreSQL tools. Capture installation ID, service configuration, trusted
   public keys, exact image digests, required signed manifests, auth issuer,
   routes, callback/allowlist inventory and controller recovery procedure.
   Identify every secret reference, encryption key ID, version and rotation
   owner. Store decryption material apart from encrypted backups. A new random
   installation key cannot read existing encrypted secrets.
4. Encrypt before leaving the source. Keep at least one independent, recoverable
   copy off the affected host, with restricted deletion and separate recovery
   credentials. Archive only the approved control records to AWS. Keep controller
   dumps, local originals and any Brain safety backups in their designated
   on-premises recovery domain. No raw dumps in Git, CI logs or support evidence.
5. Restore in an isolated network with external calls, deployment, billing,
   notifications, schedulers and all write integrations disabled. Verify owner
   membership, saved versions, assignments, grants and a synthetic encrypted
   secret. Record restore time and a signed pass/fail report, not the values.

### 1. Self-installation contract

The [Platform API](../../../../../../../../Platfrom/backend/src/main/resources/application.yml)
already accepts `PLATFORM_DB_URL` and separate credentials. The
[Operations service](../../../../../../../../product-services/deployment-operations-service/src/main/resources/application.yml)
has its own `DEPLOYMENT_OPERATIONS_JDBC_*` settings. Do not use the
customer's Brain storage binding as either connection.

Implemented **v2** installation configuration excerpt for a new installation
(not an upgrade of an already published installer):

```json
{
  "schemaVersion": 2,
  "mode": "server",
  "platformDatabase": {
    "mode": "external-postgres",
    "operation": "initialize-empty",
    "host": "postgres.company.example",
    "port": 5432,
    "database": "loomai_platform",
    "appRole": "loomai_platform_app",
    "passwordFile": "/run/loomai-private/platform-db-password",
    "migrationRole": "loomai_migrator",
    "migrationPasswordFile": "/run/loomai-private/migration-db-password",
    "tls": { "mode": "verify-full", "caFile": "/run/loomai-private/postgres-ca.pem" }
  }
}
```

- For new server installs, show external PostgreSQL as the recommended first
  option. Missing details must stop unattended installation with an actionable
  error. Explicit `local-postgres` is still supported. Lab default stays local.
  Read old v1 manifests as local; an upgrade cannot change the selected mode.
  A database move is an explicit, separately rehearsed operation.
- `initialize-empty` requires a dedicated empty database with an authorized
  one-time migration role. Create schema and bootstrap the owner exactly once,
  record installation and environment identity. `attach-existing` requires the
  matching recovery identity, migration history, keys and owner checks. Never
  reseed templates, recreate the first admin, rotate keys, generate a new
  installation ID or rerun a customer enrollment on attach.
- Use a read-only preflight before installation. Verify DNS, allowed endpoint,
  server certificate and hostname, PostgreSQL version, encoding/collations,
  available connections, transaction permissions and backup ownership.
  Require [verified TLS](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/PostgreSQL.Concepts.General.SSL.html)
  for external mode. Build connection strings from validated fields; do not
  accept injected JDBC parameters, cleartext passwords or secret-bearing URLs.
  Test a privileged setup step only against the authorized target.
- Store passwords as restricted files or references. Use a protected adapter
  for the existing application credential interface. Mount exactly the
  required CA and service credentials; no master credentials in the API,
  Console, worker or customer Brain. Verify file ownership and permissions,
  supported path handling from the ephemeral installer and rotation on restart.
- The same signed release must operate without AWS SDK, AWS account or IAM
  credentials on a customer host. Require a reachable PostgreSQL endpoint,
  not a particular vendor. Preserve existing self-hosted unlimited environment
  policy, local identities, same-server Coolify and optional Engage. Do not
  introduce Desk or Operations as mandatory installation dependencies.

| Existing area | Required change |
|---|---|
| [Configuration and identity](../../../../../../../../infra/self-hosted/lib.mjs), examples, launcher and installer image | Validate v1/v2, persist only safe mode and identity metadata, require recovery material for attach, generate local DB files only when needed. Add external example and dry-run checks. |
| [Compose](../../../../../../../../infra/self-hosted/compose.yaml) | Split local Platform DB service, volume and API health dependency into a local-only override. External mode must start without that service or a hidden fallback. Keep Coolify PostgreSQL, Redis, vector profiles and Brain database provisioning unchanged. |
| [Release verification](../../../../../../../../infra/self-hosted/distribution.mjs), release descriptor, publisher and package | Condition service inventory and image pulls on mode. Sign both layouts and pin database client tools by digest. The local PG16 image cannot dump a PG18 server. Keep existing release validation for v1; do not silently change an existing signed bundle. |
| [Checkpoints](../../../../../../../../infra/self-hosted/checkpoint.mjs) and [maintenance](../../../../../../../../infra/self-hosted/maintenance.mjs) | Introduce local/external adapters for identity, schema, size, dump, scratch restore and validation. Use a temporary digest-pinned client on a restricted network for external PG. Retain local controller backup separately. Never restore a test over the connected database. |
| [Release instructions](../../../../../../../../infra/self-hosted/RELEASES.md) and [customer installation guide](../../../../../../../../Final_Documentation/External_User_Guides/LOOMAI_SELF_HOSTED_INSTALLATION_GUIDE.md) | Document local vs external, roles, CA rotation, firewall, maintenance, volume ownership, recovery-kit export, lost-server attach, cloud costs and rollback limits. State who operates backups and how to demonstrate restore. |

Keep `backup`, `test-restore`, `upgrade`, `rollback` and `recover` usable in
both modes. Split the existing checkpoint that copies installation files:
the database archive must not travel with its decrypting key. Add explicit
preflight, migration and recovery commands with dry run, target confirmation
and operation IDs. Reject wrong environment, wrong owner, nonempty initialize
and mixed installation state. Rollback of application images must respect the
signed same-schema contract. Never roll back persistent configuration as a
side effect of rolling back a container.

### 2. Infrastructure as code and hosted application wiring

Use the existing Terraform conventions, but keep the new database lifecycle
**independent** of [Hetzner provisioning](../../../../../../../../infra/coolify/hetzner/README.md)
and [worker onboarding](../../../../../../../../infra/coolify/deployment-host/README.md). A
worker rebuild must not destroy or replace an RDS instance.

Implemented layout (one control module per environment, separate state):

```text
infra/aws/platform-database/
  modules/control/network.tf     existing private routing or restricted staging pilot
  modules/control/database.tf    instance, parameter group and secret containers
  modules/control/recovery.tf    private backup destination, encryption and lifecycle
  modules/control/monitoring.tf  alarms, events, budget and ownership tags
  environments/staging/      separate state, account guard and limits
  environments/production/   separate state, account guard and approvals
  modules/control/tests/     credential-free policy checks
infra/platform-database/
  catalog/                   reviewed per-service ownership manifests
  tools/                     inventory, role setup, frozen copy and comparison
  README.md                  rehearsal, cutover gates and recovery constraints
```

1. **State and access.** Pin providers and lock file. Separate protected,
   encrypted, versioned remote state and locks per environment. Use short-lived
   CI identities, expected account/region checks and separate apply approvals.
   Keep state access narrower than operator access. No secret values in
   configuration, outputs or plans; use RDS-managed master credentials and
   external secret population. Treat VPN configuration and state as sensitive;
   use a supported managed secret mechanism or provision tunnel secrets outside
   Terraform. Do not output connection strings containing credentials.
2. **Network.** Separate environment networks and routing. Use a DB subnet
   group across at least two AZs, private by default. Permit only authorized
   API, Operations, backup and migration paths to PostgreSQL. No inbound
   access for public clients, browser apps, Desk, Brains or Coolify jobs.
   Enforce container boundaries on the VPS as well: multiple containers may
   share the same NAT address. If a restricted pilot is approved, use a separate
   explicit plan with exact egress IPs and appropriate internet routes, not a
   permissive flag on production. Prove rejection from a worker and a foreign
   host. Never carry production credentials through staging.
   The one.com API currently joins only internal Docker networks. Do not
   attach it to the shared internet-facing network just to reach RDS.
   Rehearse a private TCP forwarder on a separate, API-only internal network
   with the exact RDS hostname as its network alias. Resolve the upstream
   via independent AWS DNS, not the local alias. Allow only that hostname
   on port 5432, handle DNS changes, publish no ports and terminate no TLS.
   Keep the actual RDS DNS name and regional CA in the application with
   `verify-full`. Re-test wrong-host failure, loss of the forwarder, worker
   denial and API reconnection before introducing credentials. Test Operations
   separately; its current network can already reach the AWS endpoint.
3. **Database.** Use encrypted storage and backups, force SSL, no major upgrades
   automatically, reviewed maintenance/minor-patch windows, 20 GiB gp3 initially,
   no unapproved autoscaling. Parameterize class, storage, standby and retention.
   Protect deletion with RDS deletion protection and Terraform `prevent_destroy`;
   require a final snapshot and reviewed manual decommission. Deny surprise
   replacements and broader network exposure in CI.
4. **Service roles.** Create separate Platform and Operations databases,
   non-login owners, tightly scoped runtime roles and one-time migration roles.
   Revoke unwanted default CONNECT/CREATE and cross-service privileges.
   Restore ownership explicitly rather than importing source superuser ACLs.
   Set explicit schema search paths. Use a controlled migration job at release;
   leave automatic Flyway off for runtime roles once migrations are run.
   Verify JPA and Flyway checksums; do not baseline over differences.
5. **Backups and monitoring.** Target 7 days automated recovery in staging,
   35 in production plus independently encrypted, versioned nightly logical
   backups and pre-change checkpoints. Set retention and deletion protection
   for the off-host archive; never include runtime schemas. Test PITR regularly.
   On 19 December New Frontiers rejected seven-day RDS retention. The owner
   subsequently approved one day of point-in-time recovery plus separately
   encrypted nightly archives protected for seven days on this staging
   installation only. Verify restored contents, not just bucket settings.
   Alarm on free storage, memory, connections, CPU credits and CPU; route
   events for failures, maintenance and backup health. Track query latency,
   restore age, VPN health, replication/failover and spend. Budget warnings
   at 80% and 100% of the approved estimate are alerts, not spending caps.
6. **Hosted wiring.** Update [staging service definitions](../../../../../../../../infra/staging-candidate/stage-next.yaml),
   [monitoring](../../../../../../../../infra/staging-candidate/monitoring.yaml),
   [pair checks](../../../../../../../../infra/staging-candidate/stage-pair.py),
   [startup](../../../../../../../../infra/staging-candidate/stage-next.sh) and the
   [writer backup](../../../../../../../../infra/staging-candidate/backup-staging-writer.sh).
   Audit current release, allowance, identity and Support tooling for hardcoded
   container/URL assumptions. Replace local assertions with equally strict
   checks against an approved environment descriptor, not arbitrary hosts.
   Keep historical scratch tools isolated and unable to touch RDS. Production
   uses the existing hosted API and Operations release settings, not the
   single-company installer. Preserve all auth, callback and deployment checks.
7. **CI gates.** Format, validate, lock, run credential-free plan tests and
   verify a second plan has no drift. Negative tests: wrong account, shared
   state, public default, broad CIDR, two writers, unencrypted backups, secret
   outputs, deletion, version downgrade and automatic resize. Publish only a
   redacted change summary and a refreshed price for manual approval.

## 5. Migration runbook: staging, then production

Run this independently for each environment. Do not combine a database move
with a framework change, new application release, DNS cutover, provider-key
rotation or Brain replacement. Ship compatible tooling and rehearse first.

### A. Rehearse before stopping anything

1. Pin running services and exact schema versions. Build the protected
   inventory and recovery kit. Create the environment's approved target only
   after the pricing gate. Test name resolution, TLS, routing, certificate
   rotation and both permitted and rejected connections. Verify neither the
   API nor Ops role can read the other's database.
2. Perform a logical restore into an empty scratch target using reviewed
   [pg_dump](https://www.postgresql.org/docs/18/app-pgdump.html) custom-format
   archives and `pg_restore --exit-on-error`. Pin a compatible client at least
   as new as the server. Test the staging Operations 16-to-18 path separately.
   Check locale, sort behavior, default privileges, sequence ownership and
   identity values, constraint validation, extensions and service roles.
   No physical volume copy or superuser-dependent scripts. Run ANALYZE.
3. Compare expected objects, counts, deterministic digests of critical rows,
   ownership, schema fingerprints, active draft and release pointers, encrypted
   references, grants, budgets, pending operations and app bindings. Prove
   non-Platform schemas, chat payloads and vector data are absent from AWS.
   Record only redacted counts, checksums and timings.
4. Start the same pinned API in read-only mode against the rehearsal database.
   Block jobs and outbound effects even if the copy contains valid credentials.
   Measure real database round trips and end-to-end timings for login, Brain
   list, draft open/save on an isolated synthetic workspace, release review,
   and Operations polling. Use a separate writable sandbox for save tests.
5. Restore an RDS backup to a **different** isolated instance and verify the
   recovered endpoint, permissions, encryption roots and data. Demonstrate loss
   of connectivity, retries, restart and, where applicable, standby failover.
   Destroy only approved scratch resources after evidence is recorded.

### B. Cut over with one writer

- Announce the maintenance window. Drain mutations, webhooks, assignments,
  deployments, uploads, scheduled work and Operations commands. Capture the
  final writer set and pending outcomes; pause retries and handle callbacks
  with an explicit retry or maintenance response, never a false success.
  Do not stop running Brains or Desk by default.
- Fence **only** the source Platform and Operations writers. Verify no hidden
  connections can still write, including timers and old containers. Never
  lock the other production schema out of its local runtime. When accounts
  are shared, split the roles before proceeding.
- Take final encrypted exports from the frozen state. Keep an immutable
  rollback copy. Restore, verify and compare against that exact capture.
  Use the same approved release. For separate service windows, leave the
  other service on its verified source and keep cross-service commands
  quiesced until reconciliation. Never dual-write.
- Change Platform connection references only; test read-only availability,
  authorization, identity and config parity. Verify the active connection
  reaches the intended instance and schema. Switch Operations separately,
  repeating these checks. Record the first accepted write on each database.
- Admit a controlled canary, test one reversible draft update and a normal
  lifecycle operation. Check read-back after restart. Reconnect callback
  processing and schedulers one at a time. Resume traffic and monitor. Do
  not claim new AI calls, paid tests or external ticket writes unless
  separately authorized for the test window.

### C. Stop or roll back

| Observation | Required response |
|---|---|
| Wrong environment, missing secret, ownership mismatch, unapproved data or ambiguous pending operation | Stop with writes disabled. Resolve the discrepancy or stay on the old source. No emergency permission expansion. |
| Failure before the first target write | Fence the target, verify the old source still matches the final capture, restore the old connection reference and start one writer. |
| Failure after a target write | Fence both. Treat the newest accepted state as authoritative. Prefer repair forward. Otherwise export the new state back to a compatible, separately restored source, reconcile changes and external receipts, then reopen one writer. Never switch to a stale snapshot. |
| RDS outage | Temporary maintenance for affected configuration and operations. No automatic empty local fallback, blind retry of external writes or unlimited spending. Test existing Brain behavior separately. |
| Corrupt data, host healthy | [Point-in-time restore](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/USER_PIT.html) to a new restricted endpoint. Validate both logical databases and reconcile post-restore actions. If only one database is damaged, restore that one selectively rather than rewinding the other service. |

A logical upgrade from 16 to 18 is not a reversible binary move. For staging
Operations, prepare a local PG18 fallback if post-write reverse restore to
16 is not demonstrated. Apply equivalent checks to any later service upgrade.

### D. Release gates

- **Staging:** observe at least 48 hours including a restart and scheduled
  backup, complete the blank-host exercise below, and compare to a pre-move
  baseline. Verify Console, Engage and Partner sign-in, workspace isolation,
  draft/edit/review, domain and standalone app routing, Support's approved
  document sources and two assigned agents, both Build with AI modes, correct
  denial of unsigned Desk callbacks and actual delivery of a synthetic signed
  handoff to the unchanged Hetzner Desk. Keep intentionally offline apps off.
- **Production:** separate sign-off after staging and a production-shaped
  restore. Confirm the additional schema's writer and location are unchanged.
  Never test with a real customer's account or live business action. Use an
  isolated authorized test identity. Repeat security, release and restore gates.
- **Proposed thresholds:** no missing approved rows or changed owner/permissions,
  no unauthorized content in cloud storage, no accidental action, no connection
  exhaustion. Compare matched workload p95 on core non-AI calls; investigate
  any regression above 20% or 150 ms and block unexplained regressions. Require
  at least 30% peak connection headroom, stable free memory and no sustained
  burst-credit depletion. Count old and new replicas during upgrades. Tune
  pooling/queries first and seek approval before paying for a larger class.
- **Recovery targets to measure, not promises:** planned cutover loses zero
  committed writes. Target at most five minutes of database loss when using
  RDS point-in-time recovery, 60 minutes to restore control services and two
  hours to recover a small test Brain, measuring indexing separately. Record
  actual latest restorable time and drill results. Nightly independent backup
  alone may lose up to a day. Regional outage tolerance requires a separate
  design; Multi-AZ does not provide it.
- **Retirement:** review logs and actual bill at 24 hours and seven days.
  Retain local control data read-only for an agreed rollback period (propose
  14 days), then require a separate removal approval. Keep any shared local
  PostgreSQL service serving a Brain even after the Platform database moves.
  Never remove Desk, Coolify stores or worker volumes as cleanup.

## 6. Systematic server and Brain recovery

### Choose the correct operation

| Failure | First response |
|---|---|
| API host lost, worker and controller healthy | Install the same signed application, recover keys and identity, attach the existing external database, fence the old API, validate routes and reconnect. Do not redeploy healthy Brains. |
| Brain container stopped, its storage intact | Verify the existing resource identity, restart or reapply the same verified version using existing controls. Do not make a second Brain or discard its volume. |
| Controller lost, worker intact | Restore controller state or re-register the worker after proof of ownership. Reconcile live IDs and routes before allocating anything. |
| Worker volume lost or moving to a different server | Use the explicit replacement operation below. Apply never silently takes over an unknown app. |
| Everything on the host lost | Recover Platform first, then controller and approved workers, then only the selected previously serving Brains. Keep paused, archived and unverified drafts offline. |
| Moving to an independent company's installation | Continue to use reviewed export/import and fresh credentials. Do not attach another installation's Platform database. |

### Product work required

**19 December checkpoint.** Console now has a staging-only, operator-reviewed
Rebuild Smart Brain action for a separate managed destination. It uses
the normal Apply and document binding paths. The live one.com exercise
used the independent operator entry with the same dialog, restored the
approved Support release in isolation, checked a cited answer and removed
the temporary copy. Separately, on the regular staging Console, a restricted
staff session rebuilt the published v1 of the parked customer Brain. It
passed release verification, one private chat and a stored history check;
the replacement was parked without deleting its resources. This release
had no approved document selections. It did not test permanent reindexing.
Neither exercise changed traffic. Physical fencing, reauthorizing integrations, validation of
the resulting public experience and switching traffic remain operator gates.
See [qualification](../../../../../../../../infra/platform-database/QUALIFICATION.md#console-triggered-staging-rebuild)
and [operator instructions](../../../../../../../../infra/platform-database/README.md#console-recovery).

[DeploymentService](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentService.java)
already has version apply and authorization checks. The
[Coolify provider](../../../../../../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java)
expects existing resource references to reconcile. A missing resource is
not proof that ownership can be transferred. Preserve those protections.
Use the existing version, approval and deployment services, not a parallel
deployment engine or a new Brain ID.

1. **Preview recovery.** Show an operator-only `Recover on another server`
   action under the existing Brain's management area. A read-only plan names
   the workspace, environment, last verified applied version, original and
   proposed destination, serving status, expected loss, sources to reindex,
   outstanding commands, cost/slot check and the exact permissions that need
   renewal. Keep a newer draft and any published-but-never-applied version intact.
2. **Capture desired state.** Reuse immutable version records and secret
   references. Add only missing recovery metadata: verified release and image
   digest, matching connector/runtime assets, identity and routing requirements,
   original source manifests, readiness checks, and which workloads should
   resume. Verify the signed artifacts are retained outside the old server.
   Missing artifacts or unsupported versions require separate qualification.
3. **Authorize replacement.** Require same owner and environment, permitted
   destination, actual Apply entitlement, fresh scoped approvals and capacity.
   Respect staging-only restrictions and the customer's deployment quota.
   Expire the preview on any relevant change. Use an audited replacement
   lease only where explicitly allowed, never a permanent extra slot. Block
   unknown ownership or missing source access.
4. **Fence then create.** Disable old serving routes, background jobs and
   outgoing write authority, or prove the old host cannot return. Record the
   old generation and receipts. Under a single operation ID provision fresh
   resources in Coolify, with new resource IDs and local volumes. Persist
   state between steps; retries must not deploy twice. Do not erase existing
   bindings to get past a failed identity check.
5. **Rebind, do not clone secrets.** Reissue target-specific keys and signed
   callback trust. Resolve approved model connections and read-only storage
   scope. Re-check release, allowed origins, external API host authorization,
   Engage domain, Desk assignments, assistant and support bindings. A changed
   trust boundary requires approval rather than copying a credential.
6. **Recover knowledge.** Rebuild the correct tenant's empty index from the
   exact approved source versions, using the recorded embedding model,
   dimensions, chunking and filters. Reconcile live business data through its
   authorized read/sync path. Do not treat historical indexing status as proof
   of restored data. Show missing local originals and a re-upload path.
   Compare source manifests, query a known fact, check citation and deny a
   cross-tenant query. Reindexing time and model costs need a separate budget.
7. **Prove then switch.** Test fresh authenticated chat, authorized reads,
   negative identity checks and integration callbacks before changing the
   stable route. Record the new verified release binding and retire the old
   generation only after checks. A failed recovery remains isolated with a
   reason and a safe resume point. If the original survives, return traffic
   only after fencing the replacement and reconciling accepted effects.

Suggested durable operation record: installation/environment, deployment,
source release, requested destination, expected generation, actor and approval
IDs, idempotency key, stage, lease expiry, redacted evidence, timestamps and
outcome. Never store a transcript, raw key or vector in that record.

### What can safely be lost

Conversations and regenerated indexes are not equivalent to money or executed
actions. The runtime's [budget configuration](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/budget/RuntimeProviderBudgetLedgerConfiguration.java)
and [worker journal](../../../../../../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/worker/WorkerJournal.java)
illustrate local dependencies. Test local SQL and H2 loss explicitly:

- Start a fresh conversation; mark earlier history unavailable. Do not claim
  old Support sessions or action drafts have been restored.
- For unknown provider spend, fail closed for new paid calls. Compare Platform
  grants, available provider usage and the last trusted ledger. Require an
  explicit new or reconciled allowance; do not recreate the full old budget.
- For an ambiguous business action, never replay it. Check the receiver using
  its idempotency key or require an operator decision. Keep writes, callbacks
  and dependent workflows blocked until resolved.
- If these controls cannot be proved with current Platform and receiver data,
  the initial recovery release must require manual review. A later design may
  preserve minimal signed receipts outside a worker, subject to a separate
  data boundary review. Do not silently migrate Brain databases to solve it.

## 7. Acceptance pack and owner decisions

| Test | Evidence required before sign-off |
|---|---|
| Clean Docker installation | Signed release, external PostgreSQL outside the installation stack, no local Platform DB, local Coolify DB works, no AWS dependency. Repeat with explicit local mode and on legacy v1. |
| Misconfiguration and restart | Wrong CA/hostname, wrong environment, incorrect role, unreachable endpoint, lost decryption key and nonempty bootstrap all stop safely. Repeated attach preserves owner and IDs. |
| Real persistence | Create a Kit and Brain, save an AI edit and a later manual draft, publish and apply an earlier version, bind Engage, restart and replace the API host. Same IDs, permissions, working secrets, applied version and separate newer draft. |
| Maintenance | Signed upgrade, failed upgrade, rollback, connection rotation and scratch restore. No schema downgrade, silent fallback or reset. Old release still works with the approved schema. |
| Isolation and resilience | Staging cannot reach production, Ops cannot query Platform, Brain cannot query either. Disconnect DB, test recovery, detect stale worker and block duplicate callbacks or billing. |
| Lost-worker drill | Blank Coolify target, previous worker unavailable, no original chat or vector volumes. Recreate the same authorized Brain, rebuild knowledge, test a source-grounded answer, denial, spend guard, ambiguous write and cancelled recovery. |
| Commercial and operational proof | Measured latency, memory and spend, retained rollback copy, working alarms and dated restore report. Record actual outage, recovery duration, variance against estimate and known losses. |

Store redacted evidence under `verification-support/platform-database/`.
Record version hashes, counts, pass/fail, timings, and approved exceptions.
Never include customer documents, conversations, passwords, raw database
exports, signed links or Terraform state. Repeat restoration after changes to
keys, schema or backup code and at least quarterly.

**Decision record:** the owner approved staging transfer under the revised
retention policy, an upload-only identity and retaining eight linked history
tables' data offline on the original server. No AWS plan upgrade was approved.
The old control databases are stopped and are not current replicas.
After staging, approve production account, region,
availability, network and recovery targets with measured results. Approve
credential access and any model test spend independently. No production
cutover, extra capacity or retirement by default.
