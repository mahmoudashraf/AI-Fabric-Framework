import assert from 'node:assert/strict';
import {closeSync, openSync, unlinkSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {Api, loadFixture, poll, privateWrite} from './journey-api.mjs';
import {BrainCheckpoints, documentJourney, JourneyBlocked, setupDocumentSource, TARGET} from './brain-journey.mjs';

function requireCondition(condition, code, message) {
  if (!condition) throw new JourneyBlocked(code, message);
}
const encoded = value => encodeURIComponent(value);
const read = async (owner, resource, options) => (await owner.request(resource, options)).value;
const verified = release => release?.status === 'APPLIED_VERIFIED'
  && release.verificationStatus === 'PASSED' && release.provisioningStatus === 'ACTIVE';

export function requireDocumentSetupEvidence(release, run, target, scope) {
  requireCondition(release?.id === scope.releaseId && release.deploymentId === scope.brainId
    && release.deploymentVersionId === scope.versionId && release.targetProfileId === TARGET
    && release.sourceArtifactId === scope.sourceArtifactId && release.provisioningStatus === 'ACTIVE',
  'DOCUMENT_SETUP_SCOPE_CHANGED', 'The current owned release must match the original confirmed apply, version, artifact and target.');
  requireCondition(target?.deploymentId === scope.brainId && target.releaseId === release.id
    && target.targetProfileId === TARGET && target.versionId === scope.versionId
    && target.releaseStatus === release.status && target.documentDatasetIds?.length === 1,
  'DOCUMENT_SETUP_CONTEXT_CHANGED', 'The normal owner context must resolve this exact release and its one document dataset.');
  requireCondition(run?.id === release.verificationRunId && run.deploymentId === scope.brainId
    && run.releaseId === release.id && run.deploymentVersionId === scope.versionId
    && ['POST_APPLY', 'MANUAL_RERUN'].includes(run.verificationType) && run.completedAt
    && Array.isArray(run.checks) && run.checks.length > 0
    && run.checks.every(check => ['PASSED', 'FAILED', 'SKIPPED'].includes(check.status)),
  'DOCUMENT_SETUP_VERIFICATION_CHANGED', 'Use the completed actual current post-apply verification for this release.');
  if (verified(release)) {
    requireCondition(run.status === 'PASSED' && run.checks.every(check => check.status !== 'FAILED'),
      'DOCUMENT_SETUP_VERIFICATION_CHANGED', 'The verified release must have an actual passing verification run.');
    return {alreadyVerified: true};
  }
  const failures = run.checks.filter(check => check.status === 'FAILED');
  const details = failures[0]?.details;
  requireCondition(release.status === 'APPLIED_VERIFICATION_FAILED' && release.verificationStatus === 'FAILED'
    && run.status === 'FAILED' && failures.length === 1 && failures[0].name === 'document_active_sources_ready'
    && details?.httpStatus === 200 && details.activeSourceCount === 0
    && Array.isArray(details.activeDatasetIds) && details.activeDatasetIds.length === 0
    && Array.isArray(details.expectedDatasetIds) && details.expectedDatasetIds.length === 1
    && details.expectedDatasetIds[0] === target.documentDatasetIds[0]
    && run.checks.some(check => check.name === 'document_source_connector_ready' && check.status === 'PASSED'),
  'DOCUMENT_SETUP_NOT_CONTENT_ONLY', 'First-document setup requires the sole actual failure to be an empty active document dataset with a ready connector.');
  return {alreadyVerified: false};
}

export async function firstDocumentSetup(context, {releaseId, phase = 'setup', answerCommand} = {}) {
  const {owner, checkpoints, receipts, timeoutMs = 300000} = context;
  requireCondition(['setup', 'qualify'].includes(phase), 'DOCUMENT_SETUP_PHASE_REQUIRED', 'Use setup or qualify.');
  requireCondition(!answerCommand || (phase === 'qualify' && /^[a-z0-9][a-z0-9-]{0,63}$/.test(answerCommand)),
    'ANSWER_COMMAND_INVALID', 'An explicit bounded answer command is supported only in qualify phase.');
  const steps = checkpoints.value.steps, brain = steps.brain?.result;
  const applied = Object.entries(steps).filter(([name, step]) => (name === 'release' || name.startsWith('release-'))
    && step.state === 'CONFIRMED' && step.result?.id === releaseId).map(([, step]) => step.result);
  requireCondition(steps.brain?.state === 'CONFIRMED' && applied.length === 1 && applied[0].deploymentId === brain.id,
    'DOCUMENT_SETUP_RECEIPT_REQUIRED', 'Name the exact release from this owner Brain\'s original confirmed apply receipt.');
  const original = applied[0], scope = {brainId: brain.id, releaseId, versionId: original.deploymentVersionId,
    sourceArtifactId: original.sourceArtifactId};
  const releasePath = `/api/deployments/${encoded(brain.id)}/releases`;
  const runsPath = `/api/deployments/${encoded(brain.id)}/verification-runs`;
  const releases = await read(owner, releasePath);
  const release = releases.find(candidate => candidate.id === releaseId);
  requireCondition(releases[0]?.id === releaseId, 'DOCUMENT_SETUP_RELEASE_SUPERSEDED', 'Only the latest exact owned release may receive this first-document setup.');
  const runs = await read(owner, runsPath);
  const run = runs.find(candidate => candidate.id === release?.verificationRunId);
  const target = await read(owner, `/api/deployments/${encoded(brain.id)}/targets/${TARGET}/releases/${encoded(releaseId)}/context`);
  const review = requireDocumentSetupEvidence(release, run, target, scope);
  if (phase === 'qualify') {
    requireCondition(review.alreadyVerified, 'DOCUMENT_POC_REQUIRES_VERIFIED_RELEASE', 'Complete real document indexing and passing verification before POC.');
    const documents = await documentJourney({...context, answerCommand}, {brain}, {release});
    return {status: 'DOCUMENTS_AND_POC_PASSED_NOT_ENGAGE', brainId: brain.id, targetProfileId: TARGET,
      releaseId, sourceId: documents.source.sourceId, receipts};
  }
  const proofKey = `first-document-setup-${releaseId}`;
  const proof = await checkpoints.once(proofKey, scope, async () => ({scope, release, verification: run, target,
    observedAt: new Date().toISOString(), lifecycleSubmitted: false}));
  if (!review.alreadyVerified) {
    const indexed = await setupDocumentSource(context, {brain}, {release});
    const recheck = await checkpoints.once(`first-document-recheck-${releaseId}`,
      {...scope, sourceId: indexed.source.sourceId, activeVersion: indexed.active.source.activeVersion},
      () => read(owner, `${runsPath}/recheck?${new URLSearchParams({releaseId})}`, {method: 'POST', timeoutMs: 180000}));
    requireCondition(recheck.deploymentId === brain.id && recheck.releaseId === releaseId
      && recheck.deploymentVersionId === scope.versionId && recheck.verificationType === 'MANUAL_RERUN'
      && recheck.status === 'PASSED' && recheck.checks.every(check => check.status !== 'FAILED'),
    'DOCUMENT_RECHECK_FAILED', 'The real owner verification recheck did not pass; its response is retained and no apply or recheck was repeated.');
    const actual = await poll(async () => {
      const observed = (await read(owner, releasePath)).find(candidate => candidate.id === releaseId);
      requireCondition(observed?.deploymentId === brain.id && observed.deploymentVersionId === scope.versionId
        && observed.sourceArtifactId === scope.sourceArtifactId && observed.targetProfileId === TARGET,
      'DOCUMENT_SETUP_SCOPE_CHANGED', 'The release identity changed during document verification.');
      checkpoints.value.releaseObservation = observed; checkpoints.save();
      requireCondition(observed.status !== 'APPLIED_VERIFICATION_FAILED', 'DOCUMENT_RECHECK_FAILED', 'The actual release remains verification-failed after recheck.');
      return observed;
    }, observed => verified(observed) && observed.verificationRunId === recheck.id,
    {timeoutMs, intervalMs: 2000, label: 'the same release to become actually applied and verified'});
    checkpoints.value.verifiedRelease = actual; checkpoints.save();
  } else {
    checkpoints.value.verifiedRelease = release; checkpoints.save();
  }
  return {status: 'DOCUMENT_SETUP_VERIFIED_NOT_POC', brainId: brain.id, targetProfileId: TARGET, releaseId,
    initialVerificationRunId: proof.verification.id, verificationRunId: checkpoints.value.verifiedRelease.verificationRunId, receipts};
}

export async function runFirstDocumentSetup(options) {
  process.umask(0o077);
  const state = path.resolve(options.state), receipts = path.join(state, 'brain-journey');
  const checkpoints = new BrainCheckpoints(receipts, 'checkpoints.private.json');
  const lock = path.join(receipts, '.running');
  const handle = openSync(lock, 'wx', 0o600); writeFileSync(handle, String(process.pid)); closeSync(handle);
  let owner;
  try {
    const fixture = loadFixture(state), apiBase = options.api ?? 'http://127.0.0.1:19888';
    assert.deepEqual(checkpoints.value.installation, {apiBase, customerId: fixture.bootstrap.customerId, ownerUserId: fixture.bootstrap.ownerUserId},
      'The original installation and owner receipts are required');
    owner = new Api(apiBase, {receiptDir: path.join(receipts, 'owner-api'), redactValues: [fixture.credentials.ownerPassword]});
    const installation = await read(owner, '/api/platform/installation');
    assert.ok(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL' && installation.setupRequired === false);
    const session = await owner.login(fixture.credentials.ownerEmail, fixture.credentials.ownerPassword, 'CUSTOMER_ADMIN');
    assert.equal(session.customerId, fixture.bootstrap.customerId);
    return await firstDocumentSetup({owner, checkpoints, receipts, timeoutMs: options.timeoutMs ?? 300000},
      {releaseId: options.release, phase: options.phase ?? 'setup', answerCommand: options['answer-command']});
  } catch (error) {
    const result = {status: 'BLOCKED', code: error instanceof JourneyBlocked ? error.code : 'ACTUAL_API_OR_ASSERTION_FAILURE',
      detail: error instanceof JourneyBlocked ? error.message : 'Inspect the retained private API responses; no mutation was replayed.', receipts};
    privateWrite(receipts, 'first-document-setup-block.private.json', result);
    return result;
  } finally {
    try { await owner?.logout(); } finally { unlinkSync(lock); }
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  const {values} = parseArgs({options: Object.fromEntries(['state', 'release', 'phase', 'answer-command', 'api', 'timeout-seconds'].map(name => [name, {type: 'string'}]))});
  assert.ok(values.state && path.isAbsolute(values.state), 'An absolute private installation state directory is required');
  assert.match(values.release ?? '', /^rel-[a-f0-9]{8}$/);
  const timeoutMs = Number(values['timeout-seconds'] ?? 300) * 1000;
  assert.ok(Number.isSafeInteger(timeoutMs) && timeoutMs >= 1000 && timeoutMs <= 900000);
  const result = await runFirstDocumentSetup({...values, timeoutMs});
  console.log(JSON.stringify(result));
  if (result.status === 'BLOCKED') process.exitCode = 2;
}
