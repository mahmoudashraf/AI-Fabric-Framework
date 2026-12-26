# 010.43 Coolify Platform Disaster Recovery And Backup Options Plan

- **Status:** Deferred. Documentation and future-work tracking only; no implementation, new spending, or operational readiness claim is approved by this document.
- **Created:** 2026-10-18.
- **Scope:** Recovery of the LoomAI Platform, its Coolify control planes, and hosted deployment data after loss of staging, production, or both servers.
- **Owner constraints:** The owner reports zero customers and accepts downtime. Preserve existing grandfathered server pricing; previously proposed paid server upgrades remain declined. Downtime acceptance does not approve data loss.
- **Related plans:** [010.13 sealed deployment export/import](010_13_DEPLOYMENT_EXPORT_IMPORT_SEALED_BACKUP_RESTORE_PLAN.md), [010.16 environment model](010_16_PRACTICAL_DEV_STAGING_PRODUCTION_DEPLOYMENT_MODEL.md), [010.36 standalone workspace](010_36_STANDALONE_AI_WORKSPACE_IMPLEMENTATION_PLAN.md), [010.40 persistent deployment profile](010_40_SMALL_PERSISTENT_LUCENE_DEPLOYMENT_PROFILE_IMPLEMENTATION_PLAN.md), and [010.41 customer-hosted bundle](010_41_CUSTOMER_HOSTED_DEPLOYMENT_BUNDLE_IMPLEMENTATION_PLAN.md).
- **Tracking:** Additional deferred operational work. This plan does not change the seven starred plans' execution order or close any 010.36 acceptance or capacity gate.

## 1. Decision And Intended Outcome

Keep this plan deferred until the owner chooses a recovery option, data-loss tolerance, retention policy, and budget. Every implementation checkbox below is intentionally unchecked. Creating this plan does not schedule backups, create storage, copy credentials, buy servers, enable Hetzner features, or change infrastructure or access rules.

The recommended starting point for later implementation is **Option 2: automated encrypted off-server backups with replacement capacity created when needed**. It fits the present acceptance of downtime without paying continuously for spare compute. Option 1 can provide a temporary manual recovery path, but only after its backup contents and restore procedure are verified. Neither option is currently claimed as implemented.

The intended result is a demonstrated answer to: **If the original servers disappear and cannot be accessed, can an authorized operator recover the platform, its deployment configuration, and its authoritative data using independently held material?** Recovery must preserve tenant isolation, deployment ownership, encryption access, and governed release behavior.

## 2. Existing Foundations And Dated Protection Gaps

### 2.1 What the repository already provides

The repository contains useful rebuild and recovery components:

- `infra/coolify/hetzner/`: Terraform server, network, firewall, SSH, cloud-init, and Coolify bootstrap configuration, with optional backup and volume settings.
- `infra/coolify/hetzner/scripts/rehearse-coolify-backup-restore.sh`: a Coolify database dump, selected control-plane file archive, checksums, and a temporary database restore rehearsal on the original host.
- `Final_Documentation/Development_Guides/COOLIFY_HETZNER_ADMINISTRATION_GUIDE.md`: operating guidance for the existing setup.
- Plan 010.13 and `Final_Documentation/Development_Guides/DEPLOYMENT_EXPORT_IMPORT_SEALED_BACKUP_RESTORE_GUIDE.md`: deployment configuration export/import, including eligible sealed secrets.

These components are **a partial recovery foundation**. The Terraform configuration is not a copy of live databases or persistent files. The rehearsal script does not independently protect every application volume, provide off-server retention, or prove restoration onto a replacement host. Running it later also creates files and a temporary database; this document does not authorize running it now.

Plan 010.13 imports configuration into drafts. Its configuration-only export contains references, and its sealed backup covers eligible secret material under its existing classification rules. It does not contain all running service data, customer OAuth/session state, or a complete Coolify installation. Reuse its contracts without treating an import as a live recovery or bypassing publish/apply verification.

### 2.2 Observed state on 2026-10-16

The following is a historical read-only audit, not a fresh inventory or a guarantee of protection on the implementation date:

- **Staging:** `coolify-staging-01`, CPX42, 8 vCPU, 16 GB RAM, 160 GB primary disk; no attached Hetzner volumes observed. Native server backups were disabled and no disk backup images were present. Old same-host rehearsal archives existed.
- **Production:** `coolify-prod-01`, CCX23, 4 dedicated vCPU, 16 GB RAM, 160 GB primary disk; no attached volumes observed. Native server backups were enabled, with five available images; the latest observed image was dated 2026-10-16. Replacement-host restoration was not proven.
- A production Platform PostgreSQL dump dated 2026-10-15 existed on the production server. Its existence alone did not prove a usable independent recovery copy.
- The production Coolify-managed Platform database schedule was disabled; recent recorded attempts had failed with zero-byte outputs. Neither Coolify instance had an S3 backup destination configured.
- No retained Hetzner snapshots were observed in the project.
- Coolify encryption keys and SSH files existed on the hosts. A separate, usable off-server copy of each exact current encryption key was **not verified**. Do not interpret this as proof that no other copy exists.
- No Coolify database dump or control-plane archive was found in the scoped repository search. This was not a search of every owner device or storage account.

The repository's Terraform defaults/local state still described staging as CPX32, while the live audit observed CPX42. Reconcile this drift before any future rebuild or apply. Do not recreate, resize, or downgrade the current machine from stale configuration. Replacing a server does not guarantee its old price, IP address, or product availability.

Coolify's instance database backup does not include application persistent data, and its `APP_KEY` must be retained separately. A local backup can also succeed while its S3 upload has a warning, so upload verification is necessary. See [Coolify instance backup](https://coolify.io/docs/core/backup-and-recovery/instance-backup).

### 2.3 Capacity and operator-access checkpoint on 2026-10-18

The main operating chat reported fresh authenticated SSH access to both hosts. Staging had about 2,566 MiB available RAM and 4,092 MiB swap in use; production had about 8,239 MiB available RAM. These are momentary observations, not reserved recovery capacity or a refreshed backup audit. The reviewed 010.36 dedicated topology requires 5,888 MiB and 3,750 milliCPU per target before headroom. Its fresh-customer hosted certification capacity gate remains open; free swap cannot establish usable headroom or approve admission.

The main operating chat is evaluating exact assignment/use before any cleanup of duplicated staging runtimes. This plan does not authorize that cleanup, a policy override, or a paid upgrade. Leave owner-authorized operator access in place; coordinate any later access changes with the main operating work.

## 3. Recovery Objectives To Choose Later

**RPO** is the maximum acceptable age of lost changes. **RTO** is the target time to restore the agreed service scope. Neither is an achieved service level here. An RPO target only becomes credible after successful backup cadence and restoration are measured; an RTO must include retrieving keys, obtaining replacement capacity, restoring data, and validating the service.

The initial scope should recover the Platform and selected production workloads first, then staging and remaining workloads. Record the selected workloads explicitly; recovering the Platform dashboard alone is not recovery of every deployment.

The owner must separately approve acceptable data loss. Until then, the daily backup and recovery-time figures below are planning targets only. No promise is made about losing at most one day of data today.

Future drills must distinguish:

1. A failed application or damaged database while the host remains available.
2. Complete server/disk loss, including deliberate server deletion, with no access to local files.
3. Loss of both servers or their Hetzner project/account access.
4. Compromise or accidental deletion affecting backups as well as live data.

Independent credentials, retention controls, and an offline recovery-key copy matter for the last two cases. A copy in a second folder on the same server does not cover server loss.

## 4. Options Ordered From Cheapest To Most Costly

### 4.1 Pricing basis

Compare **additional recurring cash cost**, excluding current server bills, operator labor, and taxes. USD examples were checked on **2026-10-18** and require a new quote before purchase. Existing grandfathered charges must come from the actual invoice; today's public/account list prices cannot establish the cost of changing an existing plan.

For illustration, assume **100 GB total retained encrypted off-server data across all retained recovery points**, rather than 100 GB generated every day. Option 3 additionally assumes 100 GB of total billed compressed snapshots. Count all retained versions, protected copies, and failed-upload remnants when sizing actual storage. No compression or deduplication saving is assumed. Request fees, excess transfer, replacement-server runtime, primary IPs, and restore-drill costs can add charges.

The ordering describes the five reference designs below. Actual datasets, labor costs, provider minimums, and stronger retention choices can change their totals. Choosing a design and approving its price remain future decisions.

### Option 1 — Manual encrypted recovery kit on existing owner storage

- **Additional recurring storage cost:** potentially **$0**, only if sufficient owner-controlled storage already exists. A new drive, replacement capacity during recovery, and operator time are extra.
- **Contents:** complete logical database backups, consistent persistent-file copies, Coolify control-plane material, versioned inventory, and independently recoverable encryption keys. Keep the encrypted kit off the server; keep its decryption key separately, with an existing offline second copy if available.
- **Proposed operation:** manual backup after configuration changes and before maintenance, plus a daily manual data backup if a one-day RPO is selected. A configuration export by itself does not meet this requirement.
- **Recovery target:** one working day after access and replacement capacity are available; untested. Data recovery stops at the last verified manual copy. Missed copies make the possible loss unbounded relative to the proposed schedule.
- **Main tradeoff:** lowest cash expense, highest dependence on operator discipline and owner-device availability. A laptop-only copy remains vulnerable to device loss or compromise.

### Option 2 — Automated encrypted independent object-storage backup

- **Additional recurring cost:** object storage and applicable request/transfer charges. At 100 GB, Backblaze B2 starts at about **$0.70/month** before free allowances, using $6.95/TB/month. Provider region and account terms must be checked. See [B2 pricing](https://www.backblaze.com/cloud-storage/pricing).
- An alternative is Cloudflare R2 Standard: **$1.50/month** storage before free allowances at $0.015/GB-month, or approximately **$1.35** if its 10 GB-month free storage allowance is unused. R2 also meters operations and currently has no Internet egress charge. See [R2 pricing](https://developers.cloudflare.com/r2/pricing/).
- **Proposed operation:** nightly consistent backups, encryption before upload, retained versions, independent key custody, and tested downloads. Select one provider later; these are alternatives, not two required subscriptions.
- **Recovery target:** RPO at most 24 hours and RTO 4–24 hours for the agreed service scope, subject to restore measurements and capacity availability. These targets are untested.
- **Main tradeoff:** low recurring cost and recovery independent of the failed server, with manual rebuilding and restore time during an incident. A cloud account failure still requires access to the backup account and independent recovery keys.

Use narrowly scoped backup credentials, deletion/retention controls, and separate restore administration. Do not reuse or widen an existing customer source or read-only canary storage identity. Evaluate provider-supported immutable retention and its extra retained bytes during design.

### Option 3 — Option 2 plus retained full-server snapshots

- **Additional recurring cost:** Option 2 plus snapshots. The account pricing API returned **$0.0199 per compressed GB-month before tax**: 100 GB of billed snapshots adds **$1.99/month**, for an illustrative total of about **$2.69/month** with the B2 storage example, before other charges. Snapshot sizes and data-change rates must be measured.
- **Proposed operation:** retain protected recovery snapshots after important changes and on a selected schedule, while continuing independent logical/file backups. Quiesce databases and persistent writers when required for a consistent snapshot; downtime is acceptable.
- **Recovery target:** RPO at most 24 hours for data covered by verified daily backups; RTO 2–12 hours if a compatible snapshot is available. Snapshot-only recovery may be older than the latest database backup. Both targets require a drill.
- **Main tradeoff:** faster host reconstruction with modest storage expense, but same-provider copies do not independently cover project/account loss. Application data and later changes still need verification and controlled restoration.

Hetzner native backups are bound to their server and are deleted when that server is deleted; snapshots remain until deleted and can be protected. Neither covers attached Hetzner volumes. See [Hetzner backup and snapshot FAQ](https://docs.hetzner.com/cloud/servers/backups-snapshots/faq/).

Native server backups are another useful layer, priced at 20% of the server price. Production already had this enabled in the dated audit, so its existing charge is not a new plan cost. If considering staging backups later, obtain the actual account quote without assuming the legacy price survives a plan change. See [Hetzner billing FAQ](https://docs.hetzner.com/cloud/billing/faq/).

### Option 4 — Option 3 plus warm standby capacity

- **Additional recurring cost:** the preceding protection plus continuously allocated replacement compute, IPs, and maintenance. A new Nuremberg CPX42 plus CCX23 pair was quoted at **$183.48/month before tax for compute alone** ($81.99 + $101.49). These are 2026-10-18 account list prices, not the owner's current bill or an approved capacity design. A smaller production-only standby requires separate sizing and a quote.
- **Proposed operation:** maintain patched, isolated standby infrastructure and periodically restore the selected production scope. Failover is operator-controlled. Do not run duplicate outbound workers, webhooks, email, or customer actions on the standby.
- **Recovery target:** RTO 1–4 hours after a successful drill. RPO remains at most 24 hours under the daily-backup design; standby compute alone does not make data current.
- **Main tradeoff:** less provisioning delay, substantially higher idle compute cost, and continued restore/validation work. Standby in the same provider/project does not cover loss of that account's access; choose its failure domain explicitly.

A powered-off but allocated Hetzner server remains billable until deleted. Creating replacement capacity only after an incident is the cold-recovery approach in Options 2–3, with incident-time availability and charges. See [Hetzner billing FAQ](https://docs.hetzner.com/cloud/billing/faq/).

### Option 5 — Option 4 plus replication and coordinated failover

- **Additional recurring cost:** standby compute plus database replicas or quorum members, independent failure domains, routing/health monitoring, transfer, and retained backups. This is the most costly reference design. A defensible total requires a measured topology and provider quote; no fixed estimate is approved here.
- **Proposed operation:** replicate supported authoritative stores, fence writers, coordinate routing and worker activation, and rehearse failover and failback. An additional provider/account may improve independence but adds operational and identity requirements.
- **Recovery target:** minutes of RPO and RTO within one hour are possible design goals to investigate, not product guarantees or an existing capability. Prove them for every included service before advertising them.
- **Main tradeoff:** highest ongoing cost and operating complexity. Replication can propagate deletion or corruption, so retained independently recoverable backups remain necessary.

Current zero-customer operation and acceptance of downtime do not establish a need for Options 4–5. Revisit them when measured business impact justifies their expense. This plan proposes no active-active application contract and no paid upgrade.

The Hetzner snapshot and compute figures above came from the authenticated read-only pricing API for the account's USD currency, with tax excluded consistently. See the [Hetzner Cloud API reference](https://docs.hetzner.cloud/reference/cloud); record a fresh account quote and actual invoice separately before any purchase.

## 5. Required Recovery Inventory

Maintain a private, encrypted manifest per environment. The repository may contain its schema and redacted examples; never commit key values, tokens, passwords, private SSH material, or decrypted archives.

1. **Infrastructure and artifacts:** reconciled Terraform configuration/state, actual server and disk types, attached volumes and mount mappings, DNS/proxy settings, registry access, exact Coolify version, container image digests, framework/runtime identities, and retained compiled artifacts. Confirm that required images can still be pulled if the original host is gone.
2. **Coolify control plane:** a valid Coolify database dump plus the matching instance `APP_KEY`, SSH keys, and necessary control-plane/proxy configuration. Treat staging and production key mappings separately. Retain historical keys while retained backups still require them.
3. **Platform authoritative state:** Platform PostgreSQL, accounts, tenants, projects, deployments, release and assignment history, installations, Marketplace/template/profile records, source bindings, broker/provider configuration, secret-store material, and every key needed to decrypt restored values.
4. **Deployment authoritative state:** runtime and optional connector, worker, inbox, and database persistence, including conversation ownership, AI/human authority, review/action state, idempotency records, work queues, and source lifecycle. Map each service to its real volume or external store; do not infer completeness from a Docker archive or Coolify database dump.
5. **Search and source recovery:** retain index format, embedding model/dimension, source version, and configuration identities. Use a supported application-consistent index snapshot or rebuild derived indexes from verified customer-owned sources. Do not copy open H2/Lucene files blindly. Reindex time, source access, and embedding charges belong in the restore estimate.
6. **External access:** DNS/registrar, Hetzner, backup storage, code/registry, Brevo SMTP, customer identity providers, callback/redirect configuration, certificate recovery, and relevant MFA/account-recovery methods. Keep emergency access and the backup decryption key available outside the failed host and outside a single failed provider account.
7. **Data ownership:** distinguish platform-managed operational data, derived indexes, and customer-owned source documents or attachments. Identify who backs up each source and whether restoration is permitted. Do not silently turn a deployment backup into a new managed source-storage offering.

Inventory includes references and custody locations, not public secret values. A sealed application export is one recovery component; neither it nor a full-server image alone proves the whole inventory is covered.

## 6. Proposed Backup Procedure

These are future implementation requirements. Retention initially proposed for cost estimation is **7 daily, 4 weekly, and 3 monthly recovery points**; approval, legal/customer requirements, and actual retained-byte measurements remain pending. Reusing a recovery point across tiers must be explicit; do not promise a fixed storage footprint from these counts.

1. Discover the selected environment's actual services, stores, keys, volume mappings, and versions. Fail the run if a required store or matching key reference is missing.
2. Create a recovery boundary: stop or quiesce related writers, drain/fence workers, and record the data boundary. Cross-service state must be consistent; independently timed dumps are not automatically a consistent recovery set. Document how each selected service resumes.
3. Produce supported logical database dumps and consistent persistent-file/index copies. Capture the Coolify database, its matching key reference, required control-plane files, and application data separately. Preserve the restore order.
4. Build a manifest with environment, timestamp, schema/version identities, image digests, store inventory, data boundary, checksums, encryption recipient/key identifier, and completion status. Checksums detect corruption; encryption must also authenticate the archive.
5. Encrypt before leaving the host. Restrict temporary plaintext to a protected location and remove it after verified encrypted capture. Never include secret values in logs, alerts, tracked files, or evidence screenshots.
6. Copy the encrypted set and manifest to the selected independent destination. Confirm it can be listed, downloaded, decrypted, and integrity-checked with the documented recovery identity. A local dump or an upload warning is not off-server success.
7. Resume service and verify normal health. Record separately whether capture, upload, and read-back verification succeeded. Alert on missing/late backups or retention-policy failure once monitoring is implemented.
8. Prune only under the approved retention rules and after a new valid recovery point exists. Test how expired keys, deleted sources, object versions, and retention locks affect both recovery and deletion obligations.

The backup writer should have only necessary access. Separate deletion/retention administration and restore authority where supported. Keep an offline emergency decryption-key copy and test its use without the original server. Key rotation must not orphan older retained backups.

## 7. Replacement-Server Recovery Runbook

This is a future drill/runbook outline, not instructions to execute now. The operator records start/end times and a sanitized evidence bundle at every stage.

1. **Declare scope and fence writes.** Determine affected environments and the last known-good data point. Disable conflicting writers or routing when accessible. Prevent an old host reappearing as a second active writer. Preserve incident evidence and suspect backups separately.
2. **Retrieve independent material.** Obtain the chosen encrypted recovery set, inventory, matching keys, emergency identities, and required images without relying on either original server. Verify checksums and authenticated decryption before restoring.
3. **Approve incident replacement cost.** Recheck product availability, actual budget, location/architecture, disk capacity, and IP/DNS implications. Preserve healthy grandfathered servers. Do not apply stale Terraform state or assume a new machine receives the old rate. Reconcile provider IDs/state deliberately.
4. **Bootstrap an isolated host.** Use the reconciled infrastructure definition, restricted operator access, correct mounts, and the matching backed-up Coolify version. Retain the new installation's host-specific database credentials; restore the original matching `APP_KEY` according to the supported procedure. Do not blindly overwrite all new environment values with the old `.env`.
5. **Restore the control plane and data.** Follow the supported Coolify restore order with control-plane writers stopped as required. Restore Platform and deployment databases/files from their consistent recovery set. Reconnect registry, proxy, mounts, and service dependencies. Recreate external storage only where its ownership and backup scope permit it.
6. **Validate under isolation.** Keep external dispatch, email, callbacks, scheduled jobs, and business mutations disabled. Check decryption, tenant/installation/deployment bindings, source isolation, anonymous/authenticated ownership, conversation authority, idempotency state, and durable queues. A healthy dashboard or container is insufficient.
7. **Reconcile releases safely.** Preserve backed-up artifact identities for restoration evidence. If an older version is needed to read a backup, use it in an isolated recovery stage and complete reviewed forward migrations to the supported baseline before service activation. Scope recovery and any required migration to the selected environment/deployments through existing template/profile/assignment/release and publish/apply procedures. This plan authorizes no platform-wide upgrade. Recovery does not establish support for multiple concurrent framework baselines or allow direct artifact deployment around governance.
8. **Activate deliberately.** Verify DNS/TLS, provider redirects, SMTP authentication, source access, and required preflight checks. Confirm capacity using measured profiles and normal admission rules. Approve the selected recovery point and resulting data loss, then switch routing and enable one writer/worker set. Check that old callbacks or queued effects cannot duplicate customer actions.
9. **Observe and retain rollback material.** Run the agreed service-scope checks, record actual RPO/RTO and unresolved data gaps, and capture a new verified backup. Retain the last good recovery set and fenced original resources until recovery is accepted. Failback is a separate controlled restore/migration; never merge diverged writes casually.

Coolify documents the required matching database backup and encryption key, SSH restoration, version alignment, and host-specific settings in its [instance restore procedure](https://coolify.io/docs/core/backup-and-recovery/instance-restore). Validate the procedure for the version selected during implementation.

## 8. Deferred Implementation Phases

Proposed roles are **owner** for scope/spend/data-loss decisions and **platform operator** for implementation and evidence. No individual is assigned or new automation scheduled by this plan.

### DR0 — Approve scope and reconcile inventory

- [ ] Owner selects an option and approves its incremental budget, recovery scope, data-loss tolerance, and measurable RPO/RTO targets.
- [ ] Operator refreshes the dated audit and maps every authoritative store, required key, external dependency, image, and volume.
- [ ] Reconcile CPX42/CPX32 Terraform drift, state custody, and current account pricing without changing the running plans.
- [ ] Agree retention, backup location, recovery-key custodians, emergency access, and incident decision authority.
- **Exit evidence:** reviewed inventory and decision record; no claim of recoverability yet.

### DR1 — Implement protected independent backup capture

- [ ] Extend/reuse the existing Coolify rehearsal tooling for required control-plane material; add application-consistent capture for all selected stores.
- [ ] Define a versioned manifest and encrypt archives with independently recoverable keys.
- [ ] Configure the chosen independent destination, narrowly scoped identities, and approved retention/deletion controls.
- [ ] Verify upload, download, decryption, checksums, and incomplete-run handling; protect temporary plaintext.
- **Exit evidence:** one complete off-server recovery set and proof it can be read using the documented emergency identity.

### DR2 — Prove restoration without original servers

- [ ] Obtain explicit approval for temporary drill capacity and costs before provisioning it.
- [ ] Restore into isolated replacement infrastructure without reading either original server during the drill.
- [ ] Restore control-plane and application state, verify exact key mappings, and exercise the agreed service-scope checks.
- [ ] Prove duplicate effects are suppressed and no test activity reaches real external destinations.
- [ ] Record measured RPO/RTO, gaps, required manual steps, data reconciliation, and cleanup evidence.
- **Exit evidence:** successful isolated restore and accepted findings. A temporary database restore on the original host does not satisfy DR2.

### DR3 — Schedule, monitor, and rehearse

- [ ] Enable only the approved backup schedule, retention, and failure notification path.
- [ ] Detect missing, stale, zero-byte, corrupt, and locally successful but remotely failed backups.
- [ ] Test recovery after key rotation, major infrastructure changes, and storage/schema changes.
- [ ] Approve a recurring drill cadence; an initial quarterly rehearsal is proposed, not scheduled.
- **Exit evidence:** verified scheduled runs, working failure detection, an accessible runbook, and a completed subsequent drill.

### DR4 — Add snapshots if selected

- [ ] Requote actual storage and existing native-backup charges; approve incremental cost separately.
- [ ] Implement consistent snapshot capture, protected retention, attached-volume coverage where applicable, and independent off-server backups.
- [ ] Prove recovery after server deletion and reconcile images with newer logical data backups.
- **Exit evidence:** measured improvement in recovery time, tested restore order, and reviewed retained-byte cost.

### DR5 — Add standby/replication only if justified later

- [ ] Measure the business need and approve a new capacity, failure-domain, and recurring-cost design.
- [ ] Design supported replication, writer fencing, routing, worker activation, and failback for every included service.
- [ ] Verify corruption/deletion recovery still works from retained independent backups.
- [ ] Prove failover and failback under isolation before claiming reduced recovery targets.
- **Exit evidence:** accepted measured objectives and an updated operating budget. Existing capacity gates and the refusal of paid upgrades remain in force until explicitly changed.

## 9. Required Acceptance Cases And Evidence

Before marking the selected design implemented, record pass/fail results for:

- Both original servers unavailable; recovery keys, access, images, and backups still retrievable.
- A missing or wrong Coolify/application decryption key, corrupt archive, zero-byte dump, and failed off-server upload all fail visibly and preserve the prior good recovery point.
- Restored secrets decrypt correctly without exposing values in logs or evidence; separate environment keys cannot be substituted.
- Every in-scope database and persistent service survives restart after restoration, with expected record counts and ownership invariants.
- Customer/tenant/source bindings reject cross-deployment access; conversation control, action/review state, and callback/idempotency records preserve authority.
- Restored jobs, notifications, email, actions, and callbacks do not replay externally or execute twice when services are activated.
- Missing registry images, stale infrastructure state, unavailable capacity, and an inaccessible backup account produce documented recovery alternatives or an explicit failed objective.
- If snapshots are selected, server deletion and any attached-volume loss are covered by a tested independent recovery set.
- A supported forward migration and controlled activation succeed without bypassing release/admission policy.
- Actual backup age, full restore duration, selected scope, reindex cost/time, unresolved gaps, and temporary-resource cleanup are recorded.

Suggested future evidence location is `verification-support/disaster-recovery/`, with only sanitized manifests/results in tracked material and secrets/raw sensitive dumps in approved private storage. The existing rehearsal script and administration guide should be extended in place where appropriate. No new recovery code or evidence of implementation is created by this planning task.

## 10. Deferred Decision Register And Revisit Triggers

All of these decisions remain pending:

- [ ] Selected option and approved maximum incremental monthly cost.
- [ ] Production/staging and deployment scope, recovery priority, RPO, RTO, and acceptable data loss.
- [ ] Backup provider/region, actual retained-byte estimate, retention tiers, and immutable-retention policy.
- [ ] Key custodians, offline recovery access, operator ownership, and restore-drill budget.
- [ ] Current Terraform/state correction plan, required image retention, and account-loss recovery route.
- [ ] First drill date, recurring verification cadence, and operational readiness acceptance.

Revisit this plan **before the first paying customer, before storing customer data that cannot be recreated, and before destructive server or storage changes**. At that point, close the applicable backup/restore gaps or record the owner's explicit risk decision. Review again after significant schema, secret-key, deployment-profile, provider, or infrastructure changes.

For now, the deliverable is this numbered plan and its tracking reference. Infrastructure, secrets, backup schedules, server plans, and operator access remain unchanged by this document.
