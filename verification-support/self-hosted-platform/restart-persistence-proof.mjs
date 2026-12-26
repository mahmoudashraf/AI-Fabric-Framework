import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import path from 'node:path';
import {parseEnv} from 'node:util';
import {ownedLab} from '../../infra/self-hosted/lab/owned.mjs';
import {Api, digest, loadFixture, privateJson, privateWrite} from './journey-api.mjs';

const [state, phase] = process.argv.slice(2);
assert.ok(path.isAbsolute(state ?? '') && ['before', 'after'].includes(phase));
const lab = ownedLab(state), fixture = loadFixture(state);
const env = parseEnv(lab.exec('cat', '/var/lib/loomai-install/state/backend.env'));
const keys = Object.fromEntries(Object.entries(env).filter(([key]) => /KEY|TOKEN|PASSWORD|SECRET/.test(key))
  .map(([key, value]) => [key, createHash('sha256').update(value).digest('hex')]));
const assistant = privateJson(path.join(state, 'assistant-journey/authoring-actual-current.private.json'));
const documents = privateJson(path.join(state, 'brain-journey/checkpoints.private.json'));
const owner = new Api('http://127.0.0.1:19888');
const out = path.join(state, 'restart-persistence');
const read = async url => (await owner.request(url)).value;
try {
  await owner.login(fixture.credentials.ownerEmail, fixture.credentials.ownerPassword, 'CUSTOMER_ADMIN');
  const draft = await read(`/api/deployments/${assistant.resourceId}/draft`);
  const session = await read(`/api/configuration-assistant/sessions/${assistant.id}`);
  const release = documents.verifiedRelease;
  const source = await read(`/api/deployments/${release.deploymentId}/targets/${release.targetProfileId}/releases/${release.id}/document-knowledge/sources/${documents.activeDocument.source.sourceId}`);
  assert.equal(source.source.status, 'ACTIVE');
  assert.equal(source.source.activeVersion, documents.activeDocument.source.activeVersion);
  assert.equal(session.turns.filter(turn => turn.status === 'SAVED').length >= 2, true);
  assert.ok(['DRAFT', 'MODIFIED'].includes(draft.status));
  assert.equal((await read(`/api/deployments/${assistant.resourceId}/versions`)).length, 0);
  const snapshot = {installationId: env.PLATFORM_INSTALLATION_ID, customerId: fixture.bootstrap.customerId,
    ownerUserId: fixture.bootstrap.ownerUserId, keys, draftId: draft.id, draftStatus: draft.status,
    draftConfiguration: digest(Object.fromEntries(Object.entries(draft).filter(([key]) => key.endsWith('Config')))),
    sessionId: session.id, turns: session.turns.map(turn => ({id: turn.id, status: turn.status})),
    sourceId: source.source.sourceId, activeVersion: source.source.activeVersion,
    ...(source.source.objectReference ? {sourceObject: source.source.objectReference} : {}), manifestDigest: digest(source.manifests)};
  if (phase === 'before') privateWrite(out, 'before.private.json', snapshot);
  else {
    assert.deepEqual(snapshot, privateJson(path.join(out, 'before.private.json')));
    privateWrite(out, 'after.private.json', {status: 'PASS', observedAt: new Date().toISOString(), snapshot});
  }
  console.log(JSON.stringify({status: phase === 'after' ? 'PASS' : 'CAPTURED',
    identityAndKeys: 'UNCHANGED_ON_COMPARISON', savedDraftAndHistory: true, indexedDocumentActive: true}));
} finally { await owner.logout(); }
