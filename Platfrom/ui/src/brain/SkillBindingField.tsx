import { useState } from 'react'
import { Alert, Box, Button, Dialog, DialogActions, DialogContent, DialogTitle, IconButton, MenuItem, Stack, TextField, Tooltip, Typography } from '@mui/material'
import DeleteOutline from '@mui/icons-material/DeleteOutline'
import { skillId, skillPin, skillTarget, workerReview, type SkillBinding, type SkillOption } from './skillBindings'

function MethodDetails({ binding, option }: { binding: SkillBinding; option?: SkillOption }) {
  return <Stack gap={0.5} sx={{ overflowWrap: 'anywhere' }}>
    {option && <>
      <Typography variant="body2">{option.description}</Typography>
      <Typography variant="caption" color="text.secondary">
        Publisher: {option.publisher} · {option.sizeBytes == null ? 'Package size unavailable' : `${option.sizeBytes} bytes`}
        {option.inputScope && <><br />Inputs: {option.inputScope}</>}
        {option.requiredCapabilities && <><br />Required capabilities: {option.requiredCapabilities.join(', ') || 'None'}</>}
      </Typography>
    </>}
    <Typography variant="caption" color="text.secondary" sx={{ fontFamily: 'monospace' }}>SHA-256: {binding.digest}</Typography>
  </Stack>
}

type Props = {
  kind: SkillBinding['targetKind']; target: string; binding?: SkillBinding; options?: SkillOption[]
  disabled: boolean; loading: boolean; blocked?: string; onRefresh?: () => void
  onChange: (next: SkillBinding | null) => void
}

export function SkillBindingField({ kind, target, binding, options, disabled, loading, blocked, onRefresh, onChange }: Props) {
  const [pending, setPending] = useState<SkillOption | 'remove' | null>(null)
  const compatible = options?.filter(option => option.targetKind === kind && option.target === target)
  const selected = binding && compatible?.find(option => skillId(option) === skillId(binding))
  const removing = pending === 'remove'
  const candidate = removing ? binding : pending
  const review = kind === 'WORKER_PHASE' ? workerReview(target) : undefined
  const label = kind === 'TASK' ? 'Task skill version' : `${target} skill version`
  const scope = kind === 'TASK'
    ? `Applies to every call to ${target}, across all apps using this task. Requires an inline, read-only JSON task.`
    : `Only the authorized ${review?.label} phase of external worker source reviews. Excludes overview and saved evidence.`
  const unavailable = !loading && !options
  const canChoose = !disabled && !blocked && !loading && !!compatible?.length
  // Worker phases share one catalogue status and refresh control in the workflow.
  if (review && !binding && (blocked || !options)) return null
  return <Stack component="section" aria-label={label} gap={1} sx={{ minWidth: 0, overflowWrap: 'anywhere' }}>
    <Typography component="h3" variant="subtitle2">{review?.label ?? 'Reusable skill'}</Typography>
    {review?.detail && <Typography variant="body2" color="text.secondary">{review.detail}</Typography>}
    {!review && blocked && <Typography variant="body2" color="text.secondary">{blocked}</Typography>}
    {!review && !blocked && loading && <Typography role="status" variant="body2">Loading skill versions...</Typography>}
    {!review && !blocked && unavailable && <Alert severity="warning" action={<Button onClick={onRefresh}>Retry</Button>}>Skill catalogue unavailable.</Alert>}
    {!blocked && !binding && compatible?.length === 0 && <Typography variant="body2" color="text.secondary">No approved skills for this {kind === 'TASK' ? 'task' : 'phase'}.</Typography>}
    {(binding || !blocked && !!compatible?.length) && <>
      {kind === 'TASK' && <Typography variant="body2" color="text.secondary">{scope}</Typography>}
      <Stack direction="row" alignItems="center" gap={1}>
        <TextField select fullWidth size="small" label={label} value={binding ? skillId(binding) : ''} disabled={!canChoose}
          SelectProps={{ displayEmpty: true }} InputLabelProps={{ shrink: true }}
          sx={{ minWidth: 0, '& .MuiSelect-select': { whiteSpace: 'normal', overflowWrap: 'anywhere' } }}
          onChange={event => setPending(compatible?.find(option => skillId(option) === event.target.value) ?? null)}>
          <MenuItem disabled value="">No skill</MenuItem>
          {binding && !selected && <MenuItem disabled value={skillId(binding)}>{binding.name} · {binding.version} (unavailable)</MenuItem>}
          {compatible?.map(option => <MenuItem key={skillId(option)} value={skillId(option)} sx={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>
            {option.name} · {option.version} · {option.publisher}
          </MenuItem>)}
        </TextField>
        {binding && <Tooltip title="Remove skill binding"><span><IconButton disabled={disabled} aria-label={`Remove skill from ${target}`} onClick={() => setPending('remove')}>
          <DeleteOutline fontSize="small" />
        </IconButton></span></Tooltip>}
      </Stack>
      {binding && <MethodDetails binding={binding} option={selected} />}
    </>}
    <Dialog open={!!candidate} onClose={() => setPending(null)} maxWidth="xs" fullWidth>
      {candidate && <>
        <DialogTitle>{removing ? 'Remove skill binding?' : 'Use this skill version?'}</DialogTitle>
        <DialogContent>
          <Box sx={{ overflowWrap: 'anywhere', mb: 1 }}>
            <Typography variant="subtitle2">{skillTarget(candidate)}</Typography>
            <Typography variant="body2">{candidate.name} · {candidate.version}</Typography>
            {!removing && binding && <Typography variant="body2">Replaces {binding.name} · {binding.version}</Typography>}
          </Box>
          <MethodDetails binding={candidate} option={removing ? selected : pending ?? undefined} />
          {review?.detail && <Typography variant="body2" sx={{ mt: 2 }}>{review.detail}</Typography>}
          <Typography variant="body2" sx={{ mt: 2 }}>{scope} No change to permissions, budgets or required approvals.</Typography>
          <Typography variant="body2" sx={{ mt: 1 }}>Draft only. Published versions stay unchanged.</Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setPending(null)}>Cancel</Button>
          <Button variant="contained" color={removing ? 'error' : 'primary'}
            disabled={disabled || !removing && (!canChoose || !compatible?.some(option => skillId(option) === skillId(candidate)))}
            onClick={() => { onChange(removing ? null : skillPin(candidate)); setPending(null) }}>
            {removing ? 'Remove binding' : 'Bind version'}
          </Button>
        </DialogActions>
      </>}
    </Dialog>
  </Stack>
}
