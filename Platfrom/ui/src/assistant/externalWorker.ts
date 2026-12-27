import type { McpConnection } from '../mcp/types'

export const workerCommands = [
  ['startAction', 'Start', 'Write'], ['steerAction', 'Steer', 'Write'],
  ['statusAction', 'Status', 'Read'], ['cancelAction', 'Cancel', 'Write'],
] as const
export const workerLimits = [
  ['revision', 'Binding revision', 2147483647], ['maxSteers', 'Steering commands', 1000],
  ['maxCalls', 'Total model calls', 10000], ['maxTokens', 'Total tokens', 100000000],
  ['maxCostMicros', 'Cost ceiling (micros)', 1000000000], ['maxEvents', 'Event count', 100000],
  ['maxEventBytes', 'Bytes per event', 262144], ['gapSeconds', 'Replay gap (seconds)', 86400],
  ['retentionSeconds', 'Retention (seconds)', 31536000],
] as const
export const workerFields = [
  ['bindingId', 'Binding ID', 128], ['applicationSubject', 'Application subject', 200],
  ['workerKeyId', 'Event key ID', 128], ['deliveryKeyId', 'Delivery key ID', 128],
  ['deliveryUrl', 'Delivery URL', 2048],
] as const

export type Worker = Record<typeof workerCommands[number][0] | typeof workerFields[number][0], string>
  & Record<typeof workerLimits[number][0], number>
  & { decisionProfile?: { id: 'adaptive.v1' | 'adaptive.v2'; decisionDigest: string; outcomeDigest: string } }
export function newWorker(): Worker {
  return {
    bindingId: '', revision: 1, applicationSubject: '', workerKeyId: '', deliveryKeyId: '', deliveryUrl: '',
    startAction: '', steerAction: '', statusAction: '', cancelAction: '',
    maxSteers: 4, maxCalls: 24, maxTokens: 500000, maxCostMicros: 100000, maxEvents: 500,
    maxEventBytes: 32768, gapSeconds: 60, retentionSeconds: 604800,
  }
}

const record = (value: unknown): value is Record<string, unknown> => Boolean(value && typeof value === 'object' && !Array.isArray(value))
export function isWorker(value: unknown): value is Worker {
  if (!record(value)) return false
  if ('decisionProfile' in value) {
    const profile = value.decisionProfile
    if (!record(profile) || Object.keys(profile).length !== 3
      || (profile.id !== 'adaptive.v1' && profile.id !== 'adaptive.v2')
      || ![profile.decisionDigest, profile.outcomeDigest].every(d => typeof d === 'string' && /^sha256:[a-f0-9]{64}$/.test(d))) return false
  }
  return Object.keys(value).length === Object.keys(newWorker()).length + ('decisionProfile' in value ? 1 : 0)
    && [...workerCommands, ...workerFields].every(([key]) => typeof value[key] === 'string')
    && workerLimits.every(([key]) => typeof value[key] === 'number')
}

export function workerActions(worker: Worker) {
  return {
    readActions: [worker.statusAction].filter(Boolean),
    writeActions: [worker.startAction, worker.steerAction, worker.cancelAction].filter(Boolean),
  }
}

export type WorkerTool = {
  action: string; tool: string; schema: string; mode: 'Read' | 'Write'; connection: McpConnection
}

export function workerTools(deploymentId: string, config: unknown, connections: McpConnection[]): WorkerTool[] {
  if (!record(config) || !Array.isArray(config.actions)) return []
  return config.actions.flatMap((action): WorkerTool[] => {
    if (!record(action) || action.enabled !== true || action.adapterType !== 'mcp-tool'
      || action.anonymousAllowed !== false || action.requiresConfirmation !== false
      || typeof action.name !== 'string' || action.name === 'worker_record_proposal'
      || !record(action.execution) || action.execution.adapterType !== 'mcp-tool'
      || !record(action.execution.retry) || action.execution.retry.maxAttempts !== 1) return []
    const pin = action.execution.mcp
    if (!record(pin) || typeof pin.toolName !== 'string' || !pin.toolName.trim() || pin.schemaDriftPolicy !== 'BLOCK_RELEASE'
      || typeof pin.toolSchemaHash !== 'string' || !/^sha256:[a-f0-9]{64}$/.test(pin.toolSchemaHash)) return []
    const connection = connections.find(item => item.id === pin.connectionId && item.deploymentId === deploymentId
      && item.connectionModel === 'BUSINESS' && item.status === 'ACTIVE' && ['CONFIGURED', 'CONNECTED'].includes(item.authStatus)
      && item.revision === pin.connectionRevision && item.serverRef === pin.serverRef && item.targetProfileId === pin.targetProfileId
      && item.allowedTargetProfileIds?.includes(item.targetProfileId) && item.lastDiscoveryId)
    if (!connection || !['READ', 'WRITE_ONLY', 'READ_WRITE'].includes(String(action.accessMode))) return []
    return [{ action: action.name, tool: pin.toolName, schema: pin.toolSchemaHash, connection,
      mode: action.accessMode === 'READ' ? 'Read' : 'Write' }]
  })
}

export function validDeliveryUrl(url: string) {
  try {
    const { hostname, pathname } = new URL(url)
    return url.length <= 2048 && hostname.length <= 253
      && /^[a-z][a-z0-9-]*(?:\.[a-z0-9][a-z0-9-]*)*\.[a-z]{2,63}$/.test(hostname)
      && !/\.(localhost|local|internal|lan|home|invalid)$/.test(hostname)
      && [`https://${hostname}${pathname}`, `https://${hostname}:443${pathname}`].includes(url)
      && /^[A-Za-z0-9/_~.-]*\/events$/.test(pathname) && !pathname.includes('//')
  } catch { return false }
}

export function workerError(worker: Worker, tools: WorkerTool[], enabled: boolean) {
  if (worker.decisionProfile && (worker.maxSteers > 6 || worker.maxEvents <= worker.maxSteers))
    return 'Adaptive reviews allow up to six steering commands and need one more event than commands.'
  if (worker.decisionProfile?.id === 'adaptive.v2' && (worker.maxEventBytes < 8192 || worker.maxEventBytes > 32768))
    return 'Adaptive discovery requires 8192 to 32768 bytes per event.'
  if (![worker.bindingId, worker.workerKeyId, worker.deliveryKeyId].every(id => /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/.test(id))
    || worker.workerKeyId === worker.deliveryKeyId) return 'A binding ID and two different signing key IDs are required.'
  if (!/^[A-Za-z0-9][A-Za-z0-9._:@/-]{0,199}$/.test(worker.applicationSubject)) return 'An exact application subject is required.'
  if (!validDeliveryUrl(worker.deliveryUrl)) return 'Delivery requires a public HTTPS /events URL without credentials, query or fragment.'
  if (workerLimits.some(([key, , max]) => !Number.isInteger(worker[key]) || worker[key] < 1 || worker[key] > max)
    || worker.retentionSeconds < worker.gapSeconds) return 'Run limits must be positive and retention must cover the replay gap.'
  if (new Set(workerCommands.map(([key]) => worker[key]).filter(Boolean)).size !== 4) return 'Four distinct command mappings are required.'
  if (enabled) {
    const selected = workerCommands.map(([key, , mode]) => tools.find(item => item.action === worker[key] && item.mode === mode))
    if (selected.some(item => !item) || new Set(selected.map(item => item?.connection.id)).size !== 1
      || new Set(selected.map(item => item?.tool)).size !== 4) return 'All commands must use distinct, preauthorized tools on one current business connection.'
  }
  return null
}
