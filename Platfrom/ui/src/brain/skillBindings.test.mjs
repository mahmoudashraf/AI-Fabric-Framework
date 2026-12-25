import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const code = ts.transpileModule(await readFile(new URL('./skillBindings.ts', import.meta.url), 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 },
}).outputText
const skills = {}
new Function('exports', code)(skills)
const { orderedWorkerPins, readSkillBindings, setSkill, skillOptions, visibleWorkerPhases, withSkillBindings, workerReview, workerSkillBlock } = skills

const kind = 'WORKER_PHASE'
const phases = ['PERFORMANCE', 'RELIABILITY', 'MAINTAINABILITY', 'DEVOPS', 'ARCHITECTURE', 'CONTROLS']
const names = ['performance-review', 'reliability-review', 'maintainability-review', 'devops-review', 'architecture-review', 'control-evidence']
const pins = phases.map((target, i) => ({ targetKind: kind, target, name: names[i],
  version: ['0.2.3', '0.2.4'][i] ?? '0.1.0', digest: String(i).repeat(64) }))
const pair = pins.slice(0, 2)
const task = { targetKind: 'TASK', target: 'journey-plan', name: 'remediation-planning', version: '0.1.0', digest: 'f'.repeat(64) }
const option = pin => ({ ...pin, inputScope: 'SOURCE', publisher: 'Fixture', description: 'Source method', renderedText: 'not authored' })
const all = skillOptions(pins.map(option).reverse())
const original = skillOptions(pair.map(option))
const extended = [...pins, ...['SQL_QUERIES', 'REQUEST_LATENCY', 'CODE_SIZE', 'FRONTEND_WEIGHT', 'DELIVERY_PIPELINE']
  .map((target, i) => ({ targetKind: kind, target,
    name: ['sql-query-review', 'request-latency-review', 'code-size-review', 'frontend-weight-review', 'delivery-pipeline-review'][i],
    version: '0.1.0', digest: (6 + i).toString(16).repeat(64) }))]

test('a complete product catalogue never upgrades a saved set or permits a partial extension', () => {
  const targets = ['LIVE_FUNCTIONS', 'FEATURE_GAPS', 'API_CONTRACTS', 'CRITICAL_FLOW', 'DATA_INTEGRITY',
    'BUSINESS_RULES', 'TEST_GAPS', 'AI_CODE_CLEANUP', 'ERROR_RECOVERY', 'OBSERVABILITY',
    'ENV_CONFIG', 'INTEGRATIONS', 'AI_QUALITY', 'PAYMENTS', 'RESOURCE_COST']
  const product = [...extended, ...targets.map((target, i) => ({ targetKind: kind, target,
    name: target.toLowerCase().replaceAll('_', '-') + '-review', version: '0.1.0', digest: i.toString(16).repeat(64) }))]
  const options = skillOptions(product.map(option).reverse())
  assert.deepEqual(visibleWorkerPhases([], options), product.map(pin => pin.target))
  assert.match(workerReview('LIVE_FUNCTIONS').detail, /unverified/)
  for (const selected of [[], pair, pins, extended, product]) {
    assert.equal(workerSkillBlock(selected, options), null)
    const behavior = { skillBindings: [task, ...selected] }
    assert.deepEqual(withSkillBindings(behavior, kind, readSkillBindings(behavior, kind)), behavior)
  }
  for (const pin of product) {
    const incomplete = product.filter(other => other !== pin)
    assert.match(workerSkillBlock(incomplete, options), /complete set/)
    const limited = skillOptions(incomplete.map(option))
    assert.match(workerSkillBlock(product, limited), /unavailable/)
    assert.deepEqual(visibleWorkerPhases(product, limited), product.map(item => item.target))
    if (targets.includes(pin.target)) assert.deepEqual(visibleWorkerPhases([], limited), extended.map(item => item.target))
  }
  assert.match(workerSkillBlock([...extended.slice(1), product.at(-1)], options), /complete set/)
})

test('only complete maps are selectable; additional approvals never expand saved selections', () => {
  const options = skillOptions(extended.map(option).reverse())
  assert.deepEqual(visibleWorkerPhases([], options), extended.map(pin => pin.target))
  for (let mask = 0; mask < 1 << extended.length; mask++) {
    const selected = extended.filter((_, i) => mask & (1 << i))
    assert.equal(workerSkillBlock(selected, options) === null, [0, 3, 63, 2047].includes(mask), String(mask))
  }
  for (const selected of [pair, pins, extended]) {
    const saved = { skillBindings: [task, ...selected] }
    assert.deepEqual(withSkillBindings(saved, kind, readSkillBindings(saved, kind)), saved)
  }
  const partial = skillOptions(extended.slice(0, -1).map(option))
  assert.deepEqual(visibleWorkerPhases([], partial), phases)
  assert.deepEqual(visibleWorkerPhases(extended, partial), extended.map(pin => pin.target))
  assert.match(workerSkillBlock(extended, partial), /DELIVERY_PIPELINE.*unavailable/)
  assert.equal(workerSkillBlock(pins, partial), null)
})

test('approval never preselects a review or expands the original pair', () => {
  assert.deepEqual(visibleWorkerPhases([], original), phases.slice(0, 2))
  assert.deepEqual(visibleWorkerPhases([], all), phases)
  assert.deepEqual(phases.map(phase => workerReview(phase).label),
    ['Performance', 'Reliability', 'Code readability', 'Release readiness', 'Architecture', 'Documented safeguards'])
  for (const options of [original, all]) {
    assert.equal(workerSkillBlock([], options), null)
    assert.equal(workerSkillBlock(pair, options), null)
  }
  for (const behavior of [{}, { skillBindings: [] }, { skillBindings: [task] }]) {
    const selected = readSkillBindings(behavior, kind)
    assert.deepEqual(selected, [])
    assert.deepEqual(withSkillBindings(behavior, kind, selected), behavior)
  }
  assert.deepEqual(readSkillBindings({ skillBindings: [task, ...pair] }, kind), pair)
  assert.equal(workerSkillBlock([], undefined), null)
  assert.throws(() => readSkillBindings({ skillBindings: null }, kind), /incomplete/)
})

test('of all 64 independent selections only none, the original pair and the exact six can be saved', () => {
  for (let mask = 0; mask < 64; mask++) {
    const selected = pins.filter((_, i) => mask & (1 << i))
    assert.equal(workerSkillBlock(selected, all) === null, [0, 3, 63].includes(mask), selected.map(pin => pin.target).join(','))
  }
  for (const invalid of [[pins[0], pins[0]], [...pins.slice(0, 5), pins[0]], [...pair, task]]) {
    assert.ok(workerSkillBlock(invalid, [...all, option(task)]))
  }
  for (const invalid of [[...pins, pins[5]], [{ ...pins[0], target: 'OVERVIEW' }], [{ ...pins[0], target: 'SAVED_EVIDENCE' }]]) {
    assert.throws(() => readSkillBindings({ skillBindings: invalid }, 'TASK'), /conflicting/)
  }
})

test('reverse clicks, removals and replacements retain approved order and only exact pins', () => {
  let selected = []
  for (const method of all) selected = setSkill(selected, method.target, method)
  assert.deepEqual(selected, pins)
  const partial = setSkill(selected, 'DEVOPS', null)
  assert.deepEqual(partial, pins.filter(pin => pin.target !== 'DEVOPS'))
  assert.ok(workerSkillBlock(partial, all))
  assert.deepEqual(setSkill(partial, 'DEVOPS', option(pins[3])), pins)
  const newer = { ...pins[0], version: '0.2.5', digest: 'e'.repeat(64) }
  const changed = setSkill(selected, newer.target, option(newer))
  assert.match(workerSkillBlock(changed, all), /unavailable/)
  assert.equal(workerSkillBlock(changed, skillOptions([...all, option(newer)])), null)
  assert.deepEqual(changed, [newer, ...pins.slice(1)])
  assert.deepEqual(selected, pins)
})

test('withdrawn pins stay visible, block the whole set and can be removed explicitly', () => {
  for (const options of [undefined, [], original, all.slice(1)]) {
    assert.deepEqual(visibleWorkerPhases(pins, options), phases)
    assert.match(workerSkillBlock(pins, options), /unavailable/)
  }
  let remaining = readSkillBindings({ skillBindings: [...pins].reverse() }, kind)
  assert.deepEqual(remaining, pins)
  for (const pin of pins.slice(2)) remaining = setSkill(remaining, pin.target, null)
  assert.equal(workerSkillBlock(remaining, original), null)
  assert.deepEqual(remaining, pair)
  const partial = [...pair, pins[3]]
  const limited = skillOptions(partial.map(option))
  assert.deepEqual(visibleWorkerPhases(partial, limited), ['PERFORMANCE', 'RELIABILITY', 'DEVOPS'])
  assert.match(workerSkillBlock(partial, limited), /six-phase review is unavailable/)
  assert.equal(workerSkillBlock(pair, limited), null)
})

test('a different name, version, digest or scope cannot stand in for the approved source method', () => {
  for (const change of [{ name: 'architecture-review' }, { version: '0.1.1' }, { inputScope: 'SAVED_EVIDENCE' }]) {
    const wrong = { ...option(pins[5]), ...change }
    const options = skillOptions([...all.slice(1), wrong])
    assert.equal(options.some(item => item.target === 'CONTROLS'), false)
    assert.equal(workerSkillBlock(pair, options), null)
    assert.match(workerSkillBlock(pins, options), /CONTROLS.*unavailable/)
  }
  const changed = { ...pins[5], digest: 'd'.repeat(64) }
  assert.equal(skillOptions([...all, option(changed)]), undefined)
  assert.match(workerSkillBlock([...pins.slice(0, 5), changed], all), /CONTROLS.*unavailable/)
})

test('focused saves preserve newer sibling pins and authored settings without leaking catalogue or compiled data', () => {
  const latest = { skillBindings: [task, ...pair], workflowAssistance: { enabled: true, compiled: {}, contentHash: 'generated' },
    managedTasks: { tasks: [], compiled: {} }, unrelated: { keep: true } }
  const before = structuredClone(latest)
  const saved = withSkillBindings(latest, kind, all)
  assert.deepEqual(latest, before)
  assert.deepEqual(saved, { skillBindings: [task, ...pins], workflowAssistance: { enabled: true },
    managedTasks: { tasks: [] }, unrelated: { keep: true } })
  assert.deepEqual(withSkillBindings(saved, 'TASK', []).skillBindings, pins)
  assert.deepEqual(withSkillBindings(saved, kind, []).skillBindings, [task])
  assert.deepEqual(withSkillBindings(saved, kind, pair).skillBindings, [task, ...pair])
})

test('release order is independent of wire order and does not move task pins', () => {
  const wire = [pins[5], task, ...pins.slice(0, 5)]
  const ordered = [pins[0], task, ...pins.slice(1)]
  assert.deepEqual(orderedWorkerPins(wire), ordered)
  assert.deepEqual(withSkillBindings({ skillBindings: wire }, kind, pins).skillBindings, ordered)
  assert.deepEqual(withSkillBindings({ skillBindings: wire }, 'TASK', [task]).skillBindings, wire)
  assert.equal(wire[0], pins[5])
})
