import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {qualificationDocument} from './brain-journey.mjs';
import {digest} from './journey-api.mjs';

const endpoint = value => encodeURIComponent(value);
const FOREIGN_DOCUMENT_DENIALS = Object.freeze([403, 404]);
const pending = code => ({status: 'PENDING', code, reason: 'Wait for confirmed document upload, indexing and activeDocument on the actual verified owner release.',
  documentRequestsSubmitted: false});

export function documentSecurityScope(checkpoint, ownerCustomerId) {
  const active = checkpoint?.activeDocument?.source;
  if (!active || active.status !== 'ACTIVE' || !(active.activeVersion >= 1)) return pending('ACTIVE_DOCUMENT_REQUIRED');
  const release = checkpoint.verifiedRelease;
  if (!release || release.status !== 'APPLIED_VERIFIED' || release.verificationStatus !== 'PASSED'
    || release.provisioningStatus !== 'ACTIVE') return pending('VERIFIED_DOCUMENT_RELEASE_REQUIRED');
  const steps = checkpoint.steps ?? {};
  if (['brain', 'document-upload', 'document-registration', 'document-index'].some(name => steps[name]?.state !== 'CONFIRMED')
    || !checkpoint.documentApproval) return pending('CONFIRMED_DOCUMENT_RECEIPTS_REQUIRED');

  const brain = steps.brain.result, upload = steps['document-upload'].result, registered = steps['document-registration'].result;
  assert.equal(brain.binding?.customerId, ownerCustomerId, 'Document proof belongs to another workspace');
  assert.equal(release.deploymentId, brain.id, 'Document proof deployment changed');
  for (const id of [brain.id, release.id, release.targetProfileId, active.sourceId, active.datasetId, checkpoint.runId]) {
    assert.ok(typeof id === 'string' && id.length > 0, 'Exact recorded document identifiers are required');
  }
  assert.equal(registered.sourceId, active.sourceId, 'Active source differs from the confirmed registration');
  assert.equal(registered.datasetId, active.datasetId);
  assert.equal(upload.datasetId, active.datasetId);
  assert.equal(checkpoint.documentApproval.sourceId, active.sourceId);
  assert.ok(!active.failureCode, 'Document indexing has a recorded failure');

  const fixture = qualificationDocument(checkpoint.runId), content = Buffer.from(fixture.content, 'utf8');
  const sha256 = createHash('sha256').update(content).digest('hex');
  assert.equal(upload.sha256, sha256, 'Confirmed upload bytes changed');
  assert.equal(checkpoint.documentApproval.sha256, sha256);
  assert.equal(upload.indexed, false, 'The original upload receipt must not claim indexing');
  const originalReleases = new Map([release, ...Object.values(steps).filter(step => step.state === 'CONFIRMED').map(step => step.result)]
    .filter(row => typeof row?.id === 'string' && row.deploymentId === brain.id && row.targetProfileId === release.targetProfileId)
    .map(row => [row.id, row]));
  const origins = [...originalReleases.values()].filter(row => steps['document-upload'].fingerprint
    === digest({releaseId: row.id, datasetId: active.datasetId, filename: fixture.filename, sha256})
    && steps['document-index'].fingerprint === digest({sourceId: active.sourceId, releaseId: row.id, sha256}));
  assert.equal(origins.length, 1, 'Preserve the exact original upload/index release receipts across later configuration updates');
  assert.equal(steps['document-index'].result?.source?.sourceId, active.sourceId);

  return {status: 'READY', scope: {deploymentId: brain.id, targetProfileId: release.targetProfileId, releaseId: release.id,
    originalDocumentReleaseId: origins[0].id,
    versionId: release.deploymentVersionId, sourceId: active.sourceId, datasetId: active.datasetId, activeVersion: active.activeVersion},
  uploadBody: {datasetId: active.datasetId, filename: fixture.filename, contentBase64: content.toString('base64')},
  uploadKey: `brain-${checkpoint.runId}-upload`, indexKey: `brain-${checkpoint.runId}-index`,
  approvalPlanId: checkpoint.documentApproval.planId};
}

function sourceSnapshot(detail) {
  assert.ok(Array.isArray(detail.manifests), 'Actual source manifests are required to check for side effects');
  return {sourceId: detail.source.sourceId, datasetId: detail.source.datasetId, status: detail.source.status,
    candidateVersion: detail.source.candidateVersion, activeVersion: detail.source.activeVersion, manifests: detail.manifests};
}

function previewSnapshot(preview) {
  assert.ok(Array.isArray(preview.chunks), 'Actual preview contents are required to check for side effects');
  return {sourceId: preview.source.sourceId, datasetId: preview.source.datasetId,
    candidateVersion: preview.source.candidateVersion, activeVersion: preview.source.activeVersion, planId: preview.planId,
    chunkCount: preview.chunkCount, totalContentLength: preview.totalContentLength, chunksTruncated: preview.chunksTruncated,
    chunks: preview.chunks.map(chunk => {
      // Native before/after evidence shows this reader-generated UUID changes on each preview, unlike chunk/entity IDs.
      const stable = {...chunk};
      delete stable.sourceDocumentId;
      return stable;
    })};
}

export async function probeDocumentIsolation({checkpoint, request, owner, foreign, ownerCustomerId, foreignCustomerId, foreignBrainId}) {
  const proof = documentSecurityScope(checkpoint, ownerCustomerId);
  if (proof.status !== 'READY') return proof;
  const {scope} = proof;
  assert.ok(foreignCustomerId && ownerCustomerId && foreignCustomerId !== ownerCustomerId, 'Two actual distinct owners are required');
  assert.ok(foreignBrainId && foreignBrainId !== scope.deploymentId, 'The second owner needs its own known-real Brain');
  assert.ok(owner.Cookie && foreign.Cookie && owner.Cookie !== foreign.Cookie, 'Separate authenticated owner sessions are required');
  const target = `/api/deployments/${endpoint(scope.deploymentId)}/targets/${endpoint(scope.targetProfileId)}/releases/${endpoint(scope.releaseId)}`;
  const documents = `${target}/document-knowledge`, source = `${documents}/sources/${endpoint(scope.sourceId)}`;
  const ownBrain = `/api/deployments/${endpoint(foreignBrainId)}/draft`;
  const checks = [];
  async function checked(resource, actor, expected, options = {}) {
    const allowed = Array.isArray(expected) ? expected : [expected];
    if (Array.isArray(expected)) {
      assert.ok(actor === foreign, 'Only foreign document requests may accept a bounded denial pair');
      assert.deepEqual(expected, FOREIGN_DOCUMENT_DENIALS, 'Only 403 or 404 may establish a foreign document denial');
    }
    const result = await request(resource, {...options, headers: {...actor, ...options.headers}, expected});
    assert.ok(allowed.includes(result.response.status), 'Owner positives require 200; only 403/404 deny a known-real foreign document');
    checks.push({method: options.method ?? 'GET', resource, status: result.response.status, actor: actor === owner ? 'owner1' : 'owner2'});
    return result.value;
  }

  // Positive reads bind every denial to the same real deployment, target, release and indexed source.
  const releases = await checked(`/api/deployments/${endpoint(scope.deploymentId)}/releases`, owner, 200);
  const release = releases.find(item => item.id === scope.releaseId);
  assert.ok(release && release.deploymentId === scope.deploymentId && release.targetProfileId === scope.targetProfileId
    && release.deploymentVersionId === scope.versionId && release.status === 'APPLIED_VERIFIED'
    && release.verificationStatus === 'PASSED' && release.provisioningStatus === 'ACTIVE', 'Exact owner release is no longer verified');
  assert.ok(releases.some(row => row.id === scope.originalDocumentReleaseId && row.deploymentId === scope.deploymentId
    && row.targetProfileId === scope.targetProfileId && row.verificationStatus === 'PASSED'), 'Original document release lineage is no longer proven');
  const context = await checked(`${target}/context`, owner, 200);
  assert.equal(context.deploymentId, scope.deploymentId); assert.equal(context.targetProfileId, scope.targetProfileId);
  assert.equal(context.releaseId, scope.releaseId); assert.equal(context.versionId, scope.versionId);
  assert.ok(context.documentDatasetIds.includes(scope.datasetId));
  assert.equal((await checked(`${documents}/uploads`, owner, 200)).enabled, true);
  const before = await checked(source, owner, 200);
  assert.equal(before.source.sourceId, scope.sourceId); assert.equal(before.source.datasetId, scope.datasetId);
  assert.equal(before.source.status, 'ACTIVE'); assert.equal(before.source.activeVersion, scope.activeVersion);
  const beforeSnapshot = sourceSnapshot(before);
  const preview = await checked(`${source}/preview`, owner, 200);
  assert.equal(preview.source.sourceId, scope.sourceId); assert.equal(preview.source.datasetId, scope.datasetId);
  assert.equal(preview.source.candidateVersion, before.source.candidateVersion);
  assert.equal(preview.source.activeVersion, scope.activeVersion);
  assert.equal(preview.planId, proof.approvalPlanId); assert.ok(preview.chunkCount > 0);
  const beforePreview = previewSnapshot(preview);
  assert.equal((await checked(ownBrain, foreign, 200)).deploymentId, foreignBrainId);

  // Non-disclosing 404 is valid only after the exact owner paths and recorded write receipts establish the real resource.
  for (const resource of [`${documents}/uploads`, source, `${source}/preview`]) await checked(resource, foreign, FOREIGN_DOCUMENT_DENIALS);
  // Never submit fresh owner writes or fresh command keys. Stop before either POST if a read denial fails.
  await checked(`${documents}/uploads`, foreign, FOREIGN_DOCUMENT_DENIALS, {method: 'POST', body: proof.uploadBody,
    headers: {'Idempotency-Key': proof.uploadKey}});
  await checked(`${source}/index`, foreign, FOREIGN_DOCUMENT_DENIALS, {method: 'POST', headers: {'Idempotency-Key': proof.indexKey}});
  const after = await checked(source, owner, 200);
  assert.deepEqual(sourceSnapshot(after), beforeSnapshot, 'Forbidden probes changed the actual indexed source');
  assert.deepEqual(previewSnapshot(await checked(`${source}/preview`, owner, 200)), beforePreview,
    'Forbidden probes changed the actual document preview contents');
  assert.equal((await checked(ownBrain, foreign, 200)).deploymentId, foreignBrainId);
  return {status: 'PASS', scope, checks, sourceUnchanged: true, previewUnchanged: true, newOwnerWritesSubmitted: false,
    previewVolatileFieldsExcluded: ['chunks[].sourceDocumentId'],
    writeProbePolicy: 'KNOWN_REAL_403_OR_404_WITH_ALREADY_CONFIRMED_COMMAND_KEYS'};
}
