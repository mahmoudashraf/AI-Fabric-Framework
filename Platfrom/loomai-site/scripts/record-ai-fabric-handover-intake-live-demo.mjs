import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { dirname } from 'node:path'

import {
  clickWithPointer,
  createRecording,
  hidePointer,
  installPresentationLayer,
  pointAt,
  showStage,
} from './demo-video-support.mjs'

const scriptDir = dirname(fileURLToPath(import.meta.url))
const repoRoot = resolve(scriptDir, '../../..')
const outputPath = resolve(
  process.argv[2]
    || resolve(repoRoot, 'Final_Documentation/Demo_Videos/AI_FABRIC_FRAMEWORK_REQUIRED_EMAIL_HANDOVER_DEMO.mp4'),
)
const appUrl = process.env.AI_FABRIC_HANDOVER_DEMO_URL?.trim()
  || 'https://ai-fabric-conversation-handover.46.224.145.148.sslip.io'
const operatorCode = process.env.APP_DEMO_OPERATOR_ACCESS_CODE?.trim()

if (!operatorCode) {
  throw new Error('APP_DEMO_OPERATOR_ACCESS_CODE is required for the hosted framework demo.')
}

const recording = await createRecording(outputPath)
const { page, evidenceDir } = recording

try {
  await page.goto(appUrl, { waitUntil: 'networkidle' })
  await page.getByText('AI-selected handover, visible end to end.').waitFor({ timeout: 30_000 })
  await installPresentationLayer(page)

  await showStage(
    page,
    'AI Fabric typed handover intake',
    'A live framework real app proves model-selected handover, required email, optional contact fields and durable response authority.',
    4200,
  )
  await page.screenshot({ path: resolve(evidenceDir, '01-framework-app-ready.png') })

  await showStage(
    page,
    '1. The host opens its operator view',
    'AI Fabric owns conversation control. The host application owns operator authentication, intake validation, consent and purpose-bound contact storage.',
  )
  const operatorInput = page.locator('#operator-code')
  await pointAt(page, operatorInput, 'Host-owned operator login')
  await operatorInput.fill(operatorCode)
  await clickWithPointer(page, page.getByRole('button', { name: 'Open inbox' }), 'Open the operator view')
  await page.locator('#operator-workspace:not([hidden])').waitFor({ timeout: 15_000 })

  await showStage(
    page,
    '2. AI answers while it owns the conversation',
    'The visitor sends a normal message through the deployed model provider. AI Fabric records the answer under an AI-turn lease.',
  )
  const visitorMessage = page.locator('#visitor-message')
  await visitorMessage.fill('Briefly explain what you can help with in this demo.')
  await clickWithPointer(page, page.locator('#visitor-form button[type="submit"]'), 'Send while AI is active')
  await page.locator('#visitor-messages .message[data-role="AI"]').first().waitFor({ timeout: 75_000 })
  await page.screenshot({ path: resolve(evidenceDir, '02-ai-active.png') })

  await showStage(
    page,
    '3. The model selects a governed handover action',
    'The action returns HANDOVER_INTAKE_REQUIRED. It does not collect identity through the model and it does not transfer response authority yet.',
  )
  await visitorMessage.fill('Please transfer this conversation to a human operator now.')
  await clickWithPointer(page, page.locator('#visitor-form button[type="submit"]'), 'Ask AI for a human operator')
  const intakeOverlay = page.locator('#handover-intake-overlay:not([hidden])')
  await intakeOverlay.waitFor({ timeout: 75_000 })
  await page.locator('#visitor-state').getByText('AI ACTIVE', { exact: true }).waitFor({ timeout: 15_000 })
  await page.getByText('AI action · request_conversation_handover', { exact: true }).waitFor({ timeout: 20_000 })
  await page.screenshot({ path: resolve(evidenceDir, '03-intake-required-ai-active.png') })

  await showStage(
    page,
    '4. Reviewed intake is deterministic',
    'Email and consent are required. Name and phone are optional; sharing a phone number requires its own explicit consent.',
  )
  await pointAt(page, page.locator('#handover-email'), 'Required email')
  await page.locator('#handover-email').fill('visitor@example.test')
  await page.locator('#handover-email-consent').check()
  await page.locator('#handover-name').fill('Alex Morgan')
  await page.locator('#handover-phone').fill('+44 20 7946 0958')
  await page.locator('#handover-phone-consent').check()
  await page.screenshot({ path: resolve(evidenceDir, '04-reviewed-intake.png') })
  await clickWithPointer(page, page.locator('#handover-intake-form button[type="submit"]'), 'Accept intake and request a human')
  await page.locator('#visitor-state').getByText('HUMAN PENDING', { exact: true }).waitFor({ timeout: 20_000 })

  await showStage(
    page,
    '5. Accepted intake reaches the application-owned operator view',
    'Only after validation does AI Fabric advance to HUMAN_PENDING. The operator receives the consented contact projection alongside the conversation.',
  )
  await page.locator('#refresh-queue').click()
  const queueItem = page.locator('.queue-item').first()
  await queueItem.waitFor({ timeout: 15_000 })
  await pointAt(page, page.locator('#operator-queue'), 'Open the waiting conversation')
  await queueItem.click()
  await page.locator('#operator-contact-email').getByText('visitor@example.test', { exact: true }).waitFor({ timeout: 15_000 })
  await page.locator('#operator-contact-name').getByText('Alex Morgan', { exact: true }).waitFor({ timeout: 15_000 })
  await page.locator('#operator-contact-phone').getByText('+44 20 7946 0958', { exact: true }).waitFor({ timeout: 15_000 })
  await page.screenshot({ path: resolve(evidenceDir, '05-operator-contact-projection.png') })

  await showStage(
    page,
    '6. The human explicitly claims response authority',
    'While HUMAN_ACTIVE, the operator can reply and AI orchestration remains paused for this conversation.',
  )
  await clickWithPointer(page, page.locator('#claim'), 'Claim response authority')
  await page.locator('#operator-state').getByText('HUMAN ACTIVE', { exact: true }).waitFor({ timeout: 15_000 })
  const operatorMessage = page.locator('#operator-message')
  await operatorMessage.fill('Hello Alex, I am the human operator. I can continue with you here.')
  await clickWithPointer(page, page.locator('#operator-form button[type="submit"]'), 'Send a human reply')
  await page.locator('#visitor-messages').getByText('Hello Alex, I am the human operator.', { exact: false }).waitFor({ timeout: 15_000 })

  await showStage(
    page,
    '7. Return to AI is explicit and authorized',
    'The operator releases control. AI Fabric completes the transition before another AI response is allowed.',
  )
  await visitorMessage.fill('Thank you. Please return me to the AI.')
  await clickWithPointer(page, page.locator('#visitor-form button[type="submit"]'), 'Reply in the human conversation')
  await page.locator('#operator-messages').getByText('Please return me to the AI', { exact: false }).waitFor({ timeout: 15_000 })
  await clickWithPointer(page, page.locator('#return-ai'), 'Return response authority to AI')
  await page.locator('#visitor-state').getByText('AI ACTIVE', { exact: true }).waitFor({ timeout: 15_000 })
  await visitorMessage.fill('Are you active again?')
  await clickWithPointer(page, page.locator('#visitor-form button[type="submit"]'), 'Verify AI can answer again')
  await page.locator('#visitor-messages .message[data-role="AI"]').nth(2).waitFor({ timeout: 75_000 })
  await hidePointer(page)
  await page.screenshot({ path: resolve(evidenceDir, '06-ai-resumed.png') })

  await showStage(
    page,
    'Typed intake proof passed',
    'Model-selected action · required email · optional contact · explicit consent · durable human authority · authorized AI resume',
    5200,
  )

  const result = await recording.finish()
  process.stdout.write(`${JSON.stringify(result)}\n`)
} catch (error) {
  await page.screenshot({ path: resolve(evidenceDir, 'FAILED.png'), fullPage: true }).catch(() => undefined)
  await recording.abort()
  throw error
}
