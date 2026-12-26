import assert from 'node:assert/strict'
import { writeFile } from 'node:fs/promises'
import { join, resolve } from 'node:path'
import {
  createRecording, installPresentationLayer, showStage, clickWithPointer, hidePointer,
} from './demo-video-support.mjs'

const origin = process.env.CONSOLE_ORIGIN || 'https://console.loomai.pro'
const storageState = process.env.RECORDING_STORAGE_STATE
assert.ok(storageState, 'Provide an existing customer session in a private RECORDING_STORAGE_STATE file')
const outputPath = resolve(process.env.VIDEO_OUTPUT || 'Final_Documentation/Demo_Videos/LOOMAI_INTEGRATION_SUPPORT_LIVE_DEMO.mp4')
const recording = await createRecording(outputPath, {
  storageState,
  viewport: { width: 1680, height: 1120 },
})
const { page, evidenceDir } = recording
page.setDefaultTimeout(30000)
const started = Date.now()
const evidence = {
  startedAt: new Date().toISOString(), origin, liveUi: true, mockedResponses: false,
  deploymentChanges: false, diagnosticConsent: false, chapters: [], turns: [],
}
const pendingResponses = new Set()
let responseError
page.on('response', response => {
  const path = new URL(response.url()).pathname
  if (response.request().method() !== 'POST' || !path.startsWith('/api/support/cases')) return
  const operation = (async () => {
    const body = await response.json()
    if (path === '/api/support/cases') {
      evidence.caseId = body.id
      evidence.reference = body.reference
    }
    if (path.endsWith('/start') || path.endsWith('/messages')) {
      const result = path.endsWith('/start') ? body.response : body
      evidence.turns.push({
        path, httpStatus: response.status(), observedAt: new Date().toISOString(),
        success: result?.success, type: result?.type, answer: result?.answer,
        conversationId: result?.conversationId,
        sources: (result?.sources || []).map(source => ({
          id: source.id ?? source.documentId, title: source.title ?? source.name,
          text: source.text ?? source.content,
        })),
        actions: (result?.actions || []).map(action => ({
          name: action.name ?? action.actionName, status: action.status,
        })),
      })
    }
  })().catch(error => { responseError = error }).finally(() => pendingResponses.delete(operation))
  pendingResponses.add(operation)
})

const pause = milliseconds => page.waitForTimeout(milliseconds)
async function stage(title, description, wait = 2200) {
  evidence.chapters.push({ seconds: Number(((Date.now() - started) / 1000).toFixed(1)), title })
  await showStage(page, title, description, wait)
}
async function saveEvidence(name) {
  await page.screenshot({ path: join(evidenceDir, name + '.png') })
  await writeFile(join(evidenceDir, 'recording-evidence.json'), JSON.stringify(evidence, null, 2))
}
async function waitForTurn(index) {
  const deadline = Date.now() + 180000
  while (evidence.turns.length <= index && Date.now() < deadline) {
    if (responseError) throw responseError
    await pause(500)
  }
  assert.ok(evidence.turns.length > index, 'The live AI response did not arrive; do not replay it')
  const turn = evidence.turns[index]
  assert.equal(turn.httpStatus, 200)
  assert.equal(turn.success, true, 'The live AI turn was not successful')
  assert.ok(turn.answer?.length > 180, 'Review the unexpectedly short answer rather than substituting content')
  assert.ok(turn.sources.length > 0, 'The answer needs actual source evidence')
}

const workspace = () => page.frameLocator('iframe[title="LoomAI integration support workspace"]')
const aiMessages = () => workspace().locator('[data-message-id].justify-start')
async function tidyWorkspace() {
  const frame = workspace()
  const suggestions = frame.getByRole('button', { name: 'Dismiss suggestions', exact: true })
  if (await suggestions.isVisible()) await clickWithPointer(page, suggestions, 'Collapse suggestions')
  const hide = frame.getByRole('button', { name: 'Hide', exact: true })
  if (await hide.isVisible()) await clickWithPointer(page, hide, 'Focus on the answer')
  await hidePointer(page)
}
async function scrollAnswer(progress, wait = 6500) {
  await aiMessages().last().locator('.prose').evaluate((message, progress) => {
    let parent = message.parentElement
    while (parent && !(parent.scrollHeight > parent.clientHeight + 8 && /auto|scroll/.test(getComputedStyle(parent).overflowY))) {
      parent = parent.parentElement
    }
    if (!parent) throw new Error('Could not find the real message scroller')
    const top = parent.scrollTop + message.getBoundingClientRect().top - parent.getBoundingClientRect().top
    const distance = Math.max(0, message.getBoundingClientRect().height - parent.clientHeight + 44)
    parent.scrollTo({ top: top - 16 + distance * progress, behavior: 'smooth' })
  }, progress)
  await pause(wait)
}
async function readAnswer(turn, label, description) {
  await aiMessages().nth(turn).waitFor()
  await tidyWorkspace()
  await stage(label, description)
  await scrollAnswer(0, 8500)
  await scrollAnswer(0.5, 7000)
  await scrollAnswer(1, 7000)
}

try {
  await page.goto(origin + '/support')
  await page.getByRole('heading', { name: 'Integration support', exact: true }).waitFor()
  await installPresentationLayer(page)
  await page.addStyleTag({ content: `
    #loomai-demo-stage { top: 7px; left: 230px; transform: none; padding: 9px 16px; width: min(760px, calc(100vw - 900px)); }
    #loomai-demo-stage strong { font-size: 16px; }
    #loomai-demo-stage span { font-size: 12px; margin-top: 2px; }
  ` })
  await stage('LoomAI integration support', 'A customer request becomes a real AI-assisted conversation inside Console.', 4500)
  await clickWithPointer(page, page.getByRole('button', { name: 'Request integration help', exact: true }), 'Start an integration request')
  await stage('1. Describe the integration', 'Explain the goal, add context, and select the relevant product. Never include credentials.')
  await page.getByLabel(/^Summary/).pressSequentially('Connect our dealership website to a branded AI workspace', { delay: 38 })
  await pause(1200)
  await page.getByLabel('Details (optional)', { exact: true }).pressSequentially(
    'We want a branded AI workspace on our existing dealership website and also a standalone address, using the same AI deployment. How should our integration team set this up, and what must never go in the website script? Please give concise, practical steps from the approved guides. This is planning guidance only; no resource diagnostics are authorized.',
    { delay: 16 },
  )
  await clickWithPointer(page, page.getByLabel('Product (optional)', { exact: true }), 'Choose the product')
  await page.getByRole('option', { name: 'Engage', exact: true }).click()
  await hidePointer(page)
  await pause(3500)
  await saveEvidence('01-request-form')
  await stage('Documentation help without diagnostic access', 'No resources are selected and status-check permission stays off. The AI can still use approved support guides.', 3500)
  await clickWithPointer(page, page.getByRole('button', { name: 'Submit request', exact: true }), 'Submit once')
  await hidePointer(page)
  await stage('2. The saved request starts the conversation', 'This is the real provider response. Waiting time is retained in the recording.', 1000)
  await page.waitForURL(url => /^\/support\/sup-/.test(url.pathname), { timeout: 180000 })
  await waitForTurn(0)
  await workspace().locator('textarea').waitFor()
  await page.locator('iframe[title="LoomAI integration support workspace"]').scrollIntoViewIfNeeded()
  await readAnswer(0, 'AI guidance: website embed and standalone app', 'The answer explains shared deployment use, allowed origins, and keeping private credentials out of the installation.')
  await saveEvidence('02-ai-integration-guidance')

  const sourceButton = workspace().getByRole('button', { name: 'Show Panel', exact: true })
  await clickWithPointer(page, sourceButton, 'Inspect the sources behind the answer')
  await hidePointer(page)
  await stage('3. Inspect the supporting evidence', 'The workspace exposes the actual retrieved support documents, rather than presenting an unsupported answer.', 8000)
  await saveEvidence('03-supporting-documents')
  await tidyWorkspace()

  await stage('4. Continue with a practical follow-up', 'Ask about dealership policies in customer-owned storage, in the same support conversation.')
  const question = 'We also have delivery, warranty and test-drive policies in our own S3 bucket. What are the steps to make these approved documents usable by the AI, and how do we confirm an updated policy is really serving? Please keep the answer practical.'
  const composer = workspace().locator('textarea')
  await composer.pressSequentially(question, { delay: 24 })
  await pause(2000)
  await clickWithPointer(page, workspace().getByRole('button', { name: 'Send message', exact: true }), 'Ask the follow-up')
  await hidePointer(page)
  await waitForTurn(1)
  await readAnswer(1, 'AI guidance: approve, index, and verify', 'Read the real response: customer-owned storage, reviewed sources, indexing state, and evidence for policy updates.')
  await saveEvidence('04-ai-indexing-guidance')
  evidence.reviewRequired = 'The generated answers must be reviewed against the approved support guides. HTTP success alone is not a quality verdict.'

  await stage('Human support remains available', 'The same workspace offers Talk to a person when the customer needs the integration team. This recording stays in AI assistance.', 4500)
  await page.getByRole('button', { name: 'Resolve', exact: true }).scrollIntoViewIfNeeded()
  await stage('5. Resolve the request when ready', 'Request status is explicit and separate from human handover. The conversation remains linked to its support reference.')
  await clickWithPointer(page, page.getByRole('button', { name: 'Resolve', exact: true }), 'Resolve the support request')
  await pause(2200)
  await clickWithPointer(page, page.getByRole('button', { name: 'Resolve request', exact: true }), 'Confirm resolution')
  await page.getByText('RESOLVED', { exact: true }).waitFor()
  await hidePointer(page)
  await pause(3500)
  await saveEvidence('05-request-resolved')
  await clickWithPointer(page, page.getByRole('link', { name: 'My requests', exact: true }), 'Return to saved requests')
  await page.getByRole('heading', { name: 'My requests', exact: true }).waitFor()
  await hidePointer(page)
  await stage('One request, a guided conversation, and traceable evidence', 'Recorded live in production. No mocked AI replies, no resource changes, and no diagnostic access granted.', 6500)
  evidence.completedAt = new Date().toISOString()
  evidence.status = 'RECORDED_PENDING_CONTENT_AND_VIDEO_REVIEW'
  await Promise.all([...pendingResponses])
  await saveEvidence('06-saved-request-list')
  const result = await recording.finish()
  console.log(JSON.stringify({ ...result, reference: evidence.reference, turns: evidence.turns.length }))
} catch (error) {
  evidence.status = 'FAILED'
  evidence.error = String(error.message).slice(0, 1000)
  await saveEvidence('failure').catch(() => undefined)
  await recording.abort()
  throw error
}
