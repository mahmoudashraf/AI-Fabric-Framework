import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import test from 'node:test';
import pngBundle from '../../Platfrom/ui/node_modules/playwright-core/lib/utilsBundle.js';
import {approvedDocument, approvedQuestionPayload, browserTransport, documentAnswer, httpsOrigin, noVisibleInternals, prepareBrowserProof,
  privateFieldPaths, publicBinding, requestPolicy, requireNormalBrowserTls, singleQueryGate} from './engage-browser-policy.mjs';
import {centralContentFraction, main, options, summary} from './engage-browser-proof.mjs';

// Pure policy fixtures, never browser responses or evidence of a real installation.
function fixture() {
  const appUrl = 'https://company.apps.unit.test', runtime = 'https://runtime.unit.test', platform = 'https://api.unit.test';
  const asset = name => ({url: `${platform}/api/public/ai-workspace/assets/${name}.js`, integrity: 'sha384-YWJj'});
  const handoff = {installationId: 'awi_pub_unit', consumerId: 'consumer-private-unit', brainId: 'brain-private-unit',
    targetProfileId: 'target-private-unit', releaseId: 'release-private-unit', assignmentRevision: 'public-revision-unit',
    appUrl, browserRuntimeBaseUrl: runtime,
    manifest: {schemaVersion: 'loomai-ai-workspace-installation-v2', installationId: 'awi_pub_unit',
      assignmentRevision: 'public-revision-unit', authentication: {profileCode: 'none'}, delivery: {mode: 'standalone', appUrl},
      workspace: {asset: asset('widget'), experiencePack: {...asset('generic'), code: 'generic-workspace'}},
      connection: {mode: 'public-runtime-anonymous', profileCode: 'runtime-anonymous-direct', runtimeBaseUrl: runtime,
        anonymousBootstrap: {url: '/api/public/chat/session', renewUrl: '/api/public/chat/session/renew'},
        routes: {queryUrl: '/api/chat/me/query', authContextUrl: '/api/chat/me/auth-context', shellConfigUrl: '/api/chat/me/shell-config',
          suggestionsUrl: '/api/chat/me/suggestions', conversationsUrl: '/api/chat/me/conversations',
          conversationItemUrlTemplate: '/api/chat/me/conversations/{conversationId}',
          conversationMessageUrlTemplate: '/api/chat/me/conversations/{conversationId}/messages'}}},
    bootstrap: {schemaVersion: 'loomai-ai-workspace-app-bootstrap-v1', installationId: 'awi_pub_unit',
      interactionPolicy: 'public', authentication: {profileCode: 'none'}, delivery: {mode: 'standalone', appUrl}, installer: asset('installer')}};
  handoff.documentProof = {status: 'PASS', brainId: handoff.brainId, targetProfileId: handoff.targetProfileId,
    releaseId: handoff.releaseId, sourceId: 'source-private-unit', publicationStatus: 'PUBLIC_APPROVED',
    approvedAt: '2026-12-01T12:00:00.000Z', sha256: 'a'.repeat(64), indexedStatus: 'ACTIVE', activeVersion: 1,
    question: 'According to local company policy POLICY-UNIT, what are the deposit and notice? Cite the policy.',
    expectedAnswerIncludes: ['GBP 170', '36 hours'], expectedCitationIncludes: ['POLICY-UNIT'],
    forbiddenVisibleValues: ['tenant-private-unit']};
  return handoff;
}

test('default plan remains pending with no fabricated browser or document result', () => {
  const plan = prepareBrowserProof(fixture());
  assert.deepEqual(plan.widths, [1280, 390]);
  assert.equal(plan.modelQueriesPlanned, 1);
  assert.equal(plan.status, 'PENDING_NOT_EXECUTED');
  assert.equal(summary(plan).browserVerified, false);
  assert.equal(summary(plan).documentsVerifiedInEngage, false);
  assert.equal(summary(plan).deskReady, false);
  assert.ok(plan.forbidden.includes('tenant-private-unit'));
});

test('blank phone captures and a header alone cannot qualify as visible answer content', () => {
  const png = new pngBundle.PNG({width: 200, height: 400}); png.data.fill(255);
  assert.equal(centralContentFraction(pngBundle.PNG.sync.write(png)), 0);
  for (let y = 0; y < 30; y++) for (let x = 100; x < 180; x++) png.data[(y * 200 + x) * 4] = 0;
  assert.equal(centralContentFraction(pngBundle.PNG.sync.write(png)), 0);
  for (let y = 100; y < 180; y++) for (let x = 30; x < 170; x++) png.data[(y * 200 + x) * 4] = 0;
  assert.ok(centralContentFraction(pngBundle.PNG.sync.write(png)) > 0.01);
});

test('preview, HTTP, credentials and non-origin URLs cannot replace the actual app', () => {
  for (const value of ['http://localhost:19882', 'https://user:pass@company.unit.test', 'https://company.unit.test/path',
    'https://company.unit.test?x=1', 'https://company.unit.test/#x', 'not-a-url']) {
    assert.throws(() => httpsOrigin(value), {code: 'HTTPS_ORIGIN_REQUIRED'});
  }
});

test('binding, anonymous profile and reviewed asset revisions must remain exact', () => {
  const handoff = fixture();
  assert.equal(publicBinding(handoff).runtimeOrigin, handoff.browserRuntimeBaseUrl);
  for (const mutate of [value => { value.assignmentRevision = 'other'; },
    value => { value.authentication.profileCode = 'supabase'; },
    value => { value.connection.mode = 'private'; },
    value => { value.delivery.appUrl = 'https://other.unit.test'; }]) {
    const manifest = structuredClone(handoff.manifest); mutate(manifest);
    assert.throws(() => publicBinding(handoff, manifest), {code: 'PUBLIC_BINDING_CHANGED'});
  }
  const manifest = structuredClone(handoff.manifest); manifest.workspace.asset.integrity = 'sha384-ZGVm';
  assert.throws(() => publicBinding(handoff, manifest), {code: 'ASSET_REVISION_CHANGED'});
});

test('pending installation TLS and TLS bypasses never qualify as transport proof', () => {
  const handoff = fixture(); handoff.tls = {apiOrigin: 'https://api.unit.test', routeTlsVerified: true, publicDnsTlsVerified: false};
  assert.throws(() => prepareBrowserProof(handoff), {code: 'INSTALLATION_TLS_PENDING'});
  for (const flag of ['--ignore-certificate-errors', '--ignore-certificate-errors-spki-list=abc', '--allow-insecure-localhost', '--disable-web-security']) {
    assert.throws(() => requireNormalBrowserTls(['--headless', flag]), {code: 'BROWSER_TLS_BYPASS'});
  }
  assert.doesNotThrow(() => requireNormalBrowserTls(['--headless', '--enable-automation']));
});

test('transport accepts only explicit loopback proxy or prepared CDP, never ignored TLS settings', () => {
  assert.deepEqual(browserTransport({proxyServer: 'http://127.0.0.1:19890'}), {proxyServer: 'http://127.0.0.1:19890'});
  assert.deepEqual(browserTransport({cdpEndpoint: 'http://localhost:9222'}), {cdpEndpoint: 'http://localhost:9222'});
  assert.throws(() => browserTransport({ignoreHTTPSErrors: true}), {code: 'UNSUPPORTED_BROWSER_TRANSPORT'});
  assert.throws(() => browserTransport({proxyServer: 'http://proxy.example.com:1234'}), {code: 'LOCAL_TRANSPORT_REQUIRED'});
  assert.throws(() => browserTransport({proxyServer: 'http://u:p@127.0.0.1:19890'}), {code: 'LOCAL_TRANSPORT_REQUIRED'});
  assert.throws(() => browserTransport({proxyServer: 'http://localhost:19890', cdpEndpoint: 'http://localhost:9222'}),
    {code: 'AMBIGUOUS_BROWSER_TRANSPORT'});
});

test('isolated lab browser pin requires independent CA/hostname checks and the exact leaf key', () => {
  const h = fixture(), pin = Buffer.alloc(32, 7).toString('base64');
  h.tls = {installationId: 'lab-unit', suffix: 'unit.test', appsDomain: 'apps.unit.test',
    apiOrigin: 'https://api.unit.test', spkiSha256: pin, publicDnsTlsVerified: false,
    localProbe: {installationId: 'lab-unit', observedAt: '2026-12-01T00:00:00Z', publicDnsTlsTested: false,
      checks: [['api', 'https://api.unit.test/api/platform/installation'], ['console', 'https://console.unit.test/health'],
        ['engage', 'https://apps.unit.test/health'], ['runtime', 'https://runtime.unit.test/actuator/health/readiness'],
        ['app-shell', h.appUrl + '/health'], ['app-runtime-config', h.appUrl + '/runtime-config.js'],
        ['app-bootstrap', 'https://api.unit.test/api/public/ai-workspace/apps/bootstrap'], ['unknown-app', 'https://api.unit.test/unknown']]
        .map(([name, url]) => ({name, url, status: name === 'unknown-app' ? 404 : 200, chainAndHostnameVerified: true}))}};
  const transport = {proxyServer: 'http://127.0.0.1:19890', labSpkiSha256: pin};
  assert.equal(prepareBrowserProof(h, undefined, transport).transport.labSpkiSha256, pin);
  assert.doesNotThrow(() => requireNormalBrowserTls(['--ignore-certificate-errors-spki-list=' + pin], transport));
  assert.throws(() => requireNormalBrowserTls(['--ignore-certificate-errors'], transport), {code: 'BROWSER_TLS_BYPASS'});
  assert.throws(() => browserTransport({...transport, labSpkiSha256: Buffer.alloc(32, 8).toString('base64')}, h),
    {code: 'LAB_CERTIFICATE_PIN_REQUIRED'});
  h.tls.localProbe.checks[3].chainAndHostnameVerified = false;
  assert.throws(() => prepareBrowserProof(h, undefined, transport), {code: 'INSTALLATION_TLS_PENDING'});
});

test('private POC, pending publication or wrong-release indexing is not public approval', () => {
  const handoff = fixture();
  for (const change of [{status: 'PENDING'}, {publicationStatus: 'PRIVATE'}, {brainId: 'other'}, {releaseId: 'other'},
    {targetProfileId: 'other'}, {activeVersion: 0}, {indexedStatus: 'PENDING'}, {approvedAt: null}, {sha256: 'not-a-hash'}]) {
    assert.throws(() => approvedDocument({...handoff.documentProof, ...change}, handoff), {code: 'PUBLIC_DOCUMENT_PROOF_REQUIRED'});
  }
  assert.throws(() => approvedDocument({...handoff.documentProof, expectedAnswerIncludes: []}, handoff),
    {code: 'DOCUMENT_ASSERTIONS_REQUIRED'});
});

test('only declared public requests pass; no owner, lifecycle, hosted fallback or duplicate inference', () => {
  const handoff = fixture(), policy = requestPolicy(handoff);
  const permitted = [
    [handoff.appUrl + '/', 'GET'], ['https://api.unit.test/api/public/ai-workspace/apps/bootstrap', 'GET'],
    ['https://api.unit.test/api/public/ai-workspace/installations/awi_pub_unit/manifest', 'GET'],
    ['https://runtime.unit.test/api/public/chat/session', 'POST'], ['https://runtime.unit.test/api/public/chat/session/renew', 'POST'],
    ['https://runtime.unit.test/api/chat/me/conversations', 'POST'], ['https://runtime.unit.test/api/chat/me/conversations/unit/messages', 'POST'],
    ['https://runtime.unit.test/api/chat/me/query', 'POST'], ['https://runtime.unit.test/api/chat/me/auth-context', 'GET']];
  for (const [url, method] of permitted) assert.equal(policy.allow(new URL(url), method), true, `${method} ${url}`);
  for (const [url, method] of [
    ['https://api.unit.test/api/platform/auth/session', 'GET'], ['https://api.unit.test/api/deployments/private/apply', 'POST'],
    [handoff.appUrl + '/api/platform/auth/login', 'POST'], [handoff.appUrl + '/api/platform/customers', 'GET'],
    ['https://runtime.unit.test/api/chat/me/conversations/unit', 'DELETE'], ['https://runtime.unit.test/actuator/env', 'GET'],
    ['https://vendor.example.com/widget.js', 'GET'], ['http://runtime.unit.test/api/chat/query', 'POST']]) {
    assert.equal(policy.allow(new URL(url), method), false, `${method} ${url}`);
  }
  assert.equal(policy.isQuery(new URL('https://runtime.unit.test/api/chat/me/conversations/unit/messages'), 'POST'), true);
  const gate = singleQueryGate(); assert.equal(gate.accept(), false); gate.arm();
  assert.equal(gate.accept(), true); assert.equal(gate.accept(), false); assert.equal(gate.count, 1);
});

test('same-origin app, API and runtime do not shadow public routes or expose owner API', () => {
  const handoff = fixture(), origin = 'https://api.unit.test';
  handoff.appUrl = origin; handoff.browserRuntimeBaseUrl = origin;
  handoff.manifest.delivery.appUrl = origin; handoff.bootstrap.delivery.appUrl = origin;
  handoff.manifest.connection.runtimeBaseUrl = origin;
  const policy = requestPolicy(handoff);
  assert.equal(policy.allow(new URL(origin + '/api/chat/me/auth-context'), 'GET'), true);
  assert.equal(policy.allow(new URL(origin + '/api/platform/customers'), 'GET'), false);
});

test('visible private values and credential fields fail without echoing leaked data', () => {
  const secret = 'known-private-unit';
  assert.throws(() => noVisibleInternals(`Answer with ${secret}`, [secret]), error =>
    error.code === 'INTERNAL_DETAILS_VISIBLE' && !error.message.includes(secret));
  assert.throws(() => noVisibleInternals('-----BEGIN PRIVATE KEY-----', []), {code: 'INTERNAL_DETAILS_VISIBLE'});
  assert.deepEqual(privateFieldPaths({response: {system_prompt: 'private'}, items: [{apiKey: 'private'}]}),
    ['$.response.system_prompt', '$.items[0].apiKey']);
  assert.deepEqual(privateFieldPaths({publicAccessToken: 'visitor-token', count: 0, password: null}), []);
  const handoff = fixture(); handoff.manifest.providerCredentials = {value: 'do-not-leak'};
  assert.throws(() => prepareBrowserProof(handoff), {code: 'PUBLIC_CREDENTIAL_FIELD'});
});

test('actual answer and visible citation must both contain reviewed public fixture markers', () => {
  const proof = fixture().documentProof;
  assert.doesNotThrow(() => documentAnswer('Deposit GBP 170; cancellation notice 36 hours.', 'POLICY-UNIT', proof));
  assert.throws(() => documentAnswer('Not found.', 'POLICY-UNIT', proof), {code: 'APPROVED_FACTS_NOT_OBSERVED'});
  assert.throws(() => documentAnswer('GBP 170 and 36 hours.', 'Different document', proof), {code: 'PUBLIC_CITATION_NOT_OBSERVED'});
});

test('only the exact reviewed question without private attachments may be submitted', () => {
  const question = fixture().documentProof.question;
  assert.doesNotThrow(() => approvedQuestionPayload({query: question, conversationId: 'fresh-visitor-conversation'}, question));
  for (const payload of [{query: 'different'}, {query: question, attachments: [{content: 'private'}]}, {query: question, attachments: {content: 'private'}}]) {
    assert.throws(() => approvedQuestionPayload(payload, question), {code: 'UNREVIEWED_QUERY_PAYLOAD'});
  }
});

test('CLI requires explicit execution; help and plan load no browser or network', async () => {
  assert.equal(options(['--handoff', '/private/handoff.json']).execute, false);
  assert.throws(() => options(['--handoff', '/private/handoff.json', '--execute']), {code: 'NEW_OUTPUT_REQUIRED'});
  assert.throws(() => options(['--handoff', 'relative.json']), {code: 'ABSOLUTE_PATH_REQUIRED'});
  const dir = mkdtempSync(path.join(os.tmpdir(), 'engage-browser-source-unit-'));
  const originalFetch = globalThis.fetch;
  globalThis.fetch = () => { throw Error('No network permitted in source tests'); };
  const originalWrite = process.stdout.write;
  let output = '';
  process.stdout.write = value => { output += value; return true; };
  try {
    const input = path.join(dir, 'handoff.private.json');
    writeFileSync(input, JSON.stringify(fixture()), {mode: 0o600});
    await main(['--handoff', input]);
    assert.equal(JSON.parse(output).status, 'PENDING_NOT_EXECUTED');
    assert.equal(JSON.parse(output).browserVerified, false);
  } finally {
    process.stdout.write = originalWrite; globalThis.fetch = originalFetch; rmSync(dir, {recursive: true, force: true});
  }
  const runner = fileURLToPath(new URL('./engage-browser-proof.mjs', import.meta.url));
  assert.match(execFileSync(process.execPath, [runner, '--help'], {encoding: 'utf8'}), /No browser or network/);
  const source = readFileSync(runner, 'utf8');
  assert.ok(!source.includes('route.fulfill('), 'Runner may never manufacture public responses');
  assert.ok(!source.includes('addCookies(') && !source.includes('storageState:'), 'No imported owner/visitor sessions');
  assert.ok(source.includes('ignoreHTTPSErrors: false'));
});
