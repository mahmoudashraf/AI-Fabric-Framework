import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'

const source = await readFile(new URL('../src/api/customerHostedBrainApi.ts', import.meta.url), 'utf8')
const calls = []
const authCalls = []
class PlatformApiError extends Error { constructor(status, message) { super(message); this.status = status } }
let authorize = async () => ({ credentials: 'omit', headers: { Authorization: 'Bearer session-secret' } })
const api = {}
new Function('require', 'exports', ts.transpileModule(source, { compilerOptions: {
  target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS,
} }).outputText)(() => ({
  PlatformApiError,
  platformRequest: async (...args) => { calls.push(args); return {} },
  getPlatformApiBaseUrl: () => 'https://platform.example',
  getStoredPlatformApiKey: () => '',
  platformCredentials: async (...args) => { authCalls.push(args); return authorize(...args) },
}), api)

test('JSON routes encode owned Brain/target identities and keep registration/verification explicit', async () => {
  calls.length = 0
  const signal = new AbortController().signal
  const preview = { versionId: 'published-v1', sourceArtifactId: 'image-1' }
  const registration = { name: 'My server', environment: 'staging', runtimeBaseUrl: 'https://brain.example',
    allowedOrigins: ['https://app.example'], ...preview, confirmCustomerManagedCredentials: true, operationKey: 'retry-key' }
  await api.fetchCustomerHostedTargets('brain/a', signal)
  await api.fetchCustomerHostedTarget('brain/a', 'target/b', signal)
  await api.previewCustomerHostedBrain('brain/a', preview, signal)
  await api.registerCustomerHostedTarget('brain/a', registration, signal)
  await api.verifyCustomerHostedTarget('brain/a', 'target/b', signal)
  const base = '/api/deployments/brain%2Fa/customer-hosted'
  assert.deepEqual(calls.map(([path]) => path), [`${base}/targets`, `${base}/targets/target%2Fb`, `${base}/preview`, `${base}/targets`, `${base}/targets/target%2Fb/verify`])
  assert.deepEqual(calls.slice(2).map(([, init]) => JSON.parse(init.body)), [preview, registration, {}])
  assert.ok(calls.slice(2).every(([, init]) => init.method === 'POST'))
  assert.ok(calls.every(([, init]) => init.signal === signal))
  assert.ok(calls.every(([path]) => !path.includes('?')))
})

test('bundle and separate credential issuance use first-party authorization and return blobs only', async () => {
  authCalls.length = 0
  const requests = []
  const original = globalThis.fetch
  globalThis.fetch = async (url, init) => {
    requests.push([url, init])
    return new Response('download-content', { headers: { 'Content-Type': init.method === 'POST' ? 'text/plain; charset=utf-8' : 'application/zip' } })
  }
  try {
    assert.ok(await api.downloadCustomerHostedBundle('brain/a', 'target/b') instanceof Blob)
    assert.ok(await api.issueCustomerHostedCredentials('brain/a', 'target/b') instanceof Blob)
    assert.deepEqual(requests.map(([url]) => url), [
      'https://platform.example/api/deployments/brain%2Fa/customer-hosted/targets/target%2Fb/bundle',
      'https://platform.example/api/deployments/brain%2Fa/customer-hosted/targets/target%2Fb/credentials',
    ])
    assert.equal(requests[0][1].method, 'GET')
    assert.equal(requests[0][1].body, undefined)
    assert.equal(requests[1][1].method, 'POST')
    assert.deepEqual(JSON.parse(requests[1][1].body), { confirm: true })
    for (const [url, init] of requests) {
      assert.equal(init.headers.Authorization, 'Bearer session-secret')
      assert.equal(init.credentials, 'omit')
      assert.equal(init.redirect, 'error')
      assert.equal(init.cache, 'no-store')
      assert.ok(!url.includes('session-secret') && !url.includes('?'))
    }
    assert.equal(authCalls.length, 2)
  } finally { globalThis.fetch = original }
})

test('failed downloads never read or render response bodies; unexpected HTML is not saved as credentials', async () => {
  const original = globalThis.fetch
  try {
    for (const status of [401, 403, 404, 409, 500]) {
      globalThis.fetch = async () => ({ ok: false, status, text: () => { throw new Error('Do not read credential response bodies') } })
      await assert.rejects(api.issueCustomerHostedCredentials('brain', 'target'), error => error.status === status && !error.message.includes('SECRET'))
    }
    globalThis.fetch = async () => new Response('<html>SECRET</html>', { headers: { 'Content-Type': 'text/html' } })
    await assert.rejects(api.issueCustomerHostedCredentials('brain', 'target'), /expected download file/)
    for (const error of [new Error('SECRET'), new PlatformApiError(403, 'SECRET'), new PlatformApiError(500, 'SECRET')]) {
      assert.ok(!api.customerHostedError(error).includes('SECRET'))
    }
  } finally { globalThis.fetch = original }
})

test('account/target cancellation during asynchronous authorization prevents the download fetch', async () => {
  const original = globalThis.fetch
  const controller = new AbortController()
  let fetched = false
  globalThis.fetch = async () => { fetched = true; throw new Error('Must not fetch') }
  authorize = async () => { controller.abort(); return { credentials: 'omit', headers: {} } }
  try {
    await assert.rejects(api.issueCustomerHostedCredentials('brain', 'target', controller.signal), { name: 'AbortError' })
    assert.equal(fetched, false)
  } finally { globalThis.fetch = original; authorize = async () => ({ credentials: 'omit', headers: { Authorization: 'Bearer session-secret' } }) }
})

test('cancellation while reading credential bytes rejects even a transport that returns after logout', async () => {
  const original = globalThis.fetch
  const controller = new AbortController()
  globalThis.fetch = async () => ({ ok: true, headers: new Headers({ 'Content-Type': 'text/plain' }),
    blob: async () => { controller.abort(); return new Blob(['SECRET']) } })
  try { await assert.rejects(api.issueCustomerHostedCredentials('brain', 'target', controller.signal), { name: 'AbortError' }) }
  finally { globalThis.fetch = original }
})

test('only real 401/403 API errors are treated as an authorization boundary', () => {
  assert.equal(api.customerHostedAccessDenied(new PlatformApiError(401, 'SECRET')), true)
  assert.equal(api.customerHostedAccessDenied(new PlatformApiError(403, 'SECRET')), true)
  assert.equal(api.customerHostedAccessDenied(new PlatformApiError(500, 'SECRET')), false)
  assert.equal(api.customerHostedAccessDenied(new Error('403 SECRET')), false)
})

test('existing version/image API helpers forward AbortSignal without changing their routes', async () => {
  const sharedSource = await readFile(new URL('../src/api/platformApi.ts', import.meta.url), 'utf8')
  const parsed = ts.createSourceFile('api.ts', sharedSource, ts.ScriptTarget.Latest, true)
  const names = ['fetchDeploymentVersions', 'fetchCompatibleDeploymentSourceArtifacts']
  const helpers = parsed.statements.filter(node => ts.isFunctionDeclaration(node) && names.includes(node.name?.text)).map(node => node.getText(parsed)).join('\n')
  const shared = {}
  const requests = []
  new Function('request', 'exports', ts.transpileModule(helpers, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } }).outputText)(
    async (...args) => { requests.push(args); return [] }, shared)
  const signal = new AbortController().signal
  await shared.fetchDeploymentVersions('brain', signal)
  await shared.fetchCompatibleDeploymentSourceArtifacts('brain/a', 'version/b', signal)
  assert.deepEqual(requests.map(([path]) => path), ['/api/deployments/brain/versions', '/api/deployments/brain%2Fa/versions/version%2Fb/compatible-source-artifacts'])
  assert.ok(requests.every(([, init]) => init.signal === signal))
})

test('query identities isolate actor/customer/authentication, Brain, target and selected version', () => {
  assert.notDeepEqual(api.customerHostedKeys.targets('actor/customer-a', 'brain'), api.customerHostedKeys.targets('actor/customer-b', 'brain'))
  assert.notDeepEqual(api.customerHostedKeys.targets('actor/token', 'brain'), api.customerHostedKeys.targets('actor/local', 'brain'))
  assert.notDeepEqual(api.customerHostedKeys.targets('actor', 'brain-a'), api.customerHostedKeys.targets('actor', 'brain-b'))
  assert.notDeepEqual(api.customerHostedKeys.target('actor', 'brain', 'one'), api.customerHostedKeys.target('actor', 'brain', 'two'))
  assert.notDeepEqual(api.customerHostedKeys.sources('actor', 'brain', 'v1'), api.customerHostedKeys.sources('actor', 'brain', 'v2'))
})

test('browser downloads use a short-lived object URL and fixed filenames, with no credential display/storage', () => {
  const originals = { document: globalThis.document, create: URL.createObjectURL, revoke: URL.revokeObjectURL, timeout: globalThis.setTimeout }
  const anchor = { click() { this.clicked = true }, remove() { this.removed = true } }
  const revoked = []
  const blob = new Blob(['SECRET-CREDENTIAL'])
  URL.createObjectURL = value => { assert.equal(value, blob); return 'blob:authorized-download' }
  URL.revokeObjectURL = value => revoked.push(value)
  globalThis.document = { createElement: tag => { assert.equal(tag, 'a'); return anchor }, body: { appendChild: value => assert.equal(value, anchor) } }
  globalThis.setTimeout = callback => { callback(); return 0 }
  try {
    api.saveCustomerHostedFile(blob, 'credentials')
    assert.equal(anchor.download, 'runtime-credentials.env')
    assert.equal(anchor.href, 'blob:authorized-download')
    assert.equal(anchor.clicked, true)
    assert.equal(anchor.removed, true)
    assert.deepEqual(revoked, ['blob:authorized-download'])
    assert.doesNotMatch(source, /localStorage|sessionStorage|console\.|window\.open/)
  } finally { globalThis.document = originals.document; URL.createObjectURL = originals.create; URL.revokeObjectURL = originals.revoke; globalThis.setTimeout = originals.timeout }
})
