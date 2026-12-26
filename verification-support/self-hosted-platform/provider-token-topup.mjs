import assert from 'node:assert/strict';
import {closeSync, openSync, unlinkSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {Api, loadFixture, privateJson, privateWrite} from './journey-api.mjs';
import {BrainCheckpoints, JourneyBlocked, TARGET} from './brain-journey.mjs';

const base = '/api/deployments/provider-usage/top-ups';
const encoded = value => encodeURIComponent(value);
const read = async (api, resource, options) => (await api.request(resource, options)).value;
const requireThat = (condition, code, detail) => { if (!condition) throw new JourneyBlocked(code, detail); };
const same = (actual, expected) => { assert.deepEqual(actual, expected); };

export function requireTokenOnlyRequest(request) {
  requireThat(request && /^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$/.test(request.topUpId ?? '')
    && /^rel-[a-f0-9]{8}$/.test(request.releaseId ?? '')
    && /^[a-f0-9]{64}$/.test(request.expectedApprovalFingerprint ?? '')
    && /^[a-f0-9-]{36}$/.test(request.storeUuid ?? '')
    && request.scope?.targetProfileId === TARGET && request.scope.environment === 'staging'
    && ['approvalId', 'customerId', 'deploymentId'].every(key => typeof request.scope[key] === 'string' && request.scope[key].length > 0)
    && ['approvalEvidenceRef', 'payerRef', 'reason'].every(key => typeof request[key] === 'string' && request[key].trim().length > 0),
  'TOKEN_TOPUP_REVIEW_REQUIRED', 'Supply the exact existing allocation/store/fingerprint and a new truthful token-only approval reference.');
  const prior = request.expectedEffectiveLimits, addition = request.additionalLimits;
  requireThat(prior?.chatAttempts === 20 && prior.costNanoUsd === 1000000000
    && Number.isSafeInteger(prior.totalTokens) && prior.totalTokens > 0
    && addition?.chatAttempts === 0 && addition.costNanoUsd === 0
    && Number.isSafeInteger(addition.totalTokens) && addition.totalTokens > 0 && addition.totalTokens <= 900000
    && prior.totalTokens + addition.totalTokens <= 1000000,
  'TOKEN_TOPUP_NOT_TOKEN_ONLY', 'Only a finite token increase up to one million total is allowed; 20 turns and the original USD 1 cap must remain unchanged.');
  return {...prior, totalTokens: prior.totalTokens + addition.totalTokens};
}

export function requireTokenOnlyPlan(plan, request) {
  const effective = requireTokenOnlyRequest(request), command = plan?.command;
  requireThat(plan?.financialMutationPerformed === false && command?.review && command.runtimeCommand,
    'TOKEN_TOPUP_PLAN_CHANGED', 'The normal plan must return an unexecuted server-reviewed runtime command.');
  same(command.review, request);
  const runtime = command.runtimeCommand;
  same(runtime.expectedEffectiveLimits, request.expectedEffectiveLimits);
  same(runtime.additionalLimits, request.additionalLimits);
  requireThat(runtime.schemaVersion === 1 && runtime.topUpId === request.topUpId
    && runtime.approvalId === request.scope.approvalId && runtime.storeUuid === request.storeUuid
    && runtime.approvalEvidenceRef === request.approvalEvidenceRef && runtime.payerRef === request.payerRef
    && runtime.reason === request.reason && /^[a-f0-9]{64}$/.test(runtime.runtimeFingerprint ?? '')
    && typeof runtime.authorizedBy === 'string' && runtime.authorizedBy.length > 0
    && plan.originalLimits?.chatAttempts === 20 && plan.originalLimits.costNanoUsd === 1000000000
    && typeof plan.originalExpiresAt === 'string' && Date.parse(plan.originalExpiresAt) > Date.now(),
  'TOKEN_TOPUP_PLAN_CHANGED', 'The plan must retain the original budget, expiry, exact store and existing approval.');
  return effective;
}

export function requireTokenOnlyAcknowledgement(result, plan) {
  const request = plan.command.review, effective = requireTokenOnlyPlan(plan, request);
  requireThat(result?.topUpId === request.topUpId && result.status === 'ACKNOWLEDGED' && result.receipt,
    'TOKEN_TOPUP_NOT_ACKNOWLEDGED', 'Keep UNKNOWN outcomes pending; use normal status/reconcile, never replay execute.');
  same(result.originalLimits, plan.originalLimits); same(result.effectiveLimits, effective);
  requireThat(result.originalExpiresAt === plan.originalExpiresAt && result.effectiveExpiresAt === plan.originalExpiresAt,
    'TOKEN_TOPUP_EXPIRY_CHANGED', 'Token-only qualification must not extend validity.');
  const receipt = result.receipt, runtime = plan.command.runtimeCommand;
  requireThat(receipt.schemaVersion === 1 && receipt.topUpId === request.topUpId
    && receipt.approvalId === request.scope.approvalId && receipt.storeUuid === request.storeUuid
    && receipt.runtimeFingerprint === runtime.runtimeFingerprint && receipt.authorizedBy === runtime.authorizedBy
    && receipt.approvalEvidenceRef === request.approvalEvidenceRef && receipt.payerRef === request.payerRef
    && receipt.scope?.customerId === request.scope.customerId && receipt.scope.deploymentId === request.scope.deploymentId
    && receipt.scope.targetProfileId === TARGET && receipt.scope.environment === 'staging',
  'TOKEN_TOPUP_RECEIPT_CHANGED', 'The actual runtime receipt must acknowledge this exact original allocation, store and token-only command.');
  same(receipt.previousEffectiveLimits, request.expectedEffectiveLimits);
  same(receipt.additionalLimits, request.additionalLimits); same(receipt.effectiveLimits, effective);
  return result;
}

export async function tokenOnlyTopUp(context, request, phase) {
  const {admin, checkpoints} = context;
  requireTokenOnlyRequest(request);
  requireThat(['plan', 'execute', 'status', 'reconcile'].includes(phase), 'TOKEN_TOPUP_PHASE_REQUIRED', 'Choose plan, execute, status or reconcile.');
  const releases = await read(admin, `/api/deployments/${encoded(request.scope.deploymentId)}/releases`);
  const release = releases.find(row => row.id === request.releaseId);
  requireThat(releases[0]?.id === request.releaseId && release?.deploymentId === request.scope.deploymentId
    && release.targetProfileId === TARGET && release.provisioningStatus === 'ACTIVE'
    && ((release.status === 'APPLIED_VERIFIED' && release.verificationStatus === 'PASSED')
      || (release.status === 'APPLIED_VERIFICATION_FAILED' && release.verificationStatus === 'FAILED')),
  'TOKEN_TOPUP_RELEASE_CHANGED', 'Use the exact current provisioned release; normal server authority and resource checks remain mandatory, without claiming a failed release is verified.');
  if (phase === 'plan') {
    const plan = await checkpoints.once('token-only-plan', request,
      () => read(admin, `${base}/plan`, {method: 'POST', body: request}));
    requireTokenOnlyPlan(plan, request);
    return {status: 'TOKEN_ONLY_REVIEWED_NOT_EXECUTED', topUpId: request.topUpId, plan};
  }
  const prior = checkpoints.value.steps['token-only-plan'];
  requireThat(prior?.state === 'CONFIRMED', 'TOKEN_TOPUP_PLAN_REQUIRED', 'Complete and retain the normal plan before execute/status/reconcile.');
  const plan = prior.result; requireTokenOnlyPlan(plan, request); same(plan.command.review, request);
  const statusPath = `${base}/${encoded(request.topUpId)}`;
  let result;
  if (phase === 'execute') {
    result = await checkpoints.once('token-only-execute', plan.command,
      () => read(admin, `${statusPath}/execute`, {method: 'POST', body: plan.command}),
      async () => {
        const observed = await read(admin, statusPath);
        return observed.status === 'ACKNOWLEDGED' ? observed : null;
      });
  } else if (phase === 'reconcile') {
    result = await read(admin, `${statusPath}/reconcile`, {method: 'POST'});
  } else result = await read(admin, statusPath);
  checkpoints.value.lastActualTopUpStatus = result; checkpoints.save();
  return {status: 'TOKEN_ONLY_ACKNOWLEDGED_NO_DOLLAR_OR_TURN_INCREASE', topUpId: request.topUpId,
    result: requireTokenOnlyAcknowledgement(result, plan)};
}

export async function runTokenOnlyTopUp(options) {
  process.umask(0o077);
  const request = privateJson(options.request); requireTokenOnlyRequest(request);
  const state = path.resolve(options.state), receipts = path.join(state, 'brain-journey');
  const checkpoints = new BrainCheckpoints(receipts, `token-only-${request.topUpId}.private.json`);
  const lock = path.join(receipts, '.running');
  const handle = openSync(lock, 'wx', 0o600); writeFileSync(handle, String(process.pid)); closeSync(handle);
  let admin;
  try {
    const fixture = loadFixture(state), apiBase = options.api ?? 'http://127.0.0.1:19888';
    admin = new Api(apiBase, {receiptDir: path.join(receipts, 'admin-api'), redactValues: [fixture.credentials.password]});
    const installation = await read(admin, '/api/platform/installation');
    requireThat(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL' && installation.setupRequired === false,
      'LOCAL_INSTALLATION_NOT_READY', 'Only the initialized local SELF_HOSTED installation may run this helper.');
    await admin.login(fixture.credentials.email, fixture.credentials.password, 'PLATFORM_ADMIN');
    const identity = {apiBase, customerId: fixture.bootstrap.customerId, ownerUserId: fixture.bootstrap.ownerUserId};
    if (checkpoints.value.installation) same(checkpoints.value.installation, identity);
    else { checkpoints.value.installation = identity; checkpoints.save(); }
    return await tokenOnlyTopUp({admin, checkpoints}, request, options.phase ?? 'plan');
  } catch (error) {
    const result = {status: 'BLOCKED', code: error instanceof JourneyBlocked ? error.code : 'ACTUAL_API_OR_ASSERTION_FAILURE',
      detail: error instanceof JourneyBlocked ? error.message : 'Inspect the private API receipt; no write was replayed.', topUpId: request.topUpId};
    privateWrite(receipts, `token-only-block-${request.topUpId}.private.json`, result); return result;
  } finally {
    try { await admin?.logout(); } finally { unlinkSync(lock); }
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  const {values} = parseArgs({options: Object.fromEntries(['state', 'request', 'phase', 'api'].map(name => [name, {type: 'string'}]))});
  assert.ok(path.isAbsolute(values.state ?? '') && path.isAbsolute(values.request ?? ''), 'Private absolute state/request paths required');
  const result = await runTokenOnlyTopUp(values);
  console.log(JSON.stringify(result));
  if (result.status === 'BLOCKED') process.exitCode = 2;
}
