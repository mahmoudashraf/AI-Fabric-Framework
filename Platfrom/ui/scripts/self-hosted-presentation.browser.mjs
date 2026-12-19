import assert from 'node:assert/strict'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { createServer, transformWithEsbuild } from 'vite'

const cacheDir = await mkdtemp(join(tmpdir(), 'installation-presentation-'))
const server = await createServer({ root: fileURLToPath(new URL('..', import.meta.url)), cacheDir,
  configFile: false, envFile: false, resolve: { dedupe: ['react', 'react-dom'] }, server: { host: '127.0.0.1', port: 0 },
  plugins: [{ name: 'installation-presentation-fixture', enforce: 'pre',
    resolveId(id) {
      if (id === '/__installation-entry.jsx') return '\0installation-entry.jsx'
      if (id.endsWith('/auth/PlatformAuthProvider')) return '\0installation-auth.js'
    },
    transform(code, id) { if (id === '\0installation-entry.jsx') return transformWithEsbuild(code, 'installation-entry.jsx', { loader: 'jsx', jsx: 'automatic' }) },
    load(id) {
      if (id === '\0installation-auth.js') return `export function usePlatformAuth() {
        const local = new URLSearchParams(location.search).get('installation') === 'SELF_HOSTED';
        return { installation: { mode: local ? 'SELF_HOSTED' : 'SAAS' },
          session: { authenticated: true, role: 'CUSTOMER_ADMIN', authenticationMode: local ? 'SESSION' : 'SUPABASE',
            customerId: 'customer-a', actorId: 'owner-a', customerName: 'Customer company', displayName: 'Owner' },
          supabaseSession: local ? null : { user: { id: 'subject-a' } },
          supabase: local ? null : { auth: { getSession: async () => ({ data: { session: { access_token: 'fixture-token', user: { id: 'subject-a' } } } }) } } };
      }`
      if (id === '\0installation-entry.jsx') return `import React from 'react'; import { createRoot } from 'react-dom/client';
        import { QueryClient, QueryClientProvider } from '@tanstack/react-query'; import { MemoryRouter } from 'react-router-dom';
        import { CssBaseline } from '@mui/material'; import { CustomerShellLayout } from '/src/layout/CustomerConsoleShell.tsx';
        import { CustomerSupportPage } from '/src/pages/CustomerSupportPage.tsx'; import { usePlatformAuth } from '/src/auth/PlatformAuthProvider';
        const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
        function Fixture() { const auth = usePlatformAuth(); return <CustomerShellLayout session={auth.session} onSignOut={async()=>{}}
          buildWorkspacePath={path=>path} supportEnabled><h1>Fixture customer workspace</h1>
          {new URLSearchParams(location.search).has('support') && <CustomerSupportPage />}</CustomerShellLayout>; }
        createRoot(document.getElementById('root')).render(<QueryClientProvider client={client}><MemoryRouter>
          <CssBaseline /><Fixture /></MemoryRouter></QueryClientProvider>);`
    },
    configureServer(vite) { vite.middlewares.use(async (request, response, next) => {
      if (new URL(request.url, 'http://fixture').pathname !== '/__installation') return next()
      response.setHeader('Content-Type', 'text/html')
      response.end(await vite.transformIndexHtml('/__installation', '<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head><body><div id="root"></div><script>window.__PLATFORM_RUNTIME_CONFIG__={apiBaseUrl:location.origin};</script><script type="module" src="/__installation-entry.jsx"></script></body></html>'))
    }) },
  }],
})
let browser
try {
  await server.listen()
  const base = server.resolvedUrls.local[0].replace(/\/$/, '')
  browser = await chromium.launch()
  for (const mode of ['SELF_HOSTED', 'SAAS']) {
    const page = await browser.newPage({ viewport: { width: 1280, height: 900 } })
    const errors = [], supportCalls = []
    page.on('pageerror', error => errors.push(error.message))
    await page.route(`${base}/api/**`, route => {
      supportCalls.push(new URL(route.request().url()).pathname)
      return route.fulfill({ status: 503, contentType: 'application/json', body: JSON.stringify({ message: 'Unconfigured fixture support' }) })
    })
    await page.goto(`${base}/__installation?installation=${mode}`)
    await page.getByRole('heading', { name: 'Fixture customer workspace', exact: true }).waitFor()
    if (mode === 'SELF_HOSTED') {
      assert.equal(await page.getByTestId('customer-support-assistant').count(), 0)
      assert.equal(await page.getByTestId('support-dock-controls').count(), 0)
      assert.equal(await page.getByRole('link', { name: 'Talk to Mo', exact: true }).count(), 0)
      assert.equal(await page.getByRole('link', { name: 'Help & requests', exact: true }).count(), 0)
      assert.equal(await page.getByText(/session has expired/).count(), 0)
      await page.goto(`${base}/__installation?installation=${mode}&support=1`)
      await page.getByRole('alert').filter({ hasText: 'Support is not configured for this installation.' }).waitFor()
      assert.deepEqual(supportCalls, [], 'Local presentation must not call an unavailable Support service')
    } else {
      await page.getByRole('link', { name: 'Talk to Mo', exact: true }).waitFor()
      await page.getByTestId('support-dock-controls').waitFor()
      await page.getByRole('link', { name: 'Help & requests', exact: true }).waitFor()
      await page.getByRole('alert').filter({ hasText: 'Support is temporarily unavailable.' }).waitFor()
      assert.ok(supportCalls.includes('/api/support/workspace'), 'Hosted presentation must retain the existing support host')
    }
    for (const width of [1280, 390, 360]) {
      await page.setViewportSize({ width, height: 900 })
      await page.waitForFunction(() => document.documentElement.scrollWidth <= innerWidth, undefined, { timeout: 5000 })
    }
    assert.deepEqual(errors, [])
    await page.close()
  }
  console.log('PASS mock presentation: self-hosted has no vendor card, Support widget/calls or false expiry; SaaS retains contact/support; responsive layouts fit. Not real installation proof.')
} finally {
  await browser?.close()
  await server.close()
  await rm(cacheDir, { recursive: true, force: true })
}
