# Adaptive review CR-01: paired fixture candidate

Offline only, not a release or a new endpoint. The opt-in profile is off.
No active jobs, bindings, receipts, permissions, pricing or owner grants
are changed. The existing v2 authorization exchange is unchanged.

Run `node infra/qualification/external-worker/adaptive/verify.mjs` from
the repository root (Node 20, JDK 21, Unix). Supply the Runtime test
classpath through CR01_CLASSPATH, or use the current checkout's existing
WorkerJsonTest Surefire report and xmllint. No downloads or service starts.

## Paired verification

Use `node infra/qualification/external-worker/adaptive/fixtures.mjs`
to emit the exact UTF-8 JSON including its final LF. Compare the entire
stream to the SHA-256 in [contract.json](contract.json). Each route has
a separate approved scope, expected child correlation, named messages and
ordered cases. Reset the slot between cases. Apply the setup (including any
shorter consent); reconcileAfterUnknown describes an independent verified
history read after the unknown result, not additional worker requests.
Use each step's receivedAt and revoked status, not the computer clock.
Steps reference messages by name; negative messages have valid signatures
so the consumer has to validate semantics as well.

Each message's body is the exact decoded string, **not** the bytes of
the outer JSON string literal and not a reconstructed object. Sign as
WorkerChannel does: POST, raw path, UNIX seconds, nonce and lowercase
hex SHA-256 of those bytes separated by LF. HMAC-SHA256, unpadded
base64url. The public, synthetic UTF-8 key is
`public-offline-cr01-vector-not-a-key-` plus the sender (worker for
observation, receiver for admission/receipt, runtime for decision/outcome).
Never configure these as service keys. Paths under /offline/cr01 are
test labels. The wrapper authenticates test examples, including examples
of host-internal choices. It is not an MCP request or a proposed change
to the signed v2 grant. Test prices and timing are not an approved quote.

## Coverage and limits

- Reject an execution commit at cutoff, delivery at the earlier cutoff,
  revocation before ACK, and replay with different bytes. A lost ACK can
  be reconciled with the same receipt while consent remains active.
- Keep one producer/slot stream for both result kinds. Only verified
  history can bind a previously unknown child. Reject gaps, changed
  scope, stale or incomplete selections and a second terminal.
- Separate the maximum quote from usage. Unknown holds stay fenced;
  partial holds cannot start. Exercise 1+1, 5+1, 6+0, overflow, time
  shortage, no extra paid turn on FINISH, and exact-byte evidence.
- Platform-side offline result: 19 cases, 65 signatures, 132 scenario
  steps per route. The Runtime supplies WorkerChannel.signature and the
  strict WorkerJson parser. The remaining checks are a reference model,
  not real service calls, atomic database transactions, concurrent holds
  or durable delivery. Simulated results are not implementation proof.

CR-01 remains open until independent ProdUS comparison, agreement on
the deployed schemas and pinning both schema digests in reviewed release
configuration. Do not enable adaptive behavior with the existing 300s
parent and three 148s worker windows. No integration approval follows
from passing these fixtures.
