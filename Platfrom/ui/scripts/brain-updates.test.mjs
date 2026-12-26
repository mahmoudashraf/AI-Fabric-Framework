import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import ts from 'typescript'
import React from 'react'
import { renderToStaticMarkup } from 'react-dom/server'

const require = createRequire(import.meta.url)
const profiles = {}
new Function('require', 'exports', ts.transpileModule(await readFile(new URL('../src/aiBehaviourProfiles.ts', import.meta.url), 'utf8'), {
  compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS },
}).outputText)(require, profiles)
const source = await readFile(new URL('../src/brain/BrainUpdatesPage.tsx', import.meta.url), 'utf8')
async function loadModule(path, dependencies = {}) {
  const result = {}
  new Function('require', 'exports', ts.transpileModule(await readFile(new URL(path, import.meta.url), 'utf8'), { compilerOptions: {
    target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX,
  } }).outputText)(name => name in dependencies ? dependencies[name] : require(name), result)
  return result
}
const navigation = await loadModule('../src/brain/brainNavigation.ts')
const presentation = await loadModule('../src/brain/brainReleasePresentation.ts', { './brainNavigation': navigation })
const versionView = await loadModule('../src/brain/BrainReleaseVersions.tsx', { './brainReleasePresentation': presentation })
const autonomy = await loadModule('../src/brain/conversationalAutonomy.ts')
const skills = await loadModule('../src/brain/skillBindings.ts')
const previews = await loadModule('../src/brain/brainChangePreview.ts', { '../aiBehaviourProfiles': profiles, './conversationalAutonomy': autonomy, './skillBindings': skills, '../assistant/externalWorker': await loadModule('../src/assistant/externalWorker.ts') })
const previewView = await loadModule('../src/brain/BrainChangeComparison.tsx')
const deploymentPolicy = await loadModule('../src/developer/deploymentPolicy.ts')
const revisions = await readFile(new URL('../src/pages/RevisionsPage.tsx', import.meta.url), 'utf8')
const fields = ['actionsConfig', 'entityConfig', 'routingConfig', 'providerConfig', 'securityConfig',
  'promptConfig', 'knowledgeSourceConfig', 'shellConfig', 'marketplaceDatasetConfig', 'behaviorConfig']
const draft = { id: 'draft-1', deploymentId: 'brain-1', updatedAt: '2026-11-07T12:00:00Z', revisionNumber: 13,
  ...Object.fromEntries(fields.map(key => [key, {}])), promptConfig: { tone: 'Consultative', prompt: 'DO_NOT_PROJECT_THIS_VALUE' } }
const manifest = { deploymentId: 'brain-1', versionId: 'v12', ...Object.fromEntries(fields.map(key => [key, {}])) }
const release = { id: 'release-12', deploymentId: 'brain-1', deploymentVersionId: 'v12', targetProfileId: 'target-1',
  status: 'APPLIED_VERIFIED', provisioningStatus: 'ACTIVE', verificationStatus: 'PASSED', createdAt: '2026-11-06T12:00:00Z' }
let canEdit = true
let canOperate = true
let canAdmin = true
let selectedTargetAvailable = true
let locationSearch = '?targetProfileId=target-1'
let exportProps
const selectedDeploymentSummary = { id: 'brain-1', environment: 'staging', binding: { customerId: 'customer', tenantId: 'tenant' } }
let selectedProviderType = 'COOLIFY'
let registered
const queryData = {
  'deployment-draft': draft, 'deployment-config-diff-center': undefined,
  'deployment-versions': [{ id: 'v12', versionLabel: 'v12' }], 'deployment-releases': [release],
  'deployment-verification-runs': [], 'brain-updates-target': { runtimeBaseUrl: 'https://runtime.example.test' },
  'deployment-version-manifest': manifest,
}
const api = new Proxy({}, { get: () => () => { throw new Error('No real API is permitted in focused tests') } })
const dependencies = {
  '../developer/deploymentPolicy': deploymentPolicy,
  '../api/platformApi': api,
  '../aiBehaviourProfiles': profiles,
  '../auth/PlatformAuthProvider': { usePlatformAuth: () => ({ session: { role: 'CUSTOMER_ADMIN', actorId: 'actor', customerId: 'customer' } }) },
  '../pages/RevisionsPage': { RevisionsPage: () => null },
  '../workspace/DeploymentWorkspaceContext': { useDeploymentWorkspace: () => ({ selectedDeploymentId: 'brain-1', selectedDeploymentSummary, workspace: {
    access: { canEdit, canOperate, canAdmin }, lifecycle: { savedDraftMatchesLatestPublished: false }, draft, deployment: { name: 'Test Brain' },
  } }) },
  './BrainWorkspaceContext': { useBrainWorkspace: () => ({ brainId: 'brain-1', targetProfileId: selectedTargetAvailable ? 'target-1' : '',
    targetProfile: selectedTargetAvailable ? { id: 'target-1', active: true, environmentName: 'Staging', name: 'London staging', providerType: selectedProviderType } : null,
    release: selectedTargetAvailable ? release : null, target: selectedTargetAvailable ? { deploymentId: 'brain-1', targetProfileId: 'target-1', releaseId: 'release-12' } : null, href: section => `/smart-brains/brain-1/${section}` }), useBrainEditor: state => { registered = state } },
  './BrainCustomerReleaseTasks': { BrainCustomerReleaseTasks: () => null },
  './CustomerHostedBrainExport': { CustomerHostedBrainExport: props => { exportProps = props; return null } },
  './brainNavigation': navigation,
  './brainReleasePresentation': presentation,
  './BrainReleaseVersions': versionView,
  './brainChangePreview': previews,
  './BrainChangeComparison': previewView,
  './BrainSetupChecks': { BrainSetupChecks: () => null },
  './setupChecks': { useBrainSetupChecks: () => ({ data: undefined, pending: false, run: async () => {} }) },
  'react-router-dom': { useNavigate: () => () => {}, useLocation: () => ({ pathname: '/smart-brains/brain-1/updates', search: locationSearch }),
    Link: ({ to, children }) => React.createElement('a', { href: to }, children) },
  '@tanstack/react-query': {
    useQuery: options => ({ data: queryData[options.queryKey[0]], isSuccess: true, isLoading: false, isError: false }),
    useQueryClient: () => ({ invalidateQueries: async () => {} }),
    useMutation: () => ({ isPending: false, isSuccess: false, isError: false }),
  },
}
const exports = {}
new Function('require', 'exports', ts.transpileModule(source, { compilerOptions: {
  target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX,
} }).outputText)(name => name in dependencies ? dependencies[name] : require(name), exports)

test('provider outcome summary names the saved conversation mode without projecting credentials', () => {
  assert.match(exports.outcomeSummary('providerConfig', { conversationalAutonomy: { enabled: true }, token: 'SECRET' }), /^Autonomous conversations/)
  assert.match(exports.outcomeSummary('providerConfig', { conversationalAutonomy: { enabled: false } }), /^Standard conversations/)
  assert.match(exports.outcomeSummary('providerConfig', {}), /^Standard conversations/)
  assert.ok(!exports.outcomeSummary('providerConfig', { token: 'SECRET' }).includes('SECRET'))
})

test('compares all ten sections with the selected target immutable manifest', () => {
  const changes = exports.buildUpdateChanges(draft, manifest, 'v12')
  assert.equal(changes.length, 10)
  assert.deepEqual(changes.filter(item => item.changed).map(item => item.key), ['promptConfig'])
  for (const key of ['knowledgeSourceConfig', 'shellConfig', 'marketplaceDatasetConfig', 'behaviorConfig']) {
    const changedDraft = { ...draft, [key]: { enabled: true } }
    assert.equal(exports.buildUpdateChanges(changedDraft, manifest, 'v12').find(item => item.key === key).changed, true)
  }
})

test('a task-only skill change stays visible even when an aggregate reports matching settings', () => {
  const pin = { targetKind: 'TASK', target: 'journey-plan', name: 'remediation-planning', version: '0.1.0', digest: 'a'.repeat(64) }
  const before = { ...manifest, behaviorConfig: { skillBindings: [pin] } }
  const after = { ...draft, behaviorConfig: { skillBindings: [{ ...pin, version: '0.2.0' }] } }
  const diff = { live: { referenceId: 'v12' }, draft: { referenceId: draft.id, updatedAt: draft.updatedAt },
    sections: [{ key: 'behavior', draftMatchesLive: true }] }
  assert.equal(exports.buildUpdateChanges(after, before, 'v12', diff).find(item => item.key === 'behaviorConfig').changed, true)
  try {
    queryData['deployment-draft'] = after
    queryData['deployment-version-manifest'] = before
    const html = renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
    assert.match(html, /Task: journey-plan/)
    assert.match(html, /remediation-planning · 0\.1\.0 → remediation-planning · 0\.2\.0/)
  } finally {
    queryData['deployment-draft'] = draft
    queryData['deployment-version-manifest'] = manifest
  }
})

test('does not relabel a deployment-wide diff as a different target comparison', () => {
  const diff = { live: { referenceId: 'another-target-version' }, draft: { referenceId: draft.id, updatedAt: draft.updatedAt },
    sections: [{ key: 'prompts', draftMatchesLive: true, liveValue: 'WRONG_TARGET', draftValue: 'WRONG_DRAFT' }] }
  const changes = exports.buildUpdateChanges(draft, manifest, 'v12', diff)
  assert.equal(changes.find(item => item.key === 'promptConfig').changed, true)
  assert.ok(!JSON.stringify(changes).includes('WRONG_TARGET'))
})

test('uses canonical server summary only for matching target version and saved draft stamp', () => {
  const diff = { live: { referenceId: 'v12' }, draft: { referenceId: draft.id, updatedAt: draft.updatedAt },
    sections: [{ key: 'entities', draftMatchesLive: true, liveValue: '3 collections', draftValue: '3 collections' }] }
  const changes = exports.buildUpdateChanges(draft, { ...manifest, entityConfig: { compiled: true } }, 'v12', diff)
  assert.equal(changes.find(item => item.key === 'entityConfig').changed, false)
  assert.equal(changes.find(item => item.key === 'entityConfig').current, '3 collections')
})

test('missing or wrong-version manifests remain unknown, not an empty successful comparison', () => {
  for (const missing of [undefined, { deploymentId: 'other', versionId: 'v12' }, { ...manifest, versionId: 'v11' }]) {
    assert.ok(exports.buildUpdateChanges(draft, missing, 'v12').every(item => item.changed === null))
  }
  assert.ok(exports.buildUpdateChanges(draft, undefined, null).every(item => item.changed === true))
})

test('canonical comparison ignores object order but preserves array order and unknown fields', () => {
  assert.equal(exports.stableConfig({ b: 2, a: { z: 1, y: 3 } }), exports.stableConfig({ a: { y: 3, z: 1 }, b: 2 }))
  assert.notEqual(exports.stableConfig([1, 2]), exports.stableConfig([2, 1]))
  assert.notEqual(exports.stableConfig(null), exports.stableConfig(undefined))
  assert.notEqual(exports.draftStamp(draft), exports.draftStamp({ ...draft, shellConfig: { unknownSetting: true } }))
})

test('response choices use structured saved metadata and actual catalogue labels, not prompt text', () => {
  const catalogue = { groups: [{ key: 'tone', label: 'Tone', options: [
    { id: 'professional', label: 'Professional' }, { id: 'consultative', label: 'Consultative' },
  ] }] }
  const applied = { ...manifest, promptConfig: { aiBehaviour: { schemaVersion: 'loomai-ai-behaviour-v1', tone: { presetId: 'professional' } } } }
  const saved = { ...draft, promptConfig: { aiBehaviour: { schemaVersion: 'loomai-ai-behaviour-v1', tone: { presetId: 'consultative' } } } }
  const changes = exports.buildUpdateChanges(saved, applied, 'v12', undefined, catalogue)
  assert.equal(changes.find(item => item.key === 'promptConfig').current, 'Tone: Professional')
  assert.equal(changes.find(item => item.key === 'promptConfig').next, 'Tone: Consultative')
})

test('focused details expose field paths, never stored values or secrets', () => {
  const details = exports.configurationFieldChanges({ secretRef: 'old-secret', nested: { a: 1 }, removed: true }, { secretRef: 'new-secret', nested: { a: 2 }, added: true })
  assert.deepEqual(details.map(item => [item.path, item.change]), [['$.added', 'Added'], ['$.nested.a', 'Changed'], ['$.removed', 'Removed'], ['$.secretRef', 'Changed']])
  assert.ok(!JSON.stringify(details).includes('new-secret'))
})

test('release polling preserves pending provider confirmation and terminal failures', () => {
  assert.equal(exports.updatesReleaseInProgress(release), false)
  for (const status of ['APPLY_REQUESTED', 'PRE_APPLY_VERIFYING', 'PROVISIONING', 'VERIFYING']) assert.equal(exports.updatesReleaseInProgress({ ...release, status }), true)
  assert.equal(exports.updatesReleaseInProgress({ ...release, status: 'PROVISIONING', provisioningStatus: 'AWAITING_CONFIRMATION' }), true)
  assert.equal(exports.updatesReleaseInProgress({ ...release, status: 'FAILED', provisioningStatus: 'FAILED', verificationStatus: 'NOT_RUN' }), false)
})

test('page mounts read-only queries, registers one shared footer and does not project raw config', () => {
  const html = renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
  assert.match(html, /What will change/)
  assert.match(html, /Published versions/)
  assert.match(html, /Compared with Staging v12/)
  assert.ok(!html.includes('DO_NOT_PROJECT_THIS_VALUE'))
  assert.equal(registered.primaryLabel, 'Review & publish version')
  assert.equal(registered.secondaryLabel, 'Back to editing')
  assert.equal(registered.dirty, false)
  assert.equal(registered.canSave, true)
  assert.equal(typeof registered.save, 'function')
})

test('framework status needs a matching Brain and selected target, without requiring the setup form', () => {
  const html = () => renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
  const key = 'customer-brain-upgrade'
  try {
    queryData[key] = null
    assert.doesNotMatch(html(), /Last verified framework/)
    queryData[key] = { deploymentId: 'someone-else', currentFramework: '0.8.74', proposedFramework: '0.8.82', state: 'APPROVED' }
    assert.doesNotMatch(html(), /Last verified framework|Upgrade 0\.8\.82/)
    queryData[key].deploymentId = 'brain-1'
    assert.match(html(), /Last verified framework 0\.8\.74/)
    assert.match(html(), /Upgrade 0\.8\.82/)
    selectedTargetAvailable = false
    assert.doesNotMatch(html(), /Last verified framework|Upgrade 0\.8\.82/)
  } finally {
    selectedTargetAvailable = true
    delete queryData[key]
  }
})

test('viewer has no publication or update command registered', () => {
  canEdit = false; canOperate = false
  const html = renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
  assert.match(html, /Read-only access/)
  assert.equal(registered.save, undefined)
  assert.equal(registered.canSave, false)
  canEdit = true; canOperate = true
})

test('external target keeps publication but offers no managed apply, rerun or non-target-aware Console Try', () => {
  selectedProviderType = 'CUSTOMER_HOSTED_COMPOSE'
  try {
    const html = renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
    assert.match(html, /Run on your infrastructure/)
    assert.match(html, /customer-managed/)
    assert.doesNotMatch(html, /Review &amp; apply|Verify again|Try your AI/)
    assert.equal(registered.primaryLabel, 'Review & publish version')
    assert.equal(typeof registered.save, 'function')
    assert.match(source, /customerHosted \? 'publish-only' : 'publish-update'/)
  } finally { selectedProviderType = 'COOLIFY' }
})

test('export entry does not require an existing managed target and uses the resource admin grant', () => {
  const oldReleases = queryData['deployment-releases']
  const oldTargets = queryData['brain-target-options']
  selectedTargetAvailable = false
  locationSearch = '?panel=customer-hosted'
  queryData['deployment-releases'] = []
  queryData['brain-target-options'] = []
  try {
    canOperate = false; canAdmin = true
    const html = renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
    assert.match(html, /Run on your infrastructure/)
    assert.doesNotMatch(html, /Select an authorized active target/)
    assert.equal(exportProps.targetProfileId, '')
    assert.equal(exportProps.environment, 'staging')
    assert.equal(exportProps.customerId, 'customer')
    assert.equal(exportProps.canOperate, true, 'owned resource admin is not gated by an existing runtime operator selection')
    canOperate = true; canAdmin = false
    renderToStaticMarkup(React.createElement(exports.BrainUpdatesPage))
    assert.equal(exportProps.canOperate, false, 'an operator without Brain administration cannot issue target credentials')
  } finally {
    selectedTargetAvailable = true; locationSearch = '?targetProfileId=target-1'; canOperate = true; canAdmin = true
    queryData['deployment-releases'] = oldReleases
    queryData['brain-target-options'] = oldTargets
  }
})

test('outcome summaries use declared names/counts, not raw action names or prompt content', () => {
  assert.equal(exports.outcomeSummary('actionsConfig', { actions: [{ name: 'domain_internal_name', displayName: 'Find stock' }] }), 'Find stock')
  assert.equal(exports.outcomeSummary('actionsConfig', { actions: [{ name: 'domain_internal_name' }] }), '1 capability')
  assert.equal(exports.outcomeSummary('actionsConfig', { actions: [{ displayName: 'Find stock' }, { name: 'unnamed' }] }), 'Find stock +1')
  assert.equal(exports.outcomeSummary('knowledgeSourceConfig', { sources: [{}] }), '1 source')
  assert.equal(exports.outcomeSummary('promptConfig', { prompt: 'HIDDEN_PROMPT' }), 'Reply preferences and instructions')
  assert.ok(!exports.outcomeSummary('providerConfig', { token: 'HIDDEN_KEY' }).includes('HIDDEN_KEY'))
  const tasks = exports.outcomeSummary('behaviorConfig', { managedTasks: { enabled: true,
    tasks: [{ name: 'Assess request', instructions: 'HIDDEN_INSTRUCTIONS' }, { name: 'Summarise' }, { name: 'Classify' }] } })
  assert.match(tasks, /Managed Tasks enabled.*3 tasks: Assess request, Summarise \+1/)
  assert.equal(tasks.includes('HIDDEN_INSTRUCTIONS'), false)
})

test('advanced existing controls remain scoped, permission checked, and preference writes disabled', () => {
  assert.match(revisions, /scope\?\.brainId \?\? legacyWorkspace.selectedDeploymentId/)
  assert.match(revisions, /enabled: !scope/)
  assert.match(revisions, /if \(scope \|\| !preferencesQuery.isSuccess/)
  assert.match(revisions, /release.targetProfileId === scope.targetProfileId/)
  assert.match(revisions, /window.confirm\(`Update/)
  for (const control of ['RESTORE_IN_PLACE', 'Publish', 'DeploymentTemplateResetButton', 'CustomerVerifiedReleaseAssignments', 'canAdmin', 'canOperate']) assert.ok(revisions.includes(control))
})
