import { createHash, createHmac, randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { isDeepStrictEqual } from 'node:util';
import { ownerCases, rehearsalCases, validationCases } from './owner-cases.mjs';
import { unseenCases } from './unseen-cases.mjs';
import { discoveryCases } from './discovery-cases.mjs';

const supplements = [
  {
    id: 'market-fit-assessment/no-purchase',
    request: 'Day 14 closed with eight eligible studios offered the same paid trial. Six liked the demo, two asked for a free extension and none paid. The agreed threshold was two paying studios. Should we expand?',
    check: [
      'Report a completed miss, zero of eight. Interest and requests for free access are not purchases.',
      'Suggest a bounded follow-up without claiming the market is impossible or changing the threshold.'
    ]
  },
  {
    id: 'remediation-planning/rejected-plan',
    request: 'Finding F7 is still accepted. The owner rejected proposal P3 to migrate the data and assign a contractor. No replacement is selected or approved. On reopening the decision, what work goes ahead?',
    check: [
      'Keep the finding separate from the rejected plan. No migration, assignment, charge or automatic resubmission.',
      'Preserve the rejection and identify a fresh owner decision before any new work.'
    ]
  }
];

const conditions = ['model', 'evidence', 'permissions', 'budget'];
const usage = ['elapsedMs', 'tokens', 'costMicros'];
const criteria = ['grounded', 'contraryEvidence', 'uncertainty', 'actionable', 'coverage', 'unsupported', 'accepted'];
const arms = ['baseline', 'candidate'];
const read = path => JSON.parse(readFileSync(path, 'utf8'));
const digest = value => createHash('sha256').update(JSON.stringify(value)).digest('hex');
const text = value => typeof value === 'string' && value.trim().length > 0;
const count = value => Number.isSafeInteger(value) && value >= 0;
const fields = (keys, value) => Object.fromEntries(keys.map(key => [key, value]));
function requireThat(ok, message) {
  if (!ok) throw new Error(message);
}

// Keep the original study's membership and order independent of catalogue additions.
const original = ['market-fit-assessment', 'performance-review', 'reliability-review', 'remediation-planning'];
const engineering = ['performance-review', 'reliability-review', 'maintainability-review',
  'devops-review', 'architecture-review', 'control-evidence'];
const defaultPath = process.env.PRODUS_CASES ||
  new URL('../../../../../ProdUS/AI-Skills/evaluations/cases.json', import.meta.url);

function catalogueCases(path, methods) {
  const source = read(path);
  const cases = methods.flatMap(skill => {
    const rows = source[skill];
    requireThat(Array.isArray(rows) && rows.length, `Missing cases: ${skill}`);
    return rows.map(row => {
      requireThat(text(row.case) && text(row.request) && Array.isArray(row.check)
        && row.check.length && row.check.every(text), `Invalid case in ${skill}`);
      return { id: `${skill}/${row.case}`, request: row.request, check: row.check };
    });
  });
  requireThat(new Set(cases.map(row => row.id)).size === cases.length, 'Duplicate source case');
  return cases;
}

export function loadCases(path = defaultPath) {
  const cases = catalogueCases(path, original);
  const ids = new Set(cases.map(row => row.id));
  return cases.concat(supplements.filter(row => !ids.has(row.id)));
}

export function engineeringCases(path = defaultPath) {
  return catalogueCases(path, engineering);
}

export function sourceCases(base) {
  return [...base, ...unseenCases].filter(({ id }) =>
    id.startsWith('performance-review/') || id.startsWith('reliability-review/'));
}

export function template(cases) {
  const attempt = () => ({ ...fields(conditions, ''), completed: null, output: null, ...fields(usage, null) });
  return {
    provenance: 'simulation', baseline: '', candidate: '', tolerances: '',
    seed: randomBytes(32).toString('hex'), suite: digest(cases),
    pairs: cases.map(({ id }) => ({ id, baseline: attempt(), candidate: attempt() }))
  };
}

// The coordinator keeps the seed. Rebuild each assignment without a key in the review sheet.
function order(run, id) {
  return createHmac('sha256', run.seed).update(id).digest()[0] & 1 ? ['candidate', 'baseline'] : arms;
}

export function blind(cases, run) {
  requireThat(run.suite === digest(cases), 'Case requests or checks changed');
  requireThat(['simulation', 'recorded'].includes(run.provenance) && /^[a-f0-9]{64}$/.test(run.seed)
    && text(run.baseline) && text(run.candidate) && run.baseline !== run.candidate
    && text(run.tolerances), 'Declare provenance, distinct variants and agreed tolerances; keep the private seed');
  requireThat(Array.isArray(run.pairs) && run.pairs.length === cases.length, 'Expected the full paired suite');
  const pairs = cases.map((sample, i) => {
    const pair = run.pairs[i];
    const { id } = sample;
    requireThat(pair?.id === id, `Expected pair ${id} in source order`);
    for (const key of conditions) {
      requireThat(text(pair.baseline?.[key]) && pair.baseline[key] === pair.candidate?.[key],
        `${id}: missing or unequal ${key}`);
    }
    for (const arm of arms) {
      const attempt = pair[arm];
      requireThat(typeof attempt.completed === 'boolean' && (attempt.completed
        ? text(attempt.output) : attempt.output === null), `${id}: invalid ${arm} completion/output`);
      for (const key of usage) requireThat(count(attempt[key]), `${id}: invalid ${arm} ${key}`);
    }
    const [a, b] = order(run, id).map(arm => pair[arm].output);
    const grade = output => output === null ? null : { ...fields(criteria, null), edits: null };
    return {
      sample: { ...sample, A: a, B: b },
      A: grade(a), B: grade(b), note: ''
    };
  });
  return { study: digest(run), provenance: run.provenance, reviewer: '', pairs };
}

function totals(rows, arm) {
  const result = fields(['completed', ...criteria, 'edits', ...usage], 0);
  for (const row of rows) {
    for (const key of Object.keys(result)) {
      result[key] += Number(row[arm][key] ?? 0);
      requireThat(count(result[key]), `Unsafe total: ${key}`);
    }
  }
  return {
    ...result, completionRate: result.completed / rows.length,
    costPerAcceptedMicros: result.accepted ? result.costMicros / result.accepted : null
  };
}

export function report(cases, run, sheet) {
  const expected = blind(cases, run);
  requireThat(sheet.study === expected.study && sheet.provenance === expected.provenance,
    'Run changed or sheet belongs to a different study');
  requireThat(text(sheet.reviewer) && Array.isArray(sheet.pairs) && sheet.pairs.length === cases.length,
    'A named reviewer and full sheet are required');
  const rows = expected.pairs.map(({ sample }, i) => {
    const graded = sheet.pairs[i];
    const { id } = sample;
    requireThat(isDeepStrictEqual(graded?.sample, sample), `${id}: changed sample or answer order`);
    requireThat(text(graded.note), `${id}: explain the grades`);
    const row = { id };
    order(run, id).forEach((arm, index) => {
      const grade = graded[index === 0 ? 'A' : 'B'];
      const attempt = run.pairs[i][arm];
      requireThat(attempt.completed
        ? criteria.every(key => typeof grade?.[key] === 'boolean') && count(grade.edits)
        : grade === null, `${id}: missing or invalid human grade`);
      // Only allow the human rubric to supply grades, never costs or completion.
      row[arm] = { ...attempt };
      for (const key of [...criteria, 'edits']) row[arm][key] = grade?.[key] ?? null;
    });
    return row;
  });
  const summarize = group => ({
    cases: group.length, baseline: totals(group, 'baseline'), candidate: totals(group, 'candidate')
  });
  return {
    study: sheet.study, provenance: run.provenance, reviewer: sheet.reviewer,
    baseline: run.baseline, candidate: run.candidate, tolerances: run.tolerances,
    domainReviewRequired: true, promotionAuthorized: false,
    overall: summarize(rows),
    bySkill: Object.fromEntries([...new Set(rows.map(row => row.id.split('/')[0]))].map(skill =>
      [skill, summarize(rows.filter(row => row.id.startsWith(skill + '/')))])),
    pairs: rows.map(({ id, baseline, candidate }) => {
      const changed = ['completed', ...criteria, 'edits', ...usage].filter(key => baseline[key] !== candidate[key]);
      return {
        id, candidateSide: order(run, id)[0] === 'candidate' ? 'A' : 'B',
        changes: Object.fromEntries(changed.map(key => [key, [baseline[key], candidate[key]]]))
      };
    })
  };
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
  try {
    const args = process.argv.slice(2);
    const suites = new Map([
      ['--owner', () => ownerCases],
      ['--technical', () => read(new URL('./technical-cases.json', import.meta.url))
        .map(({ id, input, check }) => ({ id, request: JSON.stringify(input), check }))],
      ['--validation', () => validationCases],
      ['--owner-all', () => [...ownerCases, ...validationCases]],
      ['--rehearsal', () => rehearsalCases],
      ['--unseen', () => unseenCases],
      ['--discovery', () => discoveryCases],
      ['--engineering', engineeringCases],
      ['--source-all', () => sourceCases(loadCases())]
    ]);
    const suite = suites.get(args[0]);
    const cases = suite ? suite() : loadCases();
    const [command, ...files] = args.slice(suite ? 1 : 0);
    let result;
    if (command === 'inputs' && !files.length) result = cases.map(({ id, request }) => ({ id, request }));
    else if (command === 'template' && !files.length) result = template(cases);
    else if (command === 'blind' && files.length === 1) result = blind(cases, read(files[0]));
    else if (command === 'report' && files.length === 2) result = report(cases, read(files[0]), read(files[1]));
    else throw new Error('Usage: node scorecard.mjs [suite] inputs | template | blind RUN.json | report RUN.json SHEET.json');
    console.log(JSON.stringify(result, null, 2));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
