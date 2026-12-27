# Adaptive specialist review: contract and rollout

The fixture checks below are offline. They do not activate the opt-in profile.
Framework 0.8.83 and Platform 1.1.22 support the same versioned decision
profile on direct runs and on an external specialist assignment. The v2
authorization exchange is unchanged. Use a new binding revision for the
adaptive tool catalogue; never reinterpret work already admitted.

Run `node infra/qualification/external-worker/adaptive/verify.mjs` from
the repository root (Node 20, JDK 21, Unix). Supply the Runtime test
classpath through CR01_CLASSPATH, or use the current checkout's existing
WorkerJsonTest Surefire report and xmllint. No downloads or service starts.

## Execution guidance and discovery (Framework 0.8.85, Platform 1.1.25)

In Console, open the Brain's **Conversation team** in Advanced, select an
external specialist, and edit **Execution guidance (optional)**. Save the
workflow draft, review it, publish and apply. This is a Brain administrator
change. To remove the guidance clear the field. In the authored configuration
it is a sibling of `instructions`, not a property of the connection:

```json
{
  "managerGuidance": "Ask for a follow-up only when one specific missing fact could change the recommendation. Otherwise finish and state any remaining uncertainty."
}
```

The field (`workflowAssistance.profiles[].managerGuidance`, up to 4000
characters) is part of the published workflow hash. The Console label
changed, not the stored field. Do not republish a draft merely to rename
the field. Guidance grants no permission and is not added to MCP parameters,
grants or observation text. Configured guidance still requires
`external-specialist-manager-guidance-v1`.

For either entry point, verify the running artifact advertises
`external-specialist-shared-execution-v1`. The active external specialist
uses its own published instructions and guidance to choose from the
current offer. A direct call returns its specialist report to the application.
In chat the manager delegates, then reviews the verified evidence and answers
the user. It does not choose intermediate commands. Other specialists do not
receive the active specialist's decision context.

For a live follow-up, match the accepted command and its observation on the
same job and thread. The internal `workerFollowUp` view separates
`EXECUTED` (new results and revisions counted independently) from
`UNCONFIRMED`, `NOT_REQUESTED` and `NOT_RUN`. Only a correlated observation
can prove a follow-up ran, even when it returned no new findings. Check the
signed review outcome independently of the conversation's completion status.

The separate opt-in `adaptive.v2` profile requires `external-worker-adaptive-v2`,
a reviewed worker binding and a matching receiver and worker. Do not change
in-flight approvals. Pin the exact bytes of [decision.v2.schema.json](decision.v2.schema.json)
and the unchanged [outcome.v1.schema.json](outcome.v1.schema.json). Existing
`adaptive.v1` retains revision-only follow-ups, a maximum of two results per
observation and its own decision digest. Authorization and receipt fields do
not change.

- An overview offers ADVANCE only. After an approved topic, a single optional
  FOLLOW_UP may target one or two current result references in order. Only
  when offered with remaining capacity, explicit `resultRefs: []` asks for
  new evidence on this same topic. Omitting this field is not discovery.
- The reply must increment each target exactly once in request order, then
  may append unseen revision-1 IDs without contrary references. The direct
  specialist or chat manager must assess every latest finding, up to 12
  distinct IDs across the review.
  Keep the evidence scope, receipt correlation, deadline and cost checks;
  FINISH does not carry findings. No extra worker session or implicit retry.
- Signed events must fit the binding's UTF-8 byte limit (8192 to 32768) and
  the 4096-character observation text limit. Do not split a single command
  into multiple observations to evade a bound.
- For offline paired verification set `PRODUS_ADAPTIVE_FIXTURES` to the
  synthetic fixture directory containing `{direct,chat}-{finish,follow,discover,expand}.json`
  and run `AdaptiveReviewPairTest` against the matching Framework build.
  The first two suffixes exercise v1 and the last two exercise v2. Include
  `chat-private-discover.json` for the private-chat simulation. These
  fixtures are not credentials or evidence of live activation.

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

The Platform and independent ProdUS consumer matched all 65 signatures,
19 cases and 132 classifications per route, including the final LF of
the corpus. Both independently verified the schema bytes below. The signed
authority and receipt links are outside the two payload schemas. They are
not model input. A valid payload alone does not authorize an operation.

| decisionProfile field | Pinned value |
| --- | --- |
| id | adaptive.v1 |
| decisionDigest | sha256:2b16dbcd8d51fef21b2b7eaeb84a9bd4489dde819bc42da7a0d8d10edb9ff1f5 |
| outcomeDigest | sha256:92627cf45f2b1de6169c65ffec5712cc08572ba44f1b90b126b6cd2237517198 |

The files are [decision](decision.v1.schema.json) and [outcome](outcome.v1.schema.json).
The joint offline comparison is complete. A real approved binding must pin
both digests on both sides before activation. Do not enable adaptive behavior with the existing 300s
parent and three 148s worker windows. No integration approval follows
from passing these fixtures.

## Paired implementation check

The second test uses the ProdUS receiver and worker adapter in the backend
integration suite, not the reference corpus. Use an empty, private test
directory. In the ProdUS checkout, run:

```sh
export PRODUS_ADAPTIVE_FIXTURES="$(mktemp -d)"
mvn -f backend/pom.xml -Dtest=ReviewIntegrationTest#adaptiveReviewUsesOneGrantAndDurableSignedReceipt test
```

Keep the same exported path when running Runtime's `AdaptiveReviewPairTest`
against the matching candidate Framework. The writer uses CREATE_NEW; do not
reuse a populated directory. Require all four consumers to execute. Without
the environment variable this test is intentionally skipped. Don't commit
the generated files. They contain simulated identifiers, not real credentials.

Direct and chat each exercise FINISH and FOLLOW_UP. Runtime consumes the
original event bytes, including delivery before the command receipt and
duplicate delivery. It checks event identity, the selected result revision
and the reconstructed manager outcome against the receiver's expected JSON.
This is a simulated provider and transport, not a live model or MCP run.
Receiver tests also cover rejected late decisions and oversized observations.

## Durable completion checks

Run these with the same private fixture directory as above:

```sh
mvn -B -ntp -f ai-infrastructure-module/pom.xml -pl ai-fabric-runtime -am \
  -Dtest=WorkerJourneyTest,ReviewCheckpointStoreTest,AdaptiveReviewPairTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

- A direct FINISH has only the offered option and evidence references. If
  the planner adds an instruction, repair the choice only before any command
  intent exists. Never infer a failed dispatch from a missing acknowledgement.
- In Framework 0.8.83 the final selection is part of the planner's view of
  the last step. For direct and team goals the Runtime stores the selection
  as a separate non-write entry in the same encrypted checkpoint transaction.
  It does not edit the original action or assignment receipt. Verify both
  reopening the completed checkpoint and rejecting a changed action receipt.
- Signed delivery reads the committed selection and checks each latest
  candidate revision. Durable JSON uses arbitrary-precision integers. Only
  exact, positive revisions in range can be restored; never truncate or
  coerce strings to obtain a match.
- Distinguish worker completion, final manager disposition and delivery.
  A saved finding or a FINISH receipt alone does not pass either route.
  A signed negative settlement closes the attempt, not the qualification.
  After a failure, preserve the findings, receipts and cumulative usage.
  Require a new owner approval for another attempt.

## Before opening starts

- Keep the existing fixed binding until both immutable images, schema pins,
  assignment, privileges and rollback have been checked. The current work is
  shadow only. No automatic assignment or manager promotion.
- Match the receiver and worker event limit to the published maxEventBytes.
  Require a full worst-case quote and reserve mandatory decisions, one
  terminal event and reconciliation. The short turn duration in the tests
  is not a measured operating limit. For one skill plus a follow-up, three
  148s windows, two 30s decisions and 15s reconciliation require **more than
  519s**. Do not silently reduce the provider limit to fit a 300s parent.
- Use a matched SOURCE binding. Keep the existing fixed EVIDENCE worker
  separate. Validate least-privilege access to the additive receiver tables
  and worker decision history before deployment.
- Reconcile committed chat receipts using only local authenticated metadata.
  A missing acknowledgement, uncertain start or absent child is not a
  successful review. Do not impersonate the owner, replay the send or treat
  a browser transcript as proof. Separately qualify status-only recovery
  for lost initial and terminal acknowledgements, restarts and revocation.
- Require independent owner approval for the actual selection, funding and
  release window. Verify direct and chat through the installed application,
  preserving prior records and the fixed fallback. Do not infer promotion
  eligibility from these offline tests.

## Operations and recovery

1. Check release, workspace, owner, approvals, origin, signed actions,
   prior usage and idle state. Freeze new starts before the signed drain.
   Keep the prior release artifacts, app, worker and database recovery point.
2. Discover the four tools on the gated receiver. Review the schema change
   to steer without broadening its permitted identity or access. Preserve
   unrelated tasks. Pin both schema digests, the increased binding revision
   and the actual assignment. Only a compatible Runtime can opt into a
   conversation limit above 300 seconds. For this profile set both the
   goal and conversation limits to 600 seconds. Shorter authorization and
   parent deadlines still win. Approval expiry is not execution time.
3. Match the actual release on both sides. Check that starts without a
   current owner selection, correct version and adequate reservation fail.
   Run the direct route and specialist chat separately with distinct owner
   approvals. Record the worker receipts, manager disposition and saved
   findings for each. Reopening must not cause a second job.
4. Runtime reconstructs delivery from committed state, then freezes the
   envelope before sending. The receiver checks the original grant, scope,
   latest candidate revisions and exact observation digests. A lost ACK
   retries the same bytes; a changed body cannot replace a receipt. The
   direct report remains independent of this shadow projection.
5. If chat loses the initial response, the receiver may bind the parent
   from the signed outcome only for the same started job, owner, grant,
   original conversation and pending send key. Reopening the authenticated
   conversation can recover the terminal pointer, not a fabricated answer.
   Receiver settlement does not depend on that reopen. Never reuse the send
   key to create work, extend consent, or equate a timeout with cancellation.
6. On a mismatch hold starts and inspect unsettled work and pending
   receipts. Keep the compatible delivery consumer until idle. Roll back
   with a new verified release of the retained configuration and matching
   app and worker pins. Preserve additive tables, counters and receipts.
   Do not restart a drained writer or replay paid work.

## Demo qualification, 2026-12-27 UTC

Runtime source `afc1a1e35` with Framework 0.8.83 and the matching ProdUS
receiver and SOURCE worker passed a one-topic, read-only review on both
paths. The same published Brain configuration had a 600-second limit.
The two runs used distinct owner approvals and separate worker sessions.
Chat approval alone did not start work. Each session advanced from the
overview to the selected topic and finished without a follow-up.

| Route | Runtime elapsed | Manager calls | Commands / events | Reviewed findings |
| --- | ---: | ---: | ---: | ---: |
| Direct | 94 s | 8 | 3 / 3 | 2 |
| Specialist chat | 107 s | 4 | 3 / 3 | 2 |

Elapsed time is creation to terminal commit, not browser latency. Calls
exclude the separate repository worker. These are individual observations,
not a performance comparison. Both checkpoints contained the manager
decision, and both signed outcomes were acknowledged with matching source
event digests and latest revisions. Reopening the product preserved both
successful reviews and kept the earlier expired and partial attempts separate.

This verifies shadow delivery, not promotion or automatic assignment.
The optional follow-up was exercised by the paired fixtures, not selected
by either live run. No public starts were enabled by the qualification.
