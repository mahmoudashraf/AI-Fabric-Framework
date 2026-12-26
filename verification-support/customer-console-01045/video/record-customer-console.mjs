import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, writeFileSync, existsSync, copyFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { parseArgs } from 'node:util'
import { resolve } from 'node:path'
import { policyCitations } from '../hosted-dealership-workspace-journey.mjs'

const { chromium } = createRequire(new URL('../../../Platfrom/ui/package.json', import.meta.url))('playwright')
const { values: args } = parseArgs({ options: Object.fromEntries(
  ['mode', 'root', 'credentials', 'scope', 'offer', 'fresh-name', 'fresh-slug', 'fresh-deployment', 'fresh-app', 'shopper', 'operator-key']
    .map(name => [name, { type: 'string' }])) })
for (const key of ['mode', 'root', 'credentials', 'scope']) assert.ok(args[key], `Missing --${key}`)
assert.ok(['inspect', 'setup', 'app', 'operations', 'workspace', 'cleanup', 'cleanup-remaining', 'archive-recording'].includes(args.mode))
process.umask(0o077)
const root = resolve(args.root)
mkdirSync(root, { recursive: true, mode: 0o700 })
const scope = JSON.parse(readFileSync(args.scope, 'utf8'))
const owner = JSON.parse(readFileSync(args.credentials, 'utf8'))
const api = 'https://api.loomai.pro', base = 'https://console.loomai.pro'
const target = 'dtp-coolify-staging-behavior'
const offer = args.offer || 'offer-dealership-01045-c2e886f80-20261024'
const stamp = `${args.mode}-${Date.now()}`
const report = { mode: args.mode, startedAt: new Date().toISOString(), chapters: [], commands: [], errors: [], blocked: [], status: 'RECORDING' }
const save = (name, value) => writeFileSync(`${root}/${name}.json`, JSON.stringify(value, null, 2) + '\n', { flag: 'wx', mode: 0o600 })
const browser = await chromium.launch()
let context, page, video, started, phase = 'sign-in-off-camera'
let manifest, bootstrap, expectedQuery, operatorExpected, handoverPath, handoverExpected = false, queryCount = 0
const get = async path => {
  const response = await context.request.get(api + path)
  assert.equal(response.status(), 200, path)
  return response.json()
}
const hold = async (ms = 3500) => page.waitForTimeout(ms)
const chapter = async (title, detail, ms = 4000) => {
  report.chapters.push({ seconds: (Date.now() - started) / 1000, title, detail })
  phase = title
  await hold(ms)
}
const click = async locator => {
  await locator.scrollIntoViewIfNeeded()
  const box = await locator.boundingBox()
  assert.ok(box, 'Visible UI control required')
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, { steps: 20 })
  await hold(750)
  await locator.click()
  await hold(900)
}
const fill = async (locator, value) => {
  await click(locator)
  await locator.fill('')
  await locator.pressSequentially(value, { delay: 35 })
  await hold(800)
}
const goto = async path => {
  await page.goto(base + path, { waitUntil: 'networkidle' })
  await hold(1200)
}
const allowCommand = request => {
  const url = new URL(request.url())
  if (['GET', 'HEAD', 'OPTIONS'].includes(request.method())) return true
  if (args.mode === 'workspace' && url.origin !== api) {
    assert.equal(request.method(), 'POST')
    const body = request.postDataJSON()
    if (manifest && url.origin === new URL(manifest.connection.runtimeBaseUrl).origin) {
      if (typeof body?.query === 'string') {
        assert.equal(body.query, expectedQuery); assert.ok(++queryCount <= 6)
        assert.ok(!body.confirmed && !body.confirmation); expectedQuery = null
        return true
      }
      const authRoutes = [manifest.connection.anonymousBootstrap?.url, manifest.connection.anonymousBootstrap?.renewUrl,
        manifest.connection.credentialBroker?.url, manifest.connection.routes?.suggestionsUrl]
        .filter(Boolean).map(path => new URL(path, manifest.connection.runtimeBaseUrl).href)
      if (authRoutes.includes(url.href)) return true
      if (handoverExpected && url.pathname === handoverPath) {
        assert.equal(body.continueAnonymously, true); handoverExpected = false; return true
      }
    }
    if (bootstrap && url.origin === new URL(bootstrap.authentication.configuration.projectUrl).origin
      && url.pathname === '/auth/v1/token' && url.searchParams.get('grant_type') === 'password') return true
    if (url.origin === scope.inboxUrl && operatorExpected === url.pathname) {
      assert.ok(body.idempotencyKey); operatorExpected = null; return true
    }
    return false
  }
  if (url.origin !== api) return false
  if (['/api/platform/auth/login', '/api/platform/auth/logout', '/api/platform/preferences'].includes(url.pathname)) return true
  if (['setup', 'app'].includes(args.mode)
    && url.pathname === `/api/customer-self-service/catalogue/${offer}/targets/${target}/placement-evidence`) return true
  const body = request.postDataJSON()
  if (args.mode === 'setup' && request.method() === 'POST'
    && url.pathname === `/api/customer-self-service/catalogue/${offer}/deployments`) {
    return body.name === args['fresh-name'] && body.targetProfileId === target && body.aiStateStorageMode === 'MANAGED_POSTGRES'
  }
  if (args.mode === 'app' && request.method() === 'POST'
    && url.pathname === `/api/customer-self-service/catalogue/${offer}/deployments/${args['fresh-deployment']}/staging-consumer-assignments`) {
    return body.consumerId === args['fresh-slug'] + '-assignment' && !body.releaseId
  }
  if (args.mode === 'app' && request.method() === 'POST'
    && url.pathname === `/api/platform/customers/${scope.customerId}/ai-workspace-installations`) {
    return body.consumerId === args['fresh-slug'] + '-assignment' && body.appSlug === args['fresh-slug']
  }
  if (args.mode === 'cleanup' && request.method() === 'DELETE'
    && url.pathname === `/api/platform/customers/${scope.customerId}/ai-workspace-installations/${args['fresh-app']}`) return true
  return false
}

try {
  const login = await browser.newContext({ viewport: { width: 1600, height: 960 } })
  const loginPage = await login.newPage()
  await loginPage.goto(base + '/home', { waitUntil: 'networkidle' })
  await loginPage.getByLabel('Email', { exact: true }).fill(owner.email)
  await loginPage.getByLabel('Password', { exact: true }).fill(owner.password)
  await loginPage.getByRole('button', { name: 'Sign in', exact: true }).click()
  await loginPage.getByRole('heading', { name: 'Your products', exact: true }).waitFor()
  const storageState = await login.storageState()
  await login.close()
  context = await browser.newContext({ viewport: { width: 1600, height: 960 }, colorScheme: 'light',
    locale: 'en-GB', storageState, serviceWorkers: 'block', recordVideo: args.mode === 'inspect' || args.mode.startsWith('cleanup') || args.mode === 'archive-recording'
      ? undefined : { dir: `${root}/raw`, size: { width: 1600, height: 960 } } })
  await context.addInitScript(() => {
    document.addEventListener('DOMContentLoaded', () => {
      const style = document.createElement('style')
      style.textContent = `input[type=password], #operator-key, #auth-email { -webkit-text-security: disc !important; }
        #demo-pointer { position:fixed;z-index:2147483647;width:20px;height:20px;border-radius:50%;border:2px solid #fff;
        background:#1766edb3;box-shadow:0 0 0 6px #1766ed25;pointer-events:none;transform:translate(-50%,-50%);display:none; }
        #demo-pointer[data-down] { background:#e26d29;box-shadow:0 0 0 10px #e26d2933; }`
      const pointer = document.createElement('div'); pointer.id = 'demo-pointer'
      document.head.append(style); document.body.append(pointer)
      document.addEventListener('mousemove', event => { pointer.style.display = 'block'; pointer.style.left = event.clientX + 'px'; pointer.style.top = event.clientY + 'px' })
      document.addEventListener('mousedown', () => { pointer.dataset.down = 'true' })
      document.addEventListener('mouseup', () => { setTimeout(() => { delete pointer.dataset.down }, 250) })
    })
  })
  await context.route('**/*', route => {
    const request = route.request()
    try {
      assert.ok(allowCommand(request))
      if (!['GET', 'HEAD', 'OPTIONS'].includes(request.method())) report.commands.push({ method: request.method(), path: new URL(request.url()).pathname })
      return route.continue()
    } catch {
      report.blocked.push({ method: request.method(), path: new URL(request.url()).pathname })
      return route.abort('blockedbyclient')
    }
  })
  page = await context.newPage(); started = Date.now(); video = page.video()
  page.setDefaultTimeout(45000)
  page.on('pageerror', error => report.errors.push(error.message))
  const before = await get(`/api/platform/customers/${scope.customerId}/ai-workspace-installations/${scope.installationId}`)
  assert.equal(before.deploymentId, scope.deploymentId); assert.equal(before.releaseId, scope.releaseId)
  assert.equal(before.status, 'ACTIVE')

  if (args.mode === 'inspect') {
    await goto('/home')
    report.home = await page.locator('main').innerText()
    report.releases = (await get(`/api/deployments/${scope.deploymentId}/releases`))
      .map(({ id, status, targetProfileId, verificationStatus, provisioningStatus }) => ({ id, status, targetProfileId, verificationStatus, provisioningStatus }))
    await page.screenshot({ path: `${root}/${stamp}.png` })
  }
  if (args.mode === 'setup') {
    assert.ok(args['fresh-name'] && args['fresh-slug'])
    assert.ok(!existsSync(`${root}/create.intent.json`), 'Inspect an existing creation instead of replaying it')
    await goto('/home')
    await chapter('01  Start with a product', 'The customer console starts with products and apps, not infrastructure.')
    const product = page.getByRole('region', { name: 'Dealership AI product', exact: true })
    await click(product.getByRole('button', { name: 'Start another setup', exact: true }))
    const links = product.getByRole('link', { name: 'Open setup', exact: true })
    let link
    for (let i = 0; i < await links.count(); i++) {
      if (new URL(await links.nth(i).getAttribute('href'), base).searchParams.get('offerId') === offer) link = links.nth(i)
    }
    assert.ok(link, 'Exact reviewed offer required')
    await click(link)
    await page.getByRole('heading', { name: 'Create from a reviewed offer', exact: true }).waitFor()
    await chapter('Choose the dealership template', 'A reviewed template supplies the experience, integration slots and deployment defaults.')
    await fill(page.getByLabel('Deployment name', { exact: true }), args['fresh-name'])
    await click(page.getByRole('combobox', { name: /^AI-state storage/ }))
    await click(page.getByRole('option', { name: 'Managed AI-state PostgreSQL', exact: true }))
    await chapter('Keep customer systems external', 'This optional database stores AI state only. Inventory and business actions stay in connected systems.')
    const placement = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/placement-evidence'))
    await click(page.getByRole('button', { name: 'Verify placement', exact: true }))
    assert.equal((await placement).status(), 200)
    await page.getByText('Placement verified for customer staging.', { exact: true }).waitFor()
    save('create.intent', { at: new Date().toISOString(), name: args['fresh-name'], offer, target, configurationOnly: true })
    const created = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === `/api/customer-self-service/catalogue/${offer}/deployments`)
    await click(page.getByRole('button', { name: 'Create staging deployment', exact: true }))
    const response = await created, body = await response.json()
    save('create.response.private', { status: response.status(), body })
    assert.ok(response.ok()); assert.equal(body.creationStatus, 'CONFIGURATION_ONLY')
    report.freshDeploymentId = body.deploymentId
    await page.waitForLoadState('networkidle')
    await chapter('Fresh deployment configuration created', 'This is a real new draft. No runtime or business database has been provisioned yet.', 6000)
    await page.screenshot({ path: `${root}/fresh-configuration.png` })
    await goto(`/deployments?view=setup&step=configure&deploymentId=${body.deploymentId}`)
    await chapter('02  Configure the deployment', 'Connect the approved stock source, business actions, document storage and workspace assignment.', 5000)
    report.setupText = await page.locator('main').innerText()
  }
  if (args.mode === 'app') {
    assert.ok(args['fresh-deployment'] && args['fresh-slug'])
    const dep = args['fresh-deployment'], consumer = args['fresh-slug'] + '-assignment'
    assert.ok(!existsSync(`${root}/assignment.intent.json`) && !existsSync(`${root}/app.intent.json`), 'Do not replay creation')
    await goto(`/deployments?view=setup&step=configure&deploymentId=${dep}`)
    await page.getByRole('heading', { name: 'Engage assignment', exact: true }).waitFor()
    await chapter('03  Create the app assignment', 'The assignment is the stable connection between an Engage app and its chosen deployment.')
    if (!await page.getByLabel('Assignment ID', { exact: true }).isVisible()) {
      await click(page.getByRole('combobox', { name: /^Customer app assignment/ }))
      await click(page.getByRole('option', { name: 'Create new assignment', exact: true }))
    }
    await fill(page.getByLabel('Assignment ID', { exact: true }), consumer)
    await fill(page.getByLabel('Display name', { exact: true }), 'Northfield recording workspace')
    save('assignment.intent', { at: new Date().toISOString(), dep, consumer, releaseActivation: false })
    const pending = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/staging-consumer-assignments'))
    await click(page.getByRole('button', { name: 'Create staging assignment', exact: true }))
    const response = await pending, body = await response.json()
    save('assignment.response.private', { status: response.status(), body })
    assert.ok(response.ok()); assert.equal(body.boundDeploymentId, dep); assert.equal(body.boundReleaseId, null)
    await chapter('Assignment saved without activating traffic', 'The app can be prepared before a verified staging release is ready.')
    await click(page.getByRole('link', { name: 'Manage Engage apps for this assignment', exact: true }))
    const leave = page.getByRole('dialog', { name: 'Leave deployment setup?', exact: true })
    if (await leave.isVisible()) await click(leave.getByRole('button', { name: 'Leave setup', exact: true }))
    await click(page.getByRole('button', { name: 'Create AI App', exact: true }))
    const dialog = page.getByRole('dialog', { name: 'Create AI App', exact: true })
    await fill(dialog.getByLabel('Workspace name', { exact: true }), 'Northfield Recording Workspace')
    await fill(dialog.getByLabel('App slug', { exact: true }), args['fresh-slug'])
    await chapter('Brand an Engage app', 'Choose the app name and address. The dealership experience pack provides reusable tools and presentation.', 6000)
    const button = dialog.getByRole('button', { name: 'Save draft', exact: true })
    await button.click({ trial: true })
    save('app.intent', { at: new Date().toISOString(), dep, consumer, slug: args['fresh-slug'], draftOnly: true })
    const appPending = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/ai-workspace-installations'))
    await click(button)
    const appResponse = await appPending, app = await appResponse.json()
    save('app.response.private', { status: appResponse.status(), body: app })
    assert.ok(appResponse.ok()); assert.equal(app.status, 'DRAFT'); report.freshAppId = app.installationId
    await dialog.waitFor({ state: 'hidden' })
    await chapter('New app draft saved', 'This new draft is real. The next chapters use the existing verified canary, without rebuilding it.', 7000)
  }
  if (args.mode === 'operations') {
    const dep = scope.deploymentId, release = scope.releaseId
    const releases = await get(`/api/deployments/${dep}/releases`)
    assert.ok(releases.some(r => r.targetProfileId === target && r.status === 'APPLIED_VERIFIED'))
    assert.ok(releases.some(r => r.id === release && r.status === 'APPLIED_VERIFIED'))
    await goto(`/deployments?resourceKind=deployment&resourceId=${dep}&deploymentId=${dep}`)
    await chapter('04  Continue with the verified live canary', 'From here, we inspect the existing deployment. No new deployment or promotion is being claimed.', 6000)
    const panel = page.getByRole('complementary').first()
    await chapter('Deployment at a glance', 'The resource inspector keeps critical status, warnings and next steps close to the deployment.', 5000)
    const tasks = page.getByRole('region', { name: 'Product setup and operations', exact: true })
    await click(tasks.getByRole('link', { name: 'Test in customer staging', exact: true }))
    await page.getByRole('heading', { name: 'Staging release', exact: true }).waitFor()
    await page.getByRole('heading', { name: 'Staging release', exact: true }).scrollIntoViewIfNeeded()
    await chapter('Verified customer staging', 'The saved immutable version has an APPLIED_VERIFIED staging release. Verification is read here, not rerun.', 7000)
    await page.screenshot({ path: `${root}/verified-staging.png` })
    await goto(`/document-knowledge?deploymentId=${dep}&releaseId=${release}`)
    await page.getByRole('heading', { name: 'Knowledge & data', exact: true }).waitFor()
    await chapter('05  Approved dealership knowledge', 'Three policies are independently indexed from customer-owned storage for this production release.', 6000)
    const sources = await get(`/api/deployments/${dep}/targets/dtp-coolify-production-behavior/releases/${release}/document-knowledge/sources`)
    assert.equal(sources.filter(source => source.status === 'ACTIVE').length, 3)
    await click(page.getByRole('button').filter({ hasText: sources[0].displayName }).first())
    await chapter('Inspect a document', 'See the active revision and status. Reading this view does not reindex or copy staging records.', 5000)
    await goto(`/integrations?deploymentId=${dep}&releaseId=${release}`)
    await page.getByRole('heading', { name: 'Connections', exact: true }).waitFor()
    await chapter('Live inventory through an integration', 'The AutoTrader simulator is external to this AI deployment. Synchronization keeps the derived index current.', 7000)
    await goto(`/human-support?deploymentId=${dep}&releaseId=${release}`)
    await page.getByRole('heading', { name: 'Human support', exact: true }).waitFor()
    await chapter('Human handover is part of the experience', 'The runtime and Inbox connector are enabled. Operator credentials are never shown in this recording.', 6000)
    await goto(`/deployments?view=setup&step=production&deploymentId=${dep}`)
    await page.getByRole('heading', { name: 'Production promotion', exact: true }).waitFor()
    await page.getByRole('heading', { name: 'Production promotion', exact: true }).scrollIntoViewIfNeeded()
    await chapter('06  Review go-live', 'Production was separately provisioned and verified from the same version. Staging vectors and conversations were not transferred.', 7000)
    await chapter('Readiness checks are time-limited', 'Expired admission or verification evidence is shown honestly. This recording does not renew approvals or rerun promotion.', 7000)
    report.promotionText = await page.locator('main').innerText()
    await page.screenshot({ path: `${root}/verified-production.png` })
    await goto(`/ai-workspaces?deploymentId=${dep}`)
    await page.getByRole('heading', { name: 'Engage apps', exact: true }).waitFor()
    await chapter('One app address, verified production assignment', 'The existing Northfield app now targets its verified production release. Promotion does not change the public app URL.', 6000)
    const liveApp = page.getByRole('button').filter({ hasText: before.displayName }).first()
    if (await liveApp.count() && await liveApp.isVisible()) await click(liveApp)
    await hold(5000)
    await goto('/home')
    await click(page.getByRole('combobox', { name: 'Customer color theme', exact: true }))
    await click(page.getByRole('option', { name: 'Dark', exact: true }))
    await chapter('A focused console, with more detail when needed', 'The same customer account can open configuration and advanced detail without becoming a staff account.', 5000)
    await click(page.getByRole('combobox', { name: 'Customer color theme', exact: true }))
    await click(page.getByRole('option', { name: 'Light', exact: true }))
  }
  if (args.mode === 'workspace') {
    assert.ok(args.shopper && args['operator-key'])
    const shopper = JSON.parse(readFileSync(args.shopper, 'utf8'))
    const operator = JSON.parse(readFileSync(args['operator-key'], 'utf8'))
    assert.equal(operator.deploymentId, scope.deploymentId); assert.equal(operator.releaseId, scope.releaseId)
    page.on('response', async response => {
      const path = new URL(response.url()).pathname
      if (path === '/api/public/ai-workspace/apps/bootstrap' && response.ok()) bootstrap = await response.json()
      if (path === `/api/public/ai-workspace/installations/${scope.installationId}/manifest` && response.ok()) manifest = await response.json()
    })
    await page.goto(scope.appUrl, { waitUntil: 'domcontentloaded' })
    await page.locator('textarea').first().waitFor()
    assert.ok(manifest && bootstrap); assert.equal(manifest.assignmentRevision, scope.assignmentRevision)
    await chapter('07  Use the live AI workspace', 'This is the real production Engage app, using its assigned deployment and current indexed evidence.', 6000)
    const send = async (query, label) => {
      expectedQuery = query
      const pending = page.waitForResponse(response => response.request().method() === 'POST'
        && response.request().postDataJSON()?.query === query, { timeout: 180000 })
      await fill(page.locator('textarea').first(), query)
      await page.locator('textarea').first().press('Enter')
      const response = await pending, body = await response.json()
      save(`${stamp}-${label}.private`, { status: response.status(), body })
      assert.ok(!expectedQuery); assert.ok(response.status() < 500); assert.notEqual(body.success, false)
      return body
    }
    const stock = await send('Which electric family cars under GBP 40,000 are in the current dealership stock? Show the matching vehicles. This is read-only.', 'stock')
    assert.equal(stock.success, true)
    await page.locator('loomai-dealership-inventory article.vehicle-card').first().waitFor()
    await chapter('Search current inventory in natural language', 'The answer and vehicle cards come from the live deployment, not a recording fixture.', 7000)
    const card = page.locator('loomai-dealership-inventory article.vehicle-card').first()
    await click(card.getByRole('button', { name: 'Keep in context', exact: true }))
    await chapter('Keep a vehicle in context', 'Selections and attachments remain available across the conversation.', 4500)
    const policy = await send('What are the approved dealership delivery and warranty policies? Cite the indexed dealership policy documents. This is read-only.', 'policy')
    assert.equal(policy.success, true); report.policyCitations = policyCitations(policy, scope.sourceIds)
    await chapter('Ground answers in approved policies', 'The response cites registered dealership documents, independently indexed for production.', 8500)
    const messagesBefore = await page.locator('[data-message-id]').count()
    await page.reload({ waitUntil: 'domcontentloaded' })
    await page.locator('[data-message-id]').nth(messagesBefore - 1).waitFor()
    await chapter('Refresh without losing the conversation', 'The conversation and context are restored. Refreshing does not resubmit the last question.', 5000)
    await click(page.getByRole('button', { name: 'Sign in', exact: true }))
    await page.getByLabel('Email', { exact: true }).fill(shopper.email)
    await page.getByLabel('Password', { exact: true }).fill(shopper.password)
    await chapter('Sign in when protected capabilities need it', 'This is real customer authentication. Credentials are masked; sign-in does not replay an action.', 4500)
    await click(page.locator('#password-sign-in'))
    await page.waitForFunction(() => window.LoomAIWorkspaceHost?.identity?.status === 'authenticated', null, { timeout: 60000 })
    await page.locator('textarea').first().waitFor()
    const signed = await send('Please summarise the approved dealership delivery policy, using the indexed documents. This is read-only.', 'signed-policy')
    assert.equal(signed.success, true); assert.notEqual(signed.conversationId, policy.conversationId)
    await chapter('Authenticated conversation, isolated from anonymous chat', 'The signed-in user receives a separate conversation. No lead or test-drive request is submitted.', 6000)
    await click(page.getByRole('button', { name: 'Talk to a person', exact: true }).first())
    const dialog = page.getByRole('dialog', { name: 'Talk to a person', exact: true })
    await chapter('08  Move to human support', 'The user explicitly requests a human. Optional intake can be supplied or skipped.', 4500)
    handoverExpected = true
    handoverPath = new URL(manifest.connection.routes.handoverRequestUrlTemplate.replace('{conversationId}', encodeURIComponent(signed.conversationId)), manifest.connection.runtimeBaseUrl).pathname
    const handover = page.waitForResponse(response => response.request().method() === 'POST'
      && new URL(response.url()).pathname === handoverPath && response.request().postDataJSON()?.continueAnonymously === true)
    await click(dialog.getByRole('button', { name: 'Continue anonymously', exact: true }))
    const admitted = await handover, body = await admitted.json()
    assert.equal(admitted.status(), 202); assert.equal(body.conversation.controlState, 'HUMAN_PENDING')
    report.handoverId = body.conversation.handoverId; report.handoverNeedsReturn = true
    save(`${stamp}-handover.private`, body)
    const close = page.getByRole('button', { name: 'Close human support panel', exact: true })
    if (await close.isVisible()) await click(close)
    const humanText = 'Hello, could a person help me understand the delivery arrangements? This is a demonstration conversation.'
    const human = await send(humanText, 'human-message')
    assert.equal(human.type, 'HUMAN_MESSAGE_ACCEPTED')
    await chapter('Messages now go to the human', 'The user message is accepted for the operator. The AI does not answer while human control is active.', 5000)
    await page.goto(scope.inboxUrl, { waitUntil: 'domcontentloaded' })
    await page.getByLabel('Operator API key', { exact: true }).fill(operator.apiKey)
    await click(page.getByRole('button', { name: 'Open inbox', exact: true }))
    await chapter('The operator opens the Basic Inbox', 'This is a separate operator view connected to the same handover. The operator key remains masked.', 4500)
    let queue = []
    for (let i = 0; i < 15; i++) {
      const pending = page.waitForResponse(response => response.request().method() === 'GET'
        && new URL(response.url()).pathname === '/api/operator/conversations')
      await click(page.locator('#refresh'))
      const response = await pending; assert.ok(response.ok()); queue = await response.json()
      if (queue.some(item => item.handoverId === report.handoverId)) break
      await hold(1000)
    }
    const index = queue.findIndex(item => item.handoverId === report.handoverId); assert.ok(index >= 0)
    await click(page.locator('#queue .queue-item').nth(index))
    const command = async (suffix, locator) => {
      operatorExpected = `/api/operator/conversations/${encodeURIComponent(report.handoverId)}/${suffix}`
      const expected = operatorExpected
      const waited = page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === expected)
      await click(locator)
      const response = await waited; assert.ok(response.ok()); assert.equal((await response.json()).accepted, true)
    }
    await command('claim', page.locator('#claim'))
    await page.waitForFunction(() => !document.querySelector('#reply').disabled)
    await page.getByText(humanText, { exact: true }).waitFor()
    await chapter('The operator claims the conversation', 'The operator can read the conversation and respond through the Inbox.', 5000)
    const reply = 'Hi, I am the dealership support adviser. I can help with delivery arrangements. I will return you to the AI assistant for the published policy details.'
    await fill(page.locator('#reply'), reply)
    await command('messages', page.locator('#reply-form button[type=submit]'))
    await chapter('Send a real human reply', 'The reply is delivered to the customer conversation asynchronously.', 4500)
    await command('return-to-ai', page.locator('#return-ai'))
    report.handoverNeedsReturn = false
    await chapter('Explicitly return control to AI', 'Only the authorized transition resumes AI replies. The conversation is not reset.', 4500)
    await page.goto(scope.appUrl, { waitUntil: 'domcontentloaded' })
    await page.getByText(reply, { exact: true }).first().waitFor()
    await chapter('The customer receives the operator reply', 'The human reply remains in the same signed-in conversation.', 6500)
    const resumed = await send('What is the approved warranty policy? Please cite the indexed dealership document. This is read-only.', 'resumed-policy')
    assert.equal(resumed.success, true); assert.equal(resumed.conversationId, signed.conversationId)
    report.resumedPolicyCitations = policyCitations(resumed, scope.sourceIds)
    await chapter('09  Continue with AI, in the same conversation', 'Live inventory, indexed knowledge, authentication and human support work together in one workspace.', 9000)
    await page.screenshot({ path: `${root}/workspace-complete.png` })
  }
  if (args.mode.startsWith('cleanup')) {
    assert.ok(args['fresh-deployment'] && args['fresh-app'])
    assert.notEqual(args['fresh-deployment'], scope.deploymentId)
    assert.notEqual(args['fresh-app'], scope.installationId)
    assert.equal((await get(`/api/deployments/${args['fresh-deployment']}/releases`)).length, 0)
    const dep = args['fresh-deployment'], appPath = `/api/platform/customers/${scope.customerId}/ai-workspace-installations/${args['fresh-app']}`
    const prior = args.mode === 'cleanup-remaining'
      ? JSON.parse(readFileSync(`${root}/cleanup-before.private.json`, 'utf8')) : null
    if (prior) {
      assert.equal(JSON.parse(readFileSync(`${root}/cleanup-app.response.private.json`, 'utf8')).status, 204)
      const rejected = JSON.parse(readFileSync(`${root}/cleanup-assignment.response.private.json`, 'utf8'))
      assert.equal(rejected.status, 409); assert.equal(JSON.parse(rejected.text).message, 'Unbind the consumer before deleting it.')
      assert.equal((await context.request.get(api + appPath)).status(), 404)
    }
    const draftApp = prior?.draftApp ?? await get(appPath)
    assert.equal(draftApp.status, 'DRAFT'); assert.equal(draftApp.deploymentId, dep); assert.equal(draftApp.releaseId, null)
    const consumers = await get(`/api/platform/customers/${scope.customerId}/consumers`)
    const consumer = consumers.find(item => item.consumerId === draftApp.consumerId)
    assert.equal(consumer.boundDeploymentId, dep); assert.equal(consumer.boundReleaseId, null)
    if (prior) assert.deepEqual(consumer, prior.consumer)
    else save('cleanup-before.private', { draftApp, consumer })
    const effect = async (name, method, path, expected, body) => {
      assert.ok(!existsSync(`${root}/cleanup-${name}.intent.json`), 'Reconcile cleanup receipt before retrying')
      save(`cleanup-${name}.intent`, { at: new Date().toISOString(), method, path, reason: 'Unused recording-only draft; zero releases' })
      const response = await context.request.fetch(api + path, { method, headers: { Origin: base, 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() }, ...(body ? { data: body } : {}) })
      const text = await response.text()
      save(`cleanup-${name}.response.private`, { status: response.status(), text })
      assert.equal(response.status(), expected, name)
      report.commands.push({ method, path, status: response.status() })
    }
    if (!prior) await effect('app', 'DELETE', appPath, 204)
    const consumerPath = `/api/platform/customers/${scope.customerId}/consumers/${encodeURIComponent(consumer.consumerId)}`
    await effect('unbind', 'PUT', consumerPath + '/binding', 200, { deploymentId: null, releaseId: null,
      targetProfileId: null, reason: 'Unused recording-only draft; zero releases', expectedBindingRevision: consumer.bindingRevision, operationKey: crypto.randomUUID() })
    await effect(prior ? 'assignment-after-unbind' : 'assignment', 'DELETE', consumerPath, 204)
    await effect('deployment', 'POST', `/api/deployments/${dep}/archive`, 200)
    assert.equal((await context.request.get(api + appPath)).status(), 404)
    const portfolio = await get('/api/customer-self-service/deployments')
    report.freshDraftStatus = portfolio.find(item => item.deploymentId === dep)?.status ?? 'No longer active in portfolio'
  }
  if (args.mode === 'archive-recording') {
    const dep = args['fresh-deployment']
    assert.ok(dep && args['fresh-app']); assert.notEqual(dep, scope.deploymentId)
    const created = JSON.parse(readFileSync(`${root}/create.response.private.json`, 'utf8'))
    assert.equal(created.body.deploymentId, dep); assert.equal(created.body.creationStatus, 'CONFIGURATION_ONLY')
    assert.equal((await get(`/api/deployments/${dep}/releases`)).length, 0)
    assert.equal(JSON.parse(readFileSync(`${root}/cleanup-app.response.private.json`, 'utf8')).status, 204)
    assert.equal((await context.request.get(api + `/api/platform/customers/${scope.customerId}/ai-workspace-installations/${args['fresh-app']}`)).status(), 404)
    const consumers = await get(`/api/platform/customers/${scope.customerId}/consumers`)
    const assignment = consumers.find(item => item.consumerId === args['fresh-slug'] + '-assignment')
    assert.equal(assignment.boundDeploymentId, dep); assert.equal(assignment.boundReleaseId, null)
    save('archive-recording.intent', { at: new Date().toISOString(), dep, zeroReleases: true, appDeleted: true,
      assignmentRetained: 'Configuration-only; normal reviewed-offer unbinding is lifecycle-restricted. No override.' })
    const response = await context.request.post(api + `/api/deployments/${dep}/archive`, { headers: { Origin: base, 'Content-Type': 'application/json' } })
    const body = await response.json()
    save('archive-recording.response.private', { status: response.status(), body })
    assert.equal(response.status(), 200); assert.equal(body.status, 'ARCHIVED')
    report.archivedDeploymentId = dep; report.unactivatedAssignmentRetained = true
  }
  const after = await get(`/api/platform/customers/${scope.customerId}/ai-workspace-installations/${scope.installationId}`)
  for (const key of ['installationId', 'deploymentId', 'releaseId', 'assignmentRevision', 'status', 'appUrl', 'rowVersion']) assert.equal(after[key], before[key], `Existing live app changed: ${key}`)
  assert.deepEqual(report.blocked, []); assert.deepEqual(report.errors, [])
  report.status = 'PASS'
} catch (error) {
  report.status = 'STOPPED'; report.failure = { phase, message: error.message }
  await page?.screenshot({ path: `${root}/${stamp}-stopped.png` }).catch(() => {})
  process.exitCode = 1
} finally {
  if (page && !page.isClosed()) await page.close()
  if (context) await context.close()
  if (video) {
    const path = await video.path()
    report.video = `${root}/${stamp}.webm`
    copyFileSync(path, report.video)
  }
  await browser.close()
  report.finishedAt = new Date().toISOString()
  save(stamp + '.actual', report)
  console.log(JSON.stringify({ status: report.status, mode: args.mode, freshDeploymentId: report.freshDeploymentId,
    freshAppId: report.freshAppId, failure: report.failure, report: `${root}/${stamp}.actual.json`, video: report.video }))
}
