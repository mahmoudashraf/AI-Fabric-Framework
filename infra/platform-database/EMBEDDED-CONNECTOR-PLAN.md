# Embedded connector with a permanent standalone option

**23 December 2026: new-draft default in the candidate, isolated staging qualification.**
See [measured results, setup and remaining release checks](EMBEDDED-CONNECTOR-RESULTS.md).
The design and full rollout gates below are retained for reference. The
[lightweight standalone pair](BRAIN-RESOURCE-OPTIMIZATION.md#lightweight-standalone-connector)
remains the comparison. The approved default now applies to new standard
Brains only. Legacy versions keep separate placement. A configuration-only
switch requires a new version and fresh destination; no runtime history is
required for disposable Brains.

[Self-installation and separate customer-host placement](../self-hosted/CONNECTORS.md)
now support a paired, privately networked runtime and connector managed by
the customer. This is independent from managed cloud-to-customer connectivity.

## Decision

Keep the connector a supported, independently versioned Docker application
for customer installations. Add a second way to host **the same code** inside
one Brain's Java process, only when both roles may share a trust boundary.
No shared JVM across customers. Keep Actions available for every standard
Brain, including a new Brain with an empty action catalogue. A deployment
that intentionally has no connector today stays that way.

The approved work includes the runtime, Console, managed provisioning,
customer bundles and isolated tests. It does not authorize publishing
images or migrating production. AI Fabric already provides a constructor
for a scoped transport; no framework fork or new framework release is needed.

| Deployment | Runtime location | Connector location | Customer credentials |
| --- | --- | --- | --- |
| Existing managed pair | LoomAI worker | Separate container on worker | Connector-only inputs stay separate |
| Existing customer-hosted bundle | Customer | Separate container on customer infrastructure | Customer-controlled, existing secret references |
| Hybrid, explicit independent installation | LoomAI | Customer network, standalone only | Resolve upstream secrets on customer side; LoomAI needs service authentication, not the upstream passwords |
| Opt-in embedded | Same approved host as connector | In the Brain JVM | Process can access both roles' secrets; ineligible where separation is required |

The full customer-hosted bundle already provisions a connector. A turnkey
managed **connector-only** installation paired with a remote LoomAI runtime
is a distinct qualification and onboarding task. Do not describe the
current passive profile as that product. No reverse tunnel, new public
ports, or automatic access to customer networks is assumed.

## Current contracts to preserve

| Boundary in this checkout | What must survive |
| --- | --- |
| [Connector bootstrap](../../ai-infrastructure-module/ai-infrastructure-generic-rest-connector/src/main/java/com/ai/infrastructure/connector/rest/AIFabricGenericRestConnectorApplication.java), [routing](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/config/RestRoutingConfigLoader.java), startup validator | Same versioned YAML, placeholder resolution, limits, fail-fast validation and capability discovery. No second manifest format. |
| [Action execution](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/service/RestActionExecutionService.java) | Direct HTTP, provider-profile and source-projection routes; parameter templates, encoded paths, verified user context, allow/deny checks, status and error mapping, lists, targets, evidence and idempotency. |
| [Integration state](../../ai-infrastructure-module/ai-fabric-connector-engine/src/main/java/com/ai/infrastructure/connector/rest/config/IntegrationPersistenceConfiguration.java) | Explicit in-memory versus JDBC choice, separate schema/user, Flyway upgrades, source watermarks, active IDs, projections, webhook state and admin command receipts. |
| [Runtime configuration](../../ai-infrastructure-module/ai-fabric-runtime/src/main/resources/application.yml) and [admin proxy](../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/admin/RuntimeConnectorAdminProxyService.java) | Action catalogue, authz endpoint (may be independent of connector), distinct invocation/admin authentication, bounded response reads and admin idempotency keys. |
| [Profile catalogue](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/ManagedDeploymentProfileCatalog.java) and [service plan](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/RailwayProvisioningPlanService.java) | Hosted/passive controls runtime proxy configuration. It is not a process placement decision. Treat both independently. |
| [Coolify provisioning](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/service/CoolifyDeploymentProvider.java) and [customer bundle](../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/customerhosted/CustomerHostedBundlePackager.java) | Existing standalone image/role, private port 8082, route ownership, health checks, resource references, placement, rebuild, upgrade and rollback. |

AI Fabric's action executor builds the request, chooses direct MCP versus
connector dispatch, carries the trace, creates the idempotency key, applies
retry rules and parses results. The registry currently expects a base URL
for connector-dispatched actions. These are actual integration points, not
a reason to provide a fake URL or to fork the executor. Check the pinned
framework version at implementation time.

## Target design

```text
               One released action contract + routing artifact
                                     |
        AI Fabric planning, policy, confirmation and ActionConnectorExecutor
                                     |
                         trusted transport selection
                          /                         \
       current authenticated HTTP                  local invocation adapter
       standalone web application                  within one Brain process
                          \                         /
                     one connector application service
                 mapping, authz, retries, tokens, receipts
                    /               |                \
       customer/provider APIs   connector state   runtime callbacks
                                                    HTTP or local
```

The two paths are alternatives. Never execute both. Reverse callbacks need
their own parity proof; replacing only the Actions POST does not complete
embedding. External provider calls are still real authenticated HTTP calls.

### One implementation, two entry points

1. Move, do not clone, the existing request/result types, validator, mapping,
   template engine, policies, services and repository interfaces into a
   normal library. Keep source package names initially where feasible.
   Continue consuming the published AI Fabric data-sync and channel DTOs.
   Do not introduce a second connector SDK or copy framework classes.
2. Share the HTTP provider clients, OAuth token handling, rate limiting,
   signature verification, persistence adapters and migrations. Extract
   application operations currently in controllers (notably conversation
   event processing and admin commands) once. Keep transport-only concerns
   such as parsing HTTP headers and producing HTTP responses at the edge.
3. Keep the current connector artifact ID, main class, Dockerfile,
   entrypoint, environment names and endpoints as the standalone adapter.
   It imports the library. It must not depend on the runtime application.
4. Add a small runtime integration module that imports only explicitly
   named connector services. No scanning the standalone application, MVC
   controllers, global filters, schedulers, datasource or Boot configuration.
   Use qualified codecs, clocks, pools and settings. Do not allow a second
   primary mapper, default transaction manager or duplicate Flyway runner.
5. Put the same webhook ingress adapter behind the existing public routes
   in both packages. Register only the approved external webhook paths for
   embedded mode. Do not expose standalone execution, authz, actuator or
   admin endpoints on the runtime's public listener.
6. Enforce the ownership of the implementation in CI: one definition of
   each operation, one migration history, no runtime dependency in the
   standalone image, no duplicate handler registration, and the same
   contract suite against both hosts. A fix in core must exercise both.

### Framework and runtime changes requiring review

- **AI Fabric:** add an optional, connector-specific execution port at
  the existing send boundary. Keep request creation, policy, confirmation,
  action selection, cancellation, retry eligibility, idempotency and
  response parsing in the executor. The default delegates to the current
  outbound HTTP implementation. Only a trusted release can select local
  dispatch. Leave general outbound HTTP and external MCP gateway dispatch
  untouched. Adjust registry validation to require either a valid HTTP
  destination or a verified matching local implementation, never neither.
- **First prototype:** carry the original bounded request/response bytes
  across the local port to prove serialization parity. Explicitly bind
  action, tenant, deployment, target, release, verified caller and deadline
  from trusted runtime context, not request parameters. Preserve ordering of
  checks, including object ownership and action scope. A local name alone
  is not authority. Never grant admin power through ordinary invocation.
  Do not enable local mode for policies requiring independent network
  authentication, key custody or HMAC verification without equivalent proof.
- **Authorization:** only replace an authz hop when its reviewed target is
  this exact connector. Keep independent remote policy endpoints remote,
  deny-all policies denying and verified-only rules unchanged. Run the same
  protected-resource resolution and action-specific checks before outbound
  calls. No fallback to allow or anonymous identity on errors.
- **Runtime APIs:** factor operations behind the existing data-sync,
  indexing work, channel and admin controllers into scoped services. Use the
  same DTO validation, request/body bounds, permission, binding, audit and
  error mapping in both adapters. Never call a Spring controller directly
  with a fabricated request. Keep signed remote transport for standalone.
- **Isolation:** a single JVM cannot prevent runtime code from accessing
  connector secrets or prevent a fatal error from stopping both. Keep
  connector-only credentials out of prompts, chat, diagnostics and general
  runtime configuration. Credentials demanding process separation exclude
  embedding. No customer code or arbitrary plugin execution inside this JVM.
- **Concurrency:** preserve bounded pools, cancellation and per-call
  deadlines; reserve capacity for chat and health checks. Bulk sync must
  not run on request threads. Do not create a second retry loop. Keep
  budgets, receipts, and verified history unchanged. A timeout with an
  unknown write outcome is not proof of failure.

## Feature parity gates

Record one expected result per fixture, then run it against the known-good
standalone build, lightweight standalone and embedded candidate. Compare
status, normalized body, headers where relevant, trace linkage, persisted
state and the **number of outbound side effects**. Normalize only clocks,
generated IDs and transport-specific fields. Never compare by sending
duplicate production writes.

| Scenario | Required checks |
| --- | --- |
| Empty, valid and invalid configuration | Same fail-fast rules for required credentials, schema, upstream, mappings, runtime, sync and callbacks; missing optional features remain off. |
| READ, WRITE and failure | Paths, arrays, null/empty, response/error classification, selected/automatic evidence, allowed unconfirmed writes, required confirmation, refusal, cancellation, retries, duplicate keys and uncertain outcomes. |
| Provider and MCP | Expiring OAuth tokens, parallel refresh, rate limits, auth headers, timeouts, transient and permanent errors, provider allowlist, protected resources. Native MCP stays native; connector-dispatched MCP uses the selected port exactly once. |
| Customer boundary | Anonymous, wrong owner, scope, release, target, expired/forged identity and wrong admin credentials denied with zero unauthorized provider calls. Repeat across two simultaneous Brains. |
| Data and indexing | Scheduled, manual, incremental and targeted reads; pagination, inserts, deletes, locks, projections, partial failure and restart. Preserve batch and work-status contracts, vector ownership and authorized evidence filtering. |
| Provider webhook | POST and PUT with exact original bytes, signature, size, method, replay, collision, throttling, retries, dead state and authorized manual replay. Preserve external URLs and retry responses. |
| Conversation channels | Claim, lease expiry, delivery, acknowledgement, outcome retries, valid and invalid signed callbacks, wrong binding, clock skew, duplicate events and durable recovery. |
| Operations | Admin overview, action details, source status, reconcile, replay, receipt conflicts, audit, sanitized errors, trace propagation, health, metrics and readiness. No public admin route. |
| Deployment | New, upgrade, downgrade, export, import, rebuild, placement, key rotation, runtime restart, worker loss and rollback. Offline customer image pull/install and present bundle contract stay supported. |

## Delivery order

| Step | Work and exit criterion |
| --- | --- |
| 0. Baseline | Qualify lightweight standalone against the current packaged connector. Capture CPU, latency, RAM and failures separately. No profile change from a smaller JAR. |
| 1. Freeze the contract | Record synthetic allow/deny, success/failure and side-effect fixtures at every boundary above. Pin framework, image, routing, migrations, database and test digests. Identify any untestable feature as an explicit blocker. |
| 2. Extract core | Move shared logic behind narrow operations; keep HTTP the only active transport. Run all existing tests, packaged Docker role, customer bundle, PostgreSQL migration, downgrade and smoke checks. Compare against step 1 before any embedding. |
| 3. Framework adapter | Reuse the existing scoped executor port and real private control endpoint. Test absent adapter, invalid selection, downgrade, concurrency and direct MCP. Older framework versions must reject embedding, not silently change targets. |
| 4. Single-JVM prototype | Wire one isolated Brain, synthetic data, no paid AI calls. Add callbacks, webhook ingress, admin operations, metrics and readiness. Instrument first use and contention. Missing features block eligibility rather than being disabled. |
| 5. Platform and installation | Persist placement, validate ownership and permissions, update resource planning, service provisioning, verification and lifecycle operations. Generate matching Compose and Coolify plans. Retain standalone as default. |
| 6. Qualification | Complete the parity matrix, failure injection and resource tests below. Review results and first rollout target with owner. No silent upgrades. |
| 7. Optional rollout | After separate approval only, canary a new noncritical Brain with a rollback rehearsal, observe 24 hours and inspect latency, denied calls and receipts. Promote by explicit release only. |

## Platform and on-premises installation

- Introduce a versioned physical placement field, conceptually
  `SEPARATE`, `EMBEDDED`, or `CUSTOMER_ENDPOINT`, independent of
  `connector-hosted` / `connector-passive`. Missing fields resolve to
  existing behavior. Keep it out of untrusted action parameters. Validate
  compatibility against host, feature set, trust rules and image versions
  before publishing. No silent conversion on rebuild or import.
- Store the selected placement and compatibility version in the release
  review, resource fingerprint and recovery inventory. Display it once in
  deployment settings and the publish diff. Reuse current action forms,
  credential references, tests and diagnostics. No new action catalogue.
- For embedded, register one physical app with two logical roles. Count
  capacity once using measured joint peaks plus reserve. Preserve separate
  component health, read-only diagnostics and logs; a missing connector
  makes an action-enabled Brain unready. Do not send connector restart or
  delete requests to an unrelated worker or a nonexistent container.
- Keep current separate plans, private listeners, Docker images and secret
  boundaries for existing customers. The customer-hosted full bundle must
  work without the new mode. Never require outbound internet or a LoomAI
  connection to run an otherwise offline self-hosted deployment.
- For a new managed hybrid flow, first qualify supported private networking
  to the customer's independent connector, TLS identity, destination pinning
  and rotation. Generate a pinned connector-only package with its own local
  secret references and persistent storage. The Console should verify
  reachability, signed ownership, READ, denied wrong binding and any reverse
  callbacks before enabling it. An unreachable endpoint is a setup issue,
  not permission to launch an embedded replacement. Outbound-only network
  tunnels would be a separate design, not bundled into this change.
- Preserve connector-local tables, schema privileges and Flyway history.
  Keep independent database roles even if the physical PostgreSQL server
  is shared. Keep connector credentials, token caches, workflow state and
  raw webhook bodies out of exported configuration. Version the contract
  so customer-side standalone upgrades need not coincide with every runtime
  deployment. Test supported old/new version pairs in CI.

## Benchmarks and decision

Compare **lightweight standalone runtime + connector** against **embedded
runtime** on the same worker class, same action routes and versions, same
database, equal total CPU ceilings and equal overall memory budget. Preserve
headroom for the OS, neighbors and rollback. Do not claim savings from
simply reducing limits. Do not include indexes, DB or runners on only one
side. Do not add overlapping per-customer deployments to a busy worker.

1. Alternate at least three cold starts per arm. Measure elapsed and CPU
   seconds through readiness and the first authorized call. Sample after
   warm-up, 30 minutes idle and a full-day endurance run.
2. Compare simultaneous working-set peaks, PSS, anonymous memory, GC
   pauses, threads, direct buffers, DB sessions, CPU/request, idle CPU and
   throttled time. Capture p50/p95/p99, error counts and timeouts separately
   for chat, Actions, authz, sync, webhook and admin paths at 1/4/8 clients.
3. Mix indexing with chat and writes; inject slow/failed upstream calls,
   stale keys, lost responses, DB restarts and exhausted pools. Use local
   doubles for provider, embedding and LLM services. No paid AI calls.
4. Proposed go/no-go: all functional and isolation checks pass, no duplicate
   side effects, OOM, new swap or limit hits, at least 20% working-set
   headroom, at least 15% lower combined warm working set or a demonstrated
   safe placement gain, with no more than 5% worse p95/p99 or CPU per
   request for critical workloads. Repeat noisy comparisons. These are
   proposed thresholds, not measured results or guaranteed savings.

## Cutover and rollback

Start with new deployments. Existing customers opt in only after a separate
review. Freeze the applied version, routes, secrets, grants and ownership,
not an unpublished draft. Verify a database restore and both old and new
image digests. Use backward-compatible migrations. Rehearse privately with
synthetic fixtures; never shadow a customer write.

1. Stop admitting mutations, stop new claims and drain outstanding requests,
   callback dispatches and sync work. Pause existing schedulers and verify
   all leases are released. If an outcome is uncertain, reconcile it first.
   Ordinary action deduplication currently uses `InMemoryIdempotencyStore`;
   it is **not** a durable cross-restart guarantee. Admin receipts and
   webhook state do not make arbitrary provider writes exactly-once.
2. Fence the old writer before enabling the new owner. Transfer only
   scoped bindings and the existing approved state. Keep the original
   endpoint and release available but unable to process duplicate work.
   Reject concurrent ownership and stale callbacks. If a safe drain or
   single-owner guarantee is unavailable, keep the existing deployment.
3. Verify readiness, authorized read, denied cross-owner request, signed
   callback and admin status. Switch routing once and resume jobs only
   after verification. Never retry a failed local call over HTTP.
4. On regression, stop new writes, drain and fence the candidate, reconcile
   uncertain outcomes, restore the prior placement/route and compatible
   schema binding, and repeat the checks. Do not overwrite newer receipts
   with an old snapshot or auto-replay in-flight business operations.

**Updated decision:** use embedded for new standard Brains with a qualified
image and destination, retaining the separate option for customer deployments
and the independent managed assistant. Do not merge customers into one process.
The qualification gates above still apply to the shared release.
