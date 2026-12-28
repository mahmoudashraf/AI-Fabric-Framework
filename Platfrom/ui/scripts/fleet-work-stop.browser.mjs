import assert from 'node:assert/strict'
import { fileURLToPath } from 'node:url'
import { build } from 'esbuild'
import { chromium } from 'playwright'

const app = await build({
  stdin: { resolveDir: fileURLToPath(new URL('..', import.meta.url)), loader: 'jsx', contents: `
    import { createRoot } from 'react-dom/client'
    import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
    import { BrainFleetPage } from './src/pages/BrainFleetPage'
    createRoot(document.getElementById('root')).render(<QueryClientProvider client={new QueryClient()}>
      <BrainFleetPage />
    </QueryClientProvider>)
  ` },
  plugins: [{ name: 'fixture', setup(builder) {
    builder.onResolve({ filter: /PlatformAuthProvider$/ }, () => ({ path: 'auth', namespace: 'fixture' }))
    builder.onLoad({ filter: /.*/, namespace: 'fixture' }, () => ({
      contents: 'export const usePlatformAuth = () => ({ session: { actorId: "tester" } })'
    }))
  } }],
  jsx: 'automatic', bundle: true, write: false,
  define: { 'import.meta.env.VITE_PLATFORM_API_BASE_URL': '""', 'process.env.NODE_ENV': '"production"' }
})
const browser = await chromium.launch()
try {
  for (const width of [1366, 390]) {
    const page = await browser.newPage({ viewport: { width, height: 820 } })
    const run = { id: 'campaign', revision: 1, scopeHash: 'scope', environment: 'staging',
      state: 'PREFLIGHT', updatedAt: new Date().toISOString() }
    const item = { id: 'item', deploymentId: 'dep-fixture', targetId: 'target', sourceRelease: 'source',
      desiredVersion: 'candidate', state: 'PREFLIGHT', mode: 'EMBEDDED' }
    const requests = []
    let blocked = true
    await page.route('**/*', async route => {
      const req = route.request()
      const path = new URL(req.url()).pathname
      if (path === '/') return route.fulfill({ contentType: 'text/html', body: '<div id="root"></div>' })
      if (path.endsWith('/inventory')) return route.fulfill({ json: { targets: [], signingConfigured: true, runs: [run] } })
      if (req.method() === 'POST') requests.push({ path, body: req.postDataJSON() })
      if (path.endsWith('/plans/campaign/execute')) {
        run.revision = 5
        run.state = 'RUNNING'
        item.state = 'DRAINING'
      }
      if (path.endsWith('/stop-work/preview')) return route.fulfill({ json: {
        operationId: blocked ? null : 'one-use', releaseId: 'source', expiresAt: Date.now()+120000, draining: true,
        work: [{ reference: 'one', route: 'DIRECT', action: blocked ? 'UNRESOLVED' : 'REQUEST_CANCEL' },
          { reference: 'two', route: 'CHAT', action: 'RETIRE_EXPIRED_DELIVERY' }]
      } })
      if (path.endsWith('/stop-work/confirm')) {
        run.revision++
        item.reason = 'STOP_REQUESTED_1_EXPIRED_DELIVERIES_1'
      }
      if (path.endsWith('/force')) {
        item.state = 'FORCE_STOP'
        run.revision++
      }
      return route.fulfill({ json: { run, items: [item], manifest: { service: 'ai-fabric-runtime',
        runtimeArtifact: 'dsa-candidate', runtime: { index: 'image' } }, evidence: [] } })
    })
    await page.goto('https://fleet.test/')
    await page.addScriptTag({ content: app.outputFiles[0].text })
    await page.getByRole('combobox', { name: 'Campaign' }).click()
    await page.getByRole('option', { name: /preflight/ }).click()
    const dialog = page.getByRole('dialog')
    await page.getByRole('button', { name: 'Approve and start' }).click()
    await dialog.getByText(/Force stop is not authorized/).waitFor()
    assert.equal(requests.length, 0)
    await dialog.getByRole('button', { name: 'Approve and start' }).click()
    const stop = page.getByRole('button', { name: 'Stop work for upgrade' })
    await stop.waitFor()
    assert.equal(requests.length, 1)
    const launch = requests.shift()
    assert.equal(launch.path, '/api/platform/brain-upgrades/plans/campaign/execute')
    assert.deepEqual(launch.body, { operationKey: launch.body.operationKey, revision: 1, scopeHash: 'scope' })
    await stop.click()
    await dialog.getByText(/unknown outcome/).waitFor()
    const submit = dialog.getByRole('button', { name: 'Confirm stop' })
    assert.equal(await submit.count(), 0)
    blocked = false
    await dialog.getByRole('button', { name: 'Refresh' }).click()
    await dialog.getByRole('combobox').click()
    await page.getByRole('option', { name: 'Service recovery' }).click()
    const input = dialog.getByRole('textbox')
    await input.fill('dep-other')
    assert.equal(await submit.isEnabled(), false)
    await input.fill(item.deploymentId)
    assert.equal(await dialog.evaluate(d => d.scrollWidth <= d.clientWidth + 1), true)
    await submit.click()
    await page.getByText(/Cancellation requests: 1/).waitFor()
    assert.deepEqual(requests.map(r => r.path.split('/').at(-1)), ['preview','preview','confirm'])
    assert.deepEqual(requests.at(-1).body, { operationId: 'one-use', confirmDeploymentId: 'dep-fixture',
      reason: 'RECOVERY', review: { revision: 5, scopeHash: 'scope' } })
    assert.equal(await page.getByRole('button', { name: 'Normal upgrade' }).isEnabled(), false)
    await page.getByRole('button', { name: 'Force upgrade' }).click()
    const force = dialog.getByRole('button', { name: 'Force upgrade' })
    await dialog.getByRole('combobox').click()
    await page.getByRole('option', { name: 'Service recovery' }).click()
    await input.fill('wrong')
    assert.equal(await force.isEnabled(), false)
    await input.fill(item.deploymentId)
    assert.equal(await dialog.evaluate(d => d.scrollWidth <= d.clientWidth + 1), true)
    await force.click()
    await page.getByText(/Force stop requested/).waitFor()
    assert.equal(requests.at(-1).path, '/api/platform/brain-upgrades/runs/campaign/items/item/force')
    assert.equal(requests.at(-1).body.runtimeArtifact, 'dsa-candidate')
    assert.equal(await page.getByRole('button', { name: 'Install replacement' }).isEnabled(), false)
    assert.equal(await page.getByRole('button', { name: 'Cancel plan' }).count(), 0)
    console.log('PASS Fleet stop preview, confirmation, no implicit apply:', width)
    await page.close()
  }
} finally { await browser.close() }
