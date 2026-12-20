# Fixture D: offline paired review

Node 20+, built-ins only. Reads the 12 ProdUS cases in place and adds two
local scenarios: no purchase and rejected plan. No model calls, deployment,
automatic grading or approvals. The CLI reads local JSON and prints JSON.

Run here. The default source is a sibling ProdUS checkout. For another checkout set:
Keep generated files private and out of version control.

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
