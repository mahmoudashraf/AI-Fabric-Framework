import assert from 'node:assert/strict'
import { lstat, mkdir, readFile, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { chromium } from 'playwright'

const args = process.argv.slice(2)
if (args.includes('--help')) {
  console.log('Usage: node scripts/self-hosted-identity-local-smoke.mjs --credentials-file /private/first-admin.private.json [--receipt-file /private/bootstrap-response.private.json] [--output-dir /private/proof] [--wait-ms 60000]')
  console.log('Real local API: http://127.0.0.1:19888. Console: http://127.0.0.1:19881. Checks login, catalogue, Brain creation screen and unlimited quota. Only login/logout and read requests; no Brain creation, bootstrap, account edits, or deployments.')
  process.exit(0)
}
const options = new Map()
for (let index = 0; index < args.length; index += 2) {
  assert.ok(['--credentials-file', '--receipt-file', '--output-dir', '--wait-ms'].includes(args[index]) && args[index + 1], 'Unknown or incomplete smoke-test argument.')
  assert.ok(!options.has(args[index]), 'Duplicate smoke-test argument.')
  options.set(args[index], args[index + 1])
}
const api = 'http://127.0.0.1:19888'
const consoleOrigin = 'http://127.0.0.1:19881'
const credentialsFile = options.get('--credentials-file')
assert.ok(credentialsFile && path.isAbsolute(credentialsFile), 'An absolute private installer credentials file is required.')
const receiptFile = options.get('--receipt-file') ?? path.join(path.dirname(credentialsFile), 'bootstrap-response.private.json')
const outputDir = options.get('--output-dir') ?? path.join(path.dirname(credentialsFile), `identity-ui-proof-${Date.now()}`)
assert.ok(path.isAbsolute(receiptFile) && path.isAbsolute(outputDir), 'Private receipt and output paths must be absolute.')
const waitMs = Number(options.get('--wait-ms') ?? '60000')
assert.ok(Number.isInteger(waitMs) && waitMs >= 0 && waitMs <= 300000, 'Wait must be between 0 and 300000 milliseconds.')

async function privateJson(file) {
  const info = await lstat(file)
  assert.ok(info.isFile() && !info.isSymbolicLink() && info.size <= 16384 && (info.mode & 0o077) === 0,
    'Installer credentials and receipts must be small, private regular files (0600 or stricter).')
  try { return JSON.parse(await readFile(file, 'utf8')) } catch { throw new Error('An installer private JSON file is invalid.') }
}
const deadline = Date.now() + waitMs
let installation
for (;;) {
  try {
    const health = await fetch(`${api}/actuator/health`, { redirect: 'error', signal: AbortSignal.timeout(3000) })
    const consoleHealth = await fetch(`${consoleOrigin}/sign-in`, { redirect: 'error', signal: AbortSignal.timeout(3000) })
    if (health.ok && consoleHealth.ok) {
      const response = await fetch(`${api}/api/platform/installation`, { redirect: 'error', signal: AbortSignal.timeout(3000) })
      if (response.ok) {
        installation = await response.json()
        if (installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL' && installation.setupRequired === false) {
          await lstat(credentialsFile)
          await lstat(receiptFile)
          break
        }
      }
    }
  } catch { /* Await only the fixed loopback services and the observed owner export. */ }
  if (Date.now() >= deadline) {
    console.log(JSON.stringify({ status: 'NOT_READY', api, consoleOrigin, loginAttempted: false,
      reason: 'Local services or the bootstrapped owner export are not ready. No application test or login was attempted.' }))
    process.exit(75)
  }
  await new Promise(resolve => setTimeout(resolve, 1000))
}
assert.ok(installation.mode === 'SELF_HOSTED' && installation.customerIdentityProvider === 'LOCAL' && installation.setupRequired === false,
  'This check requires an observed, already bootstrapped local installation. It never runs setup itself.')
const credentials = await privateJson(credentialsFile)
const receipt = await privateJson(receiptFile)
assert.ok(typeof credentials.ownerEmail === 'string' && typeof credentials.ownerPassword === 'string' && credentials.ownerPassword.length > 0,
  'The installer file must contain ownerEmail and ownerPassword; this check never uses the instance administrator.')
const ownerEmail = credentials.ownerEmail.trim().toLowerCase()
assert.ok(typeof receipt.customerId === 'string' && receipt.customerId.startsWith('cus-')
  && typeof receipt.adminUserId === 'string' && typeof receipt.ownerUserId === 'string' && receipt.adminUserId !== receipt.ownerUserId,
  'The observed bootstrap receipt must identify a workspace and distinct owner/administrator accounts.')
await mkdir(outputDir, { mode: 0o700 })
const outputInfo = await lstat(outputDir)
assert.ok(outputInfo.isDirectory() && !outputInfo.isSymbolicLink() && (outputInfo.mode & 0o077) === 0, 'Proof directory must be private (0700).')

const browser = await chromium.launch()
const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, serviceWorkers: 'block' })
const page = await context.newPage()
const external = [], pageErrors = [], authCalls = [], supportCalls = [], unexpectedWrites = [], failedResponses = []
let catalogue, quota, consoleAssets
let loginAttempted = false, loggedIn = false, loggedOut = false
page.setDefaultTimeout(30000)
page.on('pageerror', error => pageErrors.push(error.name))
context.on('request', request => {
  const url = new URL(request.url())
  if (url.pathname.startsWith('/api/platform/auth/')) authCalls.push({ method: request.method(), path: url.pathname })
  if (url.pathname.startsWith('/api/support/')) supportCalls.push({ method: request.method(), path: url.pathname })
})
context.on('response', response => {
  const url = new URL(response.url())
  if (response.status() >= 400) failedResponses.push({ method: response.request().method(), path: url.pathname, status: response.status() })
})
await context.route('**/*', route => {
  const request = route.request(), url = new URL(request.url())
  if (![api, consoleOrigin].includes(url.origin)) {
    external.push({ origin: url.origin, path: url.pathname })
    return route.abort('blockedbyclient')
  }
  if (!['GET', 'HEAD', 'OPTIONS'].includes(request.method())
    && !['/api/platform/auth/login', '/api/platform/auth/logout'].includes(url.pathname)) {
    unexpectedWrites.push({ method: request.method(), path: url.pathname })
    return route.abort('blockedbyclient')
  }
  return route.continue()
})
const session = async () => {
  const response = await context.request.get(`${api}/api/platform/auth/session`, { maxRedirects: 0 })
  assert.equal(response.status(), 200)
  return response.json()
}
const requireOwner = value => {
  assert.ok(value.authenticated === true && value.role === 'CUSTOMER_ADMIN' && value.authenticationMode === 'SESSION', 'Expected a real scoped local customer session.')
  assert.ok(value.actorId === ownerEmail && value.customerId === receipt.customerId, 'Authenticated owner must match the private installer receipt.')
  assert.ok(value.canManageUsers === false && value.canManageSecrets === false && value.canCreateCustomers === false, 'Customer login must not acquire instance administration.')
}
const viewport = async width => {
  await page.setViewportSize({ width, height: 900 })
  await page.waitForFunction(() => document.documentElement.scrollWidth <= innerWidth, undefined, { timeout: 5000 })
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
}

try {
  await page.goto(`${consoleOrigin}/sign-in`)
  const email = page.getByRole('textbox', { name: /^Email/ })
  const password = page.getByLabel(/^Password/)
  await email.waitFor()
  consoleAssets = await page.locator('script[type="module"][src]').evaluateAll(nodes => nodes.map(node => new URL(node.src).pathname))
  const runtimeApiBase = await page.evaluate(() => window.__PLATFORM_RUNTIME_CONFIG__?.apiBaseUrl)
  assert.equal(typeof runtimeApiBase, 'string', 'Console must load its server-owned API runtime configuration.')
  const runtimeApiUrl = new URL(runtimeApiBase)
  assert.ok(runtimeApiUrl.origin === api && runtimeApiUrl.pathname === '/' && !runtimeApiUrl.username
    && !runtimeApiUrl.password && !runtimeApiUrl.search && !runtimeApiUrl.hash,
  'Console runtime API URL must point to the exact local API19888 origin, without embedded credentials or a hosted fallback.')
  assert.equal(await email.getAttribute('autocomplete'), 'username')
  assert.equal(await password.getAttribute('autocomplete'), 'current-password')
  assert.equal(await password.getAttribute('type'), 'password')
  assert.equal(await email.evaluate(input => input.required), true)
  assert.equal(await password.evaluate(input => input.required), true)
  assert.equal(await page.getByRole('heading', { level: 1 }).count(), 1)
  assert.equal(await page.getByRole('button', { name: /Create account|Email me a sign-in link|Recover/i }).count(), 0)
  for (const width of [1280, 390, 360]) {
    await viewport(width)
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false, 'Sign-in must fit the viewport.')
    await page.screenshot({ path: path.join(outputDir, `sign-in-${width}.png`), fullPage: true, animations: 'disabled', caret: 'hide' })
  }
  await viewport(1280)
  await email.fill(ownerEmail)
  await password.fill(credentials.ownerPassword)
  const loginResponse = page.waitForResponse(response => new URL(response.url()).pathname === '/api/platform/auth/login' && response.request().method() === 'POST')
  loginAttempted = true
  await password.press('Enter')
  const response = await loginResponse
  assert.equal(response.status(), 200, 'Keyboard sign-in must succeed against the real local API.')
  requireOwner(await response.json())
  loggedIn = true
  await page.waitForURL(url => !['/sign-in', '/sign-up', '/staff/sign-in'].includes(url.pathname))
  requireOwner(await session())
  const cookies = await context.cookies(api)
  assert.ok(cookies.some(cookie => cookie.httpOnly && cookie.value.length > 20), 'The real session must use an HttpOnly cookie.')
  const customerResponse = await context.request.get(`${api}/api/platform/customers`, { maxRedirects: 0 })
  assert.equal(customerResponse.status(), 200)
  const customers = await customerResponse.json()
  assert.ok(customers.length === 1 && customers[0].id === receipt.customerId, 'Customer catalogue must expose only the authenticated workspace.')
  await page.getByRole('button', { name: 'Sign out', exact: true }).first().waitFor()
  assert.equal(await page.getByTestId('customer-support-assistant').count(), 0, 'Unconfigured local Support must not mount a widget or its Supabase-only host.')
  assert.equal(await page.getByTestId('support-dock-controls').count(), 0)
  assert.equal(await page.getByRole('link', { name: 'Talk to Mo', exact: true }).count(), 0, 'An independent installation must not default to a vendor contact card.')
  await page.screenshot({ path: path.join(outputDir, 'customer-console.png'), fullPage: true, animations: 'disabled', caret: 'hide' })
  const catalogueResponse = await context.request.get(`${api}/api/self-hosted/catalogue`, { maxRedirects: 0 })
  assert.equal(catalogueResponse.status(), 200, 'Local workspace owner must read the real self-hosted catalogue.')
  catalogue = await catalogueResponse.json()
  assert.ok(Array.isArray(catalogue.templates) && catalogue.templates.some(item => item.code === 'standard')
    && catalogue.templates.some(item => item.code === 'ai-customer-experience'), 'Local catalogue must contain its standard and customer-experience starting points.')
  assert.ok(Array.isArray(catalogue.targets) && catalogue.targets.some(item => item.environment === 'staging')
    && catalogue.targets.some(item => item.environment === 'production'), 'Local catalogue must expose separate staging/production target identities.')
  const quotaResponse = await context.request.get(`${api}/api/customer-self-service/infrastructure-quota`, { maxRedirects: 0 })
  assert.equal(quotaResponse.status(), 200)
  quota = await quotaResponse.json()
  assert.ok(quota.customerId === receipt.customerId && quota.limit === null && quota.available === null
    && Number.isInteger(quota.used) && quota.used >= 0, 'Real self-hosted quota must explicitly return null/unbounded, not zero or a magic maximum.')
  await page.goto(`${consoleOrigin}/deployments`)
  const allowance = page.getByRole('region', { name: 'Infrastructure allowance', exact: true })
  await allowance.getByText(/^\d+ used · Unlimited$|^\d+ in use · Unlimited$/).waitFor()
  const quotaSummary = allowance.locator('summary')
  if (await quotaSummary.count()) await quotaSummary.click()
  await allowance.getByText(/Actual capacity depends on your server/).waitFor()
  for (const width of [1280, 390]) {
    await viewport(width)
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false, 'The real Brain library must fit the viewport.')
    await page.screenshot({ path: path.join(outputDir, `brain-library-unlimited-${width}.png`), fullPage: true, animations: 'disabled', caret: 'hide' })
  }
  await viewport(1280)
  await page.getByRole('link', { name: /^Create smart brain$/i }).first().click()
  const dialog = page.getByRole('dialog', { name: 'Create smart brain', exact: true })
  await dialog.waitFor()
  const name = dialog.getByRole('textbox', { name: 'Smart Brain name', exact: true })
  const startingPoint = dialog.getByRole('combobox', { name: /^Starting point(?:\s|$)/ })
  await name.fill('Local UI smoke - unsaved')
  await startingPoint.click()
  await page.getByRole('option', { name: 'Start from scratch', exact: true }).waitFor()
  await page.getByRole('option', { name: 'AI Customer Experience', exact: true }).waitFor()
  await page.screenshot({ path: path.join(outputDir, 'local-template-catalogue-1280.png'), fullPage: true, animations: 'disabled', caret: 'hide' })
  await page.getByRole('option', { name: 'Start from scratch', exact: true }).click()
  await page.locator('[role="listbox"]').waitFor({ state: 'hidden' })
  assert.equal(await dialog.getByRole('button', { name: 'Create smart brain', exact: true }).isEnabled(), true)
  if (catalogue.templates.some(item => item.code === 'ai-support-experience')) {
    await startingPoint.click()
    await page.getByRole('option', { name: 'Support knowledge', exact: true }).click()
    await page.locator('[role="listbox"]').waitFor({ state: 'hidden' })
    await dialog.getByRole('alert').filter({ hasText: 'Tickets, human handover and LoomAI Desk are not configured.' }).waitFor()
  }
  await startingPoint.click()
  await page.getByRole('option', { name: 'AI Customer Experience', exact: true }).click()
  await page.locator('[role="listbox"]').waitFor({ state: 'hidden' })
  for (const width of [1280, 390]) {
    await viewport(width)
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false, 'The real Brain creation screen must fit the viewport.')
    assert.equal(await dialog.getByRole('button', { name: 'Create smart brain', exact: true }).isVisible(), true)
    await page.screenshot({ path: path.join(outputDir, `brain-create-unsaved-${width}.png`), fullPage: true, animations: 'disabled', caret: 'hide' })
  }
  await dialog.getByRole('button', { name: 'Cancel', exact: true }).click()
  await dialog.waitFor({ state: 'hidden' })
  assert.equal(unexpectedWrites.length, 0, 'Opening/selecting/cancelling Brain creation must perform no business writes.')
  await viewport(1280)
  await page.goto(`${consoleOrigin}/support`)
  await page.getByRole('alert').filter({ hasText: 'Support is not configured for this installation.' }).waitFor()
  assert.equal(await page.getByTestId('customer-support-assistant').count(), 0)
  assert.equal(await page.getByRole('link', { name: 'Talk to Mo', exact: true }).count(), 0)
  await page.screenshot({ path: path.join(outputDir, 'support-unconfigured-1280.png'), fullPage: true, animations: 'disabled', caret: 'hide' })
  await page.goto(`${consoleOrigin}/deployments`)
  await page.reload()
  requireOwner(await session())
  await page.getByRole('button', { name: 'Sign out', exact: true }).first().waitFor()
  assert.equal(await page.getByText(/Your customer session has expired/).count(), 0)
  assert.equal(failedResponses.some(response => response.status === 401), false, 'The real customer UI must not receive an authentication failure before logout.')
  const logoutResponse = page.waitForResponse(value => new URL(value.url()).pathname === '/api/platform/auth/logout' && value.request().method() === 'POST')
  await page.getByRole('button', { name: 'Sign out', exact: true }).first().click()
  assert.equal((await logoutResponse).status(), 200)
  loggedOut = true
  assert.equal((await session()).authenticated, false)
  assert.equal((await context.request.get(`${api}/api/platform/customers`, { maxRedirects: 0 })).status(), 401)
  assert.equal(authCalls.some(call => /customer-config|customer-onboarding|customer-recovery/.test(call.path)), false,
    'Local login must not initialize hosted identity or recovery.')
  assert.deepEqual(external, [], 'The local login journey must make no external/hosted requests.')
  assert.deepEqual(pageErrors, [], 'The login journey must have no browser exceptions.')
  assert.deepEqual(unexpectedWrites, [], 'This smoke check permits only login/logout mutations.')
  assert.deepEqual(supportCalls, [], 'Unconfigured local Support must make no requests.')
  await writeFile(path.join(outputDir, 'result.private.json'), JSON.stringify({ status: 'PASSED', observedAt: new Date().toISOString(),
    api, consoleOrigin, consoleAssets, identity: 'LOCAL_SESSION', customerScopeMatchesBootstrap: true, externalRequests: 0,
    runtimeApiUrlVerified: true, keyboardLogin: true, refreshedSession: true, logoutVerified: true, widths: [1280, 390, 360],
    catalogueTemplateCodes: catalogue.templates.map(item => item.code), catalogueTargets: catalogue.targets.map(item => ({ id: item.id, environment: item.environment, registered: item.registered })),
    quota: { limit: quota.limit, used: quota.used, available: quota.available }, brainCreateScreenVerified: true, brainCreated: false,
    absentSupportWidgetVerified: true, absentVendorContactVerified: true, apiAuthenticationFailuresBeforeLogout: 0,
    scope: 'Real identity, catalogue, unlimited quota and unsaved Brain creation UI only; not deployment, AI quality, recovery, or Desk qualification.' }, null, 2), { mode: 0o600, flag: 'wx' })
  console.log(`PASS real local sign-in, catalogue, unlimited quota, Brain creation screen, refresh and logout. No Brain created. Private proof: ${outputDir}`)
} catch (error) {
  await page.screenshot({ path: path.join(outputDir, 'failure.png'), fullPage: true }).catch(() => {})
  const layout = await page.evaluate(() => ({ viewportWidth: innerWidth, scrollWidth: document.documentElement.scrollWidth,
    comboboxes: [...document.querySelectorAll('[role="combobox"]')].map(element => ({
      label: element.getAttribute('aria-label'), labelledBy: element.getAttribute('aria-labelledby'),
      labelText: (element.getAttribute('aria-labelledby') ?? '').split(/\s+/).map(id => document.getElementById(id)?.textContent),
      hidden: Boolean(element.closest('[aria-hidden="true"], [inert]')),
    })),
    overflowing: [...document.querySelectorAll('body *')].flatMap(element => {
      const rect = element.getBoundingClientRect()
      return rect.width > 0 && (rect.right > innerWidth + 1 || rect.left < -1)
        ? [{ tag: element.tagName, role: element.getAttribute('role'), className: element.className?.toString(),
          left: rect.left, right: rect.right, width: rect.width }] : []
    }).slice(0, 30) })).catch(() => null)
  await writeFile(path.join(outputDir, 'failure.private.json'), JSON.stringify({ status: 'FAILED', observedAt: new Date().toISOString(),
    message: error.message, location: new URL(page.url()).pathname, external, pageErrors, unexpectedWrites, failedResponses, layout }, null, 2), { mode: 0o600, flag: 'wx' }).catch(() => {})
  throw error
} finally {
  // A failed UI assertion must not leave this test's own newly issued session active.
  if ((loginAttempted || loggedIn) && !loggedOut) {
    const response = await context.request.post(`${api}/api/platform/auth/logout`, { maxRedirects: 0 }).catch(() => null)
    if (!response || response.status() !== 200) console.error('Test-session logout could not be confirmed; inspect the local instance before reusing this session.')
  }
  await context.close()
  await browser.close()
}
