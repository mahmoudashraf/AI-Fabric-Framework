import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {qualificationDocument} from './brain-journey.mjs';
import {digest} from './journey-api.mjs';
import {documentSecurityScope, probeDocumentIsolation} from './document-security-probe.mjs';

function fixture() {
  const runId = '12345678-0000-4000-8000-000000000000';
  const document = qualificationDocument(runId), content = Buffer.from(document.content, 'utf8');
  const sha256 = createHash('sha256').update(content).digest('hex');
  const source = {sourceId: 'source-unit-owned', datasetId: 'dataset-unit-owned', status: 'ACTIVE', activeVersion: 1, candidateVersion: 1};
  const release = {id: 'release-unit-owned', deploymentId: 'deployment-unit-owned', targetProfileId: 'dtp-self-hosted-staging',
    deploymentVersionId: 'version-unit-owned', status: 'APPLIED_VERIFIED', verificationStatus: 'PASSED', provisioningStatus: 'ACTIVE'};
  const checkpoint = {runId, verifiedRelease: release, activeDocument: {source},
    documentApproval: {sourceId: source.sourceId, sha256, planId: 'plan-unit-owned'}, steps: {
      brain: {state: 'CONFIRMED', result: {id: release.deploymentId, binding: {customerId: 'customer-unit-owner1'}}},
      'document-upload': {state: 'CONFIRMED', fingerprint: digest({releaseId: release.id, datasetId: source.datasetId, filename: document.filename, sha256}),
        result: {datasetId: source.datasetId, sha256, indexed: false}},
      'document-registration': {state: 'CONFIRMED', result: source},
      'document-index': {state: 'CONFIRMED', fingerprint: digest({sourceId: source.sourceId, releaseId: release.id, sha256}),
        result: {outcome: 'ACCEPTED', source}}
    }};
  const target = `/api/deployments/${release.deploymentId}/targets/${release.targetProfileId}/releases/${release.id}`;
  const documents = `${target}/document-knowledge`, sourcePath = `${documents}/sources/${source.sourceId}`;
  const context = {deploymentId: release.deploymentId, targetProfileId: release.targetProfileId, releaseId: release.id,
    versionId: release.deploymentVersionId, documentDatasetIds: [source.datasetId]};
  const before = {source, manifests: [{manifestId: 'manifest-unit-owned', sourceVersion: 1, state: 'ACTIVE', acceptedIndexWorkCount: 1}]};
  const preview = {source, planId: 'plan-unit-owned', chunkCount: 1, totalContentLength: content.length, chunksTruncated: false,
    chunks: [{sourceDocumentId: '11111111-1111-4111-8111-111111111111', chunkId: 'chunk-unit-owned', entityId: 'entity-unit-owned',
      chunkIndex: 0, chunkCount: 1, contentPreview: document.content, contentLength: content.length,
      contentFingerprint: sha256, truncated: false, warnings: [], pageNumber: null, extractionMethod: null}]};
  const result = {checkpoint, release, source, target, documents, sourcePath, context, before, preview, calls: [],
    owner: {Cookie: 'unit-owner1'}, foreign: {Cookie: 'unit-owner2'}, ownerCustomerId: 'customer-unit-owner1',
    foreignCustomerId: 'customer-unit-owner2', foreignBrainId: 'deployment-unit-owner2'};
  result.request = async (resource, options = {}) => {
    const actor = options.headers.Cookie === result.owner.Cookie ? 'owner1' : 'owner2';
    const call = {resource, ...options, actor, method: options.method ?? 'GET'}; result.calls.push(call);
    const changed = result.reply?.(call);
    if (changed) return changed;
    const reply = (value, status = 200) => ({response: {status}, value: structuredClone(value)});
    if (actor === 'owner2') {
      if (resource === `/api/deployments/${result.foreignBrainId}/draft`) return reply({deploymentId: result.foreignBrainId});
      return reply({message: 'Forbidden'}, 403);
    }
    if (resource === `/api/deployments/${release.deploymentId}/releases`) return reply([release]);
    if (resource === `${target}/context`) return reply(context);
    if (resource === `${documents}/uploads`) return reply({enabled: true});
    if (resource === sourcePath) return reply(result.before);
    if (resource === `${sourcePath}/preview`) return reply(result.preview);
    return reply(null, 404);
  };
  return result;
}

test('upload status uses the real Platform and runtime controller mappings, not an invented connector route', async () => {
  const platform = readFileSync(new URL('../../Platfrom/backend/src/main/java/com/ai/fabric/platform/backend/deployment/web/DeploymentDocumentKnowledgeController.java', import.meta.url), 'utf8');
  const runtime = readFileSync(new URL('../../ai-infrastructure-module/ai-fabric-runtime/src/main/java/com/ai/fabric/runtime/web/DocumentUploadController.java', import.meta.url), 'utf8');
  assert.match(platform, /@GetMapping\("\/uploads"\)\s+public ResponseEntity<JsonNode> uploadStatus\(/);
  assert.match(runtime, /@RequestMapping\("\/api\/documents\/uploads"\)/);
  assert.match(runtime, /@GetMapping\s+public DocumentUploadService\.Status status\(/);
  const f = fixture();
  await probeDocumentIsolation(f);
  assert.equal(f.calls.filter(call => call.method === 'GET' && call.resource === `${f.documents}/uploads`).length, 2);
  assert.ok(f.calls.every(call => call.resource !== `${f.documents}/connector`));
});

test('missing actual document proof is pending without any document requests', async () => {
  const f = fixture(); delete f.checkpoint.activeDocument;
  const result = await probeDocumentIsolation(f);
  assert.equal(result.status, 'PENDING'); assert.equal(result.documentRequestsSubmitted, false);
  assert.deepEqual(f.calls, []);
});

test('unverified releases and uncertain document writes cannot authorize probes or replays', async () => {
  for (const change of [
    f => { f.release.status = 'PRE_APPLY_BLOCKED'; },
    f => { f.source.status = 'INDEXING'; },
    f => { f.checkpoint.steps['document-upload'].state = 'PENDING'; },
    f => { f.checkpoint.steps['document-index'].state = 'PENDING'; },
    f => { delete f.checkpoint.documentApproval; }
  ]) {
    const f = fixture(); change(f);
    assert.equal((await probeDocumentIsolation(f)).status, 'PENDING');
    assert.deepEqual(f.calls, []);
  }
});

test('checkpoint ownership, exact source and confirmed payload scope must agree before requests', async () => {
  for (const change of [
    f => { f.checkpoint.steps.brain.result.binding.customerId = 'other-owner'; },
    f => { f.checkpoint.steps['document-registration'].result = {...f.source, sourceId: 'other-source'}; },
    f => { f.checkpoint.steps['document-upload'].result.sha256 = 'other-bytes'; },
    f => { f.checkpoint.steps['document-index'].fingerprint = 'other-release'; },
    f => { f.checkpoint.documentApproval.sourceId = 'other-source'; }
  ]) {
    const f = fixture(); change(f);
    await assert.rejects(probeDocumentIsolation(f));
    assert.deepEqual(f.calls, []);
  }
});

test('both real owners need different sessions and their own different known Brain', async () => {
  for (const change of [
    f => { f.foreignCustomerId = f.ownerCustomerId; },
    f => { f.foreign.Cookie = f.owner.Cookie; },
    f => { f.foreignBrainId = f.release.deploymentId; }
  ]) {
    const f = fixture(); change(f);
    await assert.rejects(probeDocumentIsolation(f)); assert.deepEqual(f.calls, []);
  }
});

test('same real release and source have strict owner positives before bounded foreign denials', async () => {
  const f = fixture(), result = await probeDocumentIsolation(f);
  assert.equal(result.status, 'PASS'); assert.equal(result.sourceUnchanged, true);
  assert.deepEqual(result.scope, {deploymentId: f.release.deploymentId, targetProfileId: f.release.targetProfileId,
    releaseId: f.release.id, originalDocumentReleaseId: f.release.id, versionId: f.release.deploymentVersionId, sourceId: f.source.sourceId,
    datasetId: f.source.datasetId, activeVersion: 1});
  const firstDenial = f.calls.findIndex(call => Array.isArray(call.expected));
  assert.equal(firstDenial, 6);
  assert.ok(f.calls.slice(0, firstDenial).every(call => call.method === 'GET' && call.expected === 200));
  const denials = f.calls.filter(call => Array.isArray(call.expected));
  assert.deepEqual(denials.map(call => [call.method, call.resource]), [
    ['GET', `${f.documents}/uploads`], ['GET', f.sourcePath], ['GET', `${f.sourcePath}/preview`],
    ['POST', `${f.documents}/uploads`], ['POST', `${f.sourcePath}/index`]
  ]);
  assert.ok(denials.every(call => call.actor === 'owner2'));
  for (const call of denials) assert.deepEqual(call.expected, [403, 404]);
  assert.equal(f.calls.filter(call => call.resource === `/api/deployments/${f.foreignBrainId}/draft` && call.expected === 200).length, 2);
  assert.equal(f.calls.filter(call => call.actor === 'owner1' && call.method !== 'GET').length, 0);
});

test('a later verified configuration release retains rather than rewrites the original document receipts', () => {
  const f = fixture();
  f.checkpoint.steps['original-release'] = {state: 'CONFIRMED', result: structuredClone(f.release)};
  f.checkpoint.verifiedRelease = {...f.release, id: 'later-release', deploymentVersionId: 'later-version'};
  const scope = documentSecurityScope(f.checkpoint, f.ownerCustomerId).scope;
  assert.equal(scope.releaseId, 'later-release');
  assert.equal(scope.originalDocumentReleaseId, f.release.id);
  f.checkpoint.steps['original-release'].result.targetProfileId = 'another-target';
  assert.throws(() => documentSecurityScope(f.checkpoint, f.ownerCustomerId));
});

test('forbidden writes use only the original confirmed upload payload and command keys', async () => {
  const f = fixture(), known = documentSecurityScope(f.checkpoint, f.ownerCustomerId);
  await probeDocumentIsolation(f);
  const posts = f.calls.filter(call => call.method === 'POST');
  assert.deepEqual(posts[0].body, known.uploadBody);
  assert.equal(posts[0].headers['Idempotency-Key'], `brain-${f.checkpoint.runId}-upload`);
  assert.equal(posts[1].headers['Idempotency-Key'], `brain-${f.checkpoint.runId}-index`);
  assert.equal(posts[1].body, undefined);
  for (const call of posts) assert.deepEqual(call.expected, [403, 404]);
});

test('same known document URLs returning owner 200 and foreign 404 establish non-disclosing denials', async () => {
  const f = fixture();
  f.reply = call => call.actor === 'owner2' && call.resource.startsWith(`${f.documents}/`)
    ? {response: {status: 404}, value: {message: 'Not found'}} : undefined;
  const result = await probeDocumentIsolation(f);
  assert.equal(result.status, 'PASS'); assert.equal(result.sourceUnchanged, true); assert.equal(result.previewUnchanged, true);
  const denials = result.checks.filter(call => call.actor === 'owner2' && call.resource.startsWith(`${f.documents}/`));
  assert.equal(denials.length, 5); assert.ok(denials.every(call => call.status === 404));
  for (const denial of denials.filter(call => call.method === 'GET')) {
    const ownerPositive = result.checks.findIndex(call => call.actor === 'owner1' && call.method === 'GET'
      && call.resource === denial.resource && call.status === 200);
    assert.ok(ownerPositive >= 0 && ownerPositive < result.checks.indexOf(denial));
  }
  assert.equal(result.checks.filter(call => call.actor === 'owner2' && call.status === 200).length, 2);
});

test('mixed 403 and 404 denials remain bounded to foreign requests', async () => {
  const f = fixture();
  f.reply = call => call.actor === 'owner2' && call.resource.startsWith(`${f.documents}/`) && call.method === 'GET'
    ? {response: {status: 404}, value: null} : undefined;
  const result = await probeDocumentIsolation(f);
  assert.equal(result.status, 'PASS');
  assert.deepEqual(result.checks.filter(call => call.actor === 'owner2' && call.resource.startsWith(`${f.documents}/`))
    .map(call => call.status), [404, 404, 404, 403, 403]);
});

test('expired auth, server errors and successful foreign reads stop all POST probes', async () => {
  for (const status of [200, 201, 401, 500, 502, 503]) {
    const f = fixture();
    f.reply = call => call.actor === 'owner2' && call.resource === `${f.documents}/uploads`
      ? {response: {status}, value: {}} : undefined;
    await assert.rejects(probeDocumentIsolation(f));
    assert.equal(f.calls.filter(call => call.method === 'POST').length, 0);
  }
});

test('unavailable owner paths or foreign own-Brain positives stop before any denied operation', async () => {
  for (const select of [
    (f, call) => call.actor === 'owner1' && call.resource === `${f.documents}/uploads`,
    (f, call) => call.actor === 'owner1' && call.resource === f.sourcePath,
    (f, call) => call.actor === 'owner1' && call.resource === `${f.sourcePath}/preview`,
    (f, call) => call.resource === `/api/deployments/${f.foreignBrainId}/draft`
  ]) {
    const f = fixture(); f.reply = call => select(f, call) ? {response: {status: 404}, value: null} : undefined;
    await assert.rejects(probeDocumentIsolation(f));
    assert.ok(f.calls.every(call => call.expected === 200));
  }
});

test('current target or source drift fails the exact owner positive checks without foreign writes', async () => {
  for (const change of [
    f => { f.context.targetProfileId = 'another-target'; },
    f => { f.before = {...f.before, source: {...f.source, sourceId: 'another-source'}}; }
  ]) {
    const f = fixture(); change(f);
    await assert.rejects(probeDocumentIsolation(f));
    assert.equal(f.calls.filter(call => Array.isArray(call.expected)).length, 0);
  }
});

test('an unexpected foreign upload success stops before index and does not submit another command', async () => {
  const f = fixture();
  f.reply = call => call.method === 'POST' ? {response: {status: 200}, value: {unexpected: true}} : undefined;
  await assert.rejects(probeDocumentIsolation(f));
  assert.equal(f.calls.filter(call => call.method === 'POST').length, 1);
  assert.equal(f.calls.some(call => call.resource === `${f.sourcePath}/index`), false);
});

test('foreign write authentication and server failures are not denials and are never retried', async () => {
  for (const status of [401, 500, 502, 503]) {
    const f = fixture();
    f.reply = call => call.method === 'POST' ? {response: {status}, value: null} : undefined;
    await assert.rejects(probeDocumentIsolation(f));
    assert.equal(f.calls.filter(call => call.method === 'POST').length, 1);
    assert.equal(f.calls.some(call => call.resource === `${f.sourcePath}/index`), false);
  }
});

test('source mutations after the negative probes cannot produce an isolation pass', async () => {
  const f = fixture(); let reads = 0;
  f.reply = call => call.actor === 'owner1' && call.resource === f.sourcePath && ++reads === 2
    ? {response: {status: 200}, value: {...f.before, source: {...f.source, activeVersion: 2}}} : undefined;
  await assert.rejects(probeDocumentIsolation(f), /Forbidden probes changed/);
});

test('fresh per-preview reader UUIDs do not imply mutation of the same actual source', async () => {
  const f = fixture(); let reads = 0;
  f.reply = call => {
    if (call.actor !== 'owner1' || call.resource !== `${f.sourcePath}/preview`) return undefined;
    const preview = structuredClone(f.preview);
    preview.chunks[0].sourceDocumentId = ++reads === 1
      ? '22222222-2222-4222-8222-222222222222' : '33333333-3333-4333-8333-333333333333';
    return {response: {status: 200}, value: preview};
  };
  const result = await probeDocumentIsolation(f);
  assert.equal(reads, 2); assert.equal(result.status, 'PASS'); assert.equal(result.sourceUnchanged, true);
  assert.equal(result.previewUnchanged, true);
  assert.deepEqual(result.previewVolatileFieldsExcluded, ['chunks[].sourceDocumentId']);
});

test('changed preview text fails even with fresh reader UUIDs and unchanged source, plan and content fingerprint', async () => {
  const f = fixture(); let reads = 0;
  f.reply = call => {
    if (call.actor !== 'owner1' || call.resource !== `${f.sourcePath}/preview` || ++reads !== 2) return undefined;
    const preview = structuredClone(f.preview);
    preview.chunks[0].sourceDocumentId = '44444444-4444-4444-8444-444444444444';
    preview.chunks[0].contentPreview = 'x'.repeat(preview.chunks[0].contentPreview.length);
    return {response: {status: 200}, value: preview};
  };
  await assert.rejects(probeDocumentIsolation(f), /Forbidden probes changed the actual document preview/);
});

test('stable plan, versions, chunk identities, hashes and metadata remain strict despite a fresh reader UUID', async () => {
  for (const change of [
    preview => { preview.planId = 'other-plan'; },
    preview => { preview.source.sourceId = 'other-source'; },
    preview => { preview.source.candidateVersion = 2; },
    preview => { preview.source.activeVersion = 2; },
    preview => { preview.chunks[0].chunkId = 'other-chunk'; },
    preview => { preview.chunks[0].entityId = 'other-entity'; },
    preview => { preview.chunks[0].contentFingerprint = 'other-fingerprint'; },
    preview => { preview.chunks[0].chunkIndex = 1; },
    preview => { preview.chunks[0].warnings = [{code: 'CHANGED_METADATA', field: 'policy', count: 1}]; },
    preview => { preview.chunks[0].metadata = {category: 'different'}; },
    preview => { preview.chunks[0].updatedAt = '2026-12-01T23:00:00Z'; }
  ]) {
    const f = fixture(); let reads = 0;
    f.reply = call => {
      if (call.actor !== 'owner1' || call.resource !== `${f.sourcePath}/preview` || ++reads !== 2) return undefined;
      const preview = structuredClone(f.preview);
      preview.chunks[0].sourceDocumentId = '55555555-5555-4555-8555-555555555555';
      change(preview);
      return {response: {status: 200}, value: preview};
    };
    await assert.rejects(probeDocumentIsolation(f), /Forbidden probes changed the actual document preview/);
  }
});
