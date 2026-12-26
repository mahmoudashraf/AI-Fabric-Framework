import { useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Alert, Box, Button, Checkbox, Chip, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle,
  Divider, IconButton, MenuItem, Stack, TextField, Tooltip, Typography } from '@mui/material'
import { CloudUploadRounded, DownloadRounded, RefreshRounded } from '@mui/icons-material'
import { platformRequest } from '../api/platformApi'
import { usePlatformAuth } from '../auth/PlatformAuthProvider'

type Target = { deploymentId: string; name: string; customerId: string; targetId: string | null; environment: string; connector?: string
  releaseId: string | null; verifiedRelease: string | null; verifiedAt: string | null; framework: string | null; disposition: string }
type Run = { id: string; revision: number; state: string; environment: string; scopeHash: string; updatedAt: string }
type Item = { id: string; deploymentId: string; sourceRelease: string; sourceFramework: string; newRelease?: string; desiredVersion?: string
  rollbackRelease?: string; state: string; reason?: string; changedFields: string; mode: string; targetId: string }
type Report = { run: Run; items: Item[]; manifest: { framework: string; service: string; runtime: { index: string } }
  evidence: { revision: number; phase: string; outcome: string; at: string; freeMiB?: number; requiredMiB?: number; outageSeconds?: number }[] }
type Inventory = { targets: Target[]; runs: Run[]; signingConfigured: boolean }
type Signed = { payload: string; signature: string }
const root = '/api/platform/brain-upgrades'
const label = (s: string) => s.replace(/^FLEET_/, '').toLowerCase().replace(/_/g, ' ')
const date = (s: string) => new Date(s).toLocaleString()
const line = { direction: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 1 } as const
const control: Record<string,string> = { approve: 'Approve plan', start: 'Start canary', pause: 'Pause', cancel: 'Cancel plan',
  fail: 'Record failed check', release: 'Confirm original restored', reindex: 'Reindex approved documents',
  recheck: 'Recheck and restart upgrade',
  resume: 'Resume', drain: 'Prepare drain', apply: 'Apply upgrade', verify: 'Check release', rollback: 'Restore previous release' }
const itemActions = ['drain','apply','recheck','reindex','verify','rollback','release','fail']
function reasonLabel(reason: string) {
  const count = /^REINDEX_(\d+)_OF_(\d+)$/.exec(reason)
  return count ? `${count[1]} of ${count[2]} documents indexed` : label(reason)
}

function download(report: Report) {
  const link = document.createElement('a')
  link.href = URL.createObjectURL(new Blob([JSON.stringify(report, null, 2)], { type: 'application/json' }))
  link.download = report.run.id + '.json'
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}

export function BrainFleetPage() {
  const { session } = usePlatformAuth()
  const [environment, setEnvironment] = useState('all')
  const [filter, setFilter] = useState('all')
  const [selected, setSelected] = useState<Target[]>([])
  const [runId, setRunId] = useState('')
  const [signed, setSigned] = useState<{ file: string; data: Signed }>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirm, setConfirm] = useState('')
  const retry = useRef({ body: '', key: '' })
  const inventory = useQuery({ queryKey: ['fleet', session?.actorId], gcTime: 0, retry: false,
    queryFn: ({ signal }) => platformRequest<Inventory>(root + '/inventory', { signal }) })
  const report = useQuery<Report>({ queryKey: ['fleet-report', session?.actorId, runId], gcTime: 0, retry: false, enabled: !!runId,
    refetchInterval: query => ['AWAITING_HOST','AWAITING_CHECKS','RESTORING'].includes(query.state.data?.run.state ?? '') ? 5000 : false,
    queryFn: ({ signal }) => platformRequest<Report>(root + '/runs/' + encodeURIComponent(runId), { signal }) })
  const refresh = () => { void inventory.refetch(); if (runId) void report.refetch() }
  const open = (id: string) => { setRunId(id); setSigned(undefined); setError(''); setSelected([]); setConfirm('') }
  const plan = report.data
  const run = plan?.run
  const next = plan?.items.find(item => item.state !== 'VERIFIED')
  const running = run?.state === 'RUNNING'
  const pending = !!next?.newRelease
  const actions: string[] = []
  const placement = plan?.items[0]?.mode === 'SEPARATE_TO_EMBEDDED'
  if (placement && run?.state === 'AWAITING_HOST') actions.push('cancel')
  if (!placement && run && next && !['VERIFIED', 'CANCELLED', 'ROLLED_BACK'].includes(run.state)) {
    if (run.state === 'PREFLIGHT') actions.push('approve')
    if (run.state === 'APPROVED') actions.push('start')
    if (running && next.state === 'PREFLIGHT') actions.push('drain')
    if (running && next.state === 'DRAINING') actions.push('apply')
    if (next.state === 'DRAINING') actions.push('release')
    if (pending && ['VERIFYING','ROLLING_BACK'].includes(run.state) && next.reason?.startsWith('REINDEX_'))
      actions.push('reindex')
    if (pending && !next.rollbackRelease && (next.reason === 'INDEX_CHECK_REQUIRED' || next.reason === 'MOUNT_CHECK_REQUIRED')) {
      if (run.state === 'VERIFYING') actions.push('recheck')
    } else if (pending && !next.rollbackRelease && next.state !== 'FAILED') actions.push('fail')
    if ((running && next.state === 'CHECK_CURRENT') || pending) actions.push('verify')
    if (next.state === 'FAILED' && pending && !next.rollbackRelease) actions.push('rollback')
    if (['RUNNING','VERIFYING','APPLYING','ROLLING_BACK'].includes(run.state)) actions.push('pause')
    if (run.state === 'PAUSED') actions.push('resume')
    if (!pending && next.state !== 'DRAINING') actions.push('cancel')
  }
  async function upload(file?: File) {
    setSigned(undefined)
    if (!file) return
    try {
      if (file.size > 65536) throw new Error()
      const { payload, signature } = JSON.parse(await file.text())
      if (typeof payload !== 'string' || typeof signature !== 'string') throw new Error()
      setSigned({ file: file.name, data: { payload, signature } }); setError('')
    } catch { setError('Invalid signed document.') }
  }
  async function send(op: string, target?: Target) {
    if (busy) return
    setBusy(true); setError(''); setConfirm('')
    const perItem = itemActions.includes(op)
    const path = target ? '/placements' : placement && op === 'cancel' ? '/placements/' + runId + '/cancel'
      : op === 'preview' ? '/plans' : op === 'approve' ? '/plans/' + runId + '/approve'
      : '/runs/' + runId + (perItem ? '/items/' + next?.id : '') + '/' + op
    const command = target ? { deploymentId: target.deploymentId, targetId: target.targetId, releaseId: target.releaseId }
      : op === 'preview'
      ? { release: signed?.data, targets: selected.map(({ deploymentId, targetId, releaseId }) => ({ deploymentId, targetId, releaseId })) }
      : { revision: run?.revision, scopeHash: run?.scopeHash, observation: perItem ? signed?.data : undefined }
    const body = path + JSON.stringify(command)
    if (retry.current.body !== body) retry.current = { body, key: crypto.randomUUID() }
    try {
      const result = await platformRequest<Report>(root + path, { method: 'POST', body: JSON.stringify({
        ...command, operationKey: retry.current.key }) }, 'default', undefined, { timeoutMs: 90000 })
      open(result.run.id)
      void inventory.refetch()
      if (result.run.id === runId) void report.refetch()
    } catch (err) {
      setError(err instanceof Error && /^FLEET_[A-Z_]+$/.test(err.message) ? label(err.message)
        : 'Could not confirm this operation. Refresh the release record before retrying.')
    } finally { setBusy(false) }
  }
  if (inventory.isError) return <Alert severity="error" action={<Button onClick={refresh}>Retry</Button>}>Fleet unavailable</Alert>
  if (!inventory.data) return <CircularProgress aria-label="Loading Brain fleet" />
  const { targets, runs, signingConfigured } = inventory.data
  const visible = targets.filter(t => (environment === 'all' || t.environment === environment) &&
    (filter === 'all' || (filter === 'ready') === (t.disposition === 'LIVE_CHECK_REQUIRED')))
  const filePicker = <Button startIcon={<CloudUploadRounded />} component="label" disabled={busy} sx={{ overflowWrap: 'anywhere' }}>
    {signed?.file || (runId ? 'Signed observation' : 'Signed release')}
    <input type="file" accept=".json" hidden onChange={event => { void upload(event.target.files?.[0]); event.target.value = '' }} />
  </Button>
  return <Stack spacing={2} sx={{ maxWidth: 1180, mx: 'auto', p: { xs: 1, md: 3 }, overflowWrap: 'anywhere' }}>
    <Stack {...line}>
      <Typography component="h1" variant="h5" fontWeight={700} sx={{ flexGrow: 1 }}>Brain fleet</Typography>
      <TextField size="small" select label="Campaign" value={runId} onChange={e => open(e.target.value)} disabled={busy}
        sx={{ width: 285, maxWidth: '100%' }}>
        <MenuItem value="">New plan</MenuItem>
        {runs.map(r => <MenuItem key={r.id} value={r.id}>{label(r.state)} · {date(r.updatedAt)}</MenuItem>)}
      </TextField>
      <Tooltip title="Refresh releases"><IconButton aria-label="Refresh releases" onClick={refresh} disabled={busy}><RefreshRounded /></IconButton></Tooltip>
    </Stack>
    {!signingConfigured && <Alert severity="info">Read only. No release signer configured.</Alert>}
    {error && <Alert severity="error">{error}</Alert>}
    {runId ? report.isError ? <Alert severity="warning">Campaign unavailable</Alert> : !plan || !run ?
      <CircularProgress aria-label="Loading campaign" /> : <>
      <Stack {...line}><Button onClick={() => open('')} disabled={busy}>Inventory</Button>
        <Typography variant="h6">{run.environment} · {plan.manifest.framework}</Typography>
        <Chip label={label(run.state)} color={run.state === 'VERIFIED' ? 'success' : 'default'} />
        <Tooltip title="Download audit report"><IconButton aria-label="Download audit report" onClick={() => download(plan)}><DownloadRounded /></IconButton></Tooltip>
      </Stack>
      <Typography variant="body2">{plan.manifest.service} · {plan.manifest.runtime.index}</Typography>
      <Typography variant="body2" color="text.secondary">Review {run.revision} · {run.scopeHash}</Typography>
      <Stack divider={<Divider />}>{plan.items.map((i, index) => <Stack key={i.id} spacing={0.5} py={1.5}>
        <Stack {...line}><Typography fontWeight={600}>{index === 0 ? 'Canary' : index + 1} · {i.deploymentId}</Typography>
          <Chip size="small" label={label(i.state)} />{i.reason && <Typography>{reasonLabel(i.reason)}</Typography>}</Stack>
        <Typography variant="body2">{i.targetId} · {label(i.mode)} · {i.sourceFramework} → {plan.manifest.framework}</Typography>
        {i.desiredVersion && <Typography variant="body2">Target version: {i.desiredVersion}</Typography>}
        {placement ? <Typography variant="body2">Release: {i.sourceRelease} · Standalone to embedded</Typography> :
          <Typography variant="body2">Previous: {i.sourceRelease} · New: {i.newRelease ?? 'Pending'} · Rollback: {i.rollbackRelease ?? 'Not requested'}</Typography>}
        <Typography variant="body2" color={i.changedFields ? 'warning.main' : 'text.secondary'}>
          {i.changedFields ? 'Configuration changes: ' + i.changedFields : 'Published configuration unchanged'}</Typography>
      </Stack>)}</Stack>
      <Stack {...line}>{actions.some(a => itemActions.includes(a)) && filePicker}
        {actions.map(op => <Button key={op} disabled={busy || (!signed && itemActions.includes(op) && op !== 'verify')}
          variant={['cancel','pause'].includes(op) ? 'outlined' : 'contained'}
          onClick={() => ['apply','recheck','reindex','rollback','cancel','approve'].includes(op) ? setConfirm(op) : void send(op)}>{control[op]}</Button>)}</Stack>
      <Typography component="h2" variant="subtitle1" fontWeight={700}>Release history</Typography>
      {plan.evidence.slice().reverse().map(e => <Stack {...line} key={e.revision}>
        <Typography variant="body2">{date(e.at)} · {label(e.phase)} · {label(e.outcome)}</Typography>
        {e.freeMiB != null && <Typography variant="body2" color="text.secondary">{e.freeMiB} MiB free / {e.requiredMiB} required · Estimated outage {e.outageSeconds}s</Typography>}
      </Stack>)}
    </> : <>
      <Stack {...line}>
        <TextField size="small" select label="Environment" value={environment} sx={{ minWidth: 152 }}
          onChange={e => { setEnvironment(e.target.value); setSelected([]) }}>
          {['all',...new Set(targets.map(t => t.environment))].map(env => <MenuItem key={env} value={env}>{env}</MenuItem>)}
        </TextField>
        <TextField size="small" select label="Status" value={filter} onChange={e => {setFilter(e.target.value); setSelected([])}} sx={{ minWidth: 180 }}>
          <MenuItem value="all">All targets</MenuItem><MenuItem value="ready">Awaiting live check</MenuItem><MenuItem value="held">Held or inactive</MenuItem>
        </TextField>
        {signingConfigured && <>{filePicker}<Button variant="contained" disabled={busy || !selected.length || !signed}
          onClick={() => void send('preview')}>Preview ({selected.length})</Button></>}
      </Stack>
      <Stack divider={<Divider />}>{visible.map(t => {
        const index = selected.findIndex(s => s.deploymentId === t.deploymentId && s.targetId === t.targetId)
        return <Stack key={t.deploymentId + ':' + t.targetId} direction="row" alignItems="flex-start" gap={1} py={1.25}>
          <Checkbox inputProps={{ 'aria-label': 'Select ' + t.name }} checked={index !== -1}
            disabled={!signingConfigured || busy || t.disposition !== 'LIVE_CHECK_REQUIRED' || (index < 0 && selected.some(s =>
              s.deploymentId === t.deploymentId || s.environment !== t.environment))}
            onChange={event => setSelected(event.target.checked ? [...selected,t] : selected.filter((_,n) => n !== index))} />
          <Box flex={1} minWidth={0}><Stack {...line}><Typography fontWeight={600}>{t.name}</Typography>
            {index >= 0 && <Chip size="small" color="primary" label={index === 0 ? 'Canary' : index + 1} />}
            <Typography variant="body2">{t.environment} · {t.framework ?? 'No version'}</Typography></Stack>
            <Typography variant="body2">{t.deploymentId} · {t.customerId} · {t.targetId ?? 'Unassigned'}</Typography>
            <Typography variant="body2" color="text.secondary">{t.releaseId ?? 'No release'} · {label(t.disposition)}</Typography>
            {t.verifiedAt && <Typography variant="caption">Last verified: {t.verifiedRelease} · {date(t.verifiedAt)}</Typography>}
          </Box>
          {t.connector === 'EMBEDDED' && <Chip label="Embedded" size="small" />}
          {t.connector === 'SEPARATE' && ['LIVE_CHECK_REQUIRED','RESERVED_FOR_RECOVERY'].includes(t.disposition) &&
            <Button disabled={busy || !signingConfigured} variant="outlined" onClick={() => void send('embed', t)}
              aria-label={'Embed connector for ' + t.name}>Embed connector</Button>}
          </Stack>
      })}</Stack>
      {!visible.length && <Typography>No matching targets</Typography>}
    </>}
    <Dialog open={!!confirm} onClose={() => setConfirm('')}>
      <DialogTitle>{control[confirm]}</DialogTitle>
      <DialogContent sx={{ overflowWrap: 'anywhere' }}>{run?.environment} · {plan?.manifest.framework} · {confirm === 'approve' ?
        plan?.items.map(i => i.deploymentId).join(', ') : next?.deploymentId}</DialogContent>
      <DialogActions><Button onClick={() => setConfirm('')}>Back</Button><Button variant="contained" onClick={() => void send(confirm)}>{control[confirm]}</Button></DialogActions>
    </Dialog>
  </Stack>
}
