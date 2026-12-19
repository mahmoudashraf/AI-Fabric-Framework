import { useEffect, useRef, useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Accordion, AccordionDetails, AccordionSummary, Alert, Box, Button, Checkbox, CircularProgress, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Grid, Stack, Step, StepLabel, Stepper, Switch, TextField, Typography } from '@mui/material'
import DownloadOutlined from '@mui/icons-material/DownloadOutlined'
import OpenInNewOutlined from '@mui/icons-material/OpenInNewOutlined'
import ExpandMoreRounded from '@mui/icons-material/ExpandMoreRounded'
import CheckCircleOutlined from '@mui/icons-material/CheckCircleOutlined'
import LinkOffOutlined from '@mui/icons-material/LinkOffOutlined'
import CloudOutlined from '@mui/icons-material/CloudOutlined'
import { authorizeAwsStorage, createAwsDocumentStorage, disconnectAwsStorage, documentStorageKeys, fetchAwsStorageInstructions, type HostedDocumentStorageConnection } from '../../api/documentStorageApi'

const initial = { name: 'My AWS knowledge', accountId: '', bucket: '', region: 'eu-north-1', rootPrefix: 'knowledge/', uploadsEnabled: true, kmsKeyArn: '' }

export function CustomerAwsStorageSetup({ deploymentId, scope, connection, canManage, available, onConnected, onStateChange }: {
  deploymentId: string; scope: string; connection?: HostedDocumentStorageConnection; canManage: boolean; available: boolean
  onConnected: (connection: HostedDocumentStorageConnection) => void; onStateChange: (state: { dirty: boolean; busy: boolean }) => void
}) {
  const client = useQueryClient()
  const [form, setForm] = useState({ ...initial })
  const [readerRoleArn, setReader] = useState(connection?.aws?.readerRoleArn ?? '')
  const [uploadRoleArn, setUploader] = useState(connection?.aws?.uploadRoleArn ?? '')
  const [confirmTestWrite, setConfirm] = useState(false), [busy, setBusy] = useState(false), [error, setError] = useState(''), [disconnect, setDisconnect] = useState(false)
  const abort = useRef<AbortController | null>(null), active = useRef(true), operations = useRef(new Map<string, string>())
  useEffect(() => { active.current = true; return () => { active.current = false; abort.current?.abort() } }, [])
  const dirty = !connection ? JSON.stringify(form) !== JSON.stringify(initial)
    : readerRoleArn !== (connection.aws?.readerRoleArn ?? '') || uploadRoleArn !== (connection.aws?.uploadRoleArn ?? '') || confirmTestWrite
  useEffect(() => { onStateChange({ dirty, busy }); return () => onStateChange({ dirty: false, busy: false }) }, [dirty, busy, onStateChange])
  const instructions = useQuery({ queryKey: ['aws-storage-instructions', scope, deploymentId, connection?.id],
    queryFn: ({ signal }) => fetchAwsStorageInstructions(deploymentId, connection!.id, signal), enabled: available && Boolean(connection), retry: false })
  const run = async (kind: 'create' | 'authorize' | 'disconnect') => {
    if (!canManage || !available || busy) return
    const fingerprint = JSON.stringify([kind, connection?.id, form, readerRoleArn, uploadRoleArn, confirmTestWrite])
    let operationKey = operations.current.get(fingerprint)
    if (!operationKey) { operationKey = crypto.randomUUID(); operations.current.set(fingerprint, operationKey) }
    const controller = new AbortController(); abort.current = controller; setBusy(true); setError('')
    try {
      const result = kind === 'create' ? await createAwsDocumentStorage(deploymentId, { ...form, operationKey }, controller.signal)
        : kind === 'authorize' ? await authorizeAwsStorage(deploymentId, connection!.id, { readerRoleArn, uploadRoleArn: connection?.aws?.uploadsEnabled ? uploadRoleArn : undefined, confirmTestWrite, operationKey }, controller.signal)
          : await disconnectAwsStorage(deploymentId, connection!.id, { operationKey }, controller.signal)
      if (!active.current || controller.signal.aborted) return
      operations.current.delete(fingerprint); setConfirm(false); setDisconnect(false)
      void client.invalidateQueries({ queryKey: documentStorageKeys.connections(scope, deploymentId) })
      onConnected(result)
    } catch (failure) { if (active.current && !controller.signal.aborted) setError(failure instanceof Error ? failure.message : 'AWS connection could not be confirmed.') }
    finally { if (active.current) setBusy(false) }
  }
  const download = () => {
    if (!instructions.data) return
    const url = URL.createObjectURL(new Blob([JSON.stringify(instructions.data.cloudFormationTemplate, null, 2)], { type: 'application/json' }))
    const anchor = document.createElement('a'); anchor.href = url; anchor.download = 'loomai-aws-storage-permissions.json'; anchor.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
  const verified = connection?.status === 'READY'
  const checking = connection?.status === 'PREPARING' && Boolean(connection.updatedAt && Date.parse(connection.updatedAt) > Date.now() - 300000)
  const locked = !canManage || busy || !available || checking
  return <Stack component="section" aria-label="Connect your AWS storage" spacing={2} sx={{ minWidth: 0 }}>
    <Stepper activeStep={!connection ? 0 : verified ? 3 : 1} alternativeLabel sx={{ '& .MuiStepLabel-label': { fontSize: 13 } }}>
      {['Bucket & folder', 'AWS permissions', 'Access verified'].map(label => <Step key={label}><StepLabel>{label}</StepLabel></Step>)}
    </Stepper>
    {!available && <Alert severity="info">AWS role connections are not available in this environment. Your existing storage connections remain unchanged.</Alert>}
    {checking && <Alert severity="info">AWS access checks are running. This connection refreshes automatically; you do not need to submit it again.</Alert>}
    {!connection ? <Stack component="form" spacing={2} onSubmit={event => { event.preventDefault(); void run('create') }}>
      <Grid container spacing={2}>
        {([['name', 'Connection name'], ['accountId', 'AWS account ID'], ['bucket', 'Existing S3 bucket'], ['region', 'AWS region'], ['rootPrefix', 'Allowed folder']] as const).map(([key, label]) => <Grid key={key} item xs={12} sm={key === 'rootPrefix' ? 12 : 6}>
          <TextField required fullWidth size="small" label={label} value={form[key]} disabled={locked} inputProps={{ maxLength: key === 'accountId' ? 12 : key === 'rootPrefix' ? 480 : 160 }}
            helperText={key === 'accountId' ? '12-digit account that owns this bucket' : key === 'rootPrefix' ? `s3://${form.bucket || 'your-bucket'}/${form.rootPrefix || 'knowledge/'} · All access stays inside this folder` : key === 'region' ? 'For example: eu-north-1' : undefined}
            onChange={event => setForm(previous => ({ ...previous, [key]: event.target.value }))} />
        </Grid>)}
      </Grid>
      <FormControlLabel control={<Switch inputProps={{ role: 'switch' }} checked={form.uploadsEnabled} disabled={locked} onChange={event => setForm(previous => ({ ...previous, uploadsEnabled: event.target.checked }))} />} label="Allow document uploads from Console" />
      <Accordion disableGutters variant="outlined" sx={{ borderRadius: 1 }}><AccordionSummary expandIcon={<ExpandMoreRounded />}>Advanced encryption</AccordionSummary><AccordionDetails>
        <TextField fullWidth size="small" label="Customer-managed KMS key ARN (optional)" value={form.kmsKeyArn} disabled={locked} onChange={event => setForm(previous => ({ ...previous, kmsKeyArn: event.target.value }))} />
      </AccordionDetails></Accordion>
      <Box><Button type="submit" variant="contained" startIcon={<CloudOutlined />} disabled={locked}>Continue to AWS permissions</Button></Box>
    </Stack> : <>
      {instructions.isPending && <CircularProgress size={22} aria-label="Loading AWS permission template" />}
      {instructions.isError && <Alert severity="error">{instructions.error.message}</Alert>}
      {!verified && connection.status !== 'DISCONNECTED' && <>
        <Alert severity="info">The permission template creates limited IAM roles only. It does not create, delete or change your bucket. Runtime access stays read-only.</Alert>
        <Stack direction={{ xs: 'column', sm: 'row' }} gap={1}>
          <Button variant="outlined" startIcon={<DownloadOutlined />} disabled={!instructions.data || busy} onClick={download}>Download permission template</Button>
          <Button component="a" href={`https://console.aws.amazon.com/cloudformation/home?region=${encodeURIComponent(connection.region)}#/stacks/create/template`} target="_blank" rel="noopener noreferrer" startIcon={<OpenInNewOutlined />}>Open AWS CloudFormation</Button>
        </Stack>
        <Typography variant="body2" color="text.secondary">Create a stack with the downloaded template, then enter the role ARNs from its Outputs.</Typography>
        <TextField required fullWidth size="small" label="Read-only role ARN" value={readerRoleArn} disabled={locked} onChange={event => setReader(event.target.value)} placeholder={instructions.data ? `arn:aws:iam::${connection.aws?.accountId}:role/${instructions.data.readerRoleName}` : ''} />
        {connection.aws?.uploadsEnabled && <>
          <TextField required fullWidth size="small" label="Console upload role ARN" value={uploadRoleArn} disabled={locked} onChange={event => setUploader(event.target.value)} placeholder={instructions.data ? `arn:aws:iam::${connection.aws?.accountId}:role/${instructions.data.uploadRoleName}` : ''} />
          <FormControlLabel control={<Checkbox checked={confirmTestWrite} disabled={locked} onChange={event => setConfirm(event.target.checked)} />} label="I authorize one small connection-test object inside the allowed folder. It will not be indexed." />
        </>}
        <Box><Button variant="contained" startIcon={busy ? <CircularProgress size={16} /> : <CheckCircleOutlined />} disabled={locked || !readerRoleArn.trim() || Boolean(connection.aws?.uploadsEnabled && (!uploadRoleArn.trim() || !confirmTestWrite))} onClick={() => void run('authorize')}>{busy ? 'Checking AWS access...' : 'Check and connect AWS storage'}</Button></Box>
      </>}
      {verified && <Alert severity="success">AWS storage connected. Documents stay in your bucket; indexing uses a separate read-only connection.</Alert>}
      {connection.status === 'DISCONNECTED' && <Alert severity="warning">Disconnected. New uploads and runtime credential renewal are blocked. Your bucket and files have not been deleted.</Alert>}
      {connection.status !== 'DISCONNECTED' && <Box><Button color="inherit" size="small" startIcon={<LinkOffOutlined />} disabled={locked} onClick={() => setDisconnect(true)}>Disconnect AWS storage</Button></Box>}
    </>}
    {error && <Alert severity="error">{error}</Alert>}
    {!error && connection?.lastError && <Alert severity="error">{connection.lastError}</Alert>}
    <Dialog open={disconnect} onClose={() => !busy && setDisconnect(false)} maxWidth="xs" fullWidth><DialogTitle>Disconnect this AWS storage?</DialogTitle><DialogContent>
      <Typography variant="body2">Uploads and new runtime credentials will stop. Existing short-lived sessions may remain valid until they expire. No bucket, file, vector or conversation will be deleted.</Typography>
    </DialogContent><DialogActions><Button onClick={() => setDisconnect(false)} disabled={busy}>Keep connected</Button><Button color="error" variant="contained" onClick={() => void run('disconnect')} disabled={locked}>Disconnect</Button></DialogActions></Dialog>
  </Stack>
}
