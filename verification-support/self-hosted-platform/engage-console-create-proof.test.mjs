import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import test from 'node:test';
import {createPlan, main, mutationGate, requireCreateRequest, requireExactConnection, requireOwner,
  requireSavedInstallation, requireVerifiedScope} from './engage-console-create-proof.mjs';

// Synthetic policy inputs only: no browser, HTTP server, API fixture or real installation claims.
const input = () => ({schemaVersion: 'loomai-local-engage-ui-create-plan-v1', apiOrigin: 'http://127.0.0.1:19888',
  consoleOrigin: 'http://127.0.0.1:19881', customerId: 'cus-unit', ownerActorId: 'owner@unit.test', brainId: 'brain-unit',
  targetProfileId: 'target-unit', releaseId: 'release-unit', environmentName: 'staging', baseDomain: 'apps.unit.test',
  appSlug: 'company-unit', displayName: 'Local company unit', assistantLabel: 'Company knowledge'});
const credentials = () => ({ownerEmail: 'owner@unit.test', ownerPassword: 'unit-only-not-real-password'});
const bootstrap = () => ({customerId: 'cus-unit', ownerUserId: 'owner-unit', adminUserId: 'admin-unit'});
const plan = () => createPlan(input(), credentials(), bootstrap());
const account = () => ({authenticated: true, role: 'CUSTOMER_ADMIN', authenticationMode: 'SESSION', actorId: 'owner@unit.test',
  customerId: 'cus-unit', canManageUsers: false, canManageSecrets: false, canCreateCustomers: false});
const connection = () => ({consumerId: 'consumer-unit', customerId: 'cus-unit', status: 'ACTIVE',
  boundDeploymentId: 'brain-unit', boundTargetProfileId: 'target-unit', boundReleaseId: 'release-unit', bindingRevision: 1});
const scope = () => ({installation: {mode: 'SELF_HOSTED', customerIdentityProvider: 'LOCAL', setupRequired: false, engage: {baseDomain: 'apps.unit.test'}},
  customers: [{id: 'cus-unit', consumers: []}], portfolio: [{deploymentId: 'brain-unit', offerId: null}],
  targets: [{id: 'target-unit', active: true, environmentName: 'staging'}],
  releases: [{id: 'release-unit', deploymentId: 'brain-unit', targetProfileId: 'target-unit', status: 'APPLIED_VERIFIED',
    verificationStatus: 'PASSED', provisioningStatus: 'ACTIVE'}], apps: []});
const request = () => ({consumerId: 'consumer-unit', displayName: 'Local company unit', experiencePackCode: 'generic-workspace',
  experiencePackVersion: '1.0.0', connectionMode: 'public-runtime-anonymous', connectionProfileCode: 'runtime-anonymous-direct',
  connectionProfileVersion: '1.0.0', deliveryMode: 'standalone', interactionPolicy: 'public', authProfileCode: 'none', authProfileVersion: '1.0.0',
  authConfiguration: {}, connectionConfiguration: {}, allowedOrigins: [], customDomains: [], appSlug: 'company-unit',
  configuration: {app: {assistantLabel: 'Company knowledge'}, capabilities: {currentPage: false, handover: false}}});
const saved = () => ({...request(), installationId: 'awi_pub_unit', customerId: 'cus-unit', deploymentId: 'brain-unit',
  releaseId: 'release-unit', status: 'DRAFT', appUrl: 'https://company-unit.apps.unit.test', allowedOrigins: ['https://company-unit.apps.unit.test']});

test('plan binds the actual exported owner and separate administrator, never a live or guessed origin', () => {
  assert.equal(plan().appUrl, 'https://company-unit.apps.unit.test');
  for (const change of [{apiOrigin: 'https://api.vendor.test'}, {consoleOrigin: 'http://localhost:19881'}, {schemaVersion: 'other'}]) {
    assert.throws(() => createPlan({...input(), ...change}, credentials(), bootstrap()), {code: 'LOCAL_CREATE_PLAN_REQUIRED'});
  }
  for (const change of [{ownerActorId: 'admin@unit.test'}, {customerId: 'foreign'}]) {
    assert.throws(() => createPlan({...input(), ...change}, credentials(), bootstrap()), {code: 'OWNER_EXPORT_REQUIRED'});
  }
  assert.throws(() => createPlan(input(), credentials(), {...bootstrap(), adminUserId: 'owner-unit'}), {code: 'OWNER_EXPORT_REQUIRED'});
});

test('only scoped local customer sessions can own the normal UI create proof', () => {
  assert.doesNotThrow(() => requireOwner(account(), plan()));
  for (const change of [{authenticated: false}, {role: 'PLATFORM_ADMIN'}, {authenticationMode: 'API_KEY'},
    {actorId: 'different'}, {customerId: 'foreign'}, {canManageSecrets: true}]) {
    assert.throws(() => requireOwner({...account(), ...change}, plan()), {code: 'EXACT_OWNER_REQUIRED'});
  }
});

test('a preexisting app prevents another first-create fixture, even if its slug differs', () => {
  assert.doesNotThrow(() => requireVerifiedScope(plan(), scope()));
  assert.throws(() => requireVerifiedScope(plan(), {...scope(), apps: [{installationId: 'existing-unrelated'}]}), {code: 'FIRST_APP_ALREADY_EXISTS'});
});

test('refresh and exact genuinely verified no-offer release are prerequisites, not inferred readiness', () => {
  for (const mutate of [state => { state.portfolio[0].offerId = 'hosted-offer' }, state => { state.releases[0].id = 'other' },
    state => { state.releases[0].status = 'APPLYING' }, state => { state.releases[0].verificationStatus = 'PENDING' },
    state => { state.releases[0].provisioningStatus = 'QUEUED' }, state => { state.targets[0].active = false },
    state => { state.targets[0].environmentName = 'production' }, state => { state.customers[0].id = 'foreign' }]) {
    const state = scope(); mutate(state);
    assert.throws(() => requireVerifiedScope(plan(), state), {code: 'EXACT_VERIFIED_LOCAL_SCOPE_REQUIRED'});
  }
  const state = scope(); delete state.installation.engage;
  assert.throws(() => requireVerifiedScope(plan(), state), {code: 'REFRESHED_INSTALLATION_REQUIRED'});
});

test('a reused or UI-created connection must preserve the exact release and owner', () => {
  assert.doesNotThrow(() => requireExactConnection(connection(), plan()));
  for (const change of [{customerId: 'foreign'}, {boundReleaseId: 'other'}, {boundTargetProfileId: 'other'}, {status: 'DISABLED'}]) {
    assert.throws(() => requireExactConnection({...connection(), ...change}, plan()), {code: 'EXACT_UI_CONNECTION_REQUIRED'});
  }
});

test('the single submitted form request cannot add Supabase, Desk, another connection, domain or capabilities', () => {
  assert.doesNotThrow(() => requireCreateRequest(request(), 'normal-ui-idempotency', plan(), 'consumer-unit'));
  for (const change of [{consumerId: 'other'}, {experiencePackCode: 'support'}, {authProfileCode: 'supabase'},
    {appSlug: 'other'}, {customDomains: ['other.test']}, {authConfiguration: {projectUrl: 'https://auth.test'}}]) {
    assert.throws(() => requireCreateRequest({...request(), ...change}, 'normal-ui-idempotency', plan(), 'consumer-unit'), {code: 'UNREVIEWED_APP_CREATE'});
  }
  assert.throws(() => requireCreateRequest(request(), '', plan(), 'consumer-unit'), {code: 'UNREVIEWED_APP_CREATE'});
  const unsafe = request(); unsafe.configuration.capabilities.handover = true;
  assert.throws(() => requireCreateRequest(unsafe, 'normal-ui-idempotency', plan(), 'consumer-unit'), {code: 'UNREVIEWED_APP_CREATE'});
});

test('saved identity must be the actual exact draft, not an activated or unrelated app', () => {
  assert.doesNotThrow(() => requireSavedInstallation(saved(), plan(), 'consumer-unit'));
  for (const change of [{status: 'ACTIVE'}, {releaseId: 'other'}, {consumerId: 'other'}, {appUrl: 'http://localhost:19882'},
    {allowedOrigins: []}, {deploymentId: 'other'}]) {
    assert.throws(() => requireSavedInstallation({...saved(), ...change}, plan(), 'consumer-unit'), {code: 'SAVED_UI_INSTALLATION_CHANGED'});
  }
});

test('business mutation gate requires a deliberate click stage and blocks every replay', () => {
  const gate = mutationGate(); assert.equal(gate.accept(), false); gate.arm();
  assert.equal(gate.accept(), true); assert.equal(gate.accept(), false); gate.arm(); assert.equal(gate.accept(), false);
});

test('plan/help execution performs no browser, network, mutation or receipt reservation', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'engage-create-source-unit-'));
  const originalFetch = globalThis.fetch, originalWrite = process.stdout.write;
  let output = '';
  globalThis.fetch = () => { throw Error('Source-only test prohibits network'); };
  process.stdout.write = value => { output += value; return true; };
  try {
    for (const [name, value] of [['plan', input()], ['credentials', credentials()], ['bootstrap', bootstrap()]]) {
      writeFileSync(path.join(dir, `${name}.private.json`), JSON.stringify(value), {mode: 0o600});
    }
    await main(['--plan', path.join(dir, 'plan.private.json'), '--credentials', path.join(dir, 'credentials.private.json'),
      '--bootstrap', path.join(dir, 'bootstrap.private.json')]);
    assert.deepEqual(JSON.parse(output), {status: 'PENDING_NOT_EXECUTED', firstCreateUiVerified: false, activated: false});
    assert.equal(readdirSync(dir).length, 3);
    assert.ok(!output.includes(credentials().ownerPassword));
  } finally { globalThis.fetch = originalFetch; process.stdout.write = originalWrite; rmSync(dir, {recursive: true, force: true}); }
  const runner = fileURLToPath(new URL('./engage-console-create-proof.mjs', import.meta.url));
  assert.match(execFileSync(process.execPath, [runner, '--help'], {encoding: 'utf8'}), /Default: PENDING_NOT_EXECUTED/);
  const source = readFileSync(runner, 'utf8');
  assert.ok(!source.includes('route.fulfill(') && !source.includes('addCookies(') && !source.includes('storageState:'));
  assert.ok(!source.includes('context.request.post('));
  assert.match(source, /engage-ui-create-receipt\.private\.json/);
});
