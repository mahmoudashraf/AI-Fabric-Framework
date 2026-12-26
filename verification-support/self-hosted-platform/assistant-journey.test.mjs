import assert from 'node:assert/strict';
import {mkdtempSync, readFileSync, rmSync, statSync} from 'node:fs';
import {createServer} from 'node:http';
import os from 'node:os';
import path from 'node:path';
import {test} from 'node:test';
import {Api, Checkpoints, digest, privateJson, privateWrite} from './journey-api.mjs';
import {assertOnlyPromptChanged, completeArtifact, confirmedRelease, options, publishedAssistantVersion, reviewFailedAssistantApply, runtimeArtifact} from './assistant-journey.mjs';
import {CA_OVERLAY_FILES} from './runtime-artifact-review.mjs';

test('preparation cannot silently select publication/apply or a remote API', () => {
  assert.equal(options([]).stage, 'inspect');
  assert.equal(options([]).approvalRef, undefined);
  assert.equal(options(['--approval-ref', 'owner-request:example-test']).approvalRef, 'owner-request:example-test');
  assert.throws(() => options(['--approval-ref', 'not-an-approval']));
  assert.equal(options(['--stage', 'prepare']).stage, 'prepare');
  assert.throws(() => options(['--stage', 'unknown']));
  for (const origin of ['http://api.loomai.pro:19888', 'http://127.0.0.1:19888/path', 'http://user@127.0.0.1:19888'])
    assert.throws(() => new Api(origin));
});

test('artifact requires a real runtime repository manifest and extracted capabilities', () => {
  const fixture = {serviceName: 'ai-fabric-runtime', artifactRole: 'RUNTIME', digestKind: 'registry-repository-manifest',
    manifestReference: 'localhost:15000/runtime@sha256:' + 'a'.repeat(64), imageRepository: 'localhost:15000/runtime', imageTag: 'local',
    imageDigest: 'sha256:' + 'a'.repeat(64), capabilityManifest: {schemaVersion: 'loomai-runtime-capabilities-v1', aiFabricVersion: '0.8.74'}};
  assert.equal(runtimeArtifact(fixture).digest, 'sha256:' + 'a'.repeat(64));
  const server = {digestKind:fixture.digestKind, manifestReference:fixture.manifestReference, imageTag:'1.2.1',
    capabilityManifest:{...fixture.capabilityManifest, supportedBehaviorTypes:['CONVERSATIONAL'],
      capabilities:['ai-fabric-core','ai-fabric-chat-session']}};
  assert.equal(runtimeArtifact(server).digest,fixture.imageDigest);
  assert.throws(()=>runtimeArtifact({...server, imageDigest:'sha256:'+'b'.repeat(64)}));
  assert.throws(()=>runtimeArtifact({...server, capabilityManifest:fixture.capabilityManifest}));
  assert.throws(()=>runtimeArtifact({...server, artifactRole:'OTHER'}));
  assert.throws(() => runtimeArtifact({...fixture, digestKind: 'config-image-id'}));
  assert.throws(() => runtimeArtifact({...fixture, manifestReference: 'localhost:15000/packaging-probe@sha256:' + 'a'.repeat(64)}));
  assert.throws(() => runtimeArtifact({...fixture, capabilityManifest: undefined}));
  const artifact = runtimeArtifact(fixture);
  const registered = {imageRepository: fixture.imageRepository, imageDigest: fixture.imageDigest, artifactRole: 'RUNTIME', capabilityManifest: fixture.capabilityManifest};
  assert.equal(completeArtifact(registered, artifact), false);
  const complete = {...registered, id: 'complete', gitCommitSha: 'b'.repeat(40), buildRunId: 'local-jar-truthful-dirty-build'};
  assert.equal(completeArtifact(complete, artifact), true);
  assert.equal([registered, complete].find(candidate => completeArtifact(candidate, artifact)).id, 'complete');
});

test('prompt checks need a persisted edit, not a new publication revision, and unchanged other settings', () => {
  const before = {revisionNumber: 1, updatedAt: '2026-12-01T20:00:00Z', promptConfig: {systemPrompt: 'old', keep: true}, providerConfig: {model: 'retained'}};
  const after = {...before, updatedAt: '2026-12-01T20:01:00Z', promptConfig: {...before.promptConfig, systemPrompt: 'saved'}};
  assertOnlyPromptChanged(before, after, 'saved');
  assert.throws(() => assertOnlyPromptChanged(before, {...after, updatedAt: before.updatedAt}, 'saved'));
  assert.throws(() => assertOnlyPromptChanged(before, {...after, revisionNumber: 0}, 'saved'));
  assert.throws(() => assertOnlyPromptChanged(before, {...after, providerConfig: {model: 'another'}}, 'saved'));
  assert.throws(() => assertOnlyPromptChanged(before, after, 'narrated-not-saved'));
});

test('confirmed checkpoints resume once and uncertain mutations cannot replay', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'loomai-assistant-checkpoint-'));
  try {
    const checkpoints = new Checkpoints(dir, 'state.private.json'); let count = 0;
    await checkpoints.once('confirmed', {operation: 'one'}, async () => ({id: ++count}));
    const resumed = new Checkpoints(dir, 'state.private.json');
    assert.deepEqual(await resumed.once('confirmed', {operation: 'one'}, async () => ({id: ++count})), {id: 1});
    assert.equal(count, 1);
    await assert.rejects(resumed.once('uncertain', {operation: 'two'}, async () => { throw Error('response lost'); }));
    const uncertain = new Checkpoints(dir, 'state.private.json');
    await assert.rejects(uncertain.once('uncertain', {operation: 'two'}, async () => { count++; }), /uncertain outcome/);
    assert.equal(count, 1); assert.equal(statSync(path.join(dir, 'state.private.json')).mode & 0o077, 0);
    privateWrite(dir, 'private.private.json', {confirmed: true}); assert.deepEqual(privateJson(path.join(dir, 'private.private.json')), {confirmed: true});
  } finally { rmSync(dir, {recursive: true, force: true}); }
});

test('publication resume retains the old source draft and reads actual immutable version history without republishing', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'loomai-assistant-publication-'));
  try {
    const checkpoints = new Checkpoints(dir, 'state.private.json');
    const recorded = {id: 'version-original', deploymentId: 'assistant', sourceDraftId: 'draft-original', configHash: 'original-config-hash',
      status: 'PUBLISHED', aiFabricFrameworkVersion: '0.8.74', publishedAt: '2026-12-01T21:15:00.314293103Z'};
    await checkpoints.once('publish', {deploymentId: 'assistant', draftId: 'draft-original'}, async () => recorded);
    const checkpointBefore = structuredClone(checkpoints.value.steps.publish);
    const actual = {...recorded, publishedAt: '2026-12-01T21:15:00.314293Z'};
    const requests = [];
    const admin = {request: async (resource, options) => {
      requests.push({resource, options});
      assert.equal(resource, '/api/deployments/assistant/versions');
      assert.equal(options, undefined);
      return {value: [actual]};
    }};
    assert.deepEqual(await publishedAssistantVersion(admin, checkpoints, 'assistant', '0.8.74'), actual);
    assert.equal(requests.length, 1);
    assert.deepEqual(checkpoints.value.steps.publish, checkpointBefore);
    for (const field of ['sourceDraftId', 'configHash', 'deploymentId', 'aiFabricFrameworkVersion']) {
      await assert.rejects(publishedAssistantVersion({request: async () => ({value: [{...actual, [field]: 'changed'}]})},
        checkpoints, 'assistant', '0.8.74'), /changed/);
    }
    await assert.rejects(publishedAssistantVersion({request: async () => ({value: []})}, checkpoints, 'assistant', '0.8.74'), /missing from actual history/);
  } finally { rmSync(dir, {recursive: true, force: true}); }
});

test('fresh publication happens once even after publication advances the active draft', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'loomai-assistant-fresh-publication-'));
  try {
    const checkpoints = new Checkpoints(dir, 'state.private.json'); let publishes = 0, draftReads = 0;
    const version = {id: 'version-original', deploymentId: 'assistant', sourceDraftId: 'draft-original', configHash: 'original-hash',
      status: 'PUBLISHED', aiFabricFrameworkVersion: '0.8.74'};
    const admin = {request: async (resource, options) => {
      if (resource === '/api/deployments/assistant/draft') {
        draftReads++;
        return {value: {id: publishes ? 'draft-next' : 'draft-original', providerConfig: {aiStateStorageMode: 'MANAGED_POSTGRES'},
          securityConfig: {targetScopedAuthorityEnabled: true}}};
      }
      if (resource === '/api/deployment-drafts/draft-original/publish') {
        assert.equal(options.method, 'POST'); publishes++; return {value: version};
      }
      assert.equal(resource, '/api/deployments/assistant/versions'); return {value: [version]};
    }};
    await publishedAssistantVersion(admin, checkpoints, 'assistant', '0.8.74');
    await publishedAssistantVersion(admin, checkpoints, 'assistant', '0.8.74');
    assert.equal(publishes, 1); assert.equal(draftReads, 1);
  } finally { rmSync(dir, {recursive: true, force: true}); }
});

test('an uncertain publication cannot be replayed or replaced with the current active draft', async () => {
  const checkpoints = {value: {steps: {publish: {state: 'PENDING'}}}};
  let calls = 0;
  await assert.rejects(publishedAssistantVersion({request: async () => { calls++; }}, checkpoints, 'assistant', '0.8.74'), /uncertain outcome/);
  assert.equal(calls, 0);
});

function failedAssistantFixture() {
  const targetId = 'dtp-self-hosted-staging', deploymentId = 'assistant', releaseId = 'rel-79aa4be1';
  const credits = {chatAttempts: 20, totalTokens: 250000, costNanoUsd: 1000000000};
  const version = {id: 'version-original', deploymentId, sourceDraftId: 'draft-original', configHash: 'original-hash',
    status: 'PUBLISHED', aiFabricFrameworkVersion: '0.8.74'};
  const source = {id: 'source-original', serviceName: 'ai-fabric-runtime', artifactRole: 'RUNTIME', imageRepository: 'localhost:15000/runtime',
    imageDigest: 'sha256:' + 'a'.repeat(64), gitCommitSha: 'b'.repeat(40), buildRunId: 'truthful-local-build',
    capabilityManifest: {schemaVersion: 'loomai-runtime-capabilities-v1', aiFabricVersion: '0.8.74'}, promotedAt: '2026-12-01T21:00:00Z'};
  const scope = {deploymentId, versionId: version.id, sourceArtifactId: source.id, imageDigest: source.imageDigest, targetProfileId: targetId, grantId: 'grant-original'};
  const target = {id: targetId, active: true, providerType: 'COOLIFY', credentialRefId: 'self-hosted-coolify', environmentName: 'staging',
    providerConfig: {serverUuid: 'server-original', destinationUuid: 'destination-original'},
    resourceDefaults: {runtimeDatabaseMode: 'COOLIFY_POSTGRES', runtimeDatabaseImage: 'postgres@sha256:' + 'c'.repeat(64)}};
  const failed = {id: releaseId, deploymentId, deploymentVersionId: version.id, sourceArtifactId: source.id, targetProfileId: targetId,
    status: 'FAILED', provisioningStatus: 'FAILED', currentStepKey: 'apply_failed'};
  const checkpoints = {value: {preparedAssistant: scope, grantRequest: {customerId: 'internal-owner', targetProfileId: targetId, credits}, steps: {
    install: {state: 'CONFIRMED', result: {deploymentId}},
    publish: {state: 'CONFIRMED', fingerprint: digest({deploymentId, draftId: version.sourceDraftId}), result: version},
    'finite-company-grant': {state: 'CONFIRMED', result: {grantId: scope.grantId, lifetimeCredits: credits}},
    apply: {state: 'CONFIRMED', fingerprint: digest({deploymentId, versionId: version.id, sourceArtifactId: source.id, targetProfileId: targetId}), result: failed}
  }}};
  const resources = ['APPLICATION', 'CONNECTOR_APPLICATION', 'RUNTIME_POSTGRES_DATABASE'].map((resourceKind, index) => {
    const database = resourceKind === 'RUNTIME_POSTGRES_DATABASE';
    return {id: `handle-${index}`, providerResourceUuid: `native-${index}`, deploymentId, releaseId, targetProfileId: targetId,
      providerType: 'COOLIFY', resourceKind, providerProjectUuid: 'project-original', providerEnvironmentUuid: 'environment-original',
      providerServerUuid: target.providerConfig.serverUuid, status: database ? 'PROVISIONED' : 'DEPLOY_REQUESTED',
      metadata: {ownershipReceiptId: `receipt-${index}`, serviceRole: resourceKind === 'CONNECTOR_APPLICATION' ? 'connector' : 'runtime',
        projectUuid: 'project-original', environmentUuid: 'environment-original', ...(database
          ? {databaseName: 'database-original', databaseMode: 'MANAGED_POSTGRES', postgresDatabase: 'runtime_chat', postgresUser: 'runtime_user', passwordSecretName: 'EXISTING_DATABASE_SECRET'}
          : {applicationName: `application-${index}`, sourceArtifactId: source.id, imageRepository: source.imageRepository,
            imageDigest: source.imageDigest, sourceGitCommit: source.gitCommitSha})}};
  });
  const observations = Object.fromEntries(resources.map(resource => [resource.id, {handleId: resource.id, providerType: 'COOLIFY',
    providerResourceUuid: resource.providerResourceUuid, observedStatus: resource.resourceKind === 'RUNTIME_POSTGRES_DATABASE' ? 'running:healthy' : 'exited:unhealthy',
    details: {uuid: resource.providerResourceUuid, name: resource.metadata.applicationName ?? resource.metadata.databaseName,
      ...(resource.resourceKind === 'RUNTIME_POSTGRES_DATABASE' ? {postgresDatabase: 'runtime_chat', postgresUser: 'runtime_user'}
        : {serverUuid: target.providerConfig.serverUuid, destinationUuid: target.providerConfig.destinationUuid}),
      projectUuid: resource.providerProjectUuid, environmentUuid: resource.providerEnvironmentUuid}}]));
  const releases = [failed], sources = [source], compatible = [source], quota = {lifetimeAllocated: {...credits}}, requests = [];
  const admin = {request: async (resource, requestOptions) => {
    requests.push({resource, requestOptions}); assert.equal(requestOptions, undefined, 'Retry review must never mutate provider resources');
    let value;
    if (resource === '/api/deployments') value = [{id: deploymentId, templateId: 'managed-configuration-assistant', binding: {customerPlatformManaged: true, customerId: 'internal-owner'}}];
    else if (resource === `/api/deployments/${deploymentId}/versions`) value = [version];
    else if (resource === `/api/deployments/provider-usage/grants/${scope.grantId}/quota`) value = quota;
    else if (resource === '/api/deployment-provider/source-artifacts?serviceName=ai-fabric-runtime') value = sources;
    else if (resource === `/api/deployments/${deploymentId}/versions/${version.id}/compatible-source-artifacts`) value = compatible;
    else if (resource === '/api/deployment-provider/target-profiles') value = [target];
    else if (resource === `/api/deployments/${deploymentId}/releases`) value = releases;
    else if (resource.startsWith('/api/deployment-provider/resources?')) value = resources;
    else {
      const handleId = resource.match(/^\/api\/deployment-provider\/resources\/([^/]+)\/status$/)?.[1];
      assert.ok(handleId && observations[handleId], `Unexpected read ${resource}`); value = observations[handleId];
    }
    return {value: structuredClone(value)};
  }};
  return {admin, checkpoints, input: {retryFailedRelease: releaseId, applyCommand: 'provider-role-fix-1'}, target, source, sources, compatible,
    resources, observations, releases, quota, requests};
}

test('failed assistant review preserves the exact runtime, connector, healthy Postgres, version and finite grant using reads only', async () => {
  const fixture = failedAssistantFixture();
  const before = structuredClone(fixture.checkpoints.value), resourcesBefore = structuredClone(fixture.resources);
  const proof = await reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input);
  assert.equal(proof.lifecycleSubmitted, false); assert.equal(proof.databasePreserved, true);
  assert.equal(proof.authoritativeReceiptValidation, 'REQUIRED_BY_CORE_NORMAL_APPLY');
  assert.equal(proof.nativeObservations.length, 3); assert.deepEqual(proof.resources, resourcesBefore);
  assert.deepEqual(proof.originalApplyCheckpoint, before.steps.apply); assert.deepEqual(proof.quota, fixture.quota);
  assert.deepEqual(fixture.checkpoints.value, before); assert.deepEqual(fixture.resources, resourcesBefore);
  assert.equal(fixture.requests.filter(request => request.resource.endsWith('/status')).length, 3);
});

test('failed assistant review rejects missing, additional, duplicate and foreign handles', async () => {
  for (const change of [
    fixture => fixture.resources.pop(),
    fixture => fixture.resources.push({...fixture.resources[0], id: 'extra'}),
    fixture => { fixture.resources[1].resourceKind = 'APPLICATION'; },
    fixture => { fixture.resources[1].id = fixture.resources[0].id; },
    fixture => { fixture.resources[1].providerResourceUuid = fixture.resources[0].providerResourceUuid; },
    fixture => { fixture.resources[1].metadata.ownershipReceiptId = fixture.resources[0].metadata.ownershipReceiptId; },
    ...['deploymentId', 'targetProfileId', 'providerType', 'releaseId'].map(field => fixture => { fixture.resources[2][field] = 'foreign'; })
  ]) {
    const fixture = failedAssistantFixture(); change(fixture);
    await assert.rejects(reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input));
    assert.equal(fixture.requests.some(request => request.requestOptions), false);
  }
});

test('failed assistant review requires per-role receipts, placement and application provenance', async () => {
  for (const change of [
    ...[0, 1, 2].flatMap(index => [
      fixture => { delete fixture.resources[index].metadata.ownershipReceiptId; },
      fixture => { fixture.resources[index].metadata.serviceRole = 'foreign'; },
      fixture => { fixture.resources[index].metadata.projectUuid = 'foreign'; },
      fixture => { fixture.resources[index].providerServerUuid = 'foreign'; },
      fixture => { fixture.resources[index].status = 'DELETED'; }
    ]),
    ...[0, 1].flatMap(index => ['sourceArtifactId', 'imageRepository', 'imageDigest', 'sourceGitCommit'].map(field =>
      fixture => { fixture.resources[index].metadata[field] = 'foreign'; })),
    fixture => { fixture.resources[2].providerProjectUuid = 'foreign'; fixture.resources[2].metadata.projectUuid = 'foreign'; },
    fixture => { fixture.resources[2].metadata.databaseMode = 'CUSTOMER_POSTGRES'; },
    fixture => { delete fixture.resources[2].metadata.passwordSecretName; }
  ]) {
    const fixture = failedAssistantFixture(); change(fixture);
    await assert.rejects(reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input));
  }
});

test('failed assistant review requires stopped native apps and the same healthy native database', async () => {
  for (const change of [
    ...[0, 1].flatMap(index => [
      fixture => { fixture.observations[`handle-${index}`].observedStatus = 'running:healthy'; },
      fixture => { fixture.observations[`handle-${index}`].details.serverUuid = 'foreign'; },
      fixture => { fixture.observations[`handle-${index}`].details.destinationUuid = 'foreign'; }
    ]),
    ...[0, 1, 2].flatMap(index => ['uuid', 'name', 'projectUuid', 'environmentUuid'].map(field =>
      fixture => { fixture.observations[`handle-${index}`].details[field] = 'foreign'; })),
    ...['stopped', 'running:unhealthy', 'unknown'].map(status => fixture => { fixture.observations['handle-2'].observedStatus = status; }),
    fixture => { fixture.observations['handle-2'].details.postgresDatabase = 'foreign'; },
    fixture => { fixture.observations['handle-2'].details.postgresUser = 'foreign'; }
  ]) {
    const fixture = failedAssistantFixture(); change(fixture);
    await assert.rejects(reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input));
  }
});

test('failed assistant review rejects active or unknown releases and changed finite allocation', async () => {
  for (const change of [
    fixture => { fixture.releases[0].status = 'APPLY_REQUESTED'; },
    fixture => { fixture.releases.unshift({...fixture.releases[0], id: 'rel-deadbeef'}); },
    fixture => { fixture.quota.lifetimeAllocated.costNanoUsd++; },
    fixture => { fixture.checkpoints.value.steps['apply-retry-provider-role-fix-1'] = {state: 'PENDING'}; }
  ]) {
    const fixture = failedAssistantFixture(); change(fixture);
    await assert.rejects(reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input));
  }
});

function preApplyBlockedAssistantFixture() {
  const fixture = failedAssistantFixture();
  const blocked = {...fixture.releases[0], id: 'rel-87d20b79', status: 'PRE_APPLY_BLOCKED', provisioningStatus: 'BLOCKED',
    currentStepKey: 'preflight_verification'};
  fixture.checkpoints.value.steps['apply-retry-provider-role-fix-1'] = {state: 'CONFIRMED', result: structuredClone(blocked)};
  fixture.releases.unshift(blocked);
  fixture.input = {...fixture.input, applyCommand: 'tls-cert-fix-1', retryBlockedRelease: blocked.id};
  return fixture;
}

test('known pre-apply block can be superseded while all three handles retain the original failed owner', async () => {
  const fixture = preApplyBlockedAssistantFixture(), before = structuredClone(fixture.checkpoints.value);
  const proof = await reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input);
  assert.equal(proof.retryBlockedRelease, 'rel-87d20b79'); assert.equal(proof.retryFailedRelease, 'rel-79aa4be1');
  assert.deepEqual(proof.previousReleaseIds, ['rel-87d20b79', 'rel-79aa4be1']);
  assert.ok(proof.resources.every(resource => resource.releaseId === 'rel-79aa4be1'));
  assert.equal(proof.databasePreserved, true); assert.equal(proof.lifecycleSubmitted, false);
  assert.deepEqual(fixture.checkpoints.value, before);
});

test('blocked retry requires an explicit latest blocked identity, known exact scope and untouched original handles', async () => {
  for (const change of [
    fixture => { delete fixture.input.retryBlockedRelease; },
    fixture => { fixture.input.retryBlockedRelease = 'rel-deadbeef'; },
    fixture => { delete fixture.checkpoints.value.steps['apply-retry-provider-role-fix-1']; },
    fixture => { fixture.releases[0].deploymentVersionId = 'foreign'; },
    fixture => { fixture.releases[0].targetProfileId = 'foreign'; },
    fixture => { fixture.releases[0].sourceArtifactId = 'foreign'; },
    fixture => { fixture.releases[0].provisioningStatus = 'RUNNING'; },
    fixture => { fixture.releases[0].currentStepKey = 'apply_failed'; },
    fixture => { fixture.resources[2].releaseId = fixture.input.retryBlockedRelease; }
  ]) {
    const fixture = preApplyBlockedAssistantFixture(); change(fixture);
    await assert.rejects(reviewFailedAssistantApply(fixture.admin, fixture.checkpoints, fixture.input));
  }
  assert.equal(options(['--stage', 'retry-review', '--retry-failed-release', 'rel-79aa4be1', '--retry-blocked-release', 'rel-87d20b79',
    '--apply-command', 'tls-cert-fix-1']).retryBlockedRelease, 'rel-87d20b79');
  assert.throws(() => options(['--stage', 'retry-review', '--retry-blocked-release', 'rel-87d20b79', '--apply-command', 'tls-cert-fix-1']));
});

test('release observer stops immediately on pre-apply block without retrying or sleeping', async () => {
  let reads = 0;
  const admin = {request: async resource => {
    reads++; assert.equal(resource, '/api/deployments/assistant/releases');
    return {value: [{id: 'rel-87d20b79', status: 'PRE_APPLY_BLOCKED', verificationStatus: 'FAILED'}]};
  }};
  await assert.rejects(confirmedRelease(admin, 'assistant', 'rel-87d20b79'), /stopped at PRE_APPLY_BLOCKED/);
  assert.equal(reads, 1);
});

function sourceUpgradeFixture(t) {
  const f = preApplyBlockedAssistantFixture();
  const state = mkdtempSync(path.join(os.tmpdir(), 'loomai-assistant-ca-fixture-'));
  t.after(() => rmSync(state, {recursive: true, force: true}));
  f.upgraded = {...f.source, id: 'dsa-1234abcd', imageDigest: 'sha256:' + 'd'.repeat(64),
    buildRunId: 'actual-local-trusted-ca-overlay'};
  f.sources.push(f.upgraded); f.compatible.push(f.upgraded);
  f.input = {...f.input, state, upgradeSourceArtifact: f.upgraded.id, artifact: path.join(state, 'artifact.private.json'), tlsReceipt: path.join(state, 'tls.private.json')};
  f.tls = {schemaVersion: 1, configured: true, installationId: 'test-inner', outerInstallationId: 'test-outer', caFingerprint256: 'test-ca-fingerprint', suffix: 'fixture.test'};
  privateWrite(state, 'tls.private.json', f.tls); privateWrite(state, 'outer-identity.json', {installationId: f.tls.outerInstallationId});
  f.record = {serviceName: 'ai-fabric-runtime', artifactRole: 'RUNTIME', digestKind: 'registry-repository-manifest', imageTag: 'test-ca',
    imageRepository: f.upgraded.imageRepository, imageDigest: f.upgraded.imageDigest,
    sourceImageId: 'sha256:' + 'e'.repeat(64), registryManifestReference: `${f.upgraded.imageRepository}@${f.upgraded.imageDigest}`,
    manifestReference: `${f.upgraded.imageRepository}@${f.upgraded.imageDigest}`, capabilityManifest: f.upgraded.capabilityManifest,
    gitCommitSha: f.upgraded.gitCommitSha, buildRunId: f.upgraded.buildRunId, sourceState: 'LOCAL_UNCOMMITTED_CA_OVERLAY', caOverlay: {
      schemaVersion: 'loomai-local-runtime-ca-overlay-v1', kind: 'TRUST_STORE_ONLY', baseSourceArtifactId: f.source.id,
      baseRegistryManifestReference: `${f.source.imageRepository}@${f.source.imageDigest}`,
      derivedRegistryManifestReference: `${f.upgraded.imageRepository}@${f.upgraded.imageDigest}`, cleanCommittedSource: false,
      installationId: f.tls.installationId, outerInstallationId: f.tls.outerInstallationId, caFingerprint256: f.tls.caFingerprint256,
      files: CA_OVERLAY_FILES.map(file => ({path: file, baseSha256: 'c'.repeat(64), derivedSha256: 'c'.repeat(64)})),
      probes: {origin: `https://api.${f.tls.suffix}`, curl: {passed: true, certificateVerification: true, evidenceSha256: 'a'.repeat(64)},
        java: {passed: true, certificateVerification: true, evidenceSha256: 'b'.repeat(64)}}}};
  privateWrite(state, 'artifact.private.json', f.record);
  f.artifact = runtimeArtifact(f.record);
  return f;
}

test('explicit compatible source upgrade preserves original preparation, publication, grant and all owned resources', async t => {
  const f = sourceUpgradeFixture(t), before = structuredClone(f.checkpoints.value), resourcesBefore = structuredClone(f.resources);
  const proof = await reviewFailedAssistantApply(f.admin, f.checkpoints, f.input, undefined, f.artifact);
  assert.deepEqual(proof.originalPreparedAssistant, before.preparedAssistant);
  assert.deepEqual(proof.scope, {...before.preparedAssistant, sourceArtifactId: f.upgraded.id, imageDigest: f.upgraded.imageDigest});
  assert.equal(proof.sourceUpgrade.fromSourceArtifactId, f.source.id); assert.equal(proof.sourceUpgrade.toSourceArtifactId, f.upgraded.id);
  assert.equal(proof.sourceUpgrade.compatibleVersionId, before.preparedAssistant.versionId);
  assert.deepEqual(f.checkpoints.value, before); assert.deepEqual(f.resources, resourcesBefore);
  assert.ok(f.requests.some(request => request.resource.endsWith('/compatible-source-artifacts')));
});

test('source upgrade rejects incomplete provenance, unchanged digest, mismatched actual image or failed normal compatibility', async t => {
  for (const change of [
    f => { f.upgraded.gitCommitSha = ''; },
    f => { f.upgraded.buildRunId = ''; },
    f => { f.upgraded.imageDigest = f.source.imageDigest; f.artifact.digest = f.source.imageDigest; },
    f => { f.artifact.digest = 'sha256:' + 'e'.repeat(64); },
    f => { f.compatible.splice(1); },
    f => { f.input.upgradeSourceArtifact = 'dsa-deadbeef'; },
    f => { f.upgraded.capabilityManifest = {aiFabricVersion: 'different'}; f.artifact.manifest = f.upgraded.capabilityManifest; },
    f => { f.record.caOverlay.files[0].derivedSha256 = 'f'.repeat(64); },
    f => { f.record.caOverlay.probes.java.certificateVerification = false; },
    f => { f.record.caOverlay.caFingerprint256 = 'foreign'; },
    f => { f.record.caOverlay.outerInstallationId = 'foreign'; }
  ]) {
    const f = sourceUpgradeFixture(t); change(f);
    await assert.rejects(reviewFailedAssistantApply(f.admin, f.checkpoints, f.input, undefined, f.artifact));
  }
  const args = ['--stage', 'retry-review', '--retry-failed-release', 'rel-79aa4be1', '--retry-blocked-release', 'rel-87d20b79',
    '--apply-command', 'tls-cert-fix-1', '--upgrade-source-artifact', 'dsa-1234abcd'];
  assert.throws(() => options(args));
  assert.ok(options([...args, '--artifact', '/private/actual-manifest.json']).tlsReceipt.endsWith('/lab-tls.private.json'));
  assert.equal(options([...args, '--artifact', '/private/actual-manifest.json', '--tls-receipt', '/private/tls.json']).upgradeSourceArtifact, 'dsa-1234abcd');
});

test('a previously reviewed source upgrade may have a new known pre-apply block without transferring original resource ownership', async t => {
  const f = sourceUpgradeFixture(t);
  const proof = await reviewFailedAssistantApply(f.admin, f.checkpoints, f.input, undefined, f.artifact);
  const blocked = {...f.releases[0], id: 'rel-1234abcd', sourceArtifactId: f.upgraded.id};
  f.checkpoints.value.applyReviews = {'apply-retry-tls-cert-fix-1': proof};
  f.checkpoints.value.steps['apply-retry-tls-cert-fix-1'] = {state: 'CONFIRMED', result: structuredClone(blocked)};
  f.releases.unshift(blocked); f.input = {...f.input, applyCommand: 'tls-cert-fix-2', retryBlockedRelease: blocked.id};
  const before = structuredClone(f.checkpoints.value);
  const next = await reviewFailedAssistantApply(f.admin, f.checkpoints, f.input, undefined, f.artifact);
  assert.equal(next.retryBlockedRelease, blocked.id); assert.equal(next.scope.sourceArtifactId, f.upgraded.id);
  assert.ok(next.resources.every(resource => resource.releaseId === 'rel-79aa4be1'));
  assert.deepEqual(f.checkpoints.value, before);
});

test('local transport does not follow redirects and never persists supplied credentials', async () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'loomai-assistant-http-'));
  let redirected = 0;
  const server = createServer((request, response) => {
    if (request.url === '/api/redirect') { response.writeHead(302, {Location: '/api/forbidden'}); response.end(); return; }
    if (request.url === '/api/forbidden') redirected++;
    response.writeHead(200, {'Content-Type': 'application/json'}); response.end(JSON.stringify({message: 'private-test-key', apiKey: 'private-test-key'}));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  try {
    const api = new Api(`http://127.0.0.1:${server.address().port}`, {receiptDir: dir, redactValues: ['private-test-key']});
    await assert.rejects(api.request('/api/redirect'), /no write was retried/);
    assert.equal(redirected, 0);
    await api.request('/api/ok');
    const fs = await import('node:fs');
    for (const name of fs.readdirSync(dir)) assert.ok(!readFileSync(path.join(dir, name), 'utf8').includes('private-test-key'));
  } finally { await new Promise(resolve => server.close(resolve)); rmSync(dir, {recursive: true, force: true}); }
});
