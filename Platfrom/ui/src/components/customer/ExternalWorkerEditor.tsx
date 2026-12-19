import { useState } from 'react'
import { Alert, Box, Button, MenuItem, Stack, TextField, Typography } from '@mui/material'
import RefreshRounded from '@mui/icons-material/RefreshRounded'
import { workerCommands, workerFields, workerLimits, type Worker, type WorkerTool } from '../../assistant/externalWorker'

type Props = {
  worker: Worker; tools: WorkerTool[]; disabled: boolean; loading: boolean; failed: boolean
  onChange: (worker: Worker) => void; onRefresh: () => void
}

const grid = { display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 225px), 1fr))', gap: 2 }

export function ExternalWorkerEditor({ worker, tools, disabled, loading, failed, onChange, onRefresh }: Props) {
  const [chosen, setChosen] = useState<string>()
  const connections = new Map(tools.map(({ connection }) => [connection.id, connection]))
  const mapped = tools.find(item => workerCommands.some(([key]) => item.action === worker[key]))
  const selected = chosen ?? mapped?.connection.id ?? ''
  const connection = connections.get(selected)
  return <Stack spacing={2} sx={{ my: 2 }}>
    <Typography variant="subtitle2">Application and delivery</Typography>
    <Box sx={grid}>
      {workerFields.map(([key, label, maxLength]) => <TextField key={key} size="small" label={label}
        value={worker[key]} disabled={disabled} inputProps={{ maxLength }} autoComplete="off"
        sx={key === 'deliveryUrl' ? { gridColumn: '1 / -1' } : undefined}
        onChange={event => onChange({ ...worker, [key]: event.target.value })} />)}
    </Box>
    <Typography variant="caption" color="text.secondary">Signing credentials are managed separately for each target. Key IDs are public references.</Typography>
    <Stack direction="row" alignItems="center" gap={1} flexWrap="wrap">
      <Typography variant="subtitle2">Business MCP commands</Typography>
      <Button size="small" startIcon={<RefreshRounded />} disabled={loading} onClick={onRefresh}>Refresh connections</Button>
    </Stack>
    {failed ? <Alert severity="error">Business connections are unavailable. Saved mappings are unchanged.</Alert>
      : !loading && !tools.length && <Alert severity="warning">No imported, enabled business tools with anonymous access and customer confirmation both off.</Alert>}
    <TextField select size="small" label="Business connection" value={selected} disabled={disabled || loading || !connections.size}
      onChange={event => {
        setChosen(event.target.value)
        onChange({ ...worker, startAction: '', steerAction: '', statusAction: '', cancelAction: '' })
      }}>
      {selected && !connection && <MenuItem disabled value={selected}>Unavailable</MenuItem>}
      {[...connections.values()].map(item => <MenuItem key={item.id} value={item.id}>{item.name} / {item.targetProfileId}</MenuItem>)}
    </TextField>
    {connection && <Typography variant="caption" sx={{ overflowWrap: 'anywhere' }}>{connection.id} · revision {connection.revision} · {connection.targetProfileId}</Typography>}
    <Box sx={grid}>
      {workerCommands.map(([key, label, mode]) => {
        const options = tools.filter(item => item.connection.id === selected && item.mode === mode)
        const current = options.find(item => item.action === worker[key])
        return <TextField key={key} select size="small" label={label + ' (' + mode + ')'} value={worker[key]}
          disabled={disabled || !connection || loading} error={!!worker[key] && !current && !loading}
          helperText={current?.schema} sx={{ minWidth: 0, '& .MuiFormHelperText-root': { overflowWrap: 'anywhere' } }}
          onChange={event => onChange({ ...worker, [key]: event.target.value })}>
          {!current && worker[key] && <MenuItem disabled value={worker[key]}>{worker[key]} (unavailable)</MenuItem>}
          {options.map(item => <MenuItem key={item.action} value={item.action}
            disabled={workerCommands.some(([other]) => other !== key && worker[other] === item.action)}>{item.tool}</MenuItem>)}
        </TextField>
      })}
    </Box>
    <Typography variant="subtitle2">Run limits</Typography>
    <Box sx={grid}>
      {workerLimits.map(([key, label, max]) => <TextField key={key} size="small" type="number" label={label}
        value={worker[key] || ''} disabled={disabled} inputProps={{ min: 1, max, step: 1 }}
        error={!Number.isInteger(worker[key]) || worker[key] < 1 || worker[key] > max}
        onChange={event => onChange({ ...worker, [key]: Number(event.target.value) })} />)}
    </Box>
  </Stack>
}
