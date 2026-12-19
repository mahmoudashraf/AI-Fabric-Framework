import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

async function loadWrapper(file) {
  const source = await readFile(new URL(file, import.meta.url), 'utf8')
  const compiled = ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext, jsx: ts.JsxEmit.React },
    transformers: { before: [context => node => context.factory.updateSourceFile(node,
      node.statements.filter(statement => !ts.isImportDeclaration(statement)))] },
  }).outputText
  const prelude = `let mode; export function setMode(value){mode=value}
    const usePlatformAuth=()=>({installation:mode?{mode}:undefined});
    const React={createElement:(type,props,...children)=>({type,props,children})}; const Alert='Alert';
    const useQuery=()=>{throw Error('Local Desk query must not mount')};
    const useMutation=()=>{throw Error('Local Desk mutation must not mount')};`
  return import(`data:text/javascript;base64,${Buffer.from(prelude + compiled).toString('base64')}`)
}

for (const [file, name, hosted, props] of [
  ['../src/components/customer/CustomerDeskLink.tsx', 'CustomerDeskLink', 'HostedCustomerDeskLink', { target: {} }],
  ['../src/pages/CustomerKnowledgeConnectionsPage.tsx', 'CustomerDeskActivation', 'HostedCustomerDeskActivation', { target: {}, onReady() {} }],
  ['../src/components/kits/KitSupportSpaceSetup.tsx', 'KitSupportSpaceSetup', 'HostedKitSupportSpaceSetup', {}],
]) {
  test(`${name} never mounts Desk hooks locally and retains the hosted component for SaaS`, async () => {
    const module = await loadWrapper(file)
    module.setMode('SELF_HOSTED')
    const local = module[name](props)
    assert.ok(local === null || local.type === 'Alert')
    if (local) assert.deepEqual(local.children, ['LoomAI Desk is not available on this installation.'])
    for (const mode of ['SAAS', undefined]) {
      module.setMode(mode)
      assert.equal(module[name](props).type.name, hosted)
    }
  })
}

test('unconfigured local Desk link never mounts its hosted query; SaaS keeps existing scoped navigation', async () => {
  const source = await readFile(new URL('../src/components/customer/CustomerDeskLink.tsx', import.meta.url), 'utf8')
  const hosted = source.indexOf('function HostedCustomerDeskLink(')
  assert.ok(hosted > 0)
  assert.match(source.slice(0, hosted), /installation\?\.mode === 'SELF_HOSTED' \? null : <HostedCustomerDeskLink target=\{target\}/)
  assert.ok(!source.slice(0, hosted).includes('useQuery({'))
  assert.match(source.slice(hosted), /queryFn: \(\) => fetchDeploymentDesk\(target\), retry: false/)
  assert.match(source.slice(hosted), /safeCustomerAppUrl\(desk\.data\.portalUrl\)/)
  assert.match(source.slice(hosted), /scopedBrainTaskPath\(target\.deploymentId, '\/human-support'/)
})

test('Kit overview disables both automatic and manual Desk reads and hides unsupported setup actions', async () => {
  const source = await readFile(new URL('../src/components/kits/ExperienceKitOverview.tsx', import.meta.url), 'utf8')
  assert.match(source, /enabled: !selfHosted && Boolean\(release\?\.targetProfileId\), retry: false/)
  assert.match(source, /if \(!selfHosted && release\?\.targetProfileId\) void desk\.refetch\(\)/)
  assert.match(source, /const deskPortal = !selfHosted && desk\.data\?\.status/)
  assert.match(source, /selfHosted \? <div className="ek-resource-body"><h2>Human support<\/h2><p>LoomAI Desk is not available/)
  assert.match(source, /humanSupportEnabled=\{!selfHosted && kit\.humanSupportEnabled\}/)
  assert.match(source, /ticketingEnabled=\{!selfHosted && kit\.ticketingEnabled\}/)
})

test('local Brain hides Desk navigation and prevents direct Desk/specialist mounting without changing action reviews', async () => {
  const source = await readFile(new URL('../src/brain/SmartBrainShell.tsx', import.meta.url), 'utf8')
  assert.match(source, /if \(selfHosted && item\.path === 'human-support'\) return null/)
  assert.match(source, /!selfHosted && <Button component=\{RouterLink\} to=\{href\('human-support'\)\}/)
  assert.match(source, /!selfHosted && <Button component=\{RouterLink\} to=\{href\('human-support\/specialists'\)\}/)
  assert.match(source, /selfHosted && section === 'human-support' \? <Alert severity="info">LoomAI Desk is not available/)
  assert.match(source, /<Button component=\{RouterLink\} to=\{href\('action-reviews'\)\}/)
})
