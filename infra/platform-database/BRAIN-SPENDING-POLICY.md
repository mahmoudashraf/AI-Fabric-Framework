# Brain spending policy

The unit of configuration is one Brain's generation store in one environment.
The setting lives outside the published Brain definition. Installing a Runtime
with `deployment-local-spending-policy-v1` and migration V34 is a one-time
prerequisite. A fresh store starts **ENFORCED**. There is no conversion of
exercise approvals, session provisioning, or policy selection by chat clients.

| Mode | New interactive work |
| --- | --- |
| ENFORCED | Check the normal request, token, cost and allowance validity limits. |
| TRACK_ONLY | Record each authorized turn and actual provider usage without debiting or limiting it against those financial allowances. |

**TRACK_ONLY has no automatic expiry and may incur uncapped provider charges.**
It applies to all authorized conversations on that target, including suggestions,
interactive retrieval embeddings, delegated specialists and direct worker starts.
It does not change background indexing, managed task pools, document evaluation,
configuration authoring, reranking or another application's limits. The external
worker's own billing and authority remain separate.

Neither mode grants access or replaces owner consent. Signed message, specialist,
session, release, credential, rate-card and scope checks still apply. Stops,
workflow deadlines, loop limits, provider context and transport safety remain.
The reviewed GPT-5.4 mini transport omits the financial output cap while tracking;
other models keep their reviewed request bounds. A new signed message is a new
turn, not permission to reuse a prior approval.

## Platform admin API

Use a Platform administrator session. Both operations use:

    /api/deployments/{deploymentId}/targets/{targetProfileId}/spending-policy

1. GET the exact target. Verify its release and store. Read `mode`, `revision`
   and `tracked`. The setting persists across Runtime restarts and releases
   using that store; a turn receipt cannot transfer to a different release.
2. POST the following shape. Use a fresh UUID for this change and copy the
   release, store, approval, allocation fingerprint and revision from GET.
   The actor is taken from the signed Platform session, never from the body.

    ```json
    {
      "changeId": "<new UUID>",
      "releaseId": "<releaseId>",
      "storeUuid": "<storeUuid>",
      "approvalId": "<approvalId>",
      "runtimeFingerprint": "<runtimeFingerprint>",
      "expectedRevision": 0,
      "mode": "TRACK_ONLY",
      "confirmBillableUsage": true
    }
    ```

3. Require the returned change ID, requested mode and next revision. If the
   response is uncertain, GET again before taking any action. An identical
   last change by the same actor is idempotent. Stale changes are rejected.
4. To resume enforcement, use a new change ID, current revision, mode
   `ENFORCED` and `confirmBillableUsage: false`. Confirm the ordinary
   allowance is usable if new work should continue. No credit is reset.

Enabling tracking affects new turns only. Disabling it blocks subsequent
provider dispatches on tracked turns, even after re-enabling. Calls already
sent can still settle. The append-only change log records actor, UTC second,
release, store, mode and change ID. The `tracked` totals are cumulative:
admissions count turns, attempts count provider requests, and only settled
requests contribute measured input tokens, output tokens and rated cost in
nano-USD. Unresolved attempts are counted separately, not reported as free.
These figures are not a provider invoice or an external worker expense report.
