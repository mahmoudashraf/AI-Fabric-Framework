import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdtempSync, readFileSync, rmSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {BrainCheckpoints, TARGET} from './brain-journey.mjs';
import {privateWrite} from './journey-api.mjs';
import {adoptEngageUiReceipt, engageCreateRequest, qualifyEngage} from './engage-journey.mjs';

function fixture(t) {
  const receipts = mkdtempSync(path.join(os.tmpdir(), 'engage-ui-adoption-test-'));
  t.after(() => rmSync(receipts, {recursive: true, force: true}));
  const origin = 'https://company.localhost';
  const release = {id: 'rel-11111111', deploymentId: 'dep-unit', targetProfileId: TARGET, sourceArtifactId: 'dsa-unit',
    status: 'APPLIED_VERIFIED', verificationStatus: 'PASSED', provisioningStatus: 'ACTIVE'};
  const catalogue = {experiencePacks: [{code: 'generic-workspace', version: '1.0.0', enabled: true}],
    connectionProfiles: [{code: 'runtime-anonymous-direct', version: '1.0.0', enabled: true}],
    authenticationProfiles: [{code: 'none', version: '1.0.0', enabled: true}]};
  const connection = {consumerId: 'consumer-ui', customerId: 'customer-unit', boundDeploymentId: 'dep-unit',
    boundTargetProfileId: TARGET, boundReleaseId: release.id, status: 'ACTIVE', bindingRevision: 1};
  const createRequest = engageCreateRequest(catalogue, connection.consumerId, origin, '12345678-unit');
  createRequest.configuration.appearance = {accentColor: '#276a52', title: 'Actual owner UI appearance'};
  const installation = {installationId: 'app-ui-unit', customerId: 'customer-unit', consumerId: connection.consumerId,
    displayName: createRequest.displayName, appSlug: createRequest.appSlug, appUrl: origin, deliveryMode: 'standalone',
    interactionPolicy: 'public', experiencePackCode: 'generic-workspace', experiencePackVersion: '1.0.0',
    connectionProfileCode: 'runtime-anonymous-direct', connectionProfileVersion: '1.0.0', authProfileCode: 'none',
    authProfileVersion: '1.0.0', configuration: createRequest.configuration, allowedOrigins: [origin], status: 'DRAFT'};
  const report = {schemaVersion: 'loomai-local-engage-ui-create-v1', status: 'PASS', firstCreateUiVerified: true,
    activated: false, customerId: 'customer-unit', ownerActorId: 'owner@unit.test', brainId: 'dep-unit', targetProfileId: TARGET,
    apiOrigin: 'http://127.0.0.1:19888', appUrl: origin, appSlug: installation.appSlug, observedAt: '2026-12-01T22:40:00Z',
    checks: {baselineAppCount: 0, oneFormCreate: true, savedDraftReadBack: true, exactVerifiedConnection: true, ownSessionLoggedOut: true},
    connectionOrigin: 'UI_CREATED', createIdempotencyKey: 'actual-ui-key', releaseId: release.id,
    consumerId: connection.consumerId, installationId: installation.installationId, connection: structuredClone(connection),
    installation: structuredClone(installation), createRequest: structuredClone(createRequest)};
  const checkpoints = new BrainCheckpoints(receipts, 'checkpoints.private.json');
  checkpoints.value.documentQualification = {status: 'PASS', sourceId: 'document-unit'};
  const file = 'ui-receipt.private.json'; privateWrite(receipts, file, report);
  const f = {receipts, origin, release, catalogue, connection, installation, report, checkpoints, calls: []};
  f.context = {receipts, checkpoints, bootstrap: {customerId: report.customerId}, apiBase: report.apiOrigin,
    ownerActorId: report.ownerActorId, engageUiReceipt: path.join(receipts, file), engageOrigin: origin, engagePhase: 'prepare',
    owner: {request: async (resource, options = {}) => {
      f.calls.push({resource, method: options.method ?? 'GET'});
      if (resource === '/api/deployments/dep-unit/releases') return {value: [f.release]};
      if (resource.endsWith('/consumers')) return {value: [f.connection]};
      if (resource === '/api/platform/ai-workspaces/catalog') return {value: f.catalogue};
      if (resource.endsWith('/app-ui-unit')) return {value: f.installation};
      if (resource.endsWith('/readiness')) return {value: {installationId: f.installation.installationId,
        consumerId: f.connection.consumerId, deploymentId: 'dep-unit', releaseId: f.release.id, ready: false,
        assignmentRevision: 'actual-assignment', checks: [{code: 'RUNTIME_CORS', status: 'BLOCKED', message: 'Origin not published'}]}};
      if (resource.endsWith('/deployment-update/review')) return {value: {changedSections: ['Security'], unrelatedChanges: false}};
      assert.fail(`Unexpected adoption request: ${options.method ?? 'GET'} ${resource}`);
    }}};
  f.saveReport = () => privateWrite(receipts, file, f.report);
  return f;
}

test('adopts actual owner UI objects with only GETs and preserves their configuration', async t => {
  const f = fixture(t);
  const adopted = await adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]);
  assert.deepEqual(adopted.installation.configuration, f.report.installation.configuration);
  assert.equal(f.checkpoints.value.engageUiAdoption.evidenceOrigin, 'ACTUAL_CONSOLE_FIRST_CREATE');
  assert.equal(f.checkpoints.value.steps['engage-connection'], undefined);
  assert.equal(f.checkpoints.value.steps['engage-installation'], undefined);
  assert.ok(f.calls.every(call => call.method === 'GET'));
});

test('rejects incomplete foreign or wrong-owner UI receipts before any adoption API read', async t => {
  const f = fixture(t), original = structuredClone(f.report);
  for (const change of [{status: 'INCOMPLETE_NO_RETRY'}, {firstCreateUiVerified: false}, {activated: true},
    {customerId: 'foreign'}, {brainId: 'foreign'}, {targetProfileId: 'foreign'}, {ownerActorId: 'foreign@unit.test'},
    {apiOrigin: 'http://localhost:9999'}, {appUrl: 'https://foreign.localhost'}]) {
    f.report = {...original, ...change}; f.saveReport();
    await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_RECEIPT_INVALID'});
  }
  assert.equal(f.calls.length, 0);
});

test('rejects changed real UI configuration or moved consumer without writing', async t => {
  const f = fixture(t);
  f.installation.configuration = {appearance: {title: 'Unexpected replacement'}};
  await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_INSTALLATION_MOVED'});
  f.connection.boundReleaseId = 'rel-foreign';
  await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_CONNECTION_MOVED'});
  assert.ok(f.calls.every(call => call.method === 'GET'));
});

test('UI adoption cannot overwrite API-create checkpoints or unverified original release', async t => {
  const f = fixture(t);
  f.release.status = 'APPLIED_VERIFICATION_FAILED';
  await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_RELEASE_NOT_VERIFIED'});
  f.release.status = 'APPLIED_VERIFIED';
  f.checkpoints.value.steps['engage-installation'] = {state: 'CONFIRMED', result: {installationId: 'other'}};
  await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_ADOPTION_CONFLICT'});
});

test('Engage prepare consumes actual UI receipt without duplicate app or connection POSTs', async t => {
  const f = fixture(t);
  const result = await qualifyEngage(f.context, {brain: {id: 'dep-unit'}}, {release: f.release, source: {id: 'dsa-unit'}});
  assert.equal(result.status, 'ENGAGE_PREPARED_NOT_ACTIVATED');
  assert.equal(result.installationId, f.installation.installationId);
  assert.equal(result.blockers[0].code, 'RUNTIME_CORS');
  assert.deepEqual(f.calls.filter(call => call.method !== 'GET').map(call => call.resource),
    ['/api/platform/customers/customer-unit/ai-workspace-installations/app-ui-unit/deployment-update/review']);
  assert.equal(f.checkpoints.value.steps['engage-installation'], undefined);
});

function reconciledFixture(t) {
  const f = fixture(t), originalPath = f.context.engageUiReceipt;
  Object.assign(f.report, {status: 'INCOMPLETE_NO_RETRY', firstCreateUiVerified: false,
    failures: ['OWNER_LOGOUT_UNCONFIRMED'], checks: {baselineAppCount: 0},
    networkFailures: [{method: 'GET', path: '/api/deployments/dep-unit/desk', status: 403}],
    createResponse: structuredClone(f.installation), connectionResponse: structuredClone(f.connection)});
  f.report.createRequest.deliveryMode = 'standalone'; f.report.createRequest.interactionPolicy = 'public'; f.saveReport();
  const identities = Object.fromEntries(['customerId', 'ownerActorId', 'brainId', 'targetProfileId', 'releaseId',
    'installationId', 'consumerId', 'appUrl'].map(key => [key, f.report[key]]));
  const review = {customerId: f.report.customerId, installationId: f.report.installationId, consumerId: f.report.consumerId,
    deploymentId: f.report.brainId, targetProfileId: TARGET, releaseId: f.report.releaseId, unrelatedChanges: false};
  privateWrite(f.receipts, 'original-review.private.json', {...identities, review, status: 'EXISTING_APP_REVIEW_INCOMPLETE'});
  const priorReviewResult = path.join(f.receipts, 'original-review.private.json');
  const fileHash = file => createHash('sha256').update(readFileSync(file)).digest('hex');
  f.reconciliation = {schemaVersion: 'loomai-local-engage-ui-existing-review-v1',
    status: 'UI_CREATED_IDENTITY_RECONCILED_REVIEW_RETAINED', ...identities,
    existingUiCreatedIdentityVerified: true, firstCreateUiVerified: false, ownSessionLoggedOut: true,
    reviewNotRepeated: true, createdAgain: false, activated: false, published: false, applied: false,
    blockedRequests: [], pageErrors: [], httpFailures: f.report.networkFailures,
    originalUiResult: originalPath, originalUiResultSha256: fileHash(originalPath),
    priorReviewResult, priorReviewResultSha256: fileHash(priorReviewResult), installation: structuredClone(f.installation), review};
  f.context.engageUiReceipt = path.join(f.receipts, 'reconciled.private.json');
  f.saveReconciliation = () => privateWrite(f.receipts, 'reconciled.private.json', f.reconciliation);
  f.saveReconciliation();
  return f;
}

test('adopts separately reconciled actual UI identity while retaining incomplete wrapper and Desk warnings', async t => {
  const f = reconciledFixture(t);
  const result = await qualifyEngage(f.context, {brain: {id: 'dep-unit'}}, {release: f.release, source: {id: 'dsa-unit'}});
  assert.equal(result.installationId, f.installation.installationId);
  const evidence = f.checkpoints.value.engageUiAdoption;
  assert.equal(evidence.evidenceOrigin, 'ACTUAL_CONSOLE_CREATED_IDENTITY_RECONCILED');
  assert.equal(evidence.firstCreateUiVerified, false);
  assert.equal(evidence.originalWrapperStatus, 'INCOMPLETE_NO_RETRY');
  assert.deepEqual(evidence.originalWrapperFailures, ['OWNER_LOGOUT_UNCONFIRMED']);
  assert.equal(evidence.originalHttpWarnings[0].status, 403);
  assert.ok(f.calls.every(call => call.method === 'GET'), 'Existing UI CORS review must not be repeated');
  assert.equal(f.checkpoints.value.steps['engage-installation'], undefined);
  assert.equal(f.checkpoints.value.steps['engage-connection'], undefined);
});

test('reconciliation rejects changed originals unknown errors or a different actual app identity', async t => {
  const f = reconciledFixture(t), original = structuredClone(f.reconciliation);
  for (const change of [{originalUiResultSha256: 'changed'}, {priorReviewResultSha256: 'changed'},
    {installationId: 'foreign'}, {ownSessionLoggedOut: false}, {createdAgain: true},
    {httpFailures: [{method: 'POST', path: '/api/unknown', status: 500}]}]) {
    f.reconciliation = {...original, ...change}; f.saveReconciliation();
    await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_RECONCILIATION_INVALID'});
  }
  assert.equal(f.calls.length, 0);
});

test('an incomplete original create wrapper alone cannot be adopted as UI completion', async t => {
  const f = reconciledFixture(t); f.context.engageUiReceipt = f.reconciliation.originalUiResult;
  await assert.rejects(adoptEngageUiReceipt(f.context, 'dep-unit', f.origin, [f.release]), {code: 'ENGAGE_UI_RECEIPT_INVALID'});
  assert.equal(f.calls.length, 0);
});
