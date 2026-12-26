import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdtempSync, rmSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {BrainCheckpoints, qualificationDocument, TARGET} from './brain-journey.mjs';
import {firstDocumentSetup, requireDocumentSetupEvidence} from './first-document-setup.mjs';

function fixture() {
  const scope = {brainId: 'dep-test', releaseId: 'rel-12345678', versionId: 'ver-test', sourceArtifactId: 'dsa-test'};
  const release = {id: scope.releaseId, deploymentId: scope.brainId, deploymentVersionId: scope.versionId,
    sourceArtifactId: scope.sourceArtifactId, targetProfileId: TARGET, status: 'APPLIED_VERIFICATION_FAILED',
    verificationStatus: 'FAILED', provisioningStatus: 'ACTIVE', verificationRunId: 'vrf-original'};
  const target = {deploymentId: scope.brainId, releaseId: scope.releaseId, targetProfileId: TARGET,
    versionId: scope.versionId, releaseStatus: release.status, documentDatasetIds: ['document-knowledge'], publicDocumentAudience: false};
  const run = {id: release.verificationRunId, deploymentId: scope.brainId, releaseId: scope.releaseId,
    deploymentVersionId: scope.versionId, verificationType: 'POST_APPLY', status: 'FAILED', completedAt: '2026-12-01T22:18:46Z',
    checks: [{name: 'runtime_identity_matches_expected', status: 'PASSED'}, {name: 'document_source_connector_ready', status: 'PASSED'},
      {name: 'document_active_sources_ready', status: 'FAILED', details: {httpStatus: 200, expectedDatasetIds: ['document-knowledge'], activeDatasetIds: [], activeSourceCount: 0}},
      {name: 'document_retrieval_evidence_ready', status: 'SKIPPED'}]};
  return {scope, release, run, target};
}

test('accepts only the actual empty document dataset failure without calling it verified', () => {
  const f = fixture();
  assert.deepEqual(requireDocumentSetupEvidence(f.release, f.run, f.target, f.scope), {alreadyVerified: false});
  assert.equal(f.release.status, 'APPLIED_VERIFICATION_FAILED');
  assert.equal(f.run.status, 'FAILED');
});

test('rejects foreign release version artifact target and context evidence', () => {
  for (const mutate of [f => { f.release.deploymentId = 'foreign'; }, f => { f.release.id = 'foreign'; },
    f => { f.release.deploymentVersionId = 'foreign'; }, f => { f.release.sourceArtifactId = 'foreign'; },
    f => { f.release.targetProfileId = 'foreign'; }, f => { f.target.versionId = 'foreign'; },
    f => { f.target.releaseId = 'foreign'; }, f => { f.target.targetProfileId = 'foreign'; },
    f => { f.target.documentDatasetIds.push('second'); }]) {
    const f = fixture(); mutate(f);
    assert.throws(() => requireDocumentSetupEvidence(f.release, f.run, f.target, f.scope), error => error.code.startsWith('DOCUMENT_SETUP_'));
  }
});

test('rejects stale incomplete or foreign verification results', () => {
  for (const mutate of [f => { f.run.id = 'old'; }, f => { f.run.releaseId = 'foreign'; },
    f => { f.run.deploymentId = 'foreign'; }, f => { f.run.deploymentVersionId = 'foreign'; },
    f => { f.run.verificationType = 'PRE_APPLY'; }, f => { f.run.completedAt = null; },
    f => { f.run.checks.push({name: 'unknown', status: 'RUNNING'}); }]) {
    const f = fixture(); mutate(f);
    assert.throws(() => requireDocumentSetupEvidence(f.release, f.run, f.target, f.scope), {code: 'DOCUMENT_SETUP_VERIFICATION_CHANGED'});
  }
});

test('rejects any non-content failure or connector HTTP error', () => {
  for (const mutate of [f => { f.run.checks.push({name: 'authority', status: 'FAILED'}); },
    f => { f.run.checks[1].status = 'FAILED'; }, f => { f.run.checks[2].name = 'authority'; },
    f => { f.run.checks[2].details.httpStatus = 503; }, f => { f.run.checks[2].details.activeSourceCount = 1; },
    f => { f.run.checks[2].details.expectedDatasetIds = ['other']; }, f => { f.release.provisioningStatus = 'PROVISIONING'; }]) {
    const f = fixture(); mutate(f);
    assert.throws(() => requireDocumentSetupEvidence(f.release, f.run, f.target, f.scope), error => error.code.startsWith('DOCUMENT_SETUP_'));
  }
});

function journeyFixture(t) {
  const f = fixture(), dir = mkdtempSync(path.join(os.tmpdir(), 'first-document-test-'));
  t.after(() => rmSync(dir, {recursive: true, force: true}));
  const checkpoints = new BrainCheckpoints(dir, 'checkpoints.private.json');
  checkpoints.value.steps.brain = {state: 'CONFIRMED', result: {id: f.scope.brainId}};
  checkpoints.value.steps['release-original'] = {state: 'CONFIRMED', result: structuredClone(f.release)};
  const policy = qualificationDocument(checkpoints.value.runId);
  const hash = createHash('sha256').update(policy.content).digest('hex');
  const source = {sourceId: 'source-test', datasetId: 'document-knowledge', status: 'ACTIVE', activeVersion: 1,
    objectLocatorDigest: 'actual-locator-digest', providerRevisionFingerprint: 'actual-provider-revision',
    connectorType: 'MOUNTED_FOLDER', connectorBindingRef: 'binding-test'};
  f.calls = []; f.runs = [f.run]; f.releases = [f.release]; f.source = source; f.policy = policy;
  const base = `/api/deployments/${f.scope.brainId}`, documents = `${base}/targets/${TARGET}/releases/${f.scope.releaseId}/document-knowledge`;
  f.context = {receipts: dir, checkpoints, timeoutMs: 1000, owner: {request: async (resource, options = {}) => {
    const method = options.method ?? 'GET'; f.calls.push({resource, method});
    if (method === 'GET' && resource === `${base}/releases`) return {value: f.releases};
    if (method === 'GET' && resource === `${base}/verification-runs`) return {value: f.runs};
    if (method === 'GET' && resource.endsWith('/context')) return {value: {...f.target, releaseStatus: f.release.status}};
    if (resource === `${documents}/uploads`) return {value: method === 'GET' ? {enabled: true} : {sha256: hash, indexed: false, objectReference: 'file-test'}};
    if (resource === `${documents}/discover`) return {value: {sources: [{objectReference: 'file-test'}]}};
    if (resource === `${documents}/sources` && method === 'POST') return {value: structuredClone(f.source)};
    if (resource === `${documents}/sources/source-test/preview`) return {value: {chunkCount: 1, planId: 'plan-test', chunks: [{contentPreview: policy.content}]}};
    if (resource === `${documents}/sources/source-test/index`) return {value: {sourceId: source.sourceId}};
    if (resource === `${documents}/sources/source-test`) return {value: {source: structuredClone(f.source)}};
    if (resource === `${base}/poc-chat/query`) {
      if (f.interruptAnswer) throw Error('query transport interrupted');
      return {value: f.answer ?? {success: true, conversationId: 'actual-new-answer', result: {success: true,
        answer: `The deposit is GBP ${policy.deposit} and cancellation notice is ${policy.notice} hours.`, sources: [{title: policy.code}]}}};
    }
    if (resource === `${base}/verification-runs/recheck?releaseId=${f.scope.releaseId}`) {
      const recheck = {...f.run, id: 'vrf-recheck', verificationType: 'MANUAL_RERUN', status: f.failRecheck ? 'FAILED' : 'PASSED',
        checks: f.failRecheck ? f.run.checks : f.run.checks.map(check => ({...check, status: 'PASSED'}))};
      f.runs.unshift(recheck);
      Object.assign(f.release, {status: f.failRecheck ? 'APPLIED_VERIFICATION_FAILED' : 'APPLIED_VERIFIED',
        verificationStatus: recheck.status, verificationRunId: recheck.id});
      return {value: recheck};
    }
    assert.fail(`Unexpected API call: ${method} ${resource}`);
  }}};
  return f;
}

test('setup uploads previews indexes and rechecks the same release but never applies or calls POC', async t => {
  const f = journeyFixture(t);
  const result = await firstDocumentSetup(f.context, {releaseId: f.scope.releaseId});
  assert.equal(result.status, 'DOCUMENT_SETUP_VERIFIED_NOT_POC');
  assert.equal(f.context.checkpoints.value.verifiedRelease.verificationRunId, 'vrf-recheck');
  const proof = f.context.checkpoints.value.steps[`first-document-setup-${f.scope.releaseId}`].result;
  assert.equal(proof.verification.id, 'vrf-original');
  assert.equal(proof.verification.status, 'FAILED');
  const writes = f.calls.filter(call => call.method === 'POST').map(call => call.resource);
  assert.equal(writes.length, 5);
  assert.ok(writes[3].endsWith('/index'));
  assert.ok(writes[4].includes('/verification-runs/recheck?releaseId='));
  assert.ok(f.calls.every(call => !/apply|poc-chat|grant|source-artifacts/.test(call.resource)));
});

test('actual failed recheck is retained and never promoted to verified or replayed', async t => {
  const f = journeyFixture(t); f.failRecheck = true;
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId}), {code: 'DOCUMENT_RECHECK_FAILED'});
  assert.equal(f.context.checkpoints.value.verifiedRelease, undefined);
  assert.equal(f.context.checkpoints.value.steps[`first-document-recheck-${f.scope.releaseId}`].result.status, 'FAILED');
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId}), {code: 'DOCUMENT_RECHECK_FAILED'});
  assert.equal(f.calls.filter(call => call.resource.includes('/recheck?')).length, 1);
});

test('qualify refuses an unverified release before any document or model write', async t => {
  const f = journeyFixture(t);
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId, phase: 'qualify'}), {code: 'DOCUMENT_POC_REQUIRES_VERIFIED_RELEASE'});
  assert.ok(f.calls.every(call => call.method === 'GET'));
});

test('a superseding release or missing confirmed apply receipt blocks all writes', async t => {
  const f = journeyFixture(t); f.releases.unshift({...f.release, id: 'rel-new'});
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId}), {code: 'DOCUMENT_SETUP_RELEASE_SUPERSEDED'});
  delete f.context.checkpoints.value.steps['release-original'];
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId}), {code: 'DOCUMENT_SETUP_RECEIPT_REQUIRED'});
  assert.ok(f.calls.every(call => call.method === 'GET'));
});

async function answerRetryFixture(t) {
  const f = journeyFixture(t);
  await firstDocumentSetup(f.context, {releaseId: f.scope.releaseId});
  const command = {brainId: f.scope.brainId, releaseId: f.scope.releaseId, sourceId: f.source.sourceId,
    question: `According to local company policy ${f.policy.code}, what is the refundable equipment deposit and the cancellation notice period? Cite the policy.`};
  const answer = {success: false, conversationId: 'original-failed-answer', result: {success: false,
    fallbackReason: 'PROVIDER_BUDGET_INTERRUPTED', metadata: {budgetInterruption: {budgetCode: 'LIMIT_EXCEEDED'}}}};
  await f.context.checkpoints.once('grounded-answer', command, async () => answer);
  f.calls = []; f.original = structuredClone(f.context.checkpoints.value.steps['grounded-answer']);
  return f;
}

test('explicit answer command makes one new query after real release/document reads without upload or reindex', async t => {
  const f = await answerRetryFixture(t);
  const options = {releaseId: f.scope.releaseId, phase: 'qualify', answerCommand: 'token-reservation-fix-1'};
  const result = await firstDocumentSetup(f.context, options);
  assert.equal(result.status, 'DOCUMENTS_AND_POC_PASSED_NOT_ENGAGE');
  assert.deepEqual(f.context.checkpoints.value.steps['grounded-answer'], f.original);
  assert.equal(f.context.checkpoints.value.steps['grounded-answer-token-reservation-fix-1'].result.conversationId, 'actual-new-answer');
  assert.equal(f.context.checkpoints.value.documentQualification.answerCheckpoint, 'grounded-answer-token-reservation-fix-1');
  assert.deepEqual(f.calls.filter(call => call.method !== 'GET').map(call => call.resource), [`/api/deployments/${f.scope.brainId}/poc-chat/query`]);
  await firstDocumentSetup(f.context, options);
  assert.equal(f.calls.filter(call => call.resource.endsWith('/poc-chat/query')).length, 1);
});

test('explicit answer command rejects changed original failed scope or non-budget failures', async t => {
  const f = await answerRetryFixture(t);
  const original = f.context.checkpoints.value.steps['grounded-answer'];
  original.fingerprint = 'different-release-source-or-question';
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId, phase: 'qualify', answerCommand: 'token-reservation-fix-1'}),
    {code: 'ANSWER_RETRY_SCOPE_CHANGED'});
  original.fingerprint = f.original.fingerprint;
  original.result.result.fallbackReason = 'OTHER_FAILURE';
  await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId, phase: 'qualify', answerCommand: 'token-reservation-fix-1'}),
    {code: 'ANSWER_RETRY_SCOPE_CHANGED'});
  assert.ok(f.calls.every(call => call.method === 'GET'));
});

test('explicit answer command refuses changed active document version locator or approved fixture', async t => {
  for (const mutate of [f => { f.source.activeVersion = 2; }, f => { f.source.objectLocatorDigest = 'foreign'; },
    f => { f.source.providerRevisionFingerprint = 'changed'; }, f => { f.source.datasetId = 'foreign'; },
    f => { f.source.connectorBindingRef = 'foreign'; }, f => { f.source.status = 'INDEXING'; },
    f => { f.context.checkpoints.value.documentApproval.sha256 = 'changed'; }]) {
    const f = await answerRetryFixture(t); mutate(f);
    await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId, phase: 'qualify', answerCommand: 'token-reservation-fix-1'}),
      error => ['ANSWER_RETRY_DOCUMENT_CHANGED', 'ANSWER_RETRY_DOCUMENT_RECEIPT_CHANGED'].includes(error.code));
    assert.ok(f.calls.every(call => call.method === 'GET'));
  }
});

test('new failed or uncertain answer attempts remain retained and are never automatically repeated', async t => {
  for (const interrupted of [false, true]) {
    const f = await answerRetryFixture(t), options = {releaseId: f.scope.releaseId, phase: 'qualify', answerCommand: 'token-reservation-fix-1'};
    f.answer = {success: false, result: {success: false}}; f.interruptAnswer = interrupted;
    await assert.rejects(firstDocumentSetup(f.context, options));
    await assert.rejects(firstDocumentSetup(f.context, options));
    assert.deepEqual(f.context.checkpoints.value.steps['grounded-answer'], f.original);
    assert.equal(f.calls.filter(call => call.resource.endsWith('/poc-chat/query')).length, 1);
    assert.equal(f.context.checkpoints.value.documentQualification, undefined);
    assert.equal(f.context.checkpoints.value.steps['grounded-answer-token-reservation-fix-1'].state, interrupted ? 'PENDING' : 'CONFIRMED');
  }
});

test('answer commands are bounded and supported only for explicit qualification', async t => {
  const f = journeyFixture(t);
  for (const options of [{phase: 'setup', answerCommand: 'token-reservation-fix-1'},
    {phase: 'qualify', answerCommand: '../repeat'}, {phase: 'qualify', answerCommand: 'a'.repeat(65)}]) {
    await assert.rejects(firstDocumentSetup(f.context, {releaseId: f.scope.releaseId, ...options}), {code: 'ANSWER_COMMAND_INVALID'});
  }
  assert.equal(f.calls.length, 0);
});
