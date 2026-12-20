# 010.84 | Mixed journey and review qualification

`managed-tasks.v1.json` is the native value of `behaviorConfig.managedTasks`
for the four read-only tasks. It contains **no** worker, release, approval,
credential or skill material. To reuse it, merge its definitions by exact
code into an authorized Brain draft, preserving unrelated tasks and the
existing workflow. Do not overwrite the whole behavior configuration or
copy generated resources from a test. Platform must validate and compile
the resulting draft. This fixture does not authorize publication or apply.

`journey-v1.json` is the synthetic ProdUS payload fixture from
`docs/planning/journey-v1.json`. The input is the value of the task request's
`input`, not an additional envelope. Only experiment adds `experiment`;
only plan adds `steps`. The schemas enumerate the contract vocabulary.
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
The synthetic review pins the catalogue at ProdUS revision
`dc9a331e8eb2d244d4e676f4cf0307244998f3bc`. No skill bodies are maintained here.

The five steps run **serially** on separate module classpaths, exchanging
only synthetic JSON in a new temporary directory:

1. `ProdusJourneyPublicationTest` compares the example with ProdUS, checks
   the exact schema shapes, and runs the deployment compiler and worker
   publication checks using synthetic connection and discovery records.
   It compares worker-only, mixed, reviewed and unbound releases. The
   reviewed case exercises the real catalogue with test-only approvals,
   including the ProdUS phase-map digest and worker-only changes.
2. ProdUS builds four real, short-lived signed requests using the fixture
   identity, applied version and compiled task hash. These are offline
   messages, not reusable credentials. No request leaves the machine.
3. `ProdusJourneyRuntimeTest` loads the published bundles through Runtime's
   specialist configuration and the Framework loader and registry. It
   checks both variants, the actual schema adapters, manager identity,
   action isolation, loaded prompts, and readiness before and after drift.
   The focused Spring context uses synthetic worker host readiness,
   connector transport and execution gateway. The reviewed case replays
   the request bytes through MVC, a dedicated task identity, the real service
   and registry, a recording allowance double and synthetic specialist results.
4. ProdUS parses all four serialized replies using the normal adapter,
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
6. A mixed Brain has no journey spending by default. An administrator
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
