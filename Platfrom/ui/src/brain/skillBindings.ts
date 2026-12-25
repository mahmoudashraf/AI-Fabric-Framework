const originalPhases = ['PERFORMANCE', 'RELIABILITY'] as const
const engineeringPhases = [...originalPhases, 'MAINTAINABILITY', 'DEVOPS', 'ARCHITECTURE', 'CONTROLS'] as const
const improvementPhases = [...engineeringPhases, 'SQL_QUERIES', 'REQUEST_LATENCY', 'CODE_SIZE',
  'FRONTEND_WEIGHT', 'DELIVERY_PIPELINE'] as const
export const workerPhases = [...improvementPhases, 'LIVE_FUNCTIONS', 'FEATURE_GAPS', 'API_CONTRACTS',
  'CRITICAL_FLOW', 'DATA_INTEGRITY', 'BUSINESS_RULES', 'TEST_GAPS', 'AI_CODE_CLEANUP', 'ERROR_RECOVERY',
  'OBSERVABILITY', 'ENV_CONFIG', 'INTEGRATIONS', 'AI_QUALITY', 'PAYMENTS', 'RESOURCE_COST'] as const
type WorkerPhase = typeof workerPhases[number]
const workerMaps: readonly (readonly WorkerPhase[])[] = [workerPhases, improvementPhases, engineeringPhases, originalPhases]

// Display order and supported SOURCE contracts, never a default selection or a grant.
const reviews: Record<WorkerPhase, { label: string; name: string; version?: string; detail?: string }> = {
  PERFORMANCE: { label: 'Performance', name: 'performance-review' },
  RELIABILITY: { label: 'Reliability', name: 'reliability-review' },
  MAINTAINABILITY: { label: 'Code readability', name: 'maintainability-review', version: '0.1.0',
    detail: 'Naming and how easily readers can understand the code.' },
  DEVOPS: { label: 'Release readiness', name: 'devops-review', version: '0.1.0',
    detail: 'Delivery readiness from source evidence only. No live deployment check.' },
  ARCHITECTURE: { label: 'Architecture', name: 'architecture-review', version: '0.1.0' },
  CONTROLS: { label: 'Documented safeguards', name: 'control-evidence', version: '0.1.0',
    detail: 'Inventory only: existing defensive checks, CI attestations and test evidence. Documented claims are separate from observed evidence. Effectiveness is unverified.' },
  SQL_QUERIES: { label: 'SQL queries', name: 'sql-query-review', version: '0.1.0' },
  REQUEST_LATENCY: { label: 'Request latency', name: 'request-latency-review', version: '0.1.0' },
  CODE_SIZE: { label: 'Code size', name: 'code-size-review', version: '0.1.0' },
  FRONTEND_WEIGHT: { label: 'Frontend weight', name: 'frontend-weight-review', version: '0.1.0' },
  DELIVERY_PIPELINE: { label: 'Delivery pipeline', name: 'delivery-pipeline-review', version: '0.1.0' },
  LIVE_FUNCTIONS: { label: 'Functions in source', name: 'live-functions-review', version: '0.1.0',
    detail: 'Source evidence only. Availability and runtime behavior are unverified.' },
  FEATURE_GAPS: { label: 'Feature gaps', name: 'feature-gaps-review', version: '0.1.0' },
  API_CONTRACTS: { label: 'API contracts', name: 'api-contracts-review', version: '0.1.0' },
  CRITICAL_FLOW: { label: 'Critical flow', name: 'critical-flow-review', version: '0.1.0' },
  DATA_INTEGRITY: { label: 'Data integrity', name: 'data-integrity-review', version: '0.1.0' },
  BUSINESS_RULES: { label: 'Business rules', name: 'business-rules-review', version: '0.1.0' },
  TEST_GAPS: { label: 'Test gaps', name: 'test-gaps-review', version: '0.1.0' },
  AI_CODE_CLEANUP: { label: 'AI code cleanup', name: 'ai-code-cleanup-review', version: '0.1.0' },
  ERROR_RECOVERY: { label: 'Error recovery', name: 'error-recovery-review', version: '0.1.0' },
  OBSERVABILITY: { label: 'Observability', name: 'observability-review', version: '0.1.0' },
  ENV_CONFIG: { label: 'Environment configuration', name: 'env-config-review', version: '0.1.0' },
  INTEGRATIONS: { label: 'Integrations', name: 'integrations-review', version: '0.1.0' },
  AI_QUALITY: { label: 'AI quality', name: 'ai-quality-review', version: '0.1.0' },
  PAYMENTS: { label: 'Payments', name: 'payments-review', version: '0.1.0' },
  RESOURCE_COST: { label: 'Resource cost', name: 'resource-cost-review', version: '0.1.0' },
}

export function workerReview(target: string) {
  const phase = workerPhases.find(phase => phase === target)
  return phase && reviews[phase]
}

export const skillAccessMessage = 'Brain administrator access is required to change skill bindings.'
export type SkillBinding = {
  targetKind: 'TASK' | 'WORKER_PHASE'
  target: string
  name: string
  version: string
  digest: string
}
export type SkillOption = SkillBinding & {
  publisher: string
  description: string
  inputScope?: string
  requiredCapabilities?: string[]
  sizeBytes?: number
}

const record = (value: unknown): value is Record<string, unknown> =>
  Boolean(value && typeof value === 'object' && !Array.isArray(value))

// Only a supported target and immutable package identity can carry selection consent.
function isBinding(value: unknown): value is SkillBinding {
  return record(value) && typeof value.target === 'string'
    && (value.targetKind === 'TASK' && ['journey-interpret', 'journey-plan'].includes(value.target)
    || value.targetKind === 'WORKER_PHASE' && !!workerReview(value.target))
    && typeof value.name === 'string' && !!value.name.trim() && value.name.length <= 64
    && typeof value.version === 'string' && !!value.version.trim() && value.version.length <= 64
    && typeof value.digest === 'string' && /^[a-f0-9]{64}$/.test(value.digest)
}

export function skillPin({ targetKind, target, name, version, digest }: SkillBinding): SkillBinding {
  return { targetKind, target, name, version, digest }
}

export const skillId = (binding: SkillBinding) => JSON.stringify(skillPin(binding))
export const skillTarget = (binding: SkillBinding) =>
  binding.targetKind === 'TASK' ? `Task: ${binding.target}`
    : `External worker: ${binding.target} source phase (${workerReview(binding.target)?.label})`

// Order SOURCE pins independently of catalogue, click or release order. Leave TASK slots alone.
export function orderedWorkerPins(pins: SkillBinding[]) {
  const position = (pin: SkillBinding) => workerPhases.findIndex(phase => phase === pin.target)
  const workers = pins.filter(pin => pin.targetKind === 'WORKER_PHASE').sort((a, b) => position(a) - position(b))
  let index = 0
  return pins.map(pin => pin.targetKind === 'WORKER_PHASE' ? workers[index++] : pin)
}

function isOption(item: unknown): item is SkillOption {
  return record(item)
    && typeof item.publisher === 'string' && !!item.publisher.trim() && typeof item.description === 'string'
    && (item.inputScope === undefined || typeof item.inputScope === 'string')
    && (item.requiredCapabilities === undefined || Array.isArray(item.requiredCapabilities)
      && item.requiredCapabilities.every(capability => typeof capability === 'string'))
    && (item.sizeBytes === undefined || typeof item.sizeBytes === 'number' && Number.isSafeInteger(item.sizeBytes) && item.sizeBytes >= 0)
    && isBinding(item)
}

export function skillOptions(value: unknown): SkillOption[] | undefined {
  if (!Array.isArray(value) || !value.every(isOption)) return undefined
  const versions = value.map(item => JSON.stringify([item.targetKind, item.target, item.name, item.version]))
  if (new Set(versions).size !== versions.length) return undefined
  // An approval for another method or scope is not consent for this SOURCE phase.
  // Keep saved pins readable even if their version is no longer selectable.
  return value.filter(option => {
    if (option.targetKind === 'TASK') return true
    const review = workerReview(option.target)
    return review && option.name === review.name && (!review.version || option.version === review.version)
      && (option.inputScope === undefined || option.inputScope === 'SOURCE')
  })
}

export function readSkillBindings(behavior: unknown, kind?: SkillBinding['targetKind']): SkillBinding[] {
  const pins = record(behavior) ? behavior.skillBindings : undefined
  if (pins === undefined) return []
  if (!Array.isArray(pins) || !pins.every(isBinding) || new Set(pins.map(pin => pin.targetKind + ':' + pin.target)).size !== pins.length) {
    throw new Error('Skill bindings are incomplete or conflicting. Review the saved configuration before editing.')
  }
  const selected = pins.filter(pin => !kind || pin.targetKind === kind).map(skillPin)
  return kind === 'WORKER_PHASE' ? orderedWorkerPins(selected) : selected
}

export function setSkill(bindings: SkillBinding[], target: string, next: SkillBinding | null) {
  const remaining = bindings.filter(pin => pin.target !== target)
  if (!next) return remaining
  const updated = bindings.some(pin => pin.target === target)
    ? bindings.map(pin => pin.target === target ? skillPin(next) : pin)
    : [...remaining, skillPin(next)]
  return next.targetKind === 'WORKER_PHASE' ? orderedWorkerPins(updated) : updated
}

// Re-read the other editor's pins from the latest draft. Never send catalogue metadata or rendered text.
export function withSkillBindings(behavior: Record<string, unknown>, kind: SkillBinding['targetKind'], pins: SkillBinding[]) {
  const existing = readSkillBindings(behavior)
  const replacements = new Map(pins.map(pin => [pin.target, skillPin(pin)]))
  const merged = existing.flatMap(pin => {
    if (pin.targetKind !== kind) return [pin]
    const replacement = replacements.get(pin.target)
    replacements.delete(pin.target)
    return replacement ? [replacement] : []
  })
  merged.push(...replacements.values())
  const result = { ...behavior }
  if (existing.length || merged.length) {
    for (const key of ['managedTasks', 'workflowAssistance', 'specialistAssistance']) {
      const config = result[key]
      if (!record(config)) continue
      const { compiled: _compiled, contentHash: _hash, ...authored } = config
      result[key] = authored
    }
  }
  if (merged.length) result.skillBindings = kind === 'WORKER_PHASE' ? orderedWorkerPins(merged) : merged
  else if (existing.length) delete result.skillBindings
  return result
}

export function skillBlock(pins: SkillBinding[], options: SkillOption[] | undefined) {
  const missing = pins.find(pin => !options?.some(option => skillId(option) === skillId(pin)))
  return missing ? `${skillTarget(missing)}: the selected skill version is unavailable. Refresh the catalogue, replace it or remove the binding.` : null
}

export function availableWorkerMap(options: SkillOption[] | undefined) {
  return workerMaps.find(phases => phases.every(phase =>
    options?.some(option => option.targetKind === 'WORKER_PHASE' && option.target === phase)))
}

export function visibleWorkerPhases(pins: SkillBinding[], options: SkillOption[] | undefined) {
  const available = availableWorkerMap(options) ?? originalPhases
  return workerPhases.filter(phase => available.includes(phase) || pins.some(pin => pin.target === phase))
}

// SOURCE authorizes a whole method map. Validate every pin, including withdrawn ones,
// before saving; neither the number of visible controls nor the catalogue grants consent.
export function workerSkillBlock(pins: SkillBinding[], options: SkillOption[] | undefined) {
  if (!pins.length) return null
  const missing = skillBlock(pins, options)
  if (missing) return missing
  const exact = (phases: readonly WorkerPhase[]) => pins.length === phases.length
    && phases.every(phase => pins.some(pin => pin.targetKind === 'WORKER_PHASE' && pin.target === phase))
  if (workerMaps.some(exact)) return null
  const available = availableWorkerMap(options)
  if (available === workerPhases) return 'Select a complete set of 2, 6, 11 or 26 skills, or none.'
  if (available === improvementPhases) return 'Select Performance and Reliability together, the six engineering skills, all eleven skills, or none.'
  if (available === engineeringPhases) return 'Select Performance and Reliability together, all six engineering skills, or none.'
  if (pins.some(pin => !originalPhases.some(phase => phase === pin.target)))
    return 'The six-phase review is unavailable. Remove the additional phases to keep only Performance and Reliability, or remove all skills.'
  return 'Select or remove both PERFORMANCE and RELIABILITY before saving the source review.'
}
