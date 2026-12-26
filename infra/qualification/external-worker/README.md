# Vega and external worker qualification

For the new contract see [External Worker Capabilities](CAPABILITIES.md).
The previous per-skill authorization and rollout notes below are historical.

See the [registered production verification](registered-production.md) for the release
evidence and the [earlier private production-worker pilots](isolated/README.md)
for the standalone comparison.
The 18 December test totals and boundaries below are historical.

18 December 2026. **Isolated verification only; no live release.** AI Fabric candidate
`0.8.75-SNAPSHOT` at `b3cbdd6f`; ProdUS companion `942b07d`. These are
local commits, not published releases. No Desk changes, existing workspace
changes, production AI calls, provider spend or additional infrastructure.
The migration budget is unrelated. The two-pilot allowance is USD 10 combined;
nothing here authorizes changing an existing service ledger.

## What changed

1. Vega (010.81): an opt-in published business chat team. Only the manager
   delegates. Questions can read; Application can read and save a partial
   draft. Final confirmation remains in the app. Entry uses the ordinary
   authenticated conversation endpoint, not authoring or a new chat API.
   The default demo and Python path remain independent.
2. Progress (010.82 A): an opted-in MCP call can stream progress through
   Gateway and Platform to the Runtime activity feed. Not an external job,
   answer source, or reason to retry a write.
3. Review (010.82 B): a registered external goal can wait without an active
   model call and wake the same invocation on ordered worker events. The
   encrypted journal keeps event deduplication, lease and command correlation,
   proposal revisions and delivery cursors. ProdUS reviews a frozen selection
   of scanner findings. It cannot launch code, scan another source, publish
   recommendations, or modify the product.

## Evidence and limits

| Environment | Evidence | Not established |
| --- | --- | --- |
| Local | Focused Framework, gateway, UI and ProdUS tests. Platform 126, Runtime 84, Vega Node 39 passed. Cross-project test uses Node to produce the Vega draft, compiles it with the actual Platform publisher, registers the resulting bundle and exercises Runtime chat with provider and connector doubles. | Full CI, live LLM accuracy and browser experience. |
| One.com isolated Node 22 | 34 tests passed: Vega contracts, HTTP sessions, form validation, synthetic PDF extraction, scoped writes, receipts and failure handling. | A published team, live LLM, or a request through the staging edge. |
| One.com isolated PostgreSQL 18 | Two Java 21 processes with a disposable database. Encrypted admission, restart, release drain, duplicate callback race, cursor rollback, same-invocation wake, owner/scope fences and lost-dispatch recovery passed. | Restarting a deployed Smart Brain and observing a real scanner through the entire network. |
| One.com isolated ProdUS Spring | 12 receiver and transport tests passed with synthetic data, MockMvc, H2 and a delivery double. | The real private receiver reachable through Platform or a production connection. |
| Compact Runtime pilot | 17 local checks passed with a Platform-compiled synthetic bundle and model/connector doubles. | The one.com run did not qualify. The first container hit its memory limit, then Quartz failed hostname resolution without networking. During the loopback retry, both SSH and staging HTTPS stalled. No further launches until host recovery is verified. Do not attribute the incident to a specific process without host evidence. |

Local Docker Desktop was unavailable. The explicit exclusions were
`RuntimeAuthorityReadOnlyPostgresTest` and
`RuntimeAdminOverviewControllerTest#actualPostgresV19ToV20OverviewReportsOnlyAppliedBudgetProtocolIds`.
The disposable PostgreSQL proof exercises different code; it does not replace either test.
Do not add overlapping local and host test counts together.

## Production worker isolation check

After separate approval for production testing, used the existing one.com
production worker, not the staging host or a customer deployment. No change
to the installed Platform, the Brain versions, bindings, accounts or routes.
Production Vega health and bootstrap returned HTTPS 200, the expected Brain
ID and the existing access-code requirement. These GETs do not run inference.

The Runtime test ran the candidate classes, not the installed Brain, using
only Java 21 from an existing local image. The test runner reported **17 passed,
zero skipped** (Vega manager and specialists, worker journey, worker event
handling and activity feed). The provider and action connector were doubles.
This closes the isolated Runtime test, not the staged live-model comparison.

The separate ProdUS receiver pilot reported **12 passed, zero skipped** using
the same synthetic Spring fixture and delivery double as on staging. This did
not exercise the production ProdUS connection. At 23:55 UTC, no pilot containers
remained, all eight existing containers were healthy with two weeks of uptime,
and about 5.4 GB of memory was available again. No service restart was needed.

One test container at a time. Require spare capacity, no unhealthy containers
and no current memory pressure before admission. The run used no network or
host mounts, non-root UID, read-only root, ephemeral tmpfs, 0.65 CPU, 640 MiB
memory with no container swap, 100 PIDs and a 300-second in-container deadline
including transfer. No image pulls, automatic restarts or published ports.

## Shared staging handoff

18 December 2026, 23:48 UTC: following the host restart, SSH worked and TLS
verified on Console and API. Console returned the preview challenge (401);
the API actuator path returned 404. Neither result verifies the applications.
Docker showed no running or stopped containers with the pilot label
`loomai.proof` or retry ID `3527373faea1`. The interrupted run remains unverified.

Platform-FW-Main has priority on one.com during recovery and verification.
Keep these pilots off the shared host. The migration scripts use a nonblocking
exclusive flock on `/etc/loomai/staging-candidate/.stage-next.lock`; standalone
Docker commands do not participate. An unlocked file or available memory is
not a reservation. Coordinate a window with the migration owner before any
future shared-host check, and use a separate runner for the JVM suite.

## Repeating the isolated checks

Build the matching Framework in a private Maven repository before building
Runtime. Use Java 21 and Node 22. Compile Platform backend first. In the
private runtime reactor run the following with a fresh output path:

```sh
mvn -pl ai-fabric-runtime -am -Dtest=ConversationTeamIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dvega.pilot.export=/tmp/vega-pilot.json test
```

The fixture is produced from the synthetic draft for `vega.invalid` only.
Do not package a workspace, session file, environment file or deployment
configuration. Compile `IsolatedPilot.java` on each project's test class path
including its matching JUnit Platform launcher. Run each separately with its
own matching Byte Buddy agent and test dependencies:

```sh
java -javaagent:"$AGENT" -cp "$RUNTIME_TEST_CP:." \
  -Dspring.quartz.properties.org.quartz.scheduler.instanceId=isolated-pilot \
  -Dvega.pilot.bundle=/tmp/vega-pilot.json IsolatedPilot vega
java -javaagent:"$AGENT" -cp "$PRODUS_TEST_CP:." IsolatedPilot receiver
```

Use disposable, non-root, no-network containers with no listening ports and
a read-only root filesystem. Allow an executable tmpfs for the Node native
PDF library. Use the lockfile's target-OS dependencies, not the laptop binaries.
For Java, disable the base image's unrelated server health check. In a no-network
container use the loopback hostname and explicit Quartz instance ID; automatic
hostname resolution failed in the initial Runtime attempt. The first JVM also
hit its container memory limit with tiered compilation. The compact test options
are `-XX:ActiveProcessorCount=1 -XX:+UseSerialGC -Xmx108m -XX:TieredStopAtLevel=1`.
These are disposable test settings, not deployment defaults. Test failures,
skips, or lack of a final PASS are not a successful pilot.
Use a dedicated disposable runner with adequate headroom, no other tests competing
for the same host, and a container-side deadline independent of the SSH session.
Do not repeat the heavy test on the shared staging host.

Compile `StagingWorkerProbe.java` with the Runtime worker classes and matching
Framework test classes. It deliberately exercises the framework's JDBC test
helper; do not ship test classes in customer images. Run the main class once
with `admit` and again in a separate JVM with `restart`. Use a new PostgreSQL
database and user named `worker_proof` and an ephemeral password supplied
via `POSTGRES_PASSWORD`. Share only its isolated loopback network namespace.
Remove both containers and the temporary database after the probe.

## Deployment contract for a future private canary

- Use **separate** new staging-only workspaces, identities and model ledgers.
  Do not reuse the production-target ProdUS handover, old Vega deployment or
  published demo credentials. Apply Runtime V31 and ProdUS V035 on fresh stores.
  Check the actual capability manifest for `conversation-delegation-v1`,
  `mcp-live-progress-v1`, `external-specialists-v2` and `external-worker-runs-v1` as appropriate.
- In Specialists, configure the [external specialist](CAPABILITIES.md) in
  the conversation team. Publish through the normal review flow. Compare the
  hash and require teamBound, workerBound and assignmentBound on that target.
  See the Vega README for the separate staging plan switch.
- For progress use a private backend with `operation-activity:read`. Supply
  `X-LoomAI-MCP-Progress: true` and a fresh `X-Request-ID` on the operation.
  Read `GET /api/operation-activity/v1/requests/{requestId}/events?after=0&waitMs=10000`
  concurrently with that same authority. Observe before releasing the tool
  fixture's final response. Do not infer success from a gateway log.
- Follow the companion's `docs/planning/Scanners-AI-integration/LOOMAI_REVIEW_V1.md`.
  Configure private HTTPS, one reviewed MCP connection, immutable tool/schema
  pins, separate delivery and worker signing secrets, grant authorization and
  the scanner scheduler. Only status is READ. Explicitly review the three
  narrow service writes under the owner's grant; do not silently remove
  confirmation or apply this policy to unrelated actions.
- Obtain the grant as the owner. A trusted backend, not a browser, starts
  `POST /api/worker-runs/v1/runs` with an Idempotency-Key, specialistId, objective,
  reviewGrantRef and snapshotRef. Grant creation does not automatically start
  a review. Require worker:start and the published specialist and action scopes. Read status,
  result and events using worker:read. Input and cancellation use separate
  worker:input and worker:cancel authority, expectedRevision and request keys.
  Never infer remote cancellation from a local stop.
- Before replacement: stop new grants, then call
  `POST /api/worker-runs/v1/releases/{releaseId}/drain` with the original
  trusted service subject and dedicated worker:drain authority. This closes
  admissions for that release even after restart. Leave delivery and callbacks
  active. Check workerDrain.draining, exact release and bundle hash, and zero
  pending before applying another release. Resolve exhausted deliveries via
  authorized replay before retention expires. Retain additive schemas.

## Outstanding release gates

No networked canary has been published. Still required: signed edge traversal
with a real isolated receiver, progress visible before completion through both
HTTP hops, same-job steering across a deployed restart, delivery and cancellation
reconciliation, the full fault matrix, and a live model comparison against the
single-agent and final-result-only controls. Repeat existing chat, Support, tasks
and Build with AI checks before promotion. Keep off if the staged comparisons
do not demonstrate benefit. Do not push, promote or reuse the existing production
target to obtain this proof.
