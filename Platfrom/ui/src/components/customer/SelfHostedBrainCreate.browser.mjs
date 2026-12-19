import assert from 'node:assert/strict'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { createServer, transformWithEsbuild } from 'vite'

const root = fileURLToPath(new URL('../../..', import.meta.url))
const cacheDir = await mkdtemp(join(tmpdir(), 'self-hosted-brain-vite-'))
const screenshots = await mkdtemp(join(tmpdir(), 'self-hosted-brain-screenshots-'))
const server = await createServer({ root, cacheDir, configFile: false, envFile: false,
  esbuild: { jsx: 'automatic' }, resolve: { dedupe: ['react', 'react-dom'] },
  server: { host: '127.0.0.1', port: 0 },
  plugins: [{ name: 'self-hosted-brain-fixture', enforce: 'pre',
    resolveId(id) {
      if (id === '/__local-brain-entry.jsx') return '\0local-brain-entry.jsx'
      if (id === '/__local-auth' || id.endsWith('/auth/PlatformAuthProvider')) return '\0local-auth.js'
    },
    transform(code, id) {
      if (id === '\0local-brain-entry.jsx') return transformWithEsbuild(code, 'local-brain-entry.jsx', { loader: 'jsx', jsx: 'automatic' })
    },
    load(id) {
      if (id === '\0local-auth.js') return `import { createContext, useContext } from 'react';
        export const Auth = createContext(null); export const usePlatformAuth = () => useContext(Auth);`
      if (id === '\0local-brain-entry.jsx') return `
        import React, { useState } from 'react'; import { createRoot } from 'react-dom/client';
        import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
        import { MemoryRouter, Routes, Route, useLocation } from 'react-router-dom';
        import { ThemeProvider, createTheme, CssBaseline } from '@mui/material';
        import { Auth } from '/__local-auth';
        import { SelfHostedBrainCreate } from '/src/components/customer/SelfHostedBrainCreate.tsx';
        const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
        function Path() { const location = useLocation(); return <output data-testid="location">{location.pathname}</output>; }
        function App() {
          const [auth, setAuth] = useState({ session: { authenticated: true, role: 'CUSTOMER_ADMIN', authenticationMode: 'SESSION', actorId: 'owner@local.test', customerId: 'local-customer' }, installation: { mode: 'SELF_HOSTED' } });
          window.__changeAuth = patch => setAuth(current => ({ ...current, session: { ...current.session, ...patch } }));
          return <Auth.Provider value={auth}><MemoryRouter initialEntries={['/deployments?view=setup&step=template']}>
            <Path /><Routes><Route path="/deployments" element={<SelfHostedBrainCreate key={auth.session.customerId} />} />
              <Route path="/smart-brains/:id/*" element={<div>Owned Brain workspace</div>} /></Routes>
          </MemoryRouter></Auth.Provider>;
        }
        createRoot(document.getElementById('root')).render(<QueryClientProvider client={client}>
          <ThemeProvider theme={createTheme()}><CssBaseline /><App /></ThemeProvider></QueryClientProvider>);
      `
    },
    configureServer(vite) { vite.middlewares.use(async (req, res, next) => {
      if (new URL(req.url, 'http://fixture').pathname !== '/__local-brain') return next()
      res.setHeader('Content-Type', 'text/html')
      res.end(await vite.transformIndexHtml('/__local-brain', `<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body><div id="root"></div>
        <script>window.__PLATFORM_RUNTIME_CONFIG__ = { apiBaseUrl: location.origin };</script><script type="module" src="/__local-brain-entry.jsx"></script></body></html>`))
    }) },
  }],
})

const catalogue = {
  templates: [
    { code: 'standard', pluginId: null, pluginVersion: null, templateId: 'custom-start-from-scratch' },
    { code: 'ai-customer-experience', pluginId: 'mkp-template-document-knowledge-assistant', pluginVersion: '1.3.0-self-hosted.1', templateId: 'custom-start-from-scratch' },
    { code: 'ai-support-experience', pluginId: 'mkp-template-ai-support-workspace', pluginVersion: '1.3.0-self-hosted.1', templateId: 'custom-start-from-scratch' },
  ],
  targets: [ { id: 'dtp-self-hosted-staging', environment: 'staging', registered: true },
    { id: 'dtp-self-hosted-production', environment: 'production', registered: true } ],
}

let passed = 0
async function fixture(browser, base, name, run, options = {}) {
  const page = await browser.newPage({ viewport: options.viewport ?? { width: 1280, height: 900 } })
  page.setDefaultTimeout(12000)
  const requests = [], errors = [], external = []
  let release
  const hold = new Promise(resolve => { release = resolve })
  page.on('pageerror', error => errors.push(error.message))
  await page.route('**/*', route => {
    if (new URL(route.request().url()).origin === base) return route.continue()
    external.push(route.request().url()); return route.abort()
  })
  await page.route(`${base}/api/**`, async route => {
    const request = route.request(), path = new URL(request.url()).pathname
    const payload = request.postDataJSON()
    requests.push({ path, method: request.method(), payload })
    const send = (value, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) }).catch(() => {})
    if (path === '/api/self-hosted/catalogue') return send(options.unregistered
      ? { ...catalogue, targets: catalogue.targets.map(target => ({ ...target, registered: false })) } : catalogue, options.catalogueError ? 503 : 200)
    if (path === '/api/self-hosted/brains' && request.method() === 'POST') {
      if (options.hold) await hold
      if (options.createError) return send({ message: 'Local storage could not be configured.' }, 409)
      return send({ id: 'local-owned-brain', name: payload.name, binding: { customerId: 'local-customer' }, status: 'DRAFT' }, 201)
    }
    return send({ message: `Unexpected request: ${path}` }, 500)
  })
  try {
    await page.goto(`${base}/__local-brain`)
    await page.getByRole('dialog', { name: 'Create smart brain' }).waitFor()
    await run(page, requests, release)
    assert.deepEqual(errors, [], `${name}: browser errors`)
    assert.deepEqual(external, [], `${name}: external destinations`)
    assert(requests.every(request => request.path.startsWith('/api/self-hosted/')), `${name}: hosted offer or unrelated command`)
    passed++
    process.stdout.write(`PASS ${name}\n`)
  } finally { release(); await page.close() }
}

let browser
try {
  const routeSource = await readFile(join(root, 'src/pages/CustomerResourcesPage.tsx'), 'utf8')
  assert.match(routeSource, /installation\?\.mode === 'SELF_HOSTED'.*view === 'setup'.*!setupBrainId/s)
  assert.match(routeSource, /<SelfHostedBrainCreate/)
  await server.listen()
  const base = `http://127.0.0.1:${server.httpServer.address().port}`
  browser = await chromium.launch({ headless: true })
  for (const viewport of [{ width: 1280, height: 900 }, { width: 390, height: 844 }]) {
    await fixture(browser, base, `owner creates from normal setup (${viewport.width}px)`, async (page, requests) => {
      await page.getByRole('combobox', { name: 'Starting point' }).filter({ hasText: 'AI Customer Experience' }).waitFor()
      await page.getByLabel('Smart Brain name').fill('Company knowledge')
      await page.waitForFunction(() => [...document.querySelectorAll('button')].some(button => button.textContent.includes('Create smart brain') && !button.disabled))
      assert.equal(await page.getByRole('link').count(), 0)
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
      const dialog = await page.getByRole('dialog').boundingBox()
      assert(dialog.x >= 0 && dialog.x + dialog.width <= viewport.width)
      await page.screenshot({ path: join(screenshots, `create-${viewport.width}.png`), fullPage: true, animations: 'disabled', caret: 'hide' })
      await page.getByRole('button', { name: 'Create smart brain', exact: true }).click()
      await page.getByText('Owned Brain workspace', { exact: true }).waitFor()
      assert.equal(await page.getByTestId('location').textContent(), '/smart-brains/local-owned-brain')
      assert.deepEqual(requests.find(request => request.method === 'POST')?.payload,
        { name: 'Company knowledge', templateCode: 'ai-customer-experience' })
    }, { viewport })
  }
  await fixture(browser, base, 'Support is knowledge-only without Desk claims', async page => {
    await page.getByRole('combobox', { name: 'Starting point' }).click()
    await page.getByRole('option', { name: 'Support knowledge' }).click()
    await page.getByText('Support knowledge only. Tickets, human handover and LoomAI Desk are not configured.').waitFor()
  })
  await fixture(browser, base, 'unregistered hosting is visible but drafts remain available', async page => {
    await page.getByText(/Local hosting is not registered yet/).waitFor()
    await page.getByLabel('Smart Brain name').fill('Draft before registration')
    assert.equal(await page.getByRole('button', { name: 'Create smart brain', exact: true }).isEnabled(), true)
  }, { unregistered: true })
  await fixture(browser, base, 'catalogue failure blocks creation and offers retry', async page => {
    await page.getByRole('button', { name: 'Retry' }).waitFor()
    await page.getByLabel('Smart Brain name').fill('Cannot create yet')
    assert.equal(await page.getByRole('button', { name: 'Create smart brain', exact: true }).isDisabled(), true)
  }, { catalogueError: true })
  await fixture(browser, base, 'creation failure preserves the entered draft', async page => {
    await page.getByLabel('Smart Brain name').fill('Keep this name')
    await page.getByRole('button', { name: 'Create smart brain', exact: true }).click()
    await page.getByText('Local storage could not be configured.').waitFor()
    assert.equal(await page.getByLabel('Smart Brain name').inputValue(), 'Keep this name')
  }, { createError: true })
  await fixture(browser, base, 'pending create is single-submit and stale owner completion is ignored', async (page, requests, release) => {
    await page.getByLabel('Smart Brain name').fill('Owner A')
    await page.getByRole('button', { name: 'Create smart brain', exact: true }).click()
    await page.waitForFunction(() => document.querySelector('button.MuiButton-contained')?.disabled)
    await page.evaluate(() => window.__changeAuth({ customerId: 'another-customer', actorId: 'another@local.test' }))
    release()
    await page.getByRole('dialog', { name: 'Create smart brain' }).waitFor()
    assert.equal(await page.getByTestId('location').textContent(), '/deployments')
    assert.equal(requests.filter(request => request.method === 'POST').length, 1)
  }, { hold: true })
  await fixture(browser, base, 'instance admin is not a customer owner', async page => {
    await page.evaluate(() => window.__changeAuth({ role: 'PLATFORM_ADMIN' }))
    await page.getByText('A local workspace owner session is required.').waitFor()
    assert.equal(await page.getByRole('button', { name: 'Create smart brain', exact: true }).isDisabled(), true)
  })
  process.stdout.write(`${passed} local Brain browser journeys passed. Screenshots: ${screenshots}\n`)
} finally {
  await browser?.close()
  await server.close()
  await rm(cacheDir, { recursive: true, force: true })
}
