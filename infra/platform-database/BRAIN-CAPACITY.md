# Brain sizing: 20 December 2026

Follow-up: [Brain memory and CPU optimization, 21 December](BRAIN-RESOURCE-OPTIMIZATION.md)
adds simultaneous working sets, JVM and health-check measurements, and a
two-container resource-sharing proposal. The tests below remain the baseline.

**Recommendation: qualify smaller memory limits by workload. Keep one CPU
for a conversational runtime. Do not apply a global reduction.** No live
allocation, target, worker size or default has been changed by this test.

## What production actually used

MiB, rounded. The left figure is a short sample of memory in use less
inactive file cache. The right figure is the container's total high-water
mark since launch, including cache. These are neither simultaneous peaks
nor a load forecast. A dash means no dedicated local service measured.

| Live Brain | Runtime | Connector | PostgreSQL | Weaviate |
| --- | ---: | ---: | ---: | ---: |
| Vega | 607 / 614 | 226 / 237 | 47 / 82 | - |
| Northfield | 647 / 653 | 324 / 329 | 187 / 334 | external |
| Support | 671 / 690 | 268 / 275 | 84 / 150 | 56 / 92 |
| Build with AI | 552 / 608 | - | shared | - |

During a quiet 48-second sample, the three conversational runtimes
averaged about 0.5-0.6% of a core each. A second 45-second check measured
0.60% for Support and 0.68% for Build with AI. CPU limits bound bursts;
they do not reserve idle cores. Similarly, Docker's 1,024 MiB runtime
limit is not its current footprint. The live runtime and connector also
have soft reservations of 512 and 384 MiB respectively. Host admission
must still cover busy periods and recovery overlap.

## Isolated comparison

Same published Support configuration and pinned recovery image, fresh
PostgreSQL and Weaviate for every run, on worker 01. The table shows
runtime / database / vector store. The connector is tested separately.
Each row is one cold run, not a performance guarantee.

| Trial | Limits (MiB) | CPU ceilings (cores) | Ready (s) | Preview (s) | Index (s) | Chat (s) | Total (s) |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: |
| Baseline | 1024 / 512 / 1024 | 1 / 0.25 / 1 | 50.5 | 12.6 | 39.9 | 8.6 | 129.4 |
| Reduced CPU | 768 / 384 / 512 | 0.75 / 0.25 / 0.5 | 81.1 | 14.7 | 44.0 | 8.9 | 168.5 |
| Balanced | 768 / 384 / 512 | 1 / 0.25 / 0.5 | 51.6 | 11.9 | 39.5 | 10.8 | 129.5 |

| Trial | Runtime peak MiB | Working high MiB | Runtime CPU-seconds | Throttled periods / periods | PostgreSQL peak MiB | Weaviate peak MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline | 671.3 | 651.9 | 73.2 | 576 / 1030 | 94.7 | 57.8 |
| Reduced CPU | 596.6 | 594.4 | 87.7 | 1036 / 1428 | 95.4 | 61.1 |
| Balanced | 595.4 | 593.7 | 75.2 | 597 / 1051 | 96.4 | 58.5 |

Each run recreated all 14 approved object revisions without listing S3.
All 23 chunks had 1,024 dimensions. The source split was 12 public, two
private, one tenant. Visitor answers cited the approved domain guide,
with no private identifiers, actions, or access to another conversation.
Cross-tenant retrieval failed as required. No sampled swap or OOM kills.
Disposable resources were removed. Timings include network and provider
variability; total includes checks not timed separately. The last answer
was 2.2 seconds slower, so latency parity is not established. Throttled
periods are counts, not the percentage of time lost.

Runtime: one visible processor, initial heap 64 MiB, maximum 768 MiB
baseline. Both smaller trials use a 384 MiB maximum heap and 64 MiB
each for direct buffers and reserved code cache. **Do not shrink the
container without shrinking the heap.** All comparisons used fresh,
temporary database storage, PostgreSQL shared buffers 12 MiB and at most
25 connections, Weaviate GOMEMLIMIT 260 MiB and GOMAXPROCS 1. This is
a small-document test, not the production storage path or a large index.

In a separate offline connector readiness test, changing 768 to 512 MiB
and maximum heap 512 to 288 MiB (64 MiB direct and code cache caps)
at 0.25 CPU gave 93.1 vs 92.8 seconds and 231.4 vs 198.2 MiB peak.
Both used about 24 CPU-seconds, no swap or OOM kills. Synthetic secrets,
network disabled, **no business requests**. Do not infer connector
throughput or external-service compatibility from startup.

## Candidate limits, not active settings

- Small conversational Brain: 768 runtime + 512 connector + 384 database =
  1,664 vs 2,304 MiB (28% lower ceiling), still 1.5 cores in total.
  The measured runtime peak fell by 75.9 MiB, not 640 MiB. Lowering
  a mostly idle container limit alone does not reclaim that amount of RAM.
- Small Support index: add 512 MiB and 0.5 CPU rather than 1,024 and 1.
  Total 2,176 vs 3,328 MiB (35% lower ceiling), 2 vs 2.5 cores. Keep a
  separate budget for any indexing runner; e.g. add 768 MiB and 0.25 CPU
  if that service runs. This experiment used native document indexing.
- Northfield: keep the 512 MiB database. Start qualification at 896 MiB
  for the runtime, 512 for the connector. Do not test against the live
  external vector writer or perform a customer write.
- Build with AI: keep the replacement at 768 MiB plus its own 352 MiB
  database. Its runtime already reached 609 MiB. The live 640 MiB
  runtime is not a safe template for further reductions.

Even the proposed four groups add to 6,880 MiB on a 7,745 MiB worker
before the OS, Docker, monitoring, optional jobs or a replacement overlap.
Do not plan all four on that worker. Keep two workers and start serially.
A smaller footprint is not a lower invoice on an unchanged fixed-size host.

## Repeat and release gate

On a Linux cgroup v2 worker use the read-only [sampler](tools/brain-footprint.py)
with confirmed Docker IDs (12-64 lowercase hex characters). It requires
access to Docker and the host cgroup filesystem. No environment variables,
logs or payloads are collected. Output is aggregate JSON.

```sh
python3 tools/brain-footprint.py --seconds 300 runtime="$APP_ID" db="$DB_ID" connector="$CONNECTOR_ID"
```

Use new containers for each comparison so lifetime peaks are attributable.
Keep the source review and metering in [worker recovery](WORKER-RECOVERY.md)
and the [visitor checks](lab/approved_support_probe.py). Run equivalent
baseline and candidate tests with persistent disks, concurrent chats,
connector reads, repeated indexing, restarts and an extended idle period.
Collect request failures, p95 latency, memory pressure, GC, swap and
throttling. Require correct answers and authorization, zero OOM kills or
unexpected restarts, adequate peak headroom and no material regression
against the paired baseline before a limited rollout. Keep heavy workloads
on their existing profiles. Publish separately reviewed target settings;
a changed target fingerprint needs fresh checks. Roll back the whole
profile, including JVM flags, if any guard fails.
