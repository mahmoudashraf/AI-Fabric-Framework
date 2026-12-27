import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, Box, Button, Chip, Divider, FormControlLabel, MenuItem, Stack, Switch, TextField, Typography } from '@mui/material'
import ScheduleRounded from '@mui/icons-material/ScheduleRounded'
import SaveRounded from '@mui/icons-material/SaveRounded'
import GroupAddRounded from '@mui/icons-material/GroupAddRounded'
import AddRounded from '@mui/icons-material/AddRounded'
import RemoveCircleOutlineRounded from '@mui/icons-material/RemoveCircleOutlineRounded'
import { fetchDeploymentDraft, fetchDeploymentWorkspace, fetchPlatformAuthSession, fetchWorkflowActions, updateDeploymentDraft, type DeploymentDraftResponse } from '../../api/platformApi'
import { usePlatformAuth } from '../../auth/PlatformAuthProvider'
import { readSkillBindings, withSkillBindings } from '../../brain/skillBindings'
import { useCustomerEditorSection } from './CustomerDetailSections'
import { ExternalWorkerEditor } from './ExternalWorkerEditor'
import { isWorker, newWorker, workerActions, workerError, workerTools, type Worker } from '../../assistant/externalWorker'
import { mcpApi } from '../../mcp/api'
import { stringifyExactJson } from '../../lib/losslessJson'
import { effectiveQuickLimits, goalPolicyFields, newGoalPolicy, segmentPolicyFields, validGoalPolicy, type WorkflowGoalPolicy } from '../../assistant/workflowGoalPolicy'

type Profile = { execution?: 'INTERNAL' | 'EXTERNAL'; external?: Worker; id: string; name: string; purpose: string; instructions: string; managerGuidance?: string; readActions: string[]; writeActions: string[]; delegatedProfiles?: string[]; [key: string]: unknown }
type Policy = { maxActionSteps: number; maxWriteSteps: number; maxModelCalls: number; maxCorrections: number; deadlineSeconds: number; [key: string]: unknown }
type ManagedTeam = { version: 1; continuityMinutes: number; discovery: 'AUTOMATIC' | 'FULL'; workingMemory: boolean }
const teamDefaults: ManagedTeam = { version: 1, continuityMinutes: 30, discovery: 'AUTOMATIC', workingMemory: true }
type Workflow = { managedTeam?: ManagedTeam; enabled: boolean; profiles: Profile[]; policy: Policy; goal?: WorkflowGoalPolicy | null; defaultProfileId: string; taskBindings: { task: string; profileId: string }[]; [key: string]: unknown }
const record = (value: unknown): value is Record<string, unknown> => Boolean(value && typeof value === 'object' && !Array.isArray(value))
function read(behavior: unknown): Workflow | null {
  if (!record(behavior) || !record(behavior.workflowAssistance)) return null
  const value = behavior.workflowAssistance
  if (typeof value.enabled !== 'boolean' || !Array.isArray(value.profiles) || !record(value.policy)
    || typeof value.defaultProfileId !== 'string' || !Array.isArray(value.taskBindings)) throw new Error('The workflow configuration cannot be edited with this form.')
  if (value.profiles.some(profile => !record(profile) || ['id', 'name', 'purpose', 'instructions'].some(field => typeof profile[field] !== 'string')
    || !Array.isArray(profile.readActions) || !Array.isArray(profile.writeActions)
    || profile.delegatedProfiles !== undefined && (!Array.isArray(profile.delegatedProfiles) || profile.delegatedProfiles.some(id => typeof id !== 'string')))) throw new Error('A workflow profile is incomplete. The saved configuration is unchanged.')
  if (value.goal != null && (!record(value.goal) || typeof value.goal.enabled !== 'boolean')) throw new Error('The goal policy cannot be edited with this form. The saved configuration is unchanged.')
  if (value.entryPoint === 'EXTERNAL_WORKER' || 'worker' in value)
    throw new Error('This retired worker draft needs to be recreated as an external specialist.')
  if (value.profiles.some(p => p.execution === 'EXTERNAL'
    ? value.entryPoint !== 'BUSINESS_CHAT' || p.id === value.defaultProfileId || !isWorker(p.external)
      || p.readActions.length || p.writeActions.length || p.delegatedProfiles?.length
      || 'managerGuidance' in p && (typeof p.managerGuidance !== 'string' || !p.managerGuidance.trim() || p.managerGuidance.length > 4000)
    : 'external' in p || 'managerGuidance' in p || p.execution !== undefined && p.execution !== 'INTERNAL'))
    throw new Error('Invalid specialist execution settings. The draft has not been changed.')
  return structuredClone(value) as Workflow
}

function applicationDraft(): Workflow {
  return {
    entryPoint: 'APPLICATION_TASK', enabled: true, defaultProfileId: 'review',
    taskBindings: [{ task: 'REVIEW', profileId: 'review' }],
    policy: { maxActionSteps: 6, maxWriteSteps: 0, maxModelCalls: 8, maxCorrections: 2, deadlineSeconds: 45 },
    goal: { ...newGoalPolicy, maxElapsedSeconds: 600 },
    profiles: [{ id: 'review', name: 'Review', purpose: 'Review the requested information.',
      instructions: 'Use the approved information. Summarize the findings and identify any missing evidence.',
      readActions: [], writeActions: [] }],
  }
}

function teamDraft(): Workflow {
  return {
    entryPoint: 'BUSINESS_CHAT', managerMode: 'DELEGATE_ONLY', enabled: true, defaultProfileId: 'manager', taskBindings: [],
    policy: { maxActionSteps: 8, maxWriteSteps: 3, maxModelCalls: 12, maxCorrections: 3, deadlineSeconds: 30 },
    goal: { ...newGoalPolicy, maxElapsedSeconds: 120, continuationDelaySeconds: 0 },
    profiles: [
      { id: 'manager', name: 'Conversation manager', purpose: 'Coordinate the request and answer the customer.',
        instructions: 'Delegate business work to the relevant specialist. Check results before reporting an outcome. Ask only for missing information.',
        readActions: [], writeActions: [], delegatedProfiles: ['questions'] },
      { id: 'questions', execution: 'INTERNAL', name: 'Questions', purpose: 'Explain available information.',
        instructions: 'Use approved facts. Report missing information and return the result to the manager.',
        readActions: [], writeActions: [] },
    ],
  }
}

export function CustomerWorkflowAssistance({ draft, canEdit, canAdmin, backgroundOnly = false }: {
  draft: DeploymentDraftResponse; canEdit: boolean; canAdmin: boolean; backgroundOnly?: boolean
}) {
  const [creating, setCreating] = useState<{ id: string; kind: 'team' | 'application' }>()
  const depth = useCustomerEditorSection() ?? 'advanced'
  let value: Workflow | null
  try {
    value = read(draft.behaviorConfig)
    readSkillBindings(draft.behaviorConfig)
  } catch (error) { return <Alert severity="error">{(error as Error).message}</Alert> }
  if (backgroundOnly && value && value.entryPoint !== 'APPLICATION_TASK')
    return <Typography variant="body2" color="text.secondary">Background tasks unavailable: this Brain already has a workflow configuration.</Typography>
  if (value) return <WorkflowForm key={draft.id} initial={draft} workflow={value} canEdit={canEdit} canAdmin={canAdmin} />
  if (!canEdit || (!backgroundOnly && depth !== 'advanced') || !record(draft.behaviorConfig) || draft.behaviorConfig.type !== 'CONVERSATIONAL') return null
  if (creating?.id !== draft.id && backgroundOnly) return <Box>
    <Button startIcon={<ScheduleRounded />} variant="outlined" onClick={() => setCreating({ id: draft.id, kind: 'application' })}>Add background autonomy</Button>
  </Box>
  if (creating?.id !== draft.id) return <Stack direction="row" gap={1} flexWrap="wrap">
    <Button startIcon={<GroupAddRounded />} onClick={() => setCreating({ id: draft.id, kind: 'team' })}>Add conversation team</Button>
  </Stack>
  return <WorkflowForm key={draft.id} initial={draft} workflow={creating.kind === 'application' ? applicationDraft() : teamDraft()}
    canEdit={canEdit} canAdmin={canAdmin} onCancel={() => setCreating(undefined)} />
}

function WorkflowForm({ initial, workflow, canEdit, canAdmin, onCancel }: {
  initial: DeploymentDraftResponse; workflow: Workflow; canEdit: boolean; canAdmin: boolean; onCancel?: () => void
}) {
  const { session } = usePlatformAuth()
  const client = useQueryClient()
  const depth = useCustomerEditorSection() ?? 'advanced'
  const connections = useQuery({
    queryKey: ['worker-connections', initial.deploymentId, session?.actorId, session?.customerId, session?.authenticationMode],
    enabled: workflow.entryPoint === 'BUSINESS_CHAT' && depth === 'advanced', retry: false,
    queryFn: async () => {
      const result = await mcpApi.list(initial.deploymentId)
      if (result.deploymentId !== initial.deploymentId) throw new Error('The business connections belong to a different Smart Brain.')
      return result.connections
    },
  })
  const tools = useQuery({ queryKey: ['workflow-actions', initial.deploymentId, session?.actorId, session?.customerId, session?.authenticationMode],
    queryFn: async () => {
      const result = await fetchWorkflowActions(initial.deploymentId)
      if (result.deploymentId !== initial.deploymentId) throw new Error('The tool catalogue has a different Smart Brain scope.')
      return result
    }, retry: false })
  const [baseline, setBaseline] = useState(() => read(initial.behaviorConfig))
  const [value, setValue] = useState(workflow)
  const [profileId, setProfileId] = useState(workflow.defaultProfileId)
  const profile = value.profiles.find(item => item.id === profileId)
  const application = value.entryPoint === 'APPLICATION_TASK'
  const taskNames = new Set(value.taskBindings.map(row => row.task))
  const taskError = application && (!taskNames.size || taskNames.size !== value.taskBindings.length
    || value.taskBindings.some(row => !/^[A-Z][A-Z0-9_]{1,63}$/.test(row.task) || !value.profiles.some(item => item.id === row.profileId)))
  const team = value.entryPoint === 'BUSINESS_CHAT'
  const manager = (team || !!value.managedTeam) && profileId === value.defaultProfileId
  const setPolicy = (patch: Partial<ManagedTeam>) => setValue(current => ({
    ...current, managedTeam: { ...teamDefaults, ...current.managedTeam, ...patch },
  }))
  const worker = profile?.external
  const remote = value.profiles.filter(item => item.external)
  const external = !!remote.length || !!baseline?.profiles.some(item => item.external)
  const workerChange = JSON.stringify(remote) !== JSON.stringify(baseline?.profiles.filter(item => item.external) ?? [])
    || external && baseline?.enabled !== value.enabled
  const options = remote.length ? workerTools(initial.deploymentId, initial.actionsConfig, connections.isSuccess ? connections.data : []) : []
  const reserved = remote.flatMap(item => {
    const { readActions, writeActions } = workerActions(item.external!)
    return [...readActions, ...writeActions]
  })
  const bindingError = remote.map(item => workerError(item.external!, options, value.enabled)).find(Boolean)
    || (new Set(remote.map(item => item.external!.bindingId)).size !== remote.length
      || new Set(reserved).size !== reserved.length ? 'Each external specialist needs a distinct binding and commands.' : null)
    || (value.profiles.some(item => [...item.readActions, ...item.writeActions].some(action => reserved.includes(action)))
      ? 'Remove worker commands from internal specialists.' : null)
  const title = application ? 'Background autonomy' : team ? 'Conversation team' : 'Configuration workflows'
  const changeMembers = (members: Profile[], selected: string) => {
    const ids = members.filter(item => item.id !== value.defaultProfileId).map(item => item.id)
    setValue({ ...value, profiles: members.map(item => item.id === value.defaultProfileId ? { ...item, delegatedProfiles: ids } : item) })
    setProfileId(selected)
  }
  const dirty = JSON.stringify(value) !== JSON.stringify(baseline)
  const save = useMutation({ retry: false, mutationFn: async () => {
    if (!canEdit) throw new Error('Draft editing permission is required.')
    const identity = await fetchPlatformAuthSession()
    const workspace = await fetchDeploymentWorkspace(initial.deploymentId)
    if (workerChange && (!canAdmin || !workspace.access.canAdmin)) throw new Error('Brain administrator access is required for external worker changes.')
    if (!session || workspace.deployment.id !== initial.deploymentId
      || identity.actorId !== session.actorId || identity.role !== session.role || identity.customerId !== session.customerId
      || identity.authenticationMode !== session.authenticationMode || !workspace.access.canEdit) throw new Error('Access changed. Reopen this Smart Brain before saving.')
    const current = await fetchDeploymentDraft(initial.deploymentId)
    if (external && (current.deploymentId !== initial.deploymentId || stringifyExactJson(current.actionsConfig) !== stringifyExactJson(initial.actionsConfig)))
      throw new Error('The action catalogue changed. Reload and review the worker tools before saving.')
    if (current.id !== initial.id || current.revisionNumber !== initial.revisionNumber
      || JSON.stringify(read(current.behaviorConfig)) !== JSON.stringify(baseline))
      throw new Error('The saved workflow changed. Reload before editing it again.')
    const proposed = structuredClone(value); delete proposed.compiled; delete proposed.contentHash
    for (const item of proposed.profiles) {
      if (!item.managerGuidance?.trim()) delete item.managerGuidance
      if (!item.external) delete item.external
    }
    const behavior = { ...(current.behaviorConfig as Record<string, unknown>), workflowAssistance: proposed }
    const updated = await updateDeploymentDraft(current.id, { behaviorConfig: external ? withSkillBindings(behavior, 'TASK', readSkillBindings(behavior)) : behavior })
    if (updated.deploymentId !== initial.deploymentId || updated.id !== current.id) throw new Error('The saved response has a different resource scope.')
    return read(updated.behaviorConfig)!
  }, onSuccess: async (saved) => {
    setBaseline(saved); setValue(saved)
    if (external || application) {
      void client.invalidateQueries({ queryKey: ['deployment-draft', initial.deploymentId] })
      void client.invalidateQueries({ queryKey: ['deployment-config-diff-center', initial.deploymentId] })
      void client.invalidateQueries({ queryKey: ['deployment-workspace', initial.deploymentId] })
    }
    await client.invalidateQueries({ queryKey: ['customer-specialist-assistance'] })
  } })
  const updateProfile = (patch: Partial<Profile>) => setValue(current => ({ ...current, profiles: current.profiles.map(item => item.id === profileId ? { ...item, ...patch } : item) }))
  const limitFields = segmentPolicyFields(Boolean(value.goal))
  const quickLimits = effectiveQuickLimits(value.policy)
  const writeLimitMismatch = application && (value.policy.maxWriteSteps > 0) !== value.profiles.some(row => row.writeActions.length > 0)
  const invalid = value.profiles.some(item => !item.name.trim() || !item.purpose.trim() || !item.instructions.trim())
    || taskError || application && !value.goal?.enabled || writeLimitMismatch
    || !!value.managedTeam && (!Number.isInteger(value.managedTeam.continuityMinutes) || value.managedTeam.continuityMinutes < 0
      || value.managedTeam.continuityMinutes > 60 || value.policy.maxModelCalls < 3 || !value.goal?.enabled)
    || !!bindingError || !!remote.length && value.policy.maxWriteSteps < 1
    || team && value.enabled && value.profiles.some(item => item.id !== value.defaultProfileId && !item.external
      && !(remote.length && item.execution === 'INTERNAL') && !item.readActions.length && !item.writeActions.length)
    || limitFields.some(([key, , min, max]) => !Number.isInteger(value.policy[key]) || value.policy[key] < min || value.policy[key] > max)
    || value.policy.maxWriteSteps > value.policy.maxActionSteps
    || !validGoalPolicy(value.goal)
  const disabled = !canEdit || save.isPending || !!worker && !canAdmin
  if (!application && depth !== 'advanced') return <Box sx={{ mb: 3 }}><Typography variant="subtitle2">{title}</Typography>
    <Typography variant="body2" color="text.secondary">{worker ? worker.bindingId : (value.profiles.length - Number(team)) + ' configured specialists'} · {value.enabled ? 'Enabled' : 'Disabled'} in draft</Typography></Box>
  return <Box component="section" aria-label={title} sx={{ mb: 3, minWidth: 0 }}>
    <Stack direction="row" justifyContent="space-between" alignItems="center" gap={2} flexWrap="wrap" sx={{ mb: 2 }}>
      <Typography variant="h6" sx={{ minWidth: 0 }}>{title}</Typography>
      {onCancel && !baseline && <Button disabled={save.isPending} onClick={onCancel}>Cancel</Button>}
      <Button startIcon={<SaveRounded />} variant="contained" disabled={disabled || !dirty || invalid} onClick={() => save.mutate()}>Save workflow draft</Button>
    </Stack>
    {external && !canAdmin && <Alert severity="info">Only a Brain administrator can change this worker.</Alert>}
    {save.isError && <Alert severity="error" sx={{ mb: 2 }}>{(save.error as Error).message}</Alert>}
    {save.isSuccess && !dirty && <Alert severity="success" sx={{ mb: 2 }}>Workflow draft saved. Publish and apply to update the assistant.</Alert>}
    {invalid && <Alert severity="warning" sx={{ mb: 2 }}>{taskError ? 'Use unique task codes with 2 to 64 uppercase letters, digits or underscores, starting with a letter.' : bindingError || (team ? 'Complete each specialist and choose internal tools or an external connection.' : worker ? 'A manager profile and valid goal limits with at least one write attempt are required.' : 'Complete each profile and keep limits within the displayed ranges. Write attempts cannot exceed tool steps.')}</Alert>}
    <FormControlLabel label={application ? 'Allow background tasks' : team ? 'Use team in autonomous conversations' : worker ? 'Enable external worker runs' : 'Enable workflow assistance'} control={<Switch checked={value.enabled} disabled={disabled} onChange={event => setValue(current => ({ ...current, enabled: event.target.checked }))} />} />
    {team && <FormControlLabel label="Manager review and continuity" control={<Switch disabled={disabled} checked={!!value.managedTeam}
      onChange={event => setValue(current => ({ ...current, managedTeam: event.target.checked ? teamDefaults : undefined }))} />} />}
    {value.managedTeam && <Stack direction={{ xs: 'column', sm: 'row' }} gap={1.5} flexWrap="wrap" sx={{ my: 2 }}>
      <TextField type="number" size="small" label="Continuity (minutes)" inputProps={{ min: 0, max: 60 }} disabled={disabled}
        value={value.managedTeam.continuityMinutes} onChange={event => setPolicy({ continuityMinutes: Number(event.target.value) })} />
      <TextField select size="small" label="Action details" sx={{ minWidth: 172 }} disabled={disabled}
        value={value.managedTeam.discovery} onChange={event => setPolicy({ discovery: event.target.value as ManagedTeam['discovery'] })}>
        <MenuItem value="AUTOMATIC">Automatic</MenuItem><MenuItem value="FULL">Full definitions</MenuItem>
      </TextField>
      <FormControlLabel label="Working memory" control={<Switch checked={value.managedTeam.workingMemory} disabled={disabled}
        onChange={event => setPolicy({ workingMemory: event.target.checked })} />} />
    </Stack>}
    {application && <Stack spacing={1.5} sx={{ my: 2 }}>
      <Typography variant="body2" color="text.secondary">Private backend only. Progress is saved with chat history.</Typography>
      {value.taskBindings.map((row, index) => <Stack key={index} direction={{ xs: 'column', sm: 'row' }} gap={1}>
        <TextField size="small" fullWidth label="Task code" value={row.task} disabled={disabled} inputProps={{ maxLength: 64 }}
          onChange={event => setValue(current => ({ ...current, taskBindings: current.taskBindings.map((item, at) =>
            at === index ? { ...item, task: event.target.value.toUpperCase() } : item) }))} />
        <TextField select size="small" fullWidth label="Assigned profile" value={row.profileId} disabled={disabled}
          onChange={event => setValue(current => ({ ...current, taskBindings: current.taskBindings.map((item, at) =>
            at === index ? { ...item, profileId: event.target.value } : item) }))}>
          {value.profiles.map(item => <MenuItem key={item.id} value={item.id}>{item.name}</MenuItem>)}
        </TextField>
        <Button color="error" startIcon={<RemoveCircleOutlineRounded />} disabled={disabled || value.taskBindings.length === 1}
          onClick={() => setValue(current => ({ ...current, taskBindings: current.taskBindings.filter((_, at) => at !== index) }))}>Remove</Button>
      </Stack>)}
      <Stack direction="row" gap={1} flexWrap="wrap">
        <Button startIcon={<AddRounded />} disabled={disabled || value.taskBindings.length >= 32}
          onClick={() => setValue(current => ({ ...current, taskBindings: [...current.taskBindings, { task: '', profileId }] }))}>Add task</Button>
        <Button startIcon={<AddRounded />} disabled={disabled || value.profiles.length >= 9} onClick={() => {
          const id = 'review-' + crypto.randomUUID()
          setValue(current => ({ ...current, profiles: [...current.profiles,
            { id, name: 'New profile', purpose: '', instructions: '', readActions: [], writeActions: [] }] }))
          setProfileId(id)
        }}>Add profile</Button>
        {profileId !== value.defaultProfileId && <Button color="error" startIcon={<RemoveCircleOutlineRounded />}
          disabled={disabled || value.taskBindings.some(row => row.profileId === profileId) || value.profiles.some(row => row.delegatedProfiles?.includes(profileId))}
          onClick={() => {
            setValue(current => ({ ...current, profiles: current.profiles.filter(row => row.id !== profileId) }))
            setProfileId(value.defaultProfileId)
          }}>Remove profile</Button>}
      </Stack>
    </Stack>}
    {team ? <Stack direction="row" alignItems="center" gap={1} flexWrap="wrap" sx={{ my: 1 }}>
      <Chip label="Limits from Conversation flow" size="small" />
      <Button startIcon={<AddRounded />} disabled={disabled || value.profiles.length >= 9} onClick={() => {
        const id = 'specialist-' + crypto.randomUUID()
        changeMembers([...value.profiles, { id, execution: 'INTERNAL', name: 'New specialist', purpose: '', instructions: '', readActions: [], writeActions: [] }], id)
      }}>Add specialist</Button>
      {!manager && <Button color="error" startIcon={<RemoveCircleOutlineRounded />} disabled={disabled || value.profiles.length <= 2}
        onClick={() => changeMembers(value.profiles.filter(item => item.id !== profileId), value.defaultProfileId)}>Remove specialist</Button>}
    </Stack> : <>
    <Box component="section" aria-label="Published goal policy" sx={{ my: 2 }}>
      <Stack direction="row" alignItems="center" gap={1} flexWrap="wrap"><Typography variant="subtitle2">Goal policy</Typography>{value.goal == null && <Chip size="small" variant="outlined" label="Not configured" />}</Stack>
      {!worker && !application && <FormControlLabel label="Enable autonomous goals" control={<Switch checked={Boolean(value.goal?.enabled)} disabled={disabled} onChange={event => {
        const enabled = event.target.checked
        setValue(current => ({ ...current, goal: { ...newGoalPolicy, ...current.goal, enabled } }))
      }} />} />}
      {value.goal && <Stack direction={{ xs: 'column', md: 'row' }} gap={2} sx={{ mt: 1, flexWrap: 'wrap' }}>
        {goalPolicyFields.map(([key, label, min, max]) => <TextField key={key} size="small" type="number" label={label} value={value.goal?.[key] ?? ''} disabled={disabled || !value.goal?.enabled}
          inputProps={{ min, max, step: 1 }} onChange={event => setValue(current => ({ ...current, goal: { ...current.goal!, [key]: event.target.value === '' ? undefined : Number(event.target.value) } }))} sx={{ width: { xs: '100%', md: 230 } }} />)}
      </Stack>}
    </Box>
    <Typography variant="subtitle2">{value.goal ? value.goal.enabled ? 'Execution segment limits' : 'Stored segment limits' : 'Quick edit limits'}</Typography>
    <Stack direction={{ xs: 'column', md: 'row' }} gap={2} sx={{ my: 2, flexWrap: 'wrap' }}>
      {limitFields.map(([key, label, min, max]) => {
        const outOfRange = !Number.isInteger(value.policy[key]) || value.policy[key] < min || value.policy[key] > max
        const writesExceedSteps = key === 'maxWriteSteps' && value.policy.maxWriteSteps > value.policy.maxActionSteps
        const writesDisabled = key === 'maxWriteSteps' && writeLimitMismatch
        return <TextField key={key} size="small" type="number" label={label} value={value.policy[key]} disabled={disabled} error={outOfRange || writesExceedSteps || writesDisabled}
          helperText={outOfRange ? `${value.goal ? 'Stored segment' : 'Quick edit'} range: ${min}-${max}. Choose a value in this range to save.` : writesExceedSteps ? 'Write attempts cannot exceed tool steps.' : writesDisabled ? (value.policy.maxWriteSteps ? 'Select a write action or set the limit to zero.' : 'Set a write limit or deselect write actions.') : undefined}
          inputProps={{ min, max, step: 1 }} onChange={event => setValue(current => ({ ...current, policy: { ...current.policy, [key]: Number(event.target.value) } }))} sx={{ width: { xs: '100%', md: 170 } }} />
      })}
    </Stack>
    {value.goal && !value.goal.enabled && <Box component="section" aria-label="Effective Quick edit limits" sx={{ my: 2 }}>
      <Typography variant="subtitle2">Effective Quick edit limits</Typography>
      <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(130px, 1fr))', gap: 1, my: 1 }}>
        {segmentPolicyFields(false).map(([key, label]) => <Box key={key}>
          <Typography component="dt" variant="caption" color="text.secondary">{label}</Typography>
          <Typography component="dd" variant="body2" sx={{ m: 0 }}>{quickLimits[key] ?? 'Unavailable'}</Typography>
        </Box>)}
      </Box>
    </Box>}
    </>}
    <Divider sx={{ my: 2 }} />
    <TextField select size="small" fullWidth label="Specialist profile" value={profileId} onChange={event => setProfileId(event.target.value)} sx={{ mb: 2 }}>
      {value.profiles.map(item => <MenuItem key={item.id} value={item.id}>{item.name}</MenuItem>)}
    </TextField>
    {profile && <Stack gap={2}>
      {team && !manager && <TextField select size="small" label="Execution" value={profile.execution ?? 'INTERNAL'}
        disabled={!canEdit || !canAdmin || save.isPending} onChange={event => {
          const next = event.target.value === 'EXTERNAL'
          if (next === !!worker) return
          if ((worker || profile.readActions.length || profile.writeActions.length)
            && !window.confirm(next ? 'Remove the selected local tools from this specialist?' : 'Remove the external connection from this specialist?')) return
          updateProfile({ execution: next ? 'EXTERNAL' : 'INTERNAL', external: next ? newWorker() : undefined,
            managerGuidance: undefined, readActions: [], writeActions: [] })
        }}>
        <MenuItem value="INTERNAL">Internal</MenuItem>
        <MenuItem value="EXTERNAL">External</MenuItem>
      </TextField>}
      {worker && <TextField size="small" label="Specialist ID" value={profile.id} InputProps={{ readOnly: true }} />}
      <TextField label="Name" value={profile.name} disabled={disabled} inputProps={{ maxLength: 120 }} onChange={event => updateProfile({ name: event.target.value })} />
      <TextField label="Outcome" value={profile.purpose} disabled={disabled} inputProps={{ maxLength: 500 }} onChange={event => updateProfile({ purpose: event.target.value })} />
      <TextField multiline minRows={5} maxRows={14} label="Instructions" value={profile.instructions} disabled={disabled} inputProps={{ maxLength: 8000 }}
        helperText={`${profile.instructions.length} / 8000 characters`} onChange={event => updateProfile({ instructions: event.target.value })} />
      {worker && <TextField multiline minRows={3} maxRows={12} label="Execution guidance (optional)"
        value={profile.managerGuidance ?? ''} disabled={disabled} inputProps={{ maxLength: 4000 }}
        helperText={`${profile.managerGuidance?.length ?? 0} / 4000 characters`}
        onChange={event => updateProfile({ managerGuidance: event.target.value })} />}
      {!team && !worker && <TextField select size="small" label={value.goal && !value.goal.enabled ? 'Stored delegated profiles' : 'Delegated profiles'} value={profile.delegatedProfiles ?? []} disabled={disabled || !value.goal?.enabled && !profile.delegatedProfiles?.length}
        helperText={value.goal && !value.goal.enabled && profile.delegatedProfiles?.length ? 'Inactive in Quick edit.' : undefined}
        SelectProps={{ multiple: true, displayEmpty: true, renderValue: selected => (selected as string[]).map(id => value.profiles.find(item => item.id === id)?.name ?? id).join(', ') || 'None' }}
        InputLabelProps={{ shrink: true }} sx={{ '& .MuiSelect-select': { whiteSpace: 'normal', overflowWrap: 'anywhere' } }}
        onChange={event => { const ids = event.target.value as unknown; if (Array.isArray(ids)) updateProfile({ delegatedProfiles: ids }) }}>
        {[...new Set([...value.profiles.filter(item => item.id !== profile.id).map(item => item.id), ...profile.delegatedProfiles ?? []])].map(id => <MenuItem key={id} value={id} sx={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>{value.profiles.find(item => item.id === id)?.name ?? id}</MenuItem>)}
      </TextField>}
      {worker ? <ExternalWorkerEditor key={profile.id} worker={worker} tools={options} disabled={disabled} loading={connections.isFetching}
        failed={connections.isError} onRefresh={() => void connections.refetch()} onChange={next => updateProfile({ external: next })} /> : manager ? <Stack gap={1}>
        <Typography variant="subtitle2">Delegates only</Typography>
        {value.profiles.filter(item => item.id !== value.defaultProfileId).map(item =>
          <Button key={item.id} variant="outlined" onClick={() => setProfileId(item.id)} sx={{ justifyContent: 'space-between', overflowWrap: 'anywhere' }}>
            {item.name} <span>{item.external ? 'External' : item.readActions.length + ' read / ' + item.writeActions.length + ' write'}</span>
          </Button>)}
      </Stack> : <>
      <Typography variant="subtitle2">Permitted tools</Typography>
      {application && profile.writeActions.length > 0 && <Alert severity="info">Writes require a private HTTPS receiver with operation receipts. Interactive confirmations are not bypassed.</Alert>}
      {tools.isError && <Alert severity="error">The available tools could not be loaded. Existing choices are preserved.</Alert>}
      <Stack direction="row" flexWrap="wrap" gap={1}>
        {(['readActions', 'writeActions'] as const).flatMap(kind => [...new Set([...(tools.data?.[kind] ?? []), ...(baseline?.profiles.find(item => item.id === profileId)?.[kind] ?? []), ...profile[kind]])].filter(action => (!application || !action.startsWith('authoring_')) && (!reserved.includes(action) || profile[kind].includes(action))).map(action =>
          <FormControlLabel key={`${kind}:${action}`} label={<Stack direction="row" gap={.5} alignItems="center"><Chip size="small" variant="outlined" label={kind === 'readActions' ? 'Read' : 'Write'} /><Typography variant="caption" sx={{ overflowWrap: 'anywhere' }}>{action}</Typography></Stack>}
            control={<Switch size="small" checked={profile[kind].includes(action)} disabled={disabled || !profile[kind].includes(action) && (!tools.isSuccess || !tools.data[kind].includes(action))} onChange={event => updateProfile({ [kind]: event.target.checked ? [...profile[kind], action] : profile[kind].filter(item => item !== action) })} />} />))}
      </Stack></>}
    </Stack>}
    {!team && !worker && !application && <>
    <Divider sx={{ my: 2 }} />
    <TextField select size="small" label="General questions" value={value.defaultProfileId} disabled={disabled} onChange={event => setValue(current => ({ ...current, defaultProfileId: event.target.value }))} sx={{ minWidth: 240, mb: 2 }}>
      {value.profiles.map(item => <MenuItem key={item.id} value={item.id}>{item.name}</MenuItem>)}
    </TextField>
    <Stack gap={1}>{value.taskBindings.map((binding, index) => <TextField key={binding.task} select size="small" label={binding.task.split('_').join(' ')} value={binding.profileId} disabled={disabled}
      onChange={event => setValue(current => ({ ...current, taskBindings: current.taskBindings.map((item, at) => at === index ? { ...item, profileId: event.target.value } : item) }))}>
      {value.profiles.map(item => <MenuItem key={item.id} value={item.id}>{item.name}</MenuItem>)}
    </TextField>)}</Stack>
    </>}
  </Box>
}
