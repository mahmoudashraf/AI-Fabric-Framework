> Public example: the account, host and resource identifiers are placeholders, not a live deployment configuration. Do not apply these values.

# Platform database infrastructure

Only Platform and Deployment Operations use this stack. It is independent
of the VPS and worker lifecycle. It provisions no Brain, vector store, Desk,
identity system, workload keys, Coolify controller or data transfer. For
customer installs, see [external PostgreSQL](../../self-hosted/EXTERNAL_POSTGRES.md).
See [copy and recovery](../../platform-database/README.md) for hosted data.

## Review without a cloud account

Use Terraform 1.10+ (1.x), the committed environment locks and a clean
working directory. Keep TF_DATA_DIR, plans, backend parameters and credentials
outside Git. Run each environment's `terraform init -backend=false` and
`terraform validate`, then `terraform init -backend=false` and `terraform test`
in `modules/control`. The latter uses the mock provider, not an AWS account.
Run `node --test infra/aws/platform-database/test/*.test.mjs` from repository root.

## Live Stockholm infrastructure

The [separate Stockholm production root](environments/production-stockholm/README.md)
has served the two production control databases since **20 December 2026**.
Use its own backend key and
`stockholm-free` preflight. Never apply Frankfurt or staging settings to it.
The following options describe the separate, unprovisioned paid architecture.

## Frankfurt production choices (not deployed)

Read [the production rehearsal and release gates](../../platform-database/PRODUCTION.md)
before using the production root. Both profiles require approved private
connectivity, a separate state key, 35-day automatic recovery and 35-day
protected archives in Frankfurt. Neither uses the Stockholm staging instance.

- Default: db.t4g.small with a standby. No changes to this default.
- **Paid private option only:** set `production_single_az = true`
  in the private production variables and use the
  [dedicated gateway runbook](environments/production-access/README.md).
  The database stays private in
  a two-subnet group but has no automatic standby. An outage can require
  restoration or manual recovery. Do not use it to downgrade a running
  Multi-AZ installation. Always check an existing instance against the same
  chosen profile and reject unexpected changes.

Example read-only preflight after account access is approved:

```sh
node infra/aws/platform-database/preflight.mjs production ACCOUNT_ID 18.6 eu-central-1 single-az dedicated-gateway
```

### Lower-cost estimate, 19 December 2026

At 730 hours/month, before tax, credits, traffic, extra backup storage or
CPU credits, using the reviewed Frankfurt rates:

| Item | Estimate (USD per month) |
| --- | ---: |
| Single-AZ PostgreSQL db.t4g.small at 0.037/hour | 27.01 |
| 20 GiB gp3 at 0.137/GiB | 2.74 |
| Baseline secrets, alarms and protected archives (010.83 assumptions) | 1.81 |
| Proposed small private gateway: t4g.nano at 0.0048/hour, 8 GiB gp3 at 0.0952/GiB, one public IPv4 at 0.005/hour | 7.92 |
| Total including proposed gateway | **39.48** |

Sources: AWS regional price lists for [RDS](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonRDS/current/eu-central-1/index.json),
[EC2 / EBS](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonEC2/current/eu-central-1/index.csv)
and [public addresses](https://aws.amazon.com/vpc/pricing/). Confirm prices
and the orderable version before purchase. The USD 40 budget is a notification
against tagged costs, not a spending limit. Check tag activation and coverage.

The database module consumes an existing private network. A separate
`production-access` root prepares that network and an optional forwarding
host. Before approving a gateway require supported networking,
host patching and recovery, a host-only tunnel from the approved control
services, no public database listener, one approved private source address,
verified end-to-end RDS TLS and DNS, no worker access, load/latency proof
and reconnection after gateway restart. A single small gateway is itself a
failure point. Re-price if more capacity or redundancy is required. The
USD 35.21 public-IP alternative is not authorized or enabled by this profile.

**Why not a micro for production?** The staging micro's low-memory alarm
was active at the 19 December review. In the 87 available five-minute
samples ending at 13:10 UTC, freeable memory reached a low of 99 MiB and
swap usage peaked near 68 MiB with at most 11 database connections.
This is a sizing warning, not proof of an outage or a production load test.
Retain the small class for qualification. Measure free memory, swap growth,
latency and connection headroom during a representative restore and load
test before allowing production writes.

## Staging pilot only

The approved shape is a single encrypted PostgreSQL 18 instance in Stockholm,
20 GiB gp3, db.t4g.micro, Single-AZ. The *exception* is an internet-routed
endpoint limited to one.com staging (192.0.2.21/32 on TCP 5432 only).
`rds.force_ssl` requires TLS; clients must additionally verify hostname and CA.
RDS cannot distinguish containers behind the same NAT: isolate local worker
egress before putting any real data there. The default, and only supported
production shape, uses existing privately routed subnets in two AZs and no
public endpoint. Review subnet route tables, peering and return routes.

1. Use a short-lived deployment identity. Confirm account, AZs, quota, current
   price and exact minor version. `AWS_PROFILE=loomai-staging-database node infra/aws/platform-database/preflight.mjs staging ACCOUNT_ID 18.6`
   checks the authenticated account and orderability, not permissions or costs.
   For the tagged empty pilot it also verifies the active security group,
   enforced TLS and one-day exception, and reports `cutoverAllowed: false`.
   Stop on an unreviewed minor, unavailable instance class, unexpected existing
   instance or network change. Do not silently substitute another class.
2. Require a protected, versioned, encrypted S3 backend in the intended account
   with public access blocked. Restrict state and lock object access to the
   environment. Never mix state with customer uploads or the recovery bucket.
   For staging the root creates a same-account Stockholm alert topic.
   Confirm the reviewed email subscription outside Terraform and test delivery.
   The linked account cannot check billing tag activation, so the $20 monthly
   warning includes other Stockholm costs. It is NOT a spending cap.
3. In `environments/staging`, initialize the S3 backend with the reviewed
   bucket name and `allowed_account_ids`, not long-lived access keys. Confirm
   the backend key includes `staging`. Use private variables as below. Never
   apply the production root for this pilot.

   The deployed state bucket is `loomai-staging-control-state-<account>-eu-north-1`,
   key `platform-database/staging/terraform.tfstate`. Require the existing
   S3 lock file mechanism. If the provider cannot read the CLI login session,
   pass its short-lived credentials only to the Terraform child process.
   Do not log exports or persist them in variables, shell history or plans.

```hcl
account_id             = "<reviewed account>"
engine_version         = "18.6"
empty_pilot            = false
archived_staging       = true # Approved Stockholm staging only
network = {
  staging_pilot = true
  source_ips    = ["192.0.2.21"]
}
```

   New Frontiers rejected seven days of automatic backups on its current
   plan. The live exception is **one day of RDS point-in-time recovery plus
   seven days of protected nightly snapshots**. Neither flag is a default.
   `empty_pilot` is mutually exclusive and never permits a move. Require
   `archived_staging`, the verified restore record and active scheduled job for
   this installation. Production retains the private-only, 35-day policy.
   Keep this setting for a no-change check. Do not destroy the uploader.

4. Review the exact saved plan. On first apply require only creates and reads,
   no changes to existing resources, no new broad ingress or additional
   routes. Confirm backups, final snapshot, deletion protection, independent
   state lock and verified TLS. Review current AWS costs against the approval
   before applying the saved plan. Verify a second plan has zero changes.
   Run `infra/platform-database/tools/check-staging-tls.sh <RDS DNS name>`
   on the approved staging host using Bash. Pass the address returned by
   RDS, not an alias. This is a password-free certificate and latency check,
   not an application login, SQL benchmark or worker isolation test.
5. RDS manages the master secret. Terraform creates only the two application
   secret **containers**; provision distinct credentials outside Terraform.
   Treat even a plan as sensitive. Never place the database master credential
   or a migration login on the web service. See the data runbook.
6. The archive is private, encrypted and versioned, with governance retention.
   It does not itself schedule, encrypt client-side, upload or validate logical
   backups. Require a controlled export task and independent restore proof
   before a live switch. Database backups are not backups of encryption keys.

The restricted identity can only create new encrypted objects under the two
staging archive prefixes over TLS from the staging IPv4 address. It cannot
list, download, overwrite or delete backups. Issue the key outside Terraform.
Before cutover keep local as the only writer; after cutover keep RDS as the
only writer. See [the staging runbook](../../platform-database/README.md).
No automatic rollback, instance-class change or deletion is authorized here.

### Single-region AWS projects

Use the project's selected region when signing in. For New Frontiers, use
`aws login --profile loomai-staging-database --region eu-north-1`. Confirm
the account returned by STS in that region before running any further checks.
An approval page by itself is not proof that a session is available.

The preflight command is read-only. Staging requires `eu-north-1`; production
defaults to Frankfurt unless the exact Stockholm pilot is selected. AWS
[project region rules](https://docs.aws.amazon.com/accounts/latest/reference/project-regions.html)
can prevent Frankfurt provisioning even if the product catalog is visible.
Never enable advanced account features, change plans, move data or substitute
a different deployment region to work around the restriction. Obtain a region
decision and check the state bucket, alert topic, network, certificate chain,
database endpoint allowlist, data residency and latency together first.
