import assert from 'node:assert/strict';
import {mkdtempSync, rmSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {BrainCheckpoints, qualificationDocument, reconcileAppliedRelease, requireReleaseProgress, reviewFailedApply, validateRuntimeArtifact} from './brain-journey.mjs';

const artifact = () => ({registryManifestReference: `localhost:15000/runtime@sha256:${'a'.repeat(64)}`,
  digestKind: 'registry-repository-manifest', sourceImageId: `sha256:${'b'.repeat(64)}`,
  capabilityManifest: {schemaVersion: 'loomai-runtime-capabilities-v1', aiFabricVersion: '0.8.74',
    supportedBehaviorTypes: ['CONVERSATIONAL'], capabilities: ['ai-fabric-core', 'ai-fabric-chat-session']}});

test('pre-apply verification blocks terminate observation without retrying', () => {
  assert.throws(() => requireReleaseProgress({status: 'PRE_APPLY_BLOCKED'}), {code: 'RELEASE_NOT_VERIFIED'});
  assert.throws(() => requireReleaseProgress({status: 'FAILED'}), {code: 'RELEASE_NOT_VERIFIED'});
  assert.doesNotThrow(() => requireReleaseProgress({status: 'PRE_APPLY_VERIFYING'}));
});

test('uses the native manifest digest rather than the image configuration ID', () => {
  const result = validateRuntimeArtifact(artifact());
  assert.equal(result.imageDigest, `sha256:${'a'.repeat(64)}`);
  assert.equal(result.gitCommitSha, undefined);
  assert.equal(result.buildRunId, undefined);
});

test('rejects configuration IDs masquerading as registry digests', () => {
  assert.throws(() => validateRuntimeArtifact({...artifact(), sourceImageId: `sha256:${'a'.repeat(64)}`}),
    {code: 'NATIVE_MANIFEST_DIGEST_REQUIRED'});
});

test('rejects a digest without the actual image capability manifest', () => {
  assert.throws(() => validateRuntimeArtifact({...artifact(), capabilityManifest: undefined}),
    {code: 'IMAGE_CAPABILITY_MANIFEST_REQUIRED'});
});

test('preserves explicitly supplied dirty-build provenance without fabricating it', () => {
  const result = validateRuntimeArtifact({...artifact(), gitCommitSha: 'c'.repeat(40), buildRunId: 'local-jarhash-dirty'});
  assert.equal(result.gitCommitSha, 'c'.repeat(40));
  assert.equal(result.buildRunId, 'local-jarhash-dirty');
});

test('confirmed commands are read from receipts without repeating the write', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'brain-journey-test-'));
  try {
    const checkpoints = new BrainCheckpoints(dir, 'checkpoints.private.json');
    await checkpoints.once('original', {version: 1}, async () => ({id: 'original-result'}));
    const result = await checkpoints.once('original', {version: 1}, () => assert.fail('write repeated'));
    assert.equal(result.id, 'original-result');
    await checkpoints.once('explicit-new-command', {version: 2}, async () => ({id: 'new-result'}));
    assert.equal(checkpoints.value.steps.original.result.id, 'original-result');
  } finally { rmSync(dir, {recursive: true, force: true}); }
});

test('an uncertain command is never replayed when real-state reconciliation finds nothing', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'brain-journey-test-'));
  try {
    const checkpoints = new BrainCheckpoints(dir, 'checkpoints.private.json');
    await assert.rejects(checkpoints.once('apply', {version: 1}, async () => { throw Error('transport interrupted'); }));
    await assert.rejects(checkpoints.once('apply', {version: 1}, () => assert.fail('write repeated'), async () => null),
      {code: 'UNCERTAIN_COMMAND'});
    assert.equal(checkpoints.value.steps.apply.state, 'PENDING');
  } finally { rmSync(dir, {recursive: true, force: true}); }
});

test('uncertain commands can reconcile only the same scoped input', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'brain-journey-test-'));
  try {
    const checkpoints = new BrainCheckpoints(dir, 'checkpoints.private.json');
    await assert.rejects(checkpoints.once('apply', {version: 1}, async () => { throw Error('transport interrupted'); }));
    await assert.rejects(checkpoints.once('apply', {version: 2}, () => assert.fail('write repeated'), async () => ({id: 'wrong'})));
    const result = await checkpoints.once('apply', {version: 1}, () => assert.fail('write repeated'), async () => ({id: 'observed'}));
    assert.equal(result.id, 'observed');
    assert.equal(checkpoints.value.steps.apply.reconciled, true);
  } finally { rmSync(dir, {recursive: true, force: true}); }
});

test('qualification facts are fresh per run and visibly fictional', () => {
  const first = qualificationDocument('12345678-0000-4000-8000-000000000000');
  const second = qualificationDocument('abcdef12-0000-4000-8000-000000000000');
  assert.notEqual(first.code, second.code);
  assert.notEqual(first.deposit, second.deposit);
  assert.match(first.content, /fictional policy/);
  assert.ok(first.content.includes(String(first.deposit)) && first.content.includes(String(first.notice)));
});

function failedRetryFixture() {
  const scope = {brainId: 'dep-unit-test', versionId: 'ver-unit-test', sourceArtifactId: 'dsa-unit-test', imageDigest: `sha256:${'a'.repeat(64)}`};
  const failed = {id: 'rel-22222222', deploymentId: scope.brainId, deploymentVersionId: scope.versionId,
    targetProfileId: 'dtp-self-hosted-staging', sourceArtifactId: scope.sourceArtifactId,
    status: 'FAILED', provisioningStatus: 'FAILED', currentStepKey: 'apply_failed'};
  const blocked = {...failed, id: 'rel-11111111', status: 'PRE_APPLY_BLOCKED', provisioningStatus: 'BLOCKED', currentStepKey: 'preflight_verification'};
  const target = {id: failed.targetProfileId, active: true, providerType: 'COOLIFY',
    providerConfig: {serverUuid: 'server-unit-test', destinationUuid: 'destination-unit-test'},
    resourceDefaults: {runtimeDatabaseMode: 'COOLIFY_POSTGRES', runtimeDatabaseImage: `postgres@sha256:${'b'.repeat(64)}`}};
  const app = {id: 'handle-unit-test', deploymentId: scope.brainId, targetProfileId: failed.targetProfileId,
    releaseId: failed.id, providerType: 'COOLIFY', resourceKind: 'APPLICATION', providerResourceUuid: 'app-unit-test',
    providerProjectUuid: 'project-unit-test', providerEnvironmentUuid: 'environment-unit-test', providerServerUuid: 'server-unit-test',
    metadata: {ownershipReceiptId: 'receipt-unit-test', applicationName: 'runtime-unit-test', projectUuid: 'project-unit-test',
      environmentUuid: 'environment-unit-test', sourceArtifactId: scope.sourceArtifactId, imageDigest: scope.imageDigest}};
  const observed = {handleId: app.id, providerType: 'COOLIFY', providerResourceUuid: app.providerResourceUuid,
    observedStatus: 'exited:unhealthy', details: {uuid: app.providerResourceUuid, name: app.metadata.applicationName,
      serverUuid: app.providerServerUuid, destinationUuid: target.providerConfig.destinationUuid,
      project_uuid: app.providerProjectUuid, environment_uuid: app.providerEnvironmentUuid}};
  const fixture = {scope, failed, blocked, target, app, observed, releases: [failed, blocked], resources: [app], calls: []};
  const api = actor => ({request: async (resource, {method = 'GET'} = {}) => {
    assert.equal(method, 'GET', 'Retry review must not issue API mutations');
    fixture.calls.push({actor, resource, method});
    if (resource === '/api/deployment-provider/target-profiles') return {value: [fixture.target]};
    if (resource === `/api/deployments/${scope.brainId}/releases`) return {value: fixture.releases};
    if (resource.startsWith('/api/deployment-provider/resources?')) return {value: fixture.resources};
    const retained = fixture.additionalObservations?.find(observation => resource === `/api/deployment-provider/resources/${observation.handleId}/status`);
    if (retained) return {value: retained};
    if (resource === `/api/deployment-provider/resources/${app.id}/status`) return {value: fixture.observed};
    assert.fail(`Unexpected review request: ${resource}`);
  }});
  fixture.context = {owner: api('owner'), admin: api('admin'), applyCommand: 'fixed-storage-contract', supersedeFailedRelease: failed.id,
    checkpoints: {value: {steps: {'release-preflight': {state: 'CONFIRMED', result: structuredClone(blocked)},
      'release-old-storage': {state: 'CONFIRMED', result: structuredClone(failed)}}}}};
  return fixture;
}

test('failed apply review uses only GETs and retains both terminal releases and native proof', async () => {
  const fixture = failedRetryFixture();
  const proof = await reviewFailedApply(fixture.context, fixture.scope);
  assert.equal(proof.lifecycleSubmitted, false);
  assert.deepEqual(proof.previousReleaseIds, [fixture.failed.id, fixture.blocked.id]);
  assert.deepEqual(proof.nativeObservations, [fixture.observed]);
  assert.equal(proof.authoritativeReceiptValidation, 'REQUIRED_BY_CORE_NORMAL_APPLY');
  assert.equal(fixture.calls.length, 4);
  assert.equal(fixture.calls[1].actor, 'owner');
  assert.equal(fixture.failed.status, 'FAILED');
  assert.equal(fixture.blocked.status, 'PRE_APPLY_BLOCKED');
});

test('failed apply review requires the named failed receipt and an explicit new command', async () => {
  for (const mutate of [f => { delete f.context.applyCommand; }, f => { delete f.context.supersedeFailedRelease; },
    f => { f.context.supersedeFailedRelease = 'rel-33333333'; }]) {
    const fixture = failedRetryFixture(); mutate(fixture);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), error =>
      ['FAILED_RELEASE_REVIEW_REQUIRED', 'FAILED_RELEASE_RECEIPT_REQUIRED'].includes(error.code));
    assert.equal(fixture.calls.length, 0);
  }
});

test('failed apply review rejects active unknown or different-scope releases', async () => {
  for (const mutate of [f => { f.failed.status = 'PROVISIONING'; }, f => { f.failed.provisioningStatus = 'ACTIVE'; },
    f => { f.failed.currentStepKey = 'run_verification'; }, f => { f.failed.deploymentVersionId = 'ver-other'; },
    f => { f.failed.sourceArtifactId = 'dsa-other'; }, f => { f.failed.deploymentId = 'dep-other'; },
    f => { f.failed.targetProfileId = 'dtp-self-hosted-production'; }, f => { f.releases.unshift({...f.failed, id: 'rel-33333333'}); }]) {
    const fixture = failedRetryFixture(); mutate(fixture);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), {code: 'FAILED_RELEASE_SCOPE_CHANGED'});
    assert.equal(fixture.calls.some(call => call.resource.endsWith('/status')), false);
  }
});

test('failed apply review rejects absent mutable or inactive database prerequisites', async () => {
  for (const mutate of [f => { f.target.active = false; }, f => { f.target.resourceDefaults.runtimeDatabaseMode = 'NONE'; },
    f => { f.target.resourceDefaults.runtimeDatabaseImage = 'postgres:latest'; }]) {
    const fixture = failedRetryFixture(); mutate(fixture);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), {code: 'LOCAL_POSTGRES_TARGET_PENDING'});
  }
});

test('failed apply review rejects foreign additional or unreceipted provider resources', async () => {
  for (const mutate of [f => { f.app.deploymentId = 'dep-other'; }, f => { f.app.releaseId = f.blocked.id; },
    f => { f.app.targetProfileId = 'dtp-self-hosted-production'; }, f => { f.resources.push({...f.app, id: 'second-app'}); },
    f => { f.resources.push({...f.app, resourceKind: 'RUNTIME_POSTGRES_DATABASE'}); },
    f => { delete f.app.metadata.ownershipReceiptId; }, f => { f.app.metadata.projectUuid = 'other-project'; },
    f => { f.app.metadata.environmentUuid = 'other-environment'; }, f => { f.app.metadata.sourceArtifactId = 'other-artifact'; },
    f => { f.app.metadata.imageDigest = `sha256:${'c'.repeat(64)}`; }]) {
    const fixture = failedRetryFixture(); mutate(fixture);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), error =>
      ['FAILED_RESOURCE_SCOPE_CHANGED', 'FAILED_RESOURCE_RECEIPT_REQUIRED'].includes(error.code));
    assert.equal(fixture.calls.some(call => call.resource.endsWith('/status')), false);
  }
});

test('failed apply review requires exact non-running native identity and placement', async () => {
  for (const mutate of [f => { f.observed.handleId = 'other-handle'; }, f => { f.observed.providerResourceUuid = 'other-app'; },
    f => { f.observed.details.uuid = 'other-app'; }, f => { f.observed.details.name = 'other-name'; },
    f => { f.observed.details.serverUuid = 'other-server'; }, f => { delete f.observed.details.destinationUuid; },
    f => { f.observed.details.project_uuid = 'other-project'; }, f => { f.observed.details.environment_uuid = 'other-environment'; },
    f => { f.observed.observedStatus = 'running:healthy'; }, f => { f.observed.observedStatus = 'unknown'; }]) {
    const fixture = failedRetryFixture(); mutate(fixture);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), {code: 'FAILED_NATIVE_RESOURCE_NOT_PROVEN'});
    assert.ok(fixture.calls.every(call => call.method === 'GET'));
  }
});

test('uncertain new apply reconciles only releases absent from its retained review baseline', () => {
  const fixture = failedRetryFixture();
  const baseline = fixture.releases.map(release => release.id);
  assert.equal(reconcileAppliedRelease(fixture.releases, fixture.scope, baseline), null);
  const accepted = {...fixture.failed, id: 'rel-33333333', status: 'APPLY_REQUESTED'};
  assert.equal(reconcileAppliedRelease([accepted, ...fixture.releases], fixture.scope, baseline), accepted);
  assert.throws(() => reconcileAppliedRelease([accepted, {...accepted, id: 'rel-44444444'}, ...fixture.releases], fixture.scope, baseline),
    {code: 'AMBIGUOUS_RECEIPT'});
  assert.equal(reconcileAppliedRelease([{...accepted, deploymentId: 'dep-other'}, ...fixture.releases], fixture.scope, baseline), null);
});

function retainConnectorAndPostgres(fixture) {
  const previousFailure = structuredClone(fixture.failed);
  fixture.failed = {...previousFailure, id: 'rel-33333333'};
  fixture.releases = [fixture.failed, previousFailure, fixture.blocked];
  fixture.context.supersedeFailedRelease = fixture.failed.id;
  fixture.context.retryResourceSet = 'runtime-connector-postgres';
  fixture.context.checkpoints.value.steps['release-next-failure'] = {state: 'CONFIRMED', result: structuredClone(fixture.failed)};
  const connector = {...structuredClone(fixture.app), id: 'connector-handle', providerResourceUuid: 'connector-app',
    releaseId: fixture.failed.id, resourceKind: 'CONNECTOR_APPLICATION'};
  connector.metadata.ownershipReceiptId = 'connector-owned-receipt';
  connector.metadata.applicationName = 'connector-unit-test';
  delete connector.metadata.imageDigest;
  delete connector.metadata.sourceArtifactId;
  const database = {...structuredClone(fixture.app), id: 'database-handle', providerResourceUuid: 'database-unit-test',
    releaseId: fixture.failed.id, resourceKind: 'RUNTIME_POSTGRES_DATABASE',
    metadata: {ownershipReceiptId: 'database-owned-receipt', databaseName: 'retained-ai-state', databaseMode: 'MANAGED_POSTGRES',
      projectUuid: fixture.app.providerProjectUuid, environmentUuid: fixture.app.providerEnvironmentUuid,
      postgresDatabase: 'ai_state', postgresUser: 'ai_state_owner'}};
  const connectorObservation = {...structuredClone(fixture.observed), handleId: connector.id, providerResourceUuid: connector.providerResourceUuid};
  connectorObservation.details.uuid = connector.providerResourceUuid;
  connectorObservation.details.name = connector.metadata.applicationName;
  const databaseObservation = {handleId: database.id, providerType: 'COOLIFY', providerResourceUuid: database.providerResourceUuid,
    observedStatus: 'running:healthy', details: {uuid: database.providerResourceUuid, name: database.metadata.databaseName,
      postgresDatabase: database.metadata.postgresDatabase, postgresUser: database.metadata.postgresUser,
      project_uuid: database.providerProjectUuid, environment_uuid: database.providerEnvironmentUuid}};
  fixture.resources.push(connector, database);
  fixture.additionalObservations = [connectorObservation, databaseObservation];
  return {connector, database, connectorObservation, databaseObservation};
}

test('failed retry review retains healthy PostgreSQL and non-running applications across known failed generations', async () => {
  const fixture = failedRetryFixture();
  const {database} = retainConnectorAndPostgres(fixture);
  fixture.context.checkpoints.value.steps['company-grant'] = {state: 'CONFIRMED', result: {id: 'original-grant', credits: {totalTokens: 100000}}};
  const before = structuredClone(fixture.context.checkpoints.value);
  const proof = await reviewFailedApply(fixture.context, fixture.scope);
  assert.equal(proof.nativeObservations.length, 3);
  assert.equal(proof.databaseDisposition, 'RETAIN_AND_RECONCILE_THROUGH_CORE');
  assert.equal(proof.nativeObservations.find(observed => observed.handleId === database.id).observedStatus, 'running:healthy');
  assert.equal(proof.resources.find(resource => resource.resourceKind === 'APPLICATION').releaseId, 'rel-22222222');
  assert.equal(proof.supersedeFailedRelease, 'rel-33333333');
  assert.deepEqual(fixture.context.checkpoints.value, before);
  assert.equal(fixture.calls.length, 6);
  assert.ok(fixture.calls.every(call => call.method === 'GET'));
});

test('retained PostgreSQL must be healthy and keep its exact AI-state identity', async () => {
  for (const mutate of [r => { r.databaseObservation.observedStatus = 'running:unhealthy'; },
    r => { r.databaseObservation.observedStatus = 'exited:unhealthy'; },
    r => { r.databaseObservation.details.postgresDatabase = 'other_database'; },
    r => { r.databaseObservation.details.postgresUser = 'other_owner'; },
    r => { r.databaseObservation.providerResourceUuid = 'other_database_uuid'; }]) {
    const fixture = failedRetryFixture(), retained = retainConnectorAndPostgres(fixture); mutate(retained);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), {code: 'FAILED_NATIVE_RESOURCE_NOT_PROVEN'});
    assert.ok(fixture.calls.every(call => call.method === 'GET'));
  }
});

test('retained connector and PostgreSQL cannot introduce foreign receipts or resource scope', async () => {
  for (const mutate of [r => { r.database.metadata.databaseMode = 'CUSTOMER_POSTGRES'; },
    r => { delete r.database.metadata.ownershipReceiptId; }, r => { r.database.releaseId = 'rel-unknown'; },
    r => { r.connector.targetProfileId = 'dtp-self-hosted-production'; }, r => { r.connector.providerProjectUuid = 'other-project'; }]) {
    const fixture = failedRetryFixture(), retained = retainConnectorAndPostgres(fixture); mutate(retained);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), error =>
      ['FAILED_RESOURCE_RECEIPT_REQUIRED', 'FAILED_RESOURCE_SCOPE_CHANGED'].includes(error.code));
    assert.equal(fixture.calls.some(call => call.resource.endsWith('/status')), false);
  }
});

test('three-handle retry cannot silently omit an existing connector or PostgreSQL store', async () => {
  for (const kind of ['APPLICATION', 'CONNECTOR_APPLICATION', 'RUNTIME_POSTGRES_DATABASE']) {
    const fixture = failedRetryFixture(); retainConnectorAndPostgres(fixture);
    fixture.resources = fixture.resources.filter(resource => resource.resourceKind !== kind);
    await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), {code: 'FAILED_RESOURCE_SCOPE_CHANGED'});
    assert.equal(fixture.calls.some(call => call.resource.endsWith('/status')), false);
  }
});

test('latest known pre-apply block can retain three handles owned by prior failed generations', async () => {
  const fixture = failedRetryFixture(); retainConnectorAndPostgres(fixture);
  const priorFailure = fixture.failed;
  const latest = {...priorFailure, id: 'rel-44444444', status: 'PRE_APPLY_BLOCKED', provisioningStatus: 'BLOCKED',
    verificationStatus: 'FAILED', currentStepKey: 'preflight_verification'};
  fixture.releases.unshift(latest);
  fixture.context.checkpoints.value.steps['release-latest-preflight'] = {state: 'CONFIRMED', result: structuredClone(latest)};
  delete fixture.context.supersedeFailedRelease;
  fixture.context.supersedeBlockedRelease = latest.id;
  const proof = await reviewFailedApply(fixture.context, fixture.scope);
  assert.equal(proof.supersedeReleaseId, latest.id);
  assert.equal(proof.supersededReleaseStatus, 'PRE_APPLY_BLOCKED');
  assert.equal(proof.nativeObservations.length, 3);
  assert.equal(proof.resources.find(resource => resource.resourceKind === 'APPLICATION').releaseId, 'rel-22222222');
  assert.equal(proof.resources.find(resource => resource.resourceKind === 'RUNTIME_POSTGRES_DATABASE').releaseId, priorFailure.id);
  assert.ok(proof.resources.every(resource => resource.releaseId !== latest.id));
  assert.ok(fixture.calls.every(call => call.method === 'GET'));
});

test('a blocked attempt cannot confer ownership on a retained provider handle', async () => {
  const fixture = failedRetryFixture(), retained = retainConnectorAndPostgres(fixture);
  const latest = {...fixture.failed, id: 'rel-44444444', status: 'PRE_APPLY_BLOCKED', provisioningStatus: 'BLOCKED',
    verificationStatus: 'FAILED', currentStepKey: 'preflight_verification'};
  fixture.releases.unshift(latest);
  fixture.context.checkpoints.value.steps['release-latest-preflight'] = {state: 'CONFIRMED', result: structuredClone(latest)};
  delete fixture.context.supersedeFailedRelease;
  fixture.context.supersedeBlockedRelease = latest.id;
  retained.database.releaseId = latest.id;
  await assert.rejects(reviewFailedApply(fixture.context, fixture.scope), {code: 'FAILED_RESOURCE_SCOPE_CHANGED'});
  assert.equal(fixture.calls.some(call => call.resource.endsWith('/status')), false);
});
