import { createServer } from 'node:http'
import { mkdtemp, mkdir, readFile, copyFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'

const scriptDir = dirname(fileURLToPath(import.meta.url))
const repoRoot = resolve(scriptDir, '../../..')
const widgetAsset = resolve(repoRoot, 'max-mode-widget/dist/max-mode-widget.iife.js')
const outputPath = resolve(
  process.argv[2] || resolve(repoRoot, 'Final_Documentation/Demo_Videos/LOOMAI_CONVERSATION_HANDOVER_DETAILED_DEMO.mp4'),
)
const sourcePath = outputPath.replace(/\.mp4$/i, '.webm')
const evidenceDir = outputPath.replace(/\.mp4$/i, '-evidence')
const operatorKey = process.env.BASIC_INBOX_OPERATOR_KEY?.trim()

const runtimeBaseUrl = process.env.HANDOVER_RUNTIME_BASE_URL?.trim()
  || 'https://brain.example.invalid'
const inboxBaseUrl = process.env.HANDOVER_INBOX_BASE_URL?.trim()
  || 'https://northfield-basic-inbox.46.224.145.148.sslip.io'
const port = Number(process.env.HANDOVER_DEMO_PORT || 5173)

if (!operatorKey) {
  throw new Error('BASIC_INBOX_OPERATOR_KEY is required. Pass the deployment-scoped operator key through the environment.')
}

await readFile(widgetAsset)
await mkdir(dirname(outputPath), { recursive: true })
await rm(evidenceDir, { recursive: true, force: true })
await mkdir(evidenceDir, { recursive: true })
const recordingDir = await mkdtemp(join(tmpdir(), 'loomai-handover-video-'))

const server = createServer(async (request, response) => {
  const url = new URL(request.url || '/', `http://127.0.0.1:${port}`)
  if (url.pathname === '/widget.js') {
    response.writeHead(200, { 'Content-Type': 'text/javascript; charset=utf-8', 'Cache-Control': 'no-store' })
    response.end(await readFile(widgetAsset))
    return
  }
  if (url.pathname === '/customer.html') {
    response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' })
    response.end(customerPage(runtimeBaseUrl))
    return
  }
  if (url.pathname === '/favicon.ico') {
    response.writeHead(204)
    response.end()
    return
  }
  response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' })
  response.end(demoShell(inboxBaseUrl))
})

await new Promise((resolvePromise, reject) => {
  server.once('error', reject)
  server.listen(port, '127.0.0.1', resolvePromise)
})

let browser
let context
let page
let videoPath
let createdHandoverId
let handoverReturnedToAi = false
try {
  browser = await chromium.launch({ headless: true })
  context = await browser.newContext({
    viewport: { width: 1920, height: 1080 },
    recordVideo: { dir: recordingDir, size: { width: 1920, height: 1080 } },
    colorScheme: 'light',
    locale: 'en-GB',
  })
  page = await context.newPage()
  const pageErrors = []
  page.on('pageerror', (error) => pageErrors.push(error.message))

  await page.goto(`http://localhost:${port}`, { waitUntil: 'networkidle' })

  const customer = page.frame({ name: 'customer' })
  const operator = page.frame({ name: 'operator' })
  if (!customer || !operator) throw new Error('Demo frames did not initialize.')

  await customer.waitForFunction(() => Boolean(window.MaxMode?.open), null, { timeout: 30_000 })
  await customer.evaluate(() => window.MaxMode.open())
  await customer.getByRole('button', { name: 'Talk to a person' }).first().waitFor({ timeout: 30_000 })

  await operator.evaluate((key) => {
    sessionStorage.setItem('loomai-inbox-key', key)
    location.reload()
  }, operatorKey)
  await operator.getByText('Queue', { exact: true }).waitFor({ timeout: 30_000 })
  await operator.addStyleTag({ content: '[hidden] { display: none !important; }' })
  await operator.evaluate(() => window.scrollTo(0, 0))
  const queueBefore = await listOperatorQueue(operator)
  const existingHandoverIds = new Set(queueBefore.map((item) => item.handoverId))

  await page.evaluate(() => window.startDemo())
  await page.evaluate(() => window.demoStage(
    'Conversation Handover: AI to human and back',
    'A live anonymous customer session and the built-in LoomAI Inbox are shown together throughout the same durable conversation.',
    'split customer-focus',
  ))
  await page.waitForTimeout(4200)
  await page.screenshot({ path: join(evidenceDir, '01-side-by-side-ready.png') })

  await page.evaluate(() => window.demoStage(
    '1. The customer asks AI for a human',
    'The live model selects the governed request_conversation_handover action. The Workspace does not infer ownership changes from keywords.',
    'split customer-focus',
  ))
  const aiComposer = customer.getByPlaceholder('Ask me anything...')
  await pointAt(page, aiComposer, 'Customer asks the AI')
  await aiComposer.pressSequentially(
    'I need help with my account. Please transfer this conversation to a human support person.',
    { delay: 24 },
  )
  await page.waitForTimeout(650)
  await pulseAt(page, aiComposer, 'Send to the live AI')
  const handoverResponsePromise = page.waitForResponse((response) => (
    response.request().method() === 'POST'
      && /\/api\/chat\/me\/conversations\/[^/]+\/messages$/.test(new URL(response.url()).pathname)
  ), { timeout: 60_000 })
  await aiComposer.press('Enter')
  const handoverResponse = await handoverResponsePromise
  const handoverPayload = await handoverResponse.json().catch(() => ({}))
  const pendingVisible = await customer.getByText('Connecting to a person', { exact: true }).first()
    .waitFor({ timeout: 45_000 })
    .then(() => true, () => false)
  if (!pendingVisible) {
    await page.screenshot({ path: join(evidenceDir, 'FAILED-model-handover-response.png') })
    throw new Error(`The model did not start handover: ${JSON.stringify(safeRuntimeSummary(handoverResponse.status(), handoverPayload))}`)
  }
  await page.waitForTimeout(3200)
  await page.screenshot({ path: join(evidenceDir, '02-ai-requested-handover.png') })

  await page.evaluate(() => window.demoStage(
    '2. The request reaches the built-in LoomAI Inbox',
    'The runtime pauses AI, persists the transcript and dispatches the request through the configured provider-neutral conversation channel.',
    'split operator-focus',
  ))
  const newQueueItem = await waitForNewQueueItem(operator, existingHandoverIds, 30_000)
  createdHandoverId = newQueueItem.handoverId
  const refreshedQueue = await listOperatorQueue(operator)
  const newQueueIndex = refreshedQueue.findIndex((item) => item.handoverId === createdHandoverId)
  if (newQueueIndex < 0) throw new Error('The new handover was not present in the operator queue.')
  await clickWithPointer(page, operator.getByRole('button', { name: 'Refresh queue' }), 'Operator refreshes the queue')
  const queueItem = operator.locator('.queue-item').nth(newQueueIndex)
  await queueItem.waitFor({ timeout: 30_000 })
  await clickWithPointer(page, queueItem, 'Operator opens the waiting request')
  await operator.locator('#conversation-status').getByText('WAITING', { exact: true }).waitFor({ timeout: 15_000 })
  await page.waitForTimeout(2600)
  await page.screenshot({ path: join(evidenceDir, '03-inbox-received.png') })

  await page.evaluate(() => window.demoStage(
    '3. An operator claims the same conversation',
    'Claim is explicit and authorized. Only after this transition can the operator reply, while AI orchestration remains paused.',
    'split operator-focus',
  ))
  await clickWithPointer(page, operator.getByRole('button', { name: 'Claim' }), 'Operator claims ownership')
  await operator.locator('#conversation-status').getByText('ACTIVE', { exact: true }).waitFor({ timeout: 20_000 })
  await page.waitForTimeout(1700)
  const operatorReply = operator.getByPlaceholder('Write a human reply...')
  await pointAt(page, operatorReply, 'Operator writes a reply')
  await operatorReply.pressSequentially(
    'Hello, this is Sara from the support team. I have joined this same conversation and can help you directly.',
    { delay: 16 },
  )
  await clickWithPointer(page, operator.locator('#reply-form button[type="submit"]'), 'Operator sends the reply')
  await operator.getByText(/Hello, this is Sara/).waitFor({ timeout: 15_000 })
  await customer.getByText(/Hello, this is Sara/).waitFor({ timeout: 20_000 })
  await page.waitForTimeout(3200)
  await page.screenshot({ path: join(evidenceDir, '04-operator-claimed-and-replied.png') })

  await page.evaluate(() => window.demoStage(
    '4. Customer and operator continue in real time',
    'The customer keeps the same Workspace. Messages now use the human channel and are not sent to the model while human ownership is active.',
    'split customer-focus',
  ))
  const humanComposer = customer.getByPlaceholder('Message human support...')
  await pointAt(page, humanComposer, 'Customer replies to the person')
  await humanComposer.pressSequentially(
    'Thank you. Will this conversation context remain available when I return to AI?',
    { delay: 20 },
  )
  await pulseAt(page, humanComposer, 'Send through the human channel')
  await humanComposer.press('Enter')
  await operator.getByText(/Will this conversation context remain available/).waitFor({ timeout: 20_000 })
  await page.waitForTimeout(2600)
  await page.screenshot({ path: join(evidenceDir, '05-customer-to-human.png') })

  await page.evaluate(() => window.demoStage(
    '5. The operator answers, then explicitly returns control',
    'The complete transcript remains visible to both sides. Return to AI is an authorized command, never an implicit timeout.',
    'split operator-focus',
  ))
  await pointAt(page, operatorReply, 'Operator answers in the same thread')
  await operatorReply.pressSequentially(
    'Yes. The transcript stays with this conversation. I will now return control to the AI assistant.',
    { delay: 16 },
  )
  await clickWithPointer(page, operator.locator('#reply-form button[type="submit"]'), 'Send the final human reply')
  await operator.getByText(/The transcript stays with this conversation/).waitFor({ timeout: 15_000 })
  await customer.getByText(/The transcript stays with this conversation/).waitFor({ timeout: 20_000 })
  await page.waitForTimeout(2200)
  await clickWithPointer(page, operator.getByRole('button', { name: 'Return to AI' }), 'Operator returns control to AI')
  await operator.locator('#conversation-status').getByText('RETURNED TO AI', { exact: true }).waitFor({ timeout: 20_000 })
  handoverReturnedToAi = true
  await page.waitForTimeout(3200)
  await page.screenshot({ path: join(evidenceDir, '06-explicit-return-to-ai.png') })

  await page.evaluate(() => window.demoStage(
    '6. AI resumes in the same conversation',
    'The owner-scoped session and transcript remain intact. Only after the operator release does the next message return to the live model.',
    'split customer-focus',
  ))
  await customer.getByText(/The transcript stays with this conversation/).waitFor({ timeout: 20_000 })
  await customer.getByRole('button', { name: 'Talk to a person' }).first().waitFor({ timeout: 20_000 })
  await page.waitForTimeout(2500)
  const modeSelector = customer.getByTitle(/Mode: Account & Order Assistant/).last()
  await clickWithPointer(page, modeSelector, 'Choose the general AI assistant')
  const assistantMode = customer.getByRole('button', { name: /Assistant.*General conversational help/ }).last()
  await clickWithPointer(page, assistantMode, 'Switch this request to conversational mode')
  await customer.getByTitle(/Mode: Assistant/).last().waitFor({ timeout: 10_000 })
  const resumedComposer = customer.getByPlaceholder('Ask me anything...')
  await pointAt(page, resumedComposer, 'Customer asks AI again')
  await resumedComposer.pressSequentially('Write a warm one-sentence welcome-back message for me.', { delay: 22 })
  await pulseAt(page, resumedComposer, 'Send after AI resumes')
  await resumedComposer.press('Enter')
  await customer.getByText('Write a warm one-sentence welcome-back message for me.', { exact: true }).waitFor({ timeout: 10_000 })
  await page.waitForTimeout(12_000)
  await page.evaluate(() => window.demoPointerHide())
  await page.screenshot({ path: join(evidenceDir, '07-ai-resumed-side-by-side.png') })

  await page.evaluate(() => window.demoStage(
    'Verified end to end',
    'LLM-selected handover · deployment-local authority · real built-in Inbox · durable transcript · explicit return to AI',
    'split',
  ))
  await page.waitForTimeout(6000)

  if (pageErrors.length > 0) {
    throw new Error(`Browser page errors: ${pageErrors.join(' | ')}`)
  }

  const video = page.video()
  await page.close()
  videoPath = await video.path()
  await context.close()
  context = null
  await browser.close()
  browser = null

  await copyFile(videoPath, sourcePath)
  const encoded = spawnSync('ffmpeg', [
    '-y',
    '-i', sourcePath,
    '-c:v', 'libx264',
    '-preset', 'medium',
    '-crf', '19',
    '-pix_fmt', 'yuv420p',
    '-movflags', '+faststart',
    '-an',
    outputPath,
  ], { encoding: 'utf8' })
  if (encoded.status !== 0) {
    throw new Error(`ffmpeg failed: ${encoded.stderr}`)
  }
  process.stdout.write(`${JSON.stringify({ outputPath, sourcePath, evidenceDir })}\n`)
} finally {
  if (page && !page.isClosed()) await page.close().catch(() => undefined)
  if (context) await context.close().catch(() => undefined)
  if (browser) await browser.close().catch(() => undefined)
  if (createdHandoverId && !handoverReturnedToAi) {
    await returnInterruptedHandoverToAi(inboxBaseUrl, operatorKey, createdHandoverId).catch(() => undefined)
  }
  await new Promise((resolvePromise) => server.close(resolvePromise))
  await rm(recordingDir, { recursive: true, force: true })
}

async function pointAt(page, locator, label, waitMs = 950) {
  await locator.scrollIntoViewIfNeeded()
  const box = await locator.boundingBox()
  if (!box) throw new Error(`Unable to point at action: ${label}`)
  await page.evaluate(({ x, y, labelText }) => {
    window.demoPointer(x, y, labelText)
  }, { x: box.x + box.width / 2, y: box.y + box.height / 2, labelText: label })
  await page.waitForTimeout(waitMs)
}

async function pulseAt(page, locator, label) {
  await pointAt(page, locator, label, 650)
  await page.evaluate(() => window.demoPointerClick())
  await page.waitForTimeout(420)
}

async function clickWithPointer(page, locator, label) {
  await pulseAt(page, locator, label)
  await locator.click()
  await page.waitForTimeout(900)
}

async function listOperatorQueue(operator) {
  return operator.evaluate(async () => {
    const key = sessionStorage.getItem('loomai-inbox-key') || ''
    const response = await fetch('/api/operator/conversations', {
      headers: { 'X-LoomAI-Operator-Key': key },
    })
    if (!response.ok) throw new Error(`Inbox queue returned HTTP ${response.status}`)
    return response.json()
  })
}

function safeRuntimeSummary(httpStatus, payload) {
  const actionNames = Array.isArray(payload?.actions)
    ? payload.actions.map((action) => action?.name || action?.actionName || action?.id).filter(Boolean).slice(0, 5)
    : []
  return {
    httpStatus,
    success: payload?.success,
    type: payload?.type,
    answer: typeof payload?.answer === 'string' ? payload.answer.slice(0, 500) : undefined,
    actionNames,
    fallbackReason: payload?.fallbackReason,
    controlState: payload?.metadata?.conversationControl?.controlState,
    resultType: payload?.result?.type || payload?.result?.sanitizedPayload?.type,
  }
}

async function waitForNewQueueItem(operator, existingHandoverIds, timeoutMs) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const queue = await listOperatorQueue(operator)
    const created = queue.find((item) => !existingHandoverIds.has(item.handoverId))
    if (created) return created
    await new Promise((resolvePromise) => setTimeout(resolvePromise, 750))
  }
  throw new Error('The model-selected handover did not reach the built-in Inbox queue.')
}

async function returnInterruptedHandoverToAi(inboxUrl, key, handoverId) {
  const headers = { 'Content-Type': 'application/json', 'X-LoomAI-Operator-Key': key }
  const detailResponse = await fetch(`${inboxUrl}/api/operator/conversations/${encodeURIComponent(handoverId)}`, { headers })
  if (!detailResponse.ok) return
  const detail = await detailResponse.json()
  let status = detail.conversation?.status
  if (status === 'WAITING' || status === 'CLAIM_PENDING') {
    const claimResponse = await fetch(`${inboxUrl}/api/operator/conversations/${encodeURIComponent(handoverId)}/claim`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ idempotencyKey: crypto.randomUUID() }),
    })
    if (!claimResponse.ok) return
    const deadline = Date.now() + 15_000
    while (Date.now() < deadline) {
      const response = await fetch(`${inboxUrl}/api/operator/conversations/${encodeURIComponent(handoverId)}`, { headers })
      if (!response.ok) return
      const current = await response.json()
      status = current.conversation?.status
      if (status === 'ACTIVE') break
      await new Promise((resolvePromise) => setTimeout(resolvePromise, 500))
    }
  }
  if (status === 'ACTIVE') {
    await fetch(`${inboxUrl}/api/operator/conversations/${encodeURIComponent(handoverId)}/return-to-ai`, {
      method: 'POST',
      headers,
      body: JSON.stringify({ idempotencyKey: crypto.randomUUID() }),
    })
  }
}

function demoShell(inboxUrl) {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>LoomAI Conversation Handover Demo</title>
  <style>
    *{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;overflow:hidden;background:#eef3f9;color:#0b2447;font-family:Inter,ui-sans-serif,system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
    body{display:grid;grid-template-rows:112px 1fr}.demo-header{display:flex;align-items:center;gap:28px;padding:20px 30px;background:#fff;border-bottom:1px solid #d9e4f0;box-shadow:0 8px 24px rgba(15,42,79,.08);z-index:5}.brand{display:flex;align-items:center;gap:12px;min-width:245px}.mark{display:grid;place-items:center;width:50px;height:50px;border-radius:14px;background:linear-gradient(145deg,#056cf2,#6f3df4);color:#fff;font-size:25px;font-weight:900;box-shadow:0 10px 24px rgba(50,83,226,.25)}.brand strong{display:block;font-size:19px}.brand span{display:block;margin-top:2px;color:#66809d;font-size:11px;font-weight:800;text-transform:uppercase;letter-spacing:.12em}.stage{min-width:0;max-width:1050px}.stage h1{margin:0;font-size:25px;line-height:1.18;letter-spacing:0}.stage p{margin:7px 0 0;color:#526b88;font-size:14px;line-height:1.35}.live{margin-left:auto;display:flex;align-items:center;gap:8px;padding:8px 12px;border:1px solid #bfe9d1;border-radius:999px;background:#effbf4;color:#167344;font-size:12px;font-weight:850;white-space:nowrap}.live:before{content:"";width:8px;height:8px;border-radius:50%;background:#18a75b;box-shadow:0 0 0 5px rgba(24,167,91,.12)}
    .layout{min-height:0;display:grid;gap:14px;padding:14px;transition:grid-template-columns .7s cubic-bezier(.22,1,.36,1);background:linear-gradient(135deg,#f8fbff 0%,#edf4fb 55%,#f8f7ff 100%)}.layout.customer{grid-template-columns:minmax(0,1fr) 0fr}.layout.operator{grid-template-columns:0fr minmax(0,1fr)}.layout.split{grid-template-columns:minmax(0,1.16fr) minmax(0,.84fr)}.panel{min-width:0;min-height:0;overflow:hidden;border:2px solid #cfdeed;border-radius:12px;background:#fff;box-shadow:0 16px 42px rgba(23,54,92,.11);transition:opacity .45s ease,transform .6s ease,border-color .35s ease,box-shadow .35s ease}.layout.customer .operator-panel,.layout.operator .customer-panel{opacity:0;pointer-events:none}.layout.customer .operator-panel{transform:translateX(24px)}.layout.operator .customer-panel{transform:translateX(-24px)}.layout.customer-focus .customer-panel,.layout.operator-focus .operator-panel{border-color:#3478ee;box-shadow:0 16px 46px rgba(34,101,220,.19)}.panel-label{height:40px;display:flex;align-items:center;justify-content:space-between;padding:0 14px;border-bottom:1px solid #e2eaf3;background:#f8fbfe;color:#24415f;font-size:11px;font-weight:850;text-transform:uppercase;letter-spacing:.08em}.panel-label span:last-child{color:#7790aa;font-weight:700;text-transform:none;letter-spacing:0}.layout.customer-focus .customer-panel .panel-label,.layout.operator-focus .operator-panel .panel-label{background:#edf5ff;color:#1558bd}.panel iframe{display:block;width:100%;height:calc(100% - 40px);border:0;background:#fff}
    .intro{position:fixed;inset:0;z-index:100;display:grid;place-items:center;background:linear-gradient(135deg,#f7fbff,#edf4ff 56%,#f4f0ff);transition:opacity .6s ease,visibility .6s ease}.intro.hidden{opacity:0;visibility:hidden}.intro-card{text-align:center}.intro-mark{display:grid;place-items:center;width:78px;height:78px;margin:0 auto 22px;border-radius:22px;background:linear-gradient(145deg,#056cf2,#6f3df4);color:#fff;font-size:38px;font-weight:900;box-shadow:0 20px 42px rgba(50,83,226,.27)}.intro h1{margin:0;font-size:44px;letter-spacing:0}.intro p{margin:12px auto 0;max-width:680px;color:#5b718b;font-size:18px;line-height:1.55}.intro-badge{display:inline-flex;margin-top:24px;padding:8px 13px;border:1px solid #bfe9d1;border-radius:999px;background:#effbf4;color:#167344;font-size:12px;font-weight:850}
    .demo-pointer{position:fixed;left:0;top:0;z-index:90;width:0;height:0;opacity:0;pointer-events:none;transition:transform .5s cubic-bezier(.22,1,.36,1),opacity .2s ease}.demo-pointer.visible{opacity:1}.cursor-dot{position:absolute;left:-8px;top:-8px;width:16px;height:16px;border:4px solid #fff;border-radius:50%;background:#1769e8;box-shadow:0 3px 10px rgba(7,35,76,.38)}.cursor-ring{position:absolute;left:-24px;top:-24px;width:48px;height:48px;border:3px solid rgba(23,105,232,.72);border-radius:50%;background:rgba(23,105,232,.08);box-shadow:0 0 0 6px rgba(23,105,232,.09)}.demo-pointer.clicking .cursor-ring{animation:pointer-click .55s ease}.cursor-label{position:absolute;left:28px;top:-20px;min-width:max-content;padding:9px 13px;border-radius:7px;background:#0b2447;color:#fff;font-size:13px;font-weight:800;box-shadow:0 10px 26px rgba(9,34,71,.28)}.demo-pointer.label-left .cursor-label{left:auto;right:28px}.cursor-label:before{content:"";position:absolute;left:-6px;top:14px;border-width:6px 6px 6px 0;border-style:solid;border-color:transparent #0b2447 transparent transparent}.demo-pointer.label-left .cursor-label:before{left:auto;right:-6px;border-width:6px 0 6px 6px;border-color:transparent transparent transparent #0b2447}@keyframes pointer-click{0%{transform:scale(1)}45%{transform:scale(.62);background:rgba(23,105,232,.28)}100%{transform:scale(1.35);opacity:.25}}
  </style>
</head>
<body>
  <div id="intro" class="intro"><div class="intro-card"><div class="intro-mark">L</div><h1>Conversation Handover</h1><p>Watch one live conversation move from AI to the built-in LoomAI Inbox and safely back to AI.</p><span class="intro-badge">LIVE STAGING DEMONSTRATION</span></div></div>
  <header class="demo-header">
    <div class="brand"><div class="mark">L</div><div><strong>Loom AI Labs</strong><span>Live product demonstration</span></div></div>
    <div class="stage"><h1 id="stage-title">Conversation Handover</h1><p id="stage-copy">One conversation across AI and human support.</p></div>
    <div class="live">LIVE STAGING</div>
  </header>
  <main id="layout" class="layout split customer-focus">
    <section class="panel customer-panel"><div class="panel-label"><span>Customer AI Workspace</span><span>Anonymous public session</span></div><iframe name="customer" src="/customer.html" title="Customer AI Workspace"></iframe></section>
    <section class="panel operator-panel"><div class="panel-label"><span>Basic LoomAI Inbox</span><span>Provider operator console</span></div><iframe name="operator" src="${escapeHtml(inboxUrl)}" title="Basic LoomAI Inbox"></iframe></section>
  </main>
  <div id="demo-pointer" class="demo-pointer" aria-hidden="true"><span class="cursor-ring"></span><span class="cursor-dot"></span><span id="cursor-label" class="cursor-label"></span></div>
  <script>
    window.startDemo = () => document.getElementById('intro').classList.add('hidden');
    window.demoStage = (title, copy, mode) => {
      document.getElementById('stage-title').textContent = title;
      document.getElementById('stage-copy').textContent = copy;
      document.getElementById('layout').className = 'layout ' + mode;
    };
    window.demoPointer = (x, y, label) => {
      const pointer = document.getElementById('demo-pointer');
      pointer.classList.remove('clicking');
      pointer.classList.toggle('label-left', x > window.innerWidth * 0.7);
      document.getElementById('cursor-label').textContent = label;
      pointer.style.transform = 'translate(' + x + 'px,' + y + 'px)';
      pointer.classList.add('visible');
    };
    window.demoPointerClick = () => {
      const pointer = document.getElementById('demo-pointer');
      pointer.classList.remove('clicking');
      void pointer.offsetWidth;
      pointer.classList.add('clicking');
    };
    window.demoPointerHide = () => document.getElementById('demo-pointer').classList.remove('visible');
  </script>
</body>
</html>`
}

function customerPage(runtimeUrl) {
  const runtime = JSON.stringify(runtimeUrl)
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>AI Workspace Customer View</title>
  <style>
    *{box-sizing:border-box}html,body{margin:0;min-height:100%;font-family:Inter,ui-sans-serif,system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;background:#f6f9fc;color:#0d2948}body{padding:46px}.eyebrow{color:#1668dc;font-size:12px;font-weight:900;letter-spacing:.14em;text-transform:uppercase}.hero{max-width:820px;margin:0 auto}.hero h1{max-width:720px;margin:14px 0;font-size:46px;line-height:1.07;letter-spacing:0}.hero p{max-width:680px;color:#5a718b;font-size:18px;line-height:1.55}.case{margin-top:38px;padding:25px;border:1px solid #d6e2ef;border-radius:12px;background:#fff;box-shadow:0 18px 40px rgba(29,63,101,.09)}.case-head{display:flex;justify-content:space-between;gap:20px}.case h2{margin:0;font-size:18px}.status{padding:6px 10px;border-radius:999px;background:#edf9f2;color:#17804b;font-size:11px;font-weight:850}.case-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:12px;margin-top:22px}.fact{padding:15px;background:#f7faff;border-left:3px solid #2d76f4}.fact strong{display:block;font-size:12px}.fact span{display:block;margin-top:5px;color:#657d96;font-size:13px}
  </style>
</head>
<body>
  <main class="hero">
    <div class="eyebrow">CUSTOMER SUPPORT WORKSPACE</div>
    <h1>AI help, with a clear path to a real person.</h1>
    <p>This neutral host page demonstrates LoomAI's generic installable Workspace. Conversation authority stays deployment-local while a reviewed channel handles human support.</p>
    <section class="case">
      <div class="case-head"><div><div class="eyebrow">CURRENT CONTEXT</div><h2>Account assistance</h2></div><span class="status">AI AVAILABLE</span></div>
      <div class="case-grid"><div class="fact"><strong>SESSION</strong><span>Anonymous and owner-scoped</span></div><div class="fact"><strong>CHANNEL</strong><span>Basic LoomAI Inbox</span></div><div class="fact"><strong>CONTROL</strong><span>Explicit AI ↔ human transition</span></div></div>
    </section>
  </main>
  <script src="/widget.js"></script>
  <script>
    const runtime = ${runtime};
    MaxMode.init({
      apiConfig: {
        chatBaseUrl: runtime + '/api',
        runtimeRoutes: {
          chatQueryUrl: runtime + '/api/chat/me/query',
          suggestionsUrl: runtime + '/api/chat/me/suggestions',
          conversationsUrl: runtime + '/api/chat/me/conversations',
          conversationItemUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}',
          conversationMessageUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/messages',
          handoverRequestUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/handover-requests',
          handoverCancelUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/handover-requests/{handoverId}/cancel',
          handoverRetryUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/handover-requests/{handoverId}/retry',
          conversationControlUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/control',
          conversationEventsUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/events',
          aiResumeRequestUrlTemplate: runtime + '/api/chat/me/conversations/{conversationId}/ai-resume-requests',
          authContextUrl: runtime + '/api/chat/me/auth-context'
        },
        conversationHandover: {
          enabled: true,
          contractVersion: 'CONVERSATION_HANDOVER_V1',
          modelInitiatedPolicy: 'REQUIRE_USER_CONFIRMATION',
          userCanCancelPending: true,
          userCanResumeAi: true,
          queueTimeoutSeconds: 900,
          intake: {
            anonymousAllowed: true,
            fields: [
              { key: 'name', label: 'Name', type: 'TEXT', maxLength: 120, purpose: 'Human conversation continuity' },
              { key: 'email', label: 'Email', type: 'EMAIL', maxLength: 254, purpose: 'Optional follow-up after the live conversation', consentRequired: true },
              { key: 'phone', label: 'Phone', type: 'PHONE', maxLength: 40, purpose: 'Optional phone follow-up after the live conversation', consentRequired: true }
            ]
          }
        },
        runtimeAuth: {
          bootstrapUrl: runtime + '/api/public/chat/session',
          renewUrl: runtime + '/api/public/chat/session/renew',
          authContextUrl: runtime + '/api/chat/me/auth-context',
          probeAuthContextOnOpen: true
        }
      },
      integrationMode: 'public-runtime-anonymous',
      launcher: true,
      features: { cart: false, debug: false, conversations: true, quickActions: false },
      theme: { primaryColor: '#1769e8', borderRadius: '8px', darkMode: false },
      host: {
        experience: 'support',
        assistantLabel: 'LoomAI Support',
        welcomeMessage: 'I can help now, or keep this conversation together while you speak with a person.',
        showUtilityPanel: false,
        defaultConversationMode: 'executor',
        effectiveConversationMode: 'executor',
        allowedConversationModes: ['executor', 'conversational']
      }
    });
  </script>
</body>
</html>`
}

function escapeHtml(value) {
  return value.replaceAll('&', '&amp;').replaceAll('"', '&quot;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
}
