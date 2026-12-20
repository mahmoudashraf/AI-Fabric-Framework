import assert from 'node:assert/strict'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { createServer, transformWithEsbuild } from 'vite'

const root = fileURLToPath(new URL('..', import.meta.url))
const cacheDir = await mkdtemp(join(tmpdir(), 'brain-capabilities-vite-'))
const screenshots = await mkdtemp(join(tmpdir(), 'brain-capabilities-screenshots-'))
const server = await createServer({ root, cacheDir, configFile: false, envFile: false, server: { host: '127.0.0.1', port: 0, hmr: false },
  plugins: [{ name: 'brain-capabilities-fixture', enforce: 'pre',
    resolveId(id) {
      if (id === '/__capabilities-entry.jsx') return '\0capabilities-entry.jsx'
      if (id.endsWith('/auth/PlatformAuthProvider')) return '\0capabilities-auth.js'
    },
    transform(code, id) { if (id === '\0capabilities-entry.jsx') return transformWithEsbuild(code, 'capabilities-entry.jsx', { loader: 'jsx', jsx: 'automatic' }) },
    load(id) {
      if (id === '\0capabilities-auth.js') return `export const usePlatformAuth = () => ({session:{actorId:'fixture',customerId:'fixture-customer',role:'CUSTOMER_ADMIN'}})`
      if (id !== '\0capabilities-entry.jsx') return
      return `import React, { useCallback, useState } from 'react'; import { createRoot } from 'react-dom/client';
        import { BrowserRouter, Routes, Route, useLocation, useParams } from 'react-router-dom';
        import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
        import { ThemeProvider, CssBaseline, Box, Button } from '@mui/material';
        import { createConsoleTheme } from '/src/theme/consoleTheme.ts';
        import { setPlatformAccessTokenProvider } from '/src/api/platformApi.ts';
        import { BrainWorkspaceContext, BrainEditorContext } from '/src/brain/BrainWorkspaceContext.tsx';
        import { BrainCapabilitiesPage } from '/src/brain/BrainCapabilitiesPage.tsx';
        setPlatformAccessTokenProvider(async () => 'local-fixture');
        const constrained = new URLSearchParams(window.location.search).has('fixtureAside');
        const client = new QueryClient({ defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } } }); window.__client = client;
        function App() {
          const [editor, setEditor] = useState(null); const register = useCallback(value => setEditor(value), []);
          const location = useLocation(); const { brainId } = useParams();
          const targetProfileId = new URLSearchParams(location.search).get('targetProfileId') ?? '';
          const href = section => '/smart-brains/' + brainId + (section ? '/' + section : '') + '?targetProfileId=' + encodeURIComponent(targetProfileId);
          return <BrainWorkspaceContext.Provider value={{ brainId, targetProfileId, href, target: null, release: null, targetProfile: null }}><BrainEditorContext.Provider value={register}>
            <Box sx={{ height: { lg: '100dvh' }, minHeight: '100dvh', display: 'flex', flexDirection: 'column' }}>
              <Box sx={{ display: 'flex', flex: 1, minHeight: 0 }}>
              {constrained && <Box component='nav' aria-label='Workspace navigation fixture' sx={{ width: 210, flexShrink: 0, borderRight: 1, borderColor: 'divider', display: { xs: 'none', lg: 'block' }, p: 2 }}>AI capabilities</Box>}
              <Box sx={{ display: 'flex', flexDirection: 'column', flex: 1, minWidth: 0, minHeight: 0 }}>
              {constrained && <Box sx={{ minHeight: 64, borderBottom: 1, borderColor: 'divider', p: 2 }}>Staging / Shared Brain draft</Box>}
              <Box component='main' sx={{ flex: 1, minHeight: 0, p: 3, overflow: { lg: 'hidden' } }}><BrainCapabilitiesPage /></Box>
              <Box component='footer' sx={{ minHeight: 64, borderTop: 1, borderColor: 'divider', p: 2, display: 'flex', gap: 2, alignItems: 'center', flexWrap: 'wrap' }}>
                <span data-testid='editor-state'>{editor?.dirty ? 'Unsaved changes' : editor?.message ?? 'Shared draft'}</span>
                {editor?.error && <span role='alert'>{editor.error}</span>}
                {editor?.discard && <Button onClick={editor.discard}>Discard</Button>}
                {editor?.save && <Button variant='contained' disabled={editor.busy || editor.canSave === false} onClick={() => void editor.save()}>{editor.primaryLabel ?? 'Save draft'}</Button>}
              </Box>
              </Box>
              {constrained && <Box component='aside' aria-label='420px assistant fixture' sx={{ width: 420, flexShrink: 0, borderLeft: 1, borderColor: 'divider', display: { xs: 'none', lg: 'block' }, p: 3 }}>Build with AI</Box>}
              </Box>
            </Box>
          </BrainEditorContext.Provider></BrainWorkspaceContext.Provider>;
        }
        createRoot(document.getElementById('root')).render(<QueryClientProvider client={client}><ThemeProvider theme={createConsoleTheme(new URLSearchParams(location.search).get('theme') === 'dark' ? 'dark' : 'light')}><CssBaseline /><BrowserRouter><Routes><Route path='/smart-brains/:brainId/*' element={<App />} /></Routes></BrowserRouter></ThemeProvider></QueryClientProvider>);`
    },
    configureServer(vite) { vite.middlewares.use(async (req, res, next) => {
      if (!new URL(req.url, 'http://fixture').pathname.startsWith('/smart-brains/')) return next()
      res.setHeader('Content-Type', 'text/html')
      res.end(await vite.transformIndexHtml('/__capabilities', `<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body><div id="root"></div><script>window.__PLATFORM_RUNTIME_CONFIG__ = { apiBaseUrl: location.origin };</script><script type="module" src="/__capabilities-entry.jsx"></script></body></html>`))
    }) },
  }],
})

const contributions = { actionIds: ['open_ticket', 'read_ticket'], knowledgeSourceIds: [], conversationChannel: null }
const pricing = { pricingModel: 'FREE', requiresEntitlement: false }
const plugin = (id = 'support') => ({ id, displayName: id === 'support' ? 'Customer service' : 'Shipping API', shortDescription: 'Connect your service team', publisherDisplayName: 'Example publisher', pluginType: 'ACTION', latestVersion: '1.0.0', pricing, contributions })
const installed = (extra = {}) => ({ id: 'install-a', deploymentId: 'brain-a', pluginId: 'support', pluginDisplayName: 'Customer service', pluginType: 'ACTION', pluginVersion: '1.0.0', status: 'ENABLED', config: { endpoint: 'https://service.example.test', opaque: { preserved: [1, 2] } }, secretRefs: { token: 'service-key', opaqueRef: 'preserve' }, contributions, readinessStatus: 'READY', liveState: 'DRAFT_ONLY', warnings: [], entitlement: { status: 'ACTIVE', requiresEntitlement: false }, updatedAt: '2026-11-07T00:00:00Z', ...extra })
const draft = () => ({ id: 'draft-a', deploymentId: 'brain-a', revisionNumber: 3, status: 'DRAFT',
  actionsConfig: { unknownRoot: { retained: true }, actions: [
    { name: 'open_ticket', displayName: 'Open a support request', description: 'Send a customer request to your service team', category: 'support', accessMode: 'WRITE_ONLY', requiresConfirmation: true, anonymousAllowed: false, params: [{ name: 'email', type: 'STRING', required: true }, { name: 'message', type: 'STRING', required: false }], future: { retained: [1, 2] }, route: { path: '/tickets', request: { body: { email: '{{email}}' } } } },
    { name: 'read_ticket', displayName: 'Track a request', description: 'Read the current request status', category: 'support', accessMode: 'READ', requiresConfirmation: false, anonymousAllowed: true },
    { name: 'lookup_order', description: 'Read an order', accessMode: 'READ' },
  ], webhookTargets: [{ id: 'receipt', urlSecretRef: 'receipt-url', signingSecretRef: 'receipt-signing', future: 'retained' }] },
  routingConfig: { connector: { upstream: { 'base-url': 'https://service.example.test' } }, actions: { open_ticket: { method: 'POST', path: '/tickets', future: { retained: true } }, future_action: { url: 'https://future.example.test', unknown: { keep: true } } }, futureRoot: ['retained'] }, providerConfig: {} })

await server.listen()
const baseUrl = `http://127.0.0.1:${server.httpServer.address().port}`
const browser = await chromium.launch({ headless: true })
let passed = 0
async function run(name, callback, options = {}) {
  const page = await browser.newPage({ viewport: options.viewport ?? { width: 1440, height: 900 } })
  page.setDefaultTimeout(15000)
  const requests = [], errors = [], unexpected = []
  let state = draft(), installs = options.installs ?? (options.empty ? [] : [installed()]), failSave = false
  const failRead = options.failRead
  let readsRemaining = options.failRead ? 1 : 0
  if (options.empty) state.actionsConfig.actions = []
  if (options.missingDefinition) state.actionsConfig.actions.shift()
  if (options.many) state.actionsConfig.actions.push(...Array.from({ length: 10 }, (_, i) => ({ name: `extra_${i}`, displayName: `Extra outcome ${i}`, accessMode: 'READ', anonymousAllowed: false, requiresConfirmation: false })))
  if (options.longLabels) state.actionsConfig.actions[0].displayName = 'AnExtremelyLongCapabilityNameWithoutSpacesThatMustRemainReadable'
  page.on('pageerror', error => errors.push(error.message))
  await page.route('**/*', route => new URL(route.request().url()).origin === baseUrl ? route.continue() : (unexpected.push(route.request().url()), route.abort()))
  await page.route(`${baseUrl}/api/**`, async route => {
    const request = route.request(), path = new URL(request.url()).pathname, method = request.method()
    const body = request.postDataJSON()
    requests.push({ path, method, body })
    const send = (value, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) })
    if (path.endsWith('/' + failRead) && readsRemaining-- > 0) return send({ message: 'Capability data unavailable.' }, 503)
    if (options.delay && path.endsWith('/draft')) await new Promise(resolve => setTimeout(resolve, options.delay))
    if (path === '/api/marketplace/plugins') return send([plugin(), plugin('shipping'), { ...plugin('model'), pluginType: 'INFERENCE_PROFILE', displayName: 'Model profile' }, ...(options.catalogue ? [
      { ...plugin('documents'), pluginType: 'DATA', displayName: 'Approved documents', catalogueFamily: 'DOCUMENT_STORAGE', catalogueAudience: 'CUSTOMER' },
      { ...plugin('docs-specialized'), pluginType: 'DATA', displayName: 'Operations documents', catalogueFamily: 'DOCUMENT_STORAGE', catalogueAudience: 'CUSTOMER' },
      { ...plugin('demo-source'), pluginType: 'DATA', displayName: 'Packaged example', catalogueAudience: 'DEMO' },
      { ...plugin('private'), pluginType: 'DATA', displayName: 'My service records', visibility: 'CUSTOMER_PRIVATE' },
    ] : [])])
    if (path.startsWith('/api/marketplace/plugins/')) {
      const id = path.split('/').pop()
      return send({ plugin: plugin(id), versions: [{ id: `version-${id}`, version: '1.0.0', pricing,
        manifest: options.manifest ?? {},
        installForm: options.installFields ?? [{ id: 'endpoint', label: 'Service endpoint', type: 'url', required: true, description: 'Base address from your API provider, without the record route.' }, { id: 'token', label: 'API key reference', type: 'secretRef', required: false }, ...(options.guidance ? [{ id: 'includeArchived', label: 'Include archived records', type: 'boolean', required: false, description: 'Read archived records only when the source allows it.' }] : [])], contributions }] })
    }
    if (path === '/api/deployments/brain-a/workspace') return send({ deployment: { name: 'Service AI', runtimeBaseUrl: options.runtime ? 'https://runtime.example.test' : null }, access: { canEdit: !options.readonly, canAdmin: !options.readonly, canOperate: !options.readonly }, template: { name: 'Support' } })
    if (path === '/api/deployments/brain-a/document-storage-bindings') return send(options.storageBindings ?? [])
    if (path === '/api/deployments/brain-a/draft') return send(state)
    if (path === '/api/deployments/brain-a/setup-checks') return send({ deploymentId: 'brain-a', draftId: state.id,
      revisionNumber: state.revisionNumber, checkedAt: null, services: [], verifiedCount: 0, failedCount: 0, notTestedCount: 0 })
    if (path === '/api/deployments/brain-a/webhooks/overview') return send({ counts: { FAILED: 1 }, retryEligibleCount: 1, recentDeliveries: [{ id: 'delivery-a', eventType: 'request.created', actionName: 'open_ticket', targetRef: 'receipt', status: 'FAILED', attemptCount: 1, maxAttempts: 3, retryEligible: true }] })
    if (path === '/api/deployments/brain-a/webhooks/deliveries/delivery-a/retry') return send({ summaryMessage: 'Retry requested.' })
    if (path === '/api/deployment-drafts/draft-a' && method === 'PUT') {
      if (failSave) { failSave = false; return send({ message: 'Draft revision changed on the server.' }, 409) }
      state = { ...state, ...body, revisionNumber: state.revisionNumber + 1 }; return send(state)
    }
    if (path === '/api/deployments/brain-a/marketplace-installs') {
      if (method === 'GET') return send(installs)
      if (failSave) { failSave = false; return send({ message: 'Connection update failed.' }, 409) }
      const row = installed({ id: 'install-shipping', pluginId: body.pluginId, config: body.config, secretRefs: body.secretRefs, updatedAt: '2026-11-07T01:00:00Z' })
      installs.push(row); return send(row)
    }
    if (path === '/api/deployments/brain-a/marketplace-installs/install-a' && method === 'PUT') {
      if (failSave) { failSave = false; return send({ message: 'Connection update failed.' }, 409) }
      installs[0] = { ...installs[0], ...body, updatedAt: '2026-11-07T01:00:00Z' }; return send(installs[0])
    }
    if (path === '/api/deployments/brain-a/marketplace-installs/install-a/resolve') return send({ installId: 'install-a', status: 'RESOLVED' })
    if (path === '/api/deployments/brain-a/marketplace-installs/install-a' && method === 'DELETE') { installs = []; return send(null) }
    unexpected.push(`${method} ${path}`); return send({ message: 'Unexpected fixture request' }, 404)
  })
  const path = options.path ?? 'capabilities'
  try {
    await page.goto(`${baseUrl}/smart-brains/brain-a/${path}${path.includes('?') ? '&' : '?'}targetProfileId=target-exact${options.dark ? '&theme=dark' : ''}${options.aside ? '&fixtureAside=true' : ''}`)
    await callback({ page, requests, failNextSave: () => { failSave = true }, conflict: () => { state.revisionNumber += 1 },
      connectionConflict: () => { installs[0] = { ...installs[0], config: { ...installs[0].config, endpoint: 'https://current.example.test' }, updatedAt: '2026-11-07T02:00:00Z' } }, state: () => state })
    assert.deepEqual(errors, [], 'No browser errors')
    assert.deepEqual(unexpected, [], 'No unrelated/global API or external requests')
    passed++; console.log(`PASS ${name}`)
  } catch (error) {
    await page.screenshot({ path: join(screenshots, 'failure.png'), fullPage: true })
    console.error({ name, errors, unexpected, requests, screenshots,
      overflow: await page.evaluate(() => [...document.querySelectorAll('body *')].map(el => ({ tag: el.tagName, className: el.className?.baseVal ?? el.className, right: el.getBoundingClientRect().right, width: el.getBoundingClientRect().width })).filter(el => el.right > innerWidth + 1)),
      text: await page.locator('body').innerText() })
    throw error
  } finally { await page.close() }
}
const technicalView = async (page, name) => {
  await page.getByRole('combobox', { name: 'Technical view' }).click()
  await page.getByRole('option', { name, exact: true }).click()
}
const actionJson = async page => {
  const editor = page.getByRole('textbox', { name: 'Actions JSON configuration' })
  if (!await editor.isVisible()) await page.getByRole('button', { name: 'Advanced catalogue JSON', exact: true }).click()
  await editor.waitFor()
  return editor
}
const noOverflow = page => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)
const connectionEditor = async page => {
  await page.getByRole('table', { name: 'Your capabilities' }).waitFor()
  await page.getByRole('link', { name: 'Open a support request', exact: true }).click()
  await page.getByRole('link', { name: 'View connection', exact: true }).click()
}
const reviewConnection = async page => page.getByRole('navigation', { name: 'Connection setup steps' }).getByRole('button', { name: '3 Review' }).click()
const setupPath = 'capabilities/add?pluginId=shipping&view=setup'
const choose = async (page, name, value) => {
  await page.getByRole('combobox', { name, exact: true }).click()
  await page.getByRole('option', { name: value, exact: true }).click()
  await page.getByRole('listbox').waitFor({ state: 'hidden' })
}
const describedBy = locator => locator.evaluate(element => (element.getAttribute('aria-describedby') ?? '').split(/\s+/).map(id => document.getElementById(id)?.textContent ?? '').join(' '))
const installFields = [
  { id: 'endpoint', label: 'Service endpoint', type: 'url', required: true, description: 'Base address from your API provider, without the record route.' },
  { id: 'token', label: 'API key reference', type: 'secretRef', required: false },
  { id: 'documentStorage', label: 'Document storage', type: 'text', required: true },
  { id: 'archiveStorage', label: 'Archive storage', type: 'text', required: false },
  { id: 'includeArchived', label: 'Include archived records', type: 'boolean', required: true, description: 'Read archived records only when the source allows it.' },
  { id: 'includeDrafts', label: 'Include draft records', type: 'boolean', required: false },
  { id: 'limit', label: 'Record limit', type: 'number', required: false },
]
const storageManifest = { contributions: { datasets: ['documentStorage', 'archiveStorage'].map(bindingRefField => ({ sourceConnector: { connectorType: 'S3_COMPATIBLE_OBJECT_STORAGE', bindingRefField } })) } }

try {
  const channel = { pluginType: 'INTEGRATION', contributions: { actionIds: [] } }
  const inbox = installed({ ...channel, id: 'old', pluginId: 'mkp-integration-basic-loomai-inbox', pluginDisplayName: 'Basic Inbox', status: 'DISABLED' })
  const desk = installed({ ...channel, id: 'desk', pluginId: 'mkp-integration-loomai-desk', pluginDisplayName: 'LoomAI Desk' })
  const bookmark = 'capabilities/install%3Aold?view=connection&pluginVersion=1.3.0'
  await run('old Inbox bookmark opens only the active Desk and drops the obsolete version', async ({ page, requests }) => {
    await page.getByText('Connect LoomAI Desk', { exact: true }).waitFor()
    const location = new URL(page.url())
    assert.equal(decodeURIComponent(location.pathname), '/smart-brains/brain-a/capabilities/install:desk')
    assert.deepEqual(Object.fromEntries(location.searchParams), { targetProfileId: 'target-exact', view: 'connection' })
    assert.ok(requests.every(r => r.method === 'GET' && !r.path.includes(inbox.pluginId)))
  }, { path: bookmark, installs: [inbox, desk] })
  await run('retired bookmark never enables a disabled Desk or redirects to another Brain', async ({ page, requests }) => {
    await page.getByText('Inbox has been retired', { exact: true }).waitFor()
    await page.getByRole('link', { name: 'Back to capabilities' }).click()
    const table = page.getByRole('table', { name: 'Your capabilities' })
    await table.getByText('LoomAI Desk', { exact: true }).first().waitFor()
    assert.equal(await table.getByText('Basic Inbox').count(), 0)
    assert.ok(requests.every(r => r.method === 'GET' && !r.path.includes(inbox.pluginId)))
  }, { path: bookmark, installs: [inbox, { ...desk, status: 'DISABLED' }, { ...desk, id: 'other', deploymentId: 'brain-b', pluginDisplayName: 'Other desk' }] })

  await run('installer shows provider examples and declared boolean help without supplying connection values', async ({ page, requests }) => {
    const endpoint = page.getByRole('textbox', { name: /^Service endpoint/ })
    await endpoint.waitFor()
    assert.equal(await endpoint.inputValue(), '')
    assert.equal(await endpoint.getAttribute('placeholder'), 'https://api.example.com')
    assert.match(await describedBy(endpoint), /Required\. Base address from your API provider, without the record route\./)
    await page.getByRole('navigation', { name: 'Connection setup steps' }).getByRole('button', { name: '2 Information & access' }).click()
    const archived = page.getByRole('combobox', { name: 'Include archived records', exact: true })
    assert.match(await describedBy(archived), /Optional\..*Read archived records only when the source allows it\./)
    assert.equal(await archived.textContent(), '\u200b')
    assert.equal(requests.filter(request => request.method !== 'GET').length, 0)
  }, { path: setupPath, empty: true, guidance: true })
  await run('installer marks required and optional fields and reveals inline errors only after advancement', async ({ page, requests }) => {
    const endpoint = page.getByRole('textbox', { name: 'Service endpoint', exact: true })
    const token = page.getByRole('textbox', { name: 'API key reference', exact: true })
    await endpoint.waitFor()
    assert.equal(await endpoint.getAttribute('required'), '')
    assert.equal(await token.getAttribute('required'), null)
    assert.match(await describedBy(token), /^Optional\. Platform secret reference, never a raw credential\./)
    assert.equal(await endpoint.getAttribute('aria-invalid'), 'false')
    assert.equal(await page.getByRole('alert').count(), 0)
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    assert.equal(await page.getByRole('heading', { name: 'Connection', exact: true }).isVisible(), true)
    assert.equal(await endpoint.getAttribute('aria-invalid'), 'true')
    assert.match(await describedBy(endpoint), /Service endpoint is required\./)
    assert.equal(requests.filter(request => request.method !== 'GET').length, 0)
    await endpoint.fill('https://records.example.test')
    assert.equal(await endpoint.getAttribute('aria-invalid'), 'false')
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    await page.getByRole('heading', { name: 'Information & access', exact: true }).waitFor()
    await page.getByRole('button', { name: 'Previous step', exact: true }).click()
    assert.equal(await endpoint.inputValue(), 'https://records.example.test')
    assert.equal(await page.getByRole('contentinfo').count(), 1)
  }, { path: setupPath, empty: true })
  await run('review links missing storage and boolean inputs back to their editable fields', async ({ page, requests }) => {
    const storage = page.getByRole('combobox', { name: 'Document storage', exact: true })
    const archive = page.getByRole('combobox', { name: 'Archive storage', exact: true })
    await storage.waitFor()
    assert.equal(await storage.getAttribute('aria-required'), 'true')
    assert.notEqual(await archive.getAttribute('aria-required'), 'true')
    assert.match(await describedBy(storage), /^Required\..*S3-compatible/)
    assert.match(await describedBy(archive), /^Optional\..*S3-compatible/)
    await page.getByRole('button', { name: 'Review next step', exact: true }).click()
    assert.equal(await storage.getAttribute('aria-invalid'), 'true')
    assert.match(await describedBy(storage), /Choose a storage connection\./)
    await page.getByRole('textbox', { name: 'Service endpoint', exact: true }).fill('https://records.example.test')
    await reviewConnection(page)
    assert.equal(await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).isDisabled(), true)
    await page.getByRole('button', { name: /Document storage: Choose a storage connection/ }).click()
    assert.equal(await storage.evaluate(element => element === document.activeElement), true)
    await choose(page, 'Document storage', "Use this environment's document storage binding")
    await reviewConnection(page)
    await page.getByRole('button', { name: /Include archived records: Choose Yes or No/ }).click()
    const archived = page.getByRole('combobox', { name: 'Include archived records', exact: true })
    assert.equal(await archived.getAttribute('aria-required'), 'true')
    assert.equal(await archived.getAttribute('aria-invalid'), 'true')
    assert.match(await describedBy(archived), /Either value completes this required input/)
    assert.match(await describedBy(page.getByRole('combobox', { name: 'Include draft records', exact: true })), /^Optional\./)
    await page.getByRole('navigation', { name: 'Connection setup steps' }).getByRole('button', { name: '1 Connection' }).click()
    assert.equal(await page.getByRole('textbox', { name: 'Service endpoint', exact: true }).inputValue(), 'https://records.example.test')
    assert.equal(requests.filter(request => request.method !== 'GET').length, 0)
  }, { path: setupPath, empty: true, installFields, manifest: storageManifest })
  for (const value of ['No', 'Yes']) await run(`required boolean explicitly accepts ${value} without forcing consent or supplying optional inputs`, async ({ page, requests }) => {
    await page.getByRole('textbox', { name: 'Service endpoint', exact: true }).fill('https://records.example.test')
    await choose(page, 'Document storage', "Use this environment's document storage binding")
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    const archived = page.getByRole('combobox', { name: 'Include archived records', exact: true })
    await archived.waitFor()
    assert.equal(await archived.textContent(), '\u200b')
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    assert.equal(await archived.getAttribute('aria-invalid'), 'true')
    await choose(page, 'Include archived records', value)
    assert.notEqual(await archived.getAttribute('aria-invalid'), 'true')
    assert.equal(await archived.evaluate(element => element.parentElement.querySelector('input').validity.valueMissing), false)
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    await page.getByRole('heading', { name: 'Review', exact: true }).waitFor()
    await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).click()
    await page.getByText('Draft updated; live configuration unchanged.', { exact: true }).first().waitFor()
    const mutations = requests.filter(request => request.method !== 'GET' && !request.path.endsWith('/setup-checks'))
    assert.equal(mutations.length, 1)
    assert.equal(mutations[0].method, 'POST')
    assert.deepEqual(mutations[0].body.config, { endpoint: 'https://records.example.test', documentStorage: 'slot:document-storage', includeArchived: value === 'Yes' })
    assert.deepEqual(mutations[0].body.secretRefs, {})
    assert.deepEqual(requests.filter(request => request.path.endsWith('/setup-checks') && request.method === 'POST').map(request => request.body), [{ mode: 'CHANGED' }])
  }, { path: setupPath, empty: true, installFields, manifest: storageManifest })
  await run('incomplete numeric input remains editable across review and is never silently replaced', async ({ page, requests }) => {
    await page.getByRole('textbox', { name: 'Service endpoint', exact: true }).fill('https://records.example.test')
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    const limit = page.getByRole('textbox', { name: 'Record limit', exact: true })
    await limit.fill('2e')
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    assert.equal(await limit.inputValue(), '2e')
    assert.equal(await limit.getAttribute('aria-invalid'), 'true')
    assert.match(await describedBy(limit), /Enter a valid number for Record limit\./)
    await reviewConnection(page)
    assert.equal(await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).isDisabled(), true)
    await page.getByRole('button', { name: /Record limit: Enter a valid number/ }).click()
    assert.equal(await limit.inputValue(), '2e')
    await limit.fill('20')
    await choose(page, 'Include draft records', 'No')
    await reviewConnection(page)
    await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).click()
    await page.getByText('Draft updated; live configuration unchanged.', { exact: true }).first().waitFor()
    const saved = requests.find(request => request.method === 'POST').body
    assert.deepEqual(saved.config, { endpoint: 'https://records.example.test', limit: 20, includeDrafts: false })
  }, { path: setupPath, empty: true, installFields: installFields.filter(field => ['endpoint', 'includeDrafts', 'limit'].includes(field.id)) })
  await run('invalid installation source remains an editable buffer and saving still uses the existing validated command', async ({ page, requests }) => {
    await page.getByRole('textbox', { name: 'Service endpoint', exact: true }).fill('https://records.example.test')
    await page.getByRole('button', { name: 'Technical connection settings', exact: true }).click()
    const source = page.getByRole('textbox', { name: 'Plugin configuration JSON', exact: true })
    await source.fill('{"endpoint":')
    await page.getByRole('button', { name: 'Continue', exact: true }).click()
    await page.getByRole('heading', { name: 'Connection', exact: true }).waitFor()
    assert.equal(await source.inputValue(), '{"endpoint":')
    await reviewConnection(page)
    assert.equal(await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).isDisabled(), true)
    assert.equal(requests.filter(request => request.method !== 'GET').length, 0)
    await page.getByRole('navigation', { name: 'Connection setup steps' }).getByRole('button', { name: '1 Connection' }).click()
    assert.equal(await source.inputValue(), '{"endpoint":')
    await source.fill('{"endpoint":"https://records.example.test","future":{"retained":[1,2]}}')
    await page.getByRole('button', { name: 'Use source in form', exact: true }).click()
    assert.equal(await page.getByRole('textbox', { name: 'Service endpoint', exact: true }).inputValue(), 'https://records.example.test')
    await reviewConnection(page)
    await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).click()
    await page.getByText('Draft updated; live configuration unchanged.', { exact: true }).first().waitFor()
    const mutations = requests.filter(request => request.method !== 'GET' && !request.path.endsWith('/setup-checks'))
    assert.equal(mutations.length, 1)
    assert.deepEqual(mutations[0].body.config.future, { retained: [1, 2] })
  }, { path: setupPath, empty: true })
  for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
    for (const dark of [false, true]) await run(`installation hints and review errors fit ${viewport.width} ${dark ? 'dark' : 'light'}`, async ({ page }) => {
      await page.getByRole('combobox', { name: 'Document storage', exact: true }).waitFor()
      assert.equal(await noOverflow(page), true)
      await page.getByRole('button', { name: 'Continue', exact: true }).click()
      await reviewConnection(page)
      assert.equal(await noOverflow(page), true)
      assert.equal(await page.getByRole('contentinfo').count(), 1)
      if (viewport.width >= 1200) assert.equal(await page.evaluate(() => document.documentElement.scrollHeight <= innerHeight), true)
      await page.screenshot({ path: join(screenshots, `installer-${viewport.width}-${dark ? 'dark' : 'light'}.png`), fullPage: true })
    }, { path: setupPath, empty: true, installFields, manifest: storageManifest, viewport, dark })
  }
  await run('picker is deliberate, groups source families, hides demos and links to scoped authoring', async ({ page, requests }) => {
    await page.getByRole('tab', { name: 'Recommended', exact: true }).waitFor()
    assert.equal(await page.getByRole('region', { name: 'Capability details' }).count(), 0)
    await page.getByRole('button', { name: /Documents from storage/ }).click()
    await page.getByRole('link', { name: /Approved documents/ }).waitFor()
    await page.getByRole('link', { name: /Operations documents/ }).waitFor()
    assert.equal(await page.getByRole('link', { name: /Packaged example/ }).count(), 0)
    await page.getByRole('checkbox', { name: 'Show demo sources' }).check()
    await page.getByRole('link', { name: /Packaged example/ }).waitFor()
    await page.getByRole('tab', { name: 'My plugins', exact: true }).click()
    assert.equal(await page.getByRole('list', { name: 'Available capabilities' }).getByRole('link').count(), 1)
    await page.getByRole('link', { name: /My service records/ }).waitFor()
    const creator = await page.getByRole('link', { name: 'Create a data plugin' }).getAttribute('href')
    assert.match(creator, /^\/library\/plugins\/new\/data\?/)
    assert.match(new URL(creator, baseUrl).searchParams.get('returnTo'), /targetProfileId=target-exact/)
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  }, { catalogue: true, path: 'capabilities/add?type=DATA' })
  await run('outcome table defaults to no selection, opens explicit details and preserves deep links and search', async ({ page, requests }) => {
    await page.getByRole('table', { name: 'Your capabilities' }).waitFor()
    assert.equal(await page.getByRole('region', { name: 'Capability details' }).count(), 0)
    assert.equal(await page.getByRole('textbox', { name: 'Actions JSON configuration', includeHidden: true }).count(), 0)
    assert.equal(await page.getByTestId('editor-state').textContent(), 'Shared draft')
    assert.equal(await page.getByRole('button', { name: 'Save draft', exact: true }).count(), 0)
    await page.getByRole('link', { name: 'Open a support request', exact: true }).click()
    await page.getByRole('heading', { name: 'Open a support request' }).waitFor()
    await page.getByText('Required before execution.', { exact: true }).waitFor()
    await page.getByText('email (required)', { exact: true }).waitFor()
    await page.getByRole('link', { name: 'Close details' }).click()
    await page.getByRole('link', { name: 'Track a request', exact: true }).click()
    assert.match(page.url(), /install%3Ainstall-a%3Aaction%3Aread_ticket/)
    assert.match(page.url(), /targetProfileId=target-exact/)
    await page.reload(); await page.getByRole('heading', { name: 'Track a request' }).waitFor()
    await page.getByRole('link', { name: 'Close details' }).click()
    await page.getByRole('region', { name: 'Capability details' }).waitFor({ state: 'hidden' })
    assert.equal(await page.getByRole('region', { name: 'Capability details' }).count(), 0)
    await page.getByRole('textbox', { name: 'Find a capability' }).fill('lookup')
    assert.equal(await page.getByRole('table', { name: 'Your capabilities' }).getByRole('link').count(), 1)
    assert.equal(await page.getByTestId('editor-state').textContent(), 'Shared draft')
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  })
  await run('new install saves once through existing server command, not a fake second draft save', async ({ page, requests }) => {
    await page.getByRole('tab', { name: 'Available', exact: true }).click()
    await page.getByRole('link', { name: /Shipping API Connect/ }).click()
    await page.getByRole('heading', { name: 'Shipping API', exact: true }).waitFor()
    await page.getByRole('link', { name: 'Set up for this Brain', exact: true }).click()
    await page.getByRole('textbox', { name: 'Service endpoint' }).fill('https://shipping.example.test')
    await reviewConnection(page)
    await page.getByRole('button', { name: 'Add to Brain draft', exact: true }).click()
    await page.getByText('Draft updated; live configuration unchanged.', { exact: true }).first().waitFor()
    assert.equal(requests.filter(item => item.method === 'POST' && item.path.endsWith('/marketplace-installs')).length, 1)
    assert.deepEqual(requests.filter(item => item.method === 'POST' && item.path.endsWith('/setup-checks')).map(item => item.body), [{ mode: 'CHANGED' }])
    assert.equal(requests.filter(item => item.path.startsWith('/api/deployment-drafts/') && item.method !== 'GET').length, 0)
    await page.getByRole('button', { name: 'Save connection', exact: true }).waitFor()
    assert.equal(await page.getByRole('button', { name: 'Save connection', exact: true }).isDisabled(), true)
    assert.equal(await page.getByText('Model profile', { exact: true }).count(), 0)
  })
  await run('connection update failure retains inputs, retry round-trips unknown fields and refs', async ({ page, requests, failNextSave }) => {
    await connectionEditor(page)
    await page.getByRole('textbox', { name: 'Service endpoint' }).fill('https://new.example.test')
    await reviewConnection(page)
    failNextSave(); await page.getByRole('button', { name: 'Save connection' }).click()
    await page.getByText('Connection update failed.', { exact: true }).first().waitFor()
    await page.getByRole('navigation', { name: 'Connection setup steps' }).getByRole('button', { name: '1 Connection' }).click()
    assert.equal(await page.getByRole('textbox', { name: 'Service endpoint' }).inputValue(), 'https://new.example.test')
    await reviewConnection(page)
    await page.getByRole('button', { name: 'Save connection' }).click()
    await page.getByText('Draft updated; live configuration unchanged.', { exact: true }).first().waitFor()
    const saved = requests.filter(item => item.method === 'PUT').at(-1).body
    assert.deepEqual(saved.config.opaque, { preserved: [1, 2] })
    assert.deepEqual(saved.secretRefs, { token: 'service-key', opaqueRef: 'preserve' })
  })
  await run('full technical action/anonymous/route/webhook edits save together without loss', async ({ page, requests, state }) => {
    const editor = await actionJson(page)
    await page.getByTestId('editor-state').filter({ hasText: /^Shared draft$/ }).waitFor()
    const original = JSON.parse(await editor.inputValue()); original.futureRoot = { nested: ['retained'] }
    await editor.fill(JSON.stringify(original))
    await page.getByRole('checkbox').first().check()
    await technicalView(page, 'HTTP routes & connector')
    await page.getByRole('textbox', { name: 'Relative path', exact: true }).fill('/requests')
    await technicalView(page, 'Webhook targets & policies')
    await page.getByRole('textbox', { name: 'Signing secret ref' }).fill('new-signing-ref')
    assert.equal(await page.getByRole('button', { name: 'Save webhook changes' }).count(), 0)
    await page.getByRole('button', { name: 'Save draft', exact: true }).click()
    await page.getByTestId('editor-state').filter({ hasText: 'Draft saved; live configuration unchanged.' }).waitFor()
    await page.getByRole('button', { name: 'Save draft', exact: true }).isDisabled().then(value => assert.equal(value, true))
    assert.deepEqual(state().actionsConfig.futureRoot, { nested: ['retained'] })
    assert.deepEqual(state().actionsConfig.actions[0].future, { retained: [1, 2] })
    assert.equal(state().actionsConfig.actions[0].requiresConfirmation, true)
    assert.equal(state().actionsConfig.actions[0].anonymousAllowed, true)
    assert.equal(state().actionsConfig.webhookTargets[0].signingSecretRef, 'new-signing-ref')
    assert.equal(state().routingConfig.actions.open_ticket.path, '/requests')
    assert.deepEqual(state().routingConfig.futureRoot, ['retained'])
    assert.deepEqual(state().routingConfig.actions.future_action, { url: 'https://future.example.test', unknown: { keep: true } })
    assert.equal(requests.filter(item => item.method === 'PUT').length, 1)
  }, { path: 'capabilities/actions' })
  await run('stale draft revision retains the local buffer and does not write', async ({ page, requests, conflict }) => {
    const editor = await actionJson(page)
    const modified = JSON.parse(await editor.inputValue()); modified.custom = 'retained'
    await editor.fill(JSON.stringify(modified)); conflict()
    await page.getByRole('button', { name: 'Save draft', exact: true }).click()
    await page.getByText(/The saved draft changed/).first().waitFor()
    assert.equal(JSON.parse(await editor.inputValue()).custom, 'retained')
    assert.equal(requests.filter(item => item.method === 'PUT').length, 0)
    await page.getByRole('button', { name: 'Discard', exact: true }).click()
    assert.equal(JSON.parse(await editor.inputValue()).custom, undefined)
  }, { path: 'capabilities/actions' })
  await run('read-only connection has disabled inputs and no save command', async ({ page, requests }) => {
    await connectionEditor(page)
    await page.getByRole('textbox', { name: 'Service endpoint' }).waitFor()
    assert.equal(await page.getByRole('textbox', { name: 'Service endpoint' }).isDisabled(), true)
    assert.equal(await page.getByRole('button', { name: 'Save connection' }).count(), 0)
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  }, { readonly: true })
  await run('read-only technical editor retains navigation but disables all configuration inputs', async ({ page }) => {
    await page.getByRole('button', { name: 'Advanced catalogue JSON', exact: true }).waitFor()
    assert.equal(await page.getByRole('button', { name: 'Advanced catalogue JSON', exact: true }).isDisabled(), true)
    assert.equal(await page.getByRole('textbox', { name: 'Actions JSON configuration', includeHidden: true }).isDisabled(), true)
    await technicalView(page, 'HTTP routes & connector')
    assert.equal(await page.getByRole('textbox', { name: 'Relative path', exact: true }).isDisabled(), true)
    await technicalView(page, 'Webhook targets & policies')
    assert.equal(await page.getByRole('textbox', { name: 'URL secret ref' }).isDisabled(), true)
    assert.equal(await page.getByRole('button', { name: 'Save draft', exact: true }).count(), 0)
  }, { readonly: true, path: 'capabilities/actions' })
  await run('invalid action JSON is visible and blocks route edits without losing the buffer', async ({ page, requests }) => {
    const editor = await actionJson(page)
    await editor.fill('{invalid JSON')
    await page.getByText(/Action JSON is invalid/).waitFor()
    await technicalView(page, 'HTTP routes & connector')
    assert.equal(await page.getByRole('textbox', { name: 'Relative path', exact: true }).isDisabled(), true)
    await page.getByRole('button', { name: 'Save draft', exact: true }).click()
    await page.getByRole('alert').filter({ hasText: /JSON/ }).last().waitFor()
    await technicalView(page, 'Action definitions & access')
    assert.equal(await editor.inputValue(), '{invalid JSON')
    assert.equal(requests.filter(item => item.method === 'PUT').length, 0)
  }, { path: 'capabilities/actions' })
  await run('connection conflict retains edits and discard loads the current server version', async ({ page, requests, connectionConflict }) => {
    await connectionEditor(page)
    const input = page.getByRole('textbox', { name: 'Service endpoint' }); await input.fill('https://local.example.test')
    connectionConflict()
    await reviewConnection(page)
    await page.getByRole('button', { name: 'Save connection' }).click()
    await page.getByText(/This connection changed/).first().waitFor()
    await page.getByRole('navigation', { name: 'Connection setup steps' }).getByRole('button', { name: '1 Connection' }).click()
    assert.equal(await input.inputValue(), 'https://local.example.test')
    assert.equal(requests.filter(item => item.method === 'PUT').length, 0)
    await page.getByRole('button', { name: 'Discard', exact: true }).click()
    assert.equal(await input.inputValue(), 'https://current.example.test')
  })
  await run('connection lifecycle retains existing enable, recompile and confirmed removal commands', async ({ page, requests }) => {
    await connectionEditor(page)
    await page.getByRole('button', { name: 'Technical connection settings' }).click()
    await page.getByRole('button', { name: 'Disable', exact: true }).click()
    await page.getByRole('button', { name: 'Enable', exact: true }).waitFor()
    await page.getByRole('button', { name: 'Recompile draft' }).click()
    await page.waitForFunction(() => ![...document.querySelectorAll('button')].find(button => button.textContent === 'Recompile draft')?.disabled)
    await page.getByRole('button', { name: 'Remove connection', exact: true }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Cancel' }).click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    assert.equal(requests.filter(item => item.method === 'DELETE').length, 0)
    await page.getByRole('button', { name: 'Remove connection', exact: true }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Remove connection', exact: true }).click()
    await page.getByRole('dialog').waitFor({ state: 'hidden' })
    assert.equal(requests.filter(item => item.method === 'DELETE').length, 1)
    assert.equal(requests.filter(item => item.path.endsWith('/resolve')).length, 1)
  })
  await run('live webhook deliveries retain the existing operator retry operation', async ({ page, requests }) => {
    await page.getByRole('combobox', { name: 'Technical view' }).waitFor()
    await technicalView(page, 'Live webhook deliveries')
    await page.getByRole('button', { name: 'Retry', exact: true }).click()
    await page.getByText('Retry requested.', { exact: true }).waitFor()
    assert.equal(requests.filter(item => item.path.endsWith('/delivery-a/retry') && item.method === 'POST').length, 1)
  }, { path: 'capabilities/actions', runtime: true })
  await run('unknown capability never silently selects another task', async ({ page }) => {
    await page.getByText(/This capability is not available in this Brain/).waitFor()
    assert.equal(await page.getByRole('heading', { name: 'Open a support request' }).count(), 0)
  }, { path: 'capabilities/unknown-id' })
  await run('saved policy and shared draft scope stay factual with canonical review and definition links', async ({ page, requests }) => {
    const table = page.getByRole('table', { name: 'Your capabilities' })
    await table.waitFor()
    assert.deepEqual(await table.getByRole('columnheader').allTextContents(), ['Customer outcome', 'Access', 'Draft status'])
    const support = table.getByRole('row').filter({ hasText: 'Open a support request' })
    await support.getByText('Sign-in required', { exact: true }).waitFor()
    await support.getByText('Confirmation required', { exact: true }).waitFor()
    await support.getByText('Saved', { exact: true }).waitFor()
    const lookup = table.getByRole('row').filter({ hasText: 'lookup order' })
    await lookup.getByText('Not declared', { exact: true }).waitFor()
    await lookup.getByText('Saved', { exact: true }).waitFor()
    await page.getByText('Shared Brain draft r3', { exact: true }).waitFor()
    for (const [name, destination] of [['Review draft', 'updates'], ['View definitions', 'capabilities/actions']]) {
      assert.equal(await page.getByRole('link', { name, exact: true }).getAttribute('href'), `/smart-brains/brain-a/${destination}?targetProfileId=target-exact`)
    }
    assert.doesNotMatch(await page.getByRole('main').innerText(), /added.*to.*draft|authored by AI|not published|live.*unchanged/i)
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  })
  await run('pagination and search operate on saved outcomes without losing the selected target', async ({ page, requests }) => {
    const table = page.getByRole('table', { name: 'Your capabilities' })
    await table.waitFor()
    assert.equal(await table.getByRole('link').count(), 8)
    await page.getByRole('button', { name: 'Go to page 2', exact: true }).click()
    assert.equal(await table.getByRole('link').count(), 5)
    await page.getByRole('textbox', { name: 'Find a capability' }).fill('Extra outcome 9')
    assert.equal(await table.getByRole('link').count(), 1)
    await table.getByRole('link', { name: 'Extra outcome 9', exact: true }).click()
    await page.getByRole('heading', { name: 'Extra outcome 9', exact: true }).waitFor()
    assert.equal(new URL(page.url()).searchParams.get('targetProfileId'), 'target-exact')
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  }, { many: true })
  await run('missing definition cannot mount an unrelated action editor', async ({ page, requests }) => {
    await page.getByRole('tab', { name: 'Technical', exact: true }).click()
    await page.getByText('This action definition is unavailable in the saved draft.', { exact: false }).waitFor()
    assert.equal(await page.getByRole('textbox', { name: 'Actions JSON configuration', includeHidden: true }).count(), 0)
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  }, { missingDefinition: true, path: 'capabilities/install%3Ainstall-a%3Aaction%3Aopen_ticket' })
  for (const failRead of ['workspace', 'draft', 'marketplace-installs']) await run(`failed ${failRead} read is visible and retry recovers without writes`, async ({ page, requests }) => {
    await page.getByRole('alert').filter({ hasText: 'Capability data unavailable.' }).waitFor()
    assert.equal(await page.getByRole('table', { name: 'Your capabilities' }).count(), 0)
    await page.getByRole('button', { name: 'Retry', exact: true }).click()
    await page.getByRole('table', { name: 'Your capabilities' }).waitFor()
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  }, { failRead })
  await run('empty saved draft and loading state remain distinct', async ({ page, requests }) => {
    await page.getByText('Loading capabilities...', { exact: true }).waitFor()
    assert.equal(await page.getByText('No capabilities have been configured.', { exact: true }).count(), 0)
    await page.getByText('No capabilities have been configured.', { exact: true }).waitFor()
    assert.equal(await page.getByRole('region', { name: 'Capability details' }).count(), 0)
    assert.equal(requests.filter(item => item.method !== 'GET').length, 0)
  }, { empty: true, delay: 1000 })
  await run('mobile detail deep link uses a full-width task and contains long metadata labels', async ({ page }) => {
    await page.getByRole('heading', { name: /AnExtremelyLongCapabilityName/ }).waitFor()
    assert.equal(await noOverflow(page), true)
    assert.equal(await page.getByRole('table', { name: 'Your capabilities' }).isVisible(), false)
    await page.screenshot({ path: join(screenshots, '320-detail.png'), fullPage: true })
  }, { viewport: { width: 320, height: 844 }, path: 'capabilities/install%3Ainstall-a%3Aaction%3Aopen_ticket', longLabels: true })
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1366, height: 768 }, { width: 1280, height: 800 }, { width: 390, height: 844 }, { width: 320, height: 844 }]) {
    for (const dark of [false, true]) await run(`layout ${viewport.width} ${dark ? 'dark' : 'light'}`, async ({ page }) => {
      await page.getByRole('table', { name: 'Your capabilities' }).waitFor()
      assert.equal(await page.getByRole('region', { name: 'Capability details' }).count(), 0)
      assert.equal(await noOverflow(page), true)
      assert.deepEqual(await page.getByRole('table', { name: 'Your capabilities' }).locator('.MuiChip-label').evaluateAll(labels => labels.filter(label => label.scrollWidth > label.clientWidth + 1).map(label => label.textContent)), [], 'status labels are not clipped')
      assert.deepEqual(await page.getByRole('table', { name: 'Your capabilities' }).locator('td:nth-child(2) .MuiTypography-root').evaluateAll(labels => labels.flatMap(label => {
        const node = label.firstChild
        if (!node || node.nodeType !== Node.TEXT_NODE) return []
        return [...node.textContent.matchAll(/\S+/g)].filter(match => {
          const range = document.createRange(); range.setStart(node, match.index); range.setEnd(node, match.index + match[0].length)
          return range.getClientRects().length > 1
        }).map(match => match[0])
      })), [], 'access policy words wrap only at word boundaries')
      if (viewport.width >= 1200) assert.equal(await page.evaluate(() => document.documentElement.scrollHeight <= innerHeight), true)
      if (viewport.width >= 1200) assert.equal(Math.round((await page.getByRole('complementary', { name: '420px assistant fixture' }).boundingBox()).width), 420)
      await page.screenshot({ path: join(screenshots, `${viewport.width}-${dark ? 'dark' : 'light'}.png`), fullPage: true })
      await page.getByRole('link', { name: 'Open a support request', exact: true }).click()
      await page.getByRole('region', { name: 'Capability details' }).waitFor()
      assert.equal(await noOverflow(page), true)
      if (viewport.width >= 1200) {
        const main = await page.getByRole('main').boundingBox(), details = await page.getByRole('region', { name: 'Capability details' }).boundingBox()
        assert.equal(Math.round(main.width - details.width), 48, 'detail uses the entire central content width')
      }
      await page.screenshot({ path: join(screenshots, `${viewport.width}-${dark ? 'dark' : 'light'}-detail.png`), fullPage: true })
    }, { viewport, dark, aside: true })
  }
  console.log(`${passed} browser scenarios passed. Screenshots: ${screenshots}`)
} finally {
  await browser.close(); await server.close(); await rm(cacheDir, { recursive: true, force: true })
}
