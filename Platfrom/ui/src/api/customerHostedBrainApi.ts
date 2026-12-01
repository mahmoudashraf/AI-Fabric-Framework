import { getPlatformApiBaseUrl, getStoredPlatformApiKey, platformCredentials, platformRequest, PlatformApiError } from './platformApi'

export type CustomerHostedCheck = { code: string; message: string; status: 'PASSED' | 'BLOCKED' }
export type CustomerHostedPreview = {
  eligible: boolean
  versionId: string
  sourceArtifactId: string
  fundingMode: 'CUSTOMER_KEY'
  blockers: { code: string; message: string }[]
  requiredLocalSecrets: string[]
  excludedData: string[]
}
export type CustomerHostedTarget = {
  targetId: string
  releaseId: string
  deploymentId: string
  versionId: string
  sourceArtifactId: string
  environment: string
  name: string
  runtimeBaseUrl: string
  fundingMode: 'CUSTOMER_KEY'
  state: string
  verified: boolean
  checks: CustomerHostedCheck[]
  requiredLocalSecrets: string[]
  createdAt: string
  verifiedAt: string | null
}
export type RegisterCustomerHostedTarget = {
  name: string
  environment: string
  runtimeBaseUrl: string
  allowedOrigins: string[]
  versionId: string
  sourceArtifactId: string
  confirmCustomerManagedCredentials: true
  operationKey: string
}

export const customerHostedKeys = {
  authority: (scope: string) => ['customer-hosted-brain', scope] as const,
  root: (scope: string, brainId: string) => [...customerHostedKeys.authority(scope), brainId] as const,
  targets: (scope: string, brainId: string) => [...customerHostedKeys.root(scope, brainId), 'targets'] as const,
  target: (scope: string, brainId: string, targetId: string) => [...customerHostedKeys.root(scope, brainId), 'target', targetId] as const,
  versions: (scope: string, brainId: string) => [...customerHostedKeys.root(scope, brainId), 'versions'] as const,
  sources: (scope: string, brainId: string, versionId: string) => [...customerHostedKeys.root(scope, brainId), 'sources', versionId] as const,
}

const base = (brainId: string) => `/api/deployments/${encodeURIComponent(brainId)}/customer-hosted`
const targetPath = (brainId: string, targetId: string) => `${base(brainId)}/targets/${encodeURIComponent(targetId)}`

export const fetchCustomerHostedTargets = (brainId: string, signal?: AbortSignal) =>
  platformRequest<CustomerHostedTarget[]>(`${base(brainId)}/targets`, { signal })

export const fetchCustomerHostedTarget = (brainId: string, targetId: string, signal?: AbortSignal) =>
  platformRequest<CustomerHostedTarget>(targetPath(brainId, targetId), { signal })

export const previewCustomerHostedBrain = (brainId: string, body: { versionId: string; sourceArtifactId: string }, signal?: AbortSignal) =>
  platformRequest<CustomerHostedPreview>(`${base(brainId)}/preview`, { method: 'POST', body: JSON.stringify(body), signal })

export const registerCustomerHostedTarget = (brainId: string, body: RegisterCustomerHostedTarget, signal?: AbortSignal) =>
  platformRequest<CustomerHostedTarget>(`${base(brainId)}/targets`, { method: 'POST', body: JSON.stringify(body), signal })

export const verifyCustomerHostedTarget = (brainId: string, targetId: string, signal?: AbortSignal) =>
  platformRequest<CustomerHostedTarget>(`${targetPath(brainId, targetId)}/verify`, { method: 'POST', body: '{}', signal })

async function download(brainId: string, targetId: string, credentials: boolean, signal?: AbortSignal): Promise<Blob> {
  const path = `${targetPath(brainId, targetId)}/${credentials ? 'credentials' : 'bundle'}`
  signal?.throwIfAborted()
  const auth = await platformCredentials(path, getStoredPlatformApiKey())
  signal?.throwIfAborted()
  const controller = new AbortController()
  const abort = () => controller.abort()
  signal?.addEventListener('abort', abort, { once: true })
  const timeout = globalThis.setTimeout(abort, 90_000)
  try {
    const response = await fetch(`${getPlatformApiBaseUrl()}${path}`, {
      method: credentials ? 'POST' : 'GET',
      credentials: auth.credentials,
      redirect: 'error',
      cache: 'no-store',
      headers: { ...auth.headers, Accept: credentials ? 'text/plain' : 'application/zip',
        ...(credentials ? { 'Content-Type': 'application/json' } : {}) },
      ...(credentials ? { body: JSON.stringify({ confirm: true }) } : {}),
      signal: controller.signal,
    })
    // Never propagate a credential endpoint's response body into UI errors or logs.
    if (!response.ok) throw new PlatformApiError(response.status, 'The authorized download could not be completed.')
    const expected = credentials ? 'text/plain' : 'application/zip'
    if (response.headers.get('content-type')?.split(';')[0].trim() !== expected) {
      throw new Error('The server did not return the expected download file.')
    }
    const blob = await response.blob()
    controller.signal.throwIfAborted()
    return blob
  } finally {
    globalThis.clearTimeout(timeout)
    signal?.removeEventListener('abort', abort)
  }
}

export const downloadCustomerHostedBundle = (brainId: string, targetId: string, signal?: AbortSignal) => download(brainId, targetId, false, signal)
export const issueCustomerHostedCredentials = (brainId: string, targetId: string, signal?: AbortSignal) => download(brainId, targetId, true, signal)

export function saveCustomerHostedFile(blob: Blob, kind: 'bundle' | 'credentials') {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  try {
    anchor.href = url
    anchor.download = kind === 'bundle' ? 'smart-brain-compose.zip' : 'runtime-credentials.env'
    document.body.appendChild(anchor)
    anchor.click()
  } finally {
    anchor.remove()
    globalThis.setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
}

export function customerHostedError(error: unknown): string {
  if (error instanceof PlatformApiError) {
    if (error.status === 401) return 'Your session expired. Sign in again before continuing.'
    if (error.status === 403) return 'You are not authorized to manage this installation.'
    if (error.status === 404) return 'This installation or export service is unavailable. Refresh before continuing.'
    if (error.status === 409) return 'The installation requirements or state changed. Refresh and check requirements again.'
  }
  return 'The operation could not be confirmed. Refresh the installation state before retrying.'
}

export function customerHostedAccessDenied(error: unknown): boolean {
  return error instanceof PlatformApiError && (error.status === 401 || error.status === 403)
}
