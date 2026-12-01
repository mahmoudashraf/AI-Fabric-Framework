import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link as RouterLink, useLocation } from 'react-router-dom'
import { Alert, Box, Button, Checkbox, Chip, Divider, FormControlLabel, LinearProgress, MenuItem, Stack, TextField, Typography } from '@mui/material'
import CheckCircleOutlineRounded from '@mui/icons-material/CheckCircleOutlineRounded'
import DownloadRounded from '@mui/icons-material/DownloadRounded'
import KeyRounded from '@mui/icons-material/KeyRounded'
import AddRounded from '@mui/icons-material/AddRounded'
import RefreshRounded from '@mui/icons-material/RefreshRounded'
import { fetchCompatibleDeploymentSourceArtifacts, fetchDeploymentVersions } from '../api/platformApi'
import { customerHostedAccessDenied, customerHostedError, customerHostedKeys, downloadCustomerHostedBundle, fetchCustomerHostedTarget, fetchCustomerHostedTargets,
  issueCustomerHostedCredentials, previewCustomerHostedBrain, registerCustomerHostedTarget, saveCustomerHostedFile, verifyCustomerHostedTarget,
  type CustomerHostedPreview, type CustomerHostedTarget, type RegisterCustomerHostedTarget } from '../api/customerHostedBrainApi'
import { usePlatformAuth } from '../auth/PlatformAuthProvider'
import { useBrainEditor } from './BrainWorkspaceContext'
import { brainPath } from './brainNavigation'
import { environmentAllowed, type DeploymentPolicy } from '../developer/deploymentPolicy'

type Props = { brainId: string; targetProfileId: string; environment?: string; policy?: DeploymentPolicy | null; customerId?: string | null; canOperate: boolean; initialVersionId?: string | null }
type ScopedProps = Props & { scope: string; environment: string; allowedEnvironments: string[]; onAccessDenied: (error: unknown) => void }
type CommandProps = ScopedProps & { onBusyChange: (busy: boolean) => void }

export function customerHostedContextHref(brainId: string, section: string, search: string, target?: CustomerHostedTarget): string {
  const params = new URLSearchParams(search)
  params.delete('panel')
  if (target) { params.set('targetProfileId', target.targetId); params.set('releaseId', target.releaseId) }
  return `${brainPath(brainId, section)}${params.size ? `?${params}` : ''}`
}

// Match the server's origin-only URL contract; backend still owns DNS, reachability and SSRF enforcement.
export function customerHostedAddressError(value: string, origin = false): string | null {
  try {
    const url = new URL(value)
    if (url.protocol !== 'https:' || url.username || url.password || url.search || url.hash || url.hostname.includes('*')
      || !/^https:\/\/[^/?#@\\\s%]+\/?$/i.test(value)) throw new Error()
    const host = url.hostname.toLowerCase()
    if (!origin && (value.length > 2048 || url.port && url.port !== '443' || !host.includes('.') || host.endsWith('.')
      || host.endsWith('.localhost') || host.endsWith('.local') || host.endsWith('.internal') || /^[0-9.]+$/.test(host)
      || host.includes(':'))) throw new Error()
    return null
  } catch { return origin ? 'Use exact HTTPS origins without paths, credentials, queries or fragments. Explicit ports are allowed.'
    : 'Use a public HTTPS hostname on port 443, without a path, IP address, localhost, credentials, query or fragment.' }
}

export function customerHostedConnectionVerified(target: CustomerHostedTarget): boolean {
  return target.verified === true && Boolean(target.releaseId && target.targetId && target.versionId)
    && !['HOST_NOT_DEPLOYED', 'VERIFICATION_FAILED', 'REVOKED'].includes(target.state)
    && target.checks.length > 0 && target.checks.every(check => check.status === 'PASSED')
}

export function customerHostedStateLabel(target: CustomerHostedTarget): string {
  if (customerHostedConnectionVerified(target)) return 'Connection verified'
  if (target.state === 'HOST_NOT_DEPLOYED' || target.state === 'REGISTERED') return 'Waiting for installation'
  if (target.state === 'VERIFICATION_FAILED') return 'Verification failed'
  return 'Installation not verified'
}

function useCommandLifetime() {
  const active = useRef(true)
  const controller = useRef<AbortController | null>(null)
  const locked = useRef(false)
  useLayoutEffect(() => {
    active.current = true
    return () => { active.current = false; controller.current?.abort() }
  }, [])
  return { active, controller, locked }
}

export function CustomerHostedBrainExport(props: Props) {
  const auth = usePlatformAuth()
  const { session } = auth
  const client = useQueryClient()
  const [denial, setDenial] = useState<{ scope: string; message: string } | null>(null)
  const authenticated = Boolean(session?.authenticated && !customerHostedAccessDenied(auth.error))
  const scope = JSON.stringify([authenticated, session?.actorId, session?.authenticationMode, session?.role, session?.customerId, props.customerId, props.canOperate])
  const purge = useCallback(() => {
    const filter = { queryKey: customerHostedKeys.authority(scope) }
    void client.cancelQueries(filter)
    client.removeQueries(filter)
  }, [client, scope])
  const onAccessDenied = useCallback((error: unknown) => {
    if (!customerHostedAccessDenied(error)) return
    setDenial({ scope, message: customerHostedError(error) })
    purge()
  }, [scope, purge])
  useLayoutEffect(() => {
    const unsubscribe = client.getQueryCache().subscribe(event => {
      if (event.type === 'updated' && event.query.queryKey[0] === 'customer-hosted-brain'
        && event.query.queryKey[1] === scope) onAccessDenied(event.query.state.error)
    })
    return () => { unsubscribe(); purge() }
  }, [client, scope, onAccessDenied, purge])
  if (!authenticated || !session || !props.brainId
    || (session.role === 'CUSTOMER_ADMIN' && props.customerId && props.customerId !== session.customerId)) return null
  if (!props.canOperate) return <Alert severity="info">Brain administrator access is required for deployment bundles and target credentials.</Alert>
  const allowedEnvironments = ['staging', 'production'].filter(environment => environmentAllowed(props.policy, environment))
  const initialEnvironment = allowedEnvironments.includes(props.environment ?? '') ? props.environment!
    : allowedEnvironments.includes('staging') ? 'staging' : allowedEnvironments[0] ?? ''
  if (!initialEnvironment) return <Alert severity="info">This Brain's resource policy does not allow a staging or production customer-hosted installation.</Alert>
  if (denial?.scope === scope) return <Alert severity="error" action={<Button startIcon={<RefreshRounded />} onClick={() => setDenial(null)}>Retry access</Button>}>{denial.message}</Alert>
  return <HostedExportScope key={`${scope}:${props.brainId}:${props.targetProfileId}:${initialEnvironment}:${allowedEnvironments.join(',')}`} {...props}
    environment={initialEnvironment} allowedEnvironments={allowedEnvironments} scope={scope} onAccessDenied={onAccessDenied} />
}

function HostedExportScope(props: ScopedProps) {
  const { brainId, targetProfileId, allowedEnvironments, scope, canOperate } = props
  const client = useQueryClient()
  const [selection, setSelection] = useState<string | null>(null)
  const [commandBusy, setCommandBusy] = useState(false)
  const targetsKey = customerHostedKeys.targets(scope, brainId)
  const targets = useQuery({ queryKey: targetsKey, queryFn: ({ signal }) => fetchCustomerHostedTargets(brainId, signal), retry: false })
  const ownedTargets = (targets.isSuccess ? targets.data ?? [] : []).filter(target => target.deploymentId === brainId && allowedEnvironments.includes(target.environment))
  const targetId = selection ?? ownedTargets.find(target => target.targetId === targetProfileId)?.targetId ?? ''
  const selectedTarget = ownedTargets.find(target => target.targetId === targetId)
  const registered = (target: CustomerHostedTarget) => {
    if (target.deploymentId !== brainId || !allowedEnvironments.includes(target.environment)) return
    client.setQueryData<CustomerHostedTarget[]>(targetsKey, old => [target, ...(old ?? []).filter(item => item.targetId !== target.targetId)])
    client.setQueryData(customerHostedKeys.target(scope, brainId, target.targetId), target)
    setSelection(target.targetId)
    for (const key of ['brain-target-options', 'deployment-releases', 'deployment-workspace']) void client.invalidateQueries({ queryKey: [key, brainId] })
  }
  return <Stack spacing={2} data-customer-hosted-export sx={{ minWidth: 0, '& .MuiButton-root': { whiteSpace: 'normal' },
    '& .MuiAlert-message, & dd': { minWidth: 0, overflowWrap: 'anywhere' } }}>
    <Typography variant="body2" color="text.secondary">Customer-managed infrastructure | Existing app assignments stay unchanged.</Typography>
    <Alert severity="info">You operate the host, TLS/DNS, storage and backups. Supply your own provider credentials locally. Registry pull access is separate; a bundle download does not grant image access. Conversation, vector and business data are not migrated.</Alert>
    {targets.isPending && <LinearProgress aria-label="Loading customer-hosted installations" />}
    {targets.isError && <Alert severity="warning" action={<Button startIcon={<RefreshRounded />} onClick={() => void targets.refetch()}>Retry</Button>}>Installation list unavailable. {customerHostedError(targets.error)}</Alert>}
    <Stack direction="row" spacing={1} alignItems="center">
    <TextField select fullWidth size="small" label="Installation" value={targetId} SelectProps={{ displayEmpty: true }} InputLabelProps={{ shrink: true }} disabled={commandBusy || targets.isPending || targets.isError} onChange={event => { if (!commandBusy) setSelection(event.target.value) }} sx={{ maxWidth: 560 }}>
      <MenuItem value="">New installation</MenuItem>
      {ownedTargets.map(target => <MenuItem key={target.targetId} value={target.targetId}>{target.name}</MenuItem>)}
    </TextField>
    <Button startIcon={<RefreshRounded />} disabled={commandBusy || targets.isFetching} onClick={() => void targets.refetch()}>Refresh installations</Button>
    </Stack>
    {targets.isSuccess && (selectedTarget ? <HostedInstallation key={targetId} {...props} environment={selectedTarget.environment} targetId={targetId} onBusyChange={setCommandBusy} />
      : targetId ? <Alert severity="warning">The selected installation is unavailable under this Brain's resource policy.</Alert>
        : <NewHostedInstallation {...props} canOperate={canOperate} onRegistered={registered} onBusyChange={setCommandBusy} />)}
  </Stack>
}

function NewHostedInstallation({ brainId, environment: initialEnvironment, allowedEnvironments, scope, initialVersionId, canOperate, onRegistered, onBusyChange, onAccessDenied }: CommandProps & { onRegistered: (target: CustomerHostedTarget) => void }) {
  const location = useLocation()
  const [environment, setEnvironment] = useState(initialEnvironment)
  const [versionId, setVersionId] = useState(initialVersionId ?? '')
  const [sourceArtifactId, setSourceArtifactId] = useState('')
  const [name, setName] = useState('')
  const [runtimeBaseUrl, setRuntimeBaseUrl] = useState('')
  const [origins, setOrigins] = useState('')
  const [confirmed, setConfirmed] = useState(false)
  const [preview, setPreview] = useState<CustomerHostedPreview | null>(null)
  const operation = useRef<{ identity: string; key: string } | null>(null)
  const lifetime = useCommandLifetime()
  const versions = useQuery({ queryKey: customerHostedKeys.versions(scope, brainId), queryFn: ({ signal }) => fetchDeploymentVersions(brainId, signal), retry: false })
  const published = (versions.isSuccess ? versions.data ?? [] : []).filter(version => version.deploymentId === brainId && version.status === 'PUBLISHED')
  const version = published.find(item => item.id === versionId)
  const sources = useQuery({ queryKey: customerHostedKeys.sources(scope, brainId, versionId),
    queryFn: ({ signal }) => fetchCompatibleDeploymentSourceArtifacts(brainId, versionId, signal), enabled: Boolean(version), retry: false })
  const source = sources.isSuccess ? sources.data?.find(item => item.id === sourceArtifactId) : undefined
  const allowedOrigins = [...new Set(origins.split(/\r?\n/).map(value => value.trim()).filter(Boolean))]
  const addressError = runtimeBaseUrl.trim() ? customerHostedAddressError(runtimeBaseUrl.trim()) : null
  const originsError = allowedOrigins.map(value => customerHostedAddressError(value, true)).find(Boolean)
  const previewCurrent = preview?.versionId === versionId && preview.sourceArtifactId === sourceArtifactId && Boolean(version && source)
  const choicesReady = versions.isSuccess && sources.isSuccess && !versions.isFetching && !sources.isFetching
  const eligible = previewCurrent && choicesReady && preview.eligible && preview.fundingMode === 'CUSTOMER_KEY' && preview.blockers.length === 0
  const check = useMutation({ mutationFn: async () => {
    const controller = new AbortController()
    lifetime.controller.current = controller
    const result = await previewCustomerHostedBrain(brainId, { versionId, sourceArtifactId }, controller.signal)
    controller.signal.throwIfAborted()
    return result
  }, onSuccess: result => { if (lifetime.active.current) setPreview(result) }, onError: onAccessDenied, retry: false })
  const register = useMutation({ mutationFn: async (body: RegisterCustomerHostedTarget) => {
    const controller = new AbortController()
    lifetime.controller.current = controller
    const result = await registerCustomerHostedTarget(brainId, body, controller.signal)
    controller.signal.throwIfAborted()
    if (result.deploymentId !== brainId || result.environment !== environment || result.versionId !== body.versionId || result.sourceArtifactId !== body.sourceArtifactId) throw new Error('Installation scope mismatch.')
    return result
  }, onSuccess: result => { if (lifetime.active.current) { operation.current = null; onRegistered(result) } }, onError: onAccessDenied, retry: false })
  const busy = check.isPending || register.isPending
  useEffect(() => { onBusyChange(busy); return () => onBusyChange(false) }, [busy, onBusyChange])
  useBrainEditor({ dirty: Boolean(name || runtimeBaseUrl || origins || confirmed || environment !== initialEnvironment), busy, message: `Customer-hosted setup | ${environment} | Existing runtime unchanged.` })
  const command = async (kind: 'check' | 'register') => {
    if (!lifetime.active.current || !canOperate || busy || lifetime.locked.current || !version || !source || !versions.isSuccess || !sources.isSuccess) return
    lifetime.locked.current = true
    try {
      if (kind === 'check') { setPreview(null); register.reset(); await check.mutateAsync() }
      else {
        if (!eligible || !confirmed || !allowedEnvironments.includes(environment) || !name.trim() || !runtimeBaseUrl.trim() || addressError || originsError) return
        const fields = { name: name.trim(), environment, runtimeBaseUrl: runtimeBaseUrl.trim(), allowedOrigins, versionId, sourceArtifactId }
        const identity = JSON.stringify(fields)
        if (operation.current?.identity !== identity) operation.current = { identity, key: crypto.randomUUID() }
        await register.mutateAsync({ ...fields, confirmCustomerManagedCredentials: true, operationKey: operation.current.key })
      }
    } catch { /* Safe, nonsecret errors are rendered below. */ }
    finally { lifetime.locked.current = false }
  }
  return <Stack spacing={2}>
    <TextField select size="small" label="Installation environment" value={environment} disabled={busy || !canOperate}
      onChange={event => { if (!busy && canOperate && allowedEnvironments.includes(event.target.value)) { setEnvironment(event.target.value); setConfirmed(false) } }}
      helperText={allowedEnvironments.length === 1 && allowedEnvironments[0] === 'staging' ? 'This Brain is staging only.' : 'Creates a new target on your infrastructure; no LoomAI-hosted server is required.'} sx={{ maxWidth: 560 }}>
      {allowedEnvironments.map(value => <MenuItem key={value} value={value}>{value === 'staging' ? 'Staging' : 'Production'}</MenuItem>)}
    </TextField>
    <Typography component="h2" fontSize={18} fontWeight={650}>Choose a published version</Typography>
    <Typography variant="body2" color="text.secondary">The initial profile supports OpenAI with local Lucene search and customer-supplied credentials. Requirements checks identify any configured dependencies that need a different hosting contract.</Typography>
    <Stack direction={{ xs: 'column', md: 'row' }} spacing={2}>
      <TextField select fullWidth size="small" label="Published version" value={version ? versionId : ''} disabled={busy || !versions.isSuccess} onChange={event => { setVersionId(event.target.value); setSourceArtifactId(''); setPreview(null); check.reset(); register.reset() }}>
        {published.map(item => <MenuItem key={item.id} value={item.id}>{item.versionLabel}</MenuItem>)}
      </TextField>
      <TextField select fullWidth size="small" label="Runtime image" value={source ? sourceArtifactId : ''} disabled={busy || !version || !sources.isSuccess} onChange={event => { setSourceArtifactId(event.target.value); setPreview(null); check.reset(); register.reset() }}>
        {(sources.isSuccess ? sources.data ?? [] : []).map(item => <MenuItem key={item.id} value={item.id} sx={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>{item.imageReference}</MenuItem>)}
      </TextField>
    </Stack>
    {versions.isPending || sources.isFetching ? <LinearProgress aria-label="Loading published version and compatible images" /> : null}
    {(versions.isError || sources.isError) && <Alert severity="error">Published version or image choices unavailable. {customerHostedError(versions.error ?? sources.error)} <Button startIcon={<RefreshRounded />} onClick={() => { void versions.refetch(); if (version) void sources.refetch() }}>Retry</Button></Alert>}
    {versions.isSuccess && !published.length && <Alert severity="info">Publish a version in Updates before preparing a deployment bundle.</Alert>}
    {version && sources.isSuccess && !sources.data.length && <Alert severity="warning">No compatible runtime image is available for this published version.</Alert>}
    {source && <Typography variant="caption" sx={{ overflowWrap: 'anywhere' }}>Image digest: {source.imageDigest ?? 'Unavailable; requirements checks must qualify this image.'}</Typography>}
    <Box><Button variant="outlined" startIcon={<CheckCircleOutlineRounded />} disabled={!canOperate || busy || !version || !source || !versions.isSuccess || !sources.isSuccess} onClick={() => void command('check')}>{check.isPending ? 'Checking requirements...' : 'Check requirements'}</Button></Box>
    {check.isError && <Alert severity="error">Requirements check unavailable. {customerHostedError(check.error)}</Alert>}
    {previewCurrent && <>
      <Alert severity={eligible ? 'success' : 'warning'}>{eligible ? 'Ready to register this installation.' : !choicesReady ? 'Version or image choices are unavailable. Refresh before continuing.' : 'Setup required. This version cannot be packaged yet.'}</Alert>
      {preview.blockers.map((blocker, index) => <Alert severity="warning" key={`${blocker.code}:${index}`}>{blocker.message}<Typography variant="caption" display="block">{blocker.code}</Typography></Alert>)}
      <LocalRequirements secrets={preview.requiredLocalSecrets} />
      {preview.excludedData.length > 0 && <Typography variant="body2" color="text.secondary">Not included: {preview.excludedData.join(', ')}.</Typography>}
    </>}
    <Stack direction="row" flexWrap="wrap" useFlexGap gap={1}>
      {[['models', 'AI models'], ['capabilities', 'AI capabilities'], ['knowledge/search', 'Search settings'], ['secrets', 'Keys & secrets']].map(([section, label]) =>
        <Button key={section} size="small" component={RouterLink} to={customerHostedContextHref(brainId, section, location.search)}>{label}</Button>)}
    </Stack>
    <Divider />
    <Typography component="h2" fontSize={18} fontWeight={650}>Register your installation</Typography>
    <Typography variant="body2" color="text.secondary">Use a Linux/amd64 host with Docker Compose, persistent storage and a public HTTPS runtime hostname on port 443 reachable by LoomAI. Registration creates a new {environment} target and release; it does not start containers or switch an app.</Typography>
    <TextField label="Installation name" size="small" value={name} disabled={busy || !canOperate} onChange={event => setName(event.target.value)} inputProps={{ maxLength: 120 }} />
    <TextField label="HTTPS runtime address" size="small" value={runtimeBaseUrl} disabled={busy || !canOperate} onChange={event => setRuntimeBaseUrl(event.target.value)} error={Boolean(addressError)} helperText={addressError ?? 'Public HTTPS hostname on port 443, without a path. An optional trailing / is allowed.'} autoComplete="off" />
    <TextField label="Allowed website origins" size="small" multiline minRows={2} value={origins} disabled={busy || !canOperate} onChange={event => setOrigins(event.target.value)} error={Boolean(originsError)} helperText={originsError ?? 'Exact HTTPS origins, one per line; explicit ports are allowed. Empty means no browser origins.'} autoComplete="off" />
    <FormControlLabel control={<Checkbox checked={confirmed} disabled={busy || !canOperate} onChange={event => setConfirmed(event.target.checked)} />} label="I will supply customer-owned credentials locally and manage this host, its security and provider costs." />
    {register.isError && <Alert severity="error">Registration could not be confirmed. {customerHostedError(register.error)}</Alert>}
    <Box><Button variant="contained" startIcon={<AddRounded />} disabled={!canOperate || busy || !eligible || !confirmed || !name.trim() || !runtimeBaseUrl.trim() || Boolean(addressError || originsError)} onClick={() => void command('register')}>{register.isPending ? 'Registering...' : 'Register installation'}</Button></Box>
  </Stack>
}

function LocalRequirements({ secrets }: { secrets: string[] }) {
  return <Box><Typography variant="body2" fontWeight={600}>Credentials to supply on your host</Typography>
    {secrets.length ? secrets.map(secret => <Typography key={secret} variant="body2" sx={{ overflowWrap: 'anywhere' }}>{secret}</Typography>)
      : <Typography variant="body2" color="text.secondary">No additional local credential names were reported.</Typography>}
    <Typography variant="caption" color="text.secondary">Provider keys are not collected here or copied from LoomAI. Keep credential files and expanded container configuration out of support logs.</Typography>
  </Box>
}

function HostedInstallation({ brainId, scope, environment, canOperate, targetId, onBusyChange, onAccessDenied }: CommandProps & { targetId: string }) {
  const location = useLocation()
  const client = useQueryClient()
  const lifetime = useCommandLifetime()
  const [credentialConsent, setCredentialConsent] = useState(false)
  const [notice, setNotice] = useState('')
  const [verificationUnavailable, setVerificationUnavailable] = useState(false)
  const key = customerHostedKeys.target(scope, brainId, targetId)
  const query = useQuery({ queryKey: key, queryFn: ({ signal }) => fetchCustomerHostedTarget(brainId, targetId, signal), retry: false, refetchOnWindowFocus: false })
  const target = query.data?.deploymentId === brainId && query.data.targetId === targetId && query.data.environment === environment ? query.data : null
  const mutation = useMutation({ mutationFn: async (kind: 'bundle' | 'credentials' | 'verify') => {
    const controller = new AbortController()
    lifetime.controller.current = controller
    if (kind === 'verify') {
      const result = await verifyCustomerHostedTarget(brainId, targetId, controller.signal)
      controller.signal.throwIfAborted()
      if (result.deploymentId !== brainId || result.targetId !== targetId || result.environment !== environment) throw new Error('Installation scope mismatch.')
      await client.cancelQueries({ queryKey: key, exact: true })
      if (!lifetime.active.current) return
      client.setQueryData(key, result)
      setVerificationUnavailable(false)
      void client.invalidateQueries({ queryKey: customerHostedKeys.targets(scope, brainId) })
      for (const name of ['deployment-releases', 'deployment-workspace', 'brain-target-options']) void client.invalidateQueries({ queryKey: [name, brainId] })
    } else {
      const blob = await (kind === 'bundle' ? downloadCustomerHostedBundle : issueCustomerHostedCredentials)(brainId, targetId, controller.signal)
      if (!lifetime.active.current || controller.signal.aborted) return
      saveCustomerHostedFile(blob, kind)
      setNotice(kind === 'bundle' ? 'Compose bundle offered for download. Downloading is not deployment or verification.' : 'Credentials file offered for download. Store it securely on this installation only.')
      if (kind === 'credentials') setCredentialConsent(false)
    }
  }, onError: onAccessDenied, retry: false })
  const busy = mutation.isPending
  useEffect(() => { onBusyChange(busy); return () => onBusyChange(false) }, [busy, onBusyChange])
  useBrainEditor({ dirty: false, busy, message: `Customer-hosted installation | ${environment} | App assignment unchanged.` })
  const command = async (kind: 'bundle' | 'credentials' | 'verify') => {
    if (!lifetime.active.current || !canOperate || !target || !query.isSuccess || query.isFetching || busy || lifetime.locked.current || (kind === 'credentials' && !credentialConsent)) return
    lifetime.locked.current = true
    setNotice('')
    if (kind === 'verify') setVerificationUnavailable(true)
    try { await mutation.mutateAsync(kind) } catch { /* Never render transport bodies or credential material. */ }
    finally { lifetime.locked.current = false }
  }
  const verified = Boolean(target && query.isSuccess && !query.isFetching && !verificationUnavailable && customerHostedConnectionVerified(target))
  if (query.isPending) return <LinearProgress aria-label="Loading installation binding" />
  if (!target || query.isError) return <Alert severity="error" action={<Button startIcon={<RefreshRounded />} onClick={() => void query.refetch()}>Retry</Button>}>Installation state unavailable. {customerHostedError(query.error)}</Alert>
  return <Stack spacing={2} data-customer-hosted-installation>
    <Stack direction="row" gap={1} flexWrap="wrap" useFlexGap alignItems="center"><Typography component="h2" fontSize={18} fontWeight={650}>{target.name}</Typography>
      <Chip size="small" color={verified ? 'success' : target.state === 'VERIFICATION_FAILED' ? 'warning' : 'default'} label={verificationUnavailable ? 'Connection check unavailable' : query.isFetching ? 'Refreshing state...' : customerHostedStateLabel(target)} /></Stack>
    <Box component="dl" sx={{ m: 0, display: 'grid', gridTemplateColumns: { xs: '1fr', sm: '140px minmax(0, 1fr)' }, gap: 0.75, fontSize: 14, '& dd': { m: 0 } }}>
      {[['Environment', target.environment], ['Runtime address', target.runtimeBaseUrl], ['Published version', target.versionId], ['Image artifact', target.sourceArtifactId], ['Target binding', target.targetId], ['Release binding', target.releaseId], ['Recorded state', target.state], ['Funding', 'Your provider credentials'], ['Last verified', target.verifiedAt ? new Date(target.verifiedAt).toLocaleString() : 'Not verified']].map(([label, value]) =>
        <Box key={label} sx={{ display: 'contents' }}><Box component="dt" color="text.secondary">{label}</Box><Box component="dd">{value}</Box></Box>)}
    </Box>
    {notice && <Alert severity="info">{notice}</Alert>}
    {mutation.isError && <Alert severity="error">{customerHostedError(mutation.error)}</Alert>}
    <Divider />
    <Typography component="h3" fontSize={16} fontWeight={650}>Download and install</Typography>
    <Typography variant="body2">The Compose archive contains configuration and installation instructions, not credentials or existing data. Install it on your host, supply the local prerequisites, then test the registered connection.</Typography>
    <Box><Button variant="outlined" startIcon={<DownloadRounded />} disabled={!canOperate || busy || query.isFetching} onClick={() => void command('bundle')}>Download Compose bundle</Button></Box>
    <LocalRequirements secrets={target.requiredLocalSecrets} />
    <FormControlLabel control={<Checkbox checked={credentialConsent} disabled={!canOperate || busy} onChange={event => setCredentialConsent(event.target.checked)} />} label="I am authorized to retrieve this installation's target credentials and will store the downloaded file securely." />
    <Box><Button variant="outlined" startIcon={<KeyRounded />} disabled={!canOperate || busy || query.isFetching || !credentialConsent} onClick={() => void command('credentials')}>Issue & download credentials</Button></Box>
    <Divider />
    <Typography component="h3" fontSize={16} fontWeight={650}>Verify the installed connection</Typography>
    <Typography variant="body2" color="text.secondary">Read-only connection and exact release checks. No test message, business action or paid inference is started.</Typography>
    {target.checks.map((check, index) => <Alert severity={check.status === 'PASSED' ? 'success' : 'warning'} key={`${check.code}:${index}`}>{check.message}<Typography variant="caption" display="block">{check.code} | {check.status}</Typography></Alert>)}
    <Stack direction="row" flexWrap="wrap" useFlexGap gap={1}>
      <Button variant="contained" startIcon={<CheckCircleOutlineRounded />} disabled={!canOperate || busy || query.isFetching} onClick={() => void command('verify')}>{busy && mutation.variables === 'verify' ? 'Checking connection...' : 'Test connection'}</Button>
      <Button startIcon={<RefreshRounded />} disabled={busy || query.isFetching} onClick={() => void query.refetch()}>Refresh state</Button>
      {verified && <Button component={RouterLink} to={customerHostedContextHref(brainId, 'channels', location.search, target)}>Open Engage setup</Button>}
      {verified && <Button component={RouterLink} to={customerHostedContextHref(brainId, 'knowledge/storage', location.search, target)}>Manage documents</Button>}
    </Stack>
    {verified && <Typography variant="body2" color="text.secondary">Connection verified for this target and release. Knowledge supports document discovery, approval and indexing; compatible mounted-folder bundles also support uploads. PRIVATE_API.md covers direct backend access. Keep target credentials server-side. Engage assignment is separate; general remote chat and host administration are not enabled by this connection.</Typography>}
  </Stack>
}
