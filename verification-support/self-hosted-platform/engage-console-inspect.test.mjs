import assert from 'node:assert/strict';
import test from 'node:test';
import {permitsInspectionRequest, requireLocalCatalogue} from './engage-console-inspect.mjs';

test('read-only browser permits only local reads and own normal login/logout', () => {
  for (const resource of ['/api/platform/auth/login', '/api/platform/auth/logout']) {
    assert.equal(permitsInspectionRequest(new URL('http://127.0.0.1:19888' + resource), 'POST'), true);
  }
  for (const resource of ['/api/platform/customers/c/ai-workspace-installations', '/api/platform/customers/c/ai-workspaces/connections',
    '/api/deployments/b/apply/v', '/api/deployments/b/poc-chat/query']) {
    assert.equal(permitsInspectionRequest(new URL('http://127.0.0.1:19888' + resource), 'POST'), false);
  }
  assert.equal(permitsInspectionRequest(new URL('http://127.0.0.1:19888/api/platform/ai-workspaces/catalog'), 'GET'), true);
  assert.equal(permitsInspectionRequest(new URL('https://api.vendor.test/api/platform/auth/login'), 'POST'), false);
});

test('actual catalogue must advertise enabled generic, anonymous direct and no-login supported entries', () => {
  const catalog = {assetsReady: true, experiencePacks: [{code: 'generic-workspace', version: '1.0.0', enabled: true}],
    connectionProfiles: [{code: 'runtime-anonymous-direct', version: '1.0.0', mode: 'public-runtime-anonymous', handler: 'direct-public-runtime', enabled: true}],
    authenticationProfiles: [{code: 'none', version: '1.0.0', enabled: true}]};
  assert.doesNotThrow(() => requireLocalCatalogue(catalog));
  for (const key of ['experiencePacks', 'connectionProfiles', 'authenticationProfiles']) {
    assert.throws(() => requireLocalCatalogue({...catalog, [key]: []}));
  }
  assert.throws(() => requireLocalCatalogue({...catalog, assetsReady: false}));
});
