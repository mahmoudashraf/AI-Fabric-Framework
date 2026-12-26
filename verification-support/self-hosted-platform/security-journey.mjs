import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {existsSync, mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {privateJson} from './journey-api.mjs';
import {probeDocumentIsolation} from './document-security-probe.mjs';

const state = path.resolve(process.env.LOOMAI_LAB_STATE ?? path.join(os.homedir(), '.codex/private/loomai-self-hosted-01079'));
const api = process.env.LOOMAI_LOCAL_API ?? 'http://127.0.0.1:19888';
assert.equal(new URL(api).hostname, '127.0.0.1', 'This probe is local-only.');
const identity = JSON.parse(readFileSync(path.join(state, 'outer-identity.json'), 'utf8'));
const container = identity.project + '-server-1';
const inside = file => execFileSync('docker', ['exec', container, 'cat', '/var/lib/loomai-install/state/' + file], {encoding: 'utf8'});
const credentials = JSON.parse(inside('first-admin.private.json'));
const bootstrap = JSON.parse(inside('bootstrap-response.private.json'));
const env = Object.fromEntries(inside('backend.env').trim().split('\n').map(line => {
  const at = line.indexOf('=');
  return [line.slice(0, at), JSON.parse(line.slice(at + 1))];
}));
const out = path.join(state, 'security-journey');
mkdirSync(out, {recursive: true, mode: 0o700});
const save = (name, data) => writeFileSync(path.join(out, name), JSON.stringify(data, null, 2) + '\n', {mode: 0o600});
const admin = {'X-PLATFORM-API-KEY': env.PLATFORM_ADMIN_API_KEY};
const evidence = [];
async function request(resource, {method = 'GET', body, headers = {}, expected = 200} = {}) {
  const response = await fetch(api + resource, {method, redirect: 'error', signal: AbortSignal.timeout(60000),
    headers: {'Content-Type': 'application/json', ...headers}, ...(body === undefined ? {} : {body: JSON.stringify(body)})});
  const raw = await response.text();
  let value; try { value = JSON.parse(raw); } catch { value = raw; }
  const allowed = Array.isArray(expected) ? expected : [expected];
  if (!allowed.includes(response.status)) {
    save('failure.private.json', {resource, status: response.status, body: value});
    throw Error(`${method} ${resource} returned ${response.status}; private evidence retained.`);
  }
  evidence.push({method, resource, status: response.status});
  return {response, value};
}
async function login(email, password) {
  const {response, value} = await request('/api/platform/auth/login', {method: 'POST', body: {email, password}});
  const cookie = response.headers.get('set-cookie')?.split(';')[0];
  assert.ok(cookie, 'A real local session cookie is required.');
  assert.equal(value.role, 'CUSTOMER_ADMIN');
  return {Cookie: cookie};
}
const owner = await login(credentials.ownerEmail, credentials.ownerPassword);
const local = (await request('/api/platform/installation')).value;
assert.deepEqual({mode: local.mode, provider: local.customerIdentityProvider, setup: local.setupRequired},
  {mode: 'SELF_HOSTED', provider: 'LOCAL', setup: false});
await request('/api/self-hosted/coolify', {method: 'POST', headers: owner, body: {}, expected: 403});
const quota = (await request('/api/customer-self-service/infrastructure-quota', {headers: owner})).value;
assert.equal(quota.limit, null, 'Self-hosted unlimited must be explicit, not a magic integer.');
assert.equal(quota.available, null);
const fixtureFile = path.join(out, 'fixture.private.json');
let fixture;
if (existsSync(fixtureFile)) fixture = JSON.parse(readFileSync(fixtureFile, 'utf8'));
else {
  const customer = (await request('/api/platform/customers', {method: 'POST', headers: admin,
    body: {name: 'Local isolation qualification', description: 'Disposable local-only security fixture.'}, expected: 201})).value;
  fixture = {customerId: customer.id, email: 'isolation-' + randomBytes(5).toString('hex') + '@local.example',
    password: randomBytes(24).toString('base64url')};
  const user = (await request('/api/platform/users', {method: 'POST', headers: admin, expected: 201,
    body: {email: fixture.email, displayName: 'Isolation owner', password: fixture.password,
      role: 'CUSTOMER_ADMIN', customerId: customer.id}})).value;
  fixture.userId = user.id;
  save('fixture.private.json', fixture);
}
const foreign = await login(fixture.email, fixture.password);
for (const [key, headers, customerId] of [['ownerBrain', owner, bootstrap.customerId], ['foreignBrain', foreign, fixture.customerId]]) {
  if (!fixture[key]) {
    fixture[key] = (await request('/api/self-hosted/brains', {method: 'POST', headers,
      body: {name: key === 'ownerBrain' ? 'Owned security probe' : 'Foreign security probe', templateCode: 'standard'},
      expected: [200, 201]})).value.id;
    save('fixture.private.json', fixture);
  }
  const brain = (await request('/api/deployments', {headers})).value.find(item => item.id === fixture[key]);
  assert.ok(brain, 'The owned deployment must be visible in its real resource list.');
  assert.equal(brain.binding.customerId, customerId);
}
for (const [brain, own, other] of [[fixture.ownerBrain, owner, foreign], [fixture.foreignBrain, foreign, owner]]) {
  await request('/api/deployments/' + brain + '/draft', {headers: own});
  const list = (await request('/api/deployments', {headers: other})).value;
  assert.ok(!list.some(item => item.id === brain), 'Foreign deployments must not be listed.');
  for (const suffix of ['/draft', '/releases', '/secrets', '/document-storage-bindings']) {
    await request('/api/deployments/' + brain + suffix, {headers: other, expected: [403, 404]});
  }
}
const documentCheckpointFile = path.join(state, 'brain-journey', 'checkpoints.private.json');
let documentIsolation;
try {
  documentIsolation = await probeDocumentIsolation({
    checkpoint: existsSync(documentCheckpointFile) ? privateJson(documentCheckpointFile) : null,
    request, owner, foreign, ownerCustomerId: bootstrap.customerId, foreignCustomerId: fixture.customerId, foreignBrainId: fixture.foreignBrain
  });
  save('document-isolation.private.json', {...documentIsolation, observedAt: new Date().toISOString()});
} catch (error) {
  save('document-isolation.private.json', {status: 'FAILED', observedAt: new Date().toISOString(), message: error.message});
  save('result.json', {status: 'FAILED', phase: 'exact-document-isolation', observedAt: new Date().toISOString(), requests: evidence});
  throw error;
}
await request('/api/platform/installation/bootstrap', {method: 'POST', headers: {'X-LoomAI-Setup-Token': credentials.installToken},
  body: {adminEmail: credentials.email, adminDisplayName: 'Installation administrator', adminPassword: credentials.password,
    ownerEmail: credentials.ownerEmail, ownerDisplayName: 'Workspace owner', ownerPassword: credentials.ownerPassword,
    workspaceName: credentials.workspaceName}, expected: 409});
for (const [headers, brain] of [[owner, fixture.ownerBrain], [foreign, fixture.foreignBrain]]) {
  await request('/api/platform/auth/logout', {method: 'POST', headers});
  assert.equal((await request('/api/platform/auth/session', {headers})).value.authenticated, false);
  await request('/api/deployments/' + brain + '/draft', {headers, expected: 401});
}
const status = documentIsolation.status === 'PASS' ? 'PASS' : 'PENDING';
save('result.json', {status, baselineStatus: 'PASS', documentIsolation, observedAt: new Date().toISOString(),
  checks: ['independent local session', 'separate admin boundary', 'explicit unlimited quota',
    'two real customer owners', 'bidirectional known-resource denials', 'bootstrap closed after initial setup',
    'logout invalidates both old local session cookies'], requests: evidence});
console.log(JSON.stringify({status, baselineStatus: 'PASS', documentIsolation: documentIsolation.status,
  checks: evidence.length, evidence: path.join(out, 'result.json')}));
