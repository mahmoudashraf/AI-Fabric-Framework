import assert from 'node:assert/strict';
import test from 'node:test';
import { blind, loadCases, report, template } from './scorecard.mjs';

const cases = loadCases();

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
  assert.equal(cases.length, 14);
  for (const name of ['no-purchase', 'missing-denominator', 'bulk-query', 'ambiguous-shipment', 'rejected-plan']) {
    assert.ok(cases.some(row => row.id.endsWith('/' + name)));
  }
  assert.equal(JSON.stringify(template(cases)).includes(cases[0].check[0]), false);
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
