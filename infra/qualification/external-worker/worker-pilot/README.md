# External review pilot

Test support only. No deployment, provider transport, SQL, allocation top-ups or
auth bypass. Use **one fresh isolated** Runtime, database and pilot working
directory. Never point this at an existing service or repurpose a Vega ledger.
The operator owns deployment, host routing, grant creation and all secret inputs.

## Offline preparation

Run from this directory on the Mac with the already-built matching Runtime
(`target/classes`) and its locally installed dependencies. Build uses JDK 21,
Node 22.23.3, and offline Maven only. Rebuild the helper when dependencies change.
Use the verified JSON emitted by [WorkerPilotConfig.java](../WorkerPilotConfig.java).

```bash
bash pilot.sh build
bash pilot.sh check
# WORK is a new private 0700 directory outside the repository.
# RELAY_IDENTITY is sha256:<64 lowercase hex> of the exact trimmed synthetic
# relay token supplied to this Runtime, never the upstream provider credential.
bash pilot.sh prepare "$WORK" "$FIXTURE_JSON" "$RELAY_IDENTITY" rel-review-pilot
```

`check` does an offline wire round trip and inspects the local candidate's
checkpoint wrapper. **BLOCKED means stop**: WorkerSession's checkpoint wrapper
must forward externalGoal() from the durable store. An inherited false prevents
WAIT_EXTERNAL even if Runtime reports workerBound. The harness will not patch
or substitute that host. Recheck on the matching rebuilt candidate.

`prepare` validates the published bytes with Runtime's WorkflowAssistanceBundle,
checks the private identity and the four action pins, and writes only new files.
Use the same files, release, DB and secrets across restart. Never source the
fixture as a shell script or merge arbitrary draft settings into Runtime.

- Load `runtime.env` as an environment overlay and mount `ai-actions.yml` at
  `/config/ai-actions.yml` (or set `AI_ACTIONS_CATALOG_PATH=file:/...`).
  This is the runtime catalogue, not the draft. Keep managed MCP and remote
  authorization active. The manifest mode is executor / BOUNDED_ITERATIVE,
  goal enabled, not conversational autonomy or configuration authoring.
- Supply a dedicated PostgreSQL URL, driver, username and password via
  `SPRING_DATASOURCE_*`. Run the candidate's normal Runtime Flyway migrations
  including V31. `AI_EXECUTION_ASYNC_REPOSITORY=JDBC`, schema initialization
  false, and independent `AI_EXECUTION_ASYNC_ENCRYPTION_SECRET` and
  `AI_EXECUTION_ASYNC_FINGERPRINT_SECRET` are required. No memory fallback.
- Supply isolated `LOOMAI_WORKER_EVENT_SECRET`, `LOOMAI_WORKER_DELIVERY_SECRET`
  matched to the test receiver, `LOOMAI_MCP_PLATFORM_BASE_URL` and
  `LOOMAI_MCP_EXECUTION_API_KEY` for the private bridge, and connector/authz
  addresses and keys. Use distinct high-entropy secrets (at least 32 bytes).
  Keep delivery HTTPS with the published host and normal certificate checks.
- Supply the test relay token as Runtime's `OPENAI_API_KEY`. The bounded resolver
  requires its canonical OpenAI base URL; **do not** set a different provider
  base URL or permit direct egress. The operator must establish the isolated
  metered transport before launch. No public bootstrap, provider fallback,
  alternate model or other paid workload. This client does not start the relay.
- For the operator-only commands below, create `$WORK/worker-auth.env` mode
  0600 with just `AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY` and
  `AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY`, matching the two keys
  injected into this Runtime. Do not use a general environment or provider file.

## Private commands

Only after explicit operator authorization. Select the local Runtime using
`PILOT_SOCKET` (the operator's brain.sock) **or** `PILOT_PORT` (127.0.0.1).
No redirects, proxies or automatic retries. Commands print JSON to stdout;
keep results in the isolated workspace. Use private admin connectivity directly,
not an ingress gated on the as-yet-inactive provider budget health check.

```bash
export PILOT_SOCKET="$SESSION/brain.sock"
bash pilot.sh budget "$WORK"
bash pilot.sh activate "$WORK"
bash pilot.sh ready "$WORK"
# The operator must first obtain the matching approved grant and snapshot.
bash pilot.sh start "$WORK" "$REQUEST_KEY" "$GRANT" "$SNAPSHOT" < "$OBJECTIVE_FILE"
bash pilot.sh status "$WORK" "$RUN"
bash pilot.sh events "$WORK" "$RUN"                  # append opaque cursor to continue
bash pilot.sh input "$WORK" "$RUN" "$INPUT_KEY" "$REVISION" "$INPUT_REQUEST_ID" < "$ANSWER_FILE"
bash pilot.sh cancel "$WORK" "$RUN" "$CANCEL_KEY" "$REVISION" < "$REASON_FILE"
bash pilot.sh result "$WORK" "$RUN"
bash pilot.sh budget "$WORK"
```

The actual Runtime signer issues an rpa1 assertion for each request alongside
the trusted-backend API key. Identity is PRIVATE_RUNTIME_BACKEND_MEDIATED,
TRUSTED_BACKEND, issuer review-pilot-private, audience/deployment dep-review-pilot,
tenant ten-review-pilot, customer cus-review-pilot. Admin subject
review-pilot-budget-admin receives only overview or budget-write authority.
Application subject produs-backend receives worker:start plus the exact pinned
specialist/action scopes, or only worker:read, worker:input or worker:cancel.
Start assertions last 900 seconds because Runtime clips the goal deadline to
assertion, grant and profile expiry. Other assertions last 90 seconds.

Activation reads `/api/admin/provider-budget` and `/api/admin/overview`, verifies
scope, release and bundle, POSTs the Runtime-fingerprinted `allocation.json` to
`/initialize`, then POSTs the exact approvalId, runtimeFingerprint and returned
storeUuid to `/activate` under the same budget path. `store.json` pins the UUID.
Re-running activation only reconciles the same allocation. Do not delete the
pin, reset the DB, extend the expiry or replace an existing allocation.

The default pilot uses gpt-4o-mini. For a separate comparison use
`PILOT_REVIEW_MODEL=gpt-5.4-mini` only on the fresh `prepare` command. Use
an empty store (`pilot_comparison` for the isolated harness), its own release,
new approval files, and the same cumulative relay meter. The helper selects
the matching reviewed rate card. The isolated `produs-config.mjs` helper
accepts `PILOT_DB=pilot_<suffix>` for a distinct, newly provisioned pilot.
Use the prepared files and the same store across restarts and repeat runs.
Do not change the model of an active grant or reset its remaining allowance.

Limits: MAX_COMPLETION_TOKENS, 4,096 output tokens, no
reasoning effort, 8 chat admissions (not 8 model calls), 2 hours from prepare,
at most 1,000,000 tokens and **4,500,000,000 nanoUSD = USD 4.50**, reduced to
the binding's maxTokens/maxCostMicros. One conservative reservation needs at
least 132,096 available tokens for 4o mini or 404,096 for 5.4 mini. A lower deployed binding always wins. The
operator must enforce the USD 10 combined Vega + review ceiling separately;
this ledger cannot see Vega. Compare accountedUsage, providerAttempts and the
independent meter, including unconfirmed holds, before further work.

HTTP 202 means accepted, not completed. After a lost response, reconcile by
the same key and identical body, never a fresh start. Inspect status, pending
input ID, revision, remote cancellation, delivery and final coverage. Only a
matching WAITING_EXTERNAL, same-run wake across restart and actual worker
receipts can demonstrate durable execution. No command here fabricates evidence.
