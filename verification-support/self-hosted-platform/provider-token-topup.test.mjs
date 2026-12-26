import assert from 'node:assert/strict';
import {mkdtempSync, rmSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {BrainCheckpoints, TARGET} from './brain-journey.mjs';
import {requireTokenOnlyAcknowledgement, requireTokenOnlyPlan, requireTokenOnlyRequest, tokenOnlyTopUp} from './provider-token-topup.mjs';

const request = () => ({topUpId: 'local-brain-token-reservation-1', releaseId: 'rel-12345678',
  scope: {approvalId: 'pua-original', customerId: 'customer-original', deploymentId: 'dep-original', targetProfileId: TARGET, environment: 'staging'},
  expectedApprovalFingerprint: 'a'.repeat(64), storeUuid: '12345678-1234-4234-8234-123456789012',
  expectedEffectiveLimits: {chatAttempts: 20, totalTokens: 100000, costNanoUsd: 1000000000},
  additionalLimits: {chatAttempts: 0, totalTokens: 900000, costNanoUsd: 0},
  approvalEvidenceRef: '010.79:explicit-token-only-fixture-correction', payerRef: 'same-local-company',
  reason: 'Permit the existing full-context reservation; no dollar/turn increase, expiry extension or accounting reset.'});
const effective = {chatAttempts: 20, totalTokens: 1000000, costNanoUsd: 1000000000};
function planFor(review) {
  return {financialMutationPerformed: false, originalLimits: review.expectedEffectiveLimits,
    originalExpiresAt: new Date(Date.now() + 3600000).toISOString(), command: {review,
      runtimeCommand: {schemaVersion: 1, topUpId: review.topUpId, approvalId: review.scope.approvalId,
        storeUuid: review.storeUuid, runtimeFingerprint: 'b'.repeat(64), expectedEffectiveLimits: review.expectedEffectiveLimits,
        additionalLimits: review.additionalLimits, authorizedBy: 'real-admin-actor', approvalEvidenceRef: review.approvalEvidenceRef,
        payerRef: review.payerRef, reason: review.reason}, runtimeBaseUrl: 'https://owned-runtime.unit.test',
      authorityFingerprint: 'c'.repeat(64), capabilityManifestHash: 'd'.repeat(64), reviewFingerprint: 'e'.repeat(64)}};
}
function resultFor(plan) {
  const request = plan.command.review, runtime = plan.command.runtimeCommand;
  return {status: 'ACKNOWLEDGED', topUpId: request.topUpId, originalLimits: plan.originalLimits, effectiveLimits: effective,
    originalExpiresAt: plan.originalExpiresAt, effectiveExpiresAt: plan.originalExpiresAt,
    receipt: {...runtime, scope: request.scope, previousEffectiveLimits: request.expectedEffectiveLimits, effectiveLimits: effective}};
}

test('token-only correction is finite and retains original USD 1 and twenty-turn caps', () => {
  assert.deepEqual(requireTokenOnlyRequest(request()), effective);
  const assistant = request(); assistant.expectedEffectiveLimits.totalTokens = 250000; assistant.additionalLimits.totalTokens = 750000;
  assert.deepEqual(requireTokenOnlyRequest(assistant), effective);
});

test('rejects money turn expiry-scope or unlimited funding changes', () => {
  for (const mutate of [r => { r.additionalLimits.costNanoUsd = 1; }, r => { r.additionalLimits.chatAttempts = 1; },
    r => { r.additionalLimits.totalTokens = 1000000; }, r => { r.additionalLimits.totalTokens = 0; },
    r => { r.expectedEffectiveLimits.costNanoUsd = 2000000000; }, r => { r.scope.targetProfileId = 'foreign'; },
    r => { r.expectedApprovalFingerprint = 'guessed'; }, r => { r.storeUuid = 'guessed'; }]) {
    const r = request(); mutate(r);
    assert.throws(() => requireTokenOnlyRequest(r), error => error.code.startsWith('TOKEN_TOPUP_'));
  }
});

test('validates exact server-reviewed plan and actual acknowledgement without replacing original limits', () => {
  const review = request(), plan = planFor(review), result = resultFor(plan);
  assert.deepEqual(requireTokenOnlyPlan(plan, review), effective);
  assert.equal(requireTokenOnlyAcknowledgement(result, plan).receipt.approvalId, review.scope.approvalId);
  assert.equal(result.originalLimits.totalTokens, 100000);
  assert.equal(result.effectiveLimits.costNanoUsd, 1000000000);
});

test('UNKNOWN or altered receipts never count as completed top-ups', () => {
  const plan = planFor(request());
  for (const mutate of [r => { r.status = 'UNKNOWN'; }, r => { r.receipt.storeUuid = 'foreign'; },
    r => { r.effectiveExpiresAt = '2099-01-01T00:00:00Z'; }, r => { r.effectiveLimits = {...effective, costNanoUsd: 2000000000}; }]) {
    const result = structuredClone(resultFor(plan)); mutate(result);
    assert.throws(() => requireTokenOnlyAcknowledgement(result, plan));
  }
});

function fixture(t) {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'token-topup-test-'));
  t.after(() => rmSync(dir, {recursive: true, force: true}));
  const review = request(), plan = planFor(review), checkpoints = new BrainCheckpoints(dir, 'topup.private.json');
  const f = {review, plan, checkpoints, calls: [], result: resultFor(plan)};
  f.release = {id: review.releaseId, deploymentId: review.scope.deploymentId, targetProfileId: TARGET,
    status: 'APPLIED_VERIFIED', verificationStatus: 'PASSED', provisioningStatus: 'ACTIVE'};
  f.context = {checkpoints, admin: {request: async (resource, options = {}) => {
    f.calls.push({resource, ...options});
    if (resource.endsWith('/releases')) return {value: [f.release]};
    if (resource.endsWith('/plan')) return {value: f.plan};
    if (resource.endsWith('/execute') && f.interruptExecute) throw Error('transport interruption');
    if (resource.includes('/top-ups/')) return {value: f.result};
    assert.fail(`Unexpected API request: ${resource}`);
  }}};
  return f;
}

test('normal plan and execute use only reviewed top-up APIs and never create grants or reset budgets', async t => {
  const f = fixture(t);
  assert.equal((await tokenOnlyTopUp(f.context, f.review, 'plan')).status, 'TOKEN_ONLY_REVIEWED_NOT_EXECUTED');
  assert.equal(f.calls.filter(c => c.method === 'POST').length, 1);
  assert.equal((await tokenOnlyTopUp(f.context, f.review, 'execute')).status, 'TOKEN_ONLY_ACKNOWLEDGED_NO_DOLLAR_OR_TURN_INCREASE');
  await tokenOnlyTopUp(f.context, f.review, 'execute');
  assert.equal(f.calls.filter(c => c.resource.endsWith('/execute')).length, 1);
  assert.ok(f.calls.every(c => !/grants|initialize|activate|apply|reset/.test(c.resource)));
});

test('uncertain execute reconciles by actual GET receipt without replaying POST', async t => {
  const f = fixture(t);
  await tokenOnlyTopUp(f.context, f.review, 'plan'); f.interruptExecute = true;
  await assert.rejects(tokenOnlyTopUp(f.context, f.review, 'execute'));
  const result = await tokenOnlyTopUp(f.context, f.review, 'execute');
  assert.equal(result.status, 'TOKEN_ONLY_ACKNOWLEDGED_NO_DOLLAR_OR_TURN_INCREASE');
  assert.equal(f.calls.filter(c => c.resource.endsWith('/execute')).length, 1);
  assert.equal(f.checkpoints.value.steps['token-only-execute'].reconciled, true);
});

test('an unprovisioned release prevents planning and all mutations', async t => {
  const f = fixture(t); f.release.provisioningStatus = 'PROVISIONING';
  await assert.rejects(tokenOnlyTopUp(f.context, f.review, 'plan'), {code: 'TOKEN_TOPUP_RELEASE_CHANGED'});
  assert.ok(f.calls.every(c => !c.method || c.method === 'GET'));
});

test('provisioned verification-failed runtime can be reviewed without pretending it is verified', async t => {
  const f = fixture(t); f.release.status = 'APPLIED_VERIFICATION_FAILED'; f.release.verificationStatus = 'FAILED';
  const result = await tokenOnlyTopUp(f.context, f.review, 'plan');
  assert.equal(result.status, 'TOKEN_ONLY_REVIEWED_NOT_EXECUTED');
  assert.equal(f.release.status, 'APPLIED_VERIFICATION_FAILED');
  assert.equal(f.calls.some(c => c.resource.endsWith('/execute')), false);
});
