import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { pathToFileURL } from 'node:url'
import { parseArgs } from 'node:util'

export const scope = Object.freeze({
  page: 'https://loomai.pro/demos/dealership-ai',
  origin: 'https://loomai.pro',
  installationId: 'awi_pub_53199a05a3e82c788c2dc84f8009925f',
  deploymentId: 'dep-3c4dbe4f',
  runtime: 'https://dep-3c4dbe4f.46.225.162.106.sslip.io',
  productionTarget: 'dtp-coolify-production-behavior',
  stagingTarget: 'dtp-coolify-staging-behavior',
})

export async function preflight({ fetchImpl = fetch, adminRead, now = () => new Date().toISOString() } = {}) {
  const requests = []
  async function get(url, origin) {
    const response = await fetchImpl(url, { method: 'GET', redirect: 'error',
      headers: origin ? { Origin: origin } : {}, signal: AbortSignal.timeout(25000) })
    requests.push({ method: 'GET', url, status: response.status })
    assert.equal(response.status, 200, `Read-only preflight failed: ${url}`)
    return response
  }
  const page = await get(scope.page)
  const html = await page.text()
  const ids = [...new Set(html.match(/awi_pub_[a-z0-9]+/g) ?? [])]
  assert.deepEqual(ids, [scope.installationId], 'Public installation changed; review the scope before continuing')
  const manifest = await (await get(`https://api.loomai.pro/api/public/ai-workspace/installations/${scope.installationId}/manifest`, scope.origin)).json()
  assert.equal(manifest.installationId, scope.installationId)
  assert.equal(manifest.connection?.runtimeBaseUrl, scope.runtime, 'Runtime assignment changed; do not silently test another Brain')
  assert.equal(manifest.connection.mode, 'public-runtime-anonymous')
  assert.ok(manifest.connection.routes?.conversationMessageUrlTemplate, 'Canonical conversation route is required')
  const health = await (await get(new URL('/actuator/health', scope.runtime).href)).json()
  assert.equal(health.status, 'UP', 'Runtime must be healthy before qualification preparation')
  const report = {
    schemaVersion: 'loomai-dealership-autonomy-readonly-preflight-v1', observedAt: now(),
    status: 'PUBLIC_HEALTH_CHECKED_RUNTIME_QUALIFICATION_PENDING',
    scope: { ...scope }, requests, runtimeHealth: health.status,
    assignmentRevision: manifest.assignmentRevision, manifestRevision: manifest.manifestRevision,
    connectionMode: manifest.connection.mode,
    canonicalMessageRoute: manifest.connection.routes.conversationMessageUrlTemplate,
    experiencePack: { code: manifest.workspace?.experiencePack?.code, version: manifest.workspace?.experiencePack?.version },
    qualityTestsRun: false, inferenceSubmitted: false, configurationChanged: false,
    budgetRead: false, newFundingGranted: false,
  }
  if (adminRead) {
    const read = async path => {
      const response = await adminRead(path)
      assert.equal(response.status, 200)
      requests.push({ method: 'GET', platformPath: path, status: response.status })
      return response.value
    }
    const releases = await read(`/api/deployments/${scope.deploymentId}/releases`)
    const artifacts = await read('/api/deployment-provider/source-artifacts')
    const draft = await read(`/api/deployments/${scope.deploymentId}/draft`)
    assert.equal(draft.deploymentId, scope.deploymentId)
    const newest = target => releases.filter(row => row.targetProfileId === target
      && row.status === 'APPLIED_VERIFIED' && row.verificationStatus === 'PASSED' && row.provisioningStatus === 'ACTIVE')
      .sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt))[0]
    const release = newest(scope.productionTarget)
    assert.ok(release, 'A verified production release is required')
    const artifact = artifacts.find(row => row.id === release.sourceArtifactId)
    assert.ok(artifact, 'The release artifact must be inspectable')
    const capabilities = artifact.capabilityManifest?.capabilities ?? []
    const projected = row => row ? Object.fromEntries(['id', 'deploymentVersionId', 'targetProfileId', 'sourceArtifactId',
      'status', 'verificationStatus', 'provisioningStatus', 'createdAt'].map(key => [key, row[key]])) : null
    report.published = {
      production: projected(release), staging: projected(newest(scope.stagingTarget)),
      sourceArtifactId: artifact.id, imageReference: artifact.imageReference, imageDigest: artifact.imageDigest,
      sourceCommit: artifact.gitCommitSha, declaredFrameworkVersion: artifact.capabilityManifest?.aiFabricVersion,
      conversationalAutonomyAdvertised: capabilities.includes('conversational-autonomy-v1'),
      nativeEmbeddedJarsVerified: false,
    }
    report.draft = { id: draft.id, revisionNumber: draft.revisionNumber,
      hasExplicitConversationalAutonomy: Object.hasOwn(draft.providerConfig ?? {}, 'conversationalAutonomy') }
    report.status = report.published.conversationalAutonomyAdvertised
      ? 'CAPABILITY_ADVERTISED_NATIVE_BUDGET_AND_QUALITY_CHECKS_PENDING'
      : 'UPGRADE_REQUIRED_BEFORE_AUTONOMY_QUALIFICATION'
  }
  return report
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const { values } = parseArgs({ options: { 'operator-module': { type: 'string' }, out: { type: 'string' } } })
  let adminRead
  if (values['operator-module']) {
    const operations = await import(pathToFileURL(values['operator-module']).href)
    adminRead = path => operations.platform('production', path, { method: 'GET' })
  }
  const result = await preflight({ adminRead })
  if (values.out) writeFileSync(values.out, JSON.stringify(result, null, 2) + '\n', { flag: 'wx', mode: 0o600 })
  console.log(JSON.stringify(result, null, 2))
}
