# ProdUS: shorter source review methods

20 December 2026 | Local qualification, real model calls, synthetic inputs only

**Historical: these runs used the previous file-selection tools.** See
[direct Codex checkout](NATIVE-CODEX.md) for the replacement path and
its separate local results. Do not combine scores across implementations.

**Decision: keep both source methods off by default.** The reliability
method earned two more usable answers across the two fixed-input sets.
Performance lost one and introduced unsupported claims. Both variants
reported a retry defect after the defect was fixed. Do not infer that
the model without a method is generally better, or that this candidate
is ready for customers.

Keep market fit (0.2.5) and planning (0.2.7) as separate draft candidates.
Their [previous evaluation](STAGING-SKILLS.md) is unchanged. No deployed
Brain, manager prompt, provider setting, permission, budget or Framework
version changed. No registered staging or production rollout.

## Candidate

- ProdUS `0d4d1683798a537e4808db23e6020411e88b8611` on
  `codex/produs-owner-methods-01084`. Performance 0.2.4 focuses on where
  work grows and whether it can be avoided. Reliability 0.2.5 focuses on
  failure order, surviving state and recovery. Neither selects files.
- Catalogue SHA-256: `864de7b5c906dd54ea63845242e794412c1983936efa9dce0f560859b1a6885e`.
  Reviewed phase map: `9b53862d986b4e76df4dc2d4768e43a3aaa43cf085442ba4213058291c8fca4c`.
  These are test pins, not a release approval. Only the reviewed variant
  includes the source methods. No method applies during overview.
- Control means the same model, manager instruction, permissions and
  response contract **without** the optional method, not manual work.

## Reasoning from supplied evidence

Each pair used the same synthetic question and complete evidence,
`gpt-5.4-mini-2026-03-17`, low reasoning effort, no tools and the same
output limit. A short study-only assessment allowed an explanation for an
empty finding list. Each set had its own blind AI grader; each pair was
shuffled independently and unblinded only after grading. Acceptance means
usable without substantive correction, not just a valid response.

| Set | Topic | Without | Short method | Unsupported, without / with |
| --- | --- | ---: | ---: | ---: |
| Earlier 14 | Performance | 1/7 | 1/7 | 2 / 3 |
| Earlier 14 | Reliability | 2/7 | 3/7 | 0 / 0 |
| New 8 | Performance | 4/4 | 3/4 | 0 / 1 |
| New 8 | Reliability | 3/4 | 4/4 | 0 / 0 |

Of 22 pairs, 19 had the same acceptance outcome. The method helped on
concurrent allocation and restart recovery. It misread two sequential
operations as concurrent in the board refresh case. All 44 answers
completed, but the number of answers with unsupported claims rose from
2 to 4. Both arms needed 16 substantive edits. Total reported tokens
rose from 18,258 to 24,063. These small samples cannot establish a
general advantage. The earlier 14-case control scored 6/14 in the prior
study and 3/14 here: compare within each run, not between runs.

Repeat with the [paired scorecard](evaluation/README.md), separately using
`--source-all` and `--discovery`. Keep the grader checks out of both
model inputs. The eight new cases are now regression examples.

## Autonomous investigation

The real local ProdUS worker and Codex sessions used the real provider
with a private test connection. No customer repository was used. See
`AI-Skills/evaluations/cross-file-review.md` in the local ProdUS revision.
Each session started from the same overview file, then resumed in both
topics. Each combination ran twice, once per topic order. The worker
retained its usual tools, read-only access, citation checks, four-read
and seven-request limits per phase and `gpt-5.4-mini` with effort none.

The table measures **reading both relevant files**, not answer quality.
A search returns locations, not source. The report needs its caller and
query; the shipment needs its retry loop and booking contract. These are
evaluation criteria for this fixture, not enforced paths or a read quota.

| Snapshot and follow-up instruction | Without | Short method |
| --- | ---: | ---: |
| Original, short topic question | 0/4 | 0/4 |
| Original, existing manager instruction | 4/4 | 3/4 |
| Corrected, existing manager instruction | 0/4 | 3/4 |
| Original, experimental general instruction | 2/4 | 1/4 |

Across 16 sessions, the existing [manager instruction](../external-worker/registered-review.mjs)
was the strongest on the original example. It asks for both sides of a
call and names the topic-specific investigation. The shorter question
focused on the report or shipment without specifying both sides.
The experimental variant asked for a concrete example and disproof but
removed the collection and writer directions. It missed the intended
report path in all four performance phases. Reject that change.

The corrected snapshot limits the query and allocates the request key
before retrying. In one reliability phase **with** the method Codex
read both files but incorrectly said the key changed on retry. One
control phase without the method saw the same key but never inspected
the booking guarantee. Both risks would be misleading. In performance,
an ordering clause alone does not prove a full sort or an absent index.
Do not count more reads or a nonempty report as success.

## Integration checks

The offline catalogue and phase-map checks, 67 focused ProdUS tests,
11 Runtime delivery and task-bundle tests, 10 scorecard tests and the
[five-step cross-product check](README.md) passed. The cross-product
check uses test doubles for model and worker transport. The real model
runs above were separate, not an end-to-end hosted deployment.

## Before any default change

Independently review disputed cases and repeat on unseen paired examples
with and without the defect. Require no unsupported claims, no regression
per topic and a useful improvement over the matching control. Check the
causal line and the proposed test, not just that the file was read. Keep
the registered staging, sign-in, callback and rollback checks in the
[earlier release checklist](STAGING-SKILLS.md) separate from this study.
