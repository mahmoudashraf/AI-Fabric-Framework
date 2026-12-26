import assert from 'node:assert/strict';
import {test} from 'node:test';
import {assistantEnvironment, flagOptions, reviewAssistantEnablement} from './assistant-flags.mjs';

function fixture() {
  const identity = {installationId: '01234567-89ab-cdef-0123-456789abcdef', config: {mode: 'server'}};
  const env = {PLATFORM_INSTALLATION_MODE: 'SELF_HOSTED', PLATFORM_INSTALLATION_ID: identity.installationId,
    PLATFORM_ASSISTANT_PLATFORM_BASE_URL: 'http://loomai-platform-api-0123456789ab:8088',
    PLATFORM_ASSISTANT_ENABLED: 'false', PLATFORM_ASSISTANT_CONFIGURED_BRAIN_ENABLED: 'false',
    PLATFORM_ASSISTANT_ENCRYPTION_KEY: 'existing-authoring-key', LOOMAI_INSTALLATION_ENCRYPTION_KEY: 'existing-master-key',
    AI_FABRIC_RUNTIME_TRUSTED_BACKEND_API_KEY: 'existing-runtime-key', PLATFORM_DB_PASSWORD: 'existing-database-password',
    JAVA_TOOL_OPTIONS: '-Djavax.net.ssl.trustStore=/run/loomai-lab-cacerts'};
  const ingress = {privateApiAlias: 'loomai-platform-api-0123456789ab', assistantPlatformBaseUrl: env.PLATFORM_ASSISTANT_PLATFORM_BASE_URL,
    sameDockerDaemonVerified: true, dockerNetwork: 'native-network', serverUuid: 'owned-server', destinationUuid: 'owned-destination'};
  const registration = {serverUuid: ingress.serverUuid, destinationUuid: ingress.destinationUuid};
  const deploymentId = 'loomai-configuration-assistant', releaseId = 'rel-1234abcd';
  const brain = {id: deploymentId, templateId: 'managed-configuration-assistant', environment: 'staging', activeVersion: 'v1',
    binding: {customerId: 'loomai-internal', tenantId: 'loomai-platform', customerPlatformManaged: true, tenantPlatformManaged: true}};
  const release = {id: releaseId, deploymentId, deploymentVersionId: 'version-original', sourceArtifactId: 'source-original',
    targetProfileId: 'dtp-self-hosted-staging', providerType: 'COOLIFY', status: 'APPLIED_VERIFIED', verificationStatus: 'PASSED', verificationRunId: 'verified-run'};
  const target = {id: release.targetProfileId, active: true, providerType: 'COOLIFY', credentialRefId: 'self-hosted-coolify', environmentName: 'staging',
    providerConfig: {serverUuid: ingress.serverUuid, destinationUuid: ingress.destinationUuid}};
  const version = {id: release.deploymentVersionId, deploymentId, versionLabel: 'v1', status: 'PUBLISHED'};
  const verification = {id: release.verificationRunId, deploymentId, releaseId, deploymentVersionId: version.id, verificationType: 'POST_APPLY',
    status: 'PASSED', completedAt: '2026-12-01T22:00:00Z', checks: ['runtime_health_http_probe', 'runtime_admin_overview_http_probe',
      'runtime_workflow_assistance_matches_expected'].map(name => ({name, status: 'PASSED'}))};
  const workflow = {defaultProfileId: 'guide', taskBindings: [{task: 'CONFIGURATION', profileId: 'setup'}],
    profiles: [{id: 'setup', specialistRef: 'setup@1', requiredScopes: ['configuration:author']}], goal: {enabled: true}, policy: {maxWriteSteps: 3}};
  const responses = {
    '/api/platform/installation': {mode: 'SELF_HOSTED', customerIdentityProvider: 'LOCAL', setupRequired: false},
    '/api/deployments': [brain], [`/api/deployments/${deploymentId}/releases`]: [release],
    '/api/deployment-provider/target-profiles': [target], [`/api/deployments/${deploymentId}/versions`]: [version],
    [`/api/deployments/${deploymentId}/verification-runs`]: [verification],
    [`/api/deployments/${deploymentId}/versions/${version.id}/artifacts/workflow-assistance.json`]: workflow,
    [`/api/deployment-operations/releases/${releaseId}`]: {providerUsageMode: 'CUSTOMER_KEY'}
  };
  const requests = [], admin = {request: async (resource, options) => {
    requests.push(resource); assert.equal(options, undefined, 'Enablement review may only read actual APIs');
    assert.ok(resource in responses, `Unexpected API ${resource}`); return {value: structuredClone(responses[resource])};
  }};
  return {identity, env, ingress, registration, releaseId, brain, release, target, version, verification, workflow, responses, requests, admin};
}

test('assistant enablement changes only the two existing flags and preserves keys, callback and TLS options', () => {
  const f = fixture(), before = structuredClone(f.env), updated = assistantEnvironment(f.env, f.identity, f.ingress, f.registration);
  assert.deepEqual(Object.keys(updated).filter(key => updated[key] !== before[key]).sort(),
    ['PLATFORM_ASSISTANT_CONFIGURED_BRAIN_ENABLED', 'PLATFORM_ASSISTANT_ENABLED']);
  assert.equal(updated.PLATFORM_ASSISTANT_ENABLED, 'true'); assert.equal(updated.PLATFORM_ASSISTANT_CONFIGURED_BRAIN_ENABLED, 'true');
  assert.deepEqual(f.env, before);
  assert.deepEqual(assistantEnvironment(updated, f.identity, f.ingress, f.registration), updated);
});

test('assistant enablement refuses hosted mode, changed ownership and every non-exact private callback', () => {
  for (const change of [
    f => { f.env.PLATFORM_INSTALLATION_MODE = 'SAAS'; },
    f => { f.env.PLATFORM_INSTALLATION_ID = 'foreign'; },
    f => { f.ingress.sameDockerDaemonVerified = false; },
    f => { f.registration.destinationUuid = 'foreign'; },
    f => { f.env.PLATFORM_ASSISTANT_CUSTOMER_ID = 'foreign'; },
    ...['http://api:8088', 'http://localhost:8088', 'http://public.example:8088', 'https://public.example',
      'http://user@loomai-platform-api-0123456789ab:8088', 'http://loomai-platform-api-0123456789ab:8088/path',
      'http://loomai-platform-api-0123456789ab:8088?query', 'http://loomai-platform-api-0123456789ab:8088#fragment'].map(callback =>
      f => { f.env.PLATFORM_ASSISTANT_PLATFORM_BASE_URL = callback; })
  ]) {
    const f = fixture(); change(f); assert.throws(() => assistantEnvironment(f.env, f.identity, f.ingress, f.registration));
  }
});

test('enablement requires actual verified release and ready workflow evidence without claiming post-restart readiness', async () => {
  const f = fixture(), before = structuredClone(f.env), proof = await reviewAssistantEnablement(f.admin, f);
  assert.equal(proof.releaseId, f.releaseId); assert.equal(proof.verificationRunId, f.verification.id); assert.equal(proof.profileId, 'setup');
  assert.equal(proof.authoringReadyAfterRestart, 'NOT_YET_OBSERVED'); assert.deepEqual(f.env, before);
  assert.equal(f.requests.length, 8);
});

test('enablement accepts the actual passed same-release manual recheck without changing its receipt', async () => {
  const f = fixture(); f.verification.verificationType = 'MANUAL_RERUN';
  const before = structuredClone(f.verification);
  const proof = await reviewAssistantEnablement(f.admin, f);
  assert.equal(proof.releaseId, f.releaseId); assert.equal(proof.verificationRunId, f.verification.id);
  assert.deepEqual(f.verification, before);
});

test('enablement denies blocked, stale, foreign or unverified bindings and missing actual workflow readiness', async () => {
  for (const change of [
    f => { f.responses['/api/platform/installation'].mode = 'SAAS'; },
    f => { f.brain.binding.customerId = 'foreign'; },
    f => { f.brain.activeVersion = 'v2'; },
    f => { f.release.id = 'rel-deadbeef'; },
    f => { f.release.status = 'PRE_APPLY_BLOCKED'; },
    f => { f.release.verificationStatus = 'PENDING'; },
    f => { f.target.providerConfig.destinationUuid = 'foreign'; },
    f => { f.verification.releaseId = 'rel-deadbeef'; },
    f => { f.verification.verificationType = 'PRE_APPLY'; },
    f => { f.verification.checks.pop(); },
    f => { f.verification.checks[2].status = 'SKIPPED'; },
    f => { f.workflow.goal.enabled = false; },
    f => { f.workflow.profiles = []; },
    f => { f.responses[`/api/deployment-operations/releases/${f.releaseId}`].providerUsageMode = 'TEAM_AUTHORIZED'; }
  ]) {
    const f = fixture(); change(f); await assert.rejects(reviewAssistantEnablement(f.admin, f));
  }
});

test('flag helper defaults to review and requires explicit private state and release', () => {
  const args = ['--state', '/private/installation', '--release', 'rel-1234abcd'];
  assert.equal(flagOptions(args).stage, 'review'); assert.equal(flagOptions([...args, '--stage', 'enable']).stage, 'enable');
  assert.equal(flagOptions([...args, '--stage', 'ready']).stage, 'ready');
  assert.throws(() => flagOptions([])); assert.throws(() => flagOptions([...args, '--stage', 'restart']));
});
