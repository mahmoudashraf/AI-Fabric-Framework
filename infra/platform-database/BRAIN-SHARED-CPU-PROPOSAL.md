# Sharing CPU between a Brain's runtime and Actions connector

**23 December 2026 | Staging prototype tested. Failed the runtime protection gate. No rollout.**

## Staging decision

**Keep fixed CPU limits.** The proposed 1.25 CPU parent worked as an
aggregate limit, not as a guarantee that the runtime could use one CPU.
The connector did more work, but the runtime lost about 24% throughput
and its p95 more than tripled under simultaneous demand. This failed the
5% runtime gate in all three comparisons. Do not raise the connector cap
on a serving Brain or add shared placement machinery for this profile.

At 06:56 UTC the staging **host**, outside the endurance worker guest,
ran six fresh, network-disabled Java 21 pairs with the same local image
and two synthetic CPU workloads. No application entrypoint, model,
database, secret, external receiver or user traffic. These numbers measure
**CPU scheduling, not time to an AI answer or business API latency**.
The guest did not have room for another full Brain. The host and guest
share physical CPUs, so the overlapping period is not an idle baseline.

| Busy role(s) | Measured role | Fixed units / 4 s | Shared units / 4 s | Fixed p95 ms | Shared p95 ms |
| --- | --- | ---: | ---: | ---: | ---: |
| Runtime only | Runtime | 395 | 398 | 10.66 | 10.26 |
| Connector only | Connector | 101 | 201 | 85.28 | 59.91 |
| Both | Runtime | 396 | 302 | 10.52 | 34.67 |
| Both | Connector | 101 | 202 | 85.14 | 59.92 |

Each unit consumes 10 ms of Java thread CPU. Reported p95 is elapsed
time per unit, including stalls. Medians of three runs per condition;
order fixed, shared, shared, fixed, fixed, shared. One final unit can
finish after the four-second window. The loaded shared parent recorded
5.03-5.06 CPU seconds including accounting overhead and that final unit.
It throttled even while the runtime child's own throttled counter stayed
at zero. The connector could use its full half CPU on another core;
the 400:100 weights did not reserve a runtime minimum. With both busy
the runtime completed 386-397 units fixed versus 301-302 shared.

**Reproduction:** [emitter](lab/staging_cpu_pair.py) and [Java workload](lab/CpuPairProbe.java).
From this directory, supply the exact ID of a pre-reviewed local Java 21
image, not a tag. Compile with JDK 21. Review the emitted program before
running it on the isolated Linux test host only.

```sh
python3 -IB lab/staging_cpu_pair.py --emit "$IMAGE_ID" ABBAAB
```

The emitter does not contact staging. The emitted program uses Docker
with the systemd driver and cgroup v2. Check neighbor health and confirm
a quiet interval before starting. It creates a unique transient systemd
slice per shared run, verifies its effective period, quota, burst setting
and weight, then starts each role at the original cap. Only after verifying
both members does it raise the disposable connector cap. Docker shares
5,776 and 1,024 produced effective weights 400 and 100 on this host;
4,096 gave 303, not 400. [The conversion is nonlinear](https://github.com/opencontainers/cgroups/blob/main/utils.go).
Never assume the same conversion on another engine. The parent weight
was 200. Each shared run verified the return to 0.25 before cleanup.

Two exploratory 80 MiB probe runs were rejected for memory limit events
(one observed 61 MiB of file cache, 18 MiB anonymous, no OOM).
The six measured pairs each used 128 MiB per probe, 16 MiB Java heap,
no swap and no memory limit events. Minimum sampled host availability
was 790 MiB. These are **test harness limits only**, not Brain sizing.
Nine previously healthy host containers remained healthy. No probe
containers or temporary slices remained. The separate endurance service
stayed active. No paid calls or changes to existing allocations.

The deployed Coolify application job and API expose CPU shares and CPU
sets; inspection found no dedicated parent field in the reviewed app
path. The trial used Docker directly. It did **not** certify managed
recreation, reboots, production capacity or a full application pair.
The failed contention gate stops progression to those experiments.

## Original design and gates

### Motivation

Keep both JVMs, both containers and their separate memory limits. Try
sharing CPU **only** if Actions bursts are still slow after the independent
[compact and idle-work trials](BRAIN-RESOURCE-OPTIMIZATION.md). This is
a latency experiment, not a way to free RAM, reduce the host bill or
fit more Brains. Do not mix it into the current endurance run.

The following design is retained to explain the tested settings and
rejection criteria. Any other architecture or live use needs a new review.

## Why try it?

The [staging connector comparison](BRAIN-RESOURCE-OPTIMIZATION.md#staging-connector-comparison)
used an authenticated action against a local receiver. With compact JVM
settings, moving just the connector from 0.25 to 0.50 CPU cut p95 at
eight clients from 404/354 to 196/176 ms across two passes. Startup fell
from 74.76 to 33.73 seconds. Peak usage stayed near 165 MiB. One cold
start per setting is insufficient to set policy. That experiment bought
the connector a larger independent cap; **it did not test shared CPU**.
Neither slow third-party APIs nor model response times were measured.

Today the two JVMs can already run on the same physical CPUs. The
two-CPU staging worker uses cgroup v2 with the systemd driver. The JVMs
are siblings under system.slice with weight 100 each. CPU bandwidth left
unused by one is available to other work on the host, but a connector at
its own 0.25 limit cannot consume more, even if the runtime is idle.

| Option | Runtime / connector ceilings | Pair / with DB | Tradeoff |
| --- | --- | --- | --- |
| Keep fixed caps | 1.00 / 0.25 | 1.25 / 1.50 | Portable baseline and rollback. Best for light use. |
| Larger independent connector | 1.00 / 0.50 | 1.50 / 1.75 | Simpler fallback for a measured busy integration. Costs 0.25 extra in placement; review separately. |
| Proposed per-pair parent | 1.00 / 0.50, bounded together | 1.25 / 1.50 | Faster connector bursts are possible without increasing total admitted CPU. Simultaneous demand can delay the runtime. |

Do not reduce the runtime to 0.75, pin both to one core, merge JVMs,
share heaps or pool customers. Those would change the question being tested.

## Proposed allocation

One parent for exactly one **owner, Brain, target, release generation and
replica** on one worker. No pooling across releases, workers or replicas.
Figures below are desired effective kernel values, not Docker CLI flags.

```text
Worker
  Brain A, generation 1, replica 1       cpu.max 125000 100000
    runtime                             cpu.max 100000 100000   weight 400
    Actions connector                   cpu.max  50000 100000   weight 100
  Brain A database, outside parent      cpu.max  25000 100000
  Indexers, vector store, other jobs    individual limits as today
  Brain B                               independent placement
```

In a 100 ms period the pair can consume up to 125 ms of CPU time
across cores, with the connector limited to 50 ms and runtime to 100 ms.
Do not enable extra burst credits. Retain CPU sets, JVM-visible processor
counts, memory reservations, hard limits and swap policy. Use the same
memory profile in both arms: full 1,024/768/512 MiB or, if independently
qualified, compact 768/512/512 MiB for runtime/connector/database.

| Example demand (CPU) | Expected behavior, not a guarantee |
| --- | --- |
| Runtime 0.05, connector 0.45 | Connector can exceed 0.25, up to 0.50. No runtime quota change. |
| Runtime 1.00, connector 0.05 | Runtime still cannot exceed 1.00. |
| Runtime 1.00, connector 0.50 | At least 0.25 cannot be served within a sustained 1.25 budget. The parent can throttle both. |
| Neighbor is busy | Ancestor pressure and scheduling can further reduce throughput. Compare the neighbor with and without the parent. |

The [kernel's CPU controller](https://docs.kernel.org/admin-guide/cgroup-v2.html#cpu)
distinguishes relative weights from bandwidth limits. A 4:1 preference
is **not** a minimum 1.00/0.25 guarantee. On multiple cores both children
can run concurrently and use up the parent's allowance early. A new
parent also changes how the pair competes with its siblings. Record
ancestor limits, weights, available CPUs and contention; calibrate parent
weight against an identical independently capped pair. Do not infer
fairness from the sum of two weights.

## What would have to change

1. **Prove the deployment mechanism first.** On a disposable worker,
   verify cgroup v2, delegated CPU controller, systemd driver, CPU period
   and effective parent path. [Docker supports a cgroup parent](https://docs.docker.com/reference/cli/docker/container/run/#specify-custom-cgroups---cgroup-parent)
   but that is not proof that this Coolify version preserves it. Prove a
   documented per-application path for create, update, recreate and boot.
   The [current API client](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyApiClient.java)
   maps CPU caps and CPU sets, not verified parent membership and weights.
   If preservation or attestation fails, stop. No global Docker parent,
   arbitrary run arguments, moving live PIDs, privileged app, mounted
   Docker socket or permission expansion.
2. **Installer and worker.** The [worker installer](../coolify/deployment-host)
   would advertise a versioned capability only after the probe passes.
   A trusted worker component would create an opaque, bounded systemd
   slice from a verified placement, before either child starts. Couple
   restart ordering to slice availability, including daemon and host
   restarts. Verify effective weights rather than assuming Docker shares
   equal kernel weights. Do not accept user-supplied paths or shell text.
   [Self-installation](../self-hosted) and Docker export retain separate
   caps by default. Unsupported hosts must never silently widen a quota.
3. **One reviewed resource profile.** Store the profile version, hard
   caps, period, CPU weights, role list, required worker capability and
   combined demand in the release fingerprint. Create the worker-local
   placement ID separately on each rebuild. Existing Brains, custom
   overrides, special topologies and non-Coolify targets stay unchanged.
   A changed profile or missing capability requires a reviewed fallback,
   not an implicit substitution.
4. **Admission.** Resolve the same totals in [deployment demand](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/operations/DeploymentOperationsService.java),
   [composition review](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/customerselfservice/service/CustomerReviewedCompositionService.java)
   and [operations contracts](../../product-services/deployment-operations-service/src/main/java/com/loomai/operations/model/OperationsContracts.java).
   Charge 1.25 for the verified pair once, 0.25 for its DB, and each
   additional role separately. No discount on RAM. Admit both generations
   during replacement or serialize the replacement. Never start duplicate
   writers or let an overlapping replica borrow the current pair's quota.
5. **Provision and verify.** [CoolifyDeploymentProvider](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java)
   would place the two roles together. First validate the parent cap and
   create children at no more than their original independent quotas.
   Check the actual memberships and settings on the worker. Widen the
   connector only if the controller can do so without an unguarded
   recreation. Before readiness, extend [capacity verification](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyApplicationCapacity.java)
   with fresh worker evidence tied to placement, container IDs and boot.
   Check actual parent and ancestor limits, period, weights, CPU set,
   memory, swap and role ownership. Do not accept desired settings alone.
6. **Operate and recover.** Recheck after every restart and replacement.
   Drift, missing proof or stale evidence blocks promotion. For a lost
   cap, restore the connector's independent 0.25 ceiling immediately or
   stop the affected candidate if restoration cannot be proven. Refuse
   pooled startup if that guarantee is not enforceable. Alert and keep
   the known-good generation available. Delete only verified empty slices
   owned by the retired placement. A crash rebuild on another server
   must repeat the capability check and create a fresh parent.

## Qualification after approval

Compare fixed versus pooled on the same hardware and release, identical
data, JVM options, probes and polling. Use private local receivers and
offline embeddings, no paid AI, customer writes or external callbacks.
Alternate the order, at least five cold starts per variant and three
matched repetitions per steady workload. Collect raw paired results.

| Stage | Exercise | Evidence required |
| --- | --- | --- |
| Disposable Linux | Saturate each role, then both; run an identical neighboring pair | Per-child and parent CPU time, throttled time and periods, pressure, host idle and neighbor latency. Validate caps across multiple periods, not one sample. |
| Application | 30 min idle, 200 authenticated action reads per concurrency 1/4/8, concurrent retrieval, slow receiver, failed requests and local replay-safe mock writes | p50/p95/p99, completed requests, errors, per-request CPU, owner refusals and receipts. No double execution. |
| Background work | Simultaneous indexing and connector bursts with the approved staging fixture | Exact document/vector counts, isolation checks, indexing duration, peak RAM, memory events, health deadlines. |
| Coolify lifecycle | Recreate one child, restart controller/worker, simulate missing slice and stale proof, collide two placements, interrupt replacement and roll back | No widened unbounded child, orphan group, readiness before verification, cross-owner membership or unaccounted overlap. |
| Isolated endurance | Repeat mixed 24 h with a neighbor and a controlled overlap | Per-window drift, startup/recovery times, restarts, CPU/request, fairness and role limits. No production traffic. |

**Go only if** connector p95 improves at least 10% or connector throttled
time per completed request falls at least 25% at matched load, with no
more than 5% regression in runtime p95, neighbor p95 or pair CPU per
completed request. Inspect parent stalls separately; moving throttling
to the parent is not a win. Require at least baseline throughput, no
new timeouts/errors, no missed checks, no memory regressions outside
the [existing gates](BRAIN-RESOURCE-OPTIMIZATION.md#proposed-promotion-criteria)
and all restart, ownership and rollback checks passing. Inconclusive
results mean keep fixed caps.

**Rollback:** block further placements; drain the candidate, restore
the reviewed independent 1.00/0.25 settings before detaching the pair,
verify both caps and health, then restore routing and reconcile demand.
Retain database, vectors, credentials and action receipts. A failed
candidate must not change other Brains. No live rollout is part of this
proposal.
