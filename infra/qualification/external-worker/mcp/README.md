# Isolated ProdUS review MCP bridge

Mac qualification only. No deployment, installation, provider, account lookup or model call.
Run from TheBaseRepo with the existing JDK 21, cached Maven dependencies and the
companion build in `../ProdUS/backend/target/classes`. Only the companion's
`ReviewTool.class` is loaded. No tests or product sources are patched or installed.

## Check without a receiver

```bash
bridge=infra/qualification/external-worker/mcp/bridge.sh
bash "$bridge" check
```

This runs an ephemeral IPv4 loopback Tomcat listener, verifies a 401, then
sends four intentionally incomplete requests through Platform's actual
`McpSafeHttpTransport.managedExecution` and gateway internal filter, controller,
action service, native schema validator and stream writer. Platform's
`McpGatewayFrames` must decode all four original invalid-argument results.
No receiver is contacted. This is **not** evidence of a successful tool call,
a live tick, a worker wake or a deployment. Build output is temporary; use
Ctrl-C or TERM for cleanup. Maven runs offline and no dependencies are copied.

## Connect the isolated pilots

1. Use agent 3's **complete** `WorkerPilotConfig` JSON, not just the projected
   planner actions. Start the companion `ReviewPilot serve` separately with
   binding `pilot`, application subject `produs-backend`, and its disposable
   certificate valid for IP 127.0.0.1. Wait for its verified grant handoff.
   Do not run against the ordinary ProdUS MCP catalogue or an existing grant.
2. Supply only this pilot's variables from the private launcher. Never use
   customer, production, staging, provider, signing or deployment credentials.
   Do not source a workspace environment file. Do not print the keys.
   - From the receiver: `PILOT_PORT`, `PILOT_GRANT_FILE`, `PILOT_MCP_KEY`,
     `PILOT_TRUSTSTORE` (certificates-only PKCS12), `PILOT_STORE_PASSWORD`.
   - Generate a distinct, random, disposable `PILOT_BRIDGE_KEY` for this
     session. Both keys must be at least 32 characters. Pass key values using
     the launcher's process environment, not command arguments. The Java
     bridge receives secrets over a private pipe.
   - Optional `PILOT_BRIDGE_PORT` defaults to 18100. The receiver must have
     a different port. Customer `cus-review-pilot` and tenant `ten-review-pilot`
     are pinned and must match the test Runtime.
3. With those variables exported in the isolated launch context:

```bash
bridge=infra/qualification/external-worker/mcp/bridge.sh
bash "$bridge" discover                 # optional; names and schema hashes only
bash "$bridge" serve "$PILOT_CONFIG"     # foreground; full WorkerPilotConfig JSON
```

Both commands perform real, read-only MCP initialization and discovery at
`https://127.0.0.1:$PILOT_PORT/mcp`. Serve requires exactly the four review
schemas, verified gateway hashes, compiler-generated action IDs, mapping, modes,
one attempt, revision 1 and connection `mcp-example`.
Only one approved grant, snapshot, run, delegation and deadline can use this
process. At most the compiled call limit or 32 calls, whichever is smaller.
Restarting this process is **not** a durable budget or replay mechanism.
Stop it after the test. It exits at grant expiry.

4. Wait for `READY MCP bridge`. In the separate local Runtime set
   `LOOMAI_MCP_PLATFORM_BASE_URL=http://127.0.0.1:18100` (or the chosen port)
   and `LOOMAI_MCP_EXECUTION_API_KEY` to the exact temporary bridge key.
   Import the compiler's `runtimeEnv` and `runtimeActionsConfig`. The deployment,
   target and authenticated service subject must match exactly. Only synthetic
   deployment `dep-review-pilot` and target `dtp-test` are eligible.
   Regenerate older compiler fixtures; there is no ID translation.
5. The worker calls `POST /api/mcp/runtime/{deployment}/{target}/actions/execute`
   with `X-LoomAI-MCP-Runtime-Key` and `Accept: application/x-ndjson`. The
   write idempotency key must equal the host-generated command ID. The
   Runtime owns authorization callbacks, journal, steering, status, cancellation
   and delivery. Do not replay a lost write. Observe progress at Runtime,
   separately verify the correlated receipt, then verify the actual owner report.

## Fidelity boundary

The local servlet substitutes for Platform deployment, release, repository,
authority and secret resolution. It reconstructs just the reviewed contract;
no input can choose an endpoint or auth profile. A second authenticated HTTP
POST on the same loopback listener uses the real Platform transport and gateway
classes, including SDK initialization, schema drift checks, progress token
correlation, SSE parsing and NDJSON flushing. No mock MCP, model or receipt.

The gateway service requires an HTTPS identity; `https://192.0.2.1/mcp` is
a TEST-NET-1 **label only**. The isolated SDK client maps only that constant
to the one TLS loopback receiver and rejects all other URIs, DNS hosts and
direct calls. Hostname verification stays enabled. Public egress policy,
hosted TLS/edge behavior, production Spring wiring and a real published
Platform binding are **not** qualified. The signed Runtime/ProdUS callback
channel is separate and does not traverse this bridge.
