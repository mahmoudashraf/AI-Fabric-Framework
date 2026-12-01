import { useEffect, useRef, useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, Box, Button, CircularProgress, Stack, Typography } from '@mui/material'
import CloudUploadOutlined from '@mui/icons-material/CloudUploadOutlined'
import FolderOpenOutlined from '@mui/icons-material/FolderOpenOutlined'
import { Link as RouterLink } from 'react-router-dom'
import { fetchCustomerHostedUploadStatus, uploadCustomerHostedDocument, type DeploymentTargetReference } from '../../api/platformApi'
import { usePlatformAuth } from '../../auth/PlatformAuthProvider'

export function CustomerHostedDocumentUpload({ target, datasetId, canManage, discoveryHref, onBusyChange }: {
  target: DeploymentTargetReference; datasetId: string; canManage: boolean; discoveryHref?: string; onBusyChange?: (busy: boolean) => void
}) {
  const { session } = usePlatformAuth()
  const client = useQueryClient()
  const [file, setFile] = useState<File | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [receipt, setReceipt] = useState<{ displayName: string; sizeBytes: number } | null>(null)
  const operation = useRef(crypto.randomUUID())
  const controller = useRef<AbortController | null>(null)
  const currentScope = JSON.stringify([session?.actorId, session?.customerId, session?.role, session?.authenticationMode, canManage, target, datasetId])
  const scope = useRef(currentScope); scope.current = currentScope
  const status = useQuery({ queryKey: ['customer-hosted-document-upload', currentScope], retry: false,
    queryFn: ({ signal }) => fetchCustomerHostedUploadStatus(target, signal), enabled: Boolean(session && target.releaseId) })
  useEffect(() => { setFile(null); setReceipt(null); setError(''); setBusy(false); return () => controller.current?.abort() }, [currentScope])
  useEffect(() => { onBusyChange?.(busy); return () => onBusyChange?.(false) }, [busy, onBusyChange])
  const upload = async () => {
    if (!file || !canManage || !status.data?.enabled || file.size < 1 || file.size > status.data.maxBytes || busy) return
    const captured = currentScope, abort = new AbortController(); controller.current = abort
    setBusy(true); setError(''); setReceipt(null)
    try {
      const bytes = new Uint8Array(await file.arrayBuffer())
      let binary = ''; for (let offset = 0; offset < bytes.length; offset += 8192) binary += String.fromCharCode(...bytes.subarray(offset, offset + 8192))
      if (abort.signal.aborted || captured !== scope.current) return
      const result = await uploadCustomerHostedDocument(target, { datasetId, filename: file.name, contentBase64: btoa(binary) }, operation.current, abort.signal)
      if (!abort.signal.aborted && captured === scope.current) {
        setReceipt(result); setFile(null)
        void client.invalidateQueries({ queryKey: ['document-discovery'] })
      }
    } catch (failure) {
      if (!abort.signal.aborted && captured === scope.current) setError(failure instanceof Error ? failure.message : 'Upload could not be confirmed. Retry with the same file.')
    } finally { if (captured === scope.current) setBusy(false) }
  }
  return <Stack component="section" aria-label="Customer-hosted document uploads" spacing={2} sx={{ maxWidth: 760 }}>
    <Typography component="h2" variant="h6">Documents on your infrastructure</Typography>
    <Typography variant="body2" color="text.secondary">Files are stored on this installation. Your imported host folder remains read-only.</Typography>
    {status.isPending && <CircularProgress size={22} aria-label="Checking upload availability" />}
    {status.isError && <Alert severity="warning">Uploads need a compatible runtime and a verified connection. Existing source discovery and indexing remain available. {status.error.message}</Alert>}
    {status.data && !status.data.enabled && <Alert severity="info">{status.data.message ?? 'Upload files to your configured storage, then discover them here.'}</Alert>}
    {status.data?.enabled && <>
      <Button component="label" variant="outlined" startIcon={<FolderOpenOutlined />} disabled={!canManage || busy} sx={{ alignSelf: 'flex-start' }}>
        Choose document<input hidden type="file" aria-label="Document to upload" accept={status.data.extensions.join(',')} onChange={event => {
          setFile(event.target.files?.[0] ?? null); operation.current = crypto.randomUUID(); setError(''); setReceipt(null); event.target.value = ''
        }} />
      </Button>
      <Typography variant="body2">{file ? file.name : 'No document selected'} / Up to {status.data.maxBytes < 1024 * 1024
        ? `${Math.floor(status.data.maxBytes / 1024)} KiB` : `${Math.round(status.data.maxBytes / 1024 / 1024 * 10) / 10} MiB`}</Typography>
      {file && (!file.size || file.size > status.data.maxBytes) && <Alert severity="error">Choose a nonempty document within the upload limit.</Alert>}
      <Box><Button variant="contained" startIcon={busy ? <CircularProgress size={16} /> : <CloudUploadOutlined />} disabled={!canManage || busy || !file || !file.size || file.size > status.data.maxBytes} onClick={() => void upload()}>
        {busy ? 'Uploading...' : 'Upload document'}
      </Button></Box>
    </>}
    {error && <Alert severity="error">{error}</Alert>}
    {receipt && <Alert severity="success">{receipt.displayName} is stored on your host. It is not indexed yet.</Alert>}
    {discoveryHref && <Button component={RouterLink} to={discoveryHref} sx={{ alignSelf: 'flex-start' }}>Review and index documents</Button>}
  </Stack>
}
