import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {existsSync, lstatSync, mkdirSync, openSync, closeSync, readFileSync, realpathSync, unlinkSync, writeFileSync} from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {parseArgs} from 'node:util';
import {Api, Checkpoints, digest, loadFixture, poll, privateJson, privateWrite, readEnv} from './journey-api.mjs';
import {reviewCaOverlayArtifact, RuntimeArtifactReviewError, sourceArtifactLineage} from './runtime-artifact-review.mjs';

export const TARGET = 'dtp-self-hosted-staging';
export const COMPANY_CREDITS = Object.freeze({chatAttempts: 20, totalTokens: 100000, costNanoUsd: 1000000000});
export const RATE_CARD = 'openai-gpt4omini-gpt54mini-embedding3small-20261024-v2';
const repository = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const defaultKeySource = path.join(os.homedir(), '.codex/private/loomai-customer-indexing-20261201/installation/local.env');
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');
const endpoint = value => encodeURIComponent(value);

export class JourneyBlocked extends Error {
  constructor(code, detail) { super(detail); this.name = 'JourneyBlocked'; this.code = code; }
}
function requireCondition(value, code, detail) {
  if (!value) throw new JourneyBlocked(code, detail);
}
function reviewedArtifact(action) {
  try { return action(); }
  catch (error) {
    if (error instanceof RuntimeArtifactReviewError) throw new JourneyBlocked(error.code, error.message);
    throw error;
  }
}
export function requireReleaseProgress(release) {
  requireCondition(!['PRE_APPLY_BLOCKED', 'FAILED', 'APPLY_FAILED', 'APPLIED_VERIFICATION_FAILED', 'CANCELLED'].includes(release.status),
    'RELEASE_NOT_VERIFIED', `The actual release stopped at ${release.status}; its receipt is retained and no apply was retried.`);
}
function privateDirectory(value) {
  requireCondition(path.isAbsolute(value), 'PRIVATE_PATH_REQUIRED', 'Use an absolute private directory outside the repository.');
  mkdirSync(value, {recursive: true, mode: 0o700});
  const actual = realpathSync(value), entry = lstatSync(value);
  requireCondition(entry.isDirectory() && !entry.isSymbolicLink() && !(entry.mode & 0o077)
    && actual !== repository && !actual.startsWith(repository + path.sep),
  'PRIVATE_PATH_REQUIRED', 'Receipt and state directories must be private and outside the repository.');
  return actual;
}

export class BrainCheckpoints extends Checkpoints {
  async once(name, command, execute, reconcile) {
    const prior = this.value.steps[name];
    if (prior && prior.state !== 'CONFIRMED' && reconcile) {
      assert.equal(prior.fingerprint, digest(command), `Checkpoint ${name} input changed`);
      const actual = await reconcile();
      requireCondition(actual, 'UNCERTAIN_COMMAND', `Reconcile ${name} against the real API before replay; no write was repeated.`);
      this.value.steps[name] = {...prior, state: 'CONFIRMED', confirmedAt: new Date().toISOString(), reconciled: true, result: actual};
      this.save();
      return actual;
    }
    return super.once(name, command, execute);
  }
}

export function validateRuntimeArtifact(artifact) {
  const reference = artifact?.registryManifestReference ?? artifact?.manifestReference;
  requireCondition(!artifact?.registryManifestReference || !artifact.manifestReference || artifact.registryManifestReference === artifact.manifestReference,
    'NATIVE_MANIFEST_DIGEST_REQUIRED', 'Actual native registry manifest-reference fields must agree.');
  const match = typeof reference === 'string' && reference.match(/^(.+\/runtime)@(sha256:[a-f0-9]{64})$/);
  requireCondition(match && (!artifact.serviceName || artifact.serviceName === 'ai-fabric-runtime')
    && (!artifact.artifactRole || artifact.artifactRole === 'RUNTIME'),
    'RUNTIME_ARTIFACT_REQUIRED', 'A packaging probe or image configuration ID is not a runtime artifact.');
  const [, imageRepository, imageDigest] = match;
  requireCondition(artifact.digestKind === 'registry-repository-manifest'
    && (!artifact.imageRepository || artifact.imageRepository === imageRepository)
    && (!artifact.imageDigest || artifact.imageDigest === imageDigest) && imageDigest !== artifact.sourceImageId,
  'NATIVE_MANIFEST_DIGEST_REQUIRED', 'Supply the actual pulled registry repository digest, not a Docker configuration/image ID.');
  const manifest = artifact.capabilityManifest;
  requireCondition(manifest?.schemaVersion === 'loomai-runtime-capabilities-v1'
    && manifest.supportedBehaviorTypes?.includes('CONVERSATIONAL')
    && manifest.capabilities?.includes('ai-fabric-core') && manifest.capabilities?.includes('ai-fabric-chat-session'),
  'IMAGE_CAPABILITY_MANIFEST_REQUIRED', 'Supply the capability manifest extracted from this actual runtime image.');
  return {serviceName: 'ai-fabric-runtime', artifactRole: 'RUNTIME', artifactType: 'DOCKER_IMAGE',
    imageRepository, imageTag: artifact.imageTag ?? 'local', imageDigest,
    capabilityManifest: manifest,
    ...(artifact.gitCommitSha ? {gitCommitSha: artifact.gitCommitSha} : {}),
    ...(artifact.buildRunId ? {buildRunId: artifact.buildRunId} : {})};
}

export function qualificationDocument(runId) {
  const code = `LOCAL-POLICY-${runId.slice(0, 8).toUpperCase()}`;
  const deposit = 150 + Number.parseInt(runId.slice(0, 2), 16);
  const notice = 24 + Number.parseInt(runId.slice(2, 4), 16) % 48;
  return {code, deposit, notice, filename: `${code.toLowerCase()}.txt`,
    content: `Local company qualification policy ${code}\n\nThis fictional policy is approved solely for local installation qualification.\n`
      + `The refundable equipment deposit is GBP ${deposit}. The required cancellation notice is ${notice} hours.\n`
      + 'Saturday equipment collection is available from 10:20 to 14:40. These are test facts, not a live customer policy.\n'};
}

function sameArtifact(actual, wanted) {
  return actual.serviceName === wanted.serviceName && actual.artifactRole === 'RUNTIME'
    && actual.imageRepository === wanted.imageRepository && actual.imageDigest === wanted.imageDigest
    && actual.gitCommitSha === wanted.gitCommitSha && actual.buildRunId === wanted.buildRunId
    && actual.capabilityManifest?.aiFabricVersion === wanted.capabilityManifest.aiFabricVersion
    && wanted.capabilityManifest.capabilities.every(capability => actual.capabilityManifest.capabilities?.includes(capability));
}
async function value(api, resource, options) { return (await api.request(resource, options)).value; }
function oneOrNone(rows, label) {
  requireCondition(rows.length <= 1, 'AMBIGUOUS_RECEIPT', `More than one matching ${label} exists; no arbitrary resource was selected.`);
  return rows[0] ?? null;
}
export function reconcileAppliedRelease(releases, scope, previousReleaseIds = []) {
  return oneOrNone(releases.filter(release => release.deploymentId === scope.brainId
    && release.deploymentVersionId === scope.versionId && release.targetProfileId === TARGET
    && release.sourceArtifactId === scope.sourceArtifactId && !previousReleaseIds.includes(release.id)), 'original apply');
}
async function findBrain(owner, name) {
  return oneOrNone((await value(owner, '/api/deployments')).filter(brain => brain.name === name), 'owned Brain');
}

export async function reviewFailedApply(context, scope, selectedTarget) {
  const {owner, admin, checkpoints} = context;
  const supersedeReleaseId = context.supersedeFailedRelease ?? context.supersedeBlockedRelease;
  const retryResourceSet = context.retryResourceSet ?? 'runtime-only';
  requireCondition(['runtime-only', 'runtime-connector-postgres'].includes(retryResourceSet), 'FAILED_RESOURCE_SET_REQUIRED',
    'Select the exact retained resource set for this known failed release.');
  requireCondition(supersedeReleaseId && context.applyCommand, 'FAILED_RELEASE_REVIEW_REQUIRED',
    'Name the known terminal release and an explicit new apply command; no lifecycle operation was submitted.');
  const known = new Map(Object.entries(checkpoints.value.steps)
    .filter(([name, step]) => (name === 'release' || name.startsWith('release-')) && step.state === 'CONFIRMED')
    .map(([, step]) => [step.result?.id, step.result]));
  const lineage = reviewedArtifact(() => sourceArtifactLineage(checkpoints.value, scope, TARGET));
  const matchesScope = release => release?.deploymentId === scope.brainId
    && release.deploymentVersionId === scope.versionId && release.targetProfileId === TARGET
    && lineage.has(release.sourceArtifactId);
  requireCondition(matchesScope(known.get(supersedeReleaseId))
    && known.get(supersedeReleaseId).sourceArtifactId === scope.sourceArtifactId, 'FAILED_RELEASE_RECEIPT_REQUIRED',
    'The named terminal release must have a confirmed receipt for this exact Brain, version, target and artifact.');
  const target = selectedTarget ?? (await value(admin, '/api/deployment-provider/target-profiles')).find(row => row.id === TARGET);
  requireCondition(target?.active === true && target.providerType === 'COOLIFY'
    && target.resourceDefaults?.runtimeDatabaseMode === 'COOLIFY_POSTGRES'
    && /@sha256:[a-f0-9]{64}$/.test(target.resourceDefaults.runtimeDatabaseImage ?? ''),
  'LOCAL_POSTGRES_TARGET_PENDING', 'The exact local target must retain the reviewed PostgreSQL mode and immutable image pin.');
  const releases = await value(owner, `/api/deployments/${endpoint(scope.brainId)}/releases`);
  const failed = releases[0];
  const terminal = (failed?.status === 'FAILED' && failed.provisioningStatus === 'FAILED' && failed.currentStepKey === 'apply_failed')
    || (failed?.status === 'PRE_APPLY_BLOCKED' && failed.provisioningStatus === 'BLOCKED'
      && failed.verificationStatus === 'FAILED' && failed.currentStepKey === 'preflight_verification');
  requireCondition(failed?.id === supersedeReleaseId && failed.sourceArtifactId === scope.sourceArtifactId && terminal
    && releases.every(release => known.has(release.id) && matchesScope(release)
      && ['PRE_APPLY_BLOCKED', 'FAILED'].includes(release.status)), 'FAILED_RELEASE_SCOPE_CHANGED',
  'The latest release must be the named FAILED or PRE_APPLY_BLOCKED attempt; unknown, active or different-scope releases prohibit retry.');
  const resources = await value(admin, `/api/deployment-provider/resources?${new URLSearchParams({deploymentId: scope.brainId, targetProfileId: TARGET, refresh: 'false'})}`);
  const managed = resources.filter(resource => resource.resourceKind !== 'EXTERNAL_DOCUMENT_STORAGE_BINDING');
  const kinds = new Set(retryResourceSet === 'runtime-connector-postgres'
    ? ['APPLICATION', 'CONNECTOR_APPLICATION', 'RUNTIME_POSTGRES_DATABASE'] : ['APPLICATION']);
  requireCondition(managed.length === kinds.size && [...kinds].every(kind => managed.some(resource => resource.resourceKind === kind))
    && new Set(managed.map(resource => resource.resourceKind)).size === managed.length
    && new Set(managed.map(resource => resource.providerResourceUuid)).size === managed.length
    && resources.every(resource => resource.deploymentId === scope.brainId
    && resource.providerType === 'COOLIFY' && (resource.resourceKind === 'EXTERNAL_DOCUMENT_STORAGE_BINDING'
      ? [TARGET, 'dtp-self-hosted-production'].includes(resource.targetProfileId)
      : kinds.has(resource.resourceKind) && resource.targetProfileId === TARGET && known.has(resource.releaseId)
        && releases.some(release => release.id === resource.releaseId && release.status === 'FAILED'))),
  'FAILED_RESOURCE_SCOPE_CHANGED', 'Only one owned runtime, connector and PostgreSQL handle per kind in the known failed-release lineage may be reused.');
  const text = candidate => typeof candidate === 'string' && candidate.trim().length > 0;
  for (const resource of managed) {
    const metadata = resource.metadata ?? {}, database = resource.resourceKind === 'RUNTIME_POSTGRES_DATABASE';
    requireCondition(text(resource.id) && text(resource.providerResourceUuid) && text(metadata.ownershipReceiptId)
      && text(database ? metadata.databaseName : metadata.applicationName)
      && text(resource.providerProjectUuid) && text(resource.providerEnvironmentUuid) && text(resource.providerServerUuid)
      && resource.providerProjectUuid === metadata.projectUuid && resource.providerEnvironmentUuid === metadata.environmentUuid
      && resource.providerServerUuid === target.providerConfig?.serverUuid && text(target.providerConfig?.destinationUuid)
      && (resource.resourceKind !== 'APPLICATION' || (metadata.sourceArtifactId === known.get(resource.releaseId)?.sourceArtifactId
        && metadata.imageDigest === lineage.get(metadata.sourceArtifactId)))
      && (!database || (['MANAGED_POSTGRES', 'COOLIFY_POSTGRES'].includes(metadata.databaseMode)
        && text(metadata.postgresDatabase) && text(metadata.postgresUser))), 'FAILED_RESOURCE_RECEIPT_REQUIRED',
    'Every retained resource needs its scoped creation-receipt reference and placement; runtime artifact and managed AI-state identity must remain unchanged.');
  }
  const nativeObservations = [];
  for (const resource of managed) {
    const metadata = resource.metadata, database = resource.resourceKind === 'RUNTIME_POSTGRES_DATABASE';
    const observed = await value(admin, `/api/deployment-provider/resources/${endpoint(resource.id)}/status`);
    const details = observed?.details ?? {};
    const optionalPlacementMatches = (keys, expected) => keys.every(key => details[key] == null || details[key] === expected);
    requireCondition(observed?.handleId === resource.id && observed.providerType === 'COOLIFY'
      && observed.providerResourceUuid === resource.providerResourceUuid && details.uuid === resource.providerResourceUuid
      && details.name === (database ? metadata.databaseName : metadata.applicationName)
      && optionalPlacementMatches(['projectUuid', 'project_uuid'], resource.providerProjectUuid)
      && optionalPlacementMatches(['environmentUuid', 'environment_uuid'], resource.providerEnvironmentUuid)
      && (database
        ? observed.observedStatus === 'running:healthy' && details.postgresDatabase === metadata.postgresDatabase && details.postgresUser === metadata.postgresUser
        : details.serverUuid === resource.providerServerUuid && details.destinationUuid === target.providerConfig.destinationUuid
          && ['exited', 'stopped', 'created'].includes(String(observed.observedStatus ?? '').split(':')[0])),
    'FAILED_NATIVE_RESOURCE_NOT_PROVEN', 'Retained applications must be non-running; retained PostgreSQL must be healthy and match its exact owned AI-state identity.');
    nativeObservations.push(observed);
  }
  return {observedAt: new Date().toISOString(), scope, supersedeReleaseId, supersededReleaseStatus: failed.status,
    supersedeFailedRelease: context.supersedeFailedRelease, supersedeBlockedRelease: context.supersedeBlockedRelease,
    previousReleaseIds: releases.map(release => release.id),
    releases, resources, nativeObservations, retryResourceSet, expectedResourceKinds: [...kinds], targetProfileId: TARGET,
    runtimeDatabaseMode: target.resourceDefaults.runtimeDatabaseMode, runtimeDatabaseImage: target.resourceDefaults.runtimeDatabaseImage,
    ownershipEvidence: 'SCOPED_HANDLE_RECEIPT_REFERENCE_AND_NATIVE_READ_ONLY_IDENTITY',
    authoritativeReceiptValidation: 'REQUIRED_BY_CORE_NORMAL_APPLY', databaseDisposition: 'RETAIN_AND_RECONCILE_THROUGH_CORE', lifecycleSubmitted: false};
}

export async function reviewRuntimeSourceUpgrade(context, record = privateJson(context.artifactPath)) {
  requireCondition(context.supersedeSourceArtifact && context.applyCommand && context.state,
    'SOURCE_UPGRADE_REVIEW_REQUIRED', 'Name the original source artifact and a new apply command using the same private installation state.');
  const original = (await value(context.admin, '/api/deployment-provider/source-artifacts?serviceName=ai-fabric-runtime'))
    .find(source => source.id === context.supersedeSourceArtifact);
  requireCondition(original, 'SOURCE_UPGRADE_ORIGINAL_MISSING', 'The exact original registered runtime artifact must still exist.');
  const tls = privateJson(path.join(context.state, 'lab-tls.private.json'));
  const evidence = reviewedArtifact(() => reviewCaOverlayArtifact(record, original, tls, privateJson(path.join(context.state, 'outer-identity.json'))));
  const previousId = context.supersedeFailedRelease ?? context.supersedeBlockedRelease;
  const receipt = Object.entries(context.checkpoints.value.steps).find(([name, step]) => (name === 'release' || name.startsWith('release-'))
    && step.state === 'CONFIRMED' && step.result?.id === previousId)?.[1]?.result;
  requireCondition(receipt && receipt.deploymentId === context.checkpoints.value.steps.brain?.result?.id
    && receipt.sourceArtifactId === original.id, 'SOURCE_UPGRADE_RELEASE_SCOPE_CHANGED',
  'The explicit terminal-release receipt must retain the original owned Brain, version and source artifact.');
  const scope = {brainId: receipt.deploymentId, versionId: receipt.deploymentVersionId,
    sourceArtifactId: original.id, imageDigest: original.imageDigest};
  const retained = await reviewFailedApply(context, scope);
  requireCondition(retained.resources.filter(resource => resource.resourceKind !== 'EXTERNAL_DOCUMENT_STORAGE_BINDING')
    .every(resource => resource.providerServerUuid === tls.serverUuid)
    && retained.nativeObservations.filter(observation => observation.details?.destinationUuid)
      .every(observation => observation.details.destinationUuid === tls.destinationUuid),
  'SOURCE_UPGRADE_TLS_PLACEMENT_CHANGED', 'The overlay CA receipt must belong to the retained local server and destination.');
  return {original, evidence, scope, retained};
}

export async function prepareBrain(context) {
  const {owner, admin, checkpoints, bootstrap, key, apiBase, aiStateMode} = context;
  const runId = checkpoints.value.runId;
  const brainName = `Local company knowledge ${runId.slice(0, 8)}`;
  const catalogue = await value(owner, '/api/self-hosted/catalogue');
  requireCondition(catalogue.templates.some(template => template.code === 'ai-customer-experience'),
    'LOCAL_TEMPLATE_MISSING', 'The local mounted-document Customer Experience template is unavailable.');
  requireCondition(catalogue.targets.some(target => target.id === TARGET && target.registered)
    && catalogue.targets.some(target => target.id === 'dtp-self-hosted-production' && target.registered),
  'LOCAL_REGISTRATION_PENDING', 'Both local Coolify targets must be genuinely registered before the document Brain is created.');
  const brain = await checkpoints.once('brain', {apiBase, customerId: bootstrap.customerId, name: brainName, templateCode: 'ai-customer-experience'},
    () => value(owner, '/api/self-hosted/brains', {method: 'POST', body: {name: brainName, templateCode: 'ai-customer-experience'}}),
    () => findBrain(owner, brainName));
  assert.equal(brain.binding?.customerId, bootstrap.customerId, 'The Brain is not owned by the real local workspace.');
  const current = await findBrain(owner, brainName);
  assert.equal(current?.id, brain.id, 'The original owned Brain must remain visible.');
  const secretName = `OPENAI_${runId.slice(0, 8).toUpperCase()}`;
  await checkpoints.once('openai-secret', {brainId: brain.id, name: secretName, purpose: 'OPENAI_API_KEY', credentialSha256: sha256(key)},
    () => value(owner, `/api/deployments/${endpoint(brain.id)}/secrets`,
      {method: 'POST', body: {name: secretName, purpose: 'OPENAI_API_KEY', value: key}}),
    async () => {
      const catalogue = await value(owner, `/api/deployments/${endpoint(brain.id)}/secrets`);
      const found = catalogue.secrets.filter(secret => secret.name.endsWith(secretName) && secret.purpose === 'OPENAI_API_KEY' && secret.present);
      return found.length === 1 ? found : null;
    });
  let draft = await value(owner, `/api/deployments/${endpoint(brain.id)}/draft`);
  assert.equal(draft.deploymentId, brain.id);
  const config = {...draft.providerConfig, llmProvider: 'openai', embeddingProvider: 'openai', vectorStrategy: 'lucene',
    openaiModel: 'gpt-5.4-mini-2026-03-17', openaiEmbeddingModel: 'text-embedding-3-small', openaiEmbeddingDimensions: 1024,
    openaiMaxTokens: 2048};
  const previousProviders = checkpoints.value.steps.providers;
  if (checkpoints.value.steps['published-version']?.state === 'CONFIRMED' && previousProviders?.state === 'CONFIRMED') {
    const expected = {...previousProviders.result.providerConfig, ...(aiStateMode ? {aiStateStorageMode: aiStateMode} : {})};
    assert.deepEqual({...draft.providerConfig, ...(aiStateMode ? {aiStateStorageMode: aiStateMode} : {})}, expected,
      'The next draft must retain the confirmed provider configuration; an unrelated change requires explicit review.');
  } else await checkpoints.once('providers', {brainId: brain.id, draftId: draft.id, providerConfig: config},
    () => value(owner, `/api/deployment-drafts/${endpoint(draft.id)}`, {method: 'PUT', body: {providerConfig: config}}),
    async () => {
      const actual = await value(owner, `/api/deployments/${endpoint(brain.id)}/draft`);
      return actual.id === draft.id && digest(actual.providerConfig) === digest(config) ? actual : null;
    });
  if (aiStateMode) {
    const step = `providers-ai-state-${aiStateMode.toLowerCase().replaceAll('_', '-')}`;
    const prior = checkpoints.value.steps[step];
    const providerConfig = {...draft.providerConfig, aiStateStorageMode: aiStateMode};
    if (prior?.state === 'CONFIRMED') assert.deepEqual(draft.providerConfig, prior.result.providerConfig);
    else draft = await checkpoints.once(step, {brainId: brain.id, draftId: draft.id, providerConfig},
      () => value(owner, `/api/deployment-drafts/${endpoint(draft.id)}`, {method: 'PUT', body: {providerConfig}}),
      async () => {
        const actual = await value(owner, `/api/deployments/${endpoint(brain.id)}/draft`);
        return actual.id === draft.id && digest(actual.providerConfig) === digest(providerConfig) ? actual : null;
      });
    assert.equal(draft.providerConfig.aiStateStorageMode, aiStateMode);
  }
  const bindings = await value(owner, `/api/deployments/${endpoint(brain.id)}/document-storage-bindings`);
  for (const target of [TARGET, 'dtp-self-hosted-production']) {
    requireCondition(bindings.some(binding => binding.targetProfileId === target && binding.connectorType === 'MOUNTED_FOLDER'
      && binding.status === 'CONFIGURED' && binding.credentialsPresent), 'LOCAL_DOCUMENT_BINDING_MISSING', `The real ${target} mounted binding is missing.`);
  }
  const grant = {id: `pug-local-${runId}`, campaignId: `local-brain-${runId}`, customerId: bootstrap.customerId,
    targetProfileId: TARGET, environment: 'staging', credits: COMPANY_CREDITS,
    expiresAt: new Date(Date.parse(checkpoints.value.startedAt) + 24 * 60 * 60 * 1000).toISOString(),
    binding: {provider: 'openai', modelIds: ['gpt-4o-mini', 'gpt-5.4-mini', 'gpt-5.4-mini-2026-03-17', 'text-embedding-3-small'],
      secretPurpose: 'OPENAI_API_KEY', managedSecretRef: null}, rateCardReference: RATE_CARD,
    ownerApprovalEvidenceRef: '010.79:user-approved-local-owner-brain-journey:2026-12-01', payerRef: `local-company:${bootstrap.customerId}`};
  requireCondition(Date.now() < Date.parse(grant.expiresAt), 'COMPANY_GRANT_EXPIRED', 'The original finite grant expired; no renewal or accounting reset was attempted.');
  await checkpoints.once('company-grant', grant,
    () => value(admin, '/api/deployments/provider-usage/grants', {method: 'POST', body: grant}),
    async () => {
      const result = await admin.request(`/api/deployments/provider-usage/grants/${endpoint(grant.id)}/quota`, {expected: [200, 404]});
      return result.response.status === 200 ? result.value : null;
    });
  const validation = await value(owner, `/api/deployment-drafts/${endpoint(draft.id)}/validate`, {method: 'POST'});
  checkpoints.value.validation = validation; checkpoints.save();
  requireCondition(validation.publishReady === true, 'DRAFT_NOT_PUBLISHABLE', 'Real draft validation is not publish-ready; findings are retained privately.');
  return {brain, draft, grant};
}

export async function releaseBrain(context, prepared) {
  const {owner, admin, checkpoints, artifactPath, capabilitiesPath, applyCommand, supersedeBlockedRelease, supersedeFailedRelease, aiStateMode, receipts, timeoutMs} = context;
  requireCondition(artifactPath && existsSync(artifactPath), 'RUNTIME_ARTIFACT_PENDING',
    'The actual runtime registry manifest digest and image-extracted capability manifest have not been supplied.');
  const observed = privateJson(artifactPath);
  if (capabilitiesPath) {
    const extracted = privateJson(capabilitiesPath);
    if (observed.capabilityManifest) assert.deepEqual(observed.capabilityManifest, extracted, 'Extracted image capabilities disagree.');
    observed.capabilityManifest = extracted;
  }
  const artifact = validateRuntimeArtifact(observed);
  requireCondition(/^[a-f0-9]{40}$/.test(artifact.gitCommitSha ?? '') && typeof artifact.buildRunId === 'string'
    && artifact.buildRunId.trim().length > 0, 'RUNTIME_PROVENANCE_REQUIRED',
  'Supply the truthful local base commit and dirty-build identity; the original incomplete registration is retained.');
  const upgrade = context.supersedeSourceArtifact ? await reviewRuntimeSourceUpgrade(context, observed) : null;
  privateWrite(receipts, `runtime-artifact-input-${digest(artifact).slice(0, 16)}.private.json`, {artifactPath, capabilitiesPath, observed, registration: artifact});
  const findArtifact = async () => oneOrNone((await value(admin, '/api/deployment-provider/source-artifacts?serviceName=ai-fabric-runtime'))
    .filter(candidate => sameArtifact(candidate, artifact)), 'native runtime artifact');
  const originalArtifact = checkpoints.value.steps['runtime-artifact'];
  const artifactStep = originalArtifact && originalArtifact.fingerprint !== digest(artifact)
    ? `runtime-artifact-provenance-${digest(artifact).slice(0, 12)}` : 'runtime-artifact';
  const source = await checkpoints.once(artifactStep, artifact,
    async () => await findArtifact() ?? await value(admin, '/api/deployment-provider/source-artifacts', {method: 'POST', body: artifact}), findArtifact);
  const promotionStep = checkpoints.value.steps['artifact-promotion']?.result?.id === source.id
    || !checkpoints.value.steps['artifact-promotion'] ? 'artifact-promotion' : `artifact-promotion-${source.id}`;
  await checkpoints.once(promotionStep, {id: source.id, promotionChannel: 'staging'},
    async () => {
      const current = await findArtifact();
      return current?.promotionChannel === 'staging' && current.promotedAt ? current
        : value(admin, `/api/deployment-provider/source-artifacts/${endpoint(source.id)}/promote`, {method: 'POST', body: {promotionChannel: 'staging'}});
    },
    async () => { const actual = await findArtifact(); return actual?.promotionChannel === 'staging' ? actual : null; });
  const originalVersion = checkpoints.value.steps['published-version']?.result;
  const versionStep = aiStateMode ? `published-version-ai-state-${aiStateMode.toLowerCase().replaceAll('_', '-')}-framework-${artifact.capabilityManifest.aiFabricVersion}`
    : originalVersion && originalVersion.aiFabricFrameworkVersion !== artifact.capabilityManifest.aiFabricVersion
      ? `published-version-framework-${artifact.capabilityManifest.aiFabricVersion}` : 'published-version';
  const sourceDraftId = checkpoints.value.steps[versionStep]?.result?.sourceDraftId ?? prepared.draft.id;
  if (upgrade) requireCondition(checkpoints.value.steps[versionStep]?.state === 'CONFIRMED'
    && checkpoints.value.steps[versionStep].result.id === upgrade.scope.versionId,
  'SOURCE_UPGRADE_VERSION_CHANGED', 'A CA-only source upgrade must reuse the exact original published version; no new draft is published.');
  const version = await checkpoints.once(versionStep, {brainId: prepared.brain.id, draftId: sourceDraftId},
    () => value(owner, `/api/deployment-drafts/${endpoint(sourceDraftId)}/publish`, {method: 'POST'}),
    async () => oneOrNone((await value(owner, `/api/deployments/${endpoint(prepared.brain.id)}/versions`))
      .filter(candidate => candidate.sourceDraftId === sourceDraftId), 'published source draft'));
  assert.equal(version.deploymentId, prepared.brain.id);
  requireCondition(version.aiFabricFrameworkVersion === artifact.capabilityManifest.aiFabricVersion,
    'FRAMEWORK_VERSION_MISMATCH', 'The real published version and image framework versions differ; configure the local server and explicitly publish a new version.');
  const compatible = await value(owner, `/api/deployments/${endpoint(prepared.brain.id)}/versions/${endpoint(version.id)}/compatible-source-artifacts`);
  requireCondition(compatible.some(candidate => candidate.id === source.id), 'RUNTIME_ARTIFACT_INCOMPATIBLE', 'The actual runtime artifact is not compatible with this published version.');
  if (upgrade) {
    const transition = {brainId: prepared.brain.id, versionId: version.id, targetProfileId: TARGET,
      fromSourceArtifactId: upgrade.original.id, fromImageDigest: upgrade.original.imageDigest,
      toSourceArtifactId: source.id, toImageDigest: source.imageDigest, evidence: upgrade.evidence};
    const recorded = await checkpoints.once(`source-upgrade-${applyCommand}`, transition,
      async () => ({...transition, state: 'CONFIRMED', reviewedAt: new Date().toISOString(), lifecycleSubmitted: false}));
    checkpoints.value.sourceUpgradeReviews = {...checkpoints.value.sourceUpgradeReviews, [applyCommand]: recorded}; checkpoints.save();
  }
  const releaseStep = applyCommand ? `release-${applyCommand}` : 'release';
  if (applyCommand && !checkpoints.value.steps[releaseStep]) {
    const targets = await value(admin, '/api/deployment-provider/target-profiles');
    const target = targets.find(candidate => candidate.id === TARGET);
    requireCondition(target?.providerType === 'COOLIFY' && target.resourceDefaults?.runtimeDatabaseMode === 'COOLIFY_POSTGRES'
      && /@sha256:[a-f0-9]{64}$/.test(target.resourceDefaults.runtimeDatabaseImage ?? ''),
    'LOCAL_POSTGRES_TARGET_PENDING', 'Wait for the exact local target database mode and pinned image patch before the new apply command.');
    const scope = {brainId: prepared.brain.id, versionId: version.id, sourceArtifactId: upgrade?.original.id ?? source.id,
      imageDigest: upgrade?.original.imageDigest ?? source.imageDigest};
    if (supersedeFailedRelease || (supersedeBlockedRelease && context.retryResourceSet)) {
      const proof = await reviewFailedApply(context, scope, target);
      if (upgrade) proof.sourceUpgrade = {fromSourceArtifactId: upgrade.original.id, toSourceArtifactId: source.id, evidence: upgrade.evidence};
      checkpoints.value.applyReviews = {...checkpoints.value.applyReviews, [releaseStep]: proof}; checkpoints.save();
      privateWrite(receipts, `superseded-apply-proof-${applyCommand}.private.json`, proof);
    } else {
      const releases = await value(owner, `/api/deployments/${endpoint(prepared.brain.id)}/releases`);
      let resources;
      if (supersedeBlockedRelease) {
        requireCondition(releases.length === 1 && releases[0].id === supersedeBlockedRelease
          && releases[0].status === 'PRE_APPLY_BLOCKED' && releases[0].provisioningStatus === 'BLOCKED'
          && releases[0].currentStepKey === 'preflight_verification', 'BLOCKED_RELEASE_SCOPE_CHANGED',
        'Only the exact known pre-apply-blocked release may be superseded.');
        resources = await value(admin, `/api/deployment-provider/resources?${new URLSearchParams({deploymentId: prepared.brain.id, targetProfileId: TARGET, refresh: 'false'})}`);
        requireCondition(resources.every(resource => resource.resourceKind === 'EXTERNAL_DOCUMENT_STORAGE_BINDING'),
          'PROVISIONED_RESOURCES_REQUIRE_RECONCILIATION', 'A non-document-binding provider resource exists; no new apply was started.');
      } else {
        const knownReleases = new Set(Object.entries(checkpoints.value.steps)
          .filter(([name, step]) => (name === 'release' || name.startsWith('release-')) && step.state === 'CONFIRMED')
          .map(([, step]) => step.result?.id));
        requireCondition(releases.every(release => knownReleases.has(release.id)
          && release.status === 'PRE_APPLY_BLOCKED'
          && release.deploymentVersionId === version.id && release.targetProfileId === TARGET
          && release.sourceArtifactId === source.id), 'PREVIOUS_APPLY_REQUIRES_RECONCILIATION',
        'An existing FAILED release requires --supersede-failed-release and read-only native resource proof.');
        resources = await value(admin, `/api/deployment-provider/resources?${new URLSearchParams({deploymentId: prepared.brain.id, targetProfileId: TARGET, refresh: 'false'})}`);
        requireCondition(resources.every(resource => resource.deploymentId === prepared.brain.id
          && (resource.targetProfileId === TARGET || resource.resourceKind === 'EXTERNAL_DOCUMENT_STORAGE_BINDING')
          && (resource.resourceKind === 'EXTERNAL_DOCUMENT_STORAGE_BINDING' || knownReleases.has(resource.releaseId))),
        'PROVISIONED_RESOURCES_REQUIRE_RECONCILIATION', 'An unrecognized resource exists; the core owned-resource reconciliation must not be bypassed.');
      }
      privateWrite(receipts, `superseded-apply-proof-${applyCommand}.private.json`, {observedAt: new Date().toISOString(),
        previousCheckpoint: checkpoints.value.steps.release, releases, resources, supersedeBlockedRelease, targetProfileId: TARGET,
        aiStateStorageMode: aiStateMode, runtimeDatabaseMode: target.resourceDefaults?.runtimeDatabaseMode,
        runtimeDatabaseImage: target.resourceDefaults?.runtimeDatabaseImage});
    }
  }
  const release = await checkpoints.once(releaseStep, {brainId: prepared.brain.id, versionId: version.id, targetProfileId: TARGET, sourceArtifactId: source.id,
    ...(context.supersedeSourceArtifact ? {supersedeSourceArtifact: context.supersedeSourceArtifact} : {}),
    ...(supersedeFailedRelease ? {supersedeFailedRelease, ...(context.retryResourceSet ? {retryResourceSet: context.retryResourceSet} : {})}
      : supersedeBlockedRelease && context.retryResourceSet ? {supersedeBlockedRelease, retryResourceSet: context.retryResourceSet} : {})},
    async () => {
      requireCondition(!context.signal?.aborted, 'LOCAL_POLL_STOPPED', 'The local harness stopped before submitting apply.');
      const result = await owner.request(`/api/deployments/${endpoint(prepared.brain.id)}/apply/${endpoint(version.id)}?${new URLSearchParams({targetProfileId: TARGET, sourceArtifactId: source.id})}`,
        {method: 'POST', headers: {'Idempotency-Key': `brain-${checkpoints.value.runId}-apply${applyCommand ? `-${applyCommand}` : ''}`}, expected: [200, 201, 202, 400, 409, 412, 422]});
      if (!result.response.ok) {
        checkpoints.value.applyRejections = {...checkpoints.value.applyRejections, [releaseStep]: {
          observedAt: new Date().toISOString(), status: result.response.status, response: owner.sanitize(result.value)}};
        checkpoints.save();
        throw new JourneyBlocked('APPLY_REJECTED', `Actual apply returned ${result.response.status}: ${owner.sanitize(result.value?.message ?? 'Inspect the private API receipt.')}`);
      }
      return result.value;
    },
    async () => reconcileAppliedRelease(await value(owner, `/api/deployments/${endpoint(prepared.brain.id)}/releases`),
      {brainId: prepared.brain.id, versionId: version.id, sourceArtifactId: source.id},
      checkpoints.value.applyReviews?.[releaseStep]?.previousReleaseIds));
  const verified = await poll(async () => {
    requireCondition(!context.signal?.aborted, 'LOCAL_POLL_STOPPED', 'Only this harness stopped observing; the backend release was not cancelled.');
    const actual = (await value(owner, `/api/deployments/${endpoint(prepared.brain.id)}/releases`)).find(candidate => candidate.id === release.id);
    requireCondition(actual && actual.targetProfileId === TARGET && actual.deploymentVersionId === version.id,
      'RELEASE_SCOPE_CHANGED', 'The exact applied release is missing or changed.');
    checkpoints.value.releaseObservation = actual; checkpoints.save();
    requireReleaseProgress(actual);
    return actual;
  }, actual => actual.status === 'APPLIED_VERIFIED' && actual.verificationStatus === 'PASSED' && actual.provisioningStatus === 'ACTIVE',
  {timeoutMs, intervalMs: 5000, label: 'the exact owner release to become applied and verified'});
  checkpoints.value.verifiedRelease = verified; checkpoints.save();
  return {source, version, release: verified};
}

export async function setupDocumentSource(context, prepared, deployed) {
  const {owner, checkpoints, timeoutMs} = context;
  const base = `/api/deployments/${endpoint(prepared.brain.id)}/targets/${TARGET}/releases/${endpoint(deployed.release.id)}`;
  const target = await value(owner, `${base}/context`);
  assert.equal(target.deploymentId, prepared.brain.id); assert.equal(target.releaseId, deployed.release.id);
  requireCondition(target.documentDatasetIds.length === 1, 'DOCUMENT_DATASET_AMBIGUOUS', 'The qualified local Brain must expose its one actual document dataset.');
  const datasetId = target.documentDatasetIds[0], documents = `${base}/document-knowledge`;
  const uploadStatus = await value(owner, `${documents}/uploads`);
  requireCondition(uploadStatus.enabled === true, 'DOCUMENT_UPLOAD_UNAVAILABLE', 'The actual release does not expose a writable owned document-upload volume.');
  const fixture = qualificationDocument(checkpoints.value.runId), content = Buffer.from(fixture.content, 'utf8');
  const uploaded = await checkpoints.once('document-upload', {releaseId: deployed.release.id, datasetId, filename: fixture.filename, sha256: sha256(content)},
    () => value(owner, `${documents}/uploads`, {method: 'POST', body: {datasetId, filename: fixture.filename, contentBase64: content.toString('base64')},
      headers: {'Idempotency-Key': `brain-${checkpoints.value.runId}-upload`}}));
  assert.equal(uploaded.sha256, sha256(content)); assert.equal(uploaded.indexed, false);
  const discovery = await value(owner, `${documents}/discover`, {method: 'POST', body: {datasetId, limit: 100}});
  requireCondition(discovery.sources.some(source => source.objectReference === uploaded.objectReference), 'UPLOADED_SOURCE_NOT_DISCOVERED', 'Discovery did not observe the actual uploaded file.');
  const metadata = {sourceCategory: 'policy', ...(target.publicDocumentAudience ? {publicationStatus: 'PUBLIC_APPROVED'} : {})};
  const source = await checkpoints.once('document-registration', {datasetId, objectReference: uploaded.objectReference, visibility: 'tenant', metadata},
    () => value(owner, `${documents}/sources`, {method: 'POST', body: {datasetId, objectReference: uploaded.objectReference, visibility: 'tenant', metadata},
      headers: {'Idempotency-Key': `brain-${checkpoints.value.runId}-register`}}));
  const preview = await value(owner, `${documents}/sources/${endpoint(source.sourceId)}/preview`);
  requireCondition(preview.chunkCount > 0 && preview.chunks.some(chunk => chunk.contentPreview.includes(fixture.code)),
    'DOCUMENT_PREVIEW_UNGROUNDED', 'The actual preview does not contain the uploaded qualification policy.');
  checkpoints.value.documentApproval = {authority: 'user-requested-local-qualification', sourceId: source.sourceId,
    planId: preview.planId, sha256: sha256(content), approvedAt: new Date().toISOString(), preview};
  checkpoints.save();
  await checkpoints.once('document-index', {sourceId: source.sourceId, releaseId: deployed.release.id, sha256: sha256(content)},
    () => value(owner, `${documents}/sources/${endpoint(source.sourceId)}/index`, {method: 'POST',
      headers: {'Idempotency-Key': `brain-${checkpoints.value.runId}-index`}}));
  const active = await poll(async () => {
    const detail = await value(owner, `${documents}/sources/${endpoint(source.sourceId)}`);
    const current = detail.source;
    requireCondition(current && current.sourceId === source.sourceId && !current.failureCode && current.status !== 'FAILED',
      'DOCUMENT_INDEX_FAILED', 'The actual source reported an indexing failure or changed identity.');
    return detail;
  }, detail => detail.source.status === 'ACTIVE' && detail.source.activeVersion >= 1,
  {timeoutMs: Math.min(timeoutMs, 300000), intervalMs: 3000, label: 'actual document indexing completion'});
  checkpoints.value.activeDocument = active; checkpoints.save();
  return {source, active, fixture};
}

export async function documentJourney(context, prepared, deployed) {
  const {owner, checkpoints} = context;
  requireCondition(deployed.release.status === 'APPLIED_VERIFIED' && deployed.release.verificationStatus === 'PASSED'
    && deployed.release.provisioningStatus === 'ACTIVE', 'DOCUMENT_POC_REQUIRES_VERIFIED_RELEASE',
  'The real release must be applied and verified before the grounded-answer request.');
  const {source, active, fixture} = context.answerCommand
    ? await existingDocumentForAnswer(context, prepared, deployed)
    : await setupDocumentSource(context, prepared, deployed);
  const question = `According to local company policy ${fixture.code}, what is the refundable equipment deposit and the cancellation notice period? Cite the policy.`;
  const command = {brainId: prepared.brain.id, releaseId: deployed.release.id, sourceId: source.sourceId, question};
  if (context.answerCommand) {
    const original = checkpoints.value.steps['grounded-answer'];
    requireCondition(original?.state === 'CONFIRMED' && original.fingerprint === digest(command)
      && original.result?.success === false && original.result.result?.fallbackReason === 'PROVIDER_BUDGET_INTERRUPTED'
      && original.result.result.metadata?.budgetInterruption?.budgetCode === 'LIMIT_EXCEEDED',
    'ANSWER_RETRY_SCOPE_CHANGED', 'A new explicit answer command requires the retained confirmed budget-denied answer for this exact Brain, release, source and question.');
  }
  const answerStep = context.answerCommand ? `grounded-answer-${context.answerCommand}` : 'grounded-answer';
  const answer = await checkpoints.once(answerStep, command,
    () => value(owner, `/api/deployments/${endpoint(prepared.brain.id)}/poc-chat/query`, {method: 'POST',
      body: {query: question, mode: 'executor', authPath: 'PLATFORM_PRIVATE'}, timeoutMs: 180000}));
  const result = answer.result;
  requireCondition(answer.success === true && result?.success !== false && typeof result?.answer === 'string'
    && result.answer.includes(String(fixture.deposit)) && result.answer.includes(String(fixture.notice)),
  'ANSWER_FACTS_NOT_VERIFIED', 'The actual model answer did not establish both fresh fixture facts.');
  requireCondition(Array.isArray(result.sources) && result.sources.some(evidence => JSON.stringify(evidence).includes(fixture.code)),
    'ANSWER_CITATION_NOT_VERIFIED', 'The answer did not include actual source evidence for the uploaded policy.');
  checkpoints.value.documentQualification = {status: 'PASS', sourceId: source.sourceId, activeVersion: active.source.activeVersion,
    conversationId: answer.conversationId, policyCode: fixture.code,
    ...(context.answerCommand ? {answerCommand: context.answerCommand, answerCheckpoint: answerStep} : {})}; checkpoints.save();
  return {source, answer};
}

async function existingDocumentForAnswer(context, prepared, deployed) {
  const {owner, checkpoints, answerCommand} = context;
  requireCondition(/^[a-z0-9][a-z0-9-]{0,63}$/.test(answerCommand), 'ANSWER_COMMAND_INVALID', 'Use a short explicit answer command identifier.');
  const steps = checkpoints.value.steps, upload = steps['document-upload'], registration = steps['document-registration'];
  const index = steps['document-index'], approval = checkpoints.value.documentApproval;
  const fixture = qualificationDocument(checkpoints.value.runId), contentHash = sha256(Buffer.from(fixture.content, 'utf8'));
  const source = registration?.result;
  const base = `/api/deployments/${endpoint(prepared.brain.id)}/targets/${TARGET}/releases/${endpoint(deployed.release.id)}`;
  const target = await value(owner, `${base}/context`);
  requireCondition(target.deploymentId === prepared.brain.id && target.releaseId === deployed.release.id
    && target.targetProfileId === TARGET && target.versionId === deployed.release.deploymentVersionId
    && target.releaseStatus === 'APPLIED_VERIFIED' && target.documentDatasetIds?.length === 1,
  'ANSWER_RETRY_SCOPE_CHANGED', 'The current owner context must still resolve this exact verified release and document dataset.');
  const datasetId = target.documentDatasetIds[0];
  const metadata = {sourceCategory: 'policy', ...(target.publicDocumentAudience ? {publicationStatus: 'PUBLIC_APPROVED'} : {})};
  requireCondition(upload?.state === 'CONFIRMED' && registration?.state === 'CONFIRMED' && source?.sourceId
    && index?.state === 'CONFIRMED' && upload.result?.sha256 === contentHash
    && upload.fingerprint === digest({releaseId: deployed.release.id, datasetId, filename: fixture.filename, sha256: contentHash})
    && registration.fingerprint === digest({datasetId, objectReference: upload.result.objectReference, visibility: 'tenant', metadata})
    && index.fingerprint === digest({sourceId: source.sourceId, releaseId: deployed.release.id, sha256: contentHash})
    && approval?.sourceId === source.sourceId && approval.sha256 === contentHash && approval.approvedAt
    && approval.planId && approval.preview?.planId === approval.planId,
  'ANSWER_RETRY_DOCUMENT_RECEIPT_CHANGED', 'Reuse the exact confirmed upload, approved preview and indexing receipts; never upload or reindex on answer retry.');
  const active = await value(owner, `${base}/document-knowledge/sources/${endpoint(source.sourceId)}`);
  const current = active?.source, previous = checkpoints.value.activeDocument?.source;
  requireCondition(current?.sourceId === source.sourceId && current.datasetId === datasetId
    && typeof source.objectLocatorDigest === 'string' && source.objectLocatorDigest.length > 0
    && current.objectLocatorDigest === source.objectLocatorDigest && previous?.objectLocatorDigest === current.objectLocatorDigest
    && current.providerRevisionFingerprint === previous?.providerRevisionFingerprint
    && current.connectorType === previous?.connectorType && current.connectorBindingRef === previous?.connectorBindingRef
    && current.status === 'ACTIVE' && !current.failureCode
    && Number.isInteger(current.activeVersion) && current.activeVersion >= 1
    && previous?.sourceId === current.sourceId && previous.activeVersion === current.activeVersion,
  'ANSWER_RETRY_DOCUMENT_CHANGED', 'The actual source must retain the same active indexed version and uploaded object; changed document evidence needs separate review.');
  return {source, active, fixture};
}

export async function engageJourney(context, prepared, deployed) {
  const {qualifyEngage} = await import('./engage-journey.mjs');
  return qualifyEngage(context, prepared, deployed);
}

export async function runJourney(options) {
  process.umask(0o077);
  const state = privateDirectory(options.state), receipts = privateDirectory(options.receipts ?? path.join(state, 'brain-journey'));
  const lock = path.join(receipts, '.running');
  const handle = openSync(lock, 'wx', 0o600); writeFileSync(handle, String(process.pid)); closeSync(handle);
  const stop = new AbortController();
  const requestStop = () => stop.abort();
  process.on('SIGINT', requestStop); process.on('SIGTERM', requestStop);
  let owner, admin, checkpoints, phase = 'local-preflight';
  try {
    const apiBase = options.api ?? 'http://127.0.0.1:19888';
    const fixture = loadFixture(state), key = readEnv(options.keySource ?? defaultKeySource).OPENAI_API_KEY;
    requireCondition(typeof key === 'string' && key.length > 20, 'COMPANY_OPENAI_KEY_MISSING', 'The existing private OpenAI credential is unavailable.');
    const redactValues = [key, fixture.credentials.password, fixture.credentials.ownerPassword, fixture.credentials.installToken];
    owner = new Api(apiBase, {receiptDir: path.join(receipts, 'owner-api'), redactValues});
    admin = new Api(apiBase, {receiptDir: path.join(receipts, 'admin-api'), redactValues});
    const installation = await poll(async () => {
      try { return await value(owner, '/api/platform/installation'); }
      catch { return null; }
    }, actual => actual?.mode === 'SELF_HOSTED' && actual.customerIdentityProvider === 'LOCAL' && actual.setupRequired === false,
    {timeoutMs: 120000, intervalMs: 3000, label: 'the local API to finish startup before any mutation'});
    requireCondition(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL' && installation.setupRequired === false,
      'LOCAL_INSTALLATION_NOT_READY', 'The actual independent local installation is not initialized.');
    const ownerSession = await owner.login(fixture.credentials.ownerEmail, fixture.credentials.ownerPassword, 'CUSTOMER_ADMIN');
    assert.equal(ownerSession.customerId, fixture.bootstrap.customerId);
    await admin.login(fixture.credentials.email, fixture.credentials.password, 'PLATFORM_ADMIN');
    checkpoints = new BrainCheckpoints(receipts, 'checkpoints.private.json');
    const identity = {apiBase, customerId: fixture.bootstrap.customerId, ownerUserId: fixture.bootstrap.ownerUserId};
    if (checkpoints.value.installation) assert.deepEqual(checkpoints.value.installation, identity, 'A different installation/owner cannot reuse these receipts.');
    else { checkpoints.value.installation = identity; checkpoints.save(); }
    const context = {owner, admin, checkpoints, bootstrap: fixture.bootstrap, key, apiBase, receipts, state,
      ownerActorId: fixture.credentials.ownerEmail.toLowerCase(), engageUiReceipt: options['engage-ui-receipt'],
      artifactPath: options.artifact, capabilitiesPath: options.capabilities, applyCommand: options['apply-command'],
      supersedeBlockedRelease: options['supersede-blocked-release'], supersedeFailedRelease: options['supersede-failed-release'],
      retryResourceSet: options['retry-resource-set'],
      supersedeSourceArtifact: options['supersede-source-artifact'],
      aiStateMode: options['ai-state-mode'], engageOrigin: options['engage-origin'], engagePhase: options['engage-phase'],
      engageRelease: options['engage-release'], engageShellUrl: options['engage-shell-url'], signal: stop.signal, timeoutMs: options.timeoutMs ?? 900000};
    if (options.stage === 'preflight') return {status: 'PREFLIGHT_PASSED', receipts};
    if (options.stage === 'source-upgrade-review') {
      phase = 'read-only-source-upgrade-review';
      const review = await reviewRuntimeSourceUpgrade(context);
      privateWrite(receipts, `source-upgrade-review-${context.applyCommand}.private.json`, review);
      return {status: 'SOURCE_UPGRADE_REVIEW_PASSED_NOT_APPLIED', brainId: review.scope.brainId,
        versionId: review.scope.versionId, originalArtifactId: review.original.id, candidateImageDigest: review.evidence.toImageDigest, receipts};
    }
    if (options.stage === 'retry-review') {
      phase = 'read-only-failed-apply-review';
      const steps = checkpoints.value.steps;
      const previousReleaseId = context.supersedeFailedRelease ?? context.supersedeBlockedRelease;
      const receipt = Object.entries(steps).find(([name, step]) => (name === 'release' || name.startsWith('release-'))
        && step.state === 'CONFIRMED' && step.result?.id === previousReleaseId)?.[1]?.result;
      const source = Object.entries(steps).find(([name, step]) => name.startsWith('runtime-artifact')
        && step.state === 'CONFIRMED' && step.result?.id === receipt?.sourceArtifactId)?.[1]?.result;
      requireCondition(receipt && source && receipt.deploymentId === steps.brain?.result?.id, 'FAILED_RELEASE_RECEIPT_REQUIRED',
        'Read-only review requires the original confirmed Brain, release and runtime artifact receipts.');
      const proof = await reviewFailedApply(context, {brainId: receipt.deploymentId, versionId: receipt.deploymentVersionId,
        sourceArtifactId: source.id, imageDigest: source.imageDigest});
      privateWrite(receipts, `retry-review-${context.applyCommand}.private.json`, proof);
      return {status: 'RETRY_REVIEW_PASSED_NOT_APPLIED', brainId: receipt.deploymentId,
        previousReleaseId: receipt.id, previousReleaseStatus: proof.supersededReleaseStatus, receipts};
    }
    if (options.stage === 'engage') {
      phase = 'engage';
      const steps = checkpoints.value.steps, release = checkpoints.value.verifiedRelease;
      const source = Object.entries(steps).find(([name, step]) => name.startsWith('runtime-artifact')
        && step.state === 'CONFIRMED' && step.result?.id === release?.sourceArtifactId)?.[1]?.result;
      requireCondition(steps.brain?.state === 'CONFIRMED' && release && source
        && checkpoints.value.documentQualification?.status === 'PASS', 'ENGAGE_DOCUMENT_PROOF_REQUIRED',
      'Engage consumes the actual confirmed Brain, artifact, verified release and document proof without re-running prepare, grants or model calls.');
      return await engageJourney(context, {brain: steps.brain.result}, {source, release});
    }
    phase = 'owner-brain-and-finite-grant';
    const prepared = await prepareBrain(context);
    if (options.stage === 'prepare') return {status: 'PREPARED_NOT_DEPLOYED', brainId: prepared.brain.id, customerId: fixture.bootstrap.customerId, receipts};
    phase = 'native-runtime-publish-apply-verify';
    const deployed = await releaseBrain(context, prepared);
    if (options.stage === 'release') return {status: 'RELEASE_VERIFIED_NOT_DOCUMENT_QUALIFIED', brainId: prepared.brain.id,
      targetProfileId: TARGET, releaseId: deployed.release.id, versionId: deployed.version.id, artifactId: deployed.source.id, receipts};
    phase = 'real-documents-and-grounded-answer';
    const documents = await documentJourney(context, prepared, deployed);
    if (options.stage === 'documents') return {status: 'DOCUMENTS_AND_POC_PASSED_NOT_ENGAGE', brainId: prepared.brain.id,
      targetProfileId: TARGET, releaseId: deployed.release.id, sourceId: documents.source.sourceId, receipts};
    phase = 'engage';
    return await engageJourney(context, prepared, deployed);
  } catch (error) {
    const result = {status: 'BLOCKED', phase, code: error instanceof JourneyBlocked ? error.code : 'ACTUAL_API_OR_ASSERTION_FAILURE',
      detail: error instanceof JourneyBlocked ? error.message : 'The actual API or a qualification assertion did not pass; inspect the private responses.', receipts,
      ...(checkpoints?.value.steps.brain?.result?.id ? {brainId: checkpoints.value.steps.brain.result.id} : {})};
    privateWrite(receipts, 'last-block.private.json', result);
    return result;
  } finally {
    const logouts = await Promise.allSettled([owner?.logout(), admin?.logout()]);
    privateWrite(receipts, 'session-cleanup.private.json', {observedAt: new Date().toISOString(), ownSessionsClosed: logouts.every(result => result.status === 'fulfilled')});
    process.off('SIGINT', requestStop); process.off('SIGTERM', requestStop);
    unlinkSync(lock);
  }
}

export async function cli(args = process.argv.slice(2)) {
  const {values} = parseArgs({args, options: Object.fromEntries(['state', 'artifact', 'capabilities', 'apply-command', 'supersede-blocked-release', 'supersede-failed-release', 'retry-resource-set', 'supersede-source-artifact', 'ai-state-mode', 'engage-origin', 'engage-phase', 'engage-release', 'engage-shell-url', 'engage-ui-receipt', 'receipts', 'api', 'key-source', 'stage', 'timeout-seconds'].map(name => [name, {type: 'string'}]))});
  requireCondition(values.state, 'STATE_REQUIRED', 'Use --state /absolute/private/installation-state.');
  if (values['apply-command']) assert.match(values['apply-command'], /^[a-z0-9][a-z0-9-]{0,63}$/, 'Use a short explicit apply command identifier');
  if (values['ai-state-mode']) assert.equal(values['ai-state-mode'], 'MANAGED_POSTGRES', 'Only the approved local managed PostgreSQL choice is supported');
  if (values['supersede-blocked-release']) {
    assert.match(values['supersede-blocked-release'], /^rel-[a-f0-9]{8}$/);
    assert.ok(values['apply-command'], 'Superseding a known blocked release requires an explicit new command');
  }
  if (values['supersede-failed-release']) {
    assert.match(values['supersede-failed-release'], /^rel-[a-f0-9]{8}$/);
    assert.ok(values['apply-command'], 'A failed-release retry requires an explicit new command');
    assert.ok(!values['supersede-blocked-release'], 'Choose one explicit failed or pre-apply-blocked release');
  }
  if (values['retry-resource-set']) {
    assert.ok(values['supersede-failed-release'] || values['supersede-blocked-release'], 'An exact retained resource set requires a named terminal release');
    assert.ok(['runtime-only', 'runtime-connector-postgres'].includes(values['retry-resource-set']), 'Unknown retained resource set');
  }
  if (values['supersede-source-artifact']) {
    assert.match(values['supersede-source-artifact'], /^dsa-[a-f0-9]{8}$/);
    assert.ok(values.artifact && values['apply-command'] && values['retry-resource-set']
      && (values['supersede-failed-release'] || values['supersede-blocked-release']), 'Source upgrade requires an actual candidate file and explicit retained-resource review');
  }
  if (values['engage-phase']) assert.ok(['prepare', 'activate'].includes(values['engage-phase']), 'Use prepare or activate for Engage');
  if (values['engage-release']) assert.match(values['engage-release'], /^rel-[a-f0-9]{8}$/);
  const stage = values.stage ?? 'all';
  assert.ok(['preflight', 'retry-review', 'source-upgrade-review', 'prepare', 'release', 'documents', 'engage', 'all'].includes(stage), 'Unknown journey stage');
  const timeoutMs = Number(values['timeout-seconds'] ?? 900) * 1000;
  assert.ok(Number.isSafeInteger(timeoutMs) && timeoutMs >= 1000 && timeoutMs <= 1800000, 'Bounded timeout required');
  const result = await runJourney({...values, stage, timeoutMs, keySource: values['key-source']});
  console.log(JSON.stringify(result));
  if (result.status === 'BLOCKED') process.exitCode = 2;
}
if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  cli().catch(error => { console.error(error.message); process.exitCode = 1; });
}
