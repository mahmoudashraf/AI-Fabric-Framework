import { deploymentEnumLabel, deploymentTerm } from '../deploymentTerminology'
import { ConfigurationDetails, ConfigurationSurface } from '../components/ConfigurationSurface'
import CheckCircleRoundedIcon from '@mui/icons-material/CheckCircleRounded'
import PublishRoundedIcon from '@mui/icons-material/PublishRounded'
import RocketLaunchRoundedIcon from '@mui/icons-material/RocketLaunchRounded'
import WarningAmberRoundedIcon from '@mui/icons-material/WarningAmberRounded'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Divider,
  Grid,
  Link,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useLocation } from 'react-router-dom'
import {
  applyDeploymentVersion,
  fetchDeploymentTargetOptions,
  fetchDeploymentConfigDiffCenter,
  fetchDeploymentDraft,
  fetchDeploymentWorkspace,
  fetchDeploymentIntegrationSummary,
  fetchPlatformUserPreferences,
  fetchDeploymentReleases,
  fetchCompatibleDeploymentSourceArtifacts,
  fetchDeploymentTargetProfiles,
  fetchDeploymentVersions,
  fetchDeploymentProvisioningPlan,
  createDeploymentBundleExport,
  createDeploymentBundleImport,
  previewDeploymentBundleExport,
  previewDeploymentBundleImport,
  publishDeploymentDraft,
  reconcileDeploymentRelease,
  updatePlatformUserPreferences,
  updateDeploymentSource,
  type DeploymentBundleExportMode,
  type DeploymentBundleExportPreviewSummary,
  type DeploymentBundleImportExecutionSummary,
  type DeploymentBundleImportMode,
  type DeploymentBundleImportPreviewSummary,
  type DeploymentConfigDiffCenterSummary,
  type DeploymentDraftResponse,
  type DeploymentReleaseSummary,
  type DeploymentRevisionsViewPreferences,
  type DeploymentTargetProfileSummary,
  type DeploymentPlanEnvVarSummary,
  type DeploymentProvisioningPlanSummary,
  type DeploymentProviderType,
  type DeploymentServicePlanSummary,
} from '../api/platformApi'
import { usePlatformAuth } from '../auth/PlatformAuthProvider'
import {
  integrationModeColor,
  integrationModeLabel,
} from '../workspace/deploymentIntegrationSummary'
import { useDeploymentWorkspace } from '../workspace/DeploymentWorkspaceContext'
import { DeploymentTemplateResetButton } from '../components/DeploymentTemplateResetButton'
import { CustomerVerifiedReleaseAssignments } from '../components/customer/CustomerVerifiedReleaseAssignments'
import { brainTargetVisible } from '../brain/brainNavigation'

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function countActions(config: unknown): number {
  if (!isRecord(config)) {
    return 0
  }

  const actions = config.actions
  return Array.isArray(actions) ? actions.length : 0
}

function countEntitySpaces(config: unknown): number {
  if (!isRecord(config)) {
    return 0
  }

  const entities = config['ai-entities']
  return isRecord(entities) ? Object.keys(entities).length : 0
}

function countRoutingActions(config: unknown): number {
  if (!isRecord(config)) {
    return 0
  }

  const actions = config.actions
  return isRecord(actions) ? Object.keys(actions).length : 0
}

function readString(config: unknown, key: string): string {
  if (!isRecord(config)) {
    return 'Not configured'
  }

  const value = config[key]
  return typeof value === 'string' && value.length > 0 ? value : 'Not configured'
}

function readBoolean(config: unknown, key: string): string {
  if (!isRecord(config)) {
    return 'Unknown'
  }

  const value = config[key]
  return typeof value === 'boolean' ? String(value) : 'Unknown'
}

function formatTimestamp(value: string): string {
  return new Date(value).toLocaleString()
}

function formatOptionalTimestamp(value: string | null | undefined): string {
  return value ? formatTimestamp(value) : '—'
}

function normalizedText(value: string | null | undefined): string {
  return (value ?? '').trim().toLowerCase()
}

function swaggerUiUrl(baseUrl: string | null | undefined): string | null {
  if (!baseUrl || baseUrl.trim().length === 0) {
    return null
  }
  return `${baseUrl.replace(/\/$/, '')}/swagger-ui/index.html`
}

function joinUrl(baseUrl: string | null | undefined, path: string): string | null {
  if (!baseUrl || baseUrl.trim().length === 0) {
    return null
  }
  return `${baseUrl.replace(/\/$/, '')}${path.startsWith('/') ? path : `/${path}`}`
}

function readProviderConsoleUrl(provisioningDetails: unknown, providerType?: DeploymentProviderType | null): string | null {
  if (providerType === 'CUSTOMER_HOSTED_COMPOSE') return null
  if (!isRecord(provisioningDetails)) {
    return null
  }

  if (typeof provisioningDetails.consoleUrl === 'string' && provisioningDetails.consoleUrl.length > 0) {
    return provisioningDetails.consoleUrl
  }
  if (typeof provisioningDetails.fqdn === 'string' && provisioningDetails.fqdn.length > 0) {
    return provisioningDetails.fqdn.startsWith('http')
      ? provisioningDetails.fqdn
      : `https://${provisioningDetails.fqdn}`
  }
  if (typeof provisioningDetails.runtimeFqdn === 'string' && provisioningDetails.runtimeFqdn.length > 0) {
    return provisioningDetails.runtimeFqdn.startsWith('http')
      ? provisioningDetails.runtimeFqdn
      : `https://${provisioningDetails.runtimeFqdn}`
  }
  if (providerType && !['RAILWAY_API', 'RAILWAY_STUB'].includes(providerType)) return null
  if (typeof provisioningDetails.projectId === 'string' && provisioningDetails.projectId.length > 0) {
    return `https://railway.com/project/${provisioningDetails.projectId}`
  }

  const railway = isRecord(provisioningDetails.railway) ? provisioningDetails.railway : null
  if (railway && typeof railway.projectId === 'string' && railway.projectId.length > 0) {
    return `https://railway.com/project/${railway.projectId}`
  }

  return null
}

function readProviderProjectName(provisioningDetails: unknown, providerType?: DeploymentProviderType | null): string | null {
  if (providerType === 'CUSTOMER_HOSTED_COMPOSE') return null
  if (!isRecord(provisioningDetails)) {
    return null
  }

  if (typeof provisioningDetails.projectName === 'string' && provisioningDetails.projectName.length > 0) {
    return provisioningDetails.projectName
  }
  if (typeof provisioningDetails.applicationName === 'string' && provisioningDetails.applicationName.length > 0) {
    return provisioningDetails.applicationName
  }

  const railway = isRecord(provisioningDetails.railway) ? provisioningDetails.railway : null
  if (railway && typeof railway.projectName === 'string' && railway.projectName.length > 0) {
    return railway.projectName
  }

  return null
}

function releaseStatusColor(status: string): 'success' | 'warning' | 'error' | 'info' | 'default' {
  if (status === 'APPLIED_VERIFIED') {
    return 'success'
  }
  if (status === 'APPLY_REQUESTED' || status === 'PRE_APPLY_VERIFYING' || status === 'PROVISIONING' || status === 'VERIFYING') {
    return 'info'
  }
  if (status === 'APPLIED_VERIFICATION_FAILED') {
    return 'warning'
  }
  if (status === 'PRE_APPLY_BLOCKED' || status === 'FAILED') {
    return 'error'
  }
  return 'default'
}

function verificationStatusColor(status: string): 'success' | 'warning' | 'info' | 'default' {
  if (status === 'PASSED') {
    return 'success'
  }
  if (status === 'RUNNING') {
    return 'info'
  }
  if (status === 'FAILED') {
    return 'warning'
  }
  return 'default'
}

function provisioningStatusColor(status: string): 'success' | 'warning' | 'info' | 'default' {
  if (status === 'SUCCEEDED' || status === 'PLANNED') {
    return 'success'
  }
  if (status === 'AWAITING_CONFIRMATION') {
    return 'warning'
  }
  if (status === 'QUEUED' || status === 'RUNNING') {
    return 'info'
  }
  if (status === 'FAILED') {
    return 'warning'
  }
  return 'default'
}

function isActivationUnconfirmed(release: DeploymentReleaseSummary | null | undefined): boolean {
  return release?.status === 'PROVISIONING' && release.provisioningStatus === 'AWAITING_CONFIRMATION'
}

function isReleaseInProgress(release: DeploymentReleaseSummary): boolean {
  return ['APPLY_REQUESTED', 'PRE_APPLY_VERIFYING', 'PROVISIONING', 'VERIFYING'].includes(release.status)
    || ['QUEUED', 'RUNNING', 'AWAITING_CONFIRMATION'].includes(release.provisioningStatus)
    || release.verificationStatus === 'RUNNING'
}

function revisionsViewEquals(
  saved: DeploymentRevisionsViewPreferences | null | undefined,
  current: DeploymentRevisionsViewPreferences,
): boolean {
  if (!saved) {
    return false
  }
  return saved.searchTerm === current.searchTerm
    && saved.versionStatusFilter === current.versionStatusFilter
    && saved.releaseStatusFilter === current.releaseStatusFilter
    && saved.reindexFilter === current.reindexFilter
}

function summarizeDraft(draft: DeploymentDraftResponse | undefined) {
  if (!draft) {
    return {
      actions: 0,
      entitySpaces: 0,
      routingActions: 0,
      llmProvider: 'Not configured',
      vectorStrategy: 'Not configured',
      authzMode: 'Not configured',
      adminApiKeyEnabled: 'Unknown',
    }
  }

  return {
    actions: countActions(draft.actionsConfig),
    entitySpaces: countEntitySpaces(draft.entityConfig),
    routingActions: countRoutingActions(draft.routingConfig),
    llmProvider: readString(draft.providerConfig, 'llmProvider'),
    vectorStrategy: readString(draft.providerConfig, 'vectorStrategy'),
    authzMode: readString(draft.securityConfig, 'authzMode'),
    adminApiKeyEnabled: readBoolean(draft.securityConfig, 'adminApiKeyEnabled'),
  }
}

type PlanEnvImpactEntry = {
  key: string
  change: 'ADDED' | 'CHANGED' | 'REMOVED' | 'UNCHANGED'
  currentValue: string | null
  nextValue: string | null
  usesSecretReference: boolean
}

type PlanEnvImpactSummary = {
  added: number
  changed: number
  removed: number
  unchanged: number
  changedEntries: PlanEnvImpactEntry[]
}

type ServiceImpactSummary = {
  changed: boolean
  rootDirChanged: boolean
  dockerfileChanged: boolean
  baseUrlChanged: boolean
  env: PlanEnvImpactSummary
}

function isSecretReference(value: string | null | undefined): boolean {
  return typeof value === 'string' && value.startsWith('${secret:') && value.endsWith('}')
}

function envMap(entries: DeploymentPlanEnvVarSummary[] | undefined): Map<string, string> {
  return new Map((entries ?? []).map((entry) => [entry.key, entry.value]))
}

function diffEnvImpact(currentEnv: DeploymentPlanEnvVarSummary[] | undefined, nextEnv: DeploymentPlanEnvVarSummary[]): PlanEnvImpactSummary {
  const current = envMap(currentEnv)
  const next = envMap(nextEnv)
  const keys = Array.from(new Set([...current.keys(), ...next.keys()])).sort((left, right) => left.localeCompare(right))
  const changedEntries: PlanEnvImpactEntry[] = []
  let added = 0
  let changed = 0
  let removed = 0
  let unchanged = 0

  keys.forEach((key) => {
    const currentValue = current.get(key) ?? null
    const nextValue = next.get(key) ?? null
    let change: PlanEnvImpactEntry['change']
    if (currentValue == null && nextValue != null) {
      change = 'ADDED'
      added += 1
    } else if (currentValue != null && nextValue == null) {
      change = 'REMOVED'
      removed += 1
    } else if (currentValue !== nextValue) {
      change = 'CHANGED'
      changed += 1
    } else {
      change = 'UNCHANGED'
      unchanged += 1
    }

    if (change !== 'UNCHANGED') {
      changedEntries.push({
        key,
        change,
        currentValue,
        nextValue,
        usesSecretReference: isSecretReference(currentValue) || isSecretReference(nextValue),
      })
    }
  })

  return {
    added,
    changed,
    removed,
    unchanged,
    changedEntries,
  }
}

function buildServiceImpact(
  currentService: DeploymentServicePlanSummary | null | undefined,
  nextService: DeploymentServicePlanSummary,
): ServiceImpactSummary {
  const env = diffEnvImpact(currentService?.env, nextService.env)
  const rootDirChanged = (currentService?.rootDir ?? null) !== (nextService.rootDir ?? null)
  const dockerfileChanged = (currentService?.dockerfilePath ?? null) !== (nextService.dockerfilePath ?? null)
  const baseUrlChanged = (currentService?.baseUrl ?? null) !== nextService.baseUrl
  return {
    changed: !currentService
      || rootDirChanged
      || dockerfileChanged
      || baseUrlChanged
      || env.changedEntries.length > 0,
    rootDirChanged,
    dockerfileChanged,
    baseUrlChanged,
    env,
  }
}

function artifactChanges(
  currentPlan: DeploymentProvisioningPlanSummary | null | undefined,
  nextPlan: DeploymentProvisioningPlanSummary,
): string[] {
  const fields: Array<keyof DeploymentProvisioningPlanSummary['artifactUrls']> = ['actions', 'entities', 'routing', 'manifest']
  return fields.filter((field) => currentPlan?.artifactUrls?.[field] !== nextPlan.artifactUrls[field])
}

function impactSummaryMessage(
  currentPlan: DeploymentProvisioningPlanSummary | null | undefined,
  nextPlan: DeploymentProvisioningPlanSummary,
  runtimeImpact: ServiceImpactSummary,
  connectorImpact: ServiceImpactSummary,
  changedArtifacts: string[],
): string {
  if (!currentPlan) {
    return `First apply for ${nextPlan.versionLabel}: runtime, the internal REST connector service, immutable artifacts, and ${deploymentTerm.lowercase} access surfaces will be created.`
  }
  if (
    !runtimeImpact.changed
    && !connectorImpact.changed
    && changedArtifacts.length === 0
  ) {
    return `Selected version ${nextPlan.versionLabel} already matches the current live release plan.`
  }
  return `Applying ${nextPlan.versionLabel} will update ${changedArtifacts.length} artifact link(s), ${runtimeImpact.env.changedEntries.length} runtime env reference(s), and ${connectorImpact.env.changedEntries.length} internal REST connector env reference(s).`
}

function envChangeColor(change: PlanEnvImpactEntry['change']): 'success' | 'warning' | 'error' | 'default' {
  if (change === 'ADDED') {
    return 'success'
  }
  if (change === 'CHANGED') {
    return 'warning'
  }
  if (change === 'REMOVED') {
    return 'error'
  }
  return 'default'
}

function diffStateColor(state: string): 'success' | 'warning' | 'info' | 'default' {
  if (state === 'ALIGNED') {
    return 'success'
  }
  if (state === 'LIVE_OUTDATED' || state === 'PUBLISHED_NOT_APPLIED') {
    return 'info'
  }
  if (state === 'DRAFT_ONLY') {
    return 'default'
  }
  return 'warning'
}

function referenceChipColor(reference: DeploymentConfigDiffCenterSummary['draft']): 'primary' | 'success' | 'default' {
  if (!reference.available) {
    return 'default'
  }
  return reference.stage === 'DRAFT' ? 'primary' : 'success'
}

function downloadJsonFile(filename: string, value: unknown) {
  const blob = new Blob([JSON.stringify(value, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}

function targetProfileLabel(profile: DeploymentTargetProfileSummary): string {
  const intent = profile.id === 'dtp-coolify-production'
    ? 'Production'
    : profile.id === 'dtp-coolify-prod-staging'
      ? 'Customer staging'
      : profile.id === 'dtp-coolify-staging' || profile.id === 'dtp-coolify-dev-demo'
        ? 'Dev/demo'
        : profile.environmentName
  return `${intent} · ${profile.name} · ${deploymentEnumLabel(profile.providerType)} · ${profile.environmentName}`
}

export function RevisionsPage({ scope }: { scope?: { brainId: string; targetProfileId: string } } = {}) {
  const auth = usePlatformAuth()
  const location = useLocation()
  const isCustomerWorkspace = auth.session?.role === 'CUSTOMER_ADMIN'
  const requestedApplyTarget = scope?.targetProfileId ?? new URLSearchParams(location.search).get('targetProfileId') ?? ''
  const legacyWorkspace = useDeploymentWorkspace()
  const selectedDeploymentId = scope?.brainId ?? legacyWorkspace.selectedDeploymentId
  const scopedWorkspaceQuery = useQuery({
    queryKey: ['deployment-workspace', selectedDeploymentId],
    queryFn: () => fetchDeploymentWorkspace(selectedDeploymentId),
    enabled: Boolean(scope && selectedDeploymentId),
  })
  const workspace = scope ? scopedWorkspaceQuery.data ?? null : legacyWorkspace.workspace
  const selectedDeploymentSummary = scope ? null : legacyWorkspace.selectedDeploymentSummary
  const queryClient = useQueryClient()
  const [selectedVersionId, setSelectedVersionId] = useState('')
  const [templateResetPending, setTemplateResetPending] = useState(false)
  const [sourceRepositoryInput, setSourceRepositoryInput] = useState('')
  const [sourceBranchInput, setSourceBranchInput] = useState('')
  const [searchTerm, setSearchTerm] = useState('')
  const [versionStatusFilter, setVersionStatusFilter] = useState('ALL')
  const [releaseStatusFilter, setReleaseStatusFilter] = useState('ALL')
  const [reindexFilter, setReindexFilter] = useState('ALL')
  const [applyTargetProfileId, setApplyTargetProfileId] = useState(requestedApplyTarget)
  const [applySourceArtifactId, setApplySourceArtifactId] = useState('')
  const [bundleExportMode, setBundleExportMode] = useState<DeploymentBundleExportMode>('CONFIG_ONLY')
  const [bundleExportReason, setBundleExportReason] = useState('')
  const [bundleExportPublicKey, setBundleExportPublicKey] = useState('')
  const [bundleImportJson, setBundleImportJson] = useState('')
  const [bundleImportMode, setBundleImportMode] = useState<DeploymentBundleImportMode>('CONFIG_ONLY_CLONE')
  const [bundleImportName, setBundleImportName] = useState('')
  const [bundleImportEnvironment, setBundleImportEnvironment] = useState('')
  const [bundleImportPrivateKey, setBundleImportPrivateKey] = useState('')
  const [bundleExportPreview, setBundleExportPreview] = useState<DeploymentBundleExportPreviewSummary | null>(null)
  const [bundleImportPreview, setBundleImportPreview] = useState<DeploymentBundleImportPreviewSummary | null>(null)
  const [bundleImportResult, setBundleImportResult] = useState<DeploymentBundleImportExecutionSummary | null>(null)
  const viewInitializedRef = useRef(false)
  const viewHydrationRef = useRef(false)

  useEffect(() => {
    setApplyTargetProfileId(requestedApplyTarget)
    setApplySourceArtifactId('')
  }, [selectedDeploymentId, requestedApplyTarget])

  const selectedDeployment = useMemo(
    () => workspace?.deployment ?? selectedDeploymentSummary ?? null,
    [selectedDeploymentSummary, workspace],
  )

  useEffect(() => {
    setSourceRepositoryInput(selectedDeployment?.source.repositoryOverride ?? '')
    setSourceBranchInput(selectedDeployment?.source.branchOverride ?? '')
  }, [selectedDeployment?.id, selectedDeployment?.source.branchOverride, selectedDeployment?.source.repositoryOverride])

  const draftQuery = useQuery({
    queryKey: ['deployment-draft', selectedDeploymentId],
    queryFn: () => fetchDeploymentDraft(selectedDeploymentId),
    enabled: selectedDeploymentId.length > 0,
  })
  const diffCenterQuery = useQuery({
    queryKey: ['deployment-config-diff-center', selectedDeploymentId],
    queryFn: () => fetchDeploymentConfigDiffCenter(selectedDeploymentId),
    enabled: selectedDeploymentId.length > 0,
  })

  const versionsQuery = useQuery({
    queryKey: ['deployment-versions', selectedDeploymentId],
    queryFn: () => fetchDeploymentVersions(selectedDeploymentId),
    enabled: selectedDeploymentId.length > 0,
  })
  const targetProfilesQuery = useQuery({
    queryKey: ['deployment-target-profiles', isCustomerWorkspace ? selectedDeploymentId : 'staff'],
    queryFn: () => isCustomerWorkspace ? fetchDeploymentTargetOptions(selectedDeploymentId) : fetchDeploymentTargetProfiles(),
    enabled: selectedDeploymentId.length > 0,
  })
  const preferencesQuery = useQuery({
    queryKey: ['platform-preferences'],
    queryFn: fetchPlatformUserPreferences,
    enabled: !scope,
  })
  const updatePreferencesMutation = useMutation({
    mutationFn: updatePlatformUserPreferences,
    onSuccess: (data) => {
      queryClient.setQueryData(['platform-preferences'], data)
    },
  })

  const versions = versionsQuery.data ?? []
  const selectedVersionForApply = versions.find((version) => version.id === selectedVersionId) ?? null
  const sourceArtifactsQuery = useQuery({
    queryKey: ['compatible-deployment-source-artifacts', selectedDeploymentId, selectedVersionId],
    queryFn: () => fetchCompatibleDeploymentSourceArtifacts(selectedDeploymentId, selectedVersionId),
    enabled: selectedDeploymentId.length > 0 && selectedVersionId.length > 0,
  })
  const activeTargetProfiles = useMemo(
    () => (targetProfilesQuery.data ?? []).filter((profile) => profile.active
      && brainTargetVisible(profile, selectedDeploymentId, selectedDeployment?.id === selectedDeploymentId ? selectedDeployment.binding : null)),
    [targetProfilesQuery.data, selectedDeploymentId, selectedDeployment],
  )
  const selectedApplyTargetProfile = useMemo(
    () => activeTargetProfiles.find((profile) => profile.id === applyTargetProfileId) ?? null,
    [activeTargetProfiles, applyTargetProfileId],
  )
  const defaultRuntimeTargetProfile = useMemo(
    () => activeTargetProfiles.find((profile) => profile.defaultForRuntime) ?? null,
    [activeTargetProfiles],
  )
  const customerHostedApplyTarget = (selectedApplyTargetProfile ?? (!applyTargetProfileId ? defaultRuntimeTargetProfile : null))?.providerType === 'CUSTOMER_HOSTED_COMPOSE'
  const sourceArtifacts = sourceArtifactsQuery.data ?? []
  const behaviorRequiresSourceArtifact = isCustomerWorkspace || (selectedVersionForApply?.sourceCapabilityManifestRequired
    ?? selectedDeployment?.behaviorType !== 'CONVERSATIONAL')
  const compatibleSourceArtifacts = sourceArtifacts
  const selectedSourceArtifact = useMemo(
    () => sourceArtifacts.find((artifact) => artifact.id === applySourceArtifactId) ?? null,
    [applySourceArtifactId, sourceArtifacts],
  )

  useEffect(() => {
    if (!applySourceArtifactId) {
      return
    }
    if (!compatibleSourceArtifacts.some((artifact) => artifact.id === applySourceArtifactId)) {
      setApplySourceArtifactId('')
    }
  }, [applySourceArtifactId, compatibleSourceArtifacts])

  useEffect(() => {
    if (viewInitializedRef.current || !preferencesQuery.isSuccess) {
      return
    }
    const savedView = preferencesQuery.data?.deploymentRevisionsView
    if (savedView) {
      setSearchTerm(savedView.searchTerm ?? '')
      setVersionStatusFilter(savedView.versionStatusFilter ?? 'ALL')
      setReleaseStatusFilter(savedView.releaseStatusFilter ?? 'ALL')
      setReindexFilter(savedView.reindexFilter ?? 'ALL')
    }
    viewHydrationRef.current = true
    viewInitializedRef.current = true
  }, [preferencesQuery.data, preferencesQuery.isSuccess])

  const releasesQuery = useQuery({
    queryKey: ['deployment-releases', selectedDeploymentId],
    queryFn: () => fetchDeploymentReleases(selectedDeploymentId),
    enabled: selectedDeploymentId.length > 0,
    refetchInterval: (query) => {
      const releases = (query.state.data as DeploymentReleaseSummary[] | undefined) ?? []
      return releases.some(isReleaseInProgress) ? 3000 : false
    },
  })

  const releaseHistory = (releasesQuery.data ?? []).filter((release) => !scope || release.targetProfileId === scope.targetProfileId)
  const latestReleaseByVersion = useMemo(() => {
    const byVersion = new Map<string, DeploymentReleaseSummary>()
    releaseHistory.forEach((release) => {
      if (!byVersion.has(release.deploymentVersionId)) {
        byVersion.set(release.deploymentVersionId, release)
      }
    })
    return byVersion
  }, [releaseHistory])

  const revisionsView = useMemo<DeploymentRevisionsViewPreferences>(() => ({
    searchTerm,
    versionStatusFilter,
    releaseStatusFilter,
    reindexFilter,
  }), [reindexFilter, releaseStatusFilter, searchTerm, versionStatusFilter])
  const viewMatchesSaved = useMemo(
    () => revisionsViewEquals(preferencesQuery.data?.deploymentRevisionsView, revisionsView),
    [preferencesQuery.data?.deploymentRevisionsView, revisionsView],
  )

  useEffect(() => {
    if (scope || !preferencesQuery.isSuccess || !viewInitializedRef.current) {
      return
    }
    if (viewHydrationRef.current) {
      viewHydrationRef.current = false
      return
    }
    if (viewMatchesSaved) {
      return
    }
    const handle = window.setTimeout(() => {
      updatePreferencesMutation.mutate({ deploymentRevisionsView: revisionsView })
    }, 600)
    return () => window.clearTimeout(handle)
  }, [
    preferencesQuery.isSuccess,
    revisionsView,
    updatePreferencesMutation,
    viewMatchesSaved,
    scope,
  ])

  const filteredVersions = useMemo(() => {
    const searchValue = normalizedText(searchTerm)
    return versions.filter((version) => {
      const latestReleaseForVersion = latestReleaseByVersion.get(version.id)
      const releaseStatus = latestReleaseForVersion?.status ?? 'UNAPPLIED'
      const matchesSearch = searchValue.length === 0
        || normalizedText(version.versionLabel).includes(searchValue)
        || normalizedText(version.id).includes(searchValue)
        || normalizedText(version.configHash).includes(searchValue)
      const matchesVersionStatus = versionStatusFilter === 'ALL' || version.status === versionStatusFilter
      const matchesReleaseStatus = releaseStatusFilter === 'ALL' || releaseStatus === releaseStatusFilter
      const matchesReindex = reindexFilter === 'ALL'
        || (reindexFilter === 'REINDEX_REQUIRED' && version.reindexRequired)
        || (reindexFilter === 'READY' && !version.reindexRequired)
      return matchesSearch && matchesVersionStatus && matchesReleaseStatus && matchesReindex
    })
  }, [latestReleaseByVersion, reindexFilter, releaseStatusFilter, searchTerm, versionStatusFilter, versions])

  const filteredReleaseHistory = useMemo(() => {
    const searchValue = normalizedText(searchTerm)
    return releaseHistory.filter((release) => {
      const matchesSearch = searchValue.length === 0
        || normalizedText(release.id).includes(searchValue)
        || normalizedText(release.deploymentVersionId).includes(searchValue)
        || normalizedText(release.currentStepDescription).includes(searchValue)
        || normalizedText(release.errorMessage).includes(searchValue)
      const matchesReleaseStatus = releaseStatusFilter === 'ALL' || release.status === releaseStatusFilter
      return matchesSearch && matchesReleaseStatus
    })
  }, [releaseHistory, releaseStatusFilter, searchTerm])

  useEffect(() => {
    if (filteredVersions.length === 0) {
      if (selectedVersionId !== '') {
        setSelectedVersionId('')
      }
      return
    }

    if (!filteredVersions.some((version) => version.id === selectedVersionId)) {
      setSelectedVersionId(filteredVersions[0].id)
    }
  }, [filteredVersions, selectedVersionId])

  const provisioningPlanQuery = useQuery({
    queryKey: ['deployment-provisioning-plan', selectedDeploymentId, selectedVersionId],
    queryFn: () => fetchDeploymentProvisioningPlan(selectedDeploymentId, selectedVersionId),
    enabled: !isCustomerWorkspace && !customerHostedApplyTarget && selectedDeploymentId.length > 0 && selectedVersionId.length > 0,
  })
  const integrationSummaryQuery = useQuery({
    queryKey: ['deployment-integration-summary', selectedDeploymentId],
    queryFn: () => fetchDeploymentIntegrationSummary(selectedDeploymentId),
    enabled: !customerHostedApplyTarget && selectedDeploymentId.length > 0,
    staleTime: 30_000,
  })
  const liveVersionId = scope
    ? releaseHistory.find((release) => release.provisioningStatus === 'ACTIVE' && ['VERIFYING', 'APPLIED_VERIFIED', 'APPLIED_VERIFICATION_FAILED'].includes(release.status))?.deploymentVersionId ?? ''
    : workspace?.lifecycle.liveVersionId ?? ''
  const liveProvisioningPlanQuery = useQuery({
    queryKey: ['deployment-provisioning-plan', selectedDeploymentId, liveVersionId],
    queryFn: () => fetchDeploymentProvisioningPlan(selectedDeploymentId, liveVersionId),
    enabled: !isCustomerWorkspace && !customerHostedApplyTarget && selectedDeploymentId.length > 0 && liveVersionId.length > 0 && liveVersionId !== selectedVersionId,
  })
  const latestRelease = releaseHistory[0] ?? null
  const inProgressRelease = (releasesQuery.data ?? []).find(isReleaseInProgress) ?? null
  const integrationSummary = integrationSummaryQuery.data
  const latestProviderConsoleUrl = latestRelease ? readProviderConsoleUrl(latestRelease.provisioningDetails, latestRelease.providerType) : null
  const latestProviderProjectName = latestRelease ? readProviderProjectName(latestRelease.provisioningDetails, latestRelease.providerType) : null
  const runtimeSwaggerUrl = swaggerUiUrl(selectedDeployment?.runtimeBaseUrl)
  const connectorAdminUrl = integrationSummary?.preferredConnectorOverviewUrl
    ?? (selectedDeployment?.runtimeBaseUrl
      ? joinUrl(selectedDeployment?.runtimeBaseUrl, '/api/admin/connector/overview')
      : null)
  const activationUnconfirmed = isActivationUnconfirmed(latestRelease)

  useEffect(() => {
    if (!inProgressRelease) {
      return undefined
    }

    const intervalId = window.setInterval(() => {
      void queryClient.invalidateQueries({ queryKey: ['deployments'] })
    }, 3000)

    return () => window.clearInterval(intervalId)
  }, [inProgressRelease, queryClient])

  const publishMutation = useMutation({
    mutationFn: (draftId: string) => publishDeploymentDraft(draftId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['deployments'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-draft', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-validation'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-versions', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-workspace', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-provisioning-plan', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-config-diff-center', selectedDeploymentId] }),
      ])
    },
  })

  const applyMutation = useMutation({
    mutationFn: ({
      deploymentId,
      versionId,
      targetProfileId,
      sourceArtifactId,
      operationKey,
    }: {
      deploymentId: string
      versionId: string
      targetProfileId?: string
      sourceArtifactId?: string
      operationKey: string
    }) => {
      if (targetProfileId && !activeTargetProfiles.some(profile => profile.id === targetProfileId)) throw new Error('Select an authorized active destination before applying.')
      if (customerHostedApplyTarget) throw new Error('Customer-hosted installations use the pinned bundle, not managed apply.')
      return applyDeploymentVersion(deploymentId, versionId, targetProfileId, sourceArtifactId, operationKey)
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['deployments'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-releases', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-verification-runs', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-workspace', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-config-diff-center', selectedDeploymentId] }),
      ])
    },
  })

  const reconcileReleaseMutation = useMutation({
    mutationFn: (deploymentId: string) => reconcileDeploymentRelease(deploymentId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['deployments'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-overviews'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-releases', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-verification-runs', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-workspace', selectedDeploymentId] }),
      ])
    },
  })

  const updateSourceMutation = useMutation({
    mutationFn: ({
      deploymentId,
      repository,
      branch,
    }: {
      deploymentId: string
      repository?: string
      branch?: string
    }) => updateDeploymentSource(deploymentId, { repository, branch }),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['deployments'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-overviews'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-workspace', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-provisioning-plan', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-config-diff-center', selectedDeploymentId] }),
      ])
    },
  })

  const exportPreviewMutation = useMutation({
    mutationFn: () => previewDeploymentBundleExport(selectedDeploymentId, {
      exportMode: bundleExportMode,
      includeReleaseEvidence: true,
    }),
    onSuccess: setBundleExportPreview,
  })

  const exportMutation = useMutation({
    mutationFn: () => createDeploymentBundleExport(selectedDeploymentId, {
      exportMode: bundleExportMode,
      reason: bundleExportReason,
      recipient: bundleExportMode === 'SEALED_BACKUP'
        ? {
          type: 'OPERATOR_PUBLIC_KEY',
          publicKeyPem: bundleExportPublicKey,
        }
        : undefined,
      includeReleaseEvidence: true,
      includeProviderMappings: true,
    }),
    onSuccess: (summary) => {
      setBundleExportPreview({
        deploymentId: selectedDeploymentId,
        exportMode: summary.exportMode,
        includedSections: [],
        secretSummary: summary.secretSummary,
        externalIntegrationImpact: {
          requiresCustomerEnvChange: false,
          changedValues: [],
          reason: `Export does not mutate ${deploymentTerm.lowercase} state.`,
        },
        warnings: [],
      })
      downloadJsonFile(
        `${selectedDeploymentId}-${summary.exportMode.toLowerCase()}-${summary.bundleId}.json`,
        summary.bundle,
      )
    },
  })

  const parsedImportBundle = () => {
    if (bundleImportJson.trim().length === 0) {
      throw new Error(`Paste or upload a ${deploymentTerm.lowercase} bundle JSON file first.`)
    }
    return JSON.parse(bundleImportJson)
  }

  const importPreviewMutation = useMutation({
    mutationFn: () => previewDeploymentBundleImport({
      bundle: parsedImportBundle(),
      importMode: bundleImportMode,
      targetDeploymentId: bundleImportMode === 'RESTORE_IN_PLACE' ? selectedDeploymentId : undefined,
      newDeploymentName: bundleImportName,
      targetEnvironment: bundleImportEnvironment,
      privateKeyPem: bundleImportPrivateKey,
      reason: 'operator preview',
    }),
    onSuccess: setBundleImportPreview,
  })

  const importMutation = useMutation({
    mutationFn: () => createDeploymentBundleImport({
      bundle: parsedImportBundle(),
      importMode: bundleImportMode,
      targetDeploymentId: bundleImportMode === 'RESTORE_IN_PLACE' ? selectedDeploymentId : undefined,
      newDeploymentName: bundleImportName,
      targetEnvironment: bundleImportEnvironment,
      privateKeyPem: bundleImportPrivateKey,
      reason: 'operator import from deployment bundle',
    }),
    onSuccess: async (summary) => {
      setBundleImportResult(summary)
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['deployments'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-overviews'] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-draft', selectedDeploymentId] }),
        queryClient.invalidateQueries({ queryKey: ['deployment-workspace', selectedDeploymentId] }),
      ])
    },
  })

  const draftSummary = summarizeDraft(draftQuery.data)
  const canEdit = workspace?.access.canEdit ?? false
  const canOperate = workspace?.access.canOperate ?? false
  const canAdmin = workspace?.access.canAdmin ?? false
  const customerApplySelectionReady = Boolean(selectedApplyTargetProfile && selectedSourceArtifact
    && targetProfilesQuery.isSuccess && !targetProfilesQuery.isFetching
    && sourceArtifactsQuery.isSuccess && !sourceArtifactsQuery.isFetching)

  const selectedVersion = useMemo(
    () => filteredVersions.find((version) => version.id === selectedVersionId) ?? null,
    [filteredVersions, selectedVersionId],
  )

  const plan = provisioningPlanQuery.data
  const livePlan = selectedVersionId === liveVersionId ? plan : (liveProvisioningPlanQuery.data ?? null)
  const runtimeImpact = useMemo(
    () => (plan ? buildServiceImpact(livePlan?.services.runtime, plan.services.runtime) : null),
    [livePlan, plan],
  )
  const connectorImpact = useMemo(
    () => (plan ? buildServiceImpact(livePlan?.services.restConnector, plan.services.restConnector) : null),
    [livePlan, plan],
  )
  const changedArtifacts = useMemo(
    () => (plan ? artifactChanges(livePlan, plan) : []),
    [livePlan, plan],
  )
  const impactMessage = useMemo(
    () => (plan && runtimeImpact && connectorImpact
      ? impactSummaryMessage(livePlan, plan, runtimeImpact, connectorImpact, changedArtifacts)
      : null),
    [changedArtifacts, connectorImpact, livePlan, plan, runtimeImpact],
  )

  const renderEnvTable = (entries: DeploymentPlanEnvVarSummary[]) => (
    <Table size="small">
      <TableHead>
        <TableRow>
          <TableCell>Key</TableCell>
          <TableCell>Value</TableCell>
        </TableRow>
      </TableHead>
      <TableBody>
        {entries.map((entry) => (
          <TableRow key={entry.key} hover>
            <TableCell sx={{ fontFamily: 'monospace' }}>{entry.key}</TableCell>
            <TableCell sx={{ fontFamily: 'monospace' }}>{entry.value}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )

  const renderEnvImpactTable = (entries: PlanEnvImpactEntry[]) => (
    <Table size="small">
      <TableHead>
        <TableRow>
          <TableCell>Key</TableCell>
          <TableCell>Change</TableCell>
          <TableCell>Current</TableCell>
          <TableCell>Next</TableCell>
        </TableRow>
      </TableHead>
      <TableBody>
        {entries.map((entry) => (
          <TableRow key={entry.key} hover>
            <TableCell sx={{ fontFamily: 'monospace' }}>{entry.key}</TableCell>
            <TableCell>
              <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                <Chip size="small" label={entry.change} color={envChangeColor(entry.change)} variant="outlined" />
                {entry.usesSecretReference ? <Chip size="small" label="Secret ref" variant="outlined" /> : null}
              </Stack>
            </TableCell>
            <TableCell sx={{ fontFamily: 'monospace' }}>{entry.currentValue ?? '—'}</TableCell>
            <TableCell sx={{ fontFamily: 'monospace' }}>{entry.nextValue ?? '—'}</TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )

  return (
    <ConfigurationSurface><Stack spacing={3}>
      {!scope ? <Box>
        <Typography variant="h4">
          Versions & updates
        </Typography>
        <Typography variant="body1" color="text.secondary" sx={{ mt: 1.25, maxWidth: 960 }}>
          Review your draft, publish a version and update your live {deploymentTerm.lowercase}.
        </Typography>
      </Box> : null}

      <ConfigurationDetails label="Current version & source">
          <Stack spacing={2}>
            <Box>
              <Typography variant="h6">{deploymentTerm.singular} workspace</Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                Versioning and release operations now stay anchored to the {deploymentTerm.lowercase} selected in the shared workspace header.
              </Typography>
            </Box>

            {selectedDeployment ? (
              <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                <Chip label={selectedDeployment.name} variant="outlined" />
                <Chip label={selectedDeployment.environment} variant="outlined" />
                <Chip label={selectedDeployment.status} color="primary" />
                <Chip label="Direct apply" variant="outlined" />
                <Chip label={`Applied: ${scope ? liveVersionId || 'Not applied to selected target' : selectedDeployment.activeVersion ?? '—'}`} variant="outlined" />
                <Chip label={workspace?.template.name ?? selectedDeployment.templateId} variant="outlined" />
                <Chip label={`Source: ${selectedDeployment.source.branch}`} variant="outlined" />
                {inProgressRelease ? (
                  <Chip
                    label={`Release running: ${inProgressRelease.currentStepDescription ?? inProgressRelease.status}`}
                    color="info"
                  />
                ) : null}
              </Stack>
            ) : (
              <Alert severity="info">Create a {deploymentTerm.lowercase} first to start managing revisions.</Alert>
            )}
          </Stack>
      </ConfigurationDetails>

      {canAdmin && !isCustomerWorkspace && selectedDeployment ? (
        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
          <CardContent>
            <Stack spacing={3}>
              <Box>
                <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
                  <Typography variant="h6">{deploymentTerm.singular} backup and restore</Typography>
                  <Chip size="small" label={`${deploymentTerm.singular} admin`} color="warning" variant="outlined" />
                  <Chip size="small" label="No plaintext secrets" color="success" variant="outlined" />
                </Stack>
                <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, maxWidth: 960 }}>
                  Export a config-only bundle for migration review, or seal {deploymentTerm.lowercase}-scoped secrets to an operator
                  public key for disaster recovery. Imports always create a draft and still require publish/apply gates.
                </Typography>
              </Box>

              <Grid container spacing={2}>
                <Grid item xs={12} lg={6}>
                  <Stack spacing={2}>
                    <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>Export</Typography>
                    <TextField
                      select
                      label="Export mode"
                      value={bundleExportMode}
                      onChange={(event) => {
                        setBundleExportMode(event.target.value as DeploymentBundleExportMode)
                        setBundleExportPreview(null)
                      }}
                      size="small"
                    >
                      <MenuItem value="CONFIG_ONLY">Config only</MenuItem>
                      <MenuItem value="SEALED_BACKUP">Sealed backup</MenuItem>
                    </TextField>
                    {bundleExportMode === 'SEALED_BACKUP' ? (
                      <>
                        <TextField
                          label="Reason"
                          value={bundleExportReason}
                          onChange={(event) => setBundleExportReason(event.target.value)}
                          size="small"
                          multiline
                          minRows={2}
                          helperText="Required for sealed secret export and stored in audit without secret values."
                        />
                        <TextField
                          label="Recipient public key PEM"
                          value={bundleExportPublicKey}
                          onChange={(event) => setBundleExportPublicKey(event.target.value)}
                          size="small"
                          multiline
                          minRows={5}
                          helperText="RSA public key used to seal the secret envelope. The matching private key is never uploaded during export."
                        />
                      </>
                    ) : null}
                    <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                      <Button
                        variant="outlined"
                        onClick={() => exportPreviewMutation.mutate()}
                        disabled={exportPreviewMutation.isPending}
                      >
                        {exportPreviewMutation.isPending ? 'Previewing...' : 'Preview export'}
                      </Button>
                      <Button
                        variant="contained"
                        onClick={() => exportMutation.mutate()}
                        disabled={
                          exportMutation.isPending
                          || (bundleExportMode === 'SEALED_BACKUP'
                            && (bundleExportReason.trim().length === 0 || bundleExportPublicKey.trim().length === 0))
                        }
                      >
                        {exportMutation.isPending ? 'Exporting...' : 'Download bundle'}
                      </Button>
                    </Stack>
                    {exportPreviewMutation.isError ? (
                      <Alert severity="error">
                        {exportPreviewMutation.error instanceof Error
                          ? exportPreviewMutation.error.message
                          : `Failed to preview ${deploymentTerm.lowercase} export.`}
                      </Alert>
                    ) : null}
                    {exportMutation.isError ? (
                      <Alert severity="error">
                        {exportMutation.error instanceof Error
                          ? exportMutation.error.message
                          : `Failed to create ${deploymentTerm.lowercase} export.`}
                      </Alert>
                    ) : null}
                    {bundleExportPreview ? (
                      <Box sx={{ border: '1px solid', borderColor: 'divider', borderRadius: 1, p: 1.5 }}>
                        <Stack spacing={1}>
                          <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                            <Chip size="small" label={`${bundleExportPreview.secretSummary.items.length} secret refs`} />
                            <Chip
                              size="small"
                              label={`${bundleExportPreview.secretSummary.includedValues} sealed values`}
                              color={bundleExportPreview.secretSummary.includedValues > 0 ? 'warning' : 'default'}
                              variant="outlined"
                            />
                            <Chip
                              size="small"
                              label={`${bundleExportPreview.secretSummary.environmentBound} environment-bound`}
                              variant="outlined"
                            />
                            <Chip
                              size="small"
                              label={`${bundleExportPreview.secretSummary.forbidden} forbidden`}
                              color={bundleExportPreview.secretSummary.forbidden > 0 ? 'error' : 'default'}
                              variant="outlined"
                            />
                          </Stack>
                          {bundleExportPreview.warnings.map((warning) => (
                            <Alert key={warning} severity="warning">{warning}</Alert>
                          ))}
                          <Typography variant="caption" color="text.secondary">
                            Secret inventory shows references and policies only. Values are never displayed in the browser.
                          </Typography>
                        </Stack>
                      </Box>
                    ) : null}
                  </Stack>
                </Grid>

                <Grid item xs={12} lg={6}>
                  <Stack spacing={2}>
                    <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>Import or restore</Typography>
                    <TextField
                      select
                      label="Import mode"
                      value={bundleImportMode}
                      onChange={(event) => {
                        setBundleImportMode(event.target.value as DeploymentBundleImportMode)
                        setBundleImportPreview(null)
                        setBundleImportResult(null)
                      }}
                      size="small"
                    >
                      <MenuItem value="CONFIG_ONLY_CLONE">Config-only clone</MenuItem>
                      <MenuItem value="SEALED_CLONE">Sealed clone</MenuItem>
                      <MenuItem value="RESTORE_IN_PLACE">Restore in place</MenuItem>
                    </TextField>
                    <Button variant="outlined" component="label">
                      Upload bundle JSON
                      <input
                        hidden
                        type="file"
                        accept="application/json,.json"
                        onChange={(event) => {
                          const file = event.target.files?.[0]
                          if (!file) {
                            return
                          }
                          const reader = new FileReader()
                          reader.onload = () => {
                            setBundleImportJson(String(reader.result ?? ''))
                            setBundleImportPreview(null)
                            setBundleImportResult(null)
                          }
                          reader.readAsText(file)
                          event.target.value = ''
                        }}
                      />
                    </Button>
                    <TextField
                      label="Bundle JSON"
                      value={bundleImportJson}
                      onChange={(event) => {
                        setBundleImportJson(event.target.value)
                        setBundleImportPreview(null)
                        setBundleImportResult(null)
                      }}
                      size="small"
                      multiline
                      minRows={5}
                      helperText="Paste a config-only or sealed bundle. Decrypted secrets are never rendered."
                    />
                    {bundleImportMode !== 'RESTORE_IN_PLACE' ? (
                      <Grid container spacing={1}>
                        <Grid item xs={12} md={6}>
                          <TextField
                            label={`New ${deploymentTerm.lowercase} name`}
                            value={bundleImportName}
                            onChange={(event) => setBundleImportName(event.target.value)}
                            size="small"
                            fullWidth
                          />
                        </Grid>
                        <Grid item xs={12} md={6}>
                          <TextField
                            label="Target environment"
                            value={bundleImportEnvironment}
                            onChange={(event) => setBundleImportEnvironment(event.target.value)}
                            size="small"
                            fullWidth
                          />
                        </Grid>
                      </Grid>
                    ) : (
                      <Alert severity="info">
                        Restore-in-place targets the selected {deploymentTerm.lowercase}: <strong>{selectedDeployment.id}</strong>.
                        Runtime URL and assertion audience remain unchanged.
                      </Alert>
                    )}
                    {bundleImportMode !== 'CONFIG_ONLY_CLONE' ? (
                      <TextField
                        label="Recipient private key PEM"
                        value={bundleImportPrivateKey}
                        onChange={(event) => setBundleImportPrivateKey(event.target.value)}
                        size="small"
                        multiline
                        minRows={5}
                        helperText="Only needed when importing sealed secrets. It is sent once to the Platform API."
                      />
                    ) : null}
                    <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                      <Button
                        variant="outlined"
                        onClick={() => importPreviewMutation.mutate()}
                        disabled={importPreviewMutation.isPending || bundleImportJson.trim().length === 0}
                      >
                        {importPreviewMutation.isPending ? 'Previewing...' : 'Preview import'}
                      </Button>
                      <Button
                        variant="contained"
                        onClick={() => importMutation.mutate()}
                        disabled={
                          importMutation.isPending
                          || bundleImportJson.trim().length === 0
                          || (bundleImportMode !== 'CONFIG_ONLY_CLONE' && bundleImportPrivateKey.trim().length === 0)
                        }
                      >
                        {importMutation.isPending ? 'Creating draft...' : 'Create import draft'}
                      </Button>
                    </Stack>
                    {importPreviewMutation.isError ? (
                      <Alert severity="error">
                        {importPreviewMutation.error instanceof Error
                          ? importPreviewMutation.error.message
                          : `Failed to preview ${deploymentTerm.lowercase} import.`}
                      </Alert>
                    ) : null}
                    {importMutation.isError ? (
                      <Alert severity="error">
                        {importMutation.error instanceof Error
                          ? importMutation.error.message
                          : `Failed to import ${deploymentTerm.lowercase} bundle.`}
                      </Alert>
                    ) : null}
                    {bundleImportPreview ? (
                      <Box sx={{ border: '1px solid', borderColor: 'divider', borderRadius: 1, p: 1.5 }}>
                        <Stack spacing={1}>
                          <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                            <Chip size="small" label={bundleImportPreview.schemaValid ? 'Schema valid' : 'Schema blocked'} color={bundleImportPreview.schemaValid ? 'success' : 'error'} />
                            <Chip size="small" label={bundleImportPreview.integrityValid ? 'Integrity valid' : 'Integrity blocked'} color={bundleImportPreview.integrityValid ? 'success' : 'error'} />
                            <Chip size="small" label={bundleImportPreview.secretsReadable ? 'Secrets decryptable' : 'No decrypted secrets'} variant="outlined" />
                            <Chip
                              size="small"
                              label={bundleImportPreview.externalIntegrationImpact.requiresCustomerEnvChange ? 'Customer env changes' : 'External contract preserved'}
                              color={bundleImportPreview.externalIntegrationImpact.requiresCustomerEnvChange ? 'warning' : 'success'}
                              variant="outlined"
                            />
                          </Stack>
                          {bundleImportPreview.blockingIssues.map((issue) => (
                            <Alert key={issue} severity="error">{issue}</Alert>
                          ))}
                          {bundleImportPreview.requiredSecretActions.length > 0 ? (
                            <Typography variant="caption" color="text.secondary">
                              Required secret actions: {bundleImportPreview.requiredSecretActions.slice(0, 4).join(', ')}
                              {bundleImportPreview.requiredSecretActions.length > 4 ? '…' : ''}
                            </Typography>
                          ) : null}
                          <Typography variant="caption" color="text.secondary">
                            {bundleImportPreview.externalIntegrationImpact.reason}
                          </Typography>
                        </Stack>
                      </Box>
                    ) : null}
                    {bundleImportResult ? (
                      <Alert severity="success">
                        Import draft created for {bundleImportResult.deploymentId}; draft {bundleImportResult.draftId}.
                        Next: {bundleImportResult.nextSteps.join(' → ')}.
                      </Alert>
                    ) : null}
                  </Stack>
                </Grid>
              </Grid>
            </Stack>
          </CardContent>
        </Card>
      ) : null}

      {selectedDeployment ? (
        <>
          {!isCustomerWorkspace ? <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
            <CardContent>
              <Stack spacing={2}>
                <Box>
                  <Typography variant="h6">{deploymentTerm.singular} source</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    This controls which GitHub repo and branch the active {deploymentTerm.lowercase} provider will
                    reconcile for this {deploymentTerm.lowercase}. Keep this admin-only. Customers should choose
                    templates, not raw branches.
                  </Typography>
                </Box>

                <Stack direction="row" spacing={1} flexWrap="wrap">
                  <Chip label={`Effective repo: ${selectedDeployment.source.repository}`} variant="outlined" />
                  <Chip label={`Effective branch: ${selectedDeployment.source.branch}`} variant="outlined" />
                  {selectedDeployment.source.overrideActive ? (
                    <Chip label="Override active" color="secondary" />
                  ) : (
                    <Chip label="Using platform default" variant="outlined" />
                  )}
                </Stack>

                {canAdmin ? (
                  <>
                    <Grid container spacing={2}>
                      <Grid item xs={12} md={6}>
                        <TextField
                          label="Repository override"
                          value={sourceRepositoryInput}
                          onChange={(event) => setSourceRepositoryInput(event.target.value)}
                          fullWidth
                          helperText="Optional. Use owner/repo. Leave blank to keep the platform default repository."
                        />
                      </Grid>
                      <Grid item xs={12} md={6}>
                        <TextField
                          label="Branch override"
                          value={sourceBranchInput}
                          onChange={(event) => setSourceBranchInput(event.target.value)}
                          fullWidth
                          helperText="Optional. Leave blank to keep the platform default branch."
                        />
                      </Grid>
                    </Grid>

                    <Stack direction="row" spacing={1}>
                      <Button
                        variant="contained"
                        disabled={updateSourceMutation.isPending || !canAdmin}
                        onClick={() =>
                          updateSourceMutation.mutate({
                            deploymentId: selectedDeployment.id,
                            repository: sourceRepositoryInput,
                            branch: sourceBranchInput,
                          })}
                      >
                        {updateSourceMutation.isPending ? 'Saving source...' : 'Save source override'}
                      </Button>
                      <Button
                        variant="outlined"
                        color="inherit"
                        disabled={
                          updateSourceMutation.isPending
                          || !canAdmin
                          || (!selectedDeployment.source.repositoryOverride && !selectedDeployment.source.branchOverride)
                        }
                        onClick={() => {
                          setSourceRepositoryInput('')
                          setSourceBranchInput('')
                          updateSourceMutation.mutate({
                            deploymentId: selectedDeployment.id,
                            repository: '',
                            branch: '',
                          })
                        }}
                      >
                        Clear override
                      </Button>
                    </Stack>
                  </>
                ) : (
                  <Alert severity="info">
                    Changing {deploymentTerm.lowercase} source is restricted to {deploymentTerm.lowercase} admins.
                  </Alert>
                )}

                {updateSourceMutation.isError ? (
                  <Alert severity="error">
                    {updateSourceMutation.error instanceof Error
                      ? updateSourceMutation.error.message
                      : `Failed to update ${deploymentTerm.lowercase} source`}
                  </Alert>
                ) : null}
              </Stack>
            </CardContent>
          </Card> : null}

          <Grid container spacing={2.5}>
            <Grid item xs={12} lg={4}>
              <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                <CardContent>
                  <Stack spacing={1.5}>
                    <Typography variant="h6">Active draft</Typography>
                    {draftQuery.isLoading ? (
                      <Typography color="text.secondary">Loading draft...</Typography>
                    ) : draftQuery.isError ? (
                      <Alert severity="error">
                        {draftQuery.error instanceof Error
                          ? draftQuery.error.message
                          : 'Failed to load draft'}
                      </Alert>
                    ) : draftQuery.data ? (
                      <>
                        {!canEdit ? (
                          <Alert severity="info">
                            Publishing drafts requires {deploymentTerm.lowercase} editor access or higher.
                          </Alert>
                        ) : null}
                        <Stack spacing={0.5}>
                          <Typography variant="body2" sx={{ fontWeight: 700 }}>
                            {draftQuery.data.id}
                          </Typography>
                          <Typography variant="body2" color="text.secondary">
                            Revision {draftQuery.data.revisionNumber} · {draftQuery.data.status}
                          </Typography>
                          <Typography variant="caption" color="text.secondary">
                            Updated {formatTimestamp(draftQuery.data.updatedAt)}
                          </Typography>
                        </Stack>
                        <Button
                          variant="contained"
                          startIcon={<PublishRoundedIcon />}
                          disabled={publishMutation.isPending || templateResetPending || !canEdit}
                          onClick={() => publishMutation.mutate(draftQuery.data!.id)}
                        >
                          {publishMutation.isPending ? 'Publishing...' : 'Publish draft'}
                        </Button>
                        <DeploymentTemplateResetButton deploymentId={selectedDeploymentId}
                          disabled={!canEdit || publishMutation.isPending} onPendingChange={setTemplateResetPending} />
                        {publishMutation.isError ? (
                          <Alert severity="error">
                            {publishMutation.error instanceof Error
                              ? publishMutation.error.message
                              : 'Failed to publish draft'}
                          </Alert>
                        ) : null}
                      </>
                    ) : null}
                  </Stack>
                </CardContent>
              </Card>
            </Grid>

            <Grid item xs={12} lg={8}>
              <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                <CardContent>
                  <Stack spacing={2}>
                    <Box>
                      <Typography variant="h6">Draft snapshot</Typography>
                      <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                        This is the shape of the editable config that will be compiled into immutable
                        {deploymentTerm.lowercase} artifacts on publish.
                      </Typography>
                    </Box>
                    <Grid container spacing={2}>
                      <Grid item xs={12} sm={6} md={3}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Typography variant="overline" color="text.secondary">
                              Actions
                            </Typography>
                            <Typography variant="h5" sx={{ fontWeight: 800 }}>
                              {draftSummary.actions}
                            </Typography>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} sm={6} md={3}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Typography variant="overline" color="text.secondary">
                              Entity spaces
                            </Typography>
                            <Typography variant="h5" sx={{ fontWeight: 800 }}>
                              {draftSummary.entitySpaces}
                            </Typography>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} sm={6} md={3}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Typography variant="overline" color="text.secondary">
                              Routed actions
                            </Typography>
                            <Typography variant="h5" sx={{ fontWeight: 800 }}>
                              {draftSummary.routingActions}
                            </Typography>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} sm={6} md={3}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Typography variant="overline" color="text.secondary">
                              Authz mode
                            </Typography>
                            <Typography variant="body1" sx={{ fontWeight: 700 }}>
                              {draftSummary.authzMode}
                            </Typography>
                          </CardContent>
                        </Card>
                      </Grid>
                    </Grid>

                    <Divider />

                    <Stack direction="row" spacing={1} flexWrap="wrap">
                      <Chip label={`LLM: ${draftSummary.llmProvider}`} variant="outlined" />
                      <Chip label={`Vector: ${draftSummary.vectorStrategy}`} variant="outlined" />
                      <Chip label={`Admin key: ${draftSummary.adminApiKeyEnabled}`} variant="outlined" />
                    </Stack>
                  </Stack>
                </CardContent>
              </Card>
            </Grid>
          </Grid>

          <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
            <CardContent>
              <Stack spacing={2}>
                <Box>
                  <Typography variant="h6">{scope ? 'Deployment-wide configuration diff center' : 'Configuration diff center'}</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    Compare the editable draft against the latest published version, deployment-wide active state,
                    and the selected template/source inputs before you publish or apply.
                  </Typography>
                </Box>

                {diffCenterQuery.isLoading ? (
                  <Typography color="text.secondary">Loading configuration diff...</Typography>
                ) : diffCenterQuery.isError ? (
                  <Alert severity="error">
                    {diffCenterQuery.error instanceof Error
                      ? diffCenterQuery.error.message
                      : 'Failed to load configuration diff center'}
                  </Alert>
                ) : diffCenterQuery.data ? (
                  <>
                    <Alert severity="info">{diffCenterQuery.data.summaryMessage}</Alert>

                    <Stack direction={{ xs: 'column', md: 'row' }} spacing={1} flexWrap="wrap" useFlexGap>
                      {[diffCenterQuery.data.draft, diffCenterQuery.data.latestPublished, diffCenterQuery.data.live].map((reference) => (
                        <Chip
                          key={`${reference.stage}:${reference.referenceId ?? 'none'}`}
                          color={referenceChipColor(reference)}
                          variant={reference.available ? 'filled' : 'outlined'}
                          label={
                            reference.available
                              ? `${reference.stage.replace('_', ' ')} · ${reference.referenceLabel}`
                              : `${reference.stage.replace('_', ' ')} · ${reference.referenceLabel}`
                          }
                        />
                      ))}
                    </Stack>

                    <Grid container spacing={2}>
                      <Grid item xs={12} lg={5}>
                        <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>
                                Template and source inputs
                              </Typography>
                              <Typography variant="body2" color="text.secondary">
                                {diffCenterQuery.data.templateSource.templateDescription}
                              </Typography>
                              <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                                <Chip label={diffCenterQuery.data.templateSource.templateName} variant="outlined" />
                                <Chip label={`Repo: ${diffCenterQuery.data.templateSource.repository}`} variant="outlined" />
                                <Chip label={`Branch: ${diffCenterQuery.data.templateSource.branch}`} variant="outlined" />
                                <Chip label={`LLM: ${diffCenterQuery.data.templateSource.llmProvider}`} variant="outlined" />
                                <Chip label={`Embeddings: ${diffCenterQuery.data.templateSource.embeddingProvider}`} variant="outlined" />
                                <Chip label={`Vector: ${diffCenterQuery.data.templateSource.vectorStrategy}`} variant="outlined" />
                                <Chip label={`Runtime: ${diffCenterQuery.data.templateSource.runtimeProfile}`} variant="outlined" />
                                <Chip label={`Connector: ${diffCenterQuery.data.templateSource.connectorProfile}`} variant="outlined" />
                                {diffCenterQuery.data.templateSource.overrideActive ? (
                                  <Chip label="Source override active" color="secondary" />
                                ) : (
                                  <Chip label="Using platform default source" variant="outlined" />
                                )}
                              </Stack>
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} lg={7}>
                        <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="subtitle1" sx={{ fontWeight: 700 }}>
                                Section drift summary
                              </Typography>
                              <Typography variant="body2" color="text.secondary">
                                Each row shows whether a config domain is aligned, published but not live,
                                or still only present in the editable draft.
                              </Typography>
                              <Table size="small">
                                <TableHead>
                                  <TableRow>
                                    <TableCell>Section</TableCell>
                                    <TableCell>Draft</TableCell>
                                    <TableCell>Latest published</TableCell>
                                    <TableCell>Live</TableCell>
                                    <TableCell>Drift</TableCell>
                                  </TableRow>
                                </TableHead>
                                <TableBody>
                                  {diffCenterQuery.data.sections.map((section) => (
                                    <TableRow key={section.key} hover>
                                      <TableCell>
                                        <Stack spacing={0.5}>
                                          <Typography variant="body2" sx={{ fontWeight: 700 }}>
                                            {section.label}
                                          </Typography>
                                          <Typography variant="caption" color="text.secondary">
                                            {section.summaryMessage}
                                          </Typography>
                                        </Stack>
                                      </TableCell>
                                      <TableCell sx={{ maxWidth: 240 }}>{section.draftValue}</TableCell>
                                      <TableCell sx={{ maxWidth: 240 }}>{section.latestPublishedValue}</TableCell>
                                      <TableCell sx={{ maxWidth: 240 }}>{section.liveValue}</TableCell>
                                      <TableCell>
                                        <Chip
                                          size="small"
                                          color={diffStateColor(section.driftState)}
                                          variant="outlined"
                                          label={section.driftState.replace(/_/g, ' ')}
                                        />
                                      </TableCell>
                                    </TableRow>
                                  ))}
                                </TableBody>
                              </Table>
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                    </Grid>
                  </>
                ) : null}
              </Stack>
            </CardContent>
          </Card>

          <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
            <CardContent>
              <Stack spacing={2}>
                <Box>
                  <Typography variant="h6">Published versions</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    Publishing compiles the draft into immutable artifacts and rotates the active draft
                    to the next revision.
                  </Typography>
                </Box>
                {versionsQuery.isLoading ? (
                  <Typography color="text.secondary">Loading versions...</Typography>
                ) : versionsQuery.isError ? (
                  <Alert severity="error">
                    {versionsQuery.error instanceof Error
                      ? versionsQuery.error.message
                      : 'Failed to load versions'}
                  </Alert>
                ) : (
                  <>
                    {!canOperate ? (
                      <Alert severity="info">
                        Applying versions requires {deploymentTerm.lowercase} operator access or higher.
                      </Alert>
                    ) : null}
                    {customerHostedApplyTarget && <Alert severity="info">Installation and updates are customer-managed. Managed apply is unavailable for this destination; the pinned bundle and connection check are in Run on your infrastructure.</Alert>}
                    <Grid container spacing={1.5} alignItems="flex-start">
                      <Grid item xs={12} md={4}>
                        <TextField
                          fullWidth
                          select
                          label="Apply target"
                          value={applyTargetProfileId}
                          onChange={(event) => setApplyTargetProfileId(event.target.value)}
                          helperText={
                            selectedApplyTargetProfile
                              ? `Explicit target: ${targetProfileLabel(selectedApplyTargetProfile)}`
                              : isCustomerWorkspace ? 'Choose the existing environment to upgrade.' : defaultRuntimeTargetProfile
                                ? `Runtime default: ${targetProfileLabel(defaultRuntimeTargetProfile)}`
                                : 'Runtime default will be resolved by the platform.'
                          }
                          disabled={Boolean(scope) || targetProfilesQuery.isLoading}
                        >
                          <MenuItem value="">
                            {isCustomerWorkspace ? 'Select an environment' : `Runtime default${defaultRuntimeTargetProfile ? ` (${defaultRuntimeTargetProfile.name})` : ''}`}
                          </MenuItem>
                          {activeTargetProfiles.map((profile) => (
                            <MenuItem key={profile.id} value={profile.id}>
                              {targetProfileLabel(profile)}
                            </MenuItem>
                          ))}
                        </TextField>
                      </Grid>
                      <Grid item xs={12} md={4}>
                        <TextField
                          fullWidth
                          select
                          label="Runtime source artifact"
                          value={applySourceArtifactId}
                          onChange={(event) => setApplySourceArtifactId(event.target.value)}
                          helperText={behaviorRequiresSourceArtifact
                            ? 'Required. Select a compatible runtime image for this version.'
                            : 'Optional for the hosted Conversational source line.'}
                          disabled={sourceArtifactsQuery.isLoading}
                        >
                          <MenuItem value="">
                            {behaviorRequiresSourceArtifact ? 'Select compatible image' : 'Use promoted channel default'}
                          </MenuItem>
                          {compatibleSourceArtifacts.map((artifact) => (
                            <MenuItem key={artifact.id} value={artifact.id}>
                              {artifact.serviceName} · {artifact.imageTag} · {artifact.id}
                            </MenuItem>
                          ))}
                        </TextField>
                      </Grid>
                      <Grid item xs={12} md={4}>
                        <Alert severity={selectedApplyTargetProfile ? 'info' : 'success'}>
                          {selectedApplyTargetProfile
                            ? `Apply will explicitly target ${selectedApplyTargetProfile.id}.`
                            : isCustomerWorkspace ? 'Select the environment to upgrade.' : 'Apply will use the active runtime default target profile.'}
                          {selectedSourceArtifact
                            ? ` Runtime source is fixed to ${selectedSourceArtifact.id}.`
                            : behaviorRequiresSourceArtifact
                              ? ' Select a compatible runtime image before apply.'
                              : ' Runtime source follows the promoted channel default.'}
                        </Alert>
                      </Grid>
                    </Grid>
                    {targetProfilesQuery.isError ? (
                      <Alert severity="warning">
                        {targetProfilesQuery.error instanceof Error
                          ? targetProfilesQuery.error.message
                          : 'Failed to load target profiles. Apply can still use the backend runtime default.'}
                      </Alert>
                    ) : null}
                    {sourceArtifactsQuery.isError ? (
                      <Alert severity={behaviorRequiresSourceArtifact ? 'error' : 'warning'}>
                        {sourceArtifactsQuery.error instanceof Error
                          ? sourceArtifactsQuery.error.message
                          : 'Failed to load runtime source artifacts.'}
                      </Alert>
                    ) : null}
                    {behaviorRequiresSourceArtifact && !sourceArtifactsQuery.isLoading && compatibleSourceArtifacts.length === 0 ? (
                      <Alert severity="error">
                        No promoted source artifact currently proves {deploymentEnumLabel(selectedDeployment.behaviorType, selectedDeployment.behaviorType.replace(/_/g, ' '))}.
                        Register and review its capability manifest before attempting apply.
                      </Alert>
                    ) : null}
                    <Grid container spacing={1.5}>
                      <Grid item xs={12} md={4}>
                        <TextField
                          fullWidth
                          label="Search versions"
                          value={searchTerm}
                          onChange={(event) => setSearchTerm(event.target.value)}
                          helperText="Matches label, id, hash, release, or error details"
                        />
                      </Grid>
                      <Grid item xs={12} md={3}>
                        <TextField
                          fullWidth
                          select
                          label="Version status"
                          value={versionStatusFilter}
                          onChange={(event) => setVersionStatusFilter(event.target.value)}
                        >
                          <MenuItem value="ALL">All version states</MenuItem>
                          <MenuItem value="PUBLISHED">Published</MenuItem>
                        </TextField>
                      </Grid>
                      <Grid item xs={12} md={3}>
                        <TextField
                          fullWidth
                          select
                          label="Latest release"
                          value={releaseStatusFilter}
                          onChange={(event) => setReleaseStatusFilter(event.target.value)}
                        >
                          <MenuItem value="ALL">All release states</MenuItem>
                          <MenuItem value="UNAPPLIED">Unapplied</MenuItem>
                          <MenuItem value="APPLY_REQUESTED">Apply requested</MenuItem>
                          <MenuItem value="PRE_APPLY_VERIFYING">Pre-apply verifying</MenuItem>
                          <MenuItem value="PRE_APPLY_BLOCKED">Pre-apply blocked</MenuItem>
                          <MenuItem value="PROVISIONING">Provisioning</MenuItem>
                          <MenuItem value="VERIFYING">Verifying</MenuItem>
                          <MenuItem value="APPLIED_VERIFIED">Applied verified</MenuItem>
                          <MenuItem value="APPLIED_VERIFICATION_FAILED">Verification failed</MenuItem>
                          <MenuItem value="FAILED">Failed</MenuItem>
                        </TextField>
                      </Grid>
                      <Grid item xs={12} md={2}>
                        <TextField
                          fullWidth
                          select
                          label="Reindex"
                          value={reindexFilter}
                          onChange={(event) => setReindexFilter(event.target.value)}
                        >
                          <MenuItem value="ALL">All</MenuItem>
                          <MenuItem value="REINDEX_REQUIRED">Required</MenuItem>
                          <MenuItem value="READY">Ready</MenuItem>
                        </TextField>
                      </Grid>
                    </Grid>
                    <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                      <Chip label={`Visible versions: ${filteredVersions.length}`} variant="outlined" />
                      <Chip label={`Visible releases: ${filteredReleaseHistory.length}`} variant="outlined" />
                    </Stack>
                    <Table size="small">
                    <TableHead>
                      <TableRow>
                        <TableCell>Version</TableCell>
                        <TableCell>Status</TableCell>
                        <TableCell>Config hash</TableCell>
                        <TableCell>Reindex</TableCell>
                        <TableCell>Published</TableCell>
                        <TableCell align="right">Action</TableCell>
                      </TableRow>
                    </TableHead>
                    <TableBody>
                      {filteredVersions.map((version) => (
                        <TableRow
                          key={version.id}
                          hover
                          selected={version.id === selectedVersionId}
                          onClick={() => setSelectedVersionId(version.id)}
                          sx={{ cursor: 'pointer' }}
                        >
                          <TableCell>
                            <Stack spacing={0.25}>
                              <Typography variant="body2" sx={{ fontWeight: 700 }}>
                                {version.versionLabel}
                              </Typography>
                              <Typography variant="caption" color="text.secondary">
                                {version.id}
                              </Typography>
                            </Stack>
                          </TableCell>
                          <TableCell>
                            <Chip
                              size="small"
                              color="primary"
                              icon={<CheckCircleRoundedIcon />}
                              label={version.status}
                            />
                          </TableCell>
                          <TableCell sx={{ fontFamily: 'monospace' }}>
                            {version.configHash.slice(0, 12)}...
                          </TableCell>
                          <TableCell>
                            <Chip
                              size="small"
                              color={version.reindexRequired ? 'warning' : 'success'}
                              icon={version.reindexRequired ? <WarningAmberRoundedIcon /> : <CheckCircleRoundedIcon />}
                              label={version.reindexRequired ? 'Required' : 'No'}
                            />
                          </TableCell>
                          <TableCell>{formatTimestamp(version.publishedAt)}</TableCell>
                          <TableCell align="right">
                            <Button
                              variant="outlined"
                              size="small"
                              startIcon={<RocketLaunchRoundedIcon />}
                              disabled={
                                !canOperate
                                || customerHostedApplyTarget
                                || applyMutation.isPending
                                || Boolean(inProgressRelease)
                                || (behaviorRequiresSourceArtifact && !applySourceArtifactId)
                                || (isCustomerWorkspace && (!customerApplySelectionReady || version.id !== selectedVersionId))
                                || (Boolean(applyTargetProfileId) && !selectedApplyTargetProfile)
                                || (Boolean(scope) && !selectedApplyTargetProfile)
                              }
                              onClick={(event) => {
                                event.stopPropagation()
                                if (scope && !window.confirm(`Update ${selectedApplyTargetProfile?.environmentName} (${scope.targetProfileId}) with ${version.versionLabel} (${version.id})? This applies an existing published version; it does not restore the draft.`)) return
                                applyMutation.mutate({
                                  deploymentId: selectedDeployment.id,
                                  versionId: version.id,
                                  targetProfileId: applyTargetProfileId || undefined,
                                  sourceArtifactId: applySourceArtifactId || undefined,
                                  operationKey: crypto.randomUUID(),
                                })
                              }}
                            >
                              {inProgressRelease
                                ? 'Release running'
                                : 'Apply'}
                            </Button>
                          </TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                    </Table>
                    {filteredVersions.length === 0 ? (
                      <Alert severity="info">No published versions match the current filters.</Alert>
                    ) : null}
                  </>
                )}
                {applyMutation.isError ? (
                  <Alert severity="error">
                    {applyMutation.error instanceof Error
                      ? applyMutation.error.message
                      : 'Failed to apply version'}
                  </Alert>
                ) : null}
                {applyMutation.isSuccess && applyMutation.data.deploymentId === selectedDeploymentId ? (
                  <Alert severity="info">
                    Release {applyMutation.data.id}: {applyMutation.data.currentStepDescription ?? applyMutation.data.status}
                    {isCustomerWorkspace ? ` Updating the existing ${deploymentTerm.lowercase}; the Engage app address is unchanged.` : ''}
                  </Alert>
                ) : null}
                {inProgressRelease ? (
                  <Alert severity="info">
                    A release is already running for this {deploymentTerm.lowercase}. Status and current step refresh automatically.
                  </Alert>
                ) : null}
              </Stack>
            </CardContent>
          </Card>

          {isCustomerWorkspace && auth.session?.customerId ? <Card variant="outlined"><CardContent>
            <CustomerVerifiedReleaseAssignments key={`${selectedDeploymentId}:${applyTargetProfileId}`}
              customerId={auth.session.customerId} deploymentId={selectedDeploymentId} targetProfileId={applyTargetProfileId}
              release={releaseHistory.find(release => release.targetProfileId === applyTargetProfileId) ?? null} />
          </CardContent></Card> : null}

          <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
            <CardContent>
              <Stack spacing={2}>
                <Box>
                  <Typography variant="h6">Latest release execution</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    Applies now run asynchronously. This card shows the newest release, its current
                    step, and any error that blocked the rollout.
                  </Typography>
                </Box>
                {latestRelease ? (
                  <>
                    <Stack direction="row" spacing={1} flexWrap="wrap">
                      <Chip label={latestRelease.status} color={releaseStatusColor(latestRelease.status)} />
                      {latestRelease.providerType ? (
                        <Chip label={`Provider: ${deploymentEnumLabel(latestRelease.providerType)}`} variant="outlined" />
                      ) : null}
                      {latestRelease.targetProfileId ? (
                        <Chip label={`Target: ${latestRelease.targetProfileId}`} variant="outlined" />
                      ) : null}
                      <Chip
                        label={`Provisioning: ${latestRelease.provisioningStatus}`}
                        color={provisioningStatusColor(latestRelease.provisioningStatus)}
                        variant="outlined"
                      />
                      <Chip
                        label={`Verification: ${latestRelease.verificationStatus}`}
                        color={verificationStatusColor(latestRelease.verificationStatus)}
                        variant="outlined"
                      />
                    </Stack>
                    <Grid container spacing={2}>
                      <Grid item xs={12} md={6}>
                        <Stack spacing={1}>
                          <Typography variant="body2">
                            Current step: <strong>{latestRelease.currentStepDescription ?? 'Not recorded yet'}</strong>
                          </Typography>
                          <Typography variant="body2">
                            Release: <strong>{latestRelease.id}</strong>
                          </Typography>
                          <Typography variant="body2">
                            Version: <strong>{latestRelease.deploymentVersionId}</strong>
                          </Typography>
                          <Typography variant="body2">
                            Target profile: <strong>{latestRelease.targetProfileId ?? 'Runtime default'}</strong>
                          </Typography>
                          <Typography variant="body2">
                            Provider: <strong>{deploymentEnumLabel(latestRelease.providerType ?? latestRelease.provisioningTarget)}</strong>
                          </Typography>
                        </Stack>
                      </Grid>
                      <Grid item xs={12} md={6}>
                        <Stack spacing={1}>
                          <Typography variant="body2">
                            Updated: <strong>{formatOptionalTimestamp(latestRelease.updatedAt)}</strong>
                          </Typography>
                          <Typography variant="body2">
                            Applied: <strong>{formatOptionalTimestamp(latestRelease.appliedAt)}</strong>
                          </Typography>
                          <Typography variant="body2">
                            Verification run: <strong>{latestRelease.verificationRunId ?? 'Pending'}</strong>
                          </Typography>
                          <Typography variant="body2">
                            {latestRelease.providerType === 'CUSTOMER_HOSTED_COMPOSE' ? 'Hosting: ' : 'Provider project: '}
                            {latestProviderConsoleUrl ? (
                              <Link
                                href={latestProviderConsoleUrl}
                                target="_blank"
                                rel="noreferrer"
                                underline="hover"
                              >
                                {latestProviderProjectName ?? 'Open project'}
                              </Link>
                            ) : (
                              <strong>{latestProviderProjectName ?? (latestRelease.providerType === 'CUSTOMER_HOSTED_COMPOSE' ? 'Your infrastructure' : 'Not available yet')}</strong>
                            )}
                          </Typography>
                          {latestRelease.providerType === 'CUSTOMER_HOSTED_COMPOSE' ? <Typography variant="body2">Direct host access: see PRIVATE_API.md in the deployment bundle. Console runtime administration proxies are not available for this installation.</Typography> : <>
                          <Typography variant="body2">
                            Runtime Swagger:{' '}
                            {runtimeSwaggerUrl ? (
                              <Link href={runtimeSwaggerUrl} target="_blank" rel="noreferrer" underline="hover">
                                Open docs
                              </Link>
                            ) : (
                              <strong>Not available yet</strong>
                            )}
                          </Typography>
                          <Typography variant="body2">
                            Runtime-backed connector admin:{' '}
                            {connectorAdminUrl ? (
                              <Link href={connectorAdminUrl} target="_blank" rel="noreferrer" underline="hover">
                                Open admin overview
                              </Link>
                            ) : (
                              <strong>Not available yet</strong>
                            )}
                          </Typography>
                          {integrationSummary ? (
                            <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                              <Chip
                                label={integrationModeLabel(integrationSummary)}
                                color={integrationModeColor(integrationSummary)}
                                size="small"
                                variant="outlined"
                              />
                              {integrationSummary.runtimeAuthMode ? (
                                <Chip label={`Auth: ${integrationSummary.runtimeAuthMode}`} size="small" variant="outlined" />
                              ) : null}
                            </Stack>
                          ) : null}
                          </>}
                        </Stack>
                      </Grid>
                    </Grid>
                    {activationUnconfirmed ? (
                      <Alert
                        severity="warning"
                        action={canOperate && (!scope || releasesQuery.data?.[0]?.id === latestRelease?.id) ? (
                          <Button
                            color="inherit"
                            size="small"
                            disabled={reconcileReleaseMutation.isPending}
                            onClick={() => {
                              void reconcileReleaseMutation.mutateAsync(selectedDeploymentId)
                            }}
                          >
                            {reconcileReleaseMutation.isPending ? 'Refreshing...' : 'Refresh status'}
                          </Button>
                        ) : undefined}
                      >
                        {deploymentTerm.singular} activation status is not confirmed yet. The provider may still be finishing startup.
                        {latestRelease.errorMessage ? ` ${latestRelease.errorMessage}` : ''}
                      </Alert>
                    ) : latestRelease.errorMessage ? (
                      <Alert severity="error">{latestRelease.errorMessage}</Alert>
                    ) : null}
                  </>
                ) : (
                  <Alert severity="info">No release has been applied yet for this {deploymentTerm.lowercase}.</Alert>
                )}
              </Stack>
            </CardContent>
          </Card>

          {!isCustomerWorkspace && !customerHostedApplyTarget ? <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
            <CardContent>
              <Stack spacing={2}>
                <Box>
                  <Typography variant="h6">Provisioning plan preview</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    This preview shows what the platform would send to the selected {deploymentTerm.lowercase} provider
                    for the selected version: project naming, service roots, env vars, immutable artifact
                    URLs, and rollout steps.
                  </Typography>
                </Box>

                {selectedVersion ? (
                  <Stack direction="row" spacing={1} flexWrap="wrap">
                    <Chip label={selectedVersion.versionLabel} color="primary" />
                    <Chip label={selectedVersion.id} variant="outlined" />
                    <Chip label={selectedVersion.configHash.slice(0, 12)} variant="outlined" />
                  </Stack>
                ) : (
                  <Alert severity="info">Publish a version first to inspect the provisioning plan.</Alert>
                )}

                {provisioningPlanQuery.isLoading ? (
                  <Typography color="text.secondary">Loading provisioning plan...</Typography>
                ) : provisioningPlanQuery.isError ? (
                  <Alert severity="error">
                    {provisioningPlanQuery.error instanceof Error
                      ? provisioningPlanQuery.error.message
                      : 'Failed to load provisioning plan'}
                  </Alert>
                ) : liveProvisioningPlanQuery.isLoading ? (
                  <Typography color="text.secondary">Comparing against the current live release plan...</Typography>
                ) : liveProvisioningPlanQuery.isError ? (
                  <Alert severity="error">
                    {liveProvisioningPlanQuery.error instanceof Error
                      ? liveProvisioningPlanQuery.error.message
                      : 'Failed to load the current live release plan'}
                  </Alert>
                ) : plan ? (
                  <>
                    {impactMessage ? (
                      <Alert severity={livePlan ? (runtimeImpact?.changed || connectorImpact?.changed || changedArtifacts.length > 0 ? 'info' : 'success') : 'warning'}>
                        <strong>Release impact</strong>: {impactMessage}
                      </Alert>
                    ) : null}

                    {runtimeImpact && connectorImpact ? (
                      <Grid container spacing={2}>
                        <Grid item xs={12} md={3}>
                          <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                            <CardContent>
                              <Stack spacing={1}>
                                <Typography variant="overline" color="text.secondary">
                                  Runtime service
                                </Typography>
                                <Typography variant="h6" sx={{ fontWeight: 800 }}>
                                  {runtimeImpact.changed ? 'Will change' : 'No change'}
                                </Typography>
                                <Typography variant="body2" color="text.secondary">
                                  {runtimeImpact.env.changedEntries.length} env reference(s), root, Dockerfile, and entry-point checks included.
                                </Typography>
                                <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                                  {runtimeImpact.rootDirChanged ? <Chip size="small" label="Root dir" color="warning" variant="outlined" /> : null}
                                  {runtimeImpact.dockerfileChanged ? <Chip size="small" label="Dockerfile" color="warning" variant="outlined" /> : null}
                                  {runtimeImpact.baseUrlChanged ? <Chip size="small" label="Public URL" color="warning" variant="outlined" /> : null}
                                </Stack>
                              </Stack>
                            </CardContent>
                          </Card>
                        </Grid>
                        <Grid item xs={12} md={3}>
                          <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                            <CardContent>
                              <Stack spacing={1}>
                                <Typography variant="overline" color="text.secondary">
                                  REST connector
                                </Typography>
                                <Typography variant="h6" sx={{ fontWeight: 800 }}>
                                  {connectorImpact.changed ? 'Will change' : 'No change'}
                                </Typography>
                                <Typography variant="body2" color="text.secondary">
                                  {connectorImpact.env.changedEntries.length} env reference(s), routing links, and runtime-backed operational proxy configuration included.
                                </Typography>
                                <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                                  {connectorImpact.rootDirChanged ? <Chip size="small" label="Root dir" color="warning" variant="outlined" /> : null}
                                  {connectorImpact.dockerfileChanged ? <Chip size="small" label="Dockerfile" color="warning" variant="outlined" /> : null}
                                  {connectorImpact.baseUrlChanged ? <Chip size="small" label="Internal URL" color="warning" variant="outlined" /> : null}
                                </Stack>
                              </Stack>
                            </CardContent>
                          </Card>
                        </Grid>
                        <Grid item xs={12} md={3}>
                          <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                            <CardContent>
                              <Stack spacing={1}>
                                <Typography variant="overline" color="text.secondary">
                                  Artifact links
                                </Typography>
                                <Typography variant="h6" sx={{ fontWeight: 800 }}>
                                  {changedArtifacts.length}
                                </Typography>
                                <Typography variant="body2" color="text.secondary">
                                  Immutable artifact URLs that will point to a different version after apply.
                                </Typography>
                                <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                                  {changedArtifacts.length > 0
                                    ? changedArtifacts.map((artifact) => (
                                      <Chip key={artifact} size="small" label={artifact} color="warning" variant="outlined" />
                                    ))
                                    : <Chip size="small" label="No artifact URL change" color="success" variant="outlined" />}
                                </Stack>
                              </Stack>
                            </CardContent>
                          </Card>
                        </Grid>
                        <Grid item xs={12} md={3}>
                          <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                            <CardContent>
                              <Stack spacing={1}>
                                <Typography variant="overline" color="text.secondary">
                                  {deploymentTerm.singular} links
                                </Typography>
                                <Typography variant="h6" sx={{ fontWeight: 800 }}>
                                  {livePlan ? 'Compared to live' : 'First release'}
                                </Typography>
                                <Typography variant="body2" color="text.secondary">
                                  Runtime link changes and internal connector surface changes are included in the impact review.
                                </Typography>
                                <Stack direction="row" spacing={1} flexWrap="wrap" useFlexGap>
                                  <Chip
                                    size="small"
                                    label={selectedDeployment?.runtimeBaseUrl ? (plan.services.runtime.baseUrl === selectedDeployment.runtimeBaseUrl ? 'Runtime URL unchanged' : 'Runtime URL changes') : 'Runtime URL will be created'}
                                    color={selectedDeployment?.runtimeBaseUrl && plan.services.runtime.baseUrl === selectedDeployment.runtimeBaseUrl ? 'success' : 'warning'}
                                    variant="outlined"
                                  />
                                  <Chip
                                    size="small"
                                    label={integrationSummary?.connectorInternalOnly === false
                                      ? 'Connector exposure review needed'
                                      : 'Connector internal surface via runtime'}
                                    color={integrationSummary?.connectorInternalOnly === false ? 'warning' : 'success'}
                                    variant="outlined"
                                  />
                                  {integrationSummary ? (
                                    <Chip
                                      size="small"
                                      label={integrationModeLabel(integrationSummary)}
                                      color={integrationModeColor(integrationSummary)}
                                      variant="outlined"
                                    />
                                  ) : null}
                                </Stack>
                              </Stack>
                            </CardContent>
                          </Card>
                        </Grid>
                      </Grid>
                    ) : null}

                    <Grid container spacing={2}>
                      <Grid item xs={12} md={6}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="h6">Runtime env impact</Typography>
                              {runtimeImpact && runtimeImpact.env.changedEntries.length > 0 ? (
                                renderEnvImpactTable(runtimeImpact.env.changedEntries)
                              ) : (
                                <Alert severity="success">Runtime env references are unchanged for this apply.</Alert>
                              )}
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} md={6}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="h6">REST connector env impact</Typography>
                              {connectorImpact && connectorImpact.env.changedEntries.length > 0 ? (
                                renderEnvImpactTable(connectorImpact.env.changedEntries)
                              ) : (
                                <Alert severity="success">Internal REST connector env references are unchanged for this apply.</Alert>
                              )}
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                    </Grid>

                    <Divider />

                    <Grid container spacing={2}>
                      <Grid item xs={12} md={4}>
                        <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1}>
                              <Typography variant="overline" color="text.secondary">
                                Project
                              </Typography>
                              <Typography variant="body1" sx={{ fontWeight: 700 }}>
                                {plan.projectName}
                              </Typography>
                              <Typography variant="body2" color="text.secondary">
                                {plan.repository} · {plan.branch}
                              </Typography>
                              <Typography variant="body2" color="text.secondary">
                                Mode: {plan.mode}
                              </Typography>
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} md={4}>
                        <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1}>
                              <Typography variant="overline" color="text.secondary">
                                Runtime service
                              </Typography>
                              <Typography variant="body1" sx={{ fontWeight: 700 }}>
                                {plan.services.runtime.serviceName}
                              </Typography>
                              <Typography variant="body2" color="text.secondary">
                                {plan.services.runtime.rootDir ?? 'repo root'}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                Dockerfile: {plan.services.runtime.dockerfilePath ?? 'default'}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                {plan.services.runtime.baseUrl}
                              </Typography>
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} md={4}>
                        <Card sx={{ height: '100%', border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1}>
                              <Typography variant="overline" color="text.secondary">
                                REST connector service
                              </Typography>
                              <Typography variant="body1" sx={{ fontWeight: 700 }}>
                                {plan.services.restConnector.serviceName}
                              </Typography>
                              <Typography variant="body2" color="text.secondary">
                                {plan.services.restConnector.rootDir ?? 'repo root'}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                Dockerfile: {plan.services.restConnector.dockerfilePath ?? 'default'}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                {plan.services.restConnector.baseUrl}
                              </Typography>
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                    </Grid>

                    <Grid container spacing={2}>
                      <Grid item xs={12} md={6}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="h6">Artifact bundle</Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                actions: {plan.artifactUrls.actions}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                entities: {plan.artifactUrls.entities}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                routing: {plan.artifactUrls.routing}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                prompts: {plan.artifactUrls.prompts}
                              </Typography>
                              <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>
                                manifest: {plan.artifactUrls.manifest}
                              </Typography>
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} md={6}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="h6">Rollout steps</Typography>
                              {plan.steps.map((step) => (
                                <Typography key={step.key} variant="body2">
                                  {step.order}. {step.description}
                                </Typography>
                              ))}
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                    </Grid>

                    <Grid container spacing={2}>
                      <Grid item xs={12} md={6}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="h6">Runtime env</Typography>
                              {renderEnvTable(plan.services.runtime.env)}
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                      <Grid item xs={12} md={6}>
                        <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
                          <CardContent>
                            <Stack spacing={1.5}>
                              <Typography variant="h6">REST connector env</Typography>
                              {renderEnvTable(plan.services.restConnector.env)}
                            </Stack>
                          </CardContent>
                        </Card>
                      </Grid>
                    </Grid>
                  </>
                ) : null}
              </Stack>
            </CardContent>
          </Card> : null}

          <Card sx={{ border: '1px solid', borderColor: 'divider', boxShadow: 'none' }}>
            <CardContent>
              <Stack spacing={2}>
                <Box>
                  <Typography variant="h6">Release history</Typography>
                  <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                    Releases now capture provisioning status and verification linkage, so this table is
                    the first support-ready rollout evidence view.
                  </Typography>
                </Box>
                {releasesQuery.isLoading ? (
                  <Typography color="text.secondary">Loading releases...</Typography>
                ) : releasesQuery.isError ? (
                  <Alert severity="error">
                    {releasesQuery.error instanceof Error
                      ? releasesQuery.error.message
                      : 'Failed to load releases'}
                  </Alert>
                ) : releaseHistory.length === 0 ? (
                  <Alert severity="info">No release history exists yet for this {deploymentTerm.lowercase}.</Alert>
                ) : filteredReleaseHistory.length === 0 ? (
                  <Alert severity="info">No releases match the current filters.</Alert>
                ) : (
                  <Table size="small">
                    <TableHead>
                      <TableRow>
                        <TableCell>Release</TableCell>
                        <TableCell>Version</TableCell>
                        <TableCell>Status</TableCell>
                        <TableCell>Current step</TableCell>
                        <TableCell>Verification</TableCell>
                        <TableCell>Updated</TableCell>
                      </TableRow>
                    </TableHead>
                    <TableBody>
                      {filteredReleaseHistory.map((release) => (
                        <TableRow key={release.id} hover>
                          <TableCell>{release.id}</TableCell>
                          <TableCell>{release.deploymentVersionId}</TableCell>
                          <TableCell>
                            <Stack direction="row" spacing={1} flexWrap="wrap">
                              <Chip
                                size="small"
                                label={release.status}
                                color={releaseStatusColor(release.status)}
                              />
                              <Chip
                                size="small"
                                label={release.provisioningStatus}
                                color={provisioningStatusColor(release.provisioningStatus)}
                                variant="outlined"
                              />
                            </Stack>
                          </TableCell>
                          <TableCell sx={{ maxWidth: 320 }}>
                            <Stack spacing={0.25}>
                              <Typography variant="body2">
                                {release.currentStepDescription ?? 'Not recorded yet'}
                              </Typography>
                              {release.errorMessage ? (
                                <Typography variant="caption" color="error.main">
                                  {release.errorMessage}
                                </Typography>
                              ) : null}
                            </Stack>
                          </TableCell>
                          <TableCell>
                            <Stack spacing={0.25}>
                              <Chip
                                size="small"
                                label={release.verificationStatus}
                                color={verificationStatusColor(release.verificationStatus)}
                                variant="outlined"
                              />
                              <Typography variant="caption" color="text.secondary">
                                {release.verificationRunId ?? 'No verification run'}
                              </Typography>
                            </Stack>
                          </TableCell>
                          <TableCell>{formatOptionalTimestamp(release.updatedAt)}</TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                )}
              </Stack>
            </CardContent>
          </Card>
        </>
      ) : null}
    </Stack></ConfigurationSurface>
  )
}
