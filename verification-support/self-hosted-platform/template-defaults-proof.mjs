import assert from 'node:assert/strict';
import path from 'node:path';
import {Api, Checkpoints, loadFixture} from './journey-api.mjs';

const state = process.argv[2];
assert.ok(path.isAbsolute(state ?? ''));
const fixture = loadFixture(state), owner = new Api('http://127.0.0.1:19888');
const cp = new Checkpoints(path.join(state, 'template-defaults'), 'result.private.json');
const read = async (url, options) => (await owner.request(url, options)).value;
try {
  await owner.login(fixture.credentials.ownerEmail, fixture.credentials.ownerPassword, 'CUSTOMER_ADMIN');
  const catalogue = await read('/api/self-hosted/catalogue');
  const template = catalogue.templates.find(row => row.code === 'ai-customer-experience');
  assert.ok(template.pluginVersion.endsWith('-self-hosted.2'));
  const brain = await cp.once('draft', {name: 'Local default settings qualification', templateCode: template.code},
    () => read('/api/self-hosted/brains', {method: 'POST', body: {name: 'Local default settings qualification', templateCode: template.code}}));
  assert.equal(brain.binding.customerId, fixture.bootstrap.customerId);
  const draft = await read(`/api/deployments/${brain.id}/draft`);
  const source = draft.knowledgeSourceConfig.sources.find(row => row.id === 'document-knowledge');
  assert.ok(source.authModes.includes('PLATFORM_PROXY_SESSION'));
  assert.ok(!source.authModes.includes('PUBLIC_RUNTIME_ANONYMOUS'));
  assert.equal(source.filters.datasetId, 'document-knowledge');
  assert.equal((await read(`/api/deployments/${brain.id}/releases`)).length, 0);
  assert.equal((await read(`/api/deployments/${brain.id}/versions`)).length, 0);
  cp.value.qualification = {status: 'PASS', observedAt: new Date().toISOString(), brainId: brain.id,
    templateVersion: template.pluginVersion, consolePreviewEnabled: true, anonymousDocumentsEnabled: false,
    published: false, provisioned: false}; cp.save();
  console.log(JSON.stringify(cp.value.qualification));
} finally { await owner.logout(); }
