import assert from 'node:assert/strict';
import {closeSync, existsSync, mkdirSync, openSync, unlinkSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {pathToFileURL} from 'node:url';
import {Api, Checkpoints, digest, loadFixture, poll, privateJson, privateWrite, readEnv} from './journey-api.mjs';
import {validateRuntimeArtifact} from './brain-journey.mjs';
import {reviewCaOverlayArtifact} from './runtime-artifact-review.mjs';

const TARGET = 'dtp-self-hosted-staging';
const RATE_CARD = 'openai-gpt4omini-gpt54mini-embedding3small-20261024-v2';
const MODELS = ['gpt-4o-mini', 'gpt-5.4-mini', 'gpt-5.4-mini-2026-03-17', 'text-embedding-3-small'];
const CONFIG = ['actionsConfig', 'entityConfig', 'routingConfig', 'providerConfig', 'securityConfig', 'promptConfig',
  'knowledgeSourceConfig', 'shellConfig', 'marketplaceDatasetConfig', 'behaviorConfig'];
const KEY_FILE = path.join(os.homedir(), '.codex/private/loomai-customer-indexing-20261201/installation/local.env');

export function options(argv) {
  const result = {state: path.join(os.homedir(), '.codex/private/loomai-self-hosted-01079'), api: 'http://127.0.0.1:19888', stage: 'inspect', keyEnv: KEY_FILE};
  const seen = new Set();
  for (let index = 0; index < argv.length; index += 2) {
    const key = {'--state': 'state', '--api': 'api', '--artifact': 'artifact', '--receipts': 'receipts', '--stage': 'stage', '--key-env': 'keyEnv',
      '--approval-ref': 'approvalRef', '--retry-failed-release': 'retryFailedRelease', '--retry-blocked-release': 'retryBlockedRelease', '--apply-command': 'applyCommand',
      '--upgrade-source-artifact': 'upgradeSourceArtifact', '--tls-receipt': 'tlsReceipt'}[argv[index]];
    assert.ok(key && argv[index + 1], 'Use --state PATH --artifact PATH --receipts PATH --stage inspect|prepare|retry-review|install|author|all');
    assert.ok(!seen.has(key), `Duplicate option ${argv[index]}`); seen.add(key);
    result[key] = argv[index + 1];
  }
  assert.ok(['inspect', 'prepare', 'retry-review', 'install', 'author', 'all'].includes(result.stage));
  if (result.retryFailedRelease || result.retryBlockedRelease || result.upgradeSourceArtifact || result.applyCommand || result.stage === 'retry-review') {
    assert.match(result.retryFailedRelease ?? '', /^rel-[a-f0-9]{8}$/, 'Name the exact known failed release with --retry-failed-release');
    assert.match(result.applyCommand ?? '', /^[a-z0-9][a-z0-9-]{0,63}$/, 'A retry requires a new explicit --apply-command identifier');
    assert.ok(['retry-review', 'install', 'all'].includes(result.stage), 'Retry options are only valid for retry-review, install or all');
    if (result.retryBlockedRelease) assert.match(result.retryBlockedRelease, /^rel-[a-f0-9]{8}$/, 'Name the latest known pre-apply-blocked release');
    if (result.upgradeSourceArtifact) {
      assert.match(result.upgradeSourceArtifact, /^dsa-[a-f0-9]{8}$/, 'Name the explicit complete upgraded source artifact');
      assert.ok(result.artifact, 'An upgrade requires its actual private registry manifest record via --artifact');
    }
  }
  result.state = path.resolve(result.state);
  if (result.approvalRef) assert.match(result.approvalRef, /^owner-request:[a-z0-9-]{6,90}$/);
  result.receipts = path.resolve(result.receipts ?? path.join(result.state, 'assistant-journey'));
  if (result.upgradeSourceArtifact) result.tlsReceipt = path.resolve(result.tlsReceipt ?? path.join(result.state, 'lab-tls.private.json'));
  return result;
}

export function runtimeArtifact(record) {
  // The server publisher may supply only the immutable reference, unlike lab overlays.
  if (!record.serviceName && !record.artifactRole && record.imageTag) {
    record = {...record, ...validateRuntimeArtifact(record)};
  }
  assert.equal(record.serviceName, 'ai-fabric-runtime'); assert.equal(record.artifactRole, 'RUNTIME');
  assert.equal(record.digestKind, 'registry-repository-manifest', 'Actual registry manifest evidence is required, not a Docker config ID');
  assert.match(record.manifestReference ?? '', /^localhost:15000\/runtime(?:[a-z0-9._/-]*)?@sha256:[a-f0-9]{64}$/);
  assert.equal(record.manifestReference, `${record.imageRepository}@${record.imageDigest}`);
  assert.notEqual(record.imageDigest, record.sourceImageId, 'Docker config identity cannot stand in for a registry manifest');
  assert.ok(record.imageTag, 'The actual locally published tag is required');
  assert.ok(record.capabilityManifest && typeof record.capabilityManifest === 'object', 'Image-extracted capabilityManifest is required');
  assert.equal(record.capabilityManifest.schemaVersion, 'loomai-runtime-capabilities-v1');
  assert.equal(record.capabilityManifest.aiFabricVersion, '0.8.74');
  return {repository: record.imageRepository, digest: record.imageDigest, tag: record.imageTag,
    manifest: record.capabilityManifest, observedAt: record.observedAt, gitCommitSha: record.gitCommitSha, buildRunId: record.buildRunId, record};
}

export function completeArtifact(candidate, artifact) {
  return candidate.imageRepository === artifact.repository && candidate.imageDigest === artifact.digest && candidate.artifactRole === 'RUNTIME'
    && /^[a-f0-9]{40}$/.test(candidate.gitCommitSha ?? '') && typeof candidate.buildRunId === 'string' && candidate.buildRunId.trim().length > 0
    && candidate.capabilityManifest?.aiFabricVersion === artifact.manifest.aiFabricVersion;
}

function configuration(draft) { return Object.fromEntries(CONFIG.map(key => [key, draft[key]])); }
export function assertOnlyPromptChanged(before, after, expected) {
  assert.equal(after.promptConfig.systemPrompt, expected, 'The requested exact prompt was not saved');
  assert.ok(after.revisionNumber >= before.revisionNumber, 'The publication revision must not go backwards');
  assert.notEqual(after.promptConfig.systemPrompt, before.promptConfig.systemPrompt, 'Qualification must save a real requested change');
  assert.ok(after.updatedAt !== before.updatedAt && Number.isFinite(Date.parse(after.updatedAt))
    && Date.parse(after.updatedAt) >= Date.parse(before.updatedAt), 'The persisted edit timestamp must advance');
  const left = configuration(before), right = configuration(after);
  left.promptConfig = {...left.promptConfig}; right.promptConfig = {...right.promptConfig};
  delete left.promptConfig.systemPrompt; delete right.promptConfig.systemPrompt;
  assert.deepEqual(right, left, 'The assistant changed settings outside the requested single prompt field');
}

export async function publishedAssistantVersion(admin, checkpoints, deploymentId, frameworkVersion) {
  if (!checkpoints.value.steps.publish) {
    const draft = (await admin.request(`/api/deployments/${deploymentId}/draft`)).value;
    assert.equal(draft.providerConfig.aiStateStorageMode, 'MANAGED_POSTGRES', 'A fresh assistant must have durable AI state');
    assert.equal(draft.securityConfig.targetScopedAuthorityEnabled, true);
    await checkpoints.once('publish', {deploymentId, draftId: draft.id}, async () =>
      (await admin.request(`/api/deployment-drafts/${draft.id}/publish`, {method: 'POST'})).value);
  }
  const publication = checkpoints.value.steps.publish;
  assert.equal(publication.state, 'CONFIRMED', 'Publication has an uncertain outcome; inspect actual history without republishing');
  const recorded = publication.result;
  assert.ok(recorded?.id && recorded.sourceDraftId && recorded.configHash, 'Confirmed publication must retain its original version, source draft and configuration hash');
  assert.equal(recorded.deploymentId, deploymentId);
  assert.equal(publication.fingerprint, digest({deploymentId, draftId: recorded.sourceDraftId}), 'Original publication source identity changed');
  // Publication creates a new editable draft. Only the immutable version history can attest the already-confirmed publication.
  const versions = (await admin.request(`/api/deployments/${deploymentId}/versions`)).value;
  const actual = versions.find(version => version.id === recorded.id);
  assert.ok(actual, 'The confirmed published version is missing from actual history');
  for (const field of ['id', 'deploymentId', 'sourceDraftId', 'configHash', 'aiFabricFrameworkVersion'])
    assert.equal(actual[field], recorded[field], `Confirmed published ${field} changed`);
  assert.equal(actual.status, 'PUBLISHED'); assert.equal(actual.aiFabricFrameworkVersion, frameworkVersion);
  return actual;
}

export async function confirmedRelease(admin, deploymentId, releaseId) {
  return poll(async () => {
    const releases = (await admin.request(`/api/deployments/${deploymentId}/releases`)).value;
    const release = releases.find(item => item.id === releaseId);
    assert.ok(release, 'Applied release disappeared');
    assert.ok(!release.status.includes('FAILED') && !['CANCELLED', 'REJECTED', 'APPLIED_UNVERIFIED', 'PRE_APPLY_BLOCKED'].includes(release.status),
      `Actual release stopped at ${release.status}; inspect private verification evidence, do not replay`);
    return release;
  }, release => release.status === 'APPLIED_VERIFIED' && release.verificationStatus === 'PASSED',
  {label: 'the real assistant release and verification', timeoutMs: 15 * 60_000, intervalMs: 3000});
}

export async function reviewFailedAssistantApply(admin, checkpoints, input, selectedTarget, selectedArtifact) {
  assert.match(input.retryFailedRelease ?? '', /^rel-[a-f0-9]{8}$/);
  assert.match(input.applyCommand ?? '', /^[a-z0-9][a-z0-9-]{0,63}$/);
  if (input.retryBlockedRelease) assert.match(input.retryBlockedRelease, /^rel-[a-f0-9]{8}$/);
  assert.ok(!checkpoints.value.steps[`apply-retry-${input.applyCommand}`], 'This apply command already has an outcome; resume install or choose a new reviewed command');
  const scope = checkpoints.value.preparedAssistant;
  const original = checkpoints.value.steps.apply;
  assert.ok(scope && original?.state === 'CONFIRMED', 'Retry requires the retained original preparation and confirmed apply checkpoint');
  assert.equal(scope.targetProfileId, TARGET);
  const command = {deploymentId: scope.deploymentId, versionId: scope.versionId, sourceArtifactId: scope.sourceArtifactId, targetProfileId: TARGET};
  assert.equal(original.fingerprint, digest(command), 'Original apply scope changed');
  const known = new Map(Object.entries(checkpoints.value.steps)
    .filter(([name, step]) => (name === 'apply' || name.startsWith('apply-retry-')) && step.state === 'CONFIRMED')
    .map(([, step]) => [step.result?.id, step.result]));
  const approvedSources = new Set([scope.sourceArtifactId]);
  for (const proof of Object.values(checkpoints.value.applyReviews ?? {})) {
    if (proof.sourceUpgrade && proof.originalPreparedAssistant && digest(proof.originalPreparedAssistant) === digest(scope)
      && proof.scope?.deploymentId === scope.deploymentId && proof.scope.versionId === scope.versionId
      && proof.scope.targetProfileId === TARGET && proof.scope.grantId === scope.grantId
      && proof.sourceUpgrade.toSourceArtifactId === proof.scope.sourceArtifactId && proof.sourceUpgrade.toImageDigest === proof.scope.imageDigest)
      approvedSources.add(proof.scope.sourceArtifactId);
  }
  const matchesScope = release => release?.deploymentId === scope.deploymentId && release.deploymentVersionId === scope.versionId
    && release.targetProfileId === TARGET && approvedSources.has(release.sourceArtifactId);
  assert.ok(matchesScope(known.get(input.retryFailedRelease)), 'The named failure needs its own confirmed exact-scope apply receipt');
  assert.equal(checkpoints.value.steps.install?.state, 'CONFIRMED');
  assert.equal(checkpoints.value.steps.install.result.deploymentId, scope.deploymentId);
  const brain = (await admin.request('/api/deployments')).value.find(item => item.id === scope.deploymentId);
  assert.ok(brain?.templateId === 'managed-configuration-assistant' && brain.binding?.customerPlatformManaged === true,
    'Only this run\'s internal managed assistant may be retried');
  assert.equal(checkpoints.value.steps.publish?.state, 'CONFIRMED', 'A retry cannot publish a replacement version');
  const version = await publishedAssistantVersion(admin, checkpoints, scope.deploymentId,
    checkpoints.value.steps.publish.result.aiFabricFrameworkVersion);
  assert.equal(version.id, scope.versionId);
  const grant = checkpoints.value.steps['finite-company-grant'];
  assert.equal(grant?.state, 'CONFIRMED'); assert.equal(grant.result.grantId, scope.grantId);
  assert.equal(checkpoints.value.grantRequest?.customerId, brain.binding.customerId);
  assert.equal(checkpoints.value.grantRequest.targetProfileId, TARGET);
  assert.deepEqual(grant.result.lifetimeCredits, checkpoints.value.grantRequest.credits);
  const quota = (await admin.request(`/api/deployments/provider-usage/grants/${encodeURIComponent(scope.grantId)}/quota`)).value;
  assert.deepEqual(quota.lifetimeAllocated, checkpoints.value.grantRequest.credits, 'Retry cannot replace or increase the finite grant');
  const registered = (await admin.request('/api/deployment-provider/source-artifacts?serviceName=ai-fabric-runtime')).value;
  const source = registered.find(item => item.id === scope.sourceArtifactId);
  assert.ok(source?.serviceName === 'ai-fabric-runtime' && /^localhost:15000\/runtime(?:[a-z0-9._/-]*)?$/.test(source.imageRepository ?? '')
    && completeArtifact(source, {repository: source.imageRepository, digest: scope.imageDigest,
    manifest: {aiFabricVersion: version.aiFabricFrameworkVersion}}), 'The retained artifact must still have complete actual provenance');
  let applyScope = scope, sourceUpgrade;
  if (input.upgradeSourceArtifact) {
    const artifact = selectedArtifact ?? runtimeArtifact(privateJson(path.resolve(input.artifact)));
    const upgraded = registered.find(item => item.id === input.upgradeSourceArtifact);
    assert.ok(upgraded?.serviceName === 'ai-fabric-runtime' && completeArtifact(upgraded, artifact)
      && upgraded.id !== source.id && upgraded.imageDigest !== source.imageDigest
      && upgraded.capabilityManifest.aiFabricVersion === version.aiFabricFrameworkVersion,
    'The explicit upgrade must have a new actual manifest digest and complete provenance for the same framework');
    const compatible = (await admin.request(`/api/deployments/${scope.deploymentId}/versions/${version.id}/compatible-source-artifacts`)).value;
    assert.ok(compatible.some(item => item.id === upgraded.id), 'The upgraded artifact must pass normal compatibility for the retained published version');
    applyScope = {...scope, sourceArtifactId: upgraded.id, imageDigest: upgraded.imageDigest};
    const overlay = reviewCaOverlayArtifact(artifact.record, source, privateJson(path.resolve(input.tlsReceipt)),
      privateJson(path.join(input.state, 'outer-identity.json')));
    assert.equal(overlay.toImageDigest, upgraded.imageDigest);
    assert.equal(artifact.record.gitCommitSha, upgraded.gitCommitSha); assert.equal(artifact.record.buildRunId, upgraded.buildRunId);
    sourceUpgrade = {...overlay, toSourceArtifactId: upgraded.id, compatibleVersionId: version.id};
  }
  const target = selectedTarget ?? (await admin.request('/api/deployment-provider/target-profiles')).value.find(item => item.id === TARGET);
  assert.ok(target?.id === TARGET && target.active === true && target.providerType === 'COOLIFY' && target.credentialRefId === 'self-hosted-coolify'
    && target.environmentName === 'staging' && target.resourceDefaults?.runtimeDatabaseMode === 'COOLIFY_POSTGRES'
    && /@sha256:[a-f0-9]{64}$/.test(target.resourceDefaults.runtimeDatabaseImage ?? ''), 'Exact registered local target and pinned managed PostgreSQL required');
  const releases = (await admin.request(`/api/deployments/${scope.deploymentId}/releases`)).value;
  const failed = releases.find(release => release.id === input.retryFailedRelease), latest = releases[0];
  const terminalFailure = release => release?.status === 'FAILED' && release.provisioningStatus === 'FAILED' && release.currentStepKey === 'apply_failed';
  const preApplyBlocked = release => release?.status === 'PRE_APPLY_BLOCKED' && release.provisioningStatus === 'BLOCKED'
    && release.currentStepKey === 'preflight_verification';
  assert.ok(terminalFailure(failed) && latest?.id === (input.retryBlockedRelease ?? input.retryFailedRelease)
    && (input.retryBlockedRelease ? preApplyBlocked(latest) : terminalFailure(latest))
    && releases.every(release => known.get(release.id)?.sourceArtifactId === release.sourceArtifactId
      && matchesScope(release) && (terminalFailure(release) || preApplyBlocked(release))),
  'Name the latest known terminal failure or pre-apply block and its original failed resource owner; unknown, active or different-scope releases block retry');
  const resources = (await admin.request('/api/deployment-provider/resources?' + new URLSearchParams({providerType: 'COOLIFY',
    deploymentId: scope.deploymentId, targetProfileId: TARGET, refresh: 'false'}))).value;
  const roles = new Map([['APPLICATION', 'runtime'], ['CONNECTOR_APPLICATION', 'connector'], ['RUNTIME_POSTGRES_DATABASE', 'runtime']]);
  assert.ok(resources.length === roles.size && new Set(resources.map(resource => resource.resourceKind)).size === roles.size
    && resources.every(resource => resource.deploymentId === scope.deploymentId && resource.targetProfileId === TARGET
      && resource.providerType === 'COOLIFY' && roles.has(resource.resourceKind) && resource.releaseId === failed.id),
  'Only the failed assistant\'s exact runtime, connector and Postgres handles may exist');
  for (const field of ['id', 'providerResourceUuid'])
    assert.equal(new Set(resources.map(resource => resource[field])).size, roles.size, 'Each owned resource must have a distinct identity');
  assert.equal(new Set(resources.map(resource => resource.metadata?.ownershipReceiptId)).size, roles.size, 'Each owned resource needs its own creation receipt');
  const runtime = resources.find(resource => resource.resourceKind === 'APPLICATION');
  const text = value => typeof value === 'string' && value.trim().length > 0;
  const nativeObservations = [];
  for (const resource of resources) {
    const metadata = resource.metadata ?? {}, database = resource.resourceKind === 'RUNTIME_POSTGRES_DATABASE';
    const name = database ? metadata.databaseName : metadata.applicationName;
    assert.ok(text(resource.id) && text(resource.providerResourceUuid) && text(metadata.ownershipReceiptId) && text(name)
      && metadata.serviceRole === roles.get(resource.resourceKind) && text(resource.providerProjectUuid)
      && text(resource.providerEnvironmentUuid) && text(resource.providerServerUuid)
      && resource.providerProjectUuid === metadata.projectUuid && resource.providerEnvironmentUuid === metadata.environmentUuid
      && resource.providerProjectUuid === runtime.providerProjectUuid && resource.providerEnvironmentUuid === runtime.providerEnvironmentUuid
      && resource.providerServerUuid === target.providerConfig?.serverUuid && text(target.providerConfig?.destinationUuid)
      && resource.status !== 'DELETED', 'Every retained handle needs its own scoped creation receipt, role and exact shared placement');
    if (database) {
      assert.ok(metadata.databaseMode === 'MANAGED_POSTGRES' && text(metadata.postgresDatabase) && text(metadata.postgresUser)
        && text(metadata.passwordSecretName), 'Retain the owned managed Postgres binding and its existing credential reference');
    } else {
      assert.ok(metadata.sourceArtifactId === scope.sourceArtifactId && metadata.imageRepository === source.imageRepository
        && metadata.imageDigest === scope.imageDigest && metadata.sourceGitCommit === source.gitCommitSha,
      'Both applications must retain the published artifact provenance');
    }
    const observed = (await admin.request(`/api/deployment-provider/resources/${encodeURIComponent(resource.id)}/status`)).value;
    const details = observed?.details ?? {};
    const optionalPlacementMatches = (keys, expected) => keys.every(key => details[key] == null || details[key] === expected);
    assert.ok(observed?.handleId === resource.id && observed.providerType === 'COOLIFY' && observed.providerResourceUuid === resource.providerResourceUuid
      && details.uuid === resource.providerResourceUuid && details.name === name
      && optionalPlacementMatches(['projectUuid', 'project_uuid'], resource.providerProjectUuid)
      && optionalPlacementMatches(['environmentUuid', 'environment_uuid'], resource.providerEnvironmentUuid),
    'Each native observation must match its retained identity and disclosed placement');
    const nativeStatus = String(observed.observedStatus ?? '').toLowerCase();
    if (database) {
      // The status API exposes database identity, not server/destination placement; core apply still validates the authoritative receipt.
      assert.ok(details.postgresDatabase === metadata.postgresDatabase && details.postgresUser === metadata.postgresUser
        && ['running:healthy', 'healthy'].includes(nativeStatus), 'The existing Postgres database must remain healthy with the same database and user');
    } else {
      assert.ok(details.serverUuid === resource.providerServerUuid && details.destinationUuid === target.providerConfig.destinationUuid
        && ['exited', 'stopped', 'created'].includes(nativeStatus.split(':')[0]),
      'Both provisional applications must match native placement and must not be running');
    }
    nativeObservations.push(observed);
  }
  return {observedAt: new Date().toISOString(), scope: applyScope, originalPreparedAssistant: scope,
    ...(sourceUpgrade ? {sourceUpgrade} : {}), retryFailedRelease: input.retryFailedRelease,
    ...(input.retryBlockedRelease ? {retryBlockedRelease: input.retryBlockedRelease} : {}), applyCommand: input.applyCommand,
    originalApplyCheckpoint: original, previousReleaseIds: releases.map(release => release.id), releases, resources, nativeObservations, quota,
    runtimeDatabaseMode: target.resourceDefaults.runtimeDatabaseMode, runtimeDatabaseImage: target.resourceDefaults.runtimeDatabaseImage,
    ownershipEvidence: 'SCOPED_HANDLE_RECEIPT_REFERENCE_AND_NATIVE_READ_ONLY_IDENTITY',
    authoritativeReceiptValidation: 'REQUIRED_BY_CORE_NORMAL_APPLY', databasePreserved: true, lifecycleSubmitted: false};
}

async function installAssistant(admin, checkpoints, input, bootstrap, {provision = true} = {}) {
  if (!checkpoints.value.grantRequest) assert.ok(input.approvalRef, 'Supply the owner approval reference for this new USD 1 test grant');
  else if (input.approvalRef) assert.equal(input.approvalRef, checkpoints.value.grantRequest.ownerApprovalEvidenceRef, 'Do not change the approval on a retained grant');
  assert.ok(input.artifact, '--artifact must name the private actual runtime registry/manifest record');
  const artifact = runtimeArtifact(privateJson(path.resolve(input.artifact)));
  const env = readEnv(path.resolve(input.keyEnv));
  const providerKey = env.OPENAI_API_KEY ?? env.AI_PROVIDERS_OPENAI_API_KEY;
  assert.ok(providerKey?.trim(), 'The explicitly supplied private company OpenAI key is missing');
  admin.redactValues.push(providerKey);
  const targets = (await admin.request('/api/deployment-provider/target-profiles')).value;
  const target = targets.find(item => item.id === TARGET);
  assert.ok(target?.active && target.providerType === 'COOLIFY' && target.credentialRefId === 'self-hosted-coolify'
    && target.environmentName === 'staging', 'Exact installer-registered local staging target required');
  if (!checkpoints.value.steps.install) {
    const deployments = (await admin.request('/api/deployments')).value;
    assert.ok(!deployments.some(item => item.templateId === 'managed-configuration-assistant'),
      'An assistant already exists outside this run; do not replace its provider key, wallet or draft');
  }
  const installed = await checkpoints.once('install', {targetProfileId: TARGET}, async () =>
    (await admin.request('/api/configuration-assistant/managed-brain/install-local', {method: 'POST', body: {targetProfileId: TARGET}})).value);
  const deploymentId = installed.deploymentId;
  const brain = (await admin.request('/api/deployments')).value.find(item => item.id === deploymentId);
  assert.ok(brain, 'The installed assistant is missing from the authorized deployment list');
  assert.equal(brain.templateId, 'managed-configuration-assistant');
  assert.equal(brain.binding.customerPlatformManaged, true);
  assert.notEqual(brain.binding.customerId, bootstrap.customerId, 'System assistant must not adopt the workspace owner identity');
  const keyName = `LOCAL_ASSISTANT_OPENAI_${checkpoints.value.runId.replaceAll('-', '').toUpperCase()}`;
  await checkpoints.once('company-key', {deploymentId, keyName, credentialSha256: digest(providerKey)}, async () =>
    (await admin.request(`/api/platform/secrets/deployment-overrides/${keyName}`, {method: 'PUT', body:
      {secretPurpose: 'OPENAI_API_KEY', value: providerKey, deploymentId, cleanupPolicy: 'DELETE_ON_HARD_DELETE'}})).value);
  await checkpoints.once('company-key-binding', {deploymentId, keyName}, async () =>
    (await admin.request(`/api/deployments/${deploymentId}/provider-secret-bindings`, {method: 'PUT', body:
      {secretPurpose: 'OPENAI_API_KEY', bindingMode: 'REQUIRE_OVERRIDE', secretName: keyName}})).value);
  const bindings = (await admin.request(`/api/deployments/${deploymentId}/provider-secret-bindings`)).value;
  privateWrite(input.receipts, 'assistant-provider-binding.private.json', admin.sanitize(bindings));
  if (!checkpoints.value.grantRequest) {
    checkpoints.value.grantRequest = {id: `local-assistant-${checkpoints.value.runId}`, campaignId: `local-assistant-${checkpoints.value.runId}`,
      customerId: brain.binding.customerId, targetProfileId: TARGET, environment: 'staging',
      credits: {chatAttempts: 20, totalTokens: 500000, costNanoUsd: 1000000000}, expiresAt: new Date(Date.now() + 24 * 3600_000).toISOString(),
      binding: {provider: 'openai', modelIds: MODELS, secretPurpose: 'OPENAI_API_KEY'}, rateCardReference: RATE_CARD,
      ownerApprovalEvidenceRef: input.approvalRef, payerRef: 'installation-owned-openai'};
    checkpoints.save();
  }
  const grant = await checkpoints.once('finite-company-grant', checkpoints.value.grantRequest, async () =>
    (await admin.request('/api/deployments/provider-usage/grants', {method: 'POST', body: checkpoints.value.grantRequest})).value);
  assert.deepEqual(grant.lifetimeCredits, checkpoints.value.grantRequest.credits);
  const registered = (await admin.request('/api/deployment-provider/source-artifacts?serviceName=ai-fabric-runtime')).value;
  const retainedSourceId = checkpoints.value.preparedAssistant?.sourceArtifactId;
  const requestedSourceId = input.upgradeSourceArtifact ?? retainedSourceId;
  assert.ok(!input.upgradeSourceArtifact || retainedSourceId, 'An explicit upgrade requires the retained original preparation');
  let source = registered.find(item => (!requestedSourceId || item.id === requestedSourceId) && completeArtifact(item, artifact));
  assert.ok(!requestedSourceId || source, 'The exact complete artifact registration is missing; do not substitute another source');
  if (!source) {
    assert.match(artifact.gitCommitSha ?? '', /^[a-f0-9]{40}$/, 'Await the complete actual artifact registration; do not reuse an incomplete same-digest record');
    assert.ok(artifact.buildRunId?.trim(), 'Truthful dirty-build provenance is required before artifact registration');
    source = await checkpoints.once('register-artifact', {reference: artifact.repository + '@' + artifact.digest, manifest: artifact.manifest,
      gitCommitSha: artifact.gitCommitSha, buildRunId: artifact.buildRunId}, async () =>
    (await admin.request('/api/deployment-provider/source-artifacts', {method: 'POST', body: {serviceName: 'ai-fabric-runtime',
      artifactType: 'DOCKER_IMAGE', artifactRole: 'RUNTIME', imageRepository: artifact.repository, imageTag: artifact.tag,
      imageDigest: artifact.digest, capabilityManifest: artifact.manifest, gitCommitSha: artifact.gitCommitSha, buildRunId: artifact.buildRunId}})).value);
  }
  assert.equal(source.imageDigest, artifact.digest); assert.equal(source.capabilityManifest.aiFabricVersion, artifact.manifest.aiFabricVersion);
  const version = await publishedAssistantVersion(admin, checkpoints, deploymentId, artifact.manifest.aiFabricVersion);
  const compatible = (await admin.request(`/api/deployments/${deploymentId}/versions/${version.id}/compatible-source-artifacts`)).value;
  assert.ok(compatible.some(item => item.id === source.id), 'The actual runtime artifact does not satisfy the published assistant');
  const prepared = {deploymentId, versionId: version.id, sourceArtifactId: source.id,
    imageDigest: artifact.digest, targetProfileId: TARGET, grantId: grant.grantId};
  if (input.upgradeSourceArtifact) {
    assert.deepEqual({...prepared, sourceArtifactId: retainedSourceId, imageDigest: checkpoints.value.preparedAssistant.imageDigest},
      checkpoints.value.preparedAssistant, 'An artifact upgrade cannot change the retained deployment, published version, target or grant');
    assert.notEqual(source.id, retainedSourceId); assert.notEqual(artifact.digest, checkpoints.value.preparedAssistant.imageDigest);
  } else if (checkpoints.value.preparedAssistant) assert.deepEqual(prepared, checkpoints.value.preparedAssistant, 'Retained assistant preparation changed; do not replace its version, artifact or grant');
  else { checkpoints.value.preparedAssistant = prepared; checkpoints.save(); }
  if (!provision) return {...checkpoints.value.preparedAssistant, status: 'PUBLISHED_NOT_APPLIED', verificationStatus: 'NOT_RUN'};
  const applyStep = input.retryFailedRelease ? `apply-retry-${input.applyCommand}` : 'apply';
  if (input.retryFailedRelease && !checkpoints.value.steps[applyStep]) {
    const proof = await reviewFailedAssistantApply(admin, checkpoints, input, target, artifact);
    assert.deepEqual(proof.scope, prepared, 'Reviewed apply scope differs from the exact selected artifact');
    checkpoints.value.applyReviews = {...checkpoints.value.applyReviews, [applyStep]: proof}; checkpoints.save();
    privateWrite(input.receipts, `assistant-apply-review-${input.applyCommand}.private.json`, proof);
  }
  const applied = await checkpoints.once(applyStep, {deploymentId, versionId: version.id, sourceArtifactId: source.id, targetProfileId: TARGET,
    ...(input.retryFailedRelease ? {retryFailedRelease: input.retryFailedRelease} : {}),
    ...(input.retryBlockedRelease ? {retryBlockedRelease: input.retryBlockedRelease} : {})}, async () =>
    (await admin.request(`/api/deployments/${deploymentId}/apply/${version.id}?` + new URLSearchParams({targetProfileId: TARGET, sourceArtifactId: source.id}),
      {method: 'POST', headers: {'Idempotency-Key': `assistant-journey-${checkpoints.value.runId}${input.retryFailedRelease ? `-${input.applyCommand}` : ''}`}})).value);
  const release = await confirmedRelease(admin, deploymentId, applied.id);
  assert.equal(release.sourceArtifactId, source.id); assert.equal(release.targetProfileId, TARGET);
  const operation = (await admin.request(`/api/deployment-operations/releases/${release.id}`)).value;
  assert.equal(operation.providerUsageMode, 'CUSTOMER_KEY', 'No TEAM_AUTHORIZED or hosted funding bypass is permitted');
  const quota = (await admin.request(`/api/deployments/provider-usage/grants/${grant.grantId}/quota`)).value;
  assert.deepEqual(quota.lifetimeAllocated, checkpoints.value.grantRequest.credits);
  checkpoints.value.verifiedAssistant = {deploymentId, releaseId: release.id, versionId: version.id, sourceArtifactId: source.id,
    imageDigest: artifact.digest, targetProfileId: TARGET, grantId: grant.grantId, status: release.status, verificationStatus: release.verificationStatus};
  checkpoints.save();
  privateWrite(input.receipts, 'assistant-release.private.json', {release, operation, quota});
  return checkpoints.value.verifiedAssistant;
}

async function savedTurn(owner, checkpoints, sessionId, mode, text) {
  const key = mode.toLowerCase();
  const query = `Update and save only promptConfig.systemPrompt in this editable test Brain to exactly this text: ${JSON.stringify(text)}. `
    + 'Leave every other setting unchanged. Do not publish or deploy. Complete only after the requested draft value has actually been saved.';
  const sent = await checkpoints.once(`turn-${key}`, {sessionId, mode, query}, async () =>
    (await owner.request(`/api/configuration-assistant/sessions/${sessionId}/turns`, {method: 'POST',
      headers: {'Idempotency-Key': `${key}-${checkpoints.value.runId}`}, body: {query, previewOnly: false, sourceIds: [], operationIds: [],
        executionMode: mode, validationFeedback: {enabled: false, maxCorrections: 0}, editorContext: {section: 'INSTRUCTIONS', selectedDefinitionIds: []}}})).value);
  const turnId = sent.turns.at(-1)?.id;
  assert.ok(turnId, 'The actual authoring turn was not created');
  const session = await poll(async () => {
    const current = (await owner.request(`/api/configuration-assistant/sessions/${sessionId}`)).value;
    const turn = current.turns.find(item => item.id === turnId);
    assert.ok(turn, 'The actual turn disappeared');
    if (['FAILED', 'BLOCKED', 'CANCELLED', 'NEEDS_INPUT', 'PAUSED', 'EXPLAIN', 'PREVIEW'].includes(turn.status))
      throw Error(`Actual ${mode} turn stopped at ${turn.status}; inspect its private receipt without replaying`);
    return current;
  }, current => current.turns.find(item => item.id === turnId)?.status === 'SAVED',
  {label: `${mode} real runtime draft save`, timeoutMs: mode === 'AUTONOMOUS' ? 15 * 60_000 : 180000});
  const turn = session.turns.find(item => item.id === turnId);
  assert.equal(session.engine, 'CONFIGURED_BRAIN'); assert.equal(turn.executionMode, mode);
  let receipt = turn.receipt, diff = turn.diff, actualOperations = turn.operations;
  if (mode === 'AUTONOMOUS') {
    assert.equal(session.goal.state, 'COMPLETE');
    const operations = (await owner.request(`/api/configuration-assistant/sessions/${sessionId}/goals/${turn.goalId}/operations?offset=0&limit=20`)).value;
    privateWrite(checkpoints.dir, 'autonomous-operations.private.json', operations);
    assert.equal(operations.goalId, turn.goalId);
    assert.equal(operations.hasMore, false);
    const writes = operations.operations.filter(item => item.action === 'authoring_update_draft' && item.status === 'EXECUTED');
    assert.equal(writes.length, 1, 'This one-field qualification requires one actual executed draft write');
    receipt = writes[0].receipt; diff = writes[0].diff; actualOperations = writes;
  }
  assert.equal(receipt?.published, false); assert.ok(receipt?.savedAt && receipt?.draftId);
  assert.ok(diff?.length && actualOperations?.length, 'A successful candidate check or narration is not a save receipt');
  return {session, turn, receipt, receiptSource: mode === 'AUTONOMOUS' ? 'GOAL_OPERATION' : 'TURN'};
}

async function author(owner, admin, checkpoints, input, bootstrap) {
  assert.ok(checkpoints.value.verifiedAssistant, 'First complete --stage install and retain its verified release checkpoint');
  const verified = checkpoints.value.verifiedAssistant;
  const release = await confirmedRelease(admin, verified.deploymentId, verified.releaseId);
  assert.equal(release.sourceArtifactId, verified.sourceArtifactId);
  const status = (await owner.request('/api/configuration-assistant/status')).value;
  assert.equal(status.ready, true, 'Enable the two assistant flags only after the verified binding, using the local callback');
  assert.equal(status.engine, 'CONFIGURED_BRAIN'); assert.equal(status.autonomousEnabled, true);
  const brain = await checkpoints.once('owner-test-brain', {name: `Assistant local journey ${checkpoints.value.runId}`, templateCode: 'standard'}, async () =>
    (await owner.request('/api/self-hosted/brains', {method: 'POST', body: {name: `Assistant local journey ${checkpoints.value.runId}`, templateCode: 'standard'}})).value);
  assert.equal(brain.binding.customerId, bootstrap.customerId);
  assert.notEqual(brain.id, verified.deploymentId);
  const session = await checkpoints.once('owner-session', {resourceKind: 'DEPLOYMENT_DRAFT', resourceId: brain.id, task: 'BEHAVIOUR'}, async () =>
    (await owner.request('/api/configuration-assistant/sessions', {method: 'POST', body:
      {resourceKind: 'DEPLOYMENT_DRAFT', resourceId: brain.id, task: 'BEHAVIOUR'}})).value);
  assert.equal(session.resourceId, brain.id);
  const prompt = `You help the local Harbor qualification team. Qualification reference ${checkpoints.value.runId}.`;
  for (const [mode, expected] of [['BOUNDED', prompt], ['AUTONOMOUS', prompt + ' Ask one concise question when required business details are missing.']]) {
    const key = mode.toLowerCase();
    if (checkpoints.value[`${key}Verified`]) continue;
    if (!checkpoints.value[`${key}Before`]) {
      checkpoints.value[`${key}Before`] = (await owner.request(`/api/deployments/${brain.id}/draft`)).value;
      checkpoints.save();
    }
    const observed = await savedTurn(owner, checkpoints, session.id, mode, expected);
    assert.equal(observed.receipt.resourceId, brain.id);
    const after = (await owner.request(`/api/deployments/${brain.id}/draft`)).value;
    assert.equal(observed.receipt.draftId, after.id);
    assertOnlyPromptChanged(checkpoints.value[`${key}Before`], after, expected);
    checkpoints.value[`${key}Verified`] = {sessionId: session.id, turnId: observed.turn.id, receipt: observed.receipt, receiptSource: observed.receiptSource,
      revisionBefore: checkpoints.value[`${key}Before`].revisionNumber, revisionAfter: after.revisionNumber};
    checkpoints.save(); privateWrite(input.receipts, `${key}-saved.private.json`, observed);
  }
  assert.deepEqual((await owner.request(`/api/deployments/${brain.id}/versions`)).value, []);
  assert.deepEqual((await owner.request(`/api/deployments/${brain.id}/releases`)).value, []);
  const retained = (await owner.request(`/api/configuration-assistant/sessions/${session.id}`)).value;
  assert.ok(retained.turns.some(turn => turn.id === checkpoints.value.boundedVerified.turnId && turn.status === 'SAVED'));
  assert.ok(retained.turns.some(turn => turn.id === checkpoints.value.autonomousVerified.turnId && turn.status === 'SAVED'));
  return {testBrainId: brain.id, quickEdit: checkpoints.value.boundedVerified, autonomous: checkpoints.value.autonomousVerified,
    historyRetained: true, testBrainPublished: false};
}

export async function main(argv = process.argv.slice(2)) {
  const input = options(argv);
  mkdirSync(input.receipts, {recursive: true, mode: 0o700});
  const lockPath = path.join(input.receipts, '.assistant-journey.lock');
  const lock = openSync(lockPath, 'wx', 0o600);
  const checkpoints = new Checkpoints(input.receipts, 'assistant-checkpoints.private.json');
  const admin = new Api(input.api, {receiptDir: path.join(input.receipts, 'admin-api')}), owner = new Api(input.api, {receiptDir: path.join(input.receipts, 'owner-api')});
  let outcome = {stage: input.stage, productionChanged: false, realQuickEditVerified: false, realAutonomousVerified: false};
  try {
    await poll(async () => {
      try {
        const response = await fetch(admin.base + '/actuator/health/readiness', {redirect: 'error', signal: AbortSignal.timeout(5000)});
        return response.ok && (await response.json()).status === 'UP';
      } catch { return false; }
    }, ready => ready, {label: 'local API readiness before any mutation', timeoutMs: 120000});
    const {value: installation} = await admin.request('/api/platform/installation');
    assert.equal(installation.mode, 'SELF_HOSTED'); assert.equal(installation.customerIdentityProvider, 'LOCAL'); assert.equal(installation.setupRequired, false);
    const {credentials, bootstrap} = loadFixture(input.state);
    assert.ok(credentials.email && credentials.password && credentials.ownerEmail && credentials.ownerPassword, 'Full private admin and owner installation fixture required');
    await admin.login(credentials.email, credentials.password, 'PLATFORM_ADMIN');
    await owner.login(credentials.ownerEmail, credentials.ownerPassword, 'CUSTOMER_ADMIN');
    if (input.stage === 'inspect') {
      outcome.targets = (await admin.request('/api/deployment-provider/target-profiles')).value.filter(target => target.id.startsWith('dtp-self-hosted-')).map(target =>
        ({id: target.id, active: target.active, credentialRefId: target.credentialRefId}));
      outcome.assistantStatus = (await owner.request('/api/configuration-assistant/status')).value;
      outcome.artifactRecordPresent = !!input.artifact && existsSync(path.resolve(input.artifact));
    }
    if (input.stage === 'retry-review') {
      const proof = await reviewFailedAssistantApply(admin, checkpoints, input);
      privateWrite(input.receipts, `assistant-retry-review-${input.applyCommand}.private.json`, proof);
      outcome.assistant = {deploymentId: proof.scope.deploymentId, failedReleaseId: proof.retryFailedRelease,
        sourceArtifactId: proof.scope.sourceArtifactId, imageDigest: proof.scope.imageDigest,
        status: 'RETRY_REVIEW_PASSED_NOT_APPLIED', lifecycleSubmitted: false};
    }
    if (['prepare', 'install', 'all'].includes(input.stage))
      outcome.assistant = await installAssistant(admin, checkpoints, input, bootstrap, {provision: input.stage !== 'prepare'});
    if (['author', 'all'].includes(input.stage)) {
      outcome.authoring = await author(owner, admin, checkpoints, input, bootstrap);
      outcome.realQuickEditVerified = true; outcome.realAutonomousVerified = true;
    }
    outcome.status = input.stage === 'retry-review' ? 'RETRY_REVIEW_PASSED_NOT_APPLIED' : 'PASSED';
  } catch (error) {
    outcome.status = 'INCOMPLETE'; outcome.failure = admin.sanitize(owner.sanitize(error.message));
    process.exitCode = 1;
  } finally {
    for (const client of [owner, admin]) {
      try { await client.logout(); } catch { outcome.logoutUnconfirmed = true; process.exitCode = 1; }
    }
    outcome.completedAt = new Date().toISOString();
    privateWrite(input.receipts, 'assistant-result.private.json', outcome);
    closeSync(lock); unlinkSync(lockPath);
    console.log(JSON.stringify(outcome));
  }
  return outcome;
}

if (process.argv[1] && pathToFileURL(path.resolve(process.argv[1])).href === import.meta.url) await main();
