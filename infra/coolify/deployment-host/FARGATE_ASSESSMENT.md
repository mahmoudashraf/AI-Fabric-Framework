# AWS ECS Fargate Assessment: LoomAI Smart Brain

Research date: 2026-12-01 UTC. Decision support only, not deployment approval.

## Recommendation

**Use the already-owned 4-vCPU / 8-GB / 200-GB VM and the existing Coolify path
first. Keep Fargate as a later, separately approved provider option.** Fargate is
technically suitable for image-based Java services, but is not a cheaper
drop-in Coolify worker. Its minimum task sizes, networking floor, persistent
storage and provider integration matter more than its small-task headline rate.

For one always-on Brain in London, the current qualified CPU envelope maps to
**$53.68/month for runtime + connector compute alone**. Illustrative networking
subtotals are **$93.72/month with public task IPs** or **$126.57/month with private
tasks and one NAT gateway**, assuming one ALB averaging one LCU. Neither includes
the database, persistent vector storage, LLMs, logs, registry, transfer or tax.
These are public list-price estimates, not an AWS quote or an existing invoice.

The owned VM's invoice amount was not supplied and is not estimated here.
Using its available capacity does not require a second compute subscription;
it still has operating, backup, capacity and single-host availability costs.
Nominal per-Brain ceilings total 1.50 vCPU and 2.25 GiB including PostgreSQL,
excluding optional workers and host overhead. That is allocation arithmetic,
**not** a qualified Brain count, measured concurrent demand or a packing promise.

## Scope And Evidence

- Read-only repository/public AWS research; only this document and the companion
  cost/suitability canvas were authored. No private credentials, AWS account
  APIs, SSH, resources, backend/configuration, worker setup or shared-context
  changes were used or made by this assessment.
- Treat the supplied qualified defaults as inputs: runtime 1 vCPU / 1 GiB
  ceiling / 768 MiB heap; connector 0.25 vCPU / 768 MiB ceiling / 512 MiB heap;
  PostgreSQL 0.25 vCPU / 512 MiB. They are ceilings, not billing based on actual
  RSS or typical CPU consumption. Heap is not the entire JVM footprint.
- Source files and recent `CODEX_WORKING_CONTEXT.md` entries were inspected.
  Older migrations are evidence of contract evolution, not proof of today's
  deployed versions or resource settings. No live fleet inventory was queried.

Relevant repository contracts:

- [Provider type](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/model/DeploymentProviderType.java)
  currently lists `COOLIFY`, `RAILWAY_API`, `RAILWAY_STUB`, not ECS/Fargate.
  [Registry](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentProviderRegistry.java)
  dispatches the typed
  [provider lifecycle interface](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentProvisioningProvider.java).
- [Coolify target resolver](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyTargetProfileResolver.java)
  requires Coolify project/environment/server/destination identities and verifies
  destination membership. A Fargate task has no SSH-managed Coolify destination.
- [Source artifact service](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentSourceArtifactService.java)
  requires an immutable image digest for promotion. The
  [runtime Dockerfile](../../../ai-infrastructure-module/ai-fabric-runtime/Dockerfile)
  packages runtime, connector and optional vectorization-runner binaries; its
  [entrypoint](../../../ai-infrastructure-module/ai-fabric-runtime/deployment-entrypoint.sh)
  selects **one** service role. Packaging several binaries is not already a
  multi-process task. ECS could run two containers from the same digest with
  distinct role environments; no source build on Fargate is needed.
- [Coolify provider](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java)
  reconciles owned runtime/connector resources, durable AI-state PostgreSQL,
  restricted connector database access and persistent local-Lucene storage.
  [Runtime configuration](../../../ai-infrastructure-module/ai-fabric-runtime/src/main/resources/application.yml)
  has a file-H2 development default, JDBC-backed scheduling and local Lucene;
  managed release bindings, not that development default, define production
  state. AI-state PostgreSQL and the vector index are separate responsibilities;
  this is not universally a single pgvector database.

## Valid Task Shapes And Compute

AWS requires explicit task-level CPU/memory pairs. The relevant Linux choices
are 0.25 vCPU with 0.5, 1 or 2 GiB; 0.5 vCPU with 1-4 GiB; 1 vCPU with 2-8 GiB;
and 2 vCPU with 4-16 GiB. The latter ranges use 1-GiB increments. There is no
1-vCPU/1-GiB, 0.25-vCPU/768-MiB or 1.25-vCPU task. See
[AWS task sizing](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-cpu-memory-error.html).

At 730 hours, Linux On-Demand, **London and Frankfurt have identical compute
rates in the retrieved catalogs**
([London](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/eu-west-2/index.json),
[Frankfurt](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/eu-central-1/index.json)):

- x86: $0.04656/vCPU-hour and $0.00511/GiB-hour.
- ARM: $0.03725/vCPU-hour and $0.00409/GiB-hour.

These are AWS provider list prices; calculated monthly estimates are:

- Separate runtime task, **1 vCPU / 2 GiB**: x86 **$41.45**, ARM **$33.16**.
- Separate connector task, **0.25 vCPU / 1 GiB**: x86 **$12.23**, ARM **$9.78**.
- One of each, aggregate **1.25 vCPU / 3 GiB** across two valid tasks:
  x86 **$53.68**, ARM **$42.95** per Brain per environment.
- Two replicas of **each** service, four tasks: x86 **$107.35**, ARM **$85.90**
  compute. Two tasks total in the separate-service layout is only one pair,
  not HA. A simultaneously running staging pair is another pair, not free.

The task may retain the existing container memory ceilings and JVM heap limits;
extra billed task memory need not become extra heap. Fargate CPU allocation uses
shares rather than the current Docker CPU-quota contract, so equivalent billing
sizes are not proof of identical isolation/performance. Requalify CPU behavior,
native memory and all limits; do not copy host CPU affinity or swap settings.
[Container resource parameters](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task_definition_parameters.html)

### Single-Task Runtime + Connector Alternative

Two containers in one task can communicate on localhost. This reduces network
hops and shares one task IP, but couples startup, replacement and scaling.

- **1 vCPU / 2 GiB shared task:** x86 **$41.45**, ARM **$33.16**. The existing
  1,024 + 768 MiB container ceilings fit, but the task has only one CPU in total,
  less than the current 1.25-vCPU combined envelope. This is a **new reduced-CPU
  qualification candidate**, not a like-for-like saving. Container CPU weights
  must fit the task; do not carry over 1,024 + 256 units into a 1,024-unit task.
- **2 vCPU / 4 GiB task:** x86 **$82.90**, ARM **$66.33**. This is the smallest
  valid task with aggregate CPU capacity at least 1.25 vCPU. It costs more than
  separate tasks; per-container CPU semantics still need qualification.
- Two copies of a combined task could provide application redundancy across
  AZs, subject to state and draining tests. One combined task cannot.

ARM is a conditional option, approximately 20% lower compute here, **not a
qualified deployment**. Verify the published image manifest, pinned base images,
Python/native dependencies and end-to-end Java behavior on ARM; a Java JAR alone
does not prove image compatibility. Retain x86 as the conservative baseline.

## Costs Beyond Compute: London

All monthly figures below use 730 hours, with no assumed credits/free-tier
entitlement. Fixed resources can be shared across Brains; they are not all
necessarily per-Brain charges. Variable usage must be measured.
There is no separate ECS orchestration fee for the Fargate launch option;
this does not make its underlying services free.
[ECS pricing](https://aws.amazon.com/ecs/pricing/)

- **ALB:** $0.02646/hour = **$19.32/month**, plus $0.0084/LCU-hour. An average
  one LCU adds **$6.13/month**; one LCU is an illustration, not a minimum or a
  measured LoomAI load. LCU charging depends on the largest applicable
  connection/active-connection/bytes/rule-evaluation dimension. Streaming chat
  affects connection duration. A shared ALB can route multiple Brains, subject
  to routing/certificate/target-group limits. Public IPv4 is additional.
  [ALB pricing](https://aws.amazon.com/elasticloadbalancing/pricing/)
- **Public IPv4:** $0.005/address-hour = **$3.65/address-month**. A simple
  two-AZ internet-facing IPv4 ALB starts with two addresses (**$7.30/month**);
  allow for additional addresses as it scales. Two public-IP tasks add
  **$7.30/month**. Security groups can prohibit direct public ingress while
  public task addresses provide outbound connectivity; this is still public
  addressing, not private-only networking.
  [VPC pricing](https://aws.amazon.com/vpc/pricing/)
- **NAT gateway, if private IPv4 tasks need internet egress:** zonal London
  list price $0.05/hour = **$36.50/month**, plus $0.05/GB processed and the NAT's
  public IPv4 (**$3.65/month**). One zonal NAT therefore starts at **$40.15/month**;
  two for an AZ-local two-AZ layout start at **$80.30/month** before traffic.
  One shared zonal NAT is a failure dependency and can introduce cross-AZ
  charges. Regional NAT is a separate option with its own AZ billing model,
  not assumed in these scenarios. NAT processing and internet transfer may both
  apply to the same traffic.
  [London NAT catalog](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonEC2/current/eu-west-2/index.json)
- **Private endpoints are not a free NAT replacement:** the retrieved interface
  endpoint rate is $0.011/endpoint-AZ-hour (**$8.03/month**) plus initial-tier
  $0.01/GB. ECR API/Docker, logs and secrets may need different endpoints;
  S3 gateway routing is also relevant to ECR layers. AWS endpoints do not
  provide connectivity to public OpenAI/customer APIs or the existing non-AWS
  Platform. IPv6 can avoid some IPv4/NAT charges only after dependency and
  registry connectivity is qualified.
- **ECR:** standard private image storage $0.10/GB-month; an illustrative
  10-GB retained image set is **$1.00/month**, shared if reused across Brains.
  Same-region ECR-to-compute image transfer has no ECR transfer charge, but NAT
  processing can still apply. Scanning, cross-region replication and retained
  image generations can add cost. ECR is optional if the existing registry is
  retained with secure pull authentication; its access/transfer costs still
  need review. [ECR pricing](https://aws.amazon.com/ecr/pricing/)
- **CloudWatch Logs:** Standard ingestion **$0.5985/GB**, retention storage
  **$0.0315/GB-month** in this catalog. For illustration, 5 GB ingested costs
  **$2.99**, and 1 GB billed retained storage costs about **$0.03/month**.
  Queries, custom metrics, alarms, Container Insights and trace collection can
  add charges. Set retention and avoid logging credentials/chat content by
  default. [CloudWatch pricing](https://aws.amazon.com/cloudwatch/pricing/)
- **Transfer:** first paid London internet-out tier is **$0.09/GB** beyond the
  account's globally aggregated 100-GB/month internet-out allowance. Do not
  allocate that allowance independently to every Brain or assume it is unused.
  Regional cross-AZ transfer has a **$0.01/GB per applicable billed side** rate;
  check service exceptions (including ALB traffic) rather than applying it to
  every hop. Cross-region, AWS-to-existing-VM DB/Platform traffic and customer
  API egress require a traffic estimate; the VM provider may also bill its
  side. Internet ingress is generally free, but NAT processing is not.
  [AWS transfer rules](https://aws.amazon.com/ec2/pricing/on-demand/)
- **Storage:** task-local 20 GiB is included; extra ephemeral storage in London
  is $0.000129/GiB-hour (10 extra GiB = **$0.94/month/task**). This does not buy
  persistence. PostgreSQL/RDS or other durable database hosting, vector storage,
  EFS if selected, snapshots, backups, restore capacity, secrets/KMS, DNS,
  private tunnels/VPN and support are **additional and unpriced here** because
  no qualified service size/retention/IO/network design has been selected.

Illustrative **x86 infrastructure subtotals**, not complete Brain prices:

- One runtime + connector pair, public IP on each, one two-AZ public ALB,
  average one LCU, no NAT: **$93.72/month**.
- Same pair privately addressed, one zonal NAT with one public IP, same ALB:
  **$126.57/month**, plus NAT traffic. This is not two-AZ egress HA.
- Two replicas of each service across two AZs, private tasks, two zonal NATs,
  same ALB/one-LCU assumption: **$220.40/month**, plus traffic. Database/vector
  availability is still separate. Public-IP four-task alternative: **$154.70**.
- Before LCU usage, the first two scenarios are **$87.59** and **$120.44**.
  ALB/NAT remain billed while all tasks are stopped unless removed.

Shared infrastructure can amortize the floor, not eliminate per-Brain compute.
For the public-task example, `60.9769 * N + 32.7478` USD/month models N pairs and
their task IPs plus a shared ALB/two ALB IPs at an assumed aggregate one LCU.
LCUs can grow with N; database/storage and other exclusions still apply.
Frankfurt offers no compute-price advantage here; its extra ephemeral storage
rate is $0.000132/GiB-hour. London ancillary rates must not be silently used as
a Frankfurt all-in quote. Choose region around users, existing dependencies,
data residency and measured latency rather than these equal compute rates.

## Burst, Cold Starts And Availability

- Fargate bills provisioned task capacity while running, not time spent handling
  requests. Idle Java services still cost money. It is not credit-based CPU
  bursting; horizontal scaling adds tasks, with startup delay. Waiting for an
  external LLM does not disappear when more containers are added.
- Linux billing runs from image download to task termination, per second with
  a one-minute minimum. Short schedules still pay for startup.
  [Fargate billing](https://aws.amazon.com/fargate/pricing/)
- Desired/minimum count zero is supported, but there is no automatic durable
  HTTP-request buffer/wake-on-chat in a plain ECS service + ALB. An ALB target
  group with no registered targets returns HTTP 503, not a queued chat response.
  CPU metrics cannot originate from zero running tasks; AWS target tracking
  needs a demand datapoint before scaling out. A custom wake/queue/retry path
  would be new product behavior and is not proposed for this budget decision.
  [Scaling behavior](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/service-auto-scaling.html),
  [ALB failures](https://docs.aws.amazon.com/elasticloadbalancing/latest/application/load-balancer-troubleshooting.html)
- This image contains Java plus OCR/Python tooling. Pull, task/ENI provisioning,
  JVM initialization, database migrations/connections, authorization and health
  registration all contribute. Tens of seconds to minutes is a planning risk,
  **not a measured Fargate cold-start claim or SLA**. Existing Docker health
  start periods are allowances, not startup benchmarks. Measure cold and warm
  p50/p95 with the exact image before promising interactive latency.
- Use at least one warm On-Demand instance of **both** synchronous dependencies
  for low-cost chat; expect an interruption during replacement/failure of the
  sole replica. For application HA, use at least two of each across AZs, with
  readiness, graceful drain and persistent shared state. ECS replacement alone
  is not uninterrupted chat. Rolling updates can temporarily add billed tasks.
- Scale-to-zero is more appropriate for explicitly unavailable-hours demos,
  scheduled batch/indexing jobs or user-initiated prewarmed sessions. Stopping
  the Brain can also stop its JDBC/Quartz timers, callback handling and other
  background duties. A 100-running-hour pair would cost **$7.35 compute**, but
  that does not remove ALB, NAT, durable storage or the wake-up problem.
- **Do not use Spot for the sole live chat runtime or connector.** Spot tasks
  can be interrupted with two minutes' warning and replacement capacity is not
  guaranteed. Consider only interruption-tolerant, idempotent asynchronous work
  or nonessential surplus above a sufficient On-Demand baseline.
  [Fargate Spot](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/fargate-capacity-providers.html)

## Persistence And Platform Integration

**PostgreSQL and vector data must survive task replacement independently.**
Do not put the only database, canonical chat history, pending confirmations or
index on the task's writable layer. The supplied PostgreSQL shape happens to
match a 0.25-vCPU/0.5-GiB task, but that is not a safe durable database design
or an RDS instance size. Prefer a separately operated durable PostgreSQL
service with backups/restore tests; existing storage may be used only after its
secure connectivity and capacity are qualified. RDS cost is not included above.
[Task-local storage](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/fargate-task-storage.html)

Fargate supports persistent-storage integrations; it is incorrect to claim
otherwise. However, ECS service-managed EBS volumes are new per task and deleted
when the task terminates: not a stable database disk automatically reattached
to the next replica. EFS could persist files, but sharing one writable Lucene
index between replicas is not a proven multi-writer design. Choose and qualify
an existing supported external vector service (pgvector only if explicitly
selected/supported), or a durable/rebuildable single-writer index design. Vector
rebuild needs authoritative source objects, access rules and a readiness gate;
it is not permission to serve an empty index as complete knowledge.
[ECS EBS constraints](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/ebs-volumes.html)

The minimum future integration is a scoped ECS provider adapter, not a second
orchestration platform or a replacement chat backend:

1. Reuse release/version/source-artifact identity, target ownership, environment
   quotas, funding and lifecycle audit. Add ECS-aware target configuration,
   preflight, immutable task-definition/image evidence, service reconciliation,
   start/stop/restart/status/log/delete and exact owned-resource cleanup. Map
   account/region/cluster/service/task-definition/target-group identities into
   provider handles; verify authorization and scope before effects. No adapter
   or AWS credentials were implemented in this assessment.
2. Preserve a stable release-bound HTTPS endpoint instead of persisting ephemeral
   task IPs. The existing
   [endpoint service](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentReleaseEndpointService.java)
   and [target context](../../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/DeploymentTargetContextService.java)
   already require unambiguous owned release evidence. Provision ALB `ip`
   targets, host/path routing, DNS/TLS, health checks and appropriate streaming
   timeouts. Preserve per-target endpoint/binding identity and app assignments.
3. Retain verified issuer/audience/customer/tenant/deployment/session assertions,
   scoped public bootstrap origins, connector credentials, READ/WRITE authority,
   confirmations and budgets. Security groups/ALB are transport controls, not a
   replacement for application authorization. Localhost sidecar traffic still
   needs the existing trusted contracts. AWS IAM is not a chat-user identity.
4. Qualify every network direction: browser/Engage to runtime; Platform to runtime
   and connector administration; runtime to connector authz/actions; connector
   to Platform/customer APIs; runtime/connector to durable DB; LLMs, source
   storage and Desk callbacks. Coolify Docker DNS/private addresses are not
   reachable from an AWS VPC by default. An internal ALB is not reachable by
   the existing external Platform without private routing/VPN/other approved
   connectivity. Public TLS endpoints with scoped application auth and network
   restrictions are a different design, not a private-network claim. Public
   task egress IPs change, which matters to customer API allowlists; fixed NAT
   egress adds cost. Do not expose PostgreSQL or disable authz to make it work.
5. Keep canonical conversation/history, handover authority, queued deliveries,
   action receipts and pending confirmations in durable stores with identical
   tenant/session access controls. Reuse the same authority across replicas;
   sticky routing is not persistence. Validate multi-replica concurrency,
   timers/leases, migration ordering and safe draining; do not replay an
   uncertain business write after a task restart. Existing conversations stay
   pinned to their authorized target; a provider move must not silently clone
   history or redirect credentials. Reusing a VM-hosted DB leaves a VM failure
   dependency even when the ECS compute is multi-AZ.

## Staged Decision

1. **Now:** let the parent task finish the separately scoped owned-VM worker
   qualification. Use image-only releases, monitored limits and recovery tests.
   Do not purchase Fargate capacity just because the CPU looks inexpensive.
2. **Revisit when justified:** a customer funds AWS isolation/residency, measured
   host headroom is exhausted, multi-AZ availability has contractual value, or
   server operations cost more than the AWS premium. Compare incremental cost,
   not an invented VM invoice or a theoretical full-host Brain count.
3. **Only with new approval:** build one minimal provider adapter and one bounded
   canary using separate 1/2-GiB + 0.25/1-GiB x86 tasks, durable external state
   and an explicit public/private egress decision. Measure startup, authz and
   chat p95, simultaneous requests, actual memory, image pull, transfer/log
   volume, failover and restore. Then price the real database/network design
   in the [AWS Pricing Calculator](https://calculator.aws/). ARM or reduced-CPU
   sidecar testing is optional later work, not a prerequisite now. Avoid
   Savings Plans commitments before the steady-state workload is known.

## Public Price Evidence And Reproduction

Public catalogs fetched without signing or account credentials on 2026-12-01:

- [London ECS](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/eu-west-2/index.json)
  and [Frankfurt ECS](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/eu-central-1/index.json):
  publication/version `2026-11-25T15:02:50Z` / `20261125150250`, On-Demand
  effective date `2026-11-01T00:00:00Z`. London x86 CPU SKU `G265XVYY5YDS48U6`,
  memory `JPX9CCYJS97M953T`; ARM CPU `YEJBN6TMUWD8EV8P`, memory `ZHQV69PSVX9PGWTQ`.
- [London ELB](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSELB/current/eu-west-2/index.json):
  published `2026-11-25T18:58:32Z`; exact Application LB operation/usage
  filters are recorded below.
- [London VPC](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonVPC/current/eu-west-2/index.json):
  published `2026-11-30T18:27:28Z`, public IPv4 `CB3E2ZKHCN8Y7SYP`.
- [London EC2/NAT](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonEC2/current/eu-west-2/index.json):
  published `2026-12-01T00:46:33Z`, zonal NAT hour `D8BXG95NJW6MV3B3`,
  NAT bytes `ZECE57EY4F96YNAQ`. This large catalog is not needed to run the
  smaller compute calculation below.
- [London ECR](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECR/current/eu-west-2/index.json):
  published `2026-11-27T15:28:12Z`, standard storage `UKHV3Q6MJGAMQ6WM`.
- [London CloudWatch](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonCloudWatch/current/eu-west-2/index.json):
  published `2026-11-25T15:02:40Z`, Standard ingestion `S9T455EP2J2BR9R9`,
  retention `7YQ22RBNQBPK86VK`.
- [London transfer](https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AWSDataTransfer/current/eu-west-2/index.json):
  published `2026-11-19T10:58:41Z`, internet out `QZ73H5RGR5JYYB4D`,
  regional `AZWZGVDMDUNKBDTF`, global internet allowance `PB257JUQ8U6E6UPM`.

The catalogs label Fargate memory dimensions `hours` and `GB-Hours` in usage
types; sizes here follow AWS's 1,024-MiB-per-task-GB convention and are displayed
as GiB to avoid confusing 768 MiB with a valid task size. No account-specific
discount, credit, Spot rate, tax, currency conversion or LLM/embedding/API usage
is included. The scripts used Decimal arithmetic; displayed totals are rounded
only at the end. `current` URLs change: retain the publication/version above
and recheck before a purchase.

This read-only Python snippet recalculates the core estimates directly from
the public catalog and the stated ancillary rates; it creates no files:

```python
from decimal import Decimal as D
import json
from urllib.request import urlopen

H = D(730)
for region in ("eu-west-2", "eu-central-1"):
    url = f"https://pricing.us-east-1.amazonaws.com/offers/v1.0/aws/AmazonECS/current/{region}/index.json"
    with urlopen(url, timeout=120) as response:
        catalog = json.load(response)
    rates = {}
    for sku, product in catalog["products"].items():
        usage = product["attributes"].get("usagetype", "")
        if "Fargate" not in usage or "Windows" in usage:
            continue
        for term in catalog["terms"]["OnDemand"].get(sku, {}).values():
            for dimension in term["priceDimensions"].values():
                rates[usage.split("-", 1)[1]] = D(dimension["pricePerUnit"]["USD"])
    for arch, prefix in (("x86", "Fargate-"), ("ARM", "Fargate-ARM-")):
        cpu, mem = rates[prefix + "vCPU-Hours:perCPU"], rates[prefix + "GB-Hours"]
        runtime, connector = H * (cpu + 2 * mem), H * (D(".25") * cpu + mem)
        pair = runtime + connector
        print(region, arch, "runtime", runtime, "connector", connector,
              "pair", pair, "HA pair x2", 2 * pair,
              "shared 1/2", runtime, "shared 2/4", 2 * runtime)
        if region == "eu-west-2" and arch == "x86":
            alb, lcu, ip, nat = (H * D(x) for x in (".02646", ".0084", ".005", ".05"))
            print("public+ALB+1LCU", pair + alb + lcu + 4 * ip)
            print("private+1NAT+ALB+1LCU", pair + alb + lcu + nat + 3 * ip)
            print("HA private+2NAT+ALB+1LCU", 2 * pair + alb + lcu + 2 * nat + 4 * ip)
```

ALB filtering used `operation=LoadBalancing:Application` and exact usage
`EUW2-LoadBalancerUsage` / `EUW2-LCUUsage`; Outposts, reserved LCUs, Network
and Gateway LB dimensions were excluded. NAT filtering used exact operation
`NatGateway` and `EUW2-NatGateway-Hours` / `EUW2-NatGateway-Bytes`, not Regional
NAT entries. This avoids substituting a US-region example or another LB/NAT
product's rate for the London deployment.
