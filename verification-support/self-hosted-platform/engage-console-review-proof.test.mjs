import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {existingUiIdentity} from './engage-console-review-proof.mjs';

function original() {
  const scope = {customerId: 'cus-unit', brainId: 'brain-unit', targetProfileId: 'target-unit', releaseId: 'release-unit',
    consumerId: 'consumer-unit', installationId: 'awi_pub_unit', appSlug: 'knowledge-unit', appUrl: 'https://knowledge-unit.apps.unit.test'};
  return {...scope, schemaVersion: 'loomai-local-engage-ui-create-v1', status: 'INCOMPLETE_NO_RETRY',
    failures: ['OWNER_LOGOUT_UNCONFIRMED'], checks: {baselineAppCount: 0}, screenshots: Array(6).fill('unit.png'),
    createIdempotencyKey: 'actual-unit-key', createRequest: {consumerId: scope.consumerId},
    createResponse: {installationId: scope.installationId}, connection: {consumerId: scope.consumerId, customerId: scope.customerId,
      status: 'ACTIVE', boundDeploymentId: scope.brainId, boundTargetProfileId: scope.targetProfileId, boundReleaseId: scope.releaseId, bindingRevision: 1},
    installation: {...scope, deploymentId: scope.brainId, status: 'DRAFT', deliveryMode: 'standalone', interactionPolicy: 'public',
      experiencePackCode: 'generic-workspace', authProfileCode: 'none', connectionProfileCode: 'runtime-anonymous-direct', allowedOrigins: [scope.appUrl]},
    networkFailures: [{method: 'GET', path: '/api/deployments/brain-unit/desk', status: 403}]};
}

test('narrow reconciliation preserves confirmed original UI identity and its incomplete status', () => {
  const value = original(); assert.equal(existingUiIdentity(value), value);
  assert.equal(value.status, 'INCOMPLETE_NO_RETRY');
  assert.deepEqual(value.failures, ['OWNER_LOGOUT_UNCONFIRMED']);
});

test('unknown write outcome, another app/release or unexpected authorization failure cannot be relabeled', () => {
  for (const mutate of [value => { value.failures = ['UI_WRITE_FAILED']; }, value => { value.createResponse.installationId = 'other'; },
    value => { value.connection.boundReleaseId = 'other'; }, value => { value.installation.status = 'ACTIVE'; },
    value => { value.networkFailures = [{method: 'POST', path: '/api/platform/customers/c/apps', status: 403}]; },
    value => { value.status = 'PASS'; }]) {
    const value = original(); mutate(value); assert.throws(() => existingUiIdentity(value));
  }
});

test('review runner has no create, activation or publication authority and keeps adoption separate', () => {
  const source = readFileSync(new URL('./engage-console-review-proof.mjs', import.meta.url), 'utf8');
  assert.ok(source.includes('firstCreateUiVerified: false'));
  assert.ok(!source.includes("status = 'PASS'"));
  assert.ok(!source.includes('engage-ui-create-receipt.private.json'));
  assert.ok(source.includes('!priorReview && url.pathname === reviewPath && reviewArmed && reviewCount === 0'));
  assert.ok(source.includes('reviewNotRepeated = true'));
});
