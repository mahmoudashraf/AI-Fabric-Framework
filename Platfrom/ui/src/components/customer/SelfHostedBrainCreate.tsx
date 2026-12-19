import { useEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { Alert, Button, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField } from '@mui/material'
import AddRounded from '@mui/icons-material/AddRounded'
import { createSelfHostedBrain, fetchSelfHostedCatalogue } from '../../api/platformApi'
import { usePlatformAuth } from '../../auth/PlatformAuthProvider'
import { isCustomerSession } from '../../auth/customerSession'
import { brainPath } from '../../brain/brainNavigation'

const labels: Record<string, string> = {
  standard: 'Start from scratch',
  'ai-customer-experience': 'AI Customer Experience',
  'ai-support-experience': 'Support knowledge',
}

export function SelfHostedBrainCreate() {
  const { session, installation } = usePlatformAuth()
  const navigate = useNavigate()
  const client = useQueryClient()
  const [name, setName] = useState('')
  const [code, setCode] = useState('')
  const scope = JSON.stringify([session?.actorId, session?.customerId, installation?.mode])
  const currentScope = useRef(scope)
  currentScope.current = scope
  useEffect(() => () => { currentScope.current = '' }, [])
  const allowed = installation?.mode === 'SELF_HOSTED' && isCustomerSession(session)
  const catalogue = useQuery({ queryKey: ['self-hosted-catalogue', scope], queryFn: fetchSelfHostedCatalogue,
    enabled: allowed, retry: false })
  const templates = catalogue.data?.templates ?? []
  const selected = templates.find(template => template.code === code)
    ?? templates.find(template => template.code === 'ai-customer-experience') ?? templates[0]
  const creation = useMutation({
    mutationFn: (input: { name: string; templateCode: string; scope: string }) => createSelfHostedBrain({ name: input.name, templateCode: input.templateCode }),
    onSuccess: (brain, input) => {
      if (input.scope !== currentScope.current) return
      if (brain.binding?.customerId !== session?.customerId) throw new Error('The created Brain belongs to a different workspace.')
      void client.invalidateQueries({ queryKey: ['customer-deployment-portfolio', session?.customerId] })
      void client.invalidateQueries({ queryKey: ['deployments'] })
      navigate(brainPath(brain.id), { replace: true })
    },
  })
  const close = () => { if (!creation.isPending) navigate('/deployments', { replace: true }) }
  return <Dialog open fullWidth maxWidth="sm" onClose={close} aria-labelledby="local-brain-title">
    <DialogTitle id="local-brain-title">Create smart brain</DialogTitle>
    <DialogContent><Stack spacing={2} sx={{ pt: 1 }}>
      {!allowed && <Alert severity="error">A local workspace owner session is required.</Alert>}
      {catalogue.isPending && <CircularProgress size={24} aria-label="Loading local templates" />}
      {catalogue.isError && <Alert severity="error" action={<Button onClick={() => void catalogue.refetch()}>Retry</Button>}>{catalogue.error instanceof Error ? catalogue.error.message : 'Local templates could not be loaded.'}</Alert>}
      <TextField autoFocus label="Smart Brain name" value={name} onChange={event => setName(event.target.value)}
        inputProps={{ maxLength: 120 }} disabled={creation.isPending || !allowed} fullWidth />
      <TextField select label="Starting point" value={selected?.code ?? ''} onChange={event => setCode(event.target.value)}
        disabled={creation.isPending || !templates.length} fullWidth>
        {templates.map(template => <MenuItem key={template.code} value={template.code}>{labels[template.code] ?? template.code}</MenuItem>)}
      </TextField>
      {selected?.code === 'ai-support-experience' && <Alert severity="info">Support knowledge only. Tickets, human handover and LoomAI Desk are not configured.</Alert>}
      {catalogue.data && !catalogue.data.targets.some(target => target.registered) && <Alert severity="warning">Local hosting is not registered yet. You can save a draft; an instance administrator must connect Coolify before deployment.</Alert>}
      {creation.isError && <Alert severity="error">{creation.error instanceof Error ? creation.error.message : 'The Smart Brain could not be created.'}</Alert>}
    </Stack></DialogContent>
    <DialogActions sx={{ px: 3, pb: 2 }}><Button onClick={close} disabled={creation.isPending}>Cancel</Button>
      <Button variant="contained" startIcon={creation.isPending ? <CircularProgress size={16} color="inherit" /> : <AddRounded />}
        sx={{ textTransform: 'none', whiteSpace: 'nowrap' }}
        disabled={!allowed || !name.trim() || !selected || creation.isPending || catalogue.isError}
        onClick={() => selected && creation.mutate({ name: name.trim(), templateCode: selected.code, scope })}>
        {creation.isPending ? 'Creating...' : 'Create smart brain'}
      </Button>
    </DialogActions>
  </Dialog>
}
