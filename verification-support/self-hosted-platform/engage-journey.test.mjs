import assert from 'node:assert/strict';
import {mkdtempSync, rmSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {BrainCheckpoints, qualificationDocument, TARGET} from './brain-journey.mjs';
import {engageCreateRequest, engageOrigin, engageShellPreview, qualifyEngage, requireEngageReadiness,
  publicDocumentProof, requirePublicEngageProjection, requireVerifiedEngageRelease, validateEngageTlsProfile} from './engage-journey.mjs';

const origin = 'https://company.localhost';
const catalogue = () => ({assetsReady: true,
  experiencePacks: [{code: 'generic-workspace', version: '1.0.0', enabled: true}],
  connectionProfiles: [{code: 'runtime-anonymous-direct', version: '1.0.0', enabled: true}],
  authenticationProfiles: [{code: 'none', version: '1.0.0', enabled: true}]});
const release = () => ({id: 'rel-11111111', deploymentId: 'dep-unit', targetProfileId: TARGET, sourceArtifactId: 'dsa-unit',
  status: 'APPLIED_VERIFIED', verificationStatus: 'PASSED', provisioningStatus: 'ACTIVE'});
const installation = () => ({installationId: `awi_pub_${'a'.repeat(32)}`, customerId: 'cus-unit', consumerId: 'engage-unit',
  deliveryMode: 'standalone', interactionPolicy: 'public', experiencePackCode: 'generic-workspace',
  connectionProfileCode: 'runtime-anonymous-direct', authProfileCode: 'none', appUrl: origin, allowedOrigins: [origin], status: 'DRAFT'});
const readiness = () => ({installationId: installation().installationId, consumerId: 'engage-unit', deploymentId: 'dep-unit',
  releaseId: release().id, assignmentRevision: 'assignment-unit', ready: true, runtimeBaseUrl: 'https://runtime.localhost',
  checks: ['ASSIGNMENT', 'ASSETS', 'APP_DOMAIN', 'APP_DELIVERY', 'RUNTIME_URL', 'ANONYMOUS_BOOTSTRAP', 'RUNTIME_CORS',
    'PUBLIC_TOKEN_KEY', 'PUBLIC_TOKEN_POLICY'].map(code => ({code, status: 'PASSED'}))});

test('standalone HTTPS origin and localhost shell preview remain distinct', () => {
  assert.equal(engageOrigin(origin).origin, origin);
  assert.equal(engageShellPreview().origin, 'http://localhost:19882');
  for (const value of ['http://company.localhost', 'https://company.localhost:19882', 'http://172.19.0.2:8080',
    'https://hosted.example.com', 'https://user:password@company.localhost', origin + '/path']) {
    assert.throws(() => engageOrigin(value), {code: 'ENGAGE_LOCAL_HTTPS_ORIGIN_REQUIRED'});
  }
  assert.throws(() => engageShellPreview('https://hosted.example.com'), {code: 'ENGAGE_LOCAL_PREVIEW_REQUIRED'});
});

test('generic Engage request does not request Desk or unsupported local identity adapters', () => {
  const request = engageCreateRequest(catalogue(), 'engage-unit', origin, '12345678-unit');
  assert.equal(request.deliveryMode, 'STANDALONE');
  assert.equal(request.appSlug, 'company');
  assert.equal(request.consumerId, 'engage-unit');
  assert.equal(request.experiencePackCode, 'generic-workspace');
  assert.equal(request.authProfileCode, 'none');
  assert.equal(request.interactionPolicy, 'PUBLIC');
  assert.deepEqual(request.allowedOrigins, []);
  assert.deepEqual(request.configuration.capabilities, {currentPage: false, handover: false});
});

test('Engage creation refuses missing or disabled actual catalogue profiles', () => {
  for (const field of ['experiencePacks', 'connectionProfiles', 'authenticationProfiles']) {
    const actual = catalogue(); actual[field][0].enabled = false;
    assert.throws(() => engageCreateRequest(actual, 'engage-unit', origin, '12345678-unit'), {code: 'ENGAGE_CATALOGUE_UNAVAILABLE'});
  }
});

test('Engage binding requires an exact genuinely verified owned release', () => {
  assert.equal(requireVerifiedEngageRelease(release(), 'dep-unit', 'dsa-unit').id, release().id);
  for (const change of [{deploymentId: 'dep-other'}, {targetProfileId: 'dtp-self-hosted-production'}, {sourceArtifactId: 'dsa-other'},
    {status: 'APPLIED_VERIFICATION_FAILED'}, {verificationStatus: 'FAILED'}, {provisioningStatus: 'QUEUED'}]) {
    assert.throws(() => requireVerifiedEngageRelease({...release(), ...change}, 'dep-unit', 'dsa-unit'), {code: 'ENGAGE_VERIFIED_RELEASE_REQUIRED'});
  }
});

test('pending TLS domain or delivery never qualifies as Engage readiness', () => {
  const actual = readiness(); actual.ready = false;
  actual.checks = actual.checks.map(check => check.code === 'APP_DELIVERY' ? {...check, status: 'BLOCKED', message: 'TLS profile pending'} : check);
  assert.throws(() => requireEngageReadiness(actual, installation(), release()), error =>
    error.code === 'ENGAGE_READINESS_BLOCKED' && error.message.includes('TLS profile pending'));
  assert.throws(() => requireEngageReadiness({...readiness(), checks: []}, installation(), release()), {code: 'ENGAGE_READINESS_BLOCKED'});
});

test('native internal HTTP addresses cannot replace browser-facing HTTPS runtime URLs', () => {
  for (const runtimeBaseUrl of ['http://localhost:19882', 'http://172.19.0.2:8080', 'https://172.19.0.2:8080']) {
    assert.throws(() => requireEngageReadiness({...readiness(), runtimeBaseUrl}, installation(), release()), {code: 'ENGAGE_HTTPS_RUNTIME_REQUIRED'});
  }
  assert.throws(() => requireEngageReadiness({...readiness(), releaseId: 'rel-22222222'}, installation(), release()), {code: 'ENGAGE_ASSIGNMENT_CHANGED'});
});

function publicProjection() {
  const asset = {url: 'https://api.localhost/api/public/ai-workspace/assets/unit.js', integrity: 'sha384-YWJj'};
  return {manifest: {schemaVersion: 'loomai-ai-workspace-installation-v2', installationId: installation().installationId,
    assignmentRevision: readiness().assignmentRevision, delivery: {mode: 'standalone', appUrl: origin}, authentication: {profileCode: 'none'},
    connection: {runtimeBaseUrl: readiness().runtimeBaseUrl, mode: 'public-runtime-anonymous', profileCode: 'runtime-anonymous-direct'},
    workspace: {asset: {...asset}, experiencePack: {...asset, code: 'generic-workspace'}}},
  bootstrap: {schemaVersion: 'loomai-ai-workspace-app-bootstrap-v1', installationId: installation().installationId,
    interactionPolicy: 'public', delivery: {mode: 'standalone', appUrl: origin}, installer: {...asset}}};
}

test('public bootstrap must match the exact verified assignment and app origin', () => {
  const projection = publicProjection();
  assert.doesNotThrow(() => requirePublicEngageProjection(projection.manifest, projection.bootstrap, installation(), readiness(), origin));
  projection.manifest.assignmentRevision = 'foreign-assignment';
  assert.throws(() => requirePublicEngageProjection(projection.manifest, projection.bootstrap, installation(), readiness(), origin),
    {code: 'ENGAGE_PUBLIC_PROJECTION_CHANGED'});
});

test('public browser assets cannot use native HTTP or omit actual integrity metadata', () => {
  for (const assetChange of [{url: 'http://172.19.0.2:19888/api/public/asset.js'}, {integrity: ''}]) {
    const projection = publicProjection(); Object.assign(projection.bootstrap.installer, assetChange);
    assert.throws(() => requirePublicEngageProjection(projection.manifest, projection.bootstrap, installation(), readiness(), origin),
      {code: 'ENGAGE_BROWSER_ASSETS_NOT_HTTPS'});
  }
});

async function withPrepareFixture(phase, verify) {
  const receipts = mkdtempSync(path.join(os.tmpdir(), 'engage-journey-unit-'));
  try {
    const checkpoints = new BrainCheckpoints(receipts, 'checkpoints.private.json');
    checkpoints.value.documentQualification = {status: 'PASS', sourceId: 'unit-fixture-only'};
    checkpoints.value.steps['company-grant'] = {state: 'CONFIRMED', result: {id: 'unchanged-unit-grant', credits: {totalTokens: 100000}}};
    const calls = [], app = installation(), currentReadiness = readiness();
    currentReadiness.ready = false;
    currentReadiness.checks.push({code: 'APP_DELIVERY', status: 'BLOCKED', message: 'Actual HTTPS delivery is pending'});
    let consumer;
    const owner = {request: async (resource, options = {}) => {
      calls.push({resource, ...options});
      if (resource === '/api/deployments/dep-unit/releases') return {value: [release()]};
      if (resource.endsWith('/ai-workspaces/connections')) {
        assert.equal(options.method, 'POST');
        consumer = {consumerId: app.consumerId, customerId: app.customerId, status: 'ACTIVE', boundDeploymentId: 'dep-unit',
          boundTargetProfileId: TARGET, boundReleaseId: release().id, bindingRevision: 1};
        return {value: consumer};
      }
      if (resource.endsWith('/consumers')) return {value: [consumer]};
      if (resource === '/api/platform/ai-workspaces/catalog') return {value: catalogue()};
      if (resource.endsWith('/ai-workspace-installations') && options.method === 'POST') return {value: {...app, configuration: options.body.configuration}};
      if (resource.endsWith('/readiness')) return {value: currentReadiness};
      if (resource.endsWith('/deployment-update/review')) return {value: {changedSections: ['Security'], unrelatedChanges: false}};
      if (resource.endsWith(`/${app.installationId}`)) return {value: app};
      assert.fail(`Unexpected Engage fixture request: ${resource}`);
    }};
    await verify({context: {owner, checkpoints, receipts, bootstrap: {customerId: 'cus-unit'}, engageOrigin: origin, engagePhase: phase},
      prepared: {brain: {id: 'dep-unit'}}, deployed: {source: {id: 'dsa-unit'}, release: release()}, calls, checkpoints});
  } finally { rmSync(receipts, {recursive: true, force: true}); }
}

test('Engage prepare creates normal owner resources but never applies publishes activates or touches grants', async () => {
  await withPrepareFixture('prepare', async fixture => {
    const before = structuredClone(fixture.checkpoints.value.steps['company-grant']);
    const result = await qualifyEngage(fixture.context, fixture.prepared, fixture.deployed);
    assert.equal(result.status, 'ENGAGE_PREPARED_NOT_ACTIVATED');
    assert.equal(result.readinessReady, false);
    assert.equal(result.releaseId, release().id);
    assert.deepEqual(fixture.checkpoints.value.steps['company-grant'], before);
    assert.ok(fixture.calls.every(call => !/\/apply\/|\/publish$|\/activate$|provider-usage|poc-chat/.test(call.resource)));
    assert.equal(fixture.calls.filter(call => call.resource.endsWith('/ai-workspaces/connections')).length, 1);
  });
});

test('Engage activation does not bypass pending HTTPS readiness', async () => {
  await withPrepareFixture('activate', async fixture => {
    await assert.rejects(qualifyEngage(fixture.context, fixture.prepared, fixture.deployed), {code: 'ENGAGE_READINESS_BLOCKED'});
    assert.equal(fixture.calls.some(call => call.resource.endsWith('/activate')), false);
    assert.equal(fixture.calls.some(call => /\/apply\/|poc-chat|provider-usage/.test(call.resource)), false);
  });
});

function boundTlsFixture() {
  const suffix = '172-19-0-2.sslip.io';
  const profile = {schemaVersion: 1, installationId: 'inner-unit', outerInstallationId: 'outer-unit',
    configured: true, serverUuid: 'server-unit', destinationUuid: 'destination-unit', suffix, appsDomain: `apps.${suffix}`,
    sans: [`*.${suffix}`, `*.apps.${suffix}`], spkiSha256: 'public-spki-unit', leafFingerprint256: 'public-leaf-unit',
    caFingerprint256: 'public-ca-unit', routeTlsVerified: false, publicDnsTlsVerified: false};
  const outer = {installationId: 'outer-unit'};
  const target = {id: TARGET, active: true, providerType: 'COOLIFY', providerConfig: {serverUuid: 'server-unit', destinationUuid: 'destination-unit'}};
  return {profile, outer, target};
}

test('sslip app namespace is exact and requires an installation-bound private TLS profile', () => {
  const fixture = boundTlsFixture();
  const policy = validateEngageTlsProfile(fixture.profile, fixture.outer, fixture.target);
  const appOrigin = `https://company.${policy.appsDomain}`;
  assert.equal(engageOrigin(appOrigin, policy).origin, appOrigin);
  assert.throws(() => engageOrigin(appOrigin), {code: 'ENGAGE_LOCAL_HTTPS_ORIGIN_REQUIRED'});
  for (const host of ['company.apps.8-8-8-8.sslip.io', `company.${policy.suffix}`, `nested.company.${policy.appsDomain}`]) {
    assert.throws(() => engageOrigin(`https://${host}`, policy), {code: 'ENGAGE_LOCAL_HTTPS_ORIGIN_REQUIRED'});
  }
});

test('TLS profile cannot be reused across outer installations or native target placement', () => {
  for (const mutate of [f => { f.profile.outerInstallationId = 'other-outer'; }, f => { f.profile.serverUuid = 'other-server'; },
    f => { f.profile.destinationUuid = 'other-destination'; }, f => { f.profile.appsDomain = 'apps.8-8-8-8.sslip.io'; },
    f => { f.profile.sans = ['*.sslip.io']; }, f => { f.profile.configured = false; }]) {
    const fixture = boundTlsFixture(); mutate(fixture);
    assert.throws(() => validateEngageTlsProfile(fixture.profile, fixture.outer, fixture.target),
      {code: 'ENGAGE_TLS_INSTALLATION_BINDING_REQUIRED'});
  }
});

test('prepared TLS receipt is not proof that route and public DNS TLS checks have passed', () => {
  const fixture = boundTlsFixture();
  const policy = validateEngageTlsProfile(fixture.profile, fixture.outer, fixture.target);
  const actual = {...readiness(), runtimeBaseUrl: `https://runtime.${policy.suffix}`};
  assert.throws(() => requireEngageReadiness(actual, installation(), release(), policy), {code: 'ENGAGE_TLS_PROFILE_PENDING'});
  fixture.profile.routeTlsVerified = true; fixture.profile.publicDnsTlsVerified = true;
  assert.doesNotThrow(() => requireEngageReadiness(actual, installation(), release(),
    validateEngageTlsProfile(fixture.profile, fixture.outer, fixture.target)));
});

test('public assets use only the bound TLS API origin, not another sslip host', () => {
  const fixture = boundTlsFixture(), policy = validateEngageTlsProfile(fixture.profile, fixture.outer, fixture.target);
  const projection = publicProjection(), appOrigin = `https://company.${policy.appsDomain}`;
  const actualReadiness = {...readiness(), runtimeBaseUrl: `https://runtime.${policy.suffix}`};
  projection.manifest.delivery.appUrl = appOrigin; projection.bootstrap.delivery.appUrl = appOrigin;
  projection.manifest.connection.runtimeBaseUrl = actualReadiness.runtimeBaseUrl;
  for (const asset of [projection.bootstrap.installer, projection.manifest.workspace.asset, projection.manifest.workspace.experiencePack]) {
    asset.url = `${policy.apiOrigin}/api/public/ai-workspace/assets/unit.js`;
  }
  assert.doesNotThrow(() => requirePublicEngageProjection(projection.manifest, projection.bootstrap, installation(), actualReadiness, appOrigin, policy));
  projection.bootstrap.installer.url = `https://unrelated.${policy.suffix}/asset.js`;
  assert.throws(() => requirePublicEngageProjection(projection.manifest, projection.bootstrap, installation(), actualReadiness, appOrigin, policy),
    {code: 'ENGAGE_BROWSER_ASSETS_NOT_HTTPS'});
});
import {createHash} from 'node:crypto';

function approvedSourceFixture() {
  const fixture = qualificationDocument('12345678-unit');
  const sha256 = createHash('sha256').update(fixture.content, 'utf8').digest('hex');
  const checkpoints = {documentQualification: {status: 'PASS', sourceId: 'source-unit', activeVersion: 1},
    documentApproval: {sourceId: 'source-unit', sha256, approvedAt: '2026-12-01T00:00:00Z', planId: 'plan-unit', preview: {planId: 'plan-unit'}},
    steps: {'document-upload': {state: 'CONFIRMED', result: {sha256, objectReference: 'mounted:unit-policy.txt'}}}};
  const detail = {source: {sourceId: 'source-unit', objectReference: 'mounted:unit-policy.txt', status: 'ACTIVE', activeVersion: 1,
    metadata: {publicationStatus: 'PUBLIC_APPROVED'}}};
  return {fixture, checkpoints, detail, scope: {brainId: 'dep-unit', targetProfileId: TARGET, releaseId: release().id}};
}

test('browser document proof uses actual public approval plus the matching approved uploaded index version', () => {
  const fixture = approvedSourceFixture();
  const proof = publicDocumentProof(fixture.checkpoints, fixture.detail, fixture.fixture, ['dep-unit', 'dep-unit', 'cus-unit'], fixture.scope);
  assert.equal(proof.status, 'PASS');
  assert.equal(proof.publicationStatus, 'PUBLIC_APPROVED');
  assert.equal(proof.indexedStatus, 'ACTIVE');
  assert.equal(proof.brainId, fixture.scope.brainId);
  assert.equal(proof.targetProfileId, TARGET);
  assert.equal(proof.releaseId, fixture.scope.releaseId);
  assert.equal(publicDocumentProof(fixture.checkpoints, fixture.detail, fixture.fixture, []).status, 'PENDING');
  assert.deepEqual(proof.expectedAnswerIncludes, [String(fixture.fixture.deposit), String(fixture.fixture.notice)]);
  assert.deepEqual(proof.expectedCitationIncludes, [fixture.fixture.code]);
  assert.deepEqual(proof.forbiddenVisibleValues, ['dep-unit', 'cus-unit']);
  delete fixture.detail.source.objectReference;
  fixture.detail.source.objectLocatorDigest = createHash('sha256').update('mounted:unit-policy.txt').digest('hex');
  assert.equal(publicDocumentProof(fixture.checkpoints, fixture.detail, fixture.fixture, [], fixture.scope).status, 'PASS');
  fixture.detail.source.objectLocatorDigest = 'different-object';
  assert.equal(publicDocumentProof(fixture.checkpoints, fixture.detail, fixture.fixture, [], fixture.scope).status, 'PENDING');
});

test('private POC success never fabricates public document approval or index evidence', () => {
  for (const mutate of [f => { delete f.detail.source.metadata.publicationStatus; }, f => { f.detail.source.activeVersion = 2; },
    f => { f.checkpoints.documentApproval.sha256 = 'different-upload'; }, f => { f.detail.source.objectReference = 'mounted:other.txt'; },
    f => { f.checkpoints.documentApproval.preview.planId = 'other-plan'; }]) {
    const fixture = approvedSourceFixture(); mutate(fixture);
    assert.equal(publicDocumentProof(fixture.checkpoints, fixture.detail, fixture.fixture, [], fixture.scope).status, 'PENDING');
  }
});

test('an immutable anonymous projection may approve only the exact fictional file and index version', () => {
  const f = approvedSourceFixture(); delete f.detail.source.metadata;
  const approval = {scope: 'SINGLE_FICTIONAL_LOCAL_QUALIFICATION_POLICY', releaseId: f.scope.releaseId,
    sourceId: f.detail.source.sourceId, activeVersion: 1, sha256: f.checkpoints.documentApproval.sha256};
  const compiled = {sources: [{id: 'approved-local-policy', enabled: true, adapterType: 'deployment-private-vector',
    datasetRef: 'document-knowledge', entityType: 'document', authModes: ['PUBLIC_RUNTIME_ANONYMOUS'],
    filters: {datasetId: 'document-knowledge', _aiDocumentSourceId: approval.sourceId, _aiDocumentSourceVersion: 1}}]};
  const proof = () => publicDocumentProof(f.checkpoints, f.detail, f.fixture, [], f.scope, {approval, compiled});
  assert.equal(proof().status, 'PASS');
  assert.equal(proof().approvalBasis, 'EXPLICIT_SINGLE_FIXTURE_APPROVAL_AND_IMMUTABLE_SOURCE_VERSION_FILTER');
  for (const mutate of [() => { compiled.sources[0].filters._aiDocumentSourceVersion = 2; },
    () => { compiled.sources[0].filters._aiDocumentSourceId = 'other'; },
    () => { approval.releaseId = 'other'; }, () => { approval.sha256 = 'other'; }]) {
    mutate(); assert.equal(proof().status, 'PENDING');
  }
});
