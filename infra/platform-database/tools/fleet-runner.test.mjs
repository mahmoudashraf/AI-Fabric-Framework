import assert from 'node:assert/strict'
import test from 'node:test'
import { advance, allowedSteps, run } from './fleet-runner.mjs'

const id = 'fleet-test'
const scope = 'a'.repeat(64)
function fixture() {
  return {
    run: { id, scopeHash: scope, state: 'RUNNING', revision: 4, approvedBy: 'operator' },
    items: ['first','second'].map(name => ({ id: 'item-' + name, mode: 'EMBEDDED', state: 'PREFLIGHT' })),
    evidence: [{ phase: 'EXECUTE', actor: 'operator' }]
  }
}
const observation = { payload: 'fixture', signature: 'fixture' }

test('one signed step per revision, including client binding in canary order', async () => {
  const report = fixture()
  const commands = []
  await run({
    request(path, body) {
      if (body) {
        assert.equal(body.revision, report.run.revision++)
        assert.equal(body.scopeHash, scope)
        assert.deepEqual(body.observation, observation)
        const item = report.items.find(i => i.state !== 'VERIFIED')
        const action = path.split('/').at(-1)
        assert.equal(path, '/api/platform/brain-upgrades/runs/' + id + '/items/' + item.id + '/' + action)
        commands.push([item.id, action])
        if (action === 'drain') item.state = 'DRAINING'
        if (action === 'apply') {
          item.newRelease = 'new'
          item.state = report.run.state = 'APPLYING'
        }
        if (action === 'bind') item.state = report.run.state = 'VERIFYING'
        if (action === 'verify') {
          item.state = 'VERIFIED'
          report.run.state = item === report.items.at(-1) ? 'VERIFIED' : 'RUNNING'
        }
      }
      return structuredClone(report)
    },
    observe({ actions, item }) {
      return { action: item.state === 'VERIFYING' ? 'verify' : actions[0], observation }
    }
  }, id, scope)
  assert.deepEqual(commands, report.items.flatMap(i => ['drain','apply','bind','verify'].map(a => [i.id,a])))
})

test('manual approval, force and stale scope cannot start the observer', async () => {
  const report = fixture()
  report.evidence = []
  assert.throws(() => allowedSteps(report), /NOT_APPROVED/)
  report.evidence = [...fixture().evidence,{ phase: 'FORCE_RECOVERY' }]
  assert.throws(() => allowedSteps(report), /MANUAL_INTERVENTION/)
  await assert.rejects(advance({ request: () => report }, id, 'b'.repeat(64)), /SCOPE_DRIFT/)
})

test('rollback only after confirmed failure, never on an uncertain or failed restore', () => {
  const report = fixture()
  report.items[0].newRelease = 'new'
  report.run.state = report.items[0].state = 'FAILED'
  assert.deepEqual(allowedSteps(report), [])
  report.items[0].reason = 'JOURNEY_FAILED'
  assert.deepEqual(allowedSteps(report), ['rollback'])
  report.items[0].rollbackRelease = 'restore'
  assert.deepEqual(allowedSteps(report), [])
})

test('wait, invalid proof, lost acknowledgment and concurrent pause never trigger another step', async () => {
  const report = fixture()
  let posts = 0
  const request = (_, body) => {
    if (body) { posts++; throw new Error('uncertain') }
    return structuredClone(report)
  }
  const step = observe => advance({ request, observe }, id, scope)
  assert.equal(await step(() => ({action: 'wait'})), 'WAIT')
  await assert.rejects(step(() => ({action: 'drain'})), /SIGNED_STEP/)
  await assert.rejects(step(() => ({action: 'force', observation})), /SIGNED_STEP/)
  assert.equal(posts, 0)
  await assert.rejects(run({request, observe: () => ({action:'drain', observation})}, id, scope), /uncertain/)
  await assert.rejects(step(() => {
    report.run.revision++
    report.run.state = 'PAUSED'
    return {action: 'drain', observation}
  }), /STALE_OBSERVATION/)
  assert.equal(await step(() => assert.fail()), 'STOP')
  await assert.rejects(run({request, observe: () => assert.fail()}, id, scope), /REVIEW_REQUIRED/)
  assert.equal(posts, 1)
})
