# External specialists (010.88)

This is the breaking candidate, not a description of the old running pair.
A published conversation team has one internal manager. The manager delegates
to a stable profile ID. Execution is INTERNAL or EXTERNAL on that same profile;
the application, not a worker capability list, authorizes the exact job.
A simple MCP tool invocation can stay an ordinary action.

## Owner setup

1. On a managed Brain, enable conversation control, persistent execution on the
   Brain chat database, and Autonomous. Connect a business-authenticated MCP
   server. Import four distinct tools on one reviewed connection revision.
   A remote agent can run anywhere; a public direct chat, an arbitrary server
   URL in a prompt or a customer-hosted Brain export is not this integration.
2. In Specialists, add a conversation team and an external leaf. Choose the
   worker's stable specialist ID (a lowercase slug of at most 48 characters).
   Configure its purpose, instructions, unique binding ID, positive revision,
   application subject, private HTTPS delivery URL and separate signing key
   references. Map the four MCP actions in the specialist. No direct tool list
   or delegation from this leaf. Do not give the manager its commands. Add an
   internal leaf to the same manager for local work.
3. A Brain administrator reviews the change. Provision the two signing secrets
   separately for each binding. Review tool schema hashes, target, limits and
   grant issuer before publication. Commands must be non-anonymous,
   preauthorized, single-attempt and idempotent by command ID. Status is read
   only. Proposal recording is local to the explicit workflow, not a fifth MCP
   command. Keep ordinary actions and managed tasks separate.

| Operation | Access | Example MCP name | Contract in addition to common fields |
| --- | --- | --- | --- |
| Start | Write | agent_begin | instruction, evidenceScope |
| Steer | Write | agent_continue | jobId, expectedJobRevision, instruction, evidenceRefs |
| Status | Read | agent_status | jobId when known, fromSequence, lookupCommandId for reconciliation |
| Cancel | Write | agent_cancel | reason, jobId when known |

Common fields: `version`, `runId`, `delegationId`, `commandId`, `reviewGrantRef`,
`snapshotRef`, `deadline`. Runtime supplies the control fields. Do not expose
credentials, destinations, identity, budget or approval material to the model.
The wire schemas in the [publication fixture](../../../Platfrom/backend/src/test/java/com/ai/fabric/platform/backend/deployment/specialist/ExternalWorkerBindingTest.java)
and the [worker runtime](../../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/worker)
are authoritative. The current contract is evidence-oriented, not an arbitrary remote
code execution API.

## Two admissions, one execution service

**Explicit, private backend:** POST `/api/worker-runs/v1/runs` with a unique
`Idempotency-Key` and this exact body:

```json
{"specialistId":"repository-review","reviewGrantRef":"grant","snapshotRef":"snapshot","objective":"Review approved checkout performance."}
```

Use the configured application subject, `worker:start`, the published specialist
scope (fixture: `specialist:workflow-repository-review@1`), its command and
proposal scopes. Read, input, cancel and drain have their own worker scopes.
The manager does not select an alternative. A binding ID is a callback route,
never a start selector. ProdUS alone chooses SOURCE vs EVIDENCE and its methods.

**Manager-driven conversation:** trusted application backend, signed end-user
identity, POST `/api/chat/me/conversations/{conversationId}/messages` with
`Idempotency-Key`. Use fresh, unused approvals, never the explicit example grant.

```json
{
  "query": "Compare the approved checkout findings with our internal guide.",
  "applicationTask": "CONVERSATION",
  "specialistApprovals": [
    {"specialistId":"repository-review","reviewGrantRef":"chat-grant","snapshotRef":"snapshot","objective":"Review approved checkout performance."}
  ]
}
```

The trusted backend checks current owner consent first. It signs the normal
chat message and query scopes, `workflow:execute`, the published manager's
required scopes, and one `assignment:<digest>` scope per eligible external
specialist. Never accept signed scopes, recipient, grant or raw objective from a
browser without checking the owner's actual approval. The digest is lowercase
SHA-256 over the following ordered fields. Encode each as UTF-8, preceded by its
byte length as an unsigned four-byte big-endian integer:

```text
conversation-assignment-v1, tenantId, customerId, deploymentId, releaseId,
authenticated ownerId, conversationId, idempotency key, exact query,
specialistId, reviewGrantRef, snapshotRef, approved objective
```

Do not include delimiters or a newline. This is an assertion scope, not a
credential. The Brain rechecks it at admission and execution. Chat does not
require `worker:start` or `configuration:author`. The manager sees eligible
profiles and may choose an internal specialist instead. An ordinary message
without this background contract never starts a remote job.

**Internal only:** submit the same signed CONVERSATION task with an explicit
empty `specialistApprovals: []`. Use the same framing but sign only these fields:

```text
conversation-internal-v1, tenantId, customerId, deploymentId, releaseId,
authenticated ownerId, conversationId, idempotency key, exact query
```

Missing approvals are invalid. The empty list has a distinct signed scope,
so dropping approvals from an external request is not a valid internal request.
No remote member is eligible with an empty approved set. Keep the original
message scope when refreshing an assertion; a clarification is not new consent.

Poll `GET /api/chat/me/conversations/{conversationId}/work/{workId}` with
the same identity. Use the returned request revision and a fresh key for
`POST .../work/{workId}/control`, e.g.
`{"command":"RESUME","requestRevision":1,"directive":{"query":"Use the approved checkout trace."}}`.
A fresh clarification is only available to the manager. The worker must
correlate its input request to the active command, supply approved evidence
references, and accept a steer on the same job and revision. A reconnect is not
a reply. No external result is pushed to the explicit application outbox for
these jobs. The manager writes the final conversation answer. Only local model
calls use the normal Brain meter; commands and deadlines remain bounded.

## Console and Engage

The generic embed supports the operator-reviewed `private-specialist-chat`
profile. It is absent unless all four settings below are configured. These
are examples, not a registration or live destination. Do not use an existing
demo, production issuer, app credential, approval or shared browser account.

```properties
platform.ai-workspace.specialist-adapter.origin=https://owner.produs-stage.test:18443
platform.ai-workspace.specialist-adapter.customer-id=<approved-staging-customer>
platform.ai-workspace.specialist-adapter.consumer-id=<approved-staging-consumer>
platform.ai-workspace.specialist-adapter.release-id=<verified-staging-release>
```

1. Register the isolated consumer against its verified release and approve the
   exact origin. The operator selects **Generic workspace**, website embed,
   backend-mediated private runtime and **Signed-in specialist chat**.
   Pin the normal reviewed interaction/theme/auth profiles for customer editing.
   The shell has no public Runtime tokens: `public`/`none` applies to the
   embed assets, not access to messages. Owner sign-in is enforced by the
   private site's backend **before** bootstrap. There is no Supabase/anonymous
   fallback. Recheck readiness after a release change.
2. An active, ready installation with a single matching HTTPS origin exposes
   **Open signed-in chat** in Console. This opens the site's `/engage` page,
   not a staff session, anonymous chat, or a simulated response in the designer.
   Provision the site with the exact public installation ID and assignment
   revision. Reject a mismatch before serving its adapter. A host that mounts
   the widget directly must clear it on logout or a change of owner.
3. Same-origin POST `/api/engage/bootstrap` uses the private adapter v1 schema,
   signed-in cookie, `fetchCredentials: "include"`, a scoped `X-CSRF-Token`,
   `features.specialistConversations: true`, `routes.conversationsUrl`
   (`/api/engage/conversations`) and `conversationMessageUrlTemplate`
   (that URL followed by `/{conversationId}/messages`). Do not expose grant,
   objective, snapshot, runtime keys, assertion or worker IDs to the browser.
4. POST `{}` to the conversations route restores the server-owned conversation
   ID and optional active parent work ID. All remaining paths below are relative
   to that conversation. Ordinary sends carry only `query`. For external
   eligibility, POST `{query}` to `specialist-approvals`. The response is an
   expiring non-bearer `approvalHandle`, epoch-ms `expiresAt` and exact
   `/engage/review/{conversationId}` path. Only the authenticated owner
   reviews the fixed scope. POST `{approvalHandle}` to
   `specialist-approvals/status`; only APPROVED enables the explicit send.
   No approval appears in URL parameters or persistent widget storage.
5. POST `{query,specialistApprovalHandle}` to `messages` with a fresh
   Idempotency-Key. The adapter checks session, identity, conversation, exact
   query, expiry, release and consent, then redeems once. A lost response uses
   the same key/body. Ambiguous execution requires reconciliation, not a
   second grant or start. GET `work/{workId}` and POST
   `work/{workId}/control` are bound to the parent, not the worker.
   Resume with the current revision and a new key; CANCEL is a request,
   not proof of a remote stop. Show only a completed manager-reviewed answer.
6. Before staging, build the generic experience pack and widget, then run
   `npm run smoke:specialists` inside `max-mode-widget`. The browser tests
   use a simulated adapter. The paired qualification script below also checks
   actual signed synthetic messages generated by the matching partner tests.
   Neither test is a substitute for live owner consent, grant issuance,
   model delegation, an MCP job, terminal receipts and manager delivery.

## Application exchange

The Brain signs POST to the sibling `/authorize` of the reviewed `/events`
address. Version 2 is mandatory. The receiver checks the signed recipient,
binding, subject, owner, specialist, approval, snapshot, expiry and current
consent. The request and response schemas have no capability fields:

```json
{"version":2,"bindingId":"reviews","specialistId":"repository-review","applicationSubject":"app:review","reviewGrantRef":"grant","snapshotRef":"snapshot"}
```

```json
{"authorized":true,"reviewGrantRef":"grant","snapshotRef":"snapshot","specialistId":"repository-review","evidenceScope":["evidence-1"],"expiresAt":1800000000000}
```

Expiry is illustrative (epoch milliseconds). Never substitute a later grant
for a previous assignment. Preserve the exact ordered evidence scope. Keep
MCP command and callback envelopes at version 1. Confirmed remote effects
are reconciled by receipt, not blindly retried. A deployed release also needs
a real receiver, its signing keys and its private network route.

## ProdUS transition

- Build the reviewed Framework and Runtime together. Require the manifest
  features `external-specialists-v2`, `external-worker-runs-v1` and
  `conversation-delegation-v1`. Check exact hash, specialist IDs, teamBound,
  workerBound, assignmentBound and checkpointStore=BRAIN_CHAT_DATABASE.
  A direct-only offline registration is insufficient.
- Re-author the specialist from reviewed settings and verify both entry points
  privately. Freeze unrelated managed tasks and preserve separate task grants.
  Disable new starts on both sides; drain the previous pair and reconcile
  unconfirmed jobs and deliveries before changing versions. For 010.88, each
  distinct configured service subject must call the release drain endpoint
  with its own worker:drain authority. A partial drain stops only that subject's
  new admissions. Require draining=true AND pending=0 across the release.
- Activate only the coordinated pair with fresh grants. Never resume old
  authorizations as new jobs. Roll back both images, settings and receiver
  together after a safe drain. Do not rewrite historical receipts.

## Offline qualification

From TheBaseRepo, with the matching local ProdUS checkout, cached dependencies,
Java 21, Maven and xmllint:

```sh
PRODUS_ASSESS=true bash infra/qualification/produs-journey/qualify.sh "$PRODUS"
bash infra/qualification/produs-journey/preflight/check.sh test
node --test infra/qualification/external-worker/registered-review.test.mjs
```

For the connected SOURCE report and history checks, use the
[independent Studio approval trace](../produs-journey/NATIVE-CODEX.md).
The selection digest stays in ProdUS; it is not an authorization field on the
Runtime request or response.

The first command exchanges the published workflow and five task requests/results.
It also passes actual authorization JSON between the Runtime codec and the ProdUS
receiver for both modes and checks that a changed selection is denied on resume.
The approval repository is simulated. This does not establish live permissions,
TLS connectivity, model quality, or production readiness. See the
[binding preflight](../produs-journey/preflight/README.md) for release inputs.
