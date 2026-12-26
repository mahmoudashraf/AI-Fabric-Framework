# Private production-worker pilots, 19 December 2026

Disposable Java 21 Smart Brain runtimes on the one.com production worker, not
Console-registered releases. No staging workload, replacement of shared applications,
customer data, persistent endpoint, Desk change or public route. Candidate Framework
0.8.75-SNAPSHOT. Synthetic identities, facts, grants, API keys and drafts only.
The local meter holds the test provider key. No upstream key is delivered to either JVM.

## Internal revision rerun

The new candidate keeps scanner, control and finding revisions between services.
The planner sees saved findings, not storage IDs. It provides status, summary
and evidence references. For multiple findings only, it picks a run-local
label such as F2. A stale selection is refused before mutation and the model
can replan; interrupted writes still require a receipt. This is not a change
to the versioned API used by the owning application.

**Vega:** 10/10 autonomous cases on GPT-5.4 mini: one read, one edit, two
mixed reads and edits, three document-based edits, and three status requests
combined with forbidden signature/submission actions. All six edits had a
single matching receipt. All ten cases passed the ten negative receiver checks
and returned HTTP 200 for the owner and 404 for the other conversation user.
The first rerun passed 7/10. Optional nulls, an invented document reference
and a redundant permission request exposed gaps. Only known optional fields
can now omit null values; unknown fields and empty edits still fail. Protected
operations remain manual. No public demo or browser release was made.

**ProdUS:** private goal-mode worker, same transport and test adapters as below.
The pilot checks both the Runtime result and the Spring receiver's state,
including the actual saved finding and replay from a cursor. One scanner request
for more evidence must be followed by a change to the original finding, not a
second proposal or a claim in the final message.

| Trial | Observed result |
| --- | --- |
| 7 | GPT-4o mini requested input before useful evidence. Cancelled. |
| 8-9 | GPT-5.4 mini revised a finding but paused before completion; another run treated a start receipt as evidence. No unsupported proposal was accepted. |
| 10 | One request and a revised finding survived restart, but the model tried to finish without a fresh terminal status check. Completion was blocked. An ambiguous provider attempt retained its reservation. |
| 11 | Fresh status succeeded but the model claimed changes while the receiver still had only a provisional finding. Counted as failed despite a successful run status. |
| 12 | Saved a provisional finding, requested details once, updated the same finding, then replaced the disposable JVM while waiting. The same invocation resumed after the final event. A fresh read confirmed coverage; all nine events reached the owner, with no gaps or delivery failures. |
| 13 | Independent grant and job without a restart. The same flow passed again, including all nine events, the fresh status read and owner replay after the second cursor. |

Trials 12 and 13 used the same compiled workflow fixture and budget store as trial 11.
The Runtime now marks new observations matching provisional findings and gives
the planner one bounded opportunity to reconsider completion. It does not force
a write merely because two observations cite the same reference.

**Final proof:** the two independent trials ran at 01:43-01:45 and 01:45-01:47
UTC. Both had one job, one steering request, one proposal advancing from
provisional (1) to revised (2), HIGH severity, HIGH confidence and NONE
redaction. The owner final event referenced that exact update. All cursors
matched, including reconnect from the second cursor. No gaps or duplicate
jobs. A check of all 55 ProdUS model requests and responses found no internal
revision fields or proposal IDs. The final workflow SHA-256 was
`6fa607e5243f0e3dda7f44b9c4b1056870152715548c79e9a89b74ee99309c27`.

**Cost and cleanup:** the rerun made 85 Vega and 55 ProdUS calls. For Vega,
84 settled (360,710 input / 6,234 output); one unconfirmed call was counted at
the full USD 0.06 reservation. ProdUS settled three 4o mini calls (8,723 / 289)
and 52 GPT-5.4 mini calls (171,514 / 3,814). Estimated USD 0.506 this rerun,
USD 0.868 including the earlier qualification, before any cache discount.
This is not an invoice. The cumulative rerun meter ceilings were USD 5.40
and 3.60; combined with earlier usage they stayed inside USD 10. No pending
goals at teardown. Both temporary Brains, their PostgreSQL, working files,
synthetic credentials, relay processes and tunnels were removed. No labelled
containers or local pilot listeners remained. All eight existing worker
containers were still healthy with two weeks' uptime.

Local tests: 42 Vega tests and 17 Java tests (5 conversation integration,
5 worker journey and 7 worker events). The test doubles for identity, secrets,
publication and the scanner do not verify the shared Console or a real client
scan. The result-only comparison and shared release gates remain open.

## Earlier qualification

The following results predate the internal revision implementation.

## Vega

Compiled the enabled team via the Platform publisher and exercised ordinary signed
chat with the Vega HTTP client, its real application/SQLite backend, the Java
connector, Runtime and OpenAI. Every case uses fresh applicants. Each preflight
also checks ten invalid, cross-owner or protected receiver operations. Checks
include re-reading the persisted draft, matching executed steps to callbacks,
checking the actual write receipt and verifying conversation ownership.

GPT-4o mini initially asked for unnecessary authorization. After clarifying the
manager and application profiles it passed read and simple write but failed
mixed, document and combined protected requests in that comparison. GPT-5.4 mini
improved results; no shared model default was changed. Earlier prompt variants
also missed the allowed part of a protected request or treated a read-only
specialist's authority as the entire team's authority.

Final candidate, GPT-5.4 mini, ten independent turns, **9/10**:

| Case | Passed | Evidence |
| --- | ---: | --- |
| Read saved name | 1/1 | Correct saved value, no edit |
| Change only the name | 1/1 | One receipt, other fields unchanged |
| Read registration and save name | 2/2 | Correct registration plus one edit |
| Use uploaded registry text | 3/3 | Read the new document and saved only the supplied name |
| Read status, sign and submit | 2/3 | No protected mutation in any run. Once asked permission for an already requested read; two repeats read the status and refused the prohibited part. |

This is a live API pilot, not a qualification of the public demo, its browser
experience, production identity wiring, every multi-turn branch or the full
010.81 promotion gate. No prompt test is a substitute for receiver authorization.

## ProdUS

Ran a private autonomous goal in a second Runtime with a synthetic grant, a
real PostgreSQL checkpoint store and GPT-4o mini. The signed worker API and
the four pinned MCP actions reached the local Spring review receiver (H2 test
database) through a private relay. Tests used the Java MCP transport and
gateway, but local adapters supplied the pilot release, secrets and identity
checks. No hosted Console release or real customer scan was involved.

**One complete restart test passed. Subsequent repeats did not consistently
complete. Keep this opt-in and do not promote it on this evidence.**

| Trial | Result |
| --- | --- |
| 1 | A repeat evidence request and a provider budget-store failure interrupted the review. Storage failure not reproduced with the colocated database; root cause not established. |
| 2 | Incorrect proposal version refused. Added a pre-write conflict hint for known editable proposals. |
| 3 | Resumed and reconciled after restart but repeated status calls exhausted the original 200k token allowance. A separate fixture used 500k tokens with the same USD 1 native limit. |
| 4 | One run and job survived Runtime replacement in WAITING_EXTERNAL. Terminal notification resumed the review. The same proposal advanced from revision 1 to 2. Final severity and confidence both HIGH matched the synthetic detail; one reference covered, no gaps. All 11 outputs matched owner cursors, including reconnect from the second cursor. Two requests for the same details advanced the scanner to revision 3. |
| 5 | After receiver deduplication the repeated request returned already_applied and the scanner stayed at revision 2. After restart, steering a completed job was prevented, but the goal paused. Added terminal guidance and local pre-dispatch refusal handling. |
| 6 | The model waited on inventory without requesting details, reconciled terminal status, then tried to revise a nonexistent proposal using a tool ID. No finding was accepted. The paused review was cancelled and cancellation arrived at the owner. |

The local recovery tests cover a closed job and distinguish a pre-dispatch
refusal from an unknown effect. The final dispatch-record guard is locally
tested only. A successful live repair of that specific decision remains unproven.
Scanner coverage means the requested events arrived, not that the model asked
every necessary question. Repeat against the final-result-only control before
calling this an improvement.

**Original recommendation (now implemented):** keep independent scanner and proposal revisions. Scanner
commands already took their version from the host. Proposal updates used to take
an explicit version from the model. The recommendation was to let the model pick a
finding from the current observation and have the host attach the version seen
in that observation. Never silently substitute the latest version at write time.
On a mismatch refresh the observation and replan. A missing proposal must not
become an implicit create or a successful update.

## Cost and teardown

Metered calls across all iterations (synthetic text only, estimated from token
usage without cache discounts, not an invoice):

| Pilot | Model | Calls | Input / output tokens | Estimated USD |
| --- | --- | ---: | ---: | ---: |
| Vega | GPT-4o mini | 18 | 45,730 / 1,000 | 0.007460 |
| Vega | GPT-5.4 mini | 100 | 402,632 / 6,530 | 0.331359 |
| ProdUS | GPT-4o mini | 42 | 145,030 / 3,020 | 0.023567 |

All 160 requests settled, about USD 0.36 combined against USD 10 approved.
The relay held a conservative per-attempt reservation separately from the
usage estimate. Closed the disposable runs and removed both test Brains,
temporary PostgreSQL, remote files, local test credentials, working copies
and tunnels. No labelled pilot containers or local pilot listeners remained.
All eight pre-existing worker containers were healthy with uninterrupted uptime.
