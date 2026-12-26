import assert from 'node:assert/strict'
import test from 'node:test'
import { cases, chains, verifyTurn } from './managed-team-journey.mjs'

const before = { providerConfig: { generationMaxTokens: 300, provider: 'example' }, securityConfig: {} }
const after = { ...before, providerConfig: { ...before.providerConfig, generationMaxTokens: 1024 } }
const turn = { message: 'Updated the draft.' }
const goal = { state: 'COMPLETE', reviewedByManager: true, assignments: [{profile:'models-search'}],
  operations: [{status:'EXECUTED', published:false}] }

test('the cross-page journeys use one request for each named step', () => {
  assert.deepEqual(chains.flat().sort(), Object.keys(cases).sort())
  assert.equal(cases.mixed.source, cases.offpage.source)
  assert.equal(cases.models.section, 'BEHAVIOUR')
  assert.equal(cases.recall.guidance, true)
})

test('require the reviewed participant outcome, exactly the intended change and no extra effect', () => {
  verifyTurn('models', before, after, turn, goal)
  for (const change of [{reviewedByManager:false}, {assignments:[]},
    {operations: [...goal.operations, ...goal.operations]}, {operations: [{status:'EXECUTED', published:true}]}]) {
    assert.throws(() => verifyTurn('models', before, after, turn, {...goal, ...change}))
  }
  assert.throws(() => verifyTurn('models', before, {...after, securityConfig:{changed:true}}, turn, goal))
})

test('the rename preserves parameter definitions as well as the URL and access policy', () => {
  const action = { name:'lookup', displayName:'Lookup', accessMode:'READ', anonymousAllowed:true, params:[] }
  const prior = { actionsConfig:{actions:[action]}, routingConfig:{actions:{lookup:{url:'https://example.com/api/products'}}} }
  const updated = structuredClone(prior)
  updated.actionsConfig.actions[0].displayName = 'Office catalogue'
  const result = { status:'SAVED', message:'Saved', operations:goal.operations,
    workflow:{reviewedByManager:true, assignments:[{profile:'api'}]} }
  verifyTurn('rename', prior, updated, result)
  updated.actionsConfig.actions[0].params.push({name:'extra'})
  assert.throws(() => verifyTurn('rename', prior, updated, result))
})

test('a recall answer must refer to the prior setting and be read-only', () => {
  const answer = { status:'EXPLAIN', message:'You asked about the tone setting.', workflow:goal }
  verifyTurn('recall', before, before, answer)
  assert.throws(() => verifyTurn('recall', before, after, answer))
  assert.throws(() => verifyTurn('recall', before, before, {...answer, message:'You asked about search.'}))
  assert.throws(() => verifyTurn('recall', before, before, {...answer, operations:goal.operations}))
})
