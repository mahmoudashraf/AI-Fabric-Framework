# Self-Hosted Provider Usage

## Contract

New local managed targets require both server-owned settings:

```yaml
platform:
  installation:
    mode: SELF_HOSTED
  deployment-operations:
    provider-usage-mode: CUSTOMER_KEY
```

Only active Coolify targets and active customer-owned deployments are admitted.
The OpenAI credential must be a deployment override owned by `DEPLOYMENT`, with
binding mode `REQUIRE_OVERRIDE`, and no managed/global/environment fallback.
`TEAM_AUTHORIZED` retains its exact server target allowlist; it is not a local
installation bypass. Existing SaaS `FUNDED` contracts remain funded.

The existing provider-budget ledger enforces company-approved chat attempts,
total tokens, estimated USD cost, expiry and provider output caps. It is not a
LoomAI balance or a new billing service. The reviewed OpenAI endpoint, model
rate cards and immutable runtime capability checks remain required. Private
OpenAI-compatible gateways and local inference are not qualified by this mode.

## First Setup

1. Create the owned Brain and register the installation's real Coolify target
   through the normal setup APIs. Keep staging and production target IDs
   distinct, even on one host.
2. As the workspace owner or authorized staff, save the actual company key with
   `POST /api/deployments/{deploymentId}/secrets`. This existing operation stores
   a scoped secret and binds `OPENAI_API_KEY` with `REQUIRE_OVERRIDE`:

```json
{
  "name": "COMPANY_OPENAI",
  "purpose": "OPENAI_API_KEY",
  "value": "<actual company-owned provider key>"
}
```

3. As the installation's `PLATFORM_ADMIN`, approve finite limits using the
   existing `POST /api/deployments/provider-usage/grants` API. This is a separate
   installation-admin approval, not a permission granted to `CUSTOMER_ADMIN` or
   `PLATFORM_OPERATOR`. Supply the actual customer/target/environment, unique
   grant and campaign IDs, the company's approval evidence and its payer
   reference. Example payload (replace IDs, evidence and expiry deliberately):

```json
{
  "id": "company-brain-staging-budget-1",
  "campaignId": "company-brain-staging-budget-1",
  "customerId": "<actual customer ID>",
  "targetProfileId": "<actual Coolify staging target ID>",
  "environment": "staging",
  "credits": {
    "chatAttempts": 50,
    "totalTokens": 200000,
    "costNanoUsd": 2000000000
  },
  "expiresAt": "2030-01-01T00:00:00Z",
  "binding": {
    "provider": "openai",
    "modelIds": ["gpt-4o-mini", "text-embedding-3-small"],
    "secretPurpose": "OPENAI_API_KEY",
    "managedSecretRef": null
  },
  "rateCardReference": "openai-gpt4omini-embedding3small-20261018-v1",
  "ownerApprovalEvidenceRef": "<actual company approval reference>",
  "payerRef": "<actual company provider-account reference>"
}
```

`costNanoUsd` uses billionths of USD; the example caps estimated cost at USD 2.
These are whole-grant lifetime limits, not limits replenished on every release.
An approval creates a grant only. It does not create a runtime wallet, allocation,
deployment entitlement or verification receipt. Approval/expiry values above are
illustrative, not a default or permission to spend.

4. Publish a supported provider configuration, then use the normal apply flow:

```json
{
  "llmProvider": "openai",
  "embeddingProvider": "openai",
  "openaiModel": "gpt-4o-mini",
  "openaiEmbeddingModel": "text-embedding-3-small",
  "openaiMaxTokens": 2048,
  "enableFallback": false
}
```

The first apply records immutable `CUSTOMER_KEY` core authorization, then
allocates the approved limits, supplies `LOOMAI_PROVIDER_BUDGET_ENABLED=true`
and the credential fingerprint, initializes the actual runtime ledger, commits
its receipt, activates it, and checks the runtime readback. No public raw-limit
allocation/initialization API is introduced. Missing approval, unresolved key,
unreviewed model/endpoint, expired limits or an incompatible runtime blocks the
normal operation. An export's disabled budget flag must not be copied here.

The alternate reviewed rate card
`openai-gpt4omini-gpt54mini-embedding3small-20261024-v2` supports the existing
`gpt-5.4-mini` profile. Its binding must include `gpt-4o-mini`, `gpt-5.4-mini`,
`gpt-5.4-mini-2026-03-17` and `text-embedding-3-small`, matching the runtime's
reviewed model set. Model choice must match the approved rate card.

## Continuation And Accounting

`GET /api/deployments/provider-usage/grants/{grantId}/quota` reads the existing
grant projection under its normal access checks. Runtime usage remains in the
existing deployment-local ledger and signed/read-authorized runtime readback;
grant allocation totals are not per-call usage totals.

New releases reuse the same allocation, credential identity and active store;
they do not replenish limits, reset usage or replace the ledger. A stored local
allocation is recognized only through its original immutable core authorization.
It cannot be relabeled `FUNDED`, and cannot authorize a later release whose own
core authorization is absent. Unattributed historical allocations remain under
the existing funded contract, never an inferred local exemption.

Use the existing administrator-reviewed top-up and validity-extension APIs when
the runtime advertises those capabilities. Do not issue a fresh grant or erase
an allocation to work around expiry, exhaustion, uncertain receipts or a changed
provider credential. Reranking retains its separate company-owned key, approved
limits and existing guarded runtime compatibility contract.

`CUSTOMER_HOSTED_COMPOSE` remains the separate export contract. This managed
local path creates no export metadata and makes no change to SaaS grant terms,
recorded approvals, usage, ownership or artifact verification.
