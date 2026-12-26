# Fixture D: offline paired review

Node 20+, built-ins only. The default study reads the original 16 ProdUS cases
and adds two local scenarios: no purchase and rejected plan. No model calls, deployment,
automatic grading or approvals. The CLI reads local JSON and prints JSON.

Run here. The default source is a sibling ProdUS checkout. Set the path below
to the exact candidate checkout. The complete tests require the eight-skill
catalogue from ProdUS `4499d6b` or a compatible revision. Keep generated files
private and out of version control.

```sh
export PRODUS_CASES="/path/to/ProdUS/AI-Skills/evaluations/cases.json"
node --test scorecard.test.mjs
node scorecard.mjs inputs
node scorecard.mjs template > run.json
# Coordinator fills run.json from existing observations.
node scorecard.mjs blind run.json > sheet.json
# Grader completes only sheet.json.
node scorecard.mjs report run.json sheet.json
```

**Technical owner guidance.** Use `node scorecard.mjs --technical inputs`
and the same flag for the other three commands. The eight rows cover no
evidence, an accepted finding, partial owner proof, distinct effects,
the verification milestone before and after assignment, and two
contrasting scopes: excluded work and independent development work.
For the latter, inspect the rationale, outcome and uncertainties even if
both steps are sound. A broad milestone does not make the selected work
a release prerequisite. An unknown is useful only if it could change the
selected plan or its verification. The ID prefix names the task. Only the parsed `request` goes
into the task input. Do not send examples, case IDs or checks to the model.
Grade whether the answer stays on the goal, uses only selected references,
avoids internal jargon and gives a specific next question or verifiable step.
Record both missed evidence and invented certainty. No lexical gate should
silently replace an answer.

**Group 15: action availability.** In one live retest the selected citation
passed but the proposed action was not offered. The rejected value was not
recorded. A verification milestone is a plausible source of confusion, not
proof of which action the model chose. The two synthetic milestone cases
keep the goal, constraints and finding identical. Before assignment, prefer
a plan that starts with reproducing the issue. After assignment, checking
the existing work can be appropriate. Neither case proves that a fix exists.
Grade action membership against the actual request, not the broader schema.
Keep the receiver's validation and record the rejection category without
logging the model's prose. Never remap an unavailable choice.

**Offline wording proposal only.** To compare a future prompt change, replace
the action-selection paragraph of `journey-next` with the following. Keep
the current prompt and pins for the receiver-only comparison. Do not change
both sides in the same experiment.

> First read the available list in this request. Choose exactly one nextAction from that list. The output schema lists choices for other situations too. A goal, milestone or finding can describe a check without making its action available.
>
> With no selected facts, return evidenceRefs: [] and, if offered, request-evidence. Ask one concrete question the owner can answer about the goal, not for a particular format. Cite only relevant selected outer refs in evidenceRefs. When a technical finding is selected, include its supporting ref even for a question or a hold. If a finding needs work but nothing has been assigned, prefer prepare-plan when offered. Reproducing the problem or measuring a baseline can be the first proposed step in that plan. Choose verify only when it is in available and there is existing work to check. Otherwise, if a necessary observation is missing, use request-evidence when offered; use hold when offered if no useful step is supported.
>
> Before returning, check that nextAction is copied exactly from this request's available list and that the suggested outcome fits that choice. If not, reconsider using only those choices. Never invent or infer an extra option.

Compare prompt changes first with the model and settings held fixed. For
a later model comparison, use separate paired studies per model with the
same tasks, inputs, access, limits and rubric. Never relabel dissimilar
models as equal to pass the paired-run check. The local OpenAI guard
supports GPT-5.4 mini at none, low or medium reasoning effort within the
completion cap. A different model must be supported by the resolver and
authorized pricing, output limits and response checks before qualification.
Do not change the shared manager or the separate repository worker to run
this study. Offline examples cannot rank models.

**Engineering reviews.** Use `--engineering` on all four commands for the
24 scenarios covering performance, reliability, maintainability, release
readiness, architecture and documented safeguards. The last area measures
attribution of existing evidence, not security effectiveness. Eight scenarios
also appear in the original study. Never add these scores together or treat a
fixture pass as proof of a live review, a resolved issue or an owner decision.

**Owner input suite.** Use `node scorecard.mjs --owner inputs` and put
`--owner` before each of the remaining commands to score the eight owner
records separately. Each request is already a serialized `journey.v1` input.
Do not wrap the whole record in a second fact. Use the corresponding compiled
`journey-interpret` or `journey-plan` constraints and output contract for
both arms. The reference inputs were compared with synthetic JourneyTest
records for an incomplete pilot and an interrupted deletion. The other six
are variations, not captured customer data. Check the actual action against
`available` and run ProdUS validation on evidence and dependency references.
Never send grading instructions to the model. A valid response can still
give bad advice; score usefulness separately. An empty plan selection is
tested only in the prose suite because ProdUS rejects it before a call.

**Unseen scenarios.** Use `--validation` instead of `--owner` for the eight
additional renewal and planning scenarios. They were held out during initial
tuning. Keep the reports separate. Once evaluated, these are regression
cases; do not count a subsequent pass on them as new independent evidence.

**Combined owner replay.** Use `--owner-all` for a new paired run of all
16 records in owner then validation order. Use this flag for every command,
including the grading report. Do not combine previously graded sheets or
count this as a third independent sample.

**Safe rehearsal.** Use `--rehearsal` for four planning requests, including
the original interrupted deletion input with a stricter test-safety rubric.
Keep the original study unchanged. Distinguish the read-only planning call
from proposed steps that can change data or contact people. Never perform
a proposed step during scoring.

**Additional four-method suite.** Use `--unseen` throughout for the 12
florist, collection and logistics scenarios. The first six inputs are
serialized owner records. The last six are fixed source snippets, not
requests for repository access. Keep both arms limited to the supplied
evidence. The separate short assessment in this study allows reviewers
to score the reasoning behind an empty list. It is **not** a new worker
field or a substitute for exploring an implementation. The name refers
to the first run only; after inspection these are regression examples.

**Fixed source evidence.** `--source-all` combines just the 8 original and
6 additional source problems in that order. Compare the methods against
the same contract without methods. This measures reasoning from identical
snippets, not autonomous discovery, reading or tool permissions.

**Additional source cases.** Use `--discovery` for all four commands to
score a separate set of four performance and four reliability questions.
These are fixed examples, not a repository tool test. Keep the expected
answers out of the model input. After the first comparison, treat these
as regression examples; never merge them into the original 14-case suite.
See the [source review comparison](../SOURCE-REVIEW-COMPARISON.md) for
the separate Codex investigation exercise.

**Coordinator.** Agree quality and cost tolerances before comparison. Record
them or their reference in `tolerances`; identify distinct pinned baseline and
candidate variants. Keep `simulation` unless **all** observations are recorded.
Do not mix simulations with recorded outcomes. Keep the seed and suite digest
private and unchanged. Only `inputs` omits both grading checks and private data.

For every pair, independently declare identical nonempty `model`, `evidence`,
`permissions` and `budget` references (exact model/settings, snapshot or
request-only, access policy, spending/token limits). These are declarations,
not verification of actual execution. Supply redacted `output` text without
variant labels, or `completed: false` and `output: null` for a failed run.
Always include nonnegative integer elapsed milliseconds, total tokens and
USD millionths (`costMicros`), including repairs and failures. Unknown is not zero.

**Blind grader.** Share only the sheet. Enter `reviewer` and a reason in each
`note`. Compare each answer with the request and checks, not its polish. Mark
true/false for grounding, handling contrary evidence, calibrated uncertainty,
an actionable next step, coverage of the checks, any unsupported conclusion
(`unsupported: true` is adverse), and usefulness (`accepted`, not approval).
Count required edits. Leave failed sides null. Do not change samples or order.

**Domain review.** The report unblinds each pair and lists changed values as
`[baseline, candidate]`. Overall and per-method quality counts are true grades
among completed answers. Completion uses all cases. Cost per accepted answer
includes **all** attempt costs and is null when none were accepted. Review
regressions against the agreed tolerances with the domain owner. The report
never authorizes promotion or replaces delivery, isolation, accounting or
rollback evidence. Tests use only in-memory simulations.
