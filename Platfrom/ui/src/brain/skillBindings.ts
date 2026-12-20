export const workerPhases = ['PERFORMANCE', 'RELIABILITY'] as const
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
    || value.targetKind === 'WORKER_PHASE' && workerPhases.some(phase => phase === value.target))
    && typeof value.name === 'string' && !!value.name.trim() && value.name.length <= 64
    && typeof value.version === 'string' && !!value.version.trim() && value.version.length <= 64
    && typeof value.digest === 'string' && /^[a-f0-9]{64}$/.test(value.digest)
}

export function skillPin({ targetKind, target, name, version, digest }: SkillBinding): SkillBinding {
  return { targetKind, target, name, version, digest }
}

export const skillId = (binding: SkillBinding) => JSON.stringify(skillPin(binding))
export const skillTarget = (binding: SkillBinding) =>
  binding.targetKind === 'TASK' ? `Task: ${binding.target}` : `External worker: ${binding.target} source phase`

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
  return value
}

export function readSkillBindings(behavior: unknown, kind?: SkillBinding['targetKind']): SkillBinding[] {
  const pins = record(behavior) ? behavior.skillBindings : undefined
  if (pins === undefined) return []
  if (!Array.isArray(pins) || !pins.every(isBinding) || new Set(pins.map(pin => pin.targetKind + ':' + pin.target)).size !== pins.length) {
    throw new Error('Skill bindings are incomplete or conflicting. Review the saved configuration before editing.')
  }
  return pins.filter(pin => !kind || pin.targetKind === kind).map(skillPin)
}

export function setSkill(bindings: SkillBinding[], target: string, next: SkillBinding | null) {
  const remaining = bindings.filter(pin => pin.target !== target)
  if (!next) return remaining
  return bindings.some(pin => pin.target === target)
    ? bindings.map(pin => pin.target === target ? skillPin(next) : pin)
    : [...remaining, skillPin(next)]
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
  if (merged.length) result.skillBindings = merged
  else if (existing.length) delete result.skillBindings
  return result
}

export function skillBlock(pins: SkillBinding[], options: SkillOption[] | undefined) {
  const missing = pins.find(pin => !options?.some(option => skillId(option) === skillId(pin)))
  return missing ? `${skillTarget(missing)}: the selected skill version is unavailable. Refresh the catalogue, replace it or remove the binding.` : null
}
