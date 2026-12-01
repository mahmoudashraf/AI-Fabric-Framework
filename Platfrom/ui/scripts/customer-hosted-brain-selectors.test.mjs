import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import ts from 'typescript'

const require = createRequire(import.meta.url)
async function load(path, dependencies = {}) {
  const exports = {}
  new Function('require', 'exports', ts.transpileModule(await readFile(new URL(path, import.meta.url), 'utf8'), { compilerOptions: {
    target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX,
  } }).outputText)(name => name in dependencies ? dependencies[name] : require(name), exports)
  return exports
}
const terminology = await load('../src/deploymentTerminology.ts')
const navigation = await load('../src/brain/brainNavigation.ts')
const presentation = await load('../src/brain/brainReleasePresentation.ts', { './brainNavigation': navigation })
const connections = await load('../src/components/customer/customerEngageConnection.ts', { '../../deploymentTerminology': terminology })
const hosted = { id: 'owned-external', name: 'Customer server', providerType: 'CUSTOMER_HOSTED_COMPOSE', environmentName: 'staging', active: true, defaultForRuntime: false, sourceStrategy: 'IMAGE_REGISTRY' }
const managed = { ...hosted, id: 'managed', name: 'Managed staging', providerType: 'COOLIFY', defaultForRuntime: true }
const waiting = { id: 'external-release', deploymentId: 'brain', targetProfileId: hosted.id, providerType: hosted.providerType,
  status: 'CUSTOMER_INSTALLATION_PENDING', provisioningStatus: 'AWAITING_CUSTOMER', verificationStatus: 'NOT_RUN', deploymentVersionId: 'v1', createdAt: '2026-12-01T10:00:00Z' }
const verified = { ...waiting, status: 'APPLIED_VERIFIED', provisioningStatus: 'ACTIVE', verificationStatus: 'PASSED' }

test('external draft header stays neutral without changing managed status or editor/footer truth', async () => {
  for (const changed of [true, false]) {
    assert.deepEqual(presentation.draftHeaderStatus('CUSTOMER_HOSTED_COMPOSE', changed), { label: 'For next export', color: 'text.secondary' })
  }
  for (const provider of ['COOLIFY', 'RAILWAY_API', 'RAILWAY_STUB', undefined]) {
    assert.deepEqual(presentation.draftHeaderStatus(provider, true), { label: 'Changes not applied', color: 'warning.main' })
    assert.deepEqual(presentation.draftHeaderStatus(provider, false), { label: 'Saved configuration', color: 'text.secondary' })
  }
  const shell = await readFile(new URL('../src/brain/SmartBrainShell.tsx', import.meta.url), 'utf8')
  assert.match(shell, /draftHeaderStatus\(targetProfile\?\.providerType, changed\)/)
  assert.match(shell, /<Typography fontSize=\{11\} color=\{headerDraftStatus.color\}>\{headerDraftStatus.label\}<\/Typography>/)
  assert.match(shell, /Shared draft\{workspace.workspace\?\.draft \? ` r\$\{workspace.workspace.draft.revisionNumber\}` : ''\}/)
  assert.match(shell, /editor\?\.message \?\? \(dirty \? 'Unsaved changes'/)
})

test('Brain target visibility matches external Brain/customer/tenant metadata and preserves managed choices', () => {
  const binding = { customerId: 'customer', tenantId: 'tenant' }
  const own = { ...hosted, providerConfig: { customerHosted: { deploymentId: 'brain', ...binding } } }
  assert.equal(navigation.brainTargetVisible(own, 'brain', binding), true)
  for (const owner of [{ deploymentId: 'other-brain', ...binding }, { deploymentId: 'brain', ...binding, customerId: 'other-customer' },
    { deploymentId: 'brain', ...binding, tenantId: 'other-tenant' }, { deploymentId: 'brain' }]) {
    assert.equal(navigation.brainTargetVisible({ ...hosted, providerConfig: { customerHosted: owner } }, 'brain', binding), false)
  }
  for (const config of [null, [], {}, { customerHosted: null }, { customerHosted: [] }]) assert.equal(navigation.brainTargetVisible({ ...hosted, providerConfig: config }, 'brain', binding), false)
  assert.equal(navigation.brainTargetVisible(own, 'brain', null), false)
  assert.equal(navigation.brainTargetVisible(managed, 'brain', null), true)
  assert.equal(navigation.brainTargetVisible({ ...managed, providerType: 'RAILWAY_API' }, 'brain', null), true)
  assert.equal(navigation.brainTargetVisible({ ...managed, providerType: 'FUTURE_PROVIDER' }, 'brain', null), true)
  assert.deepEqual([managed, own, { ...own, id: 'foreign', providerConfig: { customerHosted: { deploymentId: 'different', ...binding } } }]
    .filter(profile => navigation.brainTargetVisible(profile, 'brain', binding)).map(profile => profile.id), [managed.id, own.id])
})

test('the same visibility helper filters every Brain selector without changing the staff global profile API', async () => {
  for (const path of ['../src/brain/SmartBrainShell.tsx', '../src/brain/BrainUpdatesPage.tsx', '../src/pages/RevisionsPage.tsx']) {
    const source = await readFile(new URL(path, import.meta.url), 'utf8')
    assert.match(source, /brainTargetVisible\(/, path)
    assert.match(source, /fetchDeploymentTargetProfiles\(\)/, path)
  }
})

test('selected external runtime has a workspace-wide notice and context-preserving bundle entry', async () => {
  const source = await readFile(new URL('../src/brain/SmartBrainShell.tsx', import.meta.url), 'utf8')
  assert.match(source, /targetProfile\?\.providerType === 'CUSTOMER_HOSTED_COMPOSE' && <Stack data-customer-managed-runtime/)
  assert.match(source, /Customer-managed runtime/)
  assert.match(source, /Documents are managed in Knowledge/)
  assert.match(source, /Host administration uses the bundle's direct API guide/)
  assert.match(source, /to=\{customerHostedBundleHref\}[\s\S]*?>Deployment bundle<\/Button>/)
  const parsed = ts.createSourceFile('SmartBrainShell.tsx', source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX)
  const statements = []
  function visit(node) {
    if (ts.isVariableStatement(node) && node.declarationList.declarations.some(item => ['bundleParams', 'customerHostedBundleHref'].includes(item.name.getText(parsed)))) statements.push(node.getText(parsed))
    if (ts.isExpressionStatement(node) && node.getText(parsed).startsWith("bundleParams.set('panel'")) statements.push(node.getText(parsed))
    ts.forEachChild(node, visit)
  }
  visit(parsed)
  const code = ts.transpileModule(statements.join('\n'), { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } }).outputText
  const href = new Function('location', 'brainId', 'brainPath', `${code}\nreturn customerHostedBundleHref;`)(
    { search: '?targetProfileId=owned-external&releaseId=external-release&customerId=customer&kitId=kit&returnTo=%2Fkits%2Fkit&panel=technical' }, 'brain', navigation.brainPath)
  const url = new URL(href, 'https://console.example')
  assert.equal(url.pathname, '/smart-brains/brain/updates')
  for (const [key, value] of Object.entries({ targetProfileId: 'owned-external', releaseId: 'external-release', customerId: 'customer', kitId: 'kit', returnTo: '/kits/kit', panel: 'customer-hosted' })) assert.equal(url.searchParams.get(key), value)
})

test('first-install setup does not inherit stale managed-target or active-release entry requirements', async () => {
  const source = await readFile(new URL('../src/brain/SmartBrainShell.tsx', import.meta.url), 'utf8')
  assert.match(source, /customerHostedSetup = section === 'updates' && params.get\('panel'\) === 'customer-hosted'/)
  assert.match(source, /!customerHostedSetup && requestedTarget && profiles.isSuccess && !targetProfile/)
  assert.match(source, /!customerHostedSetup && requestedRelease && releases.isSuccess && !release/)
  assert.match(source, /workspace.deploymentsLoading[\s\S]*?!valid \? <Alert severity="error"/)
  assert.match(source, /emptyLabel=\{customerHostedSetup && workspace.workspace\?\.access.canAdmin &&[\s\S]*?'Choose installation environment below' : undefined\}/)
})

test('external pending installation stays distinct from managed progress and cannot freeze environment choices', () => {
  assert.equal(presentation.releaseInProgress(waiting), false)
  assert.equal(presentation.targetReleaseState([waiting], hosted.id).label, 'Not deployed')
  assert.equal(presentation.targetReleaseState([verified], hosted.id).label, 'Verified')
  assert.deepEqual(presentation.groupEnvironmentTargets([managed, hosted])[0][1].map(row => row.id), [managed.id, hosted.id])
})

test('canonical environment picker preserves exact destination choice instead of substituting a managed default', async () => {
  let chooser
  const selected = []
  const picker = await load('../src/brain/BrainEnvironmentSwitch.tsx', {
    './brainReleasePresentation': presentation, '../deploymentTerminology': terminology,
    react: { useState: () => [null, value => { chooser = value }] },
  })
  function nodes(value) {
    if (Array.isArray(value)) return value.flatMap(nodes)
    return value && typeof value === 'object' ? [value, ...nodes(value.props?.children)] : []
  }
  const props = { profiles: [managed, hosted], releases: [waiting], versions: [], selectedId: hosted.id, unavailable: false, loading: false, disabled: false, onChange: id => selected.push(id) }
  const tree = picker.BrainEnvironmentSwitch(props)
  const button = nodes(tree).find(node => node.props?.['aria-label'] === 'View Staging')
  assert.equal(button.props.disabled, false)
  button.props.onClick()
  assert.equal(chooser, 'staging')
  assert.deepEqual(selected, [], 'multiple targets require an exact choice even when a managed default exists')
  assert.ok(nodes(tree).some(node => Array.isArray(node.props?.children) && node.props.children.includes('Your infrastructure')))
  const onlyExternal = picker.BrainEnvironmentSwitch({ ...props, profiles: [hosted] })
  nodes(onlyExternal).find(node => node.props?.['aria-label'] === 'View Staging').props.onClick()
  assert.deepEqual(selected, [hosted.id])
})

test('Engage connection helpers keep the exact owned external target/release and never fall back to Railway', () => {
  const current = { customerId: 'customer', consumerId: 'consumer', boundDeploymentId: 'brain', boundTargetProfileId: hosted.id, boundReleaseId: verified.id, status: 'ACTIVE' }
  assert.equal(connections.initialConnectionTarget([managed, hosted], hosted.id, managed.id), hosted.id)
  assert.equal(connections.initialConnectionTarget([managed], hosted.id, managed.id), '')
  assert.deepEqual(connections.connectionEnvironmentSelection('staging', [managed, hosted], [verified], current, managed.id), { targetId: hosted.id, releaseId: verified.id })
  assert.deepEqual(connections.initialDeploymentConnection([managed, hosted], [verified], [current], 'customer', 'brain', current.consumerId, managed.id), { targetId: hosted.id, releaseId: verified.id, issue: null })
  assert.equal(connections.initialConnectionRelease([waiting], hosted.id), '')
  assert.equal(connections.connectableRelease(waiting), false)
})

test('existing Revisions helpers label external targets and cannot infer a legacy Railway console link', async () => {
  const source = await readFile(new URL('../src/pages/RevisionsPage.tsx', import.meta.url), 'utf8')
  const parsed = ts.createSourceFile('RevisionsPage.tsx', source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX)
  const names = ['isRecord', 'readProviderConsoleUrl', 'readProviderProjectName', 'targetProfileLabel']
  const helpers = parsed.statements.filter(node => ts.isFunctionDeclaration(node) && names.includes(node.name?.text)).map(node => node.getText(parsed)).join('\n')
  const exports = {}
  new Function('deploymentEnumLabel', 'exports', ts.transpileModule(`${helpers}\nexport { ${names.join(', ')} };`, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
  }).outputText)(terminology.deploymentEnumLabel, exports)
  const old = { projectId: 'legacy-project', projectName: 'Legacy project', railway: { projectId: 'other-project' } }
  assert.equal(exports.readProviderConsoleUrl(old, hosted.providerType), null)
  assert.equal(exports.readProviderProjectName(old, hosted.providerType), null)
  assert.equal(exports.readProviderConsoleUrl(old, 'FUTURE_PROVIDER'), null)
  assert.equal(exports.readProviderConsoleUrl(old, 'RAILWAY_API'), 'https://railway.com/project/legacy-project')
  assert.equal(exports.readProviderConsoleUrl({ fqdn: 'managed.example' }, 'COOLIFY'), 'https://managed.example')
  assert.match(exports.targetProfileLabel(hosted), /Your infrastructure/)
  assert.equal(terminology.deploymentEnumLabel(hosted.providerType), 'Your infrastructure')
  assert.equal(terminology.deploymentEnumLabel('FUTURE_PROVIDER'), 'FUTURE_PROVIDER')
  const api = await readFile(new URL('../src/api/platformApi.ts', import.meta.url), 'utf8')
  assert.match(api, /type DeploymentProviderType = [^\n]*'CUSTOMER_HOSTED_COMPOSE'/)
})

test('legacy Revisions mutation rejects managed apply for an external destination but preserves managed calls', async () => {
  const source = await readFile(new URL('../src/pages/RevisionsPage.tsx', import.meta.url), 'utf8')
  const parsed = ts.createSourceFile('RevisionsPage.tsx', source, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX)
  let declaration
  function visit(node) {
    if (ts.isVariableStatement(node) && node.declarationList.declarations.some(item => item.name.getText(parsed) === 'applyMutation')) declaration = node.getText(parsed)
    ts.forEachChild(node, visit)
  }
  visit(parsed)
  assert.ok(declaration)
  const code = ts.transpileModule(declaration, { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS } }).outputText
  const calls = []
  const create = external => new Function('useMutation', 'customerHostedApplyTarget', 'applyDeploymentVersion', 'activeTargetProfiles', `${code}\nreturn applyMutation;`)(config => config, external, (...args) => calls.push(args), [hosted, managed])
  const command = { deploymentId: 'brain', versionId: 'v1', targetProfileId: hosted.id, sourceArtifactId: 'image', operationKey: 'key' }
  assert.throws(() => create(true).mutationFn(command), /not managed apply/)
  assert.equal(calls.length, 0)
  assert.throws(() => create(false).mutationFn({ ...command, targetProfileId: 'foreign-external' }), /authorized active destination/)
  create(false).mutationFn({ ...command, targetProfileId: managed.id })
  assert.deepEqual(calls[0], ['brain', 'v1', managed.id, 'image', 'key'])
  const operations = await readFile(new URL('../src/components/DeploymentProviderOperationsPanel.tsx', import.meta.url), 'utf8')
  assert.match(operations, /renderProfileActions[^\n]*CUSTOMER_HOSTED_COMPOSE'[\s\S]*?Customer-managed installation/)
  assert.match(source, /Direct host access: see PRIVATE_API.md/)
  assert.match(source, /enabled: !customerHostedApplyTarget/)
  const updates = await readFile(new URL('../src/brain/BrainUpdatesPage.tsx', import.meta.url), 'utf8')
  assert.match(updates, /fetchDeploymentTargetContext\(target!\), enabled: Boolean\(target\) && !customerHosted/)
})
