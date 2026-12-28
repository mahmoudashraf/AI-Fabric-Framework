// Runs on the independent operator workstation. Never distribute signing keys to a Brain.
import { randomUUID } from 'node:crypto'
import { lstatSync } from 'node:fs'
import { isAbsolute } from 'node:path'
import { pathToFileURL } from 'node:url'
import { setTimeout as delay } from 'node:timers/promises'

const root = '/api/platform/brain-upgrades/runs/'
function check(ok, message) {
  if (!ok) throw new Error('FLEET_' + message)
}

// The deployment adapter owns host observations, verified client changes and the
// application journey. The API checks each signature, scope, revision and target again.
export function allowedSteps(report) {
  const { run, items, evidence } = report
  if (['PAUSED', 'VERIFIED', 'CANCELLED', 'ROLLED_BACK', 'SUPERSEDED'].includes(run.state)) return []
  check(run.approvedBy && evidence.some(e => e.phase === 'EXECUTE' && e.actor === run.approvedBy),
    'NOT_APPROVED_FOR_AUTOMATION')
  const item = items.find(i => i.state !== 'VERIFIED')
  check(item && item.mode !== 'SEPARATE_TO_EMBEDDED', 'INVALID_CANARY')
  check(!evidence.some(e => e.phase.startsWith('FORCE_') || e.phase.startsWith('STOP_WORK_')),
    'MANUAL_INTERVENTION')
  if (run.state === 'RUNNING' && !item.newRelease) {
    if (item.state === 'PREFLIGHT') return ['drain']
    if (item.state === 'DRAINING') return ['apply']
    if (item.state === 'CHECK_CURRENT') return ['verify']
  }
  if (run.state === 'FAILED' && item.state === 'FAILED' && item.newRelease && !item.rollbackRelease &&
      ['JOURNEY_FAILED', 'RELEASE_NOT_VERIFIED', 'LIVE_VERIFICATION_FAILED'].includes(item.reason)) {
    return ['rollback']
  }
  if (item.newRelease && ['APPLYING', 'VERIFYING', 'ROLLING_BACK'].includes(run.state) &&
      ['APPLYING', 'VERIFYING', 'ROLLING_BACK'].includes(item.state)) {
    if (item.reason?.startsWith('REINDEX_') || item.reason?.endsWith('_CHECK_REQUIRED')) return []
    return item.rollbackRelease ? ['bind', 'verify'] : ['bind', 'verify', 'fail']
  }
  return []
}

export async function advance({ request, observe }, id, scope) {
  check(/^fleet-[a-z0-9-]{1,50}$/.test(id) && /^[a-f0-9]{64}$/.test(scope), 'INVALID_SCOPE')
  const path = root + id
  const report = await request(path)
  const { run } = report
  check(run.id === id && run.scopeHash === scope, 'SCOPE_DRIFT')
  if (run.state === 'PREFLIGHT') return 'WAIT'
  const actions = allowedSteps(report)
  if (!actions.length) return run.state === 'VERIFIED' ? 'VERIFIED' : 'STOP'
  const item = report.items.find(i => i.state !== 'VERIFIED')
  check(/^item-[a-z0-9-]{1,50}$/.test(item.id), 'INVALID_ITEM')
  const revision = run.revision
  const operationKey = randomUUID()
  const decision = await observe({ report, item, actions: [...actions], operationKey })
  if (decision?.action === 'wait') return 'WAIT'
  const { action, observation } = decision ?? {}
  check(actions.includes(action) && observation?.signature && observation.payload, 'SIGNED_STEP_REQUIRED')
  // A pause or manual step during a long observation invalidates this decision.
  const fresh = (await request(path)).run
  check(fresh.id === id && fresh.scopeHash === scope && fresh.revision === revision, 'STALE_OBSERVATION')
  const result = await request(path + '/items/' + item.id + '/' + action,
    { revision, operationKey, scopeHash: scope, observation })
  check(result.run.id === id && result.run.scopeHash === scope && result.run.revision === revision + 1,
    'UNCONFIRMED_STEP')
  return 'NEXT'
}

export async function run(adapter, id, scope) {
  const deadline = Date.now() + 25 * 60 * 1000
  for (let step = 0; step < 320 && Date.now() < deadline; step++) {
    const outcome = await advance(adapter, id, scope)
    if (outcome === 'VERIFIED') return
    check(outcome !== 'STOP', 'REVIEW_REQUIRED')
    if (outcome === 'WAIT') await delay(5000)
  }
  throw new Error('FLEET_REVIEW_REQUIRED')
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [, , file, id, scope] = process.argv
  try {
    // Only the operator selects a locally installed adapter. Never load code from a plan.
    const stat = lstatSync(file)
    check(isAbsolute(file) && stat.isFile() && stat.uid === process.getuid() &&
      (stat.mode & 0o077) === 0, 'PRIVATE_ADAPTER_REQUIRED')
    await run(await import(pathToFileURL(file).href), id, scope)
  } catch (error) {
    console.error(/^FLEET_[A-Z_]+$/.test(error.message) ? error.message : 'FLEET_REVIEW_REQUIRED')
    process.exitCode = 1
  }
}
