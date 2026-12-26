# Smart Brain memory and CPU optimization

**Engineering decision record and qualification plan | 21 December 2026**

Status, 23 December: [opt-in JVM trials and local results](#opt-in-jvm-trials)
implemented. [Private staging comparison](#staging-runtime-comparison)
completed with real indexing and answers. [Extended sizing trial](#extended-staging-sizing-trial)
compares consumption with configured limits without new provider usage.
The [paired endurance trial](#paired-staging-endurance) was stopped by request
after five rounds to make the staging worker available. It did not qualify
the lower limits for rollout.
No serving allocations, deployments,
permissions, probe schedules or offers changed.
This extends the [20 December sizing trials](BRAIN-CAPACITY.md).
The [probe and scheduler changes](#local-checks-23-december-2026) are
local candidates, not part of the running trial. The [startup changes](#selective-startup-results)
are also local only. [Shared CPU](BRAIN-SHARED-CPU-PROPOSAL.md) failed
the isolated staging contention test. Keep fixed limits, Actions and the separate connector.
The [lightweight standalone connector](#staging-package-comparison-23-december-2026)
saved 12.1 MiB warm on staging but exposed a recurring latency spike.
Keep it a candidate, not a default. The
[opt-in embedded connector](EMBEDDED-CONNECTOR-RESULTS.md) was implemented
and tested privately on staging. The short comparison saved about 160 MiB
and reduced read CPU; it did not qualify a new allocation or default.

[Measurements](#1-production-observations) |
[Memory causes](#2-why-memory-stays-high) |
[CPU experiments](#cpu-experiments-in-order) |
[Sharing budgets](#4-can-the-two-jvms-share-resources) |
[JVM tuning](#5-memory-keep-the-two-jvm-architecture-first) |
[Sizing and placement](#6-profiles-placement-and-self-installation) |
[Release gates](#7-qualification-release-and-rollback)

## Decision

**Keep separate processes and independent limits by default.** Embedded
is an explicit placement for eligible new installations, not a change
to existing allocations.

- They already run on the same worker, on the same four logical CPUs, using
  the same image within each pair. They do not own dedicated cores or use
  their full configured memory at startup.
- A common Linux control group (cgroup) can give one Brain a CPU budget
  that either Java process can use. It cannot merge their heaps. Our
  current deployment adapter has no verified per-Brain parent-group path.
- The most promising CPU experiment is cheaper health checking. The
  strongest memory opportunities are tuning the two JVMs and avoiding unused
  startup work. Removing the connector is out of scope, even for Brains
  that currently use only knowledge.
- For a small Brain retaining both JVMs, test **1,664 MiB instead of 2,304
  MiB in total limits** including its database. This is 640 MiB (27.8%)
  less potential capacity per deployment, **not** 640 MiB of freed RAM.
  Keep CPU ceilings unchanged in that first experiment. Do not use this
  profile for every workload.

### How to read the numbers

One MiB is 1,048,576 bytes. 1,000 millicores (mCPU) is one CPU-second
per second. A quota bounds sustained consumption over scheduler periods;
it does not reserve idle cores. A hard memory limit is not a measurement.
The process, the container and the scheduler each answer different questions.

| Question | Measurement | What not to infer |
| --- | --- | --- |
| What will placement accept? | Reviewed offer topology, role limits, worker headroom and concurrent deployments | A free-memory snapshot is not permission to admit more workloads. |
| What is charged to this container? | cgroup memory.current, memory.peak and events | A lifetime high includes cache and may predate the observation. |
| How much was active during the sample? | max(0, memory.current - inactive_file), summed across roles before taking the maximum | Not an exact measure of unreclaimable memory or a load-test peak. |
| Which pages are shared? | Process proportional set size (PSS); private and anonymous pages from Linux smaps | Do not add PSS to cgroup memory, heap or Docker stats. |
| What does Java use? | Heap used and capacity, metaspace used, GC events, thread and class counters | An unused heap region is not necessarily resident or immediately returned to Linux. |
| What costs CPU? | cgroup CPU-time deltas, probe windows, thread CPU and throttling | A throttled period is not a whole period of lost work. |

## 1. Production observations

Two four-vCPU Linux workers, systemd cgroup v2, Java 21.0.13.1. Worker
samples started at 03:46:39 and 03:46:45 UTC. They ran for 180.6-180.9 s
at approximately 1 Hz. No load was injected. These are quiet-period
observations, not proof that zero traffic arrived. Runtime and connector
share image ID prefixes within a pair: Vega `3654a0a43584`, ProdUS
`bfc9fafb050b`; Build with AI `e1e4ab283cfb`; databases `e7642ac3e515`.
These are local image identifiers, not registry pull references.

| Brain | Runtime + connector + PostgreSQL limits (MiB) | Highest same-sample total (MiB) | Mean mCPU | Sum of CPU ceilings |
| --- | ---: | ---: | ---: | ---: |
| Vega | 1,024 + 768 + 512 | 858.3 | 24.1 | 1.50 |
| ProdUS | 1,024 + 768 + 512 | 898.2 | 47.2 | 1.50 |
| Build with AI | 768 + no connector + 352 | 590.1 | 11.9 | 2.10 |

No dedicated local vector store or sync runner was counted for these three.
Add those explicitly when present. Build with AI is a different release and
workload; the difference is not an A/B measure of removing a connector.
No swap usage, cgroup OOM kills or Docker restarts observed for these roles.
A three-minute sample cannot establish a leak or prove its absence.

**First candidate:** a disposable Vega-like configuration with no business
traffic, keeping both JVMs. Leave ProdUS on its current profile. For a
768 MiB limit, a 20% safety margin means 614.4 MiB. Even the *minimum*
ProdUS runtime working set in this sample was 616.4 MiB. It would already
miss that target at the current JVM settings. Vega's larger lifetime high
also requires a clean start and stress comparison before any change.

| Role | Working range (MiB) | Lifetime high incl. cache (MiB) | Mean / p95 / max mCPU, 1 s samples | Throttled / active periods | Throttled seconds |
| --- | ---: | ---: | ---: | ---: | ---: |
| Vega runtime | 574.6-575.8 | 692.8 | 10.1 / 64.6 / 91.0 | 0 / 1,056 | 0 |
| Vega connector | 231.1-233.3 | 263.8 | 8.0 / 66.7 / 76.0 | 33 / 617 | 1.85 |
| Vega PostgreSQL | 50.4-52.3 | 93.2 | 6.0 / 42.3 / 71.9 | 21 / 480 | 1.21 |
| ProdUS runtime | 616.4-620.6 | 624.3 | 14.3 / 89.5 / 117.2 | 1 / 1,237 | 0.001 |
| ProdUS connector | 226.0-230.2 | 233.7 | 12.0 / 94.6 / 127.8 | 60 / 812 | 4.29 |
| ProdUS PostgreSQL | 51.3-55.6 | 117.9 | 20.8 / 106.3 / 121.6 | 112 / 712 | 8.63 |
| Build with AI runtime | 519.7-530.1 | 558.8 | 11.0 / 62.6 / 190.0 | 0 / 803 | 0 |
| Build with AI PostgreSQL | 59.9-60.3 | 135.9 | 0.9 / 7.6 / 13.4 | 0 / 92 | 0 |

CPU uses the change in `usage_usec` divided by elapsed microseconds, times
1,000. p95 is the sorted one-second sample at zero-based index floor(0.95N).
Throttling counters come from `cpu.stat`; they are not request latency.
The connector and DB can each use 25 ms per 100 ms period. A short burst
can exhaust that before the end of a period even when the 1 s average is
well below 250 mCPU. Cutting quotas to match the means would amplify this.

Separately, an offline Support runtime's PostgreSQL and Weaviate were still
running: about 73 MiB combined working highs, 8.4 mCPU and 1,152 MiB in
combined limits. Before parking any dependency, verify owner, active
bindings, scheduled work and restore path. Keep volumes. Do not count those
limits as reclaimed memory or assume inactive dependencies are disposable.

## 2. Why memory stays high

The JVMs were using the Serial collector. Both standard runtimes had
`-Xms64m -Xmx768m`; both connectors had `-Xms32m -Xmx512m`. Each JVM
saw one processor via `-XX:ActiveProcessorCount=1`. This setting guides
JVM ergonomics, not OS affinity. Build with AI used a 384 MiB maximum
heap and 64 MiB each for direct buffers and reserved code cache.

| Java process | Heap used start -> end / capacity (MiB) | Metaspace used (MiB) | PSS / anonymous PSS (MiB) | Loaded class counter | Threads |
| --- | ---: | ---: | ---: | ---: | ---: |
| Vega runtime | 91.7 -> 111.4 / 236.4 | 148.9 | 568.9 / 560.1 | 27,769 | 47 |
| Vega connector | 42.3 -> 43.6 / 62.2 | 64.2 | 235.9 / 226.9 | 12,314 | 35 |
| ProdUS runtime | 161.6 -> 112.4 / 263.4 | 160.4 | 625.8 / 612.5 | 29,394 | 58 |
| ProdUS connector | 31.7 -> 33.0 / 61.6 | 60.9 | 236.4 / 223.7 | 11,725 | 35 |
| Build with AI runtime | 110.7 -> 113.8 / 210.9 | 153.0 | 529.3 / 520.5 | 28,749 | 49 |

**Direct evidence:** in a window with one young collection (~6.2 ms), the
ProdUS runtime's heap usage ended 49.2 MiB below its start. Heap capacity
stayed 263.4 MiB and its container working set stayed above 616 MiB.
No full GC occurred in any sample. An application can free Java objects
without returning the corresponding pages to the OS. Forcing GC or adding
G1-specific flags to these Serial deployments is not the remedy.

**What is shared today:** across ProdUS's two processes, 836.2 of 862.2 MiB
of PSS was anonymous (97%). A separate mapping check found about 15 MiB
of clean shared pages in libjvm per process and an existing mapped JDK
class archive in each. The archive already exists; merely enabling default
CDS is not a new optimization. Most pages are process-local. The 145.4 MiB
of used heap at the end is not the total memory cost. Other consumers include
class metadata, heap slack, compiled code, thread stacks, GC and native
allocations. Do not label the arithmetic remainder as wasted memory.
Measure those categories on an isolated clone, not by guessing from RSS.

**Packaging vs. initialization:** the deployed runtime includes 438 nested
JARs (~453 MiB); the connector 116 (~67 MiB). On each worker 115 connector
JARs (~66.8 MiB) match runtime entries by name, length and ZIP CRC. This is
a packaging comparison, not a code-integrity check, loaded-class inventory
or savings estimate. Both roles already use the same image layers. The
runtime packages multiple vector adapters; that does not prove they all
initialize. The connector already excludes automatic JPA, Hibernate and
data source setup. Its JDBC persistence bean is conditional. Verify actual
class initialization before removing dependencies.

**Specific candidates:** all three runtimes had 11 Quartz-named threads,
12 HTTP NIO threads and 10 established TCP connections to port 5432 in
their network namespace. Both connectors had 12 HTTP NIO threads and no
such database sockets. These are counts, not per-thread memory or SQL
activity. Vega and ProdUS explicitly disabled the Smart Brain scheduling
feature, yet the Quartz threads existed. Auto-start and constructing a
scheduler are separate. The runtime's persistent scheduler retirement
check is a dependency; never bypass it to save threads.

## 3. CPU: measure the background work first

An overlapping 100 s sample starting at 03:48:10/17 UTC used 200 ms bins
of CPU time and Docker health log timestamps. A bin counted once if it
overlapped a complete check on that container. The measurement used
timestamps and exit codes, not health log bodies. All observed checks
succeeded. These are correlations: bins include other work, and this
interval is not independent of the 180 s sample.

| Container | Interval | Checks | Time in bins (s) | CPU in bins / total (CPU-s) | Share |
| --- | ---: | ---: | ---: | ---: | ---: |
| Vega runtime | 10 s | 10 | 2.8 | 0.561 / 0.986 | 57% |
| Vega connector | 10 s | 10 | 3.8 | 0.610 / 0.780 | 78% |
| Vega database | 15 s | 7 | 2.6 | 0.415 / 0.648 | 64% |
| ProdUS runtime | 10 s | 9 | 2.8 | 0.773 / 1.454 | 53% |
| ProdUS connector | 10 s | 10 | 5.2 | 0.963 / 1.204 | 80% |
| ProdUS database | 5 s | 19 | 9.6 | 1.775 / 2.048 | 87% |
| Build with AI runtime | 8 s | 13 | 3.6 | 0.745 / 1.267 | 59% |
| Build with AI database | No Docker probe seen | 0 | 0 | 0 / 0.102 | n/a |

Across all three roles, **65.7% of Vega and 74.6% of ProdUS CPU time**
coincided with their respective check windows. That does **not** mean
we can eliminate that percentage. Absolute CPU is small: ProdUS consumed
4.71 CPU-seconds across three containers in 100 s. Its Java processes
alone used about 1.69 CPU-seconds in the longer sample versus 4.76 for
their two cgroups. Process startup for probes is a plausible contributor;
container-level accounting captures short-lived processes the JVM misses.

### CPU experiments in order

1. **Probe cost, not just frequency.** Reproduce the real HTTP liveness
   check and authenticated database SELECT on a disposable worker. Compare
   current probes against a cheaper equivalent command at the same interval
   first. Count executions, CPU/check, timeouts, missed failures and actual
   time to remove and restore an unhealthy instance. Do not replace a SQL
   check with a port ping or remove readiness, authorization or dependency
   verification. Keep secrets out of command arguments and metrics.
2. **Cadence.** For the 5 s database, trial 10 s then 15 s separately.
   For 10 s application checks, trial 15 s then 20 s. Keep fast startup
   probes where the deployed Docker/Coolify version supports them. Recompute
   retries and verify the failure-detection deadline including probe
   timeout, not just interval times retries. For example, 10 s x 18 and
   20 s x 9 have the same nominal retry window but different first-detection
   and timeout behavior. Measure both fast failures and hangs. Do not
   change an interval if the existing deadline cannot be met. The current
   application adapter exposes these settings; the DB settings record
   does not expose probe cadence. Verify who owns the DB check before
   adding a supported setting. Do not patch running containers by hand.
3. **Scheduled work.** Record wakeups and useful jobs per minute. The
   connector's sync and webhook retry methods tick every 10 s by default.
   The one-second channel worker is conditional and disabled in both
   measured connectors. The runtime also guards optional workers. Only
   suppress verified empty jobs. Use bounded idle backoff with immediate
   wake-up on new work where safe. Preserve retry deadlines, leases,
   authorization refresh, cancellations, webhooks, indexing and handoff.
4. **Burst handling.** Preserve one runtime CPU. Compare the current 0.25
   connector ceiling against weighted access within one capped pair below.
   Stagger cold starts, indexing and recovery on the same host. Measure
   CPU-seconds per startup, qualified answer, connector call and 1,000
   indexed chunks, not only mean percentage or wall time waiting on APIs.
   Measure system CPU and Docker/monitoring overhead on the host as well.

## 4. Can the two JVMs share resources?

Yes for CPU, yes for a combined memory **ceiling**, no for a common Java
heap. A shared budget and a smaller working set are different objectives.

| Arrangement | What actually changes | Decision |
| --- | --- | --- |
| Two containers on the same worker today | CPUs 0-3 available to each. Sibling groups under system.slice. Each has a separate quota and address space. | Keep as baseline. No need to buy or pin another CPU. |
| Two containers under one per-Brain parent | Share CPU bandwidth with child weights. Keep network, secrets, health and restart boundaries. | Rejected after the staging prototype: runtime stalls under simultaneous load. |
| Both JVMs in one container | Common quota but still two VMs, heaps, class loaders and collectors. Harder to supervise and isolate secrets, health and restarts. | Reject. Does not solve the observed private memory use. |
| One JVM with an embedded connector | Could share framework objects, threads and a heap. Changes failure isolation and access to credentials. | Separate architecture project only if measurements justify it. |
| One connector or runtime shared by customers | Larger trust boundary and noisy-neighbor risk; needs tenant-aware state, pools, identity and fairness. | Not part of this optimization. |

### Shared CPU prototype: same total, more flexibility

See the [decision, rollout design and stop conditions](BRAIN-SHARED-CPU-PROPOSAL.md).
The staging prototype was approved and tested with disposable JVMs only.
Do not enable the profile or continue to application rollout.

Use one parent **per reviewed Brain deployment and target**, not a shared
customer-wide pool. The following is a lab specification, not an existing
Console switch. Units for `cpu.max` are microseconds.

```text
Worker (systemd, cgroup v2)
  Brain A application slice                   cpu.max 125000 100000
    runtime container                         cpu.max 100000 100000  cpu.weight 400
    connector container                       cpu.max  50000 100000  cpu.weight 100
  Brain A PostgreSQL (outside application slice)       25000 100000
  Optional vector / indexing services         admitted separately
  Brain B application slice                   independent budget
```

Use child CPU weights **400 runtime : 100 connector**. At full demand
the parent bounds their aggregate to 1.25 CPUs, as today. When the
runtime is quiet the connector can burst up to 0.50 rather than 0.25.
The runtime can still reach one CPU. Weights express relative priority
under contention, not a guaranteed minimum or a substitute for a hard cap.
Keep total including the database at 1.50. Test a 1.00 pair only as a
separate density experiment after measuring simultaneous demand. Never
lower both children to 0.50 or pin them to one CPU to simulate sharing.

The kernel already lets other workloads use idle CPU. A shared limit
changes **where a busy service is throttled**, not how many instructions
its code executes. It may improve burst latency without reducing CPU time.
Do not increase the connector's individual quota unless the parent cap is
verified, or a separately approved larger topology covers the sum.

### Shared memory: keep independent protection

The observed standard pair has 1,024 + 768 MiB hard limits and 512 + 384
MiB of `memory.low` protection. Low protection is best effort, subject to
ancestors and pressure, not an up-front allocation. Both had no explicit
`memory.high` threshold. A parent `memory.max` of 1,792 MiB adds no savings
by itself. For the small pair, retain 768 + 512 MiB child limits and
budget at least their sum (1,280 MiB) before adding the database.

Do **not** put both under a 900 MiB parent because they once fit when
quiet. A connector spike could trigger reclaim or an OOM kill in the
runtime. Java does not automatically lend heap capacity to another JVM.
Do not share swap as a capacity strategy. Observe parent and child
`memory.events`, pressure, swap and GC. Avoid a tighter parent hard limit
unless paired peak, failure and recovery testing proves isolation.

### Provider work required to enable a parent

1. The trusted deployment plan must assign a stable, opaque per-placement
   group identifier. Resolve it on the worker from verified ownership and
   release metadata, never a customer-provided cgroup path or Docker flags.
   Confirm both processes land on the same worker. Reject unsupported
   multi-host placement for this mode.
2. Test a systemd-managed slice with the host's cgroup driver, Docker
   parent selection and the pinned Coolify create/update/recreate path.
   Read back both container memberships, parent limits, child weights,
   CPU sets, memory protection and restart behavior. No privileged app,
   Docker socket mount, post-start PID moving or raw run-option injection.
3. Keep database, vector and bulk jobs independently bounded. Admit the
   whole group once, including per-release overlap; never silently discount
   a replica or double-subtract the same capacity. Use a separate admitted
   slice for a rolling replacement or serialize it. Verify worker reboot,
   interrupted deployment, rollback and cleanup of empty groups.
4. Until every path preserves the parent, keep current separate caps.
   If proof is missing, refuse the pooled profile before launch or use a
   separately qualified independent profile with the original quotas.
   Do not rely on a common image, project, network or CPU set as evidence.

## 5. Memory: keep the two-JVM architecture first

### M1. Attribute the footprint on a disposable copy

Use the deployed image digest and configuration shape with synthetic,
scoped substitutes, no production secrets and no outbound customer writes.
Capture cold start, 30 min idle, warm traffic, indexing, 30 min idle after
traffic and restart. Compare each role with a no-instrumentation control.

- In a diagnostic build only, enable `-XX:NativeMemoryTracking=summary`.
  Use a matching JDK 21 and same unprivileged JVM user. The production
  image is a JRE; do not assume `jcmd` is included or attach in production.
- At readiness run `jcmd <pid> VM.native_memory baseline`. After each
  phase collect `jcmd <pid> VM.native_memory summary.diff scale=KB`,
  `jcmd <pid> GC.heap_info` and `jcmd <pid> Compiler.codecache`. Compare
  *committed*, not reserved virtual address space. Record platform and
  framework thread counts, connection counts, GC pauses, CPU and pressure.
  NMT misses some native allocations; reconcile with smaps and cgroups.
- Use a short JFR recording and class-load log on a separate synthetic run
  to rank class origins, allocations, lock waits, compilation and socket
  waits. Record Spring bean counts by feature and condition outcomes,
  never credentials, prompts, documents or customer request contents.
  No public diagnostics endpoints. Discard raw traces after aggregation.
- A leak investigation needs a rising post-GC live set or growing native
  allocation category over repeated identical cycles. A flat idle RSS or
  a single sample before GC is insufficient.

### M2. Tune heap and non-heap together

| Role | Current standard ceiling / max heap | Small trial ceiling / max heap | Other trial settings |
| --- | ---: | ---: | --- |
| Runtime | 1,024 / 768 MiB | 768 / 384 MiB | Xms 64 MiB, one visible CPU, 64 MiB direct buffers and 64 MiB code cache |
| Connector | 768 / 512 MiB | 512 / 288 MiB | Xms 32 MiB, one visible CPU, same direct and code limits |
| PostgreSQL | 512 MiB / n/a | 384 MiB / n/a | Test with persistent storage, queries and recovery; retain 512 until qualified |

The [paired lab evidence](BRAIN-CAPACITY.md) is limited. A fresh 14-file
Support run reached 595.4 vs 671.3 MiB runtime peak. Readiness took 51.6
vs 50.5 s. The one chat took 10.8 vs 8.6 s, so latency parity is **not**
proved. A separate connector startup-only run reached 198.2 vs 231.4 MiB
with no business calls. Do not add the differences as one measured saving.
The reduced CPU trial took 81.1 s to start and consumed 87.7 runtime
CPU-seconds vs 73.9 on the balanced trial. Multiple parameters differed.

For small workloads first keep the 512 MiB DB and change the runtime
alone; then the connector; then test the smaller DB. Stage the direct and
code caps separately if diagnosing failures. A maximum heap is not RSS.
Watch direct-buffer exhaustion, compilation disabled/code cache full,
full collections, stack errors, query stalls and native OOM. Do not cap
metaspace at its observed usage or shrink thread stacks blindly. If a
larger role needs more room, return it to its original profile.

### Opt-in JVM trials

**Keep both profiles opt-in.** The extended resource trials below improve
the evidence for compact settings. Full-load headroom, simultaneous
indexing and chat, endurance and recovery are not yet qualified.
Sharing CPU/memory between containers, merging JVMs, omitting the REST
connector and changing the deployment architecture require separate approval.

In an operator-owned Coolify target's resource defaults, select
`runtimeJvmProfile` or `connectorJvmProfile` independently. By default
these are target-wide settings, not a per-Brain switch: never trial them on a
shared destination. Leave both absent on existing targets. Example
**delta** to the isolated target for a runtime-only trial:

```json
{"runtimeJvmProfile": "compact-v1"}
```

For a future new-Brain rollout the provider also accepts
`brainJvmProfileCreatedFrom` as a zoned ISO-8601 instant alongside the
selectors. Set a future UTC boundary, not a backdated one. The Brain's
original creation time must be at or after the boundary. Older or undated
Brains retain the target's original Java options even on a later publish
or rebuild. An invalid boundary fails preflight. A boundary alone does
not enable a profile; removing only the boundary broadens a selected
profile to the whole target. Remove selectors first for rollback.
This guard covers JVM flags only, **not** target-wide container or
placement limits. No boundary or selector was enabled on a serving target.

| Selector | Runtime | Connector |
| --- | --- | --- |
| Absent | Original options, including any custom values | Original options, including any custom values |
| `idle-v1` | 2 spare Tomcat threads, Hikari minimum idle 1 | 2 spare Tomcat threads |
| `compact-v1` | Idle tuning, 384 MiB max heap | Idle tuning, 288 MiB max heap |

Compact also limits direct memory and reserved code cache to 64 MiB
**each**, and uses `-XX:TieredStopAtLevel=1` to reduce compilation work.
This trades away higher optimization tiers and may cost CPU on long-running
busy paths. Do not select it for sustained loads based on cold results.
Neither profile changes HTTP maximums, maximum JDBC connections, Quartz,
the vectorization runner, managed authoring service, database, admission
or Docker limits. Container ceilings are **not** reduced to the M2 trial
ceilings. Keep existing CPU and memory limits for the first comparisons.

Preflight and provisioning require the selected role's original Java
options to match the migration V234 baseline in the
[verified launch fixture](../../Platfrom/backend/src/test/resources/brain-jvm-profiles.json).
Unseeded installations (including a self-install without these JVM options)
and custom settings are not silently converted. Compact also requires a
parseable limit of at least 768 MiB for runtime or 512 MiB for connector.
Check for separate environment overrides before opting in: JVM system
properties take precedence over corresponding Spring environment defaults.
After the normal release, inspect the effective role options, limits and
health on the worker. **Rollback:** remove only the selector and reapply
the reviewed original release/settings. The provider writes the original
`JAVA_OPTS` again, rather than relying on a missing variable to clear it.

#### Local results, 23 December 2026

Two real Java 21 processes, Intel macOS, one JVM-visible processor each,
in-memory H2 and local synthetic configuration. No Docker quotas, external
services, customer requests, provider calls or business actions. The two
processes were started sequentially and remained live together. Each was
checked for readiness, then given 200 readiness requests at concurrency 8.
These exercise the HTTP stack, **not** an end-to-end Brain request.

The first instrumented run confirmed 10 -> 2 idle HTTP workers per role,
10 -> 1 configured minimum idle JDBC connections, and 11 Quartz threads
still present. Idle tuning alone did not materially reduce RSS. Smaller
heap/direct/code ceilings without the compilation change also had little
effect on local startup RSS. Do not infer savings from thread count alone.

Three starts per setting without native memory tracking (standard,
compact, compact, standard, then a separate compilation control, standard,
compact). Values are medians across starts. RSS is a process snapshot
before its burst, not a cgroup high or a steady-state measurement.

| Metric | Standard | Compact |
| --- | ---: | ---: |
| Runtime RSS | 519 MiB | 454 MiB |
| Connector RSS | 198 MiB | 166 MiB |
| Combined process CPU time through sampling | 38.38 s | 19.96 s |
| Runtime readiness request p95 | 10.09 ms | 8.97 ms |
| Connector readiness request p95 | 10.95 ms | 13.36 ms |

Connector p95 increased 22% in this small series, above the 10% gate.
A subsequent run of the checked-in harness did **not** reproduce the
regression (12.88 vs 11.16 ms). That run sampled both processes before
either burst: 721 MiB standard, 641 MiB compact, 722 MiB idle-only.
See the [staging connector comparison](#staging-connector-comparison);
process RSS can count shared pages twice. The next step after the isolated
runtime-only canary is the workload matrix in section 7, not changing
worker capacity. Keep the scheduler intact until the retirement and
persistent scheduling checks in M3 pass.

To repeat locally from the repository root with JDK 21, Maven and Node
on macOS/Linux (remove `-o` only if dependencies are not cached):

```sh
mvn -o -q -f ai-infrastructure-module/pom.xml -pl ai-fabric-runtime,ai-infrastructure-generic-rest-connector -DskipTests test-compile
mvn -o -q -f ai-infrastructure-module/pom.xml -pl ai-fabric-runtime,ai-infrastructure-generic-rest-connector -DincludeScope=runtime -Dmdep.outputFile=target/memory-lab-cp dependency:build-classpath
node infra/platform-database/tools/brain-jvm-lab.mjs standard compact-v1 idle-v1
```

### Staging runtime comparison

23 December 2026, one.com staging. Two successful cold runs (standard,
then compact-v1) using the **same** published v18 Support configuration
from Stockholm, verified 0.8.74 image, one CPU and 1,024 MiB. Used the
[private staging trial](lab/staging_runtime_trial.py) and the tested
profile fixture, not a change to the shared target. Each used an empty
temporary PostgreSQL and separate Weaviate, new signing keys and a metered
provider relay. No customer traffic, Desk handoff or action execution.
An initial sampler import error stopped a first attempt before provider
usage; cleanup ran and the sampler was corrected before these measurements.

| Runtime measurement | Standard | Compact v1 |
| --- | ---: | ---: |
| Trial setup through readiness, including fresh stores (s) | 83.23 | 59.59 |
| Runtime CPU through readiness (CPU-s) | 72.75 | 47.83 |
| Runtime CPU from readiness through checks and 15 s cooldown (CPU-s) | 39.81 | 26.76 |
| Post-readiness working set median / p99 (MiB) | 598.9 / 616.3 | 535.6 / 546.1 |
| Whole run memory.peak including cache (MiB) | 657.5 | 584.8 |
| Indexing from approved previews to active sources (s) | 59.28 | 56.34 |
| Retrieval, two real chat questions and access checks (s) | 21.81 | 18.72 |
| Post-readiness throttled periods / active periods | 186 / 1,131 | 66 / 1,054 |
| Memory limit hits / OOM kills / sampled swap | 0 / 0 / 0 | 0 / 0 / 0 |

Both rebuilt all 13 pinned S3 versions, producing 18 fresh vectors of
1,024 dimensions. Verified all tenant, owner, deployment, target, release
and approval metadata, two matching domain-guide passages among the first
five, answers citing the expected guides about TXT/CNAME and verifying
document indexing, no returned actions, access denials and private history.
The checks validate citations and key terms, not exhaustive answer quality.
Total new charges USD 0.04792677; the existing staging meter went from
22,484,810 to 70,411,580 nano USD. No spending limit changed.

Median working memory was 10.6% lower and total measured runtime CPU
33.7% lower. These are separate runs, not sustained throughput or p95
query results. The temporary stores, small corpus, network/provider
variability and run order limit the comparison. No promotion, smaller
container ceiling or change to worker admission follows from this alone.

### Staging connector comparison

The local p95 regression did **not** repeat under Linux. CPU throttling
was a visible bottleneck under sustained bursts in **both** profiles.
This is not proof of what caused a single noisy macOS observation.

The [connector trial](lab/staging_connector_trial.py) used the staging
image with 768 MiB, one isolated test instance at a time, no external
network, and no stored credentials. The upstream was a private HTTP
fixture serving one fixed catalogue record; requests went through the
real authenticated `POST /actions/execute` and outbound GET. An unsigned
attempt was rejected on each launch. No customer API or business write.

Two passes per launch: 48 sequential reads, 160 readiness requests at
concurrency 8, then 160 reads at concurrency 8, excluding warmups.
All 1,664 timed reads returned the expected price. Values below are p95
milliseconds for pass 1 / pass 2, not an average of percentiles.

| Profile | CPUs | Ready s | Peak MiB | Sequential GET via action | Readiness burst | Action burst |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Standard | 0.25 | 118.52 | 212.1 | 197 / 194 | 399 / 218 | 594 / 596 |
| Compact | 0.25 | 74.76 | 165.4 | 103 / 98 | 292 / 198 | 404 / 354 |
| Standard | 0.50 | 55.29 | 194.9 | 94 / 86 | 194 / 120 | 286 / 209 |
| Compact | 0.50 | 33.73 | 164.2 | 60 / 71 | 179 / 100 | 196 / 176 |

An earlier standard attempt hit the trial's 105 s deadline. The successful
runs allowed 180 s to start; serving probes did not change. No successful
run hit its memory limit or reported an OOM. In the quarter-CPU second
action burst, standard was throttled in 71/71 periods and compact in 43/43.
The scheduler still throttled every period at half a CPU (27/27 and 18/18),
but more work completed per period. The percentages are **not** the
fraction of wall time stalled. More CPU cut compact's p95 from 354 to
176 ms; the memory peaks differed by only 1.2 MiB. There is no evidence
here that assigning the connector extra RAM would fix burst latency.

Keep the serving quota unchanged. For frequent concurrent tool calls,
test a separate half-CPU connector class against the actual integration
and admission budget before rollout. Do not generalize to slow upstream
services, large responses, sustained JIT warmup or other Brains. The
comparison used one cold start per cell, with compact first at both
quotas. More repetitions in reversed order and representative payloads
are needed for a lasting decision. No shared CPU pool is required for
these tests.

### Repeating the staging trials

From this directory, `python3 -IB lab/staging_runtime_trial.py --emit standard`
emits a reviewed script for the **staging controller**; pipe it to the
operator's pinned staging SSH command running `sudo -n python3 -IBu -`.
Use `compact-v1` for the paired run. This uses the existing staging
recovery tools, approved catalog, meter and ledger. Check authorization
and remaining reservation headroom first; no resetting the meter on
retries. The serving recovery installation is not overwritten.

`python3 -IB lab/staging_connector_trial.py --emit standard` emits a script
for the **staging worker guest**, not the controller. Use its pinned
management connection and `python3 -IBu -`. Add `--half-cpu` to the local
emitter only for the disposable quota experiment. Run serially, inspect
cleanup between launches, and recheck the serving services afterwards.
The final check found the original Support runtime, connector and
authoring service still ready with unchanged start times. No trial
containers, temporary Brain directories or host trial networks/volumes
remained. The same published release was still verified on AWS.

### Extended staging sizing trial

23 December 2026, one.com staging. The purpose is sizing, **not** answer
quality. No further model calls or allowance changes. Serving services
were observed without changing their settings. Trial copies were disposable.

#### What the serving Brain actually uses

180.72 s quiet sample, simultaneous worker cgroup measurements. CPU limits
are ceilings, not cores held in reserve. Soft memory is a pressure setting,
not preallocated RAM. Placement budgeting against hard limits is a different
question from how many pages are resident today.

| Worker role | Hard / soft MiB | Working p50 / p99 MiB | CPU ceiling | Mean mCPU |
| --- | ---: | ---: | ---: | ---: |
| Runtime | 1,024 / 512 | 593.5 / 593.8 | 1 | 12.8 |
| Connector | 768 / 384 | 259.2 / 260.1 | 0.25 | 8.8 |
| PostgreSQL | 512 / 0 | 78.5 / 78.9 | 0.25 | 9.2 |
| Combined | 2,304 / 896 | 931.2 / 932.6 | 1.5 | 30.8 |

Combined peak 932.8 MiB, CPU p95/p99 77.0/121.7 mCPU. No observed swap,
limit hits or OOM kills. The associated vector service on the host measured
42.8 MiB median and 4.2 mCPU mean in a separate 75 s sample (640 MiB,
1 CPU cap); not simultaneous and excluded from the worker sum.

A single standard JVM snapshot helps explain the footprint. Runtime PSS
596.6 MiB (590.2 anonymous), 39 threads, 94.7 MiB used heap out of
240.9 MiB current capacity and 156.5 MiB used metaspace. Connector PSS
263.7 MiB (256.7 anonymous), 34 threads, 34.5 of 64.7 MiB heap and
69.1 MiB metaspace. These counters overlap; do not add them. Loaded
classes, compiled code, native allocations, stacks and previously touched
heap can stay resident with no active requests. A smaller hard limit by
itself does not force the process to use less.

#### Matched workload

Each role ran separately at its current CPU ceiling. For each of three
settings per role, rotate 1/4/8, 4/8/1 and 8/1/4 clients, 200 requests
per batch. Pool the 600 timings per concurrency level before calculating
percentiles. All 10,800 measured requests succeeded, excluding warm-ups.
These are not 10,800 AI answers or simultaneous loads on both roles.

- Runtime: use `lab/staging_runtime_trial.py --emit standard --resources`,
  repeat with `compact-v1 --resources`, then `compact-v1 --small`. Both
  flags use a private local embedding fixture, never the paid answer mode.
  This series ran compact first, standard second and small last. Rebuild all
  13 exact approved document versions from scratch per run with the real
  indexer, temporary PostgreSQL and Weaviate. Confirm 18 vectors x 1,024
  dimensions, source labels and access denials. Per run: 1,440 authenticated
  source-list reads and 360 retrieval proofs using a guide question;
  verify every result stays within the active set. The fixture uses
  normalized term buckets, not semantic embeddings. The temporary DB cap
  of 224 MiB is not a proposal to shrink the serving DB.
- Connector: use `lab/staging_connector_trial.py --emit standard --extended`,
  repeat with `compact-v1 --extended`, then `compact-v1 --small`. Real
  authenticated action execution against a network-isolated local GET
  receiver. Reject unsigned requests. No business writes.

| Connector at 0.25 CPU | Standard 768 | Compact 768 | Compact 512 |
| --- | ---: | ---: | ---: |
| Ready, elapsed / CPU seconds | 123.92 / 30.88 | 73.58 / 18.28 | 81.20 / 19.97 |
| Lifetime peak including cache, MiB | 211.1 | 178.1 | 215.6 |
| Batch CPU seconds including warm-up | 20.64 | 12.51 | 12.75 |
| Read p95 ms, 1 / 4 / 8 clients | 187.09 / 294.05 / 398.41 | 99.52 / 198.69 / 293.38 | 99.26 / 201.05 / 299.94 |
| Read p99 ms, 1 / 4 / 8 clients | 197.96 / 302.12 / 499.88 | 189.69 / 290.50 / 308.03 | 123.04 / 208.23 / 408.60 |

Compact at the **same cap** reduced connector batch CPU by 39.4% and
peak by 15.6% in this run. The smaller cap did not repeat the peak
saving. All three showed throttling under bursts. Keep the CPU ceiling;
reducing it to the idle average would make bursts and startup worse.

| Runtime at 1 CPU | Standard 1,024 | Compact 1,024 | Compact 768 |
| --- | ---: | ---: | ---: |
| Setup through readiness, elapsed / runtime CPU seconds | 87.15 / 75.52 | 61.52 / 50.60 | 64.08 / 49.69 |
| Indexing elapsed seconds, approved previews to active sources | 56.13 | 55.92 | 52.82 |
| CPU seconds for indexing plus access and retrieval checks | 30.68 | 24.43 | 23.68 |
| Read phase CPU seconds including pauses | 17.65 | 10.14 | 9.65 |
| Read phase working p50 / p99 MiB | 621.5 / 625.2 | 547.8 / 549.8 | 560.6 / 562.8 |
| Two-minute cooldown working p50 / p99 MiB | 626.0 / 626.5 | 548.8 / 549.2 | 560.8 / 561.1 |
| Cooldown CPU seconds | 4.83 | 2.87 | 3.19 |
| Lifetime peak including cache, MiB | 644.6 | 552.2 | 603.7 |
| Read p95 ms, 1 / 4 / 8 clients | 51.49 / 72.15 / 104.94 | 14.33 / 51.57 / 84.55 | 14.36 / 55.95 / 87.18 |
| Read p99 ms, 1 / 4 / 8 clients | 65.08 / 86.49 / 155.14 | 26.33 / 66.69 / 99.69 | 29.69 / 70.49 / 120.67 |

At unchanged limits, compact reduced runtime read CPU by 42.5% and median
cooldown memory by 77.2 MiB (12.3%). At 768 MiB, the p99 working set left
26.7% free; the lifetime peak left 21.4%. CPU reached 996 mCPU during
the run, so do not cut its ceiling either. Both reduced-cap runs passed
the short headroom check. No OOM kills, memory-limit hits or observed
swap in these trials. The serving release remained verified and healthy,
the staging meter stayed at 70,411,580 nano USD, and cleanup checks found
no leftover test containers, trial directories, networks or volumes.

**Decision:** retain the current defaults. A candidate 768 + 512 + 512 MiB
worker envelope would budget 1,792 instead of 2,304 MiB, a 512 MiB (22.2%)
placement saving, not 512 MiB of recovered RAM. The strongest evidence
is for tuning JVMs first, not squeezing limits. Each setting had only
one cold run here. Before promoting, repeat the cold runs, 30-minute
quiet samples, larger-corpus and combined workloads, failure/recovery,
and the 24-hour neighbor test in section 7. These resource checks can
use local doubles. The earlier serial AI answers do not establish live
concurrent answer latency or quality at smaller limits.

### Paired staging endurance

Launched 23 December 2026 on the private staging controller. This is an
isolated pair beside the serving Brains, not a rollout. The controller
loads the same reviewed v18 release and checksums, creates an empty
private index and starts a temporary database. The JVMs keep their CPU
allowances (1 / 0.25) and use compact-v1 with hard limits 768 / 512 MiB,
swap disabled. The temporary test DB remains capped at 224 MiB, but
now runs at the serving 0.25 CPU. It does not qualify a smaller serving
database. The worker has two CPUs, no swap and other services running.

1. Emit `python3 -IB lab/staging_endurance.py --emit` from this directory.
   Supply the generated program to the private staging controller, using
   a single transient service with Python isolated and unbuffered. Do not
   run the separate, metered answer harness. Use no production credentials.
   Do not overlap another recovery or deployment on that worker.
2. Each run uses a fresh service suffix. Inspect
   `systemctl is-active` and `journalctl -u` for that unit on the controller.
   The run survives a laptop disconnect, not a controller or guest reboot.
   RuntimeMaxSec=89000, KillMode=mixed, TimeoutStopSec=155. To abort, stop
   just that unit and verify cleanup. The private transport has a separate
   25-hour ceiling in this trial only; ordinary drills retain 900 seconds.
3. The networkless runtime receives synthetic credentials for an offline
   embedding fixture. The temporary search store uses no external vectorizer.
   No chat generation, customer writes or real business endpoint. The
   connector executes authenticated reads of its isolated local catalogue.
   Overlap the initial index build with 200 connector reads. Check 13 approved
   documents, 18 vectors, owner, tenant and scope. Verify both refusals
   and positive retrieval periodically. The active index is reused during
   the day; an unchanged source is not counted as another reindex.
4. Check the full 24 hours **from first load**, not process launch. Expect
   144 paired pulses, 48 at each width (1, 4, 8), each with 200 reads per
   role. The first three run back to back, followed by 30 minutes quiet,
   then bursts every ten minutes from minute 40 through minute 1,440.
   Inspect the initial index, quiet and load windows for memory trends,
   simultaneous working set, CPU, throttling and high water marks. Samples
   pause during a connector batch; kernel lifetime peaks cover those gaps.
5. Require all six final latency summaries (9,600 reads per role per
   width), successful final readiness and cleanup, and a successful unit
   exit. A timeout, missing window, drift, changed neighbor health, low
   available memory, sustained pressure, limit hits, swapping, kills or
   under 20% working-set margin blocks promotion. Check the worker and
   controller for remaining trial resources, review live neighbor health
   and compare the AI meter before and after. Never remove resources
   identified only by a partial name. This test never initiates a deployment.
   Treat every system-initiated restart as a separate run: do not stitch
   their windows together.

**Interrupted run:** the first service (without the `-b` suffix) verified
13 documents and 200 connector reads during indexing. At 06:08 UTC a
host package update restarted services. The trial released its resources.
The restart stopped before verifying the temporary DB. A possible race:
the initial PostgreSQL process accepts local sockets before the final
TCP server starts. The corrected test waits for the exact TCP listener
before checking that the DB is empty. The host update completed, HTTPS
checks returned 200 for Console and API readiness, and the fresh service
started at 06:11:37 UTC. The interrupted runs are not endurance evidence.

**Run -b, interrupted:** load started at approximately
06:15:38 UTC on 23 December. All 13 source checks, 18 vectors, initial access denials
and the 200 overlapping connector reads passed. The first three
simultaneous bursts added 600 reads per role. No observed swap, limit
hits or OOM kills. Initial per-role lifetime peaks (including cache)
were 577.3 MiB runtime, 189.5 MiB connector and 90.0 MiB fixture DB.
These are independent maxima. Sampled combined working set peaked at
770.4 MiB, not the sum of those peaks. At eight clients per role the
initial p95 values were 65.26 ms for the runtime and 201.50 ms for the
connector. These are first-burst values, not steady-state results or
LLM answer times. The staging AI meter remained at 70,411,580 nano USD.

At 07:59:58 UTC, after ten bursts, the controller's memory guard stopped
the run while another fixture was being unpacked on the same host, before
its JVM started. The old log does not distinguish available memory below
512 MiB from full memory pressure (10-second average above 1%). Cleanup
completed at 08:00:02. Do not count those ten bursts towards another trial.
The guard now logs both values to stderr without changing the thresholds.
Do not prepare fixtures, extract images or run another lab on either host
during endurance, even if the worker has enough memory.

**Run -c, deliberately interrupted:** after removing the module lab,
`loomai-compact-endurance-20261223-c.service` started at 08:25:39 UTC.
Load started 23 December at 08:29:41 UTC. At 09:23:47 UTC the operator
stop completed after five of 144 bursts (1,000 timed reads per role).
The worker confirmed cleanup and the temporary containers were gone.
This is the original compact pair, not the module candidates. Six healthy
neighbors. All 13 approved versions, 18 vectors, ownership and negative
access checks, expected guide retrieval, 200 overlapping connector reads
and the first three bursts (600 reads per role) passed. No swap, limit
hits or OOMs observed. AI meter unchanged at 70,411,580 nano USD.

| First three bursts | Runtime | Connector | Fixture DB |
| --- | ---: | ---: | ---: |
| p99 working MiB | 534.4 | 166.5 | 97.6 |
| Lifetime peak MiB | 544.9 | 177.1 | 99.4 |
| CPU seconds in load window | 4.757 | 4.566 | 0.428 |
| Initial 1 / 4 / 8 client p95 ms | 18.06 / 51.76 / 105.15 | 97.73 / 189.88 / 289.44 | n/a |

Sampled combined peak was 798.5 MiB. Initial eight-client latency was
higher than in the interrupted run. Do not promote from this checkpoint.

The uninterrupted quiet window between bursts three and four covered
1,798.44 s of counters. This is still the original connector, not the
lightweight package. The runtime was using the test reconciliation interval.

| Role | Median working MiB | p99 working MiB | Mean mCPU |
| --- | ---: | ---: | ---: |
| Runtime | 536.1 | 536.4 | 20.7 |
| Original connector | 166.3 | 167.4 | 10.6 |
| Fixture DB | 99.8 | 114.2 | 3.4 |

The simultaneous median was 802.5 MiB; the maximum sample was 816.1 MiB.
No swapping, limit hits or OOM kills in this window. A quiet half-hour
does not establish stability over a day or qualify a default profile.

During a simultaneous 110-second observation after the initial bursts of run -b,
subtracting the main JVM's Linux user + system time from container CPU
produced the following estimates. Short-lived children and other
container work count in the difference. All four health-check intervals
were 10 s. This does not attribute the full difference to checks.

| Role | Container CPU-s | JVM CPU-s | Quartz thread CPU-s within JVM | Outside main JVM |
| --- | ---: | ---: | ---: | ---: |
| Serving runtime | 1.786 | 1.16 | 0.26 | 35.1% |
| Trial runtime | 2.074 | 1.59 | 0.20 | 23.3% |
| Serving connector | 1.219 | 0.54 | 0 | 55.7% |
| Trial connector | 1.028 | 0.45 | 0 | 56.2% |

This is not a matched CPU comparison. The trial inherited the recovery
harness's accelerated two-second document reconciliation. The serving
environment did not specify this override; the source default is 15 s.
The trial pair used 28.2 mCPU on average versus 27.3 for the serving
pair (excluding databases). Do not infer savings or a regression from
this alone. Repeat with identical effective polling, uptime and data
before attributing a difference to the JVM profile.

The experiment does not reduce offer demand, mutate a destination or
change JVMs on old Brains. Adoption still requires agreement between
the [two resource decisions](#implementation-map) and section 7.
An earlier creation-time guard applies to JVM options, not container
limits: editing the shared target's limits directly would affect old
Brains on their next rebuild.

### Local checks, 23 December 2026

**1. Health checks.** Fixed-role images now execute curl directly. The
combined image selects the same port by role and replaces the shell
with curl. The checks bypass proxy and user configuration, discard the
body and retain the same liveness URL, timing and HTTP failure handling.
The [command tests](test/test_brain_probes.py) run the actual commands
from six Dockerfiles against a loopback server (nine role/default cases,
200, 401, 503, then 200). No image was built or deployed in this check.

| Local command, CPU ms/check | Before | After | Reduction |
| --- | ---: | ---: | ---: |
| Combined image, runtime | 17.208 | 16.410 | 4.6% |
| Combined image, connector | 16.772 | 16.290 | 2.9% |
| Standalone connector | 19.430 | 11.322 | 41.7% |

Mac, loopback HTTP 200, three 80-check batches per condition and command,
order ABBAAB. Only the checking processes' user and system CPU, not
server, daemon, network or total idle CPU. These are not Linux savings.
Staging Coolify overrides image commands with its own curl/wget check.
Verify the effective command, not just the Dockerfile, after every release.

**Managed trial, not enabled:** [four overrides](lab/coolify-probe-trial.json)
are a delta for a disposable target with a verified 10 s interval, 18
retries, 5 s timeout and 180 s start period on each role. Apply to one
role at a time, never replace the rest of the target settings. At 15 s
and 12 retries, the nominal rate falls from 360 to 240 checks/hour per
role. From the last success, immediate failures still take about 180 s;
all timeouts take about 240 s instead of 270 s. First observation and
recovery can be 5 s later. [Docker scheduling](https://docs.docker.com/reference/dockerfile/#healthcheck)
also depends on completion and the start period. Exercise boot, hung,
failed and recovering probes on Linux; measure idle CPU at identical
polling rates and verify managed readback. Keep the serving cadence if
any deadline regresses or total savings miss section 7. Restore the
original four values when done.

**2. Scheduler startup.** With both Smart Brain scheduling and Quartz
auto-start explicitly false, the [runtime import filter](../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/boot/RuntimeQuartzImportFilter.java)
skips only Boot's Quartz auto-configuration. Paused schedulers for enabled
jobs, explicit startup and missing flags retain Boot behavior. No change
to Spring scheduling, document reconciliation, action delivery, job
tables or retirement policy. Roll back with the previous runtime image.

In the same local compact fixture, Quartz-named threads fell from 11 to 0,
Quartz library class loads from 85 to 2 and Boot Quartz loads from 14 to 2.
One instrumented runtime RSS sample rose from 451.16 to 472.84 MiB. Do not
infer a RAM saving or idle CPU reduction from thread counts. Compare
uninstrumented Linux pairs after the endurance run. Before release check
enabled JDBC job registration, paused startup, restart, misfires, retirement
and background work with actual staging settings.

### Which modules are worth loading later?

Class origins below are for the synthetic OpenAI/Lucene/H2 runtime, not
proof of a bean, a provider call or retained bytes. After preparing the
classpath as in [the JVM lab](#opt-in-jvm-trials), run from the repo root:

```sh
node infra/platform-database/tools/brain-jvm-lab.mjs --audit-load compact-v1
node infra/platform-database/tools/brain-jvm-lab.mjs compact-v1
node infra/platform-database/tools/brain-jvm-lab.mjs --omit-kotlin-reflect compact-v1
```

Use the first command only to attribute work; class tracing and thread
dumps perturb measurements. The last is a synthetic control, **not** a
supported classpath or a provider compatibility test.

| Observation | Decision and next experiment |
| --- | --- |
| Hibernate core 4,147 classes, Byte Buddy 920, H2 607 | Largest group. Profile entity scanning, proxy generation and pool startup with staging PostgreSQL before changing anything. H2 is fixture-specific. Keep schema, migrations and identity checks eager. |
| Kotlin reflection 1,428 even without Anthropic selected | Dependency path: Spring AI provider, Anthropic, anthropic-java-core, kotlin-reflect. Keep it; the removal experiment below failed to show a memory gain. |
| Jackson databind 3 and 2: 576 and 506 in runtime, 487 and 476 in connector | Attribute actual codecs by provider; compare cold creation of unused converters, not global removal of a major version. Verify tool payloads, signatures and stored JSON compatibility first. |
| Springdoc common: 110 runtime classes | Check whether API schema generation actually runs before the first schema request. Compare on-demand generation only where discovery, interactive docs and integration clients keep working. |
| Connector: Hibernate Validator 537, no heavy ORM startup | Input validation is not Hibernate ORM. Keep validation and action contracts. Do not remove the connector or disable checks to reduce its class count. |
| Weaviate, Pinecone, Qdrant, Milvus, memory adapter and ONNX starter: two classes each | Little evidence of expensive activation. Check actual clients, sockets, threads and native mappings before adding more exclusions. Lucene's 356 classes are expected in this fixture. |
| Document service and connector already conditional; DocumentEvaluationModels and RagasWorker unconditional | On a documents-disabled clone compare bean construction, deadlines, process starts and first evaluation. Consider matching the existing document condition if no other consumer needs them. An executor object does not prove a live thread or Python process. |

**Kotlin control:** six uninstrumented compact starts after the scheduler
change, ABBAAB, A = full dependencies. Median runtime RSS 443.33 vs
448.29 MiB without reflection; sampled CPU 16.07 vs 15.17 seconds; ready
13.407 vs 12.705 seconds. Median run p95 of 200 readiness checks at eight
clients 9.26 vs 11.06 ms. Noisy and no memory win. No dependency removed.
### Selective startup results

23 December 2026, against `f001502d2`. Local changes only. No migration,
provider removal, default memory or CPU change. The running 24-hour
staging pair uses the original images, **not** these changes.

- **Hibernate and Spring Data.** Avoid constructing five document and
  two Smart Brain operation/delivery repositories without a consumer.
  [Repository-level lazy startup](https://docs.spring.io/spring-data/jpa/reference/repositories/create-instances.html)
  retains registration. Eager consumers still require their dependencies;
  no global lazy boot. Keep entity mapping, migrations, the document
  source/version filter, and webhook repository eager. The retirement
  verifier can resolve the deferred repositories. This avoids repository
  query preparation when unused; it does not remove the Hibernate engine.
- **Jackson.** One on-demand, private YAML mapper now serves deployment
  settings, including prompts. JSON-only settings do not construct that
  YAML mapper. Reuse the plain JSON mapper across document reader credential
  refreshes, not credentials or responses. Preserve the separate strict
  task, worker and HTTP converters. Both Jackson generations remain needed
  by different contracts. No change to prompts, access or routing.
- **Evaluation.** With documents off, construct neither evaluation models
  nor RagasWorker. With documents on, keep the model helper but only
  construct the Python worker for the configured Ragas provider. Path
  validation remains eager in that case. No silent alternative judge.

Run the same compact lab commands above. In audit mode the lab now also
counts live instances of specific classes via a histogram. This may
trigger GC: never use it for timings or attach it to serving processes.

| Disposable runtime after readiness, documents and scheduling off | Before | After |
| --- | ---: | ---: |
| Live SimpleJpaRepository instances | 14 | 7 |
| Live Jackson 2 ObjectMapper instances (exact class) | 28 | 26 |
| Live Jackson YAMLFactory instances | 3 | 2 |
| Live DocumentEvaluationModels / RagasWorker | 1 / 1 | 0 / 0 |
| Hibernate core / Byte Buddy class loads | 4,147 / 920 | 4,147 / 920 |
| Jackson databind 2 / 3 class loads | 506 / 576 | 506 / 576 |

The same counts recurred on a second candidate audit. Three uninstrumented
cold starts per build, baseline first, identical local H2/Lucene fixture:

| Median per build | Before | After |
| --- | ---: | ---: |
| Time to readiness | 14.160 s | 12.403 s |
| Runtime CPU through post-ready sample | 16.06 s | 15.06 s |
| Runtime RSS | 450.40 MiB | 443.37 MiB |
| Per-run p95, 200 readiness reads at width 8 | 8.92 ms | 9.23 ms |

Ordering and filesystem cache confound this short comparison. The
unchanged connector also started faster (median 3.884 to 3.420 s).
Trust the reduced object counts, **not** a claim of 12% faster startup
or material RAM savings. Keep the same footprint for placement. Before
release compare interleaved Linux starts with PostgreSQL and documents
enabled as well as disabled. Verify jobs, retirement, evaluation and
first-use latency. The next deeper options are role-specific application
class sharing and evidence-based codec consolidation, not switching off
Hibernate, changing schema checks or removing a supported action.

### Module comparison on staging

23 December 2026. [Offline lab](lab/staging_module_trial.py), staging
controller, **not a serving Brain or the endurance pair**. Isolated
one-container starts, 1 CPU, 576 MiB, no swap, network disabled. Java 21
compact runtime options except a **160 MiB lab heap**, H2/Lucene, documents
and scheduling disabled. This is not a proposal to use 160 MiB for serving
or indexing. The initial 384 MiB heap pilot approached the lab container
limit; do not mix it into the comparisons.

- **Conditional startup.** Delay HTTP transport creation for the authoring
  API, Supabase user lookup and connector admin proxy until first use. Reuse
  each client within its original service. Keep destination validation,
  request authentication, timeout and redirect rules and Actions available.
- **Jackson.** Use one plain auth mapper for the two token services and
  provider user record, never the application mapper. Use immutable worker
  input readers instead of copying the application mapper, with the same
  duplicate-field and trailing-token rejection. Local live-object audit:
  26 to 23 Jackson 2 mappers, still seven repositories and neither
  document evaluation component. The histogram is outside timed trials.
- **Hibernate.** Test the static metamodel population setting independently,
  not disabling runtime entity mappings, schema checks or Spring Data.
  This is a diagnostic switch only. Do not ship the override.
- **AppCDS.** A dynamic dump hit the cgroup limit. A full static build
  stopped at 526 MiB host headroom (minimum 560). A filtered static
  archive trained from the candidate with 14,355 selected class names
  succeeded (108.86 MiB). Training, dump, rejected starts and partial runs
  are excluded. The lab requires an actual file mapping in the Java process,
  not just a successful launch with a JVM flag.

Three fresh starts per condition, interleaved but not randomized. All 18
accepted starts reached readiness and completed 200 serial loopback HTTP
checks each (3,600 total) without container limit hits or OOMs. The checks
are not chat, indexing or steady-state application throughput. JVM
`21.0.13.1+2`. Medians across starts except the **highest** cgroup peak:

| Variant | Ready s | Boot CPU-s | Warm PSS MiB | Anonymous MiB | Peak MiB | Threads | 200 checks CPU-s | p95 ms | 10 s idle CPU-s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Eager (`f001502d2`) | 25.87 | 24.87 | 424.56 | 411.91 | 530.64 | 25 | 1.319 | 8.59 | 0.249 |
| Baseline (`ba25549a8`) | 27.45 | 26.60 | 423.29 | 410.25 | 532.00 | 25 | 1.038 | 9.22 | 0.253 |
| Baseline + Hibernate static metamodel off | 27.36 | 26.13 | 422.74 | 410.93 | 526.94 | 25 | 1.188 | 11.95 | 0.248 |
| Baseline + deferred clients | 28.62 | 27.65 | 423.26 | 411.32 | 525.71 | 22 | 1.114 | 9.24 | 0.255 |
| Candidate: deferred clients + Jackson reuse | 27.49 | 26.55 | 425.46 | 413.09 | 563.68 | 22 | 1.001 | 7.92 | 0.252 |
| Candidate + filtered AppCDS | 22.14 | 21.31 | 413.52 | 384.83 | 568.64 | 22 | 1.119 | 11.13 | 0.249 |

Warm PSS is the median of ten once-per-second process samples after the
checks, charging shared pages proportionally. Anonymous memory and peak are
cgroup measures; peak includes file cache, through the end of sampling.
Do not sum these metrics. CPU includes the in-container curl client, not
the host monitoring. These short idle samples are not a long-term forecast.
Eager is the baseline with just the prior twelve selective-startup source
files restored for comparison, not a different deployment.

**Decision: no profile promotion.** Against baseline the Java candidate
removed three idle threads but used 2.17 MiB **more** median PSS, within
the run-to-run variation. Disabling static metamodel population saved just
0.55 MiB and worsened initial request latency. No evidence here supports
removing Hibernate or cutting CPU or RAM limits. Fewer objects do not
automatically free committed JVM pages or lower the placement budget.

Against the same candidate without sharing, the archive saved 5.24 CPU-s
at boot (19.7%) and 11.93 MiB warm PSS (2.8%). Anonymous memory fell
28.25 MiB, but the worst cgroup peak **increased** by 4.97 MiB. CPU for
200 checks grew 11.9%, with a median p95 of 11.13 instead of 7.92 ms.
Only one JVM ran at a time: there is no measured cross-Brain page sharing
benefit. Keep the archive lab-only. Before rollout, repeat with identical
packaged release images, concurrent replicas, a realistic PostgreSQL
indexing load, first-use requests and longer idle samples. Treat the
separate 24-hour run as evidence only for its own release and limits.

#### Reproduce the module comparison

1. Use the runtime classpath from [the JVM lab](#opt-in-jvm-trials).
   Build each variant separately with matching Java 21 compiler options.
   Package the contents of `target/classes` and just
   `target/test-classes/test-runtime-entity-config.yml` at the root of a
   plain JAR. No nested executable JAR, local config, secrets or customer
   data. Verify the dependency checksums (454 JARs in this run) and use
   the same local Java image ID, file names, paths and timestamps for
   training and reuse. This build layout is not the serving image.
2. Only **outside** endurance, on a cgroup v2 staging host, use a private
   non-root-owned directory `/var/tmp/loom-module-lab.<random>` mode
   0700, with `lib/` containing the dependencies, `out/` empty and
   the variant JARs in the directory root. No serving mounts. Confirm
   sufficient memory for both setup and testing. Do not run concurrently.
3. From this directory emit with `python3 -IB lab/staging_module_trial.py
   --emit "$IMAGE_ID" baseline:plain candidate:train`. Review before
   running the generated program in the isolated staging directory with
   access to Docker and smaps. As the directory owner, use the same lab
   script with `--select out/candidate.lst` there. Then emit and run
   `candidate:dump candidate:cds`. Each variant consumes its matching
   archive only. Do not reuse across JDK, classpath or artifact changes.
4. Interleave plain and archive starts, one at a time. Inspect all guard
   failures. Remove only the lab's own files and verify no containers
   with label `loomai.lab=module-trial` remain before starting endurance.
   Compare [JDK archive options](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html)
   and [Hibernate settings](https://docs.hibernate.org/orm/7.4/javadocs/org/hibernate/cfg/MappingSettings.html).

### M3. Reduce idle work per JVM

1. **Quartz.** Qualify the local filter above on a fresh isolated pair.
   Do not change any scheduler pool that has enabled jobs.
2. **HTTP and data pools.** Compare Tomcat minimum spare workers of 2
   versus observed defaults, keeping maximum concurrency unchanged.
   Measure first-request and burst latency, SSE, long writes, callbacks and
   shutdown. Trial Hikari minimum idle 1-2 before changing max pool size.
   Count SQL sessions before and after, pool waits, timeouts and connection
   churn. Do not multiply thread count by reserved stack size to predict
   resident savings. The connector showed zero port-5432 connections here;
   connector DB tuning is not the first lever for these deployments.
3. **Feature initialization.** Measure Spring condition reports and JVM
   class origins for vector adapters, optional evaluation, scheduler,
   document, sync and specialist modules. Prefer a feature guard based on
   the immutable effective configuration. Use selective lazy initialization
   only where a first request may safely pay the cost. Keep policy, schema,
   routing, authorization, encryption, budget and required endpoint validation
   eager. Do not defer failures for required providers until a user arrives.
4. **Class sharing and packaging.** Compare existing default CDS with an
   application archive trained offline per role, JDK, classpath and image.
   Use synthetic training, compatible extracted layout and immutable archives.
   Measure multiple copies on one host using total PSS, host available memory
   and startup CPU. Do not count identical library bytes as resident savings.
   Slim dependency sets only after class-load evidence and a complete feature
   matrix. Native compilation is a later option, not a prerequisite.

### M4. Retired: removing the connector

Actions are core. Preserve the standard connector, its capacity, bindings
and health checks even when a Brain has no configured actions today.

### Lightweight standalone connector

**23 December 2026: not promoted.** Keep the same container boundary, HTTP
contract and CPU and memory limits. The candidate excludes the AI engine,
curated defaults, indexing engine and JPA transitives from the connector
package. It keeps the data-sync and chat wire types, Java time handling,
validation, JDBC, Hikari, Flyway and PostgreSQL. Startup still checks routes
and configuration. Only four optional outbound clients wait until first use
(tokens, provider calls, runtime sync and authorization). Each is then
reused. The primary action client stays eager.

#### Local comparison

Original checkout `74ad3023b` and candidate, Intel macOS, Java 21.0.9,
same compact JVM flags (288 MiB maximum heap). Three fresh processes per
package, order A/B/B/A/A/B. Each run checked denial without credentials,
warmed up, then made 600 authenticated `read_catalogue` requests at each
concurrency level (1, 4, 8) through `/actions/execute` to a loopback
fixture. All 10,800 measured reads succeeded. No model or customer
endpoints. These are medians across runs, not a container capacity test.

| Measurement | Original | Lightweight |
| --- | ---: | ---: |
| Packaged size / nested libraries | 67.73 MiB / 116 | 28.48 MiB / 62 |
| Time to readiness | 6.67 s | 4.75 s |
| CPU to readiness | 7.42 s | 5.62 s |
| RSS at readiness | 162.87 MiB | 150.26 MiB |
| Warm RSS, median of ten one-second samples after reads | 183.54 MiB | 169.66 MiB |
| Read phase CPU including warmup | 4.47 s | 4.75 s |
| CPU during ten seconds idle | 0.01 s | 0.01 s |
| Median run p95 at 1 / 4 / 8, ms | 3.71 / 6.27 / 10.67 | 5.43 / 6.80 / 9.33 |
| Median run p99 at 1 / 4 / 8, ms | 7.37 / 8.56 / 13.92 | 8.98 / 11.39 / 12.51 |

The 58% smaller package **did not** free 58% of memory. Warm RSS fell
13.88 MiB (7.6%), below the 10% target. Boot CPU fell 24.3%, but read
CPU rose 6.3% and single-client p95 worsened by 1.72 ms. Idle CPU was
too small to distinguish. Neither regression repeated in the staging
medians below. These local figures do not justify lowering
the container cap or changing defaults.

Reproduce with the two independently packaged JARs:

```sh
python3 -IB infra/platform-database/lab/connector_package_trial.py /path/to/baseline.jar /path/to/candidate.jar
```

**Compatibility evidence.** The module build passed 155 tests and skipped
nine Docker-backed cases. All nine test bodies passed separately against
disposable local PostgreSQL 16 with the container fixture replaced. SQL
was not part of the sizing workload. The packaged original, candidate
and original again started against the same second database. Checks
included admin authentication, rejected credentials, authorization
requests and repeated synthetic writes with one upstream effect per key
within each process. Ordinary action deduplication is in memory. Do not
automatically retry an uncertain write across a restart or switch. Durable
admin command receipts are a separate contract.

#### Staging package comparison, 23 December 2026

Cancelled the 24 December timer before stopping the endurance trial by
request. For this independent comparison only, the controller checked
the exact interrupted run's journal digest, interruption and cleanup
instead of a successful 24-hour receipt. It also checked no competing
endurance service was active. The [normal runner](lab/staging_connector_compare.py)
still requires the full successful receipt. This test does not substitute
for the endurance trial.

One network-isolated connector at a time, compact-v1, 512 MiB, swap
disabled, 0.25 CPU, identical pinned image and loopback fixture, JARs
from the local comparison pinned by SHA-256. A = original, B = lightweight.
Each run denies an unsigned request, verifies the expected response on
each read, checks memory events and rechecks healthy neighbors. The load
generator runs outside the connector's CPU budget. Warm working set is
container usage minus inactive file cache, median of 30 post-load samples
one second apart. Read CPU includes warmup. Idle CPU is a short sample
that can include probe work. Do not compare absolute values to macOS RSS.

```sh
journalctl -u loomai-connector-compare-20261223-a.service -o cat --no-pager
```

**Result: keep standalone, do not promote the candidate or reduce limits.**
All six launches passed the denial, response and cleanup checks. All
10,800 measured reads succeeded (5,400 per build). No memory limit hits,
OOMs, container restarts or lost healthy neighbors. No paid calls;
the meter remained 70,411,580 nano USD. No trial containers, timer or
package spool remained. Console and API readiness returned HTTPS 200.

| Run | Ready s | Boot CPU-s | Warm MiB | Peak MiB | Read CPU-s | 8-client p95 / p99 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 A | 73.01 | 18.06 | 169.96 | 172.68 | 12.82 | 298.64 / 386.03 |
| 2 B | 60.37 | 14.96 | 159.36 | 162.18 | 12.41 | 299.83 / 1,097.39 |
| 3 B | 61.43 | 15.27 | 156.56 | 159.63 | 12.49 | 294.92 / 1,006.17 |
| 4 A | 74.48 | 18.52 | 170.36 | 173.25 | 13.25 | 298.03 / 1,287.51 |
| 5 A | 73.04 | 18.18 | 169.23 | 172.15 | 13.00 | 292.54 / 304.98 |
| 6 B | 57.60 | 14.31 | 157.82 | 160.27 | 12.22 | 293.96 / 984.01 |

| Median of three runs per build | Original | Lightweight |
| --- | ---: | ---: |
| Ready wall seconds / CPU seconds | 73.04 / 18.175 | 60.37 / 14.958 |
| Working set at readiness / warm, MiB | 151.21 / 169.96 | 136.08 / 157.82 |
| Warm anonymous / lifetime peak, MiB | 166.91 / 172.68 | 155.69 / 160.27 |
| CPU seconds, 1,800 reads plus warmup | 12.998 | 12.408 |
| CPU seconds, 30 s idle | 0.342 | 0.337 |
| Per-run p95 at 1 / 4 / 8 clients, ms | 98.33 / 198.74 / 298.03 | 98.26 / 196.44 / 294.92 |
| Per-run p99 at 1 / 4 / 8 clients, ms | 123.70 / 292.02 / 386.03 | 142.84 / 206.43 / 1,006.17 |

Warm memory fell **12.14 MiB (7.1%)** per connector, boot CPU 17.7%
and read CPU 4.5%. Idle differences are within run variability. Both
builds often exhausted their CPU quota: across timed batches, throttled
periods were 1,386/1,470 for A and 1,287/1,395 for B. This does not mean
the process spent that fraction of time stalled. The memory reduction
missed the 10% target and does not free any configured capacity.

**Why hold:** the 8-client p95 barely changed, but the 8-client p99
reached roughly a second on all three lightweight starts versus one of
three original starts. These are per-run percentiles, not a pooled p99.
Read-only 250 ms sampling of the test JVM's counters on runs 4-6 found
old-generation collection time increasing by 716 ms and 592 ms during
the last eight-client batches of runs 4 and 6. Run 5's 618 ms increase
fell in a single-client batch instead. This timing can affect how many
requests stall together. It does not establish a sole cause, nor prove
the package introduced the pause.

**Next experiment:** log collection causes, heap occupancy, pause times
and request timestamps on both isolated builds. Repeat with different
batch order and an already-warm interval at the same 0.25 CPU, 512 MiB
and 288 MiB maximum heap. Separate allocation pressure from CPU throttling
before changing heap settings. Retain the authorization and cleanup
checks, then require a fresh uninterrupted endurance test for promotion.

## 6. Profiles, placement and self-installation

| Candidate, per replica | Runtime / connector / DB MiB | Total MiB | Total CPU ceiling | Use |
| --- | ---: | ---: | ---: | --- |
| Existing full pair | 1,024 / 768 / 512 | 2,304 | 1.50 | Default fallback; busy or unknown integrations |
| Small pair, DB unchanged | 768 / 512 / 512 | 1,792 | 1.50 | First combined trial |
| Small pair | 768 / 512 / 384 | 1,664 | 1.50 | Only after persistent DB and connector tests |
| Existing Build with AI | 768 / none / 352 | 1,120 | 2.10 | Keep current special limits; do not use as a general template |

For the small Support lab topology, add 512 MiB and 0.50 CPU for Weaviate
only if validated at the intended collection size. A small pair plus that
store is 2,176 MiB / 2.00 CPU. A 768 MiB / 0.25 CPU runner would bring it
to 2,944 MiB / 2.25 CPU if concurrent. These are examples, not universal
vector or indexing defaults. Account separately for embedding workers,
OCR, evaluation and other external processes. Keep full settings for large
indexes, long autonomous tasks, high concurrency and critical integrations.

**Worked capacity example:** four standard three-container deployments
need 9,216 MiB of nominal limits. Four small pairs need 6,656 MiB, leaving
only 1,089 MiB on a 7,745 MiB host before OS, agents, extra services or a
rolling replacement. Their CPU ceilings still sum to 6 on a 4-vCPU host.
This is not evidence that four will fit. Do not admit to a fixed count.
Reducing limits on a fixed-price server reduces no bill by itself.

### Implementation map

The paths below describe the reviewed checkout at `b5e021bee92f`, not
an assertion that every live image equals that checkout.

- **Two resource decisions.** [DeploymentOperationsService.demand](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/operations/DeploymentOperationsService.java#L110)
  reads offer or AI-state-specific topology. [CustomerReviewedCompositionService](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/customerselfservice/service/CustomerReviewedCompositionService.java#L258)
  checks limits. [OperationsContracts](../../product-services/deployment-operations-service/src/main/java/com/loomai/operations/model/OperationsContracts.java#L62)
  compares demand and capacity. Changing only Docker settings can leave
  admission unchanged; changing only admission can lead to overcommit.
- **Role configuration.** [CoolifyDeploymentProvider](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java#L2549)
  selects role-specific Java options. Its [service settings](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java#L2939)
  cover health, CPU, CPU set, memory, swap and reservations. [CoolifyApiClient](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyApiClient.java#L1387)
  writes those fields. [Application](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyApplicationCapacity.java)
  and [database](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDatabaseCapacity.java)
  capacity checks verify configured fields. Extend readback and worker attestation
  for any shared limit; CPU sets alone do not create a pool.
- **Installer.** [SelfHostedCoolifyRegistration](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/selfhosted/SelfHostedCoolifyRegistration.java#L170)
  seeds 768/512 MiB and Coolify Postgres, but this block does not set matching
  JVM flags, CPU or database capacity. [Productized customer provisioning](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java#L1861)
  requires DB capacity from defaults. Verify the final merged settings for
  each path; do not assume this registration alone proves a broken or a
  qualified installation. Test clean install, existing profiles, upgrade,
  rollback, lost-worker rebuild and Docker export separately.
- **Connector lifecycle.** [RailwayProvisioningPlanService](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/RailwayProvisioningPlanService.java#L971)
  constructs the standard connector; [Coolify](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java#L492)
  handles a nullable connector plan for special topologies. Preserve normal
  connector lifecycle, management routes and offer demand.

**One source of truth to implement:** resolve a versioned resource profile
from effective capabilities, reviewed workload class and worker capabilities.
Persist its version, per-role settings, dependencies, total demand and
readback evidence with the release. Include it in the review fingerprint.
Give existing profiles a legacy default and preserve explicit overrides.
Operator-approved numeric presets only; never expose shell fragments,
arbitrary JVM flags or Docker options to customers. A placement must admit
the effective maximum and leave system, transient and rollout headroom.
Rebuild from the same saved profile or request a new review if incompatible.

## 7. Qualification, release and rollback

### Experiment order and deliverables

Run on isolated Docker first, then a staging worker with the same cgroup
driver and provider integration. Changes below are proposals, not approvals
to deploy, resize, start paid model calls or replay production traffic.

| Order | Experiment and owner | Deliverable and decision |
| --- | --- | --- |
| 0 | Operations: matched baseline | Per-role and per-pair time series, image digests, effective limits, idle and loaded results. Confirm instrumentation overhead. |
| 1 | Platform: probes, one role at a time | CPU/check and failure-detection comparison. Adopt only an equivalent or better check. |
| 2 | Runtime: M1 and M2 | Memory attribution and a supported small JVM profile. Reject settings that trade memory for unacceptable latency or reliability. |
| 3 | Runtime: M3, one feature at a time | Bean, class, thread and session deltas plus scheduler and connection regression tests. |
| 4 | Infrastructure: pooled CPU | Prototype failed under contention. Retain independent limits. |
| 5 | Platform: profile integration | Offer demand, provider readback, self-installation, upgrades, export, rollback and rebuild receipts. |

Use the same hardware, effective JDK, pinned image pair, published
configuration and fixture data for each pair. Randomize baseline/candidate
order, change one factor, use fresh containers to reset peaks, repeat at
least five cold starts per candidate. Compare at least three steady-state
runs per condition. First use deterministic local provider/receiver doubles;
reserve any separately authorized real model usage for final validation.
Do not treat endpoint stubs as proof of answer quality.

| Workload | Reproduction | Key signals |
| --- | --- | --- |
| Idle | 30 minutes after readiness, then again after warm traffic | median and p95 RSS/PSS and working set, idle mCPU, CPU/check, wakeups, active sessions |
| Interactive | Same request mix at 1, 4 and 8 concurrent clients, at least 200 requests per level | first request, time to first token, p50/p95/p99 end-to-end, CPU/request, errors |
| Connector | Authorized reads, mocked write and retry, slow receiver, parallel runtime and connector demand | p95, idempotency, throttling, stalled callbacks, no duplicate or cross-owner operations |
| Retrieval | Native 14-document fixture, repeated reindex, larger corpus representative of the target tier, chat during indexing | exact source revisions, chunk counts, authorization, peak, indexing time, CPU/chunk |
| Long operations | Quick edit, Autonomous checkpoint/resume, managed tasks, handoff, scheduling when enabled | receipts, deadlines, cancellation, budget accounting, no lost jobs |
| Failure | Force test-only command failure, hung endpoint, DB unavailable, connector CPU saturation, restart and replacement overlap | detection and recovery time, sibling latency, no unhealthy routing, pressure and no data loss |
| Endurance | 24 h mixed load including a neighbor Brain; repeat with old and new release overlap | stable post-GC and native footprint, no pressure spiral, fair CPU, healthy neighbor, available host margin |

### Proposed promotion criteria

These are starting engineering gates, not measured outcomes. The stricter
existing service deadline or policy always wins.

- **Safety:** no new authorization failures, data leaks, real business
  writes, duplicate effects, lost receipts or skipped required checks.
  Negative tests must continue to deny cross-owner access. No OOM, new
  swap reliance, unplanned restarts or code-cache/direct-memory exhaustion.
- **Headroom:** during representative stress require at least 20% margin
  between each role's p99 working set and its cap, inspect lifetime peaks
  including cache, and require no increasing max/OOM events or sustained
  memory pressure. Cover startup, reindex and rollback separately, not by
  idle averages. Do not shrink if the margin is unproven.
- **Latency:** no more than 10% regression in paired p95 response time,
  cold readiness or indexing duration; no timeout or detection regression.
  Report p99 and error counts, repeat noisy results, and preserve the
  original settings if evidence is inconclusive.
- **Value:** for a footprint change target at least 10% lower median warm
  working set for the targeted role or a documented capacity gain with no
  performance regression. For probe changes target 20% lower aggregate
  idle CPU. For pooled CPU require at least 10% better connector p95 or
  25% less throttled time under matched concurrent demand, without hurting
  runtime latency or total CPU/request by more than 5%. Do not ship extra
  controller complexity for a negligible benefit.

**Rollout:** freeze the original profile, role configuration, image digests,
placement, deadlines and rollback links. Canary one noncritical staging
Brain, then one approved low-traffic production Brain only after review.
Observe a full cycle before expansion. No retroactive change to existing
deployments. On a failed gate, stop expansion, cancel the candidate, restore
the entire original profile and admission record through the normal release
path, then check ownership, routes, health, credentials and jobs. Keep
persistent volumes and external vector ownership; never run duplicate
writers. Remove only empty, verified candidate groups.

### Repeat the measurement

From this directory on the Linux worker, supply confirmed container IDs
for one placement. Omit absent roles. The existing [read-only sampler](tools/brain-footprint.py)
reports per-container highs, CPU time, periods, swap and OOM counters:

```sh
python3 tools/brain-footprint.py --summary --seconds 180 runtime="$RUNTIME_ID" connector="$CONNECTOR_ID" db="$DB_ID"
```

With `--summary`, read `combined.working_mib` and `combined.cpu_millicores`
for p50/p95/p99 and the sampled maximum (p100). These aggregate the
same sampling round **before** calculating percentiles. Per-role summaries
also show memory limit hits and throttled microseconds during the window
(`null` when unavailable). Both modes reject changed process/cgroup
identity. Omit `--summary` for the original output shape.

The sampler alone does not produce all tables above. For the deeper
measurement, keep raw counters in memory, match the same cgroup and PID
throughout and reject any restart, changed limit or counter reset:

1. Group the sampler's per-role readings by time step. Calculate
   `max_t(sum_roles(working_bytes[t]))`. Use adjacent monotonic timestamps
   and CPU counters for each one-second rate, not a lifetime average.
2. For each Java PID read `/proc/PID/smaps_rollup`, grouped `smaps` and
   aggregate task CPU counters. Obtain Java heap, metaspace and collector
   counters from local HotSpot performance data where available. Use the
   matching JDK tools on test images; do not enable remote JMX. Separate
   JVM counters from worker and Docker measurements.
3. For the probe comparison, capture `cpu.stat` every 200 ms for 100 s,
   retain only Docker probe start/end/exit status every 20 s, deduplicate
   by start and require complete coverage of the Docker health log ring.
   Exclude clipped checks; sum the union of overlapping bins per container.
   Validate wall-clock alignment, sample gaps and instrumentation cost.
   Compare to an equivalent load at different probe schedules to separate
   correlation from actual savings.
4. Store only approved aggregates with candidate profile, versions,
   timestamps and run conditions. Never put credentials, diagnostic dumps,
   private paths, request bodies or deployment secrets in source control.

## Source notes

Runtime construction: [role entry point](../../ai-infrastructure-module/ai-fabric-runtime/deployment-entrypoint.sh),
[combined image](../../ai-infrastructure-module/ai-fabric-runtime/Dockerfile#L56),
[runtime configuration](../../ai-infrastructure-module/ai-fabric-runtime/src/main/resources/application.yml#L25),
[serving bootstrap](../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/boot/ServingRuntimeConfiguration.java)
and [scheduler retirement checks](../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/lifecycle/retirement/RuntimeRetirementStoreVerification.java#L57).

Connector paths: [bootstrap exclusions](../../ai-infrastructure-module/ai-infrastructure-generic-rest-connector/src/main/java/com/ai/infrastructure/connector/rest/AIFabricGenericRestConnectorApplication.java#L14),
[JDBC pool](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/config/IntegrationPersistenceConfiguration.java),
[sync](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/service/HttpDataSyncService.java#L199),
[webhook retry](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/service/ProviderWebhookService.java#L173)
and [conditional channel worker](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/service/ConversationChannelDispatchWorker.java#L22).

Kernel and container semantics: [Linux cgroup v2](https://docs.kernel.org/admin-guide/cgroup-v2.html),
[Linux process memory](https://docs.kernel.org/filesystems/proc.html),
[Docker parent groups](https://docs.docker.com/reference/cli/docker/container/run/#specify-custom-cgroups),
[resource constraints](https://docs.docker.com/engine/containers/resource_constraints/)
and [Docker health checks](https://docs.docker.com/reference/dockerfile/#healthcheck).

JVM and Spring: [heap usage terminology](https://docs.oracle.com/en/java/javase/21/docs/api/java.management/java/lang/management/MemoryUsage.html),
[Java 21 VM options](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html),
[native memory tracking](https://docs.oracle.com/en/java/javase/21/vm/native-memory-tracking.html),
[class data sharing](https://docs.oracle.com/en/java/javase/21/vm/class-data-sharing.html),
[Spring initialization](https://docs.spring.io/spring-boot/reference/features/spring-application.html#features.spring-application.lazy-initialization)
and [Quartz auto-configuration](https://docs.spring.io/spring-boot/reference/io/quartz.html).
