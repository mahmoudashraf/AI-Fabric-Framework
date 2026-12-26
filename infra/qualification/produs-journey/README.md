# 010.84 | Mixed journey and review qualification

For the new contract see [External Worker Capabilities](../external-worker/CAPABILITIES.md).
The previous per-skill authorization and rollout notes below are historical.

`managed-tasks.v1.json` is the native value of `behaviorConfig.managedTasks`
for the four read-only tasks. It contains **no** worker, release, approval,
credential or skill material. To reuse it, merge its definitions by exact
code into an authorized Brain draft, preserving unrelated tasks and the
existing workflow. Do not overwrite the whole behavior configuration or
copy generated resources from a test. Platform must validate and compile
the resulting draft. This fixture does not authorize publication or apply.

For the local five-task contract, see [business assessment](ASSESSMENT.md).
Run the same offline command with `PRODUS_ASSESS=true` to include
`journey-assess`. The runner defaults to the original four-task exchange.

## Group 14: technical guidance (24 December 2026)

The 23 December owner check selected the correct action but asked for
internal data by schema name and discussed buyer demand for a technical
goal. The only authored changes to the registered ProdUS Brain were the
`journey-next` and `journey-plan` instructions from `cf5ddcf36`.

- Next: send the current goal, actual available choices and only the
  owner's selected evidence. A finding uses `kind: accepted-finding` with
  plain text. Proof uses `kind: owner-reported` with serialized text.
  Reference the outer ref, not an embedded identifier. An owner's account
  is not independent verification. Offer planning only for eligible findings.
- The Brain supports an empty selection for next: ask one goal-specific
  question in plain language, with no citations. ProdUS can instead ask
  the owner to select evidence locally before spending a start. A technical
  goal should stay technical even when its audience is commercial.
- Plan: select only accepted findings. Each proposed step identifies its
  supporting findings, any earlier prerequisites, and observable proof.
  No selected work in scope means no steps. ProdUS retains eligibility,
  ownership, opt-out, confirmation, saving and workspace decisions.

The [technical cases](evaluation/technical-cases.json) contain **examples**,
not measured answers. The Runtime exchange runs their inputs and outputs
through the compiled specialists, including a negative check for injected
write authority. The regular paired wire test still uses the original
ProdUS payloads. These tests do not prove model quality or UI behaviour.
Use the [offline scorecard](evaluation/README.md) for a separate blind review.

The four synthetic bundle hashes in [the offline pins](journey-assess.pins.v1.json)
change with the instructions. The schemas, worker, skills, task scopes,
retrieval and action permissions do not. Keep the running app and Brain
matched. A future rollout must compare just these two instruction changes
against the then-current authored tasks, verify the resulting real version
and hash and coordinate the receiver. Do not install synthetic hashes,
reactivate retired choices or overwrite a live task with the fixture.

### Initial Group 14 release

The [existing Brain](https://console.loomai.pro/smart-brains/dep-example/tasks/journey-next)
reached `APPLIED_VERIFIED` / `PASSED` on release `rel-example`.
The applied task list and hash matched the published manifest. Runtime
and connector health, workflow configuration, task definitions, task-client
identity and post-drain placement passed. Framework 0.8.75, GPT-5.4 mini,
the five task contracts and six engineering method bindings were retained.

The running demos receiver matched the configuration version, **not** the
release ID, and the full task hash:

- `produs.journey.release=ver-example`
- `produs.journey.task-hash=sha256:2fb4236d7d58ffe624305f1595fee9d66bf628a764a43a55493a5fdec42c389f`

Two additional task-only starts were allocated for one owner check of each
updated task. No general starts, changes to model or worker limits, expiry
extension or usage reset. Release checks alone do not establish answer quality.

For recovery, pause starts and reconcile outstanding work. Restore the
previous Platform client binding and reapply the [23 December five-task
version](ASSESSMENT.md#applied-release-23-december-2026) (`ver-example`,
formerly `rel-example`) as a new verified release on the same target.
Verify the applied hash, workflow, identity and placement, then match the
receiver before reopening. Do not restart the drained writer or replay calls.

### Initial owner results

On the release above, each of the two owner requests used one selected
finding. Both answers reopened on the other device without another start.
Next proposed checking that the share query returned just the latest row.
Plan proposed atomic development sample loading and a forced rollback
test. Neither answer exposed schema names or veered into buyer demand.
This did not retest an empty selection.

**Partial result for plan:** its rationale implied a launch prerequisite
and its unknowns raised unrelated production risk and product identity.
Compare `independent-development-work` with `excluded-work` in the
[offline cases](evaluation/technical-cases.json). These examples exercise
the contracts, not the model's judgement.

### Plan scope correction (24 December 2026)

Release `rel-example` reached `APPLIED_VERIFIED` / `PASSED` at 05:52 UTC.
Revision 22 matched the previous authored configuration before the update.
Only `journey-plan` instructions changed (`5be421987`). The selected work
limits the rationale, outcome and uncertainties as well as the proposed
steps. The other compiled profiles, task permissions, workflow, review
methods and model were unchanged. Platform listed production artifact
`dsa-example` as compatible with the new version; the running image digest
matched it. Health, client identity, managed tasks, workflow and placement
passed.

The whole task bundle changes even for a one-instruction edit. Match both:

- `produs.journey.release=ver-example`
- `produs.journey.task-hash=sha256:43999076f975d0487522cdb58b715bddf7a05d14dc1db2ff4e7975d8ae4d36f4`

**Owner retest passed for the original input.** The running receiver matched
both pins. With the same goal and selected finding, the mobile request
returned two development-only steps: transactional sample loading and a
repeatable rollback check proving the sample set remains unchanged after
a failed insert. Both cited only the selected finding. The rationale
explicitly separated this work from launch and the unrelated uncertainties
were absent. The proposal did not execute a fix.

ProdUS reported drafts 9 and 11 stale, draft 12 current, and the two
existing assigned checks still open. Reopening on desktop showed the same
answer. The ledger recorded one task-only start (2,519 tokens), no second
charge, no general start and no unsettled work. No other limit, expiry or
previous usage changed. This single check does not establish repeatability
across other goals or the empty-evidence case.

For recovery, gate starts, reconcile open work and use the [initial Group 14
release](#initial-group-14-release) as the rollback source. Restore the
matching Platform client binding and reapply `ver-example` through a new
verified release. Match the receiver to the verified version and hash before
reopening. Preserve the ledger and prior owner records; never revive a
drained writer.

## Existing review workflow

Source review uses [one autonomous Codex session](NATIVE-CODEX.md) per owner
approval. Performance and Reliability remain the default. The
[engineering release](engineering-methods.json) also supports Code readability,
Release readiness, Architecture and Documented safeguards. The manager follows
the approved order, starting with an unskilled overview. Each selected skill
defines goals and good practice; Codex chooses the investigation. A cited
workflow or test is evidence about the pinned revision, not live verification
or an assessment of protection. The [earlier source comparison](SOURCE-REVIEW-COMPARISON.md)
and [owner-task evaluation](STAGING-SKILLS.md) are historical, not scores
for this deployment.

For the J3-J6 owner workflow, see the [current application and qualification record](NATIVE-CODEX.md#active-deployment).
Use existing signed-in owners, not a second stack. The three owner operations
that can look similar are distinct: saving a draft, accepting work, and
confirming proof. Review completion authorizes none of them. The synthetic
assistant adapter in ProdUS is not an additional active Brain binding.

`journey-v1.json` is the synthetic ProdUS payload fixture from
`docs/planning/journey-v1.json`. The input is the value of the task request's
`input`, not an additional envelope. Only experiment adds `experiment`;
only plan adds `steps`. The schemas enumerate the contract vocabulary.
The three fixed-choice tasks expose request-evidence and hold, plus the
one action their owner screen offers: prepare-test (experiment),
review-results (interpret) or prepare-plan (plan). A verification step
inside a plan is not a separate experiment. Next remains dynamic.
ProdUS still checks each selected action against the current subset, fact
and step references, owner, approvals and effects. The sample is not
authorization, and the schema cannot prove those checks.

## Run offline

From TheBaseRepo with Java 21, Maven and cached dependencies, including
Framework 0.8.75. Use the operational ProdUS branch with
`JourneyWireContractTest` (commit `59099af` or equivalent), not the earlier
docs-only checkout. Install the matching budget libraries locally first:

```sh
mvn -o -f ai-fabric-product/pom.xml -pl ai-fabric-provider-budget,ai-fabric-provider-budget-openai -am -Dtest=JdbcProviderBudgetLedgerH2Test,GuardedNativeTransportTest -Dsurefire.failIfNoSpecifiedTests=false install
bash infra/qualification/produs-journey/qualify.sh /path/to/ProdUS-worktree /path/to/ProdUS/AI-Skills
```

The second argument defaults to the supplied worktree's `AI-Skills`.
The full run requires the external fixture and catalogue. Update the pinned
example, schemas and instructions together if the ProdUS contract changes.
These contract tests do not run a Codex repository review. See
[direct checkout qualification](NATIVE-CODEX.md) for that separate test.
The synthetic review pins the catalogue at ProdUS revision
`de1a7303034697070bad7a6f8f2795f581f0d824` (staging candidate). The historical
`ProdusSkillPackage.main` checks only the original introduction fixture. Use
[preflight](preflight/README.md) for pinned releases. No skill bodies are maintained here.

The five steps run **serially** on separate module classpaths, exchanging
only synthetic JSON in a new temporary directory:

1. `ProdusJourneyPublicationTest` compares the example with ProdUS, checks
   the exact schema shapes, and runs the deployment compiler and worker
   publication checks using synthetic connection and discovery records.
   It compares worker-only, mixed, reviewed and unbound releases. The
   reviewed case exercises the real catalogue with test-only approvals,
   including the ProdUS phase-map digest and worker-only changes.
2. ProdUS builds one short-lived signed request per task using the fixture
   identity, applied version and compiled task hash. These are offline
   messages, not reusable credentials. No request leaves the machine.
3. `ProdusJourneyRuntimeTest` loads the published bundles through Runtime's
   specialist configuration and the Framework loader and registry. It
   checks both variants, the actual schema adapters, manager identity,
   action isolation, loaded prompts, and readiness before and after drift.
   `ProdusJourneyActionsTest` tries every available and unavailable action
   in each fixed-choice task, with and without the optional methods.
   The focused Spring context uses synthetic worker host readiness,
   connector transport and execution gateway. The reviewed case replays
   the request bytes through MVC, a dedicated task identity, the real service
   and registry, a recording allowance double and synthetic specialist results.
4. ProdUS parses all serialized replies using the normal adapter,
   validates proposal shapes/references, and rejects substituted bundle hashes.
5. `ProdusJourneyReadinessTest` checks Runtime readback against both
   published catalogues and the Platform worker and source capability
   gates. Missing or stale caller identity, an incorrect worker map, missing
   task, worker or isolated task-pool support, including the pool migration,
   must fail. Manifest support is not an applied
   database migration or evidence of actual spending isolation.

Ordinary Maven runs need no `produs.exchange`. The publication test uses
the pinned example locally. The catalogue test requires `produs.skills`;
Runtime and readback tests require the runner's exchange. Do not combine
the two Maven classpaths or reuse a previous exchange.

Run `SkillDeliveryTest` separately in Runtime with
`-DskillDelivery.skillsDir=/path/to/ProdUS/AI-Skills` for the native execution
adapter, including repair and concurrent requests, using a recording model.
See [paired evaluation](evaluation/README.md) for the domain review. Tests
exercise plumbing; they do not supply grades or authorize adoption. Worker
CLI checks and business actions belong to the ProdUS suite. None of these
steps tests a live model, moves traffic, funds an account or issues approval.

## Operator sequence after separate authorization

1. Disable new assisted work. Keep owner records and manual editing available.
   Record the current verified version, worker map, running jobs, pending
   effects, task hash and balances. Drain or reconcile old work before
   replacing a map. Keep the previous matching package and client approvals.
2. Stage the reviewed ProdUS source in a read-only directory on the control
   plane, never in the repository being evaluated. For each approved scope
   set `platform.skills.reviews[]`: `sourceDirectory` (AI-Skills root),
   `revision` (40 hex), `catalogDigest` (SHA-256 hex of catalog.json),
   `publisher=ProdUS`, `license`, `approvedBy`, `evaluation`, `customerId`,
   `tenantId`, and `approvedSkills` (exact names). Defaults are empty.
   A review requires actual licence, author and evaluation evidence. The
   catalogue's proposed bindings are not that approval. The security
   entry remains an external reference, not a fifth importable package.
3. In the authorized Brain's Managed Tasks editor, bind market fit only
   to buyer-demand interpretation and remediation only to planning from
   accepted findings. Both must use the supplied schemas and have no
   retrieval, action or shared specialist grants. Next and experiment stay
   unbound. In the worker editor, select or remove the two SOURCE methods
   together. Review changes under Updates before publication. Save the
   release receipt under `compositionProvenance.skillRelease`, including
   its exact task, workflow and method-map hashes. Never paste a generated
   bundle back into the draft. An imported bundle confers no approval.
4. Before applying, register a dedicated client under
   `platform.task-client.bindings[]` with `deploymentId`, `customerId`,
   `tenantId`, `targetProfileId`, `taskBundleHash` (including `sha256:`),
   ordered `codes`, `subject`, `issuer`, `audience`, `apiKeySecretRef` and
   `signingKeySecretRef`. Use two independent deployment/target-owned,
   database-backed Platform references named `MANAGED_TASK_CLIENT_API_KEY_*`
   and `MANAGED_TASK_CLIENT_SIGNING_KEY_*`. Supply the matching values only
   to the protected ProdUS backend. Minimum 32 characters each. Do not
   reuse the review caller or keys. Keep the review client and its four
   commands unchanged. Credential values never enter a catalogue or draft.
5. Compare the applied version, task hash, task-client identity fingerprint,
   registered profiles, worker map and V32 migration. Configure ProdUS with
   the applied **configuration version ID**, not the rollout ID. Require
   exact If-Match, the one task's execute scope and matching customer,
   tenant and Brain. Console tests retain the signed operator session and
   use the dedicated API key, never the application's signing key. Neither
   a review key alone nor an application-issued operator claim is enough.
   Worker authorization must confirm the same map before
   provider spend. Check both worker modes and a denied owner.
6. Before executing either kind of top-up, check the **projected**
   allocation against the worker in the applied configuration. Use the
   signed effective totals and child limits, not remaining balances.
   For a general top-up include its delta only in the total. For a task
   top-up include its delta in both the total and the task pool.

   - `totalTokens - taskMaxTokens <= worker.maxTokens`
   - `costNanoUsd - taskMaxCostNanoUsd <= worker.maxCostMicros * 1000`

   Both differences must be nonnegative. An acknowledged funding
   operation alone cannot prove worker admission. If either check fails,
   reconcile the reviewed worker policy **before** enabling new starts.
   Otherwise an owner's monthly slot can be consumed even though no
   provider call is admitted. Do not reset starts or replay an unknown
   job. Check the signed grant, journal, invocation and reservations.

   A mixed Brain has no journey spending by default. An administrator
   with separate spending approval uses
   `POST /api/deployments/provider-usage/top-ups/task-pool/plan`, then the
   existing `/{topUpId}/execute` under that top-ups root, **not** the
   general plan. Verify the schema-2 receipt and private Runtime
   `GET /api/admin/provider-budget/task-pool`. Lost acknowledgement:
   reconcile that same ID. The child increase is included in the total,
   never added twice. Existing and schema-1 funds remain general.
7. Check fixtures A through D on the authorized isolated target, including
   receipt readback, manual operation without AI, refusal and resume.
   Only then enable the approved ProdUS switches. No background polling,
   payment, external research or public launch is authorized here.

**Rollback:** stop new assisted work first; preserve approvals, outstanding
holds and receipts. Restore the previous compatible configuration, task
client, reviewed source and worker map as a set. Unbinding clears managed
client slots on the next apply. Recheck owner isolation and both paths.
After funding a task pool, retain a V32-aware ledger and Runtime even when
reverting to worker-only configuration. Do not downgrade the database or
run pre-pool binaries against funded data: they cannot enforce the split.
