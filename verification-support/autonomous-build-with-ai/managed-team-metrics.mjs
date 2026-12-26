import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

function median(values) {
  const sorted = values.toSorted((a, b) => a - b)
  if (!sorted.length) return null
  const i = Math.floor(sorted.length / 2)
  return (sorted[i] + sorted[(sorted.length - 1) - i]) / 2
}

// Include incomplete attempts in the denominator. Never print queries, identifiers or credentials.
export function compare(records) {
  const groups = new Map()
  const turns = new Set()
  for (const row of records) {
    const { trial, size, input, turn, usage, latency } = row
    if (!['control','candidate','retry1','retry2','retry3','repaired','reviewed','longstage','finalstage','proof','progressive','routed','renewed','production'].includes(trial) ||
        !['simple','large'].includes(size) || !['BOUNDED','AUTONOMOUS'].includes(input))
      throw Error('Unidentified sample')
    if (turn && turns.has(turn)) throw Error('Duplicate turn')
    if (turn) turns.add(turn)
    const key = [size,input,trial].join('/')
    if (!groups.has(key)) groups.set(key, { ms: [], calls: [], firstMs: [], actions: [], corrections: [],
      providerCalls: [], inputTokens: [], outputTokens: [], unmatchedCalls: 0, incompleteDiagnostics: 0, failed: 0 })
    const g = groups.get(key)
    const requireReply = ['reviewed','longstage','finalstage','proof','progressive','routed','renewed','production'].includes(trial)
    if (turn && row.restored === true && !row.failure && row.saves === 1 &&
        (requireReply ? row.reviewPresented === true : row.reviewPresented !== false) &&
        row.status === (input === 'BOUNDED' ? 'SAVED' : 'COMPLETE') &&
        (trial === 'control' || (row.manager === true &&
          row.assignments?.some(a => a.profile === 'responses'))) &&
        usage?.writes === 1 && Number.isInteger(usage.modelCalls) && usage.modelCalls > 0 &&
        Number.isFinite(latency) && latency > 0) {
      g.ms.push(latency)
      g.calls.push(usage.modelCalls)
      // A billed provider request is not necessarily a planner decision. Do not
      // infer a provider count from an incomplete trace or a workflow limit.
      if (Number.isSafeInteger(row.measuredCalls) && row.measuredCalls >= 0 && row.dropped === 0) {
        g.providerCalls.push(row.measuredCalls)
        if (row.measuredCalls !== usage.modelCalls) g.unmatchedCalls++
        if (row.measuredCalls > 0 && Array.isArray(row.tokens) && row.tokens.length === row.measuredCalls &&
            row.tokens.every(pair => Array.isArray(pair) && pair.length === 2 &&
              pair.every(count => Number.isSafeInteger(count) && count >= 0))) {
          g.inputTokens.push(row.tokens.reduce((total, [tokens]) => total + tokens, 0))
          g.outputTokens.push(row.tokens.reduce((total, [, tokens]) => total + tokens, 0))
        }
      } else g.incompleteDiagnostics++
      if (Number.isFinite(row.first) && row.first > 0 && row.first <= latency) g.firstMs.push(row.first)
      for (const field of ['actions', 'corrections']) {
        if (Number.isInteger(usage[field]) && usage[field] >= 0) g[field].push(usage[field])
      }
    } else {
      g.failed++
    }
  }
  return Object.fromEntries([...groups].sort(([a], [b]) => a.localeCompare(b)).map(([key, group]) => {
    const control = groups.get(key.replace(/[^/]+$/, 'control'))
    const ms = median(group.ms)
    const base = median(control?.ms ?? [])
    const deltaPct = base && ms ? Number((100 * (ms / base - 1)).toFixed(1)) : null
    const calls = median(group.calls)
    const baseCalls = median(control?.calls ?? [])
    return [key, { ...group, passed: group.ms.length, medianMs: ms, medianCalls: calls, deltaPct,
      deltaCalls: calls && baseCalls ? calls - baseCalls : null,
      medianProviderCalls: median(group.providerCalls),
      medianInputTokens: median(group.inputTokens), medianOutputTokens: median(group.outputTokens),
      medianFirstMs: median(group.firstMs), medianActions: median(group.actions),
      medianCorrections: median(group.corrections) }]
  }))
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const files = process.argv.slice(2)
  if (!files.length) throw Error('Specify matched private samples')
  const rows = files.map(file => {
    const match = /01086-(\w+)-(simple|large)-(\d+)-(BOUNDED|AUTONOMOUS)\.json$/.exec(file)
    if (!match) throw Error('Unexpected sample file name')
    const [,trial,size,,input] = match
    const row = JSON.parse(readFileSync(file))
    if ((row.trial && row.trial !== trial) || (row.size && row.size !== size) ||
        (row.input && row.input !== input)) throw Error('Sample identity changed')
    return { ...row, trial, size, input }
  })
  console.log(JSON.stringify(compare(rows), null, 2))
}
