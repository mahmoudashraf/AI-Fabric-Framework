import assert from 'node:assert/strict';
import {mkdirSync, readFileSync, rmdirSync} from 'node:fs';
import path from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {Api, digest, privateJson} from './journey-api.mjs';

const DEPLOYMENT = 'loomai-configuration-assistant';
const FLAGS = ['PLATFORM_ASSISTANT_ENABLED', 'PLATFORM_ASSISTANT_CONFIGURED_BRAIN_ENABLED'];

export function assistantEnvironment(env, identity, ingress, registration) {
  assert.match(identity.installationId ?? '', /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/);
  assert.equal(env.PLATFORM_INSTALLATION_MODE, 'SELF_HOSTED');
  assert.equal(env.PLATFORM_INSTALLATION_ID, identity.installationId);
  assert.equal(identity.config.mode, 'server', 'Only the installer-owned single-server deployment is supported');
  const alias = 'loomai-platform-api-' + identity.installationId.replaceAll('-', '').slice(0, 12);
  const callback = `http://${alias}:8088`;
  assert.equal(ingress.privateApiAlias, alias); assert.equal(ingress.assistantPlatformBaseUrl, callback);
  assert.equal(env.PLATFORM_ASSISTANT_PLATFORM_BASE_URL, callback, 'Callback must be the exact installer-owned private origin');
  assert.equal(ingress.sameDockerDaemonVerified, true);
  assert.ok(ingress.dockerNetwork && ingress.serverUuid && ingress.destinationUuid);
  assert.equal(ingress.serverUuid, registration.serverUuid); assert.equal(ingress.destinationUuid, registration.destinationUuid);
  assert.equal(env.PLATFORM_ASSISTANT_DEPLOYMENT_ID ?? DEPLOYMENT, DEPLOYMENT);
  assert.equal(env.PLATFORM_ASSISTANT_CUSTOMER_ID ?? 'loomai-internal', 'loomai-internal');
  assert.equal(env.PLATFORM_ASSISTANT_TENANT_ID ?? 'loomai-platform', 'loomai-platform');
  assert.ok(env.PLATFORM_ASSISTANT_ENCRYPTION_KEY?.trim(), 'Keep the existing authoring encryption key');
  for (const key of FLAGS) assert.ok(['false', 'true'].includes(env[key]), 'Both existing assistant flags must be explicit booleans');
  return {...env, ...Object.fromEntries(FLAGS.map(key => [key, 'true']))};
}

export async function reviewAssistantEnablement(admin, {identity, env, ingress, registration, releaseId}) {
  assistantEnvironment(env, identity, ingress, registration);
  assert.match(releaseId ?? '', /^rel-[a-f0-9]{8}$/, 'Name the actual verified assistant release');
  assert.ok(!env.PLATFORM_ASSISTANT_MANAGED_RELEASE_ID || env.PLATFORM_ASSISTANT_MANAGED_RELEASE_ID === releaseId,
    'Configured release pin differs from the reviewed release');
  const installation = (await admin.request('/api/platform/installation')).value;
  assert.ok(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL' && installation.setupRequired === false);
  const brain = (await admin.request('/api/deployments')).value.find(row => row.id === DEPLOYMENT);
  assert.ok(brain?.templateId === 'managed-configuration-assistant' && brain.binding?.customerId === 'loomai-internal'
    && brain.binding.tenantId === 'loomai-platform' && brain.binding.customerPlatformManaged === true && brain.binding.tenantPlatformManaged === true,
  'Only the internal managed assistant binding may be enabled');
  const releases = (await admin.request(`/api/deployments/${DEPLOYMENT}/releases`)).value;
  const release = releases[0];
  assert.ok(release?.id === releaseId && release.deploymentId === DEPLOYMENT && release.providerType === 'COOLIFY'
    && release.status === 'APPLIED_VERIFIED' && release.verificationStatus === 'PASSED' && release.verificationRunId,
  'The named release must be the latest actually verified assistant release');
  assert.ok(['dtp-self-hosted-staging', 'dtp-self-hosted-production'].includes(release.targetProfileId));
  const target = (await admin.request('/api/deployment-provider/target-profiles')).value.find(row => row.id === release.targetProfileId);
  assert.ok(target?.active === true && target.providerType === 'COOLIFY' && target.credentialRefId === 'self-hosted-coolify'
    && target.id === 'dtp-self-hosted-' + target.environmentName && brain.environment === target.environmentName
    && target.providerConfig?.serverUuid === ingress.serverUuid && target.providerConfig.destinationUuid === ingress.destinationUuid,
  'Release target must retain its exact native installer registration');
  const version = (await admin.request(`/api/deployments/${DEPLOYMENT}/versions`)).value.find(row => row.id === release.deploymentVersionId);
  assert.ok(version?.deploymentId === DEPLOYMENT && version.status === 'PUBLISHED' && version.versionLabel
    && brain.activeVersion === version.versionLabel, 'The verified release must still be the active immutable published version');
  const verification = (await admin.request(`/api/deployments/${DEPLOYMENT}/verification-runs`)).value.find(row => row.id === release.verificationRunId);
  assert.ok(verification?.deploymentId === DEPLOYMENT && verification.releaseId === release.id && verification.deploymentVersionId === version.id
    && ['POST_APPLY', 'MANUAL_RERUN'].includes(verification.verificationType) && verification.status === 'PASSED' && verification.completedAt,
  'The release needs its actual completed post-apply verification run');
  for (const name of ['runtime_health_http_probe', 'runtime_admin_overview_http_probe', 'runtime_workflow_assistance_matches_expected'])
    assert.ok(verification.checks?.some(check => check.name === name && check.status === 'PASSED'), `Required actual verification check missing: ${name}`);
  const workflow = (await admin.request(`/api/deployments/${DEPLOYMENT}/versions/${version.id}/artifacts/workflow-assistance.json`)).value;
  let profileId = workflow.defaultProfileId;
  for (const route of workflow.taskBindings ?? []) if (route.task === 'CONFIGURATION') profileId = route.profileId;
  const profile = workflow.profiles?.find(row => row.id === profileId);
  assert.ok(profile?.specialistRef && Array.isArray(profile.requiredScopes) && workflow.goal?.enabled === true
    && Number.isInteger(workflow.policy?.maxWriteSteps) && workflow.policy.maxWriteSteps > 0,
  'The server-validated published workflow must contain the configured authoring profile and autonomous goal');
  const operation = (await admin.request(`/api/deployment-operations/releases/${release.id}`)).value;
  assert.equal(operation.providerUsageMode, 'CUSTOMER_KEY', 'Enabling cannot introduce hosted provider funding');
  return {observedAt: new Date().toISOString(), installationId: identity.installationId, deploymentId: DEPLOYMENT, releaseId: release.id,
    versionId: version.id, sourceArtifactId: release.sourceArtifactId, targetProfileId: target.id, verificationRunId: verification.id,
    workflowArtifactFingerprint: digest(workflow), profileId, privateCallback: env.PLATFORM_ASSISTANT_PLATFORM_BASE_URL,
    gate: 'ACTUAL_VERIFIED_RELEASE_WITH_READY_PUBLISHED_WORKFLOW', authoringReadyAfterRestart: 'NOT_YET_OBSERVED'};
}

export function flagOptions(argv) {
  const result = {stage: 'review', installerRoot: path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../infra/self-hosted')};
  const seen = new Set();
  for (let index = 0; index < argv.length; index += 2) {
    const key = {'--state': 'state', '--release': 'releaseId', '--stage': 'stage', '--installer-root': 'installerRoot'}[argv[index]];
    assert.ok(key && argv[index + 1] && !seen.has(key), 'Use --state PRIVATE_PATH --release rel-ID --stage review|enable|ready --installer-root PATH');
    seen.add(key); result[key] = argv[index + 1];
  }
  assert.ok(path.isAbsolute(result.state ?? '') && path.isAbsolute(result.installerRoot));
  assert.match(result.releaseId ?? '', /^rel-[a-f0-9]{8}$/); assert.ok(['review', 'enable', 'ready'].includes(result.stage));
  return result;
}

export async function runAssistantFlags(input) {
  const installer = await import(pathToFileURL(path.join(input.installerRoot, 'lib.mjs')).href);
  const state = installer.safeState(input.state), lock = path.join(state, '.command-lock');
  mkdirSync(lock, {mode: 0o700});
  let admin, outcome = {stage: input.stage, status: 'INCOMPLETE', apiRestartPerformed: false, grantChanged: false};
  try {
    const identity = installer.readInstallation(state);
    const envFile = path.join(state, 'backend.env'), original = readFileSync(envFile, 'utf8'), env = installer.readEnv(envFile);
    const ingress = privateJson(path.join(state, 'native-ingress.private.json'));
    const registration = privateJson(path.join(state, 'coolify-registration.private.json'));
    const updated = assistantEnvironment(env, identity, ingress, registration);
    const credentials = privateJson(path.join(state, 'first-admin.private.json'));
    admin = new Api(`http://127.0.0.1:${identity.config.ports.api}`, {receiptDir: path.join(state, 'assistant-flags-api')});
    await admin.login(credentials.email, credentials.password, 'PLATFORM_ADMIN');
    const proof = await reviewAssistantEnablement(admin, {identity, env, ingress, registration, releaseId: input.releaseId});
    outcome = {...outcome, ...proof};
    if (input.stage === 'enable') {
      assert.equal(readFileSync(envFile, 'utf8'), original, 'Backend configuration changed during review; nothing was overwritten');
      if (FLAGS.some(key => env[key] !== updated[key])) installer.privateWrite(state, 'backend.env', installer.envText(updated));
      outcome.status = 'FLAGS_SAVED_API_RESTART_REQUIRED'; outcome.changedKeys = FLAGS.filter(key => env[key] !== updated[key]);
    } else if (input.stage === 'ready') {
      assert.ok(FLAGS.every(key => env[key] === 'true'), 'Enable both flags through the reviewed stage first');
      const status = (await admin.request('/api/configuration-assistant/status')).value;
      assert.ok(status.enabled === true && status.ready === true && status.engine === 'CONFIGURED_BRAIN' && status.autonomousEnabled === true,
        'Actual configured authoring binding is not ready after restart');
      outcome.status = 'ACTUAL_CONFIGURED_AUTHORING_BINDING_READY'; outcome.authoringReadyAfterRestart = 'OBSERVED';
    } else outcome.status = 'VERIFIED_ENABLEMENT_REVIEW_PASSED_NOT_ENABLED';
  } catch (error) {
    outcome.failure = admin ? admin.sanitize(error.message) : 'Installer-owned configuration did not pass validation';
  } finally {
    try { await admin?.logout(); } catch { outcome.logoutUnconfirmed = true; outcome.status = 'INCOMPLETE'; }
    try { installer.privateWrite(state, 'assistant-flags.private.json', installer.json(outcome)); } finally { rmdirSync(lock); }
  }
  return outcome;
}

if (process.argv[1] && pathToFileURL(path.resolve(process.argv[1])).href === import.meta.url) {
  const result = await runAssistantFlags(flagOptions(process.argv.slice(2)));
  console.log(JSON.stringify(result)); if (result.status === 'INCOMPLETE') process.exitCode = 1;
}
