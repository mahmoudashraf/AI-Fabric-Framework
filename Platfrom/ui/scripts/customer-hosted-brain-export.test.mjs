import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import ts from 'typescript'
import { QueryClient } from '@tanstack/react-query'

const require = createRequire(import.meta.url)
const source = await readFile(new URL('../src/brain/CustomerHostedBrainExport.tsx', import.meta.url), 'utf8')
const deploymentPolicy = {}
new Function('exports', ts.transpileModule(await readFile(new URL('../src/developer/deploymentPolicy.ts', import.meta.url), 'utf8'), {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
}).outputText)(deploymentPolicy)
const target = { targetId: 'host-one', releaseId: 'release-one', deploymentId: 'brain', versionId: 'v1', sourceArtifactId: 'image-one',
  environment: 'staging', name: 'My server', runtimeBaseUrl: 'https://brain.example', fundingMode: 'CUSTOMER_KEY',
  state: 'HOST_NOT_DEPLOYED', verified: false, checks: [], requiredLocalSecrets: ['OPENAI_API_KEY'], createdAt: '2026-12-01T10:00:00Z', verifiedAt: null }
const preview = { eligible: true, versionId: 'v1', sourceArtifactId: 'image-one', fundingMode: 'CUSTOMER_KEY', blockers: [], requiredLocalSecrets: ['OPENAI_API_KEY'], excludedData: ['Conversations', 'Vectors', 'Business records'] }
const props = { brainId: 'brain', targetProfileId: 'source-target', environment: 'staging', customerId: 'customer', canOperate: true, initialVersionId: 'v1' }

// Small hook runner exercises commands and rerenders without starting a server or making real API calls.
function harness(options = {}) {
  let current
  let tree
  let rootProps = { ...props, ...options.props }
  const states = new Map()
  const queries = new Map()
  const errors = new Map()
  const pending = []
  const calls = []
  const invalidations = []
  const cancellations = []
  const removals = []
  const queryConfigs = new Map()
  const listeners = new Set()
  const session = { authenticated: true, actorId: 'actor', authenticationMode: 'SUPABASE', role: 'CUSTOMER_ADMIN', customerId: 'customer', ...options.session }
  const auth = { session, error: options.authError }
  const keys = {
    authority: scope => ['customer-hosted-brain', scope],
    root: (scope, brain) => [...keys.authority(scope), brain],
    targets: (scope, brain) => [...keys.root(scope, brain), 'targets'],
    target: (scope, brain, id) => [...keys.root(scope, brain), 'target', id],
    versions: (scope, brain) => [...keys.root(scope, brain), 'versions'],
    sources: (scope, brain, id) => [...keys.root(scope, brain), 'sources', id],
  }
  const data = {
    targets: options.targets ?? [], target: options.target ?? target,
    versions: [{ id: 'v1', deploymentId: 'brain', status: 'PUBLISHED', versionLabel: 'Version one' },
      { id: 'draft', deploymentId: 'brain', status: 'DRAFT', versionLabel: 'NOT_PUBLISHED' },
      { id: 'foreign', deploymentId: 'other', status: 'PUBLISHED', versionLabel: 'FOREIGN_VERSION' }],
    sources: [{ id: 'image-one', imageReference: 'runtime@sha256:one', imageDigest: 'sha256:one' }, { id: 'image-two', imageReference: 'runtime@sha256:two', imageDigest: 'sha256:two' }],
  }
  function slot(initial) {
    const index = current.index++
    if (!(index in current.slots)) current.slots[index] = initial()
    return current.slots[index]
  }
  const hooks = {
    useRef: value => slot(() => ({ current: value })),
    useState: initial => { const state = slot(() => ({ value: typeof initial === 'function' ? initial() : initial })); return [state.value, value => { state.value = typeof value === 'function' ? value(state.value) : value }] },
    useCallback: (callback, dependencies) => {
      const state = slot(() => ({}))
      if (!state.dependencies || dependencies.some((value, index) => !Object.is(value, state.dependencies[index]))) { state.callback = callback; state.dependencies = dependencies }
      return state.callback
    },
    useEffect: (effect, dependencies) => {
      const state = slot(() => ({}))
      if (!state.ran || !dependencies || dependencies.some((value, index) => !Object.is(value, state.dependencies[index]))) {
        state.cleanup?.(); state.ran = true; state.dependencies = dependencies; state.cleanup = effect()
      }
    },
  }
  hooks.useLayoutEffect = hooks.useEffect
  const client = options.client ?? {
    cancelQueries: async ({ queryKey }) => { cancellations.push(queryKey) },
    removeQueries: ({ queryKey }) => {
      removals.push(queryKey)
      for (const id of queries.keys()) if (queryKey.every((value, index) => JSON.parse(id)[index] === value)) queries.delete(id)
    },
    getQueryCache: () => ({ subscribe: listener => { listeners.add(listener); return () => listeners.delete(listener) } }),
    setQueryData: (key, value) => { const id = JSON.stringify(key); queries.set(id, typeof value === 'function' ? value(queries.get(id) ?? data[key[3]]) : value) },
    invalidateQueries: async ({ queryKey }) => { invalidations.push(queryKey) },
  }
  const query = {
    useQueryClient: () => client,
    useQuery: config => {
      const kind = config.queryKey[3]
      queryConfigs.set(kind, config)
      const error = errors.get(kind)
      return { data: queries.get(JSON.stringify(config.queryKey)) ?? data[kind], error, isSuccess: !error && config.enabled !== false,
        isPending: false, isError: Boolean(error), isFetching: false, refetch: async () => { calls.push(['refresh', kind]) } }
    },
    useMutation: config => {
      const mutation = slot(() => ({ isPending: false, isSuccess: false, isError: false }))
      mutation.reset = () => { mutation.isError = false; mutation.isSuccess = false; mutation.error = null }
      mutation.mutateAsync = input => {
        mutation.isPending = true; mutation.isError = false; mutation.variables = input
        const promise = (async () => {
          try { const result = await config.mutationFn(input); mutation.data = result; mutation.isSuccess = true; await config.onSuccess?.(result, input); return result }
          catch (error) { mutation.error = error; mutation.isError = true; await config.onError?.(error, input); throw error }
          finally { mutation.isPending = false }
        })()
        pending.push(promise)
        return promise
      }
      return mutation
    },
  }
  const api = { customerHostedKeys: keys, customerHostedError: () => 'Safe operation error.', customerHostedAccessDenied: error => [401, 403].includes(error?.status),
    previewCustomerHostedBrain: async (...args) => { calls.push(['preview', ...args]); return preview },
    registerCustomerHostedTarget: async (...args) => { calls.push(['register', ...args]); return target },
    verifyCustomerHostedTarget: async (...args) => { calls.push(['verify', ...args]); return { ...target, state: 'VERIFICATION_FAILED', checks: [{ code: 'UNREACHABLE', message: 'Runtime unreachable', status: 'BLOCKED' }] } },
    downloadCustomerHostedBundle: async (...args) => { calls.push(['bundle', ...args]); return new Blob(['compose']) },
    issueCustomerHostedCredentials: async (...args) => { calls.push(['credentials', ...args]); return new Blob(['DO_NOT_RENDER_SECRET']) },
    saveCustomerHostedFile: (blob, kind) => { calls.push(['save', kind]); assert.ok(blob instanceof Blob) },
  }
  Object.assign(api, options.api)
  const result = {}
  const dependencies = {
    react: hooks, '@tanstack/react-query': query,
    '@mui/material': Object.fromEntries(['Alert', 'Box', 'Button', 'Checkbox', 'Chip', 'Divider', 'FormControlLabel', 'LinearProgress', 'MenuItem', 'Stack', 'TextField', 'Typography'].map(name => [name, name])),
    'react-router-dom': { Link: 'RouterLink', useLocation: () => ({ search: '?targetProfileId=source-target&customerId=customer&fromKit=kit-one&panel=customer-hosted' }) },
    '../api/platformApi': { fetchDeploymentVersions: async (...args) => { calls.push(['versions', ...args]); return data.versions },
      fetchCompatibleDeploymentSourceArtifacts: async (...args) => { calls.push(['sources', ...args]); return data.sources } }, '../api/customerHostedBrainApi': api,
    '../auth/PlatformAuthProvider': { usePlatformAuth: () => auth },
    '../developer/deploymentPolicy': deploymentPolicy,
    './BrainWorkspaceContext': { useBrainEditor: state => { result.editor = state } },
    './brainNavigation': { brainPath: (brain, section) => `/smart-brains/${encodeURIComponent(brain)}/${section}` },
  }
  new Function('require', 'exports', ts.transpileModule(source, { compilerOptions: {
    target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX,
  } }).outputText)(name => dependencies[name] ?? (name.startsWith('@mui/icons-material/') ? { __esModule: true, default: 'Icon' } : require(name)), result)
  const seen = new Set()
  function expand(node, path) {
    if (Array.isArray(node)) return node.map((child, index) => expand(child, `${path}/${index}`))
    if (!node || typeof node !== 'object') return node
    if (typeof node.type === 'function') {
      const id = `${path}/${node.type.name}:${node.key ?? ''}`
      seen.add(id)
      const previous = current
      const slots = states.get(id) ?? []
      states.set(id, slots); current = { slots, index: 0 }
      const child = node.type(node.props)
      current = previous
      return expand(child, id)
    }
    return { ...node, props: { ...node.props, children: expand(node.props.children, `${path}/children`), action: expand(node.props.action, `${path}/action`) } }
  }
  function render(next) {
    if (next) rootProps = { ...rootProps, ...next }
    seen.clear()
    tree = expand({ type: result.CustomerHostedBrainExport, props: rootProps }, 'root')
    for (const [id, slots] of states) if (!seen.has(id)) { for (const state of slots) state?.cleanup?.(); states.delete(id) }
    return tree
  }
  function nodes(node) {
    if (arguments.length === 0) node = tree
    if (Array.isArray(node)) return node.flatMap(child => nodes(child))
    return node && typeof node === 'object' ? [node, ...nodes(node.props.children), ...nodes(node.props.action)] : []
  }
  function text(node) {
    if (arguments.length === 0) node = tree
    if (Array.isArray(node)) return node.map(text).join(' ')
    if (node?.type === 'Chip') return node.props.label
    return node && typeof node === 'object' ? text(node.props.children) : typeof node === 'string' ? node : ''
  }
  function field(label) { return nodes().find(node => node.type === 'TextField' && node.props.label === label) }
  function button(label) { return nodes().find(node => node.type === 'Button' && text(node).trim() === label) }
  const output = { result, render, calls, data, errors, session, auth, api, invalidations, text, field, button, nodes, queries, client, cancellations, removals, queryConfigs,
    deny: (kind, status) => {
      const error = Object.assign(new Error('DO_NOT_RENDER_SECRET'), { status })
      errors.set(kind, error)
      for (const listener of [...listeners]) listener({ type: 'updated', query: { queryKey: queryConfigs.get(kind).queryKey, state: { error } } })
      render()
    },
    flush: async () => { await Promise.allSettled(pending); render() },
    change: (label, value) => { field(label).props.onChange({ target: { value } }); render() },
    check: label => { const control = nodes().find(node => node.type === 'FormControlLabel' && node.props.label.includes(label)); control.props.control.props.onChange({ target: { checked: true } }); render() },
    click: async label => { button(label).props.onClick(); await Promise.allSettled(pending); render() },
  }
  render()
  return output
}

async function prepare(h) {
  h.change('Runtime image', 'image-one')
  await h.click('Check requirements')
  h.change('Installation name', 'My server')
  h.change('HTTPS runtime address', 'https://brain.example')
  h.change('Allowed website origins', 'https://app.example\nhttps://app.example')
  h.check('customer-owned credentials')
}

test('opening is read-only and only published owned versions are offered', () => {
  const h = harness()
  assert.equal(h.calls.length, 0)
  assert.match(h.text(), /Version one/)
  assert.doesNotMatch(h.text(), /NOT_PUBLISHED|FOREIGN_VERSION|DO_NOT_RENDER_SECRET/)
  assert.equal(h.button('Register installation').props.disabled, true)
})

test('empty installation selection displays New installation without overlapping the field label', () => {
  const h = harness({ targets: [] })
  const field = h.field('Installation')
  assert.equal(field.props.value, '')
  assert.equal(field.props.SelectProps.displayEmpty, true)
  assert.equal(field.props.InputLabelProps.shrink, true)
  assert.ok(h.nodes(field).some(node => node.type === 'MenuItem' && node.props.value === '' && h.text(node) === 'New installation'))
})

test('first installation needs only the owned published Brain, with no existing authorized or managed targets', async () => {
  const h = harness({ props: { targetProfileId: '', environment: undefined, initialVersionId: null }, targets: [] })
  assert.equal(h.field('Installation environment').props.value, 'staging')
  assert.equal(h.calls.length, 0)
  assert.doesNotMatch(h.text(), /Select an authorized environment/)
  h.change('Published version', 'v1')
  await prepare(h)
  assert.equal(h.button('Register installation').props.disabled, false)
  await h.click('Register installation')
  const command = h.calls.find(([kind]) => kind === 'register')[2]
  assert.equal(command.environment, 'staging')
  assert.equal(command.versionId, 'v1')
  assert.equal(command.sourceArtifactId, 'image-one')
  assert.equal('targetProfileId' in command, false)
  assert.match(h.text(), /Waiting for installation/)
})

test('new installation can explicitly select production independently of the source target', async () => {
  const h = harness({ props: { targetProfileId: '', environment: undefined }, targets: [] })
  await prepare(h)
  h.change('Installation environment', 'production')
  assert.equal(h.button('Register installation').props.disabled, true, 'changing the destination resets explicit customer-managed consent')
  h.check('customer-owned credentials')
  h.api.registerCustomerHostedTarget = async (...args) => { h.calls.push(['register', ...args]); return { ...target, environment: args[1].environment } }
  await h.click('Register installation')
  assert.equal(h.calls.find(([kind]) => kind === 'register')[2].environment, 'production')
  assert.match(h.text(), /Waiting for installation/)
  assert.match(h.text(), /production/)
  assert.equal(h.field('Installation').props.value, target.targetId)
})

test('staging-only policy never offers production, even with a production source default or forged change', async () => {
  const h = harness({ props: { targetProfileId: '', environment: 'production', policy: { allowedEnvironments: ['staging'], tags: [] } }, targets: [] })
  const field = h.field('Installation environment')
  assert.equal(field.props.value, 'staging')
  const options = h.nodes(field).filter(node => node.type === 'MenuItem').map(node => node.props.value)
  assert.deepEqual(options, ['staging'])
  await prepare(h)
  h.change('Installation environment', 'production')
  assert.equal(h.field('Installation environment').props.value, 'staging')
  await h.click('Register installation')
  assert.equal(h.calls.find(([kind]) => kind === 'register')[2].environment, 'staging')
})

test('source environment is only a permitted default; an empty resource allowance cannot register', () => {
  assert.equal(harness({ props: { environment: 'production' } }).field('Installation environment').props.value, 'production')
  assert.equal(harness({ props: { environment: undefined, policy: { allowedEnvironments: ['production'], tags: [] } } }).field('Installation environment').props.value, 'production')
  const denied = harness({ props: { environment: undefined, policy: { allowedEnvironments: [], tags: [] } } })
  assert.match(denied.text(), /resource policy does not allow/)
  assert.equal(denied.queryConfigs.size, 0)
  assert.equal(denied.calls.length, 0)
})

test('requirements, registration confirmation and exact immutable selection are separate actions', async () => {
  const h = harness()
  await prepare(h)
  assert.deepEqual(h.calls[0].slice(0, 3), ['preview', 'brain', { versionId: 'v1', sourceArtifactId: 'image-one' }])
  assert.equal(h.calls.filter(([kind]) => kind === 'register').length, 0)
  assert.equal(h.button('Register installation').props.disabled, false)
  await h.click('Register installation')
  const registration = h.calls.find(([kind]) => kind === 'register')[2]
  assert.equal(registration.environment, 'staging')
  assert.equal(registration.confirmCustomerManagedCredentials, true)
  assert.deepEqual(registration.allowedOrigins, ['https://app.example'])
  assert.equal(registration.versionId, 'v1')
  assert.equal(registration.sourceArtifactId, 'image-one')
  assert.ok(registration.operationKey)
  assert.match(h.text(), /Waiting for installation/)
  assert.ok(h.invalidations.some(key => key[0] === 'deployment-releases'))
})

test('changed images invalidate the old preview and cannot register under stale readiness', async () => {
  const h = harness()
  await prepare(h)
  h.change('Runtime image', 'image-two')
  assert.equal(h.button('Register installation').props.disabled, true)
  assert.doesNotMatch(h.text(), /Ready to register/)
  await h.click('Register installation')
  assert.equal(h.calls.filter(([kind]) => kind === 'register').length, 0)
})

test('private-only installations can register without inventing a browser-origin requirement', async () => {
  const h = harness()
  await prepare(h)
  h.change('Allowed website origins', '')
  assert.equal(h.button('Register installation').props.disabled, false)
  await h.click('Register installation')
  assert.deepEqual(h.calls.find(([kind]) => kind === 'register')[2].allowedOrigins, [])
})

test('a preview for a different published version is not accepted as this selection', async () => {
  const h = harness({ api: { previewCustomerHostedBrain: async () => ({ ...preview, versionId: 'other-version' }) } })
  await prepare(h)
  assert.equal(h.button('Register installation').props.disabled, true)
  assert.doesNotMatch(h.text(), /Ready to register/)
})

test('unsupported dependencies and unavailable reads never become eligibility', async () => {
  const h = harness({ api: { previewCustomerHostedBrain: async () => ({ ...preview, eligible: false, blockers: [{ code: 'MANAGED_MCP_UNSUPPORTED', message: 'Managed MCP is unsupported on this profile.' }] }) } })
  await prepare(h)
  assert.match(h.text(), /MANAGED_MCP_UNSUPPORTED/)
  assert.equal(h.button('Register installation').props.disabled, true)
  h.errors.set('sources', new Error('DO_NOT_RENDER_SECRET'))
  h.render()
  assert.match(h.text(), /choices unavailable/)
  assert.doesNotMatch(h.text(), /DO_NOT_RENDER_SECRET/)
})

test('uncertain registration retries retain the same operation key without automatically resubmitting', async () => {
  const h = harness()
  h.api.registerCustomerHostedTarget = async (...args) => { h.calls.push(['register', ...args]); throw new Error('DO_NOT_RENDER_SECRET') }
  await prepare(h)
  await h.click('Register installation')
  h.render()
  assert.equal(h.calls.filter(([kind]) => kind === 'register').length, 1)
  assert.doesNotMatch(h.text(), /DO_NOT_RENDER_SECRET/)
  await h.click('Register installation')
  const registrations = h.calls.filter(([kind]) => kind === 'register')
  assert.equal(registrations[0][2].operationKey, registrations[1][2].operationKey)
})

test('bundle download does not issue credentials, deploy or verify; credential retrieval requires consent', async () => {
  const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
  assert.equal(h.calls.length, 0)
  await h.click('Issue & download credentials')
  assert.equal(h.calls.length, 0)
  await h.click('Download Compose bundle')
  assert.deepEqual(h.calls.map(([kind]) => kind), ['bundle', 'save'])
  assert.match(h.text(), /Downloading is not deployment/)
  assert.match(h.text(), /Waiting for installation/)
  h.check('authorized to retrieve')
  await h.click('Issue & download credentials')
  assert.deepEqual(h.calls.map(([kind]) => kind), ['bundle', 'save', 'credentials', 'save'])
  assert.doesNotMatch(h.text(), /DO_NOT_RENDER_SECRET/)
  assert.equal(h.button('Issue & download credentials').props.disabled, true)
})

test('latest failed verification replaces passing evidence; network uncertainty hides use links', async () => {
  const passed = { ...target, state: 'VERIFIED', verified: true, checks: [{ code: 'EXACT_BINDING', status: 'PASSED', message: 'Exact release matched' }], verifiedAt: '2026-12-01T10:00:00Z' }
  const h = harness({ props: { targetProfileId: 'host-one' }, targets: [passed], target: passed })
  assert.ok(h.button('Open Engage setup'))
  assert.match(h.text(), /PRIVATE_API.md/)
  assert.doesNotMatch(h.text(), /Try installed Brain/)
  await h.click('Test connection')
  assert.match(h.text(), /Verification failed/)
  assert.equal(h.button('Open Engage setup'), undefined)
  const uncertain = harness({ props: { targetProfileId: 'host-one' }, targets: [passed], target: passed,
    api: { verifyCustomerHostedTarget: async () => { throw new Error('DO_NOT_RENDER_SECRET') } } })
  await uncertain.click('Test connection')
  assert.match(uncertain.text(), /Connection check unavailable/)
  assert.equal(uncertain.button('Open Engage setup'), undefined)
  assert.doesNotMatch(uncertain.text(), /DO_NOT_RENDER_SECRET/)
})

test('authority/target changes abort pending credential downloads and never offer stale files', async () => {
  const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
  let complete
  let signal
  h.api.issueCustomerHostedCredentials = async (_brain, _target, currentSignal) => {
    signal = currentSignal
    return new Promise(resolve => { complete = resolve })
  }
  h.check('authorized to retrieve')
  h.button('Issue & download credentials').props.onClick()
  h.session.actorId = 'different-actor'
  h.render({ environment: 'production', targetProfileId: 'different-target' })
  assert.equal(signal.aborted, true)
  complete(new Blob(['DO_NOT_RENDER_SECRET']))
  await h.flush()
  assert.equal(h.calls.filter(([kind]) => kind === 'save').length, 0)
  assert.doesNotMatch(h.text(), /DO_NOT_RENDER_SECRET|Credentials file offered/)
})

test('logout purges the old authority cache and aborts a credential response that arrives late', async () => {
  const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
  const oldKey = h.queryConfigs.get('target').queryKey
  h.client.setQueryData(oldKey, target)
  let complete
  let signal
  let requests = 0
  h.api.issueCustomerHostedCredentials = async (_brain, _target, value) => {
    requests++
    signal = value
    return new Promise(resolve => { complete = resolve })
  }
  h.check('authorized to retrieve')
  const oldButton = h.button('Issue & download credentials')
  oldButton.props.onClick()
  h.session.authenticated = false
  h.render()
  assert.equal(signal.aborted, true)
  assert.equal(h.queries.has(JSON.stringify(oldKey)), false)
  assert.deepEqual(h.removals.at(-1), oldKey.slice(0, 2))
  assert.equal(h.text(), '')
  complete(new Blob(['DO_NOT_RENDER_SECRET']))
  await h.flush()
  assert.equal(h.calls.filter(([kind]) => kind === 'save').length, 0)
  oldButton.props.onClick()
  assert.equal(requests, 1)
})

test('actor, customer, role and resource-permission changes purge only the old feature scope', () => {
  for (const change of ['actor', 'customer', 'role', 'permission']) {
    const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
    const oldKey = h.queryConfigs.get('target').queryKey
    h.client.setQueryData(oldKey, target)
    const other = ['unrelated-feature', 'safe-state']
    h.client.setQueryData(other, { preserved: true })
    if (change === 'actor') h.session.actorId = 'other-actor'
    if (change === 'customer') h.session.customerId = 'other-customer'
    if (change === 'role') h.session.role = 'PLATFORM_OPERATOR'
    h.render(change === 'permission' ? { canOperate: false } : undefined)
    assert.equal(h.queries.has(JSON.stringify(oldKey)), false, change)
    assert.equal(h.queries.has(JSON.stringify(other)), true, change)
    assert.ok(h.cancellations.some(key => key[1] === oldKey[1]), change)
  }
})

test('401/403 query failures evict cached owned data and unmount all installation commands', () => {
  for (const status of [401, 403]) for (const kind of ['targets', 'target']) {
    const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
    const oldKey = h.queryConfigs.get('target').queryKey
    h.client.setQueryData(oldKey, target)
    h.deny(kind, status)
    assert.match(h.text(), /Safe operation error/)
    assert.doesNotMatch(h.text(), /My server|https:\/\/brain.example|DO_NOT_RENDER_SECRET/)
    assert.equal(h.button('Download Compose bundle'), undefined)
    assert.equal(h.queries.has(JSON.stringify(oldKey)), false)
    assert.ok(h.button('Retry access'))
  }
})

test('401/403 commands purge scope without offering a file or retaining registration details', async () => {
  for (const status of [401, 403]) {
    const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
    h.api.issueCustomerHostedCredentials = async () => { throw Object.assign(new Error('DO_NOT_RENDER_SECRET'), { status }) }
    const oldKey = h.queryConfigs.get('target').queryKey
    h.client.setQueryData(oldKey, target)
    h.check('authorized to retrieve')
    await h.click('Issue & download credentials')
    assert.equal(h.queries.has(JSON.stringify(oldKey)), false)
    assert.equal(h.calls.filter(([kind]) => kind === 'save').length, 0)
    assert.doesNotMatch(h.text(), /My server|DO_NOT_RENDER_SECRET/)
    assert.ok(h.button('Retry access'))
  }
})

test('session-query authorization failures hide the feature and purge the previous authenticated scope', () => {
  const h = harness({ props: { targetProfileId: 'host-one' }, targets: [target] })
  const key = h.queryConfigs.get('target').queryKey
  h.client.setQueryData(key, target)
  h.auth.error = { status: 401 }
  h.render()
  assert.equal(h.text(), '')
  assert.equal(h.queries.has(JSON.stringify(key)), false)
})

test('real React Query authorization errors remove the old feature cache without removing unrelated data', async () => {
  for (const status of [401, 403]) {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: Infinity } } })
    try {
      const h = harness({ client, props: { targetProfileId: 'host-one' }, targets: [target] })
      const key = h.queryConfigs.get('target').queryKey
      client.setQueryData(key, target)
      client.setQueryData(['unrelated'], 'preserved')
      await assert.rejects(client.fetchQuery({ queryKey: [...key, 'authorization-check'], queryFn: async () => { throw Object.assign(new Error('DO_NOT_RENDER_SECRET'), { status }) } }))
      h.render()
      assert.equal(client.getQueryCache().findAll({ queryKey: key.slice(0, 2) }).length, 0)
      assert.equal(client.getQueryData(['unrelated']), 'preserved')
      assert.equal(h.button('Download Compose bundle'), undefined)
      assert.doesNotMatch(h.text(), /My server|DO_NOT_RENDER_SECRET/)
    } finally { client.clear() }
  }
})

test('real React Query cancellation prevents an old-owner read from repopulating after logout', async () => {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: Infinity } } })
  try {
    const h = harness({ client, props: { targetProfileId: 'host-one' }, targets: [target] })
    const key = h.queryConfigs.get('target').queryKey
    let complete
    let signal
    const read = client.fetchQuery({ queryKey: key, queryFn: ({ signal: currentSignal }) => {
      signal = currentSignal
      return new Promise(resolve => { complete = resolve })
    } }).catch(() => undefined)
    h.session.authenticated = false
    h.render()
    assert.equal(signal.aborted, true)
    complete(target)
    await read
    assert.equal(client.getQueryCache().findAll({ queryKey: key.slice(0, 2) }).length, 0)
    assert.equal(h.text(), '')
  } finally { client.clear() }
})

test('version/image reads pass the query cancellation signal into the existing shared helpers', async () => {
  const h = harness()
  const signal = new AbortController().signal
  await h.queryConfigs.get('versions').queryFn({ signal })
  await h.queryConfigs.get('sources').queryFn({ signal })
  assert.equal(h.calls.find(([kind]) => kind === 'versions')[2], signal)
  assert.equal(h.calls.find(([kind]) => kind === 'sources')[3], signal)
})

test('read-only access and foreign customer/Brain/target evidence cannot authorize commands', async () => {
  const h = harness({ props: { canOperate: false, targetProfileId: 'host-one' }, targets: [target] })
  assert.match(h.text(), /Brain administrator access is required/)
  assert.equal(h.button('Test connection'), undefined)
  assert.equal(h.button('Download Compose bundle'), undefined)
  assert.equal(h.queryConfigs.size, 0)
  assert.equal(h.calls.length, 0)
  assert.equal(harness({ session: { customerId: 'other' } }).text(), '')
  const foreign = harness({ props: { targetProfileId: 'host-one' }, targets: [target], target: { ...target, deploymentId: 'other', name: 'FOREIGN_INSTALLATION' } })
  assert.match(foreign.text(), /Installation state unavailable/)
  assert.doesNotMatch(foreign.text(), /FOREIGN_INSTALLATION/)
})

test('context links retain target/customer/return context and only verified installs override target/release', () => {
  const h = harness()
  const search = '?targetProfileId=old&customerId=customer&fromKit=kit&returnTo=%2Fkits%2Fkit&panel=customer-hosted'
  const editor = new URL(h.result.customerHostedContextHref('brain', 'models', search), 'https://console.example')
  assert.equal(editor.searchParams.get('targetProfileId'), 'old')
  assert.equal(editor.searchParams.get('customerId'), 'customer')
  assert.equal(editor.searchParams.get('returnTo'), '/kits/kit')
  assert.equal(editor.searchParams.has('panel'), false)
  const installed = new URL(h.result.customerHostedContextHref('brain', 'channels', search, target), 'https://console.example')
  assert.equal(installed.pathname, '/smart-brains/brain/channels')
  assert.equal(installed.searchParams.get('targetProfileId'), target.targetId)
  assert.equal(installed.searchParams.get('releaseId'), target.releaseId)
  assert.equal(installed.searchParams.get('fromKit'), 'kit')
})

test('endpoint/origin validation rejects embedded secrets, query tokens and wildcard origins', () => {
  const { customerHostedAddressError: error, customerHostedStateLabel: label, customerHostedConnectionVerified: verified } = harness().result
  assert.ok(error('https://brain.example/api'))
  assert.equal(error('https://app.example', true), null)
  for (const value of ['http://brain.example', 'https://user:secret@brain.example', 'https://brain.example?token=secret', 'https://brain.example#secret', 'not-a-url']) assert.ok(error(value))
  for (const value of ['https://*.example', 'https://app.example/path', 'https://app.example?token=secret']) assert.ok(error(value, true))
  assert.equal(label(target), 'Waiting for installation')
  assert.equal(verified({ ...target, verified: true }), false)
  assert.equal(verified({ ...target, state: 'VERIFIED', verified: true, checks: [{ status: 'BLOCKED' }] }), false)
})

test('runtime URLs match the public HTTPS origin and port contract without restricting browser-origin ports', () => {
  const { customerHostedAddressError: error } = harness().result
  for (const value of ['https://brain.example', 'https://brain.example/', 'https://brain.example:443', 'https://brain.example:443/', 'https://customer-brain.public-tunnel.example']) assert.equal(error(value), null, value)
  for (const value of ['https://brain.example/api', 'https://brain.example/api/..', 'https://brain.example/.', 'https://brain.example//',
    'https://brain.example:8443', 'https://brain.example:80', 'https://localhost', 'https://dev.localhost', 'https://runtime.local',
    'https://runtime.internal', 'https://8.8.8.8', 'https://127.0.0.1', 'https://169.254.169.254', 'https://[::1]',
    'https://[2001:db8::1]', 'https://runtime', 'https://brain.example.', 'https://@brain.example', 'https://brain.example?', 'https://brain.example#',
    'https://brain.example\\private', 'https://brain.example\\', 'https://%62rain.example', 'https://brain.example\n']) {
    assert.match(error(value), /public HTTPS hostname on port 443/, value)
  }
  for (const value of ['https://app.example:8443', 'https://app.example:443/', 'https://localhost:5173', 'https://127.0.0.1:5173']) assert.equal(error(value, true), null, value)
  assert.ok(error('http://localhost:5173', true))
})

test('runtime URL errors are visible and prevent registration before a server rejection', async () => {
  const h = harness()
  await prepare(h)
  for (const value of ['https://brain.example/api', 'https://brain.example:8443', 'https://127.0.0.1', 'https://localhost']) {
    h.change('HTTPS runtime address', value)
    assert.equal(h.field('HTTPS runtime address').props.error, true)
    assert.match(h.field('HTTPS runtime address').props.helperText, /public HTTPS hostname on port 443/)
    assert.equal(h.button('Register installation').props.disabled, true)
    await h.click('Register installation')
  }
  assert.equal(h.calls.filter(([kind]) => kind === 'register').length, 0)
  h.change('HTTPS runtime address', 'https://brain.example:443/')
  h.change('Allowed website origins', 'https://app.example:8443')
  assert.equal(h.field('HTTPS runtime address').props.error, false)
  assert.match(h.field('HTTPS runtime address').props.helperText, /optional trailing/)
  assert.equal(h.field('Allowed website origins').props.error, false)
  assert.equal(h.button('Register installation').props.disabled, false)
})

test('canonical Updates integration adds one focused child view without replacing Revisions/editor', async () => {
  const updates = await readFile(new URL('../src/brain/BrainUpdatesPage.tsx', import.meta.url), 'utf8')
  assert.match(updates, /view === 'customer-hosted' \? <CustomerHostedBrainExport/)
  assert.match(updates, /<RevisionsPage scope=\{\{ brainId, targetProfileId \}\}/)
  assert.match(updates, /new URLSearchParams\(location.search\)/)
  assert.doesNotMatch(source, /localStorage|sessionStorage|console\.|publishDeploymentDraft|applyDeploymentVersion|updatePlatformConsumerBinding/)
})
