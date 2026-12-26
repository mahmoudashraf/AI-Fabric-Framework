# 010.84 binding preflight (offline)

[External specialists](../../external-worker/CAPABILITIES.md) replaces the worker skill map.

Target-neutral comparison using the checked-out Platform sources. No Spring application,
network, credential lookup, model, save or publication. Use only local, non-secret
projections. Do not supply an environment file, signing material, raw exports,
credentials or owner records. Run from TheBaseRepo with Java 21, Bash, and a
trusted cached backend test classpath. By default the launcher extracts just
`java.class.path` with xmllint from an existing ProdusJourneyPublicationTest
Surefire report. Alternatively set `PLATFORM_OFFLINE_CP` to the absolute test
classpath (including backend compiled classes and dependencies). It checks
the relevant tracked sources against HEAD, recompiles them in a temporary
subdirectory here and removes it on exit. It does not build the project.
For a release comparison set `PLATFORM_BINDING_REVISION` to the independently
reviewed Platform commit with the same task schemas as the candidate.
The default only checks local drift; it does not identify the deployed version.

```sh
P=infra/qualification/produs-journey/preflight
bash "$P/check.sh" test
bash "$P/check.sh" pins "$LOCAL_AI_SKILLS" "$REVIEWED_CATALOG_SHA256"
bash "$P/check.sh" check "$LOCAL_AI_SKILLS" review.json brain.json draft.json
bash "$P/check.sh" check "$LOCAL_AI_SKILLS" review.json brain.json draft.json manifest.json client.json overview.json
```

`pins` runs the actual package reader against an independently obtained digest.
It prints only a proposed `skillBindings` field, not an approval or PUT body.
The reader's standalone Java main pins a historical fixture; this command uses
the supplied digest, as registration does. Do not substitute a test approval.

`check` takes the following projections in order. Stop after the draft, manifest,
client or overview. Keep JSON key order, especially inside task output schemas:
the compiler embeds serialized schema text in each prompt before hashing.

| File | Required fields |
| --- | --- |
| review | One native `platform.skills.reviews[i]` JSON object, fields below. The command reads the explicit local mirror instead of following the container path. |
| brain | `id`, `templateId`, `binding.customerId`, `binding.tenantId` from the owned Brain. |
| draft | `deploymentId` and complete authored `behaviorConfig` including two TASK pins and the approved repository-review external specialist. This checker covers the five inline journey tasks with no task tool grants. Do not delete other tasks to fit it. |
| manifest | `deploymentId`, `templateId`, `versionId`, `behaviorConfig`, `actionsConfig.actions` (only worker pin-relevant metadata needed), `compositionProvenance.{skillRelease,sectionHashes}` from deployment-manifest.json. |
| client | One matching `platform.task-client.bindings[i]` JSON object. Reference names only. |
| overview | Runtime admin overview's `managedTasks`, `workflowAssistance` and `taskClientFingerprint`. This is not the Platform tasks/applied summary. |

Exit 0 compares the supplied subset only. The command predicts the compiled
task hash and specialist identity. A live overview requires both worker and conversation assignment readiness on the Brain chat database. With a manifest it compares authored behavior,
compiled task contents, workflow hash/worker action pins, full native receipt
and skills/behavior section hashes. The client and overview add identity,
ordered-code fingerprint, loaded catalogue, readiness, task-pool requirement
and capability checks. The overview alone cannot prove which deployment or version
served it. Compare the actual target/release and previous workflow separately.
This harness assumes admin access in memory. It cannot verify rights, licence,
Git provenance, all other registrations, discovery, secret ownership, actual
migrations, balance, grant, delivery, quality or the deployed process.

## Binding contract

1. **Operator registration at API startup.** `platform.skills.reviews[]` defaults
   empty. Each entry: `sourceDirectory` (read-only **AI-Skills root inside the
   API**, not the parent checkout, a URL, catalogue file, or inspected repo),
   `revision` (40 lower hex), `catalogDigest` (64 lower hex SHA-256 of raw
   catalog.json), `publisher` exactly `ProdUS`, `license`, `approvedBy`,
   `evaluation`, `customerId`, `tenantId` (each nonblank, at most 256), and
   `approvedSkills` (the two TASK skill names only). Spring environment prefix
   `PLATFORM_SKILLS_REVIEWS_0_` with uppercase unseparated fields such as
   `SOURCEDIRECTORY`, `CATALOGDIGEST`, `APPROVEDSKILLS` (CSV). Keep list
   indices contiguous. Scope is customer + tenant, **not** deployment/target.
   No prescribed licence string or Git checkout verification: independently
   establish rights, author, reviewed revision and paired evaluation. No
   duplicate pin within scope or conflicting bytes for a name/version across
   registrations. Bad metadata, unsupported approvals or collisions can fail
   startup; an unreadable/invalid package can instead leave no options.
2. **Package.** Real nonsymlink root; strict UTF-8, LF, no CR/NUL, duplicate
   keys or trailing documents. Catalogue up to 16,384 bytes: exactly
   `formatVersion:1`, `status`, `externalReferences`, `skills` with the two task
   entries. Other Studio entries are ignored. Each task entry has only `path:<name>/SKILL.md`, `version` (three dot-separated
   1-6 digit groups), `sha256` (lower hex, whole file), `proposedBinding`.
   Each real subdirectory contains only that regular file, up to 8,192 bytes.
   YAML between LF-delimited `---` markers (closing LF-marker starts at
   offset <= 2048): only matching `name`, nonblank `description` <= 1024 and
   `metadata.version` matching the string version, then nonblank body.
   No external security package. A changed byte needs a new immutable version.
3. **Brain admin.** Check `GET /api/deployments/{id}/tasks/resources` for
   `skillOptions` on the business Brain. For each selection copy exactly
   `targetKind,target,name,version,digest` (digest = file SHA, no prefix).
   Use the active draft, not a generated bundle. Preserve all other settings.

| name | targetKind | target | proposedBinding |
| --- | --- | --- | --- |
| market-fit-assessment | TASK | journey-interpret | task: journey-interpret, scope: buyer-demand |
| remediation-planning | TASK | journey-plan | task: journey-plan, scope: accepted-findings |

The two task pins are independent of the worker binding. This rollout checks both
pins and the five managed tasks, including journey-assess. Both selected tasks require enabled inline JSON, exact reviewed
journey.v1 schemas (see ../managed-tasks.v1.json), no specialistRef, empty
readActions/vectorSpaces and absent or empty writeActions. Supply only the
authorized evidence for each task: the overlay applies to **every** invocation.
No new grants. No skillRelease, skillOptions, workerMethodMapDigest, or
compiled/contentHash under managedTasks, workflowAssistance or specialistAssistance
in bound drafts. Never append skill text manually.

Platform hashes compact UTF-8 schema JSON with recursively sorted object
keys and original array order. Required bare SHA-256 values:

| Schema | Digest |
| --- | --- |
| Both inputs | `02094d9347ebd8713c4c1e57c26e4e0e4e7713181e7c8fcbe513b83348084823` |
| journey-interpret output | `b61e31c58c678b1804791c4c67d862e051ef00322b976c223d709b055f85e8e7` |
| journey-plan output | `24a30117d456f6902b9c6f6ffc50ae31c4885ccf6ee842680a6eeb02d8cfa0d1` |
| journey-interpret before explanation limit | `fb5ba9aa5487024bcbcb358f80f45a4c504e635503dbeb306917b319cff06db2` |
| journey-plan before explanation limit | `26fd483badb595ed9aba7624dad6a86dbeb1ba676bfe4fd9dd4661bb6f6e934b` |
| journey-interpret legacy | `408eabef294a4e8d7aba4d21d31f2ea98b993da74ed38208b6676414c00b7375` |
| journey-plan legacy | `4c4653b6157430de19684df2b6c7a384a7770a1f72d9d3268e09c584cd41d92f` |

Existing drafts and receipts retain their original task-specific schema hash.
For the new rehearsal use the narrow outputs in managed-tasks.v1.json
including `why.maxLength = 1200`. This is the recipient's existing delivery
limit, not a content or quality judgment. The application remains the final
check, including its UTF-16 string length and current owner context.
Moving from a legacy schema changes the task bundle and requires a new
scoped task client entry, even without a change to the optional methods.

The release sorts pins by `targetKind:target`. Each binding retains source
revision, catalogue digest, publisher, license, approval, approver, evaluation,
scope, rendered digest (whole file), empty references and capability. Task
entries add `journey.v1`, schema digests and `task-<code>@1`. The receipt keeps the task and
workflow hashes, not a list of worker methods. Approval metadata changes
can invalidate an old receipt even when package bytes match.

## Release checks

The candidate requires REPOSITORY_REVIEW and SAVED_EVIDENCE_REVIEW in that
order for deterministic hash comparison. The application selects one per run.
Do not rewrite a deployed hash or revalidate a historical approval as a new
one. Follow the coordinated [transition and rollback](../../external-worker/CAPABILITIES.md#produs-transition).

The paired fixture helpers run only via `../qualify.sh`. They load matching
test classpaths in separate processes and do not contact either service.
