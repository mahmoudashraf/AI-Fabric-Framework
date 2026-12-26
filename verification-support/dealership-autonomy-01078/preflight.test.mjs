import assert from 'node:assert/strict'
import test from 'node:test'
import { preflight, scope } from './preflight.mjs'

function fixture({ installationId = scope.installationId, runtime = scope.runtime, framework = '0.8.62', capable = false } = {}) {
  const seen = []
  const manifest = { installationId, assignmentRevision: 'test-assignment', manifestRevision: 'test-manifest',
    connection: { runtimeBaseUrl: runtime, mode: 'public-runtime-anonymous',
      routes: { conversationMessageUrlTemplate: '/api/chat/me/conversations/{conversationId}/messages' } },
    workspace: { experiencePack: { code: 'dealership', version: '1.1.0' } } }
  const fetchImpl = async (url, options) => {
    seen.push({ url, options })
    assert.equal(options.method, 'GET')
    assert.equal(options.redirect, 'error')
    assert.ok(!options.body)
    if (url === scope.page) return new Response(`<script data-installation="${installationId}"></script>`)
    if (String(url).includes('/manifest')) return Response.json(manifest)
    if (url === scope.runtime + '/actuator/health') return Response.json({ status: 'UP' })
    throw new Error('Unexpected request')
  }
  const release = { id: 'test-release', targetProfileId: scope.productionTarget, sourceArtifactId: 'test-artifact',
    status: 'APPLIED_VERIFIED', verificationStatus: 'PASSED', provisioningStatus: 'ACTIVE', createdAt: '2026-12-01T00:00:00Z' }
  const adminRead = async path => {
    const value = path.endsWith('/releases') ? [release] : path.endsWith('/draft')
      ? { id: 'test-draft', deploymentId: scope.deploymentId, providerConfig: {} }
      : [{ id: 'test-artifact', capabilityManifest: { aiFabricVersion: framework,
        capabilities: capable ? ['conversational-autonomy-v1'] : [] } }]
    return { status: 200, value }
  }
  return { fetchImpl, adminRead, seen }
}

test('public preflight performs GETs only and does not claim quality, funding or native SDK qualification', async () => {
  const f = fixture()
  const result = await preflight({ fetchImpl: f.fetchImpl })
  assert.equal(f.seen.length, 3)
  assert.equal(result.status, 'PUBLIC_HEALTH_CHECKED_RUNTIME_QUALIFICATION_PENDING')
  for (const key of ['qualityTestsRun', 'inferenceSubmitted', 'configurationChanged', 'budgetRead', 'newFundingGranted'])
    assert.equal(result[key], false)
})

test('an older published release is an upgrade prerequisite, not proof of autonomous support', async () => {
  const result = await preflight(fixture())
  assert.equal(result.status, 'UPGRADE_REQUIRED_BEFORE_AUTONOMY_QUALIFICATION')
  assert.equal(result.published.declaredFrameworkVersion, '0.8.62')
  assert.equal(result.published.nativeEmbeddedJarsVerified, false)
})

test('a declared capability is still not a native, budget or semantic quality pass', async () => {
  const result = await preflight(fixture({ framework: '0.8.72', capable: true }))
  assert.equal(result.status, 'CAPABILITY_ADVERTISED_NATIVE_BUDGET_AND_QUALITY_CHECKS_PENDING')
  assert.equal(result.qualityTestsRun, false)
})

test('changed installation fails before contacting a manifest or runtime', async () => {
  const f = fixture({ installationId: 'awi_pub_other' })
  await assert.rejects(preflight(f), /installation changed/)
  assert.equal(f.seen.length, 1)
})

test('changed runtime assignment fails before a health call to a different service', async () => {
  const f = fixture({ runtime: 'https://different.example.test' })
  await assert.rejects(preflight(f), /Runtime assignment changed/)
  assert.equal(f.seen.length, 2)
})

test('public projection cannot include authentication headers or credentials from the manifest', async () => {
  const f = fixture()
  const original = f.fetchImpl
  f.fetchImpl = async (url, options) => {
    const response = await original(url, options)
    if (String(url).includes('/manifest')) {
      const json = await response.json()
      json.connection.privateKey = 'SECRET-CANARY-NOT-FOR-REPORTS'
      json.connection.credentialBroker = { token: 'SECRET-CANARY-NOT-FOR-REPORTS' }
      return Response.json(json)
    }
    return response
  }
  assert.ok(!JSON.stringify(await preflight(f)).includes('SECRET-CANARY'))
})

test('an unhealthy runtime is not accepted as a ready preflight', async () => {
  const f = fixture()
  const original = f.fetchImpl
  f.fetchImpl = async (url, options) => url === scope.runtime + '/actuator/health'
    ? Response.json({ status: 'DOWN' }) : original(url, options)
  await assert.rejects(preflight(f), /Runtime must be healthy/)
})
