import assert from 'node:assert/strict';
import test from 'node:test';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { blind, engineeringCases, loadCases, report, sourceCases, template } from './scorecard.mjs';
import { ownerCases, rehearsalCases, validationCases } from './owner-cases.mjs';
import { unseenCases } from './unseen-cases.mjs';
import { discoveryCases } from './discovery-cases.mjs';

const cases = loadCases();
const technical = JSON.parse(readFileSync(new URL('./technical-cases.json', import.meta.url), 'utf8'));

// In-memory simulations only. No grades, calls or study files are persisted.
function simulation() {
  const run = template(cases);
  Object.assign(run, { seed: 'a'.repeat(64), baseline: 'control', candidate: 'variant', tolerances: 'test-only' });
  for (const pair of run.pairs) {
    const common = {
      model: 'synthetic-model', evidence: 'request-only', permissions: 'none', budget: 'test-cap',
      completed: true, elapsedMs: 5, tokens: 10, costMicros: 7
    };
    pair.baseline = { ...common, output: 'X' };
    pair.candidate = { ...common, output: 'Y' };
  }
  return run;
}

function graded(run) {
  const sheet = blind(cases, run);
  sheet.reviewer = 'test-only';
  for (const row of sheet.pairs) {
    row.note = 'Simulated grade for arithmetic tests only';
    for (const side of ['A', 'B']) {
      if (!row[side]) continue;
      Object.assign(row[side], {
        grounded: true, contraryEvidence: false, uncertainty: true, actionable: true,
        coverage: false, unsupported: false, accepted: false, edits: 1
      });
    }
  }
  return sheet;
}

test('real ProdUS cases plus the two fixture D gaps; private records contain no checks', () => {
  assert.equal(cases.length, 18);
  for (const name of ['no-purchase', 'missing-denominator', 'bulk-query', 'ambiguous-shipment', 'rejected-plan',
    'trial-vs-renewal', 'bounded-response-unbounded-reads', 'dedup-window-elapsed', 'blocked-scope']) {
    assert.ok(cases.some(row => row.id.endsWith('/' + name)));
  }
  assert.equal(JSON.stringify(template(cases)).includes(cases[0].check[0]), false);
});

test('owner records preserve the task-specific evidence and available choices', () => {
  assert.equal(ownerCases.length, 8);
  assert.equal(validationCases.length, 8);
  const records = [...ownerCases, ...validationCases];
  assert.equal(new Set(records.map(({ id }) => id)).size, records.length);
  for (const { id, request } of records) {
    const input = JSON.parse(request);
    const plan = id.startsWith('remediation-planning/');
    assert.equal(input.contract, 'journey.v1');
    assert.deepEqual(input.available, ['request-evidence', 'hold', plan ? 'prepare-plan' : 'review-results']);
    assert.ok(input.facts.length);
    assert.equal(new Set(input.facts.map(f => f.ref)).size, input.facts.length);
    for (const fact of input.facts) {
      assert.equal(fact.kind, plan ? 'accepted-finding' : 'owner-reported');
      if (!plan) {
        const observation = JSON.parse(fact.text);
        assert.equal(observation.target, observation.test.denominator);
        assert.ok(observation.converted <= observation.reached && observation.reached <= observation.target);
      }
    }
  }
  assert.throws(() => blind(ownerCases, simulation()), /Case requests or checks changed/);
});

test('fresh cases cover all four methods and do not leak grading criteria', () => {
  const previous = new Set([...cases, ...ownerCases, ...validationCases].map(row => row.id));
  const methods = new Set(cases.map(row => row.id.split('/')[0]));
  assert.equal(unseenCases.length, methods.size * 3);
  const study = template(unseenCases);
  for (const name of methods) {
    const group = unseenCases.filter(row => row.id.startsWith(name + '/'));
    assert.equal(group.length, 3);
    for (const row of group) {
      assert.ok(!previous.has(row.id));
      previous.add(row.id);
      assert.ok(row.request && row.check.length);
      assert.ok(!JSON.stringify(study).includes(row.check[0]));
    }
  }
});

test('additional source cases stay separate from the earlier paired study', () => {
  const ids = new Set(sourceCases(cases).map(row => row.id));
  assert.equal(discoveryCases.length, 8);
  for (const skill of ['performance-review', 'reliability-review']) {
    assert.equal(discoveryCases.filter(row => row.id.startsWith(skill + '/')).length, 4);
  }
  for (const { id, request, check } of discoveryCases) {
    assert.ok(request && check.length && !ids.has(id));
    ids.add(id);
  }
  assert.throws(() => blind(discoveryCases, template(sourceCases(cases))), /changed/);
});

test('six-area engineering cases form a separate study including safeguards inventory only', () => {
  const rows = engineeringCases();
  const counts = new Map();
  for (const {id} of rows) {
    const skill = id.split('/')[0];
    counts.set(skill, (counts.get(skill) ?? 0) + 1);
  }
  assert.deepEqual(Object.fromEntries(counts), {
    'performance-review': 4, 'reliability-review': 4, 'maintainability-review': 4,
    'devops-review': 4, 'architecture-review': 4, 'control-evidence': 4
  });
  assert.throws(() => blind(rows, simulation()), /Case requests or checks changed/);
  assert.deepEqual(rows.filter(row => cases.some(c => c.id === row.id)), sourceCases(cases).slice(0, 8));
});

test('technical examples respect selection, owner attribution and proof without exposing wire terms', () => {
  const [empty, finding, proof, plan, excluded] = technical;
  assert.deepEqual(empty.input.facts, []);
  assert.equal(empty.example.nextAction, 'request-evidence');
  assert.deepEqual(empty.example.evidenceRefs, []);
  assert.equal(empty.example.suggestedOutcome.split('?').length, 2);
  assert.equal(finding.input.facts[0].kind, 'accepted-finding');
  assert.equal(finding.example.nextAction, 'prepare-plan');
  assert.equal(proof.input.facts[0].kind, 'owner-reported');
  assert.equal(JSON.parse(proof.input.facts[0].text).comparable, false);
  assert.equal(proof.example.nextAction, 'verify');
  assert.equal(plan.example.steps.length, 2);
  assert.deepEqual(excluded.example.steps, []);
  for (const { input, example } of technical) {
    assert.ok(input.available.includes(example.nextAction));
    const selected = new Map(input.facts.map(f => [f.ref, f.kind]));
    assert.ok(example.evidenceRefs.every(ref => selected.has(ref)));
    const prose = [example.why, example.suggestedOutcome, ...example.unknowns];
    const prior = new Set();
    for (const step of example.steps ?? []) {
      assert.ok(step.evidenceRefs.length && step.evidenceRefs.every(ref => selected.get(ref) === 'accepted-finding'));
      assert.ok(!prior.has(step.ref) && step.dependsOn.every(ref => prior.has(ref)));
      prior.add(step.ref);
      prose.push(step.title, step.proof);
    }
    // Fixture regression only. Grade relevance manually; never gate runtime responses with a text filter.
    assert.doesNotMatch(prose.join(' '), /journey\.v1|evidenceRefs|suggestedOutcome|nextAction|buyer demand/i);
  }
});

test('the development-only plan is independent, not excluded or a launch prerequisite', () => {
  const { input, example } = technical.find(row => row.id === 'journey-plan/independent-development-work');
  const excluded = technical.find(row => row.id === 'journey-plan/excluded-work');
  assert.equal(excluded.example.nextAction, 'hold');
  assert.equal(input.scope.milestone, 'Pilot readiness');
  assert.equal(example.nextAction, 'prepare-plan');
  assert.deepEqual(example.steps.map(s => [s.kind, s.dependsOn]), [['fix', []], ['test', ['batch']]]);
  assert.deepEqual(example.unknowns, []);
  // Check the example only. The human rubric covers indirect dependencies in real answers.
  const prose = [example.why, example.suggestedOutcome, ...example.unknowns,
    ...example.steps.flatMap(s => [s.title, s.proof])];
  assert.doesNotMatch(prose.join(' '), /launch|release|production|pilot readiness|intended target/i);
});

test('the verification milestone does not itself offer a verification action', () => {
  const before = technical.find(row => row.id === 'journey-next/verification-milestone-before-assignment');
  const after = technical.find(row => row.id === 'journey-next/verification-milestone-after-assignment');
  assert.deepEqual(before.input.lastEffects, []);
  assert.deepEqual(before.input.available, ['request-evidence', 'hold', 'prepare-plan']);
  assert.deepEqual(after.input, {
    ...before.input, decisionRef: 'decision-13',
    available: [...before.input.available, 'verify'], lastEffects: ['apply recorded: 12']
  });
  assert.equal(before.example.nextAction, 'prepare-plan');
  assert.equal(after.example.nextAction, 'verify');
  for (const { input, example } of [before, after]) {
    assert.ok(input.available.includes(example.nextAction));
    assert.deepEqual(example.evidenceRefs, input.facts.map(f => f.ref));
  }
});

test('CLI exports only model inputs in the original study order', () => {
  const file = fileURLToPath(new URL('./scorecard.mjs', import.meta.url));
  const source = sourceCases(cases);
  assert.equal(source.length, 14);
  for (const [flag, expected] of [
    ['--owner-all', [...ownerCases, ...validationCases]],
    ['--technical', technical.map(({ id, input }) => ({ id, request: JSON.stringify(input) }))],
    ['--engineering', engineeringCases()],
    ['--rehearsal', rehearsalCases],
    ['--source-all', source],
    ['--unseen', unseenCases],
    ['--discovery', discoveryCases]
  ]) {
    const output = execFileSync(process.execPath, [file, flag, 'inputs'], { encoding: 'utf8' });
    assert.deepEqual(JSON.parse(output), expected.map(({ id, request }) => ({ id, request })));
  }
});

test('stable private assignment varies across pairs; reviewer sees no mapping, usage or run conditions', () => {
  const run = simulation();
  const sheet = blind(cases, run);
  assert.deepEqual(sheet, blind(cases, run));
  assert.deepEqual(new Set(sheet.pairs.map(row => row.sample.A)), new Set(['X', 'Y']));
  for (const value of [run.seed, run.baseline, run.candidate, 'costMicros', 'synthetic-model', 'test-cap']) {
    assert.ok(!JSON.stringify(sheet).includes(value));
  }
  assert.equal(sheet.pairs[0].A.grounded, null);
  assert.equal(sheet.pairs[0].B.accepted, null);
});

test('rejects unequal or undeclared conditions, case drift, dropped or duplicate pairs and bad usage', () => {
  for (const field of ['model', 'evidence', 'permissions', 'budget']) {
    const run = simulation();
    run.pairs[0].baseline[field] = 'different';
    assert.throws(() => blind(cases, run), new RegExp(field));
    run.pairs[0].baseline[field] = run.pairs[0].candidate[field] = '';
    assert.throws(() => blind(cases, run), new RegExp(field));
  }
  const run = simulation();
  assert.throws(() => blind(cases.slice(1), run), /changed/);
  run.pairs[0].candidate.costMicros = -1;
  assert.throws(() => blind(cases, run), /costMicros/);
  run.pairs[0] = run.pairs[1];
  assert.throws(() => blind(cases, run), /Expected pair/);
  run.pairs.pop();
  assert.throws(() => blind(cases, run), /full paired/);
});

test('requires human grading of the original samples; rejects changed human and private sheets', () => {
  const run = simulation();
  assert.throws(() => report(cases, run, blind(cases, run)), /reviewer/);
  const sheet = graded(run);
  sheet.pairs[0].A.grounded = null;
  assert.throws(() => report(cases, run, sheet), /human grade/);
  sheet.pairs[0].sample.A = 'modified';
  assert.throws(() => report(cases, run, sheet), /changed sample/);
  run.pairs[0].candidate.tokens++;
  assert.throws(() => report(cases, run, sheet), /Run changed/);
});

test('unblinds human judgments only; counts failed usage and returns null without accepted outcomes', () => {
  const run = simulation();
  Object.assign(run.pairs[0].candidate, { completed: false, output: null });
  const sheet = graded(run);
  const second = sheet.pairs[1];
  const side = second.sample.A === 'Y' ? 'A' : 'B';
  Object.assign(second[side], { accepted: true, edits: 3 });
  const card = report(cases, run, sheet);
  const { baseline, candidate } = card.overall;
  assert.equal(card.provenance, 'simulation');
  assert.equal(card.domainReviewRequired, true);
  assert.equal(card.promotionAuthorized, false);
  assert.equal(baseline.costPerAcceptedMicros, null);
  assert.equal(candidate.costPerAcceptedMicros, cases.length * 7);
  assert.equal(candidate.completionRate, (cases.length - 1) / cases.length);
  assert.equal(candidate.edits, cases.length + 1);
  assert.equal(candidate.tokens, cases.length * 10);
  assert.equal(candidate.elapsedMs, cases.length * 5);
  assert.equal(candidate.grounded, cases.length - 1);
  assert.equal(candidate.coverage, 0);
  assert.equal(card.bySkill['market-fit-assessment'].candidate.accepted, 1);
  assert.deepEqual(card.pairs[1], {
    id: cases[1].id, candidateSide: side, changes: { accepted: [false, true], edits: [1, 3] }
  });
});

test('identical prose does not decide grades or authorize promotion', () => {
  const run = simulation();
  for (const pair of run.pairs) pair.baseline.output = pair.candidate.output;
  const sheet = graded(run);
  sheet.pairs[0].A.unsupported = true;
  sheet.pairs[0].B.accepted = true;
  const card = report(cases, run, sheet);
  const [a, b] = card.pairs[0].candidateSide === 'A' ? ['candidate', 'baseline'] : ['baseline', 'candidate'];
  assert.equal(card.overall[a].unsupported, 1);
  assert.equal(card.overall[b].accepted, 1);
  assert.equal(card.promotionAuthorized, false);
});
