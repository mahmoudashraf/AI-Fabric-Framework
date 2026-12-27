import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const code = ts.transpileModule(await readFile(new URL('./externalWorker.ts', import.meta.url), 'utf8'),
  { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText
const exports = {}
new Function('exports', code)(exports)
const { newWorker, isWorker, workerTools, workerError, workerActions, validDeliveryUrl } = exports
test('new worker accommodates provider reservation without increasing spend or rewriting old limits', () => {
  const defaults = newWorker()
  assert.ok(defaults.maxTokens >= 128000 + 2048)
  assert.equal(defaults.maxCostMicros, 100000)
  const previous = { ...defaults, maxTokens: 64000 }
  assert.equal(isWorker(previous), true)
  assert.equal(previous.maxTokens, 64000)
})
const connection = { deploymentId: 'brain', id: 'business', serverRef: 'server', revision: 3, targetProfileId: 'target',
  allowedTargetProfileIds: ['target'], connectionModel: 'BUSINESS', authStatus: 'CONFIGURED', status: 'ACTIVE', lastDiscoveryId: 'snapshot' }
const worker = { ...newWorker(), bindingId: 'review', applicationSubject: 'app:reviews', workerKeyId: 'wk', deliveryKeyId: 'app',
  deliveryUrl: 'https://api.example.org/reviews/events', startAction: 'one', steerAction: 'two', statusAction: 'three', cancelAction: 'four' }
const actions = ['one', 'two', 'three', 'four'].map(name => ({
  name, enabled: true, adapterType: 'mcp-tool', anonymousAllowed: false, requiresConfirmation: false,
  accessMode: name === 'three' ? 'READ' : 'WRITE_ONLY', execution: { adapterType: 'mcp-tool', retry: { maxAttempts: 1 },
    mcp: { connectionId: 'business', connectionRevision: 3, targetProfileId: 'target', serverRef: 'server',
      schemaDriftPolicy: 'BLOCK_RELEASE', toolSchemaHash: 'sha256:' + 'a'.repeat(64), toolName: 'remote.' + name } },
}))
const tools = workerTools('brain', { actions }, [connection])

test('preserves reviewed adaptive profiles and rejects malformed bindings and invalid event bounds', () => {
  for (const id of ['adaptive.v1', 'adaptive.v2']) {
    const decisionProfile = { id, decisionDigest: 'sha256:' + 'a'.repeat(64), outcomeDigest: 'sha256:' + 'b'.repeat(64) }
    const pinned = { ...worker, decisionProfile }
    assert.equal(isWorker(pinned), true)
    assert.equal(workerError(pinned, tools, true), null)
    for (const patch of [{ id: 'unknown' }, { decisionDigest: '' }, { other: true }])
      assert.equal(isWorker({ ...worker, decisionProfile: { ...decisionProfile, ...patch } }), false)
    assert.ok(workerError({ ...pinned, maxSteers: 7 }, tools, true))
    for (const maxEventBytes of [8191, 32769])
      assert.equal(Boolean(workerError({ ...pinned, maxEventBytes }, tools, true)), id === 'adaptive.v2')
  }
})

test('maps exactly four commands on the reviewed business target and never adds native tools to the draft', () => {
  assert.equal(tools.length, 4)
  assert.equal(workerError(worker, tools, true), null)
  assert.deepEqual(workerActions(worker), { readActions: ['three'], writeActions: ['one', 'two', 'four'] })
  assert.equal(isWorker({ ...worker, deliverySecret: 'unexpected' }), false)
  assert.equal(isWorker(worker), true)
  for (const patch of [{ cancelAction: 'one' }, { statusAction: 'two', steerAction: 'three' },
    { revision: 1.2 }, { maxSteers: 0 }, { maxCostMicros: Infinity }, { gapSeconds: 200, retentionSeconds: 199 },
    { workerKeyId: 'app' }, { applicationSubject: '*' }]) assert.ok(workerError({ ...worker, ...patch }, tools, true))
})

test('foreign, public, stale, anonymous or confirmation-required tools are not selectable', () => {
  for (const patch of [{ deploymentId: 'other' }, { connectionModel: 'PUBLIC' }, { revision: 4 }, { targetProfileId: 'other' },
    { authStatus: 'RECONNECT_REQUIRED' }, { allowedTargetProfileIds: [] }, { lastDiscoveryId: null }])
    assert.deepEqual(workerTools('brain', { actions }, [{ ...connection, ...patch }]), [])
  for (const patch of [{ anonymousAllowed: true }, { requiresConfirmation: true }, { enabled: false }, { adapterType: 'http' }])
    assert.deepEqual(workerTools('brain', { actions: [{ ...actions[0], ...patch }] }, [connection]), [])
  assert.ok(workerError(worker, tools.slice(1), true))
  assert.equal(workerError(worker, [], false), null)
  const changed = structuredClone(tools)
  changed[0].connection = { ...connection, id: 'second' }
  assert.ok(workerError(worker, changed, true))
})

test('delivery destination has a canonical public HTTPS events path', () => {
  assert.equal(validDeliveryUrl(worker.deliveryUrl), true)
  assert.equal(validDeliveryUrl('https://app.example.org:443/events'), true)
  for (const url of ['http://app.example.org/events', 'https://foo.internal/events', 'https://127.0.0.1/events',
    'https://user@api.example.org/events', 'https://api.example.org/events?key=x', 'https://api.example.org/a/../events',
    'https://api.example.org/events#secret', 'https://api.example.org:8080/events', 'https://api.example.org/authorize'])
    assert.equal(validDeliveryUrl(url), false, url)
})

test('removed capability fields and missing connection fields fail closed', () => {
  assert.equal(isWorker(worker), true)
  for (const extra of [{ workerCapabilities: ['REVIEW'] }, { workerCapability: 'OTHER' }, { bindingRef: 'other' }])
    assert.equal(isWorker({ ...worker, ...extra }), false)
  for (const key of Object.keys(worker)) {
    const incomplete = { ...worker }
    delete incomplete[key]
    assert.equal(isWorker(incomplete), false)
  }
})
