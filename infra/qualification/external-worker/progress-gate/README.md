# 010.82 private MCP progress gate

Run `node --test gate.test.mjs` here with Node 22. No install. Tests create disposable
loopback peers only. Importing the module or running it without opt-in opens no listener.

**Isolated synthetic test only.** Use a private test namespace where you control
both loopback ports. Verify the test ProdUS backend owns `127.0.0.1:8080`, requires
auth and has review progress enabled. Never point this at a shared deployment.
Use `node gate.mjs --isolated-01082` with one JSON object on private stdin, then EOF:
`{"keySha256":"<64 lowercase hex>","reviewGrantRef":"<synthetic UUIDv4>","snapshotRef":"s-<64 lowercase hex>"}`.
For a consented synthetic AI review, use its exact `ai-<64 lowercase hex>`
snapshot instead. An ordinary snapshot and AI snapshot are not interchangeable.
Use the SHA-256 of the disposable review connection's exact X-MCP-API-KEY, not
the key itself. No debug/header logs. Stop with Ctrl-C.

Within that test namespace route only `POST /mcp` through `127.0.0.1:18082`.
Keep normal gateway TLS, identity and auth checks. The gate forwards the original
key and body to the fixed backend; it cannot issue a grant or start a run.
Only MCP setup, ping, tools/list and the four review tools for the selected pair
are allowed. A real start **can create a job**. Do not retry uncertain writes.
Use MCP 2025-06-18 or 2025-11-25 and explicitly accept `text/event-stream`.

1. For the first matching `produs.review.start`, expect JSONL `progress-flushed`
   (original token, raw count 1, no total), then `holding` on the accepted receipt
   matching RPC, run, delegation and command. The gate holds it for 6500 ms once.
2. About 5 s into the hold, the **independent** authorized owner with `worker:read`
   should read `GET /api/worker-runs/v1/runs/{runId}/events` (follow `after` cursors).
   Require a new `type=progress, status=dispatching, progress=1` with no total
   or percentage **before** `released`. Correlate by run and time; isolate one start.
   Audit ID tags are the first 24 hex characters of SHA-256 of JSON.stringify(id).
3. Require `finished`, one match, one correlated final and the original result.
   For a fresh isolated negative control only, append `--wrong-token-canary`.
   One extra unregistered-token tick (raw 2, no total) goes on the wire; it must
   not appear in worker events. Never infer a percentage from a count.

The gate records socket writes, not downstream acceptance. The loopback observer
is a test double. Neither later scanner events nor worker wakeup prove live MCP progress.
