import assert from 'node:assert/strict'
import { isDeepStrictEqual } from 'node:util'
import { brainCases, configs } from './area-matrix.mjs'

const area = id => brainCases.find(c => c.id === id)
const actions = area('actions')
const setup = area('brain-setup')

// One BRAIN_SETUP conversation. The page is deliberately not a task binding.
// Restore the synthetic draft between chains, never between adjacent steps.
export const chains = [
  ['offpage', 'rename'], ['offauto'], ['mixed', 'switch', 'guide', 'recall'],
  ['models', 'modelFollowUp'], ['search', 'searchFollowUp'], ['teams', 'teamFollowUp']
]

export const cases = {
  offpage: { query: actions.auto, source: actions.source, section: 'BEHAVIOUR', prepare: true },
  rename: { query: actions.quick, section: 'BEHAVIOUR' },
  offauto: { query: actions.auto, source: actions.source, section: 'BEHAVIOUR', autonomous: true },
  mixed: { query: setup.auto, source: actions.source, section: 'BEHAVIOUR', autonomous: true },
  switch: { query: setup.quick, section: 'ACTIONS' },
  guide: { query: 'Where do I change the response tone? Explain only. Do not change anything.',
    section: 'ACTIONS', guidance: true },
  recall: { query: 'What did I just ask you to explain in the previous message? Name that exact setting. Do not make any changes.',
    section: 'ACTIONS', guidance: true }
}
for (const [id, followUp, name] of [
  ['models', 'modelFollowUp', 'models'],
  ['search', 'searchFollowUp', 'search'],
  ['teams', 'teamFollowUp', 'specialists']
]) {
  const target = area(name)
  cases[id] = { query: target.auto, section: 'BEHAVIOUR', autonomous: true, target }
  cases[followUp] = { query: target.quick, section: target.task, target }
}

export function verifyTurn(id, before, after, turn, goal) {
  const item = cases[id]
  const outcome = item.autonomous ? goal : turn.workflow
  const operations = (item.autonomous ? goal : turn).operations ?? []
  assert.equal(outcome?.reviewedByManager, true, 'Missing manager review')
  assert.ok(turn.message?.trim(), 'No answer reached Console')
  assert.ok(operations.every(o => o.published === false), 'Unexpected publication')
  const saves = operations.filter(o => o.status === 'EXECUTED')
  const assigned = profile => outcome.assignments?.some(a => a.profile === profile)
  if (item.guidance) {
    assert.equal(turn.status, 'EXPLAIN')
    assert.equal(saves.length, 0)
    assert.ok(isDeepStrictEqual(configs(before), configs(after)), 'Read-only draft changed')
    if (id === 'recall') assert.match(turn.message, /tone/i, 'Previous question not resolved')
    return
  }
  if (item.autonomous) assert.equal(goal.state, 'COMPLETE')
  else assert.equal(turn.status, 'SAVED')
  assert.equal(saves.length, id === 'mixed' ? 2 : 1, 'Unexpected number of effects')
  if (item.target) {
    assert.ok(assigned(item.target.profile), 'Wrong specialist')
    item.target.verify(before, after, item.autonomous ? 'AUTONOMOUS' : 'BOUNDED')
    return
  }
  if (id === 'switch' || id === 'mixed') {
    assert.ok(assigned('responses'), 'Missing Responses specialist')
    setup.verify(before, after, id === 'switch' ? 'BOUNDED' : 'AUTONOMOUS')
    if (id === 'switch') {
      assert.ok(isDeepStrictEqual(before.actionsConfig, after.actionsConfig) &&
        isDeepStrictEqual(before.routingConfig, after.routingConfig), 'Topic switch edited actions')
      return
    }
  }
  assert.ok(assigned('api'), 'Missing API specialist')
  if (id === 'rename') {
    const wanted = structuredClone(configs(before))
    assert.equal(wanted.actionsConfig.actions.length, 1)
    wanted.actionsConfig.actions[0].displayName = 'Office catalogue'
    assert.ok(isDeepStrictEqual(wanted, configs(after)), 'The label change modified another field')
  }
  const original = id === 'mixed' ? { ...before, promptConfig: after.promptConfig } : before
  actions.verify(original, after, id === 'rename' ? 'BOUNDED' : 'AUTONOMOUS')
}
