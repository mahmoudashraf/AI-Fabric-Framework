import { useEffect, useState } from 'react'
import { Alert, Box, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, LinearProgress, Stack, Typography } from '@mui/material'
import RestoreRounded from '@mui/icons-material/RestoreRounded'

export type RebuildPlan = {
  mode: 'isolated' | 'replacement'
  deploymentId: string
  targetProfileId: string
  releaseId: string
  version: string
  environment: string
  documents: string[]
  operationId: string
  destination: string
  reviewId?: string
  existing?: RebuildJob
  remainingNanoUsd?: number
  expires: number
}

export type RebuildJob = {
  operationId: string
  phase: string
  indexed: number
  failedAt?: string
  citation?: string
  releaseId?: string
}

export type RebuildApi = {
  preview: () => Promise<RebuildPlan>
  start: (plan: RebuildPlan) => Promise<RebuildJob>
  status: (job: RebuildJob) => Promise<RebuildJob>
}

const phases: Record<string, string> = {
  queued: 'Queued', validating: 'Checking the published release', credentials: 'Restoring approved connections',
  starting: 'Starting the new Brain', previewing: 'Checking original documents',
  indexing: 'Rebuilding knowledge', checking: 'Checking answers and access', cleanup: 'Removing the test copy',
  verified: 'Rebuild verified', failed: 'Rebuild stopped', unknown: 'Review required',
  applied: 'Release verified', indexed: 'Knowledge restored',
}
const settled = (job: RebuildJob) => ['verified', 'failed', 'unknown', 'applied', 'indexed'].includes(job.phase)

export function BrainRebuildAction({ api, name }: { api: RebuildApi, name: string }) {
  const [open, setOpen] = useState(false)
  const [plan, setPlan] = useState<RebuildPlan>()
  const [job, setJob] = useState<RebuildJob>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirmed, setConfirmed] = useState(false)
  const [expired, setExpired] = useState(false)
  const isolated = plan?.mode === 'isolated'

  async function preview() {
    setOpen(true)
    setJob(undefined)
    setPlan(undefined)
    setError('')
    setExpired(false)
    setConfirmed(false)
    setBusy(true)
    try {
      const result = await api.preview()
      setPlan(result)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not check recovery settings.')
    } finally { setBusy(false) }
  }

  useEffect(() => {
    if (!plan || job) return
    const id = window.setTimeout(() => setExpired(true), Math.max(0, plan.expires * 1000 - Date.now()))
    return () => window.clearTimeout(id)
  }, [plan, job])

  useEffect(() => {
    if (!job || settled(job) || error || busy) return
    let current = true
    const id = window.setTimeout(async () => {
      try {
        const next = await api.status(job)
        if (current) setJob(next)
      } catch {
        if (current) setError('Progress unavailable. Check again before starting another rebuild.')
      }
    }, 3500)
    return () => { current = false; window.clearTimeout(id) }
  }, [job, api, error, busy])

  async function start() {
    if (busy || !plan || !confirmed || !plan.destination || expired) return
    setBusy(true)
    setError('')
    try {
      setJob(await api.start(plan))
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not confirm the rebuild. Check the release before retrying.')
    } finally { setBusy(false) }
  }

  return <>
    <Button variant="outlined" size="small" startIcon={<RestoreRounded />} disabled={busy}
      onClick={() => job ? setOpen(true) : void preview()}>{job && !settled(job) ? 'View rebuild progress' : 'Rebuild Smart Brain'}</Button>
    <Dialog open={open} onClose={() => setOpen(false)} maxWidth="sm" fullWidth aria-labelledby="brain-rebuild-title">
      <DialogTitle id="brain-rebuild-title">Rebuild Smart Brain</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          <Box><Typography variant="subtitle1">{name}</Typography>
            {plan && <Typography variant="body2" color="text.secondary">{plan.environment} / {plan.version} / Last verified release</Typography>}
          </Box>
          {busy && <LinearProgress aria-label="Checking recovery" />}
          {error && <Alert severity="error">{error}</Alert>}
          {plan && !job && <>
            <Alert severity="info">{isolated
              ? 'This test builds a private copy, checks a real answer and removes the copy. The original stays online.'
              : plan.existing ? 'This rebuild already exists. Resume its checks without creating a second release.'
              : 'This starts a separate release. Customer traffic is not switched automatically.'}</Alert>
            <Typography variant="body2">Destination: {plan.destination}</Typography>
            <Box><Typography variant="subtitle2">What will be restored</Typography>
              <Typography variant="body2">Published settings and authorised connections. Local keys are generated again. Your draft is unchanged.</Typography>
            </Box>
            <details>
              <summary style={{cursor:'pointer'}}>{plan.documents.length} approved documents to reindex</summary>
              <Box component="ul" sx={{ pl: 3, maxHeight: 180, overflow: 'auto', overflowWrap: 'anywhere' }}>
                {plan.documents.map((file,i) => <Typography key={i} component="li" variant="body2">{file}</Typography>)}
              </Box>
            </details>
            <Typography variant="body2" color="text.secondary">Old conversations and unfinished actions are not restored. Indexing and model use may incur charges.
              {plan.remainingNanoUsd != null && ' Remaining test budget: $' + (plan.remainingNanoUsd / 1e9).toFixed(4) + '.'}</Typography>
            {expired ? <Alert severity="warning">Review expired. Check the release again.</Alert> :
              <FormControlLabel control={<Checkbox checked={confirmed} disabled={busy || !plan.destination} onChange={e => setConfirmed(e.target.checked)} />}
                label={isolated ? 'Rebuild and verify a temporary copy only' : plan.existing ? 'Resume the existing release' : 'Create a new release and restore approved knowledge'} />}
          </>}
          {job && <Stack spacing={1.5} role="status">
            <Typography variant="subtitle2">{phases[job.phase] ?? 'Checking progress'}</Typography>
            {!settled(job) && <LinearProgress variant={job.phase === 'indexing' && plan?.documents.length ? 'determinate' : 'indeterminate'}
              value={100 * job.indexed / (plan?.documents.length || 1)} />}
            {!!plan?.documents.length && <Typography variant="body2">{job.indexed} of {plan.documents.length} documents indexed</Typography>}
            {job.phase === 'verified' && <Alert severity="success">Access checks passed. The answer cited {job.citation}. The temporary copy was removed.</Alert>}
            {['applied','indexed'].includes(job.phase) && <Alert severity="success">Release {job.releaseId} is ready for review. Verify answers and connected apps before switching traffic.</Alert>}
            {['unknown','failed'].includes(job.phase) && <Alert severity="warning">{job.failedAt && phases[job.failedAt] ? phases[job.failedAt] + ': ' : ''}Check the recovery record before retrying. No traffic was switched.</Alert>}
          </Stack>}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => setOpen(false)}>Close</Button>
        {error && job && <Button onClick={() => setError('')}>Check again</Button>}
        {!job && (expired || (!plan && error)) && <Button onClick={() => void preview()}>Review again</Button>}
        {!job && plan && !expired && <Button disabled={!plan.destination || !confirmed || busy} variant="contained"
          onClick={() => void start()}>{isolated ? 'Start test rebuild' : plan.existing ? 'Resume rebuild' : 'Start rebuild'}</Button>}
      </DialogActions>
    </Dialog>
  </>
}
