import assert from 'node:assert/strict'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { createServer, transformWithEsbuild } from 'vite'

const root = fileURLToPath(new URL('..', import.meta.url))
const cacheDir = await mkdtemp(join(tmpdir(), 'local-identity-vite-'))
const screenshots = await mkdtemp(join(tmpdir(), 'local-identity-screenshots-'))
const server = await createServer({ root, cacheDir, configFile: false, envFile: false,
  resolve: { dedupe: ['react', 'react-dom'] }, server: { host: '127.0.0.1', port: 0 },
  plugins: [{ name: 'local-identity-fixture', enforce: 'pre',
    resolveId(id) { if (id === '/__identity-entry.jsx') return '\0identity-entry.jsx' },
    transform(code, id) { if (id === '\0identity-entry.jsx') return transformWithEsbuild(code, 'identity-entry.jsx', { loader: 'jsx', jsx: 'automatic' }) },
    load(id) {
      if (id !== '\0identity-entry.jsx') return
      return `import React from 'react'; import { createRoot } from 'react-dom/client';
        import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
        import { BrowserRouter } from 'react-router-dom';
        import { PlatformAuthProvider, usePlatformAuth } from '/src/auth/PlatformAuthProvider.tsx';
        import { CustomerSignInPage } from '/src/pages/CustomerOnboardingPage.tsx';
        const client = new QueryClient({ defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } } });
        window.__queryClient = client;
        function Fixture() {
          const auth = usePlatformAuth();
          if (auth.isLoading) return <p>Loading identity</p>;
          if (auth.session?.authenticated) return <main><h1>{auth.session.customerName}</h1>
            <p>{auth.session.role}:{auth.session.authenticationMode}</p>
            <button onClick={() => auth.refreshSession()}>Refresh session</button>
            <button onClick={() => auth.signOut()}>Sign out</button></main>;
          return <CustomerSignInPage register={location.pathname === '/sign-up'} />;
        }
        createRoot(document.getElementById('root')).render(<QueryClientProvider client={client}><BrowserRouter>
          <PlatformAuthProvider><Fixture /></PlatformAuthProvider></BrowserRouter></QueryClientProvider>);`
    },
    configureServer(vite) { vite.middlewares.use(async (req, res, next) => {
      if (!['/sign-in', '/sign-up'].includes(new URL(req.url, 'http://fixture').pathname)) return next()
      res.setHeader('Content-Type', 'text/html')
      res.end(await vite.transformIndexHtml('/sign-in', `<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
        <body><div id="root"></div><script>window.__PLATFORM_RUNTIME_CONFIG__={apiBaseUrl:location.origin};</script>
        <script type="module" src="/__identity-entry.jsx"></script></body></html>`))
    }) },
  }],
})

await server.listen()
const base = `http://127.0.0.1:${server.httpServer.address().port}`
const browser = await chromium.launch()
let passed = 0

async function scenario(name, options, run) {
  const context = await browser.newContext({ viewport: { width: 1280, height: 900 } })
  const page = await context.newPage()
  const calls = [], errors = [], external = []
  let authenticated = false, expired = false
  const session = () => ({ enabled: true, authenticated, actorId: authenticated ? 'owner@local.test' : null,
    role: authenticated ? 'CUSTOMER_ADMIN' : null, authenticationMode: authenticated ? 'SESSION' : null,
    customerId: authenticated ? 'cus-local' : null, customerName: authenticated ? 'Local company' : null,
    sessionAuthEnabled: true, apiKeyAuthEnabled: false })
  page.setDefaultTimeout(15000)
  page.on('pageerror', error => errors.push(error.message))
  await page.route('**/*', route => {
    if (new URL(route.request().url()).origin === base) return route.continue()
    external.push(route.request().url()); return route.abort()
  })
  await page.route(`${base}/api/**`, route => {
    const req = route.request(), path = new URL(req.url()).pathname
    calls.push({ path, method: req.method(), headers: req.headers(), body: req.postDataJSON() })
    const send = (body, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) })
    if (path === '/api/platform/installation') return options.configFailure ? send({ message: 'Unavailable' }, 503)
      : send({ mode: options.saas ? 'SAAS' : 'SELF_HOSTED', customerIdentityProvider: options.saas ? 'SUPABASE' : 'LOCAL', setupRequired: Boolean(options.setupRequired) })
    if (path === '/api/platform/auth/customer-config') return send({ enabled: true, projectUrl: 'https://auth.example.test',
      publicKey: 'sb_publishable_test_key', deskClients: [] })
    if (path === '/api/platform/auth/session') { if (expired) authenticated = false; return send(session()) }
    if (path === '/api/platform/auth/login') {
      const body = req.postDataJSON()
      if (body.password !== 'OwnerPassword123!') return send({ message: 'Invalid platform credentials.' }, 401)
      authenticated = true
      return send(session())
    }
    if (path === '/api/platform/auth/logout') { authenticated = false; return send(session()) }
    return send({ message: `Unexpected endpoint: ${path}` }, 500)
  })
  try {
    await page.goto(`${base}/${options.register ? 'sign-up' : 'sign-in'}`)
    await run({ page, calls, expire: () => { expired = true } })
    assert.deepEqual(errors, [], 'No browser errors')
    assert.deepEqual(external, [], 'No external identity requests')
    if (!options.saas) assert.equal(calls.some(call => call.path.includes('customer-config') || call.path.includes('customer-onboarding')), false,
      'Local identity must not initialize Supabase or provider onboarding')
    passed++
    console.log(`PASS ${name}`)
  } catch (error) {
    console.error(JSON.stringify({ name, errors, external, calls, body: await page.locator('body').innerText() }, null, 2))
    await page.screenshot({ path: join(screenshots, 'failure.png'), fullPage: true })
    throw error
  } finally { await context.close() }
}

try {
  await scenario('local login, principal cache reset, expiry and logout', {}, async ({ page, calls, expire }) => {
    await page.getByRole('textbox', { name: /^Email/ }).fill('owner@local.test')
    await page.getByLabel(/^Password/).fill('wrong')
    await page.getByRole('button', { name: 'Sign in', exact: true }).click()
    await page.getByRole('alert').filter({ hasText: 'Invalid platform credentials.' }).waitFor()
    await page.evaluate(() => window.__queryClient.setQueryData(['previous-workspace-private-data'], 'must-be-cleared'))
    await page.getByLabel(/^Password/).fill('OwnerPassword123!')
    await page.getByRole('button', { name: 'Sign in', exact: true }).click()
    await page.getByRole('heading', { name: 'Local company', exact: true }).waitFor()
    assert.equal(await page.evaluate(() => window.__queryClient.getQueryData(['previous-workspace-private-data'])), undefined)
    assert.equal(await page.getByText('CUSTOMER_ADMIN:SESSION', { exact: true }).count(), 1)
    const login = calls.find(call => call.path.endsWith('/login'))
    assert.equal(login.headers.authorization, undefined)
    assert.equal(login.headers['x-platform-api-key'], undefined)
    await page.getByRole('button', { name: 'Sign out', exact: true }).click()
    await page.getByRole('textbox', { name: /^Email/ }).waitFor()
    assert.equal(calls.filter(call => call.path.endsWith('/logout')).length, 1)
    await page.getByRole('textbox', { name: /^Email/ }).fill('owner@local.test')
    await page.getByLabel(/^Password/).fill('OwnerPassword123!')
    await page.getByRole('button', { name: 'Sign in', exact: true }).click()
    await page.getByRole('heading', { name: 'Local company', exact: true }).waitFor()
    expire()
    await page.getByRole('button', { name: 'Refresh session', exact: true }).click()
    await page.getByRole('textbox', { name: /^Email/ }).waitFor()
  })
  await scenario('desktop/mobile local sign-up route offers only assigned-account login', { register: true }, async ({ page }) => {
    await page.getByRole('textbox', { name: /^Email/ }).waitFor()
    assert.equal(await page.getByRole('button', { name: 'Create account', exact: true }).count(), 0)
    assert.equal(await page.getByText('One account for Console and LoomAI Desk.', { exact: true }).count(), 0)
    assert.equal(await page.getByRole('button', { name: /recovery|Supabase|sign-in link/i }).count(), 0)
    for (const width of [1280, 390, 360]) {
      await page.setViewportSize({ width, height: 900 })
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false)
      await page.screenshot({ path: join(screenshots, `local-sign-in-${width}.png`), fullPage: true })
    }
  })
  await scenario('unbootstrapped installation does not advertise public registration', { setupRequired: true }, async ({ page }) => {
    await page.getByRole('alert').filter({ hasText: 'Installation setup is not complete.' }).waitFor()
    assert.equal(await page.getByLabel(/^Password/).count(), 0)
  })
  await scenario('installation configuration failure never falls back to hosted sign-in', { configFailure: true }, async ({ page }) => {
    await page.getByRole('alert').filter({ hasText: 'Installation sign-in configuration is unavailable.' }).waitFor()
    assert.equal(await page.getByLabel(/^Password/).count(), 0)
  })
  await scenario('SaaS retains provider sign-in and registration', { saas: true }, async ({ page, calls }) => {
    await page.getByRole('button', { name: 'Create account', exact: true }).waitFor()
    await page.getByRole('button', { name: 'Email me a sign-in link', exact: true }).waitFor()
    assert.equal(calls.filter(call => call.path === '/api/platform/auth/customer-config').length, 1)
  })
  console.log(`Local identity browser: ${passed} scenarios passed (mock API only). Screenshots: ${screenshots}`)
} finally {
  await browser.close()
  await server.close()
  await rm(cacheDir, { recursive: true, force: true })
}
