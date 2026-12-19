import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Alert, Box, Button, Chip, CircularProgress, Divider, IconButton, Stack, Tooltip, Typography } from '@mui/material'
import { ContentCopyRounded, RefreshRounded, SystemUpdateAltRounded } from '@mui/icons-material'
import { fetchSelfHostedUpdates } from '../api/platformApi'

const labels: Record<string, string> = {
  backend: 'Platform API', console: 'Console', engage: 'Engage', runtime: 'Smart Brain runtime', installer: 'Installer',
}

export function SelfHostedUpdatesPage() {
  const [prepared, setPrepared] = useState('')
  const [message, setMessage] = useState('')
  const { data, isFetching, isError, refetch } = useQuery({
    queryKey: ['self-hosted-updates'], queryFn: ({ signal }) => fetchSelfHostedUpdates(signal), retry: false, gcTime: 0,
  })
  if (isError) return <Alert severity="warning" action={<Button onClick={() => void refetch()}>Retry</Button>}>The installation report is unavailable.</Alert>
  if (!data) return <CircularProgress aria-label="Loading installation" />
  const candidate = data.candidate && /^\d+\.\d+\.\d+$/.test(data.candidate) ? data.candidate : null
  const canPrepare = candidate && data.operation === 'ready'
  const command = canPrepare && prepared === candidate ? 'loomai upgrade --version ' + candidate : ''
  return <Stack spacing={2.5} sx={{ maxWidth: 920, mx: 'auto', py: 2, px: { xs: 1, md: 3 } }}>
    <Stack direction="row" justifyContent="space-between" alignItems="center">
      <Box><Typography color="text.secondary" variant="body2">LoomAI Self-Hosted</Typography>
        <Typography component="h1" variant="h5" fontWeight={700}>System updates</Typography></Box>
      <Tooltip title="Refresh installation report"><span><IconButton aria-label="Refresh installation report" disabled={isFetching}
        onClick={() => { setPrepared(''); setMessage(''); void refetch() }}><RefreshRounded /></IconButton></span></Tooltip>
    </Stack>
    <Stack direction="row" gap={1} alignItems="center" flexWrap="wrap">
      <Chip label={'Installed ' + data.current} color="primary" variant="outlined" />
      <Typography variant="body2">{data.previous ? 'Rollback available: ' + data.previous : 'No previous release'}</Typography>
    </Stack>
    {data.operation !== 'ready' ? <Alert severity="warning">Maintenance in progress or recovery required. Check the installer on the server.</Alert>
      : <Typography>{candidate ? 'Signed update available: ' + candidate : 'No newer release staged on this server.'}</Typography>}
    <Stack divider={<Divider />}>
      {Object.entries(data.installedImages).map(([key, value]) => {
        const next = data.candidateImages?.[key]
        return <Stack key={key} direction={{ xs: 'column', sm: 'row' }} gap={1} py={1.5} alignItems={{ sm: 'center' }}>
          <Typography fontWeight={600} sx={{ flex: 1 }}>{labels[key] ?? key}</Typography>
          <Box component="code" title={value}>{value.slice(0, 19)}</Box>
          <Typography sx={{ minWidth: 155 }} color={next && next !== value ? 'primary' : 'text.secondary'} variant="body2"
            title={next}>{!next ? 'Installed' : next === value ? 'Unchanged' : 'Update to ' + next.slice(7, 19)}</Typography>
        </Stack>
      })}
    </Stack>
    <Typography variant="body2" color="text.secondary">Last server check: {new Date(data.checkedAt).toLocaleString()}. Running Smart Brains keep their assigned releases.</Typography>
    {canPrepare && !command && <Button sx={{ alignSelf: 'flex-start' }} variant="contained" startIcon={<SystemUpdateAltRounded />}
      onClick={() => setPrepared(candidate)}>Prepare upgrade</Button>}
    {command && <Box>
      <Typography fontWeight={600}>Server administrator command</Typography>
      <Stack direction="row" alignItems="center" gap={1}>
        <Box component="code" sx={{ overflowWrap: 'anywhere' }}>{command}</Box>
        <Tooltip title="Copy command"><IconButton aria-label="Copy command" onClick={async () => {
          try { await navigator.clipboard.writeText(command); setMessage('Copied') } catch { setMessage('Clipboard unavailable. Select the command manually.') }
        }}><ContentCopyRounded /></IconButton></Tooltip>
      </Stack>
      <Typography role="status" variant="body2">{message}</Typography>
      <Typography variant="body2">No changes made. Applying the update on the server may briefly interrupt Console access.</Typography>
    </Box>}
  </Stack>
}
