# One-assignment tracking exercise

This is an operator-only exception, disabled by default. V33 installs no policy.
The only intended use is one separately approved specialist chat on the demo
deployment. A customer, model, tool or chat request cannot select this mode.

**Cost:** the tagged provider calls are billable. Neither the normal token and
money limits nor a historical dollar ceiling bounds these calls. No funds or
credits are added. Get explicit approval for that exposure, the exact target
and the time window before activating. A deployment approval is not consent to
read a repository or to send a message.

## Before activation

1. Keep new starts closed on both sides. Verify operator authority, idle state,
   no pending provider attempts, existing account stops, previous receipts,
   deployment and tenant, database identity, backup and rollback path. Verify
   the rollback image accepts the migrated schema before switching. Never
   downgrade the ledger, erase usage, replay a grant or restart an old writer.
2. Install the reviewed Runtime with the matching product budget libraries
   and V33 using the normal release path. The control plane requires a current
   approval even for the same allocation. If expired, get a separate short
   expiry-only extension for installation behind closed routes. Keep all
   limits, counters, model, prompts, task and worker authorities unchanged.
   Do not run the exercise on the ordinary allowance.
3. Verify the actual release, assignment, store and allocation fingerprint.
   Re-pin the application and worker under hold. Independently verify their
   owner, product, repository, revision, read-only permission, one skill and
   tracking policy. The Runtime does not infer these from a question. The
   application owns this scope and its own provider settings. The release
   must support the approved GPT-5.4 mini chat transport. No direct review,
   internal chat, managed task or embedding inherits the exception.

## Private operator sequence

Run [the script](tools/track-only-exercise.sql) with psql -X on the verified
Runtime database only. Use a protected operator session and named psql
variables, never client-supplied SQL, checked-in identities or shell history.
Treat a nonzero exit, wrong target or unexpected readback as a stop. Status
takes an approval lock too; do not poll it continuously.

Common inputs: operation, store_uuid, fingerprint, approval_id, deployment_id,
customer_id, target_id, environment, exercise_id (new UUID), release_id and
tenant_id. Use exactly the same values for the following operations:

1. **authorize**: additionally supply operator_id, approval_ref (audit reference,
   not a credential), owner_sha256, specialist_id and until_epoch (UTC seconds,
   at most two hours from DB time). One row per approval and release, even if
   revoked. Verify bound=false, claimed=false, zero attempts. An active window
   can report TRACK_ONLY readiness after ordinary expiry; this is not authority
   for an ordinary request.
2. **bind**: after re-pin establish the exact authenticated conversation on the
   application server before sending. Supply owner_sha256, specialist_id and
   session_sha256. Both hashes are lowercase SHA-256 hex of the UTF-8 canonical
   lowercase UUID string without whitespace or newline. The owner is the
   verified subject; the session is the conversation ID, not the login token.
   Verify bound=true, claimed=false on both sides. Never bind a second session.
3. After the paired checks and explicit go-ahead, require fresh consent and
   a separate Send. The first matching backend-signed external assignment
   claims the window atomically. The request binds the original message,
   specialist, grant, snapshot and objective. No automatic retry, fallback
   owner or second send, including on an uncertain response. The original
   authority expiry, exercise expiry, workflow deadline, tool limits, safety
   and model context bounds still apply. Stop closes future dispatch; already
   sent requests may still settle.
4. **status**: verify claimed=true for that exercise, inspect settled amounts
   and pending and unknown counts, and independently check signed events,
   terminal receipt, manager result and authenticated saved readback. Cost is
   in nano-USD. Exercise attempts are separate from ordinary and task balances.
   Unknown is not zero. The worker ledger is separate; neither a reservation
   nor a settled estimate is a provider invoice.
5. **revoke** on completion, cancellation, mismatch or abandoned setup. Restore
   all holds, check revocation and outstanding settlements on both systems.
   Preserve the audit row, all counters and unresolved attempts. Do not infer
   a successful review from a successful chat response or accounting entry.
