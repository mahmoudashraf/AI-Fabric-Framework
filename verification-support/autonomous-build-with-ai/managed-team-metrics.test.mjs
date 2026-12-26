import { test } from 'node:test'
import assert from 'node:assert/strict'
import { compare } from './managed-team-metrics.mjs'

const sample = {
  trial: 'candidate', size: 'simple', input: 'BOUNDED', turn: 'turn-1', status: 'SAVED',
  restored: true, manager: true, assignments: [{profile: 'responses'}], saves: 1,
  latency: 2000, usage: {modelCalls: 4, writes: 1}, query: 'private text'
}
const key = 'simple/BOUNDED/candidate'

test('report only successful, restored and manager-reviewed edits in candidate medians', () => {
  const report = compare([
    sample, {...sample, turn: 'turn-2', latency: 3000},
    {...sample, turn: 'turn-3', trial: 'control', manager: false, latency: 5000},
    {...sample, turn: 'turn-4', manager: false},
    {...sample, turn: 'turn-5', saves: 2},
    {...sample, turn: 'turn-6', restored: false},
    { trial: 'candidate', size: 'simple', input: 'BOUNDED' }
  ])
  assert.equal(report[key].failed, 4)
  assert.equal(report[key].medianMs, 2500)
  assert.equal(report[key].medianCalls, 4)
  assert.equal(report[key].deltaPct, -50)
  assert.doesNotMatch(JSON.stringify(report), /turn-|private text/)
})

test('separate planner calls from complete provider observations and require a visible review', () => {
  const reviewed = { ...sample, trial: 'reviewed', reviewPresented: true, measuredCalls: 4, dropped: 0 }
  const group = compare([
    reviewed, {...reviewed, turn: 'retry', measuredCalls: 6},
    {...reviewed, turn: 'missing', reviewPresented: false},
    {...reviewed, turn: 'truncated', measuredCalls: 1, dropped: 3}
  ])['simple/BOUNDED/reviewed']
  assert.equal(group.passed, 3)
  assert.equal(group.failed, 1)
  assert.equal(group.medianProviderCalls, 5)
  assert.equal(group.medianCalls, 4)
  assert.equal(group.unmatchedCalls, 1)
  assert.equal(group.incompleteDiagnostics, 1)
})

test('measure full provider token traces per turn, excluding incomplete or dropped usage', () => {
  const trace = {...sample, measuredCalls: 2, dropped: 0, tokens: [[500, 30], [700, 0]]}
  const result = compare([
    trace, {...trace, turn: 'missing', tokens: [[500, 30]]},
    {...trace, turn: 'null', tokens: [[500, 30], [700, null]]},
    {...trace, turn: 'dropped', dropped: 1}
  ])[key]
  assert.deepEqual(result.inputTokens, [1200])
  assert.deepEqual(result.outputTokens, [30])
  assert.equal(result.medianInputTokens, 1200)
  assert.equal(compare([sample])[key].medianOutputTokens, null)
})

test('reject duplicate samples and keep failed modes visible without fabricated medians', () => {
  assert.throws(() => compare([sample,sample]), /Duplicate/)
  const result = compare([{...sample, input: 'AUTONOMOUS'}])['simple/AUTONOMOUS/candidate']
  assert.equal(result.failed, 1)
  assert.equal(result.medianMs, null)
  assert.equal(result.deltaPct, null)
})

test('keep long-conversation retries separate and require evidence the manager reply reached Console', () => {
  for (const trial of ['reviewed', 'longstage', 'finalstage', 'proof', 'progressive', 'routed', 'renewed', 'production']) {
    const result = compare([
      {...sample, trial},
      {...sample, trial, turn: 'no-reply', reviewPresented: false},
      {...sample, trial, turn: 'delivered', reviewPresented: true},
    ])['simple/BOUNDED/' + trial]
    assert.equal(result.passed, 1)
    assert.equal(result.failed, 2)
  }
})

test('compare calls and optional progress independently, preserving zero corrections', () => {
  const report = compare([
    {...sample, trial: 'control', turn: 'baseline', usage: {modelCalls: 6, writes: 1}},
    {...sample, first: 800, usage: {...sample.usage, actions: 2, corrections: 0}},
    {...sample, first: 2100, turn: 'bad-progress'},
    {...sample, first: 50, turn: 'incomplete', restored: false}
  ])
  assert.equal(report[key].deltaCalls, -2)
  assert.equal(report[key].medianFirstMs, 800)
  assert.equal(report[key].medianActions, 2)
  assert.equal(report[key].medianCorrections, 0)
  assert.equal(report['simple/BOUNDED/control'].medianFirstMs, null)
})
