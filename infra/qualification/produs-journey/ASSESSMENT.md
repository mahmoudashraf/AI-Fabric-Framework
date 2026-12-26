# ProdUS business assessment: Brain and app handoff

**Five tasks applied and verified on the existing Brain.** ProdUS owns the screens, evidence selection, attempts,
application validation and saving. LoomAI supplies a fifth context-only task
on the same Brain. No framework patch, worker call, new skill, live grant,
provider traffic, deployment or spending change is required for the offline exchange.

## Applied release (23 December 2026)

The [registered Brain](https://console.loomai.pro/smart-brains/dep-example/tasks/journey-assess)
on the production worker serves the demos app. These are readbacks, not
installation defaults. Check the current deployment before any change.

| Binding | Applied configuration version | Release | Task configuration hash |
| --- | --- | --- | --- |
| Five tasks | `ver-example` | `rel-example` | `sha256:98eaa2a69f7263d353f7a5af2457eb046414f5c42e068c3f60f96d8025373b32` |
| Previous four tasks | `ver-example` | `rel-example` | `sha256:6a3f0a7b8e79eb3dfe5a40f110d8d045a43abcdd16ba340c099a790f757fe6ef` |

The release reached `APPLIED_VERIFIED` / `PASSED`. Runtime and connector
health, workflow assistance, managed tasks and task-client identity passed.
Platform returned the expected task list and exact assessment input/output
schemas. Post-apply placement matched the registered version and target.
The other services retained their container identities.

**Owner checks are separate.** ProdUS paused new starts and confirmed no
outstanding work before the switch. The matching Platform client is active.
An independent readback from the running demos receiver confirmed that
`produs.journey.release` matches the **configuration version** (not the release
ID), `produs.journey.task-hash` matches the full applied hash, and assessment
is enabled. Both review workers stayed online. This does not prove that
owners can select evidence, receive a useful draft and save it.

At handoff, six starts remained through 24 December 2026, 17:16 UTC:
five journey calls (three topics, next and plan) and one source review
(overview, performance and reliability). Prior usage was preserved.
Documentary controls are a separate manual check, not a fourth worker turn
or a security effectiveness test. No automatic replay or allowance renewal.

**Recovery:** pause new starts and reconcile active work. Disable assessment,
restore the previous Platform task binding from the private operator backup
and reapply the previous verified version on the same target and artifact
(`dsa-example`) through the normal release flow. Do not reactivate a drained
writer. Verify the replacement release, previous hash, identity and placement.
Match the receiver to the verified pair before reopening. Never reset the
ledger, replay a call or replace stored owner work.

### Preflight and change review

Console validation on revision 20 returned zero errors and the same pre-existing
no-entity-types warning as before. An independent read confirmed that removing
only the new task from the returned JSON reproduced the entire prior authored
behavior. The six engineering bindings and all four existing tasks were retained.

The receiver checks both version and hash for **every** task. The offline
bundle is not a copy of production: e.g., it limits `why` to 1,200 characters
and narrows three action enums; the active schemas do not. Never replace
the registered behavior with the fixture.

- Compared the revision 20 draft to the active manifest. Despite Console's
  action and prompt difference indicators, the authored actions were identical,
  the four differing prompts matched their published pre-expansion sources,
  and the extra routing sections were empty. Manager, six source bindings and
  original task definitions were unchanged after excluding compiled fields.
- The native task compiler reproduced the live four-task hash above. Adding
  only the registered assessment produced 38,583 bytes, preserving every old
  compiled task and resource. The published manifest and applied runtime
  matched the predicted five-task hash.
- The previous owner and Brain test windows had expired. Check validity,
  owner limits, dedicated task starts, general starts and worker reservations
  before real calls. Count overview plus one turn per selected review area.
  A healthy worker is not proof of an available allowance. Do not reuse
  an old approval or change any limit as part of preflight.

### Who uses each capability

Confirmed with the ProdUS implementer. UI locations describe the new owner
flow, not proof of a deployed UI. Historical records include test owners.

| Owner entry | Capability | Evidence and release requirement |
| --- | --- | --- |
| Journey overview > Ask LoomAI > Choose the next step | `journey-next` | Previous drafts exist. Verify only currently offered choices, with no retired test steps. |
| Review planning > accepted findings, or Ask LoomAI > Plan work | `journey-plan` | Verify a new plan citing selected findings, reload and explicit owner acceptance; no automatic fixes. |
| Customers / Competitors / Costs > select evidence | `journey-assess` for `demand` / `alternative` / `costs` | Each topic needs a real model response and owner readback through the matched receiver. |
| Technical reviews > source review > select areas | Manager plus Performance, Reliability, Maintainability, DevOps, Architecture, Controls | Recorded worker responses in all six areas. Verify the selected methods, completion and saved recommendation separately. Controls describe documented safeguards only, not security effectiveness. |
| Earlier journey history | `journey-experiment`, `journey-interpret` | Prior drafts exist. Intentionally retired from new founder choices. Preserve records and compatibility; test historical readback, not new entry points. |

The offline market-fit and remediation methods are **not** live task bindings.
Do not infer adoption from the skill catalogue or activate a method without
a current consumer, comparative evidence and approval.

### Coordinated rollout checklist

1. ProdUS prepares its matching receiver, routes and owner UI with assessment
   disabled. LoomAI reviews the actual draft delta, preserves unrelated edits,
   checks available task funding and saves the previous binding and release
   for recovery. Do not publish unreviewed action or prompt changes.
2. Gate new starts, reconcile in-flight work, and apply the reviewed version
   with the matching task-only client, code list and compiled hash. Update the
   ProdUS receiver's version and hash together. Keep review permissions separate.
   Verify applied version, task identity, worker methods and readiness before
   enabling assessment for the test owner. Restore the matched pair on failure;
   never reset usage, replay a command or overwrite owner history.
3. Use the deployed app and Brain, a signed-in test owner and fictional facts.
   Check the table above, citation support and topic equality, one real evidence
   gap, empty selection, another owner's denial, stale input, opt-out and manual
   recovery. Confirm no unexpected action or restart. Recheck desktop and mobile.
4. Record release, version, digest, dated outcomes and sanitized failure counts
   in this handoff. A validated draft, fixture response or worker receipt
   alone does not close this gate.

## Live regression: GBP forecasts and capacity

23 December 2026, `ver-example`, demos owner flow. ProdUS reported
three valid draft envelopes. Demand and alternative cited the selected
evidence. **Costs failed grounding**: the draft treated pence as pounds and
claimed the baseline exceeded available time. The owner dismissed it;
no work was created. No repeat cost call was authorized in this window.
Do not treat a valid schema, a citation or the dismissal as a quality pass.

Use this synthetic monthly forecast as a regression case. The app stores
money as integer pence. Twenty customers at 4,900 pence (GBP 49.00)
per customer per month yield 98,000 pence (GBP 980.00) monthly revenue.

| Monthly measure | Baseline | Stress / busy month |
| --- | --- | --- |
| Cost | 26,000 pence (GBP 260.00) | 38,000 pence (GBP 380.00) |
| Result after valuing unpaid labour | GBP 150.00 surplus | GBP 420.00 loss |
| Time required | 1,140 min incl. overhead | 2,040 min |
| Time available | 1,440 min | 1,440 min |
| Available minus required | 300 min (5 h) spare | 600 min (10 h) short |

Keep the expected outcomes above separate from any grading prompt. For
selected records only, ProdUS should format currency, sign, period and
per-customer units explicitly, and compute the capacity comparison before
serialization. Keep each derived comparison traceable to its selected
inputs. Never supplement missing factors from unselected owner records.
Display the authoritative forecast independently of assistant prose.

The published assessment also says "use integer counts and cents for money".
That wording is ambiguous for GBP, not a proven cause of either error.
For the next coordinated release, review all money-bearing journey tasks.
Proposed guidance, **not applied**: preserve the supplied currency, units,
sign, time window and scenario. Use the supplied comparisons. Distinguish
cash from the result after valuing unpaid work. If units or periods are
missing or incompatible, identify the gap instead of inferring a conversion.

Retest the serialized facts offline first. In a separately approved live
check, fail any answer that scales the amounts by 100, flips the sign,
mixes scenarios, describes the forecast as actual sales, or claims the
baseline exceeds capacity. Verify a 1,440-minute requirement against 1,440
available is an exact fit, not spare or short. A draft need not repeat all
numbers; check every claim it does make against its own cited facts.
Keep the result open until a corrected live response is reviewed.

## Reproduce the exchange

From TheBaseRepo with Java 21 and the [offline dependencies](README.md#run-offline):

```sh
PRODUS_ASSESS=true bash infra/qualification/produs-journey/qualify.sh /path/to/ProdUS-worktree
```

Use the ProdUS checkout with the assessment-aware JourneyWireContractTest and
the [engineering catalogue](engineering-methods.json). Omit the flag to run
the original four-task exchange. The local Maven reactor builds the connector
engine. The runner deletes its temporary exchange when it exits, including
synthetic authentication headers. Do not save those headers in fixtures.

- [Task definition](journey-assess.task.v1.json): one inline task, appended in memory
  to the [existing four](managed-tasks.v1.json). No action or retrieval authority.
  The worker and its methods are unchanged. Older release preflight remains
  restricted to its original four-task rollout.
- [Request input and draft output](journey-assess.v1.json): in the generated
  `reviewed.json`, read `fixture.inputs["journey-assess"]` and
  `fixture.outputs["journey-assess"]`. The original tasks retain `fixture.input`.
  Both wire files are keyed by task code.
- [Offline pins](journey-assess.pins.v1.json): SHA-256 over compact UTF-8 compiled
  JSON with recursively sorted object keys, array order preserved, no trailing
  newline. Schema pins cover the individual compiled task schemas. Bundle
  pins cover the entire compiled catalogue, not the task definition file.
  Plain means no skill overlays; reviewed uses the pinned catalogue. The
  fixture version is synthetic, **not** a live release ID. A real rollout
  must use its own applied version, matching client permissions, budget and
  bundle hash. Do not accept both hashes on a single binding.

## One confirmed attempt

ProdUS resolves the signed-in owner's current decision, topic and 1-24
distinct selected fact references. Empty selection stays manual. Show which
records will be sent and obtain confirmation before reserving an attempt.
Each fact contains only its local ref, kind and text including date/source
where supplied. No private repository, raw file, unrelated history or web
search. Factual text is data, not authority to call tools.

Use the existing server-only task client, never the repository review identity:
`POST /api/tasks/v1/tasks/journey-assess/execute`, scope
`task:journey-assess:execute`, quoted `If-Match` for the applied configuration
version, body `{ "input": <sample.input>, "correlationId": "<command UUID>" }`.
The owner command and evidence IDs are resolved in ProdUS, not by the model.
The input is closed `journey.v1` plus `topic`: `demand`, `alternative` or `costs`.
The only available choices are `request-evidence` and `hold`. ProdUS checks
24,000 serialized input characters including topic and a body below 65,536
UTF-8 bytes. Task deadline 45 seconds, output budget 1,024 tokens.

ProdUS shows pending state against the original command. This endpoint is
synchronous; no streaming, progress percentages, durable review job or
automatic replay. A correlation ID alone does not deduplicate a provider call.
Reconcile via the ProdUS attempt before offering another confirmed request.

## Responses and recovery

Accept only the matching run, task, applied version, task configuration hash
and output version `"1"`, with no failure, action proposal, review or action
executions, `sideEffectsExecuted=false` and `sideEffectsStatus="NONE"`.

| Runtime result | Owner experience |
| --- | --- |
| HTTP 200, `SUCCEEDED`, valid output | Show a draft only. Echo the requested topic. Explain the evidence and material gaps. For `request-evidence`, ask one focused question in `suggestedOutcome`; for `hold`, state what to defer or maintain. No work is executed. |
| HTTP 200, `INPUT_REQUIRED` | No output or draft. Display just `inputRequirement.message` (up to 2,000 characters) under the original command's topic. Example: "Which period does this cost cover?" Never invent a response or resubmit automatically. |
| Invalid or unexpected envelope, non-200, timeout or lost reply | ProdUS records unconfirmed. Examples: invalid input (400), invalid output (502), deadline (504). No replacement result. Preserve existing work; reconcile before another attempt. |
| Ownership, consent, version or goal changed | Hide inaccessible data; discard stale results. Re-open current evidence before another confirmation. |

A draft needs 1-24 **distinct selected** citations (30 characters each),
`why` up to 1,200 characters, up to 24 unknowns of 400 characters and
`suggestedOutcome` up to 1,600. JSON Schema limits shape and vocabulary.
ProdUS must also check matching topic, current refs and permissions; schema
alone cannot check cross-message equality or whether a citation proves a claim.

## Offline verification

The joint local run passed publication, ProdUS request creation, Runtime MVC
execution, ProdUS parsing and Platform readiness with all five tasks. The
four-task configuration also passed local compilation, Runtime and readback.
Responses are synthetic. This proves compatibility, not live model quality.
Before adoption, assess demand using interest versus paid commitments,
alternatives using actual workarounds versus unsupported competitor claims,
and costs using recurring versus one-off amounts with missing assumptions.
Review each citation for real support and require visible uncertainty.
To roll back the rehearsal, omit the flag and regenerate the four-task
exchange; never use its synthetic hash to change a live deployment.
